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
 * - Uses the SAME punctuation-free query + CloudWorker + direct fallback pipeline as general search.
 * - Does NOT reject multi-season series hits whose season year (e.g. 2025/2026) differs from premiere year.
 * - Akwam multi-season picker inspects ALL matching hits for the requested season (numeric + Arabic ordinal)
 *   and runs one targeted season fallback query if needed.
 * - Emits full diagnostic `[EPISODE_DIRECT]` logs with `via`, `http`, `raw`, `matched`, `rejected`, `sample`, `reason`.
 */
object DirectEpisodeResolver {

  private const val TMDB_API_KEY = "829a43a98259bc44cae297489c7e3bba"
  private const val TMDB_BASE_URL = "https://api.themoviedb.org/3"
  private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val ARABIC_SEASON_ORDINALS = mapOf(
    1 to "الاول",
    2 to "الثاني",
    3 to "الثالث",
    4 to "الرابع",
    5 to "الخامس",
    6 to "السادس",
    7 to "السابع",
    8 to "الثامن",
    9 to "التاسع",
    10 to "العاشر"
  )

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun sanitizeQuery(raw: String): String {
    return raw
      .replace(Regex("[:;,.!?'\"()\\[\\]{}\\-–_/\\\\|@#]+"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  /**
   * Part E.1–E.2: Picks the exact requested `(season, episode)` from a newest-first list.
   * Falls back to a series overview page of the requested season (never a wrong episode number!).
   */
  internal fun selectExactEpisodeMatch(
    matched: List<SearchResultItem>,
    season: Int,
    episode: Int
  ): SearchResultItem {
    val withParsed = matched.map { item ->
      val combined = "${item.title} ${item.url}"
      val s = ArabicOrdinalSeasonParser.parseSeasonNumber(item.title, item.url) ?: extractSeasonFromText(combined)
      val e = ArabicOrdinalSeasonParser.parseEpisodeNumber(item.title, item.url)
      Triple(item, s, e)
    }
    withParsed.firstOrNull { (_, s, e) -> (s == null || s == season) && e == episode }?.let { return it.first }
    withParsed.firstOrNull { (_, s, e) -> s == season && e == null }?.let { return it.first }
    withParsed.firstOrNull { (_, _, e) -> e == null }?.let { return it.first }
    return matched.first()
  }

  private fun extractSeasonFromText(text: String): Int? {
    val decoded = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
      .replace('-', ' ').replace('_', ' ')
    SearchAndSubtitlesService.parseArabicOrdinalSeason(decoded)?.let { return it }
    Regex("(?:الموسم|موسم|season)\\s*(\\d{1,2})", RegexOption.IGNORE_CASE)
      .find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    Regex("\\bs(\\d{1,2})(?:e\\d{1,3})?\\b", RegexOption.IGNORE_CASE)
      .find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    return null
  }

  private fun logDiag(
    portal: StreamingPortal,
    query: String,
    via: String,
    http: String,
    raw: Int,
    matched: Int,
    rejected: Int,
    sample: List<String>,
    reason: String,
    url: String = "",
    resolved: Boolean = matched > 0
  ) {
    val sampleStr = sample.take(3).joinToString(" | ") { it.replace('\'', ' ').take(90) }
    AppDiagnosticsLogger.log(
      "EPISODE_DIRECT",
      "[EPISODE_DIRECT] portal=${portal.id} query='$query' via=$via http=$http raw=$raw matched=$matched rejected=$rejected sample='$sampleStr' url=$url resolved=$resolved reason=$reason",
      isError = !resolved
    )
  }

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
        val resolvedYear = fetched.optString("first_air_date", "").take(4).ifBlank { cleanYear }
        return@withContext TmdbShowMeta(tmdbId = tmdbId, exactTitle = exactName, year = resolvedYear)
      }
      return@withContext TmdbShowMeta(tmdbId = tmdbId, exactTitle = cleanTitle, year = cleanYear)
    }

    if (cleanTitle.isBlank()) {
      return@withContext TmdbShowMeta(tmdbId = 0, exactTitle = "", year = cleanYear)
    }

    val encoded = runCatching { URLEncoder.encode(cleanTitle, "UTF-8") }.getOrElse { cleanTitle }
    val searchJson = fetchJson("$TMDB_BASE_URL/search/tv?api_key=$TMDB_API_KEY&language=en-US&query=$encoded")
    val results = searchJson?.optJSONArray("results")
    if (results != null && results.length() > 0) {
      val normQuery = StrictTitleMatcher.normalize(cleanTitle)
      var chosen: JSONObject? = null
      for (i in 0 until results.length()) {
        val obj = results.optJSONObject(i) ?: continue
        val name = obj.optString("name", "")
        val origName = obj.optString("original_name", "")
        if (StrictTitleMatcher.normalize(name) == normQuery || StrictTitleMatcher.normalize(origName) == normQuery) {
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
          StreamingPortal.TOP_CINEMA -> resolveTopCinemaDirect(meta, safeS, safeE)
          StreamingPortal.ARABSEED -> resolveArabSeedDirect(meta, safeS, safeE)
          StreamingPortal.EGYBEST -> resolveEgyBestDirect(meta, safeS, safeE)
          StreamingPortal.AKWAM -> resolveAkwamDirect(meta, safeS, safeE)
          else -> {
            logDiag(portal, meta.exactTitle, "none", "ok", 0, 0, 0, emptyList(), "unsupported_direct_portal", resolved = false)
            DirectEpisodePortalResult(portal, null, "", false, "unsupported_direct_portal")
          }
        }
        onPortalResolved(res)
      }
    }
    jobs.forEach { it.await() }
  }

