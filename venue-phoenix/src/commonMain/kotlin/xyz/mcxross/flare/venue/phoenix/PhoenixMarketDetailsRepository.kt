package xyz.mcxross.flare.venue.phoenix

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.base.BaseMarketDetailsRepository
import xyz.mcxross.flare.data.base.MalformedRecoveryThrottle
import xyz.mcxross.flare.data.base.MarketDetailsSnapshot
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.api.PhoenixStreamData
import xyz.mcxross.flare.phoenix.api.PhoenixStreamEvent
import xyz.mcxross.flare.phoenix.api.PhoenixSubscription

/**
 * Phoenix Perpetuals [MarketDetailsRepository] built on [BaseMarketDetailsRepository] with live L2
 * orderbook and market fills WebSocket streaming.
 */
internal class PhoenixMarketDetailsRepository(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
) : BaseMarketDetailsRepository() {
  override val keepPopulatedSilentOnRefresh: Boolean = true

  override suspend fun fetchSnapshot(market: String): MarketDetailsSnapshot = coroutineScope {
    val bookDef = async { client.api.getOrderbook(market) }
    val fillsDef = async {
      runSuspendCatching { client.api.getMarketFills(market, limit = MAX_TRADES).data }
        .getOrDefault(emptyList())
    }
    val meta = exchangeStore.cachedMarket(market)
    val priceDecimals = meta?.let { PhoenixUnits.priceDecimals(it.units) } ?: 2
    val sizeDecimals = meta?.let { PhoenixUnits.sizeDecimals(it.baseLotsDecimals) } ?: 2

    val book = PhoenixMappers.toOrderBook(market, bookDef.await(), priceDecimals, sizeDecimals)
    val trades =
      fillsDef
        .await()
        .mapNotNull { PhoenixMappers.toMarketTrade(market, it) }
        .sortedByDescending { it.timeMs }
        .take(MAX_TRADES)
    MarketDetailsSnapshot(orderBook = book, recentTrades = trades)
  }

  override suspend fun connectLive(market: String) {
    val recovery = MalformedRecoveryThrottle(intervalMs = 15_000L)
    client.stream
      .subscribe(setOf(PhoenixSubscription.Orderbook(market), PhoenixSubscription.Fills(market)))
      .collect { event ->
        when (event) {
          is PhoenixStreamEvent.Connected -> {
            recovery.markRecovered()
            refreshIfStaleSince(market, minAgeMs = 5_000L)
          }
          is PhoenixStreamEvent.Message -> {
            val meta = exchangeStore.cachedMarket(market)
            val priceDecimals = meta?.let { PhoenixUnits.priceDecimals(it.units) } ?: 2
            val sizeDecimals = meta?.let { PhoenixUnits.sizeDecimals(it.baseLotsDecimals) } ?: 2
            when (val data = event.data) {
              is PhoenixStreamData.Orderbook -> {
                val book =
                  PhoenixMappers.toOrderBook(market, data.orderbook, priceDecimals, sizeDecimals)
                updateFor(market) {
                  it.copy(orderBook = book, loading = false, stale = false, error = null)
                }
              }
              is PhoenixStreamData.Fills -> {
                val incoming = data.fills.mapNotNull { PhoenixMappers.toMarketTrade(market, it) }
                if (incoming.isNotEmpty()) {
                  updateFor(market) { current ->
                    val merged =
                      (incoming + current.recentTrades)
                        .distinctBy { "${it.timeMs}:${it.price}:${it.size}:${it.isBuy}" }
                        .sortedByDescending { it.timeMs }
                        .take(MAX_TRADES)
                    current.copy(recentTrades = merged, stale = false, error = null)
                  }
                }
              }
              is PhoenixStreamData.Malformed -> recovery.recoverIfDue { refresh(market) }
              else -> Unit
            }
          }
          is PhoenixStreamEvent.Rejected -> markRejected(market, event.reason)
          is PhoenixStreamEvent.Disconnected -> markDisconnected(market, event.reason)
        }
      }
  }

  private companion object {
    const val MAX_TRADES = 40
  }
}
