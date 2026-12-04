package xyz.mcxross.flare.venue.phoenix

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixProgramIds
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.api.PhoenixApiException
import xyz.mcxross.flare.phoenix.api.PhoenixStreamData
import xyz.mcxross.flare.phoenix.api.PhoenixStreamEvent
import xyz.mcxross.flare.phoenix.api.PhoenixSubscription
import xyz.mcxross.flare.phoenix.model.PhoenixTraderHeader
import xyz.mcxross.flare.phoenix.tx.PhoenixInstructions
import xyz.mcxross.flare.phoenix.tx.PhoenixOnboarding
import xyz.mcxross.flare.phoenix.tx.PhoenixPdas
import xyz.mcxross.flare.phoenix.tx.PhoenixTraderActivationStatus
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.solana.SolanaTransactionCodec
import xyz.mcxross.flare.solana.SolanaTransactionExecutor
import xyz.mcxross.flare.solana.userFacingSolanaError
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.FeeRates
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.ReferralSummary
import xyz.mcxross.flare.venue.model.Rewards
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingAccountStatus
import xyz.mcxross.flare.venue.model.TradingFees
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.flare.venue.model.TradingKeyScope
import xyz.mcxross.flare.venue.model.TwapOrder

/**
 * Phoenix Perpetuals [AccountRepository] & [RewardsRepository].
 *
 * Combines Phoenix's `traderState` REST + WebSocket snapshots, on-chain `Trader` PDA header
 * inspection (capabilities & delegated `positionAuthority`), Ember USDC deposits/withdrawals,
 * `DelegateTrader` key management, and referral activation.
 */
