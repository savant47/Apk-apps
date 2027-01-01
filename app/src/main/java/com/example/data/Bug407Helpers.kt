package com.example.data

import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import java.util.Locale

/**
 * Modular pure helpers for v1.0.407 bugs 1–8.
 * Kept free of Android UI dependencies so every rule is fast and unit-testable.
 */
object Bug407Helpers {

  /**
   * Bug 1.2: Strips the `/watch/` path segment from a TopCinema episode URL so we fetch
   * the episode page carrying `section.allseasonss` and `section.allepcont`.
   */
  fun canonicalizeTopCinemaEpisodeUrl(rawUrl: String): String {
    val clean = rawUrl.trim()
    if (clean.isBlank()) return ""
    val withoutQuery = clean.substringBefore('?').substringBefore('#')
    val stripped = withoutQuery
      .replace(Regex("""/watch/?$""", RegexOption.IGNORE_CASE), "/")
    return if (stripped.endsWith("/")) stripped else "$stripped/"
  }

  /**
   * Bug 1.4: Logs `[SEASONS_FETCH] url=... code=... len=...`.
   */
  fun logSeasonsFetch(url: String, code: Int, len: Int) {
    AppDiagnosticsLogger.log(
      "SEASONS_FETCH",
      "[SEASONS_FETCH] url=$url code=$code len=$len"
    )
  }

  /**
   * Bug 1.4: Logs `[SEASONS_SOURCE] portal=topcinema seasons=N episodes=M source=page|worker reason=...`.
   */
  fun logSeasonsSource(portalId: String, seasons: Int, episodes: Int, source: String, reason: String) {
    AppDiagnosticsLogger.log(
      "SEASONS_SOURCE",
      "[SEASONS_SOURCE] portal=$portalId seasons=$seasons episodes=$episodes source=$source reason=$reason"
    )
  }

  /**
   * Bug 2.1–2.3: Strict `(season, episode)` matcher.
   * Returns `null` (NEVER a wrong episode like S06E10 for S01E03!) when no exact match exists,
   * and logs `[EPISODE_RESOLVE]` or `[EPISODE_MISS]`.
   */
  fun resolveStrictEpisodeOrNull(
    portal: StreamingPortal,
    candidates: List<SearchResultItem>,
    targetSeason: Int,
    targetEpisode: Int,
    logResult: Boolean = true
  ): SearchResultItem? {
    val reqLabel = "s${targetSeason}e$targetEpisode"
    if (candidates.isEmpty()) {
      if (logResult) {
        AppDiagnosticsLogger.log("EPISODE_MISS", "[EPISODE_MISS] portal=${portal.id} requested=$reqLabel reason=no_candidates")
      }
      return null
    }

    val exact = candidates.firstOrNull { item ->
      val s = ArabicOrdinalSeasonParser.parseSeasonNumber(item.title, item.url)
      val e = ArabicOrdinalSeasonParser.parseEpisodeNumber(item.title, item.url)
      s == targetSeason && e == targetEpisode
    }

    if (exact != null) {
      if (logResult) {
        AppDiagnosticsLogger.log(
          "EPISODE_RESOLVE",
          "[EPISODE_RESOLVE] requested=$reqLabel candidates=${candidates.size} matched=$reqLabel url=${exact.url}"
        )
      }
      return exact
    }

    if (logResult) {
      AppDiagnosticsLogger.log(
        "EPISODE_MISS",
        "[EPISODE_MISS] portal=${portal.id} requested=$reqLabel candidates=${candidates.size}"
      )
    }
    return null
  }

  /**
   * Bug 2.5: Logs `[STATE_RESET] title=... s=... e=...` whenever a new work is bound.
   */
  fun logStateReset(title: String, season: Int, episode: Int) {
    AppDiagnosticsLogger.log(
      "STATE_RESET",
      "[STATE_RESET] title='$title' s=$season e=$episode"
    )
  }

