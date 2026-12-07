package com.calovan.app.feature.trade

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.FeePayment
import com.calovan.app.data.TradingRepository
import com.calovan.app.design.actionFailure
import com.calovan.app.design.lateActionFailure
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.isAuthorizationCancelled
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderRequest
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType
import com.calovan.app.venue.model.TradeAction
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TradeOrderController(
  private val trading: TradingRepository,
  private val accounts: AccountRepository,
  private val preferences: AppPreferences,
  private val activeRoom: ActiveRoomController?,
  private val scope: CoroutineScope,
  private val mutableUiState: MutableStateFlow<TradeUiState>,
  private val syncPositionLeverage: () -> Unit,
) {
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
  var orderAttempt = 0L
  var dismissedAttempt = 0L

  fun invalidateFeeReview() {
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

  fun prefetchOrderFees(side: OrderSide) {
    val state = mutableUiState.value
    if (state.orderBusy || state.feeReviewLoading) return
    if (feeReviewInput == state.orderInputIdentity(side)) return
    reviewOrderFees(side, shown = false)
  }

  /**
   * Opens the review: with the fee already reviewed for this exact order while it's current, else
   * once a review now under way lands, else after a new one.
   */
  fun prepareOrderFees(side: OrderSide) {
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
    feeReviewJob = scope.launch {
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

  fun submitOrder(side: OrderSide) {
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
    scope.launch {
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
                  "Calovan is still confirming an earlier action. Try again in a moment."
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
                    SessionRecap(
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
}

/** A fee reviewed while the order was edited stays usable this long once its review opens. */
private const val FEE_REVIEW_REUSE_MS = 30_000L
