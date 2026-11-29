package com.example.model

/**
 * Separates general movies/series portals from sports match sources so sports sites
 * NEVER appear in movie/series search or portals, and vice-versa.
 */
enum class SourceType {
  GENERAL,
  SPORTS
}

enum class SportsAdapterType(val id: String, val displayLabel: String) {
  YALLA_SHOOT("yalla_shoot", "Yalla Shoot"),
  PROF_MATCH("prof_match", "Prof Match"),
  EGY_LIVE("egy_live", "EgyLive"),
  GENERIC("generic", "مصدر رياضي مخصص");

  companion object {
    fun fromId(raw: String?): SportsAdapterType {
      return values().firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: GENERIC
    }

    fun inferFromUrl(url: String): SportsAdapterType {
      val lower = url.lowercase()
      return when {
        lower.contains("yalla-shoot") || lower.contains("yallashoot") -> YALLA_SHOOT
        lower.contains("prof-match") || lower.contains("profmatch") -> PROF_MATCH
        lower.contains("egylive") || lower.contains("egy-live") -> EGY_LIVE
        else -> GENERIC
      }
    }
  }
}

data class SportsSourceConfig(
  val id: String,
  val name: String,
  val baseUrl: String,
  val enabled: Boolean = true,
  val adapterType: SportsAdapterType = SportsAdapterType.inferFromUrl(baseUrl),
  val sourceType: SourceType = SourceType.SPORTS
) {
  companion object {
    val DEFAULT_SPORTS_SOURCES: List<SportsSourceConfig> = listOf(
      SportsSourceConfig(
        id = "sports_yalla_shoot",
        name = "Yalla Shoot",
        baseUrl = "https://yalla-shoot.direct/",
        enabled = true,
        adapterType = SportsAdapterType.YALLA_SHOOT,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_prof_match",
        name = "Prof Match",
        baseUrl = "https://prof-match.com/",
        enabled = true,
        adapterType = SportsAdapterType.PROF_MATCH,
        sourceType = SourceType.SPORTS
      ),
      SportsSourceConfig(
        id = "sports_egylive",
        name = "EgyLive",
        baseUrl = "https://egylive.tv/",
        enabled = true,
        adapterType = SportsAdapterType.EGY_LIVE,
        sourceType = SourceType.SPORTS
      )
    )
  }
}

enum class MatchStatus {
  LIVE,
  UPCOMING,
  FINISHED
}

/**
 * A single match record parsed from one sports source adapter.
 * Every optional field stays blank/null if the source HTML does not provide it (never invented).
 */
data class SportsMatch(
  val id: String,
  val sourceId: String,
  val sourceName: String,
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
  val liveMinute: String = "",
  val scoreHome: String = "",
  val scoreAway: String = "",
  val channelName: String = "",
  val commentatorName: String = "",
  val stadiumName: String = ""
)

data class MatchSourceRef(
  val sourceId: String,
  val sourceName: String,
  val matchId: String,
  val matchUrl: String
)

/**
 * Deduplicated match merged across all enabled sports sources.
 */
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
  val liveMinute: String = "",
  val scoreHome: String = "",
  val scoreAway: String = "",
  val channelName: String = "",
  val commentatorName: String = "",
  val stadiumName: String = "",
  val sourceRefs: List<MatchSourceRef> = emptyList()
)

data class MatchGoalEvent(
  val minute: String,
  val scorer: String,
  val teamSide: String = "" // "home", "away", or ""
)

data class MatchLineup(
  val teamName: String,
  val formation: String = "",
  val players: List<String> = emptyList()
)

/**
 * Optional rich match details fetched from source detail pages.
 * Empty/null fields are hidden automatically in the UI.
 */
data class SportsMatchDetails(
  val homeTeam: String,
  val awayTeam: String,
  val homeLogoUrl: String = "",
  val awayLogoUrl: String = "",
  val leagueName: String = "",
  val leagueLogoUrl: String = "",
  val matchDateTimeCairo: String = "",
  val status: MatchStatus = MatchStatus.UPCOMING,
  val liveMinute: String = "",
  val scoreHome: String = "",
  val scoreAway: String = "",
  val stadiumName: String = "",
  val channelName: String = "",
  val commentators: List<String> = emptyList(),
  val goals: List<MatchGoalEvent> = emptyList(),
  val lineups: List<MatchLineup> = emptyList()
)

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

data class SourceFetchError(
  val sourceId: String,
  val sourceName: String,
  val url: String,
  val message: String
)

data class MatchesFeedSnapshot(
  val liveMatches: List<MergedSportsMatch> = emptyList(),
  val todayMatches: List<MergedSportsMatch> = emptyList(),
  val sourceErrors: List<SourceFetchError> = emptyList(),
  val fetchedAtMs: Long = 0L
) {
  val allMatches: List<MergedSportsMatch>
    get() = liveMatches + todayMatches
}

data class MatchDetailsBundle(
  val details: SportsMatchDetails,
  val streams: List<SportsStreamOption>,
  val recommendedStreamId: String?,
  val sourceErrors: List<SourceFetchError> = emptyList()
)

data class ResolvedSportsStream(
  val playbackUrl: String,
  val refererUrl: String,
  val isDirectMedia: Boolean,
  val headers: Map<String, String> = emptyMap()
)

data class ActiveSportsPlayback(
  val matchTitle: String,
  val streamOption: SportsStreamOption,
  val playbackUrl: String,
  val refererUrl: String,
  val isDirectMedia: Boolean,
  val headers: Map<String, String> = emptyMap(),
  val allStreams: List<SportsStreamOption> = emptyList()
)
