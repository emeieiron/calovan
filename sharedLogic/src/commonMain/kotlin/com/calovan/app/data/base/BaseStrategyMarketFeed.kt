package com.calovan.app.data.base

import com.calovan.app.strategies.StrategyBook
import com.calovan.app.strategies.StrategyCandle
import com.calovan.app.strategies.StrategyMarketFeed
import com.calovan.app.strategies.StrategyMarketKey
import com.calovan.app.strategies.StrategyMarketSnapshot
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock

/**
 * Venue-neutral validation, lookback window calculation, and candle filtering/sorting shared across
 * [StrategyMarketFeed] implementations.
 */
abstract class BaseStrategyMarketFeed(
  private val descriptor: VenueDescriptor,
  private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : StrategyMarketFeed {
  protected abstract suspend fun requireMarketListed(marketId: String)

  protected abstract suspend fun fetchCandles(
    marketId: String,
    timeframe: ChartTimeframe,
    startMs: Long,
    endMs: Long,
  ): List<StrategyCandle>

  protected open suspend fun fetchBook(marketId: String): StrategyBook? = null

  override suspend fun snapshot(key: StrategyMarketKey): StrategyMarketSnapshot {
    require(key.venueId == descriptor.id && key.network == descriptor.network.name.lowercase()) {
      "Signal venue or network does not match this feed"
    }
    val timeframe =
      ChartTimeframe.entries.firstOrNull { it.durationMs == key.timeframeMs }
        ?: error("Unsupported signal timeframe")
    require(timeframe != ChartTimeframe.ONE_MONTH) {
      "Calendar months are not fixed signal intervals"
    }
    requireMarketListed(key.marketId)
    val now = nowMs()
    val start = (now - key.timeframeMs * LOOKBACK_CANDLES).coerceAtLeast(0L)
    val candles =
      fetchCandles(key.marketId, timeframe, start, now)
        .filter { it.openTimeMs in start..now }
        .sortedBy { it.openTimeMs }
    return StrategyMarketSnapshot(
      key = key,
      fetchedAtMs = now,
      candles = candles,
      book = fetchBook(key.marketId),
    )
  }

  private companion object {
    const val LOOKBACK_CANDLES = 200L
  }
}
