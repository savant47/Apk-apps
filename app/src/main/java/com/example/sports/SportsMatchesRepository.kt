package com.example.sports

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.example.data.AppDiagnosticsLogger
import com.example.data.TvPreferencesRepository
import com.example.model.MatchDetailsBundle
import com.example.model.MatchStatus
import com.example.model.MatchesFeedSnapshot
import com.example.model.MergedSportsMatch
import com.example.model.ResolvedSportsStream
import com.example.model.SourceFetchError
import com.example.model.SourceType
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsSourceRole
import com.example.model.SportsStreamOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates parallel fetching across all enabled SPORTS-only sources (STREAMS + SCORES):
 * - Progressive emission via [onPartialUpdate]: fast sources (Goal, Prof Match, LiveHD, Yalla Shoot)
 *   render immediately in 1-2s without waiting for slow/failing sources (EgyLive timeout or Yacine WebView).
 * - Concurrency cap: 3 on low-RAM devices (e.g., Android 7 / 1 GB RAM), 6 on normal devices.
 * - Fresh in-memory feed cache: 60 seconds.
 * - Per-source stale cache up to 10 minutes: if a source times out or fails, its last good matches
 *   stay visible with a compact `"اسم المصدر: بيانات قديمة"` warning instead of dropping matches.
 * - Backfills missing finished match scores from Goal `/ar/live-scores` and Prof Match `prof_day=-1`
 *   by normalized team name match when a finished match has no score from a SCORES source.
 * - Always rethrows [CancellationException] so composition/lifecycle cancellation is NEVER logged
 *   or displayed as a source failure.
 * - Strictly enforces that SCORES sources NEVER produce streams or play buttons.
 */
