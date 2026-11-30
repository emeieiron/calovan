package xyz.mcxross.flare.feature.trade

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.ChartRepository
import xyz.mcxross.flare.data.CreatePriceAlertResult
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.LiveCandles
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.data.caughtUpWith
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.data.gatedBy
import xyz.mcxross.flare.data.mergeCandles
import xyz.mcxross.flare.data.withLiveCandle
import xyz.mcxross.flare.design.actionFailure
import xyz.mcxross.flare.design.lateActionFailure
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.store.SessionRecapDao
import xyz.mcxross.flare.store.SessionRecapEntity
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.flare.venue.model.TradingFees

enum class ChartStyle {
  LINE,
  CANDLESTICK,
}

fun ChartStyle.flipped(): ChartStyle =
  if (this == ChartStyle.LINE) ChartStyle.CANDLESTICK else ChartStyle.LINE

data class TradeUiState(
  /** What the venue supports; the ticket hides the rest. */
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  /** What the wallet still needs when its setup was left for later; its actions wait meanwhile. */
  val setupNeed: SetupNeed? = null,
  val quote: MarketQuote? = null,
  val timeframe: ChartTimeframe = ChartTimeframe.Default,
  val chartStyle: ChartStyle = ChartStyle.LINE,
  val showRsi: Boolean = false,
  val showMacd: Boolean = false,
  val candles: List<Candle> = emptyList(),
  val chartLoading: Boolean = false,
  val stale: Boolean = true,
  val quoteUpdatedAtMs: Long? = null,
  val error: String? = null,
  val tradingEnabled: Boolean = false,
  val marketDetails: MarketDetails = MarketDetails(),
  val orderType: OrderType = OrderType.MARKET,
  val sizeInput: String = "",
  val limitPriceInput: String = "",
  val takeProfitInput: String = "",
  val stopLossInput: String = "",
  val leverage: Int = 1,
  val positionLeverage: Int? = null,
  val positionIsolated: Boolean? = null,
  /** The open position's signed size in this market, negative for a short; null with none. */
  val positionSize: String? = null,
  val leverageTransaction: ActionState? = null,
  val slippageBps: Int = 50,
  val orderBusy: Boolean = false,
  val feeReview: OrderFeeReview? = null,
  val feeReviewPrepared: Boolean = false,
  val feeReviewLoading: Boolean = false,
  val feeReviewError: String? = null,
  val entryNetworkFee: NetworkFee? = null,
  val orderError: String? = null,
  val transaction: ActionState? = null,
  val tradingKeyAddress: String? = null,
  val tradingAccountAddress: String? = null,
  val lastSide: OrderSide? = null,
  val quoteBalance: Double? = null,
  val baseBalance: Double? = null,
  val fees: TradingFees? = null,
  val builderAddress: String? = null,
  val builderFeeBps: Int? = null,
  val builderApproved: Boolean = false,
  val spotBuilderFeeBps: Int? = null,
  val spotBuilderApproved: Boolean = false,
  val twapDurationMinutesInput: String = "60",
  val twapFrequencyMinutesInput: String = "1",
  val showsNetworkFees: Boolean = true,
  val feeToken: String = "",
  val room: TradeRoomState? = null,
  val activeRoomElsewhere: TradeRoomState? = null,
  val roomBusy: Boolean = false,
  val roomError: String? = null,
  val roomViewportSyncTarget: RoomViewportSyncTarget? = null,
  val appliedSetupBasisNote: String? = null,
  val activePosition: Position? = null,
  val marketOpenOrders: List<OpenOrder> = emptyList(),
  val marketAlerts: List<PriceAlertEntity> = emptyList(),
  val activeAlerts: List<PriceAlertEntity> = emptyList(),
  val maxActiveAlerts: Int = FlareRuntimeConfig.DEFAULT_MAX_ACTIVE_ALERTS,
  val alertBusy: Boolean = false,
  val alertError: String? = null,
  val alertCreatedSeq: Long = 0L,
  val chartPositionBusy: Boolean = false,
  val chartPositionNotice: String? = null,
  val lastCommittedRecap: SessionRecapEntity? = null,
) {
  /** The order is on its way or landed: its receipt shows while it settles. */
  val orderSent: Boolean
    get() = transaction is ActionState.Pending || transaction is ActionState.Committed

  val orderFeePaymentBlocked: Boolean
    get() = feeReview?.isPaymentBlocked == true

  val orderFeesNeedRetry: Boolean
    get() = orderFeePaymentBlocked || feeReviewError != null

  val orderFeePaymentError: String?
    get() = feeReview?.paymentError(feeToken)

  /** The fee estimate retained on a definite sponsorship rejection. */
  val selfPayEstimate: ULong?
    get() = if (showsNetworkFees) (transaction as? ActionState.Failed)?.selfPay?.estimate else null

  fun availableDisplay(side: OrderSide): String? {
    val isSpot = quote?.market?.kind == MarketKind.SPOT
    return if (isSpot) {
      if (side == OrderSide.BUY) {
        quoteBalance?.let { formatBalance(it) }
      } else {
        val symbol = quote?.market?.symbol.orEmpty()
        baseBalance?.let { "${formatTokenBalance(it)} $symbol".trim() }
      }
    } else {
      quoteBalance?.let { formatBalance(it) }
    }
  }
}

sealed interface TradeIntent {
  data class SelectMarket(val marketAddress: String?) : TradeIntent

  data class SelectTimeframe(val timeframe: ChartTimeframe) : TradeIntent

  /** The chart has panned close to its oldest loaded candle. */
  data object LoadOlderCandles : TradeIntent

  data class SelectChartStyle(val style: ChartStyle) : TradeIntent

  data object ToggleRsi : TradeIntent

  data object ToggleMacd : TradeIntent

  data class SetOrderType(val type: OrderType) : TradeIntent

  data class SetSize(val value: String) : TradeIntent

  data class SetLimitPrice(val value: String) : TradeIntent

  data class SetTakeProfit(val value: String) : TradeIntent

  data class SetStopLoss(val value: String) : TradeIntent

  data class SetLeverage(val value: Int) : TradeIntent

  data class SetTwapDurationMinutes(val value: String) : TradeIntent

  data class SetTwapFrequencyMinutes(val value: String) : TradeIntent

  data class PrepareOrderFees(val side: OrderSide) : TradeIntent

  /** Reviews the fee quietly while the order is edited, so its review opens ready. */
  data class PrefetchOrderFees(val side: OrderSide) : TradeIntent

  data class Submit(val side: OrderSide) : TradeIntent

  data object DismissOrderReceipt : TradeIntent

  data object ToggleRoomDrawingEdit : TradeIntent

  data class SetRoomDrawingEdit(val editing: Boolean) : TradeIntent

  data class SelectRoomDrawTool(val tool: ChartDrawTool) : TradeIntent

  data class BeginRoomDrawingDrag(
    val drawingId: String,
    val initialSnapshot: SyncedChartDrawing?,
  ) : TradeIntent

  data class EndRoomDrawingDrag(
    val drawingId: String,
    val finalDrawing: SyncedChartDrawing?,
    val deleted: Boolean,
  ) : TradeIntent

  data class UpsertRoomDrawing(
    val drawing: SyncedChartDrawing,
    val recordUndo: Boolean = false,
  ) : TradeIntent

  data class RemoveRoomDrawing(
    val drawingId: String,
    val showUndoPill: Boolean = true,
  ) : TradeIntent

  data object UndoRoomDrawing : TradeIntent

  data object UndoRecentRoomDelete : TradeIntent

  data class LocalChartViewportChanged(
    val rightTimeMs: Long,
    val visibleCandles: Double,
    val isUserGesture: Boolean,
  ) : TradeIntent

  data object FollowRoomPresenter : TradeIntent

  data class JumpRoomChartToTime(val timeMs: Long) : TradeIntent

  data class SetRoomPresenter(val participantId: String) : TradeIntent

