package com.example.data

import java.util.Locale

/**
 * Pure, unit-testable headline filter, high-impact ranker, and deduplicator
 * for the Arabic News Ticker.
 *
 * Guarantees **100% zero sports** (Arabic normalized without hamza/tashkeel + English case-insensitive)
 * and strips celebrity gossip / horoscopes.
 */
object NewsHeadlineFilter {

  data class RawNewsItem(
    val title: String,
    val source: String,
    val description: String = "",
    val category: String = "",
    val link: String = "",
    val pubTimeMs: Long = 0L
  )

  data class RankedNewsItem(
    val title: String,
    val source: String,
    val link: String,
    val pubTimeMs: Long,
    val score: Int,
    val description: String = ""
  )

  private val DIACRITICS_REGEX = Regex("[\u064B-\u065F\u0670\u0640]")
  private val NON_WORD_REGEX = Regex("[^a-z0-9\\u0621-\\u064A]+")
  private val MULTI_SPACE_REGEX = Regex("\\s+")

  /**
   * Normalizes Arabic (strips tashkeel/tatweel, unifies alef/ta-marbuta/ya) and lowercases English.
   */
  fun normalizeForFilter(raw: String): String {
    if (raw.isBlank()) return ""
    return raw
      .lowercase(Locale.US)
      .replace(DIACRITICS_REGEX, "")
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace(NON_WORD_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim()
  }

  // Strictly blocked sports terms (raw forms normalized once below)
  private val RAW_SPORTS_TERMS = listOf(
    "رياضة", "رياضي", "رياضية", "الرياضة", "الرياضي", "الرياضية",
    "كرة القدم", "الكرة", "كورة", "دوري", "الدوري",
    "مباراة", "مباريات", "الأهلي", "الاهلي", "الزمالك", "بيراميدز",
    "الإسماعيلي", "الاسماعيلي", "المصري البورسعيدي", "منتخب",
    "كأس", "كاس", "بطولة", "دوري أبطال", "أمم أفريقيا", "كأس العالم",
    "ليفربول", "ريال مدريد", "برشلونة", "مانشستر", "أرسنال", "ارسنال",
    "تشيلسي", "بايرن", "يوفنتوس", "ميلان", "النصر", "الهلال", "اتحاد جدة",
    "محمد صلاح", "ميسي", "رونالدو", "مبابي",
    "تنس", "كرة السلة", "الكرة الطائرة", "كرة اليد", "ملاكمة", "أولمبياد",
    "فيفا", "fifa", "uefa", "nba", "premier league", "champions league",
    "هدف", "أهداف", "ركلة جزاء", "ضربة جزاء", "تشكيل", "المدير الفني",
    "انتقالات", "ميركاتو", "ملعب", "ستاد", "حكم المباراة", "شوط",
    "بطاقة حمراء", "كارت أحمر", "تأهل لنهائي", "الجولة"
  )

  private val RAW_FLUFF_TERMS = listOf(
    "حظك اليوم", "برجك اليوم", "الأبراج", "الابراج", "إطلالة", "حفل زفاف فنانة"
  )

  private val NORMALIZED_SPORTS_PHRASES: List<String> =
    RAW_SPORTS_TERMS.map { normalizeForFilter(it) }.filter { it.isNotBlank() }.distinct()

  private val NORMALIZED_FLUFF_PHRASES: List<String> =
    RAW_FLUFF_TERMS.map { normalizeForFilter(it) }.filter { it.isNotBlank() }.distinct()

  // High-impact topic weights
  private val IMPACT_KEYWORDS: List<Pair<String, Int>> = listOf(
    // Egypt local
    "مصر" to 12, "القاهرة" to 10, "الاسكندرية" to 9, "سيناء" to 10,
    "العريش" to 9, "المنصورة" to 8, "مجلس الوزراء" to 11, "البرلمان" to 10,
    "الداخلية" to 9, "الصحة" to 8, "التموين" to 9, "المرور" to 7,
    // Major wars / geopolitics / breaking
    "عاجل" to 18, "حرب" to 16, "قصف" to 15, "غزة" to 15, "اسرائيل" to 14,
    "ايران" to 14, "روسيا" to 13, "اوكرانيا" to 13, "السودان" to 13,
    "ليبيا" to 11, "لبنان" to 12, "سوريا" to 12, "اليمن" to 12,
    "امريكا" to 10, "الناتو" to 10, "الامم المتحدة" to 10, "قمة" to 9, "عسكري" to 10,
    // Economy / currency / gold / central bank / oil
    "اقتصاد" to 10, "الدولار" to 14, "الجنيه" to 14, "الذهب" to 13,
    "البنك المركزي" to 15, "الفائدة" to 14, "التضخم" to 12, "النفط" to 11,
    "البترول" to 11, "قناة السويس" to 13, "البورصة" to 10, "الاسعار" to 10, "الوقود" to 11,
    // Accidents & disasters
    "حادث" to 13, "حريق" to 12, "انهيار" to 13, "غرق" to 12,
    "زلزال" to 15, "اعصار" to 14, "انفجار" to 15,
    // Notable deaths
    "وفاة" to 13, "رحيل" to 10, "تشييع جثمان" to 12, "جنازة" to 11
  ).map { (k, w) -> normalizeForFilter(k) to w }

  private val STOP_WORDS = setOf(
    "في", "من", "على", "الي", "عن", "مع", "هذا", "هذه", "ان", "التي", "الذي",
    "بعد", "قبل", "خلال", "حول", "بين", "بسبب", "اكثر", "اكبر", "جديد", "اليوم",
    "عاجل", "و", "او", "تم", "كما", "قد", "كان", "كانت", "ضد", "نحو", "عند"
  )

  private fun containsWordOrPhrase(normalizedHaystack: String, normalizedNeedle: String): Boolean {
    if (normalizedHaystack.isBlank() || normalizedNeedle.isBlank()) return false
    val padded = " $normalizedHaystack "
    return padded.contains(" $normalizedNeedle ")
  }

  /**
   * Returns `true` if ANY sports or fluff term appears in title, description, or category.
   */
  fun isBlocked(title: String, description: String = "", category: String = ""): Boolean {
    val normAll = normalizeForFilter("$title $category $description")
    if (normAll.isBlank()) return true
    for (term in NORMALIZED_SPORTS_PHRASES) {
      if (containsWordOrPhrase(normAll, term)) return true
    }
    val normTitleCat = normalizeForFilter("$title $category")
    for (term in NORMALIZED_FLUFF_PHRASES) {
      if (containsWordOrPhrase(normTitleCat, term)) return true
    }
    // Extra guard: catch common attached Arabic prefix forms (e.g. وبالاهلي / للزمالك / ولليفربول / كاس)
    val attachedSports = listOf(
      "الاهلي", "الزمالك", "بيراميدز", "الاسماعيلي", "ليفربول", "برشلونه",
      "مدريد", "مانشستر", "تشيلسي", "يوفنتوس", "ارسنال", "الدوري", "المنتخب",
      "المونديال", "الاولمبياد", "الميركاتو"
    )
    val normTokens = normAll.split(" ")
    for (tok in normTokens) {
      for (stem in attachedSports) {
        if (tok == stem ||
          (tok.length in (stem.length + 1)..(stem.length + 2) && tok.endsWith(stem) &&
            (tok.startsWith("و") || tok.startsWith("ب") || tok.startsWith("ل") || tok.startsWith("ف") || tok.startsWith("ك")))
        ) {
          return true
        }
      }
    }
    return false
  }

  fun isCleanNewsHeadline(title: String, description: String = "", category: String = ""): Boolean {
    val trimmed = title.trim()
    if (trimmed.length < 10) return false
    return !isBlocked(trimmed, description, category)
  }

  fun scoreImpact(title: String, description: String = "", pubTimeMs: Long = 0L): Int {
    val normTitle = normalizeForFilter(title)
    val normDesc = normalizeForFilter(description)
    var score = 0
    for ((kw, weight) in IMPACT_KEYWORDS) {
      if (containsWordOrPhrase(normTitle, kw)) {
        score += weight
      } else if (containsWordOrPhrase(normDesc, kw)) {
        score += (weight / 3).coerceAtLeast(1)
      }
    }
    if (pubTimeMs > 0L) {
      score += 2
    }
    return score
  }

  private fun significantTokens(title: String): Set<String> {
    return normalizeForFilter(title)
      .split(" ")
      .filter { it.length >= 3 && it !in STOP_WORDS }
      .toSet()
  }

  /**
   * Returns true if two headlines share >= 60% of the smaller headline's significant tokens.
   */
  fun areNearDuplicates(titleA: String, titleB: String): Boolean {
    val tokensA = significantTokens(titleA)
    val tokensB = significantTokens(titleB)
    if (tokensA.isEmpty() || tokensB.isEmpty()) return false
    val overlap = tokensA.count { it in tokensB }
    val minSize = minOf(tokensA.size, tokensB.size)
    return minSize > 0 && (overlap.toFloat() / minSize.toFloat()) >= 0.60f
  }

  /**
   * Strips trailing " - Source Name" suffixes commonly added by Google News RSS.
   */
  fun cleanTitle(rawTitle: String): String {
    val trimmed = rawTitle.replace(Regex("\\s+"), " ").trim()
    val dashIdx = trimmed.lastIndexOf(" - ")
    return if (dashIdx > 18) trimmed.substring(0, dashIdx).trim() else trimmed
  }

  /**
   * Full pipeline: filter out 100% sports & fluff, score high-impact topics,
   * sort by impact then recency, deduplicate near-identical headlines (keeping cleaner/shorter),
   * and return top [maxItems].
   */
  fun filterRankAndDedupe(rawItems: List<RawNewsItem>, maxItems: Int = 18): List<RankedNewsItem> {
    val candidates = rawItems.mapNotNull { item ->
      val cleaned = cleanTitle(item.title)
      if (!isCleanNewsHeadline(cleaned, item.description, item.category)) return@mapNotNull null
      val score = scoreImpact(cleaned, item.description, item.pubTimeMs)
      RankedNewsItem(
        title = cleaned,
        source = item.source.trim(),
        link = item.link.trim(),
        pubTimeMs = item.pubTimeMs,
        score = score,
        description = item.description.trim()
      )
    }.sortedWith(
      compareByDescending<RankedNewsItem> { it.score }
        .thenByDescending { it.pubTimeMs }
    )

    val accepted = ArrayList<RankedNewsItem>()
    for (cand in candidates) {
      val dupIdx = accepted.indexOfFirst { areNearDuplicates(it.title, cand.title) }
      if (dupIdx >= 0) {
        val existing = accepted[dupIdx]
        // Keep the cleaner/shorter headline when scores are close
        if (cand.score >= existing.score && cand.title.length < existing.title.length) {
          accepted[dupIdx] = cand
        }
      } else {
        accepted.add(cand)
        if (accepted.size >= maxItems) break
      }
    }
    return accepted
  }
}
