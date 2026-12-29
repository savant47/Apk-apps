package com.example.data

import com.example.model.SearchResultItem
import kotlin.math.abs

/**
 * Single shared strict title matcher used across EVERY portal (TopCinema, EgyBest, Akwam),
 * cloud search results, season-boosted results, and WorkDetailSourceSheet.
 *
 * Rules (no substring matching, no partial-word matching, no fuzzy scoring):
 *  a) exact: normalised candidate == normalised query
 *  b) prefix_word_boundary: normalised candidate starts with "<normalised query> ",
 *     and when both years are known, |candidateYear - queryYear| <= 1
 * Anything else is rejected.
 */
object StrictTitleMatcher {

  data class MatchResult(
    val accepted: Boolean,
    val rule: String,
    val normalizedQuery: String,
    val normalizedCandidate: String
  )

  private val DIACRITICS_REGEX = Regex("[\u064B-\u065F\u0670]")
  private val YEAR_REGEX = Regex("\\b(19\\d{2}|20\\d{2})\\b")

  private val SEASON_EPISODE_REGEX by lazy {
    val ordinals = listOf(
      "الاول", "اول", "الثاني", "ثاني", "الثالث", "ثالث", "الرابع", "رابع",
      "الخامس", "خامس", "السادس", "سادس", "السابع", "سابع", "الثامن", "ثامن",
      "التاسع", "تاسع", "العاشر", "عاشر",
      "الحادي\\s*عشر", "حادي\\s*عشر", "الثاني\\s*عشر", "ثاني\\s*عشر",
      "الثالث\\s*عشر", "ثالث\\s*عشر", "الرابع\\s*عشر", "رابع\\s*عشر",
      "الخامس\\s*عشر", "خامس\\s*عشر", "السادس\\s*عشر", "سادس\\s*عشر",
      "السابع\\s*عشر", "سابع\\s*عشر", "الثامن\\s*عشر", "ثامن\\s*عشر",
      "التاسع\\s*عشر", "تاسع\\s*عشر", "العشرون", "عشرون", "العشرين"
    ).joinToString("|")
    Regex(
      "(?:(?:الموسم|موسم)\\s*(?:$ordinals|\\d{1,2})|(?:الحلقه|حلقه|الحلقة|حلقة)\\s*\\d{1,3}|والاخيره|الاخيره|\\b(?:s\\d{1,2}\\s*e\\d{1,3}|s\\d{1,2}|e\\d{1,3}|season\\s*\\d{1,2}|episode\\s*\\d{1,3}|ep\\s*\\d{1,3})\\b)",
      RegexOption.IGNORE_CASE
    )
  }

  private val LEADING_TYPE_WORD_REGEX = Regex(
    "^\\s*(?:مسلسل|فيلم|انمي|أنمي|انيمي|أنيمي|anime|movie|series)\\s+",
    RegexOption.IGNORE_CASE
  )

  private val TRAILING_LANG_YEAR_REGEX = Regex(
    "(?:\\s+(?:مترجم|مترجمة|مترجمه|مدبلج|مدبلجة|مدبلجه|19\\d{2}|20\\d{2}))+\\s*$",
    RegexOption.IGNORE_CASE
  )

  private val QUALITY_AND_LANG_REGEX = Regex(
    "(?:^|\\s)(?:مشاهده|مشاهدة|تحميل|فيلم|مسلسل|برنامج|انمي|أنمي|انيمي|أنيمي|anime|movie|series|مترجم|مترجمه|مترجمة|مدبلج|مدبلجه|مدبلجة|اون\\s+لاين|اون|لاين|اونلاين|كامل|كامله|الموسم|موسم|الحلقه|حلقه|الحلقة|حلقة|والاخيره|الاخيره|بجوده|عاليه|اكوام|أكوام|توب\\s*سينما|ايجي\\s*بست|watch|online|free|hd|fhd|uhd|4k|1080p|720p|480p|360p|web-dl|webdl|webrip|bluray|brrip|hdtv|x264|x265|hevc|aac|sub|dub|eng|arabic|akwam|topcinema|egybest)(?=\\s|$)",
    RegexOption.IGNORE_CASE
  )

