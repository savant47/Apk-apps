package com.example

import com.example.audio.CleanAudioBoostMath
import com.example.data.PlaybackProgressRecord
import com.example.data.TraktSyncService
import com.example.data.TvPreferencesRepository
import com.example.model.HistoryEntry
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.StreamingPortal
import com.example.model.TraktPlaybackProgressItem
import com.example.ui.ContinueWatchingHelper
import com.example.ui.RESUME_AUTO_COUNTDOWN_SECONDS
import com.example.ui.formatPlaybackTimestampMs
import com.example.ui.formatResumeCountdownButtonLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class AsserTvEnhancementsUnitTest {

  @Test
  fun cleanAudioBoostMath_clampsAndComputesMonotonicCleanGainUpTo400Percent() {
    assertEquals(0, CleanAudioBoostMath.clampBoostPercent(-50))
    assertEquals(0, CleanAudioBoostMath.clampBoostPercent(0))
    assertEquals(250, CleanAudioBoostMath.clampBoostPercent(250))
    assertEquals(400, CleanAudioBoostMath.clampBoostPercent(400))
    assertEquals(400, CleanAudioBoostMath.clampBoostPercent(650))

    assertEquals(0.0f, CleanAudioBoostMath.computePlayerLinearVolume(0), 0.001f)
    assertEquals(0.5f, CleanAudioBoostMath.computePlayerLinearVolume(50), 0.001f)
    assertEquals(1.0f, CleanAudioBoostMath.computePlayerLinearVolume(100), 0.001f)
    assertEquals(1.0f, CleanAudioBoostMath.computePlayerLinearVolume(400), 0.001f)

    val g100 = CleanAudioBoostMath.computeTargetGainMb(100)
    val g150 = CleanAudioBoostMath.computeTargetGainMb(150)
    val g200 = CleanAudioBoostMath.computeTargetGainMb(200)
    val g300 = CleanAudioBoostMath.computeTargetGainMb(300)
    val g400 = CleanAudioBoostMath.computeTargetGainMb(400)

    assertEquals(0, g100)
    assertTrue("Gain must strictly increase with boost", g100 < g150 && g150 < g200 && g200 < g300 && g300 < g400)
    assertEquals(CleanAudioBoostMath.MAX_LOUDNESS_GAIN_MB, g400)
    assertEquals(18.0f, CleanAudioBoostMath.computeDynamicsPreGainDb(400), 0.01f)

    // Voice clarity EQ stays flat <= 180%, trims sub-bass and lifts dialogue above 180%
    assertEquals(0, CleanAudioBoostMath.computeVoiceClarityEqMillibels(180, 60))
    assertEquals(0, CleanAudioBoostMath.computeVoiceClarityEqMillibels(180, 2000))
    assertTrue("Sub-bass must be trimmed at 400% to prevent clipping", CleanAudioBoostMath.computeVoiceClarityEqMillibels(400, 80) < 0)
    assertTrue("Dialogue band must be lifted at 400% for vocal clarity", CleanAudioBoostMath.computeVoiceClarityEqMillibels(400, 2000) > 0)
  }

  @Test
  fun selectBestResumeHint_prefersFresherCrossDeviceTraktProgressOverOlderLocal() {
    val local = PlaybackProgressRecord(
      contentKey = "series:blade runner|s1e8",
      displayTitle = "Blade Runner S01E08",
      positionMs = 600_000L, // 10 min of 60 min (16.6%)
      durationMs = 3_600_000L,
      updatedAtMs = 1_000_000L
    )
    val newerTrakt = TraktPlaybackProgressItem(
      playbackId = 999L,
      contentKey = "series:blade runner|s1e8",
      title = "Blade Runner",
      isMovie = false,
      seasonNumber = 1,
      episodeNumber = 8,
      progressPercent = 50.0f,
      runtimeMinutes = 60,
      pausedAtMs = 2_000_000L
    )

    val resolved = TvPreferencesRepository.selectBestResumeHint(local, newerTrakt)
    assertTrue("Newer Trakt timestamp should win", resolved.fromTraktSync)
    assertEquals(50.0f, resolved.progressPercent, 0.01f)
    assertEquals(1_800_000L, resolved.positionMs)

    // Conversely, if local is newer than Trakt, keep exact local milliseconds
    val olderTrakt = newerTrakt.copy(pausedAtMs = 500_000L)
    val localWins = TvPreferencesRepository.selectBestResumeHint(local, olderTrakt)
    assertFalse("Newer local progress should win", localWins.fromTraktSync)
    assertEquals(600_000L, localWins.positionMs)
  }

  @Test
  fun mergeTraktPlaybackIntoHistory_addsNewCrossDeviceItemsAndClearsStaleEpisodeUrl() {
    val existing = listOf(
      HistoryEntry(
        id = "local_1",
        title = "The Good Place S03E08",
        url = "https://topcinema.io/series/the-good-place-s3e8/",
        portal = StreamingPortal.TOP_CINEMA,
        timestamp = 1_000_000L,
        seasonNumber = 3,
        episodeNumber = 8,
        isSeries = true
      )
    )
    val traktItems = listOf(
      // Other device moved forward to S03E09 -> stale local S03E08 URL must be cleared!
      TraktPlaybackProgressItem(
        playbackId = 101L,
        contentKey = "series:the good place|s3e9",
        title = "The Good Place",
        isMovie = false,
        seasonNumber = 3,
        episodeNumber = 9,
        progressPercent = 42.5f,
        runtimeMinutes = 22,
        pausedAtMs = 2_000_000L
      ),
      // Brand new movie paused on TV -> added with blank URL for live portal resolution on mobile
      TraktPlaybackProgressItem(
        playbackId = 202L,
        contentKey = "movie:interstellar",
        title = "Interstellar",
        isMovie = true,
        progressPercent = 35.0f,
        runtimeMinutes = 169,
        pausedAtMs = 2_500_000L
      )
    )

    val merged = TvPreferencesRepository.mergeTraktPlaybackIntoHistory(
      existingHistory = existing,
      traktItems = traktItems,
      defaultPortal = StreamingPortal.TOP_CINEMA
    )

    assertEquals(2, merged.size)
    // Sorted newest first -> Interstellar then The Good Place
    val movieEntry = merged[0]
    assertEquals("Interstellar", movieEntry.title)
    assertFalse(movieEntry.isSeries)
    assertEquals("", movieEntry.url)
    assertTrue(movieEntry.fromTraktSync)
    assertEquals(202L, movieEntry.traktPlaybackId)

    val seriesEntry = merged[1]
    assertEquals(3, seriesEntry.seasonNumber)
    assertEquals(9, seriesEntry.episodeNumber)
    assertEquals("Stale episode URL must be cleared when another device moved episodes", "", seriesEntry.url)
    assertEquals(42.5f, seriesEntry.traktProgressPercent, 0.01f)
  }

  @Test
  fun continueWatchingHelper_detectsUnusableUrlsAndTriggersAutoRecoverySafely() {
    // Blank URL (e.g., synced from Trakt) -> not directly usable, must live-resolve
    assertFalse(
      ContinueWatchingHelper.isDirectlyUsableWatchUrl("", StreamingPortal.TOP_CINEMA, isSeries = true, androidSdkInt = 34)
    )
    // Search page URL -> not directly usable
    assertFalse(
      ContinueWatchingHelper.isDirectlyUsableWatchUrl(
        "https://topcinema.io/search/?query=Silo",
        StreamingPortal.TOP_CINEMA,
        isSeries = true,
        androidSdkInt = 34
      )
    )
    // Android 7.1.2 (SDK 25) + WatchSeries series URL -> reject so live resolver picks direct-stream portal
    assertFalse(
      ContinueWatchingHelper.isDirectlyUsableWatchUrl(
        "https://watchseries.bar/tv/silo/12345/1/2",
        StreamingPortal.WATCH_SERIES,
        isSeries = true,
        androidSdkInt = 25
      )
    )
    // Valid TopCinema watch URL on Android 7.1.2 -> usable (with auto-recovery safety net)
    assertTrue(
      ContinueWatchingHelper.isDirectlyUsableWatchUrl(
        "https://topcinema.io/episode/silo-s01e02/",
        StreamingPortal.TOP_CINEMA,
        isSeries = true,
        androidSdkInt = 25
      )
    )

    // Auto-recovery triggers on timeout (null) or empty scrape result
    assertTrue(ContinueWatchingHelper.needsAutoPortalRecovery(null, allowAutoPortalRecovery = true, titleHint = "Silo"))
    assertTrue(
      ContinueWatchingHelper.needsAutoPortalRecovery(
        ScrapedSeriesStructure(seriesTitle = "Silo"),
        allowAutoPortalRecovery = true,
        titleHint = "Silo"
      )
    )
    // Does NOT trigger when disabled (prevents infinite recovery loop)
    assertFalse(ContinueWatchingHelper.needsAutoPortalRecovery(null, allowAutoPortalRecovery = false, titleHint = "Silo"))
    // Does NOT trigger when a playable direct server exists
    val playableStructure = ScrapedSeriesStructure(
      seriesTitle = "Silo",
      watchServers = listOf(ScrapedWatchServer(id = "srv_1", name = "VidTube", embedUrl = "https://vidtube.example/embed/1", isDirectEmbed = true))
    )
    assertFalse(
      ContinueWatchingHelper.needsAutoPortalRecovery(
        playableStructure,
        allowAutoPortalRecovery = true,
        titleHint = "Silo"
      )
    )
  }

  @Test
  fun resumeCountdownHelpers_formatTenSecondCountdownWithWesternDigits() {
    assertEquals(10, RESUME_AUTO_COUNTDOWN_SECONDS)
    assertEquals("استكمال (10)", formatResumeCountdownButtonLabel(10))
    assertEquals("استكمال (5)", formatResumeCountdownButtonLabel(5))
    assertEquals("استكمال (0)", formatResumeCountdownButtonLabel(0))
    assertEquals("استكمال (0)", formatResumeCountdownButtonLabel(-3))

    assertEquals("00:45", formatPlaybackTimestampMs(45_000L))
    assertEquals("12:34", formatPlaybackTimestampMs(754_000L))
    assertEquals("01:02:03", formatPlaybackTimestampMs(3_723_000L))
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25])
class TraktPlaybackParsingAndroid7Test {

