package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import xyz.mcxross.flare.data.base.BaseMarketDetailsRepository
import xyz.mcxross.flare.data.base.MalformedRecoveryThrottle
import xyz.mcxross.flare.data.base.MarketDetailsSnapshot
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelStreamData
import xyz.mcxross.flare.decibel.api.DepthAggregation
import xyz.mcxross.flare.decibel.api.MarketDepth
import xyz.mcxross.flare.decibel.api.MarketTrades
import xyz.mcxross.flare.decibel.api.StreamEvent

class DefaultMarketDetailsRepository(private val client: DecibelClient) :
  BaseMarketDetailsRepository() {
  override val keepPopulatedSilentOnRefresh: Boolean = true

  override suspend fun fetchSnapshot(market: String): MarketDetailsSnapshot = coroutineScope {
    val book = async { client.markets.orderBook(market) }
    val trades = async { client.markets.trades(market, limit = 40) }
    MarketDetailsSnapshot(
      orderBook = book.await().toOrderBook(),
      recentTrades = trades.await().map { it.toMarketTrade() },
    )
  }

  override suspend fun connectLive(market: String) {
    val recovery = MalformedRecoveryThrottle(MALFORMED_RECOVERY_INTERVAL_MS)
    client.stream
      .subscribe(setOf(MarketDepth(market, DepthAggregation.ONE), MarketTrades(market)))
      .collect { event ->
        when (event) {
          is StreamEvent.Connected -> {
            refreshIfStaleSince(market, CONNECTED_STALE_MS)
            recovery.markRecovered()
          }
          is StreamEvent.Message -> {
            when (val data = event.data) {
              is DecibelStreamData.MarketDepthValue ->
                updateFor(market) {
                  it.copy(
                    orderBook = data.value.toOrderBook().toOrderBook(),
                    stale = false,
                    error = null,
                  )
                }
              is DecibelStreamData.MarketTrades ->
                updateFor(market) {
                  it.copy(
                    recentTrades = data.values.map { trade -> trade.toMarketTrade() },
                    stale = false,
                    error = null,
                  )
                }
              is DecibelStreamData.Malformed -> recovery.recoverIfDue { refresh(market) }
              else -> Unit
            }
          }
          is StreamEvent.SequenceGap -> {
            refresh(market)
            recovery.markRecovered()
          }
          is StreamEvent.Rejected -> markRejected(market, event.reason)
          is StreamEvent.Disconnected -> markDisconnected(market, event.reason)
        }
      }
  }

  private companion object {
    const val CONNECTED_STALE_MS = 2_000L
    const val MALFORMED_RECOVERY_INTERVAL_MS = 10_000L
  }
}
