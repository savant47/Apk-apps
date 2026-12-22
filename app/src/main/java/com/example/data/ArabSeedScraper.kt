package com.example.data

import com.example.model.ARABSEED_BASE_URL
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lightweight OkHttp + Jsoup WordPress/AJAX scraper for ArabSeed / MySeed (`arabseed` / «عرب سيد»).
 * Uses `https://myseed.sbs` (with automatic 301/302 redirect & `https://asd.pics` mirror fallback),
 * searches via `/find/?word=...`, and extracts series/episodes/servers cleanly without WebView.
 */
class ArabSeedScraper(
  private val baseClient: OkHttpClient,
  private val desktopUserAgent: String
) {

  private val arabSeedClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(8, TimeUnit.SECONDS)
      .writeTimeout(6, TimeUnit.SECONDS)
      .callTimeout(9, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private val mirrorOrigins = listOf(
    ARABSEED_BASE_URL,
    "https://asd.pics"
  )

  @Volatile
  private var liveRedirectOrigin: String = ""

  private fun effectiveOrigin(): String {
    val live = liveRedirectOrigin.trim().trimEnd('/')
    if (live.startsWith("http", ignoreCase = true) && !live.contains("asd.homes", ignoreCase = true)) {
      return live
    }
    val configured = StreamingPortal.effectiveBaseUrl(StreamingPortal.ARAB_SEED)
      .trimEnd('/')
    if (configured.startsWith("http", ignoreCase = true) && !configured.contains("asd.homes", ignoreCase = true)) {
      return configured
    }
    return ARABSEED_BASE_URL
  }

  private fun extractOrigin(url: String, fallback: String): String {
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

  private fun executeGet(url: String, referer: String = "${effectiveOrigin()}/"): Triple<Int, String, String> {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", desktopUserAgent)
      .header("Referer", referer)
      .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "ar,en;q=0.9")
      .build()
    arabSeedClient.newCall(req).execute().use { resp ->
      val finalUrl = resp.request.url.toString().ifBlank { url }
      val resolvedOrigin = extractOrigin(finalUrl, "")
      if (resolvedOrigin.startsWith("https://", ignoreCase = true) &&
        StreamingPortal.belongsToPortalDomain(resolvedOrigin, StreamingPortal.ARAB_SEED) &&
        !resolvedOrigin.contains("asd.homes", ignoreCase = true) &&
        resp.code in 200..299
      ) {
        if (liveRedirectOrigin != resolvedOrigin) {
          liveRedirectOrigin = resolvedOrigin
          AppDiagnosticsLogger.log("ArabSeed", "[ARABSEED_DOMAIN] resolved=$resolvedOrigin")
        }
      }
      return Triple(resp.code, resp.body?.string().orEmpty(), finalUrl)
    }
  }

  private fun candidateOrigins(): List<String> {
    val out = LinkedHashSet<String>()
    out.add(effectiveOrigin())
    for (m in mirrorOrigins) out.add(m.trimEnd('/'))
    return out.toList()
  }

  private fun normalizeDigitSpacingVariants(query: String): List<String> {
    val clean = query.replace(Regex("\\s+"), " ").trim()
    if (clean.isBlank()) return emptyList()
    val variants = LinkedHashSet<String>()
    variants.add(clean)
    val spaced = clean
      .replace(Regex("([0-9])([A-Za-z\\u0621-\\u064A])"), "$1 $2")
      .replace(Regex("([A-Za-z\\u0621-\\u064A])([0-9])"), "$1 $2")
      .replace(Regex("\\s+"), " ")
      .trim()
    if (spaced.isNotBlank()) variants.add(spaced)
    val compact = clean.replace(Regex("([0-9])\\s+([A-Za-z])"), "$1$2")
    if (compact.isNotBlank()) variants.add(compact)
    return variants.toList()
  }

  fun searchPageOne(
    query: String,
    mediaType: String? = null
  ): List<SearchResultItem> {
    val cleanQuery = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(query)
      .ifBlank { query }
      .trim()
    if (cleanQuery.isBlank()) return emptyList()

    val normalizedType = mediaType?.trim()?.lowercase(Locale.US)
    val typeParam = when (normalizedType) {
      "movie" -> "&type=movies"
      "tv", "series" -> "&type=series"
      else -> ""
    }

    val queryVariants = normalizeDigitSpacingVariants(cleanQuery)
    val results = mutableListOf<SearchResultItem>()
    val seenUrls = HashSet<String>()

    outer@ for (qVariant in queryVariants) {
      val encoded = try {
        URLEncoder.encode(qVariant, "UTF-8")
      } catch (_: Exception) {
        qVariant.replace(" ", "+")
      }
      for (origin in candidateOrigins()) {
        val searchUrls = buildList {
          add("$origin/find/?word=$encoded$typeParam")
          if (typeParam.isNotBlank()) {
            add("$origin/find/?word=$encoded")
          }
          add("$origin/?s=$encoded")
        }
        var gotValid200Response = false
        for (searchUrl in searchUrls) {
          try {
            val (code, html, finalUrl) = executeGet(searchUrl, "$origin/")
            if (PayloadGuard.isErrorOrBlockedHtmlPage(code, html)) {
              AppDiagnosticsLogger.log(
                "ArabSeed",
                "[ARABSEED_SEARCH] url=$searchUrl http=$code results=0 top='blocked'",
                isError = true
              )
              continue
            }
            gotValid200Response = true
            val liveOrigin = extractOrigin(finalUrl, origin)
            val doc = Jsoup.parse(html, finalUrl)
            val parsed = parseSearchDoc(doc, liveOrigin, seenUrls)
            AppDiagnosticsLogger.log(
              "ArabSeed",
              "[ARABSEED_SEARCH] url=$finalUrl http=$code results=${parsed.size} top='${parsed.firstOrNull()?.title ?: "none"}'"
            )
            if (parsed.isNotEmpty()) {
              results.addAll(parsed)
              break@outer
            }
          } catch (e: Throwable) {
            AppDiagnosticsLogger.log("ArabSeed", "Search error on $searchUrl: ${e.message}", isError = true)
          }
        }
        if (gotValid200Response) {
          // Live origin worked (200 OK) for this query variant; no need to hammer mirror origins for same variant
          break
        }
      }
    }

    val filtered = when (normalizedType) {
      "movie" -> {
        val movies = results.filter { !it.type.contains("مسلسل") }
        movies.ifEmpty { results }
      }
      "tv", "series" -> {
        val series = results.filter { it.type.contains("مسلسل") }
        series.ifEmpty { results }
      }
      else -> results
    }

    return filtered
  }

  private fun parseSearchDoc(
    doc: Document,
    liveOrigin: String,
    seenUrls: MutableSet<String>
  ): List<SearchResultItem> {
    val items = mutableListOf<SearchResultItem>()
    val cardElements = doc.select(
      "ul.blocks__ul > li, div.item__contents, div.MovieBlock, ul.Blocks-UL > li, div.BlockItem, div.Slide--Box, div.Small--Box, article.post"
    ).ifEmpty {
      doc.select("section.blocks__section a.movie__block, main a[href], .series__list a[href]")
    }

    for (el in cardElements) {
      if (items.size >= 24) break
      val anchor = if (el.tagName().equals("a", ignoreCase = true)) {
        el
      } else {
        el.selectFirst("a.movie__block[href], a[href]") ?: continue
      }
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue

      val absUrl = resolveRelativeUrl(liveOrigin, rawHref)
      val lowerUrl = absUrl.lowercase(Locale.US)
      if (lowerUrl.contains("/category/") ||
        lowerUrl.contains("/tag/") ||
        lowerUrl.contains("/genre/") ||
        lowerUrl.contains("/actor/") ||
        lowerUrl.contains("/director/") ||
        lowerUrl.contains("/page/") ||
        lowerUrl.contains("/find/") ||
        lowerUrl.contains("?s=") ||
        lowerUrl.contains("/wp-login") ||
        lowerUrl.contains("/account")
      ) {
        continue
      }

      val title = cleanText(
        el.selectFirst(".post__info h3, h4, h3, h2, .Title, .title, .BlockTitle")?.text()
          ?.takeIf { it.isNotBlank() }
          ?: anchor.attr("title").takeIf { it.isNotBlank() }
          ?: el.selectFirst("img")?.attr("alt").orEmpty()
      )
      if (title.length < 2) continue

      val canon = absUrl.trimEnd('/').lowercase(Locale.US)
      if (!seenUrls.add(canon)) continue

      val img = el.selectFirst("img")
      val rawPoster = img?.attr("data-src")?.ifBlank { null }
        ?: img?.attr("data-image")?.ifBlank { null }
        ?: img?.attr("data-lazy-src")?.ifBlank { null }
        ?: img?.attr("src").orEmpty()
      val posterUrl = if (rawPoster.isNotBlank()) resolveRelativeUrl(liveOrigin, rawPoster) else ""

      val decodedUrl = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
      val catText = cleanText(el.selectFirst(".post__category")?.text().orEmpty())
      val isEpisodeCard = el.hasClass("is__episode") ||
        anchor.hasClass("is__episode") ||
        el.selectFirst(".item__contents.is__episode, .__number") != null
      val isSeries = isEpisodeCard ||
        catText.contains("مسلسل") ||
        catText.contains("انمي") ||
        catText.contains("أنمي") ||
        title.contains("مسلسل") ||
        title.contains("حلقة") ||
        title.contains("الموسم") ||
        decodedUrl.contains("/selary/", ignoreCase = true) ||
        decodedUrl.contains("/series/", ignoreCase = true) ||
        decodedUrl.contains("مسلسل")

      val quality = cleanText(
        el.selectFirst(".__quality, .Quality, .quality, .ribbon, .badge")?.text().orEmpty()
      ).ifBlank { "WEB-DL" }
      val rating = cleanText(el.selectFirst(".post__ratings")?.text().orEmpty())
      val year = Regex("\\b(19\\d{2}|20\\d{2})\\b").find("$title ${el.text()}")?.value ?: "2025"

      items.add(
        SearchResultItem(
          id = "asd_${items.size}_${canon.hashCode()}",
          title = title,
          url = absUrl,
          portal = StreamingPortal.ARAB_SEED,
          posterUrl = posterUrl,
          type = if (isSeries) "مسلسل (عرب سيد)" else "فيلم (عرب سيد)",
          quality = quality,
          year = year,
          rating = rating
        )
      )
    }
    return items
  }

  fun scrapeSeriesAndWatch(
    pageUrl: String,
    titleHint: String = "",
    selectedSeasonNumber: Int = 1,
    selectedEpisodeNumber: Int = 0,
    preferredServerName: String = "",
    preferredServerEmbedUrl: String = ""
  ): ScrapedSeriesStructure {
    val startMs = System.currentTimeMillis()
    var activeUrl = pageUrl.trim()
    if (activeUrl.contains("asd.homes", ignoreCase = true)) {
      activeUrl = activeUrl.replace(Regex("https?://[^/]+"), effectiveOrigin())
    }
    val cleanTitleHint = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(titleHint).ifBlank { titleHint.trim() }
    val origin = extractOrigin(activeUrl, effectiveOrigin())

    var docTitle = ""
    val seasons = mutableListOf<ScrapedSeasonItem>()
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val servers = mutableListOf<ScrapedWatchServer>()
    val seenServerUrls = HashSet<String>()

    var effectiveSeason = selectedSeasonNumber.coerceAtLeast(1)

    try {
      val (code, html, finalUrl) = executeGet(activeUrl, "$origin/")
      if (PayloadGuard.isErrorOrBlockedHtmlPage(code, html)) {
        AppDiagnosticsLogger.log("ArabSeed", "Blocked/empty page HTTP $code for $activeUrl", isError = true)
        return ScrapedSeriesStructure(
          isSeries = selectedEpisodeNumber > 0,
          seriesTitle = cleanTitleHint,
          currentSeason = effectiveSeason,
          selectedSeasonNumber = effectiveSeason,
          currentEpisodeNumber = selectedEpisodeNumber
        )
      }

      activeUrl = finalUrl
      val liveOrigin = extractOrigin(finalUrl, origin)
      var doc = Jsoup.parse(html, finalUrl)
      docTitle = doc.title()

      // If landed on search URL, jump to first matching card
      if (activeUrl.contains("/find/", ignoreCase = true) || activeUrl.contains("?s=", ignoreCase = true)) {
        val searchHits = parseSearchDoc(doc, liveOrigin, HashSet())
        val firstHit = searchHits.firstOrNull()
        if (firstHit != null) {
          activeUrl = firstHit.url
          val (c2, h2, f2) = executeGet(activeUrl, finalUrl)
          if (!PayloadGuard.isErrorOrBlockedHtmlPage(c2, h2)) {
            activeUrl = f2
            doc = Jsoup.parse(h2, f2)
            docTitle = doc.title()
          }
        }
      }

      // Parse seasons & episodes (scoped strictly so related-episodes grids don't pollute!)
      collectSeasons(doc, liveOrigin, seasons)
      collectEpisodes(doc, liveOrigin, effectiveSeason, episodes)

      // Switch season if requested season differs from current page
      val requestedSeasonItem = if (selectedSeasonNumber > 1) {
        seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }
      } else null
      if (requestedSeasonItem != null &&
        requestedSeasonItem.url.trimEnd('/') != activeUrl.trimEnd('/')
      ) {
        val (sCode, sHtml, sFinal) = executeGet(requestedSeasonItem.url, activeUrl)
        if (!PayloadGuard.isErrorOrBlockedHtmlPage(sCode, sHtml)) {
          activeUrl = sFinal
          effectiveSeason = selectedSeasonNumber
          doc = Jsoup.parse(sHtml, sFinal)
          docTitle = doc.title()
          val refreshedEps = mutableListOf<ScrapedEpisodeItem>()
          collectEpisodes(doc, liveOrigin, effectiveSeason, refreshedEps)
          if (refreshedEps.isNotEmpty()) {
            episodes.clear()
            episodes.addAll(refreshedEps)
          }
        }
      }

      // If on overview or another episode and target episode differs, jump to target episode
      if (episodes.isNotEmpty()) {
        val decodedCurr = try { java.net.URLDecoder.decode(activeUrl, "UTF-8") } catch (_: Exception) { activeUrl }
        val currentEpInUrl = extractEpNum(decodedCurr)
        val targetEp = if (selectedEpisodeNumber > 0) {
          episodes.firstOrNull { it.episodeNumber == selectedEpisodeNumber }
        } else {
          episodes.minByOrNull { it.episodeNumber }
        }
        val hasServersOnCurr = hasWatchServerMarkers(doc)
        if (targetEp != null &&
          (!hasServersOnCurr || (selectedEpisodeNumber > 0 && currentEpInUrl != selectedEpisodeNumber)) &&
          targetEp.url.trimEnd('/') != activeUrl.trimEnd('/')
        ) {
          val (epCode, epHtml, epFinal) = executeGet(targetEp.url, activeUrl)
          if (!PayloadGuard.isErrorOrBlockedHtmlPage(epCode, epHtml)) {
            activeUrl = epFinal
            doc = Jsoup.parse(epHtml, epFinal)
            docTitle = doc.title()
          }
        }
      }

      // Follow MySeed / ArabSeed "Watch" page link (`a.watch__btn`, `a.watchBTn`, `/watch/`)
      var watchPageUrl = activeUrl
      if (!hasWatchServerMarkers(doc)) {
        val watchBtnHref = findWatchButtonUrl(doc, liveOrigin)
        if (!watchBtnHref.isNullOrBlank() && watchBtnHref.trimEnd('/') != activeUrl.trimEnd('/')) {
          val (wCode, wHtml, wFinal) = executeGet(watchBtnHref, activeUrl)
          if (!PayloadGuard.isErrorOrBlockedHtmlPage(wCode, wHtml)) {
            watchPageUrl = wFinal
            doc = Jsoup.parse(wHtml, wFinal)
          }
        }
      }

      collectWatchServers(doc, liveOrigin, watchPageUrl, servers, seenServerUrls)
    } catch (e: Throwable) {
      AppDiagnosticsLogger.log("ArabSeed", "Scrape failed on $activeUrl: ${e.message}", isError = true)
    }

    val orderedServers = orderServersPreferNative(servers)

    var directUrl = ""
    var directReferer = activeUrl
    var directOrigin = ""
    var detectedQualities = emptyList<VideoQualityOption>()
    var extractedSubtitles = emptyList<ExtractedSubtitleTrack>()
    var chosenServer = orderedServers.firstOrNull()

    val preferredSrv = if (preferredServerEmbedUrl.isNotBlank() || preferredServerName.isNotBlank()) {
      orderedServers.firstOrNull { srv ->
        (preferredServerEmbedUrl.isNotBlank() && srv.embedUrl.equals(preferredServerEmbedUrl, ignoreCase = true)) ||
          (preferredServerName.isNotBlank() && srv.name.equals(preferredServerName, ignoreCase = true))
      }
    } else null

    val candidates = buildList {
      if (preferredSrv != null) add(preferredSrv)
      orderedServers.filter { it.id != preferredSrv?.id }.take(4).forEach { add(it) }
    }

    var attempts = 0
    for (srv in candidates) {
      if (attempts >= 3) break
      if (System.currentTimeMillis() - startMs > 14_000L && attempts >= 1) break

      var embedUrl = srv.embedUrl
      if (embedUrl.startsWith("arabseed-ajax://")) {
        val resolved = resolveArabSeedAjaxEmbed(embedUrl, activeUrl)
        if (resolved.isBlank()) continue
        embedUrl = resolved
        val idx = orderedServers.indexOfFirst { it.id == srv.id }
        if (idx >= 0) {
          (orderedServers as? MutableList)?.set(idx, srv.copy(embedUrl = resolved))
        }
      }
      if (!embedUrl.startsWith("http", ignoreCase = true)) continue

      attempts++
      val extracted = NativeEmbedExtractor.extract(
        embedUrl = embedUrl,
        refererUrl = activeUrl,
        baseClient = arabSeedClient,
        userAgent = desktopUserAgent
      )
      if (extracted != null && extracted.url.isNotBlank()) {
        chosenServer = srv.copy(embedUrl = embedUrl)
        directUrl = extracted.url
        directReferer = extracted.referer
        directOrigin = extracted.origin
        detectedQualities = extracted.qualities
        extractedSubtitles = extracted.subtitles
        break
      } else if (chosenServer == null) {
        chosenServer = srv.copy(embedUrl = embedUrl)
      }
    }

    val sortedEpisodes = episodes
      .distinctBy { it.episodeNumber }
      .sortedBy { it.episodeNumber }
    val decodedActive = try { java.net.URLDecoder.decode(activeUrl, "UTF-8") } catch (_: Exception) { activeUrl }
    val epFromUrl = extractEpNum(decodedActive)
    val isMovie = decodedActive.contains("/movie/", ignoreCase = true) ||
      decodedActive.contains("فيلم") ||
      (sortedEpisodes.isEmpty() && seasons.isEmpty() && selectedEpisodeNumber <= 0 && epFromUrl == null)
    val isSeries = !isMovie && (sortedEpisodes.isNotEmpty() || seasons.isNotEmpty() || selectedEpisodeNumber > 0 || epFromUrl != null)
    val finalEp = if (isSeries) {
      when {
        selectedEpisodeNumber > 0 -> selectedEpisodeNumber
        epFromUrl != null && epFromUrl > 0 -> epFromUrl
        else -> sortedEpisodes.firstOrNull()?.episodeNumber ?: 1
      }
    } else 0
    val finalSeason = if (isSeries) effectiveSeason.coerceAtLeast(1) else 0
    val nextEp = if (isSeries) sortedEpisodes.firstOrNull { it.episodeNumber > finalEp } else null

    AppDiagnosticsLogger.log(
      "ArabSeed",
      "[ARABSEED_SCRAPE] seasons=${seasons.size} eps=${sortedEpisodes.size} servers=${orderedServers.size} direct=${directUrl.isNotBlank()} timeMs=${System.currentTimeMillis() - startMs}"
    )

    return ScrapedSeriesStructure(
      isSeries = isSeries,
      seriesTitle = cleanTitleHint.ifBlank { SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(docTitle) },
      currentSeason = finalSeason,
      selectedSeasonNumber = finalSeason,
      currentEpisodeNumber = finalEp,
      seasons = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber },
      episodes = sortedEpisodes,
      nextEpisode = nextEp,
      watchServers = orderedServers,
      bestCleanPlayerUrl = chosenServer?.embedUrl.orEmpty().ifBlank { activeUrl },
      directStreamUrl = directUrl,
      directStreamReferer = directReferer,
      directStreamOrigin = directOrigin,
      detectedQualities = detectedQualities,
      extractedSubtitles = extractedSubtitles
    )
  }

  fun resolveArabSeedAjaxEmbed(lazyUri: String, refererPage: String): String {
    if (!lazyUri.startsWith("arabseed-ajax://")) return ""
    val parts = lazyUri.removePrefix("arabseed-ajax://").split("|")
    if (parts.size < 3) return ""
    val origin = parts[0].trimEnd('/')
    val postId = parts[1]
    val serverNum = parts[2]
    val quality = parts.getOrNull(3).orEmpty()
    val action = parts.getOrNull(4).orEmpty().ifBlank { "get__watch__server" }
    val csrf = parts.getOrNull(5).orEmpty()

    val ajaxEndpoints = listOf(
      "$origin/wp-admin/admin-ajax.php",
      "$origin/get__watch__server/"
    )
    val actionsToTry = listOf(action, "get__watch__server", "get_post_server").distinct()

    for (endpoint in ajaxEndpoints) {
      for (act in actionsToTry) {
        try {
          val form = FormBody.Builder()
            .add("post_id", postId)
            .add("id", postId)
            .add("server", serverNum)
            .add("i", serverNum)
            .add("action", act)
          if (quality.isNotBlank()) form.add("qu", quality)
          if (csrf.isNotBlank()) {
            form.add("csrf_token", csrf)
            form.add("csrf__token", csrf)
          }

          val req = Request.Builder()
            .url(endpoint)
            .post(form.build())
            .header("User-Agent", desktopUserAgent)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", origin)
            .header("Referer", refererPage.ifBlank { "$origin/" })
            .build()

          arabSeedClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use
            val body = resp.body?.string().orEmpty().trim()
            if (body.isBlank()) return@use
            val unescaped = JsUnpacker.unescapeJsUrls(body)
            if (PayloadGuard.isValidJsonPayload(unescaped)) {
              try {
                val j = JSONObject(unescaped)
                val direct = listOf("server", "url", "embed", "link", "src")
                  .firstNotNullOfOrNull { k -> j.optString(k, "").trim().takeIf { it.startsWith("http") || it.startsWith("/") } }
                if (!direct.isNullOrBlank()) {
                  return unwrapMySeedWrapperIfNeeded(resolveRelativeUrl(origin, direct))
                }
              } catch (_: Throwable) {}
            }
            val iframeMatch = Regex(
              """<iframe[^>]+(?:src|data-src)\s*=\s*["']((?:https?:)?//[^"']+|/[^"']+)["']""",
              RegexOption.IGNORE_CASE
            ).find(unescaped)?.groupValues?.get(1)?.trim()
            if (!iframeMatch.isNullOrBlank()) {
              return unwrapMySeedWrapperIfNeeded(resolveRelativeUrl(origin, iframeMatch))
            }
            val rawUrl = Regex("""https?://[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
              .findAll(unescaped)
              .map { it.value }
              .firstOrNull { u ->
                val l = u.lowercase(Locale.US)
                !l.contains("/wp-content/") && !l.endsWith(".js") && !l.endsWith(".css")
              }
            if (!rawUrl.isNullOrBlank()) return unwrapMySeedWrapperIfNeeded(rawUrl)
          }
        } catch (_: Throwable) {}
      }
    }
    return ""
  }

  private fun unwrapMySeedWrapperIfNeeded(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.contains("/vid/?id=", ignoreCase = true) || trimmed.contains("/vid.php?url=", ignoreCase = true)) {
      val b64 = trimmed.substringAfter("id=", "").substringAfter("url=", "").substringBefore('&')
      if (b64.isNotBlank()) {
        val decoded = JsUnpacker.decodeBase64Safely(b64).trim()
        if (decoded.startsWith("http://", ignoreCase = true) || decoded.startsWith("https://", ignoreCase = true)) {
          return decoded
        }
      }
    }
    return trimmed
  }

  private fun hasWatchServerMarkers(doc: Document): Boolean {
    return doc.select(
      "div.servers__list li[data-link], div.WatchServers li, ul.WatchServersList li, .servers__list li, .servers-list li, li[data-post][data-server], li[data-id][data-server], iframe#video_frame[src], iframe[src*='embed'], iframe[data-src*='embed']"
    ).isNotEmpty()
  }

  private fun findWatchButtonUrl(doc: Document, liveOrigin: String): String? {
    val el = doc.selectFirst(
      "a.watch__btn[href], a.watchBTn[href], a.Watch--Btn[href], div.Watch--Btn a[href], a[href*='/watch/'], a[href*='?view=1']"
    ) ?: return null
    val href = el.attr("href").trim()
    if (href.isBlank() || href.startsWith("#")) return null
    return resolveRelativeUrl(liveOrigin, href)
  }

  private fun collectSeasons(doc: Document, liveOrigin: String, out: MutableList<ScrapedSeasonItem>) {
    val seen = HashSet<Int>()
    val anchors = doc.select(
      "div#seasons__list a[href], div.SeasonsList a[href], .Seasons--List a[href], ul.seasons-list a[href], div.ListSeasons a[href]"
    )
    for (a in anchors) {
      val href = a.attr("href").trim()
      if (href.isBlank() || href.startsWith("#")) continue
      val abs = resolveRelativeUrl(liveOrigin, href)
      val text = cleanText("${a.attr("title")} ${a.text()} $abs")
      val sNum = extractSeasonNum(text) ?: continue
      if (sNum in 1..40 && seen.add(sNum)) {
        out.add(ScrapedSeasonItem(seasonNumber = sNum, title = "الموسم $sNum", url = abs))
      }
    }
  }

  private fun collectEpisodes(
    doc: Document,
    liveOrigin: String,
    seasonNum: Int,
    out: MutableList<ScrapedEpisodeItem>
  ) {
    val seen = HashSet<Int>()
    // Strictly scope to actual series episode lists; NEVER scrape `ul.episodes__blocks__holder` (unrelated recent episodes)
    val anchors = doc.select(
      "ul.episodes__list > li > a[href], ul.EpisodesList a[href], div.Episodes--List a[href], div.ContainerEpisodesList a[href], ul.episodes-list a[href], .ep-list a[href]"
    )
    for (a in anchors) {
      val href = a.attr("href").trim()
      if (href.isBlank() || href.startsWith("#") || href.startsWith("javascript:")) continue
      val abs = resolveRelativeUrl(liveOrigin, href)
      val lower = abs.lowercase(Locale.US)
      if (lower.contains("/category/") || lower.contains("/tag/") || lower.contains("/find/")) continue
      val decoded = try { java.net.URLDecoder.decode(abs, "UTF-8") } catch (_: Exception) { abs }
      val badgeNum = a.selectFirst(".epi__num b")?.text()?.trim()?.toIntOrNull()
      val combined = cleanText("${a.attr("title")} ${a.text()} $decoded")
      val epNum = badgeNum
        ?: extractEpNum(combined)
        ?: Regex("-eps0*([0-9]{1,4})", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("\\b([0-9]{1,3})\\b").find(cleanText(a.text()))?.groupValues?.get(1)?.toIntOrNull()
      if (epNum != null && epNum in 1..2000 && seen.add(epNum)) {
        out.add(
          ScrapedEpisodeItem(
            episodeNumber = epNum,
            title = "الحلقة $epNum",
            url = abs,
            seasonNumber = seasonNum
          )
        )
      }
    }
  }

  private fun collectWatchServers(
    doc: Document,
    liveOrigin: String,
    watchPageUrl: String,
    out: MutableList<ScrapedWatchServer>,
    seenUrls: MutableSet<String>
  ) {
    fun addSrv(name: String, url: String, quality: String = "HD", isDirect: Boolean = true) {
      val norm = when {
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> resolveRelativeUrl(liveOrigin, url)
        else -> url.trim()
      }
      if (!norm.startsWith("http") && !norm.startsWith("arabseed-ajax://")) return
      if (seenUrls.add(norm)) {
        out.add(
          ScrapedWatchServer(
            id = "asd_srv_${out.size + 1}",
            name = name,
            embedUrl = norm,
            qualityLabel = quality,
            isDirectEmbed = isDirect
          )
        )
      }
    }

    val htmlStr = doc.outerHtml()
    val csrfToken = Regex("""(?:csrf__token|csrf_token)['"\s:=]+['"]([a-zA-Z0-9_-]{8,})['"]""")
      .find(htmlStr)?.groupValues?.get(1)
      ?: doc.selectFirst("input[name=csrf__token], input[name=csrf_token]")?.attr("value").orEmpty()
    val pagePostId = Regex("""(?:post_id|postId)\s*[:=]\s*['"]?(\d+)['"]?""")
      .find(htmlStr)?.groupValues?.get(1)
      ?: doc.selectFirst("[data-post], [data-id]")?.let {
        it.attr("data-post").ifBlank { it.attr("data-id") }
      }.orEmpty()

    // 1. MySeed / ArabSeed server list tabs (`div.servers__list li[data-link]` / `li[data-server]`)
    val serverEls = doc.select(
      "div.servers__list li, div.WatchServers li, ul.WatchServersList li, .servers-list li, ul.servers li, li[data-server]"
    )
    var resolvedUpfront = 0
    for (li in serverEls.take(12)) {
      val rawDataLink = li.attr("data-link").ifBlank { li.attr("data-url") }.ifBlank { li.attr("data-embed") }.trim()
      val srvNameAttr = cleanText(li.attr("data-server-name"))
      val label = srvNameAttr.ifBlank { cleanText(li.text()) }.ifBlank { "سيرفر ${out.size + 1}" }
      val qu = li.attr("data-qu").ifBlank { li.attr("data-quality") }.trim()

      if (rawDataLink.isNotBlank()) {
        val absLink = resolveRelativeUrl(liveOrigin, rawDataLink)
        val unwrapped = unwrapMySeedWrapperIfNeeded(absLink)
        val friendly = if (unwrapped != absLink) "$label (${hostLabel(unwrapped)})" else label
        addSrv("عرب سيد • $friendly", unwrapped, qu.ifBlank { "HD" }, true)
        continue
      }

      val postId = li.attr("data-post").ifBlank { li.attr("data-id") }.ifBlank { pagePostId }.trim()
      val srvNum = li.attr("data-server").ifBlank { li.attr("data-i") }.ifBlank { li.attr("data-index") }.trim()
      if (postId.isBlank() || srvNum.isBlank()) continue

      val lazyUri = "arabseed-ajax://$liveOrigin|$postId|$srvNum|$qu|get__watch__server|$csrfToken"
      if (resolvedUpfront < 2) {
        val resolved = resolveArabSeedAjaxEmbed(lazyUri, watchPageUrl)
        if (resolved.isNotBlank()) {
          resolvedUpfront++
          addSrv("عرب سيد • $label", resolved, qu.ifBlank { "HD" }, true)
          continue
        }
      }
      addSrv("عرب سيد • $label", lazyUri, qu.ifBlank { "HD" }, true)
    }

    // 2. Direct iframes and data-* attributes
    for (el in doc.select("[data-embed], [data-link], [data-url], [data-src], iframe[src], iframe[data-src]")) {
      if (el.tagName().equals("img", ignoreCase = true) || el.tagName().equals("li", ignoreCase = true)) continue
      val candidate = listOf("data-embed", "data-link", "data-url", "src", "data-src")
        .firstNotNullOfOrNull { attr ->
          el.attr(attr).trim().takeIf { it.startsWith("http") || it.startsWith("//") || it.startsWith("/vids.php") }
        } ?: continue
      val lower = candidate.lowercase(Locale.US)
      if (lower.contains("google.com/recaptcha") || lower.contains("facebook") || lower.endsWith(".jpg") || lower.endsWith(".png")) {
        continue
      }
      val resolved = unwrapMySeedWrapperIfNeeded(resolveRelativeUrl(liveOrigin, candidate))
      addSrv("عرب سيد • ${hostLabel(resolved)}", resolved)
    }
  }

  private fun orderServersPreferNative(servers: List<ScrapedWatchServer>): List<ScrapedWatchServer> {
    if (servers.size <= 1) return servers
    return servers.sortedWith(compareByDescending<ScrapedWatchServer> { srv ->
      val u = srv.embedUrl.lowercase(Locale.US)
      val pathOnly = u.substringBefore('?').substringBefore('#')
      when {
        pathOnly.endsWith(".mp4") || pathOnly.endsWith(".m3u8") -> 300
        NativeEmbedExtractor.isLikelyNativeExtractableHost(u) -> 200
        u.startsWith("arabseed-ajax://") -> 150
        srv.isDirectEmbed && !NativeEmbedExtractor.isDynamicSpaEmbedUrl(u) -> 100
        else -> 0
      }
    })
  }

  private fun extractSeasonNum(text: String): Int? {
    Regex("(?:الموسم|موسم|الجزء|جزء|\\bseason)\\s*[-:_]?\\s*([0-9]{1,2})", RegexOption.IGNORE_CASE)
      .find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    return SearchAndSubtitlesService.parseArabicOrdinalSeason(text)
  }

  private fun extractEpNum(text: String): Int? {
    Regex("(?:الحلقة|الحلقه|حلقة|حلقه|\\bepisode|\\bep)\\s*[-:_]?\\s*([0-9]{1,4})", RegexOption.IGNORE_CASE)
      .findAll(text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    Regex("-eps0*([0-9]{1,4})(?:/|$|\\?)", RegexOption.IGNORE_CASE)
      .findAll(text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    return null
  }

  private fun hostLabel(url: String): String {
    val host = HostHeaderProfileCache.extractHost(url)
    return host.substringBefore('.').replaceFirstChar { it.uppercase(Locale.US) }.ifBlank { "مباشر" }
  }

  private fun cleanText(raw: String): String {
    return raw.replace(Regex("\\s+"), " ").trim()
  }

  private fun resolveRelativeUrl(baseOrigin: String, href: String): String {
    val t = href.trim()
    return when {
      t.startsWith("http://") || t.startsWith("https://") -> t
      t.startsWith("//") -> "https:$t"
      t.startsWith("/") -> "${baseOrigin.trimEnd('/')}$t"
      else -> "${baseOrigin.trimEnd('/')}/$t"
    }
  }
}
