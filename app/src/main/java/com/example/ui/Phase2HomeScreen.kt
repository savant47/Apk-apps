package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.data.EgyptianCatalogCache
import com.example.data.LocalLibraryStore
import com.example.data.RemoteSiteFlags
import com.example.data.SearchAndSubtitlesService
import com.example.data.TmdbCatalogClient
import com.example.data.TmdbWorkSummary
import com.example.data.TvPreferencesRepository
import com.example.model.CatalogMediaItem
import com.example.model.HistoryEntry
import com.example.model.UpNextItem
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

enum class Phase2BottomTab(val labelAr: String, val icon: ImageVector) {
  HOME("الرئيسية", AppIcons.Tv),
  RECOMMENDATIONS("ترشيحات", AppIcons.Layers),
  MOVIES("الأفلام", AppIcons.Film),
  SERIES("المسلسلات", AppIcons.ListEpisodes),
  LIBRARY("مكتبتي", AppIcons.Bookmark)
}

/**
 * Phase 2 Home shell:
 * - Bottom nav: الرئيسية, ترشيحات, الأفلام, المسلسلات, مكتبتي.
 * - Home rows: Hero banner for one featured title, then كمّل مشاهدة, أحدث الأفلام, أحدث المسلسلات, ترشيحات لك.
 * - Each row loads lazily ONLY when it scrolls into view (LaunchedEffect inside LazyColumn item).
 * - Nothing preloads off screen; all image loading goes through the existing Coil ImageLoader.
 */
/**
 * Process-scoped in-memory cache so Home catalog rows (especially Top 10 foreign + Arabic)
 * survive search, work detail, and Back navigation without ever going blank or refetching.
 */
private object HomeCatalogMemoryCache {
  @Volatile var trending: List<TmdbWorkSummary>? = null
  @Volatile var movies: List<TmdbWorkSummary>? = null
  @Volatile var series: List<TmdbWorkSummary>? = null
  @Volatile var top10ForeignMovies: List<TmdbWorkSummary>? = null
  @Volatile var top10ArabicMovies: List<TmdbWorkSummary>? = null
  @Volatile var top10ForeignTv: List<TmdbWorkSummary>? = null
  @Volatile var top10ArabicTv: List<TmdbWorkSummary>? = null
}

