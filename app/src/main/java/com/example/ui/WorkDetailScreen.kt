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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.example.data.LocalLibraryStore
import com.example.data.SearchAndSubtitlesService
import com.example.data.TmdbCatalogClient
import com.example.data.TmdbEmbedProviders
import com.example.data.TmdbEpisode
import com.example.data.TmdbSeasonSummary
import com.example.data.TmdbWorkDetail
import com.example.data.TmdbWorkSummary
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PortalAvailabilityState {
  CHECKING,
  FOUND,
  NOT_FOUND
}

/**
 * Work detail page backed by TMDB metadata.
 * - Hero backdrop, title, year, rating, genres, overview.
 * - Movie: single Play button.
 * - Series: season dropdown + episode rows (number, title, runtime, air date, thumbnail).
 * - Background lazy check of enabled portals using the existing SearchAndSubtitlesService unchanged.
 * - Tapping Play delegates to the existing source-selection flow unchanged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkDetailScreen(
  summary: TmdbWorkSummary,
  searchService: SearchAndSubtitlesService,
  onPlayMovie: (query: String, year: String, tmdbId: Int) -> Unit,
  onPlayEpisode: (query: String, seasonNumber: Int, episodeNumber: Int, year: String, tmdbId: Int) -> Unit,
  onPlayDirectEmbedUrl: (url: String, providerId: String, providerName: String, title: String, tmdbId: Int, isMovie: Boolean, season: Int, episode: Int) -> Unit = { _, _, _, _, _, _, _, _ -> },
  onLaunchPortalResult: ((item: SearchResultItem, isMovie: Boolean, season: Int, episode: Int, tmdbId: Int) -> Unit)? = null,
  onBack: () -> Unit,
  modifier: Modifier = Modifier
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val backFocusRequester = remember { FocusRequester() }
  val bookmarks by LocalLibraryStore.bookmarksFlow.collectAsState()
  val isSaved = remember(bookmarks, summary.tmdbId) {
    bookmarks.any { it.tmdbId == summary.tmdbId }
  }
  LaunchedEffect(Unit) {
    LocalLibraryStore.ensureLoaded(context)
  }

  var detail by remember(summary.tmdbId, summary.mediaType) {
    mutableStateOf<TmdbWorkDetail?>(
      TmdbWorkDetail(
        tmdbId = summary.tmdbId,
        mediaType = summary.mediaType,
        title = summary.title,
        originalTitle = summary.originalTitle,
        year = summary.year,
        posterUrl = summary.posterUrl,
        backdropUrl = summary.backdropUrl,
        rating = summary.rating,
        overview = summary.overview
      )
    )
  }
  var isLoadingDetail by remember(summary.tmdbId, summary.mediaType) { mutableStateOf(true) }

  var selectedSeasonNumber by remember(summary.tmdbId) { mutableIntStateOf(1) }
  var seasonDropdownExpanded by remember { mutableStateOf(false) }
  var episodes by remember(summary.tmdbId, selectedSeasonNumber) { mutableStateOf<List<TmdbEpisode>>(emptyList()) }
  var isLoadingEpisodes by remember(summary.tmdbId, selectedSeasonNumber) { mutableStateOf(false) }
  var sourceSheetTarget by remember(summary.tmdbId) { mutableStateOf<Pair<Int, Int>?>(null) } // null=closed, (season, episode) where (0,0)=movie

  val enabledPortals = remember(summary.mediaType) {
    SearchAndSubtitlesService.resolveSearchPortals(mediaType = summary.mediaType)
      .filter { it.isEnabled }
  }
  var portalStatusMap by remember(summary.tmdbId, summary.mediaType) {
    mutableStateOf<Map<StreamingPortal, Pair<PortalAvailabilityState, Int>>>(
      enabledPortals.associateWith { PortalAvailabilityState.CHECKING to 0 }
    )
  }

  // Load TMDB work detail
  LaunchedEffect(summary.tmdbId, summary.mediaType) {
    isLoadingDetail = true
    val loaded = TmdbCatalogClient.getWorkDetail(context, summary.tmdbId, summary.mediaType)
    if (loaded != null) {
      detail = loaded
      if (!loaded.isMovie && loaded.seasons.isNotEmpty()) {
        val hasCurrent = loaded.seasons.any { it.seasonNumber == selectedSeasonNumber }
        if (!hasCurrent) {
          selectedSeasonNumber = loaded.seasons.first().seasonNumber
        }
      }
    }
    isLoadingDetail = false
  }

  // Load episodes when selected season changes (for series)
  val currentDetail = detail
  LaunchedEffect(summary.tmdbId, summary.mediaType, selectedSeasonNumber, currentDetail?.seasons?.size) {
    if (currentDetail != null && !currentDetail.isMovie && selectedSeasonNumber > 0) {
      isLoadingEpisodes = true
      episodes = TmdbCatalogClient.getSeasonEpisodes(context, summary.tmdbId, selectedSeasonNumber)
      isLoadingEpisodes = false
    }
  }

  // Lazily check which enabled portals have the title (calls existing search unchanged)
  val searchTitle = remember(currentDetail, summary) {
    (currentDetail?.originalTitle?.takeIf { it.isNotBlank() }
      ?: currentDetail?.title?.takeIf { it.isNotBlank() }
      ?: summary.originalTitle.ifBlank { summary.title })
  }
  LaunchedEffect(summary.tmdbId, summary.mediaType, searchTitle) {
    if (searchTitle.isBlank() || enabledPortals.isEmpty()) return@LaunchedEffect
    portalStatusMap = enabledPortals.associateWith { PortalAvailabilityState.CHECKING to 0 }
    try {
      withContext(Dispatchers.IO) {
        searchService.searchAllPortalsProgressive(
          query = searchTitle,
          mediaType = summary.mediaType,
          targetYear = currentDetail?.year ?: summary.year,
          targetTmdbId = summary.tmdbId
        ) { portal, items ->
          if (enabledPortals.contains(portal)) {
            val state = if (items.isNotEmpty()) PortalAvailabilityState.FOUND else PortalAvailabilityState.NOT_FOUND
            withContext(Dispatchers.Main) {
              portalStatusMap = portalStatusMap + (portal to (state to items.size))
            }
          }
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Throwable) {
      portalStatusMap = portalStatusMap.mapValues { (_, pair) ->
        if (pair.first == PortalAvailabilityState.CHECKING) PortalAvailabilityState.NOT_FOUND to 0 else pair
      }
    }
  }

  val activeDetail = currentDetail ?: TmdbWorkDetail(
    tmdbId = summary.tmdbId,
    mediaType = summary.mediaType,
    title = summary.title,
    originalTitle = summary.originalTitle,
    year = summary.year,
    posterUrl = summary.posterUrl,
    backdropUrl = summary.backdropUrl,
    rating = summary.rating,
    overview = summary.overview
  )

  val tmdbProvidersVersion by TmdbEmbedProviders.stateVersion.collectAsState()
  val enabledTmdbProviders = remember(tmdbProvidersVersion, summary.tmdbId, summary.mediaType, selectedSeasonNumber) {
    TmdbEmbedProviders.getEnabledStates(
      context = context,
      tmdbId = summary.tmdbId,
      isMovie = summary.isMovie,
      season = selectedSeasonNumber,
      episode = 1
    )
  }

  val playQuery = activeDetail.originalTitle.ifBlank { activeDetail.title }

  val pendingSourceTarget = sourceSheetTarget
  if (pendingSourceTarget != null) {
    val (sheetSeason, sheetEpisode) = pendingSourceTarget
    val sheetIsMovie = activeDetail.isMovie || sheetEpisode <= 0
    WorkDetailSourceSheet(
      title = activeDetail.title,
      searchQuery = playQuery,
      year = activeDetail.year,
      tmdbId = activeDetail.tmdbId,
      isMovie = sheetIsMovie,
      seasonNumber = sheetSeason,
      episodeNumber = sheetEpisode,
      searchService = searchService,
      onSelectTmdbProvider = { provider, builtUrl ->
        sourceSheetTarget = null
        onPlayDirectEmbedUrl(
          builtUrl,
          provider.id,
          provider.displayName,
          activeDetail.title,
          activeDetail.tmdbId,
          sheetIsMovie,
          if (sheetIsMovie) 0 else sheetSeason,
          if (sheetIsMovie) 0 else sheetEpisode
        )
      },
      onSelectPortalResult = { item ->
        sourceSheetTarget = null
        if (onLaunchPortalResult != null) {
          onLaunchPortalResult(item, sheetIsMovie, sheetSeason, sheetEpisode, activeDetail.tmdbId)
        } else if (sheetIsMovie) {
          onPlayMovie(playQuery, activeDetail.year, activeDetail.tmdbId)
        } else {
          onPlayEpisode(playQuery, sheetSeason, sheetEpisode, activeDetail.year, activeDetail.tmdbId)
        }
      },
      onDismiss = { sourceSheetTarget = null }
    )
    return
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .testTag("work_detail_screen")
    ) {
      AppFullScreenHeader(
        title = activeDetail.title,
        subtitle = buildString {
          append(activeDetail.typeBadgeAr)
          if (activeDetail.year.isNotBlank()) append(" • ${activeDetail.year}".toWesternDigits())
        },
        onBack = onBack,
        backButtonFocusRequester = backFocusRequester,
        testTag = "work_detail_header"
      )

      LazyColumn(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
      ) {
        // Hero Backdrop
        item(key = "work_hero") {
          val heroUrl = activeDetail.backdropUrl.ifBlank { activeDetail.posterUrl }
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .aspectRatio(16f / 7f)
              .background(AppColors.Surface)
          ) {
            if (heroUrl.isNotBlank()) {
              AsyncImage(
                model = ImageRequest.Builder(context)
                  .data(heroUrl)
                  .crossfade(false)
                  .build(),
                contentDescription = activeDetail.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
              )
            }
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(AppColors.Background.copy(alpha = 0.35f))
            )
            // Type badge
            Surface(
              color = AppColors.ChipSurface,
              shape = AppRadius.ChipShape,
              border = BorderStroke(1.dp, AppColors.Border),
              modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(14.dp)
            ) {
              Text(
                text = activeDetail.typeBadgeAr,
                color = AppColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
              )
            }
          }
        }

        // Title, year, rating, genres, overview
        item(key = "work_meta") {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = activeDetail.title,
                color = AppColors.TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              AppOutlineButton(
                text = if (isSaved) "محفوظ" else "حفظ",
                icon = AppIcons.Bookmark,
                onClick = {
                  val workToSave = summary.copy(
                    title = activeDetail.title,
                    originalTitle = activeDetail.originalTitle,
                    year = activeDetail.year,
                    posterUrl = activeDetail.posterUrl.ifBlank { summary.posterUrl },
                    backdropUrl = activeDetail.backdropUrl.ifBlank { summary.backdropUrl },
                    rating = activeDetail.rating,
                    overview = activeDetail.overview
                  )
                  scope.launch {
                    val savedNow = LocalLibraryStore.toggleBookmark(context, workToSave)
                    SafeToast.show(context, if (savedNow) "تم الحفظ في مكتبتي" else "تمت الإزالة من مكتبتي")
                  }
                },
                testTag = "work_detail_bookmark_btn"
              )
            }

            Row(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              if (activeDetail.year.isNotBlank()) {
                Text(
                  text = activeDetail.year.toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium
                )
              }
              if (activeDetail.rating.isNotBlank()) {
                Surface(
                  color = AppColors.WarningSubtle,
                  shape = AppRadius.ChipShape,
                  border = BorderStroke(1.dp, AppColors.RatingAmber.copy(alpha = 0.45f))
                ) {
                  Text(
                    text = "★ ${activeDetail.rating}".toWesternDigits(),
                    color = AppColors.RatingAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                  )
                }
              }
              if (activeDetail.runtimeMinutes > 0) {
                Text(
                  text = "${activeDetail.runtimeMinutes} د".toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
            }

            if (activeDetail.genres.isNotEmpty()) {
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                activeDetail.genres.forEach { genre ->
                  Surface(
                    color = AppColors.SurfaceAlt,
                    shape = AppRadius.ChipShape,
                    border = BorderStroke(1.dp, AppColors.Border)
                  ) {
                    Text(
                      text = genre,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                  }
                }
              }
            }

            if (activeDetail.overview.isNotBlank()) {
              Text(
                text = activeDetail.overview,
                color = AppColors.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 21.sp
              )
            } else if (isLoadingDetail) {
              Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                CircularProgressIndicator(
                  color = AppColors.Accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(16.dp)
                )
                Text(
                  text = "جاري تحميل التفاصيل...",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
            }
          }
        }

        // Lazy background portal availability row
        if (enabledPortals.isNotEmpty()) {
          item(key = "work_portal_status") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "توفر المصادر",
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                enabledPortals.forEach { portal ->
                  val (status, count) = portalStatusMap[portal] ?: (PortalAvailabilityState.CHECKING to 0)
                  val (bg, border, labelColor, statusLabel) = when (status) {
                    PortalAvailabilityState.CHECKING -> Quad(
                      AppColors.Surface,
                      AppColors.Border,
                      AppColors.TextSecondary,
                      "${portal.displayNameArabic}: جاري الفحص"
                    )
                    PortalAvailabilityState.FOUND -> Quad(
                      AppColors.SuccessSubtle,
                      AppColors.Success.copy(alpha = 0.5f),
                      AppColors.Success,
                      "${portal.displayNameArabic}: متوفر ($count)".toWesternDigits()
                    )
                    PortalAvailabilityState.NOT_FOUND -> Quad(
                      AppColors.Surface,
                      AppColors.Border,
                      AppColors.TextSecondary.copy(alpha = 0.7f),
                      "${portal.displayNameArabic}: غير متوفر"
                    )
                  }
                  Surface(
                    color = bg,
                    shape = AppRadius.ChipShape,
                    border = BorderStroke(1.dp, border)
                  ) {
                    Text(
                      text = statusLabel,
                      color = labelColor,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.Medium,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                  }
                }
              }
            }
          }
        }

        // Enabled TMDB Embed Providers (always offered even when the 3 portals return nothing)
        if (enabledTmdbProviders.isNotEmpty()) {
          item(key = "work_tmdb_providers") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "مصادر TMDB المباشرة (${enabledTmdbProviders.size})".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                enabledTmdbProviders.forEach { st ->
                  val p = st.provider
                  val failed = st.failedForCurrentEpisode
                  val interaction = remember { MutableInteractionSource() }
                  val isFocused by interaction.collectIsFocusedAsState()
                  Surface(
                    color = when {
                      isFocused -> AppColors.AccentSubtle
                      failed -> AppColors.DangerSubtle
                      else -> AppColors.Surface
                    },
                    shape = AppRadius.ChipShape,
                    border = BorderStroke(
                      width = if (isFocused) 2.dp else 1.dp,
                      color = when {
                        isFocused -> AppColors.AccentFocus
                        failed -> AppColors.Danger.copy(alpha = 0.55f)
                        else -> AppColors.Border
                      }
                    ),
                    modifier = Modifier
                      .focusable(interactionSource = interaction)
                      .clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = {
                          val seasonNum = if (activeDetail.isMovie) 0 else selectedSeasonNumber.coerceAtLeast(1)
                          val episodeNum = if (activeDetail.isMovie) 0 else 1
                          val embedUrl = p.buildUrl(
                            tmdbId = activeDetail.tmdbId,
                            isMovie = activeDetail.isMovie,
                            season = seasonNum.coerceAtLeast(1),
                            episode = episodeNum.coerceAtLeast(1)
                          )
                          if (embedUrl.isNotBlank()) {
                            scope.launch {
                              LocalLibraryStore.recordTmdbMapping(context, activeDetail.title, activeDetail.tmdbId)
                            }
                            onPlayDirectEmbedUrl(
                              embedUrl,
                              p.id,
                              p.displayName,
                              activeDetail.title,
                              activeDetail.tmdbId,
                              activeDetail.isMovie,
                              seasonNum,
                              episodeNum
                            )
                          }
                        }
                      )
                  ) {
                    val label = buildString {
                      append(p.displayName)
                      if (failed) append(" (فشل)")
                      else if (st.successCount > 0) append(" (${st.successCount})")
                    }
                    Text(
                      text = label.toWesternDigits(),
                      color = if (failed) AppColors.Danger else AppColors.TextPrimary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.Medium,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                  }
                }
              }
            }
          }
        }

        // Movie: Single Play button
        if (activeDetail.isMovie) {
          item(key = "work_movie_play") {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
              AppPrimaryButton(
                text = "تشغيل",
                icon = AppIcons.Play,
                onClick = {
                  scope.launch {
                    LocalLibraryStore.recordTmdbMapping(context, activeDetail.title, activeDetail.tmdbId)
                    LocalLibraryStore.recordTmdbMapping(context, playQuery, activeDetail.tmdbId)
                  }
                  sourceSheetTarget = 0 to 0
                },
                modifier = Modifier.fillMaxWidth(),
                testTag = "work_detail_play_movie_btn"
              )
            }
          }
        } else {
          // Series: Season Dropdown
          item(key = "work_season_selector") {
            val seasons: List<TmdbSeasonSummary> = activeDetail.seasons
            val currentSeason = seasons.firstOrNull { it.seasonNumber == selectedSeasonNumber }
            val seasonLabel = if (currentSeason != null) {
              "${currentSeason.name} (${currentSeason.episodeCount} حلقة)".toWesternDigits()
            } else {
              "الموسم $selectedSeasonNumber".toWesternDigits()
            }
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
            ) {
              val ddInteraction = remember { MutableInteractionSource() }
              val isDdFocused by ddInteraction.collectIsFocusedAsState()
              Surface(
                color = if (isDdFocused) AppColors.AccentSubtle else AppColors.Surface,
                shape = AppRadius.ButtonShape,
                border = BorderStroke(
                  width = if (isDdFocused) 2.dp else 1.dp,
                  color = if (isDdFocused) AppColors.AccentFocus else AppColors.Border
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .focusable(interactionSource = ddInteraction)
                  .clickable(
                    interactionSource = ddInteraction,
                    indication = null,
                    onClick = { seasonDropdownExpanded = true }
                  )
                  .testTag("work_detail_season_dropdown")
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = seasonLabel,
                    color = AppColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                  )
                  Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = "اختر الموسم",
                    tint = AppColors.Accent,
                    modifier = Modifier.size(20.dp)
                  )
                }
              }

              DropdownMenu(
                expanded = seasonDropdownExpanded,
                onDismissRequest = { seasonDropdownExpanded = false },
                modifier = Modifier.background(AppColors.Surface)
              ) {
                seasons.forEach { season ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = "${season.name} (${season.episodeCount} حلقة)".toWesternDigits(),
                        color = if (season.seasonNumber == selectedSeasonNumber) AppColors.Accent else AppColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = if (season.seasonNumber == selectedSeasonNumber) FontWeight.Bold else FontWeight.Normal
                      )
                    },
                    onClick = {
                      selectedSeasonNumber = season.seasonNumber
                      seasonDropdownExpanded = false
                    }
                  )
                }
              }
            }
          }

          if (isLoadingEpisodes) {
            item(key = "work_episodes_loading") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                CircularProgressIndicator(
                  color = AppColors.Accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(18.dp)
                )
                Text(
                  text = "جاري تحميل الحلقات...",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
            }
          } else if (episodes.isEmpty()) {
            item(key = "work_episodes_empty") {
              Text(
                text = "لا توجد حلقات متاحة لهذا الموسم حالياً.",
                color = AppColors.TextSecondary,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
              )
            }
          } else {
            items(episodes, key = { "ep_${it.seasonNumber}_${it.episodeNumber}" }) { ep ->
              TmdbEpisodeRow(
                episode = ep,
                fallbackThumb = activeDetail.backdropUrl.ifBlank { activeDetail.posterUrl },
                onClick = {
                  scope.launch {
                    LocalLibraryStore.recordTmdbMapping(context, activeDetail.title, activeDetail.tmdbId)
                    LocalLibraryStore.recordTmdbMapping(context, playQuery, activeDetail.tmdbId)
                  }
                  sourceSheetTarget = ep.seasonNumber to ep.episodeNumber
                },
                modifier = Modifier.padding(horizontal = 16.dp)
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TmdbEpisodeRow(
  episode: TmdbEpisode,
  fallbackThumb: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val thumbUrl = episode.stillUrl.ifBlank { fallbackThumb }

  Row(
    modifier = modifier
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
        onClick = onClick
      )
      .padding(10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    // Episode thumbnail
    Box(
      modifier = Modifier
        .width(112.dp)
        .aspectRatio(16f / 9f)
        .clip(AppRadius.ChipShape)
        .background(AppColors.SurfaceAlt),
      contentAlignment = Alignment.Center
    ) {
      if (thumbUrl.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(thumbUrl)
            .crossfade(false)
            .build(),
          contentDescription = episode.name,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }
      Surface(
        color = AppColors.ChipSurface,
        shape = AppRadius.ChipShape,
        modifier = Modifier
          .align(Alignment.BottomStart)
          .padding(4.dp)
      ) {
        Text(
          text = "${episode.episodeNumber}".toWesternDigits(),
          color = AppColors.Accent,
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
        )
      }
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      Text(
        text = "${episode.episodeNumber}. ${episode.name.ifBlank { "الحلقة ${episode.episodeNumber}" }}".toWesternDigits(),
        color = AppColors.TextPrimary,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )
      Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        if (episode.runtimeMinutes > 0) {
          Text(
            text = "${episode.runtimeMinutes} د".toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.sp
          )
        }
        if (episode.airDate.isNotBlank()) {
          Text(
            text = episode.airDate.toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.sp
          )
        }
      }
    }
  }
}

private data class Quad<A, B, C, D>(
  val first: A,
  val second: B,
  val third: C,
  val fourth: D
)
