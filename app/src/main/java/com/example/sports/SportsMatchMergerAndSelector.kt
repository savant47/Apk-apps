package com.example.sports

import com.example.model.MatchSourceRef
import com.example.model.MatchStatus
import com.example.model.MergedSportsMatch
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsSourceRole
import com.example.model.SportsStreamOption
import java.net.URI
import kotlin.math.abs

/**
 * Pure, unit-testable engine for:
 * 1. Extracting canonical team logo IDs from logo URLs.
 * 2. Normalizing Arabic & English club/national team names using a bilingual alias dictionary
 *    (stripping FC/CF/SC/AC/نادي/الـ).
 * 3. Merging identical matches across STREAMS and SCORES sources:
 *    - First by matching logo URL ID pair
 *    - Otherwise by normalized/aliased team name pair + kickoff within 20 minutes
 *    while preserving all source references & streams underneath.
 * 4. Resolving score & status with strict priority: Goal -> Prof Match -> STREAMS sources,
 *    never inventing fake "0 - 0" scores.
 * 5. Sorting (LIVE -> UPCOMING -> POSTPONED -> FINISHED, then kickoff ascending) and grouping by league.
 * 6. Auto-selecting the optimal stream: Arabic commentary first (or remembered language),
 *    then quality closest to 480p (or remembered quality): exact -> nearest lower -> nearest higher.
 */
object SportsMatchMergerAndSelector {

  const val MERGE_KICKOFF_WINDOW_MS = 20L * 60L * 1000L // 20-minute window

  private val GENERIC_LOGO_FILENAMES = setOf(
    "default", "placeholder", "logo", "team", "blank", "empty", "noimage",
    "no-image", "avatar", "crest", "badge", "icon", "unknown", "missing", "image", "img"
  )

  private val ARABIC_LETTER_REGEX = Regex("[\\u0621-\\u064A]")

