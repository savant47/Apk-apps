package com.example.cast

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val REMOTE_SURFACE = Color(0xFF08101E)
private val REMOTE_CARD = Color(0xFF10192A)
private val REMOTE_ACCENT = Color(0xFF22D3EE)
private val REMOTE_BORDER = Color(0x4D22D3EE)
private val REMOTE_ONLINE_GREEN = Color(0xFF22C55E)

/**
 * Standalone Wi-Fi Remote panel (بدون بث) extracted into small focused composables
 * so ART compiles cheaply without large-lambda JIT allocations.
 */
@Composable
fun CastRemotePanel(
  device: CastDeviceInfo,
  remoteStatus: CastPlaybackStatus?,
  onDisconnect: () -> Unit,
  onSendKey: (CastDpadKey) -> Unit,
  onSendVolume: (CastRemoteCommand.Volume.VolumeAction) -> Unit,
  onSendAction: (CastRemoteCommand.Action.RemoteAction, String) -> Unit,
  onSendControl: (CastControlAction) -> Unit,
  modifier: Modifier = Modifier
) {
  val haptics = LocalHapticFeedback.current
  var searchQuery by remember { mutableStateOf("") }

  fun hapticTap() {
    runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .testTag("standalone_wifi_remote_panel"),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Connected TV Header
    RemoteTvHeaderCard(
      device = device,
      onDisconnect = {
        hapticTap()
        onDisconnect()
      }
    )

    // 2. Live Now-Playing Strip (controls TV playback even if started locally without casting)
    if (remoteStatus != null && (remoteStatus.title.isNotBlank() || remoteStatus.isPlaying)) {
      RemoteNowPlayingStrip(
        status = remoteStatus,
        onControl = { action ->
          hapticTap()
          onSendControl(action)
        }
      )
    }

    // 3. Phone Keyboard -> TV Quick Search Bar
    RemoteQuickSearchBar(
      query = searchQuery,
      onQueryChange = { searchQuery = it },
      onSubmit = {
        val clean = searchQuery.trim()
        hapticTap()
        onSendAction(CastRemoteCommand.Action.RemoteAction.OPEN_SEARCH, clean)
      }
    )

    // 4. Ergonomic Circular D-Pad + Back / Home (Safe Recovery) + Next Episode
    RemoteDpadCluster(
      hasActivePlayback = remoteStatus != null && (remoteStatus.title.isNotBlank() || remoteStatus.isPlaying),
      onKeyTap = { key ->
        hapticTap()
        onSendKey(key)
      },
      onGoHome = {
        hapticTap()
        onSendAction(CastRemoteCommand.Action.RemoteAction.GO_HOME, "")
      },
      onNextEpisode = {
        hapticTap()
        onSendControl(CastControlAction.NEXT_EPISODE)
      }
    )

    // 5. Volume & Mute Row
    RemoteVolumeRow(
      volumePercent = remoteStatus?.volumePercent,
      isMuted = remoteStatus?.isMuted == true,
      onVolume = { vol ->
        hapticTap()
        onSendVolume(vol)
      }
    )

    // 6. Direct App Shortcuts Row
    RemoteShortcutsRow(
      onSettings = {
        hapticTap()
        onSendAction(CastRemoteCommand.Action.RemoteAction.OPEN_SETTINGS, "")
      },
      onEpisodes = {
        hapticTap()
        onSendAction(CastRemoteCommand.Action.RemoteAction.OPEN_EPISODES, "")
      },
      onSearch = {
        hapticTap()
        onSendAction(CastRemoteCommand.Action.RemoteAction.OPEN_SEARCH, "")
      }
    )
  }
}

@Composable
private fun RemoteTvHeaderCard(
  device: CastDeviceInfo,
  onDisconnect: () -> Unit
) {
  Surface(
    color = REMOTE_CARD,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(1.dp, REMOTE_BORDER),
    modifier = Modifier.fillMaxWidth()
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f)
      ) {
        Box(
          modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(REMOTE_ONLINE_GREEN)
        )
        Column {
          Text(
            text = device.deviceName,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
          Text(
            text = device.ip,
            color = Color(0xFF94A3B8),
            fontSize = 11.5.sp,
            maxLines = 1
          )
        }
      }

      Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
          .height(40.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(Color(0xFF1A263D))
          .border(1.dp, REMOTE_BORDER, RoundedCornerShape(8.dp))
          .clickable { onDisconnect() }
          .padding(horizontal = 12.dp)
      ) {
        Text(
          text = "تبديل / فصل",
          color = REMOTE_ACCENT,
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold
        )
      }
    }
  }
}

