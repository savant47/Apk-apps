package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class EgyptianCity(
  val id: String,
  val nameAr: String,
  val lat: Double,
  val lon: Double,
  val tzOffsetHours: Double = 2.0
)

data class WeatherSnapshot(
  val cityId: String,
  val tempCelsius: Double,
  val weatherCode: Int,
  val isDay: Boolean,
  val updatedAtMs: Long
) {
  /**
   * Formats temperature strictly LTR-safe (e.g., "21°C" or "70°F") so RTL never flips it.
   */
  fun formatTemp(useFahrenheit: Boolean): String {
    val value = if (useFahrenheit) (tempCelsius * 9.0 / 5.0) + 32.0 else tempCelsius
    val unit = if (useFahrenheit) "°F" else "°C"
    return "\u2066${value.roundToInt()}$unit\u2069"
  }

  fun iconGlyph(): String = when (weatherCode) {
    0 -> if (isDay) "☀" else "🌙"
    1, 2 -> if (isDay) "⛅" else "☁"
    3 -> "☁"
    45, 48 -> "🌫"
    in 51..67, in 80..82 -> "🌧"
    in 71..77, 85, 86 -> "❄"
    in 95..99 -> "⛈"
    else -> if (isDay) "☀" else "🌙"
  }
}

/**
 * Lightweight Open-Meteo weather client (no API key required, single HTTP call on Dispatchers.IO).
 * Caches locally for 50 minutes; returns last cached snapshot or null quietly when offline.
 */
object WeatherClient {
  private const val PREFS_NAME = "asser_weather_cache_v1"
  private const val CACHE_TTL_MS = 50L * 60L * 1000L

  val EGYPTIAN_CITIES: List<EgyptianCity> = listOf(
    EgyptianCity("cairo", "القاهرة", 30.0444, 31.2357, 2.0),
    EgyptianCity("giza", "الجيزة", 30.0131, 31.2089, 2.0),
    EgyptianCity("alexandria", "الإسكندرية", 31.2001, 29.9187, 2.0),
    EgyptianCity("mansoura", "المنصورة", 31.0409, 31.3785, 2.0),
    EgyptianCity("arish", "العريش", 31.1321, 33.8033, 2.0),
    EgyptianCity("tanta", "طنطا", 30.7865, 31.0004, 2.0),
    EgyptianCity("zagazig", "الزقازيق", 30.5877, 31.5020, 2.0),
    EgyptianCity("ismailia", "الإسماعيلية", 30.5965, 32.2715, 2.0),
    EgyptianCity("portsaid", "بورسعيد", 31.2653, 32.3019, 2.0),
    EgyptianCity("suez", "السويس", 29.9668, 32.5498, 2.0),
    EgyptianCity("assiut", "أسيوط", 27.1809, 31.1837, 2.0),
    EgyptianCity("luxor", "الأقصر", 25.6872, 32.6396, 2.0),
    EgyptianCity("aswan", "أسوان", 24.0889, 32.8998, 2.0)
  )

  fun findCity(cityId: String?): EgyptianCity {
    return EGYPTIAN_CITIES.firstOrNull { it.id.equals(cityId, ignoreCase = true) }
      ?: EGYPTIAN_CITIES.first()
  }

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(6, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .callTimeout(8, TimeUnit.SECONDS)
      .build()
  }

  fun loadCached(context: Context, cityId: String): WeatherSnapshot? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val raw = prefs.getString("city_$cityId", null) ?: return null
    return try {
      val obj = JSONObject(raw)
      WeatherSnapshot(
        cityId = cityId,
        tempCelsius = obj.optDouble("temp", Double.NaN),
        weatherCode = obj.optInt("code", 0),
        isDay = obj.optBoolean("isDay", true),
        updatedAtMs = obj.optLong("updatedAtMs", 0L)
      ).takeIf { !it.tempCelsius.isNaN() }
    } catch (_: Throwable) {
      null
    }
  }

  suspend fun fetchIfNeeded(
    context: Context,
    cityId: String,
    forceRefresh: Boolean = false
  ): WeatherSnapshot? = withContext(Dispatchers.IO) {
    val city = findCity(cityId)
    val cached = loadCached(context, city.id)
    val now = System.currentTimeMillis()
    if (!forceRefresh && cached != null && (now - cached.updatedAtMs) < CACHE_TTL_MS) {
      return@withContext cached
    }
    val url = String.format(
      Locale.US,
      "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,is_day",
      city.lat,
      city.lon
    )
    try {
      val req = Request.Builder().url(url).get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext cached
        val body = resp.body?.string().orEmpty()
        if (body.isBlank()) return@withContext cached
        val cur = JSONObject(body).optJSONObject("current") ?: return@withContext cached
        val temp = cur.optDouble("temperature_2m", Double.NaN)
        if (temp.isNaN()) return@withContext cached
        val snap = WeatherSnapshot(
          cityId = city.id,
          tempCelsius = temp,
          weatherCode = cur.optInt("weather_code", 0),
          isDay = cur.optInt("is_day", 1) == 1,
          updatedAtMs = now
        )
        val saveJson = JSONObject()
          .put("temp", snap.tempCelsius)
          .put("code", snap.weatherCode)
          .put("isDay", snap.isDay)
          .put("updatedAtMs", snap.updatedAtMs)
          .toString()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putString("city_${city.id}", saveJson)
          .apply()
        snap
      }
    } catch (_: Throwable) {
      cached
    }
  }
}
