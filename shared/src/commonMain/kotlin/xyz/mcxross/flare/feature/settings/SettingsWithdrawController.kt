package xyz.mcxross.flare.feature.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import xyz.mcxross.flare.core.ReadOperation
import xyz.mcxross.flare.core.ReadRecoveryDiagnostics
import xyz.mcxross.flare.core.decimalUnits
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.core.toDecimalString
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.WalletBalanceRepository
import xyz.mcxross.flare.data.WalletTokenBalance
import xyz.mcxross.flare.feature.funding.FeeResolver
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState

internal class SettingsWithdrawController(
  private val preferences: AppPreferences,
  private val accounts: AccountRepository,
  private val credentials: CredentialParser,
  private val walletBalances: WalletBalanceRepository?,
  private val capabilities: VenueCapabilities,
  private val chainName: String,
  private val withdrawalNetwork: String,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<SettingsUiState>,
  private val uiStateProvider: () -> StateFlow<SettingsUiState>,
  private val onWithdrawCommitted: suspend () -> Unit,
) {
  private data class WithdrawFeeKey(val context: Triple<String, String?, String?>, val units: ULong)

  private var withdrawFeeContext: Triple<String, String?, String?>? = null
  private var withdrawFeeVisible = false
  private var withdrawWarmJob: Job? = null
  private var withdrawRefreshJob: Job? = null

  private val withdrawFees =
    FeeResolver<WithdrawFeeKey>(
      scope,
      read = { accounts.estimateFundingFee(it.units.toDecimalString(6), withdrawing = true) },
      publish = { key, fee, error ->
        if (
          withdrawFeeContext == key.context &&
            withdrawFeeVisible &&
            !local.value.withdrawOnVenue &&
            decimalUnits(local.value.withdrawAmount, "USDC amount", 6).getOrNull() == key.units &&
            !local.value.withdrawing
        )
          local.update { it.copy(withdrawNetworkFee = fee, withdrawFeeError = error) }
      },
    )
  private val balanceRefreshRequests = Channel<Unit>(Channel.CONFLATED)

  suspend fun observeFeeContext() {
    preferences.values
      .map { Triple(it.activeProfileId, it.ownerAddress, it.selectedSubaccount) }
      .distinctUntilChanged()
      .collect { context ->
        withdrawFeeContext = context
        withdrawRefreshJob?.cancel()
        withdrawWarmJob?.cancel()
        withdrawFees.cancel(clearCache = true)
        local.update { it.copy(withdrawNetworkFee = null, withdrawFeeError = null) }
        if (withdrawFeeVisible) scheduleWithdrawFee()
      }
  }

  fun refreshWalletBalances() {
    balanceRefreshRequests.trySend(Unit)
  }

  fun changeWithdrawDestination(address: String) {
    local.update { it.copy(withdrawDestination = address, withdrawError = null) }
    scheduleWithdrawFee()
  }

  fun setWithdrawOnVenue(onVenue: Boolean) {
    local.update {
      if (it.withdrawing) it else it.copy(withdrawOnVenue = onVenue, withdrawError = null)
    }
    scheduleWithdrawFee()
  }

  fun changeWithdrawAmount(amount: String, immediate: Boolean) {
    local.update {
      it.copy(
        withdrawAmount = amount.filter { c -> c.isDigit() || c == '.' },
        withdrawError = null,
      )
    }
    scheduleWithdrawFee(immediate = immediate)
  }

  fun dismissWithdraw() {
    if (!local.value.withdrawing) {
      withdrawFeeVisible = false
      withdrawWarmJob?.cancel()
      withdrawFees.cancel(clearCache = true)
    }
    local.update {
      if (it.withdrawing) it
      else
        it.copy(
          withdrawDestination = "",
          withdrawOnVenue = false,
          withdrawAmount = "",
          withdrawTransaction = null,
          withdrawError = null,
          withdrawing = false,
          withdrawNetworkFee = null,
          withdrawFeeError = null,
        )
    }
  }

  fun openWithdraw() {
    withdrawFeeVisible = true
    withdrawWarmJob?.cancel()
    if (capabilities.sponsoredFees)
      withdrawWarmJob = scope.launch {
        withTimeoutOrNull(5_000) { runSuspendCatching { accounts.warmFundingFees() } }
      }
    val pending = uiStateProvider().value.pendingWithdrawal
    local.update {
      it.copy(
        withdrawDestination = pending?.destination ?: it.withdrawDestination,
        withdrawAmount = pending?.amount ?: it.withdrawAmount,
        withdrawTransaction = null,
        withdrawError = null,
      )
    }
    // The balance shown beside the amount should be the current one.
    scope.launch { runSuspendCatching { accounts.refresh() } }
    scheduleWithdrawFee()
  }

  fun editWithdraw() {
    local.update {
      if (it.withdrawing) it else it.copy(withdrawTransaction = null, withdrawError = null)
    }
  }

  private fun scheduleWithdrawFee(immediate: Boolean = false) {
    val current = local.value
    val context = withdrawFeeContext
    val units = decimalUnits(current.withdrawAmount, "USDC amount", 6).getOrNull()
    if (
      !withdrawFeeVisible ||
        !capabilities.sponsoredFees ||
        current.withdrawing ||
        current.withdrawOnVenue ||
        context == null ||
        units == null ||
        units == 0uL
    ) {
      withdrawFees.cancel()
      local.update { it.copy(withdrawNetworkFee = null, withdrawFeeError = null) }
      return
    }
    withdrawFees.request(WithdrawFeeKey(context, units), immediate)
  }

  fun submitWithdraw(feePayment: FeePayment) {
    val current = local.value
    if (current.withdrawing || current.withdrawTransaction is ActionState.Committed) return
    val context = withdrawFeeContext
    val dest = current.withdrawDestination.trim()
    val amt = current.withdrawAmount.trim()
    if (!credentials.isAddress(dest)) {
      val network = if (current.withdrawOnVenue) chainName else withdrawalNetwork
      local.update { it.copy(withdrawError = "Enter a valid $network address.") }
      return
    }
    if (amt.toDoubleOrNull()?.let { it.isFinite() && it > 0 } != true) {
      local.update { it.copy(withdrawError = "Enter an amount greater than zero.") }
      return
    }
    withdrawWarmJob?.cancel()
    withdrawFees.cancel(clearCache = true)
    scope.launch {
      local.update { it.copy(withdrawing = true, withdrawError = null, withdrawTransaction = null) }
      try {
        val prompt = VaultPrompt("Withdraw USDC", "Confirm your identity")
        val flow =
          if (current.withdrawOnVenue)
            accounts.transferUsdc(amt, dest, VaultPrompt("Send USDC", "Confirm your identity"))
          else accounts.withdrawUsdc(amt, dest, prompt, feePayment)
        flow.collect { tx ->
          local.update {
            val fee =
              when (tx) {
                is ActionState.FeeEstimated -> tx.fee
                is ActionState.Pending -> tx.networkFee
                is ActionState.Committed -> tx.networkFee
                else -> null
              }
            it.copy(withdrawTransaction = tx, withdrawNetworkFee = fee ?: it.withdrawNetworkFee)
          }
        }
        when (val terminal = local.value.withdrawTransaction) {
          is ActionState.Committed -> {
            withdrawRefreshJob?.cancel()
            withdrawRefreshJob = scope.launch {
              if (withdrawFeeContext == context) {
                withTimeoutOrNull(10_000) { runSuspendCatching { accounts.restoreTrading() } }
                if (withdrawFeeContext == context) onWithdrawCommitted()
              }
            }
          }
          is ActionState.Failed ->
            if (terminal.selfPay?.estimate == null) {
              local.update { it.copy(withdrawError = terminal.message) }
            }
          else -> Unit
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Backing out of the identity prompt returns to the review without complaint.
        if (e.isAuthorizationCancelled()) local.update { it.copy(withdrawTransaction = null) }
        else
          local.update {
            it.copy(withdrawError = e.message ?: "Your withdrawal didn’t go through.")
          }
      } finally {
        local.update { it.copy(withdrawing = false) }
      }
    }
  }

  /**
   * Owned by AccountRoute's visible lifecycle, so hidden screens do not poll or retain old reads.
   */
  suspend fun followWalletBalances() {
    val repository = walletBalances ?: return
    withdrawFees.setVisible(true)
    if (withdrawFeeVisible) scheduleWithdrawFee(immediate = true)
    try {
      preferences.values
        .map { it.activeProfileId to (it.ownerAddress ?: it.apiWalletAddress) }
        .distinctUntilChanged()
        .collectLatest { (profileId, address) ->
          local.update { state ->
            val sameWallet =
              state.walletBalanceProfileId == profileId && state.walletBalanceAddress == address
            state.copy(
              walletBalanceProfileId = profileId,
              walletBalanceAddress = address,
              walletBalances =
                if (address == null) emptyList()
                else if (sameWallet) state.walletBalances
                else repository.symbols.map { WalletTokenBalance(it) },
            )
          }
          if (address == null) return@collectLatest
          while (true) {
            val failures = coroutineScope {
              repository.symbols
                .map { symbol ->
                  async {
                    val result = runSuspendCatching { repository.balance(address, symbol) }
                    currentCoroutineContext().ensureActive()
                    local.update { state ->
                      if (
                        state.walletBalanceProfileId != profileId ||
                          state.walletBalanceAddress != address
                      )
                        state
                      else
                        state.copy(
                          walletBalances =
                            state.walletBalances.map { balance ->
                              if (balance.symbol != symbol) balance
                              else
                                balance.copy(
                                  amount = result.getOrNull() ?: balance.amount,
                                  unavailable = result.isFailure,
                                )
                            },
                        )
                    }
                    result.exceptionOrNull()
                  }
                }
                .awaitAll()
                .filterNotNull()
            }
            if (failures.isEmpty()) ReadRecoveryDiagnostics.recovered(ReadOperation.WALLET_BALANCES)
            else ReadRecoveryDiagnostics.failed(ReadOperation.WALLET_BALANCES, 1, failures.first())
            withTimeoutOrNull(WALLET_BALANCE_REFRESH_MS) { balanceRefreshRequests.receive() }
          }
        }
    } finally {
      withdrawFees.setVisible(false)
    }
  }

  private companion object {
    const val WALLET_BALANCE_REFRESH_MS = 15_000L
  }
}
