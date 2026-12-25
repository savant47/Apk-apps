package com.example.sports

import android.util.Base64
import com.example.data.AppDiagnosticsLogger
import com.example.data.SearchAndSubtitlesService
import com.example.model.MatchStatus
import com.example.model.ResolvedSportsStream
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsStreamOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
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

data class SportsHttpFetchResult(
  val httpStatus: Int,
  val html: String,
  val durationMs: Long
)

private val WHITESPACE_COLLAPSE_REGEX = Regex("\\s+")
private val CLOCK_TIME_REGEX = Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})\\s*(AM|PM|am|pm|ص|م|صباحا|مساء)?")
private val UNIX_EPOCH_ATTR_REGEX = Regex("^\\d{10,13}$")
private val ISO_DATE_PREFIX_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}.*")
private val TZ_OFFSET_COLON_REGEX = Regex("([+-]\\d{2}):(\\d{2})$")
private val PST_WORD_REGEX = Regex("\\bpst\\b")
private val FINISHED_WORD_REGEX = Regex("\\b(?:ft|aet|pen|awd|abd)\\b")
private val LIVE_MINUTE_REGEX = Regex("(\\d{1,3}\\s*\\+?\\s*\\d{0,2}\\s*['’]|دقيقة\\s*\\d{1,3}|\\b\\d{1,3}')")
private val LIVE_PERIOD_WORD_REGEX = Regex("\\b(?:1h|2h|ht|et|int)\\b")
private val EXPLICIT_QUALITY_REGEX = Regex("\\b(144|240|360|480|540|576|720|1080|1440|2160)\\s*p?\\b")
private val ARABIC_LETTERS_3_REGEX = Regex("[\\u0621-\\u064A]{3,}")
private val EN_LANG_WORD_REGEX = Regex("\\ben\\b")
private val FR_LANG_WORD_REGEX = Regex("\\bfr\\b")
private val ES_LANG_WORD_REGEX = Regex("\\bes\\b")
private val DIRECT_M3U8_REGEX = Regex("""https?://[^\s"'<>\\`]+\.m3u8(?:\?[^\s"'<>\\`]*)?""", RegexOption.IGNORE_CASE)
private val DIRECT_MP4_REGEX = Regex("""https?://[^\s"'<>\\`]+\.mp4(?:\?[^\s"'<>\\`]*)?""", RegexOption.IGNORE_CASE)
private val RELATIVE_M3U8_REGEX = Regex("""(?:file|source|src)\s*[:=]\s*["']([^"']+\.m3u8[^"']*)["']""", RegexOption.IGNORE_CASE)

/**
 * Lightweight, Android 7-safe HTTP with per-source timeouts, real TimeZone conversion,
 * diagnostic logging, and direct stream extraction helpers shared by all sports adapters.
 */
object SportsHtmlToolkit {

  val CAIRO_TZ: TimeZone = TimeZone.getTimeZone("Africa/Cairo")
  val CASABLANCA_TZ: TimeZone = TimeZone.getTimeZone("Africa/Casablanca")
  private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")

  const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val baseSportsHttpClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
      .writeTimeout(12, TimeUnit.SECONDS)
      .callTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private val httpClientsByTimeoutSec = ConcurrentHashMap<Int, OkHttpClient>()

  private fun clientForTimeout(timeoutSeconds: Int): OkHttpClient {
    val safeSec = timeoutSeconds.coerceIn(4, 30)
    val connectSec = minOf(safeSec, 4)
    val key = safeSec * 100 + connectSec
    return httpClientsByTimeoutSec.getOrPut(key) {
      baseSportsHttpClient.newBuilder()
        .connectTimeout(connectSec.toLong(), TimeUnit.SECONDS)
        .readTimeout(safeSec.toLong(), TimeUnit.SECONDS)
        .writeTimeout(safeSec.toLong(), TimeUnit.SECONDS)
        .callTimeout((safeSec + connectSec + 2).toLong(), TimeUnit.SECONDS)
        .build()
    }
  }

