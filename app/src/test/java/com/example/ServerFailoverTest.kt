package com.example

import com.example.data.ServerFailoverSelector
import com.example.model.ScrapedWatchServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerFailoverTest {

  @Test
  fun hostFamilyGrouping_groupsVidTubeMirrorsTogether() {
    assertEquals("vidtube", ServerFailoverSelector.extractHostFamilyKey("https://down.vidtube.one/embed-123.html"))
    assertEquals("vidtube", ServerFailoverSelector.extractHostFamilyKey("https://vidtube.one/e/456"))
    assertEquals("vidtube", ServerFailoverSelector.extractHostFamilyKey("https://serv-stream-cdn60.cdn-video.xyz/hls/master.m3u8"))
    assertEquals("vidtube", ServerFailoverSelector.extractHostFamilyKey("VideoTube HD"))
    assertEquals("vidtube", ServerFailoverSelector.extractHostFamilyKey("VidTube 1080p"))
    assertEquals("okstream", ServerFailoverSelector.extractHostFamilyKey("https://okstream.cc/e/123"))
    assertEquals("doodstream", ServerFailoverSelector.extractHostFamilyKey("https://d000d.com/e/abc"))
  }

  @Test
  fun failoverOrder_skipsDuplicateVidTubeAndPicksDistinctHostFirst() {
    val failedFamilies = setOfNotNull(
      ServerFailoverSelector.extractHostFamilyKey("https://down.vidtube.one/embed-1.html")
    )
    val candidates = listOf(
      ScrapedWatchServer("1", "VideoTube Mirror", "https://vidtube.one/embed-2.html", isDirectEmbed = true),
      ScrapedWatchServer("2", "VidTube CDN", "https://serv-stream-cdn60.cdn-video.xyz/hls/1.m3u8", isDirectEmbed = true),
      ScrapedWatchServer("3", "OkStream", "https://okstream.cc/e/99", isDirectEmbed = true),
      ScrapedWatchServer("4", "UpDown", "https://updown.cam/e/88", isDirectEmbed = true)
    )

    val (ordered, deprioritized) = ServerFailoverSelector.orderCandidatesForFailover(
      candidates = candidates,
      failedFamilies = failedFamilies
    )

    assertEquals("Two VidTube duplicates must be deprioritized", 2, deprioritized.size)
    assertEquals("OkStream", ordered[0].name)
    assertEquals("UpDown", ordered[1].name)
    assertTrue(ordered.takeLast(2).all { ServerFailoverSelector.extractHostFamilyKey(it.embedUrl) == "vidtube" })
  }

  @Test
  fun initialCloudDetailsServer_triggersDirectExtractionBeforeWebView() {
    // Cloud /api/details returned direct=false with VideoTube as first server
    assertTrue(
      ServerFailoverSelector.shouldAttemptDirectExtractionOnInitialLoad(
        serverUrl = "https://down.vidtube.one/embed-d3mb6x3ikijm.html",
        portalId = "topcinema",
        hasDirectStreamAlready = false,
        preferredServerDiffersFromDirect = false,
        isDirectEmbed = true
      )
    )
    // Lazy topcinema-ajax:// must also trigger direct extraction
    assertTrue(
      ServerFailoverSelector.shouldAttemptDirectExtractionOnInitialLoad(
        serverUrl = "topcinema-ajax://https://topcinema.cam|12345|1|vidtube",
        portalId = "topcinema",
        hasDirectStreamAlready = false,
        preferredServerDiffersFromDirect = false,
        isDirectEmbed = true
      )
    )
    // Protected visible-playback embeds must skip direct extraction and stay in WebView
    assertFalse(
      ServerFailoverSelector.shouldAttemptDirectExtractionOnInitialLoad(
        serverUrl = "https://bingeapi.st/embed/movie/550",
        portalId = "topcinema",
        hasDirectStreamAlready = false,
        preferredServerDiffersFromDirect = false,
        isDirectEmbed = true
      )
    )
    // If direct stream is already resolved for the same server, skip redundant extraction
    assertFalse(
      ServerFailoverSelector.shouldAttemptDirectExtractionOnInitialLoad(
        serverUrl = "https://down.vidtube.one/embed-d3mb6x3ikijm.html",
        portalId = "topcinema",
        hasDirectStreamAlready = true,
        preferredServerDiffersFromDirect = false,
        isDirectEmbed = true
      )
    )
    // If preferred server differs from initial direct stream, re-extract for preferred server
    assertTrue(
      ServerFailoverSelector.shouldAttemptDirectExtractionOnInitialLoad(
        serverUrl = "https://okstream.cc/e/99",
        portalId = "topcinema",
        hasDirectStreamAlready = true,
        preferredServerDiffersFromDirect = true,
        isDirectEmbed = true
      )
    )
  }

  @Test
  fun embedNoVideoFailover_advancesToDistinctHostAndSkipsProtectedEmbeds() {
    val servers = listOf(
      ScrapedWatchServer("1", "VideoTube", "https://down.vidtube.one/embed-1.html", isDirectEmbed = true),
      ScrapedWatchServer("2", "VideoTube HD", "https://vidtube.one/embed-2.html", isDirectEmbed = true),
      ScrapedWatchServer("3", "OkStream", "https://okstream.cc/e/99", isDirectEmbed = true)
    )
    val next = ServerFailoverSelector.selectNextServerOnEmbedNoVideo(
      currentServerUrl = "https://down.vidtube.one/embed-1.html",
      currentServerName = "VideoTube",
      isCurrentDirectEmbed = true,
      portalId = "topcinema",
      allServers = servers,
      failedServerUrls = setOf("https://down.vidtube.one/embed-1.html"),
      failedServerNames = setOf("videotube")
    )
    assertEquals("OkStream", next?.name)

    val protectedNext = ServerFailoverSelector.selectNextServerOnEmbedNoVideo(
      currentServerUrl = "https://bingeapi.st/embed/movie/550",
      currentServerName = "BingeAPI",
      isCurrentDirectEmbed = true,
      portalId = "topcinema",
      allServers = servers,
      failedServerUrls = emptySet(),
      failedServerNames = emptySet()
    )
    assertNull(protectedNext)
  }

  @Test
  fun protectedDirectEmbed_neverProtectsVidTubeOnTopCinema() {
    // Non-protected portal embed hosts return false
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("topcinema", "https://down.vidtube.one/embed-d3mb6x3ikijm.html"))
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("topcinema", "https://okstream.cc/e/123"))
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("topcinema", "https://updown.cam/e/456"))
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("arabseed", "https://dood.watch/e/789"))
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("topcinema", "https://byse.sx/e/abc"))
    assertFalse(ServerFailoverSelector.isProtectedDirectEmbed("akwam", "https://down.vidtube.one/embed-1.html"))
    assertFalse(ServerFailoverSelector.shouldBlockWebViewStreamHijack(true, "topcinema", "https://down.vidtube.one/embed-d3mb6x3ikijm.html"))
  }

  @Test
  fun hostScopedMediaKey_blocksOnlyDeadCdnHostAndAllowsHealthySibling() {
    val deadUrl = "https://serv-stream-cdn20.cdn-video.xyz/hls2/01/00085/sz0vhr3t9bfy_,l,n,h,x,.urlset/master.m3u8"
    val healthySibling66 = "https://serv-stream-cdn66.cdn-video.xyz/hls2/01/00085/sz0vhr3t9bfy_,l,n,h,x,.urlset/master.m3u8"
    val healthySibling42 = "https://serv-stream-cdn42.cdn-video.xyz/hls2/01/00085/sz0vhr3t9bfy_,l,n,h,x,.urlset/master.m3u8"

    val blockedSet = setOf(ServerFailoverSelector.hostScopedMediaKey(deadUrl, "sz0vhr3t9bfy"))
    assertTrue(blockedSet.contains(ServerFailoverSelector.hostScopedMediaKey(deadUrl, "sz0vhr3t9bfy")))
    assertFalse(blockedSet.contains(ServerFailoverSelector.hostScopedMediaKey(healthySibling66, "sz0vhr3t9bfy")))
    assertFalse(blockedSet.contains(ServerFailoverSelector.hostScopedMediaKey(healthySibling42, "sz0vhr3t9bfy")))
  }

  @Test
  fun selectNextServerOnEmbedNoVideo_preventsByseVideoTubePingPong() {
    val videoTube = ScrapedWatchServer(
      id = "vt",
      name = "سيرفر توب سينما • VideoTube",
      embedUrl = "topcinema-ajax://https://topcineema.info|267835|0|movies2023",
      isDirectEmbed = true
    )
    val byse = ScrapedWatchServer(
      id = "byse",
      name = "سيرفر توب سينما • Byse",
      embedUrl = "topcinema-ajax://https://topcineema.info|267835|4|movies2023",
      isDirectEmbed = true
    )
    val allServers = listOf(videoTube, byse)

    // After BOTH VideoTube and Byse have failed by name (even when watchPage URL differed from topcinema-ajax://),
    // selectNextServerOnEmbedNoVideo MUST return null instead of ping-ponging forever!
    val next = ServerFailoverSelector.selectNextServerOnEmbedNoVideo(
      currentServerUrl = "https://topcineema.info/episode-watch-page/",
      currentServerName = byse.name,
      isCurrentDirectEmbed = false,
      portalId = "topcinema",
      allServers = allServers,
      failedServerUrls = setOf("https://topcineema.info/episode-watch-page/"),
      failedServerNames = setOf(videoTube.name.lowercase(), byse.name.lowercase())
    )
    assertNull(next)
  }
}
