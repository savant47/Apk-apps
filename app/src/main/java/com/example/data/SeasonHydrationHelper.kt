package com.example.data

import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.StreamingPortal
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure cross-season next-episode resolution result.
 */
data class CrossSeasonNextTarget(
  val episode: ScrapedEpisodeItem,
  val isCrossSeason: Boolean,
  val fromSeason: Int,
  val fromEpisode: Int
)

/**
 * Session-scoped in-memory cache and pure helpers for:
 * 1) Full-season hydration across TopCinema, Akwam, and EgyBest (0ms impact on FIRST_FRAME_MS).
 * 2) Pure cross-season next-episode target resolution (e.g., S05E10 -> S06E01).
 */
object SeasonHydrationHelper {

  private val topCinemaCache = ConcurrentHashMap<String, List<ScrapedSeasonItem>>()
  private val akwamCache = ConcurrentHashMap<String, List<ScrapedSeasonItem>>()
  private val egyBestCache = ConcurrentHashMap<String, List<ScrapedSeasonItem>>()

  fun getTopCinemaCached(parentSeriesUrl: String): List<ScrapedSeasonItem>? =
    topCinemaCache[canonicalKey(parentSeriesUrl)]

  fun putTopCinemaCached(parentSeriesUrl: String, seasons: List<ScrapedSeasonItem>) {
    val key = canonicalKey(parentSeriesUrl)
    if (key.isNotBlank() && seasons.isNotEmpty()) {
      topCinemaCache[key] = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber }
    }
  }

  fun getAkwamCached(normalizedTitle: String): List<ScrapedSeasonItem>? =
    akwamCache[normalizedTitle.trim().lowercase()]

  fun putAkwamCached(normalizedTitle: String, seasons: List<ScrapedSeasonItem>) {
    val key = normalizedTitle.trim().lowercase()
    if (key.isNotBlank() && seasons.isNotEmpty()) {
      akwamCache[key] = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber }
    }
  }

  fun getEgyBestCached(normalizedTitle: String): List<ScrapedSeasonItem>? =
    egyBestCache[normalizedTitle.trim().lowercase()]

  fun putEgyBestCached(normalizedTitle: String, seasons: List<ScrapedSeasonItem>) {
    val key = normalizedTitle.trim().lowercase()
    if (key.isNotBlank() && seasons.isNotEmpty()) {
      egyBestCache[key] = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber }
    }
  }

  fun canonicalKey(url: String): String =
    url.trim().trimEnd('/').lowercase()

  /**
   * Merges [existing] and [discovered] seasons, deduplicating by [ScrapedSeasonItem.seasonNumber]
   * and sorting ascending. Existing valid URLs win when they already represent an overview/series page.
   */
  fun mergeSeasons(
    existing: List<ScrapedSeasonItem>,
    discovered: List<ScrapedSeasonItem>,
    activeSeasonNumber: Int,
    activePageUrl: String
  ): List<ScrapedSeasonItem> {
    val byNum = LinkedHashMap<Int, ScrapedSeasonItem>()
    for (s in existing) {
      if (s.seasonNumber > 0 && s.url.isNotBlank()) {
        byNum[s.seasonNumber] = s
      }
    }
    for (s in discovered) {
      if (s.seasonNumber <= 0 || s.url.isBlank()) continue
      val prev = byNum[s.seasonNumber]
      if (prev == null) {
        byNum[s.seasonNumber] = s
      } else {
        val prevIsOverview = isOverviewUrl(prev.url)
        val newIsOverview = isOverviewUrl(s.url)
        if (!prevIsOverview && newIsOverview) {
          byNum[s.seasonNumber] = s
        }
      }
    }
    if (activeSeasonNumber > 0 && activePageUrl.isNotBlank() && !byNum.containsKey(activeSeasonNumber)) {
      byNum[activeSeasonNumber] = ScrapedSeasonItem(
        seasonNumber = activeSeasonNumber,
        title = "الموسم $activeSeasonNumber",
        url = activePageUrl
      )
    }
    return byNum.values.sortedBy { it.seasonNumber }
  }

  private fun isOverviewUrl(url: String): Boolean {
    val l = url.lowercase()
    return l.contains("/series/") || l.contains("/season/") || l.contains("/anime/")
  }

  /**
   * Extracts a season number (1..40) from Arabic/English text or URL (including Arabic ordinals الأول..العاشر).
   */
  fun extractSeasonNumber(text: String, url: String = ""): Int? {
    val decodedUrl = try {
      if (url.isNotBlank()) URLDecoder.decode(url, "UTF-8") else ""
    } catch (_: Throwable) {
      url
    }
    val combined = "$text $decodedUrl".replace('-', ' ').replace('_', ' ')
    SearchAndSubtitlesService.parseArabicOrdinalSeason(combined)?.let { return it }
    val numArabic = Regex("""(?:الموسم|موسم|الجزء|جزء)\s*0*(\d{1,2})(?!\d)""")
      .find(combined)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (numArabic != null && numArabic in 1..40) return numArabic
    val numEn = Regex("""\b(?:season|s)\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
      .find(combined)?.groupValues?.getOrNull(1)?.toIntOrNull()
    if (numEn != null && numEn in 1..40) return numEn
    return null
  }

  /**
   * Pure resolver for the next episode target, supporting cross-season transitions (`S05E10 -> S06E01`).
   *
   * Rules:
   * 1. First look for `currentEpisode + 1` (or lowest episode > currentEpisode) inside `currentSeasonEpisodes`.
   * 2. If at the end of the current season, check `seasons` for `seasonNumber == currentSeason + 1`
   *    (or next higher season in sorted ascending order with a valid non-blank URL).
   * 3. Returns `null` when on the final episode of the final season.
   */
  fun resolveCrossSeasonNextTarget(
    currentSeason: Int,
    currentEpisode: Int,
    currentSeasonEpisodes: List<ScrapedEpisodeItem>,
    seasons: List<ScrapedSeasonItem>
  ): CrossSeasonNextTarget? {
    val safeSeason = currentSeason.coerceAtLeast(1)
    val sortedEps = currentSeasonEpisodes
      .filter { it.episodeNumber > 0 && it.url.isNotBlank() }
      .sortedBy { it.episodeNumber }

    if (currentEpisode > 0 && sortedEps.isNotEmpty()) {
      val exactNext = sortedEps.firstOrNull { it.episodeNumber == currentEpisode + 1 }
      if (exactNext != null) {
        return CrossSeasonNextTarget(
          episode = exactNext.copy(seasonNumber = if (exactNext.seasonNumber > 0) exactNext.seasonNumber else safeSeason),
          isCrossSeason = false,
          fromSeason = safeSeason,
          fromEpisode = currentEpisode
        )
      }
      val nextHigher = sortedEps.firstOrNull { it.episodeNumber > currentEpisode }
      if (nextHigher != null) {
        return CrossSeasonNextTarget(
          episode = nextHigher.copy(seasonNumber = if (nextHigher.seasonNumber > 0) nextHigher.seasonNumber else safeSeason),
          isCrossSeason = false,
          fromSeason = safeSeason,
          fromEpisode = currentEpisode
        )
      }
    }

    val maxEpInSeason = sortedEps.maxOfOrNull { it.episodeNumber }
    val isAtEndOfCurrentSeason = maxEpInSeason == null || (currentEpisode > 0 && currentEpisode >= maxEpInSeason)
    if (!isAtEndOfCurrentSeason || seasons.isEmpty()) return null

    val sortedSeasons = seasons
      .filter { it.seasonNumber > safeSeason && it.url.isNotBlank() }
      .sortedBy { it.seasonNumber }

    val nextSeason = sortedSeasons.firstOrNull { it.seasonNumber == safeSeason + 1 }
      ?: sortedSeasons.firstOrNull()
      ?: return null

    val sPad = nextSeason.seasonNumber.toString().padStart(2, '0')
    return CrossSeasonNextTarget(
      episode = ScrapedEpisodeItem(
        episodeNumber = 1,
        title = "S${sPad}E01",
        url = nextSeason.url,
        seasonNumber = nextSeason.seasonNumber
      ),
      isCrossSeason = true,
      fromSeason = safeSeason,
      fromEpisode = currentEpisode.coerceAtLeast(1)
    )
  }

  /**
   * Formats the standard diagnostic log line required for all 3 portals.
   */
  fun logHydrated(portal: StreamingPortal, before: Int, after: Int, source: String) {
    AppDiagnosticsLogger.log(
      "SEASONS_HYDRATE",
      "[SEASONS_HYDRATE] portal=${portal.id} before=$before after=$after source=$source"
    )
  }
}
