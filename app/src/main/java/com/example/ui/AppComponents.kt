package com.example.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits

/**
 * Safely requests focus on [primary], falling back to [fallback] if [primary] is not currently
 * attached (e.g. scrolled out of a LazyColumn).
 */
fun requestFocusSafely(primary: FocusRequester, fallback: FocusRequester? = null) {
  try {
    primary.requestFocus()
  } catch (_: Throwable) {
    if (fallback != null && fallback !== primary) {
      try {
        fallback.requestFocus()
      } catch (_: Throwable) {}
    }
  }
}

/**
 * Traps D-Pad focus inside an open modal overlay or full-screen dialog so focus starts on
 * [initialFocusRequester] and cannot escape to background views while [isTrapActive] is true.
 */
@Composable
fun TvOverlayFocusTrap(
  initialFocusRequester: FocusRequester,
  modifier: Modifier = Modifier,
  fallbackFocusRequester: FocusRequester = initialFocusRequester,
  isTrapActive: Boolean = true,
  contentAlignment: Alignment = Alignment.TopStart,
  content: @Composable BoxScope.() -> Unit
) {
  var hasFocusInside by remember { mutableStateOf(false) }
  var hasArmedTrap by remember { mutableStateOf(false) }

  LaunchedEffect(isTrapActive, initialFocusRequester) {
    if (isTrapActive) {
      delay(80L)
      if (!hasFocusInside) {
        requestFocusSafely(initialFocusRequester, fallbackFocusRequester)
      }
      hasArmedTrap = true
    } else {
      hasArmedTrap = false
    }
  }

  LaunchedEffect(hasFocusInside, hasArmedTrap, isTrapActive) {
    if (isTrapActive && hasArmedTrap && !hasFocusInside) {
      delay(16L)
      if (isTrapActive && !hasFocusInside) {
        requestFocusSafely(initialFocusRequester, fallbackFocusRequester)
      }
    }
  }

  Box(
    modifier = modifier
      .focusGroup()
      .onFocusChanged { state ->
        hasFocusInside = state.hasFocus
        if (state.hasFocus) {
          hasArmedTrap = true
        }
      },
    contentAlignment = contentAlignment,
    content = content
  )
}

/**
 * Shared flat list row pattern for Settings, Accounts, Sources, etc.
 * 56dp minimum height, outline icon at start (no colored tiles), title + 1-line subtitle,
 * chevron or toggle at end, 1dp divider, 2dp accent focus ring.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppListRow(
  icon: ImageVector,
  title: String,
  subtitle: String? = null,
  isActive: Boolean = false,
  iconTint: Color? = null,
  badgeText: String? = null,
  showDivider: Boolean = true,
  checked: Boolean? = null,
  onCheckedChange: ((Boolean) -> Unit)? = null,
  trailingContent: (@Composable () -> Unit)? = null,
  onClick: (() -> Unit)? = null,
  onLongClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val resolvedTint = iconTint ?: if (isActive || isFocused) AppColors.Accent else AppColors.TextSecondary

  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .clip(AppRadius.ButtonShape)
        .background(
          when {
            isFocused -> AppColors.SurfaceAlt
            isActive -> AppColors.AccentSubtle
            else -> Color.Transparent
          }
        )
        .then(
          if (isFocused) Modifier.border(2.dp, AppColors.AccentFocus, AppRadius.ButtonShape)
          else Modifier
        )
        .then(
          when {
            onClick != null || onLongClick != null -> Modifier.combinedClickable(
              interactionSource = interactionSource,
              indication = null,
              onClick = { onClick?.invoke() ?: onCheckedChange?.invoke(!(checked ?: false)) },
              onLongClick = onLongClick
            )
            checked != null && onCheckedChange != null -> Modifier.clickable(
              interactionSource = interactionSource,
              indication = null,
              onClick = { onCheckedChange(!checked) }
            )
            else -> Modifier
          }
        )
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = resolvedTint,
        modifier = Modifier.size(20.dp)
      )

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp)
      ) {
        Text(
          text = title.toWesternDigits(),
          color = if (isActive) AppColors.Accent else AppColors.TextPrimary,
          fontSize = 15.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
          Text(
            text = subtitle.toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }

      if (!badgeText.isNullOrBlank()) {
        Surface(
          color = AppColors.SurfaceAlt,
          shape = AppRadius.ChipShape,
          border = BorderStroke(1.dp, if (isActive) AppColors.Accent else AppColors.Border)
        ) {
          Text(
            text = badgeText.toWesternDigits(),
            color = if (isActive) AppColors.Accent else AppColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
          )
        }
      }

      when {
        trailingContent != null -> trailingContent()
        checked != null && onCheckedChange != null -> {
          Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
              checkedThumbColor = AppColors.OnAccent,
              checkedTrackColor = AppColors.Accent,
              uncheckedThumbColor = AppColors.TextSecondary,
              uncheckedTrackColor = AppColors.SurfaceAlt,
              uncheckedBorderColor = AppColors.Border
            ),
            modifier = Modifier.focusProperties { canFocus = false }
          )
        }
        onClick != null -> {
          Icon(
            imageVector = AppIcons.ChevronLeft,
            contentDescription = null,
            tint = if (isFocused) AppColors.Accent else AppColors.TextSecondary,
            modifier = Modifier.size(18.dp)
          )
        }
      }
    }

    if (showDivider) {
      HorizontalDivider(
        color = AppColors.Border,
        thickness = 1.dp,
        modifier = Modifier.padding(horizontal = 12.dp)
      )
    }
  }
}

/**
 * Shared empty / loading / error component:
 * outline icon (or spinner when loading) + one line + one optional action button.
 */
