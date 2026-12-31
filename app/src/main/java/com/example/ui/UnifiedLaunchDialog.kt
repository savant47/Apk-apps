package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.UnifiedPrepSession
import com.example.data.UnifiedPreparedCandidate
import com.example.data.UnifiedSourcePrepCoordinator
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.VideoQualityOption
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Pure presentation helper describing which sections [UnifiedLaunchDialog] shows.
 */
object UnifiedLaunchDialogSpec {
  fun showsSeasonEpisodePicker(isMovie: Boolean): Boolean = !isMovie
  fun defaultQualityId(qualities: List<VideoQualityOption>, savedPreference: String): String {
    val pref = savedPreference.trim().lowercase()
    if (pref.isNotBlank() && pref != "lowest" && pref != "data_saver") {
      qualities.firstOrNull { it.id.equals(pref, ignoreCase = true) }?.let { return it.id }
    }
    return qualities.firstOrNull { !it.isAuto }?.id ?: qualities.firstOrNull()?.id ?: "lowest"
  }
}

/**
 * Part 1 Unified Launch Dialog:
 * - Loading state shows strictly: `جاري تجهيز المصادر والجودات...` (no portal lists).
 * - Movie: ONLY real extracted qualities (`تلقائي` + actual list), `تشغيل`, collapsed `تغيير المصدر / السيرفر` toggle.
 * - Series: season + episode (merged TMDB + portal) + real extracted qualities, `تشغيل`, collapsed source toggle.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedLaunchDialog(
  title: String,
  isMovie: Boolean,
  isLoading: Boolean,
  session: UnifiedPrepSession?,
  seasons: List<ScrapedSeasonItem>,
  episodes: List<ScrapedEpisodeItem>,
  selectedSeason: Int,
  selectedEpisode: Int,
  selectedQualityId: String,
  onSelectSeason: (Int) -> Unit,
  onSelectEpisode: (Int) -> Unit,
  onSelectQuality: (String) -> Unit,
  onSelectCandidate: (UnifiedPreparedCandidate) -> Unit,
  onExpandSources: () -> Unit,
  onPlay: () -> Unit,
  onDismiss: () -> Unit
) {
  val primaryFocus = remember { FocusRequester() }
  var sourceToggleExpanded by remember { mutableStateOf(false) }

  TvOverlayFocusTrap(
    initialFocusRequester = primaryFocus,
    fallbackFocusRequester = primaryFocus,
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.78f)),
    contentAlignment = Alignment.Center
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.7f)),
        modifier = Modifier
          .fillMaxWidth(0.92f)
          .widthIn(max = 520.dp)
          .padding(16.dp)
      ) {
        if (isLoading) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
          ) {
            CircularProgressIndicator(
              color = AppColors.Accent,
              strokeWidth = 3.dp,
              modifier = Modifier.size(32.dp)
            )
            Text(
              text = UnifiedSourcePrepCoordinator.LOADING_TITLE_AR,
              color = AppColors.TextPrimary,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              textAlign = TextAlign.Center
            )
          }
        } else {
          val winner = session?.winner
          val qualities = winner?.qualities.orEmpty()
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
          ) {
            Text(
              text = title,
              color = AppColors.TextPrimary,
              fontSize = 18.sp,
              fontWeight = FontWeight.ExtraBold,
              maxLines = 2
            )

            if (UnifiedLaunchDialogSpec.showsSeasonEpisodePicker(isMovie)) {
              if (seasons.isNotEmpty()) {
                AppGroupLabel(text = "الموسم")
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  seasons.forEach { s ->
                    SheetChoiceChip(
                      label = s.title.ifBlank { "الموسم ${s.seasonNumber}" }.toWesternDigits(),
                      selected = selectedSeason == s.seasonNumber,
                      onClick = { onSelectSeason(s.seasonNumber) }
                    )
                  }
                }
              }
              if (episodes.isNotEmpty()) {
                AppGroupLabel(text = "الحلقة")
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  episodes.forEach { ep ->
                    SheetChoiceChip(
                      label = "ح ${ep.episodeNumber}".toWesternDigits(),
                      selected = selectedEpisode == ep.episodeNumber,
                      onClick = { onSelectEpisode(ep.episodeNumber) }
                    )
                  }
                }
              }
            }

            AppGroupLabel(text = "الجودة")
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              SheetChoiceChip(
                label = "تلقائي",
                selected = selectedQualityId.equals("auto", ignoreCase = true) || selectedQualityId == "lowest",
                onClick = { onSelectQuality("lowest") }
              )
              qualities.filterNot { it.isAuto }.forEach { q ->
                SheetChoiceChip(
                  label = q.label.toWesternDigits(),
                  selected = selectedQualityId == q.id,
                  onClick = { onSelectQuality(q.id) }
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              AppPrimaryButton(
                text = "تشغيل",
                icon = AppIcons.Play,
                enabled = winner != null,
                onClick = onPlay,
                modifier = Modifier
                  .weight(1f)
                  .focusRequester(primaryFocus)
              )
              AppOutlineButton(
                text = "إلغاء",
                onClick = onDismiss,
                modifier = Modifier.weight(0.6f)
              )
            }

            // Collapsed source/server toggle at the bottom (lazy expansion on demand)
            AppOutlineButton(
              text = if (sourceToggleExpanded) "إخفاء المصادر / السيرفرات" else "تغيير المصدر / السيرفر",
              onClick = {
                sourceToggleExpanded = !sourceToggleExpanded
                if (sourceToggleExpanded) onExpandSources()
              },
              modifier = Modifier.fillMaxWidth()
            )
            if (sourceToggleExpanded && session != null) {
              val allCandidates = UnifiedSourcePrepCoordinator.CASCADE_ORDER.flatMap { p ->
                session.candidatesByPortal[p].orEmpty()
              }
              if (allCandidates.isNotEmpty()) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  allCandidates.forEach { cand ->
                    val isCurrent = winner?.server?.embedUrl == cand.server.embedUrl
                    SheetChoiceChip(
                      label = "${cand.portal.displayNameArabic} • ${cand.server.name}",
                      selected = isCurrent,
                      onClick = { onSelectCandidate(cand) }
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
