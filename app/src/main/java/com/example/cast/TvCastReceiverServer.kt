package com.example.cast

import android.content.Context
import android.net.wifi.WifiManager
import com.example.data.AppDiagnosticsLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.Locale

/**
 * Zero-GMS local Wi-Fi receiver running on Dispatchers.IO:
 * - UDP auto-discovery listener on port 47891 (replies ONLY when SHA-256 accountToken matches)
 * - Embedded HTTP JSON server on port 47892 (enforces X-Account-Token on every request)
 */
class TvCastReceiverServer(
  context: Context,
  private val activeEmailProvider: () -> String,
  private val deviceNameProvider: () -> String
) {
  private val appContext = context.applicationContext
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _isRunningFlow = MutableStateFlow(false)
  val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

  private val _lastErrorFlow = MutableStateFlow<String?>(null)
  val lastErrorFlow: StateFlow<String?> = _lastErrorFlow.asStateFlow()

  @Volatile private var udpSocket: DatagramSocket? = null
  @Volatile private var httpServerSocket: ServerSocket? = null
  private var udpJob: Job? = null
  private var httpJob: Job? = null
  private var multicastLock: WifiManager.MulticastLock? = null

  @Synchronized
  fun start() {
    if (_isRunningFlow.value && udpJob?.isActive == true && httpJob?.isActive == true) return
    stop()
    _lastErrorFlow.value = null
    acquireMulticastLock()

    try {
      val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(CastProtocol.HTTP_SERVER_PORT))
      }
      httpServerSocket = server

      val datagram = DatagramSocket(null).apply {
        reuseAddress = true
        broadcast = true
        bind(InetSocketAddress(CastProtocol.UDP_DISCOVERY_PORT))
        soTimeout = 1500
      }
      udpSocket = datagram

      _isRunningFlow.value = true
      AppDiagnosticsLogger.log(
        "CastReceiver",
        "Started LAN receiver on UDP:${CastProtocol.UDP_DISCOVERY_PORT} / HTTP:${CastProtocol.HTTP_SERVER_PORT}"
      )

      udpJob = scope.launch { runUdpDiscoveryLoop(datagram) }
      httpJob = scope.launch { runHttpAcceptLoop(server) }
    } catch (t: Throwable) {
      _lastErrorFlow.value = t.message ?: t.javaClass.simpleName
      AppDiagnosticsLogger.log(
        "CastReceiver",
        "Failed to start receiver: ${t.javaClass.simpleName}: ${t.message}",
        isError = true
      )
      stop()
    }
  }

  @Synchronized
  fun stop() {
    _isRunningFlow.value = false
    udpJob?.cancel()
    udpJob = null
    httpJob?.cancel()
    httpJob = null
    try { udpSocket?.close() } catch (_: Throwable) {}
    udpSocket = null
    try { httpServerSocket?.close() } catch (_: Throwable) {}
    httpServerSocket = null
    releaseMulticastLock()
  }

  private fun acquireMulticastLock() {
    try {
      val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
      if (multicastLock == null) {
        multicastLock = wm.createMulticastLock("assertv_cast_discovery").apply {
          setReferenceCounted(false)
        }
      }
      if (multicastLock?.isHeld == false) {
        multicastLock?.acquire()
      }
    } catch (_: Throwable) {}
  }

  private fun releaseMulticastLock() {
    try {
      if (multicastLock?.isHeld == true) {
        multicastLock?.release()
      }
    } catch (_: Throwable) {}
  }

  private fun runUdpDiscoveryLoop(socket: DatagramSocket) {
    val buffer = ByteArray(CastProtocol.MAX_UDP_PACKET_BYTES)
    while (scope.isActive && !socket.isClosed && _isRunningFlow.value) {
      try {
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        val payload = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
        if (!payload.startsWith(CastProtocol.DISCOVER_PREFIX)) continue

        val expectedEmail = activeEmailProvider()
        val expectedToken = CastAccountIdentity.computeAccountToken(expectedEmail)
        if (expectedToken.isEmpty()) continue

        val incomingToken = payload.removePrefix(CastProtocol.DISCOVER_PREFIX).trim()
        // Never reply to discovery packets from other accounts
        if (!CastAccountIdentity.tokensEqual(expectedToken, incomingToken)) continue

        val localIp = CastAccountIdentity.getLocalWifiIp(appContext).ifBlank { continue }
        val nowPlaying = CastPlaybackBridge.localPlaybackFlow.value.title
        val responseJson = JSONObject().apply {
          put("deviceName", deviceNameProvider())
          put("ip", localIp)
          put("port", CastProtocol.HTTP_SERVER_PORT)
          put("accountToken", expectedToken)
          put("nowPlaying", nowPlaying)
        }.toString()

        val respBytes = responseJson.toByteArray(Charsets.UTF_8)
        val reply = DatagramPacket(respBytes, respBytes.size, packet.address, packet.port)
        socket.send(reply)
      } catch (_: SocketTimeoutException) {
        // Normal loop tick to re-check cancellation state
      } catch (_: SocketException) {
        if (socket.isClosed || !_isRunningFlow.value) break
      } catch (_: Throwable) {
      }
    }
  }

  private fun runHttpAcceptLoop(server: ServerSocket) {
    while (scope.isActive && !server.isClosed && _isRunningFlow.value) {
      try {
        val client = server.accept()
        scope.launch {
          handleHttpClient(client)
        }
      } catch (_: SocketException) {
        if (server.isClosed || !_isRunningFlow.value) break
      } catch (_: Throwable) {
      }
    }
  }

  private fun handleHttpClient(socket: Socket) {
    socket.use { client ->
      try {
        client.soTimeout = 5000
        val input = BufferedInputStream(client.getInputStream())
        val output = client.getOutputStream()

        val request = readHttpRequest(input) ?: run {
          writeJsonResponse(output, 400, "Bad Request", errorJson("طلب غير صالح"))
          return
        }

        val activeEmail = activeEmailProvider()
        val expectedToken = CastAccountIdentity.computeAccountToken(activeEmail)
        if (expectedToken.isEmpty()) {
          writeJsonResponse(
            output,
            503,
            "Service Unavailable",
            errorJson("لم يتم تسجيل الدخول بإيميل على الشاشة بعد")
          )
          return
        }

        val headerToken = request.headers[CastProtocol.HEADER_ACCOUNT_TOKEN.lowercase(Locale.ROOT)].orEmpty()
        if (!CastAccountIdentity.tokensEqual(expectedToken, headerToken)) {
          writeJsonResponse(
            output,
            403,
            "Forbidden",
            errorJson("الحساب غير متطابق — يجب تسجيل الدخول بنفس الإيميل")
          )
          return
        }

        when {
          request.method == "GET" && (request.path == "/ping" || request.path == "/status") -> {
            val statusJson = buildStatusJson(activeEmail, expectedToken)
            writeJsonResponse(output, 200, "OK", statusJson)
          }

          request.method == "POST" && request.path == "/play" -> {
            handlePlayRequest(request.body, output)
          }

          request.method == "POST" && request.path == "/control" -> {
            handleControlRequest(request.body, output)
          }

          request.method == "POST" && request.path == "/dpad" -> {
            handleDpadRequest(request.body, output)
          }

          request.method == "POST" && request.path == "/remote" -> {
            handleRemoteRequest(request.body, output)
          }

          else -> {
            writeJsonResponse(output, 404, "Not Found", errorJson("المسار غير موجود"))
          }
        }
      } catch (_: Throwable) {
      }
    }
  }

  private fun buildStatusJson(activeEmail: String, accountToken: String): String {
    val snapshot = CastPlaybackBridge.localPlaybackFlow.value
    val (volumePercent, isMuted) = CastPlaybackBridge.getVolumeState(appContext)
    val serversArr = JSONArray()
    for (srv in snapshot.availableServers) {
      serversArr.put(
        JSONObject().apply {
          put("name", srv.name)
          put("embedUrl", srv.embedUrl)
          put("isDirectEmbed", srv.isDirectEmbed)
          put("directStreamUrl", srv.directStreamUrl)
        }
      )
    }
    val qualitiesArr = JSONArray()
    for (q in snapshot.detectedQualities) {
      if (q.isNotBlank()) qualitiesArr.put(q)
    }
    return JSONObject().apply {
      put("ok", true)
      put("deviceName", deviceNameProvider())
      put("ip", CastAccountIdentity.getLocalWifiIp(appContext))
      put("port", CastProtocol.HTTP_SERVER_PORT)
      put("accountToken", accountToken)
      put("maskedEmail", CastAccountIdentity.maskEmail(activeEmail))
      put("nowPlaying", snapshot.title)
      put("isPlaying", snapshot.isPlaying)
      put("title", snapshot.title)
      put("mediaUrl", snapshot.mediaUrl)
      put("positionMs", snapshot.positionMs)
      put("durationMs", snapshot.durationMs)
      put("volumePercent", volumePercent)
      put("isMuted", isMuted)
      put("watchPageUrl", snapshot.watchPageUrl)
      put("portalId", snapshot.portalId)
      put("mediaType", snapshot.mediaType)
      put("seasonNumber", snapshot.seasonNumber)
      put("episodeNumber", snapshot.episodeNumber)
      put("activeServerName", snapshot.activeServerName)
      put("activeServerIndex", snapshot.activeServerIndex)
      put("availableServers", serversArr)
      put("selectedQuality", snapshot.selectedQuality)
      put("detectedQualities", qualitiesArr)
      put("hasNextEpisode", snapshot.hasNextEpisode)
      put("nextEpisodeTitle", snapshot.nextEpisodeTitle)
      put("isWatched", snapshot.isWatched)
      put("subtitleLabel", snapshot.subtitleLabel)
      put("isRecovering", snapshot.isRecovering)
      put("recoveryStatusMessage", snapshot.recoveryStatusMessage)
    }.toString()
  }

  private fun handlePlayRequest(body: String, output: OutputStream) {
    val json = try {
      JSONObject(body)
    } catch (_: Throwable) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("صيغة JSON غير صالحة"))
      return
    }

    val mediaUrl = json.optString("mediaUrl", "").trim()
      .ifBlank { json.optString("url", "").trim() }
    val watchPageUrl = json.optString("watchPageUrl", "").trim()
    val hasValidMediaUrl = mediaUrl.startsWith("http://", ignoreCase = true) ||
      mediaUrl.startsWith("https://", ignoreCase = true)
    val hasValidWatchLink = watchPageUrl.startsWith("http://", ignoreCase = true) ||
      watchPageUrl.startsWith("https://", ignoreCase = true)
    // Primary Link-Handover contract: accept watchPageUrl even when mediaUrl is empty!
    if (!hasValidWatchLink && !hasValidMediaUrl) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("رابط المشاهدة أو البث غير صالح"))
      return
    }

    val headersMap = LinkedHashMap<String, String>()
    val headersObj = json.optJSONObject("headers")
    if (headersObj != null) {
      val keys = headersObj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val v = headersObj.optString(k, "").trim()
        if (k.isNotBlank() && v.isNotBlank()) {
          headersMap[k] = v
        }
      }
    }

    val refererUrl = json.optString("refererUrl", "").trim()
      .ifBlank { json.optString("referer", "").trim() }
      .ifBlank {
        headersMap.entries.firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value.orEmpty()
      }
    val userAgent = json.optString("userAgent", "").trim()
      .ifBlank {
        headersMap.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value.orEmpty()
      }

    val altServers = mutableListOf<CastAlternativeServer>()
    val serversArr = json.optJSONArray("alternativeServers")
    if (serversArr != null) {
      for (i in 0 until serversArr.length()) {
        val item = serversArr.optJSONObject(i) ?: continue
        val embed = item.optString("embedUrl", "").trim()
        val direct = item.optString("directStreamUrl", "").trim()
        if (embed.isNotBlank() || direct.isNotBlank()) {
          altServers.add(
            CastAlternativeServer(
              name = item.optString("name", "Server ${i + 1}").trim().ifBlank { "Server ${i + 1}" },
              embedUrl = embed,
              isDirectEmbed = item.optBoolean("isDirectEmbed", true),
              directStreamUrl = direct
            )
          )
        }
      }
    }

    val episodesList = mutableListOf<CastEpisodeSummary>()
    val epsArr = json.optJSONArray("episodes")
    if (epsArr != null) {
      val maxEps = minOf(epsArr.length(), CastProtocol.MAX_CAST_EPISODES)
      for (i in 0 until maxEps) {
        val epObj = epsArr.optJSONObject(i) ?: continue
        val epNum = epObj.optInt("number", 0)
        val epUrl = epObj.optString("url", "").trim()
        if (epNum > 0 && epUrl.isNotBlank()) {
          episodesList.add(
            CastEpisodeSummary(
              number = epNum,
              title = epObj.optString("title", "").trim(),
              url = epUrl,
              seasonNumber = epObj.optInt("seasonNumber", 0)
            )
          )
        }
      }
    }

    val preferredServerName = json.optString("preferredServerName", "").trim()
      .ifBlank { json.optString("serverName", "").trim() }
    val resumePosMs = maxOf(
      json.optLong("resumePositionMs", 0L),
      json.optLong("startPositionMs", 0L)
    ).coerceAtLeast(0L)
    val playRequest = CastPlayRequest(
      mediaUrl = if (hasValidMediaUrl) mediaUrl else "",
      title = json.optString("title", "").trim(),
      posterUrl = json.optString("posterUrl", "").trim()
        .ifBlank { json.optString("poster", "").trim() },
      refererUrl = refererUrl,
      userAgent = userAgent,
      headers = headersMap,
      subtitleUrl = json.optString("subtitleUrl", "").trim()
        .ifBlank { json.optString("subtitle", "").trim() },
      startPositionMs = resumePosMs,
      isLive = json.optBoolean("isLive", false),
      watchPageUrl = if (hasValidWatchLink) watchPageUrl else "",
      portalId = json.optString("portalId", "").trim(),
      serverName = preferredServerName,
      selectedServerIndex = json.optInt("selectedServerIndex", -1),
      alternativeServers = altServers,
      selectedQuality = json.optString("selectedQuality", "").trim(),
      mediaType = json.optString("mediaType", "").trim(),
      seriesTitle = json.optString("seriesTitle", "").trim(),
      seasonNumber = json.optInt("seasonNumber", 0).coerceAtLeast(0),
      episodeNumber = json.optInt("episodeNumber", 0).coerceAtLeast(0),
      episodes = episodesList,
      nextEpisodeUrl = json.optString("nextEpisodeUrl", "").trim(),
      nextEpisodeTitle = json.optString("nextEpisodeTitle", "").trim(),
      traktId = json.optLong("traktId", 0L).coerceAtLeast(0L),
      tmdbId = json.optLong("tmdbId", 0L).coerceAtLeast(0L),
      preferredServerName = preferredServerName,
      resumePositionMs = resumePosMs
    )

    CastPlaybackBridge.emitPlayRequest(playRequest)
    AppDiagnosticsLogger.log(
      "CastReceiver",
      "Accepted /play (mode=${if (hasValidWatchLink && !hasValidMediaUrl) "LINK_HANDOVER" else "STREAM"}): ${playRequest.title.ifBlank { watchPageUrl.ifBlank { mediaUrl }.take(80) }} | type=${playRequest.mediaType.ifBlank { "auto" }} S${playRequest.seasonNumber}E${playRequest.episodeNumber} trakt=${playRequest.traktId} tmdb=${playRequest.tmdbId} eps=${episodesList.size} srv=#${playRequest.selectedServerIndex}(${playRequest.effectivePreferredServerName}) alts=${altServers.size} q=${playRequest.selectedQuality.ifBlank { "auto" }} pos=${resumePosMs}ms"
    )
    writeJsonResponse(
      output,
      200,
      "OK",
      JSONObject().apply {
        put("ok", true)
        put("message", "تم بدء التشغيل على الشاشة")
      }.toString()
    )
  }

  private fun handleControlRequest(body: String, output: OutputStream) {
    val json = try {
      JSONObject(body)
    } catch (_: Throwable) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("صيغة JSON غير صالحة"))
      return
    }
    val actionRaw = json.optString("action", "").trim()
      .ifBlank { json.optString("command", "").trim() }
    val action = CastControlAction.fromWire(actionRaw)
    if (action == null) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("أمر تحكم غير مدعوم"))
      return
    }
    val positionMs = json.optLong("positionMs", 0L).coerceAtLeast(0L)
    val value = json.optString("value", "").trim()
    CastPlaybackBridge.dispatchControl(appContext, action, positionMs, value)
    writeJsonResponse(
      output,
      200,
      "OK",
      JSONObject().apply {
        put("ok", true)
        put("action", action.wireName)
        if (value.isNotBlank()) put("value", value)
      }.toString()
    )
  }

  private fun handleDpadRequest(body: String, output: OutputStream) {
    val json = try {
      JSONObject(body)
    } catch (_: Throwable) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("صيغة JSON غير صالحة"))
      return
    }
    val keyRaw = json.optString("key", "").trim()
      .ifBlank { json.optString("action", "").trim() }
    val dpadKey = CastDpadKey.fromWire(keyRaw)
    val dispatched = if (dpadKey != null) {
      CastPlaybackBridge.dispatchDpadKey(appContext, dpadKey)
    } else if (json.has("keycode")) {
      val kc = json.optInt("keycode", -1)
      if (kc > 0) CastPlaybackBridge.dispatchKeyCode(kc) else false
    } else {
      writeJsonResponse(output, 400, "Bad Request", errorJson("مفتاح تحكم غير مدعوم"))
      return
    }

    writeJsonResponse(
      output,
      200,
      "OK",
      JSONObject().apply {
        put("ok", dispatched)
        put("key", keyRaw)
      }.toString()
    )
  }

  private fun handleRemoteRequest(body: String, output: OutputStream) {
    val json = try {
      JSONObject(body)
    } catch (_: Throwable) {
      writeJsonResponse(output, 400, "Bad Request", errorJson("صيغة JSON غير صالحة"))
      return
    }
    val type = json.optString("type", "").trim().lowercase()
    when (type) {
      "key" -> {
        val keyRaw = json.optString("key", "").trim()
        val dpadKey = CastDpadKey.fromWire(keyRaw)
        if (dpadKey == null) {
          writeJsonResponse(output, 400, "Bad Request", errorJson("مفتاح غير مدعوم"))
          return
        }
        val ok = CastPlaybackBridge.dispatchDpadKey(appContext, dpadKey)
        writeJsonResponse(output, 200, "OK", JSONObject().put("ok", ok).put("type", "key").put("key", dpadKey.wireName).toString())
      }
      "volume" -> {
        val actRaw = json.optString("action", "").trim().lowercase()
        val action = when (actRaw) {
          "vol_up", "volume_up", "up" -> CastControlAction.VOLUME_UP
          "vol_down", "volume_down", "down" -> CastControlAction.VOLUME_DOWN
          "mute_toggle", "mute" -> CastControlAction.MUTE
          else -> {
            writeJsonResponse(output, 400, "Bad Request", errorJson("أمر صوت غير مدعوم"))
            return
          }
        }
        CastPlaybackBridge.dispatchControl(appContext, action)
        com.example.data.AppDiagnosticsLogger.log("CastRemote", "[CastRemote] rx volume=${action.wireName}")
        val (pct, muted) = CastPlaybackBridge.getVolumeState(appContext)
        writeJsonResponse(
          output,
          200,
          "OK",
          JSONObject()
            .put("ok", true)
            .put("type", "volume")
            .put("action", actRaw)
            .put("volumePercent", pct)
            .put("isMuted", muted)
            .toString()
        )
      }
      "action" -> {
        val actRaw = json.optString("action", "").trim().lowercase()
        val query = json.optString("query", "").trim()
        val action = when (actRaw) {
          "go_home", "home" -> CastControlAction.GO_HOME
          "open_search", "search" -> CastControlAction.OPEN_SEARCH
          "open_settings", "settings" -> CastControlAction.OPEN_SETTINGS
          "open_episodes", "episodes" -> CastControlAction.OPEN_EPISODES
          else -> CastControlAction.fromWire(actRaw)
        }
        if (action == null) {
          writeJsonResponse(output, 400, "Bad Request", errorJson("إجراء غير مدعوم"))
          return
        }
        CastPlaybackBridge.dispatchControl(appContext, action, value = query)
        com.example.data.AppDiagnosticsLogger.log(
          "CastRemote",
          "[CastRemote] rx action=${action.wireName}${if (query.isNotBlank()) " q='$query'" else ""}"
        )
        writeJsonResponse(
          output,
          200,
          "OK",
          JSONObject()
            .put("ok", true)
            .put("type", "action")
            .put("action", action.wireName)
            .toString()
        )
      }
      else -> {
        writeJsonResponse(output, 400, "Bad Request", errorJson("نوع الأمر غير مدعوم"))
      }
    }
  }

  private data class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String
  )

  private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
    val requestLine = readAsciiLine(input, 2048) ?: return null
    if (requestLine.isBlank()) return null
    val parts = requestLine.split(' ')
    if (parts.size < 2) return null
    val method = parts[0].trim().uppercase(Locale.ROOT)
    val rawPath = parts[1].trim()
    val path = rawPath.substringBefore('?')

    val headers = LinkedHashMap<String, String>()
    var headerCount = 0
    while (headerCount < 64) {
      val line = readAsciiLine(input, 4096) ?: return null
      if (line.isEmpty()) break
      val colonIdx = line.indexOf(':')
      if (colonIdx > 0) {
        val name = line.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
        val value = line.substring(colonIdx + 1).trim()
        headers[name] = value
      }
      headerCount++
    }

    val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
    if (contentLength > CastProtocol.MAX_HTTP_BODY_BYTES) return null

    val bodyBytes = if (contentLength > 0) {
      val buf = ByteArray(contentLength)
      var offset = 0
      while (offset < contentLength) {
        val read = input.read(buf, offset, contentLength - offset)
        if (read <= 0) break
        offset += read
      }
      buf.copyOf(offset)
    } else {
      ByteArray(0)
    }

    return HttpRequest(
      method = method,
      path = path,
      headers = headers,
      body = String(bodyBytes, Charsets.UTF_8)
    )
  }

  private fun readAsciiLine(input: BufferedInputStream, maxBytes: Int): String? {
    val out = ByteArrayOutputStream()
    while (out.size() < maxBytes) {
      val b = input.read()
      if (b == -1) {
        return if (out.size() == 0) null else String(out.toByteArray(), Charsets.ISO_8859_1).trimEnd('\r')
      }
      if (b == '\n'.code) {
        return String(out.toByteArray(), Charsets.ISO_8859_1).trimEnd('\r')
      }
      out.write(b)
    }
    return String(out.toByteArray(), Charsets.ISO_8859_1).trimEnd('\r')
  }

  private fun writeJsonResponse(output: OutputStream, statusCode: Int, statusText: String, jsonBody: String) {
    val bytes = jsonBody.toByteArray(Charsets.UTF_8)
    val header = buildString {
      append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
      append("Content-Type: application/json; charset=utf-8\r\n")
      append("Content-Length: ").append(bytes.size).append("\r\n")
      append("Connection: close\r\n")
      append("\r\n")
    }.toByteArray(Charsets.ISO_8859_1)
    output.write(header)
    output.write(bytes)
    output.flush()
  }

  private fun errorJson(message: String): String =
    JSONObject().apply {
      put("ok", false)
      put("error", message)
    }.toString()
}