@Composable
fun AppStatusState(
  message: String,
  icon: ImageVector? = null,
  isLoading: Boolean = false,
  isError: Boolean = false,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  testTag: String? = null
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 24.dp, vertical = 32.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    if (isLoading) {
      CircularProgressIndicator(
        color = AppColors.Accent,
        strokeWidth = 2.5.dp,
        modifier = Modifier.size(32.dp)
      )
    } else if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (isError) AppColors.Danger else AppColors.TextSecondary,
        modifier = Modifier.size(32.dp)
      )
    }

    Text(
      text = message.toWesternDigits(),
      color = if (isError) AppColors.Danger else AppColors.TextSecondary,
      fontSize = 14.5.sp,
      fontWeight = FontWeight.Medium,
      textAlign = TextAlign.Center,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis
    )

    if (!actionLabel.isNullOrBlank() && onAction != null) {
      AppPrimaryButton(
        text = actionLabel,
        onClick = onAction,
        modifier = Modifier.widthIn(min = 140.dp)
      )
    }
  }
}

/**
 * Shared flat primary button (Teal accent fill, OnAccent text, 8dp radius, 48dp touch/focus target, 2dp focus ring).
 */
@Composable
fun AppPrimaryButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  enabled: Boolean = true,
  containerColor: Color = AppColors.Accent,
  contentColor: Color = AppColors.OnAccent,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  Button(
    onClick = onClick,
    enabled = enabled,
    interactionSource = interactionSource,
    shape = AppRadius.ButtonShape,
    colors = ButtonDefaults.buttonColors(
      containerColor = containerColor,
      contentColor = contentColor,
      disabledContainerColor = AppColors.SurfaceAlt,
      disabledContentColor = AppColors.TextSecondary
    ),
    border = if (isFocused) BorderStroke(2.dp, AppColors.TextPrimary) else null,
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    modifier = modifier
      .heightIn(min = 48.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (enabled) contentColor else AppColors.TextSecondary,
        modifier = Modifier.size(18.dp)
      )
      Spacer(modifier = Modifier.width(6.dp))
    }
    Text(
      text = text.toWesternDigits(),
      fontSize = 14.sp,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis
    )
  }
}

/**
 * Shared flat outline button (8dp radius, 1dp border or 2dp accent focus ring, 48dp touch target).
 */
