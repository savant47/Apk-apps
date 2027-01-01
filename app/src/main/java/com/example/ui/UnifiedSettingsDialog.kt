package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDisplayMode
import com.example.data.TraktSyncService
import com.example.data.TvPreferencesRepository
import com.example.model.ControlMode
import com.example.model.SportsSourceRole
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

@Composable
fun UnifiedSettingsDialog(
  repository: TvPreferencesRepository,
  displayMode: AppDisplayMode,
  controlMode: ControlMode,
  onOpenDisplayMode: () -> Unit,
  onToggleControlMode: () -> Unit,
  onOpenAdBlock: () -> Unit,
  onOpenUpdate: () -> Unit,
  onOpenDiagnostics: () -> Unit,
  onAdminTraktKeysUpdated: () -> Unit = {},
  onSportsSourcesChanged: () -> Unit = {},
  hasAuthAccount: Boolean = false,
  onOpenAccount: () -> Unit = {},
  onOpenCast: () -> Unit = {},
  onOpenSurahAlKahf: () -> Unit = {},
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val blockedAdsCount by repository.blockedAdsCountFlow.collectAsState()
  val traktKeysVersion by repository.traktKeysVersionFlow.collectAsState()
  val isLightweightMode by repository.lightweightModeFlow.collectAsState()
  val isCloudWorkerEnabled by repository.cloudWorkerEnabledFlow.collectAsState()
  val sportsSources by repository.sportsSourcesFlow.collectAsState()
  val showBrowserTab by repository.showBrowserTabFlow.collectAsState()
  val showTraktTab by repository.showTraktTabFlow.collectAsState()
  val showMatchesTab by repository.showMatchesTabFlow.collectAsState()

  // Admin lock state
  var isAdminUnlocked by remember { mutableStateOf(false) }
  var showPasswordBox by remember { mutableStateOf(false) }
  var passwordInput by remember { mutableStateOf("") }
  var passwordError by remember { mutableStateOf(false) }
  var showPasswordText by remember { mutableStateOf(false) }

  // Admin sub-tabs: 0 = Portals & URLs, 1 = Sports Sources, 2 = Trakt Developer Keys
  var adminTab by remember { mutableIntStateOf(0) }

  // Sports Sources Admin form state
  var editingSportsSourceId by remember { mutableStateOf<String?>(null) }
  var sportsNameInput by remember { mutableStateOf("") }
  var sportsUrlInput by remember { mutableStateOf("") }
  var sportsRoleInput by remember { mutableStateOf(SportsSourceRole.STREAMS) }

  // Portal edit state
  var selectedPortalForEdit by remember { mutableStateOf<StreamingPortal?>(null) }
  var editNameAr by remember { mutableStateOf("") }
  var editNameEn by remember { mutableStateOf("") }
  var editHomeUrl by remember { mutableStateOf("") }
  var editSearchUrl by remember { mutableStateOf("") }
  var editEnabled by remember { mutableStateOf(true) }

  // Trakt Admin Override Keys state
  var traktClientIdInput by remember(traktKeysVersion) {
    mutableStateOf(repository.getStoredAdminTraktClientId())
  }
  var traktClientSecretInput by remember(traktKeysVersion) {
    mutableStateOf(repository.getStoredAdminTraktClientSecret())
  }
  var showTraktSecret by remember { mutableStateOf(false) }
  var showVersionsRollbackDialog by remember { mutableStateOf(false) }
  var showCityPickerDialog by remember { mutableStateOf(false) }

  // Hoisted accordion expansion states (all 9 start collapsed)
  var displayExpanded by remember { mutableStateOf(false) }
  var tabsExpanded by remember { mutableStateOf(false) }
  var castExpanded by remember { mutableStateOf(false) }
  var clockWeatherExpanded by remember { mutableStateOf(false) }
  var prayerExpanded by remember { mutableStateOf(false) }
  var newsTickerExpanded by remember { mutableStateOf(false) }
  var updatesExpanded by remember { mutableStateOf(false) }
  var privacyCacheExpanded by remember { mutableStateOf(false) }
  var diagnosticsExpanded by remember { mutableStateOf(false) }
  var adminAccordionExpanded by remember { mutableStateOf(false) }

  if (showVersionsRollbackDialog) {
    VersionsRollbackDialog(onDismiss = { showVersionsRollbackDialog = false })
    return
  }

  val selectedCityId by repository.selectedCityIdFlow.collectAsState()
  val weatherUseF by repository.weatherUseFahrenheitFlow.collectAsState()
  val weatherScope = rememberCoroutineScope()
  var weatherStatusText by remember { mutableStateOf("") }
  val currentCity = remember(selectedCityId) { com.example.data.WeatherClient.findCity(selectedCityId) }

  if (showCityPickerDialog) {
    CityPickerDialog(
      selectedCityId = currentCity.id,
      onSelectCity = { city ->
        repository.setSelectedCityId(city.id)
        SafeToast.show(context, "تم اختيار المدينة: ${city.nameAr}")
        weatherScope.launch {
          val snap = com.example.data.WeatherClient.fetchIfNeeded(context, city.id, forceRefresh = true)
          weatherStatusText = if (snap != null) {
            "تم التحديث: ${snap.formatTemp(weatherUseF)}"
          } else {
            "تم الحفظ (${city.nameAr})"
          }
        }
      },
      onDismiss = { showCityPickerDialog = false }
    )
  }

  val hasBuiltInSecrets = remember(traktKeysVersion) { repository.hasBuiltInTraktSecrets() }
  val hasAdminOverride = remember(traktKeysVersion) { repository.hasAdminTraktKeysOverride() }

  fun copyText(label: String, value: String) {
    try {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      cm?.setPrimaryClip(ClipData.newPlainText(label, value))
      SafeToast.show(context, "تم نسخ $label")
    } catch (_: Throwable) {}
  }

  fun openOfficialTraktCreateApp() {
    try {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(TraktSyncService.TRAKT_CREATE_APP_URL)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
    } catch (_: Throwable) {
      copyText("رابط Trakt", TraktSyncService.TRAKT_CREATE_APP_URL)
    }
  }

  fun verifyAdminAccess() {
    if (TvPreferencesRepository.verifyAdminPassword(passwordInput)) {
      passwordInput = ""
      passwordError = false
      showPasswordBox = false
      isAdminUnlocked = true
      SafeToast.show(context, "تم فتح الإعدادات المتقدمة")
    } else {
      passwordError = true
    }
  }

  val handleBack: () -> Unit = {
    if (selectedPortalForEdit != null) {
      selectedPortalForEdit = null
    } else {
      onDismiss()
    }
  }

  BackHandler(onBack = handleBack)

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

  val backFocusRequester = remember { FocusRequester() }
  val firstSettingsRowFocusRequester = remember { FocusRequester() }
  val settingsListState = rememberLazyListState()

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("unified_settings_dialog")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = if (selectedPortalForEdit != null) {
            "تعديل ${selectedPortalForEdit?.displayNameArabic.orEmpty()}"
          } else {
            "الإعدادات"
          },
          subtitle = if (selectedPortalForEdit != null) "إعدادات روابط البوابة" else null,
          onBack = handleBack,
          backButtonFocusRequester = backFocusRequester,
          testTag = "settings_header"
        )

        val currentQuality by repository.preferredQualityFlow.collectAsState()
        val qualitySubtitle = when (currentQuality.lowercase()) {
          TvPreferencesRepository.QUALITY_LOWEST -> "الحالي: توفير الباقة (أقل جودة متاحة)"
          TvPreferencesRepository.QUALITY_AUTO -> "الحالي: تلقائي"
          else -> "الحالي: ${currentQuality}p"
        }
        val sleepOption by com.example.data.SleepTimerManager.optionFlow.collectAsState()
        val showClock by repository.showClockFlow.collectAsState()
        val clockUse24 by repository.clockUse24HourFlow.collectAsState()
        val showWeather by repository.showWeatherFlow.collectAsState()
        val prayerMaster by repository.prayerTimesEnabledFlow.collectAsState()
        val prayerAutoPause by repository.prayerAutoPauseEnabledFlow.collectAsState()
        val prayerPauseMin by repository.prayerPauseMinutesFlow.collectAsState()
        val prayerSound by repository.prayerSoundEnabledFlow.collectAsState()
        val prayerCountdown by repository.prayerShowCountdownFlow.collectAsState()
        val prayerKahfShortcut by repository.prayerShowKahfShortcutFlow.collectAsState()
        val newsTickerMode by repository.newsTickerModeFlow.collectAsState()
        val newsTickerDigest by repository.newsTickerDailyDigestEnabledFlow.collectAsState()
        val newsTickerSpeed by repository.newsTickerSpeedFlow.collectAsState()
        val newsState by com.example.data.ArabicNewsRepository.stateFlow.collectAsState()

        val cacheScope = rememberCoroutineScope()
        var estimatedCacheBytes by remember { mutableStateOf(0L) }
        LaunchedEffect(Unit) {
          estimatedCacheBytes = withContext(Dispatchers.IO) {
            runCatching { com.example.AppRuntimeMemoryGuard.getEstimatedAppCacheBytes(context) }.getOrDefault(0L)
          }
        }
        val formattedCacheSize = remember(estimatedCacheBytes) {
          val mb = estimatedCacheBytes.toDouble() / (1024.0 * 1024.0)
          if (mb >= 1.0) {
            String.format(java.util.Locale.ENGLISH, "%.1f MB", mb)
          } else if (estimatedCacheBytes > 0L) {
            val kb = estimatedCacheBytes.toDouble() / 1024.0
            String.format(java.util.Locale.ENGLISH, "%.0f KB", kb)
          } else {
            "0 MB"
          }
        }

        LazyColumn(
          state = settingsListState,
          modifier = Modifier
            .fillMaxSize()
            .universalVerticalMouseScroll(settingsListState),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
          if (selectedPortalForEdit != null) {
            item(key = "portal_editor", contentType = "portal_editor") {
            // =================================================================
            // PORTAL LINK EDITOR SUB-VIEW
            // =================================================================
            val portal = selectedPortalForEdit!!
            val isCustom = portal == StreamingPortal.PORTAL_5

            AppCardContainer {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                if (isCustom) {
                  OutlinedTextField(
                    value = editNameAr,
                    onValueChange = { editNameAr = it },
                    label = { Text("الاسم بالعربية", fontSize = 13.sp) },
                    singleLine = true,
                    textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 15.sp),
                    colors = fieldColors,
                    shape = AppRadius.ButtonShape,
                    modifier = Modifier.fillMaxWidth()
                  )
                  OutlinedTextField(
                    value = editNameEn,
                    onValueChange = { editNameEn = it },
                    label = { Text("الاسم بالإنجليزية", fontSize = 13.sp) },
                    singleLine = true,
                    textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 15.sp),
                    colors = fieldColors,
                    shape = AppRadius.ButtonShape,
                    modifier = Modifier.fillMaxWidth()
                  )
                }

                OutlinedTextField(
                  value = editHomeUrl,
                  onValueChange = { editHomeUrl = it },
                  label = { Text("الرابط الرئيسي", fontSize = 13.sp) },
                  singleLine = true,
                  textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 15.sp),
                  colors = fieldColors,
                  shape = AppRadius.ButtonShape,
                  modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                  value = editSearchUrl,
                  onValueChange = { editSearchUrl = it },
                  label = { Text("رابط البحث", fontSize = 13.sp) },
                  singleLine = true,
                  textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 15.sp),
                  colors = fieldColors,
                  shape = AppRadius.ButtonShape,
                  modifier = Modifier.fillMaxWidth()
                )

                if (isCustom) {
                  AppListRow(
                    icon = AppIcons.Check,
                    title = "تفعيل هذه البوابة",
                    checked = editEnabled,
                    onCheckedChange = { editEnabled = it },
                    showDivider = false
                  )
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                  AppOutlineButton(
                    text = "رجوع",
                    onClick = { selectedPortalForEdit = null },
                    modifier = Modifier.weight(1f)
                  )
                  AppPrimaryButton(
                    text = "حفظ",
                    onClick = {
                      if (editHomeUrl.isNotBlank()) {
                        repository.savePortal(
                          portal = portal,
                          nameAr = editNameAr,
                          nameEn = editNameEn,
                          homeUrl = editHomeUrl,
                          searchUrl = editSearchUrl,
                          enabled = if (isCustom) editEnabled else true
                        )
                        SafeToast.show(context, "تم حفظ التعديلات")
                        selectedPortalForEdit = null
                      }
                    },
                    modifier = Modifier.weight(1f)
                  )
                }
              }
            }
            }
          } else {
            // =================================================================
            // 1. ACCORDION: العرض والتشغيل ومؤقّت النوم (starts collapsed)
            // =================================================================
            item(key = "acc_display", contentType = "accordion") {
            SettingsAccordionCard(
              title = "العرض والتشغيل ومؤقّت النوم",
              subtitle = "$qualitySubtitle • النوم: ${sleepOption.labelAr}",
              icon = if (displayMode == AppDisplayMode.TV) AppIcons.Tv else AppIcons.Smartphone,
              expanded = displayExpanded,
              onToggle = { displayExpanded = !displayExpanded }
            ) {
              AppListRow(
                icon = if (displayMode == AppDisplayMode.TV) AppIcons.Tv else AppIcons.Smartphone,
                title = "وضع العرض",
                subtitle = if (displayMode == AppDisplayMode.TV) "شاشة التلفاز (Android TV)" else "الهاتف المحمول",
                onClick = {
                  onDismiss()
                  onOpenDisplayMode()
                },
                modifier = Modifier.focusRequester(firstSettingsRowFocusRequester),
                testTag = "settings_row_display_mode"
              )
              AppListRow(
                icon = if (controlMode == ControlMode.VIRTUAL_MOUSE) AppIcons.Mouse else AppIcons.Gamepad,
                title = "وضع التحكم بالريموت",
                subtitle = if (controlMode == ControlMode.VIRTUAL_MOUSE) "الماوس الافتراضي" else "أسهم التنقل (D-Pad)",
                onClick = onToggleControlMode,
                testTag = "settings_row_control_mode"
              )
              AppListRow(
                icon = AppIcons.Sliders,
                title = "جودة الفيديو الافتراضية",
                subtitle = qualitySubtitle,
                onClick = {
                  val nextQuality = when (currentQuality.lowercase()) {
                    TvPreferencesRepository.QUALITY_LOWEST -> TvPreferencesRepository.QUALITY_AUTO
                    TvPreferencesRepository.QUALITY_AUTO -> "720"
                    "720" -> "1080"
                    else -> TvPreferencesRepository.QUALITY_LOWEST
                  }
                  repository.setPreferredQuality(nextQuality, isExplicitUserPick = true)
                },
                testTag = "settings_row_video_quality"
              )
              AppListRow(
                icon = AppIcons.Zap,
                title = "وضع خفيف",
                subtitle = "إيقاف الانتقالات وتقليل استهلاك الذاكرة للأجهزة القديمة",
                checked = isLightweightMode,
                onCheckedChange = { enabled ->
                  repository.setLightweightModeEnabled(enabled)
                },
                testTag = "settings_row_lightweight_mode"
              )
              AppListRow(
                icon = AppIcons.Globe,
                title = "السكرابنج السحابي (Cloud Worker)",
                subtitle = "تسريع البحث وجلب الروابط المباشرة عبر السحابة مع بديل محلي تلقائي",
                checked = isCloudWorkerEnabled,
                onCheckedChange = { enabled ->
                  repository.setCloudWorkerEnabled(enabled)
                },
                showDivider = true,
                testTag = "settings_row_cloud_worker"
              )
              Text(
                text = "مؤقّت النوم:",
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
              )
              com.example.data.SleepTimerOption.values().forEach { opt ->
                AppListRow(
                  icon = if (sleepOption == opt) AppIcons.Check else AppIcons.ChevronLeft,
                  title = opt.labelAr,
                  isActive = sleepOption == opt,
                  onClick = { com.example.data.SleepTimerManager.setOption(opt) },
                  showDivider = opt != com.example.data.SleepTimerOption.END_OF_EPISODE
                )
              }
            }
            }

            // =================================================================
            // 2. ACCORDION: التبويبات الرئيسية (starts collapsed)
            // =================================================================
            item(key = "acc_tabs", contentType = "accordion") {
            SettingsAccordionCard(
              title = "التبويبات الرئيسية",
              subtitle = "إظهار أو إخفاء المتصفح وTrakt والمباريات",
              icon = AppIcons.Tv,
              expanded = tabsExpanded,
              onToggle = { tabsExpanded = !tabsExpanded }
            ) {
              AppListRow(
                icon = AppIcons.Tv,
                iconTint = AppColors.Accent,
                title = "Asser TV (الصفحة الرئيسية)",
                subtitle = "ثابتة دائماً ولا يمكن إلغاؤها",
                badgeText = "أساسي",
                isActive = true,
                testTag = "settings_row_tab_home_locked"
              )
              AppListRow(
                icon = AppIcons.Globe,
                title = "تبويب المتصفح",
                subtitle = "إظهار أو إخفاء تبويب المتصفح وبحث جوجل",
                checked = showBrowserTab,
                onCheckedChange = { visible ->
                  repository.setBrowserTabVisible(visible)
                },
                testTag = "settings_row_tab_browser"
              )
              AppListRow(
                icon = AppIcons.Trakt,
                title = "تبويب Trakt",
                subtitle = "عند الإخفاء تستمر مزامنة Trakt في الخلفية",
                checked = showTraktTab,
                onCheckedChange = { visible ->
                  repository.setTraktTabVisible(visible)
                },
                testTag = "settings_row_tab_trakt"
              )
              AppListRow(
                icon = AppIcons.Football,
                title = "تبويب المباريات",
                subtitle = "إظهار أو إخفاء جدول المباريات والبث المباشر",
                checked = showMatchesTab,
                onCheckedChange = { visible ->
                  repository.setMatchesTabVisible(visible)
                },
                showDivider = false,
                testTag = "settings_row_tab_matches"
              )
            }
            }

            // =================================================================
            // 3. ACCORDION: البث والريموت عبر الواي فاي (starts collapsed)
            // =================================================================
            item(key = "acc_cast", contentType = "accordion") {
            SettingsAccordionCard(
              title = "البث والريموت عبر الواي فاي",
              subtitle = "ربط الأجهزة واستقبال التشغيل بدون Google",
              icon = com.example.cast.CastIcons.Cast,
              expanded = castExpanded,
              onToggle = { castExpanded = !castExpanded }
            ) {
              com.example.cast.CastSettingsSection(
                hasAuthAccount = hasAuthAccount,
                onOpenAccountDialog = {
                  onDismiss()
                  onOpenAccount()
                },
                onOpenCastSheet = {
                  onDismiss()
                  onOpenCast()
                }
              )
            }
            }

            // =================================================================
            // 4. ACCORDION: الساعة والطقس والمدينة
            // =================================================================
            item(key = "acc_clock_weather", contentType = "accordion") {
            SettingsAccordionCard(
              title = "الساعة والطقس والمدينة",
              subtitle = "المدينة: ${currentCity.nameAr}",
              icon = AppIcons.Globe,
              expanded = clockWeatherExpanded,
              onToggle = { clockWeatherExpanded = !clockWeatherExpanded }
            ) {
              AppListRow(
                icon = AppIcons.History,
                title = "إظهار الساعة في الشريط العلوي",
                checked = showClock,
                onCheckedChange = { repository.setShowClock(it) }
              )
              AppListRow(
                icon = AppIcons.Settings,
                title = "نظام 24 ساعة (مغلق = 12 ساعة ص/م)",
                checked = clockUse24,
                onCheckedChange = { repository.setClockUse24Hour(it) }
              )
              AppListRow(
                icon = AppIcons.Globe,
                title = "إظهار الطقس ودرجة الحرارة",
                checked = showWeather,
                onCheckedChange = { repository.setShowWeather(it) }
              )
              AppListRow(
                icon = AppIcons.Sliders,
                title = "وحدة الحرارة فهرنهايت °F (مغلق = °C)",
                checked = weatherUseF,
                onCheckedChange = { repository.setWeatherUseFahrenheit(it) }
              )
              AppOutlineButton(
                text = "تحديث الطقس الآن (${currentCity.nameAr})",
                onClick = {
                  weatherScope.launch {
                    val snap = com.example.data.WeatherClient.fetchIfNeeded(context, currentCity.id, forceRefresh = true)
                    weatherStatusText = if (snap != null) {
                      "تم التحديث: ${snap.formatTemp(weatherUseF)}"
                    } else {
                      "تعذر التحديث حالياً"
                    }
                  }
                },
                modifier = Modifier.fillMaxWidth()
              )
              if (weatherStatusText.isNotBlank()) {
                Text(
                  text = weatherStatusText,
                  color = AppColors.Accent,
                  fontSize = 12.sp
                )
              }
              AppListRow(
                icon = AppIcons.Globe,
                title = "اختر المدينة",
                subtitle = "المدينة الحالية: ${currentCity.nameAr} (اضغط لفتح قائمة المدن)",
                badgeText = currentCity.nameAr,
                isActive = true,
                showDivider = false,
                onClick = { showCityPickerDialog = true },
                testTag = "settings_row_open_city_picker"
              )
            }
            }

            // =================================================================
            // 5. ACCORDION: مواقيت الصلاة والأذان (اختياري)
            // =================================================================
            item(key = "acc_prayer", contentType = "accordion") {
            SettingsAccordionCard(
              title = "مواقيت الصلاة والأذان (اختياري)",
              subtitle = if (prayerMaster) "مفعّل • ${currentCity.nameAr}" else "مغلق بالكامل",
              badgeText = if (prayerMaster) "مفعّل" else "مغلق",
              icon = AppIcons.Bookmark,
              expanded = prayerExpanded,
              onToggle = { prayerExpanded = !prayerExpanded }
            ) {
              AppListRow(
                icon = AppIcons.Check,
                title = "تفعيل مواقيت الصلاة والأذان (اختياري)",
                subtitle = "عند إغلاقه تتعطّل تماماً التنبيهات والإيقاف والعدّاد واختصار سورة الكهف",
                checked = prayerMaster,
                onCheckedChange = { repository.setPrayerTimesEnabled(it) }
              )
              if (prayerMaster) {
                AppListRow(
                  icon = AppIcons.History,
                  title = "الإيقاف المؤقت التلقائي وقت الصلاة",
                  checked = prayerAutoPause,
                  onCheckedChange = { repository.setPrayerAutoPauseEnabled(it) }
                )
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  listOf(1, 2, 5).forEach { mins ->
                    if (prayerPauseMin == mins) {
                      AppPrimaryButton(
                        text = "$mins د".toWesternDigits(),
                        onClick = { repository.setPrayerPauseMinutes(mins) },
                        modifier = Modifier.weight(1f)
                      )
                    } else {
                      AppOutlineButton(
                        text = "$mins د".toWesternDigits(),
                        onClick = { repository.setPrayerPauseMinutes(mins) },
                        modifier = Modifier.weight(1f)
                      )
                    }
                  }
                }
                AppListRow(
                  icon = AppIcons.VolumeUp,
                  title = "تفعيل صوت الأذان / التنبيه",
                  checked = prayerSound,
                  onCheckedChange = { repository.setPrayerSoundEnabled(it) }
                )
                AppListRow(
                  icon = AppIcons.History,
                  title = "إظهار عدّاد الصلاة القادمة بجانب الساعة",
                  checked = prayerCountdown,
                  onCheckedChange = { repository.setPrayerShowCountdown(it) }
                )
                AppListRow(
                  icon = AppIcons.Bookmark,
                  title = "إظهار اختصار سورة الكهف في تبويب المتصفح",
                  checked = prayerKahfShortcut,
                  onCheckedChange = { repository.setPrayerShowKahfShortcut(it) }
                )
                AppPrimaryButton(
                  text = "فتح سورة الكهف (وضع المشي)",
                  onClick = {
                    onDismiss()
                    onOpenSurahAlKahf()
                  },
                  modifier = Modifier.fillMaxWidth()
                )
              }
            }
            }

            // =================================================================
            // 5b. ACCORDION 10: شريط الأخبار العربي (اختياري)
            // =================================================================
            item(key = "acc_arabic_news", contentType = "accordion") {
              val newsBadge = when (newsTickerMode) {
                TvPreferencesRepository.NEWS_MODE_HOME_ONLY -> "الرئيسية"
                TvPreferencesRepository.NEWS_MODE_HOME_AND_PLAYER -> "الرئيسية + المشغّل"
                else -> "مغلق"
              }
              SettingsAccordionCard(
                title = "شريط الأخبار العربي (اختياري)",
                subtitle = "أخبار مصر والعالم والاقتصاد والسياسة والحوادث — بدون رياضة",
                badgeText = newsBadge,
                icon = AppIcons.ListEpisodes,
                expanded = newsTickerExpanded,
                onToggle = { newsTickerExpanded = !newsTickerExpanded }
              ) {
                val modes = listOf(
                  TvPreferencesRepository.NEWS_MODE_OFF to "إيقاف",
                  TvPreferencesRepository.NEWS_MODE_HOME_ONLY to "الشاشة الرئيسية فقط",
                  TvPreferencesRepository.NEWS_MODE_HOME_AND_PLAYER to "الرئيسية + نشرة رأس الساعة في المشغّل"
                )
                modes.forEach { (mVal, mLabel) ->
                  AppListRow(
                    icon = if (newsTickerMode == mVal) AppIcons.Check else AppIcons.ListEpisodes,
                    title = mLabel,
                    isActive = newsTickerMode == mVal,
                    onClick = {
                      repository.setNewsTickerMode(mVal)
                      if (mVal != TvPreferencesRepository.NEWS_MODE_OFF) {
                        cacheScope.launch {
                          com.example.data.ArabicNewsRepository.refreshIfStale(context, minIntervalMs = 5 * 60_000L)
                        }
                      }
                    }
                  )
                }

                AppListRow(
                  icon = AppIcons.History,
                  title = "ملخص أخبار اليوم (10 مساءً – 12 صباحاً)",
                  subtitle = "يعرض أهم أخبار اليوم مجمّعة في نهاية اليوم",
                  checked = newsTickerDigest,
                  onCheckedChange = { repository.setNewsTickerDailyDigestEnabled(it) }
                )

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  listOf(
                    TvPreferencesRepository.NEWS_SPEED_SLOW to "بطيء",
                    TvPreferencesRepository.NEWS_SPEED_MEDIUM to "متوسط",
                    TvPreferencesRepository.NEWS_SPEED_FAST to "سريع"
                  ).forEach { (sVal, sLabel) ->
                    if (newsTickerSpeed == sVal) {
                      AppPrimaryButton(
                        text = sLabel,
                        onClick = { repository.setNewsTickerSpeed(sVal) },
                        modifier = Modifier.weight(1f)
                      )
                    } else {
                      AppOutlineButton(
                        text = sLabel,
                        onClick = { repository.setNewsTickerSpeed(sVal) },
                        modifier = Modifier.weight(1f)
                      )
                    }
                  }
                }

                val lastInfo = if (newsState.lastUpdatedLabel.isNotBlank()) {
                  "آخر تحديث: ${newsState.lastUpdatedLabel} • ${newsState.liveHeadlines.size} خبر"
                } else {
                  "أخبار مصر والعالم والاقتصاد والسياسة والحوادث — بدون رياضة"
                }
                AppListRow(
                  icon = AppIcons.Refresh,
                  title = if (newsState.isLoading) "جاري تحديث الأخبار..." else "تحديث الأخبار الآن",
                  subtitle = lastInfo,
                  showDivider = false,
                  onClick = {
                    cacheScope.launch {
                      com.example.data.ArabicNewsRepository.refreshNow(context)
                    }
                  },
                  testTag = "settings_btn_refresh_news"
                )
              }
            }

            // =================================================================
            // 6. ACCORDION: التحديث والنسخ السابقة (merged into ONE section)
            // =================================================================
            item(key = "acc_updates", contentType = "accordion") {
            SettingsAccordionCard(
              title = "التحديث والنسخ السابقة",
              subtitle = "الإصدار المثبّت: v${com.example.BuildConfig.VERSION_NAME}",
              icon = AppIcons.Download,
              expanded = updatesExpanded,
              onToggle = { updatesExpanded = !updatesExpanded }
            ) {
              AppListRow(
                icon = AppIcons.Download,
                title = "التحقق من وجود تحديث",
                subtitle = "تحديثات التطبيق وتنزيل أحدث إصدار",
                onClick = {
                  onDismiss()
                  onOpenUpdate()
                },
                testTag = "settings_row_update"
              )
              AppListRow(
                icon = AppIcons.History,
                title = "النسخ السابقة (Rollback)",
                subtitle = "الرجوع إلى إصدار سابق من GitHub",
                onClick = { showVersionsRollbackDialog = true },
                showDivider = false,
                testTag = "settings_row_versions"
              )
            }
            }

            // =================================================================
            // 7. ACCORDION: الحماية والبيانات والكاش (starts collapsed)
            // =================================================================
            item(key = "acc_privacy_cache", contentType = "accordion") {
            SettingsAccordionCard(
              title = "الحماية والبيانات والكاش",
              subtitle = "مانع الإعلانات • الكاش: $formattedCacheSize".toWesternDigits(),
              badgeText = formattedCacheSize,
              icon = AppIcons.Shield,
              expanded = privacyCacheExpanded,
              onToggle = { privacyCacheExpanded = !privacyCacheExpanded }
            ) {
              AppListRow(
                icon = AppIcons.Shield,
                title = "مانع الإعلانات والحماية",
                subtitle = if (blockedAdsCount > 0) {
                  "تم حجب $blockedAdsCount إعلان ونافذة منبثقة".toWesternDigits()
                } else {
                  "حماية AdGuard ومنع النوافذ المنبثقة"
                },
                onClick = {
                  onDismiss()
                  onOpenAdBlock()
                },
                testTag = "settings_row_adblock"
              )
                AppListRow(
                  icon = AppIcons.Trash,
                  title = "مسح الكاش الخاص بالتطبيق",
                  subtitle = "تفريغ ذاكرة الصور وملفات الويب المؤقتة ($formattedCacheSize) دون حذف بياناتك".toWesternDigits(),
                  badgeText = formattedCacheSize,
                  onClick = {
                    cacheScope.launch {
                      val beforeBytes = withContext(Dispatchers.IO) {
                        runCatching { com.example.AppRuntimeMemoryGuard.getEstimatedAppCacheBytes(context) }.getOrDefault(0L)
                      }
                      runCatching {
                        val loader = coil.Coil.imageLoader(context)
                        loader.memoryCache?.clear()
                        withContext(Dispatchers.IO) {
                          @Suppress("OPT_IN_USAGE")
                          loader.diskCache?.clear()
                        }
                      }
                      if (com.example.AppRuntimeMemoryGuard.hasWebViewBeenCreated) {
                        withContext(Dispatchers.Main) {
                          runCatching {
                            val act = com.example.AppRuntimeMemoryGuard.getForegroundActivity()
                            if (act != null) {
                              WebView(act).apply {
                                clearCache(true)
                                destroy()
                              }
                            }
                          }
                        }
                      }
                      val afterBytes = withContext(Dispatchers.IO) {
                        fun deleteDirContents(dir: File?) {
                          if (dir == null || !dir.exists()) return
                          val files = dir.listFiles() ?: return
                          for (f in files) {
                            runCatching {
                              if (f.isDirectory) deleteDirContents(f)
                              f.delete()
                            }
                          }
                        }
                        runCatching {
                          deleteDirContents(context.cacheDir)
                          deleteDirContents(context.externalCacheDir)
                        }
                        runCatching { com.example.data.AppDiagnosticsLogger.trimInMemoryLogs(100) }
                        runCatching { com.example.AppRuntimeMemoryGuard.getEstimatedAppCacheBytes(context) }.getOrDefault(0L)
                      }
                      val freedBytes = (beforeBytes - afterBytes).coerceAtLeast(0L)
                      estimatedCacheBytes = afterBytes
                      val freedMb = freedBytes.toDouble() / (1024.0 * 1024.0)
                      val freedLabel = if (freedMb >= 0.5) {
                        String.format(java.util.Locale.ENGLISH, "%.1f MB", freedMb)
                      } else {
                        "الكاش المؤقت"
                      }
                      SafeToast.show(
                        context,
                        "تم مسح كاش التطبيق بنجاح ($freedLabel)".toWesternDigits()
                      )
                    }
                  },
                  showDivider = false,
                  testTag = "settings_row_clear_cache"
                )
            }
            }

            // =================================================================
            // 8. ACCORDION: التشخيص والسجلات (starts collapsed)
            // =================================================================
            item(key = "acc_diagnostics", contentType = "accordion") {
            SettingsAccordionCard(
              title = "التشخيص والسجلات",
              subtitle = "سجل الأعطال والتقارير (100 سطر)",
              icon = AppIcons.Bug,
              expanded = diagnosticsExpanded,
              onToggle = { diagnosticsExpanded = !diagnosticsExpanded }
            ) {
              AppListRow(
                icon = AppIcons.Bug,
                title = "سجل الأعطال والتشخيص",
                subtitle = "عرض ونسخ تقارير الأداء والذاكرة",
                showDivider = false,
                onClick = {
                  onDismiss()
                  onOpenDiagnostics()
                },
                testTag = "settings_row_diagnostics"
              )
            }
            }

            // =================================================================
            // 9. ACCORDION: إعدادات المسؤول (Locked Admin Group — Last)
            // =================================================================
            item(key = "acc_admin", contentType = "accordion") {
            SettingsAccordionCard(
              title = "إعدادات المسؤول",
              subtitle = if (isAdminUnlocked) "مفتوح — تعديل روابط البوابات ومفاتيح Trakt" else "محمية بكلمة مرور المسؤول",
              badgeText = if (isAdminUnlocked) "مفتوح" else "مقفول",
              icon = if (isAdminUnlocked) AppIcons.Sliders else AppIcons.Lock,
              expanded = adminAccordionExpanded || isAdminUnlocked || showPasswordBox,
              onToggle = {
                adminAccordionExpanded = !adminAccordionExpanded
                if (!isAdminUnlocked && adminAccordionExpanded) {
                  showPasswordBox = true
                }
              }
            ) {
                AppListRow(
                  icon = if (isAdminUnlocked) AppIcons.Sliders else AppIcons.Lock,
                  iconTint = if (isAdminUnlocked) AppColors.Accent else AppColors.TextSecondary,
                  title = "إعدادات المسؤول",
                  subtitle = if (isAdminUnlocked) {
                    "مفتوح — تعديل روابط البوابات ومفاتيح Trakt"
                  } else {
                    "محمية بكلمة مرور المسؤول"
                  },
                  badgeText = if (isAdminUnlocked) "مفتوح" else "مقفول",
                  isActive = isAdminUnlocked,
                  showDivider = showPasswordBox || isAdminUnlocked,
                  onClick = if (!isAdminUnlocked) {
                    {
                      showPasswordBox = !showPasswordBox
                      passwordError = false
                    }
                  } else null,
                  testTag = "settings_admin_lock_header"
                )

                if (showPasswordBox && !isAdminUnlocked) {
                  Column(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                  ) {
                    OutlinedTextField(
                      value = passwordInput,
                      onValueChange = {
                        passwordInput = it
                        passwordError = false
                      },
                      label = { Text("كلمة مرور المسؤول", fontSize = 13.sp) },
                      singleLine = true,
                      visualTransformation = if (showPasswordText) VisualTransformation.None else PasswordVisualTransformation(),
                      trailingIcon = {
                        AppIconButton(
                          icon = if (showPasswordText) AppIcons.EyeOff else AppIcons.Eye,
                          contentDescription = if (showPasswordText) "إخفاء" else "إظهار",
                          onClick = { showPasswordText = !showPasswordText }
                        )
                      },
                      keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                      ),
                      keyboardActions = KeyboardActions(onDone = { verifyAdminAccess() }),
                      isError = passwordError,
                      colors = fieldColors,
                      shape = AppRadius.ButtonShape,
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_admin_settings_password")
                    )

                    if (passwordError) {
                      Text(
                        text = "كلمة المرور غير صحيحة",
                        color = AppColors.Danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                      )
                    }

                    AppPrimaryButton(
                      text = "تأكيد كلمة المرور",
                      onClick = { verifyAdminAccess() },
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "btn_verify_admin_settings_password"
                    )
                  }
                }

                if (isAdminUnlocked) {
                  Column(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                  ) {
                    AppSegmentedSwitch(
                      options = listOf("البوابات", "مصادر المباريات", "مفاتيح Trakt"),
                      selectedIndex = adminTab,
                      onSelect = { adminTab = it },
                      testTagPrefix = "tab_admin"
                    )

                    if (adminTab == 0) {
                      Column {
                        val portals = StreamingPortal.values()
                        portals.forEachIndexed { idx, portal ->
                          val isCustom = portal == StreamingPortal.PORTAL_5
                          AppListRow(
                            icon = AppIcons.Globe,
                            title = portal.displayNameArabic,
                            subtitle = if (portal.homeUrl.isNotBlank()) portal.homeUrl else "غير مفعل",
                            isActive = portal.isEnabled,
                            showDivider = idx < portals.lastIndex,
                            trailingContent = {
                              Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                              ) {
                                if (isCustom) {
                                  Checkbox(
                                    checked = portal.isEnabled,
                                    onCheckedChange = { checked ->
                                      repository.savePortal(
                                        portal = portal,
                                        nameAr = portal.displayNameArabic,
                                        nameEn = portal.displayNameEnglish,
                                        homeUrl = portal.homeUrl,
                                        searchUrl = portal.searchBaseUrl,
                                        enabled = checked
                                      )
                                    },
                                    colors = CheckboxDefaults.colors(
                                      checkedColor = AppColors.Accent,
                                      uncheckedColor = AppColors.TextSecondary,
                                      checkmarkColor = AppColors.OnAccent
                                    )
                                  )
                                }
                                AppOutlineButton(
                                  text = "تعديل",
                                  onClick = {
                                    selectedPortalForEdit = portal
                                    editNameAr = portal.displayNameArabic
                                    editNameEn = portal.displayNameEnglish
                                    editHomeUrl = portal.homeUrl
                                    editSearchUrl = portal.searchBaseUrl
                                    editEnabled = portal.isEnabled
                                  }
                                )
                              }
                            }
                          )
                        }
                      }
                    } else if (adminTab == 1) {
                      // Admin Tab 1: Sports-Only Sources (never mixed with movies/series search)
                      Surface(
                        color = AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(1.dp, AppColors.Accent),
                        modifier = Modifier.fillMaxWidth()
                      ) {
                        Row(
                          modifier = Modifier.padding(12.dp),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                          Icon(
                            imageVector = AppIcons.Football,
                            contentDescription = null,
                            tint = AppColors.Accent,
                            modifier = Modifier.size(20.dp)
                          )
                          Column(modifier = Modifier.weight(1f)) {
                            Text(
                              text = "مصادر المباريات (${sportsSources.size})".toWesternDigits(),
                              color = AppColors.TextPrimary,
                              fontSize = 13.5.sp,
                              fontWeight = FontWeight.Bold
                            )
                            Text(
                              text = "تعمل داخل قسم المباريات فقط ولا تظهر أبداً في بحث الأفلام والمسلسلات.",
                              color = AppColors.TextSecondary,
                              fontSize = 12.sp
                            )
                          }
                          Surface(
                            color = AppColors.AccentSubtle,
                            shape = AppRadius.ChipShape,
                            border = BorderStroke(1.dp, AppColors.Accent)
                          ) {
                            Text(
                              text = "رياضة فقط",
                              color = AppColors.Accent,
                              fontSize = 11.sp,
                              fontWeight = FontWeight.Bold,
                              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                          }
                        }
                      }

                      // Add / Edit Sports Source Form
                      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                          value = sportsNameInput,
                          onValueChange = { sportsNameInput = it },
                          label = { Text("اسم المصدر الرياضي (مثال: Koora Live)", fontSize = 13.sp) },
                          singleLine = true,
                          colors = fieldColors,
                          shape = AppRadius.ButtonShape,
                          modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_input_sports_source_name")
                        )

                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                          OutlinedTextField(
                            value = sportsUrlInput,
                            onValueChange = { sportsUrlInput = it },
                            label = { Text("Base URL (https://...)", fontSize = 13.sp) },
                            singleLine = true,
                            colors = fieldColors,
                            shape = AppRadius.ButtonShape,
                            modifier = Modifier
                              .fillMaxWidth()
                              .testTag("admin_input_sports_source_url")
                          )
                        }

                        // Source Role Selector (بث / نتائج)
                        Row(
                          modifier = Modifier.fillMaxWidth(),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                          Text(
                            text = "نوع المصدر:",
                            color = AppColors.TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                          )
                          SportsSourceRole.values().forEach { roleOption ->
                            val isSelected = sportsRoleInput == roleOption
                            val roleInteraction = remember { MutableInteractionSource() }
                            val isRoleFocused by roleInteraction.collectIsFocusedAsState()
                            Surface(
                              onClick = { sportsRoleInput = roleOption },
                              interactionSource = roleInteraction,
                              color = if (isSelected || isRoleFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                              shape = AppRadius.ButtonShape,
                              border = BorderStroke(
                                width = if (isRoleFocused) 2.dp else 1.dp,
                                color = if (isRoleFocused) AppColors.AccentFocus else if (isSelected) AppColors.Accent else AppColors.Border
                              ),
                              modifier = Modifier
                                .weight(1f)
                                .testTag("admin_sports_role_${roleOption.id}")
                            ) {
                              Text(
                                text = if (roleOption == SportsSourceRole.STREAMS) "بث (سيرفرات مشاهدة)" else "نتائج (نتائج فقط)",
                                color = if (isSelected || isRoleFocused) AppColors.Accent else AppColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected || isRoleFocused) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                              )
                            }
                          }
                        }

                        Row(
                          modifier = Modifier.fillMaxWidth(),
                          horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                          AppPrimaryButton(
                            text = if (editingSportsSourceId == null) "إضافة مصدر رياضي" else "حفظ التعديل",
                            icon = if (editingSportsSourceId == null) AppIcons.Plus else AppIcons.Check,
                            onClick = {
                              val cleanName = sportsNameInput.trim()
                              val cleanUrl = sportsUrlInput.trim()
                              if (cleanName.isBlank() || cleanUrl.isBlank()) {
                                SafeToast.show(context, "يرجى إدخال الاسم والرابط أولاً")
                                return@AppPrimaryButton
                              }
                              val editId = editingSportsSourceId
                              if (editId == null) {
                                repository.addSportsSource(cleanName, cleanUrl, sportsRoleInput)
                                SafeToast.show(context, "تمت إضافة مصدر المباريات")
                              } else {
                                val existingEnabled = sportsSources.firstOrNull { it.id == editId }?.enabled ?: true
                                repository.updateSportsSource(editId, cleanName, cleanUrl, existingEnabled, sportsRoleInput)
                                editingSportsSourceId = null
                                SafeToast.show(context, "تم تحديث مصدر المباريات")
                              }
                              sportsNameInput = ""
                              sportsUrlInput = ""
                              sportsRoleInput = SportsSourceRole.STREAMS
                              onSportsSourcesChanged()
                            },
                            modifier = Modifier.weight(1f),
                            testTag = "btn_admin_save_sports_source"
                          )

                          if (editingSportsSourceId != null) {
                            AppOutlineButton(
                              text = "إلغاء",
                              onClick = {
                                editingSportsSourceId = null
                                sportsNameInput = ""
                                sportsUrlInput = ""
                                sportsRoleInput = SportsSourceRole.STREAMS
                              },
                              testTag = "btn_admin_cancel_edit_sports_source"
                            )
                          }
                        }
                      }

                      // Configured Sports Sources List (with role badge "بث" / "نتائج", "رياضة فقط", and "تجريبي")
                      Column {
                        sportsSources.forEachIndexed { idx, src ->
                          val roleBadge = src.sourceRole.arabicBadge
                          val badgeLabel = buildString {
                            append(roleBadge)
                            append(" • رياضة فقط")
                            if (src.isExperimental) append(" • تجريبي")
                          }
                          AppListRow(
                            icon = AppIcons.Football,
                            title = src.name,
                            subtitle = src.baseUrl,
                            badgeText = badgeLabel,
                            isActive = src.enabled,
                            showDivider = idx < sportsSources.lastIndex,
                            trailingContent = {
                              Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                              ) {
                                Checkbox(
                                  checked = src.enabled,
                                  onCheckedChange = { checked ->
                                    repository.toggleSportsSource(src.id, checked)
                                    onSportsSourcesChanged()
                                  },
                                  colors = CheckboxDefaults.colors(
                                    checkedColor = AppColors.Accent,
                                    uncheckedColor = AppColors.TextSecondary,
                                    checkmarkColor = AppColors.OnAccent
                                  ),
                                  modifier = Modifier.testTag("chk_sports_source_${src.id}")
                                )
                                AppOutlineButton(
                                  text = "تعديل",
                                  onClick = {
                                    editingSportsSourceId = src.id
                                    sportsNameInput = src.name
                                    sportsUrlInput = src.baseUrl
                                    sportsRoleInput = src.sourceRole
                                  },
                                  testTag = "btn_edit_sports_source_${src.id}"
                                )
                                AppIconButton(
                                  icon = AppIcons.Trash,
                                  contentDescription = "حذف ${src.name}",
                                  tint = AppColors.Danger,
                                  onClick = {
                                    if (editingSportsSourceId == src.id) {
                                      editingSportsSourceId = null
                                      sportsNameInput = ""
                                      sportsUrlInput = ""
                                      sportsRoleInput = SportsSourceRole.STREAMS
                                    }
                                    repository.removeSportsSource(src.id)
                                    onSportsSourcesChanged()
                                    SafeToast.show(context, "تم حذف المصدر: ${src.name}")
                                  },
                                  testTag = "btn_delete_sports_source_${src.id}"
                                )
                              }
                            }
                          )
                        }
                      }

                      AppOutlineButton(
                        text = "استعادة المصادر الرياضية الافتراضية (6 مصادر)".toWesternDigits(),
                        icon = AppIcons.Refresh,
                        onClick = {
                          repository.resetDefaultSportsSources()
                          editingSportsSourceId = null
                          sportsNameInput = ""
                          sportsUrlInput = ""
                          sportsRoleInput = SportsSourceRole.STREAMS
                          onSportsSourcesChanged()
                          SafeToast.show(context, "تمت استعادة المصادر الافتراضية (6 مصادر)".toWesternDigits())
                        },
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "btn_admin_reset_sports_sources"
                      )
                    } else {
                      // Admin Tab 2: Trakt Developer Keys
                      Surface(
                        color = AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(
                          1.dp,
                          if (hasBuiltInSecrets || hasAdminOverride) AppColors.Success else AppColors.Border
                        ),
                        modifier = Modifier.fillMaxWidth()
                      ) {
                        Row(
                          modifier = Modifier.padding(12.dp),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                          Icon(
                            imageVector = if (hasBuiltInSecrets || hasAdminOverride) AppIcons.Check else AppIcons.Key,
                            contentDescription = null,
                            tint = if (hasBuiltInSecrets || hasAdminOverride) AppColors.Success else AppColors.Accent,
                            modifier = Modifier.size(20.dp)
                          )
                          Text(
                            text = when {
                              hasAdminOverride -> "تعمل حالياً بمفتاح المسؤول المخصص (يتجاوز Secrets المدمج)."
                              hasBuiltInSecrets -> "مفتاح Trakt المدمج عبر Secrets مفعّل وجاهز لجميع المستخدمين."
                              else -> "لم يتم ضبط TRAKT_CLIENT_ID في Secrets بعد. يمكنك إدخاله هنا مؤقتاً."
                            },
                            color = AppColors.TextPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                          )
                        }
                      }

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                      ) {
                        AppOutlineButton(
                          text = "إنشاء تطبيق Trakt",
                          icon = AppIcons.Globe,
                          borderColor = AppColors.Accent,
                          contentColor = AppColors.Accent,
                          onClick = { openOfficialTraktCreateApp() },
                          modifier = Modifier.weight(1f)
                        )
                        AppOutlineButton(
                          text = "نسخ Redirect URI",
                          icon = AppIcons.Copy,
                          onClick = { copyText("Redirect URI", TraktSyncService.REDIRECT_URI_OOB) },
                          modifier = Modifier.weight(1f)
                        )
                      }

                      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                          text = "Redirect URI: ${TraktSyncService.REDIRECT_URI_OOB}",
                          color = AppColors.TextSecondary,
                          fontSize = 12.sp,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.fillMaxWidth()
                        )
                      }

                      OutlinedTextField(
                        value = traktClientIdInput,
                        onValueChange = { traktClientIdInput = it },
                        label = { Text("Trakt Client ID", fontSize = 13.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        shape = AppRadius.ButtonShape,
                        modifier = Modifier
                          .fillMaxWidth()
                          .testTag("admin_input_trakt_client_id")
                      )

                      OutlinedTextField(
                        value = traktClientSecretInput,
                        onValueChange = { traktClientSecretInput = it },
                        label = { Text("Trakt Client Secret (اختياري)", fontSize = 13.sp) },
                        singleLine = true,
                        visualTransformation = if (showTraktSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                          AppIconButton(
                            icon = if (showTraktSecret) AppIcons.EyeOff else AppIcons.Eye,
                            contentDescription = if (showTraktSecret) "إخفاء" else "إظهار",
                            onClick = { showTraktSecret = !showTraktSecret }
                          )
                        },
                        colors = fieldColors,
                        shape = AppRadius.ButtonShape,
                        modifier = Modifier
                          .fillMaxWidth()
                          .testTag("admin_input_trakt_client_secret")
                      )

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                      ) {
                        AppPrimaryButton(
                          text = "حفظ المفاتيح",
                          onClick = {
                            val cId = traktClientIdInput.trim()
                            val cSec = traktClientSecretInput.trim()
                            if (cId.isBlank()) {
                              SafeToast.show(context, "يرجى إدخال Trakt Client ID أولاً")
                              return@AppPrimaryButton
                            }
                            repository.saveTraktAppKeys(cId, cSec)
                            onAdminTraktKeysUpdated()
                            SafeToast.show(context, "تم حفظ مفتاح Trakt للمسؤول")
                          },
                          modifier = Modifier.weight(1f),
                          testTag = "btn_admin_save_trakt_keys"
                        )

                        if (hasAdminOverride) {
                          AppOutlineButton(
                            text = "استعادة الافتراضي",
                            onClick = {
                              repository.clearAdminTraktAppKeys()
                              traktClientIdInput = ""
                              traktClientSecretInput = ""
                              onAdminTraktKeysUpdated()
                              SafeToast.show(context, "تمت استعادة مفاتيح Secrets الافتراضية")
                            },
                            testTag = "btn_admin_clear_trakt_keys"
                          )
                        }
                      }
                    }
                  }
                }
              }
            }

            item(key = "settings_bottom_spacer", contentType = "spacer") {
              Spacer(modifier = Modifier.height(12.dp))
            }
          }
        }
      }
    }
  }
}
