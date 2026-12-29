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

  @Test
  fun onlyMurdersSignalAndSimpsonsSeriesMatchCleanly() {
    assertTrue(
      StrictTitleMatcher.match(
        query = "Only Murders in the Building",
        candidateTitle = "مسلسل Only Murders in the Building الموسم الخامس الحلقة 9 مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Only Murders in the Building",
        candidateTitle = "Only Murders in the Building الموسم 5"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Signal",
        candidateTitle = "مسلسل Signal الموسم الثاني الحلقة 7 مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "The Simpsons",
        candidateTitle = "مسلسل The Simpsons الموسم 38 الحلقة 12 مترجمة"
      ).accepted
    )
  }

  @Test
  fun rejectsUnrelatedTitlesForAvengersAnd121212() {
    assertTrue(
      !StrictTitleMatcher.match("Avengers: Doomsday", "Avengers: Endgame").accepted
    )
    assertTrue(
      !StrictTitleMatcher.match("Avengers: Doomsday", "The Avengers").accepted
    )
    assertTrue(
      !StrictTitleMatcher.match("Avengers: Doomsday", "Hawkeye").accepted
    )
    assertTrue(
      !StrictTitleMatcher.match("12 12 12", "12 Hour Shift").accepted
    )
    assertTrue(
      !StrictTitleMatcher.match("12 12 12", "122").accepted
    )
  }

  @Test
  fun bilingualArabicPrefixAndFeminineOrdinalsMatchCleanly() {
    assertTrue(
      StrictTitleMatcher.match(
        query = "Signal",
        candidateTitle = "مسلسل اشارة Signal الموسم الثاني الحلقة 8 مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Signal",
        candidateTitle = "مسلسل Signal الموسم الثاني الحلقة 6 السادسة مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Signal",
        candidateTitle = "مسلسل Signal الموسم الثاني الحلقة 7 السابعة مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Only Murders in the Building",
        candidateTitle = "مسلسل Only Murders in the Building الموسم الخامس الحلقة 9 مترجمة"
      ).accepted
    )
    assertTrue(
      StrictTitleMatcher.match(
        query = "Dexter: Resurrection",
        candidateTitle = "مسلسل Dexter: Resurrection الموسم الثاني الحلقة 7 السابعة مترجمة"
      ).accepted
    )
  }

  @Test
  fun negativeCasesStayStrictlyRejected() {
    assertTrue(!StrictTitleMatcher.match("Avengers: Doomsday", "Avengers: Infinity War").accepted)
    assertTrue(!StrictTitleMatcher.match("Avengers: Doomsday", "Loki").accepted)
    assertTrue(!StrictTitleMatcher.match("12 12 12", "مسلسل هنا ننتمي Here We Belong الحلقة 12 مترجمة").accepted)
    assertTrue(!StrictTitleMatcher.match("Signal", "Signal at 11.30").accepted)
    assertTrue(!StrictTitleMatcher.match("Signal", "Signal One").accepted)
    assertTrue(!StrictTitleMatcher.match("Dexter: Resurrection", "مسلسل Dexter الموسم الثامن الحلقة 12 مترجمة").accepted)
  }
}
