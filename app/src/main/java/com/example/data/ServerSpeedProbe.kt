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
  PROBING,
  PASSED,
  FAILED
}

data class ServerProbeResult(
  val server: ScrapedWatchServer,
  val resolvedStreamUrl: String = "",
  val refererUrl: String = "",
  val originUrl: String = "",
  val detectedQualities: List<VideoQualityOption> = emptyList(),
  val status: ServerSpeedStatus = ServerSpeedStatus.PENDING,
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
  val results: List<ServerProbeResult> = emptyList(),
  val chosenServerId: String = "",
  val userPickedServerId: String = ""
)

object ServerSpeedProbe {
  const val PER_SERVER_TIMEOUT_MS = 2_500L
  const val TOTAL_TIMEOUT_MS = 6_000L
  const val MAX_CONCURRENT_PROBES = 3
  private const val SAMPLE_BYTES = 32 * 1024 // 32 KB

  private val probeClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .connectTimeout(PER_SERVER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(PER_SERVER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(PER_SERVER_TIMEOUT_MS, TimeUnit.MILLISECONDS)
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
            ServerSpeedStatus.PENDING -> 2
            ServerSpeedStatus.FAILED -> 3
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
   * Probes candidate servers in parallel (max 3 concurrent, 2.5s per server, 6s total cap).
   * Logs one `[SPEED]` line per server plus one summary line to AppDiagnosticsLogger.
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

    val total = servers.size
    val userId = userPickedServer?.id.orEmpty()
    val mutex = Mutex()
    val semaphore = Semaphore(MAX_CONCURRENT_PROBES)
    val resultsMap = LinkedHashMap<String, ServerProbeResult>(total)
    var completed = 0
    var fastestTriggered = false

    for (srv in servers) {
      resultsMap[srv.id] = ServerProbeResult(
        server = srv,
        status = ServerSpeedStatus.PENDING,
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

    withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
      coroutineScope {
        servers.map { srv ->
          async {
            semaphore.withPermit {
              mutex.withLock {
                val cur = resultsMap[srv.id] ?: return@withLock
                resultsMap[srv.id] = cur.copy(status = ServerSpeedStatus.PROBING)
              }
              emitState(isRunning = true, chosenId = userId)

              val probeStartNs = System.nanoTime()
              var resolvedUrl = ""
              var resolvedRef = ""
              var resolvedOrigin = ""
              var resolvedQuals = emptyList<VideoQualityOption>()
              var status = ServerSpeedStatus.FAILED
              var ttfbMs = -1L
              var read32KbMs = -1L
              var errorReason = ""

              try {
                val outcome = withTimeoutOrNull(PER_SERVER_TIMEOUT_MS) {
                  // Reuse already-resolved direct URL when it belongs to this server
                  if (srv.directStreamUrl.isNotBlank() && srv.directStreamUrl.startsWith("http", ignoreCase = true)) {
                    resolvedUrl = srv.directStreamUrl.trim()
                    resolvedRef = initialDirectReferer.ifBlank { srv.embedUrl }
                    resolvedOrigin = initialDirectOrigin.ifBlank { deriveOriginFromUrl(resolvedRef) }
                  } else if (
                    initialDirectUrl.isNotBlank() &&
                    (srv.embedUrl.equals(initialDirectUrl, ignoreCase = true) ||
                      srv.embedUrl.equals(initialDirectReferer, ignoreCase = true))
                  ) {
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

                  if (resolvedUrl.isBlank()) {
                    return@withTimeoutOrNull Result.failure<Pair<Long, Long>>(IllegalStateException("no_media_url"))
                  }
                  probeMediaUrl(resolvedUrl, resolvedRef, resolvedOrigin, userAgent)
                }

                if (outcome == null) {
                  errorReason = "timeout"
                  ttfbMs = ((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L)
                } else {
                  outcome.fold(
                    onSuccess = { (measuredTtfb, measuredRead) ->
                      status = ServerSpeedStatus.PASSED
                      ttfbMs = measuredTtfb
                      read32KbMs = measuredRead
                    },
                    onFailure = { err ->
                      errorReason = err.message?.take(48)?.ifBlank { err.javaClass.simpleName } ?: "error"
                      ttfbMs = ((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L)
                    }
                  )
                }
              } catch (ce: CancellationException) {
                throw ce
              } catch (t: Throwable) {
                errorReason = t.message?.take(48)?.ifBlank { t.javaClass.simpleName } ?: "error"
                ttfbMs = ((System.nanoTime() - probeStartNs) / 1_000_000L).coerceAtLeast(0L)
              }

              if (status == ServerSpeedStatus.PASSED) {
                AppDiagnosticsLogger.log(
                  "SPEED",
                  "[SPEED] server=${srv.name} status=PASS ttfb=${ttfbMs}ms read32k=${read32KbMs}ms"
                )
              } else {
                AppDiagnosticsLogger.log(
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
                ServerSpeedState(
                  visible = true,
                  isRunning = completed < total,
                  completedCount = completed,
                  totalCount = total,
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
    }

    // Finalize any servers that did not complete before the 6s total cap
    var finalState: ServerSpeedState
    var passedCount = 0
    var chosenResult: ServerProbeResult? = null
    mutex.withLock {
      val keys = resultsMap.keys.toList()
      for (k in keys) {
        val cur = resultsMap[k] ?: continue
        if (cur.status == ServerSpeedStatus.PENDING || cur.status == ServerSpeedStatus.PROBING) {
          resultsMap[k] = cur.copy(status = ServerSpeedStatus.FAILED, errorReason = "timeout")
          completed += 1
          AppDiagnosticsLogger.log(
            "SPEED",
            "[SPEED] server=${cur.server.name} status=FAIL ttfb=${TOTAL_TIMEOUT_MS}ms reason=total_cap"
          )
        }
      }
      val sorted = sortProbeResults(resultsMap.values.toList())
      passedCount = sorted.count { it.status == ServerSpeedStatus.PASSED }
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
        results = sorted,
        chosenServerId = chosenResult?.server?.id ?: userId,
        userPickedServerId = userId
      )
    }

    val reason = when {
      userPickedServer != null -> "user_choice"
      passedCount > 0 -> "auto_fastest"
      else -> "all_failed"
    }
    val chosenName = chosenResult?.server?.name ?: servers.first().name
    val chosenTtfb = chosenResult?.ttfbMs?.takeIf { it >= 0L }?.let { "${it}ms" } ?: "n/a"
    AppDiagnosticsLogger.log(
      "SPEED",
      "[SPEED] summary chosen=$chosenName ttfb=$chosenTtfb passed=$passedCount/$total reason=$reason"
    )

    withContext(Dispatchers.Main) {
      onStateUpdate(finalState)
      if (userPickedServer == null && passedCount == 0) {
        onAllFailed()
      }
    }
  }
}
