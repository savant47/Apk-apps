package com.example.data

import android.util.Base64
import java.util.regex.Pattern

/**
 * Zero-dependency Kotlin JS unpacker for Dean Edwards P.A.C.K.E.R.,
 * common Base64 / `atob(...)` payloads, and escaped URL literals.
 * Compatible with Android API 24+ without allocating WebView.
 */
object JsUnpacker {

  private val PACKER_PATTERN = Pattern.compile(
    "\\}\\s*\\(\\s*(['\"])((?:(?!\\1)[^\\\\]|\\\\.)*)\\1\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(['\"])((?:(?!\\5)[^\\\\]|\\\\.)*)\\5\\.split\\(\\s*['\"]\\|['\"]\\s*\\)",
    Pattern.DOTALL
  )

  private val ATOB_PATTERN = Pattern.compile(
    "atob\\s*\\(\\s*(['\"])([A-Za-z0-9+/=_-]{8,})\\1\\s*\\)",
    Pattern.CASE_INSENSITIVE
  )

  private val STANDALONE_HTTP_B64_REGEX = Regex(
    """(?<![A-Za-z0-9+/=])(aHR0c[A-Za-z0-9+/=_-]{12,})"""
  )

  private val WORD_REGEX = Regex("\\b[0-9a-zA-Z]+\\b")

  fun unpackDeanEdwards(html: String): String {
    if (html.isBlank() || !html.contains(".split(")) return ""
    val sb = StringBuilder()
    var current = html
    // Up to 3 passes to unwrap nested packed blocks cleanly
    for (pass in 0 until 3) {
      val matcher = PACKER_PATTERN.matcher(current)
      val passOutput = StringBuilder()
      var foundInPass = false
      while (matcher.find()) {
        val rawPayload = matcher.group(2) ?: continue
        val radix = matcher.group(3)?.toIntOrNull() ?: 36
        val count = matcher.group(4)?.toIntOrNull() ?: 0
        val rawSymtab = matcher.group(6) ?: continue
        if (radix !in 2..62 || count <= 0) continue

        val payload = rawPayload
          .replace("\\'", "'")
          .replace("\\\"", "\"")
          .replace("\\\\", "\\")
        val symtab = rawSymtab
          .replace("\\'", "'")
          .replace("\\\"", "\"")
          .split("|")
        if (symtab.isEmpty()) continue

        val unpacked = WORD_REGEX.replace(payload) { m ->
          val token = m.value
          val idx = decodeBase62(token, radix)
          if (idx in 0 until minOf(count, symtab.size)) {
            val replacement = symtab[idx]
            if (replacement.isNotEmpty()) replacement else token
          } else {
            token
          }
        }
        foundInPass = true
        passOutput.append(unpacked).append('\n')
      }
      if (!foundInPass) break
      sb.append(passOutput)
      current = passOutput.toString()
    }
    return sb.toString()
  }

  fun decodeBase64Safely(encoded: String): String {
    val clean = encoded.trim()
    if (clean.length < 4) return ""
    val flags = if (clean.contains('-') || clean.contains('_')) {
      Base64.URL_SAFE or Base64.NO_WRAP
    } else {
      Base64.DEFAULT
    }
    return try {
      val bytes = Base64.decode(clean, flags)
      if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
    } catch (_: Throwable) {
      try {
        val padded = clean.padEnd(((clean.length + 3) / 4) * 4, '=')
        val bytes = Base64.decode(padded, Base64.DEFAULT)
        if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
      } catch (_: Throwable) {
        ""
      }
    }
  }

  fun decodeBase64Strings(source: String): String {
    if (source.isBlank()) return ""
    val sb = StringBuilder()
    try {
      val matcher = ATOB_PATTERN.matcher(source)
      var count = 0
      while (matcher.find() && count < 32) {
        val b64 = matcher.group(2) ?: continue
        val decoded = decodeBase64Safely(b64)
        if (decoded.isNotBlank()) {
          sb.append(decoded).append('\n')
          count++
        }
      }
    } catch (_: Throwable) {}

    try {
      var hits = 0
      for (m in STANDALONE_HTTP_B64_REGEX.findAll(source)) {
        if (hits >= 16) break
        val decoded = decodeBase64Safely(m.groupValues[1])
        if (decoded.startsWith("http://", ignoreCase = true) ||
          decoded.startsWith("https://", ignoreCase = true)
        ) {
          sb.append(decoded).append('\n')
          hits++
        }
      }
    } catch (_: Throwable) {}
    return sb.toString()
  }

  fun unescapeJsUrls(source: String): String {
    if (source.isBlank()) return ""
    return source
      .replace("\\/", "/")
      .replace("\\u002F", "/")
      .replace("\\u002f", "/")
      .replace("\\u003A", ":")
      .replace("\\u003a", ":")
      .replace("\\u003F", "?")
      .replace("\\u003f", "?")
      .replace("\\u003D", "=")
      .replace("\\u003d", "=")
      .replace("\\u0026", "&")
      .replace("\\x2F", "/")
      .replace("\\x2f", "/")
      .replace("\\x3A", ":")
      .replace("\\x3a", ":")
      .replace("\\x3F", "?")
      .replace("\\x3f", "?")
      .replace("\\x3D", "=")
      .replace("\\x3d", "=")
      .replace("\\x26", "&")
      .replace("\\\"", "\"")
      .replace("\\'", "'")
      .replace("&amp;", "&")
  }

  fun unpackAll(html: String): String {
    if (html.isBlank()) return ""
    val unpacked = unpackDeanEdwards(html)
    val b64FromRaw = decodeBase64Strings(html)
    val b64FromUnpacked = if (unpacked.isNotBlank()) decodeBase64Strings(unpacked) else ""
    val combined = buildString(html.length + unpacked.length + 256) {
      if (unpacked.isNotBlank()) {
        append(unpacked).append('\n')
      }
      if (b64FromUnpacked.isNotBlank()) {
        append(b64FromUnpacked).append('\n')
      }
      if (b64FromRaw.isNotBlank()) {
        append(b64FromRaw).append('\n')
      }
      append(html)
    }
    return unescapeJsUrls(combined)
  }

  private fun decodeBase62(token: String, radix: Int): Int {
    if (token.isEmpty()) return -1
    var result = 0
    for (ch in token) {
      val digit = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'z' -> ch - 'a' + 10
        in 'A'..'Z' -> ch - 'A' + 36
        else -> return -1
      }
      if (digit >= radix) return -1
      result = result * radix + digit
    }
    return result
  }
}
