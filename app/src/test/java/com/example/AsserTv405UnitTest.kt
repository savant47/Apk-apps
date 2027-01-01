package com.example

import com.example.data.DirectEpisodeResolver
import com.example.data.OneTapPlayController
import com.example.data.ServerRanker
import com.example.data.TopCinemaAjaxHelper
import com.example.data.TopCinemaSearchHelper
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AsserTv405UnitTest {

  @Before
  fun setUp() {
    TopCinemaSearchHelper.clearCachedOrigin()
    TopCinemaAjaxHelper.clearCache()
    ServerRanker.clearForTests()
  }

  @Test
  fun topCinemaDomainWhitelist_rejectsWatchseriesBarAndKeepsCleanHost() {
    assertFalse(TopCinemaSearchHelper.isAllowedTopCinemaHost("watchseries.bar"))
    assertTrue(TopCinemaSearchHelper.isAllowedTopCinemaHost("topcineema.cc"))
    assertTrue(TopCinemaSearchHelper.isAllowedTopCinemaHost("topcinema.cam"))

    TopCinemaSearchHelper.cacheResolvedOriginFromUrl("https://watchseries.bar/search/?query=Wildwood")
    assertEquals(
      TopCinemaSearchHelper.CLEAN_DEFAULT_BASE,
      TopCinemaSearchHelper.getEffectiveBaseUrl("https://watchseries.bar")
    )

    TopCinemaSearchHelper.cacheResolvedOriginFromUrl("https://topcineema.cc/search/?query=Wildwood")
    assertEquals("https://topcineema.cc", TopCinemaSearchHelper.getEffectiveBaseUrl("https://topcineema.co"))
  }

  @Test
  fun topCinemaAjaxHelper_parsesRealServersAndNoUnknownHosts() {
    val watchHtml = """
      <ul>
        <li data-id="266009" data-server="0" class="server--item active"><span>VideoTube</span></li>
        <li data-id="266009" data-server="1" class="server--item"><span>okstream</span></li>
        <li data-id="266009" data-server="2" class="server--item"><span>updown</span></li>
        <li data-id="266009" data-server="3" class="server--item"><span>byse</span></li>
        <li data-id="266009" data-server="4" class="server--item"><span>streamtape</span></li>
        <li data-id="266009" data-server="5" class="server--item"><span>lulustream</span></li>
      </ul>
    """.trimIndent()
    val servers = TopCinemaAjaxHelper.parseServerItems(watchHtml)
    assertEquals(6, servers.size)
    assertEquals(
      listOf("vidtube", "okstream", "updown", "byse", "streamtape", "lulustream"),
      servers.map { it.providerKey }
    )
    assertEquals("okstream", ServerRanker.hostKey("topcinema-ajax://https://topcineema.cc|266009|1|okstream"))

    val fragment = """<div class="embed"><iframe src="https://down.vidtube.one/embed-abc.html"></iframe></div>"""
    assertEquals(
      "https://down.vidtube.one/embed-abc.html",
      TopCinemaAjaxHelper.extractIframeSrcFromServerPhp(fragment)
    )
  }

  @Test
  fun topCinemaAjaxHelper_parsesRealSeasonsAndEpisodesOnly() {
    val html = """
      <html><body>
        <section class="allseasonss">
          <div class="Small--Box Season"><a href="/series/the-body-s1/">الموسم الاول</a></div>
        </section>
        <section class="allepcont">
          <a href="/ep1">1</a><a href="/ep2">2</a><a href="/ep3">3</a><a href="/ep4">4</a>
          <a href="/ep5">5</a><a href="/ep6">6</a><a href="/ep7">7</a><a href="/ep8">8</a>
        </section>
      </body></html>
    """.trimIndent()
    val (seasons, episodes) = TopCinemaAjaxHelper.parseRealSeasonsAndEpisodes(html, "https://topcineema.cc")
    assertEquals(1, seasons)
    assertEquals(8, episodes)
  }

  @Test
  fun directEpisodeResolver_picksRequestedEpisodeFromNewestFirstList() {
    val newestFirst = listOf(
      SearchResultItem("e8", "مسلسل The Body الموسم الاول الحلقة 8", "https://topcineema.cc/ep-8/", StreamingPortal.TOP_CINEMA),
      SearchResultItem("e7", "مسلسل The Body الموسم الاول الحلقة 7", "https://topcineema.cc/ep-7/", StreamingPortal.TOP_CINEMA),
      SearchResultItem("e1", "مسلسل The Body الموسم الاول الحلقة 1", "https://topcineema.cc/ep-1/", StreamingPortal.TOP_CINEMA)
    )
    val picked = DirectEpisodeResolver.selectExactEpisodeMatch(newestFirst, season = 1, episode = 1)
    assertEquals("e1", picked.id)
  }

  @Test
  fun oneTapCascade_perPortal8sTimeoutAdvancesToNextPortal() = runTest {
    val called = mutableListOf<StreamingPortal>()
    val res = OneTapPlayController.runOneTapCascade(
      title = "Wildwood",
      budgetMs = 5_000L,
      perPortalTimeoutMs = 50L
    ) { portal ->
      called.add(portal)
      if (portal == StreamingPortal.TOP_CINEMA) {
        delay(500L) // stalls past per-portal timeout
        null
      } else {
        SearchResultItem("as1", "Wildwood", "https://myseed.sbs/wildwood/", portal)
      }
    }
    assertTrue(res.succeeded)
    assertEquals(StreamingPortal.ARABSEED, res.portal)
    assertEquals(listOf(StreamingPortal.TOP_CINEMA, StreamingPortal.ARABSEED), called)
  }
}
