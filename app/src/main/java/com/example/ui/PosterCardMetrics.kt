package com.example.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Single source of truth for portrait media card dimensions across Home, Top 10, Search, and Library.
 *
 * - Calibrated for TV / Wide (`screenWidthDp >= 600`) vs Phone (`< 600`).
 * - Strictly zero intrinsic measurement passes for ultra-lightweight rendering on Android 7.1.2 (API 25, 1 GB RAM).
 * - Every card enforces exact `width(cardWidth).height(totalCardHeight)` (or `fillMaxWidth().height(totalCardHeight)` in grids)
 *   so bottom edges, titles, and episode/year badges align on razor-sharp horizontal baselines.
 */
@Immutable
data class PosterCardMetrics(
  val cardWidth: Dp,
  val posterHeight: Dp,
  val titleSlotHeight: Dp,
  val metaSlotHeight: Dp,
  val footerHorizontalPadding: Dp,
  val footerVerticalPadding: Dp,
  val titleFontSize: TextUnit,
  val titleLineHeight: TextUnit,
  val metaFontSize: TextUnit,
  val cornerRadius: Dp
) {
  val totalCardHeight: Dp
    get() = posterHeight + titleSlotHeight + metaSlotHeight + (footerVerticalPadding * 2)

  companion object {
    val Tv = PosterCardMetrics(
      cardWidth = 148.dp,
      posterHeight = 222.dp,       // exact 2:3 ratio
      titleSlotHeight = 40.dp,     // reserved for exactly 2 lines
      metaSlotHeight = 20.dp,      // reserved for 1-line SxxExx / year / type
      footerHorizontalPadding = 8.dp,
      footerVerticalPadding = 6.dp,
      titleFontSize = 12.5.sp,
      titleLineHeight = 17.sp,
      metaFontSize = 11.sp,
      cornerRadius = 12.dp
    )

    val Phone = PosterCardMetrics(
      cardWidth = 124.dp,
      posterHeight = 186.dp,       // exact 2:3 ratio
      titleSlotHeight = 36.dp,     // reserved for exactly 2 lines
      metaSlotHeight = 18.dp,      // reserved for 1-line SxxExx / year / type
      footerHorizontalPadding = 6.dp,
      footerVerticalPadding = 6.dp,
      titleFontSize = 12.sp,
      titleLineHeight = 16.sp,
      metaFontSize = 10.5.sp,
      cornerRadius = 12.dp
    )
  }
}

@Composable
fun rememberPosterCardMetrics(): PosterCardMetrics {
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  return if (screenWidthDp >= 600) PosterCardMetrics.Tv else PosterCardMetrics.Phone
}

private val UniformRatingPillBg = Color(0xB308101E)
private val UniformCardSurface = Color(0xFF10192A)
private val UniformFocusBorder = Color(0xFF22D3EE)

/**
 * Shared uniform portrait media card used across:
 * - كمّل مشاهدة
 * - التالي للمشاهدة Trakt
 * - الرائج الآن
 * - أفضل 10 أفلام أجنبي
 * - أفضل 10 مسلسلات أجنبي
 * - Search grid / Library saved row
 */
