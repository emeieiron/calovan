package xyz.mcxross.flare.feature.portfolio

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketDetailsRepository
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.OwnerBackup
import xyz.mcxross.flare.data.PendingTransaction
import xyz.mcxross.flare.data.PredictionAccountSnapshot
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.data.ReconciliationResult
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.PredictionPosition
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradeAction
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.flare.venue.model.TwapOrder

@OptIn(ExperimentalCoroutinesApi::class)
class PortfolioPredictionsTest {
  private val dispatcher = UnconfinedTestDispatcher()

  @BeforeTest
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @AfterTest
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun claimsWinningPredictionPositionAndRefreshesList() = runTest {
    val claimablePos =
      PredictionPosition(
        positionId = "pos-claim-1",
        marketId = "mkt-1",
        eventId = "evt-1",
        eventTitle = "ETH ETF Inflows > $1B",
        marketTitle = "Yes",
        side = PredictionOutcomeSide.YES,
        contracts = 40.0,
        avgPriceUsd = 0.55,
        markPriceUsd = 1.0,
        costBasisUsd = 22.0,
        valueUsd = 40.0,
        pnlUsd = 18.0,
        pnlPercent = 81.8,
        claimable = true,
        claimed = false,
        payoutUsd = 40.0,
        isResolved = true,
      )
    val fakePredictions =
      object : PredictionsRepository {
        override val catalog = MutableStateFlow(PredictionCatalogSnapshot())
        override val account =
          MutableStateFlow(
            PredictionAccountSnapshot(positions = listOf(claimablePos), stale = false),
          )
        var claimedId: String? = null

        override suspend fun refreshEvents(category: PredictionCategory, query: String) = Unit

        override suspend fun loadEventDetail(eventId: String): PredictionEvent = error("Unused")

        override suspend fun loadOrderbook(marketId: String): PredictionOrderbook = error("Unused")

        override suspend fun refreshPositions() = Unit

        override suspend fun refreshHistory() = Unit

        override suspend fun placeOrder(
          request: PredictionOrderRequest,
          prompt: VaultPrompt,
        ): PredictionOrderReceipt = error("Unused")

        override suspend fun closePosition(
          positionId: String,
          minSellPriceUsd: Double?,
          prompt: VaultPrompt,
        ): PredictionOrderReceipt = error("Unused")

        override suspend fun claimPosition(
          positionId: String,
          prompt: VaultPrompt,
        ): PredictionOrderReceipt {
          claimedId = positionId
          account.value =
            PredictionAccountSnapshot(
              positions = listOf(claimablePos.copy(claimable = false, claimed = true)),
              stale = false,
            )
          return PredictionOrderReceipt(
            orderId = positionId,
            marketId = "mkt-1",
            side = PredictionOutcomeSide.YES,
            isBuy = false,
            estimatedContracts = 40.0,
            orderCostUsd = 40.0,
            estimatedFeeUsd = 0.0,
            status = "claimed",
          )
        }
      }

    val vm =
      PortfolioViewModel(
        accounts = StubAccounts(),
        wallets = StubWallets(),
        preferences = AppPreferences(MemoryDataStore()),
        trading = StubTrading(),
        markets = StubMarkets(),
        marketDetails = StubDetails(),
        venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
        predictionsRepository = fakePredictions,
      )
    backgroundScope.launch { vm.uiState.collect() }

    val initial = vm.uiState.first { it.predictionPositions.isNotEmpty() }
    assertTrue(initial.predictionsAvailable)
    assertEquals("pos-claim-1", initial.predictionPositions.first().positionId)

    vm.onIntent(PortfolioIntent.ClaimPrediction("pos-claim-1"))
    val afterClaim = vm.uiState.first { it.predictionPositions.firstOrNull()?.claimed == true }
    assertEquals("pos-claim-1", fakePredictions.claimedId)
    assertTrue(afterClaim.predictionPositions.first().claimed)
  }

  private class StubAccounts : AccountRepository {
    override val snapshot: StateFlow<AccountSnapshot> =
      MutableStateFlow(AccountSnapshot(account = "w1", stale = false))
    override val history: StateFlow<AccountHistorySnapshot> =
      MutableStateFlow(AccountHistorySnapshot())

    override suspend fun delegations(): List<TradingKey> = emptyList()

    override suspend fun revokeDelegation(address: String, prompt: VaultPrompt): ActionState =
      ActionState.Committed("sig")

    override suspend fun restoreTrading() = Unit

    override suspend fun importTradingKey(key: String, subaccount: String, prompt: VaultPrompt) =
      Unit

    override suspend fun discoverOwnerSubaccounts(prompt: VaultPrompt): List<TradingAccount> =
      emptyList()

    override suspend fun subaccounts(owner: String): List<TradingAccount> = emptyList()

