package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import xyz.mcxross.flare.data.LiveCandles
import xyz.mcxross.flare.data.base.CachingChartRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelStreamData
import xyz.mcxross.flare.decibel.api.MarketCandlestick
import xyz.mcxross.flare.decibel.api.StreamEvent
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

class DefaultChartRepository(
  private val client: DecibelClient,
  cache: MarketCacheDao,
) : CachingChartRepository(cache) {
  override fun intervalKey(timeframe: ChartTimeframe): String =
    timeframe.toCandleInterval().wireValue

  override suspend fun fetchRemote(
    market: String,
    timeframe: ChartTimeframe,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<Candle> {
    val interval = timeframe.toCandleInterval()
    return candleRequestWindows(startTimeMs, endTimeMs, timeframe)
      .flatMap { (windowStartMs, windowEndMs) ->
        client.markets.candles(
          market = market,
          interval = interval,
          startTimeMs = windowStartMs,
          endTimeMs = windowEndMs,
          filterWicks = false,
        )
      }
      .map { it.toCandle() }
  }

  override fun liveCandles(market: String, timeframe: ChartTimeframe): Flow<LiveCandles> {
    val interval = timeframe.toCandleInterval()
    return client.stream.subscribe(setOf(MarketCandlestick(market, interval))).mapNotNull { event ->
      when (event) {
        is StreamEvent.Connected,
        is StreamEvent.SequenceGap -> LiveCandles.Connected
        is StreamEvent.Message ->
          (event.data as? DecibelStreamData.CandleValue)
            ?.value
            ?.takeIf { it.interval == interval.wireValue }
            ?.let { LiveCandles.Update(it.toCandle()) }
        is StreamEvent.Rejected,
        is StreamEvent.Disconnected -> null
      }
    }
  }
}

/** Splits a span of history into requests Decibel answers in full: at most 1000 candles each. */
internal fun candleRequestWindows(
  startTimeMs: Long,
  endTimeMs: Long,
  timeframe: ChartTimeframe,
): List<Pair<Long, Long>> {
  require(startTimeMs < endTimeMs) { "Candle start time must be before end time" }
  // Overlap one boundary so this stays safe whether Decibel treats endTime as inclusive or
  // exclusive. At most 999 intervals can yield at most 1000 inclusive candle timestamps.
  val windowDuration = timeframe.durationMs * (MAX_CANDLES_PER_REQUEST - 1)
  val windows = mutableListOf<Pair<Long, Long>>()
  var cursor = startTimeMs
  while (cursor < endTimeMs) {
    val windowEnd = minOf(endTimeMs, cursor + windowDuration)
    windows += cursor to windowEnd
    if (windowEnd == endTimeMs) break
    cursor = windowEnd
  }
  return windows
}

private const val MAX_CANDLES_PER_REQUEST = 1_000L
