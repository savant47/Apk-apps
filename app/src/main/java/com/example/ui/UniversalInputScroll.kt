package com.example.ui

import android.view.MotionEvent
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Universal input helpers for Android TV boxes (BeoutQ Android 7.1.2 / API 25, USB & Air-Mouse + D-pad)
 * AND phones (Xiaomi Android 13 / SDK 33, native Touch).
 *
 * CRITICAL SAFETY GUARANTEE:
 * - [universalMouseDragScroll] reacts STRICTLY to [PointerType.Mouse] when the primary button is pressed.
 * - [PointerType.Touch] is NEVER intercepted or consumed, keeping Android 13 touch scroll & fling 100% native.
 * - [universalMouseWheelScroll] only handles unconsumed [PointerEventType.Scroll] events, preventing double-scrolling.
 * - Compatible with API 25+, zero heavy allocations, zero background threads required.
 */
fun Modifier.universalMouseDragScroll(
  state: ScrollableState,
  orientation: Orientation = Orientation.Vertical
): Modifier = composed {
  val currentState by rememberUpdatedState(state)
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

  pointerInput(orientation, isRtl) {
    val touchSlop = viewConfiguration.touchSlop
    awaitPointerEventScope {
      while (true) {
        val initialEvent = awaitPointerEvent(pass = PointerEventPass.Initial)
        val firstChange = initialEvent.changes.firstOrNull() ?: continue

        // NEVER intercept Touch / Stylus / Eraser — keep mobile touch fling 100% native!
        if (firstChange.type != PointerType.Mouse) continue
        if (!initialEvent.buttons.isPrimaryPressed) continue
        if (!firstChange.pressed || firstChange.previousPressed) continue

        val pointerId = firstChange.id
        var startPos = firstChange.position
        var lastPos = firstChange.position
        var isDragging = false

        while (true) {
          val event = awaitPointerEvent(pass = PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == pointerId } ?: break

          if (!change.pressed) {
            // Pointer released: if we were dragging, consume up event so child click does NOT fire.
            // If released before crossing touchSlop, DO NOT consume so normal mouse click fires cleanly!
            if (isDragging) {
              change.consume()
            }
            break
          }

          if (!event.buttons.isPrimaryPressed) {
            if (isDragging) {
              change.consume()
            }
            break
          }

          val currentPos = change.position
          val totalDx = currentPos.x - startPos.x
          val totalDy = currentPos.y - startPos.y

          if (!isDragging) {
            val exceededSlop = when (orientation) {
              Orientation.Vertical -> abs(totalDy) > touchSlop && abs(totalDy) >= abs(totalDx)
              Orientation.Horizontal -> abs(totalDx) > touchSlop && abs(totalDx) >= abs(totalDy)
            }
            if (exceededSlop) {
              isDragging = true
              lastPos = currentPos
              change.consume()
            } else if (
              (orientation == Orientation.Vertical && abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy)) ||
              (orientation == Orientation.Horizontal && abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx))
            ) {
              // User is dragging strongly along the perpendicular axis; let parent/child handle it.
              break
            }
          } else {
            val stepDelta = when (orientation) {
              Orientation.Vertical -> -(currentPos.y - lastPos.y)
              Orientation.Horizontal -> {
                // Dragging mouse LEFT (dx < 0) reveals items further along in both LTR and RTL.
                -(currentPos.x - lastPos.x)
              }
            }
            lastPos = currentPos
            change.consume()
            if (stepDelta != 0f) {
              currentState.dispatchRawDelta(stepDelta)
            }
          }
        }
      }
    }
  }
}

/**
 * Mouse wheel scroll handler for any [ScrollableState] (ScrollState, LazyListState, LazyGridState).
 *
 * - Runs on [PointerEventPass.Main] and strictly ignores already-consumed events to prevent double-scrolling
 *   on Android 13 while ensuring reliable wheel steps on Android 7.1.2 (BeoutQ) boxes.
 * - For horizontal rows, responds to horizontal wheel deltas OR falls back to vertical wheel deltas when
 *   hovered over the carousel so single-axis USB/air-mouse wheels can scroll carousels effortlessly.
 */
