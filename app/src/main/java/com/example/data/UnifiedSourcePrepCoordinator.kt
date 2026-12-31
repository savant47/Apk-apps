package com.example.data

import com.example.model.DirectStreamResolution
import com.example.model.HistoryEntry
import com.example.model.PortalResolution
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedWatchServer
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption

/**
 * Result of resolving a single portal during the unified cascade.
 */
data class UnifiedPreparedCandidate(
  val portal: StreamingPortal,
  val pageUrl: String,
  val server: ScrapedWatchServer,
  val resolution: DirectStreamResolution,
  val qualities: List<VideoQualityOption>,
  val seasons: List<ScrapedSeasonItem> = emptyList(),
  val episodes: List<ScrapedEpisodeItem> = emptyList()
)

/**
 * Immutable session state for [UnifiedSourcePrepCoordinator].
 * Supports short-circuiting on the first winning portal and lazy expansion of remaining portals.
 */
data class UnifiedPrepSession(
  val title: String,
  val isMovie: Boolean,
  val season: Int,
  val episode: Int,
  val winner: UnifiedPreparedCandidate? = null,
  val triedPortals: List<StreamingPortal> = emptyList(),
  val remainingPortals: List<StreamingPortal> = emptyList(),
  val candidatesByPortal: Map<StreamingPortal, List<UnifiedPreparedCandidate>> = emptyMap(),
  val resolvedCache: Map<String, DirectStreamResolution> = emptyMap(),
  val prepDurationMs: Long = 0L
)

/**
 * Part 1 & Part 2 coordinator for unified play launch with strict short-circuit cascade:
 *   TopCinema (VidTube #1) -> ArabSeed (voe #1) -> Akwam -> EgyBest
 *
 * Keeps all orchestration pure and testable so `MainScreen.kt` stays slim.
 */
object UnifiedSourcePrepCoordinator {

  const val LOADING_TITLE_AR = "جاري تجهيز المصادر والجودات..."

  val CASCADE_ORDER: List<StreamingPortal>
    get() = PortalResolution.DEFAULT_FALLBACK_ORDER

  /**
   * Part 2: Returns true when a local Continue Watching item has sufficient saved state
   * to bypass the loading state and dialog and resume directly.
   */
  fun canDirectResumeLocal(entry: HistoryEntry?): Boolean {
    if (entry == null) return false
    if (entry.url.isBlank() || !entry.url.startsWith("http", ignoreCase = true)) return false
    if (ServerRanker.isMySeedVidsPhp(entry.url)) return false
    return entry.positionMs > 0L
  }

  /**
   * Logs `[DIRECT_RESUME] title= portal= server= s= e= posMs=` when bypassing the launch dialog.
   */
  fun logDirectResume(entry: HistoryEntry) {
    AppDiagnosticsLogger.log(
      "DIRECT_RESUME",
      "[DIRECT_RESUME] title='${entry.title}' portal=${entry.portal.id} server='${entry.serverName.ifBlank { "default" }}' s=${entry.seasonNumber} e=${entry.episodeNumber} posMs=${entry.positionMs}"
    )
  }

  /**
   * Logs `[UNIFIED_PREP] title= type=movie|tv portal= server= qualities= prepMs=`.
   */
  fun logUnifiedPrep(session: UnifiedPrepSession) {
    val typeLabel = if (session.isMovie) "movie" else "tv"
    val w = session.winner
    AppDiagnosticsLogger.log(
      "UNIFIED_PREP",
      "[UNIFIED_PREP] title='${session.title}' type=$typeLabel portal=${w?.portal?.id ?: "none"} server='${w?.server?.name ?: "none"}' qualities=${w?.qualities?.size ?: 0} prepMs=${session.prepDurationMs}"
    )
  }

  /**
   * Merges TMDB seasons with portal-scraped seasons without duplicating or dropping seasons.
   */
  fun mergeSeasonOptions(
    tmdbSeasons: List<ScrapedSeasonItem>,
    portalSeasons: List<ScrapedSeasonItem>
  ): List<ScrapedSeasonItem> {
    val byNum = LinkedHashMap<Int, ScrapedSeasonItem>()
    for (s in tmdbSeasons) {
      if (s.seasonNumber > 0) byNum[s.seasonNumber] = s
    }
    for (s in portalSeasons) {
      if (s.seasonNumber > 0) {
        val existing = byNum[s.seasonNumber]
        if (existing == null || existing.url.isBlank()) {
          byNum[s.seasonNumber] = s
        }
      }
    }
    return byNum.values.sortedBy { it.seasonNumber }
  }

