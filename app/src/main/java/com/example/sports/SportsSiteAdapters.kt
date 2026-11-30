package com.example.sports

import android.content.Context
import com.example.data.AppDiagnosticsLogger
import com.example.model.MatchGoalEvent
import com.example.model.MatchLineup
import com.example.model.MatchStatus
import com.example.model.SportsAdapterType
import com.example.model.SportsMatch
import com.example.model.SportsMatchDetails
import com.example.model.SportsSourceConfig
import com.example.model.SportsSourceRole
import com.example.model.SportsStreamOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.TimeZone

private val ADAPTER_WS_REGEX = Regex("\\s+")
private val SCORE_PAIR_REGEX = Regex("(\\d{1,2})\\s*[-:–—]\\s*(\\d{1,2})")
private val ONCLICK_URL_REGEX = Regex("""['"](https?://[^'"]+|//[^'"]+|/[^'"]+)['"]""")
private val H1_VS_REGEX = Regex("(.+?)\\s+(?:ضد|vs|VS|×|-)\\s+(.+)")
private val GOAL_MINUTE_REGEX = Regex("(\\d{1,3}\\s*\\+?\\s*\\d{0,2}\\s*')")
private val FORMATION_REGEX = Regex("\\b\\d-\\d-\\d(?:-\\d)?\\b")

/**
 * Factory creating the dedicated adapter implementation for each configured sports source.
 */
object SportsAdapterFactory {
  fun create(config: SportsSourceConfig, appContext: Context? = null): SportsSourceAdapter {
    return when (config.adapterType) {
      SportsAdapterType.YALLA_SHOOT -> YallaShootAdapter(config)
      SportsAdapterType.EGY_LIVE -> EgyLiveAdapter(config)
      SportsAdapterType.LIVE_HD -> LiveHdAdapter(config)
      SportsAdapterType.YACINE -> YacineAdapter(config, appContext)
      SportsAdapterType.PROF_MATCH -> ProfMatchAdapter(config)
      SportsAdapterType.GOAL -> GoalAdapter(config)
      SportsAdapterType.GENERIC -> GenericSportsSiteAdapter(config)
    }
  }
}

/**
 * Shared resilient Jsoup parser base for sports portals.
 * Enforces:
 * - SCORES sources NEVER return streams (`getStreams` -> `emptyList()`).
 * - Per-source timeout & retry configuration.
 * - All HTML parsing and normalization runs on `Dispatchers.Default`.
 * - Never invents fake matches or fake `0 - 0` scores.
 */
