package com.example.data

import android.util.Base64
import com.example.model.DirectStreamResolution
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Plain-HTTP client for EgyBestTV (egybesttv.net).
 * - Search: GET https://egybesttv.net/?s=<query>.
 * - Servers: decodes base64 URL from onclick="loadIframe(this,'https://egybesttv.net/watch/?url=<base64>')".
 * - Removes WebView-only dead hosts (voe.sx, hgcloud.to, bysesukior.com, bysetayico.com, cybervynx.com, 1vid.xyz).
 * - Deduplicates strictly by normalized decoded embed URL.
 * - Fixed server order: vidspeed.org, vidmoly.org, uqload.vc, vid.xyz, mp4upload.com, mixdrop.ps, then others.
 * - uqload.vc uses the working JS-Bridge -> ExoPlayer capture path (isDirectEmbed = true).
 * - No "مدعوم" / "غير مدعوم" labels on any row.
 */
object EgyBestClient {
  const val EGYBEST_BASE_URL = "https://egybesttv.net"

  private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  private val REMOVED_HOSTS = listOf(
    "voe.sx",
    "hgcloud.to",
    "bysesukior.com",
    "bysetayico.com",
    "cybervynx.com",
    "1vid.xyz"
  )

  // Proven server priority from device log (v1.0.353):
  private val SERVER_PRIORITY_ORDER = listOf(
    "vidspeed.org",
    "vidmoly.org",
    "uqload.vc",
    "vid.xyz",
    "mp4upload.com",
    "mixdrop.ps"
  )

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(20, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .retryOnConnectionFailure(true)
      .build()
  }

