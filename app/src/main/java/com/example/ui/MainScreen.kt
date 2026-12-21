package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.example.data.AppDiagnosticsLogger
import com.example.data.AppDisplayMode
import com.example.data.SearchAndSubtitlesService
import com.example.data.TraktFullSyncResult
import com.example.data.TraktSyncService
import com.example.data.TvPreferencesRepository
import com.example.data.db.AccountAuthRepository
import com.example.data.db.UserAccountEntity
import com.example.model.ActiveSportsPlayback
import com.example.model.AppMainTab
import com.example.model.ControlMode
import com.example.model.HistoryEntry
import com.example.model.MergedSportsMatch
import com.example.model.ScrapedEpisodeItem
import com.example.model.ScrapedSeasonItem
import com.example.model.ScrapedSeriesStructure
import com.example.model.ScrapedWatchServer
import com.example.model.SearchResultItem
import com.example.model.SportsStreamOption
import com.example.model.StreamingPortal
import com.example.model.SubtitleItem
import com.example.model.UpNextItem
import com.example.model.VideoQualityOption
import com.example.sports.SportsMatchesViewModel
import com.example.tv.TvKeyHandler
import com.example.tv.TvPlayerBridge
import com.example.tv.TvWebChromeClient
import com.example.tv.TvWebViewClient
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.CinemaAccent
import com.example.ui.theme.CinemaBorder
import com.example.ui.theme.CinemaDarkBackground
import com.example.ui.theme.CinemaPrimary
import com.example.ui.theme.CinemaSecondary
import com.example.ui.theme.CinemaSuccess
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.ClipboxWhite
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure decision helpers for Continue Watching URL validation and automatic live portal recovery.
 */
object ContinueWatchingHelper {
  fun isDirectlyUsableWatchUrl(
    url: String,
    portal: StreamingPortal,
    isSeries: Boolean,
    androidSdkInt: Int = Build.VERSION.SDK_INT
  ): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("http://", ignoreCase = true) &&
        !trimmed.startsWith("https://", ignoreCase = true)) {
      return false
    }
    if (StreamingPortal.isEmbedIframeUrl(trimmed)) return false
    val lower = trimmed.lowercase()
    if (lower.contains("/search") || lower.contains("?s=") || lower.contains("?query=")) {
      return false
    }
    return true
  }

  fun needsAutoPortalRecovery(
    scraped: ScrapedSeriesStructure?,
    allowAutoPortalRecovery: Boolean,
    titleHint: String
  ): Boolean {
    if (!allowAutoPortalRecovery || titleHint.isBlank()) return false
    if (scraped == null) return true
    val hasDirect = scraped.directStreamUrl.isNotBlank()
    val hasBestPlayer = scraped.bestCleanPlayerUrl.isNotBlank()
    val hasDirectServer = scraped.watchServers.any { it.isDirectEmbed }
    return !hasDirect && !hasBestPlayer && !hasDirectServer
  }
}

private data class EpisodeScrapeRequest(
  val requestKey: String,
  val targetUrl: String,
  val portal: StreamingPortal,
  val titleHint: String,
  val selectedSeasonNum: Int,
  val selectedEpisodeNum: Int = 0,
  val autoLoadBestEmbed: Boolean,
  val nonce: Long,
  val allowAutoPortalRecovery: Boolean = false,
  val isMovieHint: Boolean = false,
  val preferredServerName: String = "",
  val preferredServerIndex: Int = -1,
  val preferredServerEmbedUrl: String = "",
  val preferredQualityId: String = "",
  val showPrePlayQualitySheet: Boolean = false
)

private data class PrePlayQualitySheetState(
  val title: String,
  val portal: StreamingPortal,
  val serverName: String,
  val streamUrl: String,
  val refererUrl: String,
  val originUrl: String = "",
  val watchPageUrl: String,
  val showKey: String,
  val selectedQualityId: String,
  val availableQualities: List<VideoQualityOption>,
  val isProbingQualities: Boolean
)

private data class PendingWebViewLoad(
  val targetUrl: String,
  val isDirectEmbed: Boolean,
  val refererPage: String,
  val isGeneralBrowser: Boolean
)

interface KeyEventProvider {
  fun setKeyEventCallback(callback: ActivityKeyEventCallback?)
}

fun interface ActivityKeyEventCallback {
  fun onDispatchKeyEvent(event: KeyEvent): Boolean
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is android.content.ContextWrapper -> baseContext.findActivity()
  else -> null
}

private val JS_SUBTITLE_TIME_PUMP_START = """(function(){if(window.__stp)return;function f(d){var v=d.querySelector('video');if(v)return v;var a=d.querySelectorAll('iframe');for(var i=0;i<a.length;i++){try{var s=a[i].contentDocument||(a[i].contentWindow&&a[i].contentWindow.document);if(s){var w=s.querySelector('video');if(w)return w}}catch(e){}}return null}window.__stp=setInterval(function(){try{var v=f(document);if(!v)return;if(window.AndroidTvBridge&&typeof window.AndroidTvBridge.onVideoTimeMs==='function')window.AndroidTvBridge.onVideoTimeMs(String(Math.round(v.currentTime*1000)))}catch(e){}},200)})();"""
private val JS_SUBTITLE_TIME_PUMP_STOP = """(function(){try{if(window.__stp)clearInterval(window.__stp);window.__stp=null}catch(e){}})();"""

private fun extractRecoveryHostForLog(rawUrl: String?): String {
  val trimmed = rawUrl?.trim().orEmpty()
  if (trimmed.isBlank()) return "none"
  return try {
    Uri.parse(trimmed).host?.takeIf { it.isNotBlank() }
      ?: trimmed.substringAfter("://", "").substringBefore('/').substringBefore('?').ifBlank { "unknown" }
  } catch (_: Throwable) {
    "unknown"
  }
}

private fun isLikelyMasterPlaylistUrl(rawUrl: String): Boolean {
  val path = rawUrl.trim().substringBefore('?').substringBefore('#').lowercase()
  if (path.isBlank()) return false
  return path.contains("master.m3u8") ||
    path.contains(".urlset") ||
    path.contains("/playlist.m3u8") ||
    path.contains("manifest.mpd")
}

private fun isLikelySingleVariantChildPlaylistUrl(rawUrl: String): Boolean {
  val path = rawUrl.trim().substringBefore('?').substringBefore('#').lowercase()
  if (!path.contains(".m3u8") || isLikelyMasterPlaylistUrl(rawUrl)) return false
  return path.contains("index-") ||
    path.contains("chunklist") ||
    path.contains("prog_index") ||
    Regex("_[lnhxo]/[^/]*\\.m3u8$").containsMatchIn(path) ||
    Regex("/\\d{3,4}p/[^/]*\\.m3u8$").containsMatchIn(path)
}

private fun extractRenditionSignature(rawUrl: String): String {
  val trimmed = rawUrl.trim()
  if (!trimmed.startsWith("http", ignoreCase = true)) return ""
  val parsed = try {
    Uri.parse(trimmed)
  } catch (_: Throwable) {
    null
  }
  val host = (
    parsed?.host
      ?: trimmed.substringAfter("://", "").substringBefore('/').substringBefore('?')
    ).trim().lowercase()
  val rawPath = parsed?.path
    ?: trimmed.substringAfter("://", "").substringAfter('/', "").let { if (it.isNotEmpty()) "/$it" else "" }
  val cleanPath = rawPath
    .substringBefore('?')
    .substringBefore('#')
    .trim()
    .trimEnd('/')
    .lowercase()
  if (host.isBlank() || cleanPath.isBlank()) return ""
  // Include normalized query string so a NEW signed token (?s=... / ?t=...) on the same host
  // OR a DIFFERENT CDN host (e.g. cdn15 -> cdn31) is NEVER falsely rejected as the same failed rendition.
  val rawQuery = (parsed?.encodedQuery ?: trimmed.substringAfter('?', "").substringBefore('#'))
    .trim()
    .lowercase()
  val kind = when {
    isLikelyMasterPlaylistUrl(trimmed) -> "master"
    isLikelySingleVariantChildPlaylistUrl(trimmed) -> "child"
    else -> "stream"
  }
  return if (rawQuery.isNotEmpty()) "$kind:$host$cleanPath?$rawQuery" else "$kind:$host$cleanPath"
}

private fun buildSourceBoundHeaders(
  refererUrl: String,
  userAgent: String,
  explicitOrigin: String = ""
): Map<String, String> {
  val cleanRef = refererUrl.trim()
  val cleanExplicitOrigin = explicitOrigin.trim()
  val headers = LinkedHashMap<String, String>()
  if (cleanRef.isNotBlank()) {
    headers["Referer"] = cleanRef
  }
  val origin = if (cleanExplicitOrigin.isNotBlank()) {
    cleanExplicitOrigin
  } else if (cleanRef.isNotBlank()) {
    try {
      val uri = Uri.parse(cleanRef)
      if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
        "${uri.scheme}://${uri.host}"
      } else {
        ""
      }
    } catch (_: Throwable) {
      ""
    }
  } else {
    ""
  }
  if (origin.isNotBlank()) {
    headers["Origin"] = origin
  }
  if (userAgent.isNotBlank()) {
    headers["User-Agent"] = userAgent
  }
  return headers
}

private fun applyWebViewVideoIsolationCss(wv: WebView?, resizeMode: String) {
  if (wv == null) return
  val cssObjectFit = when (TvPreferencesRepository.normalizeVideoResizeMode(resizeMode)) {
    TvPreferencesRepository.RESIZE_MODE_STRETCH -> "fill"
    TvPreferencesRepository.RESIZE_MODE_FILL -> "cover"
    else -> "contain"
  }
  val js = """
    (function() {
      try {
        var applyToDoc = function(doc) {
          if (!doc) return;
          var head = doc.head || doc.documentElement;
          if (!head) return;
          var oldPage = doc.getElementById('asser-page-mode-css');
          if (oldPage) oldPage.remove();
          var oldClean = doc.getElementById('asser-clean-player-css');
          if (oldClean) oldClean.remove();
          var s = doc.getElementById('asser-video-focus-css');
          if (!s) {
            s = doc.createElement('style');
            s.id = 'asser-video-focus-css';
            head.appendChild(s);
          }
          s.textContent =
            'header, nav, footer, .navbar, #header, #footer, .site-header, .site-footer, ' +
            '.breadcrumb, .breadcrumbs, #comments, .comments-area, .share-buttons, .social-share, ' +
            'aside, .sidebar, .Single--Sidebar, .related--posts, .allepcont, .seasons--episodes, ' +
            '.jwplayer.jw-state-playing .jw-preview, .jwplayer.jw-state-playing .jw-poster ' +
            '{ display: none !important; } ' +
            'html, body { width: 100% !important; height: 100% !important; min-height: 100% !important; margin: 0 !important; padding: 0 !important; background: #000 !important; overflow: auto !important; } ' +
            'video, .jw-video { display: block !important; opacity: 1 !important; visibility: visible !important; z-index: 2 !important; background: transparent !important; }';
          var vids = doc.querySelectorAll('video');
          for (var i = 0; i < vids.length; i++) {
            var v = vids[i];
            v.style.setProperty('display', 'block', 'important');
            v.style.setProperty('opacity', '1', 'important');
            v.style.setProperty('visibility', 'visible', 'important');
            v.style.setProperty('width', '100%', 'important');
            v.style.setProperty('height', '100%', 'important');
            v.style.setProperty('min-height', '220px', 'important');
            v.style.setProperty('max-width', 'none', 'important');
            v.style.setProperty('max-height', 'none', 'important');
            v.style.setProperty('object-fit', '$cssObjectFit', 'important');
            var p = v.parentElement;
            var depth = 0;
            while (p && p !== doc.body && depth < 6) {
              p.style.setProperty('display', 'block', 'important');
              p.style.setProperty('opacity', '1', 'important');
              p.style.setProperty('visibility', 'visible', 'important');
              p.style.setProperty('width', '100%', 'important');
              p.style.setProperty('height', '100%', 'important');
              p.style.setProperty('max-width', 'none', 'important');
              p.style.setProperty('min-height', '100%', 'important');
              p = p.parentElement;
              depth++;
            }
          }
        };
        applyToDoc(document);
        var ifs = document.querySelectorAll('iframe');
        for (var j = 0; j < ifs.length; j++) {
          try { applyToDoc(ifs[j].contentDocument || (ifs[j].contentWindow && ifs[j].contentWindow.document)); } catch(e) {}
        }
      } catch(e) {}
    })();
  """.trimIndent()
  try {
    wv.evaluateJavascript(js, null)
  } catch (_: Throwable) {}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
  repository: TvPreferencesRepository,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val activity = remember(context) { context.findActivity() }
  val configuration = LocalConfiguration.current
  val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
  val scope = rememberCoroutineScope()
  val searchService = remember { SearchAndSubtitlesService() }
  val traktSyncService = remember { TraktSyncService() }
  val sportsViewModel: SportsMatchesViewModel = viewModel(
    factory = remember(repository, context.applicationContext) {
      SportsMatchesViewModel.factory(repository, context.applicationContext)
    }
  )
  val accountRepository = remember { AccountAuthRepository(context.applicationContext) }
  val currentAccount by accountRepository.currentAccountFlow.collectAsState()
  val castManager = remember(context) { com.example.cast.CastSessionManager.getInstance(context.applicationContext) }
  val connectedCastDevice by castManager.connectedDeviceFlow.collectAsState()
  val isCastRemoteSessionActive by castManager.isCastRemoteSessionActiveFlow.collectAsState()
  val remoteCastStatus by castManager.remoteStatusFlow.collectAsState()
  val showCastSheet by castManager.showSheetFlow.collectAsState()
  val isTvHardware = remember(context) { com.example.cast.CastAccountIdentity.isTvDevice(context) }
  var activeCastSession by remember { mutableStateOf<com.example.cast.CastTvPlaybackSession?>(null) }
  var castRecoveryJob by remember { mutableStateOf<Job?>(null) }
  var showCastEpisodesSheet by remember { mutableStateOf(false) }

  LaunchedEffect(currentAccount?.email) {
    castManager.syncAuthAccountEmail(currentAccount?.email)
  }

  // Matches Feature State (completely isolated from Movies/Series & Trakt)
  var selectedSportsMatch by remember { mutableStateOf<MergedSportsMatch?>(null) }
  var activeSportsPlayback by remember { mutableStateOf<ActiveSportsPlayback?>(null) }
  var isLaunchingSportsStream by remember { mutableStateOf(false) }

  // Display Mode & Dialogs
  val displayMode by repository.displayModeFlow.collectAsState()
  var showDisplayModeDialog by remember { mutableStateOf(!repository.hasSelectedDisplayMode()) }
  var showAdBlockDialog by remember { mutableStateOf(false) }
  var showFavoritesDialog by remember { mutableStateOf(false) }
  var showHistoryDialog by remember { mutableStateOf(false) }
  var showGuideDialog by remember { mutableStateOf(false) }
  var showSubtitlesDialog by remember { mutableStateOf(false) }
  var showQualityDialog by remember { mutableStateOf(false) }
  var prePlayQualitySheet by remember { mutableStateOf<PrePlayQualitySheetState?>(null) }
  var prePlayManifestProbeJob by remember { mutableStateOf<Job?>(null) }
  var showUpdateDialog by remember { mutableStateOf(false) }
  var showDiagnosticsDialog by remember { mutableStateOf(false) }
  var showAccountDialog by remember { mutableStateOf(false) }
  var showSettingsDialog by remember { mutableStateOf(false) }
  var isSyncingTrakt by remember { mutableStateOf(false) }

  suspend fun getValidTraktCredentials(forceRefresh: Boolean = false): Pair<String, String>? {
    val clientId = repository.getTraktClientId().trim()
    val clientSecret = repository.getTraktClientSecret().trim()
    var accessToken = repository.getTraktAccessToken().trim()
    val refreshToken = repository.getTraktRefreshToken().trim()
    val expiresAtMs = repository.getTraktTokenExpiresAtMs()
    if (clientId.isBlank() || accessToken.isBlank()) return null

    val isExpiredOrNear = expiresAtMs > 0L && System.currentTimeMillis() >= (expiresAtMs - 5 * 60_000L)
    if ((forceRefresh || isExpiredOrNear) && refreshToken.isNotBlank()) {
      val refreshed = traktSyncService.refreshAccessToken(clientId, clientSecret, refreshToken)
      if (refreshed != null) {
        accessToken = refreshed.accessToken
        val currentUsername = repository.getTraktUsername()
        repository.saveTraktOAuthCredentials(
          clientId = clientId,
          clientSecret = clientSecret,
          accessToken = refreshed.accessToken,
          refreshToken = refreshed.refreshToken,
          expiresAtMs = refreshed.expiresAtMs,
          username = currentUsername
        )
        accountRepository.saveTraktConfigForCurrentAccount(
          clientId = clientId,
          clientSecret = clientSecret,
          accessToken = refreshed.accessToken,
          refreshToken = refreshed.refreshToken,
          expiresAtMs = refreshed.expiresAtMs,
          traktUsername = currentUsername
        )
      }
    }
    return clientId to accessToken
  }

  val pendingForcedTraktResyncRef = remember { AtomicBoolean(false) }

  fun triggerFullTraktSync(showToast: Boolean = true, forceRefresh: Boolean = true) {
    if (!forceRefresh && repository.isTraktUpNextCacheFresh()) {
      return
    }
    if (isSyncingTrakt) {
      if (forceRefresh) {
        pendingForcedTraktResyncRef.set(true)
      }
      return
    }
    scope.launch {
      isSyncingTrakt = true
      try {
        var creds = getValidTraktCredentials(forceRefresh = false)
        if (creds == null) {
          if (showToast) {
            SafeToast.show(context, "يرجى ربط حساب Trakt بالكود أولاً")
          }
          return@launch
        }
        var result = traktSyncService.syncFullAccountData(
          clientId = creds.first,
          accessToken = creds.second,
          forceRefresh = forceRefresh
        )
        if (result is TraktFullSyncResult.Unauthorized) {
          val refreshedCreds = getValidTraktCredentials(forceRefresh = true)
          if (refreshedCreds != null) {
            creds = refreshedCreds
            result = traktSyncService.syncFullAccountData(
              clientId = refreshedCreds.first,
              accessToken = refreshedCreds.second,
              forceRefresh = true
            )
          }
        }
        when (val finalRes = result) {
          is TraktFullSyncResult.Success -> {
            val resolvedUsername = finalRes.username.ifBlank { repository.getTraktUsername() }
            if (resolvedUsername.isNotBlank()) {
              repository.saveTraktOAuthCredentials(
                clientId = repository.getTraktClientId(),
                clientSecret = repository.getTraktClientSecret(),
                accessToken = repository.getTraktAccessToken(),
                refreshToken = repository.getTraktRefreshToken(),
                expiresAtMs = repository.getTraktTokenExpiresAtMs(),
                username = resolvedUsername
              )
              accountRepository.saveTraktConfigForCurrentAccount(
                clientId = repository.getTraktClientId(),
                clientSecret = repository.getTraktClientSecret(),
                accessToken = repository.getTraktAccessToken(),
                refreshToken = repository.getTraktRefreshToken(),
                expiresAtMs = repository.getTraktTokenExpiresAtMs(),
                traktUsername = resolvedUsername
              )
            }
            repository.mergeTraktProgressItems(
              traktItems = finalRes.upNextItems,
              stats = finalRes.stats,
              watchedEpisodeKeys = finalRes.watchedEpisodeKeys
            )
            repository.saveTraktExcludedShows(finalRes.excludedShows)
            repository.mergeTraktPlaybackProgress(finalRes.playbackProgressItems)
            repository.saveTraktCalendar(emptyList())
            repository.saveTraktWatchlist(emptyList())
            if (showToast) {
              val s = finalRes.stats
              SafeToast.show(
                context,
                "تمت المزامنة مع Trakt ✓ (المسحوب ${s.totalWatchedFetched} • المستبعد ${s.completedFilteredCount + s.hiddenFilteredCount + s.noNextEpisodeFilteredCount} • الصافي ${finalRes.upNextItems.size} • استكمال ${finalRes.playbackProgressItems.size})",
                isLong = true
              )
            }
          }
          is TraktFullSyncResult.Unauthorized -> {
            val errMsg = "فشلت المزامنة مع Trakt: انتهت صلاحية الجلسة — يرجى إعادة الربط بالكود"
            repository.setTraktLastSyncError(errMsg)
            SafeToast.show(context, errMsg, isLong = true)
          }
          is TraktFullSyncResult.Error -> {
            repository.setTraktLastSyncError(finalRes.message)
            SafeToast.show(context, finalRes.message, isLong = true)
          }
        }
      } finally {
        isSyncingTrakt = false
        if (pendingForcedTraktResyncRef.getAndSet(false)) {
          triggerFullTraktSync(showToast = false, forceRefresh = true)
        }
      }
    }
  }

  fun buildTraktSyncItemForEpisode(
    rawShowTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    extraAliases: List<String> = emptyList()
  ): Pair<UpNextItem, UpNextItem?> {
    val allTitleCandidates = buildList {
      for (raw in listOf(rawShowTitle) + extraAliases) {
        for (cand in traktSyncService.buildCleanTraktTitleCandidates(raw)) {
          if (cand.isNotBlank() && cand !in this) add(cand)
        }
      }
    }
    val cleanShow = allTitleCandidates.firstOrNull().orEmpty().ifBlank {
      SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(rawShowTitle).ifBlank { rawShowTitle }.trim()
    }
    val candidateKeys = allTitleCandidates
      .map { TvPreferencesRepository.buildNormalizedContentKey(it, null, null, isSeries = false) }
      .filter { it.isNotBlank() }
      .toSet()

    val matchedUpNext = repository.upNextFlow.value.firstOrNull { upItem ->
      (upItem.seriesKey.isNotBlank() && upItem.seriesKey in candidateKeys) ||
        allTitleCandidates.any { cand -> upItem.showTitle.equals(cand, ignoreCase = true) }
    }
    val resolvedShowTitle = matchedUpNext?.showTitle?.takeIf { it.isNotBlank() } ?: cleanShow
    val showKey = matchedUpNext?.seriesKey?.takeIf { it.isNotBlank() }
      ?: TvPreferencesRepository.buildNormalizedContentKey(resolvedShowTitle, null, null, isSeries = false)

    val itemForSync = (matchedUpNext ?: UpNextItem(
      id = "trakt_ep_${showKey}_${seasonNumber}_$episodeNumber",
      seriesKey = showKey,
      showTitle = resolvedShowTitle,
      seasonNumber = seasonNumber.coerceAtLeast(1),
      episodeNumber = episodeNumber.coerceAtLeast(1),
      fromTrakt = true
    )).copy(
      showTitle = resolvedShowTitle,
      seasonNumber = seasonNumber.coerceAtLeast(1),
      episodeNumber = episodeNumber.coerceAtLeast(1),
      traktEpisodeId = if (
        matchedUpNext != null &&
        matchedUpNext.seasonNumber == seasonNumber &&
        matchedUpNext.episodeNumber == episodeNumber
      ) {
        matchedUpNext.traktEpisodeId
      } else {
        ""
      }
    )
    return itemForSync to matchedUpNext
  }

  val lastPauseScrobbleKeyRef = remember { AtomicReference("") }
  val lastPauseScrobbleTimeRef = remember { AtomicReference(0L) }
  val lastPauseScrobblePctRef = remember { AtomicReference(-1f) }
  val autoMarkedWatchedSessionKeysRef = remember {
    java.util.Collections.synchronizedSet(mutableSetOf<String>())
  }

  fun refreshTraktPlaybackOnly() {
    if (!repository.isTraktConnected()) return
    scope.launch {
      try {
        val creds = getValidTraktCredentials(forceRefresh = false) ?: return@launch
        val playbackItems = traktSyncService.fetchPlaybackProgress(
          clientId = creds.first,
          accessToken = creds.second
        )
        if (playbackItems.isNotEmpty()) {
          repository.mergeTraktPlaybackProgress(playbackItems)
        }
      } catch (e: Exception) {
        AppDiagnosticsLogger.log("TraktPlayback", "Quick playback refresh failed: ${e.message}")
      }
    }
  }

  fun deleteContinueWatchingEntry(entryId: String) {
    val removed = repository.removeHistoryEntry(entryId)
    val playbackId = removed?.traktPlaybackId ?: 0L
    if (playbackId > 0L && repository.isTraktConnected()) {
      scope.launch {
        val creds = getValidTraktCredentials(forceRefresh = false) ?: return@launch
        traktSyncService.removePlaybackProgress(creds.first, creds.second, playbackId)
      }
    }
  }

  fun clearContinueWatchingHistory() {
    val removedPlaybackIds = repository.clearHistory()
    if (removedPlaybackIds.isNotEmpty() && repository.isTraktConnected()) {
      scope.launch {
        val creds = getValidTraktCredentials(forceRefresh = false) ?: return@launch
        for (pid in removedPlaybackIds.take(15)) {
          traktSyncService.removePlaybackProgress(creds.first, creds.second, pid)
        }
      }
    }
  }

  fun updateLocalWatchedEpisodeState(
    rawShowTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    markWatched: Boolean,
    extraAliases: List<String> = emptyList()
  ) {
    if (episodeNumber <= 0) return
    val s = seasonNumber.coerceAtLeast(1)
    val e = episodeNumber.coerceAtLeast(1)
    val prefixRegex = Regex("^(?:مسلسل|فيلم|برنامج|انمي|أنمي)\\s+")
    val candidates = buildSet {
      for (raw in listOf(rawShowTitle) + extraAliases) {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) continue
        add(trimmed)
        for (cleanCand in traktSyncService.buildCleanTraktTitleCandidates(trimmed)) {
          if (cleanCand.isNotBlank()) add(cleanCand)
        }
        val strippedSuffix = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(trimmed).trim()
        if (strippedSuffix.isNotBlank()) {
          add(strippedSuffix)
          val strippedPrefix = strippedSuffix.replace(prefixRegex, "").trim()
          if (strippedPrefix.isNotBlank()) add(strippedPrefix)
        }
        val rawStrippedPrefix = trimmed.replace(prefixRegex, "").trim()
        if (rawStrippedPrefix.isNotBlank()) add(rawStrippedPrefix)
      }
    }
    for (titleCandidate in candidates) {
      if (markWatched) {
        repository.markEpisodeWatched(titleCandidate, s, e)
      } else {
        repository.unmarkEpisodeWatched(titleCandidate, s, e)
      }
    }
  }

  fun sendPlayerScrobbleToTrakt(
    showTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    action: String,
    progressPercent: Float,
    extraAliases: List<String> = emptyList()
  ) {
    val cleanTitle = traktSyncService.buildCleanTraktTitleCandidates(showTitle).firstOrNull().orEmpty()
      .ifBlank { SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(showTitle).ifBlank { showTitle }.trim() }
    if (cleanTitle.isBlank()) return
    // Suppress phone-side Trakt scrobbling while TV owns playback (eliminates duplicate phone+TV /scrobble/start spam)
    if (activeCastSession == null && com.example.cast.CastPlaybackBridge.isPhoneScrobbleSuppressedFlow.value) {
      return
    }
    if (episodeNumber > 0 && progressPercent >= 85f) {
      updateLocalWatchedEpisodeState(
        rawShowTitle = cleanTitle,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        markWatched = true,
        extraAliases = extraAliases
      )
    }
    if (!repository.isTraktConnected()) return

    val isPauseAction = action.equals("pause", ignoreCase = true)
    val dedupKey = "${cleanTitle.lowercase()}|s${seasonNumber}e${episodeNumber}"
    if (isPauseAction) {
      // Never send a pause scrobble if this episode/movie was already auto-marked watched at >=85%
      if (autoMarkedWatchedSessionKeysRef.contains(dedupKey) || progressPercent >= 85f) {
        return
      }
      val nowMs = System.currentTimeMillis()
      val prevKey = lastPauseScrobbleKeyRef.get()
      val prevTime = lastPauseScrobbleTimeRef.get()
      val prevPct = lastPauseScrobblePctRef.get()
      if (prevKey == dedupKey && (nowMs - prevTime) < 8_000L && kotlin.math.abs(progressPercent - prevPct) < 1.0f) {
        return
      }
      lastPauseScrobbleKeyRef.set(dedupKey)
      lastPauseScrobbleTimeRef.set(nowMs)
      lastPauseScrobblePctRef.set(progressPercent)
    }

    val isEpisode = episodeNumber > 0
    val itemForSync = if (isEpisode) {
      buildTraktSyncItemForEpisode(cleanTitle, seasonNumber, episodeNumber, extraAliases).first
    } else {
      null
    }

    scope.launch {
      val creds = getValidTraktCredentials(forceRefresh = false)
      if (creds == null) {
        if (!isPauseAction) {
          val errMsg = "فشل إرسال حالة التشغيل (Scrobble $action) إلى Trakt: تعذر التحقق من الجلسة"
          repository.setTraktLastSyncError(errMsg)
        }
        return@launch
      }
      val ok = if (isEpisode && itemForSync != null) {
        traktSyncService.scrobbleEpisode(
          clientId = creds.first,
          accessToken = creds.second,
          action = action,
          item = itemForSync,
          progressPercent = progressPercent
        )
      } else {
        traktSyncService.scrobbleMovie(
          clientId = creds.first,
          accessToken = creds.second,
          action = action,
          movieTitle = cleanTitle,
          progressPercent = progressPercent
        )
      }
      if (!ok) {
        if (isPauseAction) {
          AppDiagnosticsLogger.log("TraktScrobble", "Pause scrobble deferred/failed for $cleanTitle (${progressPercent.toInt()}%)")
        } else {
          val errMsg = "تعذر مزامنة حالة المشاهدة (Scrobble $action) مع Trakt"
          repository.setTraktLastSyncError(errMsg)
        }
      } else if (action.equals("stop", ignoreCase = true) && progressPercent >= 85f) {
        if (!isEpisode) {
          repository.removeMovieFromContinueWatching(cleanTitle)
        }
        triggerFullTraktSync(showToast = false, forceRefresh = true)
      }
    }
  }

  fun syncPlayerEpisodeWithTrakt(
    showTitle: String,
    seasonNumber: Int,
    episodeNumber: Int,
    markWatched: Boolean,
    useScrobbleStop: Boolean = false,
    showToast: Boolean = true,
    extraAliases: List<String> = emptyList()
  ) {
    val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(showTitle)
      .ifBlank { showTitle }
      .trim()
    if (cleanShow.isBlank() || episodeNumber <= 0) return
    val s = seasonNumber.coerceAtLeast(1)
    val e = episodeNumber.coerceAtLeast(1)
    val epLabel = "S%02dE%02d".format(java.util.Locale.US, s, e)
    val (itemForSync, _) = buildTraktSyncItemForEpisode(cleanShow, s, e, extraAliases)
    val canonicalDedupKey = "${itemForSync.showTitle.lowercase()}|s${s}e${e}"
    if (markWatched) {
      autoMarkedWatchedSessionKeysRef.add(canonicalDedupKey)
      autoMarkedWatchedSessionKeysRef.add("${cleanShow.lowercase()}|s${s}e${e}")
    } else {
      autoMarkedWatchedSessionKeysRef.remove(canonicalDedupKey)
      autoMarkedWatchedSessionKeysRef.remove("${cleanShow.lowercase()}|s${s}e${e}")
    }

    // Immediately update local watched state so the UI episode card & player badge reflect watched status right away
    updateLocalWatchedEpisodeState(
      rawShowTitle = itemForSync.showTitle,
      seasonNumber = s,
      episodeNumber = e,
      markWatched = markWatched,
      extraAliases = extraAliases + listOf(cleanShow)
    )

    if (!repository.isTraktConnected()) {
      val errMsg = "يرجى ربط حساب Trakt أولاً لتحديث سجل المشاهدة ($epLabel)"
      repository.setTraktLastSyncError(errMsg)
      if (showToast) {
        SafeToast.show(context, errMsg, isLong = true)
      }
      return
    }

    scope.launch {
      val creds = getValidTraktCredentials(forceRefresh = false)
      if (creds == null) {
        val errMsg = "فشل الاتصال بـ Trakt لتحديث $epLabel — يرجى إعادة الربط أو المحاولة مجدداً"
        repository.setTraktLastSyncError(errMsg)
        if (showToast) {
          SafeToast.show(context, errMsg, isLong = true)
        }
        return@launch
      }

      val synced = if (markWatched) {
        if (useScrobbleStop) {
          traktSyncService.scrobbleEpisode(creds.first, creds.second, "stop", itemForSync, 100f)
        } else {
          traktSyncService.markEpisodeWatched(creds.first, creds.second, itemForSync)
        }
      } else {
        traktSyncService.unmarkEpisodeWatched(creds.first, creds.second, itemForSync)
      }

      if (synced) {
        repository.setTraktLastSyncError(null)
        updateLocalWatchedEpisodeState(
          rawShowTitle = itemForSync.showTitle,
          seasonNumber = s,
          episodeNumber = e,
          markWatched = markWatched,
          extraAliases = extraAliases + listOf(cleanShow)
        )
        if (markWatched) {
          if (showToast) {
            SafeToast.show(context, "تم تسجيل $epLabel كمُشاهد في Trakt ✓")
          }
        } else {
          if (showToast) {
            SafeToast.show(context, "تم إزالة $epLabel من سجل Trakt ✓")
          }
        }
        // Rule 7: Refresh immediately after marking an episode as watched
        triggerFullTraktSync(showToast = false, forceRefresh = true)
      } else {
        val errMsg = if (markWatched) {
          "فشل إرسال مشاهدة الحلقة $epLabel إلى Trakt — تحقق من الاتصال وحاول مجدداً"
        } else {
          "فشل إلغاء مشاهدة الحلقة $epLabel في Trakt — تحقق من الاتصال وحاول مجدداً"
        }
        repository.setTraktLastSyncError(errMsg)
        SafeToast.show(context, errMsg, isLong = true)
      }
    }
  }

  fun markUpNextItemWatchedOfficial(item: UpNextItem, showToast: Boolean = true) {
    val epLabel = "S%02dE%02d".format(java.util.Locale.US, item.seasonNumber, item.episodeNumber)
    if (!repository.isTraktConnected()) {
      val errMsg = "يرجى ربط حساب Trakt أولاً لتحديث التالي للمشاهدة"
      repository.setTraktLastSyncError(errMsg)
      SafeToast.show(context, errMsg, isLong = true)
      return
    }
    scope.launch {
      val creds = getValidTraktCredentials(forceRefresh = false)
      if (creds == null) {
        val errMsg = "فشل تحديث $epLabel في Trakt: انتهت صلاحية الجلسة"
        repository.setTraktLastSyncError(errMsg)
        SafeToast.show(context, errMsg, isLong = true)
        return@launch
      }
      val synced = traktSyncService.markEpisodeWatched(creds.first, creds.second, item)
      if (synced) {
        repository.setTraktLastSyncError(null)
        repository.markEpisodeWatched(item.showTitle, item.seasonNumber, item.episodeNumber)
        if (showToast) {
          SafeToast.show(context, "تم تعليم $epLabel كمُشاهد وتحديث Trakt ✓")
        }
        // Rule 7: Refresh the Up Next list immediately from Trakt after POST /sync/history
        triggerFullTraktSync(showToast = false, forceRefresh = true)
      } else {
        val errMsg = "فشل تسجيل الحلقة $epLabel كمُشاهدة في Trakt — يرجى إعادة المحاولة"
        repository.setTraktLastSyncError(errMsg)
        SafeToast.show(context, errMsg, isLong = true)
      }
    }
  }

  // Restore saved Trakt tokens from active Room account if needed, and refresh stored list from Trakt
  LaunchedEffect(currentAccount?.id) {
    val acc = currentAccount
    if (acc != null && acc.traktAccessToken.isNotBlank() && acc.traktClientId.isNotBlank() && !repository.isTraktConnected()) {
      repository.saveTraktOAuthCredentials(
        clientId = acc.traktClientId,
        clientSecret = acc.traktClientSecret,
        accessToken = acc.traktAccessToken,
        refreshToken = acc.traktRefreshToken,
        expiresAtMs = acc.traktTokenExpiresAtMs,
        username = acc.traktUsername
      )
    }
    if (repository.isTraktConnected()) {
      // Stagger initial background Trakt sync 2.8s after startup so frame-1 & poster decoding don't collide at [APP_START]
      kotlinx.coroutines.delay(2_800L)
      if (repository.isTraktUpNextCacheFresh()) {
        // Always pull fresh cross-device Continue Watching progress with a single lightweight request
        refreshTraktPlaybackOnly()
      } else {
        triggerFullTraktSync(showToast = false, forceRefresh = true)
      }
    }
  }

  val currentVideoQuality by repository.preferredQualityFlow.collectAsState()
  val currentVideoResizeMode by repository.videoResizeModeFlow.collectAsState()
  // Default video aspect ratio mode to "fit" (AspectRatioFrameLayout.RESIZE_MODE_FIT) so portrait 1280x720 videos are never stretched/cropped to 3694x2078
  LaunchedEffect(Unit) {
    if (repository.getVideoResizeMode() == TvPreferencesRepository.RESIZE_MODE_FILL) {
      repository.setVideoResizeMode(TvPreferencesRepository.RESIZE_MODE_FIT)
    }
  }
  var detectedVideoQualities by remember { mutableStateOf<List<VideoQualityOption>>(emptyList()) }
  var isHomeActive by remember { mutableStateOf(true) }
  var selectedMainTab by remember { mutableStateOf(AppMainTab.ASSER_TV) }
  val showBrowserTab by repository.showBrowserTabFlow.collectAsState()
  val showTraktTab by repository.showTraktTabFlow.collectAsState()
  val showMatchesTab by repository.showMatchesTabFlow.collectAsState()
  LaunchedEffect(selectedMainTab, showBrowserTab, showTraktTab, showMatchesTab) {
    val isHidden = when (selectedMainTab) {
      AppMainTab.BROWSER -> !showBrowserTab
      AppMainTab.TRAKT -> !showTraktTab
      AppMainTab.MATCHES -> !showMatchesTab
      AppMainTab.ASSER_TV -> false
    }
    if (isHidden) {
      if (selectedMainTab == AppMainTab.MATCHES) {
        selectedSportsMatch = null
      }
      selectedMainTab = AppMainTab.ASSER_TV
    }
  }
  val homeSearchFocusRequester = remember { FocusRequester() }
  val movieSearchFocusRequester = remember { FocusRequester() }
  val browserOmniboxFocusRequester = remember { FocusRequester() }
  var isMovieSearchScreenOpen by remember { mutableStateOf(false) }
  var movieSearchInitialQuery by remember { mutableStateOf("") }
  var movieSearchMediaType by remember { mutableStateOf<String?>(null) }
  var movieSearchTargetYear by remember { mutableStateOf("") }
  var movieSearchTargetTmdbId by remember { mutableIntStateOf(0) }
  var movieSearchPreferArabicPortals by remember { mutableStateOf(false) }
  var movieSearchRequestNonce by remember { mutableIntStateOf(0) }
  var pendingSourcePickShowTitle by remember { mutableStateOf("") }
  var pendingSourcePickSeason by remember { mutableIntStateOf(0) }
  var pendingSourcePickEpisode by remember { mutableIntStateOf(0) }
  var pendingSourcePickIsMovie by remember { mutableStateOf(false) }
  var pendingSourcePickResumeMs by remember { mutableLongStateOf(0L) }
  var activeBackgroundPortalSearchJob by remember { mutableStateOf<Job?>(null) }
  var isGeneralBrowserSession by remember { mutableStateOf(false) }

  // Unified Player Episodes & Advanced Bottom Sheet State (closed by default so video fills whole screen)
  var isWatchSidePanelOpen by remember { mutableStateOf(false) }
  var lastSearchQuery by remember { mutableStateOf("") }
  var lastSearchPortalResults by remember {
    mutableStateOf<Map<StreamingPortal, List<SearchResultItem>>>(emptyMap())
  }
  var seriesStructure by remember { mutableStateOf(ScrapedSeriesStructure()) }
  var isScrapingSeries by remember { mutableStateOf(false) }

  // Portal & Control Mode
  var activePortal by remember { mutableStateOf(repository.getActivePortal()) }
  var controlMode by remember { mutableStateOf(repository.getControlMode()) }

  fun openMovieSearchScreen(
    query: String = "",
    mediaType: String? = null,
    source: String = "search_entry",
    targetSeason: Int = 0,
    targetEpisode: Int = 0,
    targetIsMovie: Boolean = false,
    targetResumeMs: Long = 0L,
    preservePendingTarget: Boolean = false,
    targetYear: String = "",
    targetTmdbId: Int = 0,
    preferArabicPortals: Boolean = false
  ) {
    val cleanQuery = query.trim()
    val normalizedType = mediaType?.trim()?.lowercase()?.ifBlank { null }
    val providers = SearchAndSubtitlesService.resolveSearchPortals(
      mediaType = normalizedType,
      preferArabicPortals = preferArabicPortals
    )
    AppDiagnosticsLogger.recordBreadcrumb(
      context,
      "SEARCH_TAP",
      "activePortal=${activePortal.id}, source=$source, mediaType=${normalizedType ?: "all"}, year=$targetYear, tmdbId=$targetTmdbId, providers=${providers.joinToString(",") { it.id }}"
    )
    AppDiagnosticsLogger.log(
      "Search",
      "[SEARCH_TAP] activePortal=${activePortal.id}, source=$source, mediaType=${normalizedType ?: "all"}, year=$targetYear, tmdbId=$targetTmdbId"
    )
    if (preservePendingTarget && cleanQuery.isNotBlank()) {
      pendingSourcePickShowTitle = cleanQuery
      pendingSourcePickSeason = if (targetIsMovie) 0 else targetSeason.coerceAtLeast(1)
      pendingSourcePickEpisode = if (targetIsMovie) 0 else targetEpisode.coerceAtLeast(1)
      pendingSourcePickIsMovie = targetIsMovie
      pendingSourcePickResumeMs = targetResumeMs.coerceAtLeast(0L)
    } else {
      pendingSourcePickShowTitle = ""
      pendingSourcePickSeason = 0
      pendingSourcePickEpisode = 0
      pendingSourcePickIsMovie = false
      pendingSourcePickResumeMs = 0L
    }
    isWatchSidePanelOpen = false
    selectedSportsMatch = null
    selectedMainTab = AppMainTab.ASSER_TV
    isHomeActive = true
    movieSearchInitialQuery = cleanQuery
    movieSearchMediaType = normalizedType
    movieSearchTargetYear = targetYear.trim()
    movieSearchTargetTmdbId = targetTmdbId
    movieSearchPreferArabicPortals = preferArabicPortals
    movieSearchRequestNonce += 1
    isMovieSearchScreenOpen = true
  }

  // Web & Player State
  var isBarVisible by remember { mutableStateOf(true) }
  var isFullscreenVideo by remember { mutableStateOf(false) }
  var loadingProgress by remember { mutableIntStateOf(0) }
  var pageTitle by remember { mutableStateOf("") }
  var currentUrl by remember { mutableStateOf("") }
  var activeWatchPageUrl by remember { mutableStateOf("") }
  var activeServerName by remember { mutableStateOf("") }
  var activeEmbedRefererUrl by remember { mutableStateOf("") }
  var isCurrentUrlDirectEmbed by remember { mutableStateOf(false) }

  // Virtual Mouse Coordinates
  var cursorX by remember { mutableFloatStateOf(960f) }
  var cursorY by remember { mutableFloatStateOf(540f) }

  // Data from Preferences
  val bookmarks by repository.bookmarksFlow.collectAsState()
  val history by repository.historyFlow.collectAsState()

  // References & Zero-Background-WebView Lifecycle State
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var fullscreenContainerRef by remember { mutableStateOf<FrameLayout?>(null) }
  var webChromeClientRef by remember { mutableStateOf<TvWebChromeClient?>(null) }
  var isWebViewMounted by remember { mutableStateOf(false) }
  var pendingWebViewLoad by remember { mutableStateOf<PendingWebViewLoad?>(null) }
  val destroyedWebViews = remember {
    java.util.Collections.newSetFromMap(java.util.IdentityHashMap<WebView, Boolean>())
  }

  // Atomic deduplication guards so Compose recompositions NEVER double-load portals or embeds
  val inFlightScrapeKeyRef = remember { AtomicReference<String?>(null) }
  val lastResolvedScrapeKeyRef = remember { AtomicReference<String?>(null) }
  val lastWebViewLoadedKeyRef = remember { AtomicReference<String?>(null) }
  var activeEpisodeScrapeRequest by remember { mutableStateOf<EpisodeScrapeRequest?>(null) }
  var scrapeForceNonce by remember { mutableLongStateOf(0L) }
  var activeServerSelectionJob by remember { mutableStateOf<Job?>(null) }

  var lastBackPressTime by remember { mutableStateOf(0L) }
  var webViewRecreateKey by remember { mutableIntStateOf(0) }
  var lastRendererCrashTimeMs by remember { mutableLongStateOf(0L) }
  var rendererCrashCount by remember { mutableIntStateOf(0) }
  var detectedVideoUrl by remember { mutableStateOf<String?>(null) }
  var detectedVideoHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
  var playNativeVideoUrl by remember { mutableStateOf<String?>(null) }
  var preferNativePlayer by remember { mutableStateOf(true) }
  var userManuallyDismissedNativePlayer by remember { mutableStateOf(false) }
  var activeSubtitleItem by remember { mutableStateOf<SubtitleItem?>(null) }
  var lastAutoSubEpisodeKey by remember { mutableStateOf("") }
  var manualSubtitleEpisodeKey by remember { mutableStateOf("") }
  val subtitleStyle by repository.subtitleStyleFlow.collectAsState()
  val autoPlayNextEpisode by repository.autoPlayNextEpisodeFlow.collectAsState()
  val clearSubtitleOnEpisodeChange by repository.clearSubtitleOnEpisodeChangeFlow.collectAsState()
  val audioBoostPercent by repository.audioBoostPercentFlow.collectAsState()
  val watchedEpisodes by repository.watchedEpisodesFlow.collectAsState()
  var webVideoCurrentTimeMs by remember { mutableStateOf(0L) }
  var webVideoDurationMs by remember { mutableLongStateOf(0L) }
  var isWebVideoPaused by remember { mutableStateOf(false) }
  var showAppBottomBarInWebView by remember { mutableStateOf(false) }
  var isWebPlayerControlsVisible by remember { mutableStateOf(false) }
  var webControlsAutoHideNonce by remember { mutableIntStateOf(0) }
  var showWebGearSettingsSheet by remember { mutableStateOf(false) }
  var showWebVolumePopover by remember { mutableStateOf(false) }
  var webViewStatusBannerMessage by remember { mutableStateOf<String?>(null) }
  var webViewServerLoadNonce by remember { mutableLongStateOf(0L) }
  var isWebPageMode by remember { mutableStateOf(false) }
  var webPlayableVideoDetected by remember { mutableStateOf(false) }
  var showEmbedNoVideoBar by remember { mutableStateOf(false) }
  var pendingWebResumeSeekMs by remember { mutableLongStateOf(0L) }
  val webViewPageModeRef = remember { AtomicBoolean(false) }
  val webViewGeneralBrowserRef = remember { AtomicBoolean(false) }
  val webViewActiveUrlRef = remember { AtomicReference("") }
  val webViewHasPlayableVideoRef = remember { AtomicBoolean(false) }
  SideEffect {
    webViewPageModeRef.set(isWebPageMode)
    webViewGeneralBrowserRef.set(isGeneralBrowserSession)
    webViewActiveUrlRef.set(currentUrl)
    webViewHasPlayableVideoRef.set(webPlayableVideoDetected)
  }
  val failedNativeStreamUrls = remember { mutableSetOf<String>() }
  val failedMediaKeys = remember { mutableSetOf<String>() }
  val failedRenditionKeys = remember { mutableSetOf<String>() }
  val blockedWatchPageDefaultMediaKeys = remember { mutableSetOf<String>() }
  var pendingTopCinemaServerClick by remember { mutableStateOf<Pair<String, String>?>(null) }
  var episodeRecoveryGeneration by remember { mutableLongStateOf(0L) }
  val capturedNativeStreamUrls = remember { LinkedHashSet<String>() }
  fun markRenditionOnlyFailed(rawUrl: String) {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return
    failedNativeStreamUrls.add(trimmed)
    val renditionSig = extractRenditionSignature(trimmed)
    if (renditionSig.isNotBlank()) {
      failedRenditionKeys.add(renditionSig)
    }
  }
  fun isSameFailedRendition(rawUrl: String?): Boolean {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isBlank()) return false
    if (failedNativeStreamUrls.contains(trimmed)) return true
    val renditionSig = extractRenditionSignature(trimmed)
    return renditionSig.isNotBlank() && failedRenditionKeys.contains(renditionSig)
  }
  fun markNativeStreamFailed(rawUrl: String) {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return
    markRenditionOnlyFailed(trimmed)
    val mediaKey = SearchAndSubtitlesService.extractCanonicalMediaKey(trimmed)
    if (mediaKey.isNotBlank()) {
      failedMediaKeys.add(mediaKey)
    }
  }
  fun isNativeStreamFailed(rawUrl: String?): Boolean {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isBlank()) return false
    if (isSameFailedRendition(trimmed)) return true
    val mediaKey = SearchAndSubtitlesService.extractCanonicalMediaKey(trimmed)
    return mediaKey.isNotBlank() && failedMediaKeys.contains(mediaKey)
  }
  fun isStreamBlockedForActiveServer(rawUrl: String?): Boolean {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isBlank()) return false
    val activeSrv = activeServerName.trim()
    if (activeSrv.isBlank() || activeSrv.contains("vidtube", ignoreCase = true) || activeSrv.equals("تلقائي", ignoreCase = true)) {
      return false
    }
    val mediaKey = SearchAndSubtitlesService.extractCanonicalMediaKey(trimmed)
    if (mediaKey.isNotBlank() && blockedWatchPageDefaultMediaKeys.contains(mediaKey)) {
      return true
    }
    val onWatchPage = pendingTopCinemaServerClick != null ||
      (activeWatchPageUrl.isNotBlank() && currentUrl.trim().trimEnd('/').equals(activeWatchPageUrl.trim().trimEnd('/'), ignoreCase = true))
    return onWatchPage && trimmed.contains("vidtube", ignoreCase = true)
  }
  fun recordNativeStreamCandidate(u: String) {
    val c = u.trim(); val p = c.substringBefore('?').substringBefore('#').lowercase()
    if (!c.startsWith("http") || (!p.endsWith(".m3u8") && !p.endsWith(".mp4")) || capturedNativeStreamUrls.contains(c)) return
    if (capturedNativeStreamUrls.size >= 8) capturedNativeStreamUrls.firstOrNull()?.let { capturedNativeStreamUrls.remove(it) }
    capturedNativeStreamUrls.add(c)
  }
  val failedServerEmbedUrls = remember { mutableSetOf<String>() }
  val failedServerNames = remember { mutableSetOf<String>() }
  val okHttpRefreshedServerKeys = remember { mutableSetOf<String>() }
  var recoveryResumePosMs by remember { mutableLongStateOf(0L) }
  var recoveryCapturedSeekPosMs by remember { mutableLongStateOf(0L) }
  var activeRecoveryAttemptId by remember { mutableLongStateOf(0L) }
  var recoveryAttemptCounter by remember { mutableLongStateOf(0L) }
  var activeRecoveryEpisodeKey by remember { mutableStateOf("") }
  var hasPerformedEpisodeReResolve by remember { mutableStateOf(false) }
  val handledRecoveryAttemptIds = remember { mutableSetOf<Long>() }
  var cdnRecoveryJob by remember { mutableStateOf<Job?>(null) }

  fun resetEpisodeRecoveryState(clearFailedSets: Boolean) {
    cdnRecoveryJob?.cancel()
    cdnRecoveryJob = null
    activeRecoveryAttemptId = 0L
    recoveryResumePosMs = 0L
    recoveryCapturedSeekPosMs = 0L
    hasPerformedEpisodeReResolve = false
    handledRecoveryAttemptIds.clear()
    if (clearFailedSets) {
      episodeRecoveryGeneration += 1L
      activeRecoveryEpisodeKey = ""
      failedNativeStreamUrls.clear()
      failedMediaKeys.clear()
      failedRenditionKeys.clear()
      blockedWatchPageDefaultMediaKeys.clear()
      pendingTopCinemaServerClick = null
      failedServerEmbedUrls.clear()
      failedServerNames.clear()
      okHttpRefreshedServerKeys.clear()
    }
  }

  // Standardized Episode Display Title (`Silo S01E01` / `Lost S04E15` / `Movie (2024)`)
  // Backed by derivedStateOf so movablePlayerBox (movableContentOf) ALWAYS observes live updates
  // instead of capturing the initial empty "Asser TV" value at composition time!
  val standardizedMediaInfo by remember {
    derivedStateOf {
      SearchAndSubtitlesService.formatStandardizedEpisodeInfo(
        seriesTitle = seriesStructure.seriesTitle,
        pageTitle = pageTitle,
        lastSearchQuery = lastSearchQuery,
        watchPageUrl = activeWatchPageUrl.ifBlank { currentUrl },
        embedUrl = activeEmbedRefererUrl.ifBlank { currentUrl },
        serverName = activeServerName,
        isSeriesHint = seriesStructure.isSeries,
        selectedSeasonHint = seriesStructure.selectedSeasonNumber,
        currentEpisodeHint = seriesStructure.currentEpisodeNumber
      )
    }
  }

  val currentWatchUrlForSubKey = activeWatchPageUrl.ifBlank { currentUrl }.trim()
  val activeSeasonForSubKey = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
  val activeEpisodeForSubKey = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
  val episodeSubKey = "${activePortal.id}|$currentWatchUrlForSubKey|S${activeSeasonForSubKey}E$activeEpisodeForSubKey"

  // Automatic Arabic Subtitle Loader exclusively for WatchSeries (on new movie/episode, Continue Watching resume, or Auto-Next)
  LaunchedEffect(episodeSubKey, activePortal, isHomeActive, isGeneralBrowserSession) {
    if (isHomeActive || isGeneralBrowserSession) return@LaunchedEffect
    if (activePortal == StreamingPortal.WATCH_SERIES &&
      currentWatchUrlForSubKey.startsWith("http", ignoreCase = true) &&
      !currentWatchUrlForSubKey.contains("/search", ignoreCase = true) &&
      !currentWatchUrlForSubKey.contains("?s=", ignoreCase = true) &&
      episodeSubKey != lastAutoSubEpisodeKey &&
      episodeSubKey != manualSubtitleEpisodeKey
    ) {
      lastAutoSubEpisodeKey = episodeSubKey
      val info = SearchAndSubtitlesService.formatStandardizedEpisodeInfo(
        seriesTitle = seriesStructure.seriesTitle,
        pageTitle = pageTitle,
        lastSearchQuery = lastSearchQuery,
        watchPageUrl = currentWatchUrlForSubKey,
        embedUrl = activeEmbedRefererUrl.ifBlank { currentUrl },
        serverName = activeServerName,
        isSeriesHint = seriesStructure.isSeries || activeEpisodeForSubKey > 0,
        selectedSeasonHint = activeSeasonForSubKey,
        currentEpisodeHint = activeEpisodeForSubKey
      )
      val subQuery = info.subtitleQuery.trim()
      if (subQuery.isBlank()) {
        AppDiagnosticsLogger.log("AutoSubWS", "[AUTO_SUB_WS] none query=''")
        return@LaunchedEffect
      }
      val resolvedSub = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
          val results = searchService.searchAllSubtitles(
            query = subQuery,
            languageCode = "ar",
            sourceFilter = com.example.model.SubtitleSourceFilter.ALL,
            explicitSeason = info.seasonNumber,
            explicitEpisode = info.episodeNumber
          )
          val normCleanTitle = info.cleanTitle.lowercase()
            .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
            .trim()
          val titleTokens = normCleanTitle.split(Regex("\\s+")).filter { it.length >= 2 }
          val seTagRegex = Regex("\\bS0*([0-9]{1,2})\\s*E0*([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)
          val xTagRegex = Regex("\\b0*([0-9]{1,2})x0*([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)
          val epOnlyRegex = Regex("\\bE0*([0-9]{1,3})\\b", RegexOption.IGNORE_CASE)

          val firstSub = results.firstOrNull { sub ->
            val hasValidPayload = sub.downloadUrl.startsWith("http", ignoreCase = true) || sub.rawVttDataUri.isNotBlank()
            if (!hasValidPayload) return@firstOrNull false
            if (sub.source.contains("مدمج", ignoreCase = true)) return@firstOrNull true

            val normRelease = sub.releaseName.lowercase()
              .replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ")
              .trim()
            val matchesTitle = titleTokens.isNotEmpty() && titleTokens.all { token -> normRelease.contains(token) }
            if (!matchesTitle) return@firstOrNull false

            if (info.isSeries && info.episodeNumber != null && info.episodeNumber > 0) {
              val targetS = (info.seasonNumber ?: 1).coerceAtLeast(1)
              val targetE = info.episodeNumber
              val sePairs = (seTagRegex.findAll(sub.releaseName) + xTagRegex.findAll(sub.releaseName)).mapNotNull { m ->
                val s = m.groupValues[1].toIntOrNull()
                val e = m.groupValues[2].toIntOrNull()
                if (s != null && e != null) s to e else null
              }.toList()
              val epOnlyMatches = epOnlyRegex.findAll(sub.releaseName).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
              when {
                sePairs.isNotEmpty() -> sePairs.any { (s, e) -> s == targetS && e == targetE }
                epOnlyMatches.isNotEmpty() -> epOnlyMatches.contains(targetE)
                else -> true // No conflicting episode tag present
              }
            } else {
              true
            }
          } ?: return@withContext null
          searchService.resolveAndParseSubtitleItem(context, firstSub)
        } catch (_: Throwable) {
          null
        }
      }
      val currentCheckUrl = activeWatchPageUrl.ifBlank { currentUrl }.trim()
      val currentCheckSeason = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
      val currentCheckEp = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
      val currentCheckKey = "${activePortal.id}|$currentCheckUrl|S${currentCheckSeason}E$currentCheckEp"
      if (resolvedSub != null &&
        (resolvedSub.parsedCues.isNotEmpty() || resolvedSub.localFileUri.isNotBlank()) &&
        currentCheckKey == episodeSubKey &&
        episodeSubKey != manualSubtitleEpisodeKey
      ) {
        activeSubtitleItem = resolvedSub
        AppDiagnosticsLogger.log(
          "AutoSubWS",
          "[AUTO_SUB_WS] loaded='${resolvedSub.releaseName}' cues=${resolvedSub.parsedCues.size} query='${info.subtitleQuery}'"
        )
      } else if (resolvedSub == null || (resolvedSub.parsedCues.isEmpty() && resolvedSub.localFileUri.isBlank())) {
        AppDiagnosticsLogger.log(
          "AutoSubWS",
          "[AUTO_SUB_WS] none query='${info.subtitleQuery}'"
        )
      }
    }
  }

  // Ensure permissive SSL is installed asynchronously off the main thread for streaming CDNs,
  // and refresh remote Cloudflare Worker portal domain config in background (non-blocking, ~5s timeout)
  LaunchedEffect(Unit) {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      SearchAndSubtitlesService.installPermissiveSslForStreaming()
    }
    searchService.fetchRemotePortalConfig(repository)
  }

  // Keep AppDiagnosticsLogger live summary synchronized
  LaunchedEffect(
    isHomeActive,
    activePortal,
    activeWatchPageUrl,
    currentUrl,
    playNativeVideoUrl,
    detectedVideoUrl,
    activeEmbedRefererUrl,
    detectedVideoQualities,
    currentVideoQuality
  ) {
    AppDiagnosticsLogger.activePortalName = activePortal.displayNameArabic
    AppDiagnosticsLogger.activeWatchUrl = if (isHomeActive) "الشاشة الرئيسية" else activeWatchPageUrl.ifBlank { currentUrl }
    AppDiagnosticsLogger.currentWebViewUrl = if (isHomeActive && !isWebViewMounted) "NONE (غير مُحمّل لتوفير الرام)" else currentUrl
    AppDiagnosticsLogger.activePlayerMode = when {
      isHomeActive -> "الشاشة الرئيسية (وضع توفير الرام)"
      playNativeVideoUrl != null -> "Native ExoPlayer (يعمل بنجاح ✅)"
      isWebViewMounted -> "مشغل السيرفر المدمج (WebView)"
      else -> "جاهز (بدون WebView)"
    }
    AppDiagnosticsLogger.extractedStreamUrl = detectedVideoUrl ?: ""
    AppDiagnosticsLogger.streamReferer = activeEmbedRefererUrl.ifBlank { currentUrl }
    AppDiagnosticsLogger.detectedQualitiesSummary =
      if (detectedVideoQualities.isEmpty()) "تلقائي فقط (لم يتم رصد جودات فرعية بعد)"
      else detectedVideoQualities.joinToString(" , ") { it.label }
    if (playNativeVideoUrl == null) {
      AppDiagnosticsLogger.selectedQualityId = currentVideoQuality
    }
  }

  // CRITICAL FOR 1GB RAM TV STICKS (SDK 28): NEVER call WebSettings.getDefaultUserAgent(context)
  // on startup — it synchronously boots the entire Chromium WebView engine (~180MB RAM + 15-60s freeze)!
  val cleanAndroidChromeUa = remember {
    "Mozilla/5.0 (Linux; Android ${Build.VERSION.RELEASE ?: "13"}; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
  }
  var resolvedAndroidWebViewUa by remember { mutableStateOf(cleanAndroidChromeUa) }
  val desktopChromeUa =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

  fun resolveWebViewUserAgent(targetUrl: String, mode: AppDisplayMode, isGeneral: Boolean): String {
    val lower = targetUrl.lowercase()
    val needsNativeAndroidUa = isGeneral ||
      mode == AppDisplayMode.MOBILE ||
      isWebPageMode ||
      lower.contains("bingeapi") ||
      lower.contains("watchseries") ||
      lower.contains("vidfast") ||
      lower.contains("vidlink") ||
      lower.contains("flixer") ||
      lower.contains("2embed") ||
      lower.contains("multiembed") ||
      lower.contains("superembed") ||
      lower.contains("autoembed") ||
      lower.contains("videasy") ||
      lower.contains("vidsrc") ||
      lower.contains("vidrock") ||
      lower.contains("smashystream") ||
      lower.contains("mapple") ||
      lower.contains("scdns") ||
      lower.contains("cloudflare") ||
      lower.contains("google.")
    return if (needsNativeAndroidUa) resolvedAndroidWebViewUa else desktopChromeUa
  }

  fun mergeDetectedQualities(newOptions: List<VideoQualityOption>) {
    if (newOptions.isEmpty()) return
    // Combine and preserve existing higher/lower qualities from Master HLS so single-track reports never wipe them out!
    val combinedVariants = (newOptions + detectedVideoQualities)
      .filter {
        it.id != TvPreferencesRepository.QUALITY_AUTO &&
          it.id != TvPreferencesRepository.QUALITY_LOWEST &&
          !it.isAuto &&
          it.height > 0
      }
      .distinctBy { it.height }
      .sortedByDescending { it.height }

    val bestHeight = combinedVariants.firstOrNull()?.height ?: 0
    val lowestHeight = combinedVariants.lastOrNull()?.height ?: 0
    val lowestLabel = if (lowestHeight > 0) "توفير ${lowestHeight}p" else "توفير الباقة"
    val autoLabel = if (bestHeight > 0) "تلقائي (أعلى ${bestHeight}p)" else "تلقائي"

    val merged = mutableListOf<VideoQualityOption>()
    merged.add(
      VideoQualityOption(
        id = TvPreferencesRepository.QUALITY_LOWEST,
        label = lowestLabel,
        height = 0,
        isAuto = false
      )
    )
    merged.add(VideoQualityOption(id = TvPreferencesRepository.QUALITY_AUTO, label = autoLabel, height = 0, isAuto = true))
    merged.addAll(combinedVariants)
    detectedVideoQualities = merged
    AppDiagnosticsLogger.detectedQualitiesSummary = merged.joinToString { it.label }
  }

  /**
   * Resolves the best direct stream URL for non-adaptive MP4 multi-quality embeds
   * according to the user's saved quality preference (Data Saver LOWEST or target height cap).
   */
  fun selectPreferredDirectStreamUrl(
    primaryUrl: String,
    qualities: List<VideoQualityOption>,
    portal: StreamingPortal = activePortal
  ): String {
    if (primaryUrl.isBlank()) return primaryUrl
    val lower = primaryUrl.lowercase()
    // Adaptive HLS (.m3u8) / DASH (.mpd) manifests are filtered directly by ExoPlayer TrackSelector pre-prepare
    if (lower.contains(".m3u8") || lower.contains(".mpd") || lower.contains(".urlset")) {
      return primaryUrl
    }
    val mp4Variants = qualities.filter {
      it.height > 0 && it.streamUrl.startsWith("http") &&
        (portal != StreamingPortal.AKWAM || it.streamUrl.contains(".mp4", ignoreCase = true))
    }
    if (mp4Variants.isEmpty()) return primaryUrl
    val pref = TvPreferencesRepository.normalizeQualityId(currentVideoQuality)
    return when {
      pref == TvPreferencesRepository.QUALITY_LOWEST -> {
        mp4Variants.minByOrNull { it.height }?.streamUrl ?: primaryUrl
      }
      pref == TvPreferencesRepository.QUALITY_AUTO -> {
        if (portal == StreamingPortal.AKWAM) {
          mp4Variants.firstOrNull { it.height == 720 }?.streamUrl
            ?: mp4Variants.firstOrNull { it.height == 480 }?.streamUrl
            ?: mp4Variants.firstOrNull { it.height == 360 }?.streamUrl
            ?: mp4Variants.firstOrNull { it.height == 1080 }?.streamUrl
            ?: primaryUrl
        } else {
          primaryUrl
        }
      }
      else -> {
        val cap = pref.toIntOrNull() ?: 480
        val exactMatch = mp4Variants.firstOrNull { it.height == cap }
        val notExceeding = exactMatch ?: mp4Variants.filter { it.height <= cap + 45 }.maxByOrNull { it.height }
        (notExceeding ?: mp4Variants.minByOrNull { it.height })?.streamUrl ?: primaryUrl
      }
    }
  }

  /**
   * Idempotent, crash-safe WebView teardown that avoids triggering new renderer IPCs
   * (`loadUrl("about:blank")`, `clearCache(true)`, global `pauseTimers()`) right before `destroy()`.
   */
  fun safelyDestroyWebView(wv: WebView?) {
    if (wv == null) return
    if (!destroyedWebViews.add(wv)) return
    try {
      wv.stopLoading()
      wv.webChromeClient = null
      wv.webViewClient = com.example.tv.SafeTeardownWebViewClient
      wv.removeJavascriptInterface("AndroidTvBridge")
      wv.onPause()
      wv.visibility = View.GONE
      (wv.parent as? ViewGroup)?.removeView(wv)
      wv.removeAllViews()
      wv.post {
        try {
          wv.destroy()
        } catch (_: Throwable) {}
      }
    } catch (_: Throwable) {}
  }

  /**
   * Hard-destroys the extractor WebView and frees its Chromium renderer process
   * once NativeTvExoPlayer takes over or the user exits the watch view.
   */
  fun hardDestroyWebView(reason: String) {
    val wv = webViewRef
    webViewRef = null
    fullscreenContainerRef = null
    webChromeClientRef = null
    pendingWebViewLoad = null
    lastWebViewLoadedKeyRef.set(null)
    isWebViewMounted = false
    if (wv != null) {
      safelyDestroyWebView(wv)
      AppDiagnosticsLogger.log("WebViewDestroy", "Hard-destroyed WebView ($reason)")
      AppDiagnosticsLogger.recordBreadcrumb(context, "WEBVIEW_DESTROYED", reason)
    }
  }

  fun stopBackgroundWebViewVideo() {
    hardDestroyWebView("stopBackgroundWebViewVideo -> freeing Chromium RAM")
  }

  fun toggleVideoFullscreen(enable: Boolean) {
    isFullscreenVideo = enable
    isBarVisible = !enable

    (activity ?: context.findActivity())?.let { act ->
      val window = act.window
      val insetsController = WindowCompat.getInsetsController(window, window.decorView)
      insetsController.systemBarsBehavior =
        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      if (enable) {
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      } else {
        insetsController.show(WindowInsetsCompat.Type.systemBars())
        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
      }
    }

    AppDiagnosticsLogger.log("PLAYER", "تبديل وضع ملء الشاشة للفيديو: fullscreen=$enable")
  }

  // Listen for incoming Cast /play requests after hardDestroyWebView & desktopChromeUa are in scope.
  // Performs ZERO-WAIT immediate start + full native state hydration + smart resume check.
  // Frees any hidden WebView immediately to stay lightweight on 160MB RAM TV boxes (e.g. MiTV-AESP0).
  LaunchedEffect(castManager) {
    com.example.cast.CastPlaybackBridge.incomingPlayRequests.collect { req ->
      castRecoveryJob?.cancel()
      castRecoveryJob = null
      showCastEpisodesSheet = false
      activeSportsPlayback = null
      hardDestroyWebView("Direct Cast playback started — freeing RAM for TV box")

      // Smart Resume on Hand-Off: respect phone timestamp if > 0; otherwise check TV's saved local resume
      val preliminarySession = com.example.cast.CastTvPlaybackSession.fromPlayRequest(req, desktopChromeUa)
      val resolvedStartPosMs = if (req.startPositionMs > 0L) {
        req.startPositionMs
      } else if (!req.isLive && preliminarySession.contentKey.isNotBlank()) {
        val tvResume = repository.getBestResumeHint(preliminarySession.contentKey)
        if (tvResume.positionMs > 10_000L) {
          AppDiagnosticsLogger.log(
            "CastSmartResume",
            "Phone sent startPositionMs=0; resuming from TV saved position=${tvResume.positionMs}ms key=${preliminarySession.contentKey}"
          )
          tvResume.positionMs
        } else {
          0L
        }
      } else {
        0L
      }

      val hydratedSession = com.example.cast.CastTvPlaybackSession.fromPlayRequest(
        req = req,
        defaultUserAgent = desktopChromeUa,
        resolvedStartPositionMs = resolvedStartPosMs
      )

      // Hydrate MainScreen native state so subtitles, Trakt, history, & portal metadata stay aligned
      if (hydratedSession.portalId.isNotBlank()) {
        StreamingPortal.fromIdOrNull(hydratedSession.portalId)?.let { activePortal = it }
      }
      if (hydratedSession.watchPageUrl.isNotBlank()) {
        activeWatchPageUrl = hydratedSession.watchPageUrl
      }
      if (hydratedSession.activeServerName.isNotBlank()) {
        activeServerName = hydratedSession.activeServerName
      }
      if (hydratedSession.refererUrl.isNotBlank()) {
        activeEmbedRefererUrl = hydratedSession.refererUrl
      }
      if (hydratedSession.title.isNotBlank()) {
        pageTitle = hydratedSession.title
      }
      if (hydratedSession.isSeriesSession && (hydratedSession.episodes.isNotEmpty() || hydratedSession.alternativeServers.isNotEmpty())) {
        seriesStructure = seriesStructure.copy(
          isSeries = true,
          seriesTitle = hydratedSession.normalizedShowTitle,
          selectedSeasonNumber = hydratedSession.seasonNumber.coerceAtLeast(1),
          currentEpisodeNumber = hydratedSession.episodeNumber.coerceAtLeast(1),
          episodes = hydratedSession.episodes.map { ep ->
            ScrapedEpisodeItem(
              episodeNumber = ep.number,
              title = ep.title,
              url = ep.url,
              seasonNumber = if (ep.seasonNumber > 0) ep.seasonNumber else hydratedSession.seasonNumber.coerceAtLeast(1)
            )
          }.ifEmpty { seriesStructure.episodes },
          watchServers = hydratedSession.alternativeServers.mapIndexed { idx, srv ->
            ScrapedWatchServer(
              id = "cast_srv_$idx",
              name = srv.name,
              embedUrl = srv.embedUrl,
              isDirectEmbed = srv.isDirectEmbed,
              directStreamUrl = srv.directStreamUrl
            )
          }.ifEmpty { seriesStructure.watchServers }
        )
      }

      // Sync live TV Cast playback metadata to phone remote status endpoint
      com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
        title = hydratedSession.title,
        watchPageUrl = hydratedSession.watchPageUrl,
        portalId = hydratedSession.portalId,
        mediaType = hydratedSession.mediaType,
        seasonNumber = hydratedSession.seasonNumber,
        episodeNumber = hydratedSession.episodeNumber,
        activeServerName = hydratedSession.activeServerName,
        activeServerIndex = hydratedSession.activeServerIndex,
        availableServers = hydratedSession.alternativeServers,
        selectedQuality = hydratedSession.selectedQuality.ifBlank { currentVideoQuality },
        detectedQualities = emptyList(),
        hasNextEpisode = com.example.cast.CastTvPlaybackCoordinator.resolveNextEpisode(hydratedSession) != null,
        nextEpisodeTitle = hydratedSession.nextEpisodeTitle,
        isWatched = false,
        subtitleLabel = activeSubtitleItem?.languageName.orEmpty()
      )

      // Always enter fullscreen by default on TV Cast handover
      if (!isFullscreenVideo) {
        toggleVideoFullscreen(true)
      }
      detectedVideoQualities = emptyList()

      // True Link-Handover: if watchPageUrl is present and mediaUrl is empty OR portal is IP-bound,
      // scrape servers & episodes directly on the TV's own IP on Attempt 0 (zero 20s HTTP 403 failover loop!).
      val needsTvAttemptZeroResolve = hydratedSession.watchPageUrl.startsWith("http", ignoreCase = true) &&
        (hydratedSession.mediaUrl.isBlank() || com.example.cast.CastTvPlaybackCoordinator.isIpOrRefererBoundCastPortal(hydratedSession))
      if (needsTvAttemptZeroResolve) {
        activeCastSession = hydratedSession.copy(
          mediaUrl = "",
          isRecovering = true,
          recoveryStatusMessage = "جارٍ تجهيز البث على الشاشة..."
        )
        com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
          isRecovering = true,
          recoveryStatusMessage = "جارٍ تجهيز البث على الشاشة..."
        )
        AppDiagnosticsLogger.clearPlayerError()
        AppDiagnosticsLogger.log(
          "CastResolve",
          "Attempt-0 TV-side link handover resolve started | portal=${hydratedSession.portalId} title=${hydratedSession.title} url=${hydratedSession.watchPageUrl}"
        )
        castRecoveryJob = scope.launch {
          val tvResolved = com.example.cast.CastTvPlaybackCoordinator.resolveInitialWatchLinkOnTv(
            session = hydratedSession,
            searchService = searchService,
            resumePosMs = resolvedStartPosMs
          )
          when (tvResolved) {
            is com.example.cast.CastRecoveryOutcome.Recovered -> {
              val ready = tvResolved.updatedSession
              activeCastSession = ready
              activeWatchPageUrl = ready.watchPageUrl
              activeEmbedRefererUrl = ready.refererUrl
              activeServerName = ready.activeServerName
              pageTitle = ready.title
              if (ready.alternativeServers.isNotEmpty() || ready.episodes.isNotEmpty()) {
                seriesStructure = seriesStructure.copy(
                  isSeries = ready.isSeriesSession,
                  seriesTitle = ready.normalizedShowTitle,
                  selectedSeasonNumber = if (ready.isSeriesSession) ready.seasonNumber.coerceAtLeast(1) else 0,
                  currentEpisodeNumber = if (ready.isSeriesSession) ready.episodeNumber.coerceAtLeast(0) else 0,
                  episodes = ready.episodes.map { ep ->
                    ScrapedEpisodeItem(
                      episodeNumber = ep.number,
                      title = ep.title,
                      url = ep.url,
                      seasonNumber = if (ep.seasonNumber > 0) ep.seasonNumber else ready.seasonNumber.coerceAtLeast(1)
                    )
                  }.ifEmpty { seriesStructure.episodes },
                  watchServers = ready.alternativeServers.mapIndexed { idx, srv ->
                    ScrapedWatchServer(
                      id = "cast_srv_$idx",
                      name = srv.name,
                      embedUrl = srv.embedUrl,
                      isDirectEmbed = srv.isDirectEmbed,
                      directStreamUrl = srv.directStreamUrl
                    )
                  }.ifEmpty { seriesStructure.watchServers }
                )
              }
              com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
                title = ready.title,
                watchPageUrl = ready.watchPageUrl,
                portalId = ready.portalId,
                mediaType = ready.mediaType,
                seasonNumber = ready.seasonNumber,
                episodeNumber = ready.episodeNumber,
                activeServerName = ready.activeServerName,
                activeServerIndex = ready.activeServerIndex,
                availableServers = ready.alternativeServers,
                hasNextEpisode = com.example.cast.CastTvPlaybackCoordinator.resolveNextEpisode(ready) != null,
                nextEpisodeTitle = ready.nextEpisodeTitle,
                isRecovering = false,
                recoveryStatusMessage = ""
              )
              SafeToast.show(context, tvResolved.toastMessage)
            }
            is com.example.cast.CastRecoveryOutcome.Exhausted -> {
              if (hydratedSession.mediaUrl.startsWith("http", ignoreCase = true)) {
                activeCastSession = hydratedSession.copy(
                  isRecovering = false,
                  recoveryStatusMessage = ""
                )
              } else {
                activeCastSession = tvResolved.updatedSession
              }
              com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
                isRecovering = false,
                recoveryStatusMessage = tvResolved.updatedSession.recoveryStatusMessage
              )
              SafeToast.show(context, tvResolved.message, isLong = true)
            }
          }
        }
      } else {
        activeCastSession = hydratedSession
        AppDiagnosticsLogger.clearPlayerError()
        SafeToast.show(context, "جاري تشغيل: ${hydratedSession.title.ifBlank { "البث المُرسَل" }}")
      }
    }
  }

  // Keep phone remote status metadata synced whenever activeCastSession updates on the TV
  LaunchedEffect(
    activeCastSession?.activeServerName,
    activeCastSession?.activeServerIndex,
    activeCastSession?.alternativeServers,
    activeCastSession?.detectedQualities,
    activeCastSession?.selectedQuality,
    activeCastSession?.isRecovering,
    activeCastSession?.recoveryStatusMessage,
    activeCastSession?.episodes,
    activeSubtitleItem?.languageName
  ) {
    val cur = activeCastSession ?: return@LaunchedEffect
    val nextEp = com.example.cast.CastTvPlaybackCoordinator.resolveNextEpisode(cur)
    com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
      title = cur.title,
      watchPageUrl = cur.watchPageUrl,
      portalId = cur.portalId,
      mediaType = cur.mediaType,
      seasonNumber = cur.seasonNumber,
      episodeNumber = cur.episodeNumber,
      activeServerName = cur.activeServerName,
      activeServerIndex = cur.activeServerIndex,
      availableServers = cur.alternativeServers,
      selectedQuality = cur.selectedQuality.ifBlank { currentVideoQuality },
      detectedQualities = cur.detectedQualities,
      hasNextEpisode = nextEp != null,
      nextEpisodeTitle = nextEp?.title.orEmpty(),
      subtitleLabel = activeSubtitleItem?.languageName.orEmpty(),
      isRecovering = cur.isRecovering,
      recoveryStatusMessage = cur.recoveryStatusMessage
    )
  }

  // Mirror live TV Cast playback progress into the PHONE's local Continue Watching (كمل مشاهدة)
  LaunchedEffect(
    connectedCastDevice?.endpointKey,
    remoteCastStatus.watchPageUrl,
    remoteCastStatus.positionMs / 10_000L,
    remoteCastStatus.isPlaying
  ) {
    if (activeCastSession != null || connectedCastDevice == null) return@LaunchedEffect
    val st = remoteCastStatus
    if (st.positionMs > 15_000L && st.watchPageUrl.startsWith("http", ignoreCase = true) && st.title.isNotBlank()) {
      val portal = StreamingPortal.fromIdOrNull(st.portalId) ?: StreamingPortal.fromUrl(st.watchPageUrl)
      val isSeries = !TvPreferencesRepository.isLegacyOrObviousMovie(st.title, st.watchPageUrl) &&
        (st.mediaType.equals("tv", ignoreCase = true) || st.episodeNumber > 0)
      val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(st.title).ifBlank { st.title }
      val contentKey = TvPreferencesRepository.buildNormalizedContentKey(
        rawTitle = cleanShow,
        seasonNumber = if (isSeries) st.seasonNumber.coerceAtLeast(1) else null,
        episodeNumber = if (isSeries && st.episodeNumber > 0) st.episodeNumber else null,
        isSeries = isSeries
      )
      if (contentKey.isNotBlank()) {
        repository.savePlaybackProgress(
          contentKey = contentKey,
          displayTitle = st.title,
          positionMs = st.positionMs,
          durationMs = st.durationMs
        )
      }
      repository.updateHistoryPlaybackMemory(
        watchUrl = st.watchPageUrl,
        portal = portal,
        title = cleanShow,
        seasonNumber = if (isSeries) st.seasonNumber.coerceAtLeast(1) else 0,
        episodeNumber = if (isSeries) st.episodeNumber else 0,
        isSeries = isSeries,
        serverName = st.activeServerName,
        serverIndex = st.activeServerIndex,
        positionMs = st.positionMs,
        durationMs = st.durationMs
      )
    }
  }

  // Silent background TV-side episode list hydration (NO WebView) after playback stabilizes
  // when /play only carried the current episode or minimal metadata for a series.
  LaunchedEffect(activeCastSession?.recoveryEpisodeKey) {
    val cur = activeCastSession ?: return@LaunchedEffect
    if (!cur.isSeriesSession ||
      cur.hasHydratedEpisodesInBackground ||
      cur.episodes.size > 1 ||
      !cur.watchPageUrl.startsWith("http", ignoreCase = true)
    ) {
      return@LaunchedEffect
    }
    kotlinx.coroutines.delay(2_500L)
    if (activeCastSession?.recoveryEpisodeKey != cur.recoveryEpisodeKey) return@LaunchedEffect
    val hydrated = com.example.cast.CastTvPlaybackCoordinator.hydrateEpisodesSilently(cur, searchService)
    if (activeCastSession?.recoveryEpisodeKey == cur.recoveryEpisodeKey) {
      activeCastSession = hydrated
    }
  }

  fun advanceCastSessionToEpisode(
    targetEp: com.example.cast.CastEpisodeSummary,
    markCurrentWatched: Boolean,
    resumePosMs: Long = 0L
  ) {
    val curSession = activeCastSession ?: return
    if (castRecoveryJob?.isActive == true) return
    val nextSeason = if (targetEp.seasonNumber > 0) targetEp.seasonNumber else curSession.seasonNumber.coerceAtLeast(1)
    val nextDisplayTitle = com.example.cast.CastTvPlaybackCoordinator.buildEpisodeDisplayTitle(
      seriesTitle = curSession.normalizedShowTitle,
      seasonNumber = nextSeason,
      episodeNumber = targetEp.number,
      fallback = targetEp.title
    )

    if (markCurrentWatched && curSession.isSeriesSession && curSession.episodeNumber > 0 && curSession.normalizedShowTitle.isNotBlank()) {
      syncPlayerEpisodeWithTrakt(
        showTitle = curSession.normalizedShowTitle,
        seasonNumber = curSession.seasonNumber.coerceAtLeast(1),
        episodeNumber = curSession.episodeNumber,
        markWatched = true,
        useScrobbleStop = true,
        showToast = false,
        extraAliases = listOf(curSession.seriesTitle, curSession.title)
      )
    }

    // Synchronously reset ALL playback/resume/recovery positions BEFORE resolving the new episode
    // so the new episode ALWAYS starts strictly at 0ms (never inheriting the previous episode's position!).
    val safeStartPos = resumePosMs.coerceAtLeast(0L)
    recoveryResumePosMs = safeStartPos
    recoveryCapturedSeekPosMs = safeStartPos
    pendingWebResumeSeekMs = safeStartPos
    com.example.cast.CastPlaybackBridge.clearLocalPlayback()

    SafeToast.show(context, "جارٍ تشغيل الحلقة التالية: $nextDisplayTitle")
    activeCastSession = curSession.copy(
      startPositionMs = safeStartPos,
      recoveryResumePositionMs = 0L,
      isRecovering = true,
      recoveryStatusMessage = "جارٍ تشغيل الحلقة التالية: $nextDisplayTitle"
    )
    castRecoveryJob = scope.launch {
      try {
        when (
          val outcome = com.example.cast.CastTvPlaybackCoordinator.resolveEpisodeStreamOnTv(
            session = curSession,
            targetEp = targetEp,
            searchService = searchService,
            startPositionMs = safeStartPos
          )
        ) {
          is com.example.cast.CastRecoveryOutcome.Recovered -> {
            activeCastSession = outcome.updatedSession.copy(
              startPositionMs = safeStartPos,
              recoveryResumePositionMs = 0L
            )
            activeWatchPageUrl = outcome.updatedSession.watchPageUrl
            activeServerName = outcome.updatedSession.activeServerName
            activeEmbedRefererUrl = outcome.updatedSession.refererUrl
            pageTitle = outcome.updatedSession.title
            SafeToast.show(context, outcome.toastMessage)
          }
          is com.example.cast.CastRecoveryOutcome.Exhausted -> {
            activeCastSession = outcome.updatedSession
            SafeToast.show(context, outcome.message, isLong = true)
          }
        }
      } finally {
        castRecoveryJob = null
      }
    }
  }

  fun switchCastSessionServer(targetSrv: com.example.cast.CastAlternativeServer, targetIdx: Int) {
    val curSession = activeCastSession ?: return
    if (castRecoveryJob?.isActive == true) return
    val currentPos = com.example.cast.CastPlaybackBridge.localPlaybackFlow.value.positionMs
    activeCastSession = curSession.copy(
      isRecovering = true,
      recoveryStatusMessage = "جارٍ التبديل إلى سيرفر: ${targetSrv.name}"
    )
    castRecoveryJob = scope.launch {
      try {
        when (
          val outcome = com.example.cast.CastTvPlaybackCoordinator.switchToServerOnTv(
            session = curSession,
            targetServer = targetSrv,
            targetIndex = targetIdx,
            searchService = searchService,
            resumePosMs = currentPos
          )
        ) {
          is com.example.cast.CastRecoveryOutcome.Recovered -> {
            activeCastSession = outcome.updatedSession
            activeServerName = outcome.updatedSession.activeServerName
            activeEmbedRefererUrl = outcome.updatedSession.refererUrl
            SafeToast.show(context, outcome.toastMessage)
          }
          is com.example.cast.CastRecoveryOutcome.Exhausted -> {
            activeCastSession = outcome.updatedSession
            SafeToast.show(context, outcome.message)
          }
        }
      } finally {
        castRecoveryJob = null
      }
    }
  }

  // Handle TV server-switch remote command (/control action=select_server) from paired phone
  LaunchedEffect(Unit) {
    com.example.cast.CastPlaybackBridge.incomingControlCommands.collect { cmd ->
      if (cmd.action == com.example.cast.CastControlAction.SELECT_SERVER) {
        val curCast = activeCastSession ?: return@collect
        val alts = curCast.alternativeServers
        val targetIdx = cmd.value.toIntOrNull()
          ?: alts.indexOfFirst { it.name.equals(cmd.value, ignoreCase = true) }
        val targetSrv = alts.getOrNull(targetIdx) ?: return@collect
        switchCastSessionServer(targetSrv, targetIdx)
      }
    }
  }

  /**
   * Synchronously clears all player/stream/Cast/diagnostics state on exit to Home so
   * Diagnostics and focus state never leak zombie player values after ExoPlayer release.
   */
  fun resetPlayerStateOnExit(clearWebView: Boolean = true) {
    castRecoveryJob?.cancel()
    castRecoveryJob = null
    showCastEpisodesSheet = false
    if (isFullscreenVideo) {
      toggleVideoFullscreen(false)
    }
    activeCastSession = null
    playNativeVideoUrl = null
    detectedVideoUrl = null
    detectedVideoHeaders = emptyMap()
    detectedVideoQualities = emptyList()
    activeWatchPageUrl = ""
    activeEmbedRefererUrl = ""
    activeServerName = ""
    com.example.cast.CastPlaybackBridge.clearLocalPlayback()
    AppDiagnosticsLogger.activePlayerMode = "الشاشة الرئيسية (وضع توفير الرام)"
    AppDiagnosticsLogger.extractedStreamUrl = ""
    AppDiagnosticsLogger.activeWatchUrl = "الشاشة الرئيسية"
    AppDiagnosticsLogger.activeServerName = ""
    AppDiagnosticsLogger.detectedQualitiesSummary = "لم يتم التقاط جودات بعد"
    if (clearWebView) {
      hardDestroyWebView("Player exited cleanly — reset zombie state")
    }
    isHomeActive = true
  }

  // Ensure FLAG_KEEP_SCREEN_ON stays active on the TV window throughout independent Cast playback.
  DisposableEffect(activity, activeCastSession != null) {
    val win = activity?.window
    val isCastingOnTv = activeCastSession != null
    if (isCastingOnTv) {
      try { win?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } catch (_: Throwable) {}
    }
    onDispose {
      // MainActivity keeps FLAG_KEEP_SCREEN_ON for video; no destructive teardown here
    }
  }

  fun triggerCastTvSelfHealingRecovery(
    httpStatusCode: Int,
    reason: String,
    failedUrl: String,
    failurePosMs: Long
  ) {
    val curSession = activeCastSession ?: return
    if (castRecoveryJob?.isActive == true) return
    activeCastSession = curSession.copy(
      isRecovering = true,
      recoveryStatusMessage = "جاري تحديث رابط البث تلقائياً على الشاشة..."
    )
    castRecoveryJob = scope.launch {
      try {
        when (
          val outcome = com.example.cast.CastTvPlaybackCoordinator.recoverOnTv(
            session = curSession,
            searchService = searchService,
            httpStatusCode = httpStatusCode,
            reason = reason,
            failedUrl = failedUrl,
            failurePosMs = failurePosMs
          )
        ) {
          is com.example.cast.CastRecoveryOutcome.Recovered -> {
            if (activeCastSession?.recoveryEpisodeKey == curSession.recoveryEpisodeKey) {
              activeCastSession = outcome.updatedSession
              SafeToast.show(context, outcome.toastMessage)
            }
          }
          is com.example.cast.CastRecoveryOutcome.Exhausted -> {
            if (activeCastSession?.recoveryEpisodeKey == curSession.recoveryEpisodeKey) {
              activeCastSession = outcome.updatedSession
              SafeToast.show(context, outcome.message)
            }
          }
        }
      } finally {
        castRecoveryJob = null
      }
    }
  }

  fun dismissPrePlayQualitySheet(returnToHome: Boolean = true) {
    prePlayManifestProbeJob?.cancel()
    prePlayManifestProbeJob = null
    prePlayQualitySheet = null
    if (returnToHome) {
      isHomeActive = true
    }
  }

  fun openPrePlayQualitySheet(
    title: String,
    portal: StreamingPortal,
    serverName: String,
    streamUrl: String,
    refererUrl: String,
    originUrl: String = "",
    watchPageUrl: String,
    showKey: String,
    initialQualities: List<VideoQualityOption>,
    initialSelectedQualityId: String
  ) {
    prePlayManifestProbeJob?.cancel()
    prePlayManifestProbeJob = null
    hardDestroyWebView("Opening pre-play quality picker for direct stream")

    val combinedInitial = (initialQualities + detectedVideoQualities)
      .filter {
        it.height > 0 &&
          it.id != TvPreferencesRepository.QUALITY_AUTO &&
          it.id != TvPreferencesRepository.QUALITY_LOWEST &&
          !it.isAuto
      }
      .distinctBy { it.height }
      .sortedByDescending { it.height }
    if (combinedInitial.isNotEmpty()) {
      mergeDetectedQualities(combinedInitial)
    }

    val normalizedSelected = TvPreferencesRepository.normalizeQualityId(
      initialSelectedQualityId.ifBlank { currentVideoQuality }
    )
    val isHlsManifest = streamUrl.lowercase().substringBefore('?').substringBefore('#').endsWith(".m3u8") ||
      streamUrl.contains(".m3u8", ignoreCase = true)

    prePlayQualitySheet = PrePlayQualitySheetState(
      title = title.ifBlank { portal.displayNameArabic },
      portal = portal,
      serverName = serverName,
      streamUrl = streamUrl,
      refererUrl = refererUrl,
      originUrl = originUrl,
      watchPageUrl = watchPageUrl,
      showKey = showKey,
      selectedQualityId = normalizedSelected,
      availableQualities = combinedInitial,
      isProbingQualities = isHlsManifest
    )

    if (isHlsManifest) {
      val probeStreamUrl = streamUrl
      prePlayManifestProbeJob = scope.launch {
        val probed = runCatching {
          searchService.parseHlsQualitiesFromManifest(
            m3u8Url = probeStreamUrl,
            refererUrl = refererUrl,
            userAgentOverride = desktopChromeUa
          )
        }.getOrDefault(emptyList())
        val currentSheet = prePlayQualitySheet
        if (currentSheet != null && currentSheet.streamUrl == probeStreamUrl) {
          val mergedReal = (probed + currentSheet.availableQualities)
            .filter {
              it.height > 0 &&
                it.id != TvPreferencesRepository.QUALITY_AUTO &&
                it.id != TvPreferencesRepository.QUALITY_LOWEST &&
                !it.isAuto
            }
            .distinctBy { it.height }
            .sortedByDescending { it.height }
          if (mergedReal.isNotEmpty()) {
            mergeDetectedQualities(mergedReal)
          }
          prePlayQualitySheet = currentSheet.copy(
            availableQualities = mergedReal,
            isProbingQualities = false
          )
        }
      }
    }
  }

  fun launchPlaybackFromPrePlaySheet(sheet: PrePlayQualitySheetState) {
    prePlayManifestProbeJob?.cancel()
    prePlayManifestProbeJob = null
    prePlayQualitySheet = null

    val normalizedId = TvPreferencesRepository.normalizeQualityId(sheet.selectedQualityId)
    repository.setPreferredQuality(normalizedId)
    AppDiagnosticsLogger.selectedQualityId = normalizedId
    if (sheet.showKey.isNotBlank()) {
      repository.saveShowPlaybackOverride(
        showTitle = sheet.showKey,
        qualityId = normalizedId,
        portalId = sheet.portal.id
      )
    }

    val isAdaptiveManifest = sheet.streamUrl.contains(".m3u8", ignoreCase = true) ||
      sheet.streamUrl.contains(".mpd", ignoreCase = true) ||
      sheet.streamUrl.contains(".urlset", ignoreCase = true)

    val numericVariants = sheet.availableQualities.filter { it.height > 0 && it.streamUrl.startsWith("http") }
    val finalStreamUrl = if (isAdaptiveManifest || numericVariants.isEmpty()) {
      sheet.streamUrl
    } else {
      when (normalizedId) {
        TvPreferencesRepository.QUALITY_LOWEST -> {
          numericVariants.minByOrNull { it.height }?.streamUrl ?: sheet.streamUrl
        }
        TvPreferencesRepository.QUALITY_AUTO -> {
          if (sheet.portal == StreamingPortal.AKWAM) {
            numericVariants.firstOrNull { it.height == 720 }?.streamUrl
              ?: numericVariants.firstOrNull { it.height == 480 }?.streamUrl
              ?: numericVariants.firstOrNull { it.height == 360 }?.streamUrl
              ?: numericVariants.firstOrNull { it.height == 1080 }?.streamUrl
              ?: sheet.streamUrl
          } else {
            numericVariants.maxByOrNull { it.height }?.streamUrl ?: sheet.streamUrl
          }
        }
        else -> {
          val targetH = normalizedId.toIntOrNull()
          if (targetH != null) {
            (numericVariants.firstOrNull { it.height == targetH }
              ?: numericVariants.filter { it.height <= targetH + 45 }.maxByOrNull { it.height }
              ?: numericVariants.minByOrNull { it.height })?.streamUrl ?: sheet.streamUrl
          } else {
            sheet.streamUrl
          }
        }
      }
    }

    if (sheet.availableQualities.isNotEmpty()) {
      mergeDetectedQualities(sheet.availableQualities)
    }
    activeEmbedRefererUrl = sheet.refererUrl
    detectedVideoUrl = finalStreamUrl
    detectedVideoHeaders = buildSourceBoundHeaders(
      refererUrl = sheet.refererUrl,
      userAgent = desktopChromeUa,
      explicitOrigin = sheet.originUrl
    )
    val watchUrlForMem = sheet.watchPageUrl.ifBlank { activeWatchPageUrl.ifBlank { currentUrl } }
    if (watchUrlForMem.startsWith("http", ignoreCase = true)) {
      val srvIdx = seriesStructure.watchServers.indexOfFirst {
        it.name == sheet.serverName || it.embedUrl == sheet.refererUrl
      }
      repository.updateHistoryPlaybackMemory(
        watchUrl = watchUrlForMem,
        portal = sheet.portal,
        title = sheet.title,
        seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
        episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
        isSeries = seriesStructure.isSeries,
        serverName = sheet.serverName,
        serverIndex = srvIdx,
        serverEmbedUrl = sheet.refererUrl.ifBlank { finalStreamUrl },
        qualityId = normalizedId,
        positionMs = pendingWebResumeSeekMs
      )
    }
    webViewStatusBannerMessage = null
    hardDestroyWebView("Pre-play quality sheet confirmed playback")
    playNativeVideoUrl = finalStreamUrl
  }

  // Ensure zero background WebView/portal execution whenever returning to Home or starting Native ExoPlayer
  LaunchedEffect(isHomeActive) {
    if (isHomeActive) {
      activeServerSelectionJob?.cancel()
      activeServerSelectionJob = null
      resetEpisodeRecoveryState(clearFailedSets = true)
      prePlayManifestProbeJob?.cancel()
      prePlayManifestProbeJob = null
      prePlayQualitySheet = null
      activeEpisodeScrapeRequest = null
      inFlightScrapeKeyRef.set(null)
      lastResolvedScrapeKeyRef.set(null)
      showWebVolumePopover = false
      showWebGearSettingsSheet = false
      isWebPageMode = false
      webPlayableVideoDetected = false
      showEmbedNoVideoBar = false
      pendingWebResumeSeekMs = 0L
      detectedVideoUrl = null
      detectedVideoHeaders = emptyMap()
      detectedVideoQualities = emptyList()
      AppDiagnosticsLogger.extractedStreamUrl = ""
      playNativeVideoUrl = null
      hardDestroyWebView("Returned to Home dashboard")
    }
  }

  LaunchedEffect(playNativeVideoUrl) {
    if (!playNativeVideoUrl.isNullOrBlank() && !isGeneralBrowserSession) {
      hardDestroyWebView("NativeTvExoPlayer handoff")
    }
  }

  fun performWebViewMemoryRelief(reason: String, triggerMseTrim: Boolean = true) {
    try {
      webViewRef?.clearCache(false)
    } catch (_: Throwable) {}
    scope.launch(kotlinx.coroutines.Dispatchers.Default) {
      try {
        coil.Coil.imageLoader(context).memoryCache?.clear()
      } catch (_: Throwable) {}
    }
    AppDiagnosticsLogger.trimInMemoryLogs(30)
    if (triggerMseTrim && !isHomeActive && playNativeVideoUrl == null) {
      try {
        webViewRef?.evaluateJavascript(
          "if(window.__asserTrimMseBuffers)window.__asserTrimMseBuffers();",
          null
        )
      } catch (_: Throwable) {}
    }
    AppDiagnosticsLogger.log("LowRamGuard", reason)
  }

  // React to OS onLowMemory() / onTrimMemory() / Activity onStop() safely without crash loops
  LaunchedEffect(Unit) {
    com.example.AppRuntimeMemoryGuard.memoryTrimEvents.collect { trimLevel ->
      try {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
          try {
            coil.Coil.imageLoader(context).memoryCache?.clear()
          } catch (_: Throwable) {}
        }
        AppDiagnosticsLogger.trimInMemoryLogs(30)

        if (isHomeActive || trimLevel >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
          activeServerSelectionJob?.cancel()
          activeServerSelectionJob = null
          if (isHomeActive) {
            activeEpisodeScrapeRequest = null
            inFlightScrapeKeyRef.set(null)
          }
        }
        if (isHomeActive || playNativeVideoUrl != null) {
          hardDestroyWebView("OS memory trim (level=$trimLevel)")
        } else if (isWebViewMounted) {
          performWebViewMemoryRelief("OS memory trim during WebView playback (level=$trimLevel)")
        }
      } catch (_: Throwable) {}
    }
  }

  // Periodic 5-minute memory relief during active WebView playback (clear WebView disk cache keeping cookies, Coil cache, log buffer, and MSE buffer)
  LaunchedEffect(isWebViewMounted, isHomeActive, playNativeVideoUrl) {
    while (isWebViewMounted && !isHomeActive && playNativeVideoUrl == null) {
      kotlinx.coroutines.delay(5 * 60_000L)
      if (isWebViewMounted && !isHomeActive && playNativeVideoUrl == null) {
        performWebViewMemoryRelief("Periodic 5-minute WebView memory relief")
      }
    }
  }

  // Silent 10-minute non-video RAM cleanup during active video playback
  LaunchedEffect(isHomeActive, playNativeVideoUrl, isWebViewMounted) {
    while (!isHomeActive && (!playNativeVideoUrl.isNullOrBlank() || isWebViewMounted)) {
      kotlinx.coroutines.delay(10 * 60_000L)
      if (!isHomeActive && (!playNativeVideoUrl.isNullOrBlank() || isWebViewMounted)) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
          try {
            coil.Coil.imageLoader(context).memoryCache?.clear()
          } catch (_: Throwable) {}
        }
        AppDiagnosticsLogger.trimInMemoryLogs(30)
        AppDiagnosticsLogger.log("LowRamGuard", "[PERIODIC_RAM_TRIM] 10m")
      }
    }
  }

  fun applyVideoQualityInPlayer(qualityId: String, qualityLabel: String, directVariantUrl: String = "") {
    val normalizedId = TvPreferencesRepository.normalizeQualityId(qualityId)
    repository.setPreferredQuality(normalizedId)
    val showKeyForQuality = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
      standardizedMediaInfo.cleanTitle.ifBlank { seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } } }
    ).ifBlank { seriesStructure.seriesTitle.ifBlank { pageTitle } }
    if (showKeyForQuality.isNotBlank()) {
      repository.saveShowPlaybackOverride(
        showTitle = showKeyForQuality,
        qualityId = normalizedId,
        portalId = activePortal.id
      )
    }
    val watchUrlForMemory = activeWatchPageUrl.ifBlank { currentUrl }
    if (!isGeneralBrowserSession && watchUrlForMemory.startsWith("http", ignoreCase = true)) {
      val activeSrvIdx = seriesStructure.watchServers.indexOfFirst {
        it.name == activeServerName || it.embedUrl == activeEmbedRefererUrl
      }
      repository.updateHistoryPlaybackMemory(
        watchUrl = watchUrlForMemory,
        portal = activePortal,
        title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
        seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
        episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
        isSeries = seriesStructure.isSeries,
        serverName = activeServerName,
        serverIndex = activeSrvIdx,
        serverEmbedUrl = activeEmbedRefererUrl,
        qualityId = normalizedId
      )
    }
    AppDiagnosticsLogger.selectedQualityId = normalizedId
    AppDiagnosticsLogger.log("QUALITY", "اختيار الجودة (محفوظة): $qualityLabel (id=$normalizedId) | url=$directVariantUrl")

    val currentActiveStream = playNativeVideoUrl ?: ""
    val isCurrentMasterHls = currentActiveStream.contains("master.m3u8", ignoreCase = true) ||
        currentActiveStream.contains(".urlset", ignoreCase = true) ||
        currentActiveStream.contains(".mpd", ignoreCase = true)

    // Switch URL only if it's a direct MP4 variant OR if we are not currently on a multi-variant adaptive manifest
    val numericVariants = detectedVideoQualities.filter { it.height > 0 && it.streamUrl.startsWith("http") }
    val resolvedDirectUrl = when {
      directVariantUrl.startsWith("http") -> directVariantUrl
      normalizedId == TvPreferencesRepository.QUALITY_LOWEST && !isCurrentMasterHls -> {
        numericVariants.minByOrNull { it.height }?.streamUrl ?: ""
      }
      normalizedId == TvPreferencesRepository.QUALITY_AUTO && !isCurrentMasterHls && activePortal == StreamingPortal.AKWAM -> {
        numericVariants.firstOrNull { it.height == 720 }?.streamUrl
          ?: numericVariants.firstOrNull { it.height == 480 }?.streamUrl
          ?: numericVariants.firstOrNull()?.streamUrl ?: ""
      }
      !isCurrentMasterHls -> {
        val targetH = normalizedId.toIntOrNull()
        if (targetH != null) {
          (numericVariants.firstOrNull { it.height == targetH }
            ?: numericVariants.filter { it.height <= targetH + 45 }.maxByOrNull { it.height }
            ?: numericVariants.minByOrNull { it.height })?.streamUrl ?: ""
        } else ""
      }
      else -> ""
    }
    if (resolvedDirectUrl.startsWith("http") && playNativeVideoUrl != null) {
      val isAkwamTabLink = activePortal == StreamingPortal.AKWAM &&
        !resolvedDirectUrl.contains(".mp4", ignoreCase = true) &&
        (resolvedDirectUrl.contains("/link/") || resolvedDirectUrl.contains("/watch/"))
      if (isAkwamTabLink) {
        scope.launch {
          val akwamRef = "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
          val resolution = searchService.extractDirectStreamFromServer(
            embedUrl = resolvedDirectUrl,
            refererUrl = akwamRef
          )
          if (resolution.primaryStreamUrl.isNotBlank()) {
            if (resolution.detectedQualities.isNotEmpty()) {
              mergeDetectedQualities(resolution.detectedQualities)
            }
            val effectiveRef = resolution.refererUrl.ifBlank { akwamRef }
            detectedVideoUrl = resolution.primaryStreamUrl
            detectedVideoHeaders = buildSourceBoundHeaders(
              refererUrl = effectiveRef,
              userAgent = desktopChromeUa,
              explicitOrigin = resolution.originUrl
            )
            playNativeVideoUrl = resolution.primaryStreamUrl
          }
        }
      } else if ((resolvedDirectUrl.contains(".mp4", ignoreCase = true) || !isCurrentMasterHls) &&
          resolvedDirectUrl != playNativeVideoUrl
      ) {
        detectedVideoUrl = resolvedDirectUrl
        playNativeVideoUrl = resolvedDirectUrl
      }
    }

    val js = """
      (function() {
        var qId = '$normalizedId';
        window.__asserTargetQuality = qId;
        function applyInWindow(win) {
          var matched = false;
          try {
            if (typeof win.jwplayer === 'function' && win.jwplayer().setCurrentQuality) {
              var levels = win.jwplayer().getQualityLevels() || [];
              if (qId === 'auto') {
                win.jwplayer().setCurrentQuality(0);
                matched = true;
              } else if (qId === 'lowest') {
                var lowestIdx = -1, lowestH = 99999;
                for (var li = 0; li < levels.length; li++) {
                  var lh = parseInt(levels[li].height || 0, 10);
                  if (lh > 0 && lh < lowestH) { lowestH = lh; lowestIdx = li; }
                }
                if (lowestIdx >= 0) {
                  win.jwplayer().setCurrentQuality(lowestIdx);
                  matched = true;
                }
              } else {
                for (var i = 0; i < levels.length; i++) {
                  var lbl = (levels[i].label || '').toLowerCase();
                  var h = levels[i].height ? levels[i].height.toString() : '';
                  if (lbl.indexOf(qId) !== -1 || h === qId) {
                    win.jwplayer().setCurrentQuality(i);
                    matched = true;
                    break;
                  }
                }
              }
            }
          } catch(e) {}
          try {
            if (win.hls && win.hls.levels) {
              if (qId === 'auto') {
                win.hls.currentLevel = -1;
                matched = true;
              } else if (qId === 'lowest') {
                var minIdx = -1, minH = 99999;
                for (var lk = 0; lk < win.hls.levels.length; lk++) {
                  var kh = win.hls.levels[lk].height || 0;
                  if (kh > 0 && kh < minH) { minH = kh; minIdx = lk; }
                }
                if (minIdx >= 0) {
                  win.hls.currentLevel = minIdx;
                  matched = true;
                }
              } else {
                for (var k = 0; k < win.hls.levels.length; k++) {
                  if (win.hls.levels[k].height && win.hls.levels[k].height.toString() === qId) {
                    win.hls.currentLevel = k;
                    matched = true;
                    break;
                  }
                }
              }
            }
          } catch(e) {}
          try {
            var doc = win.document;
            var items = doc.querySelectorAll('.jw-settings-item, .vjs-menu-item, .art-setting-item, [data-quality], li[data-embed], .servers li, .watch--servers--list li');
            for (var j = 0; j < items.length; j++) {
              var text = (items[j].innerText || items[j].textContent || items[j].getAttribute('data-quality') || '').toLowerCase();
              if (qId === 'auto' && (text.indexOf('auto') !== -1 || text.indexOf('تلقائي') !== -1)) {
                items[j].click();
                matched = true;
                break;
              } else if (qId !== 'auto' && text.indexOf(qId) !== -1) {
                items[j].click();
                matched = true;
                break;
              }
            }
          } catch(e) {}
          return matched;
        }
        applyInWindow(window);
        try {
          var frames = document.querySelectorAll('iframe');
          for (var f = 0; f < frames.length; f++) {
            try {
              if (frames[f].contentWindow) applyInWindow(frames[f].contentWindow);
            } catch(e) {}
          }
        } catch(e) {}
      })();
    """.trimIndent()
    webViewRef?.evaluateJavascript(js, null)
    SafeToast.show(context, "تم تفعيل جودة العرض: $qualityLabel")
  }

  fun onStreamUrlIntercepted(url: String, headers: Map<String, String>, sourceTag: String) {
    if (!url.startsWith("http")) return
    // Unwrap proxy stream URLs (e.g. surge.flooderrr.store/mp/...&headers={...}&host=https://bcdnxw.hakunaymatata.com)
    val (resolvedUrl, resolvedHeaders) = searchService.unwrapProxyStreamUrl(url, headers)
    val lower = resolvedUrl.lowercase()

    // Ignore secondary bandwidth test probes (/mp/bt/) when a primary stream is already detected
    if (url.lowercase().contains("/mp/bt/") && !detectedVideoUrl.isNullOrBlank()) {
      return
    }
    // Never auto-relaunch a stream URL or canonical media key that already failed or belongs to a bypassed default server
    if (isNativeStreamFailed(url) ||
      isNativeStreamFailed(resolvedUrl) ||
      isStreamBlockedForActiveServer(url) ||
      isStreamBlockedForActiveServer(resolvedUrl)
    ) {
      AppDiagnosticsLogger.log(
        "WebViewInterceptor",
        "[WebViewInterceptor] skipped failed/blocked rendition key=${SearchAndSubtitlesService.extractCanonicalMediaKey(resolvedUrl)} host=${extractRecoveryHostForLog(resolvedUrl)} ($sourceTag)"
      )
      return
    }

    if ((lower.contains(".ts") || lower.contains(".m4s")) && detectedVideoUrl?.contains(".m3u8") == true) {
      return
    }
    if (resolvedUrl == detectedVideoUrl && playNativeVideoUrl != null) return

    // CRITICAL FIX: Never let a single-quality child variant playlist (e.g. index-v1-a1.m3u8)
    // overwrite a multi-quality Master HLS playlist (master.m3u8 / .urlset)!
    val existingUrl = playNativeVideoUrl ?: detectedVideoUrl ?: ""
    val existingIsMaster = existingUrl.contains("master.m3u8", ignoreCase = true) ||
        existingUrl.contains(".urlset", ignoreCase = true)
    val incomingIsChildVariant = (lower.contains("index-") ||
        lower.contains("chunklist") ||
        lower.contains("prog_index") ||
        Regex("_[lnhx]/index").containsMatchIn(lower)) &&
        !lower.contains("master.m3u8")

    if (existingIsMaster && incomingIsChildVariant) {
      AppDiagnosticsLogger.log(
        "STREAM",
        "تجاهل ملف الجودة الفرعي للحفاظ على ملف الجودات الرئيسي (Master M3U8): $resolvedUrl"
      )
      stopBackgroundWebViewVideo()
      return
    }

    AppDiagnosticsLogger.log("STREAM", "التقاط رابط فيديو مباشر ($sourceTag): $resolvedUrl")
    SearchAndSubtitlesService.recordServerSuccess(
      embedUrl = activeEmbedRefererUrl.ifBlank { currentUrl },
      serverName = activeServerName
    )
    webViewStatusBannerMessage = null
    detectedVideoUrl = resolvedUrl
    if (resolvedHeaders.isNotEmpty()) {
      detectedVideoHeaders = resolvedHeaders
    }

    val effectiveReferer = resolvedHeaders["Referer"]
      ?: resolvedHeaders["referer"]
      ?: activeEmbedRefererUrl.ifBlank { currentUrl.ifBlank { activeWatchPageUrl } }

    if (lower.contains(".m3u8")) {
      val interceptEpisodeGen = episodeRecoveryGeneration
      val blockedSnapshot = failedMediaKeys.toSet()
      scope.launch {
        val masterUrl = searchService.resolveMasterPlaylistUrl(
          m3u8Url = resolvedUrl,
          refererUrl = effectiveReferer,
          blockedMediaKeys = blockedSnapshot
        )
        if (episodeRecoveryGeneration != interceptEpisodeGen ||
          isNativeStreamFailed(masterUrl) ||
          isStreamBlockedForActiveServer(masterUrl)
        ) {
          return@launch
        }
        val hlsQualities = searchService.parseHlsQualitiesFromManifest(masterUrl, effectiveReferer)
        if (hlsQualities.isNotEmpty()) {
          mergeDetectedQualities(hlsQualities)
        }
        if (masterUrl != resolvedUrl) {
          detectedVideoUrl = masterUrl
          if (playNativeVideoUrl == resolvedUrl) {
            playNativeVideoUrl = masterUrl
          }
        }
      }
    }

    if (!isGeneralBrowserSession && preferNativePlayer && !userManuallyDismissedNativePlayer) {
      isWebPageMode = false
      webViewPageModeRef.set(false)
      showEmbedNoVideoBar = false
      AppDiagnosticsLogger.recordBreadcrumb(context, "STREAM_CAPTURED", "$sourceTag -> ExoPlayer")
      hardDestroyWebView("Direct stream captured via $sourceTag")
      playNativeVideoUrl = resolvedUrl
    }
  }

  fun executeWebViewLoad(
    wv: WebView,
    cleanTargetUrl: String,
    isDirectEmbed: Boolean,
    refererPage: String,
    isGeneralBrowser: Boolean = false
  ) {
    if (!isGeneralBrowser && (
        activePortal == StreamingPortal.AKWAM ||
        StreamingPortal.belongsToPortalDomain(cleanTargetUrl, StreamingPortal.AKWAM) ||
        StreamingPortal.belongsToPortalDomain(refererPage, StreamingPortal.AKWAM)
      )
    ) {
      hardDestroyWebView("Blocked executeWebViewLoad for Akwam (ExoPlayer-only provider)")
      webViewStatusBannerMessage = SearchAndSubtitlesService.lastAkwamStatusMessage ?: "المصدر غير متاح حاليا"
      return
    }
    try {
      wv.onResume()
      wv.resumeTimers()
    } catch (_: Throwable) {}

    wv.settings.userAgentString = resolveWebViewUserAgent(cleanTargetUrl, displayMode, isGeneralBrowser)

    if (isGeneralBrowser) {
      if (refererPage.isNotBlank()) {
        val mutableBrowserHeaders = java.util.HashMap<String, String>()
        mutableBrowserHeaders["Referer"] = refererPage
        wv.loadUrl(cleanTargetUrl, mutableBrowserHeaders)
      } else {
        wv.loadUrl(cleanTargetUrl)
      }
      return
    }

    val refererOrigin = try {
      val uri = java.net.URI(refererPage)
      "${uri.scheme}://${uri.host}/"
    } catch (_: Exception) {
      "${StreamingPortal.effectiveBaseUrl(StreamingPortal.TOP_CINEMA)}/"
    }

    AppDiagnosticsLogger.log(
      "WEBVIEW",
      "تحميل سيرفر المشاهدة (directEmbed=$isDirectEmbed) | URL=$cleanTargetUrl | Referer=$refererOrigin"
    )
    AppDiagnosticsLogger.recordBreadcrumb(context, "WEBVIEW_LOAD", cleanTargetUrl)

    val lowerTarget = cleanTargetUrl.lowercase()
    val isStandaloneGlobalEmbed = lowerTarget.contains("vidfast.") ||
        lowerTarget.contains("bingeapi.") ||
        lowerTarget.contains("vidlink.") ||
        lowerTarget.contains("autoembed.") ||
        lowerTarget.contains("2embed.") ||
        lowerTarget.contains("multiembed.") ||
        lowerTarget.contains("superembed.")

    if (isDirectEmbed && !isStandaloneGlobalEmbed) {
      val cleanIframeHtml = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes">
          <meta name="referrer" content="origin">
          <style>
            * { margin: 0; padding: 0; box-sizing: border-box; }
            html, body {
              width: 100% !important;
              min-width: 100% !important;
              height: 100% !important;
              min-height: 100% !important;
              background-color: #070A0E !important;
              overflow: auto !important;
            }
            #asser_clean_embed_frame {
              position: fixed !important;
              top: 0 !important;
              left: 0 !important;
              right: 0 !important;
              bottom: 0 !important;
              width: 100% !important;
              height: 100% !important;
              min-height: 100% !important;
              border: 0 !important;
              display: block !important;
              background-color: #000000 !important;
            }
          </style>
        </head>
        <body>
          <iframe
            id="asser_clean_embed_frame"
            src="$cleanTargetUrl"
            frameborder="0"
            scrolling="yes"
            allowfullscreen="true"
            webkitallowfullscreen="true"
            mozallowfullscreen="true"
            allow="autoplay; fullscreen; picture-in-picture; encrypted-media"
            referrerpolicy="origin">
          </iframe>
        </body>
        </html>
      """.trimIndent()

      wv.loadDataWithBaseURL(
        refererPage,
        cleanIframeHtml,
        "text/html",
        "UTF-8",
        refererPage
      )
    } else {
      val mutableHeaders = java.util.HashMap<String, String>()
      mutableHeaders["Referer"] = refererOrigin
      wv.loadUrl(cleanTargetUrl, mutableHeaders)
    }
  }

  fun loadServerIntoWebView(
    targetWebView: WebView?,
    targetServerUrl: String,
    isDirectEmbed: Boolean,
    portalRefererPageUrl: String = activeWatchPageUrl.ifBlank { activePortal.homeUrl },
    resetNativePlayer: Boolean = true,
    forceReload: Boolean = false
  ) {
    // Strictly block any WebView creation or load for Akwam (ExoPlayer-only provider)
    if (activePortal == StreamingPortal.AKWAM ||
        StreamingPortal.belongsToPortalDomain(targetServerUrl, StreamingPortal.AKWAM) ||
        StreamingPortal.belongsToPortalDomain(portalRefererPageUrl, StreamingPortal.AKWAM)
    ) {
      hardDestroyWebView("Blocked WebView load for Akwam (ExoPlayer-only provider)")
      val akwamStatus = SearchAndSubtitlesService.lastAkwamStatusMessage ?: "المصدر غير متاح حاليا"
      webViewStatusBannerMessage = akwamStatus
      AppDiagnosticsLogger.log("Akwam", "Blocked WebView fallback for Akwam ($targetServerUrl) -> $akwamStatus")
      return
    }

    val liveTopCinemaHost = try {
      java.net.URI(StreamingPortal.effectiveBaseUrl(StreamingPortal.TOP_CINEMA)).host?.takeIf { it.isNotBlank() } ?: "topcinema.io"
    } catch (_: Exception) {
      "topcinema.io"
    }
    val cleanTargetUrl = targetServerUrl
      .replace("topcinema.site", liveTopCinemaHost)
      .replace("video.php?vid=", "play.php?vid=")
    val refererPage = portalRefererPageUrl
      .replace("topcinema.site", liveTopCinemaHost)
      .replace("video.php?vid=", "play.php?vid=")
      .ifBlank { activePortal.homeUrl }
    val loadKey = "$cleanTargetUrl|$isDirectEmbed|$refererPage"

    // Atomic deduplication guard: never load the exact same embed URL twice
    if (!forceReload && isWebViewMounted && targetWebView != null && lastWebViewLoadedKeyRef.get() == loadKey) {
      AppDiagnosticsLogger.log("WEBVIEW", "تخطي إعادة تحميل مكررة لنفس السيرفر: $cleanTargetUrl")
      return
    }

    currentUrl = cleanTargetUrl
    activeEmbedRefererUrl = cleanTargetUrl
    isCurrentUrlDirectEmbed = isDirectEmbed
    isWebPageMode = false
    webPlayableVideoDetected = false
    showEmbedNoVideoBar = false
    isWebPlayerControlsVisible = true
    webControlsAutoHideNonce += 1
    webViewPageModeRef.set(false)
    webViewHasPlayableVideoRef.set(false)
    webViewActiveUrlRef.set(cleanTargetUrl)
    detectedVideoQualities = emptyList()
    if (resetNativePlayer) {
      playNativeVideoUrl = null
      detectedVideoUrl = null
    }
    webViewServerLoadNonce += 1L
    lastWebViewLoadedKeyRef.set(loadKey)

    if (targetWebView != null && isWebViewMounted) {
      pendingWebViewLoad = null
      executeWebViewLoad(
        wv = targetWebView,
        cleanTargetUrl = cleanTargetUrl,
        isDirectEmbed = isDirectEmbed,
        refererPage = refererPage,
        isGeneralBrowser = false
      )
    } else {
      // Lazily mount/recreate WebView ONLY when needed for WebView playback or JS extraction
      pendingWebViewLoad = PendingWebViewLoad(
        targetUrl = cleanTargetUrl,
        isDirectEmbed = isDirectEmbed,
        refererPage = refererPage,
        isGeneralBrowser = false
      )
      isWebViewMounted = true
    }
  }

  fun handleServerFailureAndAdvance(
    failedUrl: String,
    isHumanCheck: Boolean,
    detail: String
  ) {
    if (isHomeActive || isGeneralBrowserSession || playNativeVideoUrl != null) return
    if (activePortal == StreamingPortal.AKWAM) {
      hardDestroyWebView("Akwam does not use WebView failover")
      webViewStatusBannerMessage = SearchAndSubtitlesService.lastAkwamStatusMessage ?: "المصدر غير متاح حاليا"
      return
    }
    val activeEmbed = currentUrl.ifBlank { failedUrl }
    if (activeEmbed.isBlank()) return
    val normalizedActive = activeEmbed.trim().lowercase()
    if (!failedServerEmbedUrls.add(normalizedActive)) {
      return
    }
    val honestMessage = if (isHumanCheck) {
      "This source asks for a human check"
    } else {
      "Source is down"
    }
    webViewStatusBannerMessage = honestMessage
    SearchAndSubtitlesService.recordServerFailure(
      embedUrl = activeEmbed,
      serverName = activeServerName,
      reason = "$honestMessage ($detail)"
    )
    val nextServer = SearchAndSubtitlesService.pickNextHealthyServer(
      servers = seriesStructure.watchServers,
      currentEmbedUrl = activeEmbed,
      triedUrlsInSession = failedServerEmbedUrls
    )
    if (nextServer != null) {
      AppDiagnosticsLogger.log(
        "AutoFailover",
        "$honestMessage on '$activeServerName' ($detail) -> auto-advancing to '${nextServer.name}' (${nextServer.embedUrl})"
      )
      SafeToast.show(
        context,
        "$honestMessage — switching to ${nextServer.name}"
      )
      activeServerName = nextServer.name
      AppDiagnosticsLogger.activeServerName = nextServer.name
      val nextIdx = seriesStructure.watchServers.indexOfFirst {
        it.embedUrl == nextServer.embedUrl && it.name == nextServer.name
      }
      val refererPage = activeWatchPageUrl.ifBlank { activePortal.homeUrl }
      repository.updateHistoryPlaybackMemory(
        watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
        portal = activePortal,
        title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
        seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else null,
        episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else null,
        isSeries = seriesStructure.isSeries,
        serverName = nextServer.name,
        serverIndex = nextIdx,
        serverEmbedUrl = nextServer.embedUrl
      )
      if (nextServer.embedUrl.startsWith("topcinema-ajax://")) {
        activeServerSelectionJob?.cancel()
        activeServerSelectionJob = scope.launch {
          val resolution = searchService.extractDirectStreamFromServer(
            embedUrl = nextServer.embedUrl,
            refererUrl = refererPage
          )
          if (resolution.primaryStreamUrl.isNotBlank() && preferNativePlayer) {
            val chosenUrl = selectPreferredDirectStreamUrl(resolution.primaryStreamUrl, resolution.detectedQualities)
            activeEmbedRefererUrl = resolution.refererUrl.ifBlank { nextServer.embedUrl }
            detectedVideoUrl = chosenUrl
            detectedVideoHeaders = buildSourceBoundHeaders(
              refererUrl = activeEmbedRefererUrl,
              userAgent = desktopChromeUa,
              explicitOrigin = resolution.originUrl
            )
            if (resolution.detectedQualities.isNotEmpty()) {
              mergeDetectedQualities(resolution.detectedQualities)
            }
            webViewStatusBannerMessage = null
            hardDestroyWebView("Auto-failover resolved direct stream")
            playNativeVideoUrl = chosenUrl
          } else {
            val resolvedTarget = resolution.refererUrl.takeIf { it.startsWith("http") } ?: refererPage
            loadServerIntoWebView(
              targetWebView = webViewRef,
              targetServerUrl = resolvedTarget,
              isDirectEmbed = nextServer.isDirectEmbed,
              portalRefererPageUrl = refererPage,
              resetNativePlayer = false,
              forceReload = true
            )
          }
        }
      } else {
        loadServerIntoWebView(
          targetWebView = webViewRef,
          targetServerUrl = nextServer.embedUrl,
          isDirectEmbed = nextServer.isDirectEmbed,
          portalRefererPageUrl = refererPage,
          resetNativePlayer = false,
          forceReload = true
        )
      }
    } else {
      AppDiagnosticsLogger.log(
        "AutoFailover",
        "$honestMessage on '$activeServerName' ($detail) — no more untried servers available",
        isError = true
      )
      SafeToast.show(context, honestMessage)
    }
  }

  fun handleCdnHttpRecovery(
    fromAttemptId: Long,
    httpStatusCode: Int,
    reason: String,
    failedUrl: String,
    failurePosMs: Long
  ) {
    if (isHomeActive || isGeneralBrowserSession) return
    val expectedEpisodeKey = "$episodeSubKey#$episodeRecoveryGeneration"
    if (activeRecoveryEpisodeKey != expectedEpisodeKey) {
      activeRecoveryEpisodeKey = expectedEpisodeKey
      hasPerformedEpisodeReResolve = false
      recoveryCapturedSeekPosMs = 0L
      handledRecoveryAttemptIds.clear()
    }
    // Ignore stale callbacks from superseded/cancelled recovery attempts
    if (fromAttemptId != activeRecoveryAttemptId) return
    // Guarantee player error + watchdog firing for the same attempt advance recovery only once
    if (!handledRecoveryAttemptIds.add(fromAttemptId)) return

    // Preserve captured in-memory seek position across every recovery handoff; never revert to old saved resume
    val capturedPosMs = if (failurePosMs > 0L) failurePosMs else recoveryCapturedSeekPosMs
    recoveryCapturedSeekPosMs = capturedPosMs
    recoveryResumePosMs = capturedPosMs
    pendingWebResumeSeekMs = capturedPosMs

    if (failedUrl.isNotBlank()) {
      markRenditionOnlyFailed(failedUrl)
    }

    val currentSrvIdx = seriesStructure.watchServers.indexOfFirst { srv ->
      (activeServerName.isNotBlank() && srv.name.equals(activeServerName, ignoreCase = true)) ||
        (activeEmbedRefererUrl.isNotBlank() && srv.embedUrl.equals(activeEmbedRefererUrl, ignoreCase = true)) ||
        (currentUrl.isNotBlank() && srv.embedUrl.equals(currentUrl, ignoreCase = true))
    }
    val currentServer = if (currentSrvIdx >= 0) seriesStructure.watchServers[currentSrvIdx] else null
    val currentServerLabel = activeServerName.ifBlank { currentServer?.name.orEmpty() }
    val refererPage = activeWatchPageUrl.ifBlank { activePortal.homeUrl }
    val reasonLabel = when {
      reason == "stall_before_ready" || reason == "stall_after_ready" -> "توقف التحميل"
      httpStatusCode > 0 -> "HTTP $httpStatusCode"
      else -> reason
    }

    fun isDirectPreferredServer(srv: ScrapedWatchServer): Boolean {
      val u = srv.embedUrl.lowercase()
      return u.startsWith("topcinema-ajax://") ||
        u.contains(".m3u8") ||
        u.contains(".mp4") ||
        srv.isDirectEmbed
    }

    cdnRecoveryJob?.cancel()
    cdnRecoveryJob = scope.launch {
      // Stage 1: Strictly ONE same-episode re-resolution via OkHttp (never restarts on host/token change)
      val canReResolveOnce = !hasPerformedEpisodeReResolve &&
        (currentServer != null || activeWatchPageUrl.startsWith("http", ignoreCase = true))

      if (canReResolveOnce) {
        hasPerformedEpisodeReResolve = true
        AppDiagnosticsLogger.log(
          "ExoPlayerRecovery",
          "[ExoPlayerRecovery] attempt=$fromAttemptId reason=$reason stage=re_resolve_start server=#$currentSrvIdx($currentServerLabel) host=${extractRecoveryHostForLog(failedUrl)} pos=${capturedPosMs}ms"
        )
        var freshDirectUrl = ""
        var freshReferer = activeEmbedRefererUrl.ifBlank { refererPage }
        var freshOrigin = ""
        var freshQualities: List<VideoQualityOption> = emptyList()

        if (currentServer != null && currentServer.embedUrl.isNotBlank()) {
          val akwamRef = "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
          val resolution = runCatching {
            searchService.extractDirectStreamFromServer(
              embedUrl = currentServer.embedUrl,
              refererUrl = if (activePortal == StreamingPortal.AKWAM) {
                akwamRef
              } else {
                refererPage
              }
            )
          }.getOrNull()
          if (resolution != null && resolution.primaryStreamUrl.isNotBlank()) {
            freshQualities = resolution.detectedQualities
            freshDirectUrl = selectPreferredDirectStreamUrl(
              resolution.primaryStreamUrl,
              resolution.detectedQualities,
              activePortal
            )
            freshReferer = resolution.refererUrl.ifBlank {
              if (activePortal == StreamingPortal.AKWAM) akwamRef else currentServer.embedUrl
            }
            freshOrigin = resolution.originUrl
          }
        } else if (activeWatchPageUrl.startsWith("http", ignoreCase = true)) {
          val rescraped = runCatching {
            searchService.scrapeSeasonsAndEpisodes(
              pageUrl = activeWatchPageUrl,
              portal = activePortal,
              titleHint = seriesStructure.seriesTitle.ifBlank { pageTitle },
              selectedSeasonNumber = seriesStructure.selectedSeasonNumber.coerceAtLeast(1),
              selectedEpisodeNumber = seriesStructure.currentEpisodeNumber,
              preferredServerName = currentServerLabel
            )
          }.getOrNull()
          if (rescraped != null && rescraped.directStreamUrl.isNotBlank()) {
            freshQualities = rescraped.detectedQualities
            freshDirectUrl = selectPreferredDirectStreamUrl(
              rescraped.directStreamUrl,
              rescraped.detectedQualities,
              activePortal
            )
            freshReferer = rescraped.directStreamReferer.ifBlank {
              if (activePortal == StreamingPortal.AKWAM) {
                "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
              } else {
                rescraped.bestCleanPlayerUrl.ifBlank { refererPage }
              }
            }
            freshOrigin = rescraped.directStreamOrigin
          }
        }

        if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch

        if (freshDirectUrl.isNotBlank() && isLikelySingleVariantChildPlaylistUrl(freshDirectUrl)) {
          val upgradedMaster = searchService.resolveMasterPlaylistUrl(
            m3u8Url = freshDirectUrl,
            refererUrl = freshReferer,
            userAgentOverride = desktopChromeUa,
            blockedMediaKeys = failedMediaKeys.toSet()
          )
          if (upgradedMaster.isNotBlank() && upgradedMaster != freshDirectUrl && !isSameFailedRendition(upgradedMaster)) {
            freshDirectUrl = upgradedMaster
            val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, freshReferer, desktopChromeUa)
            if (masterQuals.isNotEmpty()) {
              freshQualities = masterQuals
            }
          }
        }

        if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch

        if (freshDirectUrl.isNotBlank()) {
          if (isSameFailedRendition(freshDirectUrl)) {
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$fromAttemptId reason=skip_same_failed_rendition stage=re_resolve server=#$currentSrvIdx($currentServerLabel) host=${extractRecoveryHostForLog(freshDirectUrl)} pos=${capturedPosMs}ms"
            )
          } else {
            val nextAttemptId = ++recoveryAttemptCounter
            activeRecoveryAttemptId = nextAttemptId
            activeEmbedRefererUrl = freshReferer
            detectedVideoUrl = freshDirectUrl
            detectedVideoHeaders = buildSourceBoundHeaders(freshReferer, desktopChromeUa, explicitOrigin = freshOrigin)
            if (isLikelySingleVariantChildPlaylistUrl(freshDirectUrl)) {
              detectedVideoQualities = emptyList()
            } else if (freshQualities.isNotEmpty()) {
              mergeDetectedQualities(freshQualities)
            }
            recoveryCapturedSeekPosMs = capturedPosMs
            recoveryResumePosMs = capturedPosMs
            pendingWebResumeSeekMs = capturedPosMs
            webViewStatusBannerMessage = null
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$nextAttemptId reason=$reason stage=re_resolve_load server=#$currentSrvIdx($currentServerLabel) host=${extractRecoveryHostForLog(freshDirectUrl)} pos=${capturedPosMs}ms"
            )
            hardDestroyWebView("Tier-2 OkHttp fresh-token recovery")
            playNativeVideoUrl = freshDirectUrl
            return@launch
          }
        }
      }

      // Stage 2: Mark failed rendition + canonical media key + current server failed, then advance through untried servers (#1..lastIndex)
      markNativeStreamFailed(failedUrl)
      detectedVideoUrl?.let { markNativeStreamFailed(it) }
      currentServer?.embedUrl?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { failedServerEmbedUrls.add(it) }
      activeEmbedRefererUrl.trim().lowercase().takeIf { it.isNotBlank() }?.let { failedServerEmbedUrls.add(it) }
      currentUrl.trim().lowercase().takeIf { it.isNotBlank() }?.let { failedServerEmbedUrls.add(it) }
      activeServerName.trim().lowercase().takeIf { it.isNotBlank() }?.let { failedServerNames.add(it) }
      currentServer?.name?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { failedServerNames.add(it) }
      SearchAndSubtitlesService.recordServerFailure(
        embedUrl = currentServer?.embedUrl ?: activeEmbedRefererUrl.ifBlank { failedUrl },
        serverName = currentServerLabel,
        reason = "$reason at pos=${capturedPosMs}ms"
      )

      val normRefererPage = refererPage.trim().trimEnd('/').lowercase()
      val untriedServers = seriesStructure.watchServers.withIndex().filter { (idx, srv) ->
        val normUrl = srv.embedUrl.trim().lowercase()
        val normName = srv.name.trim().lowercase()
        val isGenericWatchPageEntry = !srv.isDirectEmbed && normUrl.trimEnd('/') == normRefererPage
        val isCurrentSameIdx = currentSrvIdx >= 0 && idx == currentSrvIdx
        normUrl.isNotBlank() &&
          !isCurrentSameIdx &&
          !isGenericWatchPageEntry &&
          !failedServerEmbedUrls.contains(normUrl) &&
          !(normUrl.isBlank() && normName.isNotBlank() && failedServerNames.contains(normName))
      }.map { it.value }
      val orderedCandidates = untriedServers.filter { isDirectPreferredServer(it) } +
        untriedServers.filterNot { isDirectPreferredServer(it) }

      if (orderedCandidates.isNotEmpty()) {
        SafeToast.show(context, "السيرفر الحالي متوقف، جارٍ التحويل لسيرفر بديل...")
      }

      // Defer WebView embed fallback until ALL remaining servers have been tried for direct ExoPlayer streams first!
      var deferredWebViewServer: ScrapedWatchServer? = null
      var deferredWebViewEmbedUrl = ""
      var deferredWebViewIdx = -1

      for (nextServer in orderedCandidates) {
        if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch
        val normNextUrl = nextServer.embedUrl.trim().lowercase()
        val normNextName = nextServer.name.trim().lowercase()
        val nextIdx = seriesStructure.watchServers.indexOfFirst {
          it.embedUrl == nextServer.embedUrl && it.name == nextServer.name
        }

        AppDiagnosticsLogger.log(
          "ExoPlayerRecovery",
          "[ExoPlayerRecovery] failover from=${currentServerLabel.ifBlank { "server#$currentSrvIdx" }} to=${nextServer.name} index=$nextIdx/${seriesStructure.watchServers.size} pos=${capturedPosMs}ms"
        )

        val akwamRef = "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
        val resolution = runCatching {
          searchService.extractDirectStreamFromServer(
            embedUrl = nextServer.embedUrl,
            refererUrl = if (activePortal == StreamingPortal.AKWAM) {
              akwamRef
            } else {
              refererPage
            }
          )
        }.getOrNull()

        if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch

        val resolvedPrimary = resolution?.primaryStreamUrl.orEmpty()
        var resolvedRefererForServer = resolution?.refererUrl?.trim().orEmpty()
        val resolvedOriginForServer = resolution?.originUrl?.trim().orEmpty()
        if (resolvedPrimary.isNotBlank()) {
          var chosenUrl = if (activePortal == StreamingPortal.AKWAM && nextServer.embedUrl.contains(".mp4", ignoreCase = true)) {
            nextServer.embedUrl
          } else {
            selectPreferredDirectStreamUrl(resolvedPrimary, resolution?.detectedQualities.orEmpty(), activePortal)
          }
          var resolvedQualities = resolution?.detectedQualities.orEmpty()
          val nextReferer = resolvedRefererForServer.ifBlank {
            if (activePortal == StreamingPortal.AKWAM) akwamRef else nextServer.embedUrl
          }
          if (isLikelySingleVariantChildPlaylistUrl(chosenUrl)) {
            val upgradedMaster = searchService.resolveMasterPlaylistUrl(
              m3u8Url = chosenUrl,
              refererUrl = nextReferer,
              userAgentOverride = desktopChromeUa,
              blockedMediaKeys = failedMediaKeys.toSet()
            )
            if (upgradedMaster.isNotBlank() && upgradedMaster != chosenUrl && !isSameFailedRendition(upgradedMaster)) {
              chosenUrl = upgradedMaster
              val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, nextReferer, desktopChromeUa)
              if (masterQuals.isNotEmpty()) {
                resolvedQualities = masterQuals
              }
            }
          }
          if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch
          if (!isSameFailedRendition(chosenUrl)) {
            val nextAttemptId = ++recoveryAttemptCounter
            activeRecoveryAttemptId = nextAttemptId
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$nextAttemptId reason=$reason stage=next_server_load server=#$nextIdx(${nextServer.name}) host=${extractRecoveryHostForLog(chosenUrl)} pos=${capturedPosMs}ms"
            )
            SafeToast.show(
              context,
              "تعذر السيرفر الحالي ($reasonLabel) — جاري التبديل إلى ${nextServer.name}"
            )

            activeServerName = nextServer.name
            AppDiagnosticsLogger.activeServerName = nextServer.name
            activeEmbedRefererUrl = nextReferer
            detectedVideoQualities = emptyList()
            recoveryCapturedSeekPosMs = capturedPosMs
            recoveryResumePosMs = capturedPosMs
            pendingWebResumeSeekMs = capturedPosMs

            repository.updateHistoryPlaybackMemory(
              watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
              portal = activePortal,
              title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
              seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
              episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
              isSeries = seriesStructure.isSeries,
              serverName = nextServer.name,
              serverIndex = nextIdx,
              serverEmbedUrl = nextServer.embedUrl,
              positionMs = capturedPosMs
            )

            detectedVideoUrl = chosenUrl
            detectedVideoHeaders = buildSourceBoundHeaders(nextReferer, desktopChromeUa, explicitOrigin = resolvedOriginForServer)
            if (!isLikelySingleVariantChildPlaylistUrl(chosenUrl) && resolvedQualities.isNotEmpty()) {
              mergeDetectedQualities(resolvedQualities)
            }
            webViewStatusBannerMessage = null
            preferNativePlayer = true
            hardDestroyWebView("Tier-3 next-server failover resolved direct stream")
            playNativeVideoUrl = chosenUrl
            return@launch
          } else {
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$fromAttemptId reason=skip_failed_rendition stage=next_server server=#$nextIdx(${nextServer.name}) host=${extractRecoveryHostForLog(chosenUrl)} pos=${capturedPosMs}ms"
            )
          }
        } else if (activePortal != StreamingPortal.AKWAM && deferredWebViewServer == null) {
          // Defer WebView embed fallback until ALL remaining servers have been tried for direct ExoPlayer extraction
          val embedCandidate = resolvedRefererForServer.ifBlank {
            if (nextServer.embedUrl.startsWith("http", ignoreCase = true)) nextServer.embedUrl else ""
          }
          val normEmbedCandidate = embedCandidate.trim().lowercase()
          val isWatchPageLoop = normEmbedCandidate.trimEnd('/') == normRefererPage
          if (embedCandidate.startsWith("http", ignoreCase = true) &&
            !isWatchPageLoop &&
            !failedServerEmbedUrls.contains(normEmbedCandidate)
          ) {
            deferredWebViewServer = nextServer
            deferredWebViewEmbedUrl = embedCandidate
            deferredWebViewIdx = nextIdx
            continue
          }
        }

        // Candidate did not yield a playable new stream or embed URL; mark it failed and continue to next server
        failedServerEmbedUrls.add(normNextUrl)
        if (resolvedRefererForServer.isNotBlank()) {
          failedServerEmbedUrls.add(resolvedRefererForServer.lowercase())
        }
        if (normNextName.isNotBlank()) failedServerNames.add(normNextName)
      }

      if (!isActive || isHomeActive || "$episodeSubKey#$episodeRecoveryGeneration" != expectedEpisodeKey) return@launch

      // Only drop to WebView AFTER every remaining scraped server has failed direct OkHttp -> ExoPlayer extraction
      val fallbackWebServer = deferredWebViewServer
      if (fallbackWebServer != null && deferredWebViewEmbedUrl.isNotBlank() && activePortal != StreamingPortal.AKWAM) {
        val nextAttemptId = ++recoveryAttemptCounter
        activeRecoveryAttemptId = nextAttemptId
        pendingTopCinemaServerClick = null
        AppDiagnosticsLogger.log(
          "ExoPlayerRecovery",
          "[ExoPlayerRecovery] attempt=$nextAttemptId reason=$reason stage=next_server_webview server=#$deferredWebViewIdx(${fallbackWebServer.name}) host=${extractRecoveryHostForLog(deferredWebViewEmbedUrl)} pos=${capturedPosMs}ms"
        )
        SafeToast.show(
          context,
          "تعذر السيرفر الحالي ($reasonLabel) — جاري التبديل إلى ${fallbackWebServer.name}"
        )
        activeServerName = fallbackWebServer.name
        AppDiagnosticsLogger.activeServerName = fallbackWebServer.name
        activeEmbedRefererUrl = deferredWebViewEmbedUrl
        detectedVideoQualities = emptyList()
        recoveryCapturedSeekPosMs = capturedPosMs
        recoveryResumePosMs = capturedPosMs
        pendingWebResumeSeekMs = capturedPosMs
        repository.updateHistoryPlaybackMemory(
          watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
          portal = activePortal,
          title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
          seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
          episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
          isSeries = seriesStructure.isSeries,
          serverName = fallbackWebServer.name,
          serverIndex = deferredWebViewIdx,
          serverEmbedUrl = fallbackWebServer.embedUrl,
          positionMs = capturedPosMs
        )
        webViewStatusBannerMessage = null
        preferNativePlayer = true
        isWebPageMode = false
        webViewPageModeRef.set(false)
        loadServerIntoWebView(
          targetWebView = webViewRef,
          targetServerUrl = deferredWebViewEmbedUrl,
          isDirectEmbed = fallbackWebServer.isDirectEmbed,
          portalRefererPageUrl = refererPage,
          resetNativePlayer = true,
          forceReload = true
        )
        return@launch
      }

      // Stage 3: All untried eligible servers exhausted — show existing error and leave manual selection available
      activeRecoveryAttemptId = 0L
      playNativeVideoUrl = null
      detectedVideoUrl = null
      preferNativePlayer = false
      recoveryResumePosMs = 0L
      recoveryCapturedSeekPosMs = 0L
      hardDestroyWebView("All servers exhausted after $reasonLabel")
      val exhaustedMessage = "تعذر تشغيل جميع السيرفرات المتاحة ($reasonLabel) — اختر سيرفراً آخر يدوياً"
      webViewStatusBannerMessage = exhaustedMessage
      AppDiagnosticsLogger.activePlayerMode = "تعذر التشغيل (جميع السيرفرات)"
      AppDiagnosticsLogger.log(
        "ExoPlayerRecovery",
        "[ExoPlayerRecovery] attempt=$fromAttemptId reason=$reason stage=exhausted server=#$currentSrvIdx($currentServerLabel) host=${extractRecoveryHostForLog(failedUrl)} pos=${capturedPosMs}ms",
        isError = true
      )
      SafeToast.show(context, exhaustedMessage, isLong = true)
      isWatchSidePanelOpen = true
    }
  }

  fun refreshSeriesSeasonsAndEpisodes(
    targetUrl: String,
    portal: StreamingPortal,
    titleHint: String,
    selectedSeasonNum: Int = 1,
    selectedEpisodeNum: Int = 0,
    autoLoadBestEmbed: Boolean = false,
    force: Boolean = false,
    allowAutoPortalRecovery: Boolean = false,
    isMovieHint: Boolean = false,
    preferredServerName: String = "",
    preferredServerIndex: Int = -1,
    preferredServerEmbedUrl: String = "",
    preferredQualityId: String = "",
    showPrePlayQualitySheet: Boolean = false
  ) {
    val normalizedKey = "${portal.id}|${targetUrl.trim().trimEnd('/').lowercase()}|s${selectedSeasonNum}e${selectedEpisodeNum}"
    if (!force && (inFlightScrapeKeyRef.get() == normalizedKey || lastResolvedScrapeKeyRef.get() == normalizedKey)) {
      AppDiagnosticsLogger.log("ScraperDedup", "Skipped duplicate scrape for $normalizedKey")
      return
    }

    if (force) {
      inFlightScrapeKeyRef.set(null)
      lastResolvedScrapeKeyRef.set(null)
    }
    // Always assign a monotonically increasing nonce so late/superseded scrapes NEVER overwrite newer playback!
    scrapeForceNonce += 1L

    resetEpisodeRecoveryState(clearFailedSets = true)
    prePlayManifestProbeJob?.cancel()
    prePlayManifestProbeJob = null
    prePlayQualitySheet = null
    if (portal != activePortal) {
      activeServerName = ""
      AppDiagnosticsLogger.activeServerName = ""
      activeEmbedRefererUrl = ""
      seriesStructure = ScrapedSeriesStructure()
    }

    isScrapingSeries = true
    detectedVideoUrl = null
    playNativeVideoUrl = null
    detectedVideoHeaders = emptyMap()
    detectedVideoQualities = emptyList()
    AppDiagnosticsLogger.extractedStreamUrl = ""
    userManuallyDismissedNativePlayer = false
    webViewStatusBannerMessage = null

    val pureShowHint = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
      titleHint.ifBlank { seriesStructure.seriesTitle.ifBlank { lastSearchQuery.ifBlank { pageTitle } } }
    ).ifBlank { titleHint.ifBlank { lastSearchQuery.ifBlank { pageTitle } } }

    val normalizedPrefQuality = preferredQualityId.trim().takeIf { it.isNotBlank() }?.let {
      TvPreferencesRepository.normalizeQualityId(it)
    }.orEmpty()
    if (normalizedPrefQuality.isNotBlank()) {
      repository.setPreferredQuality(normalizedPrefQuality)
      AppDiagnosticsLogger.selectedQualityId = normalizedPrefQuality
    }
    activeEpisodeScrapeRequest = EpisodeScrapeRequest(
      requestKey = normalizedKey,
      targetUrl = targetUrl,
      portal = portal,
      titleHint = pureShowHint,
      selectedSeasonNum = selectedSeasonNum,
      selectedEpisodeNum = selectedEpisodeNum,
      autoLoadBestEmbed = autoLoadBestEmbed,
      nonce = scrapeForceNonce,
      allowAutoPortalRecovery = allowAutoPortalRecovery,
      isMovieHint = isMovieHint,
      preferredServerName = preferredServerName,
      preferredServerIndex = preferredServerIndex,
      preferredServerEmbedUrl = preferredServerEmbedUrl,
      preferredQualityId = normalizedPrefQuality,
      showPrePlayQualitySheet = showPrePlayQualitySheet
    )
  }

  fun navigateTo(
    url: String,
    portal: StreamingPortal? = null,
    title: String? = null,
    isGeneralBrowser: Boolean = false,
    autoScrapeAndLoadEmbed: Boolean = !isGeneralBrowser,
    selectedSeasonNum: Int = 1,
    selectedEpisodeNum: Int = 0,
    allowAutoPortalRecovery: Boolean = false,
    isMovieHint: Boolean = false,
    preserveSubtitle: Boolean = false,
    resumeSeekMs: Long = 0L,
    preferredServerName: String = "",
    preferredServerIndex: Int = -1,
    preferredServerEmbedUrl: String = "",
    preferredQualityId: String = "",
    showPrePlayQualitySheet: Boolean = false
  ) {
    val targetPortal = portal ?: activePortal
    val isSwitchingPortal = portal != null && portal != activePortal
    val cleanUrl = if (isGeneralBrowser) {
      url.trim()
    } else {
      StreamingPortal.sanitizePortalWatchUrl(url, targetPortal)
    }
    val isEmbedTarget = !isGeneralBrowser && StreamingPortal.isEmbedIframeUrl(cleanUrl)

    AppDiagnosticsLogger.recordBreadcrumb(
      context,
      if (isGeneralBrowser) "NAV_BROWSER" else "NAV_PORTAL",
      "${targetPortal.id}: $cleanUrl"
    )

    activeServerSelectionJob?.cancel()
    activeServerSelectionJob = null
    resetEpisodeRecoveryState(clearFailedSets = true)
    prePlayManifestProbeJob?.cancel()
    prePlayManifestProbeJob = null
    prePlayQualitySheet = null
    currentUrl = cleanUrl
    if (!isEmbedTarget) {
      activeWatchPageUrl = cleanUrl
    }
    activeEmbedRefererUrl = if (isSwitchingPortal && !isEmbedTarget) "" else cleanUrl
    activeServerName = ""
    AppDiagnosticsLogger.activeServerName = ""
    isCurrentUrlDirectEmbed = isEmbedTarget
    isGeneralBrowserSession = isGeneralBrowser
    preferNativePlayer = !isGeneralBrowser
    userManuallyDismissedNativePlayer = false
    isWebPageMode = false
    webPlayableVideoDetected = false
    showEmbedNoVideoBar = false
    pendingWebResumeSeekMs = resumeSeekMs
    showWebVolumePopover = false
    webViewStatusBannerMessage = null
    detectedVideoUrl = null
    detectedVideoHeaders = emptyMap()
    detectedVideoQualities = emptyList()
    playNativeVideoUrl = null
    AppDiagnosticsLogger.extractedStreamUrl = ""
    // Clear previous episode's stale direct stream URLs so AutoNext / episode switch never replays the previous episode's MP4,
    // while preserving activeSubtitleItem when explicitly switching episodes within the same show.
    if (!isGeneralBrowser) {
      if (!preserveSubtitle) {
        activeSubtitleItem = null
        searchService.clearCachedEmbedSubtitles()
      }
      val urlOrTitleIsMovie = isMovieHint ||
        cleanUrl.contains("/movie/", ignoreCase = true) ||
        cleanUrl.contains("/movies/", ignoreCase = true) ||
        cleanUrl.contains("/film/", ignoreCase = true) ||
        cleanUrl.contains("فيلم") ||
        (title ?: "").contains("فيلم")
      seriesStructure = if (isSwitchingPortal || urlOrTitleIsMovie || selectedEpisodeNum <= 0) {
        val resetAsSeries = !urlOrTitleIsMovie && selectedEpisodeNum > 0
        ScrapedSeriesStructure(
          isSeries = resetAsSeries,
          selectedSeasonNumber = if (resetAsSeries) selectedSeasonNum.coerceAtLeast(1) else 0,
          currentSeason = if (resetAsSeries) selectedSeasonNum.coerceAtLeast(1) else 0,
          currentEpisodeNumber = if (resetAsSeries) selectedEpisodeNum else 0
        )
      } else {
        seriesStructure.copy(
          selectedSeasonNumber = selectedSeasonNum.coerceAtLeast(1),
          currentSeason = selectedSeasonNum.coerceAtLeast(1),
          currentEpisodeNumber = selectedEpisodeNum,
          directStreamUrl = "",
          directStreamReferer = "",
          bestCleanPlayerUrl = "",
          watchServers = emptyList(),
          detectedQualities = emptyList()
        )
      }
    }
    if (title != null) {
      val sanitizedNavTitle = TvPreferencesRepository.sanitizeRealMediaTitle(
        rawTitle = title,
        watchUrl = cleanUrl,
        fallbackTitle = lastSearchQuery
      )
      pageTitle = sanitizedNavTitle
    }
    if (portal != null) {
      activePortal = portal
      repository.setActivePortal(portal)
    }
    val effectiveNavQualityId = preferredQualityId.trim().takeIf { it.isNotBlank() }?.let {
      TvPreferencesRepository.normalizeQualityId(it)
    }.orEmpty()
    if (effectiveNavQualityId.isNotBlank()) {
      repository.setPreferredQuality(effectiveNavQualityId)
      AppDiagnosticsLogger.selectedQualityId = effectiveNavQualityId
    }
    if (!isGeneralBrowser && !isEmbedTarget && cleanUrl.startsWith("http")) {
      val cleanHistoryTitle = TvPreferencesRepository.sanitizeRealMediaTitle(
        rawTitle = (title ?: pageTitle),
        watchUrl = cleanUrl,
        fallbackTitle = lastSearchQuery
      )
      repository.addHistory(
        title = cleanHistoryTitle,
        url = cleanUrl,
        portal = targetPortal,
        seasonNumber = if (selectedEpisodeNum > 0 || selectedSeasonNum > 1) selectedSeasonNum else 0,
        episodeNumber = selectedEpisodeNum,
        isSeries = !isMovieHint && (selectedEpisodeNum > 0 || selectedSeasonNum > 1),
        serverName = preferredServerName,
        serverIndex = preferredServerIndex,
        serverEmbedUrl = preferredServerEmbedUrl,
        qualityId = effectiveNavQualityId,
        positionMs = resumeSeekMs
      )
    }
    isHomeActive = false
    if (!isGeneralBrowser && isTvHardware && !isFullscreenVideo) {
      toggleVideoFullscreen(true)
    }

    if (isGeneralBrowser) {
      val wv = webViewRef
      if (wv != null && isWebViewMounted) {
        executeWebViewLoad(
          wv = wv,
          cleanTargetUrl = cleanUrl,
          isDirectEmbed = false,
          refererPage = targetPortal.homeUrl,
          isGeneralBrowser = true
        )
      } else {
        pendingWebViewLoad = PendingWebViewLoad(
          targetUrl = cleanUrl,
          isDirectEmbed = false,
          refererPage = targetPortal.homeUrl,
          isGeneralBrowser = true
        )
        isWebViewMounted = true
      }
    } else {
      // Kill any previous portal WebView immediately before starting fresh single-shot OkHttp scraping
      hardDestroyWebView("Switching to new episode/portal")
      inFlightScrapeKeyRef.set(null)
      lastResolvedScrapeKeyRef.set(null)
      val pureTitleHint = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
        TvPreferencesRepository.sanitizeRealMediaTitle(
          rawTitle = title ?: seriesStructure.seriesTitle.ifBlank { lastSearchQuery },
          watchUrl = cleanUrl,
          fallbackTitle = lastSearchQuery
        )
      ).ifBlank { title ?: lastSearchQuery }
      refreshSeriesSeasonsAndEpisodes(
        targetUrl = cleanUrl,
        portal = targetPortal,
        titleHint = pureTitleHint,
        selectedSeasonNum = selectedSeasonNum,
        selectedEpisodeNum = selectedEpisodeNum,
        autoLoadBestEmbed = autoScrapeAndLoadEmbed,
        force = true,
        allowAutoPortalRecovery = allowAutoPortalRecovery,
        isMovieHint = isMovieHint,
        preferredServerName = preferredServerName,
        preferredServerIndex = preferredServerIndex,
        preferredServerEmbedUrl = preferredServerEmbedUrl,
        preferredQualityId = effectiveNavQualityId,
        showPrePlayQualitySheet = showPrePlayQualitySheet
      )
    }
  }

  fun resolveAndLaunchShowEpisode(
    showTitle: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    isMovie: Boolean,
    preferredPortal: StreamingPortal,
    directWatchUrl: String = "",
    excludeUrl: String = "",
    resumeSeekMs: Long = 0L
  ) {
    val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(showTitle)
      .ifBlank { showTitle }
      .trim()
    if (cleanShow.isBlank()) return
    val targetSeason = (seasonNumber ?: 1).coerceAtLeast(1)
    val targetEp = if (isMovie) 0 else (episodeNumber ?: 1).coerceAtLeast(1)

    activeBackgroundPortalSearchJob?.cancel()
    activeBackgroundPortalSearchJob = null
    isScrapingSeries = false

    // Direct Link-Handover on Phone: if Trakt item already has a watch URL and TV Cast is connected, send it directly!
    if (!isTvHardware && connectedCastDevice != null && directWatchUrl.startsWith("http", ignoreCase = true)) {
      val epSuffix = if (!isMovie && targetEp > 0) {
        " S${targetSeason.toString().padStart(2, '0')}E${targetEp.toString().padStart(2, '0')}"
      } else ""
      castManager.castWatchLink(
        watchPageUrl = directWatchUrl,
        portalId = preferredPortal.id,
        mediaType = if (isMovie) "movie" else "tv",
        title = "$cleanShow$epSuffix",
        seriesTitle = cleanShow,
        seasonNumber = if (isMovie) 0 else targetSeason,
        episodeNumber = if (isMovie) 0 else targetEp,
        resumePositionMs = resumeSeekMs,
        onToast = { msg -> SafeToast.show(context, msg) },
        onCastDispatched = {
          hardDestroyWebView("Link-handover Cast dispatched from Trakt")
          playNativeVideoUrl = null
          detectedVideoUrl = null
          activeSportsPlayback = null
          isHomeActive = true
        }
      )
      return
    }

    // Always open the visible search & sources screen so the user sees the active search
    // and chooses the exact source/provider they want instead of auto-launching silently.
    openMovieSearchScreen(
      query = cleanShow,
      mediaType = if (isMovie) "movie" else "tv",
      source = "trakt_source_picker",
      targetSeason = if (isMovie) 0 else targetSeason,
      targetEpisode = if (isMovie) 0 else targetEp,
      targetIsMovie = isMovie,
      targetResumeMs = resumeSeekMs,
      preservePendingTarget = true
    )
  }

  fun resumeHistoryEntry(entry: HistoryEntry) {
    val targetWatchUrl = entry.url.trim().ifBlank { entry.serverEmbedUrl.trim() }
    val realEntryTitle = TvPreferencesRepository.sanitizeRealMediaTitle(
      rawTitle = entry.title,
      watchUrl = if (targetWatchUrl.startsWith("trakt://", ignoreCase = true)) "" else targetWatchUrl,
      fallbackTitle = lastSearchQuery
    )
    val cleanShowTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(realEntryTitle)
      .ifBlank { realEntryTitle }
      .trim()
    val isSeriesEntry = !TvPreferencesRepository.isLegacyOrObviousMovie(realEntryTitle, targetWatchUrl) &&
      (entry.isSeries || entry.seasonNumber > 0 || entry.episodeNumber > 0)
    val targetSeason = if (isSeriesEntry) entry.seasonNumber.coerceAtLeast(1) else 0
    val targetEpisode = if (isSeriesEntry) entry.episodeNumber.coerceAtLeast(1) else 0

    // Cross-device Trakt /sync/playback entry (no local watchUrl yet): search & pick source cleanly
    if (targetWatchUrl.startsWith("trakt://", ignoreCase = true)) {
      isMovieSearchScreenOpen = false
      isWatchSidePanelOpen = false
      val traktIdNum = targetWatchUrl.substringAfter("trakt://movie/", "")
        .ifBlank { targetWatchUrl.substringAfter("trakt://show/", "").substringBefore("/") }
        .toLongOrNull() ?: 0L
      val estimatedResumeMs = entry.positionMs.coerceAtLeast(0L)
      resolveAndLaunchShowEpisode(
        showTitle = cleanShowTitle.ifBlank { realEntryTitle },
        seasonNumber = if (isSeriesEntry) targetSeason else null,
        episodeNumber = if (isSeriesEntry) targetEpisode else null,
        isMovie = !isSeriesEntry,
        preferredPortal = entry.portal,
        resumeSeekMs = estimatedResumeMs
      )
      return
    }
    val resumeContentKey = TvPreferencesRepository.buildNormalizedContentKey(
      rawTitle = cleanShowTitle.ifBlank { realEntryTitle },
      seasonNumber = if (isSeriesEntry) targetSeason else null,
      episodeNumber = if (isSeriesEntry) targetEpisode else null,
      isSeries = isSeriesEntry
    )
    val resumeHint = repository.getBestResumeHint(resumeContentKey)
    val directEntryPosMs = if (
      entry.positionMs > 15_000L &&
      (entry.durationMs <= 0L || (entry.positionMs.toFloat() / entry.durationMs.toFloat()) < 0.94f)
    ) {
      entry.positionMs
    } else {
      0L
    }
    val hintPosMs = if (resumeHint.positionMs > 15_000L && resumeHint.progressPercent < 94f) {
      resumeHint.positionMs
    } else {
      0L
    }
    val resumeSeekMs = maxOf(directEntryPosMs, hintPosMs)
    val loggedServerName = entry.serverName.ifBlank { "auto" }
    val urlOwner = StreamingPortal.fromUrl(targetWatchUrl)
    val targetPortal = if (StreamingPortal.belongsToPortalDomain(targetWatchUrl, urlOwner)) {
      urlOwner
    } else {
      entry.portal
    }

    val restoredQualityId = TvPreferencesRepository.normalizeQualityId(
      entry.qualityId.ifBlank {
        repository.getShowPreferredQuality(entry.title, portalId = targetPortal.id)
      }.ifBlank {
        if (cleanShowTitle.isNotBlank()) repository.getShowPreferredQuality(cleanShowTitle, portalId = targetPortal.id) else ""
      }.ifBlank {
        repository.getPreferredQuality()
      }
    )
    repository.setPreferredQuality(restoredQualityId)
    AppDiagnosticsLogger.selectedQualityId = restoredQualityId

    AppDiagnosticsLogger.log(
      "Resume",
      "[RESUME_TAP] portal=${targetPortal.id} server=$loggedServerName quality=$restoredQualityId S${targetSeason}E$targetEpisode posMs=$resumeSeekMs url=$targetWatchUrl"
    )
    AppDiagnosticsLogger.recordBreadcrumb(
      context,
      "RESUME_TAP",
      "portal=${targetPortal.id}, server=$loggedServerName, quality=$restoredQualityId, S${if (isSeriesEntry) targetSeason else 0}E$targetEpisode, posMs=$resumeSeekMs"
    )

    isMovieSearchScreenOpen = false
    lastSearchQuery = cleanShowTitle
    isWatchSidePanelOpen = false

    if (targetWatchUrl.isBlank()) {
      SafeToast.show(context, "لا يوجد رابط تشغيل محفوظ لهذا العنصر")
      return
    }

    activePortal = targetPortal
    repository.setActivePortal(targetPortal)

    // True Link-Handover on Phone: when TV Cast is connected, send watchPageUrl immediately
    // WITHOUT opening WebView or starting ExoPlayer on the phone first!
    if (!isTvHardware && connectedCastDevice != null && targetWatchUrl.startsWith("http", ignoreCase = true)) {
      castManager.castWatchLink(
        watchPageUrl = targetWatchUrl,
        portalId = targetPortal.id,
        mediaType = if (isSeriesEntry) "tv" else "movie",
        title = realEntryTitle,
        seriesTitle = cleanShowTitle,
        seasonNumber = targetSeason,
        episodeNumber = targetEpisode,
        preferredServerName = entry.serverName,
        resumePositionMs = resumeSeekMs,
        selectedQuality = restoredQualityId,
        onToast = { msg -> SafeToast.show(context, msg) },
        onCastDispatched = {
          hardDestroyWebView("Link-handover Cast dispatched from Continue Watching")
          playNativeVideoUrl = null
          detectedVideoUrl = null
          activeSportsPlayback = null
          isHomeActive = true
        }
      )
      return
    }

    // Open the player DIRECTLY with full playback memory (portalId, watchUrl, season, episode, serverName/serverIndex, qualityId, positionMs)
    // and strictly NEVER redirect to the search screen (allowAutoPortalRecovery = false).
    navigateTo(
      url = targetWatchUrl,
      portal = targetPortal,
      title = realEntryTitle,
      isGeneralBrowser = false,
      autoScrapeAndLoadEmbed = true,
      selectedSeasonNum = targetSeason,
      selectedEpisodeNum = targetEpisode,
      allowAutoPortalRecovery = false,
      isMovieHint = !isSeriesEntry,
      resumeSeekMs = resumeSeekMs,
      preferredServerName = entry.serverName,
      preferredServerIndex = entry.serverIndex,
      preferredServerEmbedUrl = entry.serverEmbedUrl,
      preferredQualityId = restoredQualityId
    )
  }

  // Strictly keyed on (requestKey, nonce) so Compose recompositions NEVER re-trigger scraping or double-load portals!
  LaunchedEffect(activeEpisodeScrapeRequest?.requestKey, activeEpisodeScrapeRequest?.nonce) {
    val req = activeEpisodeScrapeRequest ?: return@LaunchedEffect
    if (!inFlightScrapeKeyRef.compareAndSet(null, req.requestKey)) {
      if (inFlightScrapeKeyRef.get() == req.requestKey) {
        return@LaunchedEffect
      }
      inFlightScrapeKeyRef.set(req.requestKey)
    }

    fun isRequestStillCurrent(): Boolean {
      val currentReq = activeEpisodeScrapeRequest
      return !isHomeActive &&
        currentReq != null &&
        currentReq.nonce == req.nonce &&
        currentReq.requestKey == req.requestKey
    }

    AppDiagnosticsLogger.recordBreadcrumb(context, "SCRAPE_START", "${req.portal.id}: ${req.targetUrl}")
    try {
      val preResolvedPreferredServerName = req.preferredServerName.trim().ifBlank {
        val preShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(req.titleHint).ifBlank { req.titleHint }
        if (preShowKey.isNotBlank()) {
          repository.getShowPreferredServer(
            showTitle = preShowKey,
            portalId = req.portal.id,
            availableServerNames = null
          )
        } else {
          ""
        }
      }
      val scrapeCeilingMs = 24_000L
      val scraped = withTimeoutOrNull(scrapeCeilingMs) {
        searchService.scrapeSeasonsAndEpisodes(
          pageUrl = req.targetUrl,
          portal = req.portal,
          titleHint = req.titleHint,
          selectedSeasonNumber = req.selectedSeasonNum,
          selectedEpisodeNumber = req.selectedEpisodeNum,
          preferredServerName = preResolvedPreferredServerName,
          preferredServerEmbedUrl = req.preferredServerEmbedUrl
        )
      }
      // Critical race guard: discard stale scrape results if user navigated elsewhere or started a newer request
      if (!isRequestStillCurrent()) {
        AppDiagnosticsLogger.log("Scraper", "Discarded stale scrape result (nonce=${req.nonce}) for ${req.targetUrl}")
        return@LaunchedEffect
      }

      // Auto-recover seamlessly if a saved Continue Watching link timed out or returned zero playable sources!
      if (ContinueWatchingHelper.needsAutoPortalRecovery(scraped, req.allowAutoPortalRecovery, req.titleHint)) {
        AppDiagnosticsLogger.recordBreadcrumb(
          context,
          "SCRAPE_AUTO_RECOVER",
          "timeout=${scraped == null}, portal=${req.portal.id}, title=${req.titleHint}, S${req.selectedSeasonNum}E${req.selectedEpisodeNum}"
        )
        SafeToast.show(
          context,
          "الرابط المحفوظ لا يستجيب — جاري البحث التلقائي عن مصادر جديدة..."
        )
        inFlightScrapeKeyRef.compareAndSet(req.requestKey, null)
        resolveAndLaunchShowEpisode(
          showTitle = req.titleHint,
          seasonNumber = if (req.isMovieHint) null else req.selectedSeasonNum.coerceAtLeast(1),
          episodeNumber = if (req.isMovieHint || req.selectedEpisodeNum <= 0) null else req.selectedEpisodeNum,
          isMovie = req.isMovieHint,
          preferredPortal = req.portal,
          directWatchUrl = "",
          excludeUrl = req.targetUrl
        )
        return@LaunchedEffect
      }

      if (scraped == null) {
        AppDiagnosticsLogger.recordBreadcrumb(context, "SCRAPE_TIMEOUT", "${req.portal.id}: ${req.targetUrl}")
        isScrapingSeries = false
        if (req.portal != StreamingPortal.AKWAM && req.preferredServerEmbedUrl.startsWith("http")) {
          activeServerName = req.preferredServerName.ifBlank { "سيرفر محفوظ" }
          AppDiagnosticsLogger.activeServerName = activeServerName
          loadServerIntoWebView(
            targetWebView = webViewRef,
            targetServerUrl = req.preferredServerEmbedUrl,
            isDirectEmbed = true,
            portalRefererPageUrl = req.targetUrl.ifBlank { req.portal.homeUrl },
            resetNativePlayer = true
          )
        } else {
          webViewStatusBannerMessage = "المصدر غير متاح حاليا"
          SafeToast.show(
            context,
            "المصدر غير متاح حاليا",
            isLong = true
          )
        }
        return@LaunchedEffect
      }

      lastResolvedScrapeKeyRef.set(req.requestKey)
      val prevBaseTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(seriesStructure.seriesTitle)
        .lowercase().replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ").trim()
      val newBaseTitle = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
        scraped.seriesTitle.ifBlank { req.titleHint }
      ).lowercase().replace(Regex("[^a-z0-9\\u0621-\\u064A]+"), " ").trim()
      val isSameShow = prevBaseTitle.isNotBlank() &&
        newBaseTitle.isNotBlank() &&
        (prevBaseTitle == newBaseTitle || prevBaseTitle.contains(newBaseTitle) || newBaseTitle.contains(prevBaseTitle))

      val mergedSeasons = if (isSameShow && seriesStructure.seasons.size > 1 && scraped.seasons.isNotEmpty()) {
        val byNum = linkedMapOf<Int, ScrapedSeasonItem>()
        for (oldSeason in seriesStructure.seasons) {
          if (StreamingPortal.belongsToPortalDomain(oldSeason.url, req.portal)) {
            byNum[oldSeason.seasonNumber] = oldSeason
          }
        }
        for (freshSeason in scraped.seasons) {
          val existing = byNum[freshSeason.seasonNumber]
          val freshIsOverview = freshSeason.url.contains("/series/", ignoreCase = true) ||
            freshSeason.url.contains("/season/", ignoreCase = true) ||
            freshSeason.url.contains("/serie/", ignoreCase = true) ||
            (freshSeason.url.contains("/anime/", ignoreCase = true) && !freshSeason.url.contains("/watch/", ignoreCase = true))
          val existingIsOverview = existing?.url?.let {
            it.contains("/series/", ignoreCase = true) ||
              it.contains("/season/", ignoreCase = true) ||
              it.contains("/serie/", ignoreCase = true) ||
              (it.contains("/anime/", ignoreCase = true) && !it.contains("/watch/", ignoreCase = true))
          } ?: false
          if (existing == null || freshIsOverview || !existingIsOverview) {
            byNum[freshSeason.seasonNumber] = freshSeason
          }
        }
        byNum.values.sortedBy { it.seasonNumber }
      } else {
        scraped.seasons
      }

      // Preserve full season episode list when scraping an individual episode page (e.g. Akwam /episode/ pages that only list 2 prev/next neighbor links)
      val mergedEpisodes = if (
        isSameShow &&
        seriesStructure.selectedSeasonNumber == scraped.selectedSeasonNumber &&
        seriesStructure.episodes.size > scraped.episodes.size
      ) {
        val byEpNum = linkedMapOf<Int, ScrapedEpisodeItem>()
        for (oldEp in seriesStructure.episodes) {
          if (StreamingPortal.belongsToPortalDomain(oldEp.url, req.portal)) {
            byEpNum[oldEp.episodeNumber] = oldEp
          }
        }
        for (freshEp in scraped.episodes) {
          byEpNum[freshEp.episodeNumber] = freshEp
        }
        if (byEpNum.size > scraped.episodes.size) {
          byEpNum.values.sortedBy { it.episodeNumber }
        } else {
          scraped.episodes
        }
      } else {
        scraped.episodes
      }

      val isExplicitMovieScrape = req.isMovieHint ||
        req.targetUrl.contains("/movie/", ignoreCase = true) ||
        req.targetUrl.contains("/movies/", ignoreCase = true) ||
        req.targetUrl.contains("/film/", ignoreCase = true) ||
        req.targetUrl.contains("فيلم") ||
        req.titleHint.contains("فيلم") ||
        scraped.seriesTitle.contains("فيلم")
      val hasZeroStructure = mergedSeasons.isEmpty() && mergedEpisodes.isEmpty()
      val effectiveEpNum = if (isExplicitMovieScrape || (hasZeroStructure && !scraped.isSeries && req.selectedEpisodeNum <= 0)) {
        0
      } else if (scraped.currentEpisodeNumber > 0) {
        scraped.currentEpisodeNumber
      } else if (req.selectedEpisodeNum > 0) {
        req.selectedEpisodeNum
      } else {
        searchService.extractEpisodeNumberFromText(req.targetUrl) ?: 0
      }
      val effectiveIsSeries = !isExplicitMovieScrape && (scraped.isSeries || effectiveEpNum > 0 || mergedEpisodes.isNotEmpty())
      val effectiveSeasonNum = if (!effectiveIsSeries) {
        0
      } else if (scraped.selectedSeasonNumber > 0) {
        scraped.selectedSeasonNumber
      } else if (req.selectedSeasonNum > 0) {
        req.selectedSeasonNum
      } else {
        1
      }
      val mergedNextEpisode = if (effectiveIsSeries && mergedEpisodes.isNotEmpty() && effectiveEpNum > 0) {
        mergedEpisodes.firstOrNull { it.episodeNumber == effectiveEpNum + 1 } ?: scraped.nextEpisode
      } else {
        null
      }

      seriesStructure = scraped.copy(
        isSeries = effectiveIsSeries,
        selectedSeasonNumber = effectiveSeasonNum,
        currentSeason = effectiveSeasonNum,
        currentEpisodeNumber = effectiveEpNum,
        seasons = if (mergedSeasons.size > scraped.seasons.size) mergedSeasons else scraped.seasons,
        episodes = mergedEpisodes,
        nextEpisode = mergedNextEpisode
      )
      isScrapingSeries = false

      AppDiagnosticsLogger.recordBreadcrumb(
        context,
        "SCRAPE_DONE",
        "seasons=${seriesStructure.seasons.size}, activeS=${seriesStructure.selectedSeasonNumber}, eps=${seriesStructure.episodes.size}, servers=${scraped.watchServers.size}, direct=${scraped.directStreamUrl.isNotBlank()}"
      )

      if (scraped.detectedQualities.isNotEmpty()) {
        mergeDetectedQualities(scraped.detectedQualities)
      }

      val resolvedPortalWatchUrl = if (req.portal == StreamingPortal.AKWAM) {
        scraped.bestCleanPlayerUrl.ifBlank { req.targetUrl }
      } else {
        scraped.watchServers.firstOrNull { !it.isDirectEmbed }?.embedUrl ?: req.targetUrl
      }
      val canonicalTitle = TvPreferencesRepository.sanitizeRealMediaTitle(
        rawTitle = scraped.seriesTitle.ifBlank { req.titleHint.ifBlank { pageTitle } },
        watchUrl = resolvedPortalWatchUrl,
        fallbackTitle = req.titleHint.ifBlank { lastSearchQuery }
      )
      if (canonicalTitle.isNotBlank() && !TvPreferencesRepository.isGenericPortalOrAppTitle(canonicalTitle)) {
        val epBadgeSuffix = if (effectiveIsSeries && effectiveEpNum > 0) {
          " S%02dE%02d".format(java.util.Locale.US, effectiveSeasonNum, effectiveEpNum)
        } else {
          ""
        }
        pageTitle = if (
          epBadgeSuffix.isNotBlank() &&
          !canonicalTitle.contains(Regex("""\bS0*\d+\s*E0*\d+\b""", RegexOption.IGNORE_CASE))
        ) {
          "$canonicalTitle$epBadgeSuffix"
        } else {
          canonicalTitle
        }
      }
      if (!StreamingPortal.isEmbedIframeUrl(resolvedPortalWatchUrl)) {
        activeWatchPageUrl = resolvedPortalWatchUrl
        repository.addHistory(
          title = canonicalTitle,
          url = resolvedPortalWatchUrl,
          portal = req.portal,
          seasonNumber = if (effectiveIsSeries) effectiveSeasonNum else 0,
          episodeNumber = if (effectiveIsSeries) effectiveEpNum else 0,
          isSeries = effectiveIsSeries,
          serverName = req.preferredServerName,
          serverIndex = req.preferredServerIndex,
          serverEmbedUrl = req.preferredServerEmbedUrl,
          qualityId = req.preferredQualityId.ifBlank { currentVideoQuality },
          positionMs = pendingWebResumeSeekMs
        )
      }

      val rememberedShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
        canonicalTitle.ifBlank { req.titleHint.ifBlank { pageTitle } }
      ).ifBlank { canonicalTitle.ifBlank { req.titleHint } }
      val savedShowQualityId = req.preferredQualityId.takeIf { it.isNotBlank() }
        ?: if (rememberedShowKey.isNotBlank()) {
          repository.getShowPreferredQuality(rememberedShowKey, portalId = req.portal.id).takeIf { it.isNotBlank() }
        } else {
          null
        }
      val availablePortalServerNames = scraped.watchServers.map { it.name }.filter { it.isNotBlank() }
      val rawPortalSavedServer = req.preferredServerName.trim().ifBlank {
        if (rememberedShowKey.isNotBlank()) {
          repository.getShowPreferredServer(
            showTitle = rememberedShowKey,
            portalId = req.portal.id,
            availableServerNames = availablePortalServerNames
          )
        } else {
          ""
        }
      }
      val rawSavedServerForLog = req.preferredServerName.trim().ifBlank {
        if (rememberedShowKey.isNotBlank()) {
          repository.getShowPreferredServer(
            showTitle = rememberedShowKey,
            portalId = req.portal.id,
            availableServerNames = null
          ).ifBlank { rawPortalSavedServer }
        } else {
          ""
        }
      }
      // Strictly ignore any saved server name that does not exist in the current portal's server list.
      val savedShowServerName = rawPortalSavedServer.takeIf { saved ->
        saved.isNotBlank() && availablePortalServerNames.any { it.equals(saved, ignoreCase = true) }
      }.orEmpty()

      var serverScopeLogged = false
      fun logServerScopeOnce(appliedSavedServerName: String) {
        if (!serverScopeLogged) {
          serverScopeLogged = true
          AppDiagnosticsLogger.log(
            "ServerScope",
            "[ServerScope] portal=${req.portal.id} saved=${rawSavedServerForLog.ifBlank { "none" }} applied=${appliedSavedServerName.trim().ifBlank { "none" }}"
          )
        }
      }

      val isPrimaryAdaptiveManifest = isLikelyMasterPlaylistUrl(scraped.directStreamUrl) ||
        scraped.directStreamUrl.contains(".m3u8", ignoreCase = true) ||
        scraped.directStreamUrl.contains(".mpd", ignoreCase = true) ||
        scraped.directStreamUrl.contains(".urlset", ignoreCase = true)
      val preferredQualityStreamUrl = if (!isPrimaryAdaptiveManifest) {
        savedShowQualityId?.let { qId ->
          scraped.detectedQualities.firstOrNull { it.id.equals(qId, ignoreCase = true) }?.streamUrl
        }?.takeIf { it.isNotBlank() }
      } else {
        null
      }

      // Match saved server strictly within this portal's scraped server list.
      val preferredMemoryServer = scraped.watchServers.firstOrNull { srv ->
        (req.preferredServerEmbedUrl.isNotBlank() && srv.embedUrl.equals(req.preferredServerEmbedUrl, ignoreCase = true)) ||
          (savedShowServerName.isNotBlank() && srv.name.equals(savedShowServerName, ignoreCase = true))
      } ?: req.preferredServerIndex.takeIf { it in scraped.watchServers.indices }?.let { idx ->
        scraped.watchServers[idx]
      }

      val shouldShowPrePlaySheet = req.showPrePlayQualitySheet && req.portal != StreamingPortal.WATCH_SERIES
      val preferredServerDiffersFromDirect = preferredMemoryServer != null &&
        scraped.bestCleanPlayerUrl.isNotBlank() &&
        !preferredMemoryServer.embedUrl.equals(scraped.bestCleanPlayerUrl, ignoreCase = true) &&
        !preferredMemoryServer.embedUrl.equals(scraped.directStreamUrl, ignoreCase = true) &&
        !preferredMemoryServer.embedUrl.equals(scraped.directStreamReferer, ignoreCase = true)

      // If the scraper resolved a direct .m3u8 / .mp4 stream URL matching the target server, launch NativeTvExoPlayer (or Pre-Play Quality Sheet)!
      if (scraped.directStreamUrl.isNotBlank() && !preferredServerDiffersFromDirect) {
        var chosenDirectUrl = preferredQualityStreamUrl
          ?: selectPreferredDirectStreamUrl(scraped.directStreamUrl, scraped.detectedQualities, req.portal)
        val streamReferer = scraped.directStreamReferer.ifBlank {
          if (req.portal == StreamingPortal.AKWAM) {
            "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
          } else {
            scraped.bestCleanPlayerUrl.ifBlank { resolvedPortalWatchUrl }
          }
        }
        val streamOrigin = scraped.directStreamOrigin
        var effectiveQualities = scraped.detectedQualities
        if (chosenDirectUrl.isNotBlank() && isLikelySingleVariantChildPlaylistUrl(chosenDirectUrl)) {
          val upgradedMaster = searchService.resolveMasterPlaylistUrl(
            m3u8Url = chosenDirectUrl,
            refererUrl = streamReferer,
            userAgentOverride = desktopChromeUa,
            blockedMediaKeys = failedMediaKeys.toSet()
          )
          if (upgradedMaster.isNotBlank() && upgradedMaster != chosenDirectUrl && !isNativeStreamFailed(upgradedMaster)) {
            chosenDirectUrl = upgradedMaster
            val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, streamReferer, desktopChromeUa)
            if (masterQuals.isNotEmpty()) {
              effectiveQualities = masterQuals
              mergeDetectedQualities(masterQuals)
            }
          }
        }
        val bestServer = preferredMemoryServer
          ?: scraped.watchServers.firstOrNull { it.embedUrl == chosenDirectUrl || it.embedUrl == scraped.bestCleanPlayerUrl }
          ?: scraped.watchServers.firstOrNull()
        val bestServerIdx = if (bestServer != null) scraped.watchServers.indexOf(bestServer) else -1
        val appliedSavedName = if (preferredMemoryServer != null && bestServer == preferredMemoryServer) {
          preferredMemoryServer.name
        } else {
          ""
        }
        logServerScopeOnce(appliedSavedName)
        activeServerName = bestServer?.name ?: if (req.portal == StreamingPortal.AKWAM) {
          "أكوام مباشر • 720p"
        } else {
          "سيرفر مباشر"
        }
        AppDiagnosticsLogger.activeServerName = activeServerName
        activeEmbedRefererUrl = streamReferer
        detectedVideoUrl = chosenDirectUrl
        detectedVideoHeaders = buildSourceBoundHeaders(
          refererUrl = streamReferer,
          userAgent = desktopChromeUa,
          explicitOrigin = streamOrigin
        )
        repository.updateHistoryPlaybackMemory(
          watchUrl = resolvedPortalWatchUrl,
          portal = req.portal,
          title = canonicalTitle,
          seasonNumber = if (scraped.isSeries) scraped.selectedSeasonNumber else 0,
          episodeNumber = if (scraped.isSeries) scraped.currentEpisodeNumber else 0,
          isSeries = scraped.isSeries,
          serverName = activeServerName,
          serverIndex = bestServerIdx,
          serverEmbedUrl = bestServer?.embedUrl ?: chosenDirectUrl,
          qualityId = savedShowQualityId ?: currentVideoQuality,
          positionMs = pendingWebResumeSeekMs
        )
        if (preferNativePlayer || req.portal == StreamingPortal.AKWAM) {
          if (shouldShowPrePlaySheet) {
            openPrePlayQualitySheet(
              title = pageTitle.ifBlank { canonicalTitle },
              portal = req.portal,
              serverName = activeServerName,
              streamUrl = chosenDirectUrl,
              refererUrl = streamReferer,
              originUrl = streamOrigin,
              watchPageUrl = resolvedPortalWatchUrl,
              showKey = rememberedShowKey,
              initialQualities = effectiveQualities,
              initialSelectedQualityId = savedShowQualityId ?: currentVideoQuality
            )
          } else {
            hardDestroyWebView("Direct stream resolved by scraper")
            playNativeVideoUrl = chosenDirectUrl
          }
        }
      } else if (req.portal == StreamingPortal.AKWAM) {
        logServerScopeOnce("")
        // Strictly NO WebView for Akwam: show clear Arabic status message when episode/season is missing or source is down
        hardDestroyWebView("Akwam is direct-ExoPlayer only (no WebView)")
        val rawAkwamStatus = SearchAndSubtitlesService.lastAkwamStatusMessage?.trim().orEmpty()
        val akwamStatus = when {
          rawAkwamStatus.isBlank() -> "المصدر غير متاح حاليا"
          rawAkwamStatus.contains("المصدر غير متاح حاليا") -> rawAkwamStatus
          else -> "المصدر غير متاح حاليا ($rawAkwamStatus)"
        }
        webViewStatusBannerMessage = akwamStatus
        SafeToast.show(context, akwamStatus, isLong = true)
      }

      // Only mount & load the embed server into WebView if the scraper did NOT resolve a direct stream (and NEVER for Akwam)!
      if (req.portal != StreamingPortal.AKWAM && req.autoLoadBestEmbed && (scraped.bestCleanPlayerUrl.isNotBlank() || preferredMemoryServer != null)) {
        val healthyServers = scraped.watchServers.filterNot {
          SearchAndSubtitlesService.isServerCircuitOpen(it.embedUrl, it.name)
        }
        val candidatePool = healthyServers.ifEmpty { scraped.watchServers }
        val rememberedServer = preferredMemoryServer?.takeIf {
          it.embedUrl.isNotBlank() && !SearchAndSubtitlesService.isServerCircuitOpen(it.embedUrl, it.name)
        } ?: savedShowServerName.takeIf { it.isNotBlank() }?.let { savedName ->
          candidatePool.firstOrNull { it.name.equals(savedName, ignoreCase = true) && it.embedUrl.isNotBlank() }
        }
        val bestServer = rememberedServer
          ?: candidatePool.firstOrNull { it.embedUrl == scraped.bestCleanPlayerUrl }
          ?: candidatePool.firstOrNull { it.embedUrl.isNotBlank() }
          ?: scraped.watchServers.firstOrNull { it.embedUrl == scraped.bestCleanPlayerUrl }
        val chosenServerUrl = bestServer?.embedUrl?.takeIf { it.isNotBlank() } ?: scraped.bestCleanPlayerUrl
        val chosenServerIdx = if (bestServer != null) scraped.watchServers.indexOf(bestServer) else -1
        val isDirect = bestServer?.isDirectEmbed ?: (chosenServerUrl != resolvedPortalWatchUrl)
        val resolvedName = bestServer?.name ?: "تلقائي"
        logServerScopeOnce(rememberedServer?.name.orEmpty())
        activeServerName = resolvedName
        AppDiagnosticsLogger.activeServerName = resolvedName
        repository.updateHistoryPlaybackMemory(
          watchUrl = resolvedPortalWatchUrl,
          portal = req.portal,
          title = canonicalTitle,
          seasonNumber = if (scraped.isSeries) scraped.selectedSeasonNumber else 0,
          episodeNumber = if (scraped.isSeries) scraped.currentEpisodeNumber else 0,
          isSeries = scraped.isSeries,
          serverName = resolvedName,
          serverIndex = chosenServerIdx,
          serverEmbedUrl = chosenServerUrl,
          qualityId = savedShowQualityId ?: currentVideoQuality,
          positionMs = pendingWebResumeSeekMs
        )
        if (scraped.directStreamUrl.isBlank() || preferredServerDiffersFromDirect) {
          if (preferredServerDiffersFromDirect && scraped.directStreamUrl.isNotBlank()) {
            SearchAndSubtitlesService.extractCanonicalMediaKey(scraped.directStreamUrl)
              .takeIf { it.isNotBlank() }
              ?.let { blockedWatchPageDefaultMediaKeys.add(it) }
          }
          if (chosenServerUrl.startsWith("topcinema-ajax://")) {
            val resolution = searchService.extractDirectStreamFromServer(
              embedUrl = chosenServerUrl,
              refererUrl = resolvedPortalWatchUrl
            )
            if (resolution.primaryStreamUrl.isNotBlank() && preferNativePlayer) {
              var chosenDirect = selectPreferredDirectStreamUrl(resolution.primaryStreamUrl, resolution.detectedQualities, req.portal)
              activeEmbedRefererUrl = resolution.refererUrl.ifBlank { chosenServerUrl }
              var resolvedQuals = resolution.detectedQualities
              if (chosenDirect.isNotBlank() && isLikelySingleVariantChildPlaylistUrl(chosenDirect)) {
                val upgradedMaster = searchService.resolveMasterPlaylistUrl(
                  m3u8Url = chosenDirect,
                  refererUrl = activeEmbedRefererUrl,
                  userAgentOverride = desktopChromeUa,
                  blockedMediaKeys = failedMediaKeys.toSet()
                )
                if (upgradedMaster.isNotBlank() && upgradedMaster != chosenDirect && !isNativeStreamFailed(upgradedMaster)) {
                  chosenDirect = upgradedMaster
                  val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, activeEmbedRefererUrl, desktopChromeUa)
                  if (masterQuals.isNotEmpty()) resolvedQuals = masterQuals
                }
              }
              detectedVideoUrl = chosenDirect
              detectedVideoHeaders = buildSourceBoundHeaders(
                refererUrl = activeEmbedRefererUrl,
                userAgent = desktopChromeUa,
                explicitOrigin = resolution.originUrl
              )
              if (resolvedQuals.isNotEmpty()) {
                mergeDetectedQualities(resolvedQuals)
              }
              webViewStatusBannerMessage = null
              if (shouldShowPrePlaySheet) {
                openPrePlayQualitySheet(
                  title = pageTitle.ifBlank { canonicalTitle },
                  portal = req.portal,
                  serverName = resolvedName,
                  streamUrl = chosenDirect,
                  refererUrl = activeEmbedRefererUrl,
                  originUrl = resolution.originUrl,
                  watchPageUrl = resolvedPortalWatchUrl,
                  showKey = rememberedShowKey,
                  initialQualities = resolvedQuals,
                  initialSelectedQualityId = savedShowQualityId ?: currentVideoQuality
                )
              } else {
                hardDestroyWebView("Saved TopCinema server resolved direct stream")
                playNativeVideoUrl = chosenDirect
              }
            } else {
              val resolvedEmbedTarget = resolution.refererUrl.takeIf {
                it.startsWith("http", ignoreCase = true) && it.trimEnd('/') != resolvedPortalWatchUrl.trimEnd('/')
              }
              if (resolvedEmbedTarget != null) {
                pendingTopCinemaServerClick = null
                webViewStatusBannerMessage = null
                loadServerIntoWebView(
                  targetWebView = webViewRef,
                  targetServerUrl = resolvedEmbedTarget,
                  isDirectEmbed = true,
                  portalRefererPageUrl = resolvedPortalWatchUrl,
                  resetNativePlayer = true
                )
              } else {
                val srvNum = chosenServerUrl.removePrefix("topcinema-ajax://").split("|").getOrNull(2).orEmpty()
                pendingTopCinemaServerClick = if (srvNum.isNotBlank()) srvNum to resolvedName else null
                webViewStatusBannerMessage = null
                loadServerIntoWebView(
                  targetWebView = webViewRef,
                  targetServerUrl = resolvedPortalWatchUrl,
                  isDirectEmbed = false,
                  portalRefererPageUrl = resolvedPortalWatchUrl,
                  resetNativePlayer = true
                )
              }
            }
          } else {
            pendingTopCinemaServerClick = null
            webViewStatusBannerMessage = null
            loadServerIntoWebView(
              targetWebView = webViewRef,
              targetServerUrl = chosenServerUrl,
              isDirectEmbed = isDirect,
              portalRefererPageUrl = resolvedPortalWatchUrl,
              resetNativePlayer = true
            )
          }
        } else {
          currentUrl = chosenServerUrl
          isCurrentUrlDirectEmbed = isDirect
        }
      } else if (req.portal != StreamingPortal.AKWAM &&
        scraped.directStreamUrl.isBlank() &&
        scraped.watchServers.isEmpty() &&
        scraped.bestCleanPlayerUrl.isBlank()
      ) {
        logServerScopeOnce("")
        if (req.preferredServerEmbedUrl.startsWith("http")) {
          activeServerName = "سيرفر محفوظ"
          AppDiagnosticsLogger.activeServerName = activeServerName
          loadServerIntoWebView(
            targetWebView = webViewRef,
            targetServerUrl = req.preferredServerEmbedUrl,
            isDirectEmbed = true,
            portalRefererPageUrl = resolvedPortalWatchUrl,
            resetNativePlayer = true
          )
        } else {
          webViewStatusBannerMessage = "المصدر غير متاح حاليا"
          SafeToast.show(context, "المصدر غير متاح حاليا", isLong = true)
        }
      }
    } catch (t: Throwable) {
      if (isRequestStillCurrent()) {
        AppDiagnosticsLogger.log("Scraper", "Episode scrape failed safely: ${t.message}", isError = true)
        webViewStatusBannerMessage = "المصدر غير متاح حاليا"
        SafeToast.show(context, "المصدر غير متاح حاليا", isLong = true)
      }
    } finally {
      inFlightScrapeKeyRef.compareAndSet(req.requestKey, null)
      if (activeEpisodeScrapeRequest?.nonce == req.nonce) {
        isScrapingSeries = false
      }
    }
  }

  fun decodeUrlSafely(raw: String): String {
    return try {
      URLDecoder.decode(raw, "UTF-8")
    } catch (_: Exception) {
      raw
    }
  }

  fun normalizePortalUrlForCompare(raw: String): String {
    return decodeUrlSafely(raw)
      .trim()
      .lowercase()
      .removeSuffix("/")
      .removeSuffix("/watch")
      .removeSuffix("/")
  }

  fun extractEpisodeNumberFromText(raw: String): Int? {
    if (raw.isBlank()) return null
    val decoded = decodeUrlSafely(raw)
    val tvPathMatch = Regex("/(?:tv|series)/(?:[^/]+/)?\\d+/(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
      .find(decoded)
    if (tvPathMatch != null) {
      return tvPathMatch.groupValues[2].toIntOrNull()
    }
    val seMatch = Regex("\\bS0*\\d{1,2}\\s*E0*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
      .findAll(decoded)
      .lastOrNull()
    if (seMatch != null) {
      return seMatch.groupValues[1].toIntOrNull()
    }
    val xMatch = Regex("\\b0*\\d{1,2}x0*(\\d{1,3})\\b", RegexOption.IGNORE_CASE)
      .findAll(decoded)
      .lastOrNull()
    if (xMatch != null) {
      return xMatch.groupValues[1].toIntOrNull()
    }
    val arabicMatch = Regex("(?:الحلق[ةه]|حلق[ةه])[\\s\\-:_]*(\\d{1,4})")
      .findAll(decoded)
      .lastOrNull()
    if (arabicMatch != null) {
      return arabicMatch.groupValues[1].toIntOrNull()
    }
    val englishMatch = Regex("(?:^|[\\s\\-_/])(?:episode|ep|halka)[\\s\\-:_]*(\\d{1,4})(?:[\\s\\-_/]|$)", RegexOption.IGNORE_CASE)
      .findAll(decoded)
      .lastOrNull()
    if (englishMatch != null) {
      return englishMatch.groupValues[1].toIntOrNull()
    }
    return null
  }

  fun resolveNextEpisode(): ScrapedEpisodeItem? {
    if (isGeneralBrowserSession) return null
    val isSeriesContent = seriesStructure.isSeries ||
      seriesStructure.episodes.isNotEmpty() ||
      standardizedMediaInfo.isSeries ||
      (standardizedMediaInfo.episodeNumber ?: 0) > 0
    if (!isSeriesContent) return null

    val currentWatchUrl = activeWatchPageUrl.ifBlank { currentUrl }
    val normalizedCurrent = normalizePortalUrlForCompare(currentWatchUrl)
    val currentSeason = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
    val currentEpNum = extractEpisodeNumberFromText(activeEmbedRefererUrl)
      ?: extractEpisodeNumberFromText(currentWatchUrl)
      ?: standardizedMediaInfo.episodeNumber
      ?: seriesStructure.currentEpisodeNumber.takeIf { it > 0 && seriesStructure.isSeries }
      ?: extractEpisodeNumberFromText(pageTitle)

    // 1. Next episode in scraped episode list for current season (highest accuracy)
    val sortedEpisodes = seriesStructure.episodes.sortedBy { it.episodeNumber }
    val currentIndex = if (sortedEpisodes.isNotEmpty()) {
      sortedEpisodes.indexOfFirst { ep ->
        val normEp = normalizePortalUrlForCompare(ep.url)
        (normEp.isNotBlank() && normEp == normalizedCurrent) ||
          (currentEpNum != null && ep.episodeNumber == currentEpNum)
      }
    } else -1

    if (sortedEpisodes.isNotEmpty()) {
      if (currentIndex in 0 until sortedEpisodes.lastIndex) {
        return sortedEpisodes[currentIndex + 1]
      }
      if (currentEpNum != null) {
        val nextByNumber = sortedEpisodes.firstOrNull { it.episodeNumber > currentEpNum }
        if (nextByNumber != null) return nextByNumber
      }
    }

    // 2. Direct nextEpisode detected by scraper (must differ from current episode)
    seriesStructure.nextEpisode?.let { directNext ->
      val normalizedNext = normalizePortalUrlForCompare(directNext.url)
      if (directNext.url.isNotBlank() &&
          normalizedNext != normalizedCurrent &&
          (currentEpNum == null || directNext.episodeNumber > currentEpNum)
      ) {
        return directNext
      }
    }

    // 3. Fallback to first episode of next season if available
    if (seriesStructure.seasons.isNotEmpty()) {
      val nextSeason = seriesStructure.seasons.firstOrNull { it.seasonNumber == currentSeason + 1 }
      val maxEpInSeason = sortedEpisodes.maxOfOrNull { it.episodeNumber }
      val isAtEndOfCurrentSeason = maxEpInSeason == null ||
        (currentEpNum != null && currentEpNum >= maxEpInSeason) ||
        (sortedEpisodes.isNotEmpty() && currentIndex == sortedEpisodes.lastIndex)
      if (nextSeason != null && isAtEndOfCurrentSeason && nextSeason.url.isNotBlank()) {
        return ScrapedEpisodeItem(
          episodeNumber = 1,
          title = "الموسم ${nextSeason.seasonNumber} - الحلقة 1",
          url = nextSeason.url,
          seasonNumber = nextSeason.seasonNumber
        )
      }
    }

    // 4. Smart URL synthesis when episode list was not scraped on watch page
    val lowerTitleAndUrl = (decodeUrlSafely(currentWatchUrl) + " " + pageTitle).lowercase()
    val isMarkedFinalEpisode = lowerTitleAndUrl.contains("الاخيرة") ||
      lowerTitleAndUrl.contains("الأخيرة") ||
      lowerTitleAndUrl.contains("الاخيره") ||
      lowerTitleAndUrl.contains("الأخيره")
    if (sortedEpisodes.isEmpty() && !isMarkedFinalEpisode && currentEpNum != null && currentEpNum > 0) {
      val nextEpNum = currentEpNum + 1
      val decodedUrl = decodeUrlSafely(currentWatchUrl)
      val tvPathRegex = Regex("(/(?:tv|series)/(?:[^/]+/)?\\d+/\\d+/)(\\d+)", RegexOption.IGNORE_CASE)
      val tvMatch = tvPathRegex.find(decodedUrl)
      if (tvMatch != null) {
        val synthesizedUrl = decodedUrl.replaceRange(tvMatch.range, "${tvMatch.groupValues[1]}$nextEpNum")
        return ScrapedEpisodeItem(
          episodeNumber = nextEpNum,
          title = "الحلقة $nextEpNum",
          url = synthesizedUrl,
          seasonNumber = currentSeason
        )
      }
      val arabicUrlRegex = Regex("(الحلق[ةه]-?)(\\d+)")
      val arabicMatch = arabicUrlRegex.find(decodedUrl)
      if (arabicMatch != null) {
        val replaced = decodedUrl.replaceRange(arabicMatch.range, "${arabicMatch.groupValues[1]}$nextEpNum")
        val reEncoded = android.net.Uri.encode(replaced, ":/?#[]@!$&'()*+,;=-._~%")
        return ScrapedEpisodeItem(
          episodeNumber = nextEpNum,
          title = "الحلقة $nextEpNum",
          url = reEncoded,
          seasonNumber = currentSeason
        )
      }
      val englishUrlRegex = Regex("((?:episode|ep|halka)[-_]?)(\\d+)", RegexOption.IGNORE_CASE)
      val englishMatch = englishUrlRegex.find(decodedUrl)
      if (englishMatch != null) {
        val replaced = decodedUrl.replaceRange(englishMatch.range, "${englishMatch.groupValues[1]}$nextEpNum")
        return ScrapedEpisodeItem(
          episodeNumber = nextEpNum,
          title = "الحلقة $nextEpNum",
          url = replaced,
          seasonNumber = currentSeason
        )
      }
    }

    return null
  }

  // Backed by derivedStateOf so movablePlayerBox (movableContentOf) ALWAYS receives the live next episode!
  val nextEpisodeItem by remember {
    derivedStateOf {
      resolveNextEpisode()
    }
  }

  fun buildCleanEpisodeNavTitle(seasonNum: Int, episodeNum: Int, fallbackEpTitle: String): String {
    val pureShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
      standardizedMediaInfo.cleanTitle.ifBlank {
        seriesStructure.seriesTitle.ifBlank { lastSearchQuery.ifBlank { pageTitle } }
      }
    )
    val s = seasonNum.coerceAtLeast(1).toString().padStart(2, '0')
    val e = episodeNum.coerceAtLeast(1).toString().padStart(2, '0')
    return if (pureShow.isNotBlank()) "$pureShow S${s}E${e}" else fallbackEpTitle
  }

  /**
   * Immediately marks the currently playing episode or movie as watched on Trakt (with deduplication per session key)
   * and triggers an immediate Trakt account sync whenever playback reaches >= 90%, finishes, or auto-advances.
   */
  fun markCurrentPlayingMediaWatchedOnTraktNow(reason: String, showToast: Boolean = true) {
    if (isGeneralBrowserSession) return
    val currentWatchUrlForKey = activeWatchPageUrl.ifBlank { currentUrl }
    val resolvedEpNum = (
      extractEpisodeNumberFromText(activeEmbedRefererUrl)
        ?: extractEpisodeNumberFromText(currentWatchUrlForKey)
        ?: standardizedMediaInfo.episodeNumber
        ?: seriesStructure.currentEpisodeNumber.takeIf { it > 0 }
        ?: extractEpisodeNumberFromText(pageTitle)
        ?: 0
      ).coerceAtLeast(0)
    val resolvedSeasonNum = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
    val rawTitle = seriesStructure.seriesTitle.ifBlank {
      standardizedMediaInfo.cleanTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } }
    }
    val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
      standardizedMediaInfo.cleanTitle.ifBlank { rawTitle }
    ).ifBlank { rawTitle }.trim()
    if (cleanShow.isBlank()) return

    val sessionKey = "${cleanShow.lowercase()}|s${if (resolvedEpNum > 0) resolvedSeasonNum else 0}e$resolvedEpNum"
    if (!autoMarkedWatchedSessionKeysRef.add(sessionKey)) {
      return
    }
    val aliases = listOf(
      seriesStructure.seriesTitle,
      standardizedMediaInfo.cleanTitle,
      lastSearchQuery,
      pendingSourcePickShowTitle,
      pageTitle
    )
    AppDiagnosticsLogger.log(
      "AutoWatched85",
      "Marking watched immediately ($reason): title='$cleanShow' S${if (resolvedEpNum > 0) resolvedSeasonNum else 0}E$resolvedEpNum"
    )
    if (resolvedEpNum > 0) {
      syncPlayerEpisodeWithTrakt(
        showTitle = cleanShow,
        seasonNumber = resolvedSeasonNum,
        episodeNumber = resolvedEpNum,
        markWatched = true,
        useScrobbleStop = true,
        showToast = showToast,
        extraAliases = aliases
      )
      val nextForHist = nextEpisodeItem
      if (nextForHist != null) {
        repository.advanceHistoryToNextEpisode(
          showTitle = cleanShow,
          currentSeason = resolvedSeasonNum,
          currentEpisode = resolvedEpNum,
          nextSeason = nextForHist.seasonNumber,
          nextEpisode = nextForHist.episodeNumber,
          nextEpUrl = nextForHist.url,
          portal = activePortal
        )
      }
    } else {
      sendPlayerScrobbleToTrakt(
        showTitle = cleanShow,
        seasonNumber = 0,
        episodeNumber = 0,
        action = "stop",
        progressPercent = 100f,
        extraAliases = aliases
      )
      repository.removeMovieFromContinueWatching(cleanShow, currentWatchUrlForKey)
    }
  }

  fun playNextEpisodeAutomatically(nextEp: ScrapedEpisodeItem) {
    if (nextEp.url.isBlank()) {
      webViewStatusBannerMessage = "المصدر غير متاح حاليا"
      SafeToast.show(context, "المصدر غير متاح حاليا", isLong = true)
      return
    }
    // Always ensure the finishing episode is marked watched and synced on Trakt BEFORE advancing to nextEp
    markCurrentPlayingMediaWatchedOnTraktNow(reason = "auto_next_transition", showToast = true)
    // Synchronously clear all stale resume/recovery positions before transitioning episodes
    recoveryResumePosMs = 0L
    recoveryCapturedSeekPosMs = 0L
    pendingWebResumeSeekMs = 0L
    com.example.cast.CastPlaybackBridge.clearLocalPlayback()
    val nextTitle = buildCleanEpisodeNavTitle(nextEp.seasonNumber, nextEp.episodeNumber, nextEp.title)
    AppDiagnosticsLogger.log(
      "AutoNext",
      "تشغيل الحلقة التالية: $nextTitle | URL=${nextEp.url} | S${nextEp.seasonNumber}E${nextEp.episodeNumber}"
    )
    SafeToast.show(
      context,
      "جاري تشغيل الحلقة التالية: $nextTitle"
    )
    navigateTo(
      url = nextEp.url,
      portal = activePortal,
      title = nextTitle,
      isGeneralBrowser = false,
      autoScrapeAndLoadEmbed = true,
      selectedSeasonNum = nextEp.seasonNumber,
      selectedEpisodeNum = nextEp.episodeNumber,
      preserveSubtitle = !clearSubtitleOnEpisodeChange
    )
  }

  // Key Handler for Android TV Remote / D-pad / Keyboard
  val tvKeyHandler = remember {
    TvKeyHandler(
      getWebView = { webViewRef },
      getControlMode = { controlMode },
      onToggleControlMode = {
        val newMode =
          if (controlMode == ControlMode.VIRTUAL_MOUSE) ControlMode.DPAD_NAV else ControlMode.VIRTUAL_MOUSE
        controlMode = newMode
        repository.setControlMode(newMode)
        val msg =
          if (newMode == ControlMode.VIRTUAL_MOUSE) "تم تفعيل وضع الماوس (تحريك بالأسهم + نقر بـ OK)" else "تم تفعيل وضع الأسهم للتصفح والتمرير"
        SafeToast.show(context, msg)
      },
      onToggleTopBar = {
        isBarVisible = !isBarVisible
      },
      onToggleFullscreen = {
        toggleVideoFullscreen(!isFullscreenVideo)
      },
      onCursorMoved = { x, y ->
        cursorX = x
        cursorY = y
      },
      onBackHandled = {
        if (prePlayQualitySheet != null) {
          dismissPrePlayQualitySheet(returnToHome = true)
          true
        } else if (showSettingsDialog) {
          showSettingsDialog = false
          true
        } else if (showAccountDialog) {
          showAccountDialog = false
          true
        } else if (showDiagnosticsDialog) {
          showDiagnosticsDialog = false
          true
        } else if (showUpdateDialog) {
          showUpdateDialog = false
          true
        } else if (showDisplayModeDialog) {
          showDisplayModeDialog = false
          true
        } else if (showAdBlockDialog) {
          showAdBlockDialog = false
          true
        } else if (showFavoritesDialog) {
          showFavoritesDialog = false
          true
        } else if (showHistoryDialog) {
          showHistoryDialog = false
          true
        } else if (showGuideDialog) {
          showGuideDialog = false
          true
        } else if (showSubtitlesDialog) {
          showSubtitlesDialog = false
          true
        } else if (showWebVolumePopover) {
          showWebVolumePopover = false
          true
        } else if (showWebGearSettingsSheet) {
          showWebGearSettingsSheet = false
          true
        } else if (showQualityDialog) {
          showQualityDialog = false
          true
        } else if (isFullscreenVideo) {
          toggleVideoFullscreen(false)
          true
        } else if (webChromeClientRef?.isCustomViewShowing() == true) {
          webChromeClientRef?.onHideCustomView()
          true
        } else if (!isHomeActive) {
          isHomeActive = true
          true
        } else if (selectedMainTab == AppMainTab.ASSER_TV && isMovieSearchScreenOpen) {
          isMovieSearchScreenOpen = false
          true
        } else {
          val now = System.currentTimeMillis()
          if (now - lastBackPressTime < 2500) {
            activity?.finish()
            true
          } else {
            lastBackPressTime = now
            SafeToast.show(context, "اضغط مرة أخرى للخروج من التطبيق")
            true
          }
        }
      }
    )
  }

  DisposableEffect(activity) {
    val keyEventProvider = activity as? KeyEventProvider
    keyEventProvider?.setKeyEventCallback { event ->
      val anyModalOpen = showSettingsDialog ||
        showAccountDialog ||
        showDiagnosticsDialog ||
        showUpdateDialog ||
        showDisplayModeDialog ||
        showFavoritesDialog ||
        showHistoryDialog ||
        showGuideDialog ||
        showSubtitlesDialog ||
        showQualityDialog ||
        prePlayQualitySheet != null ||
        showAdBlockDialog
      // NEVER let WebView TvKeyHandler intercept D-Pad keys on Home Dashboard, Native ExoPlayer, or any open modal dialog!
      if (isHomeActive || playNativeVideoUrl != null || !isWebViewMounted || anyModalOpen) {
        false
      } else {
        tvKeyHandler.handleKeyEvent(event)
      }
    }
    onDispose {
      keyEventProvider?.setKeyEventCallback(null)
    }
  }

  BackHandler {
    if (prePlayQualitySheet != null) {
      dismissPrePlayQualitySheet(returnToHome = true)
    } else if (showSettingsDialog) {
      showSettingsDialog = false
    } else if (showAccountDialog) {
      showAccountDialog = false
    } else if (showDiagnosticsDialog) {
      showDiagnosticsDialog = false
    } else if (showUpdateDialog) {
      showUpdateDialog = false
    } else if (showDisplayModeDialog) {
      showDisplayModeDialog = false
    } else if (showFavoritesDialog) {
      showFavoritesDialog = false
    } else if (showHistoryDialog) {
      showHistoryDialog = false
    } else if (showGuideDialog) {
      showGuideDialog = false
    } else if (showSubtitlesDialog) {
      showSubtitlesDialog = false
    } else if (showWebVolumePopover) {
      showWebVolumePopover = false
    } else if (showWebGearSettingsSheet) {
      showWebGearSettingsSheet = false
    } else if (showQualityDialog) {
      showQualityDialog = false
    } else if (isFullscreenVideo) {
      toggleVideoFullscreen(false)
    } else if (webChromeClientRef?.isCustomViewShowing() == true) {
      webChromeClientRef?.onHideCustomView()
    } else if (!isHomeActive) {
      if (isGeneralBrowserSession && webViewRef?.canGoBack() == true) {
        webViewRef?.goBack()
      } else {
        isHomeActive = true
      }
    } else if (selectedMainTab == AppMainTab.ASSER_TV && isMovieSearchScreenOpen) {
      isMovieSearchScreenOpen = false
    } else {
      val now = System.currentTimeMillis()
      if (now - lastBackPressTime < 2500) {
        activity?.finish()
      } else {
        lastBackPressTime = now
        SafeToast.show(context, "اضغط مرة أخرى للخروج من التطبيق")
      }
    }
  }

  fun applyWebViewPageModeCss(wv: WebView?) {
    if (wv == null) return
    val js = """
      (function() {
        try {
          var applyToDoc = function(doc) {
            if (!doc) return;
            var head = doc.head || doc.documentElement;
            if (!head) return;
            var oldClean = doc.getElementById('asser-clean-player-css');
            if (oldClean) oldClean.remove();
            var oldFocus = doc.getElementById('asser-video-focus-css');
            if (oldFocus) oldFocus.remove();
            var oldTvQ = doc.getElementById('tv-quality-fix-style');
            if (oldTvQ) oldTvQ.remove();
            var oldTvQI = doc.getElementById('tv-quality-fix-style-iframe');
            if (oldTvQI) oldTvQI.remove();
            var meta = doc.querySelector('meta[name="viewport"]');
            if (!meta) {
              meta = doc.createElement('meta');
              meta.setAttribute('name', 'viewport');
              head.appendChild(meta);
            }
            meta.setAttribute('content', 'width=device-width, initial-scale=1.0, maximum-scale=5.0, user-scalable=yes');
            var s = doc.getElementById('asser-page-mode-css');
            if (!s) {
              s = doc.createElement('style');
              s.id = 'asser-page-mode-css';
              head.appendChild(s);
            }
            s.textContent =
              'html, body { width: 100% !important; min-width: 100% !important; min-height: 100% !important; height: auto !important; overflow: auto !important; -webkit-overflow-scrolling: touch !important; touch-action: manipulation !important; } ' +
              '#asser_clean_embed_frame, .player--iframe iframe, #Playerholder iframe { width: 100% !important; min-height: 75vh !important; height: 100vh !important; max-width: 100% !important; } ' +
              'video, .jw-video { display: block !important; opacity: 1 !important; visibility: visible !important; background: transparent !important; } ' +
              '.jwplayer.jw-state-playing .jw-preview, .jwplayer.jw-state-playing .jw-poster { display: none !important; opacity: 0 !important; pointer-events: none !important; } ' +
              '[onclick], [role="button"], a[href], button, .vjs-big-play-button, .jw-icon, .plyr__control, .play-button, .server, .servers li, .watch--servers--list li { cursor: pointer !important; pointer-events: auto !important; }';
          };
          applyToDoc(document);
          var ifs = document.querySelectorAll('iframe');
          for (var i = 0; i < ifs.length; i++) {
            try { applyToDoc(ifs[i].contentDocument || (ifs[i].contentWindow && ifs[i].contentWindow.document)); } catch(e) {}
          }
        } catch(e) {}
      })();
    """.trimIndent()
    try {
      wv.evaluateJavascript(js, null)
    } catch (_: Throwable) {}
  }

  fun enterWebPageMode(reason: String, noVideoDetected: Boolean) {
    val srvLabel = activeServerName.ifBlank { activePortal.displayNameArabic }
    if (noVideoDetected) {
      AppDiagnosticsLogger.log(
        "EmbedFallback",
        "[EMBED_NO_VIDEO] server=$srvLabel url=$currentUrl reason=$reason",
        isError = true
      )
      AppDiagnosticsLogger.recordBreadcrumb(context, "EMBED_NO_VIDEO", "$srvLabel: $reason")
      showEmbedNoVideoBar = true
    }
    isWebPageMode = true
    webViewPageModeRef.set(true)
    isWebPlayerControlsVisible = true
    AppDiagnosticsLogger.log(
      "PageMode",
      "[PAGE_MODE] server=$srvLabel url=$currentUrl reason=$reason"
    )
    AppDiagnosticsLogger.recordBreadcrumb(context, "PAGE_MODE", "$srvLabel: $reason")
    applyWebViewPageModeCss(webViewRef)
  }

  @Composable
  fun WebViewPlayerBox(boxModifier: Modifier) {
    Box(
      modifier = boxModifier
        .background(Color.Black)
        .onPreviewKeyEvent { keyEvent ->
          if (!isGeneralBrowserSession &&
              keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
              keyEvent.nativeKeyEvent.keyCode != KeyEvent.KEYCODE_BACK
          ) {
            isWebPlayerControlsVisible = true
            webControlsAutoHideNonce += 1
          }
          false
        }
        .pointerInput(isGeneralBrowserSession) {
          if (!isGeneralBrowserSession) {
            awaitPointerEventScope {
              while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.type == PointerEventType.Press) {
                  isWebPlayerControlsVisible = true
                  webControlsAutoHideNonce += 1
                }
              }
            }
          }
        }
    ) {
      // Strictly mount WebView ONLY when needed (General Browser or WebView fallback/extraction, NEVER for Akwam).
      // While NativeTvExoPlayer plays, WebView stays completely unmounted & destroyed (0MB Chromium RAM).
      val shouldMountWebView = isWebViewMounted &&
        (isGeneralBrowserSession || (activePortal != StreamingPortal.AKWAM && playNativeVideoUrl == null))
      if (shouldMountWebView) {
        key(webViewRecreateKey) {
          DisposableEffect(webViewRecreateKey) {
            onDispose {
              val wv = webViewRef
              if (wv != null) {
                webViewRef = null
                fullscreenContainerRef = null
                webChromeClientRef = null
                safelyDestroyWebView(wv)
              }
            }
          }
          AndroidView(
            factory = { ctx ->
              AppDiagnosticsLogger.recordBreadcrumb(ctx, "WEBVIEW_CREATE", currentUrl)
              val rootLayout = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                  ViewGroup.LayoutParams.MATCH_PARENT,
                  ViewGroup.LayoutParams.MATCH_PARENT
                )
              }

              val fsContainer = FrameLayout(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                  ViewGroup.LayoutParams.MATCH_PARENT,
                  ViewGroup.LayoutParams.MATCH_PARENT
                )
                visibility = View.GONE
              }
              fullscreenContainerRef = fsContainer

              val webView = try {
                com.example.AppRuntimeMemoryGuard.hasWebViewBeenCreated = true
                WebView(ctx)
              } catch (e: Throwable) {
                AppDiagnosticsLogger.log(
                  "WebViewInit",
                  "تعذر تشغيل WebView على الجهاز: ${e.message}",
                  isError = true
                )
                isWebViewMounted = false
                return@AndroidView rootLayout
              }.apply {
              layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
              )

              setBackgroundColor(android.graphics.Color.BLACK)
              setLayerType(View.LAYER_TYPE_NONE, null)
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                  setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                } catch (_: Throwable) {}
              }

              isClickable = true
              isLongClickable = true
              isFocusable = true
              isFocusableInTouchMode = true
              requestFocus()

              var touchDownX = 0f
              var touchDownY = 0f
              var touchDownTime = 0L
              var wasControlsVisibleOnDown = false
              setOnTouchListener { _, event ->
                if (displayMode == AppDisplayMode.TV && controlMode == ControlMode.VIRTUAL_MOUSE) {
                  if (event.action == MotionEvent.ACTION_DOWN) {
                    cursorX = event.x
                    cursorY = event.y
                  }
                }
                when (event?.action) {
                  MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    touchDownY = event.y
                    touchDownTime = System.currentTimeMillis()
                    wasControlsVisibleOnDown = isWebPlayerControlsVisible
                    if (!isGeneralBrowserSession) {
                      isWebPlayerControlsVisible = true
                      webControlsAutoHideNonce += 1
                    }
                  }
                  MotionEvent.ACTION_UP -> {
                    val dx = abs(event.x - touchDownX)
                    val dy = abs(event.y - touchDownY)
                    val dt = System.currentTimeMillis() - touchDownTime
                    if (isWebPageMode && wasControlsVisibleOnDown && dx < 28f && dy < 28f && dt < 350L) {
                      isWebPlayerControlsVisible = false
                      showWebVolumePopover = false
                    }
                  }
                }
                false
              }

              setOnKeyListener { _, keyCode, event ->
                if (!isGeneralBrowserSession &&
                    event?.action == KeyEvent.ACTION_DOWN &&
                    keyCode != KeyEvent.KEYCODE_BACK
                ) {
                  isWebPlayerControlsVisible = true
                  webControlsAutoHideNonce += 1
                }
                false
              }

              try {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
              } catch (_: Throwable) {}

              if (webViewRecreateKey > 0) {
                try {
                  clearCache(false)
                } catch (_: Throwable) {}
              }

              val nativeUa = try {
                SearchAndSubtitlesService.resolveSharedChromeUserAgent(ctx)
              } catch (_: Throwable) {
                cleanAndroidChromeUa
              }
              resolvedAndroidWebViewUa = nativeUa

              settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadsImagesAutomatically = true
                blockNetworkImage = false
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                allowContentAccess = true
                allowFileAccess = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT

                offscreenPreRaster = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                  safeBrowsingEnabled = false
                }

                userAgentString = resolveWebViewUserAgent(currentUrl, displayMode, isGeneralBrowserSession)
              }

              addJavascriptInterface(
                TvPlayerBridge(
                  onVideoEnded = {
                    post {
                      markCurrentPlayingMediaWatchedOnTraktNow(reason = "webview_video_ended", showToast = true)
                      if (autoPlayNextEpisode) {
                        resolveNextEpisode()?.let { nextEp ->
                          playNextEpisodeAutomatically(nextEp)
                        }
                      }
                    }
                  },
                  onVideoTimeUpdate = { curSec, _ ->
                    post {
                      webVideoCurrentTimeMs = (curSec * 1000f).toLong()
                    }
                  },
                  onVideoTimeMs = { t -> post { val ms = t?.trim()?.toDoubleOrNull()?.toLong() ?: 0L; if (ms > 0L) webVideoCurrentTimeMs = ms } },
                  onCenterClickFiltered = { _, _ -> },
                  onVideoDetected = { url ->
                    post {
                      recordNativeStreamCandidate(url)
                      onStreamUrlIntercepted(
                        url = url,
                        headers = mapOf(
                          "Referer" to activeEmbedRefererUrl.ifBlank { currentUrl },
                          "User-Agent" to desktopChromeUa
                        ),
                        sourceTag = "JS-Bridge"
                      )
                    }
                  },
                  onQualitiesDetected = { heightsList ->
                    post {
                      try {
                        val list = heightsList
                          .filter { it in 140..4320 }
                          .distinct()
                          .sortedDescending()
                          .map { h ->
                            val badge = when {
                              h >= 1080 -> "FHD"
                              h >= 720 -> "HD"
                              h >= 480 -> "SD"
                              else -> "توفير"
                            }
                            VideoQualityOption(
                              id = h.toString(),
                              label = "${h}p $badge",
                              height = h
                            )
                          }
                        if (list.isNotEmpty()) {
                          mergeDetectedQualities(list)
                          AppDiagnosticsLogger.log(
                            "QUALITY",
                            "تم التقاط الجودات من مشغل الويب: ${list.joinToString { it.label }}"
                          )
                        }
                      } catch (_: Exception) {
                      }
                    }
                  },
                  onAdBlocked = { reason ->
                    post {
                      repository.incrementBlockedAdsCount()
                      AppDiagnosticsLogger.log("ADBLOCK", "حجب نافذة/نقرة إعلانية: $reason")
                    }
                  },
                  onServerIssueDetected = { issueUrl, isHumanCheck, reason ->
                    post {
                      if (isHomeActive || isGeneralBrowserSession || playNativeVideoUrl != null) return@post
                      preferNativePlayer = false
                      val detailMsg = reason.ifBlank {
                        if (isHumanCheck) "human_check" else "server_issue"
                      }
                      enterWebPageMode(
                        reason = "$detailMsg (${issueUrl.ifBlank { currentUrl }})",
                        noVideoDetected = true
                      )
                    }
                  }
                ),
                "AndroidTvBridge"
              )

              isVerticalScrollBarEnabled = true
              isHorizontalScrollBarEnabled = true

              val chromeClient = TvWebChromeClient(
                fullscreenContainer = fsContainer,
                onFullscreenChanged = { isFs ->
                  toggleVideoFullscreen(isFs)
                },
                onProgressUpdate = { p -> loadingProgress = p },
                onTitleUpdate = { t ->
                  if (isGeneralBrowserSession || pageTitle.isBlank()) {
                    pageTitle = t
                  }
                },
                onPopupBlocked = {
                  repository.incrementBlockedAdsCount()
                  AppDiagnosticsLogger.log("ADBLOCK", "منع نافذة منبثقة (onCreateWindow)")
                }
              )
              webChromeClientRef = chromeClient
              webChromeClient = chromeClient

              val baseTvWebClient = TvWebViewClient(
                isAdBlockEnabled = { repository.isAdBlockEnabled() },
                isStrictIframeSandboxEnabled = { repository.isStrictIframeSandboxEnabled() },
                isGeneralBrowserMode = { webViewGeneralBrowserRef.get() },
                onPageFinishedCallback = { url ->
                  val isEmbed = StreamingPortal.isEmbedIframeUrl(url)
                  if (isGeneralBrowserSession) {
                    currentUrl = url
                    val detected = StreamingPortal.fromUrl(url)
                    val title = pageTitle.ifBlank { url }
                    if (!isEmbed) {
                      repository.addHistory(title, url, detected)
                    }
                  } else {
                    if (!isCurrentUrlDirectEmbed && !isEmbed) {
                      currentUrl = url
                      val detected = StreamingPortal.fromUrl(url)
                      if (StreamingPortal.belongsToPortalDomain(url, detected)) {
                        activePortal = detected
                        repository.setActivePortal(detected)
                        activeWatchPageUrl = StreamingPortal.sanitizePortalWatchUrl(url, detected)
                        val title = pageTitle.ifBlank { url }
                        repository.addHistory(title, activeWatchPageUrl, detected)
                      }
                    }
                    if (isWebPageMode) {
                      applyWebViewPageModeCss(webViewRef)
                    } else {
                      applyWebViewVideoIsolationCss(webViewRef, currentVideoResizeMode)
                    }
                    val targetServerClick = pendingTopCinemaServerClick
                    if (targetServerClick != null) {
                      pendingTopCinemaServerClick = null
                      val escapedNum = targetServerClick.first.replace("'", "").replace("\"", "")
                      val rawLabel = targetServerClick.second.substringAfter("•").trim().ifBlank { targetServerClick.second.trim() }
                      val escapedLabel = rawLabel.replace("'", "").replace("\"", "").lowercase()
                      webViewRef?.evaluateJavascript(
                        """
                        (function() {
                          try {
                            function blankVidTube() {
                              var iframes = document.querySelectorAll('iframe');
                              for (var j = 0; j < iframes.length; j++) {
                                var srcNow = (iframes[j].getAttribute('src') || iframes[j].getAttribute('data-src') || '').toLowerCase();
                                if (srcNow.indexOf('vidtube') !== -1) {
                                  iframes[j].setAttribute('src', 'about:blank');
                                }
                              }
                            }
                            function findTarget() {
                              var num = '$escapedNum';
                              var lbl = '$escapedLabel';
                              var selectors = [];
                              if (num.length > 0) {
                                selectors.push('li.server--item[data-server="' + num + '"]');
                                selectors.push('[data-server="' + num + '"]');
                                selectors.push('[data-i="' + num + '"]');
                              }
                              for (var s = 0; s < selectors.length; s++) {
                                var found = document.querySelector(selectors[s]);
                                if (found) return found;
                              }
                              if (lbl.length > 1) {
                                var candidates = document.querySelectorAll('li.server--item, .servers--list li, .server-list li, [data-server], button, a');
                                for (var k = 0; k < candidates.length; k++) {
                                  var txt = (candidates[k].innerText || candidates[k].textContent || '').toLowerCase();
                                  if (txt.indexOf('vidtube') !== -1) continue;
                                  if (txt.indexOf(lbl) !== -1) return candidates[k];
                                }
                              }
                              return null;
                            }
                            blankVidTube();
                            var tries = 0;
                            var t = setInterval(function() {
                              tries++;
                              blankVidTube();
                              var target = findTarget();
                              if (target) {
                                clearInterval(t);
                                target.click();
                                return;
                              }
                              if (tries >= 10) { clearInterval(t); }
                            }, 300);
                            var immediate = findTarget();
                            if (immediate) { clearInterval(t); immediate.click(); }
                          } catch(e) {}
                        })();
                        """.trimIndent(),
                        null
                      )
                    }
                    if (activeSubtitleItem != null) webViewRef?.evaluateJavascript(JS_SUBTITLE_TIME_PUMP_START, null)
                  }
                },
                onRenderProcessGoneCallback = {
                  // Dead WebView was already detached & destroyed inside TvWebViewClient.onRenderProcessGone.
                  // Mark it destroyed and clear refs immediately so DisposableEffect never double-destroys it.
                  webViewRef?.let { destroyedWebViews.add(it) }
                  webViewRef = null
                  fullscreenContainerRef = null
                  webChromeClientRef = null
                  lastWebViewLoadedKeyRef.set(null)

                  val now = System.currentTimeMillis()
                  if (now - lastRendererCrashTimeMs < 15_000L) {
                    rendererCrashCount++
                  } else {
                    rendererCrashCount = 1
                  }
                  lastRendererCrashTimeMs = now

                  if (rendererCrashCount <= 3) {
                    AppDiagnosticsLogger.log(
                      "WebViewOOM",
                      "إعادة بناء WebView بعد توقف محرك العرض (محاولة $rendererCrashCount/3)",
                      isError = true
                    )
                    // Wait briefly so Chromium finishes tearing down the crashed renderer before spawning a fresh one
                    scope.launch {
                      kotlinx.coroutines.delay(400L)
                      if (isWebViewMounted && (isGeneralBrowserSession || playNativeVideoUrl == null)) {
                        webViewRecreateKey++
                      }
                    }
                  } else {
                    isWebViewMounted = false
                    pendingWebViewLoad = null
                    AppDiagnosticsLogger.log(
                      "WebViewOOM",
                      "تم إيقاف WebView لحماية الذاكرة بعد تكرار تعطل صفحة $currentUrl",
                      isError = true
                    )
                    SafeToast.show(
                      context,
                      "تعذر تحميل الصفحة - جرّب سيرفراً آخر",
                      isLong = true
                    )
                  }
                },
                onAdBlockedCallback = { blockedHostOrUrl ->
                  repository.incrementBlockedAdsCount()
                  AppDiagnosticsLogger.log("ADBLOCK", "منع إعلان: $blockedHostOrUrl")
                  if (blockedHostOrUrl.startsWith("hijack:")) {
                    post {
                      if (!isHomeActive && !isGeneralBrowserSession && playNativeVideoUrl == null) {
                        handleServerFailureAndAdvance(
                          failedUrl = currentUrl,
                          isHumanCheck = false,
                          detail = "blocked_redirect:$blockedHostOrUrl"
                        )
                      }
                    }
                  }
                },
                onVideoDetectedCallback = { url, headers ->
                  post {
                    recordNativeStreamCandidate(url)
                    onStreamUrlIntercepted(
                      url = url,
                      headers = headers,
                      sourceTag = "WebView-Interceptor"
                    )
                  }
                },
                onServerLoadIssueCallback = { failedUrl, isHumanCheck, detail ->
                  post {
                    if (isHomeActive || isGeneralBrowserSession || playNativeVideoUrl != null) return@post
                    preferNativePlayer = false
                    val detailMsg = detail.ifBlank {
                      if (isHumanCheck) "human_check" else "server_load_issue"
                    }
                    enterWebPageMode(
                      reason = "$detailMsg (${failedUrl.ifBlank { currentUrl }})",
                      noVideoDetected = true
                    )
                  }
                }
              )

              webViewClient = object : android.webkit.WebViewClient() {
                private fun isAdAssetOrHost(host: String, urlLower: String): Boolean {
                  val adKeywords = listOf(
                    "doubleclick", "googlesyndication", "adservice", "adsterra", "propeller",
                    "popads", "popcash", "popunder", "exoclick", "juicyads", "trafficjunky",
                    "onclickads", "taboola", "outbrain", "mgid", "adskeeper", "onesignal",
                    "yandex.ru/metrika", "google-analytics", "googletagmanager", "clarity.ms",
                    "hotjar", "sharethis", "disqus", "pubfuture", "bidgear", "galaksion",
                    "vidazoo", "vignette", "poperblocker", "adnxs", "criteo", "rubiconproject",
                    "pubmatic", "openx.net", "scorecardresearch", "quantserve", "facebook.net",
                    "cloudflareinsights", "histats", "whos.amung", "amung.us", "luugy",
                    "highperformanceformat", "profitablegate", "effectivegatecpm", "topcreativeformat",
                    "magsrv", "wpadmngr", "adsco.re", "acscdn", "dtscout", "fonts.googleapis.com"
                  )
                  return adKeywords.any { host.contains(it) || urlLower.contains(it) }
                }

                private fun shouldBypassHeavyAssetBlocker(uri: Uri?): Boolean {
                  val urlStr = uri?.toString().orEmpty()
                  val urlLower = urlStr.lowercase()
                  val pathOnly = urlLower.substringBefore('?').substringBefore('#')
                  val host = uri?.host?.lowercase().orEmpty()
                  if (isAdAssetOrHost(host, urlLower)) return false
                  val isUiAsset = pathOnly.endsWith(".css") ||
                    pathOnly.endsWith(".svg") ||
                    pathOnly.endsWith(".png") ||
                    pathOnly.endsWith(".jpg") ||
                    pathOnly.endsWith(".jpeg") ||
                    pathOnly.endsWith(".webp") ||
                    pathOnly.endsWith(".gif") ||
                    pathOnly.endsWith(".ico") ||
                    pathOnly.endsWith(".woff") ||
                    pathOnly.endsWith(".woff2") ||
                    pathOnly.endsWith(".ttf") ||
                    pathOnly.endsWith(".otf") ||
                    pathOnly.endsWith(".avif") ||
                    pathOnly.endsWith(".eot")
                  if (!isUiAsset) return false
                  if (webViewPageModeRef.get() || webViewGeneralBrowserRef.get()) return true
                  val activeLower = webViewActiveUrlRef.get().lowercase()
                  val combined = "$host $activeLower"
                  return combined.contains("bingeapi") ||
                    combined.contains("watchseries") ||
                    combined.contains("vidfast") ||
                    combined.contains("vidlink") ||
                    combined.contains("flixer") ||
                    combined.contains("2embed") ||
                    combined.contains("multiembed") ||
                    combined.contains("superembed") ||
                    combined.contains("autoembed") ||
                    combined.contains("videasy") ||
                    combined.contains("vidsrc") ||
                    combined.contains("vidrock") ||
                    combined.contains("smashystream") ||
                    combined.contains("mapple") ||
                    combined.contains("cloudflare") ||
                    combined.contains("challenges.cloudflare.com") ||
                    combined.contains("gstatic")
                }

                private fun isCloudflareNativeBypass(uri: Uri?): Boolean {
                  val urlLower = uri?.toString()?.lowercase().orEmpty()
                  val host = uri?.host?.lowercase().orEmpty()
                  return urlLower.contains("/cdn-cgi/") ||
                    host.contains("challenges.cloudflare.com") ||
                    host.contains("cloudflare") ||
                    urlLower.contains("turnstile")
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                  baseTvWebClient.shouldOverrideUrlLoading(view, request)

                @Deprecated("Deprecated in Java")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                  baseTvWebClient.shouldOverrideUrlLoading(view, url)

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                  if (!url.isNullOrBlank() && url.startsWith("http")) {
                    webViewActiveUrlRef.set(url)
                  }
                  baseTvWebClient.onPageStarted(view, url, favicon)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                  if (!url.isNullOrBlank() && url.startsWith("http")) {
                    webViewActiveUrlRef.set(url)
                  }
                  val urlLower = url.orEmpty().lowercase()
                  val isStyledOrPageInteraction = webViewPageModeRef.get() ||
                    urlLower.contains("bingeapi") ||
                    urlLower.contains("watchseries") ||
                    urlLower.contains("vidfast") ||
                    urlLower.contains("vidlink") ||
                    urlLower.contains("flixer") ||
                    urlLower.contains("2embed") ||
                    urlLower.contains("superembed") ||
                    urlLower.contains("autoembed") ||
                    urlLower.contains("cloudflare")
                  if (isStyledOrPageInteraction && view != null) {
                    try {
                      view.evaluateJavascript(
                        "(function(){try{window.__asserPlayerEnhanced=true;window.blockPauseNextClick=false;var c=document.getElementById('asser-clean-player-css');if(c)c.remove();}catch(e){}})();",
                        null
                      )
                    } catch (_: Throwable) {}
                  }
                  baseTvWebClient.onPageFinished(view, url)
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) =
                  baseTvWebClient.onReceivedSslError(view, handler, error)

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) =
                  baseTvWebClient.onReceivedError(view, request, error)

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean =
                  baseTvWebClient.onRenderProcessGone(view, detail)

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                  if (isCloudflareNativeBypass(request?.url)) {
                    return null
                  }
                  if (shouldBypassHeavyAssetBlocker(request?.url)) {
                    return null
                  }
                  return baseTvWebClient.shouldInterceptRequest(view, request)
                }

                @Deprecated("Deprecated in Java")
                override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
                  val parsedUri = try { if (!url.isNullOrBlank()) Uri.parse(url) else null } catch (_: Exception) { null }
                  if (isCloudflareNativeBypass(parsedUri)) {
                    return null
                  }
                  if (shouldBypassHeavyAssetBlocker(parsedUri)) {
                    return null
                  }
                  return baseTvWebClient.shouldInterceptRequest(view, url)
                }
              }

              val queued = pendingWebViewLoad
              pendingWebViewLoad = null
              if (queued != null) {
                executeWebViewLoad(
                  wv = this,
                  cleanTargetUrl = queued.targetUrl,
                  isDirectEmbed = queued.isDirectEmbed,
                  refererPage = queued.refererPage,
                  isGeneralBrowser = queued.isGeneralBrowser
                )
              } else {
                val rawUrl = if (currentUrl.isNotBlank() && currentUrl.startsWith("http")) currentUrl else activePortal.homeUrl
                if (!isGeneralBrowserSession && isCurrentUrlDirectEmbed && playNativeVideoUrl == null) {
                  executeWebViewLoad(
                    wv = this,
                    cleanTargetUrl = rawUrl,
                    isDirectEmbed = true,
                    refererPage = activeWatchPageUrl.ifBlank { activePortal.homeUrl },
                    isGeneralBrowser = false
                  )
                } else if (isGeneralBrowserSession) {
                  executeWebViewLoad(
                    wv = this,
                    cleanTargetUrl = rawUrl,
                    isDirectEmbed = false,
                    refererPage = activePortal.homeUrl,
                    isGeneralBrowser = true
                  )
                }
              }
            }

            webViewRef = webView
            rootLayout.addView(webView)
            rootLayout.addView(fsContainer)
            rootLayout
          },
          update = { _ ->
            val blockWebFocus = showSettingsDialog ||
              showAccountDialog ||
              showDiagnosticsDialog ||
              showUpdateDialog ||
              showDisplayModeDialog ||
              showFavoritesDialog ||
              showHistoryDialog ||
              showGuideDialog ||
              showSubtitlesDialog ||
              showQualityDialog ||
              prePlayQualitySheet != null ||
              showAdBlockDialog ||
              isWatchSidePanelOpen ||
              showWebGearSettingsSheet ||
              showWebVolumePopover
            webViewRef?.let { wv ->
              wv.descendantFocusability = if (blockWebFocus) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
              } else {
                ViewGroup.FOCUS_AFTER_DESCENDANTS
              }
              wv.isFocusable = !blockWebFocus
              wv.isFocusableInTouchMode = !blockWebFocus
            }
          },
          modifier = Modifier.fillMaxSize()
        )
        }
      }

      if (displayMode == AppDisplayMode.TV && controlMode == ControlMode.VIRTUAL_MOUSE) {
        VirtualMouseOverlay(
          controlMode = controlMode,
          getCursorOffset = { IntOffset(cursorX.roundToInt(), cursorY.roundToInt()) },
          modifier = Modifier.align(Alignment.TopStart)
        )
      }

      val isSocialOrSearchFeed = currentUrl.contains("facebook.com") ||
          currentUrl.contains("google.com") ||
          currentUrl.contains("instagram.com") ||
          currentUrl.contains("youtube.com")
      // Mount NativeTvExoPlayer ONLY when a real non-blank stream URL is ready (never allocate/release an empty ExoPlayer while scraping!)
      val showPrimaryNativePlayer = !isGeneralBrowserSession &&
          !isSocialOrSearchFeed &&
          !playNativeVideoUrl.isNullOrBlank()
      val showScrapingStreamOverlay = !isGeneralBrowserSession &&
          !isSocialOrSearchFeed &&
          !showPrimaryNativePlayer &&
          isScrapingSeries &&
          !isWebViewMounted

      // Coordinated Top Overlay Bar when playing in WebView player:
      // Left = Title Pill (weight(1f) + Ellipsis), Right = [Aspect Ratio: ملاءمة / ملء / تكبير] + [Fullscreen] + [الحلقات] + [Clock] with 8.dp spacing
      if (!isGeneralBrowserSession && !showPrimaryNativePlayer) {
        val webResizeNormalized = TvPreferencesRepository.normalizeVideoResizeMode(currentVideoResizeMode)
        val webResizeShortLabel = when (webResizeNormalized) {
          TvPreferencesRepository.RESIZE_MODE_FIT -> "ملاءمة"
          TvPreferencesRepository.RESIZE_MODE_STRETCH -> "ملء"
          else -> "تكبير"
        }
        fun applyResizeModeToWebViewVideo(mode: String) {
          if (isWebPageMode) {
            applyWebViewPageModeCss(webViewRef)
            return
          }
          if (webPlayableVideoDetected) {
            applyWebViewVideoIsolationCss(webViewRef, mode)
            return
          }
          val cssObjectFit = when (TvPreferencesRepository.normalizeVideoResizeMode(mode)) {
            TvPreferencesRepository.RESIZE_MODE_STRETCH -> "fill"
            TvPreferencesRepository.RESIZE_MODE_FILL -> "cover"
            else -> "contain"
          }
          val js = """
            (function() {
              try {
                var applyFit = function(doc) {
                  if (!doc) return;
                  var vids = doc.querySelectorAll('video');
                  for (var i = 0; i < vids.length; i++) {
                    vids[i].style.setProperty('object-fit', '$cssObjectFit', 'important');
                    vids[i].style.setProperty('width', '100%', 'important');
                    vids[i].style.setProperty('height', '100%', 'important');
                  }
                };
                applyFit(document);
                var frames = document.querySelectorAll('iframe');
                for (var j = 0; j < frames.length; j++) {
                  try { applyFit(frames[j].contentDocument || frames[j].contentWindow.document); } catch(e) {}
                }
              } catch(e) {}
            })();
          """.trimIndent()
          try {
            webViewRef?.evaluateJavascript(js, null)
          } catch (_: Throwable) {}
        }

        LaunchedEffect(webResizeNormalized, currentUrl, isWebViewMounted, isWebPageMode, webPlayableVideoDetected) {
          if (isWebViewMounted) {
            if (isWebPageMode) {
              applyWebViewPageModeCss(webViewRef)
            } else if (webPlayableVideoDetected) {
              applyWebViewVideoIsolationCss(webViewRef, webResizeNormalized)
            } else {
              applyResizeModeToWebViewVideo(webResizeNormalized)
            }
          }
        }

        // Auto-hide internal WebView player bar after 4s of inactivity (mouse click, touch, or remote key press)
        LaunchedEffect(
          isWebPlayerControlsVisible,
          webControlsAutoHideNonce,
          showWebGearSettingsSheet,
          showWebVolumePopover,
          isWatchSidePanelOpen,
          showSubtitlesDialog,
          showDiagnosticsDialog,
          isGeneralBrowserSession
        ) {
          if (!isGeneralBrowserSession &&
              isWebPlayerControlsVisible &&
              !showWebGearSettingsSheet &&
              !showWebVolumePopover &&
              !isWatchSidePanelOpen &&
              !showSubtitlesDialog &&
              !showDiagnosticsDialog
          ) {
            kotlinx.coroutines.delay(4_000L)
            isWebPlayerControlsVisible = false
            showWebVolumePopover = false
          }
        }

        // 12-second playable <video> watchdog: if no playable <video> or captured stream is found within 12s, switch cleanly to Page Mode without silently jumping servers
        LaunchedEffect(isWebViewMounted, showPrimaryNativePlayer, isGeneralBrowserSession, currentUrl, webViewServerLoadNonce) {
          val watchedUrl = currentUrl
          val watchedNonce = webViewServerLoadNonce
          if (isWebViewMounted && !showPrimaryNativePlayer && !isGeneralBrowserSession && watchedUrl.startsWith("http")) {
            kotlinx.coroutines.delay(12_000L)
            val hasActiveHtml5Video = webPlayableVideoDetected || webVideoDurationMs > 0L || webVideoCurrentTimeMs > 0L
            if (!isHomeActive &&
                isWebViewMounted &&
                !isGeneralBrowserSession &&
                playNativeVideoUrl == null &&
                detectedVideoUrl.isNullOrBlank() &&
                !hasActiveHtml5Video &&
                !isWebPageMode &&
                currentUrl == watchedUrl &&
                webViewServerLoadNonce == watchedNonce
            ) {
              // Switch to Page Mode so the user can interact with Play/Cloudflare on slow embeds,
              // while keeping preferNativePlayer enabled so captured HLS/MP4 streams still launch NativeTvExoPlayer.
              enterWebPageMode(
                reason = "No playable <video> detected within 12s",
                noVideoDetected = true
              )
            }
          }
        }

        // Keep WebView JS quality target synced with user preference updates
        LaunchedEffect(currentVideoQuality, isWebViewMounted, showPrimaryNativePlayer, isGeneralBrowserSession, currentUrl) {
          if (isWebViewMounted && !showPrimaryNativePlayer && !isGeneralBrowserSession) {
            val normalizedQ = TvPreferencesRepository.normalizeQualityId(currentVideoQuality)
            try {
              webViewRef?.evaluateJavascript(
                "if(window.setCinemaVideoQuality){window.setCinemaVideoQuality('$normalizedQ');}else{window.__asserTargetQuality='$normalizedQ';}",
                null
              )
            } catch (_: Throwable) {}
          }
        }

        // Live sync with <video> inside WebView: runs DOM discovery until video.currentTime > 1s, then switches to minimal heartbeat checks
        LaunchedEffect(isWebViewMounted, showPrimaryNativePlayer, isGeneralBrowserSession, currentUrl, isWebPageMode) {
          var lastWebProgressSavedAtMs = 0L
          var videoAdvancingHeartbeatOnly = false
          val jsDiscoveryPoll = """
            (function() {
              try {
                var findVid = function(doc) {
                  if (!doc) return null;
                  var v = doc.querySelector('video');
                  if (v) return v;
                  var ifs = doc.querySelectorAll('iframe');
                  for (var i = 0; i < ifs.length; i++) {
                    try {
                      var sub = ifs[i].contentDocument || (ifs[i].contentWindow && ifs[i].contentWindow.document);
                      if (sub) {
                        var sv = sub.querySelector('video');
                        if (sv) return sv;
                      }
                    } catch(e) {}
                  }
                  return null;
                };
                var vid = findVid(document);
                if (!vid) return '';
                window.__asserActiveVideo = vid;
                if (!vid.__asserEndedHooked) {
                  vid.__asserEndedHooked = true;
                  vid.addEventListener('ended', function() {
                    try {
                      if (window.AndroidTvBridge && typeof window.AndroidTvBridge.onVideoFinished === 'function') {
                        window.AndroidTvBridge.onVideoFinished();
                      }
                    } catch(ee) {}
                  });
                }
                var src = (vid.currentSrc || vid.src || '').trim();
                if (!src) {
                  var sourceEl = vid.querySelector('source[src]');
                  if (sourceEl) src = (sourceEl.getAttribute('src') || '').trim();
                }
                if (src && src.indexOf('http') === 0 && (src.indexOf('.m3u8') !== -1 || src.indexOf('.mp4') !== -1)) {
                  if (window.AndroidTvBridge && typeof window.AndroidTvBridge.onVideoDetected === 'function' && window.__asserLastVideoBridgeSrc !== src) {
                    window.__asserLastVideoBridgeSrc = src;
                    window.AndroidTvBridge.onVideoDetected(src);
                  }
                }
                var ct = isFinite(vid.currentTime) ? vid.currentTime : 0;
                var dur = (isFinite(vid.duration) && vid.duration > 0) ? vid.duration : 0;
                var p = vid.paused ? '1' : '0';
                var validSrc = src.indexOf('http://') === 0 || src.indexOf('https://') === 0 || src.indexOf('blob:') === 0;
                var hasPlayable = (validSrc || vid.readyState >= 2 || dur > 0 || (vid.videoWidth && vid.videoWidth > 0)) ? '1' : '0';
                return ct + '|' + dur + '|' + p + '|' + hasPlayable;
              } catch(e) { return ''; }
            })();
          """.trimIndent()
          val jsMinimalHeartbeat = """
            (function() {
              try {
                if (typeof window.__asserStopDiscoveryPolling === 'function') {
                  window.__asserStopDiscoveryPolling();
                }
                var vid = (typeof window.__asserFindActiveVideo === 'function')
                  ? window.__asserFindActiveVideo()
                  : ((window.__asserActiveVideo && window.__asserActiveVideo.isConnected) ? window.__asserActiveVideo : document.querySelector('video'));
                if (!vid) return 'LOST';
                var ct = isFinite(vid.currentTime) ? vid.currentTime : 0;
                var dur = (isFinite(vid.duration) && vid.duration > 0) ? vid.duration : 0;
                var p = vid.paused ? '1' : '0';
                return ct + '|' + dur + '|' + p + '|1';
              } catch(e) { return ''; }
            })();
          """.trimIndent()

          while (isWebViewMounted && !showPrimaryNativePlayer && !isGeneralBrowserSession) {
            try {
              val scriptToRun = if (videoAdvancingHeartbeatOnly) jsMinimalHeartbeat else jsDiscoveryPoll
              webViewRef?.evaluateJavascript(scriptToRun) { rawResult ->
                try {
                  val clean = rawResult?.trim()?.removeSurrounding("\"") ?: ""
                  if (clean == "LOST") {
                    videoAdvancingHeartbeatOnly = false
                  } else if (clean.contains("|")) {
                    val parts = clean.split("|")
                    if (parts.size >= 3) {
                      val curSec = parts[0].toDoubleOrNull() ?: 0.0
                      val durSec = parts[1].toDoubleOrNull() ?: 0.0
                      val pausedFlag = parts[2] == "1"
                      val hasPlayable = (parts.getOrNull(3) == "1") || !detectedVideoUrl.isNullOrBlank()
                      val posMs = (curSec * 1000.0).toLong().coerceAtLeast(0L)
                      webVideoCurrentTimeMs = posMs
                      if (hasPlayable && curSec > 1.0 && !videoAdvancingHeartbeatOnly) {
                        videoAdvancingHeartbeatOnly = true
                        try {
                          webViewRef?.evaluateJavascript(
                            "if(window.__asserEnforceQuality)window.__asserEnforceQuality();if(window.__asserStopDiscoveryPolling)window.__asserStopDiscoveryPolling();",
                            null
                          )
                        } catch (_: Throwable) {}
                      }
                      if (curSec > 1.0 && hasPlayable && !isHomeActive && !isWebPageMode && playNativeVideoUrl == null && preferNativePlayer && !userManuallyDismissedNativePlayer) {
                        val pick = capturedNativeStreamUrls.lastOrNull { it.contains(".m3u8", true) && !isNativeStreamFailed(it) }
                        if (pick != null) {
                          pendingWebResumeSeekMs = posMs
                          onStreamUrlIntercepted(pick, mapOf("Referer" to activeEmbedRefererUrl.ifBlank { currentUrl }), "WebView-PostStart")
                        }
                      }
                      if (durSec > 0.0) {
                        val durMs = (durSec * 1000.0).toLong().coerceAtLeast(0L)
                        webVideoDurationMs = durMs
                        webViewStatusBannerMessage = null
                        if (pendingWebResumeSeekMs > 15_000L && durSec > 20.0) {
                          val seekSec = (pendingWebResumeSeekMs / 1000.0).coerceIn(0.0, (durSec - 5.0).coerceAtLeast(0.0))
                          pendingWebResumeSeekMs = 0L
                          try {
                            webViewRef?.evaluateJavascript(
                              """
                              (function(){
                                try {
                                  var v = document.querySelector('video');
                                  if (!v) {
                                    var ifs = document.querySelectorAll('iframe');
                                    for (var i = 0; i < ifs.length; i++) {
                                      try {
                                        var sd = ifs[i].contentDocument || (ifs[i].contentWindow && ifs[i].contentWindow.document);
                                        if (sd) { v = sd.querySelector('video'); if (v) break; }
                                      } catch(ei) {}
                                    }
                                  }
                                  if (v && v.currentTime < 5) { v.currentTime = $seekSec; }
                                } catch(e) {}
                              })();
                              """.trimIndent(),
                              null
                            )
                          } catch (_: Throwable) {}
                        }
                        val nowMs = System.currentTimeMillis()
                        if (durMs > 30_000L && posMs >= (durMs * 0.90).toLong()) {
                          markCurrentPlayingMediaWatchedOnTraktNow(reason = "webview_90_percent", showToast = true)
                        }
                        if (durMs > 30_000L && posMs > 5_000L && !pausedFlag && (nowMs - lastWebProgressSavedAtMs >= 10_000L)) {
                          lastWebProgressSavedAtMs = nowMs
                          val currentWatchUrlForKey = activeWatchPageUrl.ifBlank { currentUrl }
                          val epNumForKey = extractEpisodeNumberFromText(currentWatchUrlForKey)
                            ?: extractEpisodeNumberFromText(pageTitle)
                            ?: if (seriesStructure.isSeries && seriesStructure.currentEpisodeNumber > 0) seriesStructure.currentEpisodeNumber else null
                          val seasonForKey = seriesStructure.selectedSeasonNumber.coerceAtLeast(1)
                          val rawTitleForKey = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } }
                          val webContentKey = TvPreferencesRepository.buildNormalizedContentKey(
                            rawTitle = rawTitleForKey,
                            seasonNumber = seasonForKey,
                            episodeNumber = epNumForKey,
                            isSeries = seriesStructure.isSeries || epNumForKey != null
                          )
                          if (webContentKey.isNotBlank()) {
                            repository.savePlaybackProgress(
                              contentKey = webContentKey,
                              displayTitle = standardizedMediaInfo.displayTitle.ifBlank { rawTitleForKey },
                              positionMs = posMs,
                              durationMs = durMs
                            )
                            val srvIdx = seriesStructure.watchServers.indexOfFirst {
                              it.name == activeServerName || it.embedUrl == currentUrl
                            }
                            repository.updateHistoryPlaybackMemory(
                              watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
                              portal = activePortal,
                              title = rawTitleForKey,
                              seasonNumber = seasonForKey,
                              episodeNumber = epNumForKey ?: 0,
                              isSeries = seriesStructure.isSeries || epNumForKey != null,
                              serverName = activeServerName,
                              serverIndex = srvIdx,
                              serverEmbedUrl = currentUrl,
                              positionMs = posMs,
                              durationMs = durMs
                            )
                          }
                        }
                      }
                      if (hasPlayable) {
                        val firstDetect = !webPlayableVideoDetected
                        webPlayableVideoDetected = true
                        webViewHasPlayableVideoRef.set(true)
                        showEmbedNoVideoBar = false
                        if (!isWebPageMode && firstDetect) {
                          applyWebViewVideoIsolationCss(webViewRef, webResizeNormalized)
                        }
                      }
                      isWebVideoPaused = pausedFlag
                    }
                  }
                } catch (_: Throwable) {}
              }
            } catch (_: Throwable) {}
            kotlinx.coroutines.delay(
              if (!videoAdvancingHeartbeatOnly) 1_000L
              else if (isWebPlayerControlsVisible) 1_500L
              else 2_500L
            )
          }
        }

        val pumpOn = isWebViewMounted && !showPrimaryNativePlayer && !isGeneralBrowserSession && activeSubtitleItem != null
        DisposableEffect(pumpOn, webViewServerLoadNonce, currentUrl) {
          try { if (pumpOn) webViewRef?.evaluateJavascript(JS_SUBTITLE_TIME_PUMP_START, null) } catch (_: Throwable) {}
          onDispose { try { webViewRef?.evaluateJavascript(JS_SUBTITLE_TIME_PUMP_STOP, null) } catch (_: Throwable) {} }
        }

        fun evaluateOnWebViewVideo(actionJsBody: String) {
          val js = """
            (function() {
              try {
                var runOnDoc = function(doc) {
                  if (!doc) return false;
                  var vids = doc.querySelectorAll('video');
                  var hit = false;
                  for (var i = 0; i < vids.length; i++) {
                    var v = vids[i];
                    $actionJsBody
                    hit = true;
                  }
                  var ifs = doc.querySelectorAll('iframe');
                  for (var j = 0; j < ifs.length; j++) {
                    try {
                      var sub = ifs[j].contentDocument || (ifs[j].contentWindow && ifs[j].contentWindow.document);
                      if (sub && runOnDoc(sub)) hit = true;
                    } catch(e) {}
                  }
                  return hit;
                };
                runOnDoc(document);
              } catch(e) {}
            })();
          """.trimIndent()
          try {
            webViewRef?.evaluateJavascript(js, null)
          } catch (_: Throwable) {}
        }

        fun applyWebViewAudioBoost(boostPct: Int) {
          val clamped = boostPct.coerceIn(0, 400)
          val htmlVol = if (clamped <= 100) (clamped / 100.0) else 1.0
          val gainVal = if (clamped > 100) (clamped / 100.0).coerceIn(1.0, 4.0) else 1.0
          val isMutedJs = if (clamped == 0) "true" else "false"
          evaluateOnWebViewVideo(
            """
            v.muted = $isMutedJs;
            v.volume = $htmlVol;
            try {
              if ($clamped > 100 && !v.__asserGainNode) {
                var AudioCtx = window.AudioContext || window.webkitAudioContext;
                if (AudioCtx) {
                  var ctx = new AudioCtx();
                  var src = ctx.createMediaElementSource(v);
                  var gain = ctx.createGain();
                  src.connect(gain);
                  gain.connect(ctx.destination);
                  v.__asserGainNode = gain;
                }
              }
              if (v.__asserGainNode) {
                v.__asserGainNode.gain.value = $gainVal;
              }
            } catch(ea) {}
            """.trimIndent()
          )
        }

        LaunchedEffect(audioBoostPercent, currentUrl, isWebViewMounted, webVideoDurationMs > 0L) {
          if (isWebViewMounted) {
            applyWebViewAudioBoost(audioBoostPercent)
          }
        }

        fun formatWebPlayerMs(ms: Long): String {
          val totalSec = (ms / 1000L).coerceAtLeast(0L)
          val hrs = totalSec / 3600L
          val mins = (totalSec % 3600L) / 60L
          val secs = totalSec % 60L
          return if (hrs > 0) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", hrs, mins, secs)
          } else {
            String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
          }
        }

        val isSeriesContentForNext = !isGeneralBrowserSession &&
          (seriesStructure.isSeries || seriesStructure.episodes.isNotEmpty() || standardizedMediaInfo.isSeries)
        val canShowNextEpisodeButton = isSeriesContentForNext && nextEpisodeItem != null
        val volumePopoverPositionProvider = remember {
          object : PopupPositionProvider {
            override fun calculatePosition(
              anchorBounds: IntRect,
              windowSize: IntSize,
              layoutDirection: LayoutDirection,
              popupContentSize: IntSize
            ): IntOffset {
              val marginPx = 12
              val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
                .coerceIn(marginPx, (windowSize.width - popupContentSize.width - marginPx).coerceAtLeast(marginPx))
              val spaceBelow = windowSize.height - anchorBounds.bottom - marginPx
              val y = if (spaceBelow >= popupContentSize.height) {
                anchorBounds.bottom + marginPx
              } else {
                (anchorBounds.top - popupContentSize.height - marginPx).coerceAtLeast(marginPx)
              }
              return IntOffset(x, y)
            }
          }
        }

        @Composable
        fun WebVolumeIconWithPopover(
          translucent: Boolean,
          buttonTestTag: String,
          modifier: Modifier = Modifier
        ) {
          val isMutedNow = audioBoostPercent == 0
          Box(modifier = modifier) {
            PlayerToolbarCapsuleButton(
              icon = if (isMutedNow) AppIcons.VolumeMute else AppIcons.VolumeUp,
              contentDescription = "التحكم في الصوت (${audioBoostPercent}%)",
              onClick = {
                webControlsAutoHideNonce += 1
                showWebVolumePopover = !showWebVolumePopover
              },
              isActive = showWebVolumePopover || audioBoostPercent > 100,
              iconTint = if (isMutedNow) AppColors.Danger else if (showWebVolumePopover || audioBoostPercent > 100) AppColors.Accent else AppColors.TextPrimary,
              testTag = buttonTestTag
            )

            if (showWebVolumePopover) {
              val webVolumeSliderFocusRequester = remember { FocusRequester() }
              val webVolumeSliderInteraction = remember { MutableInteractionSource() }
              val isWebVolumeSliderFocused by webVolumeSliderInteraction.collectIsFocusedAsState()
              LaunchedEffect(showWebVolumePopover) {
                delay(60L)
                requestFocusSafely(webVolumeSliderFocusRequester)
              }
              Popup(
                popupPositionProvider = volumePopoverPositionProvider,
                onDismissRequest = { showWebVolumePopover = false },
                properties = PopupProperties(focusable = true)
              ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                  Surface(
                    color = AppColors.Surface,
                    shape = AppRadius.CardShape,
                    border = BorderStroke(1.dp, AppColors.Border),
                    modifier = Modifier
                      .width(224.dp)
                      .testTag("webview_volume_popover")
                  ) {
                    Row(
                      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                      Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                          .weight(1f)
                          .heightIn(min = 40.dp)
                          .clip(AppRadius.ButtonShape)
                          .background(if (isWebVolumeSliderFocused) AppColors.SurfaceAlt else Color.Transparent)
                          .then(
                            if (isWebVolumeSliderFocused) {
                              Modifier.border(2.dp, AppColors.AccentFocus, AppRadius.ButtonShape)
                            } else {
                              Modifier
                            }
                          )
                          .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyDown) {
                              when (keyEvent.key) {
                                Key.DirectionLeft -> {
                                  webControlsAutoHideNonce += 1
                                  val next = (audioBoostPercent - 5).coerceIn(0, 400)
                                  repository.setAudioBoostPercent(next)
                                  applyWebViewAudioBoost(next)
                                  return@onPreviewKeyEvent true
                                }
                                Key.DirectionRight -> {
                                  webControlsAutoHideNonce += 1
                                  val next = (audioBoostPercent + 5).coerceIn(0, 400)
                                  repository.setAudioBoostPercent(next)
                                  applyWebViewAudioBoost(next)
                                  return@onPreviewKeyEvent true
                                }
                                Key.Back -> {
                                  showWebVolumePopover = false
                                  return@onPreviewKeyEvent true
                                }
                                else -> Unit
                              }
                            }
                            false
                          }
                          .focusRequester(webVolumeSliderFocusRequester)
                          .focusable(interactionSource = webVolumeSliderInteraction)
                      ) {
                        Slider(
                          value = audioBoostPercent.toFloat().coerceIn(0f, 400f),
                          onValueChange = { raw ->
                            webControlsAutoHideNonce += 1
                            val stepped = ((raw / 5f).roundToInt() * 5).coerceIn(0, 400)
                            repository.setAudioBoostPercent(stepped)
                            applyWebViewAudioBoost(stepped)
                          },
                          valueRange = 0f..400f,
                          colors = SliderDefaults.colors(
                            thumbColor = if (isMutedNow) AppColors.Danger else AppColors.Accent,
                            activeTrackColor = if (isMutedNow) AppColors.Danger else AppColors.Accent,
                            inactiveTrackColor = AppColors.Border
                          ),
                          modifier = Modifier
                            .fillMaxWidth()
                            .focusProperties { canFocus = false }
                            .testTag("slider_webview_volume_popover")
                        )
                      }

                      Text(
                        text = "${audioBoostPercent}%".toWesternDigits(),
                        color = if (isMutedNow) AppColors.Danger else if (audioBoostPercent > 100) AppColors.Accent else AppColors.TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("txt_webview_volume_popover_percent")
                      )
                    }
                  }
                }
              }
            }
          }
        }

        @Composable
        fun WebNextEpisodeIconButton(
          translucent: Boolean,
          buttonTestTag: String,
          modifier: Modifier = Modifier
        ) {
          PlayerToolbarCapsuleButton(
            icon = AppIcons.SkipNext,
            contentDescription = "تخطي للحلقة التالية",
            onClick = {
              webControlsAutoHideNonce += 1
              showWebVolumePopover = false
              nextEpisodeItem?.let { playNextEpisodeAutomatically(it) }
            },
            iconTint = AppColors.Accent,
            modifier = modifier,
            testTag = buttonTestTag
          )
        }

        val isWatchPageModeNow = isWebPageMode && showEmbedNoVideoBar
        var isPageModeBarDismissed by remember(currentUrl, activeServerName) { mutableStateOf(false) }
        var isPageModeBarAutoHidden by remember(currentUrl, activeServerName) { mutableStateOf(false) }
        var pageModeBarShowNonce by remember { mutableIntStateOf(0) }

        // Auto-hide the floating pill after 6s once loaded; re-show briefly on user tap/controls or playback error.
        LaunchedEffect(currentUrl, isWatchPageModeNow, pageModeBarShowNonce, isFullscreenVideo) {
          if (!isWatchPageModeNow || isFullscreenVideo || isPageModeBarDismissed) {
            return@LaunchedEffect
          }
          isPageModeBarAutoHidden = false
          kotlinx.coroutines.delay(6_000L)
          isPageModeBarAutoHidden = true
        }
        LaunchedEffect(webControlsAutoHideNonce) {
          if (webControlsAutoHideNonce > 0 && isWatchPageModeNow && !isFullscreenVideo) {
            isPageModeBarDismissed = false
            isPageModeBarAutoHidden = false
            pageModeBarShowNonce += 1
          }
        }
        LaunchedEffect(webViewStatusBannerMessage) {
          if (!webViewStatusBannerMessage.isNullOrBlank() && isWatchPageModeNow && !isFullscreenVideo) {
            isPageModeBarDismissed = false
            isPageModeBarAutoHidden = false
            pageModeBarShowNonce += 1
          }
        }

        val showPageModeActionBar = isWatchPageModeNow &&
          !isFullscreenVideo &&
          !isPageModeBarDismissed &&
          !isPageModeBarAutoHidden
        val renderedFloatingButtons = remember(canShowNextEpisodeButton, showPageModeActionBar) {
          buildList {
            if (canShowNextEpisodeButton) add("next_episode")
            if (showPageModeActionBar) {
              add("switch_server")
              add("exit_player")
            }
          }
        }
        LaunchedEffect(currentUrl, canShowNextEpisodeButton, showPageModeActionBar) {
          AppDiagnosticsLogger.log(
            "PlayerBar",
            "[PLAYER_BAR] webview_floating rendered buttons=${renderedFloatingButtons.joinToString(", ")}"
          )
        }
        val showWebFloatingControls = isWebPlayerControlsVisible
        LaunchedEffect(isGeneralBrowserSession) {
          if (!isGeneralBrowserSession) {
            AppDiagnosticsLogger.log("PlayerBar", "[PLAYER_BAR] clock_pinned=true")
          }
        }
        Column(
          modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .then(
              if (showWebFloatingControls) {
                Modifier.background(AppColors.TopBarBg)
              } else {
                Modifier
              }
            )
        ) {
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                if (showWebFloatingControls) {
                  Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                  ) {
                    val overlayTitle = standardizedMediaInfo.displayTitle.ifBlank { pageTitle.ifBlank { seriesStructure.seriesTitle } }
                    if (overlayTitle.isNotBlank() && !overlayTitle.equals("Asser TV", ignoreCase = true)) {
                      Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                          .background(AppColors.ToolbarButtonBg, AppRadius.PillShape)
                          .border(1.dp, AppColors.Border, AppRadius.PillShape)
                          .pointerInput(Unit) {
                            detectTapGestures(onTap = {
                              isWebPlayerControlsVisible = !isWebPlayerControlsVisible
                              webControlsAutoHideNonce += 1
                            })
                          }
                          .padding(horizontal = 10.dp, vertical = 5.dp)
                          .testTag("webview_top_left_episode_title_container")
                      ) {
                        Box(
                          modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(AppColors.Accent)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                          text = overlayTitle.toWesternDigits(),
                          color = AppColors.TextPrimary,
                          fontSize = 12.5.sp,
                          fontWeight = FontWeight.Bold,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                          modifier = Modifier.testTag("webview_top_left_episode_title")
                        )
                      }
                    }
                  }

                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                      .horizontalScroll(rememberScrollState())
                      .testTag("webview_top_end_controls")
                  ) {
                    // Page Mode <-> Player Mode manual toggle button ("الصفحة" / "المشغل")
                    PlayerToolbarCapsuleButton(
                      icon = if (isWebPageMode) AppIcons.Play else AppIcons.Globe,
                      label = if (isWebPageMode) "المشغل" else "الصفحة",
                      contentDescription = if (isWebPageMode) "المشغل" else "الصفحة",
                      isActive = isWebPageMode,
                      onClick = {
                        showWebVolumePopover = false
                        webControlsAutoHideNonce += 1
                        if (isWebPageMode) {
                          isWebPageMode = false
                          webViewPageModeRef.set(false)
                          showEmbedNoVideoBar = false
                          isWebPlayerControlsVisible = true
                          val canUseNative = !detectedVideoUrl.isNullOrBlank() &&
                            !isNativeStreamFailed(detectedVideoUrl)
                          if (canUseNative) {
                            preferNativePlayer = true
                            hardDestroyWebView("Switched back to player mode with detected stream")
                            playNativeVideoUrl = detectedVideoUrl
                          } else if (webPlayableVideoDetected) {
                            applyWebViewVideoIsolationCss(webViewRef, webResizeNormalized)
                          }
                        } else {
                          preferNativePlayer = false
                          enterWebPageMode(reason = "Manual toggle to Page Mode", noVideoDetected = false)
                        }
                      },
                      testTag = "btn_webview_page_mode_toggle"
                    )

                    // Aspect Ratio toggle button (ملاءمة / ملء / تمديد)
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.AspectRatio,
                      label = webResizeShortLabel,
                      contentDescription = "أبعاد الصورة: $webResizeShortLabel",
                      onClick = {
                        isWebPlayerControlsVisible = true
                        webControlsAutoHideNonce += 1
                        val nextMode = when (webResizeNormalized) {
                          TvPreferencesRepository.RESIZE_MODE_FIT -> TvPreferencesRepository.RESIZE_MODE_STRETCH
                          TvPreferencesRepository.RESIZE_MODE_STRETCH -> TvPreferencesRepository.RESIZE_MODE_FILL
                          else -> TvPreferencesRepository.RESIZE_MODE_FIT
                        }
                        repository.setVideoResizeMode(nextMode)
                        applyResizeModeToWebViewVideo(nextMode)
                      },
                      testTag = "btn_webview_aspect_ratio"
                    )

                    // Fullscreen toggle button (locks/unlocks landscape rotation)
                    PlayerToolbarCapsuleButton(
                      icon = if (isFullscreenVideo) AppIcons.Minimize else AppIcons.Maximize,
                      contentDescription = if (isFullscreenVideo) "إنهاء ملء الشاشة" else "ملء الشاشة",
                      onClick = {
                        isWebPlayerControlsVisible = true
                        webControlsAutoHideNonce += 1
                        toggleVideoFullscreen(!isFullscreenVideo)
                      },
                      testTag = "btn_webview_fullscreen"
                    )

                    // الحلقات button
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.ListEpisodes,
                      label = "الحلقات",
                      contentDescription = "الحلقات والمصادر",
                      isActive = isWatchSidePanelOpen,
                      onClick = { isWatchSidePanelOpen = true },
                      testTag = "btn_open_watch_side_panel"
                    )

                    // Next Episode button in top bar next to Episodes, Volume, Settings Gear, and Clock
                    if (canShowNextEpisodeButton) {
                      WebNextEpisodeIconButton(
                        translucent = true,
                        buttonTestTag = "btn_webview_top_next_episode"
                      )
                    }

                    // Compact Speaker + Anchored Floating Volume Popover in top bar
                    WebVolumeIconWithPopover(
                      translucent = true,
                      buttonTestTag = "btn_webview_top_volume"
                    )

                    // Quick Subtitles CC button in top bar right next to Speaker/Volume button
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.Subtitles,
                      label = "CC",
                      contentDescription = "الترجمة (CC)",
                      isActive = activeSubtitleItem != null,
                      onClick = {
                        webControlsAutoHideNonce += 1
                        showWebVolumePopover = false
                        showWebGearSettingsSheet = false
                        showSubtitlesDialog = true
                      },
                      testTag = "btn_webview_top_subtitles"
                    )

                    // Settings Gear button in top bar
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.Settings,
                      contentDescription = "إعدادات المشغل والسيرفرات",
                      isActive = showWebGearSettingsSheet,
                      onClick = {
                        webControlsAutoHideNonce += 1
                        showWebVolumePopover = false
                        showWebGearSettingsSheet = true
                      },
                      testTag = "btn_webview_top_settings_gear"
                    )
                  }
                }
              }

              if (!isGeneralBrowserSession) {
                PlayerOsClockOverlay(
                  modifier = Modifier.testTag("webview_player_os_clock_overlay")
                )
              }
            }
          }
          if (showWebFloatingControls) {
            HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
          }

          // Honest status message banner when a source asks for a human check or is down
          webViewStatusBannerMessage?.let { statusMsg ->
            Surface(
              color = AppColors.Surface.copy(alpha = 0.94f),
              shape = AppRadius.CardShape,
              border = BorderStroke(1.dp, AppColors.Danger),
              modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 4.dp, start = 14.dp, end = 14.dp)
                .testTag("webview_honest_source_status_banner")
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                Text(
                  text = statusMsg,
                  color = AppColors.Danger,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Bold
                )
                if (seriesStructure.watchServers.size > 1) {
                  val nextSrvBannerInteraction = remember { MutableInteractionSource() }
                  val isNextSrvBannerFocused by nextSrvBannerInteraction.collectIsFocusedAsState()
                  Surface(
                    onClick = {
                      handleServerFailureAndAdvance(
                        failedUrl = currentUrl,
                        isHumanCheck = statusMsg.contains("human check", ignoreCase = true),
                        detail = "Manual next server click"
                      )
                    },
                    interactionSource = nextSrvBannerInteraction,
                    color = AppColors.Accent,
                    shape = AppRadius.ButtonShape,
                    border = if (isNextSrvBannerFocused) BorderStroke(2.dp, Color.White) else null,
                    modifier = Modifier.testTag("btn_webview_status_next_server")
                  ) {
                    Text(
                      text = "السيرفر التالي",
                      color = Color.Black,
                      fontSize = 11.5.sp,
                      fontWeight = FontWeight.Bold,
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                  }
                }
              }
            }
          }

          // Unified Top Control Bar in WebView Mode (HIDDEN by default so the player stays clean; never at the bottom)
          if (showWebFloatingControls && showAppBottomBarInWebView && isWebPlayerControlsVisible && !isWebPageMode) {
          val isNarrowOrPortraitControls = isPortrait || configuration.screenWidthDp < 600
          val renderedWebBarButtons = remember(canShowNextEpisodeButton) {
            buildList {
              add("page_mode_toggle")
              add("play_pause")
              add("rewind_10s")
              add("forward_10s")
              add("subtitles")
              add("volume_icon")
              if (canShowNextEpisodeButton) add("next_episode")
              add("settings")
            }
          }
          LaunchedEffect(currentUrl, canShowNextEpisodeButton) {
            AppDiagnosticsLogger.log(
              "PlayerBar",
              "[PLAYER_BAR] webview_bar rendered buttons=${renderedWebBarButtons.joinToString(", ")}"
            )
          }
          val safeDurationMs = webVideoDurationMs.coerceAtLeast(1_000L)
          val sliderFraction = if (webVideoDurationMs > 0L) {
            (webVideoCurrentTimeMs.toFloat() / safeDurationMs.toFloat()).coerceIn(0f, 1f)
          } else 0f
          val currentTimestampLabel = formatWebPlayerMs(webVideoCurrentTimeMs)
          val durationTimestampLabel = if (webVideoDurationMs > 0L) formatWebPlayerMs(webVideoDurationMs) else "00:00"

          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Surface(
              color = AppColors.Surface.copy(alpha = 0.92f),
              shape = AppRadius.CardShape,
              border = BorderStroke(1.dp, AppColors.Border),
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("webview_unified_bottom_control_bar")
            ) {
              if (isNarrowOrPortraitControls) {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                  // Top Row (Full Width): Seekbar flanked by non-wrapping single-line timestamps
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Text(
                      text = currentTimestampLabel,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      softWrap = false
                    )
                    Slider(
                      value = sliderFraction,
                      onValueChange = { frac ->
                        webControlsAutoHideNonce += 1
                        if (webVideoDurationMs > 0L) {
                          val targetMs = (frac * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
                          webVideoCurrentTimeMs = targetMs
                          val targetSec = targetMs / 1000.0
                          evaluateOnWebViewVideo("v.currentTime = $targetSec;")
                        }
                      },
                      colors = SliderDefaults.colors(
                        thumbColor = AppColors.Accent,
                        activeTrackColor = AppColors.Accent,
                        inactiveTrackColor = AppColors.Border
                      ),
                      modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 28.dp)
                        .testTag("webview_player_seekbar")
                    )
                    Text(
                      text = durationTimestampLabel,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      softWrap = false
                    )
                  }

                  // Bottom Row (Action Controls): Play/Pause, -10s, +10s, Subtitles, Speaker 🔉, Next Episode ⏭️, Settings Gear ⚙️
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                  ) {
                    // Play / Pause button
                    WebPlayerFocusSquareBtn(
                      icon = if (isWebVideoPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                      contentDescription = if (isWebVideoPaused) "تشغيل" else "إيقاف مؤقت",
                      isPrimaryAccent = true,
                      onClick = {
                        webControlsAutoHideNonce += 1
                        isWebVideoPaused = !isWebVideoPaused
                        evaluateOnWebViewVideo("if (v.paused) { v.play(); } else { v.pause(); }")
                      },
                      testTag = "btn_webview_play_pause"
                    )

                    // -10s button
                    WebPlayerFocusSquareBtn(
                      icon = Icons.Default.Replay10,
                      contentDescription = "رجوع 10 ثواني",
                      onClick = {
                        webControlsAutoHideNonce += 1
                        webVideoCurrentTimeMs = (webVideoCurrentTimeMs - 10_000L).coerceAtLeast(0L)
                        evaluateOnWebViewVideo("v.currentTime = Math.max(0, (v.currentTime || 0) - 10);")
                      },
                      testTag = "btn_webview_rewind_10s"
                    )

                    // +10s button
                    WebPlayerFocusSquareBtn(
                      icon = Icons.Default.Forward10,
                      contentDescription = "تقديم 10 ثواني",
                      onClick = {
                        webControlsAutoHideNonce += 1
                        val maxDur = if (webVideoDurationMs > 0L) webVideoDurationMs else Long.MAX_VALUE
                        webVideoCurrentTimeMs = (webVideoCurrentTimeMs + 10_000L).coerceAtMost(maxDur)
                        evaluateOnWebViewVideo("v.currentTime = Math.min(v.duration || 999999, (v.currentTime || 0) + 10);")
                      },
                      testTag = "btn_webview_forward_10s"
                    )

                    // Subtitles CC button right next to Speaker/Volume button
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.Subtitles,
                      label = "CC",
                      contentDescription = "الترجمة (CC)",
                      isActive = activeSubtitleItem != null,
                      onClick = {
                        webControlsAutoHideNonce += 1
                        showWebVolumePopover = false
                        showSubtitlesDialog = true
                      },
                      testTag = "btn_webview_bottom_subtitles"
                    )

                    // Compact Speaker 🔉 + Anchored Floating Volume Popover
                    WebVolumeIconWithPopover(
                      translucent = false,
                      buttonTestTag = "btn_webview_bottom_volume"
                    )

                    // Fixed Next Episode button (hidden for movies or when no next episode exists)
                    if (canShowNextEpisodeButton) {
                      WebNextEpisodeIconButton(
                        translucent = false,
                        buttonTestTag = "btn_webview_bottom_next_episode"
                      )
                    }

                    // Settings Gear (⚙️) button opening the unified settings sheet
                    WebPlayerFocusSquareBtn(
                      icon = Icons.Default.Settings,
                      contentDescription = "إعدادات المشغل والسيرفرات",
                      isAccentBorder = true,
                      onClick = {
                        webControlsAutoHideNonce += 1
                        showWebVolumePopover = false
                        showWebGearSettingsSheet = true
                      },
                      testTag = "btn_webview_bottom_settings_gear"
                    )
                  }
                }
              } else {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  // Play / Pause button
                  WebPlayerFocusSquareBtn(
                    icon = if (isWebVideoPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (isWebVideoPaused) "تشغيل" else "إيقاف مؤقت",
                    isPrimaryAccent = true,
                    onClick = {
                      webControlsAutoHideNonce += 1
                      isWebVideoPaused = !isWebVideoPaused
                      evaluateOnWebViewVideo("if (v.paused) { v.play(); } else { v.pause(); }")
                    },
                    testTag = "btn_webview_play_pause"
                  )

                  // -10s button
                  WebPlayerFocusSquareBtn(
                    icon = Icons.Default.Replay10,
                    contentDescription = "رجوع 10 ثواني",
                    onClick = {
                      webControlsAutoHideNonce += 1
                      webVideoCurrentTimeMs = (webVideoCurrentTimeMs - 10_000L).coerceAtLeast(0L)
                      evaluateOnWebViewVideo("v.currentTime = Math.max(0, (v.currentTime || 0) - 10);")
                    },
                    testTag = "btn_webview_rewind_10s"
                  )

                  // +10s button
                  WebPlayerFocusSquareBtn(
                    icon = Icons.Default.Forward10,
                    contentDescription = "تقديم 10 ثواني",
                    onClick = {
                      webControlsAutoHideNonce += 1
                      val maxDur = if (webVideoDurationMs > 0L) webVideoDurationMs else Long.MAX_VALUE
                      webVideoCurrentTimeMs = (webVideoCurrentTimeMs + 10_000L).coerceAtMost(maxDur)
                      evaluateOnWebViewVideo("v.currentTime = Math.min(v.duration || 999999, (v.currentTime || 0) + 10);")
                    },
                    testTag = "btn_webview_forward_10s"
                  )

                  // Live Seekbar flanked by single-line non-wrapping timestamps
                  Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Text(
                      text = currentTimestampLabel,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      softWrap = false
                    )
                    Slider(
                      value = sliderFraction,
                      onValueChange = { frac ->
                        webControlsAutoHideNonce += 1
                        if (webVideoDurationMs > 0L) {
                          val targetMs = (frac * safeDurationMs).toLong().coerceIn(0L, safeDurationMs)
                          webVideoCurrentTimeMs = targetMs
                          val targetSec = targetMs / 1000.0
                          evaluateOnWebViewVideo("v.currentTime = $targetSec;")
                        }
                      },
                      colors = SliderDefaults.colors(
                        thumbColor = AppColors.Accent,
                        activeTrackColor = AppColors.Accent,
                        inactiveTrackColor = AppColors.Border
                      ),
                      modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 28.dp)
                        .testTag("webview_player_seekbar")
                    )
                    Text(
                      text = durationTimestampLabel,
                      color = AppColors.TextSecondary,
                      fontSize = 11.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      softWrap = false
                    )
                  }

                  // Subtitles CC button right next to Speaker/Volume button
                  PlayerToolbarCapsuleButton(
                    icon = AppIcons.Subtitles,
                    label = "CC",
                    contentDescription = "الترجمة (CC)",
                    isActive = activeSubtitleItem != null,
                    onClick = {
                      webControlsAutoHideNonce += 1
                      showWebVolumePopover = false
                      showSubtitlesDialog = true
                    },
                    testTag = "btn_webview_bottom_subtitles"
                  )

                  // Compact Speaker 🔉 + Anchored Floating Volume Popover
                  WebVolumeIconWithPopover(
                    translucent = false,
                    buttonTestTag = "btn_webview_bottom_volume"
                  )

                  // Fixed Next Episode button (hidden for movies or when no next episode exists)
                  if (canShowNextEpisodeButton) {
                    WebNextEpisodeIconButton(
                      translucent = false,
                      buttonTestTag = "btn_webview_bottom_next_episode"
                    )
                  }

                  // Settings Gear (⚙️) button opening the unified settings sheet
                  WebPlayerFocusSquareBtn(
                    icon = Icons.Default.Settings,
                    contentDescription = "إعدادات المشغل والسيرفرات",
                    isAccentBorder = true,
                    onClick = {
                      webControlsAutoHideNonce += 1
                      showWebVolumePopover = false
                      showWebGearSettingsSheet = true
                    },
                    testTag = "btn_webview_bottom_settings_gear"
                  )
                }
              }
            }
          }
        } else if (showPageModeActionBar) {
          // Page Mode fallback action bar ("سيرفر تاني", "خروج") at the TOP when no playable <video> is detected;
          // page_mode_toggle, volume_icon, next_episode, and settings stay in the auto-hiding top bar above it.
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Start
            ) {
              Box(
                modifier = Modifier
                  .weight(1f, fill = false)
                  .padding(end = 6.dp)
              ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                  Surface(
                    color = AppColors.Surface.copy(alpha = 0.92f),
                    shape = AppRadius.CardShape,
                    border = BorderStroke(1.dp, AppColors.Border),
                    modifier = Modifier.testTag("webview_page_mode_action_bar")
                  ) {
                    Row(
                      modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                      val switchSrvInteraction = remember { MutableInteractionSource() }
                      val isSwitchSrvFocused by switchSrvInteraction.collectIsFocusedAsState()
                      Surface(
                        onClick = {
                          showWebVolumePopover = false
                          val nextSrv = SearchAndSubtitlesService.pickNextHealthyServer(
                            servers = seriesStructure.watchServers,
                            currentEmbedUrl = currentUrl.ifBlank { activeEmbedRefererUrl },
                            triedUrlsInSession = failedServerEmbedUrls
                          )
                          if (nextSrv != null) {
                            handleServerFailureAndAdvance(
                              failedUrl = currentUrl.ifBlank { activeEmbedRefererUrl },
                              isHumanCheck = false,
                              detail = "Manual switch server from Page Mode"
                            )
                          } else {
                            webViewStatusBannerMessage = "المصدر غير متاح حاليا"
                            SafeToast.show(context, "لا توجد سيرفرات بديلة متاحة حالياً")
                          }
                        },
                        interactionSource = switchSrvInteraction,
                        color = AppColors.Accent,
                        shape = AppRadius.ButtonShape,
                        border = if (isSwitchSrvFocused) BorderStroke(2.dp, Color.White) else null,
                        modifier = Modifier
                          .heightIn(min = 48.dp)
                          .testTag("btn_page_mode_switch_server")
                      ) {
                        Box(
                          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                          contentAlignment = Alignment.Center
                        ) {
                          Text(
                            text = "سيرفر تاني",
                            color = Color.Black,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                          )
                        }
                      }

                      val exitPageInteraction = remember { MutableInteractionSource() }
                      val isExitPageFocused by exitPageInteraction.collectIsFocusedAsState()
                      Surface(
                        onClick = {
                          showWebVolumePopover = false
                          showWebGearSettingsSheet = false
                          playNativeVideoUrl = null
                          detectedVideoUrl = null
                          hardDestroyWebView("Exit player from Page Mode")
                          isHomeActive = true
                        },
                        interactionSource = exitPageInteraction,
                        color = if (isExitPageFocused) AppColors.DangerSubtle else AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(
                          width = if (isExitPageFocused) 2.dp else 1.dp,
                          color = if (isExitPageFocused) AppColors.AccentFocus else AppColors.Danger.copy(alpha = 0.7f)
                        ),
                        modifier = Modifier
                          .heightIn(min = 48.dp)
                          .testTag("btn_page_mode_exit_player")
                      ) {
                        Box(
                          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                          contentAlignment = Alignment.Center
                        ) {
                          Text(
                            text = "خروج",
                            color = AppColors.Danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                          )
                        }
                      }

                      val closePillInteraction = remember { MutableInteractionSource() }
                      val isClosePillFocused by closePillInteraction.collectIsFocusedAsState()
                      Surface(
                        onClick = {
                          isPageModeBarDismissed = true
                          isPageModeBarAutoHidden = true
                        },
                        interactionSource = closePillInteraction,
                        color = if (isClosePillFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(
                          width = if (isClosePillFocused) 2.dp else 1.dp,
                          color = if (isClosePillFocused) AppColors.AccentFocus else AppColors.Border
                        ),
                        modifier = Modifier
                          .size(48.dp)
                          .testTag("btn_page_mode_dismiss_pill")
                      ) {
                        Box(contentAlignment = Alignment.Center) {
                          Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "إخفاء الشريط",
                            tint = if (isClosePillFocused) AppColors.Accent else AppColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }
        }

        // Live synchronized Subtitle Cue Overlay when using Embedded WebView Player
        if (activeSubtitleItem != null) {
          ActiveSubtitleCueOverlay(
            activeSubtitle = activeSubtitleItem,
            currentPositionMs = webVideoCurrentTimeMs,
            subtitleStyle = subtitleStyle,
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 16.dp)
          )
        }

        // Compact Side Drawer (Servers & Settings) in WebView Mode (320dp-360dp right-aligned drawer, 4 compact sections)
        if (showWebGearSettingsSheet) {
          val webGearCloseFocusRequester = remember { FocusRequester() }
          TvOverlayFocusTrap(
            initialFocusRequester = webGearCloseFocusRequester,
            fallbackFocusRequester = webGearCloseFocusRequester,
            modifier = Modifier
              .fillMaxSize()
              .background(Color.Black.copy(alpha = 0.72f))
              .pointerInput(Unit) {
                detectTapGestures(onTap = { showWebGearSettingsSheet = false })
              },
            contentAlignment = Alignment.CenterEnd
          ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
              Surface(
                color = AppColors.Surface,
                shape = AppRadius.CardShape,
                border = BorderStroke(1.dp, AppColors.Border),
                modifier = Modifier
                  .widthIn(min = 320.dp, max = 360.dp)
                  .fillMaxHeight()
                  .padding(vertical = 8.dp, horizontal = 8.dp)
                  .pointerInput(Unit) {
                    detectTapGestures(onTap = {})
                  }
                  .testTag("webview_gear_settings_sheet")
              ) {
                Column(
                  modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                  // Compact Drawer Header
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Row(
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                      Icon(
                        imageVector = AppIcons.Settings,
                        contentDescription = null,
                        tint = AppColors.Accent,
                        modifier = Modifier.size(19.dp)
                      )
                      Column {
                        Text(
                          text = "إعدادات المشغل والسيرفرات",
                          color = AppColors.TextPrimary,
                          fontSize = 15.sp,
                          fontWeight = FontWeight.Bold
                        )
                        Text(
                          text = "السيرفر: $activeServerName",
                          color = AppColors.TextSecondary,
                          fontSize = 11.5.sp,
                          fontWeight = FontWeight.Medium
                        )
                      }
                    }

                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.Close,
                      contentDescription = "إغلاق",
                      onClick = { showWebGearSettingsSheet = false },
                      modifier = Modifier.focusRequester(webGearCloseFocusRequester),
                      testTag = "btn_close_webview_gear_sheet"
                    )
                  }

                  Spacer(modifier = Modifier.height(8.dp))
                  HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                  Spacer(modifier = Modifier.height(10.dp))

                  Column(
                    modifier = Modifier
                      .weight(1f)
                      .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                  ) {
                    // 1. السيرفرات (Available servers + Page/Player mode chip)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                      Text(
                        text = "1. السيرفرات (${seriesStructure.watchServers.size})",
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                      )
                      if (seriesStructure.watchServers.isNotEmpty()) {
                        FlowRow(
                          modifier = Modifier.fillMaxWidth(),
                          horizontalArrangement = Arrangement.spacedBy(8.dp),
                          verticalArrangement = Arrangement.spacedBy(8.dp),
                          maxItemsInEachRow = 3
                        ) {
                          seriesStructure.watchServers.forEach { srv ->
                            val isCurrentSrv = srv.name == activeServerName || srv.embedUrl == currentUrl
                            val srvInteraction = remember { MutableInteractionSource() }
                            val isSrvFocused by srvInteraction.collectIsFocusedAsState()
                            Surface(
                              onClick = {
                                showWebGearSettingsSheet = false
                                val prevStreamUrl = playNativeVideoUrl ?: detectedVideoUrl.orEmpty()
                                val prevSrvName = activeServerName
                                if (prevStreamUrl.isNotBlank() && !srv.name.equals(prevSrvName, ignoreCase = true)) {
                                  SearchAndSubtitlesService.extractCanonicalMediaKey(prevStreamUrl)
                                    .takeIf { it.isNotBlank() }
                                    ?.let { blockedWatchPageDefaultMediaKeys.add(it) }
                                }
                                resetEpisodeRecoveryState(clearFailedSets = false)
                                pendingTopCinemaServerClick = null
                                userManuallyDismissedNativePlayer = false
                                preferNativePlayer = true
                                activeEmbedRefererUrl = srv.embedUrl
                                activeServerName = srv.name
                                val gearShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
                                  standardizedMediaInfo.cleanTitle.ifBlank { seriesStructure.seriesTitle.ifBlank { lastSearchQuery } }
                                )
                                if (gearShowKey.isNotBlank()) {
                                  repository.setShowPreferredServer(
                                    showTitle = gearShowKey,
                                    serverName = srv.name,
                                    portalId = activePortal.id
                                  )
                                }
                                val chosenIdx = seriesStructure.watchServers.indexOfFirst {
                                  it.embedUrl == srv.embedUrl && it.name == srv.name
                                }
                                repository.updateHistoryPlaybackMemory(
                                  watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
                                  portal = activePortal,
                                  title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
                                  seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
                                  episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
                                  isSeries = seriesStructure.isSeries,
                                  serverName = srv.name,
                                  serverIndex = chosenIdx,
                                  serverEmbedUrl = srv.embedUrl
                                )
                                AppDiagnosticsLogger.activeServerName = srv.name
                                activeServerSelectionJob?.cancel()
                                activeServerSelectionJob = scope.launch {
                                  val watchReferer = activeWatchPageUrl.ifBlank { activePortal.homeUrl }
                                  val resolution = searchService.extractDirectStreamFromServer(
                                    embedUrl = srv.embedUrl,
                                    refererUrl = watchReferer
                                  )
                                  if (resolution.primaryStreamUrl.isNotBlank() && preferNativePlayer) {
                                    var chosenUrl = selectPreferredDirectStreamUrl(resolution.primaryStreamUrl, resolution.detectedQualities)
                                    activeEmbedRefererUrl = resolution.refererUrl.ifBlank { srv.embedUrl }
                                    var resolvedQuals = resolution.detectedQualities
                                    if (chosenUrl.isNotBlank() && isLikelySingleVariantChildPlaylistUrl(chosenUrl)) {
                                      val upgradedMaster = searchService.resolveMasterPlaylistUrl(
                                        m3u8Url = chosenUrl,
                                        refererUrl = activeEmbedRefererUrl,
                                        userAgentOverride = desktopChromeUa,
                                        blockedMediaKeys = failedMediaKeys.toSet()
                                      )
                                      if (upgradedMaster.isNotBlank() && upgradedMaster != chosenUrl && !isNativeStreamFailed(upgradedMaster)) {
                                        chosenUrl = upgradedMaster
                                        val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, activeEmbedRefererUrl, desktopChromeUa)
                                        if (masterQuals.isNotEmpty()) resolvedQuals = masterQuals
                                      }
                                    }
                                    detectedVideoUrl = chosenUrl
                                    detectedVideoHeaders = buildSourceBoundHeaders(
                                      refererUrl = activeEmbedRefererUrl,
                                      userAgent = desktopChromeUa,
                                      explicitOrigin = resolution.originUrl
                                    )
                                    if (resolvedQuals.isNotEmpty()) {
                                      mergeDetectedQualities(resolvedQuals)
                                    }
                                    hardDestroyWebView("Gear server switch resolved direct stream")
                                    playNativeVideoUrl = chosenUrl
                                  } else {
                                    val resolvedEmbedTarget = resolution.refererUrl.takeIf {
                                      it.startsWith("http", ignoreCase = true) && it.trimEnd('/') != watchReferer.trimEnd('/')
                                    } ?: srv.embedUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                                    if (resolvedEmbedTarget != null) {
                                      pendingTopCinemaServerClick = null
                                      loadServerIntoWebView(
                                        targetWebView = webViewRef,
                                        targetServerUrl = resolvedEmbedTarget,
                                        isDirectEmbed = true,
                                        portalRefererPageUrl = watchReferer,
                                        forceReload = true
                                      )
                                    } else {
                                      val srvNum = srv.embedUrl.removePrefix("topcinema-ajax://").split("|").getOrNull(2).orEmpty()
                                      pendingTopCinemaServerClick = if (srvNum.isNotBlank()) srvNum to srv.name else null
                                      loadServerIntoWebView(
                                        targetWebView = webViewRef,
                                        targetServerUrl = watchReferer,
                                        isDirectEmbed = false,
                                        portalRefererPageUrl = watchReferer,
                                        forceReload = true
                                      )
                                    }
                                  }
                                }
                                SafeToast.show(context, "جاري تشغيل: ${srv.name}")
                              },
                              interactionSource = srvInteraction,
                              color = if (isCurrentSrv || isSrvFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                              shape = AppRadius.ButtonShape,
                              border = BorderStroke(
                                width = if (isCurrentSrv || isSrvFocused) 2.dp else 1.dp,
                                color = if (isCurrentSrv || isSrvFocused) AppColors.Accent else AppColors.Border
                              ),
                              modifier = Modifier
                                .heightIn(min = 38.dp)
                                .testTag("web_gear_srv_${srv.id}")
                            ) {
                              Box(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                              ) {
                                Text(
                                  text = srv.name,
                                  color = if (isCurrentSrv || isSrvFocused) AppColors.Accent else AppColors.TextPrimary,
                                  fontSize = 12.sp,
                                  fontWeight = FontWeight.Bold
                                )
                              }
                            }
                          }
                        }
                      }

                      // Compact Page Mode / Player Mode switch chip
                      val pageModeToggleInteraction = remember { MutableInteractionSource() }
                      val isPageModeToggleFocused by pageModeToggleInteraction.collectIsFocusedAsState()
                      Surface(
                        onClick = {
                          showWebGearSettingsSheet = false
                          if (isWebPageMode) {
                            isWebPageMode = false
                            webViewPageModeRef.set(false)
                            showEmbedNoVideoBar = false
                            isWebPlayerControlsVisible = true
                            val canUseNative = !detectedVideoUrl.isNullOrBlank() &&
                              !isNativeStreamFailed(detectedVideoUrl)
                            if (canUseNative) {
                              preferNativePlayer = true
                              hardDestroyWebView("Gear toggle switched to player mode")
                              playNativeVideoUrl = detectedVideoUrl
                            } else if (webPlayableVideoDetected) {
                              applyWebViewVideoIsolationCss(webViewRef, webResizeNormalized)
                            }
                          } else {
                            preferNativePlayer = false
                            enterWebPageMode(reason = "Gear sheet toggle to Page Mode", noVideoDetected = false)
                          }
                        },
                        interactionSource = pageModeToggleInteraction,
                        color = if (isPageModeToggleFocused || isWebPageMode) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(
                          width = if (isPageModeToggleFocused) 2.dp else 1.dp,
                          color = if (isPageModeToggleFocused) AppColors.AccentFocus else if (isWebPageMode) AppColors.Accent else AppColors.Border
                        ),
                        modifier = Modifier
                          .fillMaxWidth()
                          .heightIn(min = 38.dp)
                          .testTag("btn_gear_webview_page_mode_toggle")
                      ) {
                        Row(
                          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                          Text(
                            text = if (isWebPageMode) "وضع العرض: الصفحة الكاملة" else "وضع العرض: المشغل المعزول",
                            color = AppColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                          )
                          Text(
                            text = if (isWebPageMode) "المشغل" else "الصفحة",
                            color = AppColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                          )
                        }
                      }
                    }

                    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

                    // 2. الجودة والترجمة (Vertical Quality AppListRows + Subtitles & Sync)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                      Text(
                        text = "2. الجودة والترجمة",
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                      )
                      val realHeightVariants = detectedVideoQualities
                        .filter {
                          it.height > 0 &&
                            it.id != TvPreferencesRepository.QUALITY_AUTO &&
                            it.id != TvPreferencesRepository.QUALITY_LOWEST &&
                            !it.isAuto
                        }
                        .distinctBy { it.height }
                        .sortedByDescending { it.height }
                      val maxH = realHeightVariants.firstOrNull()?.height ?: 0
                      val minH = realHeightVariants.lastOrNull()?.height ?: 0
                      val orderedGearQualities = buildList {
                        add(
                          VideoQualityOption(
                            id = TvPreferencesRepository.QUALITY_AUTO,
                            label = if (maxH > 0) "تلقائي (أعلى ${maxH}p)" else "تلقائي",
                            height = 0,
                            streamUrl = "",
                            isAuto = true
                          )
                        )
                        addAll(
                          realHeightVariants.map { variant ->
                            val badge = when {
                              variant.height >= 1080 -> "Full HD"
                              variant.height >= 720 -> "HD"
                              else -> "SD"
                            }
                            variant.copy(label = "${variant.height}p • $badge")
                          }
                        )
                        add(
                          VideoQualityOption(
                            id = TvPreferencesRepository.QUALITY_LOWEST,
                            label = if (minH > 0) "توفير الباقة (${minH}p)" else "توفير الباقة (أقل جودة)",
                            height = 0,
                            streamUrl = "",
                            isAuto = false
                          )
                        )
                      }
                      val normalizedCurrentQ = TvPreferencesRepository.normalizeQualityId(currentVideoQuality)
                      Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        orderedGearQualities.forEachIndexed { idx, qOpt ->
                          val isSelected = normalizedCurrentQ == qOpt.id ||
                            (qOpt.height > 0 && normalizedCurrentQ == qOpt.height.toString())
                          AppListRow(
                            icon = AppIcons.Sliders,
                            title = qOpt.label,
                            isActive = isSelected,
                            badgeText = if (isSelected) "مفعّل" else null,
                            showDivider = idx < orderedGearQualities.lastIndex,
                            onClick = {
                              applyVideoQualityInPlayer(qOpt.id, qOpt.label, qOpt.streamUrl)
                              showWebGearSettingsSheet = false
                            },
                            testTag = "web_gear_quality_${qOpt.id}"
                          )
                        }
                      }
                      if (realHeightVariants.size <= 1 && detectedVideoQualities.isNotEmpty()) {
                        Text(
                          text = "هذا السيرفر يبث بجودة واحدة فقط — جرب سيرفر آخر للجودات المتعددة",
                          color = AppColors.TextSecondary,
                          fontSize = 11.5.sp,
                          modifier = Modifier
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("web_gear_quality_single_variant_hint")
                        )
                      }

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        val subSheetInteraction = remember { MutableInteractionSource() }
                        val isSubSheetFocused by subSheetInteraction.collectIsFocusedAsState()
                        Surface(
                          onClick = {
                            showWebGearSettingsSheet = false
                            showSubtitlesDialog = true
                          },
                          interactionSource = subSheetInteraction,
                          color = if (isSubSheetFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                          shape = AppRadius.ButtonShape,
                          border = BorderStroke(
                            width = if (isSubSheetFocused) 2.dp else 1.dp,
                            color = if (isSubSheetFocused) AppColors.AccentFocus else AppColors.Border
                          ),
                          modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                        ) {
                          Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                          ) {
                            Icon(
                              imageVector = AppIcons.Subtitles,
                              contentDescription = null,
                              tint = AppColors.Accent,
                              modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                              text = "الترجمة والتزامن",
                              color = AppColors.TextPrimary,
                              fontSize = 12.sp,
                              fontWeight = FontWeight.Bold
                            )
                          }
                        }

                        val clearSubInteraction = remember { MutableInteractionSource() }
                        val isClearSubFocused by clearSubInteraction.collectIsFocusedAsState()
                        Surface(
                          onClick = {
                            val nextVal = !clearSubtitleOnEpisodeChange
                            repository.setClearSubtitleOnEpisodeChangeEnabled(nextVal)
                          },
                          interactionSource = clearSubInteraction,
                          color = if (isClearSubFocused || clearSubtitleOnEpisodeChange) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                          shape = AppRadius.ButtonShape,
                          border = BorderStroke(
                            width = if (isClearSubFocused) 2.dp else 1.dp,
                            color = if (isClearSubFocused) AppColors.AccentFocus else if (clearSubtitleOnEpisodeChange) AppColors.Accent else AppColors.Border
                          ),
                          modifier = Modifier
                            .heightIn(min = 38.dp)
                            .testTag("btn_toggle_clear_subtitle_on_episode_change")
                        ) {
                          Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                          ) {
                            Text(
                              text = if (clearSubtitleOnEpisodeChange) "مسح بالحلقة: مفعّل" else "مسح بالحلقة: متوقف",
                              color = if (clearSubtitleOnEpisodeChange) AppColors.Accent else AppColors.TextSecondary,
                              fontSize = 11.5.sp,
                              fontWeight = FontWeight.SemiBold
                            )
                          }
                        }
                      }
                    }

                    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

                    // 3. الصوت والأبعاد (Audio boost 100%-400% + Aspect Ratio)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                      Text(
                        text = "3. الصوت والأبعاد (${audioBoostPercent}% • $webResizeShortLabel)",
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                      )
                      FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        maxItemsInEachRow = 4
                      ) {
                        listOf(100, 150, 250, 400).forEach { preset ->
                          val isBoostSelected = audioBoostPercent == preset
                          val webBoostInteraction = remember { MutableInteractionSource() }
                          val isWebBoostFocused by webBoostInteraction.collectIsFocusedAsState()
                          Surface(
                            onClick = {
                              repository.setAudioBoostPercent(preset)
                              applyWebViewAudioBoost(preset)
                            },
                            interactionSource = webBoostInteraction,
                            color = if (isWebBoostFocused || isBoostSelected) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                            shape = AppRadius.ButtonShape,
                            border = BorderStroke(
                              width = if (isWebBoostFocused || isBoostSelected) 2.dp else 1.dp,
                              color = if (isWebBoostFocused) AppColors.AccentFocus else if (isBoostSelected) AppColors.Accent else AppColors.Border
                            ),
                            modifier = Modifier
                              .heightIn(min = 36.dp)
                              .testTag("web_gear_audio_preset_$preset")
                          ) {
                            Box(
                              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                              contentAlignment = Alignment.Center
                            ) {
                              Text(
                                text = "${preset}%",
                                color = if (isWebBoostFocused || isBoostSelected) AppColors.Accent else AppColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                              )
                            }
                          }
                        }
                      }

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        listOf(
                          TvPreferencesRepository.RESIZE_MODE_FIT to "ملاءمة",
                          TvPreferencesRepository.RESIZE_MODE_FILL to "ملء",
                          TvPreferencesRepository.RESIZE_MODE_STRETCH to "تمديد"
                        ).forEach { (modeId, modeLabel) ->
                          val isModeSelected = webResizeNormalized == modeId
                          val webModeInteraction = remember { MutableInteractionSource() }
                          val isWebModeFocused by webModeInteraction.collectIsFocusedAsState()
                          Surface(
                            onClick = {
                              repository.setVideoResizeMode(modeId)
                              applyResizeModeToWebViewVideo(modeId)
                            },
                            interactionSource = webModeInteraction,
                            color = if (isWebModeFocused || isModeSelected) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                            shape = AppRadius.ButtonShape,
                            border = BorderStroke(
                              width = if (isWebModeFocused || isModeSelected) 2.dp else 1.dp,
                              color = if (isWebModeFocused) AppColors.AccentFocus else if (isModeSelected) AppColors.Accent else AppColors.Border
                            ),
                            modifier = Modifier
                              .weight(1f)
                              .heightIn(min = 36.dp)
                          ) {
                            Box(
                              modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                              contentAlignment = Alignment.Center
                            ) {
                              Text(
                                text = modeLabel,
                                color = if (isWebModeFocused || isModeSelected) AppColors.Accent else AppColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                              )
                            }
                          }
                        }
                      }
                    }

                    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

                    // 4. إجراءات سريعة (Favorite, Episodes list, Show/Hide top bar)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                      Text(
                        text = "4. إجراءات سريعة",
                        color = AppColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                      )

                      val webFavTargetUrl = activeWatchPageUrl.ifBlank { currentUrl.ifBlank { activePortal.homeUrl } }
                      val webFavPinnedServer = activeServerName.trim().ifBlank {
                        seriesStructure.watchServers.firstOrNull {
                          it.embedUrl == currentUrl || it.embedUrl == activeEmbedRefererUrl
                        }?.name.orEmpty()
                      }
                      val isWebMediaBookmarked = bookmarks.any { it.url == webFavTargetUrl }

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        val webFavInteraction = remember { MutableInteractionSource() }
                        val isWebFavFocused by webFavInteraction.collectIsFocusedAsState()
                        Surface(
                          onClick = {
                            if (webFavTargetUrl.isNotBlank()) {
                              val existing = repository.getBookmarks().firstOrNull { it.url == webFavTargetUrl }
                              if (existing != null) {
                                repository.removeBookmark(existing.id)
                                SafeToast.show(context, "تمت الإزالة من المفضلة")
                              } else {
                                val favTitle = standardizedMediaInfo.cleanTitle
                                  .ifBlank { seriesStructure.seriesTitle }
                                  .ifBlank { pageTitle }
                                  .ifBlank { lastSearchQuery }
                                  .ifBlank { activePortal.displayNameArabic }
                                repository.addBookmark(
                                  title = favTitle,
                                  url = webFavTargetUrl,
                                  portal = activePortal,
                                  preferredServerName = webFavPinnedServer
                                )
                                if (webFavPinnedServer.isNotBlank()) {
                                  val favShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(favTitle).ifBlank { favTitle }
                                  repository.saveShowPlaybackOverride(
                                    showTitle = favShowKey,
                                    serverName = webFavPinnedServer,
                                    portalId = activePortal.id
                                  )
                                }
                                val favMsg = if (webFavPinnedServer.isNotBlank()) {
                                  "تمت الإضافة إلى المفضلة (سيرفر: $webFavPinnedServer)"
                                } else {
                                  "تمت الإضافة إلى المفضلة"
                                }
                                SafeToast.show(context, favMsg)
                              }
                            }
                          },
                          interactionSource = webFavInteraction,
                          color = if (isWebFavFocused || isWebMediaBookmarked) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                          shape = AppRadius.ButtonShape,
                          border = BorderStroke(
                            width = if (isWebFavFocused) 2.dp else 1.dp,
                            color = if (isWebFavFocused) AppColors.AccentFocus else if (isWebMediaBookmarked) AppColors.Accent else AppColors.Border
                          ),
                          modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                            .testTag("btn_webview_gear_favorite")
                        ) {
                          Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                          ) {
                            Icon(
                              imageVector = AppIcons.Bookmark,
                              contentDescription = if (isWebMediaBookmarked) "إزالة من المفضلة" else "إضافة إلى المفضلة",
                              tint = if (isWebFavFocused || isWebMediaBookmarked) AppColors.Accent else AppColors.TextSecondary,
                              modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                              text = if (isWebMediaBookmarked) "في المفضلة" else "إضافة للمفضلة",
                              color = if (isWebFavFocused || isWebMediaBookmarked) AppColors.Accent else AppColors.TextPrimary,
                              fontSize = 12.sp,
                              fontWeight = FontWeight.Bold,
                              maxLines = 1
                            )
                          }
                        }

                        val webEpSheetInteraction = remember { MutableInteractionSource() }
                        val isWebEpSheetFocused by webEpSheetInteraction.collectIsFocusedAsState()
                        Surface(
                          onClick = {
                            showWebGearSettingsSheet = false
                            isWatchSidePanelOpen = true
                          },
                          interactionSource = webEpSheetInteraction,
                          color = if (isWebEpSheetFocused) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                          shape = AppRadius.ButtonShape,
                          border = BorderStroke(
                            width = if (isWebEpSheetFocused) 2.dp else 1.dp,
                            color = if (isWebEpSheetFocused) AppColors.AccentFocus else AppColors.Border
                          ),
                          modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 38.dp)
                        ) {
                          Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                          ) {
                            Icon(
                              imageVector = AppIcons.ListEpisodes,
                              contentDescription = null,
                              tint = AppColors.Accent,
                              modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                              text = "الحلقات والمواسم",
                              color = if (isWebEpSheetFocused) AppColors.Accent else AppColors.TextPrimary,
                              fontSize = 12.sp,
                              fontWeight = FontWeight.Bold,
                              maxLines = 1
                            )
                          }
                        }
                      }

                      // Toggle to show/hide top control bar in WebView mode
                      val webBarToggleInteraction = remember { MutableInteractionSource() }
                      val isWebBarToggleFocused by webBarToggleInteraction.collectIsFocusedAsState()
                      Surface(
                        onClick = {
                          val nextShow = !showAppBottomBarInWebView
                          showAppBottomBarInWebView = nextShow
                          isWebPlayerControlsVisible = nextShow
                          if (nextShow) {
                            webControlsAutoHideNonce += 1
                          }
                        },
                        interactionSource = webBarToggleInteraction,
                        color = if (isWebBarToggleFocused || showAppBottomBarInWebView) AppColors.AccentSubtle else AppColors.SurfaceAlt,
                        shape = AppRadius.ButtonShape,
                        border = BorderStroke(
                          width = if (isWebBarToggleFocused) 2.dp else 1.dp,
                          color = if (isWebBarToggleFocused) AppColors.AccentFocus else if (showAppBottomBarInWebView) AppColors.Accent else AppColors.Border
                        ),
                        modifier = Modifier
                          .fillMaxWidth()
                          .heightIn(min = 38.dp)
                          .testTag("btn_toggle_webview_app_bottom_bar")
                      ) {
                        Row(
                          modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                          Text(
                            text = "شريط التحكم العلوي",
                            color = AppColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                          )
                          Text(
                            text = if (showAppBottomBarInWebView) "ظاهر (إخفاء)" else "مخفي (إظهار)",
                            color = AppColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                          )
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }

      // Loading state directly on the video area itself (spinner + title, never a list of servers)
      if (showScrapingStreamOverlay) {
        val loadingTitle = standardizedMediaInfo.displayTitle
          .ifBlank { pageTitle.ifBlank { lastSearchQuery.ifBlank { activePortal.displayNameArabic } } }
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(AppColors.Background),
          contentAlignment = Alignment.Center
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
          ) {
            CircularProgressIndicator(
              color = AppColors.Accent,
              strokeWidth = 2.5.dp,
              modifier = Modifier.size(36.dp)
            )
            Text(
              text = loadingTitle.toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "جاري تجهيز التشغيل...",
              color = AppColors.TextSecondary,
              fontSize = 13.sp
            )
          }
        }
      }

      if (showPrimaryNativePlayer) {
        val currentWatchUrlForKey = activeWatchPageUrl.ifBlank { currentUrl }
        val isMoviePlaybackNow = currentWatchUrlForKey.contains("/movie/", ignoreCase = true) ||
          currentWatchUrlForKey.contains("/movies/", ignoreCase = true) ||
          currentWatchUrlForKey.contains("فيلم") ||
          pageTitle.contains("فيلم") ||
          (!seriesStructure.isSeries && seriesStructure.seasons.isEmpty() && seriesStructure.episodes.isEmpty())
        val activeEpNumForKey = if (isMoviePlaybackNow) {
          null
        } else {
          extractEpisodeNumberFromText(currentWatchUrlForKey)
            ?: extractEpisodeNumberFromText(pageTitle)
            ?: if (seriesStructure.isSeries && seriesStructure.currentEpisodeNumber > 0) {
              seriesStructure.currentEpisodeNumber
            } else {
              null
            }
        }
        val activeSeasonForKey = if (isMoviePlaybackNow) 0 else seriesStructure.selectedSeasonNumber.coerceAtLeast(1)
        val rawTitleForKey = seriesStructure.seriesTitle.ifBlank {
          pageTitle.ifBlank { lastSearchQuery }
        }
        val activeContentKey = remember(
          rawTitleForKey,
          activeSeasonForKey,
          activeEpNumForKey,
          seriesStructure.isSeries,
          isMoviePlaybackNow
        ) {
          TvPreferencesRepository.buildNormalizedContentKey(
            rawTitle = rawTitleForKey,
            seasonNumber = if (isMoviePlaybackNow) null else activeSeasonForKey,
            episodeNumber = activeEpNumForKey,
            isSeries = !isMoviePlaybackNow && (seriesStructure.isSeries || activeEpNumForKey != null)
          )
        }
        val resumeHint = remember(activeContentKey, currentWatchUrlForKey) {
          repository.getBestResumeHint(activeContentKey)
        }

        val activeShowCleanForWatched = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
          standardizedMediaInfo.cleanTitle.ifBlank { rawTitleForKey }
        ).ifBlank { rawTitleForKey }
        val activeEpNumResolved = if (isMoviePlaybackNow) {
          0
        } else {
          (activeEpNumForKey ?: standardizedMediaInfo.episodeNumber ?: 0).coerceAtLeast(0)
        }
        val activeSeasonResolved = if (isMoviePlaybackNow || activeEpNumResolved <= 0) {
          0
        } else {
          (standardizedMediaInfo.seasonNumber ?: activeSeasonForKey).coerceAtLeast(1)
        }
        val currentEpWatchedKey = if (activeEpNumResolved > 0) {
          TvPreferencesRepository.buildEpisodeWatchedKey(activeShowCleanForWatched, activeSeasonResolved, activeEpNumResolved)
        } else {
          ""
        }
        val isCurrentEpWatchedInPlayer = currentEpWatchedKey.isNotBlank() && watchedEpisodes.contains(currentEpWatchedKey)
        val activeSrvIdxForPlayer = seriesStructure.watchServers.indexOfFirst {
          (activeServerName.isNotBlank() && it.name.equals(activeServerName, ignoreCase = true)) ||
            (activeEmbedRefererUrl.isNotBlank() && it.embedUrl.equals(activeEmbedRefererUrl, ignoreCase = true))
        }

        NativeTvExoPlayer(
          videoUrl = playNativeVideoUrl ?: "",
          title = standardizedMediaInfo.displayTitle,
          refererUrl = activeEmbedRefererUrl.ifBlank { currentUrl.ifBlank { activeWatchPageUrl } },
          capturedHeaders = detectedVideoHeaders,
          userAgent = desktopChromeUa,
          selectedQuality = currentVideoQuality,
          selectedResizeMode = currentVideoResizeMode,
          onSelectResizeMode = { mode ->
            repository.setVideoResizeMode(mode)
          },
          availableQualities = detectedVideoQualities,
          onSelectQualityOption = { option ->
            applyVideoQualityInPlayer(option.id, option.label, option.streamUrl)
          },
          activeSubtitle = activeSubtitleItem,
          subtitleStyle = subtitleStyle,
          onUpdateSubtitleStyle = { newStyle ->
            repository.setSubtitleStyle(newStyle)
          },
          nextEpisodeTitle = nextEpisodeItem?.let { ep ->
            buildCleanEpisodeNavTitle(ep.seasonNumber, ep.episodeNumber, ep.title)
          },
          isAutoPlayNextEnabled = autoPlayNextEpisode,
          onToggleAutoPlayNext = { enabled ->
            repository.setAutoPlayNextEpisodeEnabled(enabled)
          },
          isClearSubtitleOnEpisodeChange = clearSubtitleOnEpisodeChange,
          onToggleClearSubtitleOnEpisodeChange = { enabled ->
            repository.setClearSubtitleOnEpisodeChangeEnabled(enabled)
          },
          onPlayNextEpisode = {
            nextEpisodeItem?.let { playNextEpisodeAutomatically(it) }
          },
          contentKey = activeContentKey,
          savedResumePositionMs = maxOf(resumeHint.positionMs, pendingWebResumeSeekMs),
          savedResumePercent = resumeHint.progressPercent,
          resumeFromTraktSync = resumeHint.fromTraktSync,
          onSavePlaybackProgress = { posMs, durMs ->
            if (activeContentKey.isNotBlank()) {
              repository.savePlaybackProgress(
                contentKey = activeContentKey,
                displayTitle = pageTitle.ifBlank { rawTitleForKey },
                positionMs = posMs,
                durationMs = durMs
              )
              val activeSrvIdx = seriesStructure.watchServers.indexOfFirst {
                it.name == activeServerName || it.embedUrl == activeEmbedRefererUrl
              }
              repository.updateHistoryPlaybackMemory(
                watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
                portal = activePortal,
                title = rawTitleForKey,
                seasonNumber = activeSeasonResolved,
                episodeNumber = activeEpNumResolved,
                isSeries = !isMoviePlaybackNow && (seriesStructure.isSeries || activeEpNumResolved > 0),
                serverName = activeServerName,
                serverIndex = activeSrvIdx,
                serverEmbedUrl = activeEmbedRefererUrl.ifBlank { playNativeVideoUrl.orEmpty() },
                positionMs = posMs,
                durationMs = durMs
              )
            }
          },
          onClearPlaybackProgress = {
            if (activeContentKey.isNotBlank()) {
              repository.clearPlaybackProgress(activeContentKey)
            }
          },
          isFullscreen = isFullscreenVideo,
          onToggleFullscreen = {
            toggleVideoFullscreen(!isFullscreenVideo)
          },
          onOpenSubtitles = {
            showSubtitlesDialog = true
          },
          onOpenDiagnostics = {
            showDiagnosticsDialog = true
          },
          onCastToTv = { posMs, _, activeHeight ->
            val watchUrlSnapshot = activeWatchPageUrl.ifBlank { currentUrl }
            val streamUrl = playNativeVideoUrl.orEmpty()
            val hasWatchLink = watchUrlSnapshot.startsWith("http", ignoreCase = true)
            if (hasWatchLink || streamUrl.isNotBlank()) {
              val refererForCast = activeEmbedRefererUrl.ifBlank { currentUrl.ifBlank { activeWatchPageUrl } }
              val effectiveQuality = if (activeHeight > 0) activeHeight.toString() else currentVideoQuality
              val titleSnapshot = standardizedMediaInfo.displayTitle.ifBlank { pageTitle }
              val isSeriesCast = !isMoviePlaybackNow && (seriesStructure.isSeries || activeEpNumResolved > 0)
              val castEpisodes = if (isSeriesCast) {
                seriesStructure.episodes
                  .filter { it.url.isNotBlank() && it.episodeNumber > 0 }
                  .take(com.example.cast.CastProtocol.MAX_CAST_EPISODES)
                  .map { ep ->
                    com.example.cast.CastEpisodeSummary(
                      number = ep.episodeNumber,
                      title = ep.title,
                      url = ep.url,
                      seasonNumber = if (ep.seasonNumber > 0) ep.seasonNumber else activeSeasonResolved
                    )
                  }
              } else {
                emptyList()
              }
              val nextCastEpItem = nextEpisodeItem
              // Prefer True Link-Handover (mediaUrl = "" when watchPageUrl is valid) so TV scrapes on its OWN IP!
              val sendMediaUrl = if (hasWatchLink) "" else streamUrl
              val castHeaders = if (sendMediaUrl.isNotBlank()) {
                com.example.cast.CastTvPlaybackCoordinator.buildCastHeadersWithOptionalCookie(
                  refererUrl = refererForCast,
                  userAgent = desktopChromeUa,
                  mediaUrl = sendMediaUrl,
                  existingHeaders = detectedVideoHeaders
                )
              } else emptyMap()
              val altServers = seriesStructure.watchServers.map { srv ->
                com.example.cast.CastAlternativeServer(
                  name = srv.name,
                  embedUrl = srv.embedUrl,
                  isDirectEmbed = srv.isDirectEmbed,
                  directStreamUrl = if (hasWatchLink) "" else srv.directStreamUrl
                )
              }
              castManager.castNowOrPrompt(
                request = com.example.cast.CastPlayRequest(
                  mediaUrl = sendMediaUrl,
                  title = titleSnapshot,
                  refererUrl = if (hasWatchLink) "" else refererForCast,
                  userAgent = desktopChromeUa,
                  headers = castHeaders,
                  subtitleUrl = activeSubtitleItem?.downloadUrl.orEmpty(),
                  startPositionMs = posMs,
                  resumePositionMs = posMs,
                  watchPageUrl = watchUrlSnapshot,
                  portalId = activePortal.id,
                  serverName = activeServerName,
                  preferredServerName = activeServerName,
                  selectedServerIndex = activeSrvIdxForPlayer,
                  alternativeServers = altServers,
                  selectedQuality = effectiveQuality,
                  mediaType = if (isSeriesCast) "tv" else "movie",
                  seriesTitle = activeShowCleanForWatched,
                  seasonNumber = if (isSeriesCast) activeSeasonResolved else 0,
                  episodeNumber = if (isSeriesCast) activeEpNumResolved else 0,
                  episodes = castEpisodes,
                  nextEpisodeUrl = nextCastEpItem?.url.orEmpty(),
                  nextEpisodeTitle = nextCastEpItem?.let { ep ->
                    buildCleanEpisodeNavTitle(ep.seasonNumber, ep.episodeNumber, ep.title)
                  }.orEmpty()
                ),
                onToast = { msg -> SafeToast.show(context, msg) },
                onCastDispatched = {
                  // Clean phone hand-off: save exact timestamp, release local ExoPlayer/WebView,
                  // and keep phone on Remote Controller sheet (NEVER dump back to Search!).
                  if (activeContentKey.isNotBlank() && posMs > 15_000L) {
                    repository.savePlaybackProgress(
                      contentKey = activeContentKey,
                      displayTitle = titleSnapshot,
                      positionMs = posMs,
                      durationMs = 0L
                    )
                  }
                  resetPlayerStateOnExit(clearWebView = true)
                }
              )
            }
          },
          audioBoostPercent = audioBoostPercent,
          onAudioBoostChanged = { pct ->
            repository.setAudioBoostPercent(pct)
          },
          isCurrentEpisodeWatched = isCurrentEpWatchedInPlayer,
          onScrobbleEvent = { action, progressPct ->
            if (activeShowCleanForWatched.isNotBlank()) {
              sendPlayerScrobbleToTrakt(
                showTitle = activeShowCleanForWatched,
                seasonNumber = if (activeEpNumResolved > 0) activeSeasonResolved else 0,
                episodeNumber = activeEpNumResolved,
                action = action,
                progressPercent = progressPct,
                extraAliases = listOf(seriesStructure.seriesTitle, standardizedMediaInfo.cleanTitle, lastSearchQuery, pageTitle)
              )
            }
          },
          onAutoMarkWatched = {
            markCurrentPlayingMediaWatchedOnTraktNow(
              reason = "exoplayer_85_percent",
              showToast = true
            )
          },
          onToggleWatchedManual = {
            if (activeShowCleanForWatched.isNotBlank()) {
              if (activeEpNumResolved > 0) {
                syncPlayerEpisodeWithTrakt(
                  showTitle = activeShowCleanForWatched,
                  seasonNumber = activeSeasonResolved,
                  episodeNumber = activeEpNumResolved,
                  markWatched = !isCurrentEpWatchedInPlayer,
                  useScrobbleStop = false,
                  showToast = true,
                  extraAliases = listOf(seriesStructure.seriesTitle, standardizedMediaInfo.cleanTitle, lastSearchQuery, pageTitle)
                )
              } else {
                sendPlayerScrobbleToTrakt(
                  showTitle = activeShowCleanForWatched,
                  seasonNumber = 0,
                  episodeNumber = 0,
                  action = "stop",
                  progressPercent = 100f,
                  extraAliases = listOf(seriesStructure.seriesTitle, standardizedMediaInfo.cleanTitle, lastSearchQuery, pageTitle)
                )
                repository.removeMovieFromContinueWatching(activeShowCleanForWatched, activeWatchPageUrl)
                SafeToast.show(context, "تم تسجيل الفيلم كمُشاهد ✓")
              }
            }
          },
          externalPause = showSubtitlesDialog,
          isExternalOverlayOpen = isWatchSidePanelOpen || showDiagnosticsDialog || showSubtitlesDialog,
          onOpenEpisodesSheet = { isWatchSidePanelOpen = true },
          isFavorite = bookmarks.any {
            val favUrl = activeWatchPageUrl.ifBlank { currentUrl.ifBlank { activePortal.homeUrl } }
            it.url == favUrl
          },
          onToggleFavorite = {
            val favUrl = activeWatchPageUrl.ifBlank { currentUrl.ifBlank { activePortal.homeUrl } }
            if (favUrl.isNotBlank()) {
              val existing = repository.getBookmarks().firstOrNull { it.url == favUrl }
              if (existing != null) {
                repository.removeBookmark(existing.id)
                SafeToast.show(context, "تمت الإزالة من المفضلة")
              } else {
                val favTitle = standardizedMediaInfo.cleanTitle
                  .ifBlank { seriesStructure.seriesTitle }
                  .ifBlank { pageTitle }
                  .ifBlank { lastSearchQuery }
                  .ifBlank { activePortal.displayNameArabic }
                val pinnedServer = activeServerName.trim().ifBlank {
                  seriesStructure.watchServers.firstOrNull {
                    it.embedUrl == currentUrl || it.embedUrl == activeEmbedRefererUrl
                  }?.name.orEmpty()
                }
                repository.addBookmark(
                  title = favTitle,
                  url = favUrl,
                  portal = activePortal,
                  preferredServerName = pinnedServer
                )
                if (pinnedServer.isNotBlank()) {
                  val favShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(favTitle).ifBlank { favTitle }
                  repository.saveShowPlaybackOverride(
                    showTitle = favShowKey,
                    serverName = pinnedServer,
                    portalId = activePortal.id
                  )
                }
                val favMsg = if (pinnedServer.isNotBlank()) {
                  "تمت الإضافة إلى المفضلة (سيرفر: $pinnedServer)"
                } else {
                  "تمت الإضافة إلى المفضلة"
                }
                SafeToast.show(context, favMsg)
              }
            }
          },
          onQualitiesDetected = { exoQualities ->
            val activeUrlNow = playNativeVideoUrl.orEmpty()
            val concreteHeightsCount = exoQualities.count {
              it.height > 0 && !it.isAuto &&
                it.id != TvPreferencesRepository.QUALITY_AUTO &&
                it.id != TvPreferencesRepository.QUALITY_LOWEST
            }
            if (isLikelySingleVariantChildPlaylistUrl(activeUrlNow) && concreteHeightsCount == 1) {
              detectedVideoQualities = exoQualities
              AppDiagnosticsLogger.detectedQualitiesSummary = exoQualities.joinToString { it.label }
            } else {
              mergeDetectedQualities(exoQualities)
            }
          },
          onQualityUnavailable = { requested, actual ->
            SafeToast.show(
              context,
              "الجودة ${requested}p غير متاحة على هذا السيرفر — تم التثبيت على ${actual}p"
            )
          },
          onDismiss = {
            if (isTvHardware || activePortal == StreamingPortal.AKWAM) {
              // Strictly clean reset on exit: release ExoPlayer, clear zombie diagnostics/state, return to Home
              resetPlayerStateOnExit(clearWebView = true)
            } else if (isFullscreenVideo) {
              toggleVideoFullscreen(false)
            } else {
              userManuallyDismissedNativePlayer = true
              preferNativePlayer = false
              playNativeVideoUrl = null
              val fallbackServerUrl = activeEmbedRefererUrl.ifBlank { currentUrl }
              loadServerIntoWebView(
                targetWebView = webViewRef,
                targetServerUrl = fallbackServerUrl,
                isDirectEmbed = isCurrentUrlDirectEmbed,
                portalRefererPageUrl = activeWatchPageUrl.ifBlank { activePortal.homeUrl },
                resetNativePlayer = false,
                forceReload = true
              )
            }
          },
          recoveryResumePositionMs = recoveryResumePosMs,
          recoveryAttemptId = activeRecoveryAttemptId,
          recoveryEpisodeKey = "$episodeSubKey#$episodeRecoveryGeneration",
          activeServerIndex = activeSrvIdxForPlayer,
          activeServerName = activeServerName,
          onCdnHttpRecoveryRequested = { attemptId, httpStatusCode, reason, failedUrl, failurePosMs ->
            handleCdnHttpRecovery(attemptId, httpStatusCode, reason, failedUrl, failurePosMs)
          },
          onRecoveryPlaybackConfirmed = { confirmedAttemptId ->
            if (confirmedAttemptId == activeRecoveryAttemptId) {
              recoveryResumePosMs = 0L
            }
          },
          onFallbackToWebPlayer = {
            val failedPlayUrl = playNativeVideoUrl.orEmpty()
            val failedDetUrl = detectedVideoUrl.orEmpty()
            if (failedPlayUrl.isNotBlank()) {
              markNativeStreamFailed(failedPlayUrl)
            }
            if (failedDetUrl.isNotBlank()) {
              markNativeStreamFailed(failedDetUrl)
            }
            playNativeVideoUrl = null

            if (activePortal == StreamingPortal.AKWAM) {
              hardDestroyWebView("Akwam direct stream failed - no WebView fallback")
              val akwamStatus = SearchAndSubtitlesService.lastAkwamStatusMessage ?: "المصدر غير متاح حاليا"
              webViewStatusBannerMessage = akwamStatus
              SafeToast.show(context, akwamStatus, isLong = true)
            } else {
              preferNativePlayer = false
              detectedVideoUrl = null
              detectedVideoQualities = emptyList()
              fun isCleanHttpEmbedUrl(candidate: String): Boolean {
                val t = candidate.trim()
                if (!t.startsWith("http", ignoreCase = true)) return false
                val pathOnly = t.substringBefore('?').substringBefore('#').lowercase()
                return !pathOnly.endsWith(".mp4") && !pathOnly.endsWith(".m3u8") && !pathOnly.endsWith(".ts")
              }
              val streamRefererUrl = detectedVideoHeaders["Referer"]
                ?: detectedVideoHeaders["referer"]
                ?: AppDiagnosticsLogger.streamReferer
              val currentSrvEntry = seriesStructure.watchServers.firstOrNull {
                it.name == activeServerName || it.embedUrl == activeEmbedRefererUrl
              }
              val embedUrlToOpen = listOf(
                activeEmbedRefererUrl,
                streamRefererUrl,
                currentSrvEntry?.embedUrl.orEmpty(),
                seriesStructure.bestCleanPlayerUrl,
                seriesStructure.directStreamReferer,
                currentUrl
              ).firstOrNull { candidate ->
                isCleanHttpEmbedUrl(candidate) &&
                  (candidate != activeWatchPageUrl || activeWatchPageUrl.isBlank())
              } ?: listOf(
                activeEmbedRefererUrl,
                streamRefererUrl,
                currentUrl,
                activeWatchPageUrl,
                activePortal.homeUrl
              ).firstOrNull { isCleanHttpEmbedUrl(it) }
                ?: activeWatchPageUrl.ifBlank { activePortal.homeUrl }
              isWebPageMode = false
              webViewPageModeRef.set(false)
              showEmbedNoVideoBar = false
              loadServerIntoWebView(
                targetWebView = webViewRef,
                targetServerUrl = embedUrlToOpen,
                isDirectEmbed = currentSrvEntry?.isDirectEmbed ?: isCurrentUrlDirectEmbed,
                portalRefererPageUrl = activeWatchPageUrl.ifBlank { activePortal.homeUrl },
                resetNativePlayer = false,
                forceReload = true
              )
              applyWebViewVideoIsolationCss(webViewRef, currentVideoResizeMode)
            }
          },
          modifier = Modifier.fillMaxSize()
        )
      }
    }
  }

  // Movable Player Box so toggling Fullscreen or rotating Portrait <-> Landscape
  // NEVER disposes or reloads NativeTvExoPlayer or WebView!
  val movablePlayerBox = remember {
    movableContentOf {
      WebViewPlayerBox(boxModifier = Modifier.fillMaxSize())
    }
  }

  // Display-aware 10-foot TV font scale boost across the whole app (kept gentle on Mobile to prevent clipping)
  val baseDensity = LocalDensity.current
  val uiFontBoost = if (displayMode == AppDisplayMode.TV) 1.15f else 1.04f
  val boostedDensity = remember(baseDensity, uiFontBoost) {
    Density(
      density = baseDensity.density,
      fontScale = (baseDensity.fontScale * uiFontBoost).coerceAtMost(1.42f)
    )
  }

  val isCastOverlayBlockingFocus = activeCastSession != null &&
    (activeCastSession?.mediaUrl.orEmpty().isNotBlank() || activeCastSession?.isRecovering == true)
  val rootFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
  LaunchedEffect(isCastOverlayBlockingFocus, isHomeActive) {
    if (isCastOverlayBlockingFocus) {
      // Drop any lingering focus on Home/Dashboard (e.g. tab_asser_tv / home_search_submit)
      // the instant full-screen Cast playback takes over.
      try { rootFocusManager.clearFocus(force = true) } catch (_: Throwable) {}
    } else if (isHomeActive && selectedMainTab == AppMainTab.ASSER_TV && !isMovieSearchScreenOpen) {
      // Restore D-pad focus back to Home search bar whenever exiting Cast playback so Home is never trapped
      kotlinx.coroutines.delay(50L)
      requestFocusSafely(homeSearchFocusRequester)
    }
  }

  // Unmount Scaffold / HomeDashboardScreen completely while full-screen TV player is active
  // to free GPU/Compose/Coil native memory on 160MB RAM Xiaomi boxes (MiTV-AESP0).
  val isFullScreenPlayerActive = activeCastSession != null ||
    activeSportsPlayback != null ||
    (isTvHardware && isFullscreenVideo && playNativeVideoUrl != null && !isHomeActive)

  CompositionLocalProvider(LocalDensity provides boostedDensity) {
  Box(modifier = Modifier.fillMaxSize()) {
  if (!isFullScreenPlayerActive) {
  Scaffold(
    modifier = modifier
      .fillMaxSize()
      .focusProperties { canFocus = !isCastOverlayBlockingFocus },
    containerColor = CinemaDarkBackground,
    topBar = {
      if (!isHomeActive && isBarVisible && !isFullscreenVideo) {
        if (isGeneralBrowserSession) {
          TvTopBar(
            activePortal = activePortal,
            currentUrl = currentUrl,
            isGeneralBrowserMode = true,
            currentDisplayMode = displayMode,
            isBarVisible = isBarVisible,
            loadingProgress = loadingProgress,
            pageTitle = pageTitle,
            isBookmarked = repository.isBookmarked(currentUrl),
            onGoToHome = { isHomeActive = true },
            onOpenSubtitles = { showSubtitlesDialog = true },
            onSearchDirect = { portal, query ->
              lastSearchQuery = query
              activeBackgroundPortalSearchJob?.cancel()
              activeBackgroundPortalSearchJob = scope.launch {
                lastSearchPortalResults = searchService.searchAllPortals(query)
              }
              val searchUrl = portal.buildSearchUrl(query)
              navigateTo(searchUrl, portal, "بحث: $query", isGeneralBrowser = false)
            },
            onOmniboxNavigate = { url, title ->
              navigateTo(url, null, title, isGeneralBrowser = true)
            },
            onPortalSelected = { portal ->
              navigateTo(portal.homeUrl, portal, portal.displayNameArabic, isGeneralBrowser = false)
            },
            onHomeClick = {
              navigateTo("https://www.google.com", null, "Google", isGeneralBrowser = true)
            },
            onBackClick = {
              if (webViewRef?.canGoBack() == true) webViewRef?.goBack()
              else isHomeActive = true
            },
            onForwardClick = {
              if (webViewRef?.canGoForward() == true) webViewRef?.goForward()
            },
            onRefreshClick = {
              webViewRef?.reload()
            },
            onBookmarkClick = {
              val title = pageTitle.ifBlank { currentUrl }
              if (repository.isBookmarked(currentUrl)) {
                val currentBookmarks = repository.getBookmarks()
                currentBookmarks.find { it.url == currentUrl }?.let {
                  repository.removeBookmark(it.id)
                  SafeToast.show(context, "تمت الإزالة من المفضلة")
                }
              } else {
                repository.addBookmark(title, currentUrl, activePortal)
                SafeToast.show(context, "تمت الإضافة إلى المفضلة")
              }
            },
            onToggleFullscreen = {
              toggleVideoFullscreen(!isFullscreenVideo)
            },
            onOpenGuide = { showGuideDialog = true },
            onOpenAdBlockSettings = { showAdBlockDialog = true },
            onOpenQuality = { showQualityDialog = true },
            onOpenUpdate = { showUpdateDialog = true },
            onToggleBarVisibility = { isBarVisible = !isBarVisible },
            repository = repository,
            modifier = if (displayMode == AppDisplayMode.MOBILE) Modifier.statusBarsPadding() else Modifier
          )
        } else {
          // Matte Dark Watch Top Bar (#E60F1115 + 1dp #2A313E border + 36dp capsule buttons)
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(
              color = AppColors.TopBarBg,
              modifier = Modifier
                .fillMaxWidth()
                .then(if (displayMode == AppDisplayMode.MOBILE) Modifier.statusBarsPadding() else Modifier)
            ) {
              Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  PlayerToolbarCapsuleButton(
                    icon = AppIcons.ArrowRight,
                    contentDescription = "رجوع",
                    onClick = { isHomeActive = true },
                    testTag = "btn_back_to_asser_tv_search"
                  )

                  Spacer(modifier = Modifier.width(8.dp))

                  val selectedServerName = activeServerName.trim().ifBlank {
                    seriesStructure.watchServers.firstOrNull {
                      it.embedUrl == currentUrl || it.embedUrl == activeEmbedRefererUrl
                    }?.name ?: "تلقائي"
                  }
                  val extractedDirectHost = remember(playNativeVideoUrl) {
                    val streamUrl = playNativeVideoUrl.orEmpty().trim()
                    if (streamUrl.isNotBlank()) {
                      try {
                        java.net.URI(streamUrl).host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
                      } catch (_: Exception) {
                        null
                      }
                    } else {
                      null
                    }
                  }
                  val activeSourceServerSubtitle = buildString {
                    append("${activePortal.displayNameArabic} • $selectedServerName")
                    if (!extractedDirectHost.isNullOrBlank()) {
                      append(" • $extractedDirectHost")
                    }
                  }.toWesternDigits()

                  Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                  ) {
                    Text(
                      text = activeSourceServerSubtitle,
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      modifier = Modifier.testTag("top_bar_active_source_server_subtitle")
                    )
                  }

                  Spacer(modifier = Modifier.width(8.dp))

                  val watchFavTargetUrl = activeWatchPageUrl.ifBlank { currentUrl.ifBlank { activePortal.homeUrl } }
                  val isWatchBookmarked = bookmarks.any { it.url == watchFavTargetUrl }
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.Bookmark,
                      contentDescription = if (isWatchBookmarked) "إزالة من المفضلة" else "إضافة إلى المفضلة",
                      isActive = isWatchBookmarked,
                      onClick = {
                        if (watchFavTargetUrl.isNotBlank()) {
                          val existing = repository.getBookmarks().firstOrNull { it.url == watchFavTargetUrl }
                          if (existing != null) {
                            repository.removeBookmark(existing.id)
                            SafeToast.show(context, "تمت الإزالة من المفضلة")
                          } else {
                            val favTitle = standardizedMediaInfo.cleanTitle
                              .ifBlank { seriesStructure.seriesTitle }
                              .ifBlank { pageTitle }
                              .ifBlank { lastSearchQuery }
                              .ifBlank { activePortal.displayNameArabic }
                            val pinnedServer = activeServerName.trim().ifBlank {
                              seriesStructure.watchServers.firstOrNull {
                                it.embedUrl == currentUrl || it.embedUrl == activeEmbedRefererUrl
                              }?.name.orEmpty()
                            }
                            repository.addBookmark(
                              title = favTitle,
                              url = watchFavTargetUrl,
                              portal = activePortal,
                              preferredServerName = pinnedServer
                            )
                            if (pinnedServer.isNotBlank()) {
                              val favShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(favTitle).ifBlank { favTitle }
                              repository.saveShowPlaybackOverride(
                                showTitle = favShowKey,
                                serverName = pinnedServer,
                                portalId = activePortal.id
                              )
                            }
                            val favMsg = if (pinnedServer.isNotBlank()) {
                              "تمت الإضافة إلى المفضلة (سيرفر: $pinnedServer)"
                            } else {
                              "تمت الإضافة إلى المفضلة"
                            }
                            SafeToast.show(context, favMsg)
                          }
                        }
                      },
                      testTag = "btn_top_watch_favorite"
                    )
                    PlayerToolbarCapsuleButton(
                      icon = AppIcons.ListEpisodes,
                      contentDescription = "الحلقات والمصادر",
                      isActive = isWatchSidePanelOpen,
                      onClick = { isWatchSidePanelOpen = !isWatchSidePanelOpen },
                      testTag = "btn_top_toggle_side_panel"
                    )
                    PlayerToolbarCapsuleButton(
                      icon = if (isFullscreenVideo) AppIcons.Minimize else AppIcons.Maximize,
                      contentDescription = if (isFullscreenVideo) "تصغير شاشة الفيديو" else "ملء شاشة الفيديو",
                      onClick = { toggleVideoFullscreen(!isFullscreenVideo) },
                      testTag = "btn_top_video_fullscreen"
                    )
                  }
                }
                androidx.compose.material3.HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
              }
            }
          }
        }
      }
    }
  ) { innerPadding ->
    if (isHomeActive) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .then(if (displayMode == AppDisplayMode.MOBILE) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
      ) {
        AppMainTabSwitcherBar(
          selectedTab = selectedMainTab,
          onSelectTab = { tab ->
            if (tab != AppMainTab.MATCHES) {
              selectedSportsMatch = null
            }
            if (tab == AppMainTab.ASSER_TV) {
              AppDiagnosticsLogger.recordBreadcrumb(
                context,
                "SEARCH_TAP",
                "activePortal=${activePortal.id}, source=tab_asser_tv"
              )
              isMovieSearchScreenOpen = false
            }
            selectedMainTab = tab
          },
          controlMode = controlMode,
          displayMode = displayMode,
          onToggleControlMode = {
            val newMode = if (controlMode == ControlMode.VIRTUAL_MOUSE) ControlMode.DPAD_NAV else ControlMode.VIRTUAL_MOUSE
            controlMode = newMode
            repository.setControlMode(newMode)
            val msg = if (newMode == ControlMode.VIRTUAL_MOUSE) "تم تفعيل وضع الماوس (تحريك بالأسهم + نقر بـ OK)" else "تم تفعيل وضع الأسهم للتصفح والتمرير"
            SafeToast.show(context, msg)
          },
          onOpenDisplayMode = { showDisplayModeDialog = true },
          onOpenBookmarks = { showFavoritesDialog = true },
          onOpenHistory = { showHistoryDialog = true },
          onOpenAdBlock = { showAdBlockDialog = true },
          onOpenUpdate = { showUpdateDialog = true },
          onOpenDiagnostics = { showDiagnosticsDialog = true },
          accountDisplayName = currentAccount?.displayName.orEmpty(),
          onOpenAccount = { showAccountDialog = true },
          onOpenCast = { castManager.openSheet() },
          isCastConnected = connectedCastDevice != null,
          onOpenSettings = { showSettingsDialog = true },
          onTraktSyncNow = { triggerFullTraktSync(showToast = true) },
          isSyncingTrakt = isSyncingTrakt,
          showBrowserTab = showBrowserTab,
          showTraktTab = showTraktTab,
          showMatchesTab = showMatchesTab,
          downFocusRequester = when (selectedMainTab) {
            AppMainTab.BROWSER -> browserOmniboxFocusRequester
            AppMainTab.ASSER_TV -> if (isMovieSearchScreenOpen) movieSearchFocusRequester else homeSearchFocusRequester
            else -> null
          }
        )

        when (selectedMainTab) {
          AppMainTab.BROWSER -> {
            BrowserHomeScreen(
              repository = repository,
              onOpenWebUrl = { url, title ->
                val detectedPortal = StreamingPortal.values().firstOrNull { p ->
                  p.homeUrl.isNotBlank() && url.contains(p.homeUrl.removePrefix("https://").removePrefix("http://").trimEnd('/'))
                }
                if (detectedPortal != null) {
                  navigateTo(url, detectedPortal, title, isGeneralBrowser = false)
                } else {
                  navigateTo(url, null, title, isGeneralBrowser = true)
                }
              },
              onSwitchToAsserTv = {
                openMovieSearchScreen(source = "browser_unified_search")
              },
              onOpenBookmarks = { showFavoritesDialog = true },
              onOpenHistory = { showHistoryDialog = true },
              omniboxFocusRequester = browserOmniboxFocusRequester,
              modifier = Modifier.weight(1f)
            )
          }

          AppMainTab.TRAKT -> {
            TraktPortalScreen(
              repository = repository,
              traktSyncService = traktSyncService,
              onPlayTraktTarget = { showTitle, s, e, isMovie, preferredPortal ->
                resolveAndLaunchShowEpisode(
                  showTitle = showTitle,
                  seasonNumber = s,
                  episodeNumber = e,
                  isMovie = isMovie,
                  preferredPortal = preferredPortal
                )
              },
              onMarkUpNextItemWatched = { item ->
                markUpNextItemWatchedOfficial(item, showToast = true)
              },
              onTraktSyncNow = {
                triggerFullTraktSync(showToast = true)
              },
              onTraktCredentialsSaved = { clientId, clientSecret, accessToken, refreshToken, expiresAtMs, username ->
                scope.launch {
                  accountRepository.saveTraktConfigForCurrentAccount(
                    clientId = clientId,
                    clientSecret = clientSecret,
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    expiresAtMs = expiresAtMs,
                    traktUsername = username
                  )
                }
                triggerFullTraktSync(showToast = true)
              },
              onTraktDisconnected = {
                scope.launch {
                  accountRepository.saveTraktConfigForCurrentAccount(
                    clientId = repository.getTraktClientId(),
                    clientSecret = repository.getTraktClientSecret(),
                    accessToken = "",
                    refreshToken = "",
                    expiresAtMs = 0L,
                    traktUsername = ""
                  )
                }
              },
              onOpenSettings = { showSettingsDialog = true },
              isSyncingNow = isSyncingTrakt,
              modifier = Modifier.weight(1f)
            )
          }

          AppMainTab.ASSER_TV -> {
            if (isMovieSearchScreenOpen) {
              val pendingMatchesQuery = pendingSourcePickShowTitle.isNotBlank() &&
                movieSearchInitialQuery.equals(pendingSourcePickShowTitle, ignoreCase = true)
              val pendingBannerText = if (pendingMatchesQuery) {
                if (!pendingSourcePickIsMovie && pendingSourcePickEpisode > 0) {
                  val epTag = "S${pendingSourcePickSeason.coerceAtLeast(1).toString().padStart(2, '0')}E${pendingSourcePickEpisode.toString().padStart(2, '0')}"
                  "اختر المصدر لتشغيل: $pendingSourcePickShowTitle ($epTag)"
                } else {
                  "اختر المصدر لتشغيل: $pendingSourcePickShowTitle"
                }
              } else {
                null
              }
              MovieSearchScreen(
                initialQuery = movieSearchInitialQuery,
                initialMediaType = movieSearchMediaType,
                requestNonce = movieSearchRequestNonce,
                activePortal = activePortal,
                repository = repository,
                searchService = searchService,
                pendingTargetLabel = pendingBannerText,
                targetSeason = if (pendingMatchesQuery && !pendingSourcePickIsMovie) pendingSourcePickSeason else 0,
                targetEpisode = if (pendingMatchesQuery && !pendingSourcePickIsMovie) pendingSourcePickEpisode else 0,
                targetYear = movieSearchTargetYear,
                targetTmdbId = movieSearchTargetTmdbId,
                preferArabicPortals = movieSearchPreferArabicPortals,
                onLaunchResultWithSources = { url, portal, title, query, resultsMap ->
                  lastSearchQuery = query
                  lastSearchPortalResults = resultsMap
                  isWatchSidePanelOpen = false
                  val usePendingTarget = pendingSourcePickShowTitle.isNotBlank() &&
                    (query.trim().equals(pendingSourcePickShowTitle, ignoreCase = true) ||
                      query.trim().contains(pendingSourcePickShowTitle, ignoreCase = true) ||
                      pendingSourcePickShowTitle.contains(query.trim(), ignoreCase = true))
                  val urlOrTitleLooksMovie = url.contains("/movie/", ignoreCase = true) ||
                    url.contains("/movies/", ignoreCase = true) ||
                    url.contains("/film/", ignoreCase = true) ||
                    url.contains("فيلم") ||
                    title.contains("فيلم")
                  val targetIsMovie = urlOrTitleLooksMovie ||
                    if (usePendingTarget) pendingSourcePickIsMovie else (movieSearchMediaType == "movie")
                  val targetSeason = if (usePendingTarget && !targetIsMovie) pendingSourcePickSeason.coerceAtLeast(1) else 0
                  val targetEpisode = if (usePendingTarget && !targetIsMovie) pendingSourcePickEpisode else 0
                  val targetResumeMs = if (usePendingTarget) pendingSourcePickResumeMs else 0L
                  var targetUrl = url
                  if (!targetIsMovie && targetEpisode > 0 && portal == StreamingPortal.WATCH_SERIES && targetUrl.contains("/tv/", ignoreCase = true)) {
                    val wsMatch = Regex("""(https?://[^/]+/tv/[^/]+/\d+)(?:/\d+/\d+)?""", RegexOption.IGNORE_CASE).find(targetUrl)
                    if (wsMatch != null) {
                      targetUrl = "${wsMatch.groupValues[1]}/$targetSeason/$targetEpisode"
                    }
                  }
                  val epSuffix = if (!targetIsMovie && targetEpisode > 0) {
                    " S${targetSeason.toString().padStart(2, '0')}E${targetEpisode.toString().padStart(2, '0')}"
                  } else {
                    ""
                  }
                  val finalTitle = if (epSuffix.isNotBlank() && !title.contains("S${targetSeason.toString().padStart(2, '0')}", ignoreCase = true)) "$title$epSuffix" else title
                  // Direct Link-Handover on Phone: when TV Cast is connected, send watchPageUrl immediately
                  // without opening WebView or starting ExoPlayer on the phone first!
                  if (!isTvHardware && connectedCastDevice != null && targetUrl.startsWith("http", ignoreCase = true)) {
                    castManager.castWatchLink(
                      watchPageUrl = targetUrl,
                      portalId = portal.id,
                      mediaType = if (targetIsMovie) "movie" else "tv",
                      title = finalTitle,
                      seriesTitle = title,
                      seasonNumber = targetSeason,
                      episodeNumber = targetEpisode,
                      resumePositionMs = targetResumeMs,
                      onToast = { msg -> SafeToast.show(context, msg) },
                      onCastDispatched = {
                        hardDestroyWebView("Link-handover Cast dispatched from Search")
                        playNativeVideoUrl = null
                        detectedVideoUrl = null
                        activeSportsPlayback = null
                        isMovieSearchScreenOpen = false
                        isHomeActive = true
                      }
                    )
                  } else {
                    navigateTo(
                      url = targetUrl,
                      portal = portal,
                      title = finalTitle,
                      isGeneralBrowser = false,
                      autoScrapeAndLoadEmbed = true,
                      selectedSeasonNum = targetSeason,
                      selectedEpisodeNum = targetEpisode,
                      isMovieHint = targetIsMovie,
                      resumeSeekMs = targetResumeMs,
                      showPrePlayQualitySheet = (portal != StreamingPortal.WATCH_SERIES)
                    )
                  }
                },
                onCloseSearch = {
                  isMovieSearchScreenOpen = false
                  pendingSourcePickShowTitle = ""
                  pendingSourcePickSeason = 0
                  pendingSourcePickEpisode = 0
                  pendingSourcePickIsMovie = false
                  pendingSourcePickResumeMs = 0L
                },
                searchFocusRequester = movieSearchFocusRequester,
                modifier = Modifier.weight(1f)
              )
            } else {
              HomeDashboardScreen(
                repository = repository,
                onLaunchUrl = { url, portal, title ->
                  isWatchSidePanelOpen = false
                  navigateTo(url, portal, title, isGeneralBrowser = false, autoScrapeAndLoadEmbed = true)
                },
                onLaunchResultWithSources = { url, portal, title, query, resultsMap ->
                  lastSearchQuery = query
                  lastSearchPortalResults = resultsMap
                  isWatchSidePanelOpen = false
                  navigateTo(url, portal, title, isGeneralBrowser = false, autoScrapeAndLoadEmbed = true)
                },
                onOpenBookmarks = { showFavoritesDialog = true },
                onOpenHistory = { showHistoryDialog = true },
                onOpenDisplayMode = { showDisplayModeDialog = true },
                onOpenAdBlockSettings = { showAdBlockDialog = true },
                onOpenUpdate = { showUpdateDialog = true },
                onOpenSettings = { showSettingsDialog = true },
                onOpenTrakt = {
                  selectedMainTab = AppMainTab.TRAKT
                  isHomeActive = true
                },
                onPlayUpNext = { item ->
                  resolveAndLaunchShowEpisode(
                    showTitle = item.showTitle,
                    seasonNumber = item.seasonNumber,
                    episodeNumber = item.episodeNumber,
                    isMovie = false,
                    preferredPortal = item.preferredPortal,
                    directWatchUrl = item.watchUrl
                  )
                },
                onMarkUpNextWatched = { item ->
                  markUpNextItemWatchedOfficial(item, showToast = true)
                },
                onPlayTraktCalendarItem = { calItem ->
                  resolveAndLaunchShowEpisode(
                    showTitle = calItem.showTitle,
                    seasonNumber = calItem.seasonNumber,
                    episodeNumber = calItem.episodeNumber,
                    isMovie = false,
                    preferredPortal = StreamingPortal.WATCH_SERIES
                  )
                },
                onPlayTraktWatchlistItem = { wlItem ->
                  resolveAndLaunchShowEpisode(
                    showTitle = wlItem.title,
                    seasonNumber = if (wlItem.mediaType == "movie") null else 1,
                    episodeNumber = if (wlItem.mediaType == "movie") null else 1,
                    isMovie = wlItem.mediaType == "movie",
                    preferredPortal = StreamingPortal.WATCH_SERIES
                  )
                },
                onSyncTraktFromHome = {
                  triggerFullTraktSync(showToast = true)
                },
                onResumeHistory = { entry ->
                  resumeHistoryEntry(entry)
                },
                onDeleteHistoryEntry = { entry ->
                  deleteContinueWatchingEntry(entry.id)
                },
                onClearHistoryAll = {
                  clearContinueWatchingHistory()
                },
                onOpenMovieSearch = { query, mediaType, source ->
                  openMovieSearchScreen(query = query, mediaType = mediaType, source = source)
                },
                onOpenCatalogSearch = { query, mediaType, source, year, tmdbId, preferArabicPortals ->
                  openMovieSearchScreen(
                    query = query,
                    mediaType = mediaType,
                    source = source,
                    targetYear = year,
                    targetTmdbId = tmdbId,
                    preferArabicPortals = preferArabicPortals
                  )
                },
                searchFocusRequester = homeSearchFocusRequester,
                modifier = Modifier.weight(1f),
                searchService = searchService
              )
            }
          }

          AppMainTab.MATCHES -> {
            val activeMatch = selectedSportsMatch
            if (activeMatch != null) {
              MatchDetailsScreen(
                match = activeMatch,
                prefsRepository = repository,
                viewModel = sportsViewModel,
                isLaunchingStream = isLaunchingSportsStream,
                onPlayStream = { chosenStream: SportsStreamOption, allStreams: List<SportsStreamOption> ->
                  if (!isLaunchingSportsStream) {
                    isLaunchingSportsStream = true
                    scope.launch {
                      try {
                        val candidateQueue = listOf(chosenStream) + allStreams.filter { it.id != chosenStream.id }
                        var selectedCandidate: SportsStreamOption? = null
                        var selectedResolved: com.example.model.ResolvedSportsStream? = null
                        var firstFallbackCandidate: SportsStreamOption? = null
                        var firstFallbackResolved: com.example.model.ResolvedSportsStream? = null

                        for (candidate in candidateQueue) {
                          try {
                            val resolved = kotlinx.coroutines.withTimeoutOrNull(4500L) {
                              sportsViewModel.resolvePlayableStream(candidate)
                            } ?: continue
                            if (resolved.isDirectMedia && resolved.playbackUrl.isNotBlank()) {
                              selectedCandidate = candidate
                              selectedResolved = resolved
                              break
                            } else if (firstFallbackCandidate == null && resolved.playbackUrl.isNotBlank()) {
                              firstFallbackCandidate = candidate
                              firstFallbackResolved = resolved
                            }
                          } catch (e: Throwable) {
                            AppDiagnosticsLogger.log(
                              tag = "Matches",
                              message = "Server probe fallback for [${candidate.sourceName} • ${candidate.serverName}]: ${e.message}",
                              isError = false
                            )
                          }
                        }

                        val finalStream = selectedCandidate ?: firstFallbackCandidate ?: chosenStream
                        val finalResolved = selectedResolved ?: firstFallbackResolved ?: sportsViewModel.resolvePlayableStream(chosenStream)

                        if (finalResolved.playbackUrl.isNotBlank()) {
                          AppDiagnosticsLogger.clearPlayerError()
                        }

                        if (finalStream.id != chosenStream.id) {
                          SafeToast.show(
                            context,
                            "تم التبديل تلقائياً إلى ${finalStream.sourceName} • ${finalStream.serverName}"
                          )
                        }

                        activeSportsPlayback = ActiveSportsPlayback(
                          matchTitle = "${activeMatch.homeTeam} × ${activeMatch.awayTeam}",
                          streamOption = finalStream,
                          playbackUrl = finalResolved.playbackUrl,
                          refererUrl = finalResolved.refererUrl,
                          isDirectMedia = finalResolved.isDirectMedia,
                          headers = finalResolved.headers,
                          allStreams = allStreams
                        )
                        AppDiagnosticsLogger.clearPlayerError()
                      } catch (t: Throwable) {
                        AppDiagnosticsLogger.log(
                          tag = "Matches",
                          message = "Failed to launch stream [${chosenStream.sourceName}] ${chosenStream.streamUrl}: ${t.message}",
                          isError = true
                        )
                        SafeToast.show(context, "المصدر مش شغال، جرب سيرفر آخر")
                      } finally {
                        isLaunchingSportsStream = false
                      }
                    }
                  }
                },
                onBack = { selectedSportsMatch = null },
                onCastStream = { chosenStream: SportsStreamOption, allStreams: List<SportsStreamOption> ->
                  if (!isLaunchingSportsStream) {
                    isLaunchingSportsStream = true
                    scope.launch {
                      try {
                        val candidateQueue = listOf(chosenStream) + allStreams.filter { it.id != chosenStream.id }
                        var resolvedBest: com.example.model.ResolvedSportsStream? = null
                        var streamBest: SportsStreamOption = chosenStream
                        for (candidate in candidateQueue) {
                          try {
                            val resolved = kotlinx.coroutines.withTimeoutOrNull(4500L) {
                              sportsViewModel.resolvePlayableStream(candidate)
                            } ?: continue
                            if (resolved.isDirectMedia && resolved.playbackUrl.isNotBlank()) {
                              resolvedBest = resolved
                              streamBest = candidate
                              break
                            } else if (resolvedBest == null && resolved.playbackUrl.isNotBlank()) {
                              resolvedBest = resolved
                              streamBest = candidate
                            }
                          } catch (_: Throwable) {}
                        }
                        val finalResolved = resolvedBest ?: sportsViewModel.resolvePlayableStream(chosenStream)
                        if (finalResolved.playbackUrl.isNotBlank()) {
                          val sportsCastHeaders = com.example.cast.CastTvPlaybackCoordinator.buildCastHeadersWithOptionalCookie(
                            refererUrl = finalResolved.refererUrl,
                            userAgent = desktopChromeUa,
                            mediaUrl = finalResolved.playbackUrl,
                            existingHeaders = finalResolved.headers
                          )
                          val sportsAlts = allStreams.map { opt ->
                            com.example.cast.CastAlternativeServer(
                              name = "${opt.sourceName} • ${opt.serverName}",
                              embedUrl = opt.streamUrl,
                              isDirectEmbed = true,
                              directStreamUrl = if (opt.id == streamBest.id) finalResolved.playbackUrl else ""
                            )
                          }
                          castManager.castNowOrPrompt(
                            request = com.example.cast.CastPlayRequest(
                              mediaUrl = finalResolved.playbackUrl,
                              title = "${activeMatch.homeTeam} × ${activeMatch.awayTeam} • ${streamBest.serverName}",
                              refererUrl = finalResolved.refererUrl,
                              userAgent = desktopChromeUa,
                              headers = sportsCastHeaders,
                              isLive = true,
                              serverName = streamBest.serverName,
                              selectedServerIndex = allStreams.indexOfFirst { it.id == streamBest.id },
                              alternativeServers = sportsAlts,
                              mediaType = "sports"
                            ),
                            onToast = { msg -> SafeToast.show(context, msg) }
                          )
                        } else {
                          SafeToast.show(context, "تعذر جلب رابط البث للإرسال للشاشة")
                        }
                      } catch (_: Throwable) {
                        SafeToast.show(context, "المصدر مش شغال، جرب سيرفر آخر")
                      } finally {
                        isLaunchingSportsStream = false
                      }
                    }
                  }
                },
                modifier = Modifier.weight(1f)
              )
            } else {
              MatchesScreen(
                viewModel = sportsViewModel,
                onSelectMatch = { match -> selectedSportsMatch = match },
                modifier = Modifier.weight(1f)
              )
            }
          }
        }
      }
    } else {
      val showUnifiedWatchSheet = !isGeneralBrowserSession && isWatchSidePanelOpen
      val isNativeActiveNow = playNativeVideoUrl != null
      val hasDetectedDirectStream = !detectedVideoUrl.isNullOrBlank()
      val activeShowKeyForMemory = standardizedMediaInfo.cleanTitle.ifBlank {
        seriesStructure.seriesTitle.ifBlank { lastSearchQuery }
      }

      fun switchOrRetryNativePlayer() {
        userManuallyDismissedNativePlayer = false
        preferNativePlayer = true
        val existingUrl = detectedVideoUrl ?: seriesStructure.directStreamUrl
        if (existingUrl.isNotBlank()) {
          stopBackgroundWebViewVideo()
          playNativeVideoUrl = existingUrl
          SafeToast.show(context, "تم تفعيل المشغل الأساسي للتطبيق")
        } else {
          SafeToast.show(context, "جاري استخراج البث المباشر للمشغل الأساسي...")
          val targetEmbed = activeEmbedRefererUrl.ifBlank { currentUrl }
          scope.launch {
            val resolution = searchService.extractDirectStreamFromServer(
              embedUrl = targetEmbed,
              refererUrl = activeWatchPageUrl.ifBlank { activePortal.homeUrl }
            )
            if (resolution.primaryStreamUrl.isNotBlank()) {
              val chosenUrl = selectPreferredDirectStreamUrl(resolution.primaryStreamUrl, resolution.detectedQualities)
              val effectiveRef = resolution.refererUrl.ifBlank { targetEmbed }
              detectedVideoUrl = chosenUrl
              detectedVideoHeaders = buildSourceBoundHeaders(
                refererUrl = effectiveRef,
                userAgent = desktopChromeUa,
                explicitOrigin = resolution.originUrl
              )
              if (resolution.detectedQualities.isNotEmpty()) {
                mergeDetectedQualities(resolution.detectedQualities)
              }
              playNativeVideoUrl = chosenUrl
            } else {
              SafeToast.show(
                context,
                "اضغط تشغيل داخل الفيديو ليقوم التطبيق بالتقاط البث تلقائياً"
              )
            }
          }
        }
      }

      // Video ALWAYS fills the whole screen; Episodes + Advanced controls open as a single bottom sheet overlay.
      Box(
        modifier = Modifier
          .fillMaxSize()
          .then(if (isFullscreenVideo) Modifier else Modifier.padding(innerPadding))
      ) {
        Box(modifier = Modifier.fillMaxSize()) {
          movablePlayerBox()
        }

        if (showUnifiedWatchSheet) {
          WatchSidePanel(
            activePortal = activePortal,
            currentUrl = currentUrl,
            activeWatchPageUrl = activeWatchPageUrl,
            activeServerName = activeServerName,
            searchQuery = lastSearchQuery,
            portalResultsMap = lastSearchPortalResults,
            seriesStructure = seriesStructure,
            isScrapingSeries = isScrapingSeries,
            currentQuality = currentVideoQuality,
            detectedQualities = detectedVideoQualities,
            isNativePlayerActive = isNativeActiveNow,
            hasDetectedDirectStream = hasDetectedDirectStream,
            onSwitchToNativePlayer = { switchOrRetryNativePlayer() },
            onToggleVideoFullscreen = { toggleVideoFullscreen(!isFullscreenVideo) },
            onOpenDiagnostics = { showDiagnosticsDialog = true },
            onOpenUpdate = { showUpdateDialog = true },
            onSelectWatchServer = { server ->
              val prevStreamUrl = playNativeVideoUrl ?: detectedVideoUrl.orEmpty()
              val prevSrvName = activeServerName
              if (prevStreamUrl.isNotBlank() && !server.name.equals(prevSrvName, ignoreCase = true)) {
                SearchAndSubtitlesService.extractCanonicalMediaKey(prevStreamUrl)
                  .takeIf { it.isNotBlank() }
                  ?.let { blockedWatchPageDefaultMediaKeys.add(it) }
              }
              resetEpisodeRecoveryState(clearFailedSets = false)
              pendingTopCinemaServerClick = null
              userManuallyDismissedNativePlayer = false
              preferNativePlayer = true
              activeEmbedRefererUrl = server.embedUrl
              activeServerName = server.name
              if (activeShowKeyForMemory.isNotBlank()) {
                repository.setShowPreferredServer(
                  showTitle = activeShowKeyForMemory,
                  serverName = server.name,
                  portalId = activePortal.id
                )
              }
              val chosenIdx = seriesStructure.watchServers.indexOfFirst {
                it.embedUrl == server.embedUrl && it.name == server.name
              }
              repository.updateHistoryPlaybackMemory(
                watchUrl = activeWatchPageUrl.ifBlank { currentUrl },
                portal = activePortal,
                title = seriesStructure.seriesTitle.ifBlank { pageTitle.ifBlank { lastSearchQuery } },
                seasonNumber = if (seriesStructure.isSeries) seriesStructure.selectedSeasonNumber else 0,
                episodeNumber = if (seriesStructure.isSeries) seriesStructure.currentEpisodeNumber else 0,
                isSeries = seriesStructure.isSeries,
                serverName = server.name,
                serverIndex = chosenIdx,
                serverEmbedUrl = server.embedUrl
              )
              AppDiagnosticsLogger.activeServerName = server.name
              AppDiagnosticsLogger.recordBreadcrumb(context, "SELECT_SERVER", server.name)
              activeServerSelectionJob?.cancel()
              activeServerSelectionJob = scope.launch {
                val watchReferer = if (activePortal == StreamingPortal.AKWAM) {
                  "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
                } else {
                  activeWatchPageUrl.ifBlank { activePortal.homeUrl }
                }
                val resolution = searchService.extractDirectStreamFromServer(
                  embedUrl = server.embedUrl,
                  refererUrl = watchReferer
                )
                if (resolution.primaryStreamUrl.isNotBlank() && (preferNativePlayer || activePortal == StreamingPortal.AKWAM)) {
                  var chosenUrl = if (activePortal == StreamingPortal.AKWAM && server.embedUrl.contains(".mp4", ignoreCase = true)) {
                    server.embedUrl
                  } else {
                    selectPreferredDirectStreamUrl(resolution.primaryStreamUrl, resolution.detectedQualities, activePortal)
                  }
                  activeEmbedRefererUrl = resolution.refererUrl.ifBlank {
                    if (activePortal == StreamingPortal.AKWAM) {
                      "${StreamingPortal.effectiveBaseUrl(StreamingPortal.AKWAM)}/"
                    } else {
                      server.embedUrl
                    }
                  }
                  var resolvedQuals = resolution.detectedQualities
                  if (chosenUrl.isNotBlank() && isLikelySingleVariantChildPlaylistUrl(chosenUrl)) {
                    val upgradedMaster = searchService.resolveMasterPlaylistUrl(
                      m3u8Url = chosenUrl,
                      refererUrl = activeEmbedRefererUrl,
                      userAgentOverride = desktopChromeUa,
                      blockedMediaKeys = failedMediaKeys.toSet()
                    )
                    if (upgradedMaster.isNotBlank() && upgradedMaster != chosenUrl && !isNativeStreamFailed(upgradedMaster)) {
                      chosenUrl = upgradedMaster
                      val masterQuals = searchService.parseHlsQualitiesFromManifest(upgradedMaster, activeEmbedRefererUrl, desktopChromeUa)
                      if (masterQuals.isNotEmpty()) resolvedQuals = masterQuals
                    }
                  }
                  detectedVideoUrl = chosenUrl
                  detectedVideoHeaders = buildSourceBoundHeaders(
                    refererUrl = activeEmbedRefererUrl,
                    userAgent = desktopChromeUa,
                    explicitOrigin = resolution.originUrl
                  )
                  if (resolvedQuals.isNotEmpty()) {
                    mergeDetectedQualities(resolvedQuals)
                  }
                  hardDestroyWebView("Selected server resolved direct stream")
                  playNativeVideoUrl = chosenUrl
                } else if (activePortal == StreamingPortal.AKWAM) {
                  hardDestroyWebView("Akwam is direct-ExoPlayer only (no WebView)")
                  val akwamStatus = SearchAndSubtitlesService.lastAkwamStatusMessage ?: "المصدر غير متاح حاليا"
                  webViewStatusBannerMessage = akwamStatus
                  SafeToast.show(context, akwamStatus, isLong = true)
                } else {
                  val resolvedEmbedTarget = resolution.refererUrl.takeIf {
                    it.startsWith("http", ignoreCase = true) && it.trimEnd('/') != watchReferer.trimEnd('/')
                  } ?: server.embedUrl.takeIf { it.startsWith("http", ignoreCase = true) }
                  if (resolvedEmbedTarget != null) {
                    pendingTopCinemaServerClick = null
                    loadServerIntoWebView(
                      targetWebView = webViewRef,
                      targetServerUrl = resolvedEmbedTarget,
                      isDirectEmbed = true,
                      portalRefererPageUrl = watchReferer,
                      forceReload = true
                    )
                  } else {
                    val srvNum = server.embedUrl.removePrefix("topcinema-ajax://").split("|").getOrNull(2).orEmpty()
                    pendingTopCinemaServerClick = if (srvNum.isNotBlank()) srvNum to server.name else null
                    loadServerIntoWebView(
                      targetWebView = webViewRef,
                      targetServerUrl = watchReferer,
                      isDirectEmbed = false,
                      portalRefererPageUrl = watchReferer,
                      forceReload = true
                    )
                  }
                }
              }
              SafeToast.show(context, "جاري تشغيل: ${server.name}")
            },
            onSelectSearchResult = { item, portal ->
              val targetSeason = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
              val targetEpisode = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
              val navTitle = if (targetEpisode > 0) {
                buildCleanEpisodeNavTitle(targetSeason, targetEpisode, item.title)
              } else {
                item.title
              }
              repository.updateHistoryPlaybackMemory(
                watchUrl = item.url,
                portal = portal,
                title = seriesStructure.seriesTitle.ifBlank { item.title },
                seasonNumber = if (seriesStructure.isSeries || targetEpisode > 0) targetSeason else 0,
                episodeNumber = targetEpisode,
                isSeries = seriesStructure.isSeries || targetEpisode > 0,
                serverName = "",
                serverIndex = -1,
                serverEmbedUrl = ""
              )
              navigateTo(
                url = item.url,
                portal = portal,
                title = navTitle,
                isGeneralBrowser = false,
                autoScrapeAndLoadEmbed = true,
                selectedSeasonNum = targetSeason,
                selectedEpisodeNum = targetEpisode
              )
            },
            onSwitchPortalDirect = { portal ->
              val cleanShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
                standardizedMediaInfo.cleanTitle.ifBlank { seriesStructure.seriesTitle.ifBlank { lastSearchQuery } }
              ).ifBlank { lastSearchQuery }
              val targetSeason = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
              val targetEpisode = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
              val existingRealHit = lastSearchPortalResults[portal]
                .orEmpty()
                .filterNot { SearchAndSubtitlesService.isSyntheticFallbackResult(it) }
                .firstOrNull { cleanShow.isBlank() || it.title.contains(cleanShow, ignoreCase = true) }
                ?: lastSearchPortalResults[portal]
                  .orEmpty()
                  .filterNot { SearchAndSubtitlesService.isSyntheticFallbackResult(it) }
                  .firstOrNull()
              val targetUrl = existingRealHit?.url
                ?: if (cleanShow.isNotBlank()) portal.buildSearchUrl(cleanShow) else portal.homeUrl
              val navTitle = when {
                cleanShow.isNotBlank() && targetEpisode > 0 -> buildCleanEpisodeNavTitle(targetSeason, targetEpisode, cleanShow)
                cleanShow.isNotBlank() -> cleanShow
                else -> portal.displayNameArabic
              }
              if (existingRealHit != null) {
                repository.updateHistoryPlaybackMemory(
                  watchUrl = existingRealHit.url,
                  portal = portal,
                  title = cleanShow.ifBlank { existingRealHit.title },
                  seasonNumber = if (seriesStructure.isSeries || targetEpisode > 0) targetSeason else 0,
                  episodeNumber = targetEpisode,
                  isSeries = seriesStructure.isSeries || targetEpisode > 0,
                  serverName = "",
                  serverIndex = -1,
                  serverEmbedUrl = ""
                )
              }
              navigateTo(
                url = targetUrl,
                portal = portal,
                title = navTitle,
                isGeneralBrowser = false,
                autoScrapeAndLoadEmbed = cleanShow.isNotBlank() || existingRealHit != null,
                selectedSeasonNum = targetSeason,
                selectedEpisodeNum = targetEpisode
              )
            },
            onSelectSeason = { season ->
              val pureShow = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(
                standardizedMediaInfo.cleanTitle.ifBlank { seriesStructure.seriesTitle.ifBlank { lastSearchQuery } }
              )
              navigateTo(
                url = season.url,
                portal = activePortal,
                title = if (pureShow.isNotBlank()) "$pureShow - ${season.title}" else season.title,
                isGeneralBrowser = false,
                autoScrapeAndLoadEmbed = true,
                selectedSeasonNum = season.seasonNumber,
                selectedEpisodeNum = 1
              )
            },
            onSelectEpisode = { episode ->
              isWatchSidePanelOpen = false
              navigateTo(
                url = episode.url,
                portal = activePortal,
                title = buildCleanEpisodeNavTitle(episode.seasonNumber, episode.episodeNumber, episode.title),
                isGeneralBrowser = false,
                autoScrapeAndLoadEmbed = true,
                selectedSeasonNum = episode.seasonNumber,
                selectedEpisodeNum = episode.episodeNumber,
                preserveSubtitle = !clearSubtitleOnEpisodeChange
              )
            },
            onRescrapePage = {
              userManuallyDismissedNativePlayer = false
              preferNativePlayer = true
              refreshSeriesSeasonsAndEpisodes(
                targetUrl = activeWatchPageUrl.ifBlank { currentUrl },
                portal = activePortal,
                titleHint = lastSearchQuery.ifBlank { pageTitle },
                selectedSeasonNum = seriesStructure.selectedSeasonNumber,
                autoLoadBestEmbed = true,
                force = true
              )
            },
            onSelectQuality = { option ->
              if (activeShowKeyForMemory.isNotBlank()) {
                repository.saveShowPlaybackOverride(
                  showTitle = activeShowKeyForMemory,
                  qualityId = option.id,
                  portalId = activePortal.id
                )
              }
              applyVideoQualityInPlayer(option.id, option.label, option.streamUrl)
            },
            onOpenSubtitles = { showSubtitlesDialog = true },
            onClosePanel = { isWatchSidePanelOpen = false },
            watchedEpisodes = watchedEpisodes,
            seriesTitleForWatched = activeShowKeyForMemory,
            isCurrentEpisodeWatched = run {
              val showT = activeShowKeyForMemory
              val sN = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
              val eN = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
              val k = if (eN > 0) TvPreferencesRepository.buildEpisodeWatchedKey(showT, sN, eN) else ""
              k.isNotBlank() && watchedEpisodes.contains(k)
            },
            onToggleCurrentEpisodeWatched = {
              val showT = activeShowKeyForMemory
              val sN = (standardizedMediaInfo.seasonNumber ?: seriesStructure.selectedSeasonNumber).coerceAtLeast(1)
              val eN = (standardizedMediaInfo.episodeNumber ?: seriesStructure.currentEpisodeNumber).coerceAtLeast(0)
              if (showT.isNotBlank() && eN > 0) {
                val already = repository.isEpisodeWatched(showT, sN, eN)
                syncPlayerEpisodeWithTrakt(
                  showTitle = showT,
                  seasonNumber = sN,
                  episodeNumber = eN,
                  markWatched = !already,
                  useScrobbleStop = false,
                  showToast = true,
                  extraAliases = listOf(seriesStructure.seriesTitle, standardizedMediaInfo.cleanTitle, lastSearchQuery, pageTitle)
                )
              }
            },
            isCompactMobileSheet = true,
            modifier = Modifier.fillMaxSize()
          )
        }
      }
    }
  }
  } else if (activeCastSession == null && activeSportsPlayback == null && playNativeVideoUrl != null) {
    // Render native player directly without HomeDashboardScreen / Scaffold mounted behind it
    // to free GPU/Compose/Coil native memory on 160MB RAM Xiaomi boxes (MiTV-AESP0).
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      movablePlayerBox()
    }
  }

  // Dialogs
  // Render autonomous TV Cast playback BEFORE dialogs (Subtitles, Diagnostics, Settings, Remote)
  // so every native dialog draws cleanly ON TOP of the full-screen video.
  val castSession = activeCastSession
  if (castSession != null) {
    val castSubItem = remember(castSession.subtitleUrl, castSession.title) {
      if (castSession.subtitleUrl.isNotBlank()) {
        SubtitleItem(
          id = "cast_sub_${castSession.subtitleUrl.hashCode()}",
          releaseName = castSession.title.ifBlank { "Cast Subtitle" },
          languageCode = "ar",
          languageName = "ترجمة مُرسَلة",
          format = if (castSession.subtitleUrl.contains(".srt", ignoreCase = true)) "srt" else "vtt",
          downloadUrl = castSession.subtitleUrl,
          source = "Cast"
        )
      } else {
        null
      }
    }
    val nextCastEp = remember(castSession) {
      com.example.cast.CastTvPlaybackCoordinator.resolveNextEpisode(castSession)
    }
    val castEpWatchedKey = remember(castSession.normalizedShowTitle, castSession.seasonNumber, castSession.episodeNumber) {
      if (castSession.isSeriesSession && castSession.episodeNumber > 0 && castSession.normalizedShowTitle.isNotBlank()) {
        TvPreferencesRepository.buildEpisodeWatchedKey(
          castSession.normalizedShowTitle,
          castSession.seasonNumber.coerceAtLeast(1),
          castSession.episodeNumber
        )
      } else {
        ""
      }
    }
    val isCastEpWatched = castEpWatchedKey.isNotBlank() && watchedEpisodes.contains(castEpWatchedKey)
    val castPortal = remember(castSession.portalId) {
      StreamingPortal.fromIdOrNull(castSession.portalId) ?: activePortal
    }

    val castPlayerFocusRequester = remember { FocusRequester() }
    val isCastSubDialogOpen = showCastEpisodesSheet || showDiagnosticsDialog || showSubtitlesDialog || showCastSheet || showSettingsDialog
    LaunchedEffect(castSession.recoveryEpisodeKey, isCastSubDialogOpen) {
      if (!isCastSubDialogOpen) {
        kotlinx.coroutines.delay(60L)
        requestFocusSafely(castPlayerFocusRequester)
      }
    }

    TvOverlayFocusTrap(
      initialFocusRequester = castPlayerFocusRequester,
      isTrapActive = !isCastSubDialogOpen,
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .focusRequester(castPlayerFocusRequester)
          .focusable()
      ) {
      key(castSession.recoveryEpisodeKey) {
      NativeTvExoPlayer(
        videoUrl = castSession.mediaUrl,
        title = castSession.title.ifBlank { "Asser TV Cast" },
        onDismiss = {
          resetPlayerStateOnExit(clearWebView = true)
        },
        refererUrl = castSession.refererUrl,
        capturedHeaders = castSession.headers,
        userAgent = castSession.userAgent.ifBlank { desktopChromeUa },
        activeSubtitle = activeSubtitleItem ?: castSubItem,
        subtitleStyle = subtitleStyle,
        onUpdateSubtitleStyle = { newStyle -> repository.setSubtitleStyle(newStyle) },
        selectedQuality = when {
          castSession.isLive -> TvPreferencesRepository.QUALITY_AUTO
          castSession.selectedQuality.isNotBlank() -> castSession.selectedQuality
          else -> currentVideoQuality
        },
        selectedResizeMode = currentVideoResizeMode,
        onSelectResizeMode = { mode -> repository.setVideoResizeMode(mode) },
        contentKey = castSession.contentKey,
        savedResumePositionMs = castSession.startPositionMs,
        nextEpisodeTitle = nextCastEp?.title,
        isAutoPlayNextEnabled = autoPlayNextEpisode && !castSession.isLive,
        onToggleAutoPlayNext = { enabled -> repository.setAutoPlayNextEpisodeEnabled(enabled) },
        onPlayNextEpisode = {
          nextCastEp?.let { ep -> advanceCastSessionToEpisode(ep, markCurrentWatched = true) }
        },
        onSavePlaybackProgress = { posMs, durMs ->
          if (!castSession.isLive && castSession.contentKey.isNotBlank()) {
            repository.savePlaybackProgress(
              contentKey = castSession.contentKey,
              displayTitle = castSession.title,
              positionMs = posMs,
              durationMs = durMs
            )
            if (castSession.watchPageUrl.startsWith("http", ignoreCase = true)) {
              repository.updateHistoryPlaybackMemory(
                watchUrl = castSession.watchPageUrl,
                portal = castPortal,
                title = castSession.normalizedShowTitle.ifBlank { castSession.title },
                seasonNumber = if (castSession.isSeriesSession) castSession.seasonNumber.coerceAtLeast(1) else 0,
                episodeNumber = if (castSession.isSeriesSession) castSession.episodeNumber else 0,
                isSeries = castSession.isSeriesSession,
                serverName = castSession.activeServerName,
                serverIndex = castSession.activeServerIndex,
                serverEmbedUrl = castSession.refererUrl.ifBlank { castSession.mediaUrl },
                positionMs = posMs,
                durationMs = durMs
              )
            }
          }
        },
        onClearPlaybackProgress = {
          if (castSession.contentKey.isNotBlank()) {
            repository.clearPlaybackProgress(castSession.contentKey)
          }
        },
        onQualitiesDetected = { exoQualities ->
          val realHeights = exoQualities
            .filter {
              it.height > 0 && !it.isAuto &&
                it.id != TvPreferencesRepository.QUALITY_AUTO &&
                it.id != TvPreferencesRepository.QUALITY_LOWEST
            }
            .map { "${it.height}p" }
            .distinct()
          mergeDetectedQualities(exoQualities)
          if (realHeights.isNotEmpty()) {
            val cur = activeCastSession
            if (cur != null && cur.detectedQualities != realHeights) {
              activeCastSession = cur.copy(detectedQualities = realHeights)
            }
            com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
              detectedQualities = realHeights
            )
          }
        },
        onSelectQualityOption = { opt ->
          val qId = TvPreferencesRepository.normalizeQualityId(opt.id)
          repository.setPreferredQuality(qId)
          activeCastSession = activeCastSession?.copy(selectedQuality = qId)
          com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(selectedQuality = qId)
        },
        isCurrentEpisodeWatched = isCastEpWatched,
        onAutoMarkWatched = {
          if (!castSession.isLive && castSession.normalizedShowTitle.isNotBlank()) {
            if (castSession.isSeriesSession && castSession.episodeNumber > 0) {
              syncPlayerEpisodeWithTrakt(
                showTitle = castSession.normalizedShowTitle,
                seasonNumber = castSession.seasonNumber.coerceAtLeast(1),
                episodeNumber = castSession.episodeNumber,
                markWatched = true,
                useScrobbleStop = true,
                showToast = true,
                extraAliases = listOf(castSession.seriesTitle, castSession.title)
              )
              val nextForHistory = com.example.cast.CastTvPlaybackCoordinator.resolveNextEpisode(castSession)
              if (nextForHistory != null) {
                repository.advanceHistoryToNextEpisode(
                  showTitle = castSession.normalizedShowTitle,
                  currentSeason = castSession.seasonNumber.coerceAtLeast(1),
                  currentEpisode = castSession.episodeNumber,
                  nextSeason = if (nextForHistory.seasonNumber > 0) nextForHistory.seasonNumber else castSession.seasonNumber.coerceAtLeast(1),
                  nextEpisode = nextForHistory.number,
                  nextEpUrl = nextForHistory.url,
                  portal = castPortal
                )
              }
            } else {
              sendPlayerScrobbleToTrakt(
                showTitle = castSession.normalizedShowTitle,
                seasonNumber = 0,
                episodeNumber = 0,
                action = "stop",
                progressPercent = 100f,
                extraAliases = listOf(castSession.seriesTitle, castSession.title)
              )
              repository.removeMovieFromContinueWatching(castSession.normalizedShowTitle, castSession.watchPageUrl)
            }
            com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(isWatched = true)
          }
        },
        onToggleWatchedManual = {
          if (!castSession.isLive && castSession.normalizedShowTitle.isNotBlank()) {
            if (castSession.isSeriesSession && castSession.episodeNumber > 0) {
              syncPlayerEpisodeWithTrakt(
                showTitle = castSession.normalizedShowTitle,
                seasonNumber = castSession.seasonNumber.coerceAtLeast(1),
                episodeNumber = castSession.episodeNumber,
                markWatched = !isCastEpWatched,
                useScrobbleStop = false,
                showToast = true,
                extraAliases = listOf(castSession.seriesTitle, castSession.title)
              )
              com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(isWatched = !isCastEpWatched)
            } else {
              sendPlayerScrobbleToTrakt(
                showTitle = castSession.normalizedShowTitle,
                seasonNumber = 0,
                episodeNumber = 0,
                action = "stop",
                progressPercent = 100f,
                extraAliases = listOf(castSession.seriesTitle, castSession.title)
              )
              repository.removeMovieFromContinueWatching(castSession.normalizedShowTitle, castSession.watchPageUrl)
              com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(isWatched = true)
              SafeToast.show(context, "تم تسجيل الفيلم كمُشاهد ✓")
            }
          }
        },
        onScrobbleEvent = { action, progressPct ->
          if (!castSession.isLive && castSession.normalizedShowTitle.isNotBlank()) {
            sendPlayerScrobbleToTrakt(
              showTitle = castSession.normalizedShowTitle,
              seasonNumber = if (castSession.isSeriesSession && castSession.episodeNumber > 0) castSession.seasonNumber.coerceAtLeast(1) else 0,
              episodeNumber = if (castSession.isSeriesSession) castSession.episodeNumber else 0,
              action = action,
              progressPercent = progressPct,
              extraAliases = listOf(castSession.seriesTitle, castSession.title)
            )
          }
        },
        externalPause = showSubtitlesDialog,
        isExternalOverlayOpen = showCastEpisodesSheet || showDiagnosticsDialog || showSubtitlesDialog,
        onOpenSubtitles = { showSubtitlesDialog = true },
        onOpenEpisodesSheet = if (castSession.episodes.isNotEmpty() || castSession.alternativeServers.isNotEmpty()) {
          { showCastEpisodesSheet = true }
        } else null,
        recoveryResumePositionMs = castSession.recoveryResumePositionMs,
        recoveryAttemptId = castSession.recoveryAttemptId,
        recoveryEpisodeKey = castSession.recoveryEpisodeKey,
        activeServerIndex = castSession.activeServerIndex,
        activeServerName = castSession.activeServerName,
        isCastPlaybackMode = true,
        isFullscreen = isFullscreenVideo,
        onToggleFullscreen = { toggleVideoFullscreen(!isFullscreenVideo) },
        onOpenDiagnostics = { showDiagnosticsDialog = true },
        audioBoostPercent = audioBoostPercent,
        onAudioBoostChanged = { pct -> repository.setAudioBoostPercent(pct) },
        onCdnHttpRecoveryRequested = { _, httpStatusCode, reason, failedUrl, failurePosMs ->
          triggerCastTvSelfHealingRecovery(
            httpStatusCode = httpStatusCode,
            reason = reason,
            failedUrl = failedUrl,
            failurePosMs = failurePosMs
          )
        },
        onFallbackToWebPlayer = {
          // NEVER fall into a dead WebView fallback during Cast playback — run TV-side recovery instead.
          triggerCastTvSelfHealingRecovery(
            httpStatusCode = 502,
            reason = "cast_fallback_blocked",
            failedUrl = castSession.mediaUrl,
            failurePosMs = castSession.recoveryResumePositionMs.coerceAtLeast(castSession.startPositionMs)
          )
        },
        modifier = Modifier.fillMaxSize()
      )
      }

      if (castSession.isRecovering || castSession.recoveryStatusMessage.isNotBlank()) {
        Surface(
          color = AppColors.ToolbarButtonBg,
          shape = AppRadius.PillShape,
          border = BorderStroke(1.dp, if (castSession.isRecovering) AppColors.Accent else AppColors.Warning),
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 28.dp)
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
          ) {
            if (castSession.isRecovering) {
              CircularProgressIndicator(
                color = AppColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
              )
            }
            Text(
              text = castSession.recoveryStatusMessage.toWesternDigits(),
              color = AppColors.TextPrimary,
              fontSize = 12.5.sp,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }

      if (showCastEpisodesSheet) {
        com.example.cast.CastEpisodesAndServersSheet(
          session = castSession,
          onSelectEpisode = { ep ->
            advanceCastSessionToEpisode(ep, markCurrentWatched = false, resumePosMs = 0L)
          },
          onSelectServer = { srv, idx ->
            switchCastSessionServer(srv, idx)
          },
          onDismiss = { showCastEpisodesSheet = false }
        )
      }
      }
    }
  }

  if (showSubtitlesDialog) {
    OpenSubtitlesDialog(
      initialQuery = standardizedMediaInfo.subtitleQuery.ifBlank {
        pageTitle.ifBlank { lastSearchQuery.ifBlank { "VisionQuest" } }
      },
      seasonNumber = standardizedMediaInfo.seasonNumber,
      episodeNumber = standardizedMediaInfo.episodeNumber,
      embedUrlHint = activeEmbedRefererUrl.ifBlank { currentUrl },
      refererUrlHint = activeWatchPageUrl.ifBlank { activePortal.homeUrl },
      activeSubtitle = activeSubtitleItem,
      subtitleStyle = subtitleStyle,
      onUpdateSubtitleStyle = { newStyle ->
        repository.setSubtitleStyle(newStyle)
      },
      clearSubtitleOnEpisodeChange = clearSubtitleOnEpisodeChange,
      onToggleClearSubtitleOnEpisodeChange = { enabled ->
        repository.setClearSubtitleOnEpisodeChangeEnabled(enabled)
      },
      onClearSubtitle = {
        manualSubtitleEpisodeKey = episodeSubKey
        activeSubtitleItem = null
        showSubtitlesDialog = false
        SafeToast.show(context, "تم إيقاف الترجمة")
      },
      onDismiss = { showSubtitlesDialog = false },
      onApplySubtitle = { sub ->
        manualSubtitleEpisodeKey = episodeSubKey
        showSubtitlesDialog = false
        activeSubtitleItem = sub
        val trackSrc = sub.rawVttDataUri.ifBlank { sub.downloadUrl }
        val jsInject = """
          (function() {
            var applied = false;
            var videos = document.querySelectorAll('video');
            for (var i = 0; i < videos.length; i++) {
              var v = videos[i];
              var oldTrack = document.getElementById('cinema-tv-sub-track-' + i);
              if (oldTrack) oldTrack.remove();
              var track = document.createElement('track');
              track.id = 'cinema-tv-sub-track-' + i;
              track.kind = 'subtitles';
              track.label = '${sub.languageName}';
              track.srclang = '${sub.languageCode}';
              track.src = '$trackSrc';
              track.default = true;
              v.appendChild(track);
              if (v.textTracks && v.textTracks.length > 0) {
                for (var t = 0; t < v.textTracks.length; t++) {
                  v.textTracks[t].mode = 'showing';
                }
              }
              track.mode = 'showing';
              applied = true;
            }

            var iframes = document.querySelectorAll('iframe');
            for (var j = 0; j < iframes.length; j++) {
              try {
                var doc = iframes[j].contentDocument || iframes[j].contentWindow.document;
                if (doc) {
                  var ivideos = doc.querySelectorAll('video');
                  for (var k = 0; k < ivideos.length; k++) {
                    var iv = ivideos[k];
                    var iOldTrack = doc.getElementById('cinema-tv-sub-track-' + k);
                    if (iOldTrack) iOldTrack.remove();
                    var iTrack = doc.createElement('track');
                    iTrack.id = 'cinema-tv-sub-track-' + k;
                    iTrack.kind = 'subtitles';
                    iTrack.label = '${sub.languageName}';
                    iTrack.srclang = '${sub.languageCode}';
                    iTrack.src = '$trackSrc';
                    iTrack.default = true;
                    iv.appendChild(iTrack);
                    iTrack.mode = 'showing';
                    applied = true;
                  }
                }
              } catch(e) {}
            }
            return applied ? 'APPLIED' : 'QUEUED';
          })();
        """.trimIndent()
        webViewRef?.evaluateJavascript(jsInject) { _ ->
          SafeToast.show(
            context,
            "تم تفعيل الترجمة (${sub.sourceSite}): ${sub.releaseName}",
            isLong = true
          )
        }
      },
      service = searchService
    )
  }

  if (showFavoritesDialog) {
    FavoritesDialog(
      bookmarks = bookmarks,
      onSelectBookmark = { bookmark ->
        showFavoritesDialog = false
        if (bookmark.preferredServerName.isNotBlank()) {
          val favShowKey = SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(bookmark.title).ifBlank { bookmark.title }
          repository.saveShowPlaybackOverride(
            showTitle = favShowKey,
            serverName = bookmark.preferredServerName,
            portalId = bookmark.portal.id
          )
        }
        navigateTo(
          url = bookmark.url,
          portal = bookmark.portal,
          title = bookmark.title,
          isGeneralBrowser = false,
          autoScrapeAndLoadEmbed = true
        )
      },
      onRemoveBookmark = { id -> repository.removeBookmark(id) },
      onDismiss = { showFavoritesDialog = false }
    )
  }

  if (showHistoryDialog) {
    HistoryDialog(
      history = history,
      onSelectEntry = { entry ->
        showHistoryDialog = false
        resumeHistoryEntry(entry)
      },
      onRemoveEntry = { id -> deleteContinueWatchingEntry(id) },
      onClearHistory = { clearContinueWatchingHistory() },
      onDismiss = { showHistoryDialog = false }
    )
  }

  if (showGuideDialog) {
    RemoteGuideDialog(onDismiss = { showGuideDialog = false })
  }

  if (showQualityDialog) {
    VideoQualityDialog(
      currentQuality = currentVideoQuality,
      detectedHeights = detectedVideoQualities.mapNotNull { it.height.takeIf { h -> h > 0 } },
      onSelectQuality = { qualityId, qualityLabel ->
        showQualityDialog = false
        applyVideoQualityInPlayer(qualityId, qualityLabel)
      },
      onDismiss = { showQualityDialog = false }
    )
  }

  if (showDisplayModeDialog) {
    DisplayModeSelectionDialog(
      currentMode = displayMode,
      onModeSelected = { mode ->
        repository.setDisplayMode(mode)
        showDisplayModeDialog = false
        webViewRef?.settings?.userAgentString = resolveWebViewUserAgent(currentUrl, mode, isGeneralBrowserSession)
        if (mode == AppDisplayMode.TV) {
          activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
          SafeToast.show(context, "تم التحويل إلى منظور الشاشة أو التابلت (أفقي 16:9) 📺")
        } else {
          activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
          SafeToast.show(context, "تم التحويل إلى منظور الهاتف المحمول (رأسي/لمس) 📱")
        }
        webViewRef?.reload()
      },
      onDismiss = { showDisplayModeDialog = false }
    )
  }

  if (showAdBlockDialog) {
    AdBlockSettingsDialog(
      repository = repository,
      onDismiss = { showAdBlockDialog = false },
      onSettingsChanged = {
        webViewRef?.reload()
      }
    )
  }

  if (showUpdateDialog) {
    AppUpdateDialog(
      repository = repository,
      onDismiss = { showUpdateDialog = false }
    )
  }

  if (showDiagnosticsDialog) {
    DiagnosticsLogDialog(
      onDismiss = { showDiagnosticsDialog = false }
    )
  }

  if (showAccountDialog) {
    AccountAuthDialog(
      accountRepository = accountRepository,
      onAccountAuthenticated = { acc: UserAccountEntity ->
        if (acc.traktClientId.isNotBlank() && acc.traktAccessToken.isNotBlank()) {
          repository.saveTraktOAuthCredentials(
            clientId = acc.traktClientId,
            clientSecret = acc.traktClientSecret,
            accessToken = acc.traktAccessToken,
            refreshToken = acc.traktRefreshToken,
            expiresAtMs = acc.traktTokenExpiresAtMs,
            username = acc.traktUsername
          )
          triggerFullTraktSync(showToast = false)
        } else if (acc.traktClientId.isNotBlank()) {
          repository.saveTraktAppKeys(acc.traktClientId, acc.traktClientSecret)
        } else if (repository.isTraktConnected()) {
          // Persist currently linked Trakt credentials into this newly logged-in account
          scope.launch {
            accountRepository.saveTraktConfigForCurrentAccount(
              clientId = repository.getTraktClientId(),
              clientSecret = repository.getTraktClientSecret(),
              accessToken = repository.getTraktAccessToken(),
              refreshToken = repository.getTraktRefreshToken(),
              expiresAtMs = repository.getTraktTokenExpiresAtMs(),
              traktUsername = repository.getTraktUsername()
            )
          }
        }
      },
      onAccountLoggedOut = {
        repository.disconnectTrakt()
      },
      onDismiss = { showAccountDialog = false }
    )
  }

  prePlayQualitySheet?.let { sheet ->
    val realQualities = sheet.availableQualities
      .filter {
        it.height > 0 &&
          it.id != TvPreferencesRepository.QUALITY_AUTO &&
          it.id != TvPreferencesRepository.QUALITY_LOWEST &&
          !it.isAuto
      }
      .distinctBy { it.height }
      .sortedByDescending { it.height }
    val normalizedSelected = TvPreferencesRepository.normalizeQualityId(sheet.selectedQualityId)
    val sheetSubtitle = buildString {
      append(sheet.portal.displayNameArabic)
      if (sheet.serverName.isNotBlank()) {
        append(" • ")
        append(sheet.serverName)
      }
    }

    val prePlayStartFocusRequester = remember { FocusRequester() }
    AppBottomSheetContainer(
      title = sheet.title,
      subtitle = sheetSubtitle,
      initialFocusRequester = prePlayStartFocusRequester,
      onDismiss = { dismissPrePlayQualitySheet(returnToHome = true) },
      testTag = "pre_play_quality_sheet"
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "اختر الجودة قبل التشغيل",
            color = AppColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
          )
          if (sheet.isProbingQualities) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              CircularProgressIndicator(
                color = AppColors.Accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(14.dp)
              )
              Text(
                text = "جاري جلب الجودات...",
                color = AppColors.TextSecondary,
                fontSize = 11.5.sp
              )
            }
          }
        }

        val chipOptions = buildList {
          addAll(
            realQualities.map { variant ->
              variant.height.toString() to "${variant.height}p"
            }
          )
          add(TvPreferencesRepository.QUALITY_LOWEST to "توفير الباقة")
          add(TvPreferencesRepository.QUALITY_AUTO to "تلقائي")
        }

        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          chipOptions.forEach { (optionId, optionLabel) ->
            val isSelected = normalizedSelected == optionId
            val chipInteraction = remember { MutableInteractionSource() }
            val isChipFocused by chipInteraction.collectIsFocusedAsState()
            Surface(
              onClick = {
                prePlayQualitySheet = sheet.copy(selectedQualityId = optionId)
              },
              interactionSource = chipInteraction,
              color = when {
                isSelected -> AppColors.Accent
                isChipFocused -> AppColors.SurfaceAlt
                else -> AppColors.Background
              },
              shape = AppRadius.PillShape,
              border = BorderStroke(
                width = if (isSelected || isChipFocused) 2.dp else 1.dp,
                color = if (isSelected || isChipFocused) AppColors.Accent else AppColors.Border
              ),
              modifier = Modifier
                .heightIn(min = 42.dp)
                .testTag("preplay_quality_chip_$optionId")
            ) {
              Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
              ) {
                Text(
                  text = optionLabel.toWesternDigits(),
                  color = if (isSelected) AppColors.OnAccent else AppColors.TextPrimary,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          AppPrimaryButton(
            text = "تشغيل",
            icon = AppIcons.Play,
            enabled = true,
            onClick = { launchPlaybackFromPrePlaySheet(sheet) },
            modifier = Modifier
              .weight(1f)
              .focusRequester(prePlayStartFocusRequester),
            testTag = "btn_preplay_start"
          )
          AppOutlineButton(
            text = "تشغيل على الشاشة",
            icon = com.example.cast.CastIcons.Cast,
            onClick = {
              val rawCastHeaders = buildSourceBoundHeaders(
                refererUrl = sheet.refererUrl,
                userAgent = desktopChromeUa,
                explicitOrigin = sheet.originUrl
              )
              val castHeaders = com.example.cast.CastTvPlaybackCoordinator.buildCastHeadersWithOptionalCookie(
                refererUrl = sheet.refererUrl,
                userAgent = desktopChromeUa,
                explicitOrigin = sheet.originUrl,
                mediaUrl = sheet.streamUrl,
                existingHeaders = rawCastHeaders
              )
              val castAlts = seriesStructure.watchServers.map { srv ->
                com.example.cast.CastAlternativeServer(
                  name = srv.name,
                  embedUrl = srv.embedUrl,
                  isDirectEmbed = srv.isDirectEmbed,
                  directStreamUrl = srv.directStreamUrl
                )
              }
              val castSrvIdx = seriesStructure.watchServers.indexOfFirst {
                it.name == sheet.serverName || it.embedUrl == sheet.refererUrl
              }
              val castUrl = sheet.streamUrl
              val castTitle = sheet.title
              val castReferer = sheet.refererUrl
              val castResumeMs = pendingWebResumeSeekMs
              val castWatchUrl = sheet.watchPageUrl.ifBlank { activeWatchPageUrl.ifBlank { currentUrl } }
              val isPrePlaySeries = seriesStructure.isSeries && seriesStructure.currentEpisodeNumber > 0
              val prePlaySeason = if (isPrePlaySeries) seriesStructure.selectedSeasonNumber.coerceAtLeast(1) else 0
              val prePlayEp = if (isPrePlaySeries) seriesStructure.currentEpisodeNumber else 0
              val prePlayEpisodes = if (isPrePlaySeries) {
                seriesStructure.episodes
                  .filter { it.url.isNotBlank() && it.episodeNumber > 0 }
                  .take(com.example.cast.CastProtocol.MAX_CAST_EPISODES)
                  .map { ep ->
                    com.example.cast.CastEpisodeSummary(
                      number = ep.episodeNumber,
                      title = ep.title,
                      url = ep.url,
                      seasonNumber = if (ep.seasonNumber > 0) ep.seasonNumber else prePlaySeason
                    )
                  }
              } else {
                emptyList()
              }
              val prePlayNextEp = if (isPrePlaySeries) nextEpisodeItem else null
              val hasPrePlayWatchLink = castWatchUrl.startsWith("http", ignoreCase = true)
              val sendPrePlayMediaUrl = if (hasPrePlayWatchLink) "" else castUrl
              prePlayQualitySheet = null
              castManager.castNowOrPrompt(
                request = com.example.cast.CastPlayRequest(
                  mediaUrl = sendPrePlayMediaUrl,
                  title = castTitle,
                  refererUrl = if (hasPrePlayWatchLink) "" else castReferer,
                  userAgent = desktopChromeUa,
                  headers = if (hasPrePlayWatchLink) emptyMap() else castHeaders,
                  startPositionMs = castResumeMs,
                  resumePositionMs = castResumeMs,
                  watchPageUrl = castWatchUrl,
                  portalId = sheet.portal.id,
                  serverName = sheet.serverName,
                  preferredServerName = sheet.serverName,
                  selectedServerIndex = castSrvIdx,
                  alternativeServers = if (hasPrePlayWatchLink) castAlts.map { it.copy(directStreamUrl = "") } else castAlts,
                  selectedQuality = sheet.selectedQualityId,
                  mediaType = if (isPrePlaySeries) "tv" else "movie",
                  seriesTitle = seriesStructure.seriesTitle.ifBlank {
                    SearchAndSubtitlesService.stripEpisodeAndSeasonSuffix(castTitle)
                  },
                  seasonNumber = prePlaySeason,
                  episodeNumber = prePlayEp,
                  episodes = prePlayEpisodes,
                  nextEpisodeUrl = prePlayNextEp?.url.orEmpty(),
                  nextEpisodeTitle = prePlayNextEp?.let { ep ->
                    buildCleanEpisodeNavTitle(ep.seasonNumber, ep.episodeNumber, ep.title)
                  }.orEmpty()
                ),
                onToast = { msg -> SafeToast.show(context, msg) },
                onCastDispatched = {
                  resetPlayerStateOnExit(clearWebView = true)
                }
              )
            },
            testTag = "btn_preplay_cast_tv"
          )
          AppOutlineButton(
            text = "إلغاء",
            onClick = { dismissPrePlayQualitySheet(returnToHome = true) },
            testTag = "btn_preplay_cancel"
          )
        }
      }
    }
  }

  if (showCastSheet) {
    com.example.cast.CastAndRemoteSheet(
      castManager = castManager,
      hasAuthAccount = currentAccount != null,
      onOpenAccountDialog = { showAccountDialog = true },
      onDismiss = { castManager.dismissSheet() }
    )
  }

  if (showSettingsDialog) {
    UnifiedSettingsDialog(
      repository = repository,
      displayMode = displayMode,
      controlMode = controlMode,
      onOpenDisplayMode = { showDisplayModeDialog = true },
      onToggleControlMode = {
        val newMode = if (controlMode == ControlMode.VIRTUAL_MOUSE) ControlMode.DPAD_NAV else ControlMode.VIRTUAL_MOUSE
        controlMode = newMode
        repository.setControlMode(newMode)
        val msg = if (newMode == ControlMode.VIRTUAL_MOUSE) "تم تفعيل وضع الماوس (تحريك بالأسهم + نقر بـ OK)" else "تم تفعيل وضع الأسهم للتصفح والتمرير"
        SafeToast.show(context, msg)
      },
      onOpenAdBlock = { showAdBlockDialog = true },
      onOpenUpdate = { showUpdateDialog = true },
      onOpenDiagnostics = { showDiagnosticsDialog = true },
      onAdminTraktKeysUpdated = {
        if (repository.isTraktConnected()) {
          triggerFullTraktSync(showToast = false)
        }
      },
      onSportsSourcesChanged = {
        sportsViewModel.invalidateCache()
      },
      hasAuthAccount = currentAccount != null,
      onOpenAccount = { showAccountDialog = true },
      onOpenCast = { castManager.openSheet() },
      onDismiss = { showSettingsDialog = false }
    )
  }

  // Dedicated Full-Screen Sports Playback Overlay (NativeTvExoPlayer first, hardened WebView fallback)
  val sportsPlayback = activeSportsPlayback
  if (sportsPlayback != null) {
    val closeSportsPlayback: () -> Unit = {
      if (isFullscreenVideo) {
        toggleVideoFullscreen(false)
      }
      activeSportsPlayback = null
    }
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      if (sportsPlayback.isDirectMedia) {
        NativeTvExoPlayer(
          videoUrl = sportsPlayback.playbackUrl,
          title = "${sportsPlayback.matchTitle} • ${sportsPlayback.streamOption.serverName}",
          onDismiss = closeSportsPlayback,
          refererUrl = sportsPlayback.refererUrl,
          capturedHeaders = sportsPlayback.headers,
          selectedQuality = TvPreferencesRepository.QUALITY_AUTO,
          selectedResizeMode = currentVideoResizeMode,
          onSelectResizeMode = { mode ->
            repository.setVideoResizeMode(mode)
          },
          isFullscreen = isFullscreenVideo,
          onToggleFullscreen = { toggleVideoFullscreen(!isFullscreenVideo) },
          onOpenDiagnostics = { showDiagnosticsDialog = true },
          onCastToTv = { posMs, _, activeHeight ->
            val sportsCastHeaders = com.example.cast.CastTvPlaybackCoordinator.buildCastHeadersWithOptionalCookie(
              refererUrl = sportsPlayback.refererUrl,
              userAgent = desktopChromeUa,
              mediaUrl = sportsPlayback.playbackUrl,
              existingHeaders = sportsPlayback.headers
            )
            val sportsAlts = sportsPlayback.allStreams.map { opt ->
              com.example.cast.CastAlternativeServer(
                name = "${opt.sourceName} • ${opt.serverName}",
                embedUrl = opt.streamUrl,
                isDirectEmbed = true,
                directStreamUrl = if (opt.id == sportsPlayback.streamOption.id) sportsPlayback.playbackUrl else ""
              )
            }
            castManager.castNowOrPrompt(
              request = com.example.cast.CastPlayRequest(
                mediaUrl = sportsPlayback.playbackUrl,
                title = "${sportsPlayback.matchTitle} • ${sportsPlayback.streamOption.serverName}",
                refererUrl = sportsPlayback.refererUrl,
                userAgent = desktopChromeUa,
                headers = sportsCastHeaders,
                startPositionMs = posMs,
                isLive = true,
                serverName = sportsPlayback.streamOption.serverName,
                selectedServerIndex = sportsPlayback.allStreams.indexOfFirst { it.id == sportsPlayback.streamOption.id },
                alternativeServers = sportsAlts,
                selectedQuality = if (activeHeight > 0) activeHeight.toString() else TvPreferencesRepository.QUALITY_AUTO,
                mediaType = "sports"
              ),
              onToast = { msg -> SafeToast.show(context, msg) },
              onCastDispatched = {
                // Clean phone hand-off: release local sports ExoPlayer after TV accepts /play (HTTP 200)
                if (isFullscreenVideo) toggleVideoFullscreen(false)
                activeSportsPlayback = null
              }
            )
          },
          audioBoostPercent = audioBoostPercent,
          onAudioBoostChanged = { pct -> repository.setAudioBoostPercent(pct) },
          onFallbackToWebPlayer = {
            val currentIdx = sportsPlayback.allStreams.indexOfFirst { it.id == sportsPlayback.streamOption.id }
            val remainingServers = if (currentIdx >= 0 && currentIdx + 1 < sportsPlayback.allStreams.size) {
              sportsPlayback.allStreams.subList(currentIdx + 1, sportsPlayback.allStreams.size)
            } else {
              emptyList()
            }
            if (remainingServers.isNotEmpty()) {
              scope.launch {
                var switched = false
                for (nextOption in remainingServers) {
                  try {
                    val nextResolved = sportsViewModel.resolvePlayableStream(nextOption)
                    if (nextResolved.playbackUrl.isNotBlank()) {
                      SafeToast.show(
                        context,
                        "جاري التبديل تلقائياً إلى ${nextOption.sourceName} • ${nextOption.serverName}..."
                      )
                      activeSportsPlayback = sportsPlayback.copy(
                        streamOption = nextOption,
                        playbackUrl = nextResolved.playbackUrl,
                        refererUrl = nextResolved.refererUrl,
                        isDirectMedia = nextResolved.isDirectMedia,
                        headers = nextResolved.headers
                      )
                      AppDiagnosticsLogger.clearPlayerError()
                      switched = true
                      break
                    }
                  } catch (_: Throwable) {
                  }
                }
                if (!switched) {
                  val embedFallback = sportsPlayback.streamOption.streamUrl
                  if (embedFallback.isNotBlank() && !embedFallback.equals(sportsPlayback.playbackUrl, ignoreCase = true)) {
                    activeSportsPlayback = sportsPlayback.copy(
                      playbackUrl = embedFallback,
                      isDirectMedia = false
                    )
                    AppDiagnosticsLogger.clearPlayerError()
                  } else {
                    SafeToast.show(context, "المصدر مش شغال، جرب سيرفر آخر")
                    closeSportsPlayback()
                  }
                }
              }
            } else {
              // Seamlessly fall back to hardened SportsEmbedWebViewPlayer using original embed URL
              val embedFallback = sportsPlayback.streamOption.streamUrl
              if (embedFallback.isNotBlank() && !embedFallback.equals(sportsPlayback.playbackUrl, ignoreCase = true)) {
                activeSportsPlayback = sportsPlayback.copy(
                  playbackUrl = embedFallback,
                  isDirectMedia = false
                )
              } else {
                SafeToast.show(context, "المصدر مش شغال، جرب سيرفر آخر")
                closeSportsPlayback()
              }
            }
          },
          modifier = Modifier.fillMaxSize()
        )
      } else {
        SportsEmbedWebViewPlayer(
          matchTitle = sportsPlayback.matchTitle,
          serverLabel = "${sportsPlayback.streamOption.sourceName} • ${sportsPlayback.streamOption.serverName}",
          embedUrl = sportsPlayback.playbackUrl,
          refererUrl = sportsPlayback.refererUrl,
          repository = repository,
          isFullscreen = isFullscreenVideo,
          onToggleFullscreen = { toggleVideoFullscreen(!isFullscreenVideo) },
          onDirectStreamSniffed = { directUrl, hdrs ->
            activeSportsPlayback = sportsPlayback.copy(
              playbackUrl = directUrl,
              isDirectMedia = true,
              headers = hdrs
            )
          },
          onBack = closeSportsPlayback,
          modifier = Modifier.fillMaxSize()
        )
      }
    }
  }
  SafeToastOverlay()
  }
  }
}

@Composable
private fun PlayerCompactSquareBtn(
  icon: ImageVector,
  contentDescription: String,
  isActive: Boolean = false,
  onClick: () -> Unit,
  testTag: String
) {
  PlayerToolbarCapsuleButton(
    icon = icon,
    contentDescription = contentDescription,
    isActive = isActive,
    onClick = onClick,
    testTag = testTag
  )
}

@Composable
private fun WebPlayerFocusSquareBtn(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  testTag: String,
  isPrimaryAccent: Boolean = false,
  isAccentBorder: Boolean = false
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val bgColor = when {
    isPrimaryAccent -> AppColors.Accent
    isFocused -> AppColors.AccentSubtle
    else -> AppColors.SurfaceAlt
  }
  val borderStroke = when {
    isFocused -> BorderStroke(2.5.dp, if (isPrimaryAccent) Color.White else AppColors.AccentFocus)
    isPrimaryAccent -> null
    isAccentBorder -> BorderStroke(1.dp, AppColors.Accent)
    else -> BorderStroke(1.dp, AppColors.Border)
  }
  val iconTint = when {
    isPrimaryAccent -> Color.Black
    isFocused || isAccentBorder -> AppColors.Accent
    else -> AppColors.TextPrimary
  }

  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = bgColor,
    shape = AppRadius.ButtonShape,
    border = borderStroke,
    modifier = Modifier
      .size(48.dp)
      .testTag(testTag)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = iconTint,
        modifier = Modifier.size(if (isPrimaryAccent) 22.dp else 20.dp)
      )
    }
  }
}

@Composable
private fun WatchTopBarSquareBtn(
  icon: ImageVector,
  tint: Color,
  containerColor: Color,
  contentDescription: String,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = if (isFocused) AppColors.AccentSubtle else containerColor,
    shape = RoundedCornerShape(8.dp),
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) AppColors.AccentFocus else CinemaBorder
    ),
    modifier = Modifier
      .size(40.dp)
      .heightIn(min = 40.dp)
      .widthIn(min = 40.dp)
      .testTag(testTag)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = Modifier.size(20.dp)
      )
    }
  }
}
