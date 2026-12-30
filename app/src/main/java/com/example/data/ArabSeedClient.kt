package com.example.data

import android.util.Base64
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
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

const val ARABSEED_BASE_URL = "https://myseed.sbs"

/**
 * Modular HTTP scraper for ArabSeed / MySeed (myseed.sbs),
 * using selectors derived directly from live HTML.
 * Logs first 2000 chars under [ARABSEED_RAW] if any parse step returns zero results.
 */
object ArabSeedClient {
  private const val UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

  private val client: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
      .callTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun baseUrl(): String = StreamingPortal.effectiveBaseUrl(StreamingPortal.ARABSEED).ifBlank { ARABSEED_BASE_URL }

  private fun fetchHtml(url: String, referer: String = "${baseUrl()}/"): String? {
    return try {
      val req = Request.Builder()
        .url(url)
        .get()
        .header("User-Agent", UA)
        .header("Referer", referer)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
        .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log("ARABSEED", "[ARABSEED] HTTP ${resp.code} for $url", isError = true)
          return null
        }
        resp.body?.string()
      }
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("ARABSEED", "[ARABSEED] fetch error: ${t.javaClass.simpleName} ${t.message}", isError = true)
      null
    }
  }

  private fun logRawIfEmpty(step: String, html: String) {
    val snippet = html.replace("\r", " ").replace("\n", " ").take(2000)
    AppDiagnosticsLogger.log("ARABSEED_RAW", "[ARABSEED_RAW] step=$step html=$snippet")
  }

  private fun resolveUrl(raw: String): String {
    val clean = raw.trim()
    if (clean.isBlank()) return ""
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
      return clean
    }
    return try {
      URI("${baseUrl()}/").resolve(clean).toString()
    } catch (_: Throwable) {
      clean
    }
  }

  /**
   * Decodes MySeed's base64 wrapper links: https://m.myseed.pics/vid/?id=<base64>
   */
  internal fun unwrapMySeedEmbedUrl(rawLink: String): String {
    val clean = resolveUrl(rawLink)
    if (clean.isBlank()) return ""
    if (clean.contains("vid/?id=", ignoreCase = true)) {
      return try {
        val rawId = clean.substringAfter("id=").substringBefore("&")
        val decodedId = URLDecoder.decode(rawId, "UTF-8")
        val padded = when (decodedId.length % 4) {
          2 -> "$decodedId=="
          3 -> "$decodedId="
          else -> decodedId
        }
        val decoded = String(Base64.decode(padded, Base64.DEFAULT or Base64.URL_SAFE), Charsets.UTF_8).trim()
        if (decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
          decoded
        } else {
          clean
        }
      } catch (_: Throwable) {
        clean
      }
    }
    return clean
  }

  private val yearRegex = Regex("""\b(19\d{2}|20\d{2})\b""")
  private val episodeNumRegex = Regex("""(?:الحلقة|حلقة|eps?|episode)\s*[-_]?\s*(\d{1,4})""", RegexOption.IGNORE_CASE)
  private val seasonNumRegex = Regex("""(?:الموسم|موسم|s)\s*[-_]?\s*(\d{1,2})""", RegexOption.IGNORE_CASE)

  suspend fun search(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()
    val encoded = try {
      URLEncoder.encode(cleanQuery, "UTF-8")
    } catch (_: Throwable) {
      cleanQuery.replace(" ", "+")
    }
    val searchUrl = "${baseUrl()}/find/?word=$encoded"
    val html = fetchHtml(searchUrl) ?: run {
      AppDiagnosticsLogger.log("ARABSEED_EMPTY", "[ARABSEED_EMPTY] query=$cleanQuery")
      return@withContext emptyList()
    }
    val doc = Jsoup.parse(html, baseUrl())
    val cards = doc.select("a.movie__block")
    if (cards.isEmpty()) {
      AppDiagnosticsLogger.log("ARABSEED_EMPTY", "[ARABSEED_EMPTY] query=$cleanQuery")
      logRawIfEmpty("search:$cleanQuery", html)
      return@withContext emptyList()
    }

    val seen = HashSet<String>()
    val results = mutableListOf<SearchResultItem>()
    for (card in cards) {
      val href = resolveUrl(card.attr("href"))
      if (href.isBlank() || !seen.add(href)) continue
      val title = card.attr("title").trim()
        .ifBlank { card.selectFirst("div.post__info h3")?.text()?.trim().orEmpty() }
      if (title.isBlank()) continue
      val imgEl = card.selectFirst("div.post__image img")
      val poster = resolveUrl(
        imgEl?.attr("src").orEmpty().ifBlank { imgEl?.attr("data-src").orEmpty() }
      )
      val type = card.selectFirst("div.post__category")?.text()?.trim().orEmpty()
        .ifBlank { if (title.contains("مسلسل")) "مسلسل" else "فيلم" }
      val quality = card.selectFirst("div.__quality")?.text()?.trim().orEmpty().ifBlank { "HD" }
      val rating = card.selectFirst("div.post__ratings")?.text()?.trim().orEmpty()
      val description = card.selectFirst("div.post__info p")?.text()?.trim().orEmpty()
      val year = yearRegex.find(title)?.groupValues?.getOrNull(1).orEmpty()

      results.add(
        SearchResultItem(
          id = "arabseed_${href.hashCode()}",
          title = title,
          url = href,
          portal = StreamingPortal.ARABSEED,
          posterUrl = poster,
          type = type,
          year = year,
          quality = quality,
          description = description,
          rating = rating
        )
      )
    }
    if (results.isEmpty()) {
      AppDiagnosticsLogger.log("ARABSEED_EMPTY", "[ARABSEED_EMPTY] query=$cleanQuery")
      logRawIfEmpty("search_parsed_empty:$cleanQuery", html)
    }
    results
  }

  suspend fun scrapeSeriesAndServers(targetUrl: String): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val cleanUrl = resolveUrl(targetUrl)
    if (cleanUrl.isBlank()) return@withContext ScrapedSeriesStructure()
    val pageHtml = fetchHtml(cleanUrl) ?: return@withContext ScrapedSeriesStructure()
    val doc = Jsoup.parse(pageHtml, baseUrl())

    val title = doc.selectFirst("h1")?.text()?.trim()
      .orEmpty()
      .ifBlank { doc.selectFirst("meta[property=og:title]")?.attr("content")?.substringBefore("|")?.trim().orEmpty() }

    val isSeries = cleanUrl.contains("/selary/", ignoreCase = true) ||
      title.contains("مسلسل") ||
      title.contains("الحلقة")

    // Collect episodes from div.episodes__list a (confirmed live selector on /selary/ pages)
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val seenEps = HashSet<String>()
    val epLinks = doc.select("div.episodes__list a[href]")
    for ((idx, el) in epLinks.withIndex()) {
      val epUrl = resolveUrl(el.attr("href"))
      if (epUrl.isBlank() || !seenEps.add(epUrl)) continue
      val epTitle = el.attr("title").trim().ifBlank { el.text().trim() }
      val epNum = episodeNumRegex.find(epTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: episodeNumRegex.find(epUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: (idx + 1)
      val sNum = seasonNumRegex.find(epTitle)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
      episodes.add(
        ScrapedEpisodeItem(
          episodeNumber = epNum,
          title = epTitle.ifBlank { "الحلقة $epNum" },
          url = epUrl,
          seasonNumber = sNum
        )
      )
    }
    val sortedEpisodes = episodes.sortedBy { it.episodeNumber }
    val seasons = if (sortedEpisodes.isNotEmpty()) {
      sortedEpisodes.map { it.seasonNumber }.distinct().sorted().map { sNum ->
        ScrapedSeasonItem(seasonNumber = sNum, title = "الموسم $sNum", url = cleanUrl)
      }
    } else {
      emptyList()
    }

    // Resolve /watch/ page
    val watchBtnHref = doc.selectFirst("a.watch__btn[href]")?.attr("href").orEmpty()
    val watchUrl = when {
      cleanUrl.trimEnd('/').endsWith("/watch", ignoreCase = true) -> cleanUrl
      watchBtnHref.isNotBlank() -> resolveUrl(watchBtnHref)
      else -> "${cleanUrl.trimEnd('/')}/watch/"
    }

    val watchHtml = if (watchUrl == cleanUrl) pageHtml else fetchHtml(watchUrl, referer = cleanUrl).orEmpty()
    val watchDoc = if (watchHtml.isNotBlank()) Jsoup.parse(watchHtml, baseUrl()) else doc

    val servers = mutableListOf<ScrapedWatchServer>()
    val seenServers = HashSet<String>()
    val serverNodes = watchDoc.select("[data-link]")
    for ((idx, node) in serverNodes.withIndex()) {
      val rawLink = node.attr("data-link").trim()
      if (rawLink.isBlank()) continue
      val embedUrl = unwrapMySeedEmbedUrl(rawLink)
      if (embedUrl.isBlank() || !seenServers.add(embedUrl)) continue
      val serverNum = node.attr("data-server").trim().ifBlank { (idx + 1).toString() }
      val qualityAttr = node.attr("data-qu").trim()
      val qualityLabel = if (qualityAttr.isNotBlank()) "${qualityAttr}p" else "Auto HD"
      val hostLabel = try {
        URI(embedUrl).host?.removePrefix("www.")?.substringBefore('.').orEmpty()
      } catch (_: Throwable) {
        ""
      }
      val displayName = if (hostLabel.isNotBlank()) "سيرفر $serverNum ($hostLabel)" else "سيرفر $serverNum"
      servers.add(
        ScrapedWatchServer(
          id = "arabseed_srv_${idx}_${embedUrl.hashCode()}",
          name = displayName,
          embedUrl = embedUrl,
          qualityLabel = qualityLabel,
          isDirectEmbed = true
        )
      )
    }

    // Fallback to iframe#video_frame[src]
    if (servers.isEmpty()) {
      val iframeSrc = watchDoc.selectFirst("iframe#video_frame[src]")?.attr("src").orEmpty().trim()
      if (iframeSrc.isNotBlank()) {
        val resolvedIframe = unwrapMySeedEmbedUrl(iframeSrc)
        if (resolvedIframe.isNotBlank()) {
          servers.add(
            ScrapedWatchServer(
              id = "arabseed_iframe_${resolvedIframe.hashCode()}",
              name = "سيرفر رئيسي",
              embedUrl = resolvedIframe,
              qualityLabel = "Auto HD",
              isDirectEmbed = true
            )
          )
        }
      }
    }

    if (servers.isEmpty() && watchHtml.isNotBlank()) {
      logRawIfEmpty("watch_servers:$watchUrl", watchHtml)
    }

    val curEpNum = episodeNumRegex.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?: sortedEpisodes.firstOrNull()?.episodeNumber ?: 1
    val curSeasonNum = seasonNumRegex.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?: seasons.firstOrNull()?.seasonNumber ?: 1

    ScrapedSeriesStructure(
      isSeries = isSeries || sortedEpisodes.isNotEmpty(),
      seriesTitle = title,
      currentSeason = curSeasonNum,
      selectedSeasonNumber = curSeasonNum,
      currentEpisodeNumber = curEpNum,
      seasons = seasons,
      episodes = sortedEpisodes,
      nextEpisode = sortedEpisodes.firstOrNull { it.episodeNumber == curEpNum + 1 },
      watchServers = servers,
      bestCleanPlayerUrl = servers.firstOrNull()?.embedUrl.orEmpty()
    )
  }
}
