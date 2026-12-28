package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.example.AppRuntimeMemoryGuard
import com.example.model.DirectStreamResolution
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.VideoQualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lightweight Cloudflare Worker client (OkHttp + org.json, zero extra dependencies)
 * providing cloud-first search, details, and stream extraction with automatic local fallback.
 *
 * Strictly API 24+ compatible (Android 7.0/7.1 1GB RAM TV boxes through modern TV & phones).
 */
object CloudScraperClient {

  const val DEFAULT_API_BASE = "https://assertv.savant47.workers.dev/api"

  @Volatile
  var apiBase: String = DEFAULT_API_BASE

  @Volatile
  var isEnabled: Boolean = true

  data class CloudExtractResult(
    val isDirect: Boolean = false,
    val format: String = "",
    val primaryUrl: String = "",
    val embedUrl: String = "",
    val refererUrl: String = "",
    val originUrl: String = "",
    val userAgent: String = "",
    val headers: Map<String, String> = emptyMap(),
    val qualities: List<VideoQualityOption> = emptyList()
  ) {
    fun toDirectStreamResolution(): DirectStreamResolution = DirectStreamResolution(
      primaryStreamUrl = if (isDirect && primaryUrl.isNotBlank()) primaryUrl else "",
      refererUrl = refererUrl.ifBlank { embedUrl },
      originUrl = originUrl,
      detectedQualities = qualities
    )
  }

