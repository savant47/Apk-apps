package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.ServerProbeResult
import com.example.data.ServerSpeedState
import com.example.data.ServerSpeedStatus

/**
 * Lightweight, plain bottom sheet for server speed check results.
 * Intentionally uses NO animations and NO blur for smooth rendering on Android 7 / 1 GB RAM.
 */
@Composable
fun ServerSpeedSheet(
  state: ServerSpeedState,
  onSelectServer: (ServerProbeResult) -> Unit,
  onDismiss: () -> Unit
) {
  if (!state.visible || state.results.isEmpty()) return

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(Color(0x99000000))
      .clickable(onClick = onDismiss),
    contentAlignment = Alignment.BottomCenter
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .background(
          color = Color(0xFF141820),
          shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        )
        .border(
          width = 1.dp,
          color = Color(0xFF2B3240),
          shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        )
        .clickable(enabled = false, onClick = {})
        .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "فحص أسرع سيرفر",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
          )
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = if (state.isRunning) {
              "فحص ${state.completedCount}/${state.totalCount}"
            } else {
              "نجح ${state.passedCount} من ${state.testedCount}"
            },
            color = if (state.isRunning) Color(0xFFF5B942) else Color(0xFF9AA5B4),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
          )
        }
        Text(
          text = "إغلاق",
          color = Color(0xFFCBD5E1),
          fontSize = 13.sp,
          modifier = Modifier
            .background(Color(0xFF232A36), RoundedCornerShape(6.dp))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 10.dp, vertical = 5.dp)
        )
      }

      Spacer(modifier = Modifier.height(10.dp))

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 260.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        items(items = state.results, key = { it.server.id }) { item ->
          val isFailed = item.status == ServerSpeedStatus.FAILED
          val rowBg = when {
            item.isUserChoice -> Color(0xFF1F2A38)
            item.isFastest -> Color(0xFF163024)
            isFailed -> Color(0xFF1A1D24)
            else -> Color(0xFF1C212B)
          }
          val rowBorder = when {
            item.isUserChoice -> Color(0xFF3B82F6)
            item.isFastest -> Color(0xFF22C55E)
            else -> Color(0xFF2A313D)
          }
          val titleColor = when (item.status) {
            ServerSpeedStatus.FAILED -> Color(0xFF6B7280)
            ServerSpeedStatus.UNREACHABLE, ServerSpeedStatus.NOT_PROBED -> Color(0xFFCBD5E1)
            else -> Color.White
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .background(rowBg, RoundedCornerShape(8.dp))
              .border(1.dp, rowBorder, RoundedCornerShape(8.dp))
              .clickable(onClick = { onSelectServer(item) })
              .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(
              modifier = Modifier.weight(1f),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = item.server.name.ifBlank { "سيرفر" },
                color = titleColor,
                fontSize = 14.sp,
                fontWeight = if (item.isFastest || item.isUserChoice) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              if (item.isUserChoice) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = "اختياري",
                  color = Color(0xFF93C5FD),
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier
                    .background(Color(0xFF1E3A8A), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                )
              } else if (item.isFastest) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = "أسرع سيرفر",
                  color = Color(0xFF86EFAC),
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier
                    .background(Color(0xFF14532D), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
            }

            Spacer(modifier = Modifier.width(8.dp))

            when (item.status) {
              ServerSpeedStatus.PASSED -> {
                Text(
                  text = "يعمل • ${item.ttfbMs} ms",
                  color = if (item.isFastest) Color(0xFF86EFAC) else Color(0xFFCBD5E1),
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium
                )
              }
              ServerSpeedStatus.FAILED -> {
                Text(
                  text = "فشل",
                  color = Color(0xFF9CA3AF),
                  fontSize = 11.sp,
                  fontWeight = FontWeight.Medium,
                  modifier = Modifier
                    .background(Color(0xFF2B2F38), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
              ServerSpeedStatus.UNREACHABLE -> {
                Text(
                  text = "تعذر الاستخراج",
                  color = Color(0xFF94A3B8),
                  fontSize = 11.sp,
                  modifier = Modifier
                    .background(Color(0xFF252C38), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
              ServerSpeedStatus.NOT_PROBED -> {
                Text(
                  text = "لم يُفحص",
                  color = Color(0xFF94A3B8),
                  fontSize = 11.sp,
                  modifier = Modifier
                    .background(Color(0xFF252C38), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
              ServerSpeedStatus.EXTRACTING -> {
                Text(
                  text = "جارٍ الاستخراج",
                  color = Color(0xFFF5B942),
                  fontSize = 11.sp
                )
              }
              ServerSpeedStatus.PROBING -> {
                Text(
                  text = "جاري الفحص...",
                  color = Color(0xFFF5B942),
                  fontSize = 11.sp
                )
              }
              ServerSpeedStatus.PENDING -> {
                Text(
                  text = "جارٍ الاستخراج",
                  color = Color(0xFFF5B942),
                  fontSize = 11.sp
                )
              }
            }
          }
        }
      }
    }
  }
}
