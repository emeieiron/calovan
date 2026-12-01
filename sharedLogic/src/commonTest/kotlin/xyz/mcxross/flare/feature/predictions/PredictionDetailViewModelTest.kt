package xyz.mcxross.flare.feature.predictions

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import xyz.mcxross.flare.data.AccountHistoryKind
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.PredictionAccountSnapshot
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.data.PredictionsRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.WalletVaultException
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.Balances
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PortfolioChartRange
import xyz.mcxross.flare.venue.model.PortfolioMetric
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionMarketOption
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOrderbookLevel
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradingAccount
import xyz.mcxross.flare.venue.model.TradingKey
import xyz.mcxross.flare.venue.model.TwapOrder

@OptIn(ExperimentalCoroutinesApi::class)
class PredictionDetailViewModelTest {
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
  fun enforcesMinimumStakeBalanceLimitAndSubmitsOrder() = runTest {
    val repo = FakeDetailPredictionsRepository()
    val accounts = FakeAccountsRepository(withdrawableUsd = 50.0)
    val vm =
      PredictionDetailViewModel(
        eventId = "evt-1",
        initialMarketId = "mkt-1",
        predictions = repo,
        accounts = accounts,
        venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
      )

    assertNotNull(vm.uiState.value.event)
    assertNotNull(vm.uiState.value.orderbook)

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.YES, isBuy = true))
    assertTrue(vm.uiState.value.sheetOpen)

    // Below $5 minimum
    vm.onIntent(PredictionDetailIntent.ChangeStake("3.50"))
    assertTrue(vm.uiState.value.belowMinimumStake)
    assertFalse(vm.uiState.value.canSubmit)

    // Exceeds $50 available balance
    vm.onIntent(PredictionDetailIntent.PresetStake(100.0))
    assertTrue(vm.uiState.value.exceedsBalance)
    assertFalse(vm.uiState.value.canSubmit)

    // Valid $25 order -> 50 shares at $0.50
    vm.onIntent(PredictionDetailIntent.PresetStake(25.0))
    assertTrue(vm.uiState.value.canSubmit)
    assertEquals(50.0, vm.uiState.value.estimatedContracts, 1e-6)

    vm.onIntent(PredictionDetailIntent.SubmitOrder)
    assertNotNull(vm.uiState.value.receipt)
    assertEquals("ord-1", vm.uiState.value.receipt?.orderId)

    vm.onIntent(PredictionDetailIntent.DismissReceipt)
    assertFalse(vm.uiState.value.sheetOpen)
    assertNull(vm.uiState.value.receipt)
  }

  @Test
  fun emptyWalletCannotSubmitBuy() = runTest {
    val vm =
      PredictionDetailViewModel(
        eventId = "evt-1",
        initialMarketId = "mkt-1",
        predictions = FakeDetailPredictionsRepository(),
        accounts = FakeAccountsRepository(withdrawableUsd = 0.0),
        venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
      )

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.YES, isBuy = true))
    vm.onIntent(PredictionDetailIntent.PresetStake(10.0))

    assertTrue(vm.uiState.value.balanceKnown)
    assertTrue(vm.uiState.value.exceedsBalance)
    assertFalse(vm.uiState.value.canSubmit)
  }

  @Test
  fun authorizationCancellationClosesBusyWithoutErrorBanner() = runTest {
    val repo = FakeDetailPredictionsRepository(cancelAuth = true)
    val accounts = FakeAccountsRepository(withdrawableUsd = 100.0)
    val vm =
      PredictionDetailViewModel(
        eventId = "evt-1",
        predictions = repo,
        accounts = accounts,
        venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
      )

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.NO, isBuy = true))
    vm.onIntent(PredictionDetailIntent.PresetStake(10.0))
    vm.onIntent(PredictionDetailIntent.SubmitOrder)

    assertFalse(vm.uiState.value.submitting)
    assertNull(vm.uiState.value.tradeError)
  }

  private class FakeDetailPredictionsRepository(
    private val cancelAuth: Boolean = false,
  ) : PredictionsRepository {
    private val sampleEvent =
      PredictionEvent(
        eventId = "evt-1",
        title = "Will SOL exceed $250 this year?",
        category = PredictionCategory.CRYPTO,
        markets =
          listOf(
            PredictionMarketOption(
              marketId = "mkt-1",
              title = "SOL > $250",
              yesPriceUsd = 0.50,
              noPriceUsd = 0.50,
            ),
          ),
      )
    override val catalog = MutableStateFlow(PredictionCatalogSnapshot(events = listOf(sampleEvent)))
    override val account = MutableStateFlow(PredictionAccountSnapshot())

    override suspend fun refreshEvents(category: PredictionCategory, query: String) = Unit

    override suspend fun loadEventDetail(eventId: String): PredictionEvent = sampleEvent

    override suspend fun loadOrderbook(marketId: String): PredictionOrderbook =
      PredictionOrderbook(
        marketId = marketId,
        yesLevels = listOf(PredictionOrderbookLevel(0.49, 200)),
        noLevels = listOf(PredictionOrderbookLevel(0.49, 200)),
      )

    override suspend fun refreshPositions() = Unit

    override suspend fun refreshHistory() = Unit

    override suspend fun placeOrder(
      request: PredictionOrderRequest,
      prompt: VaultPrompt,
    ): PredictionOrderReceipt {
      if (cancelAuth) throw WalletVaultException.Cancelled()
      return PredictionOrderReceipt(
        orderId = "ord-1",
        marketId = request.marketId,
        side = request.side,
        isBuy = request.isBuy,
        estimatedContracts = (request.stakeUsd ?: 0.0) / (request.limitPriceUsd ?: 0.5),
        orderCostUsd = request.stakeUsd ?: 0.0,
        estimatedFeeUsd = 0.05,
        status = "confirmed",
      )
    }

    override suspend fun closePosition(
      positionId: String,
      minSellPriceUsd: Double?,
      prompt: VaultPrompt,
    ): PredictionOrderReceipt = error("Unused")

    override suspend fun claimPosition(
      positionId: String,
      prompt: VaultPrompt,
    ): PredictionOrderReceipt = error("Unused")
  }

  private class FakeAccountsRepository(withdrawableUsd: Double) : AccountRepository {
    override val snapshot: StateFlow<AccountSnapshot> =
      MutableStateFlow(
        AccountSnapshot(
          account = "wallet1",
          overview =
            AccountOverview(
              equity = withdrawableUsd,
              unrealizedPnl = 0.0,
              marginRatio = 0.0,
              availableToTrade = withdrawableUsd,
              withdrawable = withdrawableUsd,
              balances = Balances(collateral = withdrawableUsd),
            ),
          stale = false,
        ),
      )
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

    override suspend fun openTradingAccount(prompt: VaultPrompt): String = "wallet1"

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
}
