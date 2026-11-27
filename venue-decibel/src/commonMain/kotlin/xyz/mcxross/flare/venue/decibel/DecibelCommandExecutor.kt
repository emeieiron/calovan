package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import xyz.mcxross.flare.aptos.transaction.AptosSimulationIdentity
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.decibel.api.TransactionState
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.store.journalOperation
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.kaptos.Aptos
import xyz.mcxross.kaptos.account.Account
import xyz.mcxross.kaptos.account.AccountAsset
import xyz.mcxross.kaptos.model.AccountAddress
import xyz.mcxross.kaptos.model.AptosResult
import xyz.mcxross.kaptos.model.TransactionOptions
import xyz.mcxross.kaptos.util.APTOS_COIN

internal class DecibelCommandExecutor(
  private val journal: TransactionJournalDao,
  private val client: DecibelClient,
  private val aptos: Aptos,
  private val wallets: AptosSigningWallet,
  private val sessions: SessionRepository,
  private val gasSponsorship: GasSponsorshipRepository,
  private val runtime: FlareRuntimeConfig,
  private val preferences: AppPreferences,
  private val submissionMutex: Mutex,
  private val feeEstimator: DecibelOrderFeeEstimator,
  private val reconciler: DecibelTransactionReconciler,
  private val pendingTransactions: Flow<List<PendingTransaction>>,
) {
  fun executeCommand(
    command: DecibelCommand,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> = flow {
    // An action the person confirmed while an earlier one is still settling waits its turn: the
    // next transaction's sequence number exists only once that one lands.
    submissionMutex.lock()

    var preparedHash: String? = null
    try {
      val selected = preferences.values.first()
      val orderPlan = currentCoroutineContext()[ConfirmedOrderFees]
      val orderPhase = orderPlan?.nextCommand ?: 0
      if (orderPlan != null) {
        check(orderPlan.completedCommands == orderPhase) {
          "An earlier order phase did not complete. Review the order again."
        }
        feeEstimator.verifyOrderFees(orderPlan)
        check(orderPlan.commands.getOrNull(orderPlan.nextCommand) == command) {
          "The order changed after network fees were reviewed"
        }
        check(feePayment == FeePayment.SPONSORED) { "Use the reviewed order fee choice" }
        orderPlan.nextCommand++
      }
      val automatic = feePayment == FeePayment.AUTOMATIC
      val walletFallback = feePayment == FeePayment.WALLET_FALLBACK
      val boundedFallback = automatic || walletFallback || orderPlan?.allowSelfPay == true
      require(!automatic || command.isFundingTransfer()) {
        "Automatic fee fallback is limited to transfers"
      }
      require(!walletFallback || command.requiredSigner() == TradingSigner.API) {
        "Wallet fee fallback is limited to trading actions"
      }
      val generation = wallets.authorizationGeneration
      wallets.requireAuthorization(generation)
      val signer = command.requiredSigner()
      when (signer) {
        TradingSigner.OWNER ->
          check(selected.ownerAddress != null) { "Use a device that holds the owner key" }
        TradingSigner.API ->
          check(selected.apiWalletAddress != null) { "Finish setting up trading on this device" }
      }
      val subaccount = command.subaccountAddress()
      require(
        subaccount == null || selected.selectedSubaccount?.sameAptosAddress(subaccount) == true,
      ) {
        "The selected account changed. Review the action again."
      }
      // Trading keys sign silently unless the person asked to confirm each action (the default).
      // Owner actions already authenticate on their own, every time.
      if (
        signer == TradingSigner.API &&
          selected.confirmTransactions &&
          currentCoroutineContext()[ConfirmedAction] == null
      ) {
        wallets.confirmIdentity(prompt)
      }
      val activeSession =
        if (signer == TradingSigner.API) {
          sessions.ensureTrading(
            checkNotNull(subaccount),
            prompt.copy(requireFreshAuthorization = false),
          )
        } else {
          // A prompt that asks for fresh authorization signs in again; otherwise the owner session
          // this visit already holds is reused.
          sessions.ensureOwner(
            subaccount,
            if (automatic) prompt.copy(requireFreshAuthorization = false) else prompt,
          )
        }
      emitAll(
        sessions.bind(
          activeSession,
          flow {
            reconciler.reconcilePending()
            check(
              pendingTransactions.first().none {
                it.operation == command.journalName() || it.operation == "SWAP"
              },
            ) {
              "An earlier transaction is pending. Check Activity before trying again."
            }
            withSigner(signer, prompt.copy(requireFreshAuthorization = false)) { account ->
              check(
                activeSession.walletAddress?.equals(
                  account.accountAddress.toString(),
                  ignoreCase = true,
                ) == true,
              ) {
                "The authenticated Worker session does not match the selected signing wallet"
              }
              var payment =
                if (orderPlan?.review?.sponsorshipAvailable == false) {
                  check(orderPlan.allowSelfPay) {
                    "Allow the reviewed APT network fee before confirming"
                  }
                  FeePayment.SELF_PAY
                } else if (automatic || walletFallback) FeePayment.SPONSORED else feePayment
              val initialOptions =
                if (orderPlan != null) {
                  if (orderPhase == 0) orderPlan.firstPhaseOptions
                  else {
                    val identity =
                      AptosSimulationIdentity(account.accountAddress, account.publicKey)
                    val baseline =
                      feeEstimator.orderCommandFee(identity, command, orderPlan.options)
                    val local =
                      if (orderPlan.allowSelfPay)
                        feeEstimator.localOrderQuote(
                          identity,
                          command,
                          orderPlan.options,
                          feeEstimator.feeBalance(orderPlan.review.feePayerAddress),
                          orderPlan.localFeePayer,
                        )
                      else null
                    if (payment == FeePayment.SELF_PAY)
                      checkNotNull(local) {
                          "The fee-paying wallet cannot cover this transaction's network fee"
                        }
                        .second
                    else
                      local?.second
                        ?: feeEstimator.bufferedOrderOptions(orderPlan.options, baseline)
                  }
                } else if (automatic)
                  TransactionOptions(
                    expirationTimestampSecs = Clock.System.now().epochSeconds.toULong() + 60uL,
                  )
                else null
              var fallbackOptions: TransactionOptions? = null
              var fee: NetworkFee? = null
              var authorized = false
              suspend fun verifySelection() {
                wallets.requireAuthorization(generation)
                val current = preferences.values.first()
                check(
                  current.activeProfileId == selected.activeProfileId &&
                    current.selectedSubaccount == selected.selectedSubaccount,
                ) {
                  "The selected account changed. Review the action again."
                }
              }
              var walletQuote: WalletFee? = null
              while (true) {
                var retrySelfPay = false
                suspend fun attempt(localFeePayer: Account?) =
                  client.trading
                    .execute(
                      signer = account,
                      command = command,
                      feePayer = localFeePayer,
                      externalFeePayer =
                        if (payment == FeePayment.SPONSORED) gasSponsorship.submitterFor(command)
                        else null,
                      options =
                        if (payment == FeePayment.SELF_PAY) fallbackOptions ?: initialOptions
                        else initialOptions,
                      onSimulation = { result ->
                        if (automatic || orderPlan != null) {
                          val price = result.gasUnitPrice.toULong()
                          val limit = result.maxGasAmount.toULong()
                          val used = result.gasUsed.toULong()
                          require(price in 1uL..1_000uL && limit <= 50_000uL && used <= limit) {
                            "Transfer fees exceed the supported limits"
                          }
                          val currentFee = NetworkFee(used * price, limit * price)
                          if (orderPlan != null) {
                            check(
                              price == orderPlan.options.gasUnitPrice &&
                                limit <= checkNotNull(orderPlan.options.maxGasAmount) &&
                                currentFee.maximum <= orderPlan.review.maximumPerTransactionOctas,
                            ) {
                              "The order network fee exceeds the reviewed limit"
                            }
                          }
                          if (fallbackOptions == null) {
                            fallbackOptions =
                              TransactionOptions(
                                maxGasAmount = limit,
                                gasUnitPrice = price,
                                expirationTimestampSecs = initialOptions?.expirationTimestampSecs,
                              )
                          } else {
                            check(currentFee.maximum <= checkNotNull(fee).maximum) {
                              "The transfer fee changed. Try again."
                            }
                          }
                          fee = currentFee
                          if (orderPlan != null) {
                            val balance = feeEstimator.feeBalance(orderPlan.review.feePayerAddress)
                            if (payment == FeePayment.SELF_PAY)
                              check(balance != null && balance >= currentFee.maximum) {
                                "The fee-paying wallet does not have enough APT for this transaction"
                              }
                            orderPlan.phaseFees[orderPhase] =
                              currentFee.copy(covered = payment == FeePayment.SPONSORED)
                            check(
                              orderPlan.totalFee().maximum <= orderPlan.review.maximumTotalOctas,
                            ) {
                              "The order network fee exceeds the reviewed total"
                            }
                          }
                          emit(ActionState.FeeEstimated(orderPlan?.totalFee() ?: currentFee))
                        }
                      },
                      beforeSign = {
                        verifySelection()
                        if (orderPlan != null) feeEstimator.verifyOrderFees(orderPlan)
                        if (automatic && prompt.requireFreshAuthorization && !authorized) {
                          wallets.confirmIdentity(prompt.copy(requireFreshAuthorization = true))
                          authorized = true
                        }
                        verifySelection()
                        if (automatic)
                          check(
                            Clock.System.now().epochSeconds.toULong() <
                              checkNotNull(fallbackOptions?.expirationTimestampSecs),
                          ) {
                            "The transfer expired. Try again."
                          }
                      },
                      onPrepared = { hash ->
                        check(journal.find(hash) == null) {
                          "This signed transaction is already pending reconciliation"
                        }
                        val now = Clock.System.now().toEpochMilliseconds()
                        journal.upsert(
                          PendingTransactionEntity(
                            hash = hash,
                            network = runtime.network.name,
                            operation =
                              journalOperation(command.journalName(), selected.activeProfileId),
                            state = JournalState.PREPARED,
                            createdAtMs = now,
                            updatedAtMs = now,
                          ),
                        )
                        preparedHash = hash
                        onPrepared(hash)
                      },
                    )
                    .collect { state ->
                      val hash = preparedHash
                      when (state) {
                        TransactionState.Submitting ->
                          hash?.let { journal.updateState(it, JournalState.SUBMITTING) }
                        is TransactionState.Pending -> {
                          if (hash != null && !hash.equals(state.hash, ignoreCase = true)) {
                            check(
                              journal.replaceHash(
                                oldHash = hash,
                                newHash = state.hash,
                                state = JournalState.PENDING,
                                updatedAtMs = Clock.System.now().toEpochMilliseconds(),
                              ) == 1,
                            ) {
                              "The pending transaction journal entry is unavailable"
                            }
                            preparedHash = state.hash
                          } else {
                            hash?.let { journal.updateState(it, JournalState.PENDING) }
                          }
                        }
                        is TransactionState.Committed -> {
                          hash?.let { journal.remove(it) }
                          if (orderPlan != null) {
                            orderPlan.completedCommands = orderPhase + 1
                            orderPlan.committedFees[orderPhase] =
                              state.gasChargeOctas?.let { charge ->
                                state.storageRefundOctas?.let { refund -> charge to refund }
                              }
                          }
                        }
                        is TransactionState.Failed -> {
                          if (state.committed || state.definitelyNotSubmitted) {
                            hash?.let { journal.remove(it) }
                          } else {
                            hash?.let { journal.updateState(it, JournalState.RECONCILE_REQUIRED) }
                          }
                        }
                        TransactionState.Simulating,
                        TransactionState.AwaitingAuthorization -> Unit
                      }
                      val failure = state as? TransactionState.Failed
                      // The wallet fallback checks its payer by simulating the exact transaction.
                      val eligible =
                        failure
                          ?.selfPayEstimateOctas
                          ?.takeUnless { walletFallback }
                          ?.let { estimate ->
                            val required = failure.selfPayReserveOctas ?: estimate
                            when (
                              val balance =
                                aptos.accounts.getBalance(
                                  orderPlan
                                    ?.review
                                    ?.feePayerAddress
                                    ?.let(AccountAddress::fromString) ?: account.accountAddress,
                                  AccountAsset.coin(APTOS_COIN),
                                )
                            ) {
                              is AptosResult.Success -> balance.value >= required
                              is AptosResult.Failure -> false
                            }
                          }
                      if (
                        boundedFallback &&
                          payment == FeePayment.SPONSORED &&
                          failure != null &&
                          failure.definitelyNotSubmitted &&
                          !failure.committed &&
                          failure.selfPayEstimateOctas != null &&
                          (walletFallback || eligible == true)
                      ) {
                        retrySelfPay = true
                      } else {
                        val mapped = state.toActionState()
                        val networkFee =
                          orderPlan?.totalFee()
                            ?: fee?.copy(covered = payment == FeePayment.SPONSORED)
                        emit(
                          when {
                            (automatic || orderPlan != null) && mapped is ActionState.Pending ->
                              mapped.copy(networkFee = networkFee)
                            (automatic || orderPlan != null) && mapped is ActionState.Committed ->
                              mapped.copy(networkFee = networkFee)
                            automatic && mapped is ActionState.Failed ->
                              mapped.copy(
                                selfPay = null,
                                message =
                                  if (eligible == false && failure?.definitelyNotSubmitted == true)
                                    "Fees require up to ${failure.selfPayReserveOctas?.toDecimalString(8) ?: "—"} APT"
                                  else mapped.message,
                              )
                            else -> mapped
                          },
                        )
                      }
                    }
                val payer = walletQuote
                if (payer?.ownerPays == true)
                  wallets.withOwnerAccount(prompt.copy(requireFreshAuthorization = false)) { owner
                    ->
                    check(owner.accountAddress.toString().sameAptosAddress(payer.address)) {
                      "The fee-paying wallet changed"
                    }
                    attempt(owner)
                  }
                else attempt(orderPlan?.localFeePayer?.takeIf { payment == FeePayment.SELF_PAY })
                if (!retrySelfPay) break
                preparedHash = null
                verifySelection()
                if (walletFallback) {
                  val quote =
                    feeEstimator.walletFeeFor(account, command, selected.ownerAddress, prompt)
                  if (quote == null) {
                    emit(ActionState.Failed(WALLET_FEE_UNAVAILABLE, definitelyNotSubmitted = true))
                    break
                  }
                  walletQuote = quote
                  fallbackOptions = quote.options
                }
                payment = FeePayment.SELF_PAY
              }
            }
          },
        ),
      )
    } catch (cancelled: CancellationException) {
      preparedHash?.let { journal.updateState(it, JournalState.RECONCILE_REQUIRED) }
      throw cancelled
    } catch (error: Throwable) {
      preparedHash?.let { journal.updateState(it, JournalState.RECONCILE_REQUIRED) }
      emit(
        ActionState.Failed(
          error.message ?: "Transaction authorization failed",
          reference = preparedHash,
          definitelyNotSubmitted = preparedHash == null,
        ),
      )
    } finally {
      if (command.requiredSigner() == TradingSigner.OWNER && !command.isFundingTransfer()) {
        // Funding commands release their gate immediately; the next action obtains its own session.
        try {
          wallets.requireAuthorization(wallets.authorizationGeneration)
          val saved = preferences.values.first()
          val selected = saved.selectedSubaccount
          val tradingKey = saved.apiWalletAddress
          // Setup signs this device's trading key in right after delegating to it, to confirm it.
          val delegatedToTradingKey =
            command is DecibelCommand.DelegateTrading &&
              tradingKey != null &&
              command.delegate.sameAptosAddress(tradingKey)
          if (tradingKey != null && selected != null && !delegatedToTradingKey) {
            sessions.ensureTrading(selected, prompt.copy(requireFreshAuthorization = false))
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          /* Retry session renewal with the next action. */
        } finally {
          submissionMutex.unlock()
        }
      } else submissionMutex.unlock()
    }
  }

  private suspend fun <T> withSigner(
    signer: TradingSigner,
    prompt: VaultPrompt,
    block: suspend (Account) -> T,
  ): T =
    when (signer) {
      TradingSigner.OWNER -> wallets.withOwnerAccount(prompt, block)
      TradingSigner.API -> wallets.withApiAccount(prompt, block)
    }

  private companion object {
    const val WALLET_FEE_UNAVAILABLE = "Add APT to cover network fees."
  }
}
