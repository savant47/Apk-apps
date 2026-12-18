package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.data.AppDiagnosticsLogger
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagnosticsLogDialog(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val logs by AppDiagnosticsLogger.logsFlow.collectAsState()

  var lastCrashLog by remember { mutableStateOf(AppDiagnosticsLogger.loadLastCrashLog(context)) }
  var lastBreadcrumbs by remember { mutableStateOf(AppDiagnosticsLogger.loadLastBreadcrumbs(context)) }

  var isUploadingQr by remember { mutableStateOf(false) }
  var uploadedPasteUrl by remember { mutableStateOf<String?>(null) }
  var uploadQrError by remember { mutableStateOf<String?>(null) }

  BackHandler(onBack = onDismiss)

  fun copyReportToClipboard() {
    val report = AppDiagnosticsLogger.buildFullCopyableReport(context)
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("AsserTV Diagnostics Log", report))
    SafeToast.show(context, "تم نسخ تقرير الأعطال بالكامل", isLong = true)
  }

  fun shareLogFileForTv() {
    try {
      val logFile = AppDiagnosticsLogger.exportReportToCacheFile(context)
      val fileUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", logFile)
      val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, fileUri)
        putExtra(Intent.EXTRA_SUBJECT, "Asser TV Diagnostics & Crash Log")
        putExtra(Intent.EXTRA_TITLE, "asser_tv_log.txt")
        clipData = ClipData.newRawUri("asser_tv_log.txt", fileUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      val chooser = Intent.createChooser(shareIntent, "مشاركة ملف اللوج").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(chooser)
    } catch (e: Exception) {
      SafeToast.show(
        context,
        "تعذر فتح المشاركة: ${e.localizedMessage ?: "لا يوجد تطبيق مشاركة مثبت"}",
        isLong = true
      )
    }
  }

  fun uploadAndShowQrCode() {
    if (isUploadingQr) return
    isUploadingQr = true
    uploadQrError = null
    scope.launch {
      val fullReport = AppDiagnosticsLogger.buildFullCopyableReport(context)
      val result = AppDiagnosticsLogger.uploadReportToPasteRs(fullReport)
      isUploadingQr = false
      result.onSuccess { shortUrl ->
        uploadedPasteUrl = shortUrl
      }.onFailure { err ->
        val statusOnly = err.message?.takeIf { it.startsWith("HTTP ") } ?: "HTTP 0"
        uploadQrError = statusOnly
        SafeToast.show(context, statusOnly, isLong = true)
        copyReportToClipboard()
        shareLogFileForTv()
      }
    }
  }

  val backFocusRequester = remember { FocusRequester() }
  val copyLogFocusRequester = remember { FocusRequester() }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = copyLogFocusRequester,
      fallbackFocusRequester = backFocusRequester,
      modifier = modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
        .testTag("diagnostics_screen")
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 720.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "سجل الأعطال والتشخيص",
          subtitle = "نسخ أو إرسال اللوج عبر QR",
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "diagnostics_header"
        )

        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          // 1. Saved Fatal Crash Report Card
          val crashText = lastCrashLog
          if (!crashText.isNullOrBlank()) {
            AppCardContainer(
              borderColor = AppColors.Danger,
              backgroundColor = AppColors.Surface,
              modifier = Modifier.testTag("last_crash_log_card")
            ) {
              Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                  ) {
                    Icon(
                      imageVector = AppIcons.AlertCircle,
                      contentDescription = "تقرير آخر انهيار",
                      tint = AppColors.Danger,
                      modifier = Modifier.size(18.dp)
                    )
                    Text(
                      text = "آخر انهيار محفوظ",
                      color = AppColors.Danger,
                      fontSize = 14.sp,
                      fontWeight = FontWeight.Bold
                    )
                  }
                  AppOutlineButton(
                    text = "مسح",
                    icon = AppIcons.Trash,
                    borderColor = AppColors.Danger,
                    contentColor = AppColors.Danger,
                    onClick = {
                      AppDiagnosticsLogger.clearLastCrashLog(context)
                      lastCrashLog = null
                      SafeToast.show(context, "تم مسح سجل الانهيار")
                    },
                    testTag = "btn_clear_last_crash_log"
                  )
                }

                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp, max = 110.dp)
                    .clip(AppRadius.ButtonShape)
                    .background(AppColors.Background)
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState())
                ) {
                  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                      text = crashText,
                      color = AppColors.Danger,
                      fontSize = 11.5.sp,
                      fontFamily = FontFamily.Monospace,
                      lineHeight = 16.sp
                    )
                  }
                }
              }
            }
          }

          // 2. Persistent Breadcrumbs Card
          val breadcrumbText = lastBreadcrumbs
          if (!breadcrumbText.isNullOrBlank()) {
            AppCardContainer(
              borderColor = AppColors.Border,
              backgroundColor = AppColors.Surface,
              modifier = Modifier.testTag("last_breadcrumbs_card")
            ) {
              Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = "آخر خطوات التشغيل",
                    color = AppColors.Accent,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                  )
                  AppOutlineButton(
                    text = "مسح",
                    onClick = {
                      AppDiagnosticsLogger.clearLastBreadcrumbs(context)
                      lastBreadcrumbs = null
                      SafeToast.show(context, "تم المسح")
                    },
                    testTag = "btn_clear_breadcrumbs"
                  )
                }
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = 90.dp)
                    .clip(AppRadius.ButtonShape)
                    .background(AppColors.Background)
                    .padding(8.dp)
                    .verticalScroll(rememberScrollState())
                ) {
                  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                      text = breadcrumbText,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontFamily = FontFamily.Monospace,
                      lineHeight = 15.sp
                    )
                  }
                }
              }
            }
          }

          // 3. Action Buttons Row 1: Copy + Clear
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppPrimaryButton(
              text = "نسخ اللوج",
              icon = AppIcons.Copy,
              onClick = { copyReportToClipboard() },
              modifier = Modifier
                .weight(1f)
                .focusRequester(copyLogFocusRequester),
              testTag = "btn_copy_diagnostics_log"
            )
            AppOutlineButton(
              text = "مسح",
              icon = AppIcons.Trash,
              onClick = { AppDiagnosticsLogger.clear() },
              testTag = "btn_clear_diagnostics_log"
            )
          }

          // 4. Action Buttons Row 2: Share File + Upload QR
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            AppOutlineButton(
              text = "مشاركة ملف",
              icon = AppIcons.Download,
              borderColor = AppColors.Accent,
              contentColor = AppColors.Accent,
              onClick = { shareLogFileForTv() },
              modifier = Modifier.weight(1f),
              testTag = "btn_share_log_file"
            )
            AppPrimaryButton(
              text = if (isUploadingQr) "جاري الرفع..." else "رفع QR",
              icon = AppIcons.Globe,
              enabled = !isUploadingQr,
              onClick = { uploadAndShowQrCode() },
              modifier = Modifier.weight(1f),
              testTag = "btn_upload_qr_log"
            )
          }

          // 5. QR Upload Result Card
          val shortUrl = uploadedPasteUrl
          if (!shortUrl.isNullOrBlank()) {
            val qrImageBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = shortUrl) {
              value = withContext(Dispatchers.Default) {
                generateLocalQrBitmap(shortUrl, sizePx = 360)?.asImageBitmap()
              }
            }

            AppCardContainer(
              borderColor = AppColors.Accent,
              modifier = Modifier.testTag("qr_upload_result_card")
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
              ) {
                Box(
                  modifier = Modifier
                    .size(120.dp)
                    .clip(AppRadius.ButtonShape)
                    .background(Color.White)
                    .padding(6.dp),
                  contentAlignment = Alignment.Center
                ) {
                  val bmp = qrImageBitmap
                  if (bmp != null) {
                    Image(
                      bitmap = bmp,
                      contentDescription = "QR Code للرابط $shortUrl",
                      contentScale = ContentScale.Fit,
                      modifier = Modifier.size(108.dp)
                    )
                  } else {
                    CircularProgressIndicator(
                      color = AppColors.OnAccent,
                      strokeWidth = 2.dp,
                      modifier = Modifier.size(26.dp)
                    )
                  }
                }

                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  Text(
                    text = "امسح الكود بهاتفك",
                    color = AppColors.Success,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                  )
                  Surface(
                    color = AppColors.Background,
                    shape = AppRadius.ButtonShape,
                    border = BorderStroke(1.dp, AppColors.Border)
                  ) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                      Text(
                        text = shortUrl,
                        color = AppColors.Accent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(horizontal = 8.dp, vertical = 6.dp)
                      )
                    }
                  }
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppOutlineButton(
                      text = "نسخ",
                      borderColor = AppColors.Accent,
                      contentColor = AppColors.Accent,
                      onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("AsserTV Paste URL", shortUrl))
                        SafeToast.show(context, "تم نسخ الرابط")
                      }
                    )
                    AppOutlineButton(
                      text = "إخفاء",
                      onClick = { uploadedPasteUrl = null }
                    )
                  }
                }
              }
            }
          } else if (!uploadQrError.isNullOrBlank()) {
            AppCardContainer(
              borderColor = AppColors.Danger,
              backgroundColor = AppColors.Surface,
              modifier = Modifier.testTag("qr_upload_error_card")
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Icon(
                  imageVector = AppIcons.AlertCircle,
                  contentDescription = "فشل الرفع",
                  tint = AppColors.Danger,
                  modifier = Modifier.size(20.dp)
                )
                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                  Text(
                    text = uploadQrError.orEmpty().toWesternDigits(),
                    color = AppColors.Danger,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                  )
                  Text(
                    text = "السجل الكامل متاح بالأسفل — يمكنك نسخه مباشرة.",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp
                  )
                }
                AppOutlineButton(
                  text = "نسخ اللوج",
                  icon = AppIcons.Copy,
                  borderColor = AppColors.Accent,
                  contentColor = AppColors.Accent,
                  onClick = { copyReportToClipboard() },
                  testTag = "btn_copy_log_after_upload_error"
                )
              }
            }
          }

          // 6. Live State Summary
          AppCardContainer(backgroundColor = AppColors.Surface) {
            Column(
              modifier = Modifier.padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
              Text(
                text = "المشغل: ${AppDiagnosticsLogger.activePlayerMode}",
                color = AppColors.Success,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "السيرفر: ${AppDiagnosticsLogger.activeServerName.ifBlank { "افتراضي" }} · الدقة: ${AppDiagnosticsLogger.actualPlayingResolution}".toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "الجودات: ${AppDiagnosticsLogger.detectedQualitiesSummary}".toWesternDigits(),
                color = AppColors.Accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = "البث: ${AppDiagnosticsLogger.extractedStreamUrl.ifBlank { "—" }}",
                color = AppColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              if (AppDiagnosticsLogger.lastPlayerError != "لا توجد أخطاء") {
                Text(
                  text = "الخطأ: ${AppDiagnosticsLogger.lastPlayerError}",
                  color = AppColors.Danger,
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
          }

          // 7. Live Log List
          Surface(
            color = AppColors.Surface,
            shape = AppRadius.CardShape,
            border = BorderStroke(1.dp, AppColors.Border),
            modifier = Modifier
              .fillMaxWidth()
              .weight(1f)
          ) {
            if (logs.isEmpty()) {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AppStatusState(message = "لا توجد أحداث مسجلة بعد", icon = AppIcons.Bug)
              }
            } else {
              LazyColumn(
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
              ) {
                items(logs.reversed()) { entry ->
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(AppRadius.ButtonShape)
                      .background(AppColors.SurfaceAlt)
                      .padding(horizontal = 8.dp, vertical = 5.dp)
                  ) {
                    Text(
                      text = "${entry.timestamp} [${entry.tag}] ${entry.message}".toWesternDigits(),
                      color = if (entry.isError) AppColors.Danger else AppColors.TextPrimary,
                      fontSize = 12.sp,
                      fontFamily = FontFamily.Monospace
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
}

internal fun generateLocalQrBitmap(content: String, sizePx: Int = 360): Bitmap? {
  if (content.isBlank() || sizePx <= 0) return null
  return try {
    val hints = mapOf(
      EncodeHintType.MARGIN to 1,
      EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
      EncodeHintType.CHARACTER_SET to "UTF-8"
    )
    val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val width = bitMatrix.width
    val height = bitMatrix.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
      val offset = y * width
      for (x in 0 until width) {
        pixels[offset + x] = if (bitMatrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
      }
    }
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
      setPixels(pixels, 0, width, 0, 0, width, height)
    }
  } catch (_: Throwable) {
    null
  }
}
