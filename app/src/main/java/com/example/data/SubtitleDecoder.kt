package com.example.data

import com.example.model.ParsedSubtitleCue
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin subtitle decompression, charset detection (UTF-8 / UTF-16 / Windows-1256),
 * HTML challenge rejection, ASS/SSA & SRT -> WebVTT conversion, and cue parsing.
 *
 * Zero Android framework dependencies so it runs cleanly in JVM unit tests and API 24+.
 */
object SubtitleDecoder {

  private val cueBlockSplitRegex = Regex("\n\\s*\n")
  private val cueTimeRegex = Regex(
    "((?:\\d{1,2}:)?\\d{2}:\\d{2}[,.]\\d{3})\\s*-->\\s*((?:\\d{1,2}:)?\\d{2}:\\d{2}[,.]\\d{3})"
  )
  private val srtTimestampCommaRegex = Regex("([0-9]{1,2}):([0-9]{2}):([0-9]{2})[,.]([0-9]{3})")
  private val assTimeRegex = Regex("^(\\d{1,2}):(\\d{2}):(\\d{2})\\.(\\d{1,3})$")
  private val assStyleTagRegex = Regex("\\{\\\\[^}]*\\}")
  private val htmlTagRegex = Regex("<[^>]*>")

  private val htmlChallengeMarkers = listOf(
    "<!doctype html",
    "<html",
    "cf-browser-verification",
    "just a moment...",
    "attention required! | cloudflare",
    "challenge-platform",
    "enable javascript and cookies",
    "g-recaptcha",
    "hcaptcha",
    "turnstile"
  )

  fun isGzipCompressed(bytes: ByteArray): Boolean {
    return bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
  }

  fun isZipCompressed(bytes: ByteArray): Boolean {
    return bytes.size >= 4 &&
      bytes[0] == 'P'.code.toByte() &&
      bytes[1] == 'K'.code.toByte()
  }

  fun isHtmlOrChallengePage(text: String): Boolean {
    val trimmed = text.trimStart('\uFEFF').trim()
    if (trimmed.isEmpty()) return false
    val lower = trimmed.lowercase(Locale.US)
    val hasValidSubtitleTiming = lower.contains("-->") || lower.contains("dialogue:")
    if (hasValidSubtitleTiming) return false
    val head = lower.take(1500)
    if (htmlChallengeMarkers.any { head.contains(it) }) return true
    if (head.contains("<head") && head.contains("<body")) return true
    if (head.contains("<title>") && head.contains("</title>")) return true
    return false
  }

  fun decodeBytesWithArabicSupport(bytes: ByteArray): String {
    if (bytes.isEmpty()) return ""

    // UTF-8 BOM
    if (bytes.size >= 3 &&
      bytes[0] == 0xEF.toByte() &&
      bytes[1] == 0xBB.toByte() &&
      bytes[2] == 0xBF.toByte()
    ) {
      return String(bytes.copyOfRange(3, bytes.size), Charsets.UTF_8)
    }

    // UTF-16LE BOM
    if (bytes.size >= 2 &&
      bytes[0] == 0xFF.toByte() &&
      bytes[1] == 0xFE.toByte()
    ) {
      return String(bytes.copyOfRange(2, bytes.size), Charsets.UTF_16LE)
    }

    // UTF-16BE BOM
    if (bytes.size >= 2 &&
      bytes[0] == 0xFE.toByte() &&
      bytes[1] == 0xFF.toByte()
    ) {
      return String(bytes.copyOfRange(2, bytes.size), Charsets.UTF_16BE)
    }

    // Heuristic UTF-16 without BOM (common on some Arabic SRT releases)
    if (bytes.size >= 8) {
      val sampleLen = minOf(bytes.size, 256)
      var oddZero = 0
      var evenZero = 0
      var idx = 0
      while (idx + 1 < sampleLen) {
        if (bytes[idx] == 0.toByte()) evenZero++
        if (bytes[idx + 1] == 0.toByte()) oddZero++
        idx += 2
      }
      val pairs = sampleLen / 2
      if (pairs > 0) {
        if (oddZero > pairs * 0.45 && evenZero < pairs * 0.1) {
          return String(bytes, Charsets.UTF_16LE)
        }
        if (evenZero > pairs * 0.45 && oddZero < pairs * 0.1) {
          return String(bytes, Charsets.UTF_16BE)
        }
      }
    }

    val utf8Text = String(bytes, Charsets.UTF_8)
    // If UTF-8 decoding produced replacement characters (\uFFFD), fall back to Windows-1256 (Arabic ANSI)
    return if (utf8Text.contains('\uFFFD')) {
      try {
        String(bytes, Charset.forName("windows-1256"))
      } catch (_: Exception) {
        utf8Text
      }
    } else {
      utf8Text
    }
  }

