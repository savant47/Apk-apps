package com.example.ui

import android.view.KeyEvent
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDiagnosticsLogger
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import kotlinx.coroutines.delay

/**
 * 7.1–7.5 Compact centred exit-confirmation overlay shown on first Back / Escape / Right-Click
 * while video playback is open.
 * - Auto-dismisses after 8 seconds and continues playback.
 * - Play/Pause/Volume keys dismiss immediately.
 * - Default focus is on "استمرار المشاهدة".
 */
@Composable
fun PlayerExitConfirmDialog(
  onContinueWatching: () -> Unit,
  onConfirmExit: () -> Unit
) {
  val continueFocus = remember { FocusRequester() }

  LaunchedEffect(Unit) {
    AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] shown")
    delay(8_000L)
    AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] dismissed reason=timeout_8s")
    onContinueWatching()
  }

  TvOverlayFocusTrap(
    initialFocusRequester = continueFocus,
    fallbackFocusRequester = continueFocus,
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.65f))
      .onPreviewKeyEvent { keyEvent ->
        if (keyEvent.type == KeyEventType.KeyDown) {
          when (keyEvent.nativeKeyEvent.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
              AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] dismissed reason=media_or_volume_key")
              onContinueWatching()
              false
            }
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE -> {
              AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] dismissed reason=second_back")
              onContinueWatching()
              true
            }
            else -> false
          }
        } else {
          false
        }
      },
    contentAlignment = Alignment.Center
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.85f)),
        modifier = Modifier
          .fillMaxWidth(0.86f)
          .widthIn(max = 420.dp)
          .padding(16.dp)
      ) {
        Column(
          modifier = Modifier.padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Text(
            text = "هل تريد الخروج من التشغيل؟",
            color = AppColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            AppPrimaryButton(
              text = "استمرار المشاهدة",
              icon = AppIcons.Play,
              onClick = {
                AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] dismissed reason=button")
                onContinueWatching()
              },
              modifier = Modifier
                .weight(1f)
                .focusRequester(continueFocus)
            )
            AppOutlineButton(
              text = "خروج للرئيسية",
              onClick = {
                AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] confirmed")
                onConfirmExit()
              },
              modifier = Modifier.weight(1f)
            )
          }
        }
      }
    }
  }
}
