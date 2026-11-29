package xyz.mcxross.flare.feature.trade

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import xyz.mcxross.flare.data.AssetMetadata
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.design.AssetIcon
import xyz.mcxross.flare.design.DeltaLabel
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.InstrumentBadge
import xyz.mcxross.flare.design.PriceChartSkeleton
import xyz.mcxross.flare.design.resolveMarketIdentity
import xyz.mcxross.flare.venue.model.MarketKind

/** The chart never shrinks below this, so the price and its trend stay readable. */
private val MinContext = 120.dp

/** The chart in market mode, and the most it may take while trading. */
private val MarketContextLimit = 440.dp
private const val MARKET_CONTEXT_FRACTION = 0.62f

/**
 * Measure the action first; in market mode the chart takes a fixed share of what remains. In the
 * trading stages the body is anchored to the action at its natural height and the chart takes the
 * rest, between [MinContext] and the market-mode height.
 */
@Composable
internal fun TradeSurfaceLayout(
  stage: TradeStage,
  modifier: Modifier = Modifier,
  naturalBodyHeight: () -> Int = { 0 },
  pullOffset: () -> Float = { 0f },
  context: @Composable () -> Unit,
  body: @Composable () -> Unit,
  action: @Composable () -> Unit,
) {
  val density = LocalDensity.current
  var totalHeight by remember { mutableIntStateOf(0) }
  var footerHeight by remember { mutableIntStateOf(0) }
  val currentStage by rememberUpdatedState(stage)
  val target by
    remember(density) {
      derivedStateOf {
        val remaining = (totalHeight - footerHeight).coerceAtLeast(0)
        if (remaining == 0) return@derivedStateOf null
        val marketCap =
          minOf(
            with(density) { MarketContextLimit.roundToPx() },
            (remaining * MARKET_CONTEXT_FRACTION).roundToInt(),
          )
        if (currentStage == TradeStage.MARKET) return@derivedStateOf currentStage to marketCap
        val natural = naturalBodyHeight().takeIf { it > 0 } ?: return@derivedStateOf null
        val floor = minOf(with(density) { MinContext.roundToPx() }, remaining / 3)
        currentStage to (remaining - natural).coerceIn(floor, maxOf(floor, marketCap))
      }
    }
  val contextHeight = remember { Animatable(-1f) }
  LaunchedEffect(contextHeight) {
    var lastStage: TradeStage? = null
    snapshotFlow { target }
      .filterNotNull()
      .collectLatest { (targetStage, height) ->
        when {
          contextHeight.value < 0f -> contextHeight.snapTo(height.toFloat())
          targetStage != lastStage -> contextHeight.animateTo(height.toFloat(), tween(280))
          else ->
            contextHeight.animateTo(height.toFloat(), spring(stiffness = Spring.StiffnessMediumLow))
        }
        lastStage = targetStage
      }
  }
  Layout(
    modifier = modifier.fillMaxWidth().clipToBounds().onSizeChanged { totalHeight = it.height },
    content = {
      Box(Modifier.clipToBounds()) { context() }
      Box(Modifier.clipToBounds()) { body() }
      Box(Modifier.onSizeChanged { footerHeight = it.height }) { action() }
    },
  ) { measurables, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val footer =
      measurables[2].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = height))
    val remaining = (height - footer.height).coerceAtLeast(0)
    val contextHeightPx =
      if (contextHeight.value >= 0f) contextHeight.value.roundToInt()
      else minOf(MarketContextLimit.roundToPx(), (remaining * MARKET_CONTEXT_FRACTION).roundToInt())
    val contextH = contextHeightPx.coerceIn(0, remaining)
    val pull = pullOffset().roundToInt().coerceIn(0, remaining - contextH)
    val header = measurables[0].measure(Constraints.fixed(width, contextH + pull))
    val content = measurables[1].measure(Constraints.fixed(width, remaining - contextH))
    layout(width, height) {
      header.placeRelative(0, 0)
      content.placeRelative(0, contextH + pull)
      footer.placeRelative(0, remaining)
    }
  }
}

