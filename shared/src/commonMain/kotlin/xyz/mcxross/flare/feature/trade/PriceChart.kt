package xyz.mcxross.flare.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.AutoScrollCondition
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.Scroll
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CandlestickCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerDrawingModelInterpolator
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.columnModel
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.CandlestickCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayerPadding
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.absolute
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberCandlestickCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import com.patrykandpatrick.vico.compose.common.data.MutableExtraStore
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSheet
import xyz.mcxross.flare.design.fullBleed
import xyz.mcxross.flare.domain.MacdPoint
import xyz.mcxross.flare.domain.TradingIndicators
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

/**
 * Exact pixel-to-domain geometry for the active Vico plot area so shared drawings and positions
 * align with candlesticks as users pan or zoom.
 */
@Immutable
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

/** The stretch of history the price chart shows, in candle slots, so other panels can follow it. */
@Stable
class ChartWindow {
  var slots: LongRange? by mutableStateOf(null)
    internal set

  var plotMetrics: ChartPlotMetrics? by mutableStateOf(null)
    internal set
}

/**
 * Opens on the latest candles. Dragging right reveals older ones, dragging left returns to the
 * latest, and pinching changes how many fit. While the latest candle is in view, the chart follows
 * it as new candles arrive. The line takes its colour from [rising], the market's day, so panning
 * never recolours it.
 */
