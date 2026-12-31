package com.example

import com.example.data.OneTapPlayController
import com.example.data.TopCinemaSearchHelper
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneTapPlayAndSearchFixTest {

  private fun item(portal: StreamingPortal, title: String, url: String): SearchResultItem =
    SearchResultItem(id = url.hashCode().toString(), title = title, url = url, portal = portal)

  @Test
  fun oneTapCascade_shortCircuitsAndFallsThroughOnMissingSeason() = runTest {
    val called = mutableListOf<StreamingPortal>()
    val res = OneTapPlayController.runOneTapCascade(
      title = "The Simpsons",
      onCheckingPortal = {}
    ) { portal ->
      called.add(portal)
      when (portal) {
        StreamingPortal.TOP_CINEMA -> null // missing season
        StreamingPortal.ARABSEED -> item(portal, "The Simpsons S31E22", "https://myseed.sbs/ep-22/")
        else -> item(portal, "Should not run", "https://other.example.com/")
      }
    }
    assertTrue(res.succeeded)
    assertEquals(StreamingPortal.ARABSEED, res.portal)
    assertEquals(listOf(StreamingPortal.TOP_CINEMA, StreamingPortal.ARABSEED), called)
  }

  @Test
  fun oneTapCascade_allPortalsFailReturnsFailureWithTriedList() = runTest {
    val res = OneTapPlayController.runOneTapCascade(title = "Nonexistent Show") { null }
    assertFalse(res.succeeded)
    assertEquals(
      listOf(
        StreamingPortal.TOP_CINEMA,
        StreamingPortal.ARABSEED,
        StreamingPortal.AKWAM,
        StreamingPortal.EGYBEST
      ),
      res.triedPortals
    )
  }

  @Test
  fun topCinemaSearchHelper_parsesFixtureAndCachesRedirectOrigin() {
    val html = """
      <html><body>
        <div class="Small--Box">
          <a href="/movie/harry-potter-2001/" title="فيلم Harry Potter and the Sorcerer's Stone 2001 مترجم">
            <img data-src="/uploads/hp.jpg" />
            <h3 class="title">فيلم Harry Potter 2001</h3>
          </a>
        </div>
      </body></html>
    """.trimIndent()
    val parsed = TopCinemaSearchHelper.parseSearchHtml(html, "https://topcineema.cc/search/?query=Harry+Potter&type=all")
    assertEquals(1, parsed.size)
    assertTrue(parsed.first().url.startsWith("https://topcineema.cc/movie/harry-potter-2001/"))

    TopCinemaSearchHelper.clearCachedOrigin()
    TopCinemaSearchHelper.cacheResolvedOriginFromUrl("https://topcineema.cc/search/?query=Harry+Potter")
    assertEquals("https://topcineema.cc", TopCinemaSearchHelper.getEffectiveBaseUrl("https://topcineema.co"))
    TopCinemaSearchHelper.clearCachedOrigin()
  }

  @Test
  fun akwamFallback_neverOverwritesNonEmptyAndMatchesEnglishTitle() {
    val primary = listOf(item(StreamingPortal.AKWAM, "Harry Potter 2001", "https://ak.sv/movie/1/harry-potter"))
    val merged = OneTapPlayController.mergeFallbackResults(primary, emptyList())
    assertEquals(primary, merged)

    val arabicFallbackItems = listOf(
      item(StreamingPortal.AKWAM, "فيلم Harry Potter and the Chamber of Secrets 2002 مترجم", "https://ak.sv/movie/2/hp2"),
      item(StreamingPortal.AKWAM, "Completely Different Movie", "https://ak.sv/movie/3/other")
    )
    val filtered = OneTapPlayController.filterAkwamArabicFallback(
      items = arabicFallbackItems,
      arabicQuery = "هاري بوتر",
      englishQuery = "Harry Potter"
    )
    assertEquals(1, filtered.size)
    assertEquals("https://ak.sv/movie/2/hp2", filtered.first().url)
  }

  @Test
  fun moviePlayAction_neverShowsPrePlayQualitySheetAndUsesCascade() = runTest {
    assertFalse(OneTapPlayController.shouldShowPrePlaySheetForMovie())
    val called = mutableListOf<StreamingPortal>()
    val res = OneTapPlayController.runOneTapCascade(title = "Harry Potter") { portal ->
      called.add(portal)
      if (portal == StreamingPortal.TOP_CINEMA) {
        item(portal, "Harry Potter 2001", "https://topcineema.cc/movie/harry-potter-2001/watch/")
      } else null
    }
    assertTrue(res.succeeded)
    assertEquals(listOf(StreamingPortal.TOP_CINEMA), called)
    assertEquals("مفيش مصدر شغال دلوقتي، جرّب تاني", OneTapPlayController.FAIL_MESSAGE_AR)
  }
}
