package com.example

import com.example.model.MatchStatus
import com.example.model.MatchesFeedSnapshot
import com.example.model.SourceType
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsSourceRole
import com.example.model.SportsStreamOption
import com.example.model.StreamingPortal
import com.example.sports.GoalAdapter
import com.example.sports.LiveHdAdapter
import com.example.sports.ProfMatchAdapter
import com.example.sports.SportsAdBlockPolicy
import com.example.sports.SportsHtmlToolkit
import com.example.sports.SportsMatchMergerAndSelector
import com.example.sports.SportsMatchesRepository
import com.example.sports.SportsSourceAdapter
import com.example.sports.YacineAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Calendar

class SportsMatchesUnitTest {

  @Test
  fun sourceSeparation_allSixDefaultSportsSourcesHaveCorrectRolesAndIsolation() {
    for (portal in StreamingPortal.values()) {
      assertEquals(SourceType.GENERAL, portal.sourceType)
    }

    val defaults = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
    assertEquals(6, defaults.size)
    assertTrue(defaults.all { it.sourceType == SourceType.SPORTS })

    val streamsSources = defaults.filter { it.sourceRole == SportsSourceRole.STREAMS }
    val scoresSources = defaults.filter { it.sourceRole == SportsSourceRole.SCORES }
    assertEquals(4, streamsSources.size)
    assertEquals(2, scoresSources.size)

    assertEquals(
      listOf(
        "https://yalla-shoot.direct/",
        "https://egylive.tv/",
        "https://livehdfutball.live/",
        "https://yacinews.com/"
      ),
      streamsSources.map { it.baseUrl }
    )
    assertEquals(
      listOf(
        "https://prof-match.com/",
        "https://www.goal.com/ar"
      ),
      scoresSources.map { it.baseUrl }
    )
    assertTrue(defaults.first { it.adapterType == SportsAdapterType.YACINE }.isExperimental)
    assertFalse(defaults.first { it.adapterType == SportsAdapterType.LIVE_HD }.isExperimental)
  }

  @Test
  fun profMatchAdapter_parsesVerifiedHtmlScoresAndConvertsCasablancaToCairoTimeZone() = runBlocking {
    val cfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.PROF_MATCH }
    val adapter = ProfMatchAdapter(cfg)

    assertEquals("https://prof-match.com/?page_id=1087&prof_day=-1", adapter.buildDayUrl(-1))
    assertEquals("https://prof-match.com/?page_id=1087&prof_day=0", adapter.buildDayUrl(0))
    assertEquals("https://prof-match.com/?page_id=1087&prof_day=1", adapter.buildDayUrl(1))
    assertTrue(adapter.getStreams("https://prof-match.com/match/1").isEmpty())

    val html = """
      <div class="prof-league">
        <h3 class="prof-league-name">الدوري المصري</h3>
        <div class="prof-match" data-prof-status="FT" data-prof-fixture="1001" data-prof-match-title="Al Ahly vs Zamalek">
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/1577.png"/><span class="prof-team-name">Al Ahly</span></div>
          <div class="prof-score"><b>3</b><b>–</b><b>1</b><span>انتهت</span></div>
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/1040.png"/><span class="prof-team-name">Zamalek</span></div>
        </div>
        <div class="prof-match" data-prof-status="NS" data-prof-fixture="1002" data-prof-match-title="Real Madrid vs Barcelona">
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/541.png"/><span class="prof-team-name">Real Madrid</span></div>
          <div class="prof-score"><span dir="ltr">18:00</span><span>لم تبدأ</span></div>
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/529.png"/><span class="prof-team-name">Barcelona</span></div>
        </div>
        <div class="prof-match" data-prof-status="PST" data-prof-fixture="1003" data-prof-match-title="Chelsea vs Arsenal">
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/49.png"/><span class="prof-team-name">Chelsea</span></div>
          <div class="prof-score"><span>مؤجلة</span></div>
          <div class="prof-team"><img src="https://cdn.prof-match.com/teams/42.png"/><span class="prof-team-name">Arsenal</span></div>
        </div>
      </div>
    """.trimIndent()

