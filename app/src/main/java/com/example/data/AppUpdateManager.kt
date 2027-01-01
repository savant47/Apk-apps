package com.example.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class UpdateReleaseInfo(
  val tagName: String,
  val title: String,
  val releaseNotes: String,
  val apkDownloadUrl: String,
  val apkApiAssetUrl: String = "",
  val apkFileName: String,
  val fileSizeBytes: Long,
  val publishedAt: String,
  val isNewer: Boolean
)

enum class ApkInstallCheckStatus {
  OK,
  CORRUPT_APK,
  PACKAGE_MISMATCH,
  VERSION_DOWNGRADE,
  SIGNATURE_MISMATCH
}

data class ApkInstallCheckResult(
  val status: ApkInstallCheckStatus,
  val installedVersionCode: Long,
  val apkVersionCode: Long,
  val installedSha256: String,
  val apkSha256: String,
  val installedPackageName: String,
  val apkPackageName: String,
  val warningMessageArabic: String = ""
)

sealed class UpdateDownloadState {
  object Idle : UpdateDownloadState()
  object Checking : UpdateDownloadState()
  data class UpToDate(val currentVersion: String, val latestInfo: UpdateReleaseInfo? = null) : UpdateDownloadState()
  data class UpdateAvailable(val info: UpdateReleaseInfo) : UpdateDownloadState()
  data class Downloading(val progress: Float, val downloadedText: String, val totalText: String) : UpdateDownloadState()
  data class ReadyToInstall(val apkFile: File, val info: UpdateReleaseInfo?) : UpdateDownloadState()
  data class Error(val message: String) : UpdateDownloadState()
}

class AppUpdateManager(private val context: Context) {

  private companion object {
    private const val DOWNLOAD_BUFFER_SIZE = 128 * 1024 // 128 KB I/O buffer
    private const val PROGRESS_EMIT_INTERVAL_MS = 200L
    private const val MAX_DOWNLOAD_RETRIES = 5
    private const val RETRY_BASE_DELAY_MS = 1000L
  }

  private val httpClient = OkHttpClient.Builder()
    .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .retryOnConnectionFailure(true)
    .build()

  private val githubHttpClient = httpClient.newBuilder()
    .protocols(listOf(Protocol.HTTP_1_1))
    .build()

  private val downloadClient = httpClient.newBuilder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .build()

  private val githubDownloadClient = downloadClient.newBuilder()
    .protocols(listOf(Protocol.HTTP_1_1))
    .build()

  private fun isGitHubHost(url: String): Boolean {
    val host = try {
      java.net.URI(url).host?.lowercase(Locale.US) ?: ""
    } catch (_: Exception) {
      ""
    }
    return host == "github.com" ||
      host.endsWith(".github.com") ||
      host.endsWith(".githubusercontent.com") ||
      host == "githubusercontent.com"
  }

  private fun apiClientFor(url: String): OkHttpClient =
    if (isGitHubHost(url)) githubHttpClient else httpClient

  private fun downloadClientFor(url: String): OkHttpClient =
    if (isGitHubHost(url)) githubDownloadClient else downloadClient

