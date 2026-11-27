package xyz.mcxross.flare.venue.decibel

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.DecibelCommand
import xyz.mcxross.flare.decibel.model.DecimalInput
import xyz.mcxross.flare.decibel.model.toChainUnits
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.WithdrawalContinuation
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.kaptos.model.AccountAddress

internal class DecibelFundingOperations(
  private val client: DecibelClient,
  private val trading: DecibelTrading,
  private val wallets: AptosSigningWallet,
  private val preferences: AppPreferences,
  private val readSession: DecibelReadSession,
  private val onInvalidateFundingBalances: suspend (profileId: String, subaccount: String) -> Unit,
) {
  private val withdrawalMutex = Mutex()

  suspend fun warmFundingFees() = trading.warmFundingFees()

  suspend fun estimateFundingFee(amount: String, withdrawing: Boolean): NetworkFee? {
    val subaccount = preferences.values.first().selectedSubaccount ?: return null
    val units = DecimalInput(amount).toChainUnits("USDC amount", USDC_DECIMALS).getOrThrow()
    if (units == 0uL) return null
    val asset = client.config.deployment.usdcMetadataAddress
    return trading.estimateCommandFee(
      if (withdrawing) DecibelCommand.Withdraw(subaccount, asset, units)
      else DecibelCommand.Deposit(subaccount, asset, units),
    )
  }

  fun depositUsdc(amount: String, prompt: VaultPrompt, feePayment: FeePayment): Flow<ActionState> =
    flow {
      val saved = preferences.values.first()
      val subaccount = saved.selectedSubaccount ?: error("Select a trading account")
      val units = DecimalInput(amount).toChainUnits("USDC amount", USDC_DECIMALS).getOrThrow()
      require(units > 0uL) { "Enter an amount greater than zero" }
      try {
        emitAll(
          trading.executeCommand(
            command =
              DecibelCommand.Deposit(
                subaccount = subaccount,
                assetMetadata = client.config.deployment.usdcMetadataAddress,
                amount = units,
              ),
            prompt = prompt.copy(requireFreshAuthorization = true),
            feePayment = feePayment,
          ),
        )
      } finally {
        onInvalidateFundingBalances(saved.activeProfileId, subaccount)
      }
    }

  fun withdrawUsdc(
    amount: String,
    destination: String?,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    withdrawalMutex.withLock {
      val saved = preferences.values.first()
      val owner = saved.ownerAddress ?: error("Use a device that holds the owner key")
      val subaccount = saved.selectedSubaccount ?: error("Select a trading account")
      val target = destination?.takeIf(String::isNotBlank) ?: owner
      AccountAddress.fromString(target)
      val units = DecimalInput(amount).toChainUnits("USDC amount", USDC_DECIMALS).getOrThrow()
      require(units > 0uL) { "Enter an amount greater than zero" }
      val pending = saved.profiles.first { it.id == saved.activeProfileId }.withdrawal
      require(
        pending == null ||
          (pending.subaccount.sameAptosAddress(subaccount) &&
            pending.destination.sameAptosAddress(target) &&
            pending.amount == amount),
      ) {
        "Continue the previous withdrawal before starting another"
      }
      var progress = pending ?: WithdrawalContinuation(subaccount, target, amount)
      suspend fun save() {
        preferences.setWithdrawal(saved.activeProfileId, progress)
      }
      suspend fun verifySelection() {
        val current = preferences.values.first()
        check(
          current.activeProfileId == saved.activeProfileId &&
            current.selectedSubaccount == subaccount,
        ) {
          "The selected account changed. Review the withdrawal again."
        }
      }
      save()
      val approvalGeneration = wallets.authorizationGeneration
      var approvedThisVisit = false
      try {
        val submitted = progress.withdrawalReference
        if (!progress.withdrawalCommitted && submitted != null) {
          // An interrupted withdrawal is resolved on chain before anything is sent again.
          when (
            val resolved =
              readSession.ownerTransactionStatus(subaccount, submitted, prompt, trading)
          ) {
            is ActionState.Committed -> {
              progress =
                progress.copy(withdrawalCommitted = true, withdrawalReference = resolved.reference)
              save()
            }
            is ActionState.Failed -> {
              if (resolved.committed) preferences.setWithdrawal(saved.activeProfileId, null)
              emit(resolved)
              return@withLock
            }
            else -> {
              emit(resolved)
              return@withLock
            }
          }
        }
        if (!progress.withdrawalCommitted) {
          verifySelection()
          readSession.ensureReadSession(subaccount)
          val balance = client.accounts.overview(subaccount).crossWithdrawableBalance
          require(balance.isFinite() && balance >= 0 && units <= (balance * 1_000_000).toULong()) {
            "Amount exceeds the withdrawable balance"
          }
          var terminal: ActionState? = null
          trading
            .executeCommand(
              DecibelCommand.Withdraw(
                subaccount,
                client.config.deployment.usdcMetadataAddress,
                units,
              ),
              prompt.copy(requireFreshAuthorization = true),
              feePayment,
              onPrepared = {
                progress = progress.copy(withdrawalReference = it)
                save()
              },
            )
            .collect { state ->
              terminal = state
              if (state is ActionState.Committed) {
                progress =
                  progress.copy(withdrawalCommitted = true, withdrawalReference = state.reference)
                save()
              } else emit(state)
            }
          if (terminal !is ActionState.Committed) {
            if (
              (terminal as? ActionState.Failed)?.let {
                it.definitelyNotSubmitted || it.committed || progress.withdrawalReference == null
              } == true
            ) {
              preferences.setWithdrawal(saved.activeProfileId, null)
            }
            return@withLock
          }
          approvedThisVisit = true
        }
        val withdrawn = checkNotNull(progress.withdrawalReference)
        if (target.sameAptosAddress(owner)) {
          preferences.setWithdrawal(saved.activeProfileId, null)
          emit(ActionState.Committed(withdrawn))
          return@withLock
        }
        val transferred = progress.transferReference
        if (transferred != null) {
          val resolved =
            readSession.ownerTransactionStatus(subaccount, transferred, prompt, trading)
          if (resolved is ActionState.Committed)
            preferences.setWithdrawal(saved.activeProfileId, null)
          if (resolved is ActionState.Failed && resolved.committed) {
            progress = progress.copy(transferReference = null)
            save()
          }
          emit(resolved)
          return@withLock
        }
        verifySelection()
        trading
          .executeCommand(
            DecibelCommand.TransferCollateral(
              subaccount,
              client.config.deployment.usdcMetadataAddress,
              target,
              units,
            ),
            prompt.copy(
              requireFreshAuthorization =
                !approvedThisVisit || wallets.authorizationGeneration != approvalGeneration,
            ),
            feePayment,
            onPrepared = {
              progress = progress.copy(transferReference = it)
              save()
            },
          )
          .collect { state ->
            if (state is ActionState.Committed)
              preferences.setWithdrawal(saved.activeProfileId, null)
            if (state is ActionState.Failed && (state.definitelyNotSubmitted || state.committed)) {
              progress = progress.copy(transferReference = null)
              save()
            }
            emit(state)
          }
      } catch (error: Throwable) {
        if (!progress.withdrawalCommitted && progress.withdrawalReference == null) {
          preferences.setWithdrawal(saved.activeProfileId, null)
        }
        throw error
      } finally {
        onInvalidateFundingBalances(saved.activeProfileId, subaccount)
      }
    }
  }

  private companion object {
    const val USDC_DECIMALS = 6
  }
}
