package com.example.data

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DiagnosticLogEntry(
  val timestamp: String,
  val tag: String,
  val message: String,
  val isError: Boolean = false
)

object AppDiagnosticsLogger {
  const val CRASH_LOG_FILE_NAME = "last_crash_log.txt"
  const val BREADCRUMB_FILE_NAME = "last_breadcrumb.txt"
  private const val MAX_BREADCRUMB_LINES = 24

  private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
  private val breadcrumbTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

  private val _logsFlow = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
  val logsFlow: StateFlow<List<DiagnosticLogEntry>> = _logsFlow.asStateFlow()

  private const val MAX_EXTRACTION_LOGS = 60
  private val EXTRACTION_LOG_TAGS = setOf(
    "EXTRACT",
    "ARABSEED",
    "ARABSEED_RAW",
    "ARABSEED_SEARCH",
    "ARABSEED_EMPTY",
    "SEARCH_RESULT",
    "EGYBEST",
    "AKWAM_PARSE",
    "SERVER_RANK",
    "SERVER_PROBE",
    "HTTP",
    "SEASON_UNKNOWN",
    "TOPCINEMA_PARSE",
    "SEARCH_COUNT",
    "CLOUD_WORKER",
    "PORTAL_TIMEOUT"
  )
  private val extractionLogs = ArrayDeque<DiagnosticLogEntry>(MAX_EXTRACTION_LOGS)

  private fun isExtractionTag(tag: String, message: String): Boolean {
    val upperTag = tag.uppercase(Locale.US)
    if (upperTag in EXTRACTION_LOG_TAGS) return true
    return message.startsWith("[EXTRACT]") ||
      message.startsWith("[ARABSEED") ||
      message.startsWith("[SEARCH_RESULT]") ||
      message.startsWith("[EGYBEST]") ||
      message.startsWith("[AKWAM_PARSE]") ||
      message.startsWith("[SERVER_RANK]") ||
      message.startsWith("[SERVER_PROBE]") ||
      message.startsWith("[HTTP]") ||
      message.startsWith("[SEASON_UNKNOWN]") ||
      message.startsWith("[TOPCINEMA_PARSE]") ||
      message.startsWith("[SEARCH_COUNT]") ||
      message.startsWith("[CLOUD_WORKER]") ||
      message.startsWith("[PORTAL_TIMEOUT]")
  }

  private const val MAX_ACTIVITY_LOGS = 80
  private val ACTIVITY_LOG_TAGS = setOf(
    "TAP",
    "SEARCH",
    "EXTRACT",
    "SERVER_RANK",
    "ADBLOCK",
    "PLAYER",
    "PRAYER_PAUSE",
    "EXIT_CONFIRM"
  )
  private val activityLogs = ArrayDeque<DiagnosticLogEntry>(MAX_ACTIVITY_LOGS)

  private fun isActivityTag(tag: String, message: String): Boolean {
    val upperTag = tag.uppercase(Locale.US)
    if (upperTag in ACTIVITY_LOG_TAGS) return true
    return message.startsWith("[TAP]") ||
      message.startsWith("[SEARCH") ||
      message.startsWith("[EXTRACT]") ||
      message.startsWith("[SERVER_RANK]") ||
      message.startsWith("[ADBLOCK]") ||
      message.startsWith("[PLAYER") ||
      message.startsWith("[PRAYER_PAUSE]") ||
      message.startsWith("[EXIT_CONFIRM]")
  }

  fun getActivityLogs(): List<DiagnosticLogEntry> = synchronized(this) {
    activityLogs.toList()
  }

  fun logTap(screen: String, control: String) {
    log("TAP", "[TAP] screen=$screen control=$control")
  }

  fun getExtractionLogs(): List<DiagnosticLogEntry> = synchronized(this) {
    extractionLogs.toList()
  }

