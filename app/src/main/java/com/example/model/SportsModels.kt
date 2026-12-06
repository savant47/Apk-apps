package com.example.model

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable

/**
 * Separates general movies/series portals from sports match sources so sports sites
 * NEVER appear in movie/series search or portals, and vice-versa.
 */
enum class SourceType {
  GENERAL,
  SPORTS
}

/**
 * Defines whether a sports source provides playable stream servers or match scores/results only.
 * SCORES sources NEVER create streams or a play button.
 */
enum class SportsSourceRole(val id: String, val arabicBadge: String) {
  STREAMS("streams", "بث"),
  SCORES("scores", "نتائج");

  companion object {
    fun fromId(raw: String?): SportsSourceRole {
      return values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: STREAMS
    }
  }
}

enum class SportsAdapterType(
  val id: String,
  val displayLabel: String,
  val defaultRole: SportsSourceRole
) {
  YALLA_SHOOT("yalla_shoot", "Yalla Shoot", SportsSourceRole.STREAMS),
  EGY_LIVE("egy_live", "EgyLive", SportsSourceRole.STREAMS),
  LIVE_HD("live_hd", "LiveHD", SportsSourceRole.STREAMS),
  YACINE("yacine", "Yacine", SportsSourceRole.STREAMS),
  LIVESTV_HD("livestv_hd", "LivesTV HD", SportsSourceRole.STREAMS),
  YACINE_TV_PRO("yacine_tv_pro", "Yacine TV Pro", SportsSourceRole.STREAMS),
  KOORA_LIVE("koora_live", "KooraLive", SportsSourceRole.STREAMS),
  YALLAKORA("yallakora", "Yallakora", SportsSourceRole.SCORES),
  FILGOAL("filgoal", "FilGoal", SportsSourceRole.SCORES),
  ESPN("espn", "ESPN", SportsSourceRole.SCORES),
  GOAL("goal", "Goal", SportsSourceRole.SCORES),
  PROF_MATCH("prof_match", "Prof Match", SportsSourceRole.SCORES),
  GENERIC("generic", "مصدر رياضي مخصص", SportsSourceRole.STREAMS);

  companion object {
    fun fromId(raw: String?): SportsAdapterType {
      return values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: GENERIC
    }

    fun inferFromUrl(url: String): SportsAdapterType {
      val lower = url.lowercase()
      return when {
        lower.contains("yallakora") -> YALLAKORA
        lower.contains("filgoal") -> FILGOAL
        lower.contains("espn.com") -> ESPN
        lower.contains("livestvhd") -> LIVESTV_HD
        lower.contains("yacinetvpro") || lower.contains("yacinefootball") -> YACINE_TV_PRO
        lower.contains("kooralive") -> KOORA_LIVE
        lower.contains("yalla-shoot") || lower.contains("yallashoot") -> YALLA_SHOOT
        lower.contains("egylive") || lower.contains("egy-live") -> EGY_LIVE
        lower.contains("livehdkoratv") || lower.contains("livehdfutball") || lower.contains("livehd") -> LIVE_HD
        lower.contains("yacinews") || lower.contains("yacine") -> YACINE
        lower.contains("prof-match") || lower.contains("profmatch") -> PROF_MATCH
        lower.contains("goal.com") -> GOAL
        else -> GENERIC
      }
    }
  }
}

