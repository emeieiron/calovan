package xyz.mcxross.flare.feature.trade

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.Position

@Immutable
data class ChartSnapResult(
  val price: Double,
  val snapped: Boolean,
  val anchorTimeMs: Long? = null,
)

/**
 * Magnetically snaps [rawPrice] to any visible candle's OHLC wick/body or existing horizontal level
 * when within [thresholdPx] vertically on the active plot.
 */
internal fun snapPriceToChartTarget(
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

internal sealed interface ChartEditableLine {
  val currentPrice: Double

  data class PositionTp(override val currentPrice: Double) : ChartEditableLine

  data class PositionSl(override val currentPrice: Double) : ChartEditableLine

  data class LimitOrderLine(
    val order: OpenOrder,
    override val currentPrice: Double,
  ) : ChartEditableLine
}

@Immutable
internal data class PendingChartLineEdit(
  val line: ChartEditableLine,
  val newPrice: Double,
)

@Immutable
internal data class DraftOrderOverlay(
  val entryPrice: Double?,
  val takeProfitPrice: Double?,
  val stopLossPrice: Double?,
  val estLiquidationPrice: Double?,
  val isLong: Boolean,
)

@Composable
internal fun Modifier.tradePositionChartGestures(
  stage: TradeStage,
  room: TradeRoomState?,
  activePosition: Position?,
  marketOpenOrders: List<OpenOrder>,
  candles: List<Candle>,
  window: ChartWindow,
  chartBusy: Boolean,
  activeDrag: ChartEditableLine?,
  onStartDrag: (ChartEditableLine, Double) -> Unit,
  onUpdateDrag: (Double, ChartSnapResult) -> Unit,
  onFinishDrag: (ChartEditableLine, Double) -> Unit,
  onCancelDrag: () -> Unit,
): Modifier {
  val density = LocalDensity.current
  val viewConfiguration = LocalViewConfiguration.current
  val haptic = LocalHapticFeedback.current
  val latestStage by rememberUpdatedState(stage)
  val latestRoom by rememberUpdatedState(room)
  val latestPosition by rememberUpdatedState(activePosition)
  val latestOrders by rememberUpdatedState(marketOpenOrders)
  val latestCandles by rememberUpdatedState(candles)
  val latestBusy by rememberUpdatedState(chartBusy)
  val latestMetrics by rememberUpdatedState(window.plotMetrics)
  val latestActiveDrag by rememberUpdatedState(activeDrag)
  val latestOnStart by rememberUpdatedState(onStartDrag)
  val latestOnUpdate by rememberUpdatedState(onUpdateDrag)
  val latestOnFinish by rememberUpdatedState(onFinishDrag)
  val latestOnCancel by rememberUpdatedState(onCancelDrag)

  val hitRadiusPx = with(density) { 22.dp.toPx() }
  val snapThresholdPx = with(density) { 10.dp.toPx() }
  val roomHandleHitPx = with(density) { 28.dp.toPx() }
  val roomBodyHitPx = with(density) { 18.dp.toPx() }
  val minSetupWidthPx = with(density) { 36.dp.toPx() }

  return this.pointerInput(window) {
    val dragSlop = viewConfiguration.touchSlop
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      val m = latestMetrics ?: return@awaitEachGesture
      if (latestStage != TradeStage.MARKET || latestBusy) return@awaitEachGesture
      val r = latestRoom
      if (r?.editingDrawings == true) return@awaitEachGesture
      // Defer to existing room drawing targets if pointer lands directly on a drawing handle.
      if (
        r != null &&
          findDrawingTarget(
            drawings = r.drawings,
            metrics = m,
            pointer = down.position,
            handleHitRadiusPx = roomHandleHitPx,
            bodyHitRadiusPx = roomBodyHitPx,
            minSetupWidthPx = minSetupWidthPx,
          ) != null
      ) {
        return@awaitEachGesture
      }

      val editableLines = buildEditableLines(latestPosition, latestOrders)
      if (editableLines.isEmpty()) return@awaitEachGesture

      val hit =
        editableLines
          .mapNotNull { line ->
            val lineY = m.priceToY(line.currentPrice)
            val dist = abs(down.position.y - lineY)
            if (dist <= hitRadiusPx) line to dist else null
          }
          .minByOrNull { it.second }
          ?.first ?: return@awaitEachGesture

      var moved = false
      var currentPrice = hit.currentPrice
      var lastSnappedPrice: Double? = null
      down.consume()
      latestOnStart(hit, currentPrice)

      var aborted = false
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        if (event.changes.count { it.pressed } > 1) {
          aborted = true
          break
        }
        event.changes.forEach { it.consume() }
        val primary = event.changes.firstOrNull { it.id == down.id } ?: break
        if (!primary.pressed) break
        if (!moved && (primary.position - down.position).getDistance() >= dragSlop) {
          moved = true
        }
        if (moved) {
          val clampedY = primary.position.y.coerceIn(m.top, m.bottom)
          val rawPrice = m.yToPrice(clampedY)
          val levelPrices =
            latestRoom?.drawings?.filterIsInstance<SyncedChartDrawing.HorizontalLevel>()?.map {
              it.price
            } ?: emptyList()
          val snap =
            snapPriceToChartTarget(
              rawPrice = rawPrice,
              metrics = m,
              candles = latestCandles,
              levelPrices = levelPrices,
              thresholdPx = snapThresholdPx,
              nearTimeMs = m.xToTimeMs(primary.position.x),
            )
          if (snap.snapped && snap.price != lastSnappedPrice) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
          lastSnappedPrice = if (snap.snapped) snap.price else null
          currentPrice = snap.price
          latestOnUpdate(currentPrice, snap)
        }
      }

      if (aborted || !moved) {
        latestOnCancel()
      } else {
        latestOnFinish(hit, currentPrice)
      }
    }
  }
}

