package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun TvBadge(
  text: String,
  color: Color = AppColors.Accent,
  modifier: Modifier = Modifier
) {
  Box(
    modifier = modifier
      .clip(AppRadius.ChipShape)
      .background(AppColors.SurfaceAlt)
      .border(1.dp, color, AppRadius.ChipShape)
      .padding(horizontal = 8.dp, vertical = 4.dp)
  ) {
    Text(
      text = text.toWesternDigits(),
      color = color,
      fontSize = 12.sp,
      fontWeight = FontWeight.Bold
    )
  }
}
