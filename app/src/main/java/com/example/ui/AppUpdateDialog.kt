package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.data.ApkInstallCheckStatus
import com.example.data.AppUpdateManager
import com.example.data.TvPreferencesRepository
import com.example.data.UpdateDownloadState
import com.example.data.UpdateReleaseInfo
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.formatWestern
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun AppUpdateDialog(
  repository: TvPreferencesRepository,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val updateManager = remember { AppUpdateManager(context) }

  val currentVersion = BuildConfig.VERSION_NAME
  val currentVersionCode = BuildConfig.VERSION_CODE
  val installedShaShort = remember { updateManager.getShortFingerprint(updateManager.getInstalledSigningSha256()) }

  var repoInput by remember { mutableStateOf(repository.getGitHubRepo()) }
  var tokenInput by remember { mutableStateOf(repository.getGitHubToken()) }
  var isEditingRepo by remember { mutableStateOf(false) }

  var updateState by remember { mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle) }
  var downloadProgress by remember { mutableFloatStateOf(0f) }
  var downloadedSizeText by remember { mutableStateOf("") }
  var totalSizeText by remember { mutableStateOf("") }
  var releaseInfo by remember { mutableStateOf<UpdateReleaseInfo?>(null) }
  var showAdminRestorePrompt by remember { mutableStateOf(false) }

  fun startCheck() {
    updateState = UpdateDownloadState.Checking
    scope.launch {
      val res = updateManager.checkForUpdates(repoInput, currentVersion, tokenInput)
      res.onSuccess { info ->
        releaseInfo = info
        updateState = if (info.isNewer) {
          UpdateDownloadState.UpdateAvailable(info)
        } else {
          UpdateDownloadState.UpToDate(currentVersion, info)
        }
      }.onFailure { err ->
        updateState = UpdateDownloadState.Error(err.localizedMessage ?: "فشل فحص التحديثات")
      }
    }
  }

  fun startDownload(info: UpdateReleaseInfo) {
    updateState = UpdateDownloadState.Downloading(0f, "0 MB", "...")
    scope.launch {
      val res = updateManager.downloadApk(
        downloadUrl = info.apkDownloadUrl,
        apiAssetUrl = info.apkApiAssetUrl,
        githubToken = tokenInput
      ) { prog, down, tot ->
        downloadProgress = prog
        downloadedSizeText = down
        totalSizeText = tot
        updateState = UpdateDownloadState.Downloading(prog, down, tot)
      }
      res.onSuccess { file ->
        updateState = UpdateDownloadState.ReadyToInstall(file, info)
      }.onFailure { err ->
        updateState = UpdateDownloadState.Error(err.localizedMessage ?: "فشل تنزيل ملف التحديث")
      }
    }
  }

  fun installApk(file: File) {
    val res = updateManager.installApk(file)
    res.onFailure { err ->
      SafeToast.show(context, err.localizedMessage, isLong = true)
    }
  }

  LaunchedEffect(Unit) {
    startCheck()
  }

  val fieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = AppColors.TextPrimary,
    unfocusedTextColor = AppColors.TextPrimary,
    focusedContainerColor = AppColors.Background,
    unfocusedContainerColor = AppColors.Background,
    focusedBorderColor = AppColors.Accent,
    unfocusedBorderColor = AppColors.Border,
    focusedLabelColor = AppColors.Accent,
    unfocusedLabelColor = AppColors.TextSecondary,
    cursorColor = AppColors.Accent
  )

  val editRepoFocusRequester = remember { FocusRequester() }

  AppBottomSheetContainer(
    title = "التحديثات",
    subtitle = "GitHub Releases · v$currentVersion ($currentVersionCode)".toWesternDigits(),
    initialFocusRequester = editRepoFocusRequester,
    suspendFocusTrap = showAdminRestorePrompt,
    onDismiss = onDismiss,
    modifier = modifier,
    testTag = "app_update_sheet"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = 540.dp)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      // 1. Version & Safety Info
      AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Icon(
            imageVector = AppIcons.Shield,
            contentDescription = null,
            tint = AppColors.Success,
            modifier = Modifier.size(22.dp)
          )
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "الإصدار الحالي: v$currentVersion ($currentVersionCode)".toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "SHA: $installedShaShort",
              color = AppColors.TextSecondary,
              fontSize = 12.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "بياناتك محفوظة عند التحديث",
              color = AppColors.Success,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }

      // 2. Repository Configuration
      AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "المستودع",
              color = AppColors.TextSecondary,
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold
            )
            val editRepoInteraction = remember { MutableInteractionSource() }
            val isEditRepoFocused by editRepoInteraction.collectIsFocusedAsState()
            Surface(
              onClick = { isEditingRepo = !isEditingRepo },
              interactionSource = editRepoInteraction,
              color = if (isEditRepoFocused) AppColors.AccentSubtle else AppColors.Surface,
              shape = AppRadius.ButtonShape,
              border = BorderStroke(
                width = if (isEditRepoFocused) 2.dp else 1.dp,
                color = if (isEditRepoFocused) AppColors.AccentFocus else AppColors.Border
              ),
              modifier = Modifier
                .heightIn(min = 36.dp)
                .focusRequester(editRepoFocusRequester)
            ) {
              Text(
                text = if (isEditingRepo) "إلغاء" else "تعديل",
                color = AppColors.Accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
              )
            }
          }

          if (isEditingRepo) {
            OutlinedTextField(
              value = repoInput,
              onValueChange = { repoInput = it },
              label = { Text("المستودع (user/repo)", fontSize = 13.sp) },
              colors = fieldColors,
              shape = AppRadius.ButtonShape,
              modifier = Modifier.fillMaxWidth(),
              singleLine = true
            )
            OutlinedTextField(
              value = tokenInput,
              onValueChange = { tokenInput = it },
              label = { Text("Token (اختياري)", fontSize = 13.sp) },
              colors = fieldColors,
              shape = AppRadius.ButtonShape,
              modifier = Modifier.fillMaxWidth(),
              singleLine = true
            )
            AppPrimaryButton(
              text = "حفظ وفحص",
              onClick = {
                repository.setGitHubRepo(repoInput)
                repository.setGitHubToken(tokenInput)
                isEditingRepo = false
                SafeToast.show(context, "تم الحفظ")
                startCheck()
              },
              modifier = Modifier.fillMaxWidth()
            )
          } else {
            Text(
              text = repoInput,
              color = AppColors.Accent,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
      }

      // 3. Update Status
      when (val state = updateState) {
        is UpdateDownloadState.Idle -> {
          AppPrimaryButton(
            text = "فحص التحديثات",
            icon = AppIcons.Refresh,
            onClick = { startCheck() },
            modifier = Modifier.fillMaxWidth(),
            testTag = "btn_start_check_update"
          )
        }

        is UpdateDownloadState.Checking -> {
          AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
            AppStatusState(
              message = "جاري الفحص عن تحديثات...",
              isLoading = true
            )
          }
        }

        is UpdateDownloadState.UpToDate -> {
          AppCardContainer(borderColor = AppColors.Success, backgroundColor = AppColors.SurfaceAlt) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                tint = AppColors.Success,
                modifier = Modifier.size(28.dp)
              )
              Text(
                text = "التطبيق محدّث (v${state.currentVersion})".toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "الأحدث: ${state.latestInfo?.tagName ?: state.currentVersion}".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 13.sp
              )
              if (state.latestInfo != null) {
                AppPrimaryButton(
                  text = "إعادة التثبيت (${state.latestInfo.tagName})",
                  icon = AppIcons.Download,
                  onClick = { startDownload(state.latestInfo) },
                  modifier = Modifier.fillMaxWidth(),
                  testTag = "btn_force_download_update"
                )
              }
              AppOutlineButton(
                text = "فحص مجدداً",
                icon = AppIcons.Refresh,
                onClick = { startCheck() },
                modifier = Modifier.fillMaxWidth()
              )
            }
          }
        }

        is UpdateDownloadState.UpdateAvailable -> {
          val info = state.info
          AppCardContainer(borderColor = AppColors.Accent, backgroundColor = AppColors.SurfaceAlt) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "تحديث جديد: ${info.tagName}".toWesternDigits(),
                  color = AppColors.TextPrimary,
                  fontSize = 16.sp,
                  fontWeight = FontWeight.Bold
                )
                if (info.fileSizeBytes > 0) {
                  Text(
                    text = formatWestern("%.1f MB", info.fileSizeBytes / (1024f * 1024f)),
                    color = AppColors.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                  )
                }
              }

              if (info.releaseNotes.isNotBlank()) {
                val formattedNotes = remember(info.releaseNotes) {
                  com.example.data.ReleaseNotesFormatter.format(info.releaseNotes)
                }
                Surface(
                  shape = AppRadius.ButtonShape,
                  color = AppColors.Background,
                  border = BorderStroke(1.dp, AppColors.Border),
                  modifier = Modifier.fillMaxWidth()
                ) {
                  Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    Text(
                      text = formattedNotes.highlightsTitle,
                      color = AppColors.Accent,
                      fontSize = 13.5.sp,
                      fontWeight = FontWeight.Bold
                    )
                    if (formattedNotes.bullets.isNotEmpty()) {
                      formattedNotes.bullets.forEach { bullet ->
                        Text(
                          text = "• $bullet",
                          color = AppColors.TextPrimary,
                          fontSize = 12.5.sp,
                          lineHeight = 18.sp
                        )
                      }
                    } else {
                      Text(
                        text = formattedNotes.cleanFallbackText,
                        color = AppColors.TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                      )
                    }
                  }
                }
              }

              AppPrimaryButton(
                text = "تنزيل وتثبيت",
                icon = AppIcons.Download,
                onClick = { startDownload(info) },
                modifier = Modifier.fillMaxWidth(),
                testTag = "btn_download_update"
              )
            }
          }
        }

        is UpdateDownloadState.Downloading -> {
          AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "جاري التنزيل...",
                  color = AppColors.TextPrimary,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.Bold
                )
                TvBadge(text = "${(downloadProgress * 100).toInt()}%", color = AppColors.Accent)
              }

              LinearProgressIndicator(
                progress = { downloadProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(6.dp)
                  .clip(AppRadius.PillShape),
                color = AppColors.Accent,
                trackColor = AppColors.Border
              )

              val cleanDownloaded = downloadedSizeText.replace("MB", "", ignoreCase = true).trim()
              val cleanTotal = totalSizeText.replace("MB", "", ignoreCase = true).trim()
              Text(
                text = "$cleanDownloaded / $cleanTotal MB".toWesternDigits(),
                color = AppColors.TextSecondary,
                fontSize = 12.5.sp
              )
            }
          }
        }

        is UpdateDownloadState.ReadyToInstall -> {
          val apkCheck = remember(state.apkFile.absolutePath, state.apkFile.length()) {
            updateManager.inspectDownloadedApk(state.apkFile)
          }
          val hasConflict = apkCheck.status != ApkInstallCheckStatus.OK

          AppCardContainer(
            borderColor = if (hasConflict) AppColors.Danger else AppColors.Success,
            backgroundColor = AppColors.SurfaceAlt
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              Icon(
                imageVector = if (hasConflict) AppIcons.AlertCircle else AppIcons.Check,
                contentDescription = null,
                tint = if (hasConflict) AppColors.Danger else AppColors.Success,
                modifier = Modifier.size(28.dp)
              )
              Text(
                text = if (hasConflict) "تعارض في الحزمة" else "جاهز للتثبيت",
                color = AppColors.TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
              )
              if (hasConflict) {
                Text(
                  text = apkCheck.warningMessageArabic,
                  color = AppColors.Danger,
                  fontSize = 13.sp,
                  textAlign = TextAlign.Center
                )
              } else {
                Text(
                  text = "الإصدار ${apkCheck.installedVersionCode} -> ${apkCheck.apkVersionCode}".toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp
                )
              }
              AppPrimaryButton(
                text = if (hasConflict) "تثبيت على أي حال" else "تثبيت الآن",
                icon = AppIcons.Download,
                containerColor = if (hasConflict) AppColors.Danger else AppColors.Accent,
                contentColor = if (hasConflict) AppColors.TextPrimary else AppColors.OnAccent,
                onClick = { installApk(state.apkFile) },
                modifier = Modifier.fillMaxWidth(),
                testTag = "btn_install_apk"
              )
            }
          }
        }

        is UpdateDownloadState.Error -> {
          AppCardContainer(borderColor = AppColors.Danger, backgroundColor = AppColors.SurfaceAlt) {
            AppStatusState(
              message = state.message,
              icon = AppIcons.AlertCircle,
              isError = true,
              actionLabel = "إعادة المحاولة",
              onAction = { startCheck() },
              testTag = "btn_retry_check"
            )
          }
        }
      }

      // 4. Local Backup & Restore
      AppCardContainer(backgroundColor = AppColors.SurfaceAlt) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Text(
            text = "النسخة الاحتياطية",
            color = AppColors.TextPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold
          )
          Text(
            text = "السجل والمفضلة والحلقات المشاهدة وقائمة التالي",
            color = AppColors.TextSecondary,
            fontSize = 12.5.sp
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppOutlineButton(
              text = "حفظ",
              icon = AppIcons.Download,
              borderColor = AppColors.Accent,
              contentColor = AppColors.Accent,
              onClick = {
                val json = repository.exportUserDataJson()
                try {
                  val backupFile = File(context.filesDir, "savant_tv_backup.json")
                  backupFile.writeText(json)
                  SafeToast.show(context, "تم حفظ النسخة الاحتياطية بنجاح")
                } catch (e: Exception) {
                  SafeToast.show(context, "فشل الحفظ: ${e.message}")
                }
              },
              modifier = Modifier.weight(1f),
              testTag = "btn_backup_export_open"
            )
            AppOutlineButton(
              text = "استرجاع",
              icon = AppIcons.Lock,
              onClick = { showAdminRestorePrompt = true },
              modifier = Modifier.weight(1f),
              testTag = "btn_backup_restore_locked"
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))
    }
  }

  if (showAdminRestorePrompt) {
    AdminPasswordDialog(
      title = "استرجاع النسخة الاحتياطية",
      subtitle = "أدخل كلمة مرور المسؤول لاستعادة النسخة الاحتياطية",
      onVerified = {
        showAdminRestorePrompt = false
        try {
          val backupFile = File(context.filesDir, "savant_tv_backup.json")
          if (backupFile.exists()) {
            val success = repository.restoreUserDataJson(backupFile.readText())
            SafeToast.show(
              context,
              if (success) "تم الاسترجاع بنجاح" else "ملف غير صالح"
            )
          } else {
            SafeToast.show(context, "لا توجد نسخة سابقة")
          }
        } catch (e: Exception) {
          SafeToast.show(context, "خطأ: ${e.message}")
        }
      },
      onDismiss = { showAdminRestorePrompt = false }
    )
  }
}
