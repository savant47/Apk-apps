package com.example.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDiagnosticsLogger
import com.example.data.SearchAndSubtitlesService
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Direct source sheet opened when pressing Play on a movie or episode in WorkDetailScreen.
 * Shows ONLY the three built-in portals (TopCinema, Akwam, WatchSeries), strictly deduplicated
 * so no portal ever appears twice, resolving them lazily in the background.
 * Filters out portal home/search/synthetic fallback URLs so a server tap plays the actual title.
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
  onSelectPortalResult: (item: SearchResultItem) -> Unit,
  onDismiss: () -> Unit
) {
  BackHandler(onBack = onDismiss)

  val backFocusRequester = remember { FocusRequester() }
  val mediaType = if (isMovie) "movie" else "tv"

  // Single source of truth: TopCinema -> Akwam -> EgyBest -> WatchSeries (enabled & deduplicated).
  val enabledPortals = remember {
    com.example.data.PlaybackFailoverSession.enabledSourceOrder().distinct()
  }

  var retryNonce by remember { mutableIntStateOf(0) }
  var isResolvingPortals by remember(tmdbId, seasonNumber, episodeNumber, retryNonce) { mutableStateOf(true) }
  var portalResults by remember(tmdbId, seasonNumber, episodeNumber, retryNonce) {
    mutableStateOf<List<Pair<StreamingPortal, SearchResultItem>>>(emptyList())
  }

  LaunchedEffect(tmdbId, searchQuery, mediaType, year, seasonNumber, episodeNumber, retryNonce) {
    if (searchQuery.isBlank() || enabledPortals.isEmpty()) {
      isResolvingPortals = false
      return@LaunchedEffect
    }
    isResolvingPortals = true
    val seenPortals = HashSet<StreamingPortal>()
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
          if (!enabledPortals.contains(portal)) return@searchAllPortalsProgressive
          // Never accept portal home/search pages, synthetic fallback entries, wrong titles, or wrong episodes.
          val validCandidates = items.filter { cand ->
            val u = cand.url.trim().lowercase()
            if (portal == StreamingPortal.EGYBEST && !com.example.data.EgyBestClient.isRealTitleUrl(cand.url)) {
              return@filter false
            }
            val titleMatch = com.example.data.StrictTitleMatcher.match(
              query = searchQuery,
              candidateTitle = cand.title,
              queryYear = year,
              candidateYear = cand.year
            )
            if (!titleMatch.accepted) {
              AppDiagnosticsLogger.log(
                "TITLE_MATCH",
                "[TITLE_MATCH] portal=${portal.id} query='$searchQuery' candidate='${cand.title}' rule=${titleMatch.rule} rejected"
              )
              return@filter false
            }
            !SearchAndSubtitlesService.isSyntheticFallbackResult(cand) &&
              u.startsWith("http") &&
              !u.contains("/search") &&
              !u.endsWith("/home") &&
              !u.endsWith("/home1/?") &&
              !u.endsWith("/home1/")
          }
          val realMatch = if (!isMovie && portal == StreamingPortal.EGYBEST) {
            val reqS = seasonNumber.coerceAtLeast(1)
            val reqE = episodeNumber.coerceAtLeast(1)
            // Prefer exact requested (S, E), then a general series page with no episode tag; never play a wrong episode.
            validCandidates.firstOrNull { cand ->
              val (s, e) = com.example.data.EgyBestClient.parseSeasonEpisodeFromUrl(cand.url)
              (s == null || s == reqS) && e == reqE
            } ?: validCandidates.firstOrNull { cand ->
              val (_, e) = com.example.data.EgyBestClient.parseSeasonEpisodeFromUrl(cand.url)
              e == null
            }
          } else {
            validCandidates.firstOrNull()
          }
          if (realMatch != null && seenPortals.add(portal)) {
            AppDiagnosticsLogger.log(
              "PortalSourceSheet",
              "[PORTAL_SOURCE_RESOLVED] portal=${portal.id} url=${realMatch.url}"
            )
            withContext(Dispatchers.Main) {
              accumulated.add(portal to realMatch)
              portalResults = accumulated.toList()
            }
          } else {
            val sampleUrls = items.take(3).joinToString(" | ") { it.url }
            AppDiagnosticsLogger.log(
              "PortalSourceSheet",
              "[PORTAL_SOURCE_SKIPPED] portal=${portal.id} totalItems=${items.size} reason=no_real_title_url sample=[$sampleUrls]"
            )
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

        val sheetListState = rememberLazyListState()
        LazyColumn(
          state = sheetListState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .mouseDragScrollVertical(sheetListState),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          item(key = "portal_sources_header") {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              AppGroupLabel(text = "المصادر المتاحة (${portalResults.size})".toWesternDigits())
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
                    text = "جاري البحث في البوابات...",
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
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Text(
                  text = "لم يتم العثور على رابط مباشر لهذا العمل في البوابات الثلاث.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
                AppOutlineButton(
                  text = "إعادة المحاولة",
                  onClick = { retryNonce += 1 }
                )
              }
            }
          }
        }
      }
    }
  }
}
