package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.DirectStreamResolution
import com.example.model.ScrapedWatchServer
import com.example.model.VideoQualityOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

enum class ServerSpeedStatus {
  PENDING,
  EXTRACTING,
  PROBING,
  PASSED,
  FAILED,
  UNREACHABLE,
  NOT_PROBED
}

data class ServerProbeResult(
  val server: ScrapedWatchServer,
  val resolvedStreamUrl: String = "",
  val refererUrl: String = "",
  val originUrl: String = "",
  val detectedQualities: List<VideoQualityOption> = emptyList(),
  val status: ServerSpeedStatus = ServerSpeedStatus.EXTRACTING,
  val ttfbMs: Long = -1L,
  val read32KbMs: Long = -1L,
  val errorReason: String = "",
  val isUserChoice: Boolean = false,
  val isFastest: Boolean = false
)

data class ServerSpeedState(
  val visible: Boolean = false,
  val isRunning: Boolean = false,
  val completedCount: Int = 0,
  val totalCount: Int = 0,
  val passedCount: Int = 0,
  val testedCount: Int = 0,
  val skippedCount: Int = 0,
  val results: List<ServerProbeResult> = emptyList(),
  val chosenServerId: String = "",
  val userPickedServerId: String = ""
)

object ServerSpeedProbe {
  const val PER_SERVER_TIMEOUT_MS = 6_000L
  const val PROBE_HTTP_TIMEOUT_MS = 2_500L
  const val MAX_CONCURRENT_PROBES = 3
  private const val SAMPLE_BYTES = 32 * 1024 // 32 KB