@Composable
fun UniformPortraitMediaCard(
  title: String,
  posterUrl: String,
  ratingLabel: String = "",
  metaLine: String = "",
  metaColor: Color = AppColors.Accent,
  topStartBadgeText: String = "",
  topStartBadgeColor: Color = AppColors.Accent,
  topStartBadgeBorder: Color = AppColors.Accent.copy(alpha = 0.7f),
  progressFraction: Float = 0f,
  isMetaLtr: Boolean = true,
  fillWidth: Boolean = false,
  metrics: PosterCardMetrics = rememberPosterCardMetrics(),
  testTag: String? = null,
  onClick: () -> Unit
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val cardShape = remember(metrics.cornerRadius) { RoundedCornerShape(metrics.cornerRadius) }
  val posterShape = remember(metrics.cornerRadius) {
    RoundedCornerShape(topStart = metrics.cornerRadius, topEnd = metrics.cornerRadius)
  }

  Column(
    modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(metrics.cardWidth))
      .height(metrics.totalCardHeight)
      .clip(cardShape)
      .background(UniformCardSurface)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = if (isFocused) UniformFocusBorder else AppColors.Border,
        shape = cardShape
      )
      .focusable(interactionSource = interactionSource)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    // Top — Fixed 2:3 Poster Box
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(metrics.posterHeight)
        .clip(posterShape)
        .background(AppColors.SurfaceAlt)
    ) {
      if (posterUrl.isNotBlank()) {
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(posterUrl)
            .crossfade(false)
            .build(),
          contentDescription = title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize()
        )
      }

      // Opposite top corner badge (e.g. Top 10 rank 1..10 or type badge فيلم / مسلسل)
      if (topStartBadgeText.isNotBlank()) {
        Surface(
          color = UniformRatingPillBg,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, topStartBadgeBorder),
          modifier = Modifier
            .align(Alignment.TopStart)
            .padding(6.dp)
        ) {
          Text(
            text = topStartBadgeText.toWesternDigits(),
            color = topStartBadgeColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
          )
        }
      }

      // Rating badge (strictly LTR-isolated so decimals/stars never flip in Arabic RTL)
      if (ratingLabel.isNotBlank()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Surface(
            color = UniformRatingPillBg,
            shape = AppRadius.ChipShape,
            modifier = Modifier
              .align(Alignment.BottomStart)
              .padding(6.dp)
          ) {
            Text(
              text = ratingLabel.toWesternDigits(),
              color = AppColors.RatingAmber,
              fontSize = 10.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
            )
          }
        }
      }

      // Optional thin progress bar flush along bottom edge of poster (does NOT add height)
      if (progressFraction > 0f) {
        LinearProgressIndicator(
          progress = { progressFraction.coerceIn(0f, 1f) },
          color = UniformFocusBorder,
          trackColor = AppColors.Background.copy(alpha = 0.65f),
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .height(3.dp)
        )
      }
    }

    // Bottom — Fixed Footer (strictly aligned 2-line title + 1-line metadata baseline)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f)
        .padding(
          horizontal = metrics.footerHorizontalPadding,
          vertical = metrics.footerVerticalPadding
        ),
      verticalArrangement = Arrangement.SpaceBetween,
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      // Reserved 2-line title slot (vertically centered for balanced 1-line and 2-line titles)
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(metrics.titleSlotHeight),
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = title.toWesternDigits(),
          color = AppColors.TextPrimary,
          style = TextStyle(
            fontSize = metrics.titleFontSize,
            lineHeight = metrics.titleLineHeight,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            textDirection = TextDirection.Content
          ),
          minLines = 2,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.fillMaxWidth()
        )
      }

      // Reserved 1-line metadata slot pinned to the bottom edge (razor-sharp horizontal baseline)
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(metrics.metaSlotHeight),
        contentAlignment = Alignment.Center
      ) {
        if (metaLine.isNotBlank()) {
          val textContent = @Composable {
            Text(
              text = metaLine.toWesternDigits(),
              color = metaColor,
              fontSize = metrics.metaFontSize,
              fontWeight = FontWeight.Bold,
              textAlign = TextAlign.Center,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          if (isMetaLtr) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
              textContent()
            }
          } else {
            textContent()
          }
        }
      }
    }
  }
}

/**
 * Formats a rating value or string as a consistent LTR-safe badge (e.g. "★ 7.8"),
 * returning "" if rating <= 0.
 */
fun formatCompactRatingBadge(voteAverage: Double, rawRating: String = ""): String {
  val value = if (voteAverage > 0.0) {
    voteAverage
  } else {
    rawRating.replace(Regex("[^0-9.]"), "").toDoubleOrNull() ?: 0.0
  }
  return if (value > 0.0) {
    String.format(java.util.Locale.US, "★ %.1f", value)
  } else {
    ""
  }
}
