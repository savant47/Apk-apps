package com.example.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Click-and-drag scrolling helpers for mouse/air-mouse devices (e.g. BeoutQ Android 7.1.2).
 * Works directly on any ScrollableState (LazyListState, LazyGridState, ScrollState)
 * via dispatchRawDelta with minimal allocation overhead.
 */
fun Modifier.mouseDragScrollVertical(state: ScrollableState): Modifier =
  this.pointerInput(state) {
    detectVerticalDragGestures { change, dragAmount ->
      change.consume()
      state.dispatchRawDelta(-dragAmount)
    }
  }

fun Modifier.mouseDragScrollHorizontal(state: ScrollableState): Modifier =
  this.pointerInput(state) {
    detectHorizontalDragGestures { change, dragAmount ->
      change.consume()
      state.dispatchRawDelta(-dragAmount)
    }
  }
