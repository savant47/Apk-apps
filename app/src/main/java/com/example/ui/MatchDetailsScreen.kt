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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.model.MatchDetailsBundle
import com.example.model.MatchStatus
import com.example.model.MergedSportsMatch
import com.example.model.SportsStreamOption
import com.example.sports.SportsMatchesRepository
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.launch

@Composable
fun MatchDetailsScreen(
  match: MergedSportsMatch,
  prefsRepository: TvPreferencesRepository,
  sportsRepository: SportsMatchesRepository,
  isLaunchingStream: Boolean,
  onPlayStream: (SportsStreamOption, List<SportsStreamOption>) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var bundle by remember(match.mergedKey) { mutableStateOf<MatchDetailsBundle?>(null) }
  var isLoading by remember(match.mergedKey) { mutableStateOf(true) }
  var selectedStreamId by remember(match.mergedKey) { mutableStateOf<String?>(null) }

  suspend fun loadDetails() {
    isLoading = true
    try {
      val fetched = sportsRepository.fetchMatchDetailsBundle(match)
      bundle = fetched
      if (selectedStreamId == null || fetched.streams.none { it.id == selectedStreamId }) {
        selectedStreamId = fetched.recommendedStreamId ?: fetched.streams.firstOrNull()?.id
      }
    } finally {
      isLoading = false
    }
  }

  LaunchedEffect(match.mergedKey) {
    loadDetails()
  }

  val details = bundle?.details
  val streams = bundle?.streams.orEmpty()
  val sourceErrors = bundle?.sourceErrors.orEmpty()
  val groupedStreams = remember(streams) { streams.groupBy { it.sourceName } }
  val activeStream = remember(streams, selectedStreamId) {
    streams.firstOrNull { it.id == selectedStreamId } ?: streams.firstOrNull()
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
        onClick = { scope.launch { loadDetails() } },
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
      // Scoreboard Card (real fields only; missing fields stay hidden)
      item(key = "match_scoreboard") {
        val showStatus = details?.status ?: match.status
        val showMinute = details?.liveMinute?.ifBlank { match.liveMinute } ?: match.liveMinute
        val showScoreH = details?.scoreHome?.ifBlank { match.scoreHome } ?: match.scoreHome
        val showScoreA = details?.scoreAway?.ifBlank { match.scoreAway } ?: match.scoreAway
        val showLeague = details?.leagueName?.ifBlank { match.leagueName } ?: match.leagueName
        val showDateTime = details?.matchDateTimeCairo?.ifBlank { match.kickoffTimeCairo24 } ?: match.kickoffTimeCairo24
        val showStadium = details?.stadiumName?.ifBlank { match.stadiumName } ?: match.stadiumName
        val showChannel = details?.channelName?.ifBlank { match.channelName } ?: match.channelName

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
                if (showStatus == MatchStatus.LIVE) {
                  Surface(color = AppColors.Danger, shape = AppRadius.ChipShape) {
                    Text(
                      text = if (showMinute.isNotBlank()) "مباشر $showMinute".toWesternDigits() else "مباشر",
                      color = AppColors.TextPrimary,
                      fontSize = 11.5.sp,
                      fontWeight = FontWeight.Bold,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                  }
                } else if (showStatus == MatchStatus.FINISHED) {
                  Text(
                    text = "انتهت المباراة",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                  )
                }

                if (showScoreH.isNotBlank() && showScoreA.isNotBlank()) {
                  Text(
                    text = "$showScoreH - $showScoreA".toWesternDigits(),
                    color = if (showStatus == MatchStatus.LIVE) AppColors.Accent else AppColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                  )
                } else if (match.kickoffTimeCairo24.isNotBlank()) {
                  Text(
                    text = match.kickoffTimeCairo24.toWesternDigits(),
                    color = AppColors.Accent,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                  )
                } else {
                  Text(
                    text = "VS",
                    color = AppColors.TextSecondary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                  )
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

            // Real metadata pills (strictly omitted if empty)
            val infoLines = buildList {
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

            // Primary Play Selected Stream CTA
            if (activeStream != null) {
              AppPrimaryButton(
                text = if (isLaunchingStream) "جاري فتح البث..." else "تشغيل البث (${activeStream.serverName})",
                icon = AppIcons.Play,
                enabled = !isLaunchingStream,
                onClick = {
                  rememberUserStreamChoice(activeStream)
                  onPlayStream(activeStream, streams)
                },
                modifier = Modifier.fillMaxWidth(),
                testTag = "btn_play_selected_sports_stream"
              )
            }
          }
        }
      }

      if (sourceErrors.isNotEmpty()) {
        item(key = "details_source_errors") {
          SportsSourceErrorsStrip(errors = sourceErrors)
        }
      }

      // Optional Goals Timeline (hidden when empty)
      val goals = details?.goals.orEmpty()
      if (goals.isNotEmpty()) {
        item(key = "match_goals_section") {
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(
                text = "الأهداف",
                color = AppColors.TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
              )
              goals.forEach { goal ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  if (goal.minute.isNotBlank()) {
                    Text(
                      text = goal.minute.toWesternDigits(),
                      color = AppColors.Accent,
                      fontSize = 12.5.sp,
                      fontWeight = FontWeight.Bold
                    )
                  }
                  Text(
                    text = goal.scorer.toWesternDigits(),
                    color = AppColors.TextPrimary,
                    fontSize = 13.sp
                  )
                }
              }
            }
          }
        }
      }

      // Optional Lineups / Formations (hidden when empty)
      val lineups = details?.lineups.orEmpty()
      if (lineups.isNotEmpty()) {
        item(key = "match_lineups_section") {
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = "التشكيل",
                color = AppColors.TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
              )
              lineups.forEachIndexed { idx, lineup ->
                if (idx > 0) HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                val header = buildString {
                  append(lineup.teamName)
                  if (lineup.formation.isNotBlank()) append(" (${lineup.formation})")
                }
                Text(
                  text = header.toWesternDigits(),
                  color = AppColors.Accent,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.SemiBold
                )
                if (lineup.players.isNotEmpty()) {
                  Text(
                    text = lineup.players.joinToString(" • ").toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                  )
                }
              }
            }
          }
        }
      }

      // Servers & Streams Grouped by Source
      item(key = "streams_section_header") {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "سيرفرات البث (${streams.size})".toWesternDigits(),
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
        item(key = "details_loading") {
          AppStatusState(
            message = "جاري جلب تفاصيل المباراة وسيرفرات البث...",
            isLoading = true,
            testTag = "match_details_loading"
          )
        }
      } else if (streams.isEmpty()) {
        item(key = "no_streams") {
          AppStatusState(
            message = "لا توجد سيرفرات بث متاحة حالياً لهذه المباراة",
            icon = AppIcons.Server,
            actionLabel = "تحديث السيرفرات",
            onAction = { scope.launch { loadDetails() } },
            testTag = "match_details_no_streams"
          )
        }
      } else {
        groupedStreams.forEach { (sourceName, sourceStreams) ->
          item(key = "stream_source_header_$sourceName") {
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

          items(sourceStreams, key = { it.id }) { option ->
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

        val badges = buildList {
          if (option.commentatorName.isNotBlank()) add("المعلق: ${option.commentatorName}")
          if (option.languageLabel.isNotBlank()) add(option.languageLabel)
          if (option.qualityLabel.isNotBlank()) add(option.qualityLabel)
          if (option.isDirectMedia) add("مشغل مباشر")
        }
        if (badges.isNotEmpty()) {
          Text(
            text = badges.joinToString(" • ").toWesternDigits(),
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