@Composable
internal fun MarketContext(
  state: TradeUiState,
  assets: Map<String, AssetMetadata>,
  stage: TradeStage,
  window: ChartWindow,
  draftOverlay: DraftOrderOverlay? = null,
  onReachHistoryStart: () -> Unit = {},
  onViewportChanged:
    ((rightTimeMs: Long, visibleCandles: Double, isUserGesture: Boolean) -> Unit)? =
    null,
  onEnterRoomDrawingEdit: () -> Unit = {},
  onDrawingLockedHint: () -> Unit = {},
  onCloseRoomDrawingEdit: () -> Unit = {},
  onSelectRoomDrawTool: (ChartDrawTool) -> Unit = {},
  onBeginRoomDrawingDrag: (String, SyncedChartDrawing?) -> Unit = { _, _ -> },
  onEndRoomDrawingDrag: (String, SyncedChartDrawing?, Boolean) -> Unit = { _, _, _ -> },
  onUpsertRoomDrawing: (SyncedChartDrawing) -> Unit = {},
  onUndoRoomDrawing: () -> Unit = {},
  onUndoRecentDelete: () -> Unit = {},
  onRemoveRoomDrawing: (String) -> Unit = {},
  onFollowPresenter: () -> Unit = {},
  onJumpToTime: (Long) -> Unit = {},
  onUsePositionSetup: (SyncedChartDrawing.PositionSetup) -> Unit = {},
  onSharePositionSetup: (SyncedChartDrawing.PositionSetup) -> Unit = {},
  onCreateAlertAtPrice: (Double) -> Unit = {},
  onConfirmPositionEdit: (PendingChartLineEdit) -> Unit = {},
  onDismissPositionNotice: () -> Unit = {},
  onMoveRoomLaserPointer: (Long?, Double?) -> Unit = { _, _ -> },
  onSendRoomReaction: (RoomReactionKind, String?) -> Unit = { _, _ -> },
  onToggleStyle: () -> Unit = {},
) {
  val quote = state.quote ?: return
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val contextHeight = maxHeight
    val expansion by
      animateFloatAsState(
        if (stage == TradeStage.MARKET && contextHeight >= 280.dp) 1f else 0f,
        tween(240),
        label = "assetHeaderExpansion",
      )
    val identity = resolveMarketIdentity(quote.market, assets[assetKey(quote.market.symbol)])
    Column(Modifier.fillMaxSize()) {
      Row(
        Modifier.fillMaxWidth()
          .padding(horizontal = 24.dp)
          .height((72 * expansion).dp)
          .clipToBounds()
          .graphicsLayer { alpha = expansion },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        AssetIcon(identity, 44.dp)
        Column(Modifier.weight(1f)) {
          Text(identity.name, style = MaterialTheme.typography.titleLarge, maxLines = 1)
          Text(
            identity.symbol,
            color = FlareColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
          )
        }
        InstrumentBadge(if (quote.market.kind == MarketKind.SPOT) "SPOT" else "PERP")
      }
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          formatPrice(quote.markPrice),
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.titleLarge,
          fontSize = (24 + 16 * expansion).sp,
          maxLines = 1,
        )
        var nowMs by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds()) }
        LaunchedEffect(state.stale, state.quoteUpdatedAtMs) {
          while (true) {
            nowMs = Clock.System.now().toEpochMilliseconds()
            delay(5_000L)
          }
        }
        val quoteAgeMs = state.quoteUpdatedAtMs?.let { (nowMs - it).coerceAtLeast(0L) }
        val showStale = state.stale || (quoteAgeMs != null && quoteAgeMs >= 15_000L)
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          if (showStale) {
            val staleLabel =
              when {
                quoteAgeMs == null -> "Reconnecting"
                quoteAgeMs < 60_000L -> "Stale · ${quoteAgeMs / 1_000L}s"
                else -> "Stale · ${quoteAgeMs / 60_000L}m"
              }
            Box(
              Modifier.clip(CircleShape)
                .background(FlareColors.Elevated)
                .border(1.dp, FlareColors.BorderDefault, CircleShape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Text(
                staleLabel,
                style = MaterialTheme.typography.labelSmall,
                color = FlareColors.IndicatorOrange,
                maxLines = 1,
              )
            }
          }
          DeltaLabel(formatPercent(quote.changePercent24h), positive = quote.changePercent24h >= 0)
        }
      }
      var selectedDrawingId by remember { mutableStateOf<String?>(null) }
      val density = LocalDensity.current
      val handleHitRadiusPx = with(density) { 28.dp.toPx() }
      val bodyHitRadiusPx = with(density) { 18.dp.toPx() }
      val minSetupWidthPx = with(density) { 36.dp.toPx() }
      Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
        if (state.chartLoading)
          PriceChartSkeleton(Modifier.fillMaxSize(), chartStyle = state.chartStyle)
        else {
          val room = state.room
          val latestRoom by rememberUpdatedState(room)
          val latestMetrics by rememberUpdatedState(window.plotMetrics)
          val canDoubleTapToggle: (Offset) -> Boolean = { pos ->
            val m = latestMetrics
            val r = latestRoom
            if (m == null || r == null) true
            else
              findDrawingTarget(
                drawings = r.drawings,
                metrics = m,
                pointer = ChartPoint(pos.x, pos.y),
                handleHitRadiusPx = handleHitRadiusPx,
                bodyHitRadiusPx = bodyHitRadiusPx,
                minSetupWidthPx = minSetupWidthPx,
              ) == null
          }
          var draggingLine by remember(quote.market.id) { mutableStateOf<ChartEditableLine?>(null) }
          var draggingPrice by remember(quote.market.id) { mutableStateOf<Double?>(null) }
          var snapIndicator by remember(quote.market.id) { mutableStateOf<ChartSnapResult?>(null) }
          var pendingEdit by
            remember(quote.market.id) { mutableStateOf<PendingChartLineEdit?>(null) }
          val chartContainerModifier =
            Modifier.fillMaxSize()
              .then(
                if (stage == TradeStage.MARKET && room?.editingDrawings != true)
                  Modifier.onDoubleTapIf(canDoubleTapToggle, onToggleStyle)
                else Modifier,
              )
              .tradePositionChartGestures(
                stage = stage,
                room = room,
                activePosition = state.activePosition,
                marketOpenOrders = state.marketOpenOrders,
                candles = state.candles,
                window = window,
                chartBusy = state.chartPositionBusy,
                activeDrag = draggingLine,
                onStartDrag = { line, startPrice ->
                  draggingLine = line
                  draggingPrice = startPrice
                  pendingEdit = null
                },
                onUpdateDrag = { nextPrice, snap ->
                  draggingPrice = nextPrice
                  snapIndicator = if (snap.snapped) snap else null
                },
                onFinishDrag = { line, finalPrice ->
                  draggingLine = null
                  draggingPrice = null
                  snapIndicator = null
                  pendingEdit = PendingChartLineEdit(line, finalPrice)
                },
                onCancelDrag = {
                  draggingLine = null
                  draggingPrice = null
                  snapIndicator = null
                },
              )
              .then(
                if (room != null) {
                  Modifier.roomChartGestures(
                    room = room,
                    window = window,
                    candles = state.candles,
                    localAuthorId =
                      room.participantId.ifBlank {
                        state.tradingAccountAddress ?: state.tradingKeyAddress ?: "self"
                      },
                    selectedDrawingId = selectedDrawingId,
                    onEnterEditMode = onEnterRoomDrawingEdit,
                    onDrawingLockedHint = onDrawingLockedHint,
                    onSelectDrawing = { selectedDrawingId = it },
                    onBeginDrag = onBeginRoomDrawingDrag,
                    onEndDrag = onEndRoomDrawingDrag,
                    onUpsertDrawing = onUpsertRoomDrawing,
                    onRemoveDrawing = onRemoveRoomDrawing,
                    onMoveLaserPointer = onMoveRoomLaserPointer,
                  )
                } else {
                  Modifier
                },
              )
          Box(chartContainerModifier) {
            FlarePriceChart(
              state.candles,
              state.chartStyle,
              rising = quote.changePercent24h >= 0,
              window = window,
              modifier = Modifier.fillMaxSize(),
              syncedViewport = if (room != null) state.roomViewportSyncTarget else null,
              onViewportChanged = onViewportChanged,
              onReachHistoryStart = onReachHistoryStart,
            )
            TradePositionChartVisuals(
              stage = stage,
              window = window,
              markPrice = quote.markPrice,
              priceDecimals = quote.market.priceDecimals,
              activePosition = state.activePosition,
              marketOpenOrders = state.marketOpenOrders,
              marketAlerts = state.marketAlerts,
              room = room,
              draftOverlay = draftOverlay,
              draggingLine = draggingLine,
              draggingPrice = draggingPrice,
              snapIndicator = snapIndicator,
              pendingEdit = pendingEdit,
              chartBusy = state.chartPositionBusy,
              chartNotice = state.chartPositionNotice,
              onConfirmEdit = { edit ->
                onConfirmPositionEdit(edit)
                pendingEdit = null
              },
              onCancelEdit = { pendingEdit = null },
              onDismissNotice = onDismissPositionNotice,
              modifier = Modifier.fillMaxSize(),
            )
            if (room != null) {
              TradeRoomChartVisuals(
                room = room,
                window = window,
                priceDecimals = quote.market.priceDecimals,
                selectedDrawingId = selectedDrawingId,
                showTradeActions = stage == TradeStage.MARKET,
                markPrice = quote.markPrice,
                onFollowPresenter = onFollowPresenter,
                onJumpToTime = onJumpToTime,
                onUsePositionSetup = onUsePositionSetup,
                onSharePositionSetup = onSharePositionSetup,
                onCreateAlertAtPrice = onCreateAlertAtPrice,
                onReact = onSendRoomReaction,
                onUndoRecentDelete = onUndoRecentDelete,
                modifier = Modifier.fillMaxSize(),
              )
            }
          }
          if (room != null) {
            RoomDrawingToolRail(
              visible = room.editingDrawings && room.canEditDrawings,
              activeTool = room.activeTool,
              canUndo = room.canUndo,
              onSelectTool = onSelectRoomDrawTool,
              onUndo = onUndoRoomDrawing,
              onDone = onCloseRoomDrawingEdit,
              modifier = Modifier.align(Alignment.CenterStart).padding(start = 10.dp),
            )
            androidx.compose.animation.AnimatedVisibility(
              visible = room.notice != null,
              modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
              enter = fadeIn(tween(150)),
              exit = fadeOut(tween(180)),
            ) {
              room.notice?.let { noticeText ->
                Box(
                  Modifier.clip(CircleShape)
                    .background(FlareColors.Surface.copy(alpha = 0.94f))
                    .border(1.dp, FlareColors.BorderDefault, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                  Text(
                    noticeText,
                    color = FlareColors.TextPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * A double-tap switches line and candles, a shortcut for the toggle under the chart. Skips toggles
 * when the tap lands on a room chart annotation so drawing taps stay quiet.
 */
@Composable
private fun Modifier.onDoubleTapIf(
  shouldTrigger: (Offset) -> Boolean,
  action: () -> Unit,
): Modifier {
  val currentShouldTrigger by rememberUpdatedState(shouldTrigger)
  val currentAction by rememberUpdatedState(action)
  return pointerInput(Unit) { detectDoubleTapIf(currentShouldTrigger) { currentAction() } }
}

private suspend fun PointerInputScope.detectDoubleTapIf(
  shouldTrigger: (Offset) -> Boolean,
  action: () -> Unit,
) {
  var lastTapUp = 0L
  awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: return@awaitEachGesture
    val isTap =
      up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
        (up.position - down.position).getDistance() < viewConfiguration.touchSlop
    if (!isTap || !shouldTrigger(down.position)) {
      lastTapUp = 0L
    } else if (down.uptimeMillis - lastTapUp <= viewConfiguration.doubleTapTimeoutMillis) {
      lastTapUp = 0L
      action()
    } else {
      lastTapUp = up.uptimeMillis
    }
  }
}
