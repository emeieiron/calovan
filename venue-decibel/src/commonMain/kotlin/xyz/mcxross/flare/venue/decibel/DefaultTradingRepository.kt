package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.ExactAssetBalance
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.ReconciliationResult
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.decibel.model.isLong
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.kaptos.Aptos

class DefaultTradingRepository(
  database: FlareDatabase,
  private val client: DecibelClient,
  aptos: Aptos,
  private val wallets: AptosSigningWallet,
  private val sessions: SessionRepository,
  gasSponsorship: GasSponsorshipRepository,
  runtime: FlareRuntimeConfig,
  private val preferences: AppPreferences,
  submissionGate: AptosSubmissionGate,
  feeMetadata: FundingFeeMetadata = FundingFeeMetadata(aptos),
) : DecibelTrading {
  private val journal: TransactionJournalDao = database.transactionJournalDao()
  private val submissionMutex = submissionGate.mutex

  @OptIn(ExperimentalCoroutinesApi::class)
  override val pendingTransactions: Flow<List<PendingTransaction>> =
    preferences.values
      .map { it.activeProfileId }
      .distinctUntilChanged()
      .flatMapLatest { profileId ->
        journal.observePending(runtime.network.name, profileId).map { entries ->
          entries.map(PendingTransactionEntity::toDomain)
        }
      }
      .distinctUntilChanged()

  private val feeEstimator =
    DecibelOrderFeeEstimator(
      client = client,
      aptos = aptos,
      wallets = wallets,
      sessions = sessions,
      gasSponsorship = gasSponsorship,
      preferences = preferences,
      feeMetadata = feeMetadata,
    )

  private val reconciler =
    DecibelTransactionReconciler(
      journal = journal,
      aptos = aptos,
      gasSponsorship = gasSponsorship,
      runtime = runtime,
      preferences = preferences,
    )

  private val executor =
    DecibelCommandExecutor(
      journal = journal,
      client = client,
      aptos = aptos,
      wallets = wallets,
      sessions = sessions,
      gasSponsorship = gasSponsorship,
      runtime = runtime,
      preferences = preferences,
      submissionMutex = submissionMutex,
      feeEstimator = feeEstimator,
      reconciler = reconciler,
      pendingTransactions = pendingTransactions,
    )

  private val topUp =
    DecibelTradingKeyTopUp(
      journal = journal,
      client = client,
      aptos = aptos,
      wallets = wallets,
      sessions = sessions,
      runtime = runtime,
      preferences = preferences,
      submissionMutex = submissionMutex,
    )

  override suspend fun prepareOrderFees(actions: List<TradeAction>): OrderFeeReview? =
    prepareOrderFees {
      actions
    }

  override suspend fun prepareOrderFees(
    actions: suspend () -> List<TradeAction>,
  ): OrderFeeReview? = feeEstimator.prepareOrderFees(actions)

  override suspend fun <T> confirmedOrderFees(
    review: OrderFeeReview,
    allowSelfPay: Boolean,
    prompt: VaultPrompt,
    block: suspend () -> T,
  ): T = feeEstimator.confirmedOrderFees(review, allowSelfPay, prompt, block)

  override suspend fun warmFundingFees() = feeEstimator.warmFundingFees()

  override suspend fun estimateCommandFee(command: DecibelCommand): NetworkFee? =
    feeEstimator.estimateCommandFee(command)

  override fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> = flow {
    val command =
      try {
        action.toDecibelCommand(client.config.deployment.usdcMetadataAddress)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        emit(
          ActionState.Failed(
            error.message ?: "This action isn’t available",
            definitelyNotSubmitted = true,
          ),
        )
        return@flow
      }
    if (command is DecibelCommand.SetPositionTpSl) {
      emitAll(setPositionTpSl(command, prompt, feePayment, onPrepared))
    } else {
      emitAll(executeCommand(command, prompt, feePayment, onPrepared))
    }
  }

  private fun setPositionTpSl(
    command: DecibelCommand.SetPositionTpSl,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> {
    val kinds =
      setOfNotNull(
        ExitKind.TAKE_PROFIT.takeIf { command.takeProfitTrigger != null },
        ExitKind.STOP_LOSS.takeIf { command.stopLossTrigger != null },
      )
    return ExitReplacement(
        openExits = { exitsOf(command.subaccount, command.market, kinds, prompt) },
        cancel = { exit ->
          // Part of the change already confirmed, so it doesn't ask again.
          withContext(ConfirmedAction()) {
            val asExit =
              DecibelCommand.CancelPositionTpSl(command.subaccount, command.market, exit.orderId)
            val asOrder =
              DecibelCommand.CancelOrder(command.subaccount, command.market, exit.orderId)
            // Exits Decibel keeps for the position cancel as exits, ones on the book as orders. One
            // refused before it was ever sent, as in simulation, costs nothing, so the other is
            // tried.
            val (first, second) = if (exit.isPositionTpSl) asExit to asOrder else asOrder to asExit
            val result = executeCommand(first, prompt, feePayment).last()
            if (result is ActionState.Failed && result.reference == null && !result.committed) {
              executeCommand(second, prompt, feePayment).last()
            } else {
              result
            }
          }
        },
      )
      .replace(executeCommand(command, prompt, feePayment, onPrepared))
  }

  /** The open exits of [kinds] guarding the position in [market], read just now. */
  private suspend fun exitsOf(
    subaccount: String,
    market: String,
    kinds: Set<ExitKind>,
    prompt: VaultPrompt,
  ): List<OpenOrder> {
    val session = sessions.ensureTrading(subaccount, prompt.copy(requireFreshAuthorization = false))
    return sessions
      .bind(
        session,
        flow {
          val position =
            client.accounts.positions(subaccount, market).firstOrNull { !it.isDeleted }
              ?: return@flow emit(emptyList())
          val orders = client.accounts.openOrders(subaccount).items.map { it.toOpenOrder() }
          emit(
            orders.exitsFor(market, closesWithBuy = !position.isLong).filter {
              it.exitKind in kinds
            },
          )
        },
      )
      .first()
  }

  override fun executeCommand(
    command: DecibelCommand,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> =
    executor.executeCommand(command, prompt, feePayment, onPrepared).map {
      it.translateDecibelFailureState()
    }

  override suspend fun <T> confirmedAction(prompt: VaultPrompt, block: suspend () -> T): T =
    confirmedTradingAction(preferences, wallets, prompt, block)

  override suspend fun transactionStatus(reference: String): ActionState =
    reconciler.transactionStatus(reference)

  override suspend fun tradingKeyFeeBalance(): ULong = topUp.tradingKeyFeeBalance()

  override suspend fun ownerFeeBalance(): ULong = topUp.ownerFeeBalance()

  override suspend fun assetBalanceDecimal(
    accountAddress: String,
    symbol: String,
  ): ExactAssetBalance = topUp.assetBalanceDecimal(accountAddress, symbol)

  override suspend fun baseAssetBalance(accountAddress: String, symbol: String): Double =
    assetBalanceDecimal(accountAddress, symbol).available.toDouble()

  override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> =
    topUp.topUpTradingKey(amount, prompt)

  override suspend fun reconcilePending(): ReconciliationResult = reconciler.reconcilePending()
}