  @Test
  fun parsePlaybackProgressArray_parsesMoviesAndEpisodesAndFiltersInvalidBounds() {
    val sampleJson = """
      [
        {
          "progress": 45.2,
          "paused_at": "2026-11-28T22:15:00.000Z",
          "id": 1111,
          "type": "episode",
          "episode": { "season": 1, "number": 8, "title": "Finale", "runtime": 61 },
          "show": { "title": "Blade Runner", "ids": { "trakt": 55, "slug": "blade-runner", "imdb": "tt1234567" } }
        },
        {
          "progress": 0.4,
          "paused_at": "2026-11-28T20:00:00.000Z",
          "id": 2222,
          "type": "episode",
          "episode": { "season": 1, "number": 1, "title": "Pilot", "runtime": 45 },
          "show": { "title": "Too Early Show", "ids": { "trakt": 56 } }
        },
        {
          "progress": 97.5,
          "paused_at": "2026-11-28T21:00:00.000Z",
          "id": 3333,
          "type": "movie",
          "movie": { "title": "Almost Finished Movie", "runtime": 120, "ids": { "trakt": 77 } }
        },
        {
          "progress": 33.8,
          "paused_at": "2026-11-28T23:00:00.000Z",
          "id": 4444,
          "type": "movie",
          "movie": { "title": "Dune", "runtime": 155, "ids": { "trakt": 88, "slug": "dune", "imdb": "tt1160419" } }
        }
      ]
    """.trimIndent()

    val parsed = TraktSyncService.parsePlaybackProgressArray(sampleJson)
    assertEquals("Only items in [1%, 95%) should be kept", 2, parsed.size)
    // Sorted newest paused_at first -> Dune (23:00) then Blade Runner (22:15)
    assertEquals("Dune", parsed[0].title)
    assertTrue(parsed[0].isMovie)
    assertEquals(33.8f, parsed[0].progressPercent, 0.01f)
    assertEquals(155, parsed[0].runtimeMinutes)

    assertEquals("Blade Runner", parsed[1].title)
    assertFalse(parsed[1].isMovie)
    assertEquals(1, parsed[1].seasonNumber)
    assertEquals(8, parsed[1].episodeNumber)
    assertEquals(45.2f, parsed[1].progressPercent, 0.01f)
    assertEquals(61, parsed[1].runtimeMinutes)
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SpacePowerFanEnhancementsUnitTest {

  @Test
  fun streamingPortal_placesFMoviesDirectlyBelowTopCinema() {
    val portals = StreamingPortal.values().toList()
    val topCinemaIdx = portals.indexOf(StreamingPortal.TOP_CINEMA)
    val fMoviesIdx = portals.indexOf(StreamingPortal.F_MOVIES)
    assertTrue("TopCinema must exist", topCinemaIdx >= 0)
    assertEquals("FMovies must appear immediately after TopCinema", topCinemaIdx + 1, fMoviesIdx)
    assertEquals("fmovies", StreamingPortal.F_MOVIES.id)
    assertEquals("إف موفيس", StreamingPortal.F_MOVIES.displayNameArabic)
    assertEquals("https://ww.fmoviess.org/home/", StreamingPortal.F_MOVIES.homeUrl)

    assertEquals("flixer", StreamingPortal.FLIXER.id)
    assertEquals("فليكسر", StreamingPortal.FLIXER.displayNameArabic)
    assertEquals("https://flixer.gd/", StreamingPortal.FLIXER.homeUrl)
  }

  @Test
  fun arabicPartAndHighEpisodeParsing_handlesJuzOrdinalsAndEpisodesOver300() {
    val svc = com.example.data.SearchAndSubtitlesService()

    assertEquals(1, com.example.data.SearchAndSubtitlesService.parseArabicOrdinalSeason("المحقق كونان الجزء الأول"))
    assertEquals(11, com.example.data.SearchAndSubtitlesService.parseArabicOrdinalSeason("المحقق-كونان-الجزء-الحادي-عشر"))
    assertEquals(25, com.example.data.SearchAndSubtitlesService.parseArabicOrdinalSeason("المحقق كونان الجزء الخامس والعشرون"))
    assertEquals(4, svc.extractSeasonNumberFromText("https://spacepowerfan.com/anime/المحقق-كونان-الجزء-4/"))

    assertEquals(1024, svc.extractEpisodeNumberFromText("https://spacepowerfan.com/watch/المحقق-كونان-مدبلج-الحلقة-1024/"))
    assertEquals(450, svc.extractEpisodeNumberFromText("المحقق كونان الجزء العاشر الحلقة 450 مدبلج"))

    assertEquals(
      "المحقق كونان",
      com.example.data.SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix("المحقق كونان - الجزء الخامس الحلقة 215")
    )
  }

  @Test
  fun spacePowerFan_collectsSeasonsEpisodesAndIgnoresLoginLinks() {
    val svc = com.example.data.SearchAndSubtitlesService()
    val html = """
      <html>
        <head><title>المحقق كونان الجزء الثاني - سبيس باور فان</title></head>
        <body>
          <nav>
            <a href="https://spacepowerfan.com/account/login/?redirect_to=https://spacepowerfan.com/watch/ep-1/">تسجيل الدخول الحلقة 99</a>
          </nav>
          <div class="anime-parts">
            <a href="https://spacepowerfan.com/anime/conan-part-1/" title="المحقق كونان الجزء الأول">الجزء الأول</a>
            <a href="https://spacepowerfan.com/anime/conan-part-2/" title="المحقق كونان الجزء الثاني">الجزء الثاني</a>
            <a href="https://spacepowerfan.com/anime/conan-part-11/" title="المحقق كونان الجزء الحادي عشر">الجزء الحادي عشر</a>
          </div>
          <div class="episodes-list">
            <a href="https://spacepowerfan.com/watch/conan-ep-301/">الحلقة 301</a>
            <a href="https://spacepowerfan.com/watch/conan-ep-302/">الحلقة 302</a>
            <a href="https://spacepowerfan.com/watch/conan-part-3-ep-350/" title="الجزء الثالث الحلقة 350">الحلقة 350</a>
          </div>
        </body>
      </html>
    """.trimIndent()

    val baseUrl = "https://spacepowerfan.com/anime/conan-part-2/"
    val doc = org.jsoup.Jsoup.parse(html, baseUrl)
    val seasonMap = linkedMapOf<Int, String>()
    svc.collectArabicPortalSeasonsFromDoc(
      doc = doc,
      baseUrl = baseUrl,
      portal = StreamingPortal.FLIXER,
      showTokens = listOf("كونان"),
      seasonMap = seasonMap
    )
    assertEquals("Should collect parts 1, 2, 11", setOf(1, 2, 11), seasonMap.keys)

    val episodes = mutableListOf<com.example.model.ScrapedEpisodeItem>()
    val seen = mutableSetOf<Int>()
    svc.collectArabicPortalEpisodesFromDoc(
      doc = doc,
      baseUrl = baseUrl,
      portal = StreamingPortal.FLIXER,
      activeSeasonNumber = 2,
      showTokens = listOf("كونان"),
      episodes = episodes,
      seenEpNums = seen
    )
    assertEquals("Should collect episodes 301 & 302, skip part-3 ep-350 and login link", listOf(301, 302), episodes.map { it.episodeNumber })
    assertTrue("No episode URL may contain /account/login", episodes.none { it.url.contains("/account/login") })
  }

  @Test
  fun spacePowerFan_detectsLoginGateBuildsFallbacksAndExtractsVideoServers() {
    val svc = com.example.data.SearchAndSubtitlesService()

    val loginUrl = "https://spacepowerfan.com/account/login/?redirect_to=https%3A%2F%2Fspacepowerfan.com%2Fwatch%2Fconan-ep-1%2F"
    val loginDoc = org.jsoup.Jsoup.parse("<form id='loginform'><input name='log'/><button name='wp-submit'>Login</button></form>", loginUrl)
    assertTrue("Login redirect URL & form must be flagged", svc.isSpacePowerFanLoginGate(loginUrl, loginDoc))

    val fallbacks = svc.buildSpacePowerFanFallbackUrls("https://spacepowerfan.com/watch/conan-ep-1/")
    assertEquals(
      listOf(
        "https://spacepowerfan.com/anime/conan-ep-1/",
        "https://spacepowerfan.com/episode/conan-ep-1/",
        "https://spacepowerfan.com/episodes/conan-ep-1/"
      ),
      fallbacks
    )

    val encodedIframe = android.util.Base64.encodeToString(
      "<iframe src=\"https://vidmoly.to/embed-abc123.html\"></iframe>".toByteArray(Charsets.UTF_8),
      android.util.Base64.NO_WRAP
    )
    val watchHtml = """
      <html>
        <body>
          <img data-src="https://spacepowerfan.com/wp-content/uploads/poster.jpg" />
          <video controls>
            <source src="https://cdn.spacepowerfan.com/videos/conan-01.mp4" size="720" />
          </video>
          <div class="servers">
            <a data-embed="https://ok.ru/videoembed/123456">سيرفر OK</a>
            <a href="https://www.dailymotion.com/video/x8abcde">Dailymotion</a>
            <a href="https://spacepowerfan.com/account/login/">تسجيل الدخول</a>
          </div>
          <script>
            var playerHtml = atob("$encodedIframe");
          </script>
        </body>
      </html>
    """.trimIndent()
    val watchDoc = org.jsoup.Jsoup.parse(watchHtml, "https://spacepowerfan.com/anime/conan-ep-1/")
    val servers = mutableListOf<ScrapedWatchServer>()
    val seen = mutableSetOf<String>()
    svc.collectServersFromDocument(
      doc = watchDoc,
      pageOrigin = "https://spacepowerfan.com",
      baseUrl = "https://spacepowerfan.com/anime/conan-ep-1/",
      portal = StreamingPortal.FLIXER,
      addServer = { name, rawUrl, q, isDirect ->
        if (seen.add(rawUrl) && !rawUrl.endsWith(".jpg") && !rawUrl.contains("/account/login")) {
          servers.add(ScrapedWatchServer("s_${servers.size + 1}", name, rawUrl, q, isDirect))
        }
      }
    )

    val urls = servers.map { it.embedUrl }
    assertTrue("Should extract direct MP4 from <video><source>", urls.contains("https://cdn.spacepowerfan.com/videos/conan-01.mp4"))
    assertTrue("Should extract data-embed ok.ru", urls.contains("https://ok.ru/videoembed/123456"))
    assertTrue("Should extract mirror dailymotion link", urls.contains("https://www.dailymotion.com/video/x8abcde"))
    assertTrue("Should decode atob() iframe embed", urls.contains("https://vidmoly.to/embed-abc123.html"))
    assertFalse("Must ignore <img data-src=...jpg>", urls.any { it.endsWith(".jpg") })
  }

  @Test
  fun spacePowerFan_unwrapsVideoEmbedPageWrapperInsteadOfPassingHtmlToExoPlayer() {
    val svc = com.example.data.SearchAndSubtitlesService()
    val wrapperUrl =
      "https://spacepowerfan.com/video-embed-page/?video_url=https%3A%2F%2Fccdko90.com%2Fvideos%2Fcnani%2FEP24.mp4"

    assertFalse(
      "Embed wrapper page with .mp4 in query param must NOT be mistaken for direct .mp4 file",
      svc.hasDirectMediaPathExtension(wrapperUrl)
    )
    assertTrue(
      "Embed wrapper URL must still be treated as an embed iframe URL",
      StreamingPortal.isEmbedIframeUrl(wrapperUrl)
    )

    val (unwrappedUrl, headers) = svc.unwrapProxyStreamUrl(wrapperUrl)
    assertEquals("https://ccdko90.com/videos/cnani/EP24.mp4", unwrappedUrl)
    assertEquals(wrapperUrl, headers["Referer"])

    // Even if embed page HTML echoes its own wrapper URL or uses JS-only rendering, resolution must yield the real .mp4
    val jsOnlyEmbedHtml = """
      <html>
        <head><link rel="canonical" href="$wrapperUrl" /></head>
        <body><video id="player"></video><script>const q = new URLSearchParams(location.search).get('video_url');</script></body>
      </html>
    """.trimIndent()
    val resolvedFromHtml = svc.resolveDirectStreamFromEmbedHtml(wrapperUrl, jsOnlyEmbedHtml)
    assertEquals("https://ccdko90.com/videos/cnani/EP24.mp4", resolvedFromHtml.primaryStreamUrl)
    assertEquals(wrapperUrl, resolvedFromHtml.refererUrl)

    // Watch page with Server1/4shared/Mega onclick buttons & wrapper iframe
    val watchHtml = """
      <html>
        <body>
          <iframe src="$wrapperUrl"></iframe>
          <div class="servers">
            <button onclick="loadServer('https://www.4shared.com/video/abc123/ep1.htm')">4shared</button>
            <button onclick="loadServer('$wrapperUrl')">Server1</button>
            <button onclick="loadServer('https://mega.nz/embed/xyz987')">Mega</button>
          </div>
        </body>
      </html>
    """.trimIndent()
    val watchDoc = org.jsoup.Jsoup.parse(watchHtml, "https://spacepowerfan.com/watch/conan-ep-24/")
    val servers = mutableListOf<ScrapedWatchServer>()
    val seen = mutableSetOf<String>()
    svc.collectServersFromDocument(
      doc = watchDoc,
      pageOrigin = "https://spacepowerfan.com",
      baseUrl = "https://spacepowerfan.com/watch/conan-ep-24/",
      portal = StreamingPortal.FLIXER,
      addServer = { name, rawUrl, q, isDirect ->
        if (seen.add(rawUrl)) {
          servers.add(ScrapedWatchServer("s_${servers.size + 1}", name, rawUrl, q, isDirect))
        }
      }
    )
    val serverUrls = servers.map { it.embedUrl }
    assertTrue("Should collect video-embed-page server", serverUrls.contains(wrapperUrl))
    assertTrue("Should collect 4shared onclick server", serverUrls.contains("https://www.4shared.com/video/abc123/ep1.htm"))
    assertTrue("Should collect Mega onclick server", serverUrls.contains("https://mega.nz/embed/xyz987"))
  }

  @Test
  fun spacePowerFan_emptySearchPageReturnsEmptyListInsteadOfMenuLinks() {
    val svc = com.example.data.SearchAndSubtitlesService()
    val emptySearchHtml = """
      <html>
        <body>
          <header>
            <nav class="main-menu">
              <a href="https://spacepowerfan.com/">الرئيسية</a>
              <a href="https://spacepowerfan.com/anime/">الأنمي</a>
              <a href="https://spacepowerfan.com/series/">المسلسلات</a>
              <a href="https://spacepowerfan.com/cartoon/">الكرتون</a>
              <a href="https://spacepowerfan.com/anime/featured-banner/">أنمي مقترح في القائمة</a>
            </nav>
          </header>
          <main id="main">
            <section class="no-results not-found">
              <h1>لا توجد نتائج</h1>
              <p>لم يتم العثور على ما تبحث عنه.</p>
            </section>
          </main>
          <footer>
            <a href="https://spacepowerfan.com/anime/footer-item/">رابط الفوتر</a>
          </footer>
        </body>
      </html>
    """.trimIndent()
    val emptyDoc = org.jsoup.Jsoup.parse(emptySearchHtml, "https://spacepowerfan.com/?s=sabeq")
    val emptyResults = svc.parseSpacePowerFanSearchDoc(emptyDoc)
    assertTrue("Empty search page must return emptyList and never scrape nav/footer links", emptyResults.isEmpty())

    val realSearchHtml = """
      <html>
        <body>
          <header><nav><a href="https://spacepowerfan.com/anime/">الأنمي</a></nav></header>
          <main id="main">
            <article class="post-item">
              <a href="https://spacepowerfan.com/anime/المحقق-كونان-مدبلج/" title="المحقق كونان مدبلج">
                <img src="https://spacepowerfan.com/wp-content/uploads/conan.jpg" alt="المحقق كونان مدبلج" />
                <h3>المحقق كونان مدبلج</h3>
              </a>
            </article>
          </main>
        </body>
      </html>
    """.trimIndent()
    val realDoc = org.jsoup.Jsoup.parse(realSearchHtml, "https://spacepowerfan.com/?s=conan")
    val realResults = svc.parseSpacePowerFanSearchDoc(realDoc)
    assertEquals(1, realResults.size)
    assertEquals("المحقق كونان مدبلج", realResults.first().title)
    assertEquals("https://spacepowerfan.com/anime/المحقق-كونان-مدبلج/", realResults.first().url)
  }
}

