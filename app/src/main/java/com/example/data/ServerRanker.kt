package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.ScrapedWatchServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent per-host server reliability ranker and session demotion registry.
 *
 * - Stores successes, failures, lastFailureMs, and medianFirstFrameMs per host in SharedPreferences
 *   (and works purely in-memory for JVM unit tests when not initialized).
 * - Ranks servers across every portal:
 *   Tier 0: recently played hosts (successes > 0 and no more-recent failure)
 *   Tier 1: unknown hosts
 *   Tier 2: hosts that failed recently
 *   Inside each tier, orders by provider priority:
 *   voe, vidara, streamtape, vidmoly, playmogo, doodstream, updown, vidtube, myseed vids.php, byse.
 * - Demotes hosts for the current session on HTTP 410 (twice with fresh token), 403, or empty/unusable 200.
 */
object ServerRanker {

  private const val PREFS_NAME = "assertv_server_rank_prefs"
  private const val KEY_HOST_STATS = "host_stats_json"
  private const val RECENT_FAILURE_WINDOW_MS = 30L * 60_000L // 30 minutes
  private const val MAX_LATENCY_SAMPLES = 9

  const val AUTO_TIMEOUT_NORMAL_MS = 8_000L
  const val AUTO_TIMEOUT_LOW_RAM_MS = 10_000L

  val PROVIDER_PRIORITY_ORDER: List<String> = listOf(
    "voe",
    "vidara",
    "streamtape",
    "vidmoly",
    "playmogo",
    "doodstream",
    "updown",
    "vidtube",
    "myseed",
    "byse"
  )

  data class HostStats(
    val successes: Int = 0,
    val failures: Int = 0,
    val lastSuccessMs: Long = 0L,
    val lastFailureMs: Long = 0L,
    val latencySamplesMs: List<Long> = emptyList()
  ) {
    val medianFirstFrameMs: Long
      get() {
        if (latencySamplesMs.isEmpty()) return 0L
        val sorted = latencySamplesMs.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2L
      }
  }

  private val statsMap = ConcurrentHashMap<String, HostStats>()
  private val sessionDemotedHosts = ConcurrentHashMap.newKeySet<String>()
  @Volatile private var prefs: SharedPreferences? = null

  fun init(context: Context) {
    if (prefs != null) return
    val appCtx = context.applicationContext ?: context
    val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    prefs = sp
    loadFromPrefs(sp)
  }

  private fun loadFromPrefs(sp: SharedPreferences) {
    val raw = sp.getString(KEY_HOST_STATS, "").orEmpty()
    if (raw.isBlank()) return
    try {
      val root = JSONObject(raw)
      val keys = root.keys()
      while (keys.hasNext()) {
        val host = keys.next()
        val obj = root.optJSONObject(host) ?: continue
        val samplesArr = obj.optJSONArray("samples")
        val samples = mutableListOf<Long>()
        if (samplesArr != null) {
          for (i in 0 until samplesArr.length()) {
            val v = samplesArr.optLong(i, 0L)
            if (v > 0L) samples.add(v)
          }
        }
        statsMap[host] = HostStats(
          successes = obj.optInt("ok", 0),
          failures = obj.optInt("fail", 0),
          lastSuccessMs = obj.optLong("lastOk", 0L),
          lastFailureMs = obj.optLong("lastFail", 0L),
          latencySamplesMs = samples.takeLast(MAX_LATENCY_SAMPLES)
        )
      }
    } catch (_: Throwable) {
    }
  }

  private fun persistAsync() {
    val sp = prefs ?: return
    try {
      val root = JSONObject()
      for ((host, st) in statsMap) {
        val arr = JSONArray()
        st.latencySamplesMs.takeLast(MAX_LATENCY_SAMPLES).forEach { arr.put(it) }
        val obj = JSONObject()
          .put("ok", st.successes)
          .put("fail", st.failures)
          .put("lastOk", st.lastSuccessMs)
          .put("lastFail", st.lastFailureMs)
          .put("samples", arr)
        root.put(host, obj)
      }
      sp.edit().putString(KEY_HOST_STATS, root.toString()).apply()
    } catch (_: Throwable) {
    }
  }

