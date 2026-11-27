package xyz.mcxross.flare.venue.decibel

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.decibel.api.TransactionState
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.store.operationName
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.SelfPayOffer

/** The key an action needs: the owner key for custody, the device trading key for trading. */
internal enum class TradingSigner {
  OWNER,
  API,
}

/** Decibel's trading, which the account repository also drives with Decibel's own commands. */
interface DecibelTrading : xyz.mcxross.flare.data.TradingRepository {
  suspend fun warmFundingFees() = Unit

  suspend fun estimateCommandFee(command: DecibelCommand): NetworkFee? = null

  fun executeCommand(
    command: DecibelCommand,
    prompt: VaultPrompt,
    feePayment: xyz.mcxross.flare.data.FeePayment = xyz.mcxross.flare.data.FeePayment.SPONSORED,
    onPrepared: suspend (String) -> Unit = {},
  ): Flow<ActionState>
}

/** Marks work the person already confirmed, so the signatures inside it don't ask again. */
internal class ConfirmedAction : AbstractCoroutineContextElement(ConfirmedAction) {
  companion object Key : CoroutineContext.Key<ConfirmedAction>
}

internal object JournalState {
  const val PREPARED = "PREPARED"
  const val SUBMITTING = "SUBMITTING"
  const val PENDING = "PENDING"
  const val RECONCILING = "RECONCILING"
  const val RECONCILE_REQUIRED = "RECONCILE_REQUIRED"
}

internal suspend fun <T> confirmedTradingAction(
  preferences: AppPreferences,
  wallets: AptosSigningWallet,
  prompt: VaultPrompt,
  block: suspend () -> T,
): T {
  if (
    currentCoroutineContext()[ConfirmedAction] == null &&
      preferences.values.first().confirmTransactions
  ) {
    wallets.confirmIdentity(prompt)
  }
  return withContext(ConfirmedAction()) { block() }
}

internal suspend fun TransactionJournalDao.updateState(hash: String, state: String) {
  val current = find(hash) ?: return
  upsert(current.copy(state = state, updatedAtMs = Clock.System.now().toEpochMilliseconds()))
}

/**
 * The capability boundary: creating accounts, moving collateral, and changing who may trade stay
 * with the owner key. Everything a trader does during a session uses the device trading key.
 */
internal fun DecibelCommand.requiredSigner(): TradingSigner =
  when (this) {
    DecibelCommand.CreateSubaccount,
    is DecibelCommand.Deposit,
    is DecibelCommand.Withdraw,
    is DecibelCommand.TransferCollateral,
    is DecibelCommand.DelegateTrading,
    is DecibelCommand.RevokeDelegation,
    is DecibelCommand.ApproveMaxBuilderFee,
    is DecibelCommand.RevokeMaxBuilderFee,
    is DecibelCommand.ApproveMaxSpotBuilderFee,
    is DecibelCommand.RevokeMaxSpotBuilderFee,
    is DecibelCommand.ContributeToVault,
    is DecibelCommand.PledgeCollateral,
    is DecibelCommand.RedeemFromVault -> TradingSigner.OWNER
    is DecibelCommand.ConfigureMarket,
    is DecibelCommand.PlaceOrder,
    is DecibelCommand.PlaceSpotOrder,
    is DecibelCommand.PlaceTwapOrder,
    is DecibelCommand.CancelOrder,
    is DecibelCommand.CancelSpotOrder,
    is DecibelCommand.CancelTwapOrder,
    is DecibelCommand.CancelPositionTpSl,
    is DecibelCommand.SetPositionTpSl -> TradingSigner.API
  }

