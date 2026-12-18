package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TvPreferencesRepository
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Unified flat teal bottom sheet for player controls:
 * 1. Season & Episode numbered grid FIRST (with check marks on watched episodes).
 * 2. Collapsed "متقدم" expandable section containing Sources (horizontal chips), Server, and Quality.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun WatchSidePanel(
  activePortal: StreamingPortal,
  currentUrl: String,
  activeWatchPageUrl: String = currentUrl,
  activeServerName: String = "",
  searchQuery: String,
  portalResultsMap: Map<StreamingPortal, List<SearchResultItem>>,
  seriesStructure: ScrapedSeriesStructure,
  isScrapingSeries: Boolean,
  currentQuality: String,
  detectedQualities: List<VideoQualityOption> = emptyList(),
  isNativePlayerActive: Boolean = false,
  hasDetectedDirectStream: Boolean = false,
  onSwitchToNativePlayer: () -> Unit = {},
  onToggleVideoFullscreen: () -> Unit = {},
  onOpenDiagnostics: () -> Unit = {},
  onOpenUpdate: () -> Unit = {},
  onSelectWatchServer: (ScrapedWatchServer) -> Unit = {},
  onSelectSearchResult: (SearchResultItem, StreamingPortal) -> Unit,
  onSwitchPortalDirect: (StreamingPortal) -> Unit,
  onSelectSeason: (ScrapedSeasonItem) -> Unit,
  onSelectEpisode: (ScrapedEpisodeItem) -> Unit,
  onRescrapePage: () -> Unit,
  onSelectQuality: (qualityOption: VideoQualityOption) -> Unit,
  onOpenSubtitles: () -> Unit,
  onClosePanel: () -> Unit,
  watchedEpisodes: Set<String> = emptySet(),
  seriesTitleForWatched: String = "",
  isCurrentEpisodeWatched: Boolean = false,
  onToggleCurrentEpisodeWatched: () -> Unit = {},
  isCompactMobileSheet: Boolean = true,
  modifier: Modifier = Modifier
) {
  var selectedPortalTab by remember(activePortal) { mutableStateOf(activePortal) }
  var isAdvancedExpanded by remember { mutableStateOf(true) }

  val currentActiveServer = remember(seriesStructure.watchServers, currentUrl, activeServerName) {
    seriesStructure.watchServers.firstOrNull {
      (activeServerName.isNotBlank() && it.name == activeServerName) ||
        (currentUrl.isNotBlank() && it.embedUrl == currentUrl)
    } ?: seriesStructure.watchServers.firstOrNull()
  }

  val displayedServerLabel = remember(currentActiveServer, activeServerName, isScrapingSeries) {
    when {
      activeServerName.isNotBlank() && activeServerName != "تلقائي" -> activeServerName
      currentActiveServer != null -> currentActiveServer.name
      isScrapingSeries -> "تلقائي..."
      else -> "تلقائي"
    }
  }

  val showNameForWatched = seriesTitleForWatched.ifBlank {
    seriesStructure.seriesTitle.ifBlank { searchQuery }
  }

  val headerTitle = if (searchQuery.isNotBlank()) searchQuery else activePortal.displayNameArabic
  val headerSubtitle = activePortal.displayNameArabic
  val currentEpisodeFocusRequester = remember { FocusRequester() }
  val firstEpisodeFocusRequester = remember { FocusRequester() }
  val advancedToggleFocusRequester = remember { FocusRequester() }
  val hasCurrentEpisodeMatch = remember(seriesStructure.episodes, activeWatchPageUrl, currentUrl, seriesStructure.currentEpisodeNumber) {
    seriesStructure.episodes.any { ep ->
      activeWatchPageUrl == ep.url ||
        currentUrl == ep.url ||
        (seriesStructure.currentEpisodeNumber > 0 && ep.episodeNumber == seriesStructure.currentEpisodeNumber)
    }
  }
  val initialSheetFocusRequester = when {
    hasCurrentEpisodeMatch -> currentEpisodeFocusRequester
    seriesStructure.episodes.isNotEmpty() -> firstEpisodeFocusRequester
    else -> advancedToggleFocusRequester
  }

  AppBottomSheetContainer(
    title = headerTitle,
    subtitle = headerSubtitle,
    initialFocusRequester = initialSheetFocusRequester,
    onDismiss = onClosePanel,
    modifier = modifier,
    testTag = "watch_unified_bottom_sheet"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      // =====================================================================
      // 1. SEASON & EPISODES (FIRST — COMPACT & CLEAN)
      // =====================================================================
      if (seriesStructure.seasons.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "المواسم",
                color = AppColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "· الموسم ${seriesStructure.selectedSeasonNumber}".toWesternDigits(),
                color = AppColors.Accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
              )
            }
            if (seriesStructure.episodes.isNotEmpty()) {
              SheetChip(
                label = if (isCurrentEpisodeWatched) "تمت المشاهدة ✓" else "تحديد كمشاهد",
                isSelected = isCurrentEpisodeWatched,
                selectedColor = AppColors.Success,
                onClick = onToggleCurrentEpisodeWatched,
                testTag = "btn_side_panel_mark_watched"
              )
            }
          }

          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = 6
          ) {
            seriesStructure.seasons.forEach { season ->
              val isSelected = season.seasonNumber == seriesStructure.selectedSeasonNumber
              SheetChip(
                label = season.title.toWesternDigits(),
                isSelected = isSelected,
                onClick = { onSelectSeason(season) },
                testTag = "season_chip_${season.seasonNumber}"
              )
            }
          }
        }
      }

      // Episodes Section
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text(
              text = "الحلقات (${seriesStructure.episodes.size})".toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold
            )
            if (isScrapingSeries) {
              CircularProgressIndicator(
                color = AppColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp)
              )
            }
          }

          if (seriesStructure.seasons.isEmpty() && seriesStructure.episodes.isNotEmpty()) {
            SheetChip(
              label = if (isCurrentEpisodeWatched) "تمت المشاهدة ✓" else "تحديد كمشاهد",
              isSelected = isCurrentEpisodeWatched,
              selectedColor = AppColors.Success,
              onClick = onToggleCurrentEpisodeWatched,
              testTag = "btn_side_panel_mark_watched"
            )
          }
        }

        if (seriesStructure.episodes.isNotEmpty()) {
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            seriesStructure.episodes.forEachIndexed { epIdx, ep ->
              val isCurrentEp = activeWatchPageUrl == ep.url ||
                currentUrl == ep.url ||
                (seriesStructure.currentEpisodeNumber > 0 && ep.episodeNumber == seriesStructure.currentEpisodeNumber)
              val epWatchedKey = TvPreferencesRepository.buildEpisodeWatchedKey(
                showTitle = showNameForWatched,
                seasonNumber = ep.seasonNumber.coerceAtLeast(seriesStructure.selectedSeasonNumber.coerceAtLeast(1)),
                episodeNumber = ep.episodeNumber
              )
              val isWatchedEp = epWatchedKey.isNotBlank() && watchedEpisodes.contains(epWatchedKey)

              EpisodeNumberTile(
                episodeNumber = ep.episodeNumber,
                isCurrent = isCurrentEp,
                isWatched = isWatchedEp,
                onClick = { onSelectEpisode(ep) },
                modifier = Modifier
                  .then(if (isCurrentEp) Modifier.focusRequester(currentEpisodeFocusRequester) else Modifier)
                  .then(if (epIdx == 0 && !isCurrentEp) Modifier.focusRequester(firstEpisodeFocusRequester) else Modifier)
              )
            }
          }
        } else if (isScrapingSeries) {
          AppStatusState(
            message = "جاري تحميل الحلقات...",
            isLoading = true
          )
        } else {
          // Required exact message when a source returns nothing instead of 0
          Surface(
            color = AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(1.dp, AppColors.Border),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = "مفيش حلقات من المصدر ده، جرّب مصدر تاني",
                color = AppColors.TextSecondary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
              )
              AppOutlineButton(
                text = "تغيير المصدر",
                icon = AppIcons.Layers,
                borderColor = AppColors.Accent,
                contentColor = AppColors.Accent,
                onClick = { isAdvancedExpanded = true },
                testTag = "btn_empty_source_open_advanced"
              )
            }
          }
        }
      }

      HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

      // =====================================================================
      // 2. COLLAPSED "متقدم" SECTION (SOURCES, SERVER, QUALITY)
      // =====================================================================
      AppListRow(
        icon = AppIcons.Sliders,
        title = "متقدم",
        subtitle = "المصادر · السيرفر ($displayedServerLabel) · الجودة ($currentQuality)".toWesternDigits(),
        isActive = isAdvancedExpanded,
        showDivider = false,
        trailingContent = {
          Icon(
            imageVector = if (isAdvancedExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
            contentDescription = null,
            tint = if (isAdvancedExpanded) AppColors.Accent else AppColors.TextSecondary,
            modifier = Modifier.size(18.dp)
          )
        },
        onClick = { isAdvancedExpanded = !isAdvancedExpanded },
        modifier = Modifier.focusRequester(advancedToggleFocusRequester),
        testTag = "btn_toggle_advanced_player_sheet"
      )

      if (isAdvancedExpanded) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(AppRadius.CardShape)
            .background(AppColors.SurfaceAlt)
            .border(1.dp, AppColors.Border, AppRadius.CardShape)
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          // A. Sources (FlowRow)
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = "المصادر",
              color = AppColors.TextPrimary,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.Bold
            )

            val enabledPortals = remember { StreamingPortal.values().filter { it.isEnabled } }
            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
              maxItemsInEachRow = 3
            ) {
              enabledPortals.forEach { portal ->
                val count = portalResultsMap[portal]?.size ?: 0
                val label = if (count > 0) "${portal.displayNameArabic} ($count)" else portal.displayNameArabic
                SheetChip(
                  label = label.toWesternDigits(),
                  isSelected = selectedPortalTab == portal,
                  onClick = {
                    selectedPortalTab = portal
                    val cached = portalResultsMap[portal]
                    if (cached.isNullOrEmpty() && portal != activePortal) {
                      onSwitchPortalDirect(portal)
                    }
                  },
                  testTag = "portal_filter_chip_${portal.id}"
                )
              }
            }

            val itemsForSelectedPortal = portalResultsMap[selectedPortalTab] ?: emptyList()
            if (itemsForSelectedPortal.isNotEmpty()) {
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsForSelectedPortal.take(6).forEachIndexed { idx, resultItem ->
                  val isCurrentUrl = activeWatchPageUrl == resultItem.url || currentUrl == resultItem.url
                  AppListRow(
                    icon = if (isCurrentUrl) AppIcons.Check else AppIcons.Play,
                    title = resultItem.title,
                    subtitle = "${selectedPortalTab.displayNameArabic} · ${resultItem.type}",
                    isActive = isCurrentUrl,
                    showDivider = idx < itemsForSelectedPortal.take(6).lastIndex,
                    onClick = {
                      onSelectSearchResult(resultItem, selectedPortalTab)
                      onClosePanel()
                    },
                    testTag = "side_panel_src_${selectedPortalTab.id}_$idx"
                  )
                }
              }
            } else {
              AppOutlineButton(
                text = "بحث في ${selectedPortalTab.displayNameArabic}",
                icon = AppIcons.Search,
                onClick = {
                  onSwitchPortalDirect(selectedPortalTab)
                },
                modifier = Modifier.fillMaxWidth(),
                testTag = "btn_search_selected_portal"
              )
            }
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

          // B. Server Picker (Remembered per show)
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "السيرفر",
                color = AppColors.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "يُحفظ لهذا العمل",
                color = AppColors.TextSecondary,
                fontSize = 11.5.sp
              )
            }

            if (seriesStructure.watchServers.isNotEmpty()) {
              FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                maxItemsInEachRow = 3
              ) {
                seriesStructure.watchServers.forEachIndexed { idx, srv ->
                  val isSelected = (currentActiveServer != null && srv.id == currentActiveServer.id) ||
                    (currentUrl.isNotBlank() && srv.embedUrl == currentUrl)
                  SheetChip(
                    label = "#${idx + 1} ${srv.name}".toWesternDigits(),
                    isSelected = isSelected,
                    onClick = {
                      onSelectWatchServer(srv)
                      onClosePanel()
                    },
                    testTag = "side_panel_srv_${srv.id}"
                  )
                }
              }
            } else {
              Text(
                text = if (isScrapingSeries) "جاري فحص السيرفرات..." else "تلقائي (أفضل سيرفر متاح)",
                color = AppColors.TextSecondary,
                fontSize = 12.5.sp
              )
            }
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

          // C. Quality Picker (Remembered per show)
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "الجودة",
                color = AppColors.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "يُحفظ لهذا العمل",
                color = AppColors.TextSecondary,
                fontSize = 11.5.sp
              )
            }

            val realHeights = remember(detectedQualities) {
              detectedQualities
                .filter {
                  it.height > 0 &&
                    !it.id.equals(TvPreferencesRepository.QUALITY_LOWEST, ignoreCase = true) &&
                    !it.id.equals(TvPreferencesRepository.QUALITY_AUTO, ignoreCase = true)
                }
                .distinctBy { it.height }
                .sortedByDescending { it.height }
            }
            val qualityRows = remember(realHeights) {
              buildList {
                add(
                  VideoQualityOption(
                    id = TvPreferencesRepository.QUALITY_AUTO,
                    label = if (realHeights.isNotEmpty()) "تلقائي (أعلى ${realHeights.first().height}p)" else "تلقائي",
                    height = 0,
                    streamUrl = "",
                    isAuto = true
                  )
                )
                addAll(realHeights)
                add(
                  VideoQualityOption(
                    id = TvPreferencesRepository.QUALITY_LOWEST,
                    label = "توفير الباقة (أقل جودة متاحة)",
                    height = 0,
                    streamUrl = "",
                    isAuto = false
                  )
                )
              }
            }

            Column(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              qualityRows.forEach { qOption ->
                val isSelected = currentQuality.equals(qOption.id, ignoreCase = true)
                AppListRow(
                  icon = when {
                    qOption.isAuto -> AppIcons.Sliders
                    qOption.id == TvPreferencesRepository.QUALITY_LOWEST -> AppIcons.Zap
                    else -> AppIcons.Gauge
                  },
                  title = qOption.label.toWesternDigits(),
                  subtitle = when {
                    qOption.isAuto -> "اختيار الجودة حسب سرعة الاتصال"
                    qOption.id == TvPreferencesRepository.QUALITY_LOWEST -> "تثبيت أقل دقة لتوفير البيانات"
                    qOption.height >= 1080 -> "تثبيت دقة فائقة FHD"
                    qOption.height >= 720 -> "تثبيت دقة عالية HD"
                    else -> "تثبيت دقة قياسية SD"
                  },
                  isActive = isSelected,
                  showDivider = false,
                  trailingContent = if (isSelected) {
                    {
                      Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        tint = AppColors.Accent,
                        modifier = Modifier.size(18.dp)
                      )
                    }
                  } else null,
                  onClick = {
                    onSelectQuality(qOption)
                    onClosePanel()
                  },
                  testTag = "side_panel_quality_${qOption.id}"
                )
              }

              if (detectedQualities.isEmpty()) {
                Text(
                  text = "جاري فحص الجودات المتاحة لهذا السيرفر...".toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 12.5.sp
                )
              } else if (realHeights.size <= 1) {
                Text(
                  text = "هذا السيرفر يبث بجودة واحدة فقط — لتغيير الدقة جرّب سيرفر تاني من الأعلى",
                  color = AppColors.Warning,
                  fontSize = 12.sp,
                  modifier = Modifier.testTag("quality_single_variant_hint")
                )
              }
            }
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

          // D. Quick Actions (Subtitles, Refresh, Switch to Native Player)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppOutlineButton(
              text = "الترجمة",
              icon = AppIcons.Subtitles,
              onClick = {
                onClosePanel()
                onOpenSubtitles()
              },
              modifier = Modifier.weight(1f),
              testTag = "side_panel_subtitles_button"
            )
            AppOutlineButton(
              text = "تحديث",
              icon = AppIcons.Refresh,
              onClick = onRescrapePage,
              modifier = Modifier.weight(1f),
              testTag = "btn_rescrape_seasons_episodes"
            )
          }

          if (hasDetectedDirectStream && !isNativePlayerActive) {
            AppPrimaryButton(
              text = "التحويل للمشغل الأساسي",
              icon = AppIcons.Play,
              onClick = {
                onClosePanel()
                onSwitchToNativePlayer()
              },
              modifier = Modifier.fillMaxWidth(),
              testTag = "play_native_video_button"
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))
    }
  }
}

