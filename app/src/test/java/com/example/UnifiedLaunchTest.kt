package com.example

import com.example.data.DirectHttpExtractors
import com.example.data.ServerRanker
import com.example.data.UnifiedPreparedCandidate
import com.example.data.UnifiedSourcePrepCoordinator
import com.example.model.DirectStreamResolution
import com.example.model.HistoryEntry
import com.example.model.ScrapedWatchServer
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import com.example.ui.UnifiedLaunchDialogSpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedLaunchTest {

  private fun fakeCandidate(portal: StreamingPortal, srvId: String, streamUrl: String): UnifiedPreparedCandidate {
    return UnifiedPreparedCandidate(
      portal = portal,
      pageUrl = "https://example.com/${portal.id}/watch",
      server = ScrapedWatchServer(srvId, "${portal.id} $srvId", "https://embed.example.com/$srvId", "720p", true),
      resolution = DirectStreamResolution(primaryStreamUrl = streamUrl, refererUrl = "https://example.com/"),
      qualities = listOf(VideoQualityOption("720", "720p", 720, streamUrl))
    )
  }

  @Test
  fun cascade_shortCircuitsOnFirstWinningPortal() = runTest {
    val called = mutableListOf<StreamingPortal>()
    val session = UnifiedSourcePrepCoordinator.runCascade(
      title = "Inception",
      isMovie = true,
      season = 0,
      episode = 0
    ) { portal ->
      called.add(portal)
      if (portal == StreamingPortal.TOP_CINEMA) {
        listOf(fakeCandidate(portal, "vidtube1", "https://cdn.example.com/master.m3u8"))
      } else {
        emptyList()
      }
    }

    assertEquals(listOf(StreamingPortal.TOP_CINEMA), called)
    assertEquals(StreamingPortal.TOP_CINEMA, session.winner?.portal)
    assertEquals(
      listOf(StreamingPortal.ARABSEED, StreamingPortal.AKWAM, StreamingPortal.EGYBEST),
      session.remainingPortals
    )
  }

  @Test
  fun cascade_lazyExpansionResolvesOnlyRemainingPortals() = runTest {
    val calledInitial = mutableListOf<StreamingPortal>()
    val session = UnifiedSourcePrepCoordinator.runCascade(
      title = "Inception",
      isMovie = true,
      season = 0,
      episode = 0
    ) { portal ->
      calledInitial.add(portal)
      if (portal == StreamingPortal.TOP_CINEMA) {
        listOf(fakeCandidate(portal, "vt1", "https://cdn.example.com/master.m3u8"))
      } else emptyList()
    }

    val calledExpand = mutableListOf<StreamingPortal>()
    val expanded = UnifiedSourcePrepCoordinator.expandRemainingPortals(session) { portal ->
      calledExpand.add(portal)
      if (portal == StreamingPortal.ARABSEED) {
        listOf(fakeCandidate(portal, "voe1", "https://cdn.example.com/voe.m3u8"))
      } else emptyList()
    }

    assertFalse(calledExpand.contains(StreamingPortal.TOP_CINEMA))
    assertEquals(listOf(StreamingPortal.ARABSEED, StreamingPortal.AKWAM, StreamingPortal.EGYBEST), calledExpand)
    assertTrue(expanded.remainingPortals.isEmpty())
    assertNotNull(expanded.candidatesByPortal[StreamingPortal.ARABSEED])
  }

  @Test
  fun cascade_seriesFallsThroughWhenPriority1MissingSeason() = runTest {
    val called = mutableListOf<StreamingPortal>()
    val session = UnifiedSourcePrepCoordinator.runCascade(
      title = "The Simpsons",
      isMovie = false,
      season = 31,
      episode = 22
    ) { portal ->
      called.add(portal)
      if (portal == StreamingPortal.ARABSEED) {
        listOf(fakeCandidate(portal, "voe1", "https://cdn.example.com/s31e22.m3u8"))
      } else {
        emptyList()
      }
    }

    assertEquals(listOf(StreamingPortal.TOP_CINEMA, StreamingPortal.ARABSEED), called)
    assertEquals(StreamingPortal.ARABSEED, session.winner?.portal)
    assertTrue(UnifiedLaunchDialogSpec.showsSeasonEpisodePicker(isMovie = false))
    assertFalse(UnifiedLaunchDialogSpec.showsSeasonEpisodePicker(isMovie = true))
  }

  @Test
  fun continueWatching_localEntryBypassesDialog() {
    val valid = HistoryEntry(
      id = "h1",
      title = "FROM",
      url = "https://myseed.sbs/ep-1/",
      portal = StreamingPortal.ARABSEED,
      seasonNumber = 2,
      episodeNumber = 3,
      isSeries = true,
      serverName = "voe 1",
      positionMs = 62_000L
    )
    assertTrue(UnifiedSourcePrepCoordinator.canDirectResumeLocal(valid))

    val noPos = valid.copy(positionMs = 0L)
    assertFalse(UnifiedSourcePrepCoordinator.canDirectResumeLocal(noPos))

    val expiringVidsPhp = valid.copy(url = "https://m.myseed.pics/vids.php?t=abc")
    assertFalse(UnifiedSourcePrepCoordinator.canDirectResumeLocal(expiringVidsPhp))
  }

  @Test
  fun directHttpExtractors_skipsDirectMediaAndGuardsVoeHost() {
    assertTrue(DirectHttpExtractors.isDirectMediaUrl("https://s202d1.dl365s.com/download/video.mp4"))
    assertTrue(DirectHttpExtractors.isDirectMediaUrl("https://cdn.example.com/master.m3u8?token=abc"))
    assertTrue(DirectHttpExtractors.isDirectMediaUrl("https://cdn.example.com/manifest.mpd"))
    assertFalse(DirectHttpExtractors.isDirectMediaUrl("https://voe.sx/e/abc123"))

    assertTrue(DirectHttpExtractors.isVoeHost("voe.sx"))
    assertFalse(DirectHttpExtractors.isVoeHost("down.vidtube.one"))
    assertFalse(DirectHttpExtractors.isVoeHost("vidmoly.org"))
    assertFalse(DirectHttpExtractors.isVoeHost("mp4upload.com"))
    assertFalse(DirectHttpExtractors.isVoeHost("s202d1.dl365s.com"))
  }

  @Test
  fun serverRanker_hostKeyNeverReturnsScheme() {
    val cases = listOf(
      "https://down.vidtube.one/embed-1.html",
      "https://bad url with spaces",
      "https:malformed",
      "//vidmoly.org/embed-xyz.html",
      "topcinema-ajax://origin|123|1",
      ""
    )
    val schemes = setOf("http", "https", "ftp", "javascript", "about", "data", "topcinema-ajax")
    for (url in cases) {
      val key = ServerRanker.hostKey(url)
      assertNotEquals("hostKey must never return a scheme for '$url'", true, key in schemes)
      val host = ServerRanker.extractHost(url)
      assertNotEquals("extractHost must never return a scheme for '$url'", true, host in schemes)
    }
    assertEquals("down.vidtube.one", ServerRanker.hostKey("https://down.vidtube.one/embed-1.html"))
    assertEquals("vidmoly.org", ServerRanker.hostKey("//vidmoly.org/embed-xyz.html"))
  }
}
