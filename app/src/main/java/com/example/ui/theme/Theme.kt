package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Single source of truth for Asser TV's flat teal visual design system.
 * Flat surfaces, 1.dp borders, zero gradients/shadows/blur, single teal accent.
 */
object AppColors {
  val Background = Color(0xFF0A0F14)
  val Surface = Color(0xFF121A22)
  val SurfaceAlt = Color(0xFF18232E)
  val Border = Color(0xFF1F2B36)

  val Accent = Color(0xFF22D3EE)
  val AccentPressed = Color(0xFF0EA5C0)
  val OnAccent = Color(0xFF06242B)

  val TextPrimary = Color(0xFFF2F5FA)
  val TextSecondary = Color(0xFF8FA0B3)

  val Success = Color(0xFF3DD68C)
  val Danger = Color(0xFFE23B3B)

  // Flat semantic tints derived strictly from core tokens
  val AccentSubtle = Accent.copy(alpha = 0.14f)
  val SuccessSubtle = Success.copy(alpha = 0.14f)
  val DangerSubtle = Danger.copy(alpha = 0.14f)
  val Scrim = Background.copy(alpha = 0.84f)
  val PlayerOverlay = Background.copy(alpha = 0.88f)
  val ChipSurface = Background.copy(alpha = 0.90f)
}

object AppRadius {
  val Card = 12.dp
  val Button = 8.dp
  val Chip = 8.dp
  val Pill = 999.dp

  val CardShape = RoundedCornerShape(Card)
  val ButtonShape = RoundedCornerShape(Button)
  val ChipShape = RoundedCornerShape(Chip)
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
 * for crisp performance on Android 7.1.2 / 1 GB RAM devices.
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
    primaryContainer = AppColors.AccentPressed,
    onPrimaryContainer = AppColors.OnAccent,
    secondary = AppColors.Accent,
    onSecondary = AppColors.OnAccent,
    secondaryContainer = AppColors.SurfaceAlt,
    onSecondaryContainer = AppColors.TextPrimary,
    tertiary = AppColors.Success,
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

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = true,
  dynamicColor: Boolean = false,
  lightweightMode: Boolean = false,
  content: @Composable () -> Unit,
) {
  CompositionLocalProvider(LocalLightweightMode provides lightweightMode) {
    MaterialTheme(
      colorScheme = AppDarkColorScheme,
      typography = Typography,
      shapes = AppShapes,
      content = content
    )
  }
}