  fun extractHost(url: String): String {
    val clean = url.trim()
    if (clean.isBlank()) return ""
    return try {
      URI(clean).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    } catch (_: Throwable) {
      clean.substringAfter("://", "")
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore(':')
        .lowercase(Locale.US)
        .removePrefix("www.")
    }
  }

  /**
   * Classifies any embed/direct URL into a canonical provider family name.
   */
  fun classifyProvider(url: String, fallbackName: String = ""): String {
    val lowerUrl = url.trim().lowercase(Locale.US)
    val host = extractHost(url)
    val combined = "$host $lowerUrl ${fallbackName.lowercase(Locale.US)}"
    return when {
      lowerUrl.contains("vids.php") || combined.contains("myseed") -> "myseed"
      combined.contains("voe.") || host.startsWith("voe") ||
        Regex("\\bvoe\\b").containsMatchIn(fallbackName.lowercase(Locale.US)) -> "voe"
      combined.contains("vidara") || combined.contains("vidavaca") || combined.contains("vidaara") -> "vidara"
      combined.contains("streamtape") || combined.contains("strtape") || combined.contains("tapewithadblock") -> "streamtape"
      combined.contains("vidmoly") -> "vidmoly"
      combined.contains("playmogo") -> "playmogo"
      combined.contains("dood") || combined.contains("d000d") || combined.contains("d0o0d") || combined.contains("ds2play") -> "doodstream"
      combined.contains("updown") -> "updown"
      combined.contains("vidtube") || combined.contains("videotube") || combined.contains("cdn-video.xyz") -> "vidtube"
      combined.contains("byse") -> "byse"
      combined.contains("uqload") -> "uqload"
      combined.contains("vidspeed") -> "vidspeed"
      combined.contains("mp4upload") -> "mp4upload"
      combined.contains("mixdrop") -> "mixdrop"
      host.isNotBlank() -> host.substringBefore('.')
      else -> "server"
    }
  }

  /**
   * Returns 0-based provider priority index (lower is better).
   */
  fun providerPriorityIndex(url: String, fallbackName: String = ""): Int {
    val provider = classifyProvider(url, fallbackName)
    val idx = PROVIDER_PRIORITY_ORDER.indexOf(provider)
    return if (idx >= 0) idx else PROVIDER_PRIORITY_ORDER.size
  }

  /**
   * Returns a clean server display label combining the classified provider name and server number.
   */
  fun formatProviderLabel(url: String, serverNumber: String, qualityLabel: String = ""): String {
    val provider = classifyProvider(url)
    val num = serverNumber.trim().ifBlank { "1" }
    val base = if (provider.isNotBlank() && provider != "server") "$provider $num" else "سيرفر $num"
    val q = qualityLabel.trim()
    return if (q.isNotBlank() && !q.equals("Auto HD", ignoreCase = true) && !q.equals("Auto", ignoreCase = true)) {
      "$base • $q"
    } else {
      base
    }
  }

  fun isMySeedVidsPhp(url: String): Boolean {
    val pathOnly = url.trim().lowercase(Locale.US).substringBefore('?').substringBefore('#')
    return pathOnly.endsWith("vids.php")
  }

  fun hostKey(url: String): String {
    val host = extractHost(url)
    if (host.isNotBlank()) return host
    return classifyProvider(url)
  }

  fun getStats(host: String): HostStats? = statsMap[host.trim().lowercase(Locale.US)]

