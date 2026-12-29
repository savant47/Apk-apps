package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.PrayerTimesCalculator
import com.example.data.TvPreferencesRepository
import com.example.data.WeatherClient
import com.example.data.WeatherSnapshot
import com.example.ui.theme.AppColors
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Isolated leaf widget rendering:
 * - Clock (12h ص/م or 24h)
 * - Weather icon + LTR-safe temperature (Open-Meteo, 50m cache)
 * - Optional next-prayer countdown ONLY when BOTH master prayer toggle and countdown toggle are ON.
 * Reads time ticks inside this leaf composable so parent Home/TopBar never recomposes every minute.
 */
@Composable
fun ClockWeatherWidget(
  repository: TvPreferencesRepository,
  compact: Boolean = false,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val showClock by repository.showClockFlow.collectAsState()
  val use24Hour by repository.clockUse24HourFlow.collectAsState()
  val showWeather by repository.showWeatherFlow.collectAsState()
  val useFahrenheit by repository.weatherUseFahrenheitFlow.collectAsState()
  val cityId by repository.selectedCityIdFlow.collectAsState()
  val prayerMasterEnabled by repository.prayerTimesEnabledFlow.collectAsState()
  val showPrayerCountdown by repository.prayerShowCountdownFlow.collectAsState()

  if (!showClock && !showWeather && !(prayerMasterEnabled && showPrayerCountdown)) {
    return
  }

  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(30_000L)
      nowMs = System.currentTimeMillis()
    }
  }

  var weather by remember(cityId) { mutableStateOf<WeatherSnapshot?>(WeatherClient.loadCached(context, cityId)) }
  LaunchedEffect(cityId, showWeather) {
    if (showWeather) {
      val fresh = WeatherClient.fetchIfNeeded(context, cityId, forceRefresh = false)
      if (fresh != null) weather = fresh
    }
  }

  val formattedClock = remember(nowMs, use24Hour) {
    if (use24Hour) {
      SimpleDateFormat("HH:mm", Locale.US).format(Date(nowMs))
    } else {
      val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
      val h = cal.get(Calendar.HOUR_OF_DAY)
      val m = cal.get(Calendar.MINUTE)
      val h12 = when {
        h == 0 -> 12
        h > 12 -> h - 12
        else -> h
      }
      val period = if (h < 12) "ص" else "م"
      String.format(Locale.US, "%d:%02d %s", h12, m, period)
    }
  }

  val nextPrayerLabel = remember(nowMs, cityId, prayerMasterEnabled, showPrayerCountdown) {
    if (prayerMasterEnabled && showPrayerCountdown) {
      val city = WeatherClient.findCity(cityId)
      PrayerTimesCalculator.findNextPrayer(city).shortLabel().toWesternDigits()
    } else {
      ""
    }
  }

  Column(
    modifier = modifier,
    horizontalAlignment = if (compact) Alignment.End else Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (showClock) {
        Text(
          text = formattedClock,
          color = AppColors.TextPrimary,
          fontSize = if (compact) 13.sp else 16.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1
        )
      }
      if (showWeather && weather != null) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Text(
            text = "${weather!!.iconGlyph()} ${weather!!.formatTemp(useFahrenheit)}",
            color = AppColors.Accent,
            fontSize = if (compact) 12.sp else 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
          )
        }
      }
    }
    if (nextPrayerLabel.isNotBlank()) {
      Text(
        text = nextPrayerLabel,
        color = AppColors.TextSecondary,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1
      )
    }
  }
}