@Immutable
@Stable
data class SportsSourceConfig(
  val id: String,
  val name: String,
  val baseUrl: String,
  val enabled: Boolean = true,
  val adapterType: SportsAdapterType = SportsAdapterType.inferFromUrl(baseUrl),
  val sourceRole: SportsSourceRole = adapterType.defaultRole,
  val isExperimental: Boolean = adapterType == SportsAdapterType.YACINE,
  val sourceType: SourceType = SourceType.SPORTS
) {
  companion object {
    val DEFAULT_SPORTS_SOURCES: List<SportsSourceConfig> = listOf(
      // STREAMS Sources
      SportsSourceConfig(
        id = "sports_livestvhd",
        name = "LivesTV HD",
        baseUrl = "https://livestvhd.com/",
        enabled = true,
        adapterType = SportsAdapterType.LIVESTV_HD,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_yacine",
        name = "Yacine",
        baseUrl = "https://yacinews.com/",
        enabled = true,
        adapterType = SportsAdapterType.YACINE,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = true,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_yacine_tv_pro",
        name = "Yacine TV Pro",
        baseUrl = "https://yacinetvpro.site/",
        enabled = true,
        adapterType = SportsAdapterType.YACINE_TV_PRO,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_kooralive",
        name = "KooraLive",
        baseUrl = "https://kooralive.la/",
        enabled = true,
        adapterType = SportsAdapterType.KOORA_LIVE,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_yalla_shoot",
        name = "Yalla Shoot",
        baseUrl = "https://yalla-shoot.direct/",
        enabled = true,
        adapterType = SportsAdapterType.YALLA_SHOOT,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_livehd",
        name = "LiveHD",
        baseUrl = "https://livehdkoratv.live/",
        enabled = true,
        adapterType = SportsAdapterType.LIVE_HD,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_egylive",
        name = "EgyLive",
        baseUrl = "https://egylive.tv/",
        enabled = true,
        adapterType = SportsAdapterType.EGY_LIVE,
        sourceRole = SportsSourceRole.STREAMS,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      // Official SCORES Sources (Yallakora + FilGoal + ESPN + Goal)
      SportsSourceConfig(
        id = "sports_yallakora",
        name = "Yallakora",
        baseUrl = "https://www.yallakora.com/match-center",
        enabled = true,
        adapterType = SportsAdapterType.YALLAKORA,
        sourceRole = SportsSourceRole.SCORES,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_filgoal",
        name = "FilGoal",
        baseUrl = "https://www.filgoal.com/matches",
        enabled = true,
        adapterType = SportsAdapterType.FILGOAL,
        sourceRole = SportsSourceRole.SCORES,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_espn",
        name = "ESPN",
        baseUrl = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard",
        enabled = true,
        adapterType = SportsAdapterType.ESPN,
        sourceRole = SportsSourceRole.SCORES,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_goal",
        name = "Goal",
        baseUrl = "https://www.goal.com/ar",
        enabled = true,
        adapterType = SportsAdapterType.GOAL,
        sourceRole = SportsSourceRole.SCORES,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_prof_match",
        name = "Prof Match",
        baseUrl = "https://prof-match.com/",
        enabled = false,
        adapterType = SportsAdapterType.PROF_MATCH,
        sourceRole = SportsSourceRole.SCORES,
        isExperimental = false,
        sourceType = SourceType.SPORTS
      )
    )
  }
}

enum class MatchStatus {
  LIVE,
  UPCOMING,
  FINISHED,
  POSTPONED
}

/**
 * A single match record parsed from one sports source adapter.
 * Every optional field stays blank if the source HTML does not provide it (never invented).
 */
@Immutable
@Stable
data class SportsMatch(
  val id: String,
  val sourceId: String,
  val sourceName: String,
  val sourceRole: SportsSourceRole = SportsSourceRole.STREAMS,
  val adapterType: SportsAdapterType = SportsAdapterType.GENERIC,
  val matchUrl: String,
  val homeTeam: String,
  val awayTeam: String,
  val homeLogoUrl: String = "",
  val awayLogoUrl: String = "",
  val leagueName: String = "",
  val leagueLogoUrl: String = "",
  val kickoffEpochMs: Long = 0L,
  val kickoffTimeCairo24: String = "",
  val status: MatchStatus = MatchStatus.UPCOMING,
  val statusText: String = "",
  val liveMinute: String = "",
  val homeScore: Int? = null,
  val awayScore: Int? = null,
  val scoreSource: String = "",
  val channelName: String = "",
  val commentatorName: String = "",
  val stadiumName: String = ""
)

@Immutable
@Stable
data class MatchSourceRef(
  val sourceId: String,
  val sourceName: String,
  val sourceRole: SportsSourceRole = SportsSourceRole.STREAMS,
  val adapterType: SportsAdapterType = SportsAdapterType.GENERIC,
  val matchId: String,
  val matchUrl: String
)

/**
 * Deduplicated match merged across all enabled sports sources (STREAMS + SCORES).
 */
@Immutable
@Stable
data class MergedSportsMatch(
  val mergedKey: String,
  val homeTeam: String,
  val awayTeam: String,
  val homeLogoUrl: String = "",
  val awayLogoUrl: String = "",
  val leagueName: String = "",
  val leagueLogoUrl: String = "",
  val kickoffEpochMs: Long = 0L,
  val kickoffTimeCairo24: String = "",
  val status: MatchStatus = MatchStatus.UPCOMING,
  val statusText: String = "",
  val liveMinute: String = "",
  val homeScore: Int? = null,
  val awayScore: Int? = null,
  val scoreSource: String = "",
  val channelName: String = "",
  val commentatorName: String = "",
  val stadiumName: String = "",
  val sourceRefs: List<MatchSourceRef> = emptyList()
) {
  val hasStreams: Boolean = sourceRefs.any { it.sourceRole == SportsSourceRole.STREAMS }

  val streamSourceRefs: List<MatchSourceRef>
    get() = sourceRefs.filter { it.sourceRole == SportsSourceRole.STREAMS }
}

@Immutable
@Stable
data class MatchGoalEvent(
  val minute: String,
  val scorer: String,
  val teamSide: String = "" // "home", "away", or ""
)

@Immutable
@Stable
data class MatchLineup(
  val teamName: String,
  val formation: String = "",
  val players: List<String> = emptyList()
)

/**
 * Optional rich match details fetched from source detail pages.
 * Empty fields are hidden automatically in the UI.
 */
@Immutable
@Stable
data class SportsMatchDetails(
  val homeTeam: String,
  val awayTeam: String,
  val homeLogoUrl: String = "",
  val awayLogoUrl: String = "",
  val leagueName: String = "",
  val leagueLogoUrl: String = "",
  val matchDateTimeCairo: String = "",
  val status: MatchStatus = MatchStatus.UPCOMING,
  val statusText: String = "",
  val liveMinute: String = "",
  val homeScore: Int? = null,
  val awayScore: Int? = null,
  val scoreSource: String = "",
  val stadiumName: String = "",
  val channelName: String = "",
  val commentators: List<String> = emptyList(),
  val summaryText: String = "",
  val goals: List<MatchGoalEvent> = emptyList(),
  val lineups: List<MatchLineup> = emptyList()
)

@Immutable
@Stable
data class SportsStreamOption(
  val id: String,
  val sourceId: String,
  val sourceName: String,
  val serverName: String,
  val streamUrl: String,
  val refererUrl: String = "",
  val isDirectMedia: Boolean = false,
  val commentatorName: String = "",
  val languageCode: String = "", // "ar", "en", "fr", "es", or ""
  val languageLabel: String = "",
  val qualityHeight: Int = 0, // 0 = unknown/auto, else 240, 360, 480, 720, 1080...
  val qualityLabel: String = ""
)

@Immutable
@Stable
data class SourceFetchError(
  val sourceId: String,
  val sourceName: String,
  val url: String,
  val message: String,
  val isStale: Boolean = false
)

@Immutable
@Stable
data class MatchesFeedSnapshot(
  val liveMatches: List<MergedSportsMatch> = emptyList(),
  val todayMatches: List<MergedSportsMatch> = emptyList(),
  val finishedMatches: List<MergedSportsMatch> = emptyList(),
  val sourceErrors: List<SourceFetchError> = emptyList(),
  val fetchedAtMs: Long = 0L,
  val isPartial: Boolean = false,
  val loadedSourcesCount: Int = 0,
  val totalSourcesCount: Int = 0
) {
  // Memoized once per snapshot instance instead of reallocating a concatenated list on every access
  val allMatches: List<MergedSportsMatch> = buildList(liveMatches.size + todayMatches.size + finishedMatches.size) {
    addAll(liveMatches)
    addAll(todayMatches)
    addAll(finishedMatches)
  }
}

@Immutable
@Stable
data class MatchDetailsBundle(
  val details: SportsMatchDetails,
  val streams: List<SportsStreamOption>,
  val recommendedStreamId: String?,
  val sourceErrors: List<SourceFetchError> = emptyList()
)

@Immutable
@Stable
data class ResolvedSportsStream(
  val playbackUrl: String,
  val refererUrl: String,
  val isDirectMedia: Boolean,
  val headers: Map<String, String> = emptyMap()
)

@Immutable
@Stable
data class ActiveSportsPlayback(
  val matchTitle: String,
  val streamOption: SportsStreamOption,
  val playbackUrl: String,
  val refererUrl: String,
  val isDirectMedia: Boolean,
  val headers: Map<String, String> = emptyMap(),
  val allStreams: List<SportsStreamOption> = emptyList()
)
