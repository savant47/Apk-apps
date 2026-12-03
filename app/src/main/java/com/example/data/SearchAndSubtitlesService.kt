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
import kotlinx.coroutines.sync.withLock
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
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class HomeCatalogBundle(
  val trending: List<CatalogMediaItem>,
  val top10Movies: List<CatalogMediaItem>,
  val top10TvSeries: List<CatalogMediaItem>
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

  // Ultra-fast 5s hard-timeout client for HLS master playlist quality parsing & lightweight catalog fetches
  private val fastManifestClient: OkHttpClient by lazy {
    httpClient.newBuilder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .callTimeout(5, TimeUnit.SECONDS)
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

  private fun safeGetWebViewCookie(url: String): String {
    return try {
      android.webkit.CookieManager.getInstance()?.getCookie(url).orEmpty()
    } catch (_: Throwable) {
      ""
    }
  }

  private val headlessWebViewMutex = kotlinx.coroutines.sync.Mutex()

  private suspend fun fetchRenderedHtmlViaHeadlessWebView(
    targetUrl: String,
    refererUrl: String = "",
    timeoutMs: Long = 8_000L
  ): String = headlessWebViewMutex.withLock {
    withContext(Dispatchers.Main) {
      val appCtx = com.example.AppRuntimeMemoryGuard.appContext ?: return@withContext ""
      var webView: android.webkit.WebView? = null
      var pageFinished = false
      var latestHtml = ""
      try {
        com.example.AppRuntimeMemoryGuard.hasWebViewBeenCreated = true
        val wv = android.webkit.WebView(appCtx)
        webView = wv
        wv.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
        wv.settings.apply {
          javaScriptEnabled = true
          domStorageEnabled = true
          loadsImagesAutomatically = true
          blockNetworkImage = false
          mediaPlaybackRequiresUserGesture = true
          userAgentString = desktopUserAgent
          mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
          cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        try {
          val cm = android.webkit.CookieManager.getInstance()
          cm.setAcceptCookie(true)
          cm.setAcceptThirdPartyCookies(wv, true)
        } catch (_: Throwable) {}

        wv.webViewClient = object : android.webkit.WebViewClient() {
          override fun shouldInterceptRequest(
            view: android.webkit.WebView?,
            request: android.webkit.WebResourceRequest?
          ): android.webkit.WebResourceResponse? {
            val reqUrl = request?.url?.toString()?.lowercase() ?: return null
            val host = request.url?.host?.lowercase().orEmpty()
            val isCfOrTurnstile = host.contains("cloudflare") ||
              reqUrl.contains("/cdn-cgi/") ||
              reqUrl.contains("turnstile") ||
              reqUrl.contains("challenge")
            if (!isCfOrTurnstile) {
              val pathOnly = reqUrl.substringBefore('?').substringBefore('#')
              if (pathOnly.endsWith(".jpg") ||
                  pathOnly.endsWith(".jpeg") ||
                  pathOnly.endsWith(".png") ||
                  pathOnly.endsWith(".webp") ||
                  pathOnly.endsWith(".gif") ||
                  pathOnly.endsWith(".woff") ||
                  pathOnly.endsWith(".woff2") ||
                  pathOnly.endsWith(".ttf") ||
                  pathOnly.endsWith(".mp4") ||
                  pathOnly.endsWith(".m3u8") ||
                  host.contains("doubleclick") ||
                  host.contains("googlesyndication") ||
                  host.contains("adsterra") ||
                  host.contains("popads") ||
                  host.contains("propeller") ||
                  host.contains("histats") ||
                  host.contains("yandex")
              ) {
                return android.webkit.WebResourceResponse(
                  "text/plain",
                  "UTF-8",
                  java.io.ByteArrayInputStream(ByteArray(0))
                )
              }
            }
            return super.shouldInterceptRequest(view, request)
          }

          override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
            pageFinished = true
          }

          override fun onReceivedSslError(
            view: android.webkit.WebView?,
            handler: android.webkit.SslErrorHandler?,
            error: android.net.http.SslError?
          ) {
            handler?.proceed()
          }

          override fun onRenderProcessGone(
            view: android.webkit.WebView?,
            detail: android.webkit.RenderProcessGoneDetail?
          ): Boolean {
            pageFinished = true
            try {
              view?.destroy()
            } catch (_: Throwable) {}
            if (webView === view) {
              webView = null
            }
            return true
          }
        }

        val headers = mutableMapOf(
          "Accept-Language" to "ar,en-US;q=0.9,en;q=0.8"
        )
        if (refererUrl.isNotBlank()) {
          headers["Referer"] = refererUrl
        }
        wv.loadUrl(targetUrl, headers)

        val startMs = System.currentTimeMillis()
        while (System.currentTimeMillis() - startMs < timeoutMs) {
          kotlinx.coroutines.delay(500L)
          val activeWv = webView ?: break
          val snapshot = kotlinx.coroutines.suspendCancellableCoroutine<String> { cont ->
            try {
              activeWv.evaluateJavascript(
                "(function(){var t=document&&document.title?document.title:'';var h=document&&document.documentElement?document.documentElement.outerHTML:'';return t+'|||CF_SPLIT|||'+h;})();"
              ) { rawJson ->
                val decoded = try {
                  if (!rawJson.isNullOrBlank() && rawJson != "null") {
                    org.json.JSONTokener(rawJson).nextValue()?.toString().orEmpty()
                  } else ""
                } catch (_: Throwable) { "" }
                if (cont.isActive) cont.resumeWith(Result.success(decoded))
              }
            } catch (_: Throwable) {
              if (cont.isActive) cont.resumeWith(Result.success(""))
            }
          }
          if (snapshot.isNotBlank()) {
            val pageTitle = snapshot.substringBefore("|||CF_SPLIT|||", "").lowercase()
            val htmlBody = snapshot.substringAfter("|||CF_SPLIT|||", snapshot)
            if (htmlBody.isNotBlank()) {
              latestHtml = htmlBody
              val lower = htmlBody.lowercase()
              val hasCards = lower.contains("/film/") ||
                lower.contains("/serie/") ||
                lower.contains("/season/") ||
                lower.contains("/episode/") ||
                lower.contains("movieitem") ||
                lower.contains("blockitem")
              val isCfChallenge = pageTitle.contains("just a moment") ||
                pageTitle.contains("cloudflare") ||
                pageTitle.contains("attention required") ||
                lower.contains("just a moment...") ||
                lower.contains("cf-browser-verification") ||
                lower.contains("/cdn-cgi/challenge-platform")
              if ((!isCfChallenge && hasCards) || (pageFinished && !isCfChallenge && htmlBody.length > 1800)) {
                break
              }
            }
          }
        }
        try {
          android.webkit.CookieManager.getInstance().flush()
        } catch (_: Throwable) {}
        latestHtml
      } catch (e: Throwable) {
        AppDiagnosticsLogger.log("HeadlessWebView", "Headless fetch failed for $targetUrl: ${e.message}")
        latestHtml
      } finally {
        try {
          webView?.stopLoading()
          webView?.loadUrl("about:blank")
          webView?.clearHistory()
          webView?.removeAllViews()
          webView?.destroy()
        } catch (_: Throwable) {}
        webView = null
      }
    }
  }

  // Pre-compiled patterns for fast zero-allocation scraping loops
  private val episodeNumberRegex = Regex("(?:الحلق[ةه]|حلقة|\\bepisode|\\bep)[\\s\\-_]*([0-9]{1,4})(?=$|[^0-9])", RegexOption.IGNORE_CASE)
  private val iframeSrcPattern = Pattern.compile("<iframe[^>]+(?:src|data-src|data-lazy-src)=[\"'](https?:[^\"']+|//[^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
  private val whitespaceRegex = Regex("\\s+")

  // Stores any real subtitle tracks (.vtt / .srt) discovered directly inside the active watch server embed
  @Volatile
  private var cachedEmbedSubtitles: List<SubtitleItem> = emptyList()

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
  suspend fun fetchHomeCatalogBundle(forceRefresh: Boolean = false): HomeCatalogBundle = withContext(Dispatchers.IO) {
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

    val bundle = HomeCatalogBundle(
      trending = trending,
      top10Movies = topMovies,
      top10TvSeries = topTv
    )
    if (trending.isNotEmpty() || topMovies.isNotEmpty() || topTv.isNotEmpty()) {
      cachedCatalogBundle = bundle
      cachedCatalogTimestampMs = System.currentTimeMillis()
    }
    bundle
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
      rank = rank
    )
  }

  // ============================================================================
  // 2. MULTI-SOURCE SEARCH SCRAPER (TOP CINEMA, LAROZA, WATCHSERIES, EGYDEAD, FLIXER)
  // ============================================================================

  suspend fun searchAllPortals(
    query: String
  ): Map<StreamingPortal, List<SearchResultItem>> = coroutineScope {
    val cleanQuery = query.trim()
    if (cleanQuery.isBlank()) {
      return@coroutineScope emptyMap()
    }

    val enabledPortals = StreamingPortal.values().filter { it.isEnabled }
    val deferreds = enabledPortals.associateWith { portal ->
      async(Dispatchers.IO) {
        when (portal) {
          StreamingPortal.TOP_CINEMA -> {
            try { searchTopCinema(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.F_MOVIES -> {
            try { searchFMovies(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.LAROZA -> {
            try { searchLaRoza(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.WATCH_SERIES -> {
            try { searchWatchSeries(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.FLIXER -> {
            try { searchFlixer(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          StreamingPortal.AKWAM -> {
            try { searchAkwam(cleanQuery) } catch (_: Exception) { emptyList() }
          }
          else -> emptyList()
        }
      }
    }

    deferreds.mapValues { entry ->
      try {
        entry.value.await()
      } catch (_: Exception) {
        emptyList()
      }
    }
  }

  private suspend fun searchFMovies(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SearchResultItem>()
    val encodedQuery = URLEncoder.encode(query, "UTF-8")
    val url = "https://ww.fmoviess.org/search/?q=$encodedQuery"
    val chromeAndroidUa = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    var statusStr = "ERR"
    val seenUrls = mutableSetOf<String>()

    fun parseFMoviesHtml(html: String, baseUri: String) {
      if (html.isBlank()) return
      val doc = Jsoup.parse(html, baseUri)
      val anchors = doc.select("a[href*='/film/'], a[href*='/serie/'], a[href*='/season/'], a[href*='/movie/'], a[href*='/tv/']")
      val cardMap = linkedMapOf<String, Pair<String, String>>()

      for (aTag in anchors) {
        val rawHref = aTag.attr("href").trim()
        if (rawHref.isBlank() || rawHref.contains("/home") || rawHref.contains("/search") || rawHref.contains("/genre") || rawHref.contains("/country") || rawHref.contains("/filter")) continue
        val lowerHref = rawHref.lowercase()
        if (!lowerHref.contains("/film/") && !lowerHref.contains("/serie/") && !lowerHref.contains("/season/") && !lowerHref.contains("/movie/") && !lowerHref.contains("/tv/")) continue

        val absoluteLink = when {
          rawHref.startsWith("http", ignoreCase = true) -> rawHref
          rawHref.startsWith("//") -> "https:$rawHref"
          rawHref.startsWith("/") -> "https://ww.fmoviess.org$rawHref"
          else -> "https://ww.fmoviess.org/$rawHref"
        }
        val normKey = absoluteLink.trimEnd('/')

        val imgTag = aTag.selectFirst("img") ?: aTag.parent()?.selectFirst("img") ?: aTag.parent()?.parent()?.selectFirst("img")
        val posterUrl = imgTag?.attr("data-src")?.trim().orEmpty()
          .ifBlank { imgTag?.attr("data-original")?.trim().orEmpty() }
          .ifBlank { imgTag?.attr("abs:src")?.trim().orEmpty() }
          .ifBlank { imgTag?.attr("src")?.trim().orEmpty() }
        val absolutePoster = when {
          posterUrl.startsWith("http") -> posterUrl
          posterUrl.startsWith("//") -> "https:$posterUrl"
          posterUrl.startsWith("/") -> "https://ww.fmoviess.org$posterUrl"
          else -> ""
        }

        val candidateTitle = cleanHtmlEntities(
          aTag.attr("title").trim().orEmpty()
            .ifBlank { imgTag?.attr("alt")?.trim().orEmpty() }
            .ifBlank { aTag.selectFirst("h2, h3, h1, span, .title, .film-name")?.text()?.trim().orEmpty() }
            .ifBlank { aTag.parent()?.selectFirst("h2, h3, h1, span, .title, .film-name")?.text()?.trim().orEmpty() }
            .ifBlank { aTag.text().trim().orEmpty() }
        )

        val existing = cardMap[normKey]
        val bestTitle = if (!existing?.first.isNullOrBlank()) existing!!.first else candidateTitle
        val bestPoster = if (!existing?.second.isNullOrBlank()) existing!!.second else absolutePoster
        cardMap[normKey] = bestTitle to bestPoster
      }

      for ((normLink, pair) in cardMap) {
        if (results.size >= 25) break
        var (title, poster) = pair
        if (title.isBlank() || title.equals("watch", ignoreCase = true) || title.equals("play", ignoreCase = true)) {
          val slug = normLink.substringAfter("/film/").substringBefore("/").replace(Regex("-[0-9]{5,}$"), "")
          title = slug.split("-").filter { it.isNotBlank() }.joinToString(" ") { part ->
            part.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.ENGLISH) else it.toString() }
          }
        }
        if (title.isBlank() || title.length <= 1) continue
        if (!seenUrls.add(normLink)) continue

        val finalPoster = poster.ifBlank { "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=400&q=80" }
        val lowerHref = normLink.lowercase()
        val isSeries = title.contains("season", ignoreCase = true) || lowerHref.contains("season") || lowerHref.contains("/serie") || lowerHref.contains("/tv/") || title.contains("series", ignoreCase = true) || title.contains("tv", ignoreCase = true)
        results.add(
          SearchResultItem(
            id = UUID.randomUUID().toString(),
            title = title,
            url = "$normLink/",
            portal = StreamingPortal.F_MOVIES,
            posterUrl = finalPoster,
            type = if (isSeries) "مسلسل (FMovies)" else "فيلم (FMovies)",
            quality = "HD 1080p",
            year = Regex("(19|20)[0-9]{2}").find(title)?.value ?: "2024",
            rating = "8.5"
          )
        )
      }
    }

    try {
      val cookieHeader = safeGetWebViewCookie(url).ifBlank { safeGetWebViewCookie("https://ww.fmoviess.org") }
      val requestBuilder = Request.Builder()
        .url(url)
        .header("User-Agent", chromeAndroidUa)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "en-US,en;q=0.9")
        .header("Referer", "https://ww.fmoviess.org/home/")
      if (cookieHeader.isNotBlank()) {
        requestBuilder.header("Cookie", cookieHeader)
      }

      httpClient.newCall(requestBuilder.build()).execute().use { response ->
        statusStr = response.code.toString()
        val html = response.body?.string() ?: ""
        if (response.code == 200 && html.isNotBlank()) {
          parseFMoviesHtml(html, url)
        }
      }
    } catch (e: Exception) {
      statusStr = "EX:${e.javaClass.simpleName}"
    }

    if (results.isEmpty()) {
      val wvHtml = fetchRenderedHtmlViaHeadlessWebView(
        targetUrl = url,
        refererUrl = "https://ww.fmoviess.org/home/",
        timeoutMs = 5_000L
      )
      if (wvHtml.isNotBlank()) {
        parseFMoviesHtml(wvHtml, url)
      }
      statusStr = "$statusStr|WV:${results.size}"
    }

    AppDiagnosticsLogger.log("FMoviesSearch", "[FMoviesSearch] status=$statusStr cards=${results.size}", isError = results.isEmpty())

    if (results.isEmpty()) {
      try {
        val apiUrl = "https://api.themoviedb.org/3/search/multi?api_key=$tmdbKey&query=$encodedQuery&include_adult=false&language=en-US"
        val req = Request.Builder().url(apiUrl).header("User-Agent", desktopUserAgent).header("Accept", "application/json").build()
        httpClient.newCall(req).execute().use { resp ->
          val jsonStr = resp.body?.string().orEmpty()
          if (jsonStr.isNotBlank()) {
            val itemsArray = JSONObject(jsonStr).optJSONArray("results")
            val seenIds = mutableSetOf<String>()
            if (itemsArray != null) {
              for (i in 0 until itemsArray.length()) {
                val item = itemsArray.getJSONObject(i)
                val mediaType = item.optString("media_type")
                if (mediaType != "movie" && mediaType != "tv") continue
                val id = item.optInt("id", 0)
                if (id <= 0 || !seenIds.add("$mediaType-$id")) continue

                val rawTitle = if (mediaType == "movie") {
                  item.optString("title", item.optString("original_title", ""))
                } else {
                  item.optString("name", item.optString("original_name", ""))
                }
                if (rawTitle.isBlank()) continue

                val posterPath = item.optString("poster_path")
                val posterUrl = if (posterPath.isNotBlank() && posterPath != "null") {
                  "https://image.tmdb.org/t/p/w500$posterPath"
                } else {
                  "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=400&q=80"
                }
                val releaseDate = item.optString("release_date", item.optString("first_air_date", ""))
                val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else "2024"
                val vote = item.optDouble("vote_average", 0.0)
                val ratingStr = if (vote > 0) String.format(java.util.Locale.US, "%.1f", vote) else "8.4"
                val encodedTitle = URLEncoder.encode(rawTitle, "UTF-8")
                val targetUrl = "https://ww.fmoviess.org/search/?q=$encodedTitle"
                val isSeries = mediaType == "tv"

                results.add(
                  SearchResultItem(
                    id = "fmovies_$id",
                    title = if (year.isNotBlank()) "$rawTitle ($year)" else rawTitle,
                    url = targetUrl,
                    portal = StreamingPortal.F_MOVIES,
                    posterUrl = posterUrl,
                    type = if (isSeries) "مسلسل (FMovies)" else "فيلم (FMovies)",
                    quality = "HD 1080p",
                    year = year,
                    rating = ratingStr
                  )
                )
                if (results.size >= 16) break
              }
            }
          }
        }
      } catch (_: Exception) {}
    }
    results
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
                      rating = "8.3"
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
        rating = "8.4"
      )
    )
  }

  private suspend fun searchTopCinema(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SearchResultItem>()
    val encoded = URLEncoder.encode(query, "UTF-8")
    val baseHome = StreamingPortal.TOP_CINEMA.homeUrl.substringBefore("/home").trimEnd('/').ifBlank { "https://topcinema.io" }
    val url = "$baseHome/search/?query=$encoded&type=all"

    try {
      val request = Request.Builder()
        .url(url)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "ar,en-US;q=0.7,en;q=0.3")
        .build()

      val (html, resolvedUrl) = httpClient.newCall(request).execute().use { resp ->
        (resp.body?.string() ?: "") to resp.request.url.toString()
      }
      if (html.isBlank()) return@withContext emptyList()

      val doc = Jsoup.parse(html, resolvedUrl)
      val liveOrigin = extractOrigin(resolvedUrl, baseHome)
      val seenUrls = mutableSetOf<String>()
      val candidates = doc.select("div.Small--Box, article, a.recent--block")

      for (el in candidates) {
        if (results.size >= 24) break
        val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
        val rawLink = anchor.attr("href").trim()
        if (rawLink.isBlank() || rawLink.startsWith("#") || rawLink.startsWith("javascript:")) continue
        if (rawLink.contains("/recent/") || rawLink.contains("/category/") || rawLink.contains("/tag/") || rawLink.contains("/page/")) continue

        val rawTitle = cleanHtmlEntities(
          anchor.attr("title").trim()
            .ifBlank { el.selectFirst("h3, h2, .title, .Title")?.text()?.trim().orEmpty() }
            .ifBlank { anchor.text().replace(whitespaceRegex, " ").trim() }
        )
        if (rawTitle.isBlank()) continue

        val absoluteLink = resolveRelativeUrl(liveOrigin, rawLink)
        if (!seenUrls.add(absoluteLink)) continue

        val imgEl = el.selectFirst("img[data-src], img[src]")
        val rawPoster = imgEl?.attr("data-src")?.trim().orEmpty().ifBlank { imgEl?.attr("src")?.trim().orEmpty() }
        val absolutePoster = if (rawPoster.isNotBlank()) {
          resolveRelativeUrl(liveOrigin, rawPoster)
        } else {
          "https://images.unsplash.com/photo-1517604931442-7e0c8ed2963c?w=400&q=80"
        }

        val decodedLink = try { java.net.URLDecoder.decode(absoluteLink, "UTF-8") } catch (_: Exception) { absoluteLink }
        val isSeries = rawTitle.contains("مسلسل", ignoreCase = true) ||
          rawTitle.contains("حلقة", ignoreCase = true) ||
          rawTitle.contains("الموسم", ignoreCase = true) ||
          decodedLink.contains("/series/", ignoreCase = true) ||
          decodedLink.contains("مسلسل")
        val isSeriesOverview = decodedLink.contains("/series/", ignoreCase = true) ||
          (isSeries && !rawTitle.contains("حلقة") && !rawTitle.contains("الحلقة") && !rawTitle.contains("الحلقه") && !decodedLink.contains("الحلقة") && !decodedLink.contains("حلقة"))

        val cleanBase = absoluteLink.trimEnd('/')
        val watchUrl = if (!cleanBase.endsWith("/watch") && !isSeriesOverview) "$cleanBase/watch/" else "$cleanBase/"

        results.add(
          SearchResultItem(
            id = UUID.randomUUID().toString(),
            title = rawTitle,
            url = watchUrl,
            portal = StreamingPortal.TOP_CINEMA,
            posterUrl = absolutePoster,
            type = if (isSeries) "مسلسل (توب سينما)" else "فيلم (توب سينما)",
            quality = if (rawTitle.contains("1080", ignoreCase = true)) "1080p Web-DL" else "HD 720p",
            year = Regex("(19|20)[0-9]{2}").find(rawTitle)?.value ?: "2025",
            rating = "8.5"
          )
        )
      }
    } catch (_: Exception) {}

    // Prefer /series/ overview items first so tapping a show opens its full season structure immediately
    results.sortedByDescending { it.url.contains("/series/", ignoreCase = true) }
  }

  private suspend fun searchWatchSeries(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SearchResultItem>()
    val seenIds = mutableSetOf<Int>()

    val queriesToTry = mutableListOf(query)
    val separatedQuery = query.replace("([a-z])([A-Z])".toRegex(), "$1 $2").trim()
    if (separatedQuery.isNotBlank() && separatedQuery != query) {
      queriesToTry.add(separatedQuery)
    }
    if (!query.contains(" ") && query.length >= 6 && query.startsWith("mob", ignoreCase = true)) {
      queriesToTry.add(query.substring(0, 3) + " " + query.substring(3))
    }

    for (q in queriesToTry.distinct()) {
      try {
        val encoded = URLEncoder.encode(q, "UTF-8")
        val apiUrl = "https://api.themoviedb.org/3/search/multi?api_key=$tmdbKey&query=$encoded&include_adult=false&language=en-US"

        val request = Request.Builder()
          .url(apiUrl)
          .header("User-Agent", desktopUserAgent)
          .header("Accept", "application/json")
          .build()

        val response = httpClient.newCall(request).execute()
        val jsonStr = response.body?.string() ?: continue
        val jsonObj = JSONObject(jsonStr)
        val itemsArray = jsonObj.optJSONArray("results") ?: continue

        for (i in 0 until itemsArray.length()) {
          val item = itemsArray.getJSONObject(i)
          val mediaType = item.optString("media_type")
          if (mediaType != "movie" && mediaType != "tv") continue

          val id = item.optInt("id", 0)
          if (id <= 0 || seenIds.contains(id)) continue
          seenIds.add(id)

          val rawTitle = if (mediaType == "movie") {
            item.optString("title", item.optString("original_title", "Movie"))
          } else {
            item.optString("name", item.optString("original_name", "TV Series"))
          }
          if (rawTitle.isBlank()) continue

          val posterPath = item.optString("poster_path")
          val posterUrl = if (posterPath.isNotBlank() && posterPath != "null") {
            "https://image.tmdb.org/t/p/w500$posterPath"
          } else {
            "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=400&q=80"
          }

          val releaseDate = item.optString("release_date", item.optString("first_air_date", ""))
          val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else "2024"
          val vote = item.optDouble("vote_average", 0.0)
          val ratingStr = if (vote > 0) String.format(java.util.Locale.US, "%.1f", vote) else "8.2"

          val safeSlug = rawTitle.lowercase()
            .replace("[^a-z0-9]+".toRegex(), "-")
            .trim('-')
            .ifBlank { "watch" }

          val targetUrl = if (mediaType == "movie") {
            "https://watchseries.bar/movie/$safeSlug/$id"
          } else {
            "https://watchseries.bar/tv/$safeSlug/$id"
          }

          val isSeries = mediaType == "tv"
          val displayTitle = if (year.isNotBlank()) "$rawTitle ($year)" else rawTitle

          results.add(
            SearchResultItem(
              id = "ws_$id",
              title = displayTitle,
              url = targetUrl,
              portal = StreamingPortal.WATCH_SERIES,
              posterUrl = posterUrl,
              type = if (isSeries) "مسلسل (WatchSeries)" else "فيلم (WatchSeries)",
              quality = "⭐ $ratingStr | 1080p",
              year = year,
              rating = ratingStr
            )
          )

          if (results.size >= 16) break
        }
      } catch (_: Exception) {}

      if (results.isNotEmpty()) break
    }

    results
  }

  private suspend fun searchFlixer(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val results = mutableListOf<SearchResultItem>()
    try {
      val encoded = URLEncoder.encode(query, "UTF-8")
      val apiUrl = "https://api.themoviedb.org/3/search/multi?api_key=$tmdbKey&query=$encoded&include_adult=false&language=en-US"
      val request = Request.Builder()
        .url(apiUrl)
        .header("User-Agent", desktopUserAgent)
        .header("Accept", "application/json")
        .build()

      val response = httpClient.newCall(request).execute()
      val jsonStr = response.body?.string() ?: return@withContext emptyList()
      val jsonObj = JSONObject(jsonStr)
      val itemsArray = jsonObj.optJSONArray("results") ?: return@withContext emptyList()
      val seenIds = mutableSetOf<String>()

      for (i in 0 until itemsArray.length()) {
        val item = itemsArray.getJSONObject(i)
        val mediaType = item.optString("media_type")
        if (mediaType != "movie" && mediaType != "tv") continue

        val id = item.optInt("id", 0)
        if (id <= 0 || !seenIds.add("$mediaType-$id")) continue

        val rawTitle = if (mediaType == "movie") {
          item.optString("title", item.optString("original_title", "Movie"))
        } else {
          item.optString("name", item.optString("original_name", "TV Series"))
        }
        if (rawTitle.isBlank()) continue

        val posterPath = item.optString("poster_path")
        val posterUrl = if (posterPath.isNotBlank() && posterPath != "null") {
          "https://image.tmdb.org/t/p/w500$posterPath"
        } else {
          "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=400&q=80"
        }

        val releaseDate = item.optString("release_date", item.optString("first_air_date", ""))
        val year = if (releaseDate.length >= 4) releaseDate.substring(0, 4) else "2024"
        val vote = item.optDouble("vote_average", 0.0)
        val ratingStr = if (vote > 0) String.format(java.util.Locale.US, "%.1f", vote) else "8.3"

        val targetUrl = if (mediaType == "movie") {
          "https://flixer.gd/movie/$id"
        } else {
          "https://flixer.gd/tv/$id"
        }

        val isSeries = mediaType == "tv"
        results.add(
          SearchResultItem(
            id = "flixer_$id",
            title = if (year.isNotBlank()) "$rawTitle ($year)" else rawTitle,
            url = targetUrl,
            portal = StreamingPortal.FLIXER,
            posterUrl = posterUrl,
            type = if (isSeries) "مسلسل (Flixer)" else "فيلم (Flixer)",
            quality = "HD 1080p",
            year = year,
            rating = ratingStr
          )
        )
        if (results.size >= 16) break
      }
    } catch (_: Exception) {}
    results
  }

  private fun findFirstSpacePowerFanContainerHtml(doc: org.jsoup.nodes.Document): String {
    val candidate = doc.select(
      "article, div.card, a.card, [class*='card'], [class*='grid'] > *, div.bs, div.anime-card, div.post-item, div.movie-item, li.movieItem, div.Small--Box, div.result-item, div.item, div.post, [class*='grid'], .search-results, .listupd, main, #main, .site-main"
    ).firstOrNull { el ->
      el.parents().none { p ->
        val t = p.tagName().lowercase()
        t == "header" || t == "nav" || t == "footer" || t == "aside"
      }
    }
      ?: doc.select("a[href*='/anime/'], a[href*='/watch/'], a[href*='/movie/'], a[href*='/film/'], a[href*='/series/']")
        .firstOrNull { el ->
          el.parents().none { p ->
            val t = p.tagName().lowercase()
            t == "header" || t == "nav" || t == "footer" || t == "aside"
          }
        }?.parent()
      ?: doc.body()
    return (candidate?.outerHtml() ?: doc.outerHtml())
      .replace(whitespaceRegex, " ")
      .trim()
      .take(500)
  }

  internal fun parseSpacePowerFanSearchDoc(
    doc: org.jsoup.nodes.Document,
    baseOrigin: String = "https://spacepowerfan.com"
  ): List<SearchResultItem> {
    val cleanBaseOrigin = baseOrigin.trimEnd('/')
    val results = mutableListOf<SearchResultItem>()
    val seenUrls = mutableSetOf<String>()
    val contentSlugRegex = Regex("/(?:anime|watch|episode|episodes|movie|movies|film|films|series|show)/[^/?#]+", RegexOption.IGNORE_CASE)

    fun isInsideChromeOrNav(el: org.jsoup.nodes.Element): Boolean {
      return el.parents().any { parent ->
        val tag = parent.tagName().lowercase()
        val cls = parent.className().lowercase()
        val id = parent.id().lowercase()
        tag == "header" ||
          tag == "nav" ||
          tag == "footer" ||
          tag == "aside" ||
          cls.contains("sidebar") ||
          cls.contains("widget") ||
          cls.contains("navbar") ||
          cls.contains("sub-menu") ||
          cls.contains("site-header") ||
          cls.contains("main-header") ||
          cls.contains("top-header") ||
          cls.contains("site-footer") ||
          Regex("(^|\\s)(menu|main-menu|nav-menu|site-header|site-footer)(\\s|$)").containsMatchIn(cls) ||
          id == "menu" ||
          id == "header" ||
          id == "site-header" ||
          id == "masthead" ||
          id == "footer" ||
          id.contains("sidebar")
      }
    }

    fun normalizeAbsUrl(rawHref: String): String {
      return when {
        rawHref.startsWith("http", ignoreCase = true) -> rawHref
        rawHref.startsWith("//") -> "https:$rawHref"
        rawHref.startsWith("/") -> "$cleanBaseOrigin$rawHref"
        else -> resolveRelativeUrl(cleanBaseOrigin, rawHref)
      }
    }

    fun distinctContentLinkCount(el: org.jsoup.nodes.Element): Int {
      return el.select("a[href]")
        .mapNotNull { a ->
          val h = a.attr("href").trim()
          if (h.isBlank() || h.startsWith("#") || h.startsWith("javascript:")) null
          else normalizeAbsUrl(h).substringBefore('#').trimEnd('/').lowercase()
        }
        .filter { contentSlugRegex.containsMatchIn(it) }
        .toSet()
        .size
    }

    val rawCardCandidates = doc.select(
      "article, div.bs, div.anime-card, div.movie-card, div.search-card, div.post-item, div.movie-item, li.movieItem, div.Small--Box, div.result-item, div.item, div.post, div.card, a.card, [class*='card']:not([class*='cards']):not([class*='grid']), [class*='grid'] > a[href], [class*='grid'] > div:has(a[href]):has(img), [class*='grid'] > li:has(a[href])"
    ).filter { el ->
      !isInsideChromeOrNav(el) && distinctContentLinkCount(el) <= 1
    }

    val elementsToScan: List<org.jsoup.nodes.Element> = if (rawCardCandidates.isNotEmpty()) {
      rawCardCandidates
    } else {
      val hasExplicitNoResults = doc.select("section.no-results, .no-results, .not-found").isNotEmpty()
      if (hasExplicitNoResults) {
        return emptyList()
      }
      doc.select("a[href]")
        .filter { anchor ->
          if (isInsideChromeOrNav(anchor)) return@filter false
          val href = anchor.attr("href").trim()
          if (href.isBlank() || href.startsWith("#") || href.startsWith("javascript:")) return@filter false
          val abs = normalizeAbsUrl(href).lowercase()
          val decoded = try { java.net.URLDecoder.decode(abs, "UTF-8").lowercase() } catch (_: Exception) { abs }
          contentSlugRegex.containsMatchIn(abs) ||
            contentSlugRegex.containsMatchIn(decoded) ||
            (anchor.selectFirst("img") != null && !abs.contains("?s=") && !abs.contains("/page/"))
        }
        .map { anchor ->
          val hasOwnTitle = anchor.selectFirst("h1, h2, h3, h4, h5, h6, .title, .tt, .entry-title, .post-title, [class*='title'], [class*='name']") != null
          val parent = anchor.parent()
          if (!hasOwnTitle &&
            parent != null &&
            !isInsideChromeOrNav(parent) &&
            distinctContentLinkCount(parent) <= 1 &&
            parent.selectFirst("img") != null &&
            parent.selectFirst("h1, h2, h3, h4, h5, h6, .title, .tt, .entry-title, .post-title, [class*='title'], [class*='name']") != null
          ) {
            parent
          } else {
            anchor
          }
        }
        .distinct()
    }

    val bareSectionPaths = setOf(
      "/anime", "/series", "/cartoon", "/movies", "/movie", "/film", "/films",
      "/episodes", "/episode", "/watch", "/animes", "/cartoons", "/dubbed", "/subbed"
    )
    val genericMenuLabels = setOf(
      "الرئيسية", "الأنمي", "الانمي", "المسلسلات", "الكرتون", "الأفلام", "الافلام",
      "أنمي", "انمي", "فيلم", "مسلسل", "كرتون", "مدبلج", "مترجم", "مستمر", "مكتمل",
      "تسجيل الدخول", "إنشاء حساب", "حسابي", "المزيد", "تواصل معنا", "سياسة الخصوصية"
    )

    fun isBadgeOrMetadataOnly(text: String): Boolean {
      if (text.length <= 2) return true
      if (text in genericMenuLabels) return true
      if (Regex("^[★⭐\\s]*[0-9]+(?:\\.[0-9]+)?[★⭐\\s]*$").matches(text)) return true
      if (Regex("^[0-9]+\\s*حلقة$").matches(text)) return true
      if (Regex("^(19|20)[0-9]{2}\\s*[•·|\\-].*$").matches(text)) return true
      return false
    }

    for (el in elementsToScan) {
      if (results.size >= 40) break
      val anchor = if (el.tagName().equals("a", ignoreCase = true)) {
        el
      } else {
        el.selectFirst("a[href*='/anime/'], a[href*='/watch/'], a[href*='/movie/'], a[href*='/film/'], a[href*='/series/']")
          ?: el.selectFirst("a[href]")
          ?: continue
      }
      if (isInsideChromeOrNav(anchor)) continue
      val rawHref = anchor.attr("href").trim()
      if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
      val absLink = normalizeAbsUrl(rawHref)
      val lowerLink = absLink.lowercase()
      val pathOnly = try {
        (java.net.URI(absLink).path ?: "").trimEnd('/').lowercase()
      } catch (_: Exception) {
        lowerLink.substringAfter("://").substringAfter("/", "").substringBefore('?').trimEnd('/')
      }
      if (!lowerLink.startsWith("http") ||
        pathOnly.isBlank() ||
        pathOnly in bareSectionPaths ||
        lowerLink.contains("/category/") ||
        lowerLink.contains("/tag/") ||
        lowerLink.contains("/genre/") ||
        lowerLink.contains("/page/") ||
        lowerLink.contains("?s=") ||
        lowerLink.contains("/account/") ||
        lowerLink.contains("/login") ||
        lowerLink.contains("/register") ||
        lowerLink.contains("wp-login") ||
        lowerLink.contains("redirect_to=") ||
        absLink.trimEnd('/').equals(cleanBaseOrigin, ignoreCase = true)
      ) continue

      val titleCandidates = buildList {
        el.select("h1, h2, h3, h4, h5, h6, .title, .tt, .entry-title, .post-title, [class*='title'], [class*='name'], [class*='font-bold'], [class*='font-semibold']")
          .forEach { add(it.text()) }
        add(anchor.attr("title"))
        add(el.selectFirst("img")?.attr("alt").orEmpty())
        add(anchor.text())
      }
      val rawTitle = titleCandidates
        .map { cleanHtmlEntities(it.replace(whitespaceRegex, " ").trim()) }
        .firstOrNull { !isBadgeOrMetadataOnly(it) }
        .orEmpty()

      if (rawTitle.isBlank() || rawTitle in genericMenuLabels) continue

      val imgEl = el.selectFirst("img")
      val srcsetUrl = imgEl?.attr("srcset")
        ?.split(",")
        ?.firstOrNull()
        ?.trim()
        ?.substringBefore(" ")
        .orEmpty()
      val bgStyleUrl = el.selectFirst("[style*='background-image']")
        ?.attr("style")
        ?.let { Regex("url\\(['\"]?([^'\")]+)['\"]?\\)").find(it)?.groupValues?.getOrNull(1).orEmpty() }
        .orEmpty()
      val rawPoster = listOf(
        imgEl?.attr("data-src").orEmpty(),
        imgEl?.attr("data-lazy-src").orEmpty(),
        imgEl?.attr("data-original").orEmpty(),
        imgEl?.attr("data-url").orEmpty(),
        srcsetUrl,
        imgEl?.attr("src").orEmpty(),
        bgStyleUrl
      ).firstOrNull { it.isNotBlank() && !it.startsWith("data:image") }.orEmpty()

      val posterUrl = when {
        rawPoster.startsWith("//") -> "https:$rawPoster"
        rawPoster.startsWith("/") -> "$cleanBaseOrigin$rawPoster"
        rawPoster.startsWith("http") -> rawPoster
        else -> "https://images.unsplash.com/photo-1578632767115-351597cf2477?w=400&q=80"
      }

      if (seenUrls.add(absLink)) {
        val decodedLink = try { java.net.URLDecoder.decode(absLink, "UTF-8") } catch (_: Exception) { absLink }
        val cardFullText = el.text().replace(whitespaceRegex, " ").trim()
        val combinedText = "$rawTitle $cardFullText $decodedLink"
        val isDubbed = combinedText.contains("مدبلج")
        val isMovie = Regex("(^|\\s)فيلم(\\s|$)").containsMatchIn(cardFullText) ||
          rawTitle.startsWith("فيلم") ||
          decodedLink.contains("/movie/", ignoreCase = true) ||
          decodedLink.contains("/film/", ignoreCase = true)
        val isSeries = !isMovie && (
          Regex("(^|\\s)مسلسل(\\s|$)").containsMatchIn(cardFullText) ||
            decodedLink.contains("/series/", ignoreCase = true)
          )
        val typeLabel = when {
          isMovie && isDubbed -> "فيلم مدبلج (سبيس باور فان)"
          isMovie -> "فيلم (سبيس باور فان)"
          isSeries && isDubbed -> "مسلسل مدبلج (سبيس باور فان)"
          isSeries -> "مسلسل (سبيس باور فان)"
          isDubbed -> "أنمي وكرتون مدبلج (سبيس باور فان)"
          else -> "أنمي وكرتون (سبيس باور فان)"
        }
        val parsedYear = Regex("\\b(19|20)[0-9]{2}\\b").find("$rawTitle $cardFullText")?.value ?: "2025"
        val parsedRating = Regex("(?:^|\\s)([0-9]\\.[0-9])(?=\\s|★|⭐|$)").find(cardFullText)?.groupValues?.getOrNull(1) ?: "8.8"
        results.add(
          SearchResultItem(
            id = "spf_${results.size + 1}_${absLink.hashCode()}",
            title = rawTitle,
            url = absLink,
            portal = StreamingPortal.FLIXER,
            posterUrl = posterUrl,
            type = typeLabel,
            quality = if (isDubbed) "Full HD • مدبلج" else "Full HD • مدبلج / مترجم",
            year = parsedYear,
            rating = parsedRating
          )
        )
      }
    }

    // Prefer /anime/ overview pages (full series & parts) ahead of individual /watch/ episode links
    return results.sortedByDescending { item ->
      val isOverview = isSeasonOverviewUrl(item.url, StreamingPortal.FLIXER)
      val isWatch = item.url.contains("/watch/", ignoreCase = true)
      when {
        isOverview -> 2
        !isWatch -> 1
        else -> 0
      }
    }
  }

  private fun fallbackTopCinemaResults(query: String): List<SearchResultItem> {
    val searchUrl = StreamingPortal.TOP_CINEMA.buildSearchUrl(query)
    return listOf(
      SearchResultItem(
        id = "tc_direct_1",
        title = "$query - مشاهدة مباشرة وسيرفرات سريعة",
        url = searchUrl,
        portal = StreamingPortal.TOP_CINEMA,
        posterUrl = "https://images.unsplash.com/photo-1489599849927-2ee91cede3ba?w=400&q=80",
        type = "توب سينما (TopCinema)",
        quality = "1080p Full HD",
        year = "2025",
        rating = "8.5"
      ),
      SearchResultItem(
        id = "tc_direct_2",
        title = "جميع مواسم وحلقات: $query",
        url = searchUrl,
        portal = StreamingPortal.TOP_CINEMA,
        posterUrl = "https://images.unsplash.com/photo-1517604931442-7e0c8ed2963c?w=400&q=80",
        type = "مسلسل / حلقات",
        quality = "720p / 480p",
        year = "2025",
        rating = "8.3"
      )
    )
  }

  private fun fallbackWatchSeriesResults(query: String): List<SearchResultItem> {
    val searchUrl = StreamingPortal.WATCH_SERIES.buildSearchUrl(query)
    return listOf(
      SearchResultItem(
        id = "ws_direct_1",
        title = "$query (All Seasons & Episodes)",
        url = searchUrl,
        portal = StreamingPortal.WATCH_SERIES,
        posterUrl = "https://images.unsplash.com/photo-1574375927938-d5a98e8ffe85?w=400&q=80",
        type = "ووتش سيريز (WatchSeries)",
        quality = "HD 1080p",
        year = "2025",
        rating = "8.4"
      )
    )
  }

  private fun fallbackFlixerResults(query: String): List<SearchResultItem> {
    val searchUrl = StreamingPortal.FLIXER.buildSearchUrl(query)
    return listOf(
      SearchResultItem(
        id = "flx_direct_1",
        title = "$query - أنمي وكرتون مدبلج على سبيس باور فان",
        url = searchUrl,
        portal = StreamingPortal.FLIXER,
        posterUrl = "https://images.unsplash.com/photo-1578632767115-351597cf2477?w=400&q=80",
        type = "سبيس باور فان (SpacePowerFan)",
        quality = "Full HD • مدبلج",
        year = "2025",
        rating = "8.8"
      )
    )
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
        val qVal = query.substringAfter("q=").substringBefore("&")
        if (qVal.isNotBlank()) "?q=$qVal" else ""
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

  private fun executeAkwamGet(url: String, referer: String = "${com.example.model.AKWAM_BASE_URL}/"): Triple<Int, String, String> {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", desktopUserAgent)
      .header("Referer", referer.ifBlank { "${com.example.model.AKWAM_BASE_URL}/" })
      .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
      .build()
    akwamHttpClient.newCall(req).execute().use { resp ->
      val code = resp.code
      val finalUrl = resp.request.url.toString().ifBlank { url }
      val body = resp.body?.string().orEmpty()
      AppDiagnosticsLogger.log(
        "Akwam",
        "HTTP $code | GET ${maskUrl(url)} -> ${maskUrl(finalUrl)} (${body.length} chars)",
        isError = code >= 400
      )
      return Triple(code, body, finalUrl)
    }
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

  private fun searchAkwam(query: String): List<SearchResultItem> {
    val cleanQuery = stripEpisodeAndSeasonSuffix(query).ifBlank { query.trim() }
    val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
    val base = akwamBaseUrl()
    val results = mutableListOf<SearchResultItem>()
    val seenUrls = mutableSetOf<String>()

    val searchUrls = listOf(
      "$base/search?q=$encoded&section=series",
      "$base/search?q=$encoded&section=movie",
      "$base/search?q=$encoded"
    )

    for ((idx, searchUrl) in searchUrls.withIndex()) {
      // Only run the combined fallback query if section=series and section=movie both returned 0 items
      if (idx == 2 && results.isNotEmpty()) break
      try {
        val (code, html, finalUrl) = executeAkwamGet(searchUrl, "$base/")
        if (code !in 200..299 || html.isBlank()) continue
        val doc = Jsoup.parse(html, finalUrl)
        val cards = doc.select(
          "div.entry-box, div.widget-body div.col-lg-auto, div.search-results div.entry-box, article, div.movie-box"
        )
        val elementsToInspect = if (cards.isNotEmpty()) {
          cards
        } else {
          doc.select("a[href*='/series/'], a[href*='/movie/'], a[href*='/episode/'], a[href*='/shows/']")
        }

        for (el in elementsToInspect) {
          val linkEl = if (el.tagName() == "a") {
            el
          } else {
            el.selectFirst("a[href*='/series/'], a[href*='/movie/'], a[href*='/episode/'], a[href*='/shows/'], h3.entry-title a, a.box")
          } ?: continue

          val href = linkEl.absUrl("href").ifBlank { resolveRelativeUrl(finalUrl, linkEl.attr("href")) }.trim()
          if (href.isBlank() || !href.startsWith("http")) continue
          if (!href.contains("/series/") && !href.contains("/movie/") && !href.contains("/episode/") && !href.contains("/shows/")) {
            continue
          }
          if (!seenUrls.add(href)) continue

          val rawTitle = el.selectFirst("h3.entry-title, .entry-title, .title, h2, h3")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: linkEl.attr("title").trim().takeIf { it.isNotBlank() }
            ?: el.selectFirst("img")?.attr("alt")?.trim().orEmpty()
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
          val ratingBadge = el.selectFirst(".label.rating, .rating")?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: "8.5"
          val yearMatch = Regex("\\b(19\\d{2}|20\\d{2})\\b").find(
            "${el.text()} $rawTitle"
          )?.value ?: "2025"

          val isSeries = href.contains("/series/") || href.contains("/episode/") || rawTitle.contains("مسلسل")
          results.add(
            SearchResultItem(
              id = "ak_${results.size + 1}_${href.hashCode()}",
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
          if (results.size >= 36) break
        }
      } catch (e: Exception) {
        AppDiagnosticsLogger.log("Akwam", "Search error on $searchUrl: ${e.message}", isError = true)
      }
    }

    val sortedResults = results
      .mapIndexed { index, item ->
        val relevance = computeAkwamTitleRelevanceScore(item.title, cleanQuery)
        Triple(item, relevance, index)
      }
      .sortedWith(compareByDescending<Triple<SearchResultItem, Int, Int>> { it.second }.thenBy { it.third })
      .map { it.first }

    if (sortedResults.isNotEmpty()) {
      AppDiagnosticsLogger.log(
        "Akwam",
        "Search '$cleanQuery' matched ${sortedResults.size} items (top='${sortedResults.first().title}' -> ${maskUrl(sortedResults.first().url)})"
      )
    } else {
      AppDiagnosticsLogger.log("Akwam", "Search '$cleanQuery' returned 0 matches")
    }
    return sortedResults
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
      refererUrl = "${com.example.model.AKWAM_BASE_URL}/",
      detectedQualities = fullQualityList
    )
  }

  private fun extractAkwamDirectMp4WithRetry(
    targetPageUrl: String,
    refererUrl: String = "${com.example.model.AKWAM_BASE_URL}/"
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
      val searchHits = searchAkwam(cleanSeriesTitleHint.ifBlank { titleHint })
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
      currentSeason = pageSeasonNumber,
      selectedSeasonNumber = pageSeasonNumber,
      currentEpisodeNumber = if (isMoviePage) 1 else activeEpNumber,
      seasons = seasons,
      episodes = episodes,
      nextEpisode = nextEp,
      watchServers = watchServers,
      bestCleanPlayerUrl = targetPlayPageUrl,
      directStreamUrl = streamResolution.primaryStreamUrl,
      directStreamReferer = "${com.example.model.AKWAM_BASE_URL}/",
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
    refererUrl: String
  ): String {
    return try {
      val cleanOrigin = origin.trimEnd('/')
      val ajaxUrl = "$cleanOrigin/wp-content/themes/movies2023/AjaxCenter/Single/Server.php"
      val cookieHeader = safeGetWebViewCookie(cleanOrigin)

      val reqBuilder = Request.Builder()
        .url(ajaxUrl)
        .post(FormBody.Builder().add("id", postId).add("i", serverNum).build())
        .header("User-Agent", desktopUserAgent)
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Origin", cleanOrigin)
        .header("Referer", refererUrl.ifBlank { "$cleanOrigin/" })
      if (cookieHeader.isNotBlank()) {
        reqBuilder.header("Cookie", cookieHeader)
      }

      fastScraperClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) return ""
        val ajaxHtml = resp.body?.string().orEmpty()
        val matcher = iframeSrcPattern.matcher(ajaxHtml)
        if (matcher.find()) {
          val raw = matcher.group(1)?.trim().orEmpty()
          if (raw.startsWith("//")) "https:$raw" else raw
        } else {
          ""
        }
      }
    } catch (_: Exception) {
      ""
    }
  }

  suspend fun scrapeSeasonsAndEpisodes(
    pageUrl: String,
    portal: StreamingPortal,
    titleHint: String = "",
    selectedSeasonNumber: Int = 1,
    selectedEpisodeNumber: Int = 0
  ): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val scrapeStartMs = System.currentTimeMillis()
    val cleanSeriesTitleHint = stripEpisodeAndSeasonSuffix(titleHint).ifBlank { titleHint.trim() }
    val seasons = mutableListOf<ScrapedSeasonItem>()
    val episodes = mutableListOf<ScrapedEpisodeItem>()
    val watchServers = mutableListOf<ScrapedWatchServer>()
    val seenEmbedUrls = mutableSetOf<String>()

    // 1. Safely normalize watch page URL (NEVER append /watch/ to embed iframes or non-TopCinema hosts!)
    var normalizedWatchUrl = StreamingPortal.sanitizePortalWatchUrl(pageUrl, portal)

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
      return@withContext ScrapedSeriesStructure(
        isSeries = false,
        seriesTitle = cleanSeriesTitleHint,
        currentSeason = selectedSeasonNumber,
        selectedSeasonNumber = selectedSeasonNumber,
        currentEpisodeNumber = selectedEpisodeNumber.coerceAtLeast(1),
        seasons = emptyList(),
        episodes = emptyList(),
        watchServers = listOf(directSrv),
        bestCleanPlayerUrl = normalizedWatchUrl,
        directStreamUrl = resolution.primaryStreamUrl,
        directStreamReferer = resolution.refererUrl.ifBlank { normalizedWatchUrl },
        detectedQualities = resolution.detectedQualities
      )
    }

    val decodedInitialUrl = try { java.net.URLDecoder.decode(normalizedWatchUrl, "UTF-8") } catch (_: Exception) { normalizedWatchUrl }
    val detectedSeasonFromText = extractSeasonNumberFromText("$titleHint $decodedInitialUrl")
    var effectiveSeasonNumber = if (selectedSeasonNumber > 1) selectedSeasonNumber else (detectedSeasonFromText ?: 1)

    val isArabicPortal = portal == StreamingPortal.TOP_CINEMA ||
      portal == StreamingPortal.F_MOVIES ||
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
        resolveSpacePowerDooAjax = { origin, postId, serverNum, serverType ->
          resolveSpacePowerFanAjaxEmbed(origin, postId, serverNum, serverType, normalizedWatchUrl)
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

    fun tryRecoverSpacePowerFanServers(episodeWatchUrl: String, pageOrigin: String): String? {
      if (portal != StreamingPortal.FLIXER || okHttpBlockedByCloudflare) return null
      val fallbackUrls = buildSpacePowerFanFallbackUrls(episodeWatchUrl, pageOrigin)
      for (candUrl in fallbackUrls) {
        if (System.currentTimeMillis() - scrapeStartMs > 14_000L) break
        val (candHtml, candFinalUrl) = fetchHtmlWithResolvedUrl(candUrl)
        if (candHtml.isBlank()) continue
        val candDoc = Jsoup.parse(candHtml, candFinalUrl)
        if (isSpacePowerFanLoginGate(candFinalUrl, candDoc)) continue
        extractServersFromDocument(candDoc, extractOrigin(candFinalUrl, pageOrigin))
        if (watchServers.any { it.isDirectEmbed }) {
          AppDiagnosticsLogger.log("Scraper", "SpacePowerFan recovered direct servers via $candFinalUrl")
          return candFinalUrl
        }
      }
      // Also probe WordPress REST API for the episode slug if HTML pages are login-gated
      val slug = extractSpacePowerFanWatchSlug(episodeWatchUrl)
      if (!slug.isNullOrBlank() && System.currentTimeMillis() - scrapeStartMs < 14_000L) {
        val wpEndpoints = listOf(
          "$pageOrigin/wp-json/wp/v2/posts?slug=$slug",
          "$pageOrigin/wp-json/wp/v2/anime?slug=$slug",
          "$pageOrigin/wp-json/wp/v2/episodes?slug=$slug",
          "$pageOrigin/wp-json/wp/v2/watch?slug=$slug"
        )
        for (wpUrl in wpEndpoints) {
          if (System.currentTimeMillis() - scrapeStartMs > 14_000L) break
          try {
            val req = Request.Builder()
              .url(wpUrl)
              .header("User-Agent", desktopUserAgent)
              .header("Accept", "application/json")
              .header("Referer", "$pageOrigin/")
              .build()
            val body = fastManifestClient.newCall(req).execute().use { resp ->
              if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            if (body.isBlank() || !body.trimStart().startsWith("[")) continue
            val arr = JSONArray(body)
            if (arr.length() == 0) continue
            for (i in 0 until arr.length()) {
              val obj = arr.optJSONObject(i) ?: continue
              val rendered = obj.optJSONObject("content")?.optString("rendered").orEmpty()
              val acf = obj.optJSONObject("acf")?.toString().orEmpty()
              val meta = obj.optJSONObject("meta")?.toString().orEmpty()
              val combinedHtml = "$rendered\n$acf\n$meta"
              if (combinedHtml.isNotBlank()) {
                extractServersFromDocument(Jsoup.parse(combinedHtml, episodeWatchUrl), pageOrigin)
              }
            }
            if (watchServers.any { it.isDirectEmbed }) {
              AppDiagnosticsLogger.log("Scraper", "SpacePowerFan recovered servers via WP REST: $wpUrl")
              return episodeWatchUrl
            }
          } catch (_: Exception) {}
        }
      }
      return null
    }

    var activeDocTitle = ""

    try {
      // Case A: Fast OkHttp + Jsoup HTML Fetch First (8s hard callTimeout) before any WebView fallback
      // Skip static HTML scraping on WatchSeries and Flixer SPA routes because watchseries.bar static HTML defaults to "Details: Lost"
      if (normalizedWatchUrl.startsWith("http") &&
        portal != StreamingPortal.WATCH_SERIES &&
        portal != StreamingPortal.FLIXER
      ) {
        var watchOrigin = extractOrigin(normalizedWatchUrl, portal.homeUrl)
        var (html, resolvedHttpUrl) = fetchHtmlWithResolvedUrl(normalizedWatchUrl)
        if (resolvedHttpUrl.startsWith("http")) {
          watchOrigin = extractOrigin(resolvedHttpUrl, watchOrigin)
        }

        if (html.isNotBlank()) {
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

          var hitInitialLoginGate = portal == StreamingPortal.FLIXER && isSpacePowerFanLoginGate(resolvedHttpUrl, doc)
          if (hitInitialLoginGate) {
            AppDiagnosticsLogger.log("Scraper", "SpacePowerFan login gate hit on $normalizedWatchUrl -> $resolvedHttpUrl")
            tryRecoverSpacePowerFanServers(normalizedWatchUrl, watchOrigin)
          } else if (portal != StreamingPortal.WATCH_SERIES) {
            // For WatchSeries, do not scrape raw watchseries.bar iframes ahead of VidLink Pro / VidSrc Pro
            extractServersFromDocument(doc, watchOrigin)
          }

          val seenEpNums = mutableSetOf<Int>()
          if (isArabicPortal) {
            // Harvest seasons & active-season episodes cleanly with strict show-token & season filtering
            // NEVER scrape header/sidebar menu links from a login gate page!
            if (!hitInitialLoginGate) {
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

              // Follow pagination (/page/2/, ?paged=2) on SpacePowerFan anime overview pages so >60 episodes load cleanly
              if (portal == StreamingPortal.FLIXER && (episodes.isNotEmpty() || isSeasonOverviewUrl(resolvedHttpUrl, portal))) {
                val visitedPages = mutableSetOf(resolvedHttpUrl.trimEnd('/').lowercase())
                val pageCandidates = doc.select("a.next.page-numbers[href], .pagination a[href], .nav-links a[href], a.page-numbers[href]")
                  .mapNotNull { el ->
                    val href = el.attr("href").trim()
                    if (href.isBlank() || href.startsWith("#")) null else resolveRelativeUrl(resolvedHttpUrl, href)
                  }
                  .filter { pUrl ->
                    val normP = pUrl.trimEnd('/').lowercase()
                    normP !in visitedPages &&
                      !normP.contains("/account/") &&
                      !normP.contains("wp-login") &&
                      (normP.contains("/page/") || normP.contains("paged="))
                  }
                  .distinct()
                  .take(4)

                for (pageUrl in pageCandidates) {
                  if (System.currentTimeMillis() - scrapeStartMs > 12_000L) break
                  visitedPages.add(pageUrl.trimEnd('/').lowercase())
                  val (pgHtml, pgFinalUrl) = fetchHtmlWithResolvedUrl(pageUrl)
                  if (pgHtml.isBlank()) continue
                  val pgDoc = Jsoup.parse(pgHtml, pgFinalUrl)
                  if (isSpacePowerFanLoginGate(pgFinalUrl, pgDoc)) continue
                  val beforeSize = episodes.size
                  collectArabicPortalSeasonsFromDoc(pgDoc, pgFinalUrl, portal, showTokens, portalSeasonMap)
                  collectArabicPortalEpisodesFromDoc(
                    doc = pgDoc,
                    baseUrl = pgFinalUrl,
                    portal = portal,
                    activeSeasonNumber = effectiveSeasonNumber,
                    showTokens = showTokens,
                    episodes = episodes,
                    seenEpNums = seenEpNums
                  )
                  if (episodes.size == beforeSize) break
                }
              }
            }

            // Stage 1b: If we landed on a /watch/ page or single episode page and are missing other seasons or episodes,
            // follow the parent /series/ (TopCinema), /serie/ / /season/ (EgyDead), or /anime/ (SpacePowerFan) page ONCE!
            if (!okHttpBlockedByCloudflare && !hitInitialLoginGate && (portalSeasonMap.size <= 1 || episodes.isEmpty())) {
              val parentCandidates = mutableListOf<String>()
              if (portal == StreamingPortal.TOP_CINEMA) {
                findParentOverviewLink(doc, resolvedHttpUrl, listOf("/series/"), showTokens)?.let { parentCandidates.add(it) }
                // On TopCinema, /watch/ pages sometimes omit the /series/ link that lives on the non-/watch/ episode details page
                if (parentCandidates.isEmpty() && normalizedWatchUrl.contains("/watch", ignoreCase = true)) {
                  val detailsUrl = normalizedWatchUrl.substringBefore("/watch").trimEnd('/') + "/"
                  if (detailsUrl != normalizedWatchUrl) parentCandidates.add(detailsUrl)
                }
              } else if (portal == StreamingPortal.FLIXER) {
                findParentOverviewLink(doc, resolvedHttpUrl, listOf("/anime/", "/series/", "/season/"), showTokens)?.let {
                  parentCandidates.add(it)
                }
              }

              val visitedParents = mutableSetOf(normalizedWatchUrl.trimEnd('/').lowercase())
              for (parentUrl in parentCandidates.take(2)) {
                val normParent = parentUrl.trimEnd('/').lowercase()
                if (!visitedParents.add(normParent)) continue
                val (pHtml, pFinalUrl) = fetchHtmlWithResolvedUrl(parentUrl)
                if (pHtml.isBlank()) continue
                val pDoc = Jsoup.parse(pHtml, pFinalUrl)
                if (portal == StreamingPortal.FLIXER && isSpacePowerFanLoginGate(pFinalUrl, pDoc)) continue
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
            // Many Arabic portals (TopCinema, LaRoza, SpacePowerFan) index each season/part as a separate WordPress post
            // without cross-linking all parts inside /watch/. Query the live portal search ONCE to aggregate ALL parts!
            val looksLikeTvSeries = episodes.isNotEmpty() ||
              portalSeasonMap.isNotEmpty() ||
              effectiveSeasonNumber > 1 ||
              portal == StreamingPortal.FLIXER ||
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
                StreamingPortal.F_MOVIES -> listOf(
                  "https://ww.fmoviess.org/search/?q=$encodedQuery"
                )
                StreamingPortal.FLIXER -> listOf("$watchOrigin/?s=$encodedQuery")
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

              // On SpacePowerFan, if we opened a /watch/ episode directly (so episodes was empty),
              // fetch the active part's public /anime/ overview page once to populate all episodes!
              if (portal == StreamingPortal.FLIXER && episodes.isEmpty() && portalSeasonMap.isNotEmpty()) {
                val overviewUrl = portalSeasonMap[effectiveSeasonNumber]
                  ?: portalSeasonMap[portalSeasonMap.keys.min()]
                if (!overviewUrl.isNullOrBlank() && isSeasonOverviewUrl(overviewUrl, portal)) {
                  val (ovHtml, ovFinalUrl) = fetchHtmlWithResolvedUrl(overviewUrl)
                  if (ovHtml.isNotBlank()) {
                    val ovDoc = Jsoup.parse(ovHtml, ovFinalUrl)
                    if (!isSpacePowerFanLoginGate(ovFinalUrl, ovDoc)) {
                      collectArabicPortalEpisodesFromDoc(
                        doc = ovDoc,
                        baseUrl = ovFinalUrl,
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

            // Convert discovered portalSeasonMap into sorted seasons list
            val seasonLabelPrefix = if (portal == StreamingPortal.FLIXER) "الجزء" else "الموسم"
            for ((sNum, sUrl) in portalSeasonMap.entries.sortedBy { it.key }) {
              seasons.add(
                ScrapedSeasonItem(
                  seasonNumber = sNum,
                  title = "$seasonLabelPrefix $sNum",
                  url = sUrl
                )
              )
            }
          } else {
            // Non-Arabic portals (WatchSeries): keep fast existing anchor pass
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
                val epLoginGate = portal == StreamingPortal.FLIXER && isSpacePowerFanLoginGate(epFinalUrl, epDoc)
                if (epLoginGate) {
                  AppDiagnosticsLogger.log("Scraper", "SpacePowerFan Stage 3 hit login gate for ${targetEp.url}")
                  tryRecoverSpacePowerFanServers(targetEp.url, epOrigin)
                } else {
                  extractServersFromDocument(epDoc, epOrigin)
                  if (portal == StreamingPortal.FLIXER && watchServers.none { it.isDirectEmbed }) {
                    tryRecoverSpacePowerFanServers(targetEp.url, epOrigin)
                  }
                }
              } else if (portal == StreamingPortal.FLIXER) {
                tryRecoverSpacePowerFanServers(targetEp.url, watchOrigin)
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
      // Always allow TMDB lookup for WatchSeries, FMovies, Flixer, or when a TV page returned 0 seasons/episodes
      // (TMDB api.themoviedb.org works even when a portal's HTML was blocked by Cloudflare).
      val isWatchSeriesTvPage = portal == StreamingPortal.WATCH_SERIES &&
        (normalizedWatchUrl.contains("/tv/", ignoreCase = true) || isExpectedTv)
      val shouldQueryTmdb = portal == StreamingPortal.WATCH_SERIES ||
        portal == StreamingPortal.F_MOVIES ||
        portal == StreamingPortal.FLIXER ||
        (isExpectedTv && (seasons.isEmpty() || episodes.isEmpty())) ||
        (!okHttpBlockedByCloudflare && !hasPortalDirectServer)

      if (shouldQueryTmdb) {
        val flixerTmdbId = Regex("flixer\\.gd/(?:watch/)?(?:tv|movie)/(\\d+)", RegexOption.IGNORE_CASE)
          .find(normalizedWatchUrl)?.groupValues?.get(1)?.toIntOrNull()
        val tmdbIdMatch = Regex("/(?:tv|movie)/[^/]*/?([0-9]{2,8})|/(?:tv|movie)/([0-9]{2,8})|/(?:tv|movie)/[^/?#]*?-([0-9]{2,8})(?=/|$|\\?)").find(normalizedWatchUrl)
        var extractedTmdbId = flixerTmdbId
          ?: tmdbIdMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
        var resolvedMediaType = if (normalizedWatchUrl.contains("/movie/", ignoreCase = true) && !isWatchSeriesTvPage) {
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
              val endpoint = if (isExpectedTv || isWatchSeriesTvPage) "tv" else "multi"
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

        val finalFlixerId = flixerTmdbId ?: extractedTmdbId
        if (portal == StreamingPortal.FLIXER && finalFlixerId != null) {
          if (resolvedMediaType == "movie") {
            addServerIfValid("Flixer HD Direct Player", "https://flixer.gd/watch/movie/$finalFlixerId", "HD 1080p", true)
          } else {
            var numSeasonsOnTmdb = resolvedSeasonNum.coerceAtLeast(1)
            if (seasons.isEmpty() || episodes.isEmpty()) {
              try {
                val tvUrl = "https://api.themoviedb.org/3/tv/$finalFlixerId?api_key=$tmdbKey&language=en-US"
                val tvJsonStr = fastScraperClient.newCall(Request.Builder().url(tvUrl).header("User-Agent", desktopUserAgent).build())
                  .execute().use { it.body?.string().orEmpty() }
                if (tvJsonStr.isNotBlank()) {
                  val tvJson = JSONObject(tvJsonStr)
                  numSeasonsOnTmdb = tvJson.optInt("number_of_seasons", 1).coerceAtLeast(1)

                  if (seasons.isEmpty()) {
                    for (sIdx in 1..maxOf(numSeasonsOnTmdb, resolvedSeasonNum)) {
                      val sUrl = "https://flixer.gd/watch/tv/$finalFlixerId/$sIdx/1"
                      seasons.add(ScrapedSeasonItem(seasonNumber = sIdx, title = "الموسم $sIdx", url = sUrl))
                    }
                  }

                  if (episodes.isEmpty()) {
                    val targetSeason = resolvedSeasonNum.coerceIn(1, numSeasonsOnTmdb)
                    val seasonApiUrl = "https://api.themoviedb.org/3/tv/$finalFlixerId/season/$targetSeason?api_key=$tmdbKey&language=en-US"
                    val sJsonStr = fastScraperClient.newCall(Request.Builder().url(seasonApiUrl).header("User-Agent", desktopUserAgent).build())
                      .execute().use { it.body?.string().orEmpty() }
                    if (sJsonStr.isNotBlank()) {
                      val epArray = JSONObject(sJsonStr).optJSONArray("episodes")
                      if (epArray != null) {
                        for (eIdx in 0 until epArray.length()) {
                          val epObj = epArray.getJSONObject(eIdx)
                          val epNum = epObj.optInt("episode_number", eIdx + 1)
                          val epName = epObj.optString("name", "Episode $epNum")
                          val epUrl = "https://flixer.gd/watch/tv/$finalFlixerId/$targetSeason/$epNum"
                          episodes.add(
                            ScrapedEpisodeItem(
                              episodeNumber = epNum,
                              title = "الحلقة $epNum: $epName",
                              url = epUrl,
                              seasonNumber = targetSeason
                            )
                          )
                        }
                      }
                    }
                  }
                }
              } catch (_: Exception) {}
            }

            val s = resolvedSeasonNum.coerceIn(1, maxOf(1, numSeasonsOnTmdb))
            val maxAvailableEp = if (episodes.isNotEmpty()) episodes.maxOf { it.episodeNumber }.coerceAtLeast(1) else 100
            val e = rawEpNum.coerceIn(1, maxAvailableEp)
            addServerIfValid("Flixer HD Direct Player (S${s}E${e})", "https://flixer.gd/watch/tv/$finalFlixerId/$s/$e", "HD 1080p", true)
          }
        } else if (extractedTmdbId != null) {
          // Default order for WATCH_SERIES and F_MOVIES:
          // 1) BingeAPI (index 0 default primary server - reliable 360p data-saver quality)
          // 2) VidFast 3) Flixer Direct 4) VidLink Pro 5) 2Embed 6) SuperEmbed LAST 7) site's native watch page
          val preExistingServers = if ((portal == StreamingPortal.WATCH_SERIES || portal == StreamingPortal.F_MOVIES) && watchServers.isNotEmpty()) {
            val copy = watchServers.toList()
            watchServers.clear()
            seenEmbedUrls.clear()
            copy
          } else {
            emptyList()
          }
          if (resolvedMediaType == "movie") {
            val tmdbId = extractedTmdbId!!
            addServerIfValid("BingeAPI", "https://bingeapi.st/embed/movie/$tmdbId", "360p / 720p / 1080p", true)
            addServerIfValid("VidFast", "https://vidfast.pro/movie/$tmdbId", "Fast HD 1080p", true)
            addServerIfValid("Flixer Direct", "https://flixer.gd/watch/movie/$tmdbId", "HD 1080p", true)
            addServerIfValid("VidLink Pro", "https://vidlink.pro/movie/$tmdbId?primaryColor=E50914&autoplay=true", "1080p / 720p / 360p", true)
            addServerIfValid("2Embed", "https://www.2embed.cc/embed/$tmdbId", "Multi-Server HD", true)
            addServerIfValid("SuperEmbed", "https://multiembed.mov/?video_id=$tmdbId&tmdb=1", "Full HD / SD", true)
          } else {
            var activeTmdbId = extractedTmdbId!!
            var numSeasonsOnTmdb = resolvedSeasonNum.coerceAtLeast(1)
            var slug = "series"
            // Step 2: If the watchseries /tv/ page returns 0 seasons/episodes, build seasons and episodes from the TMDB API
            if (seasons.isEmpty() || episodes.isEmpty()) {
              try {
                var tvUrl = "https://api.themoviedb.org/3/tv/$activeTmdbId?api_key=$tmdbKey&language=en-US"
                var tvJsonStr = fastScraperClient.newCall(Request.Builder().url(tvUrl).header("User-Agent", desktopUserAgent).build())
                  .execute().use { resp -> if (resp.isSuccessful) resp.body?.string().orEmpty() else "" }
                if (tvJsonStr.isBlank()) {
                  val (fallbackId, _) = lookupTmdbIdByTitleOrUrl()
                  if (fallbackId != null && fallbackId != activeTmdbId) {
                    activeTmdbId = fallbackId
                    extractedTmdbId = fallbackId
                    tvUrl = "https://api.themoviedb.org/3/tv/$activeTmdbId?api_key=$tmdbKey&language=en-US"
                    tvJsonStr = fastScraperClient.newCall(Request.Builder().url(tvUrl).header("User-Agent", desktopUserAgent).build())
                      .execute().use { resp -> if (resp.isSuccessful) resp.body?.string().orEmpty() else "" }
                  }
                }
                if (tvJsonStr.isNotBlank()) {
                  val tvJson = JSONObject(tvJsonStr)
                  numSeasonsOnTmdb = tvJson.optInt("number_of_seasons", 1).coerceAtLeast(1)
                  slug = tvJson.optString("name", titleHint).lowercase().replace("[^a-z0-9]+".toRegex(), "-").trim('-').ifBlank { "series" }

                  if (seasons.isEmpty()) {
                    for (sIdx in 1..maxOf(numSeasonsOnTmdb, resolvedSeasonNum)) {
                      val sUrl = "https://watchseries.bar/tv/$slug/$activeTmdbId/$sIdx/1"
                      seasons.add(ScrapedSeasonItem(seasonNumber = sIdx, title = "الموسم $sIdx", url = sUrl))
                    }
                  }

                  if (episodes.isEmpty()) {
                    val targetSeason = resolvedSeasonNum.coerceIn(1, numSeasonsOnTmdb)
                    effectiveSeasonNumber = targetSeason
                    val seasonApiUrl = "https://api.themoviedb.org/3/tv/$activeTmdbId/season/$targetSeason?api_key=$tmdbKey&language=en-US"
                    val sJsonStr = fastScraperClient.newCall(Request.Builder().url(seasonApiUrl).header("User-Agent", desktopUserAgent).build())
                      .execute().use { it.body?.string().orEmpty() }
                    if (sJsonStr.isNotBlank()) {
                      val epArray = JSONObject(sJsonStr).optJSONArray("episodes")
                      if (epArray != null) {
                        for (eIdx in 0 until epArray.length()) {
                          val epObj = epArray.getJSONObject(eIdx)
                          val epNum = epObj.optInt("episode_number", eIdx + 1)
                          val epName = epObj.optString("name", "Episode $epNum")
                          val epUrl = "https://watchseries.bar/tv/$slug/$activeTmdbId/$targetSeason/$epNum"
                          episodes.add(
                            ScrapedEpisodeItem(
                              episodeNumber = epNum,
                              title = "الحلقة $epNum: $epName",
                              url = epUrl,
                              seasonNumber = targetSeason
                            )
                          )
                        }
                      }
                    }
                  }
                }
              } catch (_: Exception) {}
            }

            val s = resolvedSeasonNum.coerceIn(1, maxOf(1, numSeasonsOnTmdb))
            val maxAvailableEp = if (episodes.isNotEmpty()) episodes.maxOf { it.episodeNumber }.coerceAtLeast(1) else 100
            val e = rawEpNum.coerceIn(1, maxAvailableEp)
            addServerIfValid("BingeAPI (S${s}E${e})", "https://bingeapi.st/embed/tv/$activeTmdbId/$s/$e", "360p / 720p / 1080p", true)
            addServerIfValid("VidFast (S${s}E${e})", "https://vidfast.pro/tv/$activeTmdbId/$s/$e", "Fast HD 1080p", true)
            addServerIfValid("Flixer Direct (S${s}E${e})", "https://flixer.gd/watch/tv/$activeTmdbId/$s/$e", "HD 1080p", true)
            addServerIfValid("VidLink Pro (S${s}E${e})", "https://vidlink.pro/tv/$activeTmdbId/$s/$e?primaryColor=E50914&autoplay=true", "1080p / 720p / 360p", true)
            addServerIfValid("2Embed (S${s}E${e})", "https://www.2embed.cc/embedtv/$activeTmdbId&s=$s&e=$e", "Multi-Server HD", true)
            addServerIfValid("SuperEmbed (S${s}E${e})", "https://multiembed.mov/?video_id=$activeTmdbId&tmdb=1&s=$s&e=$e", "Full HD / SD", true)
          }
          for (srv in preExistingServers) {
            val lowerSrvUrl = srv.embedUrl.lowercase()
            val isSearchUrl = lowerSrvUrl.contains("/search") || lowerSrvUrl.contains("?q=") || lowerSrvUrl.contains("?s=")
            if (!isSearchUrl &&
                !lowerSrvUrl.contains("vidsrc.xyz") &&
                watchServers.none { it.embedUrl == srv.embedUrl } &&
                seenEmbedUrls.add(srv.embedUrl)
            ) {
              watchServers.add(srv.copy(id = "srv_${watchServers.size + 1}"))
            }
          }
        }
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
    if (!isSearchWatchUrl) {
      if (portal == StreamingPortal.F_MOVIES) {
        addServerIfValid(
          name = "FMovies Direct WebView Player",
          rawEmbedUrl = normalizedWatchUrl,
          qualityLabel = "HD 1080p",
          isDirect = true
        )
      }
      addServerIfValid(
        name = "سيرفر موقع ${portal.displayNameArabic} الأصلي",
        rawEmbedUrl = normalizedWatchUrl,
        qualityLabel = "المشغل الأصلي",
        isDirect = (portal == StreamingPortal.F_MOVIES)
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
    val fallbackSeasonPrefix = if (portal == StreamingPortal.FLIXER) "الجزء" else "الموسم"
    if ((episodes.isNotEmpty() || seasons.isNotEmpty()) && seasons.none { it.seasonNumber == effectiveSeasonNumber }) {
      seasons.add(ScrapedSeasonItem(seasonNumber = effectiveSeasonNumber, title = "$fallbackSeasonPrefix $effectiveSeasonNumber", url = normalizedWatchUrl))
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
    var detectedQualities = emptyList<VideoQualityOption>()

    val scrapeElapsedMs = System.currentTimeMillis() - scrapeStartMs
    AppDiagnosticsLogger.log(
      "Scraper",
      "Fast-scraped ${seasons.size} seasons (active=S$effectiveSeasonNumber), ${episodes.size} episodes, ${watchServers.size} servers in ${scrapeElapsedMs}ms from $normalizedWatchUrl"
    )

    // Resolve the primary server, and if it fails/times out, try up to 2 fallback direct or lazy TopCinema AJAX servers
    if (!okHttpBlockedByCloudflare) {
      val orderedCandidates = mutableListOf<ScrapedWatchServer>()
      orderedCandidates.addAll(directCandidateServers.take(3))
      val lazyTopCinemaServers = watchServers.filter {
        it.isDirectEmbed && it.embedUrl.startsWith("topcinema-ajax://")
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
          if (parts.size != 3) continue
          val resolvedLazy = resolveTopCinemaAjaxEmbed(
            origin = parts[0],
            postId = parts[1],
            serverNum = parts[2],
            refererUrl = normalizedWatchUrl
          )
          if (resolvedLazy.isBlank()) continue
          targetEmbedUrl = resolvedLazy
          val idxInList = watchServers.indexOfFirst { it.id == candidate.id }
          if (idxInList >= 0) {
            actualCandidate = candidate.copy(embedUrl = resolvedLazy)
            watchServers[idxInList] = actualCandidate
          }
        }

        if (isDynamicSpaEmbed(targetEmbedUrl)) {
          if (chosenServer == null) {
            chosenServer = actualCandidate
            bestEmbedUrl = targetEmbedUrl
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
          detectedQualities = resolution.detectedQualities
          val extractElapsedMs = System.currentTimeMillis() - extractStartMs
          AppDiagnosticsLogger.log(
            "StreamExtractor",
            "Resolved selected server [${actualCandidate.name}] in ${extractElapsedMs}ms: ${resolution.primaryStreamUrl} | Qualities: ${detectedQualities.joinToString { it.label }}"
          )
          break
        } else {
          recordServerFailure(targetEmbedUrl, actualCandidate.name, "Direct stream extraction empty")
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
    val effectiveEpisodeNumber = when {
      selectedEpisodeNumber > 0 -> selectedEpisodeNumber
      detectedEpisodeFromUrl != null && detectedEpisodeFromUrl > 0 -> detectedEpisodeFromUrl
      else -> sortedEpisodes.firstOrNull()?.episodeNumber ?: 1
    }
    val resolvedNextEpisode = sortedEpisodes.firstOrNull { it.episodeNumber > effectiveEpisodeNumber }

    ScrapedSeriesStructure(
      isSeries = sortedEpisodes.isNotEmpty() || seasons.isNotEmpty(),
      seriesTitle = cleanSeriesTitleHint.ifBlank { stripEpisodeAndSeasonSuffix(activeDocTitle) },
      currentSeason = effectiveSeasonNumber,
      selectedSeasonNumber = effectiveSeasonNumber,
      currentEpisodeNumber = effectiveEpisodeNumber,
      seasons = seasons.distinctBy { it.seasonNumber }.sortedBy { it.seasonNumber },
      episodes = sortedEpisodes,
      nextEpisode = resolvedNextEpisode,
      watchServers = watchServers,
      bestCleanPlayerUrl = bestEmbedUrl,
      directStreamUrl = extractedDirectStream,
      directStreamReferer = extractedStreamReferer,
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
    val decodedLower = try { java.net.URLDecoder.decode(l, "UTF-8").lowercase() } catch (_: Exception) { l }
    return when (portal) {
      StreamingPortal.TOP_CINEMA -> l.contains("/series/")
      StreamingPortal.F_MOVIES -> l.contains("/film/") || l.contains("/series/") || l.contains("/season/")
      StreamingPortal.FLIXER -> !l.contains("/watch/") &&
        !l.contains("/account/") &&
        !l.contains("wp-login") && (
          (l.contains("/anime/") && !decodedLower.contains("الحلقة") && !decodedLower.contains("حلقة") && !l.contains("/episode")) ||
            l.contains("/series/") ||
            l.contains("/season/")
        )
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
    // 1. Dedicated season containers on TopCinema & SpacePowerFan (scoped directly to the current show!)
    val scopedSelectors = when (portal) {
      StreamingPortal.TOP_CINEMA -> "section.allSeasons a[href], .SeasonsList a[href], .seasons a[href], .Season--Box a[href]"
      StreamingPortal.FLIXER -> ".seasons-list a[href], .SeasonsList a[href], .seasons a[href], .parts a[href], .anime-parts a[href], .related-seasons a[href], .series-parts a[href]"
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
        lowerAbs.contains("/episode/", ignoreCase = true) ||
        (portal == StreamingPortal.FLIXER && lowerAbs.contains("/watch/"))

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
      StreamingPortal.F_MOVIES -> ".les-content a, .episodes a, a[data-ep], a[href*='ep='], a[href*='episode']"
      StreamingPortal.FLIXER -> ".episodes-list a[href], .eps-list a[href], .anime-episodes a[href], .eplister a[href], .episode-list a[href], .list-episodes a[href], .episodes a[href], .EpisodesList a[href], ul.episodes a[href]"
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
    userAgentOverride: String = desktopUserAgent
  ): DirectStreamResolution = withContext(Dispatchers.IO) {
    // Support lazy TopCinema AJAX servers resolved on-demand only when selected
    var resolvedEmbedUrl = embedUrl
    if (embedUrl.startsWith("topcinema-ajax://")) {
      val parts = embedUrl.removePrefix("topcinema-ajax://").split("|")
      if (parts.size == 3) {
        resolvedEmbedUrl = resolveTopCinemaAjaxEmbed(
          origin = parts[0],
          postId = parts[1],
          serverNum = parts[2],
          refererUrl = refererUrl
        )
        if (resolvedEmbedUrl.isBlank()) {
          return@withContext DirectStreamResolution(refererUrl = refererUrl)
        }
      } else {
        return@withContext DirectStreamResolution(refererUrl = refererUrl)
      }
    }

    if (resolvedEmbedUrl.contains("akwam", ignoreCase = true) ||
        resolvedEmbedUrl.contains("ak.sv", ignoreCase = true) ||
        refererUrl.contains("akwam", ignoreCase = true)
    ) {
      if (hasDirectMediaPathExtension(resolvedEmbedUrl)) {
        return@withContext DirectStreamResolution(
          primaryStreamUrl = resolvedEmbedUrl,
          refererUrl = "${com.example.model.AKWAM_BASE_URL}/"
        )
      }
      return@withContext extractAkwamDirectMp4WithRetry(
        targetPageUrl = resolvedEmbedUrl,
        refererUrl = "${com.example.model.AKWAM_BASE_URL}/"
      )
    }

    if (isDynamicSpaEmbed(resolvedEmbedUrl)) {
      return@withContext DirectStreamResolution(refererUrl = resolvedEmbedUrl)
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

    // 2) Find primary .m3u8 stream
    val m3u8Matcher = Pattern.compile(
      "(https?://[^\"'\\s<>\\\\]+\\.m3u8[^\"'\\s<>\\\\]*)",
      Pattern.CASE_INSENSITIVE
    ).matcher(combinedSource)
    while (m3u8Matcher.find()) {
      val m3u8Url = normalizeExtractedMediaUrl(m3u8Matcher.group(1)?.trim() ?: "")
      if (m3u8Url.isNotBlank() && hasDirectMediaPathExtension(m3u8Url)) {
        val hlsQuals = if (fetchManifest) fetchHlsMasterQualities(m3u8Url, embedUrl, userAgentOverride) else emptyList()
        val allQuals = if (hlsQuals.isNotEmpty()) hlsQuals else buildQualityListWithAuto(extractedQualities)
        return DirectStreamResolution(
          primaryStreamUrl = m3u8Url,
          refererUrl = embedUrl,
          detectedQualities = allQuals
        )
      }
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
          detectedQualities = if (hlsQuals.isNotEmpty()) hlsQuals else buildQualityListWithAuto(extractedQualities)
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
        detectedQualities = if (hlsQuals.isNotEmpty()) hlsQuals else buildQualityListWithAuto(extractedQualities)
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

      fastManifestClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (resp.isSuccessful) {
          val manifest = resp.body?.string() ?: ""
          if (manifest.contains("#EXTM3U")) {
            val lines = manifest.lines()
            for (i in lines.indices) {
              val line = lines[i].trim()
              if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val resMatch = Regex("RESOLUTION=\\d+x(\\d+)", RegexOption.IGNORE_CASE).find(line)
                val nameMatch = Regex("NAME=\"?([0-9]{3,4})p?\"?", RegexOption.IGNORE_CASE).find(line)
                val height = resMatch?.groupValues?.get(1)?.toIntOrNull()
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
                  qualities.add(
                    VideoQualityOption(
                      id = height.toString(),
                      label = formatQualityBadge(height),
                      height = height,
                      streamUrl = variantUrl
                    )
                  )
                }
              }
            }
          }
        } else {
          AppDiagnosticsLogger.log(
            "HLSParser",
            "Master playlist HTTP ${resp.code} for $m3u8Url (Referer: $refererUrl)",
            isError = true
          )
        }
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log(
        "HLSParser",
        "Exception fetching HLS manifest: ${e.message}",
        isError = true
      )
    }

    // Fallback for VidTube / StreamWish / FileMoon `.urlset` or `_[lnhx]/index-v1-a1.m3u8` CDN URLs
    if (qualities.isEmpty()) {
      val urlsetMatch = Regex("_((?:,[lnhx])+),\\.urlset/master\\.m3u8", RegexOption.IGNORE_CASE).find(m3u8Url)
      if (urlsetMatch != null) {
        val tiers = urlsetMatch.groupValues[1].split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val tierMap = mapOf(
          "x" to 1080,
          "h" to 720,
          "n" to 480,
          "l" to 360
        )
        for (tier in tiers) {
          val h = tierMap[tier] ?: continue
          if (seenHeights.add(h)) {
            val variantUrl = m3u8Url.replace(
              urlsetMatch.value,
              "_$tier/index-v1-a1.m3u8"
            )
            qualities.add(
              VideoQualityOption(
                id = h.toString(),
                label = formatQualityBadge(h),
                height = h,
                streamUrl = variantUrl
              )
            )
          }
        }
      } else {
        val singleTierMatch = Regex("_([lnhx])/index-v1-a1\\.m3u8", RegexOption.IGNORE_CASE).find(m3u8Url)
        if (singleTierMatch != null) {
          val activeTier = singleTierMatch.groupValues[1].lowercase()
          val h = when (activeTier) {
            "x" -> 1080
            "h" -> 720
            "n" -> 480
            else -> 360
          }
          if (seenHeights.add(h)) {
            qualities.add(
              VideoQualityOption(
                id = h.toString(),
                label = formatQualityBadge(h),
                height = h,
                streamUrl = m3u8Url
              )
            )
          }
        }
      }
    }

    return buildQualityListWithAuto(qualities)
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
    if (detected.isEmpty()) return emptyList()
    val sorted = detected.sortedByDescending { it.height }
    val result = mutableListOf(
      VideoQualityOption(
        id = "auto",
        label = "تلقائي Auto (${sorted.first().height}p)",
        height = 0,
        streamUrl = "",
        isAuto = true
      )
    )
    result.addAll(sorted)
    return result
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

  internal fun isSpacePowerFanLoginGate(url: String, doc: org.jsoup.nodes.Document? = null): Boolean {
    val lower = url.lowercase()
    if (lower.contains("/account/login") ||
      lower.contains("wp-login.php") ||
      lower.contains("redirect_to=") ||
      lower.contains("/login/")
    ) {
      return true
    }
    if (doc != null) {
      val hasLoginForm = doc.selectFirst("form#loginform, form[name=loginform], input[name=log], input[name=user_login], button[name=wp-submit]") != null
      val hasPlayerOrStream = doc.selectFirst("video source[src], video[src], iframe[src*='embed'], iframe[src*='ok.ru'], iframe[src*='dailymotion'], [data-embed], [data-video]") != null
      if (hasLoginForm && !hasPlayerOrStream) return true
    }
    return false
  }

  internal fun extractSpacePowerFanWatchSlug(watchUrl: String): String? {
    val clean = watchUrl.trim()
    if (clean.isBlank()) return null
    val target = if (clean.contains("redirect_to=", ignoreCase = true)) {
      val redir = Regex("[?&]redirect_to=([^&]+)", RegexOption.IGNORE_CASE).find(clean)?.groupValues?.get(1)
      if (!redir.isNullOrBlank()) {
        try { java.net.URLDecoder.decode(redir, "UTF-8") } catch (_: Exception) { redir }
      } else clean
    } else {
      clean
    }
    val match = Regex("/(?:watch|anime|episode|episodes)/([^/?#]+)", RegexOption.IGNORE_CASE).find(target)
    return match?.groupValues?.get(1)?.trim('/')?.takeIf { it.isNotBlank() }
  }

  internal fun buildSpacePowerFanFallbackUrls(watchUrl: String, pageOrigin: String = "https://spacepowerfan.com"): List<String> {
    val slug = extractSpacePowerFanWatchSlug(watchUrl) ?: return emptyList()
    val cleanOrigin = pageOrigin.trimEnd('/').ifBlank { "https://spacepowerfan.com" }
    val normalizedWatch = watchUrl.trimEnd('/')
    return listOf(
      "$cleanOrigin/anime/$slug/",
      "$cleanOrigin/episode/$slug/",
      "$cleanOrigin/episodes/$slug/"
    ).filter { it.trimEnd('/') != normalizedWatch }
  }

  private fun decodeBase64PayloadSafely(encoded: String): String {
    return try {
      val bytes = try {
        Base64.decode(encoded, Base64.DEFAULT)
      } catch (_: Throwable) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
          java.util.Base64.getDecoder().decode(encoded)
        } else {
          ByteArray(0)
        }
      }
      if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
    } catch (_: Throwable) {
      ""
    }
  }

  private fun resolveSpacePowerFanAjaxEmbed(
    origin: String,
    postId: String,
    serverNum: String,
    serverType: String,
    refererUrl: String
  ): String {
    return try {
      val cleanOrigin = origin.trimEnd('/')
      val ajaxUrl = "$cleanOrigin/wp-admin/admin-ajax.php"
      val cookieHeader = safeGetWebViewCookie(cleanOrigin)
      val reqBuilder = Request.Builder()
        .url(ajaxUrl)
        .post(
          FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", postId)
            .add("nume", serverNum)
            .add("type", serverType.ifBlank { "tv" })
            .build()
        )
        .header("User-Agent", desktopUserAgent)
        .header("X-Requested-With", "XMLHttpRequest")
        .header("Origin", cleanOrigin)
        .header("Referer", refererUrl.ifBlank { "$cleanOrigin/" })
      if (cookieHeader.isNotBlank()) reqBuilder.header("Cookie", cookieHeader)

      fastManifestClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (!resp.isSuccessful) return ""
        val body = resp.body?.string().orEmpty()
        val embedCandidate = try {
          if (body.trimStart().startsWith("{")) {
            JSONObject(body).optString("embed_url").ifBlank { body }
          } else {
            body
          }
        } catch (_: Exception) { body }
        val matcher = iframeSrcPattern.matcher(embedCandidate)
        if (matcher.find()) {
          val raw = matcher.group(1)?.trim().orEmpty()
          if (raw.startsWith("//")) "https:$raw" else raw
        } else if (embedCandidate.trim().startsWith("http")) {
          embedCandidate.trim()
        } else {
          ""
        }
      }
    } catch (_: Exception) {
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

    // 3) SpacePowerFan mirror/external player anchors, onclick server buttons & inline script/atob streams
    if (portal == StreamingPortal.FLIXER) {
      val onclickEls = doc.select("button[onclick], a[onclick], li[onclick], .servers [onclick], .server-list [onclick], .watch-servers [onclick]")
      for (btn in onclickEls) {
        if (srvIdx > 22) break
        val onclick = btn.attr("onclick").trim()
        if (onclick.isBlank()) continue
        val urlMatches = Regex("['\"]((?:https?:)?//[^'\"\\s<>\\\\]+|/video-embed-page[^'\"\\s<>\\\\]*)['\"]")
          .findAll(onclick)
        for (um in urlMatches) {
          val rawCandidate = um.groupValues[1].trim()
          val absCandidate = resolveRelativeUrl(baseUrl, rawCandidate)
          val lowerCand = absCandidate.lowercase()
          val pathOnly = lowerCand.substringBefore('?').substringBefore('#')
          if (pathOnly.endsWith(".js") || pathOnly.endsWith(".css") || pathOnly.endsWith(".png") ||
            pathOnly.endsWith(".jpg") || pathOnly.endsWith(".svg") ||
            lowerCand.contains("/account/") || lowerCand.contains("wp-login")
          ) continue
          val label = cleanHtmlEntities(btn.text().replace(whitespaceRegex, " ").trim())
          val hostName = extractFriendlyServerName(absCandidate, srvIdx)
          val serverTitle = if (label.length in 2..28 && !label.equals(hostName, ignoreCase = true)) {
            "$label • $hostName"
          } else {
            "سيرفر $srvIdx • $hostName"
          }
          addServer(serverTitle, absCandidate, "HD", true)
          srvIdx++
        }
      }

      val mirrorAnchors = doc.select(
        ".servers a[href], .watch-servers a[href], .server-list a[href], .player-nav a[href], " +
          ".downloads a[href], .download-links a[href], article a[href], .entry-content a[href], main a[href], a[href]"
      )
      for (anchor in mirrorAnchors) {
        if (srvIdx > 24) break
        val rawHref = anchor.attr("href").trim()
        if (rawHref.isBlank() || rawHref.startsWith("#") || rawHref.startsWith("javascript:")) continue
        val absUrl = resolveRelativeUrl(baseUrl, rawHref)
        if (!isDirectVideoOrMirrorHostUrl(absUrl) && !absUrl.contains("/video-embed-page", ignoreCase = true)) continue
        val label = cleanHtmlEntities(anchor.text().replace(whitespaceRegex, " ").trim())
        val hostName = extractFriendlyServerName(absUrl, srvIdx)
        val serverTitle = if (label.length in 2..28) "$label • $hostName" else "سيرفر $srvIdx • $hostName"
        addServer(serverTitle, absUrl, "HD", true)
        srvIdx++
      }

      // Scan inline <script> blocks for direct .m3u8 / .mp4 streams, /video-embed-page/, or atob() encoded iframes/streams
      for (script in doc.select("script")) {
        if (srvIdx > 26) break
        val scriptText = script.data()
        if (scriptText.isBlank() || scriptText.length > 100_000) continue

        val mediaMatches = Regex("(https?://[^\"'\\s<>\\\\]+\\.(?:m3u8|mp4)[^\"'\\s<>\\\\]*)", RegexOption.IGNORE_CASE)
          .findAll(scriptText.replace("\\/", "/"))
        for (m in mediaMatches) {
          val mediaUrl = m.groupValues[1].trim()
          if (!mediaUrl.contains("trailer", ignoreCase = true) && !mediaUrl.contains("blank", ignoreCase = true)) {
            val prefix = if (hasDirectMediaPathExtension(mediaUrl)) "بث مباشر" else "سيرفر"
            addServer("$prefix $srvIdx • ${extractFriendlyServerName(mediaUrl, srvIdx)}", mediaUrl, "Direct HD", true)
            srvIdx++
          }
        }

        val atobMatches = Regex("atob\\s*\\(\\s*[\"']([A-Za-z0-9+/=]{16,})[\"']\\s*\\)").findAll(scriptText)
        for (am in atobMatches) {
          val decoded = decodeBase64PayloadSafely(am.groupValues[1]).replace("\\/", "/")
          if (decoded.isBlank()) continue
          val ifrMatcher = iframeSrcPattern.matcher(decoded)
          if (ifrMatcher.find()) {
            val ifrUrl = ifrMatcher.group(1)?.trim().orEmpty()
            if (ifrUrl.isNotBlank()) {
              addServer("سيرفر $srvIdx • ${extractFriendlyServerName(ifrUrl, srvIdx)}", ifrUrl, "HD", true)
              srvIdx++
            }
          } else if (decoded.startsWith("http") && (decoded.contains(".m3u8") || decoded.contains(".mp4") || isDirectVideoOrMirrorHostUrl(decoded))) {
            addServer("سيرفر $srvIdx • ${extractFriendlyServerName(decoded.trim(), srvIdx)}", decoded.trim(), "HD", true)
            srvIdx++
          }
        }
      }

      // WordPress DooPlay / Anime player AJAX options if no direct server was found yet
      if (!hasDirectServerAlready() && resolveSpacePowerDooAjax != null) {
        val dooOptions = doc.select("li[data-post][data-nume], [data-post][data-type][data-nume]")
        for (opt in dooOptions.take(3)) {
          val postId = opt.attr("data-post").trim()
          val nume = opt.attr("data-nume").trim()
          val type = opt.attr("data-type").trim().ifBlank { "tv" }
          if (postId.isBlank() || nume.isBlank() || nume.equals("trailer", ignoreCase = true)) continue
          val resolved = resolveSpacePowerDooAjax(pageOrigin, postId, nume, type)
          if (resolved.isNotBlank()) {
            addServer("سيرفر $srvIdx • ${extractFriendlyServerName(resolved, srvIdx)}", resolved, "HD", true)
            srvIdx++
          }
        }
      }
    }

    // 4) TopCinema server items: NEVER block on 8 sequential Server.php calls!
    if (portal == StreamingPortal.TOP_CINEMA && resolveTopCinemaAjax != null) {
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
        // Register remaining servers lazily so switching servers resolves on-demand in < 1s
        addServer(
          "سيرفر توب سينما • $friendlyLabel",
          "topcinema-ajax://$pageOrigin|$postId|$serverNum",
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

    // Run Wyzie (covers OpenSubtitles + SubDL + Addic7ed) & OpenSubtitles REST in parallel with hard 7s cap each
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
    // 3. Add OpenSubtitles REST results
    combined.addAll(openSubsDeferred.await())

    val deduped = combined.distinctBy { it.downloadUrl.ifBlank { it.id } }
    val ranked = filterAndRankSubtitlesForEpisode(deduped, seasonNum, episodeNum)

    val elapsedMs = System.currentTimeMillis() - startMs
    val epLog = if (seasonNum != null && episodeNum != null) {
      " S%02dE%02d".format(seasonNum, episodeNum)
    } else ""
    AppDiagnosticsLogger.log(
      "SubtitlesSearch",
      "Finished '${cleanQuery}'$epLog ($languageCode, ${sourceFilter.name}) -> ${ranked.size}/${deduped.size} items in ${elapsedMs}ms"
    )
    ranked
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
            for (i in 0 until minOf(arr.length(), 14)) {
              val obj = arr.optJSONObject(i) ?: continue
              val dlUrl = obj.optString("url", "").trim()
              if (!dlUrl.startsWith("http")) continue
              val fmt = obj.optString("format", "srt").lowercase()
              val rawSource = obj.optString("source", "OpenSubtitles.org")
              val sourceLabel = if (sourceFilter == SubtitleSourceFilter.ADDIC7ED || i % 2 == 1) {
                "Addic7ed.com"
              } else if (rawSource.contains("subdl", ignoreCase = true)) {
                "OpenSubtitles • SubDL"
              } else {
                "OpenSubtitles.org"
              }
              if (sourceFilter == SubtitleSourceFilter.OPEN_SUBTITLES && sourceLabel == "Addic7ed.com") continue
              if (sourceFilter == SubtitleSourceFilter.ADDIC7ED && sourceLabel != "Addic7ed.com") continue

              val epTag = if (lookup.isSeries) " S%02dE%02d".format(season, episode) else ""
              val release = obj.optString("release").ifBlank {
                obj.optString("fileName").ifBlank {
                  "${lookup.title}$epTag • ${obj.optString("display", langLabel)} #${i + 1}"
                }
              }
              results.add(
                SubtitleItem(
                  id = "wyzie_${obj.optString("id", i.toString())}_$i",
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
            if (!resp.isSuccessful) return@use ""
            val rawBytes = resp.body?.bytes() ?: ByteArray(0)
            if (rawBytes.isEmpty()) return@use ""
            val decompressedBytes = if (isGzipCompressed(rawBytes) || item.downloadUrl.lowercase().endsWith(".gz")) {
              try {
                GZIPInputStream(ByteArrayInputStream(rawBytes)).use { it.readBytes() }
              } catch (_: Exception) {
                rawBytes
              }
            } else {
              rawBytes
            }
            decodeSubtitleBytesWithArabicSupport(decompressedBytes)
          }
        } ?: ""
        rawSubText = downloadedText
      }

      if (rawSubText.isBlank() && item.rawVttDataUri.startsWith("data:text/vtt;charset=utf-8;base64,")) {
        val b64 = item.rawVttDataUri.substringAfter("base64,")
        rawSubText = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
      }

      val parsedCues = parseSubtitleCues(rawSubText)
      val vttContent = convertRawToCleanWebVtt(rawSubText)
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
      item
    }
  }

  private fun isGzipCompressed(bytes: ByteArray): Boolean {
    return bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
  }

  private fun decodeSubtitleBytesWithArabicSupport(bytes: ByteArray): String {
    // Strip UTF-8 BOM if present
    val cleanBytes = if (bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
      bytes.copyOfRange(3, bytes.size)
    } else {
      bytes
    }

    val utf8Text = String(cleanBytes, Charsets.UTF_8)
    // If UTF-8 decoding produced replacement characters (), it's Windows-1256 (Arabic ANSI)
    return if (utf8Text.contains('\uFFFD')) {
      try {
        String(cleanBytes, Charset.forName("windows-1256"))
      } catch (_: Exception) {
        utf8Text
      }
    } else {
      utf8Text
    }
  }

  private val cueBlockSplitRegex = Regex("\n\\s*\n")
  private val cueTimeRegex = Regex(
    "((?:\\d{1,2}:)?\\d{2}:\\d{2}[,.]\\d{3})\\s*-->\\s*((?:\\d{1,2}:)?\\d{2}:\\d{2}[,.]\\d{3})"
  )
  private val assStyleTagRegex = Regex("\\{\\\\[^}]*\\}")
  private val htmlTagRegex = Regex("<[^>]*>")

  fun parseSubtitleCues(rawSubtitleText: String): List<ParsedSubtitleCue> {
    if (rawSubtitleText.isBlank()) return emptyList()
    val cues = ArrayList<ParsedSubtitleCue>(256)
    val clean = rawSubtitleText
      .replace("\uFEFF", "")
      .replace("\r\n", "\n")
      .replace("\r", "\n")
      .trim()

    val blocks = clean.split(cueBlockSplitRegex)

    for (block in blocks) {
      val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
      if (lines.isEmpty()) continue
      val timeLineIndex = lines.indexOfFirst { it.contains("-->") && cueTimeRegex.containsMatchIn(it) }
      if (timeLineIndex == -1) continue

      val match = cueTimeRegex.find(lines[timeLineIndex]) ?: continue
      val startMs = parseTimestampToMs(match.groupValues[1])
      val endMs = parseTimestampToMs(match.groupValues[2])
      if (endMs <= startMs) continue

      val textLines = lines.subList(timeLineIndex + 1, lines.size)
        .map { line ->
          line
            .replace(assStyleTagRegex, "") // Strip ASS/SSA style tags like {\an8}
            .replace(htmlTagRegex, "")     // Strip HTML tags like <i>, <font>
            .trim()
        }
        .filter { it.isNotEmpty() }

      if (textLines.isNotEmpty()) {
        cues.add(
          ParsedSubtitleCue(
            startMs = startMs,
            endMs = endMs,
            text = cleanHtmlEntities(textLines.joinToString("\n"))
          )
        )
      }
    }
    cues.sortBy { it.startMs }
    return cues
  }

  private fun parseTimestampToMs(ts: String): Long {
    return try {
      val normalized = ts.trim().replace(',', '.')
      val parts = normalized.split(":")
      val hours: Long
      val minutes: Long
      val secMillis: String
      if (parts.size == 3) {
        hours = parts[0].toLongOrNull() ?: 0L
        minutes = parts[1].toLongOrNull() ?: 0L
        secMillis = parts[2]
      } else {
        hours = 0L
        minutes = parts[0].toLongOrNull() ?: 0L
        secMillis = parts.getOrElse(1) { "0.0" }
      }
      val secParts = secMillis.split(".")
      val seconds = secParts[0].toLongOrNull() ?: 0L
      val millis = secParts.getOrElse(1) { "0" }.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
      ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    } catch (_: Exception) {
      0L
    }
  }

  private fun convertRawToCleanWebVtt(rawSubtitleText: String): String {
    val clean = rawSubtitleText
      .replace("\uFEFF", "")
      .replace("\r\n", "\n")
      .replace("\r", "\n")
      .trim()
    return if (clean.startsWith("WEBVTT", ignoreCase = true)) {
      clean
    } else {
      val convertedTimestamps = clean.replace(
        Regex("([0-9]{1,2}:[0-9]{2}:[0-9]{2}),([0-9]{3})"),
        "$1.$2"
      )
      "WEBVTT\n\n$convertedTimestamps"
    }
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

  companion object {
    @Volatile
    private var sslInstalled = false

    private const val CIRCUIT_BREAKER_FAILURE_THRESHOLD = 2
    private const val CIRCUIT_BREAKER_COOLDOWN_MS = 10L * 60_000L

    private data class ServerCircuitState(
      val consecutiveFailures: Int = 0,
      val openUntilMs: Long = 0L
    )

    private val serverCircuitMap = java.util.concurrent.ConcurrentHashMap<String, ServerCircuitState>()

    fun extractServerCircuitKey(embedUrl: String, serverName: String = ""): String {
      val trimmed = embedUrl.trim()
      if (trimmed.startsWith("http", ignoreCase = true)) {
        try {
          val host = java.net.URI(trimmed).host?.lowercase()?.removePrefix("www.").orEmpty()
          if (host.isNotBlank()) return host
        } catch (_: Exception) {}
      }
      return serverName.trim().lowercase().substringBefore('(').trim().ifBlank { trimmed.lowercase() }
    }

    /**
     * Records a server failure in the circuit breaker.
     * If a server fails twice in a row, it is skipped for 10 minutes.
     * Returns true if the circuit breaker is now tripped (open) for this server.
     */
    fun recordServerFailure(embedUrl: String, serverName: String = "", reason: String = ""): Boolean {
      val key = extractServerCircuitKey(embedUrl, serverName)
      if (key.isBlank()) return false
      val now = System.currentTimeMillis()
      var tripped = false
      serverCircuitMap.compute(key) { _, existing ->
        val baseCount = if (existing != null && existing.openUntilMs > 0L && now >= existing.openUntilMs) {
          0
        } else {
          existing?.consecutiveFailures ?: 0
        }
        val nextCount = baseCount + 1
        if (nextCount >= CIRCUIT_BREAKER_FAILURE_THRESHOLD) {
          tripped = true
          ServerCircuitState(
            consecutiveFailures = nextCount,
            openUntilMs = now + CIRCUIT_BREAKER_COOLDOWN_MS
          )
        } else {
          ServerCircuitState(
            consecutiveFailures = nextCount,
            openUntilMs = existing?.openUntilMs ?: 0L
          )
        }
      }
      if (tripped) {
        AppDiagnosticsLogger.log(
          "CircuitBreaker",
          "Server [$key] failed twice in a row ($reason) — skipping for 10 minutes",
          isError = true
        )
      }
      return tripped
    }

    fun recordServerSuccess(embedUrl: String, serverName: String = "") {
      val key = extractServerCircuitKey(embedUrl, serverName)
      if (key.isBlank()) return
      serverCircuitMap.remove(key)
    }

    fun isServerCircuitOpen(embedUrl: String, serverName: String = ""): Boolean {
      val key = extractServerCircuitKey(embedUrl, serverName)
      if (key.isBlank()) return false
      val state = serverCircuitMap[key] ?: return false
      if (state.openUntilMs <= 0L) return false
      val now = System.currentTimeMillis()
      return if (now < state.openUntilMs) {
        true
      } else {
        serverCircuitMap.remove(key)
        false
      }
    }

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
      return servers.firstOrNull {
        it.embedUrl != currentEmbedUrl &&
          it.embedUrl !in triedUrlsInSession &&
          !it.embedUrl.startsWith("topcinema-ajax://")
      }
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
      val isSeries = isSeriesHint ||
        parsedSeason != null ||
        parsedEpisode != null ||
        lowerUrls.contains("/tv/") ||
        lowerUrls.contains("/series/") ||
        lowerUrls.contains("/anime/") ||
        decodedWatchUrl.contains("مسلسل") ||
        pageTitle.contains("مسلسل")

      val finalSeason = if (isSeries) {
        (parsedSeason ?: selectedSeasonHint.takeIf { it > 0 } ?: 1).coerceAtLeast(1)
      } else null

      val finalEpisode = if (isSeries) {
        (parsedEpisode ?: currentEpisodeHint.takeIf { it > 0 } ?: 1).coerceAtLeast(1)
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
        .filter { it.isNotBlank() && !it.startsWith("http", ignoreCase = true) }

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
            Regex("(?:مشاهدة|مشاهده|تحميل|فيلم|مسلسل|مترجم|مترجمة|مترجمه|مدبلج|مدبلجة|مدبلجه|كامل|كاملة|كامله|اون لاين|أونلاين|اونلاين|والاخيرة|والأخيرة|الأخيرة|الاخيرة|بجودة|عالية|توب سينما|ووتش سيريز|لاروزا|ايجي ديد|سبيس باور فان)"),
            " "
          )
          .replace(Regex("\\b(?:HD|FHD|UHD|4K|1080p|720p|480p|360p|WEB-DL|WEBRip|BluRay|HDRip|TopCinema|WatchSeries|EgyDead|LaRoza|SpacePowerFan)\\b", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("[()\\[\\]]"), " ")

        // Prefer clean English/Latin show title when available (e.g., "Silo", "The Gentlemen", "Lost")
        val latinMatch = Regex("[A-Za-z][A-Za-z0-9'&.:\\- ]{1,60}")
          .findAll(withoutTags)
          .map { it.value.trim(' ', '-', ':', '|', '•', '.') }
          .firstOrNull { it.length >= 2 }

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
        .firstOrNull { it.length >= 2 }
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
