package xyz.mcxross.flare.venue.jupiter

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.model.GumOpenOrderDto
import xyz.mcxross.flare.jupiter.model.GumPositionDto
import xyz.mcxross.flare.jupiter.model.PerpsLimitOrderDto
import xyz.mcxross.flare.jupiter.model.PerpsPositionDto
import xyz.mcxross.flare.jupiter.model.PerpsTpslPositionRequestDto
import xyz.mcxross.flare.jupiter.model.PerpsTradeDto
import xyz.mcxross.flare.jupiter.model.PriceV3Entry
import xyz.mcxross.flare.jupiter.model.TriggerOrderRecord
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.solana.SolanaTransactionCodec
import xyz.mcxross.flare.solana.SplTokenAccount
import xyz.mcxross.flare.solana.userFacingSolanaError
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.Balances
import xyz.mcxross.flare.venue.model.Fill
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderHistoryEntry
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.SpotBalance
import xyz.mcxross.flare.venue.model.SpotBalances
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.flare.venue.model.TwapOrder

/**
 * Solana + Jupiter [AccountRepository] combining native SOL & SPL/Token-2022 balances, JLP Perps
 * positions/limit/TPSL orders, GUM Orderbook Perps positions/orders, Jupiter Trigger limit orders,
 * and trade history.
 */
