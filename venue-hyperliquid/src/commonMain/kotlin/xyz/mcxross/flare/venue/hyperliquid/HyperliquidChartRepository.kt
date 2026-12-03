package xyz.mcxross.flare.venue.hyperliquid

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import xyz.mcxross.flare.data.LiveCandles
import xyz.mcxross.flare.data.base.CachingChartRepository
import xyz.mcxross.flare.hyperliquid.HyperliquidClient
import xyz.mcxross.flare.hyperliquid.api.StreamData
import xyz.mcxross.flare.hyperliquid.api.StreamEvent
import xyz.mcxross.flare.hyperliquid.api.Subscription
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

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