  /**
   * Bilingual Arabic <-> English canonical team alias dictionary.
   * All keys are already stripped/normalized via [baseNormalizeRaw].
   */
  private val TEAM_ALIASES: Map<String, String> = buildMap {
    fun register(canonical: String, vararg variants: String) {
      put(canonical, canonical)
      for (v in variants) {
        val norm = baseNormalizeRaw(v)
        if (norm.isNotBlank()) put(norm, canonical)
      }
    }

    // Egyptian & Arab / African clubs
    register("al ahly", "الأهلي", "الاهلي", "الاهلى", "النادي الأهلي", "الأهلي المصري", "al ahly", "al ahly cairo", "alahly", "ahly")
    register("zamalek", "الزمالك", "نادي الزمالك", "zamalek", "zamalek sc")
    register("pyramids", "بيراميدز", "pyramids", "pyramids fc")
    register("al masry", "المصري", "المصري البورسعيدي", "al masry", "masry")
    register("ismaily", "الإسماعيلي", "الاسماعيلي", "ismaily", "al ismaily")
    register("al ittihad alexandria", "الاتحاد السكندري", "ittihad alexandria", "al ittihad alexandria")
    register("al hilal", "الهلال", "الهلال السعودي", "al hilal", "al hilal riyadh", "hilal")
    register("al nassr", "النصر", "النصر السعودي", "al nassr", "al nasr", "nassr")
    register("al ittihad", "الاتحاد", "اتحاد جدة", "الاتحاد السعودي", "al ittihad", "al ittihad jeddah", "ittihad")
    register("al ahli saudi", "الأهلي السعودي", "اهلي جدة", "أهلي جدة", "al ahli saudi", "al ahli jeddah", "ahli saudi")
    register("al shabab", "الشباب", "الشباب السعودي", "al shabab", "shabab")
    register("al ettifaq", "الاتفاق", "al ettifaq", "ettifaq")
    register("al taawoun", "التعاون", "al taawoun", "taawoun")
    register("al qadsiah", "القادسية", "al qadsiah", "qadsiah")
    register("raja casablanca", "الرجاء", "الرجاء البيضاوي", "الرجاء الرياضي", "raja", "raja casablanca")
    register("wydad casablanca", "الوداد", "الوداد البيضاوي", "الوداد الرياضي", "wydad", "wydad casablanca", "wydad ac")
    register("esperance", "الترجي", "الترجي التونسي", "esperance", "esperance tunis", "est")
    register("mamelodi sundowns", "صن داونز", "ماميلودي صن داونز", "sundowns", "mamelodi sundowns")
    register("al sadd", "السد", "السد القطري", "al sadd", "sadd")
    register("al duhail", "الدحيل", "al duhail", "duhail")
    register("al ain", "العين", "العين الإماراتي", "al ain", "ain")

    // Spain (La Liga)
    register("real madrid", "ريال مدريد", "الريال", "real madrid", "real madrid cf")
    register("barcelona", "برشلونة", "برشلونه", "barcelona", "fc barcelona", "barca")
    register("atletico madrid", "أتلتيكو مدريد", "اتلتيكو مدريد", "أتليتكو مدريد", "atletico madrid", "atletico de madrid", "atl madrid")
    register("sevilla", "إشبيلية", "اشبيلية", "اشبيليه", "sevilla", "sevilla fc")
    register("valencia", "فالنسيا", "valencia", "valencia cf")
    register("real betis", "ريال بيتيس", "بيتيس", "real betis", "betis")
    register("villarreal", "فياريال", "villarreal", "villarreal cf")
    register("athletic bilbao", "أتلتيك بلباو", "اتلتيك بلباو", "أتليتك بيلباو", "athletic bilbao", "athletic club")
    register("real sociedad", "ريال سوسيداد", "سوسيداد", "real sociedad", "sociedad")
    register("girona", "جيرونا", "girona", "girona fc")
    register("getafe", "خيتافي", "getafe", "getafe cf")
    register("celta vigo", "سيلتا فيغو", "سيلتا فيجو", "celta vigo", "celta")
    register("mallorca", "مايوركا", "ريال مايوركا", "mallorca", "rcd mallorca")
    register("osasuna", "أوساسونا", "اوساسونا", "osasuna")

    // England (Premier League)
    register("manchester city", "مانشستر سيتي", "مان سيتي", "السيتي", "manchester city", "man city")
    register("manchester united", "مانشستر يونايتد", "مان يونايتد", "اليونايتد", "manchester united", "man united", "man utd")
    register("liverpool", "ليفربول", "liverpool", "liverpool fc")
    register("arsenal", "أرسنال", "ارسنال", "آرسنال", "arsenal", "arsenal fc")
    register("chelsea", "تشيلسي", "chelsea", "chelsea fc")
    register("tottenham", "توتنهام", "توتنهام هوتسبير", "tottenham", "tottenham hotspur", "spurs")
    register("newcastle", "نيوكاسل", "نيوكاسل يونايتد", "newcastle", "newcastle united")
    register("aston villa", "أستون فيلا", "استون فيلا", "aston villa")
    register("west ham", "وست هام", "وست هام يونايتد", "west ham", "west ham united")
    register("brighton", "برايتون", "brighton", "brighton hove albion")
    register("everton", "إيفرتون", "ايفرتون", "everton")
    register("fulham", "فولهام", "fulham")
    register("brentford", "برينتفورد", "brentford")
    register("crystal palace", "كريستال بالاس", "crystal palace")
    register("nottingham forest", "نوتنغهام فورست", "نوتينجهام فورست", "nottingham forest", "nottm forest")
    register("wolverhampton", "وولفرهامبتون", "ولفرهامبتون", "wolves", "wolverhampton", "wolverhampton wanderers")
    register("bournemouth", "بورنموث", "bournemouth", "afc bournemouth")
    register("leicester", "ليستر سيتي", "ليستر", "leicester", "leicester city")

    // Germany (Bundesliga)
    register("bayern munich", "بايرن ميونخ", "بايرن ميونيخ", "البايرن", "bayern munich", "bayern munchen", "fc bayern", "bayern")
    register("borussia dortmund", "بوروسيا دورتموند", "بروسيا دورتموند", "دورتموند", "borussia dortmund", "dortmund", "bvb")
    register("bayer leverkusen", "باير ليفركوزن", "ليفركوزن", "bayer leverkusen", "leverkusen")
    register("rb leipzig", "لايبزيج", "لايبزيغ", "آر بي لايبزيج", "rb leipzig", "leipzig")
    register("eintracht frankfurt", "آينتراخت فرانكفورت", "اينتراخت فرانكفورت", "فرانكفورت", "eintracht frankfurt", "frankfurt")
    register("stuttgart", "شتوتغارت", "شتوتجارت", "stuttgart", "vfb stuttgart")
    register("wolfsburg", "فولفسبورغ", "فولفسبورج", "wolfsburg", "vfl wolfsburg")

    // Italy (Serie A)
    register("inter milan", "إنتر ميلان", "انتر ميلان", "الإنتر", "انتر", "inter", "inter milan", "internazionale")
    register("ac milan", "ميلان", "إي سي ميلان", "اي سي ميلان", "ميلانو", "ac milan", "milan")
    register("juventus", "يوفنتوس", "اليوفي", "juventus", "juve")
    register("napoli", "نابولي", "napoli", "ssc napoli")
    register("roma", "روما", "إي إس روما", "roma", "as roma")
    register("lazio", "لاتسيو", "lazio", "ss lazio")
    register("atalanta", "أتالانتا", "اتالانتا", "atalanta")
    register("fiorentina", "فيورنتينا", "fiorentina")
    register("bologna", "بولونيا", "bologna")
    register("torino", "تورينو", "torino")

    // France & other European clubs
    register("paris saint germain", "باريس سان جيرمان", "باريس", "psg", "paris saint germain", "paris sg", "paris saint-germain")
    register("marseille", "مارسيليا", "أولمبيك مارسيليا", "marseille", "olympique marseille", "om")
    register("lyon", "ليون", "أولمبيك ليون", "lyon", "olympique lyonnais", "ol")
    register("monaco", "موناكو", "monaco", "as monaco")
    register("lille", "ليل", "lille", "losc lille")
    register("nice", "نيس", "nice", "ogc nice")
    register("benfica", "بنفيكا", "benfica", "sl benfica")
    register("porto", "بورتو", "porto", "fc porto")
    register("sporting cp", "سبورتنج لشبونة", "سبورتينغ لشبونة", "sporting", "sporting cp", "sporting lisbon")
    register("ajax", "أياكس", "اياكس", "أياكس أمستردام", "ajax", "ajax amsterdam")
    register("psv", "آيندهوفن", "ايندهوفن", "psv", "psv eindhoven")
    register("feyenoord", "فينورد", "feyenoord")
    register("galatasaray", "جالطة سراي", "غلطة سراي", "galatasaray")
    register("fenerbahce", "فنربخشة", "فنربخشه", "fenerbahce")
    register("besiktas", "بشكتاش", "besiktas")
    register("celtic", "سلتيك", "سيلتيك", "celtic")
    register("rangers", "رينجرز", "rangers")

    // National teams
    register("egypt", "مصر", "منتخب مصر", "egypt")
    register("saudi arabia", "السعودية", "السعوديه", "منتخب السعودية", "saudi arabia", "ksa")
    register("morocco", "المغرب", "منتخب المغرب", "morocco")
    register("algeria", "الجزائر", "منتخب الجزائر", "algeria")
    register("tunisia", "تونس", "منتخب تونس", "tunisia")
    register("jordan", "الأردن", "الاردن", "منتخب الأردن", "jordan")
    register("iraq", "العراق", "منتخب العراق", "iraq")
    register("qatar", "قطر", "منتخب قطر", "qatar")
    register("uae", "الإمارات", "الامارات", "منتخب الإمارات", "uae", "united arab emirates")
    register("palestine", "فلسطين", "منتخب فلسطين", "palestine")
    register("syria", "سوريا", "منتخب سوريا", "syria")
    register("oman", "عمان", "عُمان", "oman")
    register("bahrain", "البحرين", "bahrain")
    register("kuwait", "الكويت", "kuwait")
    register("argentina", "الأرجنتين", "الارجنتين", "argentina")
    register("brazil", "البرازيل", "brazil")
    register("france", "فرنسا", "france")
    register("england", "إنجلترا", "انجلترا", "انكلترا", "england")
    register("spain", "إسبانيا", "اسبانيا", "spain")
    register("germany", "ألمانيا", "المانيا", "germany")
    register("portugal", "البرتغال", "portugal")
    register("italy", "إيطاليا", "ايطاليا", "italy")
    register("netherlands", "هولندا", "netherlands", "holland")
    register("belgium", "بلجيكا", "belgium")
    register("croatia", "كرواتيا", "croatia")
    register("uruguay", "أوروجواي", "اوروجواي", "أوروغواي", "uruguay")
    register("colombia", "كولومبيا", "colombia")
    register("usa", "أمريكا", "الولايات المتحدة", "usa", "united states")
    register("mexico", "المكسيك", "mexico")
    register("japan", "اليابان", "japan")
    register("south korea", "كوريا الجنوبية", "south korea", "korea republic")
    register("senegal", "السنغال", "senegal")
    register("nigeria", "نيجيريا", "nigeria")
    register("ivory coast", "كوت ديفوار", "ساحل العاج", "ivory coast", "cote d ivoire")
    register("cameroon", "الكاميرون", "cameroon")
    register("ghana", "غانا", "ghana")
  }

