package com.example.data

import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

data class PrayerTimeEntry(
  val id: String,
  val nameAr: String,
  val hour: Int,
  val minute: Int
) {
  val totalMinutes: Int get() = hour * 60 + minute

  fun format(use24Hour: Boolean): String {
    return if (use24Hour) {
      String.format(Locale.US, "%02d:%02d", hour, minute)
    } else {
      val h12 = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
      }
      val period = if (hour < 12) "ص" else "م"
      String.format(Locale.US, "%d:%02d %s", h12, minute, period)
    }
  }
}

data class NextPrayerInfo(
  val entry: PrayerTimeEntry,
  val minutesRemaining: Int
) {
  fun shortLabel(): String {
    val h = minutesRemaining / 60
    val m = minutesRemaining % 60
    return if (h > 0) "${entry.nameAr} بعد ${h}س ${m}د" else "${entry.nameAr} بعد ${m}د"
  }
}

/**
 * Pure offline prayer-times calculator using the Egyptian General Authority of Survey method
 * (Fajr 19.5°, Isha 17.5°, Shafi'i Asr). Zero GPS or network calls required.
 */
object PrayerTimesCalculator {
  private fun deg2rad(d: Double) = d * PI / 180.0
  private fun rad2deg(r: Double) = r * 180.0 / PI
  private fun fixHour(a: Double): Double {
    var h = a - 24.0 * floor(a / 24.0)
    if (h < 0) h += 24.0
    return h
  }
  private fun fixAngle(a: Double): Double {
    var x = a - 360.0 * floor(a / 360.0)
    if (x < 0) x += 360.0
    return x
  }

  private fun julianDate(year: Int, month: Int, day: Int): Double {
    var y = year
    var m = month
    if (m <= 2) { y -= 1; m += 12 }
    val a = floor(y / 100.0)
    val b = 2.0 - a + floor(a / 4.0)
    return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5
  }

  private fun sunDeclAndEqT(jd: Double): Pair<Double, Double> {
    val d = jd - 2451545.0
    val g = fixAngle(357.529 + 0.98560028 * d)
    val q = fixAngle(280.459 + 0.98564736 * d)
    val l = fixAngle(q + 1.915 * sin(deg2rad(g)) + 0.020 * sin(deg2rad(2 * g)))
    val e = 23.439 - 0.00000036 * d
    val ra = rad2deg(atan(cos(deg2rad(e)) * tan(deg2rad(l)))) / 15.0
    val eqt = q / 15.0 - fixHour(ra + (if (cos(deg2rad(l)) < 0) 12.0 else 0.0))
    val decl = rad2deg(asin(sin(deg2rad(e)) * sin(deg2rad(l))))
    return decl to eqt
  }

  private fun hourAngle(lat: Double, decl: Double, altDeg: Double): Double {
    val cosHa = (sin(deg2rad(altDeg)) - sin(deg2rad(lat)) * sin(deg2rad(decl))) /
      (cos(deg2rad(lat)) * cos(deg2rad(decl)))
    return rad2deg(acos(cosHa.coerceIn(-1.0, 1.0))) / 15.0
  }

  fun calculateForCity(city: EgyptianCity, cal: Calendar = Calendar.getInstance()): List<PrayerTimeEntry> {
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1
    val day = cal.get(Calendar.DAY_OF_MONTH)
    val jd = julianDate(year, month, day) - city.lon / (15.0 * 24.0)
    val (decl, eqt) = sunDeclAndEqT(jd + 0.5)
    val tz = (cal.timeZone.getOffset(cal.timeInMillis) / 3600000.0)
    val noon = fixHour(12.0 + tz - city.lon / 15.0 - eqt)

    val fajrH = fixHour(noon - hourAngle(city.lat, decl, -19.5))
    val dhuhrH = fixHour(noon + 1.0 / 60.0)
    val asrAlt = -rad2deg(atan(1.0 / (1.0 + tan(deg2rad(kotlin.math.abs(city.lat - decl))))))
    val asrH = fixHour(noon + hourAngle(city.lat, decl, -asrAlt))
    val maghribH = fixHour(noon + hourAngle(city.lat, decl, -0.833))
    val ishaH = fixHour(noon + hourAngle(city.lat, decl, -17.5))

    fun toEntry(id: String, nameAr: String, decimalHour: Double): PrayerTimeEntry {
      val totalMin = (decimalHour * 60.0 + 0.5).toInt()
      return PrayerTimeEntry(id, nameAr, (totalMin / 60) % 24, totalMin % 60)
    }

    return listOf(
      toEntry("fajr", "الفجر", fajrH),
      toEntry("dhuhr", "الظهر", dhuhrH),
      toEntry("asr", "العصر", asrH),
      toEntry("maghrib", "المغرب", maghribH),
      toEntry("isha", "العشاء", ishaH)
    )
  }

  fun findNextPrayer(city: EgyptianCity, cal: Calendar = Calendar.getInstance()): NextPrayerInfo {
    val todayTimes = calculateForCity(city, cal)
    val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    val upcoming = todayTimes.firstOrNull { it.totalMinutes > nowMin }
    if (upcoming != null) {
      return NextPrayerInfo(upcoming, upcoming.totalMinutes - nowMin)
    }
    val tomorrow = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
    val fajrTomorrow = calculateForCity(city, tomorrow).first()
    return NextPrayerInfo(fajrTomorrow, (24 * 60 - nowMin) + fajrTomorrow.totalMinutes)
  }
}
