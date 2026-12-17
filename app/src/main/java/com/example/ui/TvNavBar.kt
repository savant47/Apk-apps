package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppDisplayMode
import com.example.model.AppMainTab
import com.example.model.ControlMode
import com.example.model.StreamingPortal
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius

@Composable
fun TvNavBar(
  activePortal: StreamingPortal,
  isHomeActive: Boolean = false,
  selectedMainTab: AppMainTab = AppMainTab.ASSER_TV,
  controlMode: ControlMode,
  currentDisplayMode: AppDisplayMode,
  onGoToBrowserHome: () -> Unit,
  onGoToAsserTvHome: () -> Unit = onGoToBrowserHome,
  onGoToTrakt: () -> Unit = {},
  onGoToMatches: () -> Unit = {},
  onSelectPortal: (StreamingPortal) -> Unit,
  onOpenBookmarks: () -> Unit,
  onOpenHistory: () -> Unit,
  onToggleControlMode: () -> Unit,
  onOpenModeDialog: () -> Unit,
  accountDisplayName: String = "",
  onOpenAccountDialog: () -> Unit = {},
  onOpenSettings: () -> Unit = onOpenModeDialog,
  showBrowserTab: Boolean = true,
  showTraktTab: Boolean = true,
  showMatchesTab: Boolean = true,
  modifier: Modifier = Modifier
) {
  Box(
    modifier = modifier
      .fillMaxWidth()
      .background(AppColors.Background)
  ) {
    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
    LazyRow(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 8.dp)
        .focusGroup(),
      contentPadding = PaddingValues(horizontal = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (showBrowserTab) {
        item {
          TvNavFlatButton(
            label = "المتصفح",
            icon = AppIcons.Globe,
            isActive = isHomeActive && selectedMainTab == AppMainTab.BROWSER,
            onClick = onGoToBrowserHome,
            testTag = "btn_nav_home"
          )
        }
      }

      item {
        TvNavFlatButton(
          label = "Asser TV",
          icon = AppIcons.Tv,
          isActive = isHomeActive && selectedMainTab == AppMainTab.ASSER_TV,
          onClick = onGoToAsserTvHome,
          testTag = "btn_nav_asser_tv"
        )
      }

      if (showTraktTab) {
        item {
          TvNavFlatButton(
            label = "Trakt",
            icon = AppIcons.Trakt,
            isActive = isHomeActive && selectedMainTab == AppMainTab.TRAKT,
            onClick = onGoToTrakt,
            testTag = "btn_nav_trakt"
          )
        }
      }

      if (showMatchesTab) {
        item {
          TvNavFlatButton(
            label = "المباريات",
            icon = AppIcons.Football,
            isActive = isHomeActive && selectedMainTab == AppMainTab.MATCHES,
            onClick = onGoToMatches,
            testTag = "btn_nav_matches"
          )
        }
      }

      items(StreamingPortal.values().filter { it.isEnabled }, key = { it.id }) { portal ->
        TvNavFlatButton(
          label = portal.displayNameArabic,
          icon = AppIcons.Film,
          isActive = !isHomeActive && activePortal == portal,
          onClick = { onSelectPortal(portal) },
          testTag = "btn_nav_${portal.id}"
        )
      }

      item {
        TvNavFlatButton(
          label = if (controlMode == ControlMode.VIRTUAL_MOUSE) "الماوس" else "الريموت",
          icon = AppIcons.Mouse,
          isActive = controlMode == ControlMode.VIRTUAL_MOUSE,
          onClick = onToggleControlMode,
          testTag = "btn_nav_mouse"
        )
      }

      item {
        TvNavFlatButton(
          label = "الإعدادات",
          icon = AppIcons.Settings,
          isActive = false,
          onClick = onOpenSettings,
          testTag = "btn_nav_settings"
        )
      }
    }
  }
}

@Composable
private fun TvNavFlatButton(
  label: String,
  icon: ImageVector,
  isActive: Boolean = false,
  onClick: () -> Unit,
  testTag: String
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = if (isFocused) AppColors.SurfaceAlt else AppColors.Surface,
    shape = AppRadius.ButtonShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = when {
        isFocused -> AppColors.AccentFocus
        isActive -> AppColors.Accent
        else -> AppColors.Border
      }
    ),
    modifier = Modifier
      .heightIn(min = 48.dp)
      .widthIn(min = 40.dp)
      .testTag(testTag)
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (isFocused || isActive) AppColors.Accent else AppColors.TextSecondary,
        modifier = Modifier.size(20.dp)
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = label,
        color = if (isFocused || isActive) AppColors.Accent else AppColors.TextPrimary,
        fontSize = 13.5.sp,
        fontWeight = if (isFocused || isActive) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false
      )
    }
  }
}