internal class JupiterAccountRepository(
  private val client: JupiterClient,
  private val executor: JupiterSolanaExecutor,
  private val preferences: AppPreferences,
) : AccountRepository, AutoCloseable {
  private val mutableSnapshot = MutableStateFlow(AccountSnapshot())
  private val mutableHistory = MutableStateFlow(AccountHistorySnapshot())
  override val snapshot: StateFlow<AccountSnapshot> = mutableSnapshot.asStateFlow()
  override val history: StateFlow<AccountHistorySnapshot> = mutableHistory.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val refreshMutex = Mutex()
  private val historyMutex = Mutex()
  private val configuredLeverageByMarket = mutableMapOf<String, Int>()
  private var liveJob: Job? = null

  internal fun setMarketLeverage(marketId: String, leverage: Int) {
    configuredLeverageByMarket[marketId] = leverage
  }

  internal fun marketLeverage(marketId: String): Int =
    configuredLeverageByMarket[marketId] ?: DEFAULT_PERPS_LEVERAGE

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
        val lamportsDef = async { client.rpc.getBalance(owner) }
        val splDef = async {
          runSuspendCatching { client.rpc.getAllSplTokenAccounts(owner) }.getOrDefault(emptyList())
        }
        val jlpPosDef = async {
          runSuspendCatching { client.perps.positions(owner.base58).dataList }
            .getOrDefault(emptyList())
        }
        val jlpLimitDef = async {
          runSuspendCatching { client.perps.limitOrders(owner.base58).dataList }
            .getOrDefault(emptyList())
        }
        val triggerOrdersDef = async {
          runSuspendCatching { client.spot.triggerOrders(owner.base58, "active").orders }
            .getOrDefault(emptyList())
        }
        val gumAccountDef = async {
          runSuspendCatching { client.gum.account(owner.base58) }.getOrNull()
        }
        val gumBalancesDef = async {
          runSuspendCatching { client.gum.balances(owner.base58) }.getOrNull()
        }

        val lamports = lamportsDef.await()
        val splAccounts = splDef.await()
        val jlpPositions = jlpPosDef.await()
        val jlpLimitOrders = jlpLimitDef.await()
        val triggerOrders = triggerOrdersDef.await()
        val gumAccount = gumAccountDef.await()
        val gumBalances = gumBalancesDef.await()

        val mintsToPrice = (splAccounts.map { it.mint } + SolanaProgramIds.SOL_MINT).distinct()
        val prices = runSuspendCatching {
          client.spot.prices(mintsToPrice)
        }
          .getOrDefault(emptyMap())

        val solAmount = lamports.toDouble() / LAMPORTS_PER_SOL
        val solPrice = prices[SolanaProgramIds.SOL_MINT]?.usdPrice ?: 0.0
        val spotList = buildSpotBalances(solAmount, solPrice, splAccounts, prices)
        val spotTotalUsd = spotList.sumOf { it.valueUsd }
        val usdcFree =
          spotList.firstOrNull { it.assetId == SolanaProgramIds.USDC_MINT }?.amount ?: 0.0

        val jlpCollateralUsd = jlpPositions.sumOf {
          (it.collateralUsd.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
        }
        val jlpUnrealizedPnl = jlpPositions.sumOf {
          ((it.pnlAfterFeesUsd ?: it.pnlBeforeFeesUsd)?.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
        }

        val gumSub =
          gumAccount?.subaccounts?.firstOrNull { it.subaccountId == 0 }
            ?: gumAccount?.subaccounts?.firstOrNull()
        gumSub?.leverages?.forEach { setting ->
          configuredLeverageByMarket["${setting.symbol.uppercase()}-PERP"] = setting.leverage
        }
        val gumAccountVal =
          gumSub?.accountValueUsd?.toDoubleOrNull()
            ?: gumBalances?.perpsUsd?.toDoubleOrNull()
            ?: 0.0
        val gumAvailable = gumSub?.availableToTradeUsd?.toDoubleOrNull() ?: 0.0
        val gumUnrealizedPnl =
          gumSub?.positions.orEmpty().sumOf { it.unrealizedPnl.toDoubleOrNull() ?: 0.0 }
        val gumCollateral =
          gumSub?.positions.orEmpty().sumOf { it.margin.toDoubleOrNull() ?: 0.0 } +
            (gumSub?.freeBalanceUsd?.toDoubleOrNull() ?: 0.0)

        val totalCollateralUsd = jlpCollateralUsd + gumCollateral
        val unrealizedPnl = jlpUnrealizedPnl + gumUnrealizedPnl
        val totalEquity = spotTotalUsd + jlpCollateralUsd + jlpUnrealizedPnl + gumAccountVal

        val mappedPositions =
          jlpPositions.map { it.toDomain() } + gumSub?.positions.orEmpty().map { it.toDomain() }
        val mappedTpslOrders = jlpPositions.flatMap { pos ->
          pos.tpslRequests.map { it.toOpenOrder(pos) }
        }
        val mappedOpenOrders =
          jlpLimitOrders.filter { !it.executed }.map { it.toDomain() } +
            mappedTpslOrders +
            gumSub?.openOrders.orEmpty().map { it.toDomain() } +
            triggerOrders.map { it.toDomain() }

        AccountSnapshot(
          account = owner.base58,
          overview =
            AccountOverview(
              equity = totalEquity,
              unrealizedPnl = unrealizedPnl,
              marginRatio = 0.0,
              availableToTrade = usdcFree + gumAvailable,
              withdrawable = usdcFree,
              perpSpotSeparate = false,
              balances =
                Balances(
                  collateral = totalCollateralUsd,
                  spot = SpotBalances(assets = spotList, totalUsd = spotTotalUsd),
                  spotBuyingPower = usdcFree,
                ),
            ),
          positions = mappedPositions,
          openOrders = mappedOpenOrders,
          loading = false,
          stale = false,
        )
      }
    }
      .onSuccess { next -> mutableSnapshot.value = next }
      .onFailure { err ->
        mutableSnapshot.update {
          it.copy(
            loading = false,
            stale = true,
            error = err.message ?: "Solana account data unavailable",
          )
        }
      }
    Unit
  }

  override suspend fun refreshHistory() = historyMutex.withLock {
    val owner = activeOwner()
    if (owner.isNullOrBlank()) {
      mutableHistory.value = AccountHistorySnapshot(error = "Connect or import a Solana wallet.")
      return@withLock
    }
    mutableHistory.update { it.copy(account = owner, loading = true, error = null) }
    runSuspendCatching {
      coroutineScope {
        val perpsTradesDef = async {
          runSuspendCatching { client.perps.trades(owner).dataList }.getOrDefault(emptyList())
        }
        val triggerHistoryDef = async {
          runSuspendCatching { client.spot.triggerOrders(owner, "history").orders }
            .getOrDefault(emptyList())
        }
        val fills = perpsTradesDef.await().map { it.toDomain() }
        val orders = triggerHistoryDef.await().map { it.toHistoryEntry() }
        AccountHistorySnapshot(
          account = owner,
          orders = orders,
          trades = fills,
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
            error = err.message ?: "Jupiter history unavailable",
          )
        }
      }
    Unit
  }

  override suspend fun loadMoreHistory(kind: AccountHistoryKind) = Unit

  override suspend fun restoreTrading() = refresh()

  override fun startLive() {
    if (liveJob?.isActive == true) return
    liveJob = scope.launch {
      while (isActive) {
        delay(LIVE_REFRESH_MS)
        if (activeOwner() != null) {
          runSuspendCatching { refresh() }
        }
      }
    }
  }

  override fun close() {
    scope.cancel()
  }

  override suspend fun delegations(): List<TradingKey> = emptyList()

  override suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState =
    unsupported("Solana signs directly without API delegation.")

  override suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) {
    throw UnsupportedOperationException("Solana wallet signs directly.")
  }

  override suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> =
    activeOwner()?.let { listOf(TradingAccount(address = it, owner = it, primary = true)) }
      ?: emptyList()

  override suspend fun subaccounts(owner: String): List<TradingAccount> =
    listOf(TradingAccount(address = owner, owner = owner, primary = true))

  override suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) =
    preferences.setSelectedSubaccount(subaccount)

  override suspend fun createSubaccount(prompt: VaultPrompt, feePayment: FeePayment): ActionState =
    unsupported("Jupiter uses your primary Solana wallet.")

  override suspend fun openTradingAccount(prompt: VaultPrompt): String =
    activeOwner() ?: throw IllegalStateException("Create or import a Solana wallet first.")

  override suspend fun delegateApiWallet(
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): ActionState = unsupported("Solana does not use delegated trading keys.")

  override suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) = Unit

  override fun depositUsdc(
    amount: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    emit(unsupported("Send USDC or SOL directly to your Solana address."))
  }

  override fun withdrawUsdc(
    amount: String,
    destination: String?,
    prompt: VaultPrompt,
    feePayment: FeePayment,
  ): Flow<ActionState> = flow {
    emit(ActionState.AwaitingAuthorization)
    val ownerRaw = activeOwner()
    val destRaw = destination?.trim()
    if (ownerRaw.isNullOrBlank() || destRaw.isNullOrBlank()) {
      emit(unsupported("Enter a destination Solana address."))
      return@flow
    }
    val parsedAmount = amount.toDoubleOrNull()
    if (parsedAmount == null || !parsedAmount.isFinite() || parsedAmount <= 0.0) {
      emit(unsupported("Enter a valid USDC amount."))
      return@flow
    }
    val owner = SolanaAddress.parse(ownerRaw)
    val destAddr = runCatching {
      SolanaAddress.parse(destRaw)
    }
      .getOrElse {
        emit(unsupported("Enter a valid Solana destination address."))
        return@flow
      }
    val rawAmount = (parsedAmount * 10.0.pow(USDC_DECIMALS)).roundToLong()
    val outcome = runSuspendCatching {
      val blockhash = client.rpc.getLatestBlockhash().blockhash
      executor.signAndSendLocalTransaction(
        prompt = prompt,
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignSplTransfer(
              signer = signer,
              destinationOwner = destAddr,
              mint = SolanaAddress.parse(SolanaProgramIds.USDC_MINT),
              amountRaw = rawAmount,
              decimals = USDC_DECIMALS,
              recentBlockhash = blockhash,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
        expectedSigner = owner,
      )
    }
    outcome
      .onSuccess {
        refresh()
        emit(ActionState.Committed(it.signature, it.confirmationNote))
      }
      .onFailure {
        emit(ActionState.Failed(it.userFacingSolanaError(), definitelyNotSubmitted = false))
      }
  }

  override suspend fun approveBuilderFee(
    builderAddress: String,
    feeBps: UInt,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState = unsupported("Builder fees are configured per Jupiter Swap order.")

  override suspend fun revokeBuilderFee(
    builderAddress: String,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    product: MarketKind,
  ): ActionState = unsupported("Builder fees do not require on-chain revocation.")

  override suspend fun portfolioChart(
    range: PortfolioChartRange,
    metric: PortfolioMetric,
  ): List<SeriesPoint> = emptyList()

  override suspend fun activeTwaps(): List<TwapOrder> = emptyList()

  override suspend fun twapHistory(limit: Int): List<TwapOrder> = emptyList()

  private fun buildSpotBalances(
    solAmount: Double,
    solPrice: Double,
    splAccounts: List<SplTokenAccount>,
    prices: Map<String, PriceV3Entry>,
  ): List<SpotBalance> {
    val aggregated = linkedMapOf<String, SpotBalance>()
    if (solAmount > 0.0) {
      aggregated[SolanaProgramIds.SOL_MINT] =
        SpotBalance(
          assetId = SolanaProgramIds.SOL_MINT,
          symbol = "SOL",
          amount = solAmount,
          valueUsd = solAmount * solPrice,
        )
    }
    for (acct in splAccounts) {
      val amount = acct.uiAmountString.toDoubleOrNull() ?: continue
      if (amount <= 0.0) continue
      val symbol = JupiterMarketRegistry.symbolForMint(acct.mint).substringBefore("/")
      val price =
        if (acct.mint == SolanaProgramIds.USDC_MINT) 1.0 else prices[acct.mint]?.usdPrice ?: 0.0
      val existing = aggregated[acct.mint]
      aggregated[acct.mint] =
        SpotBalance(
          assetId = acct.mint,
          symbol = symbol,
          amount = (existing?.amount ?: 0.0) + amount,
          valueUsd = (existing?.valueUsd ?: 0.0) + (amount * price),
        )
    }
    return aggregated.values.toList()
  }

  private fun PerpsPositionDto.toDomain(): Position {
    val mint = resolvedMarketMint
    val spec = JupiterMarketRegistry.findByIdOrMint(mint)
    val marketId = spec?.id ?: JupiterMarketRegistry.symbolForMint(mint, perp = true)
    val isLong = !side.equals("short", ignoreCase = true)
    val entry = (entryPriceUsd.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
    val sizeUsdNum = (sizeUsd.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
    val baseDiv = 10.0.pow(spec?.baseDecimals ?: DEFAULT_SOL_DECIMALS)
    val sizeNum =
      sizeTokenAmount?.toDoubleOrNull()?.div(baseDiv)
        ?: if (entry > 0.0) sizeUsdNum / entry else 0.0
    val signedSize = if (isLong) sizeNum else -sizeNum
    val liq = liquidationPriceUsd.toDoubleOrNull()?.takeIf { it > 0.0 }?.div(MICROS_PER_USD)
    val tp =
      tpslRequests
        .firstOrNull { it.requestType.equals("tp", ignoreCase = true) }
        ?.triggerPriceUsd
        ?.toDoubleOrNull()
        ?.div(MICROS_PER_USD)
    val sl =
      tpslRequests
        .firstOrNull { it.requestType.equals("sl", ignoreCase = true) }
        ?.triggerPriceUsd
        ?.toDoubleOrNull()
        ?.div(MICROS_PER_USD)

    return Position(
      marketId = marketId,
      size = signedSize.toString(),
      leverage = (leverage.toDoubleOrNull()?.roundToLong()?.toInt() ?: 1).coerceAtLeast(1),
      entryPrice = entry,
      isolated = true,
      liquidationPrice = liq,
      takeProfitTriggerPrice = tp,
      stopLossTriggerPrice = sl,
    )
  }

  private fun PerpsLimitOrderDto.toDomain(): OpenOrder {
    val marketId = JupiterMarketRegistry.symbolForMint(marketMint, perp = true)
    val trigger = triggerPrice?.toDoubleOrNull()?.div(MICROS_PER_USD)
    val sizeUsdNum = (sizeUsdDelta.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
    val sizeBase = trigger?.takeIf { it > 0.0 }?.let { sizeUsdNum / it }
    return OpenOrder(
      marketId = marketId,
      orderId = positionRequestPubkey,
      kind = MarketKind.PERP,
      isBuy = !side.equals("short", ignoreCase = true),
      orderType = "Limit",
      price = trigger,
      originalSize = sizeBase,
      remainingSize = sizeBase,
      reduceOnly = false,
      isPositionTpSl = false,
      triggerPrice = trigger,
      timeMs = openTime?.toLongOrNull()?.let(::normalizeEpochMs) ?: 0L,
    )
  }

  private fun PerpsTpslPositionRequestDto.toOpenOrder(pos: PerpsPositionDto): OpenOrder {
    val marketId = JupiterMarketRegistry.symbolForMint(pos.resolvedMarketMint, perp = true)
    val isLong = !pos.side.equals("short", ignoreCase = true)
    val isTp = requestType.equals("tp", ignoreCase = true)
    val trigger = triggerPriceUsd?.toDoubleOrNull()?.div(MICROS_PER_USD)
    val sizeUsdNum = (sizeUsd.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
    val sizeBase = trigger?.takeIf { it > 0.0 }?.let { sizeUsdNum / it }
    val triggerAbove = (isLong && isTp) || (!isLong && !isTp)
    return OpenOrder(
      marketId = marketId,
      orderId = positionRequestPubkey,
      kind = MarketKind.PERP,
      isBuy = !isLong,
      orderType = if (isTp) "Take Profit" else "Stop Loss",
      price = trigger,
      originalSize = sizeBase,
      remainingSize = sizeBase,
      reduceOnly = true,
      isPositionTpSl = true,
      triggerCondition = if (triggerAbove) "Above" else "Below",
      triggerPrice = trigger,
      coversPosition = entirePosition,
      timeMs = openTime?.toLongOrNull()?.let(::normalizeEpochMs) ?: 0L,
    )
  }

  private fun GumPositionDto.toDomain(): Position {
    val cleanSize = size.trim().removePrefix("+")
    val signedSize =
      if (side.equals("short", ignoreCase = true)) {
        if (cleanSize.startsWith("-")) cleanSize else "-$cleanSize"
      } else {
        cleanSize.removePrefix("-")
      }
    return Position(
      marketId = "${symbol.uppercase()}-PERP",
      size = signedSize,
      leverage = (selectedLeverage ?: 1).coerceAtLeast(1),
      entryPrice = avgEntryPrice.toDoubleOrNull() ?: 0.0,
      isolated = isolated,
      liquidationPrice = liquidationPrice?.toDoubleOrNull(),
    )
  }

  private fun GumOpenOrderDto.toDomain(): OpenOrder =
    OpenOrder(
      marketId = "${symbol.uppercase()}-PERP",
      orderId = orderId,
      kind = MarketKind.PERP,
      isBuy = side.equals("buy", ignoreCase = true),
      orderType = "Limit",
      price = price.toDoubleOrNull(),
      originalSize = initialSize.toDoubleOrNull(),
      remainingSize = remainingSize.toDoubleOrNull(),
      reduceOnly = reduceOnly,
      timeMs = 0L,
    )

  private fun TriggerOrderRecord.toDomain(): OpenOrder {
    val spec =
      JupiterMarketRegistry.findSpotByMint(inputMint)
        ?: JupiterMarketRegistry.findSpotByMint(outputMint)
    val isBuy = inputMint == SolanaProgramIds.USDC_MINT
    val marketId = spec?.id ?: JupiterMarketRegistry.symbolForMint(outputMint)
    return OpenOrder(
      marketId = marketId,
      orderId = orderKey,
      kind = MarketKind.SPOT,
      isBuy = isBuy,
      orderType = "Limit",
      price = computeLimitPrice(this, isBuy, spec),
      originalSize = makingAmount.toDoubleOrNull(),
      remainingSize = remainingMakingAmount?.toDoubleOrNull(),
      reduceOnly = false,
      timeMs = 0L,
    )
  }

  private fun TriggerOrderRecord.toHistoryEntry(): OrderHistoryEntry =
    OrderHistoryEntry(
      order = toDomain(),
      status = status.replaceFirstChar { it.uppercase() },
    )

  private fun computeLimitPrice(
    record: TriggerOrderRecord,
    isBuy: Boolean,
    spec: JupiterMarketSpec?,
  ): Double? {
    val making = record.makingAmount.toDoubleOrNull() ?: return null
    val taking = record.takingAmount.toDoubleOrNull() ?: return null
    if (making <= 0.0 || taking <= 0.0 || spec == null) return null
    val baseDiv = 10.0.pow(spec.baseDecimals)
    val quoteDiv = 10.0.pow(spec.quoteDecimals)
    return if (isBuy) {
      val quoteUi = making / quoteDiv
      val baseUi = taking / baseDiv
      if (baseUi > 0.0) quoteUi / baseUi else null
    } else {
      val baseUi = making / baseDiv
      val quoteUi = taking / baseDiv
      if (baseUi > 0.0) quoteUi / baseUi else null
    }
  }

  private fun PerpsTradeDto.toDomain(): Fill {
    val marketId =
      mint.takeIf { it.isNotBlank() }?.let { JupiterMarketRegistry.symbolForMint(it, perp = true) }
        ?: positionName?.takeIf { it.isNotBlank() }
        ?: "SOL-PERP"
    val isLong = !side.equals("short", ignoreCase = true)
    val dir =
      when {
        action.equals("increase", true) && isLong -> FillDirection.OPEN_LONG
        action.equals("decrease", true) && isLong -> FillDirection.CLOSE_LONG
        action.equals("increase", true) && !isLong -> FillDirection.OPEN_SHORT
        action.equals("decrease", true) && !isLong -> FillDirection.CLOSE_SHORT
        else -> FillDirection.OTHER
      }
    val priceNum = price.toDoubleOrNull() ?: 0.0
    val sizeUsdNum = abs(size.toDoubleOrNull() ?: 0.0)
    val baseSize = if (priceNum > 0.0) sizeUsdNum / priceNum else sizeUsdNum
    val ts = updatedTime ?: createdTime
    return Fill(
      id = txHash,
      marketId = marketId,
      kind = MarketKind.PERP,
      direction = dir,
      action = action,
      size = baseSize,
      price = priceNum,
      realizedPnl = pnl?.toDoubleOrNull() ?: 0.0,
      fee = fee.toDoubleOrNull() ?: 0.0,
      timeMs = normalizeEpochMs(ts),
    )
  }

  private fun normalizeEpochMs(ts: Long): Long = if (ts < 10_000_000_000L) ts * 1_000L else ts

  private fun unsupported(message: String): ActionState.Failed =
    ActionState.Failed(message = message, definitelyNotSubmitted = true)

  private companion object {
    const val LAMPORTS_PER_SOL = 1_000_000_000.0
    const val MICROS_PER_USD = 1_000_000.0
    const val USDC_DECIMALS = 6
    const val DEFAULT_SOL_DECIMALS = 9
    const val LIVE_REFRESH_MS = 20_000L
    const val DEFAULT_PERPS_LEVERAGE = 5
  }
}
