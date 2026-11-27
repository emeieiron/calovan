package xyz.mcxross.flare.venue.jupiter

import kotlin.time.Clock
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.strategies.StrategyCandle
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.strategies.StrategyMarketKey
import xyz.mcxross.flare.strategies.StrategyMarketSnapshot
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.ChartTimeframe

class JupiterStrategyMarketFeed(
  private val client: JupiterClient,
  private val descriptor: VenueDescriptor,
  private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : StrategyMarketFeed {
  override suspend fun snapshot(key: StrategyMarketKey): StrategyMarketSnapshot {
    require(key.venueId == descriptor.id && key.network == descriptor.network.name.lowercase()) {
      "Signal venue or network does not match this feed"
    }
    val spec =
      JupiterMarketRegistry.findByIdOrMint(key.marketId)
        ?: throw IllegalArgumentException("Market is not listed on Jupiter: ${key.marketId}")
    val timeframe =
      ChartTimeframe.entries.firstOrNull { it.durationMs == key.timeframeMs }
        ?: error("Unsupported signal timeframe")
    require(timeframe != ChartTimeframe.ONE_MONTH) {
      "Calendar months are not fixed signal intervals"
    }
    val now = nowMs()
    val startMs = (now - key.timeframeMs * 200).coerceAtLeast(0L)
    val response =
      client.charts.candles(
        mint = spec.chartQueryKey,
        interval = timeframe.toJupiterInterval(),
        fromSec = startMs / 1_000L,
        toSec = now / 1_000L,
      )
    val candles =
      response.candles
        .filter { it.timestampMs in startMs..now }
        .sortedBy { it.timestampMs }
        .map { dto ->
          StrategyCandle(
            openTimeMs = dto.timestampMs,
            closeTimeMs = dto.timestampMs + timeframe.durationMs,
            open = dto.open.toDoubleOrNull() ?: 0.0,
            high = dto.high.toDoubleOrNull() ?: 0.0,
            low = dto.low.toDoubleOrNull() ?: 0.0,
            close = dto.close.toDoubleOrNull() ?: 0.0,
            volume = dto.volume.toDoubleOrNull() ?: 0.0,
          )
        }
    return StrategyMarketSnapshot(key = key, fetchedAtMs = now, candles = candles, book = null)
  }
}
