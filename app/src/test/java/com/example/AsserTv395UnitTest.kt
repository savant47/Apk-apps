package com.example

import com.example.data.ArabSeedClient
import com.example.data.ArabicOrdinalSeasonParser
import com.example.data.SearchQueryHelper
import com.example.data.ServerRanker
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AsserTv395UnitTest {

  @Before
  fun setUp() {
    ServerRanker.clearForTests()
  }

  // ---- PART 2: Arabic Ordinal Season Parser ----

  @Test
  fun ordinalParser_parsesSpacedAndUnspacedCompoundForms() {
    assertEquals(33, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الثالث و الثلاثون"))
    assertEquals(33, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الثالث والثلاثون"))
    assertEquals(33, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الثالث والثلاثين"))
    assertEquals(31, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الحادي والثلاثين"))
    assertEquals(31, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الحادي والثلاثون"))
    assertEquals(30, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الثلاثون"))
    assertEquals(30, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الثلاثين"))
    assertEquals(20, ArabicOrdinalSeasonParser.parseOrdinal("الموسم العشرون"))
    assertEquals(20, ArabicOrdinalSeasonParser.parseOrdinal("الموسم العشرين"))
    assertEquals(40, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الاربعون"))
    assertEquals(40, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الاربعين"))
    assertEquals(45, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الخامس والاربعون"))
  }

  @Test
  fun ordinalParser_acceptsAlWahidAndAlAwalForSeason1() {
    assertEquals(1, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الاول"))
    assertEquals(1, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الأول"))
    assertEquals(1, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الواحد"))
    assertEquals(6, ArabicOrdinalSeasonParser.parseOrdinal("الموسم السادس"))
    assertEquals(11, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الحادي عشر"))
    assertEquals(19, ArabicOrdinalSeasonParser.parseOrdinal("الموسم التاسع عشر"))
    assertEquals(21, ArabicOrdinalSeasonParser.parseOrdinal("الموسم الحادي والعشرين"))
  }

  @Test
  fun ordinalParser_unknownSeasonDoesNotDefaultTo1() {
    assertNull(ArabicOrdinalSeasonParser.parseSeasonNumber("مسلسل تجريبي الموسم المئوي"))
    assertTrue(ArabicOrdinalSeasonParser.containsSeasonWord("مسلسل تجريبي الموسم المئوي"))
  }

  // ---- PART 1: ArabSeed Season/Episode Parsing & .episodes__list Selector ----

  @Test
  fun arabSeed_parsesSeasonAndEpisodeFromUrls() {
    val (s1, e1) = ArabSeedClient.parseSeasonAndEpisode(
      title = "Emily in Paris",
      url = "https://myseed.sbs/%D9%85%D8%B3%D9%84%D8%B3%D9%84-emily-in-paris-s6-eps10/"
    )
    assertEquals(6, s1)
    assertEquals(10, e1)

    val (s2, e2) = ArabSeedClient.parseSeasonAndEpisode(
      title = "The Simpsons",
      url = "https://myseed.sbs/%D9%85%D8%B3%D9%84%D8%B3%D9%84-the-simpsons-%D9%85%D9%88%D8%B3%D9%85-38-s1-eps13/"
    )
    assertEquals(38, s2)
    assertEquals(13, e2)
  }

  @Test
  fun arabSeed_parsesUlEpisodesListSelector() {
    val html = """
      <html><body>
        <ul class="episodes__list">
          <li><a href="https://myseed.sbs/ep-2/" title="مسلسل The Simpsons الموسم 31 الحلقة 2">2</a></li>
          <li><a href="https://myseed.sbs/ep-1/" title="مسلسل The Simpsons الموسم 31 الحلقة 1">1</a></li>
        </ul>
      </body></html>
    """.trimIndent()
    val eps = ArabSeedClient.parseEpisodesFromHtml(html, "https://myseed.sbs", 31)
    assertEquals(2, eps.size)
    assertEquals(1, eps[0].episodeNumber)
    assertEquals(31, eps[0].seasonNumber)
    assertEquals(2, eps[1].episodeNumber)
    assertEquals(31, eps[1].seasonNumber)
  }

  // ---- PART 3: ServerRanker & Session Demotion ----

  @Test
  fun serverRanker_ordersByReliabilityTierAndProviderPriority() {
    val now = 1_700_000_000_000L
    val myseed = ScrapedWatchServer("1", "myseed 1", "https://m.myseed.pics/vids.php?t=abc", "720p", true)
    val vidtube = ScrapedWatchServer("2", "vidtube 2", "https://vidtube.pro/embed-1.html", "720p", true)
    val streamtape = ScrapedWatchServer("3", "streamtape 3", "https://streamtape.com/e/xyz", "720p", true)
    val voe = ScrapedWatchServer("4", "voe 4", "https://voe.sx/e/123", "720p", true)

    val initialRanked = ServerRanker.rankServers(
      portalId = "arabseed",
      servers = listOf(myseed, vidtube, streamtape, voe),
      nowMs = now,
      logResult = false
    )
    assertEquals(listOf("4", "3", "2", "1"), initialRanked.map { it.id })

    // Record success for streamtape -> moves ahead of unknown myseed/vidtube on non-default portals
    ServerRanker.recordSuccess(streamtape.embedUrl, firstFrameMs = 1050L, nowMs = now)
    // Record recent failure for vidtube -> demoted behind unknown myseed
    ServerRanker.recordFailure(vidtube.embedUrl, reason = "timeout", nowMs = now)

    val afterRanked = ServerRanker.rankServers(
      portalId = "arabseed",
      servers = listOf(myseed, vidtube, streamtape, voe),
      nowMs = now,
      logResult = false
    )
    // 3.2: voe is ArabSeed's default starting server, so voe stays #1 when not demoted
    assertEquals(listOf("4", "3", "1", "2"), afterRanked.map { it.id })
  }

  @Test
  fun serverRanker_sessionDemotion410MovesHostToBottomAndMarksDemoted() {
    val now = 1_700_000_000_000L
    val voe = ScrapedWatchServer("1", "voe 1", "https://voe.sx/e/123", "720p", true)
    val myseed = ScrapedWatchServer("2", "myseed 2", "https://m.myseed.pics/vids.php?t=expired", "720p", true)

    assertTrue(ServerRanker.isMySeedVidsPhp(myseed.embedUrl))
    assertFalse(ServerRanker.isDemotedForSession(myseed.embedUrl))

    ServerRanker.demoteForSession(myseed.embedUrl, reason = "myseed_410_fresh", httpStatus = 410)
    assertTrue(ServerRanker.isDemotedForSession(myseed.embedUrl))

    val ranked = ServerRanker.rankServers("arabseed", listOf(myseed, voe), nowMs = now, logResult = false)
    assertEquals("1", ranked.first().id)
    assertEquals(0, ServerRanker.selectBestServerIndex(ranked, preferredQuality = "lowest"))
  }

  @Test
  fun portalOrder_matchesTopCinemaArabSeedAkwamEgyBest() {
    assertEquals(
      listOf(
        StreamingPortal.TOP_CINEMA,
        StreamingPortal.ARABSEED,
        StreamingPortal.AKWAM,
        StreamingPortal.EGYBEST
      ),
      com.example.model.PortalResolution.DEFAULT_FALLBACK_ORDER
    )
    assertEquals(
      com.example.model.PortalResolution.DEFAULT_FALLBACK_ORDER,
      com.example.data.PlaybackFailoverSession.CROSS_PORTAL_FAILOVER_ORDER
    )
  }

  @Test
  fun serverRanker_defaultProviderOverridesPriorityAndDemotionExpiresAfter30Min() {
    val now = 1_700_000_000_000L
    val vidtube = ScrapedWatchServer("vt", "مشغل مباشر 1 • VidTube", "https://vidtube.pro/embed-1.html", "720p", true)
    val streamtape = ScrapedWatchServer("st", "streamtape 2", "https://streamtape.com/e/xyz", "720p", true)

    // Even if streamtape succeeded recently, VidTube stays #1 on TopCinema when not demoted (3.2 overrides 3.3)
    ServerRanker.recordSuccess(streamtape.embedUrl, firstFrameMs = 1000L, nowMs = now)
    val beforeDemote = ServerRanker.rankServers("topcinema", listOf(streamtape, vidtube), nowMs = now, logResult = false)
    assertEquals("vt", beforeDemote.first().id)

    // Demote VidTube -> streamtape becomes #1 immediately
    ServerRanker.demoteForSession(vidtube.embedUrl, reason = "timeout", httpStatus = 0, nowMs = now)
    assertTrue(ServerRanker.isDemotedForSession(vidtube.embedUrl, nowMs = now + 60_000L))
    val duringDemote = ServerRanker.rankServers("topcinema", listOf(vidtube, streamtape), nowMs = now + 60_000L, logResult = false)
    assertEquals("st", duringDemote.first().id)

    // After 30 minutes, demotion expires -> VidTube wins back #1 (3.4)
    val afterExpiry = now + ServerRanker.DEMOTION_EXPIRY_MS + 1_000L
    assertFalse(ServerRanker.isDemotedForSession(vidtube.embedUrl, nowMs = afterExpiry))
    val recovered = ServerRanker.rankServers("topcinema", listOf(streamtape, vidtube), nowMs = afterExpiry, logResult = false)
    assertEquals("vt", recovered.first().id)

    // Also verify per-episode clearEpisodeDemotions() restores preferred server immediately
    ServerRanker.demoteForSession(vidtube.embedUrl, reason = "http_410", httpStatus = 410, nowMs = afterExpiry)
    assertTrue(ServerRanker.isDemotedForSession(vidtube.embedUrl, nowMs = afterExpiry + 100L))
    ServerRanker.clearEpisodeDemotions()
    assertFalse(ServerRanker.isDemotedForSession(vidtube.embedUrl, nowMs = afterExpiry + 100L))
  }

  @Test
  fun prayerPauseController_blocksRecoveryAndRemembersWasPlaying() {
    com.example.data.PrayerPauseController.onPrayerPauseShown(
      prayerName = "العصر",
      playerMode = "native",
      wasPlaying = true
    )
    assertTrue(com.example.data.PrayerPauseController.isPrayerPauseActive)
    assertTrue(com.example.data.PrayerPauseController.shouldBlockRecovery("stall_watchdog"))
    val shouldResume = com.example.data.PrayerPauseController.onPrayerPauseDismissed()
    assertTrue(shouldResume)
    assertFalse(com.example.data.PrayerPauseController.isPrayerPauseActive)
    assertFalse(com.example.data.PrayerPauseController.shouldBlockRecovery("stall_watchdog"))
  }

  // ---- PART 7.4, 7.2 & PART 5.2: Exact Primary Search, Direct Guard, Akwam Grouping ----

  @Test
  fun searchQueryHelper_usesExactTitleFirstThenStrippedArticle() {
    assertEquals(
      listOf("The Simpsons", "Simpsons"),
      SearchQueryHelper.buildExactThenStrippedQueries("The Simpsons")
    )
    assertEquals(
      listOf("A Quiet Place", "Quiet Place"),
      SearchQueryHelper.buildExactThenStrippedQueries("A Quiet Place")
    )
    assertEquals(
      listOf("Breaking Bad"),
      SearchQueryHelper.buildExactThenStrippedQueries("Breaking Bad")
    )
  }

  @Test
  fun searchQueryHelper_detectsDirectMediaStreamUrls() {
    assertTrue(SearchQueryHelper.isDirectMediaStreamUrl("https://s202d1.dl365s.com/video/ep1.mp4"))
    assertTrue(SearchQueryHelper.isDirectMediaStreamUrl("https://cdn.example.com/master.m3u8?token=1"))
    assertFalse(SearchQueryHelper.isDirectMediaStreamUrl("https://voe.sx/e/abc123"))
  }

  @Test
  fun searchQueryHelper_groupsAkwamSeasonCardsIntoOneWork() {
    val s35 = SearchResultItem(
      id = "ak1",
      title = "The Simpsons الموسم الخامس و الثلاثون",
      url = "https://ak.sv/series/100/the-simpsons-s35",
      portal = StreamingPortal.AKWAM,
      type = "مسلسل"
    )
    val s37 = SearchResultItem(
      id = "ak2",
      title = "The Simpsons الموسم 37",
      url = "https://ak.sv/series/101/the-simpsons-s37",
      portal = StreamingPortal.AKWAM,
      type = "مسلسل"
    )
    val grouped = SearchQueryHelper.groupAkwamSeasons(listOf(s35, s37))
    assertEquals(1, grouped.size)
    assertEquals("ak2", grouped.first().id)
    assertTrue(grouped.first().description.contains("35"))
    assertTrue(grouped.first().description.contains("37"))
  }

  @Test
  fun directEpisodeResolver_arabSeedResolvesKnownSeasonAndEpisodeFromRestFixture() {
    val fixture = listOf(
      SearchResultItem(
        id = "as_s31_e22",
        title = "مسلسل The Simpsons الموسم 31 الحلقة 22",
        url = "https://myseed.sbs/%D9%85%D8%B3%D9%84%D8%B3%D9%84-the-simpsons-%D9%85%D9%88%D8%B3%D9%85-31-s1-eps22/",
        portal = StreamingPortal.ARABSEED,
        type = "مسلسل"
      ),
      SearchResultItem(
        id = "as_s35_e01",
        title = "مسلسل The Simpsons الموسم الخامس و الثلاثون الحلقة 1",
        url = "https://myseed.sbs/%D9%85%D8%B3%D9%84%D8%B3%D9%84-the-simpsons-%D9%85%D9%88%D8%B3%D9%85-35-s1-eps1/",
        portal = StreamingPortal.ARABSEED,
        type = "مسلسل"
      )
    )

    val okRes = com.example.data.DirectEpisodeResolver.selectArabSeedSeasonFromRestItems(
      query = "The Simpsons",
      rawItems = fixture,
      season = 31,
      episode = 22
    )
    assertEquals("ok", okRes.reason)
    assertEquals("as_s31_e22", okRes.chosen?.id)

    val missingSeasonRes = com.example.data.DirectEpisodeResolver.selectArabSeedSeasonFromRestItems(
      query = "The Simpsons",
      rawItems = fixture,
      season = 9,
      episode = 1
    )
    assertNull(missingSeasonRes.chosen)
    assertTrue(missingSeasonRes.reason.startsWith("wrong_season("))
    assertFalse(missingSeasonRes.reason.contains("unsupported"))
  }

  @Test
  fun portalResolution_formatsSpecificArabicUnavailabilityReasons() {
    assertEquals(
      "عرب سيد: متوفر (4)",
      com.example.model.PortalResolution.formatAvailabilityLabel(StreamingPortal.ARABSEED, 4)
    )
    assertEquals(
      "عرب سيد: غير مدعوم",
      com.example.model.PortalResolution.formatAvailabilityLabel(StreamingPortal.ARABSEED, 0, "unsupported_direct_portal")
    )
    assertEquals(
      "أكوام: الموسم غير موجود",
      com.example.model.PortalResolution.formatAvailabilityLabel(StreamingPortal.AKWAM, 0, "wrong_season(found=35,want=9)")
    )
    assertEquals(
      "إيجي بست: لا نتائج",
      com.example.model.PortalResolution.formatAvailabilityLabel(StreamingPortal.EGYBEST, 0, "not_on_site")
    )
  }
}
