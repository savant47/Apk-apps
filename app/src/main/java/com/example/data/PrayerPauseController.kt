package com.example.data

/**
 * 8.1–8.5 Central prayer-pause coordinator shared across ExoPlayer, WebView page mode,
 * stall watchdog, failover retries, and auto re-link paths.
 */
object PrayerPauseController {
  @Volatile
  var isPrayerPauseActive: Boolean = false
    private set

  @Volatile
  var wasPlayingBeforePrayer: Boolean = false
    private set

  @Volatile
  var activePrayerName: String = ""
    private set

  @Volatile
  var activePlayerMode: String = "native"
    private set

  const val JS_PAUSE_ALL_MEDIA =
    "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();}catch(e){}});}catch(e){}})();"

  const val JS_RESUME_ALL_MEDIA =
    "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){try{var p=m.play();if(p&&p.catch)p.catch(function(){});}catch(e){}});}catch(e){}})();"

  fun onPrayerPauseShown(prayerName: String, playerMode: String, wasPlaying: Boolean) {
    activePrayerName = prayerName
    activePlayerMode = playerMode
    wasPlayingBeforePrayer = wasPlaying
    isPrayerPauseActive = true
    AppDiagnosticsLogger.log("PRAYER_PAUSE", "[PRAYER_PAUSE] shown prayer=$prayerName mode=$playerMode wasPlaying=$wasPlaying")
    AppDiagnosticsLogger.log("PRAYER_PAUSE", "[PRAYER_PAUSE] paused prayer=$prayerName mode=$playerMode")
  }

  /**
   * Returns true if automatic recovery (stall watchdog, failover retry, auto re-link, autoplay)
   * must be blocked because the prayer overlay is visible. Logs `[PRAYER_PAUSE] blocked_recovery`.
   */
  fun shouldBlockRecovery(source: String): Boolean {
    if (!isPrayerPauseActive) return false
    AppDiagnosticsLogger.log(
      "PRAYER_PAUSE",
      "[PRAYER_PAUSE] blocked_recovery prayer=${activePrayerName.ifBlank { "-" }} mode=$activePlayerMode source=$source"
    )
    return true
  }

  /**
   * Clears the prayer-pause flag and returns whether playback should resume
   * (true ONLY when it was actively playing before the overlay appeared).
   */
  fun onPrayerPauseDismissed(): Boolean {
    val shouldResume = wasPlayingBeforePrayer
    val name = activePrayerName.ifBlank { "-" }
    val mode = activePlayerMode
    isPrayerPauseActive = false
    wasPlayingBeforePrayer = false
    activePrayerName = ""
    if (shouldResume) {
      AppDiagnosticsLogger.log("PRAYER_PAUSE", "[PRAYER_PAUSE] resumed prayer=$name mode=$mode")
    }
    return shouldResume
  }
}