abstract class BaseSportsHtmlAdapter(
  override val sourceConfig: SportsSourceConfig
) : SportsSourceAdapter {

  protected open val sourceTimeoutSeconds: Int = 12
  protected open val sourceRetries: Int = 1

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
    ".MT_Team.TM1 .TM_Logo img",
    ".MT_Team.TM1 img",
    ".team-a img",
    ".right-team img",
    ".first-team img",
    ".team1 img",
    ".home-team img"
  )

  protected open val awayLogoSelectors: List<String> = listOf(
    ".MT_Team.TM2 .TM_Logo img",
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
    "span.MT_Time",
    ".MT_Time",
    ".match-time",
    ".match-timing",
    ".time",
    "time"
  )

  protected open val statusSelectors: List<String> = listOf(
    "div.MT_Stat",
    ".MT_Stat",
    ".match-status",
    ".status",
    ".stat",
    ".live-badge",
    ".match-state"
  )

  protected open val leagueSelectors: List<String> = listOf(
    ".MT_Info li:last-child",
    ".TourName",
    ".pulse-league-name",
    ".match-info li:last-child",
    ".info-match li:last-child",
    ".alba_sports_events-league",
    ".league-name",
    ".competition",
    ".championship",
    ".tournament",
    ".cup",
    ".match-info li:contains(الدوري), .match-info li:contains(كأس), .match-info li:contains(دوري), .match-info li:contains(بطولة)"
  )

  protected open val sourceTimeZone: TimeZone = SportsHtmlToolkit.CAIRO_TZ

  override suspend fun getLiveMatches(): List<SportsMatch> {
    return getTodayMatches().filter { it.status == MatchStatus.LIVE }
  }

  override suspend fun getTodayMatches(): List<SportsMatch> {
    val (doc, res) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = sourceConfig.baseUrl,
      sourceName = sourceConfig.name,
      retries = sourceRetries,
      timeoutSeconds = sourceTimeoutSeconds
    )
    val parsed = withContext(Dispatchers.Default) {
      parseMatchesDocument(doc)
    }
    SportsHtmlToolkit.logSourceParseMetrics(
      sourceName = sourceConfig.name,
      httpStatus = res.httpStatus,
      cardsCount = parsed.size,
      durationMs = res.durationMs,
      doc = if (parsed.isEmpty()) doc else null
    )
    return parsed
  }

  override suspend fun getMatchDetails(matchId: String): SportsMatchDetails? {
    val matchUrl = matchId.trim()
    if (!matchUrl.startsWith("http", ignoreCase = true)) return null
    val (doc, _) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = matchUrl,
      sourceName = sourceConfig.name,
      referer = sourceConfig.baseUrl,
      retries = sourceRetries,
      timeoutSeconds = sourceTimeoutSeconds
    )
    return withContext(Dispatchers.Default) {
      parseDetailsDocument(doc, matchUrl)
    }
  }

  override suspend fun getStreams(matchId: String): List<SportsStreamOption> {
    if (sourceConfig.sourceRole == SportsSourceRole.SCORES) return emptyList()
    val matchUrl = matchId.trim()
    if (!matchUrl.startsWith("http", ignoreCase = true)) return emptyList()
    val (doc, _) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = matchUrl,
      sourceName = sourceConfig.name,
      referer = sourceConfig.baseUrl,
      retries = sourceRetries,
      timeoutSeconds = sourceTimeoutSeconds
    )
    return withContext(Dispatchers.Default) {
      parseStreamsDocument(doc, matchUrl)
    }
  }

  open fun parseMatchesDocument(doc: Document): List<SportsMatch> {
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

    if (cardElements.isEmpty()) {
      cardElements = doc.select("a[href]").filter { anchor ->
        val imgs = anchor.select("img")
        val text = anchor.text().trim()
        imgs.size >= 2 && text.length in 6..260
      }
    }

    for (card in cardElements) {
      val parsed = parseSingleMatchCard(card) ?: continue
      // Always include normalized team pair in dedupeKey because sites like Yalla Shoot assign
      // the same broadcast channel URL (e.g. /sport-hd3/) to multiple matches on the same channel!
      val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(parsed.homeTeam, parsed.awayTeam)
      val dedupeKey = "$pairKey|${parsed.matchUrl}|${parsed.kickoffTimeCairo24}"
      if (seenUrlsOrPairs.add(dedupeKey)) {
        results.add(parsed)
      }
    }
    return results
  }

  protected open fun parseSingleMatchCard(card: Element): SportsMatch? {
    var homeTeam = firstNonBlankText(card, homeNameSelectors)
    var awayTeam = firstNonBlankText(card, awayNameSelectors)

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
    if (matchUrl.isBlank() && sourceConfig.sourceRole == SportsSourceRole.STREAMS) return null

    val homeLogo = extractImageUrl(card, homeLogoSelectors, fallbackIndex = 0)
    val awayLogo = extractImageUrl(card, awayLogoSelectors, fallbackIndex = 1)

    val rawScoreText = SportsHtmlToolkit.toWesternDigits(firstNonBlankText(card, scoreSelectors))
    val scorePair = extractScorePairFromCard(card, rawScoreText)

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
      sourceTimeZone = sourceTimeZone
    )

    val statusEl = firstMatchingElement(card, statusSelectors)
    val rawStatus = statusEl?.text()?.trim().orEmpty()
    val cssClasses = "${card.className()} ${statusEl?.className().orEmpty()} ${card.attr("data-status")} ${card.attr("status")}"
    var (status, liveMinute) = SportsHtmlToolkit.inferMatchStatus(rawStatus, cssClasses)
    val totalParsedGoals = (scorePair.first ?: 0) + (scorePair.second ?: 0)
    // If card has a non-zero score (e.g., 4-0) or kickoff passed by > 2.5h and card is not live/postponed, mark as FINISHED
    if (status == MatchStatus.UPCOMING && scorePair.first != null && scorePair.second != null) {
      val nowMs = System.currentTimeMillis()
      val isKickoffWellInPast = kickoffEpochMs > 0L && (nowMs - kickoffEpochMs) >= 135L * 60L * 1000L
      if (isKickoffWellInPast || (totalParsedGoals > 0 && !cssClasses.lowercase().contains("not-started") && !cssClasses.lowercase().contains("not_started"))) {
        status = MatchStatus.FINISHED
        liveMinute = ""
      }
    }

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
          item.contains("بطولة") || item.contains("تصفيات") || item.contains("أفريقيا") || item.contains("افريقيا") ||
          item.contains("League", ignoreCase = true) || item.contains("Cup", ignoreCase = true) ||
          item.contains("CAF", ignoreCase = true)) -> leagueName = item
        commentatorName.isBlank() && !item.contains("غير معروف") && !item.contains("لم يحدد") &&
          item != channelName && item != leagueName -> commentatorName = item
      }
    }
    if (leagueName.isBlank() && infoItems.isNotEmpty()) {
      val candidate = infoItems.lastOrNull { it != channelName && it != commentatorName && it.length in 3..70 }.orEmpty()
      if (candidate.isNotBlank() && !candidate.contains("غير معروف") && !candidate.contains("لم يحدد")) {
        leagueName = candidate
      }
    }

    val allowScore = (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) &&
      scorePair.first != null && scorePair.second != null
    return SportsMatch(
      id = matchUrl.ifBlank { "${sourceConfig.id}_${homeTeam}_${awayTeam}" },
      sourceId = sourceConfig.id,
      sourceName = sourceConfig.name,
      sourceRole = sourceConfig.sourceRole,
      adapterType = sourceConfig.adapterType,
      matchUrl = matchUrl,
      homeTeam = homeTeam,
      awayTeam = awayTeam,
      homeLogoUrl = homeLogo,
      awayLogoUrl = awayLogo,
      leagueName = cleanMetaLabel(leagueName),
      leagueLogoUrl = "",
      kickoffEpochMs = kickoffEpochMs,
      kickoffTimeCairo24 = kickoffCairo24,
      status = status,
      statusText = rawStatus.ifBlank { if (status == MatchStatus.FINISHED) "انتهت" else "" },
      liveMinute = liveMinute,
      homeScore = if (allowScore) scorePair.first else null,
      awayScore = if (allowScore) scorePair.second else null,
      scoreSource = if (allowScore) sourceConfig.name else "",
      channelName = cleanMetaLabel(channelName),
      commentatorName = cleanMetaLabel(commentatorName)
    )
  }

  open fun parseDetailsDocument(doc: Document, matchUrl: String): SportsMatchDetails {
    var homeTeam = firstNonBlankText(doc, homeNameSelectors)
    var awayTeam = firstNonBlankText(doc, awayNameSelectors)
    val homeLogo = extractImageUrl(doc, homeLogoSelectors, fallbackIndex = -1)
    val awayLogo = extractImageUrl(doc, awayLogoSelectors, fallbackIndex = -1)

    if (homeTeam.isBlank() || awayTeam.isBlank()) {
      val h1 = doc.selectFirst("h1")?.text().orEmpty()
      val vsMatch = H1_VS_REGEX.find(h1)
      if (vsMatch != null) {
        if (homeTeam.isBlank()) homeTeam = cleanTeamLabel(vsMatch.groupValues[1])
        if (awayTeam.isBlank()) awayTeam = cleanTeamLabel(vsMatch.groupValues[2])
      }
    }

    val rawScore = SportsHtmlToolkit.toWesternDigits(firstNonBlankText(doc, scoreSelectors))
    val scorePair = extractScorePair(rawScore)
    val statusEl = firstMatchingElement(doc, statusSelectors)
    val rawStatusText = statusEl?.text()?.trim().orEmpty()
    val (status, liveMinute) = SportsHtmlToolkit.inferMatchStatus(
      rawStatusText,
      statusEl?.className().orEmpty()
    )

    var leagueName = ""
    var stadiumName = ""
    var channelName = ""
    val commentators = mutableListOf<String>()
    var matchDateTimeCairo = ""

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
          val (epoch, hhmm) = SportsHtmlToolkit.parseKickoffToCairo("", value, sourceTimeZone)
          matchDateTimeCairo = if (epoch > 0L) SportsHtmlToolkit.formatCairoDateTime24(epoch) else SportsHtmlToolkit.toWesternDigits(value)
          if (matchDateTimeCairo.isBlank() && hhmm.isNotBlank()) matchDateTimeCairo = hhmm
        }
      }
    }

    val goals = mutableListOf<MatchGoalEvent>()
    val goalElements = doc.select(".goals li, .match-goals li, .goal-event, .scorer-item, .events-list .goal")
    for (el in goalElements) {
      val text = SportsHtmlToolkit.toWesternDigits(el.text().trim())
      if (text.length < 3) continue
      val min = GOAL_MINUTE_REGEX.find(text)?.value.orEmpty()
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

    val lineups = mutableListOf<MatchLineup>()
    val lineupBlocks = doc.select(".lineup, .formation, .team-lineup, .tashkil")
    for (block in lineupBlocks) {
      val teamHeading = block.selectFirst("h3, h4, .team-name, .lineup-title")?.text()?.trim().orEmpty()
      val formation = SportsHtmlToolkit.toWesternDigits(
        FORMATION_REGEX.find(block.text())?.value.orEmpty()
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

    val summaryText = extractSummaryText(doc, homeTeam, awayTeam)

    val allowScore = (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) &&
      scorePair.first != null && scorePair.second != null
    return SportsMatchDetails(
      homeTeam = cleanTeamLabel(homeTeam),
      awayTeam = cleanTeamLabel(awayTeam),
      homeLogoUrl = homeLogo,
      awayLogoUrl = awayLogo,
      leagueName = leagueName,
      matchDateTimeCairo = matchDateTimeCairo,
      status = status,
      statusText = rawStatusText,
      liveMinute = liveMinute,
      homeScore = if (allowScore) scorePair.first else null,
      awayScore = if (allowScore) scorePair.second else null,
      scoreSource = if (allowScore) sourceConfig.name else "",
      stadiumName = stadiumName,
      channelName = channelName,
      commentators = commentators,
      summaryText = summaryText,
      goals = goals,
      lineups = lineups
    )
  }

  protected fun extractSummaryText(doc: Document, homeTeam: String, awayTeam: String): String {
    val candidates = listOf(
      doc.selectFirst(".match-summary, .match-overview, .match-preview, .match-description")?.text().orEmpty(),
      doc.selectFirst("meta[name=description]")?.attr("content").orEmpty(),
      doc.selectFirst("meta[property='og:description']")?.attr("content").orEmpty()
    )
    for (raw in candidates) {
      val clean = raw.replace(ADAPTER_WS_REGEX, " ").trim()
      if (clean.length in 25..360 &&
        !clean.contains("بث مباشر بدون تقطيع", ignoreCase = true) &&
        (homeTeam.isBlank() || clean.contains(homeTeam.take(4), ignoreCase = true) ||
          awayTeam.isBlank() || clean.contains(awayTeam.take(4), ignoreCase = true))
      ) {
        return clean
      }
    }
    return ""
  }

  open fun parseStreamsDocument(doc: Document, matchUrl: String): List<SportsStreamOption> {
    if (sourceConfig.sourceRole == SportsSourceRole.SCORES) return emptyList()
    val streams = mutableListOf<SportsStreamOption>()
    val seenUrls = mutableSetOf<String>()
    val pageCommentator = extractPageCommentator(doc)

    val serverCandidates = doc.select(
      ".servers-list a, .servers-list button, .servers-list li, " +
        ".aplr-menu a, .aplr-menu li, .server-btn, .channel-btn, " +
        "a[data-embed], button[data-embed], li[data-embed], div[data-embed], " +
        "a[data-url], button[data-url], li[data-url], div[data-url], " +
        "a[data-iframe], button[data-iframe], li[data-iframe], div[data-iframe], " +
        "a[data-link], button[data-link], li[data-link], " +
        ".watch-servers a, .watch-servers li, .live-servers a, .live-servers button, " +
        ".tabs-servers a, .tabs-servers button, .servers a, .servers button, " +
        ".video-serv a, .video-serv span, .server-body a"
    )
    var index = 1
    for (el in serverCandidates) {
      val tag = el.tagName().lowercase()
      if (tag in setOf("img", "script", "link", "style", "meta", "picture", "source", "svg", "path", "head", "input", "textarea", "form", "p", "h1", "h2", "h3", "h4", "h5", "h6")) {
        continue
      }
      if (el.parents().any { parent ->
          val cls = parent.className().lowercase()
          val pid = parent.id().lowercase()
          cls.contains("lineup") || cls.contains("aspi_lineup") || cls.contains("mt_team") ||
            cls.contains("tm_logo") || cls.contains("team-logo") || cls.contains("prof-team") ||
            cls.contains("pulse-team") || cls.contains("flag") || cls.contains("logo") ||
            cls.contains("comment") || cls.contains("sidebar") || cls.contains("footer") ||
            cls.contains("header") || pid.contains("lineup") || pid.contains("logo") ||
            pid.contains("comment")
        }) {
        continue
      }

      val rawUrl = listOf(
        el.attr("data-embed"),
        el.attr("data-url"),
        el.attr("data-iframe"),
        el.attr("data-link"),
        extractUrlFromOnclick(el.attr("onclick")),
        if (tag == "a") el.attr("href") else "",
        if (el.hasClass("server") || el.hasClass("player") || el.hasClass("btn") || el.hasClass("channel")) el.attr("data-src") else ""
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

    // Embedded iframes on the match page (also serves as fallback embed stream)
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
          serverName = titleHint.ifBlank { "مشغل مدمج ${index - 1}" },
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

    // Direct m3u8/mp4 links inside scripts or HTML
    val directUrl = SportsHtmlToolkit.findDirectMediaUrlInHtml(doc.html(), matchUrl)
    if (directUrl.isNotBlank() && seenUrls.add(directUrl)) {
      val (qualityH, qualityLabel) = SportsHtmlToolkit.parseQualityHeight(directUrl)
      val (langCode, langLabel) = SportsHtmlToolkit.detectCommentaryLanguage(doc.title(), pageCommentator)
      streams.add(
        0,
        SportsStreamOption(
          id = "${sourceConfig.id}_direct_$index",
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          serverName = "بث مباشر (مباشر)",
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

  protected fun extractPageCommentator(doc: Document): String {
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

  protected fun isValidStreamCandidateUrl(url: String, matchUrl: String): Boolean {
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
      return false
    }
    if (url.equals(matchUrl, ignoreCase = true)) return false
    val lower = url.lowercase().trim()

    // 1. Never accept static media assets, images, icons, scripts, stylesheets, fonts, archives
    val pathNoQuery = lower.substringBefore('?').substringBefore('#')
    val nonStreamExtensions = setOf(
      ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".ico", ".bmp", ".tiff", ".avif",
      ".js", ".mjs", ".css", ".json", ".xml",
      ".woff", ".woff2", ".ttf", ".otf", ".eot",
      ".pdf", ".zip", ".rar", ".tar", ".gz", ".apk", ".exe", ".dmg"
    )
    if (nonStreamExtensions.any { pathNoQuery.endsWith(it) }) {
      return false
    }

    // 2. Reject image upload directories and media asset paths
    if (pathNoQuery.contains("/wp-content/uploads/") ||
      pathNoQuery.contains("/uploads/players/") ||
      pathNoQuery.contains("/uploads/teams/") ||
      pathNoQuery.contains("/uploads/clubs/") ||
      pathNoQuery.contains("/assets/images/") ||
      pathNoQuery.contains("/public/img/") ||
      pathNoQuery.contains("/img/logos/")
    ) {
      return false
    }

    // 3. Reject social media, messaging, and search/recaptcha links
    if (lower.contains("facebook.com") || lower.contains("twitter.com") || lower.contains("x.com/") ||
      lower.contains("instagram.com") || lower.contains("t.me/") || lower.contains("whatsapp.com") ||
      lower.contains("youtube.com/subscribe") || lower.contains("google.com/recaptcha") ||
      lower.contains("telegram.me") || lower.contains("tiktok.com")
    ) {
      return false
    }

    // 4. Reject feeds, sitemaps, and WordPress utility endpoints
    if (pathNoQuery.endsWith("/feed/") || pathNoQuery.endsWith("/feed") ||
      pathNoQuery.contains("/wp-json/") || pathNoQuery.contains("/wp-admin/") ||
      pathNoQuery.contains("/xmlrpc.php")
    ) {
      return false
    }

    // 5. Reject known ad/tracker domains
    if (SportsAdBlockPolicy.isBlockedAdRequest(lower, SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS, true)) {
      return false
    }

    return true
  }

  protected fun extractUrlFromOnclick(onclick: String): String {
    if (onclick.isBlank()) return ""
    val m = ONCLICK_URL_REGEX.find(onclick)
    return m?.groupValues?.getOrNull(1).orEmpty()
  }

  protected fun firstMatchingElement(root: Element, selectors: List<String>): Element? {
    for (sel in selectors) {
      val el = try { root.selectFirst(sel) } catch (_: Exception) { null }
      if (el != null) return el
    }
    return null
  }

  protected fun firstNonBlankText(root: Element, selectors: List<String>): String {
    for (sel in selectors) {
      val txt = try { root.selectFirst(sel)?.text()?.trim().orEmpty() } catch (_: Exception) { "" }
      if (txt.isNotBlank()) return txt
    }
    return ""
  }

  protected fun extractImageUrl(root: Element, selectors: List<String>, fallbackIndex: Int): String {
    for (sel in selectors) {
      val img = try { root.selectFirst(sel) } catch (_: Exception) { null }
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

  protected fun resolveImgAttr(img: Element?): String {
    if (img == null) return ""
    val raw = listOf(
      img.attr("data-src"),
      img.attr("data-lazy-src"),
      img.attr("data-original"),
      img.attr("src")
    ).firstOrNull {
      it.isNotBlank() && !it.startsWith("data:image", ignoreCase = true)
    }.orEmpty()
    return SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, raw)
  }

  protected fun extractScorePair(rawScore: String): Pair<Int?, Int?> {
    val clean = SportsHtmlToolkit.toWesternDigits(rawScore)
    val m = SCORE_PAIR_REGEX.find(clean)
    return if (m != null) {
      m.groupValues[1].toIntOrNull() to m.groupValues[2].toIntOrNull()
    } else {
      null to null
    }
  }

  private val dualScoreSelectors = listOf(
    "span.RS-goals",
    ".RS-goals",
    ".alba_sports_events-team_score",
    ".alba_sports_events-event_result span",
    ".MT_Result span",
    ".match-result span",
    ".result span",
    ".team-score"
  )

  /**
   * Extracts home and away scores from either a combined `X - Y` text OR two separate goal elements
   * (`span.RS-goals`, `.alba_sports_events-team_score`, `.score-a`/`.score-b`, `.MT_Result span`)
   * used by Yalla Shoot, LiveHD, and EgyLive templates.
   */
  protected open fun extractScorePairFromCard(card: Element, rawScoreText: String): Pair<Int?, Int?> {
    val direct = extractScorePair(rawScoreText)
    if (direct.first != null && direct.second != null) return direct

    for (sel in dualScoreSelectors) {
      val nodes = card.select(sel)
      val nums = nodes.mapNotNull {
        SportsHtmlToolkit.toWesternDigits(it.text().trim()).toIntOrNull()?.takeIf { n -> n in 0..99 }
      }
      if (nums.size >= 2) {
        return nums[0] to nums[1]
      }
    }
    return null to null
  }

  protected fun cleanTeamLabel(raw: String): String {
    return raw
      .replace(ADAPTER_WS_REGEX, " ")
      .replace("بث مباشر", "")
      .replace("مباراة", "")
      .trim(' ', '-', '|', ':')
  }

  protected fun cleanMetaLabel(raw: String): String {
    return raw.replace(ADAPTER_WS_REGEX, " ").trim(' ', '-', '|', ':')
  }
}

/**
 * STREAMS Adapter #1: https://yalla-shoot.direct/ (10s timeout)
 */
class YallaShootAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val sourceTimeoutSeconds: Int = 10
  override val sourceRetries: Int = 1

  override val matchCardSelectors: List<String> = listOf(
    ".AY_Match",
    ".alba_sports_events-event_item",
    ".match-container",
    ".match-card",
    ".matches-table .match-item"
  )
}

/**
 * STREAMS Adapter #2: https://egylive.tv/ (15s timeout with 1 retry)
 * Supports both classic match cards and EgyLive's new `article.pulse-game` / `.pulse-team-home` / `.pulse-team-away`
 * structure (where `[data-pulse-score-home]` and `[data-pulse-score-away]` hold home/away goals).
 */
class EgyLiveAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val sourceTimeoutSeconds: Int = 15
  override val sourceRetries: Int = 1

  override val matchCardSelectors: List<String> = listOf(
    "article.pulse-game",
    ".pulse-game",
    ".match-container",
    ".AY_Match",
    ".alba_sports_events-event_item",
    ".match-card",
    ".matches-list .match",
    ".event-item"
  )

  override val homeNameSelectors: List<String> = listOf(
    ".pulse-team-home strong",
    ".pulse-team-home .pulse-team-name",
    ".MT_Team.TM1 .TM_Name",
    ".team-a .team-name",
    ".right-team .team-name",
    ".first-team .team-name",
    ".team1 .team-name",
    ".home-team .name",
    ".team-name:eq(0)",
    ".TM_Name:eq(0)"
  )

  override val awayNameSelectors: List<String> = listOf(
    ".pulse-team-away strong",
    ".pulse-team-away .pulse-team-name",
    ".MT_Team.TM2 .TM_Name",
    ".team-b .team-name",
    ".left-team .team-name",
    ".second-team .team-name",
    ".team2 .team-name",
    ".away-team .name",
    ".team-name:eq(1)",
    ".TM_Name:eq(1)"
  )

  override val homeLogoSelectors: List<String> = listOf(
    ".pulse-team-home img",
    ".MT_Team.TM1 .TM_Logo img",
    ".MT_Team.TM1 img",
    ".team-a img",
    ".right-team img",
    ".first-team img",
    ".team1 img",
    ".home-team img"
  )

  override val awayLogoSelectors: List<String> = listOf(
    ".pulse-team-away img",
    ".MT_Team.TM2 .TM_Logo img",
    ".MT_Team.TM2 img",
    ".team-b img",
    ".left-team img",
    ".second-team img",
    ".team2 img",
    ".away-team img"
  )

  override val statusSelectors: List<String> = listOf(
    ".pulse-game-status",
    "div.MT_Stat",
    ".MT_Stat",
    ".match-status",
    ".status",
    ".stat",
    ".live-badge",
    ".match-state"
  )

  override fun extractScorePairFromCard(card: Element, rawScoreText: String): Pair<Int?, Int?> {
    val pulseHome = card.selectFirst("[data-pulse-score-home]")?.text()?.trim()
    val pulseAway = card.selectFirst("[data-pulse-score-away]")?.text()?.trim()
    if (!pulseHome.isNullOrBlank() && !pulseAway.isNullOrBlank()) {
      val h = SportsHtmlToolkit.toWesternDigits(pulseHome).toIntOrNull()
      val a = SportsHtmlToolkit.toWesternDigits(pulseAway).toIntOrNull()
      if (h != null && a != null && h in 0..99 && a in 0..99) {
        return h to a
      }
    }
    return super.extractScorePairFromCard(card, rawScoreText)
  }
}

/**
 * STREAMS Adapter #3: LiveHD (https://livehdfutball.live/) (10s timeout)
 */
class LiveHdAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {
  override val sourceTimeoutSeconds: Int = 10
  override val sourceRetries: Int = 1

  override fun parseMatchesDocument(doc: Document): List<SportsMatch> {
    val cards = doc.select("div.AY_Match")
    val results = mutableListOf<SportsMatch>()
    val seen = mutableSetOf<String>()

    for (card in cards) {
      val homeEl = card.selectFirst("div.MT_Team.TM1") ?: continue
      val awayEl = card.selectFirst("div.MT_Team.TM2") ?: continue

      val homeTeam = cleanTeamLabel(homeEl.selectFirst(".TM_Name")?.text().orEmpty())
      val awayTeam = cleanTeamLabel(awayEl.selectFirst(".TM_Name")?.text().orEmpty())
      if (homeTeam.isBlank() || awayTeam.isBlank()) continue

      val homeLogo = resolveLiveHdLogo(homeEl.selectFirst(".TM_Logo img"))
      val awayLogo = resolveLiveHdLogo(awayEl.selectFirst(".TM_Logo img"))

      val anchorHref = card.selectFirst("a[href]")?.attr("href").orEmpty()
      val matchUrl = SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, anchorHref)

      val cardClasses = card.classNames().map { it.lowercase() }.toSet()
      val statText = SportsHtmlToolkit.toWesternDigits(card.selectFirst("div.MT_Stat")?.text()?.trim().orEmpty())

      val status: MatchStatus
      val liveMinute: String
      when {
        "live" in cardClasses -> {
          status = MatchStatus.LIVE
          liveMinute = SportsHtmlToolkit.inferMatchStatus(statText, "live").second
        }
        "finished" in cardClasses -> {
          status = MatchStatus.FINISHED
          liveMinute = ""
        }
        "not-started" in cardClasses -> {
          val inferred = SportsHtmlToolkit.inferMatchStatus(statText, "not-started")
          status = if (inferred.first == MatchStatus.POSTPONED) MatchStatus.POSTPONED else MatchStatus.UPCOMING
          liveMinute = ""
        }
        else -> {
          val inferred = SportsHtmlToolkit.inferMatchStatus(statText, card.className())
          status = inferred.first
          liveMinute = inferred.second
        }
      }

      // Live/Upcoming cards require a stream matchUrl; finished locked cards (`AY_MatchLocked`) may omit `a[href]`
      if (matchUrl.isBlank() && status != MatchStatus.FINISHED) continue

      val goalSpans = card.select("span.RS-goals")
      val parsedHome = if (goalSpans.size >= 2) SportsHtmlToolkit.toWesternDigits(goalSpans[0].text().trim()).toIntOrNull() else null
      val parsedAway = if (goalSpans.size >= 2) SportsHtmlToolkit.toWesternDigits(goalSpans[1].text().trim()).toIntOrNull() else null
      val allowScore = (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) &&
        parsedHome != null && parsedAway != null && parsedHome in 0..99 && parsedAway in 0..99

      val timeText = card.selectFirst("span.MT_Time")?.text()?.trim().orEmpty()
      val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
        isoOrAttr = card.attr("data-start").ifBlank { card.selectFirst("span.MT_Time")?.attr("data-start").orEmpty() },
        visibleTimeText = timeText,
        sourceTimeZone = SportsHtmlToolkit.CAIRO_TZ
      )

      val infoItems = card.select("div.MT_Info li")
        .map { cleanMetaLabel(it.text()) }
        .filter { it.isNotBlank() }

      val leagueName = infoItems.lastOrNull().orEmpty()
        .ifBlank { cleanMetaLabel(card.selectFirst(".TourName")?.text().orEmpty()) }
      var channelName = ""
      var commentatorName = ""
      for (item in infoItems.dropLast(1)) {
        when {
          channelName.isBlank() && (item.contains("beIN", ignoreCase = true) || item.contains("SSC", ignoreCase = true) ||
            item.contains("قناة") || item.contains("Sport", ignoreCase = true) || item.contains("أون تايم")) -> channelName = item
          commentatorName.isBlank() && !item.contains("غير معروف") && !item.contains("لم يحدد") -> commentatorName = item
        }
      }

      val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(homeTeam, awayTeam)
      val dedupeKey = "$pairKey|${matchUrl.ifBlank { kickoffCairo24 }}"
      if (!seen.add(dedupeKey)) continue

      val effectiveRole = if (matchUrl.isNotBlank()) sourceConfig.sourceRole else SportsSourceRole.SCORES
      results.add(
        SportsMatch(
          id = matchUrl.ifBlank { "livehd_fin_$pairKey" },
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          sourceRole = effectiveRole,
          adapterType = SportsAdapterType.LIVE_HD,
          matchUrl = matchUrl,
          homeTeam = homeTeam,
          awayTeam = awayTeam,
          homeLogoUrl = homeLogo,
          awayLogoUrl = awayLogo,
          leagueName = leagueName,
          kickoffEpochMs = kickoffEpochMs,
          kickoffTimeCairo24 = kickoffCairo24,
          status = status,
          statusText = statText,
          liveMinute = liveMinute,
          homeScore = if (allowScore) parsedHome else null,
          awayScore = if (allowScore) parsedAway else null,
          scoreSource = if (allowScore) sourceConfig.name else "",
          channelName = channelName,
          commentatorName = commentatorName
        )
      )
    }
    return results
  }

  private fun resolveLiveHdLogo(img: Element?): String {
    if (img == null) return ""
    val dataSrc = img.attr("data-src").trim()
    val chosen = when {
      dataSrc.isNotBlank() && !dataSrc.startsWith("data:image", ignoreCase = true) -> dataSrc
      img.attr("data-lazy-src").isNotBlank() -> img.attr("data-lazy-src").trim()
      else -> img.attr("src").trim().takeIf { !it.startsWith("data:image", ignoreCase = true) }.orEmpty()
    }
    return SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, chosen)
  }

  override fun parseStreamsDocument(doc: Document, matchUrl: String): List<SportsStreamOption> {
    val streams = super.parseStreamsDocument(doc, matchUrl).toMutableList()
    val existingUrls = streams.map { it.streamUrl }.toMutableSet()
    val pageCommentator = extractPageCommentator(doc)
    val iframes = doc.select("iframe[src], iframe[data-src]")
    for ((idx, iframe) in iframes.withIndex()) {
      val raw = iframe.attr("src").ifBlank { iframe.attr("data-src") }
      val resolved = SportsHtmlToolkit.resolveUrl(matchUrl, raw)
      if (!isValidStreamCandidateUrl(resolved, matchUrl)) continue
      if (existingUrls.add(resolved)) {
        val (langCode, langLabel) = SportsHtmlToolkit.detectCommentaryLanguage(doc.title(), pageCommentator)
        streams.add(
          SportsStreamOption(
            id = "${sourceConfig.id}_embed_fallback_${idx + 1}",
            sourceId = sourceConfig.id,
            sourceName = sourceConfig.name,
            serverName = "مشغل LiveHD المدمج ${idx + 1}",
            streamUrl = resolved,
            refererUrl = matchUrl,
            isDirectMedia = false,
            commentatorName = pageCommentator,
            languageCode = langCode,
            languageLabel = langLabel
          )
        )
      }
    }
    return streams
  }
}

/**
 * SCORES Adapter #1: Prof Match (https://prof-match.com/) (12s timeout)
 * Parses only matches whose date is today or yesterday in Cairo time, and stops after the first 300 cards.
 * Uses $O(1)$ linear heading tracking instead of repeated `card.parents()` DOM traversal.
 */
class ProfMatchAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {

  companion object {
    const val MAX_PROF_MATCH_CARDS = 300

    private val PRIORITY_LEAGUE_KEYWORDS = listOf(
      "caf", "champions league", "confederation", "africa", "أفريقيا", "افريقيا",
      "egypt", "مصر", "الدوري المصري", "saudi", "السعودي", "روشن", "morocco", "المغربي",
      "algeria", "الجزائري", "tunisia", "التونسي", "uae", "الإماراتي", "qatar", "القطري",
      "premier league", "الدوري الإنجليزي", "la liga", "الدوري الإسباني", "serie a", "الدوري الإيطالي",
      "bundesliga", "الدوري الألماني", "ligue 1", "الدوري الفرنسي", "europa", "world cup", "كأس"
    )
  }

  override val sourceTimeoutSeconds: Int = 12
  override val sourceRetries: Int = 1
  override val sourceTimeZone: TimeZone = SportsHtmlToolkit.CASABLANCA_TZ

  fun buildDayUrl(profDayOffset: Int): String {
    val root = sourceConfig.baseUrl.substringBefore("?").trimEnd('/')
    return "$root/?page_id=1087&prof_day=$profDayOffset"
  }

  suspend fun getDayMatches(profDayOffset: Int): List<SportsMatch> {
    val url = buildDayUrl(profDayOffset)
    val (doc, res) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = url,
      sourceName = sourceConfig.name,
      referer = sourceConfig.baseUrl,
      retries = 1,
      timeoutSeconds = sourceTimeoutSeconds
    )
    val refDateMs = System.currentTimeMillis() + profDayOffset.toLong() * 86_400_000L
    val parsed = withContext(Dispatchers.Default) {
      parseMatchesDocument(doc, referenceDateMs = refDateMs)
    }
    SportsHtmlToolkit.logSourceParseMetrics(
      sourceName = "${sourceConfig.name} (day=$profDayOffset)",
      httpStatus = res.httpStatus,
      cardsCount = parsed.size,
      durationMs = res.durationMs,
      doc = if (parsed.isEmpty()) doc else null
    )
    return parsed
  }

  override suspend fun getTodayMatches(): List<SportsMatch> {
    val (primaryDoc, primaryRes) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = sourceConfig.baseUrl,
      sourceName = sourceConfig.name,
      retries = sourceRetries,
      timeoutSeconds = sourceTimeoutSeconds
    )
    val parsed = withContext(Dispatchers.Default) {
      parseMatchesDocument(primaryDoc)
    }
    SportsHtmlToolkit.logSourceParseMetrics(
      sourceName = sourceConfig.name,
      httpStatus = primaryRes.httpStatus,
      cardsCount = parsed.size,
      durationMs = primaryRes.durationMs,
      doc = if (parsed.isEmpty()) primaryDoc else null
    )
    return parsed
  }

  override suspend fun getStreams(matchId: String): List<SportsStreamOption> = emptyList()

  override fun parseMatchesDocument(doc: Document): List<SportsMatch> {
    return parseMatchesDocument(doc, referenceDateMs = System.currentTimeMillis())
  }

  private data class ProfCardWithLeague(
    val card: Element,
    val leagueName: String,
    val isPriority: Boolean
  )

  private fun isPriorityProfCard(card: Element, leagueName: String): Boolean {
    val statusAttr = card.attr("data-prof-status").trim().uppercase()
    if (statusAttr in setOf("1H", "HT", "2H", "ET", "INT", "LIVE", "FT", "PEN", "AET")) return true
    val lowerLeague = leagueName.lowercase()
    return PRIORITY_LEAGUE_KEYWORDS.any { lowerLeague.contains(it) }
  }

  fun parseMatchesDocument(doc: Document, referenceDateMs: Long): List<SportsMatch> {
    // Single O(N) pass tracking the current league header without calling card.parents()
    val nodes = doc.select("h3, .prof-league-name, .prof-league-title, .league-title, div.prof-match")
    val rawCandidates = ArrayList<ProfCardWithLeague>(minOf(nodes.size, 512))
    var currentLeague = ""

    for (node in nodes) {
      if (node.tagName().equals("div", ignoreCase = true) && node.hasClass("prof-match")) {
        rawCandidates.add(
          ProfCardWithLeague(
            card = node,
            leagueName = currentLeague,
            isPriority = isPriorityProfCard(node, currentLeague)
          )
        )
      } else {
        val text = cleanMetaLabel(node.text())
        if (text.length in 2..90 && !text.contains("اليوم") && !text.contains("أمس") && !text.contains("غد")) {
          currentLeague = text
        }
      }
    }

    // If a page has more than MAX_PROF_MATCH_CARDS (300), evaluate priority leagues/finished/live cards first
    // so major/Arab/African matches (e.g. CAF Champions League) are never truncated by minor youth leagues.
    val orderedCandidates: List<ProfCardWithLeague> = if (rawCandidates.size > MAX_PROF_MATCH_CARDS) {
      val priority = ArrayList<ProfCardWithLeague>(MAX_PROF_MATCH_CARDS)
      val rest = ArrayList<ProfCardWithLeague>(rawCandidates.size)
      for (item in rawCandidates) {
        if (item.isPriority) priority.add(item) else rest.add(item)
      }
      priority + rest
    } else {
      rawCandidates
    }

    val results = ArrayList<SportsMatch>(minOf(orderedCandidates.size, MAX_PROF_MATCH_CARDS))
    val seen = HashSet<String>(minOf(orderedCandidates.size, MAX_PROF_MATCH_CARDS) * 2)

    for (entry in orderedCandidates) {
      if (results.size >= MAX_PROF_MATCH_CARDS) break

      val card = entry.card
      val rawStatusCode = card.attr("data-prof-status").trim().uppercase()
      val fixtureId = card.attr("data-prof-fixture").trim()
      val matchTitleAttr = card.attr("data-prof-match-title").trim()

      val teams = card.select("div.prof-team")
      if (teams.size < 2) continue

      val homeEl = teams[0]
      val awayEl = teams[1]
      val homeTeam = extractCleanProfTeamName(homeEl.selectFirst("span.prof-team-name"))
      val awayTeam = extractCleanProfTeamName(awayEl.selectFirst("span.prof-team-name"))
      if (homeTeam.isBlank() || awayTeam.isBlank()) continue

      val scoreBox = card.selectFirst("div.prof-score")
      val timeSpanText = scoreBox?.selectFirst("span[dir=ltr]")?.text()?.trim().orEmpty()

      // Convert Morocco time (Africa/Casablanca) -> Cairo time (Africa/Cairo) using real TimeZones
      val (kickoffEpochMs, kickoffCairo24) = if (timeSpanText.isNotBlank()) {
        SportsHtmlToolkit.parseClockInTimeZoneToCairo(
          visibleTimeText = timeSpanText,
          sourceTimeZone = SportsHtmlToolkit.CASABLANCA_TZ,
          referenceDateMs = referenceDateMs
        )
      } else {
        0L to ""
      }

      // Parse only matches whose date is today or yesterday in Cairo time
      if (!SportsHtmlToolkit.isCairoTodayOrYesterday(kickoffEpochMs, referenceDateMs)) {
        continue
      }

      val matchHref = card.selectFirst("a[href]")?.attr("href").orEmpty()
      val matchUrl = if (matchHref.isNotBlank()) {
        SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, matchHref)
      } else {
        ""
      }
      val uniqueId = fixtureId.ifBlank { matchUrl.ifBlank { "$homeTeam|$awayTeam|$matchTitleAttr" } }
      if (!seen.add(uniqueId)) continue

      val homeLogo = resolveImgAttr(homeEl.selectFirst("img"))
      val awayLogo = resolveImgAttr(awayEl.selectFirst("img"))

      val bolds = scoreBox?.select("b").orEmpty()
      val arabicStatusText = scoreBox?.select("small span, span")
        ?.firstOrNull { !it.attr("dir").equals("ltr", ignoreCase = true) && it.select("b").isEmpty() && it.text().isNotBlank() }
        ?.text()?.trim().orEmpty()

      val status = mapProfStatus(rawStatusCode, arabicStatusText)
      val liveMinute = if (status == MatchStatus.LIVE) {
        val westernStatus = SportsHtmlToolkit.toWesternDigits(arabicStatusText)
          .replace(Regex("^مباشر\\s*[-•:]?\\s*"), "")
          .trim()
        val clockMatch = Regex("""\b(\d{1,3}:\d{2})\b""").find(westernStatus)?.groupValues?.getOrNull(1)
        val minuteMatch = GOAL_MINUTE_REGEX.find(westernStatus)?.value
        when {
          !clockMatch.isNullOrBlank() -> clockMatch
          !minuteMatch.isNullOrBlank() -> minuteMatch
          rawStatusCode == "HT" -> "استراحة"
          westernStatus.isNotBlank() -> westernStatus
          else -> ""
        }
      } else ""

      var homeScore: Int? = null
      var awayScore: Int? = null
      if (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) {
        if (bolds.size >= 3) {
          val h = SportsHtmlToolkit.toWesternDigits(bolds[0].text().trim()).toIntOrNull()
          val a = SportsHtmlToolkit.toWesternDigits(bolds[2].text().trim()).toIntOrNull()
          if (h != null && a != null && h in 0..99 && a in 0..99) {
            homeScore = h
            awayScore = a
          }
        } else if (bolds.size == 2) {
          val h = SportsHtmlToolkit.toWesternDigits(bolds[0].text().trim()).toIntOrNull()
          val a = SportsHtmlToolkit.toWesternDigits(bolds[1].text().trim()).toIntOrNull()
          if (h != null && a != null && h in 0..99 && a in 0..99) {
            homeScore = h
            awayScore = a
          }
        }
        if (homeScore == null || awayScore == null) {
          val fallbackPair = extractScorePair(scoreBox?.text().orEmpty())
          if (fallbackPair.first != null && fallbackPair.second != null) {
            homeScore = fallbackPair.first
            awayScore = fallbackPair.second
          }
        }
      }

      results.add(
        SportsMatch(
          id = uniqueId,
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          sourceRole = SportsSourceRole.SCORES,
          adapterType = SportsAdapterType.PROF_MATCH,
          matchUrl = matchUrl,
          homeTeam = homeTeam,
          awayTeam = awayTeam,
          homeLogoUrl = homeLogo,
          awayLogoUrl = awayLogo,
          leagueName = entry.leagueName,
          kickoffEpochMs = kickoffEpochMs,
          kickoffTimeCairo24 = kickoffCairo24,
          status = status,
          statusText = arabicStatusText.ifBlank { defaultArabicStatus(status, rawStatusCode) },
          liveMinute = liveMinute,
          homeScore = homeScore,
          awayScore = awayScore,
          scoreSource = if (homeScore != null && awayScore != null) sourceConfig.name else ""
        )
      )
    }
    return results
  }

  private fun extractCleanProfTeamName(nameEl: Element?): String {
    if (nameEl == null) return ""
    val own = cleanTeamLabel(nameEl.ownText())
    if (own.isNotBlank()) return own
    val cloned = nameEl.clone()
    cloned.select(".prof-cards, .prof-card-count, .prof-card, .prof-card-yellow, .prof-card-red, sup, small").remove()
    return cleanTeamLabel(cloned.text())
  }

  private fun mapProfStatus(code: String, arabicText: String): MatchStatus {
    return when (code) {
      "1H", "HT", "2H", "ET", "INT", "LIVE" -> MatchStatus.LIVE
      "FT", "PEN", "AET", "AWD", "ABD" -> MatchStatus.FINISHED
      "PST", "CANC" -> MatchStatus.POSTPONED
      "NS", "TBD" -> MatchStatus.UPCOMING
      else -> SportsHtmlToolkit.inferMatchStatus(arabicText, code).first
    }
  }

  private fun defaultArabicStatus(status: MatchStatus, code: String): String = when {
    code == "PEN" -> "انتهت (ركلات ترجيح)"
    code == "HT" -> "استراحة"
    status == MatchStatus.FINISHED -> "انتهت"
    status == MatchStatus.POSTPONED -> "مؤجلة"
    status == MatchStatus.UPCOMING -> "لم تبدأ"
    else -> "مباشر"
  }
}