  /**
   * Resolves a series/episode on TopCinema using CloudWorker first, then direct HTTP fallback.
   * Does NOT reject multi-season hits because season year differs from premiere year.
   */
  private suspend fun resolveTopCinemaDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val q = sanitizeQuery(meta.exactTitle)
    if (q.isBlank()) {
      logDiag(StreamingPortal.TOP_CINEMA, "", "none", "err", 0, 0, 0, emptyList(), "blank_title", resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, "blank_title")
    }
    val normQuery = StrictTitleMatcher.normalize(q)
    var via = "direct"
    var httpStatus = "ok"
    val rawCandidates = mutableListOf<SearchResultItem>()

    // 1. Try CloudWorker first (same working pipeline as general search)
    if (CloudScraperClient.isEnabled) {
      via = "cloudworker"
      val cloudHits = runCatching {
        CloudScraperClient.search(query = q, portals = listOf("topcinema"))?.get(StreamingPortal.TOP_CINEMA).orEmpty()
      }.getOrDefault(emptyList())
      rawCandidates.addAll(cloudHits)
    }

    // 2. Direct HTTP fallback if CloudWorker returned nothing
    if (rawCandidates.isEmpty()) {
      via = "direct"
      val baseHome = StreamingPortal.TOP_CINEMA.homeUrl
        .substringBefore("/home")
        .trimEnd('/')
        .ifBlank { "https://topcineema.co" }
      val encoded = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrElse { q }
      val htmlPair = fetchHtml("$baseHome/search/?query=$encoded&type=series", referer = "$baseHome/")
      if (htmlPair == null) {
        httpStatus = "http_error"
      } else if (htmlPair.first.isBlank()) {
        httpStatus = "parse_empty"
      } else {
        val doc = Jsoup.parse(htmlPair.first, htmlPair.second)
        val origin = extractOrigin(htmlPair.second, baseHome)
        for (el in doc.select("div.Small--Box, article, a.recent--block")) {
          val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
          val rawLink = anchor.attr("href").trim()
          if (rawLink.isBlank() || rawLink.startsWith("#") || rawLink.startsWith("javascript:")) continue
          val absUrl = resolveUrl(origin, rawLink)
          if (!StreamingPortal.isRealTitleUrl(absUrl, StreamingPortal.TOP_CINEMA)) continue
          val rawTitle = el.selectFirst(".title, h3, h2, .Box--Title")?.text()?.trim()
            .orEmpty()
            .ifBlank { anchor.attr("title").trim() }
            .ifBlank { anchor.text().trim() }
          if (rawTitle.isBlank()) continue
          rawCandidates.add(
            SearchResultItem(
              id = "tc_direct_${absUrl.hashCode()}",
              title = rawTitle,
              url = absUrl,
              portal = StreamingPortal.TOP_CINEMA,
              type = "مسلسل"
            )
          )
        }
      }
    }

    if (rawCandidates.isEmpty()) {
      val reason = if (httpStatus == "http_error") "http_error" else "parse_empty"
      logDiag(StreamingPortal.TOP_CINEMA, q, via, httpStatus, 0, 0, 0, emptyList(), reason, resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, reason)
    }