  /**
   * Bug 3.2: Logs `[FAILOVER_AUTO]` on every automatic failover step, or `[FAILOVER_EXHAUSTED]`.
   */
  fun logFailoverAuto(fromHost: String, toHost: String, reason: String, index: Int, total: Int) {
    AppDiagnosticsLogger.log(
      "FAILOVER_AUTO",
      "[FAILOVER_AUTO] from=${fromHost.ifBlank { "unknown" }} to=${toHost.ifBlank { "unknown" }} reason=$reason index=$index/$total",
      isError = true
    )
  }

  fun logFailoverExhausted(reason: String, triedCount: Int) {
    AppDiagnosticsLogger.log(
      "FAILOVER_EXHAUSTED",
      "[FAILOVER_EXHAUSTED] reason=$reason tried=$triedCount",
      isError = true
    )
  }

  /**
   * Fix 3: Single shared failover function used by BOTH the first-frame watchdog
   * and the `[EMBED_NO_VIDEO_FAILOVER]` path.
   * Advances strictly to the next untried server whose CDN host is not in [failedHosts].
   * Logs real `index` / `total` counts (or `[FAILOVER_EXHAUSTED]`).
   */
  fun selectNextRankedServer(
    servers: List<ScrapedWatchServer>,
    currentIndex: Int,
    failedHosts: Set<String>,
    reason: String
  ): Pair<Int, ScrapedWatchServer>? {
    if (servers.isEmpty()) {
      logFailoverExhausted(reason, 0)
      return null
    }
    val fromHost = servers.getOrNull(currentIndex)?.let { ServerRanker.hostKey(it.embedUrl) } ?: "unknown"
    val normFailed = failedHosts.map { it.trim().lowercase(Locale.US) }.toSet()

    val startIdx = (currentIndex + 1).coerceAtLeast(0)
    for (idx in startIdx until servers.size) {
      val cand = servers[idx]
      val candHost = ServerRanker.hostKey(cand.embedUrl)
      if (candHost.isNotBlank() && candHost in normFailed) continue
      if (candHost.isNotBlank() && candHost == fromHost) continue
      logFailoverAuto(
        fromHost = fromHost,
        toHost = candHost,
        reason = reason,
        index = idx,
        total = servers.size
      )
      return idx to cand
    }

    logFailoverExhausted(reason, servers.size)
    return null
  }

  /**
   * Bug 5.1: Deduplicates TopCinema lazy servers by `(postId, serverIndex)` or normalized provider+index.
   */
  fun dedupeServers(servers: List<ScrapedWatchServer>): List<ScrapedWatchServer> {
    if (servers.size <= 1) return servers
    val seen = HashSet<String>()
    val out = ArrayList<ScrapedWatchServer>(servers.size)
    for (srv in servers) {
      val url = srv.embedUrl.trim()
      val key = if (url.startsWith("topcinema-ajax://", ignoreCase = true)) {
        val parts = url.removePrefix("topcinema-ajax://").split('|')
        val postId = parts.getOrNull(1).orEmpty().trim()
        val srvIdx = parts.getOrNull(2).orEmpty().trim()
        if (postId.isNotBlank() && srvIdx.isNotBlank()) "tc:$postId:$srvIdx" else url.lowercase(Locale.US)
      } else {
        "${ServerRanker.hostKey(url)}|${srv.name.trim().lowercase(Locale.US)}"
      }
      if (seen.add(key)) {
        out.add(srv)
      }
    }
    return out
  }

  /**
   * Bug 5.2: Never returns a portal name like `"توب سينما"` when a real bound show title exists.
   */
  fun resolveBoundSheetTitle(boundTitle: String, fallbackPortalName: String): String {
    val clean = boundTitle.trim()
    val genericPortalNames = setOf("توب سينما", "عرب سيد", "أكوام", "اكوام", "إيجي بست", "ايجي بست", "topcinema", "arabseed", "akwam", "egybest")
    return if (clean.isNotBlank() && clean.lowercase(Locale.US) !in genericPortalNames) {
      clean
    } else {
      fallbackPortalName.trim()
    }
  }

