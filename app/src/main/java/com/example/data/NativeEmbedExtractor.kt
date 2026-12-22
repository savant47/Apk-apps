package com.example.data

import com.example.model.VideoQualityOption
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class ExtractedSubtitleTrack(
  val url: String,
  val label: String,
  val languageCode: String
)

data class ExtractedStream(
  val url: String,
  val referer: String,
  val origin: String,
  val userAgent: String,
  val subtitles: List<ExtractedSubtitleTrack> = emptyList(),
  val qualities: List<VideoQualityOption> = emptyList()
)

/**
 * WebView-free native stream extractor using OkHttp (strict 6s timeout),
 * [JsUnpacker], and dedicated/generic host extractors before falling back to WebView.
 */
object NativeEmbedExtractor {

  private const val DEFAULT_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val NATIVE_SUPPORTED_HOST_KEYWORDS = listOf(
    "okprimeone.", "okstream.", "vidtube.", "streamruby.", "savefiles.",
    "updown.", "mxcontent.", "firestream.", "vood78.", "cloudatacdn.",
    "acek-cdn.", "cdnz.quest", "byseraguci.", "byse.", "bysezejataos.", "vidara.",
    "reviewrate.", "seeeed.", "myseed.", "vidhls.", "vidbm.", "uqload.", "streamwish.",
    "embedwish.", "filemoon.", "filelions.", "dood.", "d000d.",
    "ds2play.", "mixdrop.", "mp4upload.", "voe.", "vidmoly.",
    "vidshare.", "lulustream.", "luluvdo."
  )

  private val DYNAMIC_SPA_ONLY_HOSTS = listOf(
    "vidfast.", "flixer.gd", "bingeapi.", "vidlink.pro",
    "2embed.", "multiembed.", "autoembed."
  )

  private val SOURCE_OBJ_PATTERN = Pattern.compile(
    "\\{[^{}]*(?:file|src|url)\\s*:\\s*[\"'](https?://[^\"'\\s<>\\\\]+)[\"'][^{}]*(?:label|res|size)\\s*:\\s*[\"']([^\"']+)[\"'][^{}]*\\}",
    Pattern.CASE_INSENSITIVE
  )

  private val JSON_FILE_PATTERN = Pattern.compile(
    "[\"'](?:file|src|hls|stream|video_url|mp4|m3u8)[\"']\\s*:\\s*[\"'](https?://[^\"'\\s<>\\\\]+)[\"']",
    Pattern.CASE_INSENSITIVE
  )

  private val JS_PROP_PATTERN = Pattern.compile(
    "(?:file|src|hls|stream|source|url)\\s*[:=]\\s*[\"'](https?://[^\"'\\s<>\\\\]+)[\"']",
    Pattern.CASE_INSENSITIVE
  )

  private val HTML_SOURCE_TAG_PATTERN = Pattern.compile(
    "<source[^>]+src\\s*=\\s*[\"']((?:https?:)?//[^\"'\\s<>\\\\]+)[\"'][^>]*>",
    Pattern.CASE_INSENSITIVE
  )

  private val M3U8_URL_PATTERN = Pattern.compile(
    "(https?://[^\"'\\s<>\\\\]+\\.m3u8[^\"'\\s<>\\\\]*)",
    Pattern.CASE_INSENSITIVE
  )

  private val MP4_URL_PATTERN = Pattern.compile(
    "(https?://[^\"'\\s<>\\\\]+\\.mp4[^\"'\\s<>\\\\]*)",
    Pattern.CASE_INSENSITIVE
  )

  private val SUBTITLE_TRACK_PATTERN = Pattern.compile(
    "(?:file|src)\\s*[:=]\\s*[\"']((?:https?:)?//[^\"'\\s<>\\\\]+\\.(?:vtt|srt)[^\"'\\s<>\\\\]*)[\"']",
    Pattern.CASE_INSENSITIVE
  )

  private val HTML_TRACK_TAG_PATTERN = Pattern.compile(
    "<track[^>]+src\\s*=\\s*[\"']((?:https?:)?//[^\"'\\s<>\\\\]+\\.(?:vtt|srt)[^\"'\\s<>\\\\]*)[\"'][^>]*>",
    Pattern.CASE_INSENSITIVE
  )

  private val NESTED_IFRAME_PATTERN = Pattern.compile(
    "<iframe[^>]+(?:src|data-src)\\s*=\\s*[\"']((?:https?:)?//[^\"'\\s<>\\\\]+)[\"']",
    Pattern.CASE_INSENSITIVE
  )

