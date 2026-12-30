package com.example.data

import android.os.SystemClock
import android.util.Base64
import com.example.model.DirectStreamResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Direct HTTP extractor layer for VOE, Vidara, and StreamTape families.
 * - Detects family from fetched page content (not only domain) and caches family per host.
 * - 8s HTTP timeout, 12s total budget per server, no WebView created.
 * - Strictly Android 7 / API 24-25 compatible (android.util.Base64 only, no java.time).
 */
object DirectHttpExtractors {
  const val HTTP_TIMEOUT_MS = 8_000L
  const val TOTAL_BUDGET_MS = 12_000L
  private const val DEFAULT_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
  private val hostFamilyCache = ConcurrentHashMap<String, String>()

  private val redirectHrefRegex = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]\s*;?""")
  private val jsonScriptRegex = Regex("""<script[^>]*type=['"]application/json['"][^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val streamTapeRegex = Regex("""document\.getElementById\('norobotlink'\)\.innerHTML\s*=\s*(.+?);""")
  private val singleQuotedRegex = Regex("""'([^']*)'""")
  private val titleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val voeJunkTokens = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

  private val client: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  data class ExtractOutcome(
    val resolution: DirectStreamResolution = DirectStreamResolution(),
    val family: String = "none",
    val kind: String = "",
    val reason: String = "no_match",
    val isCloudflare: Boolean = false
  )

  fun hostOf(url: String): String {
    return try {
      URI(url.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
    } catch (_: Throwable) {
      ""
    }
  }

  fun originOf(url: String): String {
    return try {
      val uri = URI(url.trim())
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$portPart"
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  fun hostAndPath(url: String): String {
    return try {
      val uri = URI(url.trim())
      val h = uri.host.orEmpty()
      val p = uri.rawPath.orEmpty().take(60)
      "$h$p"
    } catch (_: Throwable) {
      url.take(60)
    }
  }

  private fun isCloudflareChallenge(body: String): Boolean {
    if (body.isBlank()) return false
    val title = titleRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
    if (title.contains("Just a moment", ignoreCase = true)) return true
    val lower = body.lowercase()
    return lower.contains("cf-challenge") || lower.contains("checking your browser")
  }

  private fun rot13(input: String): String {
    val sb = StringBuilder(input.length)
    for (c in input) {
      val shifted = when (c) {
        in 'a'..'z' -> ((c - 'a' + 13) % 26 + 'a'.code).toChar()
        in 'A'..'Z' -> ((c - 'A' + 13) % 26 + 'A'.code).toChar()
        else -> c
      }
      sb.append(shifted)
    }
    return sb.toString()
  }

  private fun decodeBase64Safe(input: String): String {
    return try {
      String(Base64.decode(input, Base64.NO_WRAP), Charsets.UTF_8)
    } catch (_: Throwable) {
      String(Base64.decode(input, Base64.URL_SAFE), Charsets.UTF_8)
    }
  }

  internal fun decryptVoePayload(encoded: String): String? {
    return try {
      // 1. rot13 over the whole string
      var s = rot13(encoded)
      // 2. replace each junk token with a single underscore
      for (token in voeJunkTokens) {
        s = s.replace(token, "_")
      }
      // 3. remove every underscore
      s = s.replace("_", "")
      // 4. Base64 decode (NO_WRAP, fallback URL_SAFE)
      s = decodeBase64Safe(s)
      // 5. subtract 3 from every character code
      val shifted = StringBuilder(s.length)
      for (c in s) {
        shifted.append((c.code - 3).toChar())
      }
      // 6. reverse the whole string
      val reversed = shifted.reverse().toString()
      // 7. Base64 decode again
      decodeBase64Safe(reversed)
    } catch (_: Throwable) {
      null
    }
  }

  private fun fetchPage(url: String, referer: String, userAgent: String): Pair<String, String>? {
    return try {
      val req = Request.Builder()
        .url(url)
        .get()
        .header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
        .apply { if (referer.isNotBlank()) header("Referer", referer) }
        .build()
      client.newCall(req).execute().use { resp ->
        val finalUrl = resp.request.url.toString()
        val body = resp.body?.string().orEmpty()
        finalUrl to body
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun tryStreamTape(embedUrl: String, body: String): ExtractOutcome? {
    if (!body.contains("norobotlink", ignoreCase = true)) return null
    return try {
      val match = streamTapeRegex.find(body) ?: return ExtractOutcome(family = "streamtape", reason = "no_match")
      val expr = match.groupValues[1]
      val joined = singleQuotedRegex.findAll(expr).joinToString("") { it.groupValues[1] }.trim()
      if (joined.startsWith("//")) {
        val mp4Url = "https:$joined&stream=1"
        ExtractOutcome(
          resolution = DirectStreamResolution(
            primaryStreamUrl = mp4Url,
            refererUrl = embedUrl,
            originUrl = originOf(embedUrl)
          ),
          family = "streamtape",
          kind = "mp4",
          reason = "ok"
        )
      } else {
        // Variant needs real JS evaluation -> skip to WebView sniffer
        ExtractOutcome(family = "streamtape", reason = "no_match")
      }
    } catch (_: Throwable) {
      ExtractOutcome(family = "streamtape", reason = "parse_error")
    }
  }

  private fun tryVoe(
    embedUrl: String,
    initialBody: String,
    refererUrl: String,
    userAgent: String
  ): ExtractOutcome? {
    return try {
      var targetUrl = embedUrl
      var body = initialBody
      val redir = redirectHrefRegex.find(body)?.groupValues?.getOrNull(1)?.trim().orEmpty()
      if (redir.startsWith("http", ignoreCase = true)) {
        val fetched = fetchPage(redir, refererUrl.ifBlank { embedUrl }, userAgent)
        if (fetched != null) {
          targetUrl = fetched.first
          body = fetched.second
        }
      }
      if (isCloudflareChallenge(body)) {
        return ExtractOutcome(family = "voe", reason = "cloudflare", isCloudflare = true)
      }
      val scriptMatch = jsonScriptRegex.find(body) ?: return null
      val trimmed = scriptMatch.groupValues[1].trim()
      if (!trimmed.contains("[\"")) return null
      val payload = trimmed.substringAfter("[\"").substringBeforeLast("\"]")
      val decoded = decryptVoePayload(payload) ?: return ExtractOutcome(family = "voe", reason = "parse_error")
      val json = JSONObject(decoded)
      val hls = json.optString("source").trim()
      val mp4 = json.optString("direct_access_url").trim()
      val chosen = hls.ifBlank { mp4 }
      if (!chosen.startsWith("http", ignoreCase = true)) {
        return ExtractOutcome(family = "voe", reason = "no_match")
      }
      val kind = if (hls.isNotBlank()) "hls" else "mp4"
      ExtractOutcome(
        resolution = DirectStreamResolution(
          primaryStreamUrl = chosen,
          refererUrl = targetUrl,
          originUrl = originOf(targetUrl)
        ),
        family = "voe",
        kind = kind,
        reason = "ok"
      )
    } catch (_: Throwable) {
      ExtractOutcome(family = "voe", reason = "parse_error")
    }
  }

  private fun tryVidara(embedUrl: String, refererUrl: String, userAgent: String): ExtractOutcome? {
    return try {
      val uri = URI(embedUrl.trim())
      val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
      val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
      val filecode = uri.rawPath.orEmpty().trimEnd('/').substringAfterLast('/').substringBefore('?').trim()
      if (filecode.isBlank()) return null

      val apiUrl = "$scheme://$host/api/stream"
      val jsonBody = JSONObject()
        .put("filecode", filecode)
        .put("device", "web")
        .toString()
      val req = Request.Builder()
        .url(apiUrl)
        .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
        .header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
        .header("Content-Type", "application/json")
        .apply { if (refererUrl.isNotBlank()) header("Referer", refererUrl) }
        .build()

      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val text = resp.body?.string().orEmpty()
        if (!text.contains("streaming_url", ignoreCase = true)) return null
        val json = JSONObject(text)
        val streamingUrl = json.optString("streaming_url").trim()
        if (!streamingUrl.startsWith("http", ignoreCase = true)) return null
        // No Referer needed for Vidara streaming_url playback
        ExtractOutcome(
          resolution = DirectStreamResolution(
            primaryStreamUrl = streamingUrl,
            refererUrl = "",
            originUrl = ""
          ),
          family = "vidara",
          kind = "hls",
          reason = "ok"
        )
      }
    } catch (_: Throwable) {
      null
    }
  }

  /**
   * Attempts direct HTTP extraction in content-detected order with host-family session caching.
   * Logs [EXTRACT] start/result lines cleanly.
   */
  suspend fun resolve(
    embedUrl: String,
    refererUrl: String,
    userAgent: String = DEFAULT_UA,
    serverName: String = "",
    portalId: String = ""
  ): ExtractOutcome = withContext(Dispatchers.IO) {
    val cleanEmbed = embedUrl.trim()
    val host = hostOf(cleanEmbed)
    val labelName = serverName.ifBlank { host.ifBlank { "server" } }
    val portalLabel = portalId.ifBlank { "-" }

    AppDiagnosticsLogger.log(
      "EXTRACT",
      "[EXTRACT] server=$labelName portal=$portalLabel host=$host open=${hostAndPath(cleanEmbed)}"
    )

    if (!cleanEmbed.startsWith("http", ignoreCase = true)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName family=legacy result=failed reason=not_attempted"
      )
      return@withContext ExtractOutcome(family = "legacy", reason = "not_attempted")
    }

    val startMs = SystemClock.elapsedRealtime()
    val outcome = withTimeoutOrNull(TOTAL_BUDGET_MS) {
      try {
        val cachedFamily = if (host.isNotBlank()) hostFamilyCache[host] else null
        if (cachedFamily == "vidara") {
          tryVidara(cleanEmbed, refererUrl, userAgent)?.let { if (it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it }
        }

        val fetched = fetchPage(cleanEmbed, refererUrl, userAgent)
        val effectiveUrl = fetched?.first ?: cleanEmbed
        val body = fetched?.second.orEmpty()

        if (isCloudflareChallenge(body)) {
          return@withTimeoutOrNull ExtractOutcome(family = cachedFamily ?: "voe", reason = "cloudflare", isCloudflare = true)
        }

        // Order per spec:
        // 1. Cached family (if voe/streamtape)
        if (cachedFamily == "streamtape") {
          tryStreamTape(effectiveUrl, body)?.let { if (it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it }
        } else if (cachedFamily == "voe") {
          tryVoe(effectiveUrl, body, refererUrl, userAgent)?.let {
            if (it.isCloudflare || it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it
          }
        }

        // 2. norobotlink -> StreamTape family
        tryStreamTape(effectiveUrl, body)?.let {
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "streamtape"
            return@withTimeoutOrNull it
          }
        }

        // 3. <script type="application/json"> with decoded "source" -> VOE family
        tryVoe(effectiveUrl, body, refererUrl, userAgent)?.let {
          if (it.isCloudflare) return@withTimeoutOrNull it
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "voe"
            return@withTimeoutOrNull it
          }
        }

        // 4. POST /api/stream returning streaming_url -> Vidara family
        tryVidara(effectiveUrl, refererUrl, userAgent)?.let {
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "vidara"
            return@withTimeoutOrNull it
          }
        }

        ExtractOutcome(family = "legacy", reason = "no_match")
      } catch (_: Throwable) {
        ExtractOutcome(family = "legacy", reason = "parse_error")
      }
    } ?: ExtractOutcome(family = "legacy", reason = "timeout")

    val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    if (outcome.resolution.primaryStreamUrl.isNotBlank()) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName family=${outcome.family} result=ok kind=${outcome.kind} t=${elapsedMs}ms"
      )
    } else {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName family=${outcome.family} result=failed reason=${outcome.reason}"
      )
    }
    outcome
  }
}
