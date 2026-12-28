package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.AppDisplayMode
import com.example.data.SearchAndSubtitlesService
import com.example.data.TmdbCatalogClient
import com.example.data.TmdbEmbedProviders
import com.example.data.TmdbWorkSummary
import com.example.data.TvPreferencesRepository
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Layer placed above the existing MovieSearchScreen:
 * - Primary tab: TMDB unified search with one card per work (deduplicated strictly by TMDB id).
 * - Secondary tab ("من المصادر"): mounts the existing MovieSearchScreen completely unchanged.
 * - Tapping a TMDB card opens WorkDetailScreen; tapping Play delegates directly to the existing
 *   MovieSearchScreen / source-selection flow unchanged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedSearchScreen(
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
  onPlayDirectEmbedUrl: (url: String, providerId: String, providerName: String, title: String, tmdbId: Int, isMovie: Boolean, season: Int, episode: Int) -> Unit = { _, _, _, _, _, _, _, _ -> },
  pendingTargetLabel: String? = null,
  targetSeason: Int = 0,
  targetEpisode: Int = 0,
  targetYear: String = "",
  targetTmdbId: Int = 0,
  preferArabicPortals: Boolean = false,
  searchFocusRequester: FocusRequester? = null,
  modifier: Modifier = Modifier
) {
  // 0 = TMDB unified cards, 1 = "من المصادر" (existing MovieSearchScreen unchanged)
  var selectedTab by remember(requestNonce, pendingTargetLabel) {
    mutableIntStateOf(if (!pendingTargetLabel.isNullOrBlank()) 1 else 0)
  }

  // Selected work for WorkDetailScreen
  var selectedWork by remember(requestNonce) { mutableStateOf<TmdbWorkSummary?>(null) }

  // Source-picker override when Play is tapped from WorkDetailScreen
  var sourceQuery by remember(requestNonce) { mutableStateOf(initialQuery) }
  var sourceMediaType by remember(requestNonce) { mutableStateOf(initialMediaType) }
  var sourceTargetSeason by remember(requestNonce) { mutableIntStateOf(targetSeason) }
  var sourceTargetEpisode by remember(requestNonce) { mutableIntStateOf(targetEpisode) }
  var sourceTargetYear by remember(requestNonce) { mutableStateOf(targetYear) }
  var sourceTargetTmdbId by remember(requestNonce) { mutableIntStateOf(targetTmdbId) }
  var sourcePendingLabel by remember(requestNonce) { mutableStateOf(pendingTargetLabel) }
  var sourceNonce by remember(requestNonce) { mutableIntStateOf(requestNonce) }

  // TMDB search state
  val context = LocalContext.current
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val displayMode by repository.displayModeFlow.collectAsState()
  val inputFocusRequester = searchFocusRequester ?: remember { FocusRequester() }

  var queryInput by remember(requestNonce) { mutableStateOf(initialQuery.trim()) }
  var submittedQuery by remember(requestNonce) { mutableStateOf(initialQuery.trim()) }
  var tmdbResults by remember { mutableStateOf<List<TmdbWorkSummary>>(emptyList()) }
  var isSearchingTmdb by remember { mutableStateOf(false) }
  var hasSearchedTmdb by remember { mutableStateOf(false) }
  var tmdbSearchNonce by remember(requestNonce) {
    mutableIntStateOf(if (initialQuery.isNotBlank() && pendingTargetLabel.isNullOrBlank()) 1 else 0)
  }

  LaunchedEffect(tmdbSearchNonce) {
    if (tmdbSearchNonce <= 0) return@LaunchedEffect
    val q = submittedQuery.trim()
    if (q.isBlank()) {
      tmdbResults = emptyList()
      isSearchingTmdb = false
      hasSearchedTmdb = false
      return@LaunchedEffect
    }
    isSearchingTmdb = true
    hasSearchedTmdb = true
    val raw = TmdbCatalogClient.searchMulti(context, q, mediaTypeFilter = initialMediaType)
    // Strict deduplication by TMDB id
    val seen = HashSet<Int>()
    tmdbResults = raw.filter { seen.add(it.tmdbId) }
    isSearchingTmdb = false
  }

  fun runTmdbSearch(raw: String) {
    val clean = raw.trim()
    if (clean.isBlank()) return
    keyboardController?.hide()
    focusManager.clearFocus()
    queryInput = clean
    submittedQuery = clean
    selectedWork = null
    selectedTab = 0
    tmdbSearchNonce += 1
  }

  fun openSourcesForPlay(
    query: String,
    mediaType: String,
    season: Int,
    episode: Int,
    year: String,
    tmdbId: Int
  ) {
    sourceQuery = query
    sourceMediaType = mediaType
    sourceTargetSeason = season
    sourceTargetEpisode = episode
    sourceTargetYear = year
    sourceTargetTmdbId = tmdbId
    sourcePendingLabel = if (mediaType != "movie" && episode > 0) {
      val epTag = "S${season.coerceAtLeast(1).toString().padStart(2, '0')}E${episode.toString().padStart(2, '0')}"
      "اختر المصدر لتشغيل: $query ($epTag)"
    } else {
      "اختر المصدر لتشغيل: $query"
    }
    sourceNonce += 1
    selectedWork = null
    selectedTab = 1
  }

  // If WorkDetailScreen is open, show it above search
  val activeWork = selectedWork
  if (activeWork != null) {
    WorkDetailScreen(
      summary = activeWork,
      searchService = searchService,
      onPlayMovie = { query, year, tmdbId ->
        openSourcesForPlay(
          query = query,
          mediaType = "movie",
          season = 0,
          episode = 0,
          year = year,
          tmdbId = tmdbId
        )
      },
      onPlayEpisode = { query, seasonNumber, episodeNumber, year, tmdbId ->
        openSourcesForPlay(
          query = query,
          mediaType = "tv",
          season = seasonNumber,
          episode = episodeNumber,
          year = year,
          tmdbId = tmdbId
        )
      },
      onPlayDirectEmbedUrl = onPlayDirectEmbedUrl,
      onBack = { selectedWork = null },
      modifier = modifier
    )
    return
  }

  // Secondary tab: "من المصادر" -> delegates straight to existing MovieSearchScreen unchanged
  if (selectedTab == 1) {
    BackHandler {
      if (!pendingTargetLabel.isNullOrBlank()) {
        onCloseSearch()
      } else {
        selectedTab = 0
      }
    }
    Column(modifier = modifier.fillMaxSize()) {
      SearchModeTabBar(
        selectedTab = selectedTab,
        onSelectTab = { tab ->
          if (tab == 0 && submittedQuery.isBlank() && queryInput.isNotBlank()) {
            submittedQuery = queryInput.trim()
            tmdbSearchNonce += 1
          }
          selectedTab = tab
        }
      )
      if (sourceTargetTmdbId > 0) {
        val isMovieTarget = sourceMediaType == "movie" || sourceTargetEpisode <= 0
        val providersVer by TmdbEmbedProviders.stateVersion.collectAsState()
        val enabledProviders = remember(providersVer, sourceTargetTmdbId, isMovieTarget, sourceTargetSeason, sourceTargetEpisode) {
          TmdbEmbedProviders.getEnabledStates(
            context = context,
            tmdbId = sourceTargetTmdbId,
            isMovie = isMovieTarget,
            season = sourceTargetSeason.coerceAtLeast(1),
            episode = sourceTargetEpisode.coerceAtLeast(1)
          )
        }
        if (enabledProviders.isNotEmpty()) {
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.Surface)
                .padding(horizontal = 14.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "مصادر TMDB (${enabledProviders.size})".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                enabledProviders.forEach { st ->
                  val p = st.provider
                  val failed = st.failedForCurrentEpisode
                  Surface(
                    color = if (failed) AppColors.DangerSubtle else AppColors.Background,
                    shape = AppRadius.ChipShape,
                    border = BorderStroke(
                      1.dp,
                      if (failed) AppColors.Danger.copy(alpha = 0.55f) else AppColors.Border
                    ),
                    modifier = Modifier.clickable {
                      val url = p.buildUrl(
                        tmdbId = sourceTargetTmdbId,
                        isMovie = isMovieTarget,
                        season = sourceTargetSeason.coerceAtLeast(1),
                        episode = sourceTargetEpisode.coerceAtLeast(1)
                      )
                      if (url.isNotBlank()) {
                        onPlayDirectEmbedUrl(
                          url,
                          p.id,
                          p.displayName,
                          sourceQuery.ifBlank { "TMDB #$sourceTargetTmdbId" },
                          sourceTargetTmdbId,
                          isMovieTarget,
                          if (isMovieTarget) 0 else sourceTargetSeason.coerceAtLeast(1),
                          if (isMovieTarget) 0 else sourceTargetEpisode.coerceAtLeast(1)
                        )
                      }
                    }
                  ) {
                    Text(
                      text = (if (failed) "${p.displayName} (فشل)" else p.displayName).toWesternDigits(),
                      color = if (failed) AppColors.Danger else AppColors.TextPrimary,
                      fontSize = 11.sp,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                  }
                }
              }
            }
          }
        }
      }
      MovieSearchScreen(
        initialQuery = sourceQuery,
        initialMediaType = sourceMediaType,
        requestNonce = sourceNonce,
        activePortal = activePortal,
        repository = repository,
        searchService = searchService,
        pendingTargetLabel = sourcePendingLabel,
        targetSeason = sourceTargetSeason,
        targetEpisode = sourceTargetEpisode,
        targetYear = sourceTargetYear,
        targetTmdbId = sourceTargetTmdbId,
        preferArabicPortals = preferArabicPortals,
        onLaunchResultWithSources = onLaunchResultWithSources,
        onCloseSearch = onCloseSearch,
        searchFocusRequester = searchFocusRequester,
        modifier = Modifier.weight(1f)
      )
    }
    return
  }

  BackHandler(onBack = onCloseSearch)

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    BoxWithConstraints(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("unified_search_screen")
    ) {
      val isCompactMobile = displayMode == AppDisplayMode.MOBILE || maxWidth < 720.dp
      val columns = if (isCompactMobile) 3 else 5

      Column(modifier = Modifier.fillMaxSize()) {
        AppFullScreenHeader(
          title = "البحث",
          subtitle = "بطاقات TMDB الموحّدة",
          onBack = onCloseSearch,
          testTag = "unified_search_header"
        )

        SearchModeTabBar(
          selectedTab = selectedTab,
          onSelectTab = { tab ->
            if (tab == 1) {
              val clean = queryInput.trim()
              if (clean.isNotBlank() && sourceQuery != clean) {
                sourceQuery = clean
                sourceMediaType = initialMediaType
                sourceTargetSeason = 0
                sourceTargetEpisode = 0
                sourceTargetYear = ""
                sourceTargetTmdbId = 0
                sourcePendingLabel = null
                sourceNonce += 1
              }
            }
            selectedTab = tab
          }
        )

        // Search input box
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (isCompactMobile) 14.dp else 20.dp, vertical = 12.dp),
          contentAlignment = Alignment.Center
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .widthIn(max = 720.dp),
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
                      queryInput = ""
                      submittedQuery = ""
                      tmdbResults = emptyList()
                      hasSearchedTmdb = false
                    }
                  )
                }
              },
              singleLine = true,
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              keyboardActions = KeyboardActions(onSearch = { runTmdbSearch(queryInput) }),
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = AppColors.Surface,
                unfocusedContainerColor = AppColors.Surface,
                focusedBorderColor = AppColors.Accent,
                unfocusedBorderColor = AppColors.Border,
                focusedTextColor = AppColors.TextPrimary,
                unfocusedTextColor = AppColors.TextPrimary,
                cursorColor = AppColors.Accent
              ),
              shape = AppRadius.ButtonShape,
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .focusRequester(inputFocusRequester)
                .focusable()
                .testTag("unified_search_input")
            )
            AppPrimaryButton(
              text = "بحث",
              icon = AppIcons.Search,
              enabled = queryInput.isNotBlank(),
              onClick = { runTmdbSearch(queryInput) },
              testTag = "unified_search_submit_btn"
            )
          }
        }

        // Content area
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
          contentAlignment = Alignment.Center
        ) {
          when {
            isSearchingTmdb -> {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                CircularProgressIndicator(
                  color = AppColors.Accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(28.dp)
                )
                Text(
                  text = "جاري البحث في TMDB...",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
            }
            hasSearchedTmdb && tmdbResults.isEmpty() -> {
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp)
              ) {
                Text(
                  text = "لا توجد نتائج مطابقة لـ \"$submittedQuery\"",
                  color = AppColors.TextPrimary,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium
                )
                AppOutlineButton(
                  text = "البحث في من المصادر",
                  onClick = {
                    sourceQuery = submittedQuery
                    sourceNonce += 1
                    selectedTab = 1
                  }
                )
              }
            }
            tmdbResults.isNotEmpty() -> {
              LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                  horizontal = if (isCompactMobile) 14.dp else 20.dp,
                  vertical = 8.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
              ) {
                items(tmdbResults, key = { "tmdb_${it.tmdbId}" }) { item ->
                  TmdbSearchWorkCard(
                    item = item,
                    onClick = { selectedWork = item }
                  )
                }
              }
            }
            else -> {
              Text(
                text = "اكتب اسم الفيلم أو المسلسل ثم اضغط بحث",
                color = AppColors.TextSecondary,
                fontSize = 14.sp
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SearchModeTabBar(
  selectedTab: Int,
  onSelectTab: (Int) -> Unit
) {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .background(AppColors.Surface)
        .padding(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      SearchTabPill(
        label = "النتائج",
        selected = selectedTab == 0,
        onClick = { onSelectTab(0) },
        testTag = "search_tab_tmdb"
      )
      SearchTabPill(
        label = "من المصادر",
        selected = selectedTab == 1,
        onClick = { onSelectTab(1) },
        testTag = "search_tab_sources"
      )
    }
  }
}

@Composable
private fun SearchTabPill(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  Surface(
    color = if (selected) AppColors.AccentSubtle else AppColors.Background,
    shape = AppRadius.PillShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.AccentFocus
        selected -> AppColors.Accent
        else -> AppColors.Border
      }
    ),
    modifier = Modifier
      .focusable(interactionSource = interactionSource)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .testTag(testTag)
  ) {
    Text(
      text = label,
      color = if (selected) AppColors.Accent else AppColors.TextSecondary,
      fontSize = 13.sp,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
    )
  }
}

