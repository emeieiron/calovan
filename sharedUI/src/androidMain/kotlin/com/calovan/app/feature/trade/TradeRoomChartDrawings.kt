package com.calovan.app.feature.trade

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.calovan.app.design.CalovanColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal fun DrawScope.drawSyncedChartDrawings(
  room: TradeRoomState,
  metrics: ChartPlotMetrics,
  selectedDrawingId: String?,
  sideInsetPx: Float,
  handleRadiusPx: Float,
  handleStrokePx: Float,
  lineStrokePx: Float,
  thinStrokePx: Float,
  dash: PathEffect,
  fibDash: PathEffect,
) {
  room.drawings.forEach { drawing ->
    val showHandles =
      room.canEditDrawings && (room.editingDrawings || drawing.id == selectedDrawingId)
    when (drawing) {
      is SyncedChartDrawing.PositionSetup -> {
        val leftX =
          min(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs))
        val rightX =
          max(
            max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
            leftX + 36.dp.toPx(),
          )
        if (rightX < metrics.left - 8f || leftX > metrics.right + 8f) return@forEach
        val yEntry = metrics.priceToY(drawing.entryPrice)
        val yTarget = metrics.priceToY(drawing.targetPrice)
        val yStop = metrics.priceToY(drawing.stopPrice)

        val rewardTop = min(yEntry, yTarget)
        val rewardBottom = max(yEntry, yTarget)
        drawRect(
          brush =
            Brush.verticalGradient(
              colors =
                if (yTarget <= yEntry)
                  listOf(
                    CalovanColors.Positive.copy(alpha = 0.22f),
                    CalovanColors.Positive.copy(alpha = 0.05f),
                  )
                else
                  listOf(
                    CalovanColors.Positive.copy(alpha = 0.05f),
                    CalovanColors.Positive.copy(alpha = 0.22f),
                  ),
              startY = rewardTop,
              endY = max(rewardBottom, rewardTop + 1f),
            ),
          topLeft = Offset(leftX, rewardTop),
          size = Size(rightX - leftX, (rewardBottom - rewardTop).coerceAtLeast(1f)),
        )

        val riskTop = min(yEntry, yStop)
        val riskBottom = max(yEntry, yStop)
        drawRect(
          brush =
            Brush.verticalGradient(
              colors =
                if (yStop >= yEntry)
                  listOf(
                    CalovanColors.Negative.copy(alpha = 0.05f),
                    CalovanColors.Negative.copy(alpha = 0.22f),
                  )
                else
                  listOf(
                    CalovanColors.Negative.copy(alpha = 0.22f),
                    CalovanColors.Negative.copy(alpha = 0.05f),
                  ),
              startY = riskTop,
              endY = max(riskBottom, riskTop + 1f),
            ),
          topLeft = Offset(leftX, riskTop),
          size = Size(rightX - leftX, (riskBottom - riskTop).coerceAtLeast(1f)),
        )

        drawLine(
          color = CalovanColors.Positive,
          start = Offset(leftX, yTarget),
          end = Offset(rightX, yTarget),
          strokeWidth = thinStrokePx,
          pathEffect = dash,
        )
        drawLine(
          color = CalovanColors.Negative,
          start = Offset(leftX, yStop),
          end = Offset(rightX, yStop),
          strokeWidth = thinStrokePx,
          pathEffect = dash,
        )
        drawLine(
          color = if (drawing.isLong) CalovanColors.Positive else CalovanColors.Negative,
          start = Offset(leftX, yEntry),
          end = Offset(rightX, yEntry),
          strokeWidth = lineStrokePx,
        )
        if (showHandles) {
          val midX = (leftX + rightX) / 2f
          drawDragHandle(
            Offset(midX, yTarget),
            handleRadiusPx,
            handleStrokePx,
            CalovanColors.Positive,
          )
          drawDragHandle(
            Offset(midX, yStop),
            handleRadiusPx,
            handleStrokePx,
            CalovanColors.Negative,
          )
          drawDragHandle(Offset(leftX, yEntry), handleRadiusPx, handleStrokePx)
          drawDragHandle(Offset(rightX, yEntry), handleRadiusPx, handleStrokePx)
        }
      }
      is SyncedChartDrawing.HorizontalLevel -> {
        val y = metrics.priceToY(drawing.price)
        if (y >= metrics.top - 4f && y <= metrics.bottom + 4f) {
          drawLine(
            color = CalovanColors.IndicatorCyan.copy(alpha = 0.9f),
            start = Offset(metrics.left, y),
            end = Offset(metrics.right, y),
            strokeWidth = lineStrokePx,
            pathEffect = dash,
          )
          if (showHandles) {
            val handleCenter =
              Offset((metrics.right - sideInsetPx * 2f).coerceAtLeast(metrics.left + 20f), y)
            drawDragHandle(handleCenter, handleRadiusPx, handleStrokePx)
          }
        }
      }
      is SyncedChartDrawing.TrendLine -> {
        val start =
          Offset(metrics.timeToX(drawing.startTimeMs), metrics.priceToY(drawing.startPrice))
        val end = Offset(metrics.timeToX(drawing.endTimeMs), metrics.priceToY(drawing.endPrice))
        drawLine(
          color = CalovanColors.IndicatorCyan,
          start = start,
          end = end,
          strokeWidth = lineStrokePx,
          cap = StrokeCap.Round,
        )
        if (showHandles) {
          drawDragHandle(start, handleRadiusPx, handleStrokePx)
          drawDragHandle(end, handleRadiusPx, handleStrokePx)
        }
      }
      is SyncedChartDrawing.Rectangle -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        val topLeft = Offset(min(sx, ex), min(sy, ey))
        val boxSize = Size(abs(ex - sx).coerceAtLeast(1f), abs(ey - sy).coerceAtLeast(1f))
        drawRect(
          color = CalovanColors.IndicatorCyan.copy(alpha = 0.12f),
          topLeft = topLeft,
          size = boxSize,
        )
        drawRect(
          color = CalovanColors.IndicatorCyan.copy(alpha = 0.8f),
          topLeft = topLeft,
          size = boxSize,
          style = Stroke(width = thinStrokePx),
        )
        if (showHandles) {
          drawDragHandle(Offset(sx, sy), handleRadiusPx, handleStrokePx)
          drawDragHandle(Offset(ex, ey), handleRadiusPx, handleStrokePx)
        }
      }
      is SyncedChartDrawing.FibRetracement -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        val leftX = min(sx, ex)
        val rightX =
          max(ex, sx).let { if (it - leftX < 28.dp.toPx()) leftX + 28.dp.toPx() else it }
        val yHalf = sy + (ey - sy) * 0.5f
        val yGolden = sy + (ey - sy) * 0.618f
        drawRect(
          color = CalovanColors.Warning.copy(alpha = 0.09f),
          topLeft = Offset(leftX, min(yHalf, yGolden)),
          size = Size(rightX - leftX, abs(yGolden - yHalf).coerceAtLeast(1f)),
        )
        FIB_RATIOS.forEach { ratio ->
          val y = sy + (ey - sy) * ratio
          val color =
            when (ratio) {
              0.618f,
              0.5f -> CalovanColors.Warning.copy(alpha = 0.85f)
              0f,
              1f -> CalovanColors.TextSecondary.copy(alpha = 0.8f)
              else -> CalovanColors.IndicatorCyan.copy(alpha = 0.65f)
            }
          drawLine(
            color = color,
            start = Offset(leftX, y),
            end = Offset(rightX, y),
            strokeWidth = thinStrokePx,
            pathEffect = if (ratio == 0f || ratio == 1f) null else fibDash,
          )
        }
        if (showHandles) {
          drawDragHandle(Offset(sx, sy), handleRadiusPx, handleStrokePx)
          drawDragHandle(Offset(ex, ey), handleRadiusPx, handleStrokePx)
        }
      }
      is SyncedChartDrawing.PriceRange -> {
        val sx = metrics.timeToX(drawing.startTimeMs)
        val sy = metrics.priceToY(drawing.startPrice)
        val ex = metrics.timeToX(drawing.endTimeMs)
        val ey = metrics.priceToY(drawing.endPrice)
        val rising = drawing.endPrice >= drawing.startPrice
        val tint = if (rising) CalovanColors.Positive else CalovanColors.Negative
        val topLeft = Offset(min(sx, ex), min(sy, ey))
        val boxSize = Size(abs(ex - sx).coerceAtLeast(1f), abs(ey - sy).coerceAtLeast(1f))
        drawRect(color = tint.copy(alpha = 0.11f), topLeft = topLeft, size = boxSize)
        drawLine(
          color = tint.copy(alpha = 0.7f),
          start = Offset(topLeft.x, sy),
          end = Offset(topLeft.x + boxSize.width, sy),
          strokeWidth = thinStrokePx,
        )
        drawLine(
          color = tint.copy(alpha = 0.7f),
          start = Offset(topLeft.x, ey),
          end = Offset(topLeft.x + boxSize.width, ey),
          strokeWidth = thinStrokePx,
        )
        val midX = topLeft.x + boxSize.width / 2f
        drawLine(
          color = tint,
          start = Offset(midX, sy),
          end = Offset(midX, ey),
          strokeWidth = thinStrokePx,
        )
        if (showHandles) {
          drawDragHandle(Offset(sx, sy), handleRadiusPx, handleStrokePx, tint)
          drawDragHandle(Offset(ex, ey), handleRadiusPx, handleStrokePx, tint)
        }
      }
    }
  }
}

private val FIB_RATIOS = listOf(0f, 0.236f, 0.382f, 0.5f, 0.618f, 0.786f, 1f)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDragHandle(
  center: Offset,
  radius: Float,
  strokeWidth: Float,
  color: Color = CalovanColors.IndicatorCyan,
) {
  drawCircle(
    color = color.copy(alpha = 0.22f),
    radius = radius * 2.1f,
    center = center,
  )
  drawCircle(color = color, radius = radius, center = center)
  drawCircle(
    color = CalovanColors.Canvas,
    radius = radius,
    center = center,
    style = Stroke(width = strokeWidth),
  )
}
