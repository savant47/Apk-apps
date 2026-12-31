package com.example.data

import java.net.URLDecoder

/**
 * Shared Arabic ordinal season parser for ArabSeed, Akwam, EgyBest, and TopCinema.
 *
 * - Normalises `ة` -> `ه`, `أإآ` -> `ا`, `ى` -> `ي`, strips Arabic diacritics.
 * - Matches the longest phrase first so compound ordinals (`الحادي والثلاثون`) always
 *   win over tens words (`الثلاثون`).
 * - Accepts forms with and without spaces around `و`, both `ون` and `ين` endings,
 *   and both `الواحد` and `الاول` for 1.
 * - Covers seasons 1..45.
 */
object ArabicOrdinalSeasonParser {

  private val DIACRITICS_REGEX = Regex("[\u064B-\u065F\u0670]")
  private val MULTI_SPACE_REGEX = Regex("\\s+")
  private val SPACE_AROUND_WAW_REGEX = Regex("\\s+و\\s+")
  private val SEASON_WORD_REGEX = Regex("(?:الموسم|موسم)")

  private val URL_ARABIC_SEASON_DIGIT_REGEX = Regex("""موسم[-_\s]*0*(\d{1,2})(?!\d)""")
  private val URL_S_EPS_REGEX = Regex("""-s0*(\d{1,2})-eps0*(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)
  private val URL_S_E_REGEX = Regex("""(?:^|[^a-z0-9])s0*(\d{1,2})[-_\s]*e(?:ps?)?0*(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)
  private val TITLE_ARABIC_SEASON_DIGIT_REGEX = Regex("""(?:الموسم|موسم)\s*[-_:]?\s*0*(\d{1,2})(?!\d)""")
  private val TITLE_EN_SEASON_DIGIT_REGEX = Regex("""\b(?:season|s)\s*[-_:]?\s*0*(\d{1,2})(?!\d)""", RegexOption.IGNORE_CASE)
  private val EPISODE_NUM_REGEX = Regex("""(?:الحلق[ةه]|حلقه|حلقة|eps?|episode)\s*[-_:]?\s*0*(\d{1,4})(?!\d)""", RegexOption.IGNORE_CASE)
  private val RAW_SEASON_LABEL_REGEX = Regex("""((?:الموسم|موسم)\s+[^\s\-_/|()\[\]]+(?:\s+(?:و\s*)?[^\s\-_/|()\[\]]+){0,2})""")

  private val RAW_ORDINAL_ENTRIES: List<Pair<Int, String>> = listOf(
    1 to "الاول",
    1 to "اول",
    1 to "الاولي",
    1 to "اولي",
    1 to "الواحد",
    1 to "واحد",
    2 to "الثاني",
    2 to "ثاني",
    2 to "الثانيه",
    3 to "الثالث",
    3 to "ثالث",
    4 to "الرابع",
    4 to "رابع",
    5 to "الخامس",
    5 to "خامس",
    6 to "السادس",
    6 to "سادس",
    7 to "السابع",
    7 to "سابع",
    8 to "الثامن",
    8 to "ثامن",
    9 to "التاسع",
    9 to "تاسع",
    10 to "العاشر",
    10 to "عاشر",
    11 to "الحادي عشر",
    11 to "حادي عشر",
    12 to "الثاني عشر",
    12 to "ثاني عشر",
    13 to "الثالث عشر",
    13 to "ثالث عشر",
    14 to "الرابع عشر",
    14 to "رابع عشر",
    15 to "الخامس عشر",
    15 to "خامس عشر",
    16 to "السادس عشر",
    16 to "سادس عشر",
    17 to "السابع عشر",
    17 to "سابع عشر",
    18 to "الثامن عشر",
    18 to "ثامن عشر",
    19 to "التاسع عشر",
    19 to "تاسع عشر",
    20 to "العشرون",
    20 to "العشرين",
    20 to "عشرون",
    20 to "عشرين",
    21 to "الحادي والعشرون",
    21 to "الحادي والعشرين",
    21 to "الواحد والعشرون",
    21 to "الواحد والعشرين",
    21 to "حادي وعشرون",
    21 to "حادي وعشرين",
    22 to "الثاني والعشرون",
    22 to "الثاني والعشرين",
    23 to "الثالث والعشرون",
    23 to "الثالث والعشرين",
    24 to "الرابع والعشرون",
    24 to "الرابع والعشرين",
    25 to "الخامس والعشرون",
    25 to "الخامس والعشرين",
    26 to "السادس والعشرون",
    26 to "السادس والعشرين",
    27 to "السابع والعشرون",
    27 to "السابع والعشرين",
    28 to "الثامن والعشرون",
    28 to "الثامن والعشرين",
    29 to "التاسع والعشرون",
    29 to "التاسع والعشرين",
    30 to "الثلاثون",
    30 to "الثلاثين",
    30 to "ثلاثون",
    30 to "ثلاثين",
    31 to "الحادي والثلاثون",
    31 to "الحادي والثلاثين",
    31 to "الواحد والثلاثون",
    31 to "الواحد والثلاثين",
    31 to "حادي وثلاثون",
    31 to "حادي وثلاثين",
    32 to "الثاني والثلاثون",
    32 to "الثاني والثلاثين",
    33 to "الثالث والثلاثون",
    33 to "الثالث والثلاثين",
    34 to "الرابع والثلاثون",
    34 to "الرابع والثلاثين",
    35 to "الخامس والثلاثون",
    35 to "الخامس والثلاثين",
    36 to "السادس والثلاثون",
    36 to "السادس والثلاثين",
    37 to "السابع والثلاثون",
    37 to "السابع والثلاثين",
    38 to "الثامن والثلاثون",
    38 to "الثامن والثلاثين",
    39 to "التاسع والثلاثون",
    39 to "التاسع والثلاثين",
    40 to "الاربعون",
    40 to "الاربعين",
    40 to "اربعون",
    40 to "اربعين",
    41 to "الحادي والاربعون",
    41 to "الحادي والاربعين",
    41 to "الواحد والاربعون",
    41 to "الواحد والاربعين",
    42 to "الثاني والاربعون",
    42 to "الثاني والاربعين",
    43 to "الثالث والاربعون",
    43 to "الثالث والاربعين",
    44 to "الرابع والاربعون",
    44 to "الرابع والاربعين",
    45 to "الخامس والاربعون",
    45 to "الخامس والاربعين"
  )

  /**
   * Normalized ordinal phrases sorted strictly by descending length so compound
   * ordinals (e.g. `الحادي والثلاثون`) always match before their tens word (`الثلاثون`).
   */
  private val SORTED_NORMALIZED_PHRASES: List<Pair<String, Int>> by lazy {
    val expanded = LinkedHashMap<String, Int>()
    for ((num, phrase) in RAW_ORDINAL_ENTRIES) {
      val norm = normalizeArabic(phrase)
      expanded.putIfAbsent(norm, num)
      // Also accept compact form with no space around و (e.g. "الثالث والثلاثون" vs "الثالث والثلاثون" normalized)
      val spacedWaw = norm.replace(Regex("و(?=ال|ع|ث|ا)"), "و ")
      if (spacedWaw != norm) {
        expanded.putIfAbsent(normalizeArabic(spacedWaw), num)
      }
      // Also accept space before و (e.g. "الثالث و الثلاثون")
      val noSpaceWaw = norm.replace(" و ", " و")
      if (noSpaceWaw != norm) {
        expanded.putIfAbsent(noSpaceWaw, num)
      }
      val fullyNoSpaceWaw = norm.replace(" و", "و").replace("و ", "و")
      if (fullyNoSpaceWaw != norm) {
        expanded.putIfAbsent(fullyNoSpaceWaw, num)
      }
    }
    expanded.entries
      .sortedByDescending { it.key.length }
      .map { it.key to it.value }
  }

  /**
   * Normalises Arabic text for matching:
   * - `ة` -> `ه`
   * - `أإآ` -> `ا`
   * - `ى` -> `ي`
   * - Strips diacritics
   * - Collapses spaces around `و` so `"الثالث و الثلاثون"` and `"الثالث والثلاثون"` match identically.
   */
  fun normalizeArabic(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
      .replace(DIACRITICS_REGEX, "")
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace('-', ' ')
      .replace('_', ' ')
      .replace(MULTI_SPACE_REGEX, " ")
      .replace(SPACE_AROUND_WAW_REGEX, " و")
      .replace(Regex("\\s+و(?=\\S)"), " و")
      .replace(Regex("(?<=\\S)و\\s+(?=ال)"), "و")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
      .lowercase()
  }

  fun decodeUrlSafe(rawUrl: String): String {
    if (rawUrl.isBlank()) return ""
    return try {
      URLDecoder.decode(rawUrl, "UTF-8")
    } catch (_: Throwable) {
      rawUrl
    }
  }

  /**
   * Parses an Arabic ordinal season phrase from text (e.g. `"الموسم الحادي والثلاثين"` -> 31,
   * `"الموسم الثالث و الثلاثون"` -> 33). Returns `null` if no known ordinal matches.
   */
  fun parseOrdinal(raw: String): Int? {
    if (raw.isBlank()) return null
    val norm = normalizeArabic(raw)
    if (norm.isBlank()) return null

    // If a season word exists, first check immediately after it for highest precision.
    val seasonMatch = SEASON_WORD_REGEX.find(norm)
    if (seasonMatch != null) {
      val afterSeason = norm.substring(seasonMatch.range.last + 1).trimStart()
      for ((phrase, num) in SORTED_NORMALIZED_PHRASES) {
        if (afterSeason == phrase ||
          afterSeason.startsWith("$phrase ") ||
          afterSeason.startsWith("$phrase/") ||
          afterSeason.startsWith("$phrase-") ||
          Regex("^${Regex.escape(phrase)}(?:\\s|$|[^\\u0621-\\u064A])").containsMatchIn(afterSeason)
        ) {
          return num
        }
      }
    }

    // Fallback: match longest ordinal phrase anywhere in the normalized text at word boundaries.
    for ((phrase, num) in SORTED_NORMALIZED_PHRASES) {
      if (Regex("(?:^|[^\\u0621-\\u064A])${Regex.escape(phrase)}(?:$|[^\\u0621-\\u064A])").containsMatchIn(norm)) {
        return num
      }
    }
    return null
  }

  /**
   * Returns season number using strict priority:
   * 1. url `موسم-(\d+)`
   * 2. url `-s(\d+)-eps(\d+)`
   * 3. title `موسم (\d+)` (or English Season N)
   * 4. title Arabic ordinal
   * 5. url Arabic ordinal
   *
   * Returns `null` (never defaults to 1) when nothing parses.
   */
  fun parseSeasonNumber(title: String, url: String = ""): Int? {
    val decodedUrl = decodeUrlSafe(url)
    val normUrl = decodedUrl
      .replace(DIACRITICS_REGEX, "")
      .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
      .replace('ة', 'ه').replace('ى', 'ي')

    // 1. url موسم-N
    URL_ARABIC_SEASON_DIGIT_REGEX.find(normUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..99 }?.let { return it }

    // 2. url -sN-epsM
    URL_S_EPS_REGEX.find(normUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..99 }?.let { return it }
    URL_S_E_REGEX.find(normUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..99 }?.let { return it }

    // 3. title موسم N
    val normTitle = normalizeArabic(title)
    TITLE_ARABIC_SEASON_DIGIT_REGEX.find(normTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..99 }?.let { return it }
    TITLE_EN_SEASON_DIGIT_REGEX.find(normTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..99 }?.let { return it }

    // 4. title ordinal
    if (normTitle.isNotBlank() && SEASON_WORD_REGEX.containsMatchIn(normTitle)) {
      parseOrdinal(normTitle)?.let { return it }
    }

    // 5. url ordinal
    if (normUrl.isNotBlank() && SEASON_WORD_REGEX.containsMatchIn(normalizeArabic(normUrl))) {
      parseOrdinal(normUrl)?.let { return it }
    }

    return null
  }

  /**
   * Parses episode number from URL or title (supports `-sN-epsM`, `الحلقة N`, `eps N`, etc.).
   */
  fun parseEpisodeNumber(title: String, url: String = ""): Int? {
    val decodedUrl = decodeUrlSafe(url)
    URL_S_EPS_REGEX.find(decodedUrl)?.groupValues?.getOrNull(2)?.toIntOrNull()
      ?.takeIf { it in 1..9999 }?.let { return it }
    URL_S_E_REGEX.find(decodedUrl)?.groupValues?.getOrNull(2)?.toIntOrNull()
      ?.takeIf { it in 1..9999 }?.let { return it }
    val normTitle = normalizeArabic(title)
    EPISODE_NUM_REGEX.find(normTitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..9999 }?.let { return it }
    EPISODE_NUM_REGEX.find(normalizeArabic(decodedUrl))?.groupValues?.getOrNull(1)?.toIntOrNull()
      ?.takeIf { it in 1..9999 }?.let { return it }
    return null
  }

  /**
   * Checks whether the title or URL contains an Arabic season word (`موسم` / `الموسم`).
   */
  fun containsSeasonWord(title: String, url: String = ""): Boolean {
    val combined = "${normalizeArabic(title)} ${normalizeArabic(decodeUrlSafe(url))}"
    return SEASON_WORD_REGEX.containsMatchIn(combined)
  }

  /**
   * Extracts a raw human-readable season label for display when `[SEASON_UNKNOWN]` occurs.
   */
  fun extractRawSeasonLabel(title: String, url: String = ""): String {
    val fromTitle = RAW_SEASON_LABEL_REGEX.find(title)?.groupValues?.getOrNull(1)?.trim()
    if (!fromTitle.isNullOrBlank()) return fromTitle
    val decoded = decodeUrlSafe(url).replace('-', ' ').replace('_', ' ')
    val fromUrl = RAW_SEASON_LABEL_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.trim()
    if (!fromUrl.isNullOrBlank()) return fromUrl
    return title.trim()
  }

  /**
   * Parses season number and logs `[SEASON_UNKNOWN]` if a season word is present but unparseable.
   * Returns `Pair(parsedSeasonNumber, displayLabel)`. Does NOT default unknown seasons to 1.
   */
  fun parseSeasonOrLogUnknown(title: String, url: String = ""): Pair<Int?, String> {
    val parsed = parseSeasonNumber(title, url)
    if (parsed != null) {
      return parsed to "الموسم $parsed"
    }
    if (containsSeasonWord(title, url)) {
      val rawLabel = extractRawSeasonLabel(title, url)
      AppDiagnosticsLogger.log(
        "SEASON_UNKNOWN",
        "[SEASON_UNKNOWN] label='$rawLabel' title='$title' url=$url"
      )
      return null to rawLabel
    }
    return null to ""
  }

  /**
   * Returns all Arabic ordinal regex fragments (sorted longest first) for reuse in stripping/matching.
   */
  fun allNormalizedOrdinalPhrases(): List<String> = SORTED_NORMALIZED_PHRASES.map { it.first }
}
