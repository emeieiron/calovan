package com.calovan.app.data

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** Backoff between attempts to restore a live market feed. */
const val RECONNECT_BASE_DELAY_MS = 2_000L
const val RECONNECT_MAX_DELAY_MS = 30_000L

/**
 * Process-wide canonical multi-venue markets repository backed by `flare-edge-worker`
 * (`/v1/markets` + `/v1/stream`), with instant cached cold start via [AppStatePreferences] and
 * automatic client-side fallback/supplementation when a venue or the edge worker is degraded.
 */
class UnifiedMarketsRepository(
  private val client: UnifiedMarketsClient,
  private val appStatePreferences: AppStatePreferences?,
  private val fallbackVenueSnapshots: suspend () -> Map<String, List<MarketQuote>> = { emptyMap() },
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
  }
  private val refreshMutex = Mutex()
  private var lastEtag: String? = null

  private val rawSnapshot = MutableStateFlow(UnifiedMarketsSnapshotDto())
  private val supplementaryListings = MutableStateFlow<Map<String, List<VenueListing>>>(emptyMap())
  private val statusState = MutableStateFlow(RepositoryStatus())

  private data class RepositoryStatus(
    val loading: Boolean = true,
    val stale: Boolean = true,
    val error: String? = null,
    val hydrated: Boolean = false,
  )

  private val appStateFlow =
    appStatePreferences?.values ?: MutableStateFlow(com.calovan.app.store.CalovanAppState())

  /** Each market's last projection, reused while it and the venues and favorites are unchanged. */
  private var projections: Map<String, Projection> = emptyMap()
  private var projectionInputs: Pair<Set<String>, Set<String>>? = null

  private class Projection(val source: CanonicalMarket, val projected: CanonicalMarket?)

  val catalog: StateFlow<UnifiedMarketCatalog> =
    combine(rawSnapshot, supplementaryListings, statusState, appStateFlow) {
        snapshot,
        supplement,
        status,
        appState ->
        val enabled = appState.enabledVenueIds.ifEmpty { DEFAULT_ENABLED_VENUE_IDS }
        val favorites = appState.favoriteCanonicalIds ?: DEFAULT_CANONICAL_WATCHLIST
        val mergedMarkets = buildProjectedMarkets(snapshot, supplement, enabled, favorites)
        UnifiedMarketCatalog(
          markets = mergedMarkets,
          venueHealth = snapshot.venueHealth,
          updatedAtMs = snapshot.generatedAtMs,
          stale = status.stale || mergedMarkets.isEmpty(),
          error = status.error,
          loading = status.loading && mergedMarkets.isEmpty(),
        )
      }
      .stateIn(scope, SharingStarted.Eagerly, UnifiedMarketCatalog(loading = true, stale = true))

  init {
    scope.launch { hydrateFromCache() }
  }

  private suspend fun hydrateFromCache() {
    val cachedJson = runSuspendCatching {
      appStatePreferences?.cachedMarketsSnapshotJson?.first()
    }
      .getOrNull()
    if (!cachedJson.isNullOrBlank()) {
      val decoded = runCatching {
        json.decodeFromString(UnifiedMarketsSnapshotDto.serializer(), cachedJson)
      }
        .getOrNull()
      if (decoded != null && decoded.markets.isNotEmpty() && rawSnapshot.value.markets.isEmpty()) {
        rawSnapshot.value = decoded
      }
    }
    statusState.value =
      statusState.value.copy(hydrated = true, loading = rawSnapshot.value.markets.isEmpty())
  }

  /**
   * Registers live local venue quotes (for instance, from an authenticated Decibel session when
   * `flare-edge-worker` does not yet have a Decibel API key or is temporarily degraded).
   */
  fun supplementVenueQuotes(
    venueId: String,
    quotes: List<MarketQuote>,
    updatedAtMs: Long = nowMs(),
  ) {
    val cleanVenue = venueId.trim().lowercase()
    if (cleanVenue.isEmpty() || quotes.isEmpty()) return
    val converted = quotes.map { it.toVenueListing(cleanVenue, updatedAtMs) }
    supplementaryListings.value = supplementaryListings.value + (cleanVenue to converted)
  }

  suspend fun refresh() {
    refreshMutex.withLock {
      statusState.value = statusState.value.copy(loading = rawSnapshot.value.markets.isEmpty())
      val result = runSuspendCatching { client.fetchMarkets(etag = lastEtag) }
      result
        .onSuccess { fetched ->
          lastEtag = fetched.etag
          if (!fetched.notModified && fetched.snapshot != null) {
            applySnapshot(fetched.snapshot, persist = true)
          } else {
            statusState.value = statusState.value.copy(loading = false, stale = false, error = null)
          }
          // Supplement any enabled venue missing from the edge worker (or reported unhealthy)
          // using local venue adapters so newly added venues like Phoenix appear seamlessly.
          val snapshot = rawSnapshot.value
          val enabledVenues =
            runSuspendCatching { appStateFlow.first().enabledVenueIds }
              .getOrNull()
              ?.ifEmpty { DEFAULT_ENABLED_VENUE_IDS } ?: DEFAULT_ENABLED_VENUE_IDS
          val listedVenues =
            snapshot.markets
              .asSequence()
              .flatMap { it.listings.asSequence() }
              .map { it.venueId.lowercase() }
              .toSet()
          val needsSupplement =
            snapshot.markets.isEmpty() ||
              snapshot.venueHealth.values.any { !it.isHealthy && it.marketCount == 0 } ||
              enabledVenues.any { it.lowercase() !in listedVenues }
          if (needsSupplement) {
            pullFallbackVenueSnapshots()
          }
        }
        .onFailure { error ->
          val pulled = pullFallbackVenueSnapshots()
          statusState.value =
            statusState.value.copy(
              loading = false,
              stale = !pulled,
              error = if (rawSnapshot.value.markets.isEmpty() && !pulled) error.message else null,
            )
        }
    }
  }

  suspend fun connectLive() {
    var backoffMs = RECONNECT_BASE_DELAY_MS
    while (currentCoroutineContext().isActive) {
      val outcome = runSuspendCatching {
        client.stream().collect { event ->
          backoffMs = RECONNECT_BASE_DELAY_MS
          when (event) {
            is UnifiedStreamEvent.Snapshot -> applySnapshot(event.snapshot, persist = true)
            is UnifiedStreamEvent.Ticks -> applyTicks(event.generatedAtMs, event.ticks)
            is UnifiedStreamEvent.Health -> {
              rawSnapshot.value =
                rawSnapshot.value.copy(
                  generatedAtMs = maxOf(rawSnapshot.value.generatedAtMs, event.generatedAtMs),
                  venueHealth = event.venueHealth,
                )
            }
          }
        }
      }
      if (outcome.isFailure) {
        val err = outcome.exceptionOrNull()
        if (err is CancellationException) throw err
        // Fall back to HTTP refresh before backing off so quotes still stay fresh.
        runSuspendCatching { refresh() }
      }
      delay(backoffMs)
      backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
    }
  }

  suspend fun toggleFavorite(canonicalId: String) {
    appStatePreferences?.toggleFavoriteCanonicalId(canonicalId, DEFAULT_CANONICAL_WATCHLIST)
  }

  fun close() {
    scope.cancel()
  }

  private suspend fun pullFallbackVenueSnapshots(): Boolean {
    val localByVenue = runSuspendCatching { fallbackVenueSnapshots() }.getOrNull().orEmpty()
    if (localByVenue.isEmpty()) return false
    val ts = nowMs()
    val updated = supplementaryListings.value.toMutableMap()
    var addedAny = false
    for ((venueId, quotes) in localByVenue) {
      if (quotes.isNotEmpty()) {
        updated[venueId.lowercase()] = quotes.map { it.toVenueListing(venueId, ts) }
        addedAny = true
      }
    }
    if (addedAny) {
      supplementaryListings.value = updated
    }
    return addedAny
  }

  private fun applySnapshot(snapshot: UnifiedMarketsSnapshotDto, persist: Boolean) {
    rawSnapshot.value = snapshot
    statusState.value = statusState.value.copy(loading = false, stale = false, error = null)
    if (persist && snapshot.markets.isNotEmpty()) {
      scope.launch {
        runSuspendCatching {
          val encoded = json.encodeToString(UnifiedMarketsSnapshotDto.serializer(), snapshot)
          appStatePreferences?.writeCachedMarketsSnapshotJson(encoded)
        }
      }
    }
  }

  private fun applyTicks(generatedAtMs: Long, ticks: List<MarketTickDeltaDto>) {
    if (ticks.isEmpty()) return
    val current = rawSnapshot.value
    if (current.markets.isEmpty()) return
    val deltaById = ticks.associateBy { it.canonicalId }
    val updatedMarkets =
      current.markets.map { market ->
        val delta = deltaById[market.canonicalId] ?: return@map market
        val listingDeltaByKey = delta.listings.associateBy { "${it.venueId}:${it.marketId}" }
        val nextListings =
          market.listings.map { listing ->
            val ld =
              listingDeltaByKey["${listing.venueId}:${listing.marketId}"] ?: return@map listing
            listing.copy(
              markPrice = ld.markPrice,
              changePercent24h = ld.changePercent24h,
              fundingRateBps = ld.fundingRateBps ?: listing.fundingRateBps,
              openInterest = if (ld.openInterest > 0.0) ld.openInterest else listing.openInterest,
              updatedAtMs = if (ld.updatedAtMs > 0L) ld.updatedAtMs else listing.updatedAtMs,
            )
          }
        market.copy(
          referenceVenue = delta.referenceVenue,
          markPrice = delta.markPrice,
          changePercent24h = delta.changePercent24h,
          updatedAtMs = maxOf(market.updatedAtMs, delta.updatedAtMs),
          listings = nextListings,
        )
      }
    rawSnapshot.value =
      current.copy(
        generatedAtMs = maxOf(current.generatedAtMs, generatedAtMs),
        markets = updatedMarkets,
      )
    statusState.value = statusState.value.copy(loading = false, stale = false, error = null)
  }

  private fun buildProjectedMarkets(
    snapshot: UnifiedMarketsSnapshotDto,
    supplement: Map<String, List<VenueListing>>,
    enabledVenues: Set<String>,
    favorites: Set<String>,
  ): List<CanonicalMarket> {
    // Check whether any enabled venue needs local supplementary listings (missing or degraded on
    // edge).
    val venuesPresentInEdge =
      snapshot.markets
        .asSequence()
        .flatMap { it.listings.asSequence() }
        .map { it.venueId.lowercase() }
        .toSet()

    val extraListings =
      supplement
        .filterKeys { venueId ->
          venueId in enabledVenues &&
            (venueId !in venuesPresentInEdge || snapshot.venueHealth[venueId]?.isHealthy == false)
        }
        .values
        .flatten()

    if (extraListings.isEmpty()) {
      val inputs = enabledVenues to favorites
      val previous = if (inputs == projectionInputs) projections else emptyMap()
      val next = HashMap<String, Projection>(snapshot.markets.size)
      val projected =
        snapshot.markets.mapNotNull { market ->
          val cached = previous[market.canonicalId]?.takeIf { it.source === market }
          val projection =
            cached ?: Projection(market, projectMarket(market, enabledVenues, favorites))
          next[market.canonicalId] = projection
          projection.projected
        }
      projections = next
      projectionInputs = inputs
      return projected
    }

    // Re-merge edge listings + supplementary local venue listings cleanly using shared canonical
    // rules.
    val edgeListings =
      snapshot.markets.flatMap { it.listings }.filter { it.venueId.lowercase() in enabledVenues }
    return mergeListingsIntoCanonicalMarkets(edgeListings + extraListings, favorites = favorites)
  }

  private fun projectMarket(
    market: CanonicalMarket,
    enabledVenues: Set<String>,
    favorites: Set<String>,
  ): CanonicalMarket? {
    val filteredListings = market.listings.filter { it.venueId.lowercase() in enabledVenues }
    if (filteredListings.isEmpty()) return null
    val refListing =
      filteredListings.firstOrNull { it.venueId.equals(market.referenceVenue, ignoreCase = true) }
        ?: filteredListings.first()
    return market.copy(
      referenceVenue = refListing.venueId,
      markPrice = refListing.markPrice,
      changePercent24h = refListing.changePercent24h,
      totalVolume24h = filteredListings.sumOf { maxOf(0.0, it.volume24h) },
      totalOpenInterest = filteredListings.sumOf { maxOf(0.0, it.openInterest) },
      bestMaxLeverage = filteredListings.maxOf { maxOf(1, it.maxLeverage) },
      priceDecimals = refListing.priceDecimals,
      sizeDecimals = refListing.sizeDecimals,
      listings = filteredListings,
      favorite = market.canonicalId in favorites,
    )
  }

  private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

  companion object {

    val DEFAULT_CANONICAL_WATCHLIST: Set<String> =
      setOf(
        "perp:BTC",
        "perp:ETH",
        "perp:SOL",
        "perp:GOLD",
        "perp:APT",
        "perp:HYPE",
        "spot:SOL/USDC",
        "spot:HYPE/USDC",
        "spot:APT/USDC",
      )
  }
}
