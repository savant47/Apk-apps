package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.data.TvPreferencesRepository
import com.example.ui.theme.AppColors

data class VideoQualityOption(
  val id: String,
  val title: String,
  val subtitle: String,
  val badge: String,
  val icon: ImageVector,
  val color: Color
)

@Composable
fun VideoQualityDialog(
  currentQuality: String = TvPreferencesRepository.QUALITY_LOWEST,
  onSelectQuality: (qualityId: String, qualityLabel: String) -> Unit,
  onDismiss: () -> Unit
) {
  var selectedId by remember(currentQuality) {
    mutableStateOf(TvPreferencesRepository.normalizeQualityId(currentQuality))
  }

  val options = remember {
    listOf(
      VideoQualityOption(
        id = TvPreferencesRepository.QUALITY_LOWEST,
        title = "توفير الباقة",
        subtitle = "أقل دقة متاحة (240p - 480p)",
        badge = "توفير",
        icon = AppIcons.Zap,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = TvPreferencesRepository.QUALITY_AUTO,
        title = "تلقائي",
        subtitle = "حسب سرعة الإنترنت",
        badge = "Auto",
        icon = AppIcons.Sliders,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = "1080",
        title = "1080p فائقة",
        subtitle = "أعلى وضوح",
        badge = "FHD",
        icon = AppIcons.Gauge,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = "720",
        title = "720p عالية",
        subtitle = "وضوح وسرعة متوازنة",
        badge = "HD",
        icon = AppIcons.Gauge,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = "480",
        title = "480p متوسطة",
        subtitle = "تشغيل سلس بدون تقطيع",
        badge = "SD",
        icon = AppIcons.Gauge,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = "360",
        title = "360p موفرة",
        subtitle = "استهلاك بيانات قليل",
        badge = "360p",
        icon = AppIcons.Zap,
        color = AppColors.Accent
      ),
      VideoQualityOption(
        id = "240",
        title = "240p اقتصادية",
        subtitle = "للشبكات الضعيفة",
        badge = "240p",
        icon = AppIcons.Zap,
        color = AppColors.Accent
      )
    )
  }

  AppBottomSheetContainer(
    title = "جودة الفيديو",
    subtitle = "اختر الجودة المناسبة للعرض",
    onDismiss = onDismiss,
    testTag = "quality_picker_sheet"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 420.dp)
        .verticalScroll(rememberScrollState())
    ) {
      options.forEachIndexed { idx, opt ->
        val isSelected = selectedId == opt.id
        AppListRow(
          icon = opt.icon,
          title = opt.title,
          subtitle = opt.subtitle,
          badgeText = opt.badge,
          isActive = isSelected,
          showDivider = idx < options.lastIndex,
          trailingContent = if (isSelected) {
            {
              Icon(
                imageVector = AppIcons.Check,
                contentDescription = "محدد",
                tint = AppColors.Accent,
                modifier = Modifier.size(18.dp)
              )
            }
          } else null,
          onClick = {
            selectedId = opt.id
            onSelectQuality(opt.id, opt.title)
          },
          testTag = "quality_option_${opt.id}"
        )
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    AppOutlineButton(
      text = "إغلاق",
      onClick = onDismiss,
      modifier = Modifier.fillMaxWidth(),
      testTag = "btn_close_quality_dialog"
    )
  }
}
