package com.example.data

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lightweight, dependency-free playback failure forensics tracker.
 *
 * - All ring buffers are strictly capped at [MAX_RING_BUFFER_SIZE] (200) entries.
 * - Zero disk I/O and zero blocking work on the main thread.
 * - API 24+ compatible (no java.time).
 */
object PlaybackForensicsTracker {
  const val MAX_RING_BUFFER_SIZE = 200
  const val SLOW_200_THRESHOLD_MS = 3_000L
  private const val MAX_REPORT_HTTP_FAILURES = 5

  private val tokenParamRegex = Regex("""(?:^|[?&])s=(\d{9,13})(?:&|#|$)""")

  private val lock = Any()
  private val httpFailureRingBuffer = ArrayDeque<String>(MAX_RING_BUFFER_SIZE)

  @Volatile var lastResolvedUrl: String = ""
    private set
  @Volatile var resolvedUrlAtWallMs: Long = 0L
    private set
  @Volatile var activeStreamHost: String = ""
    private set
  @Volatile var relinksThisSession: Int = 0
    private set
  @Volatile var lastStallAtWallMs: Long = 0L
    private set
  @Volatile var lastStallDurationMs: Long = 0L
    private set
  @Volatile var isCurrentlyStalled: Boolean = false
    private set
  @Volatile var lastCurrentPositionMs: Long = 0L
    private set
  @Volatile var lastBufferedPositionMs: Long = 0L
    private set
  @Volatile var lastTokenRaw: String = ""
    private set
  @Volatile var lastTokenEpochSeconds: Long = 0L
    private set
  @Volatile var lastTokenLocalTime: String = ""
    private set

  data class TokenInfo(
    val rawValue: String,
    val epochSeconds: Long,
    val localTimeFormatted: String,
    val deltaSecondsFromNow: Long
  )

  fun resetSession() {
    synchronized(lock) {
      httpFailureRingBuffer.clear()
    }
    lastResolvedUrl = ""
    resolvedUrlAtWallMs = 0L
    activeStreamHost = ""
    relinksThisSession = 0
    lastStallAtWallMs = 0L
    lastStallDurationMs = 0L
    isCurrentlyStalled = false
    lastCurrentPositionMs = 0L
    lastBufferedPositionMs = 0L
    lastTokenRaw = ""
    lastTokenEpochSeconds = 0L
    lastTokenLocalTime = ""
  }

  /**
   * Records a newly resolved direct stream URL (updates URL age only when the URL changes)
   * and decodes/logs the `s=` epoch-seconds token parameter if present.
   */
  fun onUrlResolved(url: String, nowWallMs: Long = System.currentTimeMillis()) {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return
    if (trimmed == lastResolvedUrl && resolvedUrlAtWallMs > 0L) return
    lastResolvedUrl = trimmed
    resolvedUrlAtWallMs = nowWallMs
    activeStreamHost = extractHost(trimmed)
    decodeAndLogToken(trimmed, nowWallMs)
  }

  /**
   * Records a fresh re-link after discarding a dead direct URL.
   * Logs `[RELINK]` with old URL age (s), new host, and new token age.
   */
  fun recordRelink(
    oldUrlAgeSeconds: Long,
    newUrl: String,
    nowWallMs: Long = System.currentTimeMillis()
  ) {
    relinksThisSession += 1
    val trimmedNew = newUrl.trim()
    lastResolvedUrl = trimmedNew
    resolvedUrlAtWallMs = nowWallMs
    val newHost = extractHost(trimmedNew).ifBlank { "unknown" }
    activeStreamHost = if (newHost == "unknown") "" else newHost
    val tokenInfo = decodeAndLogToken(trimmedNew, nowWallMs)
    val newTokenAgeLabel = if (tokenInfo != null) {
      "${tokenInfo.deltaSecondsFromNow}s"
    } else {
      "none"
    }
    AppDiagnosticsLogger.log(
      "RELINK",
      "[RELINK] oldUrlAge=${oldUrlAgeSeconds}s newHost=$newHost newTokenAge=$newTokenAgeLabel"
    )
  }

  fun getUrlAgeSeconds(nowWallMs: Long = System.currentTimeMillis()): Long {
    val resolvedAt = resolvedUrlAtWallMs
    if (resolvedAt <= 0L) return -1L
    return ((nowWallMs - resolvedAt) / 1000L).coerceAtLeast(0L)
  }

  fun updatePositions(currentPositionMs: Long, bufferedPositionMs: Long) {
    lastCurrentPositionMs = currentPositionMs.coerceAtLeast(0L)
    lastBufferedPositionMs = bufferedPositionMs.coerceAtLeast(0L)
  }

