package com.example

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import android.system.Os
import android.webkit.WebView
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.AppDiagnosticsLogger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Coordinates lazy WebView initialization state and OS low-memory trim signals
 * across 1GB RAM Android TV devices (e.g. Xiaomi MiTV-AESP0, SDK 28, 160MB heap).
 */
object AppRuntimeMemoryGuard {
  /**
   * True ONLY after the user has actually mounted a WebView in this process session.
   * Prevents CookieManager.getInstance() from prematurely booting Chromium (~180MB RAM)
   * during app startup or pure OkHttp -> Native ExoPlayer playback.
   */
  @Volatile
  var hasWebViewBeenCreated: Boolean = false

  @Volatile
  var appContext: android.content.Context? = null

  @Volatile
  private var foregroundActivityRef: java.lang.ref.WeakReference<android.app.Activity>? = null

  @Volatile
  var onBeforeActivityDestroy: (() -> Unit)? = null

  fun setForegroundActivity(activity: android.app.Activity?) {
    foregroundActivityRef = if (activity != null) java.lang.ref.WeakReference(activity) else null
  }

  fun clearForegroundActivity(activity: android.app.Activity) {
    val current = foregroundActivityRef?.get()
    if (current === activity) {
      foregroundActivityRef = null
    }
  }

  fun getForegroundActivity(): android.app.Activity? {
    val act = foregroundActivityRef?.get() ?: return null
    if (act.isFinishing || act.isDestroyed) {
      foregroundActivityRef = null
      return null
    }
    return act
  }

  private val _memoryTrimEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
  val memoryTrimEvents: SharedFlow<Int> = _memoryTrimEvents.asSharedFlow()

  fun notifyMemoryPressure(level: Int) {
    try {
      _memoryTrimEvents.tryEmit(level)
    } catch (_: Throwable) {}
  }

  fun isLowRamDevice(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1) return true
    val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
    if (am?.isLowRamDevice == true) return true
    if (Runtime.getRuntime().maxMemory() <= 192L * 1024L * 1024L) return true
    return try {
      val memInfo = android.app.ActivityManager.MemoryInfo()
      am?.getMemoryInfo(memInfo)
      memInfo.totalMem in 1L..(1536L * 1024L * 1024L)
    } catch (_: Throwable) {
      false
    }
  }

  fun getAvailableMemoryMb(context: android.content.Context): Long {
    return try {
      val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
      val memInfo = android.app.ActivityManager.MemoryInfo()
      am?.getMemoryInfo(memInfo)
      (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
    } catch (_: Throwable) {
      0L
    }
  }

  private fun calculateDirSizeBytes(dir: File?): Long {
    if (dir == null || !dir.exists()) return 0L
    var total = 0L
    val files = dir.listFiles() ?: return 0L
    for (f in files) {
      total += if (f.isDirectory) calculateDirSizeBytes(f) else f.length()
    }
    return total
  }

  private fun deleteDirContentsSafely(dir: File?) {
    if (dir == null || !dir.exists()) return
    val files = dir.listFiles() ?: return
    for (f in files) {
      try {
        if (f.isDirectory) {
          deleteDirContentsSafely(f)
        }
        f.delete()
      } catch (_: Throwable) {}
    }
  }

  fun getEstimatedAppCacheBytes(context: android.content.Context): Long {
    return try {
      calculateDirSizeBytes(context.cacheDir) +
        calculateDirSizeBytes(context.externalCacheDir)
    } catch (_: Throwable) {
      0L
    }
  }

  /**
   * Clears all temporary app caches (Coil image memory & disk cache, OkHttp/temp cacheDir,
   * and WebView disk cache if initialized) WITHOUT touching user preferences, history,
   * favorites, Room accounts, or Trakt credentials.
   * Returns approximate freed bytes.
   */
  @OptIn(coil.annotation.ExperimentalCoilApi::class)
  fun clearAllAppCaches(context: android.content.Context): Long {
    val beforeBytes = getEstimatedAppCacheBytes(context)
    try {
      val loader = coil.Coil.imageLoader(context)
      loader.memoryCache?.clear()
      loader.diskCache?.clear()
    } catch (_: Throwable) {}

    if (hasWebViewBeenCreated) {
      try {
        val act = getForegroundActivity()
        if (act != null) {
          WebView(act).apply {
            clearCache(true)
            destroy()
          }
        }
      } catch (_: Throwable) {}
    }

    try {
      deleteDirContentsSafely(context.cacheDir)
      deleteDirContentsSafely(context.externalCacheDir)
    } catch (_: Throwable) {}

    try {
      AppDiagnosticsLogger.trimInMemoryLogs(100)
    } catch (_: Throwable) {}

    val afterBytes = getEstimatedAppCacheBytes(context)
    val freed = (beforeBytes - afterBytes).coerceAtLeast(0L)
    AppDiagnosticsLogger.log(
      "CacheClear",
      "Cleared app caches: freed=${freed / 1024}KB (before=${beforeBytes / 1024}KB, after=${afterBytes / 1024}KB)"
    )
    return freed
  }
}

