package xyz.mcxross.flare.venue.phoenix

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import xyz.mcxross.flare.data.LiveCandles
import xyz.mcxross.flare.data.base.CachingChartRepository
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.api.PhoenixStreamData
import xyz.mcxross.flare.phoenix.api.PhoenixStreamEvent
import xyz.mcxross.flare.phoenix.api.PhoenixSubscription
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

/**
 * Phoenix Perpetuals [ChartRepository] built on [CachingChartRepository] using `/v1/candles_v2` and
 * live `candles` WebSocket updates.
 */
internal class PhoenixChartRepository(
  private val client: PhoenixClient,
  cache: MarketCacheDao,
) : CachingChartRepository(cache) {
  override fun intervalKey(timeframe: ChartTimeframe): String =
    PhoenixMappers.toPhoenixTimeframe(timeframe)

  override suspend fun fetchRemote(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> {
    val tf = intervalKey(timeframe)
    val response =
      client.api.getCandlesV2(
        symbol = market,
        timeframe = tf,
        fromMs = startTimeMs,
        toMs = endTimeMs,
        limit = 1000,
        includePartial = true,
      )
    return response.bars.map { PhoenixMappers.toCandle(it, timeframe) }
  }

  override fun liveCandles(market: String, timeframe: ChartTimeframe): Flow<LiveCandles> {
    val tf = intervalKey(timeframe)
    return client.stream.subscribe(setOf(PhoenixSubscription.Candles(market, tf))).mapNotNull {
      event ->
      when (event) {
        is PhoenixStreamEvent.Connected -> LiveCandles.Connected
        is PhoenixStreamEvent.Message ->
          (event.data as? PhoenixStreamData.Candle)
            ?.takeIf { it.symbol == market && it.timeframe == tf }
            ?.let { LiveCandles.Update(PhoenixMappers.toCandle(it.candle.toCandleV2(), timeframe)) }
        is PhoenixStreamEvent.Rejected,
        is PhoenixStreamEvent.Disconnected -> null
      }
    }
  }
}
