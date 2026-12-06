package com.calovan.app.venue.decibel

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.base.BaseStrategyMarketFeed
import com.calovan.app.decibel.DecibelClient
import com.calovan.app.decibel.model.Candle
import com.calovan.app.strategies.StrategyBook
import com.calovan.app.strategies.StrategyBookLevel
import com.calovan.app.strategies.StrategyCandle
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock
import kotlin.time.Instant

/** Independent public reads: evaluating a signal never selects or writes the chart cache. */
class DecibelStrategyMarketFeed(
  private val client: DecibelClient,
  descriptor: VenueDescriptor,
  nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BaseStrategyMarketFeed(descriptor, nowMs) {
  override suspend fun requireMarketListed(marketId: String) {
    require(client.markets.markets().any { it.address == marketId }) { "Market is not listed" }
  }

  override suspend fun fetchCandles(
    marketId: String,
    timeframe: ChartTimeframe,
    startMs: Long,
    endMs: Long,
  ): List<StrategyCandle> {
    val interval = timeframe.toCandleInterval()
    val candles = client.markets.candles(marketId, interval, startMs, endMs, filterWicks = false)
    require(candles.all { it.interval == interval.wireValue }) { "Candle interval mismatch" }
    return candles.map { it.strategyCandle() }
  }

  override suspend fun fetchBook(marketId: String): StrategyBook? = runSuspendCatching {
    val raw = client.markets.orderBook(marketId)
    require(raw.market == marketId) { "Order book market mismatch" }
    StrategyBook(
      bids = raw.bids.mapNotNull { it.strategyLevel() },
      asks = raw.asks.mapNotNull { it.strategyLevel() },
      observedAtMs = strategyBookTimestamp(raw.timestamp),
    )
  }
    .getOrNull()
}

internal fun Candle.strategyCandle() =
  StrategyCandle(openTimeMs, closeTimeMs, open, high, low, close, volume)

private fun List<String>.strategyLevel(): StrategyBookLevel? =
  if (size >= 2) StrategyBookLevel(this[0], this[1]) else null

/** Preserve source time; an unknown timestamp is unavailable, never replaced with fetch time. */
internal fun strategyBookTimestamp(value: String): Long {
  val numeric = value.toLongOrNull()
  if (numeric != null) {
    require(numeric >= 0) { "Invalid book timestamp" }
    return if (numeric < 100_000_000_000L) numeric * 1_000 else numeric
  }
  return Instant.parse(value).toEpochMilliseconds().also { require(it >= 0) }
}
