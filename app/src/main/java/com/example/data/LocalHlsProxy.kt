package com.example.data

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight local HTTP proxy bound to 127.0.0.1 for HLS playlists and segments.
 * Fixes 403 / Referer-locked / relative-URI streams with minimal RAM overhead (8 KB streaming buffer).
 */
object LocalHlsProxy {
  private const val MAX_REDIRECTS = 5
  private const val BUFFER_SIZE = 8 * 1024
  private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024
  private const val CONNECT_TIMEOUT_MS = 10_000
  private const val READ_TIMEOUT_MS = 15_000

  private val running = AtomicBoolean(false)
  private var serverSocket: ServerSocket? = null
  private var acceptThread: Thread? = null
  private var workerPool: ExecutorService? = null
  @Volatile private var boundPort: Int = -1

  private val uriAttrRegex = Regex("""URI="([^"]+)"""")

  fun isProxyUrl(url: String): Boolean {
    return url.startsWith("http://127.0.0.1:") && url.contains("/p?")
  }

  @Synchronized
  fun ensureStarted(): Int {
    if (running.get() && boundPort > 0 && serverSocket?.isClosed == false) {
      return boundPort
    }
    stop()
    val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    val port = socket.localPort
    val pool = Executors.newFixedThreadPool(4)
    serverSocket = socket
    workerPool = pool
    boundPort = port
    running.set(true)

    val thread = Thread({
      while (running.get()) {
        try {
          val client = socket.accept()
          pool.execute { handleClient(client) }
        } catch (_: Throwable) {
          if (!running.get()) break
        }
      }
    }, "LocalHlsProxy-Accept")
    thread.isDaemon = true
    acceptThread = thread
    thread.start()

    AppDiagnosticsLogger.log("PROXY", "[PROXY] started on 127.0.0.1:$port")
    return port
  }

  @Synchronized
  fun stop() {
    running.set(false)
    boundPort = -1
    try {
      serverSocket?.close()
    } catch (_: Throwable) {}
    serverSocket = null
    try {
      workerPool?.shutdownNow()
    } catch (_: Throwable) {}
    workerPool = null
    acceptThread = null
  }

  fun buildProxyUrl(originalUrl: String, referer: String, userAgent: String): String {
    val port = ensureStarted()
    val u = enc(originalUrl)
    val r = enc(referer)
    val ua = enc(userAgent)
    return "http://127.0.0.1:$port/p?u=$u&r=$r&ua=$ua"
  }

  private fun enc(value: String): String {
    return try {
      URLEncoder.encode(value, "UTF-8")
    } catch (_: Throwable) {
      value
    }
  }

  private fun dec(value: String): String {
    return try {
      URLDecoder.decode(value, "UTF-8")
    } catch (_: Throwable) {
      value
    }
  }

  private fun originOf(rawUrl: String): String {
    return try {
      val uri = URI(rawUrl.trim())
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        "${uri.scheme}://${uri.host}$portPart"
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  private fun safeUpstreamLabel(rawUrl: String): String {
    return AppDiagnosticsLogger.maskSensitiveLogData(rawUrl).take(120)
  }

  private fun handleClient(client: Socket) {
    client.use { sock ->
      try {
        sock.soTimeout = READ_TIMEOUT_MS
        val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
        val out = sock.getOutputStream()

        val requestLine = reader.readLine() ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val target = parts[1]

        var rangeHeader: String? = null
        while (true) {
          val line = reader.readLine() ?: break
          if (line.isEmpty()) break
          val colon = line.indexOf(':')
          if (colon > 0) {
            val name = line.substring(0, colon).trim()
            if (name.equals("Range", ignoreCase = true)) {
              rangeHeader = line.substring(colon + 1).trim()
            }
          }
        }

        if (!target.startsWith("/p?")) {
          sendSimpleError(out, 404, "Not Found")
          return
        }

        val query = target.substringAfter("/p?")
        val params = LinkedHashMap<String, String>()
        for (pair in query.split("&")) {
          val eq = pair.indexOf('=')
          if (eq > 0) {
            params[pair.substring(0, eq)] = dec(pair.substring(eq + 1))
          }
        }

        val upstreamUrl = params["u"].orEmpty().trim()
        val origReferer = params["r"].orEmpty().trim()
        val userAgent = params["ua"].orEmpty().trim()
        if (!upstreamUrl.startsWith("http", ignoreCase = true)) {
          sendSimpleError(out, 400, "Bad Request")
          return
        }

        val result = openUpstreamWith403Retry(upstreamUrl, origReferer, userAgent, rangeHeader)
        val conn = result.conn
        val finalUrl = result.finalUrl
        val status = result.status

        try {
          if (result.retryLabel != null) {
            AppDiagnosticsLogger.log(
              "PROXY",
              "[PROXY] 403_retry_ok mode=${result.retryLabel} status=$status upstream=${safeUpstreamLabel(finalUrl)}"
            )
          }

          val contentType = conn.getHeaderField("Content-Type").orEmpty()
          val lowerPath = finalUrl.lowercase().substringBefore('?').substringBefore('#')
          val isPlaylist = lowerPath.endsWith(".m3u8") ||
            contentType.lowercase().contains("mpegurl")

          val stream = try {
            if (status in 200..399) conn.inputStream else conn.errorStream
          } catch (_: Throwable) {
            conn.errorStream
          }

          if (isPlaylist && status in 200..299 && stream != null) {
            val rawPlaylist = readBoundedText(stream, MAX_PLAYLIST_BYTES)
            val rewritten = rewritePlaylist(rawPlaylist, finalUrl, origReferer.ifBlank { originOf(finalUrl) }, userAgent)
            val bodyBytes = rewritten.toByteArray(Charsets.UTF_8)
            val header = buildString {
              append("HTTP/1.1 $status OK\r\n")
              append("Content-Type: application/vnd.apple.mpegurl\r\n")
              append("Content-Length: ${bodyBytes.size}\r\n")
              append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            out.write(bodyBytes)
            out.flush()
            AppDiagnosticsLogger.log(
              "PROXY",
              "[PROXY] kind=playlist status=$status bytes=${bodyBytes.size} upstream=${safeUpstreamLabel(finalUrl)}"
            )
          } else {
            val contentRange = conn.getHeaderField("Content-Range")
            val contentLength = conn.getHeaderField("Content-Length")
            val statusText = if (status == 206) "Partial Content" else if (status in 200..299) "OK" else "Error"
            val header = buildString {
              append("HTTP/1.1 $status $statusText\r\n")
              if (contentType.isNotBlank()) append("Content-Type: $contentType\r\n")
              if (!contentRange.isNullOrBlank()) append("Content-Range: $contentRange\r\n")
              if (!contentLength.isNullOrBlank()) append("Content-Length: $contentLength\r\n")
              append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(Charsets.ISO_8859_1))
            var totalBytes = 0L
            if (stream != null) {
              val buf = ByteArray(BUFFER_SIZE)
              stream.use { input ->
                while (true) {
                  val n = input.read(buf)
                  if (n <= 0) break
                  out.write(buf, 0, n)
                  totalBytes += n
                }
              }
            }
            out.flush()
            AppDiagnosticsLogger.log(
              "PROXY",
              "[PROXY] kind=segment status=$status bytes=$totalBytes upstream=${safeUpstreamLabel(finalUrl)}"
            )
          }
        } finally {
          try {
            conn.disconnect()
          } catch (_: Throwable) {}
        }
      } catch (t: Throwable) {
        AppDiagnosticsLogger.log(
          "PROXY",
          "[PROXY] kind=error status=502 bytes=0 reason=${t.javaClass.simpleName}",
          isError = true
        )
      }
    }
  }

  private data class UpstreamResult(
    val conn: HttpURLConnection,
    val finalUrl: String,
    val status: Int,
    val retryLabel: String? = null
  )

  private fun openUpstreamWith403Retry(
    url: String,
    origReferer: String,
    userAgent: String,
    rangeHeader: String?
  ): UpstreamResult {
    // Attempt 1: original Referer + Origin
    val first = openFollowingRedirects(url, origReferer, originOf(origReferer), userAgent, rangeHeader)
    if (first.status != 403) return first
    try { first.conn.disconnect() } catch (_: Throwable) {}

    // Attempt 2: Referer set to the site's own origin
    val siteOrigin = originOf(first.finalUrl)
    val siteOriginRef = if (siteOrigin.isNotBlank()) "$siteOrigin/" else ""
    val second = openFollowingRedirects(first.finalUrl, siteOriginRef, siteOrigin, userAgent, rangeHeader)
    if (second.status != 403) return second.copy(retryLabel = "origin")
    try { second.conn.disconnect() } catch (_: Throwable) {}

    // Attempt 3: no Referer / no Origin
    val third = openFollowingRedirects(first.finalUrl, "", "", userAgent, rangeHeader)
    return third.copy(retryLabel = "no_referer")
  }

  private fun openFollowingRedirects(
    startUrl: String,
    referer: String,
    origin: String,
    userAgent: String,
    rangeHeader: String?
  ): UpstreamResult {
    var currentUrl = startUrl
    for (hop in 0..MAX_REDIRECTS) {
      val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = CONNECT_TIMEOUT_MS
        readTimeout = READ_TIMEOUT_MS
        requestMethod = "GET"
        if (referer.isNotBlank()) setRequestProperty("Referer", referer)
        if (origin.isNotBlank()) setRequestProperty("Origin", origin)
        if (userAgent.isNotBlank()) setRequestProperty("User-Agent", userAgent)
        if (!rangeHeader.isNullOrBlank()) setRequestProperty("Range", rangeHeader)
      }
      val status = conn.responseCode
      if (status in listOf(301, 302, 303, 307, 308) && hop < MAX_REDIRECTS) {
        val location = conn.getHeaderField("Location").orEmpty().trim()
        conn.disconnect()
        if (location.isBlank()) {
          return UpstreamResult(conn, currentUrl, status)
        }
        currentUrl = resolveRelativeUrl(currentUrl, location)
        continue
      }
      return UpstreamResult(conn, currentUrl, status)
    }
    val fallbackConn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
      instanceFollowRedirects = false
      connectTimeout = CONNECT_TIMEOUT_MS
      readTimeout = READ_TIMEOUT_MS
    }
    return UpstreamResult(fallbackConn, currentUrl, fallbackConn.responseCode)
  }

  private fun resolveRelativeUrl(baseUrl: String, target: String): String {
    val clean = target.trim()
    if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
      return clean
    }
    return try {
      URI(baseUrl).resolve(clean).toString()
    } catch (_: Throwable) {
      clean
    }
  }

  private fun rewritePlaylist(
    playlistText: String,
    baseUrl: String,
    referer: String,
    userAgent: String
  ): String {
    val out = StringBuilder(playlistText.length + 256)
    for (rawLine in playlistText.lineSequence()) {
      val trimmed = rawLine.trim()
      if (trimmed.isEmpty()) {
        out.append('\n')
      } else if (trimmed.startsWith("#")) {
        val rewrittenTag = uriAttrRegex.replace(rawLine) { m ->
          val abs = resolveRelativeUrl(baseUrl, m.groupValues[1])
          "URI=\"${buildProxyUrl(abs, referer, userAgent)}\""
        }
        out.append(rewrittenTag).append('\n')
      } else {
        val abs = resolveRelativeUrl(baseUrl, trimmed)
        out.append(buildProxyUrl(abs, referer, userAgent)).append('\n')
      }
    }
    return out.toString()
  }

  private fun readBoundedText(input: InputStream, maxBytes: Int): String {
    val baos = ByteArrayOutputStream()
    val buf = ByteArray(BUFFER_SIZE)
    var total = 0
    input.use { stream ->
      while (total < maxBytes) {
        val n = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
        if (n <= 0) break
        baos.write(buf, 0, n)
        total += n
      }
    }
    return baos.toString(Charsets.UTF_8.name())
  }

  private fun sendSimpleError(out: OutputStream, code: Int, message: String) {
    val body = message.toByteArray(Charsets.UTF_8)
    val header = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
    out.write(header.toByteArray(Charsets.ISO_8859_1))
    out.write(body)
    out.flush()
  }
}
