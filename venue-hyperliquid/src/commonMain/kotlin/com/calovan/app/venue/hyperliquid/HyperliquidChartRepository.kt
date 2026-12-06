package com.calovan.app.venue.hyperliquid

import com.calovan.app.data.LiveCandles
import com.calovan.app.data.base.CachingChartRepository
import com.calovan.app.hyperliquid.HyperliquidClient
import com.calovan.app.hyperliquid.api.StreamData
import com.calovan.app.hyperliquid.api.StreamEvent
import com.calovan.app.hyperliquid.api.Subscription
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.venue.model.Candle
import com.calovan.app.venue.model.ChartTimeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull

/**
 * Candles from `candleSnapshot`, cached for offline use, and the forming candle from the stream.
 */
class HyperliquidChartRepository(
  private val client: HyperliquidClient,
  private val markets: HyperliquidMarketsRepository,
  cache: MarketCacheDao,
) : CachingChartRepository(cache) {
  override fun intervalKey(timeframe: ChartTimeframe): String =
    timeframe.toCandleInterval().wireValue

  override suspend fun fetchRemote(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> =
    client.info.candles(market, timeframe.toCandleInterval(), startTimeMs, endTimeMs).map {
      it.toCandle()
    }

  override fun liveCandles(market: String, timeframe: ChartTimeframe): Flow<LiveCandles> = flow {
    if (!markets.isListed(market)) return@flow
    val interval = timeframe.toCandleInterval()
    emitAll(
      client.stream.subscribe(setOf(Subscription.Candles(market, interval))).mapNotNull { event ->
        when (event) {
          is StreamEvent.Connected -> LiveCandles.Connected
          is StreamEvent.Message ->
            (event.data as? StreamData.CandleUpdate)
              ?.candle
              ?.takeIf { it.coin == market && it.interval == interval.wireValue }
              ?.let { LiveCandles.Update(it.toCandle()) }
          is StreamEvent.Rejected,
          is StreamEvent.Disconnected -> null
        }
      },
    )
  }
}
