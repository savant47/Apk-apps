package com.example.ui

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.media3.exoplayer.DefaultLoadControl
import java.net.URI
import java.util.Locale

/**
 * Memory-aware ExoPlayer configuration and error-classification helpers, extracted from
 * NativeTvExoPlayer.kt to keep the player composable modular and API 24+ safe.
 */
object ExoPlayerStabilityHelper {

  private const val LOW_RAM_THRESHOLD_BYTES = 1_536L * 1024L * 1024L // 1.5 GB

  data class DeviceMemoryProfile(
    val totalRamBytes: Long,
    val isLowRamDevice: Boolean,
    val isConstrainedDevice: Boolean
  )

  fun inspectDeviceMemory(context: Context): DeviceMemoryProfile {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    val totalMem = try {
      am?.getMemoryInfo(memInfo)
      memInfo.totalMem
    } catch (_: Throwable) {
      0L
    }
    val lowRamFlag = try {
      am?.isLowRamDevice == true
    } catch (_: Throwable) {
      false
    }
    val heapConstrained = Runtime.getRuntime().maxMemory() <= 256L * 1024L * 1024L
    val isLegacyApi = Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1
    val isLowMem = totalMem in 1L..LOW_RAM_THRESHOLD_BYTES
    val uiMode = (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType
    val isTv = uiMode == Configuration.UI_MODE_TYPE_TELEVISION
    val constrained = isTv || lowRamFlag || isLowMem || (isLegacyApi && (totalMem <= 0L || heapConstrained))
    return DeviceMemoryProfile(
      totalRamBytes = totalMem,
      isLowRamDevice = lowRamFlag,
      isConstrainedDevice = constrained
    )
  }

  /**
   * Builds a dynamic DefaultLoadControl tuned for 1GB-1.5GB / low-RAM Android TV boxes (API 24/25)
   * vs. higher-RAM devices.
   */
  fun buildMemoryAwareLoadControl(context: Context): DefaultLoadControl {
    val profile = inspectDeviceMemory(context)
    return if (profile.isConstrainedDevice) {
      DefaultLoadControl.Builder()
        .setBufferDurationsMs(10_000, 20_000, 1_500, 3_000)
        .setTargetBufferBytes(16 * 1024 * 1024)
        .setBackBuffer(2_000, false)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    } else {
      DefaultLoadControl.Builder()
        .setBufferDurationsMs(20_000, 45_000, 1_500, 3_000)
        .setTargetBufferBytes(24 * 1024 * 1024)
        .setBackBuffer(6_000, false)
        .setPrioritizeTimeOverSizeThresholds(false)
        .build()
    }
  }

  /**
   * Detects HLS SampleQueueMappingException ("Unable to bind a sample queue to TrackGroup...")
   * anywhere in the throwable cause chain.
   */
  fun isSampleQueueMappingError(error: Throwable?): Boolean {
    var cur: Throwable? = error
    var depth = 0
    while (cur != null && depth < 12) {
      val clsName = cur.javaClass.simpleName
      val msg = cur.message.orEmpty().lowercase(Locale.US)
      if (clsName.contains("SampleQueueMappingException", ignoreCase = true) ||
        msg.contains("unable to bind a sample queue")
      ) {
        return true
      }
      cur = cur.cause
      depth++
    }
    return false
  }

  fun extractNormalizedHost(url: String): String {
    if (url.isBlank()) return ""
    return runCatching {
      URI(url.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    }.getOrDefault("")
  }
}
