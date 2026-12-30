package com.example.data

import com.example.model.ScrapedWatchServer
import java.net.URI
import java.util.Locale

/**
 * Pure-Kotlin helper for distinct-host failover selection, transient HTTP retry backoff,
 * and direct-embed WebView hijack protection. Kept free of Android framework dependencies
 * so it is fast and directly testable via JVM unit tests.
 */
object ServerFailoverSelector {

  private val TRANSIENT_HTTP_CODES = setOf(502, 503, 504, 429)
  private val PERMANENT_HTTP_CODES = setOf(403, 404, 410)

  private val VISIBLE_PLAYBACK_TOKENS = listOf("bingeapi.")

  fun isTransientHttpCode(statusCode: Int): Boolean = statusCode in TRANSIENT_HTTP_CODES

  fun isPermanentHttpCode(statusCode: Int): Boolean = statusCode in PERMANENT_HTTP_CODES

  fun isTransientError(reason: String, httpStatusCode: Int = 0): Boolean {
    if (isTransientHttpCode(httpStatusCode)) return true
    val l = reason.trim().lowercase(Locale.US)
    if (l.isBlank()) return false
    return l.contains("502") ||
      l.contains("503") ||
      l.contains("504") ||
      l.contains("429") ||
      l.contains("timeout") ||
      l.contains("sockettimeout") ||
      l.contains("eof") ||
      l.contains("reset") ||
      l.contains("stall")
  }

  fun isPermanentError(reason: String, httpStatusCode: Int = 0): Boolean {
    if (isPermanentHttpCode(httpStatusCode)) return true
    val l = reason.trim().lowercase(Locale.US)
    if (l.isBlank()) return false
    return l.contains("404") || l.contains("410") || l.contains("403")
  }

  /**
   * Returns retry backoff delay (ms) for transient HTTP errors (502, 503, 504, 429)
   * allowing up to 4 retries: 800ms, 1500ms, 2500ms, 3500ms.
   * Returns -1L when retries are exhausted (caller maps -1L to C.TIME_UNSET).
   */
  fun getRetryDelayMsForHttpStatus(statusCode: Int, errorCount: Int): Long {
    if (isPermanentHttpCode(statusCode)) return -1L
    if (isTransientHttpCode(statusCode)) {
      return when (errorCount) {
        1 -> 800L
        2 -> 1500L
        3 -> 2500L
        4 -> 3500L
        else -> -1L
      }
    }
    return Long.MIN_VALUE // Signal: use default policy
  }

  /**
   * Groups equivalent hostnames / mirror names into a shared family key so failover
   * always jumps to a genuinely different host family first.
   */
  fun extractHostFamilyKey(urlOrName: String): String? {
    val s = urlOrName.trim().lowercase(Locale.US)
    if (s.isBlank()) return null
    return when {
      s.contains("vidtube") || s.contains("videotube") || s.contains("cdn-video.xyz") -> "vidtube"
      s.contains("vidfast") -> "vidfast"
      s.contains("bingeapi") -> "bingeapi"
      s.contains("okstream") -> "okstream"
      s.contains("updown") -> "updown"
      s.contains("dood") || s.contains("d000d") || s.contains("d0o0d") -> "doodstream"
      s.contains("streamwish") || s.contains("swdyu") -> "streamwish"
      s.contains("vidhide") || s.contains("dhtpre") -> "vidhide"
      s.contains("voe.") || s.contains("voe ") || s == "voe" -> "voe"
      s.contains("filemoon") -> "filemoon"
      s.contains("akwam") || s.contains("ak.sv") -> "akwam"
      s.startsWith("http") -> {
        val host = runCatching { URI(s).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty() }.getOrDefault("")
        val parts = host.split('.').filter { it.isNotBlank() }
        if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host.ifBlank { null }
      }
      else -> null
    }
  }

  /**
   * Orders untried failover candidates so servers from distinct host families always come
   * before duplicates/mirrors sharing any failed host family.
   */
  fun orderCandidatesForFailover(
    candidates: List<ScrapedWatchServer>,
    failedFamilies: Set<String>,
    isDirectPreferred: (ScrapedWatchServer) -> Boolean = { it.isDirectEmbed }
  ): Pair<List<ScrapedWatchServer>, List<ScrapedWatchServer>> {
    if (candidates.isEmpty()) return emptyList<ScrapedWatchServer>() to emptyList()
    val distinctHostServers = if (failedFamilies.isNotEmpty()) {
      candidates.filter { srv ->
        val urlFam = extractHostFamilyKey(srv.embedUrl)
        val nameFam = extractHostFamilyKey(srv.name)
        (urlFam == null || !failedFamilies.contains(urlFam)) &&
          (nameFam == null || !failedFamilies.contains(nameFam))
      }
    } else {
      candidates
    }
    val sameFamilyServers = if (failedFamilies.isNotEmpty()) {
      candidates.filterNot { it in distinctHostServers }
    } else {
      emptyList()
    }
    val ordered = distinctHostServers.filter(isDirectPreferred) +
      distinctHostServers.filterNot(isDirectPreferred) +
      sameFamilyServers.filter(isDirectPreferred) +
      sameFamilyServers.filterNot(isDirectPreferred)
    return ordered to sameFamilyServers
  }

  /**
   * Returns true if a URL is a known visible-playback direct embed provider.
   */
  fun isVisiblePlaybackEmbedUrl(url: String): Boolean {
    val l = url.trim().lowercase(Locale.US)
    if (l.isBlank()) return false
    return VISIBLE_PLAYBACK_TOKENS.any { l.contains(it) }
  }

