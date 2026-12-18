package com.example.ui

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDiagnosticsLogger
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

data class SafeToastMessage(
  val id: Long,
  val text: String,
  val durationMs: Long = 2500L
)

/**
 * Process-safe in-app notification pill backed by StateFlow.
 * Eliminates Android 7.1.2 (SDK 25) WindowManager$BadTokenException inside Toast$TN.handleShow().
 */
object SafeToast {
  private const val DEFAULT_DURATION_MS = 2500L
  private val idGen = AtomicLong(0L)
  private val _currentToast = MutableStateFlow<SafeToastMessage?>(null)
  val currentToast: StateFlow<SafeToastMessage?> = _currentToast.asStateFlow()

  @Volatile
  private var overlayMounted: Boolean = false

  fun setOverlayMounted(mounted: Boolean) {
    overlayMounted = mounted
  }

  fun show(context: Context?, message: CharSequence?, isLong: Boolean = false) {
    val clean = message?.toString()?.trim().orEmpty()
    if (clean.isBlank()) return

    val id = idGen.incrementAndGet()
    _currentToast.value = SafeToastMessage(
      id = id,
      text = clean,
      durationMs = DEFAULT_DURATION_MS
    )

    // Fallback only if overlay is not mounted; NEVER invoke native Toast.show() on SDK 25.
    if (!overlayMounted) {
      if (Build.VERSION.SDK_INT == Build.VERSION_CODES.N_MR1 || context == null) {
        AppDiagnosticsLogger.log("SafeToast", clean)
        return
      }
      val appCtx = context.applicationContext ?: context
      val showNative = Runnable {
        try {
          val duration = if (isLong) {
            android.widget.Toast.LENGTH_LONG
          } else {
            android.widget.Toast.LENGTH_SHORT
          }
          val nativeToast = android.widget.Toast.makeText(appCtx, clean, duration)
          nativeToast.show()
        } catch (_: Throwable) {
          AppDiagnosticsLogger.log("SafeToast", clean)
        }
      }
      if (Looper.myLooper() == Looper.getMainLooper()) {
        showNative.run()
      } else {
        Handler(Looper.getMainLooper()).post(showNative)
      }
    }
  }

  fun dismiss(toastId: Long) {
    val cur = _currentToast.value
    if (cur != null && cur.id == toastId) {
      _currentToast.value = null
    }
  }
}

/**
 * Non-focusable, non-clickable floating pill overlay rendered at the top Z-layer of MainScreen.
 */
@Composable
fun SafeToastOverlay(modifier: Modifier = Modifier) {
  DisposableEffect(Unit) {
    SafeToast.setOverlayMounted(true)
    onDispose {
      SafeToast.setOverlayMounted(false)
    }
  }

  val activeToast by SafeToast.currentToast.collectAsState()

  LaunchedEffect(activeToast?.id) {
    val toast = activeToast ?: return@LaunchedEffect
    delay(toast.durationMs)
    SafeToast.dismiss(toast.id)
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .navigationBarsPadding()
      .padding(horizontal = 24.dp, vertical = 28.dp),
    contentAlignment = Alignment.BottomCenter
  ) {
    AnimatedVisibility(
      visible = activeToast != null,
      enter = fadeIn(),
      exit = fadeOut()
    ) {
      val msg = activeToast?.text.orEmpty()
      if (msg.isNotBlank()) {
        Surface(
          color = AppColors.SurfaceAlt.copy(alpha = 0.95f),
          shape = AppRadius.PillShape,
          border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.75f)),
          shadowElevation = 0.dp,
          tonalElevation = 0.dp
        ) {
          Text(
            text = msg.toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
              .widthIn(min = 120.dp, max = 460.dp)
              .padding(horizontal = 18.dp, vertical = 10.dp)
          )
        }
      }
    }
  }
}
