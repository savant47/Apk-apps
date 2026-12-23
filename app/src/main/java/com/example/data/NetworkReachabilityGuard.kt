package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Android 7-safe direct reachability probe that does NOT rely on ConnectivityManager's
 * NET_CAPABILITY_VALIDATED (which frequently reports false negatives on Chinese Android 7 TV boxes).
 * Uses a fast 2-3s direct TCP socket check followed by a lightweight HTTP 204 probe.
 */
object NetworkReachabilityGuard {

  private val probeClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(2500L, TimeUnit.MILLISECONDS)
      .readTimeout(2500L, TimeUnit.MILLISECONDS)
      .followRedirects(false)
      .build()
  }

  private val offlineKeywords = listOf(
    "err_internet_disconnected",
    "err_name_not_resolved",
    "err_network_changed",
    "err_address_unreachable",
    "unknownhostexception",
    "enetunreach",
    "network is unreachable"
  )

  fun isLikelyOfflineError(detail: String?): Boolean {
    if (detail.isNullOrBlank()) return false
    val lower = detail.lowercase()
    return offlineKeywords.any { lower.contains(it) }
  }

  suspend fun isInternetReachable(timeoutMs: Int = 3_000): Boolean = withContext(Dispatchers.IO) {
    val boundedTimeout = timeoutMs.coerceIn(1_000, 3_000)

    // 1. Lightweight TCP connect probe (works even when DNS or captive-portal checks fail)
    val tcpHosts = listOf("1.1.1.1" to 443, "8.8.8.8" to 443)
    for ((ip, port) in tcpHosts) {
      var socket: Socket? = null
      try {
        socket = Socket()
        socket.connect(InetSocketAddress(ip, port), boundedTimeout.coerceAtMost(2_000))
        if (socket.isConnected) {
          return@withContext true
        }
      } catch (_: Throwable) {
      } finally {
        try {
          socket?.close()
        } catch (_: Throwable) {}
      }
    }

    // 2. Fallback lightweight HTTP GET Range probe (never HEAD, which CDNs often reject with 405/403)
    try {
      val req = Request.Builder()
        .url("https://connectivitycheck.gstatic.com/generate_204")
        .get()
        .header("Range", "bytes=0-1024")
        .build()
      probeClient.newCall(req).execute().use { resp ->
        if (resp.code in 200..499) {
          return@withContext true
        }
      }
    } catch (_: Throwable) {
    }

    false
  }
}
