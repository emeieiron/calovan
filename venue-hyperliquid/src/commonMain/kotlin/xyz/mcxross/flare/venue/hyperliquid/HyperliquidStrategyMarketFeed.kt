package xyz.mcxross.flare.venue.hyperliquid

import kotlin.time.Clock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.base.BaseStrategyMarketFeed
import xyz.mcxross.flare.hyperliquid.HyperliquidClient
import xyz.mcxross.flare.hyperliquid.model.Candle
import xyz.mcxross.flare.strategies.StrategyBook
import xyz.mcxross.flare.strategies.StrategyBookLevel
import xyz.mcxross.flare.strategies.StrategyCandle
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.ChartTimeframe

/** Direct SDK reads isolated from selected market and chart history. */
class HyperliquidStrategyMarketFeed(
  private val client: HyperliquidClient,
  descriptor: VenueDescriptor,
  nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : BaseStrategyMarketFeed(descriptor, nowMs) {
  override suspend fun requireMarketListed(marketId: String) {
    val listed =
      client.info.perpMeta().universe.any { !it.isDelisted && it.name == marketId } ||
        client.info.spotMeta().universe.any { it.name == marketId }
    require(listed) { "Market is not listed" }
  }

  override suspend fun fetchCandles(
    marketId: String,
    timeframe: ChartTimeframe,
    startMs: Long,
    endMs: Long,
  ): List<StrategyCandle> {
    val interval = timeframe.toCandleInterval()
    val candles = client.info.candles(marketId, interval, startMs, endMs)
    require(candles.all { it.coin == marketId && it.interval == interval.wireValue }) {
      "Candle market or interval mismatch"
    }
    return candles.map { it.strategyCandle() }
  }

  override suspend fun fetchBook(marketId: String): StrategyBook? = runSuspendCatching {
    val raw = client.info.l2Book(marketId)
    require(raw.coin == marketId) { "Order book market mismatch" }
    StrategyBook(
      raw.bids.map { StrategyBookLevel(it.px, it.sz) },
      raw.asks.map { StrategyBookLevel(it.px, it.sz) },
      raw.time,
    )
  }
    .getOrNull()
}

internal fun Candle.strategyCandle() =
  StrategyCandle(
    openTimeMs,
    closeTimeMs,
    open.toDouble(),
    high.toDouble(),
    low.toDouble(),
    close.toDouble(),
    volume.toDouble(),
  )
