package com.calovan.app.feature.trade

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.time.Clock

data class OffscreenDrawingSummary(
  val leftCount: Int,
  val rightCount: Int,
  val nearestLeftTimeMs: Long?,
  val nearestRightTimeMs: Long?,
)

data class OffscreenVerticalSummary(
  val abovePrice: Double? = null,
  val belowPrice: Double? = null,
)

fun computeOffscreenVerticalPrices(
  drawings: List<SyncedChartDrawing>,
  metrics: ChartPlotMetrics,
): OffscreenVerticalSummary {
  var above: Double? = null
  var below: Double? = null
  for (d in drawings) {
    val candidate =
      when (d) {
        is SyncedChartDrawing.HorizontalLevel -> d.price
        is SyncedChartDrawing.PositionSetup -> {
          val lx = min(metrics.timeToX(d.startTimeMs), metrics.timeToX(d.endTimeMs))
          val rx = max(metrics.timeToX(d.startTimeMs), metrics.timeToX(d.endTimeMs))
          if (rx < metrics.left || lx > metrics.right) null else d.entryPrice
        }
        else -> null
      } ?: continue
    if (candidate > metrics.maxY && (above == null || candidate < above)) {
      above = candidate
    } else if (candidate < metrics.minY && (below == null || candidate > below)) {
      below = candidate
    }
  }
  return OffscreenVerticalSummary(abovePrice = above, belowPrice = below)
}

fun computeOffscreenDrawings(
  drawings: List<SyncedChartDrawing>,
  metrics: ChartPlotMetrics,
): OffscreenDrawingSummary {
  var leftCount = 0
  var rightCount = 0
  var nearestLeftTime: Long? = null
  var nearestLeftX = Float.NEGATIVE_INFINITY
  var nearestRightTime: Long? = null
  var nearestRightX = Float.POSITIVE_INFINITY

  for (d in drawings) {
    val (minTime, maxTime) =
      when (d) {
        is SyncedChartDrawing.HorizontalLevel -> continue
        is SyncedChartDrawing.TrendLine ->
          min(d.startTimeMs, d.endTimeMs) to max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.PositionSetup ->
          min(d.startTimeMs, d.endTimeMs) to max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.Rectangle ->
          min(d.startTimeMs, d.endTimeMs) to max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.FibRetracement ->
          min(d.startTimeMs, d.endTimeMs) to max(d.startTimeMs, d.endTimeMs)
        is SyncedChartDrawing.PriceRange ->
          min(d.startTimeMs, d.endTimeMs) to max(d.startTimeMs, d.endTimeMs)
      }
    val lx = metrics.timeToX(minTime)
    val rx = metrics.timeToX(maxTime)
    if (rx < metrics.left) {
      leftCount++
      if (rx > nearestLeftX) {
        nearestLeftX = rx
        nearestLeftTime = maxTime
      }
    } else if (lx > metrics.right) {
      rightCount++
      if (lx < nearestRightX) {
        nearestRightX = lx
        nearestRightTime = maxTime
      }
    }
  }
  return OffscreenDrawingSummary(leftCount, rightCount, nearestLeftTime, nearestRightTime)
}

sealed class DragTarget(open val drawing: SyncedChartDrawing) {
  data class TrendStart(override val drawing: SyncedChartDrawing.TrendLine) : DragTarget(drawing)

  data class TrendEnd(override val drawing: SyncedChartDrawing.TrendLine) : DragTarget(drawing)

  data class MoveTrendLine(
    val origin: SyncedChartDrawing.TrendLine,
    val anchorTimeMs: Long,
    val anchorPrice: Double,
    override val drawing: SyncedChartDrawing.TrendLine = origin,
  ) : DragTarget(drawing)

  data class SetupTarget(override val drawing: SyncedChartDrawing.PositionSetup) :
    DragTarget(drawing)

  data class SetupStop(override val drawing: SyncedChartDrawing.PositionSetup) : DragTarget(drawing)

