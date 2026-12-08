package com.calovan.app.feature.trade

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSetupGate
import com.calovan.app.data.ChartRepository
import com.calovan.app.data.MarketDetailsRepository
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.data.gatedBy
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.PriceAlertDao
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ChartTimeframe
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

  private val orders =
    TradeOrderController(
      trading,
      accounts,
      preferences,
      activeRoom,
      viewModelScope,
      mutableUiState,
      ::syncPositionLeverage,
    )
  private var feeReviewProfile: String? = null
  private var requestedMarket: String? = null
  private val chart = TradeChartController(charts, viewModelScope, mutableUiState)
  private val chartEdits =
    TradeChartEditsController(
      trading,
      accounts,
      preferences,
      priceAlertMonitor,
      viewModelScope,
      mutableUiState,
    )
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
        val quote = resolveQuoteForMarket(catalog.quotes, requestedMarket)
        val changed = quote?.market?.id != mutableUiState.value.quote?.market?.id
        val rawRoom = activeRoom?.room?.value
        val matches = rawRoom != null && matchesRoomMarket(rawRoom, quote)
        val activeHere = if (matches) rawRoom else null
        val activeElsewhere = if (rawRoom != null && !matches) rawRoom else null
        val targetTimeframe =
          if (activeHere != null && !activeHere.isPresenter && activeHere.followingPresenter) {
            activeHere.presenterViewport?.timeframe
          } else null
        val nextTimeframe = targetTimeframe ?: mutableUiState.value.timeframe
        val timeframeChanged = nextTimeframe != mutableUiState.value.timeframe
        mutableUiState.update {
          it.copy(
            quote = quote,
            stale = catalog.stale,
            quoteUpdatedAtMs = catalog.updatedAtMs ?: it.quoteUpdatedAtMs,
            error = if (quote == null) catalog.error else it.error,
            leverage = if (changed) 1 else it.leverage,
            room = activeHere,
            activeRoomElsewhere = activeElsewhere,
            timeframe = nextTimeframe,
          )
        }
        if (changed) {
          orders.invalidateFeeReview()
          syncPositionLeverage()
          syncBalances()
          if (quote != null) chart.loadCandles(quote, nextTimeframe)
        } else if (timeframeChanged && quote != null) {
          chart.loadCandles(quote, nextTimeframe)
        }
      }
    }
    viewModelScope.launch {
      wallets.profile.collect { profile ->
        val tradingKey = if (usesTradingKey) profile.apiWalletAddress else profile.ownerAddress
        if (mutableUiState.value.tradingKeyAddress != tradingKey) orders.invalidateFeeReview()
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
          orders.invalidateFeeReview()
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
        if (timeframeChanged) mutableUiState.value.quote?.let { chart.loadCandles(it, timeframe) }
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
          val matches = rawRoom != null && matchesRoomMarket(rawRoom, currentQuote)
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
            mutableUiState.value.quote?.let { chart.loadCandles(it, targetTimeframe) }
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
      orders.invalidateFeeReview()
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
          val balances =
            runSuspendCatching {
                trading.baseAssetBalances(subaccount, listOf(quote.market.symbol, "USDC"))
              }
              .getOrNull()
              .orEmpty()
          mutableUiState.update {
            it.copy(
              baseBalance = balances[quote.market.symbol],
              quoteBalance = balances["USDC"]?.plus(snapshot.overview?.withdrawable ?: 0.0),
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
      is TradeIntent.SetTwapFrequencyMinutes -> orders.invalidateFeeReview()
      else -> Unit
    }
    when (intent) {
      is TradeIntent.SelectMarket -> {
        viewModelScope.launch {
          val liveRoom = mutableUiState.value.room ?: activeRoom?.room?.value
          if (intent.marketAddress == null && liveRoom != null && mutableUiState.value.quote != null) {
            return@launch
          }
          val marketAddress =
            intent.marketAddress
              ?: liveRoom?.let { it.marketId ?: it.marketSymbol }
              ?: preferences.values.first().selectedMarket
          requestedMarket = marketAddress
          val quote = resolveQuoteForMarket(markets.catalog.value.quotes, marketAddress)
          val rawRoom = activeRoom?.room?.value
          val matchesRoom = rawRoom != null && matchesRoomMarket(rawRoom, quote)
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
          if (quote != null) chart.loadCandles(quote, mutableUiState.value.timeframe)
        }
      }
      is TradeIntent.SelectTimeframe -> {
        mutableUiState.update { it.copy(timeframe = intent.timeframe) }
        mutableUiState.value.quote?.let { chart.loadCandles(it, intent.timeframe) }
        activeRoom?.onTimeframeChangedByUser(intent.timeframe)
        viewModelScope.launch { preferences.setChartRange(intent.timeframe.name) }
      }
      TradeIntent.LoadOlderCandles -> chart.loadOlderCandles()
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
      is TradeIntent.PrepareOrderFees -> orders.prepareOrderFees(intent.side)
      is TradeIntent.PrefetchOrderFees -> orders.prefetchOrderFees(intent.side)
      is TradeIntent.Submit -> orders.submitOrder(intent.side)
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
        if (sent) orders.dismissedAttempt = orders.orderAttempt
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
          mutableUiState.value.quote?.let { chart.loadCandles(it, targetTf) }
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
      is TradeIntent.ApplyRiskUsd -> chartEdits.applyRiskUsd(intent.side, intent.riskUsd)
      is TradeIntent.ApplyRiskPercent -> {
        val available = mutableUiState.value.quoteBalance ?: return
        if (available > 0.0)
          chartEdits.applyRiskUsd(intent.side, available * (intent.percent / 100.0))
      }
      is TradeIntent.UpdatePositionTpSlFromChart ->
        chartEdits.updatePositionTpSlFromChart(intent.takeProfit, intent.stopLoss)
      is TradeIntent.ReplaceLimitOrderFromChart ->
        chartEdits.replaceLimitOrderFromChart(intent.order, intent.newPrice)
      TradeIntent.ClearChartPositionNotice ->
        mutableUiState.update { it.copy(chartPositionNotice = null) }
      is TradeIntent.CreatePriceAlert ->
        chartEdits.createPriceAlert(intent.targetPrice, intent.notifyRoom)
      is TradeIntent.DeletePriceAlert -> chartEdits.deletePriceAlert(intent.alertId)
      TradeIntent.ClearAlertError -> mutableUiState.update { it.copy(alertError = null) }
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

  suspend fun followLiveChart() = chart.followLiveChart()

  private fun resolveQuoteForMarket(quotes: List<MarketQuote>, target: String?): MarketQuote? {
    if (quotes.isEmpty()) return null
    if (!target.isNullOrBlank()) {
      quotes.firstOrNull { it.market.id == target }?.let { return it }
      resolveRoomMarketQuote(quotes, target, target)?.let { return it }
    }
    return quotes.firstOrNull()
  }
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