    val matched = rawCandidates.filter { cand ->
      StreamingPortal.isRealTitleUrl(cand.url, StreamingPortal.TOP_CINEMA) &&
        StrictTitleMatcher.match(query = q, candidateTitle = cand.title).accepted
    }
    val rejected = rawCandidates.size - matched.size
    val sample = rawCandidates.take(3).map { it.title }

    if (matched.isEmpty()) {
      logDiag(StreamingPortal.TOP_CINEMA, q, via, httpStatus, rawCandidates.size, 0, rejected, sample, "matcher_rejected", resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, "matcher_rejected")
    }

    // Bug 2: Strict (season, episode) matching — NEVER silently open S06E10 when S01E03 was asked for!
    val strictMatch = Bug407Helpers.resolveStrictEpisodeOrNull(
      portal = StreamingPortal.TOP_CINEMA,
      candidates = matched,
      targetSeason = season,
      targetEpisode = episode
    )
    if (strictMatch == null) {
      val foundSeasons = matched.mapNotNull { ArabicOrdinalSeasonParser.parseSeasonNumber(it.title, it.url) }.distinct().sorted()
      val reason = "wrong_season(found=${foundSeasons.joinToString(",")},want=$season)"
      logDiag(StreamingPortal.TOP_CINEMA, q, via, httpStatus, rawCandidates.size, matched.size, rejected, sample, reason, resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, null, "", false, reason)
    }
    AppDiagnosticsLogger.log(
      "EPISODE_PICK",
      "[EPISODE_PICK] portal=topcinema show='$q' s=$season e=$episode from=auto url=${strictMatch.url}"
    )
    logDiag(StreamingPortal.TOP_CINEMA, q, via, httpStatus, rawCandidates.size, matched.size, rejected, sample, "ok", url = strictMatch.url, resolved = true)
    return DirectEpisodePortalResult(StreamingPortal.TOP_CINEMA, strictMatch, strictMatch.url, true, "ok")
  }

  /**
   * Pure fixture-testable selector for ArabSeed REST search items:
   * - Filters strictly with `StrictTitleMatcher`
   * - Parses season & episode using `ArabicOrdinalSeasonParser`
   * - Returns `no_results`, `matcher_rejected`, `wrong_season(found=...,want=...)`, or `ok`
   */
  internal data class ArabSeedSelectionResult(
    val chosen: SearchResultItem? = null,
    val matchedCount: Int = 0,
    val rejectedCount: Int = 0,
    val reason: String = "no_results"
  )

  internal fun selectArabSeedSeasonFromRestItems(
    query: String,
    rawItems: List<SearchResultItem>,
    season: Int,
    episode: Int
  ): ArabSeedSelectionResult {
    if (rawItems.isEmpty()) {
      return ArabSeedSelectionResult(reason = "no_results")
    }
    val matched = rawItems.filter { cand ->
      StrictTitleMatcher.match(query = query, candidateTitle = cand.title).accepted
    }
    val rejected = rawItems.size - matched.size
    if (matched.isEmpty()) {
      return ArabSeedSelectionResult(matchedCount = 0, rejectedCount = rejected, reason = "matcher_rejected")
    }

    val parsed = matched.map { item ->
      val (s, e) = ArabSeedClient.parseSeasonAndEpisode(item.title, item.url)
      Triple(item, s, e)
    }

    val exactEp = parsed.firstOrNull { (_, s, e) -> s == season && e == episode }
    if (exactEp != null) {
      return ArabSeedSelectionResult(chosen = exactEp.first, matchedCount = matched.size, rejectedCount = rejected, reason = "ok")
    }
    val matchingSeason = parsed.firstOrNull { (_, s, _) -> s == season }
    if (matchingSeason != null) {
      return ArabSeedSelectionResult(chosen = matchingSeason.first, matchedCount = matched.size, rejectedCount = rejected, reason = "ok")
    }

    val foundSeasons = parsed.mapNotNull { it.second }.distinct().sorted()
    val foundLabel = foundSeasons.joinToString(",")
    return ArabSeedSelectionResult(
      chosen = null,
      matchedCount = matched.size,
      rejectedCount = rejected,
      reason = "wrong_season(found=$foundLabel,want=$season)"
    )
  }

  /**
   * Resolves a series/episode on ArabSeed using the existing WordPress REST search
   * (`ArabSeedClient.search`) and shared Arabic ordinal season parser.
   */
  private suspend fun resolveArabSeedDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val q = sanitizeQuery(meta.exactTitle)
    if (q.isBlank()) {
      logDiag(StreamingPortal.ARABSEED, "", "none", "err", 0, 0, 0, emptyList(), "no_results", resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.ARABSEED, null, "", false, "no_results")
    }

    val rawItems = runCatching { ArabSeedClient.search(q) }.getOrDefault(emptyList())
    val sample = rawItems.take(3).map { it.title }
    val sel = selectArabSeedSeasonFromRestItems(q, rawItems, season, episode)

    if (sel.chosen == null) {
      logDiag(
        portal = StreamingPortal.ARABSEED,
        query = q,
        via = "wp_rest",
        http = "ok",
        raw = rawItems.size,
        matched = sel.matchedCount,
        rejected = sel.rejectedCount,
        sample = sample,
        reason = sel.reason,
        resolved = false
      )
      return DirectEpisodePortalResult(StreamingPortal.ARABSEED, null, "", false, sel.reason)
    }

    // If the matched REST entry is already the exact episode, use it directly;
    // otherwise fetch that season's `.episodes__list` lazily once and pick the requested episode.
    val (chosenS, chosenE) = ArabSeedClient.parseSeasonAndEpisode(sel.chosen.title, sel.chosen.url)
    var finalItem = sel.chosen
    var finalUrl = sel.chosen.url
    if (!(chosenS == season && chosenE == episode)) {
      val seasonEpisodes = runCatching {
        ArabSeedClient.fetchEpisodesForSeason(sel.chosen.url, season)
      }.getOrDefault(emptyList())
      val exactEpItem = seasonEpisodes.firstOrNull { it.episodeNumber == episode && it.url.isNotBlank() }
      if (exactEpItem != null) {
        finalUrl = exactEpItem.url
        finalItem = sel.chosen.copy(
          id = "arabseed_direct_${meta.tmdbId}_${season}_${episode}",
          title = exactEpItem.title.ifBlank { sel.chosen.title },
          url = finalUrl
        )
      }
    }

    logDiag(
      portal = StreamingPortal.ARABSEED,
      query = q,
      via = "wp_rest",
      http = "ok",
      raw = rawItems.size,
      matched = sel.matchedCount,
      rejected = sel.rejectedCount,
      sample = sample,
      reason = "ok",
      url = finalUrl,
      resolved = true
    )
    return DirectEpisodePortalResult(StreamingPortal.ARABSEED, finalItem, finalUrl, true, "ok")
  }

  /**
   * Resolves a show on Akwam inspecting ALL matching `/series/<id>/...` hits to pick the exact
   * requested season (numeric or Arabic ordinal). If not found on base query, tries one targeted
   * season query (e.g., "<title> الموسم 5").
   */
  private suspend fun resolveAkwamDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val cleanTitle = sanitizeQuery(meta.exactTitle)
    if (cleanTitle.isBlank()) {
      logDiag(StreamingPortal.AKWAM, "", "none", "err", 0, 0, 0, emptyList(), "blank_title", resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.AKWAM, null, "", false, "blank_title")
    }

    val normEn = StrictTitleMatcher.normalize(cleanTitle)
    val base = StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM).trimEnd('/').ifBlank { "https://akwam.ss" }
    val seriesPathRegex = Regex("/series/\\d+/[^/?#]+", RegexOption.IGNORE_CASE)
    val ordinal = ARABIC_SEASON_ORDINALS[season]
    val queriesToTry = buildList {
      add(cleanTitle)
      add(if (ordinal != null) "$cleanTitle الموسم $ordinal" else "$cleanTitle الموسم $season")
      add("$cleanTitle Season $season")
    }

    val allMatched = mutableListOf<SearchResultItem>()
    val seenUrls = HashSet<String>()
    var totalRaw = 0
    var lastVia = "cloudworker"
    var lastHttp = "ok"
    var lastSample = emptyList<String>()

    for (q in queriesToTry) {
      val hits = mutableListOf<SearchResultItem>()
      if (CloudScraperClient.isEnabled) {
        lastVia = "cloudworker"
        hits.addAll(
          runCatching {
            CloudScraperClient.search(query = q, portals = listOf("akwam"))?.get(StreamingPortal.AKWAM).orEmpty()
          }.getOrDefault(emptyList())
        )
      }
      if (hits.isEmpty()) {
        lastVia = "direct"
        val encoded = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrElse { q }
        val htmlPair = fetchHtml("$base/search?q=$encoded", referer = "$base/")
        if (htmlPair == null) {
          lastHttp = "http_error"
        } else if (htmlPair.first.isNotBlank()) {
          val doc = Jsoup.parse(htmlPair.first, htmlPair.second)
          val origin = extractOrigin(htmlPair.second, base)
          for (el in doc.select(".entry-box, article, div.widget-body a[href], a[href*='/series/']")) {
            val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
            val absUrl = resolveUrl(origin, anchor.attr("href").trim())
            if (!seriesPathRegex.containsMatchIn(absUrl)) continue
            val rawTitle = el.selectFirst(".entry-title, h3, h2, .title")?.text()?.trim()
              .orEmpty()
              .ifBlank { anchor.attr("title").trim() }
              .ifBlank { anchor.text().trim() }
            if (rawTitle.isBlank()) continue
            hits.add(
              SearchResultItem(
                id = "akwam_direct_${absUrl.hashCode()}",
                title = rawTitle,
                url = absUrl,
                portal = StreamingPortal.AKWAM,
                type = "مسلسل (Akwam)"
              )
            )
          }
        }
      }

      if (hits.isNotEmpty()) {
        totalRaw += hits.size
        if (lastSample.isEmpty()) lastSample = hits.take(3).map { it.title }
        for (h in hits) {
          if (!seriesPathRegex.containsMatchIn(h.url)) continue
          if (StrictTitleMatcher.match(query = cleanTitle, candidateTitle = h.title).accepted.not()) continue
          if (seenUrls.add(h.url)) allMatched.add(h)
        }
      }

      // Stop as soon as we have an exact season match!
      val exactSeasonHit = allMatched.firstOrNull { extractSeasonFromText("${it.title} ${it.url}") == season }
      if (exactSeasonHit != null) {
        logDiag(StreamingPortal.AKWAM, q, lastVia, lastHttp, totalRaw, allMatched.size, (totalRaw - allMatched.size).coerceAtLeast(0), lastSample, "ok", url = exactSeasonHit.url, resolved = true)
        return DirectEpisodePortalResult(StreamingPortal.AKWAM, exactSeasonHit, exactSeasonHit.url, true, "ok")
      }
    }

    if (allMatched.isEmpty()) {
      val reason = if (totalRaw == 0) "parse_empty" else "matcher_rejected"
      logDiag(StreamingPortal.AKWAM, cleanTitle, lastVia, lastHttp, totalRaw, 0, totalRaw, lastSample, reason, resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.AKWAM, null, "", false, reason)
    }

    // Wrong season only: do NOT return a wrong season silently!
    val foundSeasons = allMatched.mapNotNull { extractSeasonFromText("${it.title} ${it.url}") }.distinct()
    logDiag(
      StreamingPortal.AKWAM,
      cleanTitle,
      lastVia,
      lastHttp,
      totalRaw,
      allMatched.size,
      (totalRaw - allMatched.size).coerceAtLeast(0),
      lastSample,
      "wrong_season(found=$foundSeasons,want=$season)",
      resolved = false
    )
    return DirectEpisodePortalResult(
      StreamingPortal.AKWAM,
      null,
      "",
      false,
      "الموسم أو الحلقة غير متوفرة على أكوام"
    )
  }

  /**
   * Resolves a series/episode on EgyBest using `a.postBlockCol` + single-token fallback (longest Latin token >= 4 first).
   * Always validates candidates against the FULL original title via `StrictTitleMatcher`.
   */
  private suspend fun resolveEgyBestDirect(
    meta: TmdbShowMeta,
    season: Int,
    episode: Int
  ): DirectEpisodePortalResult {
    val q = sanitizeQuery(meta.exactTitle)
    if (q.isBlank()) {
      logDiag(StreamingPortal.EGYBEST, "", "none", "err", 0, 0, 0, emptyList(), "blank_title", resolved = false)
      return DirectEpisodePortalResult(StreamingPortal.EGYBEST, null, "", false, "blank_title")
    }
    val base = EgyBestClient.EGYBEST_BASE_URL.trimEnd('/')
    val stopWords = setOf("the", "of", "in", "on", "at", "to", "and", "for", "a", "an")
    val fallbackTokens = q.split(" ")
      .map { it.trim() }
      .filter { it.length >= 4 && it.lowercase(Locale.US) !in stopWords && it.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' } }
      .distinctBy { it.lowercase(Locale.US) }
      .sortedByDescending { it.length }
      .take(3)

    val arabicTitle = if (meta.tmdbId > 0) {
      runCatching { TmdbCatalogClient.getArabicTitle(meta.tmdbId, "tv") }.getOrDefault("").trim()
    } else ""

    val attempts = buildList {
      add(q to "direct")
      for (tok in fallbackTokens) {
        if (!tok.equals(q, ignoreCase = true)) {
          add(tok to "direct(token=$tok)")
        }
      }
      if (arabicTitle.isNotBlank() && !arabicTitle.equals(q, ignoreCase = true)) {
        add(arabicTitle to "direct(ar_tmdb)")
      }
    }

    data class EgyCandidate(val url: String, val title: String, val parsedS: Int?, val parsedE: Int?)
    val blockedCategoryTitles = setOf("أحدث الحلقات", "احدث الحلقات", "أحدث الأفلام", "احدث الافلام")

    var totalRaw = 0
    var lastVia = "direct"
    var lastHttp = "ok"
    var lastSample = emptyList<String>()

    for ((attemptQuery, viaLabel) in attempts) {
      lastVia = viaLabel
      val encoded = runCatching { URLEncoder.encode(attemptQuery, "UTF-8") }.getOrElse { attemptQuery }
      val htmlPair = fetchHtml("$base/?s=$encoded", referer = "$base/")
      if (htmlPair == null) {
        lastHttp = "http_error"
        continue
      }
      lastHttp = "ok"
      if (htmlPair.first.isBlank()) continue

      val doc = Jsoup.parse(htmlPair.first, htmlPair.second)
      val rawList = mutableListOf<EgyCandidate>()
      for (a in doc.select("a.postBlockCol")) {
        val absUrl = a.absUrl("href").trim().ifBlank { a.attr("href").trim() }.substringBefore("#")
        val lower = absUrl.lowercase(Locale.US)
        if (lower.endsWith("/movies/") || lower.endsWith("/movies") || lower.endsWith("/series/") || lower.endsWith("/series")) continue
        if (!EgyBestClient.isRealTitleUrl(absUrl)) continue
        val decoded = runCatching { URLDecoder.decode(absUrl, "UTF-8") }.getOrDefault(absUrl)
        if (decoded.contains("فيلم-", ignoreCase = true)) continue
        val rawTitle = a.attr("title").trim().ifBlank { a.text().trim() }
        if (rawTitle.isBlank() || rawTitle in blockedCategoryTitles) continue
        val (pS, pE) = EgyBestClient.parseSeasonEpisodeFromUrl(absUrl)
        rawList.add(EgyCandidate(absUrl, rawTitle, pS, pE))
      }

      totalRaw += rawList.size
      if (rawList.isNotEmpty() && lastSample.isEmpty()) {
        lastSample = rawList.take(3).map { it.title }
      }
      // ALWAYS validate against the FULL original title q
      val matched = rawList.filter { StrictTitleMatcher.match(query = q, candidateTitle = it.title).accepted }
      if (matched.isNotEmpty()) {
        val rejected = rawList.size - matched.size
        val directEpMatch = matched.firstOrNull { (it.parsedS == null || it.parsedS == season) && it.parsedE == episode }
        val chosen = directEpMatch
          ?: matched.firstOrNull { it.parsedS == season && it.parsedE == null }
          ?: matched.firstOrNull { it.parsedE == null }
          ?: matched.first()

        var finalUrl = chosen.url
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
          year = meta.year,
          quality = "1080p"
        )
        logDiag(StreamingPortal.EGYBEST, q, viaLabel, lastHttp, rawList.size, matched.size, rejected, rawList.take(3).map { it.title }, "ok", url = finalUrl, resolved = true)
        return DirectEpisodePortalResult(StreamingPortal.EGYBEST, item, finalUrl, true, "ok")
      }
    }

    val reason = when {
      lastHttp == "http_error" && totalRaw == 0 -> "http_error"
      totalRaw == 0 -> "not_on_site"
      else -> "matcher_rejected"
    }
    logDiag(StreamingPortal.EGYBEST, q, lastVia, lastHttp, totalRaw, 0, totalRaw, lastSample, reason, resolved = false)
    return DirectEpisodePortalResult(StreamingPortal.EGYBEST, null, "", false, reason)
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