@Composable
fun Phase2HomeScreen(
  repository: TvPreferencesRepository,
  onOpenWork: (TmdbWorkSummary) -> Unit,
  onResumeHistory: (HistoryEntry) -> Unit,
  onPlayUpNext: (UpNextItem) -> Unit = {},
  onOpenSearch: (query: String) -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = remember { Phase2BottomTab.values() }

  // Hydrated immediately from process-scoped memory cache so Back nav never clears rows
  val catalogService = remember { SearchAndSubtitlesService() }
  var trendingItems by remember { mutableStateOf(HomeCatalogMemoryCache.trending) }
  var moviesItems by remember { mutableStateOf(HomeCatalogMemoryCache.movies) }
  var seriesItems by remember { mutableStateOf(HomeCatalogMemoryCache.series) }
  var top10Movies by remember { mutableStateOf(HomeCatalogMemoryCache.top10ForeignMovies) }
  var top10TvSeries by remember { mutableStateOf(HomeCatalogMemoryCache.top10ForeignTv) }
  var egyptianMovies by remember { mutableStateOf(HomeCatalogMemoryCache.top10ArabicMovies) }
  var egyptianTvSeries by remember { mutableStateOf(HomeCatalogMemoryCache.top10ArabicTv) }
  var classicBundleRequested by remember {
    mutableStateOf(
      !HomeCatalogMemoryCache.top10ForeignMovies.isNullOrEmpty() &&
        !HomeCatalogMemoryCache.top10ArabicMovies.isNullOrEmpty() &&
        !HomeCatalogMemoryCache.top10ForeignTv.isNullOrEmpty() &&
        !HomeCatalogMemoryCache.top10ArabicTv.isNullOrEmpty()
    )
  }
  var classicCatalogLoading by remember { mutableStateOf(false) }
  var classicCatalogFailed by remember { mutableStateOf(false) }
  var classicRetryNonce by remember { mutableIntStateOf(0) }
  var feedRetryNonce by remember { mutableIntStateOf(0) }
  var showSearchHistoryModal by remember { mutableStateOf(false) }

  fun CatalogMediaItem.toWorkSummary(): TmdbWorkSummary = TmdbWorkSummary(
    tmdbId = tmdbId,
    mediaType = if (mediaType.equals("movie", ignoreCase = true)) "movie" else "tv",
    title = title,
    originalTitle = searchTitle.ifBlank { title },
    year = year,
    posterUrl = posterUrl,
    backdropUrl = backdropUrl,
    rating = rating,
    overview = overview
  )

  suspend fun loadClassicCatalogIfNeeded(force: Boolean = false) {
    if (classicBundleRequested && !force) return
    classicBundleRequested = true
    classicCatalogLoading = true
    classicCatalogFailed = false
    try {
      val cachedEg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        EgyptianCatalogCache.loadFresh(context)
      }
      if (cachedEg != null) {
        val egM = cachedEg.movies.map { it.toWorkSummary() }.take(10)
        val egT = cachedEg.tvSeries.map { it.toWorkSummary() }.take(10)
        egyptianMovies = egM
        egyptianTvSeries = egT
        HomeCatalogMemoryCache.top10ArabicMovies = egM
        HomeCatalogMemoryCache.top10ArabicTv = egT
      }
      val bundle = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        catalogService.fetchHomeCatalogBundle(forceRefresh = force, context = context)
      }
      val glM = bundle.top10Movies.map { it.toWorkSummary() }.take(10)
      val glT = bundle.top10TvSeries.map { it.toWorkSummary() }.take(10)
      val egM = bundle.top10EgyptianMovies.map { it.toWorkSummary() }.take(10)
      val egT = bundle.top10EgyptianTvSeries.map { it.toWorkSummary() }.take(10)
      if (glM.isNotEmpty()) { top10Movies = glM; HomeCatalogMemoryCache.top10ForeignMovies = glM }
      if (glT.isNotEmpty()) { top10TvSeries = glT; HomeCatalogMemoryCache.top10ForeignTv = glT }
      if (egM.isNotEmpty()) { egyptianMovies = egM; HomeCatalogMemoryCache.top10ArabicMovies = egM }
      if (egT.isNotEmpty()) { egyptianTvSeries = egT; HomeCatalogMemoryCache.top10ArabicTv = egT }
      if (top10Movies.isNullOrEmpty() && top10TvSeries.isNullOrEmpty()) {
        classicCatalogFailed = true
      }
    } catch (_: Throwable) {
      classicCatalogFailed = true
    } finally {
      classicCatalogLoading = false
    }
  }

  val history by repository.historyFlow.collectAsState()
  val searchHistory by repository.searchHistoryFlow.collectAsState()
  val upNextQueue by repository.upNextFlow.collectAsState()
  val traktConnected by repository.traktConnectedFlow.collectAsState()
  val tmdbMap by LocalLibraryStore.tmdbMapFlow.collectAsState()
  LaunchedEffect(Unit) {
    LocalLibraryStore.ensureLoaded(context)
    RemoteSiteFlags.refreshIfNeeded(context)
  }

  val displayedUpNext = remember(upNextQueue, traktConnected) {
    upNextQueue.filter { item ->
      item.fromTrakt &&
        item.seasonNumber > 0 &&
        item.episodeNumber > 0 &&
        item.firstAiredIso.isNotBlank() &&
        item.watchedCount > 0 &&
        item.totalCount > item.watchedCount
    }
  }

  val continueWatching = remember(history, tmdbMap, upNextQueue) {
    val seen = HashSet<String>()
    history
      .filter { it.url.isNotBlank() }
      .filter { entry ->
        val mapped = LocalLibraryStore.lookupTmdbId(entry.title)
        val key = if (mapped > 0) "tmdb:$mapped" else "t:${LocalLibraryStore.normalizeTitleKey(entry.title)}"
        seen.add(key)
      }
      // Hide cards that have neither a TMDB id nor a known poster URL from Trakt Up Next
      .filter { entry ->
        val mapped = LocalLibraryStore.lookupTmdbId(entry.title)
        val matchingPoster = upNextQueue.firstOrNull {
          LocalLibraryStore.normalizeTitleKey(it.showTitle) == LocalLibraryStore.normalizeTitleKey(entry.title)
        }?.posterUrl.orEmpty()
        mapped > 0 || matchingPoster.isNotBlank()
      }
      .take(16)
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("phase2_home_screen")
    ) {
      // Top search & utility bar (keeps existing search + classic HomeDashboardScreen reachable)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .background(AppColors.Surface)
          .padding(horizontal = 12.dp, vertical = 8.dp)
          .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        val searchBtnInteraction = remember { MutableInteractionSource() }
        val isSearchFocused by searchBtnInteraction.collectIsFocusedAsState()
        Surface(
          color = if (isSearchFocused) AppColors.AccentSubtle else AppColors.Background,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isSearchFocused) 2.dp else 1.dp,
            color = if (isSearchFocused) AppColors.AccentFocus else AppColors.Border
          ),
          modifier = Modifier
            .weight(1f)
            .focusable(interactionSource = searchBtnInteraction)
            .clickable(
              interactionSource = searchBtnInteraction,
              indication = null,
              onClick = { onOpenSearch("") }
            )
            .testTag("phase2_home_search_btn")
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = "بحث",
              tint = AppColors.Accent,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = "ابحث عن فيلم أو مسلسل...",
              color = AppColors.TextSecondary,
              fontSize = 13.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
        }

        AppIconButton(
          icon = AppIcons.History,
          contentDescription = "سجل البحث",
          onClick = { showSearchHistoryModal = true },
          testTag = "phase2_home_search_history_btn"
        )
      }
      HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

      // Main content area per selected bottom nav tab
      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when (tabs[selectedTab]) {
          Phase2BottomTab.HOME -> {
            val homeColumnState = rememberLazyListState()
            val homeDragScope = rememberCoroutineScope()
            LazyColumn(
              state = homeColumnState,
              modifier = Modifier
                .fillMaxSize()
                .pointerInput(homeColumnState) {
                  detectVerticalDragGestures { _, dragAmount ->
                    homeDragScope.launch { homeColumnState.dispatchRawDelta(-dragAmount) }
                  }
                },
              contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp),
              verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
              // Row 1: كمّل مشاهدة
              if (continueWatching.isNotEmpty()) {
                item(key = "row_continue_watching") {
                  val cwRowState = rememberLazyListState()
                  val cwScope = rememberCoroutineScope()
                  Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                  ) {
                    TvSectionHeaderWithArrows(
                      title = "كمّل مشاهدة",
                      listState = cwRowState,
                      onScrollLeft = { cwScope.launch { cwRowState.dispatchRawDelta(560f) } },
                      onScrollRight = { cwScope.launch { cwRowState.dispatchRawDelta(-560f) } }
                    )
                    LazyRow(
                      state = cwRowState,
                      modifier = Modifier.pointerInput(cwRowState) {
                        detectHorizontalDragGestures { _, dragAmount ->
                          cwScope.launch { cwRowState.dispatchRawDelta(-dragAmount) }
                        }
                      },
                      contentPadding = PaddingValues(horizontal = 16.dp),
                      horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                      items(continueWatching, key = { "cw_${it.id}" }) { entry ->
                        val fallbackPoster = remember(entry.title, upNextQueue) {
                          upNextQueue.firstOrNull {
                            LocalLibraryStore.normalizeTitleKey(it.showTitle) == LocalLibraryStore.normalizeTitleKey(entry.title)
                          }?.posterUrl.orEmpty()
                        }
                        ContinueWatchingCompactCard(
                          entry = entry,
                          fallbackPosterUrl = fallbackPoster,
                          onClick = { onResumeHistory(entry) }
                        )
                      }
                    }
                  }
                }
              }

              // Row 2: التالي للمشاهدة Trakt (red Trakt wordmark beside teal section title)
              if (displayedUpNext.isNotEmpty()) {
                item(key = "row_trakt_up_next") {
                  val upNextRowState = rememberLazyListState()
                  val upNextScope = rememberCoroutineScope()
                  Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                  ) {
                    TvSectionHeaderWithArrows(
                      title = "التالي للمشاهدة",
                      traktWordmark = true,
                      listState = upNextRowState,
                      onScrollLeft = { upNextScope.launch { upNextRowState.dispatchRawDelta(560f) } },
                      onScrollRight = { upNextScope.launch { upNextRowState.dispatchRawDelta(-560f) } }
                    )
                    LazyRow(
                      state = upNextRowState,
                      modifier = Modifier.pointerInput(upNextRowState) {
                        detectHorizontalDragGestures { _, dragAmount ->
                          upNextScope.launch { upNextRowState.dispatchRawDelta(-dragAmount) }
                        }
                      },
                      contentPadding = PaddingValues(horizontal = 16.dp),
                      horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                      items(displayedUpNext.take(20), key = { "upnext_${it.id}" }) { item ->
                        UpNextCompactCard(
                          item = item,
                          onClick = { onPlayUpNext(item) }
                        )
                      }
                    }
                  }
                }
              }

              // 1. Trending now (movies & series together, Arabic & foreign mixed, deduped by TMDB id)
              item(key = "row_home_trending_mixed") {
                LaunchedEffect(Unit) {
                  if (trendingItems == null) {
                    trendingItems = TmdbCatalogClient.getTrendingAll(context)
                  }
                  loadClassicCatalogIfNeeded()
                }
                val mixedTrending = remember(trendingItems, egyptianMovies, egyptianTvSeries) {
                  val seen = HashSet<Int>()
                  (trendingItems.orEmpty() + egyptianMovies.orEmpty().take(5) + egyptianTvSeries.orEmpty().take(5))
                    .filter { it.tmdbId <= 0 || seen.add(it.tmdbId) }
                }
                LazyPosterFeedRow(
                  title = "الرائج الآن",
                  items = if (trendingItems == null && mixedTrending.isEmpty()) null else mixedTrending,
                  onOpenWork = onOpenWork
                )
              }

              // 2. Top 10 movies: ONE section header, TWO stacked rows (foreign on top, Arabic underneath)
              item(key = "row_home_top10_movies_mixed") {
                LaunchedEffect(classicRetryNonce) { loadClassicCatalogIfNeeded(force = classicRetryNonce > 0) }
                val foreignMovies = remember(top10Movies) { top10Movies.orEmpty().take(10) }
                val arabicMovies = remember(egyptianMovies) { egyptianMovies.orEmpty().take(10) }
                Top10DualRowSection(
                  title = "أفضل 10 أفلام",
                  foreignItems = foreignMovies,
                  arabicItems = arabicMovies,
                  isLoading = classicCatalogLoading && foreignMovies.isEmpty() && arabicMovies.isEmpty(),
                  onOpenWork = onOpenWork,
                  onRetry = {
                    classicBundleRequested = false
                    classicRetryNonce += 1
                  }
                )
              }

              // 3. Top 10 TV series: ONE section header, TWO stacked rows (foreign on top, Arabic underneath)
              item(key = "row_home_top10_tv_mixed") {
                LaunchedEffect(classicRetryNonce) { loadClassicCatalogIfNeeded(force = classicRetryNonce > 0) }
                val foreignTv = remember(top10TvSeries) { top10TvSeries.orEmpty().take(10) }
                val arabicTv = remember(egyptianTvSeries) { egyptianTvSeries.orEmpty().take(10) }
                Top10DualRowSection(
                  title = "أفضل 10 مسلسلات",
                  foreignItems = foreignTv,
                  arabicItems = arabicTv,
                  isLoading = classicCatalogLoading && foreignTv.isEmpty() && arabicTv.isEmpty(),
                  onOpenWork = onOpenWork,
                  onRetry = {
                    classicBundleRequested = false
                    classicRetryNonce += 1
                  }
                )
              }
            }
          }

          Phase2BottomTab.RECOMMENDATIONS -> {
            LaunchedEffect(feedRetryNonce) {
              if (trendingItems.isNullOrEmpty()) {
                trendingItems = TmdbCatalogClient.getTrendingAll(context)
              }
            }
            Phase2FeedGridTab(
              title = "ترشيحات",
              items = trendingItems,
              onOpenWork = onOpenWork,
              onRetry = {
                trendingItems = null
                feedRetryNonce += 1
              }
            )
          }

          Phase2BottomTab.MOVIES -> {
            LaunchedEffect(feedRetryNonce) {
              if (moviesItems.isNullOrEmpty()) {
                moviesItems = TmdbCatalogClient.getNowPlayingMovies(context)
              }
            }
            Phase2FeedGridTab(
              title = "الأفلام",
              items = moviesItems,
              onOpenWork = onOpenWork,
              onRetry = {
                moviesItems = null
                feedRetryNonce += 1
              }
            )
          }

          Phase2BottomTab.SERIES -> {
            LaunchedEffect(feedRetryNonce) {
              if (seriesItems.isNullOrEmpty()) {
                seriesItems = TmdbCatalogClient.getOnTheAirSeries(context)
              }
            }
            Phase2FeedGridTab(
              title = "المسلسلات",
              items = seriesItems,
              onOpenWork = onOpenWork,
              onRetry = {
                seriesItems = null
                feedRetryNonce += 1
              }
            )
          }

          Phase2BottomTab.LIBRARY -> {
            LibraryScreen(
              repository = repository,
              onOpenWork = onOpenWork,
              onResumeHistory = onResumeHistory,
              onSearchQuery = onOpenSearch,
              onBack = { selectedTab = 0 }
            )
          }
        }
      }

      // Bottom Navigation Bar: الرئيسية, ترشيحات, الأفلام, المسلسلات, مكتبتي
      HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .background(AppColors.Surface)
          .padding(horizontal = 4.dp, vertical = 6.dp)
          .focusGroup()
          .testTag("phase2_bottom_nav"),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
      ) {
        tabs.forEachIndexed { idx, tab ->
          val selected = idx == selectedTab
          val interactionSource = remember { MutableInteractionSource() }
          val isFocused by interactionSource.collectIsFocusedAsState()
          Column(
            modifier = Modifier
              .weight(1f)
              .clip(AppRadius.ButtonShape)
              .background(if (isFocused) AppColors.AccentSubtle else AppColors.Surface)
              .border(
                width = if (isFocused) 2.dp else 0.dp,
                color = if (isFocused) AppColors.AccentFocus else AppColors.Surface,
                shape = AppRadius.ButtonShape
              )
              .focusable(interactionSource = interactionSource)
              .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { selectedTab = idx }
              )
              .padding(vertical = 6.dp)
              .testTag("phase2_nav_${tab.name.lowercase()}"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
          ) {
            Icon(
              imageVector = tab.icon,
              contentDescription = tab.labelAr,
              tint = if (selected || isFocused) AppColors.Accent else AppColors.TextSecondary,
              modifier = Modifier.size(20.dp)
            )
            Text(
              text = tab.labelAr,
              color = if (selected || isFocused) AppColors.Accent else AppColors.TextSecondary,
              fontSize = 11.sp,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
              softWrap = false
            )
          }
        }
      }
    }

    if (showSearchHistoryModal) {
      androidx.compose.material3.AlertDialog(
        onDismissRequest = { showSearchHistoryModal = false },
        containerColor = AppColors.Surface,
        title = {
          Text(
            text = "سجل البحث",
            color = AppColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold
          )
        },
        text = {
          if (searchHistory.isEmpty()) {
            Text(
              text = "لا يوجد سجل بحث بعد.",
              color = AppColors.TextSecondary,
              fontSize = 13.sp
            )
          } else {
            LazyColumn(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              items(searchHistory.take(15), key = { "modal_sh_${it.query}_${it.ts}" }) { item ->
                Surface(
                  color = AppColors.Background,
                  shape = AppRadius.ButtonShape,
                  border = BorderStroke(1.dp, AppColors.Border),
                  modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                      showSearchHistoryModal = false
                      onOpenSearch(item.query)
                    }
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
        },
        confirmButton = {
          AppOutlineButton(
            text = "إغلاق",
            onClick = { showSearchHistoryModal = false }
          )
        }
      )
    }
  }
}

@Composable
private fun Phase2HeroBanner(
  work: TmdbWorkSummary,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val imageUrl = work.backdropUrl.ifBlank { work.posterUrl }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .aspectRatio(16f / 7f)
      .background(AppColors.Surface)
      .border(
        width = if (isFocused) 2.dp else 0.dp,
        color = if (isFocused) AppColors.AccentFocus else AppColors.Background
      )
      .focusable(interactionSource = interactionSource)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .testTag("phase2_hero_banner")
  ) {
    if (imageUrl.isNotBlank()) {
      AsyncImage(
        model = ImageRequest.Builder(context)
          .data(imageUrl)
          .crossfade(false)
          .build(),
        contentDescription = work.title,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize()
      )
    }
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background.copy(alpha = 0.4f))
    )
    Column(
      modifier = Modifier
        .align(Alignment.BottomStart)
        .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Surface(
        color = AppColors.ChipSurface,
        shape = AppRadius.ChipShape,
        border = BorderStroke(1.dp, AppColors.Border)
      ) {
        Text(
          text = work.typeBadgeAr,
          color = AppColors.Accent,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
      }
      Text(
        text = work.title,
        color = AppColors.TextPrimary,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (work.year.isNotBlank()) {
          Text(
            text = work.year.toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.sp
          )
        }
        if (work.rating.isNotBlank()) {
          Text(
            text = "★ ${work.rating}".toWesternDigits(),
            color = AppColors.RatingAmber,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
          )
        }
      }
    }
  }
}

