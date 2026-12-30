package com.example.cast

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Pure JDK UDP + existing OkHttp LAN client for discovering and controlling Asser TV receivers
 * bound to the exact same SHA-256 email accountToken. Zero Google Play Services.
 */
object LanCastClient {

  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

  private val httpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(2500L, TimeUnit.MILLISECONDS)
      .readTimeout(4000L, TimeUnit.MILLISECONDS)
      .writeTimeout(4000L, TimeUnit.MILLISECONDS)
      .retryOnConnectionFailure(false)
      .build()
  }

  /**
   * Sends UDP broadcasts on port 47891 with `ASSER_TV_DISCOVER|<accountToken>` and also probes
   * [lastLinkedIp] directly over HTTP so discovery succeeds even if a router drops broadcasts.
   */
  suspend fun discoverDevices(
    context: Context,
    accountToken: String,
    lastLinkedIp: String = "",
    lastLinkedPort: Int = CastProtocol.HTTP_SERVER_PORT
  ): List<CastDeviceInfo> = withContext(Dispatchers.IO) {
    val cleanToken = accountToken.trim().lowercase()
    if (cleanToken.isEmpty()) return@withContext emptyList()

    val found = LinkedHashMap<String, CastDeviceInfo>()
    val myIp = CastAccountIdentity.getLocalWifiIp(context)
    val payloadBytes = "${CastProtocol.DISCOVER_PREFIX}$cleanToken".toByteArray(Charsets.UTF_8)
    val broadcastTargets = CastAccountIdentity.getBroadcastAddresses(context)

    var socket: DatagramSocket? = null
    try {
      socket = DatagramSocket().apply {
        broadcast = true
        soTimeout = 350
      }

      // Send 2 quick bursts to survive transient Wi-Fi packet loss
      repeat(2) { burst ->
        for (target in broadcastTargets) {
          try {
            val packet = DatagramPacket(
              payloadBytes,
              payloadBytes.size,
              target,
              CastProtocol.UDP_DISCOVERY_PORT
            )
            socket.send(packet)
          } catch (_: Throwable) {}
        }

        val deadlineMs = System.currentTimeMillis() + if (burst == 0) 650L else 850L
        val recvBuf = ByteArray(CastProtocol.MAX_UDP_PACKET_BYTES)
        while (System.currentTimeMillis() < deadlineMs) {
          try {
            val resp = DatagramPacket(recvBuf, recvBuf.size)
            socket.receive(resp)
            val jsonStr = String(resp.data, resp.offset, resp.length, Charsets.UTF_8).trim()
            val obj = JSONObject(jsonStr)
            val respToken = obj.optString("accountToken", "")
            if (!CastAccountIdentity.tokensEqual(cleanToken, respToken)) continue

            val ip = obj.optString("ip", "").trim()
              .ifBlank { resp.address?.hostAddress.orEmpty() }
            if (ip.isBlank()) continue
            val port = obj.optInt("port", CastProtocol.HTTP_SERVER_PORT)
              .takeIf { it in 1..65535 } ?: CastProtocol.HTTP_SERVER_PORT
            val deviceName = obj.optString("deviceName", "Asser TV").trim().ifBlank { "Asser TV" }
            val nowPlaying = obj.optString("nowPlaying", "").trim()
            val info = CastDeviceInfo(
              deviceName = deviceName,
              ip = ip,
              port = port,
              accountToken = cleanToken,
              nowPlaying = nowPlaying
            )
            found[info.endpointKey] = info
          } catch (_: SocketTimeoutException) {
            // Keep polling until burst deadline
          } catch (_: Throwable) {}
        }
      }
    } catch (_: Throwable) {
    } finally {
      try { socket?.close() } catch (_: Throwable) {}
    }

    // Direct HTTP probe for last linked TV IP (helps when router isolates UDP broadcast)
    val cleanLastIp = lastLinkedIp.trim()
    if (cleanLastIp.isNotEmpty() && cleanLastIp != myIp) {
      val pingResult = pingDevice(cleanLastIp, lastLinkedPort, cleanToken)
      val dev = pingResult.device
      if (dev != null) {
        found[dev.endpointKey] = dev
      }
    }

    found.values
      .sortedWith(
        compareByDescending<CastDeviceInfo> { it.ip == cleanLastIp }
          .thenBy { it.deviceName.lowercase() }
      )
  }

  data class PingOutcome(
    val device: CastDeviceInfo? = null,
    val statusCode: Int = 0,
    val errorMessage: String = ""
  )

  suspend fun pingDevice(
    rawIp: String,
    port: Int = CastProtocol.HTTP_SERVER_PORT,
    accountToken: String
  ): PingOutcome = withContext(Dispatchers.IO) {
    val cleanIp = rawIp.trim()
      .removePrefix("http://")
      .removePrefix("https://")
      .substringBefore('/')
      .substringBefore(':')
    if (cleanIp.isEmpty()) {
      return@withContext PingOutcome(errorMessage = "يرجى إدخال عنوان IP صحيح")
    }
    val cleanToken = accountToken.trim().lowercase()
    if (cleanToken.isEmpty()) {
      return@withContext PingOutcome(errorMessage = "يرجى تسجيل الدخول بالإيميل أولاً")
    }
    val url = "http://$cleanIp:$port/ping"
    try {
      val request = Request.Builder()
        .url(url)
        .header(CastProtocol.HEADER_ACCOUNT_TOKEN, cleanToken)
        .get()
        .build()
      httpClient.newCall(request).execute().use { resp ->
        val bodyStr = resp.body?.string().orEmpty()
        if (resp.code == 403) {
          return@withContext PingOutcome(
            statusCode = 403,
            errorMessage = "الشاشة مسجلة بإيميل مختلف — سجل بنفس الإيميل على الجهازين"
          )
        }
        if (resp.code == 503) {
          return@withContext PingOutcome(
            statusCode = 503,
            errorMessage = "الشاشة غير مسجلة بإيميل بعد"
          )
        }
        if (!resp.isSuccessful) {
          return@withContext PingOutcome(
            statusCode = resp.code,
            errorMessage = "تعذر الاتصال بالشاشة (HTTP ${resp.code})"
          )
        }
        val obj = JSONObject(bodyStr)
        val respToken = obj.optString("accountToken", cleanToken)
        if (!CastAccountIdentity.tokensEqual(cleanToken, respToken)) {
          return@withContext PingOutcome(
            statusCode = 403,
            errorMessage = "الحساب غير متطابق على هذه الشاشة"
          )
        }
        PingOutcome(
          device = CastDeviceInfo(
            deviceName = obj.optString("deviceName", "Asser TV").trim().ifBlank { "Asser TV" },
            ip = obj.optString("ip", cleanIp).trim().ifBlank { cleanIp },
            port = obj.optInt("port", port).takeIf { it in 1..65535 } ?: port,
            accountToken = cleanToken,
            nowPlaying = obj.optString("nowPlaying", "").trim()
          ),
          statusCode = resp.code
        )
      }
    } catch (_: Throwable) {
      PingOutcome(errorMessage = "تعذر الوصول إلى $cleanIp — تأكد من نفس شبكة الواي فاي وتفعيل وضع الشاشة")
    }
  }

  suspend fun fetchStatus(
    device: CastDeviceInfo,
    accountToken: String
  ): CastPlaybackStatus? = withContext(Dispatchers.IO) {
    val cleanToken = accountToken.trim().lowercase()
    if (cleanToken.isEmpty()) return@withContext null
    val url = "http://${device.ip}:${device.port}/status"
    try {
      val request = Request.Builder()
        .url(url)
        .header(CastProtocol.HEADER_ACCOUNT_TOKEN, cleanToken)
        .get()
        .build()
      httpClient.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext null
        val obj = JSONObject(resp.body?.string().orEmpty())
        val serversList = mutableListOf<CastAlternativeServer>()
        val serversArr = obj.optJSONArray("availableServers")
        if (serversArr != null) {
          for (i in 0 until serversArr.length()) {
            val sObj = serversArr.optJSONObject(i) ?: continue
            val sName = sObj.optString("name", "").trim()
            val sEmbed = sObj.optString("embedUrl", "").trim()
            val sDirect = sObj.optString("directStreamUrl", "").trim()
            if (sName.isNotBlank() || sEmbed.isNotBlank() || sDirect.isNotBlank()) {
              serversList.add(
                CastAlternativeServer(
                  name = sName.ifBlank { "Server ${i + 1}" },
                  embedUrl = sEmbed,
                  isDirectEmbed = sObj.optBoolean("isDirectEmbed", true),
                  directStreamUrl = sDirect
                )
              )
            }
          }
        }
        val qualitiesList = mutableListOf<String>()
        val qArr = obj.optJSONArray("detectedQualities")
        if (qArr != null) {
          for (i in 0 until qArr.length()) {
            val q = qArr.optString(i, "").trim()
            if (q.isNotBlank() && !qualitiesList.contains(q)) qualitiesList.add(q)
          }
        }
        CastPlaybackStatus(
          deviceName = obj.optString("deviceName", device.deviceName),
          ip = obj.optString("ip", device.ip),
          port = obj.optInt("port", device.port),
          accountToken = obj.optString("accountToken", cleanToken),
          maskedEmail = obj.optString("maskedEmail", ""),
          isPlaying = obj.optBoolean("isPlaying", false),
          title = obj.optString("title", ""),
          mediaUrl = obj.optString("mediaUrl", ""),
          positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
          durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
          volumePercent = obj.optInt("volumePercent", 0).coerceIn(0, 100),
          isMuted = obj.optBoolean("isMuted", false),
          watchPageUrl = obj.optString("watchPageUrl", ""),
          portalId = obj.optString("portalId", ""),
          mediaType = obj.optString("mediaType", ""),
          seasonNumber = obj.optInt("seasonNumber", 0).coerceAtLeast(0),
          episodeNumber = obj.optInt("episodeNumber", 0).coerceAtLeast(0),
          activeServerName = obj.optString("activeServerName", ""),
          activeServerIndex = obj.optInt("activeServerIndex", -1),
          availableServers = serversList,
          selectedQuality = obj.optString("selectedQuality", ""),
          detectedQualities = qualitiesList,
          hasNextEpisode = obj.optBoolean("hasNextEpisode", false),
          nextEpisodeTitle = obj.optString("nextEpisodeTitle", ""),
          isWatched = obj.optBoolean("isWatched", false),
          subtitleLabel = obj.optString("subtitleLabel", ""),
          isRecovering = obj.optBoolean("isRecovering", false),
          recoveryStatusMessage = obj.optString("recoveryStatusMessage", "")
        )
      }
    } catch (_: Throwable) {
      null
    }
  }

  suspend fun sendPlay(
    device: CastDeviceInfo,
    accountToken: String,
    playRequest: CastPlayRequest
  ): CastApiResult = withContext(Dispatchers.IO) {
    val headersJson = JSONObject()
    for ((k, v) in playRequest.headers) {
      if (k.isNotBlank() && v.isNotBlank()) headersJson.put(k, v)
    }
    val serversArray = JSONArray()
    for (srv in playRequest.alternativeServers) {
      if (srv.embedUrl.isNotBlank() || srv.directStreamUrl.isNotBlank()) {
        serversArray.put(
          JSONObject().apply {
            put("name", srv.name)
            put("embedUrl", srv.embedUrl)
            put("isDirectEmbed", srv.isDirectEmbed)
            put("directStreamUrl", srv.directStreamUrl)
          }
        )
      }
    }
    val episodesArray = JSONArray()
    for (ep in playRequest.episodes.take(CastProtocol.MAX_CAST_EPISODES)) {
      if (ep.url.isNotBlank() && ep.number > 0) {
        episodesArray.put(
          JSONObject().apply {
            put("number", ep.number)
            put("title", ep.title)
            put("url", ep.url)
            if (ep.seasonNumber > 0) put("seasonNumber", ep.seasonNumber)
          }
        )
      }
    }
    val payload = JSONObject().apply {
      put("mediaUrl", playRequest.mediaUrl)
      put("title", playRequest.title)
      put("posterUrl", playRequest.posterUrl)
      put("refererUrl", playRequest.refererUrl)
      put("userAgent", playRequest.userAgent)
      put("headers", headersJson)
      put("subtitleUrl", playRequest.subtitleUrl)
      put("startPositionMs", playRequest.startPositionMs.coerceAtLeast(0L))
      put("isLive", playRequest.isLive)
      put("watchPageUrl", playRequest.watchPageUrl)
      put("portalId", playRequest.portalId)
      put("serverName", playRequest.serverName)
      put("selectedServerIndex", playRequest.selectedServerIndex)
      put("alternativeServers", serversArray)
      put("selectedQuality", playRequest.selectedQuality)
      put("mediaType", playRequest.mediaType)
      put("seriesTitle", playRequest.seriesTitle)
      put("seasonNumber", playRequest.seasonNumber)
      put("episodeNumber", playRequest.episodeNumber)
      put("episodes", episodesArray)
      put("nextEpisodeUrl", playRequest.nextEpisodeUrl)
      put("nextEpisodeTitle", playRequest.nextEpisodeTitle)
      put("traktId", playRequest.traktId)
      put("tmdbId", playRequest.tmdbId)
      put("preferredServerName", playRequest.effectivePreferredServerName)
      put("resumePositionMs", playRequest.effectiveResumePositionMs)
    }
    postJson(device, "/play", accountToken, payload)
  }

  suspend fun sendControl(
    device: CastDeviceInfo,
    accountToken: String,
    action: CastControlAction,
    positionMs: Long = 0L,
    value: String = ""
  ): CastApiResult = withContext(Dispatchers.IO) {
    val payload = JSONObject().apply {
      put("action", action.wireName)
      if (action == CastControlAction.SEEK_TO) {
        put("positionMs", positionMs.coerceAtLeast(0L))
      }
      if (value.isNotBlank()) {
        put("value", value)
      }
    }
    postJson(device, "/control", accountToken, payload)
  }

  suspend fun sendDpad(
    device: CastDeviceInfo,
    accountToken: String,
    key: CastDpadKey
  ): CastApiResult = withContext(Dispatchers.IO) {
    val payload = JSONObject().apply {
      put("key", key.wireName)
    }
    postJson(device, "/dpad", accountToken, payload)
  }

  suspend fun sendRemoteCommand(
    device: CastDeviceInfo,
    accountToken: String,
    command: CastRemoteCommand
  ): CastApiResult = withContext(Dispatchers.IO) {
    val payload = try {
      JSONObject(command.toJsonString())
    } catch (_: Throwable) {
      return@withContext CastApiResult.Error("أمر ريموت غير صالح")
    }
    postJson(device, "/remote", accountToken, payload)
  }

  private fun postJson(
    device: CastDeviceInfo,
    path: String,
    accountToken: String,
    jsonBody: JSONObject
  ): CastApiResult {
    val cleanToken = accountToken.trim().lowercase()
    if (cleanToken.isEmpty()) {
      return CastApiResult.Error("يرجى تسجيل الدخول بالإيميل أولاً")
    }
    val url = "http://${device.ip}:${device.port}$path"
    return try {
      val request = Request.Builder()
        .url(url)
        .header(CastProtocol.HEADER_ACCOUNT_TOKEN, cleanToken)
        .post(jsonBody.toString().toRequestBody(JSON_MEDIA_TYPE))
        .build()
      httpClient.newCall(request).execute().use { resp ->
        val raw = resp.body?.string().orEmpty()
        if (resp.code == 403) {
          return CastApiResult.Error("الحساب غير متطابق على الشاشة", 403)
        }
        if (resp.isSuccessful) {
          val msg = try { JSONObject(raw).optString("message", "ok") } catch (_: Throwable) { "ok" }
          CastApiResult.Success(msg)
        } else {
          val err = try { JSONObject(raw).optString("error", "HTTP ${resp.code}") } catch (_: Throwable) { "HTTP ${resp.code}" }
          CastApiResult.Error(err, resp.code)
        }
      }
    } catch (_: Throwable) {
      CastApiResult.Error("انقطع الاتصال بالشاشة (${device.ip})")
    }
  }
}
