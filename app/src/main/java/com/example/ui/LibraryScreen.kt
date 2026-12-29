package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.model.HistoryEntry
import com.example.data.LocalLibraryStore
import com.example.data.TmdbWorkSummary
import com.example.data.TvPreferencesRepository
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * مكتبتي (Library) screen:
 * - Saved works (bookmarked TMDB items).
 * - Continue watching (reads existing repository.historyFlow, keyed/deduplicated by TMDB id).
 * - Search history (reads existing repository.searchHistoryFlow).
 */
@Composable
fun LibraryScreen(
  repository: TvPreferencesRepository,
  onOpenWork: (TmdbWorkSummary) -> Unit,
  onResumeHistory: (HistoryEntry) -> Unit,
  onSearchQuery: (String) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  LaunchedEffect(Unit) {
    LocalLibraryStore.ensureLoaded(context)
  }

  val bookmarks by LocalLibraryStore.bookmarksFlow.collectAsState()
  val tmdbMap by LocalLibraryStore.tmdbMapFlow.collectAsState()
  val history by repository.historyFlow.collectAsState()
  val searchHistory by repository.searchHistoryFlow.collectAsState()

  // Deduplicate continue watching by TMDB id (falling back to normalized title key when unmapped)
  val continueWatching = remember(history, tmdbMap) {
    val seenKeys = HashSet<String>()
    history
      .filter { it.url.isNotBlank() }
      .filter { entry ->
        val mappedTmdbId = LocalLibraryStore.lookupTmdbId(entry.title)
        val key = if (mappedTmdbId > 0) "tmdb:$mappedTmdbId" else "title:${LocalLibraryStore.normalizeTitleKey(entry.title)}"
        seenKeys.add(key)
      }
      .take(20)
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("library_screen")
    ) {
      AppFullScreenHeader(
        title = "مكتبتي",
        subtitle = "المحفوظات • كمّل مشاهدة • سجل البحث",
        onBack = onBack,
        testTag = "library_header"
      )

      val libListState = rememberLazyListState()
      LazyColumn(
        state = libListState,
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .mouseDragScrollVertical(libListState),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
      ) {
        // 1. Saved works
        item(key = "lib_saved_header") {
          AppGroupLabel(text = "الأعمال المحفوظة (${bookmarks.size})".toWesternDigits())
        }
        if (bookmarks.isEmpty()) {
          item(key = "lib_saved_empty") {
            Text(
              text = "لا توجد أعمال محفوظة بعد. اضغط حفظ من صفحة أي فيلم أو مسلسل.",
              color = AppColors.TextSecondary,
              fontSize = 13.sp
            )
          }
        } else {
          item(key = "lib_saved_row") {
            val savedRowState = rememberLazyListState()
            LazyRow(
              state = savedRowState,
              modifier = Modifier.mouseDragScrollHorizontal(savedRowState),
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              items(bookmarks, key = { "saved_${it.tmdbId}" }) { work ->
                LibraryPosterCard(work = work, onClick = { onOpenWork(work) })
              }
            }
          }
        }

        // 2. Continue Watching (keyed by TMDB id where mapped)
        item(key = "lib_cw_header") {
          AppGroupLabel(text = "كمّل مشاهدة (${continueWatching.size})".toWesternDigits())
        }
        if (continueWatching.isEmpty()) {
          item(key = "lib_cw_empty") {
            Text(
              text = "لا يوجد سجل متابعة حالياً.",
              color = AppColors.TextSecondary,
              fontSize = 13.sp
            )
          }
        } else {
          items(continueWatching, key = { "cw_${it.id}" }) { entry ->
            val mappedTmdb = LocalLibraryStore.lookupTmdbId(entry.title)
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(AppRadius.CardShape)
                .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
                .border(
                  width = if (isFocused) 2.dp else 1.dp,
                  color = if (isFocused) AppColors.AccentFocus else AppColors.Border,
                  shape = AppRadius.CardShape
                )
                .focusable(interactionSource = interactionSource)
                .clickable(
                  interactionSource = interactionSource,
                  indication = null,
                  onClick = { onResumeHistory(entry) }
                )
                .padding(12.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
              ) {
                Text(
                  text = entry.title.toWesternDigits(),
                  color = AppColors.TextPrimary,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildString {
                  if (entry.seasonNumber > 0 && entry.episodeNumber > 0) {
                    append("S${entry.seasonNumber}E${entry.episodeNumber}")
                  }
                  if (mappedTmdb > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("TMDB #$mappedTmdb")
                  }
                }
                if (subtitle.isNotBlank()) {
                  Text(
                    text = subtitle.toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 11.sp
                  )
                }
              }
            }
          }
        }

        // 3. Search history
        item(key = "lib_search_header") {
          AppGroupLabel(text = "سجل البحث (${searchHistory.size})".toWesternDigits())
        }
        if (searchHistory.isEmpty()) {
          item(key = "lib_search_empty") {
            Text(
              text = "لا يوجد سجل بحث بعد.",
              color = AppColors.TextSecondary,
              fontSize = 13.sp
            )
          }
        } else {
          items(searchHistory.take(25), key = { "sh_${it.query}_${it.ts}" }) { item ->
            val interactionSource = remember { MutableInteractionSource() }
            val isFocused by interactionSource.collectIsFocusedAsState()
            Surface(
              color = if (isFocused) AppColors.AccentSubtle else AppColors.Surface,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) AppColors.AccentFocus else AppColors.Border
              ),
              modifier = Modifier
                .fillMaxWidth()
                .focusable(interactionSource = interactionSource)
                .clickable(
                  interactionSource = interactionSource,
                  indication = null,
                  onClick = { onSearchQuery(item.query) }
                )
            ) {
              Text(
                text = item.query,
                color = AppColors.TextPrimary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LibraryPosterCard(
  work: TmdbWorkSummary,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Column(
    modifier = Modifier
      .width(118.dp)
      .clip(AppRadius.CardShape)
      .background(AppColors.Surface)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = if (isFocused) AppColors.AccentFocus else AppColors.Border,
        shape = AppRadius.CardShape
      )
      .focusable(interactionSource = interactionSource)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(2f / 3f)
        .background(AppColors.SurfaceAlt)
    ) {
      if (work.posterUrl.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(work.posterUrl)
            .crossfade(false)
            .build(),
          contentDescription = work.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
    }
    Text(
      text = work.title,
      color = AppColors.TextPrimary,
      fontSize = 12.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(6.dp)
    )
  }
}