  private fun baseNormalizeRaw(raw: String): String {
    if (raw.isBlank()) return ""
    var s = SportsHtmlToolkit.toWesternDigits(raw).lowercase()
      // Strip Arabic diacritics & tatweel
      .replace(Regex("[\u064B-\u065F\u0670\u0640]"), "")
      // Normalize Arabic letter forms
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace('ؤ', 'و')
      .replace('ئ', 'ي')
      // Strip common club prefixes/suffixes (FC / CF / SC / AC / نادي / فريق / منتخب)
      .replace(Regex("(?:^|\\s)(?:نادي|فريق|منتخب|fc|sc|cf|ac|afc|ssc|rcd|vfb|vfl|ogc|sl|ss|as|club)(?=\\s|$)"), " ")
      // Strip punctuation
      .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

    // Remove leading Arabic definite article "ال" on the first word for looser matching
    if (s.startsWith("ال") && s.length > 4) {
      s = s.removePrefix("ال")
    }
    return s.trim()
  }

  /**
   * Normalizes Arabic and English team names and resolves them through the bilingual alias dictionary
   * so "الأهلي" == "الاهلى" == "نادي الأهلي" == "Al Ahly FC" and "ريال مدريد" == "Real Madrid CF".
   */
  fun normalizeTeamName(raw: String): String {
    val norm = baseNormalizeRaw(raw)
    if (norm.isBlank()) return ""
    return TEAM_ALIASES[norm] ?: norm
  }