    val matches = adapter.parseMatchesDocument(Jsoup.parse(html, cfg.baseUrl))
    assertEquals(3, matches.size)

    val ft = matches[0]
    assertEquals(MatchStatus.FINISHED, ft.status)
    assertEquals("3", ft.scoreHome)
    assertEquals("1", ft.scoreAway)
    assertEquals(SportsSourceRole.SCORES, ft.sourceRole)

    val ns = matches[1]
    assertEquals(MatchStatus.UPCOMING, ns.status)
    assertEquals("", ns.scoreHome)
    assertEquals("", ns.scoreAway)
    // Verify real TimeZone conversion (Africa/Casablanca -> Africa/Cairo) matches Calendar computation
    val expectedCal = Calendar.getInstance(SportsHtmlToolkit.CASABLANCA_TZ).apply {
      set(Calendar.HOUR_OF_DAY, 18)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    assertEquals(SportsHtmlToolkit.formatCairoTime24(expectedCal.timeInMillis), ns.kickoffTimeCairo24)

    val pst = matches[2]
    assertEquals(MatchStatus.POSTPONED, pst.status)
    assertEquals("", pst.scoreHome)
  }

  @Test
  fun liveHdAdapter_parsesVerifiedHtmlDataSrcLogosAndServersWithEmbedFallback() {
    val cfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.LIVE_HD }
    val adapter = LiveHdAdapter(cfg)

    val listHtml = """
      <div class="AY_Match live">
        <a href="/matches/liverpool-vs-arsenal">
          <div class="MT_Team TM1">
            <div class="TM_Logo"><img src="data:image/gif;base64,R0lGOD" data-src="https://cdn.livehd.test/teams/40.png"/></div>
            <div class="TM_Name">ليفربول</div>
          </div>
          <div class="MT_Data">
            <span class="MT_Time">06:00 PM</span>
            <span class="RS-goals">2</span><span class="RS-goals">1</span>
            <div class="MT_Stat">جارية الآن 64'</div>
          </div>
          <div class="MT_Team TM2">
            <div class="TM_Logo"><img src="data:image/gif;base64,R0lGOD" data-src="https://cdn.livehd.test/teams/42.png"/></div>
            <div class="TM_Name">أرسنال</div>
          </div>
          <div class="MT_Info"><ul><li>beIN Sports 1</li><li>عصام الشوالي</li><li>إنجلترا، الدوري الإنجليزي</li></ul></div>
        </a>
      </div>
      <div class="AY_Match not-started">
        <a href="/matches/inter-vs-milan">
          <div class="MT_Team TM1">
            <div class="TM_Logo"><img data-src="https://cdn.livehd.test/teams/505.png"/></div>
            <div class="TM_Name">إنتر ميلان</div>
          </div>
          <div class="MT_Data">
            <span class="MT_Time">09:45 PM</span>
            <span class="RS-goals">0</span><span class="RS-goals">0</span>
            <div class="MT_Stat">لم تبدأ</div>
          </div>
          <div class="MT_Team TM2">
            <div class="TM_Logo"><img data-src="https://cdn.livehd.test/teams/489.png"/></div>
            <div class="TM_Name">ميلان</div>
          </div>
          <div class="MT_Info"><ul><li>إيطاليا، الدوري الإيطالي</li></ul></div>
        </a>
      </div>
    """.trimIndent()

    val parsed = adapter.parseMatchesDocument(Jsoup.parse(listHtml, cfg.baseUrl))
    assertEquals(2, parsed.size)

