package com.example.ui

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import com.example.audio.CleanAudioBoostController
import com.example.audio.CleanAudioBoostMath
import android.util.TypedValue
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.AppDiagnosticsLogger
import com.example.data.PlaybackForensicsTracker
import com.example.data.SearchAndSubtitlesService
import com.example.data.TvPreferencesRepository
import com.example.model.StreamingPortal
import com.example.model.SubtitleEdgeStyle
import com.example.model.SubtitleItem
import com.example.model.SubtitleStyleConfig
import com.example.model.VideoQualityOption
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Protocol
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.CinemaAccent
import com.example.ui.theme.CinemaBorder
import com.example.ui.theme.CinemaDarkBackground
import com.example.ui.theme.CinemaFocusGlow
import com.example.ui.theme.CinemaPrimary
import com.example.ui.theme.CinemaSecondary
import com.example.ui.theme.CinemaSuccess
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.CinemaSurfaceVariant
import com.example.ui.theme.ClipboxWhite
import com.example.ui.theme.LocalLightweightMode
import com.example.ui.theme.toWesternDigits

private inline fun <reified T : Throwable> findThrowableCause(root: Throwable?): T? {
  var cur = root
  var depth = 0
  while (cur != null && depth < 6) {
    if (cur is T) return cur
    cur = cur.cause
    depth++
  }
  return null
}

/**
 * Lightweight native container around Media3 PlayerView that observes touch activity
 * for the auto-hide timer WITHOUT stealing touches from seekbar or transport buttons,
 * and avoids adding an extra fullscreen Compose pointerInput overlay on low-RAM Mali-400 devices.
 */
private class PlayerTouchContainerFrameLayout(
  context: Context,
  private val onVisibleTouchInteraction: () -> Unit
) : FrameLayout(context) {
  override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
    if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP) {
      onVisibleTouchInteraction()
    }
    return super.dispatchTouchEvent(ev)
  }
}

internal const val RESUME_AUTO_COUNTDOWN_SECONDS = 10

internal fun formatResumeCountdownButtonLabel(secondsRemaining: Int): String =
  "استكمال (${secondsRemaining.coerceAtLeast(0)})".toWesternDigits()

internal fun formatPlaybackTimestampMs(positionMs: Long): String {
  val totalSec = (positionMs / 1000L).coerceAtLeast(0L)
  val hours = totalSec / 3600L
  val mins = (totalSec % 3600L) / 60L
  val secs = totalSec % 60L
  return if (hours > 0L) {
    String.format(java.util.Locale.US, "%02d:%02d:%02d", hours, mins, secs)
  } else {
    String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
  }
}

private fun extractHostForRecoveryLog(rawUrl: String?): String {
  val trimmed = rawUrl?.trim().orEmpty()
  if (trimmed.isBlank()) return "none"
  return try {
    Uri.parse(trimmed).host?.takeIf { it.isNotBlank() }
      ?: trimmed.substringAfter("://", "").substringBefore('/').substringBefore('?').ifBlank { "unknown" }
  } catch (_: Throwable) {
    "unknown"
  }
}

private fun isSingleVariantChildPlaylistUrl(rawUrl: String): Boolean {
  val path = rawUrl.trim().substringBefore('?').substringBefore('#').lowercase()
  if (!path.contains(".m3u8")) return false
  if (path.contains("master.m3u8") ||
    path.contains(".urlset") ||
    path.contains("/playlist.m3u8") ||
    path.contains(".mpd")
  ) {
    return false
  }
  return path.contains("index-") ||
    path.contains("chunklist") ||
    path.contains("prog_index") ||
    Regex("_[lnhxo]/[^/]*\\.m3u8$").containsMatchIn(path) ||
    Regex("/\\d{3,4}p/[^/]*\\.m3u8$").containsMatchIn(path)
}

