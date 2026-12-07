package com.calovan.app.feature.trade

import com.calovan.app.venue.model.Candle
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

data class ChartPoint(val x: Float, val y: Float) {
  fun distanceTo(other: ChartPoint): Float = hypot(x - other.x, y - other.y)
}

/**
 * Exact pixel-to-domain geometry for the active Vico plot area so shared drawings and positions
 * align with candlesticks as users pan or zoom.
 */
data class ChartPlotMetrics(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val minX: Double,
  val maxX: Double,
  val xStep: Double,
  val xSpacing: Float,
  val startPadding: Float,
  val scrollOffset: Float,
  val minY: Double,
  val maxY: Double,
  val intervalMs: Long = 60_000L,
) {
  val width: Float
    get() = (right - left).coerceAtLeast(1f)

  val height: Float
    get() = (bottom - top).coerceAtLeast(1f)

  fun slotToX(slot: Double): Float {
    val safeStep = if (xStep > 0.0) xStep else 1.0
    return left + startPadding - scrollOffset + (((slot - minX) / safeStep) * xSpacing).toFloat()
  }

  fun xToSlot(x: Float): Double {
    val safeStep = if (xStep > 0.0) xStep else 1.0
    val safeSpacing = if (xSpacing > 0f) xSpacing else 1f
    return minX + ((x - left - startPadding + scrollOffset) / safeSpacing) * safeStep
  }

  fun timeToX(timeMs: Long): Float {
    val stepMs = intervalMs.coerceAtLeast(1L).toDouble()
    return slotToX(timeMs.toDouble() / stepMs)
  }

  fun xToTimeMs(x: Float): Long {
    val stepMs = intervalMs.coerceAtLeast(1L).toDouble()
    return (xToSlot(x) * stepMs).roundToLong().coerceAtLeast(0L)
  }

  fun priceToY(price: Double): Float {
    val span = (maxY - minY).takeIf { it > 0.0 } ?: 1.0
    val fraction = ((price - minY) / span).toFloat()
    return bottom - fraction * height
  }

  fun yToPrice(y: Float): Double {
    val span = (maxY - minY).takeIf { it > 0.0 } ?: 1.0
    val fraction = ((bottom - y) / height).toDouble()
    return minY + fraction * span
  }

  fun viewportXToPx(fraction: Double): Float = left + (fraction.toFloat() * width)

  fun pxToViewportX(x: Float): Double = ((x - left) / width).toDouble()

  fun viewportYToPx(fraction: Double): Float = top + (fraction.toFloat() * height)

  fun pxToViewportY(y: Float): Double = ((y - top) / height).toDouble()

  fun viewportYToPrice(fraction: Double): Double = yToPrice(viewportYToPx(fraction))

  fun approxEquals(other: ChartPlotMetrics?): Boolean {
    if (other == null) return false
    return abs(left - other.left) < 0.25f &&
      abs(top - other.top) < 0.25f &&
      abs(right - other.right) < 0.25f &&
      abs(bottom - other.bottom) < 0.25f &&
      abs(xSpacing - other.xSpacing) < 0.25f &&
      abs(startPadding - other.startPadding) < 0.25f &&
      abs(scrollOffset - other.scrollOffset) < 0.25f &&
      abs(minX - other.minX) < 1e-6 &&
      abs(maxX - other.maxX) < 1e-6 &&
      abs(xStep - other.xStep) < 1e-6 &&
      abs(minY - other.minY) < 1e-9 &&
      abs(maxY - other.maxY) < 1e-9 &&
      intervalMs == other.intervalMs
  }
}

/**
 * Quantizes a timestamp onto the nearest UTC candle-open boundary (for 1m..1D timeframes) so mobile
 * touch drags land on the exact same discrete bar centers as desktop TradingView charts.
 */
fun snapTimeMsToCandleOpen(timeMs: Long, intervalMs: Long): Long {
  if (timeMs <= 0L) return 0L
  if (intervalMs <= 0L || intervalMs > 86_400_000L) return timeMs
  val step = intervalMs.toDouble()
  return ((timeMs.toDouble() / step).roundToLong() * intervalMs).coerceAtLeast(0L)
}

data class ChartSnapResult(
  val price: Double,
  val snapped: Boolean,
  val anchorTimeMs: Long? = null,
)

/**
 * Magnetically snaps [rawPrice] to any visible candle's OHLC wick/body or existing horizontal level
 * when within [thresholdPx] vertically on the active plot.
 */
fun snapPriceToChartTarget(
  rawPrice: Double,
  metrics: ChartPlotMetrics,
  candles: List<Candle>,
  levelPrices: List<Double>,
  thresholdPx: Float,
  nearTimeMs: Long? = null,
): ChartSnapResult {
  if (!rawPrice.isFinite() || rawPrice <= 0.0 || thresholdPx <= 0f) {
    return ChartSnapResult(rawPrice, snapped = false)
  }
  val rawY = metrics.priceToY(rawPrice)
  var bestPrice: Double? = null
  var bestAnchorTimeMs: Long? = null
  var bestScore = Float.POSITIVE_INFINITY

  for (candle in candles) {
    val cx = metrics.timeToX(candle.openTimeMs)
    if (cx < metrics.left - 24f || cx > metrics.right + 24f) continue
    val xPenalty =
      if (nearTimeMs != null) {
        abs(metrics.timeToX(nearTimeMs) - cx) * 0.02f
      } else 0f
    val ohlc = doubleArrayOf(candle.high, candle.low, candle.open, candle.close)
    for (p in ohlc) {
      if (!p.isFinite() || p <= 0.0) continue
      val dy = abs(metrics.priceToY(p) - rawY)
      if (dy <= thresholdPx && dy + xPenalty < bestScore) {
        bestScore = dy + xPenalty
        bestPrice = p
        bestAnchorTimeMs = candle.openTimeMs
      }
    }
  }
  for (lvl in levelPrices) {
    if (!lvl.isFinite() || lvl <= 0.0) continue
    val dy = abs(metrics.priceToY(lvl) - rawY)
    if (dy <= thresholdPx && dy < bestScore) {
      bestScore = dy
      bestPrice = lvl
      bestAnchorTimeMs = null
    }
  }
  val snapped = bestPrice
  return if (snapped != null) {
    ChartSnapResult(price = snapped, snapped = true, anchorTimeMs = bestAnchorTimeMs)
  } else {
    ChartSnapResult(price = rawPrice, snapped = false)
  }
}
