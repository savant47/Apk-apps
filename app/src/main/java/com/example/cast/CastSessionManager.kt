package com.example.cast

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates email account identity, local TV receiver lifecycle, LAN auto-discovery,
 * last-linked TV auto-reconnect, and one-tap cast handoff across the app.
 */
class CastSessionManager private constructor(context: Context) {

  private val appContext = context.applicationContext
  val prefs = CastPreferences(appContext)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  private val _authAccountEmailFlow = MutableStateFlow("")
  private val _activeEmailFlow = MutableStateFlow("")
  val activeEmailFlow: StateFlow<String> = _activeEmailFlow.asStateFlow()

  private val _discoveredDevicesFlow = MutableStateFlow<List<CastDeviceInfo>>(emptyList())
  val discoveredDevicesFlow: StateFlow<List<CastDeviceInfo>> = _discoveredDevicesFlow.asStateFlow()

  private val _connectedDeviceFlow = MutableStateFlow<CastDeviceInfo?>(null)
  val connectedDeviceFlow: StateFlow<CastDeviceInfo?> = _connectedDeviceFlow.asStateFlow()

  private val _isScanningFlow = MutableStateFlow(false)
  val isScanningFlow: StateFlow<Boolean> = _isScanningFlow.asStateFlow()

  private val _statusMessageFlow = MutableStateFlow<String?>(null)
  val statusMessageFlow: StateFlow<String?> = _statusMessageFlow.asStateFlow()

  private val _remoteStatusFlow = MutableStateFlow(CastPlaybackStatus())
  val remoteStatusFlow: StateFlow<CastPlaybackStatus> = _remoteStatusFlow.asStateFlow()

  private val _showSheetFlow = MutableStateFlow(false)
  val showSheetFlow: StateFlow<Boolean> = _showSheetFlow.asStateFlow()

  private val _pendingCastRequestFlow = MutableStateFlow<CastPlayRequest?>(null)
  val pendingCastRequestFlow: StateFlow<CastPlayRequest?> = _pendingCastRequestFlow.asStateFlow()

  private val _isCastRemoteSessionActiveFlow = MutableStateFlow(false)
  val isCastRemoteSessionActiveFlow: StateFlow<Boolean> = _isCastRemoteSessionActiveFlow.asStateFlow()

  private var pendingOnCastDispatched: (() -> Unit)? = null

  val receiverServer = TvCastReceiverServer(
    context = appContext,
    activeEmailProvider = { _activeEmailFlow.value },
    deviceNameProvider = { prefs.deviceNameFlow.value }
  )

  val isReceiverRunningFlow: StateFlow<Boolean> = receiverServer.isRunningFlow
  val receiverErrorFlow: StateFlow<String?> = receiverServer.lastErrorFlow

  init {
    refreshActiveEmailAndReceiver()
  }

  fun syncAuthAccountEmail(rawAuthEmail: String?) {
    val cleanAuth = CastAccountIdentity.normalizeEmail(rawAuthEmail)
    _authAccountEmailFlow.value = cleanAuth
    refreshActiveEmailAndReceiver()
  }

  fun setStandaloneLinkEmail(rawEmail: String): Boolean {
    val clean = CastAccountIdentity.normalizeEmail(rawEmail)
    if (!CastAccountIdentity.isValidEmail(clean)) return false
    prefs.setLinkEmail(clean)
    refreshActiveEmailAndReceiver()
    return true
  }

  fun clearStandaloneLinkEmail() {
    prefs.clearLinkEmail()
    refreshActiveEmailAndReceiver()
  }

  fun setReceiverEnabled(enabled: Boolean) {
    prefs.setReceiverEnabled(enabled)
    refreshActiveEmailAndReceiver()
  }

  fun setDeviceName(name: String) {
    prefs.setDeviceName(name)
  }

  fun getActiveAccountToken(): String =
    CastAccountIdentity.computeAccountToken(_activeEmailFlow.value)