  fun onStallDeclared(
    nowWallMs: Long = System.currentTimeMillis(),
    positionMs: Long,
    bufferedPositionMs: Long
  ) {
    updatePositions(positionMs, bufferedPositionMs)
    if (!isCurrentlyStalled) {
      lastStallAtWallMs = nowWallMs
      lastStallDurationMs = 0L
      isCurrentlyStalled = true
    } else if (lastStallAtWallMs > 0L) {
      lastStallDurationMs = (nowWallMs - lastStallAtWallMs).coerceAtLeast(0L)
    }
  }

  fun onStallRecovered(nowWallMs: Long = System.currentTimeMillis()) {
    if (isCurrentlyStalled && lastStallAtWallMs > 0L) {
      lastStallDurationMs = (nowWallMs - lastStallAtWallMs).coerceAtLeast(0L)
    }
    isCurrentlyStalled = false
  }

  /**
   * Decodes `s=<long>` query parameter as epoch seconds in device local time
   * and logs `[TOKEN]` if present.
   */
  fun decodeAndLogToken(
    rawUrl: String,
    nowWallMs: Long = System.currentTimeMillis()
  ): TokenInfo? {
    val query = extractQuery(rawUrl)
    if (query.isBlank()) {
      clearToken()
      return null
    }
    val match = tokenParamRegex.find(query) ?: run {
      clearToken()
      return null
    }
    val rawVal = match.groupValues[1]
    val numericVal = rawVal.toLongOrNull() ?: return null
    val epochSec = numericVal
    val localFormatted = formatEpochSecondsLocal(epochSec)
    val deltaSec = epochSec - (nowWallMs / 1000L)

    lastTokenRaw = rawVal
    lastTokenEpochSeconds = epochSec
    lastTokenLocalTime = localFormatted

    AppDiagnosticsLogger.log(
      "TOKEN",
      "[TOKEN] s=$rawVal local=$localFormatted delta=${deltaSec}s"
    )
    return TokenInfo(
      rawValue = rawVal,
      epochSeconds = epochSec,
      localTimeFormatted = localFormatted,
      deltaSecondsFromNow = deltaSec
    )
  }

  private fun clearToken() {
    lastTokenRaw = ""
    lastTokenEpochSeconds = 0L
    lastTokenLocalTime = ""
  }

  fun recordHttpFailure(entry: String) {
    val compact = entry.take(220)
    synchronized(lock) {
      while (httpFailureRingBuffer.size >= MAX_RING_BUFFER_SIZE) {
        httpFailureRingBuffer.removeFirst()
      }
      httpFailureRingBuffer.addLast(compact)
    }
  }

  fun getLastHttpFailures(limit: Int = MAX_REPORT_HTTP_FAILURES): List<String> {
    val safeLimit = limit.coerceIn(1, MAX_RING_BUFFER_SIZE)
    return synchronized(lock) {
      if (httpFailureRingBuffer.isEmpty()) {
        emptyList()
      } else {
        httpFailureRingBuffer.takeLast(safeLimit)
      }
    }
  }

  /**
   * OkHttp interceptor that logs stream HTTP responses/failures off the main thread:
   * - Always logs 4xx, 5xx, SocketTimeoutException, and IOException (and records into ring buffer).
   * - Logs HTTP 200 only when latency > 3000ms.
   * - Never reads/consumes the response body and never prints query strings.
   */
  fun buildStreamHttpLoggingInterceptor(): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val url = request.url
    val host = url.host
    val path = url.encodedPath.ifBlank { "/" }
    val targetStreamHost = activeStreamHost
    val isStreamRequest = targetStreamHost.isBlank() ||
      host.equals(targetStreamHost, ignoreCase = true) ||
      host.endsWith(".$targetStreamHost", ignoreCase = true) ||
      targetStreamHost.endsWith(".$host", ignoreCase = true)