  /**
   * Fetches an HTML page with configurable per-source [timeoutSeconds] and [retries].
   * Always rethrows [CancellationException] immediately so lifecycle cancellation is never logged as a failure.
   * When [isProbeOnly] is true, connection/fetch failures log at isError = false so they don't taint lastPlayerError.
   */
  suspend fun fetchHtmlDetailed(
    url: String,
    sourceName: String,
    referer: String = "",
    retries: Int = 1,
    timeoutSeconds: Int = 12,
    isProbeOnly: Boolean = false
  ): SportsHttpFetchResult = withContext(Dispatchers.IO) {
    val startedAt = System.currentTimeMillis()
    val totalAttempts = (retries + 1).coerceAtLeast(1)
    val client = clientForTimeout(timeoutSeconds)
    var lastError: Throwable? = null
    var lastStatus = 0

    for (attempt in 1..totalAttempts) {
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
        client.newCall(reqBuilder.build()).execute().use { resp ->
          val code = resp.code
          lastStatus = code
          val bodyStr = resp.body?.string().orEmpty()
          if (!resp.isSuccessful || bodyStr.isBlank()) {
            throw IOException("HTTP $code")
          }
          val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
          return@withContext SportsHttpFetchResult(
            httpStatus = code,
            html = bodyStr,
            durationMs = elapsed
          )
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        lastError = t
        // If it's a connection timeout, connect refused, or unreachable host, never retry against the same blocked server
        if (t is SocketTimeoutException && (t.message?.contains("connect", ignoreCase = true) == true ||
            t.message?.contains("failed to connect", ignoreCase = true) == true)) {
          break
        }
        if (t is ConnectException || t is UnknownHostException) {
          break
        }
        if (attempt < totalAttempts) {
          delay(400L * attempt)
        }
      }
    }
    val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "[$sourceName] HTTP=$lastStatus cards=0 duration=${elapsed}ms url=$url error=${lastError?.javaClass?.simpleName}: ${lastError?.message}",
      isError = !isProbeOnly
    )
    throw lastError ?: IOException("Failed to fetch $url (HTTP $lastStatus)")
  }

  suspend fun fetchHtmlWithRetry(
    url: String,
    sourceName: String,
    referer: String = "",
    retries: Int = 1,
    timeoutSeconds: Int = 12,
    isProbeOnly: Boolean = false
  ): String = fetchHtmlDetailed(
    url = url,
    sourceName = sourceName,
    referer = referer,
    retries = retries,
    timeoutSeconds = timeoutSeconds,
    isProbeOnly = isProbeOnly
  ).html

  /**
   * Fetches and parses a Jsoup [Document] on [Dispatchers.Default], immediately dropping the raw HTML string
   * from [SportsHttpFetchResult] so multi-megabyte HTML strings are never retained in memory after parsing.
   */
  suspend fun fetchDocumentDetailed(
    url: String,
    sourceName: String,
    referer: String = "",
    retries: Int = 1,
    timeoutSeconds: Int = 12
  ): Pair<Document, SportsHttpFetchResult> {
    val res = fetchHtmlDetailed(
      url = url,
      sourceName = sourceName,
      referer = referer,
      retries = retries,
      timeoutSeconds = timeoutSeconds
    )
    val doc = withContext(Dispatchers.Default) {
      Jsoup.parse(res.html, url)
    }
    // Release raw HTML string reference right after parsing into DOM
    return doc to res.copy(html = "")
  }

  /**
   * Returns true if [epochMs] is 0 (unspecified time on card) or falls on today or yesterday in Cairo time
   * (or within a 36-hour window around [referenceDateMs]).
   */
  fun isCairoTodayOrYesterday(
    epochMs: Long,
    referenceDateMs: Long = System.currentTimeMillis()
  ): Boolean {
    if (epochMs <= 0L) return true
    val matchDay = formatCairoDateKey(epochMs)
    val todayKey = formatCairoDateKey(referenceDateMs)
    if (matchDay == todayKey) return true
    val yesterdayKey = formatCairoDateKey(referenceDateMs - 86_400_000L)
    if (matchDay == yesterdayKey) return true
    return kotlin.math.abs(referenceDateMs - epochMs) <= 36L * 3_600_000L
  }

  /**
   * Logs per-source HTTP status, card count, and duration; if parsed count == 0,
   * also logs the page title and the first 200 characters of the body text.
   */
  fun logSourceParseMetrics(
    sourceName: String,
    httpStatus: Int,
    cardsCount: Int,
    durationMs: Long,
    doc: Document? = null,
    explicitTitle: String? = null,
    explicitBodyText: String? = null
  ) {
    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "[$sourceName] HTTP=$httpStatus cards=$cardsCount duration=${durationMs}ms",
      isError = false
    )
    if (cardsCount == 0) {
      val title = (explicitTitle ?: doc?.title().orEmpty()).replace(WHITESPACE_COLLAPSE_REGEX, " ").trim()
      val body = (explicitBodyText ?: doc?.body()?.text().orEmpty())
        .replace(WHITESPACE_COLLAPSE_REGEX, " ")
        .trim()
        .take(200)
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "[$sourceName] 0 cards | title=\"$title\" | body=\"$body\"",
        isError = false
      )
    }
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
   * Formats an epoch timestamp into Cairo calendar day `yyyy-MM-dd` with Western digits 0-9.
   */
  fun formatCairoDateKey(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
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
   * Converts a local clock time (`HH:mm` or `hh:mm AM/PM` or `hh:mm م/ص`) from a real [sourceTimeZone]
   * (e.g. `Africa/Casablanca` for Prof Match) to `Africa/Cairo` using Java TimeZone DST rules —
   * NEVER a hard-coded hour offset.
   */
  fun parseClockInTimeZoneToCairo(
    visibleTimeText: String,
    sourceTimeZone: TimeZone,
    referenceDateMs: Long = System.currentTimeMillis()
  ): Pair<Long, String> {
    val cleanText = toWesternDigits(visibleTimeText).trim()
    val match = CLOCK_TIME_REGEX.find(cleanText)
      ?: return 0L to ""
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
    if (hour !in 0..23 || minute !in 0..59) return 0L to ""

    val cal = Calendar.getInstance(sourceTimeZone).apply {
      timeInMillis = referenceDateMs
      set(Calendar.HOUR_OF_DAY, hour)
      set(Calendar.MINUTE, minute)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    val epoch = cal.timeInMillis
    return epoch to formatCairoTime24(epoch)
  }

  /**
   * Parses ISO-8601 (`2026-11-29T18:30:00+02:00`, `2026-11-29T16:30:00Z`), Unix timestamps,
   * or Arabic/English 12h/24h match clocks into Cairo epochMs + `HH:mm`.
   */
  fun parseKickoffToCairo(
    isoOrAttr: String,
    visibleTimeText: String,
    sourceTimeZone: TimeZone = CAIRO_TZ,
    referenceDateMs: Long = System.currentTimeMillis()
  ): Pair<Long, String> {
    val cleanAttr = toWesternDigits(isoOrAttr).trim()
    if (UNIX_EPOCH_ATTR_REGEX.matches(cleanAttr)) {
      val raw = cleanAttr.toLongOrNull() ?: 0L
      val epoch = if (cleanAttr.length == 10) raw * 1000L else raw
      if (epoch > 1_500_000_000_000L) {
        return epoch to formatCairoTime24(epoch)
      }
    }

    if (cleanAttr.contains("T") || ISO_DATE_PREFIX_REGEX.matches(cleanAttr)) {
      val epoch = parseIsoTimestamp(cleanAttr, sourceTimeZone)
      if (epoch > 0L) {
        return epoch to formatCairoTime24(epoch)
      }
    }

    return parseClockInTimeZoneToCairo(visibleTimeText, sourceTimeZone, referenceDateMs)
  }

  private val ISO_PATTERNS = listOf(
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd'T'HH:mmXXX",
    "yyyy-MM-dd'T'HH:mm:ss'Z'",
    "yyyy-MM-dd'T'HH:mm'Z'",
    "yyyy-MM-dd'T'HH:mm:ss",
    "yyyy-MM-dd'T'HH:mm",
    "dd-MM-yyyy'T'HH:mm",
    "dd/MM/yyyy'T'HH:mm"
  )

  private fun parseIsoTimestamp(raw: String, fallbackTz: TimeZone): Long {
    val normalized = raw.trim()
      .replace(Regex("\\s+-\\s+"), "T")
      .replace(" ", "T")
    for (pattern in ISO_PATTERNS) {
      try {
        val sdf = SimpleDateFormat(pattern, Locale.US).apply {
          isLenient = false
          timeZone = if (pattern.contains("'Z'")) UTC_TZ else fallbackTz
        }
        val parsed = sdf.parse(normalized)
        if (parsed != null) return parsed.time
      } catch (_: Exception) {
      }
    }
    try {
      val noColon = normalized.replace(TZ_OFFSET_COLON_REGEX, "$1$2")
      val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
      val parsed = sdf.parse(noColon)
      if (parsed != null) return parsed.time
    } catch (_: Exception) {}
    return 0L
  }

  /**
   * Detects LIVE / FINISHED / POSTPONED / UPCOMING status from real Arabic/English status badges and CSS classes.
   */
  fun inferMatchStatus(rawStatusText: String, cssClasses: String = ""): Pair<MatchStatus, String> {
    val westernText = toWesternDigits(rawStatusText)
    val combined = "$westernText $cssClasses".lowercase()

    if (combined.contains("مؤجل") || combined.contains("تأجيل") || combined.contains("postponed") ||
      PST_WORD_REGEX.containsMatchIn(combined)
    ) {
      return MatchStatus.POSTPONED to ""
    }

    val isFinished = combined.contains("انتهت") ||
      combined.contains("منتهية") ||
      combined.contains("منتهيه") ||
      combined.contains("finished") ||
      combined.contains("ended") ||
      combined.contains("result") ||
      combined.contains("full time") ||
      FINISHED_WORD_REGEX.containsMatchIn(combined)

    if (isFinished) {
      return MatchStatus.FINISHED to ""
    }

    val minuteMatch = LIVE_MINUTE_REGEX.find(westernText)
    val extractedMinute = minuteMatch?.value?.replace("’", "'")?.trim().orEmpty()

    val isLive = combined.contains("جارية") ||
      combined.contains("جاريه") ||
      combined.contains("مباشر") ||
      combined.contains("الان") ||
      combined.contains("الآن") ||
      combined.contains("الشوط") ||
      combined.contains("استراحة") ||
      combined.contains("استراحه") ||
      combined.contains("بعد قليل") && cssClasses.lowercase().contains("live") ||
      combined.contains("live") ||
      combined.contains("inplay") ||
      combined.contains("started") && !combined.contains("not-started") && !combined.contains("not_started") ||
      LIVE_PERIOD_WORD_REGEX.containsMatchIn(combined) ||
      extractedMinute.isNotBlank()

    if (isLive) {
      return MatchStatus.LIVE to extractedMinute
    }

    return MatchStatus.UPCOMING to ""
  }

  /**
   * Parses quality height (e.g. 240, 360, 480, 720, 1080) from server name / quality label.
   */
  fun parseQualityHeight(rawText: String): Pair<Int, String> {
    val text = toWesternDigits(rawText).lowercase()
    val explicit = EXPLICIT_QUALITY_REGEX.find(text)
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
        ARABIC_LETTERS_3_REGEX.containsMatchIn(commentatorName) -> "ar" to "عربي"
      combined.contains("english") || combined.contains("انجليزي") || combined.contains("إنجليزي") ||
        combined.contains("sky sports") || combined.contains("tnt sports") || combined.contains("espn") ||
        EN_LANG_WORD_REGEX.containsMatchIn(combined) -> "en" to "إنجليزي"
      combined.contains("french") || combined.contains("فرنسي") || combined.contains("canal+") ||
        FR_LANG_WORD_REGEX.containsMatchIn(combined) -> "fr" to "فرنسي"
      combined.contains("spanish") || combined.contains("اسباني") || combined.contains("إسباني") ||
        combined.contains("movistar") || combined.contains("dazn es") ||
        ES_LANG_WORD_REGEX.containsMatchIn(combined) -> "es" to "إسباني"
      else -> "" to ""
    }
  }

  /**
   * Attempts to extract a direct `.m3u8` / `.mp4` stream URL from an embed or server page
   * (following up to 3 nested player iframes: e.g. Match Page -> albaplayer/yallaplayer -> splayer/Live2.php)
   * so playback runs inside NativeTvExoPlayer whenever possible, falling back to the hardened Sports WebView
   * only if no direct stream exists.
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

    if (depth > 3) {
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
        retries = 0,
        timeoutSeconds = 4,
        isProbeOnly = true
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
        AppDiagnosticsLogger.log(
          tag = "Matches",
          message = "Extracted direct sports stream [$sourceName] depth=$depth stream=$direct referer=$cleanUrl",
          isError = false
        )
        return@withContext ResolvedSportsStream(
          playbackUrl = direct,
          refererUrl = cleanUrl,
          isDirectMedia = true,
          headers = mediaHeaders
        )
      }

      if (depth < 2) {
        val doc = withContext(Dispatchers.Default) { Jsoup.parse(html, cleanUrl) }
        val nestedIframes = doc.select("iframe[src], iframe[data-src]")
          .mapNotNull { el ->
            val raw = el.attr("src").ifBlank { el.attr("data-src") }
            val resolved = resolveUrl(cleanUrl, raw)
            resolved.takeIf {
              it.startsWith("http", ignoreCase = true) &&
                !it.equals(cleanUrl, ignoreCase = true) &&
                !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)
            }
          }
          .distinct()
          .sortedBy { url ->
            val lower = url.lowercase()
            when {
              lower.contains("splayer") || lower.contains("live") || lower.contains("player") ||
                lower.contains("albaplayer") || lower.contains("yallaplayer") || lower.contains("embed") -> 0
              else -> 1
            }
          }
          .take(2)

        for (nestedIframe in nestedIframes) {
          val nestedResult = extractDirectStreamFromEmbed(
            embedUrl = nestedIframe,
            refererUrl = cleanUrl,
            sourceName = sourceName,
            depth = depth + 1
          )
          if (nestedResult.isDirectMedia) return@withContext nestedResult
        }
      }
    } catch (ce: CancellationException) {
      throw ce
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

  private val PROTO_RELATIVE_M3U8_REGEX =
    Regex("""["'](//[^\s"'<>\\`]+\.m3u8(?:\?[^\s"'<>\\`]*)?)["']""", RegexOption.IGNORE_CASE)
  private val ATOB_B64_REGEX =
    Regex("""atob\(\s*["']([A-Za-z0-9+/=]{16,})["']\s*\)""", RegexOption.IGNORE_CASE)

  fun findDirectMediaUrlInHtml(html: String, baseUrl: String): String {
    if (html.isBlank()) return ""
    val unescaped = html
      .replace("\\/", "/")
      .replace("&amp;", "&")

    DIRECT_M3U8_REGEX.findAll(unescaped)
      .map { it.value.trimEnd(',', ';', ')', ']') }
      .firstOrNull { !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true) }
      ?.let { return it }

    PROTO_RELATIVE_M3U8_REGEX.findAll(unescaped)
      .map { "https:${it.groupValues[1].trimEnd(',', ';', ')', ']')}" }
      .firstOrNull { !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true) }
      ?.let { return it }

    DIRECT_MP4_REGEX.findAll(unescaped)
      .map { it.value.trimEnd(',', ';', ')', ']') }
      .firstOrNull { !it.contains("preview", ignoreCase = true) && !SportsAdBlockPolicy.isBlockedAdRequest(it, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true) }
      ?.let { return it }

    val relM3u8 = RELATIVE_M3U8_REGEX.find(unescaped)?.groupValues?.getOrNull(1)
    if (!relM3u8.isNullOrBlank()) {
      return resolveUrl(baseUrl, relM3u8)
    }

    for (m in ATOB_B64_REGEX.findAll(unescaped)) {
      val b64 = m.groupValues[1]
      try {
        val decoded = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        if (decoded.contains(".m3u8", ignoreCase = true) || decoded.contains(".mp4", ignoreCase = true)) {
          val inner = DIRECT_M3U8_REGEX.find(decoded)?.value
            ?: DIRECT_MP4_REGEX.find(decoded)?.value
            ?: if (decoded.startsWith("http", ignoreCase = true) || decoded.startsWith("//")) resolveUrl(baseUrl, decoded.trim()) else ""
          if (inner.isNotBlank() && !SportsAdBlockPolicy.isBlockedAdRequest(inner, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)) {
            return inner
          }
        }
      } catch (_: Throwable) {
      }
    }

    return ""
  }
}
