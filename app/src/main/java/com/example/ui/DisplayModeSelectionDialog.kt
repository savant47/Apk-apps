package com.example.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.example.data.AppDisplayMode
import com.example.ui.theme.AppColors

@Composable
fun DisplayModeSelectionDialog(
  currentMode: AppDisplayMode,
  onModeSelected: (AppDisplayMode) -> Unit,
  onDismiss: () -> Unit
) {
  var selected by remember(currentMode) { mutableStateOf(currentMode) }
  val mobileFocusRequester = remember { FocusRequester() }
  val tvFocusRequester = remember { FocusRequester() }

  AppBottomSheetContainer(
    title = "وضع العرض",
    subtitle = "اختر طريقة العرض المناسبة لجهازك",
    initialFocusRequester = if (selected == AppDisplayMode.TV) tvFocusRequester else mobileFocusRequester,
    onDismiss = onDismiss,
    testTag = "display_mode_sheet"
  ) {
    AppListRow(
      icon = AppIcons.Smartphone,
      title = "الهاتف المحمول",
      subtitle = "واجهة رأسية مريحة للمس",
      badgeText = if (currentMode == AppDisplayMode.MOBILE) "الحالي" else null,
      isActive = selected == AppDisplayMode.MOBILE,
      trailingContent = if (selected == AppDisplayMode.MOBILE) {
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
        selected = AppDisplayMode.MOBILE
        onModeSelected(AppDisplayMode.MOBILE)
        onDismiss()
      },
      modifier = Modifier.focusRequester(mobileFocusRequester),
      testTag = "display_mode_mobile"
    )

    AppListRow(
      icon = AppIcons.Tv,
      title = "الشاشة والتابلت",
      subtitle = "واجهة عريضة ومناسبة للريموت",
      badgeText = if (currentMode == AppDisplayMode.TV) "الحالي" else null,
      isActive = selected == AppDisplayMode.TV,
      showDivider = false,
      trailingContent = if (selected == AppDisplayMode.TV) {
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
        selected = AppDisplayMode.TV
        onModeSelected(AppDisplayMode.TV)
        onDismiss()
      },
      modifier = Modifier.focusRequester(tvFocusRequester),
      testTag = "display_mode_tv"
    )

    Spacer(modifier = Modifier.height(12.dp))

    AppPrimaryButton(
      text = "تشغيل ${selected.arabicTitle}",
      onClick = {
        onModeSelected(selected)
        onDismiss()
      },
      modifier = Modifier.fillMaxWidth(),
      testTag = "confirm_display_mode_btn"
    )
  }
}
