package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius

/**
 * Reusable Accordion section card for UnifiedSettingsDialog:
 * - Minimum 48dp touch/focus target
 * - Clear icon + title + optional subtitle/badge + rotating chevron
 * - Clean D-pad focus border highlight for Android 7.1.2 TV boxes
 */
@Composable
fun SettingsAccordionCard(
  title: String,
  icon: ImageVector,
  expanded: Boolean,
  onToggle: () -> Unit,
  subtitle: String? = null,
  badgeText: String? = null,
  content: @Composable ColumnScope.() -> Unit
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val arrowRotation by animateFloatAsState(
    targetValue = if (expanded) 180f else 0f,
    label = "accordion_arrow"
  )

  Surface(
    color = AppColors.Surface,
    shape = AppRadius.CardShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.AccentFocus
        expanded -> AppColors.Accent.copy(alpha = 0.5f)
        else -> AppColors.Border
      }
    ),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 52.dp)
          .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
          .focusable(interactionSource = interactionSource)
          .clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onToggle
          )
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = if (expanded || isFocused) AppColors.Accent else AppColors.TextSecondary,
          modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = title,
            color = AppColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
          if (!subtitle.isNullOrBlank()) {
            Text(
              text = subtitle,
              color = AppColors.TextSecondary,
              fontSize = 12.sp,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
        if (!badgeText.isNullOrBlank()) {
          Surface(
            color = AppColors.AccentSubtle,
            shape = AppRadius.ChipShape,
            modifier = Modifier.padding(end = 8.dp)
          ) {
            Text(
              text = badgeText,
              color = AppColors.Accent,
              fontSize = 11.sp,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
          }
        }
        Icon(
          imageVector = AppIcons.ChevronDown,
          contentDescription = if (expanded) "طي القسم" else "فتح القسم",
          tint = AppColors.TextSecondary,
          modifier = Modifier
            .size(20.dp)
            .rotate(arrowRotation)
        )
      }
      AnimatedVisibility(visible = expanded) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
          content()
        }
      }
    }
  }
}