/**
 * SCORES Adapter #2: Goal (https://www.goal.com/ar) (12s timeout)
 * - Dedupes cards by `href` BEFORE querying child DOM nodes or building [SportsMatch] objects.
 * - Keeps only today and yesterday in Cairo time.
 * - Skips walking the 1.1 MB `__NEXT_DATA__` tree on list pages when DOM cards already exist.
 * - NEVER returns streams (`SCORES` only).
 */
class GoalAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config) {

  override val sourceTimeoutSeconds: Int = 12
  override val sourceRetries: Int = 1

  override suspend fun getStreams(matchId: String): List<SportsStreamOption> = emptyList()

  companion object {
    const val GOAL_AR_LIVE_SCORES_PATH =
      "/ar/%D9%85%D8%A8%D8%A7%D8%B1%D9%8A%D8%A7%D8%AA-%D8%AC%D8%A7%D8%B1%D9%8A%D8%A9-%D8%AD%D8%A7%D9%84%D9%8A%D9%8B%D8%A7"
    const val MAX_GOAL_CARDS = 250
  }

  fun buildLiveScoresUrl(): String {
    val cleanBase = sourceConfig.baseUrl.trimEnd('/')
    return when {
      cleanBase.contains("%D9%85%D8%A8%D8%A7%D8%B1%D9%8A%D8%A7%D8%AA", ignoreCase = true) ||
        cleanBase.contains("مباريات-جارية", ignoreCase = true) ||
        cleanBase.endsWith("/live-scores", ignoreCase = true) -> cleanBase
      cleanBase.endsWith("/ar", ignoreCase = true) -> "${cleanBase.removeSuffix("/ar")}$GOAL_AR_LIVE_SCORES_PATH"
      else -> "https://www.goal.com$GOAL_AR_LIVE_SCORES_PATH"
    }
  }

