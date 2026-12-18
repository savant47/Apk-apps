package com.example.ui

import android.graphics.Bitmap
import android.os.Build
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.model.MatchStatus
import com.example.model.MergedSportsMatch
import com.example.model.SourceFetchError
import com.example.sports.SportsHtmlToolkit
import com.example.sports.SportsMatchMergerAndSelector
import com.example.sports.SportsMatchesViewModel
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import androidx.compose.foundation.shape.CircleShape
import com.example.ui.theme.toWesternDigits

private enum class MatchesFilterMode(val label: String) {
  ALL("الكل"),
  WITH_STREAMS("بث مباشر"),
  LIVE("مباشر"),
  UPCOMING("القادمة"),
  FINISHED("انتهت"),
  BY_LEAGUE("حسب البطولة");

  companion object {
    val ALL_MODES: List<MatchesFilterMode> = values().toList()
  }
}

@Composable
fun MatchesScreen(
  viewModel: SportsMatchesViewModel,
  onSelectMatch: (MergedSportsMatch) -> Unit,
  modifier: Modifier = Modifier
) {
  val feedState by viewModel.feedState.collectAsState()
  val snapshot = feedState.snapshot
  val isLoading = feedState.isLoading
  val isRefreshing = feedState.isRefreshing

  var filterMode by remember { mutableStateOf(MatchesFilterMode.ALL) }
  var selectedLeague by remember { mutableStateOf<String?>(null) }

  // Activate 60-second ViewModel auto-refresh & 30-second memory diagnostics while visible;
  // leaving does NOT cancel in-flight fetches.
  DisposableEffect(viewModel) {
    viewModel.setMatchesTabVisible(true)
    onDispose {
      viewModel.setMatchesTabVisible(false)
    }
  }

  val liveMatches = snapshot?.liveMatches.orEmpty()
  val todayMatches = snapshot?.todayMatches.orEmpty()
  val finishedMatches = snapshot?.finishedMatches.orEmpty()
  val allMatches = snapshot?.allMatches.orEmpty()
  val sourceErrors = snapshot?.sourceErrors.orEmpty()

  val availableLeagues by remember(allMatches) {
    derivedStateOf {
      allMatches.map { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } }.distinct()
    }
  }

  val displayedLive by remember(liveMatches, filterMode, selectedLeague) {
    derivedStateOf {
      when (filterMode) {
        MatchesFilterMode.FINISHED, MatchesFilterMode.UPCOMING -> emptyList()
        MatchesFilterMode.WITH_STREAMS -> liveMatches.filter { it.hasStreams }
        MatchesFilterMode.BY_LEAGUE -> {
          val target = selectedLeague
          if (target.isNullOrBlank()) liveMatches
          else liveMatches.filter { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } == target }
        }
        else -> liveMatches
      }
    }
  }

  val displayedToday by remember(todayMatches, filterMode, selectedLeague) {
    derivedStateOf {
      when (filterMode) {
        MatchesFilterMode.LIVE, MatchesFilterMode.FINISHED -> emptyList()
        MatchesFilterMode.WITH_STREAMS -> todayMatches.filter { it.hasStreams }
        MatchesFilterMode.BY_LEAGUE -> {
          val target = selectedLeague
          if (target.isNullOrBlank()) todayMatches
          else todayMatches.filter { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } == target }
        }
        MatchesFilterMode.ALL, MatchesFilterMode.UPCOMING -> todayMatches
      }
    }
  }

  val displayedFinished by remember(finishedMatches, filterMode, selectedLeague) {
    derivedStateOf {
      when (filterMode) {
        MatchesFilterMode.LIVE, MatchesFilterMode.UPCOMING, MatchesFilterMode.WITH_STREAMS -> emptyList()
        MatchesFilterMode.BY_LEAGUE -> {
          val target = selectedLeague
          if (target.isNullOrBlank()) finishedMatches
          else finishedMatches.filter { it.leagueName.ifBlank { "بطولات ومباريات أخرى" } == target }
        }
        MatchesFilterMode.ALL, MatchesFilterMode.FINISHED -> finishedMatches
      }
    }
  }

  val groupedLive by remember(displayedLive) {
    derivedStateOf { SportsMatchMergerAndSelector.groupByLeague(displayedLive) }
  }
  val groupedToday by remember(displayedToday) {
    derivedStateOf { SportsMatchMergerAndSelector.groupByLeague(displayedToday) }
  }
  val groupedFinished by remember(displayedFinished) {
    derivedStateOf { SportsMatchMergerAndSelector.groupByLeague(displayedFinished) }
  }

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
        items(
          items = MatchesFilterMode.ALL_MODES,
          key = { it.name }
        ) { mode ->
          val countSuffix = when (mode) {
            MatchesFilterMode.ALL -> if (allMatches.isNotEmpty()) " (${allMatches.size})" else ""
            MatchesFilterMode.WITH_STREAMS -> {
              val cnt = liveMatches.count { it.hasStreams } + todayMatches.count { it.hasStreams }
              if (cnt > 0) " ($cnt)" else ""
            }
            MatchesFilterMode.LIVE -> if (liveMatches.isNotEmpty()) " (${liveMatches.size})" else ""
            MatchesFilterMode.UPCOMING -> if (todayMatches.isNotEmpty()) " (${todayMatches.size})" else ""
            MatchesFilterMode.FINISHED -> if (finishedMatches.isNotEmpty()) " (${finishedMatches.size})" else ""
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

      val refreshBtnInteraction = remember { MutableInteractionSource() }
      val isRefreshBtnFocused by refreshBtnInteraction.collectIsFocusedAsState()
      Surface(
        onClick = {
          if (!isRefreshing && !isLoading) {
            viewModel.refreshFeed(forceRefresh = true)
          }
        },
        interactionSource = refreshBtnInteraction,
        color = if (isRefreshBtnFocused) AppColors.AccentSubtle else AppColors.Surface,
        shape = AppRadius.ButtonShape,
        border = BorderStroke(
          width = if (isRefreshBtnFocused) 2.dp else 1.dp,
          color = if (isRefreshBtnFocused) AppColors.AccentFocus else AppColors.Border
        ),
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
        item(key = "filter_league_all") {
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
      // Progressive loading strip while slower sources finish in the background
      if (snapshot != null && snapshot.isPartial && snapshot.totalSourcesCount > 0) {
        item(key = "progressive_loading_strip", contentType = "loading_strip") {
          Surface(
            color = AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(1.dp, AppColors.Border),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("matches_progressive_loading_strip")
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              CircularProgressIndicator(
                color = AppColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp)
              )
              Text(
                text = "جاري استكمال باقي المصادر (${snapshot.loadedSourcesCount}/${snapshot.totalSourcesCount})...".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
              )
            }
          }
        }
      }

      // Compact Per-Source Error / Stale Warning Banner (never blocks working sources)
      if (sourceErrors.isNotEmpty()) {
        item(key = "source_errors_strip", contentType = "errors_strip") {
          SportsSourceErrorsStrip(errors = sourceErrors)
        }
      }

      if (isLoading && snapshot == null) {
        item(key = "matches_loading", contentType = "status_state") {
          AppStatusState(
            message = "جاري جلب جدول المباريات من المصادر الرياضية...",
            isLoading = true,
            testTag = "matches_loading_state"
          )
        }
      } else if (displayedLive.isEmpty() && displayedToday.isEmpty() && displayedFinished.isEmpty()) {
        item(key = "matches_empty", contentType = "status_state") {
          AppStatusState(
            message = "مفيش مباريات دلوقتي",
            icon = AppIcons.Football,
            actionLabel = "إعادة المحاولة",
            onAction = { viewModel.refreshFeed(forceRefresh = true) },
            testTag = "matches_empty_state"
          )
        }
      } else {
        // Section 1: Live Now (مباشر الآن)
        if (groupedLive.isNotEmpty()) {
          item(key = "section_live_now", contentType = "section_header") {
            MatchesSectionHeader(
              title = "مباشر الآن",
              count = displayedLive.size,
              accentType = SectionAccentType.LIVE
            )
          }
          groupedLive.forEach { (leagueName, matchesInLeague) ->
            item(key = "live_league_$leagueName", contentType = "league_header") {
              LeagueGroupHeader(
                leagueName = leagueName,
                leagueLogoUrl = matchesInLeague.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty()
              )
            }
            items(
              items = matchesInLeague,
              key = { "live_${it.mergedKey}" },
              contentType = { "match_card" }
            ) { match ->
              MatchCardItem(
                match = match,
                onClick = { onSelectMatch(match) }
              )
            }
          }
        }

        // Section 2: Today's Matches (مباريات اليوم)
        if (groupedToday.isNotEmpty()) {
          item(key = "section_today_matches", contentType = "section_header") {
            Spacer(modifier = Modifier.height(4.dp))
            MatchesSectionHeader(
              title = "مباريات اليوم",
              count = displayedToday.size,
              accentType = SectionAccentType.TODAY
            )
          }
          groupedToday.forEach { (leagueName, matchesInLeague) ->
            item(key = "today_league_$leagueName", contentType = "league_header") {
              LeagueGroupHeader(
                leagueName = leagueName,
                leagueLogoUrl = matchesInLeague.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty()
              )
            }
            items(
              items = matchesInLeague,
              key = { "today_${it.mergedKey}" },
              contentType = { "match_card" }
            ) { match ->
              MatchCardItem(
                match = match,
                onClick = { onSelectMatch(match) }
              )
            }
          }
        }

        // Section 3: Finished Matches (انتهت)
        if (groupedFinished.isNotEmpty()) {
          item(key = "section_finished_matches", contentType = "section_header") {
            Spacer(modifier = Modifier.height(4.dp))
            MatchesSectionHeader(
              title = "انتهت",
              count = displayedFinished.size,
              accentType = SectionAccentType.FINISHED
            )
          }
          groupedFinished.forEach { (leagueName, matchesInLeague) ->
            item(key = "finished_league_$leagueName", contentType = "league_header") {
              LeagueGroupHeader(
                leagueName = leagueName,
                leagueLogoUrl = matchesInLeague.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty()
              )
            }
            items(
              items = matchesInLeague,
              key = { "finished_${it.mergedKey}" },
              contentType = { "match_card" }
            ) { match ->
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
          item(key = "matches_footer_meta", contentType = "footer") {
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

private enum class SectionAccentType {
  LIVE,
  TODAY,
  FINISHED
}

@Composable
internal fun SportsSourceErrorsStrip(
  errors: List<SourceFetchError>,
  modifier: Modifier = Modifier
) {
  val hasHardError = remember(errors) { errors.any { !it.isStale } }
  Surface(
    color = AppColors.Surface,
    shape = AppRadius.CardShape,
    border = BorderStroke(1.dp, if (hasHardError) AppColors.Danger else AppColors.Border),
    modifier = modifier
      .fillMaxWidth()
      .testTag("matches_source_errors_strip")
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      errors.forEach { err ->
        val itemTint = if (err.isStale) AppColors.Accent else AppColors.Danger
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = if (err.isStale) AppIcons.Info else AppIcons.AlertCircle,
            contentDescription = null,
            tint = itemTint,
            modifier = Modifier.size(16.dp)
          )
          Text(
            text = "${err.sourceName}: ${err.message}".toWesternDigits(),
            color = if (err.isStale) AppColors.TextSecondary else AppColors.TextPrimary,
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
  accentType: SectionAccentType
) {
  val dotColor = when (accentType) {
    SectionAccentType.LIVE -> AppColors.Danger
    SectionAccentType.TODAY -> AppColors.Accent
    SectionAccentType.FINISHED -> AppColors.TextSecondary
  }
  val chipBorderColor = when (accentType) {
    SectionAccentType.LIVE -> AppColors.Danger
    SectionAccentType.TODAY -> AppColors.Border
    SectionAccentType.FINISHED -> AppColors.Border
  }
  val chipTextColor = when (accentType) {
    SectionAccentType.LIVE -> AppColors.Danger
    SectionAccentType.TODAY -> AppColors.Accent
    SectionAccentType.FINISHED -> AppColors.TextSecondary
  }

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
        .background(dotColor)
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
      border = BorderStroke(1.dp, chipBorderColor)
    ) {
      Text(
        text = count.toString().toWesternDigits(),
        color = chipTextColor,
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
      val useLowRamDecode = remember {
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P || com.example.AppRuntimeMemoryGuard.isLowRamDevice(context)
      }
      AsyncImage(
        model = ImageRequest.Builder(context)
          .data(leagueLogoUrl)
          .size(40, 40)
          .bitmapConfig(if (useLowRamDecode) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
          .allowHardware(!useLowRamDecode)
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
  val isFinished = match.status == MatchStatus.FINISHED
  val isPostponed = match.status == MatchStatus.POSTPONED
  val hasRealScore = (isLive || isFinished) && match.homeScore != null && match.awayScore != null

  val metaSummaryText = remember(match.mergedKey, match.channelName, match.commentatorName, match.sourceRefs.size) {
    val parts = ArrayList<String>(3)
    if (match.channelName.isNotBlank()) parts.add(match.channelName)
    if (match.commentatorName.isNotBlank()) parts.add(match.commentatorName)
    if (match.sourceRefs.size > 1) parts.add("${match.sourceRefs.size} مصادر")
    else if (match.sourceRefs.size == 1) parts.add(match.sourceRefs.first().sourceName)
    parts.joinToString(" • ").toWesternDigits()
  }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 64.dp)
      .clip(AppRadius.CardShape)
      .background(if (isFocused) AppColors.AccentSubtle else AppColors.Surface)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = when {
          isFocused -> AppColors.Accent
          isLive -> AppColors.Danger.copy(alpha = 0.65f)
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
      .padding(horizontal = 10.dp, vertical = 7.dp)
      .testTag("match_card_${match.mergedKey}")
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(4.dp)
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

        // Center Score / Cairo Time / Status Badge (NEVER shows fake "0 - 0")
        Column(
          modifier = Modifier.widthIn(min = 86.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
          when (match.status) {
            MatchStatus.LIVE -> {
              val cleanLiveMinute = match.liveMinute
                .trim()
                .replace(Regex("^مباشر\\s*[-•:]?\\s*"), "")
                .trim()
              Surface(
                color = AppColors.Danger,
                shape = AppRadius.ChipShape
              ) {
                Text(
                  text = if (cleanLiveMinute.isNotBlank()) "مباشر $cleanLiveMinute".toWesternDigits() else "مباشر",
                  color = AppColors.TextPrimary,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
              }
            }
            MatchStatus.FINISHED -> {
              Text(
                text = "انتهت",
                color = AppColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
              )
            }
            MatchStatus.POSTPONED -> {
              Surface(
                color = AppColors.SurfaceAlt,
                shape = AppRadius.ChipShape,
                border = BorderStroke(1.dp, AppColors.Border)
              ) {
                Text(
                  text = "مؤجلة",
                  color = AppColors.TextSecondary,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
              }
            }
            MatchStatus.UPCOMING -> {
              Text(
                text = "لم تبدأ",
                color = AppColors.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
              )
            }
          }

          if (hasRealScore) {
            Text(
              text = "${match.homeScore} - ${match.awayScore}".toWesternDigits(),
              color = if (isLive) AppColors.Accent else AppColors.TextPrimary,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          } else if (isFinished) {
            Text(
              text = "- : -",
              color = AppColors.TextSecondary,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          } else if (!isPostponed && match.kickoffTimeCairo24.isNotBlank()) {
            Text(
              text = match.kickoffTimeCairo24.toWesternDigits(),
              color = AppColors.Accent,
              fontSize = 15.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          } else if (!isPostponed) {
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

      // Bottom meta row: channel / commentator / sources + stream availability badge
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
      ) {
        if (!isFinished) {
          if (!match.hasStreams) {
            Surface(
              color = AppColors.SurfaceAlt,
              shape = AppRadius.ChipShape,
              border = BorderStroke(1.dp, AppColors.Border),
              modifier = Modifier.testTag("badge_no_stream_${match.mergedKey}")
            ) {
              Text(
                text = "لا يوجد بث",
                color = AppColors.TextSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
              )
            }
            if (metaSummaryText.isNotEmpty()) {
              Spacer(modifier = Modifier.width(8.dp))
            }
          } else {
            Surface(
              color = AppColors.Success.copy(alpha = 0.15f),
              shape = AppRadius.ChipShape,
              border = BorderStroke(1.dp, AppColors.Success.copy(alpha = 0.4f)),
              modifier = Modifier.testTag("badge_has_stream_${match.mergedKey}")
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
              ) {
                Box(
                  modifier = Modifier
                    .size(6.dp)
                    .background(AppColors.Success, CircleShape)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                  text = "بث مباشر",
                  color = AppColors.Success,
                  fontSize = 10.5.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1
                )
              }
            }
            if (metaSummaryText.isNotEmpty()) {
              Spacer(modifier = Modifier.width(8.dp))
            }
          }
        }
        if (metaSummaryText.isNotEmpty()) {
          Text(
            text = metaSummaryText,
            color = AppColors.TextSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
          )
        }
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
      val useLowRamDecode = remember {
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.P || com.example.AppRuntimeMemoryGuard.isLowRamDevice(context)
      }
      AsyncImage(
        model = ImageRequest.Builder(context)
          .data(logoUrl)
          .size(64, 64)
          .bitmapConfig(if (useLowRamDecode) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
          .allowHardware(!useLowRamDecode)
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
