package xyz.mcxross.flare.venue.jupiter

import kotlin.time.Clock
import xyz.mcxross.flare.data.base.BaseStrategyMarketFeed
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.strategies.StrategyCandle
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.ChartTimeframe

class JupiterStrategyMarketFeed(
  private val client: JupiterClient,
  descriptor: VenueDescriptor,
  nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BaseStrategyMarketFeed(descriptor, nowMs) {
  override suspend fun requireMarketListed(marketId: String) {
    require(JupiterMarketRegistry.findByIdOrMint(marketId) != null) {
      "Market is not listed on Jupiter: $marketId"
    }
  }

  override suspend fun fetchCandles(
    marketId: String,
    timeframe: ChartTimeframe,
    startMs: Long,
    endMs: Long,
  ): List<StrategyCandle> {
    val spec = requireNotNull(JupiterMarketRegistry.findByIdOrMint(marketId))
    val response =
      client.charts.candles(
        mint = spec.chartQueryKey,
        interval = timeframe.toJupiterInterval(),
        fromSec = startMs / 1_000L,
        toSec = endMs / 1_000L,
      )
    return response.candles.map { dto ->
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
  }
}
