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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
  detectedHeights: List<Int> = emptyList(),
  onSelectQuality: (qualityId: String, qualityLabel: String) -> Unit,
  onDismiss: () -> Unit
) {
  var selectedId by remember(currentQuality) {
    mutableStateOf(TvPreferencesRepository.normalizeQualityId(currentQuality))
  }

  val options = remember(detectedHeights) {
    val heightsToRender = if (detectedHeights.isNotEmpty()) {
      detectedHeights.filter { it > 0 }.distinct().sortedDescending()
    } else {
      listOf(1080, 720, 480, 360, 240)
    }
    buildList {
      add(
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_AUTO,
          title = "تلقائي",
          subtitle = "حسب سرعة الإنترنت",
          badge = "Auto",
          icon = AppIcons.Sliders,
          color = AppColors.Accent
        )
      )
      for (h in heightsToRender) {
        val (titleText, subtitleText, badgeText) = when {
          h >= 1080 -> Triple("${h}p فائقة", "أعلى وضوح", "FHD")
          h >= 720 -> Triple("${h}p عالية", "وضوح وسرعة متوازنة", "HD")
          h >= 480 -> Triple("${h}p متوسطة", "تشغيل سلس بدون تقطيع", "SD")
          h >= 360 -> Triple("${h}p موفرة", "استهلاك بيانات قليل", "${h}p")
          else -> Triple("${h}p اقتصادية", "للشبكات الضعيفة", "${h}p")
        }
        val iconVec = if (h >= 480) AppIcons.Gauge else AppIcons.Zap
        add(
          VideoQualityOption(
            id = h.toString(),
            title = titleText,
            subtitle = subtitleText,
            badge = badgeText,
            icon = iconVec,
            color = AppColors.Accent
          )
        )
      }
      add(
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_LOWEST,
          title = "توفير الباقة",
          subtitle = "أقل دقة متاحة (240p - 480p)",
          badge = "توفير",
          icon = AppIcons.Zap,
          color = AppColors.Accent
        )
      )
    }
  }

  val selectedOptionFocusRequester = remember { FocusRequester() }
  val firstFallbackOptionFocusRequester = remember { FocusRequester() }
  val hasMatchingOption = remember(options, selectedId) { options.any { it.id == selectedId } }

  AppBottomSheetContainer(
    title = "جودة الفيديو",
    subtitle = "اختر الجودة المناسبة للعرض",
    initialFocusRequester = if (hasMatchingOption) selectedOptionFocusRequester else firstFallbackOptionFocusRequester,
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
          modifier = Modifier
            .then(if (isSelected) Modifier.focusRequester(selectedOptionFocusRequester) else Modifier)
            .then(if (idx == 0 && !isSelected) Modifier.focusRequester(firstFallbackOptionFocusRequester) else Modifier),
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