  suspend fun getLiveScoresPageMatches(): List<SportsMatch> {
    val primaryUrl = buildLiveScoresUrl()
    val candidateUrls = listOf(
      primaryUrl,
      "https://www.goal.com/ar/live-scores"
    ).distinct()

    var lastErr: Throwable? = null
    for (url in candidateUrls) {
      try {
        val (scoresDoc, res) = SportsHtmlToolkit.fetchDocumentDetailed(
          url = url,
          sourceName = sourceConfig.name,
          referer = sourceConfig.baseUrl,
          retries = 0,
          timeoutSeconds = sourceTimeoutSeconds
        )
        val parsed = withContext(Dispatchers.Default) {
          parseMatchesDocument(scoresDoc)
        }
        SportsHtmlToolkit.logSourceParseMetrics(
          sourceName = "${sourceConfig.name} (live-scores)",
          httpStatus = res.httpStatus,
          cardsCount = parsed.size,
          durationMs = res.durationMs,
          doc = if (parsed.isEmpty()) scoresDoc else null
        )
        if (parsed.isNotEmpty()) return parsed
      } catch (ce: CancellationException) {
        throw ce
      } catch (t: Throwable) {
        lastErr = t
      }
    }
    if (lastErr != null) throw lastErr
    return emptyList()
  }

