package com.example.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.example.model.CatalogMediaItem
import com.example.model.DirectStreamResolution
import com.example.model.ParsedSubtitleCue
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import com.example.model.SubtitleItem
import com.example.model.SubtitleSourceFilter
import com.example.model.VideoQualityOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionSpec
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class HomeCatalogBundle(
  val trending: List<CatalogMediaItem>,
  val top10Movies: List<CatalogMediaItem>,
  val top10TvSeries: List<CatalogMediaItem>,
  val top10EgyptianMovies: List<CatalogMediaItem> = emptyList(),
  val top10EgyptianTvSeries: List<CatalogMediaItem> = emptyList()
)

class SearchAndSubtitlesService {

  private val httpClient: OkHttpClient by lazy { buildSslTolerantHttpClient() }

  // Fast 8s hard-timeout client for HTML watch-page scraping & single-server stream extraction
  private val fastScraperClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(8, TimeUnit.SECONDS)
      .writeTimeout(5, TimeUnit.SECONDS)
      .callTimeout(8, TimeUnit.SECONDS)
      .build()
  }

  // Ultra-fast 5s hard-timeout client for lightweight catalog fetches
  private val fastManifestClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .callTimeout(5, TimeUnit.SECONDS)
      .build()
  }

  // Dedicated fast client for TopCinema search: connect 5s, read 8s, call 10s
  private val topCinemaSearchClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(8, TimeUnit.SECONDS)
      .callTimeout(10, TimeUnit.SECONDS)
      .build()
  }

  // Dedicated non-blocking client for startup remote config: connect 3s, read 3s, call 5s
  private val remoteConfigClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(3, TimeUnit.SECONDS)
      .readTimeout(3, TimeUnit.SECONDS)
      .callTimeout(5, TimeUnit.SECONDS)
      .build()
  }

  suspend fun fetchRemotePortalConfig(repository: TvPreferencesRepository): Boolean = withContext(Dispatchers.IO) {
    if (!remoteConfigFetchedThisSession.compareAndSet(false, true)) {
      return@withContext false
    }
    var outcome = repository.getCurrentRemoteConfigStatus()
    var appliedRemote = false
    try {
      val req = Request.Builder()
        .url("$REMOTE_WORKER_BASE_URL/config")
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "application/json")
        .build()
      remoteConfigClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) {
          val body = resp.body?.string().orEmpty().trim()
          if (body.isNotBlank()) {
            val json = JSONObject(body)
            val isOk = !json.has("ok") || json.optBoolean("ok", false)
            json.optString("apiBase").trim().takeIf { it.isNotBlank() }?.let { apiBase ->
              CloudScraperClient.updateApiBaseFromRemoteConfig(apiBase)
            }
            val portalsObj = json.opt("portals") as? JSONObject
            if (isOk && portalsObj != null && portalsObj.length() > 0) {
              val version = json.optString("version", "").trim()
              val updatedAt = json.optString("updatedAt", "").trim()
              outcome = repository.applyRemoteConfigIfChanged(
                version = version,
                updatedAt = updatedAt,
                portalsObj = portalsObj
              )
              appliedRemote = outcome.source == "remote"
            }
          }
        }
      }
    } catch (_: Throwable) {
      outcome = repository.getCurrentRemoteConfigStatus()
    }
    AppDiagnosticsLogger.updateRemoteConfigStatus(
      version = outcome.version,
      source = outcome.source,
      updatedAt = outcome.updatedAt
    )
    AppDiagnosticsLogger.log(
      "RemoteConfig",
      "[RemoteConfig] version=${outcome.version} source=${outcome.source} portals=${outcome.appliedCount}/${outcome.receivedCount}"
    )
    appliedRemote
  }

  // Dedicated short-timeout (1.2s connect, 1.5s read, 2s call, no retries) OkHttpClient for HLS master manifest probing;
  // on failure/timeout, ExoPlayer receives master.m3u8 immediately and parses variants directly.
  private val hlsManifestProbeClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(1200, TimeUnit.MILLISECONDS)
      .readTimeout(1500, TimeUnit.MILLISECONDS)
      .callTimeout(2000, TimeUnit.MILLISECONDS)
      .retryOnConnectionFailure(false)
      .build()
  }

  // Dedicated 10s timeout OkHttp client for Akwam (plain OkHttp + Jsoup, followRedirects = true, NO WebView)
  private val akwamHttpClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(10, TimeUnit.SECONDS)
      .writeTimeout(10, TimeUnit.SECONDS)
      .callTimeout(10, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  @Volatile
  private var cachedCatalogBundle: HomeCatalogBundle? = null
  @Volatile
  private var cachedCatalogTimestampMs: Long = 0L
  @Volatile
  private var cachedEgyptianMovies: List<CatalogMediaItem> = emptyList()
  @Volatile
  private var cachedEgyptianTvSeries: List<CatalogMediaItem> = emptyList()
  @Volatile
  private var cachedEgyptianTimestampMs: Long = 0L

  private fun normalizeHttpUrlForFetch(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return trimmed
    var hasUnsafeChar = false
    for (ch in trimmed) {
      if (ch.code > 0x7F || ch == ' ') {
        hasUnsafeChar = true
        break
      }
    }
    if (!hasUnsafeChar) return trimmed
    return try {
      val sb = StringBuilder(trimmed.length + 32)
      for (ch in trimmed) {
        when {
          ch == ' ' -> sb.append("%20")
          ch.code <= 0x7F -> sb.append(ch)
          else -> {
            val bytes = ch.toString().toByteArray(Charsets.UTF_8)
            for (b in bytes) {
              sb.append('%')
              sb.append(String.format(java.util.Locale.US, "%02X", b.toInt() and 0xFF))
            }
          }
        }
      }
      sb.toString()
    } catch (_: Exception) {
      trimmed
    }
  }

  private fun safeGetWebViewCookie(url: String): String {
    return try {
      val cm = android.webkit.CookieManager.getInstance()
      val direct = cm?.getCookie(url).orEmpty().trim()
      if (direct.isNotBlank()) direct else {
        val origin = extractOrigin(url, "")
        if (origin.isNotBlank()) cm?.getCookie("$origin/").orEmpty().trim() else ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  // Pre-compiled patterns for fast zero-allocation scraping loops
  private val episodeNumberRegex = Regex("(?:الحلق[ةه]|حلقة|\\bepisode|\\bep)[\\s\\-_]*([0-9]{1,4})(?=$|[^0-9])", RegexOption.IGNORE_CASE)
  private val iframeSrcPattern = Pattern.compile("<iframe[^>]+(?:src|data-src|data-lazy-src)=[\"'](https?:[^\"']+|//[^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
  private val whitespaceRegex = Regex("\\s+")

  // Stores any real subtitle tracks (.vtt / .srt) discovered directly inside the active watch server embed
  @Volatile
  private var cachedEmbedSubtitles: List<SubtitleItem> = emptyList()

  fun clearCachedEmbedSubtitles() {
    cachedEmbedSubtitles = emptyList()
  }

  private val desktopUserAgent =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val tmdbKey = "829a43a98259bc44cae297489c7e3bba"

  private val genreMap = mapOf(
    28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy",
    80 to "Crime", 99 to "Documentary", 18 to "Drama", 10751 to "Family",
    14 to "Fantasy", 36 to "History", 27 to "Horror", 9648 to "Mystery",
    10749 to "Romance", 878 to "Sci-Fi", 53 to "Thriller", 10752 to "War",
    10759 to "Action & Adventure", 10765 to "Sci-Fi & Fantasy"
  )

  // ============================================================================
  // 1. LIVE DAILY IMDb CHARTS & DAILY TRENDING (TRENDING NOW, TOP 10 MOVIES, TOP 10 TV)
  // ============================================================================

  /**
   * Single-pass, memory-safe Daily Catalog loader for Home Dashboard:
   * - Serves 30-minute in-memory cache immediately when available.
   * - Fetches lightweight TMDB JSON endpoints first (~15KB each, fast & low-RAM on 160MB Android 9 TV).
   * - Avoids downloading 4 multi-MB IMDb HTML pages simultaneously at cold start.
   */
  suspend fun fetchHomeCatalogBundle(
    forceRefresh: Boolean = false,
    context: Context? = null
  ): HomeCatalogBundle = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val existing = cachedCatalogBundle
    if (!forceRefresh && existing != null && (now - cachedCatalogTimestampMs) < 30L * 60_000L && existing.trending.isNotEmpty()) {
      return@withContext existing
    }

    val isLowRamSdk = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P

    val (imdbMovies, imdbTv) = if (isLowRamSdk && !forceRefresh) {
      // On 1GB RAM Android 9 TV sticks, skip heavy multi-MB IMDb HTML parsing on cold start
      // and use lightweight TMDB JSON API (~15KB) for instant, crash-free Home loading.
      emptyList<CatalogMediaItem>() to emptyList<CatalogMediaItem>()
    } else {
      coroutineScope {
        val m = async {
          withTimeoutOrNull(4500L) {
            scrapeImdbChart("https://www.imdb.com/chart/moviemeter/", "movie", 10, true)
          } ?: emptyList()
        }
        val t = async {
          withTimeoutOrNull(4500L) {
            scrapeImdbChart("https://www.imdb.com/chart/tvmeter/", "tv", 10, true)
          } ?: emptyList()
        }
        m.await() to t.await()
      }
    }

    // Build Top 10 Movies (fill from fast TMDB JSON if needed)
    val topMovies = mutableListOf<CatalogMediaItem>()
    val seenMovies = mutableSetOf<String>()
    for (item in imdbMovies) {
      if (seenMovies.add(item.title.lowercase())) topMovies.add(item.copy(rank = topMovies.size + 1))
    }
    if (topMovies.size < 10) {
      fetchTmdbList(
        "https://api.themoviedb.org/3/trending/movie/day?api_key=$tmdbKey&language=en-US",
        "movie",
        10
      ).forEach { item ->
        if (topMovies.size < 10 && seenMovies.add(item.title.lowercase())) {
          topMovies.add(item.copy(rank = topMovies.size + 1))
        }
      }
    }

    // Build Top 10 TV Series (fill from fast TMDB JSON if needed)
    val topTv = mutableListOf<CatalogMediaItem>()
    val seenTv = mutableSetOf<String>()
    for (item in imdbTv) {
      if (seenTv.add(item.title.lowercase())) topTv.add(item.copy(rank = topTv.size + 1))
    }
    if (topTv.size < 10) {
      fetchTmdbList(
        "https://api.themoviedb.org/3/trending/tv/day?api_key=$tmdbKey&language=en-US",
        "tv",
        10
      ).forEach { item ->
        if (topTv.size < 10 && seenTv.add(item.title.lowercase())) {
          topTv.add(item.copy(rank = topTv.size + 1))
        }
      }
    }

    // Build Trending interleave from already-fetched items + lightweight /trending/all/day
    val trending = mutableListOf<CatalogMediaItem>()
    val seenTrending = mutableSetOf<String>()
    val maxInterleave = minOf(8, maxOf(topTv.size, topMovies.size))
    for (i in 0 until maxInterleave) {
      if (i < topTv.size) {
        val tvItem = topTv[i].copy(rank = null)
        if (seenTrending.add(tvItem.title.lowercase())) trending.add(tvItem)
      }
      if (i < topMovies.size) {
        val movItem = topMovies[i].copy(rank = null)
        if (seenTrending.add(movItem.title.lowercase())) trending.add(movItem)
      }
    }
    if (trending.size < 12) {
      fetchTmdbMixedTrending(16).forEach { item ->
        if (trending.size < 16 && seenTrending.add(item.title.lowercase())) {
          trending.add(item)
        }
      }
    }

    val (egyptianMovies, egyptianTv) = fetchEgyptianTop10Catalog(
      forceRefresh = forceRefresh,
      context = context
    )

    val bundle = HomeCatalogBundle(
      trending = trending,
      top10Movies = topMovies,
      top10TvSeries = topTv,
      top10EgyptianMovies = egyptianMovies,
      top10EgyptianTvSeries = egyptianTv
    )
    if (trending.isNotEmpty() || topMovies.isNotEmpty() || topTv.isNotEmpty() || egyptianMovies.isNotEmpty() || egyptianTv.isNotEmpty()) {
      cachedCatalogBundle = bundle
      cachedCatalogTimestampMs = System.currentTimeMillis()
    }
    bundle
  }

  /**
   * Fetches "Top 10 Egyptian Movies & TV Series Trending Now" from TMDB with 8-hour local caching.
   * Gracefully returns empty lists if TMDB is unreachable so Home never crashes.
   */
  suspend fun fetchEgyptianTop10Catalog(
    forceRefresh: Boolean = false,
    context: Context? = null
  ): Pair<List<CatalogMediaItem>, List<CatalogMediaItem>> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val hasFreshMemory = (now - cachedEgyptianTimestampMs) in 0L until EgyptianCatalogCache.CACHE_TTL_MS &&
      (cachedEgyptianMovies.isNotEmpty() || cachedEgyptianTvSeries.isNotEmpty())
    if (!forceRefresh && hasFreshMemory) {
      return@withContext cachedEgyptianMovies to cachedEgyptianTvSeries
    }

    if (!forceRefresh && context != null) {
      val diskFresh = EgyptianCatalogCache.loadFresh(context, now)
      if (diskFresh != null) {
        cachedEgyptianMovies = diskFresh.movies
        cachedEgyptianTvSeries = diskFresh.tvSeries
        cachedEgyptianTimestampMs = diskFresh.updatedAtMs
        return@withContext diskFresh.movies to diskFresh.tvSeries
      }
    }

    val (minDate, todayDate) = EgyptianCatalogCache.computeRecentDateRange(monthsBack = 24, nowMs = now)
    val (fetchedMovies, fetchedTv) = coroutineScope {
      val moviesDef = async(Dispatchers.IO) {
        withTimeoutOrNull(5500L) {
          fetchEgyptianTmdbMovies(minDate = minDate, todayDate = todayDate, limit = 10)
        } ?: emptyList()
      }
      val tvDef = async(Dispatchers.IO) {
        withTimeoutOrNull(5500L) {
          fetchEgyptianTmdbTvSeries(minDate = minDate, todayDate = todayDate, limit = 10)
        } ?: emptyList()
      }
      moviesDef.await() to tvDef.await()
    }

    if (fetchedMovies.isNotEmpty() || fetchedTv.isNotEmpty()) {
      val resolvedMovies = fetchedMovies.take(10).mapIndexed { idx, item -> item.copy(rank = idx + 1) }
      val resolvedTv = fetchedTv.take(10).mapIndexed { idx, item -> item.copy(rank = idx + 1) }
      cachedEgyptianMovies = resolvedMovies
      cachedEgyptianTvSeries = resolvedTv
      cachedEgyptianTimestampMs = System.currentTimeMillis()
      if (context != null) {
        EgyptianCatalogCache.save(context, resolvedMovies, resolvedTv, cachedEgyptianTimestampMs)
      }
      AppDiagnosticsLogger.log(
        "Catalog",
        "[EGYPTIAN_TOP10] loaded movies=${resolvedMovies.size} tv=${resolvedTv.size} range=$minDate..$todayDate"
      )
      return@withContext resolvedMovies to resolvedTv
    }

    // Graceful offline fallback: serve any stale cached Egyptian lists rather than crashing
    val staleDisk = context?.let { EgyptianCatalogCache.loadAny(it) }
    val fallbackMovies = cachedEgyptianMovies.ifEmpty { staleDisk?.movies.orEmpty() }
    val fallbackTv = cachedEgyptianTvSeries.ifEmpty { staleDisk?.tvSeries.orEmpty() }
    fallbackMovies to fallbackTv
  }

  private fun fetchEgyptianTmdbMovies(
    minDate: String,
    todayDate: String,
    limit: Int
  ): List<CatalogMediaItem> {
    val url = "https://api.themoviedb.org/3/discover/movie" +
      "?api_key=$tmdbKey" +
      "&with_origin_country=EG" +
      "&language=ar-EG" +
      "&sort_by=popularity.desc" +
      "&include_adult=false" +
      "&primary_release_date.gte=$minDate" +
      "&primary_release_date.lte=$todayDate" +
      "&page=1"
    return fetchEgyptianTmdbDiscoverList(url, mediaType = "movie", limit = limit)
  }

  private fun fetchEgyptianTmdbTvSeries(
    minDate: String,
    todayDate: String,
    limit: Int
  ): List<CatalogMediaItem> {
    val firstAirUrl = "https://api.themoviedb.org/3/discover/tv" +
      "?api_key=$tmdbKey" +
      "&with_origin_country=EG" +
      "&language=ar-EG" +
      "&sort_by=popularity.desc" +
      "&include_adult=false" +
      "&first_air_date.gte=$minDate" +
      "&first_air_date.lte=$todayDate" +
      "&page=1"
    val results = fetchEgyptianTmdbDiscoverList(firstAirUrl, mediaType = "tv", limit = limit).toMutableList()
    if (results.size < limit) {
      val seenIds = results.map { it.tmdbId }.toHashSet()
      val recentAirUrl = "https://api.themoviedb.org/3/discover/tv" +
        "?api_key=$tmdbKey" +
        "&with_origin_country=EG" +
        "&language=ar-EG" +
        "&sort_by=popularity.desc" +
        "&include_adult=false" +
        "&air_date.gte=$minDate" +
        "&air_date.lte=$todayDate" +
        "&page=1"
      fetchEgyptianTmdbDiscoverList(recentAirUrl, mediaType = "tv", limit = limit).forEach { extra ->
        if (results.size < limit && seenIds.add(extra.tmdbId)) {
          results.add(extra.copy(rank = results.size + 1))
        }
      }
    }
    return results.take(limit)
  }

  private fun fetchEgyptianTmdbDiscoverList(
    apiUrl: String,
    mediaType: String,
    limit: Int
  ): List<CatalogMediaItem> {
    val out = mutableListOf<CatalogMediaItem>()
    val seenIds = HashSet<Int>()
    try {
      val request = Request.Builder().url(apiUrl).header("User-Agent", desktopUserAgent).build()
      fastManifestClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) return emptyList()
        val body = response.body?.string().orEmpty()
        if (body.isBlank()) return emptyList()
        val results = JSONObject(body).optJSONArray("results") ?: return emptyList()
        for (i in 0 until results.length()) {
          if (out.size >= limit) break
          val obj = results.optJSONObject(i) ?: continue
          val parsed = parseEgyptianTmdbCatalogItem(obj, mediaType, rank = out.size + 1) ?: continue
          if (seenIds.add(parsed.tmdbId)) {
            out.add(parsed)
          }
        }
      }
    } catch (_: Throwable) {
      // Gracefully skip if TMDB is temporarily unreachable
    }
    return out
  }

  private fun parseEgyptianTmdbCatalogItem(
    item: JSONObject,
    mediaType: String,
    rank: Int
  ): CatalogMediaItem? {
    val tmdbId = item.optInt("id", 0)
    if (tmdbId <= 0) return null

    val localizedTitle = if (mediaType == "movie") {
      item.optString("title", "").trim()
    } else {
      item.optString("name", "").trim()
    }
    val originalTitle = if (mediaType == "movie") {
      item.optString("original_title", "").trim()
    } else {
      item.optString("original_name", "").trim()
    }
    val displayTitle = localizedTitle.ifBlank { originalTitle }
    if (displayTitle.isBlank()) return null

    val posterPath = item.optString("poster_path", "").trim()
    if (posterPath.isBlank() || posterPath == "null") return null
    val backdropPath = item.optString("backdrop_path", "").trim()
    // Compact w342 poster sizing for low-RAM Android TV
    val posterUrl = "https://image.tmdb.org/t/p/w342$posterPath"
    val backdropUrl = if (backdropPath.isNotBlank() && backdropPath != "null") {
      "https://image.tmdb.org/t/p/w500$backdropPath"
    } else {
      posterUrl
    }

    val releaseDate = item.optString("release_date", item.optString("first_air_date", "")).trim()
    val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else ""
    val vote = item.optDouble("vote_average", 0.0)
    val rating = if (vote > 0.0) String.format(java.util.Locale.US, "%.1f", vote) else ""
    val overview = item.optString("overview", "").trim()

    val genreIds = item.optJSONArray("genre_ids")
    val genres = mutableListOf<String>()
    if (genreIds != null) {
      for (g in 0 until minOf(genreIds.length(), 2)) {
        val gName = genreMap[genreIds.optInt(g)]
        if (gName != null) genres.add(gName)
      }
    }
    val genreStr = if (genres.isNotEmpty()) {
      genres.joinToString(" • ")
    } else if (mediaType == "movie") {
      "فيلم مصري"
    } else {
      "مسلسل مصري"
    }

    return CatalogMediaItem(
      id = "eg_${mediaType}_$tmdbId",
      title = displayTitle,
      searchTitle = displayTitle,
      posterUrl = posterUrl,
      backdropUrl = backdropUrl,
      rating = rating,
      year = year,
      genre = genreStr,
      overview = overview,
      mediaType = mediaType,
      rank = rank,
      tmdbId = tmdbId
    )
  }

  private fun fetchTmdbList(apiUrl: String, mediaType: String, limit: Int): List<CatalogMediaItem> {
    val out = mutableListOf<CatalogMediaItem>()
    try {
      val request = Request.Builder().url(apiUrl).header("User-Agent", desktopUserAgent).build()
      fastManifestClient.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (body.isNotBlank()) {
          val results = JSONObject(body).optJSONArray("results")
          if (results != null) {
            for (i in 0 until results.length()) {
              if (out.size >= limit) break
              val item = results.optJSONObject(i) ?: continue
              val parsed = parseTmdbCatalogItem(item, mediaType, rank = out.size + 1)
              if (parsed != null) out.add(parsed)
            }
          }
        }
      }
    } catch (_: Throwable) {}
    return out
  }

  private fun fetchTmdbMixedTrending(limit: Int): List<CatalogMediaItem> {
    val out = mutableListOf<CatalogMediaItem>()
    try {
      val url = "https://api.themoviedb.org/3/trending/all/day?api_key=$tmdbKey&language=en-US"
      val request = Request.Builder().url(url).header("User-Agent", desktopUserAgent).build()
      fastManifestClient.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (body.isNotBlank()) {
          val results = JSONObject(body).optJSONArray("results")
          if (results != null) {
            for (i in 0 until results.length()) {
              if (out.size >= limit) break
              val item = results.optJSONObject(i) ?: continue
              val mediaType = item.optString("media_type", "tv")
              if (mediaType != "movie" && mediaType != "tv") continue
              val parsed = parseTmdbCatalogItem(item, mediaType, rank = null)
              if (parsed != null) out.add(parsed)
            }
          }
        }
      }
    } catch (_: Throwable) {}
    return out
  }

  suspend fun fetchTrendingCatalog(): List<CatalogMediaItem> = fetchHomeCatalogBundle().trending

  suspend fun fetchTop10Movies(): List<CatalogMediaItem> = fetchHomeCatalogBundle().top10Movies

  suspend fun fetchTop10TvSeries(): List<CatalogMediaItem> = fetchHomeCatalogBundle().top10TvSeries

  private fun scrapeImdbChart(
    chartUrl: String,
    mediaType: String,
    maxItems: Int,
    assignRank: Boolean
  ): List<CatalogMediaItem> {
    val results = mutableListOf<CatalogMediaItem>()
    try {
      val req = Request.Builder()
        .url(chartUrl)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "en-US,en;q=0.9")
        .build()
      val html = fastManifestClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
      }
      if (html.isBlank()) return emptyList()

      // Parse IMDb __NEXT_DATA__ JSON embedded in chart page
      val nextDataMatcher = Pattern.compile(
        "<script[^>]*id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>",
        Pattern.DOTALL or Pattern.CASE_INSENSITIVE
      ).matcher(html)

      if (nextDataMatcher.find()) {
        val jsonStr = nextDataMatcher.group(1)?.trim() ?: ""
        if (jsonStr.isNotBlank()) {
          val root = JSONObject(jsonStr)
          val edges = root
            .optJSONObject("props")
            ?.optJSONObject("pageProps")
            ?.optJSONObject("pageData")
            ?.optJSONObject("chartTitles")
            ?.optJSONArray("edges")

          if (edges != null) {
            for (i in 0 until edges.length()) {
              if (results.size >= maxItems) break
              val node = edges.getJSONObject(i).optJSONObject("node") ?: continue
              val imdbId = node.optString("id", "")
              val title = node.optJSONObject("titleText")?.optString("text", "")
                ?: node.optJSONObject("originalTitleText")?.optString("text", "")
                ?: ""
              if (title.isBlank() || title.equals("The Odyssey", ignoreCase = true)) continue

              // Only include released titles that have an actual IMDb user rating > 0
              val ratingObj = node.optJSONObject("ratingsSummary")
              val ratingVal = ratingObj?.optDouble("aggregateRating", 0.0) ?: 0.0
              val voteCount = ratingObj?.optInt("voteCount", 0) ?: 0
              if (ratingVal <= 0.0 || voteCount < 50) continue

              val rawPosterUrl = node.optJSONObject("primaryImage")?.optString("url", "") ?: ""
              if (rawPosterUrl.isBlank()) continue
              val posterUrl = if (rawPosterUrl.contains("._V1_.")) {
                rawPosterUrl.replace("._V1_.", "._V1_UX340_.")
              } else {
                rawPosterUrl
              }

              val releaseYear = node.optJSONObject("releaseYear")?.optInt("year", 0) ?: 0
              val yearStr = if (releaseYear > 1900) releaseYear.toString() else "2025"
              val ratingStr = String.format(java.util.Locale.US, "%.1f", ratingVal)

              val genresArr = node.optJSONObject("titleGenres")?.optJSONArray("genres")
              val genreNames = mutableListOf<String>()
              if (genresArr != null) {
                for (g in 0 until minOf(genresArr.length(), 2)) {
                  val gText = genresArr.optJSONObject(g)?.optJSONObject("genre")?.optString("text", "") ?: ""
                  if (gText.isNotBlank()) genreNames.add(gText)
                }
              }
              val genreStr = if (genreNames.isNotEmpty()) genreNames.joinToString(" • ") else if (mediaType == "movie") "Movie" else "TV Series"
              val plotText = node.optJSONObject("plot")?.optJSONObject("plotText")?.optString("plainText", "") ?: ""

              val rankNum = if (assignRank) results.size + 1 else null
              results.add(
                CatalogMediaItem(
                  id = "imdb_${imdbId.ifBlank { UUID.randomUUID().toString() }}",
                  title = cleanHtmlEntities(title),
                  searchTitle = cleanHtmlEntities(title),
                  posterUrl = posterUrl,
                  backdropUrl = posterUrl,
                  rating = ratingStr,
                  year = yearStr,
                  genre = genreStr,
                  overview = plotText,
                  mediaType = mediaType,
                  rank = rankNum
                )
              )
            }
          }
        }
      }
    } catch (_: Exception) {}
    return results
  }

  private fun parseTmdbCatalogItem(item: JSONObject, mediaType: String, rank: Int?): CatalogMediaItem? {
    val id = item.optInt("id", 0)
    if (id <= 0) return null
    val title = if (mediaType == "movie") {
      item.optString("title", item.optString("original_title", ""))
    } else {
      item.optString("name", item.optString("original_name", ""))
    }
    if (title.isBlank() || title.equals("The Odyssey", ignoreCase = true)) return null

    // Strictly filter out unreleased/unrated titles (e.g. 2026 trailers with 0 votes)
    val vote = item.optDouble("vote_average", 0.0)
    val voteCount = item.optInt("vote_count", 0)
    if (vote <= 0.0 || voteCount < 15) return null

    val posterPath = item.optString("poster_path", "")
    if (posterPath.isBlank() || posterPath == "null") return null
    val backdropPath = item.optString("backdrop_path", "")
    val posterUrl = "https://image.tmdb.org/t/p/w342$posterPath"
    val backdropUrl = if (backdropPath.isNotBlank() && backdropPath != "null") {
      "https://image.tmdb.org/t/p/w500$backdropPath"
    } else {
      posterUrl
    }

    val releaseDate = item.optString("release_date", item.optString("first_air_date", ""))
    val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else ""
    val rating = String.format(java.util.Locale.US, "%.1f", vote)
    val overview = item.optString("overview", "")

    val genreIds = item.optJSONArray("genre_ids")
    val genres = mutableListOf<String>()
    if (genreIds != null) {
      for (g in 0 until minOf(genreIds.length(), 2)) {
        val gName = genreMap[genreIds.optInt(g)]
        if (gName != null) genres.add(gName)
      }
    }
    val genreStr = if (genres.isNotEmpty()) genres.joinToString(" • ") else if (mediaType == "movie") "Movie" else "TV Series"

    return CatalogMediaItem(
      id = "${mediaType}_$id",
      title = title,
      searchTitle = title,
      posterUrl = posterUrl,
      backdropUrl = backdropUrl,
      rating = rating,
      year = year,
      genre = genreStr,
      overview = overview,
      mediaType = mediaType,
      rank = rank,
      tmdbId = id
    )
  }

  // ============================================================================
  // 2. MULTI-SOURCE SEARCH SCRAPER (TOP CINEMA, EGYBEST, AKWAM, LAROZA)
  // ============================================================================

  suspend fun searchSinglePortal(
    portal: StreamingPortal,
    query: String,
    mediaType: String? = null,
    targetSeason: Int = 0,
    targetEpisode: Int = 0,
    targetYear: String = ""
  ): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()
    val normalizedMediaType = mediaType?.trim()?.lowercase()?.ifBlank { null }
    ensureActive()
    when (portal) {
      StreamingPortal.TOP_CINEMA -> {
        try {
          val collectedItems = java.util.Collections.synchronizedList(mutableListOf<SearchResultItem>())
          val timedResult = withTimeoutOrNull(10_000L) {
            if (targetSeason > 0 && !normalizedMediaType.equals("movie", ignoreCase = true)) {
              val rawBaseNorm = cleanQuery.lowercase().replace(whitespaceRegex, " ").trim()
              val targetedQueries = ArabicSeasonSearchHelper.buildTargetedSeasonQueries(cleanQuery, targetSeason)
                .filter { it.lowercase().replace(whitespaceRegex, " ").trim() != rawBaseNorm }
                .distinctBy { it.lowercase().replace(whitespaceRegex, " ").trim() }
              val primaryCollected = java.util.Collections.synchronizedList(mutableListOf<SearchResultItem>())
              val targetedCollected = java.util.Collections.synchronizedList(mutableListOf<SearchResultItem>())
              coroutineScope {
                val primaryDef = async(Dispatchers.IO) {
                  val items = searchTopCinema(cleanQuery, normalizedMediaType)
                  primaryCollected.addAll(items)
                  collectedItems.addAll(items)
                  items
                }
                val targetedJobs = targetedQueries.map { tq ->
                  launch(Dispatchers.IO) {
                    try {
                      val items = searchTopCinema(tq, normalizedMediaType)
                      targetedCollected.addAll(items)
                      collectedItems.addAll(items)
                    } catch (_: Exception) {
                    }
                  }
                }
                val primaryItems = primaryDef.await()
                val seasonWait = withTimeoutOrNull(5_000L) {
                  for (job in targetedJobs) {
                    job.join()
                  }
                }
                if (seasonWait == null) {
                  targetedJobs.forEach { it.cancel() }
                }
                val targetedItems = targetedCollected.toList()
                val mergedRaw = ArabicSeasonSearchHelper.mergeRankAndDedupe(
                  primaryItems = primaryItems,
                  targetedItems = targetedItems,
                  targetSeason = targetSeason,
                  targetEpisode = targetEpisode
                )
                val merged = StrictTitleMatcher.filterAndLog(
                  portalId = portal.id,
                  query = cleanQuery,
                  queryYear = targetYear,
                  items = mergedRaw
                )
                val rawFetchCount = primaryItems.size + targetedItems.size
                AppDiagnosticsLogger.log(
                  "SEARCH_COUNT",
                  "[SEARCH_COUNT] portal=topcinema query='$cleanQuery' raw=$rawFetchCount matched=${merged.size}"
                )
                AppDiagnosticsLogger.log(
                  "Search",
                  "[TOP_CINEMA_SEASON_BOOST] query='$cleanQuery' S${targetSeason}E${targetEpisode} targeted=${targetedQueries.size} primary=${primaryItems.size} extra=${targetedItems.size} merged=${merged.size} rawMerged=${mergedRaw.size} top='${merged.firstOrNull()?.title ?: "none"}'"
                )
                TopCinemaSearchHelper.groupBySeries(merged)
              }
            } else {
              val rawItems = searchTopCinema(cleanQuery, normalizedMediaType)
              collectedItems.addAll(rawItems)
              val matched = StrictTitleMatcher.filterAndLog(
                portalId = portal.id,
                query = cleanQuery,
                queryYear = targetYear,
                items = rawItems
              )
              AppDiagnosticsLogger.log(
                "SEARCH_COUNT",
                "[SEARCH_COUNT] portal=topcinema query='$cleanQuery' raw=${rawItems.size} matched=${matched.size}"
              )
              TopCinemaSearchHelper.groupBySeries(matched)
            }
          }
          if (timedResult == null) {
            AppDiagnosticsLogger.log(
              "PORTAL_TIMEOUT",
              "[PORTAL_TIMEOUT] portal=topcinema timeoutMs=10000 query='$cleanQuery' partial=${collectedItems.size}",
              isError = true
            )
            val fallbackMatched = StrictTitleMatcher.filterAndLog(
              portalId = portal.id,
              query = cleanQuery,
              queryYear = targetYear,
              items = collectedItems.toList()
            )
            TopCinemaSearchHelper.groupBySeries(fallbackMatched)
          } else {
            timedResult
          }
        } catch (e: Exception) {
          AppDiagnosticsLogger.log(
            "TOPCINEMA_PARSE",
            "[TOPCINEMA_PARSE] branch_error=${e.javaClass.simpleName} msg=${e.message ?: "-"}",
            isError = true
          )
          emptyList()
        }
      }
      StreamingPortal.AKWAM -> {
        try {
          if (targetSeason > 0 && !normalizedMediaType.equals("movie", ignoreCase = true)) {
            val baseAkwamQuery = stripEpisodeAndSeasonSuffix(cleanQuery).ifBlank { cleanQuery }.trim()
            val seenQueryUrls = LinkedHashSet<String>()
            val baseUrlKey = "${akwamBaseUrl()}/search?q=${URLEncoder.encode(baseAkwamQuery, "UTF-8").lowercase()}"
            seenQueryUrls.add(baseUrlKey)
            val targetedQueries = ArabicSeasonSearchHelper.buildTargetedSeasonQueries(baseAkwamQuery, targetSeason)
              .filter { tq ->
                val urlKey = "${akwamBaseUrl()}/search?q=${URLEncoder.encode(tq.trim(), "UTF-8").lowercase()}"
                seenQueryUrls.add(urlKey)
              }
            coroutineScope {
              val primaryDef = async(Dispatchers.IO) {
                searchAkwam(baseAkwamQuery, normalizedMediaType, preserveSeasonKeywords = false) { !isActive }
              }
              val targetedDefs = targetedQueries.map { tq ->
                async(Dispatchers.IO) {
                  try {
                    searchAkwam(tq, normalizedMediaType, preserveSeasonKeywords = true) { !isActive }
                  } catch (_: Exception) { emptyList() }
                }
              }
              val primaryItems = primaryDef.await()
              val targetedItems = targetedDefs.flatMap { it.await() }
              val mergedRaw = ArabicSeasonSearchHelper.mergeRankAndDedupe(
                primaryItems = primaryItems,
                targetedItems = targetedItems,
                targetSeason = targetSeason,
                targetEpisode = targetEpisode
              )
              val merged = StrictTitleMatcher.filterAndLog(
                portalId = portal.id,
                query = baseAkwamQuery,
                queryYear = targetYear,
                items = mergedRaw
              )
              AppDiagnosticsLogger.log(
                "Search",
                "[AKWAM_SEASON_BOOST] query='$cleanQuery' S${targetSeason}E${targetEpisode} targeted=${targetedQueries.size} primary=${primaryItems.size} extra=${targetedItems.size} merged=${merged.size} rawMerged=${mergedRaw.size} top='${merged.firstOrNull()?.title ?: "none"}'"
              )
              merged
            }
          } else {
            StrictTitleMatcher.filterAndLog(
              portalId = portal.id,
              query = cleanQuery,
              queryYear = targetYear,
              items = searchAkwam(cleanQuery, normalizedMediaType) { !isActive }
            )
          }
        } catch (_: Exception) { emptyList() }
      }
      StreamingPortal.EGYBEST -> {
        try {
          StrictTitleMatcher.filterAndLog(
            portalId = portal.id,
            query = cleanQuery,
            queryYear = targetYear,
            items = EgyBestClient.search(cleanQuery)
          )
        } catch (_: Exception) { emptyList() }
      }
      StreamingPortal.ARABSEED -> {
        try {
          StrictTitleMatcher.filterAndLog(
            portalId = portal.id,
            query = cleanQuery,
            queryYear = targetYear,
            items = ArabSeedClient.search(cleanQuery)
          )
        } catch (_: Exception) { emptyList() }
      }
      StreamingPortal.LAROZA, StreamingPortal.PORTAL_5 -> emptyList()
    }
  }

  /**
   * Low-RAM sequential failover search: strictly searches Page 1 only without parallel season-boost
   * fan-out so 1GB RAM Android 7 TV boxes never spike memory during cross-portal failover.
   */
  suspend fun searchSinglePortalPageOneForFailover(
    portal: StreamingPortal,
    query: String,
    mediaType: String? = null
  ): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()
    val normalizedMediaType = mediaType?.trim()?.lowercase()?.ifBlank { null }
    ensureActive()
    val queryAttempts = SearchQueryHelper.buildExactThenStrippedQueries(cleanQuery)
    for ((attemptIdx, attemptQuery) in queryAttempts.withIndex()) {
      AppDiagnosticsLogger.log("SEARCH_QUERY", "[SEARCH_QUERY] portal=${portal.id} query=$attemptQuery attempt=${attemptIdx + 1}")
      val timedResult = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
        when (portal) {
          StreamingPortal.TOP_CINEMA -> {
            try { searchTopCinemaPage(attemptQuery, normalizedMediaType, page = 1).items } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.AKWAM -> {
            try { searchAkwamSinglePage(attemptQuery, normalizedMediaType, page = 1) { !isActive }.items } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.EGYBEST -> {
            try { EgyBestClient.search(attemptQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.ARABSEED -> {
            try { ArabSeedClient.search(attemptQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.LAROZA, StreamingPortal.PORTAL_5 -> emptyList()
        }
      }
      if (timedResult == null) {
        AppDiagnosticsLogger.log("PORTAL_TIMEOUT", "[PORTAL_TIMEOUT] portal=${portal.id} timeoutMs=12000 query=$attemptQuery", isError = true)
        return@withContext emptyList()
      }
      if (timedResult.isNotEmpty()) {
        return@withContext timedResult
      }
    }
    emptyList()
  }

  /**
   * Loads the next pagination page for TopCinema or Akwam in the "عرض الكل" (Show All) view.
   * Leaves English search input untouched.
   */
  suspend fun searchPortalNextPage(
    portal: StreamingPortal,
    query: String,
    page: Int,
    mediaType: String? = null,
    targetSeason: Int = 0,
    targetEpisode: Int = 0
  ): SearchPageResult = withContext(Dispatchers.IO) {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank() || page < 2) {
      return@withContext SearchPageResult(emptyList(), hasNextPage = false)
    }
    val normalizedMediaType = mediaType?.trim()?.lowercase()?.ifBlank { null }
    when (portal) {
      StreamingPortal.TOP_CINEMA -> {
        val pageRes = try {
          searchTopCinemaPage(cleanQuery, normalizedMediaType, page)
        } catch (_: Exception) {
          SearchPageResult(emptyList(), hasNextPage = false)
        }
        if (targetSeason > 0 && !normalizedMediaType.equals("movie", ignoreCase = true) && pageRes.items.isNotEmpty()) {
          pageRes.copy(
            items = ArabicSeasonSearchHelper.mergeRankAndDedupe(
              primaryItems = pageRes.items,
              targetedItems = emptyList(),
              targetSeason = targetSeason,
              targetEpisode = targetEpisode
            )
          )
        } else {
          pageRes
        }
      }
      StreamingPortal.AKWAM -> {
        val pageRes = try {
          searchAkwamSinglePage(cleanQuery, normalizedMediaType, page) { !isActive }
        } catch (_: Exception) {
          SearchPageResult(emptyList(), hasNextPage = false)
        }
        if (targetSeason > 0 && !normalizedMediaType.equals("movie", ignoreCase = true) && pageRes.items.isNotEmpty()) {
          pageRes.copy(
            items = ArabicSeasonSearchHelper.mergeRankAndDedupe(
              primaryItems = pageRes.items,
              targetedItems = emptyList(),
              targetSeason = targetSeason,
              targetEpisode = targetEpisode
            )
          )
        } else {
          pageRes
        }
      }
      else -> SearchPageResult(emptyList(), hasNextPage = false)
    }
  }

  private val tmdbRatingCache = java.util.concurrent.ConcurrentHashMap<String, String>()

  private suspend fun enrichRatingsFromTmdb(
    items: List<SearchResultItem>
  ): List<SearchResultItem> = withContext(Dispatchers.IO) {
    var lookups = 0
    items.map { item ->
      if (item.rating.isNotBlank()) return@map item
      val cleanTitle = formatStandardizedEpisodeInfo(
        seriesTitle = "",
        pageTitle = item.title,
        lastSearchQuery = "",
        watchPageUrl = item.url,
        embedUrl = "",
        serverName = "",
        isSeriesHint = false,
        selectedSeasonHint = 0,
        currentEpisodeHint = 0
      ).cleanTitle.trim()
      if (cleanTitle.length < 2) return@map item
      val cacheKey = "${cleanTitle.lowercase()}_${item.year}"
      val cached = tmdbRatingCache[cacheKey]
      if (cached != null) {
        return@map if (cached.isNotBlank()) item.copy(rating = cached) else item
      }
      if (lookups >= 12) return@map item
      lookups++
      val fetched = try {
        val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
        val url = "https://api.themoviedb.org/3/search/multi?api_key=$tmdbKey&query=$encoded&include_adult=false&language=en-US"
        val req = Request.Builder().url(url).header("User-Agent", desktopUserAgent).build()
        fastManifestClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          val arr = if (body.isNotBlank()) JSONObject(body).optJSONArray("results") else null
          var best = ""
          if (arr != null) {
            for (i in 0 until minOf(arr.length(), 4)) {
              val obj = arr.optJSONObject(i) ?: continue
              val mt = obj.optString("media_type")
              if (mt != "movie" && mt != "tv") continue
              val vote = obj.optDouble("vote_average", 0.0)
              val count = obj.optInt("vote_count", 0)
              if (vote > 0.0 && count >= 15) {
                best = String.format(java.util.Locale.US, "%.1f", vote)
                break
              }
            }
          }
          best
        }
      } catch (_: Exception) { "" }
      tmdbRatingCache[cacheKey] = fetched
      if (fetched.isNotBlank()) item.copy(rating = fetched) else item
    }
  }

  /**
   * Progressive Non-Blocking Search across all active portals in parallel on Dispatchers.IO.
   * Invokes [onPortalCompleted] immediately as each source finishes without waiting for slower sources.
   */
  suspend fun searchAllPortalsProgressive(
    query: String,
    mediaType: String? = null,
    targetSeason: Int = 0,
    targetEpisode: Int = 0,
    targetYear: String = "",
    targetTmdbId: Int = 0,
    preferArabicPortals: Boolean = false,
    onPortalCompleted: suspend (StreamingPortal, List<SearchResultItem>) -> Unit
  ): Map<StreamingPortal, List<SearchResultItem>> = coroutineScope {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) {
      return@coroutineScope emptyMap()
    }
    val normalizedMediaType = mediaType?.trim()?.lowercase()?.ifBlank { null }
    val activePortals = resolveSearchPortals(normalizedMediaType, preferArabicPortals = preferArabicPortals)
    if (preferArabicPortals || targetTmdbId > 0 || targetYear.isNotBlank()) {
      AppDiagnosticsLogger.log(
        "Search",
        "[ARABIC_PORTAL_ROUTE] query='$cleanQuery' mediaType=${normalizedMediaType ?: "all"} year=${targetYear.ifBlank { "-" }} tmdbId=$targetTmdbId portals=${activePortals.joinToString(",") { it.id }}"
      )
    }
    val resultStore = java.util.concurrent.ConcurrentHashMap<StreamingPortal, List<SearchResultItem>>()

    // Cloud-first search for Arabic portals (topcinema, akwam, arabseed) in parallel;
    // falls back seamlessly per portal to local scraper on timeout/failure/empty.
    val cloudEligible = activePortals.filter {
      it == StreamingPortal.TOP_CINEMA ||
        it == StreamingPortal.AKWAM ||
        it == StreamingPortal.ARABSEED ||
        it == StreamingPortal.PORTAL_5
    }
    // Fix 6: Akwam is queried with the Latin original title FIRST;
    // only if the Latin query returns zero matched results do we fall back to the TMDB Arabic title.
    val cloudResultsDef = if (CloudScraperClient.isEnabled && cloudEligible.isNotEmpty()) {
      async(Dispatchers.IO) {
        val cloudStartMs = System.currentTimeMillis()
        val cloudRes = withTimeoutOrNull(6_000L) {
          CloudScraperClient.search(
            query = cleanQuery,
            portals = listOf("topcinema", "akwam", "arabseed")
          )
        }
        val elapsedMs = (System.currentTimeMillis() - cloudStartMs).coerceAtLeast(0L)
        val topCinemaCount = cloudRes?.get(StreamingPortal.TOP_CINEMA)?.size ?: 0
        val status = if (cloudRes == null) "timeout" else "ok"
        AppDiagnosticsLogger.log(
          "CLOUD_WORKER",
          "[CLOUD_WORKER] search ms=$elapsedMs status=$status items_topcinema=$topCinemaCount"
        )
        cloudRes
      }
    } else {
      AppDiagnosticsLogger.log(
        "CLOUD_WORKER",
        "[CLOUD_WORKER] search ms=0 status=off items_topcinema=0"
      )
      null
    }

    val jobs = activePortals.map { portal ->
      launch(Dispatchers.IO) {
        var rawFetchCount = 0
        // 5.1 ArabSeed: cloud worker returns zero arabseed items for every query, so local ArabSeedClient
        // must always run and an empty cloud answer is never final.
        val queryAttempts = SearchQueryHelper.buildExactThenStrippedQueries(cleanQuery)
        var rawItems = emptyList<SearchResultItem>()
        for (attemptQuery in queryAttempts) {
          val attemptMatched = if (portal == StreamingPortal.ARABSEED) {
            val res = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
              searchSinglePortal(
                portal = portal,
                query = attemptQuery,
                mediaType = normalizedMediaType,
                targetSeason = targetSeason,
                targetEpisode = targetEpisode,
                targetYear = targetYear
              )
            }
            if (res == null) {
              AppDiagnosticsLogger.log("PORTAL_TIMEOUT", "[PORTAL_TIMEOUT] portal=${portal.id} timeoutMs=15000 query=$attemptQuery", isError = true)
              emptyList()
            } else {
              rawFetchCount = maxOf(rawFetchCount, res.size)
              res
            }
          } else if (portal in cloudEligible && cloudResultsDef != null && attemptQuery == cleanQuery) {
            val cloudItems = cloudResultsDef.await()?.get(portal).orEmpty()
            rawFetchCount = maxOf(rawFetchCount, cloudItems.size)
            if (cloudItems.isNotEmpty()) {
              StrictTitleMatcher.filterAndLog(
                portalId = portal.id,
                query = attemptQuery,
                queryYear = targetYear,
                items = cloudItems
              )
            } else {
              val res = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                searchSinglePortal(
                  portal = portal,
                  query = attemptQuery,
                  mediaType = normalizedMediaType,
                  targetSeason = targetSeason,
                  targetEpisode = targetEpisode,
                  targetYear = targetYear
                )
              }
              if (res == null) {
                AppDiagnosticsLogger.log("PORTAL_TIMEOUT", "[PORTAL_TIMEOUT] portal=${portal.id} timeoutMs=12000 query=$attemptQuery", isError = true)
                emptyList()
              } else {
                rawFetchCount = maxOf(rawFetchCount, res.size)
                res
              }
            }
          } else {
            val res = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
              searchSinglePortal(
                portal = portal,
                query = attemptQuery,
                mediaType = normalizedMediaType,
                targetSeason = targetSeason,
                targetEpisode = targetEpisode,
                targetYear = targetYear
              )
            }
            if (res == null) {
              AppDiagnosticsLogger.log("PORTAL_TIMEOUT", "[PORTAL_TIMEOUT] portal=${portal.id} timeoutMs=12000 query=$attemptQuery", isError = true)
              emptyList()
            } else {
              rawFetchCount = maxOf(rawFetchCount, res.size)
              res
            }
          }
          if (attemptMatched.isNotEmpty()) {
            rawItems = attemptMatched
            break
          }
        }

        // Fix 6 & 5.3: Only if Akwam or EgyBest Latin query returned zero matched results, try Arabic TMDB title once.
        if ((portal == StreamingPortal.AKWAM || portal == StreamingPortal.EGYBEST) && rawItems.isEmpty() && targetTmdbId > 0) {
          val arabicTitle = runCatching {
            TmdbCatalogClient.getArabicTitle(targetTmdbId, normalizedMediaType)
          }.getOrDefault("").trim()
          if (arabicTitle.isNotBlank() && !arabicTitle.equals(cleanQuery, ignoreCase = true)) {
            val arCloudItems = if (portal == StreamingPortal.AKWAM && CloudScraperClient.isEnabled) {
              CloudScraperClient.search(query = arabicTitle, portals = listOf("akwam"))?.get(portal).orEmpty()
            } else {
              emptyList()
            }
            rawFetchCount = maxOf(rawFetchCount, arCloudItems.size)
            val arMatched = if (arCloudItems.isNotEmpty()) {
              if (portal == StreamingPortal.AKWAM) {
                OneTapPlayController.filterAkwamArabicFallback(arCloudItems, arabicTitle, cleanQuery, targetYear)
              } else {
                StrictTitleMatcher.filterAndLog(
                  portalId = portal.id,
                  query = arabicTitle,
                  queryYear = targetYear,
                  items = arCloudItems
                )
              }
            } else {
              val res = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                searchSinglePortal(
                  portal = portal,
                  query = arabicTitle,
                  mediaType = normalizedMediaType,
                  targetSeason = targetSeason,
                  targetEpisode = targetEpisode,
                  targetYear = targetYear
                )
              }
              res.orEmpty()
            }
            // Part F.1: Never overwrite a non-empty primary result set with an empty fallback retry
            rawItems = OneTapPlayController.mergeFallbackResults(rawItems, arMatched)
          }
        }

        // 5.3 If EgyBest still has zero results after English + Arabic retry, log cleanly without failing app.
        if (portal == StreamingPortal.EGYBEST && rawItems.isEmpty()) {
          AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] no_results query='$cleanQuery'")
        }

        // 5.2 Group Akwam per-season entries into one work card per series
        val matchedItems = if (portal == StreamingPortal.AKWAM) {
          SearchQueryHelper.groupAkwamSeasons(rawItems)
        } else {
          rawItems
        }

        // Fix 7: Dedupe by normalized title + year and allow up to 10 matched results per portal.
        val dedupedKeys = HashSet<String>()
        val cappedItems = matchedItems.filter { cand ->
          val normKey = "${StrictTitleMatcher.normalize(cand.title)}|${StrictTitleMatcher.extractYear(cand.year) ?: StrictTitleMatcher.extractYear(cand.title) ?: ""}"
          dedupedKeys.add(normKey)
        }.take(10)

        val items = if (targetYear.isNotBlank()) {
          EgyptianCatalogCache.boostResultsByYear(cappedItems, targetYear)
        } else {
          cappedItems
        }
        // 5.5 Log one summary line per portal
        AppDiagnosticsLogger.log(
          "SEARCH_RESULT",
          "[SEARCH_RESULT] portal=${portal.id} raw=${maxOf(rawFetchCount, rawItems.size)} matched=${matchedItems.size} shown=${items.size}"
        )
        resultStore[portal] = items
        onPortalCompleted(portal, items)
      }
    }
    for (job in jobs) {
      job.join()
    }

    val orderedResults = linkedMapOf<StreamingPortal, List<SearchResultItem>>()
    for (portal in activePortals) {
      orderedResults[portal] = resultStore[portal].orEmpty()
    }

    val flatItems = orderedResults.values.flatten()
    if (flatItems.isNotEmpty()) {
      val enrichedById = enrichRatingsFromTmdb(flatItems).associateBy { it.id }
      for (portal in activePortals) {
        val currentList = orderedResults[portal].orEmpty()
        if (currentList.isEmpty()) continue
        var changed = false
        val enrichedList = currentList.map { item ->
          val updated = enrichedById[item.id] ?: item
          if (updated != item) changed = true
          updated
        }
        if (changed) {
          orderedResults[portal] = enrichedList
          onPortalCompleted(portal, enrichedList)
        }
      }
    }

    orderedResults
  }

  suspend fun searchAllPortals(
    query: String,
    mediaType: String? = null
  ): Map<StreamingPortal, List<SearchResultItem>> {
    return searchAllPortalsProgressive(
      query = query,
      mediaType = mediaType,
      onPortalCompleted = { _, _ -> }
    )
  }

  private suspend fun searchLaRoza(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SearchResultItem>()
    val encoded = URLEncoder.encode(query, "UTF-8")
    val url = "${StreamingPortal.LAROZA.homeUrl.substringBefore("/home")}/search.php?keywords=$encoded"

    try {
      val request = Request.Builder()
        .url(url)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .build()

      val response = httpClient.newCall(request).execute()
      if (response.code != 200) return@withContext emptyList()
      val html = response.body?.string() ?: ""

      val segments = html.split(Pattern.compile("<div[^>]*class=\"[^\"]*pm-video-thumb[^\"]*\"[^>]*>", Pattern.CASE_INSENSITIVE))
      var count = 0
      val seenUrls = mutableSetOf<String>()

      if (segments.size > 1) {
        for (i in 1 until segments.size) {
          if (count >= 20) break
          val segment = segments[i]

          val linkMatcher = Pattern.compile("<a[^>]+href=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(segment)
          if (linkMatcher.find()) {
            val link = linkMatcher.group(1)?.trim() ?: ""
            if (link.isNotBlank() && !link.contains("/category.php") && !link.contains("/newvideos")) {
              var posterUrl = ""
              val echoMatcher = Pattern.compile("data-echo=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(segment)
              if (echoMatcher.find()) {
                posterUrl = echoMatcher.group(1)?.trim() ?: ""
              }
              if (posterUrl.isBlank()) {
                val imgMatcher = Pattern.compile("<img[^>]+src=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(segment)
                if (imgMatcher.find()) {
                  posterUrl = imgMatcher.group(1)?.trim() ?: ""
                }
              }

              var title = ""
              val titleMatcher = Pattern.compile("title=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(segment)
              if (titleMatcher.find()) {
                title = cleanHtmlEntities(titleMatcher.group(1)?.trim() ?: "")
              }
              if (title.isBlank()) {
                val altMatcher = Pattern.compile("alt=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE).matcher(segment)
                if (altMatcher.find()) {
                  title = cleanHtmlEntities(altMatcher.group(1)?.trim() ?: "")
                }
              }

              val durationMatcher = Pattern.compile("<span[^>]*class=\"[^\"]*pm-label-duration[^\"]*\"[^>]*>(.*?)</span>", Pattern.CASE_INSENSITIVE).matcher(segment)
              val duration = if (durationMatcher.find()) durationMatcher.group(1)?.trim() ?: "" else ""

              if (title.isNotBlank() && title.length > 2) {
                val rawAbsoluteLink = if (link.startsWith("/")) "${StreamingPortal.LAROZA.homeUrl.substringBefore("/home")}$link" else link
                val absoluteLink = rawAbsoluteLink.replace("video.php?vid=", "play.php?vid=")
                val absolutePoster = if (posterUrl.isNotBlank()) {
                  if (posterUrl.startsWith("/")) "${StreamingPortal.LAROZA.homeUrl.substringBefore("/home")}$posterUrl" else posterUrl
                } else {
                  "https://images.unsplash.com/photo-1594909122845-11baa439b7bf?w=400&q=80"
                }

                if (!seenUrls.contains(absoluteLink)) {
                  seenUrls.add(absoluteLink)
                  val isSeries = title.contains("مسلسل", ignoreCase = true) ||
                    title.contains("حلقة", ignoreCase = true) ||
                    absoluteLink.contains("series", ignoreCase = true)

                  results.add(
                    SearchResultItem(
                      id = UUID.randomUUID().toString(),
                      title = title,
                      url = absoluteLink,
                      portal = StreamingPortal.LAROZA,
                      posterUrl = absolutePoster,
                      type = if (isSeries) "مسلسل (لاروزا)" else "فيلم (لاروزا)",
                      quality = if (duration.isNotBlank()) "مدة: $duration" else "HD 1080p",
                      year = "2024",
                      rating = ""
                    )
                  )
                  count++
                }
              }
            }
          }
        }
      }
    } catch (_: Exception) {}

    results
  }

  private fun fallbackLaRozaResults(query: String): List<SearchResultItem> {
    val searchUrl = StreamingPortal.LAROZA.buildSearchUrl(query)
    return listOf(
      SearchResultItem(
        id = "lr_direct_1",
        title = "$query - مشاهدة مباشرة وحلقات كاملة (لاروزا)",
        url = searchUrl,
        portal = StreamingPortal.LAROZA,
        posterUrl = "https://images.unsplash.com/photo-1594909122845-11baa439b7bf?w=400&q=80",
        type = "لاروزا (LaRoza)",
        quality = "سيرفرات سريعة HD",
        year = "2025",
        rating = ""
      )
    )
  }

  private suspend fun searchTopCinema(query: String, mediaType: String? = null): List<SearchResultItem> =
    searchTopCinemaPage(query, mediaType, page = 1).items

  private suspend fun searchTopCinemaPage(
    query: String,
    mediaType: String? = null,
    page: Int = 1
  ): SearchPageResult = withContext(Dispatchers.IO) {
    val startMs = System.currentTimeMillis()
    val cleanQuery = query.trim()
    val baseHome = StreamingPortal.TOP_CINEMA.homeUrl.substringBefore("/home").trimEnd('/').ifBlank { "https://topcineema.co" }
    val effectiveBase = TopCinemaSearchHelper.getEffectiveBaseUrl(baseHome)

    fun buildUrls(q: String): List<String> {
      val enc = URLEncoder.encode(q, "UTF-8")
      return if (page <= 1) {
        listOf(
          "$effectiveBase/search/?query=$enc&type=all",
          "$effectiveBase/?s=$enc&type=all"
        )
      } else {
        listOf(
          "$effectiveBase/search/?query=$enc&type=all&page=$page",
          "$effectiveBase/page/$page/?s=$enc&type=all",
          "$effectiveBase/search/page/$page/?query=$enc&type=all"
        )
      }
    }

    val strippedOnceQuery = cleanQuery
      .replace(Regex("[:()\\[\\]{}]"), " ")
      .replace(whitespaceRegex, " ")
      .trim()
    val urlsTriedCountRef = intArrayOf(0)
    var lastReason = "empty"

    fun runSearchAttempt(attemptQuery: String): Pair<MutableList<SearchResultItem>, Boolean> {
      val urlsToTry = buildUrls(attemptQuery)
      var attemptResults = mutableListOf<SearchResultItem>()
      var attemptHasNext = false
      for (url in urlsToTry) {
        urlsTriedCountRef[0]++
        var detectedNext = false
        try {
          val request = Request.Builder()
            .url(url)
            .header("User-Agent", desktopUserAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ar,en-US;q=0.7,en;q=0.3")
            .build()

          val (httpCode, html, resolvedUrl) = topCinemaSearchClient.newCall(request).execute().use { resp ->
            Triple(resp.code, resp.body?.string() ?: "", resp.request.url.toString())
          }
          if (httpCode !in 200..299) {
            lastReason = "http_$httpCode"
          }
          TopCinemaSearchHelper.cacheResolvedOriginFromUrl(resolvedUrl)
          val finalHost = ServerRanker.hostKey(resolvedUrl)
          val pageResults = if (html.isNotBlank()) {
            TopCinemaSearchHelper.parseSearchHtml(html, resolvedUrl).toMutableList()
          } else {
            mutableListOf()
          }
          AppDiagnosticsLogger.log(
            "TOPCINEMA_PARSE",
            "[TOPCINEMA_PARSE] query='$attemptQuery' httpStatus=$httpCode length=${html.length} finalHost=$finalHost parsedCards=${pageResults.size} url=$url"
          )
          if (html.isBlank()) continue

          val doc = Jsoup.parse(html, resolvedUrl)
          val nextNum = page + 1
          detectedNext = doc.select("a.next.page-numbers, a.next, a[rel='next'], li.next a").isNotEmpty() ||
            doc.select(".pagination a[href], .paginate a[href], .nav-links a[href]").any { a ->
              val href = a.attr("href")
              href.contains("page=$nextNum") || href.contains("/page/$nextNum/")
            }

          if (pageResults.isNotEmpty()) {
            attemptResults = pageResults
            attemptHasNext = detectedNext || pageResults.size >= 18
            lastReason = "ok"
            break
          }
        } catch (e: Exception) {
          val isTimeout = e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException
          if (isTimeout) {
            lastReason = "timeout"
          }
          AppDiagnosticsLogger.log(
            "TOPCINEMA_PARSE",
            "[TOPCINEMA_PARSE] error=${e.javaClass.simpleName} msg=${e.message ?: "-"} url=$url",
            isError = true
          )
        }
      }
      return attemptResults to attemptHasNext
    }

    var (results, hasNextPage) = runSearchAttempt(cleanQuery)
    if (results.isEmpty() && strippedOnceQuery.isNotBlank() && strippedOnceQuery != cleanQuery) {
      val retryPair = runSearchAttempt(strippedOnceQuery)
      results = retryPair.first
      hasNextPage = retryPair.second
    }

    val filtered = when {
      mediaType.equals("movie", ignoreCase = true) -> {
        val movieOnly = results.filter { !it.type.contains("مسلسل") && !it.url.contains("/series/", ignoreCase = true) }
        if (movieOnly.isNotEmpty()) movieOnly else results
      }
      mediaType.equals("tv", ignoreCase = true) || mediaType.equals("series", ignoreCase = true) -> {
        val seriesPreferred = results.sortedByDescending { it.url.contains("/series/", ignoreCase = true) || it.type.contains("مسلسل") }
        val seriesOnly = seriesPreferred.filter { it.url.contains("/series/", ignoreCase = true) || it.type.contains("مسلسل") }
        if (seriesOnly.isNotEmpty()) seriesOnly else seriesPreferred
      }
      else -> results.sortedByDescending { it.url.contains("/series/", ignoreCase = true) }
    }
    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
    if (filtered.isNotEmpty()) {
      lastReason = "ok"
    }
    AppDiagnosticsLogger.log(
      "TOPCINEMA_PARSE",
      "[TOPCINEMA_PARSE] summary query='$cleanQuery' urls=${urlsTriedCountRef[0]} results=${filtered.size} elapsedMs=$elapsedMs reason=$lastReason"
    )
    SearchPageResult(items = filtered, hasNextPage = hasNextPage)
  }

  // ============================================================================
  // 2F. REAL SCRAPER FOR AKWAM (https://akwam.ss) - PLAIN OKHTTP + JSOUP (NO WEBVIEW)
  // ============================================================================

  private fun maskUrl(url: String?): String {
    if (url.isNullOrBlank()) return "none"
    val trimmed = url.trim()
    return try {
      val uri = java.net.URI(trimmed)
      val scheme = uri.scheme ?: "https"
      val host = uri.host ?: trimmed.substringAfter("://").substringBefore("/")
      val path = uri.path.orEmpty()
      val query = uri.query.orEmpty()
      val maskedPath = if (path.length > 40) path.substring(0, 40) + "...[MASKED]" else path
      val queryPart = if (query.isNotBlank()) {
        val params = query.split("&").filter { it.isNotBlank() }
        val primaryParam = params.firstOrNull { it.startsWith("q=") }
          ?: params.firstOrNull { it.startsWith("s=") }
        if (primaryParam != null) "?$primaryParam" else ""
      } else ""
      "$scheme://$host$maskedPath$queryPart"
    } catch (_: Exception) {
      if (trimmed.length > 50) trimmed.substring(0, 50) + "...[MASKED]" else trimmed
    }
  }

  private fun akwamBaseUrl(): String {
    val configured = StreamingPortal.AKWAM.homeUrl.trim().trimEnd('/')
    return if (configured.startsWith("http")) configured else com.example.model.AKWAM_BASE_URL
  }

  private fun executeAkwamGet(url: String, referer: String = "${akwamBaseUrl()}/"): Triple<Int, String, String> {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", desktopUserAgent)
      .header("Referer", referer.ifBlank { "${akwamBaseUrl()}/" })
      .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
      .build()
    var lastException: Exception? = null
    for (attempt in 1..2) {
      if (Thread.currentThread().isInterrupted) break
      try {
        akwamHttpClient.newCall(req).execute().use { resp ->
          val code = resp.code
          val finalUrl = resp.request.url.toString().ifBlank { url }
          val body = resp.body?.string().orEmpty()
          AppDiagnosticsLogger.log(
            "Akwam",
            "HTTP $code | GET ${maskUrl(url)} -> ${maskUrl(finalUrl)} (${body.length} chars) attempt=$attempt",
            isError = code >= 400
          )
          if ((code in 200..299 && body.isNotBlank()) || attempt == 2) {
            return Triple(code, body, finalUrl)
          }
          val retryReason = if (code !in 200..299) "non-2xx HTTP $code" else "empty body"
          AppDiagnosticsLogger.log(
            "Akwam",
            "Retrying GET ${maskUrl(url)} after $retryReason"
          )
        }
      } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        lastException = e
        if (attempt == 1 && !Thread.currentThread().isInterrupted) {
          AppDiagnosticsLogger.log(
            "Akwam",
            "Retrying GET ${maskUrl(url)} after error=${e.message ?: e::class.java.simpleName}"
          )
        } else {
          throw e
        }
      }
    }
    throw (lastException ?: java.io.IOException("Akwam GET failed for ${maskUrl(url)}"))
  }

  private fun normalizeAkwamTitleForMatch(raw: String): String {
    if (raw.isBlank()) return ""
    return stripEpisodeAndSeasonSuffix(raw)
      .lowercase()
      .replace(Regex("[\u064B-\u065F\u0670]"), "")
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace(Regex("\\b(19\\d{2}|20\\d{2})\\b"), " ")
      .replace(
        Regex("(?:^|\\s)(?:مشاهده|مشاهدة|تحميل|فيلم|مسلسل|برنامج|انمي|أنمي|مترجم|مترجمه|مدبلج|مدبلجه|اون|لاين|اونلاين|كامل|كامله|والاخيره|الاخيره|بجوده|عاليه|اكوام|أكوام|watch|online|free|hd|fhd|uhd|4k|1080p|720p|480p|360p|web-dl|webrip|bluray|akwam)(?=\\s|$)"),
        " "
      )
      .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  private fun computeAkwamTitleRelevanceScore(itemTitle: String, rawQuery: String): Int {
    val normTitle = normalizeAkwamTitleForMatch(itemTitle)
    val normQuery = normalizeAkwamTitleForMatch(rawQuery)
    if (normQuery.isBlank() || normTitle.isBlank()) return 0

    // 1. Exact normalized title match
    if (normTitle == normQuery) {
      return 10_000 - normTitle.length.coerceAtMost(200)
    }

    // 2. StartsWith match
    if (normTitle.startsWith("$normQuery ") || normTitle.startsWith(normQuery)) {
      val extraChars = (normTitle.length - normQuery.length).coerceIn(0, 400)
      return 8_000 - extraChars
    }

    val queryTokens = normQuery.split(" ").filter { it.isNotBlank() }
    val titleTokens = normTitle.split(" ").filter { it.isNotBlank() }
    if (queryTokens.isEmpty() || titleTokens.isEmpty()) return 0

    // 3. Contains all query tokens (exact token match)
    val allExactTokens = queryTokens.all { qTok -> titleTokens.any { it == qTok } }
    if (allExactTokens) {
      val extraTokens = (titleTokens.size - queryTokens.size).coerceIn(0, 50)
      val positionBonus = if (titleTokens.firstOrNull() == queryTokens.firstOrNull()) 300 else 0
      return 6_000 + positionBonus - (extraTokens * 15)
    }

    // 4. Contains all query tokens (prefix/substring token match)
    val allSubstringTokens = queryTokens.all { qTok ->
      titleTokens.any { tTok -> tTok.contains(qTok) || (qTok.length >= 3 && qTok.contains(tTok)) }
    }
    if (allSubstringTokens) {
      val extraTokens = (titleTokens.size - queryTokens.size).coerceIn(0, 50)
      return 4_500 - (extraTokens * 15)
    }

    // 5. Partial token overlap
    val exactOverlap = queryTokens.count { qTok -> titleTokens.any { it == qTok } }
    val partialOverlap = queryTokens.count { qTok ->
      titleTokens.any { tTok -> tTok.contains(qTok) || (tTok.length >= 3 && qTok.contains(tTok)) }
    }
    if (exactOverlap == 0 && partialOverlap == 0) return 0
    return ((exactOverlap * 2_000) + (partialOverlap * 1_000)) / queryTokens.size
  }

  private fun searchAkwam(
    query: String,
    mediaType: String? = null,
    preserveSeasonKeywords: Boolean = false,
    shouldStop: () -> Boolean = { false }
  ): List<SearchResultItem> {
    lastAkwamSearchFetchFailed = false
    val cleanQuery = if (preserveSeasonKeywords) {
      query.replace(whitespaceRegex, " ").trim()
    } else {
      stripEpisodeAndSeasonSuffix(query).ifBlank { query.trim() }
    }
    if (cleanQuery.isBlank() || shouldStop()) return emptyList()
    val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
    val base = akwamBaseUrl()
    val results = mutableListOf<SearchResultItem>()
    val seenUrls = mutableSetOf<String>()
    var anySuccessful2xxResponse = false

    // Strictly singular section query parameter: section=movie for films, section=series for series
    val sections = when (mediaType?.trim()?.lowercase()) {
      "movie" -> listOf("movie")
      "tv", "series" -> listOf("series")
      else -> listOf("movie", "series")
    }

    fun fetchAndParseAkwamPage(pageUrl: String): Pair<Int, List<SearchResultItem>> {
      if (shouldStop() || Thread.currentThread().isInterrupted) return 0 to emptyList()
      val parsed = mutableListOf<SearchResultItem>()
      try {
        val (code, html, finalUrl) = executeAkwamGet(pageUrl, "$base/")
        if (code !in 200..299 || html.isBlank() || isCloudflareOrBlockedHtml(code, html)) {
          AppDiagnosticsLogger.log(
            "Akwam",
            "[AKWAM_PARSE] url=${maskUrl(pageUrl)} httpStatus=$code length=${html.length} entryBoxes=0 container=\"\"",
            isError = true
          )
          return 0 to emptyList()
        }
        anySuccessful2xxResponse = true
        val doc = Jsoup.parse(html, finalUrl)
        // Select div.entry-box directly across doc so header/filter widget-body blocks never shadow real results
        val entryBoxes = doc.select("div.entry-box")
        val resultsContainer = entryBoxes.firstOrNull()?.parent()
          ?: doc.selectFirst("div.search-results, div#search-results, div.widget-body:has(div.entry-box), div.widget-body")
          ?: doc.body()
        val containerPreview = resultsContainer?.text()
          ?.replace(whitespaceRegex, " ")
          ?.trim()
          ?.take(120)
          .orEmpty()
        AppDiagnosticsLogger.log(
          "Akwam",
          "[AKWAM_PARSE] url=${maskUrl(pageUrl)} httpStatus=$code length=${html.length} entryBoxes=${entryBoxes.size} container=\"$containerPreview\""
        )
        if (entryBoxes.isEmpty()) {
          return 0 to emptyList()
        }

        for (el in entryBoxes) {
          val titleAnchor = el.selectFirst("h3.entry-title > a")
            ?: el.selectFirst("h3.entry-title a")
          val linkEl = titleAnchor
            ?: el.selectFirst("a[href*='/series/'], a[href*='/movie/'], a[href*='/episode/'], a[href*='/shows/'], a[href*='/show/'], a.box")
            ?: el.selectFirst("a[href]")
            ?: continue

          val href = linkEl.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, linkEl.attr("href")) }.trim()
          if (href.isBlank() || !href.startsWith("http")) continue
          if (titleAnchor == null &&
            !href.contains("/series/") &&
            !href.contains("/movie/") &&
            !href.contains("/episode/") &&
            !href.contains("/shows/") &&
            !href.contains("/show/")
          ) {
            continue
          }
          if (!seenUrls.add(href)) continue

          val rawTitle = cleanHtmlEntities(
            titleAnchor?.text()?.trim()
              ?.takeIf { it.isNotBlank() }
              ?: titleAnchor?.attr("title")?.trim()?.takeIf { it.isNotBlank() }
              ?: el.selectFirst("h3.entry-title, .entry-title, .title, h2, h3")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
              ?: linkEl.attr("title").trim().takeIf { it.isNotBlank() }
              ?: el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
          )
          if (rawTitle.isBlank() || rawTitle.length < 2) continue

          val imgEl = el.selectFirst("img")
          val rawPoster = imgEl?.attr("data-src")?.ifBlank { null }
            ?: imgEl?.attr("data-lazy-src")?.ifBlank { null }
            ?: imgEl?.attr("src").orEmpty()
          val posterUrl = when {
            rawPoster.startsWith("http") -> rawPoster
            rawPoster.startsWith("//") -> "https:$rawPoster"
            rawPoster.startsWith("/") -> resolveRelativeUrl(finalUrl, rawPoster)
            else -> ""
          }

          val qualityBadge = el.selectFirst(".label.quality, .quality, span.badge-quality")?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "FHD • 720p"
          val ratingBadge = el.selectFirst(".label.rating, .rating")?.text()?.trim().orEmpty()
          val yearMatch = Regex("\\b(19\\d{2}|20\\d{2})\\b").find(
            "${el.text()} $rawTitle"
          )?.value ?: "2025"

          val isSeries = href.contains("/series/") ||
            href.contains("/episode/") ||
            href.contains("/shows/") ||
            href.contains("/show/") ||
            rawTitle.contains("مسلسل")
          parsed.add(
            SearchResultItem(
              id = "ak_${seenUrls.size}_${href.hashCode()}",
              title = rawTitle,
              url = href,
              portal = StreamingPortal.AKWAM,
              posterUrl = posterUrl,
              type = if (isSeries) "مسلسل • أكوام" else "فيلم • أكوام",
              quality = qualityBadge,
              year = yearMatch,
              rating = ratingBadge
            )
          )
        }
        return entryBoxes.size to parsed
      } catch (e: Exception) {
        AppDiagnosticsLogger.log(
          "Akwam",
          "[AKWAM_PARSE] url=${maskUrl(pageUrl)} httpStatus=0 length=0 entryBoxes=0 container=\"\" error=${e.message}",
          isError = true
        )
        return 0 to emptyList()
      }
    }

    fun rankCombinedResults(items: List<SearchResultItem>): List<SearchResultItem> {
      val baseQueryForMatch = stripEpisodeAndSeasonSuffix(cleanQuery).ifBlank { cleanQuery }.trim()
      val matched = StrictTitleMatcher.filterAndLog(
        portalId = StreamingPortal.AKWAM.id,
        query = baseQueryForMatch,
        queryYear = "",
        items = items.distinctBy { it.url.trim().trimEnd('/').lowercase() }
      )
      return matched
        .mapIndexed { index, item ->
          val relevance = computeAkwamTitleRelevanceScore(item.title, cleanQuery)
          Triple(item, relevance, index)
        }
        .sortedWith(
          compareByDescending<Triple<SearchResultItem, Int, Int>> { it.second }
            .thenBy { it.third } // Newest-first appearance on site as stable tiebreaker
        )
        .map { it.first }
    }

    // Pass 1: Fetch page 1 for EVERY section first and rank the combined list
    val page1BySection = LinkedHashMap<String, List<SearchResultItem>>()
    for (section in sections) {
      if (shouldStop() || Thread.currentThread().isInterrupted) break
      val page1Url = "$base/search?q=$encoded&section=$section"
      val (_, page1Items) = fetchAndParseAkwamPage(page1Url)
      page1BySection[section] = page1Items
      results.addAll(page1Items)
    }
    var sortedResults = rankCombinedResults(results)

    // Pass 2: Only for a section whose page 1 had no strong match (score >= 6000), fetch page 2, add results, and re-rank once
    var addedPage2Items = false
    for (section in sections) {
      if (shouldStop() || Thread.currentThread().isInterrupted) break
      val page1Items = page1BySection[section].orEmpty()
      val hasStrongMatchInSection = page1Items.any {
        computeAkwamTitleRelevanceScore(it.title, cleanQuery) >= 6_000
      }
      if (!hasStrongMatchInSection && page1Items.isNotEmpty()) {
        val page2Url = "$base/search?q=$encoded&section=$section&page=2"
        val (_, page2Items) = fetchAndParseAkwamPage(page2Url)
        if (page2Items.isNotEmpty()) {
          results.addAll(page2Items)
          addedPage2Items = true
        }
      }
    }
    if (addedPage2Items) {
      sortedResults = rankCombinedResults(results)
    }

    lastAkwamSearchFetchFailed = sortedResults.isEmpty() && !anySuccessful2xxResponse

    val topTitle = sortedResults.firstOrNull()?.title ?: "none"
    AppDiagnosticsLogger.log(
      "Akwam",
      "[AKWAM_RANK] query='$cleanQuery' top='$topTitle' total=${sortedResults.size}"
    )

    if (sortedResults.isNotEmpty()) {
      AppDiagnosticsLogger.log(
        "Akwam",
        "Search '$cleanQuery' matched ${sortedResults.size} items (top='${sortedResults.first().title}' -> ${maskUrl(sortedResults.first().url)})"
      )
    } else if (lastAkwamSearchFetchFailed) {
      AppDiagnosticsLogger.log("Akwam", "Search '$cleanQuery' failed to fetch results page", isError = true)
    } else {
      AppDiagnosticsLogger.log("Akwam", "Search '$cleanQuery' returned 0 matches (verified 0 div.entry-box)")
    }
    return sortedResults
  }

  private fun searchAkwamSinglePage(
    query: String,
    mediaType: String? = null,
    page: Int = 2,
    shouldStop: () -> Boolean = { false }
  ): SearchPageResult {
    val cleanQuery = stripEpisodeAndSeasonSuffix(query).ifBlank { query.trim() }
    if (cleanQuery.isBlank() || shouldStop()) return SearchPageResult(emptyList(), hasNextPage = false)
    val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
    val base = akwamBaseUrl()
    val sections = when (mediaType?.trim()?.lowercase()) {
      "movie" -> listOf("movie")
      "tv", "series" -> listOf("series")
      else -> listOf("movie", "series")
    }
    val seenUrls = mutableSetOf<String>()
    val items = mutableListOf<SearchResultItem>()
    var anyNextPage = false

    for (section in sections) {
      if (shouldStop() || Thread.currentThread().isInterrupted) break
      val pageUrl = "$base/search?q=$encoded&section=$section&page=$page"
      try {
        val (code, html, finalUrl) = executeAkwamGet(pageUrl, "$base/")
        if (code !in 200..299 || html.isBlank() || isCloudflareOrBlockedHtml(code, html)) continue
        val doc = Jsoup.parse(html, finalUrl)
        val entryBoxes = doc.select("div.entry-box")
        if (entryBoxes.isEmpty()) continue
        val nextNum = page + 1
        val sectionHasNext = doc.select("a[rel='next'], li.next a").isNotEmpty() ||
          doc.select(".pagination a[href], ul.pagination a[href]").any { a ->
            a.attr("href").contains("page=$nextNum")
          } ||
          entryBoxes.size >= 18
        if (sectionHasNext) anyNextPage = true

        for (el in entryBoxes) {
          val titleAnchor = el.selectFirst("h3.entry-title > a") ?: el.selectFirst("h3.entry-title a")
          val linkEl = titleAnchor
            ?: el.selectFirst("a[href*='/series/'], a[href*='/movie/'], a[href*='/episode/'], a[href*='/shows/'], a[href*='/show/'], a.box")
            ?: el.selectFirst("a[href]")
            ?: continue
          val href = linkEl.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, linkEl.attr("href")) }.trim()
          if (href.isBlank() || !href.startsWith("http") || !seenUrls.add(href)) continue
          val rawTitle = cleanHtmlEntities(
            titleAnchor?.text()?.trim()?.takeIf { it.isNotBlank() }
              ?: el.selectFirst("h3.entry-title, .entry-title, .title, h2, h3")?.text()?.trim()?.takeIf { it.isNotBlank() }
              ?: linkEl.attr("title").trim().takeIf { it.isNotBlank() }
              ?: el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
          )
          if (rawTitle.isBlank() || rawTitle.length < 2) continue
          val imgEl = el.selectFirst("img")
          val rawPoster = imgEl?.attr("data-src")?.ifBlank { null }
            ?: imgEl?.attr("data-lazy-src")?.ifBlank { null }
            ?: imgEl?.attr("src").orEmpty()
          val posterUrl = when {
            rawPoster.startsWith("http") -> rawPoster
            rawPoster.startsWith("//") -> "https:$rawPoster"
            rawPoster.startsWith("/") -> resolveRelativeUrl(finalUrl, rawPoster)
            else -> ""
          }
          val qualityBadge = el.selectFirst(".label.quality, .quality, span.badge-quality")?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "FHD • 720p"
          val ratingBadge = el.selectFirst(".label.rating, .rating")?.text()?.trim().orEmpty()
          val yearMatch = Regex("\\b(19\\d{2}|20\\d{2})\\b").find("${el.text()} $rawTitle")?.value ?: "2025"
          val isSeries = href.contains("/series/") || href.contains("/episode/") || href.contains("/shows/") ||
            href.contains("/show/") || rawTitle.contains("مسلسل")
          items.add(
            SearchResultItem(
              id = "ak_p${page}_${seenUrls.size}_${href.hashCode()}",
              title = rawTitle,
              url = href,
              portal = StreamingPortal.AKWAM,
              posterUrl = posterUrl,
              type = if (isSeries) "مسلسل • أكوام" else "فيلم • أكوام",
              quality = qualityBadge,
              year = yearMatch,
              rating = ratingBadge
            )
          )
        }
      } catch (_: Exception) {}
    }

    return SearchPageResult(items = items, hasNextPage = anyNextPage && items.isNotEmpty())
  }

  private fun parseAkwamEpisodeNumber(text: String, url: String): Int? {
    val decodedUrl = try { java.net.URLDecoder.decode(url, "UTF-8") } catch (_: Exception) { url }
    // 1. Prioritize explicit episode number in the URL path itself so parent container text never overrides the href's episode
    Regex("(?:الحلق[ةه]|حلق[ةه]|ep|episode)[\\s\\-:_/]*(\\d{1,4})", RegexOption.IGNORE_CASE)
      .findAll(decodedUrl).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    // Akwam URL pattern: /episode/{id}/{slug}/... or trailing episode number in slug
    Regex("/episode/\\d+/[^/]*?(?:الحلقة|حلقة|ح|-|_)(\\d{1,4})(?:/|$)", RegexOption.IGNORE_CASE)
      .find(decodedUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    // 2. Fall back to anchor/title text
    Regex("(?:الحلق[ةه]|حلق[ةه]|ep|episode)[\\s\\-:_]*(\\d{1,4})", RegexOption.IGNORE_CASE)
      .find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    Regex("\\b(\\d{1,3})\\b").findAll(text).lastOrNull()?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    return null
  }

  private fun extractAkwamDirectMp4Once(
    targetPageUrl: String,
    refererUrl: String
  ): DirectStreamResolution {
    val base = akwamBaseUrl()
    val effectiveReferer = refererUrl.ifBlank { "$base/" }
    val (code, html, finalUrl) = executeAkwamGet(targetPageUrl, effectiveReferer)
    if (code !in 200..299 || html.isBlank()) {
      return DirectStreamResolution()
    }

    val doc = Jsoup.parse(html, finalUrl)
    val qualitiesByHeight = linkedMapOf<Int, VideoQualityOption>()
    val qualityHeightRegex = Regex("(2160|1440|1080|720|480|360|240)\\s*[pP]?")

    fun parseSourcesFromWatchDoc(watchDoc: org.jsoup.nodes.Document, watchPageUrl: String, hintHeight: Int? = null) {
      val sourceEls = watchDoc.select("video source[src], source[src][type*='video/mp4'], source[src]")
      for (srcEl in sourceEls) {
        val rawSrc = srcEl.absUrl("src").ifBlank { srcEl.attr("src").trim() }
        val resolvedSrc = when {
          rawSrc.startsWith("http") -> rawSrc
          rawSrc.startsWith("//") -> "https:$rawSrc"
          rawSrc.startsWith("/") -> resolveRelativeUrl(watchPageUrl, rawSrc)
          else -> ""
        }
        if (resolvedSrc.isBlank()) continue
        val lowerSrc = resolvedSrc.lowercase()
        val typeAttr = srcEl.attr("type").lowercase()
        if (!typeAttr.contains("mp4") && !lowerSrc.contains(".mp4")) continue

        val sizeAttr = srcEl.attr("size").trim().removeSuffix("p").removeSuffix("P").toIntOrNull()
          ?: srcEl.attr("label").trim().removeSuffix("p").removeSuffix("P").toIntOrNull()
          ?: srcEl.attr("res").trim().removeSuffix("p").removeSuffix("P").toIntOrNull()
          ?: qualityHeightRegex.find(resolvedSrc)?.groupValues?.getOrNull(1)?.toIntOrNull()
          ?: hintHeight
          ?: 720

        val existing = qualitiesByHeight[sizeAttr]
        // Always upgrade a tab placeholder link to a direct .mp4 URL
        if (existing == null || !existing.streamUrl.lowercase().contains(".mp4")) {
          qualitiesByHeight[sizeAttr] = VideoQualityOption(
            id = sizeAttr.toString(),
            label = formatQualityBadge(sizeAttr),
            height = sizeAttr,
            streamUrl = resolvedSrc
          )
        }
      }
    }

    // 1. Check if the current page is already a /watch/ page with <source type="video/mp4">
    parseSourcesFromWatchDoc(doc, finalUrl)

    // 2. Inspect ALL quality tabs/containers on the episode/movie page (240p, 360p, 480p, 720p, 1080p)
    val tabIdToQualityHeight = linkedMapOf<String, Int>()
    for (tabHeader in doc.select("ul.header-tabs a[href^='#'], .header-tabs li a, .tabs li a[href^='#'], a[data-toggle='tab'][href^='#']")) {
      val tabId = tabHeader.attr("href").removePrefix("#").trim()
      val headerText = tabHeader.text().trim()
      val h = qualityHeightRegex.find(headerText)?.groupValues?.getOrNull(1)?.toIntOrNull()
      if (tabId.isNotBlank() && h != null) {
        tabIdToQualityHeight[tabId] = h
      }
    }

    // Map each discovered quality height -> its /watch/ or /link/ URL, plus keep ordered list of all candidate links
    val discoveredTabUrlsByHeight = linkedMapOf<Int, String>()
    val untaggedCandidateLinks = linkedSetOf<String>()

    val tabContainers = doc.select("div.tab-content, div.tab-pane, div[id^='tab-']")
    for (tabEl in tabContainers) {
      val tabId = tabEl.id().trim()
      val containerQuality = tabIdToQualityHeight[tabId]
        ?: qualityHeightRegex.find("${tabEl.attr("data-quality")} ${tabEl.className()} ${tabEl.selectFirst(".quality, .badge, h3, h4")?.text().orEmpty()}")
          ?.groupValues?.getOrNull(1)?.toIntOrNull()

      var chosenTabUrl = ""
      // First look for direct /watch/ link inside this tab
      for (w in tabEl.select("a[href*='/watch/'], iframe[src*='/watch/']")) {
        val raw = if (w.tagName() == "iframe") w.absUrl("src").ifBlank { w.attr("src") } else w.absUrl("href").ifBlank { w.attr("href") }
        val resolved = if (raw.startsWith("http")) raw else resolveRelativeUrl(finalUrl, raw)
        if (resolved.contains("/watch/")) {
          chosenTabUrl = resolved
          break
        }
      }
      // Next look for watch /link/ inside this tab (preferring "مشاهدة" over "تحميل")
      if (chosenTabUrl.isBlank()) {
        val tabLinkAnchors = tabEl.select("a.link-btn[href*='/link/'], a.link-show[href*='/link/'], a[href*='/link/']")
        for (a in tabLinkAnchors) {
          val ctx = "${a.text()} ${a.className()} ${a.parent()?.text().orEmpty()}".lowercase()
          val resolved = a.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, a.attr("href")) }
          if (resolved.contains("/link/") && (ctx.contains("مشاهد") || ctx.contains("watch") || ctx.contains("link-show") || !ctx.contains("تحميل"))) {
            chosenTabUrl = resolved
            break
          }
        }
        if (chosenTabUrl.isBlank()) {
          val fallbackAnchor = tabLinkAnchors.firstOrNull()
          if (fallbackAnchor != null) {
            val resolved = fallbackAnchor.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, fallbackAnchor.attr("href")) }
            if (resolved.contains("/link/")) chosenTabUrl = resolved
          }
        }
      }

      if (chosenTabUrl.isNotBlank()) {
        if (containerQuality != null) {
          if (!discoveredTabUrlsByHeight.containsKey(containerQuality)) {
            discoveredTabUrlsByHeight[containerQuality] = chosenTabUrl
          }
        } else {
          untaggedCandidateLinks.add(chosenTabUrl)
        }
      }
    }

    // Also scan any top-level /watch/ or /link/ anchors outside .tab-content
    for (a in doc.select("a[href*='/watch/'], iframe[src*='/watch/'], a.link-btn[href*='/link/'], a[href*='/link/']")) {
      val raw = if (a.tagName() == "iframe") a.absUrl("src").ifBlank { a.attr("src") } else a.absUrl("href").ifBlank { a.attr("href") }
      val resolved = if (raw.startsWith("http")) raw else resolveRelativeUrl(finalUrl, raw)
      if (!resolved.contains("/watch/") && !resolved.contains("/link/")) continue
      val ctx = "${a.text()} ${a.className()} ${a.parent()?.text().orEmpty()}".lowercase()
      if (resolved.contains("/link/") && ctx.contains("تحميل") && !ctx.contains("مشاهد") && !ctx.contains("watch")) {
        continue
      }
      val h = qualityHeightRegex.find(ctx)?.groupValues?.getOrNull(1)?.toIntOrNull()
      if (h != null && !discoveredTabUrlsByHeight.containsKey(h)) {
        discoveredTabUrlsByHeight[h] = resolved
      } else if (resolved !in discoveredTabUrlsByHeight.values) {
        untaggedCandidateLinks.add(resolved)
      }
    }

    val normalizedPref = TvPreferencesRepository.normalizeQualityId(AppDiagnosticsLogger.selectedQualityId)
    val isDataSaverLowest = normalizedPref == TvPreferencesRepository.QUALITY_LOWEST
    val explicitTargetHeight = normalizedPref.toIntOrNull()

    if (discoveredTabUrlsByHeight.isNotEmpty() || untaggedCandidateLinks.isNotEmpty()) {
      AppDiagnosticsLogger.log(
        "Akwam",
        "Discovered quality tabs on ${maskUrl(finalUrl)}: tabs=${discoveredTabUrlsByHeight.entries.joinToString { "${it.key}p->${maskUrl(it.value)}" }} | untagged=${untaggedCandidateLinks.size} | pref=$normalizedPref"
      )
    }

    // Order the quality tabs to follow so the user's preferred quality (e.g. lowest 240p/360p/480p for Data Saver) is resolved FIRST
    val orderedTabEntries = discoveredTabUrlsByHeight.entries.sortedWith(
      Comparator { a, b ->
        when {
          isDataSaverLowest -> a.key.compareTo(b.key) // Lowest first (240p -> 360p -> 480p -> 720p -> 1080p)
          explicitTargetHeight != null -> {
            val diffA = kotlin.math.abs(a.key - explicitTargetHeight)
            val diffB = kotlin.math.abs(b.key - explicitTargetHeight)
            if (diffA != diffB) diffA.compareTo(diffB) else a.key.compareTo(b.key)
          }
          else -> {
            // Auto: prefer 720p first, then 480p, 360p, 1080p
            val rank = { h: Int ->
              when (h) {
                720 -> 0
                480 -> 1
                360 -> 2
                1080 -> 3
                240 -> 4
                else -> 5
              }
            }
            rank(a.key).compareTo(rank(b.key))
          }
        }
      }
    )

    fun followSingleLinkOrWatchUrl(candidateUrl: String, hintHeight: Int?) {
      if (hintHeight != null && qualitiesByHeight[hintHeight]?.streamUrl?.lowercase()?.contains(".mp4") == true) {
        return
      }
      try {
        var watchUrlToFetch = if (candidateUrl.contains("/watch/")) candidateUrl else ""
        if (candidateUrl.contains("/link/")) {
          val (lCode, lHtml, lFinalUrl) = executeAkwamGet(candidateUrl, finalUrl)
          if (lCode in 200..299 && lHtml.isNotBlank()) {
            val lDoc = Jsoup.parse(lHtml, lFinalUrl)
            parseSourcesFromWatchDoc(lDoc, lFinalUrl, hintHeight)
            for (wEl in lDoc.select("a.download-link[href*='/watch/'], a[href*='/watch/'], a.btn[href*='/watch/'], a.download-link[href]")) {
              val wHref = wEl.absUrl("href").ifBlank { resolveRelativeUrl(lFinalUrl, wEl.attr("href")) }
              if (wHref.contains("/watch/")) {
                watchUrlToFetch = wHref
                break
              } else if (wHref.lowercase().substringBefore('?').endsWith(".mp4")) {
                val h = qualityHeightRegex.find(wHref)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: hintHeight ?: 720
                if (qualitiesByHeight[h]?.streamUrl?.lowercase()?.contains(".mp4") != true) {
                  qualitiesByHeight[h] = VideoQualityOption(
                    id = h.toString(),
                    label = formatQualityBadge(h),
                    height = h,
                    streamUrl = wHref
                  )
                }
              }
            }
            if (watchUrlToFetch.isBlank()) {
              val watchRegex = Regex("""https?://[^"'\s<>]+/watch/\d+[^"'\s<>]*""", RegexOption.IGNORE_CASE)
              watchUrlToFetch = watchRegex.find(lHtml)?.value.orEmpty()
            }
          }
        }
        if (watchUrlToFetch.isNotBlank()) {
          val (wCode, wHtml, wFinalUrl) = executeAkwamGet(watchUrlToFetch, candidateUrl.ifBlank { finalUrl })
          if (wCode in 200..299 && wHtml.isNotBlank()) {
            val wDoc = Jsoup.parse(wHtml, wFinalUrl)
            parseSourcesFromWatchDoc(wDoc, wFinalUrl, hintHeight)
          }
        }
      } catch (e: Exception) {
        AppDiagnosticsLogger.log("Akwam", "Error resolving tab ${hintHeight ?: "untagged"} (${maskUrl(candidateUrl)}): ${e.message}", isError = true)
      }
    }

    // 3. Follow discovered quality tabs (do NOT stop at the first tab so all qualities 360p/480p/720p/1080p are collected)
    for ((tabHeight, tabUrl) in orderedTabEntries) {
      followSingleLinkOrWatchUrl(tabUrl, tabHeight)
    }

    // If no MP4 was found yet from tagged tabs, follow untagged /watch/ or /link/ links
    if (qualitiesByHeight.isEmpty()) {
      for (untaggedUrl in untaggedCandidateLinks.take(4)) {
        followSingleLinkOrWatchUrl(untaggedUrl, null)
        if (qualitiesByHeight.size >= 2) break
      }
    }

    // Ensure every discovered quality tab is exposed in the player's quality selector (even if its tab URL will be resolved on-demand when switched)
    for ((tabHeight, tabUrl) in discoveredTabUrlsByHeight) {
      if (!qualitiesByHeight.containsKey(tabHeight)) {
        qualitiesByHeight[tabHeight] = VideoQualityOption(
          id = tabHeight.toString(),
          label = formatQualityBadge(tabHeight),
          height = tabHeight,
          streamUrl = tabUrl
        )
      }
    }

    val mp4Qualities = qualitiesByHeight.values.filter { it.streamUrl.lowercase().contains(".mp4") }
    if (mp4Qualities.isEmpty()) {
      return DirectStreamResolution()
    }

    val sortedAllQualities = qualitiesByHeight.values.sortedByDescending { it.height }
    val sortedMp4Qualities = mp4Qualities.sortedByDescending { it.height }

    // Select primary stream URL honoring Data Saver (`lowest`), explicit height, or 720p default
    val preferredPrimary = when {
      isDataSaverLowest -> {
        sortedMp4Qualities.minByOrNull { it.height } ?: sortedMp4Qualities.first()
      }
      explicitTargetHeight != null -> {
        sortedMp4Qualities.firstOrNull { it.height == explicitTargetHeight }
          ?: sortedMp4Qualities.filter { it.height <= explicitTargetHeight + 45 }.maxByOrNull { it.height }
          ?: sortedMp4Qualities.minByOrNull { it.height }
          ?: sortedMp4Qualities.first()
      }
      else -> {
        sortedMp4Qualities.firstOrNull { it.height == 720 }
          ?: sortedMp4Qualities.firstOrNull { it.height == 480 }
          ?: sortedMp4Qualities.firstOrNull { it.height == 360 }
          ?: sortedMp4Qualities.firstOrNull { it.height == 1080 }
          ?: sortedMp4Qualities.first()
      }
    }

    val mp4Host = try { java.net.URI(preferredPrimary.streamUrl).host.orEmpty() } catch (_: Exception) { "" }
    AppDiagnosticsLogger.log(
      "Akwam",
      "Extracted qualities=${sortedAllQualities.map { "${it.height}p" }} (mp4Ready=${sortedMp4Qualities.map { "${it.height}p" }}) | pref=$normalizedPref | chosen=${preferredPrimary.height}p -> ${maskUrl(preferredPrimary.streamUrl)} | mp4Host=$mp4Host"
    )

    val fullQualityList = buildQualityListWithAuto(sortedAllQualities)
    return DirectStreamResolution(
      primaryStreamUrl = preferredPrimary.streamUrl,
      refererUrl = "${akwamBaseUrl()}/",
      detectedQualities = fullQualityList
    )
  }

  private fun extractAkwamDirectMp4WithRetry(
    targetPageUrl: String,
    refererUrl: String = "${akwamBaseUrl()}/"
  ): DirectStreamResolution {
    for (attempt in 1..2) {
      try {
        val res = extractAkwamDirectMp4Once(targetPageUrl, refererUrl)
        if (res.primaryStreamUrl.isNotBlank()) {
          lastAkwamStatusMessage = null
          return res
        }
      } catch (e: Exception) {
        AppDiagnosticsLogger.log(
          "Akwam",
          "Watch extraction attempt $attempt failed for ${maskUrl(targetPageUrl)}: ${e.message}",
          isError = true
        )
      }
    }
    lastAkwamStatusMessage = "المصدر غير متاح حاليا"
    AppDiagnosticsLogger.log(
      "Akwam",
      "Extraction failed after retry for ${maskUrl(targetPageUrl)} -> المصدر غير متاح حاليا",
      isError = true
    )
    return DirectStreamResolution()
  }

  private fun scrapeAkwamSeriesAndWatch(
    pageUrl: String,
    titleHint: String,
    selectedSeasonNumber: Int,
    selectedEpisodeNumber: Int
  ): ScrapedSeriesStructure {
    lastAkwamStatusMessage = null
    val base = akwamBaseUrl()
    val cleanSeriesTitleHint = stripEpisodeAndSeasonSuffix(titleHint).ifBlank { titleHint.trim() }
    val showTokens = extractNormalizedShowTokens(cleanSeriesTitleHint.ifBlank { pageUrl })
    val seasons = mutableListOf<ScrapedSeasonItem>()
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val seasonUrlMap = linkedMapOf<Int, String>()

    var targetContentUrl = pageUrl.trim()

    // 1. If opened from a search URL (/search?q=...) or stale .mp4 link, resolve the matching series or movie page first
    if (targetContentUrl.contains("/search", ignoreCase = true) ||
        targetContentUrl.contains(".mp4", ignoreCase = true) ||
        !targetContentUrl.startsWith("http")
    ) {
      val akwamHintType = if (selectedEpisodeNumber > 0 || targetContentUrl.contains("/series/")) "series" else null
      val searchHits = searchAkwam(cleanSeriesTitleHint.ifBlank { titleHint }, akwamHintType)
      if (searchHits.isEmpty()) {
        lastAkwamStatusMessage = "الموسم أو الحلقة غير متوفرة على أكوام"
        AppDiagnosticsLogger.log("Akwam", "No Akwam search results for '$cleanSeriesTitleHint' -> الموسم أو الحلقة غير متوفرة على أكوام", isError = true)
        return ScrapedSeriesStructure(
          isSeries = selectedEpisodeNumber > 0,
          seriesTitle = cleanSeriesTitleHint,
          currentSeason = selectedSeasonNumber,
          selectedSeasonNumber = selectedSeasonNumber,
          currentEpisodeNumber = selectedEpisodeNumber.coerceAtLeast(1)
        )
      }

      // Group matching series results by season number if Akwam has separate /series/ entries per season
      for (hit in searchHits) {
        val hitTokens = extractNormalizedShowTokens(hit.title)
        val matchesShow = showTokens.isEmpty() || showTokens.all { tok -> hitTokens.any { it.contains(tok) || tok.contains(it) } }
        if (!matchesShow) continue
        val sNum = extractSeasonNumberFromText("${hit.title} ${hit.url}") ?: 1
        if (!seasonUrlMap.containsKey(sNum)) {
          seasonUrlMap[sNum] = hit.url
        }
      }

      for ((sNum, sUrl) in seasonUrlMap.entries.sortedBy { it.key }) {
        seasons.add(
          ScrapedSeasonItem(
            seasonNumber = sNum,
            title = "الموسم $sNum",
            url = sUrl
          )
        )
      }

      // If the user requested a specific season > 1 and Akwam only matched other seasons, report missing season clearly
      if (selectedSeasonNumber > 1 && seasonUrlMap.isNotEmpty() && !seasonUrlMap.containsKey(selectedSeasonNumber)) {
        lastAkwamStatusMessage = "الموسم أو الحلقة غير متوفرة على أكوام"
        AppDiagnosticsLogger.log(
          "Akwam",
          "Requested season $selectedSeasonNumber not found on Akwam (available seasons=${seasonUrlMap.keys}) -> الموسم أو الحلقة غير متوفرة على أكوام",
          isError = true
        )
        return ScrapedSeriesStructure(
          isSeries = true,
          seriesTitle = cleanSeriesTitleHint,
          currentSeason = selectedSeasonNumber,
          selectedSeasonNumber = selectedSeasonNumber,
          currentEpisodeNumber = selectedEpisodeNumber.coerceAtLeast(1),
          seasons = seasons
        )
      }

      val chosenHitUrl = seasonUrlMap[selectedSeasonNumber]
        ?: seasonUrlMap[1]
        ?: searchHits.first().url
      val chosenHitTitle = searchHits.firstOrNull { it.url == chosenHitUrl }?.title ?: searchHits.first().title
      AppDiagnosticsLogger.log("Akwam", "Matched title '$chosenHitTitle' -> $chosenHitUrl")
      targetContentUrl = chosenHitUrl
    }

    // 2. Fetch the target /series/, /episode/, or /movie/ page
    var (code, html, finalUrl) = try {
      executeAkwamGet(targetContentUrl, "$base/")
    } catch (_: Exception) {
      Triple(0, "", targetContentUrl)
    }
    if (code !in 200..299 || html.isBlank()) {
      // Retry once
      val retryPair = try {
        executeAkwamGet(targetContentUrl, "$base/")
      } catch (_: Exception) {
        Triple(0, "", targetContentUrl)
      }
      code = retryPair.first
      html = retryPair.second
      finalUrl = retryPair.third
    }

    if (code !in 200..299 || html.isBlank()) {
      lastAkwamStatusMessage = "المصدر غير متاح حاليا"
      return ScrapedSeriesStructure(
        isSeries = selectedEpisodeNumber > 0,
        seriesTitle = cleanSeriesTitleHint,
        currentSeason = selectedSeasonNumber,
        selectedSeasonNumber = selectedSeasonNumber,
        currentEpisodeNumber = selectedEpisodeNumber.coerceAtLeast(1),
        seasons = seasons
      )
    }

    val doc = Jsoup.parse(html, finalUrl)
    val pageTitleText = doc.selectFirst("h1.entry-title, h1")?.text()?.trim().orEmpty()
    val effectiveSeriesTitle = stripEpisodeAndSeasonSuffix(pageTitleText).ifBlank { cleanSeriesTitleHint }
    val pageSeasonNumber = extractSeasonNumberFromText("$pageTitleText $finalUrl") ?: selectedSeasonNumber.coerceAtLeast(1)

    // If user requested a specific season > 1 and the loaded series page explicitly belongs to a different season
    if (selectedSeasonNumber > 1 &&
        extractSeasonNumberFromText("$pageTitleText $finalUrl") != null &&
        pageSeasonNumber != selectedSeasonNumber &&
        !seasonUrlMap.containsKey(selectedSeasonNumber)
    ) {
      lastAkwamStatusMessage = "الموسم أو الحلقة غير متوفرة على أكوام"
      AppDiagnosticsLogger.log(
        "Akwam",
        "Loaded page is season $pageSeasonNumber but requested season $selectedSeasonNumber -> الموسم أو الحلقة غير متوفرة على أكوام",
        isError = true
      )
      return ScrapedSeriesStructure(
        isSeries = true,
        seriesTitle = effectiveSeriesTitle,
        currentSeason = selectedSeasonNumber,
        selectedSeasonNumber = selectedSeasonNumber,
        currentEpisodeNumber = selectedEpisodeNumber.coerceAtLeast(1),
        seasons = seasons
      )
    }

    val isMoviePage = finalUrl.contains("/movie/") && !finalUrl.contains("/series/") && !finalUrl.contains("/episode/")
    var targetPlayPageUrl = finalUrl
    var activeEpNumber = if (selectedEpisodeNumber > 0) selectedEpisodeNumber else 1

    if (!isMoviePage) {
      val akwamEpisodePathRegex = Regex("/episode/\\d+", RegexOption.IGNORE_CASE)
      val akwamSeriesPathRegex = Regex("/series/\\d+", RegexOption.IGNORE_CASE)
      // Parse episodes from /series/{id}/{slug} (or sibling episode links on /episode/ page)
      val seenEpNums = mutableSetOf<Int>()
      val epAnchors = doc.select(
        "div#series-episodes a[href*='/episode/'], div.bg-primary2 a[href*='/episode/'], div.widget-body a[href*='/episode/'], h2 a[href*='/episode/'], a[href*='/episode/']"
      )
      for (a in epAnchors) {
        val epUrl = a.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, a.attr("href")) }.trim()
        if (!epUrl.startsWith("http") ||
            !StreamingPortal.belongsToPortalDomain(epUrl, StreamingPortal.AKWAM) ||
            !akwamEpisodePathRegex.containsMatchIn(epUrl)
        ) continue
        val containerText = a.parent()?.text()?.trim().orEmpty()
        val linkText = a.text().trim().ifBlank { containerText }
        val epNum = parseAkwamEpisodeNumber(linkText, epUrl) ?: continue
        if (seenEpNums.add(epNum)) {
          episodes.add(
            ScrapedEpisodeItem(
              episodeNumber = epNum,
              title = "الحلقة $epNum",
              url = epUrl,
              seasonNumber = pageSeasonNumber
            )
          )
        }
      }
      episodes.sortBy { it.episodeNumber }

      if (seasons.isEmpty()) {
        seasons.add(
          ScrapedSeasonItem(
            seasonNumber = pageSeasonNumber,
            title = "الموسم $pageSeasonNumber",
            url = finalUrl
          )
        )
      }

      if (finalUrl.contains("/series/")) {
        if (episodes.isEmpty()) {
          lastAkwamStatusMessage = "الموسم أو الحلقة غير متوفرة على أكوام"
          AppDiagnosticsLogger.log("Akwam", "Series page $finalUrl has 0 episodes -> الموسم أو الحلقة غير متوفرة على أكوام", isError = true)
          return ScrapedSeriesStructure(
            isSeries = true,
            seriesTitle = effectiveSeriesTitle,
            currentSeason = pageSeasonNumber,
            selectedSeasonNumber = pageSeasonNumber,
            currentEpisodeNumber = activeEpNumber,
            seasons = seasons,
            episodes = episodes
          )
        }

        val requestedEp = if (selectedEpisodeNumber > 0) {
          episodes.firstOrNull { it.episodeNumber == selectedEpisodeNumber }
        } else {
          episodes.firstOrNull { it.episodeNumber == 1 } ?: episodes.first()
        }

        if (requestedEp == null) {
          lastAkwamStatusMessage = "الموسم أو الحلقة غير متوفرة على أكوام"
          AppDiagnosticsLogger.log(
            "Akwam",
            "Requested episode $selectedEpisodeNumber not found in Akwam series $finalUrl (available=${episodes.map { it.episodeNumber }}) -> الموسم أو الحلقة غير متوفرة على أكوام",
            isError = true
          )
          return ScrapedSeriesStructure(
            isSeries = true,
            seriesTitle = effectiveSeriesTitle,
            currentSeason = pageSeasonNumber,
            selectedSeasonNumber = pageSeasonNumber,
            currentEpisodeNumber = selectedEpisodeNumber,
            seasons = seasons,
            episodes = episodes
          )
        }

        targetPlayPageUrl = requestedEp.url
        activeEpNumber = requestedEp.episodeNumber
        AppDiagnosticsLogger.log("Akwam", "Selected episode S${pageSeasonNumber}E${activeEpNumber} -> $targetPlayPageUrl")
      } else if (finalUrl.contains("/episode/")) {
        val currentEpFromUrl = parseAkwamEpisodeNumber("$pageTitleText ${doc.title()}", finalUrl)
        if (currentEpFromUrl != null) {
          seenEpNums.add(currentEpFromUrl)
          val existingIdx = episodes.indexOfFirst { it.episodeNumber == currentEpFromUrl }
          val currentEpItem = ScrapedEpisodeItem(
            episodeNumber = currentEpFromUrl,
            title = "الحلقة $currentEpFromUrl",
            url = finalUrl,
            seasonNumber = pageSeasonNumber
          )
          if (existingIdx >= 0) {
            episodes[existingIdx] = currentEpItem
          } else {
            episodes.add(currentEpItem)
          }
          episodes.sortBy { it.episodeNumber }
        }

        // Akwam /episode/ pages only expose 2 neighbor links (prev/next).
        // Always resolve the parent /series/{id}/{slug} link to harvest the full season episode list so AutoNext (E1 -> E2 -> ... -> E6) never loses episodes!
        val parentSeriesUrl = doc.select("a[href*='/series/']")
          .map { it.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, it.attr("href")) }.trim() }
          .firstOrNull {
            it.startsWith("http") &&
              StreamingPortal.belongsToPortalDomain(it, StreamingPortal.AKWAM) &&
              akwamSeriesPathRegex.containsMatchIn(it)
          }
          .orEmpty()

        if (parentSeriesUrl.isNotBlank()) {
          try {
            val (sCode, sHtml, sFinalUrl) = executeAkwamGet(parentSeriesUrl, finalUrl)
            if (sCode in 200..299 && sHtml.isNotBlank()) {
              val sDoc = Jsoup.parse(sHtml, sFinalUrl)
              val sEpAnchors = sDoc.select(
                "div#series-episodes a[href*='/episode/'], div.bg-primary2 a[href*='/episode/'], div.widget-body a[href*='/episode/'], h2 a[href*='/episode/'], a[href*='/episode/']"
              )
              for (a in sEpAnchors) {
                val epUrl = a.absUrl("href").ifBlank { resolveRelativeUrl(sFinalUrl, a.attr("href")) }.trim()
                if (!epUrl.startsWith("http") ||
                    !StreamingPortal.belongsToPortalDomain(epUrl, StreamingPortal.AKWAM) ||
                    !akwamEpisodePathRegex.containsMatchIn(epUrl)
                ) continue
                val containerText = a.parent()?.text()?.trim().orEmpty()
                val linkText = a.text().trim().ifBlank { containerText }
                val epNum = parseAkwamEpisodeNumber(linkText, epUrl) ?: continue
                if (seenEpNums.add(epNum)) {
                  episodes.add(
                    ScrapedEpisodeItem(
                      episodeNumber = epNum,
                      title = "الحلقة $epNum",
                      url = epUrl,
                      seasonNumber = pageSeasonNumber
                    )
                  )
                }
              }
              episodes.sortBy { it.episodeNumber }
              if (seasons.size == 1 && seasons.first().url == finalUrl) {
                seasons[0] = seasons[0].copy(url = sFinalUrl)
              }
              AppDiagnosticsLogger.log(
                "Akwam",
                "Resolved full season episode list (${episodes.size} episodes) from parent series ${maskUrl(sFinalUrl)}"
              )
            }
          } catch (e: Exception) {
            AppDiagnosticsLogger.log("Akwam", "Parent series episode list fetch skipped: ${e.message}")
          }
        }

        // If user or AutoNext explicitly requested an episode number, ensure we extract from that exact episode's URL
        if (selectedEpisodeNumber > 0 && (currentEpFromUrl == null || currentEpFromUrl != selectedEpisodeNumber)) {
          val matchingSibling = episodes.firstOrNull { it.episodeNumber == selectedEpisodeNumber }
          if (matchingSibling != null) {
            targetPlayPageUrl = matchingSibling.url
            activeEpNumber = matchingSibling.episodeNumber
            AppDiagnosticsLogger.log("Akwam", "Switched target episode page to S${pageSeasonNumber}E${activeEpNumber} -> ${maskUrl(targetPlayPageUrl)}")
          } else if (parentSeriesUrl.startsWith("http")) {
            return scrapeAkwamSeriesAndWatch(
              pageUrl = parentSeriesUrl,
              titleHint = effectiveSeriesTitle,
              selectedSeasonNumber = selectedSeasonNumber,
              selectedEpisodeNumber = selectedEpisodeNumber
            )
          }
        } else if (currentEpFromUrl != null) {
          activeEpNumber = currentEpFromUrl
        }
      }
    }

    // 3. Extract direct .mp4 stream at play time ONLY (following /link/... -> /watch/... -> <source video/mp4>)
    val streamResolution = extractAkwamDirectMp4WithRetry(
      targetPageUrl = targetPlayPageUrl,
      refererUrl = "$base/"
    )

    val watchServers = if (streamResolution.primaryStreamUrl.isNotBlank()) {
      streamResolution.detectedQualities
        .filter { !it.isAuto && it.streamUrl.isNotBlank() }
        .mapIndexed { index, q ->
          ScrapedWatchServer(
            id = "akwam_mp4_${q.height}_${index + 1}",
            name = "أكوام مباشر • ${q.height}p",
            embedUrl = q.streamUrl,
            qualityLabel = "${q.height}p MP4",
            isDirectEmbed = true
          )
        }
        .ifEmpty {
          listOf(
            ScrapedWatchServer(
              id = "akwam_mp4_default",
              name = "أكوام مباشر • MP4",
              embedUrl = streamResolution.primaryStreamUrl,
              qualityLabel = "720p MP4",
              isDirectEmbed = true
            )
          )
        }
    } else {
      emptyList()
    }

    val nextEp = if (!isMoviePage && episodes.isNotEmpty()) {
      episodes.firstOrNull { it.episodeNumber == activeEpNumber + 1 }
    } else null

    return ScrapedSeriesStructure(
      isSeries = !isMoviePage,
      seriesTitle = effectiveSeriesTitle,
      currentSeason = if (isMoviePage) 0 else pageSeasonNumber,
      selectedSeasonNumber = if (isMoviePage) 0 else pageSeasonNumber,
      currentEpisodeNumber = if (isMoviePage) 0 else activeEpNumber,
      seasons = seasons,
      episodes = episodes,
      nextEpisode = nextEp,
      watchServers = ServerRanker.rankServers(StreamingPortal.AKWAM.id, watchServers),
      bestCleanPlayerUrl = targetPlayPageUrl,
      directStreamUrl = streamResolution.primaryStreamUrl,
      directStreamReferer = streamResolution.refererUrl.ifBlank { "${akwamBaseUrl()}/" },
      directStreamOrigin = streamResolution.originUrl,
      detectedQualities = streamResolution.detectedQualities
    )
  }

  // ============================================================================
  // 3. SMART SEASONS & EPISODES SCRAPER FOR SIDE PANEL IN WATCH VIEW
  // ============================================================================

  private fun extractOrigin(url: String, fallback: String): String {
    return try {
      val uri = java.net.URI(url)
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        "${uri.scheme}://${uri.host}"
      } else {
        fallback.trimEnd('/')
      }
    } catch (_: Exception) {
      fallback.trimEnd('/')
    }
  }

  private fun isCloudflareOrBlockedHtml(httpCode: Int, html: String): Boolean {
    if (httpCode == 403 || httpCode == 503 || httpCode == 429) return true
    if (html.length < 4000) {
      val lower = html.lowercase()
      if (lower.contains("cf-browser-verification") ||
        lower.contains("just a moment...") ||
        lower.contains("attention required! | cloudflare") ||
        lower.contains("/cdn-cgi/challenge-platform") ||
        lower.contains("checking your browser before accessing")
      ) {
        return true
      }
    }
    return false
  }

  private fun resolveTopCinemaAjaxEmbed(
    origin: String,
    postId: String,
    serverNum: String,
    refererUrl: String,
    themeHint: String = ""
  ): String {
    return try {
      val cleanOrigin = origin.trimEnd('/')
      val refererOrigin = extractOrigin(refererUrl, cleanOrigin).trimEnd('/')
      val sanitizedTheme = themeHint.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
      val themesToTry = buildList {
        if (sanitizedTheme.isNotBlank()) add(sanitizedTheme)
        for (fallbackTheme in listOf("movies2023", "movies2024", "TopCinema", "topcinema")) {
          if (!contains(fallbackTheme)) add(fallbackTheme)
        }
      }
      val originsToTry = buildList {
        if (refererOrigin.startsWith("http")) add(refererOrigin)
        if (cleanOrigin.startsWith("http") && cleanOrigin != refererOrigin) add(cleanOrigin)
      }
      val cookieHeader = safeGetWebViewCookie(refererUrl).ifBlank { safeGetWebViewCookie(cleanOrigin) }

      for (targetOrigin in originsToTry) {
        for (themeName in themesToTry) {
          val ajaxUrl = "$targetOrigin/wp-content/themes/$themeName/AjaxCenter/Single/Server.php"
          val reqBuilder = Request.Builder()
            .url(ajaxUrl)
            .post(FormBody.Builder().add("id", postId).add("i", serverNum).build())
            .header("User-Agent", desktopUserAgent)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", targetOrigin)
            .header("Referer", refererUrl.ifBlank { "$targetOrigin/" })
          if (cookieHeader.isNotBlank()) {
            reqBuilder.header("Cookie", cookieHeader)
          }

          val resolvedFromResp = try {
            fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
              if (!resp.isSuccessful) {
                ""
              } else {
                val ajaxHtml = resp.body?.string().orEmpty()
                val unescapedHtml = ajaxHtml.replace("\\/", "/").replace("\\\"", "\"")
                val matcher = iframeSrcPattern.matcher(ajaxHtml)
                val unescapedMatcher = iframeSrcPattern.matcher(unescapedHtml)
                val dataSrcMatch = Regex("""(?:data-src|src)\s*=\s*["']((?:https?:)?//[^"']+)["']""", RegexOption.IGNORE_CASE)
                  .find(unescapedHtml)
                  ?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val raw = when {
                  matcher.find() -> matcher.group(1)?.trim().orEmpty()
                  unescapedMatcher.find() -> unescapedMatcher.group(1)?.trim().orEmpty()
                  dataSrcMatch.isNotBlank() -> dataSrcMatch
                  else -> Regex("""(?:https?:)?//[^\s"'<>\\]+""", RegexOption.IGNORE_CASE)
                    .findAll(unescapedHtml)
                    .map { it.value.trim() }
                    .firstOrNull { candidate ->
                      val lowerC = candidate.lowercase()
                      !lowerC.contains("/wp-content/") &&
                        !lowerC.endsWith(".css") &&
                        !lowerC.endsWith(".js") &&
                        !lowerC.endsWith(".png") &&
                        !lowerC.endsWith(".jpg") &&
                        !lowerC.startsWith(targetOrigin.lowercase()) &&
                        !lowerC.startsWith(targetOrigin.removePrefix("https:").removePrefix("http:").lowercase())
                    }.orEmpty()
                }
                val normalized = when {
                  raw.startsWith("//") -> "https:$raw"
                  else -> raw
                }
                normalized
              }
            }
          } catch (_: Exception) {
            ""
          }
          if (resolvedFromResp.startsWith("http", ignoreCase = true)) {
            AppDiagnosticsLogger.log("TopCinemaAjax", "Resolved server #$serverNum (post=$postId) -> $resolvedFromResp")
            return resolvedFromResp
          }
        }
      }
      ""
    } catch (_: Exception) {
      ""
    }
  }

  suspend fun scrapeSeasonsAndEpisodes(
    pageUrl: String,
    portal: StreamingPortal,
    titleHint: String = "",
    selectedSeasonNumber: Int = 1,
    selectedEpisodeNumber: Int = 1,
    preferredServerName: String = "",
    preferredServerEmbedUrl: String = ""
  ): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val scrapeStartMs = System.currentTimeMillis()
    var normalizedWatchUrl = StreamingPortal.sanitizePortalWatchUrl(pageUrl.trim(), portal)
    if (portal == StreamingPortal.EGYBEST) {
      return@withContext EgyBestClient.scrapeTitlePage(normalizedWatchUrl)
    }
    if (portal == StreamingPortal.ARABSEED) {
      return@withContext ArabSeedClient.scrapeSeriesAndServers(
        targetUrl = normalizedWatchUrl,
        titleHint = titleHint,
        selectedSeasonHint = selectedSeasonNumber
      )
    }
    val cleanSeriesTitleHint = stripEpisodeAndSeasonSuffix(titleHint).ifBlank { titleHint.trim() }
    val seasons = mutableListOf<ScrapedSeasonItem>()
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val watchServers = mutableListOf<ScrapedWatchServer>()
    val seenEmbedUrls = mutableSetOf<String>()
    var capturedTopCinemaHtml = ""

    // Cloud details intentionally bypassed: keep fast cloud search, use local scraper for reliable direct streams
    if (false && CloudScraperClient.isEnabled &&
      !StreamingPortal.isEmbedIframeUrl(normalizedWatchUrl) &&
      (portal == StreamingPortal.TOP_CINEMA || portal == StreamingPortal.AKWAM || portal == StreamingPortal.PORTAL_5)
    ) {
      val cloudDetails = CloudScraperClient.details(
        portal = portal,
        pageUrl = normalizedWatchUrl,
        titleHint = cleanSeriesTitleHint,
        selectedSeasonNumber = selectedSeasonNumber,
        selectedEpisodeNumber = selectedEpisodeNumber
      )
      if (cloudDetails != null && (cloudDetails.watchServers.isNotEmpty() || cloudDetails.episodes.isNotEmpty() || cloudDetails.directStreamUrl.isNotBlank())) {
        return@withContext cloudDetails
      }
    }

    // Akwam is a strictly direct-link ExoPlayer provider (plain OkHttp + Jsoup, NO WebView)
    if (portal == StreamingPortal.AKWAM || StreamingPortal.belongsToPortalDomain(normalizedWatchUrl, StreamingPortal.AKWAM)) {
      return@withContext scrapeAkwamSeriesAndWatch(
        pageUrl = normalizedWatchUrl,
        titleHint = titleHint,
        selectedSeasonNumber = selectedSeasonNumber,
        selectedEpisodeNumber = selectedEpisodeNumber
      )
    }

    // Safety guard: if an embed iframe URL was passed directly (e.g. from legacy history),
    // treat it as a direct embed server instead of scraping it as a portal watch page.
    if (StreamingPortal.isEmbedIframeUrl(normalizedWatchUrl)) {
      val hostName = extractFriendlyServerName(normalizedWatchUrl, 1)
      val directSrv = ScrapedWatchServer(
        id = "srv_1",
        name = "مشغل مباشر 1 • $hostName",
        embedUrl = normalizedWatchUrl,
        qualityLabel = "Auto HD",
        isDirectEmbed = true
      )
      val resolution = if (!isDynamicSpaEmbed(normalizedWatchUrl)) {
        resolveDirectStreamFromEmbed(normalizedWatchUrl, portal.homeUrl)
      } else {
        DirectStreamResolution(refererUrl = normalizedWatchUrl)
      }
      AppDiagnosticsLogger.log(
        "Scraper",
        "Bypassed portal HTML scrape for direct embed URL ($normalizedWatchUrl); directStream=${resolution.primaryStreamUrl.isNotBlank()}"
      )
      val isMovieDirect = normalizedWatchUrl.contains("/movie/", ignoreCase = true) ||
        normalizedWatchUrl.contains("فيلم") ||
        cleanSeriesTitleHint.contains("فيلم")
      return@withContext ScrapedSeriesStructure(
        isSeries = false,
        seriesTitle = cleanSeriesTitleHint,
        currentSeason = if (isMovieDirect || selectedEpisodeNumber <= 0) 0 else selectedSeasonNumber,
        selectedSeasonNumber = if (isMovieDirect || selectedEpisodeNumber <= 0) 0 else selectedSeasonNumber,
        currentEpisodeNumber = if (isMovieDirect || selectedEpisodeNumber <= 0) 0 else selectedEpisodeNumber,
        seasons = emptyList(),
        episodes = emptyList(),
        watchServers = listOf(directSrv),
        bestCleanPlayerUrl = normalizedWatchUrl,
        directStreamUrl = resolution.primaryStreamUrl,
        directStreamReferer = resolution.refererUrl.ifBlank { normalizedWatchUrl },
        directStreamOrigin = resolution.originUrl,
        detectedQualities = resolution.detectedQualities
      )
    }

    val decodedInitialUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
    val detectedSeasonFromText = extractSeasonNumberFromText("$titleHint $decodedInitialUrl")
    var effectiveSeasonNumber = if (selectedSeasonNumber > 1) selectedSeasonNumber else (detectedSeasonFromText ?: 1)

    val isArabicPortal = portal == StreamingPortal.TOP_CINEMA ||
      portal == StreamingPortal.LAROZA ||
      portal == StreamingPortal.PORTAL_5
    val portalSeasonMap = linkedMapOf<Int, String>()
    var showTokens = extractNormalizedShowTokens(cleanSeriesTitleHint.ifBlank { decodedInitialUrl })

    fun addServerIfValid(name: String, rawEmbedUrl: String, qualityLabel: String = "Auto HD", isDirect: Boolean = true) {
      val trimmed = rawEmbedUrl.trim()
      val cleanUrl = when {
        trimmed.startsWith("topcinema-ajax://") -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("/") -> resolveRelativeUrl(normalizedWatchUrl, trimmed)
        else -> trimmed
      }
      if (!cleanUrl.startsWith("http") && !cleanUrl.startsWith("topcinema-ajax://")) return
      val lower = cleanUrl.lowercase()
      val pathNoQuery = lower.substringBefore('?').substringBefore('#')
      if (pathNoQuery.endsWith(".jpg") ||
          pathNoQuery.endsWith(".jpeg") ||
          pathNoQuery.endsWith(".png") ||
          pathNoQuery.endsWith(".webp") ||
          pathNoQuery.endsWith(".gif") ||
          pathNoQuery.endsWith(".svg") ||
          pathNoQuery.endsWith(".ico") ||
          pathNoQuery.endsWith(".css") ||
          pathNoQuery.endsWith(".woff2")
      ) return
      if (lower.contains("/search") ||
          lower.contains("?q=") ||
          lower.contains("&q=") ||
          lower.contains("?s=") ||
          lower.contains("&s=") ||
          lower.contains("?query=") ||
          lower.contains("&query=") ||
          lower.contains("search.php")
      ) return
      if (lower.contains("vidsrc.xyz") ||
          lower.contains("facebook.com") ||
          lower.contains("twitter.com") ||
          lower.contains("x.com/") ||
          lower.contains("instagram.com") ||
          lower.contains("t.me/") ||
          lower.contains("telegram.me") ||
          lower.contains("google.com/recaptcha") ||
          lower.contains("googletagmanager") ||
          lower.contains("doubleclick") ||
          lower.contains("adsterra") ||
          lower.contains("luugy") ||
          lower.contains("/account/login") ||
          lower.contains("wp-login.php")
      ) return
      if (seenEmbedUrls.add(cleanUrl)) {
        watchServers.add(
          ScrapedWatchServer(
            id = "srv_${watchServers.size + 1}",
            name = name,
            embedUrl = cleanUrl,
            qualityLabel = qualityLabel,
            isDirectEmbed = isDirect
          )
        )
      }
    }

    fun extractServersFromDocument(doc: org.jsoup.nodes.Document, pageOrigin: String) {
      collectServersFromDocument(
        doc = doc,
        pageOrigin = pageOrigin,
        baseUrl = normalizedWatchUrl,
        portal = portal,
        addServer = ::addServerIfValid,
        resolveTopCinemaAjax = { origin, postId, serverNum ->
          resolveTopCinemaAjaxEmbed(origin, postId, serverNum, normalizedWatchUrl)
        },
        hasDirectServerAlready = { watchServers.any { it.isDirectEmbed } }
      )
    }

    var okHttpBlockedByCloudflare = false

    fun fetchHtmlWithResolvedUrl(targetUrl: String): Pair<String, String> {
      if (!targetUrl.startsWith("http")) return "" to targetUrl
      val targetOrigin = extractOrigin(targetUrl, portal.homeUrl)
      val cookieHeader = safeGetWebViewCookie(targetUrl)
      return try {
        val reqBuilder = Request.Builder()
          .url(targetUrl)
          .header("User-Agent", desktopUserAgent)
          .header("Referer", "$targetOrigin/")
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
        if (cookieHeader.isNotBlank()) reqBuilder.header("Cookie", cookieHeader)
        fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
          val finalUrl = resp.request.url.toString().ifBlank { targetUrl }
          val bodyStr = resp.body?.string().orEmpty()
          if (isCloudflareOrBlockedHtml(resp.code, bodyStr)) {
            okHttpBlockedByCloudflare = true
            AppDiagnosticsLogger.log("Scraper", "OkHttp blocked (HTTP ${resp.code}) on $targetUrl - falling back to WebView")
            "" to finalUrl
          } else {
            bodyStr to finalUrl
          }
        }
      } catch (_: Exception) {
        "" to targetUrl
      }
    }

    var activeDocTitle = ""

    try {
      // Case A: Fast OkHttp + Jsoup HTML Fetch First (8s hard callTimeout) before any WebView fallback
      if (normalizedWatchUrl.startsWith("http")) {
        var watchOrigin = extractOrigin(normalizedWatchUrl, portal.homeUrl)
        var (html, resolvedHttpUrl) = fetchHtmlWithResolvedUrl(normalizedWatchUrl)
        if (resolvedHttpUrl.startsWith("http")) {
          watchOrigin = extractOrigin(resolvedHttpUrl, watchOrigin)
        }

        if (html.isNotBlank()) {
          if (portal == StreamingPortal.TOP_CINEMA && capturedTopCinemaHtml.isBlank()) {
            capturedTopCinemaHtml = html
            val lazyItems = TopCinemaAjaxHelper.parseServerItems(html)
            if (lazyItems.isNotEmpty() && watchServers.isEmpty()) {
              for (li in lazyItems) {
                if (li.dataServer != "0") {
                  val lazyUri = TopCinemaAjaxHelper.buildLazyAjaxUri(
                    origin = watchOrigin,
                    postId = li.dataId,
                    serverNum = li.dataServer,
                    spanLabel = li.spanName
                  )
                  addServerIfValid(
                    name = "سيرفر توب سينما • ${li.spanName}",
                    rawEmbedUrl = lazyUri,
                    qualityLabel = "مترجم HD",
                    isDirect = true
                  )
                }
              }
            }
          }
          var doc = Jsoup.parse(html, resolvedHttpUrl)
          activeDocTitle = doc.title()

          // Stage 0 (Arabic Portals): If the opened URL is a search page (e.g. TopCinema /search/?query=..., LaRoza search.php),
          // harvest ALL matching seasons first, then resolve to the real target season/episode page instead of scraping search cards as episodes!
          if (isArabicPortal && isArabicPortalSearchUrl(normalizedWatchUrl)) {
            collectArabicPortalSeasonsFromDoc(doc, resolvedHttpUrl, portal, showTokens, portalSeasonMap)
            // On TopCinema long-running shows, check page 2 of search results if Season 1 isn't on page 1
            if (portal == StreamingPortal.TOP_CINEMA && portalSeasonMap.size >= 3 && !portalSeasonMap.containsKey(1)) {
              val page2Link = doc.selectFirst("a[href*='/page/2']")?.attr("href")?.trim().orEmpty()
              if (page2Link.isNotBlank()) {
                val (p2Html, p2Url) = fetchHtmlWithResolvedUrl(resolveRelativeUrl(resolvedHttpUrl, page2Link))
                if (p2Html.isNotBlank()) {
                  collectArabicPortalSeasonsFromDoc(Jsoup.parse(p2Html, p2Url), p2Url, portal, showTokens, portalSeasonMap)
                }
              }
            }

            val preferredTargetUrl = when {
              selectedSeasonNumber > 1 && portalSeasonMap.containsKey(selectedSeasonNumber) -> portalSeasonMap[selectedSeasonNumber]
              portalSeasonMap.containsKey(1) -> portalSeasonMap[1]
              portalSeasonMap.isNotEmpty() -> portalSeasonMap[portalSeasonMap.keys.min()]
              else -> findBestMatchingCardUrl(doc, resolvedHttpUrl, portal, showTokens)
            }

            if (!preferredTargetUrl.isNullOrBlank() && !isArabicPortalSearchUrl(preferredTargetUrl)) {
              normalizedWatchUrl = StreamingPortal.sanitizePortalWatchUrl(preferredTargetUrl, portal)
              val (targetHtml, targetFinalUrl) = fetchHtmlWithResolvedUrl(normalizedWatchUrl)
              if (targetHtml.isNotBlank()) {
                resolvedHttpUrl = targetFinalUrl
                watchOrigin = extractOrigin(targetFinalUrl, watchOrigin)
                doc = Jsoup.parse(targetHtml, targetFinalUrl)
                activeDocTitle = doc.title()
              }
            }
          }

          // Re-sync show tokens from resolved URL / page title if titleHint was empty or generic
          val decodedCurrentUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
          if (showTokens.isEmpty()) {
            showTokens = extractNormalizedShowTokens(activeDocTitle.ifBlank { decodedCurrentUrl })
          }

          // Recompute effectiveSeasonNumber from the ACTUAL resolved watch/series URL (never stay stuck on Season 1 when S13 is loaded!)
          if (selectedSeasonNumber <= 1) {
            val resolvedSeasonFromPage = extractSeasonNumberFromText(decodedCurrentUrl)
              ?: extractSeasonNumberFromText(activeDocTitle)
            if (resolvedSeasonFromPage != null && resolvedSeasonFromPage in 1..40) {
              effectiveSeasonNumber = resolvedSeasonFromPage
            }
          }

          extractServersFromDocument(doc, watchOrigin)

          val seenEpNums = mutableSetOf<Int>()
          if (isArabicPortal) {
            // Harvest seasons & active-season episodes cleanly with strict show-token & season filtering
            collectArabicPortalSeasonsFromDoc(doc, resolvedHttpUrl, portal, showTokens, portalSeasonMap)
            collectArabicPortalEpisodesFromDoc(
              doc = doc,
              baseUrl = resolvedHttpUrl,
              portal = portal,
              activeSeasonNumber = effectiveSeasonNumber,
              showTokens = showTokens,
              episodes = episodes,
              seenEpNums = seenEpNums
            )

            // Stage 1b: If we landed on a /watch/ page or single episode page and are missing other seasons or episodes,
            // follow the parent /series/ (TopCinema) page ONCE!
            if (!okHttpBlockedByCloudflare && (portalSeasonMap.size <= 1 || episodes.isEmpty())) {
              val parentCandidates = mutableListOf<String>()
              if (portal == StreamingPortal.TOP_CINEMA) {
                findParentOverviewLink(doc, resolvedHttpUrl, listOf("/series/"), showTokens)?.let { parentCandidates.add(it) }
                // On TopCinema, /watch/ pages sometimes omit the /series/ link that lives on the non-/watch/ episode details page
                if (parentCandidates.isEmpty() && normalizedWatchUrl.contains("/watch", ignoreCase = true)) {
                  val detailsUrl = normalizedWatchUrl.substringBefore("/watch").trimEnd('/') + "/"
                  if (detailsUrl != normalizedWatchUrl) parentCandidates.add(detailsUrl)
                }
              }

              val visitedParents = mutableSetOf(normalizedWatchUrl.trimEnd('/').lowercase())
              for (parentUrl in parentCandidates.take(2)) {
                val normParent = parentUrl.trimEnd('/').lowercase()
                if (!visitedParents.add(normParent)) continue
                val (pHtml, pFinalUrl) = fetchHtmlWithResolvedUrl(parentUrl)
                if (pHtml.isBlank()) continue
                val pDoc = Jsoup.parse(pHtml, pFinalUrl)
                collectArabicPortalSeasonsFromDoc(pDoc, pFinalUrl, portal, showTokens, portalSeasonMap)
                if (episodes.isEmpty()) {
                  collectArabicPortalEpisodesFromDoc(
                    doc = pDoc,
                    baseUrl = pFinalUrl,
                    portal = portal,
                    activeSeasonNumber = effectiveSeasonNumber,
                    showTokens = showTokens,
                    episodes = episodes,
                    seenEpNums = seenEpNums
                  )
                }
                // If TopCinema details page revealed the parent /series/ URL and we still have <= 1 season, fetch /series/ once
                if (portal == StreamingPortal.TOP_CINEMA && portalSeasonMap.size <= 1 && !parentUrl.contains("/series/", ignoreCase = true)) {
                  val seriesLink = findParentOverviewLink(pDoc, pFinalUrl, listOf("/series/"), showTokens)
                  if (!seriesLink.isNullOrBlank() && visitedParents.add(seriesLink.trimEnd('/').lowercase())) {
                    val (sHtml, sFinalUrl) = fetchHtmlWithResolvedUrl(seriesLink)
                    if (sHtml.isNotBlank()) {
                      val sDoc = Jsoup.parse(sHtml, sFinalUrl)
                      collectArabicPortalSeasonsFromDoc(sDoc, sFinalUrl, portal, showTokens, portalSeasonMap)
                      if (episodes.isEmpty()) {
                        collectArabicPortalEpisodesFromDoc(
                          doc = sDoc,
                          baseUrl = sFinalUrl,
                          portal = portal,
                          activeSeasonNumber = effectiveSeasonNumber,
                          showTokens = showTokens,
                          episodes = episodes,
                          seenEpNums = seenEpNums
                        )
                      }
                    }
                  }
                }
              }
            }

            // Stage 2 (Multi-Season Live Origin Search Discovery):
            // Many Arabic portals (TopCinema, LaRoza) index each season/part as a separate WordPress post
            // without cross-linking all parts inside /watch/. Query the live portal search ONCE to aggregate ALL parts!
            val looksLikeTvSeries = episodes.isNotEmpty() ||
              portalSeasonMap.isNotEmpty() ||
              effectiveSeasonNumber > 1 ||
              titleHint.contains("مسلسل", ignoreCase = true) ||
              titleHint.contains("حلقة", ignoreCase = true) ||
              titleHint.contains("الموسم", ignoreCase = true) ||
              titleHint.contains("الجزء", ignoreCase = true) ||
              titleHint.contains("انمي", ignoreCase = true) ||
              titleHint.contains("أنمي", ignoreCase = true) ||
              decodedCurrentUrl.contains("/series/", ignoreCase = true) ||
              decodedCurrentUrl.contains("/season/", ignoreCase = true) ||
              decodedCurrentUrl.contains("/serie/", ignoreCase = true) ||
              decodedCurrentUrl.contains("/episode/", ignoreCase = true) ||
              decodedCurrentUrl.contains("/anime/", ignoreCase = true) ||
              decodedCurrentUrl.contains("/watch/", ignoreCase = true) ||
              decodedCurrentUrl.contains("مسلسل") ||
              decodedCurrentUrl.contains("الحلقة") ||
              decodedCurrentUrl.contains("الموسم") ||
              decodedCurrentUrl.contains("الجزء") ||
              activeDocTitle.contains("مسلسل") ||
              activeDocTitle.contains("الموسم") ||
              activeDocTitle.contains("الجزء")

            if (looksLikeTvSeries && !okHttpBlockedByCloudflare && (portalSeasonMap.size <= 1 || episodes.isEmpty()) && showTokens.isNotEmpty()) {
              val showQuery = showTokens.joinToString(" ")
              val encodedQuery = try { URLEncoder.encode(showQuery, "UTF-8") } catch (_: Exception) { showQuery.replace(" ", "+") }
              val searchCandidates = when (portal) {
                StreamingPortal.TOP_CINEMA -> listOf(
                  "$watchOrigin/search/?query=$encodedQuery&type=all",
                  "$watchOrigin/?s=$encodedQuery"
                )
                StreamingPortal.LAROZA -> listOf("$watchOrigin/search.php?keywords=$encodedQuery")
                else -> emptyList()
              }

              for (searchUrl in searchCandidates) {
                val (sHtml, sFinalUrl) = fetchHtmlWithResolvedUrl(searchUrl)
                if (sHtml.isBlank()) continue
                val sDoc = Jsoup.parse(sHtml, sFinalUrl)
                collectArabicPortalSeasonsFromDoc(sDoc, sFinalUrl, portal, showTokens, portalSeasonMap)
                if (portal == StreamingPortal.LAROZA && episodes.isEmpty()) {
                  collectArabicPortalEpisodesFromDoc(
                    doc = sDoc,
                    baseUrl = sFinalUrl,
                    portal = portal,
                    activeSeasonNumber = effectiveSeasonNumber,
                    showTokens = showTokens,
                    episodes = episodes,
                    seenEpNums = seenEpNums
                  )
                }
                // For TopCinema shows with many seasons (e.g. American Horror Story 13 seasons), check page 2 once if Season 1 isn't found yet
                if (portal == StreamingPortal.TOP_CINEMA && portalSeasonMap.size >= 3 && !portalSeasonMap.containsKey(1)) {
                  val page2Href = sDoc.selectFirst("a[href*='/page/2']")?.attr("href")?.trim().orEmpty()
                  if (page2Href.isNotBlank()) {
                    val (p2Html, p2Url) = fetchHtmlWithResolvedUrl(resolveRelativeUrl(sFinalUrl, page2Href))
                    if (p2Html.isNotBlank()) {
                      collectArabicPortalSeasonsFromDoc(Jsoup.parse(p2Html, p2Url), p2Url, portal, showTokens, portalSeasonMap)
                    }
                  }
                }
                if (portalSeasonMap.size > 1) break
              }
            }

            // Convert discovered portalSeasonMap into sorted seasons list
            for ((sNum, sUrl) in portalSeasonMap.entries.sortedBy { it.key }) {
              seasons.add(
                ScrapedSeasonItem(
                  seasonNumber = sNum,
                  title = "الموسم $sNum",
                  url = sUrl
                )
              )
            }
          } else {
            // Non-Arabic portals: keep fast existing anchor pass
            val seenSeasonNums = mutableSetOf<Int>()
            for (anchor in doc.select("a[href]")) {
              val rawHref = anchor.attr("href").trim()
              if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
              val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
              val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
              val decodedHref = try { java.net.URLDecoder.decode(rawHref, "UTF-8") } catch (_: Exception) { rawHref }
              val combined = "$titleAttr $cleanText $decodedHref"

              val sNum = extractSeasonNumberFromText(combined)
              if (sNum != null &&
                  sNum in 1..40 &&
                  !seenSeasonNums.contains(sNum) &&
                  (rawHref.contains("season", ignoreCase = true) || decodedHref.contains("الموسم") || cleanText.contains("الموسم") || titleAttr.contains("الموسم")) &&
                  !decodedHref.contains("الحلقة") && !decodedHref.contains("حلقة")
              ) {
                seenSeasonNums.add(sNum)
                seasons.add(
                  ScrapedSeasonItem(
                    seasonNumber = sNum,
                    title = "الموسم $sNum",
                    url = resolveRelativeUrl(normalizedWatchUrl, rawHref)
                  )
                )
              }

              val epMatch = episodeNumberRegex.find(combined)
              if (epMatch != null && !rawHref.contains("/category/") && !rawHref.contains("/tag/") && !rawHref.contains("/series/")) {
                val epNum = epMatch.groupValues[1].toIntOrNull()
                if (epNum != null && epNum in 1..2000 && !seenEpNums.contains(epNum)) {
                  seenEpNums.add(epNum)
                  val resolvedEp = resolveRelativeUrl(normalizedWatchUrl, rawHref).replace("video.php?vid=", "play.php?vid=")
                  episodes.add(
                    ScrapedEpisodeItem(
                      episodeNumber = epNum,
                      title = "الحلقة $epNum",
                      url = resolvedEp,
                      seasonNumber = effectiveSeasonNumber
                    )
                  )
                }
              }
            }
          }

          // Stage 3: If the opened URL was a series/season overview page OR a different episode card (e.g. TopCinema search returned Episode 8 while user requested Episode 5),
          // automatically switch to the target episode's watch page and extract its servers immediately!
          if (episodes.isNotEmpty()) {
            val decodedCurrWatch = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
            val currentDetectedEp = extractEpisodeNumberFromText(decodedCurrWatch)
            val targetEp = if (selectedEpisodeNumber > 0) {
              episodes.firstOrNull { it.episodeNumber == selectedEpisodeNumber }
            } else {
              null
            } ?: if (watchServers.isEmpty()) {
              episodes.sortedBy { it.episodeNumber }.firstOrNull()
            } else {
              null
            }

            val shouldSwitchToTargetEp = targetEp != null && (
              watchServers.isEmpty() ||
                (selectedEpisodeNumber > 0 && currentDetectedEp != selectedEpisodeNumber && targetEp.url != normalizedWatchUrl)
            )

            if (shouldSwitchToTargetEp && targetEp != null) {
              normalizedWatchUrl = targetEp.url
              val decodedEpUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
              if (selectedSeasonNumber <= 1) {
                extractSeasonNumberFromText(decodedEpUrl)?.takeIf { it in 1..40 }?.let { effectiveSeasonNumber = it }
              }
              watchServers.clear()
              seenEmbedUrls.clear()
              val (epHtml, epFinalUrl) = fetchHtmlWithResolvedUrl(normalizedWatchUrl)
              if (epHtml.isNotBlank()) {
                val epOrigin = extractOrigin(epFinalUrl, watchOrigin)
                val epDoc = Jsoup.parse(epHtml, epFinalUrl)
                extractServersFromDocument(epDoc, epOrigin)
              }
            }
          }
        }
      }

      // Case B: Resolve TMDB ID ONLY when needed (when portal HTML didn't yield direct servers or episodes are missing for a TV show).
      // Skipping unnecessary TMDB calls on fast portal pages saves 2-4 seconds per episode!
      val decodedCurrentForTvCheck = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
      val isExpectedTv = episodes.isNotEmpty() ||
        seasons.isNotEmpty() ||
        effectiveSeasonNumber > 1 ||
        titleHint.contains("مسلسل", ignoreCase = true) ||
        titleHint.contains("حلقة", ignoreCase = true) ||
        titleHint.contains("الحلقة", ignoreCase = true) ||
        titleHint.contains("الحلقه", ignoreCase = true) ||
        titleHint.contains("الموسم", ignoreCase = true) ||
        normalizedWatchUrl.contains("/tv/", ignoreCase = true) ||
        normalizedWatchUrl.contains("/series/", ignoreCase = true) ||
        normalizedWatchUrl.contains("/season/", ignoreCase = true) ||
        normalizedWatchUrl.contains("/serie/", ignoreCase = true) ||
        decodedCurrentForTvCheck.contains("مسلسل") ||
        decodedCurrentForTvCheck.contains("الحلقة") ||
        decodedInitialUrl.contains("مسلسل") ||
        decodedInitialUrl.contains("الحلقة")

      val hasPortalDirectServer = watchServers.any { it.isDirectEmbed }
      // Allow TMDB metadata fallback only when a TV page returned 0 seasons/episodes
      // (TMDB api.themoviedb.org works even when a portal's HTML was blocked by Cloudflare).
      val shouldQueryTmdb = (isExpectedTv && (seasons.isEmpty() || episodes.isEmpty())) ||
        (!okHttpBlockedByCloudflare && !hasPortalDirectServer)

      if (shouldQueryTmdb) {
        val flixerTmdbId = Regex("flixer\\.gd/(?:watch/)?(?:tv|movie)/(\\d+)", RegexOption.IGNORE_CASE)
          .find(normalizedWatchUrl)?.groupValues?.get(1)?.toIntOrNull()
        val tmdbIdMatch = Regex("/(?:tv|movie)/[^/]*/?([0-9]{2,8})|/(?:tv|movie)/([0-9]{2,8})|/(?:tv|movie)/[^/?#]*?-([0-9]{2,8})(?=/|$|\\?)").find(normalizedWatchUrl)
        var extractedTmdbId = flixerTmdbId
          ?: tmdbIdMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
        var resolvedMediaType = if (normalizedWatchUrl.contains("/movie/", ignoreCase = true)) {
          "movie"
        } else if (normalizedWatchUrl.contains("/tv/", ignoreCase = true) || isExpectedTv) {
          "tv"
        } else {
          "movie"
        }

        fun lookupTmdbIdByTitleOrUrl(): Pair<Int?, String> {
          val urlSlugTitle = Regex("/(?:tv|movie)/([^/?#]+)", RegexOption.IGNORE_CASE)
            .find(normalizedWatchUrl)?.groupValues?.get(1)
            ?.replace(Regex("-[0-9]{2,8}$"), "")
            ?.replace('-', ' ')
            ?.trim()
            .orEmpty()
          val candidateQueries = listOf(
            cleanMediaTitleForLookup(titleHint),
            cleanMediaTitleForLookup(urlSlugTitle)
          ).filter { it.length >= 2 }.distinct()

          for (q in candidateQueries) {
            try {
              val encoded = URLEncoder.encode(q, "UTF-8")
              val endpoint = if (isExpectedTv) "tv" else "multi"
              val searchUrl = "https://api.themoviedb.org/3/search/$endpoint?api_key=$tmdbKey&query=$encoded&include_adult=false&language=en-US"
              val req = Request.Builder().url(searchUrl).header("User-Agent", desktopUserAgent).build()
              val body = fastScraperClient.newCall(req).execute().use { it.body?.string().orEmpty() }
              if (body.isNotBlank()) {
                val resultsArr = JSONObject(body).optJSONArray("results")
                if (resultsArr != null && resultsArr.length() > 0) {
                  for (i in 0 until resultsArr.length()) {
                    val obj = resultsArr.getJSONObject(i)
                    val mt = if (endpoint == "tv") "tv" else obj.optString("media_type", "movie")
                    if (mt == "movie" || mt == "tv") {
                      val foundId = obj.optInt("id", 0).takeIf { it > 0 }
                      if (foundId != null) return foundId to mt
                    }
                  }
                }
              }
            } catch (_: Exception) {}
          }
          return null to resolvedMediaType
        }

        if (extractedTmdbId == null) {
          val (foundId, foundMt) = lookupTmdbIdByTitleOrUrl()
          if (foundId != null) {
            extractedTmdbId = foundId
            resolvedMediaType = foundMt
          }
        }

        val decodedUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
        val urlPathSeasonEpMatch = Regex("/tv/(?:[^/]+/)?[0-9]{2,8}/([0-9]{1,2})/([0-9]{1,4})").find(decodedUrl)
        val pathSeasonNum = urlPathSeasonEpMatch?.groupValues?.get(1)?.toIntOrNull()
        val pathEpNum = urlPathSeasonEpMatch?.groupValues?.get(2)?.toIntOrNull()

        val resolvedSeasonNum = if (selectedSeasonNumber > 1) {
          selectedSeasonNumber
        } else {
          pathSeasonNum ?: effectiveSeasonNumber
        }

        val rawEpNum = selectedEpisodeNumber.takeIf { it > 0 }
          ?: pathEpNum
          ?: episodeNumberRegex.find(decodedUrl)?.groupValues?.get(1)?.toIntOrNull()
          ?: episodeNumberRegex.find(titleHint)?.groupValues?.get(1)?.toIntOrNull()
          ?: 1

        // Never inject dead third-party iframe hosts (bingeapi, vidfast, vidlink, flixer, 2embed, superembed).
        // TMDB is used strictly for metadata (seasons/episodes structure when missing).
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("Scraper", "Fast scrape exception on $normalizedWatchUrl: ${e.message}")
    }

    // 7) Always add the site's native watch page LAST in the server list (only if it is NOT a /search, ?q=, or ?s= page)
    val lowerWatchUrl = normalizedWatchUrl.lowercase()
    val isSearchWatchUrl = lowerWatchUrl.contains("/search") ||
      lowerWatchUrl.contains("?q=") ||
      lowerWatchUrl.contains("&q=") ||
      lowerWatchUrl.contains("?s=") ||
      lowerWatchUrl.contains("&s=") ||
      lowerWatchUrl.contains("?query=") ||
      lowerWatchUrl.contains("search.php")
    if (!isSearchWatchUrl && watchServers.isEmpty()) {
      addServerIfValid(
        name = "سيرفر موقع ${portal.displayNameArabic} الأصلي",
        rawEmbedUrl = normalizedWatchUrl,
        qualityLabel = "المشغل الأصلي",
        isDirect = false
      )
    }

    // Case C: URL Pattern Inference if page is an episode URL and episodes list is still empty
    if (episodes.isEmpty()) {
      val decodedUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
      val urlEpMatch = Regex("(الحلق[ةه][\\s\\-_]+|(?:episode|ep)[\\s\\-_]+)([0-9]{1,4})(?=$|[^0-9])", RegexOption.IGNORE_CASE).find(decodedUrl)
      if (urlEpMatch != null) {
        val prefix = urlEpMatch.groupValues[1]
        for (ep in 1..12) {
          var epUrl = decodedUrl.replace(urlEpMatch.value, "$prefix$ep")
          if (portal == StreamingPortal.TOP_CINEMA && !epUrl.contains("/watch")) {
            epUrl = "${epUrl.trimEnd('/')}/watch/"
          }
          episodes.add(
            ScrapedEpisodeItem(
              episodeNumber = ep,
              title = "الحلقة $ep",
              url = epUrl,
              seasonNumber = effectiveSeasonNumber
            )
          )
        }
      }
    }

    // Ensure the active season is always represented in the seasons list
    val fallbackSeasonPrefix = "الموسم"
    if ((episodes.isNotEmpty() || seasons.isNotEmpty()) && seasons.none { it.seasonNumber == effectiveSeasonNumber }) {
      seasons.add(ScrapedSeasonItem(seasonNumber = effectiveSeasonNumber, title = "$fallbackSeasonPrefix $effectiveSeasonNumber", url = normalizedWatchUrl))
    }

    // TopCinema transient timeout guard: if fast-scrape returned only the synthetic raw watch page
    // (servers <= 1 && direct == false), perform ONE quick complementary retry (<= 6s) before fallback!
    if (portal == StreamingPortal.TOP_CINEMA &&
      !isSearchWatchUrl &&
      !okHttpBlockedByCloudflare &&
      watchServers.none { it.isDirectEmbed }
    ) {
      val retryClient = fastScraperClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
      val retryTarget = if (normalizedWatchUrl.contains("/watch", ignoreCase = true)) {
        normalizedWatchUrl
      } else {
        "${normalizedWatchUrl.trimEnd('/')}/watch/"
      }
      val retryOrigin = extractOrigin(retryTarget, portal.homeUrl)
      val retryCookies = safeGetWebViewCookie(retryTarget)
      try {
        val retryReq = Request.Builder()
          .url(retryTarget)
          .header("User-Agent", desktopUserAgent)
          .header("Referer", "$retryOrigin/")
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
          .apply { if (retryCookies.isNotBlank()) header("Cookie", retryCookies) }
          .build()
        retryClient.newCall(retryReq).execute().use { rResp ->
          val rFinal = rResp.request.url.toString().ifBlank { retryTarget }
          val rBody = rResp.body?.string().orEmpty()
          if (rResp.isSuccessful && rBody.isNotBlank() && !isCloudflareOrBlockedHtml(rResp.code, rBody)) {
            val rDoc = Jsoup.parse(rBody, rFinal)
            extractServersFromDocument(rDoc, retryOrigin)
          }
        }
      } catch (_: Throwable) {
      }
      AppDiagnosticsLogger.log(
        "SCRAPE_RETRY",
        "[SCRAPE_RETRY] portal=topcinema reason=fallback_only_1_server retryVia=direct servers=${watchServers.size}"
      )
    }

    val allDirectCandidates = watchServers.filter {
      it.isDirectEmbed && !it.embedUrl.startsWith("topcinema-ajax://")
    }
    // Filter out servers currently in the 10-minute circuit breaker cooldown
    val healthyDirectCandidates = allDirectCandidates.filterNot {
      isServerCircuitOpen(it.embedUrl, it.name)
    }
    val directCandidateServers = healthyDirectCandidates.ifEmpty { allDirectCandidates }
    var chosenServer = directCandidateServers.firstOrNull()
    var bestEmbedUrl = chosenServer?.embedUrl ?: if (isSearchWatchUrl) "" else normalizedWatchUrl
    var extractedDirectStream = ""
    var extractedStreamReferer = normalizedWatchUrl
    var extractedStreamOrigin = ""
    var detectedQualities = emptyList<VideoQualityOption>()

    val scrapeElapsedMs = System.currentTimeMillis() - scrapeStartMs
    AppDiagnosticsLogger.log(
      "Scraper",
      "Fast-scraped ${seasons.size} seasons (active=S$effectiveSeasonNumber), ${episodes.size} episodes, ${watchServers.size} servers in ${scrapeElapsedMs}ms from $normalizedWatchUrl"
    )

    // Resolve the saved/preferred server first when specified, otherwise resolve the primary server + fallbacks
    val matchedPreferredServer = if (preferredServerEmbedUrl.isNotBlank() || preferredServerName.isNotBlank()) {
      watchServers.firstOrNull { srv ->
        (preferredServerEmbedUrl.isNotBlank() && srv.embedUrl.equals(preferredServerEmbedUrl, ignoreCase = true)) ||
          (preferredServerName.isNotBlank() && srv.name.equals(preferredServerName, ignoreCase = true))
      }
    } else {
      null
    }
    if (!okHttpBlockedByCloudflare) {
      val orderedCandidates = mutableListOf<ScrapedWatchServer>()
      if (matchedPreferredServer != null &&
        !(portal == StreamingPortal.TOP_CINEMA &&
          !matchedPreferredServer.isDirectEmbed &&
          matchedPreferredServer.embedUrl.trimEnd('/').equals(normalizedWatchUrl.trimEnd('/'), ignoreCase = true))
      ) {
        orderedCandidates.add(matchedPreferredServer)
      }
      orderedCandidates.addAll(directCandidateServers.filter { it.id != matchedPreferredServer?.id }.take(3))
      val lazyTopCinemaServers = watchServers.filter {
        it.isDirectEmbed && it.embedUrl.startsWith("topcinema-ajax://") && it.id != matchedPreferredServer?.id
      }
      orderedCandidates.addAll(lazyTopCinemaServers.take(2))

      var attempts = 0
      for (candidate in orderedCandidates) {
        if (attempts >= 3) break
        if (System.currentTimeMillis() - scrapeStartMs > 16_000L && attempts >= 1) break

        var actualCandidate = candidate
        var targetEmbedUrl = candidate.embedUrl
        if (targetEmbedUrl.startsWith("topcinema-ajax://")) {
          val parts = targetEmbedUrl.removePrefix("topcinema-ajax://").split("|")
          if (parts.size < 3) continue
          val resolvedLazy = resolveTopCinemaAjaxEmbed(
            origin = parts[0],
            postId = parts[1],
            serverNum = parts[2],
            refererUrl = normalizedWatchUrl,
            themeHint = parts.getOrNull(3).orEmpty()
          )
          if (resolvedLazy.isBlank()) {
            if (matchedPreferredServer != null && candidate.id == matchedPreferredServer.id) {
              // Saved server is a secondary AJAX server whose embed wasn't resolved yet; don't overwrite it with #0 VidTube
              chosenServer = candidate
              bestEmbedUrl = candidate.embedUrl
              break
            }
            continue
          }
          targetEmbedUrl = resolvedLazy
          val idxInList = watchServers.indexOfFirst { it.id == candidate.id }
          if (idxInList >= 0) {
            actualCandidate = candidate.copy(embedUrl = resolvedLazy)
            watchServers[idxInList] = actualCandidate
          }
        }

        if (isDynamicSpaEmbed(targetEmbedUrl)) {
          if (chosenServer == null || (matchedPreferredServer != null && candidate.id == matchedPreferredServer.id)) {
            chosenServer = actualCandidate
            bestEmbedUrl = targetEmbedUrl
          }
          if (matchedPreferredServer != null && candidate.id == matchedPreferredServer.id) {
            break
          }
          continue
        }

        attempts++
        val extractStartMs = System.currentTimeMillis()
        val resolution = resolveDirectStreamFromEmbed(targetEmbedUrl, normalizedWatchUrl)
        if (resolution.primaryStreamUrl.isNotBlank()) {
          recordServerSuccess(targetEmbedUrl, actualCandidate.name)
          chosenServer = actualCandidate
          bestEmbedUrl = targetEmbedUrl
          extractedDirectStream = resolution.primaryStreamUrl
          extractedStreamReferer = resolution.refererUrl.ifBlank { targetEmbedUrl }
          extractedStreamOrigin = resolution.originUrl
          detectedQualities = resolution.detectedQualities
          val extractElapsedMs = System.currentTimeMillis() - extractStartMs
          AppDiagnosticsLogger.log(
            "StreamExtractor",
            "Resolved selected server [${actualCandidate.name}] in ${extractElapsedMs}ms: ${resolution.primaryStreamUrl} | Qualities: ${detectedQualities.joinToString { it.label }}"
          )
          break
        } else {
          recordServerFailure(targetEmbedUrl, actualCandidate.name, "Direct stream extraction empty")
          if (matchedPreferredServer != null && candidate.id == matchedPreferredServer.id) {
            // Respect the user's saved secondary server and pass its resolved embed URL to WebView
            chosenServer = actualCandidate
            bestEmbedUrl = targetEmbedUrl
            break
          }
          if (chosenServer == null) {
            chosenServer = actualCandidate
            bestEmbedUrl = targetEmbedUrl
          }
        }
      }
    }

    // Stamp every episode with the true active season so clicking an episode never reverts to Season 1
    val sortedEpisodes = episodes
      .map { ep -> if (ep.seasonNumber != effectiveSeasonNumber) ep.copy(seasonNumber = effectiveSeasonNumber) else ep }
      .sortedBy { it.episodeNumber }
    val decodedFinalWatchUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
    val detectedEpisodeFromUrl = extractEpisodeNumberFromText(decodedFinalWatchUrl)
      ?: extractEpisodeNumberFromText(decodedInitialUrl)
    val hasSeriesStructure = sortedEpisodes.isNotEmpty() || seasons.isNotEmpty()
    val lowerTitleOrUrl = "$decodedFinalWatchUrl $decodedInitialUrl $cleanSeriesTitleHint $activeDocTitle".lowercase()
    val explicitlyMovie = lowerTitleOrUrl.contains("/movie/") ||
      lowerTitleOrUrl.contains("/movies/") ||
      lowerTitleOrUrl.contains("/film/") ||
      lowerTitleOrUrl.contains("فيلم")
    val resolvedIsSeries = !explicitlyMovie && (hasSeriesStructure || (detectedEpisodeFromUrl ?: 0) > 0 || selectedEpisodeNumber > 0)
    val effectiveEpisodeNumber = if (resolvedIsSeries) {
      when {
        selectedEpisodeNumber > 0 -> selectedEpisodeNumber
        detectedEpisodeFromUrl != null && detectedEpisodeFromUrl > 0 -> detectedEpisodeFromUrl
        else -> sortedEpisodes.firstOrNull()?.episodeNumber ?: 0
      }
    } else {
      0
    }
    val finalSeasonNumber = if (resolvedIsSeries && (hasSeriesStructure || effectiveEpisodeNumber > 0)) {
      effectiveSeasonNumber.coerceAtLeast(1)
    } else {
      0
    }
    val resolvedNextEpisode = if (resolvedIsSeries) {
      sortedEpisodes.firstOrNull { it.episodeNumber > effectiveEpisodeNumber }
    } else {
      null
    }

    var finalSeasonsForReturn = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber }
    if (portal == StreamingPortal.TOP_CINEMA) {
      val canonUrl = Bug407Helpers.canonicalizeTopCinemaEpisodeUrl(normalizedWatchUrl)
      val cached = TopCinemaAjaxHelper.getCachedCanonicalHtml(canonUrl)
      val (httpCode, fetchedCanonHtml) = if (cached != null) {
        cached
      } else if (canonUrl.startsWith("http", ignoreCase = true)) {
        try {
          val canonReq = Request.Builder()
            .url(canonUrl)
            .header("User-Agent", desktopUserAgent)
            .header("Referer", canonUrl)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
          fastScraperClient.newCall(canonReq).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (body.isNotBlank()) {
              TopCinemaAjaxHelper.putCachedCanonicalHtml(canonUrl, resp.code, body)
            }
            resp.code to body
          }
        } catch (_: Throwable) {
          0 to ""
        }
      } else {
        0 to ""
      }
      Bug407Helpers.logSeasonsFetch(
        url = canonUrl,
        code = httpCode,
        len = fetchedCanonHtml.length
      )
      val htmlForSeasons = fetchedCanonHtml.ifBlank { capturedTopCinemaHtml }
      val (realS, realE, src) = TopCinemaAjaxHelper.resolveRealSeasonsOrKeepFallback(
        pageHtml = htmlForSeasons,
        baseOrigin = extractOrigin(canonUrl, portal.homeUrl),
        fallbackSeasonCount = finalSeasonsForReturn.size,
        fallbackEpisodeCount = sortedEpisodes.size
      )
      // CRITICAL FIX (v1.0.409): Actually REPLACE the returned seasons list with the real page seasons
      // instead of only logging realS! Stops phantom S2/S3 (e.g. body-of-... for The Body, S2 for Harry Potter).
      if (src == "page" && htmlForSeasons.isNotBlank()) {
        val docSeasons = Jsoup.parse(htmlForSeasons, extractOrigin(canonUrl, portal.homeUrl))
        val realSeasonEls = docSeasons.select("section.allseasonss div.Small--Box.Season a[href]")
        if (realSeasonEls.isNotEmpty()) {
          val rebuilt = mutableListOf<ScrapedSeasonItem>()
          val seenS = HashSet<Int>()
          realSeasonEls.forEachIndexed { idx, el ->
            val href = el.attr("abs:href").ifBlank { el.attr("href") }.trim()
            val text = el.text().trim()
            val sNum = ArabicOrdinalSeasonParser.parseSeasonNumber(text, href) ?: (idx + 1)
            if (href.isNotBlank() && seenS.add(sNum)) {
              rebuilt.add(ScrapedSeasonItem(seasonNumber = sNum, title = text.ifBlank { "الموسم $sNum" }, url = href))
            }
          }
          if (rebuilt.isNotEmpty()) {
            finalSeasonsForReturn = rebuilt.sortedBy { it.seasonNumber }
          }
        } else if (realS == 1) {
          finalSeasonsForReturn = listOf(
            ScrapedSeasonItem(
              seasonNumber = 1,
              title = "الموسم 1",
              url = canonUrl.ifBlank { normalizedWatchUrl }
            )
          )
        }
      }
      val reason = when {
        htmlForSeasons.isBlank() -> "no_html"
        src == "page" -> "ok"
        else -> "empty_parse"
      }
      Bug407Helpers.logSeasonsSource(portal.id, finalSeasonsForReturn.size, realE, src, reason)
    }
    val dedupedWatchServers = Bug407Helpers.dedupeServers(watchServers)
    val rankedWatchServers = ServerRanker.rankServers(portal.id, dedupedWatchServers)
    ScrapedSeriesStructure(
      isSeries = resolvedIsSeries && (hasSeriesStructure || effectiveEpisodeNumber > 0),
      seriesTitle = cleanSeriesTitleHint.ifBlank { stripEpisodeAndSeasonSuffix(activeDocTitle) },
      currentSeason = if (finalSeasonsForReturn.size == 1 && finalSeasonsForReturn.first().seasonNumber == 1) 1 else finalSeasonNumber,
      selectedSeasonNumber = if (finalSeasonsForReturn.size == 1 && finalSeasonsForReturn.first().seasonNumber == 1) 1 else finalSeasonNumber,
      currentEpisodeNumber = effectiveEpisodeNumber,
      seasons = finalSeasonsForReturn,
      episodes = sortedEpisodes,
      nextEpisode = resolvedNextEpisode,
      watchServers = rankedWatchServers,
      bestCleanPlayerUrl = rankedWatchServers.firstOrNull()?.embedUrl ?: bestEmbedUrl,
      directStreamUrl = extractedDirectStream,
      directStreamReferer = extractedStreamReferer,
      directStreamOrigin = extractedStreamOrigin,
      detectedQualities = detectedQualities
    )
  }

  private fun isArabicPortalSearchUrl(url: String): Boolean {
    val l = url.lowercase()
    return l.contains("/search/") ||
      l.contains("/search?") ||
      l.contains("?s=") ||
      l.contains("&s=") ||
      l.contains("?query=") ||
      l.contains("search.php")
  }

  private fun extractNormalizedShowTokens(rawTitle: String): List<String> {
    val decoded = try { java.net.URLDecoder.decode(rawTitle, "UTF-8") } catch (_: Exception) { rawTitle }
    // If a full URL was passed, extract only the meaningful path/query slug
    val strippedUrl = if (decoded.startsWith("http", ignoreCase = true)) {
      val queryParam = Regex("[?&](?:query|s|keywords)=([^&]+)", RegexOption.IGNORE_CASE)
        .find(decoded)?.groupValues?.get(1)
      if (!queryParam.isNullOrBlank()) {
        queryParam.replace("+", " ")
      } else {
        decoded.substringAfter("://").substringAfter("/", "")
          .replace("/watch", " ")
          .replace("/anime/", " ")
          .replace("/series/", " ")
          .replace("/season/", " ")
          .replace("/serie/", " ")
          .replace("/episodes/", " ")
          .replace("/episode/", " ")
      }
    } else {
      decoded
    }

    val base = stripEpisodeAndSeasonSuffix(strippedUrl)
      .replace(Regex("\\(\\s*(19|20)[0-9]{2}\\s*\\)"), " ")
      .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
      .lowercase()
      .trim()

    val stopWords = setOf(
      "مسلسل", "فيلم", "فلم", "انمي", "أنمي", "كرتون", "انميشن", "أنميشن", "برنامج", "مترجم", "مترجمة", "مترجمه",
      "مدبلج", "مدبلجة", "مدبلجه", "عربي", "بالعربية", "بالعربيه", "سبيستون", "سبيس", "باور", "فان",
      "اون", "لاين", "اونلاين", "كامل", "كاملة", "كامله",
      "مشاهدة", "مشاهده", "تحميل", "جميع", "الحلقات", "حلقات", "الحلقة", "الحلقه", "حلقة", "حلقه",
      "الموسم", "موسم", "الجزء", "جزء", "والاخيرة", "الأخيرة", "الاخيرة", "توب", "سينما", "ايجي", "ديد", "لاروزا",
      "topcinema", "laroza", "spacepowerfan", "anime", "cartoon", "part", "watch", "series", "season", "episode",
      "hd", "web", "dl", "all", "type", "query", "search", "com", "one", "live", "boats", "the", "of"
    )

    val tokens = base.split(Regex("\\s+"))
      .filter { it.length >= 2 && it !in stopWords && !it.all { ch -> ch.isDigit() } }
      .distinct()

    if (tokens.isNotEmpty()) return tokens
    // Fallback for single-word titles like "The" or short titles
    return base.split(Regex("\\s+")).filter { it.isNotBlank() && it !in stopWords }.distinct()
  }

  private fun matchesShowTokens(candidateText: String, showTokens: List<String>): Boolean {
    if (showTokens.isEmpty()) return true
    val decoded = try { java.net.URLDecoder.decode(candidateText, "UTF-8") } catch (_: Exception) { candidateText }
    val normalized = decoded
      .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
      .lowercase()
      .trim()
    if (normalized.isBlank()) return false

    val candidateWords = normalized.split(Regex("\\s+")).toSet()
    var matchedCount = 0
    for (tok in showTokens) {
      val isAscii = tok.all { it.code < 128 }
      val matched = if (isAscii) {
        tok in candidateWords
      } else {
        tok in candidateWords || normalized.contains(tok)
      }
      if (matched) matchedCount++
    }
    val required = if (showTokens.size <= 3) showTokens.size else kotlin.math.ceil(showTokens.size * 0.75).toInt().coerceAtLeast(2)
    return matchedCount >= required
  }

  private fun isSeasonOverviewUrl(url: String, portal: StreamingPortal): Boolean {
    val l = url.lowercase()
    return when (portal) {
      StreamingPortal.TOP_CINEMA -> l.contains("/series/")
      else -> l.contains("/series/") || l.contains("/season/")
    }
  }

  private fun registerArabicSeasonCandidate(
    seasonNumber: Int,
    candidateUrl: String,
    portal: StreamingPortal,
    seasonMap: MutableMap<Int, String>
  ) {
    if (seasonNumber !in 1..40 || !candidateUrl.startsWith("http")) return
    val existing = seasonMap[seasonNumber]
    val candidateIsOverview = isSeasonOverviewUrl(candidateUrl, portal)
    val existingIsOverview = existing != null && isSeasonOverviewUrl(existing, portal)
    if (existing == null || (candidateIsOverview && !existingIsOverview)) {
      seasonMap[seasonNumber] = candidateUrl
    }
  }

  internal fun collectArabicPortalSeasonsFromDoc(
    doc: org.jsoup.nodes.Document,
    baseUrl: String,
    portal: StreamingPortal,
    showTokens: List<String>,
    seasonMap: MutableMap<Int, String>
  ) {
    // 1. Dedicated season containers on TopCinema & Arabic portals (scoped directly to the current show!)
    val scopedSelectors = when (portal) {
      StreamingPortal.TOP_CINEMA -> "section.allSeasons a[href], .SeasonsList a[href], .seasons a[href], .Season--Box a[href]"
      else -> ".SeasonsList a[href], .seasons a[href]"
    }
    for (anchor in doc.select(scopedSelectors)) {
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
      val absUrl = resolveRelativeUrl(baseUrl, rawHref)
      val lowerAbs = absUrl.lowercase()
      if (lowerAbs.contains("/category/") ||
        lowerAbs.contains("/tag/") ||
        lowerAbs.contains("/page/") ||
        lowerAbs.contains("/account/") ||
        lowerAbs.contains("wp-login") ||
        lowerAbs.contains("redirect_to=")
      ) continue
      val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
      val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
      val decodedHref = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
      val combined = "$titleAttr $cleanText $decodedHref"
      // Even inside a scoped container, ignore obvious unrelated series if showTokens are available and URL names another show
      val sNum = extractSeasonNumberFromText(combined)
      if (sNum != null && sNum in 1..40) {
        val tokenOk = showTokens.isEmpty() ||
          matchesShowTokens(combined, showTokens) ||
          cleanText.startsWith("الموسم") ||
          cleanText.startsWith("موسم") ||
          cleanText.startsWith("الجزء") ||
          cleanText.startsWith("جزء") ||
          cleanText.startsWith("Season", ignoreCase = true) ||
          cleanText.startsWith("Part", ignoreCase = true)
        if (tokenOk) {
          registerArabicSeasonCandidate(sNum, absUrl, portal, seasonMap)
        }
      }
    }

    // 2. General anchors across cards/search results/breadcrumbs (strictly filtered by showTokens!)
    for (anchor in doc.select("a[href]")) {
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
      val absUrl = resolveRelativeUrl(baseUrl, rawHref)
      val lowerAbs = absUrl.lowercase()
      if (lowerAbs.contains("/category/") ||
        lowerAbs.contains("/tag/") ||
        lowerAbs.contains("/page/") ||
        lowerAbs.contains("/recent/") ||
        lowerAbs.contains("/genre/") ||
        lowerAbs.contains("/actor") ||
        lowerAbs.contains("/account/") ||
        lowerAbs.contains("/login") ||
        lowerAbs.contains("/register") ||
        lowerAbs.contains("wp-login") ||
        lowerAbs.contains("redirect_to=") ||
        isArabicPortalSearchUrl(absUrl)
      ) continue

      val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
      val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
      val decodedHref = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
      val combined = "$titleAttr $cleanText $decodedHref"

      if (showTokens.isNotEmpty() && !matchesShowTokens(combined, showTokens)) continue

      val sNum = extractSeasonNumberFromText(combined)
      val isOverview = isSeasonOverviewUrl(absUrl, portal)
      val isEpisodeLink = decodedHref.contains("الحلقة") ||
        decodedHref.contains("حلقة") ||
        lowerAbs.contains("/episode/", ignoreCase = true)

      if (sNum != null && sNum in 1..40) {
        // Overview URLs (/series/, /season/, /anime/) always win; episode URLs are kept as fallback so seasons without overview links still appear!
        val normalizedCandidate = if (portal == StreamingPortal.TOP_CINEMA && isEpisodeLink && !absUrl.contains("/watch")) {
          "${absUrl.trimEnd('/')}/watch/"
        } else {
          absUrl
        }
        registerArabicSeasonCandidate(sNum, normalizedCandidate, portal, seasonMap)
      } else if (isOverview && !isEpisodeLink && !seasonMap.containsKey(1)) {
        // Unnumbered /series/ or /anime/ post matching the show (typically Season/Part 1)
        registerArabicSeasonCandidate(1, absUrl, portal, seasonMap)
      }
    }
  }

  internal fun collectArabicPortalEpisodesFromDoc(
    doc: org.jsoup.nodes.Document,
    baseUrl: String,
    portal: StreamingPortal,
    activeSeasonNumber: Int,
    showTokens: List<String>,
    episodes: MutableList<ScrapedEpisodeItem>,
    seenEpNums: MutableSet<Int>
  ) {
    val scopedSelectors = when (portal) {
      StreamingPortal.TOP_CINEMA -> "div.allepcont a[href], .EpisodesList a[href], ul.Episodes--List a[href], .episodes a[href], .Row a[href]"
      else -> ".episodes a[href], .EpisodesList a[href]"
    }

    fun processAnchors(anchors: org.jsoup.select.Elements, isScopedContainer: Boolean) {
      for (anchor in anchors) {
        val rawHref = anchor.attr("href").trim()
        val dataEp = anchor.attr("data-ep").trim()
        if ((rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) && dataEp.isBlank()) continue
        val effectiveHref = if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) {
          val cleanBase = baseUrl.substringBefore("?").trimEnd('/')
          "$cleanBase/?ep=$dataEp"
        } else {
          rawHref
        }
        val absUrl = resolveRelativeUrl(baseUrl, effectiveHref)
        val lowerAbs = absUrl.lowercase()
        if (lowerAbs.contains("/category/") ||
          lowerAbs.contains("/tag/") ||
          lowerAbs.contains("/page/") ||
          lowerAbs.contains("/series/") ||
          lowerAbs.contains("/season/") ||
          lowerAbs.contains("/serie/") ||
          lowerAbs.contains("/account/") ||
          lowerAbs.contains("/login") ||
          lowerAbs.contains("/register") ||
          lowerAbs.contains("wp-login") ||
          lowerAbs.contains("redirect_to=") ||
          isArabicPortalSearchUrl(absUrl)
        ) continue

        val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
        val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
        val decodedHref = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
        val combined = "$titleAttr $cleanText $decodedHref"

        if (!isScopedContainer && showTokens.isNotEmpty() && !matchesShowTokens(combined, showTokens)) continue

        // Skip episodes explicitly belonging to a DIFFERENT season/part!
        val explicitSeason = extractSeasonNumberFromText(decodedHref) ?: extractSeasonNumberFromText("$titleAttr $cleanText")
        if (explicitSeason != null && explicitSeason != activeSeasonNumber) continue

        val epNum = dataEp.toIntOrNull()
          ?: Regex("[?&]ep=([0-9]{1,4})", RegexOption.IGNORE_CASE).find(decodedHref)?.groupValues?.get(1)?.toIntOrNull()
          ?: extractEpisodeNumberFromText(combined)
          ?: episodeNumberRegex.find(combined)?.groupValues?.get(1)?.toIntOrNull()
          ?: (if (isScopedContainer) Regex("\\b([0-9]{1,3})\\b").find(cleanText)?.groupValues?.get(1)?.toIntOrNull() else null)
        if (epNum != null && epNum in 1..2000 && seenEpNums.add(epNum)) {
          var resolvedEp = absUrl.replace("video.php?vid=", "play.php?vid=")
          if (portal == StreamingPortal.TOP_CINEMA && !resolvedEp.contains("/watch")) {
            resolvedEp = "${resolvedEp.trimEnd('/')}/watch/"
          }
          episodes.add(
            ScrapedEpisodeItem(
              episodeNumber = epNum,
              title = "الحلقة $epNum",
              url = resolvedEp,
              seasonNumber = activeSeasonNumber
            )
          )
        }
      }
    }

    // Prefer dedicated episode containers first so sidebar/recommended episodes never interfere
    val scopedAnchors = doc.select(scopedSelectors)
    if (scopedAnchors.isNotEmpty()) {
      processAnchors(scopedAnchors, isScopedContainer = true)
    }
    if (episodes.isEmpty()) {
      processAnchors(doc.select("a[href]"), isScopedContainer = false)
    }
  }

  private fun findParentOverviewLink(
    doc: org.jsoup.nodes.Document,
    baseUrl: String,
    pathMarkers: List<String>,
    showTokens: List<String>
  ): String? {
    for (anchor in doc.select("a[href]")) {
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#")) continue
      val absUrl = resolveRelativeUrl(baseUrl, rawHref)
      val lowerAbs = absUrl.lowercase()
      if (lowerAbs.contains("/account/") || lowerAbs.contains("wp-login") || lowerAbs.contains("/watch/")) continue
      if (pathMarkers.none { lowerAbs.contains(it, ignoreCase = true) }) continue
      val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
      val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
      val decodedHref = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
      if (decodedHref.contains("الحلقة") || decodedHref.contains("حلقة")) continue
      val combined = "$titleAttr $cleanText $decodedHref"
      if (showTokens.isEmpty() || matchesShowTokens(combined, showTokens)) {
        return absUrl
      }
    }
    return null
  }

  private fun findBestMatchingCardUrl(
    doc: org.jsoup.nodes.Document,
    baseUrl: String,
    portal: StreamingPortal,
    showTokens: List<String>
  ): String? {
    var fallback: String? = null
    for (anchor in doc.select("div.Small--Box a[href], li.movieItem a[href], article a[href], a[href]")) {
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
      val absUrl = resolveRelativeUrl(baseUrl, rawHref)
      if (absUrl.contains("/category/") || absUrl.contains("/tag/") || absUrl.contains("/page/") || isArabicPortalSearchUrl(absUrl)) continue
      val titleAttr = cleanHtmlEntities(anchor.attr("title").trim())
      val cleanText = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
      val decodedHref = try { java.net.URLDecoder.decode(absUrl, "UTF-8") } catch (_: Exception) { absUrl }
      val combined = "$titleAttr $cleanText $decodedHref"
      if (showTokens.isNotEmpty() && !matchesShowTokens(combined, showTokens)) continue
      if (isSeasonOverviewUrl(absUrl, portal)) return absUrl
      if (fallback == null) fallback = absUrl
    }
    return fallback
  }

  private fun isDynamicSpaEmbed(url: String): Boolean {
    val l = url.lowercase()
    return l.contains("vidfast.") ||
        l.contains("flixer.gd") ||
        l.contains("bingeapi.") ||
        l.contains("vidlink.pro") ||
        l.contains("2embed.") ||
        l.contains("multiembed.") ||
        l.contains("autoembed.")
  }

  internal fun hasDirectMediaPathExtension(url: String): Boolean {
    val pathLower = url.trim().lowercase().substringBefore('?').substringBefore('#')
    return pathLower.endsWith(".m3u8") ||
      pathLower.endsWith(".mp4") ||
      pathLower.endsWith(".mpd") ||
      pathLower.endsWith(".mkv") ||
      pathLower.endsWith(".webm")
  }

  /**
   * Unwraps proxy stream URLs (such as `surge.flooderrr.store/mp/...&headers={...}&host=https://bcdnxw.hakunaymatata.com`,
   * `?url=https...&headers={...}`, or `/video-embed-page/?video_url=https%3A%2F%2F...mp4`) into the real
   * direct CDN stream URL and extracts the required `Referer` and `Origin` headers so `ExoPlayer` can stream directly!
   */
  fun unwrapProxyStreamUrl(
    rawUrl: String,
    existingHeaders: Map<String, String> = emptyMap()
  ): Pair<String, Map<String, String>> {
    val mergedHeaders = existingHeaders.toMutableMap()
    if (!rawUrl.startsWith("http")) return rawUrl to mergedHeaders

    try {
      val uri = Uri.parse(rawUrl)
      val headersParam = uri.getQueryParameter("headers")
      if (!headersParam.isNullOrBlank()) {
        try {
          val hJson = JSONObject(headersParam)
          val originVal = hJson.optString("origin").ifBlank { hJson.optString("Origin") }
          val refererVal = hJson.optString("referer").ifBlank { hJson.optString("Referer") }
          if (originVal.isNotBlank()) mergedHeaders["Origin"] = originVal
          if (refererVal.isNotBlank()) mergedHeaders["Referer"] = refererVal
        } catch (_: Exception) {
        }
      }

      // Case 1: `/mp/resource/...` or `/mp/bt/...` with `host=https://...` (used by VidLink / FilmBoom CDNs)
      val hostParam = uri.getQueryParameter("host")?.trim()?.trimEnd('/')
      val path = uri.path ?: ""
      if (!hostParam.isNullOrBlank() && hostParam.startsWith("http") && path.startsWith("/mp/")) {
        val realPath = path.removePrefix("/mp")
        val queryParts = mutableListOf<String>()
        for (name in uri.queryParameterNames) {
          if (name.equals("host", ignoreCase = true) || name.equals("headers", ignoreCase = true)) continue
          val value = uri.getQueryParameter(name) ?: continue
          queryParts.add("${URLEncoder.encode(name, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}")
        }
        val qs = if (queryParts.isNotEmpty()) "?${queryParts.joinToString("&")}" else ""
        val directCdnUrl = "$hostParam$realPath$qs"
        AppDiagnosticsLogger.log(
          "ProxyUnwrap",
          "Unwrapped proxy stream -> $directCdnUrl | Referer=${mergedHeaders["Referer"] ?: "none"} | Origin=${mergedHeaders["Origin"] ?: "none"}"
        )
        return directCdnUrl to mergedHeaders
      }

      // Case 2: Standard `?url=https://...&headers={...}` m3u8/mp4 proxy
      val innerUrl = uri.getQueryParameter("url")?.trim()
      if (!innerUrl.isNullOrBlank() && innerUrl.startsWith("http")) {
        AppDiagnosticsLogger.log(
          "ProxyUnwrap",
          "Unwrapped inner url param -> $innerUrl | Referer=${mergedHeaders["Referer"] ?: "none"}"
        )
        return innerUrl to mergedHeaders
      }

      // Case 3: Embed wrapper pages (e.g. SpacePowerFan `/video-embed-page/?video_url=https%3A%2F%2Fccdko90.com%2F...mp4`)
      if (!hasDirectMediaPathExtension(rawUrl)) {
        val videoParamKeys = listOf("video_url", "video", "file", "stream", "src")
        for (paramKey in videoParamKeys) {
          val rawParam = uri.getQueryParameter(paramKey)?.trim() ?: continue
          val candidate = if (rawParam.startsWith("//")) "https:$rawParam" else rawParam
          if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
            if (mergedHeaders["Referer"].isNullOrBlank() && mergedHeaders["referer"].isNullOrBlank()) {
              mergedHeaders["Referer"] = rawUrl
            }
            if (mergedHeaders["Origin"].isNullOrBlank() && mergedHeaders["origin"].isNullOrBlank()) {
              mergedHeaders["Origin"] = extractOrigin(rawUrl, rawUrl)
            }
            AppDiagnosticsLogger.log(
              "ProxyUnwrap",
              "Unwrapped $paramKey param -> $candidate | Referer=${mergedHeaders["Referer"] ?: "none"}"
            )
            return candidate to mergedHeaders
          }
        }
      }
    } catch (_: Exception) {
    }

    return rawUrl to mergedHeaders
  }

  suspend fun extractDirectStreamFromServer(
    embedUrl: String,
    refererUrl: String,
    userAgentOverride: String = desktopUserAgent,
    portalIdOverride: String = ""
  ): DirectStreamResolution = withContext(Dispatchers.IO) {
    // Plain-HTTP extraction for EgyBest embed hosts (never opens a WebView).
    if (refererUrl.contains("egybesttv.net", ignoreCase = true) || EgyBestClient.isSupportedHost(embedUrl)) {
      val egbRes = EgyBestClient.extractDirectStream(embedUrl, refererUrl)
      if (egbRes.primaryStreamUrl.isNotBlank()) return@withContext egbRes
      if (refererUrl.contains("egybesttv.net", ignoreCase = true)) return@withContext DirectStreamResolution()
    }

    // Support lazy TopCinema AJAX servers resolved on-demand only when selected
    var resolvedEmbedUrl = embedUrl
    if (embedUrl.startsWith("topcinema-ajax://")) {
      val parts = embedUrl.removePrefix("topcinema-ajax://").split("|")
      if (parts.size >= 3) {
        resolvedEmbedUrl = resolveTopCinemaAjaxEmbed(
          origin = parts[0],
          postId = parts[1],
          serverNum = parts[2],
          refererUrl = refererUrl,
          themeHint = parts.getOrNull(4).orEmpty().ifBlank {
            parts.getOrNull(3).orEmpty().takeIf { it.contains("movies", ignoreCase = true) }.orEmpty()
          }
        )
        if (resolvedEmbedUrl.isBlank()) {
          return@withContext DirectStreamResolution(primaryStreamUrl = "", refererUrl = "")
        }
      } else {
        return@withContext DirectStreamResolution(primaryStreamUrl = "", refererUrl = "")
      }
    }

    // Step 2: Direct HTTP extractors (VOE, Vidara, StreamTape) before WebView / legacy extractors
    if (resolvedEmbedUrl.startsWith("http", ignoreCase = true)) {
      val directHttpOutcome = DirectHttpExtractors.resolve(
        embedUrl = resolvedEmbedUrl,
        refererUrl = refererUrl,
        userAgent = userAgentOverride,
        portalId = portalIdOverride.trim().ifBlank { StreamingPortal.fromUrl(refererUrl.ifBlank { resolvedEmbedUrl }).id }
      )
      if (directHttpOutcome.resolution.primaryStreamUrl.isNotBlank()) {
        return@withContext directHttpOutcome.resolution
      }
      if (directHttpOutcome.isContentUnavailable || directHttpOutcome.isGated) {
        return@withContext DirectStreamResolution(
          primaryStreamUrl = "",
          refererUrl = resolvedEmbedUrl,
          isContentUnavailable = directHttpOutcome.isContentUnavailable
        )
      }
      if (directHttpOutcome.isCloudflare) {
        return@withContext DirectStreamResolution(primaryStreamUrl = "", refererUrl = resolvedEmbedUrl)
      }
    }

    // Cloud extract intentionally bypassed: local scraper resolves direct streams without WebView stalls
    if (false && CloudScraperClient.isEnabled && resolvedEmbedUrl.startsWith("http", ignoreCase = true)) {
      val inferredPortal = when {
        resolvedEmbedUrl.contains("akwam", ignoreCase = true) ||
          resolvedEmbedUrl.contains("ak.sv", ignoreCase = true) ||
          refererUrl.contains("akwam", ignoreCase = true) ||
          StreamingPortal.belongsToPortalDomain(resolvedEmbedUrl, StreamingPortal.AKWAM) -> StreamingPortal.AKWAM
        refererUrl.contains("egybest", ignoreCase = true) ||
          StreamingPortal.belongsToPortalDomain(refererUrl, StreamingPortal.EGYBEST) -> StreamingPortal.EGYBEST
        refererUrl.contains("myseed", ignoreCase = true) || refererUrl.contains("arabseed", ignoreCase = true) -> StreamingPortal.ARABSEED
        else -> StreamingPortal.TOP_CINEMA
      }
      val cloudExtract = CloudScraperClient.extract(
        portal = inferredPortal,
        targetUrl = resolvedEmbedUrl
      )
      if (cloudExtract != null) {
        if (cloudExtract.isDirect && cloudExtract.primaryUrl.isNotBlank()) {
          return@withContext cloudExtract.toDirectStreamResolution()
        } else if (cloudExtract.format == "embed" && cloudExtract.embedUrl.isNotBlank()) {
          resolvedEmbedUrl = cloudExtract.embedUrl
        }
      }
    }

    if (resolvedEmbedUrl.contains("akwam", ignoreCase = true) ||
        resolvedEmbedUrl.contains("ak.sv", ignoreCase = true) ||
        refererUrl.contains("akwam", ignoreCase = true) ||
        StreamingPortal.belongsToPortalDomain(resolvedEmbedUrl, StreamingPortal.AKWAM)
    ) {
      val akwamRef = "${akwamBaseUrl()}/"
      if (hasDirectMediaPathExtension(resolvedEmbedUrl)) {
        return@withContext DirectStreamResolution(
          primaryStreamUrl = resolvedEmbedUrl,
          refererUrl = akwamRef
        )
      }
      return@withContext extractAkwamDirectMp4WithRetry(
        targetPageUrl = resolvedEmbedUrl,
        refererUrl = akwamRef
      )
    }

    if (resolvedEmbedUrl.contains("player_token=", ignoreCase = true) ||
        isDynamicSpaEmbed(resolvedEmbedUrl)
    ) {
      return@withContext DirectStreamResolution(refererUrl = resolvedEmbedUrl)
    }
    // 7.2 Never pass a direct .mp4/.m3u8 URL into the HTML legacy embed extractor during recovery.
    if (SearchQueryHelper.isDirectMediaStreamUrl(resolvedEmbedUrl)) {
      AppDiagnosticsLogger.log(
        "EXTRACT",
        "[EXTRACT] skip_legacy_html_for_direct_media host=${DirectHttpExtractors.hostOf(resolvedEmbedUrl)}"
      )
      return@withContext DirectStreamResolution(
        primaryStreamUrl = resolvedEmbedUrl,
        refererUrl = refererUrl
      )
    }

    val res = resolveDirectStreamFromEmbed(resolvedEmbedUrl, refererUrl, userAgentOverride)
    if (res.primaryStreamUrl.isBlank() && res.refererUrl.isBlank()) {
      DirectStreamResolution(refererUrl = resolvedEmbedUrl)
    } else {
      res
    }
  }

  suspend fun parseHlsQualitiesFromManifest(
    m3u8Url: String,
    refererUrl: String,
    userAgentOverride: String = desktopUserAgent
  ): List<VideoQualityOption> = withContext(Dispatchers.IO) {
    fetchHlsMasterQualities(m3u8Url, refererUrl, userAgentOverride)
  }

  internal fun resolveDirectStreamFromEmbed(
    embedUrl: String,
    refererUrl: String,
    userAgentOverride: String = desktopUserAgent
  ): DirectStreamResolution {
    if (!embedUrl.startsWith("http")) return DirectStreamResolution()
    if (hasDirectMediaPathExtension(embedUrl)) {
      val isHls = embedUrl.lowercase().substringBefore('?').substringBefore('#').endsWith(".m3u8")
      val hlsQuals = if (isHls) {
        fetchHlsMasterQualities(embedUrl, refererUrl, userAgentOverride)
      } else emptyList()
      return DirectStreamResolution(
        primaryStreamUrl = embedUrl,
        refererUrl = refererUrl,
        detectedQualities = hlsQuals
      )
    }

    fun unwrapEmbedQueryFallback(): DirectStreamResolution? {
      val (unwrapped, unwrappedHeaders) = unwrapProxyStreamUrl(embedUrl)
      if (unwrapped != embedUrl && unwrapped.startsWith("http") &&
        (hasDirectMediaPathExtension(unwrapped) || !unwrapped.contains("/video-embed-page", ignoreCase = true))
      ) {
        val effectiveRef = unwrappedHeaders["Referer"] ?: unwrappedHeaders["referer"] ?: embedUrl
        val isHls = unwrapped.lowercase().substringBefore('?').substringBefore('#').endsWith(".m3u8")
        val hlsQuals = if (isHls) {
          fetchHlsMasterQualities(unwrapped, effectiveRef, userAgentOverride)
        } else emptyList()
        return DirectStreamResolution(
          primaryStreamUrl = unwrapped,
          refererUrl = effectiveRef,
          detectedQualities = hlsQuals
        )
      }
      return null
    }

    return try {
      val origin = extractOrigin(refererUrl, "https://topcinemaa.one")
      val cookieHeader = safeGetWebViewCookie(embedUrl)

      val reqBuilder = Request.Builder()
        .url(embedUrl)
        .header("User-Agent", userAgentOverride)
        .header("Referer", refererUrl.ifBlank { "$origin/" })
        .header("Sec-Fetch-Dest", "iframe")
        .header("Sec-Fetch-Mode", "navigate")
        .header("Sec-Fetch-Site", "cross-site")
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      if (cookieHeader.isNotBlank()) {
        reqBuilder.header("Cookie", cookieHeader)
      }

      val (httpCode, html) = fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
        resp.code to (resp.body?.string().orEmpty())
      }
      if (html.isBlank() || html.contains("Embeds disabled", ignoreCase = true) || isCloudflareOrBlockedHtml(httpCode, html)) {
        AppDiagnosticsLogger.log("StreamExtractor", "Empty/disabled/blocked embed response from $embedUrl (HTTP $httpCode)")
        return unwrapEmbedQueryFallback() ?: DirectStreamResolution(refererUrl = embedUrl)
      }

      val parsedRes = resolveDirectStreamFromEmbedHtml(embedUrl, html, userAgentOverride, fetchManifest = true)
      if (parsedRes.primaryStreamUrl.isNotBlank()) {
        return parsedRes
      }

      unwrapEmbedQueryFallback() ?: DirectStreamResolution(refererUrl = embedUrl)
    } catch (e: Exception) {
      val isTimeoutOrCancel = e is java.io.InterruptedIOException ||
        e is java.net.SocketTimeoutException ||
        e is kotlinx.coroutines.CancellationException ||
        e.message?.contains("timeout", ignoreCase = true) == true ||
        e.message?.contains("canceled", ignoreCase = true) == true
      AppDiagnosticsLogger.log(
        "StreamExtractor",
        "Skipped slow/aborted embed $embedUrl (${e.message ?: "timeout"})",
        isError = !isTimeoutOrCancel
      )
      unwrapEmbedQueryFallback() ?: DirectStreamResolution()
    }
  }

  internal fun resolveDirectStreamFromEmbedHtml(
    embedUrl: String,
    html: String,
    userAgentOverride: String = desktopUserAgent,
    fetchManifest: Boolean = false
  ): DirectStreamResolution {
    fun normalizeExtractedMediaUrl(rawCandidate: String): String {
      val trimmed = rawCandidate.trim()
      if (!trimmed.startsWith("http")) return ""
      if (hasDirectMediaPathExtension(trimmed)) return trimmed
      val (unwrapped, _) = unwrapProxyStreamUrl(trimmed)
      if (unwrapped != trimmed && unwrapped.startsWith("http") && hasDirectMediaPathExtension(unwrapped)) {
        return unwrapped
      }
      return if (trimmed.contains("/video-embed-page", ignoreCase = true)) "" else trimmed
    }

    val unpacked = unpackDeanEdwards(html)
    val combinedSource = "$unpacked\n$html".replace("\\/", "/")

    // Extract any embedded subtitle tracks (.vtt / .srt) from the embed page
    extractEmbedSubtitleTracks(combinedSource, embedUrl)

    val extractedQualities = mutableListOf<VideoQualityOption>()
    val seenHeights = mutableSetOf<Int>()

    // 1) Look for explicit multi-quality source objects: {file:"https://...", label:"720p"} or <source src="https://..." size="720">
    val sourceObjMatcher = Pattern.compile(
      "\\{[^{}]*(?:file|src)\\s*:\\s*[\"'](https?://[^\"'\\s<>\\\\]+)[\"'][^{}]*label\\s*:\\s*[\"']([^\"']+)[\"'][^{}]*\\}",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    while (sourceObjMatcher.find()) {
      val fUrl = normalizeExtractedMediaUrl(sourceObjMatcher.group(1)?.trim() ?: continue)
      if (fUrl.isBlank()) continue
      val lbl = sourceObjMatcher.group(2)?.trim() ?: ""
      val height = Regex("([0-9]{3,4})").find(lbl)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      if (height in listOf(144, 240, 360, 480, 720, 1080, 1440, 2160) && seenHeights.add(height)) {
        extractedQualities.add(
          VideoQualityOption(
            id = height.toString(),
            label = formatQualityBadge(height),
            height = height,
            streamUrl = fUrl
          )
        )
      }
    }

    val htmlSourceTagMatcher = Pattern.compile(
      "<source[^>]+src=[\"'](https?://[^\"'\\s<>\\\\]+)[\"'][^>]*>",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    while (htmlSourceTagMatcher.find()) {
      val tag = htmlSourceTagMatcher.group(0) ?: continue
      val fUrl = normalizeExtractedMediaUrl(htmlSourceTagMatcher.group(1)?.trim() ?: continue)
      if (fUrl.isBlank()) continue
      val sizeAttr = Regex("(?:size|label|res)=[\"']?([0-9]{3,4})", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0
      if (sizeAttr in listOf(144, 240, 360, 480, 720, 1080, 1440, 2160) && seenHeights.add(sizeAttr)) {
        extractedQualities.add(
          VideoQualityOption(
            id = sizeAttr.toString(),
            label = formatQualityBadge(sizeAttr),
            height = sizeAttr,
            streamUrl = fUrl
          )
        )
      }
    }

    // 2) Find primary .m3u8 stream (prefer Master M3U8 / .urlset over single-variant child playlists)
    val m3u8Matcher = Pattern.compile(
      "(https?://[^\"'\\s<>\\\\]+\\.m3u8[^\"'\\s<>\\\\]*)",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    val m3u8Candidates = mutableListOf<String>()
    while (m3u8Matcher.find()) {
      val m3u8Url = normalizeExtractedMediaUrl(m3u8Matcher.group(1)?.trim() ?: "")
      if (m3u8Url.isNotBlank() && hasDirectMediaPathExtension(m3u8Url) && m3u8Url !in m3u8Candidates) {
        m3u8Candidates.add(m3u8Url)
      }
    }
    if (m3u8Candidates.isNotEmpty()) {
      fun isMasterManifestCandidate(url: String): Boolean {
        val p = url.substringBefore('?').substringBefore('#').lowercase()
        return p.contains("master.m3u8") || p.contains(".urlset") || p.contains("/playlist.m3u8")
      }
      var chosenM3u8 = m3u8Candidates.firstOrNull { isMasterManifestCandidate(it) } ?: m3u8Candidates.first()
      var hlsQuals = if (fetchManifest) fetchHlsMasterQualities(chosenM3u8, embedUrl, userAgentOverride) else emptyList()
      if (fetchManifest && !isMasterManifestCandidate(chosenM3u8) && hlsQuals.isEmpty()) {
        for (masterCandidate in deriveMasterPlaylistCandidates(chosenM3u8)) {
          val masterQuals = fetchHlsMasterQualities(masterCandidate, embedUrl, userAgentOverride)
          if (masterQuals.isNotEmpty()) {
            AppDiagnosticsLogger.log("HLSParser", "[MASTER_UPGRADE] $chosenM3u8 -> $masterCandidate (${masterQuals.size} variants)")
            chosenM3u8 = masterCandidate
            hlsQuals = masterQuals
            break
          }
        }
      }
      val allQuals = buildQualityListWithAuto(if (hlsQuals.isNotEmpty()) hlsQuals else extractedQualities)
      return DirectStreamResolution(
        primaryStreamUrl = chosenM3u8,
        refererUrl = embedUrl,
        detectedQualities = allQuals
      )
    }

    // 3) Find primary .mp4 stream
    val mp4Matcher = Pattern.compile(
      "(https?://[^\"'\\s<>\\\\]+\\.mp4[^\"'\\s<>\\\\]*)",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    while (mp4Matcher.find()) {
      val candidate = normalizeExtractedMediaUrl(mp4Matcher.group(1)?.trim() ?: "")
      if (candidate.isNotBlank() &&
        hasDirectMediaPathExtension(candidate) &&
        !candidate.contains("trailer", ignoreCase = true) &&
        !candidate.contains("blank", ignoreCase = true)
      ) {
        return DirectStreamResolution(
          primaryStreamUrl = candidate,
          refererUrl = embedUrl,
          detectedQualities = buildQualityListWithAuto(extractedQualities)
        )
      }
    }

    // 4) Fallback file/src property
    val filePropMatcher = Pattern.compile(
      "(?:file|src)\\s*:\\s*[\"'](https?://[^\"'\\s<>\\\\]+(?:/master|/index|\\.m3u8|\\.mp4|/v/|/stream/)[^\"'\\s<>\\\\]*)[\"']",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    if (filePropMatcher.find()) {
      val foundUrl = normalizeExtractedMediaUrl(filePropMatcher.group(1)?.trim() ?: "")
      if (foundUrl.isNotBlank()) {
        val hlsQuals = if (fetchManifest && foundUrl.lowercase().substringBefore('?').endsWith(".m3u8")) {
          fetchHlsMasterQualities(foundUrl, embedUrl, userAgentOverride)
        } else emptyList()
        return DirectStreamResolution(
          primaryStreamUrl = foundUrl,
          refererUrl = embedUrl,
          detectedQualities = buildQualityListWithAuto(if (hlsQuals.isNotEmpty()) hlsQuals else extractedQualities)
        )
      }
    }

    // 5) Final fallback: unwrap embed query param (e.g. /video-embed-page/?video_url=https://...mp4)
    val (unwrapped, unwrappedHeaders) = unwrapProxyStreamUrl(embedUrl)
    if (unwrapped != embedUrl && unwrapped.startsWith("http") && hasDirectMediaPathExtension(unwrapped)) {
      val effectiveRef = unwrappedHeaders["Referer"] ?: unwrappedHeaders["referer"] ?: embedUrl
      val hlsQuals = if (fetchManifest && unwrapped.lowercase().substringBefore('?').endsWith(".m3u8")) {
        fetchHlsMasterQualities(unwrapped, effectiveRef, userAgentOverride)
      } else emptyList()
      return DirectStreamResolution(
        primaryStreamUrl = unwrapped,
        refererUrl = effectiveRef,
        detectedQualities = buildQualityListWithAuto(if (hlsQuals.isNotEmpty()) hlsQuals else extractedQualities)
      )
    }

    return DirectStreamResolution()
  }

  private fun extractEmbedSubtitleTracks(combinedSource: String, embedUrl: String) {
    try {
      val tracks = mutableListOf<SubtitleItem>()
      val seenUrls = mutableSetOf<String>()
      val trackMatcher = Pattern.compile(
        "(?:file|src)\\s*[:=]\\s*[\"'](https?://[^\"'\\s<>\\\\]+\\.(?:vtt|srt)[^\"'\\s<>\\\\]*)[\"']",
        Pattern.CASE_INSENSITIVE
      ).matcher(combinedSource)
      var idx = 1
      while (trackMatcher.find()) {
        val subUrl = trackMatcher.group(1)?.trim() ?: continue
        val lower = subUrl.lowercase()
        if (lower.contains("thumbnails") || lower.contains("sprite") || !seenUrls.add(subUrl)) continue
        val windowStart = (trackMatcher.start() - 120).coerceAtLeast(0)
        val windowEnd = (trackMatcher.end() + 120).coerceAtMost(combinedSource.length)
        val contextSnippet = combinedSource.substring(windowStart, windowEnd)
        val labelMatch = Regex("label\\s*[:=]\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
          .find(contextSnippet)?.groupValues?.get(1)?.trim() ?: "ترجمة السيرفر #$idx"
        val isArabic = labelMatch.contains("arab", ignoreCase = true) ||
            labelMatch.contains("عرب", ignoreCase = true) ||
            lower.contains("ara") || lower.contains(".ar.")
        val langCode = if (isArabic) "ar" else "en"
        tracks.add(
          SubtitleItem(
            id = "embed_sub_${subUrl.hashCode()}",
            releaseName = "ملف ترجمة مدمج من السيرفر ($labelMatch)",
            languageCode = langCode,
            languageName = getLanguageDisplayName(langCode),
            format = if (lower.contains(".srt")) "srt" else "vtt",
            downloadUrl = subUrl,
            source = "مدمج بالسيرفر",
            rating = 5.0f
          )
        )
        idx++
      }
      if (tracks.isNotEmpty()) {
        cachedEmbedSubtitles = tracks
        AppDiagnosticsLogger.log("Subtitles", "Extracted ${tracks.size} subtitle tracks from $embedUrl")
      }
    } catch (_: Exception) {
    }
  }

  private fun fetchHlsMasterQualities(
    m3u8Url: String,
    refererUrl: String,
    userAgentOverride: String
  ): List<VideoQualityOption> {
    val qualities = mutableListOf<VideoQualityOption>()
    val seenHeights = mutableSetOf<Int>()

    try {
      val cookieHeader = safeGetWebViewCookie(m3u8Url)

      val reqBuilder = Request.Builder()
        .url(m3u8Url)
        .header("User-Agent", userAgentOverride)
        .header("Referer", refererUrl)
        .header("Accept", "*/*")
      if (cookieHeader.isNotBlank()) {
        reqBuilder.header("Cookie", cookieHeader)
      }

      hlsManifestProbeClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log(
            "HLSParser",
            "[HLSParser] manifest failed HTTP ${resp.code}",
            isError = true
          )
          return emptyList()
        }
        val manifest = resp.body?.string() ?: ""
        if (!manifest.contains("#EXTM3U")) {
          AppDiagnosticsLogger.log(
            "HLSParser",
            "[HLSParser] manifest failed malformed playlist",
            isError = true
          )
          return emptyList()
        }
        val lines = manifest.lines()
        for (i in lines.indices) {
          val line = lines[i].trim()
          if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
            val resMatch = Regex("RESOLUTION=(\\d+)x(\\d+)", RegexOption.IGNORE_CASE).find(line)
            val nameMatch = Regex("NAME=\"?([0-9]{3,4})p?\"?", RegexOption.IGNORE_CASE).find(line)
            val width = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val height = resMatch?.groupValues?.get(2)?.toIntOrNull()
              ?: nameMatch?.groupValues?.get(1)?.toIntOrNull()
              ?: 0

            var variantUrl = ""
            for (j in (i + 1) until minOf(i + 4, lines.size)) {
              val nextLine = lines[j].trim()
              if (nextLine.isNotBlank() && !nextLine.startsWith("#")) {
                variantUrl = resolveManifestVariantUrl(m3u8Url, nextLine)
                break
              }
            }

            if (height > 0 && seenHeights.add(height)) {
              val badgeLabel = when {
                (width >= 1900 && height in 750..1080) || height >= 1080 -> "${height}p FHD"
                (width >= 1200 && height in 500..720) || height >= 720 -> "${height}p HD"
                else -> formatQualityBadge(height)
              }
              qualities.add(
                VideoQualityOption(
                  id = height.toString(),
                  label = badgeLabel,
                  height = height,
                  streamUrl = variantUrl
                )
              )
            }
          }
        }
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log(
        "HLSParser",
        "[HLSParser] manifest failed ${e.message ?: e.javaClass.simpleName}",
        isError = true
      )
      return emptyList()
    }

    if (qualities.isEmpty()) {
      AppDiagnosticsLogger.log(
        "HLSParser",
        "[HLSParser] manifest failed no stream-inf qualities",
        isError = true
      )
      return emptyList()
    }

    return qualities.sortedByDescending { it.height }
  }

  private fun resolveManifestVariantUrl(masterUrl: String, variantLine: String): String {
    if (variantLine.startsWith("http://") || variantLine.startsWith("https://")) return variantLine
    return try {
      val baseUri = java.net.URI(masterUrl)
      baseUri.resolve(variantLine).toString()
    } catch (_: Exception) {
      ""
    }
  }

  private fun buildQualityListWithAuto(detected: List<VideoQualityOption>): List<VideoQualityOption> {
    if (detected.isEmpty()) {
      return listOf(
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_AUTO,
          label = "تلقائي",
          height = 0,
          streamUrl = "",
          isAuto = true
        )
      )
    }
    val sorted = detected.sortedByDescending { it.height }
    return listOf(
      VideoQualityOption(
        id = TvPreferencesRepository.QUALITY_AUTO,
        label = "تلقائي (أعلى ${sorted.first().height}p)",
        height = 0,
        streamUrl = "",
        isAuto = true
      )
    ) + sorted
  }

  internal fun deriveMasterPlaylistCandidates(m3u8Url: String): List<String> {
    val trimmed = m3u8Url.trim()
    val pathPart = trimmed.substringBefore('?')
    val querySuffix = if (trimmed.contains('?')) "?" + trimmed.substringAfter('?') else ""
    if (pathPart.endsWith("/master.m3u8", ignoreCase = true) ||
        pathPart.contains(".urlset/master.m3u8", ignoreCase = true)
    ) {
      return emptyList()
    }
    val tierMatch = Regex("^(.*)_([lnhx])/index-[^/?#]+\\.m3u8$", RegexOption.IGNORE_CASE).find(pathPart)
    if (tierMatch != null) {
      val prefix = tierMatch.groupValues[1]
      return listOf(
        "${prefix}_,l,n,h,x,.urlset/master.m3u8$querySuffix",
        "${prefix}_,l,n,h,.urlset/master.m3u8$querySuffix",
        "${prefix}_,n,h,x,.urlset/master.m3u8$querySuffix",
        "${prefix}_,l,h,.urlset/master.m3u8$querySuffix"
      )
    }
    val parentDir = pathPart.substringBeforeLast('/', "")
    if (parentDir.isNotBlank() && !pathPart.substringAfterLast('/').equals("master.m3u8", ignoreCase = true)) {
      return listOf("$parentDir/master.m3u8$querySuffix")
    }
    return emptyList()
  }

  internal suspend fun resolveMasterPlaylistUrl(
    m3u8Url: String,
    refererUrl: String,
    userAgentOverride: String = desktopUserAgent,
    blockedMediaKeys: Set<String> = emptySet()
  ): String = withContext(Dispatchers.IO) {
    val incomingKey = extractCanonicalMediaKey(m3u8Url)
    if (incomingKey.isNotBlank() && blockedMediaKeys.contains(incomingKey)) {
      return@withContext m3u8Url
    }
    val direct = fetchHlsMasterQualities(m3u8Url, refererUrl, userAgentOverride)
    if (direct.isNotEmpty()) return@withContext m3u8Url
    for (candidate in deriveMasterPlaylistCandidates(m3u8Url)) {
      val candidateKey = extractCanonicalMediaKey(candidate)
      if (candidateKey.isNotBlank() && blockedMediaKeys.contains(candidateKey)) {
        continue
      }
      val quals = fetchHlsMasterQualities(candidate, refererUrl, userAgentOverride)
      if (quals.isNotEmpty()) {
        AppDiagnosticsLogger.log("HLSParser", "[MASTER_UPGRADE] $m3u8Url -> $candidate (${quals.size} variants)")
        return@withContext candidate
      }
    }
    m3u8Url
  }

  private fun formatQualityBadge(height: Int): String {
    return when {
      height >= 1080 -> "${height}p FHD"
      height >= 720 -> "${height}p HD"
      height >= 480 -> "${height}p SD"
      else -> "${height}p توفير"
    }
  }

  private fun unpackDeanEdwards(html: String): String {
    return try {
      val packerPattern = Pattern.compile(
        "\\}\\s*\\(\\s*'((?:[^'\\\\]|\\\\.)*)'\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*'((?:[^'\\\\]|\\\\.)*)'\\.split\\('\\|'\\)",
        Pattern.DOTALL
      )
      val matcher = packerPattern.matcher(html)
      val sb = StringBuilder()
      val wordRegex = Regex("\\b[0-9a-zA-Z]+\\b")
      while (matcher.find()) {
        val payload = matcher.group(1) ?: continue
        val radix = matcher.group(2)?.toIntOrNull() ?: 36
        val count = matcher.group(3)?.toIntOrNull() ?: 0
        val symtab = (matcher.group(4) ?: "").split("|")
        if (radix in 2..62 && count > 0 && symtab.isNotEmpty()) {
          val unpackedPayload = wordRegex.replace(payload) { matchResult ->
            val token = matchResult.value
            val index = decodeBase62(token, radix)
            if (index in 0 until minOf(count, symtab.size)) {
              val replacement = symtab[index]
              if (replacement.isNotEmpty()) replacement else token
            } else {
              token
            }
          }
          sb.append(unpackedPayload).append("\n")
        }
      }
      sb.toString()
    } catch (_: Exception) {
      ""
    }
  }

  private fun decodeBase62(token: String, radix: Int): Int {
    if (token.isEmpty()) return -1
    var result = 0
    for (ch in token) {
      val digit = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'z' -> ch - 'a' + 10
        in 'A'..'Z' -> ch - 'A' + 36
        else -> return -1
      }
      if (digit >= radix) return -1
      result = result * radix + digit
    }
    return result
  }

  internal fun extractSeasonNumberFromText(text: String): Int? {
    val decoded = try { java.net.URLDecoder.decode(text, "UTF-8") } catch (_: Exception) { text }
    val urlPathMatch = Regex("/(?:tv|series)/(?:[^/]+/)?[0-9]{2,8}/([0-9]{1,2})/[0-9]{1,4}", RegexOption.IGNORE_CASE).find(decoded)
    if (urlPathMatch != null) {
      return urlPathMatch.groupValues[1].toIntOrNull()
    }
    val sMatch = Regex("\\bS0*([0-9]{1,2})\\s*E0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE).findAll(decoded).lastOrNull()
    if (sMatch != null) {
      return sMatch.groupValues[1].toIntOrNull()
    }
    val xMatch = Regex("\\b0*([0-9]{1,2})x0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE).findAll(decoded).lastOrNull()
    if (xMatch != null) {
      return xMatch.groupValues[1].toIntOrNull()
    }
    val digitMatch = Regex("(?:الموسم|موسم|الجزء|جزء|\\bseason|\\bpart)\\s*[-:_]?\\s*([0-9]{1,2})(?=$|[^0-9])", RegexOption.IGNORE_CASE).findAll(decoded).lastOrNull()
    if (digitMatch != null) {
      return digitMatch.groupValues[1].toIntOrNull()
    }
    return parseArabicOrdinalSeason(decoded)
  }

  internal fun extractEpisodeNumberFromText(text: String): Int? {
    val decoded = try { java.net.URLDecoder.decode(text, "UTF-8") } catch (_: Exception) { text }
    val urlPathMatch = Regex("/(?:tv|series)/(?:[^/]+/)?[0-9]{2,8}/[0-9]{1,2}/([0-9]{1,4})", RegexOption.IGNORE_CASE).find(decoded)
    if (urlPathMatch != null) {
      return urlPathMatch.groupValues[1].toIntOrNull()
    }
    val seMatch = Regex("\\bS0*[0-9]{1,2}\\s*E0*([0-9]{1,4})\\b", RegexOption.IGNORE_CASE).findAll(decoded).lastOrNull()
    if (seMatch != null) {
      return seMatch.groupValues[1].toIntOrNull()
    }
    val xMatch = Regex("\\b0*[0-9]{1,2}x0*([0-9]{1,4})\\b", RegexOption.IGNORE_CASE).findAll(decoded).lastOrNull()
    if (xMatch != null) {
      return xMatch.groupValues[1].toIntOrNull()
    }
    val epMatch = Regex("(?:الحلقة|الحلقه|حلقة|حلقه|\\bepisode|\\bep)\\s*[-:_]?\\s*([0-9]{1,4})(?=$|[^0-9])", RegexOption.IGNORE_CASE)
      .findAll(decoded)
      .lastOrNull()
    if (epMatch != null) {
      return epMatch.groupValues[1].toIntOrNull()
    }
    return null
  }

  private fun extractFriendlyServerName(url: String, index: Int): String {
    val host = try {
      java.net.URI(if (url.startsWith("//")) "https:$url" else url).host?.lowercase() ?: ""
    } catch (_: Exception) { "" }
    val lower = url.lowercase()
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    return when {
      host.contains("vidshare") -> "VidShare HD"
      host.contains("ok.ru") || host.contains("odnoklassniki") -> "OK.ru Fast"
      host.contains("uqload") -> "UQLoad"
      host.contains("dood") || host.contains("d000d") || host.contains("ds2play") -> "DoodStream"
      host.contains("streamwish") || host.contains("embedwish") -> "StreamWish"
      host.contains("voe") -> "VoeSX HD"
      host.contains("vidtube") -> "VidTube"
      host.contains("dailymotion") || host.contains("dai.ly") -> "Dailymotion"
      host.contains("megamax") -> "MegaMax Multi-Quality"
      host.contains("mega.nz") -> "Mega.nz"
      host.contains("drive.google") -> "Google Drive"
      host.contains("gofile") -> "GoFile"
      host.contains("4shared") -> "4Shared"
      host.contains("vidmoly") -> "VidMoly"
      host.contains("filemoon") -> "FileMoon"
      host.contains("filelions") -> "FileLions"
      host.contains("streamtape") -> "StreamTape"
      host.contains("mp4upload") -> "Mp4Upload"
      host.contains("bingeapi") -> "BingeAPI"
      host.contains("vidfast") -> "VidFast"
      host.contains("vidlink") -> "VidLink Pro"
      pathOnly.contains("/video-embed-page") -> "SpacePower Player"
      pathOnly.endsWith(".m3u8") -> "HLS Stream"
      pathOnly.endsWith(".mp4") -> "Direct MP4"
      host.isNotBlank() -> host.substringBeforeLast(".").substringAfterLast(".").replaceFirstChar { it.uppercase() }
      else -> "Server #$index"
    }
  }

  private fun isDirectVideoOrMirrorHostUrl(url: String): Boolean {
    val lower = url.lowercase()
    if (lower.contains(".m3u8") || lower.contains(".mp4")) return true
    val host = try {
      java.net.URI(if (url.startsWith("//")) "https:$url" else url).host?.lowercase() ?: ""
    } catch (_: Exception) { "" }
    if (host.isBlank()) return false
    return host.contains("ok.ru") ||
      host.contains("odnoklassniki") ||
      host.contains("dailymotion") ||
      host.contains("dai.ly") ||
      host.contains("mega.nz") ||
      host.contains("drive.google") ||
      host.contains("gofile") ||
      host.contains("mp4upload") ||
      host.contains("vidmoly") ||
      host.contains("uqload") ||
      host.contains("streamwish") ||
      host.contains("embedwish") ||
      host.contains("filemoon") ||
      host.contains("filelions") ||
      host.contains("dood") ||
      host.contains("d000d") ||
      host.contains("ds2play") ||
      host.contains("streamtape") ||
      host.contains("mixdrop") ||
      host.contains("voe.") ||
      host.contains("4shared") ||
      host.contains("archive.org") ||
      host.contains("vk.com/video") ||
      host.contains("megamax") ||
      host.contains("vidshare") ||
      host.contains("vidtube")
  }

  private fun decodeBase64PayloadSafely(encoded: String): String {
    return try {
      val bytes = try {
        Base64.decode(encoded, Base64.DEFAULT)
      } catch (_: Throwable) {
        try {
          Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (_: Throwable) {
          ByteArray(0)
        }
      }
      if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
    } catch (_: Throwable) {
      ""
    }
  }

  internal fun collectServersFromDocument(
    doc: org.jsoup.nodes.Document,
    pageOrigin: String,
    baseUrl: String,
    portal: StreamingPortal,
    addServer: (name: String, rawEmbedUrl: String, qualityLabel: String, isDirect: Boolean) -> Unit,
    resolveTopCinemaAjax: ((origin: String, postId: String, serverNum: String) -> String)? = null,
    resolveSpacePowerDooAjax: ((origin: String, postId: String, serverNum: String, serverType: String) -> String)? = null,
    hasDirectServerAlready: () -> Boolean = { false }
  ) {
    var srvIdx = 1

    // 0) Direct HTML5 <video> and <source> streams (e.g. SpacePowerFan direct MP4/HLS players)
    val videoSourceEls = doc.select("video[src], video[data-src], video source[src], video source[data-src]")
    for (el in videoSourceEls) {
      if (srvIdx > 12) break
      val src = el.attr("src").trim().ifBlank { el.attr("data-src").trim() }
      if (!src.startsWith("http") && !src.startsWith("//") && !src.startsWith("/")) continue
      val qualityAttr = el.attr("size").ifBlank { el.attr("label") }.ifBlank { el.attr("res") }
      val qLabel = if (qualityAttr.isNotBlank()) qualityAttr else "Direct Stream HD"
      addServer("بث مباشر $srvIdx • ${extractFriendlyServerName(src, srvIdx)}", src, qLabel, true)
      srvIdx++
    }

    // 1) Fast Jsoup pass: data-embed / data-link / data-url / data-frame / data-watch / data-video / data-iframe / data-href / data-server / non-img data-src
    val dataEmbedEls = doc.select(
      "[data-embed], [data-link], [data-url], [data-frame], [data-watch], [data-video], [data-iframe], [data-player], [data-href], [data-server], [data-stream], *:not(img):not(picture)[data-src]"
    )
    for (el in dataEmbedEls) {
      if (srvIdx > 16) break
      val embed = listOf(
        "data-embed", "data-link", "data-url", "data-frame", "data-watch",
        "data-video", "data-iframe", "data-player", "data-href", "data-server", "data-stream", "data-src"
      ).firstNotNullOfOrNull { attr ->
        el.attr(attr).trim().takeIf { it.startsWith("http") || it.startsWith("//") || it.startsWith("/video-embed-page") }
      } ?: continue
      val resolved = if (embed.startsWith("/")) resolveRelativeUrl(baseUrl, embed) else embed
      val hostName = extractFriendlyServerName(resolved, srvIdx)
      addServer("سيرفر $srvIdx • $hostName", resolved, "1080p / 720p / 480p", true)
      srvIdx++
    }

    // 2) Fast Jsoup pass: <iframe src / data-src / data-lazy-src> players directly in watch page HTML
    val iframeEls = doc.select("iframe[src], iframe[data-src], iframe[data-lazy-src]")
    for (el in iframeEls) {
      if (srvIdx > 18) break
      val iframeSrc = el.attr("src").trim()
        .ifBlank { el.attr("data-src").trim() }
        .ifBlank { el.attr("data-lazy-src").trim() }
      if (!iframeSrc.startsWith("http") && !iframeSrc.startsWith("//") && !iframeSrc.startsWith("/video-embed-page")) continue
      val resolved = if (iframeSrc.startsWith("/")) resolveRelativeUrl(baseUrl, iframeSrc) else iframeSrc
      val hostName = extractFriendlyServerName(resolved, srvIdx)
      addServer("مشغل مباشر $srvIdx • $hostName", resolved, "Multi-Quality HD", true)
      srvIdx++
    }

    // 3) TopCinema server items: NEVER block on 8 sequential Server.php calls!
    if (portal == StreamingPortal.TOP_CINEMA && resolveTopCinemaAjax != null) {
      val detectedTheme = Regex("""/wp-content/themes/([^/"'?#]+)/""", RegexOption.IGNORE_CASE)
        .find(doc.outerHtml())?.groupValues?.getOrNull(1)?.trim().orEmpty()
      val serverItems = doc.select("li.server--item[data-id][data-server]")
      var resolvedOneUpfront = hasDirectServerAlready()
      for (li in serverItems.take(8)) {
        val postId = li.attr("data-id").trim()
        val serverNum = li.attr("data-server").trim()
        if (postId.isBlank() || serverNum.isBlank()) continue
        val labelText = cleanHtmlEntities(li.text().replace(whitespaceRegex, " ").trim())
        val friendlyLabel = labelText.ifBlank { "سيرفر $serverNum" }

        if (!resolvedOneUpfront) {
          val resolvedEmbed = resolveTopCinemaAjax(pageOrigin, postId, serverNum)
          if (resolvedEmbed.isNotBlank()) {
            resolvedOneUpfront = true
            addServer(
              "سيرفر توب سينما • $friendlyLabel",
              resolvedEmbed,
              "مترجم HD",
              true
            )
            continue
          }
        }
        // Register remaining servers lazily using the single shared builder (field 3 = real provider key, field 4 = theme)
        val lazyAjaxUri = TopCinemaAjaxHelper.buildLazyAjaxUri(
          origin = pageOrigin,
          postId = postId,
          serverNum = serverNum,
          spanLabel = labelText,
          theme = detectedTheme
        )
        addServer(
          "سيرفر توب سينما • $friendlyLabel",
          lazyAjaxUri,
          "مترجم HD",
          true
        )
      }
    }
  }

  private fun cleanMediaTitleForLookup(rawTitle: String): String {
    val englishWords = Regex("[A-Za-z0-9][A-Za-z0-9'\\-: ]{2,}")
      .findAll(rawTitle)
      .map { it.value.trim() }
      .filter { word ->
        val l = word.lowercase()
        l != "hd" && l != "fhd" && l != "web" && l != "dl" && l != "bluray" && l != "1080p" && l != "720p"
      }
      .toList()
    if (englishWords.isNotEmpty()) {
      val joined = englishWords.first()
        .replace(Regex("\\bS[0-9]{1,2}E[0-9]{1,3}\\b", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\b(19|20)\\d{2}\\b"), "")
        .replace(Regex("\\b(HD|FHD|1080p|720p|480p|WEB-DL|BluRay)\\b", RegexOption.IGNORE_CASE), "")
        .trim()
      if (joined.length >= 2) return joined
    }
    return rawTitle
      .replace(Regex("(مشاهدة|فيلم|مسلسل|مترجم|مدبلج|كامل|اون لاين|أونلاين|حلقة|الحلقة|الموسم|موسم|والاخيرة|والأخيرة|HD|1080p|720p)"), " ")
      .replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
  }

  private fun resolveRelativeUrl(baseUrl: String, href: String): String {
    if (href.startsWith("http://") || href.startsWith("https://")) return href
    return try {
      val uri = java.net.URI(baseUrl)
      val domain = "${uri.scheme}://${uri.host}"
      if (href.startsWith("/")) "$domain$href" else "$domain/$href"
    } catch (_: Exception) {
      href
    }
  }

  // ============================================================================
  // 4. REAL SUBTITLES SEARCH (WYZIE + OPENSUBTITLES + ADDIC7ED + EMBED TRACKS)
  //    & FULL SRT/VTT DOWNLOADER + TIMED CUE PARSER
  // ============================================================================

  private data class TmdbExternalLookup(
    val tmdbId: Int,
    val imdbId: String,
    val title: String,
    val isSeries: Boolean
  )

  private fun lookupTmdbAndImdbId(rawQuery: String, forceSeries: Boolean): TmdbExternalLookup? {
    val cleanTitle = cleanMediaTitleForLookup(rawQuery).ifBlank { rawQuery.trim() }
    if (cleanTitle.isBlank()) return null
    return try {
      val encoded = URLEncoder.encode(cleanTitle, "UTF-8")
      val searchUrl = "https://api.themoviedb.org/3/search/multi?api_key=$tmdbKey&query=$encoded&include_adult=false"
      val req = Request.Builder().url(searchUrl).header("User-Agent", desktopUserAgent).build()
      val body = fastScraperClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string() else null
      } ?: return null
      val results = JSONObject(body).optJSONArray("results") ?: return null
      var chosenObj: JSONObject? = null
      for (i in 0 until results.length()) {
        val item = results.getJSONObject(i)
        val mt = item.optString("media_type")
        if (mt == "tv" || mt == "movie") {
          if (forceSeries && mt == "tv") {
            chosenObj = item
            break
          }
          if (chosenObj == null) chosenObj = item
        }
      }
      val match = chosenObj ?: return null
      val tmdbId = match.optInt("id", 0)
      if (tmdbId <= 0) return null
      val mediaType = match.optString("media_type", if (forceSeries) "tv" else "movie")
      val displayTitle = match.optString("name").ifBlank { match.optString("title", cleanTitle) }

      val extUrl = "https://api.themoviedb.org/3/$mediaType/$tmdbId/external_ids?api_key=$tmdbKey"
      val extReq = Request.Builder().url(extUrl).header("User-Agent", desktopUserAgent).build()
      val extBody = fastScraperClient.newCall(extReq).execute().use { extResp ->
        if (extResp.isSuccessful) extResp.body?.string() ?: "" else ""
      }
      val imdbId = if (extBody.isNotBlank()) JSONObject(extBody).optString("imdb_id", "") else ""

      TmdbExternalLookup(
        tmdbId = tmdbId,
        imdbId = imdbId,
        title = displayTitle,
        isSeries = (mediaType == "tv")
      )
    } catch (_: Exception) {
      null
    }
  }

  suspend fun searchAllSubtitles(
    query: String,
    languageCode: String = "ar",
    sourceFilter: SubtitleSourceFilter = SubtitleSourceFilter.ALL,
    explicitSeason: Int? = null,
    explicitEpisode: Int? = null
  ): List<SubtitleItem> = coroutineScope {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@coroutineScope cachedEmbedSubtitles

    val startMs = System.currentTimeMillis()
    val parsedSeasonFromQuery = extractSeasonNumberFromText(cleanQuery)
    val parsedEpisodeFromQuery = extractEpisodeNumberFromText(cleanQuery)
    val seasonNum = parsedSeasonFromQuery ?: explicitSeason?.takeIf { it > 0 }
    val episodeNum = parsedEpisodeFromQuery ?: explicitEpisode?.takeIf { it > 0 }
    val isLikelySeries = seasonNum != null || episodeNum != null || cleanQuery.contains("مسلسل")

    // Strict 4.5s budget for TMDB/IMDb ID lookup so a slow TMDB response never stalls the dialog
    val tmdbLookup = withTimeoutOrNull(4_500L) {
      withContext(Dispatchers.IO) {
        lookupTmdbAndImdbId(cleanQuery, isLikelySeries)
      }
    }

    // Run Wyzie (OpenSubtitles + SubDL + Addic7ed), SubDL direct scraper, & OpenSubtitles REST in parallel with hard 7s cap each
    val wyzieDeferred = async(Dispatchers.IO) {
      if (tmdbLookup != null) {
        withTimeoutOrNull(7_000L) {
          searchWyzieSubtitles(
            lookup = tmdbLookup,
            season = seasonNum ?: 1,
            episode = episodeNum ?: 1,
            languageCode = languageCode,
            sourceFilter = sourceFilter
          )
        } ?: emptyList()
      } else emptyList()
    }

    val subDlDeferred = async(Dispatchers.IO) {
      if (sourceFilter == SubtitleSourceFilter.ALL || sourceFilter == SubtitleSourceFilter.SUBDL) {
        withTimeoutOrNull(7_000L) {
          searchSubDlSubtitles(cleanQuery, languageCode, tmdbLookup, seasonNum, episodeNum)
        } ?: emptyList()
      } else emptyList()
    }

    val openSubsDeferred = async(Dispatchers.IO) {
      if (sourceFilter == SubtitleSourceFilter.ALL || sourceFilter == SubtitleSourceFilter.OPEN_SUBTITLES) {
        withTimeoutOrNull(7_000L) {
          searchOpenSubtitles(cleanQuery, languageCode, tmdbLookup, seasonNum, episodeNum)
        } ?: emptyList()
      } else emptyList()
    }

    val combined = mutableListOf<SubtitleItem>()
    // 1. Add any real subtitle tracks extracted directly from the active watch server
    combined.addAll(cachedEmbedSubtitles)
    // 2. Add Wyzie real direct subtitle files (.srt / .vtt)
    combined.addAll(wyzieDeferred.await())
    // 3. Add SubDL direct scraper results (.zip / .srt)
    combined.addAll(subDlDeferred.await())
    // 4. Add OpenSubtitles REST results
    combined.addAll(openSubsDeferred.await())

    val deduped = combined.distinctBy { it.downloadUrl.ifBlank { it.id } }
    val episodeRanked = filterAndRankSubtitlesForEpisode(deduped, seasonNum, episodeNum)
    val ranked = filterAndRankSubtitlesByTitle(episodeRanked, cleanQuery)

    val elapsedMs = System.currentTimeMillis() - startMs
    val epLog = if (seasonNum != null && episodeNum != null) {
      " S%02dE%02d".format(seasonNum, episodeNum)
    } else ""
    AppDiagnosticsLogger.log(
      "SUBTITLE_SEARCH",
      "[SUBTITLE_SEARCH] query='${cleanQuery}'$epLog count=${ranked.size}"
    )
    AppDiagnosticsLogger.log(
      "SubtitlesSearch",
      "Finished '${cleanQuery}'$epLog ($languageCode, ${sourceFilter.name}) -> ${ranked.size}/${deduped.size} items in ${elapsedMs}ms"
    )
    ranked
  }

  private fun normalizeAsciiFold(input: String): String {
    val decomposed = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFD)
    return decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
      .lowercase(java.util.Locale.US)
  }

  private fun filterAndRankSubtitlesByTitle(items: List<SubtitleItem>, rawQuery: String): List<SubtitleItem> {
    val cleanQuery = stripEpisodeAndSeasonSuffix(rawQuery).trim()
    if (cleanQuery.isBlank() || items.isEmpty()) return items
    val stopWords = setOf("the", "and", "for", "with", "from", "that", "this", "part", "season", "episode", "movie", "film")
    val foldedQuery = normalizeAsciiFold(cleanQuery)
    val tokens = foldedQuery.split(Regex("""[^a-z0-9\u0600-\u06FF]+"""))
      .filter { it.length >= 3 && it !in stopWords }
      .distinct()
    if (tokens.isEmpty()) return items

    val matched = items.mapNotNull { item ->
      if (item.source.contains("embed", ignoreCase = true) || item.source.contains("direct", ignoreCase = true)) {
        return@mapNotNull Pair(3, item)
      }
      val foldedName = normalizeAsciiFold("${item.releaseName} ${item.id}")
      val exactPhrase = foldedName.contains(foldedQuery.replace(Regex("""\s+"""), ".")) ||
        foldedName.contains(foldedQuery)
      val hitCount = tokens.count { foldedName.contains(it) }
      when {
        exactPhrase -> Pair(2, item)
        hitCount > 0 -> Pair(1 + if (hitCount == tokens.size) 1 else 0, item)
        else -> null // Drop unrelated titles (e.g. Love is Blind when searching The Åre Murders)
      }
    }
    return matched.sortedByDescending { it.first }.map { it.second }
  }

  /**
   * Filters and ranks subtitle results against the requested Season/Episode (`SxxExx`):
   * - Tier 0: Embedded server subtitle tracks
   * - Tier 1: Exact season+episode matches (`S01E01`, `1x01`, `S1E1`)
   * - Tier 2: Results without any explicit conflicting `SyyEzz` tag
   * - Tier 3: Mismatched episodes (e.g., `S03E04` or `S02E01` when watching `S01E01`) are
   *           filtered out whenever valid Tier 0/1/2 matches exist (or pushed to bottom otherwise).
   */
  private fun filterAndRankSubtitlesForEpisode(
    items: List<SubtitleItem>,
    targetSeason: Int?,
    targetEpisode: Int?
  ): List<SubtitleItem> {
    if (targetSeason == null || targetEpisode == null || items.isEmpty()) return items

    val seTagRegex = Regex("\\bS0*([0-9]{1,2})\\s*E0*([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)
    val xTagRegex = Regex("\\b0*([0-9]{1,2})x0*([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)

    fun classifyTier(item: SubtitleItem): Int {
      if (item.sourceSite.contains("مدمج", ignoreCase = true)) return 0
      val name = item.releaseName
      val seMatches = seTagRegex.findAll(name).toList()
      val xMatches = xTagRegex.findAll(name).toList()
      val parsedPairs = (seMatches + xMatches).mapNotNull { m ->
        val s = m.groupValues[1].toIntOrNull()
        val e = m.groupValues[2].toIntOrNull()
        if (s != null && e != null) s to e else null
      }
      if (parsedPairs.isNotEmpty()) {
        return if (parsedPairs.any { (s, e) -> s == targetSeason && e == targetEpisode }) 1 else 3
      }
      return 2
    }

    val exactAndValid = items.filter { classifyTier(it) <= 2 }
      .sortedWith(compareBy<SubtitleItem> { classifyTier(it) }.thenByDescending { it.rating })

    return if (exactAndValid.isNotEmpty()) {
      exactAndValid
    } else {
      items.sortedWith(compareBy<SubtitleItem> { classifyTier(it) }.thenByDescending { it.rating })
    }
  }

  private fun searchWyzieSubtitles(
    lookup: TmdbExternalLookup,
    season: Int,
    episode: Int,
    languageCode: String,
    sourceFilter: SubtitleSourceFilter
  ): List<SubtitleItem> {
    val results = mutableListOf<SubtitleItem>()
    val idParam = lookup.imdbId.ifBlank { lookup.tmdbId.toString() }
    if (idParam.isBlank()) return emptyList()

    val langLabel = getLanguageDisplayName(languageCode)
    val url = buildString {
      append("https://sub.wyzie.ru/search?id=").append(idParam)
      if (lookup.isSeries) {
        append("&season=").append(season.coerceAtLeast(1))
        append("&episode=").append(episode.coerceAtLeast(1))
      }
      append("&language=").append(languageCode)
      when (sourceFilter) {
        SubtitleSourceFilter.SUBDL -> append("&source=subdl")
        SubtitleSourceFilter.OPEN_SUBTITLES -> append("&source=opensubtitles")
        SubtitleSourceFilter.ADDIC7ED -> append("&source=addic7ed")
        SubtitleSourceFilter.ALL -> Unit
      }
    }

    try {
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "application/json")
        .build()
      fastScraperClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) {
          val body = resp.body?.string() ?: ""
          if (body.trim().startsWith("[")) {
            val arr = JSONArray(body)
            for (i in 0 until minOf(arr.length(), 18)) {
              val obj = arr.optJSONObject(i) ?: continue
              val dlUrl = obj.optString("url", "").trim()
              if (!dlUrl.startsWith("http")) continue
              val fmt = obj.optString("format", "srt").lowercase()
              val rawSource = obj.optString("source", "").lowercase()
              val sourceLabel = when {
                rawSource.contains("subdl") || dlUrl.contains("subdl", ignoreCase = true) -> "SubDL.com"
                rawSource.contains("addic7ed") || dlUrl.contains("addic7ed", ignoreCase = true) -> "Addic7ed.com"
                rawSource.contains("opensub") -> "OpenSubtitles.org"
                sourceFilter == SubtitleSourceFilter.SUBDL -> "SubDL.com"
                sourceFilter == SubtitleSourceFilter.ADDIC7ED -> "Addic7ed.com"
                else -> "OpenSubtitles.org"
              }
              if (sourceFilter == SubtitleSourceFilter.SUBDL && sourceLabel != "SubDL.com") continue
              if (sourceFilter == SubtitleSourceFilter.OPEN_SUBTITLES && sourceLabel != "OpenSubtitles.org") continue
              if (sourceFilter == SubtitleSourceFilter.ADDIC7ED && sourceLabel != "Addic7ed.com") continue

              val epTag = if (lookup.isSeries) " S%02dE%02d".format(season, episode) else ""
              val release = obj.optString("release").ifBlank {
                obj.optString("fileName").ifBlank {
                  "${lookup.title}$epTag • ${obj.optString("display", langLabel)} #${i + 1}"
                }
              }
              results.add(
                SubtitleItem(
                  id = "wyzie_${sourceLabel}_${obj.optString("id", i.toString())}_$i",
                  releaseName = release,
                  languageCode = languageCode,
                  languageName = langLabel,
                  format = if (fmt == "vtt") "vtt" else "srt",
                  downloadUrl = dlUrl,
                  source = sourceLabel,
                  rating = 5.0f
                )
              )
            }
          }
        }
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("WyzieSubs", "Wyzie search error: ${e.message}")
    }
    return results
  }

  private fun matchesSubDlLanguage(rawLang: String, targetCode: String): Boolean {
    val clean = rawLang.trim().lowercase()
    if (clean.isBlank()) return true
    return when (targetCode.lowercase()) {
      "ar" -> clean == "ar" || clean == "ara" || clean.contains("arab") || clean.contains("عرب")
      "en" -> clean == "en" || clean == "eng" || clean.contains("english")
      "tr" -> clean == "tr" || clean == "tur" || clean.contains("turk")
      "ko" -> clean == "ko" || clean == "kor" || clean.contains("korean")
      "fr" -> clean == "fr" || clean == "fre" || clean.contains("french")
      else -> clean == targetCode.lowercase()
    }
  }

  private suspend fun searchSubDlSubtitles(
    query: String,
    languageCode: String = "ar",
    tmdbLookup: TmdbExternalLookup? = null,
    seasonNum: Int? = null,
    episodeNum: Int? = null
  ): List<SubtitleItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SubtitleItem>()
    val seenUrls = mutableSetOf<String>()
    val cleanLookupTitle = (tmdbLookup?.title?.takeIf { it.isNotBlank() } ?: cleanMediaTitleForLookup(query)).trim()
    if (cleanLookupTitle.isBlank()) return@withContext emptyList()

    val langLabel = getLanguageDisplayName(languageCode)
    val subDlLangSlug = when (languageCode.lowercase()) {
      "ar" -> "arabic"
      "en" -> "english"
      "tr" -> "turkish"
      "ko" -> "korean"
      "fr" -> "french"
      else -> "arabic"
    }

    fun buildSubDlDownloadUrl(rawUrl: String, sdId: String): String {
      val trimmed = rawUrl.trim()
      if (trimmed.startsWith("https://dl.subdl.com/")) return trimmed
      if (trimmed.startsWith("http://dl.subdl.com/")) return trimmed.replaceFirst("http://", "https://")
      if (trimmed.startsWith("/subtitle/") && (trimmed.endsWith(".zip") || trimmed.endsWith(".srt"))) {
        return "https://dl.subdl.com$trimmed"
      }
      if (sdId.isNotBlank()) {
        val cleanId = sdId.trim().removeSuffix(".zip")
        return "https://dl.subdl.com/subtitle/$cleanId.zip"
      }
      return ""
    }

    fun addSubDlCandidate(
      dlUrl: String,
      releaseName: String,
      idSuffix: String,
      rating: Float = 4.9f
    ) {
      val cleanUrl = dlUrl.trim()
      if (!cleanUrl.startsWith("http") || !seenUrls.add(cleanUrl)) return
      results.add(
        SubtitleItem(
          id = "subdl_${kotlin.math.abs(cleanUrl.hashCode())}_$idSuffix",
          releaseName = releaseName.ifBlank { cleanLookupTitle }.trim(),
          languageCode = languageCode,
          languageName = langLabel,
          format = if (cleanUrl.endsWith(".vtt", ignoreCase = true)) "vtt" else "srt",
          downloadUrl = cleanUrl,
          source = "SubDL.com",
          rating = rating
        )
      )
    }

    fun extractSubtitlesFromSubDlPageHtml(html: String) {
      if (html.isBlank()) return
      // 1) Try __NEXT_DATA__ JSON blob embedded in Next.js SubDL pages
      val nextDataRegex = Regex(
        """<script[^>]+id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
      )
      val nextJsonStr = nextDataRegex.find(html)?.groupValues?.getOrNull(1)?.trim()
      if (!nextJsonStr.isNullOrBlank()) {
        try {
          val rootObj = JSONObject(nextJsonStr)
          val pageQueue = ArrayDeque<Any>()
          pageQueue.add(rootObj)
          while (pageQueue.isNotEmpty() && results.size < 16) {
            when (val cur = pageQueue.removeFirst()) {
              is JSONArray -> {
                for (i in 0 until cur.length()) {
                  cur.opt(i)?.let { pageQueue.add(it) }
                }
              }
              is JSONObject -> {
                val urlVal = cur.optString("url", "").trim()
                val sdId = cur.optString("sd_id", cur.optString("sdId", "")).trim()
                val rawLang = cur.optString("language", cur.optString("lang", "")).trim()
                val releaseVal = cur.optString("release_name", cur.optString("releaseName", cur.optString("name", ""))).trim()
                val itemSeason = cur.optInt("season", -1).takeIf { it > 0 }
                val itemEpisode = cur.optInt("episode", cur.optInt("episode_from", -1)).takeIf { it > 0 }

                val looksLikeSubtitleRecord =
                  (urlVal.contains("/subtitle/", ignoreCase = true) ||
                    urlVal.endsWith(".zip", ignoreCase = true) ||
                    urlVal.endsWith(".srt", ignoreCase = true) ||
                    sdId.isNotBlank()) &&
                  (releaseVal.isNotBlank() || rawLang.isNotBlank() || urlVal.startsWith("https://dl.subdl.com/"))

                if (looksLikeSubtitleRecord && matchesSubDlLanguage(rawLang, languageCode)) {
                  val epMismatch = (seasonNum != null && itemSeason != null && itemSeason != seasonNum) ||
                    (episodeNum != null && itemEpisode != null && itemEpisode != episodeNum)
                  if (!epMismatch) {
                    val dlUrl = buildSubDlDownloadUrl(urlVal, sdId)
                    if (dlUrl.isNotBlank()) {
                      val epTag = if (seasonNum != null && episodeNum != null && !releaseVal.contains("S%02d".format(seasonNum), ignoreCase = true)) {
                        " S%02dE%02d".format(seasonNum, episodeNum)
                      } else ""
                      val titleText = (releaseVal.ifBlank { cleanLookupTitle } + epTag).trim()
                      addSubDlCandidate(dlUrl, titleText, results.size.toString(), 4.95f)
                    }
                  }
                }

                val keys = cur.keys()
                while (keys.hasNext()) {
                  val k = keys.next()
                  cur.opt(k)?.let { v ->
                    if (v is JSONObject || v is JSONArray) pageQueue.add(v)
                  }
                }
              }
            }
          }
        } catch (_: Exception) {}
      }

      // 2) Direct anchor / dl.subdl.com HTML fallback if Next.js payload structure omits nested URLs
      if (results.size < 6) {
        val doc = Jsoup.parse(html, "https://subdl.com/")
        for (a in doc.select("a[href*='dl.subdl.com'], a[href*='/subtitle/']")) {
          if (results.size >= 16) break
          val href = a.absUrl("href").ifBlank { a.attr("href").trim() }
          if (href.contains("dl.subdl.com", ignoreCase = true) || href.endsWith(".zip", ignoreCase = true) || href.endsWith(".srt", ignoreCase = true)) {
            val rowText = a.closest("li, tr, div")?.text().orEmpty()
            val label = cleanHtmlEntities(a.text().ifBlank { rowText }.ifBlank { cleanLookupTitle }).take(140)
            addSubDlCandidate(href, label, "html_${results.size}", 4.8f)
          }
        }
      }
    }

    fun extractSubDlShowPageUrls(searchHtml: String): List<String> {
      val pages = mutableListOf<String>()
      val seenPages = mutableSetOf<String>()
      val nextDataRegex = Regex(
        """<script[^>]+id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
      )
      val nextJsonStr = nextDataRegex.find(searchHtml)?.groupValues?.getOrNull(1)?.trim()
      if (!nextJsonStr.isNullOrBlank()) {
        try {
          val queue = ArrayDeque<Any>()
          queue.add(JSONObject(nextJsonStr))
          while (queue.isNotEmpty() && pages.size < 4) {
            when (val cur = queue.removeFirst()) {
              is JSONArray -> {
                for (i in 0 until cur.length()) cur.opt(i)?.let { queue.add(it) }
              }
              is JSONObject -> {
                val slug = cur.optString("slug", "").trim()
                val link = cur.optString("link", "").trim()
                val pageType = cur.optString("type", "").lowercase()
                val sdId = cur.optString("sd_id", "").trim()
                val candidateUrl = when {
                  link.startsWith("/s/") || link.startsWith("/subtitle/") -> "https://subdl.com$link"
                  sdId.isNotBlank() && slug.isNotBlank() -> "https://subdl.com/subtitle/$sdId/$slug/$subDlLangSlug"
                  pageType in listOf("movie", "tv") && sdId.isNotBlank() -> "https://subdl.com/subtitle/$sdId"
                  else -> ""
                }
                if (candidateUrl.startsWith("https://subdl.com/") && seenPages.add(candidateUrl)) {
                  pages.add(candidateUrl)
                }
                val keys = cur.keys()
                while (keys.hasNext()) {
                  val k = keys.next()
                  cur.opt(k)?.let { if (it is JSONObject || it is JSONArray) queue.add(it) }
                }
              }
            }
          }
        } catch (_: Exception) {}
      }
      if (pages.isEmpty()) {
        val doc = Jsoup.parse(searchHtml, "https://subdl.com/")
        for (a in doc.select("a[href^='/s/'], a[href*='/subtitle/']")) {
          if (pages.size >= 3) break
          val href = a.absUrl("href").trim()
          if (href.startsWith("https://subdl.com/") &&
            !href.contains("dl.subdl.com") &&
            seenPages.add(href)
          ) {
            pages.add(href)
          }
        }
      }
      return pages
    }

    try {
      val searchUrl = "https://subdl.com/search/${URLEncoder.encode(cleanLookupTitle, "UTF-8").replace("+", "%20")}"
      val req = Request.Builder()
        .url(searchUrl)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "en-US,en;q=0.9,ar;q=0.8")
        .build()
      val searchHtml = fastScraperClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
      }
      if (searchHtml.isNotBlank()) {
        extractSubtitlesFromSubDlPageHtml(searchHtml)
        if (results.isEmpty()) {
          val detailUrls = extractSubDlShowPageUrls(searchHtml)
          for (detailUrl in detailUrls.take(2)) {
            val detailReq = Request.Builder()
              .url(detailUrl)
              .header("User-Agent", desktopUserAgent)
              .header("Referer", searchUrl)
              .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
              .build()
            val detailHtml = try {
              fastScraperClient.newCall(detailReq).execute().use { dResp ->
                if (dResp.isSuccessful) dResp.body?.string().orEmpty() else ""
              }
            } catch (_: Exception) {
              ""
            }
            if (detailHtml.isNotBlank()) {
              extractSubtitlesFromSubDlPageHtml(detailHtml)
              if (results.isNotEmpty()) break
            }
          }
        }
      }
      AppDiagnosticsLogger.log("SubDL", "Search '$cleanLookupTitle' ($languageCode) -> ${results.size} items")
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("SubDL", "SubDL search failed: ${e.message}")
    }
    results
  }

  private suspend fun searchOpenSubtitles(
    query: String,
    languageCode: String = "ar",
    tmdbLookup: TmdbExternalLookup? = null,
    seasonNum: Int? = null,
    episodeNum: Int? = null
  ): List<SubtitleItem> = withContext(Dispatchers.IO) {
    val list = mutableListOf<SubtitleItem>()
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) return@withContext emptyList()

    val langLabel = getLanguageDisplayName(languageCode)
    val iso3Lang = when (languageCode) {
      "ar" -> "ara"
      "en" -> "eng"
      "tr" -> "tur"
      "ko" -> "kor"
      "fr" -> "fre"
      else -> "ara"
    }

    // 1) Try OpenSubtitles REST API v1 (returns direct .gz SRT download links)
    try {
      val cleanLookupTitle = tmdbLookup?.title ?: cleanMediaTitleForLookup(cleanQuery)
      val isSeriesSearch = (tmdbLookup?.isSeries == true) || (seasonNum != null && episodeNum != null)
      // OpenSubtitles REST API v1 requires URL parameters in strict alphabetical order:
      // episode -> imdbid/query -> season -> sublanguageid
      val restUrl = if (tmdbLookup != null && tmdbLookup.imdbId.startsWith("tt")) {
        val numericImdb = tmdbLookup.imdbId.removePrefix("tt")
        buildString {
          append("https://rest.opensubtitles.org/search")
          if (isSeriesSearch && episodeNum != null) {
            append("/episode-").append(episodeNum)
          }
          append("/imdbid-").append(numericImdb)
          if (isSeriesSearch && seasonNum != null) {
            append("/season-").append(seasonNum)
          }
          append("/sublanguageid-").append(iso3Lang)
        }
      } else {
        val enc = URLEncoder.encode(cleanLookupTitle.lowercase(), "UTF-8")
        buildString {
          append("https://rest.opensubtitles.org/search")
          if (isSeriesSearch && episodeNum != null) {
            append("/episode-").append(episodeNum)
          }
          append("/query-").append(enc)
          if (isSeriesSearch && seasonNum != null) {
            append("/season-").append(seasonNum)
          }
          append("/sublanguageid-").append(iso3Lang)
        }
      }

      val req = Request.Builder()
        .url(restUrl)
        .header("User-Agent", "TemporaryUserAgent")
        .header("X-User-Agent", "TemporaryUserAgent")
        .header("Accept", "application/json")
        .build()

      fastScraperClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) {
          val body = resp.body?.string() ?: ""
          if (body.trim().startsWith("[")) {
            val arr = JSONArray(body)
            for (i in 0 until minOf(arr.length(), 15)) {
              val item = arr.optJSONObject(i) ?: continue
              val gzLink = item.optString("SubDownloadLink", "").trim()
              if (!gzLink.startsWith("http")) continue
              // Verify SeriesSeason/SeriesEpisode metadata from OpenSubtitles when searching a specific episode
              if (seasonNum != null && episodeNum != null) {
                val itemSeason = item.optString("SeriesSeason", "").toIntOrNull()
                val itemEpisode = item.optString("SeriesEpisode", "").toIntOrNull()
                if (itemSeason != null && itemSeason > 0 && itemSeason != seasonNum) continue
                if (itemEpisode != null && itemEpisode > 0 && itemEpisode != episodeNum) continue
              }
              val release = item.optString("MovieReleaseName").ifBlank {
                item.optString("SubFileName", "$cleanLookupTitle ($langLabel)")
              }.trim()
              val subFormat = item.optString("SubFormat", "srt").lowercase()
              list.add(
                SubtitleItem(
                  id = "os_rest_${item.optString("IDSubtitleFile", UUID.randomUUID().toString())}",
                  releaseName = release,
                  languageCode = languageCode,
                  languageName = langLabel,
                  format = subFormat,
                  downloadUrl = gzLink,
                  source = "OpenSubtitles.org",
                  rating = item.optString("SubRating", "9.6").toFloatOrNull()?.div(2f)?.coerceIn(3.5f, 5.0f) ?: 4.9f
                )
              )
            }
          }
        }
      }
    } catch (_: Exception) {
    }

    list
  }

  /**
   * Downloads the full `.srt`, `.vtt`, or `.gz` subtitle file from `item.downloadUrl`,
   * auto-detects Arabic UTF-8 vs Windows-1256 encoding, parses all timed cues off the main thread,
   * and writes a local `.vtt` file into `context.cacheDir` so both ExoPlayer and WebView render it!
   */
  suspend fun resolveAndParseSubtitleItem(
    context: Context,
    item: SubtitleItem
  ): SubtitleItem = withContext(Dispatchers.IO) {
    if (item.parsedCues.isNotEmpty() && item.localFileUri.isNotBlank()) {
      return@withContext item
    }

    val startMs = System.currentTimeMillis()
    try {
      var rawSubText = ""
      var downloadedByteCount = 0
      var downloadedContentType = ""

      if (item.downloadUrl.startsWith("http")) {
        val reqBuilder = Request.Builder()
          .url(item.downloadUrl)
          .header("User-Agent", if (item.downloadUrl.contains("opensubtitles.org")) "TemporaryUserAgent" else desktopUserAgent)
          .header("Accept", "*/*")
        if (item.downloadUrl.contains("opensubtitles.org")) {
          reqBuilder.header("X-User-Agent", "TemporaryUserAgent")
        }

        val downloadedText = withTimeoutOrNull(9_000L) {
          fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
            downloadedContentType = resp.header("Content-Type").orEmpty()
            if (!resp.isSuccessful) {
              AppDiagnosticsLogger.log(
                "Subtitles",
                "[Subtitles] HTTP ${resp.code} for '${item.releaseName}' contentType=$downloadedContentType url=${item.downloadUrl}",
                isError = true
              )
              return@use ""
            }
            val rawBytes = resp.body?.bytes() ?: ByteArray(0)
            downloadedByteCount = rawBytes.size
            if (rawBytes.isEmpty()) return@use ""
            SubtitleDecoder.decodeRawSubtitleBytes(
              rawBytes = rawBytes,
              downloadUrl = item.downloadUrl,
              releaseHint = item.releaseName,
              languageCode = item.languageCode
            )
          }
        } ?: ""
        rawSubText = downloadedText
      }

      if (rawSubText.isBlank() && item.rawVttDataUri.startsWith("data:text/vtt;charset=utf-8;base64,")) {
        val b64 = item.rawVttDataUri.substringAfter("base64,")
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        downloadedByteCount = bytes.size
        rawSubText = SubtitleDecoder.decodeBytesWithArabicSupport(bytes)
      }

      if (SubtitleDecoder.isHtmlOrChallengePage(rawSubText)) {
        AppDiagnosticsLogger.log(
          "Subtitles",
          SubtitleDecoder.buildRejectionDiagnostic(downloadedByteCount, downloadedContentType, rawSubText),
          isError = true
        )
        return@withContext item.copy(rawVttDataUri = "", localFileUri = "", parsedCues = emptyList())
      }

      val vttContent = SubtitleDecoder.convertRawToCleanWebVtt(rawSubText)
      val parsedCues = SubtitleDecoder.parseSubtitleCues(vttContent)
      if (parsedCues.isEmpty()) {
        AppDiagnosticsLogger.log(
          "Subtitles",
          SubtitleDecoder.buildRejectionDiagnostic(downloadedByteCount, downloadedContentType, rawSubText),
          isError = true
        )
        return@withContext item.copy(rawVttDataUri = "", localFileUri = "", parsedCues = emptyList())
      }

      val dataUri = convertSrtToVttDataUri(vttContent)
      val cacheFile = File(context.cacheDir, "asser_sub_${kotlin.math.abs(item.id.hashCode())}.vtt")
      cacheFile.writeText(vttContent, Charsets.UTF_8)
      val localUri = Uri.fromFile(cacheFile).toString()

      val elapsedMs = System.currentTimeMillis() - startMs
      AppDiagnosticsLogger.log(
        "Subtitles",
        "Loaded subtitle '${item.releaseName}' (${parsedCues.size} cues) in ${elapsedMs}ms -> $localUri"
      )

      item.copy(
        rawVttDataUri = dataUri,
        localFileUri = localUri,
        parsedCues = parsedCues
      )
    } catch (e: Exception) {
      AppDiagnosticsLogger.log(
        "SubtitlesError",
        "Failed to download/parse subtitle ${item.downloadUrl}: ${e.message}",
        isError = true
      )
      item.copy(rawVttDataUri = "", localFileUri = "", parsedCues = emptyList())
    }
  }

  fun parseSubtitleCues(rawSubtitleText: String): List<ParsedSubtitleCue> {
    return SubtitleDecoder.parseSubtitleCues(rawSubtitleText)
  }

  private fun convertRawToCleanWebVtt(rawSubtitleText: String): String {
    return SubtitleDecoder.convertRawToCleanWebVtt(rawSubtitleText)
  }

  fun convertSrtToVttDataUri(rawSubtitleText: String): String {
    val vttText = convertRawToCleanWebVtt(rawSubtitleText)
    return try {
      val base64 = Base64.encodeToString(vttText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
      "data:text/vtt;charset=utf-8;base64,$base64"
    } catch (_: Exception) {
      ""
    }
  }

  private fun getLanguageDisplayName(languageCode: String): String {
    return when (languageCode) {
      "ar" -> "العربية (Arabic)"
      "en" -> "الإنجليزية (English)"
      "tr" -> "التركية (Turkish)"
      "ko" -> "الكورية (Korean)"
      "fr" -> "الفرنسية (French)"
      else -> "العربية (Arabic)"
    }
  }

  private fun cleanHtmlEntities(str: String): String {
    return str.replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&#8211;", "-")
      .replace("&#8217;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .trim()
  }

  data class StandardizedMediaTitleInfo(
    val cleanTitle: String,
    val year: String,
    val isSeries: Boolean,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val displayTitle: String,
    val subtitleQuery: String
  )

  /**
   * Background full-season hydration across TopCinema, Akwam, and EgyBest.
   * Runs strictly on Dispatchers.IO with session caching so it adds **0ms** to FIRST_FRAME_MS.
   * Works identically for Direct Play, Resume, and Cast LINK_HANDOVER.
   */
  suspend fun hydrateSeasonsInBackground(
    pageUrl: String,
    portal: StreamingPortal,
    titleHint: String,
    activeSeasonNumber: Int,
    existingSeasons: List<ScrapedSeasonItem>
  ): List<ScrapedSeasonItem> = withContext(Dispatchers.IO) {
    val cleanUrl = pageUrl.trim()
    val safeActiveSeason = activeSeasonNumber.coerceAtLeast(1)
    val beforeCount = existingSeasons.size
    if (cleanUrl.isBlank() || !cleanUrl.startsWith("http", ignoreCase = true)) {
      return@withContext existingSeasons
    }

    val cleanTitle = stripEpisodeAndSeasonSuffix(titleHint).ifBlank { titleHint.trim() }
    val normalizedTitle = StrictTitleMatcher.normalize(cleanTitle)
    val showTokens = extractNormalizedShowTokens(cleanTitle.ifBlank { cleanUrl })

    fun fetchHtmlWithResolvedUrl(targetUrl: String): Pair<String, String> {
      if (!targetUrl.startsWith("http")) return "" to targetUrl
      val targetOrigin = extractOrigin(targetUrl, portal.homeUrl)
      val cookieHeader = safeGetWebViewCookie(targetUrl)
      return try {
        val reqBuilder = Request.Builder()
          .url(targetUrl)
          .header("User-Agent", desktopUserAgent)
          .header("Referer", "$targetOrigin/")
          .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
          .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
        if (cookieHeader.isNotBlank()) reqBuilder.header("Cookie", cookieHeader)
        fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
          val finalUrl = resp.request.url.toString().ifBlank { targetUrl }
          val bodyStr = resp.body?.string().orEmpty()
          if (isCloudflareOrBlockedHtml(resp.code, bodyStr)) "" to finalUrl else bodyStr to finalUrl
        }
      } catch (_: Exception) {
        "" to targetUrl
      }
    }

    try {
      when (portal) {
        StreamingPortal.TOP_CINEMA -> {
          val isAlreadySeries = cleanUrl.contains("/series/", ignoreCase = true)
          var parentSeriesUrl: String? = if (isAlreadySeries) cleanUrl else null
          val cachedDirect = parentSeriesUrl?.let { SeasonHydrationHelper.getTopCinemaCached(it) }
          if (!cachedDirect.isNullOrEmpty()) {
            val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, cachedDirect, safeActiveSeason, cleanUrl)
            SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "parent_url")
            return@withContext merged
          }

          if (parentSeriesUrl == null) {
            val fetchUrl = if (cleanUrl.contains("/watch", ignoreCase = true)) {
              cleanUrl.substringBefore("/watch").trimEnd('/') + "/"
            } else {
              cleanUrl
            }
            val (epHtml, epFinalUrl) = fetchHtmlWithResolvedUrl(fetchUrl)
            if (epHtml.isNotBlank()) {
              val epDoc = Jsoup.parse(epHtml, epFinalUrl)
              parentSeriesUrl = findParentOverviewLink(epDoc, epFinalUrl, listOf("/series/"), showTokens)
                ?: epDoc.select("a[href*='/series/']")
                  .map { resolveRelativeUrl(epFinalUrl, it.attr("href")) }
                  .firstOrNull { it.contains("/series/", ignoreCase = true) && !it.contains("/watch/", ignoreCase = true) }
            }
          }

          if (parentSeriesUrl.isNullOrBlank()) {
            return@withContext existingSeasons
          }

          val cachedParent = SeasonHydrationHelper.getTopCinemaCached(parentSeriesUrl)
          if (!cachedParent.isNullOrEmpty()) {
            val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, cachedParent, safeActiveSeason, cleanUrl)
            SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "parent_url")
            return@withContext merged
          }

          val (pHtml, pFinalUrl) = fetchHtmlWithResolvedUrl(parentSeriesUrl)
          if (pHtml.isBlank()) return@withContext existingSeasons
          val pDoc = Jsoup.parse(pHtml, pFinalUrl)
          val map = linkedMapOf<Int, String>()
          collectArabicPortalSeasonsFromDoc(pDoc, pFinalUrl, portal, showTokens, map)
          val discovered = map.entries.sortedBy { it.key }.map { (sNum, sUrl) ->
            ScrapedSeasonItem(seasonNumber = sNum, title = "الموسم $sNum", url = sUrl)
          }
          SeasonHydrationHelper.putTopCinemaCached(parentSeriesUrl, discovered)
          val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, discovered, safeActiveSeason, cleanUrl)
          SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "parent_url")
          return@withContext merged
        }

        StreamingPortal.AKWAM -> {
          if (existingSeasons.size > 1) return@withContext existingSeasons
          if (normalizedTitle.isBlank()) return@withContext existingSeasons
          val cached = SeasonHydrationHelper.getAkwamCached(normalizedTitle)
          if (!cached.isNullOrEmpty()) {
            val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, cached, safeActiveSeason, cleanUrl)
            SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "search_cache")
            return@withContext merged
          }

          val hits = searchAkwam(cleanTitle, "series")
          val discovered = ArrayList<ScrapedSeasonItem>()
          for (hit in hits) {
            if (!hit.url.contains("/series/", ignoreCase = true)) continue
            val m = StrictTitleMatcher.match(cleanTitle, hit.title)
            if (!m.accepted) continue
            val sNum = SeasonHydrationHelper.extractSeasonNumber(hit.title, hit.url) ?: 1
            discovered.add(ScrapedSeasonItem(seasonNumber = sNum, title = "الموسم $sNum", url = hit.url))
          }
          if (discovered.isNotEmpty()) {
            SeasonHydrationHelper.putAkwamCached(normalizedTitle, discovered)
          }
          val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, discovered, safeActiveSeason, cleanUrl)
          SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "search_cache")
          return@withContext merged
        }

        StreamingPortal.EGYBEST -> {
          if (existingSeasons.size > 1) return@withContext existingSeasons
          if (normalizedTitle.isBlank()) return@withContext existingSeasons
          val cached = SeasonHydrationHelper.getEgyBestCached(normalizedTitle)
          if (!cached.isNullOrEmpty()) {
            val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, cached, safeActiveSeason, cleanUrl)
            SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "search_cache")
            return@withContext merged
          }

          var hits = EgyBestClient.search(cleanTitle)
          if (hits.isEmpty()) {
            val singleToken = cleanTitle.split(Regex("\\s+")).firstOrNull { it.length >= 3 }.orEmpty()
            if (singleToken.isNotBlank() && singleToken != cleanTitle) {
              hits = EgyBestClient.search(singleToken)
            }
          }
          val bySeason = LinkedHashMap<Int, ScrapedSeasonItem>()
          for (hit in hits) {
            val m = StrictTitleMatcher.match(cleanTitle, hit.title)
            if (!m.accepted) continue
            val (parsedS, _) = EgyBestClient.parseSeasonEpisodeFromUrl(hit.url)
            val sNum = parsedS ?: SeasonHydrationHelper.extractSeasonNumber(hit.title, hit.url) ?: 1
            if (!bySeason.containsKey(sNum)) {
              bySeason[sNum] = ScrapedSeasonItem(seasonNumber = sNum, title = "الموسم $sNum", url = hit.url)
            }
          }
          val discovered = bySeason.values.sortedBy { it.seasonNumber }
          if (discovered.isNotEmpty()) {
            SeasonHydrationHelper.putEgyBestCached(normalizedTitle, discovered)
          }
          val merged = SeasonHydrationHelper.mergeSeasons(existingSeasons, discovered, safeActiveSeason, cleanUrl)
          SeasonHydrationHelper.logHydrated(portal, beforeCount, merged.size, "search_cache")
          return@withContext merged
        }

        else -> return@withContext existingSeasons
      }
    } catch (t: Throwable) {
      AppDiagnosticsLogger.log("SEASONS_HYDRATE", "[SEASONS_HYDRATE] portal=${portal.id} skipped err=${t.message}")
      return@withContext existingSeasons
    }
  }

  companion object {
    const val REMOTE_WORKER_BASE_URL = "https://assertv.savant47.workers.dev"

    private val remoteConfigFetchedThisSession = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var sslInstalled = false

    @Volatile
    private var cachedWebViewCleanUa: String? = null

    fun resolveSharedChromeUserAgent(context: Context? = com.example.AppRuntimeMemoryGuard.appContext): String {
      cachedWebViewCleanUa?.let { return it }
      if (context != null) {
        try {
          val rawUa = android.webkit.WebSettings.getDefaultUserAgent(context)
          val cleanNative = rawUa
            .replace("; wv)", ")")
            .replace("Version/4.0 ", "")
            .replace(Regex("\\s+"), " ")
            .trim()
          if (cleanNative.isNotBlank()) {
            cachedWebViewCleanUa = cleanNative
            return cleanNative
          }
        } catch (_: Throwable) {}
      }
      return try {
        System.getProperty("http.agent")?.trim().orEmpty()
      } catch (_: Throwable) {
        ""
      }
    }

    private const val CIRCUIT_BREAKER_FAILURE_THRESHOLD = 2
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 10L * 60_000L

    private data class ServerCircuitState(
      val consecutiveFailures: Int = 0,
      val openUntilMs: Long = 0L
    )

    private val serverCircuitMap = java.util.concurrent.ConcurrentHashMap<String, ServerCircuitState>()

    fun extractCanonicalMediaKey(rawUrl: String?): String {
      val trimmed = rawUrl?.trim().orEmpty()
      if (!trimmed.startsWith("http", ignoreCase = true)) return ""
      val rawPath = try {
        Uri.parse(trimmed).path.orEmpty()
      } catch (_: Throwable) {
        trimmed.substringAfter("://", "").substringAfter('/', "").let { if (it.isNotEmpty()) "/$it" else "" }
      }
      val cleanPath = rawPath
        .substringBefore('?')
        .substringBefore('#')
        .trim()
        .trimEnd('/')
        .lowercase()
      if (cleanPath.isBlank()) return ""

      val tierStripped = cleanPath.replace(
        Regex("_(?:[lnhxo]|,[lnhxo,]+)(?:\\.urlset)?(?:/.*)?$", RegexOption.IGNORE_CASE),
        ""
      )
      if (tierStripped != cleanPath && tierStripped.isNotBlank()) {
        val leaf = tierStripped.substringAfterLast('/')
        return if (leaf.length >= 6) leaf else tierStripped
      }

      val isHlsOrDashPath = cleanPath.endsWith(".m3u8") ||
        cleanPath.endsWith(".mpd") ||
        cleanPath.endsWith(".ts") ||
        cleanPath.endsWith(".m4s") ||
        cleanPath.contains(".urlset")
      if (!isHlsOrDashPath) {
        return cleanPath
      }

      val segments = cleanPath.split('/').filter { it.isNotBlank() }.toMutableList()
      if (segments.isEmpty()) return cleanPath
      val lastSeg = segments.last()
      if (lastSeg.endsWith(".m3u8") || lastSeg.endsWith(".mpd") || lastSeg.endsWith(".ts") || lastSeg.endsWith(".m4s")) {
        if (segments.size >= 2) {
          segments.removeAt(segments.lastIndex)
        }
      }
      if (segments.isNotEmpty() && Regex("^\\d{3,4}p$").matches(segments.last())) {
        if (segments.size >= 2) {
          segments.removeAt(segments.lastIndex)
        }
      }
      if (segments.isNotEmpty()) {
        val strippedLeaf = segments.last()
          .replace(Regex("_(?:[lnhxo]|,[lnhxo,]+)(?:\\.urlset)?$", RegexOption.IGNORE_CASE), "")
        if (strippedLeaf.isNotBlank()) {
          segments[segments.lastIndex] = strippedLeaf
        }
      }
      val leaf = segments.lastOrNull().orEmpty()
      return if (leaf.length >= 8) leaf else ("/" + segments.joinToString("/"))
    }

    private val circuitBreaker = ServerCircuitBreaker()

    fun extractServerCircuitKey(embedUrl: String, serverName: String = ""): String =
      circuitBreaker.extractKey(embedUrl, serverName)

    /**
     * Records a server failure in the resilient circuit breaker:
     * - Transient errors (HTTP 502/503/504/429, timeouts, stalls): 4 failures -> 90s cooldown.
     * - Permanent errors (HTTP 404/410/403): 2 failures -> 3min cooldown.
     * Returns true if the circuit breaker is now tripped (open) for this server.
     */
    fun recordServerFailure(
      embedUrl: String,
      serverName: String = "",
      reason: String = "",
      httpStatusCode: Int = 0
    ): Boolean {
      val outcome = circuitBreaker.recordFailure(
        embedUrl = embedUrl,
        serverName = serverName,
        reason = reason,
        httpStatusCode = httpStatusCode
      )
      if (outcome.tripped) {
        val cooldownSec = outcome.cooldownMs / 1000L
        val kind = if (outcome.isTransient) "transient" else "permanent"
        AppDiagnosticsLogger.log(
          "CircuitBreaker",
          "Server [${outcome.key}] tripped ($kind, count=${outcome.consecutiveFailures}, reason=$reason) — skipping for ${cooldownSec}s",
          isError = true
        )
      }
      return outcome.tripped
    }

    fun recordServerSuccess(embedUrl: String, serverName: String = "") {
      circuitBreaker.recordSuccess(embedUrl, serverName)
    }

    fun isServerCircuitOpen(embedUrl: String, serverName: String = ""): Boolean =
      circuitBreaker.isOpen(embedUrl, serverName)

    fun ensurePlayableServerAvailable(servers: List<ScrapedWatchServer>): ScrapedWatchServer? =
      circuitBreaker.ensurePlayableServerAvailable(servers)

    fun pickNextHealthyServer(
      servers: List<ScrapedWatchServer>,
      currentEmbedUrl: String,
      triedUrlsInSession: Set<String> = emptySet()
    ): ScrapedWatchServer? {
      if (servers.isEmpty()) return null
      val currentKey = extractServerCircuitKey(currentEmbedUrl)
      // 1. Prefer an untried server whose circuit breaker is closed
      val healthyUntried = servers.firstOrNull { srv ->
        srv.embedUrl != currentEmbedUrl &&
          srv.embedUrl !in triedUrlsInSession &&
          !srv.embedUrl.startsWith("topcinema-ajax://") &&
          !isServerCircuitOpen(srv.embedUrl, srv.name) &&
          extractServerCircuitKey(srv.embedUrl, srv.name) != currentKey
      }
      if (healthyUntried != null) return healthyUntried

      // 2. Next any server after current in list order whose circuit breaker is closed
      val currentIdx = servers.indexOfFirst { it.embedUrl == currentEmbedUrl }
      if (currentIdx >= 0) {
        for (offset in 1 until servers.size) {
          val candidate = servers[(currentIdx + offset) % servers.size]
          if (!candidate.embedUrl.startsWith("topcinema-ajax://") &&
              !isServerCircuitOpen(candidate.embedUrl, candidate.name)
          ) {
            return candidate
          }
        }
      }
      return ensurePlayableServerAvailable(servers)
    }

    private val trustAllManager = object : X509TrustManager {
      override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
      override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
      override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /**
     * Strips any appended episode/season suffixes (e.g. "- الحلقة 6: The Relic - الحلقة 7: The Dive",
     * "- S01E06", "• Episode 8") so `seriesTitle` NEVER accumulates previous episode names.
     */
    fun stripEpisodeAndSeasonSuffix(raw: String): String {
      if (raw.isBlank()) return ""
      // First cut off anything after a separator followed by an episode/season/part marker
      val cutMatch = Regex(
        "\\s*[-•|:]\\s*(?:الحلقة|الحلقه|حلقة|حلقه|الموسم|موسم|الجزء|جزء|S0*[0-9]{1,2}\\s*E0*[0-9]{1,4}|[0-9]{1,2}x[0-9]{1,4}|Episode\\s*[0-9]|Ep\\s*[0-9]|Season\\s*[0-9]|Part\\s*[0-9]).*$",
        RegexOption.IGNORE_CASE
      ).find(raw)
      val basePart = if (cutMatch != null && cutMatch.range.first >= 2) {
        raw.substring(0, cutMatch.range.first)
      } else {
        raw
      }
      return basePart
        .replace(Regex("\\bS0*[0-9]{1,2}\\s*E0*[0-9]{1,4}\\b.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\b0*[0-9]{1,2}x0*[0-9]{1,4}\\b.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("(?:الموسم|موسم|الجزء|جزء)\\s*(?:الحادي|الحادى|الاحدى|الاحدي|الاول|الأول|الثاني|الثانى|الثالث|الرابع|الخامس|السادس|السابع|الثامن|التاسع|العاشر|العشرون|العشرين|[0-9]{1,2}).*$"), "")
        .replace(Regex("(?:الحلقة|الحلقه|حلقة|حلقه)\\s*[0-9]{1,4}.*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '-', ':', '|', '•')
    }

    /**
     * Parses Arabic ordinal season/part labels from 1 up to 25 (e.g. "الموسم الأول", "الجزء الحادي عشر", "الجزء الخامس والعشرون"),
     * normalizing hyphens/underscores to spaces and checking compound ordinals (21..25, 11..19) before single ordinals (1..10, 20).
     */
    fun parseArabicOrdinalSeason(raw: String): Int? {
      if (raw.isBlank()) return null
      val norm = raw
        .replace('-', ' ')
        .replace('_', ' ')
        .replace('/', ' ')
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ى', 'ي')
        .replace(Regex("\\s+"), " ")
      val marker = when {
        norm.contains("موسم") -> "موسم"
        norm.contains("جزء") -> "جزء"
        else -> return null
      }
      return when {
        norm.contains("$marker الحادي والعشرون") || norm.contains("$marker الحادي والعشرين") -> 21
        norm.contains("$marker الثاني والعشرون") || norm.contains("$marker الثاني والعشرين") -> 22
        norm.contains("$marker الثالث والعشرون") || norm.contains("$marker الثالث والعشرين") -> 23
        norm.contains("$marker الرابع والعشرون") || norm.contains("$marker الرابع والعشرين") -> 24
        norm.contains("$marker الخامس والعشرون") || norm.contains("$marker الخامس والعشرين") -> 25
        norm.contains("$marker الحادي عشر") || norm.contains("$marker الاحدي عشر") -> 11
        norm.contains("$marker الثاني عشر") -> 12
        norm.contains("$marker الثالث عشر") -> 13
        norm.contains("$marker الرابع عشر") -> 14
        norm.contains("$marker الخامس عشر") -> 15
        norm.contains("$marker السادس عشر") -> 16
        norm.contains("$marker السابع عشر") -> 17
        norm.contains("$marker الثامن عشر") -> 18
        norm.contains("$marker التاسع عشر") -> 19
        norm.contains("$marker العشرون") || norm.contains("$marker العشرين") -> 20
        norm.contains("$marker الاول") -> 1
        norm.contains("$marker الثاني") -> 2
        norm.contains("$marker الثالث") -> 3
        norm.contains("$marker الرابع") -> 4
        norm.contains("$marker الخامس") -> 5
        norm.contains("$marker السادس") -> 6
        norm.contains("$marker السابع") -> 7
        norm.contains("$marker الثامن") -> 8
        norm.contains("$marker التاسع") -> 9
        norm.contains("$marker العاشر") -> 10
        else -> null
      }
    }

    /**
     * Produces standardized display titles and subtitle auto-search queries:
     * - Series episodes: `Silo S01E01`, `Lost S04E15` (strips year parentheses & Arabic filler words)
     * - Movies: `Interstellar (2014)` for display, `Interstellar` for subtitle lookup
     */
    fun formatStandardizedEpisodeInfo(
      seriesTitle: String,
      pageTitle: String,
      lastSearchQuery: String,
      watchPageUrl: String,
      embedUrl: String,
      serverName: String,
      isSeriesHint: Boolean,
      selectedSeasonHint: Int,
      currentEpisodeHint: Int
    ): StandardizedMediaTitleInfo {
      val decodedWatchUrl = try { java.net.URLDecoder.decode(watchPageUrl, "UTF-8") } catch (_: Exception) { watchPageUrl }
      val decodedEmbedUrl = try { java.net.URLDecoder.decode(embedUrl, "UTF-8") } catch (_: Exception) { embedUrl }

      fun extractSeasonFromSource(src: String): Int? {
        if (src.isBlank()) return null
        Regex("/(?:tv|series)/(?:[^/]+/)?[0-9]{2,8}/([0-9]{1,2})/[0-9]{1,4}", RegexOption.IGNORE_CASE)
          .find(src)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("\\bS0*([0-9]{1,2})\\s*E0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("\\b0*([0-9]{1,2})x0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("(?:الموسم|موسم|الجزء|جزء|\\bseason|\\bpart)\\s*[-:_]?\\s*([0-9]{1,2})(?=$|[^0-9])", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return parseArabicOrdinalSeason(src)
      }

      fun extractEpisodeFromSource(src: String): Int? {
        if (src.isBlank()) return null
        Regex("/(?:tv|series)/(?:[^/]+/)?[0-9]{2,8}/[0-9]{1,2}/([0-9]{1,4})", RegexOption.IGNORE_CASE)
          .find(src)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("\\bS0*[0-9]{1,2}\\s*E0*([0-9]{1,4})\\b", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("\\b0*[0-9]{1,2}x0*([0-9]{1,4})\\b", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        Regex("(?:الحلقة|الحلقه|حلقة|حلقه|\\bepisode|\\bep)\\s*[-:_]?\\s*([0-9]{1,4})(?=$|[^0-9])", RegexOption.IGNORE_CASE)
          .findAll(src).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return null
      }

      // 1. Strict priority order so stale text NEVER overrides the currently playing episode:
      //    embedUrl path -> decodedWatchUrl -> explicit currentEpisodeHint -> serverName -> pageTitle (last match)
      val parsedSeason = extractSeasonFromSource(decodedEmbedUrl)
        ?: extractSeasonFromSource(decodedWatchUrl)
        ?: selectedSeasonHint.takeIf { it > 0 && isSeriesHint }
        ?: extractSeasonFromSource(serverName)
        ?: extractSeasonFromSource(pageTitle)

      val parsedEpisode = extractEpisodeFromSource(decodedEmbedUrl)
        ?: extractEpisodeFromSource(decodedWatchUrl)
        ?: currentEpisodeHint.takeIf { it > 0 && isSeriesHint }
        ?: extractEpisodeFromSource(serverName)
        ?: extractEpisodeFromSource(pageTitle)

      val lowerUrls = "$decodedWatchUrl $decodedEmbedUrl".lowercase()
      val isExplicitMovie = lowerUrls.contains("/movie/") ||
        lowerUrls.contains("/movies/") ||
        lowerUrls.contains("/film/") ||
        decodedWatchUrl.contains("فيلم") ||
        pageTitle.contains("فيلم") ||
        seriesTitle.contains("فيلم")

      val hasRealSeriesIndicator = !isExplicitMovie && (
        parsedSeason != null ||
          parsedEpisode != null ||
          lowerUrls.contains("/tv/") ||
          lowerUrls.contains("/series/") ||
          lowerUrls.contains("/anime/") ||
          decodedWatchUrl.contains("مسلسل") ||
          pageTitle.contains("مسلسل") ||
          (isSeriesHint && (selectedSeasonHint > 0 || currentEpisodeHint > 0))
        )

      val isSeries = hasRealSeriesIndicator &&
        (parsedEpisode != null || currentEpisodeHint > 0 || lowerUrls.contains("/tv/") || lowerUrls.contains("/series/"))

      val finalSeason = if (isSeries) {
        (parsedSeason ?: selectedSeasonHint.takeIf { it > 0 } ?: 1).coerceAtLeast(1)
      } else null

      val finalEpisode = if (isSeries) {
        (parsedEpisode ?: currentEpisodeHint.takeIf { it > 0 })?.takeIf { it > 0 }
      } else null

      // 2. Pick pure base show title (strip all episode suffixes & episode subtitles first!)
      val urlSlugFallback = Regex("/(?:tv|movie|series|anime)/([a-z0-9\\-]+)(?:/|$)", RegexOption.IGNORE_CASE)
        .find(decodedWatchUrl)?.groupValues?.get(1)
        ?.replace("-", " ")
        ?.split(" ")
        ?.filter { it.isNotBlank() }
        ?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        ?: ""

      val rawCandidates = listOf(seriesTitle, lastSearchQuery, pageTitle, urlSlugFallback)
        .map { it.trim() }
        .filter {
          it.isNotBlank() &&
            !it.startsWith("http", ignoreCase = true) &&
            !TvPreferencesRepository.isGenericPortalOrAppTitle(it)
        }

      val year = rawCandidates.firstNotNullOfOrNull { cand ->
        Regex("\\(?((?:19|20)\\d{2})\\)?").find(cand)?.groupValues?.get(1)
      } ?: ""

      fun sanitizeTitleCandidate(raw: String): String {
        val baseOnly = stripEpisodeAndSeasonSuffix(raw).ifBlank { raw }
        val withoutTags = baseOnly
          .replace(Regex("\\bS0*[0-9]{1,2}\\s*E0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("\\b0*[0-9]{1,2}x0*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("\\((?:19|20)\\d{2}\\)"), " ")
          .replace(Regex("\\[(?:19|20)\\d{2}\\]"), " ")
          .replace(Regex("\\b(?:19|20)\\d{2}\\b"), " ")
          .replace(Regex("\\b(?:season|part|episode|ep)\\s*[-:]?\\s*[0-9]{1,4}\\b", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("(?:الموسم|موسم|الجزء|جزء)\\s*(?:الاول|الأول|الثاني|الثانى|الثالث|الرابع|الخامس|السادس|السابع|الثامن|التاسع|العاشر|[0-9]{1,2})"), " ")
          .replace(Regex("(?:الحلقة|الحلقه|حلقة|حلقه)\\s*[0-9]{1,4}"), " ")
          .replace(
            Regex("(?:مشاهدة|مشاهده|تحميل|فيلم|مسلسل|مترجم|مترجمة|مترجمه|مدبلج|مدبلجة|مدبلجه|كامل|كاملة|كامله|اون لاين|أونلاين|اونلاين|والاخيرة|والأخيرة|الأخيرة|الاخيرة|بجودة|عالية|توب سينما|ووتش سيريز|فاصل إعلاني|فاصل اعلاني|فاصل|أكوام|اكوام|لاروزا|ايجي ديد|سبيس باور فان)"),
            " "
          )
          .replace(
            Regex("\\b(?:HD|FHD|UHD|4K|1080p|720p|480p|360p|WEB-DL|WEBRip|BluRay|HDRip|TopCinema|FaselHD|Fasel\\s*hd|Fasel|Akwam|Asser\\s*TV|EgyDead|LaRoza|SpacePowerFan)\\b", RegexOption.IGNORE_CASE),
            " "
          )
          .replace(Regex("[()\\[\\]]"), " ")

        // Prefer clean English/Latin show title when available (e.g., "Silo", "The Gentlemen", "Lost")
        val latinMatch = Regex("[A-Za-z][A-Za-z0-9'&.:\\- ]{1,60}")
          .findAll(withoutTags)
          .map { it.value.trim(' ', '-', ':', '|', '•', '.') }
          .firstOrNull { it.length >= 2 && !TvPreferencesRepository.isGenericPortalOrAppTitle(it) }

        if (!latinMatch.isNullOrBlank()) {
          return latinMatch.replace(Regex("\\s+"), " ").trim()
        }

        return withoutTags
          .replace(Regex("[|•]+"), " ")
          .replace(Regex("\\s+"), " ")
          .trim(' ', '-', ':', '|', '•')
      }

      val cleanTitle = rawCandidates
        .map { sanitizeTitleCandidate(it) }
        .firstOrNull { it.length >= 2 && !TvPreferencesRepository.isGenericPortalOrAppTitle(it) }
        ?: urlSlugFallback.takeIf { it.isNotBlank() && !TvPreferencesRepository.isGenericPortalOrAppTitle(it) }
        ?: rawCandidates.firstOrNull()
        ?: "Asser TV"

      val displayTitle: String
      val subtitleQuery: String
      if (isSeries && finalSeason != null && finalEpisode != null) {
        val tag = "S${finalSeason.toString().padStart(2, '0')}E${finalEpisode.toString().padStart(2, '0')}"
        displayTitle = "$cleanTitle $tag"
        subtitleQuery = "$cleanTitle $tag"
      } else {
        displayTitle = if (year.isNotBlank()) "$cleanTitle ($year)" else cleanTitle
        subtitleQuery = cleanTitle
      }

      return StandardizedMediaTitleInfo(
        cleanTitle = cleanTitle,
        year = year,
        isSeries = isSeries,
        seasonNumber = finalSeason,
        episodeNumber = finalEpisode,
        displayTitle = displayTitle,
        subtitleQuery = subtitleQuery
      )
    }

    private class Tls12CompatSocketFactory(
      private val delegate: SSLSocketFactory
    ) : SSLSocketFactory() {
      override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
      override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

      private fun enableModernTls(socket: Socket): Socket {
        if (socket is SSLSocket) {
          try {
            val supported = socket.supportedProtocols.orEmpty().toSet()
            val preferred = listOf("TLSv1.3", "TLSv1.2").filter { it in supported }
            if (preferred.isNotEmpty()) {
              socket.enabledProtocols = preferred.toTypedArray()
            }
          } catch (_: Throwable) {}
        }
        return socket
      }

      override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        enableModernTls(delegate.createSocket(s, host, port, autoClose))

      override fun createSocket(host: String, port: Int): Socket =
        enableModernTls(delegate.createSocket(host, port))

      override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        enableModernTls(delegate.createSocket(host, port, localHost, localPort))

      override fun createSocket(host: InetAddress, port: Int): Socket =
        enableModernTls(delegate.createSocket(host, port))

      override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        enableModernTls(delegate.createSocket(address, port, localAddress, localPort))
    }

    @Volatile
    var lastAkwamStatusMessage: String? = null

    @Volatile
    var lastAkwamSearchFetchFailed: Boolean = false

    fun resolveSearchPortals(
      mediaType: String? = null,
      preferArabicPortals: Boolean = false
    ): List<StreamingPortal> {
      // Single source of truth: PlaybackFailoverSession.CROSS_PORTAL_FAILOVER_ORDER (TopCinema -> EgyBest -> Akwam)
      return PlaybackFailoverSession.enabledSourceOrder()
    }

    fun isSyntheticFallbackResult(item: SearchResultItem): Boolean {
      val id = item.id.lowercase()
      return id.startsWith("tc_direct_") ||
        id.startsWith("ws_direct_") ||
        id.startsWith("lr_direct_") ||
        id.startsWith("ed_direct_") ||
        id.startsWith("flx_direct_") ||
        id.startsWith("ak_direct_") ||
        id.endsWith("_custom_direct")
    }

    /**
     * Installs a permissive TLS 1.2+ SSL socket factory on `HttpsURLConnection` so Media3 ExoPlayer
     * (`DefaultHttpDataSource`) and `OkHttpClient` never fail with `SSLHandshakeException`
     * on video streaming CDN edge servers or Android 7.1.2 (SDK 25) devices.
     */
    fun installPermissiveSslForStreaming() {
      if (sslInstalled) return
      try {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
        val compatFactory = Tls12CompatSocketFactory(sslContext.socketFactory)
        HttpsURLConnection.setDefaultSSLSocketFactory(compatFactory)
        HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        sslInstalled = true
      } catch (_: Exception) {
      }
    }

    fun buildSslTolerantHttpClient(): OkHttpClient {
      val builder = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectionSpecs(
          listOf(
            ConnectionSpec.MODERN_TLS,
            ConnectionSpec.COMPATIBLE_TLS,
            ConnectionSpec.CLEARTEXT
          )
        )
      return try {
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
        val compatFactory = Tls12CompatSocketFactory(sslContext.socketFactory)
        builder
          .sslSocketFactory(compatFactory, trustAllManager)
          .hostnameVerifier { _, _ -> true }
          .build()
      } catch (_: Exception) {
        builder.build()
      }
    }
  }
}
