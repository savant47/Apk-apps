package com.example.ui.theme

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Single source of truth for Asser TV's Zero-Glare Matte Dark visual design system.
 * Flat surfaces, 1.dp borders (#2A313E), zero gradients/shadows/blur, calm ice-blue focus (#38BDF8),
 * and calm amber (#F59E0B) for ratings.
 */
object AppColors {
  val Background = Color(0xFF0F1115)
  val Surface = Color(0xFF171B22)
  val SurfaceAlt = Color(0xFF202631)
  val Border = Color(0xFF2A313E)

  val Accent = Color(0xFF38BDF8)
  val AccentFocus = Color(0xFF38BDF8)
  val AccentPressed = Color(0xFF0284C7)
  val OnAccent = Color(0xFF081420)

  val TextPrimary = Color(0xFFF1F5F9)
  val TextSecondary = Color(0xFF94A3B8)

  val RatingAmber = Color(0xFFF59E0B)
  val Warning = Color(0xFFF59E0B)
  val Success = Color(0xFF22C55E)
  val Danger = Color(0xFFEF4444)

  // Flat semantic tints & player top bar tokens derived strictly from core tokens
  val AccentSubtle = Color(0x1F38BDF8)
  val WarningSubtle = Color(0x24F59E0B)
  val SuccessSubtle = Color(0x2422C55E)
  val DangerSubtle = Color(0x24EF4444)
  val TopBarBg = Color(0xE60F1115)
  val ToolbarButtonBg = Color(0xCC171B22)
  val ClockCapsuleBg = Color(0x880F1115)
  val Scrim = Color(0xD60F1115)
  val PlayerOverlay = Color(0xE60F1115)
  val ChipSurface = Color(0xE6171B22)
}

object AppRadius {
  val Card = 10.dp
  val Button = 8.dp
  val Chip = 6.dp
  val Capsule = 18.dp
  val Pill = 999.dp

  val CardShape = RoundedCornerShape(Card)
  val ButtonShape = RoundedCornerShape(Button)
  val ChipShape = RoundedCornerShape(Chip)
  val CapsuleShape = RoundedCornerShape(Capsule)
  val PillShape = RoundedCornerShape(Pill)
  val BottomSheetShape = RoundedCornerShape(topStart = Card, topEnd = Card)
}

val AppShapes = Shapes(
  small = AppRadius.ButtonShape,
  medium = AppRadius.CardShape,
  large = AppRadius.CardShape,
)

/**
 * Global lightweight-mode switch ("وضع خفيف"): disables transitions/animations
 * for crisp performance on Android 7.1.2 (SDK <= 25) / 1 GB RAM devices.
 */
val LocalLightweightMode = staticCompositionLocalOf { false }

/**
 * Ensures Western digits (0-9) are rendered everywhere regardless of Arabic locale.
 */
fun String.toWesternDigits(): String {
  if (isEmpty()) return this
  var changed = false
  val sb = StringBuilder(length)
  for (ch in this) {
    val mapped = when (ch) {
      '\u0660', '\u06F0' -> '0'
      '\u0661', '\u06F1' -> '1'
      '\u0662', '\u06F2' -> '2'
      '\u0663', '\u06F3' -> '3'
      '\u0664', '\u06F4' -> '4'
      '\u0665', '\u06F5' -> '5'
      '\u0666', '\u06F6' -> '6'
      '\u0667', '\u06F7' -> '7'
      '\u0668', '\u06F8' -> '8'
      '\u0669', '\u06F9' -> '9'
      else -> ch
    }
    if (mapped != ch) changed = true
    sb.append(mapped)
  }
  return if (changed) sb.toString() else this
}

fun formatWestern(pattern: String, vararg args: Any?): String =
  String.format(Locale.US, pattern, *args).toWesternDigits()

private val AppDarkColorScheme =
  darkColorScheme(
    primary = AppColors.Accent,
    onPrimary = AppColors.OnAccent,
    primaryContainer = AppColors.SurfaceAlt,
    onPrimaryContainer = AppColors.TextPrimary,
    secondary = AppColors.Accent,
    onSecondary = AppColors.OnAccent,
    secondaryContainer = AppColors.SurfaceAlt,
    onSecondaryContainer = AppColors.TextPrimary,
    tertiary = AppColors.RatingAmber,
    onTertiary = AppColors.OnAccent,
    background = AppColors.Background,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Surface,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.SurfaceAlt,
    onSurfaceVariant = AppColors.TextSecondary,
    outline = AppColors.Border,
    error = AppColors.Danger,
    onError = AppColors.TextPrimary,
  )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = true,
  dynamicColor: Boolean = false,
  lightweightMode: Boolean = false,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val isSystemLowRam = Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1 ||
    ((context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true)
  val effectiveLightweightMode = lightweightMode || isSystemLowRam
  CompositionLocalProvider(
    LocalLightweightMode provides effectiveLightweightMode,
    LocalRippleConfiguration provides null
  ) {
    MaterialTheme(
      colorScheme = AppDarkColorScheme,
      typography = Typography,
      shapes = AppShapes,
      content = content
    )
  }
}
