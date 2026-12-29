package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius

/**
 * Extracted self-contained player overlays kept outside `NativeTvExoPlayer(...)`
 * to reduce method bytecode size below ART's JIT compiler instruction limit.
 */
@Composable
fun PlayerOfflineOverlay(
  onRetryOfflinePlayback: (() -> Unit)?,
  onDismiss: () -> Unit
) {
  val retryOfflineFocusRequester = remember { FocusRequester() }
  TvOverlayFocusTrap(
    initialFocusRequester = retryOfflineFocusRequester,
    fallbackFocusRequester = retryOfflineFocusRequester,
    modifier = Modifier
      .fillMaxSize()
      .background(Color.Black.copy(alpha = 0.88f)),
    contentAlignment = Alignment.Center
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Danger),
        modifier = Modifier
          .fillMaxWidth(0.88f)
          .widthIn(max = 440.dp)
          .padding(16.dp)
          .testTag("exo_offline_overlay")
      ) {
        Column(
          modifier = Modifier.padding(22.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          Icon(
            imageVector = AppIcons.AlertCircle,
            contentDescription = null,
            tint = AppColors.Danger,
            modifier = Modifier.size(34.dp)
          )
          Text(
            text = "انقطع الاتصال بالإنترنت — تأكد من الشبكة",
            color = AppColors.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            if (onRetryOfflinePlayback != null) {
              AppPrimaryButton(
                text = "إعادة المحاولة",
                icon = AppIcons.Refresh,
                onClick = onRetryOfflinePlayback,
                modifier = Modifier
                  .weight(1f)
                  .focusRequester(retryOfflineFocusRequester),
                testTag = "btn_offline_retry"
              )
            }
            AppOutlineButton(
              text = "رجوع",
              onClick = onDismiss,
              modifier = if (onRetryOfflinePlayback == null) {
                Modifier.weight(1f).focusRequester(retryOfflineFocusRequester)
              } else {
                Modifier.weight(1f)
              },
              testTag = "btn_offline_back"
            )
          }
        }
      }
    }
  }
}