  fun isLikelyNativeExtractableHost(url: String): Boolean {
    val lower = url.trim().lowercase(Locale.US)
    if (!lower.startsWith("http")) return false
    if (DYNAMIC_SPA_ONLY_HOSTS.any { lower.contains(it) }) return false
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    if (pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mp4") || pathOnly.endsWith(".mpd")) {
      return true
    }
    return NATIVE_SUPPORTED_HOST_KEYWORDS.any { lower.contains(it) }
  }

  fun isDynamicSpaEmbedUrl(url: String): Boolean {
    val lower = url.trim().lowercase(Locale.US)
    return DYNAMIC_SPA_ONLY_HOSTS.any { lower.contains(it) }
  }

  fun extractOrigin(url: String, fallback: String = ""): String {
    return try {
      val uri = URI(url)
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$port"
      } else {
        fallback.trimEnd('/')
      }
    } catch (_: Throwable) {
      fallback.trimEnd('/')
    }
  }

  fun extract(
    embedUrl: String,
    refererUrl: String,
    baseClient: OkHttpClient,
    userAgent: String = DEFAULT_UA,
    cookieHeader: String = "",
    depth: Int = 0
  ): ExtractedStream? {
    val cleanUrl = normalizeUrl(embedUrl)
    if (!cleanUrl.startsWith("http", ignoreCase = true) || depth > 2) {
      return null
    }

    val host = HostHeaderProfileCache.extractHost(cleanUrl).ifBlank { "unknown" }
    val startMs = android.os.SystemClock.elapsedRealtime()

    if (isDynamicSpaEmbedUrl(cleanUrl)) {
      logFallback(host, "dynamic_spa_embed", startMs)
      return null
    }

    val pathOnly = cleanUrl.lowercase(Locale.US).substringBefore('?').substringBefore('#')
    if (pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mp4") || pathOnly.endsWith(".mpd")) {
      val origin = extractOrigin(refererUrl.ifBlank { cleanUrl })
      val stream = ExtractedStream(
        url = cleanUrl,
        referer = refererUrl.ifBlank { cleanUrl },
        origin = origin,
        userAgent = userAgent
      )
      logSuccess(host, stream, startMs)
      return stream
    }

    val client = baseClient.newBuilder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .writeTimeout(6, TimeUnit.SECONDS)
      .callTimeout(6, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()

    val effectiveReferer = refererUrl.ifBlank { "${extractOrigin(cleanUrl)}/" }
    val reqBuilder = Request.Builder()
      .url(cleanUrl)
      .header("User-Agent", userAgent)
      .header("Referer", effectiveReferer)
      .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
    if (cookieHeader.isNotBlank()) {
      reqBuilder.header("Cookie", cookieHeader)
    }

    val (httpCode, finalUrl, html) = try {
      client.newCall(reqBuilder.build()).execute().use { resp ->
        Triple(
          resp.code,
          resp.request.url.toString().ifBlank { cleanUrl },
          resp.body?.string().orEmpty()
        )
      }
    } catch (e: Throwable) {
      logFallback(host, e.javaClass.simpleName, startMs)
      return null
    }

    if (PayloadGuard.isErrorOrBlockedHtmlPage(httpCode, html) || html.contains("Embeds disabled", ignoreCase = true)) {
      logFallback(host, "http_${httpCode}_blocked_or_empty", startMs)
      return null
    }

    // 1. Parse directly from fetched HTML + JsUnpacker
    val extracted = extractFromHtml(
      embedUrl = finalUrl,
      html = html,
      userAgent = userAgent
    )
    if (extracted != null) {
      logSuccess(host, extracted, startMs)
      return extracted
    }

    // 2. Host-specific lightweight follow-ups (e.g., reviewrate / nested player iframe / ArabSeed intermediate embed)
    val nestedIframe = findNestedPlayerIframe(finalUrl, html)
    if (nestedIframe != null && nestedIframe != finalUrl && depth < 2) {
      val nestedResult = extract(
        embedUrl = nestedIframe,
        refererUrl = finalUrl,
        baseClient = baseClient,
        userAgent = userAgent,
        cookieHeader = cookieHeader,
        depth = depth + 1
      )
      if (nestedResult != null) {
        return nestedResult
      }
    }

    logFallback(host, "no_playable_stream", startMs)
    return null
  }

  fun extractFromHtml(
    embedUrl: String,
    html: String,
    userAgent: String = DEFAULT_UA
  ): ExtractedStream? {
    if (html.isBlank()) return null
    val combined = JsUnpacker.unpackAll(html)
    val subtitles = extractSubtitles(combined, embedUrl)
    val qualities = mutableListOf<VideoQualityOption>()
    val seenHeights = HashSet<Int>()

    // 1. Multi-quality objects: {file:"...", label:"720p"}
    val objMatcher = SOURCE_OBJ_PATTERN.matcher(combined)
    while (objMatcher.find()) {
      val url = normalizeMediaCandidate(objMatcher.group(1) ?: continue, embedUrl)
      if (url.isBlank()) continue
      val label = objMatcher.group(2).orEmpty()
      val h = Regex("([0-9]{3,4})").find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      if (h in listOf(144, 240, 360, 480, 720, 1080, 1440, 2160) && seenHeights.add(h)) {
        qualities.add(VideoQualityOption(id = h.toString(), label = "${h}p", height = h, streamUrl = url))
      }
    }

    // 2. <source src="..." size="720">
    val srcTagMatcher = HTML_SOURCE_TAG_PATTERN.matcher(combined)
    while (srcTagMatcher.find()) {
      val tag = srcTagMatcher.group(0).orEmpty()
      val url = normalizeMediaCandidate(srcTagMatcher.group(1) ?: continue, embedUrl)
      if (url.isBlank()) continue
      val h = Regex("(?:size|label|res)=[\"']?([0-9]{3,4})", RegexOption.IGNORE_CASE)
        .find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      if (h in listOf(144, 240, 360, 480, 720, 1080, 1440, 2160) && seenHeights.add(h)) {
        qualities.add(VideoQualityOption(id = h.toString(), label = "${h}p", height = h, streamUrl = url))
      }
    }

    // 3. Explicit .m3u8 candidates (prefer master.m3u8 / .urlset / playlist.m3u8)
    val m3u8Candidates = mutableListOf<String>()
    val m3u8Matcher = M3U8_URL_PATTERN.matcher(combined)
    while (m3u8Matcher.find()) {
      val candidate = normalizeMediaCandidate(m3u8Matcher.group(1) ?: continue, embedUrl)
      if (candidate.isNotBlank() && isValidStreamUrl(candidate) && candidate !in m3u8Candidates) {
        m3u8Candidates.add(candidate)
      }
    }
    if (m3u8Candidates.isNotEmpty()) {
      val chosen = m3u8Candidates.firstOrNull { u ->
        val p = u.substringBefore('?').lowercase(Locale.US)
        p.contains("master.m3u8") || p.contains(".urlset") || p.contains("playlist.m3u8")
      } ?: m3u8Candidates.first()
      return buildExtractedStream(chosen, embedUrl, userAgent, subtitles, qualities)
    }

    // 4. Explicit .mp4 candidates (skip trailers / blank / preview sprites)
    val mp4Matcher = MP4_URL_PATTERN.matcher(combined)
    while (mp4Matcher.find()) {
      val candidate = normalizeMediaCandidate(mp4Matcher.group(1) ?: continue, embedUrl)
      if (candidate.isNotBlank() &&
        isValidStreamUrl(candidate) &&
        !candidate.contains("trailer", ignoreCase = true) &&
        !candidate.contains("blank", ignoreCase = true) &&
        !candidate.contains("sample", ignoreCase = true)
      ) {
        return buildExtractedStream(candidate, embedUrl, userAgent, subtitles, qualities)
      }
    }

    // 5. Generic JSON / JS player properties (`file:`, `sources:`, `hls:`, `stream:`)
    for (pattern in listOf(JSON_FILE_PATTERN, JS_PROP_PATTERN)) {
      val m = pattern.matcher(combined)
      while (m.find()) {
        val candidate = normalizeMediaCandidate(m.group(1) ?: continue, embedUrl)
        if (candidate.isNotBlank() && isPlayablePropertyUrl(candidate)) {
          return buildExtractedStream(candidate, embedUrl, userAgent, subtitles, qualities)
        }
      }
    }

    // 6. Fallback: quality variant URL found in step 1/2
    val bestQ = qualities.sortedByDescending { it.height }.firstOrNull()?.streamUrl.orEmpty()
    if (bestQ.isNotBlank()) {
      return buildExtractedStream(bestQ, embedUrl, userAgent, subtitles, qualities)
    }

    return null
  }

  private fun buildExtractedStream(
    streamUrl: String,
    embedUrl: String,
    userAgent: String,
    subtitles: List<ExtractedSubtitleTrack>,
    qualities: List<VideoQualityOption>
  ): ExtractedStream {
    val origin = extractOrigin(embedUrl)
    return ExtractedStream(
      url = streamUrl,
      referer = embedUrl,
      origin = origin,
      userAgent = userAgent,
      subtitles = subtitles,
      qualities = qualities.sortedByDescending { it.height }
    )
  }

  private fun extractSubtitles(combinedSource: String, embedUrl: String): List<ExtractedSubtitleTrack> {
    val tracks = mutableListOf<ExtractedSubtitleTrack>()
    val seen = HashSet<String>()
    var idx = 1

    fun addTrack(rawUrl: String, contextSnippet: String) {
      val url = normalizeUrl(rawUrl, embedUrl)
      if (!url.startsWith("http", ignoreCase = true)) return
      val lower = url.lowercase(Locale.US)
      if (lower.contains("thumbnails") || lower.contains("sprite") || !seen.add(url)) return
      val label = Regex("(?:label|srclang)\\s*[:=]\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        .find(contextSnippet)?.groupValues?.get(1)?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: "ترجمة السيرفر #$idx"
      val isArabic = label.contains("arab", ignoreCase = true) ||
        label.contains("عرب", ignoreCase = true) ||
        label.equals("ar", ignoreCase = true) ||
        lower.contains(".ar.") ||
        lower.contains("arabic")
      val langCode = if (isArabic) "ar" else "en"
      tracks.add(ExtractedSubtitleTrack(url = url, label = label, languageCode = langCode))
      idx++
    }

    val m1 = SUBTITLE_TRACK_PATTERN.matcher(combinedSource)
    while (m1.find()) {
      val start = (m1.start() - 120).coerceAtLeast(0)
      val end = (m1.end() + 120).coerceAtMost(combinedSource.length)
      addTrack(m1.group(1).orEmpty(), combinedSource.substring(start, end))
    }

    val m2 = HTML_TRACK_TAG_PATTERN.matcher(combinedSource)
    while (m2.find()) {
      addTrack(m2.group(1).orEmpty(), m2.group(0).orEmpty())
    }

    return tracks
  }

  private fun findNestedPlayerIframe(baseUrl: String, html: String): String? {
    val m = NESTED_IFRAME_PATTERN.matcher(html)
    while (m.find()) {
      val raw = m.group(1)?.trim().orEmpty()
      val abs = normalizeUrl(raw, baseUrl)
      val lower = abs.lowercase(Locale.US)
      if (!abs.startsWith("http")) continue
      if (lower.contains("recaptcha") || lower.contains("hcaptcha") || lower.contains("ads") || lower.contains("facebook")) {
        continue
      }
      if (isLikelyNativeExtractableHost(abs) || lower.contains("embed") || lower.contains("player") || lower.contains("play")) {
        return abs
      }
    }
    return null
  }

  private fun normalizeUrl(raw: String, baseUrl: String = ""): String {
    val t = raw.trim()
    return when {
      t.startsWith("//") -> "https:$t"
      t.startsWith("/") && baseUrl.startsWith("http") -> "${extractOrigin(baseUrl)}$t"
      else -> t
    }
  }

  private fun normalizeMediaCandidate(raw: String, embedUrl: String): String {
    val cleaned = normalizeUrl(raw, embedUrl)
      .trimEnd('\\', '"', '\'', ')', ';', ',')
    if (!cleaned.startsWith("http", ignoreCase = true)) return ""
    return cleaned
  }

  private fun isValidStreamUrl(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    if (lower.contains(".js") && !lower.contains(".m3u8") && !lower.contains(".mp4")) return false
    if (lower.contains(".css") || lower.contains(".png") || lower.contains(".jpg") || lower.contains(".webp")) return false
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    return pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mp4") || pathOnly.endsWith(".mpd")
  }

  private fun isPlayablePropertyUrl(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    if (pathOnly.endsWith(".js") || pathOnly.endsWith(".css") || pathOnly.endsWith(".png") ||
      pathOnly.endsWith(".jpg") || pathOnly.endsWith(".webp") || pathOnly.endsWith(".vtt") || pathOnly.endsWith(".srt")
    ) {
      return false
    }
    return pathOnly.endsWith(".m3u8") ||
      pathOnly.endsWith(".mp4") ||
      pathOnly.endsWith(".mpd") ||
      lower.contains("/master") ||
      lower.contains("/playlist") ||
      lower.contains("/hls/") ||
      lower.contains("/stream/")
  }

  private fun logSuccess(host: String, stream: ExtractedStream, startMs: Long) {
    val elapsed = (android.os.SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    AppDiagnosticsLogger.log(
      "NativeExtractor",
      "[NATIVE_EXTRACT_OK] host=$host timeMs=$elapsed subs=${stream.subtitles.size} qualities=${stream.qualities.size}"
    )
  }

  private fun logFallback(host: String, reason: String, startMs: Long) {
    val elapsed = (android.os.SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    AppDiagnosticsLogger.log(
      "NativeExtractor",
      "[NATIVE_EXTRACT_FALLBACK_WEBVIEW] host=$host reason=$reason timeMs=$elapsed"
    )
  }
}
