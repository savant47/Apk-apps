package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * A single TMDB-ID-based embed provider.
 * Each provider uses a single template string for movie and series paths so a domain change is one line.
 */
data class TmdbEmbedProvider(
  val id: String,
  val displayName: String,
  val movieUrlTemplate: String,
  val seriesUrlTemplate: String,
  val defaultEnabled: Boolean = true
) {
  fun buildUrl(tmdbId: Int, isMovie: Boolean, season: Int = 1, episode: Int = 1): String {
    if (tmdbId <= 0) return ""
    val safeSeason = season.coerceAtLeast(1)
    val safeEpisode = episode.coerceAtLeast(1)
    val template = if (isMovie) movieUrlTemplate else seriesUrlTemplate
    return template
      .replace("{id}", tmdbId.toString())
      .replace("{s}", safeSeason.toString())
      .replace("{e}", safeEpisode.toString())
  }
}

data class TmdbEmbedProviderState(
  val provider: TmdbEmbedProvider,
  val enabled: Boolean,
  val successCount: Int,
  val failedForCurrentEpisode: Boolean = false
)

/**
 * Registry, toggle preferences, per-provider success counters, and per-episode failure markers
 * for the 19 TMDB-ID-based embed providers.
 * All providers route through the existing WebView capture -> ExoPlayer path unchanged.
 */
object TmdbEmbedProviders {
  private const val PREFS_NAME = "tmdb_embed_providers_prefs"
  private const val KEY_ENABLED_PREFIX = "enabled_"
  private const val KEY_SUCCESS_PREFIX = "success_"

  // One template string per movie and series path (change a domain in one line).
  val ALL: List<TmdbEmbedProvider> = listOf(
    TmdbEmbedProvider(
      id = "vixsrc",
      displayName = "VixSrc",
      movieUrlTemplate = "https://vixsrc.to/movie/{id}",
      seriesUrlTemplate = "https://vixsrc.to/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidy",
      displayName = "Vidy",
      movieUrlTemplate = "https://www.vidy.st/movie/{id}",
      seriesUrlTemplate = "https://www.vidy.st/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "moviesapi",
      displayName = "MoviesAPI",
      movieUrlTemplate = "https://moviesapi.to/movie/{id}",
      seriesUrlTemplate = "https://moviesapi.to/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidcore",
      displayName = "VidCore",
      movieUrlTemplate = "https://vidcore.io/movie/{id}",
      seriesUrlTemplate = "https://vidcore.io/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidfast",
      displayName = "VidFast",
      movieUrlTemplate = "https://vidfast.vc/movie/{id}",
      seriesUrlTemplate = "https://vidfast.vc/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidly",
      displayName = "Vidly",
      movieUrlTemplate = "https://vidly.pro/movie/{id}",
      seriesUrlTemplate = "https://vidly.pro/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "streamrip",
      displayName = "StreamRip",
      movieUrlTemplate = "https://streamrip.fun/movie/{id}",
      seriesUrlTemplate = "https://streamrip.fun/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidsrc_ru",
      displayName = "VidSrc.ru",
      movieUrlTemplate = "https://vidsrc.ru/movie/{id}",
      seriesUrlTemplate = "https://vidsrc.ru/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidsrc_mov",
      displayName = "VidSrc",
      movieUrlTemplate = "https://vidsrc.mov/movie/{id}",
      seriesUrlTemplate = "https://vidsrc.mov/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "cinesrc",
      displayName = "CineSrc",
      movieUrlTemplate = "https://cinesrc.st/movie/{id}",
      seriesUrlTemplate = "https://cinesrc.st/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidgold",
      displayName = "VidGold",
      movieUrlTemplate = "https://vidgold.net/movie/{id}",
      seriesUrlTemplate = "https://vidgold.net/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidmario",
      displayName = "VidMario",
      movieUrlTemplate = "https://vidmario.net/movie/{id}",
      seriesUrlTemplate = "https://vidmario.net/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidbolt",
      displayName = "VidBolt",
      movieUrlTemplate = "https://vidbolt.pro/movie/{id}",
      seriesUrlTemplate = "https://vidbolt.pro/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidzee",
      displayName = "VidZee",
      movieUrlTemplate = "https://vidzee.site/movie/{id}",
      seriesUrlTemplate = "https://vidzee.site/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidrift",
      displayName = "VidRift",
      movieUrlTemplate = "https://embed.vidrift.net/movie/{id}",
      seriesUrlTemplate = "https://embed.vidrift.net/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidup",
      displayName = "VidUp",
      movieUrlTemplate = "https://vidup.to/movie/{id}",
      seriesUrlTemplate = "https://vidup.to/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "vidlove",
      displayName = "VidLove",
      movieUrlTemplate = "https://player.vidlove.cc/movie/{id}",
      seriesUrlTemplate = "https://player.vidlove.cc/tv/{id}/{s}/{e}"
    ),
    TmdbEmbedProvider(
      id = "superembed",
      displayName = "SuperEmbed",
      movieUrlTemplate = "https://multiembed.mov/?video_id={id}&tmdb=1",
      seriesUrlTemplate = "https://multiembed.mov/?video_id={id}&tmdb=1&s={s}&e={e}"
    ),
    TmdbEmbedProvider(
      id = "cno",
      displayName = "Cno",
      movieUrlTemplate = "https://cno.to/watch/{id}",
      seriesUrlTemplate = "https://cno.to/watch/show/{id}/{s}/{e}"
    )
  )