  /**
   * Runs the strict sequential cascade and SHORT-CIRCUITS on the first portal that returns
   * a verified direct stream (`primaryStreamUrl.isNotBlank()`).
   * Lower-priority portals are NOT invoked and remain in [UnifiedPrepSession.remainingPortals]
   * for lazy expansion later.
   */
  suspend fun runCascade(
    title: String,
    isMovie: Boolean,
    season: Int,
    episode: Int,
    portalOrder: List<StreamingPortal> = CASCADE_ORDER,
    clockMs: () -> Long = { System.currentTimeMillis() },
    resolvePortal: suspend (StreamingPortal) -> List<UnifiedPreparedCandidate>
  ): UnifiedPrepSession {
    val startMs = clockMs()
    val tried = mutableListOf<StreamingPortal>()
    val byPortal = LinkedHashMap<StreamingPortal, List<UnifiedPreparedCandidate>>()
    val cache = LinkedHashMap<String, DirectStreamResolution>()
    var winner: UnifiedPreparedCandidate? = null

    for ((idx, portal) in portalOrder.withIndex()) {
      tried.add(portal)
      val candidates = resolvePortal(portal).filter { it.resolution.primaryStreamUrl.isNotBlank() }
      if (candidates.isNotEmpty()) {
        byPortal[portal] = candidates
        for (c in candidates) {
          cache[c.server.embedUrl.trim().lowercase()] = c.resolution
        }
        winner = candidates.first()
        val remaining = if (idx + 1 < portalOrder.size) portalOrder.subList(idx + 1, portalOrder.size) else emptyList()
        return UnifiedPrepSession(
          title = title,
          isMovie = isMovie,
          season = season,
          episode = episode,
          winner = winner,
          triedPortals = tried,
          remainingPortals = remaining,
          candidatesByPortal = byPortal,
          resolvedCache = cache,
          prepDurationMs = (clockMs() - startMs).coerceAtLeast(0L)
        ).also { logUnifiedPrep(it) }
      }
    }

    return UnifiedPrepSession(
      title = title,
      isMovie = isMovie,
      season = season,
      episode = episode,
      winner = null,
      triedPortals = tried,
      remainingPortals = emptyList(),
      candidatesByPortal = byPortal,
      resolvedCache = cache,
      prepDurationMs = (clockMs() - startMs).coerceAtLeast(0L)
    ).also { logUnifiedPrep(it) }
  }

  /**
   * Part 1.7: Lazily resolves the remaining (previously unscraped) portals after a short-circuit.
   * Already-tried portals are never re-scraped.
   */
  suspend fun expandRemainingPortals(
    session: UnifiedPrepSession,
    resolvePortal: suspend (StreamingPortal) -> List<UnifiedPreparedCandidate>
  ): UnifiedPrepSession {
    if (session.remainingPortals.isEmpty()) return session
    val tried = session.triedPortals.toMutableList()
    val byPortal = LinkedHashMap(session.candidatesByPortal)
    val cache = LinkedHashMap(session.resolvedCache)

    for (portal in session.remainingPortals) {
      if (portal in tried) continue
      tried.add(portal)
      val candidates = resolvePortal(portal).filter { it.resolution.primaryStreamUrl.isNotBlank() }
      if (candidates.isNotEmpty()) {
        byPortal[portal] = candidates
        for (c in candidates) {
          cache[c.server.embedUrl.trim().lowercase()] = c.resolution
        }
      }
    }
    return session.copy(
      triedPortals = tried,
      remainingPortals = emptyList(),
      candidatesByPortal = byPortal,
      resolvedCache = cache
    )
  }

  /**
   * Returns the next fallback candidate across the already-resolved session in cascade order,
   * excluding any server URLs that already failed during playback.
   */
  fun nextFallbackCandidate(
    session: UnifiedPrepSession,
    failedEmbedUrls: Set<String>
  ): UnifiedPreparedCandidate? {
    val normFailed = failedEmbedUrls.map { it.trim().lowercase() }.toSet()
    for (portal in CASCADE_ORDER) {
      val list = session.candidatesByPortal[portal] ?: continue
      val next = list.firstOrNull { cand ->
        val key = cand.server.embedUrl.trim().lowercase()
        key.isNotBlank() && key !in normFailed
      }
      if (next != null) return next
    }
    return null
  }
}
