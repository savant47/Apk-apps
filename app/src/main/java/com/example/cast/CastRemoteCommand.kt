package com.example.cast

import org.json.JSONObject

/**
 * Pure, unit-testable model & JSON codec for standalone Wi-Fi Remote commands (`POST /remote`).
 */
sealed class CastRemoteCommand {
  abstract fun toJsonString(): String

  data class Key(val key: CastDpadKey) : CastRemoteCommand() {
    override fun toJsonString(): String =
      JSONObject()
        .put("type", "key")
        .put("key", key.wireName)
        .toString()
  }

  data class Volume(val action: VolumeAction) : CastRemoteCommand() {
    enum class VolumeAction(val wireName: String) {
      VOL_UP("vol_up"),
      VOL_DOWN("vol_down"),
      MUTE_TOGGLE("mute_toggle");

      companion object {
        fun fromWire(raw: String?): VolumeAction? = when (raw?.trim()?.lowercase()) {
          "vol_up", "volume_up", "up" -> VOL_UP
          "vol_down", "volume_down", "down" -> VOL_DOWN
          "mute_toggle", "mute" -> MUTE_TOGGLE
          else -> null
        }
      }
    }

    override fun toJsonString(): String =
      JSONObject()
        .put("type", "volume")
        .put("action", action.wireName)
        .toString()
  }

  data class Action(
    val action: RemoteAction,
    val query: String = ""
  ) : CastRemoteCommand() {
    enum class RemoteAction(val wireName: String) {
      GO_HOME("go_home"),
      OPEN_SEARCH("open_search"),
      OPEN_SETTINGS("open_settings"),
      OPEN_EPISODES("open_episodes");

      companion object {
        fun fromWire(raw: String?): RemoteAction? = when (raw?.trim()?.lowercase()) {
          "go_home", "home" -> GO_HOME
          "open_search", "search" -> OPEN_SEARCH
          "open_settings", "settings" -> OPEN_SETTINGS
          "open_episodes", "episodes" -> OPEN_EPISODES
          else -> null
        }
      }
    }

    override fun toJsonString(): String =
      JSONObject()
        .put("type", "action")
        .put("action", action.wireName)
        .apply {
          if (query.isNotBlank()) put("query", query.trim())
        }
        .toString()
  }

  companion object {
    fun fromJsonString(raw: String): CastRemoteCommand? {
      val json = try {
        JSONObject(raw)
      } catch (_: Throwable) {
        return null
      }
      return when (json.optString("type", "").trim().lowercase()) {
        "key" -> {
          val k = CastDpadKey.fromWire(json.optString("key", "")) ?: return null
          Key(k)
        }
        "volume" -> {
          val v = Volume.VolumeAction.fromWire(json.optString("action", "")) ?: return null
          Volume(v)
        }
        "action" -> {
          val a = Action.RemoteAction.fromWire(json.optString("action", "")) ?: return null
          val q = json.optString("query", "").trim()
          Action(a, q)
        }
        else -> null
      }
    }
  }
}
