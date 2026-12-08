package com.calovan.app.feature.portfolio

import com.calovan.app.core.decimalUnits
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.core.toDecimalString
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.FeePayment
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.SwapAmountKind
import com.calovan.app.data.SwapRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.data.failureMessage
import com.calovan.app.data.formatTokenBalance
import com.calovan.app.feature.funding.FeeResolver
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.VenueCapabilities
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.TradeAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal class PortfolioFundingController(
  private val accounts: AccountRepository,
  private val trading: TradingRepository,
  private val wallets: WalletRepository,
  private val preferences: AppPreferences,
  private val markets: MarketsRepository,
  private val swaps: SwapRepository?,
  private val capabilities: VenueCapabilities,
  private val showsNetworkFees: Boolean,
  private val feeToken: String,
  private val scope: CoroutineScope,
  private val local: MutableStateFlow<PortfolioUiState>,
  private val uiStateProvider: () -> StateFlow<PortfolioUiState>,
  private val launchAction: (String, suspend () -> Unit) -> Unit,
) {
  val spotBalances = MutableStateFlow<Map<String, Double>>(emptyMap())
  val primaryUsdcBalance = MutableStateFlow(0.0)

  private val balanceMutex = Mutex()
  private var fundingContext: FundingSwapContext? = null
  private var fundingWarmJob: Job? = null
  private var fundingRefreshJob: Job? = null

  private data class FundingFeeKey(
    val context: FundingSwapContext?,
    val mode: FundingMode,
    val units: ULong,
  )

  private val fundingFees =
    FeeResolver<FundingFeeKey>(
      scope,
      read = {
        accounts.estimateFundingFee(it.units.toDecimalString(6), it.mode == FundingMode.WITHDRAW)
      },
      publish = { key, fee, error ->
        if (
          fundingContext == key.context &&
            local.value.fundingMode == key.mode &&
            decimalUnits(local.value.fundingAmount, "USDC amount", 6).getOrNull() == key.units &&
            !local.value.busy
        )
          local.update { it.copy(fundingNetworkFee = fee, fundingFeeError = error) }
      },
    )

  private val fundingSwaps =
    FundingSwapController(
      swaps,
      scope,
      onReadyToTransfer = { amount ->
        local.update {
          it.copy(fundingAmount = amount, fundingTransaction = null, actionError = null)
        }
        scheduleFundingFee()
      },
    )

  val swapState: StateFlow<FundingSwapState> = fundingSwaps.state

  suspend fun observeWalletContext() {
    wallets.profile
      .combine(preferences.values) { profile, saved ->
        profile.ownerAddress?.let {
          FundingSwapContext(saved.activeProfileId, it, saved.selectedSubaccount)
        }
      }
      .distinctUntilChanged()
      .collect { context ->
        val previous = fundingContext
        if (previous != context) {
          fundingContext = context
          fundingRefreshJob?.cancel()
          primaryUsdcBalance.value = 0.0
          if (previous == null) {
            // The wallet arriving isn't a switch: a transfer opened before it carries on with it.
            if (
              local.value.fundingMode == FundingMode.DEPOSIT &&
                local.value.capabilities.inAppDeposit
            )
              fundingSwaps.open(context)
            scheduleFundingFee()
          } else {
            fundingSwaps.close()
            clearFundingFee()
            local.update {
              it.copy(fundingMode = null, fundingAmount = "", fundingTransaction = null)
            }
          }
        }
        context?.let { fetchPrimaryUsdcBalance(it.owner) }
      }
  }

  fun openFunding(modeInput: FundingMode) {
    if (local.value.busy || fundingSwaps.state.value.working) return
    // Without in-app deposits, a transfer can only go out to the wallet.
    val mode =
      if (modeInput == FundingMode.DEPOSIT && !capabilities.inAppDeposit) FundingMode.WITHDRAW
      else modeInput
    val uiState = uiStateProvider().value
    val pending = uiState.pendingWithdrawal.takeIf { mode == FundingMode.WITHDRAW }
    local.update {
      it.copy(
        fundingMode = mode,
        fundingAmount = pending?.amount.orEmpty(),
        withdrawalDestination = pending?.destination.orEmpty(),
        fundingTransaction = null,
        actionError = null,
      )
    }
    if (mode == FundingMode.DEPOSIT && local.value.capabilities.inAppDeposit)
      fundingSwaps.open(fundingContext)
    else fundingSwaps.close()
    fundingContext?.let { scope.launch { fetchPrimaryUsdcBalance(it.owner) } }
    clearFundingFee()
    if (showsNetworkFees)
      fundingWarmJob = scope.launch {
        withTimeoutOrNull(5_000) { runSuspendCatching { accounts.warmFundingFees() } }
      }
    scheduleFundingFee()
  }

  fun selectFundingMode(mode: FundingMode) {
    if (!local.value.busy && !fundingSwaps.state.value.working) {
      fundingSwaps.close()
      clearFundingFee()
      local.update {
        it.copy(
          fundingMode = mode,
          fundingAmount = "",
          fundingTransaction = null,
          actionError = null,
        )
      }
    }
  }

  fun changeFundingAmount(value: String, immediate: Boolean) {
    if (
      !local.value.busy &&
        !fundingSwaps.state.value.working &&
        fundingSwaps.state.value.step == null
    ) {
      local.update {
        it.copy(
          fundingAmount = decimalCharacters(value),
          fundingTransaction = null,
          actionError = null,
        )
      }
      scheduleFundingFee(immediate = immediate)
    }
  }

  fun closeFunding() {
    if (!local.value.busy && !fundingSwaps.state.value.working) {
      fundingSwaps.close()
      clearFundingFee()
      local.update {
        it.copy(
          fundingMode = null,
          fundingAmount = "",
          fundingTransaction = null,
          actionError = null,
        )
      }
    }
  }

  fun beginFundingSwap() {
    clearFundingFee()
    fundingSwaps.begin(local.value.fundingAmount)
  }

  fun changeSwapAmount(value: String, kind: SwapAmountKind?) = fundingSwaps.changeInput(value, kind)

  fun useMaximumSwap() = fundingSwaps.useMaximum()

  fun confirmSwap(selfPay: Boolean = false) = fundingSwaps.execute(selfPay = selfPay)

  fun backFromSwap() {
    fundingSwaps.back()
    scheduleFundingFee()
  }

  fun clearFundingFee() {
    fundingWarmJob?.cancel()
    fundingFees.cancel(clearCache = true)
    local.update { it.copy(fundingNetworkFee = null, fundingFeeError = null) }
  }

  fun scheduleFundingFee(immediate: Boolean = false) {
    val state = local.value
    val mode = state.fundingMode ?: return
    if (
      !showsNetworkFees ||
        state.busy ||
        fundingSwaps.state.value.step != null ||
        mode !in setOf(FundingMode.DEPOSIT, FundingMode.WITHDRAW)
    )
      return
    val units = decimalUnits(state.fundingAmount, "USDC amount", 6).getOrNull()
    if (units == null || units == 0uL) {
      fundingFees.cancel()
      local.update { it.copy(fundingNetworkFee = null, fundingFeeError = null) }
      return
    }
    fundingFees.request(FundingFeeKey(fundingContext, mode, units), immediate)
  }

  fun submitFunding(feePayment: FeePayment) =
    launchAction(
      when (local.value.fundingMode) {
        FundingMode.WITHDRAW -> "Your withdrawal didn’t go through."
        FundingMode.TO_SPOT,
        FundingMode.TO_PERPS -> "Your USDC wasn’t moved."
        else -> "Your deposit didn’t go through."
      },
    ) {
      submitFundingInternal(feePayment)
    }

  private suspend fun submitFundingInternal(feePayment: FeePayment) {
    fundingWarmJob?.cancel()
    fundingFees.cancel(clearCache = true)
    val state = local.value
    val context = fundingContext
    val mode = state.fundingMode ?: error("Choose deposit or withdrawal")
    check(fundingSwaps.state.value.step == null && fundingSwaps.state.value.pending == null) {
      "Check your swap status before transferring."
    }
    val units = decimalUnits(state.fundingAmount, "USDC amount", 6).getOrThrow()
    require(units > 0uL) { "Enter an amount to transfer" }
    val amount = state.fundingAmount.toDouble()
    val uiState = uiStateProvider().value
    val available = uiState.fundingAvailable(mode)
    if (mode == FundingMode.DEPOSIT && swaps != null) {
      val currentContext = checkNotNull(fundingContext) { "Use a device that holds the owner key." }
      val capacity = swaps.fundingCapacity(currentContext.owner)
      check(fundingContext == currentContext) {
        "The selected wallet changed. Review the transfer again."
      }
      fundingSwaps.observeCapacity(currentContext, capacity)
      if (units > capacity.outputBalance) return
    } else
      require(amount <= available + 1e-9) {
        "You can transfer up to ${formatTokenBalance(available)} USDC."
      }
    val prompt =
      VaultPrompt(
        title =
          when (mode) {
            FundingMode.DEPOSIT -> "Deposit USDC"
            FundingMode.WITHDRAW -> "Withdraw USDC"
            FundingMode.TO_SPOT,
            FundingMode.TO_PERPS -> "Move USDC"
          },
        subtitle = "Confirm your identity",
      )
    val flow =
      when (mode) {
        FundingMode.DEPOSIT -> accounts.depositUsdc(state.fundingAmount, prompt, feePayment)
        FundingMode.WITHDRAW ->
          accounts.withdrawUsdc(
            state.fundingAmount,
            state.withdrawalDestination,
            prompt,
            feePayment,
          )
        FundingMode.TO_SPOT,
        FundingMode.TO_PERPS -> {
          val account = checkNotNull(uiState.account.account) { "Select a trading account" }
          trading.execute(
            TradeAction.MovePerpSpot(
              account,
              state.fundingAmount,
              toSpot = mode == FundingMode.TO_SPOT,
            ),
            prompt,
            feePayment,
          )
        }
      }
    flow.collect { transaction ->
      local.update {
        val fee =
          when (transaction) {
            is ActionState.FeeEstimated -> transaction.fee
            is ActionState.Pending -> transaction.networkFee
            is ActionState.Committed -> transaction.networkFee
            else -> null
          }
        it.copy(fundingTransaction = transaction, fundingNetworkFee = fee ?: it.fundingNetworkFee)
      }
    }
    when (val terminal = local.value.fundingTransaction) {
      is ActionState.Committed -> {
        local.update { it.copy(fundingAmount = "") }
        refreshAfterFunding(context)
      }
      is ActionState.Failed -> {
        if (!terminal.definitelyNotSubmitted && !terminal.committed && terminal.reference != null)
          return
        if (terminal.selfPay?.estimate == null) error(terminal.failureMessage(feeToken))
      }
      else -> Unit
    }
  }

  private fun refreshAfterFunding(context: FundingSwapContext?) {
    fundingRefreshJob?.cancel()
    fundingRefreshJob = scope.launch {
      if (fundingContext != context) return@launch
      supervisorScope {
        launch { withTimeoutOrNull(10_000) { runSuspendCatching { accounts.restoreTrading() } } }
        context?.owner?.let { owner ->
          launch { withTimeoutOrNull(10_000) { fetchPrimaryUsdcBalance(owner) } }
        }
        fundingSwaps.refresh()
      }
    }
  }

  suspend fun fetchPrimaryUsdcBalance(ownerAddress: String) {
    val balance = runSuspendCatching {
      trading.baseAssetBalance(ownerAddress, "USDC")
    }
      .getOrDefault(0.0)
    if (fundingContext?.owner == ownerAddress) primaryUsdcBalance.value = balance
  }

  suspend fun fetchSpotBalances(subaccount: String) = balanceMutex.withLock {
    // Spot holdings come with the account where the venue reports them, and not at all without
    // spot.
    if (accounts.snapshot.value.overview?.balances?.spot != null || !capabilities.spot) {
      local.update { it.copy(holdingsError = null) }
      return@withLock
    }
    val symbols =
      markets.catalog.value.quotes
        .filter { it.market.kind == MarketKind.SPOT }
        .map { it.market.symbol }
        .distinct() + "USDC"
    val result = runSuspendCatching {
      symbols.associateWith { trading.baseAssetBalance(subaccount, it) }
    }
    if (accounts.snapshot.value.account != subaccount) return@withLock
    result
      .onSuccess { values ->
        spotBalances.value = values.filterValues { it > 0.0 }
        local.update { it.copy(holdingsError = null) }
      }
      .onFailure {
        local.update { it.copy(holdingsError = "Some holdings couldn’t be updated.") }
      }
  }

  fun onVisibilityChanged(visible: Boolean) {
    fundingSwaps.setVisible(visible)
    fundingFees.setVisible(visible)
    if (visible) scheduleFundingFee(immediate = true) else clearFundingFee()
  }

  fun pollWhileVisible() {
    if (
      local.value.fundingMode == FundingMode.DEPOSIT &&
        !fundingSwaps.state.value.working &&
        fundingSwaps.state.value.step != FundingSwapStep.PENDING
    )
      fundingSwaps.refresh()
    scheduleFundingFee()
  }
}
