package com.example.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Single Lucide-style outline icon library for Asser TV.
 * Uniform 24dp viewport, 1.75px stroke width, rounded caps/joins.
 */
object AppIcons {

  private inline fun lucide(
    name: String,
    block: ImageVector.Builder.() -> Unit
  ): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
  ).apply(block).build()

  private inline fun ImageVector.Builder.stroke(block: PathBuilder.() -> Unit) {
    path(
      fill = null,
      stroke = SolidColor(Color.White),
      strokeLineWidth = 1.75f,
      strokeLineCap = StrokeCap.Round,
      strokeLineJoin = StrokeJoin.Round,
      pathFillType = PathFillType.NonZero,
      pathBuilder = block
    )
  }

  val Search: ImageVector by lazy {
    lucide("Search") {
      stroke {
        // circle cx=11 cy=11 r=8
        moveTo(19f, 11f)
        arcTo(8f, 8f, 0f, true, true, 3f, 11f)
        arcTo(8f, 8f, 0f, true, true, 19f, 11f)
      }
      stroke {
        moveTo(21f, 21f)
        lineTo(16.65f, 16.65f)
      }
    }
  }

  val Tv: ImageVector by lazy {
    lucide("Tv") {
      stroke {
        // rect x=2 y=7 w=20 h=15 rx=2
        moveTo(4f, 7f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 9f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 20f, 22f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 20f)
        verticalLineTo(9f)
        arcTo(2f, 2f, 0f, false, true, 4f, 7f)
        close()
      }
      stroke {
        moveTo(17f, 2f)
        lineTo(12f, 7f)
        lineTo(7f, 2f)
      }
    }
  }

  val Globe: ImageVector by lazy {
    lucide("Globe") {
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      stroke {
        moveTo(2f, 12f)
        horizontalLineTo(22f)
      }
      stroke {
        moveTo(12f, 2f)
        curveTo(14.5f, 4.7f, 16f, 8.2f, 16f, 12f)
        curveTo(16f, 15.8f, 14.5f, 19.3f, 12f, 22f)
        curveTo(9.5f, 19.3f, 8f, 15.8f, 8f, 12f)
        curveTo(8f, 8.2f, 9.5f, 4.7f, 12f, 2f)
        close()
      }
    }
  }

  val Trakt: ImageVector by lazy {
    lucide("Trakt") {
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      stroke {
        moveTo(8f, 12.5f)
        lineTo(11f, 15.5f)
        lineTo(16.5f, 9.5f)
      }
    }
  }

  val User: ImageVector by lazy {
    lucide("User") {
      stroke {
        moveTo(19f, 21f)
        verticalLineTo(19f)
        arcTo(4f, 4f, 0f, false, false, 15f, 15f)
        horizontalLineTo(9f)
        arcTo(4f, 4f, 0f, false, false, 5f, 19f)
        verticalLineTo(21f)
      }
      stroke {
        moveTo(16f, 7f)
        arcTo(4f, 4f, 0f, true, true, 8f, 7f)
        arcTo(4f, 4f, 0f, true, true, 16f, 7f)
      }
    }
  }

  val Bookmark: ImageVector by lazy {
    lucide("Bookmark") {
      stroke {
        moveTo(19f, 21f)
        lineTo(12f, 16f)
        lineTo(5f, 21f)
        verticalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 7f, 3f)
        horizontalLineTo(17f)
        arcTo(2f, 2f, 0f, false, true, 19f, 5f)
        close()
      }
    }
  }

  val Settings: ImageVector by lazy {
    lucide("Settings") {
      stroke {
        moveTo(15f, 12f)
        arcTo(3f, 3f, 0f, true, true, 9f, 12f)
        arcTo(3f, 3f, 0f, true, true, 15f, 12f)
      }
      stroke {
        moveTo(19.4f, 15f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.73f, 16.82f)
        lineTo(19.79f, 16.88f)
        arcTo(2f, 2f, 0f, true, true, 16.96f, 19.71f)
        lineTo(16.9f, 19.65f)
        arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 19.32f)
        arcTo(1.65f, 1.65f, 0f, false, false, 14.08f, 20.83f)
        verticalLineTo(21f)
        arcTo(2f, 2f, 0f, true, true, 10.08f, 21f)
        verticalLineTo(20.91f)
        arcTo(1.65f, 1.65f, 0f, false, false, 9f, 19.4f)
        arcTo(1.65f, 1.65f, 0f, false, false, 7.18f, 19.73f)
        lineTo(7.12f, 19.79f)
        arcTo(2f, 2f, 0f, true, true, 4.29f, 16.96f)
        lineTo(4.35f, 16.9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.68f, 15.08f)
        arcTo(1.65f, 1.65f, 0f, false, false, 3.17f, 14.08f)
        horizontalLineTo(3f)
        arcTo(2f, 2f, 0f, true, true, 3f, 10.08f)
        horizontalLineTo(3.09f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 4.27f, 7.18f)
        lineTo(4.21f, 7.12f)
        arcTo(2f, 2f, 0f, true, true, 7.04f, 4.29f)
        lineTo(7.1f, 4.35f)
        arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 4.68f)
        horizontalLineTo(9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 10f, 3.17f)
        verticalLineTo(3f)
        arcTo(2f, 2f, 0f, true, true, 14f, 3f)
        verticalLineTo(3.09f)
        arcTo(1.65f, 1.65f, 0f, false, false, 15f, 4.6f)
        arcTo(1.65f, 1.65f, 0f, false, false, 16.82f, 4.27f)
        lineTo(16.88f, 4.21f)
        arcTo(2f, 2f, 0f, true, true, 19.71f, 7.04f)
        lineTo(19.65f, 7.1f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.32f, 8.92f)
        verticalLineTo(9f)
        arcTo(1.65f, 1.65f, 0f, false, false, 20.83f, 10f)
        horizontalLineTo(21f)
        arcTo(2f, 2f, 0f, true, true, 21f, 14f)
        horizontalLineTo(20.91f)
        arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 15f)
        close()
      }
    }
  }

  val Refresh: ImageVector by lazy {
    lucide("Refresh") {
      stroke {
        moveTo(21f, 12f)
        arcTo(9f, 9f, 0f, true, true, 18.36f, 5.64f)
        lineTo(21f, 8f)
      }
      stroke {
        moveTo(21f, 3f)
        verticalLineTo(8f)
        horizontalLineTo(16f)
      }
    }
  }

  val Play: ImageVector by lazy {
    lucide("Play") {
      stroke {
        moveTo(6f, 4f)
        lineTo(20f, 12f)
        lineTo(6f, 20f)
        close()
      }
    }
  }

  val Check: ImageVector by lazy {
    lucide("Check") {
      stroke {
        moveTo(20f, 6f)
        lineTo(9f, 17f)
        lineTo(4f, 12f)
      }
    }
  }

  val Close: ImageVector by lazy {
    lucide("Close") {
      stroke {
        moveTo(18f, 6f)
        lineTo(6f, 18f)
      }
      stroke {
        moveTo(6f, 6f)
        lineTo(18f, 18f)
      }
    }
  }

  val ChevronLeft: ImageVector by lazy {
    lucide("ChevronLeft") {
      stroke {
        moveTo(15f, 18f)
        lineTo(9f, 12f)
        lineTo(15f, 6f)
      }
    }
  }

  val ChevronRight: ImageVector by lazy {
    lucide("ChevronRight") {
      stroke {
        moveTo(9f, 18f)
        lineTo(15f, 12f)
        lineTo(9f, 6f)
      }
    }
  }

  val ChevronDown: ImageVector by lazy {
    lucide("ChevronDown") {
      stroke {
        moveTo(6f, 9f)
        lineTo(12f, 15f)
        lineTo(18f, 9f)
      }
    }
  }

  val ChevronUp: ImageVector by lazy {
    lucide("ChevronUp") {
      stroke {
        moveTo(18f, 15f)
        lineTo(12f, 9f)
        lineTo(6f, 15f)
      }
    }
  }

  val ArrowRight: ImageVector by lazy {
    lucide("ArrowRight") {
      stroke {
        moveTo(5f, 12f)
        horizontalLineTo(19f)
      }
      stroke {
        moveTo(12f, 5f)
        lineTo(19f, 12f)
        lineTo(12f, 19f)
      }
    }
  }

  val ArrowLeft: ImageVector by lazy {
    lucide("ArrowLeft") {
      stroke {
        moveTo(19f, 12f)
        horizontalLineTo(5f)
      }
      stroke {
        moveTo(12f, 19f)
        lineTo(5f, 12f)
        lineTo(12f, 5f)
      }
    }
  }

  val Clock: ImageVector by lazy {
    lucide("Clock") {
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      stroke {
        moveTo(12f, 6f)
        verticalLineTo(12f)
        lineTo(16f, 14f)
      }
    }
  }

  val Trash: ImageVector by lazy {
    lucide("Trash") {
      stroke {
        moveTo(3f, 6f)
        horizontalLineTo(21f)
      }
      stroke {
        moveTo(19f, 6f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 17f, 22f)
        horizontalLineTo(7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 20f)
        verticalLineTo(6f)
      }
      stroke {
        moveTo(8f, 6f)
        verticalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 10f, 2f)
        horizontalLineTo(14f)
        arcTo(2f, 2f, 0f, false, true, 16f, 4f)
        verticalLineTo(6f)
      }
    }
  }

  val VolumeOn: ImageVector by lazy {
    lucide("VolumeOn") {
      stroke {
        moveTo(11f, 5f)
        lineTo(6f, 9f)
        horizontalLineTo(2f)
        verticalLineTo(15f)
        horizontalLineTo(6f)
        lineTo(11f, 19f)
        close()
      }
      stroke {
        moveTo(15.54f, 8.46f)
        arcTo(5f, 5f, 0f, false, true, 15.54f, 15.54f)
      }
      stroke {
        moveTo(19.07f, 4.93f)
        arcTo(10f, 10f, 0f, false, true, 19.07f, 19.07f)
      }
    }
  }

  val VolumeOff: ImageVector by lazy {
    lucide("VolumeOff") {
      stroke {
        moveTo(11f, 5f)
        lineTo(6f, 9f)
        horizontalLineTo(2f)
        verticalLineTo(15f)
        horizontalLineTo(6f)
        lineTo(11f, 19f)
        close()
      }
      stroke {
        moveTo(22f, 9f)
        lineTo(16f, 15f)
      }
      stroke {
        moveTo(16f, 9f)
        lineTo(22f, 15f)
      }
    }
  }

  val Plus: ImageVector by lazy {
    lucide("Plus") {
      stroke {
        moveTo(12f, 5f)
        verticalLineTo(19f)
      }
      stroke {
        moveTo(5f, 12f)
        horizontalLineTo(19f)
      }
    }
  }

  val Minus: ImageVector by lazy {
    lucide("Minus") {
      stroke {
        moveTo(5f, 12f)
        horizontalLineTo(19f)
      }
    }
  }

  val Shield: ImageVector by lazy {
    lucide("Shield") {
      stroke {
        moveTo(12f, 22f)
        curveTo(12f, 22f, 20f, 18f, 20f, 12f)
        verticalLineTo(5f)
        lineTo(12f, 2f)
        lineTo(4f, 5f)
        verticalLineTo(12f)
        curveTo(4f, 18f, 12f, 22f, 12f, 22f)
        close()
      }
    }
  }

  val Subtitles: ImageVector by lazy {
    lucide("Subtitles") {
      stroke {
        moveTo(4f, 5f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 7f)
        verticalLineTo(17f)
        arcTo(2f, 2f, 0f, false, true, 20f, 19f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 17f)
        verticalLineTo(7f)
        arcTo(2f, 2f, 0f, false, true, 4f, 5f)
        close()
      }
      stroke {
        moveTo(6f, 15f)
        horizontalLineTo(10f)
      }
      stroke {
        moveTo(14f, 15f)
        horizontalLineTo(18f)
      }
      stroke {
        moveTo(6f, 11f)
        horizontalLineTo(14f)
      }
    }
  }

  val Layers: ImageVector by lazy {
    lucide("Layers") {
      stroke {
        moveTo(12f, 2f)
        lineTo(2f, 7f)
        lineTo(12f, 12f)
        lineTo(22f, 7f)
        close()
      }
      stroke {
        moveTo(2f, 12f)
        lineTo(12f, 17f)
        lineTo(22f, 12f)
      }
      stroke {
        moveTo(2f, 17f)
        lineTo(12f, 22f)
        lineTo(22f, 17f)
      }
    }
  }

  val Sliders: ImageVector by lazy {
    lucide("Sliders") {
      stroke {
        moveTo(4f, 21f)
        verticalLineTo(14f)
      }
      stroke {
        moveTo(4f, 10f)
        verticalLineTo(3f)
      }
      stroke {
        moveTo(12f, 21f)
        verticalLineTo(12f)
      }
      stroke {
        moveTo(12f, 8f)
        verticalLineTo(3f)
      }
      stroke {
        moveTo(20f, 21f)
        verticalLineTo(16f)
      }
      stroke {
        moveTo(20f, 12f)
        verticalLineTo(3f)
      }
      stroke {
        moveTo(2f, 14f)
        horizontalLineTo(6f)
      }
      stroke {
        moveTo(10f, 8f)
        horizontalLineTo(14f)
      }
      stroke {
        moveTo(18f, 16f)
        horizontalLineTo(22f)
      }
    }
  }

  val ListEpisodes: ImageVector by lazy {
    lucide("ListEpisodes") {
      stroke {
        moveTo(8f, 6f)
        horizontalLineTo(21f)
      }
      stroke {
        moveTo(8f, 12f)
        horizontalLineTo(21f)
      }
      stroke {
        moveTo(8f, 18f)
        horizontalLineTo(21f)
      }
      stroke {
        moveTo(3f, 6f)
        horizontalLineTo(3.01f)
      }
      stroke {
        moveTo(3f, 12f)
        horizontalLineTo(3.01f)
      }
      stroke {
        moveTo(3f, 18f)
        horizontalLineTo(3.01f)
      }
    }
  }

  val Server: ImageVector by lazy {
    lucide("Server") {
      stroke {
        moveTo(4f, 2f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 4f)
        verticalLineTo(8f)
        arcTo(2f, 2f, 0f, false, true, 20f, 10f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 8f)
        verticalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 4f, 2f)
        close()
      }
      stroke {
        moveTo(4f, 14f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 16f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 20f, 22f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 20f)
        verticalLineTo(16f)
        arcTo(2f, 2f, 0f, false, true, 4f, 14f)
        close()
      }
      stroke {
        moveTo(6f, 6f)
        horizontalLineTo(6.01f)
      }
      stroke {
        moveTo(6f, 18f)
        horizontalLineTo(6.01f)
      }
    }
  }

  val Maximize: ImageVector by lazy {
    lucide("Maximize") {
      stroke {
        moveTo(8f, 3f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, false, 3f, 5f)
        verticalLineTo(8f)
      }
      stroke {
        moveTo(21f, 8f)
        verticalLineTo(5f)
        arcTo(2f, 2f, 0f, false, false, 19f, 3f)
        horizontalLineTo(16f)
      }
      stroke {
        moveTo(3f, 16f)
        verticalLineTo(19f)
        arcTo(2f, 2f, 0f, false, false, 5f, 21f)
        horizontalLineTo(8f)
      }
      stroke {
        moveTo(16f, 21f)
        horizontalLineTo(19f)
        arcTo(2f, 2f, 0f, false, false, 21f, 19f)
        verticalLineTo(16f)
      }
    }
  }

  val Minimize: ImageVector by lazy {
    lucide("Minimize") {
      stroke {
        moveTo(8f, 3f)
        verticalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 6f, 8f)
        horizontalLineTo(3f)
      }
      stroke {
        moveTo(21f, 8f)
        horizontalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 16f, 6f)
        verticalLineTo(3f)
      }
      stroke {
        moveTo(3f, 16f)
        horizontalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 8f, 18f)
        verticalLineTo(21f)
      }
      stroke {
        moveTo(16f, 21f)
        verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 18f, 16f)
        horizontalLineTo(21f)
      }
    }
  }

  val SkipNext: ImageVector by lazy {
    lucide("SkipNext") {
      stroke {
        moveTo(5f, 4f)
        lineTo(15f, 12f)
        lineTo(5f, 20f)
        close()
      }
      stroke {
        moveTo(19f, 5f)
        verticalLineTo(19f)
      }
    }
  }

  val Replay: ImageVector by lazy {
    lucide("Replay") {
      stroke {
        moveTo(3f, 12f)
        arcTo(9f, 9f, 0f, true, false, 6f, 5.3f)
        lineTo(3f, 8f)
      }
      stroke {
        moveTo(3f, 3f)
        verticalLineTo(8f)
        horizontalLineTo(8f)
      }
    }
  }

  val Lock: ImageVector by lazy {
    lucide("Lock") {
      stroke {
        moveTo(5f, 11f)
        horizontalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 21f, 13f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 19f, 22f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 20f)
        verticalLineTo(13f)
        arcTo(2f, 2f, 0f, false, true, 5f, 11f)
        close()
      }
      stroke {
        moveTo(7f, 11f)
        verticalLineTo(7f)
        arcTo(5f, 5f, 0f, false, true, 17f, 7f)
        verticalLineTo(11f)
      }
    }
  }

  val Eye: ImageVector by lazy {
    lucide("Eye") {
      stroke {
        moveTo(2f, 12f)
        curveTo(4.5f, 7f, 8f, 5f, 12f, 5f)
        curveTo(16f, 5f, 19.5f, 7f, 22f, 12f)
        curveTo(19.5f, 17f, 16f, 19f, 12f, 19f)
        curveTo(8f, 19f, 4.5f, 17f, 2f, 12f)
        close()
      }
      stroke {
        moveTo(15f, 12f)
        arcTo(3f, 3f, 0f, true, true, 9f, 12f)
        arcTo(3f, 3f, 0f, true, true, 15f, 12f)
      }
    }
  }

  val EyeOff: ImageVector by lazy {
    lucide("EyeOff") {
      stroke {
        moveTo(9.88f, 9.88f)
        arcTo(3f, 3f, 0f, true, false, 14.12f, 14.12f)
      }
      stroke {
        moveTo(10.73f, 5.08f)
        arcTo(10.43f, 10.43f, 0f, false, true, 12f, 5f)
        curveTo(16f, 5f, 19.5f, 7f, 22f, 12f)
        curveTo(21.2f, 13.6f, 20.2f, 14.9f, 19f, 15.9f)
      }
      stroke {
        moveTo(6.61f, 6.61f)
        curveTo(4.7f, 7.8f, 3.1f, 9.7f, 2f, 12f)
        curveTo(4.5f, 17f, 8f, 19f, 12f, 19f)
        curveTo(13.9f, 19f, 15.7f, 18.5f, 17.3f, 17.4f)
      }
      stroke {
        moveTo(2f, 2f)
        lineTo(22f, 22f)
      }
    }
  }

  val Download: ImageVector by lazy {
    lucide("Download") {
      stroke {
        moveTo(21f, 15f)
        verticalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 19f, 21f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 19f)
        verticalLineTo(15f)
      }
      stroke {
        moveTo(7f, 10f)
        lineTo(12f, 15f)
        lineTo(17f, 10f)
      }
      stroke {
        moveTo(12f, 15f)
        verticalLineTo(3f)
      }
    }
  }

  val Bug: ImageVector by lazy {
    lucide("Bug") {
      stroke {
        moveTo(8f, 2f)
        lineTo(9.88f, 3.88f)
      }
      stroke {
        moveTo(14.12f, 3.88f)
        lineTo(16f, 2f)
      }
      stroke {
        moveTo(9f, 7.13f)
        verticalLineTo(6f)
        arcTo(3f, 3f, 0f, false, true, 15f, 6f)
        verticalLineTo(7.13f)
      }
      stroke {
        moveTo(12f, 20f)
        curveTo(8.7f, 20f, 6f, 17.3f, 6f, 14f)
        verticalLineTo(11f)
        arcTo(4f, 4f, 0f, false, true, 10f, 7f)
        horizontalLineTo(14f)
        arcTo(4f, 4f, 0f, false, true, 18f, 11f)
        verticalLineTo(14f)
        curveTo(18f, 17.3f, 15.3f, 20f, 12f, 20f)
        close()
      }
      stroke {
        moveTo(12f, 20f)
        verticalLineTo(11f)
      }
      stroke {
        moveTo(3f, 13f)
        horizontalLineTo(6f)
      }
      stroke {
        moveTo(18f, 13f)
        horizontalLineTo(21f)
      }
    }
  }

  val Smartphone: ImageVector by lazy {
    lucide("Smartphone") {
      stroke {
        moveTo(7f, 2f)
        horizontalLineTo(17f)
        arcTo(2f, 2f, 0f, false, true, 19f, 4f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 17f, 22f)
        horizontalLineTo(7f)
        arcTo(2f, 2f, 0f, false, true, 5f, 20f)
        verticalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 7f, 2f)
        close()
      }
      stroke {
        moveTo(12f, 18f)
        horizontalLineTo(12.01f)
      }
    }
  }

  val Zap: ImageVector by lazy {
    lucide("Zap") {
      stroke {
        moveTo(13f, 2f)
        lineTo(3f, 14f)
        horizontalLineTo(12f)
        lineTo(11f, 22f)
        lineTo(21f, 10f)
        horizontalLineTo(12f)
        close()
      }
    }
  }

  val Film: ImageVector by lazy {
    lucide("Film") {
      stroke {
        moveTo(4f, 2f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 4f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 20f, 22f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 20f)
        verticalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 4f, 2f)
        close()
      }
      stroke {
        moveTo(7f, 2f)
        verticalLineTo(22f)
      }
      stroke {
        moveTo(17f, 2f)
        verticalLineTo(22f)
      }
      stroke {
        moveTo(2f, 12f)
        horizontalLineTo(22f)
      }
    }
  }

  val Info: ImageVector by lazy {
    lucide("Info") {
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      stroke {
        moveTo(12f, 16f)
        verticalLineTo(12f)
      }
      stroke {
        moveTo(12f, 8f)
        horizontalLineTo(12.01f)
      }
    }
  }

  val AlertCircle: ImageVector by lazy {
    lucide("AlertCircle") {
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      stroke {
        moveTo(12f, 8f)
        verticalLineTo(12f)
      }
      stroke {
        moveTo(12f, 16f)
        horizontalLineTo(12.01f)
      }
    }
  }

  val Copy: ImageVector by lazy {
    lucide("Copy") {
      stroke {
        moveTo(10f, 8f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 10f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 20f, 22f)
        horizontalLineTo(10f)
        arcTo(2f, 2f, 0f, false, true, 8f, 20f)
        verticalLineTo(10f)
        arcTo(2f, 2f, 0f, false, true, 10f, 8f)
        close()
      }
      stroke {
        moveTo(4f, 16f)
        curveTo(2.9f, 16f, 2f, 15.1f, 2f, 14f)
        verticalLineTo(4f)
        curveTo(2f, 2.9f, 2.9f, 2f, 4f, 2f)
        horizontalLineTo(14f)
        curveTo(15.1f, 2f, 16f, 2.9f, 16f, 4f)
      }
    }
  }

  val LogOut: ImageVector by lazy {
    lucide("LogOut") {
      stroke {
        moveTo(9f, 21f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 19f)
        verticalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 5f, 3f)
        horizontalLineTo(9f)
      }
      stroke {
        moveTo(16f, 17f)
        lineTo(21f, 12f)
        lineTo(16f, 7f)
      }
      stroke {
        moveTo(21f, 12f)
        horizontalLineTo(9f)
      }
    }
  }

  val Mouse: ImageVector by lazy {
    lucide("Mouse") {
      stroke {
        moveTo(5f, 9f)
        arcTo(7f, 7f, 0f, false, true, 19f, 9f)
        verticalLineTo(15f)
        arcTo(7f, 7f, 0f, false, true, 5f, 15f)
        close()
      }
      stroke {
        moveTo(12f, 6f)
        verticalLineTo(10f)
      }
    }
  }

  val Home: ImageVector by lazy {
    lucide("Home") {
      stroke {
        moveTo(3f, 9f)
        lineTo(12f, 2f)
        lineTo(21f, 9f)
        verticalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 19f, 22f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 20f)
        close()
      }
      stroke {
        moveTo(9f, 22f)
        verticalLineTo(12f)
        horizontalLineTo(15f)
        verticalLineTo(22f)
      }
    }
  }

  val Mail: ImageVector by lazy {
    lucide("Mail") {
      stroke {
        moveTo(4f, 4f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 6f)
        verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 20f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 18f)
        verticalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 4f, 4f)
        close()
      }
      stroke {
        moveTo(22f, 6f)
        lineTo(12f, 13f)
        lineTo(2f, 6f)
      }
    }
  }

  val Key: ImageVector by lazy {
    lucide("Key") {
      stroke {
        moveTo(21f, 2f)
        lineTo(11.4f, 11.6f)
      }
      stroke {
        moveTo(16f, 7f)
        lineTo(19f, 10f)
      }
      stroke {
        moveTo(12f, 15f)
        arcTo(4.5f, 4.5f, 0f, true, true, 3f, 15f)
        arcTo(4.5f, 4.5f, 0f, true, true, 12f, 15f)
      }
    }
  }

  val Gamepad: ImageVector by lazy {
    lucide("Gamepad") {
      stroke {
        moveTo(6f, 11f)
        horizontalLineTo(10f)
      }
      stroke {
        moveTo(8f, 9f)
        verticalLineTo(13f)
      }
      stroke {
        moveTo(15f, 12f)
        horizontalLineTo(15.01f)
      }
      stroke {
        moveTo(18f, 10f)
        horizontalLineTo(18.01f)
      }
      stroke {
        moveTo(6f, 6f)
        horizontalLineTo(18f)
        arcTo(4f, 4f, 0f, false, true, 22f, 10f)
        verticalLineTo(14f)
        arcTo(4f, 4f, 0f, false, true, 18f, 18f)
        horizontalLineTo(6f)
        arcTo(4f, 4f, 0f, false, true, 2f, 14f)
        verticalLineTo(10f)
        arcTo(4f, 4f, 0f, false, true, 6f, 6f)
        close()
      }
    }
  }

  val Gauge: ImageVector by lazy {
    lucide("Gauge") {
      stroke {
        moveTo(12f, 14f)
        lineTo(16f, 10f)
      }
      stroke {
        moveTo(3.34f, 19f)
        arcTo(10f, 10f, 0f, true, true, 20.66f, 19f)
      }
    }
  }

  val AspectRatio: ImageVector by lazy {
    lucide("AspectRatio") {
      stroke {
        moveTo(4f, 5f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 7f)
        verticalLineTo(17f)
        arcTo(2f, 2f, 0f, false, true, 20f, 19f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 17f)
        verticalLineTo(7f)
        arcTo(2f, 2f, 0f, false, true, 4f, 5f)
        close()
      }
      stroke {
        moveTo(7f, 11f)
        verticalLineTo(9f)
        horizontalLineTo(10f)
      }
      stroke {
        moveTo(17f, 13f)
        verticalLineTo(15f)
        horizontalLineTo(14f)
      }
    }
  }

  val Palette: ImageVector by lazy {
    lucide("Palette") {
      stroke {
        moveTo(12f, 2f)
        arcTo(10f, 10f, 0f, true, false, 12f, 22f)
        arcTo(2f, 2f, 0f, false, false, 14f, 20f)
        verticalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 16f, 17f)
        horizontalLineTo(18f)
        arcTo(4f, 4f, 0f, false, false, 22f, 13f)
        arcTo(10f, 10f, 0f, false, false, 12f, 2f)
        close()
      }
      stroke {
        moveTo(8f, 10f)
        horizontalLineTo(8.01f)
      }
      stroke {
        moveTo(12f, 7f)
        horizontalLineTo(12.01f)
      }
      stroke {
        moveTo(16f, 10f)
        horizontalLineTo(16.01f)
      }
    }
  }

  val MoreVertical: ImageVector by lazy {
    lucide("MoreVertical") {
      stroke {
        moveTo(12f, 6f)
        horizontalLineTo(12.01f)
      }
      stroke {
        moveTo(12f, 12f)
        horizontalLineTo(12.01f)
      }
      stroke {
        moveTo(12f, 18f)
        horizontalLineTo(12.01f)
      }
    }
  }

  val Football: ImageVector by lazy {
    lucide("Football") {
      // Outer ball circle (cx=12, cy=12, r=10)
      stroke {
        moveTo(22f, 12f)
        arcTo(10f, 10f, 0f, true, true, 2f, 12f)
        arcTo(10f, 10f, 0f, true, true, 22f, 12f)
      }
      // Center pentagon
      stroke {
        moveTo(12f, 7.6f)
        lineTo(15.8f, 10.4f)
        lineTo(14.3f, 14.9f)
        lineTo(9.7f, 14.9f)
        lineTo(8.2f, 10.4f)
        close()
      }
      // Seam spokes from pentagon vertices toward perimeter
      stroke {
        moveTo(12f, 7.6f)
        lineTo(12f, 2.2f)
      }
      stroke {
        moveTo(15.8f, 10.4f)
        lineTo(21.2f, 8.6f)
      }
      stroke {
        moveTo(14.3f, 14.9f)
        lineTo(17.7f, 20.1f)
      }
      stroke {
        moveTo(9.7f, 14.9f)
        lineTo(6.3f, 20.1f)
      }
      stroke {
        moveTo(8.2f, 10.4f)
        lineTo(2.8f, 8.6f)
      }
    }
  }

  val History: ImageVector by lazy {
    lucide("History") {
      stroke {
        moveTo(3f, 12f)
        arcTo(9f, 9f, 0f, true, true, 6f, 19.3f)
      }
      stroke {
        moveTo(3f, 22f)
        verticalLineTo(16f)
        horizontalLineTo(9f)
      }
      stroke {
        moveTo(12f, 7f)
        verticalLineTo(12f)
        lineTo(15f, 15f)
      }
    }
  }

  val VolumeUp: ImageVector get() = VolumeOn
  val VolumeMute: ImageVector get() = VolumeOff
  val CheckCircle: ImageVector get() = Trakt
}

