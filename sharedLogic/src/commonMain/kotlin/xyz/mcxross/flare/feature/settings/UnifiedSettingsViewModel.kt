package xyz.mcxross.flare.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.store.DEFAULT_ENABLED_VENUE_IDS
import xyz.mcxross.flare.store.DEFAULT_GLOBAL_SLIPPAGE_BPS
import xyz.mcxross.flare.store.DEFAULT_VENUE_ID
import xyz.mcxross.flare.store.FlareAppState

data class UnifiedSettingsUiState(
  val defaultVenueId: String = DEFAULT_VENUE_ID,
  val enabledVenueIds: Set<String> = DEFAULT_ENABLED_VENUE_IDS,
  val globalSlippageBps: Int = DEFAULT_GLOBAL_SLIPPAGE_BPS,
  val venues: List<VenueSummary> = emptyList(),
) {
  fun isVenueEnabled(venueId: String): Boolean = venueId.lowercase() in enabledVenueIds

  fun canDisableVenue(venueId: String): Boolean =
    !isVenueEnabled(venueId) || enabledVenueIds.size > 1
}

/**
 * App-wide Settings controller for unified Flare: manages the preferred default venue tie-breaker,
 * enabled venues shown in Markets and Trade, and global maximum slippage synced to every venue.
 */
class UnifiedSettingsViewModel(
  private val host: FlareAppHost,
) : ViewModel() {
  private val fallbackState = MutableStateFlow(FlareAppState())
  private val appStateFlow = host.appStatePreferences?.values ?: fallbackState

  val uiState: StateFlow<UnifiedSettingsUiState> =
    combine(appStateFlow, host.observeVenueSummaries()) { appState, venues ->
        UnifiedSettingsUiState(
          defaultVenueId = appState.defaultVenueId,
          enabledVenueIds = appState.enabledVenueIds,
          globalSlippageBps = appState.globalSlippageBps,
          venues = venues,
        )
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UnifiedSettingsUiState(),
      )

  fun setDefaultVenue(venueId: String) {
    viewModelScope.launch {
      host.appStatePreferences?.setDefaultVenueId(venueId)
    }
  }

  fun setVenueEnabled(venueId: String, enabled: Boolean) {
    viewModelScope.launch {
      host.appStatePreferences?.setVenueEnabled(venueId, enabled)
    }
  }

  fun setGlobalSlippageBps(slippageBps: Int) {
    viewModelScope.launch {
      host.setGlobalSlippageBps(slippageBps)
    }
  }
}