    override suspend fun selectTradingAccount(subaccount: String, prompt: VaultPrompt) = Unit

    override suspend fun createSubaccount(
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): ActionState = ActionState.Committed("sig")

    override suspend fun openTradingAccount(prompt: VaultPrompt): String = "w1"

    override suspend fun delegateApiWallet(
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): ActionState = ActionState.Committed("sig")

    override suspend fun prepareTradingWallet(prompt: VaultPrompt, feePayment: FeePayment) = Unit

    override fun depositUsdc(
      amount: String,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> = emptyFlow()

    override fun withdrawUsdc(
      amount: String,
      destination: String?,
      prompt: VaultPrompt,
      feePayment: FeePayment,
    ): Flow<ActionState> = emptyFlow()

    override suspend fun approveBuilderFee(
      builderAddress: String,
      feeBps: UInt,
      prompt: VaultPrompt,
      feePayment: FeePayment,
      product: MarketKind,
    ): ActionState = ActionState.Committed("sig")

    override suspend fun revokeBuilderFee(
      builderAddress: String,
      prompt: VaultPrompt,
      feePayment: FeePayment,
      product: MarketKind,
    ): ActionState = ActionState.Committed("sig")

    override suspend fun refresh() = Unit

    override suspend fun refreshHistory() = Unit

    override suspend fun loadMoreHistory(kind: AccountHistoryKind) = Unit

    override suspend fun portfolioChart(
      range: PortfolioChartRange,
      metric: PortfolioMetric,
    ): List<SeriesPoint> = emptyList()

    override suspend fun activeTwaps(): List<TwapOrder> = emptyList()

    override suspend fun twapHistory(limit: Int): List<TwapOrder> = emptyList()

    override fun startLive() = Unit
  }

  private class StubWallets : WalletRepository {
    override val profile: Flow<WalletProfile> = MutableStateFlow(WalletProfile(ownerAddress = "w1"))
    override val authorizationGeneration: Long = 0L

    override fun requireAuthorization(generation: Long) = Unit

    override suspend fun createOwner(prompt: VaultPrompt): OwnerBackup =
      OwnerBackup("w1", emptyList())

    override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String = "w1"

    override suspend fun confirmOwnerBackup() = Unit

    override suspend fun createApiWallet(prompt: VaultPrompt): String = "w1"

    override suspend fun importApiWallet(
      key: String,
      prompt: VaultPrompt,
      verify: suspend (address: String) -> Unit,
    ): String = "w1"

    override suspend fun exportOwnerMnemonic(prompt: VaultPrompt): String = ""

    override suspend fun exportApiWallet(prompt: VaultPrompt): String = ""

    override suspend fun removeOwner(prompt: VaultPrompt) = Unit

    override suspend fun removeApiWallet(prompt: VaultPrompt) = Unit

    override fun lock() = Unit
  }

  private class StubTrading : TradingRepository {
    override val pendingTransactions: Flow<List<PendingTransaction>> = MutableStateFlow(emptyList())

    override suspend fun <T> confirmedAction(prompt: VaultPrompt, block: suspend () -> T): T =
      block()

    override suspend fun prepareOrderFees(actions: List<TradeAction>): OrderFeeReview? = null

    override suspend fun <T> confirmedOrderFees(
      review: OrderFeeReview,
      allowSelfPay: Boolean,
      prompt: VaultPrompt,
      block: suspend () -> T,
    ): T = block()

    override suspend fun reconcilePending(): ReconciliationResult = ReconciliationResult(0, 0)

    override suspend fun transactionStatus(hash: String): ActionState = ActionState.Committed(hash)

    override fun execute(
      action: TradeAction,
      prompt: VaultPrompt,
      feePayment: FeePayment,
      onPrepared: suspend (String) -> Unit,
    ): Flow<ActionState> = flowOf(ActionState.Committed("sig"))

    override suspend fun tradingKeyFeeBalance(): ULong = 0uL

    override suspend fun baseAssetBalance(accountAddress: String, symbol: String): Double = 0.0

    override fun topUpTradingKey(amount: ULong, prompt: VaultPrompt): Flow<ActionState> =
      emptyFlow()
  }

  private class StubMarkets : MarketsRepository {
    override val catalog: StateFlow<MarketCatalog> = MutableStateFlow(MarketCatalog())

    override suspend fun refresh() = Unit

    override suspend fun connectLive() = Unit

    override suspend fun toggleFavorite(marketAddress: String) = Unit
  }

  private class StubDetails : MarketDetailsRepository {
    override val details: StateFlow<MarketDetails> = MutableStateFlow(MarketDetails())

    override suspend fun refresh(marketAddress: String) = Unit

    override suspend fun connectLive(marketAddress: String) = Unit
  }

  private class MemoryDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
      val updated = transform(state.value)
      state.value = updated
      return updated
    }
  }
}