  private fun extractHost(url: String): String {
    return try {
      URI(url.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    } catch (_: Exception) {
      url.lowercase(Locale.US).substringAfter("://").substringBefore("/").removePrefix("www.")
    }
  }

  private fun normalizeEmbedUrl(url: String): String {
    return url.trim().lowercase(Locale.US).trimEnd('/')
  }

  private fun isRemovedHost(host: String): Boolean {
    val h = host.lowercase(Locale.US).removePrefix("www.")
    return REMOVED_HOSTS.any { h == it || h.endsWith(".$it") }
  }

  private fun serverOrderRank(host: String): Int {
    val h = host.lowercase(Locale.US).removePrefix("www.")
    val idx = SERVER_PRIORITY_ORDER.indexOfFirst { token ->
      val base = token.substringBefore(".")
      h == token || h.endsWith(".$token") || (base != "vid" && h.contains("$base."))
    }
    return if (idx >= 0) idx else SERVER_PRIORITY_ORDER.size
  }

  fun isSupportedHost(hostOrUrl: String): Boolean {
    val h = if (hostOrUrl.contains("://")) extractHost(hostOrUrl) else hostOrUrl.lowercase(Locale.US)
    if (isRemovedHost(h)) return false
    return h.contains("vidspeed.") ||
      h.contains("vidmoly.") ||
      h.contains("uqload.") ||
      h == "vid.xyz" || h.endsWith(".vid.xyz") ||
      h.contains("mp4upload.") ||
      h.contains("mixdrop.")
  }

  private fun fetchHtml(url: String, referer: String = "$EGYBEST_BASE_URL/", origin: String = ""): String {
    return try {
      val builder = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", referer)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        .header("Accept-Language", "ar,en-US;q=0.8,en;q=0.6")
      if (origin.isNotBlank()) {
        builder.header("Origin", origin)
      }
      httpClient.newCall(builder.build()).execute().use { resp ->
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] HTTP ${resp.code} GET $url", isError = true)
          return ""
        }
        resp.body?.string().orEmpty()
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] GET failed $url err=${e.message}", isError = true)
      ""
    }
  }

  private val TITLE_PATH_PREFIXES = listOf(
    "فيلم-", "%d9%81%d9%8a%d9%84%d9%85-",
    "مسلسل-", "%d9%85%d8%b3%d9%84%d8%b3%d9%84-",
    "انمي-", "%d8%a7%d9%86%d9%85%d9%8a-"
  )

  private val BADGE_ONLY_TITLES = setOf(
    "البديل", "مترجم", "مدبلج", "جديد", "حصري", "hd", "fhd", "4k", "1080p", "720p", "web-dl", "bluray"
  )

  /**
   * Parses (season, episode) directly from an EgyBestTV URL (plain or percent-encoded),
   * supporting Arabic ordinals (الأول/الثاني/الثالث...) and numeric markers.
   */
  fun parseSeasonEpisodeFromUrl(rawUrl: String): Pair<Int?, Int?> {
    val decoded = try {
      URLDecoder.decode(rawUrl, "UTF-8")
    } catch (_: Throwable) {
      rawUrl
    }.replace('-', ' ').replace('_', ' ')
    val season = SearchAndSubtitlesService.parseArabicOrdinalSeason(decoded)
      ?: Regex("""(?:الموسم|season)\s*(\d+)""", RegexOption.IGNORE_CASE)
        .find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val episode = Regex("""(?:الحلقة|الحلقه|episode|ep)\s*(\d+)""", RegexOption.IGNORE_CASE)
      .find(decoded)?.groupValues?.getOrNull(1)?.toIntOrNull()
    return Pair(season, episode)
  }

  /**
   * Strict allowlist: accepts a URL as an EgyBestTV title ONLY when its decoded path starts with
   * فيلم- / مسلسل- / انمي- / أنمي- (or contains them as a segment). Rejects /trends/, /contact-us/, /category/, etc.
   */
  fun isRealTitleUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
      return false
    }
    val lower = clean.lowercase(Locale.US)
    if (!lower.contains("egybesttv.net")) return false
    val rawPath = clean.substringAfter("://", "")
      .substringAfter("/", "")
      .substringBefore('?')
      .substringBefore('#')
      .trimStart('/')
    val decodedPath = try {
      URLDecoder.decode(rawPath, "UTF-8")
    } catch (_: Throwable) {
      rawPath
    }.trimStart('/').lowercase(Locale.US)
    if (decodedPath.isBlank()) return false
    return decodedPath.startsWith("فيلم-") ||
      decodedPath.startsWith("مسلسل-") ||
      decodedPath.startsWith("انمي-") ||
      decodedPath.startsWith("أنمي-") ||
      decodedPath.startsWith("movie/") ||
      decodedPath.startsWith("series/") ||
      decodedPath.startsWith("anime/") ||
      decodedPath.contains("/فيلم-") ||
      decodedPath.contains("/مسلسل-") ||
      decodedPath.contains("/انمي-") ||
      decodedPath.contains("/أنمي-")
  }

  private fun parseSearchHtml(html: String, baseUrl: String): List<SearchResultItem> {
    if (html.isBlank()) return emptyList()
    val doc = Jsoup.parse(html, baseUrl)
    val seenUrls = HashSet<String>()
    val out = ArrayList<SearchResultItem>()

    for (a in doc.select("a[href]")) {
      // Never take header, nav, footer or sidebar links as titles
      if (a.closest("header, nav, footer, aside") != null) continue
      val rawHref = a.attr("abs:href").ifBlank { a.attr("href") }.trim()
        .substringBefore("#")
      if (!isRealTitleUrl(rawHref) || !seenUrls.add(rawHref)) continue
      val lower = rawHref.lowercase(Locale.US)

      val img = a.selectFirst("img") ?: a.parent()?.selectFirst("img")
      val poster = img?.let { it.attr("data-src").ifBlank { it.attr("src") } }?.trim().orEmpty()
      // Take the card title strictly from its own title element (never badges/labels like "البديل").
      val titleElText = a.selectFirst("h2, h3, h4, .title, .entry-title, .post-title")?.text()?.trim().orEmpty()
        .ifBlank { a.parent()?.selectFirst("h2, h3, h4, .title, .entry-title, .post-title")?.text()?.trim().orEmpty() }
      val title = listOf(
        titleElText,
        a.attr("title").trim(),
        img?.attr("alt")?.trim().orEmpty()
      ).firstOrNull { cand ->
        cand.length >= 2 && cand.lowercase(Locale.US) !in BADGE_ONLY_TITLES
      }.orEmpty()
      if (title.isBlank()) continue

      val year = Regex("""\b(19\d{2}|20\d{2})\b""").find("$title $rawHref")?.groupValues?.getOrNull(1).orEmpty()
      val isSeries = lower.contains("%d9%85%d8%b3%d9%84%d8%b3%d9%84") ||
        lower.contains("مسلسل") ||
        lower.contains("%d8%a7%d9%86%d9%85%d9%8a") ||
        lower.contains("انمي") ||
        lower.contains("الموسم") ||
        lower.contains("الحلقة") ||
        title.contains("مسلسل") ||
        title.contains("انمي") ||
        title.contains("الموسم")

      out.add(
        SearchResultItem(
          id = "egb_${rawHref.hashCode()}",
          title = title,
          url = rawHref,
          portal = StreamingPortal.EGYBEST,
          posterUrl = if (poster.startsWith("//")) "https:$poster" else poster,
          type = if (isSeries) "مسلسل" else "فيلم",
          year = year
        )
      )
      if (out.size >= 40) break
    }
    return collapseSeriesEpisodes(out).take(24)
  }

  /**
   * Collapses multiple individual episode hits of the SAME series into ONE series card
   * while preserving genuinely different movies/series (never caps distinct works to 1).
   */
  private fun collapseSeriesEpisodes(items: List<SearchResultItem>): List<SearchResultItem> {
    val result = ArrayList<SearchResultItem>(items.size)
    val seriesIndexByKey = HashMap<String, Int>()
    val episodeMarkerRegex = Regex(
      "(?:(?:الموسم|موسم)\\s*\\S+|(?:الحلقه|حلقه|الحلقة|حلقة)\\s*\\d+|والاخيره|الاخيره|\\b(?:s\\d{1,2}\\s*e\\d{1,3}|e\\d{1,3}|episode\\s*\\d+|ep\\s*\\d+)\\b)",
      RegexOption.IGNORE_CASE
    )
    for (item in items) {
      val (parsedS, parsedE) = parseSeasonEpisodeFromUrl(item.url)
      val looksLikeEpisode = item.type == "مسلسل" && (parsedE != null || episodeMarkerRegex.containsMatchIn(item.title))
      if (!looksLikeEpisode) {
        result.add(item)
        continue
      }
      val strippedTitle = item.title
        .replace(episodeMarkerRegex, " ")
        .replace(Regex("\\s+\\d+$"), " ")
        .trim()
      val groupKey = StrictTitleMatcher.normalize(strippedTitle).ifBlank {
        StrictTitleMatcher.normalize(item.title)
      }
      if (groupKey.isBlank()) {
        result.add(item)
        continue
      }
      val existingIdx = seriesIndexByKey[groupKey]
      if (existingIdx == null) {
        seriesIndexByKey[groupKey] = result.size
        result.add(item)
      } else {
        // Prefer a series landing page (no episode number) over an individual episode URL
        val existing = result[existingIdx]
        val (_, existingE) = parseSeasonEpisodeFromUrl(existing.url)
        if (existingE != null && parsedE == null) {
          result[existingIdx] = item
        }
      }
    }
    return result
  }

  suspend fun search(query: String): List<SearchResultItem> = withContext(Dispatchers.IO) {
    val clean = query.trim()
    if (clean.isBlank()) return@withContext emptyList()
    val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrElse {
      clean.replace(" ", "+")
    }
    val searchUrl = "$EGYBEST_BASE_URL/?s=$encoded"
    val html = fetchHtml(searchUrl)
    val results = parseSearchHtml(html, searchUrl)
    AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] search url=$searchUrl count=${results.size}")
    AppDiagnosticsLogger.log(
      "SEARCH_COUNT",
      "[SEARCH_COUNT] portal=egbest query='$clean' stage=raw_fetch raw=${results.size} htmlLen=${html.length}"
    )
    results
  }

  private fun decodeBase64WatchParam(rawEncoded: String): String {
    return try {
      val urlDecoded = URLDecoder.decode(rawEncoded.trim(), "UTF-8")
      val bytes = Base64.decode(urlDecoded, Base64.DEFAULT)
      String(bytes, Charsets.UTF_8).trim()
    } catch (_: Throwable) {
      ""
    }
  }

  suspend fun scrapeTitlePage(pageUrl: String): ScrapedSeriesStructure = withContext(Dispatchers.IO) {
    val cleanUrl = pageUrl.trim()
    if (!isRealTitleUrl(cleanUrl)) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] rejected non-title url=$cleanUrl", isError = true)
      return@withContext ScrapedSeriesStructure()
    }
    val html = fetchHtml(cleanUrl)
    if (html.isBlank()) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] scrape failed (empty html) url=$cleanUrl", isError = true)
      return@withContext ScrapedSeriesStructure()
    }
    val doc = Jsoup.parse(html, cleanUrl)
    val pageTitle = doc.selectFirst("h1")?.text()?.trim() ?: doc.title().trim()

    val urlParamRegex = Regex("""watch/\?url=([^'"\s)&]+)""", RegexOption.IGNORE_CASE)
    val seenDecodedUrls = HashSet<String>()
    val rawCandidates = ArrayList<Triple<Int, Int, ScrapedWatchServer>>()

    fun addDecodedUrl(decodedUrl: String) {
      if (!decodedUrl.startsWith("http", ignoreCase = true)) return
      val norm = normalizeEmbedUrl(decodedUrl)
      if (!seenDecodedUrls.add(norm)) return
      val host = extractHost(decodedUrl).ifBlank { return }
      // Reject any decoded URL pointing back at egybesttv.net itself.
      if (host.contains("egybesttv.net")) return
      if (isRemovedHost(host)) return
      val rank = serverOrderRank(host)
      val isUqload = host.contains("uqload.")
      rawCandidates.add(
        Triple(
          rank,
          rawCandidates.size,
          ScrapedWatchServer(
            id = "egb_srv_${norm.hashCode()}",
            name = host,
            embedUrl = decodedUrl,
            qualityLabel = "",
            isDirectEmbed = isUqload // uqload.vc plays through JS-Bridge -> ExoPlayer capture
          )
        )
      )
    }

    // Strictly read ONLY elements carrying loadIframe(this,'.../watch/?url=<base64>')
    for (el in doc.select("[onclick*=loadIframe]")) {
      val m = urlParamRegex.find(el.attr("onclick")) ?: continue
      addDecodedUrl(decodeBase64WatchParam(m.groupValues[1]))
    }

    val orderedServers = rawCandidates
      .sortedWith(compareBy<Triple<Int, Int, ScrapedWatchServer>> { it.first }.thenBy { it.second })
      .map { it.third }

    // Parse seasons & episodes ONLY on series pages; movie pages must return emptyList().
    val decodedPageUrl = try {
      URLDecoder.decode(cleanUrl, "UTF-8")
    } catch (_: Throwable) {
      cleanUrl
    }.lowercase(Locale.US)
    val isMoviePage = decodedPageUrl.contains("/فيلم-") || decodedPageUrl.contains("فيلم-") ||
      (!decodedPageUrl.contains("مسلسل-") && !decodedPageUrl.contains("انمي-") &&
        !decodedPageUrl.contains("الحلقة-") && !decodedPageUrl.contains("الحلقه-") &&
        !decodedPageUrl.contains("الموسم-"))
    val seasonItems = ArrayList<ScrapedSeasonItem>()
    val episodeItems = ArrayList<ScrapedEpisodeItem>()
    if (!isMoviePage) {
      val seenSeasonUrls = HashSet<String>()
      val seenEpisodeUrls = HashSet<String>()
      for (a in doc.select("a[href]")) {
        val href = a.attr("abs:href").trim().substringBefore("#")
        val text = a.text().trim()
        if (!href.startsWith("http", ignoreCase = true) || text.isBlank()) continue
        val lower = href.lowercase(Locale.US)
        if (!lower.contains("egybesttv.net")) continue
        val epMatch = Regex("""(?:الحلقة|episode|ep)\s*(\d+)""", RegexOption.IGNORE_CASE).find(text)
        if (epMatch != null && seenEpisodeUrls.add(href)) {
          val epNum = epMatch.groupValues[1].toIntOrNull() ?: (episodeItems.size + 1)
          episodeItems.add(ScrapedEpisodeItem(episodeNumber = epNum, title = text, url = href, seasonNumber = 1))
          continue
        }
        val sMatch = Regex("""(?:الموسم|season)\s*(\d+)""", RegexOption.IGNORE_CASE).find(text)
        if (sMatch != null && seenSeasonUrls.add(href)) {
          val sNum = sMatch.groupValues[1].toIntOrNull() ?: (seasonItems.size + 1)
          seasonItems.add(ScrapedSeasonItem(seasonNumber = sNum, title = text, url = href))
        }
      }
    }

    AppDiagnosticsLogger.log(
      "EGYBEST",
      "[EGYBEST] scraped url=$cleanUrl servers=${orderedServers.size} (${orderedServers.joinToString(",") { it.name }}) seasons=${seasonItems.size} episodes=${episodeItems.size}"
    )

    ScrapedSeriesStructure(
      isSeries = !isMoviePage && (seasonItems.isNotEmpty() || episodeItems.isNotEmpty()),
      seriesTitle = "", // Never overwrite search/TMDB title with scraped page heading
      currentSeason = 1,
      selectedSeasonNumber = 1,
      currentEpisodeNumber = episodeItems.firstOrNull()?.episodeNumber ?: 1,
      seasons = seasonItems.sortedBy { it.seasonNumber },
      episodes = episodeItems.sortedBy { it.episodeNumber },
      watchServers = orderedServers
    )
  }

  /**
   * Plain-HTTP stream extractor for EgyBestTV embed hosts.
   * - vidmoly.org: always fetched fresh (never cached) because t/s/e params expire (~12h).
   * - mp4upload: strictly requires a real .mp4/.m3u8 URL (never returns page or site root).
   * - mixdrop: sends Referer and Origin of its own embed page.
   */
  suspend fun extractDirectStream(
    embedUrl: String,
    refererUrl: String = "$EGYBEST_BASE_URL/"
  ): DirectStreamResolution = withContext(Dispatchers.IO) {
    val cleanEmbed = embedUrl.trim()
    val host = extractHost(cleanEmbed)
    if (isRemovedHost(host) || host.isBlank()) {
      return@withContext DirectStreamResolution()
    }
    val embedOrigin = runCatching {
      val u = URI(cleanEmbed)
      "${u.scheme}://${u.host}"
    }.getOrDefault("")

    // Mixdrop requires Referer and Origin of its own embed page.
    val isMixdrop = host.contains("mixdrop.")
    val reqReferer = if (isMixdrop) cleanEmbed else refererUrl.ifBlank { "$EGYBEST_BASE_URL/" }
    val reqOrigin = if (isMixdrop) embedOrigin else ""

    val html = fetchHtml(cleanEmbed, referer = reqReferer, origin = reqOrigin)
    if (html.isBlank()) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] extract failed (empty html) host=$host url=$cleanEmbed", isError = true)
      return@withContext DirectStreamResolution()
    }

    val extractedUrl = when {
      host.contains("vidmoly.") -> extractVidmolyM3u8(html)
      host.contains("mp4upload.") -> extractMp4UploadRealMedia(html)
      host.contains("mixdrop.") -> extractFromPackedPlayer(html)
      else -> extractFromPackedPlayer(html)
    }

    if (isValidMediaStreamUrl(extractedUrl)) {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] extracted host=$host stream=$extractedUrl")
      DirectStreamResolution(
        primaryStreamUrl = extractedUrl,
        refererUrl = cleanEmbed,
        originUrl = embedOrigin
      )
    } else {
      AppDiagnosticsLogger.log("EGYBEST", "[EGYBEST] no_valid_media host=$host candidate='$extractedUrl' url=$cleanEmbed", isError = true)
      DirectStreamResolution()
    }
  }

  private fun isValidMediaStreamUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim()
    if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
      return false
    }
    val lower = clean.lowercase(Locale.US)
    val path = lower.substringBefore('?').substringBefore('#')
    val afterHost = path.substringAfter("://", "").substringAfter('/', "")
    // Never accept site root or empty path (e.g. https://www.mp4upload.com).
    if (afterHost.isBlank()) return false
    return path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mpd") ||
      lower.contains(".m3u8?") || lower.contains(".mp4?")
  }

  private fun extractVidmolyM3u8(html: String): String {
    return Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
      .find(html)?.value?.replace("\\/", "/").orEmpty()
  }

  private fun extractMp4UploadRealMedia(html: String): String {
    val fromPacked = extractFromPackedPlayer(html)
    if (isValidMediaStreamUrl(fromPacked)) return fromPacked
    val directSrc = Regex("""src\s*:\s*["'](https?://[^"']+\.(?:mp4|m3u8)[^"']*)["']""", RegexOption.IGNORE_CASE)
      .find(html)?.groupValues?.getOrNull(1)?.replace("\\/", "/").orEmpty()
    return if (isValidMediaStreamUrl(directSrc)) directSrc else ""
  }

  private fun extractFromPackedPlayer(html: String): String {
    val unpacked = unpackDeanEdwards(html)
    val haystack = if (unpacked.isNotBlank()) unpacked else html
    val mp4 = Regex("""(?:https?:)?//[^\s"'<>\\]+\.mp4[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
      .find(haystack)?.value?.replace("\\/", "/")
    if (!mp4.isNullOrBlank()) {
      val full = if (mp4.startsWith("//")) "https:$mp4" else mp4
      if (isValidMediaStreamUrl(full)) return full
    }
    val m3u8 = Regex("""(?:https?:)?//[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
      .find(haystack)?.value?.replace("\\/", "/")
    if (!m3u8.isNullOrBlank()) {
      val full = if (m3u8.startsWith("//")) "https:$m3u8" else m3u8
      if (isValidMediaStreamUrl(full)) return full
    }
    return ""
  }

  private fun unpackDeanEdwards(source: String): String {
    return try {
      val regex = Regex(
        """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\('((?:\\.|[^'\\])*)',(\d+),(\d+),'((?:\\.|[^'\\])*)'\.split\('\|'\)""",
        setOf(RegexOption.DOT_MATCHES_ALL)
      )
      val m = regex.find(source) ?: return ""
      var payload = m.groupValues[1].replace("\\'", "'").replace("\\\\", "\\")
      val radix = m.groupValues[2].toIntOrNull()?.coerceIn(2, 36) ?: return ""
      var count = m.groupValues[3].toIntOrNull() ?: return ""
      val dict = m.groupValues[4].split('|')
      while (count > 0) {
        count -= 1
        val key = count.toString(radix)
        val replacement = dict.getOrNull(count).orEmpty().ifEmpty { key }
        payload = Regex("""\b$key\b""").replace(payload) { replacement }
      }
      payload
    } catch (_: Throwable) {
      ""
    }
  }
}
