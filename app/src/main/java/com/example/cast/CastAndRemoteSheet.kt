package com.example.cast

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.AppBottomSheetContainer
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
import kotlinx.coroutines.delay
import java.util.Locale

private const val NO_DEVICE_HINT =
  "تأكد من تسجيل الدخول بنفس الإيميل على الشاشة والهاتف على نفس شبكة الواي فاي (واستثنِ التطبيق من الـ VPN)."

/**
 * Unified Cast Discovery & Full TV Remote Control sheet (Arabic RTL, zero GMS).
 */
@Composable
fun CastAndRemoteSheet(
  castManager: CastSessionManager,
  hasAuthAccount: Boolean,
  onOpenAccountDialog: () -> Unit,
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val activeEmail by castManager.activeEmailFlow.collectAsState()
  val connectedDevice by castManager.connectedDeviceFlow.collectAsState()
  val discoveredDevices by castManager.discoveredDevicesFlow.collectAsState()
  val isScanning by castManager.isScanningFlow.collectAsState()
  val statusMessage by castManager.statusMessageFlow.collectAsState()
  val remoteStatus by castManager.remoteStatusFlow.collectAsState()
  val pendingRequest by castManager.pendingCastRequestFlow.collectAsState()
  val lastLinkedIp by castManager.prefs.lastLinkedIpFlow.collectAsState()

  var emailInput by remember { mutableStateOf(activeEmail) }
  var emailError by remember { mutableStateOf("") }
  var manualIpInput by remember { mutableStateOf(lastLinkedIp) }
  var isDraggingSeek by remember { mutableStateOf(false) }
  var dragSeekMs by remember { mutableFloatStateOf(0f) }
  // 0 = Standalone Wi-Fi Remote (default when no active cast request), 1 = Cast & Playback
  var connectedTab by remember(connectedDevice?.ip, pendingRequest != null) {
    mutableStateOf(if (pendingRequest != null) 1 else 0)
  }

  // Track foreground lifecycle so phone screen-off/backgrounding pauses ONLY the 1.5s UI polling
  // and NEVER disconnects or interrupts the independent TV playback.
  val lifecycleOwner = LocalLifecycleOwner.current
  var isAppInForeground by remember(lifecycleOwner) {
    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
  }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      isAppInForeground = when (event) {
        Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> true
        Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_PAUSE -> false
        else -> isAppInForeground
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  // Poll remote playback status lightly every 1.5s ONLY while sheet is open, connected, & foregrounded
  LaunchedEffect(connectedDevice?.endpointKey, isAppInForeground) {
    while (connectedDevice != null && isAppInForeground) {
      castManager.refreshRemoteStatus()
      delay(1500L)
    }
  }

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

  val sheetTitle = if (connectedDevice != null) "ريموت الشاشة" else "البث إلى الشاشة (واي فاي)"
  val sheetSubtitle = when {
    connectedDevice != null -> "${connectedDevice?.deviceName} • ${connectedDevice?.ip}"
    activeEmail.isNotBlank() -> "الحساب: ${CastAccountIdentity.maskEmail(activeEmail)}"
    else -> "ربط تلقائي عبر نفس الإيميل بدون Google"
  }

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    AppBottomSheetContainer(
      title = sheetTitle,
      subtitle = sheetSubtitle,
      onDismiss = onDismiss,
      testTag = "cast_remote_sheet"
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        // 1. Pending media indicator when opened via "تشغيل على الشاشة"
        val pending = pendingRequest
        if (pending != null) {
          AppCardContainer {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Icon(
                imageVector = CastIcons.Cast,
                contentDescription = null,
                tint = AppColors.Accent,
                modifier = Modifier.size(20.dp)
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = "جاهز للتشغيل على الشاشة",
                  color = AppColors.Accent,
                  fontSize = 11.5.sp,
                  fontWeight = FontWeight.Bold
                )
                Text(
                  text = pending.title.ifBlank { pending.mediaUrl }.toWesternDigits(),
                  color = AppColors.TextPrimary,
                  fontSize = 13.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
          }
        }

        // 2. Email Identity prompt (GMS-free) when no active email is set
        if (activeEmail.isBlank()) {
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Text(
                text = "ربط الأجهزة بالإيميل",
                color = AppColors.TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = "أدخل نفس البريد الإلكتروني على الهاتف والشاشة للعثور على الشاشة والتحكم بها تلقائياً عبر الواي فاي بدون خدمات Google.",
                color = AppColors.TextSecondary,
                fontSize = 12.5.sp
              )
              OutlinedTextField(
                value = emailInput,
                onValueChange = {
                  emailInput = it
                  emailError = ""
                },
                label = { Text("البريد الإلكتروني", fontSize = 13.sp) },
                placeholder = { Text("example@gmail.com", fontSize = 13.sp) },
                singleLine = true,
                isError = emailError.isNotBlank(),
                textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 14.sp),
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Email,
                  imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                  onDone = {
                    if (castManager.setStandaloneLinkEmail(emailInput)) {
                      SafeToast.show(context, "تم تفعيل الربط بالإيميل")
                      castManager.startDiscovery(autoConnectIfSingle = false)
                    } else {
                      emailError = "يرجى إدخال بريد إلكتروني صحيح"
                    }
                  }
                ),
                colors = fieldColors,
                shape = AppRadius.ButtonShape,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("cast_email_input")
              )
              if (emailError.isNotBlank()) {
                Text(
                  text = emailError,
                  color = AppColors.Danger,
                  fontSize = 12.sp
                )
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                AppPrimaryButton(
                  text = "تفعيل الربط",
                  icon = AppIcons.Check,
                  onClick = {
                    if (castManager.setStandaloneLinkEmail(emailInput)) {
                      SafeToast.show(context, "تم تفعيل الربط بالإيميل")
                      castManager.startDiscovery(autoConnectIfSingle = false)
                    } else {
                      emailError = "يرجى إدخال بريد إلكتروني صحيح"
                    }
                  },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_cast_link_email"
                )
                AppOutlineButton(
                  text = "تسجيل حساب",
                  icon = AppIcons.User,
                  onClick = {
                    onDismiss()
                    onOpenAccountDialog()
                  },
                  testTag = "btn_cast_open_account"
                )
              }
            }
          }
          return@Column
        }

        // Inline status/error banner
        if (!statusMessage.isNullOrBlank()) {
          Surface(
            color = AppColors.AccentSubtle,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(1.dp, AppColors.Accent),
            modifier = Modifier.fillMaxWidth()
          ) {
            Text(
              text = statusMessage.orEmpty().toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 12.5.sp,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
          }
        }

        val activeDevice = connectedDevice
        if (activeDevice == null) {
          // ===================================================================
          // DISCOVERY & PAIRING VIEW
          // ===================================================================
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            AppGroupLabel(text = "الشاشات المتاحة بنفس الحساب")
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              if (isScanning) {
                CircularProgressIndicator(
                  color = AppColors.Accent,
                  strokeWidth = 2.dp,
                  modifier = Modifier.size(16.dp)
                )
              }
              AppOutlineButton(
                text = if (isScanning) "جاري البحث..." else "إعادة البحث",
                icon = AppIcons.Refresh,
                enabled = !isScanning,
                onClick = { castManager.startDiscovery(autoConnectIfSingle = false) },
                testTag = "btn_cast_rescan"
              )
            }
          }

          if (discoveredDevices.isEmpty() && !isScanning) {
            AppCardContainer {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Icon(
                  imageVector = CastIcons.Wifi,
                  contentDescription = null,
                  tint = AppColors.TextSecondary,
                  modifier = Modifier.size(30.dp)
                )
                Text(
                  text = "لم يتم العثور على شاشة متصلة بنفس الحساب",
                  color = AppColors.TextPrimary,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center
                )
                Text(
                  text = NO_DEVICE_HINT,
                  color = AppColors.TextSecondary,
                  fontSize = 12.sp,
                  textAlign = TextAlign.Center
                )
              }
            }
          } else if (discoveredDevices.isNotEmpty()) {
            AppCardContainer {
              discoveredDevices.forEachIndexed { idx, device ->
                val isLast = idx == discoveredDevices.lastIndex
                val subtitle = buildString {
                  append("${device.ip}:${device.port}")
                  if (device.nowPlaying.isNotBlank()) {
                    append(" • ")
                    append(device.nowPlaying)
                  }
                }
                AppListRow(
                  icon = AppIcons.Tv,
                  iconTint = AppColors.Accent,
                  title = device.deviceName,
                  subtitle = subtitle.toWesternDigits(),
                  badgeText = if (device.ip == lastLinkedIp) "آخر شاشة" else "ربط",
                  showDivider = !isLast,
                  onClick = { castManager.connectToDevice(device) },
                  testTag = "cast_device_row_$idx"
                )
              }
            }
          }

          // Manual IP fallback (still strictly verified by X-Account-Token on the TV!)
          AppGroupLabel(text = "اتصال يدوي بعنوان IP (اختياري)")
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                OutlinedTextField(
                  value = manualIpInput,
                  onValueChange = { manualIpInput = it },
                  label = { Text("IP الشاشة", fontSize = 12.5.sp) },
                  placeholder = { Text("192.168.1.100", fontSize = 13.sp) },
                  singleLine = true,
                  textStyle = TextStyle(color = AppColors.TextPrimary, fontSize = 14.sp),
                  keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                  ),
                  keyboardActions = KeyboardActions(
                    onDone = { castManager.connectManuallyByIp(manualIpInput) }
                  ),
                  colors = fieldColors,
                  shape = AppRadius.ButtonShape,
                  modifier = Modifier
                    .weight(1f)
                    .testTag("cast_manual_ip_input")
                )
                AppPrimaryButton(
                  text = "اتصال",
                  enabled = !isScanning && manualIpInput.isNotBlank(),
                  onClick = { castManager.connectManuallyByIp(manualIpInput) },
                  testTag = "btn_cast_manual_connect"
                )
              }
              Text(
                text = "يتم التحقق تلقائياً من تطابق الإيميل (${CastAccountIdentity.maskEmail(activeEmail)}) قبل السماح بالتحكم.",
                color = AppColors.TextSecondary,
                fontSize = 11.5.sp
              )
            }
          }

          if (!hasAuthAccount) {
            AppOutlineButton(
              text = "تغيير الإيميل المرتبط",
              icon = AppIcons.Mail,
              onClick = { castManager.clearStandaloneLinkEmail() },
              modifier = Modifier.fillMaxWidth(),
              testTag = "btn_cast_clear_email"
            )
          }
        } else {
          // ===================================================================
          // 2-TAB SWITCHER: Standalone Remote (بدون بث) vs Cast & Playback
          // ===================================================================
          val connected = connectedDevice!!
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            if (connectedTab == 0) {
              AppPrimaryButton(
                text = "الريموت (بدون بث)",
                onClick = { connectedTab = 0 },
                modifier = Modifier.weight(1f),
                testTag = "tab_cast_standalone_remote"
              )
              AppOutlineButton(
                text = "البث والتشغيل",
                onClick = { connectedTab = 1 },
                modifier = Modifier.weight(1f),
                testTag = "tab_cast_playback"
              )
            } else {
              AppOutlineButton(
                text = "الريموت (بدون بث)",
                onClick = { connectedTab = 0 },
                modifier = Modifier.weight(1f),
                testTag = "tab_cast_standalone_remote"
              )
              AppPrimaryButton(
                text = "البث والتشغيل",
                onClick = { connectedTab = 1 },
                modifier = Modifier.weight(1f),
                testTag = "tab_cast_playback"
              )
            }
          }

          if (connectedTab == 0) {
            CastRemotePanel(
              device = connected,
              remoteStatus = remoteStatus,
              onDisconnect = { castManager.disconnect() },
              onSendKey = { key -> castManager.sendRemoteKey(key) },
              onSendVolume = { vol -> castManager.sendRemoteVolume(vol) },
              onSendAction = { action, q -> castManager.sendRemoteAction(action, q) },
              onSendControl = { ctrl -> castManager.sendControl(ctrl) }
            )
          } else {
          // ===================================================================
          // REMOTE CONTROL VIEW (البث والتشغيل)
          // ===================================================================
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  modifier = Modifier.weight(1f)
                ) {
                  Icon(
                    imageVector = AppIcons.Tv,
                    contentDescription = null,
                    tint = AppColors.Success,
                    modifier = Modifier.size(20.dp)
                  )
                  Column {
                    Text(
                      text = activeDevice.deviceName,
                      color = AppColors.TextPrimary,
                      fontSize = 14.sp,
                      fontWeight = FontWeight.Bold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                    Text(
                      text = "الحساب: ${CastAccountIdentity.maskEmail(activeEmail)} • ${activeDevice.ip}".toWesternDigits(),
                      color = AppColors.TextSecondary,
                      fontSize = 11.5.sp,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis
                    )
                  }
                }
                AppOutlineButton(
                  text = "فصل",
                  borderColor = AppColors.Danger,
                  contentColor = AppColors.Danger,
                  onClick = { castManager.disconnect() },
                  testTag = "btn_remote_disconnect"
                )
              }

              HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

              Text(
                text = remoteStatus.title.ifBlank { "لا يوجد محتوى قيد التشغيل حالياً" }.toWesternDigits(),
                color = if (remoteStatus.title.isNotBlank()) AppColors.TextPrimary else AppColors.TextSecondary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )

              if (remoteStatus.isRecovering || remoteStatus.recoveryStatusMessage.isNotBlank()) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  modifier = Modifier.fillMaxWidth()
                ) {
                  if (remoteStatus.isRecovering) {
                    CircularProgressIndicator(
                      color = AppColors.Accent,
                      strokeWidth = 2.dp,
                      modifier = Modifier.size(14.dp)
                    )
                  }
                  Text(
                    text = remoteStatus.recoveryStatusMessage.ifBlank { "جارٍ تجهيز البث على الشاشة..." }.toWesternDigits(),
                    color = AppColors.Accent,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }

              val statusMeta = buildString {
                if (remoteStatus.activeServerName.isNotBlank()) append("سيرفر: ${remoteStatus.activeServerName}")
                if (remoteStatus.selectedQuality.isNotBlank()) {
                  if (isNotEmpty()) append(" • ")
                  val qLabel = when (remoteStatus.selectedQuality.lowercase()) {
                    "lowest" -> "توفير"
                    "auto" -> "تلقائي"
                    else -> "${remoteStatus.selectedQuality.removeSuffix("p")}p"
                  }
                  append("الجودة: $qLabel")
                }
                if (remoteStatus.subtitleLabel.isNotBlank()) {
                  if (isNotEmpty()) append(" • ")
                  append("ترجمة: ${remoteStatus.subtitleLabel}")
                }
              }
              if (statusMeta.isNotBlank()) {
                Text(
                  text = statusMeta.toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 11.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }

              val durationMs = remoteStatus.durationMs.coerceAtLeast(0L)
              val displayPosMs = if (isDraggingSeek) dragSeekMs.toLong() else remoteStatus.positionMs
              if (durationMs > 0L) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                  Column(modifier = Modifier.fillMaxWidth()) {
                    Slider(
                      value = displayPosMs.coerceIn(0L, durationMs).toFloat(),
                      onValueChange = {
                        isDraggingSeek = true
                        dragSeekMs = it
                      },
                      onValueChangeFinished = {
                        val target = dragSeekMs.toLong().coerceIn(0L, durationMs)
                        isDraggingSeek = false
                        castManager.sendControl(CastControlAction.SEEK_TO, target)
                      },
                      valueRange = 0f..durationMs.toFloat(),
                      colors = SliderDefaults.colors(
                        thumbColor = AppColors.Accent,
                        activeTrackColor = AppColors.Accent,
                        inactiveTrackColor = AppColors.SurfaceAlt
                      ),
                      modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                      Text(
                        text = formatCastTime(displayPosMs).toWesternDigits(),
                        color = AppColors.TextSecondary,
                        fontSize = 11.5.sp
                      )
                      Text(
                        text = formatCastTime(durationMs).toWesternDigits(),
                        color = AppColors.TextSecondary,
                        fontSize = 11.5.sp
                      )
                    }
                  }
                }
              }
            }
          }

          // Playback control bar
          AppGroupLabel(text = "التحكم في التشغيل")
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            RemoteTileButton(
              icon = AppIcons.Replay,
              label = "-10ث",
              onClick = { castManager.sendControl(CastControlAction.SEEK_BACKWARD) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_seek_back"
            )
            RemoteTileButton(
              icon = if (remoteStatus.isPlaying) CastIcons.Pause else AppIcons.Play,
              label = if (remoteStatus.isPlaying) "إيقاف مؤقت" else "تشغيل",
              isPrimary = true,
              onClick = { castManager.sendControl(CastControlAction.PLAY_PAUSE) },
              modifier = Modifier.weight(1.3f),
              testTag = "btn_remote_play_pause"
            )
            RemoteTileButton(
              icon = AppIcons.SkipNext,
              label = "+10ث",
              onClick = { castManager.sendControl(CastControlAction.SEEK_FORWARD) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_seek_fwd"
            )
            RemoteTileButton(
              icon = CastIcons.Stop,
              label = "إيقاف",
              tint = AppColors.Danger,
              onClick = { castManager.sendControl(CastControlAction.STOP) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_stop"
            )
          }

          // Volume controls
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            RemoteTileButton(
              icon = AppIcons.Minus,
              label = "خفض الصوت",
              onClick = { castManager.sendControl(CastControlAction.VOLUME_DOWN) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_vol_down"
            )
            RemoteTileButton(
              icon = if (remoteStatus.isMuted) AppIcons.VolumeOff else AppIcons.VolumeOn,
              label = if (remoteStatus.isMuted) "إلغاء الكتم" else "كتم",
              tint = if (remoteStatus.isMuted) AppColors.Danger else AppColors.TextPrimary,
              onClick = { castManager.sendControl(CastControlAction.MUTE) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_mute"
            )
            RemoteTileButton(
              icon = AppIcons.Plus,
              label = "رفع الصوت",
              onClick = { castManager.sendControl(CastControlAction.VOLUME_UP) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_vol_up"
            )
          }

          // Quick TV Remote Actions: Subtitles, Next Episode, Manual Mark Watched
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            RemoteTileButton(
              icon = AppIcons.Subtitles,
              label = "الترجمة",
              tint = if (remoteStatus.subtitleLabel.isNotBlank()) AppColors.Accent else AppColors.TextPrimary,
              onClick = { castManager.sendControl(CastControlAction.TOGGLE_SUBTITLES) },
              modifier = Modifier.weight(1f),
              testTag = "btn_remote_subtitles"
            )
            RemoteTileButton(
              icon = AppIcons.Check,
              label = if (remoteStatus.isWatched) "✓ تمت المشاهدة" else "تمت المشاهدة",
              tint = if (remoteStatus.isWatched) AppColors.Success else AppColors.TextPrimary,
              onClick = { castManager.sendControl(CastControlAction.MARK_WATCHED) },
              modifier = Modifier.weight(1.25f),
              testTag = "btn_remote_mark_watched"
            )
            if (remoteStatus.hasNextEpisode) {
              RemoteTileButton(
                icon = AppIcons.SkipNext,
                label = "الحلقة التالية",
                tint = AppColors.Accent,
                onClick = { castManager.sendControl(CastControlAction.NEXT_EPISODE) },
                modifier = Modifier.weight(1.1f),
                testTag = "btn_remote_next_episode"
              )
            }
          }

          // TV Server Switcher (populated live from TV's own scrape)
          if (remoteStatus.availableServers.isNotEmpty()) {
            AppGroupLabel(text = "سيرفرات الشاشة")
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              remoteStatus.availableServers.forEachIndexed { idx, srv ->
                val isSelected = idx == remoteStatus.activeServerIndex ||
                  (remoteStatus.activeServerName.isNotBlank() && srv.name.equals(remoteStatus.activeServerName, ignoreCase = true))
                Surface(
                  onClick = {
                    castManager.sendControl(
                      action = CastControlAction.SELECT_SERVER,
                      value = idx.toString()
                    )
                  },
                  color = if (isSelected) AppColors.AccentSubtle else AppColors.Surface,
                  shape = AppRadius.PillShape,
                  border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) AppColors.Accent else AppColors.Border
                  ),
                  modifier = Modifier.testTag("btn_remote_server_$idx")
                ) {
                  Text(
                    text = srv.name.toWesternDigits(),
                    color = if (isSelected) AppColors.Accent else AppColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                  )
                }
              }
            }
          }

          // TV Quality Switcher (synced from ExoPlayerTracks on the TV)
          if (remoteStatus.detectedQualities.isNotEmpty() || remoteStatus.title.isNotBlank()) {
            AppGroupLabel(text = "جودة الشاشة")
            val qualityChoices = remember(remoteStatus.detectedQualities) {
              val list = mutableListOf<Pair<String, String>>()
              list.add("lowest" to "توفير")
              list.add("auto" to "تلقائي")
              remoteStatus.detectedQualities.forEach { q ->
                val id = q.lowercase().removeSuffix("p").trim()
                if (id.isNotBlank() && id != "auto" && id != "lowest") {
                  list.add(id to "${id}p")
                }
              }
              list.distinctBy { it.first }
            }
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              qualityChoices.forEach { (qId, qLabel) ->
                val normalizedCurrent = remoteStatus.selectedQuality.lowercase().removeSuffix("p").trim()
                val isSelected = normalizedCurrent == qId || (normalizedCurrent.isBlank() && qId == "auto")
                Surface(
                  onClick = {
                    castManager.sendControl(
                      action = CastControlAction.SELECT_QUALITY,
                      value = qId
                    )
                  },
                  color = if (isSelected) AppColors.AccentSubtle else AppColors.Surface,
                  shape = AppRadius.PillShape,
                  border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) AppColors.Accent else AppColors.Border
                  ),
                  modifier = Modifier.testTag("btn_remote_quality_$qId")
                ) {
                  Text(
                    text = qLabel.toWesternDigits(),
                    color = if (isSelected) AppColors.Accent else AppColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                  )
                }
              }
            }
          }

          // Crisp D-Pad navigation pad
          AppGroupLabel(text = "أزرار التنقل (D-Pad)")
          AppCardContainer {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 12.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              DpadButton(
                icon = AppIcons.ChevronUp,
                label = "أعلى",
                onClick = { castManager.sendDpad(CastDpadKey.UP) },
                testTag = "btn_remote_dpad_up"
              )
              CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  DpadButton(
                    icon = AppIcons.ChevronLeft,
                    label = "يسار",
                    onClick = { castManager.sendDpad(CastDpadKey.LEFT) },
                    testTag = "btn_remote_dpad_left"
                  )
                  Surface(
                    onClick = { castManager.sendDpad(CastDpadKey.CENTER) },
                    shape = AppRadius.PillShape,
                    color = AppColors.Accent,
                    modifier = Modifier
                      .size(66.dp)
                      .testTag("btn_remote_dpad_ok")
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Text(
                        text = "OK",
                        color = AppColors.OnAccent,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                      )
                    }
                  }
                  DpadButton(
                    icon = AppIcons.ChevronRight,
                    label = "يمين",
                    onClick = { castManager.sendDpad(CastDpadKey.RIGHT) },
                    testTag = "btn_remote_dpad_right"
                  )
                }
              }
              DpadButton(
                icon = AppIcons.ChevronDown,
                label = "أسفل",
                onClick = { castManager.sendDpad(CastDpadKey.DOWN) },
                testTag = "btn_remote_dpad_down"
              )

              Spacer(modifier = Modifier.height(4.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                AppOutlineButton(
                  text = "رجوع",
                  icon = AppIcons.ArrowRight,
                  onClick = { castManager.sendDpad(CastDpadKey.BACK) },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_remote_back"
                )
                AppOutlineButton(
                  text = "الرئيسية",
                  icon = AppIcons.Home,
                  onClick = { castManager.sendDpad(CastDpadKey.HOME) },
                  modifier = Modifier.weight(1f),
                  testTag = "btn_remote_home"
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
private fun RemoteTileButton(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isPrimary: Boolean = false,
  tint: androidx.compose.ui.graphics.Color = AppColors.TextPrimary,
  testTag: String = ""
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val bg = when {
    isPrimary -> AppColors.Accent
    isFocused -> AppColors.SurfaceAlt
    else -> AppColors.Surface
  }
  val contentColor = if (isPrimary) AppColors.OnAccent else tint

  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = bg,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.TextPrimary
        isPrimary -> AppColors.Accent
        else -> AppColors.Border
      }
    ),
    modifier = modifier
      .heightIn(min = 56.dp)
      .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = contentColor,
        modifier = Modifier.size(20.dp)
      )
      Spacer(modifier = Modifier.height(3.dp))
      Text(
        text = label.toWesternDigits(),
        color = contentColor,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

@Composable
private fun DpadButton(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = if (isFocused) AppColors.AccentSubtle else AppColors.Background,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) AppColors.AccentFocus else AppColors.Border
    ),
    modifier = Modifier
      .size(width = 76.dp, height = 48.dp)
      .testTag(testTag)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (isFocused) AppColors.Accent else AppColors.TextPrimary,
        modifier = Modifier.size(24.dp)
      )
    }
  }
}

private fun formatCastTime(positionMs: Long): String {
  val totalSec = (positionMs.coerceAtLeast(0L) / 1000L)
  val hours = totalSec / 3600L
  val minutes = (totalSec % 3600L) / 60L
  val seconds = totalSec % 60L
  return if (hours > 0L) {
    String.format(Locale.ENGLISH, "%d:%02d:%02d", hours, minutes, seconds)
  } else {
    String.format(Locale.ENGLISH, "%02d:%02d", minutes, seconds)
  }
}