fun Modifier.universalMouseWheelScroll(
  state: ScrollableState,
  orientation: Orientation = Orientation.Vertical,
  stepDp: Dp = 112.dp
): Modifier = composed {
  val currentState by rememberUpdatedState(state)
  val density = LocalDensity.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val scope = rememberCoroutineScope()
  val stepPx = with(density) { stepDp.toPx() }

  pointerInput(orientation, isRtl, stepPx) {
    awaitPointerEventScope {
      while (true) {
        val event = awaitPointerEvent(pass = PointerEventPass.Main)
        if (event.type != PointerEventType.Scroll) continue
        val change = event.changes.firstOrNull() ?: continue
        if (change.isConsumed) continue

        val delta = change.scrollDelta
        val rawScroll = when (orientation) {
          Orientation.Vertical -> {
            // Compose vertical scrollDelta.y: positive when wheel rolls DOWN (reveal lower items).
            if (delta.y != 0f) delta.y else 0f
          }
          Orientation.Horizontal -> {
            // Prefer horizontal wheel delta; fall back to vertical wheel when hovered over carousel.
            if (delta.x != 0f) {
              if (isRtl) -delta.x else delta.x
            } else {
              // Rolling vertical wheel DOWN (delta.y > 0) scrolls forward along the carousel.
              delta.y
            }
          }
        }

        if (rawScroll != 0f) {
          val canScroll = if (rawScroll > 0f) {
            currentState.canScrollForward
          } else {
            currentState.canScrollBackward
          }
          if (canScroll) {
            val targetPx = rawScroll * stepPx
            change.consume()
            scope.launch {
              runCatching { currentState.scrollBy(targetPx) }
            }
          }
        }
      }
    }
  }
}

/**
 * Convenience modifier applying BOTH [universalMouseDragScroll] and [universalMouseWheelScroll]
 * for vertical scrollable containers (LazyColumn, LazyVerticalGrid, Column+verticalScroll).
 */
fun Modifier.universalVerticalMouseScroll(
  state: ScrollableState,
  stepDp: Dp = 112.dp
): Modifier = this
  .universalMouseDragScroll(state = state, orientation = Orientation.Vertical)
  .universalMouseWheelScroll(state = state, orientation = Orientation.Vertical, stepDp = stepDp)

/**
 * Convenience modifier applying BOTH [universalMouseDragScroll] and [universalMouseWheelScroll]
 * for horizontal scrollable containers (LazyRow, Row+horizontalScroll).
 */
fun Modifier.universalHorizontalMouseScroll(
  state: ScrollableState,
  stepDp: Dp = 112.dp
): Modifier = this
  .universalMouseDragScroll(state = state, orientation = Orientation.Horizontal)
  .universalMouseWheelScroll(state = state, orientation = Orientation.Horizontal, stepDp = stepDp)

/**
 * Lightweight optional bridge for API 25 Dialog/Activity windows where `MotionEvent.ACTION_SCROLL`
 * may need to be checked safely before bubbling up.
 */
object UniversalMotionEventBridge {
  @Volatile
  private var activeWheelListener: ((vScroll: Float, hScroll: Float) -> Boolean)? = null

  fun setActiveWheelListener(listener: ((vScroll: Float, hScroll: Float) -> Boolean)?) {
    activeWheelListener = listener
  }

  fun dispatchGenericMotionEvent(event: MotionEvent?): Boolean {
    if (event == null || event.action != MotionEvent.ACTION_SCROLL) return false
    val listener = activeWheelListener ?: return false
    val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
    val hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
    if (vScroll == 0f && hScroll == 0f) return false
    return listener(vScroll, hScroll)
  }
}