  fun decodeRawSubtitleBytes(
    rawBytes: ByteArray,
    downloadUrl: String = "",
    releaseHint: String = "",
    languageCode: String = "ar"
  ): String {
    if (rawBytes.isEmpty()) return ""
    val cleanPath = downloadUrl.substringBefore('?').lowercase(Locale.US)
    return when {
      isZipCompressed(rawBytes) || cleanPath.endsWith(".zip") -> {
        extractBestSubtitleFromZip(rawBytes, releaseHint, languageCode)
      }
      isGzipCompressed(rawBytes) || cleanPath.endsWith(".gz") -> {
        val decompressedBytes = try {
          GZIPInputStream(ByteArrayInputStream(rawBytes)).use { it.readBytes() }
        } catch (_: Exception) {
          rawBytes
        }
        decodeBytesWithArabicSupport(decompressedBytes)
      }
      else -> decodeBytesWithArabicSupport(rawBytes)
    }
  }

  fun extractBestSubtitleFromZip(
    zipBytes: ByteArray,
    releaseHint: String = "",
    languageCode: String = "ar"
  ): String {
    var bestText = ""
    var bestScore = Int.MIN_VALUE
    var bestSize = -1
    val releaseTokens = releaseHint.lowercase(Locale.US)
      .split(Regex("[^a-z0-9]+"))
      .filter { it.length >= 2 }
      .toSet()

    try {
      ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
        var totalRead = 0L
        var entry = zis.nextEntry
        while (entry != null && totalRead < 5L * 1024L * 1024L) {
          val entryName = entry.name.orEmpty().lowercase(Locale.US)
          if (!entry.isDirectory &&
            (entryName.endsWith(".srt") ||
              entryName.endsWith(".vtt") ||
              entryName.endsWith(".ass") ||
              entryName.endsWith(".ssa"))
          ) {
            val contentBytes = zis.readBytes()
            totalRead += contentBytes.size
            val decoded = decodeBytesWithArabicSupport(contentBytes)
            val isValidSubtitle = !isHtmlOrChallengePage(decoded) &&
              (decoded.contains("-->") || decoded.contains("Dialogue:", ignoreCase = true))
            if (isValidSubtitle) {
              // Favor largest valid subtitle entry, with tie-breakers for format/language/release match
              var score = (decoded.length / 100).coerceAtMost(2000)
              if (entryName.endsWith(".srt")) score += 200
              else if (entryName.endsWith(".vtt")) score += 180
              else if (entryName.endsWith(".ass") || entryName.endsWith(".ssa")) score += 140
              if (languageCode == "ar" && (entryName.contains("ara") || entryName.contains("arabic") || entryName.contains(".ar."))) {
                score += 150
              }
              for (tok in releaseTokens) {
                if (entryName.contains(tok)) score += 60
              }
              if (score > bestScore || (score == bestScore && decoded.length > bestSize)) {
                bestScore = score
                bestSize = decoded.length
                bestText = decoded
              }
            }
          }
          zis.closeEntry()
          entry = zis.nextEntry
        }
      }
    } catch (_: Exception) {}
    return bestText
  }

  private fun formatAssTimeToVtt(raw: String): String? {
    val m = assTimeRegex.matchEntire(raw.trim()) ?: return null
    val h = m.groupValues[1].padStart(2, '0')
    val min = m.groupValues[2]
    val sec = m.groupValues[3]
    val fracRaw = m.groupValues[4]
    val ms = when (fracRaw.length) {
      1 -> "${fracRaw}00"
      2 -> "${fracRaw}0"
      else -> fracRaw.take(3)
    }
    return "$h:$min:$sec.$ms"
  }

  fun convertAssToWebVtt(assText: String): String {
    val lines = assText
      .replace("\uFEFF", "")
      .replace("\r\n", "\n")
      .replace("\r", "\n")
      .lines()

    var startIdx = 1
    var endIdx = 2
    var textIdx = 9
    var inEvents = false
    val sb = StringBuilder("WEBVTT\n\n")
    var cueCount = 0

    for (rawLine in lines) {
      val line = rawLine.trim()
      if (line.equals("[Events]", ignoreCase = true)) {
        inEvents = true
        continue
      }
      if (line.startsWith("[") && line.endsWith("]")) {
        inEvents = false
        continue
      }
      if (line.startsWith("Format:", ignoreCase = true) && inEvents) {
        val cols = line.substringAfter(":").split(",").map { it.trim().lowercase(Locale.US) }
        val s = cols.indexOf("start")
        val e = cols.indexOf("end")
        val t = cols.indexOf("text")
        if (s >= 0) startIdx = s
        if (e >= 0) endIdx = e
        if (t >= 0) textIdx = t
        continue
      }
      if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
      val payload = line.substringAfter(":").trimStart()
      val parts = payload.split(",", limit = textIdx + 1)
      if (parts.size <= maxOf(startIdx, endIdx, textIdx)) continue
      val startVtt = formatAssTimeToVtt(parts[startIdx]) ?: continue
      val endVtt = formatAssTimeToVtt(parts[endIdx]) ?: continue
      val cleanedText = parts[textIdx]
        .replace(assStyleTagRegex, "")
        .replace("\\N", "\n")
        .replace("\\n", "\n")
        .replace("\\h", " ")
        .trim()
      if (cleanedText.isBlank()) continue
      sb.append(startVtt).append(" --> ").append(endVtt).append('\n')
      sb.append(cleanedText).append("\n\n")
      cueCount++
    }
    return if (cueCount > 0) sb.toString().trimEnd() + "\n" else ""
  }

  fun convertRawToCleanWebVtt(rawSubtitleText: String): String {
    if (rawSubtitleText.isBlank()) return ""
    val clean = rawSubtitleText
      .replace("\uFEFF", "")
      .replace("\r\n", "\n")
      .replace("\r", "\n")
      .trim()
    if (clean.isEmpty() || isHtmlOrChallengePage(clean)) return ""

    if (clean.startsWith("WEBVTT", ignoreCase = true)) {
      return clean
    }

    if (clean.contains("Dialogue:", ignoreCase = true) && !clean.contains("-->")) {
      return convertAssToWebVtt(clean)
    }

    val convertedTimestamps = srtTimestampCommaRegex.replace(clean) { m ->
      val h = m.groupValues[1].padStart(2, '0')
      val min = m.groupValues[2]
      val sec = m.groupValues[3]
      val ms = m.groupValues[4]
      "$h:$min:$sec.$ms"
    }
    return "WEBVTT\n\n$convertedTimestamps"
  }

  fun parseSubtitleCues(rawSubtitleText: String): List<ParsedSubtitleCue> {
    if (rawSubtitleText.isBlank()) return emptyList()
    val vtt = convertRawToCleanWebVtt(rawSubtitleText)
    if (vtt.isBlank()) return emptyList()

    val cues = ArrayList<ParsedSubtitleCue>(256)
    val blocks = vtt.split(cueBlockSplitRegex)

    for (block in blocks) {
      val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
      if (lines.isEmpty()) continue
      val timeLineIndex = lines.indexOfFirst { it.contains("-->") && cueTimeRegex.containsMatchIn(it) }
      if (timeLineIndex == -1) continue

      val match = cueTimeRegex.find(lines[timeLineIndex]) ?: continue
      val startMs = parseTimestampToMs(match.groupValues[1])
      val endMs = parseTimestampToMs(match.groupValues[2])
      if (endMs <= startMs) continue

      val textLines = lines.subList(timeLineIndex + 1, lines.size)
        .map { line ->
          line
            .replace(assStyleTagRegex, "")
            .replace(htmlTagRegex, "")
            .trim()
        }
        .filter { it.isNotEmpty() }

      if (textLines.isNotEmpty()) {
        cues.add(
          ParsedSubtitleCue(
            startMs = startMs,
            endMs = endMs,
            text = cleanHtmlEntities(textLines.joinToString("\n"))
          )
        )
      }
    }
    cues.sortBy { it.startMs }
    return cues
  }

  fun buildRejectionDiagnostic(
    bytesSize: Int,
    contentType: String,
    rawSnippet: String
  ): String {
    val cleanSnippet = rawSnippet
      .replace("\r", " ")
      .replace("\n", " ")
      .replace(Regex("\\s+"), " ")
      .trim()
      .take(80)
    val ct = contentType.ifBlank { "unknown" }
    return "[Subtitles] Rejected empty subtitle: bytes=$bytesSize contentType=$ct snippet=$cleanSnippet"
  }

  private fun parseTimestampToMs(ts: String): Long {
    return try {
      val normalized = ts.trim().replace(',', '.')
      val parts = normalized.split(":")
      val hours: Long
      val minutes: Long
      val secMillis: String
      if (parts.size == 3) {
        hours = parts[0].toLongOrNull() ?: 0L
        minutes = parts[1].toLongOrNull() ?: 0L
        secMillis = parts[2]
      } else {
        hours = 0L
        minutes = parts[0].toLongOrNull() ?: 0L
        secMillis = parts.getOrElse(1) { "0.0" }
      }
      val secParts = secMillis.split(".")
      val seconds = secParts[0].toLongOrNull() ?: 0L
      val millis = secParts.getOrElse(1) { "0" }.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
      ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    } catch (_: Exception) {
      0L
    }
  }

  private fun cleanHtmlEntities(str: String): String {
    return str.replace("&amp;", "&")
      .replace("&quot;", "\"")
      .replace("&#39;", "'")
      .replace("&#8211;", "-")
      .replace("&#8217;", "'")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .trim()
  }
}