  override suspend fun getTodayMatches(): List<SportsMatch> {
    val (primaryDoc, primaryRes) = SportsHtmlToolkit.fetchDocumentDetailed(
      url = sourceConfig.baseUrl,
      sourceName = sourceConfig.name,
      retries = sourceRetries,
      timeoutSeconds = sourceTimeoutSeconds
    )
    val combined = withContext(Dispatchers.Default) {
      parseMatchesDocument(primaryDoc).toMutableList()
    }
    val seenHrefs = combined.mapNotNull { it.matchUrl.takeIf { u -> u.isNotBlank() } }.toMutableSet()
    val seenTeamPairs = combined.map {
      SportsMatchMergerAndSelector.buildTeamPairKey(it.homeTeam, it.awayTeam)
    }.toMutableSet()

    val cleanBase = sourceConfig.baseUrl.trimEnd('/')
    if (!cleanBase.contains("%D9%85%D8%A8%D8%A7%D8%B1%D9%8A%D8%A7%D8%AA", ignoreCase = true) &&
      !cleanBase.endsWith("/live-scores", ignoreCase = true)
    ) {
      try {
        for (m in getLiveScoresPageMatches()) {
          if (combined.size >= MAX_GOAL_CARDS) break
          if (m.matchUrl.isNotBlank() && !seenHrefs.add(m.matchUrl)) continue
          val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(m.homeTeam, m.awayTeam)
          if (pairKey.isNotBlank() && seenTeamPairs.add(pairKey)) {
            combined.add(m)
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Throwable) {
        // Primary page already succeeded; ignore optional live-scores supplement failure
      }
    }

    SportsHtmlToolkit.logSourceParseMetrics(
      sourceName = sourceConfig.name,
      httpStatus = primaryRes.httpStatus,
      cardsCount = combined.size,
      durationMs = primaryRes.durationMs,
      doc = if (combined.isEmpty()) primaryDoc else null
    )
    return combined
  }

  override fun parseMatchesDocument(doc: Document): List<SportsMatch> {
    val nowMs = System.currentTimeMillis()
    val cards = doc.select("a.fco-match-card")
    val results = ArrayList<SportsMatch>(minOf(cards.size + 64, MAX_GOAL_CARDS))
    val seenRawHrefs = HashSet<String>(cards.size * 2 + 32)
    val seenResolvedUrls = HashSet<String>(cards.size * 2 + 32)
    val seenPairs = HashSet<String>(cards.size * 2 + 32)
    var loggedMissingScoreMarkup = false

    for (card in cards) {
      if (results.size >= MAX_GOAL_CARDS) break

      // Dedupe by raw href BEFORE querying child elements or building objects
      val rawHref = card.attr("href").trim()
      if (rawHref.isNotBlank() && !seenRawHrefs.add(rawHref)) {
        continue
      }
      val matchUrl = SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, rawHref)
      if (matchUrl.isNotBlank() && !seenResolvedUrls.add(matchUrl)) {
        continue
      }
      val dedupeKey = matchUrl.ifBlank { rawHref }

      val statusAttr = card.attr("status").trim().uppercase()
      val dataStateAttr = card.attr("data-state").trim().uppercase()
      val stateText = SportsHtmlToolkit.toWesternDigits(
        card.selectFirst("span.fco-match-state")?.text()?.trim().orEmpty()
      )
      val status = mapGoalStatus(statusAttr, dataStateAttr, stateText)

      // Kickoff time & Cairo today/yesterday filter before building objects
      val timeAttr = card.selectFirst("time[datetime]")?.attr("datetime").orEmpty()
      val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
        isoOrAttr = timeAttr,
        visibleTimeText = if (status == MatchStatus.UPCOMING) stateText else "",
        sourceTimeZone = SportsHtmlToolkit.CAIRO_TZ,
        referenceDateMs = nowMs
      )
      if (!SportsHtmlToolkit.isCairoTodayOrYesterday(kickoffEpochMs, nowMs)) {
        continue
      }

      val homeTeamEl = card.selectFirst(".fco-match-card__team--home")
        ?: card.select(".fco-match-card__team").firstOrNull { it.className().contains("--home") }
        ?: card.select(".fco-match-card__team").getOrNull(0)
      val awayTeamEl = card.selectFirst(".fco-match-card__team--away")
        ?: card.select(".fco-match-card__team").firstOrNull { it.className().contains("--away") }
        ?: card.select(".fco-match-card__team").getOrNull(1)

      if (homeTeamEl == null || awayTeamEl == null) continue

      val homeTeam = cleanTeamLabel(
        homeTeamEl.selectFirst(".fco-team-name.fco-long-name, .fco-team-name.fco-full-name")?.text()
          ?: homeTeamEl.selectFirst(".fco-team-name")?.text().orEmpty()
      )
      val awayTeam = cleanTeamLabel(
        awayTeamEl.selectFirst(".fco-team-name.fco-long-name, .fco-team-name.fco-full-name")?.text()
          ?: awayTeamEl.selectFirst(".fco-team-name")?.text().orEmpty()
      )
      if (homeTeam.isBlank() || awayTeam.isBlank()) continue

      val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(homeTeam, awayTeam)
      if (pairKey.isNotBlank() && !seenPairs.add(pairKey) && dedupeKey.isBlank()) {
        continue
      }

      val competition = cleanMetaLabel(
        card.selectFirst("span.fco-match-card__competition")?.text().orEmpty()
      )
      val homeLogo = homeTeamEl.selectFirst("img")?.let { resolveImgAttr(it) }.orEmpty()
      val awayLogo = awayTeamEl.selectFirst("img")?.let { resolveImgAttr(it) }.orEmpty()

      val liveMinute = if (status == MatchStatus.LIVE) {
        GOAL_MINUTE_REGEX.find(stateText)?.value
          ?: stateText.takeIf { it.isNotBlank() && it.length <= 16 }.orEmpty()
      } else ""

      val scoreElements = card.select(".fco-match-card__score")
      var homeScore: Int? = null
      var awayScore: Int? = null
      if (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) {
        if (scoreElements.size >= 2) {
          val h = SportsHtmlToolkit.toWesternDigits(scoreElements[0].text().trim()).toIntOrNull()
          val a = SportsHtmlToolkit.toWesternDigits(scoreElements[1].text().trim()).toIntOrNull()
          if (h != null && a != null && h in 0..99 && a in 0..99) {
            homeScore = h
            awayScore = a
          }
        }
        if (homeScore == null || awayScore == null) {
          val hAlt = SportsHtmlToolkit.toWesternDigits(
            homeTeamEl.selectFirst("[class*='score']")?.text()?.trim().orEmpty()
          ).toIntOrNull()
          val aAlt = SportsHtmlToolkit.toWesternDigits(
            awayTeamEl.selectFirst("[class*='score']")?.text()?.trim().orEmpty()
          ).toIntOrNull()
          if (hAlt != null && aAlt != null && hAlt in 0..99 && aAlt in 0..99) {
            homeScore = hAlt
            awayScore = aAlt
          }
        }
        if ((homeScore == null || awayScore == null) && !loggedMissingScoreMarkup) {
          loggedMissingScoreMarkup = true
          val rawScoreHtml = card.select("[class*='score']").outerHtml()
            .ifBlank { card.outerHtml() }
            .replace(ADAPTER_WS_REGEX, " ")
            .take(240)
          AppDiagnosticsLogger.log(
            tag = "Matches",
            message = "[Goal] Empty score for $homeTeam vs $awayTeam (status=$statusAttr/$dataStateAttr) | scoreHtml=$rawScoreHtml",
            isError = false
          )
        }
      }

      results.add(
        SportsMatch(
          id = dedupeKey.ifBlank { "goal_${homeTeam}_$awayTeam" },
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          sourceRole = SportsSourceRole.SCORES,
          adapterType = SportsAdapterType.GOAL,
          matchUrl = matchUrl,
          homeTeam = homeTeam,
          awayTeam = awayTeam,
          homeLogoUrl = homeLogo,
          awayLogoUrl = awayLogo,
          leagueName = competition,
          kickoffEpochMs = kickoffEpochMs,
          kickoffTimeCairo24 = kickoffCairo24,
          status = status,
          statusText = stateText.ifBlank {
            when (status) {
              MatchStatus.FINISHED -> "انتهت"
              MatchStatus.POSTPONED -> "مؤجلة"
              MatchStatus.UPCOMING -> "لم تبدأ"
              MatchStatus.LIVE -> "مباشر"
            }
          },
          liveMinute = liveMinute,
          homeScore = homeScore,
          awayScore = awayScore,
          scoreSource = if (homeScore != null && awayScore != null) sourceConfig.name else ""
        )
      )
    }

    // 2. Parse Goal Arabic live-scores list items (`div.fco-match-list-item`) in single O(N) pass tracking competition headers
    val sectionAndItemNodes = doc.select(".fco-competition-section__header-name, div.fco-match-list-item")
    var currentCompetition = ""
    for (node in sectionAndItemNodes) {
      if (results.size >= MAX_GOAL_CARDS) break
      if (!node.hasClass("fco-match-list-item")) {
        val text = cleanMetaLabel(node.text())
        if (text.isNotBlank()) currentCompetition = text
        continue
      }

      val item = node
      val anchor = item.selectFirst("a.fco-match-data, a[href]")
      val rawHref = anchor?.attr("href")?.trim().orEmpty()
      // Dedupe by rawHref BEFORE building objects
      if (rawHref.isNotBlank() && !seenRawHrefs.add(rawHref)) {
        continue
      }
      val matchUrl = SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, rawHref)
      if (matchUrl.isNotBlank() && !seenResolvedUrls.add(matchUrl)) {
        continue
      }

      val matchIdAttr = item.attr("data-match-id").trim()
      val statusAttr = item.attr("data-match-status").trim().uppercase()
      val stateText = SportsHtmlToolkit.toWesternDigits(
        item.selectFirst(".fco-match-status, .fco-match-state")?.text()?.trim().orEmpty()
      )
      val status = mapGoalStatus(statusAttr, statusAttr, stateText)

      val timeAttr = item.selectFirst("time[datetime]")?.attr("datetime").orEmpty()
      val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
        isoOrAttr = timeAttr,
        visibleTimeText = if (status == MatchStatus.UPCOMING) stateText else "",
        sourceTimeZone = SportsHtmlToolkit.CAIRO_TZ,
        referenceDateMs = nowMs
      )
      if (!SportsHtmlToolkit.isCairoTodayOrYesterday(kickoffEpochMs, nowMs)) {
        continue
      }

