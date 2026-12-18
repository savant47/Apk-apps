package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TvPreferencesRepository
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import kotlinx.coroutines.delay

@Composable
fun AdminPasswordDialog(
  title: String = "كلمة مرور المسؤول",
  subtitle: String = "أدخل كلمة مرور المسؤول للمتابعة",
  onVerified: () -> Unit,
  onDismiss: () -> Unit
) {
  var passwordInput by remember { mutableStateOf("") }
  var passwordVisible by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }
  val inputFocusRequester = remember { FocusRequester() }

  LaunchedEffect(Unit) {
    delay(100L)
    try {
      inputFocusRequester.requestFocus()
    } catch (_: Throwable) {}
  }

  fun submitPassword() {
    if (TvPreferencesRepository.verifyAdminPassword(passwordInput)) {
      errorText = null
      onVerified()
    } else {
      errorText = "كلمة المرور غير صحيحة"
    }
  }

  AppBottomSheetContainer(
    title = title,
    subtitle = subtitle,
    initialFocusRequester = inputFocusRequester,
    onDismiss = onDismiss,
    testTag = "admin_password_dialog"
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      OutlinedTextField(
        value = passwordInput,
        onValueChange = {
          passwordInput = it
          if (errorText != null) errorText = null
        },
        label = { Text("كلمة المرور", fontSize = 13.sp) },
        singleLine = true,
        isError = errorText != null,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
          AppIconButton(
            icon = if (passwordVisible) AppIcons.EyeOff else AppIcons.Eye,
            contentDescription = if (passwordVisible) "إخفاء كلمة المرور" else "إظهار كلمة المرور",
            onClick = { passwordVisible = !passwordVisible },
            testTag = "btn_toggle_admin_pw_visibility"
          )
        },
        keyboardOptions = KeyboardOptions(
          keyboardType = KeyboardType.Password,
          imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(
          onDone = { submitPassword() }
        ),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = AppColors.Accent,
          unfocusedBorderColor = AppColors.Border,
          errorBorderColor = AppColors.Danger,
          focusedTextColor = AppColors.TextPrimary,
          unfocusedTextColor = AppColors.TextPrimary,
          focusedContainerColor = AppColors.Background,
          unfocusedContainerColor = AppColors.Background,
          focusedLabelColor = AppColors.Accent,
          unfocusedLabelColor = AppColors.TextSecondary,
          cursorColor = AppColors.Accent
        ),
        shape = AppRadius.ButtonShape,
        modifier = Modifier
          .fillMaxWidth()
          .focusRequester(inputFocusRequester)
          .testTag("input_admin_password")
      )

      if (errorText != null) {
        Text(
          text = errorText.orEmpty(),
          color = AppColors.Danger,
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
          textAlign = TextAlign.Start,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("txt_admin_password_error")
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        AppOutlineButton(
          text = "إلغاء",
          onClick = onDismiss,
          modifier = Modifier.weight(1f),
          testTag = "btn_admin_password_cancel"
        )
        AppPrimaryButton(
          text = "تأكيد الدخول",
          icon = AppIcons.Lock,
          onClick = { submitPassword() },
          modifier = Modifier.weight(1.3f),
          testTag = "btn_admin_password_confirm"
        )
      }
    }
  }
}
