package com.example

import com.example.model.MatchStatus
import com.example.model.MatchesFeedSnapshot
import com.example.model.MergedSportsMatch
import com.example.model.SourceType
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.MatchSourceRef
import com.example.model.SportsSourceConfig
import com.example.model.SportsSourceRole
import com.example.model.SportsStreamOption
import com.example.model.StreamingPortal
import com.example.sports.EspnScoresAdapter
import com.example.sports.FilGoalAdapter
import com.example.sports.GoalAdapter
import com.example.sports.KooraLiveAdapter
import com.example.sports.LiveHdAdapter
import com.example.sports.LivesTvHdAdapter
import com.example.sports.ProfMatchAdapter
import com.example.sports.SportsAdBlockPolicy
import com.example.sports.SportsHtmlToolkit
import com.example.sports.SportsMatchMergerAndSelector
import com.example.sports.SportsMatchesRepository
import com.example.sports.SportsSourceAdapter
import com.example.sports.YacineAdapter
import com.example.sports.YacineTvProAdapter
import com.example.sports.YallaShootAdapter
import com.example.sports.YallakoraAdapter
import com.example.data.AppDiagnosticsLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    assertEquals(12, defaults.size)
    assertTrue(defaults.all { it.sourceType == SourceType.SPORTS })

    val streamsSources = defaults.filter { it.sourceRole == SportsSourceRole.STREAMS }
    val scoresSources = defaults.filter { it.sourceRole == SportsSourceRole.SCORES }
    assertEquals(7, streamsSources.size)
    assertEquals(5, scoresSources.size)

    assertEquals(
      listOf(
        "https://livestvhd.com/",
        "https://yacinews.com/",
        "https://yacinetvpro.site/",
        "https://kooralive.la/",
        "https://yalla-shoot.direct/",
        "https://livehdfutball.live/",
        "https://egylive.tv/"
      ),
      streamsSources.map { it.baseUrl }
    )
    assertEquals(
      listOf(
        "https://www.yallakora.com/match-center",
        "https://www.filgoal.com/matches",
        "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard",
        "https://www.goal.com/ar",
        "https://prof-match.com/"
      ),
      scoresSources.map { it.baseUrl }
    )
    assertTrue(defaults.first { it.adapterType == SportsAdapterType.YALLAKORA }.enabled)
    assertTrue(defaults.first { it.adapterType == SportsAdapterType.FILGOAL }.enabled)
    assertTrue(defaults.first { it.adapterType == SportsAdapterType.ESPN }.enabled)
    assertTrue(defaults.first { it.adapterType == SportsAdapterType.GOAL }.enabled)
    assertFalse(defaults.first { it.adapterType == SportsAdapterType.PROF_MATCH }.enabled)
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
    assertEquals(3, ft.homeScore)
    assertEquals(1, ft.awayScore)
    assertEquals("Prof Match", ft.scoreSource)
    assertEquals(SportsSourceRole.SCORES, ft.sourceRole)

    val ns = matches[1]
    assertEquals(MatchStatus.UPCOMING, ns.status)
    assertNull(ns.homeScore)
    assertNull(ns.awayScore)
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
    assertNull(pst.homeScore)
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
    assertEquals(2, live.homeScore)
    assertEquals(1, live.awayScore)
    assertEquals("LiveHD", live.scoreSource)
    assertEquals("https://cdn.livehd.test/teams/40.png", live.homeLogoUrl)
    assertEquals("https://cdn.livehd.test/teams/42.png", live.awayLogoUrl)
    assertEquals("18:00", live.kickoffTimeCairo24)
    assertEquals("إنجلترا، الدوري الإنجليزي", live.leagueName)

    // Not-started card must NEVER emit fake "0 - 0"
    val upcoming = parsed[1]
    assertEquals(MatchStatus.UPCOMING, upcoming.status)
    assertNull(upcoming.homeScore)
    assertNull(upcoming.awayScore)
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
    assertEquals(2, parsed[0].homeScore)
    assertEquals(0, parsed[0].awayScore)
    assertEquals("Goal", parsed[0].scoreSource)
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
    assertEquals(1, parsed[0].homeScore)
    assertEquals(1, parsed[0].awayScore)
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
        homeScore = 1,
        awayScore = 0,
        scoreSource = "Yalla Shoot"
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
        kickoffEpochMs = kickoff + 5 * 60_000L, // within 3-hour window
        kickoffTimeCairo24 = "20:05",
        status = MatchStatus.LIVE,
        liveMinute = "74'",
        homeScore = 2,
        awayScore = 0,
        scoreSource = "Prof Match"
      ),
      // Goal (highest priority & highest goals!) has latest 2-1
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
        homeScore = 2,
        awayScore = 1,
        scoreSource = "Goal"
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
        homeScore = 3,
        awayScore = 0,
        scoreSource = "Goal"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(2, merged.size)

    val liveCard = merged[0]
    assertEquals(MatchStatus.LIVE, liveCard.status)
    assertEquals(3, liveCard.sourceRefs.size)
    assertTrue(liveCard.hasStreams)
    // Goal score & minute win over Prof Match and Yalla Shoot
    assertEquals(2, liveCard.homeScore)
    assertEquals(1, liveCard.awayScore)
    assertEquals("Goal", liveCard.scoreSource)
    assertEquals("78'", liveCard.liveMinute)
    // Arabic display name kept
    assertEquals("الأهلي", liveCard.homeTeam)

    val scoresOnlyCard = merged[1]
    assertEquals(MatchStatus.FINISHED, scoresOnlyCard.status)
    assertFalse(scoresOnlyCard.hasStreams)
    assertEquals(3, scoresOnlyCard.homeScore)
    assertEquals(0, scoresOnlyCard.awayScore)
    assertEquals("Goal", scoresOnlyCard.scoreSource)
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
              homeScore = 2,
              awayScore = 0,
              scoreSource = cfg.name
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

  @Test
  fun finishedMatch_liveHd00AndGoal04_showsGoal04AndLogsRejectedStreamingZeroZero() {
    AppDiagnosticsLogger.clear()
    val kickoff = 1_764_438_000_000L
    val raw = listOf(
      SportsMatch(
        id = "livehd_1",
        sourceId = "sports_livehd",
        sourceName = "LiveHD",
        sourceRole = SportsSourceRole.STREAMS,
        adapterType = SportsAdapterType.LIVE_HD,
        matchUrl = "https://livehdfutball.live/matches/hoffenheim-vs-augsburg",
        homeTeam = "هوفنهايم",
        awayTeam = "أوغسبورغ",
        leagueName = "ألمانيا، الدوري الألماني",
        kickoffEpochMs = kickoff,
        kickoffTimeCairo24 = "18:30",
        status = MatchStatus.FINISHED,
        homeScore = 0,
        awayScore = 0,
        scoreSource = "LiveHD"
      ),
      SportsMatch(
        id = "goal_1",
        sourceId = "sports_goal",
        sourceName = "Goal",
        sourceRole = SportsSourceRole.SCORES,
        adapterType = SportsAdapterType.GOAL,
        matchUrl = "https://www.goal.com/ar/match/hoffenheim-augsburg",
        homeTeam = "هوفنهايم",
        awayTeam = "أوغسبورغ",
        leagueName = "الدوري الألماني",
        kickoffEpochMs = kickoff,
        kickoffTimeCairo24 = "18:30",
        status = MatchStatus.FINISHED,
        homeScore = 0,
        awayScore = 4,
        scoreSource = "Goal"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(1, merged.size)
    val card = merged[0]
    assertEquals(MatchStatus.FINISHED, card.status)
    assertEquals(0, card.homeScore)
    assertEquals(4, card.awayScore)
    assertEquals("Goal", card.scoreSource)
    assertTrue(
      AppDiagnosticsLogger.logsFlow.value.any {
        it.message.contains("score rejected:") && it.message.contains("LiveHD 0-0")
      }
    )
  }

  @Test
  fun finishedMatch_onlyLiveHd00_hasNullScoreSoUiShowsDashColonDash() {
    AppDiagnosticsLogger.clear()
    val raw = listOf(
      SportsMatch(
        id = "livehd_only",
        sourceId = "sports_livehd",
        sourceName = "LiveHD",
        sourceRole = SportsSourceRole.STREAMS,
        adapterType = SportsAdapterType.LIVE_HD,
        matchUrl = "https://livehdfutball.live/matches/roma-vs-monza",
        homeTeam = "روما",
        awayTeam = "مونزا",
        leagueName = "الدوري الإيطالي",
        status = MatchStatus.FINISHED,
        homeScore = 0,
        awayScore = 0,
        scoreSource = "LiveHD"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(1, merged.size)
    val card = merged[0]
    assertEquals(MatchStatus.FINISHED, card.status)
    assertNull(card.homeScore)
    assertNull(card.awayScore)
    assertEquals("", card.scoreSource)
    assertTrue(
      AppDiagnosticsLogger.logsFlow.value.any {
        it.message.contains("score rejected:") && it.message.contains("LiveHD 0-0")
      }
    )
  }

  @Test
  fun merger_hoffenheimVsAugsburg_differentKickoffTextAndLeagueMergesIntoSingleCard() {
    AppDiagnosticsLogger.clear()
    val cairo1830 = 1_764_433_800_000L // same Cairo calendar day, 18:30
    val cairo1730 = cairo1830 - 60 * 60_000L // 1 hour diff (<= 3h, e.g. Morocco vs Cairo or 12h/24h mismatch)

    val raw = listOf(
      SportsMatch(
        id = "ys_bundesliga",
        sourceId = "sports_yalla_shoot",
        sourceName = "Yalla Shoot",
        sourceRole = SportsSourceRole.STREAMS,
        adapterType = SportsAdapterType.YALLA_SHOOT,
        matchUrl = "https://yalla-shoot.direct/hoffenheim-augsburg",
        homeTeam = "هوفنهايم (ألمانيا)",
        awayTeam = "اوغسبورغ",
        leagueName = "ألمانيا، الدوري الألماني الدرجة الأولى",
        kickoffEpochMs = cairo1830,
        kickoffTimeCairo24 = "18:30",
        status = MatchStatus.LIVE,
        homeScore = 0,
        awayScore = 4,
        scoreSource = "Yalla Shoot"
      ),
      SportsMatch(
        id = "pm_bundesliga",
        sourceId = "sports_prof_match",
        sourceName = "Prof Match",
        sourceRole = SportsSourceRole.SCORES,
        adapterType = SportsAdapterType.PROF_MATCH,
        matchUrl = "",
        homeTeam = "TSG Hoffenheim",
        awayTeam = "FC Augsburg",
        leagueName = "الدوري الألماني",
        kickoffEpochMs = cairo1730,
        kickoffTimeCairo24 = "17:30",
        status = MatchStatus.LIVE,
        homeScore = 0,
        awayScore = 4,
        scoreSource = "Prof Match"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(1, merged.size)
    val card = merged[0]
    assertEquals(2, card.sourceRefs.size)
    assertTrue(card.hasStreams)
    // Prof Match / Goal league priority over STREAMS league
    assertEquals("الدوري الألماني", card.leagueName)
    assertTrue(
      AppDiagnosticsLogger.logsFlow.value.any {
        it.message.contains("merged duplicate:")
      }
    )

    // Verify > 3 hours difference for the same pair is treated as different matches
    val over3Hours = raw + SportsMatch(
      id = "ys_other_time",
      sourceId = "sports_livehd",
      sourceName = "LiveHD",
      sourceRole = SportsSourceRole.STREAMS,
      adapterType = SportsAdapterType.LIVE_HD,
      matchUrl = "https://livehdfutball.live/hoffenheim-later",
      homeTeam = "هوفنهايم",
      awayTeam = "أوغسبورغ",
      kickoffEpochMs = cairo1830 + 4 * 60 * 60_000L, // +4h > 3h
      kickoffTimeCairo24 = "22:30",
      status = MatchStatus.UPCOMING
    )
    assertEquals(2, SportsMatchMergerAndSelector.mergeAndSortMatches(over3Hours).size)
  }

  @Test
  fun repository_backfillsMissingFinishedScoreFromScoresSourcesByTeamName() = runBlocking {
    val liveHdCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.LIVE_HD }
    val fakeFactory: (SportsSourceConfig) -> SportsSourceAdapter = { cfg ->
      object : SportsSourceAdapter {
        override val sourceConfig: SportsSourceConfig = cfg
        override suspend fun getLiveMatches(): List<SportsMatch> = emptyList()
        override suspend fun getTodayMatches(): List<SportsMatch> = listOf(
          SportsMatch(
            id = "livehd_fin",
            sourceId = cfg.id,
            sourceName = cfg.name,
            sourceRole = SportsSourceRole.STREAMS,
            adapterType = SportsAdapterType.LIVE_HD,
            matchUrl = "https://livehdfutball.live/ahly-masry",
            homeTeam = "الأهلي",
            awayTeam = "المصري",
            status = MatchStatus.FINISHED,
            homeScore = 0,
            awayScore = 0,
            scoreSource = cfg.name
          )
        )
        override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? = null
        override suspend fun getStreams(matchId: String): List<SportsStreamOption> = emptyList()
      }
    }

    val repo = SportsMatchesRepository(
      prefsRepository = UnsafePrefsHolder.unusedPrefs(),
      appContext = null,
      adapterFactory = fakeFactory,
      sourcesProvider = { listOf(liveHdCfg) },
      lowRamOverride = true,
      finishedScoreBackfillFetcher = {
        listOf(
          SportsMatch(
            id = "goal_backfill_1",
            sourceId = "sports_goal",
            sourceName = "Goal",
            sourceRole = SportsSourceRole.SCORES,
            adapterType = SportsAdapterType.GOAL,
            matchUrl = "https://www.goal.com/ar/match/ahly-masry",
            homeTeam = "Al Ahly",
            awayTeam = "Al Masry",
            leagueName = "الدوري المصري",
            status = MatchStatus.FINISHED,
            homeScore = 2,
            awayScore = 1,
            scoreSource = "Goal"
          )
        )
      }
    )

    val snapshot = repo.getMatchesFeed(forceRefresh = true)
    assertEquals(1, snapshot.finishedMatches.size)
    val finished = snapshot.finishedMatches[0]
    assertEquals(2, finished.homeScore)
    assertEquals(1, finished.awayScore)
    assertEquals("Goal", finished.scoreSource)
  }

  @Test
  fun ahlyVsPrimeiroDeAgosto_4_0_normalizesAndMergesAcrossArabicAndEnglishSources() {
    // 1. All variants of Primeiro de Agosto (أول أغسطس / بريميرو دي أغوستو / بريميرو دي اوجوستو / 1º de Agosto) normalize identically
    val normArabic1 = SportsMatchMergerAndSelector.normalizeTeamName("أول أغسطس")
    val normArabic2 = SportsMatchMergerAndSelector.normalizeTeamName("بريميرو دي أغوستو (أنجولا)")
    val normArabic3 = SportsMatchMergerAndSelector.normalizeTeamName("بريميرو دي اوجوستو")
    val normEnglish1 = SportsMatchMergerAndSelector.normalizeTeamName("Primeiro de Agosto")
    val normEnglish2 = SportsMatchMergerAndSelector.normalizeTeamName("1º de Agosto")
    assertEquals("primeiro de agosto", normArabic1)
    assertEquals(normArabic1, normArabic2)
    assertEquals(normArabic1, normArabic3)
    assertEquals(normArabic1, normEnglish1)
    assertEquals(normArabic1, normEnglish2)

    // 2. Yalla Shoot multiple cards sharing the same channel href (/sport-hd3/) must NOT drop Al Ahly vs Primeiro de Agosto (4-0)
    val yallaCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YALLA_SHOOT }
    val yallaHtml = """
      <html><body>
        <div class="AY_Match finished">
          <a href="https://w8.mkooraa.com/sport-hd3/"></a>
          <div class="MT_Team TM1"><div class="TM_Name">اتحاد العاصمة</div></div>
          <div class="MT_Data">
            <span class="MT_Time">03:00 PM</span>
            <div class="MT_Result"><span class="RS-goals">2</span><span>-</span><span class="RS-goals">1</span></div>
            <div class="MT_Stat">انتهت</div>
          </div>
          <div class="MT_Team TM2"><div class="TM_Name">ريال باماكو</div></div>
          <div class="MT_Info"><ul><li>beIN Sports HD 3</li><li>غير معروف</li><li><div class="TourName">أفريقيا, الكونفدرالية الافريقية</div></li></ul></div>
        </div>
        <div class="AY_Match finished">
          <a href="https://w8.mkooraa.com/sport-hd3/"></a>
          <div class="MT_Team TM1"><div class="TM_Name">الأهلي</div></div>
          <div class="MT_Data">
            <span class="MT_Time">06:00 PM</span>
            <div class="MT_Result"><span class="RS-goals">4</span><span>-</span><span class="RS-goals">0</span></div>
            <div class="MT_Stat">انتهت</div>
          </div>
          <div class="MT_Team TM2"><div class="TM_Name">بريميرو دي اوجوستو</div></div>
          <div class="MT_Info"><ul><li>beIN Sports HD 3</li><li>غير معروف</li><li><div class="TourName">أفريقيا, الكونفدرالية الافريقية</div></li></ul></div>
        </div>
      </body></html>
    """.trimIndent()
    val yallaMatches = YallaShootAdapter(yallaCfg).parseMatchesDocument(Jsoup.parse(yallaHtml, yallaCfg.baseUrl))
    assertEquals(2, yallaMatches.size)
    val ahlyYalla = yallaMatches.first { it.homeTeam == "الأهلي" }
    assertEquals(MatchStatus.FINISHED, ahlyYalla.status)
    assertEquals(4, ahlyYalla.homeScore)
    assertEquals(0, ahlyYalla.awayScore)

    // 3. LiveHD locked finished card without <a href> is kept as FINISHED match
    val liveHdCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.LIVE_HD }
    val liveHdHtml = """
      <html><body>
        <div class="AY_Match finished AY_MatchLocked">
          <div class="MT_Team TM1"><div class="TM_Name">الاهلي المصري</div></div>
          <div class="MT_Data">
            <span class="MT_Time">06:00 PM</span>
            <div class="MT_Result"><span class="RS-goals">0</span><span class="RS-goals">0</span></div>
            <div class="MT_Stat">انتهت</div>
          </div>
          <div class="MT_Team TM2"><div class="TM_Name">بريميرو دي اوجوستو</div></div>
          <div class="MT_Info"><ul><li>دوري أبطال أفريقيا</li></ul></div>
        </div>
      </body></html>
    """.trimIndent()
    val liveHdMatches = LiveHdAdapter(liveHdCfg).parseMatchesDocument(Jsoup.parse(liveHdHtml, liveHdCfg.baseUrl))
    assertEquals(1, liveHdMatches.size)
    assertEquals(MatchStatus.FINISHED, liveHdMatches[0].status)

    // 4. Goal Arabic live-scores DOM (div.fco-match-list-item) + __NEXT_DATA__ with الأهلي 4 - 0 بريميرو دي اوجوستو
    val goalCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.GOAL }
    val goalHtml = """
      <html><body>
        <div class="fco-match-list-item" data-match-id="nDyOIbGAdiieisfXYfB85" data-match-status="RESULT">
          <a href="/ar/match/%D8%A7%D9%84%D8%A3%D9%87%D9%84%D9%8A-vs-%D8%A8%D8%B1%D9%8A%D9%85%D9%8A%D8%B1%D9%88/nDyOIbGAdiieisfXYfB85">
            <div class="fco-match-state"><div class="fco-match-state__label">انتهت</div></div>
            <div class="fco-match-team" data-side="team-a">
              <div class="fco-team-name fco-long-name">الأهلي</div>
            </div>
            <div class="fco-match-scores">
              <div class="fco-team-score" data-side="team-a"><span class="fco-team-score__value">4</span></div>
              <div class="fco-team-score" data-side="team-b"><span class="fco-team-score__value">0</span></div>
            </div>
            <div class="fco-match-team" data-side="team-b">
              <div class="fco-team-name fco-long-name">بريميرو دي اوجوستو</div>
            </div>
          </a>
        </div>
      </body></html>
    """.trimIndent()
    val goalMatches = GoalAdapter(goalCfg).parseMatchesDocument(Jsoup.parse(goalHtml, goalCfg.baseUrl))
    assertEquals(1, goalMatches.size)
    assertEquals(MatchStatus.FINISHED, goalMatches[0].status)
    assertEquals(4, goalMatches[0].homeScore)
    assertEquals(0, goalMatches[0].awayScore)

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(listOf(ahlyYalla) + liveHdMatches + goalMatches)
    assertEquals(1, merged.size)
    assertEquals(MatchStatus.FINISHED, merged[0].status)
    assertEquals(4, merged[0].homeScore)
    assertEquals(0, merged[0].awayScore)
    assertEquals("Goal", merged[0].scoreSource)
  }

  @Test
  fun performance_profMatchStopsAt300Cards_rejectedScoreLogsOncePerFetch_andYacineNeverSkipsSilently() = runBlocking {
    // 1. ProfMatchAdapter stops after 300 cards while prioritizing CAF/major/finished cards (e.g. card #563)
    val profCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.PROF_MATCH }
    val profAdapter = ProfMatchAdapter(profCfg)
    val sb = StringBuilder(120_000)
    sb.append("<section class=\"prof-matches\">")
    sb.append("<h3>Youth Reserve League</h3>")
    for (i in 1..400) {
      sb.append(
        """
        <div class="prof-match" data-prof-status="NS" data-prof-fixture="minor_$i">
          <div class="prof-team"><span class="prof-team-name">Youth Home $i</span></div>
          <div class="prof-score"><span dir="ltr">16:00</span><span>لم تبدأ</span></div>
          <div class="prof-team"><span class="prof-team-name">Youth Away $i</span></div>
        </div>
        """.trimIndent()
      )
    }
    sb.append("<h3>CAF Champions League</h3>")
    sb.append(
      """
      <div class="prof-match" data-prof-status="FT" data-prof-fixture="caf_563">
        <div class="prof-team"><span class="prof-team-name">Al Ahly</span></div>
        <div class="prof-score"><b>4</b><b>–</b><b>0</b><span>انتهت</span></div>
        <div class="prof-team"><span class="prof-team-name">1º de Agosto</span></div>
      </div>
      """.trimIndent()
    )
    sb.append("</section>")

    val parsedProf = profAdapter.parseMatchesDocument(Jsoup.parse(sb.toString(), profCfg.baseUrl))
    assertEquals(ProfMatchAdapter.MAX_PROF_MATCH_CARDS, parsedProf.size)
    assertTrue(parsedProf.any { it.id == "caf_563" && it.homeScore == 4 && it.awayScore == 0 })

    // 2. Rejected 0-0 score is logged at most once per match per fetch even across multiple merge passes
    AppDiagnosticsLogger.clear()
    val loggedSet = mutableSetOf<String>()
    val rawZeroZero = listOf(
      SportsMatch(
        id = "lhd_00",
        sourceId = "sports_livehd",
        sourceName = "LiveHD",
        sourceRole = SportsSourceRole.STREAMS,
        adapterType = SportsAdapterType.LIVE_HD,
        matchUrl = "https://livehdfutball.live/m/1",
        homeTeam = "روما",
        awayTeam = "مونزا",
        status = MatchStatus.FINISHED,
        homeScore = 0,
        awayScore = 0,
        scoreSource = "LiveHD"
      )
    )
    SportsMatchMergerAndSelector.mergeAndSortMatches(rawZeroZero, loggedRejectedScores = loggedSet, emitLogs = true)
    SportsMatchMergerAndSelector.mergeAndSortMatches(rawZeroZero, loggedRejectedScores = loggedSet, emitLogs = true)
    val rejectedLogsCount = AppDiagnosticsLogger.logsFlow.value.count {
      it.message.contains("score rejected:") && it.message.contains("LiveHD 0-0")
    }
    assertEquals(1, rejectedLogsCount)

    // 3. Disabled Yacine source logs "[Yacine] skipped (disabled)" per fetch instead of skipping silently
    AppDiagnosticsLogger.clear()
    val yallaCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YALLA_SHOOT }
    val disabledYacineCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
      .first { it.adapterType == SportsAdapterType.YACINE }
      .copy(enabled = false)

    val repo = SportsMatchesRepository(
      prefsRepository = UnsafePrefsHolder.unusedPrefs(),
      appContext = null,
      adapterFactory = { cfg ->
        object : SportsSourceAdapter {
          override val sourceConfig: SportsSourceConfig = cfg
          override suspend fun getLiveMatches(): List<SportsMatch> = emptyList()
          override suspend fun getTodayMatches(): List<SportsMatch> = emptyList()
          override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? = null
          override suspend fun getStreams(matchId: String): List<SportsStreamOption> = emptyList()
        }
      },
      sourcesProvider = { listOf(yallaCfg, disabledYacineCfg) },
      lowRamOverride = true
    )
    repo.getMatchesFeed(forceRefresh = true)
    assertTrue(
      AppDiagnosticsLogger.logsFlow.value.any {
        it.message == "[Yacine] skipped (disabled)"
      }
    )
  }

  @Test
  fun parseStreams_rejectsImagesScriptsAndLineups_onlyKeepsRealStreams() = runBlocking {
    val liveHdCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.LIVE_HD }
    val adapter = LiveHdAdapter(liveHdCfg)

    val html = """
      <html>
        <head><title>اتحاد تواركة × الكوكب المراكشي</title></head>
        <body>
          <div class="lineup aspi_lineup">
            <img class="team-logo" data-src="https://livehdfutball.live/wp-content/uploads/2026/11/5274.png" />
            <img class="player-photo" data-src="https://egylive.tv/uploads/players/123.jpg" />
          </div>
          <script data-src="https://egylive.tv/js/watch.js"></script>
          <div class="servers-list">
            <a href="https://livehdfutball.live/albaplayer/ch1/" class="server-btn">سيرفر HD 1080p</a>
            <button data-url="https://livehdfutball.live/albaplayer/ch2/" class="server-btn">سيرفر HD 720p</button>
            <img data-src="https://livehdfutball.live/wp-content/uploads/2026/11/kawkab.png" />
          </div>
          <div class="player-container">
            <iframe src="https://livehdfutball.live/albaplayer/main/"></iframe>
            <iframe src="https://livehdfutball.live/wp-content/uploads/2026/11/ad_banner.png"></iframe>
          </div>
        </body>
      </html>
    """.trimIndent()

    val doc = Jsoup.parse(html)
    val streams = adapter.parseStreamsDocument(doc, "https://livehdfutball.live/match/1")

    // Must NOT contain any .png, .jpg, or .js files
    assertTrue(streams.none { it.streamUrl.endsWith(".png") })
    assertTrue(streams.none { it.streamUrl.endsWith(".jpg") })
    assertTrue(streams.none { it.streamUrl.endsWith(".js") })
    assertTrue(streams.none { it.streamUrl.contains("/uploads/") })

    // Must strictly contain the genuine albaplayer stream options
    assertEquals(3, streams.size)
    assertTrue(streams.any { it.streamUrl.contains("albaplayer/ch1") })
    assertTrue(streams.any { it.streamUrl.contains("albaplayer/ch2") })
    assertTrue(streams.any { it.streamUrl.contains("albaplayer/main") })
  }

  @Test
  fun adBlockPolicy_allowsCrossOriginPlayerSubframe_andPreservesBpStreamAndAdblockBait() {
    val domains = SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS
    val embedPage = "https://8.tvkoraa.com/albaplayer/bein-sports-hd-4/"

    // Main-frame navigation to unrelated host stays strictly blocked
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://cdn-player.example.com/embed/ch4", embedPage, blocklistDomains = domains))
    // Subframe (nested video iframe) to non-ad streaming host IS allowed
    assertTrue(SportsAdBlockPolicy.isAllowedSubframeUrl("https://cdn-player.example.com/embed/ch4", blocklistDomains = domains))
    // Ad domains, intents, and APK downloads remain strictly blocked in subframes too
    assertFalse(SportsAdBlockPolicy.isAllowedSubframeUrl("https://cdn.popads.net/frame.html", blocklistDomains = domains))
    assertFalse(SportsAdBlockPolicy.isAllowedSubframeUrl("https://1xbet.com/banner", blocklistDomains = domains))
    assertFalse(SportsAdBlockPolicy.isAllowedSubframeUrl("intent://open#Intent;end", blocklistDomains = domains))
    assertFalse(SportsAdBlockPolicy.isAllowedSubframeUrl("https://cdn-player.example.com/app.apk", blocklistDomains = domains))

    // Injected anti-ad JS must NOT hide #ad-banner/.adsbox bait or delete empty-src .bp-stream iframes
    val js = SportsAdBlockPolicy.buildAntiAdShieldJs(adBlockEnabled = true)
    assertFalse(js.contains("[id*=\"ad-\"]"))
    assertFalse(js.contains("[class*=\"adsbox\"]"))
    assertFalse(js.contains("if (!src ||"))
    assertTrue(js.contains("window.bpAdblocked"))
    assertTrue(js.contains("isPlayerIframe"))

    // Native play/pause helper supports clicking #bp-gate
    val playJs = SportsAdBlockPolicy.buildToggleVideoPlayPauseJs()
    assertTrue(playJs.contains("bp-gate"))
  }

  @Test
  fun profMatchAdapter_stripsCardCountBadgesAndDoesNotDuplicateMubashirInLiveMinute() {
    val profCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.PROF_MATCH }
    val adapter = ProfMatchAdapter(profCfg)
    val html = """
      <section class="prof-matches">
        <h3>Serie A — Brazil</h3>
        <div class="prof-match" data-prof-status="2H" data-prof-fixture="br_1">
          <div class="prof-team">
            <span class="prof-team-name">Corinthians<div class="prof-cards"><span class="prof-card-count"><i class="prof-card prof-card-yellow"></i>3</span></div></span>
          </div>
          <div class="prof-score"><b>3</b><b>-</b><b>1</b><span>مباشر 93:29</span></div>
          <div class="prof-team">
            <span class="prof-team-name">Gremio<div class="prof-cards"><span class="prof-card-count">2</span><span class="prof-card-count">1</span></div></span>
          </div>
        </div>
      </section>
    """.trimIndent()

    val matches = adapter.parseMatchesDocument(Jsoup.parse(html, profCfg.baseUrl))
    assertEquals(1, matches.size)
    assertEquals("Corinthians", matches[0].homeTeam)
    assertEquals("Gremio", matches[0].awayTeam)
    assertEquals(MatchStatus.LIVE, matches[0].status)
    assertEquals("93:29", matches[0].liveMinute)
    assertFalse(matches[0].liveMinute.contains("مباشر"))
  }

  @Test
  fun repository_finishedMatchNeverFetchesStreams() = runBlocking {
    var getStreamsCalled = false
    val ysCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YALLA_SHOOT }
    val repo = SportsMatchesRepository(
      prefsRepository = UnsafePrefsHolder.unusedPrefs(),
      appContext = null,
      adapterFactory = { cfg ->
        object : SportsSourceAdapter {
          override val sourceConfig: SportsSourceConfig = cfg
          override suspend fun getLiveMatches(): List<SportsMatch> = emptyList()
          override suspend fun getTodayMatches(): List<SportsMatch> = emptyList()
          override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? = null
          override suspend fun getStreams(matchId: String): List<SportsStreamOption> {
            getStreamsCalled = true
            return listOf(
              SportsStreamOption("s1", cfg.id, cfg.name, "Server 1", "https://example.com/embed/1")
            )
          }
        }
      },
      sourcesProvider = { listOf(ysCfg) },
      lowRamOverride = true
    )

    val finishedMerged = MergedSportsMatch(
      mergedKey = "fin_1",
      homeTeam = "الأهلي",
      awayTeam = "الزمالك",
      status = MatchStatus.FINISHED,
      homeScore = 2,
      awayScore = 0,
      sourceRefs = listOf(
        MatchSourceRef(
          sourceId = ysCfg.id,
          sourceName = ysCfg.name,
          sourceRole = SportsSourceRole.STREAMS,
          adapterType = ysCfg.adapterType,
          matchId = "ys_1",
          matchUrl = "https://yalla-shoot.direct/m/1"
        )
      )
    )

    val bundle = repo.fetchMatchDetailsBundle(finishedMerged)
    assertFalse(getStreamsCalled)
    assertTrue(bundle.streams.isEmpty())
  }

  @Test
  fun yallakoraFilGoalEspnAndNewStreamAdapters_parseAndMergeU17WorldCupScoresAccurately() = runBlocking {
    val ykCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.YALLAKORA }
    val ykAdapter = YallakoraAdapter(ykCfg)
    assertTrue(ykAdapter.getStreams("https://www.yallakora.com/match/1").isEmpty())

    val ykHtml = """
      <div class="matchCard matchesList">
        <div class="title"><h2>كأس العالم تحت 17 عاما</h2></div>
        <div class="ul">
          <div class="item finish liItem" livescorematchid="9001">
            <a href="/fifa-u17-world-cup/2990/match/9001">
              <div class="allData">
                <div class="channel icon-channel">الكأس 3</div>
                <div class="topData">
                  <div class="date">دور الـ 32</div>
                  <div class="matchStatus"><span>انتهت</span></div>
                </div>
                <div class="teamCntnr">
                  <div class="teamsData">
                    <div class="teams teamA"><img src="https://media.gemini.media/img/yallakora/IOSTeams/120/italy.png"/><p>إيطاليا</p></div>
                    <div class="MResult"><span class="score">3</span><span>-</span><span class="score">0</span><span class="time">14:30</span></div>
                    <div class="teams teamB"><img src="https://media.gemini.media/img/yallakora/IOSTeams/120/tajik.png"/><p>طاجيكستان</p></div>
                  </div>
                </div>
              </div>
            </a>
          </div>
          <div class="item now liItem" livescorematchid="9002">
            <a href="/fifa-u17-world-cup/2990/match/9002">
              <div class="allData">
                <div class="channel icon-channel">الكأس 8</div>
                <div class="topData">
                  <div class="date">دور الـ 32</div>
                  <div class="matchStatus"><span>مباشر</span></div>
                </div>
                <div class="teamCntnr">
                  <div class="teamsData">
                    <div class="teams teamA"><img src="https://media.gemini.media/img/yallakora/IOSTeams/120/brazil.png"/><p>البرازيل</p></div>
                    <div class="MResult"><span class="score">4</span><span>-</span><span class="score">0</span><span class="time">15:00</span></div>
                    <div class="teams teamB"><img src="https://media.gemini.media/img/yallakora/IOSTeams/120/moz.png"/><p>موزمبيق</p></div>
                  </div>
                </div>
              </div>
            </a>
          </div>
        </div>
      </div>
    """.trimIndent()

    val ykMatches = ykAdapter.parseMatchesDocument(Jsoup.parse(ykHtml, ykCfg.baseUrl))
    assertEquals(2, ykMatches.size)
    assertEquals(MatchStatus.FINISHED, ykMatches[0].status)
    assertEquals(3, ykMatches[0].homeScore)
    assertEquals(0, ykMatches[0].awayScore)
    assertEquals(MatchStatus.LIVE, ykMatches[1].status)
    assertEquals(4, ykMatches[1].homeScore)
    assertEquals(0, ykMatches[1].awayScore)

    // FilGoal parsing check
    val fgCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.FILGOAL }
    val fgAdapter = FilGoalAdapter(fgCfg)
    val fgHtml = """
      <div id="match-list-viewer">
        <div class="mc-block">
          <h6><a>كأس العالم للناشئين</a></h6>
          <div class="cin_cntnr">
            <div class="c-i-next" data-match-id="8001">
              <div class="f"><img data-src="//media.filgoal.com/croatia.png"/><strong>كرواتيا</strong><b class="a">2</b></div>
              <div class="m"><span class="status">انتهت</span></div>
              <div class="s"><img data-src="//media.filgoal.com/uruguay.png"/><strong>أوروجواي</strong><b class="a">2</b></div>
              <div class="clear"></div>
              <div class="match-aux"><span>30-11-2026 - 14:30</span></div>
              <a href="/matches/8001">تفاصيل</a>
            </div>
          </div>
        </div>
      </div>
    """.trimIndent()
    val fgMatches = fgAdapter.parseMatchesDocument(Jsoup.parse(fgHtml, fgCfg.baseUrl))
    assertEquals(1, fgMatches.size)
    assertEquals(2, fgMatches[0].homeScore)
    assertEquals(2, fgMatches[0].awayScore)

    //LivesTV HD XOR-Hex decoding check ("AlbaSport2025!@#")
    val livesCfg = SportsSourceConfig.DEFAULT_SPORTS_SOURCES.first { it.adapterType == SportsAdapterType.LIVESTV_HD }
    val livesAdapter = LivesTvHdAdapter(livesCfg)
    val targetUrl = "https://livestvhd.com/matches/brazil-vs-mozambique/"
    val keyBytes = "AlbaSport2025!@#".toByteArray(Charsets.UTF_8)
    val encHex = targetUrl.toByteArray(Charsets.UTF_8).mapIndexed { i, b ->
      "%02x".format((b.toInt() and 0xFF) xor (keyBytes[i % keyBytes.size].toInt() and 0xFF))
    }.joinToString("")
    assertEquals(targetUrl, LivesTvHdAdapter.decodeAlbaXorHex(encHex))

    val livesHtml = """
      <div class="AY_Match">
        <div class="AY_Inn">
          <div class="MT_Team TM1"><div class="TM_Logo"><img data-src="https://livestvhd.com/br.png"/></div><div class="TM_Name">البرازيل تحت 17</div></div>
          <div class="MT_Data"><span class="MT_Time">3:00 pm</span><div class="MT_Result"><span class="RS-goals">0</span><span>-</span><span class="RS-goals">0</span></div><div class="MT_Stat live">مباشر</div></div>
          <div class="MT_Team TM2"><div class="TM_Logo"><img data-src="https://livestvhd.com/mz.png"/></div><div class="TM_Name">موزمبيق تحت 17</div></div>
        </div>
        <div class="MT_Mask" data-enc="$encHex"></div>
      </div>
      <div class="AY_Match">
        <div class="AY_Inn">
          <div class="MT_Team TM1"><div class="TM_Name">إيطاليا تحت 17</div></div>
          <div class="MT_Data"><span class="MT_Time">2:30 pm</span><div class="MT_Result"><span class="RS-goals">0</span><span>-</span><span class="RS-goals">0</span></div><div class="MT_Stat finished">انتهت</div></div>
          <div class="MT_Team TM2"><div class="TM_Name">طاجيكستان تحت 17</div></div>
        </div>
        <div class="MT_Mask" data-enc="$encHex"></div>
      </div>
      <div class="AY_Match">
        <div class="AY_Inn">
          <div class="MT_Team TM1"><div class="TM_Name">كرواتيا تحت 17</div></div>
          <div class="MT_Data"><span class="MT_Time">2:30 pm</span><div class="MT_Result"><span class="RS-goals">0</span><span>-</span><span class="RS-goals">0</span></div><div class="MT_Stat finished">انتهت</div></div>
          <div class="MT_Team TM2"><div class="TM_Name">أوروغواي تحت 17</div></div>
        </div>
        <div class="MT_Mask" data-enc="$encHex"></div>
      </div>
    """.trimIndent()
    val livesMatches = livesAdapter.parseMatchesDocument(Jsoup.parse(livesHtml, livesCfg.baseUrl))
    assertEquals(3, livesMatches.size)
    assertEquals(targetUrl, livesMatches[0].matchUrl)

    // Merge Yallakora + FilGoal (without "تحت 17" in team names) with LivesTV HD (with "تحت 17" and 0-0 scores)
    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(ykMatches + fgMatches + livesMatches)
    assertEquals(3, merged.size)

    val brazilMerged = merged.first { it.status == MatchStatus.LIVE }
    assertEquals(4, brazilMerged.homeScore)
    assertEquals(0, brazilMerged.awayScore)
    assertEquals("Yallakora", brazilMerged.scoreSource)
    assertTrue(brazilMerged.hasStreams)

    val italyMerged = merged.first {
      SportsMatchMergerAndSelector.normalizeTeamName(it.homeTeam) == "italy" ||
        SportsMatchMergerAndSelector.normalizeTeamName(it.awayTeam) == "italy"
    }
    assertEquals(3, italyMerged.homeScore)
    assertEquals(0, italyMerged.awayScore)
    assertEquals("Yallakora", italyMerged.scoreSource)

    val croatiaMerged = merged.first {
      SportsMatchMergerAndSelector.normalizeTeamName(it.homeTeam) == "croatia" ||
        SportsMatchMergerAndSelector.normalizeTeamName(it.awayTeam) == "croatia"
    }
    assertEquals(2, croatiaMerged.homeScore)
    assertEquals(2, croatiaMerged.awayScore)
    assertEquals("FilGoal", croatiaMerged.scoreSource)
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