private fun buildEditableLines(
  position: Position?,
  orders: List<OpenOrder>,
): List<ChartEditableLine> {
  val lines = mutableListOf<ChartEditableLine>()
  position
    ?.takeProfitTriggerPrice
    ?.takeIf { it > 0.0 }
    ?.let {
      lines += ChartEditableLine.PositionTp(it)
    }
  position
    ?.stopLossTriggerPrice
    ?.takeIf { it > 0.0 }
    ?.let {
      lines += ChartEditableLine.PositionSl(it)
    }
  orders
    .filter { !it.isPositionTpSl && !it.reduceOnly && (it.price ?: 0.0) > 0.0 }
    .forEach { order ->
      lines += ChartEditableLine.LimitOrderLine(order, order.price!!)
    }
  return lines
}

@Composable
internal fun TradePositionChartVisuals(
  stage: TradeStage,
  window: ChartWindow,
  markPrice: Double,
  priceDecimals: Int,
  activePosition: Position?,
  marketOpenOrders: List<OpenOrder>,
  marketAlerts: List<PriceAlertEntity>,
  room: TradeRoomState?,
  draftOverlay: DraftOrderOverlay?,
  draggingLine: ChartEditableLine?,
  draggingPrice: Double?,
  snapIndicator: ChartSnapResult?,
  pendingEdit: PendingChartLineEdit?,
  chartBusy: Boolean,
  chartNotice: String?,
  onConfirmEdit: (PendingChartLineEdit) -> Unit,
  onCancelEdit: () -> Unit,
  onDismissNotice: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val metrics = window.plotMetrics ?: return
  val hideDuplicateSelfEntry = room?.sharePosition == true && room.positions.any { it.isSelf }

  BoxWithConstraints(modifier.fillMaxSize()) {
    Canvas(Modifier.fillMaxSize()) {
      val fineDash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
      val denseDash = PathEffect.dashPathEffect(floatArrayOf(5f, 6f))
      val strokeW = 1.3.dp.toPx()

      // 1. Enabled price alerts (amber dashed horizontal lines).
      marketAlerts
        .filter { it.enabled && it.targetPrice > 0.0 }
        .forEach { alert ->
          val y = metrics.priceToY(alert.targetPrice)
          if (y in metrics.top..metrics.bottom) {
            drawLine(
              color = FlareColors.IndicatorOrange.copy(alpha = 0.72f),
              start = Offset(metrics.left, y),
              end = Offset(metrics.right, y),
              strokeWidth = strokeW,
              pathEffect = denseDash,
            )
          }
        }

      // 2. Draft order preview lines while editing a ticket (#7).
      if (stage == TradeStage.EDIT && draftOverlay != null) {
        draftOverlay.entryPrice
          ?.takeIf { it > 0.0 }
          ?.let { price ->
            val y = metrics.priceToY(price)
            if (y in metrics.top..metrics.bottom) {
              drawLine(
                color = FlareColors.TextSecondary.copy(alpha = 0.7f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = strokeW,
                pathEffect = fineDash,
              )
            }
          }
        draftOverlay.takeProfitPrice
          ?.takeIf { it > 0.0 }
          ?.let { price ->
            val y = metrics.priceToY(price)
            if (y in metrics.top..metrics.bottom) {
              drawLine(
                color = FlareColors.Positive.copy(alpha = 0.85f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = strokeW,
                pathEffect = fineDash,
              )
            }
          }
        draftOverlay.stopLossPrice
          ?.takeIf { it > 0.0 }
          ?.let { price ->
            val y = metrics.priceToY(price)
            if (y in metrics.top..metrics.bottom) {
              drawLine(
                color = FlareColors.Negative.copy(alpha = 0.85f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = strokeW,
                pathEffect = fineDash,
              )
            }
          }
        draftOverlay.estLiquidationPrice
          ?.takeIf { it > 0.0 }
          ?.let { price ->
            val y = metrics.priceToY(price)
            if (y in metrics.top..metrics.bottom) {
              drawLine(
                color = FlareColors.IndicatorOrange.copy(alpha = 0.6f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = strokeW,
                pathEffect = denseDash,
              )
            }
          }
      }

      // 3. Active open position & resting orders in MARKET stage (#2).
      if (stage == TradeStage.MARKET) {
        if (activePosition != null) {
          val accent = if (activePosition.isLong) FlareColors.Positive else FlareColors.Negative
          if (!hideDuplicateSelfEntry && activePosition.entryPrice > 0.0) {
            val entryY = metrics.priceToY(activePosition.entryPrice)
            if (entryY in metrics.top..metrics.bottom) {
              drawLine(
                color = accent.copy(alpha = 0.85f),
                start = Offset(metrics.left, entryY),
                end = Offset(metrics.right, entryY),
                strokeWidth = 1.6.dp.toPx(),
              )
            }
          }
          activePosition.liquidationPrice
            ?.takeIf { it > 0.0 }
            ?.let { liq ->
              val liqY = metrics.priceToY(liq)
              if (liqY in metrics.top..metrics.bottom) {
                drawLine(
                  color = FlareColors.Negative.copy(alpha = 0.55f),
                  start = Offset(metrics.left, liqY),
                  end = Offset(metrics.right, liqY),
                  strokeWidth = 1.2.dp.toPx(),
                  pathEffect = denseDash,
                )
              }
            }
          val previewTp =
            when {
              draggingLine is ChartEditableLine.PositionTp && draggingPrice != null -> draggingPrice
              pendingEdit?.line is ChartEditableLine.PositionTp -> pendingEdit.newPrice
              else -> activePosition.takeProfitTriggerPrice
            }
          previewTp
            ?.takeIf { it > 0.0 }
            ?.let { tp ->
              val tpY = metrics.priceToY(tp)
              if (tpY in metrics.top..metrics.bottom) {
                drawLine(
                  color = FlareColors.Positive.copy(alpha = 0.9f),
                  start = Offset(metrics.left, tpY),
                  end = Offset(metrics.right, tpY),
                  strokeWidth = 1.5.dp.toPx(),
                  pathEffect = fineDash,
                )
                drawCircle(
                  color = FlareColors.Positive,
                  radius = 4.5.dp.toPx(),
                  center = Offset(metrics.left + 16.dp.toPx(), tpY),
                )
              }
            }
          val previewSl =
            when {
              draggingLine is ChartEditableLine.PositionSl && draggingPrice != null -> draggingPrice
              pendingEdit?.line is ChartEditableLine.PositionSl -> pendingEdit.newPrice
              else -> activePosition.stopLossTriggerPrice
            }
          previewSl
            ?.takeIf { it > 0.0 }
            ?.let { sl ->
              val slY = metrics.priceToY(sl)
              if (slY in metrics.top..metrics.bottom) {
                drawLine(
                  color = FlareColors.Negative.copy(alpha = 0.9f),
                  start = Offset(metrics.left, slY),
                  end = Offset(metrics.right, slY),
                  strokeWidth = 1.5.dp.toPx(),
                  pathEffect = fineDash,
                )
                drawCircle(
                  color = FlareColors.Negative,
                  radius = 4.5.dp.toPx(),
                  center = Offset(metrics.left + 16.dp.toPx(), slY),
                )
              }
            }
        }

        marketOpenOrders
          .filter { !it.isPositionTpSl && !it.reduceOnly && (it.price ?: 0.0) > 0.0 }
          .forEach { order ->
            val previewPrice =
              when {
                draggingLine is ChartEditableLine.LimitOrderLine &&
                  draggingLine.order.orderId == order.orderId &&
                  draggingPrice != null -> draggingPrice
                pendingEdit?.line is ChartEditableLine.LimitOrderLine &&
                  pendingEdit.line.order.orderId == order.orderId -> pendingEdit.newPrice
                else -> order.price!!
              }
            val y = metrics.priceToY(previewPrice)
            if (y in metrics.top..metrics.bottom) {
              val accent =
                if (order.isBuy) FlareColors.IndicatorCyan else FlareColors.IndicatorOrange
              drawLine(
                color = accent.copy(alpha = 0.85f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = 1.3.dp.toPx(),
                pathEffect = fineDash,
              )
              drawCircle(
                color = accent,
                radius = 4.dp.toPx(),
                center = Offset(metrics.left + 16.dp.toPx(), y),
              )
            }
          }
      }

      // 4. Snap ring highlight on wick anchor when active.
      if (snapIndicator?.snapped == true && snapIndicator.anchorTimeMs != null) {
        val sx = metrics.timeToX(snapIndicator.anchorTimeMs)
        val sy = metrics.priceToY(snapIndicator.price)
        if (sx in metrics.left..metrics.right && sy in metrics.top..metrics.bottom) {
          drawCircle(
            color = FlareColors.IndicatorCyan.copy(alpha = 0.25f),
            radius = 8.dp.toPx(),
            center = Offset(sx, sy),
          )
          drawCircle(
            color = FlareColors.IndicatorCyan,
            radius = 4.dp.toPx(),
            center = Offset(sx, sy),
            style = Stroke(width = 1.5.dp.toPx()),
          )
        }
      }
    }

    // Right-edge tags for alerts, draft lines, position, TP/SL, liq, and limit orders.
    val tagWidthEstimatePx = with(LocalDensity.current) { 148.dp.roundToPx() }
    val tagHeightPx = with(LocalDensity.current) { 22.dp.roundToPx() }

    if (stage == TradeStage.MARKET && activePosition != null) {
      if (!hideDuplicateSelfEntry && activePosition.entryPrice > 0.0) {
        val y = metrics.priceToY(activePosition.entryPrice)
        if (y in metrics.top..metrics.bottom) {
          val signedSize = activePosition.size.toDoubleOrNull() ?: 0.0
          val pnl =
            if (markPrice > 0.0 && signedSize != 0.0) {
              (markPrice - activePosition.entryPrice) * signedSize
            } else null
          val sidePrefix = "${if (activePosition.isLong) "L" else "S"} ${activePosition.leverage}×"
          val label =
            if (pnl != null) "$sidePrefix · ${formatSignedBalance(pnl)}"
            else "$sidePrefix · ${formatPrice(activePosition.entryPrice)}"
          ChartLineTag(
            text = label,
            accent = if (activePosition.isLong) FlareColors.Positive else FlareColors.Negative,
            offset =
              IntOffset(
                (metrics.right.roundToInt() - tagWidthEstimatePx).coerceAtLeast(8),
                (y - tagHeightPx / 2f).roundToInt(),
              ),
          )
        }
      }
      activePosition.liquidationPrice
        ?.takeIf { it > 0.0 }
        ?.let { liq ->
          val y = metrics.priceToY(liq)
          if (y in metrics.top..metrics.bottom) {
            ChartLineTag(
              text = "LIQ ${formatPrice(liq)}",
              accent = FlareColors.Negative,
              offset =
                IntOffset(
                  (metrics.left + 8f).roundToInt(),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
      val previewTp =
        when {
          draggingLine is ChartEditableLine.PositionTp && draggingPrice != null -> draggingPrice
          pendingEdit?.line is ChartEditableLine.PositionTp -> pendingEdit.newPrice
          else -> activePosition.takeProfitTriggerPrice
        }
      previewTp
        ?.takeIf { it > 0.0 }
        ?.let { tp ->
          val y = metrics.priceToY(tp)
          if (y in metrics.top..metrics.bottom) {
            val absSize = abs(activePosition.size.toDoubleOrNull() ?: 0.0)
            val sign = if (activePosition.isLong) 1.0 else -1.0
            val estUsd =
              if (absSize > 0.0) (tp - activePosition.entryPrice) * absSize * sign else null
            val suffix = estUsd?.let { " (${formatSignedBalance(it)})" }.orEmpty()
            ChartLineTag(
              text = "TP ${formatPrice(tp)}$suffix",
              accent = FlareColors.Positive,
              offset =
                IntOffset(
                  (metrics.right.roundToInt() - tagWidthEstimatePx).coerceAtLeast(8),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
      val previewSl =
        when {
          draggingLine is ChartEditableLine.PositionSl && draggingPrice != null -> draggingPrice
          pendingEdit?.line is ChartEditableLine.PositionSl -> pendingEdit.newPrice
          else -> activePosition.stopLossTriggerPrice
        }
      previewSl
        ?.takeIf { it > 0.0 }
        ?.let { sl ->
          val y = metrics.priceToY(sl)
          if (y in metrics.top..metrics.bottom) {
            val absSize = abs(activePosition.size.toDoubleOrNull() ?: 0.0)
            val sign = if (activePosition.isLong) 1.0 else -1.0
            val estUsd =
              if (absSize > 0.0) (sl - activePosition.entryPrice) * absSize * sign else null
            val suffix = estUsd?.let { " (${formatSignedBalance(it)})" }.orEmpty()
            ChartLineTag(
              text = "SL ${formatPrice(sl)}$suffix",
              accent = FlareColors.Negative,
              offset =
                IntOffset(
                  (metrics.right.roundToInt() - tagWidthEstimatePx).coerceAtLeast(8),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
    }

    if (stage == TradeStage.MARKET) {
      marketOpenOrders
        .filter { !it.isPositionTpSl && !it.reduceOnly && (it.price ?: 0.0) > 0.0 }
        .forEach { order ->
          val previewPrice =
            when {
              draggingLine is ChartEditableLine.LimitOrderLine &&
                draggingLine.order.orderId == order.orderId &&
                draggingPrice != null -> draggingPrice
              pendingEdit?.line is ChartEditableLine.LimitOrderLine &&
                pendingEdit.line.order.orderId == order.orderId -> pendingEdit.newPrice
              else -> order.price!!
            }
          val y = metrics.priceToY(previewPrice)
          if (y in metrics.top..metrics.bottom) {
            val sideText = if (order.isBuy) "LIMIT BUY" else "LIMIT SELL"
            ChartLineTag(
              text = "$sideText ${formatPrice(previewPrice)}",
              accent = if (order.isBuy) FlareColors.IndicatorCyan else FlareColors.IndicatorOrange,
              offset =
                IntOffset(
                  (metrics.left + 8f).roundToInt(),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
    }

    if (stage == TradeStage.EDIT && draftOverlay != null) {
      draftOverlay.takeProfitPrice
        ?.takeIf { it > 0.0 }
        ?.let { tp ->
          val y = metrics.priceToY(tp)
          if (y in metrics.top..metrics.bottom) {
            ChartLineTag(
              text = "TP ${formatPrice(tp)}",
              accent = FlareColors.Positive,
              offset =
                IntOffset(
                  (metrics.right.roundToInt() - tagWidthEstimatePx).coerceAtLeast(8),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
      draftOverlay.stopLossPrice
        ?.takeIf { it > 0.0 }
        ?.let { sl ->
          val y = metrics.priceToY(sl)
          if (y in metrics.top..metrics.bottom) {
            ChartLineTag(
              text = "SL ${formatPrice(sl)}",
              accent = FlareColors.Negative,
              offset =
                IntOffset(
                  (metrics.right.roundToInt() - tagWidthEstimatePx).coerceAtLeast(8),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
      draftOverlay.estLiquidationPrice
        ?.takeIf { it > 0.0 }
        ?.let { liq ->
          val y = metrics.priceToY(liq)
          if (y in metrics.top..metrics.bottom) {
            ChartLineTag(
              text = "EST LIQ ${formatPrice(liq)}",
              accent = FlareColors.IndicatorOrange,
              offset =
                IntOffset(
                  (metrics.left + 8f).roundToInt(),
                  (y - tagHeightPx / 2f).roundToInt(),
                ),
            )
          }
        }
    }

    marketAlerts
      .filter { it.enabled && it.targetPrice > 0.0 }
      .forEach { alert ->
        val y = metrics.priceToY(alert.targetPrice)
        if (y in metrics.top..metrics.bottom) {
          ChartLineTag(
            text = "Alert ${formatPrice(alert.targetPrice)}",
            accent = FlareColors.IndicatorOrange,
            offset =
              IntOffset(
                (metrics.left + 8f).roundToInt(),
                (y - tagHeightPx / 2f).roundToInt(),
              ),
          )
        }
      }

    // Floating confirm / cancel pill after dragging TP/SL or limit order.
    if (pendingEdit != null) {
      val label =
        when (val line = pendingEdit.line) {
          is ChartEditableLine.PositionTp -> "Move TP → ${formatPrice(pendingEdit.newPrice)}"
          is ChartEditableLine.PositionSl -> "Move SL → ${formatPrice(pendingEdit.newPrice)}"
          is ChartEditableLine.LimitOrderLine ->
            "Move ${if (line.order.isBuy) "buy" else "sell"} → ${formatPrice(pendingEdit.newPrice)}"
        }
      Row(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .padding(bottom = 10.dp)
            .clip(CircleShape)
            .background(FlareColors.Surface.copy(alpha = 0.96f))
            .border(1.dp, FlareColors.BorderDefault, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextPrimary,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
        )
        Text(
          text = "Cancel",
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextSecondary,
          modifier = Modifier.clickable(enabled = !chartBusy, onClick = onCancelEdit),
        )
        Text(
          text = if (chartBusy) "Updating…" else "Confirm",
          style = MaterialTheme.typography.labelSmall,
          color = if (chartBusy) FlareColors.TextDisabled else FlareColors.Positive,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.clickable(enabled = !chartBusy) { onConfirmEdit(pendingEdit) },
        )
      }
    } else if (chartNotice != null) {
      Box(
        modifier =
          Modifier.align(Alignment.TopCenter)
            .padding(top = 6.dp)
            .clip(CircleShape)
            .background(FlareColors.Surface.copy(alpha = 0.95f))
            .border(1.dp, FlareColors.BorderDefault, CircleShape)
            .clickable(onClick = onDismissNotice)
            .padding(horizontal = 12.dp, vertical = 5.dp),
      ) {
        Text(
          text = chartNotice,
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextPrimary,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
private fun ChartLineTag(
  text: String,
  accent: Color,
  offset: IntOffset,
) {
  Box(
    modifier =
      Modifier.offset { offset }
        .clip(CircleShape)
        .background(FlareColors.Surface.copy(alpha = 0.92f))
        .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
        .padding(horizontal = 7.dp, vertical = 2.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = accent,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}
