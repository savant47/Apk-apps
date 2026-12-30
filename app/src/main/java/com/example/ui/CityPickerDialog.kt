package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.EgyptianCity
import com.example.data.WeatherClient
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import kotlinx.coroutines.launch

/**
 * Standalone Modal City Picker Dialog:
 * - Single flat LazyColumn (zero nested scrollables).
 * - Full mouse click-and-drag + mouse wheel + D-pad UP/DOWN auto-scroll.
 * - Explicit ▲ / ▼ scroll buttons for quirky air-mouse TV boxes (BeoutQ API 25).
 * - All Egyptian cities (including العريش) displayed in >= 48dp focusable/clickable rows.
 */
@Composable
fun CityPickerDialog(
  selectedCityId: String,
  onSelectCity: (EgyptianCity) -> Unit,
  onDismiss: () -> Unit
) {
  val cities = remember { WeatherClient.EGYPTIAN_CITIES }
  val selectedIndex = remember(selectedCityId, cities) {
    cities.indexOfFirst { it.id.equals(selectedCityId, ignoreCase = true) }.coerceAtLeast(0)
  }
  val listState = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val initialFocusRequester = remember { FocusRequester() }

  // Register fallback wheel bridge for API 25 Dialog windows where ACTION_SCROLL may bubble up.
  DisposableEffect(listState) {
    UniversalMotionEventBridge.setActiveWheelListener { vScroll, _ ->
      if (vScroll == 0f) return@setActiveWheelListener false
      val stepPx = -vScroll * 220f
      val canScroll = if (stepPx > 0f) listState.canScrollForward else listState.canScrollBackward
      if (canScroll) {
        scope.launch { runCatching { listState.scrollBy(stepPx) } }
        true
      } else {
        false
      }
    }
    onDispose {
      UniversalMotionEventBridge.setActiveWheelListener(null)
    }
  }

  LaunchedEffect(Unit) {
    runCatching { listState.scrollToItem(selectedIndex) }
    requestFocusSafely(initialFocusRequester)
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    BackHandler(onBack = onDismiss)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
      Surface(
        color = AppColors.Surface,
        shape = AppRadius.CardShape,
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier
          .fillMaxWidth(0.92f)
          .heightIn(max = 520.dp)
          .testTag("city_picker_dialog")
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          // Header with explicit ▲ / ▼ jump buttons + Close
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .background(AppColors.SurfaceAlt)
              .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              imageVector = AppIcons.Globe,
              contentDescription = null,
              tint = AppColors.Accent,
              modifier = Modifier.size(20.dp)
            )
            Text(
              text = "اختر المدينة",
              color = AppColors.TextPrimary,
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.weight(1f)
            )
            AppOutlineButton(
              text = "▲",
              onClick = {
                scope.launch {
                  runCatching { listState.scrollBy(-260f) }
                }
              },
              testTag = "btn_city_scroll_up"
            )
            AppOutlineButton(
              text = "▼",
              onClick = {
                scope.launch {
                  runCatching { listState.scrollBy(260f) }
                }
              },
              testTag = "btn_city_scroll_down"
            )
            AppIconButton(
              icon = AppIcons.Close,
              contentDescription = "إغلاق",
              onClick = onDismiss,
              testTag = "btn_city_picker_close"
            )
          }

          // Single flat LazyColumn — no nested scrollables
          LazyColumn(
            state = listState,
            modifier = Modifier
              .fillMaxWidth()
              .weight(1f, fill = false)
              .universalVerticalMouseScroll(listState),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            itemsIndexed(
              items = cities,
              key = { _, city -> "city_${city.id}" }
            ) { idx, city ->
              val isSelected = city.id.equals(selectedCityId, ignoreCase = true)
              val interactionSource = remember { MutableInteractionSource() }
              val isFocused by interactionSource.collectIsFocusedAsState()

              Surface(
                color = when {
                  isSelected -> AppColors.AccentSubtle
                  isFocused -> AppColors.SurfaceAlt
                  else -> AppColors.Background
                },
                shape = AppRadius.ButtonShape,
                border = BorderStroke(
                  width = if (isFocused) 2.dp else 1.dp,
                  color = when {
                    isFocused -> AppColors.AccentFocus
                    isSelected -> AppColors.Accent
                    else -> AppColors.Border
                  }
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 50.dp)
                  .then(
                    if (idx == selectedIndex) Modifier.focusRequester(initialFocusRequester)
                    else Modifier
                  )
                  .focusable(interactionSource = interactionSource)
                  .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = {
                      onSelectCity(city)
                      onDismiss()
                    }
                  )
                  .testTag("city_item_${city.id}")
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Icon(
                    imageVector = if (isSelected) AppIcons.Check else AppIcons.ChevronLeft,
                    contentDescription = null,
                    tint = if (isSelected || isFocused) AppColors.Accent else AppColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                  )
                  Spacer(modifier = Modifier.width(12.dp))
                  Text(
                    text = city.nameAr,
                    color = if (isSelected || isFocused) AppColors.Accent else AppColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = if (isSelected || isFocused) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                  )
                  if (isSelected) {
                    Text(
                      text = "مختارة",
                      color = AppColors.Accent,
                      fontSize = 11.5.sp,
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
