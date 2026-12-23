package com.example

import com.example.data.ServerCircuitBreaker
import com.example.model.ScrapedWatchServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CircuitBreakerTest {

  @Test
  fun twoTransientHttp502Errors_doNotTripBreaker() {
    val cb = ServerCircuitBreaker()
    val url = "https://down.vidtube.one/embed-abc123.html"
    val t0 = 1_000_000L

    val first = cb.recordFailure(url, "VidTube", "http_502 at pos=302102ms", httpStatusCode = 502, nowMs = t0)
    assertFalse("1st 502 must not trip breaker", first.tripped)
    assertEquals(1, first.consecutiveFailures)
    assertTrue(first.isTransient)

    val second = cb.recordFailure(url, "VidTube", "http_502 at pos=305000ms", httpStatusCode = 502, nowMs = t0 + 1_000L)
    assertFalse("2nd 502 must NOT trip breaker (no 10-min ban!)", second.tripped)
    assertFalse(cb.isOpen(url, "VidTube", nowMs = t0 + 1_000L))
    assertEquals(2, second.consecutiveFailures)
  }

  @Test
  fun fourTransientErrors_tripShort90SecondCooldown() {
    val cb = ServerCircuitBreaker()
    val url = "https://down.vidtube.one/embed-xyz.html"
    val t0 = 2_000_000L

    repeat(3) { i ->
      val outcome = cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0 + i * 500L)
      assertFalse("Failure #${i + 1} must not trip transient breaker", outcome.tripped)
    }

    val fourth = cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0 + 2_000L)
    assertTrue("4th transient failure should trip breaker", fourth.tripped)
    assertEquals(ServerCircuitBreaker.TRANSIENT_COOLDOWN_MS, fourth.cooldownMs)
    assertEquals(90_000L, fourth.cooldownMs)
    assertTrue(cb.isOpen(url, "VidTube", nowMs = t0 + 30_000L))
    assertFalse("Breaker must auto-close after 90s cooldown", cb.isOpen(url, "VidTube", nowMs = t0 + 93_000L))
  }

  @Test
  fun permanentHttp404_tripsMax3MinuteCooldown() {
    val cb = ServerCircuitBreaker()
    val url = "https://deadhost.example.com/v/1"
    val t0 = 3_000_000L

    val first = cb.recordFailure(url, "DeadHost", "http_404", httpStatusCode = 404, nowMs = t0)
    assertFalse(first.tripped)
    assertFalse(first.isTransient)

    val second = cb.recordFailure(url, "DeadHost", "http_404", httpStatusCode = 404, nowMs = t0 + 1_000L)
    assertTrue(second.tripped)
    assertEquals(180_000L, second.cooldownMs)
    assertTrue(cb.isOpen(url, "DeadHost", nowMs = t0 + 120_000L))
    assertFalse(cb.isOpen(url, "DeadHost", nowMs = t0 + 182_000L))
  }

  @Test
  fun playbackSuccess_resetsFailureCounterImmediately() {
    val cb = ServerCircuitBreaker()
    val url = "https://down.vidtube.one/embed-reset.html"
    val t0 = 4_000_000L

    cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0)
    cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0 + 1_000L)
    cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0 + 2_000L)
    assertEquals(3, cb.getFailureCount(url, "VidTube"))

    cb.recordSuccess(url, "VidTube")
    assertEquals(0, cb.getFailureCount(url, "VidTube"))

    val afterReset = cb.recordFailure(url, "VidTube", "http_502", httpStatusCode = 502, nowMs = t0 + 10_000L)
    assertFalse("Counter must start fresh after playback_advanced reset", afterReset.tripped)
    assertEquals(1, afterReset.consecutiveFailures)
  }

  @Test
  fun lastRemainingServer_isNeverPermanentlyBlocked() {
    val cb = ServerCircuitBreaker()
    val s1 = ScrapedWatchServer("1", "Server1", "https://host1.example.com/e/1")
    val s2 = ScrapedWatchServer("2", "Server2", "https://host2.example.com/e/2")
    val t0 = 5_000_000L

    // Trip both servers (s1 opened earlier than s2)
    repeat(2) { cb.recordFailure(s1.embedUrl, s1.name, "http_404", httpStatusCode = 404, nowMs = t0) }
    repeat(2) { cb.recordFailure(s2.embedUrl, s2.name, "http_404", httpStatusCode = 404, nowMs = t0 + 5_000L) }
    assertTrue(cb.isOpen(s1.embedUrl, s1.name, nowMs = t0 + 10_000L))
    assertTrue(cb.isOpen(s2.embedUrl, s2.name, nowMs = t0 + 10_000L))

    val rescued = cb.ensurePlayableServerAvailable(listOf(s1, s2), nowMs = t0 + 10_000L)
    assertNotNull("Must rescue a server instead of deadlocking", rescued)
    assertEquals(s1.embedUrl, rescued?.embedUrl)
    assertFalse("Rescued server cooldown must be cleared", cb.isOpen(s1.embedUrl, s1.name, nowMs = t0 + 10_000L))
  }
}