@Composable
private fun EpisodeNumberTile(
  episodeNumber: Int,
  isCurrent: Boolean,
  isWatched: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val interaction = remember { MutableInteractionSource() }
  val isFocused by interaction.collectIsFocusedAsState()

  val bgColor = when {
    isCurrent || isFocused -> AppColors.AccentSubtle
    else -> AppColors.SurfaceAlt
  }
  val borderColor = when {
    isFocused -> AppColors.AccentFocus
    isCurrent -> AppColors.Accent
    isWatched -> AppColors.Success.copy(alpha = 0.7f)
    else -> AppColors.Border
  }
  val borderWidth = if (isFocused || isCurrent) 2.dp else 1.dp
  val textColor = when {
    isCurrent || isFocused -> AppColors.Accent
    isWatched -> AppColors.Success
    else -> AppColors.TextPrimary
  }

  Surface(
    onClick = onClick,
    interactionSource = interaction,
    color = bgColor,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(borderWidth, borderColor),
    modifier = modifier
      .widthIn(min = 56.dp)
      .heightIn(min = 44.dp)
      .testTag("episode_card_$episodeNumber")
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Text(
        text = "$episodeNumber".toWesternDigits(),
        color = textColor,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false
      )
      if (isWatched) {
        Icon(
          imageVector = AppIcons.Check,
          contentDescription = "تمت المشاهدة",
          tint = if (isCurrent) AppColors.Accent else AppColors.Success,
          modifier = Modifier.size(13.dp)
        )
      }
    }
  }
}

@Composable
private fun SheetChip(
  label: String,
  isSelected: Boolean,
  onClick: () -> Unit,
  selectedColor: Color = AppColors.Accent,
  testTag: String? = null
) {
  val interaction = remember { MutableInteractionSource() }
  val isFocused by interaction.collectIsFocusedAsState()

  Surface(
    onClick = onClick,
    interactionSource = interaction,
    color = if (isSelected) AppColors.AccentSubtle else AppColors.Surface,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.Accent
        isSelected -> selectedColor
        else -> AppColors.Border
      }
    ),
    modifier = Modifier
      .heightIn(min = 44.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
      Text(
        text = label.toWesternDigits(),
        color = if (isSelected) selectedColor else AppColors.TextPrimary,
        fontSize = 13.sp,
        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}
