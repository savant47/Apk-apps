package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TmdbWorkSummary(
  val tmdbId: Int,
  val mediaType: String, // "movie" or "tv"
  val title: String,
  val originalTitle: String = "",
  val year: String = "",
  val posterUrl: String = "",
  val backdropUrl: String = "",
  val rating: String = "",
  val voteAverage: Double = 0.0,
  val overview: String = ""
) {
  val isMovie: Boolean get() = mediaType == "movie"
  val typeBadgeAr: String get() = if (isMovie) "فيلم" else "مسلسل"
}

data class TmdbSeasonSummary(
  val seasonNumber: Int,
  val name: String,
  val episodeCount: Int,
  val airDate: String = ""
)

data class TmdbEpisode(
  val episodeNumber: Int,
  val seasonNumber: Int,
  val name: String,
  val overview: String = "",
  val airDate: String = "",
  val runtimeMinutes: Int = 0,
  val stillUrl: String = ""
)

data class TmdbWorkDetail(
  val tmdbId: Int,
  val mediaType: String, // "movie" or "tv"
  val title: String,
  val originalTitle: String = "",
  val year: String = "",
  val posterUrl: String = "",
  val backdropUrl: String = "",
  val rating: String = "",
  val genres: List<String> = emptyList(),
  val overview: String = "",
  val runtimeMinutes: Int = 0,
  val seasons: List<TmdbSeasonSummary> = emptyList()
) {
  val isMovie: Boolean get() = mediaType == "movie"
  val typeBadgeAr: String get() = if (isMovie) "فيلم" else "مسلسل"
}

/**
 * Lightweight TMDB client for card identity, search, work details, and seasons.
 * - Uses the existing project TMDB API key.
 * - Language: ar-SA with en-US fallback.
 * - Session in-memory cache + 24-hour disk cache under cacheDir/tmdb_catalog_cache.
 * - All network and disk operations execute on Dispatchers.IO.
 */
object TmdbCatalogClient {
  private const val TMDB_API_KEY = "829a43a98259bc44cae297489c7e3bba"
  private const val BASE_URL = "https://api.themoviedb.org/3"
  private const val POSTER_BASE = "https://image.tmdb.org/t/p/w342"
  private const val BACKDROP_BASE = "https://image.tmdb.org/t/p/w780"
  private const val STILL_BASE = "https://image.tmdb.org/t/p/w300"
  private const val DISK_TTL_MS = 24L * 60L * 60L * 1000L
  private const val MAX_MEMORY_ENTRIES = 64
  private const val CACHE_DIR_NAME = "tmdb_catalog_cache"

  private data class CachedEntry(
    val body: String,
    val savedAtMs: Long
  )

