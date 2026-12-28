package com.example.data

import com.example.model.DirectStreamResolution
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Plain-HTTP client for EgyBest (egbest.net).
 * - No JavaScript execution and no WebView.
 * - Reads `data-embed-url` server attributes directly from plain HTML.
 * - Extracts direct streams over HTTP for vidara.to, voe.sx, streamtape.com, and uqload.is.
 * - Logs every step as [EGYBEST] and logs each unsupported embed host once.
 */
object EgyBestClient {
  const val EGYBEST_BASE_URL = "https://egbest.net"

  private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val unsupportedHostsLogged = ConcurrentHashMap.newKeySet<String>()

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun extractHost(url: String): String {
    return try {
      URI(url.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    } catch (_: Exception) {
      url.lowercase(Locale.US).substringAfter("://").substringBefore("/").removePrefix("www.")
    }
  }

  private fun fetchHtml(url: String, referer: String = "$EGYBEST_BASE_URL/"): String {
    return try {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", referer)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "ar,en-US;q=0.8,en;q=0.6")
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] HTTP ${resp.code} GET $url", isError = true)
          return ""
        }
        resp.body?.string().orEmpty()
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] GET failed $url err=${e.message}", isError = true)
      ""
    }
  }

  private fun parseSearchHtml(html: String, baseUrl: String): List<SearchResultItem> {
    if (html.isBlank()) return emptyList()
    val doc = Jsoup.parse(html, baseUrl)
    val seenUrls = HashSet<String>()
    val out = ArrayList<SearchResultItem>()

    val links = doc.select("a[href]")
    for (a in links) {
      val rawHref = a.attr("abs:href").ifBlank { a.attr("href") }.trim()
        .substringBefore("#")
      if (!rawHref.startsWith("http", ignoreCase = true)) continue
      val lower = rawHref.lowercase(Locale.US)
      if (!lower.contains("egbest.net")) continue
      if (lower.contains("/wp-") ||
        lower.contains("/category/") ||
        lower.contains("/genre/") ||
        lower.contains("/tag/") ||
        lower.contains("/home") ||
        lower.contains("/smart-search") ||
        lower.contains("/feed") ||
        lower == "$EGYBEST_BASE_URL/" ||
        lower == EGYBEST_BASE_URL
      ) continue

      val pathPart = lower.removePrefix(EGYBEST_BASE_URL).trim('/')
      if (pathPart.isBlank() || !seenUrls.add(rawHref)) continue

      val img = a.selectFirst("img") ?: a.parent()?.selectFirst("img")
      val poster = img?.let {
        it.attr("data-src").ifBlank { it.attr("src") }
      }?.trim().orEmpty()
      val title = a.attr("title").ifBlank {
        img?.attr("alt").orEmpty()
      }.ifBlank {
        a.selectFirst("h2, h3, .title")?.text().orEmpty()
      }.ifBlank {
        a.text()
      }.trim()
      if (title.length < 2) continue

      val yearMatch = Regex("""\b(19\d{2}|20\d{2})\b""").find("$title $rawHref")
      val year = yearMatch?.groupValues?.getOrNull(1).orEmpty()
      val isSeries = lower.contains("%d9%85%d8%b3%d9%84%d8%b3%d9%84") ||
        lower.contains("مسلسل") ||
        lower.contains("%d8%a7%d9%86%d9%85") ||
        title.contains("مسلسل") ||
        title.contains("انمي") ||
        title.contains("الموسم")

      out.add(
        SearchResultItem(
          id = "egb_${rawHref.hashCode()}",
          title = title,
          url = rawHref,
          portal = StreamingPortal.EGYBEST,
          posterUrl = if (poster.startsWith("//")) "https:$poster" else poster,
          type = if (isSeries) "مسلسل" else "فيلم",
          year = year
        )
      )
      if (out.size >= 24) break
    }
    return out
  }

  suspend fun search(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val clean = query.trim()
    if (clean.isBlank()) return@withContext emptyList()
    val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrElse {
      clean.replace(" ", "+")
    }
    val primaryUrl = "$EGYBEST_BASE_URL/home/?q=$encoded"
    val primaryHtml = fetchHtml(primaryUrl)
    val primaryResults = parseSearchHtml(primaryHtml, primaryUrl)
    AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] search url=$primaryUrl count=${primaryResults.size}")
    if (primaryResults.isNotEmpty()) return@withContext primaryResults

    val fallbackUrl = "$EGYBEST_BASE_URL/smart-search/?q=$encoded"
    val fallbackHtml = fetchHtml(fallbackUrl)
    val fallbackResults = parseSearchHtml(fallbackHtml, fallbackUrl)
    AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] search_fallback url=$fallbackUrl count=${fallbackResults.size}")
    fallbackResults
  }

  fun isSupportedHost(hostOrUrl: String): Boolean {
    val h = if (hostOrUrl.contains("://")) extractHost(hostOrUrl) else hostOrUrl.lowercase(Locale.US)
    return h.contains("vidara.to") ||
      h.contains("voe.sx") ||
      h.contains("streamtape.com") ||
      h.contains("uqload.")
  }

  suspend fun scrapeTitlePage(pageUrl: String): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val cleanUrl = pageUrl.trim()
    if (!cleanUrl.startsWith("http", ignoreCase = true)) return@withContext ScrapedSeriesStructure()
    val html = fetchHtml(cleanUrl)
    if (html.isBlank()) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] scrape failed (empty html) url=$cleanUrl", isError = true)
      return@withContext ScrapedSeriesStructure()
    }
    val doc = Jsoup.parse(html, cleanUrl)
    val pageTitle = doc.selectFirst("h1")?.text()?.trim()
      ?: doc.title().trim()

    // Read every server element carrying data-embed-url directly (no JS, no WebView)
    val serverElements = doc.select("[data-embed-url]")
    val seenEmbeds = HashSet<String>()
    val servers = ArrayList<ScrapedWatchServer>()
    for ((idx, el) in serverElements.withIndex()) {
      val embedUrl = el.attr("data-embed-url").trim()
      if (!embedUrl.startsWith("http", ignoreCase = true) || !seenEmbeds.add(embedUrl)) continue
      val host = extractHost(embedUrl).ifBlank { "server-${idx + 1}" }
      val supported = isSupportedHost(host)
      if (!supported && unsupportedHostsLogged.add(host)) {
        AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] unsupported host=$host url=$embedUrl")
      }
      val label = if (supported) host else "$host (غير مدعوم)"
      servers.add(
        ScrapedWatchServer(
          id = "egb_srv_${idx + 1}",
          name = label,
          embedUrl = embedUrl,
          qualityLabel = if (supported) "HTTP" else "غير مدعوم",
          isDirectEmbed = false
        )
      )
    }

    // Parse seasons & episodes if present on the title page
    val seasonItems = ArrayList<ScrapedSeasonItem>()
    val episodeItems = ArrayList<ScrapedEpisodeItem>()
    val seenSeasonUrls = HashSet<String>()
    val seenEpisodeUrls = HashSet<String>()
    for (a in doc.select("a[href]")) {
      val href = a.attr("abs:href").trim().substringBefore("#")
      val text = a.text().trim()
      if (!href.startsWith("http", ignoreCase = true) || text.isBlank()) continue
      val lower = href.lowercase(Locale.US)
      val epMatch = Regex("""(?:الحلقة|episode|ep)\s*(\d+)""", RegexOption.IGNORE_CASE).find(text)
      if (epMatch != null && (lower.contains("egbest.net")) && seenEpisodeUrls.add(href)) {
        val epNum = epMatch.groupValues[1].toIntOrNull() ?: (episodeItems.size + 1)
        episodeItems.add(
          ScrapedEpisodeItem(
            episodeNumber = epNum,
            title = text,
            url = href,
            seasonNumber = 1
          )
        )
        continue
      }
      val sMatch = Regex("""(?:الموسم|season)\s*(\d+)""", RegexOption.IGNORE_CASE).find(text)
      if (sMatch != null && lower.contains("egbest.net") && seenSeasonUrls.add(href)) {
        val sNum = sMatch.groupValues[1].toIntOrNull() ?: (seasonItems.size + 1)
        seasonItems.add(
          ScrapedSeasonItem(
            seasonNumber = sNum,
            title = text,
            url = href
          )
        )
      }
    }

    AppDiagnosticsLogger.log(
      "EGYBEST",
      "[EGYBEST] scraped url=$cleanUrl servers=${servers.size} seasons=${seasonItems.size} episodes=${episodeItems.size}"
    )

    ScrapedSeriesStructure(
      isSeries = seasonItems.isNotEmpty() || episodeItems.isNotEmpty(),
      seriesTitle = pageTitle,
      currentSeason = 1,
      selectedSeasonNumber = 1,
      currentEpisodeNumber = episodeItems.firstOrNull()?.episodeNumber ?: 1,
      seasons = seasonItems.sortedBy { it.seasonNumber },
      episodes = episodeItems.sortedBy { it.episodeNumber },
      watchServers = servers
    )
  }

  /**
   * Plain-HTTP stream extractor for EgyBest embed hosts. Never opens a WebView.
   */
  suspend fun extractDirectStream(
    embedUrl: String,
    refererUrl: String = "$EGYBEST_BASE_URL/"
  ): DirectStreamResolution = withContext(Dispatchers.IO) {
    val cleanEmbed = embedUrl.trim()
    val host = extractHost(cleanEmbed)
    if (!isSupportedHost(host)) {
      if (host.isNotBlank() && unsupportedHostsLogged.add(host)) {
        AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] unsupported host=$host url=$cleanEmbed")
      }
      return@withContext DirectStreamResolution()
    }
    val html = fetchHtml(cleanEmbed, referer = refererUrl.ifBlank { "$EGYBEST_BASE_URL/" })
    if (html.isBlank()) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] extract failed (empty html) host=$host url=$cleanEmbed", isError = true)
      return@withContext DirectStreamResolution()
    }

    val extractedUrl = when {
      host.contains("vidara.to") -> extractGenericM3u8OrMp4(html)
      host.contains("voe.sx") -> extractVoeStream(html)
      host.contains("streamtape.com") -> extractStreamtapeStream(html)
      host.contains("uqload.") -> extractGenericM3u8OrMp4(html)
      else -> ""
    }

    if (extractedUrl.isNotBlank()) {
      val origin = runCatching {
        val u = URI(cleanEmbed)
        "${u.scheme}://${u.host}"
      }.getOrDefault("")
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] extracted host=$host stream=$extractedUrl")
      DirectStreamResolution(
        primaryStreamUrl = extractedUrl,
        refererUrl = cleanEmbed,
        originUrl = origin
      )
    } else {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] no_media host=$host url=$cleanEmbed", isError = true)
      DirectStreamResolution()
    }
  }

  private fun extractGenericM3u8OrMp4(html: String): String {
    val m3u8 = Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
      .find(html)?.value?.replace("\\/", "/")
    if (!m3u8.isNullOrBlank()) return m3u8
    val mp4 = Regex("""https?://[^\s"'<>\\]+\.mp4[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
      .find(html)?.value?.replace("\\/", "/")
    return mp4.orEmpty()
  }

  private fun extractVoeStream(html: String): String {
    val hlsDirect = Regex("""'hls'\s*:\s*'([^']+)'|"hls"\s*:\s*"([^"]+)"""").find(html)
    val raw = hlsDirect?.groupValues?.getOrNull(1)?.ifBlank { hlsDirect.groupValues.getOrNull(2).orEmpty() }.orEmpty()
    if (raw.startsWith("http")) return raw
    return extractGenericM3u8OrMp4(html)
  }

  private fun extractStreamtapeStream(html: String): String {
    val tokenMatch = Regex("""get_video\?id=([^&"']+)&expires=([^&"']+)&ip=([^&"']+)&token=([^&"']+)""").find(html)
    if (tokenMatch != null) {
      return "https://streamtape.com/get_video?id=${tokenMatch.groupValues[1]}&expires=${tokenMatch.groupValues[2]}&ip=${tokenMatch.groupValues[3]}&token=${tokenMatch.groupValues[4]}&stream=1"
    }
    return extractGenericM3u8OrMp4(html)
  }
}
