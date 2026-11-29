package com.example.sports

import com.example.data.AppDiagnosticsLogger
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
 *    (stripping brackets, diacritics, FC/CF/SC/AC/نادي/فريق/منتخب/الـ).
 * 3. Merging identical matches across STREAMS and SCORES sources:
 *    - Merge key = same calendar day (Cairo) + normalized home/away team pair (order-independent)
 *      or matching team logo ID pair, regardless of kickoff minute or league name differences.
 *    - If kickoff times differ by more than 3 hours for the same pair, treat them as different matches.
 *    - Preserves all source references & streams underneath and runs a second dedupe pass.
 * 4. Resolving verified scores (BUG 1):
 *    - Nullable Int? (homeScore, awayScore) + scoreSource — never defaults to 0.
 *    - For FINISHED matches: rejects 0-0 from STREAMS sources (logs "score rejected: <match> <source> 0-0").
 *    - When FINISHED or LIVE sources disagree, prefers highest total goals, then Goal -> Prof Match -> STREAMS.
 * 5. Sorting (LIVE -> UPCOMING -> POSTPONED -> FINISHED, then kickoff ascending) and grouping by league.
 * 6. Auto-selecting the optimal stream: Arabic commentary first (or remembered language),
 *    then quality closest to 480p (or remembered quality): exact -> nearest lower -> nearest higher.
 */
object SportsMatchMergerAndSelector {