internal fun DecibelCommand.journalName(): String =
  when (this) {
    DecibelCommand.CreateSubaccount -> "CREATE_SUBACCOUNT"
    is DecibelCommand.Deposit -> "DEPOSIT"
    is DecibelCommand.Withdraw -> "WITHDRAW"
    is DecibelCommand.TransferCollateral -> "TRANSFER_COLLATERAL"
    is DecibelCommand.PledgeCollateral -> "PLEDGE_COLLATERAL"
    is DecibelCommand.DelegateTrading -> "DELEGATE_TRADING"
    is DecibelCommand.RevokeDelegation -> "REVOKE_DELEGATION"
    is DecibelCommand.ConfigureMarket -> "CONFIGURE_MARKET"
    is DecibelCommand.PlaceOrder -> "PLACE_ORDER"
    is DecibelCommand.PlaceSpotOrder -> "PLACE_SPOT_ORDER"
    is DecibelCommand.PlaceTwapOrder -> "PLACE_TWAP_ORDER"
    is DecibelCommand.CancelOrder -> "CANCEL_ORDER"
    is DecibelCommand.CancelSpotOrder -> "CANCEL_SPOT_ORDER"
    is DecibelCommand.CancelTwapOrder -> "CANCEL_TWAP_ORDER"
    is DecibelCommand.CancelPositionTpSl -> "CANCEL_POSITION_TP_SL"
    is DecibelCommand.SetPositionTpSl -> "SET_POSITION_TP_SL"
    is DecibelCommand.ApproveMaxBuilderFee -> "APPROVE_MAX_BUILDER_FEE"
    is DecibelCommand.RevokeMaxBuilderFee -> "REVOKE_MAX_BUILDER_FEE"
    is DecibelCommand.ApproveMaxSpotBuilderFee -> "APPROVE_MAX_SPOT_BUILDER_FEE"
    is DecibelCommand.RevokeMaxSpotBuilderFee -> "REVOKE_MAX_SPOT_BUILDER_FEE"
    is DecibelCommand.ContributeToVault -> "CONTRIBUTE_TO_VAULT"
    is DecibelCommand.RedeemFromVault -> "REDEEM_FROM_VAULT"
  }

internal fun PendingTransactionEntity.toDomain(): xyz.mcxross.flare.data.PendingTransaction =
  xyz.mcxross.flare.data.PendingTransaction(
    hash = hash,
    network = network,
    operation = operationName,
    state = state,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
  )

internal fun DecibelCommand.subaccountAddress(): String? =
  when (this) {
    DecibelCommand.CreateSubaccount -> null
    is DecibelCommand.Deposit -> subaccount
    is DecibelCommand.Withdraw -> subaccount
    is DecibelCommand.TransferCollateral -> subaccount
    is DecibelCommand.PledgeCollateral -> subaccount
    is DecibelCommand.DelegateTrading -> subaccount
    is DecibelCommand.RevokeDelegation -> subaccount
    is DecibelCommand.ConfigureMarket -> subaccount
    is DecibelCommand.PlaceOrder -> subaccount
    is DecibelCommand.PlaceSpotOrder -> subaccount
    is DecibelCommand.PlaceTwapOrder -> subaccount
    is DecibelCommand.CancelOrder -> subaccount
    is DecibelCommand.CancelSpotOrder -> subaccount
    is DecibelCommand.CancelTwapOrder -> subaccount
    is DecibelCommand.CancelPositionTpSl -> subaccount
    is DecibelCommand.SetPositionTpSl -> subaccount
    is DecibelCommand.ApproveMaxBuilderFee -> subaccount
    is DecibelCommand.RevokeMaxBuilderFee -> subaccount
    is DecibelCommand.ApproveMaxSpotBuilderFee -> subaccount
    is DecibelCommand.RevokeMaxSpotBuilderFee -> subaccount
    is DecibelCommand.ContributeToVault -> subaccount
    is DecibelCommand.RedeemFromVault -> subaccount
  }

internal fun TransactionState.toActionState(): ActionState =
  when (this) {
    TransactionState.Simulating -> ActionState.Simulating
    TransactionState.AwaitingAuthorization -> ActionState.AwaitingAuthorization
    TransactionState.Submitting -> ActionState.Submitting
    is TransactionState.Pending -> ActionState.Pending(hash)
    is TransactionState.Committed -> ActionState.Committed(hash)
    is TransactionState.Failed ->
      ActionState.Failed(
        message = message,
        reference = hash,
        committed = committed,
        definitelyNotSubmitted = definitelyNotSubmitted,
        selfPay = selfPayEstimateOctas?.let { SelfPayOffer(it, selfPayReserveOctas) },
      )
  }

internal fun DecibelCommand.isFundingTransfer(): Boolean =
  this is DecibelCommand.Deposit ||
    this is DecibelCommand.Withdraw ||
    this is DecibelCommand.TransferCollateral