  /**
   * Extracts a canonical team logo identifier from a logo URL (e.g., `.../teams/529.png` -> `529`,
   * `.../crests/real-madrid-logo.webp` -> `real-madrid`), ignoring generic placeholder filenames.
   */
  fun extractLogoId(logoUrl: String): String {
    val clean = logoUrl.trim()
    if (clean.isBlank() || clean.startsWith("data:", ignoreCase = true)) return ""
    val path = try {
      URI(clean).path.orEmpty()
    } catch (_: Exception) {
      clean.substringBefore('?').substringBefore('#')
    }
    val lastSeg = path.trimEnd('/').substringAfterLast('/').lowercase()
    if (lastSeg.isBlank()) return ""
    val stem = lastSeg
      .substringBeforeLast('.')
      .replace(Regex("[-_](?:logo|crest|badge|icon|\\d+x\\d+)$"), "")
      .trim()
    if (stem.isBlank() || stem in GENERIC_LOGO_FILENAMES) return ""
    // Numeric API-Football / CDN team IDs are the strongest match key
    val digitsOnly = Regex("^(\\d{2,8})$").find(stem)?.groupValues?.getOrNull(1)
    if (!digitsOnly.isNullOrBlank()) return "id:$digitsOnly"
    return if (stem.length >= 3) "slug:$stem" else ""
  }

