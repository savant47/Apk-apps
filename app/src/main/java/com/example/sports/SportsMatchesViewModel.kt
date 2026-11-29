package com.example.sports

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppDiagnosticsLogger
import com.example.data.TvPreferencesRepository
import com.example.model.MatchDetailsBundle
import com.example.model.MatchesFeedSnapshot
import com.example.model.MergedSportsMatch
import com.example.model.ResolvedSportsStream
import com.example.model.SportsStreamOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
@Stable
data class MatchesFeedUiState(
  val snapshot: MatchesFeedSnapshot? = null,
  val isLoading: Boolean = false,
  val isRefreshing: Boolean = false
)

@Immutable
@Stable
data class MatchDetailsUiState(
  val matchKey: String = "",
  val bundle: MatchDetailsBundle? = null,
  val isLoading: Boolean = false
)

/**
 * Owns all Matches network/scraping coroutines inside [viewModelScope] so navigating away
 * from MatchesScreen / MatchDetailsScreen or recomposing NEVER cancels an in-flight fetch
 * or reports "The coroutine scope left the composition" as a source error.
 */
class SportsMatchesViewModel(
  private val prefsRepository: TvPreferencesRepository,
  val sportsRepository: SportsMatchesRepository
) : ViewModel() {

  private val _feedState = MutableStateFlow(MatchesFeedUiState())
  val feedState: StateFlow<MatchesFeedUiState> = _feedState.asStateFlow()

  private val _detailsState = MutableStateFlow(MatchDetailsUiState())
  val detailsState: StateFlow<MatchDetailsUiState> = _detailsState.asStateFlow()

  private var activeFeedJob: Job? = null
  private var autoRefreshJob: Job? = null
  private var memoryDiagnosticsJob: Job? = null
  private var activeDetailsJob: Job? = null
  private var hasRequestedInitialFeed = false

  init {
    // React to sports source configuration changes (enable/disable/add/edit/delete/restore defaults)
    viewModelScope.launch {
      prefsRepository.sportsSourcesFlow.drop(1).collect {
        sportsRepository.invalidateCache(clearStaleCache = false)
        if (hasRequestedInitialFeed) {
          refreshFeed(forceRefresh = true)
        }
      }
    }
  }

  /**
   * Logs heap used/max, number of cards in memory, and fetch count to [AppDiagnosticsLogger].
   */
  fun logMemoryDiagnosticsSnapshot(trigger: String = "30s") {
    val rt = Runtime.getRuntime()
    val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(0L)
    val maxMb = (rt.maxMemory() / (1024L * 1024L)).coerceAtLeast(1L)
    val mergedCards = _feedState.value.snapshot?.allMatches?.size ?: sportsRepository.getCachedCardsCount()
    val rawCards = sportsRepository.getRawCachedCardsCount()
    val fetches = sportsRepository.getFetchCount()
    AppDiagnosticsLogger.log(
      tag = "Matches",
      message = "[MatchesMem] ($trigger) heap=${usedMb}/${maxMb}MB cards=$mergedCards rawCached=$rawCards fetches=$fetches",
      isError = false
    )
  }

  /**
   * Called by MatchesScreen when entering/leaving the Matches tab.
   * Starts initial load, 60-second auto-refresh, and 30-second memory heartbeat when visible;
   * pauses the periodic timers when hidden WITHOUT cancelling any already running feed fetch.
   */
  fun setMatchesTabVisible(visible: Boolean) {
    if (visible) {
      hasRequestedInitialFeed = true
      if (_feedState.value.snapshot == null) {
        refreshFeed(forceRefresh = false)
      }
      if (autoRefreshJob?.isActive != true) {
        autoRefreshJob = viewModelScope.launch {
          while (isActive) {
            delay(SportsMatchesRepository.CACHE_TTL_MS)
            refreshFeed(forceRefresh = true)
          }
        }
      }
      if (memoryDiagnosticsJob?.isActive != true) {
        memoryDiagnosticsJob = viewModelScope.launch {
          while (isActive) {
            delay(MEMORY_HEARTBEAT_INTERVAL_MS)
            logMemoryDiagnosticsSnapshot(trigger = "30s")
          }
        }
      }
    } else {
      autoRefreshJob?.cancel()
      autoRefreshJob = null
      memoryDiagnosticsJob?.cancel()
      memoryDiagnosticsJob = null
    }
  }

  fun refreshFeed(forceRefresh: Boolean = true) {
    if (activeFeedJob?.isActive == true && !forceRefresh) return
    val currentSnapshot = _feedState.value.snapshot
    _feedState.update {
      it.copy(
        isLoading = currentSnapshot == null,
        isRefreshing = currentSnapshot != null
      )
    }
    activeFeedJob = viewModelScope.launch {
      try {
        val fresh = sportsRepository.getMatchesFeed(
          forceRefresh = forceRefresh,
          onPartialUpdate = { partial ->
            _feedState.value = MatchesFeedUiState(
              snapshot = partial,
              isLoading = false,
              isRefreshing = partial.isPartial
            )
          }
        )
        _feedState.value = MatchesFeedUiState(
          snapshot = fresh,
          isLoading = false,
          isRefreshing = false
        )
        logMemoryDiagnosticsSnapshot(trigger = "post-fetch")
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Throwable) {
        _feedState.update { it.copy(isLoading = false, isRefreshing = false) }
      }
    }
  }

  fun loadMatchDetails(match: MergedSportsMatch, forceRefresh: Boolean = false) {
    val current = _detailsState.value
    if (!forceRefresh && current.matchKey == match.mergedKey && (current.bundle != null || current.isLoading)) {
      return
    }
    activeDetailsJob?.cancel()
    _detailsState.value = MatchDetailsUiState(
      matchKey = match.mergedKey,
      bundle = if (current.matchKey == match.mergedKey) current.bundle else null,
      isLoading = true
    )
    activeDetailsJob = viewModelScope.launch {
      try {
        val fetched = sportsRepository.fetchMatchDetailsBundle(match)
        if (_detailsState.value.matchKey == match.mergedKey) {
          _detailsState.value = MatchDetailsUiState(
            matchKey = match.mergedKey,
            bundle = fetched,
            isLoading = false
          )
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Throwable) {
        if (_detailsState.value.matchKey == match.mergedKey) {
          _detailsState.update { it.copy(isLoading = false) }
        }
      }
    }
  }

  fun invalidateCache() {
    sportsRepository.invalidateCache(clearStaleCache = false)
    if (hasRequestedInitialFeed) {
      refreshFeed(forceRefresh = true)
    }
  }

  suspend fun resolvePlayableStream(option: SportsStreamOption): ResolvedSportsStream {
    return sportsRepository.resolvePlayableStream(option)
  }

  companion object {
    const val MEMORY_HEARTBEAT_INTERVAL_MS = 30_000L

    fun factory(
      prefsRepository: TvPreferencesRepository,
      appContext: Context
    ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val repo = SportsMatchesRepository(
          prefsRepository = prefsRepository,
          appContext = appContext.applicationContext
        )
        return SportsMatchesViewModel(
          prefsRepository = prefsRepository,
          sportsRepository = repo
        ) as T
      }
    }
  }
}
