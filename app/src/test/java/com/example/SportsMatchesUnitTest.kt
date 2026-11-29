package com.example

import com.example.model.MatchStatus
import com.example.model.SourceType
import com.example.model.SportsMatch
import com.example.model.SportsSourceConfig
import com.example.model.SportsStreamOption
import com.example.model.StreamingPortal
import com.example.sports.SportsAdBlockPolicy
import com.example.sports.SportsHtmlToolkit
import com.example.sports.SportsMatchMergerAndSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchesUnitTest {

  @Test
  fun sourceSeparation_generalPortalsAndDefaultSportsSourcesAreStrictlyIsolated() {
    for (portal in StreamingPortal.values()) {
      assertEquals(SourceType.GENERAL, portal.sourceType)
    }
    val defaults = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
    assertEquals(3, defaults.size)
    assertTrue(defaults.all { it.sourceType == SourceType.SPORTS })
    assertEquals(
      listOf(
        "https://yalla-shoot.direct/",
        "https://prof-match.com/",
        "https://egylive.tv/"
      ),
      defaults.map { it.baseUrl }
    )
  }

  @Test
  fun teamNormalizationAndCrossSourceMerging_deduplicatesAndSortsLiveFirst() {
    assertEquals(
      SportsMatchMergerAndSelector.normalizeTeamName("نادي الأهلي"),
      SportsMatchMergerAndSelector.normalizeTeamName("الاهلى")
    )
    assertEquals(
      SportsMatchMergerAndSelector.normalizeTeamName("Real Madrid FC"),
      SportsMatchMergerAndSelector.normalizeTeamName("real madrid")
    )

    val kickoff1 = 1_764_438_000_000L
    val kickoff2 = kickoff1 + 3_600_000L

    val raw = listOf(
      SportsMatch(
        id = "u1",
        sourceId = "sports_yalla_shoot",
        sourceName = "Yalla Shoot",
        matchUrl = "https://yalla-shoot.direct/match-2",
        homeTeam = "ريال مدريد",
        awayTeam = "برشلونة",
        leagueName = "الدوري الإسباني",
        kickoffEpochMs = kickoff2,
        kickoffTimeCairo24 = "22:00",
        status = MatchStatus.UPCOMING
      ),
      SportsMatch(
        id = "m1",
        sourceId = "sports_yalla_shoot",
        sourceName = "Yalla Shoot",
        matchUrl = "https://yalla-shoot.direct/ahly-zamalek",
        homeTeam = "الأهلي",
        awayTeam = "الزمالك",
        homeLogoUrl = "https://cdn.example/ahly.png",
        leagueName = "الدوري المصري",
        kickoffEpochMs = kickoff1,
        kickoffTimeCairo24 = "20:00",
        status = MatchStatus.LIVE,
        liveMinute = "67'",
        scoreHome = "2",
        scoreAway = "1"
      ),
      SportsMatch(
        id = "m2",
        sourceId = "sports_egylive",
        sourceName = "EgyLive",
        matchUrl = "https://egylive.tv/ahly-vs-zamalek",
        homeTeam = "نادي الاهلى",
        awayTeam = "نادي الزمالك",
        awayLogoUrl = "https://cdn.example/zamalek.png",
        leagueName = "الدوري المصري",
        kickoffEpochMs = kickoff1 + 60_000L,
        kickoffTimeCairo24 = "20:00",
        status = MatchStatus.LIVE,
        liveMinute = "67'"
      )
    )

    val merged = SportsMatchMergerAndSelector.mergeAndSortMatches(raw)
    assertEquals(2, merged.size)

    // Live match must come first, with both sources merged into one card and both logos filled
    val first = merged[0]
    assertEquals(MatchStatus.LIVE, first.status)
    assertEquals(2, first.sourceRefs.size)
    assertEquals("https://cdn.example/ahly.png", first.homeLogoUrl)
    assertEquals("https://cdn.example/zamalek.png", first.awayLogoUrl)
    assertEquals("2", first.scoreHome)
    assertEquals("1", first.scoreAway)

    val second = merged[1]
    assertEquals(MatchStatus.UPCOMING, second.status)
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
    // Arabic preferred over English; between 360p and 720p for target 480p, nearest LOWER (360p) wins
    val chosen1 = SportsMatchMergerAndSelector.selectBestStream(streams1, "ar", 480)
    assertNotNull(chosen1)
    assertEquals("ar_360", chosen1?.id)

    // Exact 480p Arabic wins over 360p
    val streams2 = streams1 + SportsStreamOption("ar_480", "s3", "S3", "AR 480", "https://a/4", languageCode = "ar", qualityHeight = 480)
    val chosen2 = SportsMatchMergerAndSelector.selectBestStream(streams2, "ar", 480)
    assertEquals("ar_480", chosen2?.id)

    // When only higher qualities exist (720p, 1080p), nearest HIGHER (720p) wins
    val streams3 = listOf(
      SportsStreamOption("ar_1080", "s1", "S1", "AR 1080", "https://a/5", languageCode = "ar", qualityHeight = 1080),
      SportsStreamOption("ar_720", "s1", "S1", "AR 720", "https://a/6", languageCode = "ar", qualityHeight = 720)
    )
    val chosen3 = SportsMatchMergerAndSelector.selectBestStream(streams3, "ar", 480)
    assertEquals("ar_720", chosen3?.id)

    // Respects remembered English 720p choice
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

    // Ad requests blocked when ON, bypassed when OFF
    assertTrue(SportsAdBlockPolicy.isBlockedAdRequest("https://cdn.popads.net/pop.js", domains, true))
    assertTrue(SportsAdBlockPolicy.isBlockedAdRequest("https://sub.custom-pop-ad.xyz/banner.js", domains, true))
    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://cdn.popads.net/pop.js", domains, false))

    // Real HLS video segments/manifests are NEVER blocked
    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://edge.streamcdn.net/live/index.m3u8?token=abc", domains, true))
    assertFalse(SportsAdBlockPolicy.isBlockedAdRequest("https://edge.streamcdn.net/live/seg01.ts", domains, true))

    // Total navigation lockdown: allow same host, block external links / intents / market / APK downloads
    val embedPage = "https://player.yalla-shoot.direct/embed/123"
    assertTrue(SportsAdBlockPolicy.isAllowedNavigationUrl("https://player.yalla-shoot.direct/embed/123?srv=2", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://1xbet.com/promo", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://random-external-site.com/click", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("intent://open#Intent;end", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("market://details?id=com.spam", embedPage))
    assertFalse(SportsAdBlockPolicy.isAllowedNavigationUrl("https://player.yalla-shoot.direct/app.apk", embedPage))
  }
}
