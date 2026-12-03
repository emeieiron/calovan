package xyz.mcxross.flare.testing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.AssetMetadata
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.PredictionAccountSnapshot
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.data.ReconciliationResult
import xyz.mcxross.flare.data.SessionRepository
import xyz.mcxross.flare.data.SessionRole
import xyz.mcxross.flare.data.SessionStatus
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.TradeAction

open class FakeMarketsRepository(
  initialQuotes: List<MarketQuote> = emptyList(),
  initialLoading: Boolean = false,
  initialStale: Boolean = false,
  initialError: String? = null,
) : MarketsRepository {
  override val catalog: MutableStateFlow<MarketCatalog> =
    MutableStateFlow(
      MarketCatalog(
        loading = initialLoading,
        quotes = initialQuotes,
        stale = initialStale,
        error = initialError,
      ),
    )

  var refreshCalls = 0
  var connectLiveCalls = 0
  val toggledFavorites = mutableListOf<String>()
  var onRefresh: (suspend () -> Unit)? = null
  var onConnectLive: (suspend () -> Unit)? = null

  override suspend fun refresh() {
    refreshCalls++
    onRefresh?.invoke()
  }

  override suspend fun connectLive() {
    connectLiveCalls++
    onConnectLive?.invoke()
  }

  override suspend fun toggleFavorite(marketAddress: String) {
    toggledFavorites += marketAddress
    catalog.value =
      catalog.value.copy(
        quotes =
          catalog.value.quotes.map { quote ->
            if (quote.market.id == marketAddress) quote.copy(favorite = !quote.favorite) else quote
          },
      )
  }
}

open class FakeMarketDetailsRepository(
  initial: MarketDetails = MarketDetails(),
) : MarketDetailsRepository {
  override val details: MutableStateFlow<MarketDetails> = MutableStateFlow(initial)

  val refreshedMarkets = mutableListOf<String>()
  val connectedMarkets = mutableListOf<String>()
  var onRefresh: (suspend (String) -> Unit)? = null

  override suspend fun refresh(market: String) {
    refreshedMarkets += market
    onRefresh?.invoke(market)
  }

  override suspend fun connectLive(market: String) {
    connectedMarkets += market
  }
}

open class FakeAssetCatalogRepository(
  initial: Map<String, AssetMetadata> = emptyMap(),
) : AssetCatalogRepository {
  override val assets: MutableStateFlow<Map<String, AssetMetadata>> = MutableStateFlow(initial)

  var refreshCalls = 0
  var onRefresh: (suspend () -> Unit)? = null

  override suspend fun refresh() {
    refreshCalls++
    onRefresh?.invoke()
  }
}

open class FakeSessionRepository(
  initial: SessionStatus? = null,
  var token: String = "test-token",
  var defaultExpiresAt: Long = Long.MAX_VALUE,
) : SessionRepository {
  override val status: MutableStateFlow<SessionStatus?> = MutableStateFlow(initial)

  var invalidateCalls = 0
  var anonymousCalls = 0

  override fun <T> bind(status: SessionStatus, operation: Flow<T>): Flow<T> = operation

  override suspend fun accessToken(): String = token

  override suspend fun authenticateOwner(subaccount: String?, prompt: VaultPrompt): SessionStatus =
    SessionStatus(SessionRole.OWNER, subaccount = subaccount, expiresAt = defaultExpiresAt).also {
      status.value = it
    }

  override suspend fun authenticateApi(subaccount: String, prompt: VaultPrompt): SessionStatus =
    SessionStatus(SessionRole.API, subaccount = subaccount, expiresAt = defaultExpiresAt).also {
      status.value = it
    }

  override suspend fun ensureTrading(subaccount: String, prompt: VaultPrompt): SessionStatus =
    status.value?.takeIf { it.role != SessionRole.ANONYMOUS } ?: authenticateApi(subaccount, prompt)

  override suspend fun useAnonymous(): SessionStatus {
    anonymousCalls++
    return SessionStatus(SessionRole.ANONYMOUS, expiresAt = defaultExpiresAt).also {
      status.value = it
    }
  }

  override suspend fun invalidate() {
    invalidateCalls++
    status.value = null
  }
}

