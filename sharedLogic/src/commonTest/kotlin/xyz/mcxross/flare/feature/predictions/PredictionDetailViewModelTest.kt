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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.PredictionCatalogSnapshot
import xyz.mcxross.flare.security.WalletVaultException
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.FakePredictionsRepository
import xyz.mcxross.flare.testing.SetupAccounts
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.Balances
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.PredictionMarketOption
import xyz.mcxross.flare.venue.model.PredictionOrderReceipt
import xyz.mcxross.flare.venue.model.PredictionOrderbook
import xyz.mcxross.flare.venue.model.PredictionOrderbookLevel
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide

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
    val vm = createViewModel(withdrawableUsd = 50.0)

    assertNotNull(vm.uiState.value.event)
    assertNotNull(vm.uiState.value.orderbook)

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.YES, isBuy = true))
    assertTrue(vm.uiState.value.sheetOpen)

    vm.onIntent(PredictionDetailIntent.ChangeStake("3.50"))
    assertTrue(vm.uiState.value.belowMinimumStake)
    assertFalse(vm.uiState.value.canSubmit)

    vm.onIntent(PredictionDetailIntent.PresetStake(100.0))
    assertTrue(vm.uiState.value.exceedsBalance)
    assertFalse(vm.uiState.value.canSubmit)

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
    val vm = createViewModel(withdrawableUsd = 0.0)

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.YES, isBuy = true))
    vm.onIntent(PredictionDetailIntent.PresetStake(10.0))

    assertTrue(vm.uiState.value.balanceKnown)
    assertTrue(vm.uiState.value.exceedsBalance)
    assertFalse(vm.uiState.value.canSubmit)
  }

  @Test
  fun authorizationCancellationClosesBusyWithoutErrorBanner() = runTest {
    val vm = createViewModel(withdrawableUsd = 100.0, cancelAuth = true, initialMarketId = null)

    vm.onIntent(PredictionDetailIntent.OpenTradeSheet(PredictionOutcomeSide.NO, isBuy = true))
    vm.onIntent(PredictionDetailIntent.PresetStake(10.0))
    vm.onIntent(PredictionDetailIntent.SubmitOrder)

    assertFalse(vm.uiState.value.submitting)
    assertNull(vm.uiState.value.tradeError)
  }

  private fun createViewModel(
    withdrawableUsd: Double,
    cancelAuth: Boolean = false,
    initialMarketId: String? = "mkt-1",
  ): PredictionDetailViewModel {
    val sampleEvent =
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
    val repo =
      FakePredictionsRepository(
          initialCatalog = PredictionCatalogSnapshot(events = listOf(sampleEvent)),
        )
        .apply {
          onLoadOrderbook = { marketId ->
            PredictionOrderbook(
              marketId = marketId,
              yesLevels = listOf(PredictionOrderbookLevel(0.49, 200)),
              noLevels = listOf(PredictionOrderbookLevel(0.49, 200)),
            )
          }
          onPlaceOrder = { request, _ ->
            if (cancelAuth) throw WalletVaultException.Cancelled()
            PredictionOrderReceipt(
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
        }
    val accounts =
      SetupAccounts(
        initialSnapshot =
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
    return PredictionDetailViewModel(
      eventId = "evt-1",
      initialMarketId = initialMarketId,
      predictions = repo,
      accounts = accounts,
      venue = testVenue(capabilities = VenueCapabilities.All.copy(predictions = true)),
    )
  }
}