class TvCinemaApplication : Application(), ImageLoaderFactory {

  companion object {
    init {
      try {
        // Silence noisy Mesa/EGL logs without altering emulator/GPU driver selection
        Os.setenv("MESA_LOG_LEVEL", "none", true)
        Os.setenv("EGL_LOG_LEVEL", "none", true)
      } catch (_: Throwable) {}
    }
  }

  override fun onCreate() {
    super.onCreate()
    AppRuntimeMemoryGuard.appContext = applicationContext
    com.example.data.ServerRanker.init(applicationContext)

    // Install global persistent crash handler BEFORE anything else so fatal crashes
    // on 1GB RAM Android TV devices (e.g. Xiaomi MiTV-AESP0) are saved to last_crash_log.txt.
    val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      try {
        AppDiagnosticsLogger.recordBreadcrumb(
          context = applicationContext,
          stage = "UNCAUGHT_CRASH",
          detail = "${thread.name}: ${throwable.javaClass.simpleName}: ${throwable.message?.take(120) ?: ""}"
        )
        AppDiagnosticsLogger.saveCrashLog(
          context = applicationContext,
          threadName = thread.name,
          throwable = throwable
        )
      } catch (_: Throwable) {
      } finally {
        previousHandler?.uncaughtException(thread, throwable)
      }
    }

    // Record startup breadcrumb so OS-level SIGKILL events leave a clean boundary
    AppDiagnosticsLogger.recordBreadcrumb(
      context = applicationContext,
      stage = "APP_START",
      detail = "v${BuildConfig.VERSION_NAME} (SDK ${Build.VERSION.SDK_INT})"
    )

    // Let Chromium manage its own WebView HTTP Cache & Code Cache directories cleanly.
    // Remove any previously misplaced nested "HTTP Cache/Code Cache" folder if present.
    try {
      val misplacedCodeCache = File(cacheDir, "WebView/Default/HTTP Cache/Code Cache")
      if (misplacedCodeCache.exists()) {
        misplacedCodeCache.deleteRecursively()
      }
    } catch (_: Throwable) {}

