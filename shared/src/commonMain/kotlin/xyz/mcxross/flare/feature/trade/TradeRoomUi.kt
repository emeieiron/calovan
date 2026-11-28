package xyz.mcxross.flare.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.valentinilk.shimmer.shimmer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.time.Clock
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.rememberFlareShimmer
import xyz.mcxross.flare.design.rememberReducedMotion
import xyz.mcxross.flare.venue.model.Candle

/**
 * Calm pulsing dot in the market title row. Reads animation state purely in the graphics layer so
 * frames cost zero recomposition work.
 */
@Composable
fun RoomLiveDot(connected: Boolean, modifier: Modifier = Modifier) {
  val reducedMotion = rememberReducedMotion()
  val dotAlpha =
    if (connected && !reducedMotion) {
      val transition = rememberInfiniteTransition(label = "roomLiveDot")
      val animated by
        transition.animateFloat(
          initialValue = 0.2f,
          targetValue = 1.0f,
          animationSpec =
            infiniteRepeatable(
              animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
              repeatMode = RepeatMode.Reverse,
            ),
          label = "roomLiveDotAlpha",
        )
      animated
    } else if (connected) {
      1.0f
    } else {
      0.35f
    }
  val dotColor = if (connected) FlareColors.Positive else FlareColors.TextTertiary
  Box(
    modifier
      .size(7.dp)
      .graphicsLayer { alpha = dotAlpha }
      .drawBehind { drawCircle(dotColor) }
      .semantics {
        contentDescription = if (connected) "Live room active" else "Room reconnecting"
      },
  )
}

/**
 * Overlapping circular avatars capped at [TradeRoomState.MAX_VISIBLE_ROOM_AVATARS], followed by a
 * compact `+N` counter when more members are present.
 */
@Composable
fun RoomAvatarStack(
  participants: List<RoomParticipant>,
  activeSpeakerId: String? = null,
  modifier: Modifier = Modifier,
) {
  if (participants.isEmpty()) return
  val visible = participants.take(TradeRoomState.MAX_VISIBLE_ROOM_AVATARS)
  val overflow = (participants.size - visible.size).coerceAtLeast(0)
  val label =
    if (overflow > 0) "${participants.size} people in room ($overflow more)"
    else "${participants.size} ${if (participants.size == 1) "person" else "people"} in room"
  Row(
    modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
    horizontalArrangement = Arrangement.spacedBy((-6).dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    visible.forEach { participant ->
      RoomAvatar(
        participant = participant,
        size = 22.dp,
        ringColor = FlareColors.Canvas,
        speaking = activeSpeakerId != null && participant.id == activeSpeakerId,
      )
    }
    if (overflow > 0) {
      Box(
        modifier =
          Modifier.height(22.dp)
            .clip(CircleShape)
            .background(FlareColors.Canvas)
            .padding(1.dp)
            .clip(CircleShape)
            .background(FlareColors.Elevated)
            .border(1.dp, FlareColors.BorderSubtle, CircleShape)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          "+$overflow",
          color = FlareColors.TextSecondary,
          style = MaterialTheme.typography.labelSmall,
          fontSize = 10.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
        )
      }
    }
  }
}

