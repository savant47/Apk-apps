package com.example.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.AppDiagnosticsLogger
import com.example.data.AppDisplayMode
import com.example.data.EgyptianCatalogCache
import com.example.data.SearchAndSubtitlesService
import com.example.data.TvPreferencesRepository
import com.example.model.CatalogMediaItem
import com.example.model.HistoryEntry
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.TraktCalendarItem
import com.example.model.TraktWatchlistItem
import com.example.model.UpNextItem
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.LocalLightweightMode
import com.example.ui.theme.formatWestern
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class HomeCardMenuState(
  val title: String,
  val subtitle: String? = null,
  val actions: List<AppMenuAction>
)

@Composable
fun HomeDashboardScreen(
  repository: TvPreferencesRepository,
  onLaunchUrl: (url: String, portal: StreamingPortal, title: String) -> Unit,
  onLaunchResultWithSources: (
    url: String,
    portal: StreamingPortal,
    title: String,
    searchQuery: String,
    portalResultsMap: Map<StreamingPortal, List<SearchResultItem>>
  ) -> Unit = { url, portal, title, _, _ -> onLaunchUrl(url, portal, title) },
  onOpenBookmarks: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenDisplayMode: () -> Unit,
  onOpenAdBlockSettings: () -> Unit = {},
  onOpenUpdate: () -> Unit = {},
  onOpenSettings: () -> Unit = {},
  onOpenTrakt: () -> Unit = {},
  onPlayUpNext: (UpNextItem) -> Unit = {},
  onMarkUpNextWatched: ((UpNextItem) -> Unit)? = null,
  onPlayTraktCalendarItem: (TraktCalendarItem) -> Unit = {},
  onPlayTraktWatchlistItem: (TraktWatchlistItem) -> Unit = {},
  onSyncTraktFromHome: () -> Unit = {},
  onResumeHistory: ((HistoryEntry) -> Unit)? = null,
  onDeleteHistoryEntry: ((HistoryEntry) -> Unit)? = null,
  onClearHistoryAll: (() -> Unit)? = null,
  onOpenMovieSearch: ((query: String, mediaType: String?, source: String) -> Unit)? = null,
  onOpenCatalogSearch: ((query: String, mediaType: String?, source: String, year: String, tmdbId: Int, preferArabicPortals: Boolean) -> Unit)? = null,
  searchFocusRequester: FocusRequester? = null,
  modifier: Modifier = Modifier,
  searchService: SearchAndSubtitlesService? = null
) {
  val context = LocalContext.current
  val effectiveSearchService = searchService ?: remember {
    SearchAndSubtitlesService()
  }
  val scope = rememberCoroutineScope()
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val searchInputFocusRequester = searchFocusRequester ?: remember { FocusRequester() }
  val firstContentRowFocusRequester = remember { FocusRequester() }
  val listState = rememberLazyListState()
  val continueWatchingListState = rememberLazyListState()
  val upNextListState = rememberLazyListState()
  val trendingListState = rememberLazyListState()
  val top10MoviesListState = rememberLazyListState()
  val top10TvListState = rememberLazyListState()
  val top10EgyptianMoviesListState = rememberLazyListState()
  val top10EgyptianTvListState = rememberLazyListState()

  var searchQuery by remember { mutableStateOf("") }
  var localSearchOpen by remember { mutableStateOf(false) }
  var localSearchInitialQuery by remember { mutableStateOf("") }
  var localSearchMediaType by remember { mutableStateOf<String?>(null) }
  var localSearchTargetYear by remember { mutableStateOf("") }
  var localSearchTargetTmdbId by remember { mutableIntStateOf(0) }
  var localSearchPreferArabic by remember { mutableStateOf(false) }
  var localSearchNonce by remember { mutableIntStateOf(0) }

  var trendingItems by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
  var top10Movies by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
  var top10TvSeries by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
  var top10EgyptianMovies by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
  var top10EgyptianTvSeries by remember { mutableStateOf<List<CatalogMediaItem>>(emptyList()) }
  var isLoadingCatalog by remember { mutableStateOf(true) }
  var catalogRefreshTrigger by remember { mutableIntStateOf(0) }

  var activeCardMenu by remember { mutableStateOf<HomeCardMenuState?>(null) }
  var showHomeSearchHistoryDialog by remember { mutableStateOf(false) }

  val history by repository.historyFlow.collectAsState()
  val homeSearchHistoryList by repository.searchHistoryFlow.collectAsState()
  val upNextQueue by repository.upNextFlow.collectAsState()
  val traktConnected by repository.traktConnectedFlow.collectAsState()
  val displayMode by repository.displayModeFlow.collectAsState()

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

  LaunchedEffect(catalogRefreshTrigger) {
    isLoadingCatalog = true
    if (catalogRefreshTrigger == 0) {
      // Hydrate Egyptian Top 10 immediately from lightweight 8h local cache (zero network wait)
      val cachedEgyptian = withContext(Dispatchers.IO) {
        EgyptianCatalogCache.loadFresh(context)
      }
      if (cachedEgyptian != null) {
        top10EgyptianMovies = cachedEgyptian.movies
        top10EgyptianTvSeries = cachedEgyptian.tvSeries
      }
      val startupDelayMs = if (com.example.AppRuntimeMemoryGuard.isLowRamDevice(context)) 2_200L else 1_500L
      kotlinx.coroutines.delay(startupDelayMs)
    }
    val bundle = effectiveSearchService.fetchHomeCatalogBundle(
      forceRefresh = catalogRefreshTrigger > 0,
      context = context
    )
    trendingItems = bundle.trending
    top10Movies = bundle.top10Movies
    top10TvSeries = bundle.top10TvSeries
    top10EgyptianMovies = bundle.top10EgyptianMovies
    top10EgyptianTvSeries = bundle.top10EgyptianTvSeries
    isLoadingCatalog = false
  }

  val quickSuggestions = remember {
    listOf(
      "Silo",
      "Squid Game",
      "The Last of Us",
      "الحشاشين",
      "Peaky Blinders",
      "Breaking Bad",
      "Dune: Part Two",
      "Shogun",
      "From",
      "Attack on Titan"
    )
  }

  fun openMovieSearch(
    query: String,
    mediaType: String?,
    source: String,
    targetYear: String = "",
    targetTmdbId: Int = 0,
    preferArabicPortals: Boolean = false
  ) {
    val cleanQuery = query.trim()
    keyboardController?.hide()
    focusManager.clearFocus()
    if (onOpenCatalogSearch != null && (preferArabicPortals || targetYear.isNotBlank() || targetTmdbId > 0)) {
      onOpenCatalogSearch(cleanQuery, mediaType, source, targetYear, targetTmdbId, preferArabicPortals)
    } else if (onOpenMovieSearch != null) {
      onOpenMovieSearch(cleanQuery, mediaType, source)
    } else {
      val providers = SearchAndSubtitlesService.resolveSearchPortals(
        mediaType = mediaType,
        preferArabicPortals = preferArabicPortals
      )
      AppDiagnosticsLogger.recordBreadcrumb(
        context,
        "SEARCH_TAP",
        "activePortal=${repository.getActivePortal().id}, source=$source, mediaType=${mediaType ?: "all"}, year=$targetYear, tmdbId=$targetTmdbId, providers=${providers.joinToString(",") { it.id }}"
      )
      AppDiagnosticsLogger.log(
        "Search",
        "[SEARCH_TAP] activePortal=${repository.getActivePortal().id}, source=$source, mediaType=${mediaType ?: "all"}, year=$targetYear, tmdbId=$targetTmdbId"
      )
      localSearchInitialQuery = cleanQuery
      localSearchMediaType = mediaType
      localSearchTargetYear = targetYear
      localSearchTargetTmdbId = targetTmdbId
      localSearchPreferArabic = preferArabicPortals
      localSearchNonce += 1
      localSearchOpen = true
    }
  }

  if (localSearchOpen && onOpenMovieSearch == null) {
    MovieSearchScreen(
      initialQuery = localSearchInitialQuery,
      initialMediaType = localSearchMediaType,
      requestNonce = localSearchNonce,
      activePortal = repository.getActivePortal(),
      repository = repository,
      searchService = effectiveSearchService,
      onLaunchResultWithSources = onLaunchResultWithSources,
      onCloseSearch = { localSearchOpen = false },
      targetYear = localSearchTargetYear,
      targetTmdbId = localSearchTargetTmdbId,
      preferArabicPortals = localSearchPreferArabic,
      modifier = modifier
    )
    return
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    BoxWithConstraints(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
    ) {
      val isCompactMobile = displayMode == AppDisplayMode.MOBILE || maxWidth < 720.dp
      val posterWidth = if (isCompactMobile) 128.dp else 148.dp
      val resumableHistory = history.filter { it.url.isNotBlank() }
      val firstContentRowKey = when {
        resumableHistory.isNotEmpty() -> "continue_watching"
        displayedUpNext.isNotEmpty() -> "up_next"
        trendingItems.isNotEmpty() -> "trending"
        top10Movies.isNotEmpty() -> "top10_movies"
        top10TvSeries.isNotEmpty() -> "top10_tv"
        top10EgyptianMovies.isNotEmpty() -> "top10_eg_movies"
        top10EgyptianTvSeries.isNotEmpty() -> "top10_eg_tv"
        else -> ""
      }

      LazyColumn(
        state = listState,
        modifier = Modifier
          .fillMaxSize()
          .focusGroup(),
        contentPadding = PaddingValues(
          horizontal = if (isCompactMobile) 14.dp else 20.dp,
          vertical = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(20.dp)
      ) {
        // 1. Centered Large Asser TV Search Block (tapping Search ALWAYS navigates to MovieSearchScreen)
        item(key = "home_search_block") {
          HomeCenteredSearchBlock(
            searchQuery = searchQuery,
            onQueryChange = { searchQuery = it },
            onExecuteSearch = {
              if (searchQuery.isNotBlank()) {
                repository.addSearchHistory(searchQuery, portal = null, mediaType = "all")
              }
              openMovieSearch(searchQuery, null, "home_search_submit")
            },
            onClearSearch = { searchQuery = "" },
            quickSuggestions = quickSuggestions,
            onSuggestionClick = { suggestion ->
              searchQuery = suggestion
              repository.addSearchHistory(suggestion, portal = null, mediaType = "all")
              openMovieSearch(suggestion, null, "home_suggestion")
            },
            focusRequester = searchInputFocusRequester,
            downFocusRequester = if (firstContentRowKey.isNotEmpty()) firstContentRowFocusRequester else null,
            onOpenSearchHistory = { showHomeSearchHistoryDialog = true }
          )
        }

        // 2. "كمّل مشاهدة" Card / Row (strictly local playable watchUrl records only)
        if (resumableHistory.isNotEmpty()) {
          item(key = "home_continue_watching") {
            ContinueWatchingSection(
              history = resumableHistory.take(15),
              repository = repository,
              rowState = continueWatchingListState,
              firstItemFocusRequester = if (firstContentRowKey == "continue_watching") firstContentRowFocusRequester else null,
              onResumeItem = { entry ->
                if (onResumeHistory != null) {
                  onResumeHistory(entry)
                } else {
                  onLaunchResultWithSources(
                    entry.url,
                    entry.portal,
                    entry.title,
                    entry.title,
                    emptyMap()
                  )
                }
              },
              onLongPressItem = { entry ->
                activeCardMenu = HomeCardMenuState(
                  title = entry.title,
                  subtitle = entry.portal.displayNameArabic,
                  actions = listOf(
                    AppMenuAction(
                      label = "إضافة للمفضلة",
                      icon = AppIcons.Bookmark,
                      onClick = {
                        repository.addBookmark(entry.title, entry.url.ifBlank { entry.portal.homeUrl }, entry.portal)
                        SafeToast.show(context, "تمت الإضافة للمفضلة")
                      }
                    ),
                    AppMenuAction(
                      label = "إزالة من كمّل مشاهدة",
                      icon = AppIcons.Trash,
                      isDestructive = true,
                      onClick = {
                        if (onDeleteHistoryEntry != null) onDeleteHistoryEntry(entry)
                        else repository.removeHistoryEntry(entry.id)
                      }
                    ),
                    AppMenuAction(
                      label = "مسح السجل بالكامل",
                      icon = AppIcons.Trash,
                      isDestructive = true,
                      onClick = {
                        if (onClearHistoryAll != null) onClearHistoryAll()
                        else repository.clearHistory()
                      }
                    )
                  )
                )
              }
            )
          }
        }

        // Optional Trakt Up Next compact poster row (if connected & populated)
        if (displayedUpNext.isNotEmpty()) {
          item(key = "home_up_next_row") {
            HomeUpNextPosterRow(
              items = displayedUpNext.take(20),
              posterWidth = posterWidth,
              rowState = upNextListState,
              firstItemFocusRequester = if (firstContentRowKey == "up_next") firstContentRowFocusRequester else null,
              onPlayItem = onPlayUpNext,
              onLongPressItem = { item ->
                val epCode = formatWestern("S%02dE%02d", item.seasonNumber, item.episodeNumber)
                val actions = mutableListOf<AppMenuAction>()
                if (onMarkUpNextWatched != null) {
                  actions.add(
                    AppMenuAction(
                      label = "تحديد كـ تمت المشاهدة",
                      icon = AppIcons.Check,
                      onClick = { onMarkUpNextWatched(item) }
                    )
                  )
                }
                actions.add(
                  AppMenuAction(
                    label = "إزالة من القائمة",
                    icon = AppIcons.Trash,
                    isDestructive = true,
                    onClick = { repository.removeUpNextItem(item.id) }
                  )
                )
                activeCardMenu = HomeCardMenuState(
                  title = item.showTitle,
                  subtitle = epCode,
                  actions = actions
                )
              }
            )
          }
        }

        // 3. Poster Rows (2:3 ratio, 200x300 bounded posters, #1/#2 chip ONLY on Top 10)
        if (isLoadingCatalog &&
          trendingItems.isEmpty() &&
          top10Movies.isEmpty() &&
          top10TvSeries.isEmpty() &&
          top10EgyptianMovies.isEmpty() &&
          top10EgyptianTvSeries.isEmpty()
        ) {
          item(key = "home_catalog_loading") {
            AppStatusState(
              message = "جاري تحميل القوائم اليومية...",
              isLoading = true
            )
          }
        } else {
          if (trendingItems.isNotEmpty()) {
            item(key = "row_trending") {
              HomePosterRow(
                title = "الرائج اليوم",
                items = trendingItems.take(20),
                showRankChip = false,
                posterWidth = posterWidth,
                rowListState = trendingListState,
                firstItemFocusRequester = if (firstContentRowKey == "trending") firstContentRowFocusRequester else null,
                onItemClick = { media ->
                  openMovieSearch(
                    query = media.searchTitle.ifBlank { media.title },
                    mediaType = media.mediaType,
                    source = "trending"
                  )
                },
                onItemLongClick = { media ->
                  activeCardMenu = HomeCardMenuState(
                    title = media.title,
                    subtitle = media.year,
                    actions = listOf(
                      AppMenuAction(
                        label = "بحث في المصادر",
                        icon = AppIcons.Search,
                        onClick = {
                          openMovieSearch(
                            query = media.searchTitle.ifBlank { media.title },
                            mediaType = media.mediaType,
                            source = "trending_menu"
                          )
                        }
                      ),
                      AppMenuAction(
                        label = "إضافة للمفضلة",
                        icon = AppIcons.Bookmark,
                        onClick = {
                          val defaultPortal = repository.getActivePortal()
                          repository.addBookmark(media.title, defaultPortal.buildSearchUrl(media.title), defaultPortal)
                          SafeToast.show(context, "تمت الإضافة للمفضلة")
                        }
                      )
                    )
                  )
                }
              )
            }
          }

          if (top10Movies.isNotEmpty()) {
            item(key = "row_top10_movies") {
              HomePosterRow(
                title = "أفضل 10 أفلام",
                items = top10Movies.take(10),
                showRankChip = true,
                posterWidth = posterWidth,
                rowListState = top10MoviesListState,
                firstItemFocusRequester = if (firstContentRowKey == "top10_movies") firstContentRowFocusRequester else null,
                onItemClick = { media ->
                  openMovieSearch(
                    query = media.searchTitle.ifBlank { media.title },
                    mediaType = "movie",
                    source = "top10_movies"
                  )
                },
                onItemLongClick = { media ->
                  activeCardMenu = HomeCardMenuState(
                    title = media.title,
                    subtitle = media.year,
                    actions = listOf(
                      AppMenuAction(
                        label = "بحث في المصادر",
                        icon = AppIcons.Search,
                        onClick = {
                          openMovieSearch(
                            query = media.searchTitle.ifBlank { media.title },
                            mediaType = "movie",
                            source = "top10_movies_menu"
                          )
                        }
                      ),
                      AppMenuAction(
                        label = "إضافة للمفضلة",
                        icon = AppIcons.Bookmark,
                        onClick = {
                          val defaultPortal = repository.getActivePortal()
                          repository.addBookmark(media.title, defaultPortal.buildSearchUrl(media.title), defaultPortal)
                          SafeToast.show(context, "تمت الإضافة للمفضلة")
                        }
                      )
                    )
                  )
                }
              )
            }
          }

          if (top10TvSeries.isNotEmpty()) {
            item(key = "row_top10_tv") {
              HomePosterRow(
                title = "أفضل 10 مسلسلات",
                items = top10TvSeries.take(10),
                showRankChip = true,
                posterWidth = posterWidth,
                rowListState = top10TvListState,
                firstItemFocusRequester = if (firstContentRowKey == "top10_tv") firstContentRowFocusRequester else null,
                onItemClick = { media ->
                  openMovieSearch(
                    query = media.searchTitle.ifBlank { media.title },
                    mediaType = "tv",
                    source = "top10_tv"
                  )
                },
                onItemLongClick = { media ->
                  activeCardMenu = HomeCardMenuState(
                    title = media.title,
                    subtitle = media.year,
                    actions = listOf(
                      AppMenuAction(
                        label = "بحث في المصادر",
                        icon = AppIcons.Search,
                        onClick = {
                          openMovieSearch(
                            query = media.searchTitle.ifBlank { media.title },
                            mediaType = "tv",
                            source = "top10_tv_menu"
                          )
                        }
                      ),
                      AppMenuAction(
                        label = "إضافة للمفضلة",
                        icon = AppIcons.Bookmark,
                        onClick = {
                          val defaultPortal = repository.getActivePortal()
                          repository.addBookmark(media.title, defaultPortal.buildSearchUrl(media.title), defaultPortal)
                          SafeToast.show(context, "تمت الإضافة للمفضلة")
                        }
                      )
                    )
                  )
                }
              )
            }
          }

          // Top 10 Egyptian Movies Trending Now (TMDB ar-EG, cached 8h, routes to TopCinema/Akwam)
          if (top10EgyptianMovies.isNotEmpty()) {
            item(key = "row_top10_egyptian_movies") {
              HomePosterRow(
                title = "Top 10 أفلام مصرية رائجة الآن",
                items = top10EgyptianMovies.take(10),
                showRankChip = true,
                posterWidth = posterWidth,
                rowListState = top10EgyptianMoviesListState,
                firstItemFocusRequester = if (firstContentRowKey == "top10_eg_movies") firstContentRowFocusRequester else null,
                onItemClick = { media ->
                  openMovieSearch(
                    query = media.searchTitle.ifBlank { media.title },
                    mediaType = "movie",
                    source = "top10_egyptian_movies",
                    targetYear = media.year,
                    targetTmdbId = media.tmdbId,
                    preferArabicPortals = true
                  )
                },
                onItemLongClick = { media ->
                  activeCardMenu = HomeCardMenuState(
                    title = media.title,
                    subtitle = media.year,
                    actions = listOf(
                      AppMenuAction(
                        label = "بحث في توب سينما وأكوام",
                        icon = AppIcons.Search,
                        onClick = {
                          openMovieSearch(
                            query = media.searchTitle.ifBlank { media.title },
                            mediaType = "movie",
                            source = "top10_egyptian_movies_menu",
                            targetYear = media.year,
                            targetTmdbId = media.tmdbId,
                            preferArabicPortals = true
                          )
                        }
                      ),
                      AppMenuAction(
                        label = "إضافة للمفضلة",
                        icon = AppIcons.Bookmark,
                        onClick = {
                          val defaultPortal = StreamingPortal.TOP_CINEMA
                          repository.addBookmark(media.title, defaultPortal.buildSearchUrl(media.title), defaultPortal)
                          SafeToast.show(context, "تمت الإضافة للمفضلة")
                        }
                      )
                    )
                  )
                }
              )
            }
          }

          // Top 10 Egyptian TV Series Trending Now (TMDB ar-EG, cached 8h, routes to TopCinema/Akwam)
          if (top10EgyptianTvSeries.isNotEmpty()) {
            item(key = "row_top10_egyptian_tv") {
              HomePosterRow(
                title = "Top 10 مسلسلات مصرية رائجة الآن",
                items = top10EgyptianTvSeries.take(10),
                showRankChip = true,
                posterWidth = posterWidth,
                rowListState = top10EgyptianTvListState,
                firstItemFocusRequester = if (firstContentRowKey == "top10_eg_tv") firstContentRowFocusRequester else null,
                onItemClick = { media ->
                  openMovieSearch(
                    query = media.searchTitle.ifBlank { media.title },
                    mediaType = "tv",
                    source = "top10_egyptian_tv",
                    targetYear = media.year,
                    targetTmdbId = media.tmdbId,
                    preferArabicPortals = true
                  )
                },
                onItemLongClick = { media ->
                  activeCardMenu = HomeCardMenuState(
                    title = media.title,
                    subtitle = media.year,
                    actions = listOf(
                      AppMenuAction(
                        label = "بحث في توب سينما وأكوام",
                        icon = AppIcons.Search,
                        onClick = {
                          openMovieSearch(
                            query = media.searchTitle.ifBlank { media.title },
                            mediaType = "tv",
                            source = "top10_egyptian_tv_menu",
                            targetYear = media.year,
                            targetTmdbId = media.tmdbId,
                            preferArabicPortals = true
                          )
                        }
                      ),
                      AppMenuAction(
                        label = "إضافة للمفضلة",
                        icon = AppIcons.Bookmark,
                        onClick = {
                          val defaultPortal = StreamingPortal.TOP_CINEMA
                          repository.addBookmark(media.title, defaultPortal.buildSearchUrl(media.title), defaultPortal)
                          SafeToast.show(context, "تمت الإضافة للمفضلة")
                        }
                      )
                    )
                  )
                }
              )
            }
          }
        }
      }

      // Single Long-Press Menu Sheet for any Home card
      activeCardMenu?.let { menu ->
        AppLongPressMenuSheet(
          title = menu.title,
          subtitle = menu.subtitle,
          actions = menu.actions,
          onDismiss = { activeCardMenu = null }
        )
      }

      if (showHomeSearchHistoryDialog) {
        SearchHistoryDialog(
          history = homeSearchHistoryList,
          onSelectQuery = { q ->
            showHomeSearchHistoryDialog = false
            searchQuery = q
            repository.addSearchHistory(q, portal = null, mediaType = "all")
            openMovieSearch(q, null, "home_search_history")
          },
          onDeleteQuery = { q -> repository.deleteSearchHistoryEntry(q) },
          onClearAll = { repository.clearSearchHistory() },
          onDismiss = { showHomeSearchHistoryDialog = false }
        )
      }
    }
  }
}

@Composable
fun MovieSearchScreen(
  initialQuery: String,
  initialMediaType: String?,
  requestNonce: Int,
  activePortal: StreamingPortal,
  repository: TvPreferencesRepository,
  searchService: SearchAndSubtitlesService,
  onLaunchResultWithSources: (
    url: String,
    portal: StreamingPortal,
    title: String,
    searchQuery: String,
    portalResultsMap: Map<StreamingPortal, List<SearchResultItem>>
  ) -> Unit,
  onCloseSearch: () -> Unit,
  pendingTargetLabel: String? = null,
  targetSeason: Int = 0,
  targetEpisode: Int = 0,
  targetYear: String = "",
  targetTmdbId: Int = 0,
  preferArabicPortals: Boolean = false,
  searchFocusRequester: FocusRequester? = null,
  modifier: Modifier = Modifier
) {
  var showAllPortal by remember { mutableStateOf<StreamingPortal?>(null) }

  BackHandler {
    if (showAllPortal != null) {
      showAllPortal = null
    } else {
      onCloseSearch()
    }
  }

  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val searchInputFocusRequester = searchFocusRequester ?: remember { FocusRequester() }
  val resultsListState = rememberLazyListState()
  val displayMode by repository.displayModeFlow.collectAsState()

  val initialNormalizedType = initialMediaType?.trim()?.lowercase()?.ifBlank { null }
  val initialCleanQuery = initialQuery.trim()

  var queryInput by remember { mutableStateOf(initialCleanQuery) }
  var activeMediaType by remember { mutableStateOf<String?>(initialNormalizedType) }
  var submittedQuery by remember { mutableStateOf(initialCleanQuery) }
  var searchTriggerNonce by remember { mutableIntStateOf(if (initialCleanQuery.isNotBlank()) 1 else 0) }
  var lastExternalNonce by remember { mutableIntStateOf(requestNonce) }

  var isSearching by remember { mutableStateOf(false) }
  var hasSearched by remember { mutableStateOf(false) }
  var portalResultsMap by remember { mutableStateOf<Map<StreamingPortal, List<SearchResultItem>>>(emptyMap()) }
  var searchingPortals by remember { mutableStateOf<Set<StreamingPortal>>(emptySet()) }
  var portalNextPageMap by remember { mutableStateOf<Map<StreamingPortal, Int>>(emptyMap()) }
  var portalHasMoreMap by remember { mutableStateOf<Map<StreamingPortal, Boolean>>(emptyMap()) }
  var portalLoadingMoreSet by remember { mutableStateOf<Set<StreamingPortal>>(emptySet()) }
  var spellingSuggestion by remember { mutableStateOf<String?>(null) }

  var activeSearchJob by remember { mutableStateOf<Job?>(null) }
  var inFlightSearchKey by remember { mutableStateOf<String?>(null) }
  var searchSeq by remember { mutableIntStateOf(0) }
  var activeCardMenu by remember { mutableStateOf<HomeCardMenuState?>(null) }
  var showSearchHistoryDialog by remember { mutableStateOf(false) }
  val searchHistoryList by repository.searchHistoryFlow.collectAsState()

  val quickSuggestions = remember {
    listOf(
      "Silo",
      "Squid Game",
      "The Last of Us",
      "الحشاشين",
      "Peaky Blinders",
      "Breaking Bad",
      "Dune: Part Two",
      "Shogun",
      "From"
    )
  }

  LaunchedEffect(Unit) {
    val usedProviders = SearchAndSubtitlesService.resolveSearchPortals(
      mediaType = activeMediaType,
      preferArabicPortals = preferArabicPortals
    )
    val providerIds = usedProviders.joinToString(",") { it.id }
    AppDiagnosticsLogger.recordBreadcrumb(
      context,
      "SEARCH_SCREEN_OPENED",
      "activePortal=${activePortal.id}, mediaType=${activeMediaType ?: "all"}, providers=$providerIds, initialQuery=$initialCleanQuery"
    )
    AppDiagnosticsLogger.log(
      "Search",
      "[SEARCH_SCREEN_OPENED] activePortal=${activePortal.id} providers=[$providerIds] mediaType=${activeMediaType ?: "all"}"
    )
    if (initialCleanQuery.isBlank()) {
      try {
        searchInputFocusRequester.requestFocus()
      } catch (_: Throwable) {}
    }
  }

  LaunchedEffect(requestNonce) {
    if (requestNonce != lastExternalNonce) {
      lastExternalNonce = requestNonce
      showAllPortal = null
      val nextClean = initialQuery.trim()
      val nextType = initialMediaType?.trim()?.lowercase()?.ifBlank { null }
      queryInput = nextClean
      activeMediaType = nextType
      if (nextClean.isNotBlank()) {
        submittedQuery = nextClean
        searchTriggerNonce += 1
      } else {
        activeSearchJob?.cancel()
        activeSearchJob = null
        inFlightSearchKey = null
        isSearching = false
        hasSearched = false
        searchingPortals = emptySet()
        portalResultsMap = emptyMap()
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      activeSearchJob?.cancel()
      activeSearchJob = null
      inFlightSearchKey = null
    }
  }

  fun submitSearch(rawQuery: String, mediaTypeOverride: String? = activeMediaType) {
    val clean = rawQuery.trim()
    if (clean.isBlank()) return
    showAllPortal = null
    val normalizedType = mediaTypeOverride?.trim()?.lowercase()?.ifBlank { null }
    repository.addSearchHistory(clean, portal = null, mediaType = normalizedType)
    queryInput = clean
    activeMediaType = normalizedType
    keyboardController?.hide()
    focusManager.clearFocus()
    val requestKey = "${clean.lowercase()}|${normalizedType ?: "all"}"
    if (isSearching && inFlightSearchKey == requestKey && activeSearchJob?.isActive == true) {
      return
    }
    submittedQuery = clean
    searchTriggerNonce += 1
  }

  fun selectMediaTypeFilter(newType: String?) {
    val normalized = newType?.trim()?.lowercase()?.ifBlank { null }
    if (activeMediaType == normalized) return
    activeMediaType = normalized
    val clean = queryInput.trim().ifBlank { submittedQuery.trim() }
    if (clean.isNotBlank()) {
      submitSearch(clean, normalized)
    }
  }

  LaunchedEffect(searchTriggerNonce) {
    if (searchTriggerNonce <= 0) return@LaunchedEffect
    val q = submittedQuery.trim()
    if (q.isBlank()) {
      isSearching = false
      return@LaunchedEffect
    }
    val normalizedType = activeMediaType?.trim()?.lowercase()?.ifBlank { null }
    val requestKey = "${q.lowercase()}|${normalizedType ?: "all"}"
    if (isSearching && inFlightSearchKey == requestKey && activeSearchJob?.isActive == true) {
      return@LaunchedEffect
    }

    activeSearchJob?.cancel()
    val mySeq = searchSeq + 1
    searchSeq = mySeq
    inFlightSearchKey = requestKey
    isSearching = true
    hasSearched = true
    spellingSuggestion = getSpellingSuggestion(q)

    val usedProviders = SearchAndSubtitlesService.resolveSearchPortals(
      mediaType = normalizedType,
      preferArabicPortals = preferArabicPortals
    )
    searchingPortals = usedProviders.toSet()
    portalResultsMap = emptyMap()
    portalNextPageMap = emptyMap()
    portalHasMoreMap = emptyMap()
    portalLoadingMoreSet = emptySet()
    AppDiagnosticsLogger.log(
      "Search",
      "Progressive parallel search #$mySeq query='$q' mediaType=${normalizedType ?: "all"} year=${targetYear.ifBlank { "-" }} tmdbId=$targetTmdbId S${targetSeason}E${targetEpisode} providers=${usedProviders.joinToString(",") { it.id }}"
    )

    val job = scope.launch(Dispatchers.IO) {
      try {
        searchService.searchAllPortalsProgressive(
          query = q,
          mediaType = normalizedType,
          targetSeason = targetSeason,
          targetEpisode = targetEpisode,
          targetYear = targetYear,
          targetTmdbId = targetTmdbId,
          preferArabicPortals = preferArabicPortals
        ) { portal, items ->
          withContext(Dispatchers.Main) {
            if (searchSeq == mySeq) {
              val updated = LinkedHashMap<StreamingPortal, List<SearchResultItem>>(portalResultsMap)
              updated[portal] = items
              portalResultsMap = updated
              searchingPortals = searchingPortals - portal
              AppDiagnosticsLogger.log(
                "SEARCH_MERGE",
                "[SEARCH_MERGE] portal=${portal.id} count=${items.size} shown=${updated[portal]?.size ?: 0}"
              )
              if (portal == StreamingPortal.TOP_CINEMA || portal == StreamingPortal.AKWAM) {
                if (!portalNextPageMap.containsKey(portal)) {
                  portalNextPageMap = portalNextPageMap + (portal to 2)
                }
                portalHasMoreMap = portalHasMoreMap + (portal to (items.size >= 10))
              }
              if (items.isNotEmpty() || searchingPortals.isEmpty()) {
                isSearching = false
              }
            }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        withContext(Dispatchers.Main) {
          if (searchSeq == mySeq && portalResultsMap.isEmpty()) {
            portalResultsMap = emptyMap()
          }
        }
      } finally {
        withContext(Dispatchers.Main) {
          if (searchSeq == mySeq) {
            isSearching = false
            searchingPortals = emptySet()
            if (inFlightSearchKey == requestKey) {
              inFlightSearchKey = null
            }
          }
        }
      }
    }
    activeSearchJob = job
  }

  val orderedProviders = remember(activeMediaType, preferArabicPortals) {
    SearchAndSubtitlesService.resolveSearchPortals(
      mediaType = activeMediaType,
      preferArabicPortals = preferArabicPortals
    )
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    BoxWithConstraints(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("movie_search_screen")
    ) {
      val isCompactMobile = displayMode == AppDisplayMode.MOBILE || maxWidth < 720.dp
      val posterWidth = if (isCompactMobile) 128.dp else 148.dp

      Column(modifier = Modifier.fillMaxSize()) {
        AppFullScreenHeader(
          title = "البحث في المصادر",
          subtitle = orderedProviders.joinToString(" • ") { it.displayNameArabic },
          onBack = onCloseSearch,
          testTag = "movie_search_header"
        )

        LazyColumn(
          state = resultsListState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .focusGroup()
            .mouseDragScrollVertical(resultsListState),
          contentPadding = PaddingValues(
            horizontal = if (isCompactMobile) 14.dp else 20.dp,
            vertical = 16.dp
          ),
          verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
          item(key = "movie_search_controls") {
            Box(
              modifier = Modifier.fillMaxWidth(),
              contentAlignment = Alignment.Center
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .widthIn(max = 720.dp)
                  .clip(AppRadius.CardShape)
                  .background(AppColors.Surface)
                  .border(1.dp, AppColors.Border, AppRadius.CardShape)
                  .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  OutlinedTextField(
                    value = queryInput,
                    onValueChange = { queryInput = it },
                    textStyle = TextStyle(
                      color = AppColors.TextPrimary,
                      fontSize = 15.sp,
                      fontWeight = FontWeight.Medium
                    ),
                    placeholder = {
                      Text(
                        text = "ابحث عن فيلم أو مسلسل...",
                        color = AppColors.TextSecondary,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                      )
                    },
                    leadingIcon = {
                      Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = "بحث",
                        tint = AppColors.Accent,
                        modifier = Modifier.size(20.dp)
                      )
                    },
                    trailingIcon = {
                      if (queryInput.isNotEmpty()) {
                        AppIconButton(
                          icon = AppIcons.Close,
                          contentDescription = "مسح البحث",
                          onClick = {
                            activeSearchJob?.cancel()
                            activeSearchJob = null
                            inFlightSearchKey = null
                            queryInput = ""
                            submittedQuery = ""
                            showAllPortal = null
                            isSearching = false
                            hasSearched = false
                            searchingPortals = emptySet()
                            portalResultsMap = emptyMap()
                          }
                        )
                      }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch(queryInput) }),
                    colors = OutlinedTextFieldDefaults.colors(
                      focusedContainerColor = AppColors.Background,
                      unfocusedContainerColor = AppColors.Background,
                      focusedBorderColor = AppColors.Accent,
                      unfocusedBorderColor = AppColors.Accent,
                      focusedTextColor = AppColors.TextPrimary,
                      unfocusedTextColor = AppColors.TextPrimary,
                      cursorColor = AppColors.Accent
                    ),
                    shape = AppRadius.ButtonShape,
                    modifier = Modifier
                      .weight(1f)
                      .heightIn(min = 52.dp)
                      .focusRequester(searchInputFocusRequester)
                      .focusable()
                      .testTag("movie_search_input")
                  )

                  AppPrimaryButton(
                    text = "بحث",
                    icon = AppIcons.Search,
                    enabled = queryInput.isNotBlank(),
                    onClick = { submitSearch(queryInput) },
                    testTag = "movie_search_submit_btn"
                  )

                  val movieHistInteraction = remember { MutableInteractionSource() }
                  val isMovieHistFocused by movieHistInteraction.collectIsFocusedAsState()
                  Surface(
                    color = if (isMovieHistFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                    shape = AppRadius.ButtonShape,
                    border = BorderStroke(
                      width = if (isMovieHistFocused) 2.dp else 1.dp,
                      color = if (isMovieHistFocused) AppColors.AccentFocus else AppColors.Border
                    ),
                    modifier = Modifier
                      .size(48.dp)
                      .clip(AppRadius.ButtonShape)
                      .clickable(interactionSource = movieHistInteraction, indication = null) {
                        showSearchHistoryDialog = true
                      }
                      .focusable(interactionSource = movieHistInteraction)
                      .testTag("btn_movie_search_history")
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        imageVector = AppIcons.History,
                        contentDescription = "سجل البحث",
                        tint = AppColors.Accent,
                        modifier = Modifier.size(20.dp)
                      )
                    }
                  }
                }

                // Routed media type filter pills: All / Movies (TopCinema + EgyBest + Akwam) / Series (TopCinema + EgyBest + Akwam)
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  val filters = listOf<Pair<String?, String>>(
                    null to "الكل",
                    "movie" to "أفلام",
                    "tv" to "مسلسلات"
                  )
                  filters.forEach { (typeValue, label) ->
                    val isSelected = activeMediaType == typeValue
                    val chipInteraction = remember { MutableInteractionSource() }
                    val isFocused by chipInteraction.collectIsFocusedAsState()
                    Surface(
                      color = if (isSelected) AppColors.Accent else if (isFocused) AppColors.SurfaceAlt else AppColors.Background,
                      shape = AppRadius.PillShape,
                      border = BorderStroke(
                        width = if (isFocused) 2.dp else 1.dp,
                        color = if (isSelected || isFocused) AppColors.Accent else AppColors.Border
                      ),
                      modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clip(AppRadius.PillShape)
                        .clickable(interactionSource = chipInteraction, indication = null) {
                          selectMediaTypeFilter(typeValue)
                        }
                        .focusable(interactionSource = chipInteraction)
                        .testTag("search_filter_${typeValue ?: "all"}")
                    ) {
                      Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                      ) {
                        Text(
                          text = label,
                          color = if (isSelected) AppColors.OnAccent else AppColors.TextPrimary,
                          fontSize = 13.sp,
                          fontWeight = FontWeight.SemiBold,
                          maxLines = 1,
                          softWrap = false
                        )
                      }
                    }
                  }
                }

                if (!pendingTargetLabel.isNullOrBlank()) {
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(AppRadius.ButtonShape)
                      .background(AppColors.Accent.copy(alpha = 0.14f))
                      .border(1.dp, AppColors.Accent.copy(alpha = 0.45f), AppRadius.ButtonShape)
                      .padding(horizontal = 12.dp, vertical = 8.dp)
                      .testTag("search_pending_target_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Icon(
                      imageVector = AppIcons.Play,
                      contentDescription = null,
                      tint = AppColors.Accent,
                      modifier = Modifier.size(16.dp)
                    )
                    Text(
                      text = pendingTargetLabel.toWesternDigits(),
                      color = AppColors.TextPrimary,
                      fontSize = 12.5.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis
                    )
                  }
                }
              }
            }
          }

          if (isSearching) {
            item(key = "movie_search_loading") {
              AppCardContainer {
                AppStatusState(
                  message = "جاري البحث عن \"$submittedQuery\"...",
                  isLoading = true,
                  testTag = "search_loading_state"
                )
              }
            }
          } else if (hasSearched) {
            val totalResults = orderedProviders.sumOf { portalResultsMap[it].orEmpty().size }
            val stillSearchingAny = searchingPortals.isNotEmpty()
            item(key = "movie_search_summary") {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = if (totalResults > 0) {
                    "نتائج \"$submittedQuery\" ($totalResults)".toWesternDigits()
                  } else {
                    "نتائج \"$submittedQuery\"".toWesternDigits()
                  },
                  color = AppColors.TextPrimary,
                  fontSize = 16.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f)
                )
                if (stillSearchingAny) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    CircularProgressIndicator(
                      color = AppColors.Accent,
                      strokeWidth = 2.dp,
                      modifier = Modifier.size(14.dp)
                    )
                    Text(
                      text = "جاري استكمال باقي المصادر...",
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.Medium
                    )
                  }
                }
              }
            }

            if (totalResults == 0 && !stillSearchingAny) {
              val allAkwamOnlyAndFailed = orderedProviders.size == 1 &&
                orderedProviders.firstOrNull() == StreamingPortal.AKWAM &&
                SearchAndSubtitlesService.lastAkwamSearchFetchFailed
              item(key = "movie_search_empty") {
                AppCardContainer {
                  AppStatusState(
                    message = if (allAkwamOnlyAndFailed) "تعذر الاتصال بالمصدر حاليا" else "لا توجد نتائج",
                    icon = AppIcons.Search,
                    actionLabel = spellingSuggestion?.let { "بحث عن: $it" },
                    onAction = spellingSuggestion?.let { corrected ->
                      { submitSearch(corrected, activeMediaType) }
                    },
                    testTag = "search_empty_state"
                  )
                }
              }
            } else {
              orderedProviders.forEach { portal ->
                val results = portalResultsMap[portal].orEmpty()
                val portalStillSearching = portal in searchingPortals
                item(key = "search_portal_results_${portal.name}") {
                  PortalResultsSection(
                    portal = portal,
                    query = submittedQuery,
                    results = results,
                    isPortalSearching = portalStillSearching,
                    posterWidth = posterWidth,
                    onItemClick = { item ->
                      onLaunchResultWithSources(
                        item.url,
                        portal,
                        item.title,
                        submittedQuery,
                        portalResultsMap
                      )
                    },
                    onItemLongClick = { item ->
                      activeCardMenu = HomeCardMenuState(
                        title = item.title,
                        subtitle = portal.displayNameArabic,
                        actions = listOf(
                          AppMenuAction(
                            label = "إضافة للمفضلة",
                            icon = AppIcons.Bookmark,
                            onClick = {
                              repository.addBookmark(item.title, item.url, portal)
                              SafeToast.show(context, "تمت الإضافة للمفضلة")
                            }
                          )
                        )
                      )
                    },
                    spellingSuggestion = spellingSuggestion,
                    onSearchSuggestion = { corrected -> submitSearch(corrected, activeMediaType) },
                    onRetryPortalSearch = {
                      val retryQ = submittedQuery.trim()
                      if (retryQ.isNotBlank() && portal !in searchingPortals) {
                        searchingPortals = searchingPortals + portal
                        scope.launch(Dispatchers.IO) {
                          val freshItems = runCatching {
                            searchService.searchSinglePortal(portal, retryQ, activeMediaType)
                          }.getOrDefault(emptyList())
                          withContext(Dispatchers.Main) {
                            val updated = portalResultsMap.toMutableMap()
                            updated[portal] = freshItems
                            portalResultsMap = updated
                            searchingPortals = searchingPortals - portal
                          }
                        }
                      }
                    },
                    onLaunchManualUrl = { manualUrl ->
                      onLaunchResultWithSources(
                        manualUrl,
                        portal,
                        "${portal.displayNameArabic}: $submittedQuery",
                        submittedQuery,
                        portalResultsMap
                      )
                    },
                    onShowAll = {
                      showAllPortal = portal
                    }
                  )
                }
              }
            }
          } else {
            item(key = "movie_search_suggestions") {
              Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Text(
                  text = "اقتراحات سريعة",
                  color = AppColors.TextSecondary,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.SemiBold
                )
                LazyRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  items(quickSuggestions, key = { it }) { chip ->
                    val chipInteraction = remember { MutableInteractionSource() }
                    val isChipFocused by chipInteraction.collectIsFocusedAsState()
                    Surface(
                      onClick = { submitSearch(chip, activeMediaType) },
                      interactionSource = chipInteraction,
                      color = if (isChipFocused) AppColors.SurfaceAlt else AppColors.Surface,
                      shape = AppRadius.PillShape,
                      border = BorderStroke(
                        width = if (isChipFocused) 2.dp else 1.dp,
                        color = if (isChipFocused) AppColors.Accent else AppColors.Border
                      ),
                      modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("movie_search_suggestion_$chip")
                    ) {
                      Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                      ) {
                        Text(
                          text = chip,
                          color = if (isChipFocused) AppColors.Accent else AppColors.TextPrimary,
                          fontSize = 13.5.sp,
                          fontWeight = FontWeight.Medium,
                          maxLines = 1,
                          softWrap = false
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

      showAllPortal?.let { expandedPortal ->
        val expandedResults = portalResultsMap[expandedPortal].orEmpty()
        val canLoadMore = (expandedPortal == StreamingPortal.TOP_CINEMA || expandedPortal == StreamingPortal.AKWAM) &&
          (portalHasMoreMap[expandedPortal] == true)
        val isLoadingMoreNow = portalLoadingMoreSet.contains(expandedPortal)
        ProviderShowAllScreen(
          portal = expandedPortal,
          query = submittedQuery,
          results = expandedResults,
          isCompactMobile = isCompactMobile,
          hasMore = canLoadMore,
          isLoadingMore = isLoadingMoreNow,
          onLoadMore = {
            if (isLoadingMoreNow || !canLoadMore || submittedQuery.isBlank()) return@ProviderShowAllScreen
            val mySearchSeq = searchSeq
            val nextPage = portalNextPageMap[expandedPortal] ?: 2
            portalLoadingMoreSet = portalLoadingMoreSet + expandedPortal
            scope.launch(Dispatchers.IO) {
              val pageRes = try {
                searchService.searchPortalNextPage(
                  portal = expandedPortal,
                  query = submittedQuery,
                  page = nextPage,
                  mediaType = activeMediaType,
                  targetSeason = targetSeason,
                  targetEpisode = targetEpisode
                )
              } catch (_: Throwable) {
                com.example.data.SearchPageResult(emptyList(), hasNextPage = false)
              }
              withContext(Dispatchers.Main) {
                if (searchSeq == mySearchSeq) {
                  val existing = portalResultsMap[expandedPortal].orEmpty()
                  val seen = existing.map { com.example.data.ArabicSeasonSearchHelper.canonicalUrlKey(it.url) }.toHashSet()
                  val uniqueNew = pageRes.items.filter {
                    val key = com.example.data.ArabicSeasonSearchHelper.canonicalUrlKey(it.url)
                    key.isNotBlank() && seen.add(key)
                  }
                  if (uniqueNew.isNotEmpty()) {
                    portalResultsMap = portalResultsMap + (expandedPortal to (existing + uniqueNew))
                  }
                  portalNextPageMap = portalNextPageMap + (expandedPortal to (nextPage + 1))
                  portalHasMoreMap = portalHasMoreMap + (expandedPortal to (pageRes.hasNextPage && uniqueNew.isNotEmpty()))
                  portalLoadingMoreSet = portalLoadingMoreSet - expandedPortal
                }
              }
            }
          },
          onBack = { showAllPortal = null },
          onItemClick = { item ->
            showAllPortal = null
            onLaunchResultWithSources(
              item.url,
              expandedPortal,
              item.title,
              submittedQuery,
              portalResultsMap
            )
          },
          onItemLongClick = { item ->
            activeCardMenu = HomeCardMenuState(
              title = item.title,
              subtitle = expandedPortal.displayNameArabic,
              actions = listOf(
                AppMenuAction(
                  label = "إضافة للمفضلة",
                  icon = AppIcons.Bookmark,
                  onClick = {
                    repository.addBookmark(item.title, item.url, expandedPortal)
                    SafeToast.show(context, "تمت الإضافة للمفضلة")
                  }
                )
              )
            )
          }
        )
      }

      activeCardMenu?.let { menu ->
        AppLongPressMenuSheet(
          title = menu.title,
          subtitle = menu.subtitle,
          actions = menu.actions,
          onDismiss = { activeCardMenu = null }
        )
      }

      if (showSearchHistoryDialog) {
        SearchHistoryDialog(
          history = searchHistoryList,
          onSelectQuery = { q ->
            showSearchHistoryDialog = false
            queryInput = q
            submitSearch(q)
          },
          onDeleteQuery = { q -> repository.deleteSearchHistoryEntry(q) },
          onClearAll = { repository.clearSearchHistory() },
          onDismiss = { showSearchHistoryDialog = false }
        )
      }
    }
  }
}

/**
 * Centered Large Asser TV Search Block (kept full size, centered, flat teal styling):
 * - 52dp input with 1dp accent border and outline search icon
 * - Full-width 46dp accent search button below it
 * - Suggestion chips (Silo, Squid Game, The Last of Us...) as flat outlined pills
 */
@Composable
private fun HomeCenteredSearchBlock(
  searchQuery: String,
  onQueryChange: (String) -> Unit,
  onExecuteSearch: () -> Unit,
  onClearSearch: () -> Unit,
  quickSuggestions: List<String>,
  onSuggestionClick: (String) -> Unit,
  focusRequester: FocusRequester,
  downFocusRequester: FocusRequester? = null,
  onOpenSearchHistory: () -> Unit
) {
  Box(
    modifier = Modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 680.dp)
        .clip(AppRadius.CardShape)
        .background(AppColors.Surface)
        .border(1.dp, AppColors.Border, AppRadius.CardShape)
        .padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      // Single compact horizontal row: Search Input + "بحث" Button + History Button
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = onQueryChange,
          textStyle = TextStyle(
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
          ),
          placeholder = {
            Text(
              text = "ابحث عن فيلم أو مسلسل...",
              color = AppColors.TextSecondary,
              fontSize = 13.5.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          },
          leadingIcon = {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = "بحث",
              tint = AppColors.Accent,
              modifier = Modifier.size(19.dp)
            )
          },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              AppIconButton(
                icon = AppIcons.Close,
                contentDescription = "مسح البحث",
                onClick = onClearSearch
              )
            }
          },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
          keyboardActions = KeyboardActions(onSearch = { onExecuteSearch() }),
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = AppColors.Background,
            unfocusedContainerColor = AppColors.Background,
            focusedBorderColor = AppColors.Accent,
            unfocusedBorderColor = AppColors.Border,
            focusedTextColor = AppColors.TextPrimary,
            unfocusedTextColor = AppColors.TextPrimary,
            cursorColor = AppColors.Accent
          ),
          shape = AppRadius.ButtonShape,
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .focusRequester(focusRequester)
            .focusable()
            .testTag("home_search_input")
        )

        val btnInteraction = remember { MutableInteractionSource() }
        val isBtnFocused by btnInteraction.collectIsFocusedAsState()
        Surface(
          color = if (isBtnFocused) AppColors.Accent else AppColors.AccentSubtle,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isBtnFocused) 2.dp else 1.dp,
            color = AppColors.Accent
          ),
          modifier = Modifier
            .height(48.dp)
            .clip(AppRadius.ButtonShape)
            .clickable(interactionSource = btnInteraction, indication = null, onClick = onExecuteSearch)
            .focusable(interactionSource = btnInteraction)
            .testTag("home_search_submit_btn")
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = null,
              tint = if (isBtnFocused) AppColors.OnAccent else AppColors.Accent,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = "بحث",
              color = if (isBtnFocused) AppColors.OnAccent else AppColors.TextPrimary,
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              softWrap = false
            )
          }
        }

        val histInteraction = remember { MutableInteractionSource() }
        val isHistFocused by histInteraction.collectIsFocusedAsState()
        Surface(
          color = if (isHistFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isHistFocused) 2.dp else 1.dp,
            color = if (isHistFocused) AppColors.Accent else AppColors.Border
          ),
          modifier = Modifier
            .size(48.dp)
            .clip(AppRadius.ButtonShape)
            .clickable(interactionSource = histInteraction, indication = null, onClick = onOpenSearchHistory)
            .focusable(interactionSource = histInteraction)
            .testTag("home_btn_search_history")
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = AppIcons.History,
              contentDescription = "سجل البحث",
              tint = if (isHistFocused) AppColors.Accent else AppColors.TextPrimary,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }

      // Compact suggestion chips row directly underneath
      LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        items(quickSuggestions, key = { it }) { chip ->
          val chipInteraction = remember { MutableInteractionSource() }
          val isChipFocused by chipInteraction.collectIsFocusedAsState()
          Surface(
            color = if (isChipFocused) AppColors.AccentSubtle else AppColors.Background,
            shape = AppRadius.PillShape,
            border = BorderStroke(
              width = if (isChipFocused) 2.dp else 1.dp,
              color = if (isChipFocused) AppColors.Accent else AppColors.Border
            ),
            modifier = Modifier
              .heightIn(min = 32.dp)
              .clip(AppRadius.PillShape)
              .then(
                if (downFocusRequester != null) {
                  Modifier
                    .focusProperties { down = downFocusRequester }
                    .onPreviewKeyEvent { keyEvent ->
                      if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.DirectionDown) {
                        runCatching { downFocusRequester.requestFocus() }.isSuccess
                      } else {
                        false
                      }
                    }
                } else {
                  Modifier
                }
              )
              .clickable(interactionSource = chipInteraction, indication = null) {
                onSuggestionClick(chip)
              }
              .focusable(interactionSource = chipInteraction)
              .testTag("home_suggestion_$chip")
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
              Text(
                text = chip,
                color = if (isChipFocused) AppColors.Accent else AppColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun HorizontalSectionHeader(
  title: String,
  onScrollPrev: (() -> Unit)? = null,
  onScrollNext: (() -> Unit)? = null,
  modifier: Modifier = Modifier
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      text = title.toWesternDigits(),
      color = AppColors.TextPrimary,
      fontSize = 16.5.sp,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f)
    )

    if (onScrollPrev != null && onScrollNext != null) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        val prevInteraction = remember { MutableInteractionSource() }
        val isPrevFocused by prevInteraction.collectIsFocusedAsState()
        Surface(
          color = AppColors.SurfaceAlt,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isPrevFocused) 2.dp else 1.dp,
            color = if (isPrevFocused) AppColors.AccentFocus else AppColors.Border
          ),
          modifier = Modifier
            .size(32.dp)
            .clip(AppRadius.ButtonShape)
            .clickable(interactionSource = prevInteraction, indication = null, onClick = onScrollPrev)
            .focusable(interactionSource = prevInteraction)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = AppIcons.ChevronRight,
              contentDescription = "السابق",
              tint = if (isPrevFocused) AppColors.Accent else AppColors.TextPrimary,
              modifier = Modifier.size(16.dp)
            )
          }
        }

        val nextInteraction = remember { MutableInteractionSource() }
        val isNextFocused by nextInteraction.collectIsFocusedAsState()
        Surface(
          color = AppColors.SurfaceAlt,
          shape = AppRadius.ButtonShape,
          border = BorderStroke(
            width = if (isNextFocused) 2.dp else 1.dp,
            color = if (isNextFocused) AppColors.AccentFocus else AppColors.Border
          ),
          modifier = Modifier
            .size(32.dp)
            .clip(AppRadius.ButtonShape)
            .clickable(interactionSource = nextInteraction, indication = null, onClick = onScrollNext)
            .focusable(interactionSource = nextInteraction)
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = AppIcons.ChevronLeft,
              contentDescription = "التالي",
              tint = if (isNextFocused) AppColors.Accent else AppColors.TextPrimary,
              modifier = Modifier.size(16.dp)
            )
          }
        }
      }
    }
  }
}

