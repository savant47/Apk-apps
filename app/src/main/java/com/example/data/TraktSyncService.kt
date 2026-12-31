package com.example.data

import com.example.model.StreamingPortal
import com.example.model.TraktCalendarItem
import com.example.model.TraktExcludedReason
import com.example.model.TraktExcludedShow
import com.example.model.TraktPlaybackProgressItem
import com.example.model.TraktWatchlistItem
import com.example.model.UpNextItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class TraktOAuthTokens(
  val accessToken: String,
  val refreshToken: String,
  val expiresAtMs: Long
)

sealed class TraktDeviceCodeResult {
  data class Success(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSec: Int,
    val intervalSec: Int
  ) : TraktDeviceCodeResult()

  data class Error(val message: String) : TraktDeviceCodeResult()
}

sealed class TraktTokenPollResult {
  data class Authorized(val tokens: TraktOAuthTokens) : TraktTokenPollResult()
  data object Pending : TraktTokenPollResult()
  data object SlowDown : TraktTokenPollResult()
  data object Expired : TraktTokenPollResult()
  data object Denied : TraktTokenPollResult()
  data class Error(val message: String) : TraktTokenPollResult()
}

data class TraktSyncStats(
  val totalWatchedFetched: Int = 0,
  val hiddenFilteredCount: Int = 0,
  val completedFilteredCount: Int = 0,
  val noNextEpisodeFilteredCount: Int = 0,
  val activeUpNextCount: Int = 0
)

sealed class TraktFullSyncResult {
  data class Success(
    val username: String,
    val upNextItems: List<UpNextItem>,
    val calendarItems: List<TraktCalendarItem>,
    val watchlistItems: List<TraktWatchlistItem>,
    val stats: TraktSyncStats = TraktSyncStats(),
    val watchedEpisodeKeys: Set<String> = emptySet(),
    val playbackProgressItems: List<TraktPlaybackProgressItem> = emptyList(),
    val excludedShows: List<TraktExcludedShow> = emptyList()
  ) : TraktFullSyncResult()

  data object Unauthorized : TraktFullSyncResult()
  data class Error(val message: String) : TraktFullSyncResult()
}

/**
 * Official Trakt.tv API v2 Client (OAuth Device Code Flow + Progress + Calendar + Watchlist + Scrobble/Watched Sync).
 * Runs 100% over lightweight OkHttp JSON calls — ZERO WebView, ZERO Chromium RAM overhead.
 */
class TraktSyncService {