  private val episodeFailures = ConcurrentHashMap<String, Boolean>()
  private val _stateVersion = MutableStateFlow(0)
  val stateVersion: StateFlow<Int> = _stateVersion.asStateFlow()

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun episodeKey(tmdbId: Int, isMovie: Boolean, season: Int, episode: Int, providerId: String): String {
    return if (isMovie) {
      "m_${tmdbId}_$providerId"
    } else {
      "s_${tmdbId}_${season.coerceAtLeast(1)}_${episode.coerceAtLeast(1)}_$providerId"
    }
  }

  fun isEnabled(context: Context, providerId: String): Boolean {
    val provider = ALL.firstOrNull { it.id == providerId } ?: return false
    return prefs(context).getBoolean(KEY_ENABLED_PREFIX + providerId, provider.defaultEnabled)
  }

  fun setEnabled(context: Context, providerId: String, enabled: Boolean) {
    prefs(context).edit().putBoolean(KEY_ENABLED_PREFIX + providerId, enabled).apply()
    _stateVersion.value += 1
  }

  fun getSuccessCount(context: Context, providerId: String): Int {
    return prefs(context).getInt(KEY_SUCCESS_PREFIX + providerId, 0)
  }

  fun recordSuccess(context: Context, providerId: String) {
    val p = prefs(context)
    val next = p.getInt(KEY_SUCCESS_PREFIX + providerId, 0) + 1
    p.edit().putInt(KEY_SUCCESS_PREFIX + providerId, next).apply()
    _stateVersion.value += 1
  }

  fun recordSuccessByUrl(context: Context, url: String) {
    val lower = url.lowercase()
    val match = ALL.firstOrNull { p ->
      val host = p.movieUrlTemplate
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore("/")
        .lowercase()
      host.isNotBlank() && lower.contains(host)
    }
    if (match != null) {
      recordSuccess(context, match.id)
    }
  }

  fun markFailedForEpisode(
    tmdbId: Int,
    isMovie: Boolean,
    season: Int,
    episode: Int,
    providerId: String
  ) {
    if (tmdbId <= 0) return
    episodeFailures[episodeKey(tmdbId, isMovie, season, episode, providerId)] = true
    _stateVersion.value += 1
  }

  fun hasFailedForEpisode(
    tmdbId: Int,
    isMovie: Boolean,
    season: Int,
    episode: Int,
    providerId: String
  ): Boolean {
    if (tmdbId <= 0) return false
    return episodeFailures[episodeKey(tmdbId, isMovie, season, episode, providerId)] == true
  }

  /**
   * Returns all providers with toggle state & success counter, sorted so higher success counts
   * appear first and dead ones sink to the bottom automatically.
   */
  fun getAllStates(
    context: Context,
    tmdbId: Int = 0,
    isMovie: Boolean = true,
    season: Int = 1,
    episode: Int = 1
  ): List<TmdbEmbedProviderState> {
    val p = prefs(context)
    return ALL.mapIndexed { idx, provider ->
      val enabled = p.getBoolean(KEY_ENABLED_PREFIX + provider.id, provider.defaultEnabled)
      val count = p.getInt(KEY_SUCCESS_PREFIX + provider.id, 0)
      val failed = hasFailedForEpisode(tmdbId, isMovie, season, episode, provider.id)
      Pair(
        idx,
        TmdbEmbedProviderState(
          provider = provider,
          enabled = enabled,
          successCount = count,
          failedForCurrentEpisode = failed
        )
      )
    }
      .sortedWith(
        compareByDescending<Pair<Int, TmdbEmbedProviderState>> { !it.second.failedForCurrentEpisode }
          .thenByDescending { it.second.successCount }
          .thenBy { it.first }
      )
      .map { it.second }
  }

  /**
   * Returns only enabled providers, sorted by success count descending (failed for this episode sink to bottom).
   */
  fun getEnabledStates(
    context: Context,
    tmdbId: Int = 0,
    isMovie: Boolean = true,
    season: Int = 1,
    episode: Int = 1
  ): List<TmdbEmbedProviderState> {
    return getAllStates(context, tmdbId, isMovie, season, episode).filter { it.enabled }
  }
}