  private val baseClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .followRedirects(true)
      .followSslRedirects(true)
      .retryOnConnectionFailure(true)
      .build()
  }

  // Search & Details: 8s call timeout
  private val searchDetailsClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .callTimeout(8, TimeUnit.SECONDS)
      .build()
  }

  // Extract: 10s call timeout
  private val extractClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(8, TimeUnit.SECONDS)
      .readTimeout(8, TimeUnit.SECONDS)
      .callTimeout(10, TimeUnit.SECONDS)
      .build()
  }

  fun updateApiBaseFromRemoteConfig(rawApiBase: String?) {
    val clean = rawApiBase?.trim()?.trimEnd('/').orEmpty()
    if (clean.startsWith("https://", ignoreCase = true) || clean.startsWith("http://", ignoreCase = true)) {
      apiBase = clean
    }
  }

  internal fun resolveDeviceProfileFromMetrics(
    sdkInt: Int,
    isLowRamDevice: Boolean,
    totalMemMB: Long
  ): String {
    if (sdkInt <= 25 || isLowRamDevice || (totalMemMB in 1..1536)) return "low_ram"
    return "high"
  }

  fun resolveDeviceProfile(context: Context? = AppRuntimeMemoryGuard.appContext): String {
    if (Build.VERSION.SDK_INT <= 25) return "low_ram"
    val am = context?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val isLowRam = am?.isLowRamDevice == true
    var totalMemMB = 0L
    if (am != null) {
      try {
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        totalMemMB = mi.totalMem / (1024L * 1024L)
      } catch (_: Throwable) {}
    }
    return resolveDeviceProfileFromMetrics(Build.VERSION.SDK_INT, isLowRam, totalMemMB)
  }

  fun portalToWorkerId(portal: StreamingPortal): String = when (portal) {
    StreamingPortal.TOP_CINEMA -> "topcinema"
    StreamingPortal.AKWAM -> "akwam"
    StreamingPortal.EGYBEST -> "egbest"
    StreamingPortal.WATCH_SERIES -> "watchseries"
    StreamingPortal.LAROZA -> "laroza"
    StreamingPortal.PORTAL_5 -> "arabseed"
  }

  private fun workerIdToPortal(id: String): StreamingPortal? = when (id.trim().lowercase(Locale.US)) {
    "topcinema", "top_cinema" -> StreamingPortal.TOP_CINEMA
    "akwam" -> StreamingPortal.AKWAM
    "egbest", "egybest" -> StreamingPortal.EGYBEST
    "watchseries", "watch_series" -> StreamingPortal.WATCH_SERIES
    "laroza" -> StreamingPortal.LAROZA
    "arabseed" -> StreamingPortal.PORTAL_5
    else -> null
  }

  private fun logBreadcrumb(endpoint: String, status: String, device: String, elapsedMs: Long, items: Int) {
    AppDiagnosticsLogger.log(
      "CloudWorker",
      "[CLOUD_WORKER] endpoint=$endpoint status=$status device=$device ms=$elapsedMs items=$items"
    )
  }

  private fun encode(value: String): String = try {
    URLEncoder.encode(value, "UTF-8")
  } catch (_: Exception) {
    value
  }

  suspend fun search(
    query: String,
    portals: List<String> = listOf("topcinema", "akwam", "arabseed"),
    context: Context? = AppRuntimeMemoryGuard.appContext
  ): Map<StreamingPortal, List<SearchResultItem>>? = withContext(Dispatchers.IO) {
    if (!isEnabled) return@withContext null
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext null
    val device = resolveDeviceProfile(context)
    val startMs = SystemClock.elapsedRealtime()
    val portalsParam = portals.joinToString(",")
    val url = "${apiBase.trimEnd('/')}/search?q=${encode(cleanQuery)}&portals=${encode(portalsParam)}"
    try {
      val req = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("X-Asser-Device", device)
        .build()
      searchDetailsClient.newCall(req).execute().use { resp ->
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        if (!resp.isSuccessful) {
          logBreadcrumb("search", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val body = resp.body?.string().orEmpty().trim()
        if (body.isBlank()) {
          logBreadcrumb("search", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val parsed = parseSearchResponse(body)
        val totalItems = parsed.values.sumOf { it.size }
        if (totalItems <= 0) {
          logBreadcrumb("search", "fallback", device, elapsed, 0)
          return@withContext null
        }
        logBreadcrumb("search", "ok", device, elapsed, totalItems)
        parsed
      }
    } catch (_: Throwable) {
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      logBreadcrumb("search", "fallback", device, elapsed, 0)
      null
    }
  }

  suspend fun details(
    portal: StreamingPortal,
    pageUrl: String,
    titleHint: String = "",
    selectedSeasonNumber: Int = 1,
    selectedEpisodeNumber: Int = 1,
    context: Context? = AppRuntimeMemoryGuard.appContext
  ): ScrapedSeriesStructure? = withContext(Dispatchers.IO) {
    if (!isEnabled) return@withContext null
    val cleanUrl = pageUrl.trim()
    if (!cleanUrl.startsWith("http", ignoreCase = true)) return@withContext null
    val device = resolveDeviceProfile(context)
    val startMs = SystemClock.elapsedRealtime()
    val portalId = portalToWorkerId(portal)
    val url = "${apiBase.trimEnd('/')}/details?portal=${encode(portalId)}&url=${encode(cleanUrl)}"
    try {
      val req = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("X-Asser-Device", device)
        .build()
      searchDetailsClient.newCall(req).execute().use { resp ->
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        if (!resp.isSuccessful) {
          logBreadcrumb("details", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val body = resp.body?.string().orEmpty().trim()
        if (body.isBlank()) {
          logBreadcrumb("details", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val parsed = parseDetailsResponse(
          body = body,
          portal = portal,
          titleHint = titleHint,
          selectedSeasonNumber = selectedSeasonNumber,
          selectedEpisodeNumber = selectedEpisodeNumber
        )
        val itemCount = (parsed?.seasons?.size ?: 0) + (parsed?.episodes?.size ?: 0) + (parsed?.watchServers?.size ?: 0)
        if (parsed == null || itemCount <= 0) {
          logBreadcrumb("details", "fallback", device, elapsed, 0)
          return@withContext null
        }
        logBreadcrumb("details", "ok", device, elapsed, itemCount)
        parsed
      }
    } catch (_: Throwable) {
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      logBreadcrumb("details", "fallback", device, elapsed, 0)
      null
    }
  }

  suspend fun extract(
    portal: StreamingPortal,
    targetUrl: String,
    context: Context? = AppRuntimeMemoryGuard.appContext
  ): CloudExtractResult? = withContext(Dispatchers.IO) {
    if (!isEnabled) return@withContext null
    val cleanUrl = targetUrl.trim()
    if (!cleanUrl.startsWith("http", ignoreCase = true)) return@withContext null
    val device = resolveDeviceProfile(context)
    val startMs = SystemClock.elapsedRealtime()
    val portalId = portalToWorkerId(portal)
    val url = "${apiBase.trimEnd('/')}/extract?portal=${encode(portalId)}&url=${encode(cleanUrl)}&device=${encode(device)}"
    try {
      val req = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("X-Asser-Device", device)
        .build()
      extractClient.newCall(req).execute().use { resp ->
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        if (!resp.isSuccessful) {
          logBreadcrumb("extract", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val body = resp.body?.string().orEmpty().trim()
        if (body.isBlank()) {
          logBreadcrumb("extract", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val parsed = parseExtractResponse(body, device)
        if (parsed == null || (parsed.primaryUrl.isBlank() && parsed.embedUrl.isBlank())) {
          logBreadcrumb("extract", "fallback", device, elapsed, 0)
          return@withContext null
        }
        val count = parsed.qualities.size.coerceAtLeast(1)
        logBreadcrumb("extract", "ok", device, elapsed, count)
        parsed
      }
    } catch (_: Throwable) {
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      logBreadcrumb("extract", "fallback", device, elapsed, 0)
      null
    }
  }

  internal fun parseSearchResponse(rawJson: String): Map<StreamingPortal, List<SearchResultItem>> {
    val grouped = linkedMapOf<StreamingPortal, MutableList<SearchResultItem>>()
    fun addItem(obj: JSONObject, fallbackPortal: StreamingPortal? = null) {
      val url = obj.optString("url").ifBlank { obj.optString("link") }.trim()
      val title = obj.optString("title").ifBlank { obj.optString("name") }.trim()
      if (url.isBlank() || title.isBlank()) return
      val portal = workerIdToPortal(obj.optString("portal")) ?: fallbackPortal ?: return
      val id = obj.optString("id").ifBlank { "${portal.id}_${url.hashCode()}" }
      val poster = obj.optString("posterUrl").ifBlank { obj.optString("poster").ifBlank { obj.optString("image") } }.trim()
      val type = obj.optString("type", "فيلم / مسلسل").trim().ifBlank { "فيلم / مسلسل" }
      val year = obj.optString("year").trim()
      val quality = obj.optString("quality", "1080p Web-DL").trim().ifBlank { "1080p Web-DL" }
      val desc = obj.optString("description").trim()
      val rating = obj.optString("rating").trim()
      grouped.getOrPut(portal) { mutableListOf() }.add(
        SearchResultItem(
          id = id,
          title = title,
          url = url,
          portal = portal,
          posterUrl = poster,
          type = type,
          year = year,
          quality = quality,
          description = desc,
          rating = rating
        )
      )
    }

    val trimmed = rawJson.trim()
    if (trimmed.startsWith("[")) {
      val arr = JSONArray(trimmed)
      for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let { addItem(it) }
      }
      return grouped
    }

    val root = JSONObject(trimmed)
    val portalsObj = root.optJSONObject("portals") ?: root.optJSONObject("results")
    if (portalsObj != null) {
      val keys = portalsObj.keys()
      while (keys.hasNext()) {
        val key = keys.next()
        val p = workerIdToPortal(key)
        val arr = portalsObj.optJSONArray(key) ?: continue
        for (i in 0 until arr.length()) {
          arr.optJSONObject(i)?.let { addItem(it, p) }
        }
      }
    }
    val resultsArr = root.optJSONArray("results") ?: root.optJSONArray("items") ?: root.optJSONArray("data")
    if (resultsArr != null) {
      for (i in 0 until resultsArr.length()) {
        resultsArr.optJSONObject(i)?.let { addItem(it) }
      }
    }
    return grouped
  }

  internal fun parseDetailsResponse(
    body: String,
    portal: StreamingPortal,
    titleHint: String,
    selectedSeasonNumber: Int,
    selectedEpisodeNumber: Int
  ): ScrapedSeriesStructure? {
    val root = JSONObject(body)
    val data = root.optJSONObject("data") ?: root
    val seasons = mutableListOf<ScrapedSeasonItem>()
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val watchServers = mutableListOf<ScrapedWatchServer>()

    data.optJSONArray("seasons")?.let { arr ->
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val num = o.optInt("seasonNumber", o.optInt("number", i + 1))
        val url = o.optString("url").trim()
        val title = o.optString("title", "الموسم $num").trim()
        if (url.isNotBlank()) seasons.add(ScrapedSeasonItem(num, title, url))
      }
    }

    data.optJSONArray("episodes")?.let { arr ->
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val epNum = o.optInt("episodeNumber", o.optInt("number", i + 1))
        val sNum = o.optInt("seasonNumber", selectedSeasonNumber.coerceAtLeast(1))
        val url = o.optString("url").trim()
        val title = o.optString("title", "الحلقة $epNum").trim()
        if (url.isNotBlank()) episodes.add(ScrapedEpisodeItem(epNum, title, url, sNum))
      }
    }

    data.optJSONArray("servers")?.let { arr ->
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val embedUrl = o.optString("embedUrl").ifBlank { o.optString("url") }.trim()
        val directUrl = o.optString("directStreamUrl").ifBlank { o.optString("directUrl") }.trim()
        if (embedUrl.isBlank() && directUrl.isBlank()) continue
        val name = o.optString("name", "سيرفر ${i + 1}").trim()
        val qLabel = o.optString("qualityLabel", o.optString("quality", "Auto HD")).trim()
        val targetForDirectFlag = embedUrl.ifBlank { directUrl }
        val rawIsDirect = o.optBoolean("isDirectEmbed", o.optBoolean("isDirect", false))
        val isDirect = rawIsDirect && ServerFailoverSelector.isProtectedDirectEmbed(portal.id, targetForDirectFlag)
        watchServers.add(
          ScrapedWatchServer(
            id = o.optString("id", "cloud_srv_${i + 1}"),
            name = name,
            embedUrl = embedUrl.ifBlank { directUrl },
            qualityLabel = qLabel,
            isDirectEmbed = isDirect,
            directStreamUrl = directUrl
          )
        )
      }
    }

    val isSeries = data.optBoolean("isSeries", seasons.isNotEmpty() || episodes.isNotEmpty())
    val seriesTitle = data.optString("title").ifBlank { data.optString("seriesTitle").ifBlank { titleHint } }.trim()
    val directStreamUrl = data.optString("directStreamUrl").trim()
    val bestCleanPlayerUrl = data.optString("bestCleanPlayerUrl").ifBlank { watchServers.firstOrNull()?.embedUrl.orEmpty() }
    val nextEp = episodes.firstOrNull { it.episodeNumber == selectedEpisodeNumber + 1 }

    return ScrapedSeriesStructure(
      isSeries = isSeries,
      seriesTitle = seriesTitle,
      currentSeason = if (isSeries) selectedSeasonNumber.coerceAtLeast(1) else 0,
      selectedSeasonNumber = if (isSeries) selectedSeasonNumber.coerceAtLeast(1) else 0,
      currentEpisodeNumber = if (isSeries) selectedEpisodeNumber.coerceAtLeast(1) else 0,
      seasons = seasons,
      episodes = episodes,
      nextEpisode = nextEp,
      watchServers = watchServers,
      bestCleanPlayerUrl = bestCleanPlayerUrl,
      directStreamUrl = directStreamUrl,
      directStreamReferer = data.optString("directStreamReferer").ifBlank { portal.homeUrl },
      directStreamOrigin = data.optString("directStreamOrigin")
    )
  }

  internal fun parseExtractResponse(body: String, deviceProfile: String): CloudExtractResult? {
    val root = JSONObject(body)
    val data = root.optJSONObject("data") ?: root
    val streamsArr = data.optJSONArray("streams") ?: root.optJSONArray("streams")

    val qualities = mutableListOf<VideoQualityOption>()
    var chosenStreamUrl = ""
    var chosenIsDirect = false
    var chosenFormat = ""
    var chosenEmbedUrl = ""
    val headersMap = linkedMapOf<String, String>()

    fun readHeaders(obj: JSONObject?) {
      if (obj == null) return
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val v = obj.optString(k).trim()
        if (v.isNotBlank()) headersMap[k] = v
      }
    }

    readHeaders(data.optJSONObject("headers"))

    if (streamsArr != null && streamsArr.length() > 0) {
      var bestDirectRank = Int.MIN_VALUE
      var firstEmbed = ""
      for (i in 0 until streamsArr.length()) {
        val s = streamsArr.optJSONObject(i) ?: continue
        val sUrl = s.optString("url").trim()
        if (sUrl.isBlank()) continue
        val isDirect = s.optBoolean("isDirect", false)
        val format = s.optString("format").trim().lowercase(Locale.US)
        val qLabel = s.optString("quality", s.optString("label", "Auto")).trim()
        val height = Regex("(\\d{3,4})").find(qLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
          ?: s.optInt("height", 0)

        if (isDirect) {
          qualities.add(
            VideoQualityOption(
              id = if (height > 0) height.toString() else "cloud_$i",
              label = if (qLabel.isNotBlank()) qLabel else if (height > 0) "${height}p" else "Direct",
              height = height,
              streamUrl = sUrl
            )
          )
          // For low_ram prefer 720p/480p; for high prefer highest available
          val rank = if (deviceProfile == "low_ram") {
            when {
              height in 680..760 -> 100
              height in 440..540 -> 90
              height in 320..420 -> 70
              height in 960..1120 -> 50
              else -> 10
            }
          } else {
            height.coerceAtLeast(1)
          }
          if (rank > bestDirectRank) {
            bestDirectRank = rank
            chosenStreamUrl = sUrl
            chosenIsDirect = true
            chosenFormat = format
            readHeaders(s.optJSONObject("headers"))
          }
        } else if (format == "embed" && firstEmbed.isBlank()) {
          firstEmbed = sUrl
          chosenFormat = format
          readHeaders(s.optJSONObject("headers"))
        } else if (chosenStreamUrl.isBlank() && firstEmbed.isBlank()) {
          firstEmbed = sUrl
          if (chosenFormat.isBlank()) chosenFormat = format
        }
      }
      chosenEmbedUrl = firstEmbed
    } else {
      val singleUrl = data.optString("url").ifBlank { data.optString("streamUrl") }.trim()
      val isDirect = data.optBoolean("isDirect", false)
      val format = data.optString("format").trim().lowercase(Locale.US)
      if (isDirect && singleUrl.isNotBlank()) {
        chosenStreamUrl = singleUrl
        chosenIsDirect = true
        chosenFormat = format
      } else if (format == "embed" && singleUrl.isNotBlank()) {
        chosenEmbedUrl = singleUrl
        chosenFormat = "embed"
      } else if (singleUrl.isNotBlank()) {
        chosenEmbedUrl = singleUrl
      }
    }

    val referer = headersMap["Referer"] ?: headersMap["referer"] ?: data.optString("referer")
    val origin = headersMap["Origin"] ?: headersMap["origin"] ?: data.optString("origin")
    val ua = headersMap["User-Agent"] ?: headersMap["user-agent"] ?: ""

    return CloudExtractResult(
      isDirect = chosenIsDirect,
      format = chosenFormat,
      primaryUrl = chosenStreamUrl,
      embedUrl = chosenEmbedUrl,
      refererUrl = referer,
      originUrl = origin,
      userAgent = ua,
      headers = headersMap,
      qualities = qualities.distinctBy { it.streamUrl }.sortedByDescending { it.height }
    )
  }
}