  data class SetupEntry(override val drawing: SyncedChartDrawing.PositionSetup) :
    DragTarget(drawing)

  data class SetupEnd(override val drawing: SyncedChartDrawing.PositionSetup) : DragTarget(drawing)

  data class MovePositionSetup(
    val origin: SyncedChartDrawing.PositionSetup,
    val anchorTimeMs: Long,
    val anchorPrice: Double,
    override val drawing: SyncedChartDrawing.PositionSetup = origin,
  ) : DragTarget(drawing)

  data class RectStart(override val drawing: SyncedChartDrawing.Rectangle) : DragTarget(drawing)

  data class RectEnd(override val drawing: SyncedChartDrawing.Rectangle) : DragTarget(drawing)

  data class MoveRectangle(
    val origin: SyncedChartDrawing.Rectangle,
    val anchorTimeMs: Long,
    val anchorPrice: Double,
    override val drawing: SyncedChartDrawing.Rectangle = origin,
  ) : DragTarget(drawing)

  data class LevelLine(override val drawing: SyncedChartDrawing.HorizontalLevel) :
    DragTarget(drawing)

  data class FibStart(override val drawing: SyncedChartDrawing.FibRetracement) : DragTarget(drawing)

  data class FibEnd(override val drawing: SyncedChartDrawing.FibRetracement) : DragTarget(drawing)

  data class MoveFib(
    val origin: SyncedChartDrawing.FibRetracement,
    val anchorTimeMs: Long,
    val anchorPrice: Double,
    override val drawing: SyncedChartDrawing.FibRetracement = origin,
  ) : DragTarget(drawing)

  data class RangeStart(override val drawing: SyncedChartDrawing.PriceRange) : DragTarget(drawing)

  data class RangeEnd(override val drawing: SyncedChartDrawing.PriceRange) : DragTarget(drawing)

  data class MovePriceRange(
    val origin: SyncedChartDrawing.PriceRange,
    val anchorTimeMs: Long,
    val anchorPrice: Double,
    override val drawing: SyncedChartDrawing.PriceRange = origin,
  ) : DragTarget(drawing)

  val isWholeDrawingMove: Boolean
    get() =
      when (this) {
        is MoveTrendLine,
        is MovePositionSetup,
        is MoveRectangle,
        is LevelLine,
        is MoveFib,
        is MovePriceRange -> true
        is TrendStart,
        is TrendEnd,
        is SetupTarget,
        is SetupStop,
        is SetupEntry,
        is SetupEnd,
        is RectStart,
        is RectEnd,
        is FibStart,
        is FibEnd,
        is RangeStart,
        is RangeEnd -> false
      }

  fun withDrawing(updated: SyncedChartDrawing): DragTarget =
    when (this) {
      is TrendStart -> TrendStart(updated as SyncedChartDrawing.TrendLine)
      is TrendEnd -> TrendEnd(updated as SyncedChartDrawing.TrendLine)
      is MoveTrendLine -> copy(drawing = updated as SyncedChartDrawing.TrendLine)
      is SetupTarget -> SetupTarget(updated as SyncedChartDrawing.PositionSetup)
      is SetupStop -> SetupStop(updated as SyncedChartDrawing.PositionSetup)
      is SetupEntry -> SetupEntry(updated as SyncedChartDrawing.PositionSetup)
      is SetupEnd -> SetupEnd(updated as SyncedChartDrawing.PositionSetup)
      is MovePositionSetup -> copy(drawing = updated as SyncedChartDrawing.PositionSetup)
      is RectStart -> RectStart(updated as SyncedChartDrawing.Rectangle)
      is RectEnd -> RectEnd(updated as SyncedChartDrawing.Rectangle)
      is MoveRectangle -> copy(drawing = updated as SyncedChartDrawing.Rectangle)
      is LevelLine -> LevelLine(updated as SyncedChartDrawing.HorizontalLevel)
      is FibStart -> FibStart(updated as SyncedChartDrawing.FibRetracement)
      is FibEnd -> FibEnd(updated as SyncedChartDrawing.FibRetracement)
      is MoveFib -> copy(drawing = updated as SyncedChartDrawing.FibRetracement)
      is RangeStart -> RangeStart(updated as SyncedChartDrawing.PriceRange)
      is RangeEnd -> RangeEnd(updated as SyncedChartDrawing.PriceRange)
      is MovePriceRange -> copy(drawing = updated as SyncedChartDrawing.PriceRange)
    }
}