@Composable
fun AppOutlineButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  borderColor: Color = AppColors.Border,
  contentColor: Color = AppColors.TextPrimary,
  containerColor: Color = AppColors.Surface,
  enabled: Boolean = true,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  OutlinedButton(
    onClick = onClick,
    enabled = enabled,
    interactionSource = interactionSource,
    shape = AppRadius.ButtonShape,
    colors = ButtonDefaults.outlinedButtonColors(
      containerColor = if (isFocused) AppColors.SurfaceAlt else containerColor,
      contentColor = contentColor
    ),
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) AppColors.Accent else borderColor
    ),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    modifier = modifier
      .heightIn(min = 48.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = contentColor,
        modifier = Modifier.size(18.dp)
      )
      Spacer(modifier = Modifier.width(6.dp))
    }
    Text(
      text = text.toWesternDigits(),
      color = contentColor,
      fontSize = 14.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis
    )
  }
}

/**
 * Flat icon-only button meeting >= 48dp touch/D-Pad target with 2dp teal focus ring.
 */
@Composable
fun AppIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isActive: Boolean = false,
  iconSize: Dp = 20.dp,
  tint: Color? = null,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val resolvedTint = tint ?: if (isActive || isFocused) AppColors.Accent else AppColors.TextSecondary

  Surface(
    onClick = onClick,
    interactionSource = interactionSource,
    color = when {
      isFocused -> AppColors.SurfaceAlt
      isActive -> AppColors.AccentSubtle
      else -> Color.Transparent
    },
    shape = AppRadius.ButtonShape,
    border = when {
      isFocused -> BorderStroke(2.dp, AppColors.Accent)
      isActive -> BorderStroke(1.dp, AppColors.Accent)
      else -> null
    },
    modifier = modifier
      .size(48.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = resolvedTint,
        modifier = Modifier.size(iconSize)
      )
    }
  }
}

/**
 * Flat segmented 2-tab switch used in Accounts (Login / New Account) and pickers.
 */
