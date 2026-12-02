package xyz.mcxross.flare.store

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

data class FlareAppState(
  /** Preferred venue when an asset trades on multiple exchanges (configured in Settings). */
  val defaultVenueId: String = DEFAULT_VENUE_ID,
  /** Venues included in the unified Markets feed and Trade venue switcher. Never empty. */
  val enabledVenueIds: Set<String> = DEFAULT_ENABLED_VENUE_IDS,
  /**
   * Watchlisted canonical market IDs (e.g. `perp:BTC`, `spot:SOL/USDC`). Null until the person
   * edits favorites for the first time, letting the unified repository apply its default watchlist.
   */
  val favoriteCanonicalIds: Set<String>? = null,
  /** Global maximum market-order slippage in basis points synced across all venues. */
  val globalSlippageBps: Int = DEFAULT_GLOBAL_SLIPPAGE_BPS,
  val browsingAllowed: Boolean = false,
  /** True after the first-install motion intro has revealed Markets once on this device. */
  val hasSeenIntro: Boolean = false,
  val jevKeyConfigured: Boolean = false,
  val useJevConfluence: Boolean = false,
) {
  /** Alias preserved for call sites still reading the preferred venue id. */
  val activeVenueId: String
    get() = defaultVenueId
}

/**
 * Process-wide preferences shared across all venues in the unified Flare app: default venue
 * tie-breaker, enabled venues, canonical watchlist, global slippage, browsing flag, and app-wide
 * JEV settings backed by the global vault slot.
 */
class AppStatePreferences(private val dataStore: DataStore<Preferences>) {
  private val lastEmitted = MutableStateFlow<FlareAppState?>(null)

  val latestValues: FlareAppState?
    get() = lastEmitted.value

  val values: Flow<FlareAppState> =
    dataStore.data
      .map { preferences ->
        val defaultVenue =
          preferences[DefaultVenueIdKey]?.takeIf(String::isNotBlank)
            ?: preferences[LegacyActiveVenueIdKey]?.takeIf(String::isNotBlank)
            ?: DEFAULT_VENUE_ID
        val enabledVenues =
          preferences[EnabledVenueIdsKey]
            ?.split(',')
            ?.map { it.trim().lowercase() }
            ?.filter(String::isNotEmpty)
            ?.toSet()
            ?.takeIf(Set<String>::isNotEmpty) ?: DEFAULT_ENABLED_VENUE_IDS
        val favorites =
          if (preferences.contains(FavoriteCanonicalIdsKey)) {
            preferences[FavoriteCanonicalIdsKey]
              ?.split(',')
              ?.map(String::trim)
              ?.filter(String::isNotEmpty)
              ?.toSet() ?: emptySet()
          } else {
            null
          }
        val slippage =
          preferences[GlobalSlippageBpsKey]?.takeIf { it in 5..500 } ?: DEFAULT_GLOBAL_SLIPPAGE_BPS

        FlareAppState(
          defaultVenueId = defaultVenue,
          enabledVenueIds = enabledVenues,
          favoriteCanonicalIds = favorites,
          globalSlippageBps = slippage,
          browsingAllowed = preferences[BrowsingAllowedKey] ?: false,
          hasSeenIntro = preferences[HasSeenIntroKey] ?: false,
          jevKeyConfigured = preferences[JevKeyConfiguredKey] ?: false,
          useJevConfluence = preferences[UseJevConfluenceKey] ?: false,
        )
      }
      .onEach { lastEmitted.value = it }

  suspend fun setDefaultVenueId(venueId: String) {
    val clean = venueId.trim().lowercase()
    require(clean.isNotEmpty()) { "Venue id must not be blank" }
    dataStore.edit { prefs ->
      prefs[DefaultVenueIdKey] = clean
      prefs[LegacyActiveVenueIdKey] = clean
      // Selecting a venue as default ensures it is enabled.
      val current =
        prefs[EnabledVenueIdsKey]
          ?.split(',')
          ?.map { it.trim().lowercase() }
          ?.filter(String::isNotEmpty)
          ?.toMutableSet() ?: DEFAULT_ENABLED_VENUE_IDS.toMutableSet()
      if (current.add(clean)) {
        prefs[EnabledVenueIdsKey] = current.sorted().joinToString(",")
      }
    }
  }

  /** Backward-compatible alias that updates the preferred default venue. */
  suspend fun setActiveVenueId(venueId: String) = setDefaultVenueId(venueId)

