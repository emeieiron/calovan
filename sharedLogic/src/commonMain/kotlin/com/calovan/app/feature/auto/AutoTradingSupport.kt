package com.calovan.app.feature.auto

import com.calovan.app.strategies.AutoAmounts
import com.calovan.app.strategies.AutoRunConfig
import com.calovan.app.strategies.StrategyBook
import com.calovan.app.strategies.StrategyDirection
import com.calovan.app.strategies.StrategyMarketKey
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.OrderBook
import com.calovan.app.venue.model.OrderBookLevel

internal class RunContext(
  val expected: Long,
  val authorization: Long,
  val profile: Pair<String, String?>,
  val revision: Long,
  val real: Boolean,
  val key: StrategyMarketKey,
  val market: Market,
  val config: AutoRunConfig,
  val useJev: Boolean,
)

internal val ActionState.Failed.definite: Boolean
  get() = committed || definitelyNotSubmitted

/** An order against an open position only closes it, never flips it in one step. */
internal fun exitSize(
  held: String,
  direction: StrategyDirection,
  orderSize: String,
  perp: Boolean,
): String {
  if (!perp || !opposes(held, direction)) return orderSize
  val absolute = held.trim().removePrefix("-")
  return if (AutoAmounts.compare(absolute, orderSize) < 0) AutoAmounts.normalize(absolute)
  else orderSize
}

internal fun opposes(held: String, direction: StrategyDirection): Boolean {
  val sign = AutoAmounts.compare(held.trim(), "0")
  return sign != 0 && (sign > 0) == (direction == StrategyDirection.SELL)
}

internal fun StrategyBook.toOrderBook(marketId: String) =
  OrderBook(
    marketId,
    bids.map { OrderBookLevel(it.price, it.size) },
    asks.map { OrderBookLevel(it.price, it.size) },
  )

internal fun StrategyDirection.word() = name.lowercase()

internal fun percent(value: Double) = "${(value * 100).toInt()}%"