      val homeEl = item.selectFirst(".fco-match-team[data-side=team-a]")
        ?: item.select(".fco-match-team").getOrNull(0)
      val awayEl = item.selectFirst(".fco-match-team[data-side=team-b]")
        ?: item.select(".fco-match-team").getOrNull(1)
      if (homeEl == null || awayEl == null) continue

      val homeTeam = cleanTeamLabel(
        homeEl.selectFirst(".fco-team-name.fco-full-name, .fco-team-name.fco-long-name")?.text()
          ?: homeEl.selectFirst(".fco-team-name")?.text().orEmpty()
      )
      val awayTeam = cleanTeamLabel(
        awayEl.selectFirst(".fco-team-name.fco-full-name, .fco-team-name.fco-long-name")?.text()
          ?: awayEl.selectFirst(".fco-team-name")?.text().orEmpty()
      )
      if (homeTeam.isBlank() || awayTeam.isBlank()) continue

      val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(homeTeam, awayTeam)
      if (pairKey.isBlank() || !seenPairs.add(pairKey)) continue

      val homeLogo = homeEl.selectFirst("img")?.let { resolveImgAttr(it) }.orEmpty()
      val awayLogo = awayEl.selectFirst("img")?.let { resolveImgAttr(it) }.orEmpty()

      val liveMinute = if (status == MatchStatus.LIVE) {
        GOAL_MINUTE_REGEX.find(stateText)?.value
          ?: stateText.takeIf { it.isNotBlank() && it.length <= 16 }.orEmpty()
      } else ""

      var homeScore: Int? = null
      var awayScore: Int? = null
      if (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) {
        val hText = item.selectFirst(".fco-team-score[data-side=team-a] .fco-team-score__value, .fco-team-score[data-side=team-a]")
          ?.text()?.trim().orEmpty()
        val aText = item.selectFirst(".fco-team-score[data-side=team-b] .fco-team-score__value, .fco-team-score[data-side=team-b]")
          ?.text()?.trim().orEmpty()
        val h = SportsHtmlToolkit.toWesternDigits(hText).toIntOrNull()
        val a = SportsHtmlToolkit.toWesternDigits(aText).toIntOrNull()
        if (h != null && a != null && h in 0..99 && a in 0..99) {
          homeScore = h
          awayScore = a
        }
      }