private fun pickLiveSupportedAlternateHeight(
  supportedHeights: Collection<Int>,
  failingHeight: Int,
  excludedHeights: Set<Int> = emptySet()
): Int? {
  val distinctSorted = supportedHeights.filter { it in 140..2160 }.distinct().sorted()
  if (distinctSorted.size < 2) return null
  val others = distinctSorted.filter { h ->
    (failingHeight <= 0 || abs(h - failingHeight) > 45) &&
      excludedHeights.none { ex -> abs(h - ex) <= 45 }
  }
  if (others.isEmpty()) return null
  return if (failingHeight > 0) {
    others.firstOrNull { it > failingHeight } ?: others.lastOrNull()
  } else {
    others.firstOrNull()
  }
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalLayoutApi::class)
@Composable
fun NativeTvExoPlayer(
  videoUrl: String,
  title: String,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  refererUrl: String = "https://topcinema.io",
  capturedHeaders: Map<String, String> = emptyMap(),
  userAgent: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36",
  selectedQuality: String = TvPreferencesRepository.QUALITY_LOWEST,
  selectedResizeMode: String = TvPreferencesRepository.RESIZE_MODE_FIT,
  onSelectResizeMode: (String) -> Unit = {},
  availableQualities: List<VideoQualityOption> = emptyList(),
  onSelectQualityOption: (VideoQualityOption) -> Unit = {},
  activeSubtitle: SubtitleItem? = null,
  subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
  onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit = {},
  nextEpisodeTitle: String? = null,
  isAutoPlayNextEnabled: Boolean = true,
  onToggleAutoPlayNext: (Boolean) -> Unit = {},
  isClearSubtitleOnEpisodeChange: Boolean = true,
  onToggleClearSubtitleOnEpisodeChange: (Boolean) -> Unit = {},
  onPlayNextEpisode: () -> Unit = {},
  contentKey: String = "",
  savedResumePositionMs: Long = 0L,
  savedResumePercent: Float = 0f,
  resumeFromTraktSync: Boolean = false,
  onSavePlaybackProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
  onClearPlaybackProgress: () -> Unit = {},
  isFullscreen: Boolean = false,
  onToggleFullscreen: () -> Unit = {},
  onOpenSubtitles: () -> Unit = {},
  onOpenDiagnostics: () -> Unit = {},
  onQualitiesDetected: (List<VideoQualityOption>) -> Unit = {},
  onQualityUnavailable: (requestedHeight: Int, actualHeight: Int) -> Unit = { _, _ -> },
  audioBoostPercent: Int = 100,
  onAudioBoostChanged: (Int) -> Unit = {},
  isCurrentEpisodeWatched: Boolean = false,
  onAutoMarkWatched: () -> Unit = {},
  onToggleWatchedManual: () -> Unit = {},
  onScrobbleEvent: (action: String, progressPercent: Float) -> Unit = { _, _ -> },
  externalPause: Boolean = false,
  isExternalOverlayOpen: Boolean = false,
  onOpenEpisodesSheet: (() -> Unit)? = null,
  isFavorite: Boolean = false,
  onToggleFavorite: (() -> Unit)? = null,
  recoveryResumePositionMs: Long = 0L,
  recoveryAttemptId: Long = 0L,
  recoveryEpisodeKey: String = "",
  activeServerIndex: Int = -1,
  activeServerName: String = "",
  activeSourceLabel: String? = null,
  onCdnHttpRecoveryRequested: ((attemptId: Long, httpStatusCode: Int, reason: String, failedUrl: String, failurePosMs: Long) -> Unit)? = null,
  onRecoveryPlaybackConfirmed: ((attemptId: Long) -> Unit)? = null,
  isCastPlaybackMode: Boolean = false,
  onCastToTv: ((positionMs: Long, isPlaying: Boolean, activeHeight: Int) -> Unit)? = null,
  activePortal: StreamingPortal = StreamingPortal.TOP_CINEMA,
  availablePortals: List<StreamingPortal> = com.example.data.PlaybackFailoverSession.enabledSourceOrder(),
  onSwitchPortal: ((StreamingPortal) -> Unit)? = null,
  availableServers: List<PlayerGearServerOption> = emptyList(),
  isTvMode: Boolean = false,
  externalGearRequestNonce: Int = 0,
  externalGearInitialCategory: PlayerGearCategory? = null,
  isSeriesContent: Boolean = onOpenEpisodesSheet != null,
  onClearActiveSubtitle: (() -> Unit)? = null,
  allowWebFallbackSwitch: Boolean = false,
  isOfflineErrorVisible: Boolean = false,
  onRetryOfflinePlayback: (() -> Unit)? = null,
  userSelectedServerManually: Boolean = false,
  newsTickerRepository: com.example.data.TvPreferencesRepository? = null,
  onFallbackToWebPlayer: () -> Unit = onDismiss
) {
  val context = LocalContext.current
  val playerScope = rememberCoroutineScope()
  val isLightweightMode = LocalLightweightMode.current
  // Ensure permissive SSL socket factory is installed before ExoPlayer opens any HTTPS connection
  remember {
    SearchAndSubtitlesService.installPermissiveSslForStreaming()
    true
  }

  val latestVideoUrl by rememberUpdatedState(videoUrl)
  val latestTitle by rememberUpdatedState(title)
  val latestContentKey by rememberUpdatedState(contentKey)
  val latestSavedResumePositionMs by rememberUpdatedState(savedResumePositionMs)
  val latestSavedResumePercent by rememberUpdatedState(savedResumePercent)
  val latestResumeFromTraktSync by rememberUpdatedState(resumeFromTraktSync)
  val latestOnQualitiesDetected by rememberUpdatedState(onQualitiesDetected)
  val latestSelectedQuality by rememberUpdatedState(selectedQuality)
  val latestAvailableQualities by rememberUpdatedState(availableQualities)
  val latestOnSelectQualityOption by rememberUpdatedState(onSelectQualityOption)
  val latestNextEpisodeTitle by rememberUpdatedState(nextEpisodeTitle)
  val latestIsAutoPlayNextEnabled by rememberUpdatedState(isAutoPlayNextEnabled)
  val latestOnPlayNextEpisode by rememberUpdatedState(onPlayNextEpisode)
  val latestOnSavePlaybackProgress by rememberUpdatedState(onSavePlaybackProgress)
  val latestOnClearPlaybackProgress by rememberUpdatedState(onClearPlaybackProgress)
  val latestOnAutoMarkWatched by rememberUpdatedState(onAutoMarkWatched)
  val latestOnScrobbleEvent by rememberUpdatedState(onScrobbleEvent)
  val latestOnQualityUnavailable by rememberUpdatedState(onQualityUnavailable)
  val latestRecoveryAttemptId by rememberUpdatedState(recoveryAttemptId)
  val latestRecoveryEpisodeKey by rememberUpdatedState(recoveryEpisodeKey)
  val latestActiveServerIndex by rememberUpdatedState(activeServerIndex)
  val latestActiveServerName by rememberUpdatedState(activeServerName)
  val latestOnCdnHttpRecoveryRequested by rememberUpdatedState(onCdnHttpRecoveryRequested)
  val latestOnRecoveryPlaybackConfirmed by rememberUpdatedState(onRecoveryPlaybackConfirmed)
  val latestIsCastPlaybackMode by rememberUpdatedState(isCastPlaybackMode)
  val latestUserSelectedServerManually by rememberUpdatedState(userSelectedServerManually)
  val latestOnFallbackToWebPlayer by rememberUpdatedState(onFallbackToWebPlayer)

  var currentAudioBoostPercent by remember { mutableIntStateOf(CleanAudioBoostMath.clampBoostPercent(audioBoostPercent)) }
  var preMuteAudioBoostPercent by remember {
    mutableIntStateOf(CleanAudioBoostMath.clampBoostPercent(audioBoostPercent).takeIf { it > 0 } ?: 100)
  }
  val audioBoostController = remember { CleanAudioBoostController() }
  var activeAudioDspLabel by remember { mutableStateOf("صوت أصلي نقي") }
  var hasAutoMarkedWatched by remember(videoUrl, contentKey) { mutableStateOf(false) }
  var lastScrobbleActionState by remember(videoUrl, contentKey) { mutableStateOf("") }
  var lastScrobbleSentAtMsState by remember(videoUrl, contentKey) { mutableLongStateOf(0L) }
  var hasSentScrobbleStartForSession by remember(videoUrl, contentKey) { mutableStateOf(false) }
  val playerRootFocusRequester = remember { FocusRequester() }
  val exoTopFirstFocusRequester = remember { FocusRequester() }
  val exoTopGearFocusRequester = remember { FocusRequester() }

  LaunchedEffect(audioBoostPercent) {
    val clamped = CleanAudioBoostMath.clampBoostPercent(audioBoostPercent)
    currentAudioBoostPercent = clamped
    if (clamped > 0) {
      preMuteAudioBoostPercent = clamped
    }
  }

  var retryAttempt by remember(videoUrl, recoveryAttemptId) { mutableIntStateOf(0) }
  var useLocalProxyForCurrentUrl by remember(videoUrl, recoveryAttemptId) { mutableStateOf(false) }
  var hasReachedReadyOnce by remember(videoUrl) { mutableStateOf(false) }
  // NEVER reset castSameTrackRetryCount / lastCdnErrorPosMs / failedTrackHeightsAtSamePos on STATE_READY!
  // Only reset after playback genuinely advances continuously >= 5000ms past lastCdnErrorPosMs while playing.
  var castSameTrackRetryCount by remember(videoUrl, recoveryEpisodeKey) { mutableIntStateOf(0) }
  var lastCdnErrorPosMs by remember(videoUrl, recoveryEpisodeKey) { mutableLongStateOf(-1L) }
  val failedTrackHeightsAtSamePos = remember(videoUrl, recoveryEpisodeKey) { mutableSetOf<Int>() }
  var pendingRetryBackoffMs by remember(videoUrl, recoveryAttemptId) { mutableLongStateOf(0L) }
  // Single source of truth for BOTH exo_top and Media3 PlayerView controller visibility
  var areControlsVisible by remember(videoUrl) { mutableStateOf(true) }
  var isPlayerPaused by remember(videoUrl) { mutableStateOf(false) }
  var playerPlaybackState by remember(videoUrl) { mutableIntStateOf(Player.STATE_IDLE) }
  var isPlayerActivelyPlaying by remember(videoUrl) { mutableStateOf(false) }
  var controllerAutoHideResetNonce by remember(videoUrl) { mutableIntStateOf(0) }
  var wakeConsumedKeyCode by remember { mutableIntStateOf(android.view.KeyEvent.KEYCODE_UNKNOWN) }
  var activeResizeMode by remember {
    mutableStateOf(TvPreferencesRepository.normalizeVideoResizeMode(selectedResizeMode))
  }
  val latestActiveResizeMode by rememberUpdatedState(activeResizeMode)
  val latestIsFullscreen by rememberUpdatedState(isFullscreen)
  var resizeHudMessage by remember { mutableStateOf<String?>(null) }
  var resizeHudNonce by remember { mutableIntStateOf(0) }
  var actualVideoResolution by remember(videoUrl) { mutableStateOf("") }
  var showGearSettingsMenu by remember { mutableStateOf(false) }
  var activeGearInitialCategory by remember { mutableStateOf<PlayerGearCategory?>(null) }
  LaunchedEffect(externalGearRequestNonce) {
    if (externalGearRequestNonce > 0) {
      activeGearInitialCategory = externalGearInitialCategory
      showGearSettingsMenu = true
    }
  }
  var currentPlaybackSpeed by remember { mutableFloatStateOf(1.0f) }
  var isPlaybackSpeedSupported by remember(videoUrl) { mutableStateOf(true) }
  var embeddedAudioTracks by remember(videoUrl) { mutableStateOf<List<PlayerGearTrackOption>>(emptyList()) }
  var embeddedSubtitleTracks by remember(videoUrl) { mutableStateOf<List<PlayerGearTrackOption>>(emptyList()) }
  var currentPlaybackPosMs by remember(videoUrl, contentKey, recoveryEpisodeKey) { mutableLongStateOf(0L) }
  var lastKnownGoodPositionMs by remember(videoUrl, contentKey, recoveryEpisodeKey) {
    mutableLongStateOf(recoveryResumePositionMs.coerceAtLeast(0L))
  }
  var mediaItemPreparedForUrl by remember(videoUrl, contentKey, recoveryEpisodeKey) { mutableStateOf(false) }
  var hasReachedReadyForUrl by remember(videoUrl, contentKey, recoveryEpisodeKey) { mutableStateOf(false) }
  var hasActivelyAdvancedForUrl by remember(videoUrl, contentKey, recoveryEpisodeKey) { mutableStateOf(false) }
  var readyStartPosMsForUrl by remember(videoUrl, contentKey, recoveryEpisodeKey) { mutableLongStateOf(0L) }
  var detectedTrackHeights by remember(videoUrl) { mutableStateOf<List<Int>>(emptyList()) }
  var confirmedSingleVariantTrackHeight by remember(videoUrl) { mutableIntStateOf(0) }
  var currentActiveVideoHeight by remember(videoUrl) { mutableIntStateOf(0) }
  var recoveryForcedHeight by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf<Int?>(null) }
  val failedTrackHeights = remember(videoUrl, recoveryEpisodeKey) { mutableSetOf<Int>() }
  var hasTriedAlternateTrackForLoad by remember(videoUrl, recoveryAttemptId) { mutableStateOf(false) }
  var pendingAltTrackTargetHeight by remember(videoUrl, recoveryAttemptId) { mutableIntStateOf(0) }
  var pendingAltTrackSourceHeight by remember(videoUrl, recoveryAttemptId) { mutableIntStateOf(0) }
  var pendingAltTrackHttpCode by remember(videoUrl, recoveryAttemptId) { mutableIntStateOf(0) }
  var pendingAltTrackFailurePosMs by remember(videoUrl, recoveryAttemptId) { mutableLongStateOf(0L) }
  var pendingAltTrackAttemptKey by remember(videoUrl, recoveryAttemptId) { mutableStateOf("") }
  var pendingAltTrackConfirmed by remember(videoUrl, recoveryAttemptId) { mutableStateOf(false) }
  var pendingAltTrackNonce by remember(videoUrl, recoveryAttemptId) { mutableIntStateOf(0) }
  var userPausedDuringRecovery by remember(videoUrl, recoveryAttemptId, recoveryEpisodeKey) { mutableStateOf(false) }
  val escalatedRecoveryAttemptKeys = remember(recoveryEpisodeKey) {
    java.util.Collections.synchronizedSet(mutableSetOf<String>())
  }
  var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
  var isPlayerReleased by remember { mutableStateOf(false) }
  var serverGeneration by remember { mutableLongStateOf(0L) }
  var stallWatchdogJob by remember { mutableStateOf<Job?>(null) }
  var firstFrameWatchdogJob by remember { mutableStateOf<Job?>(null) }
  var stallRecoveryAttempts by remember(recoveryEpisodeKey) { mutableIntStateOf(0) }
  val sampleQueueRetriedHosts = remember(recoveryEpisodeKey) { mutableSetOf<String>() }
  var forceUnconstrainedSampleQueueRetry by remember(videoUrl, recoveryAttemptId) { mutableStateOf(false) }
  var useChunklessHlsPreparation by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf(true) }
  var hasRenderedFirstFrameForCurrentUrl by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf(false) }
  var firstFrameLoggedForCurrentUrl by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf(false) }
  var prepareStartElapsedMs by remember(videoUrl, recoveryEpisodeKey) { mutableLongStateOf(0L) }
  var isInSampleQueueRetryTransition by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf(false) }
  var showStallRetryUi by remember(videoUrl, recoveryEpisodeKey) { mutableStateOf(false) }
  var wasPlayingBeforeExternalPause by remember { mutableStateOf(false) }
  val latestExternalPause by rememberUpdatedState(externalPause)

  fun cancelFirstFrameWatchdog(bumpGeneration: Boolean = false) {
    firstFrameWatchdogJob?.cancel()
    firstFrameWatchdogJob = null
    if (bumpGeneration) {
      serverGeneration += 1L
    }
  }

  // Per-episode reset so failed hosts/sampleQueue flags never accumulate across titles or episodes
  LaunchedEffect(recoveryEpisodeKey) {
    sampleQueueRetriedHosts.clear()
    useChunklessHlsPreparation = true
    forceUnconstrainedSampleQueueRetry = false
    hasRenderedFirstFrameForCurrentUrl = false
    firstFrameLoggedForCurrentUrl = false
    prepareStartElapsedMs = 0L
    isInSampleQueueRetryTransition = false
    showStallRetryUi = false
    cancelFirstFrameWatchdog(bumpGeneration = true)
  }

  fun currentRecoveryAttemptKey(): String =
    if (latestRecoveryAttemptId > 0L) {
      "${latestRecoveryEpisodeKey}|rec=${latestRecoveryAttemptId}"
    } else {
      "${latestRecoveryEpisodeKey}|url=${latestVideoUrl}"
    }

  fun escalateRecoveryOnce(
    httpStatusCode: Int,
    reason: String,
    failurePosMs: Long,
    expectedAttemptKey: String = currentRecoveryAttemptKey(),
    expectedAttemptId: Long = latestRecoveryAttemptId
  ): Boolean {
    if (isPlayerReleased) return false
    if (com.example.data.PrayerPauseController.shouldBlockRecovery("escalate_recovery:$reason")) return false
    if (expectedAttemptKey != currentRecoveryAttemptKey()) return false
    if (!escalatedRecoveryAttemptKeys.add(expectedAttemptKey)) return false
    stallWatchdogJob?.cancel()
    stallWatchdogJob = null
    cancelFirstFrameWatchdog(bumpGeneration = false)
    serverGeneration += 1L
    recoveryForcedHeight = null
    val recoveryCb = latestOnCdnHttpRecoveryRequested
    if (recoveryCb != null) {
      recoveryCb(expectedAttemptId, httpStatusCode, reason, latestVideoUrl, failurePosMs.coerceAtLeast(0L))
    } else if (latestIsCastPlaybackMode) {
      AppDiagnosticsLogger.log(
        "CastRecovery",
        "[CastRecovery] Recovery callback unavailable in cast mode (reason=$reason, pos=${failurePosMs}ms) — keeping player alive instead of dead WebView fallback",
        isError = true
      )
    } else {
      AppDiagnosticsLogger.activePlayerMode = "WebView Fallback (بسبب $reason)"
      latestOnFallbackToWebPlayer()
    }
    return true
  }

  LaunchedEffect(selectedResizeMode) {
    activeResizeMode = TvPreferencesRepository.normalizeVideoResizeMode(selectedResizeMode)
  }

  LaunchedEffect(resizeHudNonce) {
    if (resizeHudNonce > 0) {
      delay(1800L)
      resizeHudMessage = null
    }
  }

  // Cross-Source & Cross-Device (Trakt) Resume Playback State
  var activeRecoverySeekMs by remember(videoUrl, recoveryResumePositionMs, recoveryAttemptId) {
    mutableLongStateOf(recoveryResumePositionMs.coerceAtLeast(0L))
  }
  var hasAppliedRecoverySeek by remember(videoUrl, recoveryResumePositionMs, recoveryAttemptId) { mutableStateOf(false) }
  var effectiveResumePositionMs by remember(contentKey, savedResumePositionMs, savedResumePercent) {
    mutableLongStateOf(savedResumePositionMs.coerceAtLeast(0L))
  }
  var hasHandledPercentResume by remember(contentKey, savedResumePercent, recoveryResumePositionMs, recoveryAttemptId) {
    mutableStateOf(recoveryResumePositionMs > 0L || recoveryAttemptId > 0L)
  }
  var showResumePrompt by remember(contentKey, savedResumePositionMs, savedResumePercent, recoveryResumePositionMs, recoveryAttemptId) {
    mutableStateOf(recoveryResumePositionMs <= 0L && recoveryAttemptId <= 0L && contentKey.isNotBlank() && savedResumePositionMs > 15_000L)
  }
  var resumeCountdownSeconds by remember(contentKey, savedResumePositionMs, savedResumePercent, recoveryResumePositionMs, recoveryAttemptId) {
    mutableIntStateOf(RESUME_AUTO_COUNTDOWN_SECONDS)
  }
  var pendingResumeSeekMs by remember(contentKey) { mutableLongStateOf(0L) }
  var lastProgressSaveWallMs by remember(contentKey) { mutableLongStateOf(0L) }
  var lastProgressSavePosMs by remember(contentKey) { mutableLongStateOf(-1L) }
  var lastScrobbleCheckpointWallMs by remember(contentKey) { mutableLongStateOf(0L) }
  var lastScrobbleCheckpointPct by remember(contentKey) { mutableFloatStateOf(-1f) }
  val resumeButtonFocusRequester = remember { FocusRequester() }
  val startOverButtonFocusRequester = remember { FocusRequester() }
  val isResumeDialogVisible = showResumePrompt && effectiveResumePositionMs > 15_000L

  LaunchedEffect(recoveryResumePositionMs, recoveryAttemptId) {
    if (recoveryResumePositionMs > 0L || recoveryAttemptId > 0L) {
      showResumePrompt = false
      hasHandledPercentResume = true
      pendingResumeSeekMs = 0L
      if (recoveryResumePositionMs > 0L) {
        activeRecoverySeekMs = recoveryResumePositionMs
        hasAppliedRecoverySeek = false
        lastKnownGoodPositionMs = recoveryResumePositionMs
      }
    }
  }

  // Auto-Play Next Episode Countdown State (reset cleanly on every new episode/stream)
  var showNextEpisodeCountdown by remember(videoUrl, contentKey) { mutableStateOf(false) }
  var nextEpisodeCountdownSec by remember(videoUrl, contentKey) { mutableIntStateOf(5) }
  var userCancelledNextEpisode by remember(videoUrl, contentKey) { mutableStateOf(false) }
  var hasTriggeredAutoNext by remember(videoUrl, contentKey) { mutableStateOf(false) }

  // Dedicated OkHttpClient tuned for TV boxes (BeoutQ/Xiaomi) & TopCinema CDNs:
  // - retryOnConnectionFailure(true)
  // - HTTP/1.1 protocol avoids abrupt HTTP/2 unexpected-end-of-stream EOF on CDN edge servers
  // - 3-minute connection pool keeps sockets alive and avoids repeated TLS/TCP handshakes
  val streamingOkHttpClient = remember {
    SearchAndSubtitlesService.buildSslTolerantHttpClient()
      .newBuilder()
      .addInterceptor(PlaybackForensicsTracker.buildStreamHttpLoggingInterceptor())
      .retryOnConnectionFailure(true)
      .protocols(listOf(Protocol.HTTP_1_1))
      .connectionPool(ConnectionPool(6, 3, TimeUnit.MINUTES))
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .writeTimeout(12, TimeUnit.SECONDS)
      .build()
  }

  val httpDataSourceFactory = remember(streamingOkHttpClient) {
    OkHttpDataSource.Factory(streamingOkHttpClient)
  }

  // Targeted LoadErrorHandlingPolicy (Media3 1.5.1, API 24+ safe):
  // - 403 / 404 / 410: immediate fast-fail (C.TIME_UNSET, 0 retries)
  // - 502 / 503 / 504 / 429: up to 4 retries with short backoff (800ms, 1500ms, 2500ms, 3500ms)
  // - SocketTimeoutException / transient Wi-Fi blips: preserve 2-3 retries
  val resilientLoadErrorPolicy = remember {
    object : DefaultLoadErrorHandlingPolicy(4) {
      override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val ex = loadErrorInfo.exception
        val httpEx = findThrowableCause<HttpDataSource.InvalidResponseCodeException>(ex)
        if (httpEx != null) {
          val policyDelay = com.example.data.ServerFailoverSelector.getRetryDelayMsForHttpStatus(
            statusCode = httpEx.responseCode,
            errorCount = loadErrorInfo.errorCount
          )
          if (policyDelay == -1L) return C.TIME_UNSET
          if (policyDelay >= 0L) return policyDelay
        }
        val isSocketTimeout = findThrowableCause<SocketTimeoutException>(ex) != null
        val msg = (ex.message ?: ex.cause?.message ?: "").lowercase()
        val isTransientWifiBlip = isSocketTimeout || (
          ex is IOException && (
            msg.contains("unexpected end of stream") ||
              msg.contains("eof") ||
              msg.contains("reset") ||
              msg.contains("closed") ||
              msg.contains("timeout")
            )
          )
        if (isTransientWifiBlip) {
          return if (loadErrorInfo.errorCount <= 3) {
            (loadErrorInfo.errorCount * 800L).coerceAtMost(2400L)
          } else {
            C.TIME_UNSET
          }
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
      }
    }
  }

  val isConstrainedDevice = remember(context) {
    ExoPlayerStabilityHelper.inspectDeviceMemory(context).isConstrainedDevice
  }
  val balancedLowRamLoadControl = remember(context) {
    ExoPlayerStabilityHelper.buildMemoryAwareLoadControl(context)
  }

  var sessionExplicitQualityId by remember(videoUrl) { mutableStateOf<String?>(null) }
  var hasReloadedForExplicitQuality by remember(videoUrl) { mutableStateOf(false) }

  fun resolveEffectiveSessionQualityId(candidateId: String): String {
    val forced = recoveryForcedHeight
    if (forced != null && forced > 0) {
      return forced.toString()
    }
    val norm = TvPreferencesRepository.normalizeQualityId(candidateId)
    val explicit = sessionExplicitQualityId
    return if (
      norm == TvPreferencesRepository.QUALITY_LOWEST &&
      !explicit.isNullOrBlank() &&
      explicit != TvPreferencesRepository.QUALITY_LOWEST
    ) {
      explicit
    } else {
      norm
    }
  }

  fun applyPrePrepareConstraints(
    builder: DefaultTrackSelector.Parameters.Builder,
    targetQualityId: String
  ) {
    val normalized = resolveEffectiveSessionQualityId(targetQualityId)
    builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
    builder.setExceedVideoConstraintsIfNecessary(true)
    when {
      normalized == TvPreferencesRepository.QUALITY_LOWEST -> {
        // Strict Data Saver ceiling BEFORE ExoPlayer.prepare(): forces lowest available track (<= 480p)
        // so NOT A SINGLE 720p/1080p segment is ever downloaded on startup!
        builder
          .setForceLowestBitrate(true)
          .setMaxVideoSize(854, 480)
          .setMinVideoSize(0, 0)
          .setMaxVideoBitrate(1_200_000)
      }
      normalized == TvPreferencesRepository.QUALITY_AUTO -> {
        builder
          .setForceLowestBitrate(false)
          .setMaxVideoBitrate(Int.MAX_VALUE)
        if (isConstrainedDevice && sessionExplicitQualityId == null && recoveryForcedHeight == null && !forceUnconstrainedSampleQueueRetry) {
          builder.setMaxVideoSize(1280, 720)
        } else {
          builder.clearVideoSizeConstraints()
        }
      }
      else -> {
        val targetHeight = normalized.toIntOrNull()
        if (targetHeight != null && targetHeight > 0) {
          builder
            .setForceLowestBitrate(false)
            .setAllowVideoMixedMimeTypeAdaptiveness(false)
            .setAllowVideoNonSeamlessAdaptiveness(false)
            .setMaxVideoSize(Int.MAX_VALUE, targetHeight + 45)
            .setMinVideoSize(0, 0)
            .setMaxVideoBitrate(Int.MAX_VALUE)
        } else {
          builder
            .setForceLowestBitrate(true)
            .setAllowVideoMixedMimeTypeAdaptiveness(false)
            .setAllowVideoNonSeamlessAdaptiveness(false)
            .setMaxVideoSize(854, 480)
            .setMinVideoSize(0, 0)
            .setMaxVideoBitrate(1_200_000)
        }
      }
    }
  }

  val trackSelector = remember {
    DefaultTrackSelector(context).apply {
      val initialBuilder = buildUponParameters()
      applyPrePrepareConstraints(initialBuilder, selectedQuality)
      setParameters(initialBuilder)
    }
  }

  val player = remember {
    val mediaSourceFactory = DefaultMediaSourceFactory(httpDataSourceFactory)
      .setLoadErrorHandlingPolicy(resilientLoadErrorPolicy)
    val renderersFactory = DefaultRenderersFactory(context)
      .setEnableDecoderFallback(true)
    ExoPlayer.Builder(context, renderersFactory)
      .setMediaSourceFactory(mediaSourceFactory)
      .setTrackSelector(trackSelector)
      .setLoadControl(balancedLowRamLoadControl)
      .build().apply {
        playWhenReady = true
        videoScalingMode = if (activeResizeMode == TvPreferencesRepository.RESIZE_MODE_FILL) {
          C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        } else {
          C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        }
      }
  }

  fun resizeModeShortLabel(mode: String): String = when (TvPreferencesRepository.normalizeVideoResizeMode(mode)) {
    TvPreferencesRepository.RESIZE_MODE_FIT -> "ملاءمة"
    TvPreferencesRepository.RESIZE_MODE_STRETCH -> "تمديد"
    TvPreferencesRepository.RESIZE_MODE_ZOOM -> "تكبير"
    else -> "ملء"
  }

  fun resizeModeHudLabel(mode: String): String = when (TvPreferencesRepository.normalizeVideoResizeMode(mode)) {
    TvPreferencesRepository.RESIZE_MODE_FIT -> "ملاءمة الأبعاد الأصلية (Fit)"
    TvPreferencesRepository.RESIZE_MODE_STRETCH -> "تمديد لملء الشاشة (Stretch)"
    TvPreferencesRepository.RESIZE_MODE_ZOOM -> "تكبير الصورة (Zoom)"
    else -> "ملء الإطار مع حفظ النسبة (Fill)"
  }

  /**
   * Forces ExoPlayer + PlayerView + AspectRatioFrameLayout + SurfaceView to actually re-measure
   * and re-layout inside Jetpack Compose AndroidView (fixes Compose AndroidViewHolder skipping
   * child requestLayout() when fillMaxSize() bounds don't change).
   */
  fun applyResizeModeToPlayerView(
    view: PlayerView?,
    mode: String,
    fullscreen: Boolean,
    logChange: Boolean = false
  ) {
    if (isPlayerReleased) return
    val normalized = TvPreferencesRepository.normalizeVideoResizeMode(mode)
    val targetVideoScalingMode = when (normalized) {
      TvPreferencesRepository.RESIZE_MODE_FILL,
      TvPreferencesRepository.RESIZE_MODE_ZOOM -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
      else -> C.VIDEO_SCALING_MODE_SCALE_TO_FIT
    }
    // On Android 7 (SDK 25) non-fullscreen, SurfaceView ignores parent clipChildren,
    // so keep SurfaceView inside PlayerView bounds while letting MediaCodec crop-to-fill;
    // in fullscreen or on Android 8+ (SDK 26+), use true AspectRatioFrameLayout.RESIZE_MODE_ZOOM.
    val targetPvResizeMode = when (normalized) {
      TvPreferencesRepository.RESIZE_MODE_STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
      TvPreferencesRepository.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
      TvPreferencesRepository.RESIZE_MODE_FILL -> {
        if (fullscreen || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH
        } else {
          AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
      }
      else -> {
        if (fullscreen || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
          AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
      }
    }

    try {
      if (player.videoScalingMode != targetVideoScalingMode) {
        player.videoScalingMode = targetVideoScalingMode
      }
    } catch (_: Throwable) {}

    if (view == null) return

    try {
      view.clipChildren = true
      view.clipToPadding = true
      if (view.resizeMode != targetPvResizeMode) {
        view.resizeMode = targetPvResizeMode
      }

      val contentFrame = view.findViewById<AspectRatioFrameLayout>(
        androidx.media3.ui.R.id.exo_content_frame
      )
      contentFrame?.setResizeMode(targetPvResizeMode)

      val surface = view.videoSurfaceView
      if (targetPvResizeMode == AspectRatioFrameLayout.RESIZE_MODE_FILL) {
        contentFrame?.setAspectRatio(0f)
        val lp = surface?.layoutParams
        if (lp == null || lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
          surface?.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
          )
        }
      } else {
        val vs = try { player.videoSize } catch (_: Throwable) { VideoSize.UNKNOWN }
        if (vs.width > 0 && vs.height > 0) {
          val dar = (vs.width.toFloat() * vs.pixelWidthHeightRatio) / vs.height.toFloat()
          if (dar > 0f && dar.isFinite()) {
            contentFrame?.setAspectRatio(dar)
          }
        }
      }

      val performRelayout = Runnable {
        try {
          contentFrame?.requestLayout()
          surface?.requestLayout()
          view.requestLayout()
          view.invalidate()
        } catch (_: Throwable) {}
      }

      performRelayout.run()
      view.post {
        performRelayout.run()
        if (logChange) {
          val cfW = contentFrame?.width ?: 0
          val cfH = contentFrame?.height ?: 0
          val sfW = surface?.width ?: 0
          val sfH = surface?.height ?: 0
          AppDiagnosticsLogger.log(
            "AspectRatio",
            "Applied resize=$normalized (pvMode=$targetPvResizeMode, scaling=$targetVideoScalingMode, fullscreen=$fullscreen) -> View=${view.width}x${view.height}, Frame=${cfW}x${cfH}, Surface=${sfW}x${sfH}"
          )
        }
      }
    } catch (_: Throwable) {}
  }

  fun selectResizeModeAndPersist(newMode: String, showHud: Boolean = true) {
    val normalized = TvPreferencesRepository.normalizeVideoResizeMode(newMode)
    activeResizeMode = normalized
    onSelectResizeMode(normalized)
    applyResizeModeToPlayerView(
      view = playerViewRef,
      mode = normalized,
      fullscreen = latestIsFullscreen,
      logChange = true
    )
    if (showHud) {
      resizeHudMessage = resizeModeHudLabel(normalized)
      resizeHudNonce += 1
    }
  }

  fun cycleResizeMode() {
    val nextMode = when (TvPreferencesRepository.normalizeVideoResizeMode(activeResizeMode)) {
      TvPreferencesRepository.RESIZE_MODE_FIT -> TvPreferencesRepository.RESIZE_MODE_STRETCH
      TvPreferencesRepository.RESIZE_MODE_STRETCH -> TvPreferencesRepository.RESIZE_MODE_FILL
      else -> TvPreferencesRepository.RESIZE_MODE_FIT
    }
    selectResizeModeAndPersist(nextMode, showHud = true)
  }

  LaunchedEffect(activeResizeMode, isFullscreen, playerViewRef) {
    applyResizeModeToPlayerView(
      view = playerViewRef,
      mode = activeResizeMode,
      fullscreen = isFullscreen,
      logChange = false
    )
  }

  fun persistPlaybackProgressNow(
    sendTraktPauseScrobble: Boolean = false,
    forceImmediate: Boolean = false
  ) {
    if (isPlayerReleased || showResumePrompt) return
    try {
      val pos = maxOf(lastKnownGoodPositionMs, player.currentPosition.coerceAtLeast(0L))
      val dur = player.duration.coerceAtLeast(0L)
      if (dur > 30_000L && pos >= (dur * 0.85).toLong() && !hasAutoMarkedWatched) {
        hasAutoMarkedWatched = true
        latestOnAutoMarkWatched()
        AppDiagnosticsLogger.log("AutoWatched", "تم تسجيل المشاهدة عند تخطي 85% قبل الحفظ ($title)")
      }
      if (pos > 15_000L || (dur > 0L && pos >= (dur * 0.85).toLong())) {
        val nowWall = System.currentTimeMillis()
        val elapsedOk = (nowWall - lastProgressSaveWallMs) >= 15_000L
        val deltaOk = lastProgressSavePosMs < 0L || abs(pos - lastProgressSavePosMs) > 10_000L
        if (forceImmediate || elapsedOk || deltaOk) {
          lastProgressSaveWallMs = nowWall
          lastProgressSavePosMs = pos
          latestOnSavePlaybackProgress(pos, dur)
        }
        val suppressScrobble = !latestIsCastPlaybackMode && com.example.cast.CastPlaybackBridge.isPhoneScrobbleSuppressedFlow.value
        if (!suppressScrobble &&
            sendTraktPauseScrobble &&
            !hasAutoMarkedWatched &&
            dur > 30_000L &&
            pos > 15_000L &&
            pos < (dur * 0.85).toLong()
        ) {
          val pct = ((pos.toDouble() / dur.toDouble()) * 100.0).toFloat().coerceIn(1f, 84f)
          latestOnScrobbleEvent("pause", pct)
        }
      }
    } catch (_: Throwable) {}
  }

  fun triggerResumeFromSavedPosition(isAuto: Boolean) {
    val targetMs = effectiveResumePositionMs
    val formattedTime = formatPlaybackTimestampMs(targetMs)
    showResumePrompt = false
    pendingResumeSeekMs = targetMs
    lastKnownGoodPositionMs = targetMs
    try {
      if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING) {
        player.seekTo(targetMs)
        if (player.playbackState == Player.STATE_READY) {
          pendingResumeSeekMs = 0L
        }
      }
      player.playWhenReady = !latestExternalPause
      if (!latestExternalPause) {
        player.play()
      }
    } catch (_: Throwable) {}
    AppDiagnosticsLogger.log(
      "Resume",
      if (isAuto) "Auto-resumed playback after ${RESUME_AUTO_COUNTDOWN_SECONDS}s countdown at $formattedTime ($contentKey)"
      else "User resumed playback at $formattedTime ($contentKey)"
    )
  }

  fun triggerStartOverFromBeginning() {
    showResumePrompt = false
    pendingResumeSeekMs = 0L
    lastKnownGoodPositionMs = 0L
    latestOnClearPlaybackProgress()
    try {
      player.seekTo(0L)
      player.playWhenReady = !latestExternalPause
      if (!latestExternalPause) {
        player.play()
      }
    } catch (_: Throwable) {}
    AppDiagnosticsLogger.log("Resume", "User chose Start Over ($contentKey)")
  }

  fun dismissResumePromptOnBack() {
    showResumePrompt = false
    pendingResumeSeekMs = 0L
    try {
      player.playWhenReady = !latestExternalPause
      if (!latestExternalPause) {
        player.play()
      }
    } catch (_: Throwable) {}
    AppDiagnosticsLogger.log("Resume", "User dismissed resume prompt with Back ($contentKey)")
  }

  // Auto-Resume 10-second countdown timer: starts when dialog appears and auto-cancels on user action, Back, or dispose
  LaunchedEffect(isResumeDialogVisible, contentKey, effectiveResumePositionMs, isPlayerReleased) {
    if (!isResumeDialogVisible || isPlayerReleased) return@LaunchedEffect
    resumeCountdownSeconds = RESUME_AUTO_COUNTDOWN_SECONDS
    try {
      player.playWhenReady = false
      if (player.isPlaying) {
        player.pause()
      }
    } catch (_: Throwable) {}
    delay(80L)
    requestFocusSafely(resumeButtonFocusRequester)
    var remaining = RESUME_AUTO_COUNTDOWN_SECONDS
    while (remaining > 0 && showResumePrompt && !isPlayerReleased) {
      delay(1000L)
      if (!showResumePrompt || isPlayerReleased) return@LaunchedEffect
      remaining -= 1
      resumeCountdownSeconds = remaining
    }
    if (remaining <= 0 && showResumePrompt && !isPlayerReleased) {
      triggerResumeFromSavedPosition(isAuto = true)
    }
  }

  // Auto-pause ExoPlayer when heavy modal dialogs (like Subtitles) open to prevent 1GB RAM/CPU freezes
  LaunchedEffect(externalPause, player) {
    if (isPlayerReleased) return@LaunchedEffect
    try {
      if (externalPause) {
        wasPlayingBeforeExternalPause = player.isPlaying || player.playWhenReady
        player.playWhenReady = false
        player.pause()
      } else if (wasPlayingBeforeExternalPause && !showResumePrompt) {
        wasPlayingBeforeExternalPause = false
        player.playWhenReady = true
        player.play()
      }
    } catch (_: Throwable) {}
  }

  // Poll playback position every 200ms for subtitle sync, 10s progress persistence, 90s Trakt sync checkpoint, 90% Trakt auto-watched, and near-end Auto-Next check
  LaunchedEffect(player, videoUrl, contentKey) {
    while (true) {
      try {
        if (!mediaItemPreparedForUrl || !hasReachedReadyForUrl) {
          // Never read stale player.currentPosition / player.duration from a previous episode
          // before the new episode's MediaItem has been prepared and reached STATE_READY.
          delay(200L)
          continue
        }
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.coerceAtLeast(0L)
        currentPlaybackPosMs = pos
        if (player.isPlaying && (pos - readyStartPosMsForUrl) >= 1_500L) {
          hasActivelyAdvancedForUrl = true
        }
        com.example.cast.CastPlaybackBridge.updateLocalPlayback(
          isPlaying = player.isPlaying,
          title = title,
          mediaUrl = videoUrl,
          positionMs = pos,
          durationMs = dur
        )
        if (pos > 1500L && !showResumePrompt) {
          lastKnownGoodPositionMs = pos
        }
        // Reset CastRetry & same-position 502 counters ONLY after genuine continuous playback >= 5000ms
        // past the last failing position while actively playing (NEVER on brief buffered STATE_READY).
        if (player.isPlaying && lastCdnErrorPosMs >= 0L && (pos - lastCdnErrorPosMs) >= 5_000L) {
          castSameTrackRetryCount = 0
          lastCdnErrorPosMs = -1L
          failedTrackHeightsAtSamePos.clear()
          pendingRetryBackoffMs = 0L
        }

        // Persist cross-source playback progress (throttled: once per 15s or >10s jump)
        val nowWall = System.currentTimeMillis()
        if (!showResumePrompt && player.isPlaying && pos > 15_000L &&
          ((nowWall - lastProgressSaveWallMs >= 15_000L) || lastProgressSavePosMs < 0L || abs(pos - lastProgressSavePosMs) > 10_000L)
        ) {
          lastProgressSaveWallMs = nowWall
          lastProgressSavePosMs = pos
          latestOnSavePlaybackProgress(pos, dur)
        }

        // Lightweight periodic Trakt cross-device checkpoint (every 90s when progress shifts >= 3%)
        val suppressScrobble = !latestIsCastPlaybackMode && com.example.cast.CastPlaybackBridge.isPhoneScrobbleSuppressedFlow.value
        if (!suppressScrobble && !showResumePrompt && !hasAutoMarkedWatched && player.isPlaying && dur > 60_000L && pos > 20_000L && pos < (dur * 0.85).toLong()) {
          val pct = ((pos.toDouble() / dur.toDouble()) * 100.0).toFloat().coerceIn(1f, 84f)
          if (nowWall - lastScrobbleCheckpointWallMs >= 90_000L && abs(pct - lastScrobbleCheckpointPct) >= 3f) {
            lastScrobbleCheckpointWallMs = nowWall
            lastScrobbleCheckpointPct = pct
            latestOnScrobbleEvent("pause", pct)
          }
        }

        // Instant Auto-Watched Tracker at >= 85% completion (end-credits safe, guarded against stale episode position)
        if (!hasAutoMarkedWatched &&
            !showResumePrompt &&
            hasReachedReadyForUrl &&
            hasActivelyAdvancedForUrl &&
            dur > 30_000L &&
            pos >= (dur * 0.85).toLong()
        ) {
          hasAutoMarkedWatched = true
          latestOnAutoMarkWatched()
          AppDiagnosticsLogger.log("AutoWatched", "تم تسجيل المشاهدة ومزامنة Trakt تلقائياً فور تخطي 85% ($title)")
        }

        if (!latestNextEpisodeTitle.isNullOrBlank() &&
            latestIsAutoPlayNextEnabled &&
            !userCancelledNextEpisode &&
            !showNextEpisodeCountdown &&
            !hasTriggeredAutoNext &&
            hasReachedReadyForUrl &&
            hasActivelyAdvancedForUrl &&
            dur > 30_000L &&
            pos > 5_000L
        ) {
          val remainingMs = dur - pos
          if (remainingMs in 0L..12_000L) {
            if (!hasAutoMarkedWatched) {
              hasAutoMarkedWatched = true
              latestOnAutoMarkWatched()
            }
            nextEpisodeCountdownSec = 5
            showNextEpisodeCountdown = true
            AppDiagnosticsLogger.log("AutoNext", "بدء العد التنازلي للحلقة التالية (${remainingMs}ms متبقية): $latestNextEpisodeTitle")
          }
        }
      } catch (_: Exception) {
      }
      delay(200L)
    }
  }

  // Run Auto-Play Next Episode countdown when banner is visible
  LaunchedEffect(showNextEpisodeCountdown, videoUrl, contentKey) {
    if (showNextEpisodeCountdown && !hasTriggeredAutoNext && !userCancelledNextEpisode) {
      var remaining = nextEpisodeCountdownSec.coerceIn(1, 5)
      while (remaining > 0 && showNextEpisodeCountdown && !userCancelledNextEpisode) {
        delay(1000L)
        remaining -= 1
        nextEpisodeCountdownSec = remaining
      }
      if (remaining <= 0 && showNextEpisodeCountdown && !userCancelledNextEpisode && !hasTriggeredAutoNext) {
        hasTriggeredAutoNext = true
        showNextEpisodeCountdown = false
        if (!hasAutoMarkedWatched) {
          hasAutoMarkedWatched = true
          latestOnAutoMarkWatched()
        }
        AppDiagnosticsLogger.log("AutoNext", "تشغيل الحلقة التالية تلقائياً الآن: ${latestNextEpisodeTitle ?: ""}")
        latestOnPlayNextEpisode()
      }
    }
  }

  var lastTrackOverrideSignature by remember(videoUrl) { mutableStateOf("") }
  var hasCompletedInitialQualityEffect by remember(videoUrl) { mutableStateOf(false) }

  fun applyQualityToTrackSelector(
    targetQualityId: String,
    tracksOverride: Tracks? = null
  ) {
    val forced = recoveryForcedHeight
    val rawNormalized = if (forced != null && forced > 0) {
      forced.toString()
    } else {
      TvPreferencesRepository.normalizeQualityId(targetQualityId)
    }
    val isExplicitSessionAction = (forced != null && forced > 0) ||
      (tracksOverride == null && hasCompletedInitialQualityEffect) ||
      (rawNormalized != TvPreferencesRepository.QUALITY_LOWEST && rawNormalized != TvPreferencesRepository.QUALITY_AUTO)
    if (isExplicitSessionAction) {
      if (sessionExplicitQualityId != rawNormalized) {
        hasReloadedForExplicitQuality = false
      }
      sessionExplicitQualityId = rawNormalized
    }
    val normalized = if (forced != null && forced > 0) {
      forced.toString()
    } else if (tracksOverride == null && hasCompletedInitialQualityEffect) {
      rawNormalized
    } else {
      resolveEffectiveSessionQualityId(rawNormalized)
    }

    val paramsBuilder = trackSelector.buildUponParameters()
    if (forceUnconstrainedSampleQueueRetry) {
      paramsBuilder
        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        .setForceLowestBitrate(false)
        .clearVideoSizeConstraints()
        .setMaxVideoBitrate(Int.MAX_VALUE)
      player.trackSelectionParameters = paramsBuilder.build()
      return
    }
    applyPrePrepareConstraints(paramsBuilder, normalized)

    // Pre-prepare call (before STATE_READY): apply TrackSelectionParameters constraints only
    // without forcing TrackSelectionOverride so audio/video sample queues bind cleanly.
    if (tracksOverride != null && tracksOverride.groups.isEmpty()) {
      player.trackSelectionParameters = paramsBuilder.build()
      return
    }

    var appliedExplicitOverride = false
    var chosenHeight = 0

    if (normalized == TvPreferencesRepository.QUALITY_LOWEST) {
      val currentTracks = tracksOverride ?: try { player.currentTracks } catch (_: Throwable) { Tracks.EMPTY }
      // Find the absolute lowest positive resolution available across all video track groups
      var minHeight = Int.MAX_VALUE
      for (group in currentTracks.groups) {
        if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
          for (i in 0 until group.length) {
            val h = group.getTrackFormat(i).height
            if (h in 100..2160 && h < minHeight) {
              minHeight = h
            }
          }
        }
      }
      if (minHeight != Int.MAX_VALUE) {
        chosenHeight = minHeight
        for (group in currentTracks.groups) {
          if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
            val matchingIndices = mutableListOf<Int>()
            for (i in 0 until group.length) {
              val h = group.getTrackFormat(i).height
              if (h in (minHeight - 20)..(minHeight + 20)) {
                matchingIndices.add(i)
              }
            }
            if (matchingIndices.isNotEmpty()) {
              paramsBuilder.setOverrideForType(
                TrackSelectionOverride(group.mediaTrackGroup, matchingIndices)
              )
              appliedExplicitOverride = true
              break
            }
          }
        }
        paramsBuilder
          .setForceLowestBitrate(true)
          .setAllowVideoMixedMimeTypeAdaptiveness(false)
          .setAllowVideoNonSeamlessAdaptiveness(false)
          .setMinVideoSize(0, (minHeight - 20).coerceAtLeast(0))
          .setMaxVideoSize(Int.MAX_VALUE, minHeight + 20)
        AppDiagnosticsLogger.updatePlayerStatus(selectedQuality = "${chosenHeight}p")
      }
      val finalParams = paramsBuilder.build()
      player.trackSelectionParameters = finalParams
      if (isExplicitSessionAction) {
        AppDiagnosticsLogger.log(
          "ExoPlayerQuality",
          "[ExoPlayerQuality] explicit switch to $normalized chosen=$chosenHeight"
        )
      } else {
        AppDiagnosticsLogger.log(
          "ExoPlayerQuality",
          "Applied Data Saver LOWEST quality (chosen=${if (chosenHeight > 0) "${chosenHeight}p" else "<=480p pre-cap"}, explicitOverride=$appliedExplicitOverride)"
        )
      }
    } else if (normalized != TvPreferencesRepository.QUALITY_AUTO) {
      val targetHeight = normalized.toIntOrNull()
      if (targetHeight != null && targetHeight > 0) {
        // 1) Widen first: setMaxVideoSize(Int.MAX_VALUE, targetHeight + 45), setMinVideoSize(0, 0), setForceLowestBitrate(false), then assign player.trackSelectionParameters = params
        val widenedParams = trackSelector.buildUponParameters()
          .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
          .setExceedVideoConstraintsIfNecessary(true)
          .setForceLowestBitrate(false)
          .setMaxVideoBitrate(Int.MAX_VALUE)
          .setMaxVideoSize(Int.MAX_VALUE, targetHeight + 45)
          .setMinVideoSize(0, 0)
          .build()
        player.trackSelectionParameters = widenedParams

        // 2) Re-read player.currentTracks and look for a video track within targetHeight +/- 45
        fun readEffectiveTracks(): Tracks {
          val live = try { player.currentTracks } catch (_: Throwable) { Tracks.EMPTY }
          return if (live.groups.isNotEmpty()) live else (tracksOverride ?: Tracks.EMPTY)
        }

        fun collectAvailableVideoHeights(t: Tracks): List<Int> {
          val list = mutableListOf<Int>()
          for (group in t.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
              for (i in 0 until group.length) {
                val h = group.getTrackFormat(i).height
                if (h in 100..4320) list.add(h)
              }
            }
          }
          return list
        }

        var refreshedTracks = readEffectiveTracks()
        var allHeights = collectAvailableVideoHeights(refreshedTracks)
        var matchedWithinWindow = allHeights
          .filter { it in (targetHeight - 45)..(targetHeight + 45) }
          .minByOrNull { abs(it - targetHeight) }

        // 3) If none matches and this selection has not reloaded yet (one boolean flag, never loop):
        // ONLY allow reload after a frame has already been rendered for the current URL.
        if (hasRenderedFirstFrameForCurrentUrl && matchedWithinWindow == null && !hasReloadedForExplicitQuality && (tracksOverride == null || refreshedTracks.groups.isNotEmpty())) {
          val currentItem = try { player.currentMediaItem } catch (_: Throwable) { null }
          if (currentItem != null) {
            hasReloadedForExplicitQuality = true
            val position = maxOf(
              lastKnownGoodPositionMs,
              try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
            )
            lastTrackOverrideSignature = ""
            cancelFirstFrameWatchdog(bumpGeneration = true)
            try {
              player.setMediaItem(currentItem, position)
              player.prepare()
              player.playWhenReady = !showResumePrompt && !latestExternalPause
              player.trackSelectionParameters = widenedParams
            } catch (_: Throwable) {}
            refreshedTracks = readEffectiveTracks()
            allHeights = collectAvailableVideoHeights(refreshedTracks)
            matchedWithinWindow = allHeights
              .filter { it in (targetHeight - 45)..(targetHeight + 45) }
              .minByOrNull { abs(it - targetHeight) }
          }
        }

        // If still none, TrackSelectionOverride the closest real track.
        if (allHeights.isNotEmpty()) {
          val bestMatchHeight = matchedWithinWindow
            ?: allHeights.minByOrNull { abs(it - targetHeight) }
            ?: targetHeight
          chosenHeight = bestMatchHeight
          for (group in refreshedTracks.groups) {
            if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
              val matchingIndices = mutableListOf<Int>()
              for (i in 0 until group.length) {
                val h = group.getTrackFormat(i).height
                if (h in (bestMatchHeight - 45)..(bestMatchHeight + 45)) {
                  matchingIndices.add(i)
                }
              }
              if (matchingIndices.isNotEmpty()) {
                paramsBuilder.setOverrideForType(
                  TrackSelectionOverride(group.mediaTrackGroup, matchingIndices)
                )
                appliedExplicitOverride = true
                break
              }
            }
          }
          paramsBuilder
            .setForceLowestBitrate(false)
            .setAllowVideoMixedMimeTypeAdaptiveness(false)
            .setAllowVideoNonSeamlessAdaptiveness(false)
            .setMinVideoSize(0, 0)
            .setMaxVideoSize(Int.MAX_VALUE, maxOf(targetHeight, bestMatchHeight) + 45)
            .setMaxVideoBitrate(Int.MAX_VALUE)
          player.trackSelectionParameters = paramsBuilder.build()
        } else {
          chosenHeight = targetHeight
        }

        val realChosenHeight = if (chosenHeight > 0) chosenHeight else targetHeight
        AppDiagnosticsLogger.updatePlayerStatus(selectedQuality = "${realChosenHeight}p")
        AppDiagnosticsLogger.log(
          "ExoPlayerQuality",
          "[ExoPlayerQuality] explicit switch to $normalized chosen=$realChosenHeight"
        )
      }
    } else {
      paramsBuilder
        .setForceLowestBitrate(false)
        .setAllowVideoMixedMimeTypeAdaptiveness(true)
        .setAllowVideoNonSeamlessAdaptiveness(true)
        .clearVideoSizeConstraints()
        .setMaxVideoBitrate(Int.MAX_VALUE)
      player.trackSelectionParameters = paramsBuilder.build()
      val currentVideoH = try { player.videoSize.height } catch (_: Throwable) { 0 }
      if (currentVideoH > 0) {
        chosenHeight = currentVideoH
        AppDiagnosticsLogger.updatePlayerStatus(selectedQuality = "${currentVideoH}p")
      }
      if (isExplicitSessionAction) {
        AppDiagnosticsLogger.log(
          "ExoPlayerQuality",
          "[ExoPlayerQuality] explicit switch to $normalized chosen=$chosenHeight"
        )
      } else {
        AppDiagnosticsLogger.log("ExoPlayerQuality", "Applied Auto quality selection")
      }
    }
  }

  // Dynamically apply the user's selected quality whenever selectedQuality changes
  LaunchedEffect(selectedQuality, videoUrl) {
    val effectiveNormalized = resolveEffectiveSessionQualityId(selectedQuality)
    lastTrackOverrideSignature = ""
    applyQualityToTrackSelector(effectiveNormalized)
    hasCompletedInitialQualityEffect = true
  }

  // Listen to tracks, actual resolution, and playback errors — registered ONCE per ExoPlayer instance
  DisposableEffect(player) {
    var lastReadySideEffectUrl = ""
    val listener = object : Player.Listener {
      override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val nextUri = mediaItem?.localConfiguration?.uri?.toString().orEmpty()
        if (nextUri.isNotBlank() && nextUri != lastReadySideEffectUrl) {
          lastReadySideEffectUrl = ""
        }
      }

      override fun onTracksChanged(tracks: Tracks) {
        val curUrl = latestVideoUrl
        val supportedHeights = mutableSetOf<Int>()
        val selectedSupportedHeights = mutableSetOf<Int>()
        val allHeights = mutableSetOf<Int>()
        for (group in tracks.groups) {
          if (group.type == C.TRACK_TYPE_VIDEO) {
            for (i in 0 until group.length) {
              val fmt = group.getTrackFormat(i)
              if (fmt.height in 140..2160) {
                allHeights.add(fmt.height)
                if (group.isTrackSupported(i)) {
                  supportedHeights.add(fmt.height)
                  if (group.isTrackSelected(i)) {
                    selectedSupportedHeights.add(fmt.height)
                  }
                }
              }
            }
          }
        }
        val effectiveHeights = if (supportedHeights.isNotEmpty()) supportedHeights else allHeights
        if (effectiveHeights.isNotEmpty()) {
          val sorted = effectiveHeights.sortedDescending()
          detectedTrackHeights = sorted
          val isConfirmedChildSingleVariant = isSingleVariantChildPlaylistUrl(curUrl) && sorted.size == 1
          confirmedSingleVariantTrackHeight = if (isConfirmedChildSingleVariant) sorted.first() else 0

          if (pendingAltTrackTargetHeight > 0 && !pendingAltTrackConfirmed) {
            val targetH = pendingAltTrackTargetHeight
            val sourceH = pendingAltTrackSourceHeight
            val confirmedMatch = selectedSupportedHeights.firstOrNull { h ->
              h in (targetH - 45)..(targetH + 45) && (sourceH <= 0 || abs(h - sourceH) > 45)
            }
            if (confirmedMatch != null) {
              pendingAltTrackConfirmed = true
              AppDiagnosticsLogger.log(
                "ExoPlayerRecovery",
                "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=alt_track_confirmed_tracks server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${pendingAltTrackFailurePosMs}ms track=${confirmedMatch}p"
              )
            } else {
              val targetSupportedInTracks = supportedHeights.any { h ->
                h in (targetH - 45)..(targetH + 45) && (sourceH <= 0 || abs(h - sourceH) > 45)
              }
              val stuckOnFailingTrack = selectedSupportedHeights.isNotEmpty() &&
                selectedSupportedHeights.all { h -> sourceH > 0 && abs(h - sourceH) <= 45 } &&
                (!targetSupportedInTracks || playerPlaybackState == Player.STATE_READY)
              if (!targetSupportedInTracks || stuckOnFailingTrack) {
                val errCode = pendingAltTrackHttpCode
                val failPos = pendingAltTrackFailurePosMs
                val expKey = pendingAltTrackAttemptKey
                pendingAltTrackTargetHeight = 0
                AppDiagnosticsLogger.log(
                  "ExoPlayerRecovery",
                  "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=alt_track_unconfirmed server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failPos}ms requested=${targetH}p supported=${supportedHeights.sorted().joinToString(",")}",
                  isError = true
                )
                escalateRecoveryOnce(
                  httpStatusCode = errCode,
                  reason = "alt_track_unconfirmed",
                  failurePosMs = failPos,
                  expectedAttemptKey = expKey,
                  expectedAttemptId = latestRecoveryAttemptId
                )
                return
              }
            }
          }

          val lowestHeight = sorted.last()
          val options = mutableListOf(
            VideoQualityOption(
              id = TvPreferencesRepository.QUALITY_LOWEST,
              label = "توفير ${lowestHeight}p",
              height = 0,
              isAuto = false
            ),
            VideoQualityOption(
              id = TvPreferencesRepository.QUALITY_AUTO,
              label = "تلقائي ${sorted.first()}p",
              height = 0,
              isAuto = true
            )
          )
          for (h in sorted) {
            val badge = when {
              h >= 1000 -> "${h}p FHD"
              h >= 680 -> "${h}p HD"
              h >= 440 -> "${h}p SD"
              else -> "${h}p توفير"
            }
            options.add(VideoQualityOption(id = h.toString(), label = badge, height = h))
          }
          AppDiagnosticsLogger.log(
            "ExoPlayerTracks",
            "Detected real video tracks: ${sorted.joinToString { "${it}p" }}"
          )
          latestOnQualitiesDetected(options)
          com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(
            detectedQualities = sorted.map { "${it}p" }
          )
          val normalizedPref = resolveEffectiveSessionQualityId(latestSelectedQuality)
          val sig = "$normalizedPref|${sorted.joinToString(",")}"
          if (normalizedPref != TvPreferencesRepository.QUALITY_AUTO && lastTrackOverrideSignature != sig) {
            lastTrackOverrideSignature = sig
            applyQualityToTrackSelector(normalizedPref, tracks)
            val requested = normalizedPref.toIntOrNull()
            if (recoveryForcedHeight == null && requested != null && sorted.none { it in (requested - 45)..(requested + 45) }) {
              val actual = sorted.minByOrNull { abs(it - requested) } ?: requested
              latestOnQualityUnavailable(requested, actual)
              AppDiagnosticsLogger.log(
                "ExoPlayerQuality",
                "[QUALITY_UNAVAILABLE] requested=${requested}p actual=${actual}p available=${sorted.joinToString(",")}"
              )
            }
          }
        }

        // Extract embedded audio & text tracks for Unified Gear Menu
        val audioOpts = mutableListOf<PlayerGearTrackOption>()
        val subOpts = mutableListOf<PlayerGearTrackOption>()
        tracks.groups.forEachIndexed { gIdx, group ->
          if (group.type == C.TRACK_TYPE_AUDIO) {
            for (i in 0 until group.length) {
              if (!group.isTrackSupported(i)) continue
              val fmt = group.getTrackFormat(i)
              val lang = fmt.language?.trim().orEmpty()
              val lbl = fmt.label?.trim().orEmpty()
              val display = listOf(lbl, lang).filter { it.isNotBlank() }.distinct().joinToString(" • ")
                .ifBlank { "مسار صوتي ${audioOpts.size + 1}" }
              audioOpts.add(
                PlayerGearTrackOption(
                  id = "aud_${gIdx}_$i",
                  groupIndex = gIdx,
                  trackIndex = i,
                  label = display,
                  isSelected = group.isTrackSelected(i)
                )
              )
            }
          } else if (group.type == C.TRACK_TYPE_TEXT) {
            for (i in 0 until group.length) {
              if (!group.isTrackSupported(i)) continue
              val fmt = group.getTrackFormat(i)
              val lang = fmt.language?.trim().orEmpty()
              val lbl = fmt.label?.trim().orEmpty()
              val display = listOf(lbl, lang).filter { it.isNotBlank() }.distinct().joinToString(" • ")
                .ifBlank { "ترجمة ${subOpts.size + 1}" }
              subOpts.add(
                PlayerGearTrackOption(
                  id = "sub_${gIdx}_$i",
                  groupIndex = gIdx,
                  trackIndex = i,
                  label = display,
                  isSelected = group.isTrackSelected(i)
                )
              )
            }
          }
        }
        embeddedAudioTracks = audioOpts
        embeddedSubtitleTracks = subOpts
        try {
          isPlaybackSpeedSupported = !player.isCurrentMediaItemLive
        } catch (_: Throwable) {}
      }

      override fun onVideoSizeChanged(videoSize: VideoSize) {
        val curUrl = latestVideoUrl
        if (videoSize.width > 0 && videoSize.height > 0) {
          currentActiveVideoHeight = videoSize.height
          actualVideoResolution = "${videoSize.height}p"
          if (pendingAltTrackTargetHeight > 0 && !pendingAltTrackConfirmed) {
            val targetH = pendingAltTrackTargetHeight
            val sourceH = pendingAltTrackSourceHeight
            if (videoSize.height in (targetH - 45)..(targetH + 45) && (sourceH <= 0 || abs(videoSize.height - sourceH) > 45)) {
              pendingAltTrackConfirmed = true
              AppDiagnosticsLogger.log(
                "ExoPlayerRecovery",
                "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=alt_track_confirmed_size server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${pendingAltTrackFailurePosMs}ms track=${videoSize.height}p"
              )
            } else if (sourceH > 0 && abs(videoSize.height - sourceH) <= 45) {
              val errCode = pendingAltTrackHttpCode
              val failPos = pendingAltTrackFailurePosMs
              val expKey = pendingAltTrackAttemptKey
              pendingAltTrackTargetHeight = 0
              AppDiagnosticsLogger.log(
                "ExoPlayerRecovery",
                "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=alt_track_unconfirmed server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failPos}ms requested=${targetH}p actual=${videoSize.height}p",
                isError = true
              )
              escalateRecoveryOnce(
                httpStatusCode = errCode,
                reason = "alt_track_unconfirmed",
                failurePosMs = failPos,
                expectedAttemptKey = expKey,
                expectedAttemptId = latestRecoveryAttemptId
              )
            }
          }
          val formattedRes = "${videoSize.width}x${videoSize.height} (${videoSize.height}p)"
          AppDiagnosticsLogger.updatePlayerStatus(
            selectedQuality = "${videoSize.height}p",
            actualResolution = formattedRes
          )
          AppDiagnosticsLogger.log(
            "ExoPlayerVideo",
            "Playing resolution: ${videoSize.width}x${videoSize.height}"
          )
          // Automatically re-apply edge-to-edge resize mode right after video dimensions arrive
          playerViewRef?.post {
            applyResizeModeToPlayerView(
              view = playerViewRef,
              mode = latestActiveResizeMode,
              fullscreen = latestIsFullscreen,
              logChange = true
            )
          }
        }
      }

      override fun onRenderedFirstFrame() {
        cancelFirstFrameWatchdog(bumpGeneration = false)
        hasRenderedFirstFrameForCurrentUrl = true
        isInSampleQueueRetryTransition = false
        showStallRetryUi = false
        if (!firstFrameLoggedForCurrentUrl && prepareStartElapsedMs > 0L) {
          firstFrameLoggedForCurrentUrl = true
          val elapsedMs = (android.os.SystemClock.elapsedRealtime() - prepareStartElapsedMs).coerceAtLeast(0L)
          val serverLabel = latestActiveServerName.ifBlank { "unknown" }
          val hostLabel = extractHostForRecoveryLog(latestVideoUrl)
          AppDiagnosticsLogger.log(
            "ExoPlayerLatency",
            "FIRST_FRAME_MS=$elapsedMs server=$serverLabel host=$hostLabel"
          )
          AppDiagnosticsLogger.recordBreadcrumb(
            context,
            "FIRST_FRAME_MS",
            "$elapsedMs server=$serverLabel host=$hostLabel"
          )
        }
      }

      override fun onPlaybackStateChanged(playbackState: Int) {
        val curUrl = latestVideoUrl
        val curTitle = latestTitle
        val curContentKey = latestContentKey
        val curSavedResumeMs = latestSavedResumePositionMs
        val curSavedResumePct = latestSavedResumePercent
        val curResumeFromTrakt = latestResumeFromTraktSync
        if (playerPlaybackState != playbackState) {
          playerPlaybackState = playbackState
        }
        if (playbackState == Player.STATE_READY) {
          cancelFirstFrameWatchdog(bumpGeneration = false)
          showStallRetryUi = false
          hasReachedReadyOnce = true
          hasReachedReadyForUrl = true
          if (readyStartPosMsForUrl <= 0L) {
            readyStartPosMsForUrl = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
          }
          // Do NOT reset castSameTrackRetryCount here! Buffered frames can briefly trigger STATE_READY
          // during an HTTP 502 stall and cause an infinite same_track attempt=1/3 loop.
          val playingNow = try { player.isPlaying } catch (_: Throwable) { false }
          if (isPlayerActivelyPlaying != playingNow) isPlayerActivelyPlaying = playingNow
          if (isPlayerPaused != !playingNow) isPlayerPaused = !playingNow

          // Deduplicate heavy STATE_READY side-effects per mediaUrl to prevent oscillation storms on TV boxes
          val isFirstReadyForUrl = curUrl.isNotBlank() && lastReadySideEffectUrl != curUrl
          if (isFirstReadyForUrl) {
            lastReadySideEffectUrl = curUrl
            AppDiagnosticsLogger.clearPlayerError()
            controllerAutoHideResetNonce += 1
            AppDiagnosticsLogger.activePlayerMode = "Native ExoPlayer (يعمل بنجاح ✅)"
            AppDiagnosticsLogger.log("ExoPlayer", "Playback STATE_READY for $curUrl")
            AppDiagnosticsLogger.recordBreadcrumb(context, "EXOPLAYER_READY", curTitle.ifBlank { curUrl })
            playerViewRef?.post {
              applyResizeModeToPlayerView(
                view = playerViewRef,
                mode = latestActiveResizeMode,
                fullscreen = latestIsFullscreen,
                logChange = false
              )
            }
          }
          // Ignore saved resume positions that are >= 85% of the episode's real duration
          if (effectiveResumePositionMs > 15_000L && activeRecoverySeekMs <= 0L) {
            val durNow = try { player.duration.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
            if (durNow > 30_000L && effectiveResumePositionMs >= (durNow * 0.85).toLong()) {
              AppDiagnosticsLogger.log(
                "Resume",
                "Ignoring stale saved resume ${effectiveResumePositionMs}ms (>=85% of dur=${durNow}ms) for $curContentKey"
              )
              effectiveResumePositionMs = 0L
              pendingResumeSeekMs = 0L
              showResumePrompt = false
            }
          }
          // Resolve exact millisecond position when resuming from Trakt cross-device percentage
          if (activeRecoverySeekMs <= 0L &&
              !hasHandledPercentResume &&
              curContentKey.isNotBlank() &&
              curSavedResumePct in 1.0f..94.9f
          ) {
            val dur = try { player.duration.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
            if (dur > 30_000L) {
              val exactFromPctMs = (dur * (curSavedResumePct / 100.0)).toLong()
              if (exactFromPctMs > 15_000L && exactFromPctMs < (dur * 0.95).toLong()) {
                hasHandledPercentResume = true
                if (curResumeFromTrakt || effectiveResumePositionMs <= 15_000L) {
                  effectiveResumePositionMs = exactFromPctMs
                  if (!showResumePrompt && lastKnownGoodPositionMs < 15_000L && pendingResumeSeekMs <= 0L) {
                    try {
                      player.playWhenReady = false
                      player.pause()
                    } catch (_: Throwable) {}
                    showResumePrompt = true
                  }
                }
              }
            }
          }
          if (activeRecoverySeekMs > 0L && !hasAppliedRecoverySeek) {
            val targetRecoveryMs = activeRecoverySeekMs
            hasAppliedRecoverySeek = true
            pendingResumeSeekMs = 0L
            showResumePrompt = false
            val currentPosNow = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
            if (abs(currentPosNow - targetRecoveryMs) > 2_500L) {
              try {
                player.seekTo(targetRecoveryMs)
              } catch (_: Throwable) {}
            }
            lastKnownGoodPositionMs = targetRecoveryMs
            player.playWhenReady = !latestExternalPause
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=state_ready_resume server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${targetRecoveryMs}ms (playerPos=${currentPosNow}ms, savedResume=${curSavedResumeMs}ms ignored)"
            )
          } else if (pendingResumeSeekMs > 0L) {
            val targetMs = pendingResumeSeekMs
            pendingResumeSeekMs = 0L
            try {
              player.seekTo(targetMs)
              lastKnownGoodPositionMs = targetMs
              player.playWhenReady = !latestExternalPause
              AppDiagnosticsLogger.log("Resume", "Seeked to saved resume position ${targetMs}ms on STATE_READY")
            } catch (_: Throwable) {}
          }
        } else if (playbackState == Player.STATE_ENDED) {
          if (!mediaItemPreparedForUrl || !hasReachedReadyForUrl || !hasActivelyAdvancedForUrl) {
            // Ignore stale STATE_ENDED emitted during episode transition before the new episode played
            return
          }
          // Mark episode/movie as completed (clears saved resume position & triggers Trakt scrobble stop)
          try {
            val dur = player.duration.coerceAtLeast(1L)
            latestOnSavePlaybackProgress(dur, dur)
          } catch (_: Throwable) {}
          if (!hasAutoMarkedWatched) {
            hasAutoMarkedWatched = true
            latestOnAutoMarkWatched()
          }
          if (!latestNextEpisodeTitle.isNullOrBlank() &&
              latestIsAutoPlayNextEnabled &&
              !userCancelledNextEpisode &&
              !hasTriggeredAutoNext
          ) {
            if (!showNextEpisodeCountdown) {
              nextEpisodeCountdownSec = 5
              showNextEpisodeCountdown = true
              AppDiagnosticsLogger.log("AutoNext", "انتهت الحلقة (STATE_ENDED) - الانتقال التلقائي إلى: $latestNextEpisodeTitle")
            }
          } else {
            AppDiagnosticsLogger.log(
              "AutoNext",
              "STATE_ENDED without auto-next (next=${latestNextEpisodeTitle ?: "none"}, enabled=$latestIsAutoPlayNextEnabled, cancelled=$userCancelledNextEpisode)"
            )
          }
        }
      }

      override fun onAudioSessionIdChanged(audioSessionId: Int) {
        if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId > 0) {
          try {
            val pct = CleanAudioBoostMath.clampBoostPercent(currentAudioBoostPercent)
            player.volume = CleanAudioBoostMath.computePlayerLinearVolume(pct)
            audioBoostController.apply(audioSessionId, pct)
            activeAudioDspLabel = audioBoostController.activeEngineLabel
          } catch (_: Throwable) {}
        }
      }

      override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
      ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK && !showResumePrompt && hasReachedReadyForUrl) {
          persistPlaybackProgressNow(sendTraktPauseScrobble = false)
        }
      }

      override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
          userPausedDuringRecovery = true
        } else if (playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
          userPausedDuringRecovery = false
        }
      }

      override fun onIsPlayingChanged(isPlaying: Boolean) {
        isPlayerActivelyPlaying = isPlaying
        isPlayerPaused = !isPlaying && player.playbackState == Player.STATE_READY
        if (isPlaying) {
          controllerAutoHideResetNonce += 1
        }
        val suppressScrobble = !latestIsCastPlaybackMode && com.example.cast.CastPlaybackBridge.isPhoneScrobbleSuppressedFlow.value
        if (!showResumePrompt && player.playbackState == Player.STATE_READY) {
          val dur = try { player.duration.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
          val pos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
          val pct = if (dur > 0L) ((pos.toDouble() / dur.toDouble()) * 100.0).toFloat().coerceIn(1f, 99f) else 1f
          val nowMs = System.currentTimeMillis()
          if (isPlaying) {
            // Strict dedupe: fire POST /scrobble/start once per session (or after explicit pause + 15s cooldown)
            // so toggling fullscreen/focus never bursts duplicate start calls.
            val canSendStart = !hasSentScrobbleStartForSession ||
              (lastScrobbleActionState == "pause" && (nowMs - lastScrobbleSentAtMsState) >= 15_000L)
            if (!suppressScrobble && canSendStart) {
              hasSentScrobbleStartForSession = true
              lastScrobbleActionState = "start"
              lastScrobbleSentAtMsState = nowMs
              latestOnScrobbleEvent("start", pct)
            }
          } else if (!player.playWhenReady) {
            persistPlaybackProgressNow(sendTraktPauseScrobble = false, forceImmediate = true)
            if (!suppressScrobble && !hasAutoMarkedWatched && pct < 85f && (lastScrobbleActionState != "pause" || (nowMs - lastScrobbleSentAtMsState) >= 5_000L)) {
              lastScrobbleActionState = "pause"
              lastScrobbleSentAtMsState = nowMs
              latestOnScrobbleEvent("pause", pct)
            }
          }
        } else if (!isPlaying && !showResumePrompt && !player.playWhenReady) {
          persistPlaybackProgressNow(sendTraktPauseScrobble = false, forceImmediate = false)
        }
      }

      override fun onPlayerError(error: PlaybackException) {
        val curUrl = latestVideoUrl
        val cause = error.cause
        val causeMsg = (cause?.message ?: error.message ?: "").lowercase()
        val isIoUnspecified = error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        val isUnexpectedEof = causeMsg.contains("unexpected end of stream") ||
            causeMsg.contains("eof") ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT

        val invalidHttpEx = findThrowableCause<HttpDataSource.InvalidResponseCodeException>(error)
        val parsedHttpCode = Regex("""response code:\s*(\d{3})""", RegexOption.IGNORE_CASE)
          .find(causeMsg)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val httpStatusCode = invalidHttpEx?.responseCode ?: parsedHttpCode
        val httpCode = if (httpStatusCode > 0) {
          "HTTP $httpStatusCode"
        } else {
          error.errorCodeName
        }

        val currentPosSnapshot = try {
          player.currentPosition.coerceAtLeast(0L)
        } catch (_: Exception) { 0L }
        val failurePosMs = maxOf(currentPosSnapshot, lastKnownGoodPositionMs, currentPlaybackPosMs)
        if (failurePosMs > 1500L) {
          lastKnownGoodPositionMs = failurePosMs
        }

        val isHttp429 = httpStatusCode == 429 || causeMsg.contains("response code: 429") || causeMsg.contains("429 too many")
        val isCdnHttpError = httpStatusCode in setOf(403, 404, 410, 502, 503, 504)
        val isTransientCastMidStreamError = latestIsCastPlaybackMode &&
          (hasReachedReadyOnce || failurePosMs > 0L) &&
          (httpStatusCode in setOf(502, 503, 504) || error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT || isIoUnspecified)

        val errorHost = extractHostForRecoveryLog(curUrl)
        AppDiagnosticsLogger.log(
          "PLAYER_ERROR",
          "[PLAYER_ERROR] errorCode=${error.errorCodeName} message=${error.message ?: "none"} causeClass=${cause?.javaClass?.name ?: "none"} causeMessage=${cause?.message ?: "none"} host=$errorHost",
          isError = true
        )
        AppDiagnosticsLogger.log(
          "ExoPlayerError",
          "Attempt $retryAttempt failed ($httpCode, eof=$isUnexpectedEof, ioUnspecified=$isIoUnspecified, pos=${failurePosMs}ms, cast=$latestIsCastPlaybackMode): ${cause?.message ?: error.message} | URL=$curUrl",
          isError = true
        )
        AppDiagnosticsLogger.recordBreadcrumb(context, "EXOPLAYER_ERR", "$httpCode attempt=$retryAttempt")

        // Handle near-end EOF in the last 10 seconds as episode completion for Auto-Next
        val durNowForEof = try { player.duration.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
        if (isUnexpectedEof &&
          hasReachedReadyForUrl &&
          hasActivelyAdvancedForUrl &&
          durNowForEof > 30_000L &&
          failurePosMs > 5_000L &&
          (durNowForEof - failurePosMs) <= 10_000L &&
          !latestNextEpisodeTitle.isNullOrBlank() &&
          latestIsAutoPlayNextEnabled &&
          !userCancelledNextEpisode &&
          !hasTriggeredAutoNext
        ) {
          if (!hasAutoMarkedWatched) {
            hasAutoMarkedWatched = true
            latestOnAutoMarkWatched()
          }
          if (!showNextEpisodeCountdown) {
            nextEpisodeCountdownSec = 5
            showNextEpisodeCountdown = true
          }
          AppDiagnosticsLogger.log("AutoNext", "EOF in last 10s (pos=${failurePosMs}ms / dur=${durNowForEof}ms) -> triggering next episode: $latestNextEpisodeTitle")
          return
        }

        // Explicitly handle HLS SampleQueueMappingException (e.g. VidTube/VideoTube mismatched CODECS headers)
        if (ExoPlayerStabilityHelper.isSampleQueueMappingError(error)) {
          val errHost = ExoPlayerStabilityHelper.extractNormalizedHost(curUrl)
          if (errHost.isNotBlank() && sampleQueueRetriedHosts.add(errHost)) {
            isInSampleQueueRetryTransition = true
            cancelFirstFrameWatchdog(bumpGeneration = true)
            useChunklessHlsPreparation = false
            forceUnconstrainedSampleQueueRetry = true
            activeRecoverySeekMs = failurePosMs
            hasAppliedRecoverySeek = false
            pendingResumeSeekMs = 0L
            showResumePrompt = false
            lastKnownGoodPositionMs = failurePosMs
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=sample_queue_mapping_retry host=$errHost pos=${failurePosMs}ms"
            )
            retryAttempt += 1
            return
          } else {
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=sample_queue_mapping_host_skip host=$errHost pos=${failurePosMs}ms",
              isError = true
            )
            escalateRecoveryOnce(
              httpStatusCode = 0,
              reason = "sample_queue_mapping_host_skip",
              failurePosMs = failurePosMs
            )
            return
          }
        }

        // Retry once through LocalHlsProxy on 403 or HTTP error on the first segment
        val isFirstSegmentFailure = !hasReachedReadyForUrl || failurePosMs <= 5_000L
        if (!useLocalProxyForCurrentUrl &&
          !com.example.data.LocalHlsProxy.isProxyUrl(curUrl) &&
          (httpStatusCode == 403 || (isFirstSegmentFailure && error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        ) {
          useLocalProxyForCurrentUrl = true
          activeRecoverySeekMs = failurePosMs
          hasAppliedRecoverySeek = false
          AppDiagnosticsLogger.log(
            "PROXY",
            "[PROXY] retrying through LocalHlsProxy reason=${if (httpStatusCode == 403) "http_403" else "first_segment_error"} pos=${failurePosMs}ms"
          )
          retryAttempt += 1
          return
        }

        // Smart mid-stream retry on Cast: cap at 2 quick retries max (1.2s, 2.5s) when stuck at the same
        // position (|currentPos - lastErrorPos| < 3000ms), then immediately escalate to TV-side re-extraction
        // and alternativeServers failover.
        val isSameStuckPos = lastCdnErrorPosMs < 0L || abs(failurePosMs - lastCdnErrorPosMs) < 3_000L
        if (isTransientCastMidStreamError && isSameStuckPos && castSameTrackRetryCount < 2) {
          val backoffSchedule = longArrayOf(1200L, 2500L)
          val backoffMs = backoffSchedule[castSameTrackRetryCount.coerceIn(0, backoffSchedule.lastIndex)]
          castSameTrackRetryCount += 1
          lastCdnErrorPosMs = failurePosMs
          pendingRetryBackoffMs = backoffMs
          activeRecoverySeekMs = failurePosMs
          hasAppliedRecoverySeek = false
          lastKnownGoodPositionMs = failurePosMs
          AppDiagnosticsLogger.log(
            "CastRecovery",
            "[CastRetry] same_track attempt=$castSameTrackRetryCount/2 backoff=${backoffMs}ms http=$httpCode pos=${failurePosMs}ms host=${extractHostForRecoveryLog(curUrl)}"
          )
          retryAttempt += 1
          return
        }

        val isSurfaceOrDecoderFailure =
          error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT ||
          error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
          error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        // LoadErrorHandlingPolicy already performed 0 retries for 403/404/410 and 1 retry for 502/503/504;
        // escalate immediately to recovery/failover on HTTP errors so we never double-loop on attempt=1.
        val maxRetries = when {
          isHttp429 && failurePosMs == 0L -> 0
          isCdnHttpError -> 0
          isIoUnspecified && latestRecoveryAttemptId > 0L -> 0
          isIoUnspecified -> 1 // 1 clean retry with evicted pool & fresh headers -> escalate to re-resolve/next server
          latestRecoveryAttemptId > 0L -> 0 // bounded recovery load: escalate instead of stalling on retries
          isUnexpectedEof -> 2
          isSurfaceOrDecoderFailure -> 3
          else -> 1
        }
        if (retryAttempt < maxRetries) {
          if (isIoUnspecified) {
            pendingRetryBackoffMs = 1_000L
          }
          if (isSurfaceOrDecoderFailure) {
            try {
              player.stop()
              playerViewRef?.let { pv ->
                pv.player = null
                pv.player = player
              }
            } catch (_: Throwable) {}
          }
          retryAttempt += 1
        } else if (isCdnHttpError) {
          // Tier 1 recovery: choose alternate rendition ONLY from supported video tracks in player.currentTracks
          val liveSupportedHeights = mutableSetOf<Int>()
          var liveSelectedHeight = 0
          try {
            for (group in player.currentTracks.groups) {
              if (group.type == C.TRACK_TYPE_VIDEO) {
                for (i in 0 until group.length) {
                  if (group.isTrackSupported(i)) {
                    val h = group.getTrackFormat(i).height
                    if (h in 140..2160) {
                      liveSupportedHeights.add(h)
                      if (group.isTrackSelected(i)) {
                        liveSelectedHeight = h
                      }
                    }
                  }
                }
              }
            }
          } catch (_: Throwable) {}
          val failingHeight = liveSelectedHeight.takeIf { it > 0 }
            ?: currentActiveVideoHeight.takeIf { it > 0 }
            ?: pendingAltTrackTargetHeight.takeIf { it > 0 }
            ?: recoveryForcedHeight?.takeIf { it > 0 }
            ?: liveSupportedHeights.firstOrNull()
            ?: 0
          if (failingHeight > 0) {
            failedTrackHeights.add(failingHeight)
          }
          if (pendingAltTrackTargetHeight > 0) {
            failedTrackHeights.add(pendingAltTrackTargetHeight)
          }
          recoveryForcedHeight?.takeIf { it > 0 }?.let { failedTrackHeights.add(it) }

          // Fast failover away from broken CDN hosts (both Normal & Cast):
          // Track distinct tracks failing with 502/503/504 at the SAME playback position.
          // Once 2 distinct tracks fail at the same position, stop wasting 15s cycling all 4 qualities
          // down to 228p — escalate immediately to re-resolve / next scraped server!
          if (httpStatusCode in setOf(502, 503, 504)) {
            if (lastCdnErrorPosMs < 0L || abs(failurePosMs - lastCdnErrorPosMs) >= 3_000L) {
              failedTrackHeightsAtSamePos.clear()
              lastCdnErrorPosMs = failurePosMs
            }
            if (failingHeight > 0) {
              failedTrackHeightsAtSamePos.add(failingHeight)
            } else {
              failedTrackHeightsAtSamePos.add(-1)
            }
            if (failedTrackHeightsAtSamePos.size >= 2) {
              pendingAltTrackTargetHeight = 0
              recoveryForcedHeight = null
              AppDiagnosticsLogger.log(
                "ExoPlayerRecovery",
                "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=http_${httpStatusCode}_fast_failover_same_pos server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failurePosMs}ms failedTracks=${failedTrackHeightsAtSamePos.sorted().joinToString(",")}",
                isError = true
              )
              escalateRecoveryOnce(
                httpStatusCode = httpStatusCode,
                reason = "http_${httpStatusCode}_fast_failover",
                failurePosMs = failurePosMs
              )
              return
            }
          }

          val alternateHeight = pickLiveSupportedAlternateHeight(
            supportedHeights = liveSupportedHeights,
            failingHeight = failingHeight,
            excludedHeights = failedTrackHeights
          )

          if (alternateHeight != null) {
            hasTriedAlternateTrackForLoad = true
            recoveryForcedHeight = alternateHeight
            pendingAltTrackTargetHeight = alternateHeight
            pendingAltTrackSourceHeight = failingHeight
            pendingAltTrackHttpCode = httpStatusCode
            pendingAltTrackFailurePosMs = failurePosMs
            pendingAltTrackAttemptKey = currentRecoveryAttemptKey()
            pendingAltTrackConfirmed = false
            pendingAltTrackNonce += 1
            pendingResumeSeekMs = 0L
            showResumePrompt = false
            activeRecoverySeekMs = failurePosMs
            hasAppliedRecoverySeek = false
            lastKnownGoodPositionMs = failurePosMs
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=http_${httpStatusCode}_try_alt_track server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failurePosMs}ms from=${failingHeight}p to=${alternateHeight}p"
            )
            sessionExplicitQualityId = alternateHeight.toString()
            hasReloadedForExplicitQuality = true
            lastTrackOverrideSignature = ""
            try {
              applyQualityToTrackSelector(alternateHeight.toString())
              player.stop()
              player.seekTo(failurePosMs)
              player.prepare()
              player.playWhenReady = !latestExternalPause
            } catch (_: Throwable) {
              pendingAltTrackTargetHeight = 0
              recoveryForcedHeight = null
              escalateRecoveryOnce(
                httpStatusCode = httpStatusCode,
                reason = "http_$httpStatusCode",
                failurePosMs = failurePosMs
              )
            }
          } else {
            pendingAltTrackTargetHeight = 0
            recoveryForcedHeight = null
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=http_${httpStatusCode}_no_live_alt server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failurePosMs}ms liveTracks=${liveSupportedHeights.sorted().joinToString(",")}",
              isError = true
            )
            escalateRecoveryOnce(
              httpStatusCode = httpStatusCode,
              reason = "http_$httpStatusCode",
              failurePosMs = failurePosMs
            )
          }
        } else if (latestRecoveryAttemptId > 0L) {
          pendingAltTrackTargetHeight = 0
          AppDiagnosticsLogger.log(
            "ExoPlayerRecovery",
            "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=recovery_error_${error.errorCodeName.lowercase()} server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failurePosMs}ms",
            isError = true
          )
          escalateRecoveryOnce(
            httpStatusCode = httpStatusCode,
            reason = "recovery_error_${error.errorCodeName.lowercase()}",
            failurePosMs = failurePosMs
          )
        } else if (isIoUnspecified) {
          AppDiagnosticsLogger.log(
            "ExoPlayerRecovery",
            "[ExoPlayerRecovery] attempt=$latestRecoveryAttemptId reason=io_unspecified_escalate server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(curUrl)} pos=${failurePosMs}ms",
            isError = true
          )
          escalateRecoveryOnce(
            httpStatusCode = httpStatusCode,
            reason = "io_unspecified",
            failurePosMs = failurePosMs
          )
        } else if (latestIsCastPlaybackMode) {
          escalateRecoveryOnce(
            httpStatusCode = httpStatusCode,
            reason = "cast_${error.errorCodeName.lowercase()}",
            failurePosMs = failurePosMs
          )
        } else {
          AppDiagnosticsLogger.activePlayerMode = "WebView Fallback (بسبب $httpCode)"
          latestOnFallbackToWebPlayer()
        }
      }
    }
    player.addListener(listener)
    onDispose {
      player.removeListener(listener)
    }
  }

  // Single Bounded Recovery Watchdog keyed to active episode and recovery attempt (not positive resume position):
  // - For live alternate-track attempts: requires callback confirmation within 8s
  // - Must reach STATE_READY within 7s
  // - After STATE_READY, must advance >= 500ms within 10s while playback is requested
  // Cancels cleanly on manual server switch, episode change, user pause, playback end, or release.
  LaunchedEffect(recoveryEpisodeKey, recoveryAttemptId, pendingAltTrackNonce, videoUrl, isPlayerReleased) {
    stallWatchdogJob?.cancel()
    stallWatchdogJob = null
    val capturedGen = ++serverGeneration
    val watchingAltTrack = pendingAltTrackNonce > 0 && pendingAltTrackTargetHeight > 0
    val watchingRecoveryLoad = recoveryAttemptId > 0L
    if ((!watchingRecoveryLoad && !watchingAltTrack) || videoUrl.isBlank() || isPlayerReleased) {
      return@LaunchedEffect
    }
    stallWatchdogJob = currentCoroutineContext()[Job]
    val attemptKey = if (watchingAltTrack && pendingAltTrackAttemptKey.isNotBlank()) {
      pendingAltTrackAttemptKey
    } else if (recoveryAttemptId > 0L) {
      "${recoveryEpisodeKey}|rec=${recoveryAttemptId}"
    } else {
      currentRecoveryAttemptKey()
    }
    val targetAltHeight = if (watchingAltTrack) pendingAltTrackTargetHeight else 0
    val altHttpCode = if (watchingAltTrack) pendingAltTrackHttpCode else 0
    val altFailPosMs = if (watchingAltTrack) pendingAltTrackFailurePosMs else 0L
    val loadStartElapsedMs = android.os.SystemClock.elapsedRealtime()
    var reachedReady = false
    var readyBaselineAnchored = false
    var readyBaselineElapsedMs = 0L
    var readyBaselinePosMs = 0L
    var readyFirstSeenElapsedMs = 0L

    while (!isPlayerReleased && capturedGen == serverGeneration) {
      delay(500L)
      if (isPlayerReleased || capturedGen != serverGeneration || userPausedDuringRecovery || latestExternalPause || showResumePrompt) {
        return@LaunchedEffect
      }
      val nowElapsed = android.os.SystemClock.elapsedRealtime()
      val state = try { player.playbackState } catch (_: Throwable) { Player.STATE_IDLE }
      val playRequested = try { player.playWhenReady } catch (_: Throwable) { false }
      if (state == Player.STATE_ENDED) {
        return@LaunchedEffect
      }
      if (targetAltHeight > 0 && !pendingAltTrackConfirmed && (nowElapsed - loadStartElapsedMs) >= 8_000L) {
        pendingAltTrackTargetHeight = 0
        val seekPos = maxOf(altFailPosMs, lastKnownGoodPositionMs, activeRecoverySeekMs, currentPlaybackPosMs)
        AppDiagnosticsLogger.log(
          "ExoPlayerRecovery",
          "[ExoPlayerRecovery] attempt=$recoveryAttemptId reason=alt_track_unconfirmed_timeout server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(videoUrl)} pos=${seekPos}ms requested=${targetAltHeight}p",
          isError = true
        )
        escalateRecoveryOnce(
          httpStatusCode = altHttpCode,
          reason = "alt_track_unconfirmed",
          failurePosMs = seekPos,
          expectedAttemptKey = attemptKey,
          expectedAttemptId = recoveryAttemptId
        )
        return@LaunchedEffect
      }
      if (!reachedReady) {
        if (state == Player.STATE_READY) {
          reachedReady = true
          readyFirstSeenElapsedMs = nowElapsed
        }
      } else {
        if (!playRequested) {
          return@LaunchedEffect
        }
        val curPos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
        if (!readyBaselineAnchored) {
          val waitingForSeek = activeRecoverySeekMs > 0L &&
            !hasAppliedRecoverySeek &&
            (nowElapsed - readyFirstSeenElapsedMs) < 2_000L
          if (!waitingForSeek) {
            readyBaselineAnchored = true
            readyBaselinePosMs = curPos
            readyBaselineElapsedMs = nowElapsed
          }
        } else {
          val advancedMs = curPos - readyBaselinePosMs
          if (advancedMs >= 500L && (targetAltHeight == 0 || pendingAltTrackConfirmed)) {
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$recoveryAttemptId reason=playback_advanced server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(videoUrl)} pos=${curPos}ms delta=${advancedMs}ms"
            )
            // Reset server CircuitBreaker failure count whenever playback advances smoothly
            com.example.data.SearchAndSubtitlesService.recordServerSuccess(videoUrl, latestActiveServerName)
            if (recoveryAttemptId > 0L) {
              latestOnRecoveryPlaybackConfirmed?.invoke(recoveryAttemptId)
            }
            return@LaunchedEffect
          }
          if (nowElapsed - readyBaselineElapsedMs >= 10_000L) {
            pendingAltTrackTargetHeight = 0
            val seekPos = maxOf(curPos, lastKnownGoodPositionMs, activeRecoverySeekMs, currentPlaybackPosMs)
            AppDiagnosticsLogger.log(
              "ExoPlayerRecovery",
              "[ExoPlayerRecovery] attempt=$recoveryAttemptId reason=stall_after_ready server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(videoUrl)} pos=${seekPos}ms delta=${advancedMs.coerceAtLeast(0L)}ms",
              isError = true
            )
            escalateRecoveryOnce(
              httpStatusCode = 0,
              reason = "stall_after_ready",
              failurePosMs = seekPos,
              expectedAttemptKey = attemptKey,
              expectedAttemptId = recoveryAttemptId
            )
            return@LaunchedEffect
          }
        }
      }
    }
  }

  // Video Freeze Watchdog (detects audio advancing while video frames stall for >= 6s on Amlogic hardware decoder)
  // and Silent 10-Minute Non-Video RAM Trim during playback
  LaunchedEffect(player, videoUrl) {
    var lastRenderedFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
    var lastWatchdogRecoveryElapsedMs = 0L
    var lastCheckedAudioPosMs = -1L
    val frameTracker = androidx.media3.exoplayer.video.VideoFrameMetadataListener { _, _, _, _ ->
      lastRenderedFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
    }
    try {
      player.setVideoFrameMetadataListener(frameTracker)
      while (!isPlayerReleased) {
        delay(2_000L)
        if (isPlayerReleased) break
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val isReadyAndPlaying = try {
          player.isPlaying && player.playbackState == Player.STATE_READY && !showResumePrompt
        } catch (_: Throwable) {
          false
        }
        if (isReadyAndPlaying) {
          val currentPos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
          if (lastCheckedAudioPosMs < 0L) {
            lastCheckedAudioPosMs = currentPos
            lastRenderedFrameElapsedMs = nowElapsed
          } else {
            val audioDeltaMs = currentPos - lastCheckedAudioPosMs
            val stallMs = nowElapsed - lastRenderedFrameElapsedMs
            if (audioDeltaMs > 3_000L && stallMs >= 6_000L && (nowElapsed - lastWatchdogRecoveryElapsedMs >= 20_000L)) {
              lastWatchdogRecoveryElapsedMs = nowElapsed
              lastRenderedFrameElapsedMs = nowElapsed
              lastCheckedAudioPosMs = currentPos
              val resumePos = player.currentPosition
              AppDiagnosticsLogger.log(
                "ExoPlayerQuality",
                "[VIDEO_FREEZE_RECOVER] posMs=$resumePos stallMs=$stallMs",
                isError = true
              )
              player.stop()
              player.prepare()
              player.seekTo(resumePos)
              player.playWhenReady = true
            } else if (stallMs < 2_500L || audioDeltaMs < 0L) {
              lastCheckedAudioPosMs = currentPos
            }
          }
        } else {
          lastCheckedAudioPosMs = -1L
          lastRenderedFrameElapsedMs = nowElapsed
        }
      }
    } catch (_: Throwable) {
    } finally {
      try {
        player.clearVideoFrameMetadataListener(frameTracker)
      } catch (_: Throwable) {}
    }
  }

  // Mid-episode Stall Watchdog:
  // Polls every 5s; if playWhenReady==true, playbackState==READY, and position advances < 500ms
  // across 15s, logs [STALL] and triggers recovery (capped at 3 attempts per episode).
  LaunchedEffect(player, videoUrl, isPlayerReleased) {
    if (videoUrl.isBlank() || isPlayerReleased) return@LaunchedEffect
    var stallAnchorPosMs = -1L
    var stallAnchorElapsedMs = 0L
    while (!isPlayerReleased) {
      delay(5_000L)
      if (isPlayerReleased) break
      val nowElapsed = android.os.SystemClock.elapsedRealtime()
      val pos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
      val dur = try { player.duration.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
      val buf = try { player.bufferedPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
      val state = try { player.playbackState } catch (_: Throwable) { Player.STATE_IDLE }
      val pwr = try { player.playWhenReady } catch (_: Throwable) { false }

      PlaybackForensicsTracker.updatePositions(pos, buf)

      if (pwr && state == Player.STATE_READY && !showResumePrompt && !latestExternalPause && mediaItemPreparedForUrl) {
        if (stallAnchorPosMs < 0L || (pos - stallAnchorPosMs) >= 500L) {
          if (PlaybackForensicsTracker.isCurrentlyStalled) {
            PlaybackForensicsTracker.onStallRecovered()
          }
          stallAnchorPosMs = pos
          stallAnchorElapsedMs = nowElapsed
        } else if ((nowElapsed - stallAnchorElapsedMs) >= 15_000L) {
          PlaybackForensicsTracker.onStallDeclared(
            positionMs = pos,
            bufferedPositionMs = buf
          )
          val qualityLabel = actualVideoResolution.ifBlank { latestSelectedQuality.ifBlank { "unknown" } }
          val serverLabel = latestActiveServerName.ifBlank { "server#$latestActiveServerIndex" }
          val hostLabel = extractHostForRecoveryLog(latestVideoUrl)
          val urlAgeSec = PlaybackForensicsTracker.getUrlAgeSeconds()
          AppDiagnosticsLogger.log(
            "STALL",
            "[STALL] pos=${pos}ms dur=${dur}ms buf=${buf}ms state=READY playWhenReady=true quality=$qualityLabel server=$serverLabel host=$hostLabel urlAge=${if (urlAgeSec >= 0L) "${urlAgeSec}s" else "unknown"}",
            isError = true
          )

          if (stallRecoveryAttempts < 3) {
            stallRecoveryAttempts += 1
            val attemptNum = stallRecoveryAttempts
            val recoveryCb = latestOnCdnHttpRecoveryRequested
            if (recoveryCb != null) {
              val dispatched = escalateRecoveryOnce(
                httpStatusCode = 0,
                reason = "mid_episode_stall",
                failurePosMs = pos
              )
              AppDiagnosticsLogger.log(
                "RECOVERY",
                "[RECOVERY] attempt=$attemptNum server=$serverLabel result=${if (dispatched) "dispatched_relink" else "skipped_already_escalated"}"
              )
            } else {
              try {
                player.stop()
                player.prepare()
                player.seekTo(pos)
                player.playWhenReady = true
                AppDiagnosticsLogger.log(
                  "RECOVERY",
                  "[RECOVERY] attempt=$attemptNum server=$serverLabel result=local_reload_seeked"
                )
              } catch (t: Throwable) {
                AppDiagnosticsLogger.log(
                  "RECOVERY",
                  "[RECOVERY] attempt=$attemptNum server=$serverLabel result=failed:${t.javaClass.simpleName}",
                  isError = true
                )
              }
            }
            stallAnchorPosMs = pos
            stallAnchorElapsedMs = nowElapsed
          } else {
            AppDiagnosticsLogger.log(
              "RECOVERY",
              "[RECOVERY] attempt=$stallRecoveryAttempts server=$serverLabel result=cap_reached_3",
              isError = true
            )
            break
          }
        }
      } else {
        stallAnchorPosMs = -1L
        stallAnchorElapsedMs = 0L
      }
    }
  }

  LaunchedEffect(player, videoUrl, context) {
    while (!isPlayerReleased) {
      delay(10 * 60_000L)
      if (!isPlayerReleased) {
        try {
          coil.Coil.imageLoader(context).memoryCache?.clear()
        } catch (_: Throwable) {}
        AppDiagnosticsLogger.trimInMemoryLogs(100)
        AppDiagnosticsLogger.log("LowRamGuard", "[PERIODIC_RAM_TRIM] 10m")
      }
    }
  }

  fun hideSurfaceViewsRecursively(view: View?) {
    if (view == null) return
    if (view is SurfaceView) {
      view.visibility = View.GONE
    }
    if (view is ViewGroup) {
      for (i in 0 until view.childCount) {
        hideSurfaceViewsRecursively(view.getChildAt(i))
      }
    }
  }

  fun teardownPlayerAndSurface() {
    persistPlaybackProgressNow(sendTraktPauseScrobble = true)
    val pv = playerViewRef
    if (pv != null) {
      try {
        pv.videoSurfaceView?.visibility = View.GONE
        hideSurfaceViewsRecursively(pv)
        pv.visibility = View.GONE
        pv.player = null
      } catch (_: Throwable) {}
      playerViewRef = null
    }
    if (!isPlayerReleased) {
      stallWatchdogJob?.cancel()
      stallWatchdogJob = null
      cancelFirstFrameWatchdog(bumpGeneration = false)
      serverGeneration += 1L
      showResumePrompt = false
      isPlayerReleased = true
      try {
        audioBoostController.release()
      } catch (_: Throwable) {}
      try {
        player.playWhenReady = false
        player.stop()
      } catch (_: Throwable) {}
      try {
        player.clearVideoSurface()
      } catch (_: Throwable) {}
      try {
        player.release()
      } catch (_: Throwable) {}
      try {
        com.example.data.LocalHlsProxy.stop()
      } catch (_: Throwable) {}
      try {
        streamingOkHttpClient.connectionPool.evictAll()
      } catch (_: Throwable) {}
      AppDiagnosticsLogger.recordBreadcrumb(context, "EXOPLAYER_RELEASE", "Released ExoPlayer + SurfaceView")
    }
  }

  // Sync Clean Audio Booster (0% - 400%, anti-clipping DSP) whenever boost percent changes
  LaunchedEffect(currentAudioBoostPercent, player) {
    if (isPlayerReleased) return@LaunchedEffect
    val pct = CleanAudioBoostMath.clampBoostPercent(currentAudioBoostPercent)
    try {
      player.volume = CleanAudioBoostMath.computePlayerLinearVolume(pct)
      val sessionId = player.audioSessionId
      if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId > 0) {
        audioBoostController.apply(sessionId, pct)
        activeAudioDspLabel = audioBoostController.activeEngineLabel
      } else if (pct <= 100) {
        activeAudioDspLabel = "صوت أصلي نقي"
      }
    } catch (_: Throwable) {}
  }

  // Also release hardware SurfaceView overlay immediately when Activity stops/destroys (e.g. Home/Back on TV Box)
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner, player) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_STOP -> {
          if (!isPlayerReleased) {
            persistPlaybackProgressNow(sendTraktPauseScrobble = true)
            try {
              player.pause()
              player.clearVideoSurface()
            } catch (_: Throwable) {}
            try {
              playerViewRef?.videoSurfaceView?.visibility = View.GONE
              hideSurfaceViewsRecursively(playerViewRef)
            } catch (_: Throwable) {}
          }
        }
        Lifecycle.Event.ON_START -> {
          if (!isPlayerReleased) {
            try {
              playerViewRef?.visibility = View.VISIBLE
              playerViewRef?.videoSurfaceView?.visibility = View.VISIBLE
              playerViewRef?.player = null
              playerViewRef?.player = player
            } catch (_: Throwable) {}
          }
        }
        Lifecycle.Event.ON_DESTROY -> {
          teardownPlayerAndSurface()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      com.example.cast.CastPlaybackBridge.clearLocalPlayback()
      teardownPlayerAndSurface()
    }
  }

  // Handle remote LAN Wi-Fi control commands (/control) from paired same-account phone
  LaunchedEffect(player) {
    com.example.cast.CastPlaybackBridge.incomingControlCommands.collect { cmd ->
      if (isPlayerReleased) return@collect
      try {
        when (cmd.action) {
          com.example.cast.CastControlAction.PLAY_PAUSE -> {
            if (player.isPlaying) {
              player.pause()
            } else {
              player.playWhenReady = true
              player.play()
            }
          }
          com.example.cast.CastControlAction.SEEK_FORWARD -> {
            val dur = player.duration.coerceAtLeast(0L)
            val next = (player.currentPosition + 10_000L).let { if (dur > 0L) minOf(it, dur) else it }
            player.seekTo(next)
          }
          com.example.cast.CastControlAction.SEEK_BACKWARD -> {
            player.seekTo(maxOf(0L, player.currentPosition - 10_000L))
          }
          com.example.cast.CastControlAction.SEEK_TO -> {
            val dur = player.duration.coerceAtLeast(0L)
            val target = if (dur > 0L) cmd.positionMs.coerceIn(0L, dur) else cmd.positionMs.coerceAtLeast(0L)
            player.seekTo(target)
          }
          com.example.cast.CastControlAction.STOP -> {
            persistPlaybackProgressNow(sendTraktPauseScrobble = true)
            onDismiss()
          }
          com.example.cast.CastControlAction.SELECT_QUALITY -> {
            val targetQ = TvPreferencesRepository.normalizeQualityId(cmd.value)
            sessionExplicitQualityId = targetQ
            hasReloadedForExplicitQuality = false
            lastTrackOverrideSignature = ""
            applyQualityToTrackSelector(targetQ, null)
            com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(selectedQuality = targetQ)
            val matchedOpt = latestAvailableQualities.firstOrNull {
              it.id.equals(targetQ, ignoreCase = true) ||
                (targetQ.toIntOrNull() != null && it.height == targetQ.toIntOrNull())
            } ?: VideoQualityOption(
              id = targetQ,
              label = if (targetQ == TvPreferencesRepository.QUALITY_AUTO) "تلقائي" else if (targetQ == TvPreferencesRepository.QUALITY_LOWEST) "توفير" else "${targetQ}p",
              height = targetQ.toIntOrNull() ?: 0,
              isAuto = targetQ == TvPreferencesRepository.QUALITY_AUTO
            )
            latestOnSelectQualityOption(matchedOpt)
          }
          com.example.cast.CastControlAction.NEXT_EPISODE -> {
            if (!latestNextEpisodeTitle.isNullOrBlank()) {
              if (!hasAutoMarkedWatched) {
                hasAutoMarkedWatched = true
                latestOnAutoMarkWatched()
              }
              latestOnPlayNextEpisode()
            }
          }
          com.example.cast.CastControlAction.MARK_WATCHED -> {
            hasAutoMarkedWatched = true
            latestOnAutoMarkWatched()
            com.example.cast.CastPlaybackBridge.updateLocalPlaybackMeta(isWatched = true)
          }
          com.example.cast.CastControlAction.TOGGLE_SUBTITLES -> {
            onOpenSubtitles()
          }
          com.example.cast.CastControlAction.SELECT_SERVER,
          com.example.cast.CastControlAction.VOLUME_UP,
          com.example.cast.CastControlAction.VOLUME_DOWN,
          com.example.cast.CastControlAction.MUTE,
          com.example.cast.CastControlAction.GO_HOME,
          com.example.cast.CastControlAction.OPEN_SEARCH,
          com.example.cast.CastControlAction.OPEN_SETTINGS,
          com.example.cast.CastControlAction.OPEN_EPISODES -> Unit
        }
      } catch (_: Throwable) {}
    }
  }

  // Note: activeSubtitle is intentionally NOT a key here so selecting/changing subtitles
  // or changing subtitle colors/sizes NEVER reloads or re-buffers the video stream!
  LaunchedEffect(videoUrl, refererUrl, capturedHeaders, userAgent, retryAttempt, recoveryAttemptId) {
    if (videoUrl.isNotBlank()) {
      AppDiagnosticsLogger.extractedStreamUrl = videoUrl
      PlaybackForensicsTracker.onUrlResolved(videoUrl)
      com.example.data.Bug407Helpers.logStreamSource(
        host = extractHostForRecoveryLog(videoUrl),
        url = videoUrl,
        via = if (videoUrl.contains(".m3u8", ignoreCase = true) || videoUrl.contains(".mp4", ignoreCase = true)) "http" else "embed"
      )
      val videoHostOrigin = try {
        val vUri = Uri.parse(videoUrl)
        "${vUri.scheme}://${vUri.host}"
      } catch (_: Exception) {
        "https://topcinema.io"
      }

      val capturedReferer = (capturedHeaders["Referer"]
        ?: capturedHeaders["referer"]
        ?: refererUrl).trim()

      val capturedRefererOrigin = try {
        val rUri = Uri.parse(capturedReferer)
        if (!rUri.scheme.isNullOrBlank() && !rUri.host.isNullOrBlank()) {
          "${rUri.scheme}://${rUri.host}/"
        } else {
          "$videoHostOrigin/"
        }
      } catch (_: Exception) {
        "$videoHostOrigin/"
      }

      // Always preserve the exact original Referer and Origin across all retries of the same URL.
      // Never swap Referer to the CDN host and never drop Origin to none.
      val effectiveReferer = capturedReferer.ifBlank { capturedRefererOrigin }
      AppDiagnosticsLogger.streamReferer = effectiveReferer

      val effectiveOrigin = (capturedHeaders["Origin"]
        ?: capturedHeaders["origin"]
        ?: try {
          val rUri = Uri.parse(effectiveReferer)
          if (!rUri.scheme.isNullOrBlank() && !rUri.host.isNullOrBlank()) {
            "${rUri.scheme}://${rUri.host}"
          } else {
            ""
          }
        } catch (_: Exception) {
          ""
        }).trim()

      val standardDesktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
      val effectiveUa = capturedHeaders["User-Agent"]
        ?: capturedHeaders["user-agent"]
        ?: userAgent.ifBlank { standardDesktopUa }

      val cookieManager = if (com.example.AppRuntimeMemoryGuard.hasWebViewBeenCreated) {
        try {
          CookieManager.getInstance()
        } catch (_: Throwable) {
          null
        }
      } else {
        null
      }
      val videoCookie = try {
        cookieManager?.getCookie(videoUrl) ?: ""
      } catch (_: Throwable) {
        ""
      }
      val refererCookie = try {
        cookieManager?.getCookie(effectiveReferer) ?: ""
      } catch (_: Throwable) {
        ""
      }
      val existingCookie = capturedHeaders.entries
        .firstOrNull { it.key.equals("cookie", ignoreCase = true) }?.value.orEmpty()
      val combinedCookie = listOf(videoCookie, refererCookie, existingCookie)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString("; ")

      val headersMap = mutableMapOf<String, String>()
      for ((k, v) in capturedHeaders) {
        val kl = k.lowercase()
        if (kl != "host" && kl != "connection" && kl != "range" && kl != "accept-encoding" && v.isNotBlank()) {
          headersMap[k] = v
        }
      }
      headersMap["Referer"] = effectiveReferer
      headersMap["Accept"] = "*/*"
      headersMap["Accept-Language"] = "ar,en-US;q=0.9,en;q=0.8"
      // Force clean socket termination on TopCinema / CDN streams to prevent OkHttp "unexpected end of stream" EOF freezes
      headersMap["Connection"] = "close"

      if (effectiveOrigin.isNotBlank()) {
        headersMap["Origin"] = effectiveOrigin
      }

      if (combinedCookie.isNotBlank()) {
        headersMap["Cookie"] = combinedCookie
      }

      if (retryAttempt > 0) {
        try {
          streamingOkHttpClient.connectionPool.evictAll()
        } catch (_: Exception) {}
        val waitMs = if (pendingRetryBackoffMs > 0L) pendingRetryBackoffMs else 650L
        pendingRetryBackoffMs = 0L
        delay(waitMs)
      }

      httpDataSourceFactory.setUserAgent(effectiveUa)
      httpDataSourceFactory.setDefaultRequestProperties(headersMap)

      // Pass startPositionMs directly to setMediaSource/setMediaItem so ExoPlayer never downloads
      // segment 0 twice before seeking on STATE_READY.
      val resumePositionMs = when {
        activeRecoverySeekMs > 0L -> activeRecoverySeekMs
        pendingResumeSeekMs > 0L -> pendingResumeSeekMs
        retryAttempt > 0 -> maxOf(
          lastKnownGoodPositionMs,
          try { player.currentPosition.coerceAtLeast(0L) } catch (_: Exception) { 0L }
        )
        else -> 0L
      }
      if (resumePositionMs > 0L) {
        if (activeRecoverySeekMs > 0L) hasAppliedRecoverySeek = true
        pendingResumeSeekMs = 0L
      }

      AppDiagnosticsLogger.log(
        "ExoPlayerRetry",
        "[ExoPlayerRetry] attempt=$retryAttempt referer=$effectiveReferer origin=${headersMap["Origin"] ?: "none"}"
      )
      AppDiagnosticsLogger.log(
        "ExoPlayerInit",
        "Loading stream via OkHttp (attempt $retryAttempt, resume=${resumePositionMs}ms): $videoUrl | Referer=$effectiveReferer | Origin=${headersMap["Origin"] ?: "none"}"
      )

      try {
        val lowerUrl = videoUrl.lowercase()
        val playbackUrl = if (useLocalProxyForCurrentUrl && !com.example.data.LocalHlsProxy.isProxyUrl(videoUrl)) {
          com.example.data.LocalHlsProxy.buildProxyUrl(
            originalUrl = videoUrl,
            referer = effectiveReferer,
            userAgent = userAgent
          )
        } else {
          videoUrl
        }
        val mediaItemBuilder = MediaItem.Builder().setUri(playbackUrl)
        when {
          lowerUrl.contains(".mpd") || lowerUrl.contains("/dash/") -> {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
          }
          lowerUrl.contains(".m3u8") -> {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
          }
          lowerUrl.contains(".ism/manifest") || lowerUrl.contains(".isml/manifest") -> {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_SS)
          }
        }
        val mediaItem = mediaItemBuilder.build()
        // Enforce saved/Data-Saver TrackSelectionParameters BEFORE player.prepare()
        // so ExoPlayer never downloads a single 1080p segment on startup!
        lastTrackOverrideSignature = ""
        cancelFirstFrameWatchdog(bumpGeneration = false)
        hasRenderedFirstFrameForCurrentUrl = false
        firstFrameLoggedForCurrentUrl = false
        isInSampleQueueRetryTransition = false
        showStallRetryUi = false
        prepareStartElapsedMs = android.os.SystemClock.elapsedRealtime()
        applyQualityToTrackSelector(latestSelectedQuality, Tracks.EMPTY)
        playerViewRef?.let { pv ->
          if (pv.player !== player) {
            pv.player = player
          }
        }
        if (lowerUrl.contains(".m3u8")) {
          val hlsMediaSource = HlsMediaSource.Factory(httpDataSourceFactory)
            .setAllowChunklessPreparation(useChunklessHlsPreparation)
            .setExtractorFactory(DefaultHlsExtractorFactory())
            .setLoadErrorHandlingPolicy(resilientLoadErrorPolicy)
            .createMediaSource(mediaItem)
          player.setMediaSource(hlsMediaSource, resumePositionMs)
        } else {
          player.setMediaItem(mediaItem, resumePositionMs)
        }
        val watchdogGen = ++serverGeneration
        val watchdogSessionKey = latestRecoveryEpisodeKey
        val watchdogUrl = latestVideoUrl
        player.prepare()
        mediaItemPreparedForUrl = true
        player.playWhenReady = !showResumePrompt && !latestExternalPause
        firstFrameWatchdogJob = playerScope.launch {
          val isProgressiveMp4 = watchdogUrl.contains(".mp4", ignoreCase = true) &&
            !watchdogUrl.contains(".m3u8", ignoreCase = true)
          val isLowRamOrTvBox = try {
            com.example.AppRuntimeMemoryGuard.isLowRamDevice(context) ||
              android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P
          } catch (_: Throwable) {
            false
          }
          val autoFirstFrameTimeoutMs = com.example.data.ServerRanker.firstFrameTimeoutMs(isLowRamOrTvBox)
          val stallTimeoutMs = if (isProgressiveMp4) {
            // Probe off main thread to measure firstByteMs and confirm video/mp4 or octet-stream with Accept-Ranges.
            // 7.1 Do NOT fail over at 0ms on an inconclusive probe (status=0 with no contentType).
            val probeResult = com.example.data.AkwamStreamProbe.probe(
              url = watchdogUrl,
              referer = effectiveReferer,
              userAgent = headersMap["User-Agent"].orEmpty(),
              cookies = headersMap["Cookie"].orEmpty()
            )
            val isInconclusive = probeResult.statusCode == 0 && probeResult.contentType.isBlank()
            val isHardDead = probeResult.statusCode in setOf(403, 404, 410) ||
              probeResult.contentType.contains("text/html", ignoreCase = true)
            when {
              isHardDead -> {
                com.example.data.ServerRanker.demoteForSession(
                  url = watchdogUrl,
                  reason = if (probeResult.statusCode > 0) "http_${probeResult.statusCode}" else "html_body",
                  httpStatus = probeResult.statusCode
                )
                0L
              }
              isInconclusive -> autoFirstFrameTimeoutMs
              probeResult.isAliveProgressiveMp4 -> maxOf(15_000L, autoFirstFrameTimeoutMs)
              else -> autoFirstFrameTimeoutMs
            }
          } else {
            com.example.data.FirstFrameWatchdogPolicy.FIRST_FRAME_TIMEOUT_MS
          }
          if (stallTimeoutMs > 0L) {
            delay(stallTimeoutMs)
          }
          if (com.example.data.PrayerPauseController.shouldBlockRecovery("stall_watchdog")) {
            return@launch
          }
          if (isPlayerReleased ||
            watchdogGen != serverGeneration ||
            watchdogSessionKey != latestRecoveryEpisodeKey ||
            watchdogUrl != latestVideoUrl ||
            hasRenderedFirstFrameForCurrentUrl ||
            isInSampleQueueRetryTransition ||
            userPausedDuringRecovery ||
            latestExternalPause ||
            showResumePrompt
          ) {
            return@launch
          }
          val stateNow = try { player.playbackState } catch (_: Throwable) { Player.STATE_IDLE }
          if (stateNow == Player.STATE_READY || stateNow == Player.STATE_ENDED) {
            return@launch
          }
          if (!com.example.data.FirstFrameWatchdogPolicy.shouldTriggerTimeout(
              hasRenderedFirstFrame = hasRenderedFirstFrameForCurrentUrl,
              isReleased = isPlayerReleased,
              isPrayerPaused = com.example.data.PrayerPauseController.isPrayerPauseActive,
              isUserPaused = userPausedDuringRecovery || latestExternalPause,
              isResumePromptVisible = showResumePrompt,
              elapsedMs = stallTimeoutMs,
              timeoutMs = stallTimeoutMs
            )
          ) {
            return@launch
          }
          val curPos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { 0L }
          val seekPos = maxOf(curPos, lastKnownGoodPositionMs, activeRecoverySeekMs, currentPlaybackPosMs)
          com.example.data.FirstFrameWatchdogPolicy.logFirstFrameTimeout(
            title = title,
            serverName = latestActiveServerName,
            waitedMs = stallTimeoutMs
          )
          // Shared failover logger uses real server list count via Bug407Helpers
          com.example.data.Bug407Helpers.selectNextRankedServer(
            servers = emptyList(),
            currentIndex = latestActiveServerIndex,
            failedHosts = setOf(extractHostForRecoveryLog(watchdogUrl)),
            reason = "timeout"
          )
          AppDiagnosticsLogger.log(
            "FAILOVER_NEXT_SERVER",
            "[FAILOVER_NEXT_SERVER] portal=${activePortal.id} from=#$latestActiveServerIndex($latestActiveServerName) reason=stall_before_ready_${stallTimeoutMs / 1000}s pos=${seekPos}ms",
            isError = true
          )
          AppDiagnosticsLogger.log(
            "ExoPlayerRecovery",
            "[ExoPlayerRecovery] STALL_BEFORE_READY_FAILOVER after ${stallTimeoutMs}ms attempt=$latestRecoveryAttemptId server=#$latestActiveServerIndex($latestActiveServerName) host=${extractHostForRecoveryLog(watchdogUrl)} pos=${seekPos}ms",
            isError = true
          )
          if (latestOnCdnHttpRecoveryRequested != null) {
            val dispatched = escalateRecoveryOnce(
              httpStatusCode = 0,
              reason = "stall_before_ready",
              failurePosMs = seekPos
            )
            if (dispatched) {
              try { player.stop() } catch (_: Throwable) {}
            } else {
              showStallRetryUi = true
              areControlsVisible = true
            }
          } else {
            try { player.stop() } catch (_: Throwable) {}
            showStallRetryUi = true
            areControlsVisible = true
          }
        }
      } catch (t: Throwable) {
        val errMsg = "${t.javaClass.simpleName}: ${t.message ?: "Unsupported stream format"}"
        AppDiagnosticsLogger.log(
          "ExoPlayerInit",
          "Failed to initialize MediaItem ($errMsg) for $videoUrl - falling back to WebView player",
          isError = true
        )
        latestOnFallbackToWebPlayer()
      }
    } else {
      // Stop, clear media, and release Surface immediately when transitioning or handing off to WebView (1GB RAM safety)
      stallWatchdogJob?.cancel()
      stallWatchdogJob = null
      cancelFirstFrameWatchdog(bumpGeneration = false)
      serverGeneration += 1L
      try {
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        player.clearVideoSurface()
        playerViewRef?.player = null
      } catch (_: Throwable) {}
    }
  }

  val rootFocusManager = androidx.compose.ui.platform.LocalFocusManager.current

  fun hideControlsAndRestoreRootFocus() {
    if (areControlsVisible) {
      areControlsVisible = false
    }
    try {
      playerViewRef?.let { pv ->
        if (pv.isControllerFullyVisible) {
          pv.hideController()
        }
      }
    } catch (_: Throwable) {}
    try {
      rootFocusManager.clearFocus(force = false)
    } catch (_: Throwable) {}
    requestFocusSafely(playerRootFocusRequester)
  }

  fun showControls(moveFocusToBar: Boolean = false) {
    if (videoUrl.isBlank() || isPlayerReleased) return
    controllerAutoHideResetNonce += 1
    if (!areControlsVisible) {
      areControlsVisible = true
    }
    try {
      playerViewRef?.let { pv ->
        if (!pv.isControllerFullyVisible) {
          pv.showController()
        }
      }
    } catch (_: Throwable) {}
    if (moveFocusToBar) {
      requestFocusSafely(exoTopFirstFocusRequester, exoTopGearFocusRequester)
    }
  }

  fun selectEmbeddedAudioTrack(trackOpt: PlayerGearTrackOption) {
    try {
      val group = player.currentTracks.groups.getOrNull(trackOpt.groupIndex) ?: return
      val params = trackSelector.buildUponParameters()
        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(trackOpt.trackIndex)))
        .build()
      player.trackSelectionParameters = params
    } catch (_: Throwable) {}
  }

  fun selectEmbeddedSubtitleTrack(trackOpt: PlayerGearTrackOption?) {
    try {
      val builder = trackSelector.buildUponParameters()
      if (trackOpt == null) {
        builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
          .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
      } else {
        val group = player.currentTracks.groups.getOrNull(trackOpt.groupIndex) ?: return
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
          .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(trackOpt.trackIndex)))
      }
      player.trackSelectionParameters = builder.build()
    } catch (_: Throwable) {}
  }

  fun selectPlaybackSpeedSafe(speed: Float) {
    try {
      player.setPlaybackSpeed(speed)
      currentPlaybackSpeed = speed
      resizeHudMessage = "السرعة: ${formatPlaybackSpeedBadge(speed)}"
      resizeHudNonce += 1
    } catch (_: Throwable) {}
  }

  // Unified BackHandler (TV Remote Back + Android 13+ Predictive Back via OnBackPressedDispatcher)
  BackHandler {
    if (isOfflineErrorVisible) {
      onDismiss()
    } else if (isResumeDialogVisible) {
      dismissResumePromptOnBack()
    } else if (showGearSettingsMenu) {
      showGearSettingsMenu = false
    } else if (showNextEpisodeCountdown) {
      userCancelledNextEpisode = true
      showNextEpisodeCountdown = false
    } else if (!areControlsVisible && videoUrl.isNotBlank()) {
      showControls(moveFocusToBar = isTvMode)
    } else {
      persistPlaybackProgressNow(sendTraktPauseScrobble = true)
      onDismiss()
    }
  }

  val effectiveQualityList = remember(availableQualities, actualVideoResolution, confirmedSingleVariantTrackHeight, videoUrl) {
    if (confirmedSingleVariantTrackHeight > 0 && isSingleVariantChildPlaylistUrl(videoUrl)) {
      val h = confirmedSingleVariantTrackHeight
      val badge = when {
        h >= 1000 -> "${h}p FHD"
        h >= 680 -> "${h}p HD"
        h >= 440 -> "${h}p SD"
        else -> "${h}p توفير"
      }
      listOf(
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_LOWEST,
          label = "توفير ${h}p",
          height = 0,
          isAuto = false
        ),
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_AUTO,
          label = "تلقائي ${h}p",
          height = 0,
          isAuto = true
        ),
        VideoQualityOption(
          id = h.toString(),
          label = badge,
          height = h
        )
      )
    } else if (availableQualities.isNotEmpty()) {
      val hasLowest = availableQualities.any { it.id == TvPreferencesRepository.QUALITY_LOWEST }
      if (hasLowest) {
        availableQualities
      } else {
        listOf(
          VideoQualityOption(
            id = TvPreferencesRepository.QUALITY_LOWEST,
            label = "توفير الباقة",
            height = 0,
            isAuto = false
          )
        ) + availableQualities
      }
    } else {
      val resSuffix = if (actualVideoResolution.isNotBlank()) " $actualVideoResolution" else ""
      listOf(
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_LOWEST,
          label = "توفير$resSuffix",
          height = 0,
          isAuto = false
        ),
        VideoQualityOption(
          id = TvPreferencesRepository.QUALITY_AUTO,
          label = "تلقائي$resSuffix",
          height = 0,
          isAuto = true
        )
      )
    }
  }

  val activeQualityShortBadge = remember(selectedQuality, actualVideoResolution) {
    when (TvPreferencesRepository.normalizeQualityId(selectedQuality)) {
      TvPreferencesRepository.QUALITY_LOWEST -> {
        if (actualVideoResolution.isNotBlank()) "توفير ($actualVideoResolution)" else "أقل جودة"
      }
      TvPreferencesRepository.QUALITY_AUTO -> {
        if (actualVideoResolution.isNotBlank()) "Auto ($actualVideoResolution)" else "Auto"
      }
      else -> "${selectedQuality.removeSuffix("p")}p"
    }
  }

  val isAnyOverlaySheetOrMenuOpen =
    showGearSettingsMenu || isResumeDialogVisible || showNextEpisodeCountdown || isExternalOverlayOpen || isOfflineErrorVisible

  val latestAreControlsVisible by rememberUpdatedState(areControlsVisible)
  val latestIsAnyOverlayOpen by rememberUpdatedState(isAnyOverlaySheetOrMenuOpen)
  val latestIsPlayerReleased by rememberUpdatedState(isPlayerReleased)

  // Sync Media3 PlayerView controller strictly from areControlsVisible (Single Source of Truth)
  LaunchedEffect(areControlsVisible, playerViewRef, isAnyOverlaySheetOrMenuOpen, isPlayerReleased, videoUrl) {
    val pv = playerViewRef ?: return@LaunchedEffect
    if (isPlayerReleased) return@LaunchedEffect
    val shouldShow = areControlsVisible && !isAnyOverlaySheetOrMenuOpen && videoUrl.isNotBlank()
    try {
      if (shouldShow && !pv.isControllerFullyVisible) {
        pv.showController()
      } else if (!shouldShow && pv.isControllerFullyVisible) {
        pv.hideController()
      }
    } catch (_: Throwable) {}
  }

  // Deterministic 6-second auto-hide timer paused when playback is paused or any menu/sheet is open.
  LaunchedEffect(
    videoUrl,
    title,
    contentKey,
    playerPlaybackState,
    isPlayerActivelyPlaying,
    isPlayerPaused,
    areControlsVisible,
    isAnyOverlaySheetOrMenuOpen,
    controllerAutoHideResetNonce
  ) {
    if (videoUrl.isNotBlank() &&
        areControlsVisible &&
        playerPlaybackState == Player.STATE_READY &&
        isPlayerActivelyPlaying &&
        !isPlayerPaused &&
        !isAnyOverlaySheetOrMenuOpen
    ) {
      delay(6_000L)
      if (!isPlayerReleased &&
          areControlsVisible &&
          !isAnyOverlaySheetOrMenuOpen &&
          isPlayerActivelyPlaying &&
          !isPlayerPaused
      ) {
        hideControlsAndRestoreRootFocus()
      }
    }
  }

  fun hookPlayerViewGearButton(playerView: PlayerView) {
    try {
      playerView.setShowSubtitleButton(false)
      playerView.setShowVrButton(false)
      playerView.setShowShuffleButton(false)
      playerView.setShowNextButton(false)
      playerView.setShowPreviousButton(false)
      // Hide ALL Media3 built-in settings/subtitle/fullscreen/VR icons so they NEVER duplicate exo_top.
      val idsToHide = listOf(
        androidx.media3.ui.R.id.exo_settings,
        androidx.media3.ui.R.id.exo_fullscreen,
        androidx.media3.ui.R.id.exo_minimal_fullscreen,
        androidx.media3.ui.R.id.exo_subtitle,
        androidx.media3.ui.R.id.exo_vr,
        androidx.media3.ui.R.id.exo_repeat_toggle,
        androidx.media3.ui.R.id.exo_shuffle
      )
      for (resId in idsToHide) {
        playerView.findViewById<View>(resId)?.visibility = View.GONE
      }
    } catch (_: Exception) {
    }
  }

  fun applyCaptionStyleToPlayerView(playerView: PlayerView, style: SubtitleStyleConfig) {
    try {
      playerView.subtitleView?.let { subView ->
        // Hide Media3's internal subtitleView if we are rendering custom parsedCues via Compose overlay
        if (activeSubtitle != null && activeSubtitle.parsedCues.isNotEmpty()) {
          subView.visibility = View.GONE
        } else {
          subView.visibility = View.VISIBLE
          val effectiveFontSizeSp = style.fontSizeSp.coerceIn(12f, 60f)
          val bgArgb = Color(style.backgroundColorArgb).toArgb()
          val isTransparentBg = android.graphics.Color.alpha(bgArgb) == 0
          val edgeType = when (style.edgeStyle) {
            SubtitleEdgeStyle.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            SubtitleEdgeStyle.NONE -> CaptionStyleCompat.EDGE_TYPE_NONE
            SubtitleEdgeStyle.DROP_SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
          }
          val bottomFraction = (style.bottomOffsetDp.coerceIn(8, 140) / 360f).coerceIn(0.04f, 0.36f)
          subView.setApplyEmbeddedStyles(false)
          subView.setApplyEmbeddedFontSizes(false)
          subView.setBottomPaddingFraction(bottomFraction)
          subView.setStyle(
            CaptionStyleCompat(
              Color(style.textColorArgb).toArgb(),
              if (isTransparentBg) android.graphics.Color.TRANSPARENT else bgArgb,
              android.graphics.Color.TRANSPARENT,
              edgeType,
              android.graphics.Color.BLACK,
              Typeface.DEFAULT_BOLD
            )
          )
          subView.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, effectiveFontSizeSp)
        }
      }
    } catch (_: Exception) {
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(Color.Black)
      .onPreviewKeyEvent { keyEvent ->
        val nativeEv = keyEvent.nativeKeyEvent
        val code = nativeEv.keyCode
        val action = nativeEv.action

        // Consume matching ACTION_UP for a wake press so it NEVER triggers a ghost click on a newly focused button.
        if (action == android.view.KeyEvent.ACTION_UP &&
            wakeConsumedKeyCode != android.view.KeyEvent.KEYCODE_UNKNOWN &&
            code == wakeConsumedKeyCode
        ) {
          wakeConsumedKeyCode = android.view.KeyEvent.KEYCODE_UNKNOWN
          return@onPreviewKeyEvent true
        }

        // Open/close Gear Settings directly via TV Remote Menu/Settings when controls are visible
        if (!isResumeDialogVisible && !isOfflineErrorVisible &&
            (code == android.view.KeyEvent.KEYCODE_MENU || code == android.view.KeyEvent.KEYCODE_SETTINGS)
        ) {
          if (action == android.view.KeyEvent.ACTION_DOWN) {
            if (!areControlsVisible) {
              wakeConsumedKeyCode = code
              showControls(moveFocusToBar = true)
            } else {
              showGearSettingsMenu = !showGearSettingsMenu
            }
            return@onPreviewKeyEvent true
          }
          return@onPreviewKeyEvent false
        }

        // Hardware Media keys always work cleanly
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == android.view.KeyEvent.KEYCODE_MEDIA_PLAY ||
            code == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
        ) {
          if (action == android.view.KeyEvent.ACTION_DOWN && !isResumeDialogVisible && !isOfflineErrorVisible) {
            if (code == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE ||
                (code == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && player.isPlaying)
            ) {
              player.pause()
              isPlayerPaused = true
            } else {
              player.play()
              isPlayerPaused = false
            }
            showControls(moveFocusToBar = false)
            return@onPreviewKeyEvent true
          }
          return@onPreviewKeyEvent false
        }

        // Let Back flow to BackHandler / OnBackPressedDispatcher (supports both TV Remote & Android 13+ Predictive Back)
        if (code == android.view.KeyEvent.KEYCODE_BACK) {
          return@onPreviewKeyEvent false
        }

        // While overlays or visible controls are open, let D-Pad navigate freely and reset auto-hide timer
        if (isAnyOverlaySheetOrMenuOpen || areControlsVisible) {
          if (areControlsVisible && !isAnyOverlaySheetOrMenuOpen && action == android.view.KeyEvent.ACTION_DOWN) {
            controllerAutoHideResetNonce += 1
          }
          return@onPreviewKeyEvent false
        }

        // Controls are hidden (!areControlsVisible): intercept wake keys and consume BOTH DOWN and UP
        when (code) {
          android.view.KeyEvent.KEYCODE_DPAD_UP,
          android.view.KeyEvent.KEYCODE_DPAD_CENTER,
          android.view.KeyEvent.KEYCODE_ENTER,
          android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            if (action == android.view.KeyEvent.ACTION_DOWN) {
              wakeConsumedKeyCode = code
              showControls(moveFocusToBar = true)
            }
            true
          }
          android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
            if (action == android.view.KeyEvent.ACTION_DOWN) {
              wakeConsumedKeyCode = code
              showControls(moveFocusToBar = false)
            }
            true
          }
          android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
            if (action == android.view.KeyEvent.ACTION_DOWN) {
              player.seekTo(maxOf(0L, player.currentPosition - 10_000L))
              showControls(moveFocusToBar = false)
            }
            true
          }
          android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (action == android.view.KeyEvent.ACTION_DOWN) {
              val dur = player.duration
              val targetPos = if (dur > 0L) minOf(dur, player.currentPosition + 10_000L) else player.currentPosition + 10_000L
              player.seekTo(targetPos)
              showControls(moveFocusToBar = false)
            }
            true
          }
          else -> false
        }
      }
      .focusRequester(playerRootFocusRequester)
      .focusable(enabled = !isAnyOverlaySheetOrMenuOpen)
  ) {
    if (videoUrl.isNotBlank() && !showStallRetryUi) {
      AndroidView(
        factory = { ctx ->
          val container = PlayerTouchContainerFrameLayout(ctx) {
            if (latestAreControlsVisible && !latestIsAnyOverlayOpen && !latestIsPlayerReleased) {
              controllerAutoHideResetNonce += 1
            }
          }.apply {
            layoutParams = FrameLayout.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT
            )
          }

          // Inflate explicit app:surface_type="surface_view" layout (NEVER texture_view)
          // for zero-drop hardware video decoding on Xiaomi TV Stick & low-RAM Android TV devices.
          val inflated = LayoutInflater.from(ctx)
            .inflate(R.layout.exo_player_surface_view, container, false) as PlayerView
          playerViewRef = inflated

          val surfaceTapDetector = GestureDetector(
            ctx,
            object : GestureDetector.SimpleOnGestureListener() {
              override fun onDown(e: MotionEvent): Boolean = true
              override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (latestIsAnyOverlayOpen || latestIsPlayerReleased) return false
                if (latestAreControlsVisible) {
                  hideControlsAndRestoreRootFocus()
                } else {
                  showControls(moveFocusToBar = false)
                }
                return true
              }
            }
          )

          var lastHoverX = -1f
          var lastHoverY = -1f
          var lastHoverTriggerElapsedMs = 0L

          inflated.apply {
            this.player = if (!isPlayerReleased) player else null
            useController = true
            clipChildren = true
            clipToPadding = true
            // Disable Media3's competing internal toggle & timer completely
            controllerHideOnTouch = false
            controllerAutoShow = false
            controllerShowTimeoutMs = 0
            layoutParams = FrameLayout.LayoutParams(
              ViewGroup.LayoutParams.MATCH_PARENT,
              ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnTouchListener { _, ev ->
              // Only unconsumed touches on the empty video surface reach PlayerView's OnTouchListener;
              // seekbar and transport buttons consume their touches natively without being stolen.
              surfaceTapDetector.onTouchEvent(ev)
              true
            }
            setOnHoverListener { _, ev ->
              when (ev.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER -> {
                  lastHoverX = ev.x
                  lastHoverY = ev.y
                }
                MotionEvent.ACTION_HOVER_MOVE -> {
                  // Ignore hover events completely while controls are already visible (0 CPU/recomposition overhead)
                  if (latestAreControlsVisible || latestIsAnyOverlayOpen || latestIsPlayerReleased) {
                    return@setOnHoverListener false
                  }
                  if (lastHoverX < 0f || lastHoverY < 0f) {
                    lastHoverX = ev.x
                    lastHoverY = ev.y
                    return@setOnHoverListener false
                  }
                  val dx = ev.x - lastHoverX
                  val dy = ev.y - lastHoverY
                  val distSq = dx * dx + dy * dy
                  val nowElapsed = android.os.SystemClock.elapsedRealtime()
                  if (distSq >= (24f * 24f) && (nowElapsed - lastHoverTriggerElapsedMs) >= 600L) {
                    lastHoverX = ev.x
                    lastHoverY = ev.y
                    lastHoverTriggerElapsedMs = nowElapsed
                    showControls(moveFocusToBar = false)
                  }
                }
              }
              false
            }
            addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
              val newW = right - left
              val newH = bottom - top
              val oldW = oldRight - oldLeft
              val oldH = oldBottom - oldTop
              if (newW > 0 && newH > 0 && (newW != oldW || newH != oldH)) {
                (v as? PlayerView)?.post {
                  applyResizeModeToPlayerView(
                    view = v,
                    mode = latestActiveResizeMode,
                    fullscreen = latestIsFullscreen,
                    logChange = false
                  )
                }
              }
            }
            setControllerVisibilityListener(
              PlayerView.ControllerVisibilityListener { visibility ->
                val visibleNow = (visibility == View.VISIBLE)
                // Infinite-loop guard: update state ONLY if visibility actually differs
                if (visibleNow != latestAreControlsVisible) {
                  areControlsVisible = visibleNow
                }
                if (visibleNow) {
                  hookPlayerViewGearButton(this)
                }
              }
            )
            applyCaptionStyleToPlayerView(this, subtitleStyle)
            applyResizeModeToPlayerView(
              view = this,
              mode = latestActiveResizeMode,
              fullscreen = latestIsFullscreen,
              logChange = false
            )
            post {
              hookPlayerViewGearButton(this)
              if (latestAreControlsVisible && !latestIsAnyOverlayOpen && !isControllerFullyVisible) {
                showController()
              }
            }
          }
          container.addView(inflated)
          container
        },
        update = { container ->
          val view = container.getChildAt(0) as? PlayerView ?: return@AndroidView
          if (!isPlayerReleased) {
            playerViewRef = view
            if (view.player != player) {
              view.player = player
            }
            val blockBackgroundFocus = isAnyOverlaySheetOrMenuOpen
            view.descendantFocusability = if (blockBackgroundFocus) {
              ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
              ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            view.isFocusable = !blockBackgroundFocus
            view.isFocusableInTouchMode = !blockBackgroundFocus
            val shouldShow = areControlsVisible && !isAnyOverlaySheetOrMenuOpen
            if (shouldShow && !view.isControllerFullyVisible) {
              try { view.showController() } catch (_: Throwable) {}
            } else if (!shouldShow && view.isControllerFullyVisible) {
              try { view.hideController() } catch (_: Throwable) {}
            }
            applyResizeModeToPlayerView(
              view = view,
              mode = activeResizeMode,
              fullscreen = isFullscreen,
              logChange = false
            )
            applyCaptionStyleToPlayerView(view, subtitleStyle)
            hookPlayerViewGearButton(view)
          }
        },
        onRelease = { container ->
          val view = container.getChildAt(0) as? PlayerView
          if (view != null) {
            try {
              view.setOnTouchListener(null)
              view.setOnHoverListener(null)
              view.videoSurfaceView?.visibility = View.GONE
              hideSurfaceViewsRecursively(view)
              view.visibility = View.GONE
              view.player = null
            } catch (_: Throwable) {}
            if (playerViewRef === view) {
              playerViewRef = null
            }
          }
        },
        modifier = Modifier.fillMaxSize()
      )

      // Synchronized Live Custom Subtitle Overlay (renders activeSubtitle.parsedCues with user's exact Color, Background, and Font Size!)
      ActiveSubtitleCueOverlay(
        activeSubtitle = activeSubtitle,
        currentPositionMs = currentPlaybackPosMs,
        subtitleStyle = subtitleStyle,
        isControllerVisible = areControlsVisible,
        modifier = Modifier.align(Alignment.BottomCenter)
      )

      // Isolated TOP-EDGE Top-of-Hour Arabic News Bulletin (NEVER bottom, NEVER blocks subtitles, focusable = false)
      if (newsTickerRepository != null) {
        PlayerHourlyNewsBulletin(
          repository = newsTickerRepository,
          isTvMode = isTvMode,
          areControlsVisible = areControlsVisible,
          modifier = Modifier.align(Alignment.TopCenter)
        )
      }

      // =========================================================================
      // AUTO-PLAY NEXT EPISODE COUNTDOWN BANNER (Bottom-End, D-Pad & Touch Ready)
      // =========================================================================
      AnimatedVisibility(
        visible = showNextEpisodeCountdown && !nextEpisodeTitle.isNullOrBlank() && !showGearSettingsMenu,
        enter = if (isLightweightMode) EnterTransition.None else fadeIn(),
        exit = if (isLightweightMode) ExitTransition.None else fadeOut(),
        modifier = Modifier
          .align(Alignment.BottomEnd)
          .padding(horizontal = 14.dp, vertical = if (areControlsVisible) 66.dp else 20.dp)
      ) {
        val nextEpPlayFocusRequester = remember { FocusRequester() }
        LaunchedEffect(showNextEpisodeCountdown, showGearSettingsMenu) {
          if (showNextEpisodeCountdown && !showGearSettingsMenu) {
            delay(80L)
            requestFocusSafely(nextEpPlayFocusRequester)
          }
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
          Surface(
            color = AppColors.Surface,
            shape = AppRadius.CardShape,
            border = BorderStroke(1.dp, AppColors.Accent),
            modifier = Modifier
              .widthIn(min = 270.dp, max = 370.dp)
              .focusGroup()
              .testTag("exo_next_episode_countdown_card")
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                Icon(
                  imageVector = AppIcons.SkipNext,
                  contentDescription = null,
                  tint = AppColors.Accent,
                  modifier = Modifier.size(18.dp)
                )
                Text(
                  text = "التالية خلال ${nextEpisodeCountdownSec}ث".toWesternDigits(),
                  color = AppColors.Accent,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Bold
                )
              }

              Text(
                text = (nextEpisodeTitle ?: "الحلقة التالية").toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )

              LinearProgressIndicator(
                progress = { ((5 - nextEpisodeCountdownSec).coerceIn(0, 5)) / 5f },
                color = AppColors.Accent,
                trackColor = AppColors.SurfaceAlt,
                modifier = Modifier
                  .fillMaxWidth()
                  .height(4.dp)
                  .clip(AppRadius.PillShape)
              )

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                AppPrimaryButton(
                  text = "تشغيل",
                  icon = AppIcons.SkipNext,
                  onClick = {
                    hasTriggeredAutoNext = true
                    showNextEpisodeCountdown = false
                    onPlayNextEpisode()
                  },
                  modifier = Modifier
                    .weight(1f)
                    .focusRequester(nextEpPlayFocusRequester),
                  testTag = "btn_play_next_episode_now"
                )

                AppOutlineButton(
                  text = "إلغاء",
                  onClick = {
                    userCancelledNextEpisode = true
                    showNextEpisodeCountdown = false
                  },
                  testTag = "btn_cancel_next_episode_countdown"
                )
              }
            }
          }
        }
      }
    } else if (showStallRetryUi) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
      ) {
        Text(
          text = if (latestUserSelectedServerManually) {
            "السيرفر الذي اخترته لم يبدأ — يمكنك إعادة المحاولة أو اختيار سيرفر آخر"
          } else {
            "تعذر بدء التشغيل — يمكنك إعادة المحاولة أو اختيار سيرفر آخر"
          },
          color = Color.White,
          fontSize = 15.sp,
          fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Button(
            onClick = {
              showStallRetryUi = false
              retryAttempt += 1
            },
            colors = ButtonDefaults.buttonColors(
              containerColor = CinemaPrimary,
              contentColor = Color.White
            )
          ) {
            Text("إعادة المحاولة")
          }
          if (availableServers.isNotEmpty()) {
            Button(
              onClick = {
                activeGearInitialCategory = PlayerGearCategory.SERVER_AND_PORTAL
                showGearSettingsMenu = true
              },
              colors = ButtonDefaults.buttonColors(
                containerColor = CinemaSurface,
                contentColor = Color.White
              ),
              border = BorderStroke(1.dp, CinemaBorder)
            ) {
              Text("اختيار سيرفر")
            }
          }
        }
      }
    } else if (!isOfflineErrorVisible) {
      // Primary Player Extraction State
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
      ) {
        CircularProgressIndicator(
          color = CinemaPrimary,
          strokeWidth = 3.dp,
          modifier = Modifier.size(44.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
          text = "جاري تشغيل البث...",
          color = Color.White,
          fontSize = 16.sp,
          fontWeight = FontWeight.ExtraBold
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
          text = title.ifBlank { "Asser TV" },
          color = CinemaAccent,
          fontSize = 14.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (allowWebFallbackSwitch) {
          Spacer(modifier = Modifier.height(16.dp))
          val fallbackBtnInteraction = remember { MutableInteractionSource() }
          val isFallbackBtnFocused by fallbackBtnInteraction.collectIsFocusedAsState()
          Button(
            onClick = onFallbackToWebPlayer,
            interactionSource = fallbackBtnInteraction,
            colors = ButtonDefaults.buttonColors(
              containerColor = if (isFallbackBtnFocused) AppColors.SurfaceAlt else CinemaSurface,
              contentColor = Color.White
            ),
            border = BorderStroke(
              width = if (isFallbackBtnFocused) 2.5.dp else 1.dp,
              color = if (isFallbackBtnFocused) AppColors.AccentFocus else CinemaBorder
            ),
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            modifier = Modifier.heightIn(min = 44.dp)
          ) {
            Icon(
              imageVector = Icons.Default.Web,
              contentDescription = null,
              tint = CinemaAccent,
              modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "مشغل السيرفر",
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold
            )
          }
        }
      }
    }

    // Coordinated Top Overlay Bar driven by the SINGLE areControlsVisible state.
    // When controls auto-hide during playback, ONLY the pinned clock remains visible.
    val cleanDisplayTitle = title.trim().takeIf {
      it.isNotBlank() && !it.equals("Asser TV", ignoreCase = true)
    } ?: ""
    val showTopControlsBar = videoUrl.isNotBlank() && areControlsVisible && !isAnyOverlaySheetOrMenuOpen
    val showTopTitlePill = cleanDisplayTitle.isNotBlank() &&
      (areControlsVisible || videoUrl.isBlank()) &&
      !isAnyOverlaySheetOrMenuOpen
    val showTopEpisodesButton = isSeriesContent && onOpenEpisodesSheet != null && showTopControlsBar
    val hasNextEpisode = !nextEpisodeTitle.isNullOrBlank()

    val renderedTopButtons = remember(hasNextEpisode, isSeriesContent, onOpenEpisodesSheet != null) {
      buildList {
        add("back")
        if (isSeriesContent && onOpenEpisodesSheet != null) add("episodes")
        if (hasNextEpisode) add("next_episode")
        add("settings")
      }
    }
    LaunchedEffect(videoUrl, hasNextEpisode, isSeriesContent, onOpenEpisodesSheet != null) {
      AppDiagnosticsLogger.log(
        "PlayerBar",
        "[PLAYER_BAR] exo_top rendered buttons=${renderedTopButtons.joinToString(", ")}"
      )
    }

    BoxWithConstraints(
      modifier = Modifier
        .align(Alignment.TopCenter)
        .fillMaxWidth()
        .then(if (!isTvMode && !isFullscreen) Modifier.statusBarsPadding() else Modifier)
        .then(
          if (showTopControlsBar || showTopTitlePill) {
            Modifier
              .background(AppColors.TopBarBg)
              .border(BorderStroke(0.5.dp, AppColors.Border))
          } else {
            Modifier
          }
        )
    ) {
      val canFitTitleAlongsideControls = isFullscreen || videoUrl.isBlank() || maxWidth >= 480.dp

      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(
              horizontal = if (isFullscreen) 14.dp else 10.dp,
              vertical = if (isFullscreen) 7.dp else 5.dp
            ),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            if (showTopControlsBar || videoUrl.isBlank()) {
              PlayerToolbarCapsuleButton(
                icon = AppIcons.ArrowLeft,
                contentDescription = "رجوع",
                onClick = {
                  persistPlaybackProgressNow(sendTraktPauseScrobble = true)
                  onDismiss()
                },
                modifier = Modifier.focusRequester(exoTopFirstFocusRequester),
                testTag = "btn_player_top_back"
              )
            }

            if (canFitTitleAlongsideControls && showTopTitlePill) {
              Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  modifier = Modifier
                    .height(36.dp)
                    .background(AppColors.ToolbarButtonBg, AppRadius.CapsuleShape)
                    .border(1.dp, AppColors.Border, AppRadius.CapsuleShape)
                    .padding(horizontal = 12.dp)
                    .testTag("exo_top_left_episode_title_container")
                ) {
                  Box(
                    modifier = Modifier
                      .size(7.dp)
                      .clip(CircleShape)
                      .background(if (isPlayerPaused) AppColors.TextSecondary else AppColors.Accent)
                  )
                  Spacer(modifier = Modifier.width(8.dp))
                  Text(
                    text = cleanDisplayTitle.toWesternDigits(),
                    color = AppColors.TextPrimary,
                    fontSize = if (isFullscreen) 14.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("exo_top_left_episode_title")
                  )
                }
              }
            } else if (!showTopControlsBar) {
              Spacer(modifier = Modifier.weight(1f))
            }

            if (showTopControlsBar) {
              val isTelevisionUiMode = remember(context) {
                try {
                  val uiModeManager = context.getSystemService(android.content.Context.UI_MODE_SERVICE) as? android.app.UiModeManager
                  uiModeManager?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
                } catch (_: Throwable) {
                  false
                }
              }
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                modifier = Modifier
                  .then(if (!canFitTitleAlongsideControls) Modifier.weight(1f) else Modifier)
                  .horizontalScroll(rememberScrollState())
                  .testTag("exo_top_end_controls")
              ) {
                // 1. الحلقات (Series ONLY — hidden for movies)
                if (showTopEpisodesButton && onOpenEpisodesSheet != null) {
                  PlayerToolbarCapsuleButton(
                    icon = AppIcons.ListEpisodes,
                    contentDescription = "الحلقات",
                    label = "الحلقات",
                    onClick = {
                      showGearSettingsMenu = false
                      onOpenEpisodesSheet()
                    },
                    testTag = "btn_player_open_episodes_sheet"
                  )
                }

                // Restored phone-only fullscreen toggle next to the episodes button (decided strictly by UI mode).
                if (!isTelevisionUiMode) {
                  PlayerToolbarCapsuleButton(
                    icon = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    contentDescription = if (isFullscreen) "إنهاء ملء الشاشة" else "ملء الشاشة",
                    isActive = isFullscreen,
                    onClick = {
                      controllerAutoHideResetNonce += 1
                      showGearSettingsMenu = false
                      onToggleFullscreen()
                    },
                    testTag = "btn_player_top_fullscreen"
                  )
                }

                // 2. التالية (Shown ONLY when a next episode exists)
                if (hasNextEpisode) {
                  PlayerToolbarCapsuleButton(
                    icon = AppIcons.SkipNext,
                    contentDescription = "الحلقة التالية",
                    label = "التالية",
                    onClick = {
                      controllerAutoHideResetNonce += 1
                      showGearSettingsMenu = false
                      if (!hasAutoMarkedWatched) {
                        hasAutoMarkedWatched = true
                        latestOnAutoMarkWatched()
                      }
                      onPlayNextEpisode()
                    },
                    testTag = "btn_player_top_next_episode"
                  )
                }

                // 3. الإعدادات / الترس (ONE single unified entry point)
                PlayerToolbarCapsuleButton(
                  icon = AppIcons.Settings,
                  contentDescription = "إعدادات المشغل",
                  isActive = showGearSettingsMenu,
                  onClick = {
                    activeGearInitialCategory = null
                    showGearSettingsMenu = true
                  },
                  modifier = Modifier.focusRequester(exoTopGearFocusRequester),
                  testTag = "btn_player_top_settings"
                )
              }
            }
          }

          LaunchedEffect(Unit) {
            AppDiagnosticsLogger.log("PlayerBar", "[PLAYER_BAR] clock_pinned=true")
          }
          PlayerOsClockOverlay(
            modifier = Modifier.testTag("player_os_clock_overlay")
          )
        }
      }
    }

    // Center temporary HUD pill showing exact active Fit / Fill / Stretch / Zoom / Speed mode
    AnimatedVisibility(
      visible = !resizeHudMessage.isNullOrBlank() && !showGearSettingsMenu && !isOfflineErrorVisible,
      enter = if (isLightweightMode) EnterTransition.None else fadeIn(),
      exit = if (isLightweightMode) ExitTransition.None else fadeOut(),
      modifier = Modifier.align(Alignment.Center)
    ) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Accent),
        modifier = Modifier.testTag("exo_resize_mode_hud_pill")
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = AppIcons.AspectRatio,
            contentDescription = null,
            tint = AppColors.Accent,
            modifier = Modifier.size(20.dp)
          )
          Text(
            text = (resizeHudMessage ?: "").toWesternDigits(),
            color = AppColors.TextPrimary,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Bold
          )
        }
      }
    }

    // =========================================================================
    // SINGLE UNIFIED GEAR SETTINGS MENU (SHARED ACROSS EXOPLAYER & WEBVIEW)
    // =========================================================================
    if (showGearSettingsMenu) {
      PlayerGearPanel(
        activePortal = activePortal,
        activeServerName = activeServerName,
        activeSourceLabel = activeSourceLabel,
        availablePortals = availablePortals,
        availableServers = availableServers,
        onSwitchPortal = onSwitchPortal,
        selectedQualityId = selectedQuality,
        qualityBadgeLabel = activeQualityShortBadge,
        availableQualities = effectiveQualityList,
        onSelectQuality = { qOpt ->
          cancelFirstFrameWatchdog(bumpGeneration = true)
          recoveryForcedHeight = null
          failedTrackHeights.clear()
          pendingAltTrackTargetHeight = 0
          applyQualityToTrackSelector(qOpt.id)
          onSelectQualityOption(qOpt)
        },
        activeSubtitle = activeSubtitle,
        subtitleStyle = subtitleStyle,
        onUpdateSubtitleStyle = onUpdateSubtitleStyle,
        embeddedSubtitleTracks = embeddedSubtitleTracks,
        onSelectEmbeddedSubtitleTrack = { trackOpt -> selectEmbeddedSubtitleTrack(trackOpt) },
        onClearActiveSubtitle = onClearActiveSubtitle,
        onOpenSubtitlesSearch = onOpenSubtitles,
        isClearSubtitleOnEpisodeChange = isClearSubtitleOnEpisodeChange,
        onToggleClearSubtitleOnEpisodeChange = onToggleClearSubtitleOnEpisodeChange,
        activeResizeMode = activeResizeMode,
        onSelectResizeMode = { modeId -> selectResizeModeAndPersist(modeId, showHud = true) },
        isTvMode = isTvMode,
        isFullscreen = isFullscreen,
        onToggleFullscreen = if (!isTvMode) {
          { onToggleFullscreen() }
        } else {
          null
        },
        audioTracks = embeddedAudioTracks,
        onSelectAudioTrack = { trackOpt -> selectEmbeddedAudioTrack(trackOpt) },
        audioBoostPercent = currentAudioBoostPercent,
        activeDspEngineLabel = activeAudioDspLabel,
        onAudioBoostChanged = { pct ->
          val clamped = CleanAudioBoostMath.clampBoostPercent(pct)
          currentAudioBoostPercent = clamped
          if (clamped > 0) preMuteAudioBoostPercent = clamped
          onAudioBoostChanged(clamped)
        },
        playbackSpeed = currentPlaybackSpeed,
        isPlaybackSpeedSupported = isPlaybackSpeedSupported,
        onSelectPlaybackSpeed = { speed -> selectPlaybackSpeedSafe(speed) },
        modeToggleLabel = if (allowWebFallbackSwitch) "التبديل إلى مشغل السيرفر" else null,
        modeToggleBadge = if (allowWebFallbackSwitch) "WebView" else null,
        onModeToggleClick = if (allowWebFallbackSwitch) onFallbackToWebPlayer else null,
        isFavorite = if (onToggleFavorite != null) isFavorite else null,
        onToggleFavorite = onToggleFavorite,
        isCurrentEpisodeWatched = if (contentKey.isNotBlank() || title.isNotBlank()) {
          isCurrentEpisodeWatched || hasAutoMarkedWatched
        } else {
          null
        },
        onToggleWatchedManual = if (contentKey.isNotBlank() || title.isNotBlank()) {
          {
            onToggleWatchedManual()
            resizeHudMessage = if (!isCurrentEpisodeWatched) "✓ تمت المشاهدة" else "تم إلغاء المشاهدة"
            resizeHudNonce += 1
          }
        } else {
          null
        },
        isAutoPlayNextEnabled = if (isSeriesContent) isAutoPlayNextEnabled else null,
        onToggleAutoPlayNext = if (isSeriesContent) onToggleAutoPlayNext else null,
        onCastToTv = if (onCastToTv != null && videoUrl.isNotBlank()) {
          {
            val pos = try { player.currentPosition.coerceAtLeast(0L) } catch (_: Throwable) { currentPlaybackPosMs }
            val playing = try { player.isPlaying } catch (_: Throwable) { isPlayerActivelyPlaying }
            val heightNow = currentActiveVideoHeight.takeIf { it > 0 } ?: 0
            onCastToTv(pos, playing, heightNow)
          }
        } else {
          null
        },
        onOpenDiagnostics = onOpenDiagnostics,
        initialCategory = activeGearInitialCategory,
        onDismiss = {
          showGearSettingsMenu = false
          activeGearInitialCategory = null
        }
      )
    }

    // =========================================================================
    // ANDROID 7-SAFE OFFLINE OVERLAY (NEVER HANGS IN FAILOVER OR PAGE_MODE)
    // =========================================================================
    if (isOfflineErrorVisible) {
      PlayerOfflineOverlay(
        onRetryOfflinePlayback = onRetryOfflinePlayback,
        onDismiss = onDismiss
      )
    }
    // =========================================================================
    // CROSS-SOURCE RESUME PLAYBACK OVERLAY (D-Pad / TV Remote Friendly + 10s Auto-Resume)
    // =========================================================================
    if (isResumeDialogVisible) {
      val formattedTime = remember(effectiveResumePositionMs) {
        formatPlaybackTimestampMs(effectiveResumePositionMs)
      }

      val resumeInteraction = remember { MutableInteractionSource() }
      val isResumeFocused by resumeInteraction.collectIsFocusedAsState()
      val startOverInteraction = remember { MutableInteractionSource() }
      val isStartOverFocused by startOverInteraction.collectIsFocusedAsState()

      TvOverlayFocusTrap(
        initialFocusRequester = resumeButtonFocusRequester,
        fallbackFocusRequester = resumeButtonFocusRequester,
        modifier = Modifier
          .fillMaxSize()
          .background(Color.Black.copy(alpha = 0.82f))
          .pointerInput(Unit) {
            detectTapGestures(onTap = {})
          },
        contentAlignment = Alignment.Center
      ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
          Surface(
            color = AppColors.Surface,
            shape = AppRadius.CardShape,
            border = BorderStroke(1.dp, AppColors.Accent),
            modifier = Modifier
              .fillMaxWidth(0.92f)
              .widthIn(max = 490.dp)
              .padding(12.dp)
              .testTag("resume_playback_prompt_card")
          ) {
            Column(
              modifier = Modifier.padding(20.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Icon(
                  imageVector = Icons.Default.History,
                  contentDescription = null,
                  tint = CinemaAccent,
                  modifier = Modifier.size(24.dp)
                )
                Text(
                  text = "استكمال المشاهدة",
                  color = CinemaAccent,
                  fontSize = 18.sp,
                  fontWeight = FontWeight.ExtraBold
                )
              }

              Text(
                text = if (resumeFromTraktSync) {
                  "توقفت عند $formattedTime (متزامن عبر Trakt)"
                } else {
                  "توقفت عند $formattedTime"
                },
                color = Color.White,
                fontSize = 16.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
              )

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                // Auto-focused primary Resume button with live 10s countdown
                Surface(
                  onClick = { triggerResumeFromSavedPosition(isAuto = false) },
                  interactionSource = resumeInteraction,
                  color = if (isResumeFocused) CinemaAccent else CinemaSuccess,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(
                    width = if (isResumeFocused) 3.dp else 1.5.dp,
                    color = if (isResumeFocused) Color.White else CinemaSuccess
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .focusRequester(resumeButtonFocusRequester)
                    .focusProperties {
                      up = resumeButtonFocusRequester
                      down = resumeButtonFocusRequester
                      left = startOverButtonFocusRequester
                      right = resumeButtonFocusRequester
                    }
                    .testTag("btn_resume_playback")
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Icon(
                      imageVector = Icons.Default.PlayArrow,
                      contentDescription = "استكمال",
                      tint = Color.Black,
                      modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                      text = formatResumeCountdownButtonLabel(resumeCountdownSeconds),
                      color = Color.Black,
                      fontSize = 15.sp,
                      fontWeight = FontWeight.ExtraBold,
                      maxLines = 1,
                      softWrap = false
                    )
                  }
                }

                // Secondary Start Over button
                Surface(
                  onClick = { triggerStartOverFromBeginning() },
                  interactionSource = startOverInteraction,
                  color = if (isStartOverFocused) ClipboxWhite else CinemaSurfaceVariant,
                  shape = RoundedCornerShape(10.dp),
                  border = BorderStroke(
                    width = if (isStartOverFocused) 3.dp else 1.dp,
                    color = if (isStartOverFocused) CinemaAccent else CinemaBorder
                  ),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .focusRequester(startOverButtonFocusRequester)
                    .focusProperties {
                      up = startOverButtonFocusRequester
                      down = startOverButtonFocusRequester
                      left = startOverButtonFocusRequester
                      right = resumeButtonFocusRequester
                    }
                    .testTag("btn_start_over_playback")
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Icon(
                      imageVector = Icons.Default.Replay,
                      contentDescription = "من البداية",
                      tint = if (isStartOverFocused) Color.Black else Color.White,
                      modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                      text = "من البداية",
                      color = if (isStartOverFocused) Color.Black else Color.White,
                      fontSize = 15.sp,
                      fontWeight = FontWeight.Bold,
                      maxLines = 1,
                      softWrap = false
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

/**
 * Live Synchronized Subtitle Cue Overlay that renders active `ParsedSubtitleCue` items
 * on top of either `NativeTvExoPlayer` or `WebViewPlayerBox` using the user's chosen
 * Text Color, Background Color/Opacity, Font Size (up to 60sp for TV), and Timing Sync Offset.
 */
@Composable
fun ActiveSubtitleCueOverlay(
  activeSubtitle: SubtitleItem?,
  currentPositionMs: Long,
  subtitleStyle: SubtitleStyleConfig,
  isControllerVisible: Boolean = false,
  modifier: Modifier = Modifier
) {
  if (activeSubtitle == null || activeSubtitle.parsedCues.isEmpty()) return

  val effectiveTimeMs = (currentPositionMs - subtitleStyle.syncOffsetMs).coerceAtLeast(0L)
  val matchingCueText = remember(activeSubtitle, effectiveTimeMs / 150L) {
    activeSubtitle.parsedCues
      .filter { effectiveTimeMs in it.startMs..it.endMs }
      .joinToString("\n") { it.text }
  }

  if (matchingCueText.isNotBlank()) {
    val safeFontSizeSp = subtitleStyle.fontSizeSp.coerceIn(12f, 60f)
    val extraBottomSafeMargin = if (safeFontSizeSp >= 40f) 14 else 6
    val bottomPad = if (isControllerVisible) {
      (subtitleStyle.bottomOffsetDp + 48 + extraBottomSafeMargin).dp
    } else {
      (subtitleStyle.bottomOffsetDp + extraBottomSafeMargin).dp
    }
    val baseDensity = LocalDensity.current
    val unboostedSubtitleDensity = remember(baseDensity.density) {
      Density(density = baseDensity.density, fontScale = 1f)
    }
    CompositionLocalProvider(
      LocalLayoutDirection provides LayoutDirection.Rtl,
      LocalDensity provides unboostedSubtitleDensity
    ) {
      Box(
        modifier = modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = bottomPad),
        contentAlignment = Alignment.BottomCenter
      ) {
        Box(
          modifier = Modifier
            .background(
              color = Color(subtitleStyle.backgroundColorArgb),
              shape = RoundedCornerShape(10.dp)
            )
            .padding(
              horizontal = if (safeFontSizeSp >= 36f) 18.dp else 14.dp,
              vertical = if (safeFontSizeSp >= 36f) 8.dp else 6.dp
            )
        ) {
          val cueShadow = when (subtitleStyle.edgeStyle) {
            SubtitleEdgeStyle.DROP_SHADOW -> Shadow(
              color = Color.Black,
              offset = Offset(2.5f, 2.5f),
              blurRadius = 8f
            )
            SubtitleEdgeStyle.OUTLINE -> Shadow(
              color = Color.Black,
              offset = Offset(0f, 0f),
              blurRadius = 14f
            )
            SubtitleEdgeStyle.NONE -> Shadow.None
          }
          Text(
            text = matchingCueText,
            color = Color(subtitleStyle.textColorArgb),
            fontSize = safeFontSizeSp.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            lineHeight = (safeFontSizeSp * 1.32f).sp,
            style = TextStyle(shadow = cueShadow)
          )
        }
      }
    }
  }
}

@Composable
private fun PlayerCompactSquareBtn(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  tint: Color,
  contentDescription: String,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = if (isFocused) CinemaFocusGlow else CinemaSurface,
    shape = RoundedCornerShape(8.dp),
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) Color.White else CinemaBorder
    ),
    modifier = Modifier
      .size(38.dp)
      .testTag(testTag)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = if (isFocused) Color.Black else tint,
        modifier = Modifier.size(18.dp)
      )
    }
  }
}
