package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.AppRuntimeMemoryGuard
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Persists normalized stream CDN root domain -> header mode (`useClean`):
 * - `false` = WITH_REFERER (send Referer & Origin)
 * - `true`  = CLEAN_NO_HEADERS (omit Referer & Origin)
 *
 * Pre-seeded with known host behaviors (without overwriting learned entries)
 * and updated whenever a one-shot HTTP 403/502 header-flip succeeds.
 */
object HostHeaderProfileCache {

  private const val PREFS_NAME = "host_header_profiles_prefs"
  private const val KEY_PROFILES_JSON = "host_header_profiles_json"

  private val preSeededCleanHosts = setOf(
    "firestream.to",
    "vood78.xyz"
  )

  private val preSeededRefererHosts = setOf(
    "streamruby.net",
    "vidtube.one",
    "okprimeone.site",
    "okstream.online",
    "savefiles.com",
    "updown.cam",
    "mxcontent.net",
    "cloudatacdn.com",
    "acek-cdn.com",
    "cdnz.quest"
  )

  private val multiPartSuffixes = setOf(
    "co.uk", "org.uk", "ac.uk", "com.au", "net.au",
    "com.eg", "com.sa", "com.br", "co.jp", "co.kr"
  )

  private val profilesMap = ConcurrentHashMap<String, Boolean>()

  @Volatile
  private var initializedFromPrefs = false

  private fun getPrefs(context: Context? = AppRuntimeMemoryGuard.appContext): SharedPreferences? {
    return try {
      context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    } catch (_: Throwable) {
      null
    }
  }

  private fun ensureInitialized() {
    if (initializedFromPrefs) return
    synchronized(this) {
      if (initializedFromPrefs) return
      // 1. Load persisted learned entries first so they take priority
      val prefs = getPrefs()
      val raw = prefs?.getString(KEY_PROFILES_JSON, null).orEmpty().trim()
      if (raw.isNotBlank()) {
        try {
          val obj = JSONObject(raw)
          val keys = obj.keys()
          while (keys.hasNext()) {
            val k = normalizeRootHost(keys.next())
            if (k.isNotBlank()) {
              profilesMap[k] = obj.optBoolean(k, obj.optBoolean(k, false))
            }
          }
        } catch (_: Throwable) {}
      }
      // 2. Seed known defaults ONLY if not already learned/persisted
      for (h in preSeededCleanHosts) {
        profilesMap.putIfAbsent(h, true)
      }
      for (h in preSeededRefererHosts) {
        profilesMap.putIfAbsent(h, false)
      }
      initializedFromPrefs = true
    }
  }

  fun extractHost(rawUrlOrHost: String): String {
    val trimmed = rawUrlOrHost.trim()
    if (trimmed.isBlank()) return ""
    val host = if (trimmed.contains("://")) {
      try {
        URI(trimmed).host.orEmpty()
      } catch (_: Throwable) {
        trimmed.substringAfter("://").substringBefore("/").substringBefore(":")
      }
    } else {
      trimmed.substringBefore("/").substringBefore(":")
    }
    return host.lowercase(Locale.US).removePrefix("www.").trim('.')
  }

  fun normalizeRootHost(rawUrlOrHost: String): String {
    val host = extractHost(rawUrlOrHost)
    if (host.isBlank()) return ""
    val parts = host.split('.').filter { it.isNotBlank() }
    if (parts.size <= 2) return host
    val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
    return if (lastTwo in multiPartSuffixes && parts.size >= 3) {
      "${parts[parts.size - 3]}.$lastTwo"
    } else {
      lastTwo
    }
  }

  fun shouldUseCleanHeaders(urlOrHost: String): Boolean {
    ensureInitialized()
    val exact = extractHost(urlOrHost)
    if (exact.isBlank()) return false
    profilesMap[exact]?.let { return it }
    val root = normalizeRootHost(exact)
    if (root.isNotBlank()) {
      profilesMap[root]?.let { return it }
    }
    return false
  }

  fun recordLearnedProfile(urlOrHost: String, useClean: Boolean, context: Context? = AppRuntimeMemoryGuard.appContext) {
    ensureInitialized()
    val root = normalizeRootHost(urlOrHost)
    if (root.isBlank()) return
    profilesMap[root] = useClean
    persistProfiles(context)
    AppDiagnosticsLogger.log(
      "HostProfile",
      "[HOST_PROFILE_LEARNED] host=$root useClean=$useClean mode=${if (useClean) "CLEAN_NO_HEADERS" else "WITH_REFERER"}"
    )
  }

  private fun persistProfiles(context: Context? = AppRuntimeMemoryGuard.appContext) {
    val prefs = getPrefs(context) ?: return
    try {
      val json = JSONObject()
      for ((host, clean) in profilesMap.entries.sortedBy { it.key }) {
        json.put(host, clean)
      }
      prefs.edit().putString(KEY_PROFILES_JSON, json.toString()).apply()
    } catch (_: Throwable) {}
  }
}
