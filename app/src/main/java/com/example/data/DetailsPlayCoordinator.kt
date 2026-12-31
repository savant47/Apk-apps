package com.example.data

/**
 * Shared, resettable state & helpers for one-tap playback launched directly from [WorkDetailScreen].
 */
object DetailsPlayCoordinator {
  const val LOADING_TEXT_AR = "جاري تجهيز المصادر..."

  data class PrepState(
    val isPreparing: Boolean = false,
    val title: String = "",
    val portalLabel: String = ""
  )

  fun startPreparing(title: String, portalLabel: String = ""): PrepState =
    PrepState(isPreparing = true, title = title, portalLabel = portalLabel)

  fun clearPreparing(): PrepState = PrepState()

  fun logPlayTap(
    title: String,
    isMovie: Boolean,
    season: Int,
    episode: Int
  ) {
    val typeLabel = if (isMovie) "movie" else "tv"
    AppDiagnosticsLogger.log(
      "PLAY_TAP",
      "[PLAY_TAP] source=details title='$title' type=$typeLabel s=$season e=$episode"
    )
  }
}
