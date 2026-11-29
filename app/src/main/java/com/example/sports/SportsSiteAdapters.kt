package com.example.sports

import com.example.data.AppDiagnosticsLogger
import com.example.model.MatchGoalEvent
import com.example.model.MatchLineup
import com.example.model.MatchStatus
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsStreamOption
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Factory creating the dedicated adapter implementation for each configured sports source.
 */
object SportsAdapterFactory {
  fun create(config: SportsSourceConfig): SportsSourceAdapter {
    return when (config.adapterType) {
      SportsAdapterType.YALLA_SHOOT -> YallaShootAdapter(config)
      SportsAdapterType.PROF_MATCH -> ProfMatchAdapter(config)
      SportsAdapterType.EGY_LIVE -> EgyLiveAdapter(config)
      SportsAdapterType.GENERIC -> GenericSportsSiteAdapter(config)
    }
  }
}

/**
 * Shared resilient Jsoup parser base for Arabic football streaming portals.
 * Each concrete site adapter overrides site-specific CSS selectors and timezone assumptions,
 * while strictly extracting ONLY real fields present in the HTML (never inventing matches/data).
 */
abstract class BaseSportsHtmlAdapter(
  override val sourceConfig: SportsSourceConfig
) : SportsSourceAdapter {

  protected open val matchCardSelectors: List<String> = listOf(
    ".AY_Match",
    ".match-container",
    ".match-card",
    ".match-event",
    ".alba_sports_events-event_item",
    ".matches-list > li",
    ".match-item",
    "article.match",
    "div[class*='match-box']",
    "div[class*='match_item']"
  )

  protected open val homeNameSelectors: List<String> = listOf(
    ".MT_Team.TM1 .TM_Name",
    ".team-a .team-name",
    ".right-team .team-name",
    ".first-team .team-name",
    ".team1 .team-name",
    ".home-team .name",
    ".team-name:eq(0)",
    ".TM_Name:eq(0)"
  )

  protected open val awayNameSelectors: List<String> = listOf(
    ".MT_Team.TM2 .TM_Name",
    ".team-b .team-name",
    ".left-team .team-name",
    ".second-team .team-name",
    ".team2 .team-name",
    ".away-team .name",
    ".team-name:eq(1)",
    ".TM_Name:eq(1)"
  )

  protected open val homeLogoSelectors: List<String> = listOf(
    ".MT_Team.TM1 img",
    ".team-a img",
    ".right-team img",
    ".first-team img",
    ".team1 img",
    ".home-team img"
  )

  protected open val awayLogoSelectors: List<String> = listOf(
    ".MT_Team.TM2 img",
    ".team-b img",
    ".left-team img",
    ".second-team img",
    ".team2 img",
    ".away-team img"
  )

  protected open val scoreSelectors: List<String> = listOf(
    ".MT_Result",
    ".match-result",
    ".result",
    ".score",
    ".match-score"
  )

  protected open val timeSelectors: List<String> = listOf(
    ".MT_Time",
    ".match-time",
    ".match-timing",
    ".time",
    "time"
  )

  protected open val statusSelectors: List<String> = listOf(
    ".MT_Stat",
    ".match-status",
    ".status",
    ".stat",
    ".live-badge",
    ".match-state"
  )

  protected open val leagueSelectors: List<String> = listOf(
    ".MT_Info li:last-child",
    ".league-name",
    ".championship",
    ".tournament",
    ".cup",
    ".match-info li:contains(الدوري), .match-info li:contains(كأس), .match-info li:contains(دوري), .match-info li:contains(بطولة)"
  )

  protected open val defaultOffsetHoursFromUtc: Int = 2 // Cairo UTC+2

  override suspend fun getLiveMatches(): List<SportsMatch> {
    return getTodayMatches().filter { it.status == MatchStatus.LIVE }
  }

  override suspend fun getTodayMatches(): List<SportsMatch> {
    val doc = SportsHtmlToolkit.fetchDocumentWithRetry(
      url = sourceConfig.baseUrl,
      sourceName = sourceConfig.name
    )
    return parseMatchesDocument(doc)
  }

  override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? {
    val matchUrl = matchId.trim()
    if (!matchUrl.startsWith("http", ignoreCase = true)) return null
    val doc = SportsHtmlToolkit.fetchDocumentWithRetry(
      url = matchUrl,
      sourceName = sourceConfig.name,
      referer = sourceConfig.baseUrl
    )
    return parseDetailsDocument(doc, matchUrl)
  }

  override suspend fun getStreams(matchId: String): List<SportsStreamOption> {
    val matchUrl = matchId.trim()
    if (!matchUrl.startsWith("http", ignoreCase = true)) return emptyList()
    val doc = SportsHtmlToolkit.fetchDocumentWithRetry(
      url = matchUrl,
      sourceName = sourceConfig.name,
      referer = sourceConfig.baseUrl
    )
    return parseStreamsDocument(doc, matchUrl)
  }

  protected open fun parseMatchesDocument(doc: Document): List<SportsMatch> {
    val results = mutableListOf<SportsMatch>()
    val seenUrlsOrPairs = mutableSetOf<String>()

    var cardElements: List<Element> = emptyList()
    for (selector in matchCardSelectors) {
      val found = doc.select(selector)
      if (found.size >= 1) {
        cardElements = found
        break
      }
    }

    // Fallback structural discovery if site updated class names: look for containers holding 2 team images + a link
    if (cardElements.isEmpty()) {
      cardElements = doc.select("a[href]").filter { anchor ->
        val imgs = anchor.select("img")
        val text = anchor.text().trim()
        imgs.size >= 2 && text.length in 6..260
      }
    }

    for (card in cardElements) {
      val parsed = parseSingleMatchCard(card) ?: continue
      val dedupeKey = parsed.matchUrl.ifBlank { "${parsed.homeTeam}|${parsed.awayTeam}|${parsed.kickoffTimeCairo24}" }
      if (seenUrlsOrPairs.add(dedupeKey)) {
        results.add(parsed)
      }
    }

    if (results.isEmpty()) {
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "Parser found 0 match cards on [${sourceConfig.name}] (${sourceConfig.baseUrl})",
        isError = false
      )
    }
    return results
  }

  protected open fun parseSingleMatchCard(card: Element): SportsMatch? {
    var homeTeam = firstNonBlankText(card, homeNameSelectors)
    var awayTeam = firstNonBlankText(card, awayNameSelectors)

    // Generic 2-team extraction fallback from img alt / title attributes inside the card
    if (homeTeam.isBlank() || awayTeam.isBlank()) {
      val teamImgs = card.select("img").filter { img ->
        val alt = img.attr("alt").trim()
        alt.length in 2..45 && !alt.contains("logo", ignoreCase = true) && !alt.contains("icon", ignoreCase = true)
      }
      if (teamImgs.size >= 2) {
        if (homeTeam.isBlank()) homeTeam = teamImgs[0].attr("alt").trim()
        if (awayTeam.isBlank()) awayTeam = teamImgs[1].attr("alt").trim()
      }
    }

    homeTeam = cleanTeamLabel(homeTeam)
    awayTeam = cleanTeamLabel(awayTeam)
    if (homeTeam.isBlank() || awayTeam.isBlank() || homeTeam.equals(awayTeam, ignoreCase = true)) {
      return null
    }

    val linkEl = if (card.tagName().equals("a", ignoreCase = true)) card else card.selectFirst("a[href]")
    val matchUrl = SportsHtmlToolkit.resolveUrl(
      sourceConfig.baseUrl,
      linkEl?.attr("href").orEmpty()
    )
    if (matchUrl.isBlank()) return null

    val homeLogo = extractImageUrl(card, homeLogoSelectors, fallbackIndex = 0)
    val awayLogo = extractImageUrl(card, awayLogoSelectors, fallbackIndex = 1)

    // Score parsing (only when real digits exist)
    val rawScoreText = SportsHtmlToolkit.toWesternDigits(firstNonBlankText(card, scoreSelectors))
    val scorePair = extractScorePair(rawScoreText)

    // Kickoff time parsing (ISO/unix data attributes preferred, else visible text)
    val timeEl = firstMatchingElement(card, timeSelectors)
    val isoAttr = listOf(
      card.attr("data-start"),
      card.attr("data-time"),
      card.attr("data-timestamp"),
      timeEl?.attr("data-start").orEmpty(),
      timeEl?.attr("data-time").orEmpty(),
      timeEl?.attr("datetime").orEmpty(),
      card.selectFirst("[data-start]")?.attr("data-start").orEmpty(),
      card.selectFirst("[data-time]")?.attr("data-time").orEmpty()
    ).firstOrNull { it.isNotBlank() }.orEmpty()

    val visibleTime = timeEl?.text().orEmpty()
    val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
      isoOrAttr = isoAttr,
      visibleTimeText = visibleTime,
      sourceOffsetHoursFromUtc = defaultOffsetHoursFromUtc
    )

    // Match status + live minute
    val statusEl = firstMatchingElement(card, statusSelectors)
    val rawStatus = statusEl?.text().orEmpty()
    val cssClasses = "${card.className()} ${statusEl?.className().orEmpty()}"
    val (status, liveMinute) = SportsHtmlToolkit.inferMatchStatus(rawStatus, cssClasses)

    // Metadata list items (channel / commentator / league)
    val infoItems = card.select(".MT_Info li, .match-info li, .info-match li, .match-meta li")
      .map { it.text().trim() }
      .filter { it.isNotBlank() }

    var leagueName = firstNonBlankText(card, leagueSelectors)
    var channelName = ""
    var commentatorName = ""
    for (item in infoItems) {
      when {
        channelName.isBlank() && (item.contains("beIN", ignoreCase = true) || item.contains("SSC", ignoreCase = true) ||
          item.contains("قناة") || item.contains("ON Time", ignoreCase = true) || item.contains("أون تايم") ||
          item.contains("الكأس") || item.contains("Sport", ignoreCase = true)) -> channelName = item
        leagueName.isBlank() && (item.contains("الدوري") || item.contains("دوري") || item.contains("كأس") ||
          item.contains("بطولة") || item.contains("تصفيات") || item.contains("League", ignoreCase = true) ||
          item.contains("Cup", ignoreCase = true)) -> leagueName = item
        commentatorName.isBlank() && !item.contains("غير معروف") && !item.contains("لم يحدد") &&
          item != channelName && item != leagueName -> commentatorName = item
      }
    }

    // Try nearest parent section heading for league name & logo if card did not carry it
    var leagueLogo = ""
    if (leagueName.isBlank()) {
      val sectionHeader = card.parents().firstOrNull { p ->
        p.selectFirst(".league-header, .championship-title, .cup-title, h2, h3") != null
      }?.selectFirst(".league-header, .championship-title, .cup-title, h2, h3")
      val candidateLeague = sectionHeader?.text()?.trim().orEmpty()
      if (candidateLeague.length in 3..80 && !candidateLeague.contains("مباريات اليوم") && !candidateLeague.contains("جدول")) {
        leagueName = candidateLeague
        leagueLogo = sectionHeader?.selectFirst("img")?.let { resolveImgAttr(it) }.orEmpty()
      }
    }

    return SportsMatch(
      id = matchUrl,
      sourceId = sourceConfig.id,
      sourceName = sourceConfig.name,
      matchUrl = matchUrl,
      homeTeam = homeTeam,
      awayTeam = awayTeam,
      homeLogoUrl = homeLogo,
      awayLogoUrl = awayLogo,
      leagueName = cleanMetaLabel(leagueName),
      leagueLogoUrl = leagueLogo,
      kickoffEpochMs = kickoffEpochMs,
      kickoffTimeCairo24 = kickoffCairo24,
      status = status,
      liveMinute = liveMinute,
      scoreHome = if (status == MatchStatus.UPCOMING) "" else scorePair.first,
      scoreAway = if (status == MatchStatus.UPCOMING) "" else scorePair.second,
      channelName = cleanMetaLabel(channelName),
      commentatorName = cleanMetaLabel(commentatorName)
    )
  }

  protected open fun parseDetailsDocument(doc: Document, matchUrl: String): SportsMatchDetails {
    var homeTeam = firstNonBlankText(doc, homeNameSelectors)
    var awayTeam = firstNonBlankText(doc, awayNameSelectors)
    val homeLogo = extractImageUrl(doc, homeLogoSelectors, fallbackIndex = -1)
    val awayLogo = extractImageUrl(doc, awayLogoSelectors, fallbackIndex = -1)

    // Fallback from page title e.g. "بث مباشر مباراة الأهلي والزمالك"
    if (homeTeam.isBlank() || awayTeam.isBlank()) {
      val h1 = doc.selectFirst("h1")?.text().orEmpty()
      val vsMatch = Regex("(.+?)\\s+(?:ضد|vs|VS|×|-)\\s+(.+)").find(h1)
      if (vsMatch != null) {
        if (homeTeam.isBlank()) homeTeam = cleanTeamLabel(vsMatch.groupValues[1])
        if (awayTeam.isBlank()) awayTeam = cleanTeamLabel(vsMatch.groupValues[2])
      }
    }

    val rawScore = SportsHtmlToolkit.toWesternDigits(firstNonBlankText(doc, scoreSelectors))
    val scorePair = extractScorePair(rawScore)
    val statusEl = firstMatchingElement(doc, statusSelectors)
    val (status, liveMinute) = SportsHtmlToolkit.inferMatchStatus(
      statusEl?.text().orEmpty(),
      statusEl?.className().orEmpty()
    )

    var leagueName = ""
    var stadiumName = ""
    var channelName = ""
    val commentators = mutableListOf<String>()
    var matchDateTimeCairo = ""

    // Parse info tables / definition lists common across Arabic sports sites (بطولة / ملعب / معلق / القناة / الموعد)
    val rows = doc.select("table tr, .match-info li, .MT_Info li, .match-details li, .details-list li")
    for (row in rows) {
      val cells = row.select("th, td")
      val label: String
      val value: String
      if (cells.size >= 2) {
        label = cells[0].text().trim()
        value = cells[1].text().trim()
      } else {
        val full = row.text().trim()
        if (!full.contains(":")) continue
        label = full.substringBefore(":").trim()
        value = full.substringAfter(":").trim()
      }
      if (value.isBlank() || value.contains("غير معروف") || value.contains("لم يحدد")) continue
      when {
        leagueName.isBlank() && (label.contains("البطولة") || label.contains("الدوري") || label.contains("المسابقة")) -> {
          leagueName = cleanMetaLabel(value)
        }
        stadiumName.isBlank() && (label.contains("الملعب") || label.contains("استاد") || label.contains("Stadium", ignoreCase = true)) -> {
          stadiumName = cleanMetaLabel(value)
        }
        channelName.isBlank() && (label.contains("القناة") || label.contains("القنوات") || label.contains("Channel", ignoreCase = true)) -> {
          channelName = cleanMetaLabel(value)
        }
        label.contains("المعلق") || label.contains("التعليق") || label.contains("Commentator", ignoreCase = true) -> {
          value.split("،", ",", "/", "-").map { cleanMetaLabel(it) }
            .filter { it.length >= 3 && !commentators.contains(it) }
            .forEach { commentators.add(it) }
        }
        matchDateTimeCairo.isBlank() && (label.contains("الموعد") || label.contains("توقيت") || label.contains("التاريخ")) -> {
          val (epoch, hhmm) = SportsHtmlToolkit.parseKickoffToCairo("", value, defaultOffsetHoursFromUtc)
          matchDateTimeCairo = if (epoch > 0L) SportsHtmlToolkit.formatCairoDateTime24(epoch) else SportsHtmlToolkit.toWesternDigits(value)
          if (matchDateTimeCairo.isBlank() && hhmm.isNotBlank()) matchDateTimeCairo = hhmm
        }
      }
    }

    // Parse real goals timeline if present on the page
    val goals = mutableListOf<MatchGoalEvent>()
    val goalElements = doc.select(".goals li, .match-goals li, .goal-event, .scorer-item, .events-list .goal")
    for (el in goalElements) {
      val text = SportsHtmlToolkit.toWesternDigits(el.text().trim())
      if (text.length < 3) continue
      val min = Regex("(\\d{1,3}\\s*\\+?\\s*\\d{0,2}\\s*')").find(text)?.value.orEmpty()
      val scorer = text.replace(min, "").trim(' ', '-', ':', '•')
      if (scorer.isNotBlank()) {
        val cls = el.className().lowercase()
        val side = when {
          cls.contains("home") || cls.contains("team1") || cls.contains("right") -> "home"
          cls.contains("away") || cls.contains("team2") || cls.contains("left") -> "away"
          else -> ""
        }
        goals.add(MatchGoalEvent(minute = min, scorer = scorer, teamSide = side))
      }
    }

    // Parse real lineups / formations if present on the page
    val lineups = mutableListOf<MatchLineup>()
    val lineupBlocks = doc.select(".lineup, .formation, .team-lineup, .tashkil")
    for (block in lineupBlocks) {
      val teamHeading = block.selectFirst("h3, h4, .team-name, .lineup-title")?.text()?.trim().orEmpty()
      val formation = SportsHtmlToolkit.toWesternDigits(
        Regex("\\b\\d-\\d-\\d(?:-\\d)?\\b").find(block.text())?.value.orEmpty()
      )
      val players = block.select("li, .player-name, .player")
        .map { it.text().trim() }
        .filter { it.length in 2..45 }
        .distinct()
        .take(15)
      if (players.isNotEmpty() || formation.isNotBlank()) {
        lineups.add(
          MatchLineup(
            teamName = teamHeading.ifBlank { if (lineups.isEmpty()) homeTeam else awayTeam },
            formation = formation,
            players = players
          )
        )
      }
    }

    return SportsMatchDetails(
      homeTeam = cleanTeamLabel(homeTeam),
      awayTeam = cleanTeamLabel(awayTeam),
      homeLogoUrl = homeLogo,
      awayLogoUrl = awayLogo,
      leagueName = leagueName,
      matchDateTimeCairo = matchDateTimeCairo,
      status = status,
      liveMinute = liveMinute,
      scoreHome = if (status == MatchStatus.UPCOMING) "" else scorePair.first,
      scoreAway = if (status == MatchStatus.UPCOMING) "" else scorePair.second,
      stadiumName = stadiumName,
      channelName = channelName,
      commentators = commentators,
      goals = goals,
      lineups = lineups
    )
  }

  protected open fun parseStreamsDocument(doc: Document, matchUrl: String): List<SportsStreamOption> {
    val streams = mutableListOf<SportsStreamOption>()
    val seenUrls = mutableSetOf<String>()

    // Page-level commentator hint if individual server tabs omit commentator name
    val pageCommentator = extractPageCommentator(doc)

    // 1. Server switcher buttons/links with data-url / data-embed / data-src / onclick
    val serverCandidates = doc.select(
      ".servers-list a, .servers-list button, .servers-list li, " +
        ".aplr-menu a, .aplr-menu li, .server-btn, .channel-btn, " +
        "[data-embed], [data-url], [data-src], [data-iframe], [data-link], " +
        ".watch-servers a, .watch-servers li, .live-servers a, .live-servers button"
    )
    var index = 1
    for (el in serverCandidates) {
      val rawUrl = listOf(
        el.attr("data-embed"),
        el.attr("data-url"),
        el.attr("data-src"),
        el.attr("data-iframe"),
        el.attr("data-link"),
        extractUrlFromOnclick(el.attr("onclick")),
        el.attr("href")
      ).firstOrNull { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("javascript:", ignoreCase = true) }.orEmpty()

      val resolved = SportsHtmlToolkit.resolveUrl(matchUrl, rawUrl)
      if (!isValidStreamCandidateUrl(resolved, matchUrl)) continue
      if (!seenUrls.add(resolved)) continue

      val labelText = SportsHtmlToolkit.toWesternDigits(el.text().trim())
      val (qualityH, qualityLabel) = SportsHtmlToolkit.parseQualityHeight("$labelText ${el.attr("data-quality")} ${el.attr("title")}")
      val serverCommentator = el.attr("data-commentator").ifBlank { pageCommentator }
      val (langCode, langLabel) = SportsHtmlToolkit.detectCommentaryLanguage(
        "$labelText ${el.attr("data-lang")}",
        serverCommentator
      )

      streams.add(
        SportsStreamOption(
          id = "${sourceConfig.id}_srv_${index++}",
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          serverName = labelText.ifBlank { "سيرفر ${index - 1}" },
          streamUrl = resolved,
          refererUrl = matchUrl,
          isDirectMedia = SportsAdBlockPolicy.isDirectMediaUrl(resolved),
          commentatorName = serverCommentator,
          languageCode = langCode,
          languageLabel = langLabel,
          qualityHeight = qualityH,
          qualityLabel = qualityLabel
        )
      )
    }

    // 2. Embedded iframes directly on the match page
    val iframes = doc.select("iframe[src], iframe[data-src]")
    for (iframe in iframes) {
      val rawSrc = iframe.attr("src").ifBlank { iframe.attr("data-src") }
      val resolved = SportsHtmlToolkit.resolveUrl(matchUrl, rawSrc)
      if (!isValidStreamCandidateUrl(resolved, matchUrl)) continue
      if (!seenUrls.add(resolved)) continue

      val titleHint = SportsHtmlToolkit.toWesternDigits(iframe.attr("title").ifBlank { iframe.attr("id") })
      val (qualityH, qualityLabel) = SportsHtmlToolkit.parseQualityHeight("$titleHint $resolved")
      val (langCode, langLabel) = SportsHtmlToolkit.detectCommentaryLanguage(titleHint, pageCommentator)

      streams.add(
        SportsStreamOption(
          id = "${sourceConfig.id}_iframe_${index++}",
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          serverName = titleHint.ifBlank { "بث مباشر ${index - 1}" },
          streamUrl = resolved,
          refererUrl = matchUrl,
          isDirectMedia = SportsAdBlockPolicy.isDirectMediaUrl(resolved),
          commentatorName = pageCommentator,
          languageCode = langCode,
          languageLabel = langLabel,
          qualityHeight = qualityH,
          qualityLabel = qualityLabel
        )
      )
    }

    // 3. Direct m3u8/mp4 URLs embedded inside inline <script> tags
    val directUrl = SportsHtmlToolkit.findDirectMediaUrlInHtml(doc.html(), matchUrl)
    if (directUrl.isNotBlank() && seenUrls.add(directUrl)) {
      val (qualityH, qualityLabel) = SportsHtmlToolkit.parseQualityHeight(directUrl)
      val (langCode, langLabel) = SportsHtmlToolkit.detectCommentaryLanguage(doc.title(), pageCommentator)
      streams.add(
        0,
        SportsStreamOption(
          id = "${sourceConfig.id}_direct_${index}",
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          serverName = "بث مباشر HD (مباشر)",
          streamUrl = directUrl,
          refererUrl = matchUrl,
          isDirectMedia = true,
          commentatorName = pageCommentator,
          languageCode = langCode,
          languageLabel = langLabel,
          qualityHeight = qualityH,
          qualityLabel = qualityLabel
        )
      )
    }

    return streams
  }

  private fun extractPageCommentator(doc: Document): String {
    val rows = doc.select("table tr, .match-info li, .MT_Info li, .match-details li")
    for (row in rows) {
      val txt = row.text().trim()
      if (txt.contains("المعلق") || txt.contains("التعليق")) {
        val cells = row.select("th, td")
        val value = if (cells.size >= 2) cells[1].text().trim() else txt.substringAfter(":", "").trim()
        if (value.length >= 3 && !value.contains("غير معروف") && !value.contains("لم يحدد")) {
          return cleanMetaLabel(value)
        }
      }
    }
    return ""
  }

  private fun isValidStreamCandidateUrl(url: String, matchUrl: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
      return false
    }
    if (url.equals(matchUrl, ignoreCase = true)) return false
    val lower = url.lowercase()
    if (lower.contains("facebook.com") || lower.contains("twitter.com") || lower.contains("x.com/") ||
      lower.contains("instagram.com") || lower.contains("t.me/") || lower.contains("whatsapp.com") ||
      lower.contains("youtube.com/subscribe") || lower.contains("google.com/recaptcha")
    ) {
      return false
    }
    if (SportsAdBlockPolicy.isBlockedAdRequest(lower, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)) {
      return false
    }
    return true
  }

  private fun extractUrlFromOnclick(onclick: String): String {
    if (onclick.isBlank()) return ""
    val m = Regex("""['"](https?://[^'"]+|//[^'"]+|/[^'"]+)['"]""").find(onclick)
    return m?.groupValues?.getOrNull(1).orEmpty()
  }

  protected fun firstMatchingElement(root: Element, selectors: List<String>): Element? {
    for (sel in selectors) {
      val el = try {
        root.selectFirst(sel)
      } catch (_: Exception) {
        null
      }
      if (el != null) return el
    }
    return null
  }

  protected fun firstNonBlankText(root: Element, selectors: List<String>): String {
    for (sel in selectors) {
      val txt = try {
        root.selectFirst(sel)?.text()?.trim().orEmpty()
      } catch (_: Exception) {
        ""
      }
      if (txt.isNotBlank()) return txt
    }
    return ""
  }

  protected fun extractImageUrl(root: Element, selectors: List<String>, fallbackIndex: Int): String {
    for (sel in selectors) {
      val img = try {
        root.selectFirst(sel)
      } catch (_: Exception) {
        null
      }
      val resolved = img?.let { resolveImgAttr(it) }.orEmpty()
      if (resolved.isNotBlank()) return resolved
    }
    if (fallbackIndex >= 0) {
      val imgs = root.select("img")
      if (fallbackIndex < imgs.size) {
        return resolveImgAttr(imgs[fallbackIndex])
      }
    }
    return ""
  }

  protected fun resolveImgAttr(img: Element): String {
    val raw = listOf(
      img.attr("data-src"),
      img.attr("data-lazy-src"),
      img.attr("data-original"),
      img.attr("src")
    ).firstOrNull { it.isNotBlank() && !it.startsWith("data:image", ignoreCase = true) }.orEmpty()
    return SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, raw)
  }

  protected fun extractScorePair(rawScore: String): Pair<String, String> {
    val m = Regex("(\\d{1,2})\\s*[-:]\\s*(\\d{1,2})").find(rawScore)
    return if (m != null) m.groupValues[1] to m.groupValues[2] else "" to ""
  }

  protected fun cleanTeamLabel(raw: String): String {
    return raw
      .replace(Regex("\\s+"), " ")
      .replace("بث مباشر", "")
      .replace("مباراة", "")
      .trim(' ', '-', '|', ':')
  }

  protected fun cleanMetaLabel(raw: String): String {
    return raw.replace(Regex("\\s+"), " ").trim(' ', '-', '|', ':')
  }
}