  data class SetRoomHostOnlyDraw(val hostOnly: Boolean) : TradeIntent

  data class SetRoomLocked(val locked: Boolean) : TradeIntent

  data object ClearRoomDrawings : TradeIntent

  data class MuteRoomParticipant(val participantId: String) : TradeIntent

  data class KickRoomParticipant(val participantId: String) : TradeIntent

  data object SwitchRoomToCurrentMarket : TradeIntent

  data class UpdateRoomDisplayName(val displayName: String) : TradeIntent

  data class SetRoomSharePosition(val share: Boolean) : TradeIntent

  data class SetRoomHidePositionSize(val hideSize: Boolean) : TradeIntent

  data class SelectRoomAudioDevice(val deviceId: String) : TradeIntent

  data object RoomDrawingLockedHint : TradeIntent

  data object ClearRoomNotice : TradeIntent

  data class ApplyPositionSetup(val setup: SyncedChartDrawing.PositionSetup) : TradeIntent

  data object MatchSetupToMark : TradeIntent

  data class MoveRoomLaserPointer(val timeMs: Long?, val price: Double?) : TradeIntent

  data class SendRoomReaction(val kind: RoomReactionKind, val drawingId: String? = null) :
    TradeIntent

  data object ToggleRoomMic : TradeIntent

  data object StartRoom : TradeIntent

  data class JoinRoom(val codeOrLink: String) : TradeIntent

  data object LeaveRoom : TradeIntent

  data object EndRoomForEveryone : TradeIntent

  data object ClearRoomError : TradeIntent

  data class ApplyRiskUsd(val side: OrderSide, val riskUsd: Double) : TradeIntent

  data class ApplyRiskPercent(val side: OrderSide, val percent: Double) : TradeIntent

  data class UpdatePositionTpSlFromChart(val takeProfit: Double?, val stopLoss: Double?) :
    TradeIntent

  data class ReplaceLimitOrderFromChart(val order: OpenOrder, val newPrice: Double) : TradeIntent

  data object ClearChartPositionNotice : TradeIntent

  data class CreatePriceAlert(val targetPrice: Double, val notifyRoom: Boolean) : TradeIntent

  data class DeletePriceAlert(val alertId: String) : TradeIntent

  data object ClearAlertError : TradeIntent
}