  /**
   * Builds a direction-agnostic pair key from normalized/aliased team names.
   */
  fun buildTeamPairKey(homeTeam: String, awayTeam: String): String {
    val a = normalizeTeamName(homeTeam)
    val b = normalizeTeamName(awayTeam)
    if (a.isBlank() || b.isBlank()) return ""
    return if (a <= b) "$a|$b" else "$b|$a"
  }

  /**
   * Builds a direction-agnostic logo ID pair key when both home & away logo URLs carry real IDs.
   */
  fun buildLogoPairKey(homeLogoUrl: String, awayLogoUrl: String): String {
    val a = extractLogoId(homeLogoUrl)
    val b = extractLogoId(awayLogoUrl)
    if (a.isBlank() || b.isBlank() || a == b) return ""
    return if (a <= b) "$a|$b" else "$b|$a"
  }

  /**
   * Score & status source priority:
   * 0 = Goal (SCORES)
   * 1 = Prof Match (SCORES)
   * 2 = Any other SCORES source
   * 3 = STREAMS sources (Yalla Shoot, EgyLive, LiveHD, Yacine, Generic)
   */
  fun scorePriorityRank(match: SportsMatch): Int = when {
    match.adapterType == SportsAdapterType.GOAL -> 0
    match.adapterType == SportsAdapterType.PROF_MATCH -> 1
    match.sourceRole == SportsSourceRole.SCORES -> 2
    else -> 3
  }

  /**
   * Merges raw matches from multiple sports sources into deduplicated [MergedSportsMatch] cards:
   * 1. First matches by identical logo URL ID pair.
   * 2. Otherwise matches by normalized/aliased team name pair + kickoff within 20 minutes.
   * Then sorts LIVE -> UPCOMING -> POSTPONED -> FINISHED, and kickoff time ascending.
   */
  fun mergeAndSortMatches(rawMatches: List<SportsMatch>): List<MergedSportsMatch> {
    if (rawMatches.isEmpty()) return emptyList()

    val buckets = mutableListOf<MutableList<SportsMatch>>()

    for (match in rawMatches) {
      val pairKey = buildTeamPairKey(match.homeTeam, match.awayTeam)
      if (pairKey.isBlank()) continue
      val logoPairKey = buildLogoPairKey(match.homeLogoUrl, match.awayLogoUrl)

      val targetBucket = buckets.firstOrNull { existing ->
        existing.any { rep ->
          // Priority 1: Exact same logo URL ID pair
          val repLogoPair = buildLogoPairKey(rep.homeLogoUrl, rep.awayLogoUrl)
          if (logoPairKey.isNotBlank() && repLogoPair.isNotBlank() && logoPairKey == repLogoPair) {
            return@any isKickoffCompatible(rep, match)
          }

          // Priority 2: Normalized + aliased team names AND kickoff within 20 minutes
          val repPairKey = buildTeamPairKey(rep.homeTeam, rep.awayTeam)
          if (repPairKey != pairKey) return@any false
          isKickoffCompatible(rep, match)
        }
      }

      if (targetBucket != null) {
        targetBucket.add(match)
      } else {
        buckets.add(mutableListOf(match))
      }
    }

    return buckets.map { group -> mergeBucket(group) }
      .sortedWith(
        compareBy<MergedSportsMatch>(
          { statusSortRank(it.status) },
          { if (it.kickoffEpochMs > 0L) it.kickoffEpochMs else Long.MAX_VALUE },
          { it.kickoffTimeCairo24.ifBlank { "99:99" } },
          { it.homeTeam }
        )
      )
  }

