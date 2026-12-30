package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.data.AppUpdateManager
import com.example.data.UpdateReleaseInfo
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

private data class PublicReleaseEntry(
  val tagName: String,
  val name: String,
  val publishedDate: String,
  val apkDownloadUrl: String,
  val apkApiAssetUrl: String
)

private const val RELEASES_API_URL = "https://api.github.com/repos/savant47/Apk-apps/releases?per_page=30"

/**
 * Settings -> النسخ (Versions & Rollback):
 * Shows installed versionName & versionCode, plus public releases of savant47/Apk-apps
 * newest first with name and date. Tapping a release downloads its APK and opens the
 * system installer via the existing AppUpdateManager.
 */
@Composable
fun VersionsRollbackDialog(
  onDismiss: () -> Unit
) {
  BackHandler(onBack = onDismiss)

  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val updateManager = remember { AppUpdateManager(context) }
  val backFocusRequester = remember { FocusRequester() }

  var isLoading by remember { mutableStateOf(true) }
  var errorMessage by remember { mutableStateOf<String?>(null) }
  var releases by remember { mutableStateOf<List<PublicReleaseEntry>>(emptyList()) }

  var downloadingTag by remember { mutableStateOf<String?>(null) }
  var downloadProgress by remember { mutableFloatStateOf(0f) }
  var downloadLabel by remember { mutableStateOf("") }

  var isCheckingLatest by remember { mutableStateOf(false) }
  var latestCheckInfo by remember { mutableStateOf<UpdateReleaseInfo?>(null) }
  var latestCheckStatus by remember { mutableStateOf<String?>(null) }

  suspend fun fetchPublicReleases(): Result<List<PublicReleaseEntry>> = withContext(Dispatchers.IO) {
    try {
      val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
      val request = Request.Builder()
        .url(RELEASES_API_URL)
        .header("User-Agent", "AsserTV-Android-Versions")
        .header("Accept", "application/vnd.github+json")
        .build()
      client.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) {
          return@withContext Result.failure(Exception("تعذر جلب الإصدارات (رمز: ${resp.code})"))
        }
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) {
          return@withContext Result.success(emptyList())
        }
        val arr = JSONArray(body)
        val out = ArrayList<PublicReleaseEntry>(arr.length())
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          if (obj.optBoolean("draft", false)) continue
          val tag = obj.optString("tag_name", "").trim()
          val name = obj.optString("name", "").trim().ifBlank { tag }
          val publishedRaw = obj.optString("published_at", "").trim()
          val dateOnly = if (publishedRaw.length >= 10) publishedRaw.substring(0, 10) else publishedRaw
          val assets = obj.optJSONArray("assets") ?: continue
          var apkUrl = ""
          var apiAssetUrl = ""
          for (j in 0 until assets.length()) {
            val asset = assets.optJSONObject(j) ?: continue
            val assetName = asset.optString("name", "")
            val dlUrl = asset.optString("browser_download_url", "")
            if (assetName.endsWith(".apk", ignoreCase = true) || dlUrl.endsWith(".apk", ignoreCase = true)) {
              apkUrl = dlUrl
              apiAssetUrl = asset.optString("url", "")
              if (assetName.equals("AsserTV.apk", ignoreCase = true)) {
                break
              }
            }
          }
          if (apkUrl.isNotBlank()) {
            out.add(
              PublicReleaseEntry(
                tagName = tag,
                name = name,
                publishedDate = dateOnly,
                apkDownloadUrl = apkUrl,
                apkApiAssetUrl = apiAssetUrl
              )
            )
          }
        }
        Result.success(out)
      }
    } catch (e: Exception) {
      Result.failure(Exception("فشل جلب قائمة الإصدارات: ${e.localizedMessage ?: "تأكد من الاتصال"}"))
    }
  }

  LaunchedEffect(Unit) {
    isLoading = true
    errorMessage = null
    fetchPublicReleases()
      .onSuccess { list -> releases = list }
      .onFailure { err -> errorMessage = err.message }
    isLoading = false
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = backFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("versions_rollback_dialog")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 680.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "النسخ",
          subtitle = "الإصدارات العامة والرجوع لنسخة سابقة",
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "versions_header"
        )

        val versionsListState = rememberLazyListState()
        LazyColumn(
          state = versionsListState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .universalVerticalMouseScroll(versionsListState),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          // Installed version card
          item(key = "installed_version") {
            AppCardContainer {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    text = "الإصدار المثبّت حالياً",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp
                  )
                  Text(
                    text = "v${BuildConfig.VERSION_NAME}".toWesternDigits(),
                    color = AppColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                  )
                }
                Surface(
                  color = AppColors.AccentSubtle,
                  shape = AppRadius.ChipShape,
                  border = BorderStroke(1.dp, AppColors.Accent.copy(alpha = 0.45f))
                ) {
                  Text(
                    text = "code ${BuildConfig.VERSION_CODE}".toWesternDigits(),
                    color = AppColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                  )
                }
              }
            }
          }

          // Check latest release & direct in-app download/install
          item(key = "check_latest_release") {
            AppCardContainer {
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
                    text = "فحص أحدث إصدار (savant47/Apk-apps)",
                    color = AppColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                  )
                  AppOutlineButton(
                    text = if (isCheckingLatest) "جاري الفحص..." else "تحقق الآن",
                    enabled = !isCheckingLatest && downloadingTag == null,
                    onClick = {
                      isCheckingLatest = true
                      latestCheckStatus = null
                      scope.launch {
                        updateManager.checkForUpdates("savant47/Apk-apps", BuildConfig.VERSION_NAME)
                          .onSuccess { info ->
                            latestCheckInfo = info
                            latestCheckStatus = if (info.isNewer) {
                              "يتوفر إصدار أحدث: ${info.tagName}".toWesternDigits()
                            } else {
                              "أنت تستخدم أحدث إصدار (${info.tagName})".toWesternDigits()
                            }
                          }
                          .onFailure { err ->
                            latestCheckStatus = err.message ?: "فشل التحقق من أحدث إصدار"
                          }
                        isCheckingLatest = false
                      }
                    },
                    testTag = "btn_versions_check_latest"
                  )
                }
                if (!latestCheckStatus.isNullOrBlank()) {
                  Text(
                    text = latestCheckStatus.orEmpty(),
                    color = if (latestCheckInfo?.isNewer == true) AppColors.Success else AppColors.TextSecondary,
                    fontSize = 12.sp
                  )
                }
                val latest = latestCheckInfo
                if (latest != null && latest.isNewer && latest.apkDownloadUrl.isNotBlank()) {
                  AppPrimaryButton(
                    text = "تنزيل وتثبيت ${latest.tagName}".toWesternDigits(),
                    icon = AppIcons.Download,
                    enabled = downloadingTag == null,
                    onClick = {
                      downloadingTag = latest.tagName
                      downloadProgress = 0f
                      downloadLabel = ""
                      scope.launch {
                        val dlResult = updateManager.downloadApk(
                          downloadUrl = latest.apkDownloadUrl,
                          apiAssetUrl = latest.apkApiAssetUrl,
                          githubToken = "",
                          onProgress = { progress, dlMb, totalMb ->
                            downloadProgress = progress
                            downloadLabel = "($dlMb / $totalMb MB)"
                          }
                        )
                        downloadingTag = null
                        dlResult
                          .onSuccess { apkFile ->
                            updateManager.installApk(apkFile)
                              .onFailure { err ->
                                SafeToast.show(context, err.message ?: "فشل فتح المثبّت")
                              }
                          }
                          .onFailure { err ->
                            SafeToast.show(context, err.message ?: "فشل تنزيل الإصدار")
                          }
                      }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "btn_versions_download_latest"
                  )
                }
              }
            }
          }

          if (downloadingTag != null) {
            item(key = "download_progress") {
              AppCardContainer {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  Text(
                    text = "جاري تنزيل $downloadingTag ... $downloadLabel".toWesternDigits(),
                    color = AppColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                  )
                  LinearProgressIndicator(
                    progress = { downloadProgress.coerceIn(0f, 1f) },
                    color = AppColors.Accent,
                    trackColor = AppColors.SurfaceAlt,
                    modifier = Modifier.fillMaxWidth()
                  )
                }
              }
            }
          }

          item(key = "releases_label") {
            AppGroupLabel(
              text = "الإصدارات المتاحة (savant47/Apk-apps)",
              modifier = Modifier.padding(horizontal = 4.dp)
            )
          }

          when {
            isLoading -> {
              item(key = "releases_loading") {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                  horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  CircularProgressIndicator(
                    color = AppColors.Accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                  )
                  Text(
                    text = "جاري جلب الإصدارات من GitHub...",
                    color = AppColors.TextSecondary,
                    fontSize = 13.sp
                  )
                }
              }
            }
            errorMessage != null -> {
              item(key = "releases_error") {
                Text(
                  text = errorMessage.orEmpty(),
                  color = AppColors.Danger,
                  fontSize = 13.sp,
                  modifier = Modifier.padding(8.dp)
                )
              }
            }
            releases.isEmpty() -> {
              item(key = "releases_empty") {
                Text(
                  text = "لا توجد إصدارات عامة متاحة حالياً.",
                  color = AppColors.TextSecondary,
                  fontSize = 13.sp,
                  modifier = Modifier.padding(8.dp)
                )
              }
            }
            else -> {
              items(releases, key = { it.tagName.ifBlank { it.apkDownloadUrl } }) { entry ->
                val isCurrent = entry.tagName.equals("v${BuildConfig.VERSION_NAME}", ignoreCase = true) ||
                  entry.tagName.equals(BuildConfig.VERSION_NAME, ignoreCase = true)
                val interactionSource = remember { MutableInteractionSource() }
                val isFocused by interactionSource.collectIsFocusedAsState()
                val isBusy = downloadingTag != null

                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppRadius.CardShape)
                    .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
                    .border(
                      width = if (isFocused) 2.dp else 1.dp,
                      color = if (isFocused) AppColors.AccentFocus else AppColors.Border,
                      shape = AppRadius.CardShape
                    )
                    .focusable(interactionSource = interactionSource)
                    .clickable(
                      enabled = !isBusy,
                      interactionSource = interactionSource,
                      indication = null,
                      onClick = {
                        if (isBusy) return@clickable
                        downloadingTag = entry.tagName
                        downloadProgress = 0f
                        downloadLabel = ""
                        scope.launch {
                          val dlResult = updateManager.downloadApk(
                            downloadUrl = entry.apkDownloadUrl,
                            apiAssetUrl = entry.apkApiAssetUrl,
                            githubToken = "",
                            onProgress = { progress, dlMb, totalMb ->
                              downloadProgress = progress
                              downloadLabel = "($dlMb / $totalMb MB)"
                            }
                          )
                          downloadingTag = null
                          dlResult
                            .onSuccess { apkFile ->
                              updateManager.installApk(apkFile)
                                .onFailure { err ->
                                  SafeToast.show(context, err.message ?: "فشل فتح المثبّت")
                                }
                            }
                            .onFailure { err ->
                              SafeToast.show(context, err.message ?: "فشل تنزيل الإصدار")
                            }
                        }
                      }
                    )
                    .padding(14.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                  ) {
                    Row(
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalAlignment = Alignment.CenterVertically
                    ) {
                      Text(
                        text = entry.name.toWesternDigits(),
                        color = AppColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                      )
                      if (isCurrent) {
                        Surface(
                          color = AppColors.SuccessSubtle,
                          shape = AppRadius.ChipShape,
                          border = BorderStroke(1.dp, AppColors.Success.copy(alpha = 0.45f))
                        ) {
                          Text(
                            text = "مثبّت",
                            color = AppColors.Success,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                          )
                        }
                      }
                    }
                    if (entry.publishedDate.isNotBlank()) {
                      Text(
                        text = entry.publishedDate.toWesternDigits(),
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp
                      )
                    }
                  }
                  Icon(
                    imageVector = AppIcons.Download,
                    contentDescription = "تنزيل وتثبيت",
                    tint = if (isFocused) AppColors.Accent else AppColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
