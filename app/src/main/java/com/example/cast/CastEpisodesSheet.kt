package com.example.cast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.AppBottomSheetContainer
import com.example.ui.AppCardContainer
import com.example.ui.AppIcons
import com.example.ui.AppListRow
import com.example.ui.AppSegmentedSwitch
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits

/**
 * Lightweight, D-pad-focusable Episodes & Servers bottom sheet rendered directly above
 * autonomous TV Cast playback so remote navigation never touches WebView.
 */
@Composable
fun CastEpisodesAndServersSheet(
  session: CastTvPlaybackSession,
  onSelectEpisode: (CastEpisodeSummary) -> Unit,
  onSelectServer: (CastAlternativeServer, Int) -> Unit,
  onDismiss: () -> Unit
) {
  val hasEpisodes = session.episodes.isNotEmpty()
  val hasServers = session.alternativeServers.isNotEmpty()
  var selectedTab by remember(hasEpisodes) { mutableIntStateOf(if (hasEpisodes) 0 else 1) }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    AppBottomSheetContainer(
      title = session.normalizedShowTitle.ifBlank { session.title },
      subtitle = if (session.isSeriesSession && session.seasonNumber > 0) {
        "الموسم ${session.seasonNumber} • الحلقة ${session.episodeNumber}".toWesternDigits()
      } else {
        "التحكم في السيرفر والمصادر"
      },
      onDismiss = onDismiss,
      testTag = "cast_episodes_servers_sheet"
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        if (hasEpisodes && hasServers) {
          AppSegmentedSwitch(
            options = listOf(
              "الحلقات (${session.episodes.size})".toWesternDigits(),
              "السيرفرات (${session.alternativeServers.size})".toWesternDigits()
            ),
            selectedIndex = selectedTab,
            onSelect = { selectedTab = it },
            testTagPrefix = "cast_ep_srv_tab"
          )
        }

        AppCardContainer {
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 320.dp)
          ) {
            if (selectedTab == 0 && hasEpisodes) {
              itemsIndexed(session.episodes, key = { idx, ep -> "${ep.number}_$idx" }) { idx, ep ->
                val isCurrent = ep.number == session.episodeNumber
                val label = ep.title.ifBlank { "الحلقة ${ep.number}" }.toWesternDigits()
                AppListRow(
                  icon = if (isCurrent) AppIcons.Play else AppIcons.ListEpisodes,
                  iconTint = if (isCurrent) AppColors.Accent else AppColors.TextSecondary,
                  title = label,
                  subtitle = if (isCurrent) "تُعرض الآن" else "اضغط للتشغيل على الشاشة",
                  badgeText = if (isCurrent) "الحالية" else "ح${ep.number}".toWesternDigits(),
                  isActive = isCurrent,
                  showDivider = idx < session.episodes.lastIndex,
                  onClick = {
                    onDismiss()
                    onSelectEpisode(ep)
                  },
                  testTag = "cast_ep_row_${ep.number}"
                )
              }
            } else if (hasServers) {
              itemsIndexed(session.alternativeServers, key = { idx, srv -> "${srv.name}_$idx" }) { idx, srv ->
                val isCurrent = idx == session.activeServerIndex ||
                  (session.activeServerName.isNotBlank() && srv.name.equals(session.activeServerName, ignoreCase = true))
                AppListRow(
                  icon = AppIcons.Server,
                  iconTint = if (isCurrent) AppColors.Accent else AppColors.TextSecondary,
                  title = srv.name.ifBlank { "سيرفر ${idx + 1}" }.toWesternDigits(),
                  subtitle = if (isCurrent) "السيرفر النشط" else "التبديل إلى هذا السيرفر",
                  badgeText = if (isCurrent) "نشط" else null,
                  isActive = isCurrent,
                  showDivider = idx < session.alternativeServers.lastIndex,
                  onClick = {
                    onDismiss()
                    onSelectServer(srv, idx)
                  },
                  testTag = "cast_srv_row_$idx"
                )
              }
            }
          }
        }
      }
    }
  }
}
