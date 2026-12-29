package com.example.data

import com.example.model.SearchResultItem
import java.net.URLDecoder

data class SearchPageResult(
  val items: List<SearchResultItem>,
  val hasNextPage: Boolean
)

/**
 * Pure helper for Arabic season-targeted search queries and ranking on TopCinema & Akwam.
 * Leaves English search input untouched so WatchSeries / BingeAPI continue working identically.
 */
object ArabicSeasonSearchHelper {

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

  private val STRICT_NOISE_WORDS_REGEX = Regex(
    "(?:^|\\s)(?:مشاهده|مشاهدة|تحميل|فيلم|مسلسل|برنامج|انمي|أنمي|مترجم|مترجمه|مدبلج|مدبلجه|اون|لاين|اونلاين|كامل|كامله|والاخيره|الاخيره|بجوده|عاليه|اكوام|أكوام|موسم|الموسم|حلقه|الحلقه|حلقة|الحلقة|watch|online|free|hd|fhd|uhd|4k|1080p|720p|480p|360p|web-dl|webrip|bluray|akwam|season|episode|ep)(?=\\s|$)"
  )

  private val ENGLISH_ARTICLES_REGEX = Regex("(?:^|\\s)(?:the|a|an)(?=\\s|$)")

  private val ARABIC_SEASON_WORDS_STRIP_REGEX by lazy {
    val allOrdinals = ARABIC_ORDINAL_REGEX_PART.values.joinToString("|")
    Regex("(?:الموسم|موسم)\\s*(?:$allOrdinals|\\d{1,2})")
  }

  /**
   * Normalises a title or query for strict Akwam title matching:
   * strips Arabic diacritics, normalises hamza/ta-marbuta/alif-maqsura, removes season words
   * (e.g. الموسم الاول / Season 1), years, noise words, English articles (the/a/an),
   * and Arabic definite article (ال) prefixes.
   */
  fun normalizeTitleForStrictMatch(raw: String): String {
    if (raw.isBlank()) return ""
    val step1 = raw
      .lowercase()
      .replace(Regex("[\u064B-\u065F\u0670]"), "")
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace('_', ' ')
      .replace('-', ' ')
    val step2 = step1
      .replace(Regex("\\b(?:s\\d{1,2}\\s*e\\d{1,3}|s\\d{1,2}|e\\d{1,3}|ep\\s*\\d{1,3}|season\\s*\\d{1,2}|episode\\s*\\d{1,3})\\b"), " ")
      .replace(ARABIC_SEASON_WORDS_STRIP_REGEX, " ")
      .replace(Regex("(?:الحلقه|حلقه)\\s*\\d{1,3}"), " ")
      .replace(Regex("\\b(19\\d{2}|20\\d{2})\\b"), " ")
      .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
      .replace(STRICT_NOISE_WORDS_REGEX, " ")
      .replace(ENGLISH_ARTICLES_REGEX, " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    if (step2.isBlank()) return ""
    // Strip Arabic definite article ال at start of each word (when word has >= 4 chars)
    return step2
      .split(" ")
      .filter { it.isNotBlank() }
      .joinToString(" ") { tok ->
        if (tok.startsWith("ال") && tok.length >= 4) tok.substring(2) else tok
      }
      .trim()
  }

  /**
   * Computes a strict 0..100 match score between [rawQuery] and [candidateTitle].
   * Score >= 60 indicates a real title match. Unrelated titles score 0.
   */
  fun computeStrictTitleMatchScore(rawQuery: String, candidateTitle: String): Int {
    val normQuery = normalizeTitleForStrictMatch(rawQuery)
    val normCandidate = normalizeTitleForStrictMatch(candidateTitle)
    if (normQuery.isBlank() || normCandidate.isBlank()) return 0

    if (normCandidate == normQuery) return 100

    val queryTokens = normQuery.split(" ").filter { it.isNotBlank() }
    val candTokens = normCandidate.split(" ").filter { it.isNotBlank() }
    if (queryTokens.isEmpty() || candTokens.isEmpty()) return 0

    // Exact phrase contained at word boundaries
    if (normCandidate.startsWith("$normQuery ") || normCandidate.endsWith(" $normQuery") ||
      normCandidate.contains(" $normQuery ")
    ) {
      val extra = (candTokens.size - queryTokens.size).coerceAtLeast(0)
      return (92 - extra * 4).coerceIn(72, 92)
    }

    // All query tokens match exact tokens in candidate
    val allExact = queryTokens.all { q -> candTokens.any { it == q } }
    if (allExact) {
      val extra = (candTokens.size - queryTokens.size).coerceAtLeast(0)
      return (88 - extra * 5).coerceIn(68, 88)
    }

    // Single-token or purely numeric query must match exactly (prevents '12 12 12' matching 'Secret Jewel')
    val allNumeric = queryTokens.all { it.all { ch -> ch.isDigit() } }
    if (queryTokens.size == 1 || allNumeric) {
      return 0
    }

    // Multi-token partial exact match: require >= 60% of query tokens to match exact candidate tokens
    val matchedExact = queryTokens.count { q -> candTokens.any { it == q } }
    val ratio = matchedExact.toFloat() / queryTokens.size.toFloat()
    return if (ratio >= 0.6f) {
      (ratio * 70f).toInt().coerceIn(60, 70)
    } else {
      0
    }
  }

  const val STRICT_TITLE_MATCH_THRESHOLD = 60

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
