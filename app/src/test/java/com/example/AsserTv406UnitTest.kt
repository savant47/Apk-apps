package com.example

import android.view.KeyEvent
import android.view.MotionEvent
import com.example.data.ServerRanker
import com.example.data.TopCinemaAjaxHelper
import com.example.ui.PlayerExitGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AsserTv406UnitTest {

  @Before
  fun setUp() {
    PlayerExitGate.resetForTests()
    ServerRanker.clearForTests()
    TopCinemaAjaxHelper.clearCache()
  }

  @Test
  fun realSeasons_overridesWorkerAndIgnoresOtherSeriesAndRespectsRule13() {
    // 1 season, 8 episodes, plus a distractor block
    val singleSeasonHtml = """
      <html><body>
        <section class="allseasonss">
          <div class="Small--Box Season"><a href="/series/the-body-s1/">الموسم الاول</a></div>
        </section>
        <section class="allepcont">
          <a href="/e1">1</a><a href="/e2">2</a><a href="/e3">3</a><a href="/e4">4</a>
          <a href="/e5">5</a><a href="/e6">6</a><a href="/e7">7</a><a href="/e8">8</a>
        </section>
        <section class="other-series"><a href="/other1">Other 1</a><a href="/other2">Other 2</a></section>
      </body></html>
    """.trimIndent()
    val (s1, e1, src1) = TopCinemaAjaxHelper.resolveRealSeasonsOrKeepFallback(
      pageHtml = singleSeasonHtml,
      baseOrigin = "https://topcineema.cc",
      fallbackSeasonCount = 3,
      fallbackEpisodeCount = 24
    )
    assertEquals(1, s1)
    assertEquals(8, e1)
    assertEquals("page", src1)

    // No .allseasonss but .allepcont IS present -> force 1 season
    val noAllSeasonsHtml = """<section class="allepcont"><a href="/e1">1</a><a href="/e2">2</a></section>"""
    val (s2, e2, src2) = TopCinemaAjaxHelper.resolveRealSeasonsOrKeepFallback(
      pageHtml = noAllSeasonsHtml,
      baseOrigin = "https://topcineema.cc",
      fallbackSeasonCount = 3,
      fallbackEpisodeCount = 10
    )
    assertEquals(1, s2)
    assertEquals(2, e2)
    assertEquals("page", src2)

    // Rule 1.3 refinement: BOTH missing -> keep worker fallback
    val incompleteHtml = """<html><body><div>blocked</div></body></html>"""
    val (s3, e3, src3) = TopCinemaAjaxHelper.resolveRealSeasonsOrKeepFallback(
      pageHtml = incompleteHtml,
      baseOrigin = "https://topcineema.cc",
      fallbackSeasonCount = 3,
      fallbackEpisodeCount = 10
    )
    assertEquals(3, s3)
    assertEquals(10, e3)
    assertEquals("worker", src3)
  }

  @Test
  fun lazyAjaxBuilder_neverReturnsMovies2023() {
    val uri1 = TopCinemaAjaxHelper.buildLazyAjaxUri("https://topcineema.cc", "266009", "1", "OkStream", "movies2023")
    val uri2 = TopCinemaAjaxHelper.buildLazyAjaxUri("https://topcineema.cc", "266009", "2", "UpDown", "movies2023")
    assertEquals("okstream", ServerRanker.hostKey(uri1))
    assertEquals("updown", ServerRanker.hostKey(uri2))
    assertFalse(ServerRanker.hostKey(uri1).contains("movies2023"))
  }

  @Test
  fun playerExitGate_rightClickAndBackKeyShowDialogAndLeaveNormalTouchAlone() {
    var shownCount = 0
    var sheetClosed = 0
    PlayerExitGate.onShowExitDialog = { shownCount++ }
    PlayerExitGate.onCloseSheet = { sheetClosed++ }

    // Non-player screen is NEVER gated
    PlayerExitGate.isPlayerActive = false
    assertFalse(PlayerExitGate.handleMotionFlags(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_SECONDARY))
    assertFalse(PlayerExitGate.handleKeyFlags(KeyEvent.KEYCODE_BACK, isKeyDown = true))
    assertEquals(0, shownCount)

    // Player active: ordinary finger touch (buttonState == 0) passes through untouched
    PlayerExitGate.isPlayerActive = true
    assertFalse(PlayerExitGate.handleMotionFlags(MotionEvent.ACTION_DOWN, 0, 0))
    assertFalse(PlayerExitGate.handleMotionFlags(MotionEvent.ACTION_UP, 0, 0))
    assertEquals(0, shownCount)

    // Player active: right-click ACTION_DOWN + paired ACTION_UP both consumed, dialog shown ONCE
    assertTrue(PlayerExitGate.handleMotionFlags(MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_SECONDARY, MotionEvent.BUTTON_SECONDARY))
    assertTrue(PlayerExitGate.handleMotionFlags(MotionEvent.ACTION_UP, 0, 0))
    assertEquals(1, shownCount)
    assertFalse(PlayerExitGate.pendingRightClickRelease)

    // With sheet open: closes only the sheet
    PlayerExitGate.isExitDialogVisible = false
    PlayerExitGate.isAnySheetOpen = true
    assertTrue(PlayerExitGate.handleKeyFlags(KeyEvent.KEYCODE_BACK, isKeyDown = true))
    assertEquals(1, sheetClosed)
    assertEquals(1, shownCount)
  }
}