  private fun isKickoffCompatible(a: SportsMatch, b: SportsMatch): Boolean {
    if (a.kickoffEpochMs > 0L && b.kickoffEpochMs > 0L) {
      return abs(a.kickoffEpochMs - b.kickoffEpochMs) <= MERGE_KICKOFF_WINDOW_MS
    }
    val minA = parseHhMmMinutes(a.kickoffTimeCairo24)
    val minB = parseHhMmMinutes(b.kickoffTimeCairo24)
    if (minA != null && minB != null) {
      val diff = abs(minA - minB)
      val wrapDiff = minOf(diff, 24 * 60 - diff)
      return wrapDiff <= 20
    }
    // If one side has no kickoff time (e.g. a live/finished card showing score instead of clock), allow merge
    return true
  }

  private fun parseHhMmMinutes(hhmm: String): Int? {
    val m = Regex("^(\\d{1,2}):(\\d{2})$").find(SportsHtmlToolkit.toWesternDigits(hhmm).trim()) ?: return null
    val h = m.groupValues[1].toIntOrNull() ?: return null
    val min = m.groupValues[2].toIntOrNull() ?: return null
    if (h !in 0..23 || min !in 0..59) return null
    return h * 60 + min
  }

  private fun statusSortRank(status: MatchStatus): Int = when (status) {
    MatchStatus.LIVE -> 0
    MatchStatus.UPCOMING -> 1
    MatchStatus.POSTPONED -> 2
    MatchStatus.FINISHED -> 3
  }