  /**
   * Checks GitHub Releases (e.g. savant47/Apk-apps) or direct URL for an update.
   */
  suspend fun checkForUpdates(
    rawRepoOrUrl: String,
    currentVersionName: String,
    githubToken: String = ""
  ): Result<UpdateReleaseInfo> = withContext(Dispatchers.IO) {
    try {
      val input = rawRepoOrUrl.trim()
      if (input.isBlank()) {
        return@withContext Result.failure(Exception("يرجى إدخال اسم مستودع جيت هب (مثل: savant47/Apk-apps) أو رابط مباشر."))
      }

      // Check if it's already a direct APK link
      if (input.startsWith("http://") || input.startsWith("https://")) {
        if (input.endsWith(".apk", ignoreCase = true) || input.contains("/releases/download/")) {
          val fileName = input.substringAfterLast("/").ifBlank { "AsserTV.apk" }
          val info = UpdateReleaseInfo(
            tagName = "Direct",
            title = "تحديث مباشر من الرابط",
            releaseNotes = "تحديث APK مباشر تم جلبه من الرابط المحدد.",
            apkDownloadUrl = input,
            apkFileName = fileName,
            fileSizeBytes = -1L,
            publishedAt = "",
            isNewer = true
          )
          return@withContext Result.success(info)
        }
      }

      val (owner, repo) = extractGitHubOwnerRepo(input)
        ?: return@withContext Result.failure(Exception("صيغة اسم المستودع غير صحيحة. الصيغة المطلوبة: savant47/Apk-apps أو رابط GitHub كامل."))

      val cleanToken = githubToken.trim()

      fun buildGitHubRequest(url: String): Request {
        val builder = Request.Builder()
          .url(url)
          .header("User-Agent", "AsserTV-Android-Updater")
          .header("Accept", "application/vnd.github+json")
        if (cleanToken.isNotBlank()) {
          builder.header("Authorization", "Bearer $cleanToken")
        }
        return builder.build()
      }

      val latestUrl = "https://api.github.com/repos/$owner/$repo/releases/latest"
      var response = apiClientFor(latestUrl).newCall(buildGitHubRequest(latestUrl)).execute()
      var json: JSONObject? = null

      if (response.isSuccessful) {
        val bodyStr = response.body?.string() ?: ""
        if (bodyStr.isNotBlank()) {
          json = JSONObject(bodyStr)
        }
      } else {
        // Fallback: check /releases list in case release wasn't marked "latest"
        val listUrl = "https://api.github.com/repos/$owner/$repo/releases"
        val listResp = apiClientFor(listUrl).newCall(buildGitHubRequest(listUrl)).execute()
        if (listResp.isSuccessful) {
          val arrStr = listResp.body?.string() ?: ""
          val arr = if (arrStr.isNotBlank()) JSONArray(arrStr) else JSONArray()
          if (arr.length() > 0) {
            json = arr.getJSONObject(0)
          }
        } else if (listResp.code == 404) {
          val privateHint = if (cleanToken.isBlank()) {
            "\n💡 ملاحظة هامة: إذا كان المستودع ($owner/$repo) خاصاً (Private 🔒)، يرجى إما تحويله إلى Public من إعدادات GitHub أو إدخال رمز (GitHub Token) في خانة الإعدادات بالأسفل."
          } else ""
          return@withContext Result.failure(
            Exception("لم يتم العثور على Release عام في ($owner/$repo).$privateHint")
          )
        } else {
          return@withContext Result.failure(Exception("خطأ في الاتصال بجيت هب (رمز: ${listResp.code})."))
        }
      }

      val releaseJson = json
        ?: return@withContext Result.failure(Exception("لا توجد إصدارات (Releases) منشورة حالياً في ($owner/$repo)."))

      val tagName = releaseJson.optString("tag_name", "v1.0")
      val title = releaseJson.optString("name", tagName)
      val notes = releaseJson.optString("body", "تحديث جديد لتطبيق Asser TV من قسم Releases.")
      val publishedAt = releaseJson.optString("published_at", "")

      var apkUrl: String? = null
      var apkApiAssetUrl = ""
      var apkName = "AsserTV.apk"
      var fileSize = -1L

      val assets = releaseJson.optJSONArray("assets")
      if (assets != null && assets.length() > 0) {
        for (i in 0 until assets.length()) {
          val asset = assets.getJSONObject(i)
          val name = asset.optString("name", "")
          val downloadUrl = asset.optString("browser_download_url", "")
          val apiAssetUrl = asset.optString("url", "")
          if (name.endsWith(".apk", ignoreCase = true) || downloadUrl.endsWith(".apk", ignoreCase = true)) {
            apkUrl = downloadUrl
            apkApiAssetUrl = apiAssetUrl
            apkName = name
            fileSize = asset.optLong("size", -1L)
            if (name.equals("AsserTV.apk", ignoreCase = true)) {
              break
            }
          }
        }
      }

      if (apkUrl.isNullOrBlank()) {
        return@withContext Result.failure(Exception("تم العثور على الإصدار ($tagName) ولكن لا يحتوي على ملف .apk في قائمة Assets!"))
      }

      val isNewer = compareVersions(tagName, currentVersionName)
      AppDiagnosticsLogger.log("AppUpdater", "Checked GitHub Release $owner/$repo: latest=$tagName, installed=$currentVersionName, isNewer=$isNewer")

      val info = UpdateReleaseInfo(
        tagName = tagName,
        title = title,
        releaseNotes = notes,
        apkDownloadUrl = apkUrl,
        apkApiAssetUrl = apkApiAssetUrl,
        apkFileName = apkName,
        fileSizeBytes = fileSize,
        publishedAt = publishedAt,
        isNewer = isNewer
      )

      Result.success(info)
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("AppUpdater", "Update check failed: ${e.message}", isError = true)
      Result.failure(Exception("فشل فحص التحديثات: ${e.localizedMessage ?: "تأكد من الاتصال بالإنترنت"}"))
    }
  }