    val live = parsed[0]
    assertEquals(MatchStatus.LIVE, live.status)
    assertEquals("64'", live.liveMinute)
    assertEquals("2", live.scoreHome)
    assertEquals("1", live.scoreAway)
    assertEquals("https://cdn.livehd.test/teams/40.png", live.homeLogoUrl)
    assertEquals("https://cdn.livehd.test/teams/42.png", live.awayLogoUrl)
    assertEquals("18:00", live.kickoffTimeCairo24)
    assertEquals("إنجلترا، الدوري الإنجليزي", live.leagueName)

    // Not-started card must NEVER emit fake "0 - 0"
    val upcoming = parsed[1]
    assertEquals(MatchStatus.UPCOMING, upcoming.status)
    assertEquals("", upcoming.scoreHome)
    assertEquals("", upcoming.scoreAway)
    assertEquals("21:45", upcoming.kickoffTimeCairo24)

    // Server buttons + embed iframe fallback
    val matchPageHtml = """
      <html><body>
        <div class="servers-list">
          <a data-embed="https://player.livehdfutball.live/s1" data-quality="480p">سيرفر عربي 480p</a>
        </div>
        <iframe src="https://embed.livehdfutball.live/fallback-player"></iframe>
      </body></html>
    """.trimIndent()
    val streams = adapter.parseStreamsDocument(
      Jsoup.parse(matchPageHtml, "https://livehdfutball.live/matches/liverpool-vs-arsenal"),
      "https://livehdfutball.live/matches/liverpool-vs-arsenal"
    )
    assertEquals(2, streams.size)
    assertTrue(streams.any { it.streamUrl == "https://player.livehdfutball.live/s1" })
    assertTrue(streams.any { it.streamUrl == "https://embed.livehdfutball.live/fallback-player" })
  }

  @Test
  fun goalAdapter_dedupesByHrefParsesScoreAndExtractsNextDataGoalsAndLineups() = runBlocking {
    val cfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.GOAL }
    val adapter = GoalAdapter(cfg)
    assertTrue(adapter.getStreams("https://www.goal.com/ar/match/1").isEmpty())

    val listHtml = """
      <header>
        <a class="fco-match-card" status="RESULT" data-state="FULL_TIME" href="/ar/match/ahly-vs-pyramids/123">
          <span class="fco-match-card__competition">الدوري المصري</span>
          <span class="fco-match-state">انتهت</span>
          <div class="fco-match-card__team fco-match-card__team--home">
            <img src="https://cdn.goal.com/teams/1577.png"/>
            <span class="fco-team-name fco-long-name">الأهلي</span>
            <span class="fco-match-card__score">2</span>
          </div>
          <div class="fco-match-card__team fco-match-card__team--away">
            <img src="https://cdn.goal.com/teams/8888.png"/>
            <span class="fco-team-name fco-long-name">بيراميدز</span>
            <span class="fco-match-card__score">0</span>
          </div>
        </a>
      </header>
      <main>
        <!-- Duplicate card with identical href must be deduped -->
        <a class="fco-match-card" status="RESULT" data-state="FULL_TIME" href="/ar/match/ahly-vs-pyramids/123">
          <span class="fco-match-card__competition">الدوري المصري</span>
          <span class="fco-match-state">انتهت</span>
          <div class="fco-match-card__team fco-match-card__team--home">
            <span class="fco-team-name fco-long-name">الأهلي</span>
            <span class="fco-match-card__score">2</span>
          </div>
          <div class="fco-match-card__team fco-match-card__team--away">
            <span class="fco-team-name fco-long-name">بيراميدز</span>
            <span class="fco-match-card__score">0</span>
          </div>
        </a>
      </main>
    """.trimIndent()

    val parsed = adapter.parseMatchesDocument(Jsoup.parse(listHtml, cfg.baseUrl))
    assertEquals(1, parsed.size)
    assertEquals(MatchStatus.FINISHED, parsed[0].status)
    assertEquals("2", parsed[0].scoreHome)
    assertEquals("0", parsed[0].scoreAway)
    assertEquals("الدوري المصري", parsed[0].leagueName)

    // Detail page with __NEXT_DATA__ containing goals + lineups
    val detailHtml = """
      <html><head>
        <script id="__NEXT_DATA__" type="application/json">
        {
          "props": {
            "pageProps": {
              "match": {
                "venue": { "name": "استاد القاهرة الدولي" },
                "competition": { "name": "الدوري المصري" },
                "goals": [
                  { "minute": "24", "scorer": { "name": "وسام أبو علي" }, "side": "home" },
                  { "minute": "79", "scorer": { "name": "إمام عاشور" }, "side": "home" }
                ],
                "lineups": {
                  "home": { "teamName": "الأهلي", "formation": "4-3-3", "startingXI": [ { "name": "محمد الشناوي" }, { "name": "إمام عاشور" }, { "name": "وسام أبو علي" } ] },
                  "away": { "teamName": "بيراميدز", "formation": "4-2-3-1", "startingXI": [ { "name": "أحمد الشناوي" }, { "name": "فيستون ماييلي" } ] }
                }
              }
            }
          }
        }
        </script>
      </head><body><h1>الأهلي ضد بيراميدز</h1></body></html>
    """.trimIndent()

    val details = adapter.parseDetailsDocument(
      Jsoup.parse(detailHtml, "https://www.goal.com/ar/match/ahly-vs-pyramids/123"),
      "https://www.goal.com/ar/match/ahly-vs-pyramids/123"
    )
    assertEquals("استاد القاهرة الدولي", details.stadiumName)
    assertEquals(2, details.goals.size)
    assertEquals("24'", details.goals[0].minute)
    assertEquals("وسام أبو علي", details.goals[0].scorer)
    assertEquals("home", details.goals[0].teamSide)
    assertEquals(2, details.lineups.size)
    assertEquals("4-3-3", details.lineups[0].formation)
    assertTrue(details.lineups[0].players.contains("محمد الشناوي"))
  }

  @Test
  fun yacineAdapter_parsesRenderedDomJsonAndHandlesEmptyCards() {
    val cfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YACINE }
    assertTrue(YacineAdapter.parseYacineDomJson("[]", cfg).isEmpty())

    val json = """
      [
        {
          "homeTeam": "ريال مدريد",
          "awayTeam": "برشلونة",
          "watchUrl": "/live/clasico",
          "timeText": "22:00",
          "statusText": "مباشر 55'",
          "scoreText": "1 - 1",
          "leagueName": "الدوري الإسباني"
        }
      ]
    """.trimIndent()
    val parsed = YacineAdapter.parseYacineDomJson(json, cfg)
    assertEquals(1, parsed.size)
    assertEquals(MatchStatus.LIVE, parsed[0].status)
    assertEquals("55'", parsed[0].liveMinute)
    assertEquals("1", parsed[0].scoreHome)
    assertEquals("1", parsed[0].scoreAway)
    assertEquals("https://yacinews.com/live/clasico", parsed[0].matchUrl)
  }

  @Test
  fun merger_mergesByLogoIdAndBilingualAliasesAndRespectsGoalProfMatchStreamsPriority() {
    assertEquals(
      SportsMatchMergerAndSelector.normalizeTeamName("نادي الأهلي"),
      SportsMatchMergerAndSelector.normalizeTeamName("Al Ahly FC")
    )
    assertEquals(
      SportsMatchMergerAndSelector.normalizeTeamName("ريال مدريد"),
      SportsMatchMergerAndSelector.normalizeTeamName("Real Madrid CF")
    )
    assertEquals("id:529", SportsMatchMergerAndSelector.extractLogoId("https://cdn.example.com/teams/529.png"))

    val kickoff = 1_764_438_000_000L

    val raw = listOf(
      // STREAMS source has older score 1-0
      SportsMatch(
        id = "ys_1",
        sourceId = "sports_yalla_shoot",
        sourceName = "Yalla Shoot",
        sourceRole = SportsSourceRole.STREAMS,
        adapterType = SportsAdapterType.YALLA_SHOOT,
        matchUrl = "https://yalla-shoot.direct/ahly-zamalek",
        homeTeam = "الأهلي",
        awayTeam = "الزمالك",
        homeLogoUrl = "https://cdn.a/teams/1577.png",
        awayLogoUrl = "https://cdn.a/teams/1040.png",
        kickoffEpochMs = kickoff,
        kickoffTimeCairo24 = "20:00",
        status = MatchStatus.LIVE,
        liveMinute = "70'",
        scoreHome = "1",
        scoreAway = "0"
      ),
      // Prof Match (English names) has 2-0
      SportsMatch(
        id = "pm_1",
        sourceId = "sports_prof_match",
        sourceName = "Prof Match",
        sourceRole = SportsSourceRole.SCORES,
        adapterType = SportsAdapterType.PROF_MATCH,
        matchUrl = "",
        homeTeam = "Al Ahly",
        awayTeam = "Zamalek",
        homeLogoUrl = "https://cdn.b/teams/1577.png",
        awayLogoUrl = "https://cdn.b/teams/1040.png",
        kickoffEpochMs = kickoff + 5 * 60_000L, // within 20 min window
        kickoffTimeCairo24 = "20:05",
        status = MatchStatus.LIVE,
        liveMinute = "74'",
        scoreHome = "2",
        scoreAway = "0"
      ),
      // Goal (highest priority!) has latest 2-1
      SportsMatch(
        id = "goal_1",
        sourceId = "sports_goal",
        sourceName = "Goal",
        sourceRole = SportsSourceRole.SCORES,
        adapterType = SportsAdapterType.GOAL,
        matchUrl = "https://www.goal.com/ar/match/1",
        homeTeam = "الأهلي",
        awayTeam = "الزمالك",
        leagueName = "الدوري المصري",
        kickoffEpochMs = kickoff,
        kickoffTimeCairo24 = "20:00",
        status = MatchStatus.LIVE,
        liveMinute = "78'",
        scoreHome = "2",
        scoreAway = "1"
      ),
      // Scores-only finished match (must appear with hasStreams = false!)
      SportsMatch(
        id = "goal_only",
        sourceId = "sports_goal",
        sourceName = "Goal",
        sourceRole = SportsSourceRole.SCORES,
        adapterType = SportsAdapterType.GOAL,
        matchUrl = "https://www.goal.com/ar/match/2",
        homeTeam = "برشلونة",
        awayTeam = "إشبيلية",
        leagueName = "الدوري الإسباني",
        status = MatchStatus.FINISHED,
        scoreHome = "3",
        scoreAway = "0"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(2, merged.size)

    val liveCard = merged[0]
    assertEquals(MatchStatus.LIVE, liveCard.status)
    assertEquals(3, liveCard.sourceRefs.size)
    assertTrue(liveCard.hasStreams)
    // Goal score & minute win over Prof Match and Yalla Shoot
    assertEquals("2", liveCard.scoreHome)
    assertEquals("1", liveCard.scoreAway)
    assertEquals("78'", liveCard.liveMinute)
    // Arabic display name kept
    assertEquals("الأهلي", liveCard.homeTeam)

    val scoresOnlyCard = merged[1]
    assertEquals(MatchStatus.FINISHED, scoresOnlyCard.status)
    assertFalse(scoresOnlyCard.hasStreams)
    assertEquals("3", scoresOnlyCard.scoreHome)
    assertEquals("0", scoresOnlyCard.scoreAway)
  }

  @Test
  fun repository_staleCacheKeepsEgyLiveDataOnTimeoutAndRethrowsCancellationException() = runBlocking {
    var nowMs = 1_700_000_000_000L
    var egyLiveShouldFail = false
    var shouldCancel = false

    val egyCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.EGY_LIVE }
    val ysCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YALLA_SHOOT }

    val fakeFactory: (SportsSourceConfig) -> SportsSourceAdapter = { cfg ->
      object : SportsSourceAdapter {
        override val sourceConfig: SportsSourceConfig = cfg
        override suspend fun getLiveMatches(): List<SportsMatch> = getTodayMatches()
        override suspend fun getTodayMatches(): List<SportsMatch> {
          if (shouldCancel) throw CancellationException("The coroutine scope left the composition")
          if (cfg.id == egyCfg.id) {
            if (egyLiveShouldFail) throw IOException("timeout")
            return listOf(
              SportsMatch(
                id = "egy_1",
                sourceId = cfg.id,
                sourceName = cfg.name,
                sourceRole = SportsSourceRole.STREAMS,
                adapterType = SportsAdapterType.EGY_LIVE,
                matchUrl = "https://egylive.tv/m1",
                homeTeam = "الزمالك",
                awayTeam = "بيراميدز",
                status = MatchStatus.UPCOMING,
                kickoffTimeCairo24 = "21:00"
              )
            )
          }
          return listOf(
            SportsMatch(
              id = "ys_1",
              sourceId = cfg.id,
              sourceName = cfg.name,
              sourceRole = SportsSourceRole.STREAMS,
              adapterType = SportsAdapterType.YALLA_SHOOT,
              matchUrl = "https://yalla-shoot.direct/m2",
              homeTeam = "الأهلي",
              awayTeam = "المصري",
              status = MatchStatus.FINISHED,
              scoreHome = "2",
              scoreAway = "0"
            )
          )
        }

        override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? = null
        override suspend fun getStreams(matchId: String): List<SportsStreamOption> = emptyList()
      }
    }

    // Use a minimal fake Prefs only via sourcesProvider/lowRamOverride
    val repo = SportsMatchesRepository(
      prefsRepository = UnsafePrefsHolder.unusedPrefs(),
      appContext = null,
      adapterFactory = fakeFactory,
      clockMs = { nowMs },
      sourcesProvider = { listOf(ysCfg, egyCfg) },
      lowRamOverride = true
    )

    assertEquals(3, repo.maxParallelSources())

    // First fetch: both succeed (and progressive updates fire!)
    val partials = mutableListOf<MatchesFeedSnapshot>()
    val snap1 = repo.getMatchesFeed(forceRefresh = true) { partials.add(it) }
    assertTrue(partials.isNotEmpty())
    assertEquals(2, snap1.allMatches.size)
    assertEquals(1, snap1.finishedMatches.size)
    assertEquals(1, snap1.todayMatches.size)
    assertTrue(snap1.sourceErrors.isEmpty())

    // 2 minutes later: EgyLive times out -> stale cache keeps EgyLive's match with "بيانات قديمة" warning!
    nowMs += 2 * 60_000L
    egyLiveShouldFail = true
    val snap2 = repo.getMatchesFeed(forceRefresh = true)
    assertEquals(2, snap2.allMatches.size) // Total count did NOT drop!
    assertEquals(1, snap2.sourceErrors.size)
    assertTrue(snap2.sourceErrors[0].isStale)
    assertEquals("EgyLive", snap2.sourceErrors[0].sourceName)
    assertEquals("بيانات قديمة", snap2.sourceErrors[0].message)

    // CancellationException MUST be rethrown, never swallowed as a source failure
    shouldCancel = true
    var caughtCancellation = false
    try {
      repo.getMatchesFeed(forceRefresh = true)
    } catch (_: CancellationException) {
      caughtCancellation = true
    }
    assertTrue(caughtCancellation)
  }

  @Test
  fun cairoTimeParsing_formats24hWesternDigits() {
    val (_, hhmmPm) = SportsHtmlToolkit.parseKickoffToCairo("", "٩:٣٠ م")
    assertEquals("21:30", hhmmPm)

    val (_, hhmmIsoUtc) = SportsHtmlToolkit.parseKickoffToCairo("2026-11-29T18:15:00Z", "")
    assertEquals("20:15", hhmmIsoUtc)
  }

  @Test
  fun streamSelector_arabicFirstThenClosestTo480pLowerBeforeHigher() {
    val streams1 = listOf(
      SportsStreamOption("en_480", "s1", "S1", "EN 480", "https://a/1", languageCode = "en", qualityHeight = 480),
      SportsStreamOption("ar_720", "s1", "S1", "AR 720", "https://a/2", languageCode = "ar", qualityHeight = 720),
      SportsStreamOption("ar_360", "s2", "S2", "AR 360", "https://a/3", languageCode = "ar", qualityHeight = 360)
    )
    val chosen1 = SportsMatchMergerAndSelector.selectBestStream(streams1, "ar", 480)
    assertNotNull(chosen1)
    assertEquals("ar_360", chosen1?.id)

    val streams2 = streams1 + SportsStreamOption("ar_480", "s3", "S3", "AR 480", "https://a/4", languageCode = "ar", qualityHeight = 480)
    val chosen2 = SportsMatchMergerAndSelector.selectBestStream(streams2, "ar", 480)
    assertEquals("ar_480", chosen2?.id)

    val streams3 = listOf(
      SportsStreamOption("ar_1080", "s1", "S1", "AR 1080", "https://a/5", languageCode = "ar", qualityHeight = 1080),
      SportsStreamOption("ar_720", "s1", "S1", "AR 720", "https://a/6", languageCode = "ar", qualityHeight = 720)
    )
    val chosen3 = SportsMatchMergerAndSelector.selectBestStream(streams3, "ar", 480)
    assertEquals("ar_720", chosen3?.id)

    val streams4 = listOf(
      SportsStreamOption("ar_480", "s1", "S1", "AR 480", "https://a/7", languageCode = "ar", qualityHeight = 480),
      SportsStreamOption("en_720", "s1", "S1", "EN 720", "https://a/8", languageCode = "en", qualityHeight = 720)
    )
    val chosen4 = SportsMatchMergerAndSelector.selectBestStream(streams4, "en", 720)
    assertEquals("en_720", chosen4?.id)
  }

  @Test
  fun adBlockPolicy_locksDownExternalRedirectsPopupsAndAdDomainsWhileAllowingMedia() {
    val domains = SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS + "custom-pop-ad.xyz"

    assertTrue(SportsAdBlockPolicy.isBlockedAdRequest("https://cdn.popads.net/pop.js", domains, true))
    assertTrue(SportsAdBlockPolicy.isBlockedAdRequest("https://sub.custom-pop-ad.xyz/banner.js", domains, true))
    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://cdn.popads.net/pop.js", domains, false))

    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://edge.streamcdn.net/live/index.m3u8?token=abc", domains, true))
    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://edge.streamcdn.net/live/seg01.ts", domains, true))

    val embedPage = "https://player.yalla-shoot.direct/embed/123"
    assertTrue(SportsAdBlockPolicy.isAllowedNavigationUrl("https://player.yalla-shoot.direct/embed/123?srv=2", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://1xbet.com/promo", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://random-external-site.com/click", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("intent://open#Intent;end", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("market://details?id=com.spam", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://player.yalla-shoot.direct/app.apk", embedPage))
  }

  private object UnsafePrefsHolder {
    fun unusedPrefs(): com.example.data.TvPreferencesRepository {
      val unsafeClass = Class.forName("sun.misc.Unsafe")
      val f = unsafeClass.getDeclaredField("theUnsafe")
      f.isAccessible = true
      val unsafe = f.get(null)
      val alloc = unsafeClass.getMethod("allocateInstance", Class::class.java)
      return alloc.invoke(unsafe, com.example.data.TvPreferencesRepository::class.java) as com.example.data.TvPreferencesRepository
    }
  }
}
