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
  NOT_PROBED
}

data class ServerProbeResult(
  val server: ScrapedWatchServer,
  val resolvedStreamUrl: String = "",
  val refererUrl: String = "",
  val originUrl: String = "",
  val detectedQualities: List<VideoQualityOption> = emptyList(),
  val status: ServerSpeedStatus = ServerSpeedStatus.NOT_PROBED,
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
            ServerSpeedStatus.EXTRACTING -> 3
            ServerSpeedStatus.NOT_PROBED -> 4
            ServerSpeedStatus.FAILED -> 5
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
   * Probes ONLY candidate servers that already have a resolved direct media URL.
   * Servers still needing extraction or cut off before entering the probe queue are marked
   * NOT_PROBED (reason=not_probed) and are NEVER reported as FAIL.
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

    // Classify servers: only those with an already-resolved direct media URL enter the probe queue.
    val probeTargets = mutableListOf<Triple<ScrapedWatchServer, String, Pair<String, String>>>()
    val skippedServers = mutableListOf<ScrapedWatchServer>()

    for (srv in servers) {
      val directFromSrv = srv.directStreamUrl.trim().takeIf { isDirectMediaUrl(it) }
      val matchesInitialDirect = initialDirectUrl.isNotBlank() &&
        isDirectMediaUrl(initialDirectUrl) &&
        (srv.embedUrl.equals(initialDirectUrl, ignoreCase = true) ||
          srv.embedUrl.equals(initialDirectReferer, ignoreCase = true))

      val resolvedDirect = directFromSrv ?: if (matchesInitialDirect) initialDirectUrl.trim() else null
      if (resolvedDirect != null) {
        val ref = initialDirectReferer.ifBlank { srv.embedUrl }
        val org = initialDirectOrigin.ifBlank { deriveOriginFromUrl(ref) }
        probeTargets.add(Triple(srv, resolvedDirect, ref to org))
        resultsMap[srv.id] = ServerProbeResult(
          server = srv,
          resolvedStreamUrl = resolvedDirect,
          refererUrl = ref,
          originUrl = org,
          detectedQualities = if (matchesInitialDirect) initialQualities else emptyList(),
          status = ServerSpeedStatus.PENDING,
          isUserChoice = userPickedServer != null && srv.id == userPickedServer.id
        )
      } else {
        skippedServers.add(srv)
        resultsMap[srv.id] = ServerProbeResult(
          server = srv,
          status = ServerSpeedStatus.NOT_PROBED,
          errorReason = "not_probed",
          isUserChoice = userPickedServer != null && srv.id == userPickedServer.id
        )
      }
    }

    val probeQueueSize = probeTargets.size

    suspend fun emitState(isRunning: Boolean, chosenId: String = "") {
      val snapshot = mutex.withLock {
        val sorted = sortProbeResults(resultsMap.values.toList())
        ServerSpeedState(
          visible = true,
          isRunning = isRunning,
          completedCount = completed,
          totalCount = probeQueueSize,
          results = sorted,
          chosenServerId = chosenId,
          userPickedServerId = userId
        )
      }
      withContext(Dispatchers.Main) {
        onStateUpdate(snapshot)
      }
    }

    emitState(isRunning = probeQueueSize > 0, chosenId = userId)

    // Probe only servers with resolved direct media URLs
    if (probeTargets.isNotEmpty()) {
      withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
        coroutineScope {
          probeTargets.map { (srv, resolvedUrl, refOrigin) ->
            val (resolvedRef, resolvedOrigin) = refOrigin
            async {
              semaphore.withPermit {
                mutex.withLock {
                  val cur = resultsMap[srv.id] ?: return@withLock
                  resultsMap[srv.id] = cur.copy(status = ServerSpeedStatus.PROBING)
                }
                emitState(isRunning = true, chosenId = userId)

                val probeStartNs = System.nanoTime()
                var status = ServerSpeedStatus.FAILED
                var ttfbMs = -1L
                var read32KbMs = -1L
                var errorReason = ""

                try {
                  val outcome = withTimeoutOrNull(PER_SERVER_TIMEOUT_MS) {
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
                    detectedQualities = prev?.detectedQualities.orEmpty(),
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
                    isRunning = completed < probeQueueSize,
                    completedCount = completed,
                    totalCount = probeQueueSize,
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
    }

    // Any server that never entered or finished the probe queue is NOT_PROBED, never FAIL.
    var finalState: ServerSpeedState
    var passedCount = 0
    var probedCount = 0
    var skippedCount = 0
    var chosenResult: ServerProbeResult? = null
    mutex.withLock {
      val keys = resultsMap.keys.toList()
      for (k in keys) {
        val cur = resultsMap[k] ?: continue
        if (cur.status == ServerSpeedStatus.PENDING || cur.status == ServerSpeedStatus.EXTRACTING) {
          resultsMap[k] = cur.copy(status = ServerSpeedStatus.NOT_PROBED, errorReason = "not_probed")
        } else if (cur.status == ServerSpeedStatus.PROBING) {
          // Was actively probing when total cap hit -> treat as not finished rather than fake HTTP error
          resultsMap[k] = cur.copy(status = ServerSpeedStatus.NOT_PROBED, errorReason = "not_probed")
        }
      }
      for (srv in skippedServers) {
        AppDiagnosticsLogger.log(
          "SPEED",
          "[SPEED] server=${srv.name} status=NOT_PROBED ttfb=0ms reason=not_probed"
        )
      }
      val sorted = sortProbeResults(resultsMap.values.toList())
      passedCount = sorted.count { it.status == ServerSpeedStatus.PASSED }
      val failedCount = sorted.count { it.status == ServerSpeedStatus.FAILED }
      probedCount = passedCount + failedCount
      skippedCount = sorted.count { it.status == ServerSpeedStatus.NOT_PROBED }
      chosenResult = if (userPickedServer != null) {
        sorted.firstOrNull { it.server.id == userPickedServer.id }
      } else {
        sorted.firstOrNull { it.status == ServerSpeedStatus.PASSED }
      }
      finalState = ServerSpeedState(
        visible = true,
        isRunning = false,
        completedCount = probedCount,
        totalCount = probeQueueSize,
        results = sorted,
        chosenServerId = chosenResult?.server?.id ?: userId,
        userPickedServerId = userId
      )
    }

    val reason = when {
      userPickedServer != null -> "user_choice"
      passedCount > 0 -> "auto_fastest"
      probedCount == 0 -> "no_direct_urls"
      else -> "all_failed"
    }
    val chosenName = chosenResult?.server?.name ?: servers.first().name
    val chosenTtfb = chosenResult?.ttfbMs?.takeIf { it >= 0L }?.let { "${it}ms" } ?: "n/a"
    AppDiagnosticsLogger.log(
      "SPEED",
      "[SPEED] summary chosen=$chosenName ttfb=$chosenTtfb passed=$passedCount/$probedCount skipped=$skippedCount reason=$reason"
    )

    withContext(Dispatchers.Main) {
      onStateUpdate(finalState)
      if (userPickedServer == null && passedCount == 0) {
        onAllFailed()
      }
    }
  }
}