  /**
   * Downloads the APK file to app external files or cache directory with progress reporting.
   * Supports both public browser_download_url and authenticated GitHub API asset URLs for private repos.
   */
  suspend fun downloadApk(
    downloadUrl: String,
    apiAssetUrl: String = "",
    githubToken: String = "",
    onProgress: (progress: Float, downloadedMB: String, totalMB: String) -> Unit
  ): Result<File> = withContext(Dispatchers.IO) {
    val cleanToken = githubToken.trim()
    val useApiAsset = cleanToken.isNotBlank() && apiAssetUrl.isNotBlank()
    val targetUrl = if (useApiAsset) apiAssetUrl else downloadUrl

    val downloadDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
      ?: context.cacheDir

    if (!downloadDir.exists()) {
      downloadDir.mkdirs()
    }

    val outputFile = File(downloadDir, "AsserTV_Update.apk")
    val tempFile = File(downloadDir, "AsserTV_Update.apk.tmp")

    var lastError: Exception? = null
    val activeProtocol = if (isGitHubHost(targetUrl)) "HTTP_1_1" else "HTTP_2"

    for (attempt in 0..MAX_DOWNLOAD_RETRIES) {
      var retryableHttpError = false
      var keepPartialOnError = true
      val rangeStart = if (tempFile.exists() && tempFile.length() > 0L) tempFile.length() else 0L
      try {
        val reqBuilder = Request.Builder()
          .url(targetUrl)
          .header("User-Agent", "Mozilla/5.0 (Linux; Android) AsserTV-Downloader")
          .header("Accept-Encoding", "identity")
        if (rangeStart > 0L) {
          reqBuilder.header("Range", "bytes=$rangeStart-")
        }
        if (useApiAsset) {
          reqBuilder.header("Authorization", "Bearer $cleanToken")
          reqBuilder.header("Accept", "application/octet-stream")
        } else if (cleanToken.isNotBlank()) {
          reqBuilder.header("Authorization", "Bearer $cleanToken")
        }

        downloadClientFor(targetUrl).newCall(reqBuilder.build()).execute().use { response ->
          if (response.code == 416 && rangeStart > 0L) {
            keepPartialOnError = false
            retryableHttpError = true
            tempFile.delete()
            throw IOException("Range not satisfiable for partial download (bytes=$rangeStart-); restarting cleanly.")
          }
          if (!response.isSuccessful) {
            if (response.code == 408 || response.code == 429 || response.code >= 500) {
              retryableHttpError = true
              throw IOException("فشل تنزيل ملف التحديث (رمز الخطأ: ${response.code}).")
            }
            tempFile.delete()
            return@withContext Result.failure(Exception("فشل تنزيل ملف التحديث (رمز الخطأ: ${response.code})."))
          }

          val responseBody = response.body
            ?: run {
              tempFile.delete()
              return@withContext Result.failure(Exception("الملف المُنزّل فارغ."))
            }

          val isResume = response.code == 206 && rangeStart > 0L
          if (!isResume && rangeStart > 0L && tempFile.exists()) {
            tempFile.delete()
          }
          val existingBytes = if (isResume) rangeStart else 0L

          val contentRangeHeader = response.header("Content-Range")
          val totalBytesFromRange = contentRangeHeader
            ?.substringAfter('/', "")
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
          val bodyContentLength = responseBody.contentLength()
          val totalBytes = when {
            isResume && totalBytesFromRange != null -> totalBytesFromRange
            isResume && bodyContentLength > 0L -> existingBytes + bodyContentLength
            else -> bodyContentLength
          }

          AppDiagnosticsLogger.log(
            "UPDATER",
            "[UPDATER] attempt=${attempt + 1}/${MAX_DOWNLOAD_RETRIES + 1} bytes=$existingBytes/$totalBytes range=$existingBytes- proto=$activeProtocol"
          )

          val totalMBText = if (totalBytes > 0L) {
            String.format(Locale.US, "%.1f", totalBytes / (1024f * 1024f))
          } else {
            "غير معروف"
          }

          val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
          var totalBytesRead = existingBytes
          var lastEmittedPercent = -1
          var lastEmitTimeNs = 0L

          responseBody.byteStream().use { inputStream ->
            BufferedOutputStream(FileOutputStream(tempFile, isResume), DOWNLOAD_BUFFER_SIZE).use { outputStream ->
              var bytesRead: Int
              while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                ensureActive()
                outputStream.write(buffer, 0, bytesRead)
                totalBytesRead += bytesRead

                val nowNs = System.nanoTime()
                val percent = if (totalBytes > 0L) {
                  ((totalBytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100)
                } else {
                  -1
                }
                val elapsedMs = (nowNs - lastEmitTimeNs) / 1_000_000L
                val isFirstEmit = lastEmitTimeNs == 0L
                val isComplete = totalBytes > 0L && totalBytesRead >= totalBytes
                val percentChanged = percent >= 0 && percent > lastEmittedPercent

                if (isFirstEmit || isComplete || percentChanged || elapsedMs >= PROGRESS_EMIT_INTERVAL_MS) {
                  val progress = if (totalBytes > 0L) {
                    (totalBytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                  } else {
                    0.5f
                  }
                  val downloadedMB = String.format(Locale.US, "%.1f", totalBytesRead / (1024f * 1024f))
                  onProgress(progress, downloadedMB, totalMBText)
                  lastEmitTimeNs = nowNs
                  if (percent >= 0) {
                    lastEmittedPercent = percent
                  }
                }
              }
              outputStream.flush()
            }
          }

          if (totalBytes > 0L && totalBytesRead < totalBytes) {
            throw EOFException("Incomplete APK download: $totalBytesRead / $totalBytes bytes")
          }

          if (!tempFile.exists() || tempFile.length() == 0L) {
            return@withContext Result.failure(Exception("فشل حفظ ملف الـ APK أو أن الملف تالف."))
          }

          if (outputFile.exists()) {
            outputFile.delete()
          }
          if (!tempFile.renameTo(outputFile)) {
            tempFile.copyTo(outputFile, overwrite = true)
            tempFile.delete()
          }

          if (!outputFile.exists() || outputFile.length() == 0L) {
            return@withContext Result.failure(Exception("فشل حفظ ملف الـ APK أو أن الملف تالف."))
          }

          AppDiagnosticsLogger.log(
            "UPDATER",
            "[UPDATER] attempt=${attempt + 1}/${MAX_DOWNLOAD_RETRIES + 1} bytes=$totalBytesRead/$totalBytes range=$existingBytes- proto=$activeProtocol status=ok"
          )

          if (totalBytes <= 0L || lastEmittedPercent < 100) {
            val finalMB = String.format(Locale.US, "%.1f", totalBytesRead / (1024f * 1024f))
            onProgress(1f, finalMB, if (totalBytes > 0L) totalMBText else finalMB)
          }

          return@withContext Result.success(outputFile)
        }
      } catch (ce: CancellationException) {
        tempFile.delete()
        throw ce
      } catch (e: Exception) {
        if (!keepPartialOnError) {
          tempFile.delete()
        }
        lastError = e
        val partialBytes = if (tempFile.exists()) tempFile.length() else 0L
        if (attempt < MAX_DOWNLOAD_RETRIES && (retryableHttpError || isTransientDownloadError(e))) {
          val delayMs = RETRY_BASE_DELAY_MS shl attempt
          AppDiagnosticsLogger.log(
            "UPDATER",
            "[UPDATER] attempt=${attempt + 1}/${MAX_DOWNLOAD_RETRIES + 1} bytes=$partialBytes/-1 range=$partialBytes- proto=$activeProtocol err=${e.javaClass.simpleName} retryIn=${delayMs}ms"
          )
          delay(delayMs)
        } else {
          tempFile.delete()
          break
        }
      }
    }

    Result.failure(Exception("حدث خطأ أثناء تنزيل التحديث: ${lastError?.localizedMessage ?: "تعذر إكمال التنزيل"}"))
  }

  private fun isTransientDownloadError(e: Throwable): Boolean {
    if (e is SocketTimeoutException || e is SocketException || e is EOFException || e is InterruptedIOException) {
      return true
    }
    if (e is IOException) {
      val msg = e.message?.lowercase(Locale.US) ?: ""
      return msg.contains("reset") ||
        msg.contains("timeout") ||
        msg.contains("timed out") ||
        msg.contains("unexpected end") ||
        msg.contains("broken pipe") ||
        msg.contains("connection abort")
    }
    return false
  }

  @Suppress("DEPRECATION")
  private fun extractPrimarySigningSha256(pkgInfo: PackageInfo?): String {
    if (pkgInfo == null) return ""
    return try {
      val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val signingInfo = pkgInfo.signingInfo
        val signers = if (signingInfo != null) {
          if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
        } else null
        signers?.firstOrNull()?.toByteArray()
      } else {
        pkgInfo.signatures?.firstOrNull()?.toByteArray()
      }
      if (certBytes == null || certBytes.isEmpty()) return ""
      val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
      digest.joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) {
      ""
    }
  }