/**
 * Dedicated adapter #1: https://yalla-shoot.direct/
 */
class YallaShootAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val matchCardSelectors: List<String> = listOf(
    ".AY_Match",
    ".alba_sports_events-event_item",
    ".match-container",
    ".match-card",
    ".matches-table .match-item"
  )
  override val homeNameSelectors: List<String> = listOf(
    ".MT_Team.TM1 .TM_Name",
    ".right-team .team-name",
    ".team-a .team-name",
    ".TM_Name:eq(0)"
  )
  override val awayNameSelectors: List<String> = listOf(
    ".MT_Team.TM2 .TM_Name",
    ".left-team .team-name",
    ".team-b .team-name",
    ".TM_Name:eq(1)"
  )
  override val defaultOffsetHoursFromUtc: Int = 2
}

/**
 * Dedicated adapter #2: https://prof-match.com/
 */
class ProfMatchAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val matchCardSelectors: List<String> = listOf(
    ".match-container",
    ".AY_Match",
    ".match-event",
    ".match-card",
    ".match-box",
    "article.match"
  )
  override val homeNameSelectors: List<String> = listOf(
    ".right-team .team-name",
    ".MT_Team.TM1 .TM_Name",
    ".team1 .team-name",
    ".team-name:eq(0)"
  )
  override val awayNameSelectors: List<String> = listOf(
    ".left-team .team-name",
    ".MT_Team.TM2 .TM_Name",
    ".team2 .team-name",
    ".team-name:eq(1)"
  )
  override val defaultOffsetHoursFromUtc: Int = 2
}

/**
 * Dedicated adapter #3: https://egylive.tv/
 */
class EgyLiveAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val matchCardSelectors: List<String> = listOf(
    ".match-container",
    ".AY_Match",
    ".alba_sports_events-event_item",
    ".match-card",
    ".matches-list .match",
    ".event-item"
  )
  override val homeNameSelectors: List<String> = listOf(
    ".MT_Team.TM1 .TM_Name",
    ".right-team .team-name",
    ".first-team .team-name",
    ".team-name:eq(0)"
  )
  override val awayNameSelectors: List<String> = listOf(
    ".MT_Team.TM2 .TM_Name",
    ".left-team .team-name",
    ".second-team .team-name",
    ".team-name:eq(1)"
  )
  override val defaultOffsetHoursFromUtc: Int = 2
}

/**
 * Dedicated adapter #4+: Any custom sports site URL added later by the user in Admin Settings.
 */
class GenericSportsSiteAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config)