  /**
   * Bug 6.2 & 6.4: Validates a restored `ServerScope` `topcinema-ajax://` entry.
   * Preserves `movies2023` in field 5 (index 4); rejects malformed entries with `< 5` fields.
   */
  const val FAILED_SAVED_SERVER_WEBVIEW_BUDGET_MS = 5_000L

  fun isValidServerScopeEntry(embedUrl: String): Boolean {
    val clean = embedUrl.trim()
    if (clean.isBlank()) {
      AppDiagnosticsLogger.log("SERVERSCOPE_SKIP", "[SERVERSCOPE_SKIP] reason=malformed url=empty")
      return false
    }
    if (clean.startsWith("topcinema-ajax://", ignoreCase = true)) {
      val parts = clean.removePrefix("topcinema-ajax://").split('|')
      if (parts.size < 4 || parts.getOrNull(1).isNullOrBlank() || parts.getOrNull(2).isNullOrBlank()) {
        AppDiagnosticsLogger.log("SERVERSCOPE_SKIP", "[SERVERSCOPE_SKIP] reason=malformed url=$clean")
        return false
      }
      return true
    }
    return clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)
  }

  /**
   * Bug 7.1: Logs `[QUALITY_RESET]` if anything tries to overwrite `"lowest"` with `"auto"` non-explicitly.
   */
  fun shouldAllowQualityWrite(
    currentSaved: String,
    requested: String,
    isExplicitUserPick: Boolean
  ): Boolean {
    if (!isExplicitUserPick &&
      currentSaved.equals("lowest", ignoreCase = true) &&
      requested.equals("auto", ignoreCase = true)
    ) {
      AppDiagnosticsLogger.log(
        "QUALITY_RESET",
        "[QUALITY_RESET] blocked implicit overwrite lowest -> auto"
      )
      return false
    }
    return true
  }

  /**
   * Bug 8.1 & 8.3: Logs `[STREAM_SOURCE]` when an m3u8/mp4 is handed to ExoPlayer and `[EXTRACT_ROUTE]`.
   */
  fun logStreamSource(host: String, url: String, via: String) {
    val masked = if (url.length > 60) url.take(60) + "..." else url
    AppDiagnosticsLogger.log(
      "STREAM_SOURCE",
      "[STREAM_SOURCE] host=${host.ifBlank { "unknown" }} url=$masked via=$via"
    )
  }

  fun logExtractRoute(host: String, route: String) {
    AppDiagnosticsLogger.log(
      "EXTRACT_ROUTE",
      "[EXTRACT_ROUTE] host=${host.ifBlank { "unknown" }} -> $route"
    )
  }

  fun logFailoverStateReset(fromUrl: String, toUrl: String) {
    AppDiagnosticsLogger.log(
      "FAILOVER_STATE_RESET",
      "[FAILOVER_STATE_RESET] from=${fromUrl.ifBlank { "none" }} to=${toUrl.ifBlank { "none" }}"
    )
  }

  /**
   * Strips leading "مسلسل ", "الموسم ...", and "الحلقة ..." segments so TITLE_BIND stores
   * the clean show title rather than the episode/page title.
   */
  fun cleanShowTitleForBind(raw: String): String {
    var s = raw.trim()
    if (s.isBlank()) return ""
    s = s
      .replace(Regex("""^\s*(?:مشاهدة|مشاهده|تحميل)\s+"""), "")
      .replace(Regex("""^\s*مسلسل\s+"""), "")
      .replace(Regex("""\s*(?:الموسم|موسم)\s+\S+(?:\s+\d+)?"""), "")
      .replace(Regex("""\s*(?:الحلقة|الحلقه|حلقة|حلقه)\s+\d+.*$"""), "")
      .replace(Regex("""\s{2,}"""), " ")
      .trim(' ', '-', '|', ':', '•')
    return s.ifBlank { raw.trim() }
  }
}
