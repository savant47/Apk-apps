package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Lightweight local store for bookmarked TMDB works and optional TMDB-id mappings
 * for existing Continue Watching history entries.
 * - Bounded to 100 bookmarks to keep memory & disk tiny on 1 GB RAM devices.
 * - All disk reads/writes execute off the main thread.
 */
object LocalLibraryStore {
  private const val PREFS_NAME = "asser_local_library_prefs"
  private const val KEY_BOOKMARKS = "saved_tmdb_works_json"
  private const val KEY_CW_TMDB_MAP = "cw_title_to_tmdb_json"
  private const val MAX_BOOKMARKS = 100

  private val _bookmarksFlow = MutableStateFlow<List<TmdbWorkSummary>>(emptyList())
  val bookmarksFlow: StateFlow<List<TmdbWorkSummary>> = _bookmarksFlow.asStateFlow()

  private val _tmdbMapFlow = MutableStateFlow<Map<String, Int>>(emptyMap())
  val tmdbMapFlow: StateFlow<Map<String, Int>> = _tmdbMapFlow.asStateFlow()

  @Volatile
  private var loaded = false

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  suspend fun ensureLoaded(context: Context) = withContext(Dispatchers.IO) {
    if (loaded) return@withContext
    val p = prefs(context)
    val rawBookmarks = p.getString(KEY_BOOKMARKS, "").orEmpty()
    val parsed = ArrayList<TmdbWorkSummary>()
    if (rawBookmarks.isNotBlank()) {
      runCatching {
        val arr = JSONArray(rawBookmarks)
        val seen = HashSet<Int>()
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val id = obj.optInt("tmdbId", 0)
          if (id <= 0 || !seen.add(id)) continue
          parsed.add(
            TmdbWorkSummary(
              tmdbId = id,
              mediaType = obj.optString("mediaType", "movie"),
              title = obj.optString("title", ""),
              originalTitle = obj.optString("originalTitle", ""),
              year = obj.optString("year", ""),
              posterUrl = obj.optString("posterUrl", ""),
              backdropUrl = obj.optString("backdropUrl", ""),
              rating = obj.optString("rating", ""),
              voteAverage = obj.optDouble("voteAverage", 0.0),
              overview = obj.optString("overview", "")
            )
          )
        }
      }
    }
    _bookmarksFlow.value = parsed

    val rawMap = p.getString(KEY_CW_TMDB_MAP, "").orEmpty()
    val mapOut = HashMap<String, Int>()
    if (rawMap.isNotBlank()) {
      runCatching {
        val obj = JSONObject(rawMap)
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val v = obj.optInt(k, 0)
          if (v > 0) mapOut[k] = v
        }
      }
    }
    _tmdbMapFlow.value = mapOut
    loaded = true
  }

  private fun serializeBookmarks(list: List<TmdbWorkSummary>): String {
    val arr = JSONArray()
    list.take(MAX_BOOKMARKS).forEach { w ->
      arr.put(
        JSONObject().apply {
          put("tmdbId", w.tmdbId)
          put("mediaType", w.mediaType)
          put("title", w.title)
          put("originalTitle", w.originalTitle)
          put("year", w.year)
          put("posterUrl", w.posterUrl)
          put("backdropUrl", w.backdropUrl)
          put("rating", w.rating)
          put("voteAverage", w.voteAverage)
          put("overview", w.overview)
        }
      )
    }
    return arr.toString()
  }

  fun isBookmarked(tmdbId: Int): Boolean {
    return tmdbId > 0 && _bookmarksFlow.value.any { it.tmdbId == tmdbId }
  }

  suspend fun toggleBookmark(context: Context, work: TmdbWorkSummary): Boolean = withContext(Dispatchers.IO) {
    ensureLoaded(context)
    if (work.tmdbId <= 0) return@withContext false
    val current = _bookmarksFlow.value.toMutableList()
    val idx = current.indexOfFirst { it.tmdbId == work.tmdbId }
    val nowSaved = if (idx >= 0) {
      current.removeAt(idx)
      false
    } else {
      current.add(0, work)
      true
    }
    val bounded = current.take(MAX_BOOKMARKS)
    _bookmarksFlow.value = bounded
    prefs(context).edit().putString(KEY_BOOKMARKS, serializeBookmarks(bounded)).apply()
    nowSaved
  }

  fun normalizeTitleKey(title: String): String {
    return title.trim().lowercase(Locale.US)
      .replace(Regex("""\bs\d+\s*e\d+\b"""), "")
      .replace(Regex("""\s+"""), " ")
      .trim()
  }

  suspend fun recordTmdbMapping(context: Context, title: String, tmdbId: Int) = withContext(Dispatchers.IO) {
    if (tmdbId <= 0 || title.isBlank()) return@withContext
    ensureLoaded(context)
    val key = normalizeTitleKey(title)
    if (key.isBlank()) return@withContext
    val updated = _tmdbMapFlow.value.toMutableMap()
    updated[key] = tmdbId
    _tmdbMapFlow.value = updated
    runCatching {
      val obj = JSONObject()
      updated.entries.take(200).forEach { (k, v) -> obj.put(k, v) }
      prefs(context).edit().putString(KEY_CW_TMDB_MAP, obj.toString()).apply()
    }
  }

  fun lookupTmdbId(title: String): Int {
    val key = normalizeTitleKey(title)
    if (key.isBlank()) return 0
    return _tmdbMapFlow.value[key] ?: 0
  }
}
