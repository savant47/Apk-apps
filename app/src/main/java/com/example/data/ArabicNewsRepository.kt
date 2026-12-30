package com.example.data

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class ArabicNewsHeadline(
  val title: String,
  val source: String,
  val link: String = "",
  val pubTimeMs: Long = 0L,
  val summary: String = "",
  val publishedAt: String = ""
)

data class ArabicNewsState(
  val liveHeadlines: List<ArabicNewsHeadline> = emptyList(),
  val dailyDigestHeadlines: List<ArabicNewsHeadline> = emptyList(),
  val lastUpdatedMs: Long = 0L,
  val lastUpdatedLabel: String = "",
  val isLoading: Boolean = false
)

/**
 * Lightweight, zero-API-key, low-RAM Arabic news ticker repository.
 * - Uses Android built-in XmlPullParser (no heavy libs).
 * - Tight <= 5s timeout per feed, runs strictly on Dispatchers.IO.
 * - Strictly non-sports feeds + NewsHeadlineFilter 100% hard block.
 * - Maintains hourly live list (~18 items) + Daily Digest (max 35 items, auto-cleared at midnight).
 * - Offline-safe: falls back silently to cached headlines with zero error toasts.
 */
object ArabicNewsRepository {

  private const val PREFS_NAME = "arabic_news_ticker_cache_v1"
  private const val KEY_LIVE_JSON = "live_headlines_json"
  private const val KEY_DIGEST_JSON = "digest_headlines_json"
  private const val KEY_DIGEST_DATE = "digest_date_yyyy_mm_dd"
  private const val KEY_LAST_UPDATED_MS = "last_updated_ms"

  private const val MAX_LIVE_HEADLINES = 18
  private const val MAX_DIGEST_HEADLINES = 35
  private const val FEED_CONNECT_TIMEOUT_MS = 4000
  private const val FEED_READ_TIMEOUT_MS = 4500
  private const val EXCERPT_TIMEOUT_MS = 3800

  private val excerptCache = ConcurrentHashMap<String, String>()

  private data class NewsFeedSource(val label: String, val url: String)

  // Strictly non-sports Arabic RSS feeds: Egypt, Arab world, breaking/war, economy
  private val FEEDS = listOf(
    NewsFeedSource("BBC عربي", "https://feeds.bbci.co.uk/arabic/rss.xml"),
    NewsFeedSource("الجزيرة", "https://www.aljazeera.net/aljazeerarss/a7c186be-1baa-4bd4-9d80-a84db769f779/73d0e1b4-532f-45ef-b135-bfdff8b8cab9"),
    NewsFeedSource("سكاي نيوز", "https://www.skynewsarabia.com/rss.xml"),
    NewsFeedSource("أخبار مصر", "https://news.google.com/rss/headlines/section/topic/NATION?hl=ar&gl=EG&ceid=EG:ar"),
    NewsFeedSource("عالم", "https://news.google.com/rss/headlines/section/topic/WORLD?hl=ar&gl=EG&ceid=EG:ar"),
    NewsFeedSource("اقتصاد", "https://news.google.com/rss/headlines/section/topic/BUSINESS?hl=ar&gl=EG&ceid=EG:ar")
  )

  private val _stateFlow = MutableStateFlow(ArabicNewsState())
  val stateFlow: StateFlow<ArabicNewsState> = _stateFlow.asStateFlow()

  @Volatile
  private var cacheLoaded = false

  fun isDailyDigestWindowNow(calendar: Calendar = Calendar.getInstance()): Boolean {
    val hour = calendar.get(Calendar.HOUR_OF_DAY)
    return hour in 22..23
  }

  private fun todayDateKey(calendar: Calendar = Calendar.getInstance()): String {
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(calendar.time)
  }

