package com.example.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ArabicNewsHeadline
import com.example.data.ArabicNewsRepository
import com.example.data.TvPreferencesRepository
import kotlinx.coroutines.delay
import java.util.Calendar

private val TICKER_BG = Color(0xE608101E)
private val TICKER_BORDER = Color(0x6622D3EE)
private val TICKER_BADGE_BG = Color(0xFF0E7490)
private val TICKER_DIGEST_BADGE_BG = Color(0xFF92400E)
private val TICKER_ACCENT = Color(0xFF22D3EE)

private fun intervalMsForSpeed(speed: String): Long {
  return when (speed.uppercase()) {
    TvPreferencesRepository.NEWS_SPEED_SLOW -> 11_000L
    TvPreferencesRepository.NEWS_SPEED_FAST -> 5_500L
    else -> 8_000L
  }
}

/**
 * Isolated low-CPU Arabic News Ticker footer bar for Home Screen.
 * Observes ONLY ArabicNewsRepository + ticker preferences so Home cards NEVER recompose on tick.
 */
@Composable
fun ArabicNewsHomeTickerBar(
  repository: TvPreferencesRepository,
  isTvMode: Boolean,
  modifier: Modifier = Modifier
) {
  val mode by repository.newsTickerModeFlow.collectAsState()
  if (mode == TvPreferencesRepository.NEWS_MODE_OFF) return

  val dailyDigestEnabled by repository.newsTickerDailyDigestEnabledFlow.collectAsState()
  val speed by repository.newsTickerSpeedFlow.collectAsState()
  val newsState by ArabicNewsRepository.stateFlow.collectAsState()
  val context = LocalContext.current

  LaunchedEffect(mode) {
    ArabicNewsRepository.ensureCacheLoaded(context)
    ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 50 * 60_000L)
    while (true) {
      val cal = Calendar.getInstance()
      val secsToNextHour = ((59 - cal.get(Calendar.MINUTE)) * 60 + (60 - cal.get(Calendar.SECOND))).coerceAtLeast(30)
      delay(secsToNextHour * 1000L)
      ArabicNewsRepository.refreshNow(context)
    }
  }

  val (headlines, isDigest) = remember(newsState, dailyDigestEnabled) {
    ArabicNewsRepository.headlinesForDisplay(newsState, dailyDigestEnabled)
  }
  if (headlines.isEmpty()) return

  var currentIndex by remember(headlines.size, isDigest) { mutableIntStateOf(0) }
  val stepMs = intervalMsForSpeed(speed)

  LaunchedEffect(headlines.size, stepMs) {
    while (true) {
      delay(stepMs)
      if (headlines.isNotEmpty()) {
        currentIndex = (currentIndex + 1) % headlines.size
      }
    }
  }

  val badgeText = if (isDigest) "ملخص اليوم" else "أخبار عاجلة"
  val current = headlines[currentIndex % headlines.size]

  ArabicNewsBarSurface(
    headline = current,
    badgeText = badgeText,
    isDigest = isDigest,
    isTvMode = isTvMode,
    index = currentIndex + 1,
    total = headlines.size,
    showDismiss = false,
    onDismiss = null,
    modifier = modifier.testTag("arabic_news_home_ticker")
  )
}

/**
 * Isolated TOP-EDGE top-of-hour bulletin inside NativeTvExoPlayer.
 * - Active ONLY when mode == HOME_AND_PLAYER.
 * - Triggers automatically at minute == 0 (at most once per hour).
 * - Pinned at TOP edge so bottom Arabic subtitles are ALWAYS 100% unobstructed.
 * - Non-focusable so it NEVER steals D-pad remote focus during video playback.
 */
