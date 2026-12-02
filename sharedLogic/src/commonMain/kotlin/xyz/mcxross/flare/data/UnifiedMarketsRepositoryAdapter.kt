package xyz.mcxross.flare.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import xyz.mcxross.flare.venue.DefaultPerpCategories
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer

/**
 * Adapts [UnifiedMarketsRepository] to the [MarketsRepository] contract so `MarketsViewModel`,
 * SwiftUI `MarketsView`, and Compose `MarketsScreen` render the backend-aggregated multi-venue
 * feed natively with zero duplicated projection or search logic.
 */
class UnifiedMarketsRepositoryAdapter(
  private val unified: UnifiedMarketsRepository,
) : MarketsRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  override val catalog: StateFlow<MarketCatalog> =
    unified.catalog
      .map { snap ->
        MarketCatalog(
          quotes = snap.markets.map(CanonicalMarket::toDisplayQuote),
          updatedAtMs = snap.updatedAtMs,
          stale = snap.stale,
          error = snap.error,
        )
      }
      .stateIn(scope, SharingStarted.Eagerly, MarketCatalog(stale = true))

  override suspend fun refresh() = unified.refresh()

  override suspend fun connectLive() = unified.connectLive()

  override suspend fun toggleFavorite(marketAddress: String) = unified.toggleFavorite(marketAddress)

  fun canonicalMarket(canonicalId: String): CanonicalMarket? =
    unified.catalog.value.marketByCanonicalId(canonicalId)

  fun close() {
    scope.cancel()
  }
}

/** Synthetic descriptor describing Flare's unified Markets feed across all linked venues. */
fun unifiedMarketsVenueDescriptor(venues: List<VenueDescriptor>): VenueDescriptor {
  val supportsPredictions = venues.any { it.capabilities.predictions }
  val categories =
    venues
      .flatMap { it.perpCategories }
      .distinct()
      .ifEmpty { DefaultPerpCategories }
      .sorted()

  return VenueDescriptor(
    id = "flare",
    displayName = "Flare",
    network = Network.MAINNET,
    chain = VenueChain(name = "Multi-chain", feeToken = "USDC", feeTokenDecimals = 6),
    capabilities =
      VenueCapabilities(
        spot = true,
        twap = true,
        subaccounts = true,
        inAppDeposit = true,
        perpSpotTransfer = true,
        predictions = supportsPredictions,
      ),
    explorer =
      VenueExplorer(
        name = "Explorer",
        transactionUrlTemplate = "https://flare.mcxross.xyz/tx/${VenueExplorer.REFERENCE}",
      ),
    perpCategories = categories,
  )
}
