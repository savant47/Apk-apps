package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import com.example.model.Bookmark
import com.example.model.ControlMode
import com.example.model.HistoryEntry
import com.example.model.SourceType
import com.example.model.SportsAdapterType
import com.example.model.SportsSourceConfig
import com.example.model.SportsSourceRole
import com.example.model.StreamingPortal
import com.example.model.SubtitleEdgeStyle
import com.example.model.SubtitleStyleConfig
import com.example.model.TraktCalendarItem
import com.example.model.TraktExcludedReason
import com.example.model.TraktExcludedShow
import com.example.model.TraktPlaybackProgressItem
import com.example.model.TraktWatchlistItem
import com.example.model.UpNextItem
import com.example.sports.SportsAdBlockPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

enum class AppDisplayMode(val arabicTitle: String, val subtitle: String) {
  MOBILE("📱 منظور الهاتف المحمول", "واجهة رأسية متناسقة تعمل باللمس ومصممة خصيصاً لشاشات الهواتف المحمولة"),
  TV("📺 منظور الشاشة أو التابلت", "واجهة أفقية عريضة للشاشات والرسيفرات والتابلت مع دعم الريموت والماوس")
}

data class PlaybackProgressRecord(
  val contentKey: String,
  val displayTitle: String,
  val positionMs: Long,
  val durationMs: Long,
  val updatedAtMs: Long = System.currentTimeMillis()
)

data class ResolvedResumeHint(
  val positionMs: Long = 0L,
  val progressPercent: Float = 0f,
  val fromTraktSync: Boolean = false,
  val updatedAtMs: Long = 0L
)

data class SearchHistoryEntry(
  val query: String,
  val ts: Long,
  val portal: String = "",
  val mediaType: String = ""
)

class TvPreferencesRepository(context: Context) {

  private val prefs: SharedPreferences =
    context.getSharedPreferences("cinema_tv_prefs", Context.MODE_PRIVATE)

  private val diskWriteScope = CoroutineScope(
    SupervisorJob() + Executors.newSingleThreadExecutor().asCoroutineDispatcher()
  )
  private val playbackProgressCache = LinkedHashMap<String, PlaybackProgressRecord>()
  private val remotePortalsMap = java.util.concurrent.ConcurrentHashMap<String, String>()
  @Volatile private var cachedRemoteConfigSerialized: String = ""
  @Volatile private var cachedRemoteConfigVersion: String = "builtin"
  @Volatile private var cachedRemoteConfigUpdatedAt: String = "builtin"
  @Volatile private var cachedRemoteConfigAppliedCount: Int = BUILTIN_REMOTE_PORTAL_COUNT
  @Volatile private var cachedRemoteConfigReceivedCount: Int = BUILTIN_REMOTE_PORTAL_COUNT
  @Volatile private var hasCachedRemoteConfig: Boolean = false

  private val _bookmarksFlow = MutableStateFlow<List<Bookmark>>(emptyList())
  val bookmarksFlow: StateFlow<List<Bookmark>> = _bookmarksFlow.asStateFlow()

  private val _historyFlow = MutableStateFlow<List<HistoryEntry>>(emptyList())
  val historyFlow: StateFlow<List<HistoryEntry>> = _historyFlow.asStateFlow()

  private val _searchHistoryFlow = MutableStateFlow<List<SearchHistoryEntry>>(emptyList())
  val searchHistoryFlow: StateFlow<List<SearchHistoryEntry>> = _searchHistoryFlow.asStateFlow()

  private val _displayModeFlow = MutableStateFlow<AppDisplayMode>(AppDisplayMode.MOBILE)
  val displayModeFlow: StateFlow<AppDisplayMode> = _displayModeFlow.asStateFlow()

  private val _subtitleStyleFlow = MutableStateFlow(SubtitleStyleConfig())
  val subtitleStyleFlow: StateFlow<SubtitleStyleConfig> = _subtitleStyleFlow.asStateFlow()

  private val _preferredQualityFlow = MutableStateFlow(QUALITY_LOWEST)
  val preferredQualityFlow: StateFlow<String> = _preferredQualityFlow.asStateFlow()

  private val _autoPlayNextEpisodeFlow = MutableStateFlow(true)
  val autoPlayNextEpisodeFlow: StateFlow<Boolean> = _autoPlayNextEpisodeFlow.asStateFlow()

  private val _clearSubtitleOnEpisodeChangeFlow = MutableStateFlow(true)
  val clearSubtitleOnEpisodeChangeFlow: StateFlow<Boolean> = _clearSubtitleOnEpisodeChangeFlow.asStateFlow()

  private val _videoResizeModeFlow = MutableStateFlow(RESIZE_MODE_FILL)
  val videoResizeModeFlow: StateFlow<String> = _videoResizeModeFlow.asStateFlow()

  private val _strictIframeSandboxFlow = MutableStateFlow(true)
  val strictIframeSandboxFlow: StateFlow<Boolean> = _strictIframeSandboxFlow.asStateFlow()

  private val _blockedAdsCountFlow = MutableStateFlow(0)
  val blockedAdsCountFlow: StateFlow<Int> = _blockedAdsCountFlow.asStateFlow()

  private val _audioBoostPercentFlow = MutableStateFlow(100)
  val audioBoostPercentFlow: StateFlow<Int> = _audioBoostPercentFlow.asStateFlow()

  private val _lightweightModeFlow = MutableStateFlow(
    android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.N_MR1
  )
  val lightweightModeFlow: StateFlow<Boolean> = _lightweightModeFlow.asStateFlow()

  private val _cloudWorkerEnabledFlow = MutableStateFlow(true)
  val cloudWorkerEnabledFlow: StateFlow<Boolean> = _cloudWorkerEnabledFlow.asStateFlow()

  private val _showBrowserTabFlow = MutableStateFlow(true)
  val showBrowserTabFlow: StateFlow<Boolean> = _showBrowserTabFlow.asStateFlow()

  private val _showTraktTabFlow = MutableStateFlow(true)
  val showTraktTabFlow: StateFlow<Boolean> = _showTraktTabFlow.asStateFlow()

  private val _showMatchesTabFlow = MutableStateFlow(true)
  val showMatchesTabFlow: StateFlow<Boolean> = _showMatchesTabFlow.asStateFlow()

  // Clock & Weather Preferences
  private val _showClockFlow = MutableStateFlow(true)
  val showClockFlow: StateFlow<Boolean> = _showClockFlow.asStateFlow()

  private val _clockUse24HourFlow = MutableStateFlow(false)
  val clockUse24HourFlow: StateFlow<Boolean> = _clockUse24HourFlow.asStateFlow()

  private val _showWeatherFlow = MutableStateFlow(true)
  val showWeatherFlow: StateFlow<Boolean> = _showWeatherFlow.asStateFlow()

  private val _weatherUseFahrenheitFlow = MutableStateFlow(false)
  val weatherUseFahrenheitFlow: StateFlow<Boolean> = _weatherUseFahrenheitFlow.asStateFlow()

  private val _selectedCityIdFlow = MutableStateFlow("cairo")
  val selectedCityIdFlow: StateFlow<String> = _selectedCityIdFlow.asStateFlow()

  // Optional Prayer Times & Surah Al-Kahf Preferences (Master toggle OFF by default)
  private val _prayerTimesEnabledFlow = MutableStateFlow(false)
  val prayerTimesEnabledFlow: StateFlow<Boolean> = _prayerTimesEnabledFlow.asStateFlow()

  private val _prayerAutoPauseEnabledFlow = MutableStateFlow(true)
  val prayerAutoPauseEnabledFlow: StateFlow<Boolean> = _prayerAutoPauseEnabledFlow.asStateFlow()

  private val _prayerPauseMinutesFlow = MutableStateFlow(2)
  val prayerPauseMinutesFlow: StateFlow<Int> = _prayerPauseMinutesFlow.asStateFlow()

  private val _prayerSoundEnabledFlow = MutableStateFlow(true)
  val prayerSoundEnabledFlow: StateFlow<Boolean> = _prayerSoundEnabledFlow.asStateFlow()

  private val _prayerShowCountdownFlow = MutableStateFlow(true)
  val prayerShowCountdownFlow: StateFlow<Boolean> = _prayerShowCountdownFlow.asStateFlow()

  private val _prayerShowKahfShortcutFlow = MutableStateFlow(true)
  val prayerShowKahfShortcutFlow: StateFlow<Boolean> = _prayerShowKahfShortcutFlow.asStateFlow()

  fun setShowClock(enabled: Boolean) {
    _showClockFlow.value = enabled
    prefs.edit().putBoolean(KEY_SHOW_CLOCK, enabled).apply()
  }

  fun setClockUse24Hour(use24: Boolean) {
    _clockUse24HourFlow.value = use24
    prefs.edit().putBoolean(KEY_CLOCK_24H, use24).apply()
  }

  fun setShowWeather(enabled: Boolean) {
    _showWeatherFlow.value = enabled
    prefs.edit().putBoolean(KEY_SHOW_WEATHER, enabled).apply()
  }

  fun setWeatherUseFahrenheit(useF: Boolean) {
    _weatherUseFahrenheitFlow.value = useF
    prefs.edit().putBoolean(KEY_WEATHER_FAHRENHEIT, useF).apply()
  }

  fun setSelectedCityId(cityId: String) {
    val clean = WeatherClient.findCity(cityId).id
    _selectedCityIdFlow.value = clean
    prefs.edit().putString(KEY_SELECTED_CITY_ID, clean).apply()
  }

  fun setPrayerTimesEnabled(enabled: Boolean) {
    _prayerTimesEnabledFlow.value = enabled
    prefs.edit().putBoolean(KEY_PRAYER_MASTER_ENABLED, enabled).apply()
  }

  fun setPrayerAutoPauseEnabled(enabled: Boolean) {
    _prayerAutoPauseEnabledFlow.value = enabled
    prefs.edit().putBoolean(KEY_PRAYER_AUTO_PAUSE, enabled).apply()
  }

  fun setPrayerPauseMinutes(minutes: Int) {
    val clamped = if (minutes in listOf(1, 2, 5)) minutes else 2
    _prayerPauseMinutesFlow.value = clamped
    prefs.edit().putInt(KEY_PRAYER_PAUSE_MINUTES, clamped).apply()
  }

  fun setPrayerSoundEnabled(enabled: Boolean) {
    _prayerSoundEnabledFlow.value = enabled
    prefs.edit().putBoolean(KEY_PRAYER_SOUND_ENABLED, enabled).apply()
  }

  fun setPrayerShowCountdown(enabled: Boolean) {
    _prayerShowCountdownFlow.value = enabled
    prefs.edit().putBoolean(KEY_PRAYER_SHOW_COUNTDOWN, enabled).apply()
  }

  private val _newsTickerModeFlow = MutableStateFlow(NEWS_MODE_OFF)
  val newsTickerModeFlow: StateFlow<String> = _newsTickerModeFlow.asStateFlow()

  private val _newsTickerDailyDigestEnabledFlow = MutableStateFlow(true)
  val newsTickerDailyDigestEnabledFlow: StateFlow<Boolean> = _newsTickerDailyDigestEnabledFlow.asStateFlow()

  private val _newsTickerSpeedFlow = MutableStateFlow(NEWS_SPEED_MEDIUM)
  val newsTickerSpeedFlow: StateFlow<String> = _newsTickerSpeedFlow.asStateFlow()

  fun setNewsTickerMode(mode: String) {
    val clean = when (mode.uppercase()) {
      NEWS_MODE_HOME_ONLY -> NEWS_MODE_HOME_ONLY
      NEWS_MODE_HOME_AND_PLAYER -> NEWS_MODE_HOME_AND_PLAYER
      else -> NEWS_MODE_OFF
    }
    _newsTickerModeFlow.value = clean
    prefs.edit().putString(KEY_NEWS_TICKER_MODE, clean).apply()
  }

  fun setNewsTickerDailyDigestEnabled(enabled: Boolean) {
    _newsTickerDailyDigestEnabledFlow.value = enabled
    prefs.edit().putBoolean(KEY_NEWS_TICKER_DAILY_DIGEST, enabled).apply()
  }

  fun setNewsTickerSpeed(speed: String) {
    val clean = when (speed.uppercase()) {
      NEWS_SPEED_SLOW -> NEWS_SPEED_SLOW
      NEWS_SPEED_FAST -> NEWS_SPEED_FAST
      else -> NEWS_SPEED_MEDIUM
    }
    _newsTickerSpeedFlow.value = clean
    prefs.edit().putString(KEY_NEWS_TICKER_SPEED, clean).apply()
  }

  fun setPrayerShowKahfShortcut(enabled: Boolean) {
    _prayerShowKahfShortcutFlow.value = enabled
    prefs.edit().putBoolean(KEY_PRAYER_SHOW_KAHF_SHORTCUT, enabled).apply()
  }

  private val _watchedEpisodesFlow = MutableStateFlow<Set<String>>(emptySet())
  val watchedEpisodesFlow: StateFlow<Set<String>> = _watchedEpisodesFlow.asStateFlow()

  private val _upNextFlow = MutableStateFlow<List<UpNextItem>>(emptyList())
  val upNextFlow: StateFlow<List<UpNextItem>> = _upNextFlow.asStateFlow()

  private val _traktUsernameFlow = MutableStateFlow("")
  val traktUsernameFlow: StateFlow<String> = _traktUsernameFlow.asStateFlow()

  private val _traktConnectedFlow = MutableStateFlow(false)
  val traktConnectedFlow: StateFlow<Boolean> = _traktConnectedFlow.asStateFlow()

  private val _traktLastSyncMsFlow = MutableStateFlow(0L)
  val traktLastSyncMsFlow: StateFlow<Long> = _traktLastSyncMsFlow.asStateFlow()

  private val _traktCalendarFlow = MutableStateFlow<List<TraktCalendarItem>>(emptyList())
  val traktCalendarFlow: StateFlow<List<TraktCalendarItem>> = _traktCalendarFlow.asStateFlow()

  private val _traktWatchlistFlow = MutableStateFlow<List<TraktWatchlistItem>>(emptyList())
  val traktWatchlistFlow: StateFlow<List<TraktWatchlistItem>> = _traktWatchlistFlow.asStateFlow()

  private val _traktKeysVersionFlow = MutableStateFlow(0L)
  val traktKeysVersionFlow: StateFlow<Long> = _traktKeysVersionFlow.asStateFlow()

  private val _traktSyncStatsFlow = MutableStateFlow(TraktSyncStats())
  val traktSyncStatsFlow: StateFlow<TraktSyncStats> = _traktSyncStatsFlow.asStateFlow()

  private val _traktExcludedShowsFlow = MutableStateFlow<List<TraktExcludedShow>>(emptyList())
  val traktExcludedShowsFlow: StateFlow<List<TraktExcludedShow>> = _traktExcludedShowsFlow.asStateFlow()

  private val _traktPlaybackProgressFlow = MutableStateFlow<List<TraktPlaybackProgressItem>>(emptyList())
  val traktPlaybackProgressFlow: StateFlow<List<TraktPlaybackProgressItem>> = _traktPlaybackProgressFlow.asStateFlow()

  private val _traktLastSyncErrorFlow = MutableStateFlow<String?>(null)
  val traktLastSyncErrorFlow: StateFlow<String?> = _traktLastSyncErrorFlow.asStateFlow()

  private val _adBlockEnabledFlow = MutableStateFlow(true)
  val adBlockEnabledFlow: StateFlow<Boolean> = _adBlockEnabledFlow.asStateFlow()

  private val _adBlockDomainsFlow = MutableStateFlow(SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS)
  val adBlockDomainsFlow: StateFlow<List<String>> = _adBlockDomainsFlow.asStateFlow()

  private val _sportsSourcesFlow = MutableStateFlow(SportsSourceConfig.DEFAULT_SPORTS_SOURCES)
  val sportsSourcesFlow: StateFlow<List<SportsSourceConfig>> = _sportsSourcesFlow.asStateFlow()

  private val _preferredSportsQualityFlow = MutableStateFlow(480)
  val preferredSportsQualityFlow: StateFlow<Int> = _preferredSportsQualityFlow.asStateFlow()

  private val _preferredSportsCommentatorLangFlow = MutableStateFlow("ar")
  val preferredSportsCommentatorLangFlow: StateFlow<String> = _preferredSportsCommentatorLangFlow.asStateFlow()