fun isRectVisibleInPlot(
  leftX: Float,
  rightX: Float,
  minY: Float,
  maxY: Float,
  metrics: ChartPlotMetrics,
  minVisibleWidthPx: Float = 0f,
): Boolean {
  val visibleWidth = min(rightX, metrics.right) - max(leftX, metrics.left)
  if (visibleWidth <= minVisibleWidthPx) return false
  return maxY > metrics.top && minY < metrics.bottom
}

data class PointerSample(val timeMs: Long, val position: ChartPoint)

fun computeReleaseSpeedPxPerSec(
  samples: List<PointerSample>,
  liftTimeMs: Long,
  windowMs: Long = 160L,
  stationaryPauseMs: Long = 120L,
): Float {
  if (samples.size < 2) return 0f
  val last = samples.last()
  if (liftTimeMs - last.timeMs > stationaryPauseMs) return 0f
  val cutoff = last.timeMs - windowMs
  val anchor =
    samples.firstOrNull { it.timeMs >= cutoff && it.timeMs < last.timeMs }
      ?: samples[samples.lastIndex - 1]
  val dtMs = last.timeMs - anchor.timeMs
  if (dtMs <= 0L) return 0f
  return (last.position.distanceTo(anchor.position) / dtMs.toFloat()) * 1000f
}

fun shouldDeleteByFling(
  canFlingDelete: Boolean,
  speedPxPerSec: Float,
  travelDistancePx: Float,
  minVelocityPxPerSec: Float,
  minDistancePx: Float,
): Boolean =
  canFlingDelete && speedPxPerSec >= minVelocityPxPerSec && travelDistancePx >= minDistancePx

