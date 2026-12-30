package com.example.cast

import android.net.Uri
import android.webkit.CookieManager
import com.example.AppRuntimeMemoryGuard
import com.example.data.AppDiagnosticsLogger
import com.example.data.SearchAndSubtitlesService
import com.example.data.TvPreferencesRepository
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Immutable playback & self-healing recovery state for an active autonomous TV Cast session.
 * Never depends on the phone staying awake or connected after /play is received.
 */
data class CastTvPlaybackSession(
  val mediaUrl: String,
  val title: String,
  val refererUrl: String,
  val userAgent: String,
  val headers: Map<String, String>,
  val subtitleUrl: String,
  val startPositionMs: Long,
  val isLive: Boolean,
  val watchPageUrl: String,
  val portalId: String,
  val activeServerName: String,
  val activeServerIndex: Int,
  val alternativeServers: List<CastAlternativeServer>,
  val selectedQuality: String,
  // Full episode/series continuity state for autonomous TV takeover & Auto-Next chain
  val mediaType: String = "",
  val seriesTitle: String = "",
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  val episodes: List<CastEpisodeSummary> = emptyList(),
  val seasons: List<CastSeasonSummary> = emptyList(),
  val nextEpisodeUrl: String = "",
  val nextEpisodeTitle: String = "",
  val hasHydratedEpisodesInBackground: Boolean = false,
  val recoveryAttemptId: Long = 0L,
  val recoveryResumePositionMs: Long = 0L,
  val recoveryEpisodeKey: String = "",
  val failedServerKeys: Set<String> = emptySet(),
  val failedStreamUrls: Set<String> = emptySet(),
  val isRecovering: Boolean = false,
  val recoveryStatusMessage: String = "",
  val hasAttemptedPageRescrape: Boolean = false,
  val traktId: Long = 0L,
  val tmdbId: Long = 0L,
  val preferredServerName: String = "",
  val detectedQualities: List<String> = emptyList()
) {
  val isSeriesSession: Boolean
    get() = !isLive &&
      !mediaType.equals("movie", ignoreCase = true) &&
      (
        mediaType.equals("tv", ignoreCase = true) ||
          episodeNumber > 0 ||
          episodes.isNotEmpty() ||
          nextEpisodeUrl.isNotBlank()
        )

  val normalizedShowTitle: String
    get() {
      val base = seriesTitle.ifBlank { title }
      return SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(base).ifBlank { base }.trim()
    }

  val contentKey: String
    get() {
      val cleanShow = normalizedShowTitle
      if (cleanShow.isBlank()) return ""
      return TvPreferencesRepository.buildNormalizedContentKey(
        rawTitle = cleanShow,
        seasonNumber = if (isSeriesSession) seasonNumber.coerceAtLeast(1) else null,
        episodeNumber = if (isSeriesSession && episodeNumber > 0) episodeNumber else null,
        isSeries = isSeriesSession
      )
    }

  companion object {
    fun fromPlayRequest(
      req: CastPlayRequest,
      defaultUserAgent: String,
      resolvedStartPositionMs: Long = req.startPositionMs
    ): CastTvPlaybackSession {
      val inferredMediaType = req.mediaType.trim().lowercase().ifBlank {
        when {
          req.isLive -> "sports"
          req.episodeNumber > 0 || req.episodes.isNotEmpty() || req.nextEpisodeUrl.isNotBlank() -> "tv"
          req.watchPageUrl.isNotBlank() -> "movie"
          else -> "direct"
        }
      }
      val inferredSeriesTitle = req.seriesTitle.trim().ifBlank {
        SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(req.title).ifBlank { req.title }
      }
      val cleanKey = "cast_${req.watchPageUrl.ifBlank { req.title.ifBlank { req.mediaUrl } }.hashCode()}_s${req.seasonNumber}e${req.episodeNumber}"
      val prefSrv = req.effectivePreferredServerName
      return CastTvPlaybackSession(
        mediaUrl = req.mediaUrl,
        title = req.title.ifBlank { "Asser TV Cast" },
        refererUrl = req.refererUrl,
        userAgent = req.userAgent.ifBlank { defaultUserAgent },
        headers = req.headers,
        subtitleUrl = req.subtitleUrl,
        startPositionMs = resolvedStartPositionMs.coerceAtLeast(0L),
        isLive = req.isLive,
        watchPageUrl = req.watchPageUrl,
        portalId = req.portalId,
        activeServerName = prefSrv,
        activeServerIndex = req.selectedServerIndex,
        alternativeServers = req.alternativeServers,
        selectedQuality = req.selectedQuality,
        mediaType = inferredMediaType,
        seriesTitle = inferredSeriesTitle,
        seasonNumber = req.seasonNumber.coerceAtLeast(0),
        episodeNumber = req.episodeNumber.coerceAtLeast(0),
        episodes = req.episodes,
        nextEpisodeUrl = req.nextEpisodeUrl,
        nextEpisodeTitle = req.nextEpisodeTitle,
        recoveryEpisodeKey = cleanKey,
        traktId = req.traktId,
        tmdbId = req.tmdbId,
        preferredServerName = prefSrv
      )
    }
  }
}

sealed class CastRecoveryOutcome {
  data class Recovered(
    val updatedSession: CastTvPlaybackSession,
    val toastMessage: String
  ) : CastRecoveryOutcome()

  data class Exhausted(
    val updatedSession: CastTvPlaybackSession,
    val message: String
  ) : CastRecoveryOutcome()
}

/**
 * TV-side self-healing stream re-extraction and server failover for Cast playback.
 * Uses the TV's OWN network IP (solving phone-VPN / IP-bound HTTP 403/502 errors)
 * and never falls into a dead WebView fallback.
 */
object CastTvPlaybackCoordinator {