  private fun refreshActiveEmailAndReceiver() {
    val previousEmail = _activeEmailFlow.value
    val resolved = prefs.resolveActiveEmail(_authAccountEmailFlow.value)
    _activeEmailFlow.value = resolved

    if (resolved != previousEmail && previousEmail.isNotEmpty()) {
      // Account changed: clear any connection paired to the old account
      _connectedDeviceFlow.value = null
      _discoveredDevicesFlow.value = emptyList()
      _remoteStatusFlow.value = CastPlaybackStatus()
    }

    val shouldRunReceiver = prefs.receiverEnabledFlow.value && resolved.isNotEmpty()
    if (shouldRunReceiver) {
      receiverServer.start()
    } else {
      receiverServer.stop()
    }
  }

  fun openSheet(pendingRequest: CastPlayRequest? = null) {
    _statusMessageFlow.value = null
    if (pendingRequest != null) {
      _pendingCastRequestFlow.value = pendingRequest
    }
    _showSheetFlow.value = true

    val token = getActiveAccountToken()
    if (token.isNotEmpty()) {
      val connected = _connectedDeviceFlow.value
      if (connected != null && pendingRequest != null) {
        scope.launch {
          castToDeviceInternal(connected, token, pendingRequest)
        }
      } else if (connected == null) {
        startDiscovery(autoConnectIfSingle = false)
      }
    }
  }

  /**
   * One-tap "تشغيل على الشاشة": if already linked to a TV (or last linked TV responds on the
   * same email account), immediately sends /play and opens the Remote Control sheet.
   */
  fun castNowOrPrompt(
    request: CastPlayRequest,
    onToast: ((String) -> Unit)? = null,
    onCastDispatched: (() -> Unit)? = null
  ) {
    _statusMessageFlow.value = null
    _pendingCastRequestFlow.value = request
    pendingOnCastDispatched = onCastDispatched
    val token = getActiveAccountToken()
    if (token.isEmpty()) {
      _showSheetFlow.value = true
      onToast?.invoke("سجل الدخول بالإيميل أولاً لربط الشاشة تلقائياً")
      return
    }

    val existing = _connectedDeviceFlow.value
    if (existing != null) {
      _showSheetFlow.value = true
      scope.launch {
        val ok = castToDeviceInternal(existing, token, request)
        if (ok) {
          onToast?.invoke("جاري التشغيل على ${existing.deviceName}")
        } else {
          _connectedDeviceFlow.value = null
          startDiscovery(autoConnectIfSingle = true)
        }
      }
      return
    }

    _showSheetFlow.value = true
    scope.launch {
      // Fast auto-reconnect to last linked TV IP before full UDP sweep
      val lastIp = prefs.lastLinkedIpFlow.value
      val lastPort = prefs.lastLinkedPortFlow.value
      if (lastIp.isNotBlank()) {
        val ping = LanCastClient.pingDevice(lastIp, lastPort, token)
        val dev = ping.device
        if (dev != null) {
          _connectedDeviceFlow.value = dev
          prefs.saveLastLinkedDevice(dev)
          val ok = castToDeviceInternal(dev, token, request)
          if (ok) {
            onToast?.invoke("جاري التشغيل على ${dev.deviceName}")
            return@launch
          }
        }
      }
      startDiscovery(autoConnectIfSingle = true)
    }
  }

  fun dismissSheet() {
    _showSheetFlow.value = false
  }

  fun clearPendingCastRequest() {
    _pendingCastRequestFlow.value = null
    pendingOnCastDispatched = null
  }

