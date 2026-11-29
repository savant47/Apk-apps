package com.example.sports

import com.example.data.AppDiagnosticsLogger
import com.example.data.SearchAndSubtitlesService
import com.example.model.MatchStatus
import com.example.model.ResolvedSportsStream
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsStreamOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Uniform contract implemented by every sports source adapter.
 * Every source is parsed independently so an HTML change or outage on one site
 * never affects any other sports source.
 */
interface SportsSourceAdapter {
  val sourceConfig: SportsSourceConfig

  suspend fun getLiveMatches(): List<SportsMatch>
  suspend fun getTodayMatches(): List<SportsMatch>
  suspend fun getMatchDetails(matchId: String): SportsMatchDetails?
  suspend fun getStreams(matchId: String): List<SportsStreamOption>
}

/**
 * Lightweight, Android 7-safe HTTP, Cairo-time formatting, team normalization,
 * and direct stream extraction helpers shared by all sports adapters.
 */
object SportsHtmlToolkit {

  val CAIRO_TZ: TimeZone = TimeZone.getTimeZone("Africa/Cairo")
  private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")

  const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val baseSportsHttpClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(9, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .writeTimeout(10, TimeUnit.SECONDS)
      .callTimeout(12, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  /**
   * Fetches an HTML page with bounded timeout + 1 retry.
   * Logs failure with source name & URL (zero personal data) to AppDiagnosticsLogger.
   */
  suspend fun fetchHtmlWithRetry(
    url: String,
    sourceName: String,
    referer: String = "",
    maxAttempts: Int = 2
  ): String = withContext(Dispatchers.IO) {
    var lastError: Throwable? = null
    for (attempt in 1..maxAttempts) {
      try {
        val reqBuilder = Request.Builder()
          .url(url)
          .header("User-Agent", DESKTOP_USER_AGENT)
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
          .header("Cache-Control", "no-cache")
        if (referer.isNotBlank()) {
          reqBuilder.header("Referer", referer)
        }
        baseSportsHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
          val code = resp.code
          val bodyStr = resp.body?.string().orEmpty()
          if (!resp.isSuccessful || bodyStr.isBlank()) {
            throw IOException("HTTP $code")
          }
          return@withContext bodyStr
        }
      } catch (t: Throwable) {
        lastError = t
        if (attempt < maxAttempts) {
          delay(450L)
        }
      }
    }
    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "Source failed [$sourceName] url=$url error=${lastError?.javaClass?.simpleName}: ${lastError?.message}",
      isError = true
    )
    throw lastError ?: IOException("Failed to fetch $url")
  }

  suspend fun fetchDocumentWithRetry(
    url: String,
    sourceName: String,
    referer: String = "",
    maxAttempts: Int = 2
  ): Document {
    val html = fetchHtmlWithRetry(url = url, sourceName = sourceName, referer = referer, maxAttempts = maxAttempts)
    return Jsoup.parse(html, url)
  }

