package com.example.cast

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.AppCardContainer
import com.example.ui.AppGroupLabel
import com.example.ui.AppIcons
import com.example.ui.AppListRow
import com.example.ui.AppOutlineButton
import com.example.ui.AppPrimaryButton
import com.example.ui.SafeToast
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Modular Settings section for GMS-free Email-Account-Bound Wi-Fi Cast & TV Receiver Mode.
 * Allows non-GMS Chinese TV boxes (which may report as tablets/phones) to enable Receiver Mode
 * and view their device name, active email account, and local Wi-Fi IP clearly.
 */
@Composable
fun CastSettingsSection(
  hasAuthAccount: Boolean,
  onOpenAccountDialog: () -> Unit,
  onOpenCastSheet: () -> Unit
) {
  val context = LocalContext.current
  val castManager = remember(context) { CastSessionManager.getInstance(context.applicationContext) }
  val activeEmail by castManager.activeEmailFlow.collectAsState()
  val receiverEnabled by castManager.prefs.receiverEnabledFlow.collectAsState()
  val deviceName by castManager.prefs.deviceNameFlow.collectAsState()
  val isReceiverRunning by castManager.isReceiverRunningFlow.collectAsState()
  val receiverError by castManager.receiverErrorFlow.collectAsState()
  val connectedDevice by castManager.connectedDeviceFlow.collectAsState()

  val localIp = remember(receiverEnabled, isReceiverRunning) {
    CastAccountIdentity.getLocalWifiIp(context.applicationContext)
  }
  var showEmailEditor by remember { mutableStateOf(false) }
  var emailDraft by remember(activeEmail) { mutableStateOf(activeEmail) }

  val statusSubtitle = when {
    !receiverEnabled -> "معطّل (فعّله على الشاشة أو TV Box للاستقبال)"
    activeEmail.isBlank() -> "بانتظار تسجيل الإيميل لتفعيل الاستقبال"
    isReceiverRunning && localIp.isNotBlank() -> "يعمل الآن • $localIp:${CastProtocol.HTTP_SERVER_PORT}".toWesternDigits()
    isReceiverRunning -> "يعمل الآن على المنفذ ${CastProtocol.HTTP_SERVER_PORT}".toWesternDigits()
    !receiverError.isNullOrBlank() -> "تعذر التشغيل: $receiverError"
    else -> "متوقف"
  }

  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    AppGroupLabel(
      text = "البث والريموت عبر الواي فاي (بدون Google)",
      modifier = Modifier.padding(horizontal = 4.dp)
    )
    AppCardContainer {
      AppListRow(
        icon = AppIcons.Mail,
        iconTint = if (activeEmail.isNotBlank()) AppColors.Success else AppColors.TextSecondary,
        title = "حسابي / ربط الأجهزة بالإيميل",
        subtitle = if (activeEmail.isNotBlank()) {
          "مرتبط: ${CastAccountIdentity.maskEmail(activeEmail)}"
        } else {
          "اضغط لإدخال إيميلك لربط الهاتف بالشاشة تلقائياً"
        },
        badgeText = if (activeEmail.isNotBlank()) "مربوط" else "غير مربوط",
        onClick = {
          if (hasAuthAccount) {
            onOpenAccountDialog()
          } else {
            showEmailEditor = !showEmailEditor
          }
        },
        testTag = "settings_row_cast_email"
      )

      if (showEmailEditor && !hasAuthAccount) {
        val fieldColors = OutlinedTextFieldDefaults.colors(
          focusedTextColor = AppColors.TextPrimary,
          unfocusedTextColor = AppColors.TextPrimary,
          focusedBorderColor = AppColors.Accent,
          unfocusedBorderColor = AppColors.Border,
          focusedLabelColor = AppColors.Accent,
          unfocusedLabelColor = AppColors.TextSecondary,
          cursorColor = AppColors.Accent,
          focusedContainerColor = AppColors.Background,
          unfocusedContainerColor = AppColors.Background
        )
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          OutlinedTextField(
            value = emailDraft,
            onValueChange = { emailDraft = it },
            label = { Text("البريد الإلكتروني (نفس الإيميل على الشاشة)", fontSize = 12.5.sp) },
            placeholder = { Text("example@gmail.com", fontSize = 13.sp) },
            singleLine = true,
            textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 14.sp),
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Email,
              imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
              onDone = {
                if (castManager.setStandaloneLinkEmail(emailDraft)) {
                  showEmailEditor = false
                  SafeToast.show(context, "تم حفظ إيميل ربط الأجهزة")
                } else {
                  SafeToast.show(context, "يرجى إدخال بريد إلكتروني صحيح")
                }
              }
            ),
            colors = fieldColors,
            shape = AppRadius.ButtonShape,
            modifier = Modifier.fillMaxWidth()
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppPrimaryButton(
              text = "حفظ الإيميل",
              icon = AppIcons.Check,
              onClick = {
                if (castManager.setStandaloneLinkEmail(emailDraft)) {
                  showEmailEditor = false
                  SafeToast.show(context, "تم حفظ إيميل ربط الأجهزة")
                } else {
                  SafeToast.show(context, "يرجى إدخال بريد إلكتروني صحيح")
                }
              },
              modifier = Modifier.weight(1f)
            )
            if (activeEmail.isNotBlank()) {
              AppOutlineButton(
                text = "إزالة",
                borderColor = AppColors.Danger,
                contentColor = AppColors.Danger,
                onClick = {
                  castManager.clearStandaloneLinkEmail()
                  emailDraft = ""
                  showEmailEditor = false
                }
              )
            }
          }
        }
      }

      AppListRow(
        icon = AppIcons.Tv,
        iconTint = if (isReceiverRunning) AppColors.Success else AppColors.TextSecondary,
        title = "استقبال التشغيل والتحكم (وضع الشاشة)",
        subtitle = statusSubtitle,
        checked = receiverEnabled,
        onCheckedChange = { enabled ->
          castManager.setReceiverEnabled(enabled)
          if (enabled && activeEmail.isBlank()) {
            SafeToast.show(context, "أدخل إيميلك بالأعلى لبدء استقبال البث")
          }
        },
        testTag = "settings_row_cast_receiver"
      )

      AppListRow(
        icon = CastIcons.Wifi,
        title = "اسم الجهاز وعنوان IP",
        subtitle = if (localIp.isNotBlank()) {
          "$deviceName • $localIp".toWesternDigits()
        } else {
          "$deviceName • غير متصل بواي فاي".toWesternDigits()
        },
        onClick = onOpenCastSheet,
        testTag = "settings_row_cast_device_info"
      )

      AppListRow(
        icon = CastIcons.Cast,
        iconTint = if (connectedDevice != null) AppColors.Success else AppColors.Accent,
        title = "البحث عن شاشة / ريموت الشاشة",
        subtitle = if (connectedDevice != null) {
          "متصل بـ ${connectedDevice?.deviceName}"
        } else {
          "اكتشاف تلقائي عبر الواي فاي والتحكم بالريموت"
        },
        showDivider = false,
        onClick = onOpenCastSheet,
        testTag = "settings_row_open_cast_sheet"
      )
    }
  }
}