  fun startDiscovery(autoConnectIfSingle: Boolean = false) {
    val token = getActiveAccountToken()
    if (token.isEmpty()) {
      _discoveredDevicesFlow.value = emptyList()
      return
    }
    if (_isScanningFlow.value) return
    _isScanningFlow.value = true
    _statusMessageFlow.value = null

    scope.launch {
      try {
        val devices = LanCastClient.discoverDevices(
          context = appContext,
          accountToken = token,
          lastLinkedIp = prefs.lastLinkedIpFlow.value,
          lastLinkedPort = prefs.lastLinkedPortFlow.value
        )
        _discoveredDevicesFlow.value = devices

        val pending = _pendingCastRequestFlow.value
        val lastIp = prefs.lastLinkedIpFlow.value
        val preferred = devices.firstOrNull { it.ip == lastIp }
        when {
          preferred != null && pending != null -> {
            connectToDevice(preferred)
          }
          autoConnectIfSingle && devices.size == 1 -> {
            connectToDevice(devices.first())
          }
          preferred != null && _connectedDeviceFlow.value == null && pending == null -> {
            // Auto-reconnect silently to last linked TV when discovered on the same account
            connectToDevice(preferred)
          }
        }
      } finally {
        _isScanningFlow.value = false
      }
    }
  }

  fun connectToDevice(device: CastDeviceInfo) {
    val token = getActiveAccountToken()
    if (token.isEmpty()) {
      _statusMessageFlow.value = "يرجى تسجيل الدخول بالإيميل أولاً"
      return
    }
    _connectedDeviceFlow.value = device
    prefs.saveLastLinkedDevice(device)
    _statusMessageFlow.value = null

    val pending = _pendingCastRequestFlow.value
    scope.launch {
      if (pending != null) {
        castToDeviceInternal(device, token, pending)
      }
      refreshRemoteStatus()
    }
  }

  fun connectManuallyByIp(rawIp: String) {
    val token = getActiveAccountToken()
    if (token.isEmpty()) {
      _statusMessageFlow.value = "يرجى تسجيل الدخول بالإيميل أولاً"
      return
    }
    _isScanningFlow.value = true
    _statusMessageFlow.value = null
    scope.launch {
      try {
        val outcome = LanCastClient.pingDevice(rawIp, CastProtocol.HTTP_SERVER_PORT, token)
        val dev = outcome.device
        if (dev != null) {
          _discoveredDevicesFlow.value = (listOf(dev) + _discoveredDevicesFlow.value)
            .distinctBy { it.endpointKey }
          connectToDevice(dev)
        } else {
          _statusMessageFlow.value = outcome.errorMessage.ifBlank { "تعذر الاتصال بالشاشة" }
        }
      } finally {
        _isScanningFlow.value = false
      }
    }
  }

  fun disconnect() {
    _connectedDeviceFlow.value = null
    _remoteStatusFlow.value = CastPlaybackStatus()
    _statusMessageFlow.value = null
    _isCastRemoteSessionActiveFlow.value = false
    CastPlaybackBridge.setPhoneScrobbleSuppressed(false)
  }

  /**
   * Direct Watch-Link Handover convenience helper: sends `watchPageUrl` + metadata immediately
   * without opening WebView or starting ExoPlayer on the phone.
   */
  fun castWatchLink(
    watchPageUrl: String,
    portalId: String,
    mediaType: String,
    title: String,
    seasonNumber: Int = 0,
    episodeNumber: Int = 0,
    traktId: Long = 0L,
    tmdbId: Long = 0L,
    preferredServerName: String = "",
    resumePositionMs: Long = 0L,
    seriesTitle: String = "",
    selectedQuality: String = "",
    onToast: ((String) -> Unit)? = null,
    onCastDispatched: (() -> Unit)? = null
  ) {
    val isSeries = mediaType.equals("tv", ignoreCase = true) ||
      mediaType.equals("series", ignoreCase = true)
    val req = CastPlayRequest(
      mediaUrl = "",
      watchPageUrl = watchPageUrl,
      portalId = portalId,
      mediaType = if (isSeries) "tv" else "movie",
      title = title,
      seriesTitle = seriesTitle.ifBlank { title },
      seasonNumber = if (isSeries) seasonNumber.coerceAtLeast(1) else 0,
      episodeNumber = if (isSeries) episodeNumber.coerceAtLeast(0) else 0,
      traktId = traktId,
      tmdbId = tmdbId,
      preferredServerName = preferredServerName,
      serverName = preferredServerName,
      resumePositionMs = resumePositionMs.coerceAtLeast(0L),
      startPositionMs = resumePositionMs.coerceAtLeast(0L),
      selectedQuality = selectedQuality
    )
    castNowOrPrompt(req, onToast = onToast, onCastDispatched = onCastDispatched)
  }