@Composable
fun FlarePriceChart(
  candles: List<Candle>,
  style: ChartStyle,
  rising: Boolean,
  window: ChartWindow,
  modifier: Modifier = Modifier,
  syncedViewport: RoomViewportSyncTarget? = null,
  onViewportChanged:
    ((rightTimeMs: Long, visibleCandles: Double, isUserGesture: Boolean) -> Unit)? =
    null,
  onReachHistoryStart: () -> Unit = {},
) {
  if (candles.isEmpty()) {
    ChartPlaceholder("Price history unavailable", modifier)
    return
  }

  // Slots stay put as history is added at either end, so the view holds still while it loads.
  val slots = remember(candles) { candleSlots(candles) }
  val baseModel =
    remember(candles, style, slots) {
      CartesianChartModel(
        when (style) {
          ChartStyle.LINE ->
            LineCartesianLayerModel.build { series(x = slots, y = candles.map(Candle::close)) }
          ChartStyle.CANDLESTICK ->
            CandlestickCartesianLayerModel.build(
              x = slots,
              opening = candles.map(Candle::open),
              closing = candles.map(Candle::close),
              low = candles.map(Candle::low),
              high = candles.map(Candle::high),
            )
        },
      )
    }
  val visibleIndices =
    remember(slots, window.slots) { visibleCandleIndices(slots, window.slots, INITIAL_CANDLES) }
  LaunchedEffect(visibleIndices.first, slots.first()) {
    if (visibleIndices.first < HISTORY_PREFETCH_CANDLES) onReachHistoryStart()
  }
  val bounds =
    remember(candles, style, visibleIndices) {
      visiblePriceBounds(candles, visibleIndices, includeWicks = style == ChartStyle.CANDLESTICK)
    }
  val glowAccent by
    animateColorAsState(
      targetValue = if (rising) FlareColors.Positive else FlareColors.Negative,
      animationSpec = tween(durationMillis = 450),
      label = "chartAmbientGlow",
    )
  val latestClose = candles.last().close
  val priceSpan = (bounds.endInclusive - bounds.start).takeIf { it > 0.0 } ?: 1.0
  val rawYFraction = (1.0 - (latestClose - bounds.start) / priceSpan).toFloat().coerceIn(0f, 1f)
  val liveYFraction by
    animateFloatAsState(
      targetValue = rawYFraction.coerceIn(0.32f, 0.68f),
      animationSpec = tween(durationMillis = 350),
      label = "chartGlowAnchorY",
    )
  // A short history keeps its candles at their usual width, sitting at the latest end, rather than
  // stretching to fill the chart.
  val minX = minOf(slots.first(), slots.last() - (INITIAL_CANDLES - 1)).toDouble()
  val model =
    remember(baseModel, bounds, minX) {
      baseModel.copy(
        MutableExtraStore().apply {
          this[BoundsKey] = bounds
          this[MinXKey] = minX
        },
      )
    }
  val rangeProvider = remember {
    object : CartesianLayerRangeProvider {
      override fun getMinX(minX: Double, maxX: Double, extraStore: ExtraStore): Double =
        extraStore.getOrNull(MinXKey) ?: minX

      override fun getMinY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
        extraStore.getOrNull(BoundsKey)?.start ?: minY

      override fun getMaxY(minY: Double, maxY: Double, extraStore: ExtraStore): Double =
        extraStore.getOrNull(BoundsKey)?.endInclusive ?: maxY
    }
  }
  val marker =
    rememberDefaultCartesianMarker(
      label =
        rememberTextComponent(
          style = MaterialTheme.typography.bodySmall.copy(color = FlareColors.TextPrimary),
        ),
      guideline = rememberLineComponent(fill = Fill(FlareColors.BorderStrong), thickness = 1.dp),
    )
  val candlestickInterpolator = remember { CartesianLayerDrawingModelInterpolator.candlestick() }
  val layer =
    when (style) {
      ChartStyle.LINE ->
        flareLineLayer(
          listOf(if (rising) FlareColors.Positive else FlareColors.Negative),
          rangeProvider,
          pointSpacing = CANDLE_SPACING,
          showAreaFill = true,
        )
      ChartStyle.CANDLESTICK ->
        rememberCandlestickCartesianLayer(
          candleProvider =
            CandlestickCartesianLayer.CandleProvider.absolute(
              bullish =
                CandlestickCartesianLayer.Candle(
                  rememberLineComponent(Fill(FlareColors.Positive), CANDLE_WIDTH),
                ),
              neutral =
                CandlestickCartesianLayer.Candle(
                  rememberLineComponent(Fill(FlareColors.TextSecondary), CANDLE_WIDTH),
                ),
              bearish =
                CandlestickCartesianLayer.Candle(
                  rememberLineComponent(Fill(FlareColors.Negative), CANDLE_WIDTH),
                ),
            ),
          candleSpacing = CANDLE_SPACING - CANDLE_WIDTH,
          rangeProvider = rangeProvider,
          drawingModelInterpolator = candlestickInterpolator,
        )
    }
  // A new market or timeframe starts over at its latest candles.
  key(window) {
    val intervalMs = remember(candles) { candles.firstOrNull()?.timeframe?.durationMs ?: 60_000L }
    val follow = remember { FollowLatest() }
    val viewportFlow = remember { MutableStateFlow<LongRange?>(null) }
    val touchTracker = remember { ChartTouchTracker() }
    val scrollState =
      rememberVicoScrollState(
        initialScroll = Scroll.Absolute.End,
        autoScroll = Scroll.Absolute.End,
        autoScrollCondition =
          remember(follow) {
            AutoScrollCondition { _, newModel ->
              val latestX = newModel.models.maxOf { it.maxX }
              val grew = latestX > follow.latestX
              follow.latestX = latestX
              grew && follow.atLatest
            }
          },
      )
    val zoomState =
      rememberVicoZoomState(
        initialZoom = InitialZoom,
        minZoom = WidestZoom,
        maxZoom = ClosestZoom,
      )
    LaunchedEffect(window, viewportFlow, intervalMs) {
      var lastEmittedRightMs = Long.MIN_VALUE
      var lastEmittedCount = -1.0
      viewportFlow.filterNotNull().collect { visible ->
        if (window.slots != visible) window.slots = visible
        val count = (visible.last - visible.first + 1).coerceAtLeast(1).toDouble()
        val rightTimeMs = visible.last * intervalMs
        val now = Clock.System.now().toEpochMilliseconds()
        val isUserGesture =
          now > touchTracker.programmaticSyncUntilMs && (now - touchTracker.lastTouchMs < 750L)
        if (
          rightTimeMs != lastEmittedRightMs || abs(count - lastEmittedCount) > 0.5 || isUserGesture
        ) {
          lastEmittedRightMs = rightTimeMs
          lastEmittedCount = count
          onViewportChanged?.invoke(rightTimeMs, count, isUserGesture)
        }
        delay(VIEWPORT_SYNC_THROTTLE_MS)
      }
    }
    LaunchedEffect(
      syncedViewport?.generation,
      syncedViewport?.rightTimeMs,
      candles.firstOrNull()?.openTimeMs,
      candles.lastOrNull()?.openTimeMs,
    ) {
      val target = syncedViewport ?: return@LaunchedEffect
      val firstOpen = candles.firstOrNull()?.openTimeMs ?: return@LaunchedEffect
      val lastOpen = candles.lastOrNull()?.openTimeMs ?: return@LaunchedEffect
      val desiredVisibleCount =
        (target.visibleCandles ?: INITIAL_CANDLES.toDouble()).toLong().coerceAtLeast(12L)
      val desiredLeftMs = target.rightTimeMs - desiredVisibleCount * intervalMs
      if (
        target.rightTimeMs < firstOpen + intervalMs * 20L ||
          desiredLeftMs < firstOpen + intervalMs * 10L
      ) {
        onReachHistoryStart()
      }
      val now = Clock.System.now().toEpochMilliseconds()
      touchTracker.programmaticSyncUntilMs = now + 900L
      target.visibleCandles?.let { desiredCandles ->
        val currentCount =
          window.slots?.let { (it.last - it.first + 1).coerceAtLeast(1).toDouble() }
            ?: INITIAL_CANDLES.toDouble()
        val bounded = desiredCandles.coerceIn(12.0, 240.0)
        if (abs(currentCount - bounded) / bounded > 0.08) {
          runCatching { zoomState.zoom(Zoom.max(Zoom.Content, Zoom.x(bounded))) }
        }
      }
      val clampedTimeMs = target.rightTimeMs.coerceIn(firstOpen, lastOpen)
      val targetSlot = clampedTimeMs.toDouble() / intervalMs.coerceAtLeast(1L).toDouble()
      runCatching {
        if (target.animate) {
          scrollState.animateScroll(Scroll.Absolute.x(targetSlot, bias = 1f))
        } else {
          scrollState.scroll(Scroll.Absolute.x(targetSlot, bias = 1f))
        }
      }
      touchTracker.programmaticSyncUntilMs = Clock.System.now().toEpochMilliseconds() + 250L
    }
    val viewportObserver =
      remember(window, viewportFlow, intervalMs) {
        object : Decoration {
          override fun drawUnderLayers(context: CartesianDrawingContext) {
            // The measured plot, after Vico applies pan and zoom.
            val spacing = context.layerDimensions.xSpacing
            if (spacing <= 0f) return
            val xStep = context.ranges.xStep
            val scrollOffset = abs(context.scroll)
            val firstX =
              context.ranges.minX +
                (scrollOffset - context.layerDimensions.startPadding) / spacing * xStep
            val lastX = firstX + context.layerBounds.width / spacing * xStep
            follow.atLatest = lastX >= context.ranges.maxX - xStep / 2
            val visible = floor(firstX).toLong()..ceil(lastX).toLong()
            viewportFlow.value = visible
            val yRange = context.ranges.getYRange(null)
            val metrics =
              ChartPlotMetrics(
                left = context.layerBounds.left,
                top = context.layerBounds.top,
                right = context.layerBounds.right,
                bottom = context.layerBounds.bottom,
                minX = context.ranges.minX,
                maxX = context.ranges.maxX,
                xStep = xStep,
                xSpacing = spacing,
                startPadding = context.layerDimensions.startPadding,
                scrollOffset = scrollOffset,
                minY = yRange.minY,
                maxY = yRange.maxY,
                intervalMs = intervalMs,
              )
            if (!metrics.approxEquals(window.plotMetrics)) {
              window.plotMetrics = metrics
            }
          }
        }
      }
    val decorations = remember(viewportObserver) { listOf(viewportObserver) }
    CartesianChartHost(
      chart =
        rememberCartesianChart(
          layer,
          marker = marker,
          layerPadding = ChartLayerPadding,
          decorations = decorations,
        ),
      model = model,
      modifier =
        modifier
          .fillMaxSize()
          .chartAmbientGlow(accent = glowAccent, style = style, liveYFraction = liveYFraction)
          .pointerInput(touchTracker) {
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
              if (down.isConsumed) return@awaitEachGesture
              while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.any { it.isConsumed }) break
                if (
                  event.changes.size > 1 ||
                    event.changes.any {
                      it.pressed &&
                        (it.position - down.position).getDistance() >
                          viewConfiguration.touchSlop * 0.4f
                    }
                ) {
                  touchTracker.lastTouchMs = Clock.System.now().toEpochMilliseconds()
                }
                if (event.changes.none { it.pressed }) break
              }
            }
          }
          .semantics {
            contentDescription =
              if (style == ChartStyle.LINE) "Market price line chart"
              else "Market candlestick chart"
          },
      scrollState = scrollState,
      zoomState = zoomState,
    )
  }
}

