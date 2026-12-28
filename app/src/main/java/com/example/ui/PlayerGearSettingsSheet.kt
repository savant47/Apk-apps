package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.CleanAudioBoostMath
import com.example.data.TmdbEmbedProvider
import com.example.data.TmdbEmbedProviders
import com.example.data.TvPreferencesRepository
import com.example.model.StreamingPortal
import com.example.model.SubtitleItem
import com.example.model.SubtitleStyleConfig
import com.example.model.VideoQualityOption
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

enum class PlayerGearCategory {
  SERVER_AND_PORTAL,
  QUALITY,
  SUBTITLES,
  DISPLAY_ASPECT,
  AUDIO,
  PLAYBACK_SPEED
}

data class PlayerGearServerOption(
  val id: String,
  val name: String,
  val isSelected: Boolean,
  val onSelect: () -> Unit
)

data class PlayerGearTrackOption(
  val id: String,
  val groupIndex: Int,
  val trackIndex: Int,
  val label: String,
  val isSelected: Boolean
)

fun formatPlaybackSpeedBadge(speed: Float): String {
  return when {
    kotlin.math.abs(speed - 0.75f) < 0.02f -> "0.75x"
    kotlin.math.abs(speed - 1.0f) < 0.02f -> "1x"
    kotlin.math.abs(speed - 1.25f) < 0.02f -> "1.25x"
    kotlin.math.abs(speed - 1.5f) < 0.02f -> "1.5x"
    kotlin.math.abs(speed - 2.0f) < 0.02f -> "2x"
    else -> "${String.format(java.util.Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')}x"
  }
}

fun resizeModeArabicTitle(mode: String): String {
  return when (TvPreferencesRepository.normalizeVideoResizeMode(mode)) {
    TvPreferencesRepository.RESIZE_MODE_FIT -> "ملاءمة (Fit)"
    TvPreferencesRepository.RESIZE_MODE_FILL -> "ملء (Fill)"
    TvPreferencesRepository.RESIZE_MODE_STRETCH -> "تمديد (Stretch)"
    TvPreferencesRepository.RESIZE_MODE_ZOOM -> "تكبير (Zoom)"
    else -> "ملاءمة (Fit)"
  }
}

