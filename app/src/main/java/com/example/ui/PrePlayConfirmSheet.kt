package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import com.example.data.StrictTitleMatcher
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class PortalProbeStatus {
  SEARCHING,
  FOUND,
  UNAVAILABLE
}

/**
 * Single pre-play confirmation sheet opened BEFORE any playback on any portal.
 * Contains four cascading sections in exact order:
 *  1) المصدر (portal)
 *  2) السيرفر (server)
 *  3) الحلقة (season & episode)
 *  4) الجودة (quality — real detected qualities for the chosen server, not a fixed list)
 * Nothing plays until the user presses تشغيل. Playback uses ONLY the exact four chosen values.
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
  val enabledPortals = remember { PlaybackFailoverSession.enabledSourceOrder().distinct() }

  var isSearchingPortals by remember(tmdbId, searchQuery) { mutableStateOf(true) }
  var portalStates by remember(tmdbId, searchQuery) {
    mutableStateOf<Map<StreamingPortal, PortalProbeStatus>>(
      enabledPortals.associateWith { PortalProbeStatus.SEARCHING }
    )
  }
  var portalMatches by remember(tmdbId, searchQuery) {
    mutableStateOf<Map<StreamingPortal, SearchResultItem>>(emptyMap())
  }
  var selectedPortal by remember(tmdbId, searchQuery) { mutableStateOf<StreamingPortal?>(null) }

  var isLoadingPortalData by remember { mutableStateOf(false) }
  var portalError by remember { mutableStateOf<String?>(null) }
  var seasons by remember { mutableStateOf<List<ScrapedSeasonItem>>(emptyList()) }
  var episodes by remember { mutableStateOf<List<ScrapedEpisodeItem>>(emptyList()) }
  var servers by remember { mutableStateOf<List<ScrapedWatchServer>>(emptyList()) }

  var selectedSeason by remember(tmdbId, initialSeasonNumber) {
    mutableIntStateOf(if (isMovie) 0 else initialSeasonNumber.coerceAtLeast(1))
  }
  var selectedEpisode by remember(tmdbId, initialEpisodeNumber) {
    mutableIntStateOf(if (isMovie) 0 else initialEpisodeNumber.coerceAtLeast(1))
  }
  var activeEpisodeUrl by remember { mutableStateOf("") }
  var selectedServerIndex by remember { mutableIntStateOf(-1) }

  var isLoadingQualities by remember { mutableStateOf(false) }
  var qualities by remember { mutableStateOf<List<VideoQualityOption>>(emptyList()) }
  var serverError by remember { mutableStateOf<String?>(null) }
  var selectedQualityId by remember { mutableStateOf("") }

  // Log [SHEET_OPEN] immediately when the sheet opens
  LaunchedEffect(tmdbId, searchQuery) {
    AppDiagnosticsLogger.log(
      "SHEET_OPEN",
      "[SHEET_OPEN] portal=${selectedPortal?.id ?: "pending"} title='$title' servers=${servers.size} seasons=${seasons.size}"
    )
  }

  // Step 1: In direct episode mode (Trakt التالي للمشاهدة / continue-watching specific episode),
  // resolve directly via TMDB ID without free-text search. Otherwise use the existing portal search unchanged.
  LaunchedEffect(tmdbId, searchQuery, mediaType, year, directEpisodeMode, initialSeasonNumber, initialEpisodeNumber) {
    if (enabledPortals.isEmpty() || (searchQuery.isBlank() && tmdbId <= 0)) {
      portalStates = enabledPortals.associateWith { PortalProbeStatus.UNAVAILABLE }
      isSearchingPortals = false
      return@LaunchedEffect
    }
    portalStates = enabledPortals.associateWith { PortalProbeStatus.SEARCHING }
    isSearchingPortals = true
    val foundMap = LinkedHashMap<StreamingPortal, SearchResultItem>()
    try {
      if (directEpisodeMode && !isMovie) {
        val target = DirectEpisodeTarget(
          tmdbId = tmdbId,
          season = initialSeasonNumber.coerceAtLeast(1),
          episode = initialEpisodeNumber.coerceAtLeast(1),
          title = searchQuery.ifBlank { title },
          year = year,
          preferredPortal = preferredPortal
        )
        withContext(Dispatchers.IO) {
          DirectEpisodeResolver.resolveAllPortalsDirect(
            target = target,
            enabledPortals = enabledPortals
          ) { res ->
            val matchedItem = res.item
            withContext(Dispatchers.Main) {
              if (res.resolved && matchedItem != null) {
                foundMap[res.portal] = matchedItem
                portalMatches = foundMap.toMap()
                portalStates = portalStates + (res.portal to PortalProbeStatus.FOUND)
                val shouldSelect = when {
                  selectedPortal == null -> true
                  preferredPortal != null && res.portal == preferredPortal -> true
                  selectedPortal != preferredPortal && res.portal == StreamingPortal.WATCH_SERIES -> true
                  else -> false
                }
                if (shouldSelect) {
                  activeEpisodeUrl = matchedItem.url
                  selectedPortal = res.portal
                }
              } else {
                portalStates = portalStates + (res.portal to PortalProbeStatus.UNAVAILABLE)
              }
            }
          }
        }
      } else {
        if (searchQuery.isBlank()) {
          portalStates = enabledPortals.associateWith { PortalProbeStatus.UNAVAILABLE }
          isSearchingPortals = false
          return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
          searchService.searchAllPortalsProgressive(
            query = searchQuery,
            mediaType = mediaType,
            targetSeason = if (isMovie) 0 else initialSeasonNumber.coerceAtLeast(1),
            targetEpisode = if (isMovie) 0 else initialEpisodeNumber.coerceAtLeast(1),
            targetYear = year,
            targetTmdbId = tmdbId
          ) { portal, items ->
            if (!enabledPortals.contains(portal)) return@searchAllPortalsProgressive
            val validCandidates = items.filter { cand ->
              if (!StreamingPortal.isRealTitleUrl(cand.url, portal)) return@filter false
              if (SearchAndSubtitlesService.isSyntheticFallbackResult(cand)) return@filter false
              StrictTitleMatcher.match(
                query = searchQuery,
                candidateTitle = cand.title,
                queryYear = year,
                candidateYear = cand.year
              ).accepted
            }
            val chosen = if (!isMovie && portal == StreamingPortal.EGYBEST) {
              val reqS = initialSeasonNumber.coerceAtLeast(1)
              val reqE = initialEpisodeNumber.coerceAtLeast(1)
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
              "[SEARCH_MERGE] portal=${portal.id} count=${items.size} shown=${if (chosen != null) 1 else 0}"
            )
            withContext(Dispatchers.Main) {
              if (chosen != null) {
                foundMap[portal] = chosen
                portalMatches = foundMap.toMap()
                portalStates = portalStates + (portal to PortalProbeStatus.FOUND)
                if (selectedPortal == null) {
                  selectedPortal = portal
                }
              } else {
                portalStates = portalStates + (portal to PortalProbeStatus.UNAVAILABLE)
              }
            }
          }
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
    } finally {
      portalStates = portalStates.mapValues { (_, st) ->
        if (st == PortalProbeStatus.SEARCHING) PortalProbeStatus.UNAVAILABLE else st
      }
      isSearchingPortals = false
    }
  }

  // Step 2: Choosing a portal (or episode URL) loads that portal's servers, seasons, and episodes
  val activePortal = selectedPortal
  val activeMatch = activePortal?.let { portalMatches[it] }
  val targetScrapeUrl = activeEpisodeUrl.ifBlank { activeMatch?.url.orEmpty() }

  LaunchedEffect(activePortal, targetScrapeUrl, selectedSeason, selectedEpisode) {
    servers = emptyList()
    qualities = emptyList()
    selectedServerIndex = -1
    selectedQualityId = ""
    serverError = null
    portalError = null

    if (activePortal == null || activeMatch == null || targetScrapeUrl.isBlank()) {
      isLoadingPortalData = false
      if (!isSearchingPortals && activePortal != null && activeMatch == null) {
        portalError = "لا يوجد تطابق لهذا العمل في ${activePortal.displayNameArabic}. اختر مصدراً آخر."
      }
      return@LaunchedEffect
    }

    isLoadingPortalData = true
    try {
      val scraped = withContext(Dispatchers.IO) {
        searchService.scrapeSeasonsAndEpisodes(
          pageUrl = targetScrapeUrl,
          portal = activePortal,
          titleHint = searchQuery,
          selectedSeasonNumber = if (isMovie) 0 else selectedSeason.coerceAtLeast(1),
          selectedEpisodeNumber = if (isMovie) 0 else selectedEpisode.coerceAtLeast(1)
        )
      }
      seasons = scraped.seasons
      episodes = scraped.episodes
      servers = scraped.watchServers
      if (scraped.watchServers.isNotEmpty()) {
        selectedServerIndex = 0
      } else {
        portalError = "لم يتم العثور على سيرفرات لهذا العمل في ${activePortal.displayNameArabic}. اختر مصدراً آخر."
      }
      AppDiagnosticsLogger.log(
        "SHEET_OPEN",
        "[SHEET_OPEN] portal=${activePortal.id} title='$title' servers=${scraped.watchServers.size} seasons=${scraped.seasons.size}"
      )
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Throwable) {
      portalError = "تعذر تحميل بيانات ${activePortal.displayNameArabic}. اختر مصدراً آخر."
    } finally {
      isLoadingPortalData = false
    }
  }

  // Step 3: Choosing a server probes that server's REAL detected qualities (no fixed list)
  val selectedServer = servers.getOrNull(selectedServerIndex)
  LaunchedEffect(activePortal, selectedServer?.embedUrl, targetScrapeUrl) {
    qualities = emptyList()
    selectedQualityId = ""
    serverError = null

    if (activePortal == null || selectedServer == null) {
      isLoadingQualities = false
      return@LaunchedEffect
    }

    isLoadingQualities = true
    try {
      val resolution = withContext(Dispatchers.IO) {
        searchService.extractDirectStreamFromServer(
          embedUrl = selectedServer.embedUrl,
          refererUrl = targetScrapeUrl
        )
      }
      if (resolution.primaryStreamUrl.isBlank()) {
        serverError = "تعذر تجهيز السيرفر (${selectedServer.name}). يرجى اختيار سيرفر أو مصدر آخر."
      } else {
        val detected = resolution.detectedQualities
        qualities = detected
        selectedQualityId = detected.firstOrNull { !it.isAuto }?.id
          ?: detected.firstOrNull()?.id
          ?: "auto"
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
      serverError = "تعذر الاتصال بالسيرفر (${selectedServer.name}). يرجى اختيار سيرفر أو مصدر آخر."
    } finally {
      isLoadingQualities = false
    }
  }

  val canPlay = activePortal != null &&
    activeMatch != null &&
    selectedServer != null &&
    serverError == null &&
    !isLoadingPortalData &&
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
          // 1) المصدر (Portal)
          item(key = "section_portal") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                AppGroupLabel(text = "1. المصدر")
                if (isSearchingPortals) {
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
                  val status = portalStates[portal] ?: PortalProbeStatus.SEARCHING
                  val label = when (status) {
                    PortalProbeStatus.SEARCHING -> "${portal.displayNameArabic} (جارٍ البحث)"
                    PortalProbeStatus.FOUND -> "${portal.displayNameArabic} (متوفر)"
                    PortalProbeStatus.UNAVAILABLE -> "${portal.displayNameArabic} (غير متوفر)"
                  }
                  SheetChoiceChip(
                    label = label,
                    selected = selectedPortal == portal,
                    enabled = status == PortalProbeStatus.FOUND,
                    onClick = {
                      if (selectedPortal != portal && status == PortalProbeStatus.FOUND) {
                        activeEpisodeUrl = ""
                        selectedPortal = portal
                      }
                    }
                  )
                }
              }
              if (portalStates.values.none { it == PortalProbeStatus.SEARCHING } && portalMatches.isEmpty()) {
                Text(
                  text = "لم يتم العثور على هذا العمل مطابقاً تماماً في أي مصدر.",
                  color = AppColors.Danger,
                  fontSize = 13.sp
                )
              }
            }
          }

          // 2) السيرفر (Server)
          item(key = "section_server") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                AppGroupLabel(text = "2. السيرفر (${servers.size})".toWesternDigits())
                if (isLoadingPortalData) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                  )
                }
              }
              when {
                portalError != null -> Text(
                  text = portalError!!,
                  color = AppColors.Danger,
                  fontSize = 13.sp
                )
                servers.isEmpty() && !isLoadingPortalData -> Text(
                  text = "اختر مصدراً متاحاً لتحميل السيرفرات.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
                servers.isNotEmpty() -> FlowRow(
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
                  label = "تلقائي (المصدر)",
                  selected = true,
                  onClick = { selectedQualityId = "auto" }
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

        // Fixed confirmation button: plays ONLY the exact four values shown above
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
              val qId = selectedQualityId.ifBlank { "auto" }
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
private fun SheetChoiceChip(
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