  private val client: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .followRedirects(true)
      .connectTimeout(12, TimeUnit.SECONDS)
      .readTimeout(16, TimeUnit.SECONDS)
      .writeTimeout(12, TimeUnit.SECONDS)
      .build()
  }

  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

  private fun buildTraktRequest(
    url: String,
    clientId: String,
    accessToken: String = ""
  ): Request.Builder {
    return Request.Builder()
      .url(url)
      .header("Content-Type", "application/json")
      .header("Accept", "application/json")
      .header("trakt-api-version", "2")
      .header("trakt-api-key", clientId.trim())
      .header("User-Agent", "AsserTV/Android")
      .apply {
        if (accessToken.isNotBlank()) {
          header("Authorization", "Bearer ${accessToken.trim()}")
        }
      }
  }

  /**
   * Step 1 of Official Trakt OAuth Device Flow:
   * Requests a user activation code (`ABCD1234`) & verification URL (`https://trakt.tv/activate`).
   */
  suspend fun requestDeviceCode(clientId: String): TraktDeviceCodeResult = withContext(Dispatchers.IO) {
    val cleanClientId = clientId.trim()
    if (cleanClientId.isBlank()) {
      return@withContext TraktDeviceCodeResult.Error("يرجى إدخال Trakt Client ID أولاً")
    }
    try {
      val body = JSONObject().put("client_id", cleanClientId).toString().toRequestBody(jsonMediaType)
      val req = buildTraktRequest("$API_BASE/oauth/device/code", cleanClientId)
        .post(body)
        .build()

      client.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val errMsg = when (resp.code) {
            401, 403 -> "مفتاح Trakt Client ID غير صحيح — تأكد من نسخه بشكل كامل"
            429 -> "طلبات كثيرة مؤقتاً — انتظر ثوانٍ ثم حاول مجدداً"
            else -> "فشل توليد الكود (HTTP ${resp.code})"
          }
          return@withContext TraktDeviceCodeResult.Error(errMsg)
        }
        val obj = JSONObject(raw)
        val deviceCode = obj.optString("device_code", "").trim()
        val userCode = obj.optString("user_code", "").trim()
        val verificationUrl = obj.optString("verification_url", "https://trakt.tv/activate").trim()
        val expiresIn = obj.optInt("expires_in", 600).coerceIn(60, 1800)
        val interval = obj.optInt("interval", 5).coerceIn(3, 15)

        if (deviceCode.isBlank() || userCode.isBlank()) {
          return@withContext TraktDeviceCodeResult.Error("استجابة غير مكتملة من Trakt")
        }
        AppDiagnosticsLogger.log("TraktAPI", "Generated official Trakt device code successfully")
        TraktDeviceCodeResult.Success(
          deviceCode = deviceCode,
          userCode = userCode,
          verificationUrl = verificationUrl,
          expiresInSec = expiresIn,
          intervalSec = interval
        )
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "Device code error: ${e.message}", isError = true)
      TraktDeviceCodeResult.Error("تعذر الاتصال بـ Trakt: ${e.message ?: "تحقق من الإنترنت"}")
    }
  }

  /**
   * Step 2 of Official Trakt OAuth Device Flow:
   * Polls until the user enters the code at trakt.tv/activate and approves access.
   */
  suspend fun pollDeviceToken(
    clientId: String,
    clientSecret: String,
    deviceCode: String
  ): TraktTokenPollResult = withContext(Dispatchers.IO) {
    try {
      val cleanId = clientId.trim()
      val cleanSecret = clientSecret.trim()
      val payloadObj = JSONObject()
        .put("code", deviceCode.trim())
        .put("client_id", cleanId)
      if (cleanSecret.isNotBlank() && cleanSecret != cleanId) {
        payloadObj.put("client_secret", cleanSecret)
      }
      val payload = payloadObj
        .toString()
        .toRequestBody(jsonMediaType)

      val req = buildTraktRequest("$API_BASE/oauth/device/token", clientId)
        .post(payload)
        .build()

      client.newCall(req).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        when (resp.code) {
          200 -> {
            val obj = JSONObject(raw)
            val accessToken = obj.optString("access_token", "").trim()
            val refreshToken = obj.optString("refresh_token", "").trim()
            val expiresInSec = obj.optLong("expires_in", 7_776_000L) // ~90 days default
            val expiresAtMs = System.currentTimeMillis() + (expiresInSec * 1000L)
            if (accessToken.isBlank()) {
              TraktTokenPollResult.Error("لم يتم استلام رمز الوصول من Trakt")
            } else {
              AppDiagnosticsLogger.log("TraktAPI", "Trakt OAuth Device authorization succeeded")
              TraktTokenPollResult.Authorized(
                TraktOAuthTokens(
                  accessToken = accessToken,
                  refreshToken = refreshToken,
                  expiresAtMs = expiresAtMs
                )
              )
            }
          }
          400 -> TraktTokenPollResult.Pending
          404, 410 -> TraktTokenPollResult.Expired
          409 -> TraktTokenPollResult.Expired
          418 -> TraktTokenPollResult.Denied
          429 -> TraktTokenPollResult.SlowDown
          401, 403 -> TraktTokenPollResult.Error("تأكد من صحة Client ID و Client Secret")
          else -> TraktTokenPollResult.Error("خطأ أثناء التحقق (HTTP ${resp.code})")
        }
      }
    } catch (e: Exception) {
      TraktTokenPollResult.Error(e.message ?: "خطأ في الشبكة")
    }
  }

  /**
   * Refreshes an expired Trakt OAuth access_token silently using the stored refresh_token.
   */
  suspend fun refreshAccessToken(
    clientId: String,
    clientSecret: String,
    refreshToken: String
  ): TraktOAuthTokens? = withContext(Dispatchers.IO) {
    val cleanId = clientId.trim()
    val cleanSecret = clientSecret.trim()
    if (cleanId.isBlank() || refreshToken.isBlank()) return@withContext null
    try {
      val payloadObj = JSONObject()
        .put("refresh_token", refreshToken.trim())
        .put("client_id", cleanId)
        .put("redirect_uri", REDIRECT_URI_OOB)
        .put("grant_type", "refresh_token")
      if (cleanSecret.isNotBlank() && cleanSecret != cleanId) {
        payloadObj.put("client_secret", cleanSecret)
      }
      val payload = payloadObj
        .toString()
        .toRequestBody(jsonMediaType)

      val req = buildTraktRequest("$API_BASE/oauth/token", clientId)
        .post(payload)
        .build()

      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext null
        val obj = JSONObject(resp.body?.string().orEmpty())
        val access = obj.optString("access_token", "").trim()
        val refresh = obj.optString("refresh_token", refreshToken).trim()
        val expiresInSec = obj.optLong("expires_in", 7_776_000L)
        if (access.isBlank()) null
        else TraktOAuthTokens(access, refresh, System.currentTimeMillis() + expiresInSec * 1000L)
      }
    } catch (_: Exception) {
      null
    }
  }

  /**
   * Fetches the authenticated user's real Trakt username via GET /users/settings.
   */
  suspend fun fetchUserProfile(clientId: String, accessToken: String): String = withContext(Dispatchers.IO) {
    try {
      val req = buildTraktRequest("$API_BASE/users/settings", clientId, accessToken).get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext ""
        val obj = JSONObject(resp.body?.string().orEmpty())
        val user = obj.optJSONObject("user")
        user?.optString("username", "").orEmpty().trim()
          .ifBlank { user?.optString("name", "").orEmpty().trim() }
      }
    } catch (_: Exception) {
      ""
    }
  }

  /**
   * Parses Trakt ISO-8601 UTC timestamps (e.g. "2026-11-26T18:20:00.000Z") into epoch milliseconds.
   */
  private fun parseIsoUtcMs(iso: String): Long {
    val clean = iso.trim()
    if (clean.isBlank()) return 0L
    val patterns = listOf(
      "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
      "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )
    for (p in patterns) {
      try {
        val sdf = SimpleDateFormat(p, Locale.US).apply {
          timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val parsed = sdf.parse(clean)
        if (parsed != null) return parsed.time
      } catch (_: Exception) {}
    }
    return 0L
  }

  /**
   * Fetches Trakt show IDs explicitly hidden or dropped at the show level (`type == "show"`).
   */
  private fun fetchHiddenShowIds(clientId: String, accessToken: String): Set<Long> {
    val hidden = mutableSetOf<Long>()
    val endpoints = listOf(
      "$API_BASE/users/hidden/progress_watched?type=show&limit=100",
      "$API_BASE/users/hidden/dropped?type=show&limit=100"
    )
    for (url in endpoints) {
      try {
        val req = buildTraktRequest(url, clientId, accessToken).get().build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use
          val arr = JSONArray(resp.body?.string().orEmpty().ifBlank { "[]" })
          for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val type = item.optString("type", "show")
            if (type == "show" && !item.has("season")) {
              val id = item.optJSONObject("show")?.optJSONObject("ids")?.optLong("trakt", 0L) ?: 0L
              if (id > 0L) hidden.add(id)
            }
          }
        }
      } catch (_: Exception) {}
    }
    return hidden
  }

  private data class RawUpNextProgress(
    val traktShowId: Long,
    val tmdbId: Int,
    val year: String,
    val slug: String,
    val imdbId: String,
    val showTitle: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val firstAiredIso: String,
    val lastWatchedAtIso: String,
    val epTraktId: String,
    val watchedCount: Int,
    val airedCount: Int,
    val sortTimestampMs: Long
  )

  private sealed class ProgressCheckOutcome {
    data class Active(val progress: RawUpNextProgress) : ProgressCheckOutcome()
    data class FilteredCompleted(val excluded: TraktExcludedShow) : ProgressCheckOutcome()
    data class FilteredNoNextEpisode(val excluded: TraktExcludedShow?) : ProgressCheckOutcome()
    data class Failed(val reason: String) : ProgressCheckOutcome()
  }

  private sealed class PaginatedEndpointOutcome {
    data class Success(val items: List<JSONObject>) : PaginatedEndpointOutcome()
    data object NotFound : PaginatedEndpointOutcome()
    data object Unauthorized : PaginatedEndpointOutcome()
    data class Error(val message: String) : PaginatedEndpointOutcome()
  }

  /**
   * Paginates a Trakt progress endpoint (`extended=full&page=1&limit=100`, `page=2`, ...)
   * until an empty array comes back.
   */
  private fun fetchPaginatedTraktArray(
    endpointPath: String,
    clientId: String,
    accessToken: String
  ): PaginatedEndpointOutcome {
    val allItems = mutableListOf<JSONObject>()
    var page = 1
    val limit = 100
    while (page <= 50) {
      val sep = if (endpointPath.contains("?")) "&" else "?"
      val url = "$API_BASE$endpointPath${sep}extended=full&page=$page&limit=$limit"
      val req = buildTraktRequest(url, clientId, accessToken).get().build()
      client.newCall(req).execute().use { resp ->
        when (resp.code) {
          401, 403 -> return PaginatedEndpointOutcome.Unauthorized
          404 -> return if (page == 1) PaginatedEndpointOutcome.NotFound else PaginatedEndpointOutcome.Success(allItems)
        }
        if (!resp.isSuccessful) {
          return PaginatedEndpointOutcome.Error("تعذر جلب التقدم من Trakt (HTTP ${resp.code})")
        }
        val bodyStr = resp.body?.string().orEmpty().trim()
        if (bodyStr.isBlank()) {
          return PaginatedEndpointOutcome.Success(allItems)
        }
        val arr = JSONArray(bodyStr)
        if (arr.length() == 0) {
          return PaginatedEndpointOutcome.Success(allItems)
        }
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          allItems.add(obj)
        }
        val pageCountHeader = resp.header("X-Pagination-Page-Count")?.trim()?.toIntOrNull()
        if (pageCountHeader != null && page >= pageCountHeader) {
          return PaginatedEndpointOutcome.Success(allItems)
        }
        if (pageCountHeader == null && arr.length() < limit) {
          return PaginatedEndpointOutcome.Success(allItems)
        }
      }
      page++
    }
    return PaginatedEndpointOutcome.Success(allItems)
  }

  /**
   * Parses a single `{ show, progress }` entry strictly according to rules:
   * - Uses ONLY `progress.next_episode` (`season`, `number`, `title`, `first_aired`).
   * - Uses `progress.aired` and `progress.completed` directly for the counters.
   * - Uses `progress.last_watched_at` for the "last watched" label and sorting.
   * - Drops every item whose `progress.next_episode` is null.
   * - Drops every item whose `next_episode.first_aired` is null/blank or in the future (`firstAiredMs > nowMs`).
   * - Drops every item where `progress.completed <= 0` or `progress.completed >= progress.aired`.
   */
  private fun parseStrictUpNextEntry(
    showObj: JSONObject,
    progressObj: JSONObject,
    fallbackLastWatchedIso: String,
    nowMs: Long,
    watchedEpisodeKeys: MutableSet<String>?
  ): ProgressCheckOutcome {
    val ids = showObj.optJSONObject("ids") ?: return ProgressCheckOutcome.FilteredNoNextEpisode(null)
    val traktShowId = ids.optLong("trakt", 0L)
    val tmdbId = ids.optInt("tmdb", 0)
    val year = showObj.optInt("year", 0).takeIf { it > 0 }?.toString().orEmpty()
    val showTitle = showObj.optString("title", "").trim()
    if (traktShowId <= 0L || showTitle.isBlank()) {
      return ProgressCheckOutcome.FilteredNoNextEpisode(null)
    }
    val slug = ids.optString("slug", "").trim()
    val imdbId = ids.optString("imdb", "").trim()

    val aired = progressObj.optInt("aired", 0)
    val completed = progressObj.optInt("completed", 0)

    // Record completed episodes for local watched checkmarks if seasons array is present
    val seasonsArr = progressObj.optJSONArray("seasons")
    if (watchedEpisodeKeys != null && seasonsArr != null) {
      for (si in 0 until seasonsArr.length()) {
        val sObj = seasonsArr.optJSONObject(si) ?: continue
        val sNum = sObj.optInt("number", 0)
        if (sNum <= 0) continue
        val epsArr = sObj.optJSONArray("episodes") ?: continue
        for (ei in 0 until epsArr.length()) {
          val eObj = epsArr.optJSONObject(ei) ?: continue
          if (eObj.optBoolean("completed", false) || !eObj.has("completed")) {
            val eNum = eObj.optInt("number", 0)
            if (eNum > 0) {
              val key = TvPreferencesRepository.buildEpisodeWatchedKey(showTitle, sNum, eNum)
              if (key.isNotBlank()) watchedEpisodeKeys.add(key)
            }
          }
        }
      }
    }

    // Rule 5: A show the user has not watched a single episode of must not appear; completed shows must not appear
    if (completed <= 0 || aired <= 0 || completed >= aired) {
      val dropReason = TraktWatchPolicy.classifyUpNextDropReason(
        aired = aired,
        completed = completed,
        hasNextEpisode = progressObj.optJSONObject("next_episode") != null,
        nextEpisodeFirstAiredIso = "",
        firstAiredMs = 0L,
        nowMs = nowMs
      ) ?: "completed_ge_aired"
      AppDiagnosticsLogger.log(
        "UPNEXT_DROP",
        "[UPNEXT_DROP] show='$showTitle' reason=$dropReason aired=$aired completed=$completed next_episode=${progressObj.optJSONObject("next_episode")?.let { "S${it.optInt("season")}E${it.optInt("number")}" } ?: "null"}"
      )
      return ProgressCheckOutcome.FilteredCompleted(
        TraktExcludedShow(
          traktShowId = traktShowId,
          showTitle = showTitle,
          reason = TraktExcludedReason.COMPLETED,
          watchedCount = completed,
          airedCount = aired
        )
      )
    }

    // Rule 3 & Rule 4: Use ONLY progress.next_episode; drop if null or if first_aired is null or in the future
    val nextEp = progressObj.optJSONObject("next_episode")
      ?: run {
        AppDiagnosticsLogger.log(
          "UPNEXT_DROP",
          "[UPNEXT_DROP] show='$showTitle' reason=next_episode_null aired=$aired completed=$completed next_episode=null"
        )
        return ProgressCheckOutcome.FilteredNoNextEpisode(
          TraktExcludedShow(
            traktShowId = traktShowId,
            showTitle = showTitle,
            reason = TraktExcludedReason.NO_AIRED_NEXT_EPISODE,
            watchedCount = completed,
            airedCount = aired
          )
        )
      }

    val season = nextEp.optInt("season", 0)
    val number = nextEp.optInt("number", 0)
    if (season <= 0 || number <= 0) {
      AppDiagnosticsLogger.log(
        "UPNEXT_DROP",
        "[UPNEXT_DROP] show='$showTitle' reason=next_episode_invalid aired=$aired completed=$completed next_episode=S${season}E${number}"
      )
      return ProgressCheckOutcome.FilteredNoNextEpisode(
        TraktExcludedShow(
          traktShowId = traktShowId,
          showTitle = showTitle,
          reason = TraktExcludedReason.NO_AIRED_NEXT_EPISODE,
          watchedCount = completed,
          airedCount = aired
        )
      )
    }

    val rawFirstAired = nextEp.optString("first_aired", "").trim()
    val firstAiredIso = if (rawFirstAired.equals("null", ignoreCase = true)) "" else rawFirstAired
    val firstAiredMs = parseIsoUtcMs(firstAiredIso)
    if (firstAiredIso.isBlank() || firstAiredMs <= 0L || firstAiredMs > nowMs) {
      // Unaired or unknown-air-date episode — must NEVER appear
      val nextLabel = "S%02dE%02d".format(Locale.US, season, number)
      val dropReason = TraktWatchPolicy.classifyUpNextDropReason(
        aired = aired,
        completed = completed,
        hasNextEpisode = true,
        nextEpisodeFirstAiredIso = firstAiredIso,
        firstAiredMs = firstAiredMs,
        nowMs = nowMs
      ) ?: "first_aired_missing"
      AppDiagnosticsLogger.log(
        "UPNEXT_DROP",
        "[UPNEXT_DROP] show='$showTitle' reason=$dropReason aired=$aired completed=$completed next_episode=$nextLabel first_aired=${firstAiredIso.ifBlank { "null" }}"
      )
      return ProgressCheckOutcome.FilteredNoNextEpisode(
        TraktExcludedShow(
          traktShowId = traktShowId,
          showTitle = showTitle,
          reason = TraktExcludedReason.NO_AIRED_NEXT_EPISODE,
          watchedCount = completed,
          airedCount = aired,
          nextEpisodeLabel = nextLabel,
          nextFirstAiredIso = firstAiredIso
        )
      )
    }

    val rawTitle = nextEp.optString("title", "").trim()
    val epTitle = if (rawTitle.equals("null", ignoreCase = true)) "" else rawTitle
    val epTraktId = nextEp.optJSONObject("ids")?.optLong("trakt", 0L)
      ?.takeIf { it > 0L }?.toString().orEmpty()

    val rawLastWatched = progressObj.optString("last_watched_at", "").trim()
      .takeUnless { it.isBlank() || it.equals("null", ignoreCase = true) }
      ?: fallbackLastWatchedIso
    val lastWatchedAtIso = if (rawLastWatched.equals("null", ignoreCase = true)) "" else rawLastWatched
    val lastWatchedMs = parseIsoUtcMs(lastWatchedAtIso)

    return ProgressCheckOutcome.Active(
      RawUpNextProgress(
        traktShowId = traktShowId,
        tmdbId = tmdbId,
        year = year,
        slug = slug,
        imdbId = imdbId,
        showTitle = showTitle,
        seasonNumber = season,
        episodeNumber = number,
        episodeTitle = epTitle,
        firstAiredIso = firstAiredIso,
        lastWatchedAtIso = lastWatchedAtIso,
        epTraktId = epTraktId,
        watchedCount = completed,
        airedCount = aired,
        sortTimestampMs = lastWatchedMs
      )
    )
  }

  /**
   * Fetches a single show's `{ progress }` object from `GET /shows/{id}/progress/watched?hidden=false&specials=false&count_specials=false&extended=full`
   * and applies `parseStrictUpNextEntry`.
   */
  private suspend fun fetchShowProgressOutcome(
    clientId: String,
    accessToken: String,
    showObj: JSONObject,
    fallbackLastWatchedIso: String,
    nowMs: Long,
    watchedEpisodeKeys: MutableSet<String>?
  ): ProgressCheckOutcome {
    val traktId = showObj.optJSONObject("ids")?.optLong("trakt", 0L) ?: 0L
    val cachedTitle = showObj.optString("title", "").trim()
    if (traktId <= 0L) return ProgressCheckOutcome.FilteredNoNextEpisode(null)
    val sortTimestampMs = parseIsoUtcMs(fallbackLastWatchedIso)
    val cachedCompleted = verifiedCompletedShowsCache[traktId]
    if (sortTimestampMs > 0L && cachedCompleted != null && cachedCompleted.first == sortTimestampMs) {
      return ProgressCheckOutcome.FilteredCompleted(cachedCompleted.second)
    }

    val url = "$API_BASE/shows/$traktId/progress/watched?hidden=false&specials=false&count_specials=false&extended=full"
    for (attempt in 0..3) {
      try {
        val req = buildTraktRequest(url, clientId, accessToken).get().build()
        var retryAfterSec = 0L
        val statusAndBody = client.newCall(req).execute().use { resp ->
          retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull() ?: 0L
          resp.code to resp.body?.string().orEmpty()
        }
        val code = statusAndBody.first
        val body = statusAndBody.second
        if ((code == 429 || code in 500..599) && attempt < 3) {
          val waitMs = if (retryAfterSec > 0L) (retryAfterSec * 1000L).coerceAtMost(5000L) else (1000L * (attempt + 1))
          kotlinx.coroutines.delay(waitMs)
          continue
        }
        if (code !in 200..299 || body.isBlank()) {
          return ProgressCheckOutcome.Failed("HTTP $code")
        }

        val progressObj = JSONObject(body)
        val outcome = parseStrictUpNextEntry(
          showObj = showObj,
          progressObj = progressObj,
          fallbackLastWatchedIso = fallbackLastWatchedIso,
          nowMs = nowMs,
          watchedEpisodeKeys = watchedEpisodeKeys
        )
        when (outcome) {
          is ProgressCheckOutcome.Active -> verifiedCompletedShowsCache.remove(traktId)
          is ProgressCheckOutcome.FilteredCompleted -> {
            val aired = progressObj.optInt("aired", 0)
            val completed = progressObj.optInt("completed", 0)
            if (sortTimestampMs > 0L && aired > 0 && completed >= aired) {
              verifiedCompletedShowsCache[traktId] = sortTimestampMs to outcome.excluded.copy(
                showTitle = outcome.excluded.showTitle.ifBlank { cachedTitle }
              )
            }
          }
          else -> {}
        }
        return outcome
      } catch (e: Exception) {
        if (attempt < 3) {
          kotlinx.coroutines.delay(800L * (attempt + 1))
          continue
        }
        return ProgressCheckOutcome.Failed(e.message ?: "Network error")
      }
    }
    return ProgressCheckOutcome.Failed("Timeout")
  }

  /**
   * Invalidates the 10-minute in-memory Up Next cache so the next sync fetches immediately from Trakt.
   */
  fun invalidateUpNextCache() {
    cachedUpNextResult = null
    cachedUpNextToken = ""
    cachedUpNextTimestampMs = 0L
  }

  /**
   * Rewritten Next to Watch synchronization driven strictly by Trakt's own up-next progress:
   * 1. Calls `GET https://api.trakt.tv/sync/progress/up_next?extended=full&page={page}&limit=100` until empty array.
   * 2. If `/sync/progress/up_next` returns 404, falls back to `GET https://api.trakt.tv/sync/progress/watched?extended=full&page={page}&limit=100`
   *    (and if 404 or missing embedded `progress`, resolves each watched show's `progress` via `/shows/{id}/progress/watched?extended=full`).
   * 3. Uses `progress.next_episode` (`season`, `number`, `title`, `first_aired`), `progress.aired`, `progress.completed`, and `progress.last_watched_at`.
   * 4. Drops every item whose `progress.next_episode` is null or whose `next_episode.first_aired` is null or in the future.
   * 5. Never adds any show not in this response or with 0 watched episodes.
   * 6. Sorts by `progress.last_watched_at` descending.
   * 7. Caches the response for 10 minutes and refreshes immediately after marking an episode watched.
   */
  suspend fun syncFullAccountData(
    clientId: String,
    accessToken: String,
    forceRefresh: Boolean = false
  ): TraktFullSyncResult = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank()) {
      return@withContext TraktFullSyncResult.Unauthorized
    }

    val nowMs = System.currentTimeMillis()
    val cached = cachedUpNextResult
    if (
      !forceRefresh &&
      cached != null &&
      cachedUpNextToken == accessToken &&
      (nowMs - cachedUpNextTimestampMs) in 0 until UP_NEXT_CACHE_TTL_MS
    ) {
      AppDiagnosticsLogger.log("TraktAPI", "Returning 10-min cached Trakt Up Next list (${cached.upNextItems.size} items)")
      return@withContext cached
    }

    try {
      coroutineScope {
        val usernameDeferred = async { fetchUserProfile(clientId, accessToken) }
        val hiddenIdsDeferred = async { fetchHiddenShowIds(clientId, accessToken) }
        val playbackProgressDeferred = async { fetchPlaybackProgress(clientId, accessToken) }

        // Step 1: Call GET /sync/progress/up_next?extended=full&page=1&limit=100 (looping pages until empty array)
        var sourceEndpoint = "/sync/progress/up_next"
        var pageOutcome = fetchPaginatedTraktArray("/sync/progress/up_next", clientId, accessToken)

        // Step 9: If /sync/progress/up_next returns 404, fall back to GET /sync/progress/watched with extended=full
        if (pageOutcome is PaginatedEndpointOutcome.NotFound) {
          sourceEndpoint = "/sync/progress/watched"
          pageOutcome = fetchPaginatedTraktArray("/sync/progress/watched", clientId, accessToken)
        }

        // If /sync/progress/watched also returns 404 on this Trakt host, fetch /sync/watched/shows and resolve each show's progress object
        if (pageOutcome is PaginatedEndpointOutcome.NotFound) {
          sourceEndpoint = "/sync/watched/shows"
          pageOutcome = fetchPaginatedTraktArray("/sync/watched/shows", clientId, accessToken)
        }

        val entryObjects = when (val res = pageOutcome) {
          is PaginatedEndpointOutcome.Unauthorized -> return@coroutineScope TraktFullSyncResult.Unauthorized
          is PaginatedEndpointOutcome.Error -> return@coroutineScope TraktFullSyncResult.Error(res.message)
          is PaginatedEndpointOutcome.NotFound -> return@coroutineScope TraktFullSyncResult.Error("تعذر العثور على نقطة مزامنة التقدم في Trakt (HTTP 404)")
          is PaginatedEndpointOutcome.Success -> res.items
        }

        val hiddenShowIds = hiddenIdsDeferred.await()
        val totalWatchedFetched = entryObjects.size
        var hiddenFilteredCount = 0
        var completedFilteredCount = 0
        var noNextEpisodeFilteredCount = 0

        val seenIds = mutableSetOf<Long>()
        val watchedEpisodeKeys = ConcurrentHashMap.newKeySet<String>()
        val directOutcomes = mutableListOf<ProgressCheckOutcome>()
        val needsShowProgressFetch = mutableListOf<Pair<JSONObject, String>>()
        val excludedShowsList = mutableListOf<TraktExcludedShow>()

        for (entry in entryObjects) {
          val showObj = entry.optJSONObject("show") ?: continue
          val ids = showObj.optJSONObject("ids") ?: continue
          val traktId = ids.optLong("trakt", 0L)
          val title = showObj.optString("title", "").trim()
          if (traktId <= 0L || title.isBlank() || !seenIds.add(traktId)) continue

          if (hiddenShowIds.contains(traktId)) {
            hiddenFilteredCount++
            excludedShowsList.add(
              TraktExcludedShow(
                traktShowId = traktId,
                showTitle = title,
                reason = TraktExcludedReason.HIDDEN_ON_TRAKT
              )
            )
            continue
          }

          val fallbackLastWatched = entry.optString("last_watched_at", "").trim()
            .ifBlank { entry.optString("last_updated_at", "").trim() }

          // Record any watched episodes present on the entry itself
          val entrySeasons = entry.optJSONArray("seasons")
          if (entrySeasons != null) {
            for (si in 0 until entrySeasons.length()) {
              val sObj = entrySeasons.optJSONObject(si) ?: continue
              val sNum = sObj.optInt("number", 0)
              if (sNum <= 0) continue
              val eps = sObj.optJSONArray("episodes") ?: continue
              for (ei in 0 until eps.length()) {
                val eObj = eps.optJSONObject(ei) ?: continue
                if (!eObj.has("completed") || eObj.optBoolean("completed", false)) {
                  val epNum = eObj.optInt("number", 0)
                  if (epNum > 0) {
                    val key = TvPreferencesRepository.buildEpisodeWatchedKey(title, sNum, epNum)
                    if (key.isNotBlank()) watchedEpisodeKeys.add(key)
                  }
                }
              }
            }
          }

          val embeddedProgress = entry.optJSONObject("progress")
            ?: entry.takeIf { it.has("next_episode") || (it.has("aired") && it.has("completed")) }

          if (embeddedProgress != null) {
            directOutcomes.add(
              parseStrictUpNextEntry(
                showObj = showObj,
                progressObj = embeddedProgress,
                fallbackLastWatchedIso = fallbackLastWatched,
                nowMs = nowMs,
                watchedEpisodeKeys = watchedEpisodeKeys
              )
            )
          } else {
            needsShowProgressFetch.add(showObj to fallbackLastWatched)
          }
        }

        val isLowRamDevice = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.N_MR1
        val progressSemaphore = Semaphore(if (isLowRamDevice) 4 else 8)
        val fetchedOutcomes = needsShowProgressFetch.map { (showObj, fallbackIso) ->
          async {
            progressSemaphore.withPermit {
              fetchShowProgressOutcome(
                clientId = clientId,
                accessToken = accessToken,
                showObj = showObj,
                fallbackLastWatchedIso = fallbackIso,
                nowMs = nowMs,
                watchedEpisodeKeys = watchedEpisodeKeys
              )
            }
          }
        }.awaitAll()

        val allOutcomes = directOutcomes + fetchedOutcomes
        val rawResults = mutableListOf<RawUpNextProgress>()
        var networkFailures = 0

        for (outcome in allOutcomes) {
          when (outcome) {
            is ProgressCheckOutcome.Active -> rawResults.add(outcome.progress)
            is ProgressCheckOutcome.FilteredCompleted -> {
              completedFilteredCount++
              excludedShowsList.add(outcome.excluded)
            }
            is ProgressCheckOutcome.FilteredNoNextEpisode -> {
              noNextEpisodeFilteredCount++
              outcome.excluded?.let { excludedShowsList.add(it) }
            }
            is ProgressCheckOutcome.Failed -> networkFailures++
          }
        }

        if (allOutcomes.isNotEmpty() && rawResults.isEmpty() && networkFailures > 0) {
          return@coroutineScope TraktFullSyncResult.Error("تعذر جلب تفاصيل الحلقات القادمة من Trakt — يرجى إعادة المحاولة")
        }

        // Rule 6: Sort by progress.last_watched_at descending
        val orderedRaw = rawResults.sortedByDescending { it.sortTimestampMs }

        val posterSemaphore = Semaphore(if (isLowRamDevice) 3 else 6)
        val baseNowMs = System.currentTimeMillis()
        val upNextItems = orderedRaw.mapIndexed { idx, raw ->
          async {
            val poster = posterSemaphore.withPermit {
              resolveShowPoster(raw.imdbId, raw.showTitle)
            }
            UpNextItem(
              id = "trakt_${raw.traktShowId}",
              seriesKey = TvPreferencesRepository.buildNormalizedContentKey(raw.showTitle, null, null, isSeries = false),
              showTitle = raw.showTitle,
              seasonNumber = raw.seasonNumber,
              episodeNumber = raw.episodeNumber,
              episodeTitle = raw.episodeTitle,
              firstAiredIso = raw.firstAiredIso,
              lastWatchedAtIso = raw.lastWatchedAtIso,
              lastWatchedAtMs = raw.sortTimestampMs,
              posterUrl = poster,
              watchedCount = raw.watchedCount,
              totalCount = raw.airedCount,
              traktSlug = raw.slug,
              traktShowId = raw.traktShowId,
              tmdbId = raw.tmdbId,
              year = raw.year,
              imdbId = raw.imdbId,
              traktEpisodeUrl = if (raw.slug.isNotBlank()) "https://trakt.tv/shows/${raw.slug}/seasons/${raw.seasonNumber}/episodes/${raw.episodeNumber}" else "",
              traktEpisodeId = raw.epTraktId,
              fromTrakt = true,
              preferredPortal = StreamingPortal.TOP_CINEMA,
              updatedAtMs = baseNowMs - (idx * 1000L)
            )
          }
        }.awaitAll()

        val username = usernameDeferred.await()
        val playbackProgressItems = playbackProgressDeferred.await()
        val stats = TraktSyncStats(
          totalWatchedFetched = totalWatchedFetched,
          hiddenFilteredCount = hiddenFilteredCount,
          completedFilteredCount = completedFilteredCount,
          noNextEpisodeFilteredCount = noNextEpisodeFilteredCount,
          activeUpNextCount = upNextItems.size
        )

        AppDiagnosticsLogger.log(
          "TraktAPI",
          "Synced Trakt @$username via $sourceEndpoint: fetched=$totalWatchedFetched, filteredCompleted=$completedFilteredCount, filteredHidden=$hiddenFilteredCount, filteredNoNextEp=$noNextEpisodeFilteredCount -> activeUpNext=${upNextItems.size}, playbackPaused=${playbackProgressItems.size}"
        )

        val successResult = TraktFullSyncResult.Success(
          username = username,
          upNextItems = upNextItems,
          calendarItems = emptyList(),
          watchlistItems = emptyList(),
          stats = stats,
          watchedEpisodeKeys = watchedEpisodeKeys,
          playbackProgressItems = playbackProgressItems,
          excludedShows = excludedShowsList.distinctBy { "${it.traktShowId}|${it.showTitle.lowercase(Locale.US)}" }
        )
        cachedUpNextResult = successResult
        cachedUpNextToken = accessToken
        cachedUpNextTimestampMs = System.currentTimeMillis()
        successResult
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "Full sync error: ${e.message}", isError = true)
      TraktFullSyncResult.Error("خطأ في المزامنة مع Trakt: ${e.message ?: "تحقق من الاتصال"}")
    }
  }

  /**
   * Fetches all paused cross-device Continue Watching items (movies & TV episodes) via GET /sync/playback.
   * Lightweight single JSON request — works smoothly on 1GB RAM Android 7.1.2 TV boxes.
   */
  suspend fun fetchPlaybackProgress(
    clientId: String,
    accessToken: String
  ): List<TraktPlaybackProgressItem> = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank()) return@withContext emptyList()
    try {
      val req = buildTraktRequest("$API_BASE/sync/playback?extended=full&limit=40", clientId, accessToken)
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          AppDiagnosticsLogger.log("TraktPlayback", "GET /sync/playback -> HTTP ${resp.code}", isError = resp.code >= 500)
          return@withContext emptyList()
        }
        val raw = resp.body?.string().orEmpty().trim()
        parsePlaybackProgressArray(raw)
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktPlayback", "fetchPlaybackProgress failed: ${e.message}", isError = false)
      emptyList()
    }
  }

  /**
   * Removes a paused playback entry from Trakt (`DELETE /sync/playback/{id}`) so deleted Continue Watching
   * items stay removed across TV & mobile devices.
   */
  suspend fun removePlaybackProgress(
    clientId: String,
    accessToken: String,
    playbackId: Long
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank() || playbackId <= 0L) return@withContext false
    try {
      val req = buildTraktRequest("$API_BASE/sync/playback/$playbackId", clientId, accessToken)
        .delete()
        .build()
      client.newCall(req).execute().use { resp ->
        AppDiagnosticsLogger.log("TraktPlayback", "DELETE /sync/playback/$playbackId -> HTTP ${resp.code}")
        resp.isSuccessful || resp.code == 204 || resp.code == 404
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktPlayback", "removePlaybackProgress failed: ${e.message}", isError = false)
      false
    }
  }

  /**
   * Builds clean search title candidates from raw portal titles (e.g. "مسلسل Silo الموسم 1 مترجم" -> ["Silo", ...])
   * so Trakt /search and /sync/history always match the official show or movie even when the portal title has Arabic words.
   */
  internal fun buildCleanTraktTitleCandidates(rawTitle: String): List<String> {
    val base = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawTitle).ifBlank { rawTitle }.trim()
    if (base.isBlank()) return emptyList()
    val arabicNoiseRegex = Regex(
      """(?i)\b(?:مسلسل|فيلم|انمي|أنمي|برنامج|مترجم|مترجمة|مدبلج|مدبلجة|كامل|كاملة|اون\s*لاين|اونلاين|أونلاين|حصريا|حصرياً|بجودة|عالية|مشاهدة|تحميل|الموسم|موسم|الحلقة|حلقة|جزء|الجزء|HD|FHD|1080p|720p|480p|WEB-DL|BluRay)\b"""
    )
    val strippedNoise = base
      .replace(arabicNoiseRegex, " ")
      .replace(Regex("""\(\s*(?:19|20)\d{2}\s*\)"""), " ")
      .replace(Regex("""\s+"""), " ")
      .trim()
      .trim('-', '_', ':', '•', '|')
      .trim()

    // Extract Latin-only core title when mixed with Arabic text (e.g. "مسلسل Silo الاول" -> "Silo")
    val latinTokens = Regex("""[A-Za-z0-9][A-Za-z0-9'!&:.\-]*""")
      .findAll(strippedNoise.ifBlank { base })
      .map { it.value.trim() }
      .filter { token ->
        !token.matches(Regex("""(?i)^(?:s\d+|e\d+|ep\d+|hd|fhd|uhd|4k|1080p|720p|480p|tv|web|dl|bluray)$"""))
      }
      .toList()
    val latinOnly = latinTokens.joinToString(" ").trim()
    val latinWithoutYear = latinOnly.replace(Regex("""\b(?:19|20)\d{2}\b$"""), "").trim()
    val strippedWithoutYear = strippedNoise.replace(Regex("""\b(?:19|20)\d{2}\b$"""), "").trim()

    return buildList {
      if (latinWithoutYear.length >= 2) add(latinWithoutYear)
      if (latinOnly.length >= 2 && latinOnly != latinWithoutYear) add(latinOnly)
      if (strippedWithoutYear.isNotBlank() && strippedWithoutYear !in this) add(strippedWithoutYear)
      if (strippedNoise.isNotBlank() && strippedNoise !in this) add(strippedNoise)
      if (base.isNotBlank() && base !in this) add(base)
    }
  }

  /**
   * Looks up a movie or show's official Trakt ID via in-memory UpNext cache first, then lightweight
   * `/search/{type}?query=...` across cleaned title candidates so scrobbling and watched-marking
   * work reliably even when the portal title contains Arabic words or lacks a pre-cached Trakt ID.
   */
  private fun resolveTraktMediaIdCached(
    clientId: String,
    accessToken: String,
    type: String, // "movie" or "show"
    rawTitle: String
  ): Long {
    val candidates = buildCleanTraktTitleCandidates(rawTitle)
    if (candidates.isEmpty()) return 0L

    for (candidate in candidates) {
      val cacheKey = "$type:${candidate.lowercase(Locale.US)}"
      mediaIdSearchCache[cacheKey]?.let { if (it > 0L) return it }
    }

    // Check in-memory Up Next cache first for shows (zero network latency)
    if (type == "show") {
      val cachedItems = cachedUpNextResult?.upNextItems.orEmpty()
      for (candidate in candidates) {
        val candidateNorm = TvPreferencesRepository.buildNormalizedContentKey(candidate, null, null, isSeries = false)
        val matched = cachedItems.firstOrNull { item ->
          item.traktShowId > 0L && (
            item.showTitle.equals(candidate, ignoreCase = true) ||
              (candidateNorm.isNotBlank() && item.seriesKey == candidateNorm)
            )
        }
        if (matched != null && matched.traktShowId > 0L) {
          for (c in candidates) {
            mediaIdSearchCache["$type:${c.lowercase(Locale.US)}"] = matched.traktShowId
          }
          return matched.traktShowId
        }
      }
    }

    for (candidate in candidates) {
      try {
        val encoded = URLEncoder.encode(candidate, "UTF-8")
        val req = buildTraktRequest("$API_BASE/search/$type?query=$encoded&limit=5", clientId, accessToken)
          .get()
          .build()
        val foundId = client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use 0L
          val arr = JSONArray(resp.body?.string().orEmpty().ifBlank { "[]" })
          if (arr.length() == 0) return@use 0L
          var bestId = 0L
          for (i in 0 until arr.length()) {
            val mediaObj = arr.optJSONObject(i)?.optJSONObject(type) ?: continue
            val id = mediaObj.optJSONObject("ids")?.optLong("trakt", 0L) ?: 0L
            val title = mediaObj.optString("title", "").trim()
            if (id > 0L && title.equals(candidate, ignoreCase = true)) {
              bestId = id
              break
            }
            if (bestId <= 0L && id > 0L) {
              bestId = id
            }
          }
          bestId
        }
        if (foundId > 0L) {
          for (c in candidates) {
            mediaIdSearchCache["$type:${c.lowercase(Locale.US)}"] = foundId
          }
          return foundId
        }
      } catch (_: Exception) {}
    }
    return 0L
  }

  /**
   * Marks a movie as watched directly on the user's Trakt account via POST /sync/history.
   */
  suspend fun markMovieWatched(
    clientId: String,
    accessToken: String,
    movieTitle: String,
    traktMovieId: Long = 0L,
    imdbId: String = "",
    tmdbId: Long = 0L
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank() || movieTitle.isBlank()) return@withContext false
    val cleanCandidates = buildCleanTraktTitleCandidates(movieTitle)
    val cleanTitle = cleanCandidates.firstOrNull().orEmpty().ifBlank { movieTitle.trim() }
    val resolvedTraktId = if (traktMovieId > 0L) {
      traktMovieId
    } else {
      resolveTraktMediaIdCached(clientId, accessToken, "movie", movieTitle)
    }
    val watchedAtIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
      timeZone = java.util.TimeZone.getTimeZone("UTC")
    }.format(Date())

    val movieObj = JSONObject()
      .put("title", cleanTitle)
      .put("watched_at", watchedAtIso)
    val idsObj = JSONObject()
    if (resolvedTraktId > 0L) idsObj.put("trakt", resolvedTraktId)
    if (tmdbId > 0L) idsObj.put("tmdb", tmdbId)
    if (imdbId.isNotBlank()) idsObj.put("imdb", imdbId)
    if (idsObj.length() > 0) movieObj.put("ids", idsObj)

    val bodyJson = JSONObject().put("movies", JSONArray().put(movieObj))
    repeat(2) { attempt ->
      try {
        val req = buildTraktRequest("$API_BASE/sync/history", clientId, accessToken)
          .post(bodyJson.toString().toRequestBody(jsonMediaType))
          .build()

        val outcome = client.newCall(req).execute().use { resp ->
          val raw = resp.body?.string().orEmpty()
          val addedMovies = try { JSONObject(raw).optJSONObject("added")?.optInt("movies", 0) ?: 0 } catch (_: Exception) { 0 }
          AppDiagnosticsLogger.log(
            "TraktAPI",
            "POST /sync/history movie='$cleanTitle' (trakt=$resolvedTraktId tmdb=$tmdbId try=${attempt + 1}) -> HTTP ${resp.code} added=$addedMovies",
            isError = resp.code >= 400
          )
          invalidateUpNextCache()
          Pair(resp.isSuccessful || resp.code == 201, resp.code)
        }
        if (outcome.first) return@withContext true
        if (outcome.second in 400..499 && outcome.second != 429) return@withContext false
      } catch (e: Exception) {
        AppDiagnosticsLogger.log("TraktAPI", "markMovieWatched try=${attempt + 1} failed: ${e.message}", isError = attempt == 1)
      }
      if (attempt == 0) {
        try { kotlinx.coroutines.delay(900L) } catch (_: Throwable) {}
      }
    }
    false
  }

  /**
   * Official Trakt Movie Scrobble API v2 (`POST /scrobble/start`, `POST /scrobble/pause`, `POST /scrobble/stop`).
   * Enables cross-device Continue Watching sync for Movies in addition to TV Episodes.
   * When `action == "stop"` and `progressPercent >= 85f`, also records the movie in `/sync/history`.
   */
  suspend fun scrobbleMovie(
    clientId: String,
    accessToken: String,
    action: String, // "start", "pause", or "stop"
    movieTitle: String,
    progressPercent: Float,
    traktMovieId: Long = 0L,
    imdbId: String = "",
    tmdbId: Long = 0L
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank() || movieTitle.isBlank()) return@withContext false
    val cleanAction = action.lowercase(Locale.US).trim()
    if (cleanAction !in listOf("start", "pause", "stop")) return@withContext false
    val cleanTitle = buildCleanTraktTitleCandidates(movieTitle).firstOrNull().orEmpty().ifBlank { movieTitle.trim() }
    val resolvedTraktId = if (traktMovieId > 0L) traktMovieId else resolveTraktMediaIdCached(clientId, accessToken, "movie", movieTitle)
    val clampedProgress = progressPercent.coerceIn(1f, 100f)
    try {
      val movieObj = JSONObject().put("title", cleanTitle)
      val idsObj = JSONObject()
      if (resolvedTraktId > 0L) idsObj.put("trakt", resolvedTraktId)
      if (tmdbId > 0L) idsObj.put("tmdb", tmdbId)
      if (imdbId.isNotBlank()) idsObj.put("imdb", imdbId)
      if (idsObj.length() > 0) movieObj.put("ids", idsObj)

      val bodyJson = JSONObject()
        .put("movie", movieObj)
        .put("progress", clampedProgress.toDouble())

      val req = buildTraktRequest("$API_BASE/scrobble/$cleanAction", clientId, accessToken)
        .post(bodyJson.toString().toRequestBody(jsonMediaType))
        .build()

      val scrobbleOk = client.newCall(req).execute().use { resp ->
        val statusNote = when {
          cleanAction == "stop" && resp.code == 409 -> " (already recorded)"
          cleanAction == "pause" && resp.code == 422 -> " (ignored during switch)"
          else -> ""
        }
        AppDiagnosticsLogger.log("TraktAPI", "POST /scrobble/$cleanAction movie='$cleanTitle' (trakt=$resolvedTraktId tmdb=$tmdbId ${clampedProgress.toInt()}%) -> HTTP ${resp.code}$statusNote")
        isAcceptableScrobbleResponse(cleanAction, resp.code)
      }
      if (cleanAction == "stop" && clampedProgress >= 85f) {
        val historyOk = markMovieWatched(clientId, accessToken, cleanTitle, resolvedTraktId, imdbId, tmdbId)
        return@withContext scrobbleOk || historyOk
      }
      scrobbleOk
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "scrobbleMovie($cleanAction) failed: ${e.message}", isError = false)
      if (cleanAction == "stop" && clampedProgress >= 85f) {
        markMovieWatched(clientId, accessToken, cleanTitle, resolvedTraktId, imdbId, tmdbId)
      } else {
        false
      }
    }
  }

  /**
   * Marks an episode as watched directly on the user's Trakt account via POST /sync/history
   * and immediately invalidates the 10-minute Up Next cache.
   * Automatically resolves `traktShowId` if missing so Arabic/portal titles never fall into `not_found`.
   */
  suspend fun markEpisodeWatched(
    clientId: String,
    accessToken: String,
    item: UpNextItem
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank()) return@withContext false
    try {
      val watchedAtIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
      }.format(Date())

      val cleanTitle = buildCleanTraktTitleCandidates(item.showTitle).firstOrNull().orEmpty().ifBlank { item.showTitle.trim() }
      val resolvedShowId = if (item.traktShowId > 0L) {
        item.traktShowId
      } else {
        resolveTraktMediaIdCached(clientId, accessToken, "show", item.showTitle)
      }

      fun buildHistoryPayload(useShowAndSeason: Boolean): JSONObject {
        val bodyJson = JSONObject()
        val epTraktIdLong = item.traktEpisodeId.toLongOrNull() ?: 0L
        if (!useShowAndSeason && epTraktIdLong > 0L) {
          bodyJson.put(
            "episodes",
            JSONArray().put(
              JSONObject()
                .put("watched_at", watchedAtIso)
                .put("ids", JSONObject().put("trakt", epTraktIdLong))
            )
          )
        } else {
          val showObj = JSONObject().put("title", cleanTitle)
          val idsObj = JSONObject()
          if (resolvedShowId > 0L) idsObj.put("trakt", resolvedShowId)
          if (item.traktSlug.isNotBlank()) idsObj.put("slug", item.traktSlug)
          if (item.imdbId.isNotBlank()) idsObj.put("imdb", item.imdbId)
          if (idsObj.length() > 0) showObj.put("ids", idsObj)

          val epObj = JSONObject()
            .put("number", item.episodeNumber.coerceAtLeast(1))
            .put("watched_at", watchedAtIso)
          val seasonObj = JSONObject()
            .put("number", item.seasonNumber.coerceAtLeast(1))
            .put("episodes", JSONArray().put(epObj))
          showObj.put("seasons", JSONArray().put(seasonObj))

          bodyJson.put("shows", JSONArray().put(showObj))
        }
        return bodyJson
      }

      val primaryPayload = buildHistoryPayload(useShowAndSeason = false)
      val req = buildTraktRequest("$API_BASE/sync/history", clientId, accessToken)
        .post(primaryPayload.toString().toRequestBody(jsonMediaType))
        .build()

      var addedEpisodes = 0
      var httpOk = false
      client.newCall(req).execute().use { resp ->
        val rawBody = resp.body?.string().orEmpty()
        httpOk = resp.isSuccessful || resp.code == 201
        if (httpOk && rawBody.isNotBlank()) {
          try {
            val json = JSONObject(rawBody)
            addedEpisodes = json.optJSONObject("added")?.optInt("episodes", 0) ?: 0
          } catch (_: Exception) {}
        }
        AppDiagnosticsLogger.log(
          "TraktAPI",
          "POST /sync/history '$cleanTitle' S${item.seasonNumber}E${item.episodeNumber} (showId=$resolvedShowId) -> HTTP ${resp.code} (added=$addedEpisodes)"
        )
      }

      // If episode Trakt ID lookup added 0 episodes (e.g. stale epTraktId), retry immediately using show + season + episode number
      if (httpOk && addedEpisodes == 0 && (item.traktEpisodeId.toLongOrNull() ?: 0L) > 0L && resolvedShowId > 0L) {
        val fallbackPayload = buildHistoryPayload(useShowAndSeason = true)
        val retryReq = buildTraktRequest("$API_BASE/sync/history", clientId, accessToken)
          .post(fallbackPayload.toString().toRequestBody(jsonMediaType))
          .build()
        client.newCall(retryReq).execute().use { resp2 ->
          httpOk = resp2.isSuccessful || resp2.code == 201
          AppDiagnosticsLogger.log(
            "TraktAPI",
            "Retry POST /sync/history by show+season '$cleanTitle' S${item.seasonNumber}E${item.episodeNumber} -> HTTP ${resp2.code}"
          )
        }
      }

      if (resolvedShowId > 0L) verifiedCompletedShowsCache.remove(resolvedShowId) else verifiedCompletedShowsCache.clear()
      invalidateUpNextCache()
      httpOk
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "markEpisodeWatched failed: ${e.message}", isError = true)
      false
    }
  }

  /**
   * Removes an episode from watched history on the user's Trakt account via POST /sync/history/remove
   * and immediately invalidates the 10-minute Up Next cache.
   */
  suspend fun unmarkEpisodeWatched(
    clientId: String,
    accessToken: String,
    item: UpNextItem
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank()) return@withContext false
    try {
      val cleanTitle = buildCleanTraktTitleCandidates(item.showTitle).firstOrNull().orEmpty().ifBlank { item.showTitle.trim() }
      val resolvedShowId = if (item.traktShowId > 0L) {
        item.traktShowId
      } else {
        resolveTraktMediaIdCached(clientId, accessToken, "show", item.showTitle)
      }
      val bodyJson = JSONObject()
      val epTraktIdLong = item.traktEpisodeId.toLongOrNull() ?: 0L
      if (epTraktIdLong > 0L) {
        bodyJson.put(
          "episodes",
          JSONArray().put(
            JSONObject().put("ids", JSONObject().put("trakt", epTraktIdLong))
          )
        )
      } else {
        val showObj = JSONObject().put("title", cleanTitle)
        val idsObj = JSONObject()
        if (resolvedShowId > 0L) idsObj.put("trakt", resolvedShowId)
        if (item.traktSlug.isNotBlank()) idsObj.put("slug", item.traktSlug)
        if (item.imdbId.isNotBlank()) idsObj.put("imdb", item.imdbId)
        if (idsObj.length() > 0) showObj.put("ids", idsObj)

        val epObj = JSONObject().put("number", item.episodeNumber.coerceAtLeast(1))
        val seasonObj = JSONObject()
          .put("number", item.seasonNumber.coerceAtLeast(1))
          .put("episodes", JSONArray().put(epObj))
        showObj.put("seasons", JSONArray().put(seasonObj))

        bodyJson.put("shows", JSONArray().put(showObj))
      }

      val req = buildTraktRequest("$API_BASE/sync/history/remove", clientId, accessToken)
        .post(bodyJson.toString().toRequestBody(jsonMediaType))
        .build()

      client.newCall(req).execute().use { resp ->
        AppDiagnosticsLogger.log("TraktAPI", "POST /sync/history/remove -> HTTP ${resp.code}")
        if (resolvedShowId > 0L) verifiedCompletedShowsCache.remove(resolvedShowId) else verifiedCompletedShowsCache.clear()
        invalidateUpNextCache()
        resp.isSuccessful
      }
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "unmarkEpisodeWatched failed: ${e.message}", isError = true)
      false
    }
  }

  /**
   * Official Trakt Scrobble API v2 (`POST /scrobble/start`, `POST /scrobble/pause`, `POST /scrobble/stop`).
   * Calling `stop` with progress >= 80% (including >= 90%) automatically marks the episode as watched on Trakt
   * and ALSO calls `markEpisodeWatched` (`POST /sync/history`) to guarantee immediate history persistence.
   */
  suspend fun scrobbleEpisode(
    clientId: String,
    accessToken: String,
    action: String, // "start", "pause", or "stop"
    item: UpNextItem,
    progressPercent: Float = 100f
  ): Boolean = withContext(Dispatchers.IO) {
    if (clientId.isBlank() || accessToken.isBlank()) return@withContext false
    val cleanAction = action.lowercase(Locale.US).trim()
    if (cleanAction !in listOf("start", "pause", "stop")) return@withContext false
    val cleanTitle = buildCleanTraktTitleCandidates(item.showTitle).firstOrNull().orEmpty().ifBlank { item.showTitle.trim() }
    val resolvedShowId = if (item.traktShowId > 0L) {
      item.traktShowId
    } else {
      resolveTraktMediaIdCached(clientId, accessToken, "show", item.showTitle)
    }
    val enrichedItem = item.copy(
      showTitle = cleanTitle,
      traktShowId = if (resolvedShowId > 0L) resolvedShowId else item.traktShowId
    )
    try {
      val clampedProgress = progressPercent.coerceIn(1f, 100f)
      val bodyJson = JSONObject().put("progress", clampedProgress.toDouble())
      val epTraktIdLong = enrichedItem.traktEpisodeId.toLongOrNull() ?: 0L
      if (epTraktIdLong > 0L) {
        bodyJson.put(
          "episode",
          JSONObject().put("ids", JSONObject().put("trakt", epTraktIdLong))
        )
      } else {
        val showObj = JSONObject().put("title", cleanTitle)
        val idsObj = JSONObject()
        if (resolvedShowId > 0L) idsObj.put("trakt", resolvedShowId)
        if (enrichedItem.traktSlug.isNotBlank()) idsObj.put("slug", enrichedItem.traktSlug)
        if (enrichedItem.imdbId.isNotBlank()) idsObj.put("imdb", enrichedItem.imdbId)
        if (idsObj.length() > 0) showObj.put("ids", idsObj)
        bodyJson.put("show", showObj)
        bodyJson.put(
          "episode",
          JSONObject()
            .put("season", enrichedItem.seasonNumber.coerceAtLeast(1))
            .put("number", enrichedItem.episodeNumber.coerceAtLeast(1))
        )
      }

      val req = buildTraktRequest("$API_BASE/scrobble/$cleanAction", clientId, accessToken)
        .post(bodyJson.toString().toRequestBody(jsonMediaType))
        .build()

      val scrobbleOk = client.newCall(req).execute().use { resp ->
        val statusNote = when {
          cleanAction == "stop" && resp.code == 409 -> " (already recorded)"
          cleanAction == "pause" && resp.code == 422 -> " (ignored during switch)"
          else -> ""
        }
        AppDiagnosticsLogger.log("TraktAPI", "POST /scrobble/$cleanAction '$cleanTitle' S${enrichedItem.seasonNumber}E${enrichedItem.episodeNumber} (${clampedProgress.toInt()}%) -> HTTP ${resp.code}$statusNote")
        if (cleanAction == "stop") {
          if (resolvedShowId > 0L) verifiedCompletedShowsCache.remove(resolvedShowId) else verifiedCompletedShowsCache.clear()
          invalidateUpNextCache()
        }
        isAcceptableScrobbleResponse(cleanAction, resp.code)
      }
      val willMarkHistory = cleanAction == "stop" && clampedProgress >= TraktWatchPolicy.SCROBBLE_STOP_WATCHED_THRESHOLD_PERCENT
      if (cleanAction == "stop") {
        AppDiagnosticsLogger.log(
          "WATCH_CLAIM",
          "[WATCH_CLAIM] source=trakt_scrobble_stop title='$cleanTitle' s=${enrichedItem.seasonNumber} e=${enrichedItem.episodeNumber} pos=-1 dur=-1 pct=${clampedProgress.toInt()} sent=$willMarkHistory"
        )
      }
      if (willMarkHistory) {
        val historyOk = markEpisodeWatched(clientId, accessToken, enrichedItem)
        return@withContext scrobbleOk || historyOk
      }
      scrobbleOk
    } catch (e: Exception) {
      AppDiagnosticsLogger.log("TraktAPI", "scrobbleEpisode($cleanAction) failed: ${e.message}", isError = true)
      if (cleanAction == "stop" && progressPercent >= 80f) {
        markEpisodeWatched(clientId, accessToken, enrichedItem)
      } else {
        false
      }
    }
  }

  /**
   * Resolves a real high-res show poster via TVMaze's free public API (no API key required)
   * using IMDb ID first, then title fallback, with in-memory caching.
   */
  private fun resolveShowPoster(imdbId: String, showTitle: String): String {
    val cacheKey = imdbId.ifBlank { showTitle.lowercase(Locale.US) }
    posterCache[cacheKey]?.let { return it }

    val candidateUrls = buildList {
      if (imdbId.startsWith("tt")) {
        add("https://api.tvmaze.com/lookup/shows?imdb=${URLEncoder.encode(imdbId, "UTF-8")}")
      }
      if (showTitle.isNotBlank()) {
        add("https://api.tvmaze.com/singlesearch/shows?q=${URLEncoder.encode(showTitle, "UTF-8")}")
      }
    }

    for (url in candidateUrls) {
      try {
        val req = Request.Builder()
          .url(url)
          .header("Accept", "application/json")
          .build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use
          val obj = JSONObject(resp.body?.string().orEmpty())
          val img = obj.optJSONObject("image")
          val poster = img?.optString("medium", "")?.ifBlank { img.optString("original", "") }.orEmpty().trim()
          if (poster.startsWith("http")) {
            val httpsPoster = poster.replaceFirst("http://", "https://")
            posterCache[cacheKey] = httpsPoster
            return httpsPoster
          }
        }
      } catch (_: Exception) {}
    }

    posterCache[cacheKey] = ""
    return ""
  }

  companion object {
    const val API_BASE = "https://api.trakt.tv"
    const val REDIRECT_URI_OOB = "urn:ietf:wg:oauth:2.0:oob"
    const val TRAKT_CREATE_APP_URL = "https://trakt.tv/oauth/applications/new"
    const val TRAKT_ACTIVATE_URL = "https://trakt.tv/activate"
    const val UP_NEXT_CACHE_TTL_MS = 10 * 60 * 1000L // 10 minutes cache TTL

    private val posterCache = ConcurrentHashMap<String, String>()
    private val verifiedCompletedShowsCache = ConcurrentHashMap<Long, Pair<Long, TraktExcludedShow>>()
    private val mediaIdSearchCache = ConcurrentHashMap<String, Long>()

    @Volatile
    private var cachedUpNextResult: TraktFullSyncResult.Success? = null

    @Volatile
    private var cachedUpNextToken: String = ""

    @Volatile
    private var cachedUpNextTimestampMs: Long = 0L

    private fun parseIsoUtcMsStatic(iso: String): Long {
      val clean = iso.trim()
      if (clean.isBlank()) return 0L
      val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'"
      )
      for (p in patterns) {
        try {
          val sdf = SimpleDateFormat(p, Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
          }
          val parsed = sdf.parse(clean)
          if (parsed != null) return parsed.time
        } catch (_: Exception) {}
      }
      return 0L
    }

    internal fun isAcceptableScrobbleResponse(action: String, httpCode: Int): Boolean {
      val cleanAction = action.lowercase(Locale.US).trim()
      if (httpCode in 200..299) return true
      // HTTP 409 Conflict on /scrobble/stop means Trakt already recorded the episode/movie watch
      if (cleanAction == "stop" && httpCode == 409) return true
      // HTTP 422 on /scrobble/pause during rapid episode switches is harmless
      if (cleanAction == "pause" && httpCode == 422) return true
      return false
    }

    /**
     * Pure JSON parser for Trakt's `GET /sync/playback?extended=full` array.
     * Filters to meaningful in-progress items (`1% <= progress < 95%`) and deduplicates per show/movie.
     */
    fun parsePlaybackProgressArray(rawJson: String): List<TraktPlaybackProgressItem> {
      if (rawJson.isBlank()) return emptyList()
      val items = mutableListOf<TraktPlaybackProgressItem>()
      try {
        val arr = JSONArray(rawJson)
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val playbackId = obj.optLong("id", 0L)
          val progress = obj.optDouble("progress", 0.0).toFloat()
          if (progress < 1.0f || progress >= 85.0f) continue
          val pausedAtMs = parseIsoUtcMsStatic(obj.optString("paused_at", ""))
          val type = obj.optString("type", "").lowercase(Locale.US)

          if (type == "episode") {
            val showObj = obj.optJSONObject("show") ?: continue
            val epObj = obj.optJSONObject("episode") ?: continue
            val showTitle = showObj.optString("title", "").trim()
            val seasonNum = epObj.optInt("season", 0)
            val epNum = epObj.optInt("number", 0)
            if (showTitle.isBlank() || seasonNum <= 0 || epNum <= 0) continue
            val showIds = showObj.optJSONObject("ids")
            val contentKey = TvPreferencesRepository.buildNormalizedContentKey(
              rawTitle = showTitle,
              seasonNumber = seasonNum,
              episodeNumber = epNum,
              isSeries = true
            )
            if (contentKey.isBlank()) continue
            items.add(
              TraktPlaybackProgressItem(
                playbackId = playbackId,
                contentKey = contentKey,
                title = showTitle,
                isMovie = false,
                seasonNumber = seasonNum,
                episodeNumber = epNum,
                episodeTitle = epObj.optString("title", "").trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty(),
                progressPercent = progress.coerceIn(1f, 94.9f),
                runtimeMinutes = epObj.optInt("runtime", 0).coerceAtLeast(0),
                pausedAtMs = if (pausedAtMs > 0L) pausedAtMs else System.currentTimeMillis(),
                traktId = showIds?.optLong("trakt", 0L) ?: 0L,
                imdbId = showIds?.optString("imdb", "").orEmpty().trim(),
                traktSlug = showIds?.optString("slug", "").orEmpty().trim()
              )
            )
          } else if (type == "movie") {
            val movieObj = obj.optJSONObject("movie") ?: continue
            val movieTitle = movieObj.optString("title", "").trim()
            if (movieTitle.isBlank()) continue
            val movieIds = movieObj.optJSONObject("ids")
            val contentKey = TvPreferencesRepository.buildNormalizedContentKey(
              rawTitle = movieTitle,
              seasonNumber = null,
              episodeNumber = null,
              isSeries = false
            )
            if (contentKey.isBlank()) continue
            items.add(
              TraktPlaybackProgressItem(
                playbackId = playbackId,
                contentKey = contentKey,
                title = movieTitle,
                isMovie = true,
                seasonNumber = 0,
                episodeNumber = 0,
                progressPercent = progress.coerceIn(1f, 94.9f),
                runtimeMinutes = movieObj.optInt("runtime", 0).coerceAtLeast(0),
                pausedAtMs = if (pausedAtMs > 0L) pausedAtMs else System.currentTimeMillis(),
                traktId = movieIds?.optLong("trakt", 0L) ?: 0L,
                imdbId = movieIds?.optString("imdb", "").orEmpty().trim(),
                traktSlug = movieIds?.optString("slug", "").orEmpty().trim()
              )
            )
          }
        }
      } catch (_: Exception) {}
      // Keep the most recent paused entry per contentKey
      return items
        .sortedByDescending { it.pausedAtMs }
        .distinctBy { it.contentKey }
    }
  }
}
