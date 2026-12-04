package xyz.mcxross.flare.venue.phoenix

import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.CancelOrdersUpdate
import xyz.mcxross.flare.data.ExactAssetBalance
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.ReconciliationResult
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixOrderFlags
import xyz.mcxross.flare.phoenix.PhoenixProgramIds
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.model.PhoenixDirection
import xyz.mcxross.flare.phoenix.model.PhoenixSide
import xyz.mcxross.flare.phoenix.model.PhoenixStopLossOrderKind
import xyz.mcxross.flare.phoenix.tx.PhoenixCancelId
import xyz.mcxross.flare.phoenix.tx.PhoenixInstructions
import xyz.mcxross.flare.phoenix.tx.PhoenixIocOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixLimitOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixPdas
import xyz.mcxross.flare.phoenix.tx.PhoenixPostOnlyOrderPacket
import xyz.mcxross.flare.phoenix.tx.PhoenixTriggerOrderParams
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.solana.SolanaTransactionCodec
import xyz.mcxross.flare.solana.SolanaTransactionExecutor
import xyz.mcxross.flare.solana.userFacingSolanaError
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.TransactionJournalDao
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OpenOrderRef
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.TimeInForce
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.flare.venue.model.actionKind

/**
 * Phoenix Perpetuals [TradingRepository] executing on-chain Solana orderbook transactions via
 * [SolanaTransactionExecutor]. Supports both direct owner signing and delegated `DelegateTrader`
 * device trading keys, plus optional Flight builder-fee proxying when configured.
 */
