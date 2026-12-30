package com.example.model

import java.net.URLEncoder

const val AKWAM_BASE_URL = "https://akwam.ss"

enum class StreamingPortal(
  val id: String,
  var displayNameArabic: String,
  var displayNameEnglish: String,
  var homeUrl: String,
  var searchBaseUrl: String,
  val description: String,
  var isEnabled: Boolean = true,
  val sourceType: SourceType = SourceType.GENERAL
) {
  TOP_CINEMA(
    id = "topcinema",
    displayNameArabic = "توب سينما",
    displayNameEnglish = "TopCinema",
    homeUrl = "https://topcineema.co/home1/?",
    searchBaseUrl = "https://topcineema.co/search/?query=",
    description = "أفلام، مسلسلات، عروض، وأنيمي بجودة عالية وسيرفرات سريعة"
  ),
  EGYBEST(
    id = "egbest",
    displayNameArabic = "إيجي بست",
    displayNameEnglish = "EgyBest",
    homeUrl = "https://egybesttv.net/",
    searchBaseUrl = "https://egybesttv.net/?s=",
    description = "أفلام ومسلسلات إيجي بست بقراءة HTTP مباشرة بدون WebView",
    isEnabled = true
  ),
  AKWAM(
    id = "akwam",
    displayNameArabic = "أكوام",
    displayNameEnglish = "Akwam",
    homeUrl = AKWAM_BASE_URL,
    searchBaseUrl = "$AKWAM_BASE_URL/search?q=",
    description = "مكتبة أكوام للأفلام والمسلسلات العربية والأجنبية بروابط مباشرة سريعة",
    isEnabled = true
  ),
  ARABSEED(
    id = "arabseed",
    displayNameArabic = "عرب سيد",
    displayNameEnglish = "ArabSeed",
    homeUrl = "https://myseed.sbs",
    searchBaseUrl = "https://myseed.sbs/find/?word=",
    description = "عرب سيد (ماي سيد) للأفلام والمسلسلات العربية والأجنبية المترجمة",
    isEnabled = true
  ),
  LAROZA(
    id = "laroza",
    displayNameArabic = "لاروزا",
    displayNameEnglish = "LaRoza",
    homeUrl = "https://llaroza.boats/home.24",
    searchBaseUrl = "https://llaroza.boats/search.php?keywords=",
    description = "أفلام ومسلسلات عربية وأجنبية مترجمة وحصرية بجودة عالية وسيرفرات سريعة جداً"
  ),
  PORTAL_5(
    id = "portal5",
    displayNameArabic = "مصدر مخصص 2",
    displayNameEnglish = "Custom Portal 2",
    homeUrl = "",
    searchBaseUrl = "",
    description = "مصدر مخصص إضافي يمكنك برمجته وتعديله بالكامل من الإعدادات",
    isEnabled = false
  );

  fun buildSearchUrl(query: String): String {
    val cleanQuery = query.trim()
    val normalized = cleanQuery.replace("([a-z])([A-Z])".toRegex(), "$1 $2").trim()
    val finalQuery = if (!normalized.contains(" ") && normalized.length >= 6 && normalized.startsWith("mob", ignoreCase = true)) {
      normalized.substring(0, 3) + " " + normalized.substring(3)
    } else {
      normalized
    }
    val encoded = try {
      URLEncoder.encode(finalQuery, "UTF-8")
    } catch (_: Exception) {
      finalQuery.replace(" ", "+")
    }
    return when (this) {
      TOP_CINEMA -> {
        val base = homeUrl.substringBefore("/home")
        "$base/search/?query=$encoded&type=all"
      }
      AKWAM -> {
        val base = homeUrl.trimEnd('/').ifBlank { AKWAM_BASE_URL }
        "$base/search?q=$encoded"
      }
      ARABSEED -> {
        val base = homeUrl.trimEnd('/').ifBlank { "https://myseed.sbs" }
        "$base/find/?word=$encoded"
      }
      EGYBEST -> {
        val base = homeUrl.trimEnd('/').ifBlank { "https://egybesttv.net" }
        "$base/?s=$encoded"
      }
      LAROZA -> {
        "${homeUrl.substringBefore("/home")}/search.php?keywords=$encoded"
      }
      PORTAL_5 -> {
        if (searchBaseUrl.isNotBlank()) {
          if (searchBaseUrl.contains("%s")) searchBaseUrl.replace("%s", encoded) else "$searchBaseUrl$encoded"
        } else {
          "${homeUrl.trimEnd('/')}/search/$encoded"
        }
      }
    }
  }

  companion object {
    private val remotePortalHosts = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun effectiveBaseUrl(portal: StreamingPortal): String {
      val fallback = when (portal) {
        TOP_CINEMA -> "https://topcineema.co"
        AKWAM -> AKWAM_BASE_URL
        ARABSEED -> "https://myseed.sbs"
        EGYBEST -> "https://egybesttv.net"
        LAROZA -> "https://llaroza.boats"
        PORTAL_5 -> ""
      }
      val raw = portal.homeUrl.trim()
      if (!raw.startsWith("http", ignoreCase = true)) return fallback
      return try {
        val uri = java.net.URI(raw)
        if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
          val portPart = if (uri.port > 0) ":${uri.port}" else ""
          "${uri.scheme}://${uri.host}$portPart"
        } else {
          fallback
        }
      } catch (_: Exception) {
        fallback
      }
    }

    fun fromIdOrNull(id: String): StreamingPortal? {
      return when (id.trim().lowercase()) {
        "topcinema", "top_cinema", "top-cinema", "watchseries", "fmovies", "flixer", "spacepowerfan" -> TOP_CINEMA
        "laroza" -> LAROZA
        "akwam", "akwam.ss", "ak.sv" -> AKWAM
        "arabseed", "myseed", "myseed.sbs" -> ARABSEED
        "egbest", "egybest", "egybesttv.net" -> EGYBEST
        "portal5" -> PORTAL_5
        else -> null
      }
    }

    fun applyRemotePortalUrl(
      portalKey: String,
      rawUrl: String,
      searchUrlOverride: String = ""
    ): Boolean {
      val portal = fromIdOrNull(portalKey) ?: return false
      val trimmed = rawUrl.trim()
      if (!trimmed.startsWith("https://", ignoreCase = true)) return false
      val normalized = "https://" + trimmed.substring("https://".length).trimEnd('/')
      val uri = try { java.net.URI(normalized) } catch (_: Exception) { return false }
      val host = uri.host?.lowercase()?.removePrefix("www.").orEmpty()
      if (host.isBlank() || !uri.scheme.equals("https", ignoreCase = true)) return false
      val portPart = if (uri.port > 0) ":${uri.port}" else ""
      val origin = "https://${uri.host}$portPart"
      val hasCustomPath = !uri.path.isNullOrBlank() && uri.path != "/"

      remotePortalHosts[portal.id] = host
      val trimmedSearch = searchUrlOverride.trim()
      val cleanSearchOverride = if (trimmedSearch.startsWith("https://", ignoreCase = true)) {
        "https://" + trimmedSearch.substring("https://".length).trimEnd('/')
      } else {
        ""
      }
      when (portal) {
        TOP_CINEMA -> {
          portal.homeUrl = if (hasCustomPath) normalized else "$origin/home1/?"
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/search/?query=" }
        }
        AKWAM -> {
          portal.homeUrl = origin
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/search?q=" }
        }
        ARABSEED -> {
          portal.homeUrl = origin
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/find/?word=" }
        }
        EGYBEST -> {
          portal.homeUrl = if (hasCustomPath) normalized else "$origin/home/"
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/home/?q=" }
        }
        LAROZA -> {
          portal.homeUrl = if (hasCustomPath) normalized else "$origin/home.24"
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/search.php?keywords=" }
        }
        PORTAL_5 -> {
          portal.homeUrl = normalized
          portal.searchBaseUrl = cleanSearchOverride.ifBlank { "$origin/search/" }
          portal.isEnabled = true
        }
      }
      return true
    }

    fun fromUrl(url: String): StreamingPortal {
      val lower = url.lowercase()
      val urlHost = try {
        java.net.URI(url.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
      } catch (_: Exception) {
        lower.substringAfter("://").substringBefore("/").removePrefix("www.")
      }
      if (urlHost.isNotBlank()) {
        for (portal in values()) {
          val remoteHost = remotePortalHosts[portal.id]
          if (!remoteHost.isNullOrBlank() && (urlHost == remoteHost || urlHost.endsWith(".$remoteHost"))) {
            return portal
          }
        }
      }
      return if (lower.contains("laroza") || lower.contains("llaroza") || lower.contains("roza")) {
        LAROZA
      } else if (lower.contains("akwam") || lower.contains("ak.sv")) {
        AKWAM
      } else if (lower.contains("myseed") || lower.contains("arabseed")) {
        ARABSEED
      } else if (PORTAL_5.isEnabled && PORTAL_5.homeUrl.isNotBlank() && lower.contains(PORTAL_5.homeUrl.substringAfter("://").substringBefore("/").lowercase())) {
        PORTAL_5
      } else {
        TOP_CINEMA
      }
    }

    fun fromId(id: String): StreamingPortal {
      return fromIdOrNull(id) ?: TOP_CINEMA
    }

    private val embedHostKeywords = listOf(
      "vidlink.", "vidsrc.", "2embed.", "multiembed.", "autoembed.", "superembed.",
      "vidtube.", "streamwish.", "filemoon.", "filelions.", "mixdrop.", "lulustream.",
      "luluvdo.", "dood.", "d000d.", "ds2play.", "streamtape.", "mp4upload.",
      "uqload.", "upstream.", "voe.", "earnvids.", "vidshare.", "vidfast.",
      "videasy.", "vidrock.", "vidup.", "vidcore.", "vidzee.", "rabbitstream.",
      "sbplay.", "embedsito.", "embedwish.", "streamhg.", "streamhide.",
      "megamax.", "firestream.", "updown.", "byse.", "cdn-video.", "hakunaymatata.",
      "flooderrr.", "smashystream.", "apiplayer.", "yapgrid.", "peachify.", "xpass.",
      "ok.ru", "odnoklassniki.", "dailymotion.", "dai.ly", "vidmoly.",
      "mega.nz", "gofile.io", "4shared.", "vk.com", "scdns."
    )

    /**
     * Returns true if the URL is a third-party embed iframe, lazy AJAX token, or direct stream
     * that must NEVER be saved into Watch History as a portal watch page or have `/watch/` appended.
     */
    fun isEmbedIframeUrl(url: String): Boolean {
      val trimmed = url.trim()
      if (trimmed.isBlank()) return false
      val lower = trimmed.lowercase()
      if (lower.startsWith("topcinema-ajax://")) return true
      val pathOnly = lower.substringBefore('?').substringBefore('#')
      if (pathOnly.endsWith(".m3u8") ||
        pathOnly.endsWith(".mp4") ||
        pathOnly.endsWith(".mpd") ||
        lower.contains("/video-embed-page") ||
        lower.contains("/video_player") ||
        lower.contains("player_token=")
      ) return true
      val host = try {
        java.net.URI(trimmed).host?.lowercase() ?: ""
      } catch (_: Exception) {
        lower.substringAfter("://").substringBefore("/")
      }
      if (embedHostKeywords.any { host.contains(it) }) return true
      val isKnownPortalHost = values().any { portal -> belongsToPortalDomain(trimmed, portal) }
      if (!isKnownPortalHost && (lower.contains("/embed-") || lower.contains("/embed/") || lower.contains("/v2/embed/"))) {
        return true
      }
      return false
    }

    /**
     * Rejects any URL whose decoded path or query is a search, listing, category, tag, trend,
     * contact, or home page on ANY portal so non-title URLs are never opened as a title.
     */
    fun isNonTitleListingOrSearchUrl(rawUrl: String): Boolean {
      val trimmed = rawUrl.trim()
      if (!trimmed.startsWith("http", ignoreCase = true)) return true
      val lower = trimmed.lowercase()
      val queryPart = lower.substringAfter('?', "").substringBefore('#')
      if (queryPart.contains("s=") || queryPart.contains("query=") || queryPart.startsWith("q=") || queryPart.contains("&q=")) {
        return true
      }
      val rawPath = trimmed.substringAfter("://", "")
        .substringAfter("/", "")
        .substringBefore('?')
        .substringBefore('#')
      val decodedPath = try {
        java.net.URLDecoder.decode(rawPath, "UTF-8")
      } catch (_: Throwable) {
        rawPath
      }.trim('/').lowercase()
      if (decodedPath.isBlank()) return true
      val blockedExact = setOf(
        "home", "home1", "search", "trends", "trending", "categories", "category",
        "genres", "genre", "tags", "tag", "movies", "series", "tv", "anime",
        "contact", "contact-us", "about", "privacy", "dmca", "list", "lists",
        "recent", "latest", "popular", "top", "browse"
      )
      if (decodedPath in blockedExact) return true
      val blockedPrefixes = listOf(
        "search/", "category/", "categories/", "genre/", "genres/", "tag/", "tags/",
        "trends/", "contact", "home/", "home1/", "list/", "lists/", "browse/"
      )
      return blockedPrefixes.any { decodedPath.startsWith(it) }
    }

    /**
     * Verifies the URL belongs to [portal] and points to a real title page (not a search,
     * listing, category, or home page).
     */
    fun isRealTitleUrl(rawUrl: String, portal: StreamingPortal): Boolean {
      if (isNonTitleListingOrSearchUrl(rawUrl)) return false
      if (portal == EGYBEST) {
        return com.example.data.EgyBestClient.isRealTitleUrl(rawUrl)
      }
      return belongsToPortalDomain(rawUrl, portal)
    }

    /**
     * Checks whether the URL host actually belongs to the specified streaming portal.
     */
    fun belongsToPortalDomain(url: String, portal: StreamingPortal): Boolean {
      val trimmed = url.trim()
      if (!trimmed.startsWith("http", ignoreCase = true)) return false
      val host = try {
        java.net.URI(trimmed).host?.lowercase()?.removePrefix("www.") ?: ""
      } catch (_: Exception) {
        trimmed.lowercase().substringAfter("://").substringBefore("/").removePrefix("www.")
      }
      if (host.isBlank()) return false
      val remoteHost = remotePortalHosts[portal.id]
      if (!remoteHost.isNullOrBlank() && (host == remoteHost || host.endsWith(".$remoteHost"))) {
        return true
      }
      val liveHost = try {
        java.net.URI(portal.homeUrl.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
      } catch (_: Exception) {
        ""
      }
      if (liveHost.isNotBlank() && (host == liveHost || host.endsWith(".$liveHost"))) {
        return true
      }
      return when (portal) {
        TOP_CINEMA -> host.contains("topcinema") || host.contains("topcineema")
        AKWAM -> host.contains("akwam") || host.contains("ak.sv")
        ARABSEED -> host.contains("myseed") || host.contains("arabseed")
        EGYBEST -> host.contains("egbest") || host.contains("egybest")
        LAROZA -> host.contains("laroza") || host.contains("llaroza") || host.contains("larooza")
        PORTAL_5 -> {
          val customHost = portal.homeUrl.substringAfter("://").substringBefore("/").lowercase()
          portal.isEnabled && customHost.isNotBlank() && host.contains(customHost)
        }
      }
    }

    /**
     * Safely normalizes a watch URL without EVER appending `/watch/` to embed iframes
     * or non-TopCinema domains. Also repairs legacy corrupted embed URLs ending with `/watch/`.
     */
    fun sanitizePortalWatchUrl(rawUrl: String, portal: StreamingPortal): String {
      val liveTopCinemaHost = try {
        java.net.URI(effectiveBaseUrl(TOP_CINEMA)).host?.takeIf { it.isNotBlank() } ?: "topcineema.co"
      } catch (_: Exception) {
        "topcineema.co"
      }
      var clean = rawUrl.trim()
        .replace("topcinema.site", liveTopCinemaHost)
        .replace("video.php?vid=", "play.php?vid=")

      if (isEmbedIframeUrl(clean)) {
        // Strip accidental trailing /watch or /watch/ appended by older app versions to embed URLs
        if (clean.endsWith("/watch/", ignoreCase = true)) {
          clean = clean.dropLast("/watch/".length)
        } else if (clean.endsWith("/watch", ignoreCase = true)) {
          clean = clean.dropLast("/watch".length)
        }
        return clean
      }

      if (portal == TOP_CINEMA &&
        belongsToPortalDomain(clean, TOP_CINEMA) &&
        !clean.contains("/watch") &&
        !clean.contains("/search") &&
        !clean.contains("/series/") &&
        !clean.contains("/home") &&
        !clean.contains("/category/")
      ) {
        clean = "${clean.trimEnd('/')}/watch/"
      }
      return clean
    }
  }
}

data class Bookmark(
  val id: String,
  val title: String,
  val url: String,
  val portal: StreamingPortal,
  val timestamp: Long = System.currentTimeMillis(),
  val preferredServerName: String = ""
)

data class HistoryEntry(
  val id: String,
  val title: String,
  val url: String,
  val portal: StreamingPortal,
  val timestamp: Long = System.currentTimeMillis(),
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  val isSeries: Boolean = false,
  val serverName: String = "",
  val serverIndex: Int = -1,
  val serverEmbedUrl: String = "",
  val qualityId: String = "",
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val fromTraktSync: Boolean = false,
  val traktPlaybackId: Long = 0L,
  val traktProgressPercent: Float = 0f,
  val traktRuntimeMinutes: Int = 0,
  val tmdbId: Int = 0,
  val originalTitle: String = "",
  val year: String = ""
) {
  val portalId: String get() = portal.id
  val watchUrl: String get() = url
  val season: Int get() = seasonNumber
  val episode: Int get() = episodeNumber
}

enum class ControlMode {
  DPAD_NAV,
  VIRTUAL_MOUSE
}

enum class AppMainTab {
  BROWSER,
  ASSER_TV,
  TRAKT,
  MATCHES
}

data class QuickWebSite(
  val id: String,
  val titleArabic: String,
  val titleEnglish: String,
  val url: String,
  val accentColorHex: Long
)

object SmartOmniboxResolver {
  fun resolveInputToUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isBlank()) return "https://www.google.com"
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
      return trimmed
    }
    // Check if it looks like a valid domain or URL without spaces
    val domainRegex = "^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(/.*)?$".toRegex()
    if (!trimmed.contains(" ") && domainRegex.matches(trimmed)) {
      return "https://$trimmed"
    }
    return buildGoogleSearchUrl(trimmed)
  }

  fun buildGoogleSearchUrl(query: String): String {
    val clean = query.trim()
    if (clean.isBlank()) return "https://www.google.com"
    val encoded = try {
      URLEncoder.encode(clean, "UTF-8")
    } catch (_: Exception) {
      clean.replace(" ", "+")
    }
    return "https://www.google.com/search?q=$encoded"
  }
}

