package xyz.mcxross.flare.feature.trade

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import xyz.mcxross.flare.venue.model.Candle

private fun Offset.toChartPoint(): ChartPoint = ChartPoint(x, y)

/**
 * Watches chart pointer input on [PointerEventPass.Initial] so existing drawings can be grabbed,
 * moved, and resized seamlessly even when the left drawing rail is dismissed, while empty-space
 * pans/pinches pass untouched to Vico and empty-space holds open the tool rail.
 */
@Composable
fun Modifier.roomChartGestures(
  room: TradeRoomState,
  window: ChartWindow,
  candles: List<Candle> = emptyList(),
  localAuthorId: String = "self",
  selectedDrawingId: String? = null,
  onEnterEditMode: () -> Unit,
  onDrawingLockedHint: () -> Unit = {},
  onSelectDrawing: (String?) -> Unit,
  onBeginDrag: (drawingId: String, initialSnapshot: SyncedChartDrawing?) -> Unit = { _, _ -> },
  onEndDrag: (drawingId: String, finalDrawing: SyncedChartDrawing?, deleted: Boolean) -> Unit =
    { _, _, _ ->
    },
  onUpsertDrawing: (SyncedChartDrawing) -> Unit,
  onRemoveDrawing: (String) -> Unit = {},
  onMoveLaserPointer: (Long?, Double?) -> Unit = { _, _ -> },
): Modifier {
  val latestRoom by rememberUpdatedState(room)
  val latestMetrics by rememberUpdatedState(window.plotMetrics)
  val latestCandles by rememberUpdatedState(candles)
  val latestSelectedDrawingId by rememberUpdatedState(selectedDrawingId)
  val latestEnterEdit by rememberUpdatedState(onEnterEditMode)
  val latestLockedHint by rememberUpdatedState(onDrawingLockedHint)
  val latestSelectDrawing by rememberUpdatedState(onSelectDrawing)
  val latestBeginDrag by rememberUpdatedState(onBeginDrag)
  val latestEndDrag by rememberUpdatedState(onEndDrag)
  val latestUpsert by rememberUpdatedState(onUpsertDrawing)
  val latestRemoveDrawing by rememberUpdatedState(onRemoveDrawing)
  val latestMovePointer by rememberUpdatedState(onMoveLaserPointer)
  val haptic = LocalHapticFeedback.current
  val density = LocalDensity.current
  val handleHitRadiusPx = with(density) { 28.dp.toPx() }
  val bodyHitRadiusPx = with(density) { 18.dp.toPx() }
  val snapThresholdPx = with(density) { 10.dp.toPx() }
  val minSetupWidthPx = with(density) { 36.dp.toPx() }
  val createDragThresholdPx = with(density) { 8.dp.toPx() }
  val flingDeleteMinVelocityPx = with(density) { FLING_DELETE_MIN_VELOCITY_DP.toPx() }
  val flingDeleteMinDistancePx = with(density) { FLING_DELETE_MIN_DISTANCE_DP.toPx() }

  return pointerInput(localAuthorId) {
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
      val m = latestMetrics ?: return@awaitEachGesture
      val current = latestRoom
      if (current.editingDrawings && current.activeTool == ChartDrawTool.POINTER) {
        down.consume()
        latestMovePointer(
          m.xToTimeMs(down.position.x),
          m.yToPrice(down.position.y.coerceIn(m.top, m.bottom)),
        )
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val primary = event.changes.firstOrNull { it.id == down.id }
          val pressed = event.changes.count { it.pressed }
          if (primary == null || !primary.pressed || pressed > 1) {
            latestMovePointer(null, null)
            break
          }
          event.changes.forEach { it.consume() }
          latestMovePointer(
            m.xToTimeMs(primary.position.x),
            m.yToPrice(primary.position.y.coerceIn(m.top, m.bottom)),
          )
        }
        return@awaitEachGesture
      }
      val hit =
        findDrawingTarget(
          drawings = current.drawings,
          metrics = m,
          pointer = down.position.toChartPoint(),
          handleHitRadiusPx = handleHitRadiusPx,
          bodyHitRadiusPx = bodyHitRadiusPx,
          minSetupWidthPx = minSetupWidthPx,
        )

      if (hit != null) {
        if (!current.canEditDrawings) {
          latestSelectDrawing(hit.drawing.id)
          return@awaitEachGesture
        }
        down.consume()
        val wasAlreadySelected = hit.drawing.id == latestSelectedDrawingId
        val canFlingDelete = wasAlreadySelected
        latestSelectDrawing(hit.drawing.id)
        latestBeginDrag(hit.drawing.id, hit.drawing)
        var target: DragTarget = hit
        var moved = false
        val dragSlop = viewConfiguration.touchSlop * 0.5f
        val samples = mutableListOf(PointerSample(down.uptimeMillis, down.position.toChartPoint()))
        var upTimeMs = down.uptimeMillis
        var lifted = false
        var deleted = false
        var lastDragSnapPrice: Double? = null
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          event.changes.forEach { it.consume() }
          val primary = event.changes.firstOrNull { it.id == down.id } ?: break
          val primaryPoint = primary.position.toChartPoint()
          if (!primary.pressed) {
            if (primaryPoint != samples.last().position) {
              samples.add(PointerSample(primary.uptimeMillis, primaryPoint))
            }
            upTimeMs = primary.uptimeMillis
            lifted = true
            break
          }
          if (primaryPoint != samples.last().position) {
            samples.add(PointerSample(primary.uptimeMillis, primaryPoint))
          }
          if (!moved && (primary.position - down.position).getDistance() >= dragSlop) {
            moved = true
          }
          if (moved) {
            val clampedY = primary.position.y.coerceIn(m.top, m.bottom)
            val pointerTimeMs = m.xToTimeMs(primary.position.x)
            val levelPrices =
              latestRoom.drawings
                .filterIsInstance<SyncedChartDrawing.HorizontalLevel>()
                .filter { it.id != target.drawing.id }
                .map { it.price }
            val snap =
              snapPriceToChartTarget(
                rawPrice = m.yToPrice(clampedY),
                metrics = m,
                candles = latestCandles,
                levelPrices = levelPrices,
                thresholdPx = snapThresholdPx,
                nearTimeMs = pointerTimeMs,
              )
            if (snap.snapped && snap.price != lastDragSnapPrice) {
              haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            lastDragSnapPrice = if (snap.snapped) snap.price else null
            val updated =
              applyDragTarget(
                currentDrawings = latestRoom.drawings,
                target = target,
                timeMs = pointerTimeMs,
                price = snap.price,
                intervalMs = m.intervalMs,
              )
            if (updated != null) {
              target = target.withDrawing(updated)
              latestUpsert(updated)
            }
          }
        }
        if (lifted && moved) {
          val speedPxPerSec = computeReleaseSpeedPxPerSec(samples, liftTimeMs = upTimeMs)
          val travelDistancePx = samples.last().position.distanceTo(down.position.toChartPoint())
          if (
            shouldDeleteByFling(
              canFlingDelete = canFlingDelete,
              speedPxPerSec = speedPxPerSec,
              travelDistancePx = travelDistancePx,
              minVelocityPxPerSec = flingDeleteMinVelocityPx,
              minDistancePx = flingDeleteMinDistancePx,
            )
          ) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            latestSelectDrawing(null)
            latestRemoveDrawing(target.drawing.id)
            deleted = true
          }
        }
        latestEndDrag(target.drawing.id, if (deleted) null else target.drawing, deleted)
        return@awaitEachGesture
      }

      if (!current.editingDrawings) {
        var held = true
        var isTap = false
        val timedOut =
          withTimeoutOrNull(HOLD_TO_DRAW_MS) {
            while (held) {
              val event = awaitPointerEvent(PointerEventPass.Initial)
              val pressed = event.changes.count { it.pressed }
              val primary = event.changes.firstOrNull { it.id == down.id }
              if (primary != null && !primary.pressed && pressed == 0) {
                isTap =
                  (primary.position - down.position).getDistance() <= viewConfiguration.touchSlop
                held = false
                return@withTimeoutOrNull false
              }
              if (
                pressed != 1 ||
                  primary == null ||
                  (primary.position - down.position).getDistance() > viewConfiguration.touchSlop
              ) {
                held = false
                return@withTimeoutOrNull false
              }
            }
            false
          } == null && held
        if (isTap) {
          latestSelectDrawing(null)
        } else if (timedOut) {
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          latestSelectDrawing(null)
          if (current.canEditDrawings) {
            latestEnterEdit()
          } else {
            latestLockedHint()
          }
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) break
          }
        }
        return@awaitEachGesture
      }

      if (!current.canEditDrawings) return@awaitEachGesture

      // Drawing rail open & empty space touched: require a deliberate drag (> 8.dp) before
      // spawning shapes (except LEVEL which intentionally places a horizontal level on tap).
      var draft: DragTarget? = null
      var lastDraftSnapPrice: Double? = null
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pressed = event.changes.count { it.pressed }
        val primary = event.changes.firstOrNull { it.id == down.id }
        if (pressed > 1) break
        if (primary == null || !primary.pressed) {
          val activeDraft = draft
          if (activeDraft == null) {
            if (current.activeTool == ChartDrawTool.LEVEL) {
              val rawLevelPrice = m.yToPrice(down.position.y.coerceIn(m.top, m.bottom))
              val levelSnap =
                snapPriceToChartTarget(
                  rawPrice = rawLevelPrice,
                  metrics = m,
                  candles = latestCandles,
                  levelPrices = emptyList(),
                  thresholdPx = snapThresholdPx,
                  nearTimeMs = m.xToTimeMs(down.position.x),
                )
              if (levelSnap.snapped) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              }
              val created =
                createDraftTarget(
                  tool = ChartDrawTool.LEVEL,
                  metrics = m,
                  start = ChartPoint(down.position.x, m.priceToY(levelSnap.price)),
                  authorId = localAuthorId,
                )
              latestBeginDrag(created.drawing.id, null)
              latestUpsert(created.drawing)
              latestEndDrag(created.drawing.id, created.drawing, false)
              latestSelectDrawing(created.drawing.id)
            } else {
              latestSelectDrawing(null)
            }
          } else {
            latestEndDrag(activeDraft.drawing.id, activeDraft.drawing, false)
          }
          break
        }
        event.changes.forEach { it.consume() }
        val dist = (primary.position - down.position).getDistance()
        if (draft == null && dist > createDragThresholdPx) {
          val created =
            createDraftTarget(
              tool = current.activeTool,
              metrics = m,
              start = down.position.toChartPoint(),
              authorId = localAuthorId,
            )
          draft = created
          latestBeginDrag(created.drawing.id, null)
          latestUpsert(created.drawing)
          latestSelectDrawing(created.drawing.id)
        }
        val activeDraft = draft
        if (activeDraft != null) {
          val clampedY = primary.position.y.coerceIn(m.top, m.bottom)
          val pointerTimeMs = m.xToTimeMs(primary.position.x)
          val snap =
            snapPriceToChartTarget(
              rawPrice = m.yToPrice(clampedY),
              metrics = m,
              candles = latestCandles,
              levelPrices =
                latestRoom.drawings
                  .filterIsInstance<SyncedChartDrawing.HorizontalLevel>()
                  .filter { it.id != activeDraft.drawing.id }
                  .map { it.price },
              thresholdPx = snapThresholdPx,
              nearTimeMs = pointerTimeMs,
            )
          if (snap.snapped && snap.price != lastDraftSnapPrice) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
          }
          lastDraftSnapPrice = if (snap.snapped) snap.price else null
          val updated =
            applyDragTarget(
              currentDrawings = latestRoom.drawings,
              target = activeDraft,
              timeMs = pointerTimeMs,
              price = snap.price,
              intervalMs = m.intervalMs,
            )
          if (updated != null) {
            draft = activeDraft.withDrawing(updated)
            latestUpsert(updated)
          }
        }
      }
    }
  }
}

private const val HOLD_TO_DRAW_MS = 450L
private val FLING_DELETE_MIN_VELOCITY_DP = 900.dp
private val FLING_DELETE_MIN_DISTANCE_DP = 48.dp