internal class PhoenixTradingRepository(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
  private val wallets: PhoenixWalletRepository,
  private val accounts: PhoenixAccountRepository,
  private val executor: SolanaTransactionExecutor,
  private val journal: TransactionJournalDao,
  private val preferences: AppPreferences,
  private val capabilities: VenueCapabilities = PhoenixVenue.Capabilities,
) : TradingRepository {
  override val pendingTransactions: Flow<List<PendingTransaction>> =
    journal.observePending().map { rows ->
      rows.map { row ->
        PendingTransaction(
          hash = row.hash,
          network = row.network,
          operation = row.operation,
          state = row.state,
          createdAtMs = row.createdAtMs,
          updatedAtMs = row.updatedAtMs,
        )
      }
    }

  override suspend fun prepareOrderFees(actions: List<TradeAction>): OrderFeeReview? {
    val saved = preferences.values.first()
    val ownerAddr = saved.ownerAddress ?: return null
    val delegatedAddr = saved.apiWalletAddress
    val useDelegated = shouldUseDelegatedSigner(ownerAddr, delegatedAddr)
    val payer = if (useDelegated) delegatedAddr!! else ownerAddr
    val balance = runSuspendCatching {
      client.rpc.getBalance(SolanaAddress.parse(payer)).toULong()
    }
      .getOrNull()
    val estPerTx = 10_000uL
    val maxPerTx = 50_000uL
    val count = actions.size.coerceAtLeast(1).toULong()
    return OrderFeeReview(
      reviewId = "phoenix-${Clock.System.now().toEpochMilliseconds()}",
      actions = actions,
      maximumPerTransaction = maxPerTx,
      maximumTotal = maxPerTx * count,
      tradingKeyBalance = balance,
      tradingKeyAddress = payer,
      sponsorshipAvailable = false,
      estimatedFee = estPerTx * count,
      feePayerAddress = payer,
      feePayerBalance = balance,
      ownerPaysFees = !useDelegated,
      requiredReserve = estPerTx * count,
      localFeeReady = balance == null || balance >= estPerTx * count,
    )
  }

  override fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> = flow {
    capabilities.unavailableReason(action.actionKind)?.let {
      emit(ActionState.Failed(it, definitelyNotSubmitted = true))
      return@flow
    }
    emit(ActionState.AwaitingAuthorization)
    val outcome =
      try {
        when (action) {
          is TradeAction.PlaceOrder -> placeOrder(action, prompt)
          is TradeAction.CancelOrder ->
            cancelOrdersBatch(
              action.account,
              listOf(OpenOrderRef(action.marketId, action.orderId)),
              prompt,
            )
          is TradeAction.CancelOrders -> cancelOrdersBatch(action.account, action.orders, prompt)
          is TradeAction.SetPositionTpSl -> setPositionTpSl(action, prompt)
          is TradeAction.CancelPositionTpSl ->
            cancelConditional(action.account, action.marketId, action.orderId, prompt)
          is TradeAction.ConfigureMarket -> {
            accounts.setMarketLeverage(action.marketId, action.leverage)
            ActionState.Committed(
              reference = "leverage-${action.leverage}x",
              detail = "Target leverage updated",
            )
          }
          is TradeAction.Deposit -> {
            var last: ActionState = ActionState.Failed("Deposit failed")
            accounts.depositUsdc(action.amount, prompt, feePayment).collect { last = it }
            last
          }
          is TradeAction.Withdraw -> {
            var last: ActionState = ActionState.Failed("Withdrawal failed")
            accounts.withdrawUsdc(action.amount, null, prompt, feePayment).collect { last = it }
            last
          }
          is TradeAction.Transfer ->
            sendSplUsdc(action.account, action.destination, action.amount, prompt)
          is TradeAction.EnableTrading -> accounts.delegateApiWallet(prompt, feePayment)
          is TradeAction.RevokeTrading -> accounts.revokeDelegation(action.tradingKey, prompt)
          is TradeAction.ApproveBuilderFee ->
            accounts.approveBuilderFee(
              action.builder,
              action.maxFeeBps.toUInt(),
              prompt,
              feePayment,
              action.kind,
            )
          is TradeAction.RevokeBuilderFee ->
            accounts.revokeBuilderFee(action.builder, prompt, feePayment, action.kind)
          is TradeAction.MovePerpSpot,
          is TradeAction.VaultDeposit,
          is TradeAction.VaultWithdraw,
          is TradeAction.CancelTwapOrder,
          TradeAction.CreateTradingAccount ->
            ActionState.Failed(
              "This action is not available on Phoenix.",
              definitelyNotSubmitted = true,
            )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Throwable) {
        ActionState.Failed(error.userFacingSolanaError())
      }
    emit(outcome)
  }

  override fun cancelOrders(
    account: String,
    orders: List<OpenOrder>,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    resolveKind: (OpenOrder) -> MarketKind,
  ): Flow<CancelOrdersUpdate> = flow {
    val (tpslOrders, limitOrders) =
      orders.partition { it.isPositionTpSl || it.orderId.startsWith("cond:") }
    if (limitOrders.isNotEmpty()) {
      val refs = limitOrders.map { OpenOrderRef(it.marketId, it.orderId) }
      val ids = limitOrders.mapTo(linkedSetOf()) { it.orderId }
      execute(TradeAction.CancelOrders(account, refs), prompt, feePayment).collect { state ->
        when (state) {
          is ActionState.Pending,
          is ActionState.Committed -> emit(CancelOrdersUpdate.Sent(ids))
          is ActionState.Failed -> emit(CancelOrdersUpdate.Failed(ids, state))
          else -> Unit
        }
      }
    }
    for (tp in tpslOrders) {
      val ids = setOf(tp.orderId)
      execute(TradeAction.CancelPositionTpSl(account, tp.marketId, tp.orderId), prompt, feePayment)
        .collect { state ->
          when (state) {
            is ActionState.Pending,
            is ActionState.Committed -> emit(CancelOrdersUpdate.Sent(ids))
            is ActionState.Failed -> emit(CancelOrdersUpdate.Failed(ids, state))
            else -> Unit
          }
        }
    }
  }

  private suspend fun placeOrder(action: TradeAction.PlaceOrder, prompt: VaultPrompt): ActionState {
    val owner = SolanaAddress.parse(action.account)
    val exchange = exchangeStore.resolvedExchange()
    val market = exchangeStore.requireMarket(action.order.marketId)
    val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
    val side = if (action.order.side == OrderSide.BUY) PhoenixSide.Bid else PhoenixSide.Ask
    val baseLots = PhoenixUnits.baseUnitsToBaseLots(action.order.size, market.baseLotsDecimals)
    require(baseLots > 0L) { "Order size is below Phoenix's minimum lot size." }
    val flags =
      if (action.order.reduceOnly) PhoenixOrderFlags.REDUCE_ONLY else PhoenixOrderFlags.NONE

    val saved = preferences.values.first()
    val useDelegated = shouldUseDelegatedSigner(owner.base58, saved.apiWalletAddress)
    val signerAddr = if (useDelegated) SolanaAddress.parse(saved.apiWalletAddress!!) else owner

    val rawOrderIx =
      when {
        action.order.type == OrderType.MARKET ||
          action.order.timeInForce == TimeInForce.IMMEDIATE_OR_CANCEL -> {
          val priceTicks =
            action.order.price
              ?.trim()
              ?.takeIf { it.isNotEmpty() }
              ?.let {
                PhoenixUnits.orderPriceUsdToTicks(it, market.units, side)
              }
          PhoenixInstructions.buildPlaceMarketOrderIx(
            exchange = exchange,
            market = market,
            signerAuthority = signerAddr,
            traderAccount = traderPda,
            packet =
              PhoenixIocOrderPacket(
                side = side,
                priceInTicks = priceTicks,
                numBaseLots = baseLots,
                orderFlags = flags,
              ),
          )
        }
        action.order.timeInForce == TimeInForce.POST_ONLY -> {
          val priceStr = requireNotNull(action.order.price) { "Limit price is required." }
          val priceTicks = PhoenixUnits.orderPriceUsdToTicks(priceStr, market.units, side)
          PhoenixInstructions.buildPlacePostOnlyOrderIx(
            exchange = exchange,
            market = market,
            signerAuthority = signerAddr,
            traderAccount = traderPda,
            packet =
              PhoenixPostOnlyOrderPacket(
                side = side,
                priceInTicks = priceTicks,
                numBaseLots = baseLots,
                orderFlags = flags,
              ),
          )
        }
        else -> {
          val priceStr = requireNotNull(action.order.price) { "Limit price is required." }
          val priceTicks = PhoenixUnits.orderPriceUsdToTicks(priceStr, market.units, side)
          PhoenixInstructions.buildPlaceLimitOrderIx(
            exchange = exchange,
            market = market,
            signerAuthority = signerAddr,
            traderAccount = traderPda,
            packet =
              PhoenixLimitOrderPacket(
                side = side,
                priceInTicks = priceTicks,
                numBaseLots = baseLots,
                orderFlags = flags,
              ),
          )
        }
      }

    val builderStr =
      action.order.builderAddress?.trim()?.takeIf { it.isNotEmpty() }
        ?: client.config.normalizedBuilderAuthority
    val orderIx =
      if (builderStr != null && SolanaAddress.isValid(builderStr)) {
        val feeOverride =
          (action.order.builderFeeBps?.toLong() ?: client.config.builderFeeBps)?.takeIf { it >= 0L }
        PhoenixInstructions.tryWrapWithFlightProxyIx(
          innerInstruction = rawOrderIx,
          exchange = exchange,
          signerAuthority = signerAddr,
          builderAuthority = SolanaAddress.parse(builderStr),
          usePositionAuthority = useDelegated,
          feeBpsOverride = feeOverride,
          builderPdaIndex = client.config.builderPdaIndex,
          builderSubaccountIndex = client.config.builderSubaccountIndex,
        )
      } else {
        rawOrderIx
      }

    val blockhash = client.rpc.getLatestBlockhash()
    val executed =
      executor.signAndSendLocalTransaction(
        withSigner = { block ->
          wallets.withTradingSigner(useDelegated, prompt) { signer, _ -> block(signer) }
        },
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignInstructions(
              signer = signer,
              instructions = listOf(orderIx),
              recentBlockhash = blockhash.blockhash,
              computeUnitLimit = 300_000,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
        expectedSigner = signerAddr,
      )
    recordJournal(executed.signature, "phoenix_order_${market.symbol}", executed.confirmed)
    runSuspendCatching { accounts.refresh() }
    return if (executed.confirmed) {
      ActionState.Committed(reference = executed.signature, detail = "Order submitted on Phoenix")
    } else {
      ActionState.Pending(reference = executed.signature)
    }
  }

  private suspend fun cancelOrdersBatch(
    account: String,
    refs: List<OpenOrderRef>,
    prompt: VaultPrompt,
  ): ActionState {
    require(refs.isNotEmpty()) { "No orders selected to cancel." }
    val owner = SolanaAddress.parse(account)
    val exchange = exchangeStore.resolvedExchange()
    val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
    val saved = preferences.values.first()
    val useDelegated = shouldUseDelegatedSigner(owner.base58, saved.apiWalletAddress)
    val signerAddr = if (useDelegated) SolanaAddress.parse(saved.apiWalletAddress!!) else owner

    val instructions =
      refs
        .groupBy { it.marketId }
        .map { (marketId, marketRefs) ->
          val market = exchangeStore.requireMarket(marketId)
          val cancelIds = marketRefs.mapNotNull { ref -> parseCancelId(ref.orderId) }
          if (cancelIds.isEmpty()) {
            PhoenixInstructions.buildCancelAllIx(exchange, market, signerAddr, traderPda)
          } else {
            PhoenixInstructions.buildCancelOrdersByIdIx(
              exchange,
              market,
              signerAddr,
              traderPda,
              cancelIds,
            )
          }
        }

    val blockhash = client.rpc.getLatestBlockhash()
    val executed =
      executor.signAndSendLocalTransaction(
        withSigner = { block ->
          wallets.withTradingSigner(useDelegated, prompt) { signer, _ -> block(signer) }
        },
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignInstructions(
              signer = signer,
              instructions = instructions,
              recentBlockhash = blockhash.blockhash,
              computeUnitLimit = 250_000,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
        expectedSigner = signerAddr,
      )
    recordJournal(executed.signature, "phoenix_cancel", executed.confirmed)
    runSuspendCatching { accounts.refresh() }
    return if (executed.confirmed) {
      ActionState.Committed(reference = executed.signature, detail = "Orders cancelled")
    } else {
      ActionState.Pending(reference = executed.signature)
    }
  }

  private suspend fun setPositionTpSl(
    action: TradeAction.SetPositionTpSl,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(action.account)
    val exchange = exchangeStore.resolvedExchange()
    val market = exchangeStore.requireMarket(action.market.id)
    val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
    val condPda = PhoenixPdas.conditionalOrders(traderPda, phoenixProgram = exchange.phoenixProgram)
    val position =
      accounts.snapshot.value.positions.firstOrNull {
        it.marketId.equals(market.symbol, ignoreCase = true)
      } ?: throw IllegalStateException("No open position found on ${market.symbol}.")
    val exitSide = if (position.isLong) PhoenixSide.Ask else PhoenixSide.Bid

    val tpTrigger =
      action.takeProfitTrigger
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { trig ->
          val trigTicks = PhoenixUnits.orderPriceUsdToTicks(trig, market.units, exitSide)
          val execTicks =
            action.takeProfitLimit
              ?.trim()
              ?.takeIf { it.isNotEmpty() }
              ?.let {
                PhoenixUnits.orderPriceUsdToTicks(it, market.units, exitSide)
              } ?: trigTicks
          PhoenixTriggerOrderParams(
            triggerDirection =
              if (position.isLong) PhoenixDirection.GreaterThan else PhoenixDirection.LessThan,
            tradeSide = exitSide,
            orderKind =
              if (action.takeProfitLimit.isNullOrBlank()) PhoenixStopLossOrderKind.IOC
              else PhoenixStopLossOrderKind.Limit,
            triggerPriceTicks = trigTicks,
            executionPriceTicks = execTicks,
          )
        }

    val slTrigger =
      action.stopLossTrigger
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { trig ->
          val trigTicks = PhoenixUnits.orderPriceUsdToTicks(trig, market.units, exitSide)
          val execTicks =
            action.stopLossLimit
              ?.trim()
              ?.takeIf { it.isNotEmpty() }
              ?.let {
                PhoenixUnits.orderPriceUsdToTicks(it, market.units, exitSide)
              } ?: trigTicks
          PhoenixTriggerOrderParams(
            triggerDirection =
              if (position.isLong) PhoenixDirection.LessThan else PhoenixDirection.GreaterThan,
            tradeSide = exitSide,
            orderKind =
              if (action.stopLossLimit.isNullOrBlank()) PhoenixStopLossOrderKind.IOC
              else PhoenixStopLossOrderKind.Limit,
            triggerPriceTicks = trigTicks,
            executionPriceTicks = execTicks,
          )
        }

    val greater =
      listOfNotNull(tpTrigger, slTrigger).firstOrNull {
        it.triggerDirection == PhoenixDirection.GreaterThan
      }
    val less =
      listOfNotNull(tpTrigger, slTrigger).firstOrNull {
        it.triggerDirection == PhoenixDirection.LessThan
      }
    require(greater != null || less != null) { "Enter a take-profit or stop-loss trigger price." }

    val condAccountExists = runSuspendCatching {
      client.rpc.getAccountInfo(condPda) != null
    }
      .getOrDefault(false)
    val instructions = buildList {
      if (!condAccountExists) {
        add(
          PhoenixInstructions.buildCreateConditionalOrdersAccountIx(
            exchange = exchange,
            payer = owner,
            traderAuthority = owner,
            traderAccount = traderPda,
            conditionalOrdersAccount = condPda,
          ),
        )
      }
      add(
        PhoenixInstructions.buildPlacePositionConditionalOrderIx(
          exchange = exchange,
          market = market,
          payer = owner,
          signerAuthority = owner,
          traderAccount = traderPda,
          conditionalOrdersAccount = condPda,
          greaterTrigger = greater,
          lessTrigger = less,
          sizePercent = 100,
        ),
      )
    }

    val blockhash = client.rpc.getLatestBlockhash()
    val executed =
      executor.signAndSendLocalTransaction(
        withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignInstructions(
              signer = signer,
              instructions = instructions,
              recentBlockhash = blockhash.blockhash,
              computeUnitLimit = 300_000,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
        expectedSigner = owner,
      )
    recordJournal(executed.signature, "phoenix_tpsl_${market.symbol}", executed.confirmed)
    runSuspendCatching { accounts.refresh() }
    return ActionState.Committed(reference = executed.signature, detail = "TP/SL updated")
  }

  private suspend fun cancelConditional(
    account: String,
    marketId: String,
    orderId: String,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(account)
    val exchange = exchangeStore.resolvedExchange()
    val market = exchangeStore.requireMarket(marketId)
    val traderPda = PhoenixPdas.traderSubaccount(owner, phoenixProgram = exchange.phoenixProgram)
    val condPda = PhoenixPdas.conditionalOrders(traderPda, phoenixProgram = exchange.phoenixProgram)
    val index =
      orderId.removePrefix("cond:").toIntOrNull()
        ?: throw IllegalArgumentException("Invalid conditional order ID: $orderId")
    val ix =
      PhoenixInstructions.buildCancelConditionalOrderIx(
        exchange = exchange,
        market = market,
        signerAuthority = owner,
        traderAccount = traderPda,
        conditionalOrdersAccount = condPda,
        conditionalOrderIndex = index,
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
              computeUnitLimit = 150_000,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = PhoenixProgramIds.ALLOWED_PROGRAMS + exchange.phoenixProgram.base58,
        expectedSigner = owner,
      )
    runSuspendCatching { accounts.refresh() }
    return ActionState.Committed(reference = executed.signature, detail = "Trigger cancelled")
  }

  private suspend fun sendSplUsdc(
    account: String,
    destination: String,
    amount: String,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(account)
    val dest = SolanaAddress.parse(destination)
    val amountRaw = PhoenixUnits.usdToQuoteLots(amount)
    require(amountRaw > 0L) { "Enter a USDC amount greater than zero." }
    val bh = client.rpc.getLatestBlockhash()
    val executed =
      executor.signAndSendLocalTransaction(
        withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignSplTransfer(
              signer = signer,
              destinationOwner = dest,
              mint = SolanaAddress.parse(PhoenixProgramIds.USDC_MINT),
              amountRaw = amountRaw,
              decimals = PhoenixUnits.QUOTE_DECIMALS,
              recentBlockhash = bh.blockhash,
            )
          SolanaTransactionCodec.encodeBase64(tx)
        },
        allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
        expectedSigner = owner,
      )
    return ActionState.Committed(reference = executed.signature, detail = "Sent $amount USDC")
  }

  override suspend fun transactionStatus(reference: String): ActionState {
    val status =
      runSuspendCatching { client.rpc.getSignatureStatuses(listOf(reference)).firstOrNull() }
        .getOrNull() ?: return ActionState.Pending(reference)
    return when {
      status.err != null ->
        ActionState.Failed("Transaction failed on Solana", reference = reference, committed = true)
      status.isFinalizedOrConfirmed -> ActionState.Committed(reference)
      else -> ActionState.Pending(reference)
    }
  }

  override suspend fun tradingKeyFeeBalance(): ULong {
    val saved = preferences.values.first()
    val addr = saved.apiWalletAddress ?: saved.ownerAddress ?: return 0uL
    return runSuspendCatching { client.rpc.getBalance(SolanaAddress.parse(addr)).toULong() }
      .getOrDefault(0uL)
  }

  override suspend fun ownerFeeBalance(): ULong {
    val owner = preferences.values.first().ownerAddress ?: return 0uL
    return runSuspendCatching { client.rpc.getBalance(SolanaAddress.parse(owner)).toULong() }
      .getOrDefault(0uL)
  }

  override suspend fun assetBalanceDecimal(
    accountAddress: String,
    symbol: String,
  ): ExactAssetBalance {
    val owner = SolanaAddress.parse(accountAddress)
    return when (symbol.uppercase()) {
      "USDC" -> {
        val accountsList = runSuspendCatching {
          client.rpc.getAllSplTokenAccounts(owner)
        }
          .getOrDefault(emptyList())
        val usdcRaw =
          accountsList
            .filter { it.mint == PhoenixProgramIds.USDC_MINT }
            .sumOf { it.amountRaw.toLongOrNull() ?: 0L }
        val text = formatQuantity(PhoenixUnits.quoteLotsToUsd(usdcRaw), PhoenixUnits.QUOTE_DECIMALS)
        ExactAssetBalance(total = text, available = text)
      }
      "SOL" -> {
        val lamports = runSuspendCatching { client.rpc.getBalance(owner) }.getOrDefault(0L)
        val text = formatQuantity(lamports.toDouble() / 1_000_000_000.0, 9)
        ExactAssetBalance(total = text, available = text)
      }
      else -> ExactAssetBalance(total = "0", available = "0")
    }
  }

  override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> = flow {
    emit(ActionState.AwaitingAuthorization)
    val outcome =
      try {
        val saved = preferences.values.first()
        val owner = SolanaAddress.parse(saved.ownerAddress ?: error("No active Solana wallet"))
        val delegate =
          SolanaAddress.parse(
            saved.apiWalletAddress ?: error("No delegated trading key configured"),
          )
        val lamports = amount.toLong()
        require(lamports > 0L) { "Top-up amount must be greater than zero." }
        val bh = client.rpc.getLatestBlockhash()
        val executed =
          executor.signAndSendLocalTransaction(
            withSigner = { block -> wallets.withOwnerSigner(prompt, block) },
            buildSignedBase64 = { signer ->
              val tx =
                SolanaTransactionCodec.buildAndSignSolTransfer(
                  signer = signer,
                  destination = delegate,
                  lamports = lamports,
                  recentBlockhash = bh.blockhash,
                )
              SolanaTransactionCodec.encodeBase64(tx)
            },
            allowedProgramIds = SolanaProgramIds.CORE_PROGRAMS,
            expectedSigner = owner,
            maxSystemTransferLamports = lamports,
          )
        ActionState.Committed(
          reference = executed.signature,
          detail = "Funded delegated trading key",
        )
      } catch (error: Throwable) {
        ActionState.Failed(error.userFacingSolanaError())
      }
    emit(outcome)
  }

  override suspend fun reconcilePending(): ReconciliationResult {
    val rows = journal.observePending().first()
    if (rows.isEmpty()) return ReconciliationResult(finalized = 0, unresolved = 0)
    var finalized = 0
    var unresolved = 0
    for (row in rows) {
      when (transactionStatus(row.hash)) {
        is ActionState.Committed -> {
          journal.updateState(row.hash, "committed", Clock.System.now().toEpochMilliseconds())
          finalized++
        }
        is ActionState.Failed -> {
          journal.updateState(row.hash, "failed", Clock.System.now().toEpochMilliseconds())
          finalized++
        }
        else -> unresolved++
      }
    }
    return ReconciliationResult(finalized = finalized, unresolved = unresolved)
  }

  private fun shouldUseDelegatedSigner(ownerAddress: String, delegatedAddress: String?): Boolean {
    if (delegatedAddress.isNullOrBlank() || delegatedAddress == ownerAddress) return false
    val onChainDelegate = accounts.cachedPositionAuthority()
    return onChainDelegate != null && onChainDelegate == delegatedAddress
  }

  private suspend fun recordJournal(signature: String, operation: String, confirmed: Boolean) {
    val now = Clock.System.now().toEpochMilliseconds()
    val profileId = preferences.values.first().activeProfileId
    runSuspendCatching {
      journal.upsert(
        PendingTransactionEntity(
          hash = signature,
          network = Network.MAINNET.name.lowercase(),
          profileId = profileId,
          operation = operation,
          state = if (confirmed) "committed" else "pending",
          createdAtMs = now,
          updatedAtMs = now,
        ),
      )
    }
  }

  private fun parseCancelId(orderId: String): PhoenixCancelId? {
    val parts = orderId.split(':')
    if (parts.size != 2) return null
    val priceTicks = parts[0].toLongOrNull() ?: return null
    val seq = parts[1].toLongOrNull() ?: return null
    return PhoenixCancelId(priceInTicks = priceTicks, orderSequenceNumber = seq)
  }
}
