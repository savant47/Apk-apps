package com.example.ui

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppColors
import com.example.ui.theme.AppRadius
import com.example.ui.theme.toWesternDigits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Lightweight, WebView-free Surah Al-Kahf reader designed for walking in place
 * on both Android 7.1.2 (1 GB RAM) TV boxes and Android 13 phones.
 *
 * - Fetches Surah Al-Kahf (18) once from api.alquran.cloud and caches offline locally.
 * - Keeps screen on (`FLAG_KEEP_SCREEN_ON`) while open.
 * - Adjustable Arabic font size, optional auto-scroll (slow / medium / fast), and walking timer.
 */
@Composable
fun SurahAlKahfScreen(
  onBack: () -> Unit
) {
  BackHandler(onBack = onBack)
  val context = LocalContext.current
  val backFocus = remember { FocusRequester() }
  val listState = rememberLazyListState()
  val readerScope = rememberCoroutineScope()

  var ayahs by remember { mutableStateOf<List<String>>(emptyList()) }
  var isLoading by remember { mutableStateOf(true) }
  var errorText by remember { mutableStateOf<String?>(null) }

  var fontSizeSp by remember { mutableFloatStateOf(26f) }
  var autoScrollEnabled by remember { mutableStateOf(false) }
  var scrollSpeedIndex by remember { mutableIntStateOf(0) } // 0=بطيء, 1=متوسط, 2=سريع
  var walkSeconds by remember { mutableIntStateOf(0) }

  val speedLabels = listOf("بطيء", "متوسط", "سريع")
  val speedPxPerTick = listOf(1.2f, 2.5f, 4.5f)

  // Keep screen on while reading
  DisposableEffect(Unit) {
    val window = (context as? Activity)?.window
    window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    onDispose {
      window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }

  // Load offline cache or fetch once
  LaunchedEffect(Unit) {
    isLoading = true
    errorText = null
    val loaded = loadOrFetchSurahAlKahf(context)
    if (loaded.isNotEmpty()) {
      ayahs = loaded
    } else {
      errorText = "تعذر تحميل سورة الكهف حالياً. تأكد من الاتصال بالإنترنت للمرة الأولى فقط (بعدها تُحفظ أوفلاين)."
    }
    isLoading = false
  }

  // Auto-scroll loop
  LaunchedEffect(autoScrollEnabled, scrollSpeedIndex) {
    while (autoScrollEnabled) {
      delay(40L)
      runCatching { listState.scrollBy(speedPxPerTick[scrollSpeedIndex]) }
    }
  }

  // Walking timer
  LaunchedEffect(Unit) {
    while (true) {
      delay(1_000L)
      walkSeconds += 1
    }
  }

  val walkTimeLabel = String.format(Locale.US, "%02d:%02d", walkSeconds / 60, walkSeconds % 60)

  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .background(AppColors.Background)
        .statusBarsPadding()
        .navigationBarsPadding()
    ) {
      AppFullScreenHeader(
        title = "سورة الكهف",
        subtitle = "وقت المشي: $walkTimeLabel".toWesternDigits(),
        onBack = onBack,
        backButtonFocusRequester = backFocus
      )

      // Compact reader controls bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        AppOutlineButton(
          text = "خط +",
          onClick = { fontSizeSp = (fontSizeSp + 3f).coerceAtMost(48f) }
        )
        AppOutlineButton(
          text = "خط -",
          onClick = { fontSizeSp = (fontSizeSp - 3f).coerceAtLeast(18f) }
        )
        AppPrimaryButton(
          text = if (autoScrollEnabled) "إيقاف التمرير" else "تمرير تلقائي",
          onClick = { autoScrollEnabled = !autoScrollEnabled }
        )
        AppOutlineButton(
          text = speedLabels[scrollSpeedIndex],
          onClick = { scrollSpeedIndex = (scrollSpeedIndex + 1) % speedLabels.size }
        )
        AppOutlineButton(
          text = "▲",
          onClick = { readerScope.launch { runCatching { listState.scrollBy(-320f) } } }
        )
        AppOutlineButton(
          text = "▼",
          onClick = { readerScope.launch { runCatching { listState.scrollBy(320f) } } }
        )
      }

      when {
        isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(color = AppColors.Accent)
        }
        errorText != null -> Box(
          modifier = Modifier.fillMaxSize().padding(24.dp),
          contentAlignment = Alignment.Center
        ) {
          Text(
            text = errorText!!,
            color = AppColors.TextSecondary,
            fontSize = 15.sp,
            textAlign = TextAlign.Center
          )
        }
        else -> LazyColumn(
          state = listState,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
          verticalArrangement = Arrangement.spacedBy(18.dp),
          modifier = Modifier
            .fillMaxSize()
            .universalVerticalMouseScroll(listState)
        ) {
          item(key = "bismillah") {
            Text(
              text = "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ",
              color = AppColors.Accent,
              fontSize = (fontSizeSp + 2f).sp,
              fontWeight = FontWeight.Bold,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            )
          }
          itemsIndexed(ayahs, key = { idx, _ -> "ayah_$idx" }) { idx, text ->
            Surface(
              color = AppColors.Surface,
              shape = AppRadius.CardShape,
              modifier = Modifier.fillMaxWidth()
            ) {
              Text(
                text = "$text ﴿${idx + 1}﴾".toWesternDigits(),
                color = AppColors.TextPrimary,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * 1.7f).sp,
                textAlign = TextAlign.Right,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
              )
            }
          }
        }
      }
    }
  }
}

private suspend fun loadOrFetchSurahAlKahf(context: Context): List<String> = withContext(Dispatchers.IO) {
  val cacheFile = File(context.filesDir, "surah_al_kahf_v1.json")
  if (cacheFile.exists()) {
    try {
      val arr = org.json.JSONArray(cacheFile.readText(Charsets.UTF_8))
      val list = ArrayList<String>(arr.length())
      for (i in 0 until arr.length()) list.add(arr.getString(i))
      if (list.isNotEmpty()) return@withContext list
    } catch (_: Throwable) {}
  }
  return@withContext try {
    val client = OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .build()
    val req = Request.Builder()
      .url("https://api.alquran.cloud/v1/surah/18/quran-simple-enhanced")
      .get()
      .build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) return@withContext emptyList()
      val body = resp.body?.string().orEmpty()
      val ayahsArr = JSONObject(body).optJSONObject("data")?.optJSONArray("ayahs") ?: return@withContext emptyList()
      val out = ArrayList<String>(ayahsArr.length())
      val saveArr = org.json.JSONArray()
      for (i in 0 until ayahsArr.length()) {
        val text = ayahsArr.getJSONObject(i).optString("text", "").trim()
        if (text.isNotBlank()) {
          out.add(text)
          saveArr.put(text)
        }
      }
      if (out.isNotEmpty()) {
        runCatching { cacheFile.writeText(saveArr.toString(), Charsets.UTF_8) }
      }
      out
    }
  } catch (_: Throwable) {
    emptyList()
  }
}
