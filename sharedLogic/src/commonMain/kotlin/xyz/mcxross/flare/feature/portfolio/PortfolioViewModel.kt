package xyz.mcxross.flare.feature.portfolio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.math.pow
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.SwapRepository
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.data.gatedBy
import xyz.mcxross.flare.design.actionFailure
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.isAuthorizationCancelled
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.SessionRecapDao
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric

class PortfolioViewModel(
  private val accounts: AccountRepository,
  private val wallets: WalletRepository,
  private val preferences: AppPreferences,
  private val trading: TradingRepository,
  private val markets: MarketsRepository,
  marketDetails: MarketDetailsRepository,
  venue: VenueDescriptor,
  vaultsRepository: VaultsRepository? = null,
  private val rewardsRepository: RewardsRepository? = null,
  private val assetCatalog: AssetCatalogRepository? = null,
  setupGate: AccountSetupGate? = null,
  swaps: SwapRepository? = null,
  private val predictionsRepository: PredictionsRepository? = null,
  sessionRecapDao: SessionRecapDao? = null,
) : ViewModel() {
  private val capabilities = venue.capabilities
  private val feePolicy = venue.feePolicy
  private val chain = venue.chain
  private val predictionsEnabled = capabilities.predictions && predictionsRepository != null
  private val local =
    MutableStateFlow(
      PortfolioUiState(
        capabilities = capabilities,
        showsNetworkFees = feePolicy.showsNetworkFees,
        feeToken = chain.feeToken,
        rewardPointsName = venue.rewardPointsName,
        referralGate = venue.referralGate,
        vaultsAvailable = vaultsRepository != null,
        rewardsAvailable = rewardsRepository != null,
        predictionsAvailable = predictionsEnabled,
      ),
    )
  private var chartJob: Job? = null
  private var rewardsJob: Job? = null
  private var chartKey: Pair<PortfolioChartRange, PortfolioMetric>? = null
  private var actionAttempt = 0L

  private val positions =
    PortfolioPositionController(
      accounts = accounts,
      trading = trading,
      markets = markets,
      marketDetails = marketDetails,
      preferences = preferences,
      showsNetworkFees = feePolicy.showsNetworkFees,
      feeToken = chain.feeToken,
      scope = viewModelScope,
      local = local,
      uiStateProvider = { uiState },
      launchAction = ::launchAction,
      sessionRecapDao = sessionRecapDao,
    )

  private val funding =
    PortfolioFundingController(
      accounts = accounts,
      trading = trading,
      wallets = wallets,
      preferences = preferences,
      markets = markets,
      swaps = swaps,
      capabilities = capabilities,
      showsNetworkFees = feePolicy.showsNetworkFees,
      feeToken = chain.feeToken,
      scope = viewModelScope,
      local = local,
      uiStateProvider = { uiState },
      launchAction = ::launchAction,
    )

  private val vaults =
    PortfolioVaultsController(
      accounts = accounts,
      vaultsRepository = vaultsRepository,
      vaultPolicy = venue.vaults,
      scope = viewModelScope,
      local = local,
      launchAction = ::launchAction,
    )

  init {
    viewModelScope.launch {
      // What's still settling clears once the account itself shows the outcome.
      accounts.snapshot.collect { snapshot ->
        local.update { state ->
          val managed =
            snapshot.positions.firstOrNull { it.marketId == state.managedPositionMarket }
          state.copy(
            closingPositions =
              state.closingPositions.filterTo(mutableSetOf()) { market ->
                snapshot.positions.any { it.marketId == market }
              },
            exitsSettling =
              state.exitsSettling &&
                managed != null &&
                exitChanges(state.takeProfitInput, state.stopLossInput, managed).any,
          )
        }
      }
    }
    setupGate?.let { gate ->
      viewModelScope.launch {
        gate.need.collect { need ->
          local.update { it.copy(setupNeed = need, capabilities = capabilities.gatedBy(need)) }
        }
      }
    }
    viewModelScope.launch { runSuspendCatching { accounts.refresh() } }
    viewModelScope.launch { funding.observeWalletContext() }
    viewModelScope.launch {
      accounts.snapshot
        .mapNotNull { it.account }
        .distinctUntilChanged()
        .collect { subaccount ->
          funding.fetchSpotBalances(subaccount)
          if (local.value.historyVisible) fetchPortfolioChart()
          fetchRewards()
          vaults.onSubaccountChanged()
          if (predictionsEnabled) {
            runSuspendCatching { predictionsRepository?.refreshPositions() }
          }
        }
    }
    viewModelScope.launch {
      markets.catalog
        .map { catalog ->
          catalog.quotes.filter { it.market.kind == MarketKind.SPOT }.map { it.market.id }.sorted()
        }
        .distinctUntilChanged()
        .collect { spotMarketAddresses ->
          if (spotMarketAddresses.isNotEmpty()) {
            accounts.snapshot.value.account?.let { funding.fetchSpotBalances(it) }
          }
        }
    }
    viewModelScope.launch {
      var wasPending = false
      trading.pendingTransactions.collect { pending ->
        if (wasPending && pending.isEmpty()) {
          accounts.snapshot.value.account?.let { funding.fetchSpotBalances(it) }
        }
        wasPending = pending.isNotEmpty()
      }
    }
  }

  val uiState: StateFlow<PortfolioUiState> =
    combine(
        local,
        wallets.profile,
        accounts.snapshot,
        trading.pendingTransactions,
        funding.primaryUsdcBalance,
      ) { state, profile, account, pending, primaryUsdc ->
        state.copy(
          profile = profile,
          account = account,
          pendingTransactions = pending,
          primaryUsdcBalance = primaryUsdc,
        )
      }
      .combine(preferences.values) { state, saved ->
        state.copy(
          pendingWithdrawal =
            saved.profiles.firstOrNull { it.id == saved.activeProfileId }?.withdrawal,
        )
      }
      .combine(funding.swapState) { state, swap ->
        val capacity = swap.capacity
        state.copy(
          fundingSwap = swap,
          busy = state.busy || swap.working,
          primaryUsdcBalance =
            capacity?.let {
              it.outputBalance.toDouble() / 10.0.pow(it.output.decimals)
            } ?: state.primaryUsdcBalance,
        )
      }
      .combine(funding.spotBalances) { state, balances -> state to balances }
      .combine(markets.catalog) { (state, balances), catalog ->
        val nonSpotPositions =
          state.account.positions.filter { pos ->
            catalog.quotes.none {
              it.market.id == pos.marketId && it.market.kind == MarketKind.SPOT
            }
          }

        val holdings = mutableListOf<SpotHolding>()

        // Collateral is an owned balance, not the amount currently available to withdraw. Like any
        // holding, it's listed only when there is some.
        state.account.overview
          ?.balances
          ?.collateral
          ?.takeIf { it > 0.0 }
          ?.let { cash ->
            holdings.add(
              SpotHolding(
                "USDC",
                "Trading collateral",
                quantity = cash,
                markPrice = 1.0,
                valueUsd = cash,
                isCollateral = true,
                badge = "MARGIN",
              ),
            )
          }
        val spot = state.account.overview?.balances?.spot
        if (spot != null) {
          val assets =
            (spot.assets.map { it.assetId } + spot.reserved.map { it.assetId }).distinct()
          assets.forEach { address ->
            val position = spot.assets.firstOrNull { it.assetId == address }
            val reserved = spot.reserved.filter { it.assetId == address }
            val reservationMarket =
              reserved.firstOrNull()?.let { item ->
                catalog.quotes.firstOrNull { it.market.id == item.marketId }
              }
            val symbol =
              position?.symbol?.takeIf { it.isNotBlank() }
                ?: if (reserved.firstOrNull()?.isBuy == true) "USDC"
                else reservationMarket?.market?.symbol ?: shortAddress(address)
            val quote =
              catalog.quotes.firstOrNull {
                it.market.kind == MarketKind.SPOT &&
                  it.market.symbol.substringBefore("/").equals(symbol, true)
              }
            val reservedQuantity = reserved.sumOf { it.amount }
            val quantity = (position?.amount ?: 0.0) + reservedQuantity
            if (quantity > 0) {
              val value = (position?.valueUsd ?: 0.0) + reserved.sumOf { it.valueUsd }
              holdings.add(
                SpotHolding(
                  symbol,
                  assetCatalog?.assetFor(symbol)?.name
                    ?: if (symbol == chain.feeToken) chain.name else symbol,
                  assetId = address,
                  marketAddress = quote?.market?.id,
                  quantity = quantity,
                  markPrice = if (quantity > 0) value / quantity else 0.0,
                  valueUsd = value,
                  badge = "SPOT",
                  reservedQuantity = reservedQuantity,
                ),
              )
            }
          }
        } else {
          balances
            .filterValues { it > 0 }
            .forEach { (symbol, quantity) ->
              val quote =
                catalog.quotes.firstOrNull {
                  it.market.kind == MarketKind.SPOT &&
                    it.market.symbol.substringBefore("/").equals(symbol, true)
                }
              val price = if (symbol == "USDC") 1.0 else quote?.markPrice ?: 0.0
              holdings.add(
                SpotHolding(
                  symbol,
                  assetCatalog?.assetFor(symbol)?.name
                    ?: if (symbol == chain.feeToken) chain.name else symbol,
                  marketAddress = quote?.market?.id,
                  quantity = quantity,
                  markPrice = price,
                  valueUsd = quantity * price,
                  badge = "SPOT",
                ),
              )
            }
        }

        val sortedHoldings =
          holdings.sortedWith(
            compareByDescending<SpotHolding> { it.isCollateral }.thenByDescending { it.valueUsd },
          )

        state.copy(
          account = state.account.copy(positions = nonSpotPositions),
          spotHoldings = sortedHoldings,
          marketSymbols = catalog.quotes.associate { it.market.id to it.market.symbol },
          // Only the markets with open positions are ever looked up. Keeping the others out means a
          // price tick elsewhere leaves this state equal, so the portfolio doesn't recompose for
          // it.
          markPrices =
            nonSpotPositions
              .mapTo(HashSet()) { it.marketId }
              .let { held ->
                catalog.quotes
                  .filter { it.market.id in held }
                  .associate { it.market.id to it.markPrice }
              },
        )
      }
      .let { base ->
        val repo = predictionsRepository
        if (repo == null) base
        else {
          base.combine(repo.account) { state, pred ->
            state.copy(
              predictionPositions = pred.positions,
              predictionNotice = pred.error,
            )
          }
        }
      }
      .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PortfolioUiState())

  fun onIntent(intent: PortfolioIntent) {
    when (intent) {
      is PortfolioIntent.SetHistoryVisible -> {
        local.update { it.copy(historyVisible = intent.visible) }
        if (intent.visible && chartJob?.isActive != true) fetchPortfolioChart()
        if (!intent.visible) {
          chartJob?.cancel()
          local.update { it.copy(chartLoading = false) }
        }
      }
      is PortfolioIntent.SelectChartRange -> {
        local.update { it.copy(chartRange = intent.range) }
        fetchPortfolioChart()
      }
      is PortfolioIntent.SelectChartMetric -> {
        local.update { it.copy(chartMetric = intent.metric) }
        fetchPortfolioChart()
      }
      PortfolioIntent.Refresh ->
        viewModelScope.launch {
          runSuspendCatching {
            accounts.refresh()
            markets.refresh()
            accounts.snapshot.value.account?.let { funding.fetchSpotBalances(it) }
            uiState.value.profile.ownerAddress?.let { funding.fetchPrimaryUsdcBalance(it) }
            fetchPortfolioChart()
            fetchRewards()
            vaults.refreshVaults()
            if (predictionsEnabled) {
              predictionsRepository?.refreshPositions()
            }
          }
        }
      is PortfolioIntent.ChangeWithdrawalDestination ->
        funding.changeWithdrawalDestination(intent.value)
      is PortfolioIntent.OpenFunding -> funding.openFunding(intent.mode)
      is PortfolioIntent.SelectFundingMode -> funding.selectFundingMode(intent.mode)
      is PortfolioIntent.ChangeFundingAmount ->
        funding.changeFundingAmount(intent.value, intent.immediate)
      PortfolioIntent.SubmitFunding -> funding.submitFunding(feePolicy.defaultTransferFeePayment)
      PortfolioIntent.CloseFunding -> funding.closeFunding()
      PortfolioIntent.BeginFundingSwap -> funding.beginFundingSwap()
      is PortfolioIntent.ChangeSwapAmount -> funding.changeSwapAmount(intent.value, intent.kind)
      PortfolioIntent.UseMaximumSwap -> funding.useMaximumSwap()
      PortfolioIntent.ConfirmSwap -> funding.confirmSwap()
      PortfolioIntent.ConfirmSwapSelfPay -> funding.confirmSwap(selfPay = true)
      PortfolioIntent.BackFromSwap -> funding.backFromSwap()
      PortfolioIntent.RefreshFundingWallet -> funding.refreshFundingWallet()
      PortfolioIntent.ReconcileSwap -> funding.reconcileSwap()
      is PortfolioIntent.ManagePosition -> positions.managePosition(intent.market)
      PortfolioIntent.DismissPositionManagement -> positions.dismissPositionManagement()
      is PortfolioIntent.PrepareClose -> positions.prepareCloseRequest(intent.market)
      is PortfolioIntent.ClosePosition -> positions.requestClose(intent.market)
      PortfolioIntent.CancelClose -> positions.cancelClose()
      PortfolioIntent.CloseHandled -> positions.markCloseHandled()
      is PortfolioIntent.ChangeTakeProfit -> positions.changeTakeProfit(intent.value)
      is PortfolioIntent.ChangeStopLoss -> positions.changeStopLoss(intent.value)
      PortfolioIntent.SubmitTpSl -> positions.setTpSl()
      is PortfolioIntent.OpenVaultAction -> vaults.openVaultAction(intent.vault, intent.mode)
      is PortfolioIntent.ChangeVaultAmount -> vaults.changeVaultAmount(intent.value)
      PortfolioIntent.SubmitVaultAction -> vaults.submitVaultAction()
      PortfolioIntent.DismissVaultAction -> vaults.dismissVaultAction()
      PortfolioIntent.RefreshVaults -> vaults.refreshVaults()
      is PortfolioIntent.InspectVaultCollateral ->
        vaults.inspectVaultCollateral(intent.vaultAddress)
      is PortfolioIntent.ClosePrediction -> closePrediction(intent.positionId)
      is PortfolioIntent.ClaimPrediction -> claimPrediction(intent.positionId)
    }
  }

  private fun closePrediction(positionId: String) {
    val repo = predictionsRepository ?: return
    launchAction("Prediction position wasn't sold.") {
      local.update {
        it.copy(
          closingPredictionIds = it.closingPredictionIds + positionId,
          predictionNotice = null,
        )
      }
      try {
        repo.closePosition(
          positionId = positionId,
          prompt = VaultPrompt("Sell prediction", "Confirm to sell prediction position"),
        )
        repo.refreshPositions()
      } finally {
        local.update { it.copy(closingPredictionIds = it.closingPredictionIds - positionId) }
      }
    }
  }

  private fun claimPrediction(positionId: String) {
    val repo = predictionsRepository ?: return
    launchAction("Payout wasn't claimed.") {
      local.update {
        it.copy(
          claimingPredictionIds = it.claimingPredictionIds + positionId,
          predictionNotice = null,
        )
      }
      try {
        repo.claimPosition(
          positionId = positionId,
          prompt = VaultPrompt("Claim payout", "Confirm to claim prediction payout"),
        )
        repo.refreshPositions()
      } finally {
        local.update { it.copy(claimingPredictionIds = it.claimingPredictionIds - positionId) }
      }
    }
  }

  /** Keeps [market]'s book live while its position is on screen, so closing needn't wait for it. */
  suspend fun followPositionBook(market: String) = positions.followPositionBook(market)

  /** Retry only reads, and only while the route is visible. Mutations never enter this loop. */
  suspend fun refreshWhileVisible() {
    funding.onVisibilityChanged(true)
    try {
      var waitMs = 2_000L
      while (currentCoroutineContext().isActive) {
        delay(waitMs)
        funding.pollWhileVisible()
        val snapshot = accounts.snapshot.value
        val failed =
          snapshot.stale ||
            snapshot.error != null ||
            local.value.vaultsError != null ||
            local.value.rewardsError ||
            local.value.holdingsError != null ||
            (local.value.historyVisible && local.value.chartError != null)
        if (
          snapshot.account != null &&
            (snapshot.stale || snapshot.error != null) &&
            !snapshot.loading
        ) {
          runSuspendCatching { accounts.restoreTrading() }
        }
        if (
          local.value.historyVisible && local.value.chartError != null && chartJob?.isActive != true
        ) {
          fetchPortfolioChart()
        }
        vaults.refreshIfErrored()
        if (local.value.rewardsError && rewardsJob?.isActive != true) fetchRewards()
        if (local.value.holdingsError != null) {
          snapshot.account?.let { funding.fetchSpotBalances(it) }
        }
        waitMs = if (failed) (waitMs * 2).coerceAtMost(30_000L) else 15_000L
      }
    } finally {
      funding.onVisibilityChanged(false)
    }
  }

  private fun fetchPortfolioChart() {
    chartJob?.cancel()
    val range = local.value.chartRange
    val metric = local.value.chartMetric
    val sameSelection = chartKey == (range to metric)
    chartKey = range to metric
    chartJob = viewModelScope.launch {
      local.update {
        it.copy(
          chartLoading = true,
          chartPoints = if (sameSelection) it.chartPoints else emptyList(),
          chartLoaded = sameSelection && it.chartLoaded,
          chartError = if (sameSelection) it.chartError else null,
        )
      }
      runSuspendCatching { accounts.portfolioChart(range, metric) }
        .onSuccess { points ->
          local.update {
            it.copy(
              chartPoints = points,
              chartLoading = false,
              chartLoaded = true,
              chartError = null,
            )
          }
        }
        .onFailure {
          local.update {
            it.copy(
              chartLoading = false,
              chartError = "History is temporarily unavailable. Reconnecting automatically.",
            )
          }
        }
    }
  }

  /** A part that fails to load keeps what was shown for it, and is retried while visible. */
  private fun fetchRewards() {
    val repository = rewardsRepository ?: return
    if (rewardsJob?.isActive == true) return
    rewardsJob = viewModelScope.launch {
      launch {
        // A chart the venue has no history for simply doesn't appear.
        runSuspendCatching { repository.pointsHistory() }
          .onSuccess { history -> local.update { it.copy(pointsHistory = history) } }
      }
      val result = runSuspendCatching { repository.rewards() }
      local.update {
        val rewards = result.getOrNull()
        it.copy(
          rewards =
            if (result.isFailure) it.rewards else rewards?.keepingUnavailableFrom(it.rewards),
          rewardsLoaded = true,
          rewardsError = result.isFailure || rewards?.unavailable?.isNotEmpty() == true,
        )
      }
    }
  }

  /** [outcome] states what did not happen, so a failure reads as a result instead of a log line. */
  private fun launchAction(outcome: String, block: suspend () -> Unit) {
    if (local.value.busy || funding.swapState.value.working) return
    // An action sent and settling may already have freed the screen for the next one.
    val attempt = ++actionAttempt
    viewModelScope.launch {
      local.update { it.copy(busy = true, actionError = null) }
      try {
        runSuspendCatching { block() }
          .onFailure { error ->
            if (!error.isAuthorizationCancelled())
              local.update { it.copy(actionError = actionFailure(error.message, outcome)) }
          }
      } finally {
        if (attempt == actionAttempt) local.update { it.copy(busy = false) }
      }
    }
  }

  fun refreshVaults() = vaults.refreshVaults()
}
