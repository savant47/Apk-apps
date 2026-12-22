package com.example.tv

import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Turbo Stripped WebView optimization with strict Mode A / Mode B separation:
 * - Mode A (Hidden Stream-Capture): strips images, fonts, CSS, and ad/tracker scripts for 1GB RAM speed.
 * - Mode B (Visible Playback, e.g. WatchSeries / bingeapi.st): blocks ads, popups, redirects, and trackers
 *   while allowing .css, .svg, fonts, and player UI icons so controls render cleanly.
 */
object TurboStrippedWebViewHelper {

  private val heavyExtensions = listOf(
    ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".ico", ".bmp", ".avif",
    ".woff", ".woff2", ".ttf", ".otf", ".eot",
    ".css"
  )

  private val trackerScriptTokens = listOf(
    "gtag", "analytics", "pixel", "popunder", "popads", "prebid",
    "adserver", "adsterra", "propeller", "monetag", "clarity.ms",
    "hotjar", "histats", "amung.us", "doubleclick", "googlesyndication"
  )

  fun empty200Response(): WebResourceResponse {
    return WebResourceResponse(
      "text/plain",
      "utf-8",
      200,
      "OK",
      mapOf("Access-Control-Allow-Origin" to "*"),
      ByteArrayInputStream(ByteArray(0))
    )
  }

  fun isChallengeOrEssentialStream(urlLower: String, host: String): Boolean {
    if (urlLower.contains(".m3u8") ||
      urlLower.contains(".mp4") ||
      urlLower.contains(".mpd") ||
      urlLower.contains(".ts") ||
      urlLower.contains(".m4s") ||
      urlLower.contains(".vtt") ||
      urlLower.contains(".srt") ||
      urlLower.contains("videoplayback") ||
      urlLower.contains("/m3u8")
    ) {
      return true
    }
    return urlLower.contains("recaptcha") ||
      urlLower.contains("hcaptcha") ||
      urlLower.contains("turnstile") ||
      urlLower.contains("/cdn-cgi/") ||
      host.contains("cloudflare") ||
      host.contains("challenges.cloudflare.com")
  }

  fun shouldBlockInHiddenCaptureMode(
    urlLower: String,
    host: String,
    adHostKeywords: List<String>
  ): Boolean {
    if (isChallengeOrEssentialStream(urlLower, host)) {
      return false
    }
    if (host.contains("fonts.googleapis.com") || host.contains("fonts.gstatic.com")) {
      return true
    }
    for (ad in adHostKeywords) {
      if (host.contains(ad) || urlLower.contains(ad)) {
        return true
      }
    }
    for (tk in trackerScriptTokens) {
      if (host.contains(tk) || urlLower.contains(tk)) {
        return true
      }
    }
    val pathOnly = urlLower.substringBefore('?').substringBefore('#')
    return heavyExtensions.any { pathOnly.endsWith(it) }
  }

  fun isVisiblePlaybackEmbedUrl(url: String): Boolean {
    val l = url.trim().lowercase(Locale.US)
    if (l.isBlank()) return false
    return l.contains("bingeapi.") ||
      l.contains("watchseries") ||
      l.contains("vidfast.") ||
      l.contains("vidlink.") ||
      l.contains("flixer.") ||
      l.contains("autoembed.") ||
      l.contains("2embed.") ||
      l.contains("multiembed.") ||
      l.contains("superembed.") ||
      l.contains("videasy.") ||
      l.contains("vidsrc.") ||
      l.contains("vidrock.") ||
      l.contains("smashystream.") ||
      l.contains("mapple.")
  }

  fun applyModeSettings(webView: WebView, isHiddenCaptureMode: Boolean) {
    try {
      webView.settings.apply {
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        if (isHiddenCaptureMode) {
          loadsImagesAutomatically = false
          blockNetworkImage = true
          mediaPlaybackRequiresUserGesture = true
          cacheMode = WebSettings.LOAD_NO_CACHE
        } else {
          loadsImagesAutomatically = true
          blockNetworkImage = false
          mediaPlaybackRequiresUserGesture = false
          cacheMode = WebSettings.LOAD_DEFAULT
        }
      }
    } catch (_: Throwable) {}
  }

  fun extractHostForLog(rawUrl: String): String {
    return try {
      java.net.URI(rawUrl.trim()).host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
    } catch (_: Throwable) {
      rawUrl.substringAfter("://").substringBefore("/").lowercase(Locale.US).removePrefix("www.")
    }.ifBlank { "unknown" }
  }
}
