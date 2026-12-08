package com.calovan.app.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.rememberCalovanShimmer
import com.calovan.app.design.rememberReducedMotion
import com.valentinilk.shimmer.shimmer
import kotlin.math.roundToInt

/** Quiet pulsing status dot drawn in graphicsLayer so animation frames avoid recomposition. */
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
  val dotColor = if (connected) CalovanColors.Positive else CalovanColors.TextTertiary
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
        ringColor = CalovanColors.Canvas,
        speaking = activeSpeakerId != null && participant.id == activeSpeakerId,
      )
    }
    if (overflow > 0) {
      Box(
        modifier =
          Modifier.height(22.dp)
            .clip(CircleShape)
            .background(CalovanColors.Canvas)
            .padding(1.dp)
            .clip(CircleShape)
            .background(CalovanColors.Elevated)
            .border(1.dp, CalovanColors.BorderSubtle, CircleShape)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          "+$overflow",
          color = CalovanColors.TextSecondary,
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
  ringColor: Color = CalovanColors.Canvas,
  speaking: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val palette = remember(participant.avatarSeed) { avatarPalette(participant.avatarSeed) }
  val pattern = remember(participant.avatarSeed) { roomIdenticonBits(participant.avatarSeed) }
  val effectiveRing = if (speaking) CalovanColors.Positive else ringColor
  Box(
    modifier =
      modifier
        .size(size)
        .clip(CircleShape)
        .background(effectiveRing)
        .then(
          if (speaking) Modifier.border(1.5.dp, CalovanColors.Positive, CircleShape) else Modifier,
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
    CalovanColors.Positive,
    CalovanColors.IndicatorCyan,
    CalovanColors.Negative,
    CalovanColors.Warning,
    Color(0xFFB39DFF),
    Color(0xFF7BE8B4),
  )

private fun avatarPalette(seed: Int): AvatarPalette {
  val accent = AvatarAccents[roomAvatarAccentIndex(seed, AvatarAccents.size)]
  return AvatarPalette(
    disc = AvatarDisc,
    border = AvatarBorder,
    accent = accent,
    softAccent = accent.copy(alpha = 0.48f),
  )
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
    animateColorAsState(if (room.micMuted) CalovanColors.Elevated else CalovanColors.Positive)
  val micTint by animateColorAsState(if (room.micMuted) CalovanColors.TextPrimary else Color.Black)
  Row(
    modifier =
      modifier
        .height(42.dp)
        .clip(CircleShape)
        .background(CalovanColors.Surface.copy(alpha = 0.96f))
        .border(1.dp, CalovanColors.BorderDefault, CircleShape)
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
      color = CalovanColors.TextPrimary,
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
        if (room.micMuted) CalovanIcons.MicOff else CalovanIcons.Mic,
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
          .clip(RoundedCornerShape(CalovanRadius.Lg))
          .background(CalovanColors.Surface.copy(alpha = 0.94f))
          .border(1.dp, CalovanColors.BorderDefault, RoundedCornerShape(CalovanRadius.Lg))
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
          tint = if (selected) CalovanColors.IndicatorCyan else CalovanColors.TextSecondary,
          containerColor = if (selected) CalovanColors.Elevated else Color.Transparent,
          onClick = { onSelectTool(spec.tool) },
        )
      }
      HorizontalDivider(
        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        color = CalovanColors.BorderSubtle,
      )
      RailIconButton(
        icon = CalovanIcons.Undo,
        label = "Undo drawing",
        selected = false,
        enabled = canUndo,
        tint = if (canUndo) CalovanColors.TextPrimary else CalovanColors.TextDisabled,
        containerColor = Color.Transparent,
        onClick = onUndo,
      )
      RailIconButton(
        icon = CalovanIcons.Check,
        label = "Done drawing",
        selected = false,
        tint = CalovanColors.Canvas,
        containerColor = CalovanColors.Positive,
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
  POINTER(ChartDrawTool.POINTER, CalovanIcons.LaserPointer, "Laser pointer tool"),
  TREND(ChartDrawTool.TREND_LINE, CalovanIcons.DrawTrendLine, "Trendline tool"),
  POSITION_SETUP(
    ChartDrawTool.POSITION_SETUP,
    CalovanIcons.DrawPositionSetup,
    "Position setup tool",
  ),
  RECTANGLE(ChartDrawTool.RECTANGLE, CalovanIcons.DrawRectangle, "Rectangle tool"),
  LEVEL(ChartDrawTool.LEVEL, CalovanIcons.DrawLevel, "Level tool"),
  FIBONACCI(ChartDrawTool.FIB_RETRACEMENT, CalovanIcons.DrawFibonacci, "Fibonacci tool"),
  PRICE_RANGE(ChartDrawTool.PRICE_RANGE, CalovanIcons.DrawPriceRange, "Price range tool"),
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
            Modifier.border(1.dp, CalovanColors.IndicatorCyan.copy(alpha = 0.5f), CircleShape)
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
    animateColorAsState(if (micMuted) CalovanColors.Elevated else CalovanColors.Positive)
  val micContent by animateColorAsState(if (micMuted) CalovanColors.TextPrimary else Color.Black)
  val tradeContainer =
    when {
      working -> CalovanColors.Positive
      enabled -> CalovanColors.Positive
      else -> CalovanColors.Surface
    }
  val tradeContent =
    when {
      working -> Color.Black
      enabled -> Color.Black
      else -> CalovanColors.TextDisabled
    }

  Layout(
    modifier = modifier.fillMaxWidth(),
    content = {
      Box(
        modifier =
          Modifier.clip(CircleShape)
            .background(micContainer)
            .then(
              if (micMuted) Modifier.border(1.dp, CalovanColors.BorderDefault, CircleShape)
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
          if (micMuted) CalovanIcons.MicOff else CalovanIcons.Mic,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
          tint = micContent,
        )
      }

      Box(
        modifier =
          Modifier.then(if (working) Modifier.shimmer(rememberCalovanShimmer()) else Modifier)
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