  fun toWesternDigits(input: String): String {
    if (input.isEmpty()) return input
    val sb = StringBuilder(input.length)
    for (ch in input) {
      when (ch) {
        in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
        in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }

  fun resolveUrl(baseUrl: String, rawHref: String): String {
    val clean = rawHref.trim()
    if (clean.isBlank() || clean.startsWith("javascript:", ignoreCase = true) || clean.startsWith("#")) return ""
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
      return clean
    }
    if (clean.startsWith("//")) return "https:$clean"
    return try {
      URI(baseUrl).resolve(clean).toString()
    } catch (_: Exception) {
      val root = baseUrl.trimEnd('/')
      if (clean.startsWith("/")) "$root$clean" else "$root/$clean"
    }
  }

  /**
   * Formats an epoch timestamp into Cairo time 24-hour `HH:mm` with Western digits 0-9.
   */
  fun formatCairoTime24(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val fmt = SimpleDateFormat("HH:mm", Locale.US).apply {
      timeZone = CAIRO_TZ
    }
    return toWesternDigits(fmt.format(Date(epochMs)))
  }

  /**
   * Formats an epoch timestamp into Cairo date + 24-hour time `yyyy-MM-dd • HH:mm` (Western digits).
   */
  fun formatCairoDateTime24(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val fmt = SimpleDateFormat("yyyy-MM-dd • HH:mm", Locale.US).apply {
      timeZone = CAIRO_TZ
    }
    return toWesternDigits(fmt.format(Date(epochMs)))
  }

  /**
   * Parses ISO-8601 (`2026-11-29T18:30:00+02:00`, `2026-11-29T16:30:00Z`), Unix timestamps,
   * or Arabic/English 12h/24h match clocks (`9:30 م`, `21:30`, `8:00 PM`) into Cairo epochMs + `HH:mm`.
   */
  fun parseKickoffToCairo(
    isoOrAttr: String,
    visibleTimeText: String,
    sourceOffsetHoursFromUtc: Int = 2
  ): Pair<Long, String> {
    val cleanAttr = toWesternDigits(isoOrAttr).trim()
    // 1. Unix seconds or millis in data attribute
    if (cleanAttr.matches(Regex("^\\d{10,13}$"))) {
      val raw = cleanAttr.toLongOrNull() ?: 0L
      val epoch = if (cleanAttr.length == 10) raw * 1000L else raw
      if (epoch > 1_500_000_000_000L) {
        return epoch to formatCairoTime24(epoch)
      }
    }

    // 2. ISO-8601 datetime attribute (e.g. data-start="2026-11-29T19:00:00+02:00" or "...Z")
    if (cleanAttr.contains("T") || cleanAttr.matches(Regex("^\\d{4}-\\d{2}-\\d{2}.*"))) {
      val epoch = parseIsoTimestamp(cleanAttr)
      if (epoch > 0L) {
        return epoch to formatCairoTime24(epoch)
      }
    }

    // 3. Visible clock string such as "21:30", "9:30 م", "08:45 PM", "7:00 ص"
    val cleanText = toWesternDigits(visibleTimeText).trim()
    val match = Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})\\s*(AM|PM|am|pm|ص|م|صباحا|مساء)?").find(cleanText)
    if (match != null) {
      var hour = match.groupValues[1].toIntOrNull() ?: return 0L to ""
      val minute = match.groupValues[2].toIntOrNull() ?: 0
      val amPm = match.groupValues[3].lowercase()
      when {
        amPm == "pm" || amPm == "م" || amPm.startsWith("مساء") -> {
          if (hour in 1..11) hour += 12
        }
        amPm == "am" || amPm == "ص" || amPm.startsWith("صباح") -> {
          if (hour == 12) hour = 0
        }
      }
      if (hour in 0..23 && minute in 0..59) {
        // Compute today's timestamp in the source timezone, then convert to Cairo 24h
        val srcTz = if (sourceOffsetHoursFromUtc == 2) CAIRO_TZ else TimeZone.getTimeZone(
          if (sourceOffsetHoursFromUtc >= 0) "GMT+$sourceOffsetHoursFromUtc" else "GMT$sourceOffsetHoursFromUtc"
        )
        val cal = Calendar.getInstance(srcTz).apply {
          set(Calendar.HOUR_OF_DAY, hour)
          set(Calendar.MINUTE, minute)
          set(Calendar.SECOND, 0)
          set(Calendar.MILLISECOND, 0)
        }
        val epoch = cal.timeInMillis
        return epoch to formatCairoTime24(epoch)
      }
    }
    return 0L to ""
  }

  private fun parseIsoTimestamp(raw: String): Long {
    val normalized = raw.trim().replace(" ", "T")
    val patterns = listOf(
      "yyyy-MM-dd'T'HH:mm:ssXXX",
      "yyyy-MM-dd'T'HH:mmXXX",
      "yyyy-MM-dd'T'HH:mm:ss'Z'",
      "yyyy-MM-dd'T'HH:mm'Z'",
      "yyyy-MM-dd'T'HH:mm:ss",
      "yyyy-MM-dd'T'HH:mm"
    )
    for (pattern in patterns) {
      try {
        val sdf = SimpleDateFormat(pattern, Locale.US).apply {
          isLenient = false
          timeZone = if (pattern.contains("'Z'")) UTC_TZ else CAIRO_TZ
        }
        val parsed = sdf.parse(normalized)
        if (parsed != null) return parsed.time
      } catch (_: Exception) {
        // Try next pattern
      }
    }
    // Manual fallback for SDK 25 where XXX may reject "+0200" without colon
    try {
      val noColon = normalized.replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
      val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
      val parsed = sdf.parse(noColon)
      if (parsed != null) return parsed.time
    } catch (_: Exception) {}
    return 0L
  }

  /**
   * Detects LIVE / FINISHED / UPCOMING status from real Arabic/English status badges and CSS classes.
   */
  fun inferMatchStatus(rawStatusText: String, cssClasses: String = ""): Pair<MatchStatus, String> {
    val combined = "${toWesternDigits(rawStatusText)} $cssClasses".lowercase()
    val minuteMatch = Regex("(\\d{1,3}\\s*\\+?\\s*\\d{0,2}\\s*['’]|دقيقة\\s*\\d{1,3}|\\b\\d{1,3}')").find(toWesternDigits(rawStatusText))
    val extractedMinute = minuteMatch?.value?.replace("’", "'")?.trim().orEmpty()

    val isLive = combined.contains("جارية") ||
      combined.contains("جاريه") ||
      combined.contains("مباشر") ||
      combined.contains("الان") ||
      combined.contains("الآن") ||
      combined.contains("الشوط") ||
      combined.contains("استراحة") ||
      combined.contains("استراحه") ||
      combined.contains("live") ||
      combined.contains("inplay") ||
      combined.contains("started") ||
      combined.contains("half") ||
      extractedMinute.isNotBlank()

    if (isLive && !combined.contains("انتهت") && !combined.contains("finished") && !combined.contains("ended") && !combined.contains("ft")) {
      return MatchStatus.LIVE to extractedMinute
    }

    val isFinished = combined.contains("انتهت") ||
      combined.contains("منتهية") ||
      combined.contains("منتهيه") ||
      combined.contains("finished") ||
      combined.contains("ended") ||
      combined.contains("done") ||
      combined.contains("full time") ||
      Regex("\\bft\\b").containsMatchIn(combined)

    if (isFinished) {
      return MatchStatus.FINISHED to ""
    }

    return MatchStatus.UPCOMING to ""
  }

  /**
   * Parses quality height (e.g. 240, 360, 480, 720, 1080) from server name / quality label.
   */
  fun parseQualityHeight(rawText: String): Pair<Int, String> {
    val text = toWesternDigits(rawText).lowercase()
    val explicit = Regex("\\b(144|240|360|480|540|576|720|1080|1440|2160)\\s*p?\\b").find(text)
    if (explicit != null) {
      val h = explicit.groupValues[1].toIntOrNull() ?: 0
      if (h > 0) return h to "${h}p"
    }
    return when {
      text.contains("4k") || text.contains("uhd") -> 2160 to "4K"
      text.contains("fhd") || text.contains("full hd") -> 1080 to "1080p"
      text.contains("hd") || text.contains("عالية") || text.contains("عاليه") -> 720 to "720p"
      text.contains("sd") || text.contains("متوسطة") || text.contains("متوسطه") -> 480 to "480p"
      text.contains("low") || text.contains("ضعيف") || text.contains("منخفض") -> 360 to "360p"
      text.contains("mobile") || text.contains("موبايل") || text.contains("جوال") -> 240 to "240p"
      else -> 0 to ""
    }
  }

  /**
   * Detects commentary language code (`ar`, `en`, `fr`, `es`, or ``) and readable Arabic label.
   */
  fun detectCommentaryLanguage(rawText: String, commentatorName: String = ""): Pair<String, String> {
    val combined = "$rawText $commentatorName".lowercase()
    return when {
      combined.contains("عربي") || combined.contains("عربية") || combined.contains("arabic") ||
        combined.contains("bein sports ar") || combined.contains("ssc") || combined.contains("on time") ||
        combined.contains("أون تايم") || combined.contains("اون تايم") || combined.contains("الكأس") ||
        Regex("[\\u0621-\\u064A]{3,}").containsMatchIn(commentatorName) -> "ar" to "عربي"
      combined.contains("english") || combined.contains("انجليزي") || combined.contains("إنجليزي") ||
        combined.contains("sky sports") || combined.contains("tnt sports") || combined.contains("espn") ||
        Regex("\\ben\\b").containsMatchIn(combined) -> "en" to "إنجليزي"
      combined.contains("french") || combined.contains("فرنسي") || combined.contains("canal+") ||
        Regex("\\bfr\\b").containsMatchIn(combined) -> "fr" to "فرنسي"
      combined.contains("spanish") || combined.contains("اسباني") || combined.contains("إسباني") ||
        combined.contains("movistar") || combined.contains("dazn es") ||
        Regex("\\bes\\b").containsMatchIn(combined) -> "es" to "إسباني"
      else -> "" to ""
    }
  }

  /**
   * Attempts to extract a direct `.m3u8` / `.mp4` stream URL from an embed or server page
   * (following up to 2 nested player iframes) so playback runs inside our NativeTvExoPlayer
   * whenever possible, falling back to the hardened Sports WebView only if no direct stream exists.
   */
  suspend fun extractDirectStreamFromEmbed(
    embedUrl: String,
    refererUrl: String,
    sourceName: String,
    depth: Int = 0
  ): ResolvedSportsStream = withContext(Dispatchers.IO) {
    val cleanUrl = embedUrl.trim()
    val headers = buildMap {
      put("User-Agent", DESKTOP_USER_AGENT)
      if (refererUrl.isNotBlank()) put("Referer", refererUrl)
    }

    if (SportsAdBlockPolicy.isDirectMediaUrl(cleanUrl)) {
      return@withContext ResolvedSportsStream(
        playbackUrl = cleanUrl,
        refererUrl = refererUrl.ifBlank { cleanUrl },
        isDirectMedia = true,
        headers = headers
      )
    }

    if (depth > 2) {
      return@withContext ResolvedSportsStream(
        playbackUrl = cleanUrl,
        refererUrl = refererUrl.ifBlank { cleanUrl },
        isDirectMedia = false,
        headers = headers
      )
    }

    try {
      val html = fetchHtmlWithRetry(
        url = cleanUrl,
        sourceName = sourceName,
        referer = refererUrl,
        maxAttempts = 1
      )
      val direct = findDirectMediaUrlInHtml(html, cleanUrl)
      if (direct.isNotBlank()) {
        val origin = try {
          val u = URI(cleanUrl)
          "${u.scheme}://${u.host}"
        } catch (_: Exception) {
          ""
        }
        val mediaHeaders = buildMap {
          put("User-Agent", DESKTOP_USER_AGENT)
          put("Referer", cleanUrl)
          if (origin.isNotBlank()) put("Origin", origin)
        }
        return@withContext ResolvedSportsStream(
          playbackUrl = direct,
          refererUrl = cleanUrl,
          isDirectMedia = true,
          headers = mediaHeaders
        )
      }

      // Check nested player iframe if present
      if (depth < 2) {
        val doc = Jsoup.parse(html, cleanUrl)
        val nestedIframe = doc.select("iframe[src], iframe[data-src]")
          .mapNotNull { el ->
            val raw = el.attr("src").ifBlank { el.attr("data-src") }
            val resolved = resolveUrl(cleanUrl, raw)
            resolved.takeIf {
              it.startsWith("http", ignoreCase = true) &&
                !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)
            }
          }
          .firstOrNull { !it.equals(cleanUrl, ignoreCase = true) }

        if (!nestedIframe.isNullOrBlank()) {
          val nestedResult = extractDirectStreamFromEmbed(
            embedUrl = nestedIframe,
            refererUrl = cleanUrl,
            sourceName = sourceName,
            depth = depth + 1
          )
          if (nestedResult.isDirectMedia) return@withContext nestedResult
        }
      }
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "Direct stream extraction fallback to embed [$sourceName] url=$cleanUrl reason=${t.message}",
        isError = false
      )
    }

    ResolvedSportsStream(
      playbackUrl = cleanUrl,
      refererUrl = refererUrl.ifBlank { cleanUrl },
      isDirectMedia = false,
      headers = headers
    )
  }

  fun findDirectMediaUrlInHtml(html: String, baseUrl: String): String {
    if (html.isBlank()) return ""
    val unescaped = html
      .replace("\\/", "/")
      .replace("&amp;", "&")

    // Priority 1: HLS m3u8 manifest
    val m3u8Regex = Regex("""https?://[^\s"'<>\\`]+\.m3u8(?:\?[^\s"'<>\\`]*)?""", RegexOption.IGNORE_CASE)
    m3u8Regex.findAll(unescaped)
      .map { it.value.trimEnd(',', ';', ')', ']') }
      .firstOrNull { !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true) }
      ?.let { return it }

    // Priority 2: Direct mp4 stream
    val mp4Regex = Regex("""https?://[^\s"'<>\\`]+\.mp4(?:\?[^\s"'<>\\`]*)?""", RegexOption.IGNORE_CASE)
    mp4Regex.findAll(unescaped)
      .map { it.value.trimEnd(',', ';', ')', ']') }
      .firstOrNull { !it.contains("preview", ignoreCase = true) && !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true) }
      ?.let { return it }

    // Priority 3: Relative source/file attribute pointing to .m3u8
    val relM3u8 = Regex("""(?:file|source|src)\s*[:=]\s*["']([^"']+\.m3u8[^"']*)["']""", RegexOption.IGNORE_CASE)
      .find(unescaped)?.groupValues?.getOrNull(1)
    if (!relM3u8.isNullOrBlank()) {
      return resolveUrl(baseUrl, relM3u8)
    }

    return ""
  }
}