  @Volatile var activePortalName: String = ""
  @Volatile var activeWatchUrl: String = ""
  @Volatile var currentWebViewUrl: String = ""
  @Volatile var activeServerName: String = ""
  @Volatile var activePlayerMode: String = "Native ExoPlayer (المشغل الأساسي)"
  @Volatile var extractedStreamUrl: String = ""
  @Volatile var streamReferer: String = ""
  @Volatile var detectedQualitiesSummary: String = "لم يتم التقاط جودات بعد"
  @Volatile var selectedQualityId: String = "lowest"
  var selectedQuality: String
    get() = selectedQualityId
    set(value) { selectedQualityId = value }
  @Volatile var actualPlayingResolution: String = "غير محدد"
  @Volatile var lastPlayerError: String = "لا توجد أخطاء"
  @Volatile var remoteConfigVersion: String = "builtin"
  @Volatile var remoteConfigSource: String = "builtin"
  @Volatile var remoteConfigUpdatedAt: String = "builtin"

  fun updateRemoteConfigStatus(
    version: String,
    source: String,
    updatedAt: String
  ) {
    remoteConfigVersion = version.trim().ifBlank { "builtin" }
    remoteConfigSource = source.trim().ifBlank { "builtin" }
    remoteConfigUpdatedAt = updatedAt.trim().ifBlank { "builtin" }
  }

  fun updatePlayerStatus(
    selectedQuality: String? = null,
    actualResolution: String? = null
  ) {
    if (!selectedQuality.isNullOrBlank()) {
      selectedQualityId = selectedQuality
    }
    if (!actualResolution.isNullOrBlank()) {
      actualPlayingResolution = actualResolution
    }
  }