  private suspend fun castToDeviceInternal(
    device: CastDeviceInfo,
    token: String,
    request: CastPlayRequest
  ): Boolean {
    return when (val result = LanCastClient.sendPlay(device, token, request)) {
      is CastApiResult.Success -> {
        val dispatchedCb = pendingOnCastDispatched
        pendingOnCastDispatched = null
        _pendingCastRequestFlow.value = null
        _isCastRemoteSessionActiveFlow.value = true
        // Suppress phone-side Trakt scrobbling once handover succeeds (TV owns scrobbling now!)
        CastPlaybackBridge.setPhoneScrobbleSuppressed(true)
        _statusMessageFlow.value = "تم إرسال التشغيل إلى ${device.deviceName}"
        _showSheetFlow.value = true
        // Release phone-side local ExoPlayer/WebView only AFTER TV confirms HTTP 200 for /play
        try { dispatchedCb?.invoke() } catch (_: Throwable) {}
        refreshRemoteStatus()
        true
      }
      is CastApiResult.Error -> {
        _statusMessageFlow.value = result.message
        if (result.statusCode == 403) {
          _connectedDeviceFlow.value = null
          _isCastRemoteSessionActiveFlow.value = false
          CastPlaybackBridge.setPhoneScrobbleSuppressed(false)
        }
        false
      }
    }
  }

  suspend fun refreshRemoteStatus() {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    val status = LanCastClient.fetchStatus(device, token)
    if (status != null) {
      _remoteStatusFlow.value = status
    }
  }

  fun sendControl(action: CastControlAction, positionMs: Long = 0L, value: String = "") {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    scope.launch {
      val result = LanCastClient.sendControl(device, token, action, positionMs, value)
      if (result is CastApiResult.Error) {
        _statusMessageFlow.value = result.message
      } else {
        if (action == CastControlAction.STOP) {
          _isCastRemoteSessionActiveFlow.value = false
          CastPlaybackBridge.setPhoneScrobbleSuppressed(false)
        }
        refreshRemoteStatus()
      }
    }
  }

  fun sendDpad(key: CastDpadKey) {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    scope.launch {
      val result = LanCastClient.sendDpad(device, token, key)
      if (result is CastApiResult.Error) {
        _statusMessageFlow.value = result.message
      }
    }
  }

  fun sendRemoteKey(key: CastDpadKey) {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    scope.launch {
      val result = LanCastClient.sendRemoteCommand(device, token, CastRemoteCommand.Key(key))
      if (result is CastApiResult.Error) {
        _statusMessageFlow.value = result.message
      }
    }
  }

  fun sendRemoteVolume(action: CastRemoteCommand.Volume.VolumeAction) {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    scope.launch {
      val result = LanCastClient.sendRemoteCommand(device, token, CastRemoteCommand.Volume(action))
      if (result is CastApiResult.Error) {
        _statusMessageFlow.value = result.message
      } else {
        refreshRemoteStatus()
      }
    }
  }

  fun sendRemoteAction(action: CastRemoteCommand.Action.RemoteAction, query: String = "") {
    val device = _connectedDeviceFlow.value ?: return
    val token = getActiveAccountToken()
    if (token.isEmpty()) return
    scope.launch {
      val result = LanCastClient.sendRemoteCommand(
        device,
        token,
        CastRemoteCommand.Action(action, query.trim())
      )
      if (result is CastApiResult.Error) {
        _statusMessageFlow.value = result.message
      } else {
        refreshRemoteStatus()
      }
    }
  }

  companion object {
    @Volatile private var INSTANCE: CastSessionManager? = null

    fun getInstance(context: Context): CastSessionManager {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: CastSessionManager(context.applicationContext).also { INSTANCE = it }
      }
    }
  }
}
