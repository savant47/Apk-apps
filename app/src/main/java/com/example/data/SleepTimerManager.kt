package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SleepTimerOption(val id: String, val labelAr: String, val durationMinutes: Int) {
  OFF("off", "إيقاف", 0),
  MIN_15("15", "15 دقيقة", 15),
  MIN_30("30", "30 دقيقة", 30),
  MIN_60("60", "60 دقيقة", 60),
  MIN_90("90", "90 دقيقة", 90),
  END_OF_EPISODE("end", "عند نهاية الحلقة", -1)
}

/**
 * Lightweight shared Sleep Timer state holder.
 */
object SleepTimerManager {
  private val _optionFlow = MutableStateFlow(SleepTimerOption.OFF)
  val optionFlow: StateFlow<SleepTimerOption> = _optionFlow.asStateFlow()

  private val _targetEndMsFlow = MutableStateFlow(0L)
  val targetEndMsFlow: StateFlow<Long> = _targetEndMsFlow.asStateFlow()

  fun setOption(option: SleepTimerOption) {
    _optionFlow.value = option
    _targetEndMsFlow.value = if (option.durationMinutes > 0) {
      System.currentTimeMillis() + option.durationMinutes * 60_000L
    } else {
      0L
    }
  }

  fun clear() {
    _optionFlow.value = SleepTimerOption.OFF
    _targetEndMsFlow.value = 0L
  }

  fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
    val target = _targetEndMsFlow.value
    return target > 0L && nowMs >= target
  }
}