  private val memoryCache = ConcurrentHashMap<String, CachedEntry>()

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(12, TimeUnit.SECONDS)
      .followRedirects(true)
      .build()
  }

  private fun cacheKeyToFile(context: Context, key: String): File {
    val dir = File(context.cacheDir, CACHE_DIR_NAME)
    if (!dir.exists()) {
      runCatching { dir.mkdirs() }
    }
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(key.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
    return File(dir, "$digest.json")
  }

  private fun readFromMemoryOrDisk(context: Context, key: String): String? {
    val now = System.currentTimeMillis()
    val mem = memoryCache[key]
    if (mem != null && (now - mem.savedAtMs) < DISK_TTL_MS) {
      return mem.body
    }
    return try {
      val file = cacheKeyToFile(context, key)
      if (!file.exists()) return null
      val age = now - file.lastModified()
      if (age >= DISK_TTL_MS || file.length() == 0L) {
        runCatching { file.delete() }
        return null
      }
      val text = file.readText(Charsets.UTF_8)
      if (text.isNotBlank()) {
        putMemory(key, text, file.lastModified())
        text
      } else {
        null
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun putMemory(key: String, body: String, savedAtMs: Long) {
    if (memoryCache.size >= MAX_MEMORY_ENTRIES) {
      val oldestKey = memoryCache.entries.minByOrNull { it.value.savedAtMs }?.key
      if (oldestKey != null) {
        memoryCache.remove(oldestKey)
      }
    }
    memoryCache[key] = CachedEntry(body, savedAtMs)
  }

  private fun writeCache(context: Context, key: String, body: String) {
    val now = System.currentTimeMillis()
    putMemory(key, body, now)
    try {
      val file = cacheKeyToFile(context, key)
      file.writeText(body, Charsets.UTF_8)
    } catch (_: Throwable) {}
  }

  private suspend fun fetchJsonCached(
    context: Context,
    cacheKey: String,
    url: String
  ): JSONObject? = withContext(Dispatchers.IO) {
    readFromMemoryOrDisk(context, cacheKey)?.let { cached ->
      return@withContext runCatching { JSONObject(cached) }.getOrNull()
    }
    try {
      val request = Request.Builder()
        .url(url)
        .header("Accept", "application/json")
        .header("User-Agent", "AsserTV-Android")
        .build()
      httpClient.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext null
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) return@withContext null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext null
        writeCache(context, cacheKey, body)
        json
      }
    } catch (_: Throwable) {
      null
    }
  }

  private fun formatRating(voteAverage: Double): String {
    return if (voteAverage > 0.0) {
      String.format(Locale.US, "%.1f", voteAverage)
    } else {
      ""
    }
  }

  private fun extractYear(dateStr: String): String {
    val trimmed = dateStr.trim()
    return if (trimmed.length >= 4) trimmed.substring(0, 4) else ""
  }

  private fun buildImageUrl(base: String, path: String?): String {
    val clean = path?.trim().orEmpty()
    if (clean.isBlank() || clean == "null") return ""
    return if (clean.startsWith("http", ignoreCase = true)) clean else "$base$clean"
  }

  private fun parseSearchResults(json: JSONObject?): List<TmdbWorkSummary> {
    val results = json?.optJSONArray("results") ?: return emptyList()
    val items = ArrayList<TmdbWorkSummary>(results.length())
    val seenIds = HashSet<Int>()
    for (i in 0 until results.length()) {
      val obj = results.optJSONObject(i) ?: continue
      val mediaType = obj.optString("media_type", "").lowercase(Locale.US)
      if (mediaType != "movie" && mediaType != "tv") continue
      val id = obj.optInt("id", 0)
      if (id <= 0 || !seenIds.add(id)) continue

      val title = if (mediaType == "movie") {
        obj.optString("title", "").ifBlank { obj.optString("original_title", "") }
      } else {
        obj.optString("name", "").ifBlank { obj.optString("original_name", "") }
      }.trim()
      if (title.isBlank()) continue

      val originalTitle = if (mediaType == "movie") {
        obj.optString("original_title", title)
      } else {
        obj.optString("original_name", title)
      }.trim()

      val dateStr = if (mediaType == "movie") {
        obj.optString("release_date", "")
      } else {
        obj.optString("first_air_date", "")
      }
      val voteAverage = obj.optDouble("vote_average", 0.0)
      items.add(
        TmdbWorkSummary(
          tmdbId = id,
          mediaType = mediaType,
          title = title,
          originalTitle = originalTitle,
          year = extractYear(dateStr),
          posterUrl = buildImageUrl(POSTER_BASE, obj.optString("poster_path", "")),
          backdropUrl = buildImageUrl(BACKDROP_BASE, obj.optString("backdrop_path", "")),
          rating = formatRating(voteAverage),
          voteAverage = voteAverage,
          overview = obj.optString("overview", "").trim()
        )
      )
    }
    return items
  }

  /**
   * Queries TMDB /search/multi in ar-SA, falling back to en-US when empty or missing titles/overviews.
   * Deduplicates strictly by TMDB id.
   */
  suspend fun searchMulti(
    context: Context,
    query: String,
    mediaTypeFilter: String? = null
  ): List<TmdbWorkSummary> = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()
    val encoded = runCatching { URLEncoder.encode(cleanQuery, "UTF-8") }.getOrElse {
      cleanQuery.replace(" ", "%20")
    }
    val arUrl = "$BASE_URL/search/multi?api_key=$TMDB_API_KEY&language=ar-SA&include_adult=false&query=$encoded"
    val arJson = fetchJsonCached(context, "search_multi_ar_${cleanQuery.lowercase(Locale.US)}", arUrl)
    val arItems = parseSearchResults(arJson)

    val merged: List<TmdbWorkSummary> = if (arItems.isEmpty()) {
      val enUrl = "$BASE_URL/search/multi?api_key=$TMDB_API_KEY&language=en-US&include_adult=false&query=$encoded"
      val enJson = fetchJsonCached(context, "search_multi_en_${cleanQuery.lowercase(Locale.US)}", enUrl)
      parseSearchResults(enJson)
    } else if (arItems.any { it.overview.isBlank() || it.posterUrl.isBlank() }) {
      val enUrl = "$BASE_URL/search/multi?api_key=$TMDB_API_KEY&language=en-US&include_adult=false&query=$encoded"
      val enJson = fetchJsonCached(context, "search_multi_en_${cleanQuery.lowercase(Locale.US)}", enUrl)
      val enMap = parseSearchResults(enJson).associateBy { it.tmdbId }
      arItems.map { item ->
        val fallback = enMap[item.tmdbId]
        if (fallback == null) {
          item
        } else {
          item.copy(
            title = item.title.ifBlank { fallback.title },
            originalTitle = item.originalTitle.ifBlank { fallback.originalTitle },
            posterUrl = item.posterUrl.ifBlank { fallback.posterUrl },
            backdropUrl = item.backdropUrl.ifBlank { fallback.backdropUrl },
            overview = item.overview.ifBlank { fallback.overview },
            year = item.year.ifBlank { fallback.year }
          )
        }
      }
    } else {
      arItems
    }

    val normalizedFilter = mediaTypeFilter?.trim()?.lowercase(Locale.US)?.ifBlank { null }
    val filtered = when (normalizedFilter) {
      "movie" -> merged.filter { it.mediaType == "movie" }
      "tv", "series" -> merged.filter { it.mediaType == "tv" }
      else -> merged
    }
    // Strict deduplication by TMDB id
    val seen = HashSet<Int>()
    filtered.filter { seen.add(it.tmdbId) }
  }

  private fun parseGenres(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) {
      val name = arr.optJSONObject(i)?.optString("name", "")?.trim().orEmpty()
      if (name.isNotBlank()) out.add(name)
    }
    return out
  }

  private fun parseSeasons(arr: JSONArray?): List<TmdbSeasonSummary> {
    if (arr == null) return emptyList()
    val out = ArrayList<TmdbSeasonSummary>(arr.length())
    for (i in 0 until arr.length()) {
      val obj = arr.optJSONObject(i) ?: continue
      val number = obj.optInt("season_number", -1)
      if (number <= 0) continue // skip specials (season 0)
      val count = obj.optInt("episode_count", 0)
      val name = obj.optString("name", "").trim().ifBlank { "الموسم $number" }
      out.add(
        TmdbSeasonSummary(
          seasonNumber = number,
          name = name,
          episodeCount = count,
          airDate = obj.optString("air_date", "").trim()
        )
      )
    }
    return out.sortedBy { it.seasonNumber }
  }

  private val arabicTitleCache = ConcurrentHashMap<String, String>()

  /**
   * Fetches the Arabic title for a TMDB work from `/translations` (iso_639_1 == "ar"),
   * falling back to `/movie/{id}?language=ar-SA` or `/tv/{id}?language=ar-SA`.
   * Returns empty string when TMDB has no Arabic title (caller should fall back to original title).
   */
  suspend fun getArabicTitle(tmdbId: Int, mediaType: String? = null): String = withContext(Dispatchers.IO) {
    if (tmdbId <= 0) return@withContext ""
    val normalizedType = if (mediaType.equals("movie", ignoreCase = true)) "movie" else "tv"
    val cacheKey = "${normalizedType}_${tmdbId}_ar"
    arabicTitleCache[cacheKey]?.let { return@withContext it }

    val hasArabicScript = Regex("[\\u0600-\\u06FF]")
    val transUrl = "$BASE_URL/$normalizedType/$tmdbId/translations?api_key=$TMDB_API_KEY"
    val transJson = try {
      val req = Request.Builder().url(transUrl).header("Accept", "application/json").build()
      httpClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string()?.let { JSONObject(it) } else null
      }
    } catch (_: Throwable) {
      null
    }

    var arabicTitle = ""
    val translations = transJson?.optJSONArray("translations")
    if (translations != null) {
      for (i in 0 until translations.length()) {
        val tObj = translations.optJSONObject(i) ?: continue
        val iso = tObj.optString("iso_639_1", "")
        if (!iso.equals("ar", ignoreCase = true)) continue
        val data = tObj.optJSONObject("data") ?: continue
        val candidate = (if (normalizedType == "movie") data.optString("title", "") else data.optString("name", "")).trim()
        if (candidate.isNotBlank() && hasArabicScript.containsMatchIn(candidate)) {
          arabicTitle = candidate
          break
        }
      }
    }

    if (arabicTitle.isBlank()) {
      val detailUrl = "$BASE_URL/$normalizedType/$tmdbId?api_key=$TMDB_API_KEY&language=ar-SA"
      val detailJson = try {
        val req = Request.Builder().url(detailUrl).header("Accept", "application/json").build()
        httpClient.newCall(req).execute().use { resp ->
          if (resp.isSuccessful) resp.body?.string()?.let { JSONObject(it) } else null
        }
      } catch (_: Throwable) {
        null
      }
      val candidate = detailJson?.optString(if (normalizedType == "movie") "title" else "name", "")?.trim().orEmpty()
      if (candidate.isNotBlank() && hasArabicScript.containsMatchIn(candidate)) {
        arabicTitle = candidate
      }
    }

    arabicTitleCache[cacheKey] = arabicTitle
    arabicTitle
  }

  /**
   * Loads /movie/{id} or /tv/{id} in ar-SA with en-US fallback for missing fields.
   */
  suspend fun getWorkDetail(
    context: Context,
    tmdbId: Int,
    mediaType: String
  ): TmdbWorkDetail? = withContext(Dispatchers.IO) {
    if (tmdbId <= 0) return@withContext null
    val normalizedType = if (mediaType.equals("movie", ignoreCase = true)) "movie" else "tv"
    val arUrl = "$BASE_URL/$normalizedType/$tmdbId?api_key=$TMDB_API_KEY&language=ar-SA"
    val arJson = fetchJsonCached(context, "detail_${normalizedType}_${tmdbId}_ar", arUrl)

    val needEn = arJson == null ||
      arJson.optString("overview", "").isBlank() ||
      parseGenres(arJson.optJSONArray("genres")).isEmpty() ||
      arJson.optString("poster_path", "").isBlank() ||
      arJson.optString("backdrop_path", "").isBlank()

    val enJson = if (needEn) {
      val enUrl = "$BASE_URL/$normalizedType/$tmdbId?api_key=$TMDB_API_KEY&language=en-US"
      fetchJsonCached(context, "detail_${normalizedType}_${tmdbId}_en", enUrl)
    } else {
      null
    }

    val primary = arJson ?: enJson ?: return@withContext null
    val fallback = if (primary === arJson) enJson else null

    val titleKey = if (normalizedType == "movie") "title" else "name"
    val origTitleKey = if (normalizedType == "movie") "original_title" else "original_name"
    val dateKey = if (normalizedType == "movie") "release_date" else "first_air_date"

    val title = primary.optString(titleKey, "").trim()
      .ifBlank { fallback?.optString(titleKey, "")?.trim().orEmpty() }
      .ifBlank { primary.optString(origTitleKey, "").trim() }

    val originalTitle = primary.optString(origTitleKey, "").trim()
      .ifBlank { fallback?.optString(origTitleKey, "")?.trim().orEmpty() }
      .ifBlank { title }

    val overview = primary.optString("overview", "").trim()
      .ifBlank { fallback?.optString("overview", "")?.trim().orEmpty() }

    val genres = parseGenres(primary.optJSONArray("genres")).ifEmpty {
      parseGenres(fallback?.optJSONArray("genres"))
    }

    val posterPath = primary.optString("poster_path", "").takeIf { it.isNotBlank() && it != "null" }
      ?: fallback?.optString("poster_path", "")
    val backdropPath = primary.optString("backdrop_path", "").takeIf { it.isNotBlank() && it != "null" }
      ?: fallback?.optString("backdrop_path", "")

    val runtime = if (normalizedType == "movie") {
      primary.optInt("runtime", 0).takeIf { it > 0 } ?: fallback?.optInt("runtime", 0) ?: 0
    } else {
      val runArr = primary.optJSONArray("episode_run_time")
      if (runArr != null && runArr.length() > 0) runArr.optInt(0, 0) else 0
    }

    val voteAverage = primary.optDouble("vote_average", 0.0).takeIf { it > 0.0 }
      ?: fallback?.optDouble("vote_average", 0.0) ?: 0.0

    val dateStr = primary.optString(dateKey, "").ifBlank { fallback?.optString(dateKey, "").orEmpty() }
    val seasons = if (normalizedType == "tv") {
      parseSeasons(primary.optJSONArray("seasons")).ifEmpty {
        parseSeasons(fallback?.optJSONArray("seasons"))
      }
    } else {
      emptyList()
    }

    TmdbWorkDetail(
      tmdbId = tmdbId,
      mediaType = normalizedType,
      title = title,
      originalTitle = originalTitle,
      year = extractYear(dateStr),
      posterUrl = buildImageUrl(POSTER_BASE, posterPath),
      backdropUrl = buildImageUrl(BACKDROP_BASE, backdropPath),
      rating = formatRating(voteAverage),
      genres = genres,
      overview = overview,
      runtimeMinutes = runtime,
      seasons = seasons
    )
  }

  private fun parseEpisodes(json: JSONObject?, seasonNumber: Int): List<TmdbEpisode> {
    val arr = json?.optJSONArray("episodes") ?: return emptyList()
    val out = ArrayList<TmdbEpisode>(arr.length())
    for (i in 0 until arr.length()) {
      val obj = arr.optJSONObject(i) ?: continue
      val epNum = obj.optInt("episode_number", i + 1)
      out.add(
        TmdbEpisode(
          episodeNumber = epNum,
          seasonNumber = obj.optInt("season_number", seasonNumber),
          name = obj.optString("name", "").trim(),
          overview = obj.optString("overview", "").trim(),
          airDate = obj.optString("air_date", "").trim(),
          runtimeMinutes = obj.optInt("runtime", 0),
          stillUrl = buildImageUrl(STILL_BASE, obj.optString("still_path", ""))
        )
      )
    }
    return out.sortedBy { it.episodeNumber }
  }

  /**
   * Loads /tv/{id}/season/{n} in ar-SA with en-US fallback for missing episode names/overviews/stills.
   */
  suspend fun getSeasonEpisodes(
    context: Context,
    tmdbId: Int,
    seasonNumber: Int
  ): List<TmdbEpisode> = withContext(Dispatchers.IO) {
    if (tmdbId <= 0 || seasonNumber <= 0) return@withContext emptyList()
    val arUrl = "$BASE_URL/tv/$tmdbId/season/$seasonNumber?api_key=$TMDB_API_KEY&language=ar-SA"
    val arJson = fetchJsonCached(context, "season_${tmdbId}_${seasonNumber}_ar", arUrl)
    val arEps = parseEpisodes(arJson, seasonNumber)

    val needEn = arEps.isEmpty() || arEps.any { it.name.isBlank() || it.overview.isBlank() || it.stillUrl.isBlank() }
    if (!needEn) return@withContext arEps

    val enUrl = "$BASE_URL/tv/$tmdbId/season/$seasonNumber?api_key=$TMDB_API_KEY&language=en-US"
    val enJson = fetchJsonCached(context, "season_${tmdbId}_${seasonNumber}_en", enUrl)
    val enEps = parseEpisodes(enJson, seasonNumber)

    if (arEps.isEmpty()) return@withContext enEps
    val enMap = enEps.associateBy { it.episodeNumber }
    arEps.map { ep ->
      val fallback = enMap[ep.episodeNumber]
      if (fallback == null) {
        ep
      } else {
        ep.copy(
          name = ep.name.ifBlank { fallback.name }.ifBlank { "الحلقة ${ep.episodeNumber}" },
          overview = ep.overview.ifBlank { fallback.overview },
          airDate = ep.airDate.ifBlank { fallback.airDate },
          runtimeMinutes = if (ep.runtimeMinutes > 0) ep.runtimeMinutes else fallback.runtimeMinutes,
          stillUrl = ep.stillUrl.ifBlank { fallback.stillUrl }
        )
      }
    }
  }

  private fun parseFeedList(json: JSONObject?, forcedMediaType: String?): List<TmdbWorkSummary> {
    val results = json?.optJSONArray("results") ?: return emptyList()
    val out = ArrayList<TmdbWorkSummary>(results.length())
    val seenIds = HashSet<Int>()
    for (i in 0 until results.length()) {
      val obj = results.optJSONObject(i) ?: continue
      val mediaType = (forcedMediaType ?: obj.optString("media_type", "")).lowercase(Locale.US)
      if (mediaType != "movie" && mediaType != "tv") continue
      val id = obj.optInt("id", 0)
      if (id <= 0 || !seenIds.add(id)) continue
      val title = if (mediaType == "movie") {
        obj.optString("title", "").ifBlank { obj.optString("original_title", "") }
      } else {
        obj.optString("name", "").ifBlank { obj.optString("original_name", "") }
      }.trim()
      if (title.isBlank()) continue
      val originalTitle = if (mediaType == "movie") {
        obj.optString("original_title", title)
      } else {
        obj.optString("original_name", title)
      }.trim()
      val dateStr = if (mediaType == "movie") {
        obj.optString("release_date", "")
      } else {
        obj.optString("first_air_date", "")
      }
      val voteAverage = obj.optDouble("vote_average", 0.0)
      out.add(
        TmdbWorkSummary(
          tmdbId = id,
          mediaType = mediaType,
          title = title,
          originalTitle = originalTitle,
          year = extractYear(dateStr),
          posterUrl = buildImageUrl(POSTER_BASE, obj.optString("poster_path", "")),
          backdropUrl = buildImageUrl(BACKDROP_BASE, obj.optString("backdrop_path", "")),
          rating = formatRating(voteAverage),
          voteAverage = voteAverage,
          overview = obj.optString("overview", "").trim()
        )
      )
    }
    return out
  }

  private suspend fun fetchFeedCached(
    context: Context,
    cacheKeyPrefix: String,
    endpointPath: String,
    forcedMediaType: String?
  ): List<TmdbWorkSummary> = withContext(Dispatchers.IO) {
    val arUrl = "$BASE_URL$endpointPath?api_key=$TMDB_API_KEY&language=ar-SA&page=1"
    val arJson = fetchJsonCached(context, "${cacheKeyPrefix}_ar", arUrl)
    val arList = parseFeedList(arJson, forcedMediaType)
    if (arList.isNotEmpty() && arList.none { it.posterUrl.isBlank() || it.overview.isBlank() }) {
      return@withContext arList
    }
    val enUrl = "$BASE_URL$endpointPath?api_key=$TMDB_API_KEY&language=en-US&page=1"
    val enJson = fetchJsonCached(context, "${cacheKeyPrefix}_en", enUrl)
    val enList = parseFeedList(enJson, forcedMediaType)
    if (arList.isEmpty()) return@withContext enList
    val enMap = enList.associateBy { it.tmdbId }
    arList.map { item ->
      val fb = enMap[item.tmdbId] ?: return@map item
      item.copy(
        title = item.title.ifBlank { fb.title },
        originalTitle = item.originalTitle.ifBlank { fb.originalTitle },
        posterUrl = item.posterUrl.ifBlank { fb.posterUrl },
        backdropUrl = item.backdropUrl.ifBlank { fb.backdropUrl },
        overview = item.overview.ifBlank { fb.overview },
        year = item.year.ifBlank { fb.year }
      )
    }
  }

  suspend fun getTrendingAll(context: Context): List<TmdbWorkSummary> =
    fetchFeedCached(context, "feed_trending_all_day", "/trending/all/day", null)

  suspend fun getNowPlayingMovies(context: Context): List<TmdbWorkSummary> =
    fetchFeedCached(context, "feed_movie_now_playing", "/movie/now_playing", "movie")

  suspend fun getOnTheAirSeries(context: Context): List<TmdbWorkSummary> =
    fetchFeedCached(context, "feed_tv_on_the_air", "/tv/on_the_air", "tv")
}
