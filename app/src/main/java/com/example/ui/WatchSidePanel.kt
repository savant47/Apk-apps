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
  seriesStructure: ScrapedSeriesStructure,
  isScrapingSeries: Boolean,
  onSelectSeason: (ScrapedSeasonItem) -> Unit,
  onSelectEpisode: (ScrapedEpisodeItem) -> Unit,
  onRescrapePage: () -> Unit,
  onOpenGearSettings: (() -> Unit)? = null,
  onClosePanel: () -> Unit,
  watchedEpisodes: Set<String> = emptySet(),
  seriesTitleForWatched: String = "",
  isCurrentEpisodeWatched: Boolean = false,
  onToggleCurrentEpisodeWatched: () -> Unit = {},
  modifier: Modifier = Modifier
) {
  val showNameForWatched = seriesTitleForWatched.ifBlank {
    seriesStructure.seriesTitle.ifBlank { searchQuery }
  }

  val boundTitle = com.example.data.Bug407Helpers.cleanShowTitleForBind(showNameForWatched)
  val headerTitle = com.example.data.Bug407Helpers.resolveBoundSheetTitle(boundTitle, activePortal.displayNameArabic)
  val headerSubtitle = activePortal.displayNameArabic
  LaunchedEffect(activePortal, headerTitle, seriesStructure.watchServers.size, seriesStructure.seasons.size) {
    com.example.data.AppDiagnosticsLogger.log(
      "SHEET_OPEN",
      "[SHEET_OPEN] portal=${activePortal.id} title='$headerTitle' servers=${seriesStructure.watchServers.size} seasons=${seriesStructure.seasons.size}"
    )
  }
  val currentEpisodeFocusRequester = remember { FocusRequester() }
  val firstEpisodeFocusRequester = remember { FocusRequester() }
  val emptyRetryFocusRequester = remember { FocusRequester() }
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
    else -> emptyRetryFocusRequester
  }

  AppBottomSheetContainer(
    title = headerTitle,
    subtitle = headerSubtitle,
    initialFocusRequester = initialSheetFocusRequester,
    onDismiss = onClosePanel,
    modifier = modifier,
    testTag = "watch_unified_bottom_sheet"
  ) {
    val episodesSheetScrollState = rememberScrollState()
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 520.dp)
        .verticalScroll(episodesSheetScrollState)
        .mouseDragScrollVertical(episodesSheetScrollState),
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
              Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                AppOutlineButton(
                  text = "تحديث الحلقات",
                  icon = AppIcons.Refresh,
                  onClick = onRescrapePage,
                  modifier = Modifier.focusRequester(emptyRetryFocusRequester),
                  testTag = "btn_rescrape_seasons_episodes"
                )
                if (onOpenGearSettings != null) {
                  AppOutlineButton(
                    text = "تغيير المصدر",
                    icon = AppIcons.Settings,
                    borderColor = AppColors.Accent,
                    contentColor = AppColors.Accent,
                    onClick = {
                      onClosePanel()
                      onOpenGearSettings()
                    },
                    testTag = "btn_empty_source_open_gear"
                  )
                }
              }
            }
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
