package com.example.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier

/**
 * Click-and-drag + wheel scrolling helpers for mouse/air-mouse devices (e.g. BeoutQ Android 7.1.2).
 * Delegates strictly to [universalVerticalMouseScroll] and [universalHorizontalMouseScroll], which
 * ONLY react to PointerType.Mouse and never intercept PointerType.Touch on mobile phones.
 */
fun Modifier.mouseDragScrollVertical(state: ScrollableState): Modifier =
  this.universalVerticalMouseScroll(state)

fun Modifier.mouseDragScrollHorizontal(state: ScrollableState): Modifier =
  this.universalHorizontalMouseScroll(state)