@Composable
private fun TvSectionHeaderWithArrows(
  title: String,
  listState: LazyListState? = null,
  traktWordmark: Boolean = false,
  onScrollLeft: (() -> Unit)? = null,
  onScrollRight: (() -> Unit)? = null
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .width(4.dp)
          .height(22.dp)
          .background(AppColors.Accent, AppRadius.ChipShape)
      )
      Text(
        text = title,
        color = AppColors.Accent,
        fontSize = 20.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.5.sp,
        maxLines = 1
      )
      if (traktWordmark) {
        Text(
          text = "Trakt",
          color = AppColors.Danger,
          fontSize = 15.sp,
          fontWeight = FontWeight.ExtraBold,
          letterSpacing = 0.4.sp,
          maxLines = 1
        )
      }
    }
    if (listState != null && onScrollLeft != null && onScrollRight != null) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        AppIconButton(
          icon = AppIcons.ChevronRight,
          contentDescription = "تمرير لليمين",
          onClick = onScrollRight
        )
        AppIconButton(
          icon = AppIcons.ChevronLeft,
          contentDescription = "تمرير لليسار",
          onClick = onScrollLeft
        )
      }
    }
  }
}

@Composable
private fun Top10DualRowSection(
  title: String,
  foreignItems: List<TmdbWorkSummary>,
  arabicItems: List<TmdbWorkSummary>,
  isLoading: Boolean,
  onOpenWork: (TmdbWorkSummary) -> Unit,
  onRetry: () -> Unit
) {
  val foreignState = rememberLazyListState()
  val arabicState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    TvSectionHeaderWithArrows(
      title = title,
      listState = foreignState,
      onScrollLeft = {
        scope.launch {
          foreignState.dispatchRawDelta(560f)
          arabicState.dispatchRawDelta(560f)
        }
      },
      onScrollRight = {
        scope.launch {
          foreignState.dispatchRawDelta(-560f)
          arabicState.dispatchRawDelta(-560f)
        }
      }
    )
    when {
      isLoading -> {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
          contentAlignment = Alignment.Center
        ) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp)
          )
        }
      }
      foreignItems.isEmpty() && arabicItems.isEmpty() -> {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "تعذر تحميل القائمة حالياً.",
            color = AppColors.TextSecondary,
            fontSize = 12.sp
          )
          AppOutlineButton(
            text = "إعادة المحاولة",
            onClick = onRetry
          )
        }
      }
      else -> {
        if (foreignItems.isNotEmpty()) {
          LazyRow(
            state = foreignState,
            modifier = Modifier.pointerInput(foreignState) {
              detectHorizontalDragGestures { _, dragAmount ->
                scope.launch { foreignState.dispatchRawDelta(-dragAmount) }
              }
            },
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            items(foreignItems, key = { "${title}_f_${it.tmdbId}" }) { work ->
              CompactTmdbPosterCard(work = work, onClick = { onOpenWork(work) })
            }
          }
        }
        if (arabicItems.isNotEmpty()) {
          LazyRow(
            state = arabicState,
            modifier = Modifier.pointerInput(arabicState) {
              detectHorizontalDragGestures { _, dragAmount ->
                scope.launch { arabicState.dispatchRawDelta(-dragAmount) }
              }
            },
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            items(arabicItems, key = { "${title}_a_${it.tmdbId}" }) { work ->
              CompactTmdbPosterCard(work = work, onClick = { onOpenWork(work) })
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LazyPosterFeedRow(
  title: String,
  items: List<TmdbWorkSummary>?,
  onOpenWork: (TmdbWorkSummary) -> Unit,
  onRetry: (() -> Unit)? = null
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    AppGroupLabel(
      text = title,
      modifier = Modifier.padding(horizontal = 16.dp)
    )
    when {
      items == null -> {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
          contentAlignment = Alignment.Center
        ) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp)
          )
        }
      }
      items.isEmpty() && onRetry != null -> {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "تعذر تحميل القائمة حالياً.",
            color = AppColors.TextSecondary,
            fontSize = 12.sp
          )
          AppOutlineButton(
            text = "إعادة المحاولة",
            onClick = onRetry
          )
        }
      }
      items.isNotEmpty() -> {
        LazyRow(
          contentPadding = PaddingValues(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          items(items, key = { "${title}_${it.tmdbId}" }) { work ->
            CompactTmdbPosterCard(work = work, onClick = { onOpenWork(work) })
          }
        }
      }
    }
  }
}

