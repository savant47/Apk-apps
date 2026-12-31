package com.example.data

/**
 * Pure policy helper for the 10-second startup first-frame watchdog (v1.0.403).
 *
 * Governs ONLY the startup window from `prepare()` until the first rendered frame.
 * Does NOT affect steady-state playback, the 25s OkHttp `readTimeout`, or mid-playback buffering.
 */
object FirstFrameWatchdogPolicy {
  const val FIRST_FRAME_TIMEOUT_MS = 10_000L

  /**
   * Returns true ONLY when no first frame has rendered yet, playback is not paused/released/blocked,
   * and [elapsedMs] has reached [timeoutMs].
   */
  fun shouldTriggerTimeout(
    hasRenderedFirstFrame: Boolean,
    isReleased: Boolean,
    isPrayerPaused: Boolean,
    isUserPaused: Boolean,
    isResumePromptVisible: Boolean,
    elapsedMs: Long,
    timeoutMs: Long = FIRST_FRAME_TIMEOUT_MS
  ): Boolean {
    if (hasRenderedFirstFrame || isReleased || isPrayerPaused || isUserPaused || isResumePromptVisible) {
      return false
    }
    return elapsedMs >= timeoutMs
  }

  /**
   * Logs `[FIRST_FRAME_TIMEOUT] title= server= waitedMs=` strictly when the watchdog fires.
   */
  fun logFirstFrameTimeout(
    title: String,
    serverName: String,
    waitedMs: Long
  ) {
    AppDiagnosticsLogger.log(
      "FIRST_FRAME_TIMEOUT",
      "[FIRST_FRAME_TIMEOUT] title='${title.ifBlank { "unknown" }}' server='${serverName.ifBlank { "default" }}' waitedMs=$waitedMs",
      isError = true
    )
  }
}
