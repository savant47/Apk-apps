package com.example.sports

import com.example.model.MatchSourceRef
import com.example.model.MatchStatus
import com.example.model.MergedSportsMatch
import com.example.model.SportsMatch
import com.example.model.SportsStreamOption
import kotlin.math.abs

/**
 * Pure, unit-testable engine for:
 * 1. Normalizing Arabic/English club & national team names.
 * 2. Merging identical matches across multiple sports sources into one card
 *    while preserving all source references & streams underneath.
 * 3. Sorting (LIVE first, then kickoff time ascending) and grouping by league/competition.
 * 4. Auto-selecting the optimal stream: Arabic commentary first (or remembered language),
 *    then quality closest to 480p (or remembered quality): exact -> nearest lower -> nearest higher.
 */
object SportsMatchMergerAndSelector {

  private const val MERGE_KICKOFF_WINDOW_MS = 45L * 60L * 1000L // 45-minute tolerance across sites

  /**
   * Normalizes Arabic and English team names so "الأهلي" == "الاهلى" == "نادي الأهلي"
   * and "Real Madrid FC" == "real madrid".
   */
  fun normalizeTeamName(raw: String): String {
    if (raw.isBlank()) return ""
    var s = SportsHtmlToolkit.toWesternDigits(raw).lowercase()
      // Strip Arabic diacritics & tatweel
      .replace(Regex("[\u064B-\u065F\u0670\u0640]"), "")
      // Normalize Arabic letter forms
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace('ؤ', 'و')
      .replace('ئ', 'ي')
      // Strip common club prefixes/suffixes
      .replace(Regex("(?:^|\\s)(?:نادي|فريق|منتخب|fc|sc|cf|ac|afc|club)(?=\\s|$)"), " ")
      // Strip punctuation
      .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

    // Remove leading Arabic definite article "ال" on the first word for looser matching
    if (s.startsWith("ال") && s.length > 4) {
      s = s.removePrefix("ال")
    }
    return s.trim()
  }

  /**
   * Builds a direction-agnostic pair key so Team A vs Team B and Team B vs Team A merge cleanly.
   */
  fun buildTeamPairKey(homeTeam: String, awayTeam: String): String {
    val a = normalizeTeamName(homeTeam)
    val b = normalizeTeamName(awayTeam)
    if (a.isBlank() || b.isBlank()) return ""
    return if (a <= b) "$a|$b" else "$b|$a"
  }

  /**
   * Merges raw matches from multiple sports sources into deduplicated [MergedSportsMatch] cards,
   * then sorts LIVE matches first, followed by kickoff time ascending.
   */
  fun mergeAndSortMatches(rawMatches: List<SportsMatch>): List<MergedSportsMatch> {
    if (rawMatches.isEmpty()) return emptyList()

    val buckets = mutableListOf<MutableList<SportsMatch>>()

    for (match in rawMatches) {
      val pairKey = buildTeamPairKey(match.homeTeam, match.awayTeam)
      if (pairKey.isBlank()) continue

      val targetBucket = buckets.firstOrNull { existing ->
        val rep = existing.first()
        val repPairKey = buildTeamPairKey(rep.homeTeam, rep.awayTeam)
        if (repPairKey != pairKey) return@firstOrNull false

        // If both have kickoff timestamps, ensure they fall within the same kickoff window
        if (rep.kickoffEpochMs > 0L && match.kickoffEpochMs > 0L) {
          abs(rep.kickoffEpochMs - match.kickoffEpochMs) <= MERGE_KICKOFF_WINDOW_MS
        } else {
          true
        }
      }

      if (targetBucket != null) {
        targetBucket.add(match)
      } else {
        buckets.add(mutableListOf(match))
      }
    }

    return buckets.map { group -> mergeBucket(group) }
      .sortedWith(
        compareBy<MergedSportsMatch>(
          { statusSortRank(it.status) },
          { if (it.kickoffEpochMs > 0L) it.kickoffEpochMs else Long.MAX_VALUE },
          { it.kickoffTimeCairo24.ifBlank { "99:99" } },
          { it.homeTeam }
        )
      )
  }

  private fun statusSortRank(status: MatchStatus): Int = when (status) {
    MatchStatus.LIVE -> 0
    MatchStatus.UPCOMING -> 1
    MatchStatus.FINISHED -> 2
  }

