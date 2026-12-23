package com.example.data

import com.example.model.ScrapedWatchServer
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin resilient circuit breaker for streaming servers:
 * - Transient errors (HTTP 502/503/504/429, timeouts, stalls): require 4 consecutive
 *   unrecovered failures before opening a SHORT 90-second cooldown (never 10 minutes).
 * - Hard/permanent errors (HTTP 404/410/403 after recovery failed): open a 3-minute cooldown
 *   after 2 consecutive failures.
 * - Playback advancing or successful retry resets the server's failure count to 0 immediately.
 * - Never blocks the last remaining playable server: if all candidates are in cooldown,
 *   the oldest cooldown is cleared so playback can retry.
 */
class ServerCircuitBreaker {

  data class CircuitState(
    val consecutiveFailures: Int = 0,
    val openUntilMs: Long = 0L,
    val openedAtMs: Long = 0L,
    val lastReason: String = ""
  )

  data class FailureOutcome(
    val key: String,
    val tripped: Boolean,
    val isTransient: Boolean,
    val consecutiveFailures: Int,
    val cooldownMs: Long
  )

  private val stateMap = ConcurrentHashMap<String, CircuitState>()

  fun extractKey(embedUrl: String, serverName: String = ""): String {
    val trimmed = embedUrl.trim()
    if (trimmed.startsWith("http", ignoreCase = true)) {
      try {
        val host = URI(trimmed).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
        if (host.isNotBlank()) return host
      } catch (_: Exception) {}
    }
    return serverName.trim().lowercase(Locale.US).substringBefore('(').trim().ifBlank {
      trimmed.lowercase(Locale.US)
    }
  }

  fun recordFailure(
    embedUrl: String,
    serverName: String = "",
    reason: String = "",
    httpStatusCode: Int = 0,
    nowMs: Long = System.currentTimeMillis()
  ): FailureOutcome {
    val key = extractKey(embedUrl, serverName)
    if (key.isBlank()) {
      return FailureOutcome(key = "", tripped = false, isTransient = false, consecutiveFailures = 0, cooldownMs = 0L)
    }
    val isTransient = ServerFailoverSelector.isTransientError(reason, httpStatusCode) ||
      !ServerFailoverSelector.isPermanentError(reason, httpStatusCode)
    val threshold = if (isTransient) TRANSIENT_FAILURE_THRESHOLD else PERMANENT_FAILURE_THRESHOLD
    val cooldownMs = if (isTransient) TRANSIENT_COOLDOWN_MS else PERMANENT_COOLDOWN_MS

    var tripped = false
    var resultingFailures = 0
    stateMap.compute(key) { _, existing ->
      val baseCount = if (existing != null && existing.openUntilMs > 0L && nowMs >= existing.openUntilMs) {
        0
      } else {
        existing?.consecutiveFailures ?: 0
      }
      val nextCount = baseCount + 1
      resultingFailures = nextCount
      if (nextCount >= threshold) {
        tripped = true
        CircuitState(
          consecutiveFailures = nextCount,
          openUntilMs = nowMs + cooldownMs,
          openedAtMs = nowMs,
          lastReason = reason
        )
      } else {
        CircuitState(
          consecutiveFailures = nextCount,
          openUntilMs = existing?.openUntilMs ?: 0L,
          openedAtMs = existing?.openedAtMs ?: 0L,
          lastReason = reason
        )
      }
    }
    return FailureOutcome(
      key = key,
      tripped = tripped,
      isTransient = isTransient,
      consecutiveFailures = resultingFailures,
      cooldownMs = if (tripped) cooldownMs else 0L
    )
  }

  fun recordSuccess(embedUrl: String, serverName: String = "") {
    val key = extractKey(embedUrl, serverName)
    if (key.isBlank()) return
    stateMap.remove(key)
  }

  fun getFailureCount(embedUrl: String, serverName: String = ""): Int {
    val key = extractKey(embedUrl, serverName)
    return stateMap[key]?.consecutiveFailures ?: 0
  }

  fun isOpen(
    embedUrl: String,
    serverName: String = "",
    nowMs: Long = System.currentTimeMillis()
  ): Boolean {
    val key = extractKey(embedUrl, serverName)
    if (key.isBlank()) return false
    val state = stateMap[key] ?: return false
    if (state.openUntilMs <= 0L) return false
    return if (nowMs < state.openUntilMs) {
      true
    } else {
      stateMap.remove(key)
      false
    }
  }

  /**
   * Ensures at least one server in [servers] is available for retry.
   * If every server is currently in cooldown, clears the oldest cooldown and returns that server.
   */
  fun ensurePlayableServerAvailable(
    servers: List<ScrapedWatchServer>,
    nowMs: Long = System.currentTimeMillis()
  ): ScrapedWatchServer? {
    val playable = servers.filter { it.embedUrl.isNotBlank() && !it.embedUrl.startsWith("topcinema-ajax://") }
    if (playable.isEmpty()) return null
    val openFree = playable.firstOrNull { !isOpen(it.embedUrl, it.name, nowMs) }
    if (openFree != null) return openFree

    // All servers are in cooldown — clear the oldest cooldown so playback is never deadlocked
    val oldestEntry = playable.minByOrNull { srv ->
      val key = extractKey(srv.embedUrl, srv.name)
      stateMap[key]?.openUntilMs ?: Long.MAX_VALUE
    } ?: return playable.first()
    stateMap.remove(extractKey(oldestEntry.embedUrl, oldestEntry.name))
    return oldestEntry
  }

  fun clear() {
    stateMap.clear()
  }

  companion object {
    const val TRANSIENT_FAILURE_THRESHOLD = 4
    const val TRANSIENT_COOLDOWN_MS = 90_000L // 90 seconds max
    const val PERMANENT_FAILURE_THRESHOLD = 2
    const val PERMANENT_COOLDOWN_MS = 180_000L // 3 minutes max
  }
}