@Composable
private fun Phase2FeedGridTab(
  title: String,
  items: List<TmdbWorkSummary>?,
  onOpenWork: (TmdbWorkSummary) -> Unit,
  onRetry: () -> Unit = {}
) {
  Column(modifier = Modifier.fillMaxSize()) {
    AppGroupLabel(
      text = title,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    )
    when {
      items == null -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(26.dp)
          )
        }
      }
      items.isEmpty() -> {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
        ) {
          Text(
            text = "تعذر تحميل المحتوى حالياً. تأكد من الاتصال بالإنترنت.",
            color = AppColors.TextSecondary,
            fontSize = 13.sp
          )
          AppOutlineButton(
            text = "إعادة المحاولة",
            onClick = onRetry
          )
        }
      }
      else -> {
        LazyVerticalGrid(
          columns = GridCells.Fixed(3),
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          items(items, key = { "${title}_grid_${it.tmdbId}" }) { work ->
            CompactTmdbPosterCard(
              work = work,
              onClick = { onOpenWork(work) },
              fillWidth = true
            )
          }
        }
      }
    }
  }
}

@Composable
private fun CompactTmdbPosterCard(
  work: TmdbWorkSummary,
  onClick: () -> Unit,
  fillWidth: Boolean = false
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Column(
    modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(120.dp))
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
      if (work.rating.isNotBlank()) {
        Surface(
          color = AppColors.ChipSurface,
          shape = AppRadius.ChipShape,
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(4.dp)
        ) {
          Text(
            text = "★ ${work.rating}".toWesternDigits(),
            color = AppColors.RatingAmber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
          )
        }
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

@Composable
private fun ContinueWatchingCompactCard(
  entry: HistoryEntry,
  fallbackPosterUrl: String = "",
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val tmdbId = remember(entry.title) { LocalLibraryStore.lookupTmdbId(entry.title) }
  var resolvedPoster by remember(entry.id, tmdbId, fallbackPosterUrl) { mutableStateOf(fallbackPosterUrl) }

  LaunchedEffect(tmdbId, entry.isSeries) {
    if (resolvedPoster.isBlank() && tmdbId > 0) {
      val mediaType = if (entry.isSeries || entry.episodeNumber > 0) "tv" else "movie"
      val detail = TmdbCatalogClient.getWorkDetail(context, tmdbId, mediaType)
      val fetched = detail?.backdropUrl?.ifBlank { detail.posterUrl }.orEmpty()
      if (fetched.isNotBlank()) {
        resolvedPoster = fetched
      }
    }
  }

  val progressFraction = if (entry.durationMs > 0L && entry.positionMs > 0L) {
    (entry.positionMs.toFloat() / entry.durationMs.toFloat()).coerceIn(0f, 1f)
  } else 0f

  val episodeText = if (entry.seasonNumber > 0 && entry.episodeNumber > 0) {
    "الموسم ${entry.seasonNumber} • الحلقة ${entry.episodeNumber}".toWesternDigits()
  } else {
    "فيلم"
  }
  val shortTag = if (entry.seasonNumber > 0 && entry.episodeNumber > 0) {
    "S${entry.seasonNumber.toString().padStart(2, '0')}E${entry.episodeNumber.toString().padStart(2, '0')}".toWesternDigits()
  } else {
    "فيلم"
  }

  Column(
    modifier = Modifier
      .width(214.dp)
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
        onClick = onClick
      )
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 7f)
        .background(AppColors.SurfaceAlt)
    ) {
      if (resolvedPoster.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(resolvedPoster)
            .crossfade(false)
            .build(),
          contentDescription = entry.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(AppColors.Background.copy(alpha = 0.25f))
      )
      Surface(
        color = AppColors.ChipSurface,
        shape = AppRadius.ChipShape,
        border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.55f)),
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(8.dp)
      ) {
        Text(
          text = shortTag,
          color = AppColors.Accent,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
      }
      if (progressFraction > 0f) {
        LinearProgressIndicator(
          progress = { progressFraction },
          color = AppColors.Accent,
          trackColor = AppColors.Background.copy(alpha = 0.6f),
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(3.dp)
        )
      }
    }
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Text(
        text = entry.title.toWesternDigits(),
        color = AppColors.TextPrimary,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = episodeText,
        color = AppColors.Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
private fun UpNextCompactCard(
  item: UpNextItem,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val shortTag = "S${item.seasonNumber.toString().padStart(2, '0')}E${item.episodeNumber.toString().padStart(2, '0')}".toWesternDigits()
  val episodeLine = buildString {
    append("الموسم ${item.seasonNumber} • الحلقة ${item.episodeNumber}")
    if (item.episodeTitle.isNotBlank()) append(" • ${item.episodeTitle}")
  }.toWesternDigits()

  Column(
    modifier = Modifier
      .width(214.dp)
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
        onClick = onClick
      )
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 7f)
        .background(AppColors.SurfaceAlt)
    ) {
      if (item.posterUrl.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(item.posterUrl)
            .crossfade(false)
            .build(),
          contentDescription = item.showTitle,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(AppColors.Background.copy(alpha = 0.25f))
      )
      Surface(
        color = AppColors.ChipSurface,
        shape = AppRadius.ChipShape,
        border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.55f)),
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(8.dp)
      ) {
        Text(
          text = shortTag,
          color = AppColors.Accent,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
      }
    }
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Text(
        text = item.showTitle.toWesternDigits(),
        color = AppColors.TextPrimary,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = episodeLine,
        color = AppColors.Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}
