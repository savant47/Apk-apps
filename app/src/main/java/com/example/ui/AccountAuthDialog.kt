package com.example.ui

import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.db.AccountAuthRepository
import com.example.data.db.AuthActionResult
import com.example.data.db.UserAccountEntity
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.launch

/**
 * Prevents Android 7.1.2 (SDK 25, e.g. Amlogic BeoutQ Free-TV-v2) fatal crash:
 * `java.lang.IllegalStateException: Already in the pool!` inside `AccessibilityEvent.recycle()`
 * when toggling password visibility (`VisualTransformation`) or typing in Compose dialogs.
 */
fun installAndroid7AccessibilityCrashShield(targetView: View?) {
  if (targetView == null || Build.VERSION.SDK_INT > Build.VERSION_CODES.N_MR1) return
  val safeDelegate = object : View.AccessibilityDelegate() {
    override fun onRequestSendAccessibilityEvent(
      host: ViewGroup,
      child: View,
      event: AccessibilityEvent
    ): Boolean {
      return false
    }

    override fun sendAccessibilityEvent(host: View, eventType: Int) {
      // No-op on SDK <= 25 to prevent double AccessibilityEvent.recycle() in Amlogic ROM
    }

    override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
      // No-op on SDK <= 25
    }
  }
  try {
    var curr: View? = targetView
    while (curr != null) {
      curr.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
      curr.accessibilityDelegate = safeDelegate
      curr = curr.parent as? View
    }
    targetView.rootView?.let { root ->
      root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
      root.accessibilityDelegate = safeDelegate
    }
  } catch (_: Throwable) {}
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AccountAuthDialog(
  accountRepository: AccountAuthRepository,
  onAccountAuthenticated: (UserAccountEntity) -> Unit,
  onAccountLoggedOut: () -> Unit,
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val currentAccount by accountRepository.currentAccountFlow.collectAsState()
  val allAccounts by accountRepository.allAccountsFlow.collectAsState(initial = emptyList())

  var isRegisterMode by remember { mutableStateOf(false) }
  var isForgotPasswordMode by remember { mutableStateOf(false) }
  var emailInput by remember { mutableStateOf("") }
  var passwordInput by remember { mutableStateOf("") }
  var confirmPasswordInput by remember { mutableStateOf("") }
  var displayNameInput by remember { mutableStateOf("") }
  var showPassword by remember { mutableStateOf(false) }
  var errorMessage by remember { mutableStateOf<String?>(null) }
  var isSubmitting by remember { mutableStateOf(false) }
  var menuAccount by remember { mutableStateOf<UserAccountEntity?>(null) }

  val screenView = LocalView.current
  LaunchedEffect(screenView, showPassword, isForgotPasswordMode, isRegisterMode) {
    installAndroid7AccessibilityCrashShield(screenView)
  }

  BackHandler(onBack = {
    if (menuAccount != null) {
      menuAccount = null
    } else {
      onDismiss()
    }
  })

  fun submitForm() {
    if (isSubmitting) return
    errorMessage = null
    isSubmitting = true
    scope.launch {
      try {
        val result = when {
          isForgotPasswordMode -> {
            accountRepository.resetAccountPassword(
              rawEmail = emailInput,
              newPassword = passwordInput,
              confirmPassword = confirmPasswordInput
            )
          }
          isRegisterMode -> {
            accountRepository.registerAccount(
              rawEmail = emailInput,
              password = passwordInput,
              confirmPassword = confirmPasswordInput,
              rawDisplayName = displayNameInput
            )
          }
          else -> {
            accountRepository.loginAccount(
              rawEmail = emailInput,
              password = passwordInput
            )
          }
        }
        when (result) {
          is AuthActionResult.Success -> {
            passwordInput = ""
            confirmPasswordInput = ""
            onAccountAuthenticated(result.account)
            SafeToast.show(
              context,
              when {
                isForgotPasswordMode -> "تم تغيير كلمة المرور وتسجيل الدخول بنجاح"
                isRegisterMode -> "تم إنشاء الحساب وتسجيل الدخول"
                else -> "مرحباً ${result.account.displayName}"
              }
            )
            isForgotPasswordMode = false
            onDismiss()
          }
          is AuthActionResult.Error -> {
            errorMessage = result.message
          }
        }
      } finally {
        isSubmitting = false
      }
    }
  }

  val fieldColors = OutlinedTextFieldDefaults.colors(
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
  )

  // Avoid duplicating the active account in the saved-accounts list below
  val otherSavedAccounts = remember(allAccounts, currentAccount) {
    val activeId = currentAccount?.id
    if (activeId == null) allAccounts else allAccounts.filter { it.id != activeId }
  }

  val backFocusRequester = remember { FocusRequester() }
  val emailInputFocusRequester = remember { FocusRequester() }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = emailInputFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      isTrapActive = menuAccount == null,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("account_auth_dialog")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "الحسابات",
          subtitle = "تسجيل دخول محلي بالبريد وكلمة المرور",
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "account_header"
        )

        Column(
          modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
          // Active Account Card (shown once)
          val active = currentAccount
          if (active != null) {
            val activeCardInteraction = remember { MutableInteractionSource() }
            val isActiveCardFocused by activeCardInteraction.collectIsFocusedAsState()
            AppCardContainer(
              borderColor = if (isActiveCardFocused) AppColors.AccentFocus else AppColors.Accent,
              backgroundColor = if (isActiveCardFocused) AppColors.SurfaceAlt else AppColors.Surface,
              modifier = Modifier
                .clip(AppRadius.CardShape)
                .combinedClickable(
                  interactionSource = activeCardInteraction,
                  indication = null,
                  onClick = {},
                  onLongClick = { menuAccount = active }
                )
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                Icon(
                  imageVector = AppIcons.User,
                  contentDescription = null,
                  tint = AppColors.Accent,
                  modifier = Modifier.size(22.dp)
                )
                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    Text(
                      text = active.displayName,
                      color = AppColors.TextPrimary,
                      fontSize = 16.sp,
                      fontWeight = FontWeight.Bold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                      color = AppColors.SurfaceAlt,
                      shape = AppRadius.ChipShape,
                      border = BorderStroke(1.dp, AppColors.Success)
                    ) {
                      Text(
                        text = "نشط",
                        color = AppColors.Success,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                      )
                    }
                  }
                  Text(
                    text = active.email,
                    color = AppColors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                  if (active.traktUsername.isNotBlank()) {
                    Text(
                      text = "Trakt: @${active.traktUsername}",
                      color = AppColors.Accent,
                      fontSize = 12.5.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  }
                }

                AppOutlineButton(
                  text = "خروج",
                  icon = AppIcons.LogOut,
                  borderColor = AppColors.Danger,
                  contentColor = AppColors.Danger,
                  onClick = {
                    accountRepository.logout()
                    onAccountLoggedOut()
                    SafeToast.show(context, "تم تسجيل الخروج")
                  },
                  testTag = "btn_account_logout"
                )
              }
            }
          }

          // Login / New Account Segmented Switch + Form
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
              AppSegmentedSwitch(
                options = listOf("تسجيل الدخول", "حساب جديد"),
                selectedIndex = if (isRegisterMode) 1 else 0,
                onSelect = { index ->
                  isRegisterMode = index == 1
                  isForgotPasswordMode = false
                  errorMessage = null
                },
                testTagPrefix = "tab_account"
              )

              if (isRegisterMode) {
                OutlinedTextField(
                  value = displayNameInput,
                  onValueChange = { displayNameInput = it },
                  label = { Text("الاسم (اختياري)", fontSize = 13.sp) },
                  leadingIcon = {
                    Icon(AppIcons.User, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                  },
                  singleLine = true,
                  colors = fieldColors,
                  shape = AppRadius.ButtonShape,
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_account_name")
                )
              }

              OutlinedTextField(
                value = emailInput,
                onValueChange = {
                  emailInput = it
                  errorMessage = null
                },
                label = { Text("البريد الإلكتروني", fontSize = 13.sp) },
                leadingIcon = {
                  Icon(AppIcons.Mail, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Email,
                  imeAction = ImeAction.Next
                ),
                colors = fieldColors,
                shape = AppRadius.ButtonShape,
                modifier = Modifier
                  .fillMaxWidth()
                  .focusRequester(emailInputFocusRequester)
                  .testTag("input_account_email")
              )

              // Keyed by showPassword so Android 7.1.2 (SDK 25) cleanly recreates the input node
              // instead of firing in-place VisualTransformation accessibility events.
              key(showPassword) {
                  OutlinedTextField(
                    value = passwordInput,
                    onValueChange = {
                      passwordInput = it
                      errorMessage = null
                    },
                    label = {
                      Text(
                        text = if (isForgotPasswordMode) "كلمة المرور الجديدة" else "كلمة المرور",
                        fontSize = 13.sp
                      )
                    },
                    leadingIcon = {
                      Icon(AppIcons.Lock, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                      AppIconButton(
                        icon = if (showPassword) AppIcons.EyeOff else AppIcons.Eye,
                        contentDescription = if (showPassword) "إخفاء كلمة المرور" else "إظهار كلمة المرور",
                        onClick = {
                          installAndroid7AccessibilityCrashShield(screenView)
                          showPassword = !showPassword
                        }
                      )
                    },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                      keyboardType = KeyboardType.Password,
                      imeAction = if (isRegisterMode || isForgotPasswordMode) ImeAction.Next else ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                      onDone = { if (!isRegisterMode && !isForgotPasswordMode) submitForm() }
                    ),
                    colors = fieldColors,
                    shape = AppRadius.ButtonShape,
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("input_account_password")
                  )
                }

              if (isRegisterMode || isForgotPasswordMode) {
                key(showPassword) {
                  OutlinedTextField(
                    value = confirmPasswordInput,
                    onValueChange = {
                      confirmPasswordInput = it
                      errorMessage = null
                    },
                    label = { Text("تأكيد كلمة المرور", fontSize = 13.sp) },
                    leadingIcon = {
                      Icon(AppIcons.Lock, contentDescription = null, tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
                    },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                      keyboardType = KeyboardType.Password,
                      imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitForm() }),
                    colors = fieldColors,
                    shape = AppRadius.ButtonShape,
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("input_account_confirm_password")
                  )
                }
              }

              if (!isRegisterMode) {
                AppOutlineButton(
                  text = if (isForgotPasswordMode) "العودة إلى تسجيل الدخول" else "نسيت كلمة المرور؟",
                  borderColor = if (isForgotPasswordMode) AppColors.Accent else AppColors.Border,
                  contentColor = if (isForgotPasswordMode) AppColors.Accent else AppColors.TextSecondary,
                  onClick = {
                    isForgotPasswordMode = !isForgotPasswordMode
                    errorMessage = null
                    if (emailInput.isBlank() && allAccounts.isNotEmpty()) {
                      emailInput = allAccounts.first().email
                    }
                  },
                  modifier = Modifier.fillMaxWidth(),
                  testTag = "btn_account_forgot_password"
                )
              }

              if (!errorMessage.isNullOrBlank()) {
                Surface(
                  color = AppColors.SurfaceAlt,
                  shape = AppRadius.ButtonShape,
                  border = BorderStroke(1.dp, AppColors.Danger),
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("account_auth_error_banner")
                ) {
                  Text(
                    text = errorMessage.orEmpty(),
                    color = AppColors.Danger,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                  )
                }
              }

              if (isSubmitting) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                  contentAlignment = Alignment.Center
                ) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(24.dp)
                  )
                }
              } else {
                AppPrimaryButton(
                  text = when {
                    isForgotPasswordMode -> "حفظ كلمة المرور الجديدة والدخول"
                    isRegisterMode -> "إنشاء الحساب والدخول"
                    else -> "دخول"
                  },
                  onClick = { submitForm() },
                  modifier = Modifier.fillMaxWidth(),
                  testTag = "btn_account_submit"
                )
              }
            }
          }

          // Saved Accounts List (non-active accounts only, swipe or long-press to delete)
          if (otherSavedAccounts.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              AppGroupLabel(
                text = "حسابات محفوظة (${otherSavedAccounts.size}) — اسحب أو اضغط مطولاً للحذف".toWesternDigits(),
                modifier = Modifier.padding(horizontal = 4.dp)
              )
              AppCardContainer {
                otherSavedAccounts.forEachIndexed { idx, acc ->
                  val dismissState = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                      if (value == SwipeToDismissBoxValue.EndToStart || value == SwipeToDismissBoxValue.StartToEnd) {
                        scope.launch {
                          accountRepository.deleteAccount(acc.id)
                          if (currentAccount?.id == acc.id) onAccountLoggedOut()
                        }
                        true
                      } else {
                        false
                      }
                    }
                  )
                  SwipeToDismissBox(
                    state = dismissState,
                    backgroundContent = {
                      Box(
                        modifier = Modifier
                          .fillMaxSize()
                          .background(AppColors.Danger)
                          .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterEnd
                      ) {
                        Icon(
                          imageVector = AppIcons.Trash,
                          contentDescription = "حذف الحساب",
                          tint = AppColors.TextPrimary,
                          modifier = Modifier.size(20.dp)
                        )
                      }
                    }
                  ) {
                    Box(modifier = Modifier.background(AppColors.Surface)) {
                      AppListRow(
                        icon = AppIcons.User,
                        title = acc.displayName,
                        subtitle = acc.email,
                        showDivider = idx < otherSavedAccounts.lastIndex,
                        onClick = {
                          emailInput = acc.email
                          isRegisterMode = false
                          isForgotPasswordMode = false
                          errorMessage = null
                        },
                        onLongClick = { menuAccount = acc },
                        testTag = "saved_account_row_${acc.id}"
                      )
                    }
                  }
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(12.dp))
        }
      }

      // Long-press menu for saved/active account actions (delete / autofill)
      menuAccount?.let { target ->
        val isCurrent = currentAccount?.id == target.id
        val actions = buildList {
          if (!isCurrent) {
            add(
              AppMenuAction(
                label = "اختيار البريد لتسجيل الدخول",
                icon = AppIcons.Mail,
                onClick = {
                  emailInput = target.email
                  isRegisterMode = false
                  isForgotPasswordMode = false
                  errorMessage = null
                }
              )
            )
          }
          add(
            AppMenuAction(
              label = "حذف الحساب",
              icon = AppIcons.Trash,
              isDestructive = true,
              onClick = {
                scope.launch {
                  accountRepository.deleteAccount(target.id)
                  if (isCurrent) onAccountLoggedOut()
                }
              }
            )
          )
        }
        AppLongPressMenuSheet(
          title = target.displayName,
          subtitle = target.email,
          actions = actions,
          onDismiss = { menuAccount = null }
        )
      }
    }
  }
}
