package com.example

import com.example.data.NewsHeadlineFilter
import com.example.data.SeasonHydrationHelper
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsHeadlineFilterTest {

  @Test
  fun sportsHeadlinesAreStrictlyRejected() {
    val sportsSamples = listOf(
      "فوز الأهلي على الزمالك في الدوري",
      "محمد صلاح يسجل هدفاً مع ليفربول",
      "ريال مدريد يتأهل لنهائي دوري الأبطال",
      "موعد مباراة منتخب مصر",
      "تشكيل برشلونة لمواجهة اليوم",
      "انتقالات الميركاتو الصيفي ومبابي إلى الدوري الإسباني",
      "UEFA Champions League final updates"
    )
    for (headline in sportsSamples) {
      assertTrue(
        "Expected sports headline to be BLOCKED: $headline",
        NewsHeadlineFilter.isBlocked(headline)
      )
      assertFalse(
        "Expected sports headline NOT to pass clean check: $headline",
        NewsHeadlineFilter.isCleanNewsHeadline(headline)
      )
    }
  }

  @Test
  fun nonSportsMajorNewsHeadlinesAreAcceptedAndRanked() {
    val validSamples = listOf(
      "عاجل: البنك المركزي المصري يعلن قرار سعر الفائدة",
      "ارتفاع أسعار الذهب والدولار في مصر",
      "تطورات الحرب والوضع الإقليمي",
      "حادث مروري على الطريق الصحراوي",
      "وفاة شخصية عامة بارزة"
    )
    for (headline in validSamples) {
      assertFalse(
        "Expected non-sports headline to be ACCEPTED: $headline",
        NewsHeadlineFilter.isBlocked(headline)
      )
      assertTrue(
        "Expected non-sports headline to pass clean check: $headline",
        NewsHeadlineFilter.isCleanNewsHeadline(headline)
      )
    }

    val raw = validSamples.mapIndexed { idx, title ->
      NewsHeadlineFilter.RawNewsItem(
        title = title,
        source = "مصدر $idx",
        pubTimeMs = 1_700_000_000_000L + idx * 1000L
      )
    }
    val ranked = NewsHeadlineFilter.filterRankAndDedupe(raw, maxItems = 10)
    assertEquals(validSamples.size, ranked.size)
    // Breaking Central Bank interest rate decision should outrank lower-weight items
    assertTrue(ranked.first().score >= ranked.last().score)
    assertTrue(ranked.first().title.contains("البنك المركزي"))
  }

  @Test
  fun nearDuplicateHeadlinesAreDeduplicated() {
    val a = "البنك المركزي المصري يعلن قرار سعر الفائدة الجديد اليوم"
    val b = "عاجل: البنك المركزي المصري يعلن قرار سعر الفائدة الجديد - بوابة الأخبار"
    val cleanedB = NewsHeadlineFilter.cleanTitle(b)
    assertTrue(NewsHeadlineFilter.areNearDuplicates(a, cleanedB))

    val ranked = NewsHeadlineFilter.filterRankAndDedupe(
      listOf(
        NewsHeadlineFilter.RawNewsItem(title = a, source = "BBC"),
        NewsHeadlineFilter.RawNewsItem(title = b, source = "الجزيرة")
      )
    )
    assertEquals(1, ranked.size)
  }

  @Test
  fun crossSeasonNextTargetResolvesCorrectly() {
    val seasons = (1..6).map { s ->
      ScrapedSeasonItem(
        seasonNumber = s,
        title = "الموسم $s",
        url = "https://example.com/series/show-s$s"
      )
    }
    val s5Episodes = (1..10).map { e ->
      ScrapedEpisodeItem(
        episodeNumber = e,
        title = "الحلقة $e",
        url = "https://example.com/episode/show-s5e$e",
        seasonNumber = 5
      )
    }

    // S5E09 -> S5E10 (same season)
    val sameSeason = SeasonHydrationHelper.resolveCrossSeasonNextTarget(
      currentSeason = 5,
      currentEpisode = 9,
      currentSeasonEpisodes = s5Episodes,
      seasons = seasons
    )
    assertNotNull(sameSeason)
    assertFalse(sameSeason!!.isCrossSeason)
    assertEquals(5, sameSeason.episode.seasonNumber)
    assertEquals(10, sameSeason.episode.episodeNumber)

    // S5E10 with seasons [1..6] -> S6E01 (cross-season)
    val cross = SeasonHydrationHelper.resolveCrossSeasonNextTarget(
      currentSeason = 5,
      currentEpisode = 10,
      currentSeasonEpisodes = s5Episodes,
      seasons = seasons
    )
    assertNotNull(cross)
    assertTrue(cross!!.isCrossSeason)
    assertEquals(6, cross.episode.seasonNumber)
    assertEquals(1, cross.episode.episodeNumber)
    assertEquals("https://example.com/series/show-s6", cross.episode.url)

    // S6E06 when 6 is final season -> null
    val s6Episodes = (1..6).map { e ->
      ScrapedEpisodeItem(
        episodeNumber = e,
        title = "الحلقة $e",
        url = "https://example.com/episode/show-s6e$e",
        seasonNumber = 6
      )
    }
    val endOfSeries = SeasonHydrationHelper.resolveCrossSeasonNextTarget(
      currentSeason = 6,
      currentEpisode = 6,
      currentSeasonEpisodes = s6Episodes,
      seasons = seasons
    )
    assertNull(endOfSeries)
  }
}
