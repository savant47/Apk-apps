package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.SearchHistoryEntry
import com.example.model.HistoryEntry
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun HistoryDialog(
  history: List<HistoryEntry>,
  onSelectEntry: (HistoryEntry) -> Unit,
  onRemoveEntry: (String) -> Unit,
  onClearHistory: () -> Unit,
  onDismiss: () -> Unit
) {
  var menuEntry by remember { mutableStateOf<HistoryEntry?>(null) }

  BackHandler(onBack = {
    if (menuEntry != null) menuEntry = null else onDismiss()
  })

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("history_screen")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "السجل",
          subtitle = "${history.size} عنصر".toWesternDigits(),
          onBack = onDismiss,
          trailingAction = if (history.isNotEmpty()) {
            {
              AppOutlineButton(
                text = "مسح الكل",
                icon = AppIcons.Trash,
                borderColor = AppColors.Danger,
                contentColor = AppColors.Danger,
                onClick = onClearHistory,
                testTag = "clear_history_btn"
              )
            }
          } else null,
          testTag = "history_header"
        )

        if (history.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
          ) {
            AppStatusState(
              message = "لا يوجد سجل مشاهدة بعد",
              icon = AppIcons.Clock,
              testTag = "history_empty_state"
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            items(history, key = { it.id }) { entry ->
              val epSubtitle = when {
                entry.isSeries && entry.seasonNumber > 0 && entry.episodeNumber > 0 -> {
                  val code = "S${entry.seasonNumber.toString().padStart(2, '0')}E${entry.episodeNumber.toString().padStart(2, '0')}"
                  "الموسم ${entry.seasonNumber} · الحلقة ${entry.episodeNumber} ($code)".toWesternDigits()
                }
                entry.isSeries && entry.seasonNumber > 0 -> {
                  "الموسم ${entry.seasonNumber}".toWesternDigits()
                }
                else -> ""
              }

              AppPosterListCard(
                title = entry.title,
                subtitle = epSubtitle,
                metaLine = entry.portal.displayNameArabic,
                onClick = { onSelectEntry(entry) },
                onLongClick = { menuEntry = entry },
                testTag = "history_card_${entry.id}"
              )
            }
          }
        }
      }

      menuEntry?.let { entry ->
        AppLongPressMenuSheet(
          title = entry.title,
          subtitle = entry.portal.displayNameArabic,
          actions = listOf(
            AppMenuAction(
              label = "تشغيل",
              icon = AppIcons.Play,
              onClick = { onSelectEntry(entry) }
            ),
            AppMenuAction(
              label = "حذف من السجل",
              icon = AppIcons.Trash,
              isDestructive = true,
              onClick = { onRemoveEntry(entry.id) }
            )
          ),
          onDismiss = { menuEntry = null }
        )
      }
    }
  }
}

@Composable
fun SearchHistoryDialog(
  history: List<SearchHistoryEntry>,
  onSelectQuery: (String) -> Unit,
  onDeleteQuery: (String) -> Unit,
  onClearAll: () -> Unit,
  onDismiss: () -> Unit
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(AppColors.Background)
          .statusBarsPadding()
          .navigationBarsPadding()
          .testTag("search_history_screen")
      ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "سجل البحث",
          subtitle = "${history.size} بحث سابق".toWesternDigits(),
          onBack = onDismiss,
          trailingAction = if (history.isNotEmpty()) {
            {
              AppOutlineButton(
                text = "مسح الكل",
                icon = AppIcons.Trash,
                borderColor = AppColors.Danger,
                contentColor = AppColors.Danger,
                onClick = onClearAll,
                testTag = "clear_search_history_btn"
              )
            }
          } else null,
          testTag = "search_history_header"
        )

        if (history.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
          ) {
            AppStatusState(
              message = "لا توجد عمليات بحث سابقة",
              icon = AppIcons.History,
              testTag = "search_history_empty_state"
            )
          }
        } else {
          LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            items(history, key = { it.query }) { item ->
              Surface(
                onClick = { onSelectQuery(item.query) },
                color = AppColors.SurfaceAlt,
                shape = AppRadius.CardShape,
                border = BorderStroke(1.dp, AppColors.Border),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("search_history_item_${item.query.hashCode()}")
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                  ) {
                    Icon(
                      imageVector = AppIcons.Search,
                      contentDescription = null,
                      tint = AppColors.Accent,
                      modifier = Modifier.size(18.dp)
                    )
                    Text(
                      text = item.query,
                      color = AppColors.TextPrimary,
                      fontSize = 14.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  }

                  IconButton(
                    onClick = { onDeleteQuery(item.query) },
                    modifier = Modifier
                      .size(36.dp)
                      .testTag("btn_delete_search_history_${item.query.hashCode()}")
                  ) {
                    Icon(
                      imageVector = AppIcons.Close,
                      contentDescription = "حذف من السجل",
                      tint = AppColors.TextSecondary,
                      modifier = Modifier.size(16.dp)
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
}