private fun distanceToSegment(p: ChartPoint, a: ChartPoint, b: ChartPoint): Float {
  val dx = b.x - a.x
  val dy = b.y - a.y
  val lenSq = dx * dx + dy * dy
  if (lenSq <= 1e-6f) return hypot(p.x - a.x, p.y - a.y)
  val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
  return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

fun findDrawingTarget(
  drawings: List<SyncedChartDrawing>,
  metrics: ChartPlotMetrics,
  pointer: ChartPoint,
  handleHitRadiusPx: Float,
  bodyHitRadiusPx: Float = handleHitRadiusPx,
  minSetupWidthPx: Float = 0f,
): DragTarget? {
  var bestHandleDistance = handleHitRadiusPx
  var bestHandle: DragTarget? = null
  fun considerPoint(target: DragTarget, x: Float, y: Float) {
    val d = hypot(pointer.x - x, pointer.y - y)
    if (d < bestHandleDistance) {
      bestHandleDistance = d
      bestHandle = target
    }
  }
  fun considerHorizontalBar(
    target: DragTarget,
    leftX: Float,
    rightX: Float,
    y: Float,
    maxVerticalDistPx: Float,
  ) {
    val minX = min(leftX, rightX) - bodyHitRadiusPx
    val maxX = max(leftX, rightX) + bodyHitRadiusPx
    if (pointer.x in minX..maxX) {
      val dy = abs(pointer.y - y)
      if (dy < min(bestHandleDistance, maxVerticalDistPx)) {
        bestHandleDistance = dy
        bestHandle = target
      }
    }
  }

  for (drawing in drawings.asReversed()) {
    when (drawing) {
      is SyncedChartDrawing.TrendLine -> {
        considerPoint(
          DragTarget.TrendStart(drawing),
          metrics.timeToX(drawing.startTimeMs),
          metrics.priceToY(drawing.startPrice),
        )
        considerPoint(
          DragTarget.TrendEnd(drawing),
          metrics.timeToX(drawing.endTimeMs),
          metrics.priceToY(drawing.endPrice),
        )
      }
      is SyncedChartDrawing.PositionSetup -> {
        val rawLeftX = metrics.timeToX(drawing.startTimeMs)
        val rawRightX = metrics.timeToX(drawing.endTimeMs)
        val leftX = min(rawLeftX, rawRightX)
        val rightX = max(max(rawLeftX, rawRightX), leftX + minSetupWidthPx)
        val yEntry = metrics.priceToY(drawing.entryPrice)
        val yTarget = metrics.priceToY(drawing.targetPrice)
        val yStop = metrics.priceToY(drawing.stopPrice)
        val midX = (leftX + rightX) / 2f
        considerPoint(DragTarget.SetupTarget(drawing), midX, yTarget)
        considerPoint(DragTarget.SetupStop(drawing), midX, yStop)
        considerPoint(DragTarget.SetupEntry(drawing), leftX, yEntry)
        considerPoint(DragTarget.SetupEnd(drawing), rightX, yEntry)
        val targetBarMaxY = min(handleHitRadiusPx * 0.65f, max(8f, abs(yTarget - yEntry) * 0.4f))
        val stopBarMaxY = min(handleHitRadiusPx * 0.65f, max(8f, abs(yStop - yEntry) * 0.4f))
        considerHorizontalBar(
          DragTarget.SetupTarget(drawing),
          leftX,
          rightX,
          yTarget,
          targetBarMaxY,
        )
        considerHorizontalBar(DragTarget.SetupStop(drawing), leftX, rightX, yStop, stopBarMaxY)
      }
      is SyncedChartDrawing.Rectangle -> {
        considerPoint(
          DragTarget.RectStart(drawing),
          metrics.timeToX(drawing.startTimeMs),
          metrics.priceToY(drawing.startPrice),
        )
        considerPoint(
          DragTarget.RectEnd(drawing),
          metrics.timeToX(drawing.endTimeMs),
          metrics.priceToY(drawing.endPrice),
        )
      }
      is SyncedChartDrawing.HorizontalLevel -> {
        val y = metrics.priceToY(drawing.price)
        val dy = abs(pointer.y - y)
        if (dy < bestHandleDistance) {
          bestHandleDistance = dy
          bestHandle = DragTarget.LevelLine(drawing)
        }
      }
      is SyncedChartDrawing.FibRetracement -> {
        considerPoint(
          DragTarget.FibStart(drawing),
          metrics.timeToX(drawing.startTimeMs),
          metrics.priceToY(drawing.startPrice),
        )
        considerPoint(
          DragTarget.FibEnd(drawing),
          metrics.timeToX(drawing.endTimeMs),
          metrics.priceToY(drawing.endPrice),
        )
      }
      is SyncedChartDrawing.PriceRange -> {
        considerPoint(
          DragTarget.RangeStart(drawing),
          metrics.timeToX(drawing.startTimeMs),
          metrics.priceToY(drawing.startPrice),
        )
        considerPoint(
          DragTarget.RangeEnd(drawing),
          metrics.timeToX(drawing.endTimeMs),
          metrics.priceToY(drawing.endPrice),
        )
      }
    }
  }
  if (bestHandle != null) return bestHandle

  val anchorTimeMs = metrics.xToTimeMs(pointer.x)
  val anchorPrice = metrics.yToPrice(pointer.y.coerceIn(metrics.top, metrics.bottom))

  var bestSegmentDistance = bodyHitRadiusPx
  var bestSegment: DragTarget? = null
  for (drawing in drawings.asReversed()) {
    if (drawing is SyncedChartDrawing.TrendLine) {
      val a = ChartPoint(metrics.timeToX(drawing.startTimeMs), metrics.priceToY(drawing.startPrice))
      val b = ChartPoint(metrics.timeToX(drawing.endTimeMs), metrics.priceToY(drawing.endPrice))
      val d = distanceToSegment(pointer, a, b)
      if (d < bestSegmentDistance) {
        bestSegmentDistance = d
        bestSegment = DragTarget.MoveTrendLine(drawing, anchorTimeMs, anchorPrice)
      }
    }
  }
  if (bestSegment != null) return bestSegment

  for (drawing in drawings.asReversed()) {
    when (drawing) {
      is SyncedChartDrawing.PositionSetup -> {
        val leftX = min(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs))
        val rightX =
          max(
            max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
            leftX + minSetupWidthPx,
          )
        val yEntry = metrics.priceToY(drawing.entryPrice)
        val yTarget = metrics.priceToY(drawing.targetPrice)
        val yStop = metrics.priceToY(drawing.stopPrice)
        val minY = min(yEntry, min(yTarget, yStop))
        val maxY = max(yEntry, max(yTarget, yStop))
        if (
          pointer.x in (leftX - bodyHitRadiusPx)..(rightX + bodyHitRadiusPx) &&
            pointer.y in (minY - bodyHitRadiusPx)..(maxY + bodyHitRadiusPx)
        ) {
          return DragTarget.MovePositionSetup(drawing, anchorTimeMs, anchorPrice)
        }
      }
      is SyncedChartDrawing.Rectangle -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        if (
          pointer.x in (min(sx, ex) - bodyHitRadiusPx)..(max(sx, ex) + bodyHitRadiusPx) &&
            pointer.y in (min(sy, ey) - bodyHitRadiusPx)..(max(sy, ey) + bodyHitRadiusPx)
        ) {
          return DragTarget.MoveRectangle(drawing, anchorTimeMs, anchorPrice)
        }
      }
      is SyncedChartDrawing.FibRetracement -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        val leftX = min(sx, ex)
        val rightX = max(max(sx, ex), leftX + minSetupWidthPx)
        if (
          pointer.x in (leftX - bodyHitRadiusPx)..(rightX + bodyHitRadiusPx) &&
            pointer.y in (min(sy, ey) - bodyHitRadiusPx)..(max(sy, ey) + bodyHitRadiusPx)
        ) {
          return DragTarget.MoveFib(drawing, anchorTimeMs, anchorPrice)
        }
      }
      is SyncedChartDrawing.PriceRange -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        if (
          pointer.x in (min(sx, ex) - bodyHitRadiusPx)..(max(sx, ex) + bodyHitRadiusPx) &&
            pointer.y in (min(sy, ey) - bodyHitRadiusPx)..(max(sy, ey) + bodyHitRadiusPx)
        ) {
          return DragTarget.MovePriceRange(drawing, anchorTimeMs, anchorPrice)
        }
      }
      is SyncedChartDrawing.TrendLine,
      is SyncedChartDrawing.HorizontalLevel -> Unit
    }
  }
  return null
}

