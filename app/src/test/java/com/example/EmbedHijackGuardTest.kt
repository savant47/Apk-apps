package com.example

import com.example.data.ServerFailoverSelector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedHijackGuardTest {

  @Test
  fun deadThirdPartyHosts_areRejectedByPortalResolution() {
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://bingeapi.st/embed/tv/107113/1/1"))
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://vidfast.pro/movie/550"))
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://vidlink.pro/movie/550"))
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://flixer.gd/watch/movie/550"))
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://www.2embed.cc/embed/550"))
    assertTrue(com.example.model.PortalResolution.isDeadThirdPartyHost("https://multiembed.mov/?video_id=550"))
    assertFalse(com.example.model.PortalResolution.isDeadThirdPartyHost("https://down.vidtube.one/embed-123.html"))
  }

  @Test
  fun standardNonProtectedServer_allowsExoPlayerCapture() {
    assertFalse(
      ServerFailoverSelector.shouldBlockWebViewStreamHijack(
        isDirectEmbed = false,
        portalId = "topcinema",
        activeEmbedUrl = "https://some-standard-host.example/embed/abc",
        isVisiblePlayback = false
      )
    )
  }

  @Test
  fun visiblePlaybackMode_alwaysBlocksHijack() {
    assertTrue(
      ServerFailoverSelector.shouldBlockWebViewStreamHijack(
        isDirectEmbed = false,
        portalId = "topcinema",
        activeEmbedUrl = "https://some-standard-host.example/embed/abc",
        isVisiblePlayback = true
      )
    )
  }
}
