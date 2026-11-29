package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.audio.CleanAudioBoostMath
import com.example.audio.DeviceVolumeHelper
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Flat teal bottom sheet for hardware STREAM_MUSIC device volume + clean 0%-400% anti-clipping Audio Boost.
 * Optimized for touch and TV remote D-pad navigation.
 */
@Composable
fun PlayerQuickAudioPanel(
  boostPercent: Int,
  activeDspEngineLabel: String,
  onBoostChanged: (Int) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val firstControlFocusRequester = remember { FocusRequester() }

  var volumeSnapshot by remember { mutableIntStateOf(DeviceVolumeHelper.readMusicVolume(context).percent) }
  var preMuteVolumePercent by remember { mutableIntStateOf(volumeSnapshot.coerceAtLeast(35)) }

  LaunchedEffect(Unit) {
    volumeSnapshot = DeviceVolumeHelper.readMusicVolume(context).percent
    if (volumeSnapshot > 0) preMuteVolumePercent = volumeSnapshot
    delay(70L)
    try {
      firstControlFocusRequester.requestFocus()
    } catch (_: Throwable) {}
  }

  val clampedBoost = CleanAudioBoostMath.clampBoostPercent(boostPercent)

  AppBottomSheetContainer(
    title = "الصوت والتضخيم",
    subtitle = "وضع النقاء: $activeDspEngineLabel".toWesternDigits(),
    onDismiss = onDismiss,
    modifier = modifier.testTag("player_quick_audio_panel_backdrop"),
    testTag = "player_quick_audio_panel"
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
      // Section 1: Device Media Volume
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(
            imageVector = if (volumeSnapshot == 0) AppIcons.VolumeOff else AppIcons.VolumeOn,
            contentDescription = null,
            tint = if (volumeSnapshot == 0) AppColors.Danger else AppColors.Accent,
            modifier = Modifier.size(20.dp)
          )
          Text(
            text = "مستوى صوت الجهاز",
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
          )
        }

        Surface(
          color = if (volumeSnapshot == 0) AppColors.DangerSubtle else AppColors.SurfaceAlt,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, if (volumeSnapshot == 0) AppColors.Danger else AppColors.Border)
        ) {
          Text(
            text = (if (volumeSnapshot == 0) "صامت 0%" else "$volumeSnapshot%").toWesternDigits(),
            color = if (volumeSnapshot == 0) AppColors.Danger else AppColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
              .padding(horizontal = 9.dp, vertical = 3.dp)
              .testTag("txt_device_volume_percent")
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        AppIconButton(
          icon = if (volumeSnapshot == 0) AppIcons.VolumeOff else AppIcons.VolumeOn,
          contentDescription = if (volumeSnapshot == 0) "إلغاء الكتم" else "كتم الصوت",
          isActive = volumeSnapshot == 0,
          tint = if (volumeSnapshot == 0) AppColors.Danger else AppColors.TextSecondary,
          onClick = {
            if (volumeSnapshot > 0) {
              preMuteVolumePercent = volumeSnapshot
              volumeSnapshot = DeviceVolumeHelper.setMusicVolumePercent(context, 0).percent
            } else {
              val restore = preMuteVolumePercent.coerceIn(25, 100)
              volumeSnapshot = DeviceVolumeHelper.setMusicVolumePercent(context, restore).percent
            }
          },
          modifier = Modifier.focusRequester(firstControlFocusRequester),
          testTag = "btn_audio_panel_mute"
        )

        AppIconButton(
          icon = AppIcons.Minus,
          contentDescription = "خفض صوت الجهاز",
          onClick = {
            volumeSnapshot = DeviceVolumeHelper.stepMusicVolume(context, -1).percent
          },
          testTag = "btn_audio_panel_vol_down"
        )

        Slider(
          value = volumeSnapshot.toFloat(),
          onValueChange = { v ->
            val target = v.roundToInt().coerceIn(0, 100)
            volumeSnapshot = DeviceVolumeHelper.setMusicVolumePercent(context, target).percent
            if (volumeSnapshot > 0) preMuteVolumePercent = volumeSnapshot
          },
          valueRange = 0f..100f,
          colors = SliderDefaults.colors(
            thumbColor = AppColors.Accent,
            activeTrackColor = AppColors.Accent,
            inactiveTrackColor = AppColors.Border
          ),
          modifier = Modifier
            .weight(1f)
            .testTag("slider_device_volume")
        )

        AppIconButton(
          icon = AppIcons.Plus,
          contentDescription = "رفع صوت الجهاز",
          onClick = {
            volumeSnapshot = DeviceVolumeHelper.stepMusicVolume(context, +1).percent
            if (volumeSnapshot > 0) preMuteVolumePercent = volumeSnapshot
          },
          testTag = "btn_audio_panel_vol_up"
        )
      }

      HorizontalDivider(color = AppColors.Border, thickness = 1.dp)

      // Section 2: Clean Audio Boost (0% - 400%)
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Text(
          text = "تضخيم الصوت (حتى 400%)".toWesternDigits(),
          color = AppColors.TextPrimary,
          fontSize = 14.sp,
          fontWeight = FontWeight.Bold
        )

        Surface(
          color = if (clampedBoost > 100) AppColors.AccentSubtle else AppColors.SurfaceAlt,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, if (clampedBoost > 100) AppColors.Accent else AppColors.Border)
        ) {
          Text(
            text = "$clampedBoost%".toWesternDigits(),
            color = if (clampedBoost > 100) AppColors.Accent else AppColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
              .padding(horizontal = 10.dp, vertical = 3.dp)
              .testTag("txt_quick_audio_boost_percent")
          )
        }
      }

      Slider(
        value = clampedBoost.toFloat(),
        onValueChange = { v ->
          val rounded = ((v / 10f).roundToInt() * 10).coerceIn(0, 400)
          onBoostChanged(rounded)
        },
        valueRange = 0f..400f,
        steps = 39,
        colors = SliderDefaults.colors(
          thumbColor = AppColors.Accent,
          activeTrackColor = AppColors.Accent,
          inactiveTrackColor = AppColors.Border
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("slider_quick_audio_boost")
      )

      // Quick Presets Row
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        listOf(100, 150, 200, 300, 400).forEach { preset ->
          val isSelected = clampedBoost == preset
          val pInteraction = remember { MutableInteractionSource() }
          val isPFocused by pInteraction.collectIsFocusedAsState()
          Surface(
            onClick = { onBoostChanged(preset) },
            interactionSource = pInteraction,
            color = if (isSelected) AppColors.Accent else AppColors.SurfaceAlt,
            shape = AppRadius.ButtonShape,
            border = BorderStroke(
              width = if (isPFocused) 2.dp else 1.dp,
              color = if (isPFocused || isSelected) AppColors.Accent else AppColors.Border
            ),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .focusable(interactionSource = pInteraction)
              .testTag("btn_quick_audio_preset_$preset")
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
              Text(
                text = (if (preset == 100) "100% عادي" else "$preset%").toWesternDigits(),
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
    }
  }
}