@Composable
internal fun RoomAvatar(
  participant: RoomParticipant,
  size: Dp,
  ringColor: Color = FlareColors.Canvas,
  speaking: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val palette = remember(participant.avatarSeed) { avatarPalette(participant.avatarSeed) }
  val pattern = remember(participant.avatarSeed) { identiconBits(participant.avatarSeed) }
  val effectiveRing = if (speaking) FlareColors.Positive else ringColor
  Box(
    modifier =
      modifier
        .size(size)
        .clip(CircleShape)
        .background(effectiveRing)
        .then(
          if (speaking) Modifier.border(1.5.dp, FlareColors.Positive, CircleShape) else Modifier,
        )
        .padding(1.5.dp)
        .clip(CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    Canvas(Modifier.fillMaxSize()) {
      val w = this.size.width
      drawCircle(color = palette.disc)
      drawCircle(
        color = palette.border,
        style = Stroke(width = 0.75.dp.toPx()),
      )
      // 5x5 vertically symmetric geometric identicon inspired by GitHub avatars.
      val inset = w * 0.22f
      val gridSpan = w - inset * 2f
      val gap = gridSpan * 0.06f
      val cell = (gridSpan - gap * 4f) / 5f
      val radius = CornerRadius(cell * 0.35f, cell * 0.35f)
      for (row in 0 until 5) {
        for (col in 0 until 5) {
          val mirroredCol = if (col < 3) col else 4 - col
          val bitIndex = row * 3 + mirroredCol
          if (((pattern ushr bitIndex) and 1) == 1) {
            val cellColor =
              if ((row == 2 && mirroredCol == 2) || (bitIndex % 4 == 0)) palette.softAccent
              else palette.accent
            drawRoundRect(
              color = cellColor,
              topLeft = Offset(inset + col * (cell + gap), inset + row * (cell + gap)),
              size = Size(cell, cell),
              cornerRadius = radius,
            )
          }
        }
      }
    }
    if (!participant.avatarUrl.isNullOrBlank()) {
      AsyncImage(
        model = participant.avatarUrl,
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

private data class AvatarPalette(
  val disc: Color,
  val border: Color,
  val accent: Color,
  val softAccent: Color,
)

private val AvatarDisc = Color(0xFF151715)
private val AvatarBorder = Color(0xFF2C2E2C)

private val AvatarAccents =
  listOf(
    FlareColors.Positive,
    FlareColors.IndicatorCyan,
    FlareColors.Negative,
    FlareColors.Warning,
    Color(0xFFB39DFF),
    Color(0xFF7BE8B4),
  )

private fun avatarPalette(seed: Int): AvatarPalette {
  val accent = AvatarAccents[(seed and 0x7FFF_FFFF) % AvatarAccents.size]
  return AvatarPalette(
    disc = AvatarDisc,
    border = AvatarBorder,
    accent = accent,
    softAccent = accent.copy(alpha = 0.48f),
  )
}

/** Deterministic 15-bit half-grid mask ensuring a balanced, non-empty symmetric identicon. */
private fun identiconBits(seed: Int): Int {
  var h = seed * -0x61c88647
  h = h xor (h ushr 16)
  h *= -0x7a143595
  h = h xor (h ushr 13)
  var mask = h and 0x7FFF
  if (mask.countOneBits() < 6) {
    mask = mask or 0x2AD5
  }
  return mask
}

/** Persistent compact pill shown when the trader navigates away from the room's market. */
@Composable
fun FloatingActiveRoomPill(
  room: TradeRoomState,
  onToggleMic: () -> Unit,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val micBg by
    animateColorAsState(if (room.micMuted) FlareColors.Elevated else FlareColors.Positive)
  val micTint by animateColorAsState(if (room.micMuted) FlareColors.TextPrimary else Color.Black)
  Row(
    modifier =
      modifier
        .height(42.dp)
        .clip(CircleShape)
        .background(FlareColors.Surface.copy(alpha = 0.96f))
        .border(1.dp, FlareColors.BorderDefault, CircleShape)
        .clickable(onClick = onClick)
        .padding(start = 12.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    RoomLiveDot(connected = room.connected)
    val label = room.marketSymbol ?: room.marketId ?: "Room"
    val count = room.participants.size.coerceAtLeast(1)
    Text(
      "$label · Live ($count)",
      color = FlareColors.TextPrimary,
      style = MaterialTheme.typography.labelMedium,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
    )
    Box(
      modifier =
        Modifier.size(30.dp)
          .clip(CircleShape)
          .background(micBg)
          .clearAndSetSemantics {
            contentDescription = if (room.micMuted) "Unmute microphone" else "Mute microphone"
            role = Role.Button
          }
          .clickable(onClick = onToggleMic),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        if (room.micMuted) FlareIcons.MicOff else FlareIcons.Mic,
        contentDescription = null,
        modifier = Modifier.size(15.dp),
        tint = micTint,
      )
    }
  }
}

/** Vertical floating tool rail shown on the left edge of the chart after a hold-down gesture. */
@Composable
fun RoomDrawingToolRail(
  visible: Boolean,
  activeTool: ChartDrawTool,
  canUndo: Boolean,
  onSelectTool: (ChartDrawTool) -> Unit,
  onUndo: () -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedVisibility(
    visible = visible,
    modifier = modifier,
    enter = fadeIn(tween(150)) + slideInHorizontally(tween(180)) { -it },
    exit = fadeOut(tween(130)) + slideOutHorizontally(tween(150)) { -it },
  ) {
    Column(
      modifier =
        Modifier.width(36.dp)
          .clip(RoundedCornerShape(18.dp))
          .background(FlareColors.Surface.copy(alpha = 0.94f))
          .border(1.dp, FlareColors.BorderDefault, RoundedCornerShape(18.dp))
          .verticalScroll(rememberScrollState())
          .padding(vertical = 5.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      DrawingToolSpec.entries.forEach { spec ->
        val selected = spec.tool == activeTool
        RailIconButton(
          icon = spec.icon,
          label = spec.contentDescription,
          selected = selected,
          tint = if (selected) FlareColors.IndicatorCyan else FlareColors.TextSecondary,
          containerColor = if (selected) FlareColors.Elevated else Color.Transparent,
          onClick = { onSelectTool(spec.tool) },
        )
      }
      HorizontalDivider(
        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        color = FlareColors.BorderSubtle,
      )
      RailIconButton(
        icon = FlareIcons.Undo,
        label = "Undo drawing",
        selected = false,
        enabled = canUndo,
        tint = if (canUndo) FlareColors.TextPrimary else FlareColors.TextDisabled,
        containerColor = Color.Transparent,
        onClick = onUndo,
      )
      RailIconButton(
        icon = FlareIcons.Check,
        label = "Done drawing",
        selected = false,
        tint = FlareColors.Canvas,
        containerColor = FlareColors.Positive,
        onClick = onDone,
      )
    }
  }
}

private enum class DrawingToolSpec(
  val tool: ChartDrawTool,
  val icon: ImageVector,
  val contentDescription: String,
) {
  POINTER(ChartDrawTool.POINTER, FlareIcons.LaserPointer, "Laser pointer tool"),
  TREND(ChartDrawTool.TREND_LINE, FlareIcons.DrawTrendLine, "Trendline tool"),
  POSITION_SETUP(
    ChartDrawTool.POSITION_SETUP,
    FlareIcons.DrawPositionSetup,
    "Position setup tool",
  ),
  RECTANGLE(ChartDrawTool.RECTANGLE, FlareIcons.DrawRectangle, "Rectangle tool"),
  LEVEL(ChartDrawTool.LEVEL, FlareIcons.DrawLevel, "Level tool"),
  FIBONACCI(ChartDrawTool.FIB_RETRACEMENT, FlareIcons.DrawFibonacci, "Fibonacci tool"),
  PRICE_RANGE(ChartDrawTool.PRICE_RANGE, FlareIcons.DrawPriceRange, "Price range tool"),
}

@Composable
private fun RailIconButton(
  icon: ImageVector,
  label: String,
  selected: Boolean,
  tint: Color,
  containerColor: Color,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.size(26.dp)
        .clip(CircleShape)
        .background(containerColor)
        .then(
          if (selected)
            Modifier.border(1.dp, FlareColors.IndicatorCyan.copy(alpha = 0.5f), CircleShape)
          else Modifier,
        )
        .clearAndSetSemantics {
          contentDescription = label
          role = Role.Button
        }
        .clickable(enabled = enabled, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp), tint = tint)
  }
}

/**
 * Non-interactive visual layer over [FlarePriceChart] rendering synced open positions and synced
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
  val dash = remember(density) { with(density) { floatArrayOf(5.dp.toPx(), 4.dp.toPx()) } }
  val fibDash = remember(density) { with(density) { floatArrayOf(4.dp.toPx(), 4.dp.toPx()) } }
  val positionDash = remember(density) { with(density) { floatArrayOf(3.dp.toPx(), 4.dp.toPx()) } }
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
                        FlareColors.Positive.copy(alpha = 0.22f),
                        FlareColors.Positive.copy(alpha = 0.05f),
                      )
                    else
                      listOf(
                        FlareColors.Positive.copy(alpha = 0.05f),
                        FlareColors.Positive.copy(alpha = 0.22f),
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
                        FlareColors.Negative.copy(alpha = 0.05f),
                        FlareColors.Negative.copy(alpha = 0.22f),
                      )
                    else
                      listOf(
                        FlareColors.Negative.copy(alpha = 0.22f),
                        FlareColors.Negative.copy(alpha = 0.05f),
                      ),
                  startY = riskTop,
                  endY = max(riskBottom, riskTop + 1f),
                ),
              topLeft = Offset(leftX, riskTop),
              size = Size(rightX - leftX, (riskBottom - riskTop).coerceAtLeast(1f)),
            )

            drawLine(
              color = FlareColors.Positive,
              start = Offset(leftX, yTarget),
              end = Offset(rightX, yTarget),
              strokeWidth = thinStrokePx,
              pathEffect = PathEffect.dashPathEffect(dash),
            )
            drawLine(
              color = FlareColors.Negative,
              start = Offset(leftX, yStop),
              end = Offset(rightX, yStop),
              strokeWidth = thinStrokePx,
              pathEffect = PathEffect.dashPathEffect(dash),
            )
            drawLine(
              color = if (drawing.isLong) FlareColors.Positive else FlareColors.Negative,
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
                FlareColors.Positive,
              )
              drawDragHandle(
                Offset(midX, yStop),
                handleRadiusPx,
                handleStrokePx,
                FlareColors.Negative,
              )
              drawDragHandle(Offset(leftX, yEntry), handleRadiusPx, handleStrokePx)
              drawDragHandle(Offset(rightX, yEntry), handleRadiusPx, handleStrokePx)
            }
          }
          is SyncedChartDrawing.HorizontalLevel -> {
            val y = metrics.priceToY(drawing.price)
            if (y >= metrics.top - 4f && y <= metrics.bottom + 4f) {
              drawLine(
                color = FlareColors.IndicatorCyan.copy(alpha = 0.9f),
                start = Offset(metrics.left, y),
                end = Offset(metrics.right, y),
                strokeWidth = lineStrokePx,
                pathEffect = PathEffect.dashPathEffect(dash),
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
              color = FlareColors.IndicatorCyan,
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
              color = FlareColors.IndicatorCyan.copy(alpha = 0.12f),
              topLeft = topLeft,
              size = boxSize,
            )
            drawRect(
              color = FlareColors.IndicatorCyan.copy(alpha = 0.8f),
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
              color = FlareColors.Warning.copy(alpha = 0.09f),
              topLeft = Offset(leftX, min(yHalf, yGolden)),
              size = Size(rightX - leftX, abs(yGolden - yHalf).coerceAtLeast(1f)),
            )
            FIB_RATIOS.forEach { ratio ->
              val y = sy + (ey - sy) * ratio
              val color =
                when (ratio) {
                  0.618f,
                  0.5f -> FlareColors.Warning.copy(alpha = 0.85f)
                  0f,
                  1f -> FlareColors.TextSecondary.copy(alpha = 0.8f)
                  else -> FlareColors.IndicatorCyan.copy(alpha = 0.65f)
                }
              drawLine(
                color = color,
                start = Offset(leftX, y),
                end = Offset(rightX, y),
                strokeWidth = thinStrokePx,
                pathEffect =
                  if (ratio == 0f || ratio == 1f) null else PathEffect.dashPathEffect(fibDash),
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
            val tint = if (rising) FlareColors.Positive else FlareColors.Negative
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

      // 2. Synced open position entry lines.
      room.positions.forEach { pos ->
        val rawY = metrics.priceToY(pos.entryPrice)
        if (rawY >= metrics.top - 2f && rawY <= metrics.bottom + 2f) {
          val lineColor =
            (if (pos.isLong) FlareColors.Positive else FlareColors.Negative).copy(alpha = 0.55f)
          drawLine(
            color = lineColor,
            start = Offset(metrics.left, rawY),
            end = Offset(metrics.right, rawY),
            strokeWidth = thinStrokePx,
            pathEffect = PathEffect.dashPathEffect(positionDash),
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
          val tint = if (callout.isLong) FlareColors.Positive else FlareColors.Negative
          drawCircle(
            color = tint.copy(alpha = 0.24f),
            radius = markerRadius * 1.9f,
            center = Offset(cx, cy),
          )
          val diamond =
            Path().apply {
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
            color = FlareColors.IndicatorCyan.copy(alpha = 0.22f),
            radius = 14.dp.toPx(),
            center = center,
          )
          drawCircle(
            color = FlareColors.IndicatorCyan.copy(alpha = 0.65f),
            radius = 7.dp.toPx(),
            center = center,
            style = Stroke(width = thinStrokePx),
          )
          drawCircle(color = FlareColors.IndicatorCyan, radius = 3.5.dp.toPx(), center = center)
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
              .background(FlareColors.Surface.copy(alpha = 0.92f))
              .border(1.dp, FlareColors.IndicatorCyan.copy(alpha = 0.5f), CircleShape)
              .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            label,
            color = FlareColors.IndicatorCyan,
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
          "Target ${formatPrice(setup.targetPrice)} (${formatSignedPercent(setup.targetPercent)})",
          modifier = Modifier.offset { IntOffset(labelX.roundToInt(), targetLabelY.roundToInt()) },
          color = FlareColors.Positive,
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
          color = if (setup.isLong) FlareColors.Positive else FlareColors.Negative,
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
        )
      }
      if (yStop in visibleYRange) {
        Text(
          "Stop ${formatPrice(setup.stopPrice)} (${formatSignedPercent(setup.stopPercent)})",
          modifier = Modifier.offset { IntOffset(labelX.roundToInt(), stopLabelY.roundToInt()) },
          color = FlareColors.Negative,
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
      val tint = if (delta >= 0.0) FlareColors.Positive else FlareColors.Negative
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
            .clip(RoundedCornerShape(8.dp))
            .background(FlareColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, tint.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
      ) {
        Text(
          formatSignedPercent(pct),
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
              .clip(RoundedCornerShape(8.dp))
              .background(FlareColors.Surface.copy(alpha = 0.94f))
              .border(1.dp, FlareColors.IndicatorCyan.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
              .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
          Text(
            formatPrice(level.price),
            color = FlareColors.IndicatorCyan,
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
      val anchor = drawingBadgeAnchor(drawing, metrics) ?: return@forEach
      if (anchor.x in metrics.left..metrics.right && anchor.y in metrics.top..metrics.bottom) {
        RoomAvatar(
          participant = peer,
          size = 16.dp,
          ringColor = FlareColors.IndicatorCyan,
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
        accent = FlareColors.IndicatorCyan,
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
        accent = FlareColors.IndicatorCyan,
        onClick = {},
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .padding(
              bottom = if (offscreenSummary.rightCount > 0) 42.dp else 10.dp,
              end = 12.dp,
            ),
      )
    }
    if (offscreenSummary.leftCount > 0 && offscreenSummary.nearestLeftTimeMs != null) {
      ChartPillButton(
        text = "← ${offscreenSummary.leftCount}",
        onClick = { onJumpToTime(offscreenSummary.nearestLeftTimeMs) },
        modifier =
          Modifier.align(Alignment.BottomStart)
            .padding(start = if (room.editingDrawings) 56.dp else 10.dp, bottom = 10.dp),
      )
    }
    if (offscreenSummary.rightCount > 0 && offscreenSummary.nearestRightTimeMs != null) {
      ChartPillButton(
        text = "${offscreenSummary.rightCount} →",
        onClick = { onJumpToTime(offscreenSummary.nearestRightTimeMs) },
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
              if (following) FlareColors.Surface.copy(alpha = 0.88f) else FlareColors.Positive,
            )
            .border(
              1.dp,
              if (following) FlareColors.BorderDefault else FlareColors.Positive,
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
          ringColor = if (following) FlareColors.Surface else FlareColors.Positive,
        )
        Text(
          if (following) "Following" else "Follow",
          color = if (following) FlareColors.TextSecondary else Color.Black,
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
          accent = FlareColors.IndicatorOrange,
          onClick = { onCreateAlertAtPrice(selectedSetup.entryPrice) },
        )
        ChartPillButton(
          text = "Share",
          accent = FlareColors.TextPrimary,
          onClick = { onSharePositionSetup(selectedSetup) },
        )
        ChartPillButton(
          text = "Use setup",
          accent = if (selectedSetup.isLong) FlareColors.Positive else FlareColors.Negative,
          onClick = { onUsePositionSetup(selectedSetup) },
        )
      }
    } else if (selectedLevel != null) {
      ChartPillButton(
        text = "Alert ${formatPrice(selectedLevel.price)}",
        accent = FlareColors.IndicatorOrange,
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
        val actor =
          alertHit.displayName?.takeIf { it.isNotBlank() }
            ?: room.participants.firstOrNull { it.id == alertHit.participantId }?.displayName
            ?: "Member"
        val dirWord =
          if (alertHit.direction.equals("below", ignoreCase = true)) "below" else "above"
        Box(
          Modifier.clip(CircleShape)
            .background(FlareColors.Surface.copy(alpha = 0.94f))
            .border(1.dp, FlareColors.IndicatorOrange.copy(alpha = 0.55f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            "$actor · ${alertHit.symbol} crossed $dirWord ${formatPrice(alertHit.targetPrice)}",
            color = FlareColors.IndicatorOrange,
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
        val accent = if (callout.isLong) FlareColors.Positive else FlareColors.Negative
        val actor =
          callout.displayName?.takeIf { it.isNotBlank() }
            ?: room.participants.firstOrNull { it.id == callout.participantId }?.displayName
            ?: "Member"
        val verb =
          when (callout.action) {
            "close" -> "closed"
            else -> if (callout.isLong) "entered long" else "entered short"
          }
        val lev = callout.leverage?.let { " ${it}×" }.orEmpty()
        Box(
          Modifier.clip(CircleShape)
            .background(FlareColors.Surface.copy(alpha = 0.94f))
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
          val actor =
            reaction.displayName?.takeIf { it.isNotBlank() }
              ?: room.participants.firstOrNull { it.id == reaction.participantId }?.displayName
              ?: "Member"
          Box(
            Modifier.clip(CircleShape)
              .background(FlareColors.Surface.copy(alpha = 0.9f))
              .border(1.dp, FlareColors.IndicatorCyan.copy(alpha = 0.45f), CircleShape)
              .padding(horizontal = 8.dp, vertical = 2.dp),
          ) {
            Text(
              "$actor · ${reaction.kind.label}",
              color = FlareColors.TextPrimary,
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
                .background(FlareColors.Surface.copy(alpha = 0.92f))
                .border(
                  1.dp,
                  if (reactionsExpanded) FlareColors.IndicatorCyan.copy(alpha = 0.5f)
                  else FlareColors.BorderDefault,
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
              imageVector = if (reactionsExpanded) FlareIcons.Close else FlareIcons.Reaction,
              contentDescription = null,
              modifier = Modifier.size(14.dp),
              tint =
                if (reactionsExpanded) FlareColors.IndicatorCyan else FlareColors.TextSecondary,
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
                  accent = FlareColors.TextSecondary,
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
  accent: Color = FlareColors.TextPrimary,
) {
  Box(
    modifier =
      modifier
        .clip(CircleShape)
        .background(FlareColors.Surface.copy(alpha = 0.94f))
        .border(1.dp, FlareColors.BorderDefault, CircleShape)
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

internal data class OffscreenDrawingSummary(
  val leftCount: Int,
  val rightCount: Int,
  val nearestLeftTimeMs: Long?,
  val nearestRightTimeMs: Long?,
)

internal data class OffscreenVerticalSummary(
  val abovePrice: Double? = null,
  val belowPrice: Double? = null,
)

internal fun computeOffscreenVerticalPrices(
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

internal fun computeOffscreenDrawings(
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

private fun drawingBadgeAnchor(
  drawing: SyncedChartDrawing,
  metrics: ChartPlotMetrics,
): Offset? =
  when (drawing) {
    is SyncedChartDrawing.HorizontalLevel ->
      Offset(metrics.right - 64f, metrics.priceToY(drawing.price))
    is SyncedChartDrawing.PositionSetup ->
      Offset(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.entryPrice, max(drawing.targetPrice, drawing.stopPrice))),
      )
    is SyncedChartDrawing.TrendLine ->
      Offset(metrics.timeToX(drawing.endTimeMs), metrics.priceToY(drawing.endPrice))
    is SyncedChartDrawing.Rectangle ->
      Offset(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
    is SyncedChartDrawing.FibRetracement ->
      Offset(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
    is SyncedChartDrawing.PriceRange ->
      Offset(
        max(metrics.timeToX(drawing.startTimeMs), metrics.timeToX(drawing.endTimeMs)),
        metrics.priceToY(max(drawing.startPrice, drawing.endPrice)),
      )
  }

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
          pointer = down.position,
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
        val samples = mutableListOf(PointerSample(down.uptimeMillis, down.position))
        var upTimeMs = down.uptimeMillis
        var lifted = false
        var deleted = false
        var lastDragSnapPrice: Double? = null
        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          event.changes.forEach { it.consume() }
          val primary = event.changes.firstOrNull { it.id == down.id } ?: break
          if (!primary.pressed) {
            if (primary.position != samples.last().position) {
              samples.add(PointerSample(primary.uptimeMillis, primary.position))
            }
            upTimeMs = primary.uptimeMillis
            lifted = true
            break
          }
          if (primary.position != samples.last().position) {
            samples.add(PointerSample(primary.uptimeMillis, primary.position))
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
          val travelDistancePx = (samples.last().position - down.position).getDistance()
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
                  start = Offset(down.position.x, m.priceToY(levelSnap.price)),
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
              start = down.position,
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

private fun formatSignedPercent(value: Double): String {
  val sign = if (value >= 0.0) "+" else "−"
  return "$sign${formatQuantity(abs(value), 2)}%"
}

private val FIB_RATIOS = listOf(0f, 0.236f, 0.382f, 0.5f, 0.618f, 0.786f, 1f)
private const val HOLD_TO_DRAW_MS = 450L
private val FLING_DELETE_MIN_VELOCITY_DP = 900.dp
private val FLING_DELETE_MIN_DISTANCE_DP = 48.dp

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDragHandle(
  center: Offset,
  radius: Float,
  strokeWidth: Float,
  color: Color = FlareColors.IndicatorCyan,
) {
  drawCircle(
    color = color.copy(alpha = 0.22f),
    radius = radius * 2.1f,
    center = center,
  )
  drawCircle(color = color, radius = radius, center = center)
  drawCircle(
    color = FlareColors.Canvas,
    radius = radius,
    center = center,
    style = Stroke(width = strokeWidth),
  )
}

@Composable
private fun SyncedPositionChip(
  position: SyncedRoomPosition,
  priceDecimals: Int,
  markPrice: Double = 0.0,
  modifier: Modifier = Modifier,
) {
  val accent = if (position.isLong) FlareColors.Positive else FlareColors.Negative
  val sideText = if (position.isLong) "L" else "S"
  val sizeSuffix = position.sizeLabel?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
  val roeSuffix =
    (computePositionRoePercent(position, markPrice) ?: position.roePercent)
      ?.let { " · ${formatSignedPercent(it)}" }
      .orEmpty()
  Row(
    modifier =
      modifier
        .height(22.dp)
        .clip(CircleShape)
        .background(FlareColors.Surface.copy(alpha = 0.92f))
        .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
        .padding(start = 3.dp, end = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RoomAvatar(
      participant = RoomParticipant(position.participantId, position.avatarSeed),
      size = 14.dp,
      ringColor = FlareColors.Surface,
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

internal sealed class DragTarget(open val drawing: SyncedChartDrawing) {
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

internal fun isRectVisibleInPlot(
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

internal data class PointerSample(val timeMs: Long, val position: Offset)

internal fun computeReleaseSpeedPxPerSec(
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
  return ((last.position - anchor.position).getDistance() / dtMs.toFloat()) * 1000f
}

internal fun shouldDeleteByFling(
  canFlingDelete: Boolean,
  speedPxPerSec: Float,
  travelDistancePx: Float,
  minVelocityPxPerSec: Float,
  minDistancePx: Float,
): Boolean =
  canFlingDelete && speedPxPerSec >= minVelocityPxPerSec && travelDistancePx >= minDistancePx

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
  val dx = b.x - a.x
  val dy = b.y - a.y
  val lenSq = dx * dx + dy * dy
  if (lenSq <= 1e-6f) return hypot(p.x - a.x, p.y - a.y)
  val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
  return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
}

internal fun findDrawingTarget(
  drawings: List<SyncedChartDrawing>,
  metrics: ChartPlotMetrics,
  pointer: Offset,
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
      val a = Offset(metrics.timeToX(drawing.startTimeMs), metrics.priceToY(drawing.startPrice))
      val b = Offset(metrics.timeToX(drawing.endTimeMs), metrics.priceToY(drawing.endPrice))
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

internal fun createDraftTarget(
  tool: ChartDrawTool,
  metrics: ChartPlotMetrics,
  start: Offset,
  authorId: String,
): DragTarget {
  val now = Clock.System.now().toEpochMilliseconds()
  val tag = "${authorId.hashCode().toUInt().toString(16)}-$now"
  val startTimeMs = metrics.xToTimeMs(start.x.coerceIn(metrics.left, metrics.right))
  val price = metrics.yToPrice(start.y.coerceIn(metrics.top, metrics.bottom)).coerceAtLeast(1e-6)
  val visibleCandles =
    if (metrics.xSpacing > 0f) (metrics.width / metrics.xSpacing).toDouble() else 60.0
  val defaultSpanMs =
    (visibleCandles * 0.28 * metrics.intervalMs.coerceAtLeast(1_000L))
      .roundToLong()
      .coerceAtLeast(metrics.intervalMs.coerceAtLeast(1_000L) * 3L)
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

internal fun applyDragTarget(
  currentDrawings: List<SyncedChartDrawing>,
  target: DragTarget,
  timeMs: Long,
  price: Double,
  intervalMs: Long = 60_000L,
): SyncedChartDrawing? {
  val now = Clock.System.now().toEpochMilliseconds()
  val safeTimeMs = timeMs.coerceAtLeast(0L)
  val safePrice = price.coerceAtLeast(1e-6)
  val latest = currentDrawings.firstOrNull { it.id == target.drawing.id } ?: target.drawing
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
        clampTimeDelta(
          safeTimeMs - target.anchorTimeMs,
          min(target.origin.startTimeMs, target.origin.endTimeMs),
        )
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
        clampTimeDelta(
          safeTimeMs - target.anchorTimeMs,
          min(target.origin.startTimeMs, target.origin.endTimeMs),
        )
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
        clampTimeDelta(
          safeTimeMs - target.anchorTimeMs,
          min(target.origin.startTimeMs, target.origin.endTimeMs),
        )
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
        clampTimeDelta(
          safeTimeMs - target.anchorTimeMs,
          min(target.origin.startTimeMs, target.origin.endTimeMs),
        )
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
        clampTimeDelta(
          safeTimeMs - target.anchorTimeMs,
          min(target.origin.startTimeMs, target.origin.endTimeMs),
        )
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
internal data class CutoutPillGeometry(
  val heightPx: Float,
  val radiusPx: Float,
  val cutoutRadiusPx: Float,
  val filletRadiusPx: Float,
  val filletCenterX: Float,
  val alphaDeg: Float,
  val rightOriginX: Float,
  val notchDepthPx: Float,
)

internal fun computeCutoutPillGeometry(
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

private class CutoutPillShape(private val geometry: CutoutPillGeometry) : Shape {
  override fun createOutline(
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
  ): Outline {
    val w = size.width
    val h = size.height
    val r = h / 2f
    val f = geometry.filletRadiusPx.coerceAtMost(r - 0.5f)
    val fxLocal = (geometry.filletCenterX - geometry.rightOriginX).coerceAtLeast(f)
    val cxLocal = geometry.radiusPx - geometry.rightOriginX
    val rCut = geometry.cutoutRadiusPx
    val alpha = geometry.alphaDeg
    val path =
      Path().apply {
        moveTo(fxLocal, 0f)
        arcTo(
          rect = Rect(left = fxLocal - f, top = 0f, right = fxLocal + f, bottom = 2f * f),
          startAngleDegrees = 270f,
          sweepAngleDegrees = -(90f + alpha),
          forceMoveTo = false,
        )
        arcTo(
          rect =
            Rect(left = cxLocal - rCut, top = r - rCut, right = cxLocal + rCut, bottom = r + rCut),
          startAngleDegrees = -alpha,
          sweepAngleDegrees = 2f * alpha,
          forceMoveTo = false,
        )
        arcTo(
          rect = Rect(left = fxLocal - f, top = h - 2f * f, right = fxLocal + f, bottom = h),
          startAngleDegrees = 180f + alpha,
          sweepAngleDegrees = -(90f + alpha),
          forceMoveTo = false,
        )
        lineTo((w - r).coerceAtLeast(fxLocal), h)
        arcTo(
          rect = Rect(left = (w - 2f * r).coerceAtLeast(0f), top = 0f, right = w, bottom = h),
          startAngleDegrees = 90f,
          sweepAngleDegrees = -180f,
          forceMoveTo = false,
        )
        close()
      }
    return Outline.Generic(path)
  }
}

/**
 * Compound room action control with a circular microphone toggle on the left and a matching primary
 * CTA button on the right whose left edge wraps smoothly around the circle.
 */
@Composable
fun RoomTradeCompoundButton(
  text: String,
  micMuted: Boolean,
  onToggleMic: () -> Unit,
  onTradeClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  working: Boolean = false,
) {
  val density = LocalDensity.current
  val buttonHeight = 52.dp
  val heightPx = with(density) { buttonHeight.toPx() }
  val gapPx = with(density) { 5.dp.toPx() }
  val filletPx = with(density) { 4.dp.toPx() }
  val geometry =
    remember(heightPx, gapPx, filletPx) { computeCutoutPillGeometry(heightPx, gapPx, filletPx) }
  val cutoutShape = remember(geometry) { CutoutPillShape(geometry) }
  val notchDepthDp = with(density) { geometry.notchDepthPx.toDp() }

  val micContainer by
    animateColorAsState(if (micMuted) FlareColors.Elevated else FlareColors.Positive)
  val micContent by animateColorAsState(if (micMuted) FlareColors.TextPrimary else Color.Black)
  val tradeContainer =
    when {
      working -> FlareColors.Positive
      enabled -> FlareColors.Positive
      else -> FlareColors.Surface
    }
  val tradeContent =
    when {
      working -> Color.Black
      enabled -> Color.Black
      else -> FlareColors.TextDisabled
    }

  Layout(
    modifier = modifier.fillMaxWidth(),
    content = {
      Box(
        modifier =
          Modifier.clip(CircleShape)
            .background(micContainer)
            .then(
              if (micMuted) Modifier.border(1.dp, FlareColors.BorderDefault, CircleShape)
              else Modifier,
            )
            .clearAndSetSemantics {
              contentDescription = if (micMuted) "Unmute microphone" else "Mute microphone"
              role = Role.Button
            }
            .clickable(onClick = onToggleMic),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          if (micMuted) FlareIcons.MicOff else FlareIcons.Mic,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
          tint = micContent,
        )
      }

      Box(
        modifier =
          Modifier.then(if (working) Modifier.shimmer(rememberFlareShimmer()) else Modifier)
            .clip(cutoutShape)
            .background(tradeContainer)
            .clearAndSetSemantics {
              contentDescription = text
              role = Role.Button
            }
            .clickable(enabled = enabled && !working, onClick = onTradeClick)
            .padding(start = notchDepthDp + 8.dp, end = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = text,
          color = tradeContent,
          style = MaterialTheme.typography.labelLarge,
          maxLines = 1,
        )
      }
    },
  ) { measurables, constraints ->
    val heightInt = heightPx.roundToInt()
    val totalWidth = constraints.maxWidth
    val originPx = geometry.rightOriginX.roundToInt().coerceIn(0, totalWidth)
    val rightWidth = (totalWidth - originPx).coerceAtLeast(0)

    val micPlaceable = measurables[0].measure(Constraints.fixed(heightInt, heightInt))
    val tradePlaceable = measurables[1].measure(Constraints.fixed(rightWidth, heightInt))

    layout(totalWidth, heightInt) {
      micPlaceable.placeRelative(0, 0)
      tradePlaceable.placeRelative(originPx, 0)
    }
  }
}
