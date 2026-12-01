package xyz.mcxross.flare.store

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

data class FlareAppState(
  val activeVenueId: String = DEFAULT_VENUE_ID,
  val browsingAllowed: Boolean = false,
  val jevKeyConfigured: Boolean = false,
  val useJevConfluence: Boolean = false,
)

/**
 * Process-wide preferences shared across all venues in the unified Flare app: which venue is
 * currently selected, whether the person chose to explore markets before creating a wallet, and
 * app-wide JEV settings backed by the global vault slot.
 */
class AppStatePreferences(private val dataStore: DataStore<Preferences>) {
  private val lastEmitted = MutableStateFlow<FlareAppState?>(null)

  val latestValues: FlareAppState?
    get() = lastEmitted.value

  val values: Flow<FlareAppState> =
    dataStore.data
      .map { preferences ->
        FlareAppState(
          activeVenueId = preferences[ActiveVenueIdKey]?.takeIf(String::isNotBlank) ?: DEFAULT_VENUE_ID,
          browsingAllowed = preferences[BrowsingAllowedKey] ?: false,
          jevKeyConfigured = preferences[JevKeyConfiguredKey] ?: false,
          useJevConfluence = preferences[UseJevConfluenceKey] ?: false,
        )
      }
      .onEach { lastEmitted.value = it }

  suspend fun setActiveVenueId(venueId: String) {
    val clean = venueId.trim().lowercase()
    require(clean.isNotEmpty()) { "Venue id must not be blank" }
    dataStore.edit { it[ActiveVenueIdKey] = clean }
  }

  suspend fun setBrowsingAllowed(allowed: Boolean) {
    dataStore.edit { it[BrowsingAllowedKey] = allowed }
  }

  suspend fun setJevKeyConfigured(configured: Boolean) {
    dataStore.edit {
      it[JevKeyConfiguredKey] = configured
      if (!configured) it[UseJevConfluenceKey] = false
    }
  }

  suspend fun setUseJevConfluence(enabled: Boolean) {
    dataStore.edit { it[UseJevConfluenceKey] = enabled }
  }

  private companion object {
    val ActiveVenueIdKey = stringPreferencesKey("active_venue_id")
    val BrowsingAllowedKey = booleanPreferencesKey("browsing_allowed")
    val JevKeyConfiguredKey = booleanPreferencesKey("jev_key_configured")
    val UseJevConfluenceKey = booleanPreferencesKey("use_jev_confluence")
  }
}

const val DEFAULT_VENUE_ID = "decibel"
internal const val AppStatePreferencesFileName = "flare_app.preferences_pb"
