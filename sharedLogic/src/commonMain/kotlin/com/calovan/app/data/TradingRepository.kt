package com.calovan.app.data

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.security.VaultPrompt
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OpenOrder
import com.calovan.app.venue.model.TradeAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable

@Serializable
enum class FeePayment {
  SPONSORED,
  SELF_PAY,
  /** Transfers may retry a definite sponsor rejection within the same authorization. */
  AUTOMATIC,
  /** Trading actions: a definite sponsor rejection is paid by the wallet without asking again. */
  WALLET_FALLBACK,
}

data class PendingTransaction(
  val hash: String,
  val network: String,
  val operation: String,
  val state: String,
  val createdAtMs: Long,
  val updatedAtMs: Long,
)

data class ExactAssetBalance(val total: String, val available: String)

data class ReconciliationResult(val finalized: Int, val unresolved: Int)

/** Public fee consent; the venue binds [reviewId] to the reviewed account and actions. */
data class OrderFeeReview(
  val reviewId: String,
  val actions: List<TradeAction>,
  val maximumPerTransaction: ULong,
  val maximumTotal: ULong,
  val tradingKeyBalance: ULong?,
  val tradingKeyAddress: String,
  /** Deployment policy; null means that availability could not be established. */
  val sponsorshipAvailable: Boolean? = null,
  /** Null while a prerequisite transaction prevents a truthful complete-order estimate. */
  val estimatedFee: ULong? = null,
  val feePayerAddress: String = tradingKeyAddress,
  val feePayerBalance: ULong? = tradingKeyBalance,
  val ownerPaysFees: Boolean = false,
  /** Buffered signed fee reserve for the first phase; later phases are checked after simulation. */
  val requiredReserve: ULong? = null,
  /** False when a local payer's exact transaction could not be simulated successfully. */
  val localFeeReady: Boolean? = null,
) {
  val canSelfPay: Boolean
    get() =
      localFeeReady != false &&
        feePayerBalance?.let { it >= (requiredReserve ?: maximumTotal) } == true

  val isPaymentBlocked: Boolean
    get() = sponsorshipAvailable == false && !canSelfPay

  val fundingDeficit: ULong?
    get() = feePayerBalance?.let {
      val required = requiredReserve ?: maximumTotal
      if (it < required) required - it else 0uL
    }
}

sealed interface CancelOrdersUpdate {
  data class Sent(val orderIds: Set<String>) : CancelOrdersUpdate

  data class Failed(val orderIds: Set<String>, val failure: ActionState.Failed) : CancelOrdersUpdate
}

/**
 * Sends the person's actions to the exchange and follows them to an outcome. Every action is
 * journaled before it is sent, so an uncertain outcome is reconciled rather than sent twice.
 */
interface TradingRepository {
  val pendingTransactions: Flow<List<PendingTransaction>>

  /**
   * Signs with the key the action requires: the owner key for custody and delegation, the device
   * trading key for everything else. Callers describe the action, never the key.
   */
  fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment = FeePayment.SPONSORED,
    onPrepared: suspend (String) -> Unit = {},
  ): Flow<ActionState>

  /** Cancels a set of open orders, reporting each submitted batch/order and any failure. */
  fun cancelOrders(
    account: String,
    orders: List<OpenOrder>,
    prompt: VaultPrompt,
    feePayment: FeePayment = FeePayment.WALLET_FALLBACK,
    resolveKind: (OpenOrder) -> MarketKind = { it.kind },
  ): Flow<CancelOrdersUpdate> = flow {
    for (order in orders) {
      val action =
        if (order.isPositionTpSl) {
          TradeAction.CancelPositionTpSl(account, order.marketId, order.orderId)
        } else {
          TradeAction.CancelOrder(account, order.marketId, order.orderId, resolveKind(order))
        }
      var failed: ActionState.Failed? = null
      execute(action, prompt, feePayment).collect { state ->
        if (state is ActionState.Pending) emit(CancelOrdersUpdate.Sent(setOf(order.orderId)))
        if (state is ActionState.Failed) failed = state
      }
      failed?.let { emit(CancelOrdersUpdate.Failed(setOf(order.orderId), it)) }
    }
  }

  /** Reads a bounded fee budget without requesting wallet authorization or signing. */
  suspend fun prepareOrderFees(actions: List<TradeAction>): OrderFeeReview? = null

  /** As [prepareOrderFees], reading the account while [actions] are still being worked out. */
  suspend fun prepareOrderFees(actions: suspend () -> List<TradeAction>): OrderFeeReview? =
    prepareOrderFees(actions())

  /** Authorizes the reviewed order once, including only the explicitly accepted fee fallback. */
  suspend fun <T> confirmedOrderFees(
    review: OrderFeeReview,
    allowSelfPay: Boolean,
    prompt: VaultPrompt,
    block: suspend () -> T,
  ): T = confirmedAction(prompt, block)

  suspend fun transactionStatus(reference: String): ActionState

  /** The fee token the owner wallet holds, which pays an owner action's fee if Flare can't. */
  suspend fun ownerFeeBalance(): ULong = error("The owner wallet's balance isn't available")

  suspend fun assetBalanceDecimal(accountAddress: String, symbol: String): ExactAssetBalance =
    error("Exact asset balances are unavailable")

  suspend fun baseAssetBalance(accountAddress: String, symbol: String): Double = 0.0

  /** [baseAssetBalance] for each of [symbols]; a symbol whose read fails is left out. */
  suspend fun baseAssetBalances(accountAddress: String, symbols: List<String>): Map<String, Double> =
    symbols
      .mapNotNull { symbol ->
        runSuspendCatching { symbol to baseAssetBalance(accountAddress, symbol) }.getOrNull()
      }
      .toMap()

  /** Sends [amount] of the fee token from the owner wallet to the device trading key. */
  fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState>

  suspend fun reconcilePending(): ReconciliationResult

  /**
   * Confirms one user action that signs several transactions, so the person authenticates once for
   * the action rather than once per signature.
   */
  suspend fun <T> confirmedAction(prompt: VaultPrompt, block: suspend () -> T): T = block()
}

/** A declined fee only fails an action when the wallet can't pay it either. */
fun ActionState.Failed.failureMessage(feeToken: String): String =
  if (selfPay != null) "Add $feeToken to cover network fees." else message