private fun Modifier.chartAmbientGlow(
  accent: Color,
  style: ChartStyle,
  liveYFraction: Float,
): Modifier = drawBehind {
  if (size.width <= 0f || size.height <= 0f) return@drawBehind

  val primaryCenter = Offset(size.width * 0.54f, size.height * 0.48f)
  val primaryRadius = size.height * 0.49f
  val primaryBrush =
    if (style == ChartStyle.CANDLESTICK) {
      Brush.radialGradient(
        0.00f to accent.copy(alpha = 0.14f),
        0.38f to accent.copy(alpha = 0.075f),
        0.72f to accent.copy(alpha = 0.025f),
        1.00f to Color.Transparent,
        center = primaryCenter,
        radius = primaryRadius,
      )
    } else {
      Brush.radialGradient(
        0.00f to accent.copy(alpha = 0.085f),
        0.42f to accent.copy(alpha = 0.04f),
        0.75f to accent.copy(alpha = 0.012f),
        1.00f to Color.Transparent,
        center = primaryCenter,
        radius = primaryRadius,
      )
    }

  withTransform({ scale(scaleX = 1.65f, scaleY = 1f, pivot = primaryCenter) }) {
    drawCircle(brush = primaryBrush, radius = primaryRadius, center = primaryCenter)
  }

  val liveCenter = Offset(size.width * 0.86f, size.height * liveYFraction)
  val liveRadius = size.height * 0.30f
  val liveBrush =
    Brush.radialGradient(
      0.00f to accent.copy(alpha = 0.11f),
      0.50f to accent.copy(alpha = 0.035f),
      1.00f to Color.Transparent,
      center = liveCenter,
      radius = liveRadius,
    )
  withTransform({ scale(scaleX = 1.15f, scaleY = 1f, pivot = liveCenter) }) {
    drawCircle(brush = liveBrush, radius = liveRadius, center = liveCenter)
  }
}

