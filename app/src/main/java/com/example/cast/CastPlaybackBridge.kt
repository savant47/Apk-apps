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
  val durationMs: Long = 0L
)

data class IncomingControlCommand(
  val action: CastControlAction,
  val positionMs: Long = 0L,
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

  fun updateLocalPlayback(
    isPlaying: Boolean,
    title: String,
    mediaUrl: String,
    positionMs: Long,
    durationMs: Long
  ) {
    _localPlaybackFlow.value = LocalPlaybackSnapshot(
      isPlaying = isPlaying,
      title = title,
      mediaUrl = mediaUrl,
      positionMs = positionMs.coerceAtLeast(0L),
      durationMs = durationMs.coerceAtLeast(0L)
    )
  }

  fun clearLocalPlayback() {
    _localPlaybackFlow.value = LocalPlaybackSnapshot()
  }

  fun emitPlayRequest(request: CastPlayRequest) {
    _incomingPlayRequests.tryEmit(request)
  }

  fun dispatchControl(context: Context, action: CastControlAction, positionMs: Long = 0L) {
    when (action) {
      CastControlAction.VOLUME_UP -> adjustVolume(context, AudioManager.ADJUST_RAISE)
      CastControlAction.VOLUME_DOWN -> adjustVolume(context, AudioManager.ADJUST_LOWER)
      CastControlAction.MUTE -> adjustVolume(context, AudioManager.ADJUST_TOGGLE_MUTE)
      CastControlAction.PLAY_PAUSE,
      CastControlAction.SEEK_FORWARD,
      CastControlAction.SEEK_BACKWARD,
      CastControlAction.SEEK_TO,
      CastControlAction.STOP -> {
        _incomingControlCommands.tryEmit(IncomingControlCommand(action, positionMs))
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
        activity.dispatchKeyEvent(down)
        activity.dispatchKeyEvent(up)
      } catch (_: Throwable) {}
    }
    return true
  }
}
