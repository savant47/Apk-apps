package com.example.data

import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Target for opening a known TV episode directly (from Trakt التالي للمشاهدة
 * or continue-watching when a specific episode is needed) without ever opening
 * the search screen.
 */
data class DirectEpisodeTarget(
  val tmdbId: Int,
  val season: Int,
  val episode: Int,
  val title: String,
  val year: String = "",
  val resumeSeekMs: Long = 0L,
  val preferredPortal: StreamingPortal? = null
)

data class DirectEpisodePortalResult(
  val portal: StreamingPortal,
  val item: SearchResultItem?,
  val resolvedUrl: String,
  val resolved: Boolean,
  val reason: String = ""
)

data class TmdbShowMeta(
  val tmdbId: Int,
  val exactTitle: String,
  val year: String
)

/**
 * Direct episode resolver used ONLY by the Trakt next-to-watch cards and
 * continue-watching when a specific episode is requested.
 *
 * - Never opens the search screen.
 * - Never modifies or replaces existing search behavior.
 * - WatchSeries: builds `/tv/<slug>/<tmdbId>/<season>/<episode>` directly from TMDB ID.
 * - TopCinema & EgyBest: resolves the show ONCE by exact title + year from TMDB,
 *   then opens that show's page and exact season/episode.
 * - Logs `[EPISODE_DIRECT] tmdbId=... season=... episode=... portal=... url=... resolved=...`.
 */
object DirectEpisodeResolver {

  private const val TMDB_API_KEY = "829a43a98259bc44cae297489c7e3bba"
  private const val TMDB_BASE_URL = "https://api.themoviedb.org/3"
  private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun slugify(raw: String): String {
    return raw.lowercase(Locale.US)
      .replace(Regex("[^a-z0-9]+"), "-")
      .trim('-')
      .ifBlank { "watch" }
  }

  /**
   * Builds the direct WatchSeries episode URL from TMDB id:
   * `<base>/tv/<slug>/<tmdbId>/<season>/<episode>`.
   */
  fun buildWatchSeriesEpisodeUrl(
    baseUrl: String,
    title: String,
    tmdbId: Int,
    season: Int,
    episode: Int
  ): String {
    val cleanBase = baseUrl.trimEnd('/').ifBlank { "https://watchseries.bar" }
    val slug = slugify(title)
    val safeS = season.coerceAtLeast(1)
    val safeE = episode.coerceAtLeast(1)
    return "$cleanBase/tv/$slug/$tmdbId/$safeS/$safeE"
  }

  private fun logDirectResult(
    tmdbId: Int,
    season: Int,
    episode: Int,
    portal: StreamingPortal,
    url: String,
    resolved: Boolean,
    reason: String = ""
  ) {
    val suffix = if (reason.isNotBlank()) " reason=$reason" else ""
    AppDiagnosticsLogger.log(
      "EPISODE_DIRECT",
      "[EPISODE_DIRECT] tmdbId=$tmdbId season=$season episode=$episode portal=${portal.id} url=$url resolved=$resolved$suffix",
      isError = !resolved
    )
  }