  const val MAX_MERGE_KICKOFF_DIFF_MS = 3L * 60L * 60L * 1000L // 3-hour tolerance
  private const val MAX_MERGE_KICKOFF_DIFF_MINUTES = 180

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
    register(
      "al ahly",
      "الأهلي", "الاهلي", "الاهلى", "النادي الأهلي", "الأهلي المصري", "الاهلي المصري",
      "اهلي القاهرة", "أهلي القاهرة", "al ahly", "al ahly sc", "al ahly cairo", "alahly", "ahly", "el ahly"
    )
    register(
      "primeiro de agosto",
      "أول أغسطس", "اول اغسطس", "أول اغسطس", "اول أغسطس",
      "بريميرو دي أغوستو", "بريميرو دي اغوستو", "بريميرو دي أجوستو", "بريميرو دي اجوستو",
      "بريميرو دي اوجوستو", "بريميرو دي أوجوستو", "بريميرو دى اوجوستو", "بريميرو دى أوجوستو",
      "بريميرو دى اغسطس", "بريميرو دي أغسطس", "بريميرو دى اجوستو",
      "primeiro de agosto", "1 de agosto", "1º de agosto", "1o de agosto",
      "cd primeiro de agosto", "clube desportivo primeiro de agosto", "primero de agosto"
    )
    register("petro atletico", "بترو أتلتيكو", "بترو اتلتيكو", "بترو اتليتكو", "بترو أتليتكو", "أتلتيكو بتروليوس", "petro atletico", "petro de luanda", "atletico petroleos")
    register("tp mazembe", "مازيمبي", "تي بي مازيمبي", "مازيمبى", "tp mazembe", "mazembe")
    register("simba", "سيمبا", "سيمبا التنزاني", "simba", "simba sc")
    register("young africans", "يانج أفريكانز", "يانغ أفريكانز", "يانج افريكانز", "young africans", "yanga")
    register("cr belouizdad", "شباب بلوزداد", "بلوزداد", "cr belouizdad", "belouizdad")
    register("usm alger", "اتحاد العاصمة", "إتحاد العاصمة", "اتحاد الجزائر", "usm alger", "usma")
    register("mc alger", "مولودية الجزائر", "المولودية", "mc alger", "mca")
    register("js kabylie", "شبيبة القبائل", "js kabylie", "jsk")
    register("as far", "الجيش الملكي", "الجيش الملكي المغربي", "as far", "far rabat")
    register("rs berkane", "نهضة بركان", "بركان", "rs berkane", "renaissance berkane")
    register("etoile du sahel", "النجم الساحلي", "النجم الرياضي الساحلي", "etoile du sahel", "ess")
    register("cs sfaxien", "الصفاقسي", "النادي الصفاقسي", "cs sfaxien", "sfaxien")
    register("club africain", "الإفريقي", "الافريقي التونسي", "النادي الإفريقي", "club africain")
    register("al hilal omdurman", "الهلال السوداني", "هلال أم درمان", "al hilal omdurman")
    register("al merrikh", "المريخ", "المريخ السوداني", "al merrikh", "al merreikh")
    register("asec mimosas", "أسيك ميموزا", "اسيك ميموزا", "أسيك أبيدجان", "asec mimosas", "asec")
    register("orlando pirates", "أورلاندو بايرتس", "اورلاندو بايرتس", "orlando pirates")
    register("kaizer chiefs", "كايزر تشيفز", "kaizer chiefs")
    register("stade malien", "الملعب المالي", "stade malien")
    register("sagrada esperanca", "ساجرادا", "ساغرادا إسبيرانسا", "sagrada esperanca")
    register("black bulls", "بلاك بولز", "بلاك بولز مابوتو", "black bulls", "black bulls maputo", "associação black bulls")
    register("nouadhibou", "نواذيبو", "إف سي نواذيبو", "اف سي نواذيبو", "fc nouadhibou", "nouadhibou")
    register("horoya", "حوريا", "حوريا كوناكري", "horoya", "horoya ac")
    register("real bamako", "ريال باماكو", "اس ريال باماكو", "real bamako", "as real bamako")
    register("zamalek", "الزمالك", "نادي الزمالك", "الزمالك المصري", "zamalek", "zamalek sc")
    register("pyramids", "بيراميدز", "بيراميدز اف سي", "pyramids", "pyramids fc")
    register("al masry", "المصري", "المصري البورسعيدي", "al masry", "masry")
    register("ismaily", "الإسماعيلي", "الاسماعيلي", "ismaily", "al ismaily")
    register("al ittihad alexandria", "الاتحاد السكندري", "ittihad alexandria", "al ittihad alexandria")
    register("ceramica cleopatra", "سيراميكا كليوباترا", "سيراميكا", "ceramica cleopatra")
    register("modern sport", "مودرن سبورت", "فيوتشر", "مودرن فيوتشر", "modern sport", "future fc")
    register("zed fc", "زد", "نادي زد", "زد اف سي", "zed", "zed fc")
    register("enppi", "إنبي", "انبي", "enppi")
    register("smouha", "سموحة", "سموحه", "smouha")
    register("al mokawloon", "المقاولون العرب", "المقاولون", "al mokawloon", "arab contractors")
    register("ghazl el mahalla", "غزل المحلة", "المحلة", "ghazl el mahalla")
    register("talaea el gaish", "طلائع الجيش", "الجيش", "talaea el gaish")
    register("el gouna", "الجونة", "الجونه", "el gouna")
    register("pharco", "فاركو", "pharco", "pharco fc")
    register("national bank", "البنك الأهلي", "البنك الاهلي", "national bank of egypt", "nbe")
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
    register("esperance", "الترجي", "الترجي التونسي", "الترجي الرياضي", "esperance", "esperance tunis", "est")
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
    register("hoffenheim", "هوفنهايم", "hoffenheim", "tsg hoffenheim", "tsg 1899 hoffenheim")
    register("augsburg", "أوغسبورغ", "اوغسبورغ", "أوجسبورغ", "اوجسبورغ", "augsburg", "fc augsburg")
    register("werder bremen", "فيردر بريمن", "بريمن", "werder bremen", "bremen")
    register("freiburg", "فرايبورغ", "فرايبورج", "freiburg", "sc freiburg")
    register("mainz", "ماينز", "ماينتس", "mainz", "mainz 05", "fsv mainz 05")
    register("union berlin", "يونيون برلين", "union berlin", "fc union berlin")
    register("borussia monchengladbach", "بوروسيا مونشنغلادباخ", "مونشنغلادباخ", "monchengladbach", "gladbach", "borussia monchengladbach")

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
    register("monza", "مونزا", "monza", "ac monza")

