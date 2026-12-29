package com.example.data

import java.util.Locale

/**
 * Detects dead/removed portal domains (such as legacy `watchseries.bar` entries persisted
 * in Watch History, Resume, Search History, or Trakt items) so they are purged/re-resolved
 * instead of being opened under another portal name.
 */
object DeadUrlSanitizer {
  private val DEAD_DOMAIN_TOKENS = listOf(
    "watchseries.bar",
    "watchseries.",
    "fmovies",
    "flixer.gd",
    "spacepowerfan"
  )

  fun isDeadPortalUrl(rawUrl: String?): Boolean {
    if (rawUrl.isNullOrBlank()) return false
    val lower = rawUrl.trim().lowercase(Locale.US)
    return DEAD_DOMAIN_TOKENS.any { lower.contains(it) }
  }

  /**
   * Returns empty string when [rawUrl] points to a removed/dead domain.
   */
  fun sanitizeOrEmpty(rawUrl: String?): String {
    if (rawUrl.isNullOrBlank()) return ""
    return if (isDeadPortalUrl(rawUrl)) "" else rawUrl.trim()
  }
}
