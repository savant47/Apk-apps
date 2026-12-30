package com.example.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
private val PLAYER_CLOCK_CLEARANCE_DP = 168.dp

private fun intervalMsForSpeed(speed: String): Long {
  return when (speed.uppercase()) {
    TvPreferencesRepository.NEWS_SPEED_SLOW -> 11_000L
    TvPreferencesRepository.NEWS_SPEED_FAST -> 5_500L
    else -> 8_000L
  }
}

/**
 * Isolated low-CPU Arabic News Ticker footer bar for Home Screen.
 * - On phone / compact widths (< 600.dp): clean 2-row stacked layout so headlines span 100% width without mid-word clipping.
 * - On TV / wide widths (>= 600.dp): sleek horizontal layout.
 * - Tapping any headline opens a lightweight in-app details modal (no browser, no WebView).
 * - Observes ONLY ArabicNewsRepository + ticker preferences so Home cards NEVER recompose on tick.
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
  var showDetailsModal by remember { mutableStateOf(false) }
  val stepMs = intervalMsForSpeed(speed)

  LaunchedEffect(headlines.size, stepMs, showDetailsModal) {
    if (showDetailsModal) return@LaunchedEffect
    while (true) {
      delay(stepMs)
      if (headlines.isNotEmpty()) {
        currentIndex = (currentIndex + 1) % headlines.size
      }
    }
  }

  val badgeText = if (isDigest) "ملخص اليوم" else "أخبار عاجلة"
  val safeIndex = currentIndex % headlines.size
  val current = headlines[safeIndex]

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val isCompact = maxWidth < 600.dp
    HomeTickerSurface(
      headline = current,
      badgeText = badgeText,
      isDigest = isDigest,
      isCompact = isCompact,
      isTvMode = isTvMode,
      index = safeIndex + 1,
      total = headlines.size,
      onClick = { showDetailsModal = true },
      modifier = Modifier
        .fillMaxWidth()
        .testTag("arabic_news_home_ticker")
    )
  }

  if (showDetailsModal) {
    NewsDetailsModalDialog(
      headlines = headlines,
      initialIndex = safeIndex,
      badgeText = badgeText,
      isDigest = isDigest,
      onIndexChanged = { currentIndex = it },
      onDismiss = { showDetailsModal = false }
    )
  }
}

@Composable
private fun HomeTickerSurface(
  headline: ArabicNewsHeadline,
  badgeText: String,
  isDigest: Boolean,
  isCompact: Boolean,
  isTvMode: Boolean,
  index: Int,
  total: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = modifier
        .fillMaxWidth()
        .background(TICKER_BG)
        .clickable { onClick() }
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(1.dp)
          .background(TICKER_BORDER)
      )

      if (isCompact) {
        // 2-row stacked layout for narrow mobile screens (< 600.dp): headline gets 100% width
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 7.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Box(
              modifier = Modifier
                .background(
                  color = if (isDigest) TICKER_DIGEST_BADGE_BG else TICKER_BADGE_BG,
                  shape = RoundedCornerShape(6.dp)
                )
                .border(1.dp, TICKER_BORDER, RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
              Text(
                text = badgeText,
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
              )
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              if (headline.source.isNotBlank()) {
                Text(
                  text = headline.source,
                  color = TICKER_ACCENT,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1
                )
              }
              Text(
                text = "$index/$total",
                color = Color(0xFF94A3B8),
                fontSize = 10.5.sp,
                maxLines = 1
              )
              Text(
                text = "اقرأ",
                color = Color(0xFFE2E8F0),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                  .background(Color(0x2822D3EE), RoundedCornerShape(4.dp))
                  .padding(horizontal = 5.dp, vertical = 1.dp)
              )
            }
          }

          Crossfade(
            targetState = headline,
            animationSpec = tween(durationMillis = 300),
            label = "home_news_compact_fade"
          ) { item ->
            Text(
              text = item.title,
              color = Color(0xFFF1F5F9),
              fontSize = 13.5.sp,
              lineHeight = 19.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 3,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.fillMaxWidth()
            )
          }
        }
      } else {
        // Sleek wide horizontal layout for TV / tablet (>= 600.dp)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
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
              fontSize = if (isTvMode) 13.sp else 11.5.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1
            )
          }

          Box(modifier = Modifier.weight(1f)) {
            Crossfade(
              targetState = headline,
              animationSpec = tween(durationMillis = 300),
              label = "home_news_wide_fade"
            ) { item ->
              Text(
                text = item.title,
                color = Color(0xFFF1F5F9),
                fontSize = if (isTvMode) 16.sp else 14.sp,
                lineHeight = if (isTvMode) 22.sp else 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
              )
            }
          }

          if (headline.source.isNotBlank()) {
            Text(
              text = headline.source,
              color = TICKER_ACCENT,
              fontSize = if (isTvMode) 12.sp else 11.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1
            )
          }
          Text(
            text = "$index/$total",
            color = Color(0xFF94A3B8),
            fontSize = if (isTvMode) 12.sp else 10.5.sp,
            maxLines = 1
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

@Composable
private fun NewsDetailsModalDialog(
  headlines: List<ArabicNewsHeadline>,
  initialIndex: Int,
  badgeText: String,
  isDigest: Boolean,
  onIndexChanged: (Int) -> Unit,
  onDismiss: () -> Unit
) {
  var activeIndex by remember { mutableIntStateOf(initialIndex.coerceIn(0, (headlines.size - 1).coerceAtLeast(0))) }
  val activeItem = headlines.getOrNull(activeIndex) ?: return

  var excerpt by remember(activeItem.title, activeItem.link) {
    mutableStateOf(activeItem.summary.trim())
  }
  var isLoadingExcerpt by remember(activeItem.title, activeItem.link) { mutableStateOf(true) }

  LaunchedEffect(activeItem.title, activeItem.link) {
    isLoadingExcerpt = true
    excerpt = ArabicNewsRepository.fetchArticleExcerpt(activeItem)
    isLoadingExcerpt = false
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = Color(0xFF0B1324),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, TICKER_BORDER),
        modifier = Modifier
          .fillMaxWidth(0.92f)
          .widthIn(max = 640.dp)
          .testTag("arabic_news_details_modal")
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          // Header
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Box(
                modifier = Modifier
                  .background(
                    if (isDigest) TICKER_DIGEST_BADGE_BG else TICKER_BADGE_BG,
                    RoundedCornerShape(6.dp)
                  )
                  .padding(horizontal = 8.dp, vertical = 3.dp)
              ) {
                Text(
                  text = badgeText,
                  color = Color.White,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Bold
                )
              }
              if (activeItem.source.isNotBlank()) {
                Text(
                  text = activeItem.source,
                  color = TICKER_ACCENT,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold
                )
              }
            }

            val metaRight = buildString {
              if (activeItem.publishedAt.isNotBlank()) {
                append(activeItem.publishedAt)
                append(" • ")
              }
              append("${activeIndex + 1}/${headlines.size}")
            }
            Text(
              text = metaRight,
              color = Color(0xFF94A3B8),
              fontSize = 11.5.sp
            )
          }

          // Full unclipped Arabic headline
          Text(
            text = activeItem.title,
            color = Color.White,
            fontSize = 16.5.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold
          )

          // Scrollable extracted excerpt body
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 72.dp, max = 260.dp)
              .background(Color(0xFF070D19), RoundedCornerShape(10.dp))
              .border(1.dp, Color(0x3322D3EE), RoundedCornerShape(10.dp))
              .padding(12.dp)
          ) {
            if (isLoadingExcerpt && excerpt.isBlank()) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.align(Alignment.Center)
              ) {
                CircularProgressIndicator(
                  color = TICKER_ACCENT,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(18.dp)
                )
                Text(
                  text = "جاري جلب ملخص الخبر...",
                  color = Color(0xFFCBD5E1),
                  fontSize = 13.sp
                )
              }
            } else {
              Text(
                text = excerpt.ifBlank { "${activeItem.title}\n\nالمصدر: ${activeItem.source}" },
                color = Color(0xFFE2E8F0),
                fontSize = 14.sp,
                lineHeight = 22.sp,
                modifier = Modifier
                  .fillMaxWidth()
                  .verticalScroll(rememberScrollState())
              )
            }
          }

          // Bottom action row (>= 48.dp touch/D-pad targets)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .background(Color(0xFF13203A), RoundedCornerShape(10.dp))
                .border(1.dp, TICKER_BORDER, RoundedCornerShape(10.dp))
                .clickable {
                  val next = if (activeIndex <= 0) headlines.lastIndex else activeIndex - 1
                  activeIndex = next
                  onIndexChanged(next)
                }
            ) {
              Text("السابق", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }

            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .background(Color(0xFF13203A), RoundedCornerShape(10.dp))
                .border(1.dp, TICKER_BORDER, RoundedCornerShape(10.dp))
                .clickable {
                  val next = (activeIndex + 1) % headlines.size
                  activeIndex = next
                  onIndexChanged(next)
                }
            ) {
              Text("التالي", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }

            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .background(TICKER_BADGE_BG, RoundedCornerShape(10.dp))
                .clickable { onDismiss() }
            ) {
              Text("إغلاق", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }
  }
}

/**
 * Isolated TOP-EDGE top-of-hour bulletin inside NativeTvExoPlayer.
 * - Active ONLY when mode == HOME_AND_PLAYER.
 * - Triggers automatically at minute == 0 (at most once per hour).
 * - When controls are hidden: shifts physical RIGHT edge left by 168.dp so it NEVER overlaps the pinned top-right clock.
 * - When controls are visible: sits cleanly below the top control bar full-width.
 * - 100% passive / non-interactive (no tap handler, no modal, focusable = false).
 * - Completes 1 full pass over ALL headlines (up to 5 min safety cap), then auto-hides until next :00.
 * - Bottom Arabic subtitles are ALWAYS 100% unobstructed.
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

  LaunchedEffect(mode) {
    ArabicNewsRepository.ensureCacheLoaded(context)
    ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 50 * 60_000L)
    while (true) {
      val cal = Calendar.getInstance()
      val hour = cal.get(Calendar.HOUR_OF_DAY)
      val minute = cal.get(Calendar.MINUTE)
      val hourKey = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}-$hour"

      if (minute == 59 && cal.get(Calendar.SECOND) >= 30) {
        ArabicNewsRepository.refreshNow(context)
      }

      if (minute == 0 && hourKey != lastTriggeredHourKey) {
        lastTriggeredHourKey = hourKey
        ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 15 * 60_000L)
        isBulletinVisible = true
        // Safety cap 5 min so 1 full pass over all headlines can finish cleanly
        delay(300_000L)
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
    val startMs = System.currentTimeMillis()
    for (i in headlines.indices) {
      if (System.currentTimeMillis() - startMs >= 300_000L) break
      currentIndex = i
      delay(stepMs)
    }
    isBulletinVisible = false
  }

  val badgeText = if (isDigest) "ملخص اليوم" else "نشرة الساعة"
  val safeIndex = currentIndex.coerceIn(0, headlines.lastIndex)
  val current = headlines[safeIndex]

  // Physical LTR outer row guarantees right-side clock clearance regardless of RTL/LTR locale!
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Row(
      modifier = modifier
        .fillMaxWidth()
        .padding(top = if (areControlsVisible) 52.dp else 4.dp)
        .testTag("arabic_news_player_bulletin")
    ) {
      Box(modifier = Modifier.weight(1f)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
          Column(
            modifier = Modifier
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
                .padding(horizontal = if (isTvMode) 14.dp else 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Box(
                modifier = Modifier
                  .background(
                    color = if (isDigest) TICKER_DIGEST_BADGE_BG else TICKER_BADGE_BG,
                    shape = RoundedCornerShape(6.dp)
                  )
                  .border(1.dp, TICKER_BORDER, RoundedCornerShape(6.dp))
                  .padding(horizontal = 7.dp, vertical = 2.dp)
              ) {
                Text(
                  text = badgeText,
                  color = Color.White,
                  fontSize = if (isTvMode) 12.5.sp else 11.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1
                )
              }

              Box(modifier = Modifier.weight(1f)) {
                Crossfade(
                  targetState = current,
                  animationSpec = tween(durationMillis = 300),
                  label = "player_news_fade"
                ) { item ->
                  Text(
                    text = item.title,
                    color = Color(0xFFF1F5F9),
                    fontSize = if (isTvMode) 15.sp else 12.5.sp,
                    lineHeight = if (isTvMode) 20.sp else 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                  )
                }
              }

              if (current.source.isNotBlank()) {
                Text(
                  text = current.source,
                  color = TICKER_ACCENT,
                  fontSize = if (isTvMode) 11.5.sp else 10.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1
                )
              }
              Text(
                text = "${safeIndex + 1}/${headlines.size}",
                color = Color(0xFF94A3B8),
                fontSize = if (isTvMode) 11.5.sp else 10.sp,
                maxLines = 1
              )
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
      if (!areControlsVisible) {
        Spacer(modifier = Modifier.width(PLAYER_CLOCK_CLEARANCE_DP))
      }
    }
  }
}
