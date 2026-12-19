package com.example.cast

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Lightweight vector icons dedicated to the Cast & TV Remote sheet (zero extra dependencies).
 */
object CastIcons {

  val Cast: ImageVector by lazy {
    ImageVector.Builder(
      name = "CastIcon",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f
    ).apply {
      path(
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
      ) {
        moveTo(2f, 16.1f)
        arcTo(5f, 5f, 0f, false, true, 5.9f, 20f)
        moveTo(2f, 12.05f)
        arcTo(9f, 9f, 0f, false, true, 9.95f, 20f)
        moveTo(2f, 8f)
        verticalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 4f, 4f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 6f)
        verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 20f)
        horizontalLineTo(14f)
      }
      path(fill = SolidColor(Color.White)) {
        moveTo(2f, 20f)
        moveTo(1f, 20f)
        arcTo(1f, 1f, 0f, true, false, 3f, 20f)
        arcTo(1f, 1f, 0f, true, false, 1f, 20f)
        close()
      }
    }.build()
  }

  val Pause: ImageVector by lazy {
    ImageVector.Builder(
      name = "PauseIcon",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f
    ).apply {
      path(fill = SolidColor(Color.White)) {
        moveTo(6f, 5f)
        horizontalLineTo(10f)
        verticalLineTo(19f)
        horizontalLineTo(6f)
        close()
        moveTo(14f, 5f)
        horizontalLineTo(18f)
        verticalLineTo(19f)
        horizontalLineTo(14f)
        close()
      }
    }.build()
  }

  val Stop: ImageVector by lazy {
    ImageVector.Builder(
      name = "StopIcon",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f
    ).apply {
      path(fill = SolidColor(Color.White)) {
        moveTo(6f, 6f)
        horizontalLineTo(18f)
        verticalLineTo(18f)
        horizontalLineTo(6f)
        close()
      }
    }.build()
  }

  val Wifi: ImageVector by lazy {
    ImageVector.Builder(
      name = "WifiIcon",
      defaultWidth = 24.dp,
      defaultHeight = 24.dp,
      viewportWidth = 24f,
      viewportHeight = 24f
    ).apply {
      path(
        stroke = SolidColor(Color.White),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
      ) {
        moveTo(5f, 12.55f)
        arcTo(11f, 11f, 0f, false, true, 19.08f, 12.55f)
        moveTo(1.42f, 9f)
        arcTo(16f, 16f, 0f, false, true, 22.58f, 9f)
        moveTo(8.53f, 16.11f)
        arcTo(6f, 6f, 0f, false, true, 15.48f, 16.11f)
      }
      path(fill = SolidColor(Color.White)) {
        moveTo(12f, 20f)
        moveTo(10.8f, 20f)
        arcTo(1.2f, 1.2f, 0f, true, false, 13.2f, 20f)
        arcTo(1.2f, 1.2f, 0f, true, false, 10.8f, 20f)
        close()
      }
    }.build()
  }
}
