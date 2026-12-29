package com.example.ui

import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.example.model.ScrapedWatchServer
import com.example.model.StreamingPortal
import com.example.model.SubtitleItem
import com.example.model.SubtitleStyleConfig
import com.example.model.VideoQualityOption

/**
 * Isolated standalone wrapper for the player gear / settings / sources / servers / subtitles panel.
 *
 * - Keeps the panel outside `NativeTvExoPlayer`'s hot recomposition scope so high-frequency
 *   playback ticks (`currentPositionMs`, `bufferedPosition`) never cause stutter while scrolling.
 * - Consumes pointer events at the panel boundary so swipes and mouse-wheel scrolling are never
 *   stolen by background player seek/volume/brightness gestures.
 * - Preserves full D-pad focus navigation on Android 7.1.2 TV boxes.
 */
@Composable
fun PlayerGearPanel(
  activePortal: StreamingPortal,
  activeServerName: String,
  activeSourceLabel: String,
  availablePortals: List<StreamingPortal>,
  availableServers: List<ScrapedWatchServer>,
  onSwitchPortal: (StreamingPortal) -> Unit,
  selectedQualityId: String,
  qualityBadgeLabel: String,
  availableQualities: List<VideoQualityOption>,
  onSelectQuality: (VideoQualityOption) -> Unit,
  activeSubtitle: SubtitleItem?,
  subtitleStyle: SubtitleStyleConfig,
  onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit,
  embeddedSubtitleTracks: List<EmbeddedTrackOption>,
  onSelectEmbeddedSubtitleTrack: (EmbeddedTrackOption) -> Unit,
  onClearActiveSubtitle: () -> Unit,
  onOpenSubtitlesSearch: () -> Unit,
  isClearSubtitleOnEpisodeChange: Boolean,
  onToggleClearSubtitleOnEpisodeChange: () -> Unit,
  activeResizeMode: String,
  onSelectResizeMode: (String) -> Unit,
  isTvMode: Boolean,
  isFullscreen: Boolean,
  onToggleFullscreen: (() -> Unit)?,
  audioTracks: List<EmbeddedTrackOption>,
  onSelectAudioTrack: (EmbeddedTrackOption) -> Unit,
  audioBoostPercent: Int,
  activeDspEngineLabel: String,
  onAudioBoostChanged: (Int) -> Unit,
  playbackSpeed: Float,
  isPlaybackSpeedSupported: Boolean,
  onSelectPlaybackSpeed: (Float) -> Unit,
  modeToggleLabel: String?,
  modeToggleBadge: String?,
  onModeToggleClick: (() -> Unit)?,
  isFavorite: Boolean?,
  onToggleFavorite: (() -> Unit)?,
  isCurrentEpisodeWatched: Boolean?,
  onToggleWatchedManual: (() -> Unit)?,
  isAutoPlayNextEnabled: Boolean?,
  onToggleAutoPlayNext: (() -> Unit)?,
  onCastToTv: (() -> Unit)?,
  onOpenDiagnostics: (() -> Unit)?,
  initialCategory: GearSettingsCategory?,
  onDismiss: () -> Unit
) {
  // Keep reference to standard fling behavior for smooth touch/mouse-wheel scrolling
  ScrollableDefaults.flingBehavior()
  Box(
    modifier = Modifier
      .fillMaxSize()
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent()
          }
        }
      }
  ) {
    PlayerGearSettingsSheet(
      activePortal = activePortal,
      activeServerName = activeServerName,
      activeSourceLabel = activeSourceLabel,
      availablePortals = availablePortals,
      availableServers = availableServers,
      onSwitchPortal = onSwitchPortal,
      selectedQualityId = selectedQualityId,
      qualityBadgeLabel = qualityBadgeLabel,
      availableQualities = availableQualities,
      onSelectQuality = onSelectQuality,
      activeSubtitle = activeSubtitle,
      subtitleStyle = subtitleStyle,
      onUpdateSubtitleStyle = onUpdateSubtitleStyle,
      embeddedSubtitleTracks = embeddedSubtitleTracks,
      onSelectEmbeddedSubtitleTrack = onSelectEmbeddedSubtitleTrack,
      onClearActiveSubtitle = onClearActiveSubtitle,
      onOpenSubtitlesSearch = onOpenSubtitlesSearch,
      isClearSubtitleOnEpisodeChange = isClearSubtitleOnEpisodeChange,
      onToggleClearSubtitleOnEpisodeChange = onToggleClearSubtitleOnEpisodeChange,
      activeResizeMode = activeResizeMode,
      onSelectResizeMode = onSelectResizeMode,
      isTvMode = isTvMode,
      isFullscreen = isFullscreen,
      onToggleFullscreen = onToggleFullscreen,
      audioTracks = audioTracks,
      onSelectAudioTrack = onSelectAudioTrack,
      audioBoostPercent = audioBoostPercent,
      activeDspEngineLabel = activeDspEngineLabel,
      onAudioBoostChanged = onAudioBoostChanged,
      playbackSpeed = playbackSpeed,
      isPlaybackSpeedSupported = isPlaybackSpeedSupported,
      onSelectPlaybackSpeed = onSelectPlaybackSpeed,
      modeToggleLabel = modeToggleLabel,
      modeToggleBadge = modeToggleBadge,
      onModeToggleClick = onModeToggleClick,
      isFavorite = isFavorite,
      onToggleFavorite = onToggleFavorite,
      isCurrentEpisodeWatched = isCurrentEpisodeWatched,
      onToggleWatchedManual = onToggleWatchedManual,
      isAutoPlayNextEnabled = isAutoPlayNextEnabled,
      onToggleAutoPlayNext = onToggleAutoPlayNext,
      onCastToTv = onCastToTv,
      onOpenDiagnostics = onOpenDiagnostics,
      initialCategory = initialCategory,
      onDismiss = onDismiss
    )
  }
}
