package xyz.mcxross.flare.feature.portfolio

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.failureMessage
import xyz.mcxross.flare.design.lateActionFailure
import xyz.mcxross.flare.feature.trade.paymentError
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.SessionRecapDao
import xyz.mcxross.flare.store.SessionRecapEntity
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.TradeAction

internal class PortfolioPositionController(
  private val accounts: AccountRepository,
  private val trading: TradingRepository,
  private val markets: MarketsRepository,
  private val marketDetails: MarketDetailsRepository,
  private val preferences: AppPreferences,
  private val showsNetworkFees: Boolean,
  private val feeToken: String,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<PortfolioUiState>,
  private val uiStateProvider: () -> StateFlow<PortfolioUiState>,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
  private val sessionRecapDao: SessionRecapDao? = null,
) {
  private var closeReviewJob: Job? = null
  private var closeReviewMarket: String? = null
  private var reviewedClose: ReviewedClose? = null
  private val liveBookMarket = MutableStateFlow<String?>(null)

  private class ReviewedClose(
    val market: String,
    val action: TradeAction.PlaceOrder,
    val review: OrderFeeReview,
    val atMs: Long,
  ) {
    fun fresh() = Clock.System.now().toEpochMilliseconds() - atMs < CLOSE_REVIEW_MS
  }

  fun managePosition(market: String) {
    val position = accounts.snapshot.value.positions.firstOrNull { it.marketId == market }
    val tpStr = exitPriceInput(position?.takeProfitTriggerPrice)
    val slStr = exitPriceInput(position?.stopLossTriggerPrice)
    local.update {
      it.copy(
        managedPositionMarket = market,
        takeProfitInput = tpStr,
        stopLossInput = slStr,
        positionTransaction = null,
        actionError = null,
      )
    }
    // The close's fee is usually ready by the time its confirmation opens.
    prepareClose(market)
  }

  fun dismissPositionManagement() {
    closeReviewJob?.cancel()
    reviewedClose = null
    local.update {
      it.copy(
        managedPositionMarket = null,
        takeProfitInput = "",
        stopLossInput = "",
        positionTransaction = null,
        actionError = null,
        closeReview = null,
        closeReviewLoading = false,
      )
    }
  }

  fun prepareCloseRequest(market: String) {
    local.update { it.copy(positionNotice = null) }
    showCloseFee(market)
  }

  fun requestClose(market: String) {
    local.update {
      it.copy(
        closingMarket = market,
        closedMarket = null,
        positionTransaction = null,
        positionNotice = null,
      )
    }
    closePosition(market)
  }

  fun cancelClose() {
    if (!local.value.busy) {
      local.update {
        it.copy(closingMarket = null, positionTransaction = null, actionError = null)
      }
    }
  }

  fun markCloseHandled() {
    local.update { it.copy(closedMarket = null) }
  }

  fun changeTakeProfit(value: String) {
    local.update {
      it.copy(takeProfitInput = decimalCharacters(value), positionTransaction = null)
    }
  }

  fun changeStopLoss(value: String) {
    local.update {
      it.copy(stopLossInput = decimalCharacters(value), positionTransaction = null)
    }
  }

  /** Shows the close's fee: the one already reviewed while it's current, else a fresh review. */
  private fun showCloseFee(market: String) {
    val reviewed = reviewedClose
    if (reviewed != null && reviewed.market == market && reviewed.fresh()) {
      local.update { it.copy(closeReview = reviewed.review, closeReviewLoading = false) }
    } else if (closeReviewJob?.isActive != true || closeReviewMarket != market) {
      prepareClose(market)
    }
  }

  /** The close's fee shows before it's confirmed; a review that fails just leaves the row empty. */
  private fun prepareClose(market: String) {
    closeReviewJob?.cancel()
    closeReviewMarket = market
    reviewedClose = null
    local.update {
      it.copy(closeReview = null, closeReviewLoading = showsNetworkFees)
    }
    if (!showsNetworkFees) return
    closeReviewJob = scope.launch {
      val reviewed = runSuspendCatching { reviewClose(market) }.getOrNull()
      reviewedClose = reviewed
      local.update { it.copy(closeReview = reviewed?.review, closeReviewLoading = false) }
    }
  }

  private suspend fun reviewClose(market: String): ReviewedClose? {
    val review =
      withContext(Dispatchers.Default) { trading.prepareOrderFees { listOf(closeOrder(market)) } }
        ?: return null
    val action = review.actions.single() as TradeAction.PlaceOrder
    return ReviewedClose(market, action, review, Clock.System.now().toEpochMilliseconds())
  }

  /**
   * Closes with the reviewed order while its price is still current, else reviews again first.
   * Flare covers the fee when it can; otherwise the wallet pays without asking again.
   */
  private fun closePosition(market: String) =
    launchAction("Your position stayed open.") {
      // A review already under way is about to be current, so it's awaited, not repeated.
      if (closeReviewMarket == market) closeReviewJob?.join() else closeReviewJob?.cancel()
      val reviewed =
        reviewedClose?.takeIf { it.market == market && it.fresh() }
          ?: if (showsNetworkFees) {
            local.update { it.copy(closeReviewLoading = true) }
            try {
              runSuspendCatching { reviewClose(market) }.getOrNull()
            } finally {
              local.update { it.copy(closeReviewLoading = false) }
            }
          } else null
      reviewedClose = null
      val prompt = VaultPrompt("Close position", "Confirm your identity")
      if (reviewed == null) {
        coroutineScope {
          val accountRead = readAccount()
          trading.confirmedAction(prompt) {
            executePositionActionInternal(
              closeOrder(market),
              FeePayment.WALLET_FALLBACK,
              accountRead,
            )
          }
        }
        return@launchAction
      }
      val review = reviewed.review
      local.update { it.copy(closeReview = review) }
      review.paymentError(feeToken)?.let { error(it) }
      coroutineScope {
        val accountRead = readAccount()
        trading.confirmedOrderFees(review, review.canSelfPay, prompt) {
          executePositionActionInternal(reviewed.action, FeePayment.SPONSORED, accountRead)
        }
      }
    }

  /**
   * The whole position in [market], sold or bought back at the market within the slippage limit.
   */
  private suspend fun closeOrder(market: String): TradeAction.PlaceOrder {
    val uiState = uiStateProvider().value
    val position =
      uiState.account.positions.firstOrNull { it.marketId == market }
        ?: error("This position is no longer open")
    val quote = marketQuote(position.marketId)
    // A book the position screen keeps live is already current; any other is read now.
    val current = marketDetails.details.value
    if (
      liveBookMarket.value != market ||
        current.market != market ||
        current.stale ||
        current.orderBook == null
    )
      marketDetails.refresh(position.marketId)
    val details = marketDetails.details.value
    require(!details.stale && details.orderBook != null) {
      "A live order book is required to close a position"
    }
    val slippage = preferences.values.first().slippageBps
    val order =
      OrderRequest(
        marketId = position.marketId,
        side = if (position.isLong) OrderSide.SELL else OrderSide.BUY,
        type = OrderType.MARKET,
        size = position.absoluteSize,
        reduceOnly = true,
        slippageBps = slippage,
      )
    val checked =
      (quote.market.rules.check(order, details.orderBook) as? OrderCheck.Valid)?.order
        ?: error("The exact position size cannot be aligned to the current market precision")
    val subaccount = checkNotNull(uiState.account.account)
    return TradeAction.PlaceOrder(subaccount, quote.market, checked)
  }

  fun setTpSl() =
    launchAction("Your exits weren’t changed.") {
      local.update { it.copy(closingMarket = null) }
      val position = managedPosition()
      val quote = marketQuote(position.marketId)
      val state = local.value
      require(state.takeProfitInput.isNotBlank() || state.stopLossInput.isNotBlank()) {
        "Enter a take-profit or stop-loss price"
      }
      // Only the exits that changed are replaced; the others stay as they are.
      val (takeProfit, stopLoss) = exitChanges(state.takeProfitInput, state.stopLossInput, position)
      require(takeProfit != null || stopLoss != null) { "These exits are already set" }
      quote.market.rules.checkExitPrices(takeProfit, stopLoss)?.let {
        throw IllegalArgumentException(it)
      }
      val subaccount = checkNotNull(uiStateProvider().value.account.account)
      coroutineScope {
        val accountRead = readAccount()
        trading.confirmedAction(VaultPrompt("Manage position", "Confirm your identity")) {
          executePositionActionInternal(
            TradeAction.SetPositionTpSl(
              account = subaccount,
              market = quote.market,
              takeProfitTrigger = takeProfit,
              takeProfitLimit = takeProfit,
              stopLossTrigger = stopLoss,
              stopLossLimit = stopLoss,
            ),
            FeePayment.WALLET_FALLBACK,
            accountRead,
          )
        }
      }
    }

  /** Re-reads the account while the person confirms, so the prompt needn't wait for it. */
  private fun CoroutineScope.readAccount(): Deferred<Result<Unit>> = async {
    runSuspendCatching { accounts.refresh() }
  }

  /**
   * Nothing signs until [accountRead] lands; a failed read stops the action there. Once the action
   * is sent the person carries on: a close leaves its sheet, and exits stop the spinner.
   */
  private suspend fun executePositionActionInternal(
    action: TradeAction,
    feePayment: FeePayment,
    accountRead: Deferred<Result<Unit>>,
  ) {
    accountRead.await().getOrThrow()
    val closing = local.value.closingMarket.takeIf { action is TradeAction.PlaceOrder }
    val closedSnapshot = closing?.let { mkt ->
      uiStateProvider().value.account.positions.firstOrNull { it.marketId == mkt }
    }
    val closedQuote = closing?.let { mkt ->
      markets.catalog.value.quotes.firstOrNull { it.market.id == mkt }
    }
    val exits = action is TradeAction.SetPositionTpSl
    var sent = false
    var terminal: ActionState? = null
    trading
      .execute(
        action = action,
        prompt = VaultPrompt("Manage position", "Confirm your identity"),
        feePayment = feePayment,
      )
      .collect { transaction ->
        terminal = transaction
        if (!sent) local.update { it.copy(positionTransaction = transaction) }
        if (!sent && transaction is ActionState.Pending) {
          sent = true
          local.update {
            when {
              closing != null ->
                it.copy(
                  closingMarket = null,
                  closedMarket = closing,
                  closingPositions = it.closingPositions + closing,
                  busy = false,
                )
              exits -> it.copy(exitsSettling = true, busy = false)
              else -> it.copy(busy = false)
            }
          }
        }
      }
    fun settled() = local.update {
      it.copy(
        closingPositions =
          closing?.let { market -> it.closingPositions - market } ?: it.closingPositions,
        exitsSettling = it.exitsSettling && !exits,
      )
    }
    when (val outcome = terminal) {
      is ActionState.Committed -> {
        if (closing != null && !sent)
          local.update { it.copy(closingMarket = null, closedMarket = closing) }
        if (closing != null && closedSnapshot != null && sessionRecapDao != null) {
          val now = Clock.System.now().toEpochMilliseconds()
          val exitPrice = closedQuote?.markPrice
          val signedSize = closedSnapshot.size.toDoubleOrNull()
          val entry = closedSnapshot.entryPrice
          val pnlUsd =
            if (exitPrice != null && signedSize != null && entry > 0.0) {
              (exitPrice - entry) * signedSize
            } else null
          val roePercent =
            if (exitPrice != null && entry > 0.0) {
              ((exitPrice - entry) / entry) *
                (if (closedSnapshot.isLong) 1.0 else -1.0) *
                closedSnapshot.leverage.coerceAtLeast(1) *
                100.0
            } else null
          val symbol = closedQuote?.market?.symbol ?: closing
          val recap =
            SessionRecapEntity(
              id = "close_${closing}_$now",
              kind = "TRADE",
              symbol = symbol,
              marketId = closing,
              side = if (closedSnapshot.isLong) "LONG" else "SHORT",
              leverage = closedSnapshot.leverage,
              entryPrice = entry.takeIf { it > 0.0 },
              exitPrice = exitPrice?.takeIf { it > 0.0 },
              sizeLabel = "${closedSnapshot.absoluteSize} $symbol",
              pnlUsd = pnlUsd,
              roePercent = roePercent,
              rMultiple = null,
              roomCode = null,
              participantCount = null,
              drawingCount = null,
              durationSeconds = null,
              createdAtMs = now,
            )
          scope.launch { runSuspendCatching { sessionRecapDao.upsert(recap) } }
        }
        // Landed: "Closing…" and settling exits clear once the account shows it, or in time.
        scope.launch {
          delay(SETTLE_TIMEOUT_MS)
          settled()
        }
        accounts.refresh()
      }
      is ActionState.Failed -> {
        settled()
        // The close's sheet has gone, so the positions say what happened.
        if (sent && closing != null) {
          local.update {
            it.copy(
              positionNotice =
                lateActionFailure(outcome.failureMessage(feeToken), "Your position stayed open."),
            )
          }
          return
        }
        error(outcome.failureMessage(feeToken))
      }
      else -> settled()
    }
  }

  private suspend fun marketQuote(market: String) =
    (markets.catalog.value.quotes.firstOrNull { it.market.id == market }
      ?: run {
        markets.refresh()
        markets.catalog.value.quotes.firstOrNull { it.market.id == market }
      }) ?: error("Market metadata is unavailable")

  private fun managedPosition() =
    uiStateProvider().value.account.positions.firstOrNull {
      it.marketId == local.value.managedPositionMarket
    } ?: error("Select an open position")

  /** Keeps [market]'s book live while its position is on screen, so closing needn't wait for it. */
  suspend fun followPositionBook(market: String) {
    try {
      liveBookMarket.value = market
      marketDetails.refresh(market)
      marketDetails.connectLive(market)
    } finally {
      liveBookMarket.compareAndSet(market, null)
    }
  }

  private companion object {
    /** A reviewed close keeps its price bound this long before confirming reviews it again. */
    const val CLOSE_REVIEW_MS = 30_000L

    /** How long a landed close or exit change shows as settling while the account catches up. */
    const val SETTLE_TIMEOUT_MS = 20_000L
  }
}