open class FakePredictionsRepository(
  initialCatalog: PredictionCatalogSnapshot = PredictionCatalogSnapshot(stale = false),
  initialAccount: PredictionAccountSnapshot = PredictionAccountSnapshot(stale = false),
) : PredictionsRepository {
  private val initialEvents = initialCatalog.events
  override val catalog: MutableStateFlow<PredictionCatalogSnapshot> =
    MutableStateFlow(initialCatalog)
  override val account: MutableStateFlow<PredictionAccountSnapshot> =
    MutableStateFlow(initialAccount)

  val refreshedEvents = mutableListOf<Pair<PredictionCategory, String>>()
  var refreshPositionsCalls = 0
  var refreshHistoryCalls = 0
  val placedOrders = mutableListOf<PredictionOrderRequest>()
  val closedPositions = mutableListOf<Pair<String, Double?>>()
  val claimedPositions = mutableListOf<String>()

  var onLoadEventDetail: (suspend (String) -> PredictionEvent)? = null
  var onLoadOrderbook: (suspend (String) -> PredictionOrderbook)? = null
  var onPlaceOrder: (suspend (PredictionOrderRequest, VaultPrompt) -> PredictionOrderReceipt)? =
    null
  var onClosePosition: (suspend (String, Double?, VaultPrompt) -> PredictionOrderReceipt)? = null
  var onClaimPosition: (suspend (String, VaultPrompt) -> PredictionOrderReceipt)? = null

  override suspend fun refreshEvents(category: PredictionCategory, query: String) {
    refreshedEvents += category to query
    val filtered = initialEvents.filter {
      (category == PredictionCategory.ALL || it.category == category) &&
        (query.isBlank() || it.title.contains(query, ignoreCase = true))
    }
    catalog.value =
      catalog.value.copy(events = filtered, category = category, query = query, stale = false)
  }

  override suspend fun loadEventDetail(eventId: String): PredictionEvent =
    onLoadEventDetail?.invoke(eventId)
      ?: catalog.value.events.firstOrNull { it.eventId == eventId }
      ?: error("No prediction event $eventId")

  override suspend fun loadOrderbook(marketId: String): PredictionOrderbook =
    onLoadOrderbook?.invoke(marketId) ?: PredictionOrderbook(marketId = marketId)

  override suspend fun refreshPositions() {
    refreshPositionsCalls++
  }

  override suspend fun refreshHistory() {
    refreshHistoryCalls++
  }

  override suspend fun placeOrder(
    request: PredictionOrderRequest,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    placedOrders += request
    return onPlaceOrder?.invoke(request, prompt)
      ?: PredictionOrderReceipt(
        orderId = "ord_${placedOrders.size}",
        marketId = request.marketId,
        side = request.side,
        isBuy = request.isBuy,
        estimatedContracts = (request.stakeUsd ?: 0.0) / (request.limitPriceUsd ?: 0.5),
        orderCostUsd = request.stakeUsd ?: 0.0,
        estimatedFeeUsd = 0.0,
        status = "confirmed",
      )
  }

  override suspend fun closePosition(
    positionId: String,
    minSellPriceUsd: Double?,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    closedPositions += positionId to minSellPriceUsd
    return onClosePosition?.invoke(positionId, minSellPriceUsd, prompt)
      ?: PredictionOrderReceipt(
        orderId = positionId,
        marketId = "",
        side = PredictionOutcomeSide.YES,
        isBuy = false,
        estimatedContracts = 0.0,
        orderCostUsd = 0.0,
        estimatedFeeUsd = 0.0,
        status = "closed",
      )
  }

  override suspend fun claimPosition(
    positionId: String,
    prompt: VaultPrompt,
  ): PredictionOrderReceipt {
    claimedPositions += positionId
    return onClaimPosition?.invoke(positionId, prompt)
      ?: PredictionOrderReceipt(
        orderId = positionId,
        marketId = "",
        side = PredictionOutcomeSide.YES,
        isBuy = false,
        estimatedContracts = 0.0,
        orderCostUsd = 0.0,
        estimatedFeeUsd = 0.0,
        status = "claimed",
      )
  }
}

open class FakeTradingRepository(
  initialPending: List<PendingTransaction> = emptyList(),
) : TradingRepository {
  val mutablePending = MutableStateFlow(initialPending)
  override val pendingTransactions: Flow<List<PendingTransaction>> = mutablePending

  val executedActions = mutableListOf<TradeAction>()
  var feeBalance: ULong = 0uL
  var reconciliationResult = ReconciliationResult(0, 0)
  var onExecute:
    ((TradeAction, VaultPrompt, FeePayment, suspend (String) -> Unit) -> Flow<ActionState>)? =
    null
  var onTransactionStatus: (suspend (String) -> ActionState)? = null
  var onTopUp: ((ULong, VaultPrompt) -> Flow<ActionState>)? = null

  override fun execute(
    action: TradeAction,
    prompt: VaultPrompt,
    feePayment: FeePayment,
    onPrepared: suspend (String) -> Unit,
  ): Flow<ActionState> {
    executedActions += action
    return onExecute?.invoke(action, prompt, feePayment, onPrepared) ?: emptyFlow()
  }

  override suspend fun transactionStatus(reference: String): ActionState =
    onTransactionStatus?.invoke(reference) ?: ActionState.Pending(reference)

  override suspend fun tradingKeyFeeBalance(): ULong = feeBalance

  override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> =
    onTopUp?.invoke(amount, prompt) ?: emptyFlow()

  override suspend fun reconcilePending(): ReconciliationResult = reconciliationResult
}
