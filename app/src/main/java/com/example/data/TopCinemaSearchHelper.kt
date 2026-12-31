package com.example.data

import com.example.model.SearchResultItem
import com.example.model.StreamingPortal
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLDecoder
import java.util.UUID

/**
 * Pure helper for TopCinema search redirect caching and HTML parsing (Part E).
 */
object TopCinemaSearchHelper {
  @Volatile
  private var cachedResolvedOrigin: String = ""

  fun getEffectiveBaseUrl(fallbackBase: String): String {
    val cached = cachedResolvedOrigin.trim().trimEnd('/')
    return if (cached.startsWith("http", ignoreCase = true)) cached else fallbackBase.trimEnd('/')
  }

  fun cacheResolvedOriginFromUrl(finalUrl: String) {
    val origin = extractOrigin(finalUrl)
    if (origin.startsWith("http", ignoreCase = true)) {
      cachedResolvedOrigin = origin
    }
  }

  fun clearCachedOrigin() {
    cachedResolvedOrigin = ""
  }

  fun extractOrigin(url: String): String {
    return try {
      val uri = URI(url.trim())
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        val port = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$port"
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  fun resolveRelative(origin: String, raw: String): String {
    val clean = raw.trim()
    return when {
      clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) -> clean
      clean.startsWith("//") -> "https:$clean"
      clean.startsWith("/") -> "${origin.trimEnd('/')}$clean"
      else -> "${origin.trimEnd('/')}/$clean"
    }
  }

  /**
   * Pure fixture-testable TopCinema search HTML parser.
   */
  fun parseSearchHtml(html: String, baseUrl: String): List<SearchResultItem> {
    if (html.isBlank()) return emptyList()
    val doc = Jsoup.parse(html, baseUrl)
    val liveOrigin = extractOrigin(baseUrl).ifBlank { baseUrl.trimEnd('/') }
    val seenUrls = HashSet<String>()
    val out = ArrayList<SearchResultItem>()
    val candidates = doc.select("div.Small--Box, article, a.recent--block")

    for (el in candidates) {
      val anchor = if (el.tagName().equals("a", ignoreCase = true)) el else el.selectFirst("a[href]") ?: continue
      val rawLink = anchor.attr("href").trim()
      if (rawLink.isBlank() || rawLink.startsWith("#") || rawLink.startsWith("javascript:")) continue
      if (rawLink.contains("/recent/") || rawLink.contains("/category/") || rawLink.contains("/tag/") || rawLink.contains("/page/")) continue

      val rawTitle = anchor.attr("title").trim()
        .ifBlank { el.selectFirst("h3, h2, .title, .Title")?.text()?.trim().orEmpty() }
        .ifBlank { anchor.text().replace(Regex("\\s+"), " ").trim() }
      if (rawTitle.isBlank()) continue

      val absoluteLink = resolveRelative(liveOrigin, rawLink)
      if (!seenUrls.add(absoluteLink)) continue

      val imgEl = el.selectFirst("img[data-src], img[src]")
      val rawPoster = imgEl?.attr("data-src")?.trim().orEmpty().ifBlank { imgEl?.attr("src")?.trim().orEmpty() }
      val absolutePoster = if (rawPoster.isNotBlank()) resolveRelative(liveOrigin, rawPoster) else ""

      val decodedLink = try { URLDecoder.decode(absoluteLink, "UTF-8") } catch (_: Exception) { absoluteLink }
      val isSeries = rawTitle.contains("مسلسل", ignoreCase = true) ||
        rawTitle.contains("حلقة", ignoreCase = true) ||
        rawTitle.contains("الموسم", ignoreCase = true) ||
        decodedLink.contains("/series/", ignoreCase = true) ||
        decodedLink.contains("مسلسل")
      val isSeriesOverview = decodedLink.contains("/series/", ignoreCase = true) ||
        (isSeries && !rawTitle.contains("حلقة") && !rawTitle.contains("الحلقة") && !rawTitle.contains("الحلقه") && !decodedLink.contains("الحلقة") && !decodedLink.contains("حلقة"))

      val cleanBase = absoluteLink.trimEnd('/')
      val watchUrl = if (!cleanBase.endsWith("/watch") && !isSeriesOverview) "$cleanBase/watch/" else "$cleanBase/"

      out.add(
        SearchResultItem(
          id = UUID.randomUUID().toString(),
          title = rawTitle,
          url = watchUrl,
          portal = StreamingPortal.TOP_CINEMA,
          posterUrl = absolutePoster,
          type = if (isSeries) "مسلسل (توب سينما)" else "فيلم (توب سينما)",
          quality = if (rawTitle.contains("1080", ignoreCase = true)) "1080p Web-DL" else "HD 720p",
          year = Regex("(19|20)[0-9]{2}").find(rawTitle)?.value ?: "2025",
          rating = ""
        )
      )
    }
    return out
  }
}