private fun clampTimeDelta(deltaMs: Long, minTimeMs: Long): Long =
  if (minTimeMs + deltaMs < 0L) -minTimeMs else deltaMs

private fun clampPriceDelta(deltaPrice: Double, minPrice: Double): Double =
  if (minPrice + deltaPrice <= 1e-6) 1e-6 - minPrice else deltaPrice

fun createDraftTarget(
  tool: ChartDrawTool,
  metrics: ChartPlotMetrics,
  start: ChartPoint,
  authorId: String,
): DragTarget {
  val now = Clock.System.now().toEpochMilliseconds()
  val tag = "${authorId.hashCode().toUInt().toString(16)}-$now"
  val stepMs = metrics.intervalMs.coerceAtLeast(1_000L)
  val startTimeMs =
    snapTimeMsToCandleOpen(
      metrics.xToTimeMs(start.x.coerceIn(metrics.left, metrics.right)),
      metrics.intervalMs,
    )
  val price = metrics.yToPrice(start.y.coerceIn(metrics.top, metrics.bottom)).coerceAtLeast(1e-6)
  val visibleCandles =
    if (metrics.xSpacing > 0f) (metrics.width / metrics.xSpacing).toDouble() else 60.0
  val defaultSpanMs =
    snapTimeMsToCandleOpen(
        (visibleCandles * 0.28 * stepMs).roundToLong().coerceAtLeast(stepMs * 3L),
        metrics.intervalMs,
      )
      .coerceAtLeast(stepMs * 3L)
  val priceSpan = (metrics.maxY - metrics.minY).takeIf { it > 0.0 } ?: (price * 0.02)

  return when (tool) {
    ChartDrawTool.POINTER -> error("Laser pointer does not create a persistent drawing")
    ChartDrawTool.TREND_LINE ->
      DragTarget.TrendEnd(
        SyncedChartDrawing.TrendLine(
          "trend-$tag",
          startTimeMs,
          price,
          startTimeMs,
          price,
          authorId,
          now,
        ),
      )
    ChartDrawTool.POSITION_SETUP ->
      DragTarget.SetupEnd(
        SyncedChartDrawing.PositionSetup(
          id = "setup-$tag",
          startTimeMs = startTimeMs,
          endTimeMs = startTimeMs + defaultSpanMs,
          entryPrice = price,
          targetPrice = price + priceSpan * 0.20,
          stopPrice = (price - priceSpan * 0.10).coerceAtLeast(price * 0.05),
          authorId = authorId,
          updatedAtMs = now,
        ),
      )
    ChartDrawTool.RECTANGLE ->
      DragTarget.RectEnd(
        SyncedChartDrawing.Rectangle(
          "rect-$tag",
          startTimeMs,
          price,
          startTimeMs,
          price,
          authorId,
          now,
        ),
      )
    ChartDrawTool.LEVEL ->
      DragTarget.LevelLine(SyncedChartDrawing.HorizontalLevel("lvl-$tag", price, authorId, now))
    ChartDrawTool.FIB_RETRACEMENT ->
      DragTarget.FibEnd(
        SyncedChartDrawing.FibRetracement(
          "fib-$tag",
          startTimeMs,
          price,
          startTimeMs,
          price,
          authorId,
          now,
        ),
      )
    ChartDrawTool.PRICE_RANGE ->
      DragTarget.RangeEnd(
        SyncedChartDrawing.PriceRange(
          "range-$tag",
          startTimeMs,
          price,
          startTimeMs,
          price,
          authorId,
          now,
        ),
      )
  }
}

