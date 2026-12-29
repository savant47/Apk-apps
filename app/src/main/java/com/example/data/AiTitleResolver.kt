package com.example.data

import android.content.Context
import com.example.AppRuntimeMemoryGuard
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Calls Cloudflare Worker `POST /resolve-title` (Workers AI) ONLY when the strict
 * matcher accepted nothing for a portal, or when two candidates are equally close.
 *
 * - Supplies a search term ONLY. StrictTitleMatcher still decides what is shown.
 * - Cached persistently on device keyed by `tmdbId + portal`, so a title is resolved once.
 * - Hard timeout of 3 seconds; on timeout/error falls back to plain title immediately.
 * - Logs `[AI_RESOLVE] portal=... title='...' resolved='...' cached=yes/no ms=...`.
 */
object AiTitleResolver {
  private const val WORKER_RESOLVE_URL = "https://assertv.savant47.workers.dev/resolve-title"
  private const val PREFS_NAME = "ai_title_resolver_cache"
  private const val HARD_TIMEOUT_MS = 3_000L
  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

  data class ResolveOutcome(
    val query: String,
    val confidence: Double,
    val cached: Boolean,
    val elapsedMs: Long
  )

  private val memoryCache = ConcurrentHashMap<String, ResolveOutcome>()

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(HARD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(HARD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .writeTimeout(HARD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(HARD_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .followRedirects(true)
      .build()
  }

  private fun cacheKey(tmdbId: Int, portal: StreamingPortal, fallbackTitle: String): String {
    return if (tmdbId > 0) {
      "${tmdbId}_${portal.id}"
    } else {
      "t_${StrictTitleMatcher.normalize(fallbackTitle)}_${portal.id}"
    }
  }

  private fun readDiskCache(key: String): ResolveOutcome? {
    val ctx = AppRuntimeMemoryGuard.appContext ?: return null
    val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val raw = prefs.getString(key, null) ?: return null
    return try {
      val obj = JSONObject(raw)
      val q = obj.optString("query", "").trim()
      val c = obj.optDouble("confidence", 0.0)
      if (q.isNotBlank()) ResolveOutcome(query = q, confidence = c, cached = true, elapsedMs = 0L) else null
    } catch (_: Throwable) {
      null
    }
  }

  private fun writeDiskCache(key: String, query: String, confidence: Double) {
    val ctx = AppRuntimeMemoryGuard.appContext ?: return
    val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val json = JSONObject()
      .put("query", query)
      .put("confidence", confidence)
      .toString()
    prefs.edit().putString(key, json).apply()
  }

  private fun logResolve(portal: StreamingPortal, title: String, resolved: String, cached: Boolean, elapsedMs: Long) {
    AppDiagnosticsLogger.log(
      "AI_RESOLVE",
      "[AI_RESOLVE] portal=${portal.id} title='$title' resolved='$resolved' cached=${if (cached) "yes" else "no"} ms=$elapsedMs"
    )
  }

  /**
   * Resolves what [portal] calls this work. Returns a search term only; caller MUST still
   * run StrictTitleMatcher on the results.
   */
  suspend fun resolve(
    title: String,
    year: String,
    tmdbId: Int,
    portal: StreamingPortal
  ): ResolveOutcome = withContext(Dispatchers.IO) {
    val cleanTitle = title.trim()
    if (cleanTitle.isBlank()) {
      return@withContext ResolveOutcome("", 0.0, cached = false, elapsedMs = 0L)
    }

    val key = cacheKey(tmdbId, portal, cleanTitle)
    memoryCache[key]?.let { hit ->
      val out = hit.copy(cached = true, elapsedMs = 0L)
      logResolve(portal, cleanTitle, out.query, cached = true, elapsedMs = 0L)
      return@withContext out
    }
    readDiskCache(key)?.let { hit ->
      memoryCache[key] = hit
      logResolve(portal, cleanTitle, hit.query, cached = true, elapsedMs = 0L)
      return@withContext hit
    }

    val startMs = System.currentTimeMillis()
    val resolvedPair = try {
      withTimeoutOrNull(HARD_TIMEOUT_MS) {
        val payload = JSONObject()
          .put("title", cleanTitle)
          .put("year", year.trim())
          .put("tmdbId", tmdbId)
          .put("portal", portal.id)
          .toString()
        val req = Request.Builder()
          .url(WORKER_RESOLVE_URL)
          .post(payload.toRequestBody(JSON_MEDIA_TYPE))
          .header("Accept", "application/json")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@withTimeoutOrNull null
          val body = resp.body?.string().orEmpty()
          if (body.isBlank()) return@withTimeoutOrNull null
          val obj = JSONObject(body)
          val q = obj.optString("query", "").trim()
          val conf = obj.optDouble("confidence", 0.0).coerceIn(0.0, 1.0)
          if (q.isNotBlank()) q to conf else null
        }
      }
    } catch (_: Throwable) {
      null
    }
    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)

    if (resolvedPair != null && resolvedPair.first.isNotBlank()) {
      val candidate = resolvedPair.first.trim()
      val isEcho = candidate.equals(cleanTitle, ignoreCase = true) ||
        (StrictTitleMatcher.normalize(candidate).isNotBlank() &&
          StrictTitleMatcher.normalize(candidate) == StrictTitleMatcher.normalize(cleanTitle))
      if (!isEcho) {
        val out = ResolveOutcome(
          query = candidate,
          confidence = resolvedPair.second,
          cached = false,
          elapsedMs = elapsedMs
        )
        memoryCache[key] = out
        writeDiskCache(key, out.query, out.confidence)
        logResolve(portal, cleanTitle, out.query, cached = false, elapsedMs = elapsedMs)
        return@withContext out
      }
    }

    // Echoed, empty, or failed response: log resolved=none and cache nothing.
    logResolve(portal, cleanTitle, "none", cached = false, elapsedMs = elapsedMs)
    ResolveOutcome(query = "", confidence = 0.0, cached = false, elapsedMs = elapsedMs)
  }
}
