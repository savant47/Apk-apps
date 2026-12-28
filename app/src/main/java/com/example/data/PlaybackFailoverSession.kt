package com.example.data

import com.example.model.StreamingPortal

/**
 * Tracks sequential server & cross-portal failover progress for a single playback episode/movie
 * without losing playback position or repeating failed server URLs/portals.
 */
data class PlaybackFailoverSession(
  val episodeKey: String,
  val attemptNumber: Int = 0,
  val currentPortal: StreamingPortal,
  val triedServerUrls: Set<String> = emptySet(),
  val triedServerNames: Set<String> = emptySet(),
  val triedPortals: Set<StreamingPortal> = emptySet(),
  val failedRenditionKeys: Set<String> = emptySet(),
  val failedHosts: Set<String> = emptySet(),
  val resumePositionMs: Long = 0L,
  val webViewAttemptsInCurrentPortal: Int = 0,
  val isExhausted: Boolean = false
) {

  fun withNextAttempt(
    serverUrl: String = "",
    serverName: String = "",
    posMs: Long = resumePositionMs,
    incrementWebViewAttempt: Boolean = false
  ): PlaybackFailoverSession {
    val normUrl = serverUrl.trim().lowercase()
    val normName = serverName.trim().lowercase()
    return copy(
      attemptNumber = attemptNumber + 1,
      triedServerUrls = if (normUrl.isNotBlank()) triedServerUrls + normUrl else triedServerUrls,
      triedServerNames = if (normName.isNotBlank()) triedServerNames + normName else triedServerNames,
      resumePositionMs = maxOf(resumePositionMs, posMs.coerceAtLeast(0L)),
      webViewAttemptsInCurrentPortal = if (incrementWebViewAttempt) {
        webViewAttemptsInCurrentPortal + 1
      } else {
        webViewAttemptsInCurrentPortal
      }
    )
  }

  fun withFailedHost(host: String): PlaybackFailoverSession {
    val normHost = host.trim().lowercase().removePrefix("www.")
    return if (normHost.isNotBlank()) copy(failedHosts = failedHosts + normHost) else this
  }

  /**
   * Returns true if the normalized host extracted from [urlOrHost] is already recorded in [failedHosts].
   * Ensures failover never retries another server (e.g. VidTube vs VideoTube) that resolves to the same host.
   */
  fun isHostFailed(urlOrHost: String): Boolean {
    val norm = urlOrHost.trim().lowercase().removePrefix("www.")
    if (norm.isBlank() || failedHosts.isEmpty()) return false
    val host = if (norm.contains("://")) {
      runCatching { java.net.URI(norm).host?.lowercase()?.removePrefix("www.").orEmpty() }.getOrDefault("")
    } else {
      norm.substringBefore('/').substringBefore(':')
    }
    return host.isNotBlank() && failedHosts.contains(host)
  }

  fun advanceToPortal(nextPortal: StreamingPortal, posMs: Long = resumePositionMs): PlaybackFailoverSession {
    return copy(
      attemptNumber = attemptNumber + 1,
      currentPortal = nextPortal,
      triedPortals = triedPortals + currentPortal + nextPortal,
      resumePositionMs = maxOf(resumePositionMs, posMs.coerceAtLeast(0L)),
      webViewAttemptsInCurrentPortal = 0
    )
  }

  companion object {
    const val MAX_WEBVIEW_ATTEMPTS_PER_PORTAL = 5
    const val RAM_RECLAIM_DELAY_MS = 250L

    val CROSS_PORTAL_FAILOVER_ORDER: List<StreamingPortal> = listOf(
      StreamingPortal.TOP_CINEMA,
      StreamingPortal.AKWAM,
      StreamingPortal.EGYBEST,
      StreamingPortal.WATCH_SERIES
    )

    fun enabledSourceOrder(): List<StreamingPortal> {
      return CROSS_PORTAL_FAILOVER_ORDER.filter { it.isEnabled }
    }

    fun logAttempt(portal: StreamingPortal, serverName: String, outcome: String) {
      AppDiagnosticsLogger.log(
        "SOURCE_ORDER",
        "[SOURCE_ORDER] portal=${portal.id} server=${serverName.ifBlank { "-" }} outcome=$outcome"
      )
    }

    fun nextUntriedPortal(session: PlaybackFailoverSession): StreamingPortal? {
      val alreadyTried = session.triedPortals + session.currentPortal
      return CROSS_PORTAL_FAILOVER_ORDER.firstOrNull { portal ->
        portal.isEnabled && portal !in alreadyTried
      }
    }
  }
}