private class ChartTouchTracker {
  var lastTouchMs: Long = 0L
  var programmaticSyncUntilMs: Long = 0L
}

/** Whether the latest candle is in view, updated as the chart draws. */
private class FollowLatest {
  var atLatest = true
  var latestX = Double.NEGATIVE_INFINITY
}

private const val INITIAL_CANDLES = 60
private const val HISTORY_PREFETCH_CANDLES = 40
private const val VIEWPORT_SYNC_THROTTLE_MS = 32L
private val CANDLE_WIDTH = 6.dp
private val CANDLE_SPACING = 10.dp
private val BoundsKey = ExtraStore.Key<ClosedFloatingPointRange<Double>>()
private val MinXKey = ExtraStore.Key<Double>()

// Zoom and padding are keys of the chart's saved state, so each must stay the same instance.
private val InitialZoom = Zoom.max(Zoom.Content, Zoom.x(INITIAL_CANDLES.toDouble()))
private val WidestZoom = Zoom.max(Zoom.Content, Zoom.x(240.0))
private val ClosestZoom = Zoom.max(Zoom.Content, Zoom.x(12.0))
private val ChartLayerPadding: (ExtraStore) -> CartesianLayerPadding = {
  CartesianLayerPadding(unscalableEnd = 16.dp)
}

/**
 * Flips the price chart between line and candles in one tap. The icon shows the style a tap
 * switches to, so it reads as an action rather than a state.
 */
@Composable
fun ChartStyleToggle(style: ChartStyle, onToggle: () -> Unit, modifier: Modifier = Modifier) {
  val next = style.flipped()
  val label = if (next == ChartStyle.LINE) "Show line chart" else "Show candles"
  Box(
    modifier
      .size(32.dp)
      .clip(CircleShape)
      .background(FlareColors.Surface)
      .clearAndSetSemantics {
        contentDescription = label
        role = Role.Button
        onClick(label) {
          onToggle()
          true
        }
      }
      .clickable(onClick = onToggle),
    contentAlignment = Alignment.Center,
  ) {
    Crossfade(next, label = "chartStyleToggle") { target ->
      Icon(
        if (target == ChartStyle.LINE) FlareIcons.ChartLine else FlareIcons.ChartCandles,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
        tint = FlareColors.TextPrimary,
      )
    }
  }
}

/** Shows the chart's timeframe and opens the full list. */
@Composable
fun ChartTimeframeButton(
  timeframe: ChartTimeframe,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier
      .height(32.dp)
      .clip(CircleShape)
      .background(FlareColors.Surface)
      .clearAndSetSemantics {
        contentDescription = "Timeframe, ${timeframe.title}"
        role = Role.Button
        onClick("Change timeframe") {
          onClick()
          true
        }
      }
      .clickable(onClick = onClick)
      .padding(start = 12.dp, end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(timeframe.label, style = MaterialTheme.typography.labelMedium)
    Icon(
      FlareIcons.ChevronDown,
      contentDescription = null,
      modifier = Modifier.padding(start = 2.dp).size(18.dp),
      tint = FlareColors.TextSecondary,
    )
  }
}

