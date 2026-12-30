package com.example.cast

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object CastProtocol {
  const val UDP_DISCOVERY_PORT = 47891
  const val HTTP_SERVER_PORT = 47892
  const val DISCOVER_PREFIX = "ASSER_TV_DISCOVER|"
  const val HEADER_ACCOUNT_TOKEN = "X-Account-Token"
  const val MAX_HTTP_BODY_BYTES = 256 * 1024
  const val MAX_UDP_PACKET_BYTES = 4096
  const val MAX_CAST_EPISODES = 60
}

data class CastDeviceInfo(
  val deviceName: String,
  val ip: String,
  val port: Int = CastProtocol.HTTP_SERVER_PORT,
  val accountToken: String,
  val nowPlaying: String = "",
  val lastSeenMs: Long = System.currentTimeMillis()
) {
  val endpointKey: String get() = "$ip:$port"
}

data class CastPlaybackStatus(
  val deviceName: String = "",
  val ip: String = "",
  val port: Int = CastProtocol.HTTP_SERVER_PORT,
  val accountToken: String = "",
  val maskedEmail: String = "",
  val isPlaying: Boolean = false,
  val title: String = "",
  val mediaUrl: String = "",
  val positionMs: Long = 0L,
  val durationMs: Long = 0L,
  val volumePercent: Int = 0,
  val isMuted: Boolean = false,
  // Rich native TV playback telemetry for Phone Remote Controller & Continue Watching mirror
  val watchPageUrl: String = "",
  val portalId: String = "",
  val mediaType: String = "",
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  val activeServerName: String = "",
  val activeServerIndex: Int = -1,
  val availableServers: List<CastAlternativeServer> = emptyList(),
  val selectedQuality: String = "",
  val detectedQualities: List<String> = emptyList(),
  val hasNextEpisode: Boolean = false,
  val nextEpisodeTitle: String = "",
  val isWatched: Boolean = false,
  val subtitleLabel: String = "",
  val isRecovering: Boolean = false,
  val recoveryStatusMessage: String = ""
)

data class CastSeasonSummary(
  val seasonNumber: Int = 1,
  val title: String = "",
  val url: String = ""
)

data class CastAlternativeServer(
  val name: String = "",
  val embedUrl: String = "",
  val isDirectEmbed: Boolean = true,
  val directStreamUrl: String = ""
)

data class CastEpisodeSummary(
  val number: Int,
  val title: String = "",
  val url: String = "",
  val seasonNumber: Int = 0
)

/**
 * Primary LAN Cast contract: true Link-Handover (`watchPageUrl` + metadata + IDs + preferred server + resume pos).
 * `mediaUrl` is optional/empty so the phone never needs to open WebView or scrape IP-bound URLs first.
 */
data class CastPlayRequest(
  val mediaUrl: String = "",
  val title: String = "",
  val posterUrl: String = "",
  val refererUrl: String = "",
  val userAgent: String = "",
  val headers: Map<String, String> = emptyMap(),
  val subtitleUrl: String = "",
  val startPositionMs: Long = 0L,
  val isLive: Boolean = false,
  val watchPageUrl: String = "",
  val portalId: String = "",
  val serverName: String = "",
  val selectedServerIndex: Int = -1,
  val alternativeServers: List<CastAlternativeServer> = emptyList(),
  val selectedQuality: String = "",
  // Autonomous TV hand-off continuity fields (all optional for backward compatibility)
  val mediaType: String = "",
  val seriesTitle: String = "",
  val seasonNumber: Int = 0,
  val episodeNumber: Int = 0,
  val episodes: List<CastEpisodeSummary> = emptyList(),
  val nextEpisodeUrl: String = "",
  val nextEpisodeTitle: String = "",
  // True link-handover metadata fields
  val traktId: Long = 0L,
  val tmdbId: Long = 0L,
  val preferredServerName: String = "",
  val resumePositionMs: Long = 0L
) {
  val effectivePreferredServerName: String
    get() = preferredServerName.ifBlank { serverName }

  val effectiveResumePositionMs: Long
    get() = maxOf(resumePositionMs, startPositionMs).coerceAtLeast(0L)

  val isWatchLinkHandover: Boolean
    get() = watchPageUrl.startsWith("http://", ignoreCase = true) ||
      watchPageUrl.startsWith("https://", ignoreCase = true)
}

enum class CastControlAction(val wireName: String) {
  PLAY_PAUSE("play_pause"),
  SEEK_FORWARD("seek_forward"),
  SEEK_BACKWARD("seek_backward"),
  SEEK_TO("seek_to"),
  VOLUME_UP("volume_up"),
  VOLUME_DOWN("volume_down"),
  MUTE("mute"),
  STOP("stop"),
  SELECT_SERVER("select_server"),
  SELECT_QUALITY("select_quality"),
  NEXT_EPISODE("next_episode"),
  MARK_WATCHED("mark_watched"),
  TOGGLE_SUBTITLES("toggle_subtitles"),
  GO_HOME("go_home"),
  OPEN_SEARCH("open_search"),
  OPEN_SETTINGS("open_settings"),
  OPEN_EPISODES("open_episodes");

  companion object {
    fun fromWire(raw: String?): CastControlAction? {
      val clean = raw?.trim()?.lowercase().orEmpty()
      return values().firstOrNull { it.wireName == clean }
    }
  }
}

enum class CastDpadKey(val wireName: String) {
  UP("up"),
  DOWN("down"),
  LEFT("left"),
  RIGHT("right"),
  CENTER("center"),
  BACK("back"),
  HOME("home");