  /**
   * Enables or disables a venue in the unified Markets feed & Trade switcher. Enforces that at
   * least one venue always remains enabled; if the default venue is disabled, promotes the first
   * remaining enabled venue as the new default.
   */
  suspend fun setVenueEnabled(venueId: String, enabled: Boolean) {
    val clean = venueId.trim().lowercase()
    require(clean.isNotEmpty()) { "Venue id must not be blank" }
    dataStore.edit { prefs ->
      val current =
        prefs[EnabledVenueIdsKey]
          ?.split(',')
          ?.map { it.trim().lowercase() }
          ?.filter(String::isNotEmpty)
          ?.toMutableSet() ?: DEFAULT_ENABLED_VENUE_IDS.toMutableSet()
      if (enabled) {
        current.add(clean)
      } else {
        if (current.size <= 1 && clean in current) return@edit
        current.remove(clean)
      }
      if (current.isEmpty()) return@edit
      val sorted = current.sorted()
      prefs[EnabledVenueIdsKey] = sorted.joinToString(",")
      val currentDefault =
        prefs[DefaultVenueIdKey]?.takeIf(String::isNotBlank)
          ?: prefs[LegacyActiveVenueIdKey]?.takeIf(String::isNotBlank)
          ?: DEFAULT_VENUE_ID
      if (currentDefault !in current) {
        val nextDefault = sorted.first()
        prefs[DefaultVenueIdKey] = nextDefault
        prefs[LegacyActiveVenueIdKey] = nextDefault
      }
    }
  }

  suspend fun setFavoriteCanonicalIds(ids: Set<String>) {
    dataStore.edit { prefs ->
      prefs[FavoriteCanonicalIdsKey] =
        ids.map(String::trim).filter(String::isNotEmpty).sorted().joinToString(",")
    }
  }

  suspend fun toggleFavoriteCanonicalId(canonicalId: String, seedDefaults: Set<String>) {
    val clean = canonicalId.trim()
    if (clean.isEmpty()) return
    dataStore.edit { prefs ->
      val current =
        if (prefs.contains(FavoriteCanonicalIdsKey)) {
          prefs[FavoriteCanonicalIdsKey]
            ?.split(',')
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.toMutableSet() ?: mutableSetOf()
        } else {
          seedDefaults.toMutableSet()
        }
      if (!current.remove(clean)) {
        current.add(clean)
      }
      prefs[FavoriteCanonicalIdsKey] = current.sorted().joinToString(",")
    }
  }

  suspend fun setGlobalSlippageBps(slippageBps: Int) {
    require(slippageBps in 5..500) { "Slippage must be between 5 and 500 bps" }
    dataStore.edit { it[GlobalSlippageBpsKey] = slippageBps }
  }

  suspend fun setBrowsingAllowed(allowed: Boolean) {
    dataStore.edit { it[BrowsingAllowedKey] = allowed }
  }

  suspend fun setHasSeenIntro(seen: Boolean) {
    dataStore.edit { it[HasSeenIntroKey] = seen }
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

  suspend fun readCachedMarketsSnapshotJson(): String? = lastCachedSnapshot

  private var lastCachedSnapshot: String? = null

  val cachedMarketsSnapshotJson: Flow<String?> =
    dataStore.data.map { it[CachedUnifiedMarketsKey] }.onEach { lastCachedSnapshot = it }

  suspend fun writeCachedMarketsSnapshotJson(json: String) {
    lastCachedSnapshot = json
    dataStore.edit { it[CachedUnifiedMarketsKey] = json }
  }

  private companion object {
    val DefaultVenueIdKey = stringPreferencesKey("default_venue_id")
    val LegacyActiveVenueIdKey = stringPreferencesKey("active_venue_id")
    val EnabledVenueIdsKey = stringPreferencesKey("enabled_venue_ids")
    val FavoriteCanonicalIdsKey = stringPreferencesKey("favorite_canonical_ids")
    val GlobalSlippageBpsKey = intPreferencesKey("global_slippage_bps")
    val BrowsingAllowedKey = booleanPreferencesKey("browsing_allowed")
    val HasSeenIntroKey = booleanPreferencesKey("has_seen_intro")
    val JevKeyConfiguredKey = booleanPreferencesKey("jev_key_configured")
    val UseJevConfluenceKey = booleanPreferencesKey("use_jev_confluence")
    val CachedUnifiedMarketsKey = stringPreferencesKey("cached_unified_markets_v1")
  }
}

const val DEFAULT_VENUE_ID = "decibel"
const val DEFAULT_GLOBAL_SLIPPAGE_BPS = 50
val DEFAULT_ENABLED_VENUE_IDS: Set<String> = setOf("decibel", "hyperliquid", "jupiter")
internal const val AppStatePreferencesFileName = "flare_app.preferences_pb"