  fun isIpOrRefererBoundCastPortal(session: CastTvPlaybackSession): Boolean {
    if (session.isLive) return false
    val hasTvResolvableSource = session.watchPageUrl.startsWith("http", ignoreCase = true) ||
      session.alternativeServers.any {
        it.embedUrl.startsWith("http", ignoreCase = true) ||
          it.embedUrl.startsWith("topcinema-ajax://", ignoreCase = true)
      }
    if (!hasTvResolvableSource) return false
    if (session.portalId.equals("top_cinema", ignoreCase = true)) return true
    val combined = "${session.mediaUrl} ${session.refererUrl} ${session.watchPageUrl}".lowercase()
    return combined.contains("topcinema") ||
      combined.contains("vidtube") ||
      combined.contains("vidbom") ||
      combined.contains("vidspeed") ||
      combined.contains("vidshare") ||
      combined.contains("govid") ||
      combined.contains("streamwish") ||
      combined.contains("filelions") ||
      combined.contains("dood") ||
      combined.contains("mixdrop")
  }

  fun buildCastHeadersWithOptionalCookie(
    refererUrl: String,
    userAgent: String,
    explicitOrigin: String = "",
    mediaUrl: String = "",
    existingHeaders: Map<String, String> = emptyMap()
  ): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for ((k, v) in existingHeaders) {
      val kl = k.lowercase()
      if (kl != "host" && kl != "connection" && kl != "range" && kl != "accept-encoding" && v.isNotBlank()) {
        result[k] = v
      }
    }
    val cleanRef = refererUrl.trim()
    if (cleanRef.isNotBlank()) {
      result["Referer"] = cleanRef
    }
    val origin = explicitOrigin.trim().ifBlank {
      if (cleanRef.isNotBlank()) {
        try {
          val u = Uri.parse(cleanRef)
          if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else ""
        } catch (_: Throwable) {
          ""
        }
      } else {
        ""
      }
    }
    if (origin.isNotBlank()) {
      result["Origin"] = origin
    }
    if (userAgent.isNotBlank() && result.keys.none { it.equals("user-agent", ignoreCase = true) }) {
      result["User-Agent"] = userAgent
    }
    // Only read CookieManager if Chromium was already created (avoid booting ~180MB WebView on 1GB RAM TV boxes)
    if (AppRuntimeMemoryGuard.hasWebViewBeenCreated) {
      try {
        val cm = CookieManager.getInstance()
        val cookies = listOfNotNull(
          mediaUrl.takeIf { it.isNotBlank() }?.let { cm.getCookie(it) },
          cleanRef.takeIf { it.isNotBlank() }?.let { cm.getCookie(it) },
          result["Cookie"]
        ).filter { it.isNotBlank() }.distinct().joinToString("; ")
        if (cookies.isNotBlank()) {
          result["Cookie"] = cookies
        }
      } catch (_: Throwable) {}
    }
    return result
  }

  private fun serverKey(srv: CastAlternativeServer, idx: Int): String =
    "${idx}|${srv.name.trim().lowercase()}|${srv.embedUrl.trim().ifBlank { srv.directStreamUrl.trim() }}"

  /**
   * Attempt-0 TV-side Link-Handover resolver: scrapes `watchPageUrl` directly on the TV's own IP
   * (servers, episodes, nextEpisode, direct stream URL) so the TV never wastes 20s failing on
   * phone-IP HTTP 403 URLs.
   */
  suspend fun resolveInitialWatchLinkOnTv(
    session: CastTvPlaybackSession,
    searchService: SearchAndSubtitlesService,
    resumePosMs: Long
  ): CastRecoveryOutcome = withContext(Dispatchers.IO) {
    val safePos = resumePosMs.coerceAtLeast(0L)
    if (!session.watchPageUrl.startsWith("http", ignoreCase = true)) {
      return@withContext CastRecoveryOutcome.Exhausted(
        updatedSession = session.copy(isRecovering = false),
        message = "رابط المشاهدة غير متاح"
      )
    }
    val portal = StreamingPortal.fromIdOrNull(session.portalId) ?: StreamingPortal.fromUrl(session.watchPageUrl)
    val preferredName = session.preferredServerName.ifBlank { session.activeServerName }
    AppDiagnosticsLogger.log(
      "CastLinkHandover",
      "[CastHandover] Attempt 0 resolving on TV IP | portal=${portal.id} type=${session.mediaType} S${session.seasonNumber}E${session.episodeNumber} prefSrv='$preferredName' url=${session.watchPageUrl}"
    )

    val scraped = try {
      searchService.scrapeSeasonsAndEpisodes(
        pageUrl = session.watchPageUrl,
        portal = portal,
        titleHint = session.normalizedShowTitle.ifBlank { session.title },
        selectedSeasonNumber = if (session.isSeriesSession) session.seasonNumber.coerceAtLeast(1) else 0,
        selectedEpisodeNumber = if (session.isSeriesSession) session.episodeNumber.coerceAtLeast(0) else 0,
        preferredServerName = preferredName
      )
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("CastLinkHandover", "Attempt 0 scrape error: ${t.message}", isError = true)
      null
    }

    if (scraped != null) {
      val hydratedAlts = scraped.watchServers.map {
        CastAlternativeServer(
          name = it.name,
          embedUrl = it.embedUrl,
          isDirectEmbed = it.isDirectEmbed,
          directStreamUrl = it.directStreamUrl
        )
      }
      val hydratedEps = scraped.episodes
        .filter { it.url.isNotBlank() && it.episodeNumber > 0 }
        .take(CastProtocol.MAX_CAST_EPISODES)
        .map {
          CastEpisodeSummary(
            number = it.episodeNumber,
            title = it.title,
            url = it.url,
            seasonNumber = if (it.seasonNumber > 0) it.seasonNumber else session.seasonNumber.coerceAtLeast(1)
          )
        }
      val resolvedIsSeries = session.isSeriesSession ||
        (scraped.isSeries && !session.mediaType.equals("movie", ignoreCase = true) && !session.watchPageUrl.contains("/movie/", ignoreCase = true))
      val resolvedSeason = if (resolvedIsSeries) (if (session.seasonNumber > 0) session.seasonNumber else scraped.selectedSeasonNumber.coerceAtLeast(1)) else 0
      val resolvedEpisode = if (resolvedIsSeries) (if (session.episodeNumber > 0) session.episodeNumber else scraped.currentEpisodeNumber.coerceAtLeast(0)) else 0
      val hydratedSeasons = if (resolvedIsSeries) {
        val fullSeasons = if (scraped.seasons.size <= 1) {
          searchService.hydrateSeasonsInBackground(
            pageUrl = session.watchPageUrl,
            portal = portal,
            titleHint = session.normalizedShowTitle.ifBlank { session.title },
            activeSeasonNumber = resolvedSeason,
            existingSeasons = scraped.seasons
          )
        } else scraped.seasons
        fullSeasons.map { CastSeasonSummary(seasonNumber = it.seasonNumber, title = it.title, url = it.url) }
      } else {
        session.seasons
      }
      val resolvedTitle = when {
        session.title.isNotBlank() && !session.title.equals("Asser TV Cast", ignoreCase = true) -> session.title
        resolvedIsSeries && resolvedEpisode > 0 -> buildEpisodeDisplayTitle(scraped.seriesTitle.ifBlank { session.normalizedShowTitle }, resolvedSeason, resolvedEpisode, scraped.seriesTitle)
        scraped.seriesTitle.isNotBlank() -> scraped.seriesTitle
        else -> session.title
      }
      val resolvedNext = if (resolvedIsSeries) scraped.nextEpisode else null
      val freshDirect = scraped.directStreamUrl.trim()

      val baseHydrated = session.copy(
        title = resolvedTitle,
        portalId = portal.id,
        mediaType = if (resolvedIsSeries) "tv" else "movie",
        seriesTitle = session.seriesTitle.ifBlank { scraped.seriesTitle },
        seasonNumber = resolvedSeason,
        episodeNumber = resolvedEpisode,
        episodes = hydratedEps.ifEmpty { session.episodes },
        seasons = if (hydratedSeasons.size >= session.seasons.size) hydratedSeasons else session.seasons,
        alternativeServers = hydratedAlts.ifEmpty { session.alternativeServers },
        nextEpisodeUrl = session.nextEpisodeUrl.ifBlank { resolvedNext?.url.orEmpty() },
        nextEpisodeTitle = session.nextEpisodeTitle.ifBlank {
          resolvedNext?.let {
            buildEpisodeDisplayTitle(session.normalizedShowTitle.ifBlank { scraped.seriesTitle }, it.seasonNumber, it.episodeNumber, it.title)
          }.orEmpty()
        },
        hasHydratedEpisodesInBackground = true,
        hasAttemptedPageRescrape = true
      )

      if (freshDirect.startsWith("http", ignoreCase = true)) {
        val ref = scraped.directStreamReferer.ifBlank { session.watchPageUrl }
        val matchedIdx = hydratedAlts.indexOfFirst {
          preferredName.isNotBlank() && it.name.equals(preferredName, ignoreCase = true)
        }.takeIf { it >= 0 } ?: 0
        val matchedName = hydratedAlts.getOrNull(matchedIdx)?.name.orEmpty().ifBlank { preferredName }
        return@withContext CastRecoveryOutcome.Recovered(
          updatedSession = baseHydrated.copy(
            mediaUrl = freshDirect,
            refererUrl = ref,
            headers = buildCastHeadersWithOptionalCookie(
              refererUrl = ref,
              userAgent = session.userAgent,
              explicitOrigin = scraped.directStreamOrigin,
              mediaUrl = freshDirect,
              existingHeaders = session.headers
            ),
            activeServerName = matchedName,
            activeServerIndex = matchedIdx,
            recoveryAttemptId = session.recoveryAttemptId + 1L,
            recoveryResumePositionMs = safePos,
            isRecovering = false,
            recoveryStatusMessage = ""
          ),
          toastMessage = "تم التشغيل مباشرة على الشاشة${if (matchedName.isNotBlank()) " ($matchedName)" else ""}"
        )
      }

      // Walk scraped servers on TV's own IP (preferred server first)
      val ordered = hydratedAlts.sortedByDescending {
        preferredName.isNotBlank() && it.name.equals(preferredName, ignoreCase = true)
      }
      for (srv in ordered) {
        if (srv.directStreamUrl.startsWith("http", ignoreCase = true)) {
          val ref = srv.embedUrl.ifBlank { session.watchPageUrl }
          val idx = hydratedAlts.indexOfFirst { it.embedUrl == srv.embedUrl && it.name == srv.name }.coerceAtLeast(0)
          return@withContext CastRecoveryOutcome.Recovered(
            updatedSession = baseHydrated.copy(
              mediaUrl = srv.directStreamUrl,
              refererUrl = ref,
              headers = buildCastHeadersWithOptionalCookie(ref, session.userAgent, mediaUrl = srv.directStreamUrl, existingHeaders = session.headers),
              activeServerName = srv.name,
              activeServerIndex = idx,
              recoveryAttemptId = session.recoveryAttemptId + 1L,
              recoveryResumePositionMs = safePos,
              isRecovering = false,
              recoveryStatusMessage = ""
            ),
            toastMessage = "تم التشغيل على الشاشة (${srv.name})"
          )
        }
        if (srv.embedUrl.isNotBlank()) {
          val res = try {
            searchService.extractDirectStreamFromServer(
              embedUrl = srv.embedUrl,
              refererUrl = session.watchPageUrl,
              userAgentOverride = session.userAgent
            )
          } catch (_: Throwable) {
            null
          }
          val extractedUrl = res?.primaryStreamUrl.orEmpty().trim()
          if (extractedUrl.startsWith("http", ignoreCase = true)) {
            val ref = res?.refererUrl.orEmpty().ifBlank { srv.embedUrl.ifBlank { session.watchPageUrl } }
            val idx = hydratedAlts.indexOfFirst { it.embedUrl == srv.embedUrl && it.name == srv.name }.coerceAtLeast(0)
            return@withContext CastRecoveryOutcome.Recovered(
              updatedSession = baseHydrated.copy(
                mediaUrl = extractedUrl,
                refererUrl = ref,
                headers = buildCastHeadersWithOptionalCookie(
                  refererUrl = ref,
                  userAgent = session.userAgent,
                  explicitOrigin = res?.originUrl.orEmpty(),
                  mediaUrl = extractedUrl,
                  existingHeaders = session.headers
                ),
                activeServerName = srv.name,
                activeServerIndex = idx,
                recoveryAttemptId = session.recoveryAttemptId + 1L,
                recoveryResumePositionMs = safePos,
                isRecovering = false,
                recoveryStatusMessage = ""
              ),
              toastMessage = "تم التشغيل على الشاشة (${srv.name})"
            )
          }
        }
      }
    }

    // Fallback to recoverOnTv (covers any pre-populated alternativeServers)
    recoverOnTv(
      session = session,
      searchService = searchService,
      httpStatusCode = 0,
      reason = "handover_attempt_0_fallback",
      failedUrl = "",
      failurePosMs = safePos
    )
  }

  suspend fun recoverOnTv(
    session: CastTvPlaybackSession,
    searchService: SearchAndSubtitlesService,
    httpStatusCode: Int,
    reason: String,
    failedUrl: String,
    failurePosMs: Long
  ): CastRecoveryOutcome = withContext(Dispatchers.IO) {
    val safePos = failurePosMs.coerceAtLeast(0L)
    val failedUrls = session.failedStreamUrls + failedUrl.trim()
    val failedKeys = session.failedServerKeys.toMutableSet()
    var serversList = session.alternativeServers
    var attemptedRescrape = session.hasAttemptedPageRescrape

    val nextAttemptId = session.recoveryAttemptId + 1L
    val portal = StreamingPortal.fromIdOrNull(session.portalId) ?: StreamingPortal.TOP_CINEMA
    val refererFallback = session.watchPageUrl.ifBlank { session.refererUrl }

    // Tier A: Fresh TV-side extraction on the SAME server first (fixes VPN / IP-bound 403/502)
    val currentSrv = serversList.getOrNull(session.activeServerIndex)
      ?: serversList.firstOrNull {
        session.activeServerName.isNotBlank() && it.name.equals(session.activeServerName, ignoreCase = true)
      }

    if (currentSrv != null && currentSrv.embedUrl.isNotBlank()) {
      val curKey = serverKey(currentSrv, session.activeServerIndex.coerceAtLeast(0))
      if (!failedKeys.contains(curKey)) {
        failedKeys.add(curKey)
        AppDiagnosticsLogger.log(
          "CastRecovery",
          "[CastRecovery] attempt=$nextAttemptId stage=same_server_tv_extract reason=$reason http=$httpStatusCode srv=#${session.activeServerIndex}(${currentSrv.name}) pos=${safePos}ms"
        )
        val res = try {
          searchService.extractDirectStreamFromServer(
            embedUrl = currentSrv.embedUrl,
            refererUrl = refererFallback,
            userAgentOverride = session.userAgent
          )
        } catch (_: Throwable) {
          null
        }
        val freshUrl = res?.primaryStreamUrl.orEmpty().trim()
        if (freshUrl.startsWith("http", ignoreCase = true) && !failedUrls.contains(freshUrl)) {
          val ref = res?.refererUrl.orEmpty().ifBlank { currentSrv.embedUrl.ifBlank { refererFallback } }
          val newHeaders = buildCastHeadersWithOptionalCookie(
            refererUrl = ref,
            userAgent = session.userAgent,
            explicitOrigin = res?.originUrl.orEmpty(),
            mediaUrl = freshUrl,
            existingHeaders = session.headers
          )
          return@withContext CastRecoveryOutcome.Recovered(
            updatedSession = session.copy(
              mediaUrl = freshUrl,
              refererUrl = ref,
              headers = newHeaders,
              recoveryAttemptId = nextAttemptId,
              recoveryResumePositionMs = safePos,
              failedServerKeys = failedKeys,
              failedStreamUrls = failedUrls,
              isRecovering = false,
              recoveryStatusMessage = "",
              alternativeServers = serversList,
              hasAttemptedPageRescrape = attemptedRescrape
            ),
            toastMessage = "تم تحديث الرابط على الشاشة (${currentSrv.name})"
          )
        }
      }
    }

    // Tier B: If no alternative servers exist yet (or all tried) and watchPageUrl is present,
    // re-scrape the episode/movie page directly on the TV using the TV's own IP!
    val hasUntriedAlt = serversList.withIndex().any { (idx, srv) ->
      !failedKeys.contains(serverKey(srv, idx))
    }
    if (!attemptedRescrape && session.watchPageUrl.startsWith("http", ignoreCase = true) && !hasUntriedAlt) {
      attemptedRescrape = true
      AppDiagnosticsLogger.log(
        "CastRecovery",
        "[CastRecovery] attempt=$nextAttemptId stage=tv_rescrape_watch_page url=${session.watchPageUrl} pos=${safePos}ms"
      )
      val scraped = try {
        searchService.scrapeSeasonsAndEpisodes(
          pageUrl = session.watchPageUrl,
          portal = portal,
          titleHint = session.title,
          preferredServerName = session.activeServerName,
          preferredServerEmbedUrl = currentSrv?.embedUrl.orEmpty()
        )
      } catch (_: Throwable) {
        null
      }
      if (scraped != null) {
        val freshDirect = scraped.directStreamUrl.trim()
        if (freshDirect.startsWith("http", ignoreCase = true) && !failedUrls.contains(freshDirect)) {
          val ref = scraped.directStreamReferer.ifBlank { session.watchPageUrl }
          val newHeaders = buildCastHeadersWithOptionalCookie(
            refererUrl = ref,
            userAgent = session.userAgent,
            explicitOrigin = scraped.directStreamOrigin,
            mediaUrl = freshDirect,
            existingHeaders = session.headers
          )
          val refreshedAlts = scraped.watchServers.map {
            CastAlternativeServer(
              name = it.name,
              embedUrl = it.embedUrl,
              isDirectEmbed = it.isDirectEmbed,
              directStreamUrl = it.directStreamUrl
            )
          }
          return@withContext CastRecoveryOutcome.Recovered(
            updatedSession = session.copy(
              mediaUrl = freshDirect,
              refererUrl = ref,
              headers = newHeaders,
              alternativeServers = refreshedAlts.ifEmpty { serversList },
              recoveryAttemptId = nextAttemptId,
              recoveryResumePositionMs = safePos,
              failedServerKeys = failedKeys,
              failedStreamUrls = failedUrls,
              isRecovering = false,
              recoveryStatusMessage = "",
              hasAttemptedPageRescrape = true
            ),
            toastMessage = "تم إعادة استخراج البث على الشاشة تلقائياً"
          )
        }
        if (scraped.watchServers.isNotEmpty()) {
          serversList = scraped.watchServers.map {
            CastAlternativeServer(
              name = it.name,
              embedUrl = it.embedUrl,
              isDirectEmbed = it.isDirectEmbed,
              directStreamUrl = it.directStreamUrl
            )
          }
        }
      }
    }

    // Tier C: Walk through untried alternativeServers #2, #3, ... and extract on TV's own IP
    for ((idx, candidate) in serversList.withIndex()) {
      val key = serverKey(candidate, idx)
      if (failedKeys.contains(key)) continue
      failedKeys.add(key)

      AppDiagnosticsLogger.log(
        "CastRecovery",
        "[CastRecovery] attempt=$nextAttemptId stage=alt_server_failover srv=#$idx(${candidate.name}) pos=${safePos}ms"
      )

      val directCandidate = candidate.directStreamUrl.trim()
      if (directCandidate.startsWith("http", ignoreCase = true) && !failedUrls.contains(directCandidate)) {
        val ref = candidate.embedUrl.ifBlank { refererFallback }
        val newHeaders = buildCastHeadersWithOptionalCookie(
          refererUrl = ref,
          userAgent = session.userAgent,
          mediaUrl = directCandidate,
          existingHeaders = session.headers
        )
        return@withContext CastRecoveryOutcome.Recovered(
          updatedSession = session.copy(
            mediaUrl = directCandidate,
            refererUrl = ref,
            headers = newHeaders,
            activeServerName = candidate.name,
            activeServerIndex = idx,
            alternativeServers = serversList,
            recoveryAttemptId = nextAttemptId,
            recoveryResumePositionMs = safePos,
            failedServerKeys = failedKeys,
            failedStreamUrls = failedUrls,
            isRecovering = false,
            recoveryStatusMessage = "",
            hasAttemptedPageRescrape = attemptedRescrape
          ),
          toastMessage = "تم التحويل تلقائياً إلى سيرفر: ${candidate.name}"
        )
      }

      if (candidate.embedUrl.isNotBlank()) {
        val res = try {
          searchService.extractDirectStreamFromServer(
            embedUrl = candidate.embedUrl,
            refererUrl = refererFallback,
            userAgentOverride = session.userAgent
          )
        } catch (_: Throwable) {
          null
        }
        val freshUrl = res?.primaryStreamUrl.orEmpty().trim()
        if (freshUrl.startsWith("http", ignoreCase = true) && !failedUrls.contains(freshUrl)) {
          val ref = res?.refererUrl.orEmpty().ifBlank { candidate.embedUrl.ifBlank { refererFallback } }
          val newHeaders = buildCastHeadersWithOptionalCookie(
            refererUrl = ref,
            userAgent = session.userAgent,
            explicitOrigin = res?.originUrl.orEmpty(),
            mediaUrl = freshUrl,
            existingHeaders = session.headers
          )
          return@withContext CastRecoveryOutcome.Recovered(
            updatedSession = session.copy(
              mediaUrl = freshUrl,
              refererUrl = ref,
              headers = newHeaders,
              activeServerName = candidate.name,
              activeServerIndex = idx,
              alternativeServers = serversList,
              recoveryAttemptId = nextAttemptId,
              recoveryResumePositionMs = safePos,
              failedServerKeys = failedKeys,
              failedStreamUrls = failedUrls,
              isRecovering = false,
              recoveryStatusMessage = "",
              hasAttemptedPageRescrape = attemptedRescrape
            ),
            toastMessage = "تم التحويل تلقائياً إلى سيرفر: ${candidate.name}"
          )
        }
      }
    }

    AppDiagnosticsLogger.log(
      "CastRecovery",
      "[CastRecovery] attempt=$nextAttemptId stage=exhausted reason=$reason http=$httpStatusCode pos=${safePos}ms tried=${failedKeys.size}",
      isError = true
    )
    CastRecoveryOutcome.Exhausted(
      updatedSession = session.copy(
        alternativeServers = serversList,
        failedServerKeys = failedKeys,
        failedStreamUrls = failedUrls,
        isRecovering = false,
        hasAttemptedPageRescrape = attemptedRescrape,
        recoveryStatusMessage = "تعذر إعادة الاتصال بالبث حالياً — جرب إرسال سيرفر آخر من الهاتف"
      ),
      message = "تعذر إعادة الاتصال بكل السيرفرات المتاحة — جرب سيرفر آخر"
    )
  }

  /**
   * Builds a standardized display title like "Only Murders in the Building S03E06".
   */
  fun buildEpisodeDisplayTitle(seriesTitle: String, seasonNumber: Int, episodeNumber: Int, fallback: String): String {
    val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(seriesTitle).ifBlank { seriesTitle }.trim()
    val s = seasonNumber.coerceAtLeast(1).toString().padStart(2, '0')
    val e = episodeNumber.coerceAtLeast(1).toString().padStart(2, '0')
    return if (cleanShow.isNotBlank()) "$cleanShow S${s}E${e}" else fallback.ifBlank { "S${s}E${e}" }
  }

  /**
   * Resolves the next episode to play autonomously on the TV (returns null for live sports,
   * movies, or bare direct URLs so no unintended auto-next loops ever happen).
   */
  fun resolveNextEpisode(session: CastTvPlaybackSession): CastEpisodeSummary? {
    if (!session.isSeriesSession) return null
    val curEp = session.episodeNumber
    if (session.episodes.isNotEmpty() && curEp > 0) {
      val exactNext = session.episodes.firstOrNull { it.number == curEp + 1 && it.url.isNotBlank() }
        ?: session.episodes
          .filter { it.number > curEp && it.url.isNotBlank() }
          .minByOrNull { it.number }
      if (exactNext != null) {
        val nextSeason = if (exactNext.seasonNumber > 0) exactNext.seasonNumber else session.seasonNumber.coerceAtLeast(1)
        return exactNext.copy(
          seasonNumber = nextSeason,
          title = buildEpisodeDisplayTitle(session.normalizedShowTitle, nextSeason, exactNext.number, exactNext.title)
        )
      }
    }
    if (session.nextEpisodeUrl.startsWith("http", ignoreCase = true)) {
      val nextNum = (curEp + 1).coerceAtLeast(1)
      val nextSeason = session.seasonNumber.coerceAtLeast(1)
      val nextTitle = session.nextEpisodeTitle.ifBlank {
        buildEpisodeDisplayTitle(session.normalizedShowTitle, nextSeason, nextNum, "")
      }
      return CastEpisodeSummary(
        number = nextNum,
        title = nextTitle,
        url = session.nextEpisodeUrl,
        seasonNumber = nextSeason
      )
    }
    // Cross-season fallback (e.g., S05E10 -> S06E01)
    if (session.seasons.isNotEmpty()) {
      val cross = com.example.data.SeasonHydrationHelper.resolveCrossSeasonNextTarget(
        currentSeason = session.seasonNumber.coerceAtLeast(1),
        currentEpisode = curEp,
        currentSeasonEpisodes = session.episodes.map {
          com.example.model.ScrapedEpisodeItem(
            episodeNumber = it.number,
            title = it.title,
            url = it.url,
            seasonNumber = if (it.seasonNumber > 0) it.seasonNumber else session.seasonNumber.coerceAtLeast(1)
          )
        },
        seasons = session.seasons.map {
          com.example.model.ScrapedSeasonItem(
            seasonNumber = it.seasonNumber,
            title = it.title,
            url = it.url
          )
        }
      )
      if (cross != null && cross.isCrossSeason) {
        val nextTitle = buildEpisodeDisplayTitle(
          session.normalizedShowTitle,
          cross.episode.seasonNumber,
          1,
          cross.episode.title
        )
        return CastEpisodeSummary(
          number = 1,
          title = nextTitle,
          url = cross.episode.url,
          seasonNumber = cross.episode.seasonNumber
        )
      }
    }
    return null
  }

  /**
   * Silently scrapes the season episode list & servers on the TV (Dispatchers.IO, NO WebView)
   * after playback stabilizes when /play didn't include the full season episode list.
   */
  suspend fun hydrateEpisodesSilently(
    session: CastTvPlaybackSession,
    searchService: SearchAndSubtitlesService
  ): CastTvPlaybackSession = withContext(Dispatchers.IO) {
    if (!session.isSeriesSession || !session.watchPageUrl.startsWith("http", ignoreCase = true)) {
      return@withContext session.copy(hasHydratedEpisodesInBackground = true)
    }
    val portal = StreamingPortal.fromIdOrNull(session.portalId) ?: StreamingPortal.TOP_CINEMA
    val scraped = try {
      searchService.scrapeSeasonsAndEpisodes(
        pageUrl = session.watchPageUrl,
        portal = portal,
        titleHint = session.normalizedShowTitle.ifBlank { session.title },
        selectedSeasonNumber = session.seasonNumber.coerceAtLeast(1),
        selectedEpisodeNumber = session.episodeNumber.coerceAtLeast(1),
        preferredServerName = session.activeServerName
      )
    } catch (_: Throwable) {
      null
    }
    if (scraped == null) {
      return@withContext session.copy(hasHydratedEpisodesInBackground = true)
    }

    val hydratedEps = scraped.episodes
      .filter { it.url.isNotBlank() && it.episodeNumber > 0 }
      .take(CastProtocol.MAX_CAST_EPISODES)
      .map {
        CastEpisodeSummary(
          number = it.episodeNumber,
          title = it.title,
          url = it.url,
          seasonNumber = if (it.seasonNumber > 0) it.seasonNumber else session.seasonNumber.coerceAtLeast(1)
        )
      }
    val hydratedAlts = scraped.watchServers.map {
      CastAlternativeServer(
        name = it.name,
        embedUrl = it.embedUrl,
        isDirectEmbed = it.isDirectEmbed,
        directStreamUrl = it.directStreamUrl
      )
    }
    val resolvedNextEp = scraped.nextEpisode
    val fullSeasons = if (scraped.seasons.size <= 1) {
      searchService.hydrateSeasonsInBackground(
        pageUrl = session.watchPageUrl,
        portal = portal,
        titleHint = session.normalizedShowTitle.ifBlank { session.title },
        activeSeasonNumber = session.seasonNumber.coerceAtLeast(1),
        existingSeasons = scraped.seasons
      )
    } else scraped.seasons
    val hydratedSeasons = fullSeasons.map {
      CastSeasonSummary(seasonNumber = it.seasonNumber, title = it.title, url = it.url)
    }
    AppDiagnosticsLogger.log(
      "CastAutonomous",
      "[CastHydrate] S${session.seasonNumber}E${session.episodeNumber} hydrated eps=${hydratedEps.size} seasons=${hydratedSeasons.size} servers=${hydratedAlts.size} next=${resolvedNextEp?.episodeNumber ?: "none"}"
    )
    session.copy(
      seriesTitle = session.seriesTitle.ifBlank { scraped.seriesTitle },
      seasonNumber = if (session.seasonNumber > 0) session.seasonNumber else scraped.selectedSeasonNumber.coerceAtLeast(1),
      episodeNumber = if (session.episodeNumber > 0) session.episodeNumber else scraped.currentEpisodeNumber.coerceAtLeast(0),
      episodes = if (hydratedEps.size > session.episodes.size) hydratedEps else session.episodes,
      seasons = if (hydratedSeasons.size >= session.seasons.size) hydratedSeasons else session.seasons,
      alternativeServers = if (hydratedAlts.size > session.alternativeServers.size) hydratedAlts else session.alternativeServers,
      nextEpisodeUrl = session.nextEpisodeUrl.ifBlank { resolvedNextEp?.url.orEmpty() },
      nextEpisodeTitle = session.nextEpisodeTitle.ifBlank {
        resolvedNextEp?.let {
          buildEpisodeDisplayTitle(session.normalizedShowTitle.ifBlank { scraped.seriesTitle }, it.seasonNumber, it.episodeNumber, it.title)
        }.orEmpty()
      },
      hasHydratedEpisodesInBackground = true
    )
  }

  /**
   * Resolves the next (or manually selected) episode 100% autonomously on the TV using the TV's own IP,
   * preserving preferred server/quality and trying all scraped servers if the first fails.
   */
  suspend fun resolveEpisodeStreamOnTv(
    session: CastTvPlaybackSession,
    targetEp: CastEpisodeSummary,
    searchService: SearchAndSubtitlesService,
    startPositionMs: Long = 0L
  ): CastRecoveryOutcome = withContext(Dispatchers.IO) {
    if (!targetEp.url.startsWith("http", ignoreCase = true)) {
      return@withContext CastRecoveryOutcome.Exhausted(
        updatedSession = session.copy(
          isRecovering = false,
          recoveryStatusMessage = "رابط الحلقة غير متاح حالياً"
        ),
        message = "رابط الحلقة غير متاح حالياً"
      )
    }

    val portal = StreamingPortal.fromIdOrNull(session.portalId) ?: StreamingPortal.TOP_CINEMA
    val nextSeason = if (targetEp.seasonNumber > 0) targetEp.seasonNumber else session.seasonNumber.coerceAtLeast(1)
    val nextTitle = buildEpisodeDisplayTitle(
      seriesTitle = session.normalizedShowTitle,
      seasonNumber = nextSeason,
      episodeNumber = targetEp.number,
      fallback = targetEp.title
    )

    AppDiagnosticsLogger.log(
      "CastAutonomous",
      "[CastAutoNext] Resolving $nextTitle on TV IP | portal=${portal.id} preferredSrv='${session.activeServerName}' url=${targetEp.url}"
    )

    val scraped = try {
      searchService.scrapeSeasonsAndEpisodes(
        pageUrl = targetEp.url,
        portal = portal,
        titleHint = session.normalizedShowTitle.ifBlank { nextTitle },
        selectedSeasonNumber = nextSeason,
        selectedEpisodeNumber = targetEp.number,
        preferredServerName = session.activeServerName
      )
    } catch (_: Throwable) {
      null
    }

    if (scraped == null) {
      return@withContext CastRecoveryOutcome.Exhausted(
        updatedSession = session.copy(
          isRecovering = false,
          recoveryStatusMessage = "تعذر جلب مصادر الحلقة $nextTitle"
        ),
        message = "تعذر جلب مصادر الحلقة $nextTitle"
      )
    }

    val epAlts = scraped.watchServers.map {
      CastAlternativeServer(
        name = it.name,
        embedUrl = it.embedUrl,
        isDirectEmbed = it.isDirectEmbed,
        directStreamUrl = it.directStreamUrl
      )
    }
    val updatedEps = scraped.episodes
      .filter { it.url.isNotBlank() && it.episodeNumber > 0 }
      .take(CastProtocol.MAX_CAST_EPISODES)
      .map {
        CastEpisodeSummary(
          number = it.episodeNumber,
          title = it.title,
          url = it.url,
          seasonNumber = if (it.seasonNumber > 0) it.seasonNumber else nextSeason
        )
      }
      .ifEmpty { session.episodes }

    val nextAfterTarget = scraped.nextEpisode
    val newNextUrl = nextAfterTarget?.url.orEmpty()
    val newNextTitle = nextAfterTarget?.let {
      buildEpisodeDisplayTitle(session.normalizedShowTitle, it.seasonNumber, it.episodeNumber, it.title)
    }.orEmpty()
    val newEpisodeKey = "cast_${targetEp.url.hashCode()}_s${nextSeason}e${targetEp.number}"

    // Try scraped direct stream first
    val directFromScrape = scraped.directStreamUrl.trim()
    if (directFromScrape.startsWith("http", ignoreCase = true)) {
      val ref = scraped.directStreamReferer.ifBlank { targetEp.url }
      val newHeaders = buildCastHeadersWithOptionalCookie(
        refererUrl = ref,
        userAgent = session.userAgent,
        explicitOrigin = scraped.directStreamOrigin,
        mediaUrl = directFromScrape
      )
      return@withContext CastRecoveryOutcome.Recovered(
        updatedSession = session.copy(
          mediaUrl = directFromScrape,
          title = nextTitle,
          refererUrl = ref,
          headers = newHeaders,
          subtitleUrl = "",
          startPositionMs = startPositionMs.coerceAtLeast(0L),
          watchPageUrl = targetEp.url,
          activeServerName = session.activeServerName.ifBlank { epAlts.firstOrNull()?.name.orEmpty() },
          activeServerIndex = epAlts.indexOfFirst {
            session.activeServerName.isNotBlank() && it.name.equals(session.activeServerName, ignoreCase = true)
          }.takeIf { it >= 0 } ?: 0,
          alternativeServers = epAlts.ifEmpty { session.alternativeServers },
          seasonNumber = nextSeason,
          episodeNumber = targetEp.number,
          episodes = updatedEps,
          nextEpisodeUrl = newNextUrl,
          nextEpisodeTitle = newNextTitle,
          hasHydratedEpisodesInBackground = true,
          recoveryAttemptId = session.recoveryAttemptId + 1L,
          recoveryResumePositionMs = startPositionMs.coerceAtLeast(0L),
          recoveryEpisodeKey = newEpisodeKey,
          failedServerKeys = emptySet(),
          failedStreamUrls = emptySet(),
          isRecovering = false,
          recoveryStatusMessage = "",
          hasAttemptedPageRescrape = false
        ),
        toastMessage = "جارٍ تشغيل: $nextTitle"
      )
    }

    // Fallback: iterate scraped servers on the TV's own IP (preferred server first)
    val ordered = epAlts.sortedByDescending {
      session.activeServerName.isNotBlank() && it.name.equals(session.activeServerName, ignoreCase = true)
    }
    for (srv in ordered) {
      val res = try {
        searchService.extractDirectStreamFromServer(
          embedUrl = srv.embedUrl,
          refererUrl = targetEp.url,
          userAgentOverride = session.userAgent
        )
      } catch (_: Throwable) {
        null
      }
      val freshUrl = res?.primaryStreamUrl.orEmpty().trim()
      if (freshUrl.startsWith("http", ignoreCase = true)) {
        val ref = res?.refererUrl.orEmpty().ifBlank { srv.embedUrl.ifBlank { targetEp.url } }
        val newHeaders = buildCastHeadersWithOptionalCookie(
          refererUrl = ref,
          userAgent = session.userAgent,
          explicitOrigin = res?.originUrl.orEmpty(),
          mediaUrl = freshUrl
        )
        val idx = epAlts.indexOfFirst { it.embedUrl == srv.embedUrl && it.name == srv.name }.coerceAtLeast(0)
        return@withContext CastRecoveryOutcome.Recovered(
          updatedSession = session.copy(
            mediaUrl = freshUrl,
            title = nextTitle,
            refererUrl = ref,
            headers = newHeaders,
            subtitleUrl = "",
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            watchPageUrl = targetEp.url,
            activeServerName = srv.name,
            activeServerIndex = idx,
            alternativeServers = epAlts,
            seasonNumber = nextSeason,
            episodeNumber = targetEp.number,
            episodes = updatedEps,
            nextEpisodeUrl = newNextUrl,
            nextEpisodeTitle = newNextTitle,
            hasHydratedEpisodesInBackground = true,
            recoveryAttemptId = session.recoveryAttemptId + 1L,
            recoveryResumePositionMs = startPositionMs.coerceAtLeast(0L),
            recoveryEpisodeKey = newEpisodeKey,
            failedServerKeys = emptySet(),
            failedStreamUrls = emptySet(),
            isRecovering = false,
            recoveryStatusMessage = "",
            hasAttemptedPageRescrape = false
          ),
          toastMessage = "جارٍ تشغيل: $nextTitle (${srv.name})"
        )
      }
    }

    CastRecoveryOutcome.Exhausted(
      updatedSession = session.copy(
        episodes = updatedEps,
        alternativeServers = epAlts.ifEmpty { session.alternativeServers },
        nextEpisodeUrl = newNextUrl,
        nextEpisodeTitle = newNextTitle,
        isRecovering = false,
        recoveryStatusMessage = "تعذر العثور على رابط مباشر للحلقة $nextTitle"
      ),
      message = "تعذر العثور على رابط مباشر للحلقة $nextTitle"
    )
  }

  /**
   * Manually switches the active Cast session to a specific server on the TV's own IP,
   * preserving the current playback timestamp.
   */
  suspend fun switchToServerOnTv(
    session: CastTvPlaybackSession,
    targetServer: CastAlternativeServer,
    targetIndex: Int,
    searchService: SearchAndSubtitlesService,
    resumePosMs: Long
  ): CastRecoveryOutcome = withContext(Dispatchers.IO) {
    val safePos = resumePosMs.coerceAtLeast(0L)
    val refFallback = session.watchPageUrl.ifBlank { session.refererUrl }
    val direct = targetServer.directStreamUrl.trim()
    if (direct.startsWith("http", ignoreCase = true)) {
      val ref = targetServer.embedUrl.ifBlank { refFallback }
      return@withContext CastRecoveryOutcome.Recovered(
        updatedSession = session.copy(
          mediaUrl = direct,
          refererUrl = ref,
          headers = buildCastHeadersWithOptionalCookie(ref, session.userAgent, mediaUrl = direct, existingHeaders = session.headers),
          activeServerName = targetServer.name,
          activeServerIndex = targetIndex,
          recoveryAttemptId = session.recoveryAttemptId + 1L,
          recoveryResumePositionMs = safePos,
          isRecovering = false,
          recoveryStatusMessage = ""
        ),
        toastMessage = "تم التحويل إلى سيرفر: ${targetServer.name}"
      )
    }

    val res = try {
      searchService.extractDirectStreamFromServer(
        embedUrl = targetServer.embedUrl,
        refererUrl = refFallback,
        userAgentOverride = session.userAgent
      )
    } catch (_: Throwable) {
      null
    }
    val freshUrl = res?.primaryStreamUrl.orEmpty().trim()
    if (freshUrl.startsWith("http", ignoreCase = true)) {
      val ref = res?.refererUrl.orEmpty().ifBlank { targetServer.embedUrl.ifBlank { refFallback } }
      return@withContext CastRecoveryOutcome.Recovered(
        updatedSession = session.copy(
          mediaUrl = freshUrl,
          refererUrl = ref,
          headers = buildCastHeadersWithOptionalCookie(ref, session.userAgent, res?.originUrl.orEmpty(), freshUrl, session.headers),
          activeServerName = targetServer.name,
          activeServerIndex = targetIndex,
          recoveryAttemptId = session.recoveryAttemptId + 1L,
          recoveryResumePositionMs = safePos,
          isRecovering = false,
          recoveryStatusMessage = ""
        ),
        toastMessage = "تم التحويل إلى سيرفر: ${targetServer.name}"
      )
    }

    CastRecoveryOutcome.Exhausted(
      updatedSession = session.copy(
        isRecovering = false,
        recoveryStatusMessage = "تعذر تشغيل السيرفر ${targetServer.name} على الشاشة"
      ),
      message = "تعذر تشغيل السيرفر ${targetServer.name}"
    )
  }
}
