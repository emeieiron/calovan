package com.calovan.app.venue.hyperliquid

import com.calovan.app.data.base.BaseMarketDetailsRepository
import com.calovan.app.data.base.MalformedRecoveryThrottle
import com.calovan.app.data.base.MarketDetailsSnapshot
import com.calovan.app.hyperliquid.HyperliquidClient
import com.calovan.app.hyperliquid.api.StreamData
import com.calovan.app.hyperliquid.api.StreamEvent
import com.calovan.app.hyperliquid.api.Subscription
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * A market's order book and recent trades from `/info`, then from the `l2Book` and `trades`
 * streams.
 */
class HyperliquidMarketDetailsRepository(
  private val client: HyperliquidClient,
  private val markets: HyperliquidMarketsRepository,
) : BaseMarketDetailsRepository() {
  override suspend fun fetchSnapshot(market: String): MarketDetailsSnapshot = coroutineScope {
    val book = async { client.info.l2Book(market) }
    val trades = async { client.info.recentTrades(market) }
    MarketDetailsSnapshot(
      orderBook = book.await().toOrderBook(),
      recentTrades = trades.await().toRecentTrades(),
    )
  }

  override suspend fun connectLive(market: String) {
    if (!markets.isListed(market)) {
      updateFor(market) { it.copy(stale = true, error = "Hyperliquid doesn’t list this market") }
      return
    }
    val recovery = MalformedRecoveryThrottle(MALFORMED_RECOVERY_INTERVAL_MS)
    client.stream
      .subscribe(setOf(Subscription.L2Book(market), Subscription.Trades(market)))
      .collect { event ->
        when (event) {
          is StreamEvent.Connected -> refresh(market)
          is StreamEvent.Message ->
            when (val data = event.data) {
              is StreamData.Book ->
                if (data.book.coin == market) {
                  updateFor(market) {
                    it.copy(orderBook = data.book.toOrderBook(), stale = false, error = null)
                  }
                }
              is StreamData.Trades -> {
                val trades = data.trades.filter { it.coin == market }
                if (trades.isNotEmpty()) {
                  updateFor(market) {
                    it.copy(
                      recentTrades = trades.toRecentTrades(earlier = it.recentTrades),
                      stale = false,
                      error = null,
                    )
                  }
                }
              }
              is StreamData.Malformed -> recovery.recoverIfDue { refresh(market) }
              else -> Unit
            }
          is StreamEvent.Rejected -> markRejected(market, event.reason)
          is StreamEvent.Disconnected -> markDisconnected(market, event.reason)
        }
      }
  }

  private companion object {
    const val MALFORMED_RECOVERY_INTERVAL_MS = 10_000L
  }
}