  companion object {
    fun fromWire(raw: String?): CastDpadKey? {
      return when (raw?.trim()?.lowercase()) {
        "up", "dpad_up", "keycode_dpad_up" -> UP
        "down", "dpad_down", "keycode_dpad_down" -> DOWN
        "left", "dpad_left", "keycode_dpad_left" -> LEFT
        "right", "dpad_right", "keycode_dpad_right" -> RIGHT
        "center", "ok", "enter", "dpad_center", "keycode_dpad_center" -> CENTER
        "back", "keycode_back" -> BACK
        "home", "keycode_home" -> HOME
        else -> null
      }
    }
  }
}

sealed class CastApiResult {
  data class Success(val message: String = "ok") : CastApiResult()
  data class Error(val message: String, val statusCode: Int = 0) : CastApiResult()
}

class CastPreferences(context: Context) {
  private val appContext = context.applicationContext
  private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private val _linkEmailFlow = MutableStateFlow(prefs.getString(KEY_LINK_EMAIL, "").orEmpty())
  val linkEmailFlow: StateFlow<String> = _linkEmailFlow.asStateFlow()

  private val _receiverEnabledFlow = MutableStateFlow(
    if (prefs.contains(KEY_RECEIVER_ENABLED)) {
      prefs.getBoolean(KEY_RECEIVER_ENABLED, false)
    } else {
      CastAccountIdentity.isTvDevice(appContext)
    }
  )
  val receiverEnabledFlow: StateFlow<Boolean> = _receiverEnabledFlow.asStateFlow()

  private val _deviceNameFlow = MutableStateFlow(
    prefs.getString(KEY_DEVICE_NAME, "").orEmpty().ifBlank {
      CastAccountIdentity.getDefaultDeviceName(appContext)
    }
  )
  val deviceNameFlow: StateFlow<String> = _deviceNameFlow.asStateFlow()

  private val _lastLinkedIpFlow = MutableStateFlow(prefs.getString(KEY_LAST_LINKED_IP, "").orEmpty())
  val lastLinkedIpFlow: StateFlow<String> = _lastLinkedIpFlow.asStateFlow()

  private val _lastLinkedPortFlow = MutableStateFlow(
    prefs.getInt(KEY_LAST_LINKED_PORT, CastProtocol.HTTP_SERVER_PORT)
  )
  val lastLinkedPortFlow: StateFlow<Int> = _lastLinkedPortFlow.asStateFlow()

  private val _lastLinkedNameFlow = MutableStateFlow(prefs.getString(KEY_LAST_LINKED_NAME, "").orEmpty())
  val lastLinkedNameFlow: StateFlow<String> = _lastLinkedNameFlow.asStateFlow()

  fun setLinkEmail(rawEmail: String) {
    val clean = CastAccountIdentity.normalizeEmail(rawEmail)
    prefs.edit().putString(KEY_LINK_EMAIL, clean).apply()
    _linkEmailFlow.value = clean
  }

  fun clearLinkEmail() {
    prefs.edit().remove(KEY_LINK_EMAIL).apply()
    _linkEmailFlow.value = ""
  }

  fun setReceiverEnabled(enabled: Boolean) {
    prefs.edit().putBoolean(KEY_RECEIVER_ENABLED, enabled).commit()
    _receiverEnabledFlow.value = enabled
  }

  fun setDeviceName(rawName: String) {
    val clean = rawName.trim().ifBlank { CastAccountIdentity.getDefaultDeviceName(appContext) }
    prefs.edit().putString(KEY_DEVICE_NAME, clean).apply()
    _deviceNameFlow.value = clean
  }

  fun saveLastLinkedDevice(device: CastDeviceInfo) {
    prefs.edit()
      .putString(KEY_LAST_LINKED_IP, device.ip)
      .putInt(KEY_LAST_LINKED_PORT, device.port)
      .putString(KEY_LAST_LINKED_NAME, device.deviceName)
      .apply()
    _lastLinkedIpFlow.value = device.ip
    _lastLinkedPortFlow.value = device.port
    _lastLinkedNameFlow.value = device.deviceName
  }

  fun clearLastLinkedDevice() {
    prefs.edit()
      .remove(KEY_LAST_LINKED_IP)
      .remove(KEY_LAST_LINKED_PORT)
      .remove(KEY_LAST_LINKED_NAME)
      .apply()
    _lastLinkedIpFlow.value = ""
    _lastLinkedPortFlow.value = CastProtocol.HTTP_SERVER_PORT
    _lastLinkedNameFlow.value = ""
  }

  fun resolveActiveEmail(accountEmail: String?): String {
    val fromAuth = CastAccountIdentity.normalizeEmail(accountEmail)
    if (fromAuth.isNotEmpty()) return fromAuth
    return CastAccountIdentity.normalizeEmail(_linkEmailFlow.value)
  }

  companion object {
    private const val PREFS_NAME = "assertv_cast_prefs"
    private const val KEY_LINK_EMAIL = "cast_link_email_v1"
    private const val KEY_RECEIVER_ENABLED = "cast_receiver_enabled_v1"
    private const val KEY_DEVICE_NAME = "cast_device_name_v1"
    private const val KEY_LAST_LINKED_IP = "cast_last_linked_ip_v1"
    private const val KEY_LAST_LINKED_PORT = "cast_last_linked_port_v1"
    private const val KEY_LAST_LINKED_NAME = "cast_last_linked_name_v1"
  }
}
