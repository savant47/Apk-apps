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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

// Precompiled top-level Regex constants so zero Regex instances are ever allocated inside loops or composables
private val ARABIC_LETTER_REGEX = Regex("[\\u0621-\\u064A]")
private val BRACKETS_REGEX = Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}")
private val DIACRITICS_REGEX = Regex("[\u064B-\u065F\u0670\u0640]")
private val NON_ALNUM_ARABIC_REGEX = Regex("[^a-z0-9\\u0621-\\u064A]+")
private val CLUB_AFFIX_REGEX =
  Regex("(?:^|\\s)(?:نادي|فريق|منتخب|fc|cf|sc|ac|afc|ssc|rcd|vfb|vfl|ogc|sl|ss|as|tsg|rb|sv|fsv|bsc|club)(?=\\s|$)")
private val AGE_GROUP_AFFIX_REGEX =
  Regex("(?:^|\\s)(?:تحت\\s*\\d{1,2}|u\\s*-?\\s*\\d{1,2}|under\\s*\\d{1,2}|للناشئين|الناشئين|للشباب|الشباب\\s+تحت|عاما|سنه|سنة)(?=\\s|$)")
private val DEFINITE_AL_REGEX = Regex("(?:^|\\s)ال(?=[\\u0621-\\u064A]{2,})")
private val WHITESPACE_REGEX = Regex("\\s+")
private val LOGO_SUFFIX_REGEX = Regex("[-_](?:logo|crest|badge|icon|\\d+x\\d+)$")
private val DIGITS_ONLY_REGEX = Regex("^(\\d{2,8})$")
private val HH_MM_REGEX = Regex("^(\\d{1,2}):(\\d{2})$")

private val GENERIC_LOGO_FILENAMES = setOf(
  "default", "placeholder", "logo", "team", "blank", "empty", "noimage",
  "no-image", "avatar", "crest", "badge", "icon", "unknown", "missing", "image", "img"
)

private fun precompileBaseNormalizeRaw(raw: String): String {
  if (raw.isBlank()) return ""
  var s = SportsHtmlToolkit.toWesternDigits(raw).lowercase()
    .replace(BRACKETS_REGEX, " ")
    .replace(DIACRITICS_REGEX, "")
    .replace('أ', 'ا')
    .replace('إ', 'ا')
    .replace('آ', 'ا')
    .replace('ة', 'ه')
    .replace('ى', 'ي')
    .replace('ؤ', 'و')
    .replace('ئ', 'ي')
    .replace(NON_ALNUM_ARABIC_REGEX, " ")
    .replace(AGE_GROUP_AFFIX_REGEX, " ")
    .replace(CLUB_AFFIX_REGEX, " ")
    .replace(WHITESPACE_REGEX, " ")
    .trim()

  s = s.replace(DEFINITE_AL_REGEX, " ")
    .replace(AGE_GROUP_AFFIX_REGEX, " ")
    .replace(WHITESPACE_REGEX, " ")
    .trim()

  return s
}

/**
 * Top-level precompiled bilingual Arabic <-> English canonical team alias dictionary.
 */
