package com.example.tv

import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import com.example.data.ExtractedSubtitleTrack
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Turbo Stripped WebView Capture helper for 1GB RAM Android 7 boxes.
 * Strips images, fonts, CSS, and ad/tracker scripts during hidden/fallback
 * stream capture while allowing core player HTML/JS, API XHRs, streams, and subtitles.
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
      "UTF-8",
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

  fun shouldBlockInTurboCaptureMode(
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

  fun applyTurboCaptureSettings(webView: WebView, isTurboCaptureMode: Boolean) {
    try {
      webView.settings.apply {
        if (isTurboCaptureMode) {
          loadsImagesAutomatically = false
          blockNetworkImage = true
          mediaPlaybackRequiresUserGesture = true
          databaseEnabled = false
          setGeolocationEnabled(false)
          setSupportZoom(false)
          builtInZoomControls = false
          cacheMode = WebSettings.LOAD_NO_CACHE
          javaScriptCanOpenWindowsAutomatically = false
          setSupportMultipleWindows(false)
        } else {
          loadsImagesAutomatically = true
          blockNetworkImage = false
          mediaPlaybackRequiresUserGesture = false
          databaseEnabled = true
          setSupportZoom(true)
          builtInZoomControls = true
          cacheMode = WebSettings.LOAD_DEFAULT
        }
      }
    } catch (_: Throwable) {}
  }

  fun extractSubtitleTrackIfApplicable(url: String): ExtractedSubtitleTrack? {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http", ignoreCase = true)) return null
    val lower = trimmed.lowercase(Locale.US)
    val pathOnly = lower.substringBefore('?').substringBefore('#')
    if (!pathOnly.endsWith(".vtt") && !pathOnly.endsWith(".srt")) return null
    if (lower.contains("thumbnail") || lower.contains("sprite") || lower.contains("preview")) return null
    val isArabic = lower.contains(".ar.") || lower.contains("/ar/") || lower.contains("arab")
    val langCode = if (isArabic) "ar" else "en"
    val label = if (isArabic) "العربية (Captured)" else "Subtitle (Captured)"
    return ExtractedSubtitleTrack(url = trimmed, label = label, languageCode = langCode)
  }
}