/**
 * Every timeframe as a grid of pills, four to a row, shortest first. Picking one applies it and
 * closes the sheet.
 */
@Composable
fun ChartTimeframeSheet(
  selected: ChartTimeframe,
  onSelect: (ChartTimeframe) -> Unit,
  onDismiss: () -> Unit,
) {
  FlareSheet("Timeframe", onDismiss) {
    Column(verticalArrangement = Arrangement.spacedBy(TimeframeGap)) {
      ChartTimeframe.entries.chunked(TIMEFRAME_COLUMNS).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(TimeframeGap)) {
          row.forEach { timeframe ->
            TimeframePill(
              timeframe,
              timeframe == selected,
              { onSelect(timeframe) },
              Modifier.weight(1f),
            )
          }
          repeat(TIMEFRAME_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}

/** The indicator chips' pill: a hairline when off, filled lighter when chosen. */
@Composable
private fun TimeframePill(
  timeframe: ChartTimeframe,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val background by animateColorAsState(if (selected) FlareColors.Elevated else Color.Transparent)
  val border by
    animateColorAsState(if (selected) FlareColors.Elevated else FlareColors.BorderDefault)
  val foreground by
    animateColorAsState(if (selected) FlareColors.TextPrimary else FlareColors.TextSecondary)
  Box(
    modifier
      .height(48.dp)
      .clip(CircleShape)
      .background(background)
      .border(1.dp, border, CircleShape)
      .selectable(selected, role = Role.RadioButton, onClick = onClick)
      .semantics { contentDescription = timeframe.title },
    contentAlignment = Alignment.Center,
  ) {
    Text(timeframe.label, color = foreground, style = MaterialTheme.typography.labelLarge)
  }
}

private const val TIMEFRAME_COLUMNS = 4
private val TimeframeGap = 8.dp

/**
 * The panels for the indicators that are on, each labelled with its latest reading. They show the
 * stretch of history the price chart does, computed over all of it so the values stay right.
 */
@Composable
fun FlareIndicators(
  candles: List<Candle>,
  window: ChartWindow,
  showRsi: Boolean,
  showMacd: Boolean,
  modifier: Modifier = Modifier,
) {
  val anyVisible = showRsi || showMacd
  val closes =
    remember(candles, anyVisible) { if (anyVisible) candles.map(Candle::close) else emptyList() }
  val rsi =
    remember(closes, showRsi) { if (showRsi) TradingIndicators.rsi(closes) else emptyList() }
  val macd =
    remember(closes, showMacd) { if (showMacd) TradingIndicators.macd(closes) else emptyList() }
  val slots =
    remember(candles, anyVisible) { if (anyVisible) candleSlots(candles) else emptyList() }
  val visible =
    if (anyVisible) {
      remember(slots, window.slots) {
        visibleCandleIndices(slots, window.slots, INITIAL_CANDLES)
      }
    } else {
      IntRange.EMPTY
    }
  Column(modifier.fillMaxWidth()) {
    IndicatorPanel(
      visible = showRsi,
      title = "RSI 14",
      reading = rsi.lastOrNull()?.let(::indicatorReading),
      description = "Relative strength index chart",
    ) {
      val points = visible.mapNotNull { index -> rsi.getOrNull(index)?.let { index to it } }
      if (points.isEmpty()) ChartPlaceholder("More candles required", Modifier.fillMaxSize())
      else LineIndicatorChart(points, FlareColors.IndicatorCyan, Modifier.fillMaxSize())
    }
    IndicatorPanel(
      visible = showMacd,
      title = "MACD 12 26 9",
      reading = macd.lastOrNull()?.histogram?.let(::indicatorReading),
      description = "Moving average convergence divergence chart",
    ) {
      if (macd.isEmpty()) ChartPlaceholder("More candles required", Modifier.fillMaxSize())
      else MacdIndicatorChart(macd.slice(visible), Modifier.fillMaxSize())
    }
  }
}

@Composable
private fun IndicatorPanel(
  visible: Boolean,
  title: String,
  reading: String?,
  description: String,
  chart: @Composable () -> Unit,
) {
  AnimatedVisibility(
    visible,
    enter = expandVertically() + fadeIn(),
    exit = shrinkVertically() + fadeOut(),
  ) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, color = FlareColors.TextTertiary, style = MaterialTheme.typography.labelSmall)
        Text(
          reading ?: "—",
          color = FlareColors.TextSecondary,
          style = MaterialTheme.typography.labelSmall,
        )
      }
      Box(
        Modifier.fullBleed().height(96.dp).padding(top = 4.dp).semantics {
          contentDescription = description
        },
      ) {
        chart()
      }
    }
  }
}