  /**
   * Resolves canonical TMDB metadata (id, exact original English title, first_air_date year).
   * If `tmdbId > 0`, queries `/tv/{tmdbId}` directly. Otherwise resolves once via `/search/tv`.
   */
  suspend fun resolveTmdbShowMeta(
    tmdbId: Int,
    title: String,
    year: String = ""
  ): TmdbShowMeta = withContext(Dispatchers.IO) {
    val cleanTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(title)
      .ifBlank { title }
      .trim()
    val cleanYear = year.trim().take(4)

    if (tmdbId > 0) {
      val fetched = fetchJson("$TMDB_BASE_URL/tv/$tmdbId?api_key=$TMDB_API_KEY&language=en-US")
      if (fetched != null) {
        val exactName = fetched.optString("name", "")
          .ifBlank { fetched.optString("original_name", "") }
          .ifBlank { cleanTitle }
        val firstAir = fetched.optString("first_air_date", "")
        val resolvedYear = firstAir.take(4).takeIf { it.length == 4 }.orEmpty().ifBlank { cleanYear }
        return@withContext TmdbShowMeta(
          tmdbId = tmdbId,
          exactTitle = exactName,
          year = resolvedYear
        )
      }
      return@withContext TmdbShowMeta(tmdbId = tmdbId, exactTitle = cleanTitle, year = cleanYear)
    }

    if (cleanTitle.isBlank()) {
      return@withContext TmdbShowMeta(tmdbId = 0, exactTitle = "", year = cleanYear)
    }

    val encoded = runCatching { URLEncoder.encode(cleanTitle, "UTF-8") }.getOrElse { cleanTitle }
    val yearParam = if (cleanYear.length == 4 && cleanYear.all { it.isDigit() }) {
      "&first_air_date_year=$cleanYear"
    } else ""
    val searchJson = fetchJson("$TMDB_BASE_URL/search/tv?api_key=$TMDB_API_KEY&language=en-US&query=$encoded$yearParam")
    val results = searchJson?.optJSONArray("results")
    if (results != null && results.length() > 0) {
      val normQuery = StrictTitleMatcher.normalize(cleanTitle)
      var chosen: JSONObject? = null
      for (i in 0 until results.length()) {
        val obj = results.optJSONObject(i) ?: continue
        val name = obj.optString("name", "")
        val origName = obj.optString("original_name", "")
        val airYear = obj.optString("first_air_date", "").take(4)
        val exactMatch = StrictTitleMatcher.normalize(name) == normQuery ||
          StrictTitleMatcher.normalize(origName) == normQuery
        val yearOk = cleanYear.isBlank() || airYear.isBlank() ||
          abs((airYear.toIntOrNull() ?: 0) - (cleanYear.toIntOrNull() ?: 0)) <= 1
        if (exactMatch && yearOk) {
          chosen = obj
          break
        }
      }
      val best = chosen ?: results.optJSONObject(0)
      if (best != null) {
        val bestId = best.optInt("id", 0)
        val bestTitle = best.optString("name", "")
          .ifBlank { best.optString("original_name", "") }
          .ifBlank { cleanTitle }
        val bestYear = best.optString("first_air_date", "").take(4).ifBlank { cleanYear }
        return@withContext TmdbShowMeta(tmdbId = bestId, exactTitle = bestTitle, year = bestYear)
      }
    }

    TmdbShowMeta(tmdbId = 0, exactTitle = cleanTitle, year = cleanYear)
  }

  /**
   * Resolves all supported portals directly in parallel, returning results as soon as each completes.
   */
  suspend fun resolveAllPortalsDirect(
    target: DirectEpisodeTarget,
    enabledPortals: List<StreamingPortal>,
    onPortalResolved: suspend (DirectEpisodePortalResult) -> Unit
  ) = coroutineScope {
    val meta = resolveTmdbShowMeta(target.tmdbId, target.title, target.year)
    val safeS = target.season.coerceAtLeast(1)
    val safeE = target.episode.coerceAtLeast(1)

    val jobs = enabledPortals.distinct().map { portal ->
      async {
        val res = when (portal) {
          StreamingPortal.WATCH_SERIES -> resolveWatchSeriesDirect(meta, safeS, safeE)
          StreamingPortal.TOP_CINEMA -> resolveTopCinemaDirect(meta, safeS, safeE)
          StreamingPortal.AKWAM -> resolveAkwamDirect(meta, safeS, safeE)
          StreamingPortal.EGYBEST -> resolveEgyBestDirect(meta, safeS, safeE)
          else -> {
            logDirectResult(meta.tmdbId, safeS, safeE, portal, "", false, reason = "unsupported_direct_portal")
            DirectEpisodePortalResult(
              portal = portal,
              item = null,
              resolvedUrl = "",
              resolved = false,
              reason = "unsupported_direct_portal"
            )
          }
        }
        onPortalResolved(res)
      }
    }
    jobs.forEach { it.await() }
  }

