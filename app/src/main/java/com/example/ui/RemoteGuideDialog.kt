package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp

@Composable
fun RemoteGuideDialog(
  onDismiss: () -> Unit
) {
  val okButtonFocusRequester = remember { FocusRequester() }

  AppBottomSheetContainer(
    title = "دليل الريموت",
    subtitle = "اختصارات التحكم السريع",
    initialFocusRequester = okButtonFocusRequester,
    onDismiss = onDismiss,
    testTag = "remote_guide_sheet"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 420.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
      AppListRow(
        icon = AppIcons.Gamepad,
        title = "التنقل / الماوس",
        subtitle = "تنقل بين القوائم أو حرّك مؤشر الماوس",
        badgeText = "الأسهم"
      )
      AppListRow(
        icon = AppIcons.Check,
        title = "الاختيار والنقر",
        subtitle = "فتح العنصر المحدد أو النقر بالماوس",
        badgeText = "OK"
      )
      AppListRow(
        icon = AppIcons.Sliders,
        title = "شريط الأدوات",
        subtitle = "إظهار أو إخفاء الشريط العلوي",
        badgeText = "Menu"
      )
      AppListRow(
        icon = AppIcons.ArrowRight,
        title = "الرجوع",
        subtitle = "رجوع للخلف أو الخروج من ملء الشاشة",
        badgeText = "Back"
      )
      AppListRow(
        icon = AppIcons.Play,
        title = "تشغيل وإيقاف",
        subtitle = "تحكم مباشر بمشغل الفيديو",
        badgeText = "Play / Pause"
      )
      AppListRow(
        icon = AppIcons.Mouse,
        title = "اختصارات سريعة",
        subtitle = "الأصفر للماوس والأزرق لملء الشاشة",
        badgeText = "أصفر / أزرق"
      )
      AppListRow(
        icon = AppIcons.Settings,
        title = "إعدادات المشغل",
        subtitle = "الجودة والترجمة والسرعة والأبعاد",
        badgeText = "الإعدادات",
        showDivider = false
      )
    }

    Spacer(modifier = Modifier.height(12.dp))

    AppPrimaryButton(
      text = "حسناً",
      onClick = onDismiss,
      modifier = Modifier
        .fillMaxWidth()
        .focusRequester(okButtonFocusRequester),
      testTag = "close_guide_dialog"
    )
  }
}
