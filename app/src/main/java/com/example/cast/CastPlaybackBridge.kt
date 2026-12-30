package com.example.cast

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import com.example.AppRuntimeMemoryGuard
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocalPlaybackSnapshot(
  val isPlaying: Boolean = false,
  val title: String = "",
  val mediaUrl: String = "",
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val watchPageUrl: String = "",
  val portalId: String = "",
  val mediaType: String = "",
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  val activeServerName: String = "",
  val activeServerIndex: Int = -1,
  val availableServers: List<CastAlternativeServer> = emptyList(),
  val selectedQuality: String = "",
  val detectedQualities: List<String> = emptyList(),
  val hasNextEpisode: Boolean = false,
  val nextEpisodeTitle: String = "",
  val isWatched: Boolean = false,
  val subtitleLabel: String = "",
  val isRecovering: Boolean = false,
  val recoveryStatusMessage: String = ""
)

data class IncomingControlCommand(
  val action: CastControlAction,
  val positionMs: Long = 0L,
  val value: String = "",
  val timestampMs: Long = System.currentTimeMillis()
)

/**
 * In-process bridge connecting the background LAN Receiver server to the foreground
 * MainScreen, NativeTvExoPlayer, AudioManager, and Activity key event dispatcher.
 */
object CastPlaybackBridge {
  private val mainHandler = Handler(Looper.getMainLooper())

  private val _localPlaybackFlow = MutableStateFlow(LocalPlaybackSnapshot())
  val localPlaybackFlow: StateFlow<LocalPlaybackSnapshot> = _localPlaybackFlow.asStateFlow()

  private val _incomingPlayRequests = MutableSharedFlow<CastPlayRequest>(extraBufferCapacity = 4)
  val incomingPlayRequests: SharedFlow<CastPlayRequest> = _incomingPlayRequests.asSharedFlow()

  private val _incomingControlCommands = MutableSharedFlow<IncomingControlCommand>(extraBufferCapacity = 16)
  val incomingControlCommands: SharedFlow<IncomingControlCommand> = _incomingControlCommands.asSharedFlow()

  /**
   * When true on the phone, local Trakt scrobbling is suppressed so the phone never sends
   * duplicate `/scrobble/start` or `/scrobble/stop` events alongside the TV.
   */
  private val _isPhoneScrobbleSuppressedFlow = MutableStateFlow(false)
  val isPhoneScrobbleSuppressedFlow: StateFlow<Boolean> = _isPhoneScrobbleSuppressedFlow.asStateFlow()

  fun setPhoneScrobbleSuppressed(suppressed: Boolean) {
    _isPhoneScrobbleSuppressedFlow.value = suppressed
  }

  fun updateLocalPlayback(
    isPlaying: Boolean,
    title: String,
    mediaUrl: String,
    positionMs: Long,
    durationMs: Long
  ) {
    val cur = _localPlaybackFlow.value
    _localPlaybackFlow.value = cur.copy(
      isPlaying = isPlaying,
      title = title.ifBlank { cur.title },
      mediaUrl = mediaUrl.ifBlank { cur.mediaUrl },
      positionMs = positionMs.coerceAtLeast(0L),
      durationMs = durationMs.coerceAtLeast(0L)
    )
  }

  fun updateLocalPlaybackMeta(
    title: String? = null,
    watchPageUrl: String? = null,
    portalId: String? = null,
    mediaType: String? = null,
    seasonNumber: Int? = null,
    episodeNumber: Int? = null,
    activeServerName: String? = null,
    activeServerIndex: Int? = null,
    availableServers: List<CastAlternativeServer>? = null,
    selectedQuality: String? = null,
    detectedQualities: List<String>? = null,
    hasNextEpisode: Boolean? = null,
    nextEpisodeTitle: String? = null,
    isWatched: Boolean? = null,
    subtitleLabel: String? = null,
    isRecovering: Boolean? = null,
    recoveryStatusMessage: String? = null
  ) {
    val cur = _localPlaybackFlow.value
    _localPlaybackFlow.value = cur.copy(
      title = title ?: cur.title,
      watchPageUrl = watchPageUrl ?: cur.watchPageUrl,
      portalId = portalId ?: cur.portalId,
      mediaType = mediaType ?: cur.mediaType,
      seasonNumber = seasonNumber ?: cur.seasonNumber,
      episodeNumber = episodeNumber ?: cur.episodeNumber,
      activeServerName = activeServerName ?: cur.activeServerName,
      activeServerIndex = activeServerIndex ?: cur.activeServerIndex,
      availableServers = availableServers ?: cur.availableServers,
      selectedQuality = selectedQuality ?: cur.selectedQuality,
      detectedQualities = detectedQualities ?: cur.detectedQualities,
      hasNextEpisode = hasNextEpisode ?: cur.hasNextEpisode,
      nextEpisodeTitle = nextEpisodeTitle ?: cur.nextEpisodeTitle,
      isWatched = isWatched ?: cur.isWatched,
      subtitleLabel = subtitleLabel ?: cur.subtitleLabel,
      isRecovering = isRecovering ?: cur.isRecovering,
      recoveryStatusMessage = recoveryStatusMessage ?: cur.recoveryStatusMessage
    )
  }