  private val NON_PROTECTED_EMBED_HOSTS = listOf(
    "vidtube",
    "videotube",
    "okstream",
    "updown",
    "dood",
    "d000d",
    "d0o0d",
    "byse",
    "streamwish",
    "swdyu",
    "vidhide",
    "dhtpre",
    "filemoon",
    "voe."
  )

  /**
   * Returns true ONLY for true protected visible-playback direct embed hosts.
   * TopCinema / Akwam / EgyBest embed servers MUST ALWAYS return false so WebView stream capture and
   * EMBED_NO_VIDEO auto-failover remain active.
   */
  fun isProtectedDirectEmbed(portalId: String, activeEmbedUrl: String): Boolean {
    val l = activeEmbedUrl.trim().lowercase(Locale.US)
    if (l.isNotBlank() && NON_PROTECTED_EMBED_HOSTS.any { l.contains(it) }) {
      return false
    }
    if (isVisiblePlaybackEmbedUrl(l)) return true
    return false
  }

  /**
   * Determines whether WebView stream hijacking (WebView-PostStart / WebView-Interceptor)
   * must be disabled so playback stays safely inside Turbo Stripped WebView.
   */
  fun shouldBlockWebViewStreamHijack(
    isDirectEmbed: Boolean,
    portalId: String,
    activeEmbedUrl: String,
    isVisiblePlayback: Boolean = false
  ): Boolean {
    if (isVisiblePlayback) return true
    if (isVisiblePlaybackEmbedUrl(activeEmbedUrl)) return true
    return isDirectEmbed && isProtectedDirectEmbed(portalId, activeEmbedUrl)
  }

  /**
   * Determines whether initial episode/movie load should run the unified direct-stream
   * extraction pipeline (Cloud /api/extract -> local host extractors) before falling back
   * to WebView. Mirrors manual SELECT_SERVER behavior for non-protected embed servers.
   */
  fun shouldAttemptDirectExtractionOnInitialLoad(
    serverUrl: String,
    portalId: String,
    hasDirectStreamAlready: Boolean,
    preferredServerDiffersFromDirect: Boolean,
    isDirectEmbed: Boolean = false
  ): Boolean {
    val trimmed = serverUrl.trim()
    if (trimmed.isBlank()) return false
    if (hasDirectStreamAlready && !preferredServerDiffersFromDirect) return false
    if (portalId.trim().equals("akwam", ignoreCase = true)) return false
    if (trimmed.startsWith("topcinema-ajax://", ignoreCase = true)) return true
    if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
      return false
    }
    if (shouldBlockWebViewStreamHijack(
        isDirectEmbed = isDirectEmbed,
        portalId = portalId,
        activeEmbedUrl = trimmed
      )
    ) {
      return false
    }
    return true
  }

  /**
   * Builds a host-scoped failed rendition key (`"$host|$mediaKey"`) so a dead CDN edge
   * (e.g. `serv-stream-cdn20.cdn-video.xyz`) NEVER blocks healthy sibling edges
   * (`serv-stream-cdn66.cdn-video.xyz`, `serv-stream-cdn42.cdn-video.xyz`).
   */
  fun hostScopedMediaKey(rawUrl: String, mediaKey: String): String {
    val cleanKey = mediaKey.trim().lowercase(Locale.US)
    if (cleanKey.isBlank()) return ""
    val host = runCatching {
      URI(rawUrl.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    }.getOrDefault(
      rawUrl.trim().lowercase(Locale.US).substringAfter("://", "").substringBefore('/').substringBefore('?').removePrefix("www.")
    )
    return if (host.isNotBlank()) "$host|$cleanKey" else cleanKey
  }

  /**
   * Selects the next distinct-host server to auto-failover to when WebView hits EMBED_NO_VIDEO.
   * Returns null when no untried servers remain or the server was already tried (preventing
   * `Byse <-> VideoTube` ping-pong loops).
   */
  fun selectNextServerOnEmbedNoVideo(
    currentServerUrl: String,
    currentServerName: String,
    isCurrentDirectEmbed: Boolean,
    portalId: String,
    allServers: List<ScrapedWatchServer>,
    failedServerUrls: Set<String>,
    failedServerNames: Set<String>,
    isDirectPreferred: (ScrapedWatchServer) -> Boolean = { it.isDirectEmbed }
  ): ScrapedWatchServer? {
    if (allServers.isEmpty()) return null
    if (portalId.trim().equals("akwam", ignoreCase = true)) return null
    if (shouldBlockWebViewStreamHijack(
        isDirectEmbed = isCurrentDirectEmbed,
        portalId = portalId,
        activeEmbedUrl = currentServerUrl
      )
    ) {
      return null
    }
    val normCurrentUrl = currentServerUrl.trim().lowercase(Locale.US)
    val normCurrentName = currentServerName.trim().lowercase(Locale.US)
    val failedFamilies = mutableSetOf<String>()
    extractHostFamilyKey(currentServerUrl)?.let { failedFamilies.add(it) }
    extractHostFamilyKey(currentServerName)?.let { failedFamilies.add(it) }

    val untried = allServers.filter { srv ->
      val normUrl = srv.embedUrl.trim().lowercase(Locale.US)
      val normName = srv.name.trim().lowercase(Locale.US)
      normUrl.isNotBlank() &&
        normUrl != normCurrentUrl &&
        !failedServerUrls.contains(normUrl) &&
        !(normName.isNotBlank() && failedServerNames.contains(normName)) &&
        !(normCurrentName.isNotBlank() && normName == normCurrentName)
    }
    if (untried.isEmpty()) return null
    val (ordered, _) = orderCandidatesForFailover(
      candidates = untried,
      failedFamilies = failedFamilies,
      isDirectPreferred = isDirectPreferred
    )
    return ordered.firstOrNull()
  }
}
