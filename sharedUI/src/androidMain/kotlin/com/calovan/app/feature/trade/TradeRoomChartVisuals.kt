package com.calovan.app.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatPrice
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Non-interactive visual layer over [CalovanPriceChart] rendering synced open positions and synced
 * chart drawings anchored in domain `(timeMs, price)` coordinates via [ChartWindow.plotMetrics],
 * plus quiet off-screen jump indicators, Follow pill, Undo toast, and "Use setup" pill.
 */
@Composable
fun TradeRoomChartVisuals(
  room: TradeRoomState,
  window: ChartWindow,
  priceDecimals: Int,
  selectedDrawingId: String? = null,
  showTradeActions: Boolean = true,
  markPrice: Double = 0.0,
  onFollowPresenter: () -> Unit = {},
  onJumpToTime: (Long) -> Unit = {},
  onUsePositionSetup: (SyncedChartDrawing.PositionSetup) -> Unit = {},
  onSharePositionSetup: (SyncedChartDrawing.PositionSetup) -> Unit = {},
  onCreateAlertAtPrice: (Double) -> Unit = {},
  onReact: (RoomReactionKind, String?) -> Unit = { _, _ -> },
  onUndoRecentDelete: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val metrics = window.plotMetrics ?: return
  val density = LocalDensity.current
  val handleRadiusPx = with(density) { 5.5.dp.toPx() }
  val dash = remember(density) { density.dashEffect(5.dp, 4.dp) }
  val fibDash = remember(density) { density.dashEffect(4.dp, 4.dp) }
  val positionDash = remember(density) { density.dashEffect(3.dp, 4.dp) }
  val diamond = remember { Path() }
  val lineStrokePx = with(density) { 1.75.dp.toPx() }
  val thinStrokePx = with(density) { 1.25.dp.toPx() }
  val handleStrokePx = with(density) { 2.dp.toPx() }

  BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
    val maxWidthPx = with(density) { maxWidth.toPx() }
    val maxHeightPx = with(density) { maxHeight.toPx() }
    val pillTopMarginPx = with(density) { 4.dp.toPx() }
    val pillHeightPx = with(density) { 22.dp.toPx() }
    val pillGapPx = with(density) { 4.dp.toPx() }
    val sideInsetPx = with(density) { 12.dp.toPx() }
    val positionChipOffsetDp by animateDpAsState(if (room.editingDrawings) 56.dp else 12.dp)
    val positionChipOffsetPx = with(density) { positionChipOffsetDp.toPx() }

    Canvas(Modifier.fillMaxSize()) {
      // 1. Synced shared chart drawings in domain (timeMs, price) coordinates.
      drawSyncedChartDrawings(
        room = room,
        metrics = metrics,
        selectedDrawingId = selectedDrawingId,
        sideInsetPx = sideInsetPx,
        handleRadiusPx = handleRadiusPx,
        handleStrokePx = handleStrokePx,
        lineStrokePx = lineStrokePx,
        thinStrokePx = thinStrokePx,
        dash = dash,
        fibDash = fibDash,
      )

      // 2. Synced open position entry lines.
      room.positions.forEach { pos ->
        val rawY = metrics.priceToY(pos.entryPrice)
        if (rawY >= metrics.top - 2f && rawY <= metrics.bottom + 2f) {
          val lineColor =
            (if (pos.isLong) CalovanColors.Positive else CalovanColors.Negative).copy(alpha = 0.55f)
          drawLine(
            color = lineColor,
            start = Offset(metrics.left, rawY),
            end = Offset(metrics.right, rawY),
            strokeWidth = thinStrokePx,
            pathEffect = positionDash,
          )
        }
      }

      // 2b. Live trade execution callout markers.
      val markerRadius = 5.5.dp.toPx()
      room.tradeCallouts.forEach { callout ->
        if (callout.createdAtMs <= 0L) return@forEach
        val cx = metrics.timeToX(callout.createdAtMs)
        val cy = metrics.priceToY(callout.price)
        if (
          cx in (metrics.left - markerRadius)..(metrics.right + markerRadius) &&
            cy in (metrics.top - markerRadius)..(metrics.bottom + markerRadius)
        ) {
          val tint = if (callout.isLong) CalovanColors.Positive else CalovanColors.Negative
          drawCircle(
            color = tint.copy(alpha = 0.24f),
            radius = markerRadius * 1.9f,
            center = Offset(cx, cy),
          )
          diamond.apply {
            reset()
            moveTo(cx, cy - markerRadius)
            lineTo(cx + markerRadius, cy)
            lineTo(cx, cy + markerRadius)
            lineTo(cx - markerRadius, cy)
            close()
          }
          drawPath(path = diamond, color = tint)
        }
      }

      // 2c. Ephemeral synced laser pointers.
      room.laserPointers.values.forEach { pointer ->
        val px = metrics.timeToX(pointer.timeMs)
        val py = metrics.priceToY(pointer.price)
        if (
          px in (metrics.left - 12f)..(metrics.right + 12f) &&
            py in (metrics.top - 12f)..(metrics.bottom + 12f)
        ) {
          val center = Offset(px, py)
          drawCircle(
            color = CalovanColors.IndicatorCyan.copy(alpha = 0.22f),
            radius = 14.dp.toPx(),
            center = center,
          )
          drawCircle(
            color = CalovanColors.IndicatorCyan.copy(alpha = 0.65f),
            radius = 7.dp.toPx(),
            center = center,
            style = Stroke(width = thinStrokePx),
          )
          drawCircle(color = CalovanColors.IndicatorCyan, radius = 3.5.dp.toPx(), center = center)
        }
      }
    }

    // Laser pointer author labels.
    room.laserPointers.values.forEach { pointer ->
      if (pointer.participantId == room.participantId) return@forEach
      val label = pointer.displayName?.takeIf { it.isNotBlank() } ?: return@forEach
      val px = metrics.timeToX(pointer.timeMs)
      val py = metrics.priceToY(pointer.price)
      if (px in metrics.left..metrics.right && py in metrics.top..metrics.bottom) {
        Box(
          modifier =
            Modifier.offset {
                IntOffset(
                  (px + with(density) { 10.dp.toPx() }).roundToInt(),
                  (py - with(density) { 10.dp.toPx() }).coerceAtLeast(0f).roundToInt(),
                )
              }
              .clip(CircleShape)
              .background(CalovanColors.Surface.copy(alpha = 0.92f))
              .border(1.dp, CalovanColors.IndicatorCyan.copy(alpha = 0.5f), CircleShape)
              .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            label,
            color = CalovanColors.IndicatorCyan,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
          )
        }
      }
    }

    // 3. PositionSetup labels (exact domain Target / Entry / Stop prices).
    room.drawings.filterIsInstance<SyncedChartDrawing.PositionSetup>().forEach { setup ->
      val leftX = min(metrics.timeToX(setup.startTimeMs), metrics.timeToX(setup.endTimeMs))
      val rightX =
        max(
          max(metrics.timeToX(setup.startTimeMs), metrics.timeToX(setup.endTimeMs)),
          leftX + with(density) { 36.dp.toPx() },
        )
      val yEntry = metrics.priceToY(setup.entryPrice)
      val yTarget = metrics.priceToY(setup.targetPrice)
      val yStop = metrics.priceToY(setup.stopPrice)
      val minY = min(yEntry, min(yTarget, yStop))
      val maxY = max(yEntry, max(yTarget, yStop))
      if (
        !isRectVisibleInPlot(
          leftX,
          rightX,
          minY,
          maxY,
          metrics,
          minVisibleWidthPx = with(density) { 24.dp.toPx() },
        )
      ) {
        return@forEach
      }
      val labelX =
        leftX.coerceIn(
          if (room.editingDrawings) positionChipOffsetPx else sideInsetPx,
          (maxWidthPx - with(density) { 170.dp.toPx() }).coerceAtLeast(sideInsetPx),
        )
      val labelHeight = with(density) { 18.dp.toPx() }
      val visibleYRange = (metrics.top - labelHeight)..(metrics.bottom + labelHeight)
      val targetLabelY =
        (if (yTarget <= yEntry) yTarget - labelHeight - 2f else yTarget + 2f).coerceIn(
          pillTopMarginPx,
          (maxHeightPx - labelHeight - pillTopMarginPx).coerceAtLeast(0f),
        )
      val stopLabelY =
        (if (yStop >= yEntry) yStop + 2f else yStop - labelHeight - 2f).coerceIn(
          pillTopMarginPx,
          (maxHeightPx - labelHeight - pillTopMarginPx).coerceAtLeast(0f),
        )

      if (yTarget in visibleYRange) {
        Text(
          "Target ${formatPrice(setup.targetPrice)} (${formatRoomSignedPercent(setup.targetPercent)})",
          modifier = Modifier.offset { IntOffset(labelX.roundToInt(), targetLabelY.roundToInt()) },
          color = CalovanColors.Positive,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Clip,
        )
      }
      if (yEntry in visibleYRange) {
        Text(
          "Entry ${formatPrice(setup.entryPrice)}",
          modifier =
            Modifier.offset {
              val xRightLabel =
                (rightX - with(density) { 110.dp.toPx() }).coerceIn(
                  labelX,
                  (maxWidthPx - with(density) { 116.dp.toPx() }).coerceAtLeast(labelX),
                )
              val entryY =
                (yEntry - labelHeight - 2f).coerceIn(
                  pillTopMarginPx,
                  (maxHeightPx - labelHeight - pillTopMarginPx).coerceAtLeast(0f),
                )
              IntOffset(xRightLabel.roundToInt(), entryY.roundToInt())
            },
          color = if (setup.isLong) CalovanColors.Positive else CalovanColors.Negative,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
        )
      }
      if (yStop in visibleYRange) {
        Text(
          "Stop ${formatPrice(setup.stopPrice)} (${formatRoomSignedPercent(setup.stopPercent)})",
          modifier = Modifier.offset { IntOffset(labelX.roundToInt(), stopLabelY.roundToInt()) },
          color = CalovanColors.Negative,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Clip,
        )
      }
    }

    // 4. PriceRange measurement pills.
    room.drawings.filterIsInstance<SyncedChartDrawing.PriceRange>().forEach { range ->
      val sx = metrics.timeToX(range.startTimeMs)
      val sy = metrics.priceToY(range.startPrice)
      val ex = metrics.timeToX(range.endTimeMs)
      val ey = metrics.priceToY(range.endPrice)
      if (!isRectVisibleInPlot(min(sx, ex), max(sx, ex), min(sy, ey), max(sy, ey), metrics)) {
        return@forEach
      }
      val delta = range.endPrice - range.startPrice
      val pct = if (range.startPrice > 0.0) (delta / range.startPrice) * 100.0 else 0.0
      val tint = if (delta >= 0.0) CalovanColors.Positive else CalovanColors.Negative
      val centerX =
        ((sx + ex) / 2f).coerceIn(
          with(density) { 56.dp.toPx() },
          (maxWidthPx - with(density) { 80.dp.toPx() }).coerceAtLeast(
            with(density) { 56.dp.toPx() },
          ),
        )
      val labelY =
        ((sy + ey) / 2f - pillHeightPx / 2f).coerceIn(
          pillTopMarginPx,
          (maxHeightPx - pillHeightPx - pillTopMarginPx).coerceAtLeast(0f),
        )
      Box(
        modifier =
          Modifier.offset {
              IntOffset(
                (centerX - with(density) { 52.dp.toPx() }).roundToInt(),
                labelY.roundToInt(),
              )
            }
            .clip(RoundedCornerShape(CalovanRadius.Xs))
            .background(CalovanColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, tint.copy(alpha = 0.55f), RoundedCornerShape(CalovanRadius.Xs))
            .padding(horizontal = 7.dp, vertical = 2.dp),
      ) {
        Text(
          formatRoomSignedPercent(pct),
          color = tint,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    // 5. Compact position pills on the left, shifting aside cleanly when the left rail opens.
    val placedY = mutableListOf<Float>()
    room.positions.forEach { pos ->
      val idealY = metrics.priceToY(pos.entryPrice) - pillHeightPx / 2f
      var yPx =
        idealY.coerceIn(
          pillTopMarginPx,
          (maxHeightPx - pillHeightPx - pillTopMarginPx).coerceAtLeast(pillTopMarginPx),
        )
      while (placedY.any { abs(it - yPx) < pillHeightPx + pillGapPx }) {
        val shiftedDown = yPx + pillHeightPx + pillGapPx
        yPx =
          if (shiftedDown + pillHeightPx <= maxHeightPx - pillTopMarginPx) shiftedDown
          else (yPx - pillHeightPx - pillGapPx).coerceAtLeast(pillTopMarginPx)
        if (placedY.any { abs(it - yPx) < pillHeightPx + pillGapPx }) break
      }
      placedY.add(yPx)
      SyncedPositionChip(
        position = pos,
        priceDecimals = priceDecimals,
        markPrice = markPrice,
        modifier =
          Modifier.offset {
            IntOffset(x = positionChipOffsetPx.roundToInt(), y = yPx.roundToInt())
          },
      )
    }

    // 6. Right-aligned compact price pills for horizontal levels.
    room.drawings.filterIsInstance<SyncedChartDrawing.HorizontalLevel>().forEach { level ->
      val rawY = metrics.priceToY(level.price)
      if (rawY >= metrics.top - 4f && rawY <= metrics.bottom + 4f) {
        val pillY =
          (rawY - pillHeightPx / 2f).coerceIn(
            pillTopMarginPx,
            (maxHeightPx - pillHeightPx - pillTopMarginPx).coerceAtLeast(pillTopMarginPx),
          )
        Box(
          modifier =
            Modifier.align(Alignment.TopEnd)
              .offset { IntOffset(x = (-sideInsetPx).roundToInt(), y = pillY.roundToInt()) }
              .clip(RoundedCornerShape(CalovanRadius.Xs))
              .background(CalovanColors.Surface.copy(alpha = 0.94f))
              .border(1.dp, CalovanColors.IndicatorCyan.copy(alpha = 0.55f), RoundedCornerShape(CalovanRadius.Xs))
              .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
          Text(
            formatPrice(level.price),
            color = CalovanColors.IndicatorCyan,
            style = MaterialTheme.typography.labelSmall,
          )
        }
      }
    }

    // 7. Ephemeral peer active-drag indicator badges.
    room.editingLocks.forEach { (lockedId, peerId) ->
      if (peerId == room.participantId) return@forEach
      val peer = room.participants.firstOrNull { it.id == peerId } ?: return@forEach
      val drawing = room.drawings.firstOrNull { it.id == lockedId } ?: return@forEach
      val anchor = roomDrawingBadgeAnchor(drawing, metrics) ?: return@forEach
      if (anchor.x in metrics.left..metrics.right && anchor.y in metrics.top..metrics.bottom) {
        RoomAvatar(
          participant = peer,
          size = 16.dp,
          ringColor = CalovanColors.IndicatorCyan,
          modifier =
            Modifier.offset {
              IntOffset(
                (anchor.x - with(density) { 8.dp.toPx() }).roundToInt(),
                (anchor.y - with(density) { 20.dp.toPx() }).coerceAtLeast(4f).roundToInt(),
              )
            },
        )
      }
    }

    // 8. Off-screen horizontal & vertical drawing jump/edge pills (Option A).
    val offscreenSummary =
      remember(room.drawings, metrics) { computeOffscreenDrawings(room.drawings, metrics) }
    val verticalOffscreen =
      remember(room.drawings, metrics) { computeOffscreenVerticalPrices(room.drawings, metrics) }
    verticalOffscreen.abovePrice?.let { price ->
      ChartPillButton(
        text = "↑ ${formatPrice(price)}",
        accent = CalovanColors.IndicatorCyan,
        onClick = {},
        modifier =
          Modifier.align(Alignment.TopEnd)
            .padding(
              top = if (!room.isPresenter && room.participants.size > 1) 36.dp else 6.dp,
              end = 12.dp,
            ),
      )
    }
    verticalOffscreen.belowPrice?.let { price ->
      ChartPillButton(
        text = "↓ ${formatPrice(price)}",
        accent = CalovanColors.IndicatorCyan,
        onClick = {},
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .padding(
              bottom = if (offscreenSummary.rightCount > 0) 42.dp else 10.dp,
              end = 12.dp,
            ),
      )
    }
    val nearestLeftTimeMs = offscreenSummary.nearestLeftTimeMs
    if (offscreenSummary.leftCount > 0 && nearestLeftTimeMs != null) {
      ChartPillButton(
        text = "← ${offscreenSummary.leftCount}",
        onClick = { onJumpToTime(nearestLeftTimeMs) },
        modifier =
          Modifier.align(Alignment.BottomStart)
            .padding(start = if (room.editingDrawings) 56.dp else 10.dp, bottom = 10.dp),
      )
    }
    val nearestRightTimeMs = offscreenSummary.nearestRightTimeMs
    if (offscreenSummary.rightCount > 0 && nearestRightTimeMs != null) {
      ChartPillButton(
        text = "${offscreenSummary.rightCount} →",
        onClick = { onJumpToTime(nearestRightTimeMs) },
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp),
      )
    }

    // 9. Presenter Follow / Following badge at top-right.
    val presenter = room.participants.firstOrNull { it.id == room.presenterId }
    if (!room.isPresenter && room.participants.size > 1 && presenter != null) {
      val following = room.followingPresenter
      Row(
        modifier =
          Modifier.align(Alignment.TopEnd)
            .padding(top = 6.dp, end = 12.dp)
            .clip(CircleShape)
            .background(
              if (following) CalovanColors.Surface.copy(alpha = 0.88f) else CalovanColors.Positive,
            )
            .border(
              1.dp,
              if (following) CalovanColors.BorderDefault else CalovanColors.Positive,
              CircleShape,
            )
            .then(if (!following) Modifier.clickable(onClick = onFollowPresenter) else Modifier)
            .padding(start = 5.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        RoomAvatar(
          participant = presenter,
          size = 15.dp,
          ringColor = if (following) CalovanColors.Surface else CalovanColors.Positive,
        )
        Text(
          if (following) "Following" else "Follow",
          color = if (following) CalovanColors.TextSecondary else Color.Black,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }

    // 10. Selected PositionSetup or HorizontalLevel -> alert / share PNG card / "Use setup".
    val selectedSetup =
      if (showTradeActions && selectedDrawingId != null) {
        room.drawings.firstOrNull { it.id == selectedDrawingId }
          as? SyncedChartDrawing.PositionSetup
      } else null
    val selectedLevel =
      if (showTradeActions && selectedDrawingId != null) {
        room.drawings.firstOrNull { it.id == selectedDrawingId }
          as? SyncedChartDrawing.HorizontalLevel
      } else null
    if (selectedSetup != null) {
      Row(
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .padding(
              end = 10.dp,
              bottom = if (offscreenSummary.rightCount > 0) 42.dp else 10.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ChartPillButton(
          text = "Alert",
          accent = CalovanColors.IndicatorOrange,
          onClick = { onCreateAlertAtPrice(selectedSetup.entryPrice) },
        )
        ChartPillButton(
          text = "Share",
          accent = CalovanColors.TextPrimary,
          onClick = { onSharePositionSetup(selectedSetup) },
        )
        ChartPillButton(
          text = "Use setup",
          accent = if (selectedSetup.isLong) CalovanColors.Positive else CalovanColors.Negative,
          onClick = { onUsePositionSetup(selectedSetup) },
        )
      }
    } else if (selectedLevel != null) {
      ChartPillButton(
        text = "Alert ${formatPrice(selectedLevel.price)}",
        accent = CalovanColors.IndicatorOrange,
        onClick = { onCreateAlertAtPrice(selectedLevel.price) },
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .padding(
              end = 10.dp,
              bottom = if (offscreenSummary.rightCount > 0) 42.dp else 10.dp,
            ),
      )
    }

    // 10a-bis. Live room price alert banner broadcast by any member.
    androidx.compose.animation.AnimatedVisibility(
      visible = room.activeAlertBanner != null && room.activeCalloutBanner == null,
      modifier =
        Modifier.align(Alignment.TopCenter).padding(top = if (room.notice != null) 34.dp else 6.dp),
      enter = fadeIn(tween(150)),
      exit = fadeOut(tween(180)),
    ) {
      room.activeAlertBanner?.let { alertHit ->
        val actor = roomMemberLabel(room, alertHit.participantId, alertHit.displayName)
        val dirWord =
          if (alertHit.direction.equals("below", ignoreCase = true)) "below" else "above"
        Box(
          Modifier.clip(CircleShape)
            .background(CalovanColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, CalovanColors.IndicatorOrange.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            "$actor · ${alertHit.symbol} crossed $dirWord ${formatPrice(alertHit.targetPrice)}",
            color = CalovanColors.IndicatorOrange,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }

    // 10b. Live trade execution callout banner (no position size exposed).
    androidx.compose.animation.AnimatedVisibility(
      visible = room.activeCalloutBanner != null,
      modifier =
        Modifier.align(Alignment.TopCenter).padding(top = if (room.notice != null) 34.dp else 6.dp),
      enter = fadeIn(tween(150)),
      exit = fadeOut(tween(180)),
    ) {
      room.activeCalloutBanner?.let { callout ->
        val accent = if (callout.isLong) CalovanColors.Positive else CalovanColors.Negative
        val actor = roomMemberLabel(room, callout.participantId, callout.displayName)
        val verb =
          when (callout.action) {
            "close" -> "closed"
            else -> if (callout.isLong) "entered long" else "entered short"
          }
        val lev = callout.leverage?.let { " ${it}×" }.orEmpty()
        Box(
          Modifier.clip(CircleShape)
            .background(CalovanColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            "$actor $verb$lev · ${formatPrice(callout.price)}",
            color = accent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
        }
      }
    }

    // 10c. Quiet listener reaction trigger + transient reaction pills.
    if (showTradeActions && !room.editingDrawings && room.connected) {
      var reactionsExpanded by remember(room.roomId) { mutableStateOf(false) }
      Column(
        modifier =
          Modifier.align(Alignment.BottomStart)
            .padding(
              start = 10.dp,
              bottom = if (offscreenSummary.leftCount > 0) 42.dp else 10.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.Start,
      ) {
        room.reactions.takeLast(3).forEach { reaction ->
          val actor = roomMemberLabel(room, reaction.participantId, reaction.displayName)
          Box(
            Modifier.clip(CircleShape)
              .background(CalovanColors.Surface.copy(alpha = 0.9f))
              .border(1.dp, CalovanColors.IndicatorCyan.copy(alpha = 0.45f), CircleShape)
              .padding(horizontal = 8.dp, vertical = 2.dp),
          ) {
            Text(
              "$actor · ${reaction.kind.label}",
              color = CalovanColors.TextPrimary,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
            )
          }
        }
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier =
              Modifier.size(28.dp)
                .clip(CircleShape)
                .background(CalovanColors.Surface.copy(alpha = 0.92f))
                .border(
                  1.dp,
                  if (reactionsExpanded) CalovanColors.IndicatorCyan.copy(alpha = 0.5f)
                  else CalovanColors.BorderDefault,
                  CircleShape,
                )
                .clearAndSetSemantics {
                  contentDescription =
                    if (reactionsExpanded) "Close reactions" else "Send room reaction"
                  role = Role.Button
                }
                .clickable { reactionsExpanded = !reactionsExpanded },
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (reactionsExpanded) CalovanIcons.Close else CalovanIcons.Reaction,
              contentDescription = null,
              modifier = Modifier.size(14.dp),
              tint =
                if (reactionsExpanded) CalovanColors.IndicatorCyan else CalovanColors.TextSecondary,
            )
          }
          AnimatedVisibility(
            visible = reactionsExpanded,
            enter = fadeIn(tween(120)) + expandHorizontally(tween(140)),
            exit = fadeOut(tween(100)) + shrinkHorizontally(tween(120)),
          ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              RoomReactionKind.entries.forEach { kind ->
                ChartPillButton(
                  text = kind.label,
                  accent = CalovanColors.TextSecondary,
                  onClick = {
                    onReact(kind, selectedDrawingId)
                    reactionsExpanded = false
                  },
                )
              }
            }
          }
        }
      }
    }

    // 11. Fling-delete undo toast pill.
    if (room.recentDeletedDrawing != null) {
      ChartPillButton(
        text = "Removed · Undo",
        onClick = onUndoRecentDelete,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
      )
    }
  }
}

@Composable
private fun ChartPillButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  accent: Color = CalovanColors.TextPrimary,
) {
  Box(
    modifier =
      modifier
        .clip(CircleShape)
        .background(CalovanColors.Surface.copy(alpha = 0.94f))
        .border(1.dp, CalovanColors.BorderDefault, CircleShape)
        .clickable(onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 5.dp),
  ) {
    Text(
      text = text,
      color = accent,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
  }
}

@Composable
private fun SyncedPositionChip(
  position: SyncedRoomPosition,
  priceDecimals: Int,
  markPrice: Double = 0.0,
  modifier: Modifier = Modifier,
) {
  val accent = if (position.isLong) CalovanColors.Positive else CalovanColors.Negative
  val sideText = if (position.isLong) "L" else "S"
  val sizeSuffix = position.sizeLabel?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
  val roeSuffix =
    (computePositionRoePercent(position, markPrice) ?: position.roePercent)
      ?.let { " · ${formatRoomSignedPercent(it)}" }
      .orEmpty()
  Row(
    modifier =
      modifier
        .height(22.dp)
        .clip(CircleShape)
        .background(CalovanColors.Surface.copy(alpha = 0.92f))
        .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
        .padding(start = 3.dp, end = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RoomAvatar(
      participant = RoomParticipant(position.participantId, position.avatarSeed),
      size = 14.dp,
      ringColor = CalovanColors.Surface,
    )
    Text(
      "$sideText ${position.leverage}× · ${formatPrice(position.entryPrice)}$sizeSuffix$roeSuffix",
      color = accent,
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

private fun Density.dashEffect(on: Dp, off: Dp): PathEffect =
  PathEffect.dashPathEffect(floatArrayOf(on.toPx(), off.toPx()))
