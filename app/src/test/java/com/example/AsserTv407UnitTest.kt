package com.example

import com.example.data.Bug407Helpers
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsserTv407UnitTest {

  @Test
  fun bug1_canonicalizeTopCinemaEpisodeUrlStripsWatchSegment() {
    assertEquals(
      "https://topcineema.cc/ep-1/",
      Bug407Helpers.canonicalizeTopCinemaEpisodeUrl("https://topcineema.cc/ep-1/watch/")
    )
    assertEquals(
      "https://topcineema.cc/ep-1/",
      Bug407Helpers.canonicalizeTopCinemaEpisodeUrl("https://topcineema.cc/ep-1/watch?foo=bar")
    )
    assertEquals(
      "https://topcineema.cc/ep-1/",
      Bug407Helpers.canonicalizeTopCinemaEpisodeUrl("https://topcineema.cc/ep-1")
    )
  }

  @Test
  fun bug2_strictEpisodeMatchNeverReturnsS06E10ForS01E03() {
    val wrongSeasons = listOf(
      SearchResultItem("s6", "مسلسل Emily in Paris الموسم السادس الحلقة 10", "https://topcineema.cc/s6e10/", StreamingPortal.TOP_CINEMA),
      SearchResultItem("s5", "مسلسل Emily in Paris الموسم الخامس الحلقة 10", "https://topcineema.cc/s5e10/", StreamingPortal.TOP_CINEMA)
    )
    assertNull(
      Bug407Helpers.resolveStrictEpisodeOrNull(
        portal = StreamingPortal.TOP_CINEMA,
        candidates = wrongSeasons,
        targetSeason = 1,
        targetEpisode = 3,
        logResult = false
      )
    )

    val withExact = wrongSeasons + SearchResultItem(
      "s1e3",
      "مسلسل Emily in Paris الموسم الاول الحلقة 3",
      "https://myseed.sbs/s1e3/",
      StreamingPortal.ARABSEED
    )
    val hit = Bug407Helpers.resolveStrictEpisodeOrNull(
      portal = StreamingPortal.ARABSEED,
      candidates = withExact,
      targetSeason = 1,
      targetEpisode = 3,
      logResult = false
    )
    assertNotNull(hit)
    assertEquals("s1e3", hit?.id)
  }

  @Test
  fun bug5_dedupeServersAndResolveBoundSheetTitle() {
    val duplicated = listOf(
      ScrapedWatchServer("1", "سيرفر توب سينما • Streamtape", "topcinema-ajax://https://topcineema.cc|266009|4|streamtape|movies2023"),
      ScrapedWatchServer("2", "سيرفر توب سينما • Streamtape", "topcinema-ajax://https://topcineema.cc|266009|4|streamtape|movies2023"),
      ScrapedWatchServer("3", "سيرفر توب سينما • Doodstream", "topcinema-ajax://https://topcineema.cc|266009|5|doodstream|movies2023")
    )
    val deduped = Bug407Helpers.dedupeServers(duplicated)
    assertEquals(2, deduped.size)

    assertEquals("Emily in Paris", Bug407Helpers.resolveBoundSheetTitle("Emily in Paris", "توب سينما"))
    assertEquals("توب سينما", Bug407Helpers.resolveBoundSheetTitle("توب سينما", "توب سينما"))
  }

  @Test
  fun bug6_serverScopePreservesMovies2023AndRejectsMalformed() {
    assertTrue(
      Bug407Helpers.isValidServerScopeEntry("topcinema-ajax://https://topcineema.cc|266009|4|streamtape|movies2023")
    )
    assertFalse(Bug407Helpers.isValidServerScopeEntry("topcinema-ajax://https://topcineema.cc|266009"))
    assertFalse(Bug407Helpers.isValidServerScopeEntry(""))
    assertEquals(5_000L, Bug407Helpers.FAILED_SAVED_SERVER_WEBVIEW_BUDGET_MS)
  }

  @Test
  fun bug7_blocksImplicitOverwriteFromLowestToAuto() {
    assertFalse(Bug407Helpers.shouldAllowQualityWrite("lowest", "auto", isExplicitUserPick = false))
    assertTrue(Bug407Helpers.shouldAllowQualityWrite("lowest", "auto", isExplicitUserPick = true))
    assertTrue(Bug407Helpers.shouldAllowQualityWrite("lowest", "360", isExplicitUserPick = false))
  }
}