      results.add(
        SportsMatch(
          id = matchIdAttr.ifBlank { matchUrl.ifBlank { "goal_list_$pairKey" } },
          sourceId = sourceConfig.id,
          sourceName = sourceConfig.name,
          sourceRole = SportsSourceRole.SCORES,
          adapterType = SportsAdapterType.GOAL,
          matchUrl = matchUrl,
          homeTeam = homeTeam,
          awayTeam = awayTeam,
          homeLogoUrl = homeLogo,
          awayLogoUrl = awayLogo,
          leagueName = currentCompetition,
          kickoffEpochMs = kickoffEpochMs,
          kickoffTimeCairo24 = kickoffCairo24,
          status = status,
          statusText = stateText.ifBlank {
            when (status) {
              MatchStatus.FINISHED -> "انتهت"
              MatchStatus.POSTPONED -> "مؤجلة"
              MatchStatus.UPCOMING -> "لم تبدأ"
              MatchStatus.LIVE -> "مباشر"
            }
          },
          liveMinute = liveMinute,
          homeScore = homeScore,
          awayScore = awayScore,
          scoreSource = if (homeScore != null && awayScore != null) sourceConfig.name else ""
        )
      )
    }

    // 3. Only parse script#__NEXT_DATA__ if DOM cards returned 0 matches (avoids 15 MB JSON map allocation on normal pages)
    if (results.isEmpty()) {
      val nextDataRaw = doc.selectFirst("script#__NEXT_DATA__")?.data().orEmpty()
      if (nextDataRaw.isNotBlank()) {
        try {
          val root = SportsMiniJsonParser.parse(nextDataRaw)
          if (root != null) {
            for (jsonMatch in extractMatchesFromGoalNextDataJson(root, nowMs)) {
              if (results.size >= MAX_GOAL_CARDS) break
              if (jsonMatch.matchUrl.isNotBlank() && !seenResolvedUrls.add(jsonMatch.matchUrl)) continue
              val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(jsonMatch.homeTeam, jsonMatch.awayTeam)
              if (pairKey.isNotBlank() && seenPairs.add(pairKey)) {
                results.add(jsonMatch)
              }
            }
          }
        } catch (_: Throwable) {
        }
      }
    }

    return results
  }

  private fun extractMatchesFromGoalNextDataJson(root: Any, nowMs: Long): List<SportsMatch> {
    val extracted = mutableListOf<SportsMatch>()
    val seenPairs = mutableSetOf<String>()

    fun extractTeamName(teamObj: Map<*, *>?): String {
      if (teamObj == null) return ""
      return cleanTeamLabel(
        (teamObj["full"] as? String)?.trim().orEmpty()
          .ifBlank { (teamObj["long"] as? String)?.trim().orEmpty() }
          .ifBlank { (teamObj["longName"] as? String)?.trim().orEmpty() }
          .ifBlank { (teamObj["name"] as? String)?.trim().orEmpty() }
          .ifBlank { (teamObj["fullName"] as? String)?.trim().orEmpty() }
          .ifBlank { (teamObj["short"] as? String)?.trim().orEmpty() }
          .ifBlank { (teamObj["shortName"] as? String)?.trim().orEmpty() }
      )
    }

    fun extractTeamLogo(teamObj: Map<*, *>?): String {
      if (teamObj == null) return ""
      val direct = (teamObj["crestUrl"] as? String)?.trim().orEmpty()
        .ifBlank { (teamObj["logo"] as? String)?.trim().orEmpty() }
        .ifBlank { (teamObj["image"] as? String)?.trim().orEmpty() }
      if (direct.isNotBlank()) return SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, direct)
      val crestMap = (teamObj["crest"] as? Map<*, *>) ?: (teamObj["image"] as? Map<*, *>)
      val nested = (crestMap?.get("url") as? String)?.trim().orEmpty()
      return if (nested.isNotBlank()) SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, nested) else ""
    }

    fun walk(node: Any?, inheritedCompetition: String, depth: Int) {
      if (node == null || depth > 14 || extracted.size >= MAX_GOAL_CARDS) return
      when (node) {
        is Map<*, *> -> {
          val compName = cleanMetaLabel(
            ((node["competition"] as? Map<*, *>)?.get("name") as? String)?.trim().orEmpty()
              .ifBlank { (node["competitionName"] as? String)?.trim().orEmpty() }
              .ifBlank {
                if (node.containsKey("matches") || node.containsKey("fixtures")) {
                  (node["name"] as? String)?.trim().orEmpty()
                } else ""
              }
              .ifBlank { inheritedCompetition }
          )

          val homeMap = (node["home"] as? Map<*, *>)
            ?: (node["teamA"] as? Map<*, *>)
            ?: (node["homeTeam"] as? Map<*, *>)
          val awayMap = (node["away"] as? Map<*, *>)
            ?: (node["teamB"] as? Map<*, *>)
            ?: (node["awayTeam"] as? Map<*, *>)

          if (homeMap != null && awayMap != null) {
            val homeTeam = extractTeamName(homeMap)
            val awayTeam = extractTeamName(awayMap)
            if (homeTeam.isNotBlank() && awayTeam.isNotBlank() && !homeTeam.equals(awayTeam, ignoreCase = true)) {
              val startStr = ((node["startDate"] as? String)
                ?: (node["kickoff"] as? String)
                ?: (node["date"] as? String)
                ?: (node["utcTime"] as? String)).orEmpty()
              val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
                isoOrAttr = startStr,
                visibleTimeText = "",
                sourceTimeZone = SportsHtmlToolkit.CAIRO_TZ,
                referenceDateMs = nowMs
              )
              if (SportsHtmlToolkit.isCairoTodayOrYesterday(kickoffEpochMs, nowMs)) {
                val pairKey = SportsMatchMergerAndSelector.buildTeamPairKey(homeTeam, awayTeam)
                if (pairKey.isNotBlank() && seenPairs.add(pairKey)) {
                  val rawStatus = ((node["status"] as? String)
                    ?: (node["state"] as? String)
                    ?: ((node["period"] as? Map<*, *>)?.get("type") as? String)).orEmpty()
                  val stateText = SportsHtmlToolkit.toWesternDigits(
                    ((node["stateText"] as? String) ?: (node["displayStatus"] as? String)).orEmpty()
                  )
                  val status = mapGoalStatus(rawStatus, rawStatus, stateText)

                  val scoresMap = (node["score"] as? Map<*, *>) ?: (node["scores"] as? Map<*, *>)
                  val hScore = SportsHtmlToolkit.toWesternDigits(
                    (homeMap["score"]?.toString()
                      ?: scoresMap?.get("home")?.toString()
                      ?: scoresMap?.get("teamA")?.toString()).orEmpty()
                  ).toIntOrNull()
                  val aScore = SportsHtmlToolkit.toWesternDigits(
                    (awayMap["score"]?.toString()
                      ?: scoresMap?.get("away")?.toString()
                      ?: scoresMap?.get("teamB")?.toString()).orEmpty()
                  ).toIntOrNull()
                  val allowScore = (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) &&
                    hScore != null && aScore != null && hScore in 0..99 && aScore in 0..99

                  val rawLink = ((node["url"] as? String)
                    ?: (node["href"] as? String)
                    ?: ((node["link"] as? Map<*, *>)?.get("url") as? String)).orEmpty()
                  val matchUrl = SportsHtmlToolkit.resolveUrl(sourceConfig.baseUrl, rawLink)
                  val matchId = (node["id"]?.toString()).orEmpty().ifBlank { matchUrl.ifBlank { "goal_json_$pairKey" } }

                  extracted.add(
                    SportsMatch(
                      id = matchId,
                      sourceId = sourceConfig.id,
                      sourceName = sourceConfig.name,
                      sourceRole = SportsSourceRole.SCORES,
                      adapterType = SportsAdapterType.GOAL,
                      matchUrl = matchUrl,
                      homeTeam = homeTeam,
                      awayTeam = awayTeam,
                      homeLogoUrl = extractTeamLogo(homeMap),
                      awayLogoUrl = extractTeamLogo(awayMap),
                      leagueName = compName,
                      kickoffEpochMs = kickoffEpochMs,
                      kickoffTimeCairo24 = kickoffCairo24,
                      status = status,
                      statusText = stateText.ifBlank {
                        when (status) {
                          MatchStatus.FINISHED -> "انتهت"
                          MatchStatus.POSTPONED -> "مؤجلة"
                          MatchStatus.UPCOMING -> "لم تبدأ"
                          MatchStatus.LIVE -> "مباشر"
                        }
                      },
                      homeScore = if (allowScore) hScore else null,
                      awayScore = if (allowScore) aScore else null,
                      scoreSource = if (allowScore) sourceConfig.name else ""
                    )
                  )
                }
              }
            }
          }

          for ((_, child) in node) {
            if (child is Map<*, *> || child is List<*>) {
              walk(child, compName, depth + 1)
            }
          }
        }
        is List<*> -> {
          for (i in 0 until minOf(node.size, 120)) {
            walk(node[i], inheritedCompetition, depth + 1)
          }
        }
      }
    }

    walk(root, "", 0)
    return extracted
  }

  override fun parseDetailsDocument(doc: Document, matchUrl: String): SportsMatchDetails {
    val base = super.parseDetailsDocument(doc, matchUrl)
    val goals = base.goals.toMutableList()
    val lineups = base.lineups.toMutableList()
    var stadium = base.stadiumName
    var league = base.leagueName
    var summary = base.summaryText

    val nextDataRaw = doc.selectFirst("script#__NEXT_DATA__")?.data().orEmpty()
    if (nextDataRaw.isNotBlank()) {
      try {
        val root = SportsMiniJsonParser.parse(nextDataRaw)
        if (root != null) {
          val parsedNext = parseGoalNextData(root, base.homeTeam, base.awayTeam)
          if (parsedNext.goals.size > goals.size) {
            goals.clear()
            goals.addAll(parsedNext.goals)
          }
          if (parsedNext.lineups.sumOf { it.players.size } > lineups.sumOf { it.players.size }) {
            lineups.clear()
            lineups.addAll(parsedNext.lineups)
          }
          if (stadium.isBlank() && parsedNext.stadium.isNotBlank()) stadium = parsedNext.stadium
          if (league.isBlank() && parsedNext.league.isNotBlank()) league = parsedNext.league
          if (summary.isBlank() && parsedNext.summary.isNotBlank()) summary = parsedNext.summary
        }
      } catch (_: Throwable) {
      }
    }

    if (goals.isEmpty()) {
      val domGoalNodes = doc.select("[class*='goal-event'], [class*='match-event'], [class*='scorer']")
      for (node in domGoalNodes) {
        val txt = SportsHtmlToolkit.toWesternDigits(node.text().trim())
        if (txt.length !in 3..80) continue
        val min = GOAL_MINUTE_REGEX.find(txt)?.value.orEmpty()
        val scorer = txt.replace(min, "").trim(' ', '-', ':', '•')
        if (scorer.length >= 2 && goals.none { it.scorer == scorer && it.minute == min }) {
          val cls = node.className().lowercase()
          val side = when {
            cls.contains("home") -> "home"
            cls.contains("away") -> "away"
            else -> ""
          }
          goals.add(MatchGoalEvent(minute = min, scorer = scorer, teamSide = side))
        }
      }
    }

    if (lineups.isEmpty()) {
      val lineupContainers = doc.select("[class*='lineup__team'], [class*='lineup-team'], [class*='formation']")
      for ((idx, container) in lineupContainers.take(2).withIndex()) {
        val players = container.select("[class*='player-name'], [class*='player__name'], li")
          .map { it.text().trim() }
          .filter { it.length in 2..45 }
          .distinct()
          .take(15)
        if (players.size >= 5) {
          val formation = SportsHtmlToolkit.toWesternDigits(
            FORMATION_REGEX.find(container.text())?.value.orEmpty()
          )
          lineups.add(
            MatchLineup(
              teamName = if (idx == 0) base.homeTeam.ifBlank { "الفريق المضيف" } else base.awayTeam.ifBlank { "الفريق الضيف" },
              formation = formation,
              players = players
            )
          )
        }
      }
    }

    return base.copy(
      leagueName = league,
      stadiumName = stadium,
      summaryText = summary,
      goals = goals,
      lineups = lineups
    )
  }

  private data class GoalNextDataExtracted(
    val goals: List<MatchGoalEvent>,
    val lineups: List<MatchLineup>,
    val stadium: String,
    val league: String,
    val summary: String
  )

  private fun parseGoalNextData(root: Any, homeFallback: String, awayFallback: String): GoalNextDataExtracted {
    val goals = mutableListOf<MatchGoalEvent>()
    val lineups = mutableListOf<MatchLineup>()
    var stadium = ""
    var league = ""
    var summary = ""

    fun walk(node: Any?, depth: Int) {
      if (node == null || depth > 12) return
      when (node) {
        is Map<*, *> -> {
          if (stadium.isBlank()) {
            val venueMap = node["venue"] as? Map<*, *>
            val vName = (venueMap?.get("name") as? String)?.trim().orEmpty()
              .ifBlank { (node["stadiumName"] as? String)?.trim().orEmpty() }
            if (vName.length in 3..80) stadium = vName
          }
          if (league.isBlank()) {
            val compMap = node["competition"] as? Map<*, *>
            val cName = (compMap?.get("name") as? String)?.trim().orEmpty()
            if (cName.length in 3..80) league = cName
          }
          if (summary.isBlank()) {
            val desc = (node["description"] as? String)?.trim().orEmpty()
            if (desc.length in 30..360) summary = desc
          }

          val eventsList = (node["goals"] as? List<*>) ?: (node["events"] as? List<*>)
          if (eventsList != null && goals.isEmpty()) {
            for (item in eventsList) {
              val ev = item as? Map<*, *> ?: continue
              val type = (ev["type"] as? String)?.lowercase().orEmpty()
              val isGoal = type.isBlank() || type.contains("goal") || type.contains("penalty")
              if (!isGoal) continue
              val scorerName = ((ev["scorer"] as? Map<*, *>)?.get("name") as? String)?.trim().orEmpty()
                .ifBlank { ((ev["player"] as? Map<*, *>)?.get("name") as? String)?.trim().orEmpty() }
                .ifBlank { (ev["scorerName"] as? String)?.trim().orEmpty() }
                .ifBlank { (ev["playerName"] as? String)?.trim().orEmpty() }
              if (scorerName.length < 2) continue
              val minRaw = (ev["minute"]?.toString() ?: ev["time"]?.toString()).orEmpty().trim()
              val minFormatted = if (minRaw.isNotBlank()) {
                val w = SportsHtmlToolkit.toWesternDigits(minRaw)
                if (w.endsWith("'")) w else "$w'"
              } else ""
              val sideRaw = ((ev["side"] as? String) ?: (ev["teamSide"] as? String)).orEmpty().lowercase()
              val side = when {
                sideRaw.contains("home") -> "home"
                sideRaw.contains("away") -> "away"
                else -> ""
              }
              if (goals.none { it.scorer == scorerName && it.minute == minFormatted }) {
                goals.add(MatchGoalEvent(minute = minFormatted, scorer = scorerName, teamSide = side))
              }
            }
          }

          val lineupsMap = node["lineups"] as? Map<*, *>
          if (lineupsMap != null && lineups.isEmpty()) {
            extractGoalLineupTeam(lineupsMap["home"] as? Map<*, *>, homeFallback.ifBlank { "الفريق المضيف" })?.let { lineups.add(it) }
            extractGoalLineupTeam(lineupsMap["away"] as? Map<*, *>, awayFallback.ifBlank { "الفريق الضيف" })?.let { lineups.add(it) }
          }
          val homeLineupMap = node["homeLineup"] as? Map<*, *>
          val awayLineupMap = node["awayLineup"] as? Map<*, *>
          if (lineups.isEmpty() && (homeLineupMap != null || awayLineupMap != null)) {
            extractGoalLineupTeam(homeLineupMap, homeFallback.ifBlank { "الفريق المضيف" })?.let { lineups.add(it) }
            extractGoalLineupTeam(awayLineupMap, awayFallback.ifBlank { "الفريق الضيف" })?.let { lineups.add(it) }
          }

          for ((_, child) in node) {
            if (child is Map<*, *> || child is List<*>) {
              walk(child, depth + 1)
            }
          }
        }
        is List<*> -> {
          for (i in 0 until minOf(node.size, 40)) {
            walk(node[i], depth + 1)
          }
        }
      }
    }

    walk(root, 0)
    return GoalNextDataExtracted(
      goals = goals,
      lineups = lineups,
      stadium = stadium,
      league = league,
      summary = summary
    )
  }

  private fun extractGoalLineupTeam(obj: Map<*, *>?, fallbackTeamName: String): MatchLineup? {
    if (obj == null) return null
    val teamName = (obj["teamName"] as? String)?.trim().orEmpty()
      .ifBlank { ((obj["team"] as? Map<*, *>)?.get("name") as? String)?.trim().orEmpty() }
      .ifBlank { fallbackTeamName }
    val formation = SportsHtmlToolkit.toWesternDigits((obj["formation"] as? String)?.trim().orEmpty())
    val playersList = (obj["startingXI"] as? List<*>)
      ?: (obj["starters"] as? List<*>)
      ?: (obj["players"] as? List<*>)
      ?: (obj["lineup"] as? List<*>)
      ?: return null

    val players = mutableListOf<String>()
    for (p in playersList) {
      val name = when (p) {
        is Map<*, *> -> (p["name"] as? String)?.trim().orEmpty()
          .ifBlank { (p["matchName"] as? String)?.trim().orEmpty() }
          .ifBlank { (p["shortName"] as? String)?.trim().orEmpty() }
          .ifBlank { ((p["player"] as? Map<*, *>)?.get("name") as? String)?.trim().orEmpty() }
        is String -> p.trim()
        else -> ""
      }
      if (name.length in 2..45 && !players.contains(name)) {
        players.add(name)
      }
    }
    if (players.isEmpty()) return null
    return MatchLineup(teamName = teamName, formation = formation, players = players.take(15))
  }

  private fun mapGoalStatus(statusAttr: String, dataStateAttr: String, stateText: String): MatchStatus {
    val combined = "$statusAttr $dataStateAttr".uppercase()
    return when {
      combined.contains("RESULT") || combined.contains("PLAYED") || combined.contains("FT") ||
        combined.contains("FINISHED") || stateText.contains("انتهت") -> MatchStatus.FINISHED
      combined.contains("POSTPONED") || combined.contains("CANCELLED") || stateText.contains("مؤجل") -> MatchStatus.POSTPONED
      combined.contains("LIVE") || combined.contains("PLAYING") || combined.contains("INPLAY") ||
        combined.contains("HALF_TIME") -> MatchStatus.LIVE
      combined.contains("FIXTURE") || combined.contains("PRE_MATCH") || combined.contains("SCHEDULED") -> MatchStatus.UPCOMING
      else -> SportsHtmlToolkit.inferMatchStatus(stateText, combined).first
    }
  }
}

