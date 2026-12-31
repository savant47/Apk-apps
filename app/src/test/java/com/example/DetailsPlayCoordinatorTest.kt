package com.example

import com.example.data.DetailsPlayCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsPlayCoordinatorTest {

  @Test
  fun prepState_startsAndClearsCleanly() {
    val started = DetailsPlayCoordinator.startPreparing("Nocturne", "توب سينما")
    assertTrue(started.isPreparing)
    assertEquals("Nocturne", started.title)
    assertEquals("توب سينما", started.portalLabel)
    assertEquals("جاري تجهيز المصادر...", DetailsPlayCoordinator.LOADING_TEXT_AR)

    val cleared = DetailsPlayCoordinator.clearPreparing()
    assertFalse(cleared.isPreparing)
    assertEquals("", cleared.title)
    assertEquals("", cleared.portalLabel)
  }
}