@Composable
fun AppSegmentedSwitch(
  options: List<String>,
  selectedIndex: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
  testTagPrefix: String = "segment"
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(AppRadius.ButtonShape)
      .background(AppColors.Surface)
      .border(1.dp, AppColors.Border, AppRadius.ButtonShape)
      .padding(3.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    options.forEachIndexed { idx, label ->
      val isSelected = idx == selectedIndex
      val interaction = remember { MutableInteractionSource() }
      val isFocused by interaction.collectIsFocusedAsState()

      Surface(
        onClick = { onSelect(idx) },
        interactionSource = interaction,
        color = when {
          isSelected -> AppColors.Accent
          isFocused -> AppColors.SurfaceAlt
          else -> Color.Transparent
        },
        shape = AppRadius.ButtonShape,
        border = if (isFocused) BorderStroke(2.dp, if (isSelected) AppColors.TextPrimary else AppColors.AccentFocus) else null,
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 44.dp)
          .testTag("${testTagPrefix}_$idx")
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
          Text(
            text = label.toWesternDigits(),
            color = if (isSelected) AppColors.OnAccent else AppColors.TextSecondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
    }
  }
}

/**
 * Shared flat horizontal poster-card layout used across Trakt, History, and Favourites.
 * Poster on right (RTL start, 2:3 ratio requested at 200x300), title, subtitle/episode line,
 * optional teal progress bar, meta line, and optional actions or long-press menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppPosterListCard(
  title: String,
  posterUrl: String = "",
  subtitle: String = "",
  metaLine: String = "",
  progressFraction: Float? = null,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)? = null,
  actionsRow: (@Composable () -> Unit)? = null,
  trailingActions: (@Composable () -> Unit)? = null,
  modifier: Modifier = Modifier,
  testTag: String? = null
) {
  val context = LocalContext.current
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()

  val useLowRamDecode = remember {
    Build.VERSION.SDK_INT <= Build.VERSION_CODES.P || com.example.AppRuntimeMemoryGuard.isLowRamDevice(context)
  }
  val posterRequest = remember(posterUrl, useLowRamDecode) {
    if (posterUrl.isNotBlank()) {
      ImageRequest.Builder(context)
        .data(posterUrl)
        .size(200, 300)
        .bitmapConfig(if (useLowRamDecode) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        .allowHardware(!useLowRamDecode)
        .crossfade(false)
        .build()
    } else null
  }

  Surface(
    color = if (isFocused) AppColors.SurfaceAlt else AppColors.Surface,
    shape = AppRadius.CardShape,
    border = BorderStroke(
      width = if (isFocused) 2.dp else 1.dp,
      color = if (isFocused) AppColors.AccentFocus else AppColors.Border
    ),
    modifier = modifier
      .fillMaxWidth()
      .clip(AppRadius.CardShape)
      .combinedClickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
        onLongClick = onLongClick
      )
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = if (trailingActions != null) Alignment.CenterVertically else Alignment.Top
    ) {
      // Poster on Start (Right in RTL) — fixed 2:3 ratio
      Box(
        modifier = Modifier
          .width(if (trailingActions != null) 62.dp else 72.dp)
          .aspectRatio(2f / 3f)
          .clip(AppRadius.ButtonShape)
          .background(AppColors.SurfaceAlt)
          .border(1.dp, AppColors.Border, AppRadius.ButtonShape),
        contentAlignment = Alignment.Center
      ) {
        if (posterRequest != null) {
          AsyncImage(
            model = posterRequest,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
          )
        } else {
          Icon(
            imageVector = AppIcons.Film,
            contentDescription = null,
            tint = AppColors.TextSecondary,
            modifier = Modifier.size(22.dp)
          )
        }
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(5.dp)
      ) {
        Text(
          text = title.toWesternDigits(),
          color = AppColors.TextPrimary,
          fontSize = 15.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )

        if (subtitle.isNotBlank()) {
          Text(
            text = subtitle.toWesternDigits(),
            color = AppColors.Accent,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        if (progressFraction != null) {
          LinearProgressIndicator(
            progress = { progressFraction.coerceIn(0f, 1f) },
            color = AppColors.Accent,
            trackColor = AppColors.SurfaceAlt,
            modifier = Modifier
              .fillMaxWidth()
              .height(4.dp)
              .clip(AppRadius.PillShape)
          )
        }

        if (metaLine.isNotBlank()) {
          Text(
            text = metaLine.toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        if (actionsRow != null) {
          Spacer(modifier = Modifier.height(2.dp))
          actionsRow()
        }
      }

      if (trailingActions != null) {
        trailingActions()
      }
    }
  }
}

/**
 * Lightweight flat bottom sheet overlay (no blur/shadow/heavy animation, safe on Android 7 1GB RAM).
 */
@Composable
fun AppBottomSheetContainer(
  title: String,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  initialFocusRequester: FocusRequester? = null,
  suspendFocusTrap: Boolean = false,
  testTag: String = "app_bottom_sheet",
  content: @Composable ColumnScope.() -> Unit
) {
  BackHandler(onBack = onDismiss)

  val closeButtonFocusRequester = remember { FocusRequester() }
  var hasFocusInsideSheet by remember { mutableStateOf(false) }
  var hasArmedTrap by remember { mutableStateOf(false) }

  LaunchedEffect(suspendFocusTrap, initialFocusRequester) {
    if (!suspendFocusTrap) {
      delay(80L)
      if (!hasFocusInsideSheet) {
        requestFocusSafely(initialFocusRequester ?: closeButtonFocusRequester, closeButtonFocusRequester)
      }
      hasArmedTrap = true
    } else {
      hasArmedTrap = false
    }
  }

  LaunchedEffect(hasFocusInsideSheet, hasArmedTrap, suspendFocusTrap) {
    if (!suspendFocusTrap && hasArmedTrap && !hasFocusInsideSheet) {
      delay(16L)
      if (!suspendFocusTrap && !hasFocusInsideSheet) {
        requestFocusSafely(initialFocusRequester ?: closeButtonFocusRequester, closeButtonFocusRequester)
      }
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(AppColors.Scrim)
      .pointerInput(onDismiss) {
        detectTapGestures(onTap = { onDismiss() })
      }
      .testTag("${testTag}_backdrop"),
    contentAlignment = Alignment.BottomCenter
  ) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.BottomSheetShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 640.dp)
          .pointerInput(Unit) {
            detectTapGestures(onTap = {})
          }
          .focusGroup()
          .onFocusChanged { state ->
            hasFocusInsideSheet = state.hasFocus
            if (state.hasFocus) {
              hasArmedTrap = true
            }
          }
          .onPreviewKeyEvent { keyEvent ->
            if (keyEvent.key == Key.Back && keyEvent.type == KeyEventType.KeyDown) {
              onDismiss()
              true
            } else {
              false
            }
          }
          .testTag(testTag)
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 18.dp, start = 16.dp, end = 16.dp)
        ) {
          // Minimal flat handle
          Box(
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .width(36.dp)
              .height(4.dp)
              .clip(AppRadius.PillShape)
              .background(AppColors.Border)
          )
          Spacer(modifier = Modifier.height(10.dp))

          // Header
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = title.toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              if (!subtitle.isNullOrBlank()) {
                Text(
                  text = subtitle.toWesternDigits(),
                  color = AppColors.TextSecondary,
                  fontSize = 12.5.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis
                )
              }
            }
            AppIconButton(
              icon = AppIcons.Close,
              contentDescription = "إغلاق",
              onClick = onDismiss,
              modifier = Modifier.focusRequester(closeButtonFocusRequester),
              testTag = "${testTag}_close"
            )
          }

          HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
          Spacer(modifier = Modifier.height(12.dp))

          content()
        }
      }
    }
  }
}

