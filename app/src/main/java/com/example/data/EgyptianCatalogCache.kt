package com.example.data

import android.content.Context
import com.example.model.CatalogMediaItem
import com.example.model.SearchResultItem
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class EgyptianCatalogSnapshot(
  val movies: List<CatalogMediaItem>,
  val tvSeries: List<CatalogMediaItem>,
  val updatedAtMs: Long
)

/**
 * Lightweight local disk cache (8-hour TTL) and date/routing helpers for the
 * "Top 10 Egyptian Movies & TV Series Trending Now" TMDB shelves.
 * Compatible with minSdk 24 and designed for low-RAM Android TV devices.
 */
object EgyptianCatalogCache {
  private const val PREFS_NAME = "egyptian_tmdb_cache"
  private const val KEY_MOVIES_JSON = "top10_eg_movies_json"
  private const val KEY_TV_JSON = "top10_eg_tv_json"
  private const val KEY_UPDATED_AT_MS = "top10_eg_updated_at_ms"

  const val CACHE_TTL_MS = 8L * 60L * 60L * 1000L // 8 hours (within 6–12h target)

  private val arabicLetterRegex = Regex("[\\u0600-\\u06FF]")
  private val year4Regex = Regex("(19|20)\\d{2}")

  /**
   * Returns (minDateIso, todayDateIso) spanning the last [monthsBack] months in `yyyy-MM-dd` format.
   * Uses Calendar + SimpleDateFormat for full API 24 compatibility.
   */
  fun computeRecentDateRange(monthsBack: Int = 24, nowMs: Long = System.currentTimeMillis()): Pair<String, String> {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val cal = Calendar.getInstance(Locale.US)
    cal.timeInMillis = nowMs
    val today = fmt.format(cal.time)
    cal.add(Calendar.MONTH, -monthsBack.coerceAtLeast(1))
    val minDate = fmt.format(cal.time)
    return minDate to today
  }

  fun containsArabicScript(text: String): Boolean {
    return text.isNotBlank() && arabicLetterRegex.containsMatchIn(text)
  }

  fun loadFresh(context: Context, nowMs: Long = System.currentTimeMillis()): EgyptianCatalogSnapshot? {
    val snapshot = loadAny(context) ?: return null
    val age = nowMs - snapshot.updatedAtMs
    return if (age in 0L until CACHE_TTL_MS && (snapshot.movies.isNotEmpty() || snapshot.tvSeries.isNotEmpty())) {
      snapshot
    } else {
      null
    }
  }

  fun loadAny(context: Context): EgyptianCatalogSnapshot? {
    return try {
      val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val updatedAt = prefs.getLong(KEY_UPDATED_AT_MS, 0L)
      if (updatedAt <= 0L) return null
      val movies = deserializeList(prefs.getString(KEY_MOVIES_JSON, null))
      val tv = deserializeList(prefs.getString(KEY_TV_JSON, null))
      if (movies.isEmpty() && tv.isEmpty()) return null
      EgyptianCatalogSnapshot(
        movies = movies.take(10),
        tvSeries = tv.take(10),
        updatedAtMs = updatedAt
      )
    } catch (_: Throwable) {
      null
    }
  }

  fun save(
    context: Context,
    movies: List<CatalogMediaItem>,
    tvSeries: List<CatalogMediaItem>,
    updatedAtMs: Long = System.currentTimeMillis()
  ) {
    if (movies.isEmpty() && tvSeries.isEmpty()) return
    try {
      val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      prefs.edit()
        .putString(KEY_MOVIES_JSON, serializeList(movies.take(10)))
        .putString(KEY_TV_JSON, serializeList(tvSeries.take(10)))
        .putLong(KEY_UPDATED_AT_MS, updatedAtMs)
        .apply()
    } catch (_: Throwable) {
      // Never crash on cache write failure
    }
  }

  /**
   * Soft-boosts portal search results matching [targetYear] to the front while preserving
   * every other result in its original order so nothing is ever hidden.
   */
  fun boostResultsByYear(
    items: List<SearchResultItem>,
    targetYear: String
  ): List<SearchResultItem> {
    val cleanYear = targetYear.trim()
    if (items.size <= 1 || !cleanYear.matches(year4Regex)) return items
    val matching = mutableListOf<SearchResultItem>()
    val others = mutableListOf<SearchResultItem>()
    for (item in items) {
      val itemYear = item.year.trim()
      val matchesYear = itemYear == cleanYear || item.title.contains(cleanYear) || item.url.contains(cleanYear)
      if (matchesYear) matching.add(item) else others.add(item)
    }
    return if (matching.isEmpty()) items else (matching + others)
  }

  private fun serializeList(items: List<CatalogMediaItem>): String {
    val arr = JSONArray()
    for (item in items) {
      val obj = JSONObject()
      obj.put("id", item.id)
      obj.put("title", item.title)
      obj.put("searchTitle", item.searchTitle)
      obj.put("posterUrl", item.posterUrl)
      obj.put("backdropUrl", item.backdropUrl)
      obj.put("rating", item.rating)
      obj.put("year", item.year)
      obj.put("genre", item.genre)
      obj.put("overview", item.overview.take(280))
      obj.put("mediaType", item.mediaType)
      if (item.rank != null) obj.put("rank", item.rank)
      obj.put("tmdbId", item.tmdbId)
      arr.put(obj)
    }
    return arr.toString()
  }

  private fun deserializeList(rawJson: String?): List<CatalogMediaItem> {
    if (rawJson.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(rawJson)
      val out = mutableListOf<CatalogMediaItem>()
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val title = obj.optString("title", "").trim()
        val posterUrl = obj.optString("posterUrl", "").trim()
        if (title.isBlank() || posterUrl.isBlank()) continue
        val mediaType = obj.optString("mediaType", "movie").ifBlank { "movie" }
        val rank = if (obj.has("rank") && !obj.isNull("rank")) obj.optInt("rank", i + 1) else (i + 1)
        out.add(
          CatalogMediaItem(
            id = obj.optString("id", "eg_${mediaType}_${i + 1}"),
            title = title,
            searchTitle = obj.optString("searchTitle", title).ifBlank { title },
            posterUrl = posterUrl,
            backdropUrl = obj.optString("backdropUrl", posterUrl).ifBlank { posterUrl },
            rating = obj.optString("rating", ""),
            year = obj.optString("year", ""),
            genre = obj.optString("genre", if (mediaType == "movie") "فيلم مصري" else "مسلسل مصري"),
            overview = obj.optString("overview", ""),
            mediaType = mediaType,
            rank = rank,
            tmdbId = obj.optInt("tmdbId", 0)
          )
        )
      }
      out
    } catch (_: Throwable) {
      emptyList()
    }
  }
}
