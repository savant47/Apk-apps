package com.example

import com.example.data.TraktWatchPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraktWatchPolicyTest {

  @Test
  fun computeStopProgressPercent_handlesUnknownDurationAndClamps() {
    assertNull(TraktWatchPolicy.computeStopProgressPercent(positionMs = 120_000L, durationMs = 0L))
    assertNull(TraktWatchPolicy.computeStopProgressPercent(positionMs = 120_000L, durationMs = -1L))
    assertNull(TraktWatchPolicy.computeStopProgressPercent(positionMs = -500L, durationMs = 1_000_000L))
    assertEquals(25f, TraktWatchPolicy.computeStopProgressPercent(250_000L, 1_000_000L)!!, 0.01f)
    assertEquals(100f, TraktWatchPolicy.computeStopProgressPercent(1_200_000L, 1_000_000L)!!, 0.01f)
  }

  @Test
  fun shouldMarkWatched_respectsThresholdAndUnknownDuration() {
    assertFalse(TraktWatchPolicy.shouldMarkWatched(positionMs = 500_000L, durationMs = 0L))
    assertFalse(TraktWatchPolicy.shouldMarkWatched(positionMs = 849_000L, durationMs = 1_000_000L))
    assertTrue(TraktWatchPolicy.shouldMarkWatched(positionMs = 850_000L, durationMs = 1_000_000L))
    assertTrue(TraktWatchPolicy.shouldMarkWatched(positionMs = 950_000L, durationMs = 1_000_000L))
  }

  @Test
  fun classifyUpNextDropReason_reportsExactReason() {
    val now = 1_700_000_000_000L
    assertEquals(
      "no_completed_episodes",
      TraktWatchPolicy.classifyUpNextDropReason(aired = 10, completed = 0, hasNextEpisode = true, nextEpisodeFirstAiredIso = "2023-01-01T00:00:00Z", firstAiredMs = now - 10_000L, nowMs = now)
    )
    assertEquals(
      "completed_ge_aired",
      TraktWatchPolicy.classifyUpNextDropReason(aired = 9, completed = 9, hasNextEpisode = true, nextEpisodeFirstAiredIso = "2023-01-01T00:00:00Z", firstAiredMs = now - 10_000L, nowMs = now)
    )
    assertEquals(
      "next_episode_null",
      TraktWatchPolicy.classifyUpNextDropReason(aired = 10, completed = 9, hasNextEpisode = false, nextEpisodeFirstAiredIso = "", firstAiredMs = 0L, nowMs = now)
    )
    assertEquals(
      "first_aired_missing",
      TraktWatchPolicy.classifyUpNextDropReason(aired = 10, completed = 9, hasNextEpisode = true, nextEpisodeFirstAiredIso = "", firstAiredMs = 0L, nowMs = now)
    )
    assertEquals(
      "first_aired_in_future",
      TraktWatchPolicy.classifyUpNextDropReason(aired = 10, completed = 9, hasNextEpisode = true, nextEpisodeFirstAiredIso = "2099-01-01T00:00:00Z", firstAiredMs = now + 86_400_000L, nowMs = now)
    )
    assertNull(
      TraktWatchPolicy.classifyUpNextDropReason(aired = 10, completed = 9, hasNextEpisode = true, nextEpisodeFirstAiredIso = "2023-01-01T00:00:00Z", firstAiredMs = now - 10_000L, nowMs = now)
    )
  }
}