internal class PhoenixAccountRepository(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
  private val wallets: PhoenixWalletRepository,
  private val preferences: AppPreferences,
  private val executor: SolanaTransactionExecutor,
  private val referrals: PhoenixReferrals,
) : AccountRepository, RewardsRepository, AutoCloseable {
  private val mutableSnapshot = MutableStateFlow(AccountSnapshot())
  private val mutableHistory = MutableStateFlow(AccountHistorySnapshot())
  override val snapshot: StateFlow<AccountSnapshot> = mutableSnapshot.asStateFlow()
  override val history: StateFlow<AccountHistorySnapshot> = mutableHistory.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val refreshMutex = Mutex()
  private val historyMutex = Mutex()
  private val configuredLeverageByMarket = mutableMapOf<String, Int>()
  private var liveJob: Job? = null
  private var liveAuthority: String? = null
  private var cachedOnChainHeader: PhoenixTraderHeader? = null

  internal fun setMarketLeverage(marketId: String, leverage: Int) {
    configuredLeverageByMarket[marketId] = leverage
  }

  internal fun marketLeverage(marketId: String): Int =
    configuredLeverageByMarket[marketId] ?: DEFAULT_LEVERAGE

  internal fun cachedPositionAuthority(): String? = cachedOnChainHeader?.positionAuthority

  private suspend fun activeOwner(): String? = preferences.values.first().ownerAddress

  override suspend fun refresh() = refreshMutex.withLock {
    val ownerRaw = activeOwner()
    if (ownerRaw.isNullOrBlank()) {
      mutableSnapshot.value = AccountSnapshot(error = "Connect or import a Solana wallet.")
      return@withLock
    }
    val owner = SolanaAddress.parse(ownerRaw)
    if (preferences.values.first().selectedSubaccount == null) {
      preferences.setSelectedSubaccount(owner.base58)
    }
    if (mutableSnapshot.value.account != owner.base58) {
      mutableSnapshot.value = AccountSnapshot(account = owner.base58, loading = true)
    } else {
      mutableSnapshot.update { it.copy(loading = true, error = null) }
    }

    runSuspendCatching {
      coroutineScope {
        val snapDef = async { runSuspendCatching { exchangeStore.snapshot() }.getOrNull() }
        val traderDef = async {
          try {
            client.api.getTraderStateSnapshot(owner.base58, traderPdaIndex = 0)
          } catch (e: PhoenixApiException) {
            if (e.statusCode == 404) null else throw e
          }
        }
        val statsDef = async {
          runSuspendCatching { client.api.getLatestMarketsStats().markets }
            .getOrDefault(emptyList())
        }
        val onChainDef = async {
          val program =
            snapDef.await()?.exchange?.programId?.let { SolanaAddress.parse(it) }
              ?: SolanaAddress.parse(client.config.phoenixProgramId)
          runSuspendCatching {
            PhoenixOnboarding.inspectTraderOnChain(
              rpc = client.rpc,
              traderAuthority = owner,
              phoenixProgram = program,
            )
          }
            .getOrNull()
        }

        val traderState = traderDef.await()
        val stats = statsDef.await()
        val onChain = onChainDef.await()
        cachedOnChainHeader = onChain?.header
        val solPrice =
          stats.firstOrNull { it.symbol.startsWith("SOL", ignoreCase = true) }?.markPrice ?: 0.0

        val overview = PhoenixMappers.toAccountOverview(traderState, solPriceUsd = solPrice)
        val positions =
          PhoenixMappers.toPositions(
            response = traderState,
            marketLookup = { exchangeStore.cachedMarket(it) },
            leverageForMarket = ::marketLeverage,
          )
        val openOrders =
          PhoenixMappers.toOpenOrders(
            response = traderState,
            marketLookup = { exchangeStore.cachedMarket(it) },
          )

        AccountSnapshot(
          account = owner.base58,
          overview = overview,
          positions = positions,
          openOrders = openOrders,
          loading = false,
          stale = false,
        )
      }
    }
      .onSuccess { mutableSnapshot.value = it }
      .onFailure { err ->
        mutableSnapshot.update {
          it.copy(
            account = owner.base58,
            loading = false,
            stale = true,
            error = err.message ?: "Phoenix account data unavailable",
          )
        }
      }
    Unit
  }

  override suspend fun refreshHistory() = historyMutex.withLock {
    val ownerRaw = activeOwner() ?: return@withLock
    mutableHistory.update { it.copy(account = ownerRaw, loading = true, error = null) }
    runSuspendCatching {
      coroutineScope {
        val tradesDef = async {
          runSuspendCatching { client.api.getTraderTradesHistory(ownerRaw, limit = 100) }
            .getOrNull()
        }
        val ordersDef = async {
          runSuspendCatching { client.api.getTraderOrderHistory(ownerRaw, limit = 100) }.getOrNull()
        }
        val fundingDef = async {
          runSuspendCatching { client.api.getTraderFundingHistory(ownerRaw, limit = 100) }
            .getOrNull()
        }

        val tradesRes = tradesDef.await()
        val ordersRes = ordersDef.await()
        val fundingRes = fundingDef.await()

        val fills =
          tradesRes?.data.orEmpty().map { record ->
            val baseDec = exchangeStore.cachedMarket(record.marketSymbol)?.baseLotsDecimals ?: 2
            PhoenixMappers.toFill(record, baseDec)
          }
        val orders = ordersRes?.data.orEmpty().map(PhoenixMappers::toOrderHistory)
        val funding = fundingRes?.events.orEmpty().map(PhoenixMappers::toFundingPayment)

        AccountHistorySnapshot(
          account = ownerRaw,
          orders = orders,
          trades = fills,
          funding = funding,
          ordersHasMore = ordersRes?.hasMore ?: false,
          tradesHasMore = tradesRes?.hasMore ?: false,
          fundingHasMore = fundingRes?.hasMore ?: false,
          loading = false,
          stale = false,
        )
      }
    }
      .onSuccess { mutableHistory.value = it }
      .onFailure { err ->
        mutableHistory.update {
          it.copy(
            loading = false,
            stale = true,
            error = err.message ?: "Phoenix history unavailable",
          )
        }
      }
    Unit
  }

  override suspend fun loadMoreHistory(kind: AccountHistoryKind) {
    refreshHistory()
  }

  override fun startLive() {
    scope.launch {
      val owner = activeOwner()
      if (owner.isNullOrBlank()) return@launch
      if (liveJob?.isActive == true && liveAuthority == owner) return@launch
      liveJob?.cancel()
      liveAuthority = owner
      liveJob = scope.launch {
        runSuspendCatching { refresh() }
        client.stream
          .subscribe(setOf(PhoenixSubscription.TraderState(owner, traderPdaIndex = 0)))
          .collect { event ->
            when (event) {
              is PhoenixStreamEvent.Connected -> runSuspendCatching { refresh() }
              is PhoenixStreamEvent.Message -> {
                if (event.data is PhoenixStreamData.TraderState) {
                  // Refresh HTTP snapshot so enriched margin/liquidation values stay exact.
                  runSuspendCatching { refresh() }
                }
              }
              is PhoenixStreamEvent.Disconnected -> mutableSnapshot.update { it.copy(stale = true) }
              is PhoenixStreamEvent.Rejected -> Unit
            }
          }
      }
    }
  }

  override fun setForeground(active: Boolean) {
    client.setLiveDataEnabled(active)
    if (active) startLive()
  }

  override suspend fun delegations(): List<TradingKey> {
    val ownerRaw = activeOwner() ?: return emptyList()
    val owner = SolanaAddress.parse(ownerRaw)
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull()
    val program =
      snap?.exchange?.programId?.let { SolanaAddress.parse(it) }
        ?: SolanaAddress.parse(client.config.phoenixProgramId)
    val inspected = runSuspendCatching {
      PhoenixOnboarding.inspectTraderOnChain(client.rpc, owner, phoenixProgram = program)
    }
      .getOrNull()
    val header = inspected?.header ?: return emptyList()
    cachedOnChainHeader = header
    if (header.positionAuthority.isBlank() || header.positionAuthority == owner.base58) {
      return emptyList()
    }
    return listOf(
      TradingKey(
        address = header.positionAuthority,
        scope = TradingKeyScope.PERP_MARKETS,
      ),
    )
  }

  override suspend fun delegateApiWallet(
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): ActionState =
    try {
      val ownerRaw =
        activeOwner()
          ?: return ActionState.Failed(
            "Create or import a Solana wallet first.",
            definitelyNotSubmitted = true,
          )
      val owner = SolanaAddress.parse(ownerRaw)
      val exchange = exchangeStore.resolvedExchange()
      val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
      ensureTraderRegisteredOnChain(owner, prompt)
      val delegatedAddr = SolanaAddress.parse(wallets.createApiWallet(prompt))
      val ix =
        PhoenixInstructions.buildDelegateTraderIx(
          exchange = exchange,
          traderWallet = owner,
          traderAccount = traderPda,
          newPositionAuthority = delegatedAddr,
        )
      val blockhash = client.rpc.getLatestBlockhash()
      val executed =
        executor.signAndSendLocalTransaction(
          withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
          buildSignedBase64 = { signer ->
            val tx =
              SolanaTransactionCodec.buildAndSignInstructions(
                signer = signer,
                instructions = listOf(ix),
                recentBlockhash = blockhash.blockhash,
                computeUnitLimit = 100_000,
              )
            SolanaTransactionCodec.encodeBase64(tx)
          },
          allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
          expectedSigner = owner,
        )
      cachedOnChainHeader = cachedOnChainHeader?.copy(positionAuthority = delegatedAddr.base58)
      runSuspendCatching { refresh() }
      ActionState.Committed(
        reference = executed.signature,
        detail = "Delegated trading key authorized on Phoenix",
      )
    } catch (error: Throwable) {
      ActionState.Failed(error.userFacingSolanaError())
    }

  override suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState =
    try {
      val ownerRaw =
        activeOwner()
          ?: return ActionState.Failed("No active Solana wallet.", definitelyNotSubmitted = true)
      val owner = SolanaAddress.parse(ownerRaw)
      val exchange = exchangeStore.resolvedExchange()
      val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
      val ix =
        PhoenixInstructions.buildDelegateTraderIx(
          exchange = exchange,
          traderWallet = owner,
          traderAccount = traderPda,
          newPositionAuthority = owner,
        )
      val blockhash = client.rpc.getLatestBlockhash()
      val executed =
        executor.signAndSendLocalTransaction(
          withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
          buildSignedBase64 = { signer ->
            val tx =
              SolanaTransactionCodec.buildAndSignInstructions(
                signer = signer,
                instructions = listOf(ix),
                recentBlockhash = blockhash.blockhash,
                computeUnitLimit = 100_000,
              )
            SolanaTransactionCodec.encodeBase64(tx)
          },
          allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
          expectedSigner = owner,
        )
      if (preferences.values.first().apiWalletAddress == address) {
        wallets.discardApiWallet(prompt)
      }
      cachedOnChainHeader = cachedOnChainHeader?.copy(positionAuthority = owner.base58)
      runSuspendCatching { refresh() }
      ActionState.Committed(
        reference = executed.signature,
        detail = "Delegated key revoked; owner wallet restored",
      )
    } catch (error: Throwable) {
      ActionState.Failed(error.userFacingSolanaError())
    }

  override suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) {
    val ownerRaw = activeOwner() ?: return
    val owner = SolanaAddress.parse(ownerRaw)
    val exchange = exchangeStore.resolvedExchange()
    val inspected =
      PhoenixOnboarding.inspectTraderOnChain(
        rpc = client.rpc,
        traderAuthority = owner,
        phoenixProgram = exchange.phoenixProgram,
      )
    if (inspected.status == PhoenixTraderActivationStatus.MISSING) {
      // Attempt permissionless onboarding first; if invite-gated, surface a clear prompt.
      runSuspendCatching {
        wallets.withOwnerSigner(prompt) { signer ->
          PhoenixOnboarding.registerAndOnboard(
            api = client.api,
            rpc = client.rpc,
            signer = signer,
            allowedExtraProgramIds = setOf(exchange.phoenixProgram.base58),
          )
        }
      }
    }
    preferences.setSelectedSubaccount(owner.base58)
    runSuspendCatching { refresh() }
  }

  override suspend fun restoreTrading() {
    val owner = activeOwner() ?: return
    if (preferences.values.first().selectedSubaccount == null) {
      preferences.setSelectedSubaccount(owner)
    }
    refresh()
  }

  override suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) {
    wallets.importApiWallet(key, prompt) { delegatedAddr ->
      val owner = SolanaAddress.parse(subaccount)
      val snap = exchangeStore.snapshot()
      val inspected =
        PhoenixOnboarding.inspectTraderOnChain(
          rpc = client.rpc,
          traderAuthority = owner,
          phoenixProgram = SolanaAddress.parse(snap.exchange.programId),
        )
      check(inspected.header?.positionAuthority == delegatedAddr) {
        "This Solana key is not authorized as Phoenix's position authority for this wallet."
      }
    }
    preferences.setSelectedSubaccount(subaccount)
    refresh()
  }

  override suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> =
    activeOwner()?.let { subaccounts(it) } ?: emptyList()

  override suspend fun subaccounts(owner: String): List<TradingAccount> =
    listOf(
      TradingAccount(address = owner, owner = owner, label = "Main", primary = true, active = true),
    )

  override suspend fun tradingAccountStatus(address: String): TradingAccountStatus? {
    if (!SolanaAddress.isValid(address)) return TradingAccountStatus.NOT_A_TRADING_ACCOUNT
    val owner = SolanaAddress.parse(address)
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull() ?: return null
    val inspected =
      runSuspendCatching {
        PhoenixOnboarding.inspectTraderOnChain(
          rpc = client.rpc,
          traderAuthority = owner,
          phoenixProgram = SolanaAddress.parse(snap.exchange.programId),
        )
      }
        .getOrNull() ?: return null
    return when (inspected.status) {
      PhoenixTraderActivationStatus.ACTIVATED -> TradingAccountStatus.ACTIVE
      PhoenixTraderActivationStatus.REGISTERED -> TradingAccountStatus.INACTIVE
      PhoenixTraderActivationStatus.MISSING -> TradingAccountStatus.NOT_A_TRADING_ACCOUNT
    }
  }

  override suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) {
    preferences.setSelectedSubaccount(subaccount)
    refresh()
  }

  override suspend fun createSubaccount(prompt: VaultPrompt, feePayment: FeePayment): ActionState =
    ActionState.Failed(
      "Phoenix uses one primary cross-margin account per wallet.",
      definitelyNotSubmitted = true,
    )

  override suspend fun openTradingAccount(prompt: VaultPrompt): String {
    val ownerRaw = activeOwner() ?: error("Create or import a Solana wallet first.")
    prepareTradingWallet(prompt)
    return ownerRaw
  }

  override suspend fun estimateFundingFee(amount: String, withdrawing: Boolean): NetworkFee =
    // Standard Solana base fee (5,000 lamports) + small compute budget headroom.
    NetworkFee(estimate = 10_000uL, maximum = 50_000uL, covered = false)

  override fun depositUsdc(
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    emit(ActionState.AwaitingAuthorization)
    val outcome =
      try {
        val quoteLots = PhoenixUnits.usdToQuoteLots(amount)
        require(quoteLots > 0L) { "Enter a USDC deposit amount greater than zero." }
        val ownerRaw = activeOwner() ?: error("Connect or import a Solana wallet first.")
        val owner = SolanaAddress.parse(ownerRaw)
        val exchange = exchangeStore.resolvedExchange()
        ensureTraderActivatedForCollateral(owner)
        val traderPda =
          PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
        val ixs =
          PhoenixInstructions.buildUsdcDepositIxs(
            exchange = exchange,
            traderAuthority = owner,
            traderAccount = traderPda,
            amountQuoteLots = quoteLots,
            feePayer = owner,
          )
        val blockhash = client.rpc.getLatestBlockhash()
        val executed =
          executor.signAndSendLocalTransaction(
            withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
            buildSignedBase64 = { signer ->
              val tx =
                SolanaTransactionCodec.buildAndSignInstructions(
                  signer = signer,
                  instructions = ixs,
                  recentBlockhash = blockhash.blockhash,
                  computeUnitLimit = 250_000,
                )
              SolanaTransactionCodec.encodeBase64(tx)
            },
            allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
            expectedSigner = owner,
          )
        runSuspendCatching { refresh() }
        ActionState.Committed(
          reference = executed.signature,
          detail = "Deposited $amount USDC to Phoenix margin",
        )
      } catch (error: Throwable) {
        ActionState.Failed(error.userFacingSolanaError())
      }
    emit(outcome)
  }

  override fun withdrawUsdc(
    amount: String,
    destination: String?,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    emit(ActionState.AwaitingAuthorization)
    val outcome =
      try {
        val quoteLots = PhoenixUnits.usdToQuoteLots(amount)
        require(quoteLots > 0L) { "Enter a USDC withdrawal amount greater than zero." }
        val ownerRaw = activeOwner() ?: error("Connect or import a Solana wallet first.")
        val owner = SolanaAddress.parse(ownerRaw)
        val exchange = exchangeStore.resolvedExchange()
        val traderPda =
          PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
        val ixs =
          PhoenixInstructions.buildUsdcWithdrawIxs(
            exchange = exchange,
            traderAuthority = owner,
            traderAccount = traderPda,
            amountQuoteLots = quoteLots,
            feePayer = owner,
          )
        val blockhash = client.rpc.getLatestBlockhash()
        val executed =
          executor.signAndSendLocalTransaction(
            withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
            buildSignedBase64 = { signer ->
              val tx =
                SolanaTransactionCodec.buildAndSignInstructions(
                  signer = signer,
                  instructions = ixs,
                  recentBlockhash = blockhash.blockhash,
                  computeUnitLimit = 300_000,
                )
              SolanaTransactionCodec.encodeBase64(tx)
            },
            allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
            expectedSigner = owner,
          )

        val destClean = destination?.trim()?.takeIf { it.isNotEmpty() && it != owner.base58 }
        val finalRef =
          if (destClean != null) {
            val destAddr = SolanaAddress.parse(destClean)
            val bh2 = client.rpc.getLatestBlockhash()
            val sent =
              executor.signAndSendLocalTransaction(
                withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
                buildSignedBase64 = { signer ->
                  val transferTx =
                    SolanaTransactionCodec.buildAndSignSplTransfer(
                      signer = signer,
                      destinationOwner = destAddr,
                      mint = exchange.usdcMint,
                      amountRaw = quoteLots,
                      decimals = PhoenixUnits.QUOTE_DECIMALS,
                      recentBlockhash = bh2.blockhash,
                    )
                  SolanaTransactionCodec.encodeBase64(transferTx)
                },
                allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
                expectedSigner = owner,
              )
            sent.signature
          } else {
            executed.signature
          }
        runSuspendCatching { refresh() }
        ActionState.Committed(
          reference = finalRef,
          detail = "Withdrew $amount USDC from Phoenix margin",
        )
      } catch (error: Throwable) {
        ActionState.Failed(error.userFacingSolanaError())
      }
    emit(outcome)
  }

  override suspend fun approveBuilderFee(
    builderAddress: String,
    feeBps: UInt,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState {
    require(builderAddress.isNotBlank()) { "No builder address configured" }
    require(feeBps in 1u..10u) { "Builder fee must be between 1 and 10 bps" }
    val owner = activeOwner() ?: return ActionState.Failed("No Phoenix wallet selected")
    // Flight builder routing is per-instruction on Phoenix (no separate on-chain approval tx).
    preferences.setBuilderApproval(owner, maxFee = feeBps.toLong() * 100L, spot = false)
    preferences.setBuilderSupport(builderAddress, feeBps.toInt(), builderApproved = true)
    return ActionState.Committed(reference = "flight-enabled", detail = "Builder support enabled")
  }

  override suspend fun revokeBuilderFee(
    builderAddress: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState {
    val owner = activeOwner() ?: return ActionState.Failed("No Phoenix wallet selected")
    preferences.setBuilderApproval(owner, maxFee = 0L, spot = false)
    preferences.setBuilderApproved(false)
    return ActionState.Committed(reference = "flight-disabled", detail = "Builder support disabled")
  }

  override suspend fun portfolioChart(
    range: PortfolioChartRange,
    metric: PortfolioMetric,
  ): List<SeriesPoint> {
    val ownerRaw = activeOwner() ?: return emptyList()
    val owner = SolanaAddress.parse(ownerRaw)
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull()
    val program =
      snap?.exchange?.programId?.let { SolanaAddress.parse(it) }
        ?: SolanaAddress.parse(client.config.phoenixProgramId)
    val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = program)
    val now = Clock.System.now().toEpochMilliseconds()
    val (resolution, spanMs) =
      when (range) {
        PortfolioChartRange.DAY_1 -> "15m" to 86_400_000L
        PortfolioChartRange.WEEK_1 -> "1h" to 7 * 86_400_000L
        PortfolioChartRange.MONTH_1 -> "4h" to 30 * 86_400_000L
        PortfolioChartRange.ALL -> "1d" to 365 * 86_400_000L
      }
    val startMs = (now - spanMs).coerceAtLeast(0L)
    return runSuspendCatching {
        when (metric) {
          PortfolioMetric.EQUITY ->
            client.api
              .getTraderPortfolioValues(
                traderPda.base58,
                resolution = resolution,
                startTimeMs = startMs,
                endTimeMs = now,
              )
              .map { SeriesPoint(timeMs = it.timestamp, value = it.value) }
              .sortedBy { it.timeMs }
          PortfolioMetric.PNL ->
            client.api
              .getTraderPnlValues(
                traderPda.base58,
                resolution = resolution,
                startTimeMs = startMs,
                endTimeMs = now,
              )
              .map { SeriesPoint(timeMs = it.timestamp, value = it.cumulativePnl) }
              .sortedBy { it.timeMs }
        }
      }
      .getOrDefault(emptyList())
  }

  override suspend fun fees(): TradingFees? {
    val snap = runSuspendCatching { exchangeStore.snapshot() }.getOrNull() ?: return null
    val firstMarket = snap.markets.firstOrNull() ?: return null
    return TradingFees(
      perp = FeeRates(makerRate = firstMarket.makerFee, takerRate = firstMarket.takerFee),
    )
  }

  override suspend fun activeTwaps(): List<TwapOrder> = emptyList()

  override suspend fun twapHistory(limit: Int): List<TwapOrder> = emptyList()

  override suspend fun rewards(): Rewards? {
    val ownerRaw = activeOwner() ?: return null
    val invite = runSuspendCatching { client.api.checkInviteWallet(ownerRaw) }.getOrNull()
    return Rewards(
      referral =
        ReferralSummary(
          referredBy = invite?.inviteCodeUsed,
          codeUnlocked = invite?.whitelisted ?: false,
        ),
    )
  }

  override suspend fun redeemReferralCode(code: String): Boolean {
    val ownerRaw = activeOwner() ?: return false
    val status =
      referrals.apply(
        owner = ownerRaw,
        code = code,
        prompt =
          VaultPrompt(
            title = "Activate Phoenix referral",
            subtitle = "Sign to activate your Phoenix Perpetuals trading account.",
          ),
      )
    return status.eligibility == xyz.mcxross.flare.feature.referrals.ReferralEligibility.BOUND
  }

  internal suspend fun ensureTraderActivatedForCollateral(owner: SolanaAddress) {
    val snap = exchangeStore.snapshot()
    val inspected =
      PhoenixOnboarding.inspectTraderOnChain(
        rpc = client.rpc,
        traderAuthority = owner,
        phoenixProgram = SolanaAddress.parse(snap.exchange.programId),
      )
    if (inspected.status != PhoenixTraderActivationStatus.ACTIVATED) {
      throw IllegalStateException(
        "Activate your Phoenix account first (enter a referral code in Setup or Rewards).",
      )
    }
  }

  private suspend fun ensureTraderRegisteredOnChain(owner: SolanaAddress, prompt: VaultPrompt) {
    val exchange = exchangeStore.resolvedExchange()
    val inspected =
      PhoenixOnboarding.inspectTraderOnChain(
        rpc = client.rpc,
        traderAuthority = owner,
        phoenixProgram = exchange.phoenixProgram,
      )
    if (inspected.status == PhoenixTraderActivationStatus.MISSING) {
      val registerIx =
        PhoenixInstructions.buildRegisterTraderIx(
          exchange = exchange,
          payer = owner,
          traderAuthority = owner,
          traderAccount = inspected.traderPda,
        )
      val bh = client.rpc.getLatestBlockhash()
      executor.signAndSendLocalTransaction(
        withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignInstructions(
              signer = signer,
              instructions = listOf(registerIx),
              recentBlockhash = bh.blockhash,
              computeUnitLimit = 100_000,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
        expectedSigner = owner,
      )
    }
  }

  override fun close() {
    liveJob?.cancel()
    scope.cancel()
  }

  private companion object {
    const val DEFAULT_LEVERAGE = 10
  }
}
