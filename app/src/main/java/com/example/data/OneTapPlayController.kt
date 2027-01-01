package com.example.data

import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure controller & helpers for Part B (One-Tap Play Cascade), Part F (Akwam fallback safety),
 * and Part H (unified logs).
 */
object OneTapPlayController {
  const val PREP_BUDGET_MS = 25_000L
  const val PER_PORTAL_TIMEOUT_MS = 8_000L
  const val LOADING_LINE_AR = "جاري تجهيز المصادر..."
  const val FAIL_MESSAGE_AR = "مفيش مصدر شغال دلوقتي، جرّب تاني"

  fun logPortalTimeout(portal: StreamingPortal, waitedMs: Long) {
    AppDiagnosticsLogger.log(
      "PORTAL_TIMEOUT",
      "[PORTAL_TIMEOUT] portal=${portal.id} waitedMs=$waitedMs",
      isError = true
    )
  }

  data class OneTapOutcome(
    val portal: StreamingPortal? = null,
    val item: SearchResultItem? = null,
    val triedPortals: List<StreamingPortal> = emptyList(),
    val timedOut: Boolean = false
  ) {
    val succeeded: Boolean get() = portal != null && item != null
  }

  fun shouldShowPrePlaySheetForMovie(): Boolean = false

  fun logUnifiedMoviePrep(
    title: String,
    portal: StreamingPortal,
    serverName: String,
    quality: String,
    prepMs: Long = 0L
  ) {
    AppDiagnosticsLogger.log(
      "UNIFIED_PREP",
      "[UNIFIED_PREP] title='$title' type=movie portal=${portal.id} server='${serverName.ifBlank { "default" }}' quality=${quality.ifBlank { "lowest" }} prepMs=$prepMs"
    )
  }

  fun logEpisodeAutoPlay(
    title: String,
    season: Int,
    episode: Int,
    portal: StreamingPortal,
    serverName: String
  ) {
    AppDiagnosticsLogger.log(
      "EPISODE_AUTOPLAY",
      "[EPISODE_AUTOPLAY] title='$title' s=$season e=$episode portal=${portal.id} server='${serverName.ifBlank { "default" }}'"
    )
  }

  fun logPrepFail(title: String, triedPortals: List<StreamingPortal>) {
    val tried = triedPortals.joinToString(",") { it.id }.ifBlank { "none" }
    AppDiagnosticsLogger.log(
      "PREP_FAIL",
      "[PREP_FAIL] title='$title' tried=$tried",
      isError = true
    )
  }

  /**
   * Part F.1: Never overwrite a non-empty primary result set with an empty fallback retry.
   */
  fun mergeFallbackResults(
    primaryResults: List<SearchResultItem>,
    fallbackResults: List<SearchResultItem>
  ): List<SearchResultItem> {
    if (fallbackResults.isEmpty()) return primaryResults
    if (primaryResults.isEmpty()) return fallbackResults
    val seen = HashSet<String>()
    return (primaryResults + fallbackResults).filter { seen.add(it.url) }
  }

  /**
   * Part F.2: When matching an Akwam Arabic fallback query, accept candidates matching
   * EITHER the Arabic query OR the original English title.
   */
  fun filterAkwamArabicFallback(
    items: List<SearchResultItem>,
    arabicQuery: String,
    englishQuery: String,
    queryYear: String = ""
  ): List<SearchResultItem> {
    if (items.isEmpty()) return emptyList()
    return items.filter { cand ->
      val matchAr = arabicQuery.isNotBlank() && StrictTitleMatcher.match(
        query = arabicQuery,
        candidateTitle = cand.title,
        queryYear = queryYear,
        candidateYear = cand.year
      ).accepted
      val matchEn = englishQuery.isNotBlank() && StrictTitleMatcher.match(
        query = englishQuery,
        candidateTitle = cand.title,
        queryYear = queryYear,
        candidateYear = cand.year
      ).accepted
      matchAr || matchEn
    }
  }

  /**
   * Runs the sequential one-tap cascade with a 25-second whole-prep budget.
   * Stops at the first portal returning a playable item.
   * Logs `[PREP_FAIL]` when all portals fail or the budget expires.
   */
  suspend fun runOneTapCascade(
    title: String,
    portalOrder: List<StreamingPortal> = UnifiedSourcePrepCoordinator.CASCADE_ORDER,
    budgetMs: Long = PREP_BUDGET_MS,
    perPortalTimeoutMs: Long = PER_PORTAL_TIMEOUT_MS,
    onCheckingPortal: (StreamingPortal) -> Unit = {},
    resolvePortal: suspend (StreamingPortal) -> SearchResultItem?
  ): OneTapOutcome {
    val tried = mutableListOf<StreamingPortal>()
    var found: OneTapOutcome? = null

    val completed = withTimeoutOrNull(budgetMs) {
      for (portal in portalOrder) {
        onCheckingPortal(portal)
        tried.add(portal)
        val portalStartMs = System.currentTimeMillis()
        val hit = withTimeoutOrNull(perPortalTimeoutMs) {
          resolvePortal(portal)
        }
        val waitedMs = (System.currentTimeMillis() - portalStartMs).coerceAtLeast(0L)
        if (hit == null && waitedMs >= perPortalTimeoutMs - 50L) {
          logPortalTimeout(portal, waitedMs)
        }
        if (hit != null && hit.url.isNotBlank()) {
          found = OneTapOutcome(portal = portal, item = hit, triedPortals = tried.toList())
          return@withTimeoutOrNull true
        }
      }
      false
    }

    val outcome = found ?: OneTapOutcome(
      portal = null,
      item = null,
      triedPortals = tried.toList(),
      timedOut = completed == null
    )
    if (!outcome.succeeded) {
      logPrepFail(title, outcome.triedPortals)
    }
    return outcome
  }
}