    // Isolate WebView data directories across child processes without booting Chromium in main process
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        val processName = getProcessName()
        if (packageName != processName) {
          WebView.setDataDirectorySuffix(processName)
        }
      } catch (_: Throwable) {}
    }
  }

  /**
   * Ultra-lightweight Coil ImageLoader capped strictly for Low-RAM / Android 7 (SDK <= 25) & 1GB RAM TV devices:
   * - Detects Low-RAM mode when `Build.VERSION.SDK_INT <= 25` or `ActivityManager.isLowRamDevice == true`
   * - Forces `Bitmap.Config.RGB_565` in Low-RAM mode and on Android 9 or lower to halve decoded poster RAM usage
   * - Caps `memoryCache` to 12MB (`12 * 1024 * 1024`) in Low-RAM mode
   * - Disables hardware bitmaps on Low-RAM / Android 9 (SDK <= 28) and disables `crossfade(false)`
   */
  @Volatile
  private var singletonImageLoader: ImageLoader? = null

  override fun newImageLoader(): ImageLoader {
    singletonImageLoader?.let { return it }
    synchronized(this) {
      singletonImageLoader?.let { return it }
      val built = buildSingletonImageLoader()
      singletonImageLoader = built
      return built
    }
  }

  private fun buildSingletonImageLoader(): ImageLoader {
    val isLowRamMode = AppRuntimeMemoryGuard.isLowRamDevice(this)
    val isSdk25OrLower = Build.VERSION.SDK_INT <= Build.VERSION_CODES.N_MR1
    val isAndroid9OrLower = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
    val availMemMb = AppRuntimeMemoryGuard.getAvailableMemoryMb(this)
    val tenToTwelvePctBytes = if (availMemMb > 0L) {
      (availMemMb * 1024L * 1024L * 11L) / 100L
    } else {
      12L * 1024L * 1024L
    }
    val lowRamMemCacheCapBytes = tenToTwelvePctBytes
      .coerceIn(4L * 1024L * 1024L, 16L * 1024L * 1024L)
      .toInt()
    return ImageLoader.Builder(this)
      .memoryCache {
        val builder = MemoryCache.Builder(this)
          .strongReferencesEnabled(true)
          .weakReferencesEnabled(false)
        if (isLowRamMode || isSdk25OrLower || isAndroid9OrLower) {
          builder.maxSizeBytes(lowRamMemCacheCapBytes)
        } else {
          builder.maxSizePercent(0.10)
        }
        builder.build()
      }
      .diskCache {
        DiskCache.Builder()
          .directory(File(cacheDir, "image_cache"))
          .maxSizeBytes(
            when {
              isLowRamMode || isSdk25OrLower -> 12L * 1024L * 1024L
              isAndroid9OrLower -> 12L * 1024L * 1024L
              else -> 16L * 1024L * 1024L
            }
          )
          .build()
      }
      .allowHardware(!isLowRamMode && !isSdk25OrLower && !isAndroid9OrLower)
      .bitmapConfig(if (isLowRamMode || isSdk25OrLower || isAndroid9OrLower) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
      .allowRgb565(true)
      .crossfade(false)
      .respectCacheHeaders(false)
      .build()
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    try {
      if (level >= TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_UI_HIDDEN) {
        val availMb = AppRuntimeMemoryGuard.getAvailableMemoryMb(applicationContext)
        AppDiagnosticsLogger.recordBreadcrumb(
          context = applicationContext,
          stage = "TRIM_MEMORY",
          detail = "level=$level availMemMB=$availMb"
        )
        val appCtx = applicationContext
        Thread({
          try {
            coil.Coil.imageLoader(appCtx).memoryCache?.clear()
          } catch (_: Throwable) {}
        }, "coil-trim").start()
        AppRuntimeMemoryGuard.notifyMemoryPressure(level)
      }
    } catch (_: Throwable) {}
  }

  override fun onLowMemory() {
    super.onLowMemory()
    try {
      AppDiagnosticsLogger.recordBreadcrumb(
        context = applicationContext,
        stage = "LOW_MEMORY",
        detail = "System triggered onLowMemory() — clearing Coil cache & inactive WebViews"
      )
      val appCtx = applicationContext
      Thread({
        try {
          coil.Coil.imageLoader(appCtx).memoryCache?.clear()
        } catch (_: Throwable) {}
      }, "coil-low-mem").start()
      AppRuntimeMemoryGuard.notifyMemoryPressure(TRIM_MEMORY_RUNNING_CRITICAL)
    } catch (_: Throwable) {}
  }
}
