package com.calovan.app.venue.phoenix

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.base.BaseStrategyMarketFeed
import com.calovan.app.data.formatQuantity
import com.calovan.app.phoenix.PhoenixClient
import com.calovan.app.phoenix.PhoenixUnits
import com.calovan.app.strategies.StrategyBook
import com.calovan.app.strategies.StrategyBookLevel
import com.calovan.app.strategies.StrategyCandle
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.time.Clock

/** Phoenix Perpetuals [StrategyMarketFeed] powering Flare strategies and auto-trading signals. */
internal class PhoenixStrategyMarketFeed(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
  descriptor: VenueDescriptor,
) : BaseStrategyMarketFeed(descriptor) {
  override suspend fun requireMarketListed(marketId: String) {
    exchangeStore.requireMarket(marketId)
  }

  override suspend fun fetchCandles(
    marketId: String,
    timeframe: ChartTimeframe,
    startMs: Long,
    endMs: Long,
  ): List<StrategyCandle> {
    val tf = PhoenixMappers.toPhoenixTimeframe(timeframe)
    return client.api
      .getCandlesV2(
        symbol = marketId,
        timeframe = tf,
        fromMs = startMs,
        toMs = endMs,
        limit = 500,
        includePartial = true,
      )
      .bars
      .map { bar ->
        StrategyCandle(
          openTimeMs = bar.time,
          closeTimeMs = bar.time + timeframe.durationMs,
          open = bar.open,
          high = bar.high,
          low = bar.low,
          close = bar.close,
          volume = bar.volume ?: 0.0,
        )
      }
  }

  override suspend fun fetchBook(marketId: String): StrategyBook? = runSuspendCatching {
    val book = client.api.getOrderbook(marketId)
    val meta = exchangeStore.cachedMarket(marketId)
    val priceDecimals = meta?.let { PhoenixUnits.priceDecimals(it.units) } ?: 2
    val sizeDecimals = meta?.let { PhoenixUnits.sizeDecimals(it.baseLotsDecimals) } ?: 2
    StrategyBook(
      bids =
        book.bids.take(10).mapNotNull { lvl ->
          val p = lvl.getOrNull(0) ?: return@mapNotNull null
          val s = lvl.getOrNull(1) ?: return@mapNotNull null
          StrategyBookLevel(formatQuantity(p, priceDecimals), formatQuantity(s, sizeDecimals))
        },
      asks =
        book.asks.take(10).mapNotNull { lvl ->
          val p = lvl.getOrNull(0) ?: return@mapNotNull null
          val s = lvl.getOrNull(1) ?: return@mapNotNull null
          StrategyBookLevel(formatQuantity(p, priceDecimals), formatQuantity(s, sizeDecimals))
        },
      observedAtMs = Clock.System.now().toEpochMilliseconds(),
    )
  }
    .getOrNull()
}