/**
 * Single long-press action menu item model for poster cards & lists.
 */
data class AppMenuAction(
  val label: String,
  val icon: ImageVector,
  val isDestructive: Boolean = false,
  val onClick: () -> Unit
)

/**
 * Single long-press bottom sheet menu (replaces multiple inline buttons on cards).
 */
@Composable
fun AppLongPressMenuSheet(
  title: String,
  subtitle: String? = null,
  actions: List<AppMenuAction>,
  onDismiss: () -> Unit
) {
  AppBottomSheetContainer(
    title = title,
    subtitle = subtitle,
    onDismiss = onDismiss,
    testTag = "card_long_press_menu"
  ) {
    actions.forEachIndexed { idx, action ->
      AppListRow(
        icon = action.icon,
        title = action.label,
        iconTint = if (action.isDestructive) AppColors.Danger else AppColors.TextSecondary,
        showDivider = idx < actions.lastIndex,
        onClick = {
          onDismiss()
          action.onClick()
        },
        testTag = "menu_action_$idx"
      )
    }
  }
}

/**
 * Full-screen container header (used by Settings, Accounts, History, Favourites).
 */
@Composable
fun AppFullScreenHeader(
  title: String,
  subtitle: String? = null,
  onBack: () -> Unit,
  backButtonFocusRequester: FocusRequester? = null,
  trailingAction: (@Composable () -> Unit)? = null,
  testTag: String = "fullscreen_header"
) {
  Column(modifier = Modifier.fillMaxWidth().testTag(testTag)) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      AppIconButton(
        icon = AppIcons.ArrowRight,
        contentDescription = "رجوع",
        onClick = onBack,
        modifier = if (backButtonFocusRequester != null) {
          Modifier.focusRequester(backButtonFocusRequester)
        } else {
          Modifier
        },
        testTag = "${testTag}_back"
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title.toWesternDigits(),
          color = AppColors.TextPrimary,
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
          Text(
            text = subtitle.toWesternDigits(),
            color = AppColors.TextSecondary,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
      if (trailingAction != null) {
        trailingAction()
      }
    }
    HorizontalDivider(color = AppColors.Border, thickness = 1.dp)
  }
}

/**
 * Flat group label for full-screen Settings sections.
 */
@Composable
fun AppGroupLabel(
  text: String,
  modifier: Modifier = Modifier
) {
  Text(
    text = text.toWesternDigits(),
    color = AppColors.TextSecondary,
    fontSize = 12.5.sp,
    fontWeight = FontWeight.Bold,
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp)
  )
}

/**
 * Flat card wrapper for Settings groups and forms.
 */
@Composable
fun AppCardContainer(
  modifier: Modifier = Modifier,
  shape: Shape = AppRadius.CardShape,
  borderColor: Color = AppColors.Border,
  backgroundColor: Color = AppColors.Surface,
  content: @Composable ColumnScope.() -> Unit
) {
  Surface(
    color = backgroundColor,
    shape = shape,
    border = BorderStroke(1.dp, borderColor),
    modifier = modifier.fillMaxWidth()
  ) {
    Column(modifier = Modifier.fillMaxWidth(), content = content)
  }
}