@Composable
private fun LineIndicatorChart(
  points: List<Pair<Int, Double>>,
  color: Color,
  modifier: Modifier,
) {
  val producer = remember { CartesianChartModelProducer() }
  LaunchedEffect(points) {
    producer.runTransaction {
      lineModel {
        series(
          x = points.map { it.first },
          y = points.map { it.second },
        )
      }
    }
  }
  CartesianChartHost(
    chart =
      rememberCartesianChart(
        flareLineLayer(listOf(color)),
        endAxis = compactEndAxis(),
        bottomAxis = hiddenBottomAxis(),
      ),
    modelProducer = producer,
    modifier = modifier,
    scrollState = rememberVicoScrollState(scrollEnabled = false),
    animationSpec = null,
  )
}

@Composable
private fun MacdIndicatorChart(
  points: List<MacdPoint>,
  modifier: Modifier,
) {
  val producer = remember { CartesianChartModelProducer() }
  val x = points.indices.toList()
  LaunchedEffect(points) {
    producer.runTransaction {
      columnModel { series(x = x, y = points.map { it.histogram }) }
      lineModel {
        series(x = x, y = points.map { it.macd })
        series(x = x, y = points.map { it.signal })
      }
    }
  }
  val columns =
    rememberColumnCartesianLayer(
      columnProvider =
        ColumnCartesianLayer.ColumnProvider.series(
          rememberLineComponent(fill = Fill(FlareColors.IndicatorOrange), thickness = 3.dp),
        ),
    )
  CartesianChartHost(
    chart =
      rememberCartesianChart(
        columns,
        flareLineLayer(listOf(FlareColors.IndicatorCyan, FlareColors.TextSecondary)),
        endAxis = compactEndAxis(),
        bottomAxis = hiddenBottomAxis(),
      ),
    modelProducer = producer,
    modifier = modifier,
    scrollState = rememberVicoScrollState(scrollEnabled = false),
    animationSpec = null,
  )
}

@Composable
private fun flareLineLayer(
  colors: List<Color>,
  rangeProvider: CartesianLayerRangeProvider = CartesianLayerRangeProvider.Intrinsic,
  pointSpacing: Dp = 32.dp,
  showAreaFill: Boolean = false,
) =
  rememberLineCartesianLayer(
    rangeProvider = rangeProvider,
    pointSpacing = pointSpacing,
    lineProvider =
      LineCartesianLayer.LineProvider.series(
        colors.map { color ->
          LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            areaFill =
              if (showAreaFill) {
                LineCartesianLayer.AreaFill.single(
                  fill =
                    Fill(
                      Brush.verticalGradient(
                        0.0f to color.copy(alpha = 0.24f),
                        0.55f to color.copy(alpha = 0.07f),
                        1.0f to Color.Transparent,
                      ),
                    ),
                )
              } else {
                null
              },
          )
        },
      ),
  )

@Composable
private fun compactEndAxis() =
  VerticalAxis.rememberEnd(
    label = null,
    tick = null,
    guideline = null,
    line = null,
  )

@Composable
private fun hiddenBottomAxis() =
  HorizontalAxis.rememberBottom(
    label = null,
    tick = null,
    guideline = null,
    line = null,
  )

@Composable
private fun ChartPlaceholder(text: String, modifier: Modifier) {
  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Text(text, color = FlareColors.TextTertiary, style = MaterialTheme.typography.labelSmall)
  }
}

/**
 * Two decimals for readings of 1 or more, four below that, so small MACD values don't read as 0.
 */
private fun indicatorReading(value: Double): String {
  val decimals = if (abs(value) >= 1.0) 2 else 4
  val factor = 10.0.pow(decimals).toLong()
  val scaled = kotlin.math.round(abs(value) * factor).toLong()
  val sign = if (value < 0 && scaled != 0L) "-" else ""
  return "$sign${scaled / factor}." + (scaled % factor).toString().padStart(decimals, '0')
}