class SportsMatchesRepository(
  private val prefsRepository: TvPreferencesRepository,
  private val appContext: Context? = null,
  private val adapterFactory: (SportsSourceConfig) -> SportsSourceAdapter = { cfg ->
    SportsAdapterFactory.create(cfg, appContext)
  },
  private val clockMs: () -> Long = { System.currentTimeMillis() },
  private val sourcesProvider: () -> List<SportsSourceConfig> = { prefsRepository.getSportsSources() },
  private val lowRamOverride: Boolean? = null,
  private val finishedScoreBackfillFetcher: (suspend (List<SportsSourceConfig>) -> List<SportsMatch>)? = null
) {

  companion object {
    const val CACHE_TTL_MS = 60_000L
    const val STALE_CACHE_TTL_MS = 10L * 60L * 1000L // 10 minutes per-source stale retention
    const val LOW_RAM_CONCURRENCY = 3
    const val NORMAL_CONCURRENCY = 6
  }

  private data class CachedSourceEntry(
    val matches: List<SportsMatch>,
    val fetchedAtMs: Long
  )

  private val perSourceCache = ConcurrentHashMap<String, CachedSourceEntry>()

  @Volatile
  private var cachedSnapshot: MatchesFeedSnapshot? = null

  @Volatile
  private var cachedSourcesSignature: String = ""

  /**
   * Invalidates the 60s fresh snapshot cache (for manual refresh or settings changes).
   * Keeps per-source stale cache entries intact unless [clearStaleCache] is true.
   */
  fun invalidateCache(clearStaleCache: Boolean = false) {
    cachedSnapshot = null
    cachedSourcesSignature = ""
    if (clearStaleCache) {
      perSourceCache.clear()
    }
  }

  fun isLowRamDevice(): Boolean {
    lowRamOverride?.let { return it }
    if (prefsRepository.isLightweightModeEnabled()) return true
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1) return true
    val ctx = appContext ?: return false
    return try {
      val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      am?.isLowRamDevice == true
    } catch (_: Throwable) {
      false
    }
  }

  fun maxParallelSources(): Int = if (isLowRamDevice()) LOW_RAM_CONCURRENCY else NORMAL_CONCURRENCY

  /**
   * Orders sources so fast HTTP sources run first under low-RAM concurrency limits,
   * while slower WebView/flaky sources run after without blocking initial UI rendering.
   */
  private fun fetchPriorityRank(cfg: SportsSourceConfig): Int = when (cfg.adapterType) {
    SportsAdapterType.YALLA_SHOOT -> 0
    SportsAdapterType.LIVE_HD -> 1
    SportsAdapterType.PROF_MATCH -> 2
    SportsAdapterType.GOAL -> 3
    SportsAdapterType.GENERIC -> 4
    SportsAdapterType.EGY_LIVE -> 5
    SportsAdapterType.YACINE -> 6
  }

  /**
   * Fetches live, today, and finished matches across all enabled SPORTS sources in parallel
   * with a concurrency cap (3 on low-RAM, 6 on normal devices), emitting progressive partial
   * snapshots via [onPartialUpdate] as each source finishes so the screen loads in 1-2 seconds.
   */
  suspend fun getMatchesFeed(
    forceRefresh: Boolean = false,
    onPartialUpdate: ((MatchesFeedSnapshot) -> Unit)? = null
  ): MatchesFeedSnapshot = withContext(Dispatchers.IO) {
    val enabledSources = sourcesProvider()
      .filter { it.enabled && it.sourceType == SourceType.SPORTS && it.baseUrl.isNotBlank() }
      .sortedBy { fetchPriorityRank(it) }

    val signature = enabledSources.joinToString("|") {
      "${it.id}:${it.baseUrl}:${it.adapterType.id}:${it.sourceRole.id}"
    }
    val now = clockMs()
    val existing = cachedSnapshot
    if (!forceRefresh &&
      existing != null &&
      !existing.isPartial &&
      cachedSourcesSignature == signature &&
      (now - existing.fetchedAtMs) in 0 until CACHE_TTL_MS
    ) {
      return@withContext existing
    }

    if (enabledSources.isEmpty()) {
      val emptySnap = MatchesFeedSnapshot(fetchedAtMs = now, isPartial = false, loadedSourcesCount = 0, totalSourcesCount = 0)
      cachedSnapshot = emptySnap
      cachedSourcesSignature = signature
      return@withContext emptySnap
    }

    val semaphore = Semaphore(permits = maxParallelSources())
    val totalSources = enabledSources.size
    val lock = Any()
    val completedMatchesBySource = LinkedHashMap<String, List<SportsMatch>>()
    val completedErrors = mutableListOf<SourceFetchError>()
    var completedCount = 0

    // Pre-populate any valid cached source matches so a refresh never blanks out existing matches
    for (src in enabledSources) {
      val cached = perSourceCache[src.id]
      if (cached != null && (now - cached.fetchedAtMs) in 0..STALE_CACHE_TTL_MS && cached.matches.isNotEmpty()) {
        completedMatchesBySource[src.id] = cached.matches
      }
    }

    fun collectRawMatches(): MutableList<SportsMatch> {
      val list = mutableListOf<SportsMatch>()
      synchronized(lock) {
        completedMatchesBySource.values.forEach { list.addAll(it) }
      }
      return list
    }

    fun buildSnapshotFromRaw(
      rawMatches: List<SportsMatch>,
      isFinal: Boolean
    ): MatchesFeedSnapshot {
      val snapshotErrors: List<SourceFetchError>
      val done: Int
      synchronized(lock) {
        snapshotErrors = completedErrors.toList()
        done = completedCount
      }
      val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(rawMatches)
      return MatchesFeedSnapshot(
        liveMatches = merged.filter { it.status == MatchStatus.LIVE },
        todayMatches = merged.filter { it.status == MatchStatus.UPCOMING || it.status == MatchStatus.POSTPONED },
        finishedMatches = merged.filter { it.status == MatchStatus.FINISHED },
        sourceErrors = snapshotErrors,
        fetchedAtMs = clockMs(),
        isPartial = !isFinal && done < totalSources,
        loadedSourcesCount = done,
        totalSourcesCount = totalSources
      )
    }

    supervisorScope {
      enabledSources.map { srcConfig ->
        async {
          semaphore.withPermit {
            val adapter = adapterFactory(srcConfig)
            try {
              val matches = adapter.getTodayMatches()
              val fetchedAt = clockMs()
              if (matches.isNotEmpty() || !perSourceCache.containsKey(srcConfig.id)) {
                perSourceCache[srcConfig.id] = CachedSourceEntry(matches = matches, fetchedAtMs = fetchedAt)
              }
              synchronized(lock) {
                completedMatchesBySource[srcConfig.id] = matches
                completedCount++
              }
            } catch (ce: CancellationException) {
              // NEVER report coroutine cancellation as a source failure
              throw ce
            } catch (t: Throwable) {
              val failTime = clockMs()
              val staleEntry = perSourceCache[srcConfig.id]
              val staleAgeMs = if (staleEntry != null) failTime - staleEntry.fetchedAtMs else Long.MAX_VALUE
              if (staleEntry != null && staleAgeMs in 0..STALE_CACHE_TTL_MS && staleEntry.matches.isNotEmpty()) {
                val warn = SourceFetchError(
                  sourceId = srcConfig.id,
                  sourceName = srcConfig.name,
                  url = srcConfig.baseUrl,
                  message = "بيانات قديمة",
                  isStale = true
                )
                AppDiagnosticsLogger.log(
                  tag = "Matches",
                  message = "[${srcConfig.name}] Fetch failed (${t.message}) -> serving ${staleEntry.matches.size} stale cached matches (age=${staleAgeMs / 1000}s)",
                  isError = false
                )
                synchronized(lock) {
                  completedMatchesBySource[srcConfig.id] = staleEntry.matches
                  completedErrors.add(warn)
                  completedCount++
                }
              } else {
                val err = SourceFetchError(
                  sourceId = srcConfig.id,
                  sourceName = srcConfig.name,
                  url = srcConfig.baseUrl,
                  message = "المصدر مش شغال",
                  isStale = false
                )
                AppDiagnosticsLogger.log(
                  tag = "Matches",
                  message = "Fetch failed for [${srcConfig.name}] (${srcConfig.baseUrl}): ${t.message}",
                  isError = true
                )
                synchronized(lock) {
                  completedMatchesBySource.remove(srcConfig.id)
                  completedErrors.add(err)
                  completedCount++
                }
              }
            }

            // Emit progressive update immediately after each source finishes
            if (onPartialUpdate != null) {
              val partial = buildSnapshotFromRaw(collectRawMatches(), isFinal = false)
              onPartialUpdate(partial)
            }
          }
        }
      }.awaitAll()
    }

    val combinedRaw = collectRawMatches()
    val preBackfillSnapshot = buildSnapshotFromRaw(combinedRaw, isFinal = true)

    // For finished matches that have no score from a SCORES source, backfill missing results
    // from Goal's /ar/live-scores page and Prof Match's prof_day=-1 page by team name match.
    val missingFinished = preBackfillSnapshot.finishedMatches.filter { m ->
      val hasScoresSourceScore = m.homeScore != null && m.awayScore != null &&
        m.sourceRefs.any { it.sourceRole == SportsSourceRole.SCORES && it.sourceName.equals(m.scoreSource, ignoreCase = true) }
      !hasScoresSourceScore
    }

    val finalSnapshot = if (missingFinished.isNotEmpty()) {
      val backfillMatches = fetchFinishedScoresBackfill(enabledSources)
      val matchedAdditions = matchBackfillRecordsToMissingFinished(missingFinished, backfillMatches)
      if (matchedAdditions.isNotEmpty()) {
        combinedRaw.addAll(matchedAdditions)
        buildSnapshotFromRaw(combinedRaw, isFinal = true)
      } else {
        preBackfillSnapshot
      }
    } else {
      preBackfillSnapshot
    }

    cachedSnapshot = finalSnapshot
    cachedSourcesSignature = signature

    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "Fetched sports feed: sources=${enabledSources.size}, concurrency=${maxParallelSources()}, live=${finalSnapshot.liveMatches.size}, today=${finalSnapshot.todayMatches.size}, finished=${finalSnapshot.finishedMatches.size}, notices=${finalSnapshot.sourceErrors.size}"
    )
    finalSnapshot
  }

  private suspend fun fetchFinishedScoresBackfill(
    enabledSources: List<SportsSourceConfig>
  ): List<SportsMatch> {
    if (finishedScoreBackfillFetcher != null) {
      return try {
        finishedScoreBackfillFetcher.invoke(enabledSources)
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Throwable) {
        emptyList()
      }
    }

    val goalCfg = enabledSources.firstOrNull { it.adapterType == SportsAdapterType.GOAL }
      ?: SportsSourceConfig.DEFAULT_SPORTS_SOURCES.firstOrNull { it.adapterType == SportsAdapterType.GOAL }
    val profCfg = enabledSources.firstOrNull { it.adapterType == SportsAdapterType.PROF_MATCH }
      ?: SportsSourceConfig.DEFAULT_SPORTS_SOURCES.firstOrNull { it.adapterType == SportsAdapterType.PROF_MATCH }

    return supervisorScope {
      val goalDeferred = async {
        val adapter = goalCfg?.let { adapterFactory(it) } as? GoalAdapter ?: return@async emptyList()
        try {
          adapter.getLiveScoresPageMatches()
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Throwable) {
          emptyList()
        }
      }
      val profDay0Deferred = async {
        val adapter = profCfg?.let { adapterFactory(it) } as? ProfMatchAdapter ?: return@async emptyList()
        try {
          adapter.getDayMatches(0)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Throwable) {
          emptyList()
        }
      }
      val profDayMinus1Deferred = async {
        val adapter = profCfg?.let { adapterFactory(it) } as? ProfMatchAdapter ?: return@async emptyList()
        try {
          adapter.getDayMatches(-1)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Throwable) {
          emptyList()
        }
      }
      goalDeferred.await() + profDay0Deferred.await() + profDayMinus1Deferred.await()
    }
  }

  private fun matchBackfillRecordsToMissingFinished(
    missingFinished: List<MergedSportsMatch>,
    backfillRecords: List<SportsMatch>
  ): List<SportsMatch> {
    if (missingFinished.isEmpty() || backfillRecords.isEmpty()) return emptyList()

    val missingByTeamPair = missingFinished.associateBy {
      SportsMatchMergerAndSelector.buildTeamPairKey(it.homeTeam, it.awayTeam)
    }
    val missingByLogoPair = missingFinished.mapNotNull { m ->
      val key = SportsMatchMergerAndSelector.buildLogoPairKey(m.homeLogoUrl, m.awayLogoUrl)
      if (key.isNotBlank()) key to m else null
    }.toMap()

    val matched = mutableListOf<SportsMatch>()
    for (rec in backfillRecords) {
      if (rec.homeScore == null || rec.awayScore == null) continue
      val teamPair = SportsMatchMergerAndSelector.buildTeamPairKey(rec.homeTeam, rec.awayTeam)
      val logoPair = SportsMatchMergerAndSelector.buildLogoPairKey(rec.homeLogoUrl, rec.awayLogoUrl)
      val target = missingByTeamPair[teamPair] ?: missingByLogoPair[logoPair] ?: continue

      // Align kickoff metadata to the target card so day-based merge attaches this verified SCORES result
      matched.add(
        rec.copy(
          sourceRole = SportsSourceRole.SCORES,
          status = MatchStatus.FINISHED,
          kickoffEpochMs = target.kickoffEpochMs,
          kickoffTimeCairo24 = target.kickoffTimeCairo24,
          scoreSource = rec.scoreSource.ifBlank { rec.sourceName }
        )
      )
    }
    return matched
  }

  /**
   * Loads real match details from attached sources and streams ONLY from STREAMS sources.
   * SCORES sources NEVER produce streams or a play button.
   */
  suspend fun fetchMatchDetailsBundle(mergedMatch: MergedSportsMatch): MatchDetailsBundle = withContext(Dispatchers.IO) {
    val allSourcesById = sourcesProvider().associateBy { it.id }
    val errors = mutableListOf<SourceFetchError>()
    val fetchedDetails = mutableListOf<Pair<SportsSourceConfig, SportsMatchDetails>>()
    val allStreams = mutableListOf<SportsStreamOption>()
    val semaphore = Semaphore(permits = maxParallelSources())

    val tasks = supervisorScope {
      mergedMatch.sourceRefs.map { ref ->
        async {
          semaphore.withPermit {
            val cfg = allSourcesById[ref.sourceId] ?: return@withPermit null
            val adapter = adapterFactory(cfg)
            try {
              val details = adapter.getMatchDetails(ref.matchUrl)
              // Strict role enforcement: SCORES sources NEVER fetch or create streams
              val streams = if (cfg.sourceRole == SportsSourceRole.STREAMS && ref.sourceRole == SportsSourceRole.STREAMS) {
                adapter.getStreams(ref.matchUrl)
              } else {
                emptyList()
              }
              Triple(cfg, details, streams)
            } catch (ce: CancellationException) {
              throw ce
            } catch (t: Throwable) {
              val err = SourceFetchError(
                sourceId = cfg.id,
                sourceName = cfg.name,
                url = ref.matchUrl,
                message = "المصدر مش شغال",
                isStale = false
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
        }
      }.awaitAll()
    }

    for (triple in tasks.filterNotNull()) {
      triple.second?.let { fetchedDetails.add(triple.first to it) }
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

  private fun detailsPriorityRank(cfg: SportsSourceConfig): Int = when {
    cfg.adapterType == SportsAdapterType.GOAL -> 0
    cfg.adapterType == SportsAdapterType.PROF_MATCH -> 1
    cfg.sourceRole == SportsSourceRole.SCORES -> 2
    else -> 3
  }

  private fun mergeMatchDetails(
    base: MergedSportsMatch,
    detailsWithConfig: List<Pair<SportsSourceConfig, SportsMatchDetails>>
  ): SportsMatchDetails {
    val orderedPairs = detailsWithConfig.sortedBy { detailsPriorityRank(it.first) }
    val ordered = orderedPairs.map { it.second }

    val allCommentators = buildList {
      if (base.commentatorName.isNotBlank()) add(base.commentatorName)
      ordered.flatMap { it.commentators }.forEach { c ->
        if (c.isNotBlank() && none { it.equals(c, ignoreCase = true) }) add(c)
      }
    }
    val bestGoals = ordered.maxByOrNull { it.goals.size }?.goals.orEmpty()
    val bestLineups = ordered.maxByOrNull { it.lineups.sumOf { l -> l.players.size } }?.lineups.orEmpty()
    val bestSummary = ordered.firstOrNull { it.summaryText.length >= 20 }?.summaryText.orEmpty()
    val dateTimeCairo = ordered.firstOrNull { it.matchDateTimeCairo.isNotBlank() }?.matchDateTimeCairo
      ?: if (base.kickoffEpochMs > 0L) SportsHtmlToolkit.formatCairoDateTime24(base.kickoffEpochMs)
      else base.kickoffTimeCairo24

    val resolvedStatus = ordered.firstOrNull { it.status == MatchStatus.LIVE }?.status
      ?: ordered.firstOrNull { it.status == MatchStatus.FINISHED }?.status
      ?: base.status

    val allowScore = resolvedStatus == MatchStatus.LIVE || resolvedStatus == MatchStatus.FINISHED
    val baseHomeNorm = SportsMatchMergerAndSelector.normalizeTeamName(base.homeTeam)
    val baseAwayNorm = SportsMatchMergerAndSelector.normalizeTeamName(base.awayTeam)

    data class DetailScoreCandidate(
      val home: Int,
      val away: Int,
      val source: String,
      val rank: Int
    )

    val scoreCandidates = mutableListOf<DetailScoreCandidate>()
    if (allowScore) {
      if (base.homeScore != null && base.awayScore != null) {
        val baseScoreRef = base.sourceRefs.firstOrNull {
          it.sourceName.equals(base.scoreSource, ignoreCase = true)
        }
        val baseRole = baseScoreRef?.sourceRole ?: SportsSourceRole.STREAMS
        val baseRank = baseScoreRef?.let {
          SportsMatchMergerAndSelector.priorityRankFor(it.adapterType, it.sourceRole)
        } ?: 3
        if (!(resolvedStatus == MatchStatus.FINISHED && baseRole == SportsSourceRole.STREAMS && base.homeScore == 0 && base.awayScore == 0)) {
          scoreCandidates.add(
            DetailScoreCandidate(
              home = base.homeScore,
              away = base.awayScore,
              source = base.scoreSource,
              rank = baseRank
            )
          )
        }
      }

      for ((cfg, det) in orderedPairs) {
        val dh = det.homeScore
        val da = det.awayScore
        if (dh == null || da == null) continue
        val dHomeNorm = SportsMatchMergerAndSelector.normalizeTeamName(det.homeTeam)
        val dAwayNorm = SportsMatchMergerAndSelector.normalizeTeamName(det.awayTeam)
        val reversed = dHomeNorm == baseAwayNorm && dAwayNorm == baseHomeNorm && baseHomeNorm != baseAwayNorm
        val orientedH = if (reversed) da else dh
        val orientedA = if (reversed) dh else da

        if (resolvedStatus == MatchStatus.FINISHED && cfg.sourceRole == SportsSourceRole.STREAMS && orientedH == 0 && orientedA == 0) {
          AppDiagnosticsLogger.log(
            tag = "Matches",
            message = "score rejected: ${base.homeTeam} vs ${base.awayTeam} ${cfg.name} 0-0",
            isError = false
          )
          continue
        }
        scoreCandidates.add(
          DetailScoreCandidate(
            home = orientedH,
            away = orientedA,
            source = det.scoreSource.ifBlank { cfg.name },
            rank = detailsPriorityRank(cfg)
          )
        )
      }
    }

    val bestScore = scoreCandidates.sortedWith(
      compareByDescending<DetailScoreCandidate> { it.home + it.away }
        .thenBy { it.rank }
    ).firstOrNull()

    return SportsMatchDetails(
      homeTeam = base.homeTeam,
      awayTeam = base.awayTeam,
      homeLogoUrl = base.homeLogoUrl.ifBlank { ordered.firstOrNull { it.homeLogoUrl.isNotBlank() }?.homeLogoUrl.orEmpty() },
      awayLogoUrl = base.awayLogoUrl.ifBlank { ordered.firstOrNull { it.awayLogoUrl.isNotBlank() }?.awayLogoUrl.orEmpty() },
      leagueName = base.leagueName.ifBlank { ordered.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty() },
      leagueLogoUrl = base.leagueLogoUrl.ifBlank { ordered.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty() },
      matchDateTimeCairo = dateTimeCairo,
      status = resolvedStatus,
      statusText = ordered.firstOrNull { it.statusText.isNotBlank() }?.statusText ?: base.statusText,
      liveMinute = if (resolvedStatus == MatchStatus.LIVE) {
        ordered.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute ?: base.liveMinute
      } else "",
      homeScore = bestScore?.home,
      awayScore = bestScore?.away,
      scoreSource = bestScore?.source.orEmpty(),
      stadiumName = base.stadiumName.ifBlank { ordered.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty() },
      channelName = base.channelName.ifBlank { ordered.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty() },
      commentators = allCommentators,
      summaryText = bestSummary,
      goals = bestGoals,
      lineups = bestLineups
    )
  }
}
