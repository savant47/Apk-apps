package com.example.data

import com.example.model.ScrapedSeriesStructure
import com.example.model.SearchResultItem
import com.example.model.StreamingPortal

/**
 * 1GB-RAM-safe bounded in-memory LRU cache for parsed series/episode structures
 * and Page-1 search results, with strict TTLs and instant eviction on OS memory trim.
 */
object InMemoryScrapeCache {

  private const val MAX_SERIES_ENTRIES = 15
  private const val SERIES_TTL_MS = 15L * 60_000L

  private const val MAX_SEARCH_ENTRIES = 10
  private const val SEARCH_TTL_MS = 5L * 60_000L

  private data class TimedEntry<T>(
    val value: T,
    val cachedAtMs: Long
  )

  private val seriesCache = object : LinkedHashMap<String, TimedEntry<ScrapedSeriesStructure>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedEntry<ScrapedSeriesStructure>>?): Boolean {
      return size > MAX_SERIES_ENTRIES
    }
  }

  private val searchCache = object : LinkedHashMap<String, TimedEntry<List<SearchResultItem>>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedEntry<List<SearchResultItem>>>?): Boolean {
      return size > MAX_SEARCH_ENTRIES
    }
  }

  private fun buildSeriesKey(
    portal: StreamingPortal,
    pageUrl: String,
    season: Int,
    episode: Int
  ): String {
    val cleanUrl = pageUrl.trim().trimEnd('/').lowercase()
    return "${portal.id}|$cleanUrl|s${season}e${episode}"
  }

  private fun buildSearchKey(
    portal: StreamingPortal,
    query: String,
    mediaType: String?,
    targetSeason: Int
  ): String {
    val normQ = query.trim().lowercase()
    val normType = mediaType?.trim()?.lowercase().orEmpty()
    return "${portal.id}|$normQ|$normType|s$targetSeason"
  }

  fun getSeries(
    portal: StreamingPortal,
    pageUrl: String,
    season: Int,
    episode: Int
  ): ScrapedSeriesStructure? {
    val key = buildSeriesKey(portal, pageUrl, season, episode)
    val now = System.currentTimeMillis()
    synchronized(seriesCache) {
      val entry = seriesCache[key] ?: return null
      if (now - entry.cachedAtMs > SERIES_TTL_MS) {
        seriesCache.remove(key)
        return null
      }
      return entry.value
    }
  }

  fun putSeries(
    portal: StreamingPortal,
    pageUrl: String,
    season: Int,
    episode: Int,
    value: ScrapedSeriesStructure
  ) {
    if (value.watchServers.isEmpty() && value.episodes.isEmpty() && value.directStreamUrl.isBlank()) {
      return
    }
    val key = buildSeriesKey(portal, pageUrl, season, episode)
    val now = System.currentTimeMillis()
    synchronized(seriesCache) {
      seriesCache[key] = TimedEntry(value, now)
    }
  }

  fun getSearchPageOne(
    portal: StreamingPortal,
    query: String,
    mediaType: String?,
    targetSeason: Int
  ): List<SearchResultItem>? {
    val key = buildSearchKey(portal, query, mediaType, targetSeason)
    val now = System.currentTimeMillis()
    synchronized(searchCache) {
      val entry = searchCache[key] ?: return null
      if (now - entry.cachedAtMs > SEARCH_TTL_MS) {
        searchCache.remove(key)
        return null
      }
      return entry.value
    }
  }

  fun putSearchPageOne(
    portal: StreamingPortal,
    query: String,
    mediaType: String?,
    targetSeason: Int,
    items: List<SearchResultItem>
  ) {
    if (items.isEmpty()) return
    val key = buildSearchKey(portal, query, mediaType, targetSeason)
    val now = System.currentTimeMillis()
    synchronized(searchCache) {
      searchCache[key] = TimedEntry(items, now)
    }
  }

  fun evictAll(reason: String = "memory_trim") {
    val sCount: Int
    val qCount: Int
    synchronized(seriesCache) {
      sCount = seriesCache.size
      seriesCache.clear()
    }
    synchronized(searchCache) {
      qCount = searchCache.size
      searchCache.clear()
    }
    if (sCount > 0 || qCount > 0) {
      AppDiagnosticsLogger.log(
        "ScrapeCache",
        "[LRU_CACHE_EVICT] reason=$reason clearedSeries=$sCount clearedSearch=$qCount"
      )
    }
  }
}
