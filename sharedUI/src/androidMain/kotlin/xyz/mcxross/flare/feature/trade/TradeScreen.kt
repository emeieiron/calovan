package xyz.mcxross.flare.feature.trade

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.data.formatCompact
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.ActionRow
import xyz.mcxross.flare.design.AssetIcon
import xyz.mcxross.flare.design.DetailRow
import xyz.mcxross.flare.design.EmptyState
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.IndicatorChip
import xyz.mcxross.flare.design.LocalFinishSetup
import xyz.mcxross.flare.design.LocalTransactionExplorer
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.NoticeTone
import xyz.mcxross.flare.design.SectionLabel
import xyz.mcxross.flare.design.TradeScreenSkeleton
import xyz.mcxross.flare.design.TradeVenueHeaderChip
import xyz.mcxross.flare.design.TradeVenuePickerSheet
import xyz.mcxross.flare.design.rememberPlatformSharer
import xyz.mcxross.flare.design.resolveMarketIdentity
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.feature.auto.AutoTradingRoute
import xyz.mcxross.flare.feature.strategies.StrategiesRoute
import xyz.mcxross.flare.venue.model.ActionKind
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.MarketTrade
import xyz.mcxross.flare.venue.model.OrderBookLevel
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType

@Composable
fun TradeRoute(
  marketAddress: String?,
  modifier: Modifier = Modifier,
  roomId: String? = null,
  isGuestMode: Boolean = false,
  onBack: () -> Unit = {},
  onOpenSetup: () -> Unit = {},
  onOpenActivity: (() -> Unit)? = null,
  venueOptions: List<TradeVenueOption> = emptyList(),
  activeVenueStatus: VenueSetupStatus = VenueSetupStatus.NOT_CONFIGURED,
  onSwitchVenue: ((TradeVenueOption) -> Unit)? = null,
  viewModel: TradeViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var showStrategies by rememberSaveable { mutableStateOf(false) }
  var showAuto by rememberSaveable { mutableStateOf(false) }
  val assetCatalog: AssetCatalogRepository = koinInject()
  val runtime: FlareRuntimeConfig = koinInject()
  val koinScope = currentKoinScope()
  val alertMonitor = remember(koinScope) { koinScope.getOrNull<PriceAlertMonitor>() }
  val activeRoomController = remember(koinScope) { koinScope.getOrNull<ActiveRoomController>() }
  val venue = LocalVenue.current
  val assets by assetCatalog.assets.collectAsStateWithLifecycle()
  val alertBanner = alertMonitor?.latestBanner?.collectAsStateWithLifecycle()?.value
  val roomRecap = activeRoomController?.lastRoomRecap?.collectAsStateWithLifecycle()?.value
  LaunchedEffect(marketAddress) { viewModel.onIntent(TradeIntent.SelectMarket(marketAddress)) }
  LaunchedEffect(roomId) {
    if (roomId != null) viewModel.onIntent(TradeIntent.JoinRoom(roomId))
  }
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner, viewModel) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      launch { viewModel.followLiveChart() }
      launch { viewModel.followMarketDetails() }
    }
  }
  TradeScreen(
    state,
    viewModel::onIntent,
    assets,
    modifier,
    onBack,
    onOpenSetup,
    onOpenActivity,
    onOpenStrategies = if (isGuestMode) null else ({ showStrategies = true }),
    roomBaseUrl = runtime.roomBaseUrl,
    currentVenueId = venue.id,
    isGuestMode = isGuestMode,
    activeAlertBanner = alertBanner,
    onDismissAlertBanner = { alertMonitor?.dismissBanner() },
    recentRoomRecap = roomRecap,
    onDismissRoomRecap = { activeRoomController?.dismissLastRoomRecap() },
    venueOptions = venueOptions,
    activeVenueStatus = activeVenueStatus,
    onSwitchVenue = onSwitchVenue,
  )
  val market = state.quote?.market
  if (showStrategies && market != null) {
    StrategiesRoute(
      market.id,
      market.symbol,
      state.timeframe.durationMs,
      state.tradingAccountAddress ?: state.tradingKeyAddress,
      onDismiss = { showStrategies = false },
      onOpenAuto = {
        showStrategies = false
        showAuto = true
      },
    )
  }
  if (showAuto && market != null)
    AutoTradingRoute(
      market,
      state.timeframe.durationMs,
      state.tradingAccountAddress ?: state.tradingKeyAddress,
      onDismiss = { showAuto = false },
      onOpenSetup = {
        showAuto = false
        onOpenSetup()
      },
    )
}

internal enum class TradeStage {
  MARKET,
  EDIT,
  REVIEW,
  RESULT,
  FAILURE,
}

