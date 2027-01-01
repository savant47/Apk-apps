package com.example.data

import org.jsoup.Jsoup
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure helper for Part C (lazy TopCinema `Server.php` servers) & Part D (real seasons/episodes only).
 */
object TopCinemaAjaxHelper {

  data class LazyTopCinemaServer(
    val dataId: String,
    val dataServer: String,
    val spanName: String,
    val providerKey: String
  )

  private val embedCache = ConcurrentHashMap<String, String>()
  private val canonicalPageHtmlCache = ConcurrentHashMap<String, Pair<Int, String>>()

  fun getCachedCanonicalHtml(canonUrl: String): Pair<Int, String>? =
    canonicalPageHtmlCache[canonUrl.trim().trimEnd('/').lowercase()]

  fun putCachedCanonicalHtml(canonUrl: String, code: Int, html: String) {
    val key = canonUrl.trim().trimEnd('/').lowercase()
    if (key.isNotBlank() && html.isNotBlank()) {
      canonicalPageHtmlCache[key] = code to html
    }
  }

  fun cacheKey(dataId: String, dataServer: String): String = "${dataId.trim()}|${dataServer.trim()}"

  fun getCachedEmbed(dataId: String, dataServer: String): String? = embedCache[cacheKey(dataId, dataServer)]

  fun putCachedEmbed(dataId: String, dataServer: String, embedUrl: String) {
    if (dataId.isNotBlank() && dataServer.isNotBlank() && embedUrl.startsWith("http", ignoreCase = true)) {
      embedCache[cacheKey(dataId, dataServer)] = embedUrl
    }
  }

  fun clearCache() {
    embedCache.clear()
  }

  /**
   * Derives a real provider/host key from a `<span>` server label (never returns `unknown`).
   */
  fun providerFromSpanName(spanName: String): String {
    val l = spanName.trim().lowercase(Locale.US)
    return when {
      l.contains("vidtube") || l.contains("videotube") -> "vidtube"
      l.contains("okstream") -> "okstream"
      l.contains("updown") -> "updown"
      l.contains("byse") -> "byse"
      l.contains("streamtape") -> "streamtape"
      l.contains("lulustream") || l.contains("lulu") -> "lulustream"
      l.contains("dood") -> "doodstream"
      l.contains("vidmoly") -> "vidmoly"
      l.contains("vidara") -> "vidara"
      l.contains("voe") -> "voe"
      l.contains("playmogo") -> "playmogo"
      l.contains("mixdrop") -> "mixdrop"
      l.contains("uqload") -> "uqload"
      l.contains("mp4upload") -> "mp4upload"
      l.isNotBlank() -> l.replace(Regex("[^a-z0-9]"), "").ifBlank { "server" }
      else -> "server"
    }
  }

  /**
   * Part C.1: Parses `li.server--item` elements carrying `data-id`, `data-server`, and `<span>` name.
   */
  fun parseServerItems(watchHtml: String): List<LazyTopCinemaServer> {
    if (watchHtml.isBlank()) return emptyList()
    val doc = Jsoup.parse(watchHtml)
    val out = mutableListOf<LazyTopCinemaServer>()
    val seen = HashSet<String>()
    for (el in doc.select("li.server--item[data-id][data-server]")) {
      val dataId = el.attr("data-id").trim()
      val dataServer = el.attr("data-server").trim()
      if (dataId.isBlank() || dataServer.isBlank()) continue
      if (!seen.add(cacheKey(dataId, dataServer))) continue
      val spanName = el.selectFirst("span")?.text()?.trim().orEmpty()
        .ifBlank { el.text().trim() }
        .ifBlank { "Server $dataServer" }
      out.add(
        LazyTopCinemaServer(
          dataId = dataId,
          dataServer = dataServer,
          spanName = spanName,
          providerKey = providerFromSpanName(spanName)
        )
      )
    }
    return out
  }

