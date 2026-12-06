package com.calovan.app.venue.phoenix

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.base.BaseMarketDetailsRepository
import com.calovan.app.data.base.MalformedRecoveryThrottle
import com.calovan.app.data.base.MarketDetailsSnapshot
import com.calovan.app.phoenix.PhoenixClient
import com.calovan.app.phoenix.PhoenixUnits
import com.calovan.app.phoenix.api.PhoenixStreamData
import com.calovan.app.phoenix.api.PhoenixStreamEvent
import com.calovan.app.phoenix.api.PhoenixSubscription
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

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