/**
 * Unified 36.dp capsule/circular toolbar button for player top bars & app top bar:
 * - Background: #CC171B22 (AppColors.ToolbarButtonBg)
 * - Border: 1.dp #2A313E -> 2.dp #38BDF8 on D-Pad focus or active state
 * - Icon: Icons.Rounded at 20.dp
 */
@Composable
fun PlayerToolbarCapsuleButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  label: String? = null,
  badgeText: String? = null,
  isActive: Boolean = false,
  iconTint: Color? = null,
  enabled: Boolean = true,
  testTag: String? = null
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isFocused by interactionSource.collectIsFocusedAsState()
  val bgColor = when {
    !enabled -> AppColors.ToolbarButtonBg.copy(alpha = 0.45f)
    isFocused || isActive -> AppColors.AccentSubtle
    else -> AppColors.ToolbarButtonBg
  }
  val borderColor = when {
    isFocused -> AppColors.AccentFocus
    isActive -> AppColors.Accent
    else -> AppColors.Border
  }
  val borderWidth = if (isFocused) 2.dp else 1.dp
  val resolvedTint = iconTint ?: when {
    !enabled -> AppColors.TextSecondary.copy(alpha = 0.4f)
    isFocused || isActive -> AppColors.Accent
    else -> AppColors.TextPrimary
  }

  Row(
    modifier = modifier
      .heightIn(min = 36.dp)
      .widthIn(min = 36.dp)
      .clip(AppRadius.CapsuleShape)
      .background(bgColor, AppRadius.CapsuleShape)
      .border(borderWidth, borderColor, AppRadius.CapsuleShape)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick
      )
      .focusable(enabled = enabled, interactionSource = interactionSource)
      .padding(horizontal = if (!label.isNullOrBlank() || !badgeText.isNullOrBlank()) 9.dp else 8.dp)
      .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = resolvedTint,
      modifier = Modifier.size(19.dp)
    )
    if (!label.isNullOrBlank()) {
      Text(
        text = label.toWesternDigits(),
        color = if (isFocused || isActive) AppColors.Accent else AppColors.TextPrimary,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false
      )
    }
    if (!badgeText.isNullOrBlank()) {
      Text(
        text = badgeText.toWesternDigits(),
        color = AppColors.Accent,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false
      )
    }
  }
}

/**
 * Large, transparent typographic clock & date overlay for TV readability (56" TV),
 * rendered with crisp semi-transparent white text and subtle dark drop shadow without any capsule box.
 */
@Composable
fun PlayerOsClockOverlay(
  modifier: Modifier = Modifier
) {
  var currentTime by remember { mutableStateOf("") }
  var currentDate by remember { mutableStateOf("") }

  LaunchedEffect(Unit) {
    val timeFormat = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.ENGLISH)
    val dateFormat = java.text.SimpleDateFormat("EEE dd MMM", java.util.Locale.ENGLISH)
    while (true) {
      val now = java.util.Date()
      currentTime = timeFormat.format(now)
      currentDate = dateFormat.format(now)
      delay(15_000L)
    }
  }

  if (currentTime.isNotBlank()) {
    val timeShadow = remember {
      Shadow(
        color = Color.Black.copy(alpha = 0.85f),
        offset = Offset(1.5f, 1.5f),
        blurRadius = 5f
      )
    }
    val dateShadow = remember {
      Shadow(
        color = Color.Black.copy(alpha = 0.85f),
        offset = Offset(1f, 1f),
        blurRadius = 4f
      )
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Column(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End
      ) {
        Text(
          text = currentTime.toWesternDigits(),
          color = Color.White.copy(alpha = 0.90f),
          fontSize = 22.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.ExtraBold,
          letterSpacing = 0.5.sp,
          maxLines = 1,
          softWrap = false,
          style = TextStyle(shadow = timeShadow)
        )
        Text(
          text = currentDate.toWesternDigits(),
          color = Color.White.copy(alpha = 0.78f),
          fontSize = 12.5.sp,
          lineHeight = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          softWrap = false,
          style = TextStyle(shadow = dateShadow)
        )
      }
    }
  }
}

