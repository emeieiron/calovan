package xyz.mcxross.flare.venue.jupiter

import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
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
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterProgramIds
import xyz.mcxross.flare.jupiter.model.GumCancelQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumLeverageQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumOrderQuoteRequest
import xyz.mcxross.flare.jupiter.model.GumSubmitSignedRequest
import xyz.mcxross.flare.jupiter.model.PerpsCancelPositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsCreateLimitOrderRequest
import xyz.mcxross.flare.jupiter.model.PerpsCreateTpslRequest
import xyz.mcxross.flare.jupiter.model.PerpsDecreasePositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsExecuteTransactionRequest
import xyz.mcxross.flare.jupiter.model.PerpsIncreasePositionRequest
import xyz.mcxross.flare.jupiter.model.PerpsInlineTpslItem
import xyz.mcxross.flare.jupiter.model.PerpsTpslItem
import xyz.mcxross.flare.jupiter.model.PerpsTransactionResponse
import xyz.mcxross.flare.jupiter.model.SwapExecuteRequest
import xyz.mcxross.flare.jupiter.model.TriggerOrderCancelRequest
import xyz.mcxross.flare.jupiter.model.TriggerOrderCreateRequest
import xyz.mcxross.flare.jupiter.model.TriggerOrderParams
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaProgramIds
import xyz.mcxross.flare.solana.SolanaTransactionCodec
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
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.TimeInForce
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.flare.venue.model.actionKind

/**
 * [TradingRepository] for Jupiter JLP Perps, GUM Orderbook Perps, Spot Swaps/Limits, and Solana
 * SPL/SOL transfers.
 */