/**
 * "كمّل مشاهدة" section directly under the search block.
 * Clean flat cards with teal progress bar; actions (favourite, remove, clear) in long-press menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContinueWatchingSection(
  history: List<HistoryEntry>,
  repository: TvPreferencesRepository? = null,
  rowState: LazyListState = rememberLazyListState(),
  firstItemFocusRequester: FocusRequester? = null,
  onResumeItem: (HistoryEntry) -> Unit,
  onLongPressItem: (HistoryEntry) -> Unit
) {
  val scope = rememberCoroutineScope()
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val validHistory = remember(history) { history.filter { it.url.isNotBlank() } }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("continue_watching_section"),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    HorizontalSectionHeader(
      title = "كمّل مشاهدة",
      onScrollPrev = {
        scope.launch {
          runCatching {
            rowState.scrollToItem((rowState.firstVisibleItemIndex - 4).coerceAtLeast(0))
          }
        }
      },
      onScrollNext = {
        scope.launch {
          runCatching {
            rowState.scrollToItem(
              (rowState.firstVisibleItemIndex + 4).coerceAtMost((validHistory.size - 1).coerceAtLeast(0))
            )
          }
        }
      }
    )

    LazyRow(
      state = rowState,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .focusGroup()
        .mouseWheelHorizontalScroll(
          listState = rowState,
          isRtl = isRtl
        )
    ) {
      itemsIndexed(validHistory, key = { _, it -> it.id }) { idx, entry ->
        val interactionSource = remember { MutableInteractionSource() }
        val isFocused by interactionSource.collectIsFocusedAsState()
        val isSeries = entry.isSeries || entry.seasonNumber > 0 || entry.episodeNumber > 0
        val epLabel = if (entry.seasonNumber > 0 && entry.episodeNumber > 0) {
          formatWestern("S%02dE%02d", entry.seasonNumber, entry.episodeNumber)
        } else if (entry.episodeNumber > 0) {
          formatWestern("E%02d", entry.episodeNumber)
        } else ""

        val cleanDisplayTitle = remember(entry.title, entry.url) {
          TvPreferencesRepository.sanitizeRealMediaTitle(
            rawTitle = entry.title,
            watchUrl = entry.url
          )
        }

        val contentKey = remember(cleanDisplayTitle, entry.seasonNumber, entry.episodeNumber, isSeries) {
          TvPreferencesRepository.buildNormalizedContentKey(
            rawTitle = cleanDisplayTitle,
            seasonNumber = if (entry.seasonNumber > 0) entry.seasonNumber else null,
            episodeNumber = if (entry.episodeNumber > 0) entry.episodeNumber else null,
            isSeries = isSeries
          )
        }
        val resumeHint = remember(contentKey, entry.traktProgressPercent, entry.timestamp, entry.positionMs) {
          repository?.getBestResumeHint(contentKey)
        }
        val directEntryProgress = if (entry.durationMs > 0L && entry.positionMs > 0L) {
          (entry.positionMs.toFloat() / entry.durationMs.toFloat()) * 100f
        } else 0f
        val progressFraction = when {
          directEntryProgress > 0f -> (directEntryProgress / 100f).coerceIn(0.02f, 1f)
          resumeHint != null && resumeHint.progressPercent > 0f -> (resumeHint.progressPercent / 100f).coerceIn(0.02f, 1f)
          entry.traktProgressPercent > 0f -> (entry.traktProgressPercent / 100f).coerceIn(0.02f, 1f)
          else -> 0.15f
        }
        val metaText = buildString {
          if (epLabel.isNotBlank()) append(epLabel)
          if (entry.portal.displayNameArabic.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(entry.portal.displayNameArabic)
          }
          if (entry.serverName.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(entry.serverName)
          }
        }

        Surface(
          color = if (isFocused) AppColors.SurfaceAlt else AppColors.Surface,
          shape = AppRadius.CardShape,
          border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused) AppColors.AccentFocus else AppColors.Border
          ),
          modifier = Modifier
            .width(248.dp)
            .clip(AppRadius.CardShape)
            .then(
              if (idx == 0 && firstItemFocusRequester != null) {
                Modifier.focusRequester(firstItemFocusRequester)
              } else {
                Modifier
              }
            )
            .combinedClickable(
              interactionSource = interactionSource,
              indication = null,
              onClick = { onResumeItem(entry) },
              onLongClick = { onLongPressItem(entry) }
            )
            .focusable(interactionSource = interactionSource)
            .testTag("continue_card_${entry.id}")
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Icon(
                imageVector = AppIcons.Play,
                contentDescription = null,
                tint = AppColors.Accent,
                modifier = Modifier.size(18.dp)
              )
              Text(
                text = cleanDisplayTitle.toWesternDigits(),
                color = if (isFocused) AppColors.Accent else AppColors.TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
            }

            if (metaText.isNotBlank()) {
              Text(
                text = metaText.toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }

            LinearProgressIndicator(
              progress = { progressFraction },
              color = AppColors.Accent,
              trackColor = AppColors.SurfaceAlt,
              modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(AppRadius.PillShape)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun HomeUpNextPosterRow(
  items: List<UpNextItem>,
  posterWidth: Dp,
  rowState: LazyListState = rememberLazyListState(),
  firstItemFocusRequester: FocusRequester? = null,
  onPlayItem: (UpNextItem) -> Unit,
  onLongPressItem: (UpNextItem) -> Unit
) {
  val scope = rememberCoroutineScope()
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    HorizontalSectionHeader(
      title = "التالي للمشاهدة",
      onScrollPrev = {
        scope.launch {
          runCatching {
            rowState.scrollToItem((rowState.firstVisibleItemIndex - 4).coerceAtLeast(0))
          }
        }
      },
      onScrollNext = {
        scope.launch {
          runCatching {
            rowState.scrollToItem(
              (rowState.firstVisibleItemIndex + 4).coerceAtMost((items.size - 1).coerceAtLeast(0))
            )
          }
        }
      }
    )

    LazyRow(
      state = rowState,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier
        .fillMaxWidth()
        .focusGroup()
        .mouseWheelHorizontalScroll(
          listState = rowState,
          isRtl = isRtl
        )
    ) {
      itemsIndexed(items, key = { _, it -> it.id }) { idx, item ->
        val epBadge = formatWestern("S%02dE%02d", item.seasonNumber, item.episodeNumber)
        UniformPosterCard(
          title = item.showTitle,
          posterUrl = item.posterUrl,
          cornerChipText = "",
          topStartBadge = epBadge,
          rankNumber = null,
          cardWidth = posterWidth,
          focusRequester = if (idx == 0) firstItemFocusRequester else null,
          onClick = { onPlayItem(item) },
          onLongClick = { onLongPressItem(item) },
          testTag = "home_up_next_${item.id}"
        )
      }
    }
  }
}

@Composable
private fun HomePosterRow(
  title: String,
  items: List<CatalogMediaItem>,
  showRankChip: Boolean,
  posterWidth: Dp,
  rowListState: LazyListState = rememberLazyListState(),
  firstItemFocusRequester: FocusRequester? = null,
  onItemClick: (CatalogMediaItem) -> Unit,
  onItemLongClick: (CatalogMediaItem) -> Unit
) {
  val rowScope = rememberCoroutineScope()
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    HorizontalSectionHeader(
      title = title,
      onScrollPrev = {
        rowScope.launch {
          runCatching {
            rowListState.scrollToItem((rowListState.firstVisibleItemIndex - 4).coerceAtLeast(0))
          }
        }
      },
      onScrollNext = {
        rowScope.launch {
          runCatching {
            rowListState.scrollToItem(
              (rowListState.firstVisibleItemIndex + 4).coerceAtMost((items.size - 1).coerceAtLeast(0))
            )
          }
        }
      }
    )

    LazyRow(
      state = rowListState,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier
        .fillMaxWidth()
        .focusGroup()
        .mouseWheelHorizontalScroll(
          listState = rowListState,
          isRtl = isRtl
        )
    ) {
      itemsIndexed(items, key = { _, it -> it.id }) { index, media ->
        UniformPosterCard(
          title = media.title,
          posterUrl = media.posterUrl,
          cornerChipText = media.rating.trim().toWesternDigits(),
          rankNumber = if (showRankChip) index + 1 else null,
          cardWidth = posterWidth,
          focusRequester = if (index == 0) firstItemFocusRequester else null,
          onFocused = {},
          onClick = { onItemClick(media) },
          onLongClick = { onItemLongClick(media) },
          testTag = "catalog_card_${media.id}"
        )
      }
    }
  }
}

@Composable
private fun PosterArtworkBox(
  title: String,
  posterUrl: String,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val lightweight = LocalLightweightMode.current
  val isStockOrBlank = remember(posterUrl) {
    posterUrl.isBlank() || posterUrl.contains("images.unsplash.com", ignoreCase = true)
  }
  var imageLoadFailed by remember(posterUrl) { mutableStateOf(false) }

  val useLowRamDecode = remember(lightweight) {
    lightweight || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P || com.example.AppRuntimeMemoryGuard.isLowRamDevice(context)
  }

  val imageRequest = remember(posterUrl, isStockOrBlank, useLowRamDecode) {
    if (!isStockOrBlank) {
      ImageRequest.Builder(context)
        .data(posterUrl)
        .size(200, 300)
        .bitmapConfig(if (useLowRamDecode) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        .allowHardware(!useLowRamDecode)
        .crossfade(false)
        .build()
    } else null
  }

  Box(modifier = modifier.fillMaxSize()) {
    if (imageRequest != null && !imageLoadFailed) {
      AsyncImage(
        model = imageRequest,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        onError = { imageLoadFailed = true },
        modifier = Modifier.fillMaxSize()
      )
    } else {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(AppColors.SurfaceAlt)
          .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = AppIcons.Tv,
            contentDescription = null,
            tint = AppColors.TextSecondary.copy(alpha = 0.55f),
            modifier = Modifier.size(28.dp)
          )
          Text(
            text = title.toWesternDigits(),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = AppColors.TextPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
          )
        }
      }
    }
  }
}

/**
 * Uniform 2:3 Poster Card used across every Home row and search result row:
 * - Same 2:3 aspect ratio everywhere
 * - Coil request capped at 200x300px for 1GB RAM Android 7 smoothness
 * - 1 title line with ellipsis
 * - Small rating chip in corner only when rating parses as Double in 1.0..10.0 and is not "0" or "0.0"
 * - Rank chip (#1, #2...) ONLY when showRankChip = true (Top 10 rows)
 * - Long-press opens single actions menu
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UniformPosterCard(
  title: String,
  posterUrl: String,
  cornerChipText: String = "",
  topStartBadge: String = "",
  rowHeaderTitle: String = "",
  rankNumber: Int? = null,
  cardWidth: Dp = 136.dp,
  titleMaxLines: Int = 1,
  focusRequester: FocusRequester? = null,
  onFocused: () -> Unit = {},
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
  testTag: String = "poster_card"
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val cleanRatingBadge = remember(cornerChipText) {
    cornerChipText.trim()
      .removePrefix("★")
      .removePrefix("⭐")
      .trim()
  }
  val showRatingBadge = remember(cleanRatingBadge) {
    if (cleanRatingBadge.isBlank() || cleanRatingBadge == "0" || cleanRatingBadge == "0.0") {
      false
    } else {
      val parsed = cleanRatingBadge.toDoubleOrNull()
      parsed != null && parsed in 1.0..10.0
    }
  }
  val showTopStartBadge = remember(topStartBadge, rowHeaderTitle) {
    topStartBadge.isNotBlank() && !topStartBadge.equals(rowHeaderTitle, ignoreCase = true)
  }

  Column(
    modifier = Modifier
      .width(cardWidth)
      .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
      .onFocusChanged { if (it.isFocused) onFocused() }
      .combinedClickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
        onLongClick = onLongClick
      )
      .focusable(interactionSource = interactionSource)
      .testTag(testTag),
    verticalArrangement = Arrangement.spacedBy(6.dp)
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(2f / 3f)
        .clip(AppRadius.CardShape)
        .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
        .border(
          width = if (isFocused) 2.dp else 1.dp,
          color = if (isFocused) AppColors.AccentFocus else AppColors.Border,
          shape = AppRadius.CardShape
        )
    ) {
      PosterArtworkBox(
        title = title,
        posterUrl = posterUrl
      )

      // Rank chip ONLY on Top 10 rows, or topStartBadge when non-blank and not duplicating row header
      if (rankNumber != null) {
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(6.dp)
            .clip(AppRadius.ChipShape)
            .background(AppColors.Accent)
            .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = "#$rankNumber".toWesternDigits(),
            color = AppColors.OnAccent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
          )
        }
      } else if (showTopStartBadge) {
        Box(
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(6.dp)
            .clip(AppRadius.ChipShape)
            .background(AppColors.ChipSurface)
            .border(1.dp, AppColors.Border, AppRadius.ChipShape)
            .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = topStartBadge.toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
          )
        }
      }

      // Rating badge in top-end corner strictly only when rating parses as Double in 1.0..10.0
      if (showRatingBadge) {
        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(6.dp)
            .clip(AppRadius.ChipShape)
            .background(AppColors.ChipSurface)
            .border(
              1.dp,
              AppColors.RatingAmber.copy(alpha = 0.55f),
              AppRadius.ChipShape
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = cleanRatingBadge.toWesternDigits(),
            color = AppColors.RatingAmber,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
          )
        }
      }
    }

    Text(
      text = title.toWesternDigits(),
      color = if (isFocused) AppColors.Accent else AppColors.TextPrimary,
      fontSize = 13.5.sp,
      lineHeight = if (titleMaxLines > 1) 17.sp else 18.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = titleMaxLines,
      softWrap = true,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortalResultsSection(
  portal: StreamingPortal,
  query: String,
  results: List<SearchResultItem>,
  isPortalSearching: Boolean = false,
  posterWidth: Dp = 136.dp,
  onItemClick: (SearchResultItem) -> Unit,
  onItemLongClick: ((SearchResultItem) -> Unit)? = null,
  spellingSuggestion: String? = null,
  onSearchSuggestion: ((String) -> Unit)? = null,
  onRetryPortalSearch: (() -> Unit)? = null,
  onLaunchManualUrl: ((String) -> Unit)? = null,
  onShowAll: (() -> Unit)? = null
) {
  val portalRowState = rememberLazyListState()
  val portalRowScope = rememberCoroutineScope()

  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text(
          text = portal.displayNameArabic,
          color = AppColors.TextPrimary,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (isPortalSearching) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier
              .size(14.dp)
              .testTag("portal_searching_indicator_${portal.id}")
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        Text(
          text = if (isPortalSearching && results.isEmpty()) {
            "جاري البحث..."
          } else {
            "${results.size} نتيجة".toWesternDigits()
          },
          color = if (isPortalSearching && results.isEmpty()) AppColors.Accent else AppColors.TextSecondary,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          softWrap = false
        )

        if (results.isNotEmpty() && onShowAll != null) {
          val showAllInteraction = remember { MutableInteractionSource() }
          val isShowAllFocused by showAllInteraction.collectIsFocusedAsState()
          Surface(
            color = if (isShowAllFocused) AppColors.Accent else AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isShowAllFocused) 2.dp else 1.dp,
              color = if (isShowAllFocused) AppColors.AccentFocus else AppColors.Border
            ),
            modifier = Modifier
              .heightIn(min = 36.dp)
              .clip(AppRadius.ButtonShape)
              .clickable(interactionSource = showAllInteraction, indication = null, onClick = onShowAll)
              .focusable(interactionSource = showAllInteraction)
              .testTag("btn_show_all_${portal.id}")
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
              Text(
                text = "عرض الكل",
                color = if (isShowAllFocused) AppColors.OnAccent else AppColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
              )
            }
          }
        }

        if (results.size > 8) {
          val prevInteraction = remember { MutableInteractionSource() }
          val isPrevFocused by prevInteraction.collectIsFocusedAsState()
          Surface(
            color = AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isPrevFocused) 2.dp else 1.dp,
              color = if (isPrevFocused) AppColors.AccentFocus else AppColors.Border
            ),
            modifier = Modifier
              .size(36.dp)
              .clip(AppRadius.ButtonShape)
              .clickable(interactionSource = prevInteraction, indication = null) {
                portalRowScope.launch {
                  runCatching {
                    portalRowState.scrollToItem(
                      (portalRowState.firstVisibleItemIndex - 4).coerceAtLeast(0)
                    )
                  }
                }
              }
              .focusable(interactionSource = prevInteraction)
              .testTag("btn_scroll_prev_${portal.id}")
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = "السابق",
                tint = if (isPrevFocused) AppColors.Accent else AppColors.TextPrimary,
                modifier = Modifier.size(18.dp)
              )
            }
          }

          val nextInteraction = remember { MutableInteractionSource() }
          val isNextFocused by nextInteraction.collectIsFocusedAsState()
          Surface(
            color = AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isNextFocused) 2.dp else 1.dp,
              color = if (isNextFocused) AppColors.AccentFocus else AppColors.Border
            ),
            modifier = Modifier
              .size(36.dp)
              .clip(AppRadius.ButtonShape)
              .clickable(interactionSource = nextInteraction, indication = null) {
                portalRowScope.launch {
                  runCatching {
                    portalRowState.scrollToItem(
                      (portalRowState.firstVisibleItemIndex + 4).coerceAtMost((results.size - 1).coerceAtLeast(0))
                    )
                  }
                }
              }
              .focusable(interactionSource = nextInteraction)
              .testTag("btn_scroll_next_${portal.id}")
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = AppIcons.ChevronLeft,
                contentDescription = "التالي",
                tint = if (isNextFocused) AppColors.Accent else AppColors.TextPrimary,
                modifier = Modifier.size(18.dp)
              )
            }
          }
        }
      }
    }

    if (isPortalSearching && results.isEmpty()) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 56.dp)
          .testTag("portal_loading_${portal.id}")
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          CircularProgressIndicator(
            color = AppColors.Accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp)
          )
          Text(
            text = "جاري البحث في ${portal.displayNameArabic}...",
            color = AppColors.TextSecondary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium
          )
        }
      }
    } else if (results.isEmpty()) {
      val isAkwamFetchFailure = portal == StreamingPortal.AKWAM &&
        !isPortalSearching &&
        SearchAndSubtitlesService.lastAkwamSearchFetchFailed
      val emptyPortalMessage = if (isAkwamFetchFailure) {
        "تعذر الاتصال بالمصدر حاليا"
      } else {
        "لا توجد نتائج في ${portal.displayNameArabic}"
      }
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 56.dp)
          .testTag("portal_empty_${portal.id}")
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Icon(
              imageVector = AppIcons.Search,
              contentDescription = null,
              tint = AppColors.TextSecondary,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = emptyPortalMessage,
              color = AppColors.TextSecondary,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }

          if (isAkwamFetchFailure && onRetryPortalSearch != null) {
            val retryInteraction = remember { MutableInteractionSource() }
            val isRetryFocused by retryInteraction.collectIsFocusedAsState()
            Surface(
              color = if (isRetryFocused) AppColors.Accent else AppColors.AccentSubtle,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(
                width = if (isRetryFocused) 2.dp else 1.dp,
                color = if (isRetryFocused) AppColors.AccentFocus else AppColors.Accent
              ),
              modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(AppRadius.ButtonShape)
                .clickable(interactionSource = retryInteraction, indication = null, onClick = onRetryPortalSearch)
                .focusable(interactionSource = retryInteraction)
                .testTag("btn_retry_akwam_search")
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Icon(
                  imageVector = AppIcons.Refresh,
                  contentDescription = null,
                  tint = if (isRetryFocused) AppColors.OnAccent else AppColors.Accent,
                  modifier = Modifier.size(15.dp)
                )
                Text(
                  text = "إعادة المحاولة",
                  color = if (isRetryFocused) AppColors.OnAccent else AppColors.Accent,
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.Bold
                )
              }
            }
          }
        }
      }
    } else if (results.size <= 8) {
      FlowRow(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        results.forEach { item ->
          UniformPosterCard(
            title = item.title,
            posterUrl = item.posterUrl,
            cornerChipText = item.rating.toWesternDigits(),
            rowHeaderTitle = portal.displayNameArabic,
            rankNumber = null,
            cardWidth = posterWidth,
            titleMaxLines = 3,
            onClick = { onItemClick(item) },
            onLongClick = onItemLongClick?.let { cb -> { cb(item) } },
            testTag = "result_card_${item.id}"
          )
        }
      }
    } else {
      val portalIsRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
      LazyRow(
        state = portalRowState,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .focusGroup()
          .mouseWheelHorizontalScroll(
            listState = portalRowState,
            isRtl = portalIsRtl
          )
      ) {
        items(results, key = { it.id }) { item ->
          UniformPosterCard(
            title = item.title,
            posterUrl = item.posterUrl,
            cornerChipText = item.rating.toWesternDigits(),
            rowHeaderTitle = portal.displayNameArabic,
            rankNumber = null,
            cardWidth = posterWidth,
            titleMaxLines = 3,
            onClick = { onItemClick(item) },
            onLongClick = onItemLongClick?.let { cb -> { cb(item) } },
            testTag = "result_card_${item.id}"
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderShowAllScreen(
  portal: StreamingPortal,
  query: String,
  results: List<SearchResultItem>,
  isCompactMobile: Boolean,
  hasMore: Boolean = false,
  isLoadingMore: Boolean = false,
  onLoadMore: (() -> Unit)? = null,
  onBack: () -> Unit,
  onItemClick: (SearchResultItem) -> Unit,
  onItemLongClick: ((SearchResultItem) -> Unit)? = null
) {
  BackHandler(onBack = onBack)

  val listState = rememberLazyListState()
  val dragScope = rememberCoroutineScope()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(AppColors.Background)
      .testTag("provider_show_all_screen_${portal.id}")
  ) {
    AppFullScreenHeader(
      title = "${portal.displayNameArabic} (${results.size})".toWesternDigits(),
      subtitle = query.trim().takeIf { it.isNotBlank() },
      onBack = onBack,
      testTag = "provider_show_all_header_${portal.id}"
    )

    LazyColumn(
      state = listState,
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth()
        .focusGroup()
        .pointerInput(listState) {
          detectVerticalDragGestures { _, dragAmount ->
            dragScope.launch {
              listState.dispatchRawDelta(-dragAmount)
            }
          }
        },
      contentPadding = PaddingValues(
        horizontal = if (isCompactMobile) 14.dp else 20.dp,
        vertical = 12.dp
      ),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      itemsIndexed(results, key = { idx, item -> "${item.id}_$idx" }) { idx, item ->
        val rowInteraction = remember { MutableInteractionSource() }
        val isRowFocused by rowInteraction.collectIsFocusedAsState()
        val cleanRating = remember(item.rating) {
          item.rating.trim().removePrefix("★").removePrefix("⭐").trim()
        }
        val validRating = remember(cleanRating) {
          val parsed = cleanRating.toDoubleOrNull()
          if (parsed != null && parsed in 1.0..10.0) cleanRating else ""
        }
        val cleanYear = item.year.trim()

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(AppRadius.CardShape)
            .background(if (isRowFocused) AppColors.SurfaceAlt else AppColors.Surface)
            .border(
              width = if (isRowFocused) 2.dp else 1.dp,
              color = if (isRowFocused) AppColors.AccentFocus else AppColors.Border,
              shape = AppRadius.CardShape
            )
            .combinedClickable(
              interactionSource = rowInteraction,
              indication = null,
              onClick = { onItemClick(item) },
              onLongClick = onItemLongClick?.let { cb -> { cb(item) } }
            )
            .focusable(interactionSource = rowInteraction)
            .padding(10.dp)
            .testTag("show_all_row_${portal.id}_$idx"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          Box(
            modifier = Modifier
              .width(64.dp)
              .aspectRatio(2f / 3f)
              .clip(AppRadius.ButtonShape)
              .background(AppColors.Background)
              .border(1.dp, AppColors.Border, AppRadius.ButtonShape)
          ) {
            PosterArtworkBox(
              title = item.title,
              posterUrl = item.posterUrl
            )
          }

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Text(
              text = item.title.toWesternDigits(),
              color = if (isRowFocused) AppColors.Accent else AppColors.TextPrimary,
              fontSize = 14.5.sp,
              lineHeight = 19.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 3,
              softWrap = true,
              overflow = TextOverflow.Ellipsis
            )

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = portal.displayNameArabic,
                color = AppColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
              )

              if (cleanYear.isNotBlank()) {
                Text(
                  text = cleanYear.toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  softWrap = false
                )
              }

              if (validRating.isNotBlank()) {
                Text(
                  text = "★ $validRating".toWesternDigits(),
                  color = AppColors.RatingAmber,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }
      }

      if (hasMore && onLoadMore != null) {
        item(key = "load_more_footer_${portal.id}") {
          val loadMoreInteraction = remember { MutableInteractionSource() }
          val isLoadMoreFocused by loadMoreInteraction.collectIsFocusedAsState()
          Surface(
            color = if (isLoadMoreFocused) AppColors.Accent else AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isLoadMoreFocused) 2.dp else 1.dp,
              color = if (isLoadMoreFocused) AppColors.TextPrimary else AppColors.Accent
            ),
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 6.dp, bottom = 12.dp)
              .heightIn(min = 50.dp)
              .clip(AppRadius.ButtonShape)
              .clickable(interactionSource = loadMoreInteraction, indication = null) {
                if (!isLoadingMore) onLoadMore()
              }
              .focusable(interactionSource = loadMoreInteraction)
              .testTag("btn_show_all_load_more_${portal.id}")
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center
            ) {
              if (isLoadingMore) {
                CircularProgressIndicator(
                  color = if (isLoadMoreFocused) AppColors.OnAccent else AppColors.Accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                  text = "جاري تحميل نتائج أقدم...",
                  color = if (isLoadMoreFocused) AppColors.OnAccent else AppColors.TextPrimary,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.Bold
                )
              } else {
                Text(
                  text = "تحميل نتائج أقدم (صفحة التالي)",
                  color = if (isLoadMoreFocused) AppColors.OnAccent else AppColors.Accent,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.Bold
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun SourcesManagementDialog(
  repository: TvPreferencesRepository,
  onDismiss: () -> Unit
) {
  var selectedPortalForEdit by remember { mutableStateOf<StreamingPortal?>(null) }
  var editNameAr by remember { mutableStateOf("") }
  var editNameEn by remember { mutableStateOf("") }
  var editHomeUrl by remember { mutableStateOf("") }
  var editSearchUrl by remember { mutableStateOf("") }
  var editEnabled by remember { mutableStateOf(true) }

  AppBottomSheetContainer(
    title = selectedPortalForEdit?.let { "تعديل ${it.displayNameArabic}" } ?: "إدارة المصادر",
    onDismiss = {
      if (selectedPortalForEdit != null) selectedPortalForEdit = null else onDismiss()
    },
    testTag = "sources_management_sheet"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      if (selectedPortalForEdit == null) {
        val portals = StreamingPortal.values().toList()
        portals.forEachIndexed { idx, portal ->
          AppListRow(
            icon = AppIcons.Server,
            title = portal.displayNameArabic,
            subtitle = portal.homeUrl.ifBlank { "غير مفعّل" },
            isActive = portal.isEnabled,
            showDivider = idx < portals.lastIndex,
            onClick = {
              selectedPortalForEdit = portal
              editNameAr = portal.displayNameArabic
              editNameEn = portal.displayNameEnglish
              editHomeUrl = portal.homeUrl
              editSearchUrl = portal.searchBaseUrl
              editEnabled = portal.isEnabled
            }
          )
        }
      } else {
        val portal = selectedPortalForEdit!!
        val isCustom = portal == StreamingPortal.PORTAL_5

        if (isCustom) {
          OutlinedTextField(
            value = editNameAr,
            onValueChange = { editNameAr = it },
            label = { Text("الاسم بالعربية") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
              focusedContainerColor = AppColors.Background,
              unfocusedContainerColor = AppColors.Background,
              focusedBorderColor = AppColors.Accent,
              unfocusedBorderColor = AppColors.Border,
              focusedTextColor = AppColors.TextPrimary,
              unfocusedTextColor = AppColors.TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
          )
          OutlinedTextField(
            value = editNameEn,
            onValueChange = { editNameEn = it },
            label = { Text("الاسم بالإنجليزية") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
              focusedContainerColor = AppColors.Background,
              unfocusedContainerColor = AppColors.Background,
              focusedBorderColor = AppColors.Accent,
              unfocusedBorderColor = AppColors.Border,
              focusedTextColor = AppColors.TextPrimary,
              unfocusedTextColor = AppColors.TextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
          )
        }

        OutlinedTextField(
          value = editHomeUrl,
          onValueChange = { editHomeUrl = it },
          label = { Text("الرابط الرئيسي") },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = AppColors.Background,
            unfocusedContainerColor = AppColors.Background,
            focusedBorderColor = AppColors.Accent,
            unfocusedBorderColor = AppColors.Border,
            focusedTextColor = AppColors.TextPrimary,
            unfocusedTextColor = AppColors.TextPrimary
          ),
          modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
          value = editSearchUrl,
          onValueChange = { editSearchUrl = it },
          label = { Text("رابط البحث") },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = AppColors.Background,
            unfocusedContainerColor = AppColors.Background,
            focusedBorderColor = AppColors.Accent,
            unfocusedBorderColor = AppColors.Border,
            focusedTextColor = AppColors.TextPrimary,
            unfocusedTextColor = AppColors.TextPrimary
          ),
          modifier = Modifier.fillMaxWidth()
        )

        if (isCustom) {
          AppListRow(
            icon = AppIcons.Check,
            title = "تفعيل المصدر",
            checked = editEnabled,
            onCheckedChange = { editEnabled = it },
            showDivider = false
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          AppOutlineButton(
            text = "إلغاء",
            onClick = { selectedPortalForEdit = null },
            modifier = Modifier.weight(1f)
          )
          AppPrimaryButton(
            text = "حفظ",
            onClick = {
              if (editHomeUrl.isNotBlank()) {
                repository.savePortal(
                  portal = portal,
                  nameAr = editNameAr,
                  nameEn = editNameEn,
                  homeUrl = editHomeUrl,
                  searchUrl = editSearchUrl,
                  enabled = if (isCustom) editEnabled else true
                )
                selectedPortalForEdit = null
              }
            },
            modifier = Modifier.weight(1f)
          )
        }
      }
    }
  }
}

private fun Modifier.mouseWheelHorizontalScroll(
  listState: LazyListState,
  isRtl: Boolean
): Modifier = this.pointerInput(listState, isRtl) {
  awaitPointerEventScope {
    while (true) {
      val event = awaitPointerEvent(pass = PointerEventPass.Main)
      if (event.type != PointerEventType.Scroll) continue
      val scrollX = event.changes.firstOrNull()?.scrollDelta?.x ?: 0f
      if (scrollX != 0f) {
        val stepPx = (if (isRtl) -scrollX else scrollX) * 90f
        listState.dispatchRawDelta(stepPx)
        event.changes.forEach { it.consume() }
      }
    }
  }
}

fun getSpellingSuggestion(query: String): String? {
  val clean = query.trim().lowercase()
  if (clean.isBlank()) return null

  val popularShows = listOf(
    "Futurama", "Silo", "Z Nation", "The Walking Dead", "Peaky Blinders",
    "Breaking Bad", "Game of Thrones", "From", "الحشاشين", "Severance",
    "The Last of Us", "Succession", "Friends", "Stranger Things", "Dark",
    "The Boys", "Rick and Morty", "Sherlock", "Fargo", "True Detective",
    "Dexter", "The Office", "Black Mirror", "Better Call Saul", "Vikings",
    "House of the Dragon", "Narcos", "Squid Game", "Attack on Titan", "Death Note",
    "Simpsons", "Family Guy", "South Park", "Bojack Horseman", "Batman", "Spider-Man",
    "Lost", "Prison Break", "Suits", "Lucifer", "The Crown", "Westworld", "The Witcher",
    "The Mandalorian", "The Bear", "Shogun", "Fallout", "The White Lotus", "Euphoria"
  )

  var bestMatch: String? = null
  var minDistance = 3

  for (show in popularShows) {
    val distance = calculateLevenshteinDistance(clean, show.lowercase())
    if (distance < minDistance) {
      minDistance = distance
      bestMatch = show
    }
  }

  return bestMatch
}

private fun calculateLevenshteinDistance(s1: String, s2: String): Int {
  val dp = Array(s1.length + 1) { IntArray(s2.length + 1) }
  for (i in 0..s1.length) dp[i][0] = i
  for (j in 0..s2.length) dp[0][j] = j
  for (i in 1..s1.length) {
    for (j in 1..s2.length) {
      val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
      dp[i][j] = minOf(
        dp[i - 1][j] + 1,
        dp[i][j - 1] + 1,
        dp[i - 1][j - 1] + cost
      )
    }
  }
  return dp[s1.length][s2.length]
}