  private fun resolveWatchSeriesDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    if (meta.tmdbId <= 0) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.WATCH_SERIES, "", false, reason = "missing_tmdb_id")
      return DirectEpisodePortalResult(
        portal = StreamingPortal.WATCH_SERIES,
        item = null,
        resolvedUrl = "",
        resolved = false,
        reason = "missing_tmdb_id"
      )
    }
    val base = StreamingPortal.effectiveBaseUrl(StreamingPortal.WATCH_SERIES)
    val url = buildWatchSeriesEpisodeUrl(
      baseUrl = base,
      title = meta.exactTitle,
      tmdbId = meta.tmdbId,
      season = season,
      episode = episode
    )
    val item = SearchResultItem(
      id = "ws_direct_${meta.tmdbId}_${season}_${episode}",
      title = if (meta.year.isNotBlank()) "${meta.exactTitle} (${meta.year})" else meta.exactTitle,
      url = url,
      portal = StreamingPortal.WATCH_SERIES,
      type = "مسلسل (WatchSeries)",
      year = meta.year,
      quality = "1080p"
    )
    logDirectResult(meta.tmdbId, season, episode, StreamingPortal.WATCH_SERIES, url, true)
    return DirectEpisodePortalResult(
      portal = StreamingPortal.WATCH_SERIES,
      item = item,
      resolvedUrl = url,
      resolved = true
    )
  }

  /**
   * Resolves a show ONCE on TopCinema by exact TMDB title + year (no spin-offs / fuzzy matches),
   * returning the show's page URL if and only if an exact match exists.
   */
  private fun resolveTopCinemaDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val cleanTitle = meta.exactTitle.trim()
    if (cleanTitle.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.TOP_CINEMA, "", false, reason = "blank_title")
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, "blank_title")
    }
    val baseHome = StreamingPortal.TOP_CINEMA.homeUrl
      .substringBefore("/home")
      .trimEnd('/')
      .ifBlank { "https://topcineema.co" }
    val encoded = runCatching { URLEncoder.encode(cleanTitle, "UTF-8") }.getOrElse { cleanTitle }
    val lookupUrl = "$baseHome/search/?query=$encoded&type=series"
    val htmlPair = fetchHtml(lookupUrl, referer = "$baseHome/")
    if (htmlPair == null || htmlPair.first.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.TOP_CINEMA, "", false, reason = "http_empty")
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, "http_empty")
    }

    val (html, resolvedPageUrl) = htmlPair
    val doc = Jsoup.parse(html, resolvedPageUrl)
    val origin = extractOrigin(resolvedPageUrl, baseHome)
    val normQuery = StrictTitleMatcher.normalize(cleanTitle)
    val qYear = meta.year.toIntOrNull()

    val candidates = doc.select("div.Small--Box, article, a.recent--block")
    var matchedUrl = ""
    var matchedTitle = ""
    var matchedYear = ""

    for (el in candidates) {
      val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
      val rawLink = anchor.attr("href").trim()
      if (rawLink.isBlank() || rawLink.startsWith("#") || rawLink.startsWith("javascript:")) continue
      if (rawLink.contains("/recent/") || rawLink.contains("/category/") || rawLink.contains("/tag/") || rawLink.contains("/page/")) continue
      val absUrl = resolveUrl(origin, rawLink)
      if (!StreamingPortal.isRealTitleUrl(absUrl, StreamingPortal.TOP_CINEMA)) continue

      val rawTitle = el.selectFirst(".title, h3, h2, .Box--Title")?.text()?.trim()
        .orEmpty()
        .ifBlank { anchor.attr("title").trim() }
        .ifBlank { anchor.text().trim() }
      if (rawTitle.isBlank()) continue

      val candNorm = StrictTitleMatcher.normalize(rawTitle)
      if (candNorm != normQuery) continue

      val candYear = StrictTitleMatcher.extractYear(rawTitle)
        ?: StrictTitleMatcher.extractYear(el.text())
      if (qYear != null && candYear != null && abs(candYear - qYear) > 1) continue

      matchedUrl = absUrl
      matchedTitle = rawTitle
      matchedYear = candYear?.toString().orEmpty().ifBlank { meta.year }
      break
    }

    if (matchedUrl.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.TOP_CINEMA, "", false, reason = "no_exact_match")
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, "no_exact_match")
    }

    val item = SearchResultItem(
      id = "tc_direct_${meta.tmdbId}_${season}_${episode}",
      title = matchedTitle.ifBlank { meta.exactTitle },
      url = matchedUrl,
      portal = StreamingPortal.TOP_CINEMA,
      type = "مسلسل (TopCinema)",
      year = matchedYear,
      quality = "1080p"
    )
    logDirectResult(meta.tmdbId, season, episode, StreamingPortal.TOP_CINEMA, matchedUrl, true)
    return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, item, matchedUrl, true)
  }

  /**
   * Resolves a show ONCE on Akwam by exact TMDB title + year (trying the English title and
   * Arabic TMDB title when available), opens its `/series/<id>/<slug>` page, then picks the
   * exact season and episode link when present.
   */
  private suspend fun resolveAkwamDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val cleanTitle = meta.exactTitle.trim()
    if (cleanTitle.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.AKWAM, "", false, reason = "blank_title")
      return DirectEpisodePortalResult(StreamingPortal.AKWAM, null, "", false, "blank_title")
    }
    val base = StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM).trimEnd('/').ifBlank { "https://akwam.ss" }
    val arabicTitle = if (meta.tmdbId > 0) {
      runCatching { TmdbCatalogClient.getArabicTitle(meta.tmdbId, "tv") }.getOrDefault("").trim()
    } else {
      ""
    }
    val queriesToTry = buildList {
      add(cleanTitle)
      if (arabicTitle.isNotBlank() && !arabicTitle.equals(cleanTitle, ignoreCase = true)) {
        add(arabicTitle)
      }
    }
    val qYear = meta.year.toIntOrNull()
    val seriesPathRegex = Regex("/series/\\d+/[^/?#]+", RegexOption.IGNORE_CASE)

    var matchedSeriesUrl = ""
    var matchedTitle = ""
    var matchedYear = ""

    for (q in queriesToTry) {
      val encoded = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrElse { q }
      val lookupUrl = "$base/search?q=$encoded"
      val htmlPair = fetchHtml(lookupUrl, referer = "$base/") ?: continue
      val (html, resolvedPageUrl) = htmlPair
      if (html.isBlank()) continue

      val doc = Jsoup.parse(html, resolvedPageUrl)
      val origin = extractOrigin(resolvedPageUrl, base)
      val normQuery = StrictTitleMatcher.normalize(q)
      val normEn = StrictTitleMatcher.normalize(cleanTitle)
      val normAr = StrictTitleMatcher.normalize(arabicTitle)

      val cards = doc.select(".entry-box, article, div.widget-body a[href], a[href*='/series/']")
      for (el in cards) {
        val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
        val rawLink = anchor.attr("href").trim()
        if (rawLink.isBlank() || rawLink.startsWith("#") || rawLink.startsWith("javascript:")) continue
        val absUrl = resolveUrl(origin, rawLink)
        if (!seriesPathRegex.containsMatchIn(absUrl)) continue

        val rawTitle = el.selectFirst(".entry-title, h3, h2, .title")?.text()?.trim()
          .orEmpty()
          .ifBlank { anchor.attr("title").trim() }
          .ifBlank { anchor.text().trim() }
        if (rawTitle.isBlank()) continue

        val candNorm = StrictTitleMatcher.normalize(rawTitle)
        val isExactMatch = candNorm == normQuery ||
          (normEn.isNotBlank() && candNorm == normEn) ||
          (normAr.isNotBlank() && candNorm == normAr)
        if (!isExactMatch) continue

        val candYear = StrictTitleMatcher.extractYear(rawTitle)
          ?: StrictTitleMatcher.extractYear(el.text())
        if (qYear != null && candYear != null && abs(candYear - qYear) > 1) continue

        matchedSeriesUrl = absUrl
        matchedTitle = rawTitle
        matchedYear = candYear?.toString().orEmpty().ifBlank { meta.year }
        break
      }
      if (matchedSeriesUrl.isNotBlank()) break
    }

    if (matchedSeriesUrl.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.AKWAM, "", false, reason = "no_exact_match")
      return DirectEpisodePortalResult(StreamingPortal.AKWAM, null, "", false, "no_exact_match")
    }

    // Open the /series/<id>/<slug> page and look for the exact season & episode URL if listed
    var finalUrl = matchedSeriesUrl
    val seriesHtmlPair = fetchHtml(matchedSeriesUrl, referer = "$base/")
    if (seriesHtmlPair != null && seriesHtmlPair.first.isNotBlank()) {
      val (seriesHtml, seriesResolvedUrl) = seriesHtmlPair
      val seriesDoc = Jsoup.parse(seriesHtml, seriesResolvedUrl)
      val seriesOrigin = extractOrigin(seriesResolvedUrl, base)
      val epRegex = Regex("(?:الحلقة|الحلقه|episode|ep)\\s*0*$episode\\b", RegexOption.IGNORE_CASE)
      val sRegex = Regex("(?:الموسم|season)\\s*0*$season\\b", RegexOption.IGNORE_CASE)
      for (a in seriesDoc.select("a[href*='/episode/'], a[href*='/watch/']")) {
        val href = a.attr("href").trim()
        if (href.isBlank()) continue
        val text = "${a.text()} ${a.attr("title")}"
        val decodedHref = runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
        val combined = "$text $decodedHref"
        if (epRegex.containsMatchIn(combined) && (season <= 1 || sRegex.containsMatchIn(combined) || !Regex("(?:الموسم|season)\\s*\\d+", RegexOption.IGNORE_CASE).containsMatchIn(combined))) {
          finalUrl = resolveUrl(seriesOrigin, href)
          break
        }
      }
    }

    val item = SearchResultItem(
      id = "akwam_direct_${meta.tmdbId}_${season}_${episode}",
      title = matchedTitle.ifBlank { meta.exactTitle },
      url = finalUrl,
      portal = StreamingPortal.AKWAM,
      type = "مسلسل (Akwam)",
      year = matchedYear,
      quality = "1080p"
    )
    logDirectResult(meta.tmdbId, season, episode, StreamingPortal.AKWAM, finalUrl, true)
    return DirectEpisodePortalResult(StreamingPortal.AKWAM, item, finalUrl, true)
  }

  /**
   * Resolves a show ONCE on EgyBest by exact TMDB title + year (no spin-offs / fuzzy matches),
   * then picks the exact season/episode link if present on the show page or lookup results.
   */
  private suspend fun resolveEgyBestDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val cleanTitle = meta.exactTitle.trim()
    if (cleanTitle.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.EGYBEST, "", false, reason = "blank_title")
      return DirectEpisodePortalResult(StreamingPortal.EGYBEST, null, "", false, "blank_title")
    }
    val base = EgyBestClient.EGYBEST_BASE_URL.trimEnd('/')
    val encoded = runCatching { URLEncoder.encode(cleanTitle, "UTF-8") }.getOrElse { cleanTitle }
    val lookupUrl = "$base/?s=$encoded"
    val htmlPair = fetchHtml(lookupUrl, referer = "$base/")
    if (htmlPair == null || htmlPair.first.isBlank()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.EGYBEST, "", false, reason = "http_empty")
      return DirectEpisodePortalResult(StreamingPortal.EGYBEST, null, "", false, "http_empty")
    }

    val (html, resolvedPageUrl) = htmlPair
    val doc = Jsoup.parse(html, resolvedPageUrl)
    val normQuery = StrictTitleMatcher.normalize(cleanTitle)
    val qYear = meta.year.toIntOrNull()

    data class EgyCandidate(val url: String, val title: String, val year: String, val parsedS: Int?, val parsedE: Int?)
    val exactMatches = mutableListOf<EgyCandidate>()

    for (a in doc.select("a[href]")) {
      val absUrl = a.absUrl("href").trim().ifBlank { a.attr("href").trim() }
      if (!EgyBestClient.isRealTitleUrl(absUrl)) continue
      val decoded = runCatching { URLDecoder.decode(absUrl, "UTF-8") }.getOrDefault(absUrl)
      if (decoded.contains("فيلم-", ignoreCase = true)) continue

      val rawTitle = a.attr("title").trim()
        .ifBlank { a.selectFirst("h3, h2, .title")?.text()?.trim().orEmpty() }
        .ifBlank { a.text().trim() }
      if (rawTitle.isBlank()) continue

      val candNorm = StrictTitleMatcher.normalize(rawTitle)
      if (candNorm != normQuery) continue

      val candYear = StrictTitleMatcher.extractYear(rawTitle)
        ?: StrictTitleMatcher.extractYear(decoded)
      if (qYear != null && candYear != null && abs(candYear - qYear) > 1) continue

      val (pS, pE) = EgyBestClient.parseSeasonEpisodeFromUrl(absUrl)
      exactMatches.add(
        EgyCandidate(
          url = absUrl,
          title = rawTitle,
          year = candYear?.toString().orEmpty().ifBlank { meta.year },
          parsedS = pS,
          parsedE = pE
        )
      )
    }

    if (exactMatches.isEmpty()) {
      logDirectResult(meta.tmdbId, season, episode, StreamingPortal.EGYBEST, "", false, reason = "no_exact_match")
      return DirectEpisodePortalResult(StreamingPortal.EGYBEST, null, "", false, "no_exact_match")
    }

    // Prefer exact season+episode match, otherwise show page (pE == null)
    val directEpMatch = exactMatches.firstOrNull { (it.parsedS == null || it.parsedS == season) && it.parsedE == episode }
    val chosen = directEpMatch ?: exactMatches.firstOrNull { it.parsedE == null } ?: exactMatches.first()
    var finalUrl = chosen.url

    // If we landed on a show page (not the exact episode yet), inspect its episodes to pick exact S/E
    if (directEpMatch == null && chosen.parsedE == null) {
      val scraped = runCatching { EgyBestClient.scrapeTitlePage(chosen.url) }.getOrNull()
      val epMatch = scraped?.episodes?.firstOrNull {
        (it.seasonNumber == season || it.seasonNumber <= 0) && it.episodeNumber == episode && it.url.isNotBlank()
      }
      if (epMatch != null) {
        finalUrl = epMatch.url
      }
    }

    val item = SearchResultItem(
      id = "egy_direct_${meta.tmdbId}_${season}_${episode}",
      title = chosen.title.ifBlank { meta.exactTitle },
      url = finalUrl,
      portal = StreamingPortal.EGYBEST,
      type = "مسلسل (EgyBest)",
      year = chosen.year,
      quality = "1080p"
    )
    logDirectResult(meta.tmdbId, season, episode, StreamingPortal.EGYBEST, finalUrl, true)
    return DirectEpisodePortalResult(StreamingPortal.EGYBEST, item, finalUrl, true)
  }

  private fun fetchJson(url: String): JSONObject? {
    return try {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/json")
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) null else JSONObject(body)
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun fetchHtml(url: String, referer: String): Pair<String, String>? {
    return try {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", referer)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "ar,en-US;q=0.8,en;q=0.6")
        .build()
      httpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) null else body to resp.request.url.toString()
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun extractOrigin(url: String, fallback: String): String {
    return try {
      val uri = URI(url)
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$port"
      } else fallback
    } catch (_: Throwable) {
      fallback
    }
  }

  private fun resolveUrl(origin: String, raw: String): String {
    return when {
      raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
      raw.startsWith("//") -> "https:$raw"
      raw.startsWith("/") -> "${origin.trimEnd('/')}$raw"
      else -> "${origin.trimEnd('/')}/$raw"
    }
  }
}
