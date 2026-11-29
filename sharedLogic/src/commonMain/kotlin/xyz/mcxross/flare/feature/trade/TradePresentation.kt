package xyz.mcxross.flare.feature.trade

import kotlin.math.abs
import xyz.mcxross.flare.domain.TradingIndicators
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.TradeAction

data class TradeMacdPoint(val macd: Double, val signal: Double, val histogram: Double)

data class TradePriceBounds(val min: Double, val max: Double)

fun computeRsiSeries(candles: List<Candle>): List<Double?> =
  TradingIndicators.rsi(candles.map(Candle::close))

fun computeMacdSeries(candles: List<Candle>): List<TradeMacdPoint> =
  TradingIndicators.macd(candles.map(Candle::close)).map {
    TradeMacdPoint(it.macd, it.signal, it.histogram)
  }

fun formatOrderSummaryTitle(state: TradeUiState, side: OrderSide): String {
  val symbol = state.quote?.market?.symbol.orEmpty()
  return "${if (side == OrderSide.BUY) "Buy" else "Sell"} ${state.sizeInput} $symbol".trim()
}

fun formatOrderSummarySubtitle(state: TradeUiState, side: OrderSide): String {
  val market = state.quote?.market
  val isSpot = market?.kind == MarketKind.SPOT
  val typeLabel =
    if (state.orderType == OrderType.TWAP) "TWAP"
    else state.orderType.name.lowercase().replaceFirstChar(Char::uppercase)
  val margin = if (state.positionIsolated ?: market?.isolatedOnly == true) "isolated" else "cross"
  return if (isSpot) "$typeLabel · Spot"
  else "$typeLabel · ${if (side == OrderSide.BUY) "Long" else "Short"} · ${state.leverage}× $margin"
}

/** How far a resting limit price sits from the mark, once it is far enough to be worth saying. */
fun limitDistanceFromMark(state: TradeUiState, side: OrderSide): Double? {
  if (state.orderType != OrderType.LIMIT) return null
  val mark = state.quote?.markPrice?.takeIf { it > 0 } ?: return null
  val limit = state.limitPriceInput.toDoubleOrNull()?.takeIf { it > 0 } ?: return null
  val distance = (limit - mark) / mark
  val restsUnfilled = if (side == OrderSide.BUY) distance < 0 else distance > 0
  return distance.takeIf { restsUnfilled && abs(it) >= FAR_FROM_MARK_RATIO }
}

private const val FAR_FROM_MARK_RATIO = 0.1
private const val MIN_LEVERAGE_STOP_GAP = 0.15

/** Round, evenly spaced stops that never crowd the 1x origin. */
fun leverageStopsList(maximum: Int): List<Int> {
  if (maximum <= 1) return listOf(1)
  val step =
    listOf(1, 2, 5, 10, 15, 20, 25, 50).firstOrNull { maximum / it.toDouble() <= 5 }
      ?: ((maximum + 4) / 5)
  val span = (maximum - 1).toDouble()
  val stops = mutableListOf(1)
  var value = step
  while (value < maximum) {
    if ((value - stops.last()) / span >= MIN_LEVERAGE_STOP_GAP) stops += value
    value += step
  }
  if (stops.size > 1 && (maximum - stops.last()) / span < MIN_LEVERAGE_STOP_GAP) {
    stops.removeAt(stops.lastIndex)
  }
  stops += maximum
  return stops
}

fun buildEditableChartLines(position: Position?, orders: List<OpenOrder>): List<ChartEditableLine> {
  val lines = mutableListOf<ChartEditableLine>()
  position
    ?.takeProfitTriggerPrice
    ?.takeIf { it > 0.0 }
    ?.let { lines += ChartEditableLine.PositionTp(it) }
  position
    ?.stopLossTriggerPrice
    ?.takeIf { it > 0.0 }
    ?.let { lines += ChartEditableLine.PositionSl(it) }
  orders
    .filter { !it.isPositionTpSl && !it.reduceOnly && (it.price ?: 0.0) > 0.0 }
    .forEach { order -> lines += ChartEditableLine.LimitOrderLine(order, order.price!!) }
  return lines
}

fun formatEditablePriceInput(price: Double, decimals: Int): String =
  formatEditablePrice(price, decimals)

fun computeVisiblePriceBounds(
  candles: List<Candle>,
  firstIndex: Int,
  lastIndex: Int,
  includeWicks: Boolean,
): TradePriceBounds {
  if (candles.isEmpty()) return TradePriceBounds(0.0, 1.0)
  val start = firstIndex.coerceIn(0, candles.lastIndex)
  val end = lastIndex.coerceIn(start, candles.lastIndex)
  val range = visiblePriceBounds(candles, start..end, includeWicks)
  return TradePriceBounds(range.start, range.endInclusive)
}

fun orderMarketPriceBound(state: TradeUiState): String? =
  state.feeReview?.actions?.filterIsInstance<TradeAction.PlaceOrder>()?.singleOrNull()?.order?.price