  init {
    loadBookmarks()
    loadHistory()
    loadAllPlaybackProgressLocked()
    loadDisplayMode()
    loadSubtitleStyle()
    loadPreferredQuality()
    loadVideoResizeMode()
    _autoPlayNextEpisodeFlow.value = prefs.getBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, true)
    _clearSubtitleOnEpisodeChangeFlow.value = prefs.getBoolean(KEY_CLEAR_SUBTITLE_ON_EPISODE_CHANGE, true)
    _strictIframeSandboxFlow.value = prefs.getBoolean(KEY_STRICT_IFRAME_SANDBOX, true)
    _blockedAdsCountFlow.value = prefs.getInt(KEY_BLOCKED_ADS_COUNT, 0).coerceAtLeast(0)
    _audioBoostPercentFlow.value = prefs.getInt(KEY_AUDIO_BOOST_PERCENT, 100).coerceIn(0, 400)
    val defaultLightweight = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.N_MR1
    _lightweightModeFlow.value = prefs.getBoolean(KEY_LIGHTWEIGHT_MODE, defaultLightweight)
    val cloudWorkerEnabled = prefs.getBoolean(KEY_CLOUD_WORKER_ENABLED, true)
    _cloudWorkerEnabledFlow.value = cloudWorkerEnabled
    CloudScraperClient.isEnabled = cloudWorkerEnabled
    _showBrowserTabFlow.value = prefs.getBoolean(KEY_SHOW_BROWSER_TAB, true)
    _showTraktTabFlow.value = prefs.getBoolean(KEY_SHOW_TRAKT_TAB, true)
    _showMatchesTabFlow.value = prefs.getBoolean(KEY_SHOW_MATCHES_TAB, true)
    _traktUsernameFlow.value = prefs.getString(KEY_TRAKT_USERNAME, "") ?: ""
    _traktConnectedFlow.value = !(prefs.getString(KEY_TRAKT_ACCESS_TOKEN, "") ?: "").isBlank()
    _traktLastSyncMsFlow.value = prefs.getLong(KEY_TRAKT_LAST_SYNC_MS, 0L)
    loadTraktSyncStats()
    loadTraktExcludedShows()
    loadTraktPlaybackProgress()
    loadWatchedEpisodes()
    loadSearchHistory()
    // Throw away any legacy locally stored Next to Watch data on deploy
    if (prefs.contains(LEGACY_KEY_UP_NEXT_JSON)) {
      prefs.edit().remove(LEGACY_KEY_UP_NEXT_JSON).putLong(KEY_TRAKT_LAST_SYNC_MS, 0L).apply()
      _traktLastSyncMsFlow.value = 0L
    }
    loadUpNextQueue()
    loadTraktCalendar()
    loadTraktWatchlist()
    loadCachedRemotePortals()
    loadPortals()
    _adBlockEnabledFlow.value = prefs.getBoolean(KEY_AD_BLOCK, true)
    loadAdBlockDomains()
    loadSportsSources()
    _preferredSportsQualityFlow.value = prefs.getInt(KEY_SPORTS_PREFERRED_QUALITY, 480).coerceIn(144, 2160)
    _preferredSportsCommentatorLangFlow.value = (prefs.getString(KEY_SPORTS_PREFERRED_LANG, "ar") ?: "ar").ifBlank { "ar" }
    _showClockFlow.value = prefs.getBoolean(KEY_SHOW_CLOCK, true)
    _clockUse24HourFlow.value = prefs.getBoolean(KEY_CLOCK_24H, false)
    _showWeatherFlow.value = prefs.getBoolean(KEY_SHOW_WEATHER, true)
    _weatherUseFahrenheitFlow.value = prefs.getBoolean(KEY_WEATHER_FAHRENHEIT, false)
    _selectedCityIdFlow.value = WeatherClient.findCity(prefs.getString(KEY_SELECTED_CITY_ID, "cairo")).id
    _prayerTimesEnabledFlow.value = prefs.getBoolean(KEY_PRAYER_MASTER_ENABLED, false)
    _prayerAutoPauseEnabledFlow.value = prefs.getBoolean(KEY_PRAYER_AUTO_PAUSE, true)
    _prayerPauseMinutesFlow.value = prefs.getInt(KEY_PRAYER_PAUSE_MINUTES, 2).let { if (it in listOf(1, 2, 5)) it else 2 }
    _prayerSoundEnabledFlow.value = prefs.getBoolean(KEY_PRAYER_SOUND_ENABLED, true)
    _prayerShowCountdownFlow.value = prefs.getBoolean(KEY_PRAYER_SHOW_COUNTDOWN, true)
    _prayerShowKahfShortcutFlow.value = prefs.getBoolean(KEY_PRAYER_SHOW_KAHF_SHORTCUT, true)
    _newsTickerModeFlow.value = when (prefs.getString(KEY_NEWS_TICKER_MODE, NEWS_MODE_OFF)?.uppercase()) {
      NEWS_MODE_HOME_ONLY -> NEWS_MODE_HOME_ONLY
      NEWS_MODE_HOME_AND_PLAYER -> NEWS_MODE_HOME_AND_PLAYER
      else -> NEWS_MODE_OFF
    }
    _newsTickerDailyDigestEnabledFlow.value = prefs.getBoolean(KEY_NEWS_TICKER_DAILY_DIGEST, true)
    _newsTickerSpeedFlow.value = when (prefs.getString(KEY_NEWS_TICKER_SPEED, NEWS_SPEED_MEDIUM)?.uppercase()) {
      NEWS_SPEED_SLOW -> NEWS_SPEED_SLOW
      NEWS_SPEED_FAST -> NEWS_SPEED_FAST
      else -> NEWS_SPEED_MEDIUM
    }
    AppDiagnosticsLogger.log(
      "Prefs",
      "Loaded prefs: quality=${_preferredQualityFlow.value}, resize=${_videoResizeModeFlow.value}, audioBoost=${_audioBoostPercentFlow.value}%, subSize=${_subtitleStyleFlow.value.fontSizeSp.toInt()}sp, sportsSources=${_sportsSourcesFlow.value.size}"
    )
  }

  data class RemoteConfigApplyOutcome(
    val version: String,
    val source: String,
    val updatedAt: String,
    val appliedCount: Int,
    val receivedCount: Int
  )

  private data class ValidatedPortalEntry(
    val portalId: String,
    val httpsUrl: String,
    val searchOverride: String
  )

  fun getCachedRemotePortals(): Map<String, String> = remotePortalsMap.toMap()

  fun getCurrentRemoteConfigStatus(): RemoteConfigApplyOutcome {
    return if (hasCachedRemoteConfig) {
      RemoteConfigApplyOutcome(
        version = cachedRemoteConfigVersion,
        source = "cache",
        updatedAt = cachedRemoteConfigUpdatedAt,
        appliedCount = cachedRemoteConfigAppliedCount,
        receivedCount = cachedRemoteConfigReceivedCount
      )
    } else {
      RemoteConfigApplyOutcome(
        version = "builtin",
        source = "builtin",
        updatedAt = "builtin",
        appliedCount = BUILTIN_REMOTE_PORTAL_COUNT,
        receivedCount = BUILTIN_REMOTE_PORTAL_COUNT
      )
    }
  }

  private fun extractValidatedPortalEntries(portalsObj: JSONObject): Pair<List<ValidatedPortalEntry>, Int> {
    val entries = mutableListOf<ValidatedPortalEntry>()
    val receivedCount = portalsObj.length()
    val sortedKeys = portalsObj.keys().asSequence().toList().sorted()
    for (rawKey in sortedKeys) {
      val key = rawKey.trim()
      if (key.isBlank()) continue
      val portal = StreamingPortal.fromIdOrNull(key) ?: continue
      val rawVal = portalsObj.opt(rawKey)
      var rawUrl = ""
      var searchUrlOverride = ""
      when (rawVal) {
        is String -> rawUrl = rawVal.trim()
        is JSONObject -> {
          rawUrl = rawVal.optString("homeUrl", "").trim()
            .ifBlank { rawVal.optString("baseUrl", "").trim() }
            .ifBlank { rawVal.optString("url", "").trim() }
            .ifBlank { rawVal.optString("domain", "").trim() }
          searchUrlOverride = rawVal.optString("searchBaseUrl", "").trim()
            .ifBlank { rawVal.optString("searchUrl", "").trim() }
        }
      }
      if (!rawUrl.startsWith("https://", ignoreCase = true)) continue
      val canonicalUrl = "https://" + rawUrl.substring("https://".length).trimEnd('/')
      val uri = try { java.net.URI(canonicalUrl) } catch (_: Exception) { null } ?: continue
      val host = uri.host?.trim().orEmpty()
      if (host.isBlank() || !uri.scheme.equals("https", ignoreCase = true)) continue

      val cleanSearchOverride = if (searchUrlOverride.startsWith("https://", ignoreCase = true)) {
        "https://" + searchUrlOverride.substring("https://".length).trimEnd('/')
      } else {
        ""
      }
      entries.add(
        ValidatedPortalEntry(
          portalId = portal.id,
          httpsUrl = canonicalUrl,
          searchOverride = cleanSearchOverride
        )
      )
    }
    return entries to receivedCount
  }

  private fun applyValidatedPortalEntries(entries: List<ValidatedPortalEntry>): Int {
    var applied = 0
    for (entry in entries) {
      if (StreamingPortal.applyRemotePortalUrl(entry.portalId, entry.httpsUrl, entry.searchOverride)) {
        remotePortalsMap[entry.portalId] = entry.httpsUrl
        applied++
      }
    }
    return applied
  }

  private fun serializeRemoteConfigPayload(
    version: String,
    updatedAt: String,
    entries: List<ValidatedPortalEntry>,
    receivedCount: Int
  ): String {
    val portalsJson = JSONObject()
    for (entry in entries.sortedBy { it.portalId }) {
      if (entry.searchOverride.isNotBlank()) {
        portalsJson.put(
          entry.portalId,
          JSONObject().apply {
            put("url", entry.httpsUrl)
            put("searchUrl", entry.searchOverride)
          }
        )
      } else {
        portalsJson.put(entry.portalId, entry.httpsUrl)
      }
    }
    return JSONObject().apply {
      put("version", version)
      put("updatedAt", updatedAt)
      put("receivedCount", receivedCount)
      put("portals", portalsJson)
    }.toString()
  }

  fun loadCachedRemotePortals() {
    val rawJson = prefs.getString(KEY_REMOTE_PORTALS_JSON, null).orEmpty().trim()
    if (rawJson.isBlank()) {
      hasCachedRemoteConfig = false
      cachedRemoteConfigSerialized = ""
      cachedRemoteConfigVersion = "builtin"
      cachedRemoteConfigUpdatedAt = "builtin"
      cachedRemoteConfigAppliedCount = BUILTIN_REMOTE_PORTAL_COUNT
      cachedRemoteConfigReceivedCount = BUILTIN_REMOTE_PORTAL_COUNT
      AppDiagnosticsLogger.updateRemoteConfigStatus("builtin", "builtin", "builtin")
      return
    }
    try {
      val obj = JSONObject(rawJson)
      val nestedPortals = obj.opt("portals") as? JSONObject
      val portalsObj = nestedPortals ?: obj
      val version = if (nestedPortals != null) obj.optString("version", "").trim() else ""
      val updatedAt = if (nestedPortals != null) obj.optString("updatedAt", "").trim() else ""
      val storedReceivedCount = if (nestedPortals != null && obj.has("receivedCount")) {
        obj.optInt("receivedCount", portalsObj.length())
      } else {
        portalsObj.length()
      }

      val (entries, parsedReceived) = extractValidatedPortalEntries(portalsObj)
      val applied = applyValidatedPortalEntries(entries)
      if (applied > 0) {
        val effectiveReceived = storedReceivedCount.coerceAtLeast(parsedReceived)
        hasCachedRemoteConfig = true
        cachedRemoteConfigVersion = version.ifBlank { "unknown" }
        cachedRemoteConfigUpdatedAt = updatedAt.ifBlank { "unknown" }
        cachedRemoteConfigAppliedCount = applied
        cachedRemoteConfigReceivedCount = effectiveReceived
        cachedRemoteConfigSerialized = if (nestedPortals != null) {
          serializeRemoteConfigPayload(version, updatedAt, entries, effectiveReceived)
        } else {
          ""
        }
        AppDiagnosticsLogger.updateRemoteConfigStatus(
          version = cachedRemoteConfigVersion,
          source = "cache",
          updatedAt = cachedRemoteConfigUpdatedAt
        )
      } else {
        hasCachedRemoteConfig = false
        cachedRemoteConfigSerialized = ""
        AppDiagnosticsLogger.updateRemoteConfigStatus("builtin", "builtin", "builtin")
      }
    } catch (_: Exception) {
      hasCachedRemoteConfig = false
      cachedRemoteConfigSerialized = ""
      AppDiagnosticsLogger.updateRemoteConfigStatus("builtin", "builtin", "builtin")
    }
  }

  fun applyRemoteConfigIfChanged(
    version: String,
    updatedAt: String,
    portalsObj: JSONObject
  ): RemoteConfigApplyOutcome {
    val cleanVersion = version.trim()
    val cleanUpdatedAt = updatedAt.trim()
    val (entries, receivedCount) = extractValidatedPortalEntries(portalsObj)
    if (entries.isEmpty()) {
      val fallback = getCurrentRemoteConfigStatus()
      AppDiagnosticsLogger.updateRemoteConfigStatus(
        version = fallback.version,
        source = fallback.source,
        updatedAt = fallback.updatedAt
      )
      return fallback
    }

    val serializedPayload = serializeRemoteConfigPayload(
      version = cleanVersion,
      updatedAt = cleanUpdatedAt,
      entries = entries,
      receivedCount = receivedCount
    )

    if (hasCachedRemoteConfig && cachedRemoteConfigSerialized == serializedPayload) {
      val cachedStatus = getCurrentRemoteConfigStatus()
      AppDiagnosticsLogger.updateRemoteConfigStatus(
        version = cachedStatus.version,
        source = "cache",
        updatedAt = cachedStatus.updatedAt
      )
      return cachedStatus
    }

    val applied = applyValidatedPortalEntries(entries)
    if (applied <= 0) {
      val fallback = getCurrentRemoteConfigStatus()
      AppDiagnosticsLogger.updateRemoteConfigStatus(
        version = fallback.version,
        source = fallback.source,
        updatedAt = fallback.updatedAt
      )
      return fallback
    }

    try {
      prefs.edit().putString(KEY_REMOTE_PORTALS_JSON, serializedPayload).apply()
    } catch (_: Exception) {}
    loadPortals()

    val displayVersion = cleanVersion.ifBlank { "unknown" }
    val displayUpdatedAt = cleanUpdatedAt.ifBlank { "unknown" }
    hasCachedRemoteConfig = true
    cachedRemoteConfigSerialized = serializedPayload
    cachedRemoteConfigVersion = displayVersion
    cachedRemoteConfigUpdatedAt = displayUpdatedAt
    cachedRemoteConfigAppliedCount = applied
    cachedRemoteConfigReceivedCount = receivedCount

    AppDiagnosticsLogger.updateRemoteConfigStatus(
      version = displayVersion,
      source = "remote",
      updatedAt = displayUpdatedAt
    )
    return RemoteConfigApplyOutcome(
      version = displayVersion,
      source = "remote",
      updatedAt = displayUpdatedAt,
      appliedCount = applied,
      receivedCount = receivedCount
    )
  }

  fun loadPortals() {
    for (portal in StreamingPortal.values()) {
      val prefix = "portal_${portal.id}"
      portal.displayNameArabic = prefs.getString("${prefix}_name_ar", portal.displayNameArabic) ?: portal.displayNameArabic
      portal.displayNameEnglish = prefs.getString("${prefix}_name_en", portal.displayNameEnglish) ?: portal.displayNameEnglish
      if (prefs.contains("${prefix}_home_url")) {
        portal.homeUrl = prefs.getString("${prefix}_home_url", portal.homeUrl) ?: portal.homeUrl
      }
      if (prefs.contains("${prefix}_search_url")) {
        portal.searchBaseUrl = prefs.getString("${prefix}_search_url", portal.searchBaseUrl) ?: portal.searchBaseUrl
      }
      portal.isEnabled = prefs.getBoolean("${prefix}_enabled", portal.isEnabled)
    }
  }

  fun savePortal(
    portal: StreamingPortal,
    nameAr: String,
    nameEn: String,
    homeUrl: String,
    searchUrl: String,
    enabled: Boolean
  ) {
    val prefix = "portal_${portal.id}"
    prefs.edit()
      .putString("${prefix}_name_ar", nameAr)
      .putString("${prefix}_name_en", nameEn)
      .putString("${prefix}_home_url", homeUrl)
      .putString("${prefix}_search_url", searchUrl)
      .putBoolean("${prefix}_enabled", enabled)
      .apply()

    // Reload the updated portals in-memory immediately
    loadPortals()
  }

  private fun loadDisplayMode() {
    val modeStr = prefs.getString(KEY_DISPLAY_MODE, null)
    if (modeStr != null) {
      try {
        _displayModeFlow.value = AppDisplayMode.valueOf(modeStr)
      } catch (_: Exception) {
        _displayModeFlow.value = AppDisplayMode.MOBILE
      }
    } else {
      _displayModeFlow.value = AppDisplayMode.MOBILE
    }
  }

  fun getDisplayMode(): AppDisplayMode = _displayModeFlow.value

  fun setDisplayMode(mode: AppDisplayMode) {
    _displayModeFlow.value = mode
    prefs.edit()
      .putString(KEY_DISPLAY_MODE, mode.name)
      .putBoolean(KEY_HAS_SELECTED_MODE, true)
      .apply()
  }

  fun hasSelectedDisplayMode(): Boolean {
    return prefs.getBoolean(KEY_HAS_SELECTED_MODE, false)
  }

  fun isBrowserTabVisible(): Boolean = _showBrowserTabFlow.value

  fun setBrowserTabVisible(visible: Boolean) {
    _showBrowserTabFlow.value = visible
    prefs.edit().putBoolean(KEY_SHOW_BROWSER_TAB, visible).apply()
  }

  fun isTraktTabVisible(): Boolean = _showTraktTabFlow.value

  fun setTraktTabVisible(visible: Boolean) {
    _showTraktTabFlow.value = visible
    prefs.edit().putBoolean(KEY_SHOW_TRAKT_TAB, visible).apply()
  }

  fun isMatchesTabVisible(): Boolean = _showMatchesTabFlow.value

  fun setMatchesTabVisible(visible: Boolean) {
    _showMatchesTabFlow.value = visible
    prefs.edit().putBoolean(KEY_SHOW_MATCHES_TAB, visible).apply()
  }

  private fun loadPreferredQuality() {
    val raw = prefs.getString(KEY_PREFERRED_VIDEO_QUALITY, QUALITY_LOWEST)
    _preferredQualityFlow.value = normalizeQualityId(raw)
  }

  fun getPreferredQuality(): String = _preferredQualityFlow.value

  fun setPreferredQuality(qualityId: String, isExplicitUserPick: Boolean = false) {
    val normalized = normalizeQualityId(qualityId)
    if (!Bug407Helpers.shouldAllowQualityWrite(_preferredQualityFlow.value, normalized, isExplicitUserPick)) {
      return
    }
    _preferredQualityFlow.value = normalized
    prefs.edit()
      .putString(KEY_PREFERRED_VIDEO_QUALITY, normalized)
      .apply()
    AppDiagnosticsLogger.log("Prefs", "Saved preferred video quality: $normalized")
  }

  private fun loadSubtitleStyle() {
    val textColor = prefs.getLong(KEY_SUB_TEXT_COLOR, 0xFFFFD700L)
    val bgColor = prefs.getLong(KEY_SUB_BG_COLOR, 0xBF000000L)
    val fontSize = prefs.getFloat(KEY_SUB_FONT_SIZE, 20f).coerceIn(12f, 60f)
    val bottomOffset = prefs.getInt(KEY_SUB_BOTTOM_OFFSET, 28).coerceIn(8, 140)
    val edgeStyle = SubtitleEdgeStyle.fromId(prefs.getString(KEY_SUB_EDGE_STYLE, SubtitleEdgeStyle.DROP_SHADOW.id))
    val syncOffset = prefs.getLong(KEY_SUB_SYNC_OFFSET, 0L)
    _subtitleStyleFlow.value = SubtitleStyleConfig(
      textColorArgb = textColor,
      backgroundColorArgb = bgColor,
      fontSizeSp = fontSize,
      bottomOffsetDp = bottomOffset,
      edgeStyle = edgeStyle,
      syncOffsetMs = syncOffset
    )
  }

  fun getSubtitleStyle(): SubtitleStyleConfig = _subtitleStyleFlow.value

  fun setSubtitleStyle(style: SubtitleStyleConfig) {
    val clampedStyle = style.copy(
      fontSizeSp = style.fontSizeSp.coerceIn(12f, 60f),
      bottomOffsetDp = style.bottomOffsetDp.coerceIn(8, 140)
    )
    _subtitleStyleFlow.value = clampedStyle
    prefs.edit()
      .putLong(KEY_SUB_TEXT_COLOR, clampedStyle.textColorArgb)
      .putLong(KEY_SUB_BG_COLOR, clampedStyle.backgroundColorArgb)
      .putFloat(KEY_SUB_FONT_SIZE, clampedStyle.fontSizeSp)
      .putInt(KEY_SUB_BOTTOM_OFFSET, clampedStyle.bottomOffsetDp)
      .putString(KEY_SUB_EDGE_STYLE, clampedStyle.edgeStyle.id)
      .putLong(KEY_SUB_SYNC_OFFSET, clampedStyle.syncOffsetMs)
      .apply()
  }

  fun isAutoPlayNextEpisodeEnabled(): Boolean = _autoPlayNextEpisodeFlow.value

  fun setAutoPlayNextEpisodeEnabled(enabled: Boolean) {
    _autoPlayNextEpisodeFlow.value = enabled
    prefs.edit().putBoolean(KEY_AUTO_PLAY_NEXT_EPISODE, enabled).apply()
  }

  fun isClearSubtitleOnEpisodeChangeEnabled(): Boolean = _clearSubtitleOnEpisodeChangeFlow.value

  fun setClearSubtitleOnEpisodeChangeEnabled(enabled: Boolean) {
    _clearSubtitleOnEpisodeChangeFlow.value = enabled
    prefs.edit().putBoolean(KEY_CLEAR_SUBTITLE_ON_EPISODE_CHANGE, enabled).apply()
    AppDiagnosticsLogger.log("Prefs", "Saved clearSubtitleOnEpisodeChange=$enabled")
  }

  private fun loadVideoResizeMode() {
    val raw = prefs.getString(KEY_VIDEO_RESIZE_MODE, RESIZE_MODE_FILL)
    _videoResizeModeFlow.value = normalizeVideoResizeMode(raw)
  }

  fun getVideoResizeMode(): String = _videoResizeModeFlow.value

  fun setVideoResizeMode(mode: String) {
    val normalized = normalizeVideoResizeMode(mode)
    _videoResizeModeFlow.value = normalized
    prefs.edit()
      .putString(KEY_VIDEO_RESIZE_MODE, normalized)
      .apply()
    AppDiagnosticsLogger.log("Prefs", "Saved preferred video resize mode: $normalized")
  }

  // =========================================================================
  // CROSS-SOURCE RESUME PLAYBACK PROGRESS (Independent of Portal / Server URL)
  // =========================================================================

  private fun loadAllPlaybackProgressLocked(): MutableMap<String, PlaybackProgressRecord> {
    if (playbackProgressCache.isNotEmpty()) {
      return playbackProgressCache
    }
    val raw = prefs.getString(KEY_PLAYBACK_PROGRESS_JSON, null) ?: return playbackProgressCache
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val key = obj.optString("contentKey", "")
        if (key.isNotBlank()) {
          playbackProgressCache[key] = PlaybackProgressRecord(
            contentKey = key,
            displayTitle = obj.optString("displayTitle", ""),
            positionMs = obj.optLong("positionMs", 0L),
            durationMs = obj.optLong("durationMs", 0L),
            updatedAtMs = obj.optLong("updatedAtMs", 0L)
          )
        }
      }
    } catch (_: Exception) {}
    return playbackProgressCache
  }

  private fun persistPlaybackProgressLocked(map: Map<String, PlaybackProgressRecord>) {
    val snapshot = map.values
      .sortedByDescending { it.updatedAtMs }
      .take(120)
    diskWriteScope.launch {
      val arr = JSONArray()
      for (rec in snapshot) {
        arr.put(
          JSONObject().apply {
            put("contentKey", rec.contentKey)
            put("displayTitle", rec.displayTitle)
            put("positionMs", rec.positionMs)
            put("durationMs", rec.durationMs)
            put("updatedAtMs", rec.updatedAtMs)
          }
        )
      }
      prefs.edit().putString(KEY_PLAYBACK_PROGRESS_JSON, arr.toString()).apply()
    }
  }

  @Volatile
  private var lastProgressPersistWallMs: Long = 0L

  @Volatile
  private var lastProgressPersistPosMs: Long = -1L

  @Volatile
  private var lastProgressPersistKey: String = ""

  @Synchronized
  fun savePlaybackProgress(
    contentKey: String,
    displayTitle: String,
    positionMs: Long,
    durationMs: Long,
    forceImmediate: Boolean = false
  ) {
    if (contentKey.isBlank()) return
    val map = loadAllPlaybackProgressLocked()

    // If >= 95% watched, mark as completed and clear the saved resume position
    if (durationMs > 0L && positionMs >= (durationMs * 0.95).toLong()) {
      if (map.remove(contentKey) != null) {
        persistPlaybackProgressLocked(map)
      }
      updateHistoryProgressForContentKeyLocked(contentKey, 0L, durationMs, reason = "completed_95pct")
      lastProgressPersistWallMs = System.currentTimeMillis()
      lastProgressPersistPosMs = positionMs
      lastProgressPersistKey = contentKey
      return
    }

    // Only persist meaningful resume positions (> 15 seconds)
    if (positionMs <= 15_000L) return

    val nowWall = System.currentTimeMillis()
    val sameKey = contentKey == lastProgressPersistKey
    val elapsedOk = (nowWall - lastProgressPersistWallMs) >= 15_000L
    val deltaOk = lastProgressPersistPosMs < 0L || kotlin.math.abs(positionMs - lastProgressPersistPosMs) > 10_000L
    if (!forceImmediate && sameKey && !elapsedOk && !deltaOk) {
      return
    }

    lastProgressPersistWallMs = nowWall
    lastProgressPersistPosMs = positionMs
    lastProgressPersistKey = contentKey

    val cleanDisplayTitle = sanitizeRealMediaTitle(rawTitle = displayTitle).ifBlank { displayTitle }
    map[contentKey] = PlaybackProgressRecord(
      contentKey = contentKey,
      displayTitle = cleanDisplayTitle,
      positionMs = positionMs,
      durationMs = durationMs.coerceAtLeast(0L),
      updatedAtMs = nowWall
    )
    persistPlaybackProgressLocked(map)
    updateHistoryProgressForContentKeyLocked(
      contentKey = contentKey,
      positionMs = positionMs,
      durationMs = durationMs.coerceAtLeast(0L),
      reason = if (forceImmediate) "force_immediate" else "progress_tick"
    )
  }

  private fun updateHistoryProgressForContentKeyLocked(
    contentKey: String,
    positionMs: Long,
    durationMs: Long,
    reason: String = "progress_tick"
  ) {
    val current = _historyFlow.value
    if (current.isEmpty()) return
    var modified = false
    val updated = current.map { entry ->
      val entryIsSeries = entry.isSeries || entry.seasonNumber > 0 || entry.episodeNumber > 0
      val entryContentKey = buildNormalizedContentKey(
        rawTitle = entry.title,
        seasonNumber = if (entryIsSeries) entry.seasonNumber.coerceAtLeast(1) else null,
        episodeNumber = if (entryIsSeries) entry.episodeNumber.coerceAtLeast(1) else null,
        isSeries = entryIsSeries
      )
      if (entryContentKey.isNotBlank() && entryContentKey == contentKey) {
        modified = true
        val cleanEntryTitle = sanitizeRealMediaTitle(rawTitle = entry.title, watchUrl = entry.url).ifBlank { entry.title }
        AppDiagnosticsLogger.log(
          "CONTINUE_WRITE",
          "[CONTINUE_WRITE] action=update source=player title='$cleanEntryTitle' s=${entry.seasonNumber} e=${entry.episodeNumber} pos=${positionMs.coerceAtLeast(0L)} dur=$durationMs reason=$reason"
        )
        entry.copy(
          title = cleanEntryTitle,
          positionMs = positionMs.coerceAtLeast(0L),
          durationMs = if (durationMs > 0L) durationMs else entry.durationMs
        )
      } else {
        entry
      }
    }
    if (modified) {
      saveHistory(updated)
    }
  }

  @Synchronized
  fun getPlaybackProgress(contentKey: String): PlaybackProgressRecord? {
    if (contentKey.isBlank()) return null
    val record = loadAllPlaybackProgressLocked()[contentKey] ?: return null
    if (record.positionMs <= 15_000L) return null
    if (record.durationMs > 0L && record.positionMs >= (record.durationMs * 0.95).toLong()) return null
    return record
  }

  /**
   * Resolves the freshest cross-device resume position by comparing local saved position against
   * Trakt's synced `/sync/playback` progress for the same normalized content key.
   */
  @Synchronized
  fun getBestResumeHint(contentKey: String): ResolvedResumeHint {
    if (contentKey.isBlank()) return ResolvedResumeHint()
    val local = getPlaybackProgress(contentKey)
    val trakt = _traktPlaybackProgressFlow.value.firstOrNull { it.contentKey == contentKey }
    return selectBestResumeHint(local, trakt)
  }

  @Synchronized
  fun clearPlaybackProgress(contentKey: String) {
    if (contentKey.isBlank()) return
    val map = loadAllPlaybackProgressLocked()
    if (map.remove(contentKey) != null) {
      persistPlaybackProgressLocked(map)
    }
    val remainingTrakt = _traktPlaybackProgressFlow.value.filterNot { it.contentKey == contentKey }
    if (remainingTrakt.size != _traktPlaybackProgressFlow.value.size) {
      persistTraktPlaybackProgressLocked(remainingTrakt)
    }
  }

  fun getActivePortal(): StreamingPortal {
    val portalId = prefs.getString(KEY_ACTIVE_PORTAL, StreamingPortal.TOP_CINEMA.id)
    return StreamingPortal.fromId(portalId ?: StreamingPortal.TOP_CINEMA.id)
  }

  fun setActivePortal(portal: StreamingPortal) {
    prefs.edit().putString(KEY_ACTIVE_PORTAL, portal.id).apply()
  }

  fun getControlMode(): ControlMode {
    val mode = prefs.getString(KEY_CONTROL_MODE, ControlMode.DPAD_NAV.name)
    return try {
      ControlMode.valueOf(mode ?: ControlMode.DPAD_NAV.name)
    } catch (_: Exception) {
      ControlMode.DPAD_NAV
    }
  }

  fun setControlMode(mode: ControlMode) {
    prefs.edit().putString(KEY_CONTROL_MODE, mode.name).apply()
  }

  fun isAdBlockEnabled(): Boolean {
    return _adBlockEnabledFlow.value
  }

  fun setAdBlockEnabled(enabled: Boolean) {
    _adBlockEnabledFlow.value = enabled
    prefs.edit().putBoolean(KEY_AD_BLOCK, enabled).apply()
  }

  private fun loadAdBlockDomains() {
    val raw = prefs.getString(KEY_AD_BLOCK_DOMAINS_JSON, null)
    if (raw.isNullOrBlank()) {
      _adBlockDomainsFlow.value = SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS
      return
    }
    try {
      val arr = JSONArray(raw)
      val list = mutableListOf<String>()
      for (i in 0 until arr.length()) {
        val d = SportsAdBlockPolicy.normalizeDomainEntry(arr.optString(i, ""))
        if (d.isNotBlank() && !list.contains(d)) list.add(d)
      }
      _adBlockDomainsFlow.value = if (list.isEmpty()) SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS else list
    } catch (_: Exception) {
      _adBlockDomainsFlow.value = SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS
    }
  }

  private fun persistAdBlockDomains(domains: List<String>) {
    _adBlockDomainsFlow.value = domains
    val arr = JSONArray()
    domains.forEach { arr.put(it) }
    prefs.edit().putString(KEY_AD_BLOCK_DOMAINS_JSON, arr.toString()).apply()
  }

  fun getAdBlockDomains(): List<String> = _adBlockDomainsFlow.value

  @Synchronized
  fun addAdBlockDomain(rawDomain: String): Boolean {
    val clean = SportsAdBlockPolicy.normalizeDomainEntry(rawDomain)
    if (clean.isBlank()) return false
    val current = _adBlockDomainsFlow.value.toMutableList()
    if (current.any { it.equals(clean, ignoreCase = true) }) return false
    current.add(0, clean)
    persistAdBlockDomains(current)
    return true
  }

  @Synchronized
  fun removeAdBlockDomain(domain: String) {
    val updated = _adBlockDomainsFlow.value.filterNot { it.equals(domain, ignoreCase = true) }
    persistAdBlockDomains(updated)
  }

  @Synchronized
  fun resetAdBlockDomains() {
    prefs.edit().remove(KEY_AD_BLOCK_DOMAINS_JSON).apply()
    _adBlockDomainsFlow.value = SportsAdBlockPolicy.DEFAULT_AD_BLOCK_DOMAINS
  }

  // =========================================================================
  // SPORTS-ONLY SOURCES & MATCH STREAM PREFERENCES (Isolated from Movies/Series)
  // =========================================================================

  private fun loadSportsSources() {
    val raw = prefs.getString(KEY_SPORTS_SOURCES_JSON, null)
    val savedSchema = prefs.getInt(KEY_SPORTS_SOURCES_SCHEMA_VERSION, 1)
    if (raw.isNullOrBlank()) {
      _sportsSourcesFlow.value = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
      prefs.edit().putInt(KEY_SPORTS_SOURCES_SCHEMA_VERSION, SPORTS_SOURCES_SCHEMA_VERSION).apply()
      return
    }
    try {
      val arr = JSONArray(raw)
      val loaded = mutableListOf<SportsSourceConfig>()
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val name = obj.optString("name", "").trim()
        val baseUrl = normalizeSportsBaseUrl(obj.optString("baseUrl", ""))
        if (name.isBlank() || baseUrl.isBlank()) continue
        val id = obj.optString("id", "sports_${UUID.randomUUID().toString().take(8)}")
        val adapterId = obj.optString("adapterType", "")
        val adapter = if (adapterId.isNotBlank()) {
          SportsAdapterType.fromId(adapterId)
        } else {
          SportsAdapterType.inferFromUrl(baseUrl)
        }
        val roleRaw = obj.optString("sourceRole", "")
        val role = if (roleRaw.isNotBlank()) {
          SportsSourceRole.fromId(roleRaw)
        } else {
          adapter.defaultRole
        }
        val experimental = if (obj.has("isExperimental")) {
          obj.optBoolean("isExperimental", adapter == SportsAdapterType.YACINE)
        } else {
          adapter == SportsAdapterType.YACINE
        }
        loaded.add(
          SportsSourceConfig(
            id = id,
            name = name,
            baseUrl = baseUrl,
            enabled = obj.optBoolean("enabled", true),
            adapterType = adapter,
            sourceRole = role,
            isExperimental = experimental,
            sourceType = SourceType.SPORTS
          )
        )
      }
      if (loaded.isEmpty()) {
        _sportsSourcesFlow.value = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
        return
      }
      // Migration to schema v3: enable official SCORES sources (Yallakora, FilGoal, ESPN, Goal),
      // disable noisy legacy Prof Match, and append all new default STREAMS sources (LivesTV HD, Yacinews, Yacine TV Pro, KooraLive)
      if (savedSchema < SPORTS_SOURCES_SCHEMA_VERSION) {
        val migrated = loaded.map { src ->
          val inferred = SportsAdapterType.inferFromUrl(src.baseUrl)
          when (inferred) {
            SportsAdapterType.PROF_MATCH -> src.copy(
              adapterType = inferred,
              sourceRole = SportsSourceRole.SCORES,
              enabled = false
            )
            SportsAdapterType.GOAL,
            SportsAdapterType.YALLAKORA,
            SportsAdapterType.FILGOAL,
            SportsAdapterType.ESPN -> src.copy(
              adapterType = inferred,
              sourceRole = SportsSourceRole.SCORES,
              enabled = true
            )
            SportsAdapterType.YACINE -> src.copy(
              adapterType = inferred,
              sourceRole = SportsSourceRole.STREAMS,
              enabled = true
            )
            else -> src.copy(adapterType = inferred)
          }
        }.toMutableList()
        for (def in SportsSourceConfig.DEFAULT_SPORTS_SOURCES) {
          val exists = migrated.any {
            it.id == def.id ||
              SportsAdBlockPolicy.extractHost(it.baseUrl).equals(SportsAdBlockPolicy.extractHost(def.baseUrl), ignoreCase = true)
          }
          if (!exists) {
            migrated.add(def)
          }
        }
        persistSportsSources(migrated)
        prefs.edit().putInt(KEY_SPORTS_SOURCES_SCHEMA_VERSION, SPORTS_SOURCES_SCHEMA_VERSION).apply()
      } else {
        _sportsSourcesFlow.value = loaded
      }
    } catch (_: Exception) {
      _sportsSourcesFlow.value = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
    }
  }

  private fun persistSportsSources(list: List<SportsSourceConfig>) {
    _sportsSourcesFlow.value = list
    val arr = JSONArray()
    for (src in list) {
      arr.put(
        JSONObject().apply {
          put("id", src.id)
          put("name", src.name)
          put("baseUrl", src.baseUrl)
          put("enabled", src.enabled)
          put("adapterType", src.adapterType.id)
          put("sourceRole", src.sourceRole.id)
          put("isExperimental", src.isExperimental)
          put("sourceType", SourceType.SPORTS.name)
        }
      )
    }
    prefs.edit()
      .putString(KEY_SPORTS_SOURCES_JSON, arr.toString())
      .putInt(KEY_SPORTS_SOURCES_SCHEMA_VERSION, SPORTS_SOURCES_SCHEMA_VERSION)
      .commit()
  }

  fun getSportsSources(): List<SportsSourceConfig> = _sportsSourcesFlow.value

  @Synchronized
  fun addSportsSource(
    name: String,
    rawBaseUrl: String,
    sourceRole: SportsSourceRole = SportsSourceRole.STREAMS
  ): SportsSourceConfig? {
    val cleanName = name.trim()
    val cleanUrl = normalizeSportsBaseUrl(rawBaseUrl)
    if (cleanName.isBlank() || cleanUrl.isBlank()) return null
    val inferredAdapter = SportsAdapterType.inferFromUrl(cleanUrl)
    val entry = SportsSourceConfig(
      id = "sports_${UUID.randomUUID().toString().take(8)}",
      name = cleanName,
      baseUrl = cleanUrl,
      enabled = true,
      adapterType = inferredAdapter,
      sourceRole = sourceRole,
      isExperimental = inferredAdapter == SportsAdapterType.YACINE,
      sourceType = SourceType.SPORTS
    )
    persistSportsSources(_sportsSourcesFlow.value + entry)
    return entry
  }

  @Synchronized
  fun updateSportsSource(
    id: String,
    name: String,
    rawBaseUrl: String,
    enabled: Boolean,
    sourceRole: SportsSourceRole? = null
  ): Boolean {
    val cleanName = name.trim()
    val cleanUrl = normalizeSportsBaseUrl(rawBaseUrl)
    if (cleanName.isBlank() || cleanUrl.isBlank()) return false
    val inferredAdapter = SportsAdapterType.inferFromUrl(cleanUrl)
    val updated = _sportsSourcesFlow.value.map { existing ->
      if (existing.id == id) {
        existing.copy(
          name = cleanName,
          baseUrl = cleanUrl,
          enabled = enabled,
          adapterType = inferredAdapter,
          sourceRole = sourceRole ?: existing.sourceRole,
          isExperimental = existing.isExperimental || inferredAdapter == SportsAdapterType.YACINE,
          sourceType = SourceType.SPORTS
        )
      } else existing
    }
    persistSportsSources(updated)
    return true
  }

  @Synchronized
  fun toggleSportsSource(id: String, enabled: Boolean) {
    val updated = _sportsSourcesFlow.value.map { existing ->
      if (existing.id == id) existing.copy(enabled = enabled) else existing
    }
    persistSportsSources(updated)
  }

  @Synchronized
  fun removeSportsSource(id: String) {
    val updated = _sportsSourcesFlow.value.filterNot { it.id == id }
    persistSportsSources(updated)
  }

  @Synchronized
  fun resetDefaultSportsSources() {
    prefs.edit()
      .remove(KEY_SPORTS_SOURCES_JSON)
      .putInt(KEY_SPORTS_SOURCES_SCHEMA_VERSION, SPORTS_SOURCES_SCHEMA_VERSION)
      .commit()
    _sportsSourcesFlow.value = SportsSourceConfig.DEFAULT_SPORTS_SOURCES
  }

  fun getPreferredSportsQuality(): Int = _preferredSportsQualityFlow.value

  fun setPreferredSportsQuality(qualityHeight: Int) {
    if (qualityHeight <= 0) return
    val clamped = qualityHeight.coerceIn(144, 2160)
    _preferredSportsQualityFlow.value = clamped
    prefs.edit().putInt(KEY_SPORTS_PREFERRED_QUALITY, clamped).apply()
  }

  fun getPreferredSportsCommentatorLang(): String = _preferredSportsCommentatorLangFlow.value

  fun setPreferredSportsCommentatorLang(langCode: String) {
    val clean = langCode.trim().lowercase()
    if (clean.isBlank()) return
    _preferredSportsCommentatorLangFlow.value = clean
    prefs.edit().putString(KEY_SPORTS_PREFERRED_LANG, clean).apply()
  }

  private fun normalizeSportsBaseUrl(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
      trimmed
    } else {
      "https://$trimmed"
    }
    // Preserve path URLs like https://www.goal.com/ar without forcing a trailing slash when path has segments
    return withScheme.trim()
  }

  fun isAdGuardDnsEnabled(): Boolean {
    return prefs.getBoolean(KEY_ADGUARD_DNS, true)
  }

  fun setAdGuardDnsEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_ADGUARD_DNS, enabled).apply()
  }

  fun isStrictPopupBlockerEnabled(): Boolean {
    return prefs.getBoolean(KEY_STRICT_POPUP_BLOCKER, true)
  }

  fun setStrictPopupBlockerEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_STRICT_POPUP_BLOCKER, enabled).apply()
  }

  fun isStrictIframeSandboxEnabled(): Boolean = _strictIframeSandboxFlow.value

  fun setStrictIframeSandboxEnabled(enabled: Boolean) {
    _strictIframeSandboxFlow.value = enabled
    prefs.edit().putBoolean(KEY_STRICT_IFRAME_SANDBOX, enabled).apply()
  }

  @Synchronized
  fun incrementBlockedAdsCount(delta: Int = 1) {
    val updated = (_blockedAdsCountFlow.value + delta).coerceAtLeast(0)
    _blockedAdsCountFlow.value = updated
    prefs.edit().putInt(KEY_BLOCKED_ADS_COUNT, updated).apply()
  }

  @Synchronized
  fun resetBlockedAdsCount() {
    _blockedAdsCountFlow.value = 0
    prefs.edit().putInt(KEY_BLOCKED_ADS_COUNT, 0).apply()
  }

  fun getAudioBoostPercent(): Int = _audioBoostPercentFlow.value

  fun setAudioBoostPercent(percent: Int) {
    val clamped = percent.coerceIn(0, 400)
    _audioBoostPercentFlow.value = clamped
    prefs.edit().putInt(KEY_AUDIO_BOOST_PERCENT, clamped).apply()
  }

  fun isLightweightModeEnabled(): Boolean = _lightweightModeFlow.value

  fun setLightweightModeEnabled(enabled: Boolean) {
    _lightweightModeFlow.value = enabled
    prefs.edit().putBoolean(KEY_LIGHTWEIGHT_MODE, enabled).apply()
  }

  fun isCloudWorkerEnabled(): Boolean = _cloudWorkerEnabledFlow.value

  fun setCloudWorkerEnabled(enabled: Boolean) {
    _cloudWorkerEnabledFlow.value = enabled
    CloudScraperClient.isEnabled = enabled
    prefs.edit().putBoolean(KEY_CLOUD_WORKER_ENABLED, enabled).apply()
  }

  // Per-show remembered server & quality override (from Player "متقدم" section)
  private fun loadShowOverridesMap(): MutableMap<String, Pair<String, String>> {
    val map = LinkedHashMap<String, Pair<String, String>>()
    val raw = prefs.getString(KEY_SHOW_OVERRIDES_JSON, null) ?: return map
    try {
      val obj = JSONObject(raw)
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val entry = obj.optJSONObject(k) ?: continue
        map[k] = Pair(entry.optString("server", ""), entry.optString("quality", ""))
      }
    } catch (_: Exception) {}
    return map
  }

  private fun normalizeOverridePortalId(portalId: String): String {
    val trimmed = portalId.trim().lowercase()
    if (trimmed.isBlank()) return ""
    return StreamingPortal.fromId(trimmed).id.lowercase()
  }

  private fun buildScopedShowOverrideKey(showTitle: String, portalId: String): String {
    val contentKey = buildNormalizedContentKey(showTitle, null, null, isSeries = false)
    val normalizedPortalId = normalizeOverridePortalId(portalId)
    if (contentKey.isBlank() || normalizedPortalId.isBlank()) return ""
    return "$normalizedPortalId|$contentKey"
  }

  fun setShowPreferredServer(
    showTitle: String,
    serverName: String,
    portalId: String = getActivePortal().id
  ) {
    saveShowPlaybackOverride(showTitle, serverName = serverName, portalId = portalId)
  }

  @Synchronized
  fun saveShowPlaybackOverride(
    showTitle: String,
    serverName: String? = null,
    qualityId: String? = null,
    portalId: String = getActivePortal().id
  ) {
    val key = buildScopedShowOverrideKey(showTitle, portalId)
    if (key.isBlank()) return
    val map = loadShowOverridesMap()
    val prev = map[key] ?: ("" to "")
    val nextServer = serverName?.trim() ?: prev.first
    val nextQuality = qualityId?.let { normalizeQualityId(it) } ?: prev.second
    map.remove(key)
    map[key] = nextServer to nextQuality
    // Cap stored entries to 60 shows to keep SharedPreferences tiny
    val trimmed = map.entries.toList().takeLast(60)
    val root = JSONObject()
    for ((k, pair) in trimmed) {
      root.put(k, JSONObject().apply {
        put("server", pair.first)
        put("quality", pair.second)
      })
    }
    prefs.edit().putString(KEY_SHOW_OVERRIDES_JSON, root.toString()).apply()
  }

  fun getShowPreferredServer(
    showTitle: String,
    portalId: String = getActivePortal().id,
    availableServerNames: List<String>? = null
  ): String {
    val contentKey = buildNormalizedContentKey(showTitle, null, null, isSeries = false)
    val normalizedPortalId = normalizeOverridePortalId(portalId)
    if (contentKey.isBlank() || normalizedPortalId.isBlank()) return ""
    val map = loadShowOverridesMap()
    val scopedKey = "$normalizedPortalId|$contentKey"
    val scopedEntry = map[scopedKey]
    if (scopedEntry != null) {
      val scopedServer = scopedEntry.first.trim()
      if (availableServerNames != null && scopedServer.isNotBlank()) {
        return if (availableServerNames.any { it.equals(scopedServer, ignoreCase = true) }) scopedServer else ""
      }
      return scopedServer
    }
    // Backward compatibility: if the scoped key is missing, read the old unscoped key once
    // and use it only when that server name exists in the current portal's server list.
    val legacyServer = map[contentKey]?.first?.trim().orEmpty()
    if (legacyServer.isNotBlank() && availableServerNames != null) {
      val matchedInCurrentPortal = availableServerNames.firstOrNull {
        it.equals(legacyServer, ignoreCase = true)
      }
      if (!matchedInCurrentPortal.isNullOrBlank()) {
        saveShowPlaybackOverride(
          showTitle = showTitle,
          serverName = matchedInCurrentPortal,
          portalId = normalizedPortalId
        )
        return matchedInCurrentPortal
      }
    }
    return ""
  }

  fun getShowPreferredQuality(
    showTitle: String,
    portalId: String = getActivePortal().id
  ): String {
    val scopedKey = buildScopedShowOverrideKey(showTitle, portalId)
    if (scopedKey.isBlank()) return ""
    return loadShowOverridesMap()[scopedKey]?.second.orEmpty()
  }

  // =========================================================================
  // TRAKT-BACKED WATCHED EPISODES TRACKER & UP NEXT QUEUE (التالي للمشاهدة)
  // =========================================================================

  private fun loadWatchedEpisodes() {
    // Do not keep a separate local watched list; watched state is populated from Trakt on open & refresh.
    _watchedEpisodesFlow.value = emptySet()
    prefs.edit().remove(KEY_WATCHED_EPISODES_JSON).apply()
  }

  @Synchronized
  fun setWatchedEpisodesFromTrakt(keys: Set<String>) {
    _watchedEpisodesFlow.value = keys
  }

  fun isEpisodeWatched(showTitle: String, seasonNumber: Int, episodeNumber: Int): Boolean {
    val key = buildEpisodeWatchedKey(showTitle, seasonNumber, episodeNumber)
    return key.isNotBlank() && _watchedEpisodesFlow.value.contains(key)
  }

  @Synchronized
  fun markEpisodeWatched(
    showTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    preferredPortal: StreamingPortal = StreamingPortal.TOP_CINEMA,
    nextEpisodeWatchUrl: String = "",
    autoEnqueueNext: Boolean = true
  ) {
    val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(showTitle).ifBlank { showTitle }.trim()
    if (cleanShow.isBlank() || episodeNumber <= 0) return
    val s = seasonNumber.coerceAtLeast(1)
    val e = episodeNumber.coerceAtLeast(1)
    val key = buildEpisodeWatchedKey(cleanShow, s, e)
    if (key.isNotBlank()) {
      val updated = _watchedEpisodesFlow.value.toMutableSet()
      updated.add(key)
      _watchedEpisodesFlow.value = updated
    }
  }

  @Synchronized
  fun unmarkEpisodeWatched(showTitle: String, seasonNumber: Int, episodeNumber: Int) {
    val key = buildEpisodeWatchedKey(showTitle, seasonNumber, episodeNumber)
    if (key.isBlank()) return
    val updated = _watchedEpisodesFlow.value.toMutableSet()
    if (updated.remove(key)) {
      _watchedEpisodesFlow.value = updated
    }
  }

  // =========================================================================
  // OFFICIAL TRAKT API v2 OAUTH CREDENTIALS & LOCAL CACHE (Zero WebView)
  // =========================================================================

  @Synchronized
  fun saveTraktAppKeys(clientId: String, clientSecret: String) {
    prefs.edit()
      .putString(KEY_TRAKT_CLIENT_ID, clientId.trim())
      .putString(KEY_TRAKT_CLIENT_SECRET, clientSecret.trim())
      .apply()
    _traktKeysVersionFlow.value = System.currentTimeMillis()
  }

  @Synchronized
  fun clearAdminTraktAppKeys() {
    prefs.edit()
      .remove(KEY_TRAKT_CLIENT_ID)
      .remove(KEY_TRAKT_CLIENT_SECRET)
      .apply()
    _traktKeysVersionFlow.value = System.currentTimeMillis()
  }

  @Synchronized
  fun saveTraktOAuthCredentials(
    clientId: String = "",
    clientSecret: String = "",
    accessToken: String = "",
    refreshToken: String = "",
    expiresAtMs: Long = 0L,
    username: String = ""
  ) {
    val editor = prefs.edit()
    if (clientId.isNotBlank() && !isPlaceholderTraktValue(clientId) && clientId.trim() != getBuiltInTraktClientId()) {
      editor.putString(KEY_TRAKT_CLIENT_ID, clientId.trim())
    }
    if (clientSecret.isNotBlank() && !isPlaceholderTraktValue(clientSecret) && clientSecret.trim() != getBuiltInTraktClientSecret()) {
      editor.putString(KEY_TRAKT_CLIENT_SECRET, clientSecret.trim())
    }
    if (accessToken.isNotBlank()) {
      editor.putString(KEY_TRAKT_ACCESS_TOKEN, accessToken.trim())
      _traktConnectedFlow.value = true
    }
    if (refreshToken.isNotBlank()) editor.putString(KEY_TRAKT_REFRESH_TOKEN, refreshToken.trim())
    if (expiresAtMs > 0L) editor.putLong(KEY_TRAKT_TOKEN_EXPIRES_AT_MS, expiresAtMs)
    if (username.isNotBlank()) {
      val cleanUser = username.trim()
      _traktUsernameFlow.value = cleanUser
      editor.putString(KEY_TRAKT_USERNAME, cleanUser)
    }
    editor.apply()
    if (accessToken.isNotBlank() || refreshToken.isNotBlank()) {
      _traktKeysVersionFlow.value = System.currentTimeMillis()
    }
  }

  private fun isPlaceholderTraktValue(raw: String): Boolean {
    val clean = raw.trim()
    return clean.isBlank() ||
      clean.equals("TRAKT_CLIENT_ID_DEFAULT_VALUE", ignoreCase = true) ||
      clean.equals("TRAKT_CLIENT_SECRET_DEFAULT_VALUE", ignoreCase = true) ||
      clean.equals("YOUR_TRAKT_CLIENT_ID", ignoreCase = true) ||
      clean.equals("YOUR_TRAKT_CLIENT_SECRET", ignoreCase = true) ||
      clean.equals("dummy_key", ignoreCase = true) ||
      clean.equals("null", ignoreCase = true)
  }

  fun getBuiltInTraktClientId(): String {
    val raw = try { BuildConfig.TRAKT_CLIENT_ID } catch (_: Throwable) { "" }
    return if (isPlaceholderTraktValue(raw)) "" else raw.trim()
  }

  fun getBuiltInTraktClientSecret(): String {
    val raw = try {
      (BuildConfig::class.java.getField("TRAKT_CLIENT_SECRET").get(null) as? String).orEmpty()
    } catch (_: Throwable) {
      ""
    }
    val clean = if (isPlaceholderTraktValue(raw)) "" else raw.trim()
    val builtInId = getBuiltInTraktClientId()
    return if (clean == builtInId) "" else clean
  }

  fun hasBuiltInTraktSecrets(): Boolean =
    getBuiltInTraktClientId().isNotBlank()

  fun getStoredAdminTraktClientId(): String {
    val raw = prefs.getString(KEY_TRAKT_CLIENT_ID, "") ?: ""
    return if (isPlaceholderTraktValue(raw)) "" else raw.trim()
  }

  fun getStoredAdminTraktClientSecret(): String {
    val raw = prefs.getString(KEY_TRAKT_CLIENT_SECRET, "") ?: ""
    val clean = if (isPlaceholderTraktValue(raw)) "" else raw.trim()
    val adminId = getStoredAdminTraktClientId()
    return if (clean == adminId) "" else clean
  }

  fun hasAdminTraktKeysOverride(): Boolean =
    getStoredAdminTraktClientId().isNotBlank()

  /**
   * Resolves effective Trakt Client ID: Admin Override (from password-protected Settings) -> BuildConfig Secret.
   */
  fun getTraktClientId(): String =
    getStoredAdminTraktClientId().ifBlank { getBuiltInTraktClientId() }

  /**
   * Resolves effective Trakt Client Secret (optional for Public OAuth Clients):
   * Admin Override -> BuildConfig Secret (or blank when using Client-ID-only public Trakt apps).
   */
  fun getTraktClientSecret(): String =
    if (hasAdminTraktKeysOverride()) getStoredAdminTraktClientSecret() else getBuiltInTraktClientSecret()

  fun hasEffectiveTraktKeys(): Boolean =
    getTraktClientId().isNotBlank()

  fun getTraktAccessToken(): String = prefs.getString(KEY_TRAKT_ACCESS_TOKEN, "") ?: ""
  fun getTraktRefreshToken(): String = prefs.getString(KEY_TRAKT_REFRESH_TOKEN, "") ?: ""
  fun getTraktTokenExpiresAtMs(): Long = prefs.getLong(KEY_TRAKT_TOKEN_EXPIRES_AT_MS, 0L)
  fun isTraktConnected(): Boolean = _traktConnectedFlow.value && getTraktAccessToken().isNotBlank() && getTraktClientId().isNotBlank()
  fun getTraktUsername(): String = _traktUsernameFlow.value.ifBlank {
    prefs.getString(KEY_TRAKT_USERNAME, "") ?: ""
  }

  @Synchronized
  fun disconnectTrakt(clearAppKeys: Boolean = false) {
    _traktUsernameFlow.value = ""
    _traktConnectedFlow.value = false
    _traktLastSyncMsFlow.value = 0L
    _traktCalendarFlow.value = emptyList()
    _traktWatchlistFlow.value = emptyList()
    _traktExcludedShowsFlow.value = emptyList()
    _traktPlaybackProgressFlow.value = emptyList()
    val editor = prefs.edit()
      .remove(KEY_TRAKT_ACCESS_TOKEN)
      .remove(KEY_TRAKT_REFRESH_TOKEN)
      .remove(KEY_TRAKT_TOKEN_EXPIRES_AT_MS)
      .remove(KEY_TRAKT_USERNAME)
      .remove(KEY_TRAKT_LAST_SYNC_MS)
      .remove(KEY_TRAKT_CALENDAR_JSON)
      .remove(KEY_TRAKT_WATCHLIST_JSON)
      .remove(KEY_TRAKT_EXCLUDED_SHOWS_JSON)
      .remove(KEY_TRAKT_PLAYBACK_PROGRESS_JSON)
    if (clearAppKeys) {
      editor.remove(KEY_TRAKT_CLIENT_ID).remove(KEY_TRAKT_CLIENT_SECRET)
      _traktKeysVersionFlow.value = System.currentTimeMillis()
    }
    editor.apply()
    _watchedEpisodesFlow.value = emptySet()
    saveUpNextQueue(emptyList())
  }

  @Synchronized
  fun saveTraktCalendar(items: List<TraktCalendarItem>) {
    _traktCalendarFlow.value = items
    val arr = JSONArray()
    for (item in items) {
      arr.put(
        JSONObject().apply {
          put("id", item.id)
          put("showTitle", item.showTitle)
          put("seasonNumber", item.seasonNumber)
          put("episodeNumber", item.episodeNumber)
          put("episodeTitle", item.episodeTitle)
          put("firstAiredIso", item.firstAiredIso)
          put("posterUrl", item.posterUrl)
          put("traktShowId", item.traktShowId)
          put("traktEpisodeId", item.traktEpisodeId)
          put("imdbId", item.imdbId)
        }
      )
    }
    prefs.edit().putString(KEY_TRAKT_CALENDAR_JSON, arr.toString()).apply()
  }

  private fun loadTraktCalendar() {
    val raw = prefs.getString(KEY_TRAKT_CALENDAR_JSON, null) ?: return
    val list = mutableListOf<TraktCalendarItem>()
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val title = obj.optString("showTitle", "").trim()
        if (title.isBlank()) continue
        list.add(
          TraktCalendarItem(
            id = obj.optString("id", "cal_$i"),
            showTitle = title,
            seasonNumber = obj.optInt("seasonNumber", 1).coerceAtLeast(1),
            episodeNumber = obj.optInt("episodeNumber", 1).coerceAtLeast(1),
            episodeTitle = obj.optString("episodeTitle", ""),
            firstAiredIso = obj.optString("firstAiredIso", ""),
            posterUrl = obj.optString("posterUrl", ""),
            traktShowId = obj.optLong("traktShowId", 0L),
            traktEpisodeId = obj.optString("traktEpisodeId", ""),
            imdbId = obj.optString("imdbId", "")
          )
        )
      }
    } catch (_: Exception) {}
    _traktCalendarFlow.value = list
  }

  @Synchronized
  fun saveTraktWatchlist(items: List<TraktWatchlistItem>) {
    _traktWatchlistFlow.value = items
    val arr = JSONArray()
    for (item in items) {
      arr.put(
        JSONObject().apply {
          put("id", item.id)
          put("title", item.title)
          put("mediaType", item.mediaType)
          put("year", item.year)
          put("posterUrl", item.posterUrl)
          put("traktId", item.traktId)
          put("imdbId", item.imdbId)
        }
      )
    }
    prefs.edit().putString(KEY_TRAKT_WATCHLIST_JSON, arr.toString()).apply()
  }

  private fun loadTraktWatchlist() {
    val raw = prefs.getString(KEY_TRAKT_WATCHLIST_JSON, null) ?: return
    val list = mutableListOf<TraktWatchlistItem>()
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val title = obj.optString("title", "").trim()
        if (title.isBlank()) continue
        list.add(
          TraktWatchlistItem(
            id = obj.optString("id", "wl_$i"),
            title = title,
            mediaType = obj.optString("mediaType", "show"),
            year = obj.optString("year", ""),
            posterUrl = obj.optString("posterUrl", ""),
            traktId = obj.optLong("traktId", 0L),
            imdbId = obj.optString("imdbId", "")
          )
        )
      }
    } catch (_: Exception) {}
    _traktWatchlistFlow.value = list
  }

  fun isTraktUpNextCacheFresh(maxAgeMs: Long = 10 * 60 * 1000L): Boolean {
    val lastSync = _traktLastSyncMsFlow.value
    if (lastSync <= 0L || _upNextFlow.value.isEmpty()) return false
    val age = System.currentTimeMillis() - lastSync
    return age in 0 until maxAgeMs
  }

  private fun loadTraktSyncStats() {
    val fetched = prefs.getInt("trakt_stats_fetched", 0)
    val hidden = prefs.getInt("trakt_stats_hidden", 0)
    val completed = prefs.getInt("trakt_stats_completed", 0)
    val noNext = prefs.getInt("trakt_stats_no_next", 0)
    val active = prefs.getInt("trakt_stats_active", 0)
    _traktSyncStatsFlow.value = TraktSyncStats(
      totalWatchedFetched = fetched,
      hiddenFilteredCount = hidden,
      completedFilteredCount = completed,
      noNextEpisodeFilteredCount = noNext,
      activeUpNextCount = active
    )
  }

  @Synchronized
  fun saveTraktSyncStats(stats: TraktSyncStats) {
    _traktSyncStatsFlow.value = stats
    _traktLastSyncErrorFlow.value = null
    prefs.edit()
      .putInt("trakt_stats_fetched", stats.totalWatchedFetched)
      .putInt("trakt_stats_hidden", stats.hiddenFilteredCount)
      .putInt("trakt_stats_completed", stats.completedFilteredCount)
      .putInt("trakt_stats_no_next", stats.noNextEpisodeFilteredCount)
      .putInt("trakt_stats_active", stats.activeUpNextCount)
      .apply()
  }

  @Synchronized
  fun setTraktLastSyncError(errorMsg: String?) {
    _traktLastSyncErrorFlow.value = errorMsg
  }

  private fun loadTraktExcludedShows() {
    val raw = prefs.getString(KEY_TRAKT_EXCLUDED_SHOWS_JSON, null) ?: return
    val list = mutableListOf<TraktExcludedShow>()
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val title = obj.optString("showTitle", "").trim()
        if (title.isBlank()) continue
        list.add(
          TraktExcludedShow(
            traktShowId = obj.optLong("traktShowId", 0L),
            showTitle = title,
            reason = TraktExcludedReason.fromId(obj.optString("reason", "completed")),
            watchedCount = obj.optInt("watchedCount", 0),
            airedCount = obj.optInt("airedCount", 0),
            nextEpisodeLabel = obj.optString("nextEpisodeLabel", ""),
            nextFirstAiredIso = obj.optString("nextFirstAiredIso", "")
          )
        )
      }
    } catch (_: Exception) {}
    _traktExcludedShowsFlow.value = list
  }

  @Synchronized
  fun saveTraktExcludedShows(items: List<TraktExcludedShow>) {
    _traktExcludedShowsFlow.value = items
    val arr = JSONArray()
    for (item in items.take(80)) {
      arr.put(
        JSONObject().apply {
          put("traktShowId", item.traktShowId)
          put("showTitle", item.showTitle)
          put("reason", item.reason.id)
          put("watchedCount", item.watchedCount)
          put("airedCount", item.airedCount)
          put("nextEpisodeLabel", item.nextEpisodeLabel)
          put("nextFirstAiredIso", item.nextFirstAiredIso)
        }
      )
    }
    prefs.edit().putString(KEY_TRAKT_EXCLUDED_SHOWS_JSON, arr.toString()).apply()
  }

  private fun loadTraktPlaybackProgress() {
    val raw = prefs.getString(KEY_TRAKT_PLAYBACK_PROGRESS_JSON, null) ?: return
    val list = mutableListOf<TraktPlaybackProgressItem>()
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val key = obj.optString("contentKey", "").trim()
        val title = obj.optString("title", "").trim()
        if (key.isBlank() || title.isBlank()) continue
        list.add(
          TraktPlaybackProgressItem(
            playbackId = obj.optLong("playbackId", 0L),
            contentKey = key,
            title = title,
            isMovie = obj.optBoolean("isMovie", false),
            seasonNumber = obj.optInt("seasonNumber", 0),
            episodeNumber = obj.optInt("episodeNumber", 0),
            episodeTitle = obj.optString("episodeTitle", ""),
            progressPercent = obj.optDouble("progressPercent", 0.0).toFloat(),
            runtimeMinutes = obj.optInt("runtimeMinutes", 0),
            pausedAtMs = obj.optLong("pausedAtMs", 0L),
            traktId = obj.optLong("traktId", 0L),
            imdbId = obj.optString("imdbId", ""),
            traktSlug = obj.optString("traktSlug", "")
          )
        )
      }
    } catch (_: Exception) {}
    _traktPlaybackProgressFlow.value = list.sortedByDescending { it.pausedAtMs }
  }

  private fun persistTraktPlaybackProgressLocked(items: List<TraktPlaybackProgressItem>) {
    val ordered = items.sortedByDescending { it.pausedAtMs }.take(40)
    _traktPlaybackProgressFlow.value = ordered
    val arr = JSONArray()
    for (item in ordered) {
      arr.put(
        JSONObject().apply {
          put("playbackId", item.playbackId)
          put("contentKey", item.contentKey)
          put("title", item.title)
          put("isMovie", item.isMovie)
          put("seasonNumber", item.seasonNumber)
          put("episodeNumber", item.episodeNumber)
          put("episodeTitle", item.episodeTitle)
          put("progressPercent", item.progressPercent.toDouble())
          put("runtimeMinutes", item.runtimeMinutes)
          put("pausedAtMs", item.pausedAtMs)
          put("traktId", item.traktId)
          put("imdbId", item.imdbId)
          put("traktSlug", item.traktSlug)
        }
      )
    }
    prefs.edit().putString(KEY_TRAKT_PLAYBACK_PROGRESS_JSON, arr.toString()).apply()
  }

  /**
   * Merges Trakt `/sync/playback` paused items from all user devices directly into Continue Watching
   * (`_historyFlow`), deduplicating by normalized show/movie key so watching on TV appears on mobile and vice versa.
   */
  @Synchronized
  fun mergeTraktPlaybackProgress(items: List<TraktPlaybackProgressItem>) {
    persistTraktPlaybackProgressLocked(items)
    if (items.isEmpty()) return

    val defaultPortal = if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.N_MR1) {
      StreamingPortal.TOP_CINEMA
    } else {
      getActivePortal()
    }
    val mergedHistory = mergeTraktPlaybackIntoHistory(
      existingHistory = _historyFlow.value,
      traktItems = items,
      defaultPortal = defaultPortal
    )
    saveHistory(mergedHistory.take(40))
  }

  private fun loadUpNextQueue() {
    val raw = prefs.getString(KEY_UP_NEXT_JSON, null)
    if (raw.isNullOrBlank()) {
      _upNextFlow.value = emptyList()
      return
    }
    val list = mutableListOf<UpNextItem>()
    val seenSeries = mutableSetOf<String>()
    try {
      val arr = JSONArray(raw)
      for (i in 0 until arr.length()) {
        val obj = arr.getJSONObject(i)
        val showTitle = obj.optString("showTitle", "").trim()
        val s = obj.optInt("seasonNumber", 0)
        val e = obj.optInt("episodeNumber", 0)
        val firstAiredIso = obj.optString("firstAiredIso", "").trim()
        val lastWatchedAtIso = obj.optString("lastWatchedAtIso", "").trim()
        val lastWatchedAtMs = obj.optLong("lastWatchedAtMs", 0L)
        val watchedCount = obj.optInt("watchedCount", 0)
        val totalCount = obj.optInt("totalCount", 0)
        val fromTrakt = obj.optBoolean("fromTrakt", false)

        if (!fromTrakt || showTitle.isBlank() || s <= 0 || e <= 0) continue
        if (firstAiredIso.isBlank() || watchedCount <= 0 || totalCount <= 0 || watchedCount >= totalCount) continue

        val seriesKey = obj.optString("seriesKey", "").ifBlank {
          buildNormalizedContentKey(showTitle, null, null, isSeries = false)
        }
        if (seriesKey.isNotBlank() && !seenSeries.add(seriesKey)) continue

        list.add(
          UpNextItem(
            id = obj.optString("id", UUID.randomUUID().toString()),
            seriesKey = seriesKey,
            showTitle = showTitle,
            seasonNumber = s,
            episodeNumber = e,
            episodeTitle = obj.optString("episodeTitle", ""),
            firstAiredIso = firstAiredIso,
            lastWatchedAtIso = lastWatchedAtIso,
            lastWatchedAtMs = lastWatchedAtMs,
            posterUrl = obj.optString("posterUrl", ""),
            watchedCount = watchedCount,
            totalCount = totalCount,
            traktSlug = obj.optString("traktSlug", ""),
            traktShowId = obj.optLong("traktShowId", 0L),
            tmdbId = obj.optInt("tmdbId", 0),
            year = obj.optString("year", ""),
            imdbId = obj.optString("imdbId", ""),
            traktEpisodeUrl = obj.optString("traktEpisodeUrl", ""),
            traktEpisodeId = obj.optString("traktEpisodeId", ""),
            fromTrakt = true,
            preferredPortal = StreamingPortal.fromId(obj.optString("preferredPortal", StreamingPortal.TOP_CINEMA.id)),
            watchUrl = obj.optString("watchUrl", ""),
            updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
          )
        )
      }
    } catch (_: Exception) {}
    _upNextFlow.value = list.sortedByDescending { it.lastWatchedAtMs }
  }

  private fun saveUpNextQueue(list: List<UpNextItem>) {
    val ordered = list.sortedByDescending { it.lastWatchedAtMs }
    _upNextFlow.value = ordered
    val arr = JSONArray()
    for (item in ordered) {
      arr.put(
        JSONObject().apply {
          put("id", item.id)
          put("seriesKey", item.seriesKey)
          put("showTitle", item.showTitle)
          put("seasonNumber", item.seasonNumber)
          put("episodeNumber", item.episodeNumber)
          put("episodeTitle", item.episodeTitle)
          put("firstAiredIso", item.firstAiredIso)
          put("lastWatchedAtIso", item.lastWatchedAtIso)
          put("lastWatchedAtMs", item.lastWatchedAtMs)
          put("posterUrl", item.posterUrl)
          put("watchedCount", item.watchedCount)
          put("totalCount", item.totalCount)
          put("traktSlug", item.traktSlug)
          put("traktShowId", item.traktShowId)
          put("tmdbId", item.tmdbId)
          put("year", item.year)
          put("imdbId", item.imdbId)
          put("traktEpisodeUrl", item.traktEpisodeUrl)
          put("traktEpisodeId", item.traktEpisodeId)
          put("fromTrakt", true)
          put("preferredPortal", item.preferredPortal.id)
          put("watchUrl", item.watchUrl)
          put("updatedAtMs", item.updatedAtMs)
        }
      )
    }
    prefs.edit().putString(KEY_UP_NEXT_JSON, arr.toString()).apply()
  }

  /**
   * Replaces "Next to Watch" strictly with verified items from Trakt's own progress response,
   * preserving `progress.completed` and `progress.aired` counters and sorting by `progress.last_watched_at` descending.
   */
  @Synchronized
  fun mergeTraktProgressItems(
    traktItems: List<UpNextItem>,
    stats: TraktSyncStats? = null,
    watchedEpisodeKeys: Set<String>? = null
  ) {
    if (watchedEpisodeKeys != null) {
      _watchedEpisodesFlow.value = watchedEpisodeKeys
    }
    val existingByKey = _upNextFlow.value.associateBy { it.seriesKey }
    val seenKeys = mutableSetOf<String>()
    val merged = mutableListOf<UpNextItem>()

    for (raw in traktItems) {
      if (raw.seasonNumber <= 0 || raw.episodeNumber <= 0) continue
      if (raw.firstAiredIso.isBlank()) continue
      if (raw.watchedCount <= 0 || raw.totalCount <= 0 || raw.watchedCount >= raw.totalCount) continue

      val key = raw.seriesKey.ifBlank {
        buildNormalizedContentKey(raw.showTitle, null, null, isSeries = false)
      }
      if (key.isNotBlank() && !seenKeys.add(key)) continue
      val prev = existingByKey[key]
      merged.add(
        raw.copy(
          seriesKey = key,
          tmdbId = if (raw.tmdbId > 0) raw.tmdbId else (prev?.tmdbId ?: 0),
          year = raw.year.ifBlank { prev?.year.orEmpty() },
          posterUrl = raw.posterUrl.ifBlank { prev?.posterUrl.orEmpty() },
          preferredPortal = prev?.preferredPortal ?: raw.preferredPortal,
          fromTrakt = true
        )
      )
    }

    val sortedMerged = merged.sortedByDescending { it.lastWatchedAtMs }

    if (stats != null) {
      saveTraktSyncStats(stats.copy(activeUpNextCount = sortedMerged.size))
    } else {
      _traktLastSyncErrorFlow.value = null
    }

    val now = System.currentTimeMillis()
    _traktLastSyncMsFlow.value = now
    prefs.edit().putLong(KEY_TRAKT_LAST_SYNC_MS, now).apply()
    saveUpNextQueue(sortedMerged)
  }

  @Synchronized
  fun removeUpNextItem(id: String) {
    val updated = _upNextFlow.value.filterNot { it.id == id }
    saveUpNextQueue(updated)
  }

  @Synchronized
  fun clearUpNext() {
    saveUpNextQueue(emptyList())
  }

  fun addBookmark(
    title: String,
    url: String,
    portal: StreamingPortal,
    preferredServerName: String = ""
  ): Boolean {
    val cleanServer = preferredServerName.trim()
    val current = _bookmarksFlow.value.toMutableList()
    val existingIdx = current.indexOfFirst { it.url == url }
    if (existingIdx >= 0) {
      if (cleanServer.isNotBlank() && current[existingIdx].preferredServerName != cleanServer) {
        current[existingIdx] = current[existingIdx].copy(preferredServerName = cleanServer)
        saveBookmarks(current)
      }
      return false
    }

    val cleanTitle = title.ifBlank { portal.displayNameArabic }
    val newBookmark = Bookmark(
      id = UUID.randomUUID().toString(),
      title = cleanTitle,
      url = url,
      portal = portal,
      preferredServerName = cleanServer
    )
    current.add(0, newBookmark)
    saveBookmarks(current)
    return true
  }

  fun removeBookmark(id: String) {
    val current = _bookmarksFlow.value.filterNot { it.id == id }
    saveBookmarks(current)
  }

  fun isBookmarked(url: String): Boolean {
    return _bookmarksFlow.value.any { it.url == url }
  }

  fun getBookmarks(): List<Bookmark> {
    return _bookmarksFlow.value
  }

  private fun resolveCanonicalPortal(watchUrl: String, declaredPortal: StreamingPortal): StreamingPortal {
    if (watchUrl.startsWith("http", ignoreCase = true) && !StreamingPortal.belongsToPortalDomain(watchUrl, declaredPortal)) {
      val inferred = StreamingPortal.fromUrl(watchUrl)
      if (StreamingPortal.belongsToPortalDomain(watchUrl, inferred)) {
        return inferred
      }
    }
    return declaredPortal
  }

  fun addHistory(
    title: String,
    url: String,
    portal: StreamingPortal,
    seasonNumber: Int = 0,
    episodeNumber: Int = 0,
    isSeries: Boolean = false,
    serverName: String = "",
    serverIndex: Int = -1,
    serverEmbedUrl: String = "",
    qualityId: String = "",
    positionMs: Long = 0L,
    durationMs: Long = 0L,
    fallbackTitleHint: String = ""
  ) {
    if (url.isBlank() || url.startsWith("about:") || url.startsWith("data:")) return
    // CRITICAL: Never persist third-party embed iframe URLs (vidtube, vidlink, vidsrc, etc.),
    // myseed vids.php tokenized links, or raw streams as Watch History entries —
    // Resume Playback must always reopen the canonical Portal Watch Page!
    if (StreamingPortal.isEmbedIframeUrl(url) || ServerRanker.isMySeedVidsPhp(url)) return
    val lowerUrl = url.lowercase()
    // Skip transient search URLs so Continue Watching only shows real movies & series episodes
    if (lowerUrl.contains("/search/") ||
      lowerUrl.contains("/search?") ||
      lowerUrl.contains("?s=") ||
      lowerUrl.contains("&s=") ||
      lowerUrl.contains("search.php")
    ) return

    val preCanonicalPortal = resolveCanonicalPortal(url, portal)
    val canonicalUrl = StreamingPortal.sanitizePortalWatchUrl(url, preCanonicalPortal)
    val resolvedPortal = resolveCanonicalPortal(canonicalUrl, preCanonicalPortal)
    val sanitizedInputTitle = sanitizeRealMediaTitle(
      candidateTitle = title,
      fallbackHint = fallbackTitleHint,
      watchUrl = canonicalUrl
    )
    val rawTitle = sanitizedInputTitle.ifBlank { canonicalUrl }
    val (urlSeason, urlEp) = EgyBestClient.parseSeasonEpisodeFromUrl(canonicalUrl)
    val effectiveSeasonArg = if (urlSeason != null && urlSeason > 0) urlSeason else seasonNumber
    val effectiveEpArg = if (urlEp != null && urlEp > 0) urlEp else episodeNumber
    val sourceLabel = when {
      serverEmbedUrl.contains("trakt", ignoreCase = true) || fallbackTitleHint.contains("trakt", ignoreCase = true) -> "trakt"
      serverName.contains("cast", ignoreCase = true) || fallbackTitleHint.contains("cast", ignoreCase = true) -> "cast"
      else -> "search"
    }
    AppDiagnosticsLogger.log(
      "CONTINUE_WRITE",
      "[CONTINUE_WRITE] action=add source=$sourceLabel title='$rawTitle' s=$effectiveSeasonArg e=$effectiveEpArg pos=$positionMs dur=$durationMs reason=history_add"
    )

    val parsedInfo = SearchAndSubtitlesService.formatStandardizedEpisodeInfo(
      seriesTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawTitle),
      pageTitle = rawTitle,
      lastSearchQuery = fallbackTitleHint,
      watchPageUrl = canonicalUrl,
      embedUrl = "",
      serverName = "",
      isSeriesHint = isSeries || effectiveSeasonArg > 0 || effectiveEpArg > 0,
      selectedSeasonHint = effectiveSeasonArg,
      currentEpisodeHint = effectiveEpArg
    )

    val isObviousMovie = isLegacyOrObviousMovie(rawTitle = rawTitle, watchUrl = canonicalUrl)
    val resolvedIsSeries = !isObviousMovie && (isSeries || parsedInfo.isSeries || effectiveSeasonArg > 0 || effectiveEpArg > 0)
    val resolvedSeason = if (!resolvedIsSeries) 0 else when {
      urlSeason != null && urlSeason > 0 -> urlSeason
      effectiveSeasonArg > 0 -> effectiveSeasonArg
      (parsedInfo.seasonNumber ?: 0) > 0 -> parsedInfo.seasonNumber ?: 1
      else -> 0
    }
    val resolvedEpisode = if (!resolvedIsSeries) 0 else when {
      urlEp != null && urlEp > 0 -> urlEp
      effectiveEpArg > 0 -> effectiveEpArg
      (parsedInfo.episodeNumber ?: 0) > 0 -> parsedInfo.episodeNumber ?: 1
      else -> 0
    }
    val candidateClean = if (parsedInfo.cleanTitle.isNotBlank() &&
      !isGenericPortalOrAppTitle(parsedInfo.cleanTitle)
    ) {
      parsedInfo.cleanTitle
    } else {
      SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawTitle).ifBlank { rawTitle }
    }
    val cleanDisplayTitle = sanitizeRealMediaTitle(
      candidateTitle = candidateClean,
      fallbackHint = fallbackTitleHint,
      watchUrl = canonicalUrl
    )

    val incomingShowKey = if (resolvedIsSeries) {
      buildNormalizedContentKey(cleanDisplayTitle, null, null, isSeries = false)
    } else {
      ""
    }

    var matchedPrevious: HistoryEntry? = null
    // UNIFIED CONTINUE WATCHING: deduplicate EVERY series into ONE single card across ALL portals & episodes
    val current = _historyFlow.value.filterNot { existing ->
      if (existing.url == canonicalUrl) {
        if (matchedPrevious == null) matchedPrevious = existing
        return@filterNot true
      }
      if (resolvedIsSeries && incomingShowKey.isNotBlank()) {
        val existingBase = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(existing.title)
          .ifBlank { existing.title }
        val existingKey = buildNormalizedContentKey(existingBase, null, null, isSeries = false)
        if (existingKey.isNotBlank() && existingKey == incomingShowKey) {
          if (matchedPrevious == null) matchedPrevious = existing
          return@filterNot true
        }
      }
      false
    }.toMutableList()

    val prev = matchedPrevious
    val isSameEpisodeAsPrev = prev != null &&
      prev.url == canonicalUrl &&
      prev.seasonNumber == resolvedSeason &&
      prev.episodeNumber == resolvedEpisode

    val finalTitle = when {
      cleanDisplayTitle.isNotBlank() && !isGenericPortalOrAppTitle(cleanDisplayTitle) -> cleanDisplayTitle
      prev != null && prev.title.isNotBlank() && !isGenericPortalOrAppTitle(prev.title) -> prev.title
      else -> extractReadableTitleFromWatchUrl(canonicalUrl).ifBlank { "عمل سينمائي" }
    }
    val finalServerName = serverName.trim().ifBlank {
      if (prev != null && prev.portal == resolvedPortal) prev.serverName else ""
    }
    val finalServerIndex = if (serverIndex >= 0) {
      serverIndex
    } else if (prev != null && prev.portal == resolvedPortal) {
      prev.serverIndex
    } else {
      -1
    }
    val finalServerEmbedUrl = serverEmbedUrl.trim().ifBlank {
      if (isSameEpisodeAsPrev) prev?.serverEmbedUrl.orEmpty() else ""
    }
    val finalQualityId = qualityId.trim().ifBlank {
      prev?.qualityId.orEmpty()
    }
    val contentKeyForPos = buildNormalizedContentKey(
      rawTitle = finalTitle,
      seasonNumber = if (resolvedIsSeries) resolvedSeason.coerceAtLeast(1) else null,
      episodeNumber = if (resolvedIsSeries) resolvedEpisode.coerceAtLeast(1) else null,
      isSeries = resolvedIsSeries
    )
    val savedProgressRec = getPlaybackProgress(contentKeyForPos)
    val finalPositionMs = when {
      positionMs > 0L -> positionMs
      isSameEpisodeAsPrev && (prev?.positionMs ?: 0L) > 0L -> prev?.positionMs ?: 0L
      savedProgressRec != null -> savedProgressRec.positionMs
      else -> 0L
    }
    val finalDurationMs = when {
      durationMs > 0L -> durationMs
      isSameEpisodeAsPrev && (prev?.durationMs ?: 0L) > 0L -> prev?.durationMs ?: 0L
      savedProgressRec != null -> savedProgressRec.durationMs
      else -> 0L
    }

    current.add(
      0,
      HistoryEntry(
        id = prev?.id ?: UUID.randomUUID().toString(),
        title = finalTitle,
        url = canonicalUrl,
        portal = resolvedPortal,
        seasonNumber = resolvedSeason,
        episodeNumber = resolvedEpisode,
        isSeries = resolvedIsSeries,
        serverName = finalServerName,
        serverIndex = finalServerIndex,
        serverEmbedUrl = finalServerEmbedUrl,
        qualityId = finalQualityId,
        positionMs = finalPositionMs,
        durationMs = finalDurationMs,
        fromTraktSync = prev?.fromTraktSync ?: false,
        traktPlaybackId = prev?.traktPlaybackId ?: 0L,
        traktProgressPercent = if (isSameEpisodeAsPrev) (prev?.traktProgressPercent ?: 0f) else 0f,
        traktRuntimeMinutes = prev?.traktRuntimeMinutes ?: 0
      )
    )
    // Keep last 40 visited entries
    val trimmed = current.take(40)
    saveHistory(trimmed)
  }

  /**
   * Updates the active playback memory (server name/index/embed URL and position/duration)
   * on the matching Continue Watching card without resetting its position or creating duplicates.
   */
  @Synchronized
  fun updateHistoryPlaybackMemory(
    watchUrl: String,
    portal: StreamingPortal,
    title: String = "",
    titleHint: String = "",
    seasonNumber: Int? = 0,
    episodeNumber: Int? = 0,
    isSeries: Boolean = false,
    serverName: String = "",
    serverIndex: Int = -1,
    serverEmbedUrl: String = "",
    qualityId: String = "",
    positionMs: Long = -1L,
    durationMs: Long = -1L
  ) {
    val effectiveTitleHint = title.ifBlank { titleHint }
    val prePortal = resolveCanonicalPortal(watchUrl, portal)
    val cleanWatchUrl = StreamingPortal.sanitizePortalWatchUrl(watchUrl, prePortal)
    if (cleanWatchUrl.isBlank() || StreamingPortal.isEmbedIframeUrl(cleanWatchUrl)) return
    val isObviousMovie = isLegacyOrObviousMovie(rawTitle = effectiveTitleHint, watchUrl = cleanWatchUrl)
    val (urlSeason, urlEp) = EgyBestClient.parseSeasonEpisodeFromUrl(cleanWatchUrl)
    val resolvedSeason = if (isObviousMovie) 0 else when {
      urlSeason != null && urlSeason > 0 -> urlSeason
      else -> (seasonNumber ?: 0).coerceAtLeast(0)
    }
    val resolvedEpisode = if (isObviousMovie) 0 else when {
      urlEp != null && urlEp > 0 -> urlEp
      else -> (episodeNumber ?: 0).coerceAtLeast(0)
    }
    val resolvedPortal = resolveCanonicalPortal(cleanWatchUrl, prePortal)
    val current = _historyFlow.value.toMutableList()
    val candidateBaseTitle = sanitizeRealMediaTitle(
      candidateTitle = effectiveTitleHint,
      fallbackHint = "",
      watchUrl = cleanWatchUrl
    )
    val candidateShowKey = if (candidateBaseTitle.isNotBlank()) {
      buildNormalizedContentKey(
        SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(candidateBaseTitle).ifBlank { candidateBaseTitle },
        null,
        null,
        isSeries = false
      )
    } else ""

    var idx = current.indexOfFirst { it.url == cleanWatchUrl }
    if (idx < 0 && candidateShowKey.isNotBlank()) {
      idx = current.indexOfFirst { existing ->
        val existingBase = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(existing.title).ifBlank { existing.title }
        val existingKey = buildNormalizedContentKey(existingBase, null, null, isSeries = false)
        existingKey.isNotBlank() && existingKey == candidateShowKey
      }
    }

    if (idx >= 0) {
      val existing = current[idx]
      val betterTitle = sanitizeRealMediaTitle(
        candidateTitle = effectiveTitleHint.ifBlank { existing.title },
        fallbackHint = existing.title,
        watchUrl = cleanWatchUrl
      ).ifBlank { existing.title }
      current[idx] = existing.copy(
        title = if (!isGenericPortalOrAppTitle(betterTitle)) betterTitle else existing.title,
        url = cleanWatchUrl,
        portal = resolvedPortal,
        seasonNumber = if (resolvedSeason > 0) resolvedSeason else existing.seasonNumber,
        episodeNumber = if (resolvedEpisode > 0) resolvedEpisode else existing.episodeNumber,
        isSeries = !isObviousMovie && (isSeries || existing.isSeries || resolvedSeason > 0 || resolvedEpisode > 0),
        serverName = serverName.trim().ifBlank { existing.serverName },
        serverIndex = if (serverIndex >= 0) serverIndex else existing.serverIndex,
        serverEmbedUrl = serverEmbedUrl.trim().ifBlank { existing.serverEmbedUrl },
        qualityId = qualityId.trim().ifBlank { existing.qualityId },
        positionMs = if (positionMs >= 0L) positionMs else existing.positionMs,
        durationMs = if (durationMs > 0L) durationMs else existing.durationMs,
        timestamp = System.currentTimeMillis()
      )
      saveHistory(current)
    } else {
      addHistory(
        title = effectiveTitleHint,
        url = cleanWatchUrl,
        portal = resolvedPortal,
        seasonNumber = resolvedSeason,
        episodeNumber = resolvedEpisode,
        isSeries = isSeries,
        serverName = serverName,
        serverIndex = serverIndex,
        serverEmbedUrl = serverEmbedUrl,
        qualityId = qualityId,
        positionMs = positionMs.coerceAtLeast(0L),
        durationMs = durationMs.coerceAtLeast(0L),
        fallbackTitleHint = effectiveTitleHint
      )
    }
  }

  fun removeHistoryEntry(id: String): HistoryEntry? {
    val removed = _historyFlow.value.firstOrNull { it.id == id }
    val current = _historyFlow.value.filterNot { it.id == id }
    saveHistory(current)
    if (removed != null && removed.traktPlaybackId > 0L) {
      val updatedTrakt = _traktPlaybackProgressFlow.value.filterNot { it.playbackId == removed.traktPlaybackId }
      if (updatedTrakt.size != _traktPlaybackProgressFlow.value.size) {
        persistTraktPlaybackProgressLocked(updatedTrakt)
      }
    }
    return removed
  }

  fun clearHistory(): List<Long> {
    val playbackIds = _historyFlow.value.mapNotNull { it.traktPlaybackId.takeIf { id -> id > 0L } }.distinct()
    saveHistory(emptyList())
    persistTraktPlaybackProgressLocked(emptyList())
    return playbackIds
  }

  private fun loadBookmarks() {
    val raw = prefs.getString(KEY_BOOKMARKS_JSON, null)
    if (raw == null) {
      _bookmarksFlow.value = emptyList()
      return
    }

    val list = mutableListOf<Bookmark>()
    try {
      val jsonArray = JSONArray(raw)
      for (i in 0 until jsonArray.length()) {
        val obj = jsonArray.getJSONObject(i)
        list.add(
          Bookmark(
            id = obj.getString("id"),
            title = obj.getString("title"),
            url = obj.getString("url"),
            portal = StreamingPortal.fromId(obj.getString("portal")),
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            preferredServerName = obj.optString("preferredServerName", "")
          )
        )
      }
    } catch (_: Exception) {}
    _bookmarksFlow.value = list
  }

  private fun saveBookmarks(list: List<Bookmark>) {
    val snapshot = list.toList()
    _bookmarksFlow.value = snapshot
    diskWriteScope.launch {
      val jsonArray = JSONArray()
      for (item in snapshot) {
        val obj = JSONObject().apply {
          put("id", item.id)
          put("title", item.title)
          put("url", item.url)
          put("portal", item.portal.id)
          put("timestamp", item.timestamp)
          if (item.preferredServerName.isNotBlank()) {
            put("preferredServerName", item.preferredServerName)
          }
        }
        jsonArray.put(obj)
      }
      prefs.edit().putString(KEY_BOOKMARKS_JSON, jsonArray.toString()).apply()
    }
  }

  private fun loadHistory() {
    val raw = prefs.getString(KEY_HISTORY_JSON, null)
    if (raw == null) {
      _historyFlow.value = emptyList()
      return
    }

    val list = mutableListOf<HistoryEntry>()
    val seenSeriesPortalKeys = mutableSetOf<String>()
    var selfHealedAnyPortal = false
    try {
      val jsonArray = JSONArray(raw)
      for (i in 0 until jsonArray.length()) {
        val obj = jsonArray.getJSONObject(i)
        val declaredPortal = StreamingPortal.fromId(obj.optString("portal", obj.optString("portalId", StreamingPortal.TOP_CINEMA.id)))
        val rawUrl = obj.optString("url", obj.optString("watchUrl", "")).trim()
        // Strictly ignore Trakt-only entries that have no local watchUrl so Continue Watching never triggers search
        if (rawUrl.isBlank()) continue
        val isTraktCrossDeviceUrl = rawUrl.startsWith("trakt://", ignoreCase = true)
        val prePortal = if (isTraktCrossDeviceUrl) declaredPortal else resolveCanonicalPortal(rawUrl, declaredPortal)
        val sanitizedUrl = if (isTraktCrossDeviceUrl) rawUrl else StreamingPortal.sanitizePortalWatchUrl(rawUrl, prePortal)
        if (sanitizedUrl.isBlank()) continue
        val urlLowerForPurge = sanitizedUrl.lowercase()
        val rawTitleForPurge = obj.optString("title", "").trim().lowercase()
        if (!isTraktCrossDeviceUrl && (
            DeadUrlSanitizer.isDeadPortalUrl(sanitizedUrl) ||
              urlLowerForPurge.contains("/contact") ||
              urlLowerForPurge.contains("/privacy") ||
              urlLowerForPurge.contains("/dmca") ||
              urlLowerForPurge.contains("/terms") ||
              urlLowerForPurge.contains("/about") ||
              urlLowerForPurge.contains("/request") ||
              urlLowerForPurge.contains("/login") ||
              urlLowerForPurge.contains("/register") ||
              rawTitleForPurge.contains("اتصل بنا") ||
              rawTitleForPurge.contains("التواصل والطلبات") ||
              rawTitleForPurge.contains("سياسة الخصوصية") ||
              rawTitleForPurge.contains("من نحن") ||
              rawTitleForPurge.contains("الشروط والأحكام")
            )
        ) {
          selfHealedAnyPortal = true
          continue
        }
        val portal = if (isTraktCrossDeviceUrl) declaredPortal else resolveCanonicalPortal(sanitizedUrl, prePortal)
        if (!isTraktCrossDeviceUrl && portal != declaredPortal) {
          selfHealedAnyPortal = true
        }
        val rawTitle = obj.optString("title", "")
        val storedSeason = obj.optInt("seasonNumber", obj.optInt("season", 0))
        val storedEpisode = obj.optInt("episodeNumber", obj.optInt("episode", 0))
        val storedIsSeries = obj.optBoolean("isSeries", false)

        // Strip legacy corrupt S01E01 / season=1, episode=1 tags from any saved movie entry
        // (e.g., title/URL containing فيلم or /movie/ like "فيلم Proxies 2026")
        val looksLikeMovie = isLegacyOrObviousMovie(rawTitle = rawTitle, watchUrl = sanitizedUrl)

        val parsedInfo = if (!looksLikeMovie && (storedSeason <= 0 || storedEpisode <= 0)) {
          SearchAndSubtitlesService.formatStandardizedEpisodeInfo(
            seriesTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawTitle),
            pageTitle = rawTitle,
            lastSearchQuery = "",
            watchPageUrl = if (isTraktCrossDeviceUrl) "" else sanitizedUrl,
            embedUrl = "",
            serverName = "",
            isSeriesHint = storedIsSeries || storedSeason > 0 || storedEpisode > 0,
            selectedSeasonHint = storedSeason,
            currentEpisodeHint = storedEpisode
          )
        } else {
          null
        }

        val resolvedIsSeries = !looksLikeMovie && (storedIsSeries || (parsedInfo?.isSeries == true) || storedSeason > 0 || storedEpisode > 0)
        val resolvedSeason = if (resolvedIsSeries) (if (storedSeason > 0) storedSeason else (parsedInfo?.seasonNumber ?: 0)) else 0
        val resolvedEpisode = if (resolvedIsSeries) (if (storedEpisode > 0) storedEpisode else (parsedInfo?.episodeNumber ?: 0)) else 0
        if (looksLikeMovie && (storedIsSeries || storedSeason > 0 || storedEpisode > 0)) {
          selfHealedAnyPortal = true
        }
        val strippedRaw = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawTitle).ifBlank { rawTitle }
        val cleanTitle = sanitizeRealMediaTitle(
          candidateTitle = strippedRaw,
          fallbackHint = parsedInfo?.cleanTitle.orEmpty(),
          watchUrl = if (isTraktCrossDeviceUrl) "" else sanitizedUrl
        ).ifBlank { strippedRaw }

        if (resolvedIsSeries) {
          // Cross-portal unified deduplication: one single Continue Watching card per series
          val showKey = buildNormalizedContentKey(cleanTitle, null, null, isSeries = false)
          if (showKey.isNotBlank() && !seenSeriesPortalKeys.add(showKey)) {
            continue
          }
        }

        list.add(
          HistoryEntry(
            id = obj.optString("id", UUID.randomUUID().toString()),
            title = cleanTitle,
            url = sanitizedUrl,
            portal = portal,
            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
            seasonNumber = resolvedSeason,
            episodeNumber = resolvedEpisode,
            isSeries = resolvedIsSeries,
            serverName = obj.optString("serverName", ""),
            serverIndex = obj.optInt("serverIndex", -1),
            serverEmbedUrl = obj.optString("serverEmbedUrl", ""),
            qualityId = obj.optString("qualityId", ""),
            positionMs = obj.optLong("positionMs", 0L),
            durationMs = obj.optLong("durationMs", 0L),
            fromTraktSync = obj.optBoolean("fromTraktSync", false),
            traktPlaybackId = obj.optLong("traktPlaybackId", 0L),
            traktProgressPercent = obj.optDouble("traktProgressPercent", 0.0).toFloat(),
            traktRuntimeMinutes = obj.optInt("traktRuntimeMinutes", 0)
          )
        )
      }
    } catch (_: Exception) {}
    _historyFlow.value = list
    if (selfHealedAnyPortal && list.isNotEmpty()) {
      saveHistory(list)
    }
  }

  @Synchronized
  fun removeMovieFromContinueWatching(title: String, watchUrl: String = "") {
    val updated = removeMovieFromHistoryList(_historyFlow.value, title, watchUrl)
    if (updated.size != _historyFlow.value.size) {
      AppDiagnosticsLogger.log(
        "CONTINUE_WRITE",
        "[CONTINUE_WRITE] action=remove source=player title='$title' s=0 e=0 pos=0 dur=0 reason=movie_removed"
      )
      saveHistory(updated)
    }
  }

  @Synchronized
  fun advanceHistoryToNextEpisode(
    showTitle: String,
    currentSeason: Int,
    currentEpisode: Int,
    nextSeason: Int = currentSeason,
    nextEpisode: Int = currentEpisode + 1,
    nextEpUrl: String = "",
    portal: StreamingPortal? = null
  ) {
    if (showTitle.isBlank() || currentEpisode <= 0 || nextEpisode <= 0) return
    val baseKey = buildNormalizedContentKey(showTitle, null, null, isSeries = false)
    if (baseKey.isBlank()) return
    val current = _historyFlow.value.toMutableList()
    val idx = current.indexOfFirst { entry ->
      val entryBase = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(entry.title).ifBlank { entry.title }
      buildNormalizedContentKey(entryBase, null, null, isSeries = false) == baseKey
    }
    if (idx >= 0) {
      val prev = current[idx]
      val updatedUrl = nextEpUrl.trim().takeIf { it.startsWith("http", ignoreCase = true) } ?: prev.url
      val (nextUrlSeason, nextUrlEp) = EgyBestClient.parseSeasonEpisodeFromUrl(updatedUrl)
      current[idx] = prev.copy(
        url = updatedUrl,
        portal = portal ?: prev.portal,
        seasonNumber = (nextUrlSeason?.takeIf { it > 0 } ?: nextSeason).coerceAtLeast(1),
        episodeNumber = (nextUrlEp?.takeIf { it > 0 } ?: nextEpisode).coerceAtLeast(1),
        isSeries = true,
        positionMs = 0L,
        durationMs = 0L,
        traktProgressPercent = 0f,
        fromTraktSync = false,
        timestamp = System.currentTimeMillis()
      )
      saveHistory(current)
    }
  }

  private fun saveHistory(list: List<HistoryEntry>) {
    val validList = list.filter { it.url.isNotBlank() }.toList()
    _historyFlow.value = validList
    diskWriteScope.launch {
      val jsonArray = JSONArray()
      for (item in validList) {
        val obj = JSONObject().apply {
          put("id", item.id)
          put("title", item.title)
          put("url", item.url)
          put("watchUrl", item.url)
          put("portal", item.portal.id)
          put("portalId", item.portal.id)
          put("timestamp", item.timestamp)
          put("seasonNumber", item.seasonNumber)
          put("season", item.seasonNumber)
          put("episodeNumber", item.episodeNumber)
          put("episode", item.episodeNumber)
          put("isSeries", item.isSeries)
          put("serverName", item.serverName)
          put("serverIndex", item.serverIndex)
          put("serverEmbedUrl", item.serverEmbedUrl)
          put("qualityId", item.qualityId)
          put("positionMs", item.positionMs)
          put("durationMs", item.durationMs)
          put("fromTraktSync", item.fromTraktSync)
          put("traktPlaybackId", item.traktPlaybackId)
          put("traktProgressPercent", item.traktProgressPercent.toDouble())
          put("traktRuntimeMinutes", item.traktRuntimeMinutes)
        }
        jsonArray.put(obj)
      }
      prefs.edit().putString(KEY_HISTORY_JSON, jsonArray.toString()).apply()
    }
  }

  fun loadSearchHistory(): List<SearchHistoryEntry> {
    val rawJson = prefs.getString(KEY_SEARCH_HISTORY_JSON, "[]") ?: "[]"
    val list = mutableListOf<SearchHistoryEntry>()
    try {
      val arr = JSONArray(rawJson)
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val q = obj.optString("query", "").trim()
        val ts = obj.optLong("ts", 0L)
        val portal = obj.optString("portal", "")
        val mediaType = obj.optString("mediaType", "")
        if (q.isNotBlank()) {
          list.add(SearchHistoryEntry(query = q, ts = ts, portal = portal, mediaType = mediaType))
        }
      }
    } catch (_: Exception) {}
    val sorted = list.sortedByDescending { it.ts }
    _searchHistoryFlow.value = sorted
    AppDiagnosticsLogger.log(
      "SearchHistory",
      "[SEARCH_HISTORY] size=${sorted.size} top='${sorted.firstOrNull()?.query ?: "none"}'"
    )
    return sorted
  }

  fun getSearchHistory(): List<SearchHistoryEntry> = _searchHistoryFlow.value

  private fun saveSearchHistoryInternal(items: List<SearchHistoryEntry>) {
    val snapshot = items.toList()
    _searchHistoryFlow.value = snapshot
    diskWriteScope.launch {
      val arr = JSONArray()
      for (item in snapshot) {
        val obj = JSONObject()
        obj.put("query", item.query)
        obj.put("ts", item.ts)
        obj.put("portal", item.portal)
        obj.put("mediaType", item.mediaType)
        arr.put(obj)
      }
      prefs.edit().putString(KEY_SEARCH_HISTORY_JSON, arr.toString()).apply()
    }
    AppDiagnosticsLogger.log(
      "SearchHistory",
      "[SEARCH_HISTORY] size=${snapshot.size} top='${snapshot.firstOrNull()?.query ?: "none"}'"
    )
  }

  fun addSearchHistory(query: String, portal: String? = null, mediaType: String? = null) {
    val clean = query.trim()
    if (clean.isBlank()) return
    val current = _searchHistoryFlow.value.toMutableList()
    current.removeAll { it.query.equals(clean, ignoreCase = true) }
    current.add(
      0,
      SearchHistoryEntry(
        query = clean,
        ts = System.currentTimeMillis(),
        portal = portal.orEmpty(),
        mediaType = mediaType.orEmpty()
      )
    )
    val capped = current.take(50)
    saveSearchHistoryInternal(capped)
  }

  fun deleteSearchHistoryEntry(query: String) {
    val clean = query.trim()
    val current = _searchHistoryFlow.value.toMutableList()
    current.removeAll { it.query.equals(clean, ignoreCase = true) }
    saveSearchHistoryInternal(current)
  }

  fun clearSearchHistory() {
    saveSearchHistoryInternal(emptyList())
  }

  fun getGitHubRepo(): String {
    val saved = prefs.getString(KEY_GITHUB_REPO, DEFAULT_GITHUB_REPO) ?: DEFAULT_GITHUB_REPO
    return if (saved.equals("Savant47/cinema-tv", ignoreCase = true) || saved.isBlank()) {
      DEFAULT_GITHUB_REPO
    } else {
      saved
    }
  }

  fun setGitHubRepo(repo: String) {
    prefs.edit().putString(KEY_GITHUB_REPO, repo.trim()).apply()
  }

  fun getGitHubToken(): String {
    return prefs.getString(KEY_GITHUB_TOKEN, "") ?: ""
  }

  fun setGitHubToken(token: String) {
    prefs.edit().putString(KEY_GITHUB_TOKEN, token.trim()).apply()
  }

  /**
   * Exports all user data (history, bookmarks, display mode, portal configs) to a backup JSON string.
   */
  fun exportUserDataJson(): String {
    val root = JSONObject()
    root.put("version", 2)
    root.put("timestamp", System.currentTimeMillis())
    root.put("bookmarks", prefs.getString(KEY_BOOKMARKS_JSON, "[]"))
    root.put("history", prefs.getString(KEY_HISTORY_JSON, "[]"))
    root.put("playback_progress", prefs.getString(KEY_PLAYBACK_PROGRESS_JSON, "[]"))
    root.put("show_overrides", prefs.getString(KEY_SHOW_OVERRIDES_JSON, "{}"))
    root.put("display_mode", prefs.getString(KEY_DISPLAY_MODE, AppDisplayMode.MOBILE.name))
    root.put("active_portal", prefs.getString(KEY_ACTIVE_PORTAL, StreamingPortal.TOP_CINEMA.id))
    root.put("github_repo", getGitHubRepo())
    root.put("preferred_video_quality", getPreferredQuality())
    root.put("video_resize_mode", getVideoResizeMode())
    val sub = getSubtitleStyle()
    root.put("sub_text_color", sub.textColorArgb)
    root.put("sub_bg_color", sub.backgroundColorArgb)
    root.put("sub_font_size", sub.fontSizeSp.toDouble())
    root.put("sub_bottom_offset", sub.bottomOffsetDp)
    root.put("sub_edge_style", sub.edgeStyle.id)
    root.put("sub_sync_offset", sub.syncOffsetMs)
    root.put("watched_episodes", prefs.getString(KEY_WATCHED_EPISODES_JSON, "[]"))
    root.put("up_next_queue", prefs.getString(KEY_UP_NEXT_JSON, "[]"))
    root.put("audio_boost_percent", getAudioBoostPercent())
    root.put("strict_iframe_sandbox", isStrictIframeSandboxEnabled())
    root.put("blocked_ads_count", _blockedAdsCountFlow.value)
    root.put("search_history", prefs.getString(KEY_SEARCH_HISTORY_JSON, "[]"))
    root.put("show_browser_tab", _showBrowserTabFlow.value)
    root.put("show_trakt_tab", _showTraktTabFlow.value)
    root.put("show_matches_tab", _showMatchesTabFlow.value)
    return root.toString(2)
  }

  /**
   * Restores user data from a backup JSON string if needed.
   */
  fun restoreUserDataJson(jsonString: String): Boolean {
    return try {
      val root = JSONObject(jsonString)
      val editor = prefs.edit()
      if (root.has("bookmarks")) editor.putString(KEY_BOOKMARKS_JSON, root.getString("bookmarks"))
      if (root.has("history")) editor.putString(KEY_HISTORY_JSON, root.getString("history"))
      if (root.has("playback_progress")) editor.putString(KEY_PLAYBACK_PROGRESS_JSON, root.getString("playback_progress"))
      if (root.has("show_overrides")) editor.putString(KEY_SHOW_OVERRIDES_JSON, root.getString("show_overrides"))
      if (root.has("display_mode")) editor.putString(KEY_DISPLAY_MODE, root.getString("display_mode"))
      if (root.has("active_portal")) editor.putString(KEY_ACTIVE_PORTAL, root.getString("active_portal"))
      if (root.has("github_repo")) editor.putString(KEY_GITHUB_REPO, root.getString("github_repo"))
      if (root.has("preferred_video_quality")) editor.putString(KEY_PREFERRED_VIDEO_QUALITY, normalizeQualityId(root.getString("preferred_video_quality")))
      if (root.has("video_resize_mode")) editor.putString(KEY_VIDEO_RESIZE_MODE, normalizeVideoResizeMode(root.getString("video_resize_mode")))
      if (root.has("sub_text_color")) editor.putLong(KEY_SUB_TEXT_COLOR, root.getLong("sub_text_color"))
      if (root.has("sub_bg_color")) editor.putLong(KEY_SUB_BG_COLOR, root.getLong("sub_bg_color"))
      if (root.has("sub_font_size")) editor.putFloat(KEY_SUB_FONT_SIZE, root.getDouble("sub_font_size").toFloat())
      if (root.has("sub_bottom_offset")) editor.putInt(KEY_SUB_BOTTOM_OFFSET, root.getInt("sub_bottom_offset"))
      if (root.has("sub_edge_style")) editor.putString(KEY_SUB_EDGE_STYLE, root.getString("sub_edge_style"))
      if (root.has("sub_sync_offset")) editor.putLong(KEY_SUB_SYNC_OFFSET, root.getLong("sub_sync_offset"))
      if (root.has("watched_episodes")) editor.putString(KEY_WATCHED_EPISODES_JSON, root.getString("watched_episodes"))
      if (root.has("up_next_queue")) editor.putString(KEY_UP_NEXT_JSON, root.getString("up_next_queue"))
      if (root.has("audio_boost_percent")) editor.putInt(KEY_AUDIO_BOOST_PERCENT, root.getInt("audio_boost_percent").coerceIn(0, 400))
      if (root.has("strict_iframe_sandbox")) editor.putBoolean(KEY_STRICT_IFRAME_SANDBOX, root.getBoolean("strict_iframe_sandbox"))
      if (root.has("blocked_ads_count")) editor.putInt(KEY_BLOCKED_ADS_COUNT, root.getInt("blocked_ads_count").coerceAtLeast(0))
      if (root.has("search_history")) editor.putString(KEY_SEARCH_HISTORY_JSON, root.getString("search_history"))
      if (root.has("show_browser_tab")) editor.putBoolean(KEY_SHOW_BROWSER_TAB, root.getBoolean("show_browser_tab"))
      if (root.has("show_trakt_tab")) editor.putBoolean(KEY_SHOW_TRAKT_TAB, root.getBoolean("show_trakt_tab"))
      if (root.has("show_matches_tab")) editor.putBoolean(KEY_SHOW_MATCHES_TAB, root.getBoolean("show_matches_tab"))
      editor.commit()
      loadBookmarks()
      loadHistory()
      loadSearchHistory()
      loadDisplayMode()
      loadSubtitleStyle()
      loadPreferredQuality()
      loadVideoResizeMode()
      loadWatchedEpisodes()
      loadUpNextQueue()
      _audioBoostPercentFlow.value = prefs.getInt(KEY_AUDIO_BOOST_PERCENT, 100).coerceIn(0, 400)
      _strictIframeSandboxFlow.value = prefs.getBoolean(KEY_STRICT_IFRAME_SANDBOX, true)
      _blockedAdsCountFlow.value = prefs.getInt(KEY_BLOCKED_ADS_COUNT, 0).coerceAtLeast(0)
      _showBrowserTabFlow.value = prefs.getBoolean(KEY_SHOW_BROWSER_TAB, true)
      _showTraktTabFlow.value = prefs.getBoolean(KEY_SHOW_TRAKT_TAB, true)
      _showMatchesTabFlow.value = prefs.getBoolean(KEY_SHOW_MATCHES_TAB, true)
      true
    } catch (_: Exception) {
      false
    }
  }

  companion object {
    const val ADMIN_PASSWORD = "ahayabasharya89a"

    fun verifyAdminPassword(input: String): Boolean {
      return input.trim() == ADMIN_PASSWORD
    }

    fun buildEpisodeWatchedKey(showTitle: String, seasonNumber: Int, episodeNumber: Int): String {
      if (showTitle.isBlank() || episodeNumber <= 0) return ""
      return buildNormalizedContentKey(
        rawTitle = showTitle,
        seasonNumber = seasonNumber.coerceAtLeast(1),
        episodeNumber = episodeNumber.coerceAtLeast(1),
        isSeries = true
      )
    }

    private const val KEY_BOOKMARKS_JSON = "bookmarks_json"
    private const val KEY_HISTORY_JSON = "history_json"
    private const val KEY_SEARCH_HISTORY_JSON = "search_history_json_v1"
    private const val KEY_PLAYBACK_PROGRESS_JSON = "playback_progress_json_v1"
    private const val KEY_DISPLAY_MODE = "display_mode"
    private const val KEY_HAS_SELECTED_MODE = "has_selected_asser_browser_mode_v2"
    private const val KEY_CONTROL_MODE = "control_mode"
    private const val KEY_ACTIVE_PORTAL = "active_portal"
    private const val KEY_REMOTE_PORTALS_JSON = "remote_worker_portals_json_v1"
    private const val BUILTIN_REMOTE_PORTAL_COUNT = 3
    private const val KEY_AD_BLOCK = "ad_block_enabled"
    private const val KEY_ADGUARD_DNS = "adguard_dns_enabled"
    private const val KEY_STRICT_POPUP_BLOCKER = "strict_popup_blocker_enabled"
    private const val KEY_STRICT_IFRAME_SANDBOX = "strict_iframe_sandbox_enabled_v1"
    private const val KEY_BLOCKED_ADS_COUNT = "blocked_ads_count_v1"
    private const val KEY_AUDIO_BOOST_PERCENT = "audio_boost_percent_v1"
    private const val KEY_WATCHED_EPISODES_JSON = "watched_episodes_json_v1"
    private const val LEGACY_KEY_UP_NEXT_JSON = "up_next_queue_json_v1"
    private const val KEY_UP_NEXT_JSON = "trakt_up_next_cache_v2"
    private const val KEY_TRAKT_CLIENT_ID = "trakt_client_id_v2"
    private const val KEY_TRAKT_CLIENT_SECRET = "trakt_client_secret_v2"
    private const val KEY_TRAKT_ACCESS_TOKEN = "trakt_access_token_v2"
    private const val KEY_TRAKT_REFRESH_TOKEN = "trakt_refresh_token_v2"
    private const val KEY_TRAKT_TOKEN_EXPIRES_AT_MS = "trakt_token_expires_at_ms_v2"
    private const val KEY_TRAKT_USERNAME = "trakt_username_v1"
    private const val KEY_TRAKT_LAST_SYNC_MS = "trakt_last_sync_ms_v1"
    private const val KEY_TRAKT_CALENDAR_JSON = "trakt_calendar_json_v2"
    private const val KEY_TRAKT_WATCHLIST_JSON = "trakt_watchlist_json_v2"
    private const val KEY_TRAKT_EXCLUDED_SHOWS_JSON = "trakt_excluded_shows_json_v1"
    private const val KEY_TRAKT_PLAYBACK_PROGRESS_JSON = "trakt_playback_progress_json_v1"
    private const val KEY_GITHUB_REPO = "github_repo_slug"
    private const val KEY_GITHUB_TOKEN = "github_pat_token"
    private const val KEY_SUB_TEXT_COLOR = "subtitle_text_color_argb"
    private const val KEY_SUB_BG_COLOR = "subtitle_bg_color_argb"
    private const val KEY_SUB_FONT_SIZE = "subtitle_font_size_sp"
    private const val KEY_SUB_BOTTOM_OFFSET = "subtitle_bottom_offset_dp"
    private const val KEY_SUB_EDGE_STYLE = "subtitle_edge_style_v1"
    private const val KEY_SUB_SYNC_OFFSET = "subtitle_sync_offset_ms"
    private const val KEY_PREFERRED_VIDEO_QUALITY = "preferred_video_quality_v1"
    private const val KEY_AUTO_PLAY_NEXT_EPISODE = "auto_play_next_episode_enabled"
    private const val KEY_CLEAR_SUBTITLE_ON_EPISODE_CHANGE = "clear_subtitle_on_episode_change_v1"
    private const val KEY_VIDEO_RESIZE_MODE = "video_resize_mode_v1"
    private const val KEY_LIGHTWEIGHT_MODE = "lightweight_mode_v1"
    private const val KEY_CLOUD_WORKER_ENABLED = "cloud_worker_enabled"
    private const val KEY_SHOW_BROWSER_TAB = "show_browser_tab_v1"
    private const val KEY_SHOW_TRAKT_TAB = "show_trakt_tab_v1"
    private const val KEY_SHOW_MATCHES_TAB = "show_matches_tab_v1"
    private const val KEY_SHOW_OVERRIDES_JSON = "show_server_quality_overrides_v1"
    private const val KEY_AD_BLOCK_DOMAINS_JSON = "ad_block_domains_json_v1"
    private const val KEY_SPORTS_SOURCES_JSON = "sports_sources_json_v1"
    private const val KEY_SPORTS_SOURCES_SCHEMA_VERSION = "sports_sources_schema_version"
    private const val SPORTS_SOURCES_SCHEMA_VERSION = 3
    private const val KEY_SPORTS_PREFERRED_QUALITY = "sports_preferred_quality_v1"
    private const val KEY_SPORTS_PREFERRED_LANG = "sports_preferred_lang_v1"
    private const val KEY_SHOW_CLOCK = "show_clock_v1"
    private const val KEY_CLOCK_24H = "clock_use_24h_v1"
    private const val KEY_SHOW_WEATHER = "show_weather_v1"
    private const val KEY_WEATHER_FAHRENHEIT = "weather_use_fahrenheit_v1"
    private const val KEY_SELECTED_CITY_ID = "selected_city_id_v1"
    private const val KEY_PRAYER_MASTER_ENABLED = "prayer_master_enabled_v1"
    private const val KEY_PRAYER_AUTO_PAUSE = "prayer_auto_pause_v1"
    private const val KEY_PRAYER_PAUSE_MINUTES = "prayer_pause_minutes_v1"
    private const val KEY_PRAYER_SOUND_ENABLED = "prayer_sound_enabled_v1"
    private const val KEY_PRAYER_SHOW_COUNTDOWN = "prayer_show_countdown_v1"
    private const val KEY_PRAYER_SHOW_KAHF_SHORTCUT = "prayer_show_kahf_shortcut_v1"
    private const val KEY_NEWS_TICKER_MODE = "news_ticker_mode_v1"
    private const val KEY_NEWS_TICKER_DAILY_DIGEST = "news_ticker_daily_digest_v1"
    private const val KEY_NEWS_TICKER_SPEED = "news_ticker_speed_v1"
    const val NEWS_MODE_OFF = "OFF"
    const val NEWS_MODE_HOME_ONLY = "HOME_ONLY"
    const val NEWS_MODE_HOME_AND_PLAYER = "HOME_AND_PLAYER"
    const val NEWS_SPEED_SLOW = "SLOW"
    const val NEWS_SPEED_MEDIUM = "MEDIUM"
    const val NEWS_SPEED_FAST = "FAST"
    const val QUALITY_LOWEST = "lowest"
    const val QUALITY_AUTO = "auto"
    const val RESIZE_MODE_FILL = "fill"
    const val RESIZE_MODE_STRETCH = "stretch"
    const val RESIZE_MODE_FIT = "fit"
    const val RESIZE_MODE_ZOOM = "zoom"
    const val DEFAULT_GITHUB_REPO = "savant47/Apk-apps"

    fun isGenericPortalOrAppTitle(rawTitle: String?): Boolean {
      val clean = rawTitle
        ?.trim()
        ?.lowercase()
        ?.replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?: return true
      if (clean.isBlank()) return true
      if (clean.startsWith("http ") || clean.startsWith("https ") || clean.startsWith("www ")) return true
      val genericNames = setOf(
        "fasel",
        "fasel hd",
        "faselhd",
        "faselhd cc",
        "فاصل",
        "فاصل اعلاني",
        "فاصل إعلاني",
        "topcinema",
        "top cinema",
        "توب سينما",
        "akwam",
        "اكوام",
        "أكوام",
        "ووتش سيريز",
        "laroza",
        "لاروزا",
        "asser tv",
        "assertv",
        "just a moment",
        "cloudflare"
      )
      return genericNames.contains(clean)
    }

    fun extractReadableTitleFromWatchUrl(watchUrl: String): String {
      if (watchUrl.isBlank()) return ""
      return try {
        val decoded = java.net.URLDecoder.decode(watchUrl, "UTF-8")
        val path = java.net.URI(decoded.replace(" ", "%20")).path ?: decoded
        val segments = path.split("/")
          .map { it.trim() }
          .filter {
            it.isNotBlank() &&
              !it.equals("movies", ignoreCase = true) &&
              !it.equals("movie", ignoreCase = true) &&
              !it.equals("series", ignoreCase = true) &&
              !it.equals("seasons", ignoreCase = true) &&
              !it.equals("season", ignoreCase = true) &&
              !it.equals("episodes", ignoreCase = true) &&
              !it.equals("episode", ignoreCase = true) &&
              !it.equals("watch", ignoreCase = true) &&
              !it.equals("tv", ignoreCase = true) &&
              !it.equals("anime", ignoreCase = true) &&
              !it.equals("recent_series", ignoreCase = true) &&
              !it.all { ch -> ch.isDigit() }
          }
        val slug = segments.lastOrNull() ?: return ""
        val unencoded = java.net.URLDecoder.decode(slug, "UTF-8")
          .replace('-', ' ')
          .replace('_', ' ')
          .replace(Regex("\\s+"), " ")
          .trim()
        val stripped = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(unencoded).trim()
        val candidate = stripped.ifBlank { unencoded }
        if (isGenericPortalOrAppTitle(candidate)) "" else candidate
      } catch (_: Exception) {
        ""
      }
    }

    fun stripPortalMediaLabels(raw: String): String {
      if (raw.isBlank()) return ""
      var cleaned = raw.trim()
      // Strip leading Arabic/English media prefixes ("مسلسل", "فيلم", "مشاهدة", "تحميل", "انمي")
      val leadingPrefixRegex = Regex("""^\s*(?:مشاهدة|مشاهده|تحميل|مسلسل|فيلم|انمي|أنمي|انيمي|أنيمي|movie|series|anime)\s+""", RegexOption.IGNORE_CASE)
      while (leadingPrefixRegex.containsMatchIn(cleaned)) {
        cleaned = cleaned.replace(leadingPrefixRegex, "").trim()
      }
      // Strip trailing season/episode/language labels
      cleaned = cleaned
        .replace(Regex("""\s+(?:الموسم|موسم)\s+.*$"""), "")
        .replace(Regex("""\s+(?:الحلقة|الحلقه|حلقة|حلقه)\s+.*$"""), "")
        .replace(Regex("""\s+(?:مترجم|مترجمة|مترجمه|مدبلج|مدبلجة|مدبلجه|كامل|كاملة|اون\s*لاين|اونلاين).*$"""), "")
        .trim()
      return cleaned
    }

    fun sanitizeRealMediaTitle(
      rawTitle: String? = null,
      watchUrl: String = "",
      fallbackTitle: String = "",
      candidateTitle: String? = null,
      fallbackHint: String = ""
    ): String {
      val primary = (rawTitle?.takeIf { it.isNotBlank() } ?: candidateTitle)?.trim().orEmpty()
      val strippedPrimary = stripPortalMediaLabels(
        SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(primary)
      ).trim()
      if (strippedPrimary.isNotBlank() && !isGenericPortalOrAppTitle(strippedPrimary)) {
        return strippedPrimary
      }
      val strippedPrimaryDirect = stripPortalMediaLabels(primary)
      if (strippedPrimaryDirect.isNotBlank() && !isGenericPortalOrAppTitle(strippedPrimaryDirect)) {
        return strippedPrimaryDirect
      }
      val hint = (fallbackTitle.takeIf { it.isNotBlank() } ?: fallbackHint).trim()
      val strippedHint = stripPortalMediaLabels(
        SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(hint)
      ).trim()
      if (strippedHint.isNotBlank() && !isGenericPortalOrAppTitle(strippedHint)) {
        return strippedHint
      }
      val fromUrl = stripPortalMediaLabels(extractReadableTitleFromWatchUrl(watchUrl))
      if (fromUrl.isNotBlank() && !isGenericPortalOrAppTitle(fromUrl)) {
        return fromUrl
      }
      return ""
    }

    fun normalizeVideoResizeMode(raw: String?): String {
      return when (raw?.trim()?.lowercase()) {
        RESIZE_MODE_STRETCH, "fill_stretch" -> RESIZE_MODE_STRETCH
        RESIZE_MODE_FIT, "original" -> RESIZE_MODE_FIT
        RESIZE_MODE_ZOOM -> RESIZE_MODE_ZOOM
        RESIZE_MODE_FILL, "crop" -> RESIZE_MODE_FILL
        else -> RESIZE_MODE_FILL
      }
    }

    fun normalizeQualityId(raw: String?): String {
      val cleaned = raw?.trim()?.lowercase()?.removeSuffix("p") ?: return QUALITY_LOWEST
      return when {
        cleaned.isBlank() || cleaned == "lowest" || cleaned == "data_saver" -> QUALITY_LOWEST
        cleaned == "auto" -> QUALITY_AUTO
        cleaned.toIntOrNull() != null -> cleaned
        else -> QUALITY_LOWEST
      }
    }

    fun qualityShortLabel(qualityId: String): String {
      return when (normalizeQualityId(qualityId)) {
        QUALITY_LOWEST -> "أقل جودة (توفير الباقة)"
        QUALITY_AUTO -> "تلقائي Auto"
        else -> "${qualityId.removeSuffix("p")}p"
      }
    }

    /**
     * Builds a portal-independent, server-independent normalized content key so playback
     * progress seamlessly carries across TopCinema, EgyBest, Akwam, LaRoza, and all servers.
     * Examples:
     *   - "مسلسل VisionQuest الموسم الأول الحلقة 1 مترجم" -> "series:visionquest:s1:e1"
     *   - "VisionQuest - S1E1" -> "series:visionquest:s1:e1"
     *   - "فيلم A Talent for Murder 2026 مترجم اون لاين" -> "movie:a talent for murder"
     */
    fun buildNormalizedContentKey(
      rawTitle: String,
      seasonNumber: Int?,
      episodeNumber: Int?,
      isSeries: Boolean
    ): String {
      if (rawTitle.isBlank()) return ""
      var cleaned = rawTitle.lowercase()
        // Remove Arabic diacritics
        .replace(Regex("[\u064B-\u065F\u0670]"), "")
        // Normalize Arabic letter variants
        .replace('أ', 'ا')
        .replace('إ', 'ا')
        .replace('آ', 'ا')
        .replace('ة', 'ه')
        .replace('ى', 'ي')
        // Strip season/episode markers from title so S1E1 & "الموسم 1 الحلقة 1" yield identical base title
        .replace(Regex("\\bs\\d{1,2}\\s*e\\d{1,4}\\b"), " ")
        .replace(Regex("\\b(?:season|episode|ep|halka)\\s*\\d{1,4}\\b"), " ")
        .replace(Regex("(?:الموسم|موسم)\\s*(?:الاول|الثاني|الثالث|الرابع|الخامس|السادس|السابع|الثامن|التاسع|العاشر|\\d{1,2})"), " ")
        .replace(Regex("(?:الحلقه|حلقه)\\s*\\d{1,4}"), " ")
        // Strip years like 2024, (2026)
        .replace(Regex("\\b(?:19|20)\\d{2}\\b"), " ")
        // Strip Arabic/English boilerplate streaming words
        .replace(
          Regex("(?:^|\\s)(?:مشاهده|تحميل|فيلم|مسلسل|مترجم|مترجمه|مدبلج|مدبلجه|اون|لاين|اونلاين|كامل|كامله|والاخيره|الاخيره|بجوده|عاليه|توب|سينما|لاروزا|اكوام|أكوام|watch|online|free|hd|fhd|uhd|4k|1080p|720p|480p|web-dl|webrip|bluray|topcinema|laroza|akwam)(?=\\s|$)"),
          " "
        )
        // Keep only letters (Latin & Arabic), digits, and spaces
        .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

      if (cleaned.isBlank()) {
        cleaned = rawTitle.lowercase().replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), "").take(48)
      }
      if (cleaned.isBlank()) return ""

      return if (isSeries || (episodeNumber != null && episodeNumber > 0)) {
        val s = (seasonNumber ?: 1).coerceAtLeast(1)
        val e = (episodeNumber ?: 1).coerceAtLeast(1)
        "series:$cleaned:s$s:e$e"
      } else {
        "movie:$cleaned"
      }
    }

    /**
     * Pure conflict-resolution helper comparing local exact millisecond progress vs. Trakt synced
     * `/sync/playback` percentage by freshest timestamp (`pausedAtMs` vs `updatedAtMs`).
     */
    fun selectBestResumeHint(
      local: PlaybackProgressRecord?,
      trakt: TraktPlaybackProgressItem?
    ): ResolvedResumeHint {
      val validLocal = local?.takeIf {
        it.positionMs > 15_000L && (it.durationMs <= 0L || it.positionMs < (it.durationMs * 0.95).toLong())
      }
      val validTrakt = trakt?.takeIf { it.progressPercent in 1.0f..94.9f }

      if (validLocal == null && validTrakt == null) return ResolvedResumeHint()
      if (validLocal != null && validTrakt == null) {
        val pct = if (validLocal.durationMs > 0L) {
          ((validLocal.positionMs.toDouble() / validLocal.durationMs.toDouble()) * 100.0).toFloat()
        } else 0f
        return ResolvedResumeHint(
          positionMs = validLocal.positionMs,
          progressPercent = pct,
          fromTraktSync = false,
          updatedAtMs = validLocal.updatedAtMs
        )
      }
      if (validLocal == null && validTrakt != null) {
        val estimatedPosMs = if (validTrakt.runtimeMinutes > 0) {
          (validTrakt.runtimeMinutes.toLong() * 60_000L * (validTrakt.progressPercent / 100.0)).toLong()
        } else 0L
        return ResolvedResumeHint(
          positionMs = estimatedPosMs,
          progressPercent = validTrakt.progressPercent,
          fromTraktSync = true,
          updatedAtMs = validTrakt.pausedAtMs
        )
      }
      // Both exist: pick whichever device watched more recently (with 20s tolerance favoring local exact ms)
      val loc = validLocal!!
      val trk = validTrakt!!
      return if (trk.pausedAtMs > loc.updatedAtMs + 20_000L) {
        val estimatedPosMs = when {
          loc.durationMs > 0L -> (loc.durationMs * (trk.progressPercent / 100.0)).toLong()
          trk.runtimeMinutes > 0 -> (trk.runtimeMinutes.toLong() * 60_000L * (trk.progressPercent / 100.0)).toLong()
          else -> 0L
        }
        ResolvedResumeHint(
          positionMs = estimatedPosMs,
          progressPercent = trk.progressPercent,
          fromTraktSync = true,
          updatedAtMs = trk.pausedAtMs
        )
      } else {
        val pct = if (loc.durationMs > 0L) {
          ((loc.positionMs.toDouble() / loc.durationMs.toDouble()) * 100.0).toFloat()
        } else trk.progressPercent
        ResolvedResumeHint(
          positionMs = loc.positionMs,
          progressPercent = pct,
          fromTraktSync = false,
          updatedAtMs = loc.updatedAtMs
        )
      }
    }

    /**
     * Removes a finished movie from Continue Watching (`كمل مشاهدة`) once marked watched (>= 85% / manual / STATE_ENDED).
     */
    fun removeMovieFromHistoryList(
      existingHistory: List<HistoryEntry>,
      title: String,
      watchUrl: String = ""
    ): List<HistoryEntry> {
      val cleanUrl = watchUrl.trim()
      val baseKey = buildNormalizedContentKey(title, null, null, isSeries = false)
      return existingHistory.filterNot { entry ->
        if (cleanUrl.isNotBlank() && entry.url == cleanUrl) return@filterNot true
        if (!entry.isSeries && baseKey.isNotBlank()) {
          val entryBase = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(entry.title).ifBlank { entry.title }
          buildNormalizedContentKey(entryBase, null, null, isSeries = false) == baseKey
        } else {
          false
        }
      }
    }

    /**
     * Strict guard detecting movie entries (even legacy ones that wrongly saved S01E01).
     */
    fun isLegacyOrObviousMovie(rawTitle: String, watchUrl: String): Boolean {
      val lt = rawTitle.lowercase()
      val lu = watchUrl.lowercase()
      return lt.contains("فيلم") ||
        lu.contains("فيلم") ||
        lu.contains("/movie/") ||
        lu.contains("/movies/") ||
        lu.contains("/film/") ||
        lu.startsWith("trakt://movie/")
    }

    /**
     * Pure helper that merges Trakt paused playback items into local Continue Watching history
     * WITHOUT ever overwriting locally saved `watchUrl`, `portal`, or `serverName`.
     * Unmatched cross-device Trakt items (watched on TV while browsing on phone, or vice versa)
     * are ALSO surfaced in `كمل مشاهدة` using a `trakt://` virtual key so both devices stay in sync.
     */
    fun mergeTraktPlaybackIntoHistory(
      existingHistory: List<HistoryEntry>,
      traktItems: List<TraktPlaybackProgressItem>,
      defaultPortal: StreamingPortal = StreamingPortal.TOP_CINEMA
    ): List<HistoryEntry> {
      val result = existingHistory.filter { it.url.isNotBlank() }.toMutableList()
      for (tItem in traktItems) {
        if (tItem.progressPercent >= 85.0f) continue
        val traktBaseKey = buildNormalizedContentKey(tItem.title, null, null, isSeries = false)
        if (traktBaseKey.isBlank()) continue

        val matchIndex = result.indexOfFirst { entry ->
          val entryIsSeries = !isLegacyOrObviousMovie(entry.title, entry.url) &&
            (entry.isSeries || entry.seasonNumber > 0 || entry.episodeNumber > 0)
          if (entryIsSeries == tItem.isMovie) return@indexOfFirst false
          val entryBase = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(entry.title).ifBlank { entry.title }
          val entryKey = buildNormalizedContentKey(entryBase, null, null, isSeries = false)
          entryKey.isNotBlank() && entryKey == traktBaseKey
        }

        if (matchIndex >= 0) {
          val existing = result[matchIndex]
          val sameEpisode = tItem.isMovie ||
            (existing.seasonNumber == tItem.seasonNumber && existing.episodeNumber == tItem.episodeNumber)
          val traktIsNewer = tItem.pausedAtMs > existing.timestamp
          val resolvedTitle = if (isGenericPortalOrAppTitle(existing.title) && !isGenericPortalOrAppTitle(tItem.title)) {
            tItem.title
          } else {
            existing.title
          }

          // STRICT SEPARATION FROM TRAKT SEARCH:
          // Never clear existing.url, existing.portal, or existing.serverName!
          result[matchIndex] = existing.copy(
            title = resolvedTitle,
            url = existing.url,
            portal = existing.portal,
            serverName = existing.serverName,
            serverIndex = existing.serverIndex,
            serverEmbedUrl = existing.serverEmbedUrl,
            qualityId = existing.qualityId,
            timestamp = if (sameEpisode) maxOf(existing.timestamp, tItem.pausedAtMs) else existing.timestamp,
            fromTraktSync = sameEpisode,
            traktPlaybackId = if (sameEpisode) tItem.playbackId else existing.traktPlaybackId,
            traktProgressPercent = if (sameEpisode && (traktIsNewer || existing.traktProgressPercent <= 0f)) {
              tItem.progressPercent
            } else {
              existing.traktProgressPercent
            },
            traktRuntimeMinutes = if (tItem.runtimeMinutes > 0) tItem.runtimeMinutes else existing.traktRuntimeMinutes
          )
        } else {
          // Cross-device Continue Watching item from the other device via Trakt /sync/playback
          val virtualUrl = if (tItem.isMovie) {
            "trakt://movie/${if (tItem.traktId > 0L) tItem.traktId else tItem.playbackId}"
          } else {
            "trakt://show/${if (tItem.traktId > 0L) tItem.traktId else tItem.playbackId}/s${tItem.seasonNumber}/e${tItem.episodeNumber}"
          }
          val estimatedDurMs = if (tItem.runtimeMinutes > 0) tItem.runtimeMinutes.toLong() * 60_000L else 0L
          val estimatedPosMs = if (estimatedDurMs > 0L) {
            (estimatedDurMs * (tItem.progressPercent / 100.0)).toLong()
          } else 0L
          result.add(
            HistoryEntry(
              id = "trakt_pb_${tItem.playbackId}_${traktBaseKey.hashCode()}_${result.size}",
              title = tItem.title,
              url = virtualUrl,
              portal = defaultPortal,
              timestamp = tItem.pausedAtMs,
              seasonNumber = if (tItem.isMovie) 0 else tItem.seasonNumber.coerceAtLeast(1),
              episodeNumber = if (tItem.isMovie) 0 else tItem.episodeNumber.coerceAtLeast(1),
              isSeries = !tItem.isMovie,
              positionMs = estimatedPosMs,
              durationMs = estimatedDurMs,
              fromTraktSync = true,
              traktPlaybackId = tItem.playbackId,
              traktProgressPercent = tItem.progressPercent,
              traktRuntimeMinutes = tItem.runtimeMinutes
            )
          )
        }
        // Do NOT insert Trakt items that lack a local playback record (empty watchUrl) into Continue Watching!
      }
      return result.sortedByDescending { it.timestamp }
    }
  }
}
