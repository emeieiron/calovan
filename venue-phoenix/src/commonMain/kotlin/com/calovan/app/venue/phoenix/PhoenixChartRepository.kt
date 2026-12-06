package com.calovan.app.venue.phoenix

import com.calovan.app.data.LiveCandles
import com.calovan.app.data.base.CachingChartRepository
import com.calovan.app.phoenix.PhoenixClient
import com.calovan.app.phoenix.api.PhoenixStreamData
import com.calovan.app.phoenix.api.PhoenixStreamEvent
import com.calovan.app.phoenix.api.PhoenixSubscription
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.venue.model.Candle
import com.calovan.app.venue.model.ChartTimeframe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull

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