fun applyDragTarget(
  currentDrawings: List<SyncedChartDrawing>,
  target: DragTarget,
  timeMs: Long,
  price: Double,
  intervalMs: Long = 60_000L,
): SyncedChartDrawing? {
  val now = Clock.System.now().toEpochMilliseconds()
  val safeTimeMs = snapTimeMsToCandleOpen(timeMs.coerceAtLeast(0L), intervalMs)
  val safePrice = price.coerceAtLeast(1e-6)
  val latest = currentDrawings.firstOrNull { it.id == target.drawing.id } ?: target.drawing
  fun snappedDeltaMs(anchorTimeMs: Long, minOriginTimeMs: Long): Long =
    clampTimeDelta(
      safeTimeMs - snapTimeMsToCandleOpen(anchorTimeMs.coerceAtLeast(0L), intervalMs),
      minOriginTimeMs,
    )
  return when (target) {
    is DragTarget.TrendStart ->
      (latest as? SyncedChartDrawing.TrendLine)?.copy(
        startTimeMs = safeTimeMs,
        startPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.TrendEnd ->
      (latest as? SyncedChartDrawing.TrendLine)?.copy(
        endTimeMs = safeTimeMs,
        endPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.MoveTrendLine -> {
      val dt =
        snappedDeltaMs(target.anchorTimeMs, min(target.origin.startTimeMs, target.origin.endTimeMs))
      val dp =
        clampPriceDelta(
          safePrice - target.anchorPrice,
          min(target.origin.startPrice, target.origin.endPrice),
        )
      target.origin.copy(
        startTimeMs = target.origin.startTimeMs + dt,
        startPrice = target.origin.startPrice + dp,
        endTimeMs = target.origin.endTimeMs + dt,
        endPrice = target.origin.endPrice + dp,
        updatedAtMs = now,
      )
    }
    is DragTarget.SetupTarget ->
      (latest as? SyncedChartDrawing.PositionSetup)?.copy(
        targetPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.SetupStop ->
      (latest as? SyncedChartDrawing.PositionSetup)?.copy(stopPrice = safePrice, updatedAtMs = now)
    is DragTarget.SetupEntry ->
      (latest as? SyncedChartDrawing.PositionSetup)?.let { s ->
        val minPrice = min(s.entryPrice, min(s.targetPrice, s.stopPrice))
        val dp = clampPriceDelta(safePrice - s.entryPrice, minPrice)
        s.copy(
          startTimeMs = safeTimeMs,
          endTimeMs = max(s.endTimeMs, safeTimeMs + intervalMs.coerceAtLeast(1_000L)),
          entryPrice = s.entryPrice + dp,
          targetPrice = s.targetPrice + dp,
          stopPrice = s.stopPrice + dp,
          updatedAtMs = now,
        )
      }
    is DragTarget.SetupEnd ->
      (latest as? SyncedChartDrawing.PositionSetup)?.let { s ->
        val reward = abs(safePrice - s.entryPrice)
        if (reward > s.entryPrice * 1e-5) {
          val stopPrice =
            if (safePrice >= s.entryPrice)
              (s.entryPrice - reward * 0.5).coerceAtLeast(s.entryPrice * 0.01)
            else s.entryPrice + reward * 0.5
          s.copy(
            endTimeMs = safeTimeMs,
            targetPrice = safePrice,
            stopPrice = stopPrice,
            updatedAtMs = now,
          )
        } else {
          s.copy(endTimeMs = safeTimeMs, updatedAtMs = now)
        }
      }
    is DragTarget.MovePositionSetup -> {
      val dt =
        snappedDeltaMs(target.anchorTimeMs, min(target.origin.startTimeMs, target.origin.endTimeMs))
      val minP =
        min(target.origin.entryPrice, min(target.origin.targetPrice, target.origin.stopPrice))
      val dp = clampPriceDelta(safePrice - target.anchorPrice, minP)
      target.origin.copy(
        startTimeMs = target.origin.startTimeMs + dt,
        endTimeMs = target.origin.endTimeMs + dt,
        entryPrice = target.origin.entryPrice + dp,
        targetPrice = target.origin.targetPrice + dp,
        stopPrice = target.origin.stopPrice + dp,
        updatedAtMs = now,
      )
    }
    is DragTarget.RectStart ->
      (latest as? SyncedChartDrawing.Rectangle)?.copy(
        startTimeMs = safeTimeMs,
        startPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.RectEnd ->
      (latest as? SyncedChartDrawing.Rectangle)?.copy(
        endTimeMs = safeTimeMs,
        endPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.MoveRectangle -> {
      val dt =
        snappedDeltaMs(target.anchorTimeMs, min(target.origin.startTimeMs, target.origin.endTimeMs))
      val dp =
        clampPriceDelta(
          safePrice - target.anchorPrice,
          min(target.origin.startPrice, target.origin.endPrice),
        )
      target.origin.copy(
        startTimeMs = target.origin.startTimeMs + dt,
        startPrice = target.origin.startPrice + dp,
        endTimeMs = target.origin.endTimeMs + dt,
        endPrice = target.origin.endPrice + dp,
        updatedAtMs = now,
      )
    }
    is DragTarget.LevelLine ->
      (latest as? SyncedChartDrawing.HorizontalLevel)?.copy(price = safePrice, updatedAtMs = now)
    is DragTarget.FibStart ->
      (latest as? SyncedChartDrawing.FibRetracement)?.copy(
        startTimeMs = safeTimeMs,
        startPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.FibEnd ->
      (latest as? SyncedChartDrawing.FibRetracement)?.copy(
        endTimeMs = safeTimeMs,
        endPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.MoveFib -> {
      val dt =
        snappedDeltaMs(target.anchorTimeMs, min(target.origin.startTimeMs, target.origin.endTimeMs))
      val dp =
        clampPriceDelta(
          safePrice - target.anchorPrice,
          min(target.origin.startPrice, target.origin.endPrice),
        )
      target.origin.copy(
        startTimeMs = target.origin.startTimeMs + dt,
        startPrice = target.origin.startPrice + dp,
        endTimeMs = target.origin.endTimeMs + dt,
        endPrice = target.origin.endPrice + dp,
        updatedAtMs = now,
      )
    }
    is DragTarget.RangeStart ->
      (latest as? SyncedChartDrawing.PriceRange)?.copy(
        startTimeMs = safeTimeMs,
        startPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.RangeEnd ->
      (latest as? SyncedChartDrawing.PriceRange)?.copy(
        endTimeMs = safeTimeMs,
        endPrice = safePrice,
        updatedAtMs = now,
      )
    is DragTarget.MovePriceRange -> {
      val dt =
        snappedDeltaMs(target.anchorTimeMs, min(target.origin.startTimeMs, target.origin.endTimeMs))
      val dp =
        clampPriceDelta(
          safePrice - target.anchorPrice,
          min(target.origin.startPrice, target.origin.endPrice),
        )
      target.origin.copy(
        startTimeMs = target.origin.startTimeMs + dt,
        startPrice = target.origin.startPrice + dp,
        endTimeMs = target.origin.endTimeMs + dt,
        endPrice = target.origin.endPrice + dp,
        updatedAtMs = now,
      )
    }
  }
}

/**
 * Exact G1-continuous concave-cutout pill geometry where the right trade button wraps smoothly
 * around the circular mic button on its left.
 */
data class CutoutPillGeometry(
  val heightPx: Float,
  val radiusPx: Float,
  val cutoutRadiusPx: Float,
  val filletRadiusPx: Float,
  val filletCenterX: Float,
  val alphaDeg: Float,
  val rightOriginX: Float,
  val notchDepthPx: Float,
)

fun computeCutoutPillGeometry(
  heightPx: Float,
  gapPx: Float,
  filletPx: Float,
): CutoutPillGeometry {
  val r = (heightPx / 2f).coerceAtLeast(1f)
  val rCut = r + gapPx.coerceAtLeast(0f)
  val f = filletPx.coerceIn(0.5f, r - 1f)
  val sum = rCut + f
  val diff = r - f
  val dx = sqrt((sum * sum - diff * diff).coerceAtLeast(0f))
  val filletCenterX = r + dx
  val alphaDeg = (atan2(diff.toDouble(), dx.toDouble()) * (180.0 / PI)).toFloat()
  val rightOriginX = (filletCenterX - f).coerceAtLeast(0f)
  val notchDepthPx = (r + rCut - rightOriginX).coerceAtLeast(0f)
  return CutoutPillGeometry(
    heightPx = heightPx,
    radiusPx = r,
    cutoutRadiusPx = rCut,
    filletRadiusPx = f,
    filletCenterX = filletCenterX,
    alphaDeg = alphaDeg,
    rightOriginX = rightOriginX,
    notchDepthPx = notchDepthPx,
  )
}