  fun clearLocalPlayback() {
    _localPlaybackFlow.value = LocalPlaybackSnapshot()
  }

  fun emitPlayRequest(request: CastPlayRequest) {
    _incomingPlayRequests.tryEmit(request)
  }

  fun dispatchControl(context: Context, action: CastControlAction, positionMs: Long = 0L, value: String = "") {
    when (action) {
      CastControlAction.VOLUME_UP -> adjustVolume(context, AudioManager.ADJUST_RAISE)
      CastControlAction.VOLUME_DOWN -> adjustVolume(context, AudioManager.ADJUST_LOWER)
      CastControlAction.MUTE -> adjustVolume(context, AudioManager.ADJUST_TOGGLE_MUTE)
      CastControlAction.PLAY_PAUSE,
      CastControlAction.SEEK_FORWARD,
      CastControlAction.SEEK_BACKWARD,
      CastControlAction.SEEK_TO,
      CastControlAction.STOP,
      CastControlAction.SELECT_SERVER,
      CastControlAction.SELECT_QUALITY,
      CastControlAction.NEXT_EPISODE,
      CastControlAction.MARK_WATCHED,
      CastControlAction.TOGGLE_SUBTITLES,
      CastControlAction.GO_HOME,
      CastControlAction.OPEN_SEARCH,
      CastControlAction.OPEN_SETTINGS,
      CastControlAction.OPEN_EPISODES -> {
        _incomingControlCommands.tryEmit(IncomingControlCommand(action, positionMs, value))
      }
    }
  }

  fun adjustVolume(context: Context, direction: Int) {
    mainHandler.post {
      try {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@post
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
      } catch (_: Throwable) {}
    }
  }

  fun getVolumeState(context: Context): Pair<Int, Boolean> {
    return try {
      val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ?: return 0 to false
      val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
      val pct = ((cur * 100f) / max).toInt().coerceIn(0, 100)
      val muted = am.isStreamMute(AudioManager.STREAM_MUSIC) || cur == 0
      pct to muted
    } catch (_: Throwable) {
      0 to false
    }
  }

  fun dispatchDpadKey(context: Context, key: CastDpadKey): Boolean {
    if (key == CastDpadKey.HOME) {
      mainHandler.post {
        try {
          val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
          }
          context.applicationContext.startActivity(homeIntent)
        } catch (_: Throwable) {}
      }
      return true
    }

    val keyCode = when (key) {
      CastDpadKey.UP -> KeyEvent.KEYCODE_DPAD_UP
      CastDpadKey.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
      CastDpadKey.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
      CastDpadKey.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
      CastDpadKey.CENTER -> KeyEvent.KEYCODE_DPAD_CENTER
      CastDpadKey.BACK -> KeyEvent.KEYCODE_BACK
      CastDpadKey.HOME -> return true
    }

    return dispatchKeyCode(keyCode)
  }

  fun dispatchKeyCode(keyCode: Int): Boolean {
    val activity = AppRuntimeMemoryGuard.getForegroundActivity() ?: return false
    mainHandler.post {
      try {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = KeyEvent(now, now + 10L, KeyEvent.ACTION_UP, keyCode, 0)
        val downHandled = activity.dispatchKeyEvent(down)
        val upHandled = activity.dispatchKeyEvent(up)
        if (keyCode == KeyEvent.KEYCODE_BACK && !downHandled && !upHandled) {
          (activity as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
        }
      } catch (_: Throwable) {}
    }
    return true
  }
}