  private val probeClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(PROBE_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(PROBE_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(PROBE_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  /**
   * Returns true only when the active connection is mobile data (cellular).
   * minSdk is 24, so NetworkCapabilities is always available.
   */
  fun isMobileDataConnection(context: Context): Boolean {
    return try {
      val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        ?: return false
      val network = cm.activeNetwork ?: return false
      val caps = cm.getNetworkCapabilities(network) ?: return false
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    } catch (_: Throwable) {
      false
    }
  }

  /**
   * Preserve "توفير الباقة" behavior: when data saver (QUALITY_LOWEST) is ON
   * AND the device is on mobile data, skip all speed probes and start first server directly.
   */
  fun shouldSkipSpeedProbe(context: Context, qualityPreference: String): Boolean {
    val isDataSaver = qualityPreference.trim().equals(TvPreferencesRepository.QUALITY_LOWEST, ignoreCase = true)
    return isDataSaver && isMobileDataConnection(context)
  }

  fun deriveOriginFromUrl(url: String): String {
    val clean = url.trim()
    if (clean.isBlank()) return ""
    return try {
      val uri = URI(clean)
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        "${uri.scheme}://${uri.host}"
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  fun sortProbeResults(results: List<ServerProbeResult>): List<ServerProbeResult> {
    val sorted = results.sortedWith(
      compareBy<ServerProbeResult>(
        {
          when (it.status) {
            ServerSpeedStatus.PASSED -> 0
            ServerSpeedStatus.PROBING -> 1
            ServerSpeedStatus.EXTRACTING -> 2
            ServerSpeedStatus.PENDING -> 3
            ServerSpeedStatus.UNREACHABLE -> 4
            ServerSpeedStatus.NOT_PROBED -> 5
            ServerSpeedStatus.FAILED -> 6
          }
        },
        { if (it.status == ServerSpeedStatus.PASSED) it.ttfbMs.coerceAtLeast(0L) else Long.MAX_VALUE },
        { if (it.status == ServerSpeedStatus.PASSED) it.read32KbMs.coerceAtLeast(0L) else Long.MAX_VALUE }
      )
    )
    var markedFastest = false
    return sorted.map { item ->
      if (!markedFastest && item.status == ServerSpeedStatus.PASSED) {
        markedFastest = true
        item.copy(isFastest = true)
      } else if (item.isFastest) {
        item.copy(isFastest = false)
      } else {
        item
      }
    }
  }

  private fun isDirectMediaUrl(url: String): Boolean {
    val clean = url.trim()
    if (!clean.startsWith("http", ignoreCase = true)) return false
    val path = clean.lowercase().substringBefore('?').substringBefore('#')
    return path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mpd") ||
      path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".mkv") ||
      clean.lowercase().contains("/manifest") || clean.lowercase().contains(".urlset")
  }

  private fun probeMediaUrl(
    url: String,
    referer: String,
    origin: String,
    userAgent: String
  ): Result<Pair<Long, Long>> {
    val cleanUrl = url.trim()
    if (cleanUrl.isBlank() || !cleanUrl.startsWith("http", ignoreCase = true)) {
      return Result.failure(IllegalArgumentException("invalid_url"))
    }
    val reqBuilder = Request.Builder()
      .url(cleanUrl)
      .get()
      .header("Range", "bytes=0-${SAMPLE_BYTES - 1}")
    if (referer.isNotBlank()) reqBuilder.header("Referer", referer.trim())
    val effectiveOrigin = origin.trim().ifBlank { deriveOriginFromUrl(referer) }
    if (effectiveOrigin.isNotBlank()) reqBuilder.header("Origin", effectiveOrigin)
    if (userAgent.isNotBlank()) reqBuilder.header("User-Agent", userAgent.trim())

    return try {
      val startNs = System.nanoTime()
      probeClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) {
          return Result.failure(IllegalStateException("HTTP ${resp.code}"))
        }
        val contentType = resp.header("Content-Type").orEmpty().lowercase()
        if (contentType.contains("text/html")) {
          return Result.failure(IllegalStateException("unplayable_html"))
        }
        val ttfbMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        val readStartNs = System.nanoTime()
        val body = resp.body
        if (body != null) {
          val buffer = ByteArray(4096)
          var totalRead = 0
          body.byteStream().use { input ->
            while (totalRead < SAMPLE_BYTES) {
              val remaining = SAMPLE_BYTES - totalRead
              val read = input.read(buffer, 0, minOf(buffer.size, remaining))
              if (read <= 0) break
              totalRead += read
            }
          }
        }
        val read32KbMs = ((System.nanoTime() - readStartNs) / 1_000_000L).coerceAtLeast(0L)
        Result.success(ttfbMs to read32KbMs)
      }
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  /**
   * Starts every server in EXTRACTING state, orders the user's chosen server FIRST,
   * and resolves + probes up to 3 servers concurrently with a 6s budget per server.
   * Servers whose direct URL cannot be extracted are marked UNREACHABLE (reason=extract_failed)
   * and are never counted as FAIL.
   */
  suspend fun runSpeedCheck(
    servers: List<ScrapedWatchServer>,
    initialDirectUrl: String,
    initialDirectReferer: String,
    initialDirectOrigin: String,
    initialQualities: List<VideoQualityOption>,
    userPickedServer: ScrapedWatchServer?,
    userAgent: String,
    resolveStream: suspend (ScrapedWatchServer) -> DirectStreamResolution,
    onStateUpdate: (ServerSpeedState) -> Unit,
    onFastestReady: (ServerProbeResult) -> Unit,
    onAllFailed: () -> Unit
  ) = withContext(Dispatchers.IO) {
    if (servers.isEmpty()) return@withContext

    // Always attempt the user's chosen server FIRST, followed by the rest in order.
    val orderedServers = if (userPickedServer != null) {
      val chosenFirst = servers.filter { it.id == userPickedServer.id }
      val others = servers.filter { it.id != userPickedServer.id }
      chosenFirst + others
    } else {
      servers
    }

    val total = orderedServers.size
    val userId = userPickedServer?.id.orEmpty()
    val mutex = Mutex()
    val semaphore = Semaphore(MAX_CONCURRENT_PROBES)
    val resultsMap = LinkedHashMap<String, ServerProbeResult>(total)
    var completed = 0
    var fastestTriggered = false

    for (srv in orderedServers) {
      resultsMap[srv.id] = ServerProbeResult(
        server = srv,
        status = ServerSpeedStatus.EXTRACTING,
        isUserChoice = userPickedServer != null && srv.id == userPickedServer.id
      )
    }

    suspend fun emitState(isRunning: Boolean, chosenId: String = "") {
      val snapshot = mutex.withLock {
        val sorted = sortProbeResults(resultsMap.values.toList())
        ServerSpeedState(
          visible = true,
          isRunning = isRunning,
          completedCount = completed,
          totalCount = total,
          results = sorted,
          chosenServerId = chosenId,
          userPickedServerId = userId
        )
      }
      withContext(Dispatchers.Main) {
        onStateUpdate(snapshot)
      }
    }

    emitState(isRunning = true, chosenId = userId)

    coroutineScope {
      orderedServers.map { srv ->
        async {
          semaphore.withPermit {
            val startNs = System.nanoTime()
            var resolvedUrl = ""
            var resolvedRef = ""
            var resolvedOrigin = ""
            var resolvedQuals = emptyList<VideoQualityOption>()
            var status = ServerSpeedStatus.UNREACHABLE
            var ttfbMs = -1L
            var read32KbMs = -1L
            var errorReason = ""

            try {
              val outcome = withTimeoutOrNull(PER_SERVER_TIMEOUT_MS) {
                // Step 1: Resolve direct media URL (reuse if already known, otherwise extract)
                val directFromSrv = srv.directStreamUrl.trim().takeIf { isDirectMediaUrl(it) }
                val matchesInitialDirect = initialDirectUrl.isNotBlank() &&
                  isDirectMediaUrl(initialDirectUrl) &&
                  (srv.embedUrl.equals(initialDirectUrl, ignoreCase = true) ||
                    srv.embedUrl.equals(initialDirectReferer, ignoreCase = true))

                if (directFromSrv != null) {
                  resolvedUrl = directFromSrv
                  resolvedRef = initialDirectReferer.ifBlank { srv.embedUrl }
                  resolvedOrigin = initialDirectOrigin.ifBlank { deriveOriginFromUrl(resolvedRef) }
                } else if (matchesInitialDirect) {
                  resolvedUrl = initialDirectUrl.trim()
                  resolvedRef = initialDirectReferer.ifBlank { srv.embedUrl }
                  resolvedOrigin = initialDirectOrigin.ifBlank { deriveOriginFromUrl(resolvedRef) }
                  resolvedQuals = initialQualities
                } else {
                  val res = resolveStream(srv)
                  resolvedUrl = res.primaryStreamUrl.trim()
                  resolvedRef = res.refererUrl.ifBlank { srv.embedUrl }
                  resolvedOrigin = res.originUrl.ifBlank { deriveOriginFromUrl(resolvedRef) }
                  resolvedQuals = res.detectedQualities
                }

                if (resolvedUrl.isBlank() || !isDirectMediaUrl(resolvedUrl)) {
                  // Cannot extract a direct URL -> UNREACHABLE (not counted as FAIL)
                  return@withTimeoutOrNull null
                }

                mutex.withLock {
                  val cur = resultsMap[srv.id] ?: return@withLock
                  resultsMap[srv.id] = cur.copy(
                    status = ServerSpeedStatus.PROBING,
                    resolvedStreamUrl = resolvedUrl,
                    refererUrl = resolvedRef,
                    originUrl = resolvedOrigin,
                    detectedQualities = resolvedQuals
                  )
                }
                emitState(isRunning = true, chosenId = userId)

                // Step 2: Probe the extracted direct URL (TTFB + 32 KB read)
                probeMediaUrl(resolvedUrl, resolvedRef, resolvedOrigin, userAgent)
              }

              val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
              when {
                outcome == null && resolvedUrl.isBlank() && elapsedMs < 1_000L -> {
                  status = ServerSpeedStatus.NOT_PROBED
                  errorReason = "not_attempted"
                  ttfbMs = elapsedMs
                }
                outcome == null && resolvedUrl.isBlank() -> {
                  status = ServerSpeedStatus.UNREACHABLE
                  errorReason = "extract_failed"
                  ttfbMs = elapsedMs
                }
                outcome == null -> {
                  status = ServerSpeedStatus.FAILED
                  errorReason = "timeout"
                  ttfbMs = elapsedMs
                }
                else -> {
                  outcome.fold(
                    onSuccess = { (measuredTtfb, measuredRead) ->
                      status = ServerSpeedStatus.PASSED
                      ttfbMs = measuredTtfb
                      read32KbMs = measuredRead
                    },
                    onFailure = { err ->
                      status = ServerSpeedStatus.FAILED
                      errorReason = err.message?.take(48)?.ifBlank { err.javaClass.simpleName } ?: "error"
                      ttfbMs = elapsedMs
                    }
                  )
                }
              }
            } catch (ce: CancellationException) {
              throw ce
            } catch (t: Throwable) {
              val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
              if (resolvedUrl.isBlank()) {
                status = ServerSpeedStatus.UNREACHABLE
                errorReason = "extract_failed"
              } else {
                status = ServerSpeedStatus.FAILED
                errorReason = t.message?.take(48)?.ifBlank { t.javaClass.simpleName } ?: "error"
              }
              ttfbMs = elapsedMs
            }

            when (status) {
              ServerSpeedStatus.PASSED -> AppDiagnosticsLogger.log(
                "SPEED",
                "[SPEED] server=${srv.name} status=PASS ttfb=${ttfbMs}ms read32k=${read32KbMs}ms"
              )
              ServerSpeedStatus.NOT_PROBED -> AppDiagnosticsLogger.log(
                "SPEED",
                "[SPEED] server=${srv.name} status=NOT_PROBED ttfb=${ttfbMs}ms reason=not_attempted"
              )
              ServerSpeedStatus.UNREACHABLE -> AppDiagnosticsLogger.log(
                "SPEED",
                "[SPEED] server=${srv.name} status=UNREACHABLE ttfb=${ttfbMs}ms reason=extract_failed"
              )
              else -> AppDiagnosticsLogger.log(
                "SPEED",
                "[SPEED] server=${srv.name} status=FAIL ttfb=${ttfbMs}ms reason=${errorReason.ifBlank { "error" }}"
              )
            }

            var fireFastest: ServerProbeResult? = null
            val updatedState = mutex.withLock {
              val prev = resultsMap[srv.id]
              val updated = ServerProbeResult(
                server = srv,
                resolvedStreamUrl = resolvedUrl,
                refererUrl = resolvedRef,
                originUrl = resolvedOrigin,
                detectedQualities = resolvedQuals,
                status = status,
                ttfbMs = ttfbMs,
                read32KbMs = read32KbMs,
                errorReason = errorReason,
                isUserChoice = prev?.isUserChoice == true
              )
              resultsMap[srv.id] = updated
              completed += 1
              val sorted = sortProbeResults(resultsMap.values.toList())
              if (userPickedServer == null && !fastestTriggered && status == ServerSpeedStatus.PASSED) {
                val bestNow = sorted.firstOrNull { it.status == ServerSpeedStatus.PASSED }
                if (bestNow != null) {
                  fastestTriggered = true
                  fireFastest = bestNow
                }
              }
              val passedNow = sorted.count { it.status == ServerSpeedStatus.PASSED }
              val failedNow = sorted.count { it.status == ServerSpeedStatus.FAILED }
              val testedNow = passedNow + failedNow
              val skippedNow = sorted.count { it.status == ServerSpeedStatus.NOT_PROBED || it.status == ServerSpeedStatus.UNREACHABLE }
              ServerSpeedState(
                visible = true,
                isRunning = completed < total,
                completedCount = completed,
                totalCount = total,
                passedCount = passedNow,
                testedCount = testedNow,
                skippedCount = skippedNow,
                results = sorted,
                chosenServerId = fireFastest?.server?.id ?: userId,
                userPickedServerId = userId
              )
            }

            withContext(Dispatchers.Main) {
              onStateUpdate(updatedState)
              fireFastest?.let(onFastestReady)
            }
          }
        }
      }.awaitAll()
    }

    var finalState: ServerSpeedState
    var passedCount = 0
    var probedCount = 0
    var unreachableCount = 0
    var chosenResult: ServerProbeResult? = null
    mutex.withLock {
      val sorted = sortProbeResults(resultsMap.values.toList())
      passedCount = sorted.count { it.status == ServerSpeedStatus.PASSED }
      val failedCount = sorted.count { it.status == ServerSpeedStatus.FAILED }
      unreachableCount = sorted.count { it.status == ServerSpeedStatus.UNREACHABLE || it.status == ServerSpeedStatus.NOT_PROBED }
      probedCount = passedCount + failedCount
      chosenResult = if (userPickedServer != null) {
        sorted.firstOrNull { it.server.id == userPickedServer.id }
      } else {
        sorted.firstOrNull { it.status == ServerSpeedStatus.PASSED }
      }
      finalState = ServerSpeedState(
        visible = true,
        isRunning = false,
        completedCount = total,
        totalCount = total,
        passedCount = passedCount,
        testedCount = probedCount,
        skippedCount = unreachableCount,
        results = sorted,
        chosenServerId = chosenResult?.server?.id ?: userId,
        userPickedServerId = userId
      )
    }

    val reason = when {
      userPickedServer != null -> "user_choice"
      passedCount > 0 -> "auto_fastest"
      unreachableCount == total -> "extract_failed"
      else -> "all_failed"
    }
    val chosenName = chosenResult?.server?.name ?: orderedServers.first().name
    val chosenTtfb = chosenResult?.ttfbMs?.takeIf { it >= 0L }?.let { "${it}ms" } ?: "n/a"
    AppDiagnosticsLogger.log(
      "SPEED",
      "[SPEED] summary chosen=$chosenName ttfb=$chosenTtfb passed=$passedCount/$probedCount skipped=$unreachableCount reason=$reason"
    )

    withContext(Dispatchers.Main) {
      onStateUpdate(finalState)
      if (userPickedServer == null && passedCount == 0) {
        onAllFailed()
      }
    }
  }
}