@Composable
fun TradeScreen(
  state: TradeUiState,
  onIntent: (TradeIntent) -> Unit,
  assets: Map<String, xyz.mcxross.flare.data.AssetMetadata> = emptyMap(),
  modifier: Modifier = Modifier,
  onBack: () -> Unit = {},
  onOpenSetup: () -> Unit = {},
  onOpenActivity: (() -> Unit)? = null,
  onOpenStrategies: (() -> Unit)? = null,
  roomBaseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  currentVenueId: String = "",
  isGuestMode: Boolean = false,
  activeAlertBanner: xyz.mcxross.flare.data.TriggeredAlertBanner? = null,
  onDismissAlertBanner: () -> Unit = {},
  recentRoomRecap: xyz.mcxross.flare.store.SessionRecapEntity? = null,
  onDismissRoomRecap: () -> Unit = {},
  venueOptions: List<TradeVenueOption> = emptyList(),
  activeVenueStatus: VenueSetupStatus = VenueSetupStatus.NOT_CONFIGURED,
  onSwitchVenue: ((TradeVenueOption) -> Unit)? = null,
) {
  val quote = state.quote
  val currentVenue = LocalVenue.current
  val sharer = rememberPlatformSharer()
  var showVenuePicker by rememberSaveable { mutableStateOf(false) }
  var showBook by rememberSaveable(quote?.market?.id) { mutableStateOf(false) }
  var trading by rememberSaveable(quote?.market?.id) { mutableStateOf(false) }
  var side by rememberSaveable(quote?.market?.id) { mutableStateOf(OrderSide.BUY) }
  var exitsOpen by
    rememberSaveable(quote?.market?.id) {
      mutableStateOf(state.takeProfitInput.isNotBlank() || state.stopLossInput.isNotBlank())
    }
  var showTimeframes by rememberSaveable { mutableStateOf(false) }
  var showRoomSheet by rememberSaveable { mutableStateOf(false) }
  var showAlertsSheet by rememberSaveable { mutableStateOf(false) }
  var alertPrefillPrice by remember { mutableStateOf<Double?>(null) }
  var autoDismissOnJoin by remember { mutableStateOf(false) }
  LaunchedEffect(state.room?.roomId) {
    if (autoDismissOnJoin && state.room != null) {
      showRoomSheet = false
      autoDismissOnJoin = false
    }
  }
  // Shared by the price chart and the indicators under it; a new market or timeframe starts over.
  val chartWindow = remember(quote?.market?.id, state.timeframe) { ChartWindow() }
  var reviewing by
    rememberSaveable(
      quote?.market?.id,
      state.sizeInput,
      state.limitPriceInput,
      state.takeProfitInput,
      state.stopLossInput,
      state.orderType,
      state.leverage,
      state.twapDurationMinutesInput,
      state.twapFrequencyMinutesInput,
      side,
    ) {
      mutableStateOf(false)
    }
  val stage =
    when {
      state.orderSent -> TradeStage.RESULT
      state.orderBusy -> TradeStage.REVIEW
      reviewing && state.orderError != null -> TradeStage.FAILURE
      reviewing -> TradeStage.REVIEW
      trading -> TradeStage.EDIT
      else -> TradeStage.MARKET
    }
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  val currentVenueId = LocalVenue.current.id
  val clearFocus = {
    focus.clearFocus()
    keyboard?.hide()
    Unit
  }
  val returnToMarket = {
    clearFocus()
    if (state.orderSent) onIntent(TradeIntent.DismissOrderReceipt)
    reviewing = false
    trading = false
  }
  val back = {
    if (!state.orderBusy) {
      clearFocus()
      when {
        stage == TradeStage.MARKET && state.room?.editingDrawings == true ->
          onIntent(TradeIntent.SetRoomDrawingEdit(false))
        stage == TradeStage.MARKET -> onBack()
        stage == TradeStage.REVIEW || stage == TradeStage.FAILURE -> reviewing = false
        else -> returnToMarket()
      }
    }
  }
  val pullToReturn =
    rememberPullToReturnState(
      enabled = stage != TradeStage.MARKET && !state.orderBusy,
      onReturn = back,
    )
  val swipeBack =
    rememberSwipeBackState(
      enabled = (stage == TradeStage.REVIEW || stage == TradeStage.FAILURE) && !state.orderBusy,
      onBack = {
        clearFocus()
        reviewing = false
      },
    )
  NavigationBackHandler(
    state = rememberNavigationEventState(NavigationEventInfo.None),
    isBackEnabled = stage != TradeStage.MARKET || state.room?.editingDrawings == true,
    onBackCompleted = back,
  )
  // Each stage's body reports the height it needs; the chart takes whatever is left above it.
  val naturalHeights = remember { TradeStage.entries.associateWith { mutableIntStateOf(0) } }
  val currentStage = rememberUpdatedState(stage)
  val bodyInsetPx = with(LocalDensity.current) { 24.dp.roundToPx() }
  val marketScroll = rememberScrollState()
  val editorScroll = rememberScrollState()
  val reviewScroll = rememberScrollState()
  LaunchedEffect(quote?.market?.id, currentVenueId) { marketScroll.scrollTo(0) }
  LaunchedEffect(stage, state.orderError) {
    if (stage != TradeStage.MARKET && stage != TradeStage.EDIT) reviewScroll.scrollTo(0)
  }
  val identity = quote?.let { resolveMarketIdentity(it.market, assets[assetKey(it.market.symbol)]) }
  val kindLabel = if (quote?.market?.kind == MarketKind.SPOT) "Spot" else "Perp"
  Column(modifier.fillMaxSize().background(FlareColors.Canvas).imePadding()) {
    // Static asset identity right of the chevron with the venue switcher left of the room icon,
    // keeping one unbroken surface as the chart collapses/expands for order placement.
    Row(
      Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      IconButton(
        onClick = back,
        Modifier.semantics { contentDescription = "Back" },
        enabled = !state.orderBusy,
      ) {
        Icon(
          FlareIcons.ArrowBack,
          null,
          tint = if (!state.orderBusy) FlareColors.TextPrimary else FlareColors.TextDisabled,
        )
      }

      if (stage == TradeStage.REVIEW) {
        Text(
          if (state.orderBusy) "Submitting order" else "Review order",
          Modifier.weight(1f),
          style = MaterialTheme.typography.titleMedium,
          color = FlareColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      } else if (identity != null) {
        Row(
          Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          AssetIcon(identity, 32.dp)
          Column(Modifier.weight(1f)) {
            Text(
              identity.name,
              style = MaterialTheme.typography.titleMedium,
              color = FlareColors.TextPrimary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              "${identity.symbol} · $kindLabel",
              style = MaterialTheme.typography.labelSmall,
              color = FlareColors.TextSecondary,
              maxLines = 1,
            )
          }
        }
      } else {
        Text(
          "Market",
          Modifier.weight(1f),
          style = MaterialTheme.typography.titleMedium,
          color = FlareColors.TextPrimary,
          maxLines = 1,
        )
      }

      val activeRoom = state.room
      val activeElsewhere = state.activeRoomElsewhere
      if (stage == TradeStage.REVIEW && !state.orderBusy) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          if (activeRoom != null) {
            CompactMicButton(
              muted = activeRoom.micMuted,
              onClick = { onIntent(TradeIntent.ToggleRoomMic) },
            )
          }
          TextButton({
            clearFocus()
            reviewing = false
          }) {
            Text("Edit")
          }
        }
      } else if (stage != TradeStage.REVIEW) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (quote != null && (venueOptions.isNotEmpty() || onSwitchVenue != null)) {
            TradeVenueHeaderChip(
              venueName = currentVenue.displayName,
              status = activeVenueStatus,
              canSwitch = venueOptions.size > 1 && onSwitchVenue != null,
              onClick = { showVenuePicker = true },
            )
          }

          when {
            stage == TradeStage.MARKET && activeRoom != null -> {
              val participants =
                activeRoom.participants.ifEmpty {
                  listOf(
                    RoomParticipant(activeRoom.participantId, activeRoom.participantId.hashCode()),
                  )
                }
              Row(
                Modifier.heightIn(min = 44.dp)
                  .clip(CircleShape)
                  .clickable { showRoomSheet = true }
                  .padding(horizontal = 6.dp, vertical = 8.dp)
                  .semantics { contentDescription = "Manage live room" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                RoomLiveDot(activeRoom.connected)
                RoomAvatarStack(participants, activeSpeakerId = activeRoom.activeSpeakerId)
              }
            }
            stage == TradeStage.MARKET && activeElsewhere != null -> {
              Row(
                Modifier.heightIn(min = 40.dp)
                  .clip(CircleShape)
                  .clickable { showRoomSheet = true }
                  .padding(horizontal = 8.dp, vertical = 6.dp)
                  .semantics { contentDescription = "Manage live room" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                RoomLiveDot(activeElsewhere.connected)
                Text(
                  activeElsewhere.marketSymbol ?: "Live room",
                  style = MaterialTheme.typography.labelSmall,
                  color = FlareColors.TextPrimary,
                  maxLines = 1,
                )
              }
            }
            stage != TradeStage.MARKET && activeRoom != null -> {
              CompactMicButton(
                muted = activeRoom.micMuted,
                onClick = { onIntent(TradeIntent.ToggleRoomMic) },
              )
            }
            else -> {
              IconButton(
                onClick = { showRoomSheet = true },
                modifier =
                  Modifier.size(44.dp).semantics { contentDescription = "Start or join live room" },
              ) {
                Icon(FlareIcons.Room, null, tint = FlareColors.TextPrimary)
              }
            }
          }
        }
      }
    }
    if (quote == null) {
      if (state.error != null) EmptyState("Market data unavailable", "")
      else
        TradeScreenSkeleton(
          modifier = Modifier.semantics { contentDescription = "Loading market data" },
          chartStyle = state.chartStyle,
        )
      return@Column
    }
    TradeSurfaceLayout(
      stage = stage,
      modifier = Modifier.weight(1f),
      naturalBodyHeight = {
        naturalHeights.getValue(currentStage.value).intValue.let {
          if (it > 0) it + bodyInsetPx else 0
        }
      },
      pullOffset = { pullToReturn.offset },
      context = {
        // The chart takes the same pull as the form, so stepping back works from anywhere above the
        // button.
        Box(
          Modifier.fillMaxSize()
            .draggable(
              state = rememberDraggableState { pullToReturn.dragBy(it) },
              orientation = Orientation.Vertical,
              enabled = stage != TradeStage.MARKET && !state.orderBusy,
              onDragStopped = { velocity -> pullToReturn.dragStopped(velocity) },
            ),
        ) {
          val draftOverlay =
            if (stage == TradeStage.EDIT) {
              val est = state.orderEstimate(side)
              DraftOrderOverlay(
                entryPrice = est?.entryPrice ?: state.entryPrice(side)?.toDoubleOrNull(),
                takeProfitPrice =
                  if (quote.market.kind == MarketKind.SPOT) null
                  else state.takeProfitInput.toDoubleOrNull(),
                stopLossPrice =
                  if (quote.market.kind == MarketKind.SPOT) null
                  else state.stopLossInput.toDoubleOrNull(),
                estLiquidationPrice = est?.estLiquidationPrice,
                isLong = side == OrderSide.BUY,
              )
            } else null
          MarketContext(
            state = state,
            stage = stage,
            window = chartWindow,
            draftOverlay = draftOverlay,
            onReachHistoryStart = { onIntent(TradeIntent.LoadOlderCandles) },
            onViewportChanged = { rightTimeMs, visibleCandles, isUserGesture ->
              onIntent(
                TradeIntent.LocalChartViewportChanged(rightTimeMs, visibleCandles, isUserGesture),
              )
            },
            onEnterRoomDrawingEdit = { onIntent(TradeIntent.SetRoomDrawingEdit(true)) },
            onDrawingLockedHint = { onIntent(TradeIntent.RoomDrawingLockedHint) },
            onCloseRoomDrawingEdit = { onIntent(TradeIntent.SetRoomDrawingEdit(false)) },
            onSelectRoomDrawTool = { onIntent(TradeIntent.SelectRoomDrawTool(it)) },
            onBeginRoomDrawingDrag = { id, snapshot ->
              onIntent(TradeIntent.BeginRoomDrawingDrag(id, snapshot))
            },
            onEndRoomDrawingDrag = { id, finalDrawing, deleted ->
              onIntent(TradeIntent.EndRoomDrawingDrag(id, finalDrawing, deleted))
            },
            onUpsertRoomDrawing = { onIntent(TradeIntent.UpsertRoomDrawing(it)) },
            onUndoRoomDrawing = { onIntent(TradeIntent.UndoRoomDrawing) },
            onUndoRecentDelete = { onIntent(TradeIntent.UndoRecentRoomDelete) },
            onRemoveRoomDrawing = { onIntent(TradeIntent.RemoveRoomDrawing(it)) },
            onFollowPresenter = { onIntent(TradeIntent.FollowRoomPresenter) },
            onJumpToTime = { onIntent(TradeIntent.JumpRoomChartToTime(it)) },
            onUsePositionSetup = { setup ->
              if (isGuestMode) {
                onOpenSetup()
              } else {
                onIntent(TradeIntent.ApplyPositionSetup(setup))
                side = if (setup.isLong) OrderSide.BUY else OrderSide.SELL
                exitsOpen = quote.market.kind != MarketKind.SPOT
                trading = true
              }
            },
            onSharePositionSetup = { setup ->
              val symbol = quote.market.symbol
              val entryText = formatPrice(setup.entryPrice)
              val targetText = formatPrice(setup.targetPrice)
              val stopText = formatPrice(setup.stopPrice)
              val rrText =
                setup.riskRewardRatio?.let { ratio -> "1:${formatQuantity(ratio, 2)}" } ?: "—"
              val creator =
                state.room?.participants?.firstOrNull { it.id == setup.authorId }?.displayName
                  ?: state.room?.selfDisplayName
              val roomCode = state.room?.roomId
              val png =
                renderSetupSnapshotPng(
                  symbol = symbol,
                  isLong = setup.isLong,
                  entryPrice = entryText,
                  targetPrice = targetText,
                  stopPrice = stopText,
                  rrLabel = rrText,
                  creatorName = creator,
                  roomCode = roomCode,
                )
              val sideLabel = if (setup.isLong) "Long" else "Short"
              val shareText = buildString {
                append(
                  "$symbol $sideLabel setup · Entry $entryText · Target $targetText · Stop $stopText · R:R $rrText",
                )
                if (!roomCode.isNullOrBlank()) {
                  append("\nJoin room: ")
                  append(formatRoomInviteUrl(roomCode, roomBaseUrl, venueId = currentVenueId))
                }
              }
              sharer.shareImage(
                subject = "$symbol setup",
                text = shareText,
                pngBytes = png,
                fileName = "flare-setup-${symbol.lowercase()}.png",
              )
            },
            onCreateAlertAtPrice = { price ->
              alertPrefillPrice = price
              showAlertsSheet = true
            },
            onConfirmPositionEdit = { edit ->
              when (val line = edit.line) {
                is ChartEditableLine.PositionTp ->
                  onIntent(
                    TradeIntent.UpdatePositionTpSlFromChart(
                      takeProfit = edit.newPrice,
                      stopLoss = null,
                    ),
                  )
                is ChartEditableLine.PositionSl ->
                  onIntent(
                    TradeIntent.UpdatePositionTpSlFromChart(
                      takeProfit = null,
                      stopLoss = edit.newPrice,
                    ),
                  )
                is ChartEditableLine.LimitOrderLine ->
                  onIntent(TradeIntent.ReplaceLimitOrderFromChart(line.order, edit.newPrice))
              }
            },
            onDismissPositionNotice = { onIntent(TradeIntent.ClearChartPositionNotice) },
            onMoveRoomLaserPointer = { timeMs, price ->
              onIntent(TradeIntent.MoveRoomLaserPointer(timeMs, price))
            },
            onSendRoomReaction = { kind, drawingId ->
              onIntent(TradeIntent.SendRoomReaction(kind, drawingId))
            },
          ) {
            onIntent(TradeIntent.SelectChartStyle(state.chartStyle.flipped()))
          }
        }
      },
      body = {
        Crossfade(
          stage,
          Modifier.nestedScroll(pullToReturn.connection)
            .draggable(
              state = rememberDraggableState { swipeBack.dragBy(it) },
              orientation = Orientation.Horizontal,
              enabled = stage == TradeStage.REVIEW || stage == TradeStage.FAILURE,
              onDragStopped = { velocity -> swipeBack.dragStopped(velocity) },
            )
            .graphicsLayer { translationX = swipeBack.offset },
          animationSpec = tween(180),
          label = "tradeContent",
        ) { displayed ->
          // Trading stages space their own groups from the top, so they only need the bottom inset.
          val topInset = if (displayed == TradeStage.MARKET) 16.dp else 0.dp
          CompositionLocalProvider(
            LocalGroupsNaturalHeight provides naturalHeights.getValue(displayed),
          ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
              val editorHeight = maxHeight - 24.dp
              Column(
                Modifier.fillMaxSize()
                  .verticalScroll(
                    when (displayed) {
                      TradeStage.MARKET -> marketScroll
                      TradeStage.EDIT -> editorScroll
                      else -> reviewScroll
                    },
                  )
                  .padding(horizontal = 24.dp)
                  .padding(top = topInset, bottom = 24.dp),
              ) {
                when (displayed) {
                  TradeStage.MARKET -> {
                    // One line of chart controls, so market stats show without scrolling.
                    Row(
                      Modifier.fillMaxWidth().heightIn(min = 48.dp),
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      // Captures the style alone, so the toggle skips price ticks.
                      val chartStyle = state.chartStyle
                      ChartStyleToggle(
                        chartStyle,
                        { onIntent(TradeIntent.SelectChartStyle(chartStyle.flipped())) },
                      )
                      ChartTimeframeButton(state.timeframe, { showTimeframes = true })
                      Spacer(Modifier.weight(1f))
                      IndicatorChip(
                        "RSI",
                        state.showRsi,
                        FlareColors.IndicatorCyan,
                        { onIntent(TradeIntent.ToggleRsi) },
                      )
                      IndicatorChip(
                        "MACD",
                        state.showMacd,
                        FlareColors.IndicatorOrange,
                        { onIntent(TradeIntent.ToggleMacd) },
                      )
                      Box(
                        modifier =
                          Modifier.size(34.dp)
                            .clip(CircleShape)
                            .background(
                              if (state.marketAlerts.any { it.enabled }) FlareColors.Elevated
                              else Color.Transparent,
                            )
                            .border(
                              1.dp,
                              if (state.marketAlerts.any { it.enabled })
                                FlareColors.IndicatorOrange.copy(alpha = 0.55f)
                              else FlareColors.BorderDefault,
                              CircleShape,
                            )
                            .clickable {
                              alertPrefillPrice = null
                              showAlertsSheet = true
                            }
                            .semantics { contentDescription = "Price alerts" },
                        contentAlignment = Alignment.Center,
                      ) {
                        Icon(
                          FlareIcons.Bell,
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                          tint =
                            if (state.marketAlerts.any { it.enabled }) FlareColors.IndicatorOrange
                            else FlareColors.TextSecondary,
                        )
                      }
                    }
                    activeAlertBanner?.let { banner ->
                      ActionNotice(
                        "${banner.symbol} crossed ${if (banner.direction.equals("ABOVE", true)) "above" else "below"} ${formatPrice(banner.targetPrice)}",
                        Modifier.padding(top = 8.dp).clickable { onDismissAlertBanner() },
                        NoticeTone.INFO,
                      )
                    }
                    recentRoomRecap?.let { recap ->
                      val dur = recap.durationSeconds ?: 0L
                      val mins = (dur / 60L).coerceAtLeast(0L)
                      val secs = dur % 60L
                      val durText = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
                      Row(
                        Modifier.fillMaxWidth()
                          .padding(top = 8.dp)
                          .clip(CircleShape)
                          .background(FlareColors.Surface)
                          .border(1.dp, FlareColors.BorderDefault, CircleShape)
                          .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                      ) {
                        Text(
                          "Room recap · ${recap.symbol} ($durText)",
                          Modifier.weight(1f),
                          style = MaterialTheme.typography.labelSmall,
                          color = FlareColors.TextPrimary,
                          maxLines = 1,
                        )
                        Text(
                          "Share",
                          style = MaterialTheme.typography.labelSmall,
                          color = FlareColors.Positive,
                          modifier =
                            Modifier.clickable {
                              val png =
                                renderRecapSnapshotPng(
                                  eyebrow = "FLARE ROOM RECAP",
                                  symbol = recap.symbol,
                                  badge = "ROOM ${recap.roomCode.orEmpty()}",
                                  isPositive = true,
                                  headline = durText,
                                  metrics =
                                    listOf(
                                      "Participants" to "${recap.participantCount ?: 1}",
                                      "Drawings" to "${recap.drawingCount ?: 0}",
                                      "Market" to recap.symbol,
                                    ),
                                  footer =
                                    recap.roomCode?.let { "live.mcxross.xyz/r/$it" }
                                      ?: "live.mcxross.xyz",
                                )
                              sharer.shareImage(
                                subject = "${recap.symbol} live room recap",
                                text =
                                  "${recap.symbol} room recap · ${recap.participantCount ?: 1} members · ${recap.drawingCount ?: 0} drawings · $durText",
                                pngBytes = png,
                                fileName = "flare-room-recap-${recap.symbol.lowercase()}.png",
                              )
                              onDismissRoomRecap()
                            },
                        )
                        Icon(
                          FlareIcons.Close,
                          contentDescription = "Dismiss recap",
                          modifier = Modifier.size(14.dp).clickable { onDismissRoomRecap() },
                          tint = FlareColors.TextSecondary,
                        )
                      }
                    }
                    FlareIndicators(
                      state.candles,
                      chartWindow,
                      state.showRsi,
                      state.showMacd,
                    )
                    val stateError = state.error
                    if (stateError != null && !state.stale)
                      ActionNotice(stateError, Modifier.padding(top = 16.dp), NoticeTone.ALERT)
                    // An order that failed after its receipt was dismissed says so here, once.
                    state.orderError?.let {
                      ActionNotice(it, Modifier.padding(top = 16.dp), NoticeTone.ALERT)
                    }
                    onOpenStrategies?.let { open ->
                      ActionRow(
                        "Strategies",
                        "Independent signals · optional Jev confluence",
                        onClick = open,
                      )
                    }
                    MarketInformation(state, showBook, { showBook = !showBook })
                  }
                  TradeStage.EDIT ->
                    OrderEditor(
                      state,
                      side,
                      { side = it },
                      onIntent,
                      exitsOpen,
                      { exitsOpen = it },
                      editorHeight,
                    )
                  TradeStage.REVIEW -> OrderReviewStatus(state, side, editorHeight)
                  TradeStage.FAILURE ->
                    OrderFailure(state, side, editorHeight) {
                      clearFocus()
                      reviewing = false
                    }
                  TradeStage.RESULT -> {
                    val explorer = LocalTransactionExplorer.current
                    val browser = LocalUriHandler.current
                    // The link appears once the network has the transaction to show.
                    val committed = state.transaction as? ActionState.Committed
                    OrderResult(
                      state,
                      side,
                      editorHeight,
                      onShareRecap =
                        if (committed != null) {
                          {
                            val recap = state.lastCommittedRecap
                            val est = state.orderEstimate(side)
                            val entryVal = recap?.entryPrice ?: est?.entryPrice ?: quote.markPrice
                            val sideBadge = buildString {
                              append(if (side == OrderSide.BUY) "LONG" else "SHORT")
                              if (quote.market.kind != MarketKind.SPOT) {
                                append(" ${state.leverage}×")
                              }
                            }
                            val metrics = buildList {
                              add("Entry" to formatPrice(entryVal))
                              recap
                                ?.sizeLabel
                                ?.takeIf { it.isNotBlank() }
                                ?.let {
                                  add("Size" to it)
                                }
                              est?.profit?.let { add("Target" to formatSignedBalance(it)) }
                              est?.loss?.let { add("Stop risk" to formatSignedBalance(it)) }
                            }
                            val png =
                              renderRecapSnapshotPng(
                                eyebrow = "FLARE EXECUTION",
                                symbol = quote.market.symbol,
                                badge = sideBadge,
                                isPositive = side == OrderSide.BUY,
                                headline = formatPrice(entryVal),
                                metrics = metrics,
                                footer =
                                  state.room?.roomId?.let { "live.mcxross.xyz/r/$it" }
                                    ?: "flare.mcxross.xyz",
                              )
                            sharer.shareImage(
                              subject = "${quote.market.symbol} trade recap",
                              text = "${quote.market.symbol} $sideBadge @ ${formatPrice(entryVal)}",
                              pngBytes = png,
                              fileName = "flare-trade-${quote.market.symbol.lowercase()}.png",
                            )
                          }
                        } else null,
                      onOpenActivity =
                        onOpenActivity?.let { open ->
                          {
                            returnToMarket()
                            open()
                          }
                        },
                      onViewTransaction =
                        committed
                          ?.let { explorer.url(it.reference) }
                          ?.let { url ->
                            { runCatching { browser.openUri(url) } }
                          },
                    )
                  }
                }
              }
            }
          }
        }
      },
      action = {
        val inputError = state.orderInputError(side)
        val actionsUnavailable = state.capabilities.unavailableReason(ActionKind.TRADING)
        val twapUnavailable =
          state.capabilities.unavailableReason(ActionKind.TWAP)?.takeIf {
            state.orderType == OrderType.TWAP && stage == TradeStage.EDIT
          }
        // A wallet that isn't ready for this venue lets the user compose freely, then routes to
        // intelligent venue setup the moment they tap "Review order".
        val setupNeed = state.setupNeed?.takeIf { actionsUnavailable == it.reason }
        val needsAccountSetup = setupNeed != null || state.tradingKeyAddress == null
        val finishSetup = LocalFinishSetup.current
        val enabled =
          if (stage == TradeStage.REVIEW && state.orderFeesNeedRetry)
            !state.orderBusy && !state.feeReviewLoading
          else
            when (stage) {
              TradeStage.MARKET ->
                if (isGuestMode) true
                else needsAccountSetup || (!state.orderBusy && actionsUnavailable == null)
              TradeStage.RESULT -> !state.orderBusy
              TradeStage.EDIT ->
                if (needsAccountSetup) {
                  !state.orderBusy && twapUnavailable == null
                } else {
                  state.tradingEnabled &&
                    inputError == null &&
                    state.sizeInput.isNotBlank() &&
                    twapUnavailable == null &&
                    !state.orderBusy &&
                    !state.feeReviewLoading &&
                    (state.orderType != OrderType.LIMIT || state.limitPriceInput.isNotBlank())
                }
              else ->
                state.tradingEnabled &&
                  inputError == null &&
                  state.sizeInput.isNotBlank() &&
                  twapUnavailable == null &&
                  !state.orderBusy &&
                  !state.feeReviewLoading &&
                  (state.orderType != OrderType.LIMIT || state.limitPriceInput.isNotBlank())
            }
        // Once the order settles its fee is reviewed quietly, so the review opens with it ready.
        val prefetch = stage == TradeStage.EDIT && enabled && !needsAccountSetup
        LaunchedEffect(
          prefetch,
          side,
          state.sizeInput,
          state.limitPriceInput,
          state.orderType,
          state.leverage,
          state.takeProfitInput,
          state.stopLossInput,
          state.twapDurationMinutesInput,
          state.twapFrequencyMinutesInput,
        ) {
          if (prefetch) {
            delay(FEE_PREFETCH_DELAY_MS)
            onIntent(TradeIntent.PrefetchOrderFees(side))
          }
        }
        Column(Modifier.fillMaxWidth().background(FlareColors.Canvas)) {
          HorizontalDivider(color = FlareColors.BorderSubtle)
          val notice =
            if (isGuestMode && stage == TradeStage.MARKET) null
            else if (stage == TradeStage.MARKET) {
              if (needsAccountSetup) null else actionsUnavailable
            } else twapUnavailable
          if (notice != null) {
            Text(
              notice,
              Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
              color = FlareColors.TextSecondary,
              style = MaterialTheme.typography.bodySmall,
            )
          }
          val actionLabel =
            when (stage) {
              TradeStage.MARKET ->
                when {
                  isGuestMode -> "Set up wallet to trade"
                  else -> "Trade ${quote.market.symbol}"
                }
              TradeStage.EDIT -> "Review order"
              TradeStage.REVIEW ->
                when {
                  state.orderBusy -> "Placing your order…"
                  state.orderFeesNeedRetry -> "Retry"
                  else -> "Confirm ${if (side == OrderSide.BUY) "buy" else "sell"}"
                }
              TradeStage.RESULT -> "Done"
              TradeStage.FAILURE -> "Review order"
            }
          val onActionClick = {
            clearFocus()
            when (stage) {
              TradeStage.MARKET ->
                when {
                  isGuestMode -> onOpenSetup()
                  else -> trading = true
                }
              TradeStage.EDIT -> {
                if (setupNeed != null) {
                  finishSetup(setupNeed)
                } else if (state.tradingKeyAddress == null) {
                  onOpenSetup()
                } else {
                  reviewing = true
                  onIntent(TradeIntent.PrepareOrderFees(side))
                }
              }
              TradeStage.REVIEW ->
                onIntent(
                  if (!state.feeReviewPrepared || state.orderFeesNeedRetry)
                    TradeIntent.PrepareOrderFees(side)
                  else TradeIntent.Submit(side),
                )
              TradeStage.RESULT -> returnToMarket()
              TradeStage.FAILURE -> onIntent(TradeIntent.PrepareOrderFees(side))
            }
          }
          val room = state.room
          if (stage == TradeStage.MARKET && room != null) {
            RoomTradeCompoundButton(
              text = actionLabel,
              micMuted = room.micMuted,
              onToggleMic = { onIntent(TradeIntent.ToggleRoomMic) },
              onTradeClick = onActionClick,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
              enabled = enabled,
              working = state.orderBusy,
            )
          } else {
            FlareButton(
              actionLabel,
              onActionClick,
              Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
              enabled = enabled,
              working = state.orderBusy,
            )
          }
        }
      },
    )
  }
  if (showVenuePicker && venueOptions.isNotEmpty() && onSwitchVenue != null) {
    TradeVenuePickerSheet(
      symbol = quote?.market?.symbol ?: "Market",
      options = venueOptions,
      onSelect = { option ->
        showVenuePicker = false
        onSwitchVenue(option)
      },
      onDismiss = { showVenuePicker = false },
    )
  }
  if (showTimeframes) {
    ChartTimeframeSheet(
      state.timeframe,
      onSelect = {
        onIntent(TradeIntent.SelectTimeframe(it))
        showTimeframes = false
      },
      onDismiss = { showTimeframes = false },
    )
  }
  if (showAlertsSheet && quote != null) {
    PriceAlertsSheet(
      currentMarketId = quote.market.id,
      symbol = quote.market.symbol,
      markPrice = quote.markPrice,
      priceDecimals = quote.market.priceDecimals,
      initialPrice = alertPrefillPrice,
      inLiveRoom = state.room != null,
      alerts = state.marketAlerts,
      activeAlerts = state.activeAlerts,
      maxActiveAlerts = state.maxActiveAlerts,
      alertBusy = state.alertBusy,
      alertError = state.alertError,
      alertCreatedSeq = state.alertCreatedSeq,
      onClearError = { onIntent(TradeIntent.ClearAlertError) },
      onCreateAlert = { targetPrice, notifyRoom ->
        onIntent(TradeIntent.CreatePriceAlert(targetPrice, notifyRoom))
      },
      onDeleteAlert = { alertId -> onIntent(TradeIntent.DeletePriceAlert(alertId)) },
      onDismiss = {
        onIntent(TradeIntent.ClearAlertError)
        showAlertsSheet = false
        alertPrefillPrice = null
      },
    )
  }
  if (showRoomSheet) {
    TradeRoomSheet(
      room = state.room,
      activeRoomElsewhere = state.activeRoomElsewhere,
      marketSymbol = quote?.market?.symbol ?: "market",
      isSpot = quote?.market?.kind == MarketKind.SPOT,
      roomBaseUrl = roomBaseUrl,
      currentVenueId = currentVenueId,
      roomBusy = state.roomBusy,
      roomError = state.roomError,
      onStartRoom = {
        autoDismissOnJoin = false
        onIntent(TradeIntent.StartRoom)
      },
      onJoinRoom = { codeOrLink ->
        autoDismissOnJoin = true
        onIntent(TradeIntent.JoinRoom(codeOrLink))
      },
      onLeaveRoom = {
        autoDismissOnJoin = false
        showRoomSheet = false
        onIntent(TradeIntent.LeaveRoom)
      },
      onEndRoomForEveryone = {
        autoDismissOnJoin = false
        showRoomSheet = false
        onIntent(TradeIntent.EndRoomForEveryone)
      },
      onReturnToActiveRoom = {
        showRoomSheet = false
        state.activeRoomElsewhere?.marketId?.let { targetMarket ->
          onIntent(TradeIntent.SelectMarket(targetMarket))
        }
      },
      onMoveRoomHere = {
        showRoomSheet = false
        onIntent(TradeIntent.SwitchRoomToCurrentMarket)
      },
      onSetPresenter = { onIntent(TradeIntent.SetRoomPresenter(it)) },
      onFollowPresenter = {
        showRoomSheet = false
        onIntent(TradeIntent.FollowRoomPresenter)
      },
      onSetHostOnlyDraw = { onIntent(TradeIntent.SetRoomHostOnlyDraw(it)) },
      onSetRoomLocked = { onIntent(TradeIntent.SetRoomLocked(it)) },
      onClearDrawings = { onIntent(TradeIntent.ClearRoomDrawings) },
      onMuteParticipant = { onIntent(TradeIntent.MuteRoomParticipant(it)) },
      onKickParticipant = { onIntent(TradeIntent.KickRoomParticipant(it)) },
      onUpdateDisplayName = { onIntent(TradeIntent.UpdateRoomDisplayName(it)) },
      onSetSharePosition = { onIntent(TradeIntent.SetRoomSharePosition(it)) },
      onSetHidePositionSize = { onIntent(TradeIntent.SetRoomHidePositionSize(it)) },
      onSelectAudioDevice = { onIntent(TradeIntent.SelectRoomAudioDevice(it)) },
      onClearError = { onIntent(TradeIntent.ClearRoomError) },
      onDismiss = {
        autoDismissOnJoin = false
        onIntent(TradeIntent.ClearRoomError)
        showRoomSheet = false
      },
    )
  }
}

