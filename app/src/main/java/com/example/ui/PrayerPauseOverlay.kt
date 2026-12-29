package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Calm full-screen optional Prayer Time Pause overlay.
 * - Shown ONLY when master prayer toggle AND auto-pause toggle are ON.
 * - Video stays paused even after the countdown finishes until the user presses "استكمال المشاهدة".
 * - D-pad focusable for Android 7.1.2 TV boxes.
 */
@Composable
fun PrayerPauseOverlay(
  prayerNameAr: String,
  pauseDurationMinutes: Int,
  onResume: () -> Unit,
  onSkip: () -> Unit
) {
  val resumeFocus = remember { FocusRequester() }
  var remainingSec by remember(prayerNameAr, pauseDurationMinutes) {
    mutableIntStateOf(pauseDurationMinutes.coerceAtLeast(1) * 60)
  }

  LaunchedEffect(prayerNameAr, pauseDurationMinutes) {
    while (remainingSec > 0) {
      delay(1_000L)
      remainingSec -= 1
    }
  }

  val formattedCountdown = String.format(Locale.US, "%02d:%02d", remainingSec / 60, remainingSec % 60)

  TvOverlayFocusTrap(
    initialFocusRequester = resumeFocus,
    fallbackFocusRequester = resumeFocus,
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.90f)),
    contentAlignment = Alignment.Center
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Accent),
        modifier = Modifier
          .fillMaxWidth(0.90f)
          .widthIn(max = 460.dp)
          .padding(16.dp)
      ) {
        Column(
          modifier = Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Text(
            text = "حان الآن وقت صلاة $prayerNameAr",
            color = AppColors.Accent,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
          )
          Text(
            text = if (remainingSec > 0) {
              "تم إيقاف التشغيل مؤقتاً — المتبقي $formattedCountdown".toWesternDigits()
            } else {
              "انتهت مدة التوقف — اضغط استكمال المشاهدة عند عودتك"
            },
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            AppPrimaryButton(
              text = "استكمال المشاهدة",
              icon = AppIcons.Play,
              onClick = onResume,
              modifier = Modifier
                .weight(1f)
                .focusRequester(resumeFocus)
            )
            AppOutlineButton(
              text = "تخطي الآن",
              onClick = onSkip,
              modifier = Modifier.weight(1f)
            )
          }
        }
      }
    }
  }
}