  private fun formatTimeLabel(ms: Long): String {
    if (ms <= 0L) return ""
    return SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))
  }

  /**
   * Lightweight in-app article excerpt fetcher (Dispatchers.IO, <= 4s, OkHttp/HttpURLConnection + Jsoup, NO WebView).
   * Returns rich RSS summary immediately if >= 180 chars and distinct from title.
   */
  suspend fun fetchArticleExcerpt(item: ArabicNewsHeadline): String = withContext(Dispatchers.IO) {
    val cleanSummary = item.summary.trim()
    val normTitle = NewsHeadlineFilter.normalizeForFilter(item.title)
    val normSummary = NewsHeadlineFilter.normalizeForFilter(cleanSummary)
    val summaryIsRich = cleanSummary.length >= 180 && normSummary != normTitle && !normSummary.startsWith(normTitle)
    if (summaryIsRich) return@withContext cleanSummary

    val url = item.link.trim()
    if (!url.startsWith("http", ignoreCase = true)) {
      return@withContext cleanSummary.ifBlank { "${item.title}\n\nالمصدر: ${item.source}" }
    }

    excerptCache[url]?.let { if (it.isNotBlank()) return@withContext it }

    var conn: HttpURLConnection? = null
    val extracted = try {
      conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = EXCERPT_TIMEOUT_MS
        readTimeout = EXCERPT_TIMEOUT_MS
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; AsserTV/1.0)")
        setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
        setRequestProperty("Accept-Language", "ar,en;q=0.5")
      }
      if (conn.responseCode !in 200..299) {
        ""
      } else {
        val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(200_000) }
        val doc = Jsoup.parse(html, url)
        val paragraphs = doc.select("article p, main p")
          .map { it.text().replace(Regex("\\s+"), " ").trim() }
          .filter { p ->
            p.length >= 45 &&
              !p.contains("جميع الحقوق محفوظة") &&
              !p.contains("سياسة الخصوصية") &&
              !p.contains("ملفات تعريف الارتباط") &&
              !p.contains("اشترك")
          }
          .distinct()
          .take(4)
        val joined = paragraphs.joinToString("\n\n").take(650)
        if (joined.length >= 80) {
          joined
        } else {
          doc.selectFirst("meta[property=og:description]")?.attr("content")?.trim().orEmpty().take(650)
        }
      }
    } catch (_: Throwable) {
      ""
    } finally {
      try {
        conn?.disconnect()
      } catch (_: Throwable) {
      }
    }

    val finalText = when {
      extracted.length >= 60 -> extracted
      cleanSummary.isNotBlank() -> cleanSummary
      else -> "${item.title}\n\nالمصدر: ${item.source}"
    }
    excerptCache[url] = finalText
    finalText
  }

  fun ensureCacheLoaded(context: Context) {
    if (cacheLoaded) return
    synchronized(this) {
      if (cacheLoaded) return
      runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val live = parseCachedList(prefs.getString(KEY_LIVE_JSON, null))
        val today = todayDateKey()
        val storedDate = prefs.getString(KEY_DIGEST_DATE, "").orEmpty()
        val digest = if (storedDate == today) {
          parseCachedList(prefs.getString(KEY_DIGEST_JSON, null))
        } else {
          prefs.edit().remove(KEY_DIGEST_JSON).putString(KEY_DIGEST_DATE, today).apply()
          emptyList()
        }
        val lastMs = prefs.getLong(KEY_LAST_UPDATED_MS, 0L)
        _stateFlow.value = ArabicNewsState(
          liveHeadlines = live,
          dailyDigestHeadlines = digest,
          lastUpdatedMs = lastMs,
          lastUpdatedLabel = formatTimeLabel(lastMs),
          isLoading = false
        )
      }
      cacheLoaded = true
    }
  }

  /**
   * Returns headlines to display based on local hour and [dailyDigestEnabled].
   * Second value is `true` when serving the 22:00-23:59 Daily Digest.
   */
  fun headlinesForDisplay(
    state: ArabicNewsState,
    dailyDigestEnabled: Boolean,
    calendar: Calendar = Calendar.getInstance()
  ): Pair<List<ArabicNewsHeadline>, Boolean> {
    if (dailyDigestEnabled && isDailyDigestWindowNow(calendar) && state.dailyDigestHeadlines.isNotEmpty()) {
      return state.dailyDigestHeadlines to true
    }
    return state.liveHeadlines to false
  }

  suspend fun refreshIfStale(context: Context, minIntervalMs: Long = 50 * 60_000L) {
    ensureCacheLoaded(context)
    val now = System.currentTimeMillis()
    val current = _stateFlow.value
    if (current.isLoading) return
    if (current.liveHeadlines.isNotEmpty() && (now - current.lastUpdatedMs) < minIntervalMs) return
    refreshNow(context)
  }

  suspend fun refreshNow(context: Context) = withContext(Dispatchers.IO) {
    ensureCacheLoaded(context)
    if (_stateFlow.value.isLoading) return@withContext
    _stateFlow.value = _stateFlow.value.copy(isLoading = true)

    try {
      val allRaw = coroutineScope {
        FEEDS.map { feed ->
          async(Dispatchers.IO) {
            fetchAndParseFeed(feed)
          }
        }.awaitAll().flatten()
      }

      if (allRaw.isEmpty()) {
        // Offline / all feeds failed: stay silently on cached headlines
        _stateFlow.value = _stateFlow.value.copy(isLoading = false)
        return@withContext
      }

      val ranked = NewsHeadlineFilter.filterRankAndDedupe(allRaw, maxItems = MAX_LIVE_HEADLINES)
      if (ranked.isEmpty()) {
        _stateFlow.value = _stateFlow.value.copy(isLoading = false)
        return@withContext
      }

      val newLive = ranked.map {
        ArabicNewsHeadline(
          title = it.title,
          source = it.source,
          link = it.link,
          pubTimeMs = it.pubTimeMs,
          summary = it.description.take(650),
          publishedAt = formatTimeLabel(it.pubTimeMs)
        )
      }

      val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val today = todayDateKey()
      val storedDate = prefs.getString(KEY_DIGEST_DATE, "").orEmpty()
      val existingDigest = if (storedDate == today) _stateFlow.value.dailyDigestHeadlines else emptyList()

      // Accumulate into Daily Digest (deduplicated, capped at 35)
      val mergedDigest = ArrayList<ArabicNewsHeadline>(existingDigest)
      for (item in newLive) {
        val isDup = mergedDigest.any { NewsHeadlineFilter.areNearDuplicates(it.title, item.title) }
        if (!isDup) {
          mergedDigest.add(item)
        }
      }
      val finalDigest = mergedDigest.takeLast(MAX_DIGEST_HEADLINES)

      val nowMs = System.currentTimeMillis()
      prefs.edit()
        .putString(KEY_LIVE_JSON, encodeCachedList(newLive))
        .putString(KEY_DIGEST_JSON, encodeCachedList(finalDigest))
        .putString(KEY_DIGEST_DATE, today)
        .putLong(KEY_LAST_UPDATED_MS, nowMs)
        .apply()

      _stateFlow.value = ArabicNewsState(
        liveHeadlines = newLive,
        dailyDigestHeadlines = finalDigest,
        lastUpdatedMs = nowMs,
        lastUpdatedLabel = formatTimeLabel(nowMs),
        isLoading = false
      )
      AppDiagnosticsLogger.log(
        "ArabicNews",
        "Refreshed ${newLive.size} live headlines (digest=${finalDigest.size} for $today)"
      )
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("ArabicNews", "Refresh skipped: ${t.message}")
      _stateFlow.value = _stateFlow.value.copy(isLoading = false)
    }
  }

  private fun fetchAndParseFeed(feed: NewsFeedSource): List<NewsHeadlineFilter.RawNewsItem> {
    var conn: HttpURLConnection? = null
    return try {
      conn = (URL(feed.url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = FEED_CONNECT_TIMEOUT_MS
        readTimeout = FEED_READ_TIMEOUT_MS
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; AsserTV/1.0)")
        setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.5")
      }
      val code = conn.responseCode
      if (code !in 200..299) return emptyList()
      val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
      if (xml.isBlank()) return emptyList()
      parseRssXml(xml, feed.label)
    } catch (_: Throwable) {
      emptyList()
    } finally {
      try {
        conn?.disconnect()
      } catch (_: Throwable) {
      }
    }
  }

  private fun parseRssXml(xml: String, defaultSource: String): List<NewsHeadlineFilter.RawNewsItem> {
    val out = ArrayList<NewsHeadlineFilter.RawNewsItem>()
    try {
      val parser = Xml.newPullParser()
      parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
      parser.setInput(StringReader(xml))

      var inItem = false
      var currentTag = ""
      var title = ""
      var desc = ""
      var category = ""
      var link = ""
      var source = defaultSource
      var pubDate = ""

      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
          XmlPullParser.START_TAG -> {
            currentTag = parser.name.orEmpty().lowercase(Locale.US)
            if (currentTag == "item" || currentTag == "entry") {
              inItem = true
              title = ""
              desc = ""
              category = ""
              link = ""
              source = defaultSource
              pubDate = ""
            }
          }
          XmlPullParser.TEXT -> {
            if (inItem) {
              val text = parser.text.orEmpty()
              when (currentTag) {
                "title" -> title += text
                "description", "summary" -> if (desc.length < 300) desc += text
                "category" -> category += " $text"
                "link" -> if (link.isBlank()) link = text.trim()
                "source" -> if (text.isNotBlank()) source = text.trim()
                "pubdate", "updated" -> pubDate += text
              }
            }
          }
          XmlPullParser.END_TAG -> {
            val name = parser.name.orEmpty().lowercase(Locale.US)
            if ((name == "item" || name == "entry") && inItem) {
              inItem = false
              val cleanTitle = stripHtml(title)
              if (cleanTitle.isNotBlank()) {
                out.add(
                  NewsHeadlineFilter.RawNewsItem(
                    title = cleanTitle,
                    source = source.ifBlank { defaultSource },
                    description = stripHtml(desc),
                    category = category.trim(),
                    link = link.trim(),
                    pubTimeMs = parseRssDateMs(pubDate)
                  )
                )
              }
              if (out.size >= 25) break
            }
            currentTag = ""
          }
        }
        event = parser.next()
      }
    } catch (_: Throwable) {
      // Partial results are fine
    }
    return out
  }

  private fun stripHtml(raw: String): String {
    return raw
      .replace(Regex("<[^>]+>"), " ")
      .replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&nbsp;", " ")
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  private fun parseRssDateMs(raw: String): Long {
    val clean = raw.trim()
    if (clean.isBlank()) return 0L
    val patterns = listOf(
      "EEE, dd MMM yyyy HH:mm:ss Z",
      "EEE, dd MMM yyyy HH:mm:ss z",
      "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )
    for (p in patterns) {
      try {
        val sdf = SimpleDateFormat(p, Locale.US)
        val parsed = sdf.parse(clean)
        if (parsed != null) return parsed.time
      } catch (_: Throwable) {
      }
    }
    return 0L
  }

  private fun encodeCachedList(items: List<ArabicNewsHeadline>): String {
    val arr = JSONArray()
    for (item in items) {
      val obj = JSONObject()
      obj.put("t", item.title)
      obj.put("s", item.source)
      obj.put("l", item.link)
      obj.put("p", item.pubTimeMs)
      obj.put("d", item.summary)
      obj.put("a", item.publishedAt)
      arr.put(obj)
    }
    return arr.toString()
  }

  private fun parseCachedList(json: String?): List<ArabicNewsHeadline> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(json)
      val out = ArrayList<ArabicNewsHeadline>(arr.length())
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val title = obj.optString("t").trim()
        if (title.isBlank()) continue
        if (!NewsHeadlineFilter.isCleanNewsHeadline(title)) continue
        out.add(
          ArabicNewsHeadline(
            title = title,
            source = obj.optString("s").trim(),
            link = obj.optString("l").trim(),
            pubTimeMs = obj.optLong("p", 0L),
            summary = obj.optString("d").trim(),
            publishedAt = obj.optString("a").trim()
          )
        )
      }
      out
    } catch (_: Throwable) {
      emptyList()
    }
  }
}