@Composable
private fun CompactMicButton(
  muted: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .size(36.dp)
        .clip(CircleShape)
        .background(if (muted) FlareColors.Elevated else FlareColors.Positive)
        .then(
          if (muted) Modifier.border(1.dp, FlareColors.BorderDefault, CircleShape) else Modifier,
        )
        .clickable(onClick = onClick)
        .semantics { contentDescription = if (muted) "Unmute microphone" else "Mute microphone" },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      if (muted) FlareIcons.MicOff else FlareIcons.Mic,
      contentDescription = null,
      modifier = Modifier.size(16.dp),
      tint = if (muted) FlareColors.TextPrimary else Color.Black,
    )
  }
}

@Composable
private fun MarketInformation(state: TradeUiState, showBook: Boolean, onToggleBook: () -> Unit) {
  val quote = state.quote ?: return
  val isSpot = quote.market.kind == MarketKind.SPOT
  SectionLabel("Market stats")
  if (isSpot) {
    DetailRow("24h volume", formatCompact(quote.volume24h))
    DetailRow("Base asset", quote.market.symbol)
    DetailRow("Quote asset", quote.market.displayName.substringAfter('/', "USDC").trim())
  } else {
    DetailRow("24h volume", formatCompact(quote.volume24h))
    DetailRow("Open interest", formatCompact(quote.openInterest))
    DetailRow(
      "Funding rate",
      quote.fundingRateBps?.let {
        "${formatQuantity(it / 100.0, 4)}%"
      } ?: "—",
    )
    DetailRow("Maximum leverage", "${quote.market.maxLeverage}×")
  }
  TextButton(onToggleBook, Modifier.fillMaxWidth().padding(top = 12.dp)) {
    Text(if (showBook) "Hide order book" else "Order book & recent trades")
  }
  if (showBook) {
    Text(
      if (state.marketDetails.stale || state.marketDetails.orderBook == null) {
        "Order book unavailable"
      } else {
        "Live order book · best bid ${state.marketDetails.orderBook?.bestBid?.toDoubleOrNull()?.let(::formatPrice) ?: "—"} · best ask ${state.marketDetails.orderBook?.bestAsk?.toDoubleOrNull()?.let(::formatPrice) ?: "—"}"
      },
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      OrderBookSide(
        label = "Bids",
        levels = state.marketDetails.orderBook?.bids.orEmpty().take(5),
        modifier = Modifier.weight(1f),
      )
      OrderBookSide(
        label = "Asks",
        levels = state.marketDetails.orderBook?.asks.orEmpty().take(5),
        modifier = Modifier.weight(1f),
      )
    }
    Text(
      "Recent trades",
      modifier = Modifier.padding(top = 20.dp),
      style = MaterialTheme.typography.labelMedium,
    )
    if (state.marketDetails.recentTrades.isEmpty()) {
      Text(
        "No recent trades",
        modifier = Modifier.padding(top = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall,
      )
    } else {
      state.marketDetails.recentTrades.take(8).forEach { trade ->
        RecentTradeRow(trade)
      }
    }
  }
}

@Composable
private fun RecentTradeRow(trade: MarketTrade) {
  val isBuy = trade.isBuy
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      if (isBuy) "B · Buy" else "S · Sell",
      modifier = Modifier.weight(1f),
      color = if (isBuy) FlareColors.Positive else FlareColors.Negative,
      style = MaterialTheme.typography.labelSmall,
    )
    Text(
      formatPrice(trade.price),
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.labelSmall,
    )
    Text(
      formatQuantity(trade.size),
      modifier = Modifier.weight(1f),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.labelSmall,
    )
  }
}

@Composable
private fun OrderBookSide(
  label: String,
  levels: List<OrderBookLevel>,
  modifier: Modifier = Modifier,
) {
  Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Row(
      Modifier.fillMaxWidth().padding(top = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("Price", style = MaterialTheme.typography.labelSmall, color = FlareColors.TextSecondary)
      Text("Size", style = MaterialTheme.typography.labelSmall, color = FlareColors.TextSecondary)
    }
    levels.forEach { level ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          level.price.toDoubleOrNull()?.let(::formatPrice) ?: "—",
          style = MaterialTheme.typography.labelSmall,
        )
        Text(
          level.size.toDoubleOrNull()?.let { formatQuantity(it) } ?: "—",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
    if (levels.isEmpty()) {
      Text(
        "—",
        modifier = Modifier.padding(top = 6.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** How long an edited order rests before its fee is reviewed in the background. */
private const val FEE_PREFETCH_DELAY_MS = 500L