  private fun mergeBucket(group: List<SportsMatch>): MergedSportsMatch {
    // Sort candidates by score/status authority: Goal -> Prof Match -> other SCORES -> STREAMS
    val prioritized = group.sortedBy { scorePriorityRank(it) }
    val authority = prioritized.first()

    // Prefer Arabic display team names when available so English-only SCORES sources pair nicely with Arabic UI
    val displayPick = prioritized.firstOrNull {
      ARABIC_LETTER_REGEX.containsMatchIn(it.homeTeam) && ARABIC_LETTER_REGEX.containsMatchIn(it.awayTeam)
    } ?: authority

    val displayHomeNorm = normalizeTeamName(displayPick.homeTeam)
    val displayAwayNorm = normalizeTeamName(displayPick.awayTeam)

    fun isReversedRelativeToDisplay(candidate: SportsMatch): Boolean {
      val cHome = normalizeTeamName(candidate.homeTeam)
      val cAway = normalizeTeamName(candidate.awayTeam)
      return cHome == displayAwayNorm && cAway == displayHomeNorm && displayHomeNorm != displayAwayNorm
    }

    // Status resolution: follow Goal -> Prof Match -> STREAMS priority
    val resolvedStatus = resolveAuthoritativeStatus(prioritized)

    // Minute resolution: highest-priority source with a live minute
    val bestMinute = if (resolvedStatus == MatchStatus.LIVE) {
      prioritized.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute.orEmpty()
    } else {
      ""
    }

    val bestStatusText = prioritized.firstOrNull { it.statusText.isNotBlank() }?.statusText.orEmpty()

    // Score resolution: Goal -> Prof Match -> STREAMS; NEVER invent a fake "0 - 0" for upcoming/postponed matches!
    val (scoreHome, scoreAway) = if (resolvedStatus == MatchStatus.LIVE || resolvedStatus == MatchStatus.FINISHED) {
      val scoreSource = prioritized.firstOrNull {
        it.scoreHome.isNotBlank() && it.scoreAway.isNotBlank()
      }
      if (scoreSource != null) {
        if (isReversedRelativeToDisplay(scoreSource)) {
          scoreSource.scoreAway to scoreSource.scoreHome
        } else {
          scoreSource.scoreHome to scoreSource.scoreAway
        }
      } else {
        "" to ""
      }
    } else {
      "" to ""
    }

    val bestEpoch = prioritized.firstOrNull { it.kickoffEpochMs > 0L }?.kickoffEpochMs ?: 0L
    val bestTimeCairo = prioritized.firstOrNull { it.kickoffTimeCairo24.isNotBlank() }?.kickoffTimeCairo24
      ?: if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoTime24(bestEpoch) else ""

    val bestHomeLogo = prioritized.mapNotNull { candidate ->
      val url = if (isReversedRelativeToDisplay(candidate)) candidate.awayLogoUrl else candidate.homeLogoUrl
      url.takeIf { it.isNotBlank() }
    }.firstOrNull().orEmpty()

    val bestAwayLogo = prioritized.mapNotNull { candidate ->
      val url = if (isReversedRelativeToDisplay(candidate)) candidate.homeLogoUrl else candidate.awayLogoUrl
      url.takeIf { it.isNotBlank() }
    }.firstOrNull().orEmpty()

    val bestLeague = prioritized.firstOrNull {
      it.leagueName.isNotBlank() && ARABIC_LETTER_REGEX.containsMatchIn(it.leagueName)
    }?.leagueName ?: prioritized.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty()

    val sourceRefs = group
      .distinctBy { "${it.sourceId}|${it.matchUrl}" }
      .sortedWith(
        compareBy<SportsMatch>(
          { if (it.sourceRole == SportsSourceRole.STREAMS) 0 else 1 },
          { scorePriorityRank(it) }
        )
      )
      .map {
        MatchSourceRef(
          sourceId = it.sourceId,
          sourceName = it.sourceName,
          sourceRole = it.sourceRole,
          adapterType = it.adapterType,
          matchId = it.id,
          matchUrl = it.matchUrl
        )
      }

    val pairKey = buildTeamPairKey(displayPick.homeTeam, displayPick.awayTeam)
    val mergedKey = if (bestEpoch > 0L) "${pairKey}_${bestEpoch / (60 * 60 * 1000L)}" else pairKey

    return MergedSportsMatch(
      mergedKey = mergedKey,
      homeTeam = displayPick.homeTeam,
      awayTeam = displayPick.awayTeam,
      homeLogoUrl = bestHomeLogo,
      awayLogoUrl = bestAwayLogo,
      leagueName = bestLeague,
      leagueLogoUrl = prioritized.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty(),
      kickoffEpochMs = bestEpoch,
      kickoffTimeCairo24 = bestTimeCairo,
      status = resolvedStatus,
      statusText = bestStatusText,
      liveMinute = bestMinute,
      scoreHome = scoreHome,
      scoreAway = scoreAway,
      channelName = prioritized.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty(),
      commentatorName = prioritized.firstOrNull { it.commentatorName.isNotBlank() }?.commentatorName.orEmpty(),
      stadiumName = prioritized.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty(),
      sourceRefs = sourceRefs
    )
  }