/**
 * STREAMS Adapter #4 (Experimental): Yacine (https://yacinews.com/)
 * Always logs one explicit line per fetch:
 * - `[Yacine] cards=N duration=Xms` when cards are parsed
 * - `[Yacine] no cards` when 0 cards or unreachable
 */
class YacineAdapter(
  config: SportsSourceConfig,
  @Suppress("UNUSED_PARAMETER") private val appContext: Context?
) : BaseSportsHtmlAdapter(config) {

  override val sourceTimeoutSeconds: Int = 10
  override val sourceRetries: Int = 0

  override suspend fun getTodayMatches(): List<SportsMatch> {
    val startedAt = System.currentTimeMillis()
    return try {
      val (doc, res) = SportsHtmlToolkit.fetchDocumentDetailed(
        url = sourceConfig.baseUrl,
        sourceName = sourceConfig.name,
        retries = sourceRetries,
        timeoutSeconds = sourceTimeoutSeconds
      )
      val parsed = withContext(Dispatchers.Default) {
        parseMatchesDocument(doc)
      }
      if (parsed.isNotEmpty()) {
        AppDiagnosticsLogger.log(
          tag = "Matches",
          message = "[Yacine] cards=${parsed.size} duration=${res.durationMs}ms",
          isError = false
        )
      } else {
        AppDiagnosticsLogger.log(
          tag = "Matches",
          message = "[Yacine] no cards (HTTP=${res.httpStatus} duration=${res.durationMs}ms)",
          isError = false
        )
      }
      parsed
    } catch (ce: CancellationException) {
      throw ce
    } catch (t: Throwable) {
      val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
      AppDiagnosticsLogger.log(
        tag = "Matches",
        message = "[Yacine] no cards (duration=${elapsed}ms error=${t.message})",
        isError = false
      )
      emptyList()
    }
  }

  companion object {
    /**
     * Pure, unit-testable parser converting the JSON array read from Yacine's rendered DOM into [SportsMatch] items.
     */
    fun parseYacineDomJson(cardsJson: String, config: SportsSourceConfig): List<SportsMatch> {
      val trimmed = cardsJson.trim()
      if (trimmed.isBlank() || trimmed == "[]") return emptyList()
      val results = mutableListOf<SportsMatch>()
      val seen = mutableSetOf<String>()
      try {
        val arr = SportsMiniJsonParser.parse(trimmed) as? List<*> ?: return emptyList()
        for ((i, item) in arr.withIndex()) {
          val obj = item as? Map<*, *> ?: continue
          val homeTeam = (obj["homeTeam"] as? String)?.trim().orEmpty()
          val awayTeam = (obj["awayTeam"] as? String)?.trim().orEmpty()
          if (homeTeam.isBlank() || awayTeam.isBlank() || homeTeam.equals(awayTeam, ignoreCase = true)) continue

          val watchUrl = SportsHtmlToolkit.resolveUrl(config.baseUrl, (obj["watchUrl"] as? String).orEmpty())
          val dedupeKey = watchUrl.ifBlank { "$homeTeam|$awayTeam" }
          if (!seen.add(dedupeKey)) continue

          val timeText = (obj["timeText"] as? String)?.trim().orEmpty()
          val statusText = SportsHtmlToolkit.toWesternDigits((obj["statusText"] as? String)?.trim().orEmpty())
          val scoreText = SportsHtmlToolkit.toWesternDigits((obj["scoreText"] as? String)?.trim().orEmpty())
          val (status, liveMinute) = SportsHtmlToolkit.inferMatchStatus(statusText)
          val scoreMatch = SCORE_PAIR_REGEX.find(scoreText)
          val parsedH = scoreMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
          val parsedA = scoreMatch?.groupValues?.getOrNull(2)?.toIntOrNull()
          val allowScore = (status == MatchStatus.LIVE || status == MatchStatus.FINISHED) &&
            parsedH != null && parsedA != null

          val (kickoffEpochMs, kickoffCairo24) = SportsHtmlToolkit.parseKickoffToCairo(
            isoOrAttr = "",
            visibleTimeText = timeText,
            sourceTimeZone = SportsHtmlToolkit.CAIRO_TZ
          )

          results.add(
            SportsMatch(
              id = watchUrl.ifBlank { "yacine_${i}_${homeTeam}_$awayTeam" },
              sourceId = config.id,
              sourceName = config.name,
              sourceRole = config.sourceRole,
              adapterType = SportsAdapterType.YACINE,
              matchUrl = watchUrl,
              homeTeam = homeTeam,
              awayTeam = awayTeam,
              homeLogoUrl = SportsHtmlToolkit.resolveUrl(config.baseUrl, (obj["homeLogo"] as? String).orEmpty()),
              awayLogoUrl = SportsHtmlToolkit.resolveUrl(config.baseUrl, (obj["awayLogo"] as? String).orEmpty()),
              leagueName = (obj["leagueName"] as? String)?.trim().orEmpty(),
              kickoffEpochMs = kickoffEpochMs,
              kickoffTimeCairo24 = kickoffCairo24,
              status = status,
              statusText = statusText,
              liveMinute = liveMinute,
              homeScore = if (allowScore) parsedH else null,
              awayScore = if (allowScore) parsedA else null,
              scoreSource = if (allowScore) config.name else ""
            )
          )
        }
      } catch (_: Throwable) {
      }
      return results
    }
  }
}

/**
 * Generic adapter for any custom sports URL added later by the user in Admin Settings.
 */
class GenericSportsSiteAdapter(config: SportsSourceConfig) : BaseSportsHtmlAdapter(config)

/**
 * Zero-dependency, lightweight pure-Kotlin JSON parser used by GoalAdapter (__NEXT_DATA__)
 * and YacineAdapter (rendered DOM JSON) so parsing works identically on Android 7+, Android 13,
 * and local JVM unit tests without relying on Android SDK org.json stubs.
 */
internal object SportsMiniJsonParser {
  fun parse(raw: String): Any? {
    val p = Cursor(raw)
    return p.parseValue()
  }

  private class Cursor(private val s: String) {
    private var i = 0

    private fun skipWs() {
      while (i < s.length && s[i] <= ' ') i++
    }

    fun parseValue(): Any? {
      skipWs()
      if (i >= s.length) return null
      return when (s[i]) {
        '{' -> parseObject()
        '[' -> parseArray()
        '"' -> parseString()
        't' -> if (s.startsWith("true", i)) { i += 4; true } else null
        'f' -> if (s.startsWith("false", i)) { i += 5; false } else null
        'n' -> if (s.startsWith("null", i)) { i += 4; null } else null
        else -> parseNumber()
      }
    }

    private fun parseObject(): Map<String, Any?> {
      val map = LinkedHashMap<String, Any?>()
      i++ // '{'
      skipWs()
      if (i < s.length && s[i] == '}') { i++; return map }
      while (i < s.length) {
        skipWs()
        if (i >= s.length || s[i] != '"') break
        val key = parseString()
        skipWs()
        if (i >= s.length || s[i] != ':') break
        i++
        val value = parseValue()
        map[key] = value
        skipWs()
        if (i < s.length && s[i] == ',') { i++; continue }
        if (i < s.length && s[i] == '}') { i++; break }
        break
      }
      return map
    }

    private fun parseArray(): List<Any?> {
      val list = ArrayList<Any?>()
      i++ // '['
      skipWs()
      if (i < s.length && s[i] == ']') { i++; return list }
      while (i < s.length) {
        list.add(parseValue())
        skipWs()
        if (i < s.length && s[i] == ',') { i++; continue }
        if (i < s.length && s[i] == ']') { i++; break }
        break
      }
      return list
    }

    private fun parseString(): String {
      val sb = StringBuilder()
      i++ // opening '"'
      while (i < s.length) {
        val ch = s[i++]
        when (ch) {
          '"' -> return sb.toString()
          '\\' -> {
            if (i >= s.length) break
            when (val esc = s[i++]) {
              '"', '\\', '/' -> sb.append(esc)
              'b' -> sb.append('\b')
              'f' -> sb.append('\u000C')
              'n' -> sb.append('\n')
              'r' -> sb.append('\r')
              't' -> sb.append('\t')
              'u' -> {
                if (i + 4 <= s.length) {
                  val hex = s.substring(i, i + 4).toIntOrNull(16)
                  if (hex != null) sb.append(hex.toChar())
                  i += 4
                }
              }
              else -> sb.append(esc)
            }
          }
          else -> sb.append(ch)
        }
      }
      return sb.toString()
    }

    private fun parseNumber(): String {
      val start = i
      while (i < s.length && s[i] in "0123456789+-.eE") i++
      return s.substring(start, i)
    }
  }
}
