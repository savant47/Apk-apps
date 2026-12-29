package com.example

import com.example.data.StrictTitleMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrictTitleMatcherTest {

  @Test
  fun dexterResurrectionWithColonMatchesArabicListing() {
    assertEquals(
      "dexter resurrection",
      StrictTitleMatcher.normalize("Dexter: Resurrection")
    )
    val result = StrictTitleMatcher.match(
      query = "Dexter: Resurrection",
      candidateTitle = "مسلسل Dexter Resurrection الموسم الثاني",
      queryYear = "2025",
      candidateYear = "2025"
    )
    assertTrue("Expected Dexter: Resurrection to match", result.accepted)
    assertEquals("exact", result.rule)
  }

  @Test
  fun avengersDoomsdayWithColonMatchesListing() {
    assertEquals(
      "avengers doomsday",
      StrictTitleMatcher.normalize("Avengers: Doomsday")
    )
    val result = StrictTitleMatcher.match(
      query = "Avengers: Doomsday",
      candidateTitle = "فيلم Avengers Doomsday 2026 مترجم",
      queryYear = "2026",
      candidateYear = "2026"
    )
    assertTrue("Expected Avengers: Doomsday to match", result.accepted)
    assertEquals("exact", result.rule)
  }

  @Test
  fun stripsAllPunctuationAndCollapsesSpaces() {
    val raw = "Dexter:;,.!?'\"()[]{}-_/\\|@#   Resurrection"
    assertEquals("dexter resurrection", StrictTitleMatcher.normalize(raw))
  }
}
