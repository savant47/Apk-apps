package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lightweight off-main-thread probe for Akwam direct progressive MP4 URLs.
 * - Uses the existing Referer and User-Agent without modifying request headers or adding Origin experiments.
 * - Measures first-byte latency (`firstByteMs`) and total probe latency (`totalMs`).
 * - Logs `[AKWAM_PROBE] status=<code> contentType=<ct> acceptRanges=<ar> contentLength=<cl> firstByteMs=<fb> totalMs=<tot> finalUrlHost=<h>`.
 */
object AkwamStreamProbe {

  private const val PROBE_TIMEOUT_MS = 4_000L

  data class ProbeResult(
    val statusCode: Int,
    val contentType: String,
    val acceptRanges: String,
    val contentLength: String,
    val firstByteMs: Long,
    val totalMs: Long,
    val finalUrlHost: String,
    val isAliveProgressiveMp4: Boolean
  )

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  private fun hostOf(url: String): String {
    return try {
      URI(url).host?.lowercase(Locale.US).orEmpty()
    } catch (_: Throwable) {
      url.substringAfter("://", "").substringBefore('/').lowercase(Locale.US)
    }
  }

  suspend fun probe(
    url: String,
    referer: String = "",
    userAgent: String = "",
    cookies: String = ""
  ): ProbeResult = withContext(Dispatchers.IO) {
    val startMs = System.currentTimeMillis()
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http", ignoreCase = true)) {
      return@withContext ProbeResult(0, "", "", "", 0L, 0L, "", false)
    }

    val builder = Request.Builder()
      .url(cleanUrl)
      .header("Range", "bytes=0-1023")
      .get()
    if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
    if (referer.isNotBlank()) builder.header("Referer", referer)
    if (cookies.isNotBlank()) builder.header("Cookie", cookies)

    var code = 0
    var ct = ""
    var ar = ""
    var cl = ""
    var finalHost = hostOf(cleanUrl)
    var firstByteMs = -1L

    try {
      client.newCall(builder.build()).execute().use { resp ->
        code = resp.code
        ct = resp.header("Content-Type").orEmpty()
        ar = resp.header("Accept-Ranges").orEmpty()
        cl = resp.header("Content-Range")?.substringAfter('/', "")?.takeIf { it.isNotBlank() && it != "*" }
          ?: resp.header("Content-Length").orEmpty()
        finalHost = hostOf(resp.request.url.toString())
        val stream = resp.body?.byteStream()
        if (stream != null) {
          val firstByte = stream.read()
          if (firstByte >= 0) {
            firstByteMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
          }
        }
      }
    } catch (_: Throwable) {
      // Keep status=0 / firstByteMs=-1
    }

    val totalMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
    val isHtml = ct.contains("text/html", ignoreCase = true)
    val hasByteRanges = ar.equals("bytes", ignoreCase = true) || code == 206
    val isVideoOrOctet = ct.contains("video/mp4", ignoreCase = true) ||
      ct.contains("video", ignoreCase = true) ||
      (ct.contains("application/octet-stream", ignoreCase = true) && hasByteRanges)
    val isAliveProgressive = (code == 200 || code == 206) && !isHtml && isVideoOrOctet

    AppDiagnosticsLogger.log(
      "AKWAM_PROBE",
      "[AKWAM_PROBE] status=$code contentType=${ct.ifBlank { "-" }} acceptRanges=${ar.ifBlank { "-" }} contentLength=${cl.ifBlank { "-" }} firstByteMs=$firstByteMs totalMs=$totalMs finalUrlHost=${finalHost.ifBlank { "-" }}",
      isError = !isAliveProgressive
    )

    ProbeResult(
      statusCode = code,
      contentType = ct,
      acceptRanges = ar,
      contentLength = cl,
      firstByteMs = firstByteMs,
      totalMs = totalMs,
      finalUrlHost = finalHost,
      isAliveProgressiveMp4 = isAliveProgressive
    )
  }
}
