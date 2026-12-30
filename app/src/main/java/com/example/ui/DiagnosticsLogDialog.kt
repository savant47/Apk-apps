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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.vector.ImageVector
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
  val mainListState = rememberLazyListState()

  var lastCrashLog by remember { mutableStateOf(AppDiagnosticsLogger.loadLastCrashLog(context)) }
  var lastBreadcrumbs by remember { mutableStateOf(AppDiagnosticsLogger.loadLastBreadcrumbs(context)) }
  var isCrashExpanded by remember { mutableStateOf(false) }
  var isBreadcrumbsExpanded by remember { mutableStateOf(false) }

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
        runCatching { mainListState.animateScrollToItem(0) }
      }.onFailure { err ->
        val statusOnly = err.message?.takeIf { it.startsWith("HTTP ") } ?: "HTTP 0"
        uploadQrError = statusOnly
        SafeToast.show(context, statusOnly, isLong = true)
        copyReportToClipboard()
        shareLogFileForTv()
        runCatching { mainListState.animateScrollToItem(0) }
      }
    }
  }

  val backFocusRequester = remember { FocusRequester() }
  val uploadQrFocusRequester = remember { FocusRequester() }

  val formattedCrashText = remember(lastCrashLog) {
    lastCrashLog?.let { AppDiagnosticsLogger.formatCrashLogWithExceptionFirst(it) }
  }
  val primaryCrashException = remember(formattedCrashText) {
    formattedCrashText?.let { AppDiagnosticsLogger.extractPrimaryCrashException(it) }
  }
  val crashLines = remember(formattedCrashText) {
    formattedCrashText?.lines().orEmpty()
  }
  val crashPreviewText = remember(crashLines) {
    val preview = crashLines.take(12).joinToString("\n")
    if (crashLines.size > 12) "$preview\n..." else preview
  }
  val crashChunks = remember(crashLines) {
    if (crashLines.isEmpty()) emptyList()
    else crashLines.chunked(12).map { it.joinToString("\n") }
  }

  val breadcrumbLines = remember(lastBreadcrumbs) {
    lastBreadcrumbs?.lines().orEmpty()
  }
  val breadcrumbPreviewText = remember(breadcrumbLines) {
    val preview = breadcrumbLines.takeLast(6).joinToString("\n")
    if (breadcrumbLines.size > 6) "...\n$preview" else preview
  }
  val breadcrumbChunks = remember(breadcrumbLines) {
    if (breadcrumbLines.isEmpty()) emptyList()
    else breadcrumbLines.chunked(10).map { it.joinToString("\n") }
  }

  val reversedLogs = remember(logs) { logs.reversed() }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    TvOverlayFocusTrap(
      initialFocusRequester = uploadQrFocusRequester,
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
          .widthIn(max = 960.dp)
          .align(Alignment.TopCenter)
      ) {
        AppFullScreenHeader(
          title = "سجل الأعطال والتشخيص",
          subtitle = "نسخ أو إرسال اللوج عبر QR",
          onBack = onDismiss,
          backButtonFocusRequester = backFocusRequester,
          testTag = "diagnostics_header"
        )

        // Pinned compact horizontal action bar directly under header:
        // Always visible on TV/Landscape and reachable with 1 D-Pad press regardless of crash height.
        BoxWithConstraints(
          modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Surface)
            .testTag("diagnostics_pinned_action_bar")
        ) {
          val isWide = maxWidth >= 520.dp
          if (isWide) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusGroup(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              DiagnosticsActionBarButton(
                text = if (isUploadingQr) "جاري الرفع..." else "رفع QR",
                icon = AppIcons.Globe,
                isPrimary = true,
                enabled = !isUploadingQr,
                onClick = { uploadAndShowQrCode() },
                modifier = Modifier
                  .weight(1.1f)
                  .focusRequester(uploadQrFocusRequester),
                testTag = "btn_upload_qr_log"
              )
              DiagnosticsActionBarButton(
                text = "نسخ اللوج",
                icon = AppIcons.Copy,
                onClick = { copyReportToClipboard() },
                modifier = Modifier.weight(1.1f),
                testTag = "btn_copy_diagnostics_log"
              )
              DiagnosticsActionBarButton(
                text = "مشاركة ملف",
                icon = AppIcons.Download,
                borderColor = AppColors.Accent,
                contentColor = AppColors.Accent,
                onClick = { shareLogFileForTv() },
                modifier = Modifier.weight(1.1f),
                testTag = "btn_share_log_file"
              )
              DiagnosticsActionBarButton(
                text = "مسح",
                icon = AppIcons.Trash,
                borderColor = AppColors.Danger,
                contentColor = AppColors.Danger,
                onClick = {
                  AppDiagnosticsLogger.clear()
                  SafeToast.show(context, "تم مسح سجل الأحداث")
                },
                modifier = Modifier.weight(0.8f),
                testTag = "btn_clear_diagnostics_log"
              )
            }
          } else {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .focusGroup(),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                DiagnosticsActionBarButton(
                  text = if (isUploadingQr) "جاري الرفع..." else "رفع QR",
                  icon = AppIcons.Globe,
                  isPrimary = true,
                  enabled = !isUploadingQr,
                  onClick = { uploadAndShowQrCode() },
                  modifier = Modifier
                    .weight(1f)
                    .focusRequester(uploadQrFocusRequester),
                  testTag = "btn_upload_qr_log"
                )
                DiagnosticsActionBarButton(
                  text = "نسخ اللوج",
                  icon = AppIcons.Copy,
                  onClick = { copyReportToClipboard() },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_copy_diagnostics_log"
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                DiagnosticsActionBarButton(
                  text = "مشاركة ملف",
                  icon = AppIcons.Download,
                  borderColor = AppColors.Accent,
                  contentColor = AppColors.Accent,
                  onClick = { shareLogFileForTv() },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_share_log_file"
                )
                DiagnosticsActionBarButton(
                  text = "مسح",
                  icon = AppIcons.Trash,
                  borderColor = AppColors.Danger,
                  contentColor = AppColors.Danger,
                  onClick = {
                    AppDiagnosticsLogger.clear()
                    SafeToast.show(context, "تم مسح سجل الأحداث")
                  },
                  modifier = Modifier.weight(0.75f),
                  testTag = "btn_clear_diagnostics_log"
                )
              }
            }
          }
        }
        HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

        // Single vertically scrollable D-Pad container (automatic bringIntoView on TV focus)
        LazyColumn(
          state = mainListState,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .universalVerticalMouseScroll(mainListState)
            .focusGroup(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          // 1. QR Upload Result or Error Card right under the pinned bar
          val shortUrl = uploadedPasteUrl
          if (!shortUrl.isNullOrBlank()) {
            item(key = "qr_upload_result") {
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
                    .padding(12.dp),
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
                          fontSize = 13.5.sp,
                          fontWeight = FontWeight.Bold,
                          fontFamily = FontFamily.Monospace,
                          textAlign = TextAlign.Center,
                          modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                      }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                      DiagnosticsActionBarButton(
                        text = "نسخ الرابط",
                        icon = AppIcons.Copy,
                        borderColor = AppColors.Accent,
                        contentColor = AppColors.Accent,
                        onClick = {
                          val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                          clipboard?.setPrimaryClip(ClipData.newPlainText("AsserTV Paste URL", shortUrl))
                          SafeToast.show(context, "تم نسخ الرابط")
                        }
                      )
                      DiagnosticsActionBarButton(
                        text = "إخفاء",
                        onClick = { uploadedPasteUrl = null }
                      )
                    }
                  }
                }
              }
            }
          } else if (!uploadQrError.isNullOrBlank()) {
            item(key = "qr_upload_error") {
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
                      text = "السجل الكامل متاح بالأسفل — يمكنك نسخه أو مشاركته مباشرة.",
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp
                    )
                  }
                  DiagnosticsActionBarButton(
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
          }

          // 2. Saved Fatal Crash Report Card (Exception-first + expandable full stacktrace chunks)
          val crashText = formattedCrashText
          if (!crashText.isNullOrBlank()) {
            item(key = "last_crash_header") {
              AppCardContainer(
                borderColor = AppColors.Danger,
                backgroundColor = AppColors.Surface,
                modifier = Modifier.testTag("last_crash_log_card")
              ) {
                Column(
                  modifier = Modifier.padding(10.dp),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        text = "آخر انهيار محفوظ (${crashLines.size} سطر)".toWesternDigits(),
                        color = AppColors.Danger,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                      )
                    }
                    Row(
                      horizontalArrangement = Arrangement.spacedBy(6.dp),
                      verticalAlignment = Alignment.CenterVertically
                    ) {
                      if (crashLines.size > 12) {
                        DiagnosticsActionBarButton(
                          text = if (isCrashExpanded) "طي التقرير" else "توسيع الكل",
                          icon = if (isCrashExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                          borderColor = AppColors.Accent,
                          contentColor = AppColors.Accent,
                          onClick = { isCrashExpanded = !isCrashExpanded },
                          testTag = "btn_toggle_crash_expand"
                        )
                      }
                      DiagnosticsActionBarButton(
                        text = "مسح الانهيار",
                        icon = AppIcons.Trash,
                        borderColor = AppColors.Danger,
                        contentColor = AppColors.Danger,
                        onClick = {
                          AppDiagnosticsLogger.clearLastCrashLog(context)
                          lastCrashLog = null
                          isCrashExpanded = false
                          SafeToast.show(context, "تم مسح سجل الانهيار")
                        },
                        testTag = "btn_clear_last_crash_log"
                      )
                    }
                  }

                  // Highlighted primary exception summary right at the top
                  if (!primaryCrashException.isNullOrBlank()) {
                    Box(
                      modifier = Modifier
                        .fillMaxWidth()
                        .clip(AppRadius.ButtonShape)
                        .background(AppColors.Danger.copy(alpha = 0.14f))
                        .border(1.dp, AppColors.Danger.copy(alpha = 0.65f), AppRadius.ButtonShape)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                          text = primaryCrashException,
                          color = AppColors.Danger,
                          fontSize = 12.sp,
                          fontWeight = FontWeight.Bold,
                          fontFamily = FontFamily.Monospace,
                          lineHeight = 17.sp,
                          modifier = Modifier.fillMaxWidth()
                        )
                      }
                    }
                  }

                  if (!isCrashExpanded) {
                    FocusableMonoLogBlock(
                      text = crashPreviewText,
                      textColor = AppColors.TextPrimary,
                      onClick = if (crashLines.size > 12) ({ isCrashExpanded = true }) else null,
                      testTag = "crash_log_preview_block"
                    )
                  }
                }
              }
            }

            if (isCrashExpanded) {
              itemsIndexed(
                items = crashChunks,
                key = { index, _ -> "crash_chunk_$index" }
              ) { index, chunkText ->
                FocusableMonoLogBlock(
                  text = chunkText,
                  textColor = AppColors.Danger,
                  borderColor = AppColors.Danger.copy(alpha = 0.45f),
                  label = if (index == 0) "التقرير الكامل (1/${crashChunks.size})" else "(${index + 1}/${crashChunks.size})",
                  testTag = "crash_log_chunk_$index"
                )
              }
            }
          }

          // 3. Persistent Breadcrumbs Card
          if (breadcrumbLines.isNotEmpty()) {
            item(key = "last_breadcrumbs_header") {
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
                      text = "آخر خطوات التشغيل (${breadcrumbLines.size})".toWesternDigits(),
                      color = AppColors.Accent,
                      fontSize = 13.5.sp,
                      fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                      if (breadcrumbLines.size > 6) {
                        DiagnosticsActionBarButton(
                          text = if (isBreadcrumbsExpanded) "طي" else "توسيع",
                          icon = if (isBreadcrumbsExpanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                          borderColor = AppColors.Accent,
                          contentColor = AppColors.Accent,
                          onClick = { isBreadcrumbsExpanded = !isBreadcrumbsExpanded }
                        )
                      }
                      DiagnosticsActionBarButton(
                        text = "مسح",
                        onClick = {
                          AppDiagnosticsLogger.clearLastBreadcrumbs(context)
                          lastBreadcrumbs = null
                          isBreadcrumbsExpanded = false
                          SafeToast.show(context, "تم المسح")
                        },
                        testTag = "btn_clear_breadcrumbs"
                      )
                    }
                  }
                  if (!isBreadcrumbsExpanded) {
                    FocusableMonoLogBlock(
                      text = breadcrumbPreviewText,
                      textColor = AppColors.TextSecondary,
                      onClick = if (breadcrumbLines.size > 6) ({ isBreadcrumbsExpanded = true }) else null
                    )
                  }
                }
              }
            }

            if (isBreadcrumbsExpanded) {
              itemsIndexed(
                items = breadcrumbChunks,
                key = { index, _ -> "breadcrumb_chunk_$index" }
              ) { _, chunkText ->
                FocusableMonoLogBlock(
                  text = chunkText,
                  textColor = AppColors.TextSecondary
                )
              }
            }
          }

          // 4. Live State Summary
          item(key = "live_state_summary") {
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
          }

          // 5. Live Log Section Header & Scrollable Items
          item(key = "live_logs_header") {
            Text(
              text = "أحداث التشغيل الحية (${reversedLogs.size})".toWesternDigits(),
              color = AppColors.TextSecondary,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
            )
          }

          if (reversedLogs.isEmpty()) {
            item(key = "live_logs_empty") {
              AppCardContainer(backgroundColor = AppColors.Surface) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                  contentAlignment = Alignment.Center
                ) {
                  AppStatusState(message = "لا توجد أحداث مسجلة بعد", icon = AppIcons.Bug)
                }
              }
            }
          } else {
            itemsIndexed(
              items = reversedLogs,
              key = { index, entry -> "live_log_${index}_${entry.timestamp}_${entry.tag}" }
            ) { _, entry ->
              val rowInteraction = remember { MutableInteractionSource() }
              val isFocused by rowInteraction.collectIsFocusedAsState()
              CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(AppRadius.ButtonShape)
                    .background(if (isFocused) AppColors.SurfaceAlt else AppColors.Surface)
                    .border(
                      width = if (isFocused) 1.5.dp else 1.dp,
                      color = if (isFocused) AppColors.AccentFocus else AppColors.Border,
                      shape = AppRadius.ButtonShape
                    )
                    .focusable(interactionSource = rowInteraction)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                  Text(
                    text = "${entry.timestamp} [${entry.tag}] ${entry.message}".toWesternDigits(),
                    color = if (entry.isError) AppColors.Danger else AppColors.TextPrimary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp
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

@Composable
private fun DiagnosticsActionBarButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  isPrimary: Boolean = false,
  enabled: Boolean = true,
  borderColor: Color = AppColors.Border,
  contentColor: Color = AppColors.TextPrimary,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val bgColor = when {
    !enabled -> AppColors.SurfaceAlt
    isPrimary -> if (isFocused) AppColors.AccentFocus else AppColors.Accent
    isFocused -> AppColors.SurfaceAlt
    else -> AppColors.Background
  }
  val resolvedContentColor = when {
    !enabled -> AppColors.TextSecondary
    isPrimary -> AppColors.OnAccent
    else -> contentColor
  }
  val resolvedBorderColor = when {
    isPrimary -> if (isFocused) AppColors.TextPrimary else AppColors.Accent
    isFocused -> AppColors.AccentFocus
    else -> borderColor
  }

  Surface(
    color = bgColor,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(if (isFocused) 2.dp else 1.dp, resolvedBorderColor),
    modifier = modifier
      .heightIn(min = 40.dp)
      .clip(AppRadius.ButtonShape)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .focusable(enabled = enabled, interactionSource = interactionSource)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center
    ) {
      if (icon != null) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = resolvedContentColor,
          modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
      }
      Text(
        text = text.toWesternDigits(),
        color = resolvedContentColor,
        fontSize = 12.5.sp,
        fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
private fun FocusableMonoLogBlock(
  text: String,
  textColor: Color,
  borderColor: Color = AppColors.Border,
  label: String? = null,
  onClick: (() -> Unit)? = null,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(AppRadius.ButtonShape)
      .background(AppColors.Background)
      .border(
        width = if (isFocused) 2.dp else 1.dp,
        color = if (isFocused) AppColors.AccentFocus else borderColor,
        shape = AppRadius.ButtonShape
      )
      .then(
        if (onClick != null) {
          Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
          )
        } else {
          Modifier
        }
      )
      .focusable(interactionSource = interactionSource)
      .padding(horizontal = 10.dp, vertical = 8.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    verticalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    if (!label.isNullOrBlank()) {
      Text(
        text = label.toWesternDigits(),
        color = AppColors.TextSecondary,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.SemiBold
      )
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Text(
        text = text,
        color = textColor,
        fontSize = 11.5.sp,
        fontFamily = FontFamily.Monospace,
        lineHeight = 16.sp,
        modifier = Modifier.fillMaxWidth()
      )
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
