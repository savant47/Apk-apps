package com.example.ui

import android.view.KeyEvent
import android.view.MotionEvent
import com.example.data.AppDiagnosticsLogger

/**
 * Shared exit-confirmation gate covering BOTH players (ExoPlayer and WebView page mode),
 * specifically fixing Android 7.1.2 (SDK 25) mouse right-click closing the player without a dialog.
 *
 * - Gates ONLY while [isPlayerActive] is true.
 * - Normal finger touch (`buttonState == 0` with no pending right-click press) passes through untouched.
 * - Consumes the paired `ACTION_UP` / `ACTION_BUTTON_RELEASE` after a right-click so Android 7.1.2
 *   cannot synthesize a fallback `KEYCODE_BACK`.
 * - If a player sheet/overlay is open, closes only that sheet.
 */
object PlayerExitGate {

  @Volatile var isPlayerActive: Boolean = false
  @Volatile var isAnySheetOpen: Boolean = false
  @Volatile var isExitDialogVisible: Boolean = false
  @Volatile var pendingRightClickRelease: Boolean = false

  @Volatile var onCloseSheet: (() -> Unit)? = null
  @Volatile var onShowExitDialog: ((source: String) -> Unit)? = null

  fun resetForTests() {
    isPlayerActive = false
    isAnySheetOpen = false
    isExitDialogVisible = false
    pendingRightClickRelease = false
    onCloseSheet = null
    onShowExitDialog = null
  }

  /**
   * Pure decision helper suitable for JVM unit tests without Android MotionEvent construction.
   */
  fun handleMotionFlags(
    action: Int,
    buttonState: Int,
    actionButton: Int
  ): Boolean {
    if (!isPlayerActive) {
      pendingRightClickRelease = false
      return false
    }

    val isSecondaryOrBack =
      (buttonState and MotionEvent.BUTTON_SECONDARY) != 0 ||
        (buttonState and MotionEvent.BUTTON_BACK) != 0 ||
        actionButton == MotionEvent.BUTTON_SECONDARY ||
        actionButton == MotionEvent.BUTTON_BACK

    val isPressAction = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_BUTTON_PRESS
    val isReleaseAction = action == MotionEvent.ACTION_UP ||
      action == MotionEvent.ACTION_BUTTON_RELEASE ||
      action == MotionEvent.ACTION_CANCEL

    if (isPressAction && isSecondaryOrBack) {
      pendingRightClickRelease = true
      triggerExitGesture("right_click")
      return true
    }

    if (isReleaseAction && pendingRightClickRelease) {
      pendingRightClickRelease = false
      return true
    }

    // Ordinary finger tap / touch with buttonState == 0 passes through untouched
    return false
  }

  fun handleMotionEvent(ev: MotionEvent): Boolean {
    val actionButton = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
      ev.actionButton
    } else {
      0
    }
    return handleMotionFlags(ev.actionMasked, ev.buttonState, actionButton)
  }

  fun handleKeyFlags(keyCode: Int, isKeyDown: Boolean): Boolean {
    if (!isPlayerActive || !isKeyDown) return false
    return when (keyCode) {
      KeyEvent.KEYCODE_BACK -> {
        triggerExitGesture("back_key")
        true
      }
      KeyEvent.KEYCODE_ESCAPE -> {
        triggerExitGesture("escape")
        true
      }
      else -> false
    }
  }

  fun handleKeyEvent(ev: KeyEvent): Boolean {
    return handleKeyFlags(ev.keyCode, ev.action == KeyEvent.ACTION_DOWN)
  }

  /**
   * Handles Android 13+ system back gesture / predictive back via OnBackPressedDispatcher.
   * Uses the exact same gate path as hardware Back key so sheets close first and otherwise
   * the exit-confirmation dialog shows with source=system_back.
   */
  fun handleSystemBack(): Boolean {
    if (!isPlayerActive) return false
    triggerExitGesture("system_back")
    return true
  }

  private fun triggerExitGesture(source: String) {
    if (isAnySheetOpen) {
      onCloseSheet?.invoke()
      return
    }
    if (!isExitDialogVisible) {
      isExitDialogVisible = true
      AppDiagnosticsLogger.log("EXIT_CONFIRM", "[EXIT_CONFIRM] shown source=$source")
      onShowExitDialog?.invoke(source)
    }
  }
}