  fun recordSuccess(
    url: String,
    firstFrameMs: Long = 0L,
    nowMs: Long = System.currentTimeMillis()
  ) {
    val host = hostKey(url)
    if (host.isBlank()) return
    statsMap.compute(host) { _, existing ->
      val prev = existing ?: HostStats()
      val nextSamples = if (firstFrameMs > 0L) {
        (prev.latencySamplesMs + firstFrameMs).takeLast(MAX_LATENCY_SAMPLES)
      } else {
        prev.latencySamplesMs
      }
      prev.copy(
        successes = prev.successes + 1,
        lastSuccessMs = nowMs,
        latencySamplesMs = nextSamples
      )
    }
    persistAsync()
    AppDiagnosticsLogger.log(
      "SERVER_PROBE",
      "[SERVER_PROBE] host=$host ms=${firstFrameMs.coerceAtLeast(0L)} result=ok"
    )
  }

  fun recordFailure(
    url: String,
    reason: String = "failed",
    httpStatus: Int = 0,
    nowMs: Long = System.currentTimeMillis()
  ) {
    val host = hostKey(url)
    if (host.isBlank()) return
    statsMap.compute(host) { _, existing ->
      val prev = existing ?: HostStats()
      prev.copy(
        failures = prev.failures + 1,
        lastFailureMs = nowMs
      )
    }
    persistAsync()
    AppDiagnosticsLogger.log(
      "SERVER_PROBE",
      "[SERVER_PROBE] host=$host ms=0 result=${if (httpStatus > 0) "http_$httpStatus" else reason}"
    )
  }

  /**
   * Demotes a host for the rest of the current session (no retry, no probe, no failover back).
   */
  fun demoteForSession(url: String, reason: String = "demoted", httpStatus: Int = 0) {
    val host = hostKey(url)
    if (host.isBlank()) return
    sessionDemotedHosts.add(host)
    recordFailure(url, reason = reason, httpStatus = httpStatus)
    AppDiagnosticsLogger.log(
      "SERVER_PROBE",
      "[SERVER_PROBE] host=$host ms=0 result=session_demoted_${reason}"
    )
  }

  fun isDemotedForSession(url: String): Boolean {
    val host = hostKey(url)
    return host.isNotBlank() && sessionDemotedHosts.contains(host)
  }

  /**
   * Tier:
   *  0 = recently played (successes > 0 and lastSuccess >= lastFailure)
   *  1 = unknown
   *  2 = failed recently (within RECENT_FAILURE_WINDOW_MS or lastFailure > lastSuccess)
   *  3 = demoted for this session
   */
  fun computeTierAndScore(
    url: String,
    fallbackName: String = "",
    nowMs: Long = System.currentTimeMillis()
  ): Pair<Int, Int> {
    val host = hostKey(url)
    val providerIdx = providerPriorityIndex(url, fallbackName)
    if (host.isNotBlank() && sessionDemotedHosts.contains(host)) {
      return 3 to (300 + providerIdx)
    }
    val st = statsMap[host]
    val tier = when {
      st == null || (st.successes == 0 && st.failures == 0) -> 1
      st.successes > 0 && st.lastSuccessMs >= st.lastFailureMs -> 0
      st.lastFailureMs > 0L && (nowMs - st.lastFailureMs) < RECENT_FAILURE_WINDOW_MS -> 2
      st.failures > st.successes -> 2
      else -> 1
    }
    val score = tier * 100 + providerIdx
    return tier to score
  }

