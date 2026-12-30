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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.Bookmark
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits

@Composable
fun FavoritesDialog(
  bookmarks: List<Bookmark>,
  onSelectBookmark: (Bookmark) -> Unit,
  onRemoveBookmark: (String) -> Unit,
  onDismiss: () -> Unit
) {
  var menuBookmark by remember { mutableStateOf<Bookmark?>(null) }
  val backFocusRequester = remember { FocusRequester() }
  val firstItemFocusRequester = remember { FocusRequester() }

  BackHandler(onBack = {
    if (menuBookmark != null) menuBookmark = null else onDismiss()
  })

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = if (bookmarks.isNotEmpty()) firstItemFocusRequester else backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      isTrapActive = menuBookmark == null,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("favorites_screen")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "المفضلة",
          subtitle = "${bookmarks.size} عنصر".toWesternDigits(),
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "favorites_header"
        )

        if (bookmarks.isEmpty()) {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
          ) {
            AppStatusState(
              message = "لا توجد عناصر في المفضلة بعد",
              icon = AppIcons.Bookmark,
              testTag = "favorites_empty_state"
            )
          }
        } else {
          val favoritesListState = rememberLazyListState()
          LazyColumn(
            state = favoritesListState,
            modifier = Modifier
              .fillMaxSize()
              .universalVerticalMouseScroll(favoritesListState),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            itemsIndexed(bookmarks, key = { _, item -> item.id }) { idx, item ->
              val favMeta = if (item.preferredServerName.isNotBlank()) {
                "${item.portal.displayNameArabic} • ${item.preferredServerName}"
              } else {
                item.portal.displayNameArabic
              }
              AppPosterListCard(
                title = item.title,
                metaLine = favMeta,
                onClick = {
                  onSelectBookmark(item)
                  onDismiss()
                },
                onLongClick = { menuBookmark = item },
                modifier = if (idx == 0) Modifier.focusRequester(firstItemFocusRequester) else Modifier,
                testTag = "favorite_card_${item.id}"
              )
            }
          }
        }
      }

      menuBookmark?.let { item ->
        AppLongPressMenuSheet(
          title = item.title,
          subtitle = item.portal.displayNameArabic,
          actions = listOf(
            AppMenuAction(
              label = "فتح",
              icon = AppIcons.Play,
              onClick = {
                onSelectBookmark(item)
                onDismiss()
              }
            ),
            AppMenuAction(
              label = "إزالة من المفضلة",
              icon = AppIcons.Trash,
              isDestructive = true,
              onClick = { onRemoveBookmark(item.id) }
            )
          ),
          onDismiss = { menuBookmark = null }
        )
      }
    }
  }
}
