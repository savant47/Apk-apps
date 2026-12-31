package com.example.model

import com.example.data.AppDiagnosticsLogger
import java.net.URI
import java.util.Locale

enum class ResolutionStatus {
  IDLE,
  SEARCHING,
  SCRAPING,
  READY,
  EMPTY,
  FAILED
}

data class ServerEntry(
  val id: String,
  val name: String,
  val embedUrl: String,
  val sourcePortal: StreamingPortal,
  val requestId: Long,
  val qualityLabel: String = "Auto HD",
  val isDirectEmbed: Boolean = true,
  val directStreamUrl: String = ""
) {
  fun toScrapedWatchServer(): ScrapedWatchServer = ScrapedWatchServer(
    id = id,
    name = name,
    embedUrl = embedUrl,
    qualityLabel = qualityLabel,
    isDirectEmbed = isDirectEmbed,
    directStreamUrl = directStreamUrl
  )
}

data class EpisodeEntry(
  val seasonNumber: Int,
  val episodeNumber: Int,
  val title: String,
  val url: String
) {
  fun toScrapedEpisodeItem(): ScrapedEpisodeItem = ScrapedEpisodeItem(
    episodeNumber = episodeNumber,
    title = title,
    url = url,
    seasonNumber = seasonNumber
  )
}

data class PortalResolution(
  val portal: StreamingPortal,
  val status: ResolutionStatus = ResolutionStatus.IDLE,
  val pageUrl: String? = null,
  val servers: List<ServerEntry> = emptyList(),
  val episodes: List<EpisodeEntry> = emptyList(),
  val requestId: Long = 0L,
  val error: String? = null
) {
  companion object {
    val DEFAULT_FALLBACK_ORDER: List<StreamingPortal> = listOf(
      StreamingPortal.TOP_CINEMA,
      StreamingPortal.ARABSEED,
      StreamingPortal.AKWAM,
      StreamingPortal.EGYBEST
    )

    /**
     * Single shared availability formatter for both WorkDetailScreen and PrePlayConfirmSheet.
     * Never reports "غير متوفر" for a portal with at least one resolved server.
     */
    fun formatAvailabilityLabel(portal: StreamingPortal, serverCount: Int, reason: String = ""): String {
      if (serverCount > 0) {
        return "${portal.displayNameArabic}: متوفر ($serverCount)"
      }
      val r = reason.trim().lowercase(Locale.US)
      val statusText = when {
        r.contains("unsupported") -> "غير مدعوم"
        r.contains("wrong_season") || r.contains("الموسم") -> "الموسم غير موجود"
        r.contains("no_results") || r.contains("not_on_site") || r.contains("parse_empty") -> "لا نتائج"
        else -> "غير متوفر"
      }
      return "${portal.displayNameArabic}: $statusText"
    }

    private val DEAD_THIRD_PARTY_IFRAME_HOSTS = listOf(
      "bingeapi",
      "vidfast",
      "vidlink",
      "flixer",
      "2embed",
      "superembed",
      "multiembed"
    )

    fun extractHost(url: String): String {
      return try {
        URI(url.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
      } catch (_: Throwable) {
        url.lowercase(Locale.US).substringAfter("://", "").substringBefore("/").removePrefix("www.")
      }
    }

    fun isDeadThirdPartyHost(urlOrHost: String): Boolean {
      val host = if (urlOrHost.contains("://")) extractHost(urlOrHost) else urlOrHost.lowercase(Locale.US)
      if (host.isBlank()) return true
      return DEAD_THIRD_PARTY_IFRAME_HOSTS.any { dead ->
        host == dead || host.contains("$dead.") || host.startsWith("$dead-")
      }
    }

    /**
     * Validates that a [ServerEntry] strictly belongs to [targetPortal] and is not
     * a known dead third-party iframe host. Logs `[PORTAL_STATE_LEAK]` on mismatch.
     */
    fun validateServerForPortal(server: ServerEntry, targetPortal: StreamingPortal): Boolean {
      val host = extractHost(server.embedUrl)
      if (server.sourcePortal != targetPortal || isDeadThirdPartyHost(host)) {
        AppDiagnosticsLogger.log(
          "PORTAL_STATE_LEAK",
          "[PORTAL_STATE_LEAK] portal=${targetPortal.id} serverPortal=${server.sourcePortal.id} host=${host.ifBlank { "unknown" }}",
          isError = true
        )
        return false
      }
      return true
    }
  }
}
