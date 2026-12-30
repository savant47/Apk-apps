package com.example.data

/**
 * Cleans raw GitHub Release Markdown notes into readable Arabic bullets
 * for the in-app Update Dialog and hides noisy signing/SHA-256 boilerplate.
 */
object ReleaseNotesFormatter {

  data class FormattedReleaseNotes(
    val highlightsTitle: String,
    val bullets: List<String>,
    val cleanFallbackText: String
  )

  private val SHA256_HEX_REGEX = Regex("\\b[0-9a-fA-F]{32,}\\b")

  fun format(rawBody: String): FormattedReleaseNotes {
    if (rawBody.isBlank()) {
      return FormattedReleaseNotes(
        highlightsTitle = "الجديد في هذا الإصدار",
        bullets = emptyList(),
        cleanFallbackText = "تحديث جديد لتطبيق Asser TV."
      )
    }

    val lines = rawBody.replace("\r\n", "\n").split("\n")
    val featureBullets = ArrayList<String>()
    val generalBullets = ArrayList<String>()
    var inHighlightsSection = false

    for (rawLine in lines) {
      val trimmed = rawLine.trim()
      if (trimmed.isBlank()) continue

      val lower = trimmed.lowercase()
      if (trimmed.startsWith("#")) {
        inHighlightsSection = trimmed.contains("الجديد") || trimmed.contains("ما الجديد")
        continue
      }

      // Skip technical signing / keystore / raw SHA-256 boilerplate
      if (lower.contains("debug.keystore.base64") ||
        lower.contains("sha-256") ||
        lower.contains("بصمة التوقيع") ||
        lower.contains("مصدر التوقيع") ||
        SHA256_HEX_REGEX.containsMatchIn(trimmed)
      ) {
        continue
      }

      val cleaned = stripMarkdown(trimmed)
      if (cleaned.isBlank()) continue

      if (inHighlightsSection) {
        featureBullets.add(cleaned)
      } else {
        generalBullets.add(cleaned)
      }
    }

    val chosen = if (featureBullets.isNotEmpty()) featureBullets else generalBullets.take(5)
    val fallback = chosen.joinToString("\n") { "• $it" }
      .ifBlank { "تحديث جديد لتطبيق Asser TV." }

    return FormattedReleaseNotes(
      highlightsTitle = "الجديد في هذا الإصدار",
      bullets = chosen,
      cleanFallbackText = fallback
    )
  }

  private fun stripMarkdown(line: String): String {
    var out = line.trim()
    // Remove leading bullet/heading symbols
    out = out.replace(Regex("^#+\\s*"), "")
    out = out.replace(Regex("^[-*•]+\\s+"), "")
    // Strip inline bold/code/italic markers
    out = out.replace("**", "")
    out = out.replace("__", "")
    out = out.replace("`", "")
    out = out.replace(Regex("\\s+"), " ").trim()
    return out
  }
}