  /**
   * Ranks a list of watch servers consistently for both auto-pick and Confirm Playback UI.
   * Logs `[SERVER_RANK] portal= host= score= order=`.
   */
  fun rankServers(
    portalId: String,
    servers: List<ScrapedWatchServer>,
    nowMs: Long = System.currentTimeMillis(),
    logResult: Boolean = true
  ): List<ScrapedWatchServer> {
    if (servers.isEmpty()) return emptyList()
    val indexed = servers.mapIndexed { idx, srv ->
      val host = hostKey(srv.embedUrl.ifBlank { srv.directStreamUrl })
      val (tier, score) = computeTierAndScore(
        url = srv.embedUrl.ifBlank { srv.directStreamUrl },
        fallbackName = srv.name,
        nowMs = nowMs
      )
      val medianMs = statsMap[host]?.medianFirstFrameMs ?: 0L
      RankedItem(srv = srv, originalIdx = idx, host = host, tier = tier, score = score, medianMs = medianMs)
    }
    val sorted = indexed.sortedWith(
      compareBy<RankedItem> { it.tier }
        .thenBy { it.score }
        .thenBy { if (it.tier == 0 && it.medianMs > 0L) it.medianMs else Long.MAX_VALUE }
        .thenBy { it.originalIdx }
    )
    if (logResult) {
      val top = sorted.first()
      val orderSummary = sorted.joinToString(",") { "${it.host}(${it.score})" }
      AppDiagnosticsLogger.log(
        "SERVER_RANK",
        "[SERVER_RANK] portal=${portalId.ifBlank { "-" }} host=${top.host} score=${top.score} order=$orderSummary"
      )
    }
    return sorted.map { it.srv }
  }

  /**
   * Parses numeric height from a quality label (e.g. `"720p"` -> 720, `"1080"` -> 1080).
   */
  fun parseQualityHeight(label: String): Int {
    return Regex("""(\d{3,4})""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
  }

  /**
   * Picks the best initial server index respecting preferred quality (`lowest` means Data Saver -> lowest quality)
   * among the top-tier healthy servers.
   */
  fun selectBestServerIndex(
    rankedServers: List<ScrapedWatchServer>,
    preferredQuality: String = "lowest"
  ): Int {
    if (rankedServers.isEmpty()) return -1
    val nonDemoted = rankedServers.withIndex().filterNot { (_, srv) ->
      isDemotedForSession(srv.embedUrl.ifBlank { srv.directStreamUrl })
    }
    if (nonDemoted.isEmpty()) return 0

    val wantLowest = preferredQuality.isBlank() ||
      preferredQuality.equals("lowest", ignoreCase = true) ||
      preferredQuality.equals("data_saver", ignoreCase = true)
    val wantedHeight = parseQualityHeight(preferredQuality)

    if (wantLowest) {
      // Among the top server's host/tier, prefer lowest data-qu when multiple qualities exist for the same host
      val firstHost = hostKey(nonDemoted.first().value.embedUrl.ifBlank { nonDemoted.first().value.directStreamUrl })
      val sameTopHost = nonDemoted.filter { (_, srv) ->
        hostKey(srv.embedUrl.ifBlank { srv.directStreamUrl }) == firstHost && parseQualityHeight(srv.qualityLabel) > 0
      }
      if (sameTopHost.size > 1) {
        return sameTopHost.minByOrNull { parseQualityHeight(it.value.qualityLabel) }?.index
          ?: nonDemoted.first().index
      }
      return nonDemoted.first().index
    }

    if (wantedHeight > 0) {
      val firstHost = hostKey(nonDemoted.first().value.embedUrl.ifBlank { nonDemoted.first().value.directStreamUrl })
      val sameTopHostExact = nonDemoted.firstOrNull { (_, srv) ->
        hostKey(srv.embedUrl.ifBlank { srv.directStreamUrl }) == firstHost &&
          parseQualityHeight(srv.qualityLabel) == wantedHeight
      }
      if (sameTopHostExact != null) return sameTopHostExact.index
    }

    return nonDemoted.first().index
  }

  /**
   * First-frame timeout budget: 8s normally, 10s on low-RAM devices and Android TV boxes.
   */
  fun firstFrameTimeoutMs(isLowRamOrTvBox: Boolean): Long =
    if (isLowRamOrTvBox) AUTO_TIMEOUT_LOW_RAM_MS else AUTO_TIMEOUT_NORMAL_MS

  /**
   * Pure test helper to reset all in-memory state.
   */
  fun clearForTests() {
    statsMap.clear()
    sessionDemotedHosts.clear()
  }

  private data class RankedItem(
    val srv: ScrapedWatchServer,
    val originalIdx: Int,
    val host: String,
    val tier: Int,
    val score: Int,
    val medianMs: Long
  )
}
