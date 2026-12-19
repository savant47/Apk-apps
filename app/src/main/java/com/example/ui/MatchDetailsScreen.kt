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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TvPreferencesRepository
import com.example.model.MatchStatus
import com.example.model.MergedSportsMatch
import com.example.model.SportsStreamOption
import com.example.sports.SportsMatchesViewModel
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun MatchDetailsScreen(
  match: MergedSportsMatch,
  prefsRepository: TvPreferencesRepository,
  viewModel: SportsMatchesViewModel,
  isLaunchingStream: Boolean,
  onPlayStream: (SportsStreamOption, List<SportsStreamOption>) -> Unit,
  onCastStream: ((SportsStreamOption, List<SportsStreamOption>) -> Unit)? = null,
  onBack: () -> Unit,
  modifier: Modifier = Modifier
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  val detailsState by viewModel.detailsState.collectAsState()

  val isMatchingBundle = detailsState.matchKey == match.mergedKey
  val bundle = if (isMatchingBundle) detailsState.bundle else null
  val isLoading = if (isMatchingBundle) detailsState.isLoading else true

  var selectedStreamId by remember(match.mergedKey) { mutableStateOf<String?>(null) }

  // Load details inside viewModelScope so navigation/recomposition never cancels in-flight scraping
  LaunchedEffect(match.mergedKey) {
    viewModel.loadMatchDetails(match, forceRefresh = false)
  }

  LaunchedEffect(bundle?.recommendedStreamId, bundle?.streams) {
    val availableStreams = bundle?.streams.orEmpty()
    if (availableStreams.isNotEmpty() && (selectedStreamId == null || availableStreams.none { it.id == selectedStreamId })) {
      selectedStreamId = bundle?.recommendedStreamId ?: availableStreams.firstOrNull()?.id
    }
  }

  val details = bundle?.details
  val streams = if (match.hasStreams) bundle?.streams.orEmpty() else emptyList()
  val sourceErrors = bundle?.sourceErrors.orEmpty()
  val groupedStreams by remember(streams) {
    derivedStateOf { streams.groupBy { it.sourceName } }
  }
  val activeStream by remember(streams, selectedStreamId) {
    derivedStateOf {
      streams.firstOrNull { it.id == selectedStreamId } ?: streams.firstOrNull()
    }
  }

  fun rememberUserStreamChoice(option: SportsStreamOption) {
    selectedStreamId = option.id
    if (option.qualityHeight > 0) {
      prefsRepository.setPreferredSportsQuality(option.qualityHeight)
    }
    if (option.languageCode.isNotBlank()) {
      prefsRepository.setPreferredSportsCommentatorLang(option.languageCode)
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(AppColors.Background)
      .testTag("screen_match_details")
  ) {
    // Top Details Bar
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      AppOutlineButton(
        text = "رجوع",
        icon = AppIcons.ArrowRight,
        onClick = onBack,
        testTag = "btn_match_details_back"
      )
      Text(
        text = "${match.homeTeam} × ${match.awayTeam}".toWesternDigits(),
        color = AppColors.TextPrimary,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )
      AppIconButton(
        icon = AppIcons.Refresh,
        contentDescription = "تحديث تفاصيل المباراة والسيرفرات",
        onClick = { viewModel.loadMatchDetails(match, forceRefresh = true) },
        testTag = "btn_match_details_refresh"
      )
    }

    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      // Scoreboard Card (real fields only; missing fields stay hidden; never fake 0-0)
      item(key = "match_scoreboard", contentType = "scoreboard") {
        val showStatus = details?.status ?: match.status
        val showMinute = details?.liveMinute?.ifBlank { match.liveMinute } ?: match.liveMinute
        val showScoreH = details?.homeScore ?: match.homeScore
        val showScoreA = details?.awayScore ?: match.awayScore
        val showLeague = details?.leagueName?.ifBlank { match.leagueName } ?: match.leagueName
        val showDateTime = details?.matchDateTimeCairo?.ifBlank { match.kickoffTimeCairo24 } ?: match.kickoffTimeCairo24
        val showStadium = details?.stadiumName?.ifBlank { match.stadiumName } ?: match.stadiumName
        val showChannel = details?.channelName?.ifBlank { match.channelName } ?: match.channelName
        val hasRealScore = (showStatus == MatchStatus.LIVE || showStatus == MatchStatus.FINISHED) &&
          showScoreH != null && showScoreA != null

        val infoLines = remember(showDateTime, showStadium, showChannel, details?.commentators, match.commentatorName) {
          buildList {
            if (showDateTime.isNotBlank()) add("الموعد (القاهرة): $showDateTime")
            if (showStadium.isNotBlank()) add("الملعب: $showStadium")
            if (showChannel.isNotBlank()) add("القناة: $showChannel")
            val commentators = details?.commentators.orEmpty()
            if (commentators.isNotEmpty()) {
              add("المعلق: ${commentators.joinToString(" • ")}")
            } else if (match.commentatorName.isNotBlank()) {
              add("المعلق: ${match.commentatorName}")
            }
          }
        }

        AppCardContainer {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            if (showLeague.isNotBlank()) {
              Text(
                text = showLeague.toWesternDigits(),
                color = AppColors.Accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
              )
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                TeamLogoBadge(
                  logoUrl = details?.homeLogoUrl?.ifBlank { match.homeLogoUrl } ?: match.homeLogoUrl,
                  teamName = match.homeTeam,
                  context = context,
                  sizeDp = 50
                )
                Text(
                  text = match.homeTeam.toWesternDigits(),
                  color = AppColors.TextPrimary,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center,
                  maxLines = 2
                )
              }

              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 8.dp)
              ) {
                when (showStatus) {
                  MatchStatus.LIVE -> {
                    Surface(color = AppColors.Danger, shape = AppRadius.ChipShape) {
                      Text(
                        text = if (showMinute.isNotBlank()) "مباشر $showMinute".toWesternDigits() else "مباشر",
                        color = AppColors.TextPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                      )
                    }
                  }
                  MatchStatus.FINISHED -> {
                    Text(
                      text = "انتهت",
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp,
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
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                      )
                    }
                  }
                  MatchStatus.UPCOMING -> {
                    Text(
                      text = "لم تبدأ",
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.Medium
                    )
                  }
                }

                if (hasRealScore) {
                  Text(
                    text = "$showScoreH - $showScoreA".toWesternDigits(),
                    color = if (showStatus == MatchStatus.LIVE) AppColors.Accent else AppColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                  )
                } else if (showStatus == MatchStatus.FINISHED) {
                  Text(
                    text = "- : -",
                    color = AppColors.TextSecondary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                  )
                } else if (showStatus == MatchStatus.UPCOMING && match.kickoffTimeCairo24.isNotBlank()) {
                  Text(
                    text = match.kickoffTimeCairo24.toWesternDigits(),
                    color = AppColors.Accent,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                  )
                } else if (showStatus != MatchStatus.POSTPONED) {
                  Text(
                    text = "VS",
                    color = AppColors.TextSecondary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                  )
                }

                if (!match.hasStreams) {
                  Surface(
                    color = AppColors.SurfaceAlt,
                    shape = AppRadius.ChipShape,
                    border = BorderStroke(1.dp, AppColors.Border),
                    modifier = Modifier.testTag("details_badge_no_stream")
                  ) {
                    Text(
                      text = "لا يوجد بث",
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.SemiBold,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                  }
                }
              }

              Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                TeamLogoBadge(
                  logoUrl = details?.awayLogoUrl?.ifBlank { match.awayLogoUrl } ?: match.awayLogoUrl,
                  teamName = match.awayTeam,
                  context = context,
                  sizeDp = 50
                )
                Text(
                  text = match.awayTeam.toWesternDigits(),
                  color = AppColors.TextPrimary,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center,
                  maxLines = 2
                )
              }
            }

            if (infoLines.isNotEmpty()) {
              HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
              Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                infoLines.forEach { line ->
                  Text(
                    text = line.toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 12.5.sp
                  )
                }
              }
            }

            // Primary Play Selected Stream CTA — NEVER rendered for SCORES-only matches
            val chosenStream = activeStream
            if (match.hasStreams && chosenStream != null) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                AppPrimaryButton(
                  text = if (isLaunchingStream) "جاري فتح البث..." else "تشغيل البث (${chosenStream.serverName})",
                  icon = AppIcons.Play,
                  enabled = !isLaunchingStream,
                  onClick = {
                    rememberUserStreamChoice(chosenStream)
                    onPlayStream(chosenStream, streams)
                  },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_play_selected_sports_stream"
                )
                if (onCastStream != null) {
                  AppOutlineButton(
                    text = "تشغيل على الشاشة",
                    icon = com.example.cast.CastIcons.Cast,
                    enabled = !isLaunchingStream,
                    onClick = {
                      rememberUserStreamChoice(chosenStream)
                      onCastStream(chosenStream, streams)
                    },
                    testTag = "btn_cast_selected_sports_stream"
                  )
                }
              }
            }
          }
        }
      }

      // Match Summary Card (مختصر المباراة — strictly built from real parsed fields, never invented)
      item(key = "match_summary_card", contentType = "summary") {
        val factualSummary = remember(details, match) {
          val sumStatus = details?.status ?: match.status
          val sumMinute = details?.liveMinute?.ifBlank { match.liveMinute } ?: match.liveMinute
          val sumScoreH = details?.homeScore ?: match.homeScore
          val sumScoreA = details?.awayScore ?: match.awayScore
          val sumLeague = details?.leagueName?.ifBlank { match.leagueName } ?: match.leagueName
          val sumStadium = details?.stadiumName?.ifBlank { match.stadiumName } ?: match.stadiumName
          val sumChannel = details?.channelName?.ifBlank { match.channelName } ?: match.channelName
          val sumTime = details?.matchDateTimeCairo?.ifBlank { match.kickoffTimeCairo24 } ?: match.kickoffTimeCairo24
          val sumCommentator = details?.commentators?.firstOrNull().orEmpty().ifBlank { match.commentatorName }
          val sumRealScore = (sumStatus == MatchStatus.LIVE || sumStatus == MatchStatus.FINISHED) &&
            sumScoreH != null && sumScoreA != null

          buildString {
            append("مواجهة تجمع بين ")
            append(match.homeTeam)
            append(" و")
            append(match.awayTeam)
            if (sumLeague.isNotBlank()) {
              append(" ضمن منافسات ")
              append(sumLeague)
            }
            append(".")
            when (sumStatus) {
              MatchStatus.LIVE -> {
                append(" المباراة جارية الآن")
                if (sumMinute.isNotBlank()) append(" ($sumMinute)")
                if (sumRealScore) append(" والنتيجة الحالية $sumScoreH - $sumScoreA")
                append(".")
              }
              MatchStatus.FINISHED -> {
                append(" انتهت المباراة")
                if (sumRealScore) append(" بنتيجة $sumScoreH - $sumScoreA")
                append(".")
              }
              MatchStatus.POSTPONED -> {
                append(" تم تأجيل هذه المباراة.")
              }
              MatchStatus.UPCOMING -> {
                if (sumTime.isNotBlank()) {
                  append(" تنطلق المباراة بتوقيت القاهرة: $sumTime.")
                }
              }
            }
            if (sumStadium.isNotBlank()) append(" الملعب: $sumStadium.")
            if (sumChannel.isNotBlank()) append(" القناة الناقلة: $sumChannel.")
            if (sumCommentator.isNotBlank()) append(" التعليق: $sumCommentator.")
          }.toWesternDigits()
        }

        AppCardContainer {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp)
              .testTag("match_summary_section"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            Text(
              text = "مختصر المباراة",
              color = AppColors.Accent,
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = factualSummary,
              color = AppColors.TextPrimary,
              fontSize = 13.sp,
              lineHeight = 20.sp
            )
            val scrapedSummary = details?.summaryText.orEmpty()
            if (scrapedSummary.isNotBlank()) {
              Text(
                text = scrapedSummary.toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp
              )
            }
          }
        }
      }

      if (sourceErrors.isNotEmpty()) {
        item(key = "details_source_errors", contentType = "errors_strip") {
          SportsSourceErrorsStrip(errors = sourceErrors)
        }
      }

      // Goals & Scorers Section (الأهداف ومسجلوها)
      val goals = details?.goals.orEmpty()
      val effStatusForGoals = details?.status ?: match.status
      val effScoreH = details?.homeScore ?: match.homeScore
      val effScoreA = details?.awayScore ?: match.awayScore
      val totalGoalsScored = (effScoreH ?: 0) + (effScoreA ?: 0)
      if (goals.isNotEmpty() || ((effStatusForGoals == MatchStatus.LIVE || effStatusForGoals == MatchStatus.FINISHED) && totalGoalsScored > 0)) {
        item(key = "match_goals_section", contentType = "goals_section") {
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .testTag("match_goals_card"),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = if (goals.isNotEmpty()) "الأهداف ومسجلوها (${goals.size})".toWesternDigits() else "الأهداف ومسجلوها",
                color = AppColors.TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
              )
              if (goals.isEmpty()) {
                Text(
                  text = if (isLoading && bundle == null) {
                    "جاري جلب تفاصيل الأهداف..."
                  } else {
                    "تفاصيل أسماء مسجلي الأهداف غير متوفرة من المصادر حالياً."
                  },
                  color = AppColors.TextSecondary,
                  fontSize = 12.5.sp
                )
              } else {
                goals.forEachIndexed { idx, goal ->
                  if (idx > 0) HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    if (goal.minute.isNotBlank()) {
                      Surface(
                        color = AppColors.AccentSubtle,
                        shape = AppRadius.ChipShape,
                        border = BorderStroke(1.dp, AppColors.Accent)
                      ) {
                        Text(
                          text = goal.minute.toWesternDigits(),
                          color = AppColors.Accent,
                          fontSize = 11.5.sp,
                          fontWeight = FontWeight.Bold,
                          modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                      }
                    }
                    Text(
                      text = goal.scorer.toWesternDigits(),
                      color = AppColors.TextPrimary,
                      fontSize = 13.5.sp,
                      fontWeight = FontWeight.SemiBold,
                      modifier = Modifier.weight(1f)
                    )
                    val teamLabel = when (goal.teamSide) {
                      "home" -> match.homeTeam
                      "away" -> match.awayTeam
                      else -> ""
                    }
                    if (teamLabel.isNotBlank()) {
                      Surface(
                        color = AppColors.SurfaceAlt,
                        shape = AppRadius.ChipShape,
                        border = BorderStroke(1.dp, AppColors.Border)
                      ) {
                        Text(
                          text = teamLabel.toWesternDigits(),
                          color = AppColors.TextSecondary,
                          fontSize = 11.sp,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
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

      // Team Lineups & Players Section (التشكيل وأسماء اللاعبين)
      val lineups = details?.lineups.orEmpty()
      item(key = "match_lineups_section", contentType = "lineups_section") {
        AppCardContainer {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp)
              .testTag("match_lineups_card"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text(
              text = "تشكيل الفريقين وأسماء اللاعبين",
              color = AppColors.TextPrimary,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.Bold
            )
            if (lineups.isEmpty()) {
              Text(
                text = if (isLoading && bundle == null) {
                  "جاري جلب تشكيل الفريقين من المصادر..."
                } else {
                  "لم يتم إعلان التشكيل الرسمي من المصادر لهذه المباراة بعد."
                },
                color = AppColors.TextSecondary,
                fontSize = 12.5.sp
              )
            } else {
              lineups.forEachIndexed { idx, lineup ->
                if (idx > 0) HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(
                    text = lineup.teamName.toWesternDigits(),
                    color = AppColors.Accent,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                  )
                  if (lineup.formation.isNotBlank()) {
                    Surface(
                      color = AppColors.SurfaceAlt,
                      shape = AppRadius.ChipShape,
                      border = BorderStroke(1.dp, AppColors.Accent)
                    ) {
                      Text(
                        text = lineup.formation.toWesternDigits(),
                        color = AppColors.Accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                      )
                    }
                  }
                }
                if (lineup.players.isNotEmpty()) {
                  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    lineup.players.forEachIndexed { pIdx, playerName ->
                      Text(
                        text = "${pIdx + 1}. $playerName".toWesternDigits(),
                        color = AppColors.TextPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }

      // Servers & Streams Section
      if (!match.hasStreams) {
        item(key = "scores_only_notice", contentType = "status_state") {
          AppStatusState(
            message = "لا يوجد بث لهذه المباراة (متوفرة من مصادر النتائج فقط)",
            icon = AppIcons.Info,
            testTag = "match_details_scores_only"
          )
        }
      } else {
        item(key = "streams_section_header", contentType = "section_header") {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = if (match.status == MatchStatus.FINISHED) "سيرفرات البث (المباراة انتهت)" else "سيرفرات البث (${streams.size})".toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 15.sp,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "الافتراضي: عربي • أقرب لـ ${prefsRepository.getPreferredSportsQuality()}p".toWesternDigits(),
              color = AppColors.TextSecondary,
              fontSize = 11.5.sp
            )
          }
        }

        if (isLoading && bundle == null) {
          item(key = "details_loading", contentType = "status_state") {
            AppStatusState(
              message = "جاري جلب تفاصيل المباراة وسيرفرات البث...",
              isLoading = true,
              testTag = "match_details_loading"
            )
          }
        } else if (streams.isEmpty()) {
          item(key = "no_streams", contentType = "status_state") {
            AppStatusState(
              message = when (match.status) {
                MatchStatus.FINISHED -> "المباراة انتهت — لا يوجد بث متاح حالياً"
                MatchStatus.UPCOMING -> "سيبدأ البث مع اقتراب موعد انطلاق المباراة"
                else -> "لا توجد سيرفرات بث متاحة حالياً لهذه المباراة"
              },
              icon = AppIcons.Server,
              actionLabel = if (match.status == MatchStatus.FINISHED) "" else "تحديث السيرفرات",
              onAction = { if (match.status != MatchStatus.FINISHED) viewModel.loadMatchDetails(match, forceRefresh = true) },
              testTag = "match_details_no_streams"
            )
          }
        } else {
          groupedStreams.forEach { (sourceName, sourceStreams) ->
            item(key = "stream_source_header_$sourceName", contentType = "stream_source_header") {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 4.dp)
              ) {
                Icon(
                  imageVector = AppIcons.Server,
                  contentDescription = null,
                  tint = AppColors.Accent,
                  modifier = Modifier.size(16.dp)
                )
                Text(
                  text = sourceName,
                  color = AppColors.Accent,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.Bold
                )
              }
            }

            items(
              items = sourceStreams,
              key = { it.id },
              contentType = { "stream_option" }
            ) { option ->
              val isSelected = option.id == activeStream?.id
              val isRecommended = option.id == bundle?.recommendedStreamId
              SportsStreamOptionRow(
                option = option,
                isSelected = isSelected,
                isRecommended = isRecommended,
                isLaunching = isLaunchingStream && isSelected,
                onClick = {
                  rememberUserStreamChoice(option)
                  onPlayStream(option, streams)
                }
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SportsStreamOptionRow(
  option: SportsStreamOption,
  isSelected: Boolean,
  isRecommended: Boolean,
  isLaunching: Boolean,
  onClick: () -> Unit
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val badgesText = remember(option.id, option.commentatorName, option.languageLabel, option.qualityLabel, option.isDirectMedia) {
    val badges = ArrayList<String>(4)
    if (option.commentatorName.isNotBlank()) badges.add("المعلق: ${option.commentatorName}")
    if (option.languageLabel.isNotBlank()) badges.add(option.languageLabel)
    if (option.qualityLabel.isNotBlank()) badges.add(option.qualityLabel)
    if (option.isDirectMedia) badges.add("مشغل مباشر")
    badges.joinToString(" • ").toWesternDigits()
  }

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 58.dp)
      .clip(AppRadius.CardShape)
      .background(if (isFocused || isSelected) AppColors.SurfaceAlt else AppColors.Surface)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = if (isFocused || isSelected) AppColors.Accent else AppColors.Border,
        shape = AppRadius.CardShape
      )
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .focusable(interactionSource = interactionSource)
      .padding(horizontal = 12.dp, vertical = 10.dp)
      .testTag("stream_option_${option.id}")
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      if (isLaunching) {
        CircularProgressIndicator(
          color = AppColors.Accent,
          strokeWidth = 2.dp,
          modifier = Modifier.size(20.dp)
        )
      } else {
        Icon(
          imageVector = AppIcons.Play,
          contentDescription = "تشغيل ${option.serverName}",
          tint = if (isSelected || isFocused) AppColors.Accent else AppColors.TextSecondary,
          modifier = Modifier.size(20.dp)
        )
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp)
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          Text(
            text = option.serverName.toWesternDigits(),
            color = if (isSelected || isFocused) AppColors.Accent else AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
          if (isRecommended) {
            Surface(
              color = AppColors.AccentSubtle,
              shape = AppRadius.ChipShape,
              border = BorderStroke(1.dp, AppColors.Accent)
            ) {
              Text(
                text = "مقترح",
                color = AppColors.Accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
              )
            }
          }
        }

        if (badgesText.isNotEmpty()) {
          Text(
            text = badgesText,
            color = AppColors.TextSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }

      if (option.qualityLabel.isNotBlank()) {
        Surface(
          color = AppColors.Background,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, if (isSelected) AppColors.Accent else AppColors.Border)
        ) {
          Text(
            text = option.qualityLabel.toWesternDigits(),
            color = if (isSelected) AppColors.Accent else AppColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
          )
        }
      }
    }
  }
}
