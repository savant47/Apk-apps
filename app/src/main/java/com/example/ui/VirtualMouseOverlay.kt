package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.model.ControlMode
import com.example.ui.theme.AppColors
import kotlin.math.roundToInt

@Composable
fun VirtualMouseOverlay(
  controlMode: ControlMode,
  cursorX: Float,
  cursorY: Float,
  modifier: Modifier = Modifier
) {
  if (controlMode != ControlMode.VIRTUAL_MOUSE) return

  val accentColor = AppColors.Accent
  val outlineColor = AppColors.Background
  val innerColor = AppColors.TextPrimary

  Canvas(
    modifier = modifier
      .size(36.dp)
      .offset { IntOffset(cursorX.roundToInt(), cursorY.roundToInt()) }
  ) {
    val path = Path().apply {
      moveTo(0f, 0f)
      lineTo(22.dp.toPx(), 14.dp.toPx())
      lineTo(13.dp.toPx(), 14.dp.toPx())
      lineTo(18.dp.toPx(), 26.dp.toPx())
      lineTo(13.dp.toPx(), 28.dp.toPx())
      lineTo(8.dp.toPx(), 16.dp.toPx())
      lineTo(0f, 22.dp.toPx())
      close()
    }

    drawPath(path = path, color = outlineColor, style = Stroke(width = 2.5.dp.toPx()))
    drawPath(path = path, color = accentColor)

    val innerPath = Path().apply {
      moveTo(2.dp.toPx(), 2.dp.toPx())
      lineTo(16.dp.toPx(), 11.dp.toPx())
      lineTo(10.dp.toPx(), 11.dp.toPx())
      lineTo(13.dp.toPx(), 19.dp.toPx())
      close()
    }
    drawPath(path = innerPath, color = innerColor)

    drawCircle(
      color = accentColor,
      radius = 2.dp.toPx(),
      center = Offset(2.dp.toPx(), 2.dp.toPx())
    )
  }
}
