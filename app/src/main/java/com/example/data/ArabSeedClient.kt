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
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

const val ARABSEED_BASE_URL = "https://myseed.sbs"

/**
 * Modular HTTP scraper for ArabSeed / MySeed (myseed.sbs).
 * - Uses `.episodes__list a[href]` (no tag name) for episodes inside `<ul class="episodes__list">`.
 * - Discovers all seasons via WordPress REST API (`/wp-json/wp/v2/search?search=...&per_page=100&page=n`, cap 5).
 * - Falls back to `/find/?word=` HTML search only when the REST API answers with non-JSON.
 * - Lazily fetches episodes only for the active season; caches per-season episode lists in memory.
 */
object ArabSeedClient {
  private const val UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
  private const val MAX_WP_SEARCH_PAGES = 5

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

  /** Session-scoped cache of parsed episode lists keyed by canonical season/sample episode URL. */
  private val seasonEpisodesCache = ConcurrentHashMap<String, List<ScrapedEpisodeItem>>()

  private fun baseUrl(): String = StreamingPortal.effectiveBaseUrl(StreamingPortal.ARABSEED).ifBlank { ARABSEED_BASE_URL }

  private data class HttpResponsePayload(
    val code: Int,
    val body: String,
    val totalPages: Int,
    val contentType: String
  )