/**
 * Single unified Gear / Settings menu shared across ExoPlayer (exo_top) and WebView fallback (webview_floating).
 * Categorized cleanly with live active subtitles/badges and zero duplicated controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerGearSettingsSheet(
  activePortal: StreamingPortal,
  activeServerName: String,
  activeSourceLabel: String? = null,
  availablePortals: List<StreamingPortal> = listOf(
    StreamingPortal.TOP_CINEMA,
    StreamingPortal.AKWAM,
    StreamingPortal.WATCH_SERIES
  ),
  tmdbId: Int = 0,
  tmdbIsMovie: Boolean = true,
  tmdbSeason: Int = 1,
  tmdbEpisode: Int = 1,
  activeTmdbProviderId: String = "",
  onSelectTmdbProvider: ((provider: TmdbEmbedProvider, embedUrl: String) -> Unit)? = null,
  availableServers: List<PlayerGearServerOption> = emptyList(),
  onSwitchPortal: ((StreamingPortal) -> Unit)? = null,
  selectedQualityId: String,
  qualityBadgeLabel: String,
  availableQualities: List<VideoQualityOption> = emptyList(),
  onSelectQuality: (VideoQualityOption) -> Unit,
  activeSubtitle: SubtitleItem? = null,
  subtitleStyle: SubtitleStyleConfig = SubtitleStyleConfig(),
  onUpdateSubtitleStyle: (SubtitleStyleConfig) -> Unit = {},
  embeddedSubtitleTracks: List<PlayerGearTrackOption> = emptyList(),
  onSelectEmbeddedSubtitleTrack: ((PlayerGearTrackOption?) -> Unit)? = null,
  onClearActiveSubtitle: (() -> Unit)? = null,
  onOpenSubtitlesSearch: () -> Unit,
  isClearSubtitleOnEpisodeChange: Boolean = true,
  onToggleClearSubtitleOnEpisodeChange: ((Boolean) -> Unit)? = null,
  activeResizeMode: String,
  onSelectResizeMode: (String) -> Unit,
  isTvMode: Boolean,
  isFullscreen: Boolean,
  onToggleFullscreen: (() -> Unit)? = null,
  audioTracks: List<PlayerGearTrackOption> = emptyList(),
  onSelectAudioTrack: ((PlayerGearTrackOption) -> Unit)? = null,
  audioBoostPercent: Int,
  activeDspEngineLabel: String = "صوت أصلي نقي",
  onAudioBoostChanged: (Int) -> Unit,
  playbackSpeed: Float = 1.0f,
  isPlaybackSpeedSupported: Boolean = true,
  onSelectPlaybackSpeed: (Float) -> Unit = {},
  // Mode toggle inside Server & Source (e.g. WebView Page Mode or Server Player fallback)
  modeToggleLabel: String? = null,
  modeToggleBadge: String? = null,
  onModeToggleClick: (() -> Unit)? = null,
  // Quick non-duplicating extras
  isFavorite: Boolean? = null,
  onToggleFavorite: (() -> Unit)? = null,
  isCurrentEpisodeWatched: Boolean? = null,
  onToggleWatchedManual: (() -> Unit)? = null,
  isAutoPlayNextEnabled: Boolean? = null,
  onToggleAutoPlayNext: ((Boolean) -> Unit)? = null,
  onCastToTv: (() -> Unit)? = null,
  onOpenDiagnostics: (() -> Unit)? = null,
  initialCategory: PlayerGearCategory? = null,
  onDismiss: () -> Unit
) {
  var activeCategory by remember(initialCategory) { mutableStateOf(initialCategory) }
  val firstItemFocusRequester = remember { FocusRequester() }
  val backOrCloseFocusRequester = remember { FocusRequester() }
  val subFirstFocusRequester = remember { FocusRequester() }

  val handleBack: () -> Unit = {
    if (activeCategory != null) {
      activeCategory = null
    } else {
      onDismiss()
    }
  }

  BackHandler(onBack = handleBack)

  LaunchedEffect(activeCategory) {
    delay(60L)
    if (activeCategory == null) {
      requestFocusSafely(firstItemFocusRequester, backOrCloseFocusRequester)
    } else {
      requestFocusSafely(subFirstFocusRequester, backOrCloseFocusRequester)
    }
  }

  val clampedBoost = CleanAudioBoostMath.clampBoostPercent(audioBoostPercent)
  val serverSummary = "${activePortal.displayNameArabic} • ${activeServerName.ifBlank { "تلقائي" }}"
  val subtitleSummary = when {
    activeSubtitle != null -> "مفعّلة • ${activeSubtitle.languageName} • ${subtitleStyle.fontSizeSp.toInt()}sp"
    embeddedSubtitleTracks.any { it.isSelected } -> {
      "مدمجة • ${embeddedSubtitleTracks.firstOrNull { it.isSelected }?.label.orEmpty()}"
    }
    else -> "متوقفة"
  }
  val aspectSummary = buildString {
    append(resizeModeArabicTitle(activeResizeMode))
    if (!isTvMode && isFullscreen) {
      append(" • ملء الشاشة")
    }
  }
  val selectedAudioTrackLabel = audioTracks.firstOrNull { it.isSelected }?.label.orEmpty()
  val audioSummary = if (selectedAudioTrackLabel.isNotBlank()) {
    "$selectedAudioTrackLabel • ${clampedBoost}%"
  } else {
    "${clampedBoost}%"
  }
  val speedSummary = if (isPlaybackSpeedSupported) formatPlaybackSpeedBadge(playbackSpeed) else "غير مدعومة"

  TvOverlayFocusTrap(
    initialFocusRequester = if (activeCategory == null) firstItemFocusRequester else subFirstFocusRequester,
    fallbackFocusRequester = backOrCloseFocusRequester,
    modifier = Modifier
      .fillMaxSize()
      .background(AppColors.Scrim)
      .pointerInput(Unit) {
        detectTapGestures(onTap = { onDismiss() })
      },
    contentAlignment = Alignment.CenterEnd
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp),
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .widthIn(min = 320.dp, max = 390.dp)
          .fillMaxWidth(0.90f)
          .fillMaxHeight()
          .padding(vertical = 6.dp)
          .pointerInput(Unit) {
            detectTapGestures(onTap = {})
          }
          .testTag("player_unified_gear_sheet")
      ) {
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
          // Header
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.weight(1f)
            ) {
              if (activeCategory != null) {
                PlayerToolbarCapsuleButton(
                  icon = AppIcons.ArrowRight,
                  contentDescription = "رجوع للإعدادات",
                  onClick = { activeCategory = null },
                  testTag = "btn_gear_sub_back"
                )
              } else {
                Icon(
                  imageVector = AppIcons.Settings,
                  contentDescription = null,
                  tint = AppColors.Accent,
                  modifier = Modifier.size(20.dp)
                )
              }
              Column {
                Text(
                  text = when (activeCategory) {
                    null -> "إعدادات التشغيل"
                    PlayerGearCategory.SERVER_AND_PORTAL -> "السيرفر والمصدر"
                    PlayerGearCategory.QUALITY -> "الجودة"
                    PlayerGearCategory.SUBTITLES -> "الترجمة"
                    PlayerGearCategory.DISPLAY_ASPECT -> "أبعاد الشاشة"
                    PlayerGearCategory.AUDIO -> "الصوت وتضخيم الصوت"
                    PlayerGearCategory.PLAYBACK_SPEED -> "سرعة التشغيل"
                  },
                  color = AppColors.TextPrimary,
                  fontSize = 16.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
                if (activeCategory == null) {
                  Text(
                    text = serverSummary.toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                  )
                }
              }
            }

            PlayerToolbarCapsuleButton(
              icon = AppIcons.Close,
              contentDescription = "إغلاق",
              onClick = onDismiss,
              modifier = Modifier.focusRequester(backOrCloseFocusRequester),
              testTag = "btn_close_unified_gear_sheet"
            )
          }

          Spacer(modifier = Modifier.height(8.dp))
          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
          Spacer(modifier = Modifier.height(8.dp))

          Column(
            modifier = Modifier
              .weight(1f)
              .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            when (activeCategory) {
              null -> {
                // ===============================================================
                // MAIN UNIFIED 6-CATEGORY HUB
                // ===============================================================
                AppListRow(
                  icon = AppIcons.Server,
                  title = "السيرفر والمصدر",
                  subtitle = serverSummary,
                  badgeText = activeSourceLabel?.takeIf { it.isNotBlank() } ?: activePortal.displayNameArabic,
                  isActive = true,
                  onClick = { activeCategory = PlayerGearCategory.SERVER_AND_PORTAL },
                  modifier = Modifier.focusRequester(firstItemFocusRequester),
                  testTag = "gear_cat_server_portal"
                )
                AppListRow(
                  icon = AppIcons.Sliders,
                  title = "الجودة",
                  subtitle = qualityBadgeLabel,
                  badgeText = qualityBadgeLabel,
                  onClick = { activeCategory = PlayerGearCategory.QUALITY },
                  testTag = "gear_cat_quality"
                )
                AppListRow(
                  icon = AppIcons.Subtitles,
                  title = "الترجمة",
                  subtitle = subtitleSummary,
                  badgeText = if (activeSubtitle != null || embeddedSubtitleTracks.any { it.isSelected }) "مفعّلة" else "متوقفة",
                  isActive = activeSubtitle != null || embeddedSubtitleTracks.any { it.isSelected },
                  onClick = { activeCategory = PlayerGearCategory.SUBTITLES },
                  testTag = "gear_cat_subtitles"
                )
                AppListRow(
                  icon = AppIcons.AspectRatio,
                  title = "أبعاد الشاشة",
                  subtitle = aspectSummary,
                  badgeText = resizeModeArabicTitle(activeResizeMode).substringBefore(" "),
                  onClick = { activeCategory = PlayerGearCategory.DISPLAY_ASPECT },
                  testTag = "gear_cat_aspect"
                )
                AppListRow(
                  icon = AppIcons.VolumeUp,
                  title = "الصوت وتضخيم الصوت",
                  subtitle = activeDspEngineLabel,
                  badgeText = "${clampedBoost}%",
                  isActive = clampedBoost > 100,
                  onClick = { activeCategory = PlayerGearCategory.AUDIO },
                  testTag = "gear_cat_audio"
                )
                AppListRow(
                  icon = AppIcons.Gauge,
                  title = "سرعة التشغيل",
                  subtitle = if (isPlaybackSpeedSupported) "ضبط سرعة العرض" else "غير مدعومة لهذا البث",
                  badgeText = speedSummary,
                  isActive = kotlin.math.abs(playbackSpeed - 1.0f) >= 0.05f,
                  showDivider = false,
                  onClick = {
                    if (isPlaybackSpeedSupported) {
                      activeCategory = PlayerGearCategory.PLAYBACK_SPEED
                    }
                  },
                  testTag = "gear_cat_speed"
                )

                // Compact Quick Actions Footer (non-duplicating)
                val hasExtras = onToggleFavorite != null ||
                  onToggleWatchedManual != null ||
                  onToggleAutoPlayNext != null ||
                  onCastToTv != null ||
                  onOpenDiagnostics != null
                if (hasExtras) {
                  Spacer(modifier = Modifier.height(4.dp))
                  HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                  Spacer(modifier = Modifier.height(4.dp))

                  FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    if (onToggleFavorite != null && isFavorite != null) {
                      GearQuickChip(
                        label = if (isFavorite) "في المفضلة" else "المفضلة",
                        isSelected = isFavorite,
                        onClick = onToggleFavorite,
                        testTag = "gear_quick_favorite"
                      )
                    }
                    if (onToggleWatchedManual != null && isCurrentEpisodeWatched != null) {
                      GearQuickChip(
                        label = if (isCurrentEpisodeWatched) "✓ تمت المشاهدة" else "تحديد كمشاهد",
                        isSelected = isCurrentEpisodeWatched,
                        onClick = onToggleWatchedManual,
                        testTag = "gear_quick_watched"
                      )
                    }
                    if (onToggleAutoPlayNext != null && isAutoPlayNextEnabled != null) {
                      GearQuickChip(
                        label = if (isAutoPlayNextEnabled) "التالية تلقائياً: مفعّل" else "التالية تلقائياً: متوقف",
                        isSelected = isAutoPlayNextEnabled,
                        onClick = { onToggleAutoPlayNext(!isAutoPlayNextEnabled) },
                        testTag = "gear_quick_auto_next"
                      )
                    }
                    if (onCastToTv != null) {
                      GearQuickChip(
                        label = "تشغيل على الشاشة",
                        isSelected = false,
                        onClick = {
                          onDismiss()
                          onCastToTv()
                        },
                        testTag = "gear_quick_cast"
                      )
                    }
                    if (onOpenDiagnostics != null) {
                      GearQuickChip(
                        label = "السجل",
                        isSelected = false,
                        onClick = {
                          onDismiss()
                          onOpenDiagnostics()
                        },
                        testTag = "gear_quick_diagnostics"
                      )
                    }
                  }
                }
              }

              // ===============================================================
              // 1. السيرفر والمصدر
              // ===============================================================
              PlayerGearCategory.SERVER_AND_PORTAL -> {
                if (onSwitchPortal != null && availablePortals.isNotEmpty()) {
                  Text(
                    text = "تبديل المصدر (البوابة)",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                  )
                  FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                  ) {
                    availablePortals.forEachIndexed { idx, portal ->
                      val isCurrent = portal == activePortal
                      GearQuickChip(
                        label = portal.displayNameArabic,
                        isSelected = isCurrent,
                        onClick = {
                          if (!isCurrent) {
                            onDismiss()
                            onSwitchPortal(portal)
                          }
                        },
                        modifier = if (idx == 0) Modifier.focusRequester(subFirstFocusRequester) else Modifier,
                        testTag = "gear_portal_${portal.id}"
                      )
                    }
                  }
                  Spacer(modifier = Modifier.height(4.dp))
                }

                Text(
                  text = "السيرفرات المتاحة (${availableServers.size})".toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Bold
                )
                if (availableServers.isNotEmpty()) {
                  availableServers.forEachIndexed { idx, srv ->
                    AppListRow(
                      icon = if (srv.isSelected) AppIcons.Check else AppIcons.Server,
                      title = srv.name,
                      isActive = srv.isSelected,
                      badgeText = if (srv.isSelected) "الحالي" else null,
                      showDivider = idx < availableServers.lastIndex,
                      onClick = {
                        onDismiss()
                        srv.onSelect()
                      },
                      modifier = if (onSwitchPortal == null && idx == 0) {
                        Modifier.focusRequester(subFirstFocusRequester)
                      } else {
                        Modifier
                      },
                      testTag = "gear_srv_${srv.id}"
                    )
                  }
                } else {
                  Text(
                    text = "لا توجد سيرفرات بديلة مسجلة حالياً",
                    color = AppColors.TextSecondary,
                    fontSize = 12.5.sp
                  )
                }

                if (onSelectTmdbProvider != null) {
                  val tmdbCtx = androidx.compose.ui.platform.LocalContext.current
                  val tmdbVer by TmdbEmbedProviders.stateVersion.collectAsState()
                  val enabledTmdbProviders = remember(tmdbVer, tmdbId, tmdbIsMovie, tmdbSeason, tmdbEpisode) {
                    TmdbEmbedProviders.getEnabledStates(
                      context = tmdbCtx,
                      tmdbId = tmdbId,
                      isMovie = tmdbIsMovie,
                      season = tmdbSeason.coerceAtLeast(1),
                      episode = tmdbEpisode.coerceAtLeast(1)
                    )
                  }
                  if (enabledTmdbProviders.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                      text = if (tmdbId > 0) {
                        "مصادر TMDB المفعّلة (${enabledTmdbProviders.size})".toWesternDigits()
                      } else {
                        "مصادر TMDB المفعّلة (افتح من صفحة العمل لتحديد المعرّف)"
                      },
                      color = AppColors.TextSecondary,
                      fontSize = 12.sp,
                      fontWeight = FontWeight.Bold
                    )
                    enabledTmdbProviders.forEachIndexed { idx, st ->
                      val p = st.provider
                      val isCurrent = activeTmdbProviderId.isNotBlank() && activeTmdbProviderId == p.id
                      val failed = st.failedForCurrentEpisode
                      val subText = buildString {
                        append("نجاح: ${st.successCount}")
                        if (failed) append(" • فشل لهذه الحلقة")
                      }.toWesternDigits()
                      AppListRow(
                        icon = if (isCurrent) AppIcons.Check else AppIcons.Film,
                        title = p.displayName,
                        subtitle = subText,
                        isActive = isCurrent,
                        badgeText = when {
                          isCurrent -> "الحالي"
                          failed -> "فشل"
                          else -> null
                        },
                        showDivider = idx < enabledTmdbProviders.lastIndex,
                        onClick = {
                          if (tmdbId > 0) {
                            val builtUrl = p.buildUrl(
                              tmdbId = tmdbId,
                              isMovie = tmdbIsMovie,
                              season = tmdbSeason.coerceAtLeast(1),
                              episode = tmdbEpisode.coerceAtLeast(1)
                            )
                            if (builtUrl.isNotBlank()) {
                              onDismiss()
                              onSelectTmdbProvider(p, builtUrl)
                            }
                          }
                        },
                        testTag = "gear_tmdb_${p.id}"
                      )
                    }
                  }
                }

                if (!modeToggleLabel.isNullOrBlank() && onModeToggleClick != null) {
                  Spacer(modifier = Modifier.height(4.dp))
                  HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
                  Spacer(modifier = Modifier.height(4.dp))
                  AppListRow(
                    icon = AppIcons.Globe,
                    title = modeToggleLabel,
                    badgeText = modeToggleBadge,
                    showDivider = false,
                    onClick = {
                      onDismiss()
                      onModeToggleClick()
                    },
                    testTag = "gear_srv_mode_toggle"
                  )
                }
              }

              // ===============================================================
              // 2. الجودة
              // ===============================================================
              PlayerGearCategory.QUALITY -> {
                val normSelected = TvPreferencesRepository.normalizeQualityId(selectedQualityId)
                availableQualities.forEachIndexed { idx, qOpt ->
                  val isSelected = normSelected == qOpt.id ||
                    (normSelected == TvPreferencesRepository.QUALITY_AUTO && qOpt.isAuto) ||
                    (qOpt.height > 0 && normSelected == qOpt.height.toString())
                  AppListRow(
                    icon = if (isSelected) AppIcons.Check else AppIcons.Sliders,
                    title = qOpt.label,
                    isActive = isSelected,
                    badgeText = if (isSelected) "مفعّل" else null,
                    showDivider = idx < availableQualities.lastIndex,
                    onClick = {
                      onSelectQuality(qOpt)
                      activeCategory = null
                    },
                    modifier = if (idx == 0) Modifier.focusRequester(subFirstFocusRequester) else Modifier,
                    testTag = "gear_quality_${qOpt.id}"
                  )
                }
              }

              // ===============================================================
              // 3. الترجمة
              // ===============================================================
              PlayerGearCategory.SUBTITLES -> {
                AppListRow(
                  icon = AppIcons.Search,
                  title = "بحث واختيار ترجمة (CC)",
                  subtitle = activeSubtitle?.releaseName ?: "فتح قائمة الترجمات المتاحة",
                  isActive = activeSubtitle != null,
                  onClick = {
                    onDismiss()
                    onOpenSubtitlesSearch()
                  },
                  modifier = Modifier.focusRequester(subFirstFocusRequester),
                  testTag = "gear_sub_open_search"
                )

                if ((activeSubtitle != null && onClearActiveSubtitle != null) ||
                  (embeddedSubtitleTracks.any { it.isSelected } && onSelectEmbeddedSubtitleTrack != null)
                ) {
                  AppListRow(
                    icon = AppIcons.Close,
                    title = "إيقاف الترجمة",
                    iconTint = AppColors.Danger,
                    onClick = {
                      onClearActiveSubtitle?.invoke()
                      onSelectEmbeddedSubtitleTrack?.invoke(null)
                      activeCategory = null
                    },
                    testTag = "gear_sub_turn_off"
                  )
                }

                if (embeddedSubtitleTracks.isNotEmpty() && onSelectEmbeddedSubtitleTrack != null) {
                  Text(
                    text = "مسارات الترجمة المدمجة",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                  )
                  embeddedSubtitleTracks.forEachIndexed { idx, track ->
                    AppListRow(
                      icon = if (track.isSelected) AppIcons.Check else AppIcons.Subtitles,
                      title = track.label,
                      isActive = track.isSelected,
                      badgeText = if (track.isSelected) "مفعّل" else null,
                      showDivider = idx < embeddedSubtitleTracks.lastIndex,
                      onClick = {
                        onSelectEmbeddedSubtitleTrack(track)
                        activeCategory = null
                      },
                      testTag = "gear_sub_track_${track.id}"
                    )
                  }
                }

                Text(
                  text = "حجم ولون الترجمة",
                  color = AppColors.TextSecondary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier.padding(top = 4.dp)
                )
                FlowRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  listOf(20f, 28f, 36f, 48f, 56f).forEach { sz ->
                    val isSel = subtitleStyle.fontSizeSp.toInt() == sz.toInt()
                    GearQuickChip(
                      label = "${sz.toInt()}sp",
                      isSelected = isSel,
                      onClick = { onUpdateSubtitleStyle(subtitleStyle.copy(fontSizeSp = sz)) },
                      testTag = "gear_sub_size_${sz.toInt()}"
                    )
                  }
                }
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                  horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  val quickColors = listOf(
                    0xFFFFD700L to "أصفر",
                    0xFFFFFFFFL to "أبيض",
                    0xFF38BDF8L to "سماوي",
                    0xFF22C55EL to "أخضر"
                  )
                  quickColors.forEach { (argb, label) ->
                    val isSel = subtitleStyle.textColorArgb == argb
                    GearQuickChip(
                      label = label,
                      isSelected = isSel,
                      dotColor = Color(argb),
                      onClick = { onUpdateSubtitleStyle(subtitleStyle.copy(textColorArgb = argb)) },
                      testTag = "gear_sub_color_$label"
                    )
                  }
                }

                if (onToggleClearSubtitleOnEpisodeChange != null) {
                  AppListRow(
                    icon = AppIcons.Refresh,
                    title = "مسح الترجمة عند تغيير الحلقة",
                    checked = isClearSubtitleOnEpisodeChange,
                    onCheckedChange = onToggleClearSubtitleOnEpisodeChange,
                    showDivider = false,
                    testTag = "gear_sub_clear_on_episode"
                  )
                }
              }

              // ===============================================================
              // 4. أبعاد الشاشة (+ Fullscreen ONLY on Mobile/Tablet)
              // ===============================================================
              PlayerGearCategory.DISPLAY_ASPECT -> {
                val resizeOptions = listOf(
                  TvPreferencesRepository.RESIZE_MODE_FIT to "ملاءمة (Fit)",
                  TvPreferencesRepository.RESIZE_MODE_FILL to "ملء (Fill)",
                  TvPreferencesRepository.RESIZE_MODE_STRETCH to "تمديد (Stretch)",
                  TvPreferencesRepository.RESIZE_MODE_ZOOM to "تكبير (Zoom)"
                )
                val normalizedCurrent = TvPreferencesRepository.normalizeVideoResizeMode(activeResizeMode)
                resizeOptions.forEachIndexed { idx, (modeId, label) ->
                  val isSel = normalizedCurrent == modeId
                  AppListRow(
                    icon = if (isSel) AppIcons.Check else AppIcons.AspectRatio,
                    title = label,
                    isActive = isSel,
                    badgeText = if (isSel) "مفعّل" else null,
                    showDivider = idx < resizeOptions.lastIndex || (!isTvMode && onToggleFullscreen != null),
                    onClick = {
                      onSelectResizeMode(modeId)
                      activeCategory = null
                    },
                    modifier = if (idx == 0) Modifier.focusRequester(subFirstFocusRequester) else Modifier,
                    testTag = "gear_resize_$modeId"
                  )
                }

                // Strictly hide Fullscreen toggle on Android TV / Leanback / TV-box mode!
                if (!isTvMode && onToggleFullscreen != null) {
                  AppListRow(
                    icon = if (isFullscreen) AppIcons.Minimize else AppIcons.Maximize,
                    title = if (isFullscreen) "إنهاء ملء الشاشة" else "ملء الشاشة",
                    subtitle = "تدوير الشاشة وإخفاء أشرطة النظام",
                    isActive = isFullscreen,
                    badgeText = if (isFullscreen) "مفعّل" else null,
                    showDivider = false,
                    onClick = {
                      onDismiss()
                      onToggleFullscreen()
                    },
                    testTag = "gear_mobile_fullscreen_toggle"
                  )
                }
              }

              // ===============================================================
              // 5. الصوت وتضخيم الصوت
              // ===============================================================
              PlayerGearCategory.AUDIO -> {
                if (audioTracks.isNotEmpty() && onSelectAudioTrack != null) {
                  Text(
                    text = "مسار الصوت",
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                  )
                  audioTracks.forEachIndexed { idx, track ->
                    AppListRow(
                      icon = if (track.isSelected) AppIcons.Check else AppIcons.VolumeUp,
                      title = track.label,
                      isActive = track.isSelected,
                      badgeText = if (track.isSelected) "الحالي" else null,
                      showDivider = idx < audioTracks.lastIndex,
                      onClick = { onSelectAudioTrack(track) },
                      modifier = if (idx == 0) Modifier.focusRequester(subFirstFocusRequester) else Modifier,
                      testTag = "gear_audio_track_${track.id}"
                    )
                  }
                  Spacer(modifier = Modifier.height(4.dp))
                }

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = "تضخيم الصوت ($activeDspEngineLabel)".toWesternDigits(),
                    color = AppColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                  )
                  Text(
                    text = "${clampedBoost}%".toWesternDigits(),
                    color = if (clampedBoost == 0) AppColors.Danger else AppColors.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("txt_gear_audio_boost")
                  )
                }

                val sliderInteraction = remember { MutableInteractionSource() }
                val isSliderFocused by sliderInteraction.collectIsFocusedAsState()
                Box(
                  contentAlignment = Alignment.Center,
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clip(AppRadius.ButtonShape)
                    .background(if (isSliderFocused) AppColors.SurfaceAlt else Color.Transparent)
                    .then(
                      if (isSliderFocused) Modifier.border(2.dp, AppColors.AccentFocus, AppRadius.ButtonShape)
                      else Modifier
                    )
                    .onPreviewKeyEvent { keyEvent ->
                      if (keyEvent.type == KeyEventType.KeyDown) {
                        when (keyEvent.key) {
                          Key.DirectionLeft -> {
                            onAudioBoostChanged(CleanAudioBoostMath.clampBoostPercent(clampedBoost - 10))
                            return@onPreviewKeyEvent true
                          }
                          Key.DirectionRight -> {
                            onAudioBoostChanged(CleanAudioBoostMath.clampBoostPercent(clampedBoost + 10))
                            return@onPreviewKeyEvent true
                          }
                          else -> Unit
                        }
                      }
                      false
                    }
                    .then(if (audioTracks.isEmpty()) Modifier.focusRequester(subFirstFocusRequester) else Modifier)
                    .focusable(interactionSource = sliderInteraction)
                    .testTag("gear_audio_slider_box")
                ) {
                  Slider(
                    value = clampedBoost.toFloat(),
                    onValueChange = { raw ->
                      val stepped = ((raw / 5f).roundToInt() * 5).coerceIn(0, 400)
                      onAudioBoostChanged(stepped)
                    },
                    valueRange = 0f..400f,
                    colors = SliderDefaults.colors(
                      thumbColor = if (clampedBoost == 0) AppColors.Danger else AppColors.Accent,
                      activeTrackColor = if (clampedBoost == 0) AppColors.Danger else AppColors.Accent,
                      inactiveTrackColor = AppColors.Border
                    ),
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(horizontal = 6.dp)
                      .focusProperties { canFocus = false }
                      .testTag("gear_audio_slider")
                  )
                }

                FlowRow(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  listOf(0, 100, 150, 200, 300, 400).forEach { preset ->
                    GearQuickChip(
                      label = if (preset == 0) "كتم" else "${preset}%",
                      isSelected = clampedBoost == preset,
                      onClick = { onAudioBoostChanged(preset) },
                      testTag = "gear_audio_preset_$preset"
                    )
                  }
                }
              }

              // ===============================================================
              // 6. سرعة التشغيل
              // ===============================================================
              PlayerGearCategory.PLAYBACK_SPEED -> {
                val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                speeds.forEachIndexed { idx, sp ->
                  val isSel = kotlin.math.abs(playbackSpeed - sp) < 0.02f
                  val label = formatPlaybackSpeedBadge(sp)
                  AppListRow(
                    icon = if (isSel) AppIcons.Check else AppIcons.Gauge,
                    title = if (sp == 1.0f) "$label (عادي)" else label,
                    isActive = isSel,
                    badgeText = if (isSel) "مفعّل" else null,
                    showDivider = idx < speeds.lastIndex,
                    onClick = {
                      onSelectPlaybackSpeed(sp)
                      activeCategory = null
                    },
                    modifier = if (idx == 0) Modifier.focusRequester(subFirstFocusRequester) else Modifier,
                    testTag = "gear_speed_$label"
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

@Composable
private fun GearQuickChip(
  label: String,
  isSelected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  dotColor: Color? = null,
  testTag: String? = null
) {
  val interaction = remember { MutableInteractionSource() }
  val isFocused by interaction.collectIsFocusedAsState()
  Surface(
    onClick = onClick,
    interactionSource = interaction,
    color = if (isFocused || isSelected) AppColors.AccentSubtle else AppColors.SurfaceAlt,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.AccentFocus
        isSelected -> dotColor ?: AppColors.Accent
        else -> AppColors.Border
      }
    ),
    modifier = modifier
      .heightIn(min = 36.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
      if (dotColor != null) {
        Box(
          modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(dotColor)
        )
      }
      Text(
        text = label.toWesternDigits(),
        color = when {
          dotColor != null -> dotColor
          isFocused || isSelected -> AppColors.Accent
          else -> AppColors.TextPrimary
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false
      )
    }
  }
}