  @Suppress("DEPRECATION")
  private fun getInstalledPackageInfoWithSigning(): PackageInfo? {
    return try {
      val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
      } else {
        PackageManager.GET_SIGNATURES
      }
      context.packageManager.getPackageInfo(context.packageName, flags)
    } catch (_: Exception) {
      null
    }
  }

  fun getInstalledSigningSha256(): String {
    return extractPrimarySigningSha256(getInstalledPackageInfoWithSigning())
  }

  fun getShortFingerprint(fullSha256: String): String {
    if (fullSha256.isBlank()) return "غير متاح"
    val parts = fullSha256.split(":")
    return if (parts.size >= 8) {
      "${parts.take(4).joinToString(":")}…${parts.takeLast(4).joinToString(":")}"
    } else {
      fullSha256
    }
  }

  /**
   * Inspects the downloaded APK before invoking Android's PackageInstaller so we can
   * detect signature mismatches, versionCode downgrades, or corrupted archives cleanly.
   */
  @Suppress("DEPRECATION")
  fun inspectDownloadedApk(apkFile: File): ApkInstallCheckResult {
    val installedPkg = getInstalledPackageInfoWithSigning()
    val installedCode = if (installedPkg != null) PackageInfoCompat.getLongVersionCode(installedPkg) else 0L
    val installedSha = extractPrimarySigningSha256(installedPkg)
    val installedName = context.packageName

    if (!apkFile.exists() || apkFile.length() < 10_000L) {
      AppDiagnosticsLogger.log("AppUpdater", "Pre-install check failed: APK missing or too small (${apkFile.length()} bytes)", isError = true)
      return ApkInstallCheckResult(
        status = ApkInstallCheckStatus.CORRUPT_APK,
        installedVersionCode = installedCode,
        apkVersionCode = -1L,
        installedSha256 = installedSha,
        apkSha256 = "",
        installedPackageName = installedName,
        apkPackageName = "",
        warningMessageArabic = "ملف التحديث تالف أو لم يكتمل تنزيله بالكامل. أعد التنزيل مرة أخرى."
      )
    }

    val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      PackageManager.GET_SIGNING_CERTIFICATES
    } else {
      PackageManager.GET_SIGNATURES
    }

    val apkInfo = try {
      context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, archiveFlags)
    } catch (_: Exception) {
      null
    } ?: run {
      AppDiagnosticsLogger.log("AppUpdater", "Pre-install check failed: getPackageArchiveInfo returned null for ${apkFile.absolutePath}", isError = true)
      return ApkInstallCheckResult(
        status = ApkInstallCheckStatus.CORRUPT_APK,
        installedVersionCode = installedCode,
        apkVersionCode = -1L,
        installedSha256 = installedSha,
        apkSha256 = "",
        installedPackageName = installedName,
        apkPackageName = "",
        warningMessageArabic = "تعذر قراءة حزمة الـ APK المُنزّلة. قد يكون الملف غير مكتمل."
      )
    }

    val apkCode = PackageInfoCompat.getLongVersionCode(apkInfo)
    val apkName = apkInfo.packageName ?: ""
    val apkSha = extractPrimarySigningSha256(apkInfo)

    AppDiagnosticsLogger.log(
      "AppUpdater",
      "Pre-install check: installed=[$installedName code=$installedCode sha=${getShortFingerprint(installedSha)}] vs downloaded=[$apkName code=$apkCode sha=${getShortFingerprint(apkSha)}]"
    )

    if (apkName.isNotBlank() && apkName != installedName) {
      return ApkInstallCheckResult(
        status = ApkInstallCheckStatus.PACKAGE_MISMATCH,
        installedVersionCode = installedCode,
        apkVersionCode = apkCode,
        installedSha256 = installedSha,
        apkSha256 = apkSha,
        installedPackageName = installedName,
        apkPackageName = apkName,
        warningMessageArabic = "معرّف الحزمة في ملف التحديث ($apkName) لا يطابق التطبيق المثبت ($installedName)."
      )
    }

    if (apkCode in 1 until installedCode) {
      return ApkInstallCheckResult(
        status = ApkInstallCheckStatus.VERSION_DOWNGRADE,
        installedVersionCode = installedCode,
        apkVersionCode = apkCode,
        installedSha256 = installedSha,
        apkSha256 = apkSha,
        installedPackageName = installedName,
        apkPackageName = apkName,
        warningMessageArabic = "رقم الإصدار في ملف التحديث (code $apkCode) أقدم من الإصدار المثبت حالياً (code $installedCode). سيرفض أندرويد التثبيت فوق نسخة أحدث."
      )
    }

    if (installedSha.isNotBlank() && apkSha.isNotBlank() && !installedSha.equals(apkSha, ignoreCase = true)) {
      return ApkInstallCheckResult(
        status = ApkInstallCheckStatus.SIGNATURE_MISMATCH,
        installedVersionCode = installedCode,
        apkVersionCode = apkCode,
        installedSha256 = installedSha,
        apkSha256 = apkSha,
        installedPackageName = installedName,
        apkPackageName = apkName,
        warningMessageArabic = "توقيع ملف التحديث مختلف عن التوقيع المثبت حالياً! احفظ نسخة احتياطية بالأسفل، ثم احذف النسخة القديمة وثبّت هذه النسخة مرة واحدة فقط لتوحيد التوقيع في كل التحديثات القادمة."
      )
    }

    return ApkInstallCheckResult(
      status = ApkInstallCheckStatus.OK,
      installedVersionCode = installedCode,
      apkVersionCode = apkCode,
      installedSha256 = installedSha,
      apkSha256 = apkSha,
      installedPackageName = installedName,
      apkPackageName = apkName
    )
  }

  /**
   * Prompts the Android OS package installer to install the APK file.
   * Grants explicit FileProvider read URI permissions to all resolved installer activities
   * to prevent silent Android TV 9 / MIUI PackageInstaller rejections.
   */
  fun installApk(apkFile: File): Result<Unit> {
    return try {
      if (!apkFile.exists() || apkFile.length() == 0L) {
        return Result.failure(Exception("ملف التحديث غير موجود أو فارغ."))
      }

      val check = inspectDownloadedApk(apkFile)
      if (check.status == ApkInstallCheckStatus.CORRUPT_APK) {
        return Result.failure(Exception(check.warningMessageArabic))
      }

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        if (!context.packageManager.canRequestPackageInstalls()) {
          val permissionIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
          }
          context.startActivity(permissionIntent)
          return Result.failure(Exception("يرجى تفعيل خيار (السماح بتثبيت التطبيقات من هذا المصدر) من الشاشة التي ظهرت أمامك، ثم اضغط تثبيت مجدداً."))
        }
      }

      val apkUri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        apkFile
      )

      val installIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(apkUri, "application/vnd.android.package-archive")
        clipData = ClipData.newRawUri("AsserTV_Update.apk", apkUri)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
      }

      try {
        val resolvedInstallers = context.packageManager.queryIntentActivities(
          installIntent,
          PackageManager.MATCH_DEFAULT_ONLY
        )
        for (ri in resolvedInstallers) {
          context.grantUriPermission(
            ri.activityInfo.packageName,
            apkUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
          )
        }
      } catch (_: Exception) {
      }

      AppDiagnosticsLogger.log("AppUpdater", "Launching PackageInstaller for ${apkFile.name} (status=${check.status})")
      context.startActivity(installIntent)
      Result.success(Unit)
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("AppUpdater", "installApk failed: ${e.message}", isError = true)
      Result.failure(Exception("فشل فتح مثبت الحزم: ${e.localizedMessage}"))
    }
  }

  private fun extractGitHubOwnerRepo(input: String): Pair<String, String>? {
    val clean = input.trim()
      .removePrefix("https://")
      .removePrefix("http://")
      .removePrefix("github.com/")
      .removeSuffix(".git")
      .removeSuffix("/")

    val parts = clean.split("/")
    if (parts.size >= 2) {
      return Pair(parts[0].trim(), parts[1].trim())
    }
    return null
  }

  private fun compareVersions(tag: String, currentVer: String): Boolean {
    val cleanTag = tag.trim().lowercase().removePrefix("v").trim()
    val cleanCurrent = currentVer.trim().lowercase().removePrefix("v").trim()

    if (cleanTag == cleanCurrent) return false

    try {
      val tagParts = cleanTag.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
      val curParts = cleanCurrent.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }

      val maxLen = maxOf(tagParts.size, curParts.size)
      for (i in 0 until maxLen) {
        val t = tagParts.getOrElse(i) { 0 }
        val c = curParts.getOrElse(i) { 0 }
        if (t > c) return true
        if (t < c) return false
      }
    } catch (_: Exception) {}

    return cleanTag != cleanCurrent
  }
}