  private fun fetchWithHeaders(url: String, referer: String = "${baseUrl()}/", accept: String = "*/*"): HttpResponsePayload? {
    return try {
      val req = Request.Builder()
        .url(url)
        .get()
        .header("User-Agent", UA)
        .header("Referer", referer)
        .header("Accept", accept)
        .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
        .build()
      client.newCall(req).execute().use { resp ->
        val totalPages = resp.header("X-WP-TotalPages")?.trim()?.toIntOrNull() ?: 1
        val ct = resp.header("Content-Type").orEmpty()
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log("ARABSEED", "[ARABSEED] HTTP ${resp.code} for $url", isError = true)
          return HttpResponsePayload(resp.code, body, totalPages, ct)
        }
        HttpResponsePayload(resp.code, body, totalPages, ct)
      }
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("ARABSEED", "[ARABSEED] fetch error: ${t.javaClass.simpleName} ${t.message}", isError = true)
      null
    }
  }

  private fun fetchHtml(url: String, referer: String = "${baseUrl()}/"): String? {
    val resp = fetchWithHeaders(
      url = url,
      referer = referer,
      accept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    ) ?: return null
    return if (resp.code in 200..299) resp.body else null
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

  /**
   * Pure parser for ArabSeed season & episode numbers from percent-decoded URL and title.
   * Priority: url `موسم-(\d+)` -> url `-s(\d+)-eps(\d+)` -> title `موسم N` -> Arabic ordinal.
   */
  internal fun parseSeasonAndEpisode(title: String, url: String): Pair<Int?, Int?> {
    val season = ArabicOrdinalSeasonParser.parseSeasonNumber(title = title, url = url)
    val episode = ArabicOrdinalSeasonParser.parseEpisodeNumber(title = title, url = url)
    return season to episode
  }

  /**
   * Pure parser for a WordPress REST search JSON array of `{title, url}`.
   * Returns null if the body is not a JSON array (signaling caller to use HTML fallback).
   */
  internal fun parseWpSearchJson(jsonBody: String): List<SearchResultItem>? {
    val trimmed = jsonBody.trim()
    if (!trimmed.startsWith("[")) return null
    return try {
      val arr = JSONArray(trimmed)
      val out = ArrayList<SearchResultItem>(arr.length())
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val title = obj.optString("title").trim()
        val url = resolveUrl(obj.optString("url"))
        if (title.isBlank() || url.isBlank()) continue
        val year = yearRegex.find(title)?.groupValues?.getOrNull(1).orEmpty()
        val type = if (title.contains("مسلسل") || title.contains("الحلقة") || url.contains("eps", ignoreCase = true)) {
          "مسلسل"
        } else {
          "فيلم"
        }
        out.add(
          SearchResultItem(
            id = "arabseed_${url.hashCode()}",
            title = title,
            url = url,
            portal = StreamingPortal.ARABSEED,
            posterUrl = "",
            type = type,
            year = year,
            quality = "HD"
          )
        )
      }
      out
    } catch (_: Throwable) {
      null
    }
  }

  /**
   * Pure parser for ArabSeed episode list items from `<ul class="episodes__list">`.
   * Uses the class-only selector `.episodes__list a[href]` with no tag name.
   */
  internal fun parseEpisodesFromHtml(html: String, baseUri: String, defaultSeasonNumber: Int?): List<ScrapedEpisodeItem> {
    if (html.isBlank()) return emptyList()
    val doc = Jsoup.parse(html, baseUri)
    val epLinks = doc.select(".episodes__list a[href]")
    if (epLinks.isEmpty()) return emptyList()

    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val seenEps = HashSet<String>()
    for ((idx, el) in epLinks.withIndex()) {
      val epUrl = el.attr("abs:href").ifBlank { el.attr("href") }.trim()
      if (epUrl.isBlank() || !seenEps.add(epUrl)) continue
      val epTitle = el.attr("title").trim().ifBlank { el.text().trim() }
      val (parsedSeason, parsedEp) = parseSeasonAndEpisode(epTitle, epUrl)
      val epNum = parsedEp ?: (idx + 1)
      val sNum = parsedSeason ?: defaultSeasonNumber ?: 1
      episodes.add(
        ScrapedEpisodeItem(
          episodeNumber = epNum,
          title = epTitle.ifBlank { "الحلقة $epNum" },
          url = epUrl,
          seasonNumber = sNum
        )
      )
    }
    return episodes.sortedBy { it.episodeNumber }
  }

  /**
   * Extracts the `partOfSeries.url` hub link from JSON-LD when present on an episode page.
   */
  internal fun extractPartOfSeriesHub(html: String): String {
    if (html.isBlank() || !html.contains("partOfSeries", ignoreCase = true)) return ""
    return try {
      val doc = Jsoup.parse(html)
      for (script in doc.select("script[type=application/ld+json]")) {
        val raw = script.data().trim()
        if (!raw.contains("partOfSeries", ignoreCase = true)) continue
        val obj = JSONObject(raw)
        val hub = obj.optJSONObject("partOfSeries")?.optString("url")?.trim().orEmpty()
        if (hub.startsWith("http", ignoreCase = true)) return hub
      }
      ""
    } catch (_: Throwable) {
      ""
    }
  }

  /**
   * Fetches all seasons/entries for a query via the open WordPress REST API (`per_page=100`, max 5 pages).
   * Falls back to HTML `/find/?word=` only if the API returns non-JSON.
   */
  suspend fun search(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()
    val encoded = try {
      URLEncoder.encode(cleanQuery, "UTF-8")
    } catch (_: Throwable) {
      cleanQuery.replace(" ", "+")
    }

    val seen = HashSet<String>()
    val allItems = mutableListOf<SearchResultItem>()
    var apiReturnedJson = false

    var page = 1
    var totalPages = 1
    while (page <= totalPages && page <= MAX_WP_SEARCH_PAGES) {
      val apiUrl = "${baseUrl()}/wp-json/wp/v2/search?search=$encoded&per_page=100&page=$page"
      val resp = fetchWithHeaders(apiUrl, accept = "application/json")
      if (resp == null || resp.code !in 200..299) {
        if (page == 1) apiReturnedJson = false
        break
      }
      val parsed = parseWpSearchJson(resp.body)
      if (parsed == null) {
        if (page == 1) apiReturnedJson = false
        break
      }
      apiReturnedJson = true
      totalPages = resp.totalPages.coerceIn(1, MAX_WP_SEARCH_PAGES)
      for (item in parsed) {
        if (seen.add(item.url)) allItems.add(item)
      }
      if (parsed.isEmpty()) break
      page++
    }

    if (!apiReturnedJson) {
      val fallbackResults = searchHtmlFallback(cleanQuery, encoded)
      AppDiagnosticsLogger.log(
        "ARABSEED_SEARCH",
        "[ARABSEED_SEARCH] query='$cleanQuery' raw=${fallbackResults.size} matched=${fallbackResults.size} via=html_fallback"
      )
      return@withContext fallbackResults
    }

    AppDiagnosticsLogger.log(
      "ARABSEED_SEARCH",
      "[ARABSEED_SEARCH] query='$cleanQuery' raw=${allItems.size} matched=${allItems.size} via=wp_rest"
    )
    allItems
  }

  private fun searchHtmlFallback(cleanQuery: String, encoded: String): List<SearchResultItem> {
    val searchUrl = "${baseUrl()}/find/?word=$encoded"
    val html = fetchHtml(searchUrl) ?: run {
      AppDiagnosticsLogger.log("ARABSEED_EMPTY", "[ARABSEED_EMPTY] query=$cleanQuery")
      return emptyList()
    }
    val doc = Jsoup.parse(html, baseUrl())
    val cards = doc.select("a.movie__block")
    if (cards.isEmpty()) {
      AppDiagnosticsLogger.log("ARABSEED_EMPTY", "[ARABSEED_EMPTY] query=$cleanQuery")
      logRawIfEmpty("search:$cleanQuery", html)
      return emptyList()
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
    return results
  }

  /**
   * Builds a clean series-title query from an ArabSeed episode/season title for REST season discovery.
   */
  internal fun extractSeriesSearchTitle(rawTitle: String): String {
    if (rawTitle.isBlank()) return ""
    var cleaned = rawTitle
      .replace(Regex("""^\s*(?:مشاهدة|مشاهده|تحميل)\s+"""), "")
      .replace(Regex("""^\s*(?:مسلسل|انمي|أنمي|فيلم)\s+"""), "")
      .replace(Regex("""(?:الموسم|موسم)\s+.*$"""), "")
      .replace(Regex("""(?:الحلقة|الحلقه|حلقة|حلقه)\s+\d+.*$"""), "")
      .replace(Regex("""\s+(?:مترجم|مترجمة|مترجمه|مدبلج|مدبلجة|مدبلجه|كامل|كاملة|اون\s*لاين).*$"""), "")
      .replace(Regex("""\s+S\d{1,2}\s*(?:E|EPS?)?\d*.*$""", RegexOption.IGNORE_CASE), "")
      .trim()
    if (cleaned.isBlank()) cleaned = rawTitle.trim()
    return cleaned
  }

  /**
   * Groups REST search results into a sorted seasons list (one sample episode URL per season).
   * Strictly avoids fetching every season page on open.
   */
  private fun discoverSeasonsFromRestResults(
    items: List<SearchResultItem>,
    seriesTitleHint: String,
    activeSeasonNumber: Int,
    activePageUrl: String
  ): List<ScrapedSeasonItem> {
    val bySeason = LinkedHashMap<Int, ScrapedSeasonItem>()
    for (item in items) {
      if (seriesTitleHint.isNotBlank()) {
        val m = StrictTitleMatcher.match(
          query = seriesTitleHint,
          candidateTitle = item.title
        )
        if (!m.accepted) continue
      }
      val (parsedSeason, seasonLabel) = ArabicOrdinalSeasonParser.parseSeasonOrLogUnknown(item.title, item.url)
      if (parsedSeason == null || parsedSeason <= 0) {
        if (seasonLabel.isNotBlank()) {
          // Unknown season label already logged by parseSeasonOrLogUnknown; do not collapse to season 1.
          continue
        }
        continue
      }
      if (!bySeason.containsKey(parsedSeason)) {
        bySeason[parsedSeason] = ScrapedSeasonItem(
          seasonNumber = parsedSeason,
          title = "الموسم $parsedSeason",
          url = item.url
        )
      }
    }
    if (activeSeasonNumber > 0 && activePageUrl.isNotBlank() && !bySeason.containsKey(activeSeasonNumber)) {
      bySeason[activeSeasonNumber] = ScrapedSeasonItem(
        seasonNumber = activeSeasonNumber,
        title = "الموسم $activeSeasonNumber",
        url = activePageUrl
      )
    }
    return bySeason.values.sortedBy { it.seasonNumber }
  }

  /**
   * Lazily fetches and caches `.episodes__list a[href]` for a single season sample URL.
   */
  suspend fun fetchEpisodesForSeason(
    seasonSampleUrl: String,
    seasonNumber: Int
  ): List<ScrapedEpisodeItem> = withContext(Dispatchers.IO) {
    val cleanUrl = resolveUrl(seasonSampleUrl)
    if (cleanUrl.isBlank()) return@withContext emptyList()
    val cacheKey = cleanUrl.trimEnd('/').lowercase()
    seasonEpisodesCache[cacheKey]?.let { cached ->
      return@withContext cached
    }
    val html = fetchHtml(cleanUrl) ?: return@withContext emptyList()
    val parsed = parseEpisodesFromHtml(html, baseUrl(), seasonNumber)
      .map { ep -> ep.copy(seasonNumber = if (seasonNumber > 0) seasonNumber else ep.seasonNumber) }
      .sortedBy { it.episodeNumber }
    if (parsed.isNotEmpty()) {
      seasonEpisodesCache[cacheKey] = parsed
    }
    parsed
  }

  /**
   * Re-fetches `/watch/` once to obtain a fresh `myseed` `vids.php?t=...` token when HTTP 410 is hit.
   */
  suspend fun fetchFreshMySeedVidsUrl(watchPageUrl: String): String? = withContext(Dispatchers.IO) {
    val cleanWatch = resolveUrl(watchPageUrl)
    if (cleanWatch.isBlank()) return@withContext null
    val html = fetchHtml(cleanWatch) ?: return@withContext null
    val doc = Jsoup.parse(html, baseUrl())
    for (node in doc.select("[data-link]")) {
      val rawLink = node.attr("data-link").trim()
      if (rawLink.isBlank()) continue
      val decoded = unwrapMySeedEmbedUrl(rawLink)
      if (ServerRanker.isMySeedVidsPhp(decoded)) {
        return@withContext decoded
      }
    }
    null
  }

  suspend fun scrapeSeriesAndServers(
    targetUrl: String,
    titleHint: String = "",
    selectedSeasonHint: Int = 0
  ): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val cleanUrl = resolveUrl(targetUrl)
    if (cleanUrl.isBlank()) return@withContext ScrapedSeriesStructure()
    val pageHtml = fetchHtml(cleanUrl) ?: return@withContext ScrapedSeriesStructure()
    val doc = Jsoup.parse(pageHtml, baseUrl())

    val title = doc.selectFirst("h1")?.text()?.trim()
      .orEmpty()
      .ifBlank { doc.selectFirst("meta[property=og:title]")?.attr("content")?.substringBefore("|")?.trim().orEmpty() }

    val (pageSeasonParsed, pageEpParsed) = parseSeasonAndEpisode(title, cleanUrl)
    val activeSeasonNum = pageSeasonParsed
      ?: selectedSeasonHint.takeIf { it > 0 }
      ?: run {
        if (ArabicOrdinalSeasonParser.containsSeasonWord(title, cleanUrl)) {
          ArabicOrdinalSeasonParser.parseSeasonOrLogUnknown(title, cleanUrl)
        }
        1
      }

    // 1.1 Parse episodes upfront ONLY for the active season using class-only selector `.episodes__list a[href]`
    val activeSeasonEpisodes = parseEpisodesFromHtml(pageHtml, baseUrl(), activeSeasonNum)
      .map { ep -> ep.copy(seasonNumber = activeSeasonNum) }
      .sortedBy { it.episodeNumber }
    if (activeSeasonEpisodes.isNotEmpty()) {
      seasonEpisodesCache[cleanUrl.trimEnd('/').lowercase()] = activeSeasonEpisodes
    }

    val isSeries = cleanUrl.contains("/selary/", ignoreCase = true) ||
      title.contains("مسلسل") ||
      title.contains("الحلقة") ||
      activeSeasonEpisodes.isNotEmpty()

    // 1.2 + 1.4 Discover all seasons via WP REST API without fetching every season page on open
    val seriesQuery = extractSeriesSearchTitle(titleHint.ifBlank { title })
    val restItems = if (isSeries && seriesQuery.isNotBlank()) {
      search(seriesQuery)
    } else {
      emptyList()
    }
    val partOfSeriesHub = extractPartOfSeriesHub(pageHtml)
    val restSeasons = if (isSeries) {
      discoverSeasonsFromRestResults(
        items = restItems,
        seriesTitleHint = seriesQuery,
        activeSeasonNumber = activeSeasonNum,
        activePageUrl = partOfSeriesHub.ifBlank { cleanUrl }.let {
          if (restItems.isEmpty()) cleanUrl else cleanUrl
        }
      )
    } else {
      emptyList()
    }

    // FIX 5 (v1.0.410): Apply the same real-seasons treatment as TopCinema — if the portal page
    // states a different season count than REST-discovered structure, the page wins.
    val seasons = if (!isSeries) {
      emptyList()
    } else {
      val pageSeasonEls = doc.select(".seasons__list a[href], .season__list a[href], .dropdown-menu a[href]")
      val realPageSeasons = mutableListOf<ScrapedSeasonItem>()
      val seenPageS = HashSet<Int>()
      for (el in pageSeasonEls) {
        val href = resolveUrl(el.attr("abs:href").ifBlank { el.attr("href") })
        val text = el.text().trim()
        if (href.isBlank() || (!text.contains("موسم") && !href.contains("season", ignoreCase = true))) continue
        if (seriesQuery.isNotBlank() && !StrictTitleMatcher.match(query = seriesQuery, candidateTitle = text).accepted && !text.startsWith("الموسم")) {
          continue
        }
        val sNum = ArabicOrdinalSeasonParser.parseSeasonNumber(text, href) ?: continue
        if (sNum > 0 && seenPageS.add(sNum)) {
          realPageSeasons.add(ScrapedSeasonItem(seasonNumber = sNum, title = text.ifBlank { "الموسم $sNum" }, url = href))
        }
      }
      val titleHasSeasonSuffix = ArabicOrdinalSeasonParser.parseSeasonNumber(title, "") != null ||
        title.contains("الموسم") ||
        title.contains("season", ignoreCase = true)
      val seasonResult: List<ScrapedSeasonItem>
      val src: String
      val decision: String
      val reason: String
      when {
        realPageSeasons.size > 1 -> {
          seasonResult = realPageSeasons.sortedBy { it.seasonNumber }
          src = "page"
          decision = "page"
          reason = "page_multiple_seasons"
        }
        realPageSeasons.size == 1 && restSeasons.size > 1 -> {
          seasonResult = restSeasons.sortedBy { it.seasonNumber }
          src = "worker"
          decision = "rest"
          reason = "page_single_kept_rest_multi"
        }
        realPageSeasons.size == 1 -> {
          seasonResult = realPageSeasons
          src = "page"
          decision = "page"
          reason = "page_single"
        }
        restSeasons.size > 1 && pageSeasonParsed == 1 && activeSeasonEpisodes.isNotEmpty() && !titleHasSeasonSuffix -> {
          seasonResult = listOf(
            ScrapedSeasonItem(
              seasonNumber = activeSeasonNum,
              title = "الموسم $activeSeasonNum",
              url = cleanUrl
            )
          )
          src = "page"
          decision = "single"
          reason = "page_states_one_no_title_suffix"
        }
        restSeasons.isNotEmpty() -> {
          seasonResult = restSeasons
          src = "worker"
          decision = "rest"
          reason = "rest_fallback"
        }
        else -> {
          seasonResult = emptyList()
          src = "page"
          decision = "page"
          reason = "empty_parse"
        }
      }
      AppDiagnosticsLogger.log(
        "ARABSEED_SEASONS",
        "[ARABSEED_SEASONS] decision=$decision reason=$reason"
      )
      Bug407Helpers.logSeasonsSource(StreamingPortal.ARABSEED.id, seasonResult.size, activeSeasonEpisodes.size, src, reason)
      seasonResult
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

    val rawServers = mutableListOf<ScrapedWatchServer>()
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
      val displayName = ServerRanker.formatProviderLabel(embedUrl, serverNum, qualityLabel)
      rawServers.add(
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
    if (rawServers.isEmpty()) {
      val iframeSrc = watchDoc.selectFirst("iframe#video_frame[src]")?.attr("src").orEmpty().trim()
      if (iframeSrc.isNotBlank()) {
        val resolvedIframe = unwrapMySeedEmbedUrl(iframeSrc)
        if (resolvedIframe.isNotBlank()) {
          val displayName = ServerRanker.formatProviderLabel(resolvedIframe, "1", "Auto HD")
          rawServers.add(
            ScrapedWatchServer(
              id = "arabseed_iframe_${resolvedIframe.hashCode()}",
              name = displayName,
              embedUrl = resolvedIframe,
              qualityLabel = "Auto HD",
              isDirectEmbed = true
            )
          )
        }
      }
    }

    if (rawServers.isEmpty() && watchHtml.isNotBlank()) {
      logRawIfEmpty("watch_servers:$watchUrl", watchHtml)
    }

    // 3.3 Rank servers consistently by reliability store + provider priority
    val rankedServers = ServerRanker.rankServers(StreamingPortal.ARABSEED.id, rawServers)

    val curEpNum = pageEpParsed
      ?: activeSeasonEpisodes.firstOrNull()?.episodeNumber
      ?: 1

    // 1.5 Cross-season nextEpisode resolution
    val nextEpTarget = SeasonHydrationHelper.resolveCrossSeasonNextTarget(
      currentSeason = activeSeasonNum,
      currentEpisode = curEpNum,
      currentSeasonEpisodes = activeSeasonEpisodes,
      seasons = seasons
    )

    AppDiagnosticsLogger.log(
      "ARABSEED",
      "[ARABSEED] scraped season=$activeSeasonNum ep=$curEpNum seasons=${seasons.size} eps=${activeSeasonEpisodes.size} servers=${rankedServers.size} hub=${partOfSeriesHub.isNotBlank()}"
    )

    ScrapedSeriesStructure(
      isSeries = isSeries,
      seriesTitle = title,
      currentSeason = activeSeasonNum,
      selectedSeasonNumber = activeSeasonNum,
      currentEpisodeNumber = curEpNum,
      seasons = seasons,
      episodes = activeSeasonEpisodes,
      nextEpisode = nextEpTarget?.episode,
      watchServers = rankedServers,
      bestCleanPlayerUrl = rankedServers.firstOrNull()?.embedUrl.orEmpty()
    )
  }
}
