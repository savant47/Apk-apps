package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDiagnosticsLogger
import com.example.data.DirectEpisodeResolver
import com.example.data.DirectEpisodeTarget
import com.example.data.EgyBestClient
import com.example.data.PlaybackFailoverSession
import com.example.data.SearchAndSubtitlesService
import com.example.data.ServerRanker
import com.example.data.StrictTitleMatcher
import com.example.model.EpisodeEntry
import com.example.model.PortalResolution
import com.example.model.ResolutionStatus
import com.example.model.ScrapedSeasonItem
import com.example.model.SearchResultItem
import com.example.model.ServerEntry
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Single pre-play confirmation sheet opened BEFORE any playback on any portal.
 * - Uses immutable per-portal `Map<StreamingPortal, PortalResolution>` state so one portal's
 *   URL or server list can NEVER leak into another portal.
 * - Displays real post-scrape availability badges:
 *   - `جارٍ الفحص` while SEARCHING or SCRAPING
 *   - `متوفر (N)` strictly when READY && servers.isNotEmpty()
 *   - `غير متوفر` when EMPTY / FAILED / servers.isEmpty()
 * - Logs SHEET_OPEN once per sheet open and updates portal states live in place.
 * - Deduplicates server extraction jobs per (portal, requestId, serverUrl).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrePlayConfirmSheet(
  title: String,
  searchQuery: String,
  year: String,
  tmdbId: Int,
  isMovie: Boolean,
  initialSeasonNumber: Int,
  initialEpisodeNumber: Int,
  searchService: SearchAndSubtitlesService,
  directEpisodeMode: Boolean = false,
  preferredPortal: StreamingPortal? = null,
  onPortalStatesUpdated: ((Map<StreamingPortal, PortalResolution>) -> Unit)? = null,
  onConfirmPlay: (
    item: SearchResultItem,
    isMovie: Boolean,
    season: Int,
    episode: Int,
    tmdbId: Int,
    serverName: String,
    serverIndex: Int,
    serverEmbedUrl: String,
    qualityId: String
  ) -> Unit,
  onDismiss: () -> Unit
) {
  BackHandler(onBack = onDismiss)

  val backFocusRequester = remember { FocusRequester() }
  val mediaType = if (isMovie) "movie" else "tv"
  val enabledPortals = remember {
    PlaybackFailoverSession.enabledSourceOrder().distinct()
      .ifEmpty { PortalResolution.DEFAULT_FALLBACK_ORDER }
  }
  val effectivePreferred = remember(preferredPortal, enabledPortals) {
    preferredPortal?.takeIf { it in enabledPortals } ?: enabledPortals.first()
  }

  val activeRequestId by remember(tmdbId, searchQuery, initialSeasonNumber, initialEpisodeNumber) {
    mutableLongStateOf(System.currentTimeMillis())
  }

  var portalStates by remember(activeRequestId) {
    mutableStateOf<Map<StreamingPortal, PortalResolution>>(
      enabledPortals.associateWith { p ->
        PortalResolution(portal = p, status = ResolutionStatus.SEARCHING, requestId = activeRequestId)
      }
    )
  }
  var portalMatches by remember(activeRequestId) {
    mutableStateOf<Map<StreamingPortal, SearchResultItem>>(emptyMap())
  }
  var portalSeasonsMap by remember(activeRequestId) {
    mutableStateOf<Map<StreamingPortal, List<ScrapedSeasonItem>>>(emptyMap())
  }
  var selectedPortal by remember(activeRequestId) { mutableStateOf<StreamingPortal?>(null) }

  var selectedSeason by remember(tmdbId, initialSeasonNumber) {
    mutableIntStateOf(if (isMovie) 0 else initialSeasonNumber.coerceAtLeast(1))
  }
  var selectedEpisode by remember(tmdbId, initialEpisodeNumber) {
    mutableIntStateOf(if (isMovie) 0 else initialEpisodeNumber.coerceAtLeast(1))
  }
  var activeEpisodeUrl by remember(activeRequestId) { mutableStateOf("") }
  var selectedServerIndex by remember(activeRequestId) { mutableIntStateOf(-1) }

  var isLoadingQualities by remember { mutableStateOf(false) }
  var qualities by remember { mutableStateOf<List<VideoQualityOption>>(emptyList()) }
  var serverError by remember { mutableStateOf<String?>(null) }
  var selectedQualityId by remember { mutableStateOf("") }
  var activeExtractionKeys by remember(activeRequestId) { mutableStateOf<Set<String>>(emptySet()) }
  val inFlightScrapes = remember(activeRequestId) {
    java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<com.example.model.ScrapedSeriesStructure>>()
  }
  var hasLoggedAutoFallback by remember(activeRequestId) { mutableStateOf(false) }

  LaunchedEffect(portalStates) {
    onPortalStatesUpdated?.invoke(portalStates)
  }

  // Log SHEET_OPEN exactly once per sheet open
  LaunchedEffect(activeRequestId) {
    AppDiagnosticsLogger.log(
      "SHEET_OPEN",
      "[SHEET_OPEN] requestId=$activeRequestId title='$title' tmdbId=$tmdbId S${if (isMovie) 0 else selectedSeason}E${if (isMovie) 0 else selectedEpisode} portals=${enabledPortals.joinToString(",") { it.id }}"
    )
  }

  // Helper to update a single portal's immutable PortalResolution cleanly
  suspend fun scrapeAndPublishPortal(
    portal: StreamingPortal,
    match: SearchResultItem,
    reqId: Long,
    reqSeason: Int,
    reqEpisode: Int
  ) {
    if (reqId != activeRequestId) return
    withContext(Dispatchers.Main) {
      if (reqId != activeRequestId) return@withContext
      portalMatches = portalMatches + (portal to match)
      portalStates = portalStates + (
        portal to PortalResolution(
          portal = portal,
          status = ResolutionStatus.SCRAPING,
          pageUrl = match.url,
          requestId = reqId
        )
      )
    }

    try {
      // Fix 4: Deduplicate in-flight scrapes per (requestId, portal, pageUrl)
      val scrapeKey = "$reqId|${portal.id}|${match.url.trim().lowercase()}"
      val scraped = coroutineScope {
        val existing = inFlightScrapes[scrapeKey]
        val deferred = existing ?: async(Dispatchers.IO) {
          searchService.scrapeSeasonsAndEpisodes(
            pageUrl = match.url,
            portal = portal,
            titleHint = searchQuery.ifBlank { title },
            selectedSeasonNumber = if (isMovie) 0 else reqSeason.coerceAtLeast(1),
            selectedEpisodeNumber = if (isMovie) 0 else reqEpisode.coerceAtLeast(1)
          )
        }.also { created ->
          val prev = inFlightScrapes.putIfAbsent(scrapeKey, created)
          if (prev != null) {
            created.cancel()
          }
        }
        (inFlightScrapes[scrapeKey] ?: deferred).await()
      }
      if (reqId != activeRequestId) return

      val rankedScrapedServers = ServerRanker.rankServers(portal.id, scraped.watchServers)
      val validatedServers = rankedScrapedServers.map { srv ->
        ServerEntry(
          id = srv.id,
          name = srv.name,
          embedUrl = srv.embedUrl,
          sourcePortal = portal,
          requestId = reqId,
          qualityLabel = srv.qualityLabel,
          isDirectEmbed = srv.isDirectEmbed,
          directStreamUrl = srv.directStreamUrl
        )
      }.filter { entry ->
        PortalResolution.validateServerForPortal(entry, portal)
      }

      val episodeEntries = if (isMovie) {
        emptyList()
      } else {
        scraped.episodes.map { ep ->
          EpisodeEntry(
            seasonNumber = ep.seasonNumber,
            episodeNumber = ep.episodeNumber,
            title = ep.title,
            url = ep.url
          )
        }
      }

      val nextStatus = if (validatedServers.isNotEmpty()) ResolutionStatus.READY else ResolutionStatus.EMPTY
      withContext(Dispatchers.Main) {
        if (reqId != activeRequestId) return@withContext
        portalSeasonsMap = portalSeasonsMap + (portal to scraped.seasons)
        portalStates = portalStates + (
          portal to PortalResolution(
            portal = portal,
            status = nextStatus,
            pageUrl = match.url,
            servers = validatedServers,
            episodes = episodeEntries,
            requestId = reqId,
            error = if (nextStatus == ResolutionStatus.EMPTY) "لم يتم العثور على سيرفرات صالحة." else null
          )
        )
        // Auto-select preferred portal as soon as it is READY; otherwise promote first READY portal
        val currentSel = selectedPortal
        val currentReady = currentSel?.let { portalStates[it] }?.let {
          it.status == ResolutionStatus.READY && it.servers.isNotEmpty()
        } == true
        if (nextStatus == ResolutionStatus.READY) {
          if (!currentReady) {
            selectedPortal = portal
            selectedServerIndex = 0
            if (portal != effectivePreferred && !hasLoggedAutoFallback) {
              val prefState = portalStates[effectivePreferred]?.status
              if (prefState == ResolutionStatus.EMPTY || prefState == ResolutionStatus.FAILED) {
                hasLoggedAutoFallback = true
                AppDiagnosticsLogger.log(
                  "AUTO_SOURCE_FALLBACK",
                  "[AUTO_SOURCE_FALLBACK] from=${effectivePreferred.id} to=${portal.id}"
                )
              }
            }
          } else if (portal == effectivePreferred && currentSel != effectivePreferred) {
            selectedPortal = portal
            selectedServerIndex = 0
          }
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Throwable) {
      withContext(Dispatchers.Main) {
        if (reqId != activeRequestId) return@withContext
        portalStates = portalStates + (
          portal to PortalResolution(
            portal = portal,
            status = ResolutionStatus.FAILED,
            pageUrl = match.url,
            requestId = reqId,
            error = e.message ?: "تعذر تحميل المصدر"
          )
        )
      }
    }
  }

  // Step 1: Resolve TopCinema, EgyBest, and Akwam in PARALLEL under activeRequestId
  LaunchedEffect(activeRequestId) {
    val reqId = activeRequestId
    val reqS = initialSeasonNumber.coerceAtLeast(1)
    val reqE = initialEpisodeNumber.coerceAtLeast(1)

    if (enabledPortals.isEmpty() || (searchQuery.isBlank() && tmdbId <= 0)) {
      portalStates = enabledPortals.associateWith { p ->
        PortalResolution(portal = p, status = ResolutionStatus.EMPTY, requestId = reqId)
      }
      return@LaunchedEffect
    }

    try {
      if (directEpisodeMode && !isMovie) {
        val target = DirectEpisodeTarget(
          tmdbId = tmdbId,
          season = reqS,
          episode = reqE,
          title = searchQuery.ifBlank { title },
          year = year,
          preferredPortal = effectivePreferred
        )
        withContext(Dispatchers.IO) {
          DirectEpisodeResolver.resolveAllPortalsDirect(
            target = target,
            enabledPortals = enabledPortals
          ) { res ->
            if (reqId != activeRequestId) return@resolveAllPortalsDirect
            val matchedItem = res.item
            if (res.resolved && matchedItem != null) {
              scrapeAndPublishPortal(res.portal, matchedItem, reqId, reqS, reqE)
            } else {
              withContext(Dispatchers.Main) {
                if (reqId != activeRequestId) return@withContext
                portalStates = portalStates + (
                  res.portal to PortalResolution(
                    portal = res.portal,
                    status = ResolutionStatus.EMPTY,
                    requestId = reqId,
                    error = res.reason.ifBlank { "غير متوفر" }
                  )
                )
              }
            }
          }
        }
      } else {
        coroutineScope {
          val jobs = mutableListOf<kotlinx.coroutines.Job>()
          withContext(Dispatchers.IO) {
            searchService.searchAllPortalsProgressive(
              query = searchQuery.ifBlank { title },
              mediaType = mediaType,
              targetSeason = if (isMovie) 0 else reqS,
              targetEpisode = if (isMovie) 0 else reqE,
              targetYear = year,
              targetTmdbId = tmdbId
            ) { portal, items ->
              if (reqId != activeRequestId || !enabledPortals.contains(portal)) return@searchAllPortalsProgressive
              val validCandidates = items.filter { cand ->
                if (!StreamingPortal.isRealTitleUrl(cand.url, portal)) return@filter false
                if (SearchAndSubtitlesService.isSyntheticFallbackResult(cand)) return@filter false
                StrictTitleMatcher.match(
                  query = searchQuery.ifBlank { title },
                  candidateTitle = cand.title,
                  queryYear = year,
                  candidateYear = cand.year
                ).accepted
              }.take(10)
              val chosen = if (!isMovie && portal == StreamingPortal.EGYBEST) {
                validCandidates.firstOrNull { cand ->
                  val (s, e) = EgyBestClient.parseSeasonEpisodeFromUrl(cand.url)
                  (s == null || s == reqS) && e == reqE
                } ?: validCandidates.firstOrNull { cand ->
                  val (_, e) = EgyBestClient.parseSeasonEpisodeFromUrl(cand.url)
                  e == null
                }
              } else {
                validCandidates.firstOrNull()
              }
              AppDiagnosticsLogger.log(
                "SEARCH_MERGE",
                "[SEARCH_MERGE] portal=${portal.id} count=${items.size} shown=${validCandidates.size}"
              )
              if (chosen != null) {
                jobs.add(async {
                  scrapeAndPublishPortal(portal, chosen, reqId, reqS, reqE)
                })
              } else {
                withContext(Dispatchers.Main) {
                  if (reqId != activeRequestId) return@withContext
                  portalStates = portalStates + (
                    portal to PortalResolution(
                      portal = portal,
                      status = ResolutionStatus.EMPTY,
                      requestId = reqId,
                      error = "غير متوفر"
                    )
                  )
                }
              }
            }
          }
          jobs.forEach { it.join() }
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
    } finally {
      withContext(Dispatchers.Main) {
        if (reqId != activeRequestId) return@withContext
        portalStates = portalStates.mapValues { (_, st) ->
          if (st.status == ResolutionStatus.SEARCHING || st.status == ResolutionStatus.SCRAPING) {
            st.copy(status = ResolutionStatus.EMPTY)
          } else st
        }
        // Final fallback check if selectedPortal still isn't READY
        val selReady = selectedPortal?.let { portalStates[it] }?.let {
          it.status == ResolutionStatus.READY && it.servers.isNotEmpty()
        } == true
        if (!selReady) {
          val fallback = PortalResolution.DEFAULT_FALLBACK_ORDER.firstOrNull { p ->
            val st = portalStates[p]
            st != null && st.status == ResolutionStatus.READY && st.servers.isNotEmpty()
          }
          if (fallback != null) {
            if (fallback != effectivePreferred && !hasLoggedAutoFallback) {
              hasLoggedAutoFallback = true
              AppDiagnosticsLogger.log(
                "AUTO_SOURCE_FALLBACK",
                "[AUTO_SOURCE_FALLBACK] from=${effectivePreferred.id} to=${fallback.id}"
              )
            }
            selectedPortal = fallback
            selectedServerIndex = 0
          }
        }
      }
    }
  }

  val activePortal = selectedPortal
  val activeResolution = activePortal?.let { portalStates[it] }
  val activeMatch = activePortal?.let { portalMatches[it] }
  val seasons = activePortal?.let { portalSeasonsMap[it] }.orEmpty()
  val episodes = activeResolution?.episodes.orEmpty()
  val servers = activeResolution?.servers.orEmpty()
  val targetScrapeUrl = activeEpisodeUrl.ifBlank { activeResolution?.pageUrl ?: activeMatch?.url.orEmpty() }
  val selectedServer = servers.getOrNull(selectedServerIndex)
  val isAnyPortalBusy = portalStates.values.any {
    it.status == ResolutionStatus.SEARCHING || it.status == ResolutionStatus.SCRAPING
  }

  // Step 2: Choosing a server probes that server's REAL detected qualities with (portal, requestId, serverUrl) deduplication
  LaunchedEffect(activePortal, selectedServer?.embedUrl, targetScrapeUrl, activeRequestId) {
    qualities = emptyList()
    selectedQualityId = ""
    serverError = null

    if (activePortal == null || selectedServer == null) {
      isLoadingQualities = false
      return@LaunchedEffect
    }
    if (!PortalResolution.validateServerForPortal(selectedServer, activePortal)) {
      serverError = "تم رفض سيرفر غير مطابق للمصدر."
      isLoadingQualities = false
      return@LaunchedEffect
    }

    val dedupeKey = "${activePortal.id}|$activeRequestId|${selectedServer.embedUrl.trim().lowercase()}"
    if (activeExtractionKeys.contains(dedupeKey)) {
      isLoadingQualities = false
      return@LaunchedEffect
    }
    activeExtractionKeys = activeExtractionKeys + dedupeKey

    isLoadingQualities = true
    try {
      val resolution = withContext(Dispatchers.IO) {
        searchService.extractDirectStreamFromServer(
          embedUrl = selectedServer.embedUrl,
          refererUrl = targetScrapeUrl,
          portalIdOverride = activePortal.id
        )
      }
      if (resolution.primaryStreamUrl.isBlank()) {
        serverError = "تعذر تجهيز السيرفر (${selectedServer.name}). يرجى اختيار سيرفر أو مصدر آخر."
      } else {
        val detected = resolution.detectedQualities
        qualities = detected
        selectedQualityId = detected.firstOrNull { !it.isAuto }?.id
          ?: detected.firstOrNull()?.id
          ?: "lowest"
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
      serverError = "تعذر الاتصال بالسيرفر (${selectedServer.name}). يرجى اختيار سيرفر أو مصدر آخر."
    } finally {
      activeExtractionKeys = activeExtractionKeys - dedupeKey
      isLoadingQualities = false
    }
  }

  val canPlay = activePortal != null &&
    activeMatch != null &&
    activeResolution?.status == ResolutionStatus.READY &&
    selectedServer != null &&
    serverError == null &&
    !isLoadingQualities

  val sheetListState = rememberLazyListState()

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("pre_play_confirm_sheet")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 720.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "تأكيد التشغيل: $title",
          subtitle = buildString {
            if (isMovie) append("فيلم") else append("S${selectedSeason.coerceAtLeast(1).toString().padStart(2, '0')}E${selectedEpisode.coerceAtLeast(1).toString().padStart(2, '0')}")
            if (year.isNotBlank()) append(" • $year")
          }.toWesternDigits(),
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "pre_play_confirm_header"
        )

        LazyColumn(
          state = sheetListState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .mouseDragScrollVertical(sheetListState),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
          // 1) المصدر (Portal — real post-scrape availability badges)
          item(key = "section_portal") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                AppGroupLabel(text = "1. المصدر")
                if (isAnyPortalBusy) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                  )
                }
              }
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                enabledPortals.forEach { portal ->
                  val st = portalStates[portal]
                  val status = st?.status ?: ResolutionStatus.SEARCHING
                  val srvCount = st?.servers?.size ?: 0
                  val isReady = status == ResolutionStatus.READY && srvCount > 0
                  val label = when {
                    status == ResolutionStatus.SEARCHING || status == ResolutionStatus.SCRAPING ->
                      "${portal.displayNameArabic} (جارٍ الفحص)"
                    srvCount > 0 ->
                      PortalResolution.formatAvailabilityLabel(portal, srvCount).toWesternDigits()
                    else ->
                      PortalResolution.formatAvailabilityLabel(portal, 0, st?.error.orEmpty())
                  }
                  SheetChoiceChip(
                    label = label,
                    selected = selectedPortal == portal,
                    enabled = isReady,
                    onClick = {
                      if (selectedPortal != portal && isReady) {
                        activeEpisodeUrl = ""
                        selectedPortal = portal
                        selectedServerIndex = 0
                      }
                    }
                  )
                }
              }
              if (!isAnyPortalBusy && portalStates.values.none { it.status == ResolutionStatus.READY && it.servers.isNotEmpty() }) {
                Text(
                  text = "لم يتم العثور على سيرفرات صالحة لهذا العمل في أي مصدر.",
                  color = AppColors.Danger,
                  fontSize = 13.sp
                )
              }
            }
          }

          // 2) السيرفر (Server — strictly from portalStates[activePortal])
          item(key = "section_server") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                AppGroupLabel(text = "2. السيرفر (${servers.size})".toWesternDigits())
                if (activeResolution?.status == ResolutionStatus.SCRAPING) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                  )
                }
              }
              when {
                activeResolution?.error != null && servers.isEmpty() -> Text(
                  text = activeResolution.error,
                  color = AppColors.Danger,
                  fontSize = 13.sp
                )
                servers.isEmpty() -> Text(
                  text = if (isAnyPortalBusy) "جارٍ تجهيز المصادر..." else "اختر مصدراً متاحاً لتحميل السيرفرات.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
                else -> FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  servers.forEachIndexed { idx, srv ->
                    SheetChoiceChip(
                      label = srv.name,
                      selected = selectedServerIndex == idx,
                      onClick = { selectedServerIndex = idx }
                    )
                  }
                }
              }
              if (serverError != null) {
                Text(
                  text = serverError!!,
                  color = AppColors.Danger,
                  fontSize = 13.sp
                )
              }
            }
          }

          // 3) الحلقة (Season & Episode)
          item(key = "section_episode") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              AppGroupLabel(text = if (isMovie) "3. النوع" else "3. الحلقة")
              if (isMovie) {
                SheetChoiceChip(label = "فيلم", selected = true, onClick = {})
              } else {
                if (seasons.isNotEmpty()) {
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    seasons.forEach { s ->
                      SheetChoiceChip(
                        label = s.title.ifBlank { "الموسم ${s.seasonNumber}" }.toWesternDigits(),
                        selected = selectedSeason == s.seasonNumber,
                        onClick = {
                          if (selectedSeason != s.seasonNumber) {
                            selectedSeason = s.seasonNumber
                            activeEpisodeUrl = s.url
                          }
                        }
                      )
                    }
                  }
                }
                if (episodes.isNotEmpty()) {
                  FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    episodes.forEach { ep ->
                      SheetChoiceChip(
                        label = "ح ${ep.episodeNumber}".toWesternDigits(),
                        selected = selectedEpisode == ep.episodeNumber,
                        onClick = {
                          selectedEpisode = ep.episodeNumber
                          if (ep.url.isNotBlank()) activeEpisodeUrl = ep.url
                        }
                      )
                    }
                  }
                } else {
                  Text(
                    text = "الموسم ${selectedSeason.coerceAtLeast(1)} • الحلقة ${selectedEpisode.coerceAtLeast(1)}".toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 13.sp
                  )
                }
              }
            }
          }

          // 4) الجودة (Real detected qualities for the chosen server)
          item(key = "section_quality") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                AppGroupLabel(text = "4. الجودة")
                if (isLoadingQualities) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                  )
                }
              }
              when {
                isLoadingQualities -> Text(
                  text = "جاري فحص الجودات المتاحة لهذا السيرفر...",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
                qualities.isNotEmpty() -> FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  qualities.forEach { q ->
                    SheetChoiceChip(
                      label = q.label.toWesternDigits(),
                      selected = selectedQualityId == q.id,
                      onClick = { selectedQualityId = q.id }
                    )
                  }
                }
                selectedServer != null && serverError == null -> SheetChoiceChip(
                  label = "أقل جودة (توفير الباقة)",
                  selected = true,
                  onClick = { selectedQualityId = "lowest" }
                )
                else -> Text(
                  text = "اختر سيرفراً لعرض الجودات المتاحة.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
            }
          }
        }

        // Fixed confirmation button
        Surface(
          color = AppColors.Surface,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
          AppPrimaryButton(
            text = "تشغيل",
            icon = AppIcons.Play,
            enabled = canPlay,
            onClick = {
              val p = activePortal ?: return@AppPrimaryButton
              val m = activeMatch ?: return@AppPrimaryButton
              val srv = selectedServer ?: return@AppPrimaryButton
              val qId = selectedQualityId.ifBlank { "lowest" }
              val playItem = if (activeEpisodeUrl.isNotBlank()) m.copy(url = activeEpisodeUrl) else m
              val playS = if (isMovie) 0 else selectedSeason.coerceAtLeast(1)
              val playE = if (isMovie) 0 else selectedEpisode.coerceAtLeast(1)
              AppDiagnosticsLogger.log(
                "PLAY_CONFIRM",
                "[PLAY_CONFIRM] portal=${p.id} server='${srv.name}' season=$playS episode=$playE quality='$qId' url=${playItem.url}"
              )
              onDismiss()
              onConfirmPlay(
                playItem,
                isMovie,
                playS,
                playE,
                tmdbId,
                srv.name,
                selectedServerIndex,
                srv.embedUrl,
                qId
              )
            },
            modifier = Modifier.fillMaxWidth(),
            testTag = "pre_play_confirm_play_btn"
          )
        }
      }
    }
  }
}

@Composable
internal fun SheetChoiceChip(
  label: String,
  selected: Boolean,
  enabled: Boolean = true,
  onClick: () -> Unit
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val bg = when {
    selected -> AppColors.AccentSubtle
    isFocused -> AppColors.SurfaceAlt
    else -> AppColors.Surface
  }
  val borderColor = when {
    isFocused -> AppColors.AccentFocus
    selected -> AppColors.Accent
    else -> AppColors.Border
  }
  val textColor = when {
    !enabled -> AppColors.TextSecondary.copy(alpha = 0.45f)
    selected -> AppColors.Accent
    else -> AppColors.TextPrimary
  }
  Surface(
    color = bg,
    shape = AppRadius.ChipShape,
    border = BorderStroke(width = if (isFocused || selected) 2.dp else 1.dp, color = borderColor),
    modifier = Modifier
      .clip(AppRadius.ChipShape)
      .focusable(enabled = enabled, interactionSource = interactionSource)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
  ) {
    Text(
      text = label,
      color = textColor,
      fontSize = 13.sp,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    )
  }
}