@Composable
fun PlayerHourlyNewsBulletin(
  repository: TvPreferencesRepository,
  isTvMode: Boolean,
  areControlsVisible: Boolean,
  modifier: Modifier = Modifier
) {
  val mode by repository.newsTickerModeFlow.collectAsState()
  if (mode != TvPreferencesRepository.NEWS_MODE_HOME_AND_PLAYER) return

  val dailyDigestEnabled by repository.newsTickerDailyDigestEnabledFlow.collectAsState()
  val speed by repository.newsTickerSpeedFlow.collectAsState()
  val newsState by ArabicNewsRepository.stateFlow.collectAsState()
  val context = LocalContext.current

  var isBulletinVisible by remember { mutableStateOf(false) }
  var lastTriggeredHourKey by remember { mutableStateOf("") }
  var dismissedForHourKey by remember { mutableStateOf("") }

  LaunchedEffect(mode) {
    ArabicNewsRepository.ensureCacheLoaded(context)
    ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 50 * 60_000L)
    while (true) {
      val cal = Calendar.getInstance()
      val hour = cal.get(Calendar.HOUR_OF_DAY)
      val minute = cal.get(Calendar.MINUTE)
      val hourKey = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}-$hour"

      // Refresh silently ~30s before or right at :00
      if (minute == 59 && cal.get(Calendar.SECOND) >= 30) {
        ArabicNewsRepository.refreshNow(context)
      }

      if (minute == 0 && hourKey != lastTriggeredHourKey && hourKey != dismissedForHourKey) {
        lastTriggeredHourKey = hourKey
        ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 15 * 60_000L)
        isBulletinVisible = true
        // Show for ~2.5 minutes max, then auto-hide until next hour
        delay(150_000L)
        isBulletinVisible = false
      } else {
        delay(15_000L)
      }
    }
  }

  if (!isBulletinVisible) return

  val (headlines, isDigest) = remember(newsState, dailyDigestEnabled) {
    ArabicNewsRepository.headlinesForDisplay(newsState, dailyDigestEnabled)
  }
  if (headlines.isEmpty()) return

  var currentIndex by remember(isBulletinVisible, headlines.size) { mutableIntStateOf(0) }
  val stepMs = intervalMsForSpeed(speed)

  LaunchedEffect(isBulletinVisible, headlines.size, stepMs) {
    if (!isBulletinVisible) return@LaunchedEffect
    val maxTicks = headlines.size.coerceAtMost(18)
    for (i in 0 until maxTicks) {
      currentIndex = i % headlines.size
      delay(stepMs)
    }
    isBulletinVisible = false
  }

  val badgeText = if (isDigest) "ملخص اليوم" else "نشرة الساعة"
  val current = headlines[currentIndex % headlines.size]

  ArabicNewsBarSurface(
    headline = current,
    badgeText = badgeText,
    isDigest = isDigest,
    isTvMode = isTvMode,
    index = currentIndex + 1,
    total = headlines.size,
    showDismiss = areControlsVisible,
    onDismiss = {
      dismissedForHourKey = lastTriggeredHourKey
      isBulletinVisible = false
    },
    modifier = modifier
      .padding(top = if (areControlsVisible) 52.dp else 8.dp)
      .testTag("arabic_news_player_bulletin")
  )
}

@Composable
private fun ArabicNewsBarSurface(
  headline: ArabicNewsHeadline,
  badgeText: String,
  isDigest: Boolean,
  isTvMode: Boolean,
  index: Int,
  total: Int,
  showDismiss: Boolean,
  onDismiss: (() -> Unit)?,
  modifier: Modifier = Modifier
) {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = modifier
        .fillMaxWidth()
        .background(TICKER_BG)
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(1.dp)
          .background(TICKER_BORDER)
      )
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = if (isTvMode) 14.dp else 10.dp, vertical = if (isTvMode) 7.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Box(
          modifier = Modifier
            .background(
              color = if (isDigest) TICKER_DIGEST_BADGE_BG else TICKER_BADGE_BG,
              shape = RoundedCornerShape(6.dp)
            )
            .border(1.dp, TICKER_BORDER, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
          Text(
            text = badgeText,
            color = Color.White,
            fontSize = if (isTvMode) 13.sp else 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
          )
        }

        Box(modifier = Modifier.weight(1f)) {
          Crossfade(
            targetState = headline,
            animationSpec = tween(durationMillis = 350),
            label = "news_headline_fade"
          ) { item ->
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(
                text = item.title,
                color = Color(0xFFF1F5F9),
                fontSize = if (isTvMode) 16.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = if (isTvMode) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
              )
              if (item.source.isNotBlank()) {
                Text(
                  text = item.source,
                  color = TICKER_ACCENT,
                  fontSize = if (isTvMode) 12.sp else 10.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1
                )
              }
            }
          }
        }

        Text(
          text = "$index/$total",
          color = Color(0xFF94A3B8),
          fontSize = if (isTvMode) 12.sp else 10.sp,
          maxLines = 1
        )

        if (showDismiss && onDismiss != null) {
          Text(
            text = "إخفاء",
            color = Color(0xFFE2E8F0),
            fontSize = if (isTvMode) 12.sp else 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
              .background(Color(0x33FFFFFF), RoundedCornerShape(6.dp))
              .clickable { onDismiss() }
              .padding(horizontal = 8.dp, vertical = 3.dp)
          )
        }
      }
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(1.dp)
          .background(TICKER_BORDER)
      )
    }
  }
}
