package com.example

import com.example.data.AppDiagnosticsLogger
import com.example.data.EgyBestClient
import com.example.data.TopCinemaSearchHelper
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class AsserTv412UnitTest {

  @Test
  fun diagnosticsLogger_capturesFourNewExtractionTags() {
    AppDiagnosticsLogger.clear()
    AppDiagnosticsLogger.log("TOPCINEMA_PARSE", "[TOPCINEMA_PARSE] summary query='test' urls=1 results=0 elapsedMs=12 reason=empty")
    AppDiagnosticsLogger.log("SEARCH_COUNT", "[SEARCH_COUNT] portal=topcinema query='test' raw=5 matched=2")
    AppDiagnosticsLogger.log("CLOUD_WORKER", "[CLOUD_WORKER] search ms=150 status=ok items_topcinema=3")
    AppDiagnosticsLogger.log("PORTAL_TIMEOUT", "[PORTAL_TIMEOUT] portal=topcinema timeoutMs=10000")

    val extractionMessages = AppDiagnosticsLogger.getExtractionLogs().map { it.message }
    assertTrue(extractionMessages.any { it.startsWith("[TOPCINEMA_PARSE]") })
    assertTrue(extractionMessages.any { it.startsWith("[SEARCH_COUNT]") })
    assertTrue(extractionMessages.any { it.startsWith("[CLOUD_WORKER]") })
    assertTrue(extractionMessages.any { it.startsWith("[PORTAL_TIMEOUT]") })
  }

  @Test
  fun topCinemaGroupBySeries_collapsesEpisodesIntoSingleCardAndKeepsMovies() {
    val ep1Url = "https://topcineema.cc/${URLEncoder.encode("مسلسل-فهد-البطل-الموسم-1-الحلقة-1", "UTF-8")}/watch/"
    val ep2Url = "https://topcineema.cc/${URLEncoder.encode("مسلسل-فهد-البطل-الموسم-1-الحلقة-2", "UTF-8")}/watch/"
    val ep3Url = "https://topcineema.cc/${URLEncoder.encode("مسلسل-فهد-البطل-الموسم-2-الحلقة-5", "UTF-8")}/watch/"
    val movieUrl = "https://topcineema.cc/${URLEncoder.encode("فيلم-ولاد-رزق-3", "UTF-8")}/watch/"

    val items = listOf(
      SearchResultItem(
        id = "1",
        title = "مسلسل فهد البطل الموسم 1 الحلقة 1",
        url = ep1Url,
        portal = StreamingPortal.TOP_CINEMA,
        type = "مسلسل (توب سينما)"
      ),
      SearchResultItem(
        id = "2",
        title = "مسلسل فهد البطل الموسم 1 الحلقة 2",
        url = ep2Url,
        portal = StreamingPortal.TOP_CINEMA,
        type = "مسلسل (توب سينما)"
      ),
      SearchResultItem(
        id = "3",
        title = "مسلسل فهد البطل الموسم 2 الحلقة 5",
        url = ep3Url,
        portal = StreamingPortal.TOP_CINEMA,
        type = "مسلسل (توب سينما)"
      ),
      SearchResultItem(
        id = "4",
        title = "فيلم ولاد رزق 3",
        url = movieUrl,
        portal = StreamingPortal.TOP_CINEMA,
        type = "فيلم (توب سينما)"
      )
    )

    val grouped = TopCinemaSearchHelper.groupBySeries(items)
    assertEquals(2, grouped.size)
    assertEquals("مسلسل فهد البطل", grouped[0].title)
    assertEquals(ep1Url, grouped[0].url)
    assertEquals("فيلم ولاد رزق 3", grouped[1].title)
    assertEquals(movieUrl, grouped[1].url)
  }

  @Test
  fun egyBestScrapeSeries_filtersOtherSeriesDedupesBySeasonEpAndReadsSeasonFromUrl() {
    val cleanUrl = "https://egybesttv.net/مسلسل-فهد-الموسم-الثاني-الحلقة-8/"
    assertEquals("مسلسل-فهد", EgyBestClient.extractSeriesSlug(cleanUrl))

    val html = """
      <html><body>
        <a href="https://egybesttv.net/مسلسل-فهد-الموسم-الثاني-الحلقة-1/">الحلقة 1</a>
        <a href="https://egybesttv.net/مسلسل-فهد-الموسم-الثاني-الحلقة-1-مترجم/">الحلقة 1 نسخة</a>
        <a href="https://egybesttv.net/مسلسل-فهد-الموسم-الاول-الحلقة-1/">الموسم الأول الحلقة 1</a>
        <a href="https://egybesttv.net/مسلسل-فهد-الموسم-الثاني-الحلقة-8/">الحلقة 8</a>
        <a href="https://egybesttv.net/مسلسل-بيت-بابا-2-الحلقة-25/">مسلسل بيت بابا 2 الحلقة 25</a>
      </body></html>
    """.trimIndent()

    val (_, episodes, pageSeason) = EgyBestClient.parseSeriesEpisodesFromHtml(html, cleanUrl)
    assertEquals(2, pageSeason)
    assertFalse("Should exclude unrelated series episode", episodes.any { it.url.contains("بيت-بابا") })
    assertEquals(3, episodes.size)
    assertEquals(1 to 1, episodes[0].seasonNumber to episodes[0].episodeNumber)
    assertEquals(2 to 1, episodes[1].seasonNumber to episodes[1].episodeNumber)
    assertEquals(2 to 8, episodes[2].seasonNumber to episodes[2].episodeNumber)
  }
}
