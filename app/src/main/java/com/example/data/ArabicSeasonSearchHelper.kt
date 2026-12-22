package com.example.data

import com.example.model.SearchResultItem
import java.net.URLDecoder

data class SearchPageResult(
  val items: List<SearchResultItem>,
  val hasNextPage: Boolean
)

data class NormalizedSearchQuery(
  val cleanQuery: String,
  val detectedSeasonHint: Int
)

/**
 * Pure helper for Arabic season-targeted search queries and ranking on TopCinema, ArabSeed & Akwam.
 * Leaves English search input untouched so WatchSeries / BingeAPI continue working identically.
 */
object ArabicSeasonSearchHelper {

  /**
   * Strips Arabic and English season hints (e.g. "الموسم الاول", "الموسم 2", "S1", "Season 2")
   * from the raw query before hitting portal search endpoints, returning both the clean base query
   * and the detected season number so matching seasons can be boosted to Rank #1.
   */
  fun normalizeSearchQueryWithSeasonHint(rawQuery: String): NormalizedSearchQuery {
    val trimmed = rawQuery.replace(Regex("\\s+"), " ").trim()
    if (trimmed.isBlank()) return NormalizedSearchQuery("", 0)

    val normalized = normalizeArabicForMatch(trimmed)
    val detected = detectSeasonNumbers(normalized).firstOrNull() ?: 0

    var stripped = trimmed
      // English: "Season 2", "S02", "S2"
      .replace(Regex("\\b(?:season|part)\\s*0*\\d{1,2}\\b", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("\\bS0*\\d{1,2}\\b", RegexOption.IGNORE_CASE), " ")
      // Arabic numeric: "الموسم 2", "موسم 2", "الجزء 2", "جزء 2"
      .replace(Regex("(?:الموسم|موسم|الجزء|جزء)\\s*0*\\d{1,2}(?!\\d)"), " ")

    // Arabic ordinals: "الموسم الاول", "الموسم الثاني", "الجزء الثالث", ...
    for ((_, patternPart) in ARABIC_ORDINAL_REGEX_PART) {
      stripped = stripped.replace(
        Regex("(?:الموسم|موسم|الجزء|جزء)\\s*$patternPart(?:\\s|$)"),
        " "
      )
    }

    val clean = stripped
      .replace(Regex("\\s+"), " ")
      .trim(' ', '-', ':', '|', '•')
      .ifBlank { trimmed }

    return NormalizedSearchQuery(
      cleanQuery = clean,
      detectedSeasonHint = detected
    )
  }

  val ARABIC_SEASON_ORDINALS: Map<Int, String> = mapOf(
    1 to "الأول",
    2 to "الثاني",
    3 to "الثالث",
    4 to "الرابع",
    5 to "الخامس",
    6 to "السادس",
    7 to "السابع",
    8 to "الثامن",
    9 to "التاسع",
    10 to "العاشر",
    11 to "الحادي عشر",
    12 to "الثاني عشر",
    13 to "الثالث عشر",
    14 to "الرابع عشر",
    15 to "الخامس عشر",
    16 to "السادس عشر",
    17 to "السابع عشر",
    18 to "الثامن عشر",
    19 to "التاسع عشر",
    20 to "العشرون"
  )

  private val ARABIC_ORDINAL_REGEX_PART: Map<Int, String> = mapOf(
    1 to "(?:الاول|الأول|اول)",
    2 to "(?:الثاني|ثاني)",
    3 to "(?:الثالث|ثالث)",
    4 to "(?:الرابع|رابع)",
    5 to "(?:الخامس|خامس)",
    6 to "(?:السادس|سادس)",
    7 to "(?:السابع|سابع)",
    8 to "(?:الثامن|ثامن)",
    9 to "(?:التاسع|تاسع)",
    10 to "(?:العاشر|عاشر)",
    11 to "(?:الحادي\\s*عشر|حادي\\s*عشر)",
    12 to "(?:الثاني\\s*عشر|ثاني\\s*عشر)",
    13 to "(?:الثالث\\s*عشر|ثالث\\s*عشر)",
    14 to "(?:الرابع\\s*عشر|رابع\\s*عشر)",
    15 to "(?:الخامس\\s*عشر|خامس\\s*عشر)",
    16 to "(?:السادس\\s*عشر|سادس\\s*عشر)",
    17 to "(?:السابع\\s*عشر|سابع\\s*عشر)",
    18 to "(?:الثامن\\s*عشر|ثامن\\s*عشر)",
    19 to "(?:التاسع\\s*عشر|تاسع\\s*عشر)",
    20 to "(?:العشرون|عشرون|العشرين)"
  )

  fun arabicOrdinalFor(season: Int): String? = ARABIC_SEASON_ORDINALS[season]

  /**
   * Builds targeted Arabic season queries for TopCinema / Akwam while keeping the visible
   * query clean for English sources.
   */
  fun buildTargetedSeasonQueries(baseQuery: String, targetSeason: Int): List<String> {
    val clean = baseQuery.trim()
    if (clean.isBlank() || targetSeason <= 0) return emptyList()
    val queries = LinkedHashSet<String>()
    val ordinal = arabicOrdinalFor(targetSeason)
    if (!ordinal.isNullOrBlank()) {
      queries.add("$clean الموسم $ordinal")
    }
    queries.add("$clean الموسم $targetSeason")
    return queries.toList()
  }

  private fun normalizeArabicForMatch(raw: String): String {
    return raw
      .replace('_', ' ')
      .replace('-', ' ')
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace(Regex("\\s+"), " ")
      .lowercase()
      .trim()
  }

  private fun decodeSafe(url: String): String {
    return try {
      URLDecoder.decode(url, "UTF-8")
    } catch (_: Throwable) {
      url
    }
  }

  private fun detectSeasonNumbers(normalizedText: String): Set<Int> {
    val found = LinkedHashSet<Int>()
    // Match S03 / S3 / Season 3 / Season 03
    Regex("""\b(?:s|season\s*)0*(\d{1,2})\b""").findAll(normalizedText).forEach { m ->
      m.groupValues[1].toIntOrNull()?.takeIf { it in 1..40 }?.let { found.add(it) }
    }
    // Match numeric Arabic: الموسم 3 / موسم 03
    Regex("""(?:الموسم|موسم)\s*0*(\d{1,2})(?!\d)""").findAll(normalizedText).forEach { m ->
      m.groupValues[1].toIntOrNull()?.takeIf { it in 1..40 }?.let { found.add(it) }
    }
    // Match Arabic ordinals: الموسم الثالث / موسم الثالث
    for ((num, patternPart) in ARABIC_ORDINAL_REGEX_PART) {
      val normPattern = normalizeArabicForMatch(patternPart)
      if (Regex("""(?:الموسم|موسم)\s*$normPattern(?:\s|$)""").containsMatchIn(normalizedText)) {
        found.add(num)
      }
    }
    return found
  }

  private fun detectEpisodeNumbers(normalizedText: String): Set<Int> {
    val found = LinkedHashSet<Int>()
    Regex("""\b(?:e|ep|episode)\s*0*(\d{1,3})\b""").findAll(normalizedText).forEach { m ->
      m.groupValues[1].toIntOrNull()?.takeIf { it in 1..999 }?.let { found.add(it) }
    }
    Regex("""(?:الحلقه|حلقه|حلقة|الحلقة)\s*0*(\d{1,3})(?!\d)""").findAll(normalizedText).forEach { m ->
      m.groupValues[1].toIntOrNull()?.takeIf { it in 1..999 }?.let { found.add(it) }
    }
    return found
  }

  /**
   * Computes a strong ranking boost so exact targetSeason + targetEpisode appears first,
   * followed by targetSeason overview pages, other episodes of targetSeason, and demoting
   * wrong-season pages (e.g. Season 6/5/4 when looking for Season 3).
   */
  fun computeSeasonEpisodeBoost(
    title: String,
    url: String,
    targetSeason: Int,
    targetEpisode: Int
  ): Int {
    if (targetSeason <= 0) return 0
    val combined = normalizeArabicForMatch("$title ${decodeSafe(url)}")
    val seasons = detectSeasonNumbers(combined)
    val episodes = detectEpisodeNumbers(combined)
    val isOverview = episodes.isEmpty()

    return when {
      seasons.contains(targetSeason) && targetEpisode > 0 && episodes.contains(targetEpisode) -> 100_000
      seasons.contains(targetSeason) && isOverview -> 60_000
      seasons.contains(targetSeason) -> 40_000
      seasons.isNotEmpty() -> -5_000
      else -> 0
    }
  }

  fun canonicalUrlKey(rawUrl: String): String =
    rawUrl.trim().trimEnd('/').lowercase()

  /**
   * Merges primary + targeted Arabic-season results, deduplicates by canonical URL, and ranks
   * items matching [targetSeason] and [targetEpisode] at the very start while preserving
   * original site ordering as the tiebreaker.
   */
  fun mergeRankAndDedupe(
    primaryItems: List<SearchResultItem>,
    targetedItems: List<SearchResultItem>,
    targetSeason: Int,
    targetEpisode: Int
  ): List<SearchResultItem> {
    val deduped = LinkedHashMap<String, SearchResultItem>()
    for (item in targetedItems) {
      val key = canonicalUrlKey(item.url)
      if (key.isNotBlank() && !deduped.containsKey(key)) {
        deduped[key] = item
      }
    }
    for (item in primaryItems) {
      val key = canonicalUrlKey(item.url)
      if (key.isNotBlank() && !deduped.containsKey(key)) {
        deduped[key] = item
      }
    }
    val combined = deduped.values.toList()
    if (targetSeason <= 0) return combined

    return combined
      .mapIndexed { idx, item ->
        val boost = computeSeasonEpisodeBoost(item.title, item.url, targetSeason, targetEpisode)
        Triple(item, boost, idx)
      }
      .sortedWith(
        compareByDescending<Triple<SearchResultItem, Int, Int>> { it.second }
          .thenBy { it.third }
      )
      .map { it.first }
  }
}