private val PRECOMPILED_TEAM_ALIASES: Map<String, String> = buildMap {
  fun register(canonical: String, vararg variants: String) {
    put(canonical, canonical)
    for (v in variants) {
      val norm = precompileBaseNormalizeRaw(v)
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
  register("tottenham", "توتنهام", "توتنهام هوتسبير", "توتنهام هوتسبر", "tottenham", "tottenham hotspur", "spurs")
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
  register("sunderland", "سندرلاند", "sunderland", "sunderland afc")
  register("hull city", "هال سيتي", "hull city", "hull")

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
  register("como", "كومو", "como", "como 1907")
  register("udinese", "أودينيزي", "اودينيزي", "udinese")
  register("sassuolo", "ساسولو", "ساسوولو", "sassuolo")

  // France & other European clubs
  register("paris saint germain", "باريس سان جيرمان", "باريس", "psg", "paris saint germain", "paris sg", "paris saint-germain")
  register("marseille", "مارسيليا", "أولمبيك مارسيليا", "marseille", "olympique marseille", "om")
  register("lyon", "ليون", "أولمبيك ليون", "lyon", "olympique lyonnais", "ol")
  register("monaco", "موناكو", "monaco", "as monaco")
  register("lille", "ليل", "lille", "losc lille")
  register("nice", "نيس", "nice", "ogc nice")
  register("toulouse", "تولوز", "toulouse", "toulouse fc")
  register("rennes", "رين", "ستاد رين", "rennes", "stade rennais")
  register("auxerre", "أوكسير", "اوكسير", "auxerre", "aj auxerre")
  register("benfica", "بنفيكا", "benfica", "sl benfica")
  register("porto", "بورتو", "porto", "fc porto")
  register("sporting cp", "سبورتنج لشبونة", "سبورتينغ لشبونة", "sporting", "sporting cp", "sporting lisbon")
  register("ajax", "أياكس", "اياكس", "أياكس أمستردام", "ajax", "ajax amsterdam")
  register("psv", "آيندهوفن", "ايندهوفن", "psv", "psv eindhoven")
  register("feyenoord", "فينورد", "feyenoord")
  register("galatasaray", "جالطة سراي", "جلطة سراي", "غلطة سراي", "galatasaray")
  register("fenerbahce", "فنربخشة", "فنربخشه", "fenerbahce")
  register("besiktas", "بشكتاش", "بيشكتاش", "besiktas")
  register("trabzonspor", "طرابزون سبور", "طرابزون", "trabzonspor")
  register("goztepe", "غوز تبة", "جوزتيبي", "غوزتيبي", "goztepe")
  register("lecce", "ليتشي", "ليتشى", "lecce", "us lecce")
  register("cagliari", "كالياري", "كاليارى", "cagliari")
  register("espanyol", "إسبانيول", "اسبانيول", "espanyol", "rcd espanyol")
  register("ir tanger", "اتحاد طنجة", "إتحاد طنجة", "ir tanger", "ittihad tanger")
  register("hassania agadir", "حسنية أكادير", "حسنية اكادير", "حسنية أغادير", "hassania agadir", "husa")
  register("union touarga", "اتحاد تواركة", "إتحاد تواركة", "union touarga", "uts rabat")
  register("kawkab marrakech", "الكوكب المراكشي", "كوكب مراكش", "kawkab marrakech", "kacm")
  register("celtic", "سلتيك", "سيلتيك", "celtic")
  register("rangers", "رينجرز", "rangers")

  // National teams (World Cup, U17/U20/U23 World Cup, Arab, African, European, Asian, Americas)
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
  register("lebanon", "لبنان", "lebanon")
  register("libya", "ليبيا", "libya")
  register("sudan", "السودان", "sudan")
  register("mauritania", "موريتانيا", "mauritania")
  register("yemen", "اليمن", "yemen")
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
  register("uruguay", "أوروجواي", "اوروجواي", "أوروغواي", "اوروغواي", "uruguay")
  register("colombia", "كولومبيا", "colombia")
  register("chile", "تشيلي", "تشيلى", "شيلي", "chile")
  register("paraguay", "باراجواي", "باراغواي", "باراجواى", "paraguay")
  register("venezuela", "فنزويلا", "venezuela")
  register("ecuador", "الإكوادور", "الاكوادور", "ecuador")
  register("peru", "بيرو", "peru")
  register("bolivia", "بوليفيا", "bolivia")
  register("usa", "أمريكا", "امريكا", "الولايات المتحدة", "usa", "united states")
  register("mexico", "المكسيك", "mexico")
  register("canada", "كندا", "canada")
  register("panama", "بنما", "panama")
  register("costa rica", "كوستاريكا", "costa rica")
  register("honduras", "هندوراس", "honduras")
  register("el salvador", "السلفادور", "el salvador")
  register("haiti", "هايتي", "هايتى", "haiti")
  register("japan", "اليابان", "japan")
  register("south korea", "كوريا الجنوبية", "south korea", "korea republic")
  register("north korea", "كوريا الشمالية", "north korea", "korea dpr")
  register("uzbekistan", "أوزبكستان", "اوزبكستان", "أوزباكستان", "اوزباكستان", "uzbekistan")
  register("tajikistan", "طاجيكستان", "طاجكستان", "tajikistan")
  register("indonesia", "إندونيسيا", "اندونيسيا", "indonesia")
  register("australia", "أستراليا", "استراليا", "australia")
  register("new zealand", "نيوزيلندا", "نيوزلندا", "new zealand")
  register("iran", "إيران", "ايران", "iran")
  register("new caledonia", "كاليدونيا الجديدة", "new caledonia")
  register("fiji", "فيجي", "فيجى", "fiji")
  register("senegal", "السنغال", "senegal")
  register("nigeria", "نيجيريا", "nigeria")
  register("ivory coast", "كوت ديفوار", "ساحل العاج", "ivory coast", "cote d ivoire")
  register("cameroon", "الكاميرون", "cameroon")
  register("ghana", "غانا", "ghana")
  register("mozambique", "موزمبيق", "موزامبيق", "mozambique")
  register("burkina faso", "بوركينا فاسو", "burkina faso")
  register("mali", "مالي", "مالى", "mali")
  register("zambia", "زامبيا", "zambia")
  register("uganda", "أوغندا", "اوغندا", "uganda")
  register("south africa", "جنوب أفريقيا", "جنوب افريقيا", "south africa")
  register("angola", "أنجولا", "انجولا", "أنغولا", "angola")
  register("dr congo", "الكونغو", "الكونغو الديمقراطية", "dr congo", "congo dr")
  register("guinea", "غينيا", "guinea")
  register("tanzania", "تنزانيا", "tanzania")
  register("ireland", "أيرلندا", "ايرلندا", "جمهورية أيرلندا", "ireland", "republic of ireland")
  register("austria", "النمسا", "austria")
  register("switzerland", "سويسرا", "switzerland")
  register("czechia", "التشيك", "جمهورية التشيك", "czechia", "czech republic")
  register("poland", "بولندا", "poland")
  register("denmark", "الدنمارك", "الدنمرك", "denmark")
  register("sweden", "السويد", "sweden")
  register("norway", "النرويج", "norway")
  register("serbia", "صربيا", "serbia")
  register("turkey", "تركيا", "turkey", "turkiye")
  register("ukraine", "أوكرانيا", "اوكرانيا", "ukraine")
  register("scotland", "اسكتلندا", "إسكتلندا", "scotland")
  register("wales", "ويلز", "wales")
}

/**
 * Pure, high-speed, zero-regex-allocation engine for:
 * 1. Extracting canonical team logo IDs from logo URLs (with bounded memoization).
 * 2. Normalizing Arabic & English club/national team names using [PRECOMPILED_TEAM_ALIASES].
 * 3. Merging identical matches across STREAMS and SCORES sources in O(N) via HashMaps instead of O(N^2) linear scans.
 * 4. Resolving verified scores (BUG 1) and logging each rejected 0-0 score at most once per match per fetch.
 * 5. Sorting (LIVE -> UPCOMING -> POSTPONED -> FINISHED, then kickoff ascending) and grouping by league.
 * 6. Auto-selecting the optimal stream: Arabic commentary first, then quality closest to 480p.
 */
object SportsMatchMergerAndSelector {

  const val MAX_MERGE_KICKOFF_DIFF_MS = 3L * 60L * 60L * 1000L // 3-hour tolerance
  private const val MAX_MERGE_KICKOFF_DIFF_MINUTES = 180

  private val normalizedTeamCache = ConcurrentHashMap<String, String>(512)
  private val extractedLogoIdCache = ConcurrentHashMap<String, String>(512)

  /**
   * Normalizes Arabic and English team names and resolves them through [PRECOMPILED_TEAM_ALIASES].
   */
  fun normalizeTeamName(raw: String): String {
    if (raw.isBlank()) return ""
    normalizedTeamCache[raw]?.let { return it }
    val norm = precompileBaseNormalizeRaw(raw)
    val resolved = if (norm.isBlank()) "" else (PRECOMPILED_TEAM_ALIASES[norm] ?: norm)
    if (normalizedTeamCache.size > 4096) normalizedTeamCache.clear()
    normalizedTeamCache[raw] = resolved
    return resolved
  }

  /**
   * Extracts a canonical team logo identifier from a logo URL (e.g., `.../teams/529.png` -> `id:529`,
   * `.../crests/real-madrid-logo.webp` -> `slug:real-madrid`), ignoring generic placeholder filenames.
   */
  fun extractLogoId(logoUrl: String): String {
    val clean = logoUrl.trim()
    if (clean.isBlank() || clean.startsWith("data:", ignoreCase = true)) return ""
    extractedLogoIdCache[clean]?.let { return it }

    val path = try {
      URI(clean).path.orEmpty()
    } catch (_: Exception) {
      clean.substringBefore('?').substringBefore('#')
    }
    val lastSeg = path.trimEnd('/').substringAfterLast('/').lowercase()
    val result = if (lastSeg.isBlank()) {
      ""
    } else {
      val stem = lastSeg
        .substringBeforeLast('.')
        .replace(LOGO_SUFFIX_REGEX, "")
        .trim()
      if (stem.isBlank() || stem in GENERIC_LOGO_FILENAMES) {
        ""
      } else {
        val digitsOnly = DIGITS_ONLY_REGEX.find(stem)?.groupValues?.getOrNull(1)
        if (!digitsOnly.isNullOrBlank()) "id:$digitsOnly"
        else if (stem.length >= 3) "slug:$stem" else ""
      }
    }
    if (extractedLogoIdCache.size > 4096) extractedLogoIdCache.clear()
    extractedLogoIdCache[clean] = result
    return result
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
   * 0 = Official Arabic/Global Authorities: Yallakora, FilGoal, Goal (SCORES)
   * 1 = ESPN, Prof Match (SCORES)
   * 2 = Any other SCORES source
   * 3 = STREAMS sources (LivesTV HD, Yacine, Yacine TV Pro, KooraLive, Yalla Shoot, EgyLive, LiveHD, Generic)
   */
  fun scorePriorityRank(match: SportsMatch): Int =
    priorityRankFor(match.adapterType, match.sourceRole)

  fun priorityRankFor(adapterType: SportsAdapterType, sourceRole: SportsSourceRole): Int = when {
    adapterType == SportsAdapterType.YALLAKORA ||
      adapterType == SportsAdapterType.FILGOAL ||
      adapterType == SportsAdapterType.GOAL -> 0
    adapterType == SportsAdapterType.ESPN ||
      adapterType == SportsAdapterType.PROF_MATCH -> 1
    sourceRole == SportsSourceRole.SCORES -> 2
    else -> 3
  }

  /**
   * Merges raw matches from multiple sports sources into deduplicated [MergedSportsMatch] cards in O(N):
   * - Merge key = same calendar day (Cairo) + normalized home/away team pair (or same logo ID pair).
   * - Ignores differences in kickoff minute or league name.
   * - Treats kickoff times differing by > 3 hours for the same pair as different matches.
   * - Runs a second dedupe pass across merged cards and logs `"merged duplicate: ..."`.
   * - Applies strict verified score rules (BUG 1) and logs `"score rejected: ... 0-0"` at most once per match per fetch.
   * - Sorts LIVE -> UPCOMING -> POSTPONED -> FINISHED, and kickoff time ascending.
   */
  fun mergeAndSortMatches(
    rawMatches: List<SportsMatch>,
    loggedRejectedScores: MutableSet<String> = mutableSetOf(),
    emitLogs: Boolean = true
  ): List<MergedSportsMatch> {
    if (rawMatches.isEmpty()) return emptyList()

    val buckets = ArrayList<MutableList<SportsMatch>>(minOf(rawMatches.size, 256))
    val byTeamPair = HashMap<String, MutableList<MutableList<SportsMatch>>>(256)
    val byLogoPair = HashMap<String, MutableList<MutableList<SportsMatch>>>(256)

    for (match in rawMatches) {
      val pairKey = buildTeamPairKey(match.homeTeam, match.awayTeam)
      if (pairKey.isBlank()) continue
      val logoPairKey = buildLogoPairKey(match.homeLogoUrl, match.awayLogoUrl)

      var targetBucket: MutableList<SportsMatch>? = null

      val teamCandidates = byTeamPair[pairKey]
      if (teamCandidates != null) {
        targetBucket = teamCandidates.firstOrNull { bucket ->
          val rep = bucket[0]
          isSameDayAndWithinThreeHours(
            epochA = rep.kickoffEpochMs,
            hhmmA = rep.kickoffTimeCairo24,
            epochB = match.kickoffEpochMs,
            hhmmB = match.kickoffTimeCairo24
          )
        }
      }

      if (targetBucket == null && logoPairKey.isNotBlank()) {
        val logoCandidates = byLogoPair[logoPairKey]
        if (logoCandidates != null) {
          targetBucket = logoCandidates.firstOrNull { bucket ->
            val rep = bucket[0]
            isSameDayAndWithinThreeHours(
              epochA = rep.kickoffEpochMs,
              hhmmA = rep.kickoffTimeCairo24,
              epochB = match.kickoffEpochMs,
              hhmmB = match.kickoffTimeCairo24
            )
          }
        }
      }

      if (targetBucket != null) {
        targetBucket.add(match)
        if (logoPairKey.isNotBlank()) {
          val list = byLogoPair.getOrPut(logoPairKey) { ArrayList(2) }
          if (!list.contains(targetBucket)) list.add(targetBucket)
        }
      } else {
        val newBucket = ArrayList<SportsMatch>(4).apply { add(match) }
        buckets.add(newBucket)
        byTeamPair.getOrPut(pairKey) { ArrayList(2) }.add(newBucket)
        if (logoPairKey.isNotBlank()) {
          byLogoPair.getOrPut(logoPairKey) { ArrayList(2) }.add(newBucket)
        }
      }
    }

    val firstPass = buckets.map { group ->
      mergeBucket(group, loggedRejectedScores, emitLogs)
    }
    val secondPass = dedupeMergedMatches(firstPass, loggedRejectedScores, emitLogs)

    return secondPass.sortedWith(
      compareBy<MergedSportsMatch>(
        { statusSortRank(it.status) },
        { if (it.status != MatchStatus.FINISHED && it.hasStreams) 0 else 1 },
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
      return dayA == dayB || diffMs <= MAX_MERGE_KICKOFF_DIFF_MS
    }

    val minA = parseHhMmMinutes(hhmmA)
    val minB = parseHhMmMinutes(hhmmB)
    if (minA != null && minB != null) {
      val diffMin = abs(minA - minB)
      val wrapDiffMin = minOf(diffMin, 24 * 60 - diffMin)
      return wrapDiffMin <= MAX_MERGE_KICKOFF_DIFF_MINUTES
    }

    return true
  }

  private fun parseHhMmMinutes(hhmm: String): Int? {
    if (hhmm.isBlank()) return null
    val m = HH_MM_REGEX.find(SportsHtmlToolkit.toWesternDigits(hhmm).trim()) ?: return null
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
   * - FINISHED: rejects 0-0 from STREAMS sources and logs `"score rejected: <match> <source> 0-0"`
   *   at most once per match per fetch.
   * - FINISHED or LIVE disagreement: prefers highest total goals (`homeScore + awayScore`),
   *   breaking ties by Goal -> Prof Match -> other SCORES -> STREAMS.
   */
  private fun resolveVerifiedScore(
    matchPairKey: String,
    matchLabel: String,
    status: MatchStatus,
    candidates: List<Triple<Pair<Int?, Int?>, SportsSourceRole, Pair<String, Int>>>,
    loggedRejectedScores: MutableSet<String>,
    emitLogs: Boolean
  ): Triple<Int?, Int?, String> {
    if (status != MatchStatus.LIVE && status != MatchStatus.FINISHED) {
      return Triple(null, null, "")
    }

    val hasAuthoritativeScore = candidates.any { (pair, role, _) ->
      role == SportsSourceRole.SCORES && pair.first != null && pair.second != null
    }

    val valid = mutableListOf<VerifiedScoreCandidate>()
    for ((scorePair, role, sourceMeta) in candidates) {
      val h = scorePair.first
      val a = scorePair.second
      if (h == null || a == null) continue
      val sourceName = sourceMeta.first
      val rank = sourceMeta.second

      if (role == SportsSourceRole.STREAMS && h == 0 && a == 0 &&
        (status == MatchStatus.FINISHED || hasAuthoritativeScore)
      ) {
        if (emitLogs && loggedRejectedScores.add("$matchPairKey|$sourceName")) {
          AppDiagnosticsLogger.log(
            tag = "Matches",
            message = "score rejected: $matchLabel $sourceName 0-0",
            isError = false
          )
        }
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

    // Prefer official SCORES sources over STREAMS sources whenever an official score is present
    val officialCandidates = valid.filter { it.priorityRank <= 2 }
    val pool = officialCandidates.ifEmpty { valid }

    val best = pool.sortedWith(
      compareByDescending<VerifiedScoreCandidate> { it.homeScore + it.awayScore }
        .thenBy { it.priorityRank }
    ).firstOrNull() ?: return Triple(null, null, "")

    return Triple(best.homeScore, best.awayScore, best.sourceName)
  }

  private fun mergeBucket(
    group: List<SportsMatch>,
    loggedRejectedScores: MutableSet<String>,
    emitLogs: Boolean
  ): MergedSportsMatch {
    val prioritized = group.sortedBy { scorePriorityRank(it) }
    val authority = prioritized.first()

    val displayPick = prioritized.firstOrNull {
      ARABIC_LETTER_REGEX.containsMatchIn(it.homeTeam) && ARABIC_LETTER_REGEX.containsMatchIn(it.awayTeam)
    } ?: authority

    val displayHomeNorm = normalizeTeamName(displayPick.homeTeam)
    val displayAwayNorm = normalizeTeamName(displayPick.awayTeam)
    val dHomeLogo = extractLogoId(displayPick.homeLogoUrl)
    val dAwayLogo = extractLogoId(displayPick.awayLogoUrl)

    fun isReversedRelativeToDisplay(candidate: SportsMatch): Boolean {
      val cHome = normalizeTeamName(candidate.homeTeam)
      val cAway = normalizeTeamName(candidate.awayTeam)
      if (cHome == displayAwayNorm && cAway == displayHomeNorm && displayHomeNorm != displayAwayNorm) {
        return true
      }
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

    val pairKey = if (displayHomeNorm <= displayAwayNorm) {
      "$displayHomeNorm|$displayAwayNorm"
    } else {
      "$displayAwayNorm|$displayHomeNorm"
    }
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
      matchPairKey = pairKey,
      matchLabel = matchLabel,
      status = resolvedStatus,
      candidates = scoreCandidates,
      loggedRejectedScores = loggedRejectedScores,
      emitLogs = emitLogs
    )

    val bestEpoch = prioritized.firstOrNull { it.kickoffEpochMs > 0L }?.kickoffEpochMs ?: 0L
    val bestTimeCairo = prioritized.firstOrNull { it.kickoffTimeCairo24.isNotBlank() }?.kickoffTimeCairo24
      ?: if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoTime24(bestEpoch) else ""

    val bestHomeLogo = prioritized.firstNotNullOfOrNull { candidate ->
      val url = if (isReversedRelativeToDisplay(candidate)) candidate.awayLogoUrl else candidate.homeLogoUrl
      url.takeIf { it.isNotBlank() }
    }.orEmpty()

    val bestAwayLogo = prioritized.firstNotNullOfOrNull { candidate ->
      val url = if (isReversedRelativeToDisplay(candidate)) candidate.homeLogoUrl else candidate.awayLogoUrl
      url.takeIf { it.isNotBlank() }
    }.orEmpty()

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

    if (emitLogs && sourceRefs.size > 1) {
      val sourcesJoined = sourceRefs.joinToString(", ") { it.sourceName }
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "merged duplicate: $matchLabel [$sourcesJoined]",
        isError = false
      )
    }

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
   * Second dedupe pass across merged cards in O(N) using HashMaps to catch any transitive team/logo overlaps
   * and log `"merged duplicate: <match> <sources>"`.
   */
  private fun dedupeMergedMatches(
    cards: List<MergedSportsMatch>,
    loggedRejectedScores: MutableSet<String>,
    emitLogs: Boolean
  ): List<MergedSportsMatch> {
    if (cards.size <= 1) return cards

    val mergedBuckets = ArrayList<MutableList<MergedSportsMatch>>(cards.size)
    val byTeamPair = HashMap<String, MutableList<MutableList<MergedSportsMatch>>>(cards.size)
    val byLogoPair = HashMap<String, MutableList<MutableList<MergedSportsMatch>>>(cards.size)

    for (card in cards) {
      val pairKey = buildTeamPairKey(card.homeTeam, card.awayTeam)
      val logoKey = buildLogoPairKey(card.homeLogoUrl, card.awayLogoUrl)

      var existing: MutableList<MergedSportsMatch>? = null
      if (pairKey.isNotBlank()) {
        existing = byTeamPair[pairKey]?.firstOrNull { bucket ->
          val rep = bucket[0]
          isSameDayAndWithinThreeHours(
            epochA = rep.kickoffEpochMs,
            hhmmA = rep.kickoffTimeCairo24,
            epochB = card.kickoffEpochMs,
            hhmmB = card.kickoffTimeCairo24
          )
        }
      }
      if (existing == null && logoKey.isNotBlank()) {
        existing = byLogoPair[logoKey]?.firstOrNull { bucket ->
          val rep = bucket[0]
          isSameDayAndWithinThreeHours(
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
        val newBucket = ArrayList<MergedSportsMatch>(2).apply { add(card) }
        mergedBuckets.add(newBucket)
        if (pairKey.isNotBlank()) byTeamPair.getOrPut(pairKey) { ArrayList(2) }.add(newBucket)
        if (logoKey.isNotBlank()) byLogoPair.getOrPut(logoKey) { ArrayList(2) }.add(newBucket)
      }
    }

    return mergedBuckets.map { bucket ->
      if (bucket.size == 1) {
        bucket.first()
      } else {
        combineDuplicateMergedCards(bucket, loggedRejectedScores, emitLogs)
      }
    }
  }

  private fun combineDuplicateMergedCards(
    cards: List<MergedSportsMatch>,
    loggedRejectedScores: MutableSet<String>,
    emitLogs: Boolean
  ): MergedSportsMatch {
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

    val pairKey = buildTeamPairKey(displayPick.homeTeam, displayPick.awayTeam)
    val matchLabel = "${displayPick.homeTeam} vs ${displayPick.awayTeam}"
    val (homeScore, awayScore, scoreSource) = resolveVerifiedScore(
      matchPairKey = pairKey,
      matchLabel = matchLabel,
      status = status,
      candidates = scoreCandidates,
      loggedRejectedScores = loggedRejectedScores,
      emitLogs = emitLogs
    )

    val combinedRefs = cards
      .flatMap { it.sourceRefs }
      .distinctBy { "${it.sourceId}|${it.matchUrl}|${it.matchId}" }
      .sortedWith(
        compareBy<MatchSourceRef>(
          { if (it.sourceRole == SportsSourceRole.STREAMS) 0 else 1 },
          { priorityRankFor(it.adapterType, it.sourceRole) }
        )
      )

    if (emitLogs) {
      val sourcesJoined = combinedRefs.joinToString(", ") { it.sourceName }
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "merged duplicate: $matchLabel [$sourcesJoined]",
        isError = false
      )
    }

    val bestEpoch = prioritized.firstOrNull { it.kickoffEpochMs > 0L }?.kickoffEpochMs ?: 0L
    val bestTimeCairo = prioritized.firstOrNull { it.kickoffTimeCairo24.isNotBlank() }?.kickoffTimeCairo24
      ?: if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoTime24(bestEpoch) else ""
    val dayKey = if (bestEpoch > 0L) SportsHtmlToolkit.formatCairoDateKey(bestEpoch) else ""
    val mergedKey = if (dayKey.isNotBlank()) "${pairKey}_$dayKey" else pairKey

    return MergedSportsMatch(
      mergedKey = mergedKey,
      homeTeam = displayPick.homeTeam,
      awayTeam = displayPick.awayTeam,
      homeLogoUrl = prioritized.firstNotNullOfOrNull {
        val u = if (isReversed(it)) it.awayLogoUrl else it.homeLogoUrl
        u.takeIf { s -> s.isNotBlank() }
      }.orEmpty(),
      awayLogoUrl = prioritized.firstNotNullOfOrNull {
        val u = if (isReversed(it)) it.homeLogoUrl else it.awayLogoUrl
        u.takeIf { s -> s.isNotBlank() }
      }.orEmpty(),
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
   * 2. Quality closest to [preferredQualityHeight] (default: `480`):
   *    - Exact match wins immediately.
   *    - Otherwise nearest LOWER quality (e.g., 360p before 720p).
   *    - Otherwise nearest HIGHER quality.
   * 3. Tie-breaker: direct media stream (`m3u8`/`mp4`) over embed iframe.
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

    fun sourceReliabilityRank(sourceId: String): Int = when {
      sourceId.contains("koora", ignoreCase = true) -> 0
      sourceId.contains("yalla_shoot", ignoreCase = true) -> 1
      sourceId.contains("livestv", ignoreCase = true) -> 2
      sourceId.contains("yacine", ignoreCase = true) -> 3
      sourceId.contains("egylive", ignoreCase = true) -> 4
      sourceId.contains("livehd", ignoreCase = true) -> 5
      else -> 6
    }

    val exactMatches = langPool.filter { it.qualityHeight == targetQuality }
    if (exactMatches.isNotEmpty()) {
      return exactMatches.sortedWith(
        compareByDescending<SportsStreamOption> { it.isDirectMedia }
          .thenBy { sourceReliabilityRank(it.sourceId) }
      ).first()
    }

    val lowerMatches = langPool.filter { it.qualityHeight in 1 until targetQuality }
    if (lowerMatches.isNotEmpty()) {
      return lowerMatches.sortedWith(
        compareBy<SportsStreamOption> { targetQuality - it.qualityHeight }
          .thenByDescending { it.isDirectMedia }
          .thenBy { sourceReliabilityRank(it.sourceId) }
      ).first()
    }

    val higherMatches = langPool.filter { it.qualityHeight > targetQuality }
    if (higherMatches.isNotEmpty()) {
      return higherMatches.sortedWith(
        compareBy<SportsStreamOption> { it.qualityHeight - targetQuality }
          .thenByDescending { it.isDirectMedia }
          .thenBy { sourceReliabilityRank(it.sourceId) }
      ).first()
    }

    return langPool.sortedWith(
      compareByDescending<SportsStreamOption> { it.isDirectMedia }
        .thenBy { sourceReliabilityRank(it.sourceId) }
    ).first()
  }
}
