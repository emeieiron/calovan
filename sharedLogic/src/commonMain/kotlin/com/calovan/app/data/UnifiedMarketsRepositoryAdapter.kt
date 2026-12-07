package com.calovan.app.data

import com.calovan.app.venue.DefaultPerpCategories
import com.calovan.app.venue.Network
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.VenueChain
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.VenueExplorer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Adapts [UnifiedMarketsRepository] to the [MarketsRepository] contract so `MarketsViewModel`,
 * SwiftUI `MarketsView`, and Compose `MarketsScreen` render the backend-aggregated multi-venue feed
 * natively with zero duplicated projection or search logic.
 */
class UnifiedMarketsRepositoryAdapter(
  private val unified: UnifiedMarketsRepository,
) : MarketsRepository {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  /** Each market's last quote, reused while the market is the same instance so its row skips. */
  private var quotes: Map<String, Pair<CanonicalMarket, MarketQuote>> = emptyMap()

  override val catalog: StateFlow<MarketCatalog> =
    unified.catalog
      .map { snap ->
        MarketCatalog(
          quotes = displayQuotes(snap.markets),
          updatedAtMs = snap.updatedAtMs,
          stale = snap.stale,
          error = snap.error,
        )
      }
      .stateIn(scope, SharingStarted.Eagerly, MarketCatalog(stale = true))

  private fun displayQuotes(markets: List<CanonicalMarket>): List<MarketQuote> {
    val previous = quotes
    val next = HashMap<String, Pair<CanonicalMarket, MarketQuote>>(markets.size)
    val result =
      markets.map { market ->
        val cached = previous[market.canonicalId]?.takeIf { it.first === market }
        val entry = cached ?: (market to market.toDisplayQuote())
        next[market.canonicalId] = entry
        entry.second
      }
    quotes = next
    return result
  }

  override suspend fun refresh() = unified.refresh()

  override suspend fun connectLive() = unified.connectLive()

  override suspend fun toggleFavorite(marketAddress: String) = unified.toggleFavorite(marketAddress)

  fun close() {
    scope.cancel()
  }
}

/** Synthetic descriptor describing Flare's unified Markets feed across all linked venues. */
fun unifiedMarketsVenueDescriptor(venues: List<VenueDescriptor>): VenueDescriptor {
  val supportsPredictions = venues.any { it.capabilities.predictions }
  val categories =
    venues.flatMap { it.perpCategories }.distinct().ifEmpty { DefaultPerpCategories }.sorted()

  return VenueDescriptor(
    id = "flare",
    displayName = "Calovan",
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
