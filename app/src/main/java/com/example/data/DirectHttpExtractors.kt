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
 * Direct HTTP extractor layer for MySeed, VOE, Vidara, and StreamTape families.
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
  private val iframeSrcRegex = Regex("""<iframe[^>]+src=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
  private val sourceSrcRegex = Regex("""<source[^>]+src=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
  private val videoBlockRegex = Regex("""<video\b[^>]*>(.*?)</video>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val mp4UrlRegex = Regex("""https?://[^\s"'<>]+\.mp4(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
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
    val isCloudflare: Boolean = false,
    val isContentUnavailable: Boolean = false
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

  private fun unescapeHtmlEntities(raw: String): String {
    if (raw.isBlank() || !raw.contains('&')) return raw
    return raw
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&#x2F;", "/", ignoreCase = true)
      .replace("&nbsp;", " ")
  }

  private fun resolveRelative(baseUrl: String, target: String): String {
    val clean = unescapeHtmlEntities(target).trim()
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
      return clean
    }
    return try {
      URI(baseUrl).resolve(clean).toString()
    } catch (_: Throwable) {
      clean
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
      var s = rot13(encoded)
      for (token in voeJunkTokens) {
        s = s.replace(token, "_")
      }
      s = s.replace("_", "")
      s = decodeBase64Safe(s)
      val shifted = StringBuilder(s.length)
      for (c in s) {
        shifted.append((c.code - 3).toChar())
      }
      val reversed = shifted.reverse().toString()
      decodeBase64Safe(reversed)
    } catch (_: Throwable) {
      null
    }
  }

  private fun fetchPageWithStatus(url: String, referer: String, userAgent: String): Triple<Int, String, String>? {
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
        Triple(resp.code, finalUrl, body)
      }
    } catch (_: Throwable) {
      null
    }
  }

  /**
   * Part A: Plain-HTTP MySeed (vids.php -> d.myseed.tv player-gateway -> direct .mp4).
   * Plays with Referer: https://d.myseed.tv/ and Origin: https://d.myseed.tv.
   * Always runs fresh (never caches the tokenized mp4 URL).
   */
  private fun tryMySeed(embedUrl: String, refererUrl: String, userAgent: String): ExtractOutcome? {
    val pathOnly = embedUrl.lowercase().substringBefore('?').substringBefore('#')
    if (!pathOnly.endsWith("vids.php")) return null
    return try {
      val page = fetchPageWithStatus(embedUrl, refererUrl.ifBlank { "https://myseed.sbs/" }, userAgent)
        ?: return ExtractOutcome(family = "myseed", reason = "no_match")
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] myseed step=vids status=${page.first} bytes=${page.third.length} url=${hostAndPath(page.second)}"
      )
      if (page.first == 404) {
        return ExtractOutcome(family = "myseed", reason = "content_unavailable", isContentUnavailable = true)
      }
      val iframeRaw = unescapeHtmlEntities(
        iframeSrcRegex.find(page.third)?.groupValues?.getOrNull(1).orEmpty()
      ).trim()
      if (iframeRaw.isBlank()) {
        return ExtractOutcome(family = "myseed", reason = "no_match")
      }
      val gatewayUrl = resolveRelative(page.second, iframeRaw)
      val gwPage = fetchPageWithStatus(gatewayUrl, "https://myseed.sbs/", userAgent)
        ?: return ExtractOutcome(family = "myseed", reason = "parse_error")
      val gwBody = gwPage.third
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] myseed step=gateway status=${gwPage.first} bytes=${gwBody.length} url=${hostAndPath(gwPage.second)}"
      )
      if (gwPage.first == 404 || gwBody.trim().length < 64 || gwBody.contains("File was deleted", ignoreCase = true)) {
        return ExtractOutcome(family = "myseed", reason = "content_unavailable", isContentUnavailable = true)
      }
      val videoBlock = videoBlockRegex.find(gwBody)?.groupValues?.getOrNull(1).orEmpty().ifBlank { gwBody }
      val sourceRaw = unescapeHtmlEntities(
        sourceSrcRegex.find(videoBlock)?.groupValues?.getOrNull(1).orEmpty()
      ).trim()
      val mp4Candidate = if (sourceRaw.isNotBlank()) {
        resolveRelative(gwPage.second, sourceRaw)
      } else {
        unescapeHtmlEntities(mp4UrlRegex.find(videoBlock)?.value.orEmpty()).trim()
      }
      if (!mp4Candidate.startsWith("http", ignoreCase = true)) {
        return ExtractOutcome(family = "myseed", reason = "no_match")
      }
      ExtractOutcome(
        resolution = DirectStreamResolution(
          primaryStreamUrl = mp4Candidate,
          refererUrl = "https://d.myseed.tv/",
          originUrl = "https://d.myseed.tv"
        ),
        family = "myseed",
        kind = "mp4",
        reason = "ok"
      )
    } catch (_: Throwable) {
      ExtractOutcome(family = "myseed", reason = "parse_error")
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
      val redir = unescapeHtmlEntities(
        redirectHrefRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
      ).trim()
      if (redir.startsWith("http", ignoreCase = true)) {
        val fetched = fetchPageWithStatus(redir, refererUrl.ifBlank { embedUrl }, userAgent)
        if (fetched != null) {
          targetUrl = fetched.second
          body = fetched.third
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
        val text = resp.body?.string().orEmpty()
        if (resp.code == 404 || text.contains("Video not found", ignoreCase = true)) {
          return ExtractOutcome(
            family = "vidara",
            reason = "content_unavailable",
            isContentUnavailable = true
          )
        }
        if (!resp.isSuccessful || !text.contains("streaming_url", ignoreCase = true)) return null
        val json = JSONObject(text)
        val streamingUrl = json.optString("streaming_url").trim()
        if (!streamingUrl.startsWith("http", ignoreCase = true)) return null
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
        // Part A: Check MySeed vids.php first (two plain HTTP GETs)
        tryMySeed(cleanEmbed, refererUrl, userAgent)?.let { msRes ->
          if (msRes.resolution.primaryStreamUrl.isNotBlank() || msRes.isContentUnavailable) {
            return@withTimeoutOrNull msRes
          }
          val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
          AppDiagnosticsLogger.log(
            "EXTRACT",
            "[EXTRACT] server=$labelName family=myseed result=failed reason=${msRes.reason}"
          )
        }

        val cachedFamily = if (host.isNotBlank()) hostFamilyCache[host] else null
        if (cachedFamily == "vidara") {
          tryVidara(cleanEmbed, refererUrl, userAgent)?.let {
            if (it.resolution.primaryStreamUrl.isNotBlank() || it.isContentUnavailable) return@withTimeoutOrNull it
          }
        }

        val fetched = fetchPageWithStatus(cleanEmbed, refererUrl, userAgent)
        if (fetched != null && fetched.first == 404) {
          return@withTimeoutOrNull ExtractOutcome(family = cachedFamily ?: "legacy", reason = "content_unavailable", isContentUnavailable = true)
        }
        val effectiveUrl = fetched?.second ?: cleanEmbed
        val body = fetched?.third.orEmpty()

        if (isCloudflareChallenge(body)) {
          return@withTimeoutOrNull ExtractOutcome(family = cachedFamily ?: "voe", reason = "cloudflare", isCloudflare = true)
        }

        if (cachedFamily == "streamtape") {
          tryStreamTape(effectiveUrl, body)?.let { if (it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it }
        } else if (cachedFamily == "voe") {
          tryVoe(effectiveUrl, body, refererUrl, userAgent)?.let {
            if (it.isCloudflare || it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it
          }
        }

        tryStreamTape(effectiveUrl, body)?.let {
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "streamtape"
            return@withTimeoutOrNull it
          }
        }

        tryVoe(effectiveUrl, body, refererUrl, userAgent)?.let {
          if (it.isCloudflare) return@withTimeoutOrNull it
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "voe"
            return@withTimeoutOrNull it
          }
        }

        tryVidara(effectiveUrl, refererUrl, userAgent)?.let {
          if (it.isContentUnavailable) return@withTimeoutOrNull it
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
