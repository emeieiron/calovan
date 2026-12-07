package com.calovan.app.feature.trade

import com.calovan.app.venue.model.Candle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

const val DEFAULT_ROOM_FUTURE_SLOTS: Long = 12L
const val MAX_FUTURE_WHITESPACE_SLOTS: Long = 120L
const val MIN_READABLE_CANDLE_PITCH_DP: Float = 4.5f
const val MAX_READABLE_CANDLE_PITCH_DP: Float = 26f

/** Keep price movement readable without anchoring financial prices to zero. */
fun priceBounds(values: List<Double>): ClosedFloatingPointRange<Double> {
  var low = Double.POSITIVE_INFINITY
  var high = Double.NEGATIVE_INFINITY
  var foundFinite = false
  for (value in values) {
    if (value.isFinite()) {
      if (value < low) low = value
      if (value > high) high = value
      foundFinite = true
    }
  }
  if (!foundFinite) return 0.0..1.0
  val padding = max((high - low) * 0.12, max(abs(high) * 0.0001, 0.000001))
  return (low - padding)..(high + padding)
}

/** Keep price movement readable over the visible candles without intermediate list copies. */
fun visiblePriceBounds(
  candles: List<Candle>,
  visibleIndices: IntRange,
  includeWicks: Boolean,
): ClosedFloatingPointRange<Double> {
  if (visibleIndices.isEmpty()) return 0.0..1.0
  var low = Double.POSITIVE_INFINITY
  var high = Double.NEGATIVE_INFINITY
  var foundFinite = false
  for (index in visibleIndices) {
    val candle = candles[index]
    if (includeWicks) {
      if (candle.low.isFinite()) {
        if (candle.low < low) low = candle.low
        if (candle.low > high) high = candle.low
        foundFinite = true
      }
      if (candle.high.isFinite()) {
        if (candle.high < low) low = candle.high
        if (candle.high > high) high = candle.high
        foundFinite = true
      }
    } else if (candle.close.isFinite()) {
      if (candle.close < low) low = candle.close
      if (candle.close > high) high = candle.close
      foundFinite = true
    }
  }
  if (!foundFinite) return 0.0..1.0
  val padding = max((high - low) * 0.12, max(abs(high) * 0.0001, 0.000001))
  return (low - padding)..(high + padding)
}

/**
 * Each candle's place on the time axis, counted in its own interval. It never moves as history is
 * added at either end.
 */
fun candleSlots(candles: List<Candle>): List<Long> {
  val intervalMs = candles.firstOrNull()?.timeframe?.durationMs ?: 60_000L
  return candles.map { it.openTimeMs / intervalMs }
}

/**
 * The candles whose slots fall in [visible], including partly visible ones so their wicks stay
 * inside the vertical viewport. Before the chart first draws, the latest [initialCount].
 */
fun visibleCandleIndices(
  slots: List<Long>,
  visible: LongRange?,
  initialCount: Int,
): IntRange {
  if (slots.isEmpty()) return IntRange.EMPTY
  if (visible == null) return (slots.size - initialCount).coerceAtLeast(0)..slots.lastIndex
  val first = slots.binarySearch(visible.first).let { if (it >= 0) it else -it - 1 }
  val last = slots.binarySearch(visible.last).let { if (it >= 0) it else -it - 2 }
  val start = first.coerceIn(0, slots.lastIndex)
  return start..last.coerceIn(start, slots.lastIndex)
}

/**
 * Reserves future whitespace to the right of the latest live candle while in a collaborative room
 * so desktop TradingView setups projected into future bars aren't clipped off narrow phone screens.
 * Solo (non-room) charts stay flush to the latest candle with zero extra margin.
 */
fun computeFutureWhitespaceSlots(
  lastCandleSlot: Long,
  drawings: List<SyncedChartDrawing>,
  intervalMs: Long,
  inRoom: Boolean,
  syncedRightTimeMs: Long? = null,
  minRoomSlots: Long = DEFAULT_ROOM_FUTURE_SLOTS,
  maxFutureSlots: Long = MAX_FUTURE_WHITESPACE_SLOTS,
): Long {
  if (!inRoom && drawings.isEmpty()) return 0L
  val stepMs = intervalMs.coerceAtLeast(1L).toDouble()
  var furthestSlot = lastCandleSlot

  for (d in drawings) {
    val maxTimeMs =
      when (d) {
        is SyncedChartDrawing.HorizontalLevel -> continue
        is SyncedChartDrawing.TrendLine -> max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.PositionSetup -> max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.Rectangle -> max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.FibRetracement -> max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.PriceRange -> max(d.startTimeMs, d.endTimeMs)
      }
    val slot = ceil(maxTimeMs.toDouble() / stepMs).toLong()
    if (slot > furthestSlot) furthestSlot = slot
  }

  if (syncedRightTimeMs != null && syncedRightTimeMs > 0L) {
    val syncSlot = ceil(syncedRightTimeMs.toDouble() / stepMs).toLong()
    if (syncSlot > furthestSlot) furthestSlot = syncSlot
  }

  val neededPastLast =
    if (furthestSlot > lastCandleSlot) (furthestSlot - lastCandleSlot) + 4L else 0L
  val base = if (inRoom) minRoomSlots.coerceAtLeast(0L) else 0L
  return max(base, neededPastLast).coerceIn(0L, maxFutureSlots.coerceAtLeast(0L))
}

/**
 * Translates a presenter's requested visible candle count to the local device's actual chart plot
 * width (in dp/pt) so a zoomed-out desktop presenter (e.g. 220 bars on 1920px) stays readable on a
 * 390dp phone instead of squishing candles to 1.5dp slivers.
 */
fun adaptVisibleCandlesForWidth(
  requestedCandles: Double,
  plotWidthDp: Float,
  minCandles: Double = 12.0,
  maxCandles: Double = 240.0,
  minPitchDp: Float = MIN_READABLE_CANDLE_PITCH_DP,
  maxPitchDp: Float = MAX_READABLE_CANDLE_PITCH_DP,
): Double {
  val safeMin = minCandles.coerceAtLeast(1.0)
  val safeMax = max(safeMin, maxCandles)
  val safeReq = if (requestedCandles.isFinite()) requestedCandles else 60.0
  if (!plotWidthDp.isFinite() || plotWidthDp < 120f) {
    return safeReq.coerceIn(safeMin, safeMax)
  }
  val safeMinPitch = minPitchDp.coerceAtLeast(1f)
  val safeMaxPitch = max(safeMinPitch, maxPitchDp)
  val minReadable = max(safeMin, floor((plotWidthDp / safeMaxPitch).toDouble()))
  val maxReadable = min(safeMax, max(safeMin * 2.0, floor((plotWidthDp / safeMinPitch).toDouble())))
  return safeReq.coerceIn(minReadable, max(minReadable, maxReadable))
}

/**
 * Clamps a synced right-edge timestamp across loaded history plus active future whitespace slots.
 */
fun clampSyncedRightTimeMs(
  targetRightTimeMs: Long,
  firstCandleOpenMs: Long,
  lastCandleOpenMs: Long,
  intervalMs: Long,
  futureSlots: Long,
): Long {
  val safeInterval = intervalMs.coerceAtLeast(1L)
  val maxRightMs = lastCandleOpenMs + futureSlots.coerceAtLeast(0L) * safeInterval
  return targetRightTimeMs.coerceIn(firstCandleOpenMs, max(firstCandleOpenMs, maxRightMs))
}
