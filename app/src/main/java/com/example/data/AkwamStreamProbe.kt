package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lightweight off-main-thread HEAD (fallback to Range: bytes=0-1023 GET, 4s timeout)
 * probe for Akwam direct progressive MP4 URLs.
 *
 * - Never sends bogus cross-origin `Origin: https://akwam.ss` headers on direct MP4 downloads.
 * - Follows HTTP and SSL redirects cleanly.
 * - Logs `[AKWAM_PROBE] status=<code> contentType=<ct> acceptRanges=<ar> len=<cl> finalUrlHost=<h> ms=<ms> headersMode=<mode>`.
 */
object AkwamStreamProbe {

  private const val PROBE_TIMEOUT_MS = 4_000L

  data class ProbeResult(
    val statusCode: Int,
    val contentType: String,
    val acceptRanges: String,
    val contentLength: String,
    val finalUrlHost: String,
    val elapsedMs: Long,
    val headersMode: String,
    val isAliveVideo: Boolean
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
    cookies: String = "",
    headersMode: String = "referer"
  ): ProbeResult = withContext(Dispatchers.IO) {
    val startMs = System.currentTimeMillis()
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http", ignoreCase = true)) {
      return@withContext ProbeResult(0, "", "", "", "", 0L, headersMode, false)
    }

    fun buildRequest(method: String, rangeHeader: String? = null): Request {
      val builder = Request.Builder().url(cleanUrl)
      if (userAgent.isNotBlank()) builder.header("User-Agent", userAgent)
      if (headersMode == "referer" && referer.isNotBlank()) builder.header("Referer", referer)
      if (cookies.isNotBlank()) builder.header("Cookie", cookies)
      if (rangeHeader != null) builder.header("Range", rangeHeader)
      // Explicitly omit Origin on cross-origin direct MP4 download requests.
      return if (method == "HEAD") builder.head().build() else builder.get().build()
    }

    var code = 0
    var ct = ""
    var ar = ""
    var cl = ""
    var finalHost = hostOf(cleanUrl)

    try {
      client.newCall(buildRequest("HEAD")).execute().use { resp ->
        code = resp.code
        ct = resp.header("Content-Type").orEmpty()
        ar = resp.header("Accept-Ranges").orEmpty()
        cl = resp.header("Content-Length").orEmpty()
        finalHost = hostOf(resp.request.url.toString())
      }
    } catch (_: Throwable) {
      code = 0
    }

    // Fallback to Range: bytes=0-1023 GET if HEAD failed or returned 403/405/0
    if (code == 0 || code == 403 || code == 405 || code == 501) {
      try {
        client.newCall(buildRequest("GET", rangeHeader = "bytes=0-1023")).execute().use { resp ->
          code = resp.code
          ct = resp.header("Content-Type").orEmpty()
          ar = resp.header("Accept-Ranges").orEmpty()
          cl = resp.header("Content-Length").orEmpty()
          finalHost = hostOf(resp.request.url.toString())
        }
      } catch (_: Throwable) {
        // Keep previous code
      }
    }

    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
    val isHtml = ct.contains("text/html", ignoreCase = true)
    val isAlive = (code in 200..299) && !isHtml &&
      (ct.contains("video", ignoreCase = true) || ct.contains("octet-stream", ignoreCase = true) || ar.equals("bytes", ignoreCase = true) || cleanUrl.lowercase(Locale.US).contains(".mp4"))

    AppDiagnosticsLogger.log(
      "AKWAM_PROBE",
      "[AKWAM_PROBE] status=$code contentType=${ct.ifBlank { "-" }} acceptRanges=${ar.ifBlank { "-" }} len=${cl.ifBlank { "-" }} finalUrlHost=${finalHost.ifBlank { "-" }} ms=$elapsedMs headersMode=$headersMode",
      isError = !isAlive
    )

    ProbeResult(
      statusCode = code,
      contentType = ct,
      acceptRanges = ar,
      contentLength = cl,
      finalUrlHost = finalHost,
      elapsedMs = elapsedMs,
      headersMode = headersMode,
      isAliveVideo = isAlive
    )
  }
}