class TradeViewModel(
  private val charts: ChartRepository,
  private val markets: MarketsRepository,
  private val marketDetails: MarketDetailsRepository,
  private val trading: TradingRepository,
  private val accounts: AccountRepository,
  private val wallets: WalletRepository,
  private val preferences: AppPreferences,
  venue: VenueDescriptor,
  private val activeRoom: ActiveRoomController? = null,
  private val setupGate: AccountSetupGate? = null,
  private val priceAlertMonitor: PriceAlertMonitor? = null,
  private val priceAlertDao: PriceAlertDao? = null,
  private val sessionRecapDao: SessionRecapDao? = null,
) : ViewModel() {
  private val capabilities = venue.capabilities
  private val localVenueId = venue.id
  private val localVenueDisplayName = venue.displayName
  private val usesTradingKey = venue.setup.enableTrading
  private val defaultBuilderAddress = venue.builderAddress
  private val mutableUiState =
    MutableStateFlow(
      TradeUiState(
        capabilities = capabilities,
        showsNetworkFees = venue.feePolicy.showsNetworkFees,
        feeToken = venue.chain.feeToken,
      ),
    )
  val uiState: StateFlow<TradeUiState> = mutableUiState.asStateFlow()

  private data class OrderInputIdentity(
    val account: String?,
    val marketId: String?,
    val request: OrderRequest,
    val leverage: Int,
    val positionLeverage: Int?,
    val isolated: Boolean?,
  )

  private fun TradeUiState.orderInputIdentity(side: OrderSide) =
    OrderInputIdentity(
      tradingAccountAddress,
      quote?.market?.id,
      orderInput(side),
      leverage,
      positionLeverage,
      positionIsolated ?: quote?.market?.isolatedOnly,
    )

  private var reviewedOrderInput: OrderInputIdentity? = null
  private var feeReviewJob: Job? = null
  private var feeReviewRevision = 0L
  /** The input the current or last fee review covers, and when that review finished. */
  private var feeReviewInput: OrderInputIdentity? = null
  private var feeReviewAtMs = 0L
  /** Each submission; an order sent and still settling never overwrites a later one. */
  private var orderAttempt = 0L
  private var dismissedAttempt = 0L
  private var feeReviewProfile: String? = null
  private var requestedMarket: String? = null
  private var chartJob: Job? = null
  private var olderCandlesJob: Job? = null
  /** The chart whose history is loaded. The live stream follows it while the chart is on screen. */
  private val loadedChart = MutableStateFlow<ChartKey?>(null)
  private var chartLoadedAtMs = 0L
  private var historyComplete = false
  private var baseBalanceJob: Job? = null
  private var lastBaseBalanceKey: String? = null
  private var feeAccount: String? = null
  private var lastPrefChartRange: String? = null

  init {
    setupGate?.let { gate ->
      viewModelScope.launch {
        gate.need.collect { need ->
          mutableUiState.update {
            it.copy(setupNeed = need, capabilities = capabilities.gatedBy(need))
          }
        }
      }
    }
    viewModelScope.launch {
      markets.catalog.collect { catalog ->
        val quote =
          requestedMarket?.let { address ->
            catalog.quotes.firstOrNull { it.market.id == address }
          } ?: catalog.quotes.firstOrNull()
        val changed = quote?.market?.id != mutableUiState.value.quote?.market?.id
        mutableUiState.update {
          it.copy(
            quote = quote,
            stale = catalog.stale,
            quoteUpdatedAtMs = catalog.updatedAtMs ?: it.quoteUpdatedAtMs,
            error = if (quote == null) catalog.error else it.error,
            leverage = if (changed) 1 else it.leverage,
          )
        }
        if (changed) {
          invalidateFeeReview()
          syncPositionLeverage()
          syncBalances()
          if (quote != null) loadCandles(quote, mutableUiState.value.timeframe)
        }
      }
    }
    viewModelScope.launch {
      wallets.profile.collect { profile ->
        val tradingKey = if (usesTradingKey) profile.apiWalletAddress else profile.ownerAddress
        if (mutableUiState.value.tradingKeyAddress != tradingKey) invalidateFeeReview()
        mutableUiState.update { state ->
          state.copy(tradingKeyAddress = tradingKey).withTradingEnabled()
        }
      }
    }
    viewModelScope.launch {
      marketDetails.details.collect { details ->
        mutableUiState.update { state -> state.copy(marketDetails = details).withTradingEnabled() }
      }
    }
    viewModelScope.launch {
      preferences.values.collect { values ->
        if (
          feeReviewProfile != values.activeProfileId ||
            mutableUiState.value.tradingAccountAddress != values.selectedSubaccount ||
            mutableUiState.value.slippageBps != values.slippageBps ||
            mutableUiState.value.builderAddress !=
              (values.builderAddress ?: defaultBuilderAddress) ||
            mutableUiState.value.builderFeeBps != values.builderFeeBps ||
            mutableUiState.value.builderApproved != values.builderApproved ||
            mutableUiState.value.spotBuilderFeeBps != values.spotBuilderFeeBps ||
            mutableUiState.value.spotBuilderApproved != values.spotBuilderApproved
        )
          invalidateFeeReview()
        feeReviewProfile = values.activeProfileId
        val timeframe =
          ChartTimeframe.entries.firstOrNull { it.name == values.chartRange }
            ?: ChartTimeframe.Default
        val chartStyle =
          ChartStyle.entries.firstOrNull { it.name == values.chartStyle } ?: ChartStyle.LINE
        val prefRangeChanged = lastPrefChartRange != values.chartRange
        lastPrefChartRange = values.chartRange
        val followingPresenter =
          mutableUiState.value.room?.let { !it.isPresenter && it.followingPresenter } == true
        val timeframeChanged =
          prefRangeChanged && !followingPresenter && timeframe != mutableUiState.value.timeframe
        mutableUiState.update {
          it.copy(
            timeframe = if (prefRangeChanged && !followingPresenter) timeframe else it.timeframe,
            chartStyle = chartStyle,
            showRsi = values.showRsi,
            showMacd = values.showMacd,
            slippageBps = values.slippageBps,
            tradingAccountAddress = values.selectedSubaccount,
            builderAddress = values.builderAddress ?: defaultBuilderAddress,
            builderFeeBps = values.builderFeeBps,
            builderApproved = values.builderApproved,
            spotBuilderFeeBps = values.spotBuilderFeeBps,
            spotBuilderApproved = values.spotBuilderApproved,
          )
        }
        if (timeframeChanged) mutableUiState.value.quote?.let { loadCandles(it, timeframe) }
      }
    }
    viewModelScope.launch {
      accounts.snapshot.collect {
        syncPositionLeverage()
        syncBalances(forceBase = true)
      }
    }
    priceAlertDao?.let { dao ->
      viewModelScope.launch {
        dao.observeAll().collect { allAlerts ->
          mutableUiState.update {
            it.copy(activeAlerts = allAlerts.filter { alert -> alert.enabled })
          }
        }
      }
      viewModelScope.launch {
        mutableUiState
          .map { it.quote?.market?.id }
          .distinctUntilChanged()
          .collectLatest { marketId ->
            if (marketId == null) {
              mutableUiState.update { it.copy(marketAlerts = emptyList()) }
            } else {
              dao.observeForMarket(marketId).collect { list ->
                mutableUiState.update { it.copy(marketAlerts = list) }
              }
            }
          }
      }
    }
    priceAlertMonitor?.let { monitor ->
      viewModelScope.launch {
        monitor.limits.collect { policy ->
          mutableUiState.update { it.copy(maxActiveAlerts = policy.maxActiveAlerts) }
        }
      }
    }
    activeRoom?.let { controller ->
      viewModelScope.launch {
        controller.room.collect { rawRoom ->
          val currentQuote = mutableUiState.value.quote
          val matches =
            rawRoom != null && (currentQuote == null || rawRoom.marketId == currentQuote.market.id)
          val activeHere = if (matches) rawRoom else null
          val activeElsewhere = if (rawRoom != null && !matches) rawRoom else null
          val targetTimeframe =
            if (activeHere != null && !activeHere.isPresenter && activeHere.followingPresenter) {
              activeHere.presenterViewport?.timeframe
            } else null
          val timeframeChanged =
            targetTimeframe != null && targetTimeframe != mutableUiState.value.timeframe
          mutableUiState.update { state ->
            state.copy(
              room = activeHere,
              activeRoomElsewhere = activeElsewhere,
              timeframe = targetTimeframe ?: state.timeframe,
            )
          }
          if (timeframeChanged && targetTimeframe != null) {
            mutableUiState.value.quote?.let { loadCandles(it, targetTimeframe) }
          }
        }
      }
      viewModelScope.launch {
        controller.roomBusy.collect { busy -> mutableUiState.update { it.copy(roomBusy = busy) } }
      }
      viewModelScope.launch {
        controller.roomError.collect { err -> mutableUiState.update { it.copy(roomError = err) } }
      }
      viewModelScope.launch {
        controller.viewportSyncTarget.collect { target ->
          mutableUiState.update { it.copy(roomViewportSyncTarget = target) }
        }
      }
    }
  }

  private fun syncPositionLeverage() {
    val before = mutableUiState.value
    val snapshot = accounts.snapshot.value
    mutableUiState.update { state ->
      val marketId = state.quote?.market?.id
      val ordersForMarket =
        if (marketId == null) emptyList()
        else snapshot.openOrders.filter { it.marketId == marketId }
      val isSpot = state.quote?.market?.kind == MarketKind.SPOT
      if (isSpot) {
        state.copy(
          positionLeverage = null,
          positionIsolated = null,
          positionSize = null,
          activePosition = null,
          marketOpenOrders = ordersForMarket,
          leverage = 1,
        )
      } else {
        val position = snapshot.positions.firstOrNull { it.marketId == marketId }
        val nextLeverage =
          if (state.orderBusy) state.leverage
          else
            position?.leverage
              ?: state.leverage.coerceIn(
                1,
                state.quote?.market?.maxLeverage?.coerceIn(1, 100) ?: 1,
              )
        state.copy(
          positionLeverage = position?.leverage,
          positionIsolated = position?.isolated,
          positionSize = position?.size,
          activePosition = position,
          marketOpenOrders = ordersForMarket,
          leverage = nextLeverage,
        )
      }
    }
    val after = mutableUiState.value
    if (
      !after.orderBusy &&
        (before.positionLeverage != after.positionLeverage ||
          before.positionIsolated != after.positionIsolated)
    )
      invalidateFeeReview()
  }

  private fun syncBalances(forceBase: Boolean = false) {
    val snapshot = accounts.snapshot.value
    val quote = mutableUiState.value.quote
    val subaccount = snapshot.account
    if (subaccount != null && subaccount != feeAccount) {
      feeAccount = subaccount
      mutableUiState.update { it.copy(fees = null) }
      viewModelScope.launch {
        val fees = runSuspendCatching { accounts.fees() }.getOrNull()
        if (accounts.snapshot.value.account == subaccount) {
          mutableUiState.update { it.copy(fees = fees) }
        }
      }
    }
    if (quote?.market?.kind == MarketKind.SPOT) {
      val spot = snapshot.overview?.balances?.spot
      mutableUiState.update { it.copy(quoteBalance = spotQuoteBalance(snapshot.overview)) }
      val base =
        spot?.assets?.filter { it.symbol.equals(quote.market.symbol, true) }?.sumOf { it.amount }
      if (spot != null) {
        baseBalanceJob?.cancel()
        mutableUiState.update { it.copy(baseBalance = base) }
        return
      }
      val key = "$subaccount:${quote.market.id}"
      if (subaccount != null && (forceBase || key != lastBaseBalanceKey)) {
        lastBaseBalanceKey = key
        baseBalanceJob?.cancel()
        mutableUiState.update { it.copy(baseBalance = null, quoteBalance = null) }
        baseBalanceJob = viewModelScope.launch {
          val availableBase = runSuspendCatching {
            trading.baseAssetBalance(subaccount, quote.market.symbol)
          }
            .getOrNull()
          val cash = runSuspendCatching { trading.baseAssetBalance(subaccount, "USDC") }.getOrNull()
          mutableUiState.update {
            it.copy(
              baseBalance = availableBase,
              quoteBalance = cash?.plus(snapshot.overview?.withdrawable ?: 0.0),
            )
          }
        }
      }
    } else {
      lastBaseBalanceKey = null
      baseBalanceJob?.cancel()
      mutableUiState.update { it.copy(quoteBalance = snapshot.overview?.availableToTrade) }
    }
  }

  fun onIntent(intent: TradeIntent) {
    when (intent) {
      is TradeIntent.SelectMarket,
      is TradeIntent.SetOrderType,
      is TradeIntent.SetSize,
      is TradeIntent.ApplyRiskUsd,
      is TradeIntent.ApplyRiskPercent,
      is TradeIntent.SetLimitPrice,
      is TradeIntent.SetLeverage,
      is TradeIntent.SetTakeProfit,
      is TradeIntent.SetStopLoss,
      is TradeIntent.SetTwapDurationMinutes,
      is TradeIntent.SetTwapFrequencyMinutes -> invalidateFeeReview()
      else -> Unit
    }
    when (intent) {
      is TradeIntent.SelectMarket -> {
        viewModelScope.launch {
          if (
            intent.marketAddress == null &&
              (mutableUiState.value.room != null || activeRoom?.room?.value != null)
          ) {
            return@launch
          }
          val marketAddress = intent.marketAddress ?: preferences.values.first().selectedMarket
          requestedMarket = marketAddress
          val quote =
            marketAddress?.let { address ->
              markets.catalog.value.quotes.firstOrNull { it.market.id == address }
            } ?: markets.catalog.value.quotes.firstOrNull()
          val rawRoom = activeRoom?.room?.value
          val matchesRoom =
            rawRoom != null && (quote == null || rawRoom.marketId == quote.market.id)
          mutableUiState.update {
            it.copy(
              quote = quote,
              room = if (matchesRoom) rawRoom else null,
              activeRoomElsewhere = if (rawRoom != null && !matchesRoom) rawRoom else null,
              appliedSetupBasisNote = null,
            )
          }
          syncPositionLeverage()
          syncBalances(forceBase = true)
          preferences.setSelectedMarket(quote?.market?.id)
          if (quote != null) loadCandles(quote, mutableUiState.value.timeframe)
        }
      }
      is TradeIntent.SelectTimeframe -> {
        mutableUiState.update { it.copy(timeframe = intent.timeframe) }
        mutableUiState.value.quote?.let { loadCandles(it, intent.timeframe) }
        activeRoom?.onTimeframeChangedByUser(intent.timeframe)
        viewModelScope.launch { preferences.setChartRange(intent.timeframe.name) }
      }
      TradeIntent.LoadOlderCandles -> loadOlderCandles()
      is TradeIntent.SelectChartStyle -> {
        mutableUiState.update { it.copy(chartStyle = intent.style) }
        viewModelScope.launch { preferences.setChartStyle(intent.style.name) }
      }
      TradeIntent.ToggleRsi -> {
        val show = !mutableUiState.value.showRsi
        mutableUiState.update { it.copy(showRsi = show) }
        viewModelScope.launch { preferences.setShowRsi(show) }
      }
      TradeIntent.ToggleMacd -> {
        val show = !mutableUiState.value.showMacd
        mutableUiState.update { it.copy(showMacd = show) }
        viewModelScope.launch { preferences.setShowMacd(show) }
      }
      is TradeIntent.SetOrderType ->
        mutableUiState.update {
          it
            .copy(
              orderType = intent.type,
              orderError = null,
              takeProfitInput = if (intent.type == OrderType.TWAP) "" else it.takeProfitInput,
              stopLossInput = if (intent.type == OrderType.TWAP) "" else it.stopLossInput,
            )
            .withTradingEnabled()
        }
      is TradeIntent.SetSize ->
        mutableUiState.update {
          it.copy(sizeInput = decimalCharacters(intent.value), orderError = null)
        }
      is TradeIntent.SetLimitPrice ->
        mutableUiState.update {
          it.copy(
            limitPriceInput = decimalCharacters(intent.value),
            appliedSetupBasisNote = null,
            orderError = null,
          )
        }
      is TradeIntent.PrepareOrderFees -> prepareOrderFees(intent.side)
      is TradeIntent.PrefetchOrderFees -> prefetchOrderFees(intent.side)
      is TradeIntent.Submit -> submitOrder(intent.side)
      is TradeIntent.SetLeverage ->
        mutableUiState.update {
          if (
            it.orderBusy || it.positionLeverage != null || it.quote?.market?.kind == MarketKind.SPOT
          )
            it
          else
            it.copy(
              leverage =
                intent.value.coerceIn(1, it.quote?.market?.maxLeverage?.coerceIn(1, 100) ?: 1),
              orderError = null,
            )
        }
      is TradeIntent.SetTakeProfit ->
        mutableUiState.update {
          it.copy(takeProfitInput = decimalCharacters(intent.value), orderError = null)
        }
      is TradeIntent.SetStopLoss ->
        mutableUiState.update {
          it.copy(stopLossInput = decimalCharacters(intent.value), orderError = null)
        }
      is TradeIntent.SetTwapDurationMinutes ->
        mutableUiState.update {
          it.copy(
            twapDurationMinutesInput = intent.value.filter(Char::isDigit),
            orderError = null,
          )
        }
      is TradeIntent.SetTwapFrequencyMinutes ->
        mutableUiState.update {
          it.copy(
            twapFrequencyMinutesInput = intent.value.filter(Char::isDigit),
            orderError = null,
          )
        }
      TradeIntent.DismissOrderReceipt -> {
        val sent = mutableUiState.value.let { !it.orderBusy && it.orderSent }
        if (sent) dismissedAttempt = orderAttempt
        mutableUiState.update {
          if (!sent) it
          else
            it.copy(
              sizeInput = "",
              limitPriceInput = "",
              takeProfitInput = "",
              stopLossInput = "",
              leverageTransaction = null,
              transaction = null,
              appliedSetupBasisNote = null,
              orderError = null,
            )
        }
      }
      TradeIntent.ToggleRoomDrawingEdit -> {
        val editing = mutableUiState.value.room?.editingDrawings ?: false
        activeRoom?.setEditingDrawings(!editing)
      }
      is TradeIntent.SetRoomDrawingEdit -> activeRoom?.setEditingDrawings(intent.editing)
      is TradeIntent.SelectRoomDrawTool -> activeRoom?.selectDrawTool(intent.tool)
      is TradeIntent.BeginRoomDrawingDrag ->
        activeRoom?.beginDrawingDrag(intent.drawingId, intent.initialSnapshot)
      is TradeIntent.EndRoomDrawingDrag ->
        activeRoom?.endDrawingDrag(intent.drawingId, intent.finalDrawing, intent.deleted)
      is TradeIntent.UpsertRoomDrawing ->
        activeRoom?.upsertDrawing(intent.drawing, intent.recordUndo)
      is TradeIntent.RemoveRoomDrawing ->
        activeRoom?.removeDrawing(intent.drawingId, intent.showUndoPill)
      TradeIntent.UndoRoomDrawing -> activeRoom?.undoLastDrawingAction()
      TradeIntent.UndoRecentRoomDelete -> activeRoom?.undoRecentDelete()
      is TradeIntent.LocalChartViewportChanged ->
        activeRoom?.onLocalViewportChanged(
          timeframe = mutableUiState.value.timeframe,
          rightTimeMs = intent.rightTimeMs,
          visibleCandles = intent.visibleCandles,
          isUserGesture = intent.isUserGesture,
        )
      TradeIntent.FollowRoomPresenter -> {
        val targetTf = mutableUiState.value.room?.presenterViewport?.timeframe
        activeRoom?.followPresenter()
        if (targetTf != null && targetTf != mutableUiState.value.timeframe) {
          mutableUiState.update { it.copy(timeframe = targetTf) }
          mutableUiState.value.quote?.let { loadCandles(it, targetTf) }
        }
      }
      is TradeIntent.JumpRoomChartToTime -> activeRoom?.jumpToTime(intent.timeMs)
      is TradeIntent.SetRoomPresenter -> activeRoom?.setPresenter(intent.participantId)
      is TradeIntent.SetRoomHostOnlyDraw -> activeRoom?.setHostOnlyDraw(intent.hostOnly)
      is TradeIntent.SetRoomLocked -> activeRoom?.setRoomLocked(intent.locked)
      TradeIntent.ClearRoomDrawings -> activeRoom?.clearAllDrawings()
      is TradeIntent.MuteRoomParticipant -> activeRoom?.muteParticipant(intent.participantId)
      is TradeIntent.KickRoomParticipant -> activeRoom?.kickParticipant(intent.participantId)
      TradeIntent.SwitchRoomToCurrentMarket -> {
        val market = mutableUiState.value.quote?.market
        if (market != null) {
          activeRoom?.switchRoomMarket(market.id, market.symbol, mutableUiState.value.timeframe)
        }
      }
      is TradeIntent.UpdateRoomDisplayName -> activeRoom?.updateDisplayName(intent.displayName)
      is TradeIntent.SetRoomSharePosition -> activeRoom?.setSharePosition(intent.share)
      is TradeIntent.SetRoomHidePositionSize -> activeRoom?.setHidePositionSize(intent.hideSize)
      is TradeIntent.SelectRoomAudioDevice -> activeRoom?.selectAudioDevice(intent.deviceId)
      TradeIntent.RoomDrawingLockedHint -> activeRoom?.showDrawingLockedNotice()
      TradeIntent.ClearRoomNotice -> activeRoom?.clearNotice()
      is TradeIntent.ApplyPositionSetup -> {
        val currentState = mutableUiState.value
        val decimals = currentState.quote?.market?.priceDecimals ?: 2
        val markPrice = currentState.quote?.markPrice ?: 0.0
        val authorVenue =
          currentState.room?.participants?.firstOrNull { it.id == intent.setup.authorId }?.venue
        val basisNote =
          buildSetupBasisNote(
            setup = intent.setup,
            markPrice = markPrice,
            authorVenue = authorVenue,
            localVenueId = localVenueId,
            localVenueName = localVenueDisplayName,
          )
        mutableUiState.update {
          it.copy(
            orderType = OrderType.LIMIT,
            limitPriceInput = formatEditablePrice(intent.setup.entryPrice, decimals),
            takeProfitInput = formatEditablePrice(intent.setup.targetPrice, decimals),
            stopLossInput = formatEditablePrice(intent.setup.stopPrice, decimals),
            appliedSetupBasisNote = basisNote,
            orderError = null,
          )
        }
      }
      TradeIntent.MatchSetupToMark -> {
        val currentState = mutableUiState.value
        val markPrice = currentState.quote?.markPrice ?: return
        val oldLimit = currentState.limitPriceInput.toDoubleOrNull() ?: return
        if (markPrice <= 0.0 || oldLimit <= 0.0) return
        val decimals = currentState.quote.market.priceDecimals
        val shift = markPrice - oldLimit
        val nextTp =
          currentState.takeProfitInput.toDoubleOrNull()?.let { (it + shift).coerceAtLeast(1e-8) }
        val nextSl =
          currentState.stopLossInput.toDoubleOrNull()?.let { (it + shift).coerceAtLeast(1e-8) }
        mutableUiState.update {
          it.copy(
            limitPriceInput = formatEditablePrice(markPrice, decimals),
            takeProfitInput = nextTp?.let { tp -> formatEditablePrice(tp, decimals) } ?: "",
            stopLossInput = nextSl?.let { sl -> formatEditablePrice(sl, decimals) } ?: "",
            appliedSetupBasisNote = null,
            orderError = null,
          )
        }
      }
      is TradeIntent.MoveRoomLaserPointer ->
        activeRoom?.moveLaserPointer(intent.timeMs, intent.price)
      is TradeIntent.SendRoomReaction -> activeRoom?.sendReaction(intent.kind, intent.drawingId)
      TradeIntent.ToggleRoomMic -> activeRoom?.toggleMic()
      TradeIntent.StartRoom -> {
        val quote = mutableUiState.value.quote
        if (quote == null) {
          mutableUiState.update { it.copy(roomError = "Select a market first.") }
        } else {
          activeRoom?.startRoom(
            quote.market.id,
            quote.market.symbol,
            mutableUiState.value.timeframe,
          )
        }
      }
      is TradeIntent.JoinRoom ->
        activeRoom?.joinRoom(intent.codeOrLink) { marketId ->
          onIntent(TradeIntent.SelectMarket(marketId))
        }
      TradeIntent.LeaveRoom -> activeRoom?.leaveRoom()
      TradeIntent.EndRoomForEveryone -> activeRoom?.endRoomForEveryone()
      TradeIntent.ClearRoomError -> activeRoom?.clearError()
      is TradeIntent.ApplyRiskUsd -> applyRiskUsd(intent.side, intent.riskUsd)
      is TradeIntent.ApplyRiskPercent -> {
        val available = mutableUiState.value.quoteBalance ?: return
        if (available > 0.0) applyRiskUsd(intent.side, available * (intent.percent / 100.0))
      }
      is TradeIntent.UpdatePositionTpSlFromChart ->
        updatePositionTpSlFromChart(intent.takeProfit, intent.stopLoss)
      is TradeIntent.ReplaceLimitOrderFromChart ->
        replaceLimitOrderFromChart(intent.order, intent.newPrice)
      TradeIntent.ClearChartPositionNotice ->
        mutableUiState.update { it.copy(chartPositionNotice = null) }
      is TradeIntent.CreatePriceAlert -> createPriceAlert(intent.targetPrice, intent.notifyRoom)
      is TradeIntent.DeletePriceAlert -> deletePriceAlert(intent.alertId)
      TradeIntent.ClearAlertError -> mutableUiState.update { it.copy(alertError = null) }
    }
  }

  private fun applyRiskUsd(side: OrderSide, riskUsd: Double) {
    val state = mutableUiState.value
    val quote = state.quote ?: return
    val entry = state.entryPrice(side)?.toDoubleOrNull() ?: return
    val stop = state.stopLossInput.toDoubleOrNull() ?: return
    val maxSize =
      state.quoteBalance
        ?.takeIf { it > 0.0 }
        ?.let { avail ->
          (avail * state.leverage.coerceAtLeast(1)) / entry
        }
    val computed =
      computeRiskBasedSize(
        entryPrice = entry,
        stopPrice = stop,
        side = side,
        riskUsd = riskUsd,
        sizeDecimals = quote.market.sizeDecimals,
        maxSize = maxSize,
      ) ?: return
    mutableUiState.update { it.copy(sizeInput = computed, orderError = null) }
  }

  private fun createPriceAlert(targetPrice: Double, notifyRoom: Boolean) {
    val monitor = priceAlertMonitor ?: return
    val quote = mutableUiState.value.quote ?: return
    if (mutableUiState.value.alertBusy) return
    if (!targetPrice.isFinite() || targetPrice <= 0.0) return
    val roomId = mutableUiState.value.room?.roomId
    viewModelScope.launch {
      mutableUiState.update { it.copy(alertBusy = true, alertError = null) }
      val outcome = runSuspendCatching {
        monitor.createAlert(
          marketId = quote.market.id,
          symbol = quote.market.symbol,
          targetPrice = targetPrice,
          currentMarkPrice = quote.markPrice,
          notifyRoom = notifyRoom && roomId != null,
          roomId = roomId,
        )
      }
        .getOrNull()
      when (outcome) {
        is CreatePriceAlertResult.Created ->
          mutableUiState.update {
            it.copy(
              alertBusy = false,
              alertError = null,
              alertCreatedSeq = it.alertCreatedSeq + 1,
            )
          }
        is CreatePriceAlertResult.LimitReached ->
          mutableUiState.update {
            it.copy(
              alertBusy = false,
              maxActiveAlerts = outcome.maxActiveAlerts,
              alertError = outcome.message,
            )
          }
        is CreatePriceAlertResult.Duplicate ->
          mutableUiState.update { it.copy(alertBusy = false, alertError = outcome.message) }
        is CreatePriceAlertResult.RateLimited ->
          mutableUiState.update { it.copy(alertBusy = false, alertError = outcome.message) }
        null ->
          mutableUiState.update {
            it.copy(alertBusy = false, alertError = "Couldn't save alert. Try again.")
          }
      }
    }
  }

  private fun deletePriceAlert(alertId: String) {
    val monitor = priceAlertMonitor ?: return
    mutableUiState.update { it.copy(alertError = null) }
    viewModelScope.launch { runSuspendCatching { monitor.deleteAlert(alertId) } }
  }

  private fun updatePositionTpSlFromChart(takeProfit: Double?, stopLoss: Double?) {
    val state = mutableUiState.value
    if (state.chartPositionBusy) return
    val quote = state.quote ?: return
    val position = state.activePosition ?: return
    val finalTp = takeProfit ?: position.takeProfitTriggerPrice
    val finalSl = stopLoss ?: position.stopLossTriggerPrice
    if (finalTp == null && finalSl == null) return
    val tpStr = takeProfit?.let { formatEditablePrice(it, quote.market.priceDecimals) }
    val slStr = stopLoss?.let { formatEditablePrice(it, quote.market.priceDecimals) }
    val checkMsg = quote.market.rules.checkExitPrices(tpStr, slStr)
    if (checkMsg != null) {
      mutableUiState.update { it.copy(chartPositionNotice = checkMsg) }
      return
    }
    viewModelScope.launch {
      mutableUiState.update { it.copy(chartPositionBusy = true, chartPositionNotice = null) }
      runSuspendCatching {
        val subaccount =
          accounts.snapshot.value.account
            ?: preferences.values.first().selectedSubaccount
            ?: error("Complete account setup")
        val prompt = VaultPrompt("Update position exits", "Confirm your identity")
        trading.confirmedAction(prompt) {
          accounts.refresh()
          var terminal: ActionState? = null
          trading
            .execute(
              TradeAction.SetPositionTpSl(
                account = subaccount,
                market = quote.market,
                takeProfitTrigger = tpStr,
                takeProfitLimit = tpStr,
                stopLossTrigger = slStr,
                stopLossLimit = slStr,
              ),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { terminal = it }
          val outcome = terminal
          if (outcome is ActionState.Failed) error(outcome.message)
          accounts.refresh()
        }
      }
        .onSuccess {
          mutableUiState.update {
            it.copy(chartPositionBusy = false, chartPositionNotice = "Exits updated.")
          }
        }
        .onFailure { err ->
          mutableUiState.update {
            it.copy(
              chartPositionBusy = false,
              chartPositionNotice =
                if (err.isAuthorizationCancelled()) null
                else actionFailure(err.message, "Exits weren’t updated."),
            )
          }
        }
    }
  }

  private fun replaceLimitOrderFromChart(order: OpenOrder, newPrice: Double) {
    val state = mutableUiState.value
    if (state.chartPositionBusy) return
    val quote = state.quote ?: return
    if (!newPrice.isFinite() || newPrice <= 0.0 || order.isPositionTpSl || order.reduceOnly) return
    val rawSize = order.remainingSize ?: order.originalSize ?: return
    val sizeStr = formatQuantity(rawSize, quote.market.sizeDecimals)
    val priceStr = formatEditablePrice(newPrice, quote.market.priceDecimals)
    val side = if (order.isBuy) OrderSide.BUY else OrderSide.SELL
    val check =
      quote.market.rules.check(
        OrderRequest(
          marketId = quote.market.id,
          side = side,
          type = OrderType.LIMIT,
          size = sizeStr,
          price = priceStr,
          slippageBps = state.slippageBps,
        ),
        state.marketDetails.orderBook,
      )
    val checkedOrder =
      (check as? xyz.mcxross.flare.venue.model.OrderCheck.Valid)?.order
        ?: run {
          val reason =
            (check as? xyz.mcxross.flare.venue.model.OrderCheck.Invalid)?.errors?.firstOrNull()
          mutableUiState.update {
            it.copy(chartPositionNotice = reason ?: "Invalid limit price for market rules.")
          }
          return
        }
    viewModelScope.launch {
      mutableUiState.update { it.copy(chartPositionBusy = true, chartPositionNotice = null) }
      runSuspendCatching {
        val subaccount =
          accounts.snapshot.value.account
            ?: preferences.values.first().selectedSubaccount
            ?: error("Complete account setup")
        val prompt = VaultPrompt("Move limit order", "Confirm your identity")
        trading.confirmedAction(prompt) {
          accounts.refresh()
          var cancelTerminal: ActionState? = null
          trading
            .execute(
              TradeAction.CancelOrder(
                account = subaccount,
                marketId = quote.market.id,
                orderId = order.orderId,
                kind = quote.market.kind,
              ),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { cancelTerminal = it }
          if (cancelTerminal is ActionState.Failed) {
            error((cancelTerminal as ActionState.Failed).message)
          }
          var placeTerminal: ActionState? = null
          trading
            .execute(
              TradeAction.PlaceOrder(subaccount, quote.market, checkedOrder),
              prompt = prompt,
              feePayment = FeePayment.WALLET_FALLBACK,
            )
            .collect { placeTerminal = it }
          if (placeTerminal is ActionState.Failed) {
            error((placeTerminal as ActionState.Failed).message)
          }
          accounts.refresh()
        }
      }
        .onSuccess {
          mutableUiState.update {
            it.copy(chartPositionBusy = false, chartPositionNotice = "Order moved to $priceStr.")
          }
        }
        .onFailure { err ->
          mutableUiState.update {
            it.copy(
              chartPositionBusy = false,
              chartPositionNotice =
                if (err.isAuthorizationCancelled()) null
                else actionFailure(err.message, "Order wasn’t moved."),
            )
          }
        }
    }
  }

  /** Keeps the selected book live only while the trade route owns this collector. */
  suspend fun followMarketDetails() {
    mutableUiState
      .map { it.quote?.market?.id }
      .distinctUntilChanged()
      .collectLatest { market ->
        if (market != null) {
          // Network and JSON decoding stay off the main thread; results arrive through state.
          withContext(Dispatchers.Default) {
            marketDetails.refresh(market)
            marketDetails.connectLive(market)
          }
        }
      }
  }

  private fun invalidateFeeReview() {
    feeReviewRevision++
    reviewedOrderInput = null
    feeReviewInput = null
    feeReviewJob?.cancel()
    mutableUiState.update {
      it.copy(
        feeReview = null,
        feeReviewPrepared = false,
        feeReviewLoading = false,
        feeReviewError = null,
      )
    }
  }

  private fun orderActions(state: TradeUiState, side: OrderSide): List<TradeAction> {
    val market = state.quote?.market ?: error("Select a market first")
    val subaccount = state.tradingAccountAddress ?: error("Complete account setup")
    val position = accounts.snapshot.value.positions.firstOrNull { it.marketId == market.id }
    return listOfNotNull(
      if (market.kind == MarketKind.SPOT) null else state.leverageCommand(subaccount, position),
      TradeAction.PlaceOrder(subaccount, market, state.checkedOrder(side)),
    )
  }

  private fun prefetchOrderFees(side: OrderSide) {
    val state = mutableUiState.value
    if (state.orderBusy || state.feeReviewLoading) return
    if (feeReviewInput == state.orderInputIdentity(side)) return
    reviewOrderFees(side, shown = false)
  }

  /**
   * Opens the review: with the fee already reviewed for this exact order while it's current, else
   * once a review now under way lands, else after a new one.
   */
  private fun prepareOrderFees(side: OrderSide) {
    val state = mutableUiState.value
    if (state.orderBusy || state.feeReviewLoading) return
    if (feeReviewInput == state.orderInputIdentity(side)) {
      val reviewing = feeReviewJob?.isActive == true
      // A review that needs a retry, such as one the wallet couldn't pay, is always repeated.
      val current =
        state.feeReviewPrepared &&
          !state.orderFeesNeedRetry &&
          Clock.System.now().toEpochMilliseconds() - feeReviewAtMs < FEE_REVIEW_REUSE_MS
      if (reviewing || current) {
        mutableUiState.update {
          it.copy(
            feeReviewLoading = reviewing,
            orderError = null,
            lastSide = side,
            entryNetworkFee = null,
          )
        }
        return
      }
    }
    reviewOrderFees(side, shown = true)
  }

  private fun reviewOrderFees(side: OrderSide, shown: Boolean) {
    invalidateFeeReview()
    val revision = feeReviewRevision
    val input = mutableUiState.value.orderInputIdentity(side)
    feeReviewInput = input
    feeReviewJob = viewModelScope.launch {
      if (shown)
        mutableUiState.update {
          it.copy(
            feeReviewLoading = true,
            orderError = null,
            lastSide = side,
            entryNetworkFee = null,
          )
        }
      try {
        val actions = orderActions(mutableUiState.value, side)
        val review = withContext(Dispatchers.Default) { trading.prepareOrderFees(actions) }
        if (revision == feeReviewRevision) {
          reviewedOrderInput = input
          feeReviewAtMs = Clock.System.now().toEpochMilliseconds()
          mutableUiState.update {
            it.copy(
              feeReview = review,
              feeReviewPrepared = true,
              feeReviewLoading = false,
            )
          }
        }
      } catch (error: Exception) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        if (revision == feeReviewRevision) {
          // A quiet review that fails is simply tried again when the review opens.
          if (!mutableUiState.value.feeReviewLoading) feeReviewInput = null
          else
            mutableUiState.update {
              it.copy(
                feeReviewLoading = false,
                feeReviewError =
                  actionFailure(error.message, "Network fees could not be checked. Try again."),
              )
            }
        }
      }
    }
  }

  private fun submitOrder(side: OrderSide) {
    if (mutableUiState.value.orderBusy || mutableUiState.value.feeReviewLoading) return
    if (!mutableUiState.value.feeReviewPrepared) {
      prepareOrderFees(side)
      return
    }
    if (mutableUiState.value.orderFeePaymentBlocked) {
      prepareOrderFees(side)
      return
    }
    val attempt = ++orderAttempt
    // The receipt shows once the order is sent; until it settles, its outcome lands only there.
    fun showing() = attempt == orderAttempt && attempt != dismissedAttempt
    viewModelScope.launch {
      mutableUiState.update {
        it.copy(
          orderBusy = true,
          orderError = null,
          transaction = null,
          lastSide = side,
          leverageTransaction = null,
          entryNetworkFee = null,
        )
      }
      try {
        runSuspendCatching {
          val subaccount =
            preferences.values.first().selectedSubaccount ?: error("Complete account setup")
          val review = mutableUiState.value.feeReview
          val prompt =
            VaultPrompt(
              title = "Confirm ${if (side == OrderSide.BUY) "buy" else "sell"} order",
              subtitle = "Confirm your identity",
            )
          coroutineScope {
            // The account is re-read while the person confirms; nothing signs until it lands.
            val accountRead = async {
              runSuspendCatching {
                val reconciliation = trading.reconcilePending()
                require(reconciliation.unresolved == 0) {
                  "Flare is still confirming an earlier action. Try again in a moment."
                }
                accounts.refresh()
              }
            }
            val place: suspend () -> ActionState = {
              accountRead.await().getOrThrow()
              val snapshot = accounts.snapshot.value
              require(!snapshot.stale && snapshot.account == subaccount) {
                "Your account is still reconnecting. Try again in a moment."
              }
              // Refresh can change position settings or connection state while confirmation
              // waits. Read those facts now, before signing the reviewed actions.
              syncPositionLeverage()
              val state = mutableUiState.value
              checkNotNull(state.quote) { "Select a market first" }
              require(state.tradingAccountAddress == subaccount) {
                "Your account changed. Check network fees again."
              }
              if (state.orderType == OrderType.MARKET && state.marketDetails.stale) {
                error("A live order book is required for a market order")
              }
              check(reviewedOrderInput == state.orderInputIdentity(side)) {
                "Your order changed. Check network fees again."
              }
              // Book updates may change a newly resolved market price. Confirmation executes the
              // reviewed bound exactly; it must never widen that bound to follow the live book.
              val actions = review?.actions ?: orderActions(state, side)
              val entryAction = actions.filterIsInstance<TradeAction.PlaceOrder>().single()
              val configuration =
                actions.filterIsInstance<TradeAction.ConfigureMarket>().singleOrNull()
              placeConfiguredOrder(
                configuration = configuration,
                entry = entryAction,
                execute = { action ->
                  trading.execute(
                    action,
                    VaultPrompt(
                      title =
                        if (action is TradeAction.ConfigureMarket)
                          "Apply ${state.leverage}× leverage"
                        else "Confirm ${if (side == OrderSide.BUY) "buy" else "sell"} order",
                      subtitle = "Confirm your identity",
                    ),
                    FeePayment.SPONSORED,
                  )
                },
                onState = { stage, transaction ->
                  val sent = stage == OrderStage.ENTRY && transaction is ActionState.Pending
                  // A failure is reported with its reason below, in the same update.
                  if (showing() && transaction !is ActionState.Failed)
                    mutableUiState.update {
                      val fee =
                        when (transaction) {
                          is ActionState.FeeEstimated -> transaction.fee
                          is ActionState.Pending -> transaction.networkFee
                          is ActionState.Committed -> transaction.networkFee
                          else -> null
                        }
                      if (stage == OrderStage.LEVERAGE)
                        it.copy(
                          leverageTransaction = transaction,
                        )
                      else
                        it.copy(
                          transaction = transaction,
                          entryNetworkFee = fee ?: it.entryNetworkFee,
                          // Sent: the person can carry on while it settles.
                          orderBusy = it.orderBusy && !sent,
                        )
                    }
                  if (sent && attempt == orderAttempt) invalidateFeeReview()
                },
              )
            }
            val terminal =
              if (review != null) {
                trading.confirmedOrderFees(review, review.canSelfPay, prompt, place)
              } else trading.confirmedAction(prompt, place)
            // A reviewed plan is single-use; a new attempt must review a fresh budget.
            if (attempt == orderAttempt) invalidateFeeReview()
            when (val transaction = terminal) {
              is ActionState.Committed -> {
                accounts.refresh()
                val committedState = mutableUiState.value
                val committedMarket = committedState.quote
                if (committedMarket != null) {
                  val now = Clock.System.now().toEpochMilliseconds()
                  val entry =
                    committedState.entryPrice(side)?.toDoubleOrNull() ?: committedMarket.markPrice
                  val recap =
                    SessionRecapEntity(
                      id = "trade_${committedMarket.market.id}_$now",
                      kind = "TRADE",
                      symbol = committedMarket.market.symbol,
                      marketId = committedMarket.market.id,
                      side = if (side == OrderSide.BUY) "LONG" else "SHORT",
                      leverage =
                        if (committedMarket.market.kind == MarketKind.SPOT) 1
                        else committedState.leverage,
                      entryPrice = entry,
                      exitPrice = null,
                      sizeLabel = "${committedState.sizeInput} ${committedMarket.market.symbol}",
                      pnlUsd = null,
                      roePercent = null,
                      rMultiple = null,
                      roomCode = activeRoom?.room?.value?.roomId,
                      participantCount = null,
                      drawingCount = null,
                      durationSeconds = null,
                      createdAtMs = now,
                    )
                  mutableUiState.update { it.copy(lastCommittedRecap = recap) }
                  sessionRecapDao?.let { dao ->
                    viewModelScope.launch { runSuspendCatching { dao.upsert(recap) } }
                  }
                }
                val room = activeRoom?.room?.value
                if (
                  committedMarket != null &&
                    room != null &&
                    room.marketId == committedMarket.market.id
                ) {
                  val calloutAction =
                    if (committedState.orderType == OrderType.LIMIT) "limit" else "opened"
                  val calloutPrice =
                    if (committedState.orderType == OrderType.LIMIT) {
                      committedState.limitPriceInput.toDoubleOrNull() ?: committedMarket.markPrice
                    } else {
                      committedMarket.markPrice
                    }
                  activeRoom.broadcastTradeCallout(
                    action = calloutAction,
                    isLong = side == OrderSide.BUY,
                    price = calloutPrice,
                    leverage = committedState.leverage,
                    marketSymbol = committedMarket.market.symbol,
                  )
                }
              }
              is ActionState.Failed -> error(transaction.message)
              else -> Unit
            }
          }
        }
          .onFailure { error ->
            // A cancelled or failed authorization cannot reuse a single-use fee plan.
            if (attempt == orderAttempt) invalidateFeeReview()
            if (!error.isAuthorizationCancelled()) {
              mutableUiState.update {
                if (showing())
                  it.copy(
                    orderError = actionFailure(error.message, "Your order wasn’t placed."),
                    transaction = null,
                  )
                // Its receipt is gone, so one line says so wherever the person is now.
                else
                  it.copy(
                    orderError = lateActionFailure(error.message, "Your last order wasn’t placed."),
                  )
              }
            }
          }
      } finally {
        if (attempt == orderAttempt) mutableUiState.update { it.copy(orderBusy = false) }
      }
    }
  }

  /**
   * The chart keeps trying on its own; selecting another market or timeframe cancels the attempt.
   */
  private fun loadCandles(quote: MarketQuote, timeframe: ChartTimeframe) {
    chartJob?.cancel()
    olderCandlesJob?.cancel()
    loadedChart.value = null
    historyComplete = false
    val key = ChartKey(quote.market.id, timeframe)
    chartJob = viewModelScope.launch {
      var backoffMs = CHART_RETRY_BASE_MS
      while (true) {
        mutableUiState.update { it.copy(chartLoading = true, error = null) }
        val loaded = runSuspendCatching {
          charts.candles(key.market, timeframe)
        }
          .onSuccess { snapshot ->
            chartLoadedAtMs = Clock.System.now().toEpochMilliseconds()
            mutableUiState.update {
              it.copy(
                candles = snapshot.candles,
                chartLoading = false,
                stale = snapshot.stale,
                error = snapshot.error,
              )
            }
            loadedChart.value = key
          }
          .onFailure {
            mutableUiState.update {
              it.copy(
                chartLoading = false,
                stale = true,
                error = "Reconnecting to the price history…",
              )
            }
          }
          .isSuccess
        if (loaded) return@launch
        delay(backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(CHART_RETRY_MAX_MS)
      }
    }
  }

  /** Streams the chart's forming candle and each new one. Run it while the chart is on screen. */
  suspend fun followLiveChart() {
    loadedChart.collectLatest { key ->
      if (key == null) return@collectLatest
      charts.liveCandles(key.market, key.timeframe).collect { event ->
        when (event) {
          LiveCandles.Connected -> catchUpChart(key)
          is LiveCandles.Update ->
            mutableUiState.update {
              it.copy(
                candles = it.candles.withLiveCandle(event.candle),
                stale = false,
                quoteUpdatedAtMs = Clock.System.now().toEpochMilliseconds(),
              )
            }
        }
      }
    }
  }

  /** Fills in what the stream missed while away, unless the history is only moments old. */
  private suspend fun catchUpChart(key: ChartKey) {
    val now = Clock.System.now().toEpochMilliseconds()
    if (now - chartLoadedAtMs < CHART_FRESH_MS) return
    val latest = runSuspendCatching { charts.candles(key.market, key.timeframe) }.getOrNull()
    if (latest == null || latest.stale || loadedChart.value != key) return
    chartLoadedAtMs = now
    historyComplete = false
    mutableUiState.update {
      it.copy(candles = it.candles.caughtUpWith(latest.candles, key.timeframe.durationMs))
    }
  }

  /**
   * Adds the page before the oldest candle, quietly, as the chart pans toward it. A failed page is
   * tried again a few times, because the chart only asks again once it moves.
   */
  private fun loadOlderCandles() {
    val key = loadedChart.value ?: return
    val loaded = mutableUiState.value.candles
    val oldest = loaded.firstOrNull() ?: return
    if (historyComplete || loaded.size >= MAX_CHART_CANDLES || olderCandlesJob?.isActive == true) {
      return
    }
    olderCandlesJob = viewModelScope.launch {
      var backoffMs = CHART_RETRY_BASE_MS
      repeat(OLDER_CANDLES_ATTEMPTS) { attempt ->
        val older = runSuspendCatching {
          charts.candlesBefore(key.market, key.timeframe, oldest.openTimeMs)
        }
          .getOrNull()
        if (loadedChart.value != key) return@launch
        if (older != null) {
          if (older.isEmpty()) historyComplete = true
          else mutableUiState.update { it.copy(candles = mergeCandles(older, it.candles)) }
          return@launch
        }
        if (attempt < OLDER_CANDLES_ATTEMPTS - 1) delay(backoffMs)
        backoffMs *= 2
      }
    }
  }

  private data class ChartKey(val market: String, val timeframe: ChartTimeframe)
}

internal fun buildSetupBasisNote(
  setup: SyncedChartDrawing.PositionSetup,
  markPrice: Double,
  authorVenue: String?,
  localVenueId: String,
  localVenueName: String,
): String? {
  if (markPrice <= 0.0 || !markPrice.isFinite() || setup.entryPrice <= 0.0) return null
  val basisPct = ((setup.entryPrice - markPrice) / markPrice) * 100.0
  val basisSign = if (basisPct >= 0.0) "+" else "−"
  val absText = formatPercent(abs(basisPct))
  val formattedPct = "$basisSign$absText"
  val isCrossVenue =
    !authorVenue.isNullOrBlank() && !authorVenue.equals(localVenueId, ignoreCase = true)
  val crossesMark =
    (setup.isLong && setup.entryPrice > markPrice) ||
      (!setup.isLong && setup.entryPrice < markPrice)
  return when {
    isCrossVenue -> {
      val venueLabel = authorVenue.replaceFirstChar { it.uppercaseChar() }
      "$venueLabel setup · $formattedPct vs $localVenueName mark"
    }
    crossesMark -> "Entry crosses current mark ($formattedPct)"
    else -> null
  }
}

fun formatEditablePrice(price: Double, priceDecimals: Int): String {
  if (!price.isFinite() || price <= 0.0) return ""
  val decimals = priceDecimals.coerceIn(0, 8)
  val factor = 10.0.pow(decimals)
  val scaled = (price * factor).roundToLong()
  if (decimals == 0) return scaled.toString()
  val factorLong = factor.roundToLong().coerceAtLeast(1L)
  val whole = scaled / factorLong
  val frac = (scaled % factorLong).toString().padStart(decimals, '0').trimEnd('0')
  return if (frac.isEmpty()) whole.toString() else "$whole.$frac"
}

/**
 * The USDC a spot buy can spend: the venue's own figure where it gives one, such as Hyperliquid's
 * unified margin whose spot USDC already holds the perpetuals' value, else spot USDC plus what
 * perpetuals can withdraw.
 */
fun spotQuoteBalance(overview: AccountOverview?): Double? {
  val balances = overview?.balances ?: return null
  balances.spotBuyingPower?.let {
    return it
  }
  val cash = balances.spot?.assets?.filter { it.symbol.equals("USDC", true) }?.sumOf { it.amount }
  return cash?.plus(overview.withdrawable)
}

/**
 * Trading needs a device key and live prices only. Sessions are established by submitting, so an
 * expired one never disables the ticket.
 */
private fun TradeUiState.withTradingEnabled(): TradeUiState =
  copy(
    tradingEnabled =
      tradingKeyAddress != null &&
        !marketDetails.stale &&
        (orderType != OrderType.MARKET ||
          (marketDetails.orderBook?.bestBid != null && marketDetails.orderBook.bestAsk != null)),
  )

private fun decimalCharacters(value: String): String =
  value
    .filter { it.isDigit() || it == '.' }
    .let { filtered ->
      val firstDot = filtered.indexOf('.')
      if (firstDot < 0) filtered
      else filtered.take(firstDot + 1) + filtered.drop(firstDot + 1).replace(".", "")
    }

private const val CHART_RETRY_BASE_MS = 2_000L
private const val CHART_RETRY_MAX_MS = 30_000L
private const val CHART_FRESH_MS = 5_000L
private const val OLDER_CANDLES_ATTEMPTS = 3

/** Enough history to pan through without slowing the chart down as it keeps growing. */
private const val MAX_CHART_CANDLES = 10_000

/** A fee reviewed while the order was edited stays usable this long once its review opens. */
private const val FEE_REVIEW_REUSE_MS = 30_000L