  private fun mergeBucket(group: List<SportsMatch>): MergedSportsMatch {
    val primary = group.first()
    val resolvedStatus = when {
      group.any { it.status == MatchStatus.LIVE } -> MatchStatus.LIVE
      group.any { it.status == MatchStatus.FINISHED } -> MatchStatus.FINISHED
      else -> MatchStatus.UPCOMING
    }

    val bestMinute = group.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute.orEmpty()
    val bestScoreMatch = group.firstOrNull { it.scoreHome.isNotBlank() && it.scoreAway.isNotBlank() }
    val bestEpoch = group.firstOrNull { it.kickoffEpochMs > 0L }?.kickoffEpochMs ?: 0L
    val bestTimeCairo = group.firstOrNull { it.kickoffTimeCairo24.isNotBlank() }?.kickoffTimeCairo24
      ?: if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoTime24(bestEpoch) else ""

    val sourceRefs = group
      .distinctBy { "${it.sourceId}|${it.matchUrl}" }
      .map {
        MatchSourceRef(
          sourceId = it.sourceId,
          sourceName = it.sourceName,
          matchId = it.id,
          matchUrl = it.matchUrl
        )
      }

    val pairKey = buildTeamPairKey(primary.homeTeam, primary.awayTeam)
    val mergedKey = if (bestEpoch > 0L) "${pairKey}_${bestEpoch / (60 * 60 * 1000L)}" else pairKey

    return MergedSportsMatch(
      mergedKey = mergedKey,
      homeTeam = primary.homeTeam,
      awayTeam = primary.awayTeam,
      homeLogoUrl = group.firstOrNull { it.homeLogoUrl.isNotBlank() }?.homeLogoUrl.orEmpty(),
      awayLogoUrl = group.firstOrNull { it.awayLogoUrl.isNotBlank() }?.awayLogoUrl.orEmpty(),
      leagueName = group.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty(),
      leagueLogoUrl = group.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty(),
      kickoffEpochMs = bestEpoch,
      kickoffTimeCairo24 = bestTimeCairo,
      status = resolvedStatus,
      liveMinute = bestMinute,
      scoreHome = bestScoreMatch?.scoreHome.orEmpty(),
      scoreAway = bestScoreMatch?.scoreAway.orEmpty(),
      channelName = group.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty(),
      commentatorName = group.firstOrNull { it.commentatorName.isNotBlank() }?.commentatorName.orEmpty(),
      stadiumName = group.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty(),
      sourceRefs = sourceRefs
    )
  }

  /**
   * Groups matches by competition/league name while preserving live-first & kickoff order inside each group.
   */
  fun groupByLeague(matches: List<MergedSportsMatch>): List<Pair<String, List<MergedSportsMatch>>> {
    if (matches.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<MergedSportsMatch>>()
    for (match in matches) {
      val league = match.leagueName.ifBlank { "بطولات ومباريات أخرى" }
      grouped.getOrPut(league) { mutableListOf() }.add(match)
    }
    return grouped.entries.map { it.key to it.value }
  }

  /**
   * Selects the best default stream strictly following the user's rules:
   * 1. Preferred commentary language first (default: Arabic `"ar"`, or user's last chosen language).
   *    If no stream matches the preferred language, falls back to Arabic, then all streams.
   * 2. Quality closest to [preferredQualityHeight] (default: `480`):
   *    - Exact match (e.g., 480p) wins immediately.
   *    - Otherwise prefer the **nearest LOWER** quality (e.g., 360p before 720p).
   *    - Otherwise pick the **nearest HIGHER** quality (e.g., 720p before 1080p).
   *    - Unknown/auto quality (0) is selected only if no numeric quality exists in the candidate pool.
   * 3. Tie-breaker: direct media stream (`m3u8`/`mp4`) over embed iframe for smoother playback in NativeTvExoPlayer.
   */
  fun selectBestStream(
    streams: List<SportsStreamOption>,
    preferredLanguage: String = "ar",
    preferredQualityHeight: Int = 480
  ): SportsStreamOption? {
    if (streams.isEmpty()) return null
    val targetLang = preferredLanguage.trim().lowercase().ifBlank { "ar" }
    val targetQuality = preferredQualityHeight.coerceAtLeast(144)

    // Step 1: Filter by commentary language preference
    val langPool = streams.filter { it.languageCode.equals(targetLang, ignoreCase = true) }
      .ifEmpty {
        if (targetLang != "ar") {
          streams.filter { it.languageCode.equals("ar", ignoreCase = true) }
        } else emptyList()
      }
      .ifEmpty { streams }

    // Step 2: Quality preference: exact -> nearest lower -> nearest higher -> unknown
    val exactMatches = langPool.filter { it.qualityHeight == targetQuality }
    if (exactMatches.isNotEmpty()) {
      return exactMatches.sortedByDescending { it.isDirectMedia }.first()
    }

    val lowerMatches = langPool.filter { it.qualityHeight in 1 until targetQuality }
    if (lowerMatches.isNotEmpty()) {
      return lowerMatches.sortedWith(
        compareBy<SportsStreamOption> { targetQuality - it.qualityHeight }
          .thenByDescending { it.isDirectMedia }
      ).first()
    }

    val higherMatches = langPool.filter { it.qualityHeight > targetQuality }
    if (higherMatches.isNotEmpty()) {
      return higherMatches.sortedWith(
        compareBy<SportsStreamOption> { it.qualityHeight - targetQuality }
          .thenByDescending { it.isDirectMedia }
      ).first()
    }

    // No explicit numeric quality tags available -> prefer direct media first
    return langPool.sortedByDescending { it.isDirectMedia }.first()
  }
}