@Composable
private fun RemoteNowPlayingStrip(
  status: CastPlaybackStatus,
  onControl: (CastControlAction) -> Unit
) {
  Surface(
    color = REMOTE_SURFACE,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(1.dp, REMOTE_BORDER),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      val episodeTag = if (status.seasonNumber > 0 && status.episodeNumber > 0) {
        " • S${status.seasonNumber.toString().padStart(2, '0')}E${status.episodeNumber.toString().padStart(2, '0')}"
      } else {
        ""
      }
      Text(
        text = "${status.title.ifBlank { "قيد التشغيل على الشاشة" }}$episodeTag",
        color = Color.White,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        RemoteActionChip(
          label = "-15ث",
          onClick = { onControl(CastControlAction.SEEK_BACKWARD) },
          modifier = Modifier.weight(1f)
        )
        RemoteActionChip(
          label = if (status.isPlaying) "إيقاف" else "تشغيل",
          accent = true,
          onClick = { onControl(CastControlAction.PLAY_PAUSE) },
          modifier = Modifier.weight(1.2f)
        )
        RemoteActionChip(
          label = "+15ث",
          onClick = { onControl(CastControlAction.SEEK_FORWARD) },
          modifier = Modifier.weight(1f)
        )
        if (status.hasNextEpisode) {
          RemoteActionChip(
            label = "التالية",
            onClick = { onControl(CastControlAction.NEXT_EPISODE) },
            modifier = Modifier.weight(1f)
          )
        }
      }
    }
  }
}

@Composable
private fun RemoteQuickSearchBar(
  query: String,
  onQueryChange: (String) -> Unit,
  onSubmit: () -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    OutlinedTextField(
      value = query,
      onValueChange = onQueryChange,
      placeholder = {
        Text(
          text = "ابحث على الشاشة بكيبورد الموبايل...",
          color = Color(0xFF94A3B8),
          fontSize = 12.5.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      },
      singleLine = true,
      textStyle = TextStyle(color = Color.White, fontSize = 13.5.sp),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
      colors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = REMOTE_ACCENT,
        unfocusedBorderColor = REMOTE_BORDER,
        focusedContainerColor = REMOTE_SURFACE,
        unfocusedContainerColor = REMOTE_SURFACE,
        cursorColor = REMOTE_ACCENT
      ),
      shape = RoundedCornerShape(10.dp),
      modifier = Modifier
        .weight(1f)
        .testTag("remote_quick_search_input")
    )
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier
        .height(50.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(Color(0xFF0E7490))
        .border(1.dp, REMOTE_BORDER, RoundedCornerShape(10.dp))
        .clickable { onSubmit() }
        .padding(horizontal = 14.dp)
        .testTag("btn_remote_quick_search_send")
    ) {
      Text(
        text = "إرسال",
        color = Color.White,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

@Composable
private fun RemoteDpadCluster(
  hasActivePlayback: Boolean,
  onKeyTap: (CastDpadKey) -> Unit,
  onGoHome: () -> Unit,
  onNextEpisode: () -> Unit
) {
  Surface(
    color = REMOTE_CARD,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, REMOTE_BORDER),
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 12.dp, horizontal = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
      ) {
        RemoteActionChip(
          label = "رجوع",
          onClick = { onKeyTap(CastDpadKey.BACK) },
          modifier = Modifier
            .weight(1f)
            .padding(end = 6.dp)
            .testTag("btn_remote_back")
        )
        RemoteRepeatableKeyButton(
          label = "▲",
          onTrigger = { onKeyTap(CastDpadKey.UP) },
          modifier = Modifier
            .size(64.dp)
            .testTag("btn_remote_up")
        )
        RemoteActionChip(
          label = "الرئيسية",
          accent = true,
          onClick = onGoHome,
          modifier = Modifier
            .weight(1f)
            .padding(start = 6.dp)
            .testTag("btn_remote_go_home")
        )
      }

      CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
      ) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(14.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          RemoteRepeatableKeyButton(
            label = "◀",
            onTrigger = { onKeyTap(CastDpadKey.LEFT) },
            modifier = Modifier
              .size(64.dp)
              .testTag("btn_remote_left")
          )
          Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
              .size(78.dp)
              .clip(CircleShape)
              .background(Color(0xFF0E7490))
              .border(2.dp, REMOTE_ACCENT, CircleShape)
              .clickable { onKeyTap(CastDpadKey.CENTER) }
              .testTag("btn_remote_ok")
          ) {
            Text(
              text = "OK",
              color = Color.White,
              fontSize = 18.sp,
              fontWeight = FontWeight.ExtraBold
            )
          }
          RemoteRepeatableKeyButton(
            label = "▶",
            onTrigger = { onKeyTap(CastDpadKey.RIGHT) },
            modifier = Modifier
              .size(64.dp)
              .testTag("btn_remote_right")
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
      ) {
        RemoteActionChip(
          label = "الحلقة التالية",
          accent = hasActivePlayback,
          onClick = onNextEpisode,
          modifier = Modifier
            .weight(1f)
            .padding(end = 6.dp)
            .testTag("btn_remote_next_episode_dpad")
        )
        RemoteRepeatableKeyButton(
          label = "▼",
          onTrigger = { onKeyTap(CastDpadKey.DOWN) },
          modifier = Modifier
            .size(64.dp)
            .testTag("btn_remote_down")
        )
        androidx.compose.foundation.layout.Spacer(
          modifier = Modifier
            .weight(1f)
            .padding(start = 6.dp)
        )
      }
    }
  }
}

