package com.example.data

import com.example.model.SearchResultItem

/**
 * Pure helpers for:
 * - PART 7.4: Exact primary search query with stripped-article (`the/a/an`) fallback only on zero results.
 * - PART 5.2: Grouping Akwam per-season search cards into one work card per series.
 */
object SearchQueryHelper {

  private val LEADING_ARTICLE_REGEX = Regex("""^\s*(?:the|a|an)\s+""", RegexOption.IGNORE_CASE)

  /**
   * Returns `[exact]` when no leading article is present, or `[exact, stripped]` when the exact
   * query starts with `the `, `a `, or `an `. The exact query is ALWAYS primary.
   */
  fun buildExactThenStrippedQueries(rawQuery: String): List<String> {
    val exact = rawQuery.trim()
    if (exact.isBlank()) return emptyList()
    val stripped = exact.replace(LEADING_ARTICLE_REGEX, "").trim()
    return if (stripped.isNotBlank() && !stripped.equals(exact, ignoreCase = true)) {
      listOf(exact, stripped)
    } else {
      listOf(exact)
    }
  }

  /**
   * Returns true if the URL is a direct media stream (`.mp4` / `.m3u8` / `.mpd`) that must NEVER
   * be passed into an HTML legacy embed extractor.
   */
  fun isDirectMediaStreamUrl(rawUrl: String): Boolean {
    val clean = rawUrl.trim().lowercase()
    if (!clean.startsWith("http://") && !clean.startsWith("https://")) return false
    val pathOnly = clean.substringBefore('?').substringBefore('#')
    return pathOnly.endsWith(".mp4") ||
      pathOnly.endsWith(".m3u8") ||
      pathOnly.endsWith(".mpd") ||
      clean.contains(".m3u8?") ||
      clean.contains(".mp4?")
  }

  /**
   * Groups Akwam per-season search entries (e.g. "The Simpsons الموسم 37" and
   * "The Simpsons الموسم الخامس و الثلاثون") into one work card per normalized series title,
   * selecting the highest-numbered season card as the representative item and annotating its
   * description with the discovered season numbers.
   */
  fun groupAkwamSeasons(items: List<SearchResultItem>): List<SearchResultItem> {
    if (items.size <= 1) return items
    val out = ArrayList<SearchResultItem>(items.size)
    val indexBySeriesKey = LinkedHashMap<String, Int>()
    val seasonNumsByKey = LinkedHashMap<String, LinkedHashSet<Int>>()

    for (item in items) {
      val parsedSeason = ArabicOrdinalSeasonParser.parseSeasonNumber(item.title, item.url)
      val hasSeasonWord = parsedSeason != null || ArabicOrdinalSeasonParser.containsSeasonWord(item.title, item.url)
      val isSeriesLike = item.type.contains("مسلسل") || item.url.contains("/series/", ignoreCase = true) || hasSeasonWord
      if (!isSeriesLike || !hasSeasonWord) {
        out.add(item)
        continue
      }

      val baseKey = StrictTitleMatcher.normalize(item.title)
      if (baseKey.isBlank()) {
        out.add(item)
        continue
      }

      val seasonsSet = seasonNumsByKey.getOrPut(baseKey) { LinkedHashSet() }
      if (parsedSeason != null && parsedSeason > 0) {
        seasonsSet.add(parsedSeason)
      }

      val existingIdx = indexBySeriesKey[baseKey]
      if (existingIdx == null) {
        indexBySeriesKey[baseKey] = out.size
        out.add(item)
      } else {
        val existing = out[existingIdx]
        val existingSeason = ArabicOrdinalSeasonParser.parseSeasonNumber(existing.title, existing.url) ?: 0
        val newSeason = parsedSeason ?: 0
        // Keep the latest (highest) season card as the representative URL
        if (newSeason > existingSeason) {
          out[existingIdx] = item
        }
      }
    }

    // Annotate grouped series cards with season summary if multiple seasons were merged
    for ((key, idx) in indexBySeriesKey) {
      val seasons = seasonNumsByKey[key].orEmpty().sorted()
      if (seasons.size > 1) {
        val card = out[idx]
        val summary = "المواسم: ${seasons.joinToString(", ")}"
        val cleanDesc = if (card.description.isBlank()) summary else "${card.description} • $summary"
        out[idx] = card.copy(description = cleanDesc)
      }
    }
    return out
  }
}
