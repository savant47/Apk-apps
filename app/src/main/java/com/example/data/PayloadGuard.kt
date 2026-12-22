package com.example.data

import java.util.Locale

/**
 * Guards RemoteConfig, APK downloads, scrapers, and stream probes against
 * empty responses, HTML error pages (404/502/503), Cloudflare interstitials,
 * and captive-portal redirect pages.
 */
object PayloadGuard {

  private val cloudflareMarkers = listOf(
    "cf-browser-verification",
    "just a moment...",
    "attention required! | cloudflare",
    "/cdn-cgi/challenge-platform",
    "checking your browser before accessing",
    "verify you are human"
  )

  private val errorPageMarkers = listOf(
    "404 not found",
    "page not found",
    "error 404",
    "502 bad gateway",
    "503 service temporarily unavailable",
    "504 gateway time-out",
    "captive portal",
    "wifi login",
    "network sign-in"
  )

  fun isErrorOrBlockedHtmlPage(httpCode: Int, body: String): Boolean {
    if (httpCode >= 400 || httpCode == 0) return true
    val trimmed = body.trim()
    if (trimmed.isBlank()) return true
    val headLower = trimmed.take(4096).lowercase(Locale.US)
    if (cloudflareMarkers.any { headLower.contains(it) }) {
      return true
    }
    if (trimmed.length < 12_000 && errorPageMarkers.any { headLower.contains(it) }) {
      val looksLikeErrorTitle = headLower.contains("<title") &&
        (headLower.contains("404") ||
          headLower.contains("not found") ||
          headLower.contains("502") ||
          headLower.contains("503") ||
          headLower.contains("504") ||
          headLower.contains("access denied") ||
          headLower.contains("blocked"))
      if (looksLikeErrorTitle || trimmed.length < 2500) {
        return true
      }
    }
    return false
  }

  fun isValidJsonPayload(body: String): Boolean {
    val trimmed = body.trim()
    if (trimmed.isBlank()) return false
    if (trimmed.startsWith("<")) return false
    val headLower = trimmed.take(512).lowercase(Locale.US)
    if (headLower.contains("<!doctype") || headLower.contains("<html")) return false
    return trimmed.startsWith("{") || trimmed.startsWith("[")
  }

  fun isHtmlOrErrorContentType(contentType: String?): Boolean {
    val ct = contentType?.lowercase(Locale.US)?.trim().orEmpty()
    if (ct.isBlank()) return false
    return ct.contains("text/html") ||
      ct.contains("application/xhtml+xml") ||
      ct.contains("text/plain")
  }

  fun looksLikeHtmlBytes(bytes: ByteArray, length: Int): Boolean {
    if (length <= 0) return false
    val sampleLen = minOf(length, bytes.size, 512)
    var i = 0
    while (i < sampleLen && bytes[i].toInt().toChar().isWhitespace()) {
      i++
    }
    if (i >= sampleLen) return false
    val sample = String(bytes, i, sampleLen - i, Charsets.UTF_8).lowercase(Locale.US)
    return sample.startsWith("<!doctype") ||
      sample.startsWith("<html") ||
      sample.startsWith("<head") ||
      sample.startsWith("<body") ||
      sample.contains("<title>404") ||
      sample.contains("captive")
  }

  fun isZipOrApkMagic(bytes: ByteArray, length: Int): Boolean {
    if (length < 4 || bytes.size < 4) return false
    return bytes[0] == 0x50.toByte() &&
      bytes[1] == 0x4B.toByte() &&
      bytes[2] == 0x03.toByte() &&
      bytes[3] == 0x04.toByte()
  }
}
