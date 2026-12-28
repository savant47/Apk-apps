package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SearchAndSubtitlesService
import com.example.data.TmdbEmbedProvider
import com.example.data.TmdbEmbedProviders
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Direct source sheet opened when pressing Play on a movie or episode in WorkDetailScreen.
 * - Shows all enabled TMDB providers immediately (never waits, never re-searches the film).
 * - Resolves the 3 portals lazily in the background and adds matches as they arrive with a loading state.
 * - Picking any TMDB provider or portal server plays it directly without asking the user to pick the film twice.
 */
@Composable
fun WorkDetailSourceSheet(
  title: String,
  searchQuery: String,
  year: String,
  tmdbId: Int,
  isMovie: Boolean,
  seasonNumber: Int,
  episodeNumber: Int,
  searchService: SearchAndSubtitlesService,
  onSelectTmdbProvider: (provider: TmdbEmbedProvider, embedUrl: String) -> Unit,
  onSelectPortalResult: (item: SearchResultItem) -> Unit,
  onDismiss: () -> Unit
) {
  BackHandler(onBack = onDismiss)

  val context = LocalContext.current
  val backFocusRequester = remember { FocusRequester() }
  val providersVer by TmdbEmbedProviders.stateVersion.collectAsState()

  val enabledTmdbProviders = remember(providersVer, tmdbId, isMovie, seasonNumber, episodeNumber) {
    TmdbEmbedProviders.getEnabledStates(
      context = context,
      tmdbId = tmdbId,
      isMovie = isMovie,
      season = seasonNumber.coerceAtLeast(1),
      episode = episodeNumber.coerceAtLeast(1)
    )
  }

  val mediaType = if (isMovie) "movie" else "tv"
  val enabledPortals = remember(mediaType) {
    SearchAndSubtitlesService.resolveSearchPortals(mediaType = mediaType).filter { it.isEnabled }
  }

  var isResolvingPortals by remember(tmdbId, seasonNumber, episodeNumber) { mutableStateOf(true) }
  var portalResults by remember(tmdbId, seasonNumber, episodeNumber) {
    mutableStateOf<List<Pair<StreamingPortal, SearchResultItem>>>(emptyList())
  }

  LaunchedEffect(tmdbId, searchQuery, mediaType, year, seasonNumber, episodeNumber) {
    if (searchQuery.isBlank() || enabledPortals.isEmpty()) {
      isResolvingPortals = false
      return@LaunchedEffect
    }
    isResolvingPortals = true
    val accumulated = ArrayList<Pair<StreamingPortal, SearchResultItem>>()
    try {
      withContext(Dispatchers.IO) {
        searchService.searchAllPortalsProgressive(
          query = searchQuery,
          mediaType = mediaType,
          targetSeason = if (isMovie) 0 else seasonNumber.coerceAtLeast(1),
          targetEpisode = if (isMovie) 0 else episodeNumber.coerceAtLeast(1),
          targetYear = year,
          targetTmdbId = tmdbId
        ) { portal, items ->
          val best = items.firstOrNull()
          if (best != null && enabledPortals.contains(portal)) {
            withContext(Dispatchers.Main) {
              accumulated.add(portal to best)
              portalResults = accumulated.toList()
            }
          }
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
    } finally {
      isResolvingPortals = false
    }
  }

  val subtitleText = buildString {
    if (isMovie) {
      append("فيلم")
    } else {
      append("الموسم ${seasonNumber.coerceAtLeast(1)} • الحلقة ${episodeNumber.coerceAtLeast(1)}")
    }
    if (year.isNotBlank()) append(" • $year")
  }.toWesternDigits()

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("work_detail_source_sheet")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "اختر المصدر: $title",
          subtitle = subtitleText,
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "work_source_sheet_header"
        )

        LazyColumn(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          // 1. Portal results resolving lazily in the background
          item(key = "portal_sources_header") {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              AppGroupLabel(text = "البوابات (${portalResults.size})".toWesternDigits())
              if (isResolvingPortals) {
                Row(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                  )
                  Text(
                    text = "جاري البحث...",
                    color = AppColors.TextSecondary,
                    fontSize = 11.sp
                  )
                }
              }
            }
          }

          if (portalResults.isNotEmpty()) {
            item(key = "portal_sources_list") {
              AppCardContainer {
                portalResults.forEachIndexed { idx, (portal, item) ->
                  AppListRow(
                    icon = AppIcons.Play,
                    title = portal.displayNameArabic,
                    subtitle = item.title,
                    badgeText = "مباشر",
                    showDivider = idx < portalResults.lastIndex,
                    onClick = {
                      onDismiss()
                      onSelectPortalResult(item)
                    },
                    testTag = "source_sheet_portal_${portal.id}"
                  )
                }
              }
            }
          } else if (!isResolvingPortals) {
            item(key = "portal_sources_empty") {
              Text(
                text = "لم تتوفر نتائج من البوابات الثلاث لهذا العمل. اختر أحد مصادر TMDB بالأسفل.",
                color = AppColors.TextSecondary,
                fontSize = 12.sp
              )
            }
          }

          item(key = "sources_divider") {
            HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
          }

          // 2. All enabled TMDB providers shown immediately
          item(key = "tmdb_sources_header") {
            AppGroupLabel(text = "مصادر TMDB المفعّلة (${enabledTmdbProviders.size})".toWesternDigits())
          }

          item(key = "tmdb_sources_list") {
            AppCardContainer {
              enabledTmdbProviders.forEachIndexed { idx, st ->
                val p = st.provider
                val failed = st.failedForCurrentEpisode
                val subText = buildString {
                  append("نجاح: ${st.successCount}")
                  if (failed) append(" • فشل لهذه الحلقة")
                }.toWesternDigits()
                AppListRow(
                  icon = AppIcons.Film,
                  title = p.displayName,
                  subtitle = subText,
                  badgeText = if (failed) "فشل" else null,
                  showDivider = idx < enabledTmdbProviders.lastIndex,
                  onClick = {
                    val builtUrl = p.buildUrl(
                      tmdbId = tmdbId,
                      isMovie = isMovie,
                      season = seasonNumber.coerceAtLeast(1),
                      episode = episodeNumber.coerceAtLeast(1)
                    )
                    if (builtUrl.isNotBlank()) {
                      onDismiss()
                      onSelectTmdbProvider(p, builtUrl)
                    }
                  },
                  testTag = "source_sheet_tmdb_${p.id}"
                )
              }
            }
          }
        }
      }
    }
  }
}