  private val PUNCTUATION_REGEX = Regex("[:;,.!?'\"()\\[\\]{}\\-–_/\\\\|@#]+")
  private val ENGLISH_ARTICLES_REGEX = Regex("(?:^|\\s)(?:the|a|an)(?=\\s|$)", RegexOption.IGNORE_CASE)
  private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\u0621-\\u064A]+")
  private val MULTI_SPACE_REGEX = Regex("\\s+")

  fun extractYear(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    return YEAR_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()
  }

  fun normalize(raw: String): String {
    if (raw.isBlank()) return ""
    var preStripped = raw
      .lowercase()
      .replace(DIACRITICS_REGEX, "")
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace(PUNCTUATION_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()

    // Strip leading type words (مسلسل / فيلم / انمي / انيمي / anime / movie / series)
    while (LEADING_TYPE_WORD_REGEX.containsMatchIn(preStripped)) {
      preStripped = preStripped.replace(LEADING_TYPE_WORD_REGEX, "").trim()
    }
    // Strip trailing مترجم / مترجمة / مدبلج and trailing years
    preStripped = preStripped.replace(TRAILING_LANG_YEAR_REGEX, "").trim()

    val stripped = preStripped
      .replace(SEASON_EPISODE_REGEX, " ")
      .replace(YEAR_REGEX, " ")
      .replace(NON_ALNUM_REGEX, " ")
      .replace(QUALITY_AND_LANG_REGEX, " ")
      .replace(ENGLISH_ARTICLES_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()

    if (stripped.isBlank()) return ""

    return stripped
      .split(" ")
      .filter { it.isNotBlank() }
      .joinToString(" ") { tok ->
        if (tok.startsWith("ال") && tok.length >= 4) tok.substring(2) else tok
      }
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
  }

  fun match(
    query: String,
    candidateTitle: String,
    queryYear: String = "",
    candidateYear: String = ""
  ): MatchResult {
    val normQuery = normalize(query)
    val normCand = normalize(candidateTitle)
    if (normQuery.isBlank() || normCand.isBlank()) {
      return MatchResult(
        accepted = false,
        rule = "empty",
        normalizedQuery = normQuery,
        normalizedCandidate = normCand
      )
    }

    // Rule a) exact normalised title equality
    if (normCand == normQuery) {
      return MatchResult(
        accepted = true,
        rule = "exact",
        normalizedQuery = normQuery,
        normalizedCandidate = normCand
      )
    }

    // Rule b) starts with normalised query at a word boundary, and year within +/- 1 when both years known
    if (normCand.startsWith("$normQuery ")) {
      val qYear = extractYear(queryYear) ?: extractYear(query)
      val cYear = extractYear(candidateYear) ?: extractYear(candidateTitle)
      return if (qYear == null || cYear == null || abs(cYear - qYear) <= 1) {
        MatchResult(
          accepted = true,
          rule = "prefix_word_boundary",
          normalizedQuery = normQuery,
          normalizedCandidate = normCand
        )
      } else {
        MatchResult(
          accepted = false,
          rule = "year_mismatch",
          normalizedQuery = normQuery,
          normalizedCandidate = normCand
        )
      }
    }

    return MatchResult(
      accepted = false,
      rule = "none",
      normalizedQuery = normQuery,
      normalizedCandidate = normCand
    )
  }

  fun filterAndLog(
    portalId: String,
    query: String,
    queryYear: String,
    items: List<SearchResultItem>,
    logRejected: Boolean = true
  ): List<SearchResultItem> {
    val rawCount = items.size
    if (items.isEmpty()) {
      AppDiagnosticsLogger.log(
        "SEARCH_COUNT",
        "[SEARCH_COUNT] portal=$portalId query='$query' raw=0 matched=0 rejected=0"
      )
      return emptyList()
    }
    val exactMatches = ArrayList<SearchResultItem>()
    val prefixMatches = ArrayList<SearchResultItem>()
    var rejectedCount = 0
    for (item in items) {
      val res = match(
        query = query,
        candidateTitle = item.title,
        queryYear = queryYear,
        candidateYear = item.year
      )
      if (res.accepted || logRejected) {
        AppDiagnosticsLogger.log(
          "TITLE_MATCH",
          "[TITLE_MATCH] portal=$portalId query='$query' candidate='${item.title}' rule=${res.rule} ${if (res.accepted) "accepted" else "rejected"}"
        )
      }
      when {
        res.accepted && res.rule == "exact" -> exactMatches.add(item)
        res.accepted -> prefixMatches.add(item)
        else -> rejectedCount++
      }
    }
    // Exact normalized match ranks first; reject candidates with extra unrelated words
    // (e.g., The Simpsons must NOT match The Simpsons Quiz Show) when exact matches exist.
    val kept = if (exactMatches.isNotEmpty()) {
      rejectedCount += prefixMatches.size
      exactMatches
    } else {
      prefixMatches
    }
    AppDiagnosticsLogger.log(
      "SEARCH_COUNT",
      "[SEARCH_COUNT] portal=$portalId query='$query' raw=$rawCount matched=${kept.size} rejected=$rejectedCount"
    )
    return kept
  }
}
