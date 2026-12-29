package com.example.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
  onSplashFinished: () -> Unit,
  modifier: Modifier = Modifier
) {
  LaunchedEffect(Unit) {
    delay(300)
    onSplashFinished()
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(androidx.compose.ui.graphics.Color(0xFF0B1220)),
    contentAlignment = Alignment.Center
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      Image(
        painter = painterResource(id = R.drawable.ic_asser_tv_logo),
        contentDescription = "Asser TV Logo",
        contentScale = ContentScale.Fit,
        modifier = Modifier
          .size(124.dp)
          .clip(AppRadius.CardShape)
      )

      Spacer(modifier = Modifier.height(14.dp))

      Text(
        text = "Asser TV",
        color = AppColors.Accent,
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold
      )

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = "أفلام ومسلسلات ومتصفح سريع",
        color = AppColors.TextSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium
      )
    }
  }
}
