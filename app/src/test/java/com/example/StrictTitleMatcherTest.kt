package com.example

import com.example.data.StrictTitleMatcher
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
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
  fun ebenezerArabicWrapperMatchesCleanly() {
    assertEquals(
      "ebenezer",
      StrictTitleMatcher.normalize("فيلم Ebenezer 2026 مترجم")
    )
    val result = StrictTitleMatcher.match(
      query = "Ebenezer",
      candidateTitle = "فيلم Ebenezer 2026 مترجم",
      queryYear = "2026",
      candidateYear = "2026"
    )
    assertTrue("Expected Ebenezer to match Arabic wrapped movie listing", result.accepted)
    assertEquals("exact", result.rule)
  }

  @Test
  fun exactMatchRejectsExtraUnrelatedWords() {
    val items = listOf(
      SearchResultItem(
        id = "1",
        title = "The Simpsons",
        url = "https://topcineema.co/series/the-simpsons/",
        portal = StreamingPortal.TOP_CINEMA,
        year = "1989"
      ),
      SearchResultItem(
        id = "2",
        title = "The Simpsons Quiz Show",
        url = "https://topcineema.co/series/the-simpsons-quiz-show/",
        portal = StreamingPortal.TOP_CINEMA,
        year = "1989"
      )
    )
    val kept = StrictTitleMatcher.filterAndLog(
      portalId = "topcinema",
      query = "The Simpsons",
      queryYear = "1989",
      items = items,
      logRejected = false
    )
    assertEquals(1, kept.size)
    assertEquals("The Simpsons", kept.first().title)
  }

  @Test
  fun stripsAllPunctuationAndCollapsesSpaces() {
    val raw = "Dexter:;,.!?'\"()[]{}-_/\\|@#   Resurrection"
    assertEquals("dexter resurrection", StrictTitleMatcher.normalize(raw))
  }
}