  private val urlPattern = Regex("""https?://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)
  private val authHeaderPattern = Regex("""(?i)\b(Authorization\s*[:=]\s*(?:Bearer\s+)?)([^\s,"'}\]]+)""")
  private val bearerTokenPattern = Regex("""(?i)\b(Bearer\s+)([A-Za-z0-9\-._~+/]{12,}=*)""")
  private val cookieHeaderPattern = Regex("""(?i)\b((?:Set-)?Cookie\s*[:=]\s*)([^\r\n"']+)""")
  private val tokenKeyValPattern = Regex(
    """(?i)\b(access_token|refresh_token|id_token|auth_token|api_key|apikey|client_secret|cf_clearance|phpsessid|session_id|token|sig|signature|hdnts|md5)\s*([=:])\s*([^\s&"',;}\]]+)"""
  )
  private val searchQueryParamPattern = Regex("""(?i)(?:^|[?&])(q|s|query|search)=([^&#\s]+)""")

  /**
   * Masks tokens, cookies, Authorization values, and long signed stream URLs
   * (keeping only scheme + host and the first 40 characters of the path),
   * while preserving search query strings (`?q=...`, `?s=...`, `?query=...`) for debugging.
   */
  fun maskSensitiveLogData(raw: String): String {
    if (raw.isBlank()) return raw
    var masked = raw
    masked = authHeaderPattern.replace(masked) { "${it.groupValues[1]}[MASKED]" }
    masked = bearerTokenPattern.replace(masked) { "${it.groupValues[1]}[MASKED]" }
    masked = cookieHeaderPattern.replace(masked) { "${it.groupValues[1]}[MASKED]" }
    masked = tokenKeyValPattern.replace(masked) { "${it.groupValues[1]}${it.groupValues[2]}[MASKED]" }

    masked = urlPattern.replace(masked) { match ->
      val fullUrl = match.value
      try {
        val uri = java.net.URI(fullUrl)
        val scheme = uri.scheme ?: "https"
        val host = uri.AuthorityOrHost()
        if (host.isBlank()) return@replace fullUrl
        val rawPath = uri.rawPath.orEmpty()
        val rawQuery = uri.rawQuery.orEmpty()
        val lowerUrl = fullUrl.lowercase()

        // Preserve search query strings (?q=..., ?s=..., ?query=...) for debugging
        val searchMatches = searchQueryParamPattern.findAll(if (rawQuery.isNotBlank()) "?$rawQuery" else "").toList()
        if (searchMatches.isNotEmpty()) {
          val preservedQuery = searchMatches.joinToString("&") { "${it.groupValues[1]}=${it.groupValues[2]}" }
          val truncatedPath = if (rawPath.length > 40) rawPath.take(40) + "..." else rawPath
          return@replace "$scheme://$host$truncatedPath?$preservedQuery"
        }

        val isSignedOrStreamUrl = lowerUrl.contains(".m3u8") ||
          lowerUrl.contains(".mp4") ||
          lowerUrl.contains(".mpd") ||
          lowerUrl.contains(".ts") ||
          lowerUrl.contains(".m4s") ||
          lowerUrl.contains("videoplayback") ||
          lowerUrl.contains("token") ||
          lowerUrl.contains("sig") ||
          lowerUrl.contains("expires") ||
          lowerUrl.contains("hdnts") ||
          lowerUrl.contains("md5") ||
          lowerUrl.contains("/mp/") ||
          rawPath.length > 40 ||
          rawQuery.length > 24

        if (isSignedOrStreamUrl) {
          val shortPath = rawPath.take(40)
          val suffix = if (rawPath.length > 40 || rawQuery.isNotBlank()) "...[MASKED]" else ""
          "$scheme://$host$shortPath$suffix"
        } else {
          fullUrl
        }
      } catch (_: Exception) {
        val schemeEnd = fullUrl.indexOf("://")
        if (schemeEnd > 0) {
          val afterScheme = fullUrl.substring(schemeEnd + 3)
          val slashIdx = afterScheme.indexOf('/')
          if (slashIdx > 0) {
            val hostPart = fullUrl.substring(0, schemeEnd + 3 + slashIdx)
            val pathAndQuery = afterScheme.substring(slashIdx)
            val qMatch = searchQueryParamPattern.find(pathAndQuery)
            if (qMatch != null) {
              val cleanPath = pathAndQuery.substringBefore('?').take(40)
              "$hostPart$cleanPath?${qMatch.groupValues[1]}=${qMatch.groupValues[2]}"
            } else {
              val cleanPath = pathAndQuery.substringBefore('?').take(40)
              val suffix = if (pathAndQuery.length > 40) "...[MASKED]" else ""
              "$hostPart$cleanPath$suffix"
            }
          } else {
            fullUrl
          }
        } else {
          fullUrl
        }
      }
    }
    return masked
  }

  private fun java.net.URI.AuthorityOrHost(): String {
    return (this.rawAuthority ?: this.host ?: "").trim()
  }

  @Synchronized
  fun log(tag: String, message: String, isError: Boolean = false) {
    val now = timeFormat.format(Date())
    val safeMessage = maskSensitiveLogData(message)
    val entry = DiagnosticLogEntry(
      timestamp = now,
      tag = tag,
      message = safeMessage,
      isError = isError
    )
    if (isError) {
      lastPlayerError = "[$now] $tag: $safeMessage"
    }
    val updated = (_logsFlow.value + entry).takeLast(100)
    _logsFlow.value = updated
    if (isExtractionTag(tag, safeMessage)) {
      if (extractionLogs.size >= MAX_EXTRACTION_LOGS) {
        extractionLogs.removeFirst()
      }
      extractionLogs.addLast(entry)
    }
    if (isActivityTag(tag, safeMessage)) {
      if (activityLogs.size >= MAX_ACTIVITY_LOGS) {
        activityLogs.removeFirst()
      }
      activityLogs.addLast(entry)
    }
  }

  @Synchronized
  fun trimInMemoryLogs(maxEntries: Int = 100) {
    val safeLimit = maxEntries.coerceIn(100, 100)
    val current = _logsFlow.value
    if (current.size > safeLimit) {
      _logsFlow.value = current.takeLast(safeLimit)
    }
  }

  @Synchronized
  fun clearPlayerError() {
    lastPlayerError = "لا توجد أخطاء"
  }

  @Synchronized
  fun clear() {
    _logsFlow.value = emptyList()
    extractionLogs.clear()
    activityLogs.clear()
    lastPlayerError = "لا توجد أخطاء"
  }

  /**
   * Persists fatal uncaught crash details synchronously to `filesDir/last_crash_log.txt`
   * before the Android process terminates so low-RAM TV Stick crashes are never lost.
   */
  fun saveCrashLog(context: Context, threadName: String, throwable: Throwable) {
    try {
      val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
      val sw = StringWriter()
      val pw = PrintWriter(sw)
      throwable.printStackTrace(pw)
      pw.flush()
      val stackTrace = sw.toString()

      val sb = StringBuilder()
      sb.appendLine("=== FATAL CRASH REPORT (Asser TV) ===")
      sb.appendLine("Crash Time: $dateStr")
      sb.appendLine("App Version: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
      sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
      sb.appendLine("Thread: $threadName")
      sb.appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message ?: "No message"}")
      sb.appendLine("-----------------------------------------")
      sb.appendLine("Last Active Portal: ${activePortalName.ifBlank { "N/A" }}")
      sb.appendLine("Last Watch URL: ${maskSensitiveLogData(activeWatchUrl.ifBlank { "N/A" })}")
      sb.appendLine("Last WebView URL: ${maskSensitiveLogData(currentWebViewUrl.ifBlank { "N/A" })}")
      sb.appendLine("Last Server: ${activeServerName.ifBlank { "Default" }}")
      sb.appendLine("Active Player Mode: $activePlayerMode")
      sb.appendLine("Last Direct Stream: ${maskSensitiveLogData(extractedStreamUrl.ifBlank { "NONE" })}")
      sb.appendLine("-----------------------------------------")
      sb.appendLine(stackTrace.trimEnd())
      val recentEvents = _logsFlow.value.takeLast(15)
      if (recentEvents.isNotEmpty()) {
        sb.appendLine("-----------------------------------------")
        sb.appendLine("Recent Events Before Crash:")
        for (entry in recentEvents) {
          val prefix = if (entry.isError) "[ERR]" else "[LOG]"
          sb.appendLine("${entry.timestamp} $prefix [${entry.tag}] ${entry.message}")
        }
      }

      val sanitizedCrashText = maskSensitiveLogData(sb.toString())
      val crashFile = File(context.filesDir, CRASH_LOG_FILE_NAME)
      FileOutputStream(crashFile, false).use { fos ->
        fos.write(sanitizedCrashText.toByteArray(Charsets.UTF_8))
        fos.flush()
        try {
          fos.fd.sync()
        } catch (_: Throwable) {}
      }
    } catch (_: Throwable) {
      // Never throw inside UncaughtExceptionHandler
    }
  }

  /**
   * Extracts the primary exception class & message line from a saved crash report
   * (supporting both new exception-first format and older saved reports).
   */
  fun extractPrimaryCrashException(rawCrash: String): String? {
    if (rawCrash.isBlank()) return null
    val lines = rawCrash.lines()
    lines.firstOrNull { it.trimStart().startsWith("Exception:") }?.trim()?.let {
      return it
    }
    lines.firstOrNull {
      val trimmed = it.trim()
      trimmed.contains("Exception") || trimmed.contains("Error:") || trimmed.startsWith("Caused by:")
    }?.trim()?.let { return it }
    return null
  }

  /**
   * Ensures `Exception: <ClassName>: <message>` is always positioned immediately after
   * `Thread: ...` (before long portal/URL/stream metadata), even for legacy crash files.
   */
  fun formatCrashLogWithExceptionFirst(rawCrash: String): String {
    if (rawCrash.isBlank()) return rawCrash
    val lines = rawCrash.lines()
    val threadIdx = lines.indexOfFirst { it.trimStart().startsWith("Thread:") }
    val exceptionIdx = lines.indexOfFirst { it.trimStart().startsWith("Exception:") }
    if (threadIdx < 0 || exceptionIdx < 0 || exceptionIdx == threadIdx + 1) {
      return rawCrash
    }
    val exceptionLine = lines[exceptionIdx]
    val reordered = mutableListOf<String>()
    lines.forEachIndexed { index, line ->
      if (index == exceptionIdx) return@forEachIndexed
      reordered.add(line)
      if (index == threadIdx) {
        reordered.add(exceptionLine)
      }
    }
    return reordered.joinToString("\n")
  }

  fun loadLastCrashLog(context: Context): String? {
    return try {
      val crashFile = File(context.filesDir, CRASH_LOG_FILE_NAME)
      if (crashFile.exists() && crashFile.length() > 0L) {
        crashFile.readText(Charsets.UTF_8).trim().ifBlank { null }?.let { maskSensitiveLogData(it) }
      } else {
        null
      }
    } catch (_: Exception) {
      null
    }
  }

  fun clearLastCrashLog(context: Context): Boolean {
    return try {
      val crashFile = File(context.filesDir, CRASH_LOG_FILE_NAME)
      if (crashFile.exists()) crashFile.delete() else true
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Writes a lightweight lifecycle breadcrumb synchronously to `filesDir/last_breadcrumb.txt`
   * so that if the Android TV OS kills the process via LMKD (SIGKILL without a Java exception),
   * the Diagnostics dialog reveals the exact last portal/stream/WebView step and heap usage.
   */
  @Synchronized
  fun recordBreadcrumb(context: Context, stage: String, detail: String = "") {
    try {
      val appCtx = context.applicationContext ?: context
      val breadcrumbFile = File(appCtx.filesDir, BREADCRUMB_FILE_NAME)
      val existingLines = if (breadcrumbFile.exists() && breadcrumbFile.length() > 0L) {
        breadcrumbFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
      } else {
        emptyList()
      }
      val rt = Runtime.getRuntime()
      val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(0L)
      val maxMb = (rt.maxMemory() / (1024L * 1024L)).coerceAtLeast(1L)
      val pid = android.os.Process.myPid()
      val ts = breadcrumbTimeFormat.format(Date())
      val cleanDetail = maskSensitiveLogData(detail.replace("\n", " ").trim()).take(160)
      val newLine = "$ts | PID=$pid | Heap=${usedMb}/${maxMb}MB | [$stage] $cleanDetail"
      val updated = (existingLines + newLine).takeLast(MAX_BREADCRUMB_LINES)
      FileOutputStream(breadcrumbFile, false).use { fos ->
        fos.write(updated.joinToString("\n").toByteArray(Charsets.UTF_8))
        fos.flush()
      }
    } catch (_: Throwable) {
      // Never crash while recording diagnostics
    }
  }

  fun loadLastBreadcrumbs(context: Context): String? {
    return try {
      val appCtx = context.applicationContext ?: context
      val breadcrumbFile = File(appCtx.filesDir, BREADCRUMB_FILE_NAME)
      if (breadcrumbFile.exists() && breadcrumbFile.length() > 0L) {
        breadcrumbFile.readText(Charsets.UTF_8).trim().ifBlank { null }?.let { maskSensitiveLogData(it) }
      } else {
        null
      }
    } catch (_: Exception) {
      null
    }
  }

  fun clearLastBreadcrumbs(context: Context): Boolean {
    return try {
      val appCtx = context.applicationContext ?: context
      val breadcrumbFile = File(appCtx.filesDir, BREADCRUMB_FILE_NAME)
      if (breadcrumbFile.exists()) breadcrumbFile.delete() else true
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Exports the full diagnostics + saved crash report to `cacheDir/logs/asser_tv_log.txt`
   * for sharing via FileProvider (e.g. Send Files to TV).
   */
  fun exportReportToCacheFile(context: Context): File {
    val logsDir = File(context.cacheDir, "logs")
    if (!logsDir.exists()) {
      logsDir.mkdirs()
    }
    val logFile = File(logsDir, "asser_tv_log.txt")
    val reportContent = maskSensitiveLogData(buildFullCopyableReport(context))
    logFile.writeText(reportContent, Charsets.UTF_8)
    return logFile
  }

  internal fun sanitizeAndTrimForPasteRs(
    reportText: String,
    maxUtf8Bytes: Int = 96 * 1024
  ): ByteArray {
    val maskedReport = maskSensitiveLogData(reportText)
    val sanitizedBuilder = StringBuilder(maskedReport.length.coerceAtMost(maxUtf8Bytes))
    var prevWasCr = false
    for (ch in maskedReport) {
      when {
        ch == '\r' -> {
          sanitizedBuilder.append('\n')
          prevWasCr = true
        }
        ch == '\n' -> {
          if (!prevWasCr) sanitizedBuilder.append('\n')
          prevWasCr = false
        }
        ch == '\t' -> {
          sanitizedBuilder.append('\t')
          prevWasCr = false
        }
        ch.code in 0x00..0x1F || ch.code == 0x7F -> {
          prevWasCr = false
        }
        else -> {
          sanitizedBuilder.append(ch)
          prevWasCr = false
        }
      }
    }
    val cleaned = sanitizedBuilder.toString().trim()
    if (cleaned.isEmpty()) {
      return "Asser TV Diagnostics Report (empty)\n".toByteArray(Charsets.UTF_8)
    }

    val fullBytes = cleaned.toByteArray(Charsets.UTF_8)
    if (fullBytes.size <= maxUtf8Bytes) {
      return fullBytes
    }

    // Preserve head (crash report + breadcrumbs + device header) and tail (latest logs) within UTF-8 byte budget
    val marker = "\n\n... [trimmed to fit byte limit] ...\n\n"
    val markerBytes = marker.toByteArray(Charsets.UTF_8)
    val available = (maxUtf8Bytes - markerBytes.size).coerceAtLeast(1024)
    val headBudget = (available * 35) / 100
    val tailBudget = available - headBudget

    val headStr = takeLeadingUtf8Bytes(cleaned, headBudget)
    val tailStr = takeTrailingUtf8Bytes(cleaned, tailBudget)
    return (headStr + marker + tailStr).toByteArray(Charsets.UTF_8)
  }

  private fun takeLeadingUtf8Bytes(text: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    val sb = StringBuilder()
    var used = 0
    var i = 0
    while (i < text.length) {
      val cp = text.codePointAt(i)
      val charCount = Character.charCount(cp)
      val byteLen = when {
        cp <= 0x7F -> 1
        cp <= 0x7FF -> 2
        cp <= 0xFFFF -> 3
        else -> 4
      }
      if (used + byteLen > maxBytes) break
      sb.appendCodePoint(cp)
      used += byteLen
      i += charCount
    }
    return sb.toString()
  }

  private fun takeTrailingUtf8Bytes(text: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    var used = 0
    var startIdx = text.length
    var i = text.length
    while (i > 0) {
      val cp = text.codePointBefore(i)
      val charCount = Character.charCount(cp)
      val byteLen = when {
        cp <= 0x7F -> 1
        cp <= 0x7FF -> 2
        cp <= 0xFFFF -> 3
        else -> 4
      }
      if (used + byteLen > maxBytes) break
      used += byteLen
      startIdx = i - charCount
      i -= charCount
    }
    return text.substring(startIdx)
  }

  internal fun extractPasteRsErrorSummary(rawBody: String): String {
    if (rawBody.isBlank()) return "Empty response"
    val stripped = rawBody
      .replace(Regex("<head[^>]*>[\\s\\S]*?</head>", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
      .replace(Regex("<[^>]+>"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    return stripped.ifBlank { rawBody.trim() }.take(140)
  }

  internal fun buildPasteRsRequestHeaders(byteLength: Int): Map<String, String> = linkedMapOf(
    "Content-Type" to "text/plain; charset=utf-8",
    "Content-Length" to byteLength.coerceAtLeast(0).toString(),
    "Accept" to "*/*",
    "User-Agent" to "curl/8.0",
    "Connection" to "close"
  )

  private val logUploadHttpClient: OkHttpClient by lazy {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .protocols(listOf(Protocol.HTTP_1_1))
      .connectTimeout(5, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .writeTimeout(5, TimeUnit.SECONDS)
      .callTimeout(5, TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  /**
   * Uploads the privacy-masked diagnostic report using prioritized paste hosts
   * (`dpaste.org` primary, `dpaste.com` fallback) with a 5-second timeout per host.
   * On failure, returns an exception whose message contains ONLY the HTTP status code (e.g. `HTTP 400`).
   */
  suspend fun uploadReportToPasteRs(reportText: String): Result<String> = withContext(Dispatchers.IO) {
    var lastStatusCode = 0
    try {
      SearchAndSubtitlesService.installPermissiveSslForStreaming()

      val sanitizedBytes = sanitizeAndTrimForPasteRs(reportText, maxUtf8Bytes = 64 * 1024)
      val cleanLogText = maskSensitiveLogData(String(sanitizedBytes, Charsets.UTF_8))

      // Primary endpoint: dpaste.org API (most reliable in QR paste upload)
      try {
        val multipartBody = MultipartBody.Builder()
          .setType(MultipartBody.FORM)
          .addFormDataPart("content", cleanLogText)
          .addFormDataPart("format", "url")
          .addFormDataPart("expires", "3600")
          .build()

        val dpasteOrgReq = Request.Builder()
          .url("https://dpaste.org/api/")
          .post(multipartBody)
          .header("User-Agent", "curl/8.0")
          .header("Accept", "text/plain, */*")
          .build()

        logUploadHttpClient.newCall(dpasteOrgReq).execute().use { response ->
          lastStatusCode = response.code
          val bodyText = response.body?.string()?.trim().orEmpty()
          val dpasteUrl = bodyText.lineSequence()
            .map { it.trim().trim('"') }
            .firstOrNull { it.startsWith("https://dpaste.org/") || it.startsWith("http://dpaste.org/") }
            ?: response.header("Location")?.trim()?.takeIf { it.startsWith("http") }

          if (response.isSuccessful && !dpasteUrl.isNullOrBlank()) {
            log("LogExport", "Uploaded log to dpaste.org (HTTP $lastStatusCode): $dpasteUrl")
            return@withContext Result.success(dpasteUrl)
          }
        }
      } catch (_: Exception) {
        // Fall through to secondary endpoint
      }

      // Secondary fallback: dpaste.com API v2
      val dpasteComForm = FormBody.Builder()
        .add("content", cleanLogText)
        .add("syntax", "text")
        .add("expiry_days", "1")
        .build()

      val dpasteComReq = Request.Builder()
        .url("https://dpaste.com/api/v2/")
        .post(dpasteComForm)
        .header("User-Agent", "curl/8.0")
        .header("Accept", "text/plain, */*")
        .build()

      logUploadHttpClient.newCall(dpasteComReq).execute().use { response ->
        lastStatusCode = response.code
        val bodyText = response.body?.string()?.trim().orEmpty()
        val pasteUrl = bodyText.lineSequence()
          .map { it.trim().trim('"') }
          .firstOrNull { it.startsWith("https://dpaste.com/") || it.startsWith("http://dpaste.com/") }
          ?: response.header("Location")?.trim()?.takeIf { it.startsWith("http") }

        if (response.isSuccessful && !pasteUrl.isNullOrBlank()) {
          val rawTxtUrl = if (pasteUrl.endsWith(".txt")) pasteUrl else "${pasteUrl.trimEnd('/')}.txt"
          log("LogExport", "Uploaded log to dpaste.com (HTTP $lastStatusCode): $rawTxtUrl")
          return@withContext Result.success(rawTxtUrl)
        }

        log("LogExport", "Log upload failed -> HTTP $lastStatusCode", isError = true)
        return@withContext Result.failure(Exception("HTTP $lastStatusCode"))
      }
    } catch (_: Exception) {
      val codeLabel = if (lastStatusCode > 0) "HTTP $lastStatusCode" else "HTTP 0"
      log("LogExport", "Log upload error -> $codeLabel", isError = true)
      Result.failure(Exception(codeLabel))
    }
  }

  fun buildFullCopyableReport(context: Context? = null): String {
    val sb = StringBuilder()
    val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    val savedCrash = context?.let { loadLastCrashLog(it) }
    if (!savedCrash.isNullOrBlank()) {
      sb.appendLine(savedCrash)
      sb.appendLine()
      sb.appendLine("=========================================")
      sb.appendLine()
    }

    val savedBreadcrumbs = context?.let { loadLastBreadcrumbs(it) }
    if (!savedBreadcrumbs.isNullOrBlank()) {
      sb.appendLine("=== Persistent Lifecycle Breadcrumbs (SIGKILL Trail) ===")
      sb.appendLine(savedBreadcrumbs)
      sb.appendLine("=========================================")
      sb.appendLine()
    }

    sb.appendLine("=== Asser TV Diagnostics & Log Report ===")
    sb.appendLine("Time: $dateStr")
    sb.appendLine("App Version: v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
    sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
    sb.appendLine("Remote Config: version=$remoteConfigVersion source=$remoteConfigSource updated=$remoteConfigUpdatedAt")
    sb.appendLine("-----------------------------------------")
    sb.appendLine("Active Portal: ${activePortalName.ifBlank { "N/A" }}")
    sb.appendLine("Watch Page URL: ${maskSensitiveLogData(activeWatchUrl.ifBlank { "N/A" })}")
    sb.appendLine("Current WebView URL: ${maskSensitiveLogData(currentWebViewUrl.ifBlank { "N/A" })}")
    sb.appendLine("Selected Server: ${activeServerName.ifBlank { "Default" }}")
    sb.appendLine("Active Player Mode: $activePlayerMode")
    sb.appendLine("Extracted Direct Stream: ${maskSensitiveLogData(extractedStreamUrl.ifBlank { "NONE (Not extracted yet)" })}")
    sb.appendLine("Stream Referer: ${maskSensitiveLogData(streamReferer.ifBlank { "N/A" })}")
    sb.appendLine("Detected Video Qualities: $detectedQualitiesSummary")
    sb.appendLine("Selected Quality: $selectedQualityId | Actual Video Size: $actualPlayingResolution")
    sb.appendLine("Last Error: ${maskSensitiveLogData(lastPlayerError)}")
    sb.appendLine("-----------------------------------------")
    sb.appendLine(PlaybackForensicsTracker.buildPlaybackHealthBlock())
    sb.appendLine("-----------------------------------------")
    val extSnapshot = getExtractionLogs()
    sb.appendLine("=== Extraction Log (last 60) ===")
    if (extSnapshot.isEmpty()) {
      sb.appendLine("(empty)")
    } else {
      for (entry in extSnapshot) {
        val prefix = if (entry.isError) "[ERR]" else "[LOG]"
        sb.appendLine("${entry.timestamp} $prefix [${entry.tag}] ${entry.message}")
      }
    }
    sb.appendLine("-----------------------------------------")
    val actSnapshot = getActivityLogs()
    sb.appendLine("=== Activity Log (last 80) ===")
    if (actSnapshot.isEmpty()) {
      sb.appendLine("(empty)")
    } else {
      for (entry in actSnapshot) {
        val prefix = if (entry.isError) "[ERR]" else "[LOG]"
        sb.appendLine("${entry.timestamp} $prefix [${entry.tag}] ${entry.message}")
      }
    }
    sb.appendLine("-----------------------------------------")
    sb.appendLine("=== App Events Log (${_logsFlow.value.size} entries) ===")
    for (entry in _logsFlow.value.takeLast(100)) {
      val prefix = if (entry.isError) "❌ [ERR]" else "ℹ️ [LOG]"
      sb.appendLine("${entry.timestamp} $prefix [${entry.tag}] ${entry.message}")
    }

    sb.appendLine("-----------------------------------------")
    sb.appendLine("=== System Logcat (ExoPlayer / WebView / Errors) ===")
    try {
      val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "90", "-v", "time"))
      val reader = BufferedReader(InputStreamReader(process.inputStream))
      val relevantLines = mutableListOf<String>()
      var line: String?
      while (reader.readLine().also { line = it } != null) {
        val l = line ?: continue
        val lower = l.lowercase()
        if (lower.contains("exoplayer") ||
            lower.contains("media3") ||
            lower.contains("httpdatasource") ||
            lower.contains("chromium") ||
            lower.contains("assertv") ||
            lower.contains("exception") ||
            lower.contains("error") ||
            lower.contains(" E/")
        ) {
          if (!lower.contains("drmhalhidl")) {
            relevantLines.add(l)
          }
        }
      }
      reader.close()
      for (logLine in relevantLines.takeLast(35)) {
        sb.appendLine(logLine)
      }
    } catch (e: Exception) {
      sb.appendLine("Logcat read note: ${e.message}")
    }

    sb.appendLine("=== End of Report ===")
    return maskSensitiveLogData(sb.toString())
  }
}
