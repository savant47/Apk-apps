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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.TvPreferencesRepository
import com.example.model.MatchStatus
import com.example.model.MatchesFeedSnapshot
import com.example.model.MergedSportsMatch
import com.example.model.SourceFetchError
import com.example.sports.SportsHtmlToolkit
import com.example.sports.SportsMatchMergerAndSelector
import com.example.sports.SportsMatchesRepository
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private enum class MatchesFilterMode(val label: String) {
  ALL("الكل"),
  LIVE("مباشر"),
  BY_LEAGUE("حسب البطولة")
}

@Composable
fun MatchesScreen(
  prefsRepository: TvPreferencesRepository,
  sportsRepository: SportsMatchesRepository,
  onSelectMatch: (MergedSportsMatch) -> Unit,
  modifier: Modifier = Modifier
) {
  val scope = rememberCoroutineScope()
  val sportsSources by prefsRepository.sportsSourcesFlow.collectAsState()

  var snapshot by remember { mutableStateOf<MatchesFeedSnapshot?>(null) }
  var isLoading by remember { mutableStateOf(true) }
  var isRefreshing by remember { mutableStateOf(false) }
  var filterMode by remember { mutableStateOf(MatchesFilterMode.ALL) }
  var selectedLeague by remember { mutableStateOf<String?>(null) }

  suspend fun loadFeed(forceRefresh: Boolean) {
    if (snapshot == null) isLoading = true else isRefreshing = true
    try {
      snapshot = sportsRepository.getMatchesFeed(forceRefresh = forceRefresh)
    } finally {
      isLoading = false
      isRefreshing = false
    }
  }

  // Reload immediately whenever sports sources change, plus auto-refresh every 60 seconds
  LaunchedEffect(sportsSources) {
    loadFeed(forceRefresh = false)
    while (isActive) {
      delay(SportsMatchesRepository.CACHE_TTL_MS)
      loadFeed(forceRefresh = true)
    }
  }

  val liveMatches = snapshot?.liveMatches.orEmpty()
  val todayMatches = snapshot?.todayMatches.orEmpty()
  val allMatches = snapshot?.allMatches.orEmpty()
  val sourceErrors = snapshot?.sourceErrors.orEmpty()

  val availableLeagues = remember(allMatches) {
    allMatches.map { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } }.distinct()
  }

  val displayedLive = remember(liveMatches, filterMode, selectedLeague) {
    when (filterMode) {
      MatchesFilterMode.BY_LEAGUE -> {
        val target = selectedLeague
        if (target.isNullOrBlank()) liveMatches
        else liveMatches.filter { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } == target }
      }
      else -> liveMatches
    }
  }

  val displayedToday = remember(todayMatches, filterMode, selectedLeague) {
    when (filterMode) {
      MatchesFilterMode.LIVE -> emptyList()
      MatchesFilterMode.BY_LEAGUE -> {
        val target = selectedLeague
        if (target.isNullOrBlank()) todayMatches
        else todayMatches.filter { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } == target }
      }
      MatchesFilterMode.ALL -> todayMatches
    }
  }

  val groupedLive = remember(displayedLive) { SportsMatchMergerAndSelector.groupByLeague(displayedLive) }
  val groupedToday = remember(displayedToday) { SportsMatchMergerAndSelector.groupByLeague(displayedToday) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(AppColors.Background)
      .testTag("screen_matches")
  ) {
    // Filter & Refresh Bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      LazyRow(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        items(MatchesFilterMode.values()) { mode ->
          val countSuffix = when (mode) {
            MatchesFilterMode.ALL -> if (allMatches.isNotEmpty()) " (${allMatches.size})" else ""
            MatchesFilterMode.LIVE -> if (liveMatches.isNotEmpty()) " (${liveMatches.size})" else ""
            MatchesFilterMode.BY_LEAGUE -> ""
          }
          MatchesFilterPill(
            text = "${mode.label}$countSuffix",
            selected = filterMode == mode,
            onClick = {
              filterMode = mode
              if (mode != MatchesFilterMode.BY_LEAGUE) selectedLeague = null
            },
            testTag = "filter_matches_${mode.name.lowercase()}"
          )
        }
      }

      Surface(
        onClick = {
          if (!isRefreshing && !isLoading) {
            scope.launch { loadFeed(forceRefresh = true) }
          }
        },
        color = AppColors.Surface,
        shape = AppRadius.ButtonShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("btn_matches_refresh")
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          if (isRefreshing) {
            CircularProgressIndicator(
              color = AppColors.Accent,
              strokeWidth = 2.dp,
              modifier = Modifier.size(16.dp)
            )
          } else {
            Icon(
              imageVector = AppIcons.Refresh,
              contentDescription = "تحديث المباريات",
              tint = AppColors.Accent,
              modifier = Modifier.size(18.dp)
            )
          }
          Text(
            text = "تحديث",
            color = AppColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
          )
        }
      }
    }

    // Secondary League Selector Chips when "حسب البطولة" is active
    if (filterMode == MatchesFilterMode.BY_LEAGUE && availableLeagues.isNotEmpty()) {
      LazyRow(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        item {
          MatchesFilterPill(
            text = "كل البطولات",
            selected = selectedLeague == null,
            onClick = { selectedLeague = null },
            testTag = "filter_league_all"
          )
        }
        items(availableLeagues, key = { it }) { league ->
          MatchesFilterPill(
            text = league,
            selected = selectedLeague == league,
            onClick = { selectedLeague = league },
            testTag = "filter_league_${league.hashCode()}"
          )
        }
      }
    }

    // Content List
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      // Compact Per-Source Error Banner (never blocks working sources)
      if (sourceErrors.isNotEmpty()) {
        item(key = "source_errors_strip") {
          SportsSourceErrorsStrip(errors = sourceErrors)
        }
      }

      if (isLoading && snapshot == null) {
        item(key = "matches_loading") {
          AppStatusState(
            message = "جاري جلب جدول المباريات من المصادر الرياضية...",
            isLoading = true,
            testTag = "matches_loading_state"
          )
        }
      } else if (displayedLive.isEmpty() && displayedToday.isEmpty()) {
        item(key = "matches_empty") {
          AppStatusState(
            message = "مفيش مباريات دلوقتي",
            icon = AppIcons.Football,
            actionLabel = "إعادة المحاولة",
            onAction = { scope.launch { loadFeed(forceRefresh = true) } },
            testTag = "matches_empty_state"
          )
        }
      } else {
        // Section 1: Live Now (مباشر الآن)
        if (groupedLive.isNotEmpty()) {
          item(key = "section_live_now") {
            MatchesSectionHeader(
              title = "مباشر الآن",
              count = displayedLive.size,
              isLiveSection = true
            )
          }
          groupedLive.forEach { (leagueName, matchesInLeague) ->
            item(key = "live_league_$leagueName") {
              LeagueGroupHeader(
                leagueName = leagueName,
                leagueLogoUrl = matchesInLeague.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty()
              )
            }
            items(matchesInLeague, key = { "live_${it.mergedKey}" }) { match ->
              MatchCardItem(
                match = match,
                onClick = { onSelectMatch(match) }
              )
            }
          }
        }

        // Section 2: Today's Matches (مباريات اليوم)
        if (groupedToday.isNotEmpty()) {
          item(key = "section_today_matches") {
            Spacer(modifier = Modifier.height(4.dp))
            MatchesSectionHeader(
              title = "مباريات اليوم",
              count = displayedToday.size,
              isLiveSection = false
            )
          }
          groupedToday.forEach { (leagueName, matchesInLeague) ->
            item(key = "today_league_$leagueName") {
              LeagueGroupHeader(
                leagueName = leagueName,
                leagueLogoUrl = matchesInLeague.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty()
              )
            }
            items(matchesInLeague, key = { "today_${it.mergedKey}" }) { match ->
              MatchCardItem(
                match = match,
                onClick = { onSelectMatch(match) }
              )
            }
          }
        }

        // Footer caption: Cairo time & last refresh
        val fetchedAt = snapshot?.fetchedAtMs ?: 0L
        if (fetchedAt > 0L) {
          item(key = "matches_footer_meta") {
            Text(
              text = "توقيت القاهرة (24 ساعة) • آخر تحديث ${SportsHtmlToolkit.formatCairoTime24(fetchedAt)} • تحديث تلقائي كل 60 ثانية".toWesternDigits(),
              color = AppColors.TextSecondary,
              fontSize = 11.5.sp,
              textAlign = TextAlign.Center,
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun SportsSourceErrorsStrip(
  errors: List<SourceFetchError>,
  modifier: Modifier = Modifier
) {
  Surface(
    color = AppColors.Surface,
    shape = AppRadius.CardShape,
    border = BorderStroke(1.dp, AppColors.Danger),
    modifier = modifier
      .fillMaxWidth()
      .testTag("matches_source_errors_strip")
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      errors.forEach { err ->
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = AppIcons.AlertCircle,
            contentDescription = null,
            tint = AppColors.Danger,
            modifier = Modifier.size(16.dp)
          )
          Text(
            text = "${err.sourceName}: ${err.message}".toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
    }
  }
}

@Composable
private fun MatchesSectionHeader(
  title: String,
  count: Int,
  isLiveSection: Boolean
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 4.dp, bottom = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Box(
      modifier = Modifier
        .size(8.dp)
        .clip(AppRadius.ChipShape)
        .background(if (isLiveSection) AppColors.Danger else AppColors.Accent)
    )
    Text(
      text = title,
      color = AppColors.TextPrimary,
      fontSize = 16.sp,
      fontWeight = FontWeight.Bold
    )
    Surface(
      color = AppColors.SurfaceAlt,
      shape = AppRadius.ChipShape,
      border = BorderStroke(1.dp, if (isLiveSection) AppColors.Danger else AppColors.Border)
    ) {
      Text(
        text = count.toString().toWesternDigits(),
        color = if (isLiveSection) AppColors.Danger else AppColors.Accent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
      )
    }
  }
}

@Composable
private fun LeagueGroupHeader(
  leagueName: String,
  leagueLogoUrl: String
) {
  val context = LocalContext.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(AppRadius.ButtonShape)
      .background(AppColors.SurfaceAlt)
      .border(1.dp, AppColors.Border, AppRadius.ButtonShape)
      .padding(horizontal = 10.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    if (leagueLogoUrl.isNotBlank()) {
      AsyncImage(
        model = ImageRequest.Builder(context)
          .data(leagueLogoUrl)
          .size(40, 40)
          .crossfade(false)
          .build(),
        contentDescription = leagueName,
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(20.dp)
      )
    } else {
      Icon(
        imageVector = AppIcons.Football,
        contentDescription = null,
        tint = AppColors.Accent,
        modifier = Modifier.size(16.dp)
      )
    }
    Text(
      text = leagueName.toWesternDigits(),
      color = AppColors.TextPrimary,
      fontSize = 13.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun MatchCardItem(
  match: MergedSportsMatch,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val isLive = match.status == MatchStatus.LIVE
  val hasScore = match.scoreHome.isNotBlank() && match.scoreAway.isNotBlank()

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 78.dp)
      .clip(AppRadius.CardShape)
      .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = when {
          isFocused -> AppColors.Accent
          isLive -> AppColors.Danger
          else -> AppColors.Border
        },
        shape = AppRadius.CardShape
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .focusable(interactionSource = interactionSource)
      .padding(horizontal = 12.dp, vertical = 10.dp)
      .testTag("match_card_${match.mergedKey}")
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        // Home team
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.End
        ) {
          Text(
            text = match.homeTeam.toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
          Spacer(modifier = Modifier.width(8.dp))
          TeamLogoBadge(logoUrl = match.homeLogoUrl, teamName = match.homeTeam, context = context)
        }

        // Center Score / Cairo Time / Live Badge
        Column(
          modifier = Modifier.widthIn(min = 82.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
          if (isLive) {
            Surface(
              color = AppColors.Danger,
              shape = AppRadius.ChipShape
            ) {
              Text(
                text = if (match.liveMinute.isNotBlank()) "مباشر ${match.liveMinute}".toWesternDigits() else "مباشر",
                color = AppColors.TextPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
              )
            }
          } else if (match.status == MatchStatus.FINISHED) {
            Text(
              text = "انتهت",
              color = AppColors.TextSecondary,
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold
            )
          }

          if (hasScore) {
            Text(
              text = "${match.scoreHome} - ${match.scoreAway}".toWesternDigits(),
              color = if (isLive) AppColors.Accent else AppColors.TextPrimary,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          } else if (match.kickoffTimeCairo24.isNotBlank()) {
            Text(
              text = match.kickoffTimeCairo24.toWesternDigits(),
              color = AppColors.Accent,
              fontSize = 15.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          } else {
            Text(
              text = "VS",
              color = AppColors.TextSecondary,
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold
            )
          }
        }

        // Away team
        Row(
          modifier = Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Start
        ) {
          TeamLogoBadge(logoUrl = match.awayLogoUrl, teamName = match.awayTeam, context = context)
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = match.awayTeam.toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
        }
      }

      // Optional bottom meta row (only real non-empty fields: channel / commentator / source count)
      val metaParts = buildList {
        if (match.channelName.isNotBlank()) add(match.channelName)
        if (match.commentatorName.isNotBlank()) add(match.commentatorName)
        if (match.sourceRefs.size > 1) add("${match.sourceRefs.size} مصادر")
        else if (match.sourceRefs.size == 1) add(match.sourceRefs.first().sourceName)
      }
      if (metaParts.isNotEmpty()) {
        Text(
          text = metaParts.joinToString(" • ").toWesternDigits(),
          color = AppColors.TextSecondary,
          fontSize = 11.5.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth()
        )
      }
    }
  }
}

@Composable
internal fun TeamLogoBadge(
  logoUrl: String,
  teamName: String,
  context: android.content.Context,
  sizeDp: Int = 34
) {
  Box(
    modifier = Modifier
      .size(sizeDp.dp)
      .clip(AppRadius.ButtonShape)
      .background(AppColors.SurfaceAlt)
      .border(1.dp, AppColors.Border, AppRadius.ButtonShape),
    contentAlignment = Alignment.Center
  ) {
    if (logoUrl.isNotBlank()) {
      AsyncImage(
        model = ImageRequest.Builder(context)
          .data(logoUrl)
          .size(64, 64)
          .crossfade(false)
          .build(),
        contentDescription = teamName,
        contentScale = ContentScale.Fit,
        modifier = Modifier
          .size((sizeDp - 6).dp)
      )
    } else {
      Icon(
        imageVector = AppIcons.Football,
        contentDescription = teamName,
        tint = AppColors.TextSecondary,
        modifier = Modifier.size((sizeDp - 14).dp)
      )
    }
  }
}

@Composable
private fun MatchesFilterPill(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Box(
    modifier = Modifier
      .heightIn(min = 48.dp)
      .clip(AppRadius.ButtonShape)
      .background(
        when {
          selected -> AppColors.Accent
          isFocused -> AppColors.SurfaceAlt
          else -> AppColors.Surface
        }
      )
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = when {
          isFocused -> if (selected) AppColors.TextPrimary else AppColors.Accent
          selected -> AppColors.Accent
          else -> AppColors.Border
        },
        shape = AppRadius.ButtonShape
      )
      .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
      .focusable(interactionSource = interactionSource)
      .padding(horizontal = 14.dp, vertical = 8.dp)
      .testTag(testTag),
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = text.toWesternDigits(),
      color = if (selected) AppColors.OnAccent else if (isFocused) AppColors.Accent else AppColors.TextPrimary,
      fontSize = 13.sp,
      fontWeight = if (selected || isFocused) FontWeight.Bold else FontWeight.Medium,
      maxLines = 1,
      softWrap = false
    )
  }
}