    val startNs = System.nanoTime()
    try {
      val response: Response = chain.proceed(request)
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
      if (isStreamRequest) {
        val code = response.code
        val bytes = response.body?.contentLength()?.takeIf { it >= 0L }
          ?: response.header("Content-Length")?.toLongOrNull()
          ?: -1L
        when {
          code in 400..599 -> {
            val line = "[HTTP] code=$code host=$host path=$path bytes=$bytes ms=$elapsedMs"
            recordHttpFailure(line)
            AppDiagnosticsLogger.log("HTTP", line, isError = true)
          }
          code == 200 && elapsedMs > SLOW_200_THRESHOLD_MS -> {
            AppDiagnosticsLogger.log(
              "HTTP",
              "[HTTP] code=$code host=$host path=$path bytes=$bytes ms=$elapsedMs"
            )
          }
        }
      }
      response
    } catch (e: SocketTimeoutException) {
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
      if (isStreamRequest) {
        val line = "[HTTP] code=SocketTimeoutException host=$host path=$path bytes=-1 ms=$elapsedMs err=${e.message ?: "timeout"}"
        recordHttpFailure(line)
        AppDiagnosticsLogger.log("HTTP", line, isError = true)
      }
      throw e
    } catch (e: IOException) {
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
      if (isStreamRequest) {
        val line = "[HTTP] code=${e.javaClass.simpleName} host=$host path=$path bytes=-1 ms=$elapsedMs err=${e.message ?: "io_error"}"
        recordHttpFailure(line)
        AppDiagnosticsLogger.log("HTTP", line, isError = true)
      }
      throw e
    }
  }

  /**
   * Formats the Playback Health section for the diagnostics report.
   * Pure in-memory read (no disk/network/main-thread blocking).
   */
  fun buildPlaybackHealthBlock(nowWallMs: Long = System.currentTimeMillis()): String {
    val sb = StringBuilder()
    sb.appendLine("=== Playback Health ===")

    val urlAgeSec = getUrlAgeSeconds(nowWallMs)
    val urlAgeText = if (urlAgeSec >= 0L) "${urlAgeSec}s" else "N/A"
    sb.appendLine("Resolved URL Age: $urlAgeText")
    sb.appendLine("Re-links This Session: $relinksThisSession")

    val stallAt = lastStallAtWallMs
    if (stallAt > 0L) {
      val stallTimeStr = formatWallMsLocal(stallAt)
      val durMs = if (isCurrentlyStalled) {
        (nowWallMs - stallAt).coerceAtLeast(0L)
      } else {
        lastStallDurationMs.coerceAtLeast(0L)
      }
      val statusTag = if (isCurrentlyStalled) "ongoing" else "recovered"
      sb.appendLine("Last Stall: $stallTimeStr (${durMs / 1000L}s, $statusTag)")
    } else {
      sb.appendLine("Last Stall: None")
    }

    val curPos = lastCurrentPositionMs
    val bufPos = lastBufferedPositionMs
    val bufferAhead = bufPos - curPos
    sb.appendLine("Buffered vs Current: ${bufPos}ms vs ${curPos}ms (ahead=${bufferAhead}ms)")

    if (lastTokenRaw.isNotBlank() && lastTokenEpochSeconds > 0L) {
      val deltaNow = lastTokenEpochSeconds - (nowWallMs / 1000L)
      sb.appendLine("Decoded Token Time: $lastTokenLocalTime (s=$lastTokenRaw, delta=${deltaNow}s)")
    } else {
      sb.appendLine("Decoded Token Time: N/A")
    }

    val recentFailures = getLastHttpFailures(MAX_REPORT_HTTP_FAILURES)
    sb.appendLine("Last $MAX_REPORT_HTTP_FAILURES HTTP Failures (${recentFailures.size}):")
    if (recentFailures.isEmpty()) {
      sb.appendLine("  - None")
    } else {
      for (failure in recentFailures) {
        sb.appendLine("  - $failure")
      }
    }
    return sb.toString().trimEnd()
  }

  internal fun extractHost(rawUrl: String): String {
    if (rawUrl.isBlank()) return ""
    return try {
      URI(rawUrl.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    } catch (_: Throwable) {
      rawUrl.substringAfter("://", "")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore(':')
        .lowercase(Locale.US)
        .removePrefix("www.")
    }
  }

  private fun extractQuery(rawUrl: String): String {
    val qIdx = rawUrl.indexOf('?')
    if (qIdx < 0 || qIdx + 1 >= rawUrl.length) return ""
    return rawUrl.substring(qIdx + 1).substringBefore('#')
  }

  private fun formatEpochSecondsLocal(epochSeconds: Long): String {
    return try {
      val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
      fmt.timeZone = TimeZone.getDefault()
      fmt.format(Date(epochSeconds * 1000L))
    } catch (_: Throwable) {
      epochSeconds.toString()
    }
  }

  private fun formatWallMsLocal(wallMs: Long): String {
    return try {
      val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
      fmt.timeZone = TimeZone.getDefault()
      fmt.format(Date(wallMs))
    } catch (_: Throwable) {
      wallMs.toString()
    }
  }
}
