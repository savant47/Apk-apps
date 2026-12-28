package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class SiteFeatureFlags(
  val desktopViewport: Boolean = true,
  val networkMediaProbe: Boolean = true,
  val forcePhoneFullscreen: Boolean = false,
  val touchFix: Boolean = false,
  val iframeVideoFix: Boolean = true,
  val blockSiteFullscreen: Boolean = false,
  val hideServers: Boolean = false
)

/**
 * Per-site remote feature flags + global capture script toggle loaded from the existing
 * Cloudflare Worker /config endpoint. Cached on disk for 24 hours; safe defaults if missing.
 */
object RemoteSiteFlags {
  private const val CACHE_FILE = "remote_site_flags.json"
  private const val PREFS_NAME = "remote_site_flags_prefs"
  private const val KEY_LAST_FETCH_MS = "last_fetch_ms"
  private const val REFRESH_INTERVAL_MS = 24L * 60L * 60L * 1000L

  @Volatile
  private var captureScriptEnabled: Boolean = true

  private val siteFlagsMap = ConcurrentHashMap<String, SiteFeatureFlags>()
  private val refreshInFlight = AtomicBoolean(false)

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(3, TimeUnit.SECONDS)
      .readTimeout(4, TimeUnit.SECONDS)
      .callTimeout(6, TimeUnit.SECONDS)
      .build()
  }

  fun isCaptureScriptEnabled(): Boolean = captureScriptEnabled

  fun flagsForUrl(url: String): SiteFeatureFlags {
    if (url.isBlank()) return SiteFeatureFlags()
    val lower = url.lowercase(Locale.US)
    for ((hostToken, flags) in siteFlagsMap) {
      if (lower.contains(hostToken)) return flags
    }
    return SiteFeatureFlags()
  }

  private fun parseConfigJson(json: JSONObject) {
    if (json.has("captureScriptEnabled")) {
      captureScriptEnabled = json.optBoolean("captureScriptEnabled", true)
    }
    val sitesObj = json.optJSONObject("siteFlags") ?: return
    val nextMap = HashMap<String, SiteFeatureFlags>()
    val keys = sitesObj.keys()
    while (keys.hasNext()) {
      val host = keys.next().trim().lowercase(Locale.US)
      val o = sitesObj.optJSONObject(host) ?: continue
      nextMap[host] = SiteFeatureFlags(
        desktopViewport = o.optBoolean("desktopViewport", true),
        networkMediaProbe = o.optBoolean("networkMediaProbe", true),
        forcePhoneFullscreen = o.optBoolean("forcePhoneFullscreen", false),
        touchFix = o.optBoolean("touchFix", false),
        iframeVideoFix = o.optBoolean("iframeVideoFix", true),
        blockSiteFullscreen = o.optBoolean("blockSiteFullscreen", false),
        hideServers = o.optBoolean("hideServers", false)
      )
    }
    if (nextMap.isNotEmpty()) {
      siteFlagsMap.clear()
      siteFlagsMap.putAll(nextMap)
    }
  }

  fun hydrateFromDisk(context: Context) {
    try {
      val file = File(context.applicationContext.cacheDir, CACHE_FILE)
      if (!file.exists() || file.length() == 0L) return
      parseConfigJson(JSONObject(file.readText(Charsets.UTF_8)))
    } catch (_: Throwable) {}
  }

  suspend fun refreshIfNeeded(context: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
    val appCtx = context.applicationContext
    hydrateFromDisk(appCtx)
    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val lastMs = prefs.getLong(KEY_LAST_FETCH_MS, 0L)
    val now = System.currentTimeMillis()
    if (!force && lastMs > 0L && (now - lastMs) < REFRESH_INTERVAL_MS) {
      return@withContext false
    }
    if (!refreshInFlight.compareAndSet(false, true)) return@withContext false
    try {
      val req = Request.Builder()
        .url("${SearchAndSubtitlesService.REMOTE_WORKER_BASE_URL}/config")
        .header("Accept", "application/json")
        .header("User-Agent", "AsserTV-Android")
        .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext false
        val body = resp.body?.string().orEmpty().trim()
        if (body.isBlank()) return@withContext false
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext false
        parseConfigJson(json)
        runCatching {
          File(appCtx.cacheDir, CACHE_FILE).writeText(body, Charsets.UTF_8)
          prefs.edit().putLong(KEY_LAST_FETCH_MS, now).apply()
        }
        true
      }
    } catch (_: Throwable) {
      false
    } finally {
      refreshInFlight.set(false)
    }
  }
}
