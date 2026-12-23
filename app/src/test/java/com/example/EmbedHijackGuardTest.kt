package com.example

import com.example.data.ServerFailoverSelector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedHijackGuardTest {

  @Test
  fun bingeApiAndVidFast_disableWebViewStreamHijacking() {
    assertTrue(
      ServerFailoverSelector.shouldBlockWebViewStreamHijack(
        isDirectEmbed = true,
        portalId = "watchseries",
        activeEmbedUrl = "https://bingeapi.st/embed/tv/107113/1/1"
      )
    )
    assertTrue(
      ServerFailoverSelector.shouldBlockWebViewStreamHijack(
        isDirectEmbed = true,
        portalId = "watchseries",
        activeEmbedUrl = "https://vidfast.pro/movie/550"
      )
    )
    assertTrue(
      ServerFailoverSelector.shouldBlockWebViewStreamHijack(
        isDirectEmbed = false,
        portalId = "topcinema",
        activeEmbedUrl = "https://bingeapi.st/embed/movie/550"
      )
    )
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
