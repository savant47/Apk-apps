package com.example.data

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Filters, scores, and tracks per-URL HTTP request headers for intercepted stream candidates.
 * - Rejects ad/analytics hosts and download hosts (/downloadz, up-4ever, etc.).
 * - Scores master.m3u8 highest, then index-v1-a1.m3u8, then other m3u8, then mpd/webm, then mp4, then raw ts.
 * - Keeps a bounded per-URL header map so network-layer captures retain their original request headers.
 */
object StreamCandidateScorer {
  private const val MAX_HEADER_ENTRIES = 128

  private val AD_AND_ANALYTICS_HOSTS = listOf(
    "doubleclick", "googlesyndication", "google-analytics", "googletagmanager",
    "histats", "popads", "popcash", "adsterra", "propellerads", "exoclick",
    "juicyads", "trafficjunky", "yandex.ru/metrika", "mc.yandex", "hotjar",
    "clarity.ms", "taboola", "outbrain", "mgid", "revcontent", "adnxs"
  )

  private val DOWNLOAD_HOST_TOKENS = listOf(
    "/downloadz", "up-4ever", "up4ever", "mediafire.com", "mega.nz",
    "drive.google.com/uc", "userscloud", "zippyshare", "1fichier.com",
    "rapidgator", "nitroflare", "turbobit", "ddownload", "filefactory"
  )

  private val urlHeadersMap = ConcurrentHashMap<String, Map<String, String>>()

  fun isBlockedAdUrl(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    return AD_AND_ANALYTICS_HOSTS.any { lower.contains(it) }
  }

  fun isBlockedDownloadUrl(url: String): Boolean {
    val lower = url.lowercase(Locale.US)
    return DOWNLOAD_HOST_TOKENS.any { lower.contains(it) }
  }

  fun isCandidateAllowed(url: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
      return false
    }
    return !isBlockedAdUrl(url) && !isBlockedDownloadUrl(url)
  }

  /**
   * Returns a priority score for a stream candidate URL. Higher is better.
   *master.m3u8 (100) > index-v1-a1.m3u8 (80) > other m3u8 (60) > mpd/webm (45) > mp4 (30) > ts (10)
   */
  fun scoreCandidate(url: String): Int {
    if (!isCandidateAllowed(url)) return -1
    val lower = url.lowercase(Locale.US)
    val path = lower.substringBefore('?').substringBefore('#')
    return when {
      path.endsWith("master.m3u8") || lower.contains("master.m3u8") -> 100
      path.endsWith("index-v1-a1.m3u8") || lower.contains("index-v1-a1.m3u8") -> 80
      path.endsWith(".m3u8") || lower.contains(".m3u8") || lower.contains("/m3u8") ||
        lower.contains("playlist") || lower.contains("manifest") || lower.contains("/hls/") -> 60
      path.endsWith(".mpd") || path.endsWith(".webm") -> 45
      path.endsWith(".mp4") || lower.contains(".mp4") || lower.contains("videoplayback") -> 30
      path.endsWith(".ts") -> 10
      else -> 0
    }
  }

  fun recordHeaders(url: String, headers: Map<String, String>) {
    if (url.isBlank() || headers.isEmpty()) return
    if (urlHeadersMap.size >= MAX_HEADER_ENTRIES) {
      val firstKey = urlHeadersMap.keys().takeIf { it.hasMoreElements() }?.nextElement()
      if (firstKey != null) urlHeadersMap.remove(firstKey)
    }
    val existing = urlHeadersMap[url]
    if (existing == null) {
      urlHeadersMap[url] = headers.toMap()
    } else {
      val merged = LinkedHashMap<String, String>(existing)
      for ((k, v) in headers) {
        if (v.isNotBlank() && !merged.containsKey(k)) {
          merged[k] = v
        }
      }
      urlHeadersMap[url] = merged
    }
  }

  fun getMergedHeaders(url: String, incoming: Map<String, String>): Map<String, String> {
    val cached = urlHeadersMap[url] ?: return incoming
    if (incoming.isEmpty()) return cached
    val merged = LinkedHashMap<String, String>(cached)
    for ((k, v) in incoming) {
      if (v.isNotBlank()) merged[k] = v
    }
    return merged
  }

  fun clear() {
    urlHeadersMap.clear()
  }
}
