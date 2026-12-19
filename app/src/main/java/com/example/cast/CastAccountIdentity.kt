package com.example.cast

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.wifi.WifiManager
import android.os.Build
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.Locale

/**
 * 100% GMS-free account identity and LAN networking helpers for Asser TV local Wi-Fi casting.
 */
object CastAccountIdentity {

  private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

  fun normalizeEmail(rawEmail: String?): String =
    rawEmail?.trim()?.lowercase(Locale.ROOT).orEmpty()

  fun isValidEmail(rawEmail: String?): Boolean {
    val clean = normalizeEmail(rawEmail)
    return clean.isNotEmpty() && EMAIL_REGEX.matches(clean)
  }

  /**
   * Deterministic, privacy-safe pairing token derived strictly from the normalized email.
   * Returned as lowercase 64-character SHA-256 hex.
   */
  fun computeAccountToken(rawEmail: String?): String {
    val clean = normalizeEmail(rawEmail)
    if (clean.isEmpty()) return ""
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(clean.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) {
      val v = b.toInt() and 0xFF
      sb.append(HEX_CHARS[v ushr 4])
      sb.append(HEX_CHARS[v and 0x0F])
    }
    return sb.toString()
  }

  /**
   * Constant-time token comparison to avoid casual timing leaks when checking X-Account-Token.
   */
  fun tokensEqual(expected: String?, actual: String?): Boolean {
    val a = expected?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val b = actual?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (a.isEmpty() || b.isEmpty()) return false
    return MessageDigest.isEqual(
      a.toByteArray(Charsets.UTF_8),
      b.toByteArray(Charsets.UTF_8)
    )
  }

  /**
   * Masks an email address for UI display (e.g. "savant47@gmail.com" -> "sa***@gmail.com").
   */
  fun maskEmail(rawEmail: String?): String {
    val clean = normalizeEmail(rawEmail)
    if (clean.isEmpty()) return ""
    val atIdx = clean.indexOf('@')
    if (atIdx <= 0) return clean
    val local = clean.substring(0, atIdx)
    val domain = clean.substring(atIdx)
    val visible = when {
      local.length <= 2 -> local.take(1)
      else -> local.take(2)
    }
    return "$visible***$domain"
  }

  /**
   * Detects standard Android TV / Leanback devices (non-GMS TV boxes that report as tablets
   * can still manually enable Receiver Mode in Settings).
   */
  fun isTvDevice(context: Context): Boolean {
    return try {
      val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
      if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
      }
      val pm = context.packageManager
      pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        pm.hasSystemFeature("android.software.leanback_only")
    } catch (_: Throwable) {
      false
    }
  }

  fun getDefaultDeviceName(context: Context): String {
    val model = Build.MODEL?.trim().orEmpty()
    val prefix = if (isTvDevice(context)) "Asser TV" else "Asser Screen"
    return if (model.isNotBlank()) "$prefix ($model)" else prefix
  }

  fun isPrivateLanIpv4(addr: Inet4Address): Boolean {
    val bytes = addr.address
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    return when {
      b0 == 192 && b1 == 168 -> true
      b0 == 10 -> true
      b0 == 172 && b1 in 16..31 -> true
      else -> false
    }
  }

  /**
   * Finds the best local LAN IPv4 address for this device (Wi-Fi/Ethernet), preferring RFC1918 LAN IPs.
   */
  fun getLocalWifiIp(context: Context): String {
    try {
      var fallbackIp = ""
      var preferredLanIp = ""
      val interfaces = NetworkInterface.getNetworkInterfaces()
      if (interfaces != null) {
        for (nif in interfaces) {
          if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
          val name = nif.name.lowercase(Locale.ROOT)
          val isPreferredIface = name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en")
          for (addr in nif.inetAddresses) {
            if (addr !is Inet4Address || addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
            val host = addr.hostAddress ?: continue
            if (isPreferredIface && isPrivateLanIpv4(addr)) {
              return host
            }
            if (isPrivateLanIpv4(addr) && preferredLanIp.isEmpty()) {
              preferredLanIp = host
            } else if (fallbackIp.isEmpty()) {
              fallbackIp = host
            }
          }
        }
      }
      if (preferredLanIp.isNotEmpty()) return preferredLanIp
      if (fallbackIp.isNotEmpty()) return fallbackIp
    } catch (_: Throwable) {}

    // Fallback via WifiManager for older Android TV firmware
    return try {
      @Suppress("DEPRECATION")
      val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
      @Suppress("DEPRECATION")
      val ipInt = wm?.connectionInfo?.ipAddress ?: 0
      if (ipInt != 0) {
        String.format(
          Locale.ENGLISH,
          "%d.%d.%d.%d",
          ipInt and 0xFF,
          (ipInt shr 8) and 0xFF,
          (ipInt shr 16) and 0xFF,
          (ipInt shr 24) and 0xFF
        )
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  }

  /**
   * Collects global broadcast (255.255.255.255) plus active Wi-Fi/Ethernet subnet broadcasts.
   */
  fun getBroadcastAddresses(context: Context): List<InetAddress> {
    val result = LinkedHashSet<String>()
    result.add("255.255.255.255")

    try {
      val interfaces = NetworkInterface.getNetworkInterfaces()
      if (interfaces != null) {
        for (nif in interfaces) {
          if (!nif.isUp || nif.isLoopback || nif.isVirtual) continue
          for (ifAddr in nif.interfaceAddresses) {
            val bcast = ifAddr.broadcast
            if (bcast is Inet4Address && !bcast.isLoopbackAddress) {
              bcast.hostAddress?.let { result.add(it) }
            }
          }
        }
      }
    } catch (_: Throwable) {}

    // Also derive /24 broadcast from local Wi-Fi IP as a backup for restrictive TV boxes
    val localIp = getLocalWifiIp(context)
    if (localIp.count { it == '.' } == 3) {
      val prefix = localIp.substringBeforeLast('.')
      result.add("$prefix.255")
    }

    return result.mapNotNull { host ->
      try {
        InetAddress.getByName(host)
      } catch (_: Throwable) {
        null
      }
    }
  }

  private const val HEX_CHARS = "0123456789abcdef"
}
