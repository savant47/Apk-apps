package com.example.data

/**
 * Pure policy helpers for Trakt watched claims, stop-percentage calculation,
 * and Up Next drop diagnostics.
 */
object TraktWatchPolicy {
  const val WATCHED_THRESHOLD_PERCENT = 85f
  const val SCROBBLE_STOP_WATCHED_THRESHOLD_PERCENT = 80f

  /**
   * Computes real playback percentage from [positionMs] and [durationMs].
   * Returns `null` when duration is unknown (`<= 0L`) or position is negative so callers
   * never emit a fake watched claim (e.g. hardcoded 100%).
   */
  fun computeStopProgressPercent(positionMs: Long, durationMs: Long): Float? {
    if (durationMs <= 0L || positionMs < 0L) return null
    val rawPct = (positionMs.toDouble() / durationMs.toDouble()) * 100.0
    return rawPct.toFloat().coerceIn(0f, 100f)
  }

  /**
   * Returns true ONLY when duration is known (`> 0L`) and the real computed percentage
   * meets or exceeds [thresholdPercent].
   */
  fun shouldMarkWatched(
    positionMs: Long,
    durationMs: Long,
    thresholdPercent: Float = WATCHED_THRESHOLD_PERCENT
  ): Boolean {
    val pct = computeStopProgressPercent(positionMs, durationMs) ?: return false
    return pct >= thresholdPercent
  }

  /**
   * Returns a structured drop reason for `[UPNEXT_DROP]`, or `null` if the show is active.
   */
  fun classifyUpNextDropReason(
    aired: Int,
    completed: Int,
    hasNextEpisode: Boolean,
    nextEpisodeFirstAiredIso: String,
    firstAiredMs: Long,
    nowMs: Long
  ): String? {
    return when {
      completed <= 0 -> "no_completed_episodes"
      aired <= 0 -> "no_aired_episodes"
      completed >= aired -> "completed_ge_aired"
      !hasNextEpisode -> "next_episode_null"
      nextEpisodeFirstAiredIso.isBlank() || firstAiredMs <= 0L -> "first_aired_missing"
      firstAiredMs > nowMs -> "first_aired_in_future"
      else -> null
    }
  }
}
