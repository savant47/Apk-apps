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
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Direct HTTP extractor layer for MySeed, Byse, VOE, Vidara, and StreamTape families.
 * - Detects family from fetched page content (not only domain) and caches family per host.
 * - 8s HTTP timeout, 12s total budget per server, no WebView created.
 * - Strictly Android 7 / API 24-25 compatible (android.util.Base64 and javax.crypto only, no java.time).
 */
object DirectHttpExtractors {
  const val HTTP_TIMEOUT_MS = 8_000L
  const val TOTAL_BUDGET_MS = 12_000L
  const val VOE_ATTEMPT_TIMEOUT_MS = 4_000L
  const val VOE_TOTAL_BUDGET_MS = 8_000L
  private const val DEFAULT_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
  private val hostFamilyCache = ConcurrentHashMap<String, String>()
  private val sessionResolvedCache = ConcurrentHashMap<String, ExtractOutcome>()
  private val gatedHostsSession = ConcurrentHashMap.newKeySet<String>()
  val SUPPORTED_EXTRACTOR_FAMILIES = setOf("voe", "byse", "vidara", "streamtape", "myseed", "direct")

  fun isDirectMediaUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim().lowercase()
    if (!clean.startsWith("http://") && !clean.startsWith("https://")) return false
    if (clean.contains("dl365s.com/download/")) return true
    val pathOnly = clean.substringBefore('?').substringBefore('#')
    return pathOnly.endsWith(".mp4") || pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mpd")
  }

  fun isVoeHost(host: String): Boolean {
    val clean = host.trim().lowercase().removePrefix("www.")
    if (clean.isBlank()) return false
    return clean == "voe.sx" ||
      clean.endsWith(".voe.sx") ||
      clean.startsWith("voe.") ||
      clean.contains("voe-network") ||
      clean.contains("voedelivery") ||
      clean.contains("voeunblock") ||
      clean.contains("voe.to") ||
      clean.contains("jilliandescribecompany") ||
      clean.contains("mikaylaarealike") ||
      clean.contains("christopheruntilpoint")
  }

  fun clearSessionCache() {
    sessionResolvedCache.clear()
    gatedHostsSession.clear()
  }

  fun isHostGatedForSession(host: String): Boolean {
    val clean = host.trim().lowercase().removePrefix("www.")
    return clean.isNotBlank() && gatedHostsSession.contains(clean)
  }

  fun markHostGatedForSession(host: String) {
    val clean = host.trim().lowercase().removePrefix("www.")
    if (clean.isNotBlank()) gatedHostsSession.add(clean)
  }

  fun hasSupportedExtractor(embedUrl: String): Boolean {
    val clean = unescapeHtmlEntities(embedUrl).trim()
    if (!clean.startsWith("http", ignoreCase = true)) return false
    if (isDirectMediaUrl(clean)) return true
    if (ServerRanker.isMySeedVidsPhp(clean)) return true
    val host = hostOf(clean)
    if (host.isBlank()) return false
    if (isVoeHost(host) || isByseHost(host) || isVidaraHost(host)) return true
    if (host.contains("streamtape")) return true
    return hostFamilyCache[host] in SUPPORTED_EXTRACTOR_FAMILIES
  }

  private val byseKnownHosts = setOf(
    "bysezejataos.com",
    "bysebuho.com",
    "bysevepoin.com",
    "byseqekaho.com",
    "byse.sx"
  )
  private val vidaraHostTokens = listOf(
    "vidara", "vidaraa", "vidarax", "vidaratem", "vidaraw", "vidavaca", "vidaarax"
  )

  private val redirectHrefRegex = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]\s*;?""")
  private val jsonScriptRegex = Regex("""<script[^>]*type=['"]application/json['"][^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val streamTapeRegex = Regex("""document\.getElementById\('norobotlink'\)\.innerHTML\s*=\s*(.+?);""")
  private val singleQuotedRegex = Regex("""'([^']*)'""")
  private val titleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val iframeSrcRegex = Regex("""<iframe[^>]+src=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
  private val sourceSrcRegex = Regex("""<source[^>]+src=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
  private val videoBlockRegex = Regex("""<video\b[^>]*>(.*?)</video>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
  private val mp4UrlRegex = Regex("""https?://[^\s"'<>]+\.mp4(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
  private val mySeedDataLinkRegex = Regex("""data-link=['"]([^'"]*vids\.php\?t=[^'"]+|https?://m\.myseed\.pics/vid/\?id=[^'"]+)['"]""", RegexOption.IGNORE_CASE)
  private val byseAssetRegex = Regex("""assets/index-[^"']+\.js""", RegexOption.IGNORE_CASE)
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

  private val voeClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(VOE_ATTEMPT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(VOE_ATTEMPT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(VOE_ATTEMPT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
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
    val isContentUnavailable: Boolean = false,
    val isGated: Boolean = false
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

  private fun isByseHost(host: String): Boolean {
    val clean = host.trim().lowercase().removePrefix("www.")
    if (clean.isBlank()) return false
    return byseKnownHosts.any { clean == it || clean.endsWith(".$it") } || clean.startsWith("byse")
  }

  private fun isVidaraHost(host: String): Boolean {
    val clean = host.trim().lowercase().removePrefix("www.")
    if (clean.isBlank()) return false
    return vidaraHostTokens.any { token -> clean.contains(token) }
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

  internal fun base64UrlDecodeBytes(raw: String): ByteArray {
    var clean = raw.trim().replace('-', '+').replace('_', '/')
    val rem = clean.length % 4
    if (rem == 2) clean += "==" else if (rem == 3) clean += "="
    return try {
      Base64.decode(clean, Base64.NO_WRAP)
    } catch (_: Throwable) {
      Base64.decode(raw.trim(), Base64.URL_SAFE)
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

  private val voeTokenMaskRegex = Regex("""([?&]t=)[^&#]*""")

  private fun maskTokenParam(rawUrl: String): String {
    return voeTokenMaskRegex.replace(rawUrl.trim()) { "${it.groupValues[1]}***" }
  }

  private fun fetchPageWithStatus(
    url: String,
    referer: String,
    userAgent: String,
    extraHeaders: Map<String, String> = emptyMap(),
    logMySeedSent: Boolean = false,
    httpClient: OkHttpClient = client
  ): Triple<Int, String, String>? {
    return try {
      val req = Request.Builder()
        .url(url)
        .get()
        .header("User-Agent", userAgent.ifBlank { DEFAULT_UA })
        .apply {
          if (referer.isNotBlank()) header("Referer", referer)
          for ((k, v) in extraHeaders) header(k, v)
        }
        .build()
      if (logMySeedSent) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] myseed sent=${maskTokenParam(req.url.toString())}")
      }
      httpClient.newCall(req).execute().use { resp ->
        val finalUrl = resp.request.url.toString()
        val body = resp.body?.string().orEmpty()
        Triple(resp.code, finalUrl, body)
      }
    } catch (_: Throwable) {
      null
    }
  }

  /**
   * Part A: Byse direct extractor (ByseSX algorithm).
   * Step 1: GET /api/videos/{code}/embed/details with accept: application/json.
   * Step 2: GET {embedBase}/api/videos/{code}/embed/playback with embed headers.
   * Step 3: AES/GCM/NoPadding decrypt playback payload -> sources[0].url.
   */
  private fun tryByse(embedUrl: String, userAgent: String): ExtractOutcome? {
    return try {
      val uri = URI(embedUrl.trim())
      val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
      val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
      val rawCode = uri.rawPath.orEmpty().trimEnd('/').substringAfterLast('/').substringBefore('?').trim()
      val code = try { URLDecoder.decode(rawCode, "UTF-8") } catch (_: Throwable) { rawCode }
      if (code.isBlank()) return ExtractOutcome(family = "byse", reason = "no_match")

      val ua = userAgent.ifBlank { DEFAULT_UA }
      val detailsUrl = "$scheme://$host/api/videos/$code/embed/details"
      val t1 = SystemClock.elapsedRealtime()
      val detailsResp = fetchPageWithStatus(
        url = detailsUrl,
        referer = "",
        userAgent = ua,
        extraHeaders = mapOf(
          "accept" to "application/json",
          "accept-language" to "en-US,en;q=0.5"
        )
      )
      val dMs = (SystemClock.elapsedRealtime() - t1).coerceAtLeast(0L)
      if (detailsResp == null) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=details status=fail t=${dMs}ms")
        return ExtractOutcome(family = "byse", reason = "no_match")
      }
      AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=details status=${detailsResp.first} t=${dMs}ms")
      if (detailsResp.first !in 200..299 || !detailsResp.third.trimStart().startsWith("{")) {
        return ExtractOutcome(family = "byse", reason = "no_match")
      }

      val embedFrameUrl = JSONObject(detailsResp.third).optString("embed_frame_url").trim()
      if (!embedFrameUrl.startsWith("http", ignoreCase = true)) {
        return ExtractOutcome(family = "byse", reason = "no_match")
      }
      val embedBase = originOf(embedFrameUrl)
      if (embedBase.isBlank()) return ExtractOutcome(family = "byse", reason = "no_match")

      val playbackUrl = "$embedBase/api/videos/$code/embed/playback"
      val t2 = SystemClock.elapsedRealtime()
      val playbackResp = fetchPageWithStatus(
        url = playbackUrl,
        referer = embedFrameUrl,
        userAgent = ua,
        extraHeaders = mapOf(
          "accept" to "*/*",
          "accept-language" to "en-US,en;q=0.5",
          "priority" to "u=1, i",
          "x-embed-parent" to embedUrl
        )
      )
      val pMs = (SystemClock.elapsedRealtime() - t2).coerceAtLeast(0L)
      if (playbackResp == null) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=playback status=fail t=${pMs}ms")
        return ExtractOutcome(family = "byse", reason = "gated", isGated = true)
      }
      AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=playback status=${playbackResp.first} t=${pMs}ms")
      val pBody = playbackResp.third
      if (playbackResp.first == 403 || playbackResp.first == 405 || isCloudflareChallenge(pBody) || !pBody.trimStart().startsWith("{")) {
        return ExtractOutcome(family = "byse", reason = "gated", isGated = true)
      }

      val t3 = SystemClock.elapsedRealtime()
      val playbackObj = JSONObject(pBody).optJSONObject("playback")
      if (playbackObj == null) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=decrypt status=fail t=0ms")
        return ExtractOutcome(family = "byse", reason = "parse_error")
      }
      val keyParts = playbackObj.optJSONArray("key_parts")
      val ivB64 = playbackObj.optString("iv").trim()
      val payloadB64 = playbackObj.optString("payload").trim()
      if (keyParts == null || keyParts.length() < 2 || ivB64.isBlank() || payloadB64.isBlank()) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=decrypt status=fail t=0ms")
        return ExtractOutcome(family = "byse", reason = "parse_error")
      }

      val keyBytes = base64UrlDecodeBytes(keyParts.getString(0)) + base64UrlDecodeBytes(keyParts.getString(1))
      val ivBytes = base64UrlDecodeBytes(ivB64)
      val dataBytes = base64UrlDecodeBytes(payloadB64)

      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(
        Cipher.DECRYPT_MODE,
        SecretKeySpec(keyBytes, "AES"),
        GCMParameterSpec(128, ivBytes)
      )
      val plaintext = String(cipher.doFinal(dataBytes), Charsets.UTF_8)
      val decMs = (SystemClock.elapsedRealtime() - t3).coerceAtLeast(0L)
      val sources = JSONObject(plaintext).optJSONArray("sources")
      val streamUrl = sources?.optJSONObject(0)?.optString("url")?.trim().orEmpty()
      if (!streamUrl.startsWith("http", ignoreCase = true)) {
        AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=decrypt status=fail t=${decMs}ms")
        return ExtractOutcome(family = "byse", reason = "no_match")
      }
      AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=decrypt status=ok t=${decMs}ms")
      val kind = if (streamUrl.lowercase().contains(".m3u8")) "hls" else "mp4"
      val byseOrigin = "$scheme://$host"
      ExtractOutcome(
        resolution = DirectStreamResolution(
          primaryStreamUrl = streamUrl,
          refererUrl = byseOrigin,
          originUrl = byseOrigin
        ),
        family = "byse",
        kind = kind,
        reason = "ok"
      )
    } catch (_: Throwable) {
      AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse step=decrypt status=fail t=0ms")
      ExtractOutcome(family = "byse", reason = "parse_error")
    }
  }

  private fun extractQueryParam(url: String, key: String): String {
    val q = url.substringAfter('?', "").substringBefore('#')
    if (q.isBlank()) return ""
    for (pair in q.split('&')) {
      val eq = pair.indexOf('=')
      if (eq > 0 && pair.substring(0, eq) == key) {
        return pair.substring(eq + 1)
      }
    }
    return ""
  }

  /**
   * Plain-HTTP MySeed (vids.php -> d.myseed.tv player-gateway -> direct .mp4).
   * Always runs fresh (never caches the tokenized mp4 URL) and self-heals missing/short ?t= tokens.
   */
  private fun tryMySeed(embedUrl: String, refererUrl: String, userAgent: String): ExtractOutcome? {
    val pathOnly = embedUrl.lowercase().substringBefore('?').substringBefore('#')
    if (!pathOnly.endsWith("vids.php")) return null
    return try {
      var effectiveVidsUrl = unescapeHtmlEntities(embedUrl).trim()
      var tokenVal = extractQueryParam(effectiveVidsUrl, "t")
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] myseed token=${if (tokenVal.length >= 16) "present" else "missing"} len=${tokenVal.length}"
      )

      // Self-heal missing or truncated ?t= token by re-fetching the ArabSeed watch page
      if (tokenVal.length < 16 && refererUrl.startsWith("http", ignoreCase = true)) {
        val watchPage = fetchPageWithStatus(refererUrl, "https://myseed.sbs/", userAgent)
        if (watchPage != null && watchPage.first in 200..299) {
          val freshRel = unescapeHtmlEntities(
            mySeedDataLinkRegex.find(watchPage.third)?.groupValues?.getOrNull(1).orEmpty()
          ).trim()
          if (freshRel.isNotBlank()) {
            effectiveVidsUrl = resolveRelative(watchPage.second, freshRel)
            tokenVal = extractQueryParam(effectiveVidsUrl, "t")
            AppDiagnosticsLogger.log(
              "EXTRACT",
              "[EXTRACT] myseed token=${if (tokenVal.length >= 16) "present" else "missing"} len=${tokenVal.length}"
            )
          }
        }
        if (tokenVal.length < 16) {
          return ExtractOutcome(family = "myseed", reason = "no_match")
        }
      }

      AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] myseed url=${maskTokenParam(effectiveVidsUrl)}")
      var page = fetchPageWithStatus(
        url = effectiveVidsUrl,
        referer = refererUrl.ifBlank { "https://myseed.sbs/" },
        userAgent = userAgent,
        logMySeedSent = true
      ) ?: return ExtractOutcome(family = "myseed", reason = "no_match")
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] myseed step=vids status=${page.first} bytes=${page.third.length} url=${hostAndPath(page.second)}"
      )
      // Re-fetch /watch/ once if vids.php answers HTTP 410 (e.g. 30-byte "Link expired or access denied")
      if (page.first == 410) {
        val freshUrl = if (refererUrl.startsWith("http", ignoreCase = true)) {
          val watchPage = fetchPageWithStatus(refererUrl, "https://myseed.sbs/", userAgent)
          if (watchPage != null && watchPage.first in 200..299) {
            val freshRel = unescapeHtmlEntities(
              mySeedDataLinkRegex.find(watchPage.third)?.groupValues?.getOrNull(1).orEmpty()
            ).trim()
            if (freshRel.isNotBlank()) {
              val resolved = resolveRelative(watchPage.second, freshRel)
              ArabSeedClient.unwrapMySeedEmbedUrl(resolved).takeIf { it.isNotBlank() } ?: resolved
            } else null
          } else null
        } else null

        if (!freshUrl.isNullOrBlank()) {
          effectiveVidsUrl = freshUrl
          AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] myseed retry_410 url=${maskTokenParam(effectiveVidsUrl)}")
          val retryPage = fetchPageWithStatus(
            url = effectiveVidsUrl,
            referer = refererUrl.ifBlank { "https://myseed.sbs/" },
            userAgent = userAgent,
            logMySeedSent = true
          )
          if (retryPage == null || retryPage.first == 410 || retryPage.first == 403 || retryPage.third.trim().isEmpty()) {
            val code = retryPage?.first ?: 410
            ServerRanker.demoteForSession(embedUrl, reason = "myseed_410_fresh", httpStatus = code)
            return ExtractOutcome(family = "myseed", reason = "http_$code", isContentUnavailable = true)
          }
          page = retryPage
          AppDiagnosticsLogger.log(
            "EXTRACT",
            "[EXTRACT] myseed step=vids_retry status=${page.first} bytes=${page.third.length} url=${hostAndPath(page.second)}"
          )
        } else {
          ServerRanker.demoteForSession(embedUrl, reason = "myseed_410", httpStatus = 410)
          return ExtractOutcome(family = "myseed", reason = "http_410", isContentUnavailable = true)
        }
      }
      if (page.first == 404 || page.first == 403 || (page.first == 200 && page.third.trim().isEmpty())) {
        if (page.first == 403 || page.first == 200) {
          ServerRanker.demoteForSession(embedUrl, reason = "http_${page.first}", httpStatus = page.first)
        }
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

  private suspend fun tryVoeFromUrl(
    embedUrl: String,
    refererUrl: String,
    userAgent: String
  ): ExtractOutcome = withTimeoutOrNull(VOE_TOTAL_BUDGET_MS) {
    val origHost = hostOf(embedUrl)
    val start1 = SystemClock.elapsedRealtime()
    val firstFetch = fetchPageWithStatus(
      url = embedUrl,
      referer = refererUrl,
      userAgent = userAgent,
      httpClient = voeClient
    )
    val elapsed1 = (SystemClock.elapsedRealtime() - start1).coerceAtLeast(0L)
    val firstFinalUrl = firstFetch?.second ?: embedUrl
    val firstFinalHost = hostOf(firstFinalUrl).ifBlank { origHost }
    if (firstFetch != null && firstFinalHost != origHost) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[VOE_REDIRECT] from=$origHost to=$firstFinalHost followed=true"
      )
    }

    var targetUrl = firstFinalUrl
    var statusCode = firstFetch?.first ?: 0
    var body = firstFetch?.third.orEmpty()
    var elapsedMs = elapsed1

    // Follow JS window.location.href redirect stub when HTTP GET returned 200 with a script redirect
    val redir = unescapeHtmlEntities(
      redirectHrefRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
    ).trim()
    if (redir.startsWith("http", ignoreCase = true)) {
      val redirFromHost = hostOf(targetUrl).ifBlank { origHost }
      val redirStart = SystemClock.elapsedRealtime()
      val fetched = fetchPageWithStatus(
        url = redir,
        referer = refererUrl.ifBlank { targetUrl },
        userAgent = userAgent,
        httpClient = voeClient
      )
      elapsedMs = (SystemClock.elapsedRealtime() - redirStart).coerceAtLeast(0L)
      val followed = fetched != null
      val redirToHost = hostOf(fetched?.second ?: redir)
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[VOE_REDIRECT] from=$redirFromHost to=$redirToHost followed=$followed"
      )
      if (fetched != null) {
        statusCode = fetched.first
        targetUrl = fetched.second
        body = fetched.third
      }
    } else if (firstFinalHost == origHost) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[VOE_REDIRECT] from=$origHost to=$firstFinalHost followed=false"
      )
    }

    // Retry ONCE immediately against the final redirected URL on status 0 or 404
    if ((statusCode == 0 || statusCode == 404) && targetUrl.startsWith("http", ignoreCase = true)) {
      val retryStart = SystemClock.elapsedRealtime()
      val retryFetch = fetchPageWithStatus(
        url = targetUrl,
        referer = refererUrl.ifBlank { embedUrl },
        userAgent = userAgent,
        httpClient = voeClient
      )
      elapsedMs = (SystemClock.elapsedRealtime() - retryStart).coerceAtLeast(0L)
      if (retryFetch != null) {
        statusCode = retryFetch.first
        targetUrl = retryFetch.second
        body = retryFetch.third
        val retryRedir = unescapeHtmlEntities(
          redirectHrefRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
        ).trim()
        if (retryRedir.startsWith("http", ignoreCase = true)) {
          val fromH = hostOf(targetUrl)
          val rrStart = SystemClock.elapsedRealtime()
          val rrFetch = fetchPageWithStatus(
            url = retryRedir,
            referer = targetUrl,
            userAgent = userAgent,
            httpClient = voeClient
          )
          elapsedMs = (SystemClock.elapsedRealtime() - rrStart).coerceAtLeast(0L)
          AppDiagnosticsLogger.log(
            "EXTRACT",
            "[VOE_REDIRECT] from=$fromH to=${hostOf(rrFetch?.second ?: retryRedir)} followed=${rrFetch != null}"
          )
          if (rrFetch != null) {
            statusCode = rrFetch.first
            targetUrl = rrFetch.second
            body = rrFetch.third
          }
        }
      }
    }

    tryVoe(targetUrl, statusCode, body, refererUrl, userAgent, elapsedMs)
      ?: ExtractOutcome(family = "voe", reason = if (statusCode == 0 || statusCode == 404) "http_$statusCode" else "no_match")
  } ?: ExtractOutcome(family = "voe", reason = "timeout")

  private fun tryVoe(
    embedUrl: String,
    initialStatus: Int,
    initialBody: String,
    refererUrl: String,
    userAgent: String,
    fetchElapsedMs: Long = 0L
  ): ExtractOutcome? {
    return try {
      var targetUrl = embedUrl
      var statusCode = initialStatus
      var body = initialBody
      var elapsedMs = fetchElapsedMs
      val redir = unescapeHtmlEntities(
        redirectHrefRegex.find(body)?.groupValues?.getOrNull(1).orEmpty()
      ).trim()
      if (redir.startsWith("http", ignoreCase = true)) {
        val redirFromHost = hostOf(targetUrl)
        val redirStart = SystemClock.elapsedRealtime()
        val fetched = fetchPageWithStatus(
          url = redir,
          referer = refererUrl.ifBlank { embedUrl },
          userAgent = userAgent,
          httpClient = voeClient
        )
        elapsedMs = (SystemClock.elapsedRealtime() - redirStart).coerceAtLeast(0L)
        val followed = fetched != null
        AppDiagnosticsLogger.log(
          "EXTRACT",
          "[VOE_REDIRECT] from=$redirFromHost to=${hostOf(fetched?.second ?: redir)} followed=$followed"
        )
        if (fetched != null) {
          statusCode = fetched.first
          targetUrl = fetched.second
          body = fetched.third
        }
      }
      if (isCloudflareChallenge(body)) {
        AppDiagnosticsLogger.log(
          "EXTRACT",
          "[EXTRACT] voe status=$statusCode bytes=${body.length} json=missing t=${elapsedMs}ms"
        )
        return ExtractOutcome(family = "voe", reason = "cloudflare", isCloudflare = true)
      }
      val scriptMatch = jsonScriptRegex.find(body)
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] voe status=$statusCode bytes=${body.length} json=${if (scriptMatch != null) "found" else "missing"} t=${elapsedMs}ms"
      )
      if (scriptMatch == null) return null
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
    val host = hostOf(embedUrl)
    // Part D: strictly guard Vidara extractor to Vidara-family hosts only
    if (!isVidaraHost(host)) return null
    return try {
      val uri = URI(embedUrl.trim())
      val scheme = uri.scheme?.takeIf { it.isNotBlank() } ?: "https"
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
    val cleanEmbed = unescapeHtmlEntities(embedUrl).trim()
    val host = hostOf(cleanEmbed)
    val labelName = serverName.ifBlank { host.ifBlank { "server" } }
    val portalLabel = portalId.ifBlank { "-" }

    AppDiagnosticsLogger.log(
      "EXTRACT",
      "[EXTRACT] server=$labelName portal=$portalLabel host=$host open=${hostAndPath(cleanEmbed)}"
    )
    Bug407Helpers.logExtractRoute(
      host = host,
      route = when {
        isDirectMediaUrl(cleanEmbed) -> "direct_media"
        ServerRanker.isMySeedVidsPhp(cleanEmbed) -> "myseed_http"
        isByseHost(host) -> "byse_api"
        isVidaraHost(host) -> "vidara_api"
        isVoeHost(host) -> "voe_http"
        else -> "capture_or_embed"
      }
    )

    if (!cleanEmbed.startsWith("http", ignoreCase = true)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName family=legacy result=failed reason=not_attempted"
      )
      return@withContext ExtractOutcome(family = "legacy", reason = "not_attempted")
    }

    // 3.1 Direct media URLs must never be fetched or extracted as HTML pages
    if (isDirectMediaUrl(cleanEmbed)) {
      val kind = if (cleanEmbed.lowercase().contains(".m3u8")) "hls" else "mp4"
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName portal=$portalLabel family=direct result=ok kind=$kind reason=direct_media_url"
      )
      return@withContext ExtractOutcome(
        resolution = DirectStreamResolution(
          primaryStreamUrl = cleanEmbed,
          refererUrl = refererUrl,
          originUrl = originOf(refererUrl)
        ),
        family = "direct",
        kind = kind,
        reason = "direct_media_url"
      )
    }

    // 3.3 Reuse resolved result for this server within the current session (never cache expiring myseed vids.php)
    val cacheKey = cleanEmbed.lowercase()
    val isMySeed = ServerRanker.isMySeedVidsPhp(cleanEmbed)
    if (!isMySeed) {
      sessionResolvedCache[cacheKey]?.let { cached ->
        AppDiagnosticsLogger.log(
          "EXTRACT",
          "[EXTRACT] server=$labelName portal=$portalLabel family=${cached.family} result=cache_hit kind=${cached.kind}"
        )
        return@withContext cached
      }
    }

    if (ServerRanker.isDemotedForSession(cleanEmbed)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] server=$labelName family=demoted result=skipped reason=session_demoted"
      )
      return@withContext ExtractOutcome(family = "demoted", reason = "session_demoted", isContentUnavailable = true)
    }

    if (isHostGatedForSession(host)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT_SKIP] host=$host reason=gated"
      )
      return@withContext ExtractOutcome(family = "gated", reason = "gated", isGated = true)
    }

    if (!hasSupportedExtractor(cleanEmbed)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT_SKIP] host=$host reason=no_extractor"
      )
      return@withContext ExtractOutcome(family = "skip", reason = "no_extractor")
    }

    val startMs = SystemClock.elapsedRealtime()
    val outcome = withTimeoutOrNull(TOTAL_BUDGET_MS) {
      try {
        // 1. MySeed vids.php (two fresh plain HTTP GETs, never cached)
        tryMySeed(cleanEmbed, refererUrl, userAgent)?.let { msRes ->
          if (msRes.resolution.primaryStreamUrl.isNotBlank() || msRes.isContentUnavailable) {
            return@withTimeoutOrNull msRes
          }
          AppDiagnosticsLogger.log(
            "EXTRACT",
            "[EXTRACT] server=$labelName family=myseed result=failed reason=${msRes.reason}"
          )
        }

        // 2. Known Byse hosts (direct ByseSX details -> playback -> AES/GCM decrypt)
        val cachedFamily = if (host.isNotBlank()) hostFamilyCache[host] else null
        if (isByseHost(host) || cachedFamily == "byse") {
          tryByse(cleanEmbed, userAgent)?.let {
            if (it.resolution.primaryStreamUrl.isNotBlank()) {
              if (host.isNotBlank()) hostFamilyCache[host] = "byse"
              return@withTimeoutOrNull it
            }
            if (it.isGated) {
              if (host.isNotBlank()) markHostGatedForSession(host)
              AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse result=skipped reason=gated")
              return@withTimeoutOrNull ExtractOutcome(family = "byse", reason = "gated", isGated = true)
            }
          }
        }

        // 3. Strictly Vidara-family hosts only
        if (isVidaraHost(host)) {
          tryVidara(cleanEmbed, refererUrl, userAgent)?.let {
            if (it.resolution.primaryStreamUrl.isNotBlank() || it.isContentUnavailable) {
              if (host.isNotBlank()) hostFamilyCache[host] = "vidara"
              return@withTimeoutOrNull it
            }
          }
        }

        // 4. VOE-family hosts: resolve rotated domain first with 4s/attempt & 8s total cap
        if (isVoeHost(host) || cachedFamily == "voe") {
          val voeOutcome = tryVoeFromUrl(cleanEmbed, refererUrl, userAgent)
          if (voeOutcome.resolution.primaryStreamUrl.isNotBlank() && host.isNotBlank()) {
            hostFamilyCache[host] = "voe"
          }
          return@withTimeoutOrNull voeOutcome
        }

        val fetchedStartMs = SystemClock.elapsedRealtime()
        val fetched = fetchPageWithStatus(cleanEmbed, refererUrl, userAgent)
        val fetchedElapsedMs = (SystemClock.elapsedRealtime() - fetchedStartMs).coerceAtLeast(0L)
        val fetchedStatus = fetched?.first ?: 0
        if (fetched != null && fetched.first == 404 && isVidaraHost(host)) {
          return@withTimeoutOrNull ExtractOutcome(family = "vidara", reason = "content_unavailable", isContentUnavailable = true)
        }
        if (fetched != null && (fetched.first == 410 || fetched.first == 403 || (fetched.first == 200 && fetched.third.trim().isEmpty()))) {
          ServerRanker.demoteForSession(cleanEmbed, reason = "http_${fetched.first}", httpStatus = fetched.first)
          return@withTimeoutOrNull ExtractOutcome(family = cachedFamily ?: "legacy", reason = "http_${fetched.first}", isContentUnavailable = true)
        }
        val effectiveUrl = fetched?.second ?: cleanEmbed
        val body = fetched?.third.orEmpty()

        if (isCloudflareChallenge(body)) {
          return@withTimeoutOrNull ExtractOutcome(family = cachedFamily ?: "voe", reason = "cloudflare", isCloudflare = true)
        }

        // Content-detected Byse SPA marker
        if (!isByseHost(host) && byseAssetRegex.containsMatchIn(body)) {
          tryByse(effectiveUrl, userAgent)?.let {
            if (it.resolution.primaryStreamUrl.isNotBlank()) {
              if (host.isNotBlank()) hostFamilyCache[host] = "byse"
              return@withTimeoutOrNull it
            }
            if (it.isGated) {
              if (host.isNotBlank()) markHostGatedForSession(host)
              val effHostGated = hostOf(effectiveUrl)
              if (effHostGated.isNotBlank()) markHostGatedForSession(effHostGated)
              AppDiagnosticsLogger.log("EXTRACT", "[EXTRACT] byse result=skipped reason=gated")
              return@withTimeoutOrNull ExtractOutcome(family = "byse", reason = "gated", isGated = true)
            }
          }
        }

        if (cachedFamily == "streamtape") {
          tryStreamTape(effectiveUrl, body)?.let { if (it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it }
        } else if (cachedFamily == "voe" && isVoeHost(hostOf(effectiveUrl).ifBlank { host })) {
          tryVoe(effectiveUrl, fetchedStatus, body, refererUrl, userAgent, fetchedElapsedMs)?.let {
            if (it.isCloudflare || it.resolution.primaryStreamUrl.isNotBlank()) return@withTimeoutOrNull it
          }
        }

        tryStreamTape(effectiveUrl, body)?.let {
          if (it.resolution.primaryStreamUrl.isNotBlank()) {
            if (host.isNotBlank()) hostFamilyCache[host] = "streamtape"
            return@withTimeoutOrNull it
          }
        }

        // 3.2 Run tryVoe strictly on voe-family hosts only
        val effHost = hostOf(effectiveUrl).ifBlank { host }
        if (isVoeHost(effHost)) {
          tryVoe(effectiveUrl, fetchedStatus, body, refererUrl, userAgent, fetchedElapsedMs)?.let {
            if (it.isCloudflare) return@withTimeoutOrNull it
            if (it.resolution.primaryStreamUrl.isNotBlank()) {
              if (host.isNotBlank()) hostFamilyCache[host] = "voe"
              return@withTimeoutOrNull it
            }
          }
        } else {
          AppDiagnosticsLogger.log(
            "EXTRACT",
            "[EXTRACT] server=$labelName portal=$portalLabel family=skip reason=host_not_voe host=$effHost"
          )
        }

        ExtractOutcome(family = "legacy", reason = "no_match")
      } catch (_: Throwable) {
        ExtractOutcome(family = "legacy", reason = "parse_error")
      }
    } ?: ExtractOutcome(family = "legacy", reason = "timeout")

    val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    if (outcome.resolution.primaryStreamUrl.isNotBlank()) {
      if (!isMySeed) {
        sessionResolvedCache[cacheKey] = outcome
      }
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
