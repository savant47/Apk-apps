package com.example.sports

import com.example.data.AppDiagnosticsLogger
import com.example.data.TvPreferencesRepository
import com.example.model.MatchDetailsBundle
import com.example.model.MatchStatus
import com.example.model.MatchesFeedSnapshot
import com.example.model.MergedSportsMatch
import com.example.model.ResolvedSportsStream
import com.example.model.SourceFetchError
import com.example.model.SourceType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsStreamOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

/**
 * Coordinates parallel fetching across all enabled SPORTS-only sources,
 * 60-second in-memory caching, isolated per-source error tracking,
 * cross-source match merging, details aggregation, and direct stream extraction.
 */
class SportsMatchesRepository(
  private val prefsRepository: TvPreferencesRepository
) {

  companion object {
    const val CACHE_TTL_MS = 60_000L
  }

  @Volatile
  private var cachedSnapshot: MatchesFeedSnapshot? = null

  @Volatile
  private var cachedSourcesSignature: String = ""

  fun invalidateCache() {
    cachedSnapshot = null
    cachedSourcesSignature = ""
  }

  /**
   * Returns merged live + today matches from all enabled sports sources.
   * Uses a 60-second in-memory cache unless [forceRefresh] is true or sports source configs changed.
   */
  suspend fun getMatchesFeed(forceRefresh: Boolean = false): MatchesFeedSnapshot = withContext(Dispatchers.IO) {
    val enabledSources = prefsRepository.getSportsSources()
      .filter { it.enabled && it.sourceType == SourceType.SPORTS && it.baseUrl.isNotBlank() }

    val signature = enabledSources.joinToString("|") { "${it.id}:${it.baseUrl}:${it.adapterType.id}" }
    val now = System.currentTimeMillis()
    val existing = cachedSnapshot
    if (!forceRefresh &&
      existing != null &&
      cachedSourcesSignature == signature &&
      (now - existing.fetchedAtMs) in 0 until CACHE_TTL_MS
    ) {
      return@withContext existing
    }

    if (enabledSources.isEmpty()) {
      val emptySnap = MatchesFeedSnapshot(fetchedAtMs = now)
      cachedSnapshot = emptySnap
      cachedSourcesSignature = signature
      return@withContext emptySnap
    }

    val perSourceResults = supervisorScope {
      enabledSources.map { srcConfig ->
        async {
          val adapter = SportsAdapterFactory.create(srcConfig)
          try {
            val matches = adapter.getTodayMatches()
            Result.success(srcConfig to matches)
          } catch (t: Throwable) {
            val err = SourceFetchError(
              sourceId = srcConfig.id,
              sourceName = srcConfig.name,
              url = srcConfig.baseUrl,
              message = "المصدر مش شغال"
            )
            AppDiagnosticsLogger.log(
              tag = "Matches",
              message = "Fetch failed for [${srcConfig.name}] (${srcConfig.baseUrl}): ${t.message}",
              isError = true
            )
            Result.failure<Pair<com.example.model.SportsSourceConfig, List<SportsMatch>>>(
              SourceErrorWrapper(err)
            )
          }
        }
      }.awaitAll()
    }

    val allRawMatches = mutableListOf<SportsMatch>()
    val errors = mutableListOf<SourceFetchError>()

    for (res in perSourceResults) {
      res.onSuccess { (_, matches) ->
        allRawMatches.addAll(matches)
      }.onFailure { throwable ->
        if (throwable is SourceErrorWrapper) {
          errors.add(throwable.error)
        }
      }
    }

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(allRawMatches)
    val liveList = merged.filter { it.status == MatchStatus.LIVE }
    val nonLiveList = merged.filter { it.status != MatchStatus.LIVE }

    val snapshot = MatchesFeedSnapshot(
      liveMatches = liveList,
      todayMatches = nonLiveList,
      sourceErrors = errors,
      fetchedAtMs = System.currentTimeMillis()
    )
    cachedSnapshot = snapshot
    cachedSourcesSignature = signature

    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "Fetched sports feed: sources=${enabledSources.size}, live=${liveList.size}, today=${nonLiveList.size}, errors=${errors.size}"
    )
    snapshot
  }

  /**
   * Loads real match details and streams from every source attached to [mergedMatch] in parallel.
   * Auto-selects the recommended stream using Arabic -> 480p (or remembered user preference).
   */
  suspend fun fetchMatchDetailsBundle(mergedMatch: MergedSportsMatch): MatchDetailsBundle = withContext(Dispatchers.IO) {
    val allSourcesById = prefsRepository.getSportsSources().associateBy { it.id }
    val errors = mutableListOf<SourceFetchError>()
    val fetchedDetails = mutableListOf<SportsMatchDetails>()
    val allStreams = mutableListOf<SportsStreamOption>()

    val tasks = supervisorScope {
      mergedMatch.sourceRefs.map { ref ->
        async {
          val cfg = allSourcesById[ref.sourceId] ?: return@async null
          val adapter = SportsAdapterFactory.create(cfg)
          try {
            val details = adapter.getMatchDetails(ref.matchUrl)
            val streams = adapter.getStreams(ref.matchUrl)
            Triple(cfg, details, streams)
          } catch (t: Throwable) {
            val err = SourceFetchError(
              sourceId = cfg.id,
              sourceName = cfg.name,
              url = ref.matchUrl,
              message = "المصدر مش شغال"
            )
            AppDiagnosticsLogger.log(
              tag = "Matches",
              message = "Match details failed for [${cfg.name}] (${ref.matchUrl}): ${t.message}",
              isError = true
            )
            synchronized(errors) { errors.add(err) }
            null
          }
        }
      }.awaitAll()
    }

    for (triple in tasks.filterNotNull()) {
      triple.second?.let { fetchedDetails.add(it) }
      allStreams.addAll(triple.third)
    }

    val mergedDetails = mergeMatchDetails(mergedMatch, fetchedDetails)
    val dedupedStreams = allStreams.distinctBy { "${it.sourceId}|${it.streamUrl}" }
    val preferredLang = prefsRepository.getPreferredSportsCommentatorLang()
    val preferredQuality = prefsRepository.getPreferredSportsQuality()
    val recommended = SportsMatchMergerAndSelector.selectBestStream(
      streams = dedupedStreams,
      preferredLanguage = preferredLang,
      preferredQualityHeight = preferredQuality
    )

    MatchDetailsBundle(
      details = mergedDetails,
      streams = dedupedStreams,
      recommendedStreamId = recommended?.id,
      sourceErrors = errors
    )
  }

  /**
   * Resolves a chosen stream option: extracts direct `.m3u8`/`.mp4` when possible (for NativeTvExoPlayer),
   * or returns the embed URL (for the hardened SportsEmbedWebViewPlayer).
   */
  suspend fun resolvePlayableStream(option: SportsStreamOption): ResolvedSportsStream {
    return SportsHtmlToolkit.extractDirectStreamFromEmbed(
      embedUrl = option.streamUrl,
      refererUrl = option.refererUrl,
      sourceName = option.sourceName
    )
  }

  private fun mergeMatchDetails(
    base: MergedSportsMatch,
    detailsList: List<SportsMatchDetails>
  ): SportsMatchDetails {
    val allCommentators = buildList {
      if (base.commentatorName.isNotBlank()) add(base.commentatorName)
      detailsList.flatMap { it.commentators }.forEach { c ->
        if (c.isNotBlank() && none { it.equals(c, ignoreCase = true) }) add(c)
      }
    }
    val bestGoals = detailsList.maxByOrNull { it.goals.size }?.goals.orEmpty()
    val bestLineups = detailsList.maxByOrNull { it.lineups.size }?.lineups.orEmpty()
    val dateTimeCairo = detailsList.firstOrNull { it.matchDateTimeCairo.isNotBlank() }?.matchDateTimeCairo
      ?: if (base.kickoffEpochMs > 0L) SportsHtmlToolkit.formatCairoDateTime24(base.kickoffEpochMs)
      else base.kickoffTimeCairo24

    return SportsMatchDetails(
      homeTeam = base.homeTeam,
      awayTeam = base.awayTeam,
      homeLogoUrl = base.homeLogoUrl.ifBlank { detailsList.firstOrNull { it.homeLogoUrl.isNotBlank() }?.homeLogoUrl.orEmpty() },
      awayLogoUrl = base.awayLogoUrl.ifBlank { detailsList.firstOrNull { it.awayLogoUrl.isNotBlank() }?.awayLogoUrl.orEmpty() },
      leagueName = base.leagueName.ifBlank { detailsList.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty() },
      leagueLogoUrl = base.leagueLogoUrl.ifBlank { detailsList.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty() },
      matchDateTimeCairo = dateTimeCairo,
      status = detailsList.firstOrNull { it.status == MatchStatus.LIVE }?.status ?: base.status,
      liveMinute = detailsList.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute ?: base.liveMinute,
      scoreHome = detailsList.firstOrNull { it.scoreHome.isNotBlank() }?.scoreHome ?: base.scoreHome,
      scoreAway = detailsList.firstOrNull { it.scoreAway.isNotBlank() }?.scoreAway ?: base.scoreAway,
      stadiumName = base.stadiumName.ifBlank { detailsList.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty() },
      channelName = base.channelName.ifBlank { detailsList.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty() },
      commentators = allCommentators,
      goals = bestGoals,
      lineups = bestLineups
    )
  }

  private class SourceErrorWrapper(val error: SourceFetchError) : Exception(error.message)
}
