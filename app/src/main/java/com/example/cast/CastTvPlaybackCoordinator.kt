package com.example.cast

import android.net.Uri
import android.webkit.CookieManager
import com.example.AppRuntimeMemoryGuard
import com.example.data.AppDiagnosticsLogger
import com.example.data.SearchAndSubtitlesService
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Immutable playback & self-healing recovery state for an active TV Cast session.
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
  val recoveryAttemptId: Long = 0L,
  val recoveryResumePositionMs: Long = 0L,
  val recoveryEpisodeKey: String = "",
  val failedServerKeys: Set<String> = emptySet(),
  val failedStreamUrls: Set<String> = emptySet(),
  val isRecovering: Boolean = false,
  val recoveryStatusMessage: String = "",
  val hasAttemptedPageRescrape: Boolean = false
) {
  companion object {
    fun fromPlayRequest(req: CastPlayRequest, defaultUserAgent: String): CastTvPlaybackSession {
      val cleanKey = "cast_${req.watchPageUrl.ifBlank { req.title.ifBlank { req.mediaUrl } }.hashCode()}"
      return CastTvPlaybackSession(
        mediaUrl = req.mediaUrl,
        title = req.title.ifBlank { "Asser TV Cast" },
        refererUrl = req.refererUrl,
        userAgent = req.userAgent.ifBlank { defaultUserAgent },
        headers = req.headers,
        subtitleUrl = req.subtitleUrl,
        startPositionMs = req.startPositionMs.coerceAtLeast(0L),
        isLive = req.isLive,
        watchPageUrl = req.watchPageUrl,
        portalId = req.portalId,
        activeServerName = req.serverName,
        activeServerIndex = req.selectedServerIndex,
        alternativeServers = req.alternativeServers,
        selectedQuality = req.selectedQuality,
        recoveryEpisodeKey = cleanKey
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
}