  /**
   * Resolves match status prioritizing Goal -> Prof Match -> STREAMS.
   * Within the highest authority tier present, returns its status directly;
   * if multiple sources share the same tier, prefers LIVE > FINISHED > POSTPONED > UPCOMING.
   */
  private fun resolveAuthoritativeStatus(prioritized: List<SportsMatch>): MatchStatus {
    val bestRank = scorePriorityRank(prioritized.first())
    val topTier = prioritized.filter { scorePriorityRank(it) == bestRank }
    return when {
      topTier.any { it.status == MatchStatus.LIVE } -> MatchStatus.LIVE
      topTier.any { it.status == MatchStatus.FINISHED } -> MatchStatus.FINISHED
      topTier.any { it.status == MatchStatus.POSTPONED } -> MatchStatus.POSTPONED
      else -> {
        // If top-tier SCORES source says UPCOMING, trust it unless it had no explicit status text
        // and another source explicitly reports LIVE or FINISHED with a real score.
        val topHasExplicitStatus = topTier.any { it.statusText.isNotBlank() || it.kickoffTimeCairo24.isNotBlank() }
        if (topHasExplicitStatus) {
          MatchStatus.UPCOMING
        } else {
          when {
            prioritized.any { it.status == MatchStatus.LIVE } -> MatchStatus.LIVE
            prioritized.any { it.status == MatchStatus.FINISHED } -> MatchStatus.FINISHED
            prioritized.any { it.status == MatchStatus.POSTPONED } -> MatchStatus.POSTPONED
            else -> MatchStatus.UPCOMING
          }
        }
      }
    }
  }

  /**
   * Groups matches by competition/league name while preserving status & kickoff order inside each group.
   */
  fun groupByLeague(matches: List<MergedSportsMatch>): List<Pair<String, List<MergedSportsMatch>>> {
    if (matches.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<MergedSportsMatch>>()
    for (match in matches) {
      val league = match.leagueName.ifBlank { "بطولات ومباريات أخرى" }
      grouped.getOrPut(league) { mutableListOf() }.add(match)
    }
    return grouped.entries.map { it.key to it.value }
  }

  /**
   * Selects the best default stream strictly following the user's rules:
   * 1. Preferred commentary language first (default: Arabic `"ar"`, or user's last chosen language).
   *    If no stream matches the preferred language, falls back to Arabic, then all streams.
   * 2. Quality closest to [preferredQualityHeight] (default: `480`):
   *    - Exact match (e.g., 480p) wins immediately.
   *    - Otherwise prefer the **nearest LOWER** quality (e.g., 360p before 720p).
   *    - Otherwise pick the **nearest HIGHER** quality (e.g., 720p before 1080p).
   *    - Unknown/auto quality (0) is selected only if no numeric quality exists in the candidate pool.
   * 3. Tie-breaker: direct media stream (`m3u8`/`mp4`) over embed iframe for smoother playback in NativeTvExoPlayer.
   */
  fun selectBestStream(
    streams: List<SportsStreamOption>,
    preferredLanguage: String = "ar",
    preferredQualityHeight: Int = 480
  ): SportsStreamOption? {
    if (streams.isEmpty()) return null
    val targetLang = preferredLanguage.trim().lowercase().ifBlank { "ar" }
    val targetQuality = preferredQualityHeight.coerceAtLeast(144)

    val langPool = streams.filter { it.languageCode.equals(targetLang, ignoreCase = true) }
      .ifEmpty {
        if (targetLang != "ar") {
          streams.filter { it.languageCode.equals("ar", ignoreCase = true) }
        } else emptyList()
      }
      .ifEmpty { streams }

    val exactMatches = langPool.filter { it.qualityHeight == targetQuality }
    if (exactMatches.isNotEmpty()) {
      return exactMatches.sortedByDescending { it.isDirectMedia }.first()
    }

    val lowerMatches = langPool.filter { it.qualityHeight in 1 until targetQuality }
    if (lowerMatches.isNotEmpty()) {
      return lowerMatches.sortedWith(
        compareBy<SportsStreamOption> { targetQuality - it.qualityHeight }
          .thenByDescending { it.isDirectMedia }
      ).first()
    }

    val higherMatches = langPool.filter { it.qualityHeight > targetQuality }
    if (higherMatches.isNotEmpty()) {
      return higherMatches.sortedWith(
        compareBy<SportsStreamOption> { it.qualityHeight - targetQuality }
          .thenByDescending { it.isDirectMedia }
      ).first()
    }

    return langPool.sortedByDescending { it.isDirectMedia }.first()
  }
}