  /**
   * Part C.1: Extracts the iframe `src` URL from a `Server.php` HTML response fragment.
   */
  fun extractIframeSrcFromServerPhp(fragmentHtml: String): String {
    if (fragmentHtml.isBlank()) return ""
    val doc = Jsoup.parse(fragmentHtml)
    val src = doc.selectFirst("iframe[src]")?.attr("src")?.trim().orEmpty()
      .ifBlank { doc.selectFirst("iframe[data-src]")?.attr("data-src")?.trim().orEmpty() }
    return when {
      src.startsWith("http://", ignoreCase = true) || src.startsWith("https://", ignoreCase = true) -> src
      src.startsWith("//") -> "https:$src"
      else -> ""
    }
  }

  /**
   * Single shared builder for lazy TopCinema AJAX server URIs.
   * Format: `topcinema-ajax://<origin>|<postId>|<serverNum>|<providerKey>|<theme>`
   * Field 3 is ALWAYS the real provider key from the `<span>` label (never `movies2023`).
   */
  fun buildLazyAjaxUri(
    origin: String,
    postId: String,
    serverNum: String,
    spanLabel: String,
    theme: String = ""
  ): String {
    val providerKey = if (spanLabel.isNotBlank()) {
      providerFromSpanName(spanLabel)
    } else {
      "server${serverNum.trim()}"
    }
    return if (theme.isNotBlank()) {
      "topcinema-ajax://${origin.trimEnd('/')}|${postId.trim()}|${serverNum.trim()}|$providerKey|${theme.trim()}"
    } else {
      "topcinema-ajax://${origin.trimEnd('/')}|${postId.trim()}|${serverNum.trim()}|$providerKey"
    }
  }

  /**
   * Part D.1 + Rule 1.3 refinement:
   * - Uses real `.allseasonss` season count and `.allepcont` episode count when present.
   * - Forces 1 season when `.allseasonss` is absent ONLY if `.allepcont` IS present on the fetched HTML.
   * - If BOTH `.allseasonss` and `.allepcont` are missing (blocked/incomplete HTML), keeps the worker's
   *   season list instead of overwriting it.
   */
  fun parseRealSeasonsAndEpisodes(pageHtml: String, baseOrigin: String): Pair<Int, Int> {
    if (pageHtml.isBlank()) return 0 to 0
    val doc = Jsoup.parse(pageHtml, baseOrigin)
    val explicitSeasons = doc.select("section.allseasonss div.Small--Box.Season a[href]").size
    val episodes = doc.select("section.allepcont a[href]").size
    val seasons = when {
      explicitSeasons > 0 -> explicitSeasons
      episodes > 0 -> 1
      else -> 0
    }
    return seasons to episodes
  }

  fun resolveRealSeasonsOrKeepFallback(
    pageHtml: String,
    baseOrigin: String,
    fallbackSeasonCount: Int,
    fallbackEpisodeCount: Int
  ): Triple<Int, Int, String> {
    val (parsedSeasons, parsedEpisodes) = parseRealSeasonsAndEpisodes(pageHtml, baseOrigin)
    return if (parsedSeasons > 0 || parsedEpisodes > 0) {
      Triple(parsedSeasons.coerceAtLeast(1), parsedEpisodes, "page")
    } else {
      Triple(fallbackSeasonCount, fallbackEpisodeCount, "worker")
    }
  }

  fun logPrepStage(portal: String, stage: String, ms: Long) {
    AppDiagnosticsLogger.log(
      "PREP_STAGE",
      "[PREP_STAGE] portal=$portal stage=$stage ms=${ms.coerceAtLeast(0L)}"
    )
  }

  fun logSeasonsSource(portal: String, seasons: Int, episodes: Int, source: String) {
    AppDiagnosticsLogger.log(
      "SEASONS_SOURCE",
      "[SEASONS_SOURCE] portal=$portal seasons=$seasons episodes=$episodes source=$source"
    )
  }
}
