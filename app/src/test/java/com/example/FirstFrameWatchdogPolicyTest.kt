package com.example

import com.example.data.FirstFrameWatchdogPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstFrameWatchdogPolicyTest {

  @Test
  fun watchdog_firesWhenNoFirstFrameWithin10s() {
    assertTrue(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = false,
        isReleased = false,
        isPrayerPaused = false,
        isUserPaused = false,
        isResumePromptVisible = false,
        elapsedMs = 10_000L
      )
    )
    assertFalse(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = false,
        isReleased = false,
        isPrayerPaused = false,
        isUserPaused = false,
        isResumePromptVisible = false,
        elapsedMs = 9_999L
      )
    )
  }

  @Test
  fun watchdog_doesNotFireOnNormalStartOrMidPlaybackBuffering() {
    // Once first frame rendered, buffering stalls must never trigger the startup watchdog
    assertFalse(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = true,
        isReleased = false,
        isPrayerPaused = false,
        isUserPaused = false,
        isResumePromptVisible = false,
        elapsedMs = 15_000L
      )
    )
  }

  @Test
  fun watchdog_doesNotFireWhenPrayerPausedOrUserPausedOrReleased() {
    assertFalse(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = false,
        isReleased = false,
        isPrayerPaused = true,
        isUserPaused = false,
        isResumePromptVisible = false,
        elapsedMs = 12_000L
      )
    )
    assertFalse(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = false,
        isReleased = false,
        isPrayerPaused = false,
        isUserPaused = true,
        isResumePromptVisible = false,
        elapsedMs = 12_000L
      )
    )
    assertFalse(
      FirstFrameWatchdogPolicy.shouldTriggerTimeout(
        hasRenderedFirstFrame = false,
        isReleased = true,
        isPrayerPaused = false,
        isUserPaused = false,
        isResumePromptVisible = false,
        elapsedMs = 12_000L
      )
    )
  }
}