    // France & other European clubs
    register("paris saint germain", "باريس سان جيرمان", "باريس", "psg", "paris saint germain", "paris sg", "paris saint-germain")
    register("marseille", "مارسيليا", "أولمبيك مارسيليا", "marseille", "olympique marseille", "om")
    register("lyon", "ليون", "أولمبيك ليون", "lyon", "olympique lyonnais", "ol")
    register("monaco", "موناكو", "monaco", "as monaco")
    register("lille", "ليل", "lille", "losc lille")
    register("nice", "نيس", "nice", "ogc nice")
    register("toulouse", "تولوز", "toulouse", "toulouse fc")
    register("rennes", "رين", "ستاد رين", "rennes", "stade rennais")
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
      // 1. Strip anything inside brackets (...), [...], {...} BEFORE stripping prefixes/suffixes
      .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}"), " ")
      // 2. Strip Arabic diacritics & tatweel
      .replace(Regex("[\u064B-\u065F\u0670\u0640]"), "")
      // 3. Normalize Arabic letter forms
      .replace('أ', 'ا')
      .replace('إ', 'ا')
      .replace('آ', 'ا')
      .replace('ة', 'ه')
      .replace('ى', 'ي')
      .replace('ؤ', 'و')
      .replace('ئ', 'ي')
      // 4. Strip punctuation first so word-boundary stripping handles hyphens/dots cleanly
      .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
      // 5. Strip common club prefixes/suffixes (نادي / فريق / منتخب / FC / CF / SC / AC / AFC ...)
      .replace(Regex("(?:^|\\s)(?:نادي|فريق|منتخب|fc|cf|sc|ac|afc|ssc|rcd|vfb|vfl|ogc|sl|ss|as|tsg|rb|sv|fsv|bsc|club)(?=\\s|$)"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

    // 6. Strip Arabic definite article "ال" at the start of Arabic tokens (>= 2 letters remaining)
    s = s.replace(Regex("(?:^|\\s)ال(?=[\\u0621-\\u064A]{2,})"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

    return s
  }

  /**
   * Normalizes Arabic and English team names and resolves them through the bilingual alias dictionary
   * so "الأهلي" == "الاهلى" == "نادي الأهلي" == "Al Ahly FC" and "هوفنهايم (ألمانيا)" == "TSG Hoffenheim".
   */
  fun normalizeTeamName(raw: String): String {
    val norm = baseNormalizeRaw(raw)
    if (norm.isBlank()) return ""
    return TEAM_ALIASES[norm] ?: norm
  }

  /**
   * Extracts a canonical team logo identifier from a logo URL (e.g., `.../teams/529.png` -> `id:529`,
   * `.../crests/real-madrid-logo.webp` -> `slug:real-madrid`), ignoring generic placeholder filenames.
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
  fun scorePriorityRank(match: SportsMatch): Int =
    priorityRankFor(match.adapterType, match.sourceRole)

  fun priorityRankFor(adapterType: SportsAdapterType, sourceRole: SportsSourceRole): Int = when {
    adapterType == SportsAdapterType.GOAL -> 0
    adapterType == SportsAdapterType.PROF_MATCH -> 1
    sourceRole == SportsSourceRole.SCORES -> 2
    else -> 3
  }

  /**
   * Merges raw matches from multiple sports sources into deduplicated [MergedSportsMatch] cards:
   * - Merge key = same calendar day (Cairo) + normalized home/away team pair (or same logo ID pair).
   * - Ignores differences in kickoff minute or league name.
   * - Treats kickoff times differing by > 3 hours for the same pair as different matches.
   * - Runs a second dedupe pass across merged cards and logs `"merged duplicate: ..."`.
   * - Applies strict verified score rules (BUG 1) and logs `"score rejected: ... 0-0"`.
   * - Sorts LIVE -> UPCOMING -> POSTPONED -> FINISHED, and kickoff time ascending.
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
          val repLogoPair = buildLogoPairKey(rep.homeLogoUrl, rep.awayLogoUrl)
          val sameTeamsByLogo = logoPairKey.isNotBlank() && repLogoPair.isNotBlank() && logoPairKey == repLogoPair
          val sameTeamsByName = buildTeamPairKey(rep.homeTeam, rep.awayTeam) == pairKey
          if (!sameTeamsByLogo && !sameTeamsByName) return@any false

          isSameDayAndWithinThreeHours(
            epochA = rep.kickoffEpochMs,
            hhmmA = rep.kickoffTimeCairo24,
            epochB = match.kickoffEpochMs,
            hhmmB = match.kickoffTimeCairo24
          )
        }
      }

      if (targetBucket != null) {
        targetBucket.add(match)
      } else {
        buckets.add(mutableListOf(match))
      }
    }

    val firstPass = buckets.map { group -> mergeBucket(group) }
    val secondPass = dedupeMergedMatches(firstPass)

    return secondPass.sortedWith(
      compareBy<MergedSportsMatch>(
        { statusSortRank(it.status) },
        { if (it.kickoffEpochMs > 0L) it.kickoffEpochMs else Long.MAX_VALUE },
        { it.kickoffTimeCairo24.ifBlank { "99:99" } },
        { it.homeTeam }
      )
    )
  }

  private fun isSameDayAndWithinThreeHours(
    epochA: Long,
    hhmmA: String,
    epochB: Long,
    hhmmB: String
  ): Boolean {
    if (epochA > 0L && epochB > 0L) {
      val diffMs = abs(epochA - epochB)
      if (diffMs > MAX_MERGE_KICKOFF_DIFF_MS) return false
      val dayA = SportsHtmlToolkit.formatCairoDateKey(epochA)
      val dayB = SportsHtmlToolkit.formatCairoDateKey(epochB)
      // Same Cairo calendar day, or within 3h across midnight
      return dayA == dayB || diffMs <= MAX_MERGE_KICKOFF_DIFF_MS
    }

    val minA = parseHhMmMinutes(hhmmA)
    val minB = parseHhMmMinutes(hhmmB)
    if (minA != null && minB != null) {
      val diffMin = abs(minA - minB)
      val wrapDiffMin = minOf(diffMin, 24 * 60 - diffMin)
      return wrapDiffMin <= MAX_MERGE_KICKOFF_DIFF_MINUTES
    }

    // If one side has no kickoff clock (e.g., finished/live scoreboard card without clock), allow merge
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

  private data class VerifiedScoreCandidate(
    val homeScore: Int,
    val awayScore: Int,
    val sourceName: String,
    val priorityRank: Int
  )

  /**
   * Resolves verified scores across candidates for a single match:
   * - UPCOMING / POSTPONED: always (null, null, "").
   * - FINISHED: rejects 0-0 from STREAMS sources and logs `"score rejected: <match> <source> 0-0"`.
   * - FINISHED or LIVE disagreement: prefers highest total goals (`homeScore + awayScore`),
   *   breaking ties by Goal -> Prof Match -> other SCORES -> STREAMS.
   */
  private fun resolveVerifiedScore(
    matchLabel: String,
    status: MatchStatus,
    candidates: List<Triple<Pair<Int?, Int?>, SportsSourceRole, Pair<String, Int>>>
  ): Triple<Int?, Int?, String> {
    if (status != MatchStatus.LIVE && status != MatchStatus.FINISHED) {
      return Triple(null, null, "")
    }

    val valid = mutableListOf<VerifiedScoreCandidate>()
    for ((scorePair, role, sourceMeta) in candidates) {
      val h = scorePair.first
      val a = scorePair.second
      if (h == null || a == null) continue
      val sourceName = sourceMeta.first
      val rank = sourceMeta.second

      if (status == MatchStatus.FINISHED && role == SportsSourceRole.STREAMS && h == 0 && a == 0) {
        AppDiagnosticsLogger.log(
          tag = "Matches",
          message = "score rejected: $matchLabel $sourceName 0-0",
          isError = false
        )
        continue
      }

      valid.add(
        VerifiedScoreCandidate(
          homeScore = h,
          awayScore = a,
          sourceName = sourceName,
          priorityRank = rank
        )
      )
    }

    val best = valid.sortedWith(
      compareByDescending<VerifiedScoreCandidate> { it.homeScore + it.awayScore }
        .thenBy { it.priorityRank }
    ).firstOrNull() ?: return Triple(null, null, "")

    return Triple(best.homeScore, best.awayScore, best.sourceName)
  }

  private fun mergeBucket(group: List<SportsMatch>): MergedSportsMatch {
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
      if (cHome == displayAwayNorm && cAway == displayHomeNorm && displayHomeNorm != displayAwayNorm) {
        return true
      }
      val dHomeLogo = extractLogoId(displayPick.homeLogoUrl)
      val dAwayLogo = extractLogoId(displayPick.awayLogoUrl)
      val cHomeLogo = extractLogoId(candidate.homeLogoUrl)
      val cAwayLogo = extractLogoId(candidate.awayLogoUrl)
      return dHomeLogo.isNotBlank() && dAwayLogo.isNotBlank() &&
        cHomeLogo == dAwayLogo && cAwayLogo == dHomeLogo && dHomeLogo != dAwayLogo
    }

    val resolvedStatus = resolveAuthoritativeStatus(prioritized)

    val bestMinute = if (resolvedStatus == MatchStatus.LIVE) {
      prioritized.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute.orEmpty()
    } else {
      ""
    }

    val bestStatusText = prioritized.firstOrNull { it.statusText.isNotBlank() }?.statusText.orEmpty()

    val matchLabel = "${displayPick.homeTeam} vs ${displayPick.awayTeam}"
    val scoreCandidates = prioritized.map { candidate ->
      val reversed = isReversedRelativeToDisplay(candidate)
      val orientedPair = if (reversed) {
        candidate.awayScore to candidate.homeScore
      } else {
        candidate.homeScore to candidate.awayScore
      }
      val effectiveSource = candidate.scoreSource.ifBlank { candidate.sourceName }
      Triple(orientedPair, candidate.sourceRole, effectiveSource to scorePriorityRank(candidate))
    }

    val (resolvedHomeScore, resolvedAwayScore, resolvedScoreSource) = resolveVerifiedScore(
      matchLabel = matchLabel,
      status = resolvedStatus,
      candidates = scoreCandidates
    )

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

    // Strict league name priority: Goal first -> Prof Match second -> others
    val bestLeague = prioritized.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty()

    val sourceRefs = group
      .distinctBy { "${it.sourceId}|${it.matchUrl}|${it.id}" }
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

    if (sourceRefs.size > 1) {
      val sourcesJoined = sourceRefs.joinToString(", ") { it.sourceName }
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "merged duplicate: $matchLabel [$sourcesJoined]",
        isError = false
      )
    }

    val pairKey = buildTeamPairKey(displayPick.homeTeam, displayPick.awayTeam)
    val dayKey = if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoDateKey(bestEpoch) else ""
    val mergedKey = if (dayKey.isNotBlank()) "${pairKey}_$dayKey" else pairKey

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
      homeScore = resolvedHomeScore,
      awayScore = resolvedAwayScore,
      scoreSource = resolvedScoreSource,
      channelName = prioritized.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty(),
      commentatorName = prioritized.firstOrNull { it.commentatorName.isNotBlank() }?.commentatorName.orEmpty(),
      stadiumName = prioritized.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty(),
      sourceRefs = sourceRefs
    )
  }

  /**
   * Second dedupe pass across merged cards to catch any transitive team/logo overlaps
   * and log `"merged duplicate: <match> <sources>"`.
   */
  private fun dedupeMergedMatches(cards: List<MergedSportsMatch>): List<MergedSportsMatch> {
    if (cards.size <= 1) return cards

    val mergedBuckets = mutableListOf<MutableList<MergedSportsMatch>>()
    for (card in cards) {
      val pairKey = buildTeamPairKey(card.homeTeam, card.awayTeam)
      val logoKey = buildLogoPairKey(card.homeLogoUrl, card.awayLogoUrl)

      val existing = mergedBuckets.firstOrNull { bucket ->
        bucket.any { rep ->
          val repPair = buildTeamPairKey(rep.homeTeam, rep.awayTeam)
          val repLogo = buildLogoPairKey(rep.homeLogoUrl, rep.awayLogoUrl)
          val sameTeams = (pairKey.isNotBlank() && repPair == pairKey) ||
            (logoKey.isNotBlank() && repLogo.isNotBlank() && logoKey == repLogo)
          sameTeams && isSameDayAndWithinThreeHours(
            epochA = rep.kickoffEpochMs,
            hhmmA = rep.kickoffTimeCairo24,
            epochB = card.kickoffEpochMs,
            hhmmB = card.kickoffTimeCairo24
          )
        }
      }

      if (existing != null) {
        existing.add(card)
      } else {
        mergedBuckets.add(mutableListOf(card))
      }
    }

    return mergedBuckets.map { bucket ->
      if (bucket.size == 1) {
        bucket.first()
      } else {
        combineDuplicateMergedCards(bucket)
      }
    }
  }

  private fun combineDuplicateMergedCards(cards: List<MergedSportsMatch>): MergedSportsMatch {
    fun cardRank(c: MergedSportsMatch): Int =
      c.sourceRefs.minOfOrNull { priorityRankFor(it.adapterType, it.sourceRole) } ?: 3

    val prioritized = cards.sortedBy { cardRank(it) }
    val displayPick = prioritized.firstOrNull {
      ARABIC_LETTER_REGEX.containsMatchIn(it.homeTeam) && ARABIC_LETTER_REGEX.containsMatchIn(it.awayTeam)
    } ?: prioritized.first()

    val displayHomeNorm = normalizeTeamName(displayPick.homeTeam)
    val displayAwayNorm = normalizeTeamName(displayPick.awayTeam)

    fun isReversed(c: MergedSportsMatch): Boolean {
      val h = normalizeTeamName(c.homeTeam)
      val a = normalizeTeamName(c.awayTeam)
      return h == displayAwayNorm && a == displayHomeNorm && displayHomeNorm != displayAwayNorm
    }

    val status = when {
      prioritized.any { it.status == MatchStatus.LIVE } -> MatchStatus.LIVE
      prioritized.any { it.status == MatchStatus.FINISHED } -> MatchStatus.FINISHED
      prioritized.any { it.status == MatchStatus.POSTPONED } -> MatchStatus.POSTPONED
      else -> MatchStatus.UPCOMING
    }

    val scoreCandidates = prioritized.map { c ->
      val pair = if (isReversed(c)) c.awayScore to c.homeScore else c.homeScore to c.awayScore
      val sourceRefForScore = c.sourceRefs.firstOrNull {
        it.sourceName.equals(c.scoreSource, ignoreCase = true)
      } ?: c.sourceRefs.minByOrNull { priorityRankFor(it.adapterType, it.sourceRole) }
      val role = sourceRefForScore?.sourceRole ?: SportsSourceRole.STREAMS
      val rank = sourceRefForScore?.let { priorityRankFor(it.adapterType, it.sourceRole) } ?: cardRank(c)
      val name = c.scoreSource.ifBlank { sourceRefForScore?.sourceName.orEmpty() }
      Triple(pair, role, name to rank)
    }

    val matchLabel = "${displayPick.homeTeam} vs ${displayPick.awayTeam}"
    val (homeScore, awayScore, scoreSource) = resolveVerifiedScore(matchLabel, status, scoreCandidates)

    val combinedRefs = cards
      .flatMap { it.sourceRefs }
      .distinctBy { "${it.sourceId}|${it.matchUrl}|${it.matchId}" }
      .sortedWith(
        compareBy<MatchSourceRef>(
          { if (it.sourceRole == SportsSourceRole.STREAMS) 0 else 1 },
          { priorityRankFor(it.adapterType, it.sourceRole) }
        )
      )

    val sourcesJoined = combinedRefs.joinToString(", ") { it.sourceName }
    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "merged duplicate: $matchLabel [$sourcesJoined]",
      isError = false
    )

    val bestEpoch = prioritized.firstOrNull { it.kickoffEpochMs > 0L }?.kickoffEpochMs ?: 0L
    val bestTimeCairo = prioritized.firstOrNull { it.kickoffTimeCairo24.isNotBlank() }?.kickoffTimeCairo24
      ?: if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoTime24(bestEpoch) else ""
    val pairKey = buildTeamPairKey(displayPick.homeTeam, displayPick.awayTeam)
    val dayKey = if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoDateKey(bestEpoch) else ""
    val mergedKey = if (dayKey.isNotBlank()) "${pairKey}_$dayKey" else pairKey

    return MergedSportsMatch(
      mergedKey = mergedKey,
      homeTeam = displayPick.homeTeam,
      awayTeam = displayPick.awayTeam,
      homeLogoUrl = prioritized.mapNotNull {
        val u = if (isReversed(it)) it.awayLogoUrl else it.homeLogoUrl
        u.takeIf { s -> s.isNotBlank() }
      }.firstOrNull().orEmpty(),
      awayLogoUrl = prioritized.mapNotNull {
        val u = if (isReversed(it)) it.homeLogoUrl else it.awayLogoUrl
        u.takeIf { s -> s.isNotBlank() }
      }.firstOrNull().orEmpty(),
      leagueName = prioritized.firstOrNull { it.leagueName.isNotBlank() }?.leagueName.orEmpty(),
      leagueLogoUrl = prioritized.firstOrNull { it.leagueLogoUrl.isNotBlank() }?.leagueLogoUrl.orEmpty(),
      kickoffEpochMs = bestEpoch,
      kickoffTimeCairo24 = bestTimeCairo,
      status = status,
      statusText = prioritized.firstOrNull { it.statusText.isNotBlank() }?.statusText.orEmpty(),
      liveMinute = if (status == MatchStatus.LIVE) {
        prioritized.firstOrNull { it.liveMinute.isNotBlank() }?.liveMinute.orEmpty()
      } else "",
      homeScore = homeScore,
      awayScore = awayScore,
      scoreSource = scoreSource,
      channelName = prioritized.firstOrNull { it.channelName.isNotBlank() }?.channelName.orEmpty(),
      commentatorName = prioritized.firstOrNull { it.commentatorName.isNotBlank() }?.commentatorName.orEmpty(),
      stadiumName = prioritized.firstOrNull { it.stadiumName.isNotBlank() }?.stadiumName.orEmpty(),
      sourceRefs = combinedRefs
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