@Composable
private fun TmdbSearchWorkCard(
  item: TmdbWorkSummary,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Column(
    modifier = Modifier
      .fillMaxWidth()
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
      .testTag("tmdb_card_${item.tmdbId}")
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(2f / 3f)
        .background(AppColors.SurfaceAlt)
    ) {
      if (item.posterUrl.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(item.posterUrl)
            .crossfade(false)
            .build(),
          contentDescription = item.title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
      // فيلم / مسلسل badge
      Surface(
        color = AppColors.ChipSurface,
        shape = AppRadius.ChipShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(6.dp)
      ) {
        Text(
          text = item.typeBadgeAr,
          color = AppColors.Accent,
          fontSize = 10.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
      }
      // Rating badge
      if (item.rating.isNotBlank()) {
        Surface(
          color = AppColors.ChipSurface,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, AppColors.RatingAmber.copy(alpha = 0.5f)),
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(6.dp)
        ) {
          Text(
            text = "★ ${item.rating}".toWesternDigits(),
            color = AppColors.RatingAmber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
          )
        }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
      Text(
        text = item.title,
        color = AppColors.TextPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
      if (item.year.isNotBlank()) {
        Text(
          text = item.year.toWesternDigits(),
          color = AppColors.TextSecondary,
          fontSize = 11.sp,
          maxLines = 1
        )
      }
    }
  }
}
