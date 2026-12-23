package com.example

import com.example.data.CloudScraperClient
import com.example.model.StreamingPortal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24])
class CloudScraperClientTest {

  @Test
  fun deviceProfileSelection_detectsLowRamCorrectly() {
    assertEquals("low_ram", CloudScraperClient.resolveDeviceProfileFromMetrics(sdkInt = 24, isLowRamDevice = false, totalMemMB = 4096))
    assertEquals("low_ram", CloudScraperClient.resolveDeviceProfileFromMetrics(sdkInt = 25, isLowRamDevice = false, totalMemMB = 4096))
    assertEquals("low_ram", CloudScraperClient.resolveDeviceProfileFromMetrics(sdkInt = 33, isLowRamDevice = true, totalMemMB = 4096))
    assertEquals("low_ram", CloudScraperClient.resolveDeviceProfileFromMetrics(sdkInt = 33, isLowRamDevice = false, totalMemMB = 1024))
    assertEquals("high", CloudScraperClient.resolveDeviceProfileFromMetrics(sdkInt = 33, isLowRamDevice = false, totalMemMB = 4096))
  }

  @Test
  fun parseSearchResponse_parsesPortalGroupedJson() {
    val json = """
      {
        "portals": {
          "topcinema": [
            {"title": "Only Murders", "url": "https://topcinema.example/only-murders", "posterUrl": "https://img/p.jpg", "year": "2024"}
          ],
          "akwam": [
            {"title": "Only Murders S1", "url": "https://ak.sv/series/123", "year": "2021"}
          ]
        }
      }
    """.trimIndent()
    val parsed = CloudScraperClient.parseSearchResponse(json)
    assertEquals(1, parsed[StreamingPortal.TOP_CINEMA]?.size)
    assertEquals("Only Murders", parsed[StreamingPortal.TOP_CINEMA]?.first()?.title)
    assertEquals(1, parsed[StreamingPortal.AKWAM]?.size)
  }

  @Test
  fun parseSearchResponse_parsesLiveWorkerResultsObjectShape() {
    val json = """
      {
        "ok": true,
        "query": "Signal",
        "cached": false,
        "results": {
          "topcinema": [
            {
              "title": "مسلسل اشارة Signal الموسم الثاني الحلقة 7 مترجمة",
              "url": "https://topcineema.guru/signal-s02e07/",
              "poster": "https://topcineema.guru/poster.jpg",
              "portal": "topcinema",
              "type": "tv",
              "year": "",
              "rating": "8.4"
            }
          ]
        }
      }
    """.trimIndent()
    val parsed = CloudScraperClient.parseSearchResponse(json)
    assertEquals(1, parsed[StreamingPortal.TOP_CINEMA]?.size)
    val first = parsed[StreamingPortal.TOP_CINEMA]!!.first()
    assertEquals("https://topcineema.guru/signal-s02e07/", first.url)
    assertEquals("https://topcineema.guru/poster.jpg", first.posterUrl)
    assertEquals("tv", first.type)
    assertEquals("8.4", first.rating)
  }

  @Test
  fun parseDetailsResponse_parsesSeasonsEpisodesAndServers() {
    val json = """
      {
        "data": {
          "isSeries": true,
          "title": "Test Show",
          "seasons": [{"seasonNumber": 1, "title": "Season 1", "url": "https://portal/s1"}],
          "episodes": [{"episodeNumber": 1, "seasonNumber": 1, "title": "Ep 1", "url": "https://portal/e1"}],
          "servers": [{"name": "Akwam Direct", "embedUrl": "https://cdn/video.mp4", "isDirectEmbed": true}]
        }
      }
    """.trimIndent()
    val structure = CloudScraperClient.parseDetailsResponse(json, StreamingPortal.AKWAM, "Fallback", 1, 1)
    assertNotNull(structure)
    assertTrue(structure!!.isSeries)
    assertEquals(1, structure.seasons.size)
    assertEquals(1, structure.episodes.size)
    assertEquals(1, structure.watchServers.size)
  }

  @Test
  fun parseExtractResponse_ranks720pFirstForLowRamAndPreservesHeaders() {
    val json = """
      {
        "data": {
          "streams": [
            {"url": "https://cdn.example/1080.mp4", "isDirect": true, "format": "mp4", "quality": "1080p"},
            {"url": "https://cdn.example/720.mp4", "isDirect": true, "format": "mp4", "quality": "720p",
             "headers": {"Referer": "https://ak.sv/", "Origin": "https://ak.sv", "User-Agent": "TestUA"}}
          ]
        }
      }
    """.trimIndent()
    val lowRam = CloudScraperClient.parseExtractResponse(json, "low_ram")
    assertNotNull(lowRam)
    assertTrue(lowRam!!.isDirect)
    assertEquals("https://cdn.example/720.mp4", lowRam.primaryUrl)
    assertEquals("https://ak.sv/", lowRam.refererUrl)
    assertEquals("https://ak.sv", lowRam.originUrl)
    assertEquals("TestUA", lowRam.userAgent)

    val highRam = CloudScraperClient.parseExtractResponse(json, "high")
    assertNotNull(highRam)
    assertEquals("https://cdn.example/1080.mp4", highRam!!.primaryUrl)
  }

  @Test
  fun parseExtractResponse_handlesEmbedFormat() {
    val json = """
      {
        "data": {
          "streams": [
            {"url": "https://bingeapi.st/embed/movie/550", "isDirect": false, "format": "embed"}
          ]
        }
      }
    """.trimIndent()
    val res = CloudScraperClient.parseExtractResponse(json, "low_ram")
    assertNotNull(res)
    assertFalse(res!!.isDirect)
    assertEquals("embed", res.format)
    assertEquals("https://bingeapi.st/embed/movie/550", res.embedUrl)
  }
}