internal class JupiterTradingRepository(
  private val client: JupiterClient,
  private val executor: JupiterSolanaExecutor,
  private val accounts: JupiterAccountRepository,
  private val journal: TransactionJournalDao,
  private val preferences: AppPreferences,
  private val capabilities: VenueCapabilities = JupiterVenue.Capabilities,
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

  override suspend fun <T> confirmedAction(prompt: VaultPrompt, block: suspend () -> T): T = block()

  override suspend fun prepareOrderFees(actions: List<TradeAction>): OrderFeeReview? = null

  override suspend fun <T> confirmedOrderFees(
    review: OrderFeeReview,
    allowSelfPay: Boolean,
    prompt: VaultPrompt,
    block: suspend () -> T,
  ): T = block()

  override fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> = flow {
    capabilities.unavailableReason(action.actionKind)?.let {
      emit(unavailable(it))
      return@flow
    }
    emit(ActionState.AwaitingAuthorization)
    val outcome =
      try {
        when (action) {
          is TradeAction.PlaceOrder -> placeOrder(action, prompt)
          is TradeAction.CancelOrder ->
            cancelSingle(action.account, action.marketId, action.orderId, forceTpsl = false, prompt)
          is TradeAction.CancelPositionTpSl ->
            cancelSingle(action.account, action.marketId, action.orderId, forceTpsl = true, prompt)
          is TradeAction.CancelOrders -> cancelMany(action.account, action.orders, prompt)
          is TradeAction.SetPositionTpSl -> setPositionTpSl(action, prompt)
          is TradeAction.ConfigureMarket -> configureMarket(action, prompt)
          is TradeAction.Withdraw ->
            unavailable("Enter a Solana recipient with Send USDC to transfer funds off-wallet.")
          is TradeAction.Transfer ->
            sendUsdc(action.account, action.destination, action.amount, prompt)
          is TradeAction.Deposit -> unavailable("Send SOL or USDC directly to your Solana address.")
          is TradeAction.MovePerpSpot,
          is TradeAction.VaultDeposit,
          is TradeAction.VaultWithdraw,
          is TradeAction.CancelTwapOrder,
          is TradeAction.EnableTrading,
          is TradeAction.RevokeTrading,
          is TradeAction.ApproveBuilderFee,
          is TradeAction.RevokeBuilderFee,
          TradeAction.CreateTradingAccount -> unavailable("This action is not used on Jupiter.")
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Throwable) {
        ActionState.Failed(error.userFacingSolanaError(), definitelyNotSubmitted = false)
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
    val refs = orders.map { OpenOrderRef(it.marketId, it.orderId) }
    val ids = orders.mapTo(linkedSetOf()) { it.orderId }
    execute(TradeAction.CancelOrders(account, refs), prompt, feePayment).collect { state ->
      when (state) {
        is ActionState.Pending,
        is ActionState.Committed -> emit(CancelOrdersUpdate.Sent(ids))
        is ActionState.Failed -> emit(CancelOrdersUpdate.Failed(ids, state))
        else -> Unit
      }
    }
  }

  override suspend fun reconcilePending(): ReconciliationResult {
    val rows = journal.pending()
    if (rows.isEmpty()) return ReconciliationResult(0, 0)
    val statuses =
      runSuspendCatching {
        client.rpc.getSignatureStatuses(rows.map { it.hash }, searchTransactionHistory = true)
      }
        .getOrNull() ?: return ReconciliationResult(0, rows.size)
    var settled = 0
    rows.forEachIndexed { idx, row ->
      val status = statuses.getOrNull(idx)
      if (status != null && (status.err != null || status.isFinalizedOrConfirmed)) {
        journal.remove(row.hash)
        settled++
      }
    }
    return ReconciliationResult(settled, rows.size - settled)
  }

  override suspend fun transactionStatus(reference: String): ActionState {
    val status = runSuspendCatching {
      client.rpc.getSignatureStatuses(listOf(reference), searchTransactionHistory = true)
    }
      .getOrNull()
      ?.firstOrNull()
    return when {
      status == null -> ActionState.Pending(reference)
      status.err != null -> ActionState.Failed("Solana transaction failed on-chain.")
      status.isFinalizedOrConfirmed -> ActionState.Committed(reference)
      else -> ActionState.Pending(reference)
    }
  }

  override suspend fun tradingKeyFeeBalance(): ULong = ownerFeeBalance()

  override suspend fun ownerFeeBalance(): ULong {
    val owner = accounts.snapshot.value.account?.takeIf { it.isNotBlank() } ?: return 0uL
    val addr = SolanaAddress.parse(owner)
    return runSuspendCatching { client.rpc.getBalance(addr).coerceAtLeast(0L).toULong() }
      .getOrDefault(0uL)
  }

  override suspend fun baseAssetBalance(accountAddress: String, symbol: String): Double {
    val target = symbol.substringBefore('/').trim()
    val spot = accounts.snapshot.value.overview?.balances?.spot?.assets.orEmpty()
    return spot.firstOrNull { it.symbol.equals(target, ignoreCase = true) }?.amount ?: 0.0
  }

  override suspend fun assetBalanceDecimal(
    accountAddress: String,
    symbol: String,
  ): ExactAssetBalance {
    val amount = baseAssetBalance(accountAddress, symbol)
    return ExactAssetBalance(total = amount.toString(), available = amount.toString())
  }

  override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> = flow {
    emit(unavailable("Transfer SOL directly to your Solana wallet to pay network fees."))
  }

  private suspend fun placeOrder(action: TradeAction.PlaceOrder, prompt: VaultPrompt): ActionState {
    val owner = SolanaAddress.parse(action.account)
    val spec =
      JupiterMarketRegistry.findByIdOrMint(action.market.id)
        ?: throw IllegalArgumentException("Unsupported Jupiter market ${action.market.id}")
    val order = action.order
    val sizeDouble =
      order.size.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        ?: return unavailable("Enter a valid order size")

    return when (spec.backend) {
      JupiterExecutionBackend.GUM_PERPS -> placeGumPerpsOrder(owner, spec, order, prompt)
      JupiterExecutionBackend.JLP_PERPS -> {
        val refPrice =
          order.price?.toDoubleOrNull()?.takeIf { it > 0.0 }
            ?: accounts.snapshot.value.positions
              .firstOrNull { it.marketId == spec.id }
              ?.entryPrice
              ?.takeIf { it > 0.0 }
            ?: client.perps.marketStats(spec.baseMint).price.toDoubleOrNull()
            ?: 0.0
        placeJlpPerpsOrder(owner, spec, order, sizeDouble, refPrice, prompt)
      }
      JupiterExecutionBackend.JUPITER_SPOT -> placeSpotOrder(owner, spec, order, sizeDouble, prompt)
    }
  }

  private suspend fun placeJlpPerpsOrder(
    owner: SolanaAddress,
    spec: JupiterMarketSpec,
    order: OrderRequest,
    sizeBase: Double,
    refPrice: Double,
    prompt: VaultPrompt,
  ): ActionState {
    require(refPrice > 0.0) { "Market price unavailable for ${spec.displayName}" }
    val sizeUsd = sizeBase * refPrice
    val sizeUsdMicro = toMicroUsdString(sizeUsd)
    val slippageStr = order.slippageBps.coerceAtLeast(1).toString()

    if (order.reduceOnly) {
      val sideStr = if (order.side == OrderSide.BUY) "short" else "long"
      val position =
        client.perps.positions(owner.base58).dataList.firstOrNull {
          it.resolvedMarketMint == spec.baseMint && it.side.equals(sideStr, ignoreCase = true)
        } ?: return unavailable("No matching open ${spec.displayName} position to reduce")
      val posSizeUsd = (position.sizeUsd.toDoubleOrNull() ?: 0.0) / MICROS_PER_USD
      val entirePosition = posSizeUsd > 0.0 && sizeUsd >= posSizeUsd * 0.995
      if (order.type == OrderType.LIMIT) {
        val limitPrice =
          order.price?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            ?: return unavailable("Enter a valid limit price")
        val currentPrice =
          (position.markPriceUsd.toDoubleOrNull()?.takeIf { it > 0.0 }
              ?: position.entryPriceUsd.toDoubleOrNull())
            ?.div(MICROS_PER_USD) ?: refPrice
        val isLong = !position.side.equals("short", ignoreCase = true)
        val requestType =
          if ((isLong && limitPrice >= currentPrice) || (!isLong && limitPrice <= currentPrice)) {
            "tp"
          } else {
            "sl"
          }
        val resp =
          client.perps.createTpsl(
            PerpsCreateTpslRequest(
              walletAddress = owner.base58,
              positionPubkey = position.positionPubkey,
              tpsl =
                listOf(
                  PerpsTpslItem(
                    receiveToken = "USDC",
                    triggerPrice = toMicroUsdString(limitPrice),
                    requestType = requestType,
                    entirePosition = entirePosition,
                    sizeUsdDelta = if (entirePosition) null else sizeUsdMicro,
                  ),
                ),
              transactionType = "mixed",
            ),
          )
        return executeJlpPerpsTx(resp, "create-tpsl", owner, prompt, "PERPS_TPSL")
      }
      val resp =
        client.perps.decreasePosition(
          PerpsDecreasePositionRequest(
            positionPubkey = position.positionPubkey,
            receiveToken = "USDC",
            entirePosition = entirePosition,
            sizeUsdDelta = if (entirePosition) null else sizeUsdMicro,
            maxSlippageBps = slippageStr,
          ),
        )
      return executeJlpPerpsTx(resp, "decrease-position", owner, prompt, "PERPS_ORDER")
    }

    val leverage = accounts.marketLeverage(spec.id).coerceIn(1, spec.maxLeverage)
    val collateralUsd = sizeUsd / leverage.toDouble()
    val collateralNative =
      (collateralUsd * 10.0.pow(spec.quoteDecimals)).roundToLong().coerceAtLeast(1L).toString()
    val sideStr = if (order.side == OrderSide.BUY) "long" else "short"

    if (order.type == OrderType.LIMIT) {
      val triggerPrice =
        order.price?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
          ?: return unavailable("Enter a valid trigger or limit price")
      val resp =
        client.perps.createLimitOrder(
          PerpsCreateLimitOrderRequest(
            asset = spec.symbol,
            inputToken = "USDC",
            inputTokenAmount = collateralNative,
            side = sideStr,
            triggerPrice = toMicroUsdString(triggerPrice),
            sizeUsdDelta = sizeUsdMicro,
            walletAddress = owner.base58,
            includeSerializedTx = true,
          ),
        )
      return executeJlpPerpsTx(resp, "create-limit-order", owner, prompt, "PERPS_LIMIT_ORDER")
    }

    val inlineTpsl =
      if (leverage <= MAX_TPSL_LEVERAGE) {
        buildList {
          order.takeProfitTrigger
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { tp -> add(PerpsInlineTpslItem("USDC", toMicroUsdString(tp), "tp")) }
          order.stopLossTrigger
            ?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { sl -> add(PerpsInlineTpslItem("USDC", toMicroUsdString(sl), "sl")) }
        }
          .takeIf { it.isNotEmpty() }
      } else {
        null
      }

    val resp =
      client.perps.increasePosition(
        PerpsIncreasePositionRequest(
          asset = spec.symbol,
          inputToken = "USDC",
          inputTokenAmount = collateralNative,
          side = sideStr,
          sizeUsdDelta = sizeUsdMicro,
          maxSlippageBps = slippageStr,
          walletAddress = owner.base58,
          tpsl = inlineTpsl,
        ),
      )
    return executeJlpPerpsTx(resp, "increase-position", owner, prompt, "PERPS_ORDER")
  }

  private suspend fun placeGumPerpsOrder(
    owner: SolanaAddress,
    spec: JupiterMarketSpec,
    order: OrderRequest,
    prompt: VaultPrompt,
  ): ActionState {
    val isMarket = order.type == OrderType.MARKET
    val gumOrderType =
      when {
        isMarket -> "market"
        order.timeInForce == TimeInForce.POST_ONLY -> "postOnly"
        else -> "limit"
      }
    val timeInForce =
      if (isMarket) {
        null
      } else if (order.timeInForce == TimeInForce.IMMEDIATE_OR_CANCEL) {
        "IOC"
      } else {
        "GTC"
      }
    val quote =
      client.gum.quoteOrder(
        GumOrderQuoteRequest(
          address = owner.base58,
          symbol = spec.symbol,
          side = if (order.side == OrderSide.BUY) "buy" else "sell",
          size = order.size.trim(),
          sizeCurrency = "base",
          orderType = gumOrderType,
          price = order.price?.trim()?.takeIf { !isMarket && it.isNotEmpty() },
          reduceOnly = order.reduceOnly.takeIf { it },
          slippageBps = if (isMarket) order.slippageBps.coerceIn(0, 400) else null,
          timeInForce = timeInForce,
        ),
      )
    val signature =
      executor.signGumMessage(
        messageBase64 = quote.message,
        expectedSigner = owner,
        signerAddress = quote.signer.address,
        signWith = quote.signer.signWith,
        prompt = prompt,
      )
    val submission =
      client.gum.submitOrder(
        GumSubmitSignedRequest(transaction = quote.transaction, signature = signature),
      )
    val ref =
      submission.transactionId?.takeIf { it.isNotBlank() }
        ?: submission.clientOrderId?.takeIf { it.isNotBlank() }
        ?: ""
    if (ref.isNotBlank() && submission.final) {
      recordJournal(ref, "GUM_PERPS_ORDER", submission.status.ifBlank { "accepted" })
    }
    accounts.refresh()
    return ActionState.Committed(
      reference = ref,
      detail =
        "${spec.symbol} ${order.side.name.lowercase()} order ${submission.status.ifBlank { "accepted" }}.",
    )
  }

  private suspend fun executeJlpPerpsTx(
    resp: PerpsTransactionResponse,
    actionName: String,
    owner: SolanaAddress,
    prompt: VaultPrompt,
    journalOperation: String,
  ): ActionState {
    val txBase64 =
      resp.serializedTxBase64?.takeIf { it.isNotBlank() }
        ?: return unavailable("Jupiter did not return a serialized transaction")
    val needsKeeper =
      resp.requireKeeperSignature == true ||
        resp.transactionType.equals("instant", ignoreCase = true)
    val executed =
      executor.inspectSimulateSignAndSend(
        txBase64 = txBase64,
        expectedSigner = owner,
        allowedProgramIds = JupiterProgramIds.JUPITER_PERPS_PROGRAMS,
        prompt = prompt,
        allowAlternativeFeePayer = needsKeeper,
        customSubmit =
          if (needsKeeper) {
            { signed ->
              client.perps
                .executeTransaction(
                  PerpsExecuteTransactionRequest(action = actionName, serializedTxBase64 = signed),
                )
                .txid
            }
          } else {
            null
          },
      )
    recordJournal(executed.signature, journalOperation, "confirmed")
    accounts.refresh()
    return ActionState.Committed(executed.signature, executed.confirmationNote)
  }

  private suspend fun placeSpotOrder(
    owner: SolanaAddress,
    spec: JupiterMarketSpec,
    order: OrderRequest,
    sizeBase: Double,
    prompt: VaultPrompt,
  ): ActionState {
    val isBuy = order.side == OrderSide.BUY
    if (order.type == OrderType.LIMIT) {
      val limitPrice =
        order.price?.toDoubleOrNull()?.takeIf { it > 0.0 }
          ?: return unavailable("Enter a valid limit price")
      val inputMint = if (isBuy) spec.quoteMint else spec.baseMint
      val outputMint = if (isBuy) spec.baseMint else spec.quoteMint
      val makingAmount =
        if (isBuy) {
          ((sizeBase * limitPrice) * 10.0.pow(spec.quoteDecimals)).roundToLong()
        } else {
          (sizeBase * 10.0.pow(spec.baseDecimals)).roundToLong()
        }
      val takingAmount =
        if (isBuy) {
          (sizeBase * 10.0.pow(spec.baseDecimals)).roundToLong()
        } else {
          ((sizeBase * limitPrice) * 10.0.pow(spec.quoteDecimals)).roundToLong()
        }
      val created =
        client.spot.createTriggerOrder(
          TriggerOrderCreateRequest(
            inputMint = inputMint,
            outputMint = outputMint,
            maker = owner.base58,
            params =
              TriggerOrderParams(
                makingAmount = makingAmount.coerceAtLeast(1L).toString(),
                takingAmount = takingAmount.coerceAtLeast(1L).toString(),
                slippageBps = order.slippageBps.toString(),
              ),
          ),
        )
      val executed =
        executor.inspectSimulateSignAndSend(
          txBase64 = created.transaction,
          expectedSigner = owner,
          allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
          prompt = prompt,
        )
      recordJournal(executed.signature, "SPOT_LIMIT_ORDER", "confirmed")
      accounts.refresh()
      return ActionState.Committed(executed.signature, executed.confirmationNote)
    }

    val priceUsd =
      order.price?.toDoubleOrNull()?.takeIf { it > 0.0 }
        ?: client.spot.prices(listOf(spec.baseMint))[spec.baseMint]?.usdPrice
        ?: 0.0
    val inputMint = if (isBuy) spec.quoteMint else spec.baseMint
    val outputMint = if (isBuy) spec.baseMint else spec.quoteMint
    val amountNative =
      if (isBuy) {
        require(priceUsd > 0.0) { "Spot quote unavailable for ${spec.displayName}" }
        ((sizeBase * priceUsd) * 10.0.pow(spec.quoteDecimals)).roundToLong().coerceAtLeast(1L)
      } else {
        (sizeBase * 10.0.pow(spec.baseDecimals)).roundToLong().coerceAtLeast(1L)
      }

    val swapOrder =
      client.spot.swapOrder(
        inputMint = inputMint,
        outputMint = outputMint,
        amount = amountNative.toString(),
        taker = owner.base58,
        slippageBps = order.slippageBps,
        referralAccount = client.config.referralAccount,
        referralFeeBps = client.config.referralFeeBps,
      )
    val unsigned =
      swapOrder.transaction?.takeIf { it.isNotBlank() }
        ?: return unavailable(swapOrder.errorMessage ?: "Unable to build swap transaction")

    val executed =
      executor.inspectSimulateSignAndSend(
        txBase64 = unsigned,
        expectedSigner = owner,
        allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
        prompt = prompt,
        allowAlternativeFeePayer = swapOrder.gasless,
        customSubmit = { signed ->
          val res =
            client.spot.executeSwap(
              SwapExecuteRequest(signedTransaction = signed, requestId = swapOrder.requestId),
            )
          if (!res.status.equals("Success", ignoreCase = true) && res.signature.isNullOrBlank()) {
            throw IllegalStateException(res.error ?: "Jupiter swap execution failed")
          }
          res.signature ?: swapOrder.requestId
        },
      )
    recordJournal(executed.signature, "SPOT_SWAP", "confirmed")
    accounts.refresh()
    return ActionState.Committed(executed.signature, executed.confirmationNote)
  }

  private suspend fun setPositionTpSl(
    action: TradeAction.SetPositionTpSl,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(action.account)
    val spec =
      JupiterMarketRegistry.findByIdOrMint(action.market.id)
        ?: return unavailable("Unknown Jupiter market ${action.market.id}")
    if (spec.backend == JupiterExecutionBackend.GUM_PERPS) {
      return unavailable(
        "TP/SL orders are supported on SOL, BTC, and ETH JLP markets. Use a reduce-only limit order on orderbook markets.",
      )
    }
    val position =
      client.perps.positions(owner.base58).dataList.firstOrNull {
        it.resolvedMarketMint == spec.baseMint
      } ?: return unavailable("Open a ${spec.displayName} position first")

    val items = buildList {
      action.takeProfitTrigger
        ?.trim()
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 }
        ?.let { tp ->
          add(
            PerpsTpslItem(
              receiveToken = "USDC",
              triggerPrice = toMicroUsdString(tp),
              requestType = "tp",
              entirePosition = true,
            ),
          )
        }
      action.stopLossTrigger
        ?.trim()
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 }
        ?.let { sl ->
          add(
            PerpsTpslItem(
              receiveToken = "USDC",
              triggerPrice = toMicroUsdString(sl),
              requestType = "sl",
              entirePosition = true,
            ),
          )
        }
    }
    if (items.isEmpty()) return unavailable("Enter a take-profit or stop-loss trigger price")

    val resp =
      client.perps.createTpsl(
        PerpsCreateTpslRequest(
          walletAddress = owner.base58,
          positionPubkey = position.positionPubkey,
          tpsl = items,
          transactionType = "mixed",
        ),
      )
    return executeJlpPerpsTx(resp, "create-tpsl", owner, prompt, "PERPS_TPSL")
  }

  private suspend fun configureMarket(
    action: TradeAction.ConfigureMarket,
    prompt: VaultPrompt,
  ): ActionState {
    val spec = JupiterMarketRegistry.findByIdOrMint(action.marketId)
    val clamped = action.leverage.coerceIn(1, spec?.maxLeverage ?: 250)
    accounts.setMarketLeverage(spec?.id ?: action.marketId, clamped)
    if (spec?.backend == JupiterExecutionBackend.GUM_PERPS && action.account.isNotBlank()) {
      val owner = SolanaAddress.parse(action.account)
      runSuspendCatching {
        val quote =
          client.gum.quoteLeverage(
            GumLeverageQuoteRequest(
              address = owner.base58,
              symbol = spec.symbol,
              leverage = clamped,
              marginMode = action.marginMode.name.lowercase(),
            ),
          )
        val sig =
          executor.signGumMessage(
            messageBase64 = quote.message,
            expectedSigner = owner,
            signerAddress = quote.signer.address,
            signWith = quote.signer.signWith,
            prompt = prompt,
          )
        client.gum.submitLeverage(
          GumSubmitSignedRequest(transaction = quote.transaction, signature = sig),
        )
      }
    }
    return ActionState.Committed(
      "",
      "Leverage set to ${clamped}× for ${spec?.displayName ?: action.marketId}.",
    )
  }

  private suspend fun cancelSingle(
    account: String,
    marketId: String,
    orderId: String,
    forceTpsl: Boolean,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(account)
    val spec = JupiterMarketRegistry.findByIdOrMint(marketId)
    if (spec?.kind == MarketKind.SPOT) {
      val resp =
        client.spot.cancelTriggerOrder(
          TriggerOrderCancelRequest(maker = owner.base58, order = orderId),
        )
      val sig =
        executor
          .inspectSimulateSignAndSend(
            txBase64 = resp.transaction,
            expectedSigner = owner,
            allowedProgramIds = JupiterProgramIds.JUPITER_SPOT_PROGRAMS,
            prompt = prompt,
          )
          .signature
      accounts.refresh()
      return ActionState.Committed(sig)
    }

    if (spec?.backend == JupiterExecutionBackend.GUM_PERPS) {
      return cancelGumOrder(owner, spec, orderId, prompt)
    }

    val isTpSl =
      forceTpsl ||
        accounts.snapshot.value.openOrders.firstOrNull { it.orderId == orderId }?.isPositionTpSl ==
          true
    return if (isTpSl) {
      val resp =
        client.perps.cancelTpsl(PerpsCancelPositionRequest(positionRequestPubkey = orderId))
      executeJlpPerpsTx(resp, "cancel-tpsl", owner, prompt, "PERPS_CANCEL_TPSL")
    } else {
      val resp =
        client.perps.cancelLimitOrder(PerpsCancelPositionRequest(positionRequestPubkey = orderId))
      executeJlpPerpsTx(resp, "cancel-limit-order", owner, prompt, "PERPS_CANCEL_LIMIT")
    }
  }

  private suspend fun cancelGumOrder(
    owner: SolanaAddress,
    spec: JupiterMarketSpec,
    orderId: String,
    prompt: VaultPrompt,
  ): ActionState {
    val quote =
      client.gum.quoteCancel(
        GumCancelQuoteRequest(
          address = owner.base58,
          symbol = spec.symbol,
          orderId = orderId,
        ),
      )
    val sig =
      executor.signGumMessage(
        messageBase64 = quote.message,
        expectedSigner = owner,
        signerAddress = quote.signer.address,
        signWith = quote.signer.signWith,
        prompt = prompt,
      )
    val sub =
      client.gum.submitCancel(
        GumSubmitSignedRequest(transaction = quote.transaction, signature = sig),
      )
    accounts.refresh()
    return ActionState.Committed(
      reference = sub.transactionId ?: sub.clientOrderId ?: orderId,
      detail = "Order cancellation ${sub.status.ifBlank { "accepted" }}.",
    )
  }

  private suspend fun cancelMany(
    account: String,
    orders: List<OpenOrderRef>,
    prompt: VaultPrompt,
  ): ActionState {
    var lastSig = ""
    for (ref in orders) {
      val result = cancelSingle(account, ref.marketId, ref.orderId, forceTpsl = false, prompt)
      if (result is ActionState.Failed) return result
      if (result is ActionState.Committed) lastSig = result.reference
    }
    return ActionState.Committed(lastSig)
  }

  private suspend fun sendUsdc(
    account: String,
    destination: String?,
    amount: String,
    prompt: VaultPrompt,
  ): ActionState {
    val owner = SolanaAddress.parse(account)
    val dest =
      destination?.trim()?.let { runCatching { SolanaAddress.parse(it) }.getOrNull() }
        ?: return unavailable("Enter a valid Solana destination address")
    val parsedAmount =
      amount.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        ?: return unavailable("Enter a valid USDC amount")
    val rawAmount = (parsedAmount * 10.0.pow(USDC_DECIMALS)).roundToLong()
    val blockhash = client.rpc.getLatestBlockhash().blockhash
    val executed =
      executor.signAndSendLocalTransaction(
        prompt = prompt,
        buildSignedBase64 = { signer ->
          val tx =
            SolanaTransactionCodec.buildAndSignSplTransfer(
              signer = signer,
              destinationOwner = dest,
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
    recordJournal(executed.signature, "TRANSFER_USDC", "confirmed")
    accounts.refresh()
    return ActionState.Committed(executed.signature, executed.confirmationNote)
  }

  private suspend fun recordJournal(hash: String, operation: String, state: String) {
    val now = Clock.System.now().toEpochMilliseconds()
    journal.upsert(
      PendingTransactionEntity(
        hash = hash,
        network = Network.MAINNET.name.lowercase(),
        profileId = "jupiter",
        operation = operation,
        state = state,
        createdAtMs = now,
        updatedAtMs = now,
      ),
    )
  }

  private fun toMicroUsdString(usd: Double): String =
    (usd * MICROS_PER_USD).roundToLong().coerceAtLeast(1L).toString()

  private fun unavailable(reason: String): ActionState.Failed =
    ActionState.Failed(message = reason, definitelyNotSubmitted = true)

  private companion object {
    const val MICROS_PER_USD = 1_000_000.0
    const val USDC_DECIMALS = 6
    const val MAX_TPSL_LEVERAGE = 150
  }
}