@Composable
private fun RemoteRepeatableKeyButton(
  label: String,
  onTrigger: () -> Unit,
  modifier: Modifier = Modifier
) {
  val scope = rememberCoroutineScope()
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .clip(CircleShape)
      .background(Color(0xFF1A263D))
      .border(1.dp, REMOTE_BORDER, CircleShape)
      .pointerInput(Unit) {
        detectTapGestures(
          onPress = {
            onTrigger()
            val repeatJob = scope.launch {
              delay(350L)
              while (isActive) {
                onTrigger()
                delay(170L)
              }
            }
            tryAwaitRelease()
            repeatJob.cancel()
          }
        )
      }
  ) {
    Text(
      text = label,
      color = Color.White,
      fontSize = 20.sp,
      fontWeight = FontWeight.Bold
    )
  }
}

@Composable
private fun RemoteVolumeRow(
  volumePercent: Int?,
  isMuted: Boolean,
  onVolume: (CastRemoteCommand.Volume.VolumeAction) -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    RemoteActionChip(
      label = "صوت -",
      onClick = { onVolume(CastRemoteCommand.Volume.VolumeAction.VOL_DOWN) },
      modifier = Modifier.weight(1f)
    )
    RemoteActionChip(
      label = when {
        isMuted -> "مكتوم"
        volumePercent != null -> "كتم ($volumePercent%)"
        else -> "كتم"
      },
      accent = isMuted,
      onClick = { onVolume(CastRemoteCommand.Volume.VolumeAction.MUTE_TOGGLE) },
      modifier = Modifier.weight(1f)
    )
    RemoteActionChip(
      label = "صوت +",
      onClick = { onVolume(CastRemoteCommand.Volume.VolumeAction.VOL_UP) },
      modifier = Modifier.weight(1f)
    )
  }
}

@Composable
private fun RemoteShortcutsRow(
  onSettings: () -> Unit,
  onEpisodes: () -> Unit,
  onSearch: () -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    RemoteActionChip(
      label = "الإعدادات",
      onClick = onSettings,
      modifier = Modifier.weight(1f)
    )
    RemoteActionChip(
      label = "الحلقات",
      onClick = onEpisodes,
      modifier = Modifier.weight(1f)
    )
    RemoteActionChip(
      label = "البحث",
      onClick = onSearch,
      modifier = Modifier.weight(1f)
    )
  }
}

@Composable
private fun RemoteActionChip(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  accent: Boolean = false
) {
  Box(
    contentAlignment = Alignment.Center,
    modifier = modifier
      .height(48.dp)
      .clip(RoundedCornerShape(10.dp))
      .background(if (accent) Color(0xFF0E7490) else Color(0xFF162238))
      .border(1.dp, if (accent) REMOTE_ACCENT else REMOTE_BORDER, RoundedCornerShape(10.dp))
      .clickable { onClick() }
      .padding(horizontal = 8.dp)
  ) {
    Text(
      text = label,
      color = Color.White,
      fontSize = 13.sp,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}
