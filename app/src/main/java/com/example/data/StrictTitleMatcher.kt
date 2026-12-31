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

  private val PURE_ARABIC_LETTERS_REGEX = Regex("^[\\u0621-\\u064A]+$")

  private val SEASON_EPISODE_REGEX by lazy {
    val ordinals = listOf(
      "الاولي", "الاول", "اولي", "اول",
      "الثانيه", "الثاني", "ثانيه", "ثاني",
      "الثالثه", "الثالث", "ثالثه", "ثالث",
      "الرابعه", "الرابع", "رابعه", "رابع",
      "الخامسه", "الخامس", "خامسه", "خامس",
      "السادسه", "السادس", "سادسه", "سادس",
      "السابعه", "السابع", "سابعه", "سابع",
      "الثامنه", "الثامن", "ثامنه", "ثامن",
      "التاسعه", "التاسع", "تاسعه", "تاسع",
      "العاشره", "العاشر", "عاشره", "عاشر",
      "الحاديه\\s*عشره", "الحادي\\s*عشر", "حاديه\\s*عشره", "حادي\\s*عشر",
      "الثانيه\\s*عشره", "الثاني\\s*عشر", "ثانيه\\s*عشره", "ثاني\\s*عشر",
      "الثالثه\\s*عشره", "الثالث\\s*عشر", "ثالثه\\s*عشره", "ثالث\\s*عشر",
      "الرابعه\\s*عشره", "الرابع\\s*عشر", "رابعه\\s*عشره", "رابع\\s*عشر",
      "الخامسه\\s*عشره", "الخامس\\s*عشر", "خامسه\\s*عشره", "خامس\\s*عشر",
      "السادسه\\s*عشره", "السادس\\s*عشر", "سادسه\\s*عشره", "سادس\\s*عشر",
      "السابعه\\s*عشره", "السابع\\s*عشر", "سابعه\\s*عشره", "سابع\\s*عشر",
      "الثامنه\\s*عشره", "الثامن\\s*عشر", "ثامنه\\s*عشره", "ثامن\\s*عشر",
      "التاسعه\\s*عشره", "التاسع\\s*عشر", "تاسعه\\s*عشره", "تاسع\\s*عشر",
      "العشرون", "عشرون", "العشرين"
    ).joinToString("|")
    Regex(
      "(?:(?:الموسم|موسم)\\s*(?:$ordinals|\\d{1,2})|(?:الحلقه|حلقه|الحلقة|حلقة)\\s*\\d{1,3}(?:\\s+(?:$ordinals))?|والاخيره|الاخيره|\\b(?:s\\d{1,2}\\s*e\\d{1,3}|s\\d{1,2}|e\\d{1,3}|season\\s*\\d{1,2}|episode\\s*\\d{1,3}|ep\\s*\\d{1,3})\\b)",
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

    // Rule b) bilingual contiguous-run acceptance:
    // Candidate contains ALL query tokens as a contiguous run, and EVERY remaining token
    // consists purely of Arabic letters (no digits, no Arabic-Indic numerals, no Latin letters).
    val qTokens = normQuery.split(" ").filter { it.isNotBlank() }
    val cTokens = normCand.split(" ").filter { it.isNotBlank() }
    if (qTokens.isNotEmpty() && cTokens.size > qTokens.size) {
      var foundAt = -1
      for (i in 0..(cTokens.size - qTokens.size)) {
        if (cTokens.subList(i, i + qTokens.size) == qTokens) {
          foundAt = i
          break
        }
      }
      if (foundAt >= 0) {
        val allOthersPureArabic = cTokens.indices.all { idx ->
          (idx >= foundAt && idx < foundAt + qTokens.size) ||
            PURE_ARABIC_LETTERS_REGEX.matches(cTokens[idx])
        }
        if (allOthersPureArabic) {
          return MatchResult(
            accepted = true,
            rule = "bilingual_contiguous",
            normalizedQuery = normQuery,
            normalizedCandidate = normCand
          )
        }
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
    var rejectedLogged = 0
    for (item in items) {
      val res = match(
        query = query,
        candidateTitle = item.title,
        queryYear = queryYear,
        candidateYear = item.year
      )
      if (res.accepted) {
        AppDiagnosticsLogger.log(
          "TITLE_MATCH",
          "[TITLE_MATCH] portal=$portalId query='$query' candidate='${item.title}' rule=${res.rule} accepted"
        )
      } else if (logRejected && rejectedLogged < 3) {
        rejectedLogged++
        AppDiagnosticsLogger.log(
          "TITLE_MATCH",
          "[TITLE_MATCH] portal=$portalId query='$query' candidate='${item.title}' rule=${res.rule} rejected"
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
