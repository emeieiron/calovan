package xyz.mcxross.flare.feature.orders

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.module.Module
import org.koin.dsl.module
import xyz.mcxross.flare.data.AccountHistorySnapshot
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSnapshot
import xyz.mcxross.flare.data.CancelOrdersUpdate
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.FeePayment
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.FakeMarketsRepository
import xyz.mcxross.flare.testing.FakeTradingRepository
import xyz.mcxross.flare.testing.MemoryFlareDatabase
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.MemoryWalletVault
import xyz.mcxross.flare.testing.SetupAccounts
import xyz.mcxross.flare.testing.SetupCredentials
import xyz.mcxross.flare.testing.SetupWallets
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.Fill
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderHistoryEntry

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedOrdersViewModelTest {
  private val dispatcher = UnconfinedTestDispatcher()

  @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)

  @AfterTest fun tearDown() = Dispatchers.resetMain()

  @Test
  fun mergesOpenOrdersAndHistoryAcrossVenuesAndFiltersByVenue() = runTest {
    val jupOrder =
      OpenOrder(
        marketId = "SOL-PERP",
        orderId = "jup-1",
        isBuy = true,
        price = 150.0,
        originalSize = 2.0,
        timeMs = 2_000L,
      )
    val hlOrder =
      OpenOrder(
        marketId = "BTC",
        orderId = "hl-1",
        isBuy = false,
        price = 90_000.0,
        originalSize = 0.1,
        timeMs = 5_000L,
      )
    val hlFill =
      Fill(
        id = "fill-1",
        marketId = "BTC",
        direction = FillDirection.OPEN_LONG,
        action = "Open Long",
        size = 0.1,
        price = 88_000.0,
        timeMs = 4_000L,
      )
    val jupHistory =
      OrderHistoryEntry(jupOrder.copy(orderId = "jup-old", timeMs = 1_000L), "Filled")

    val jupAccounts =
      SetupAccounts(
        initialSnapshot =
          AccountSnapshot(account = "jup_acc", openOrders = listOf(jupOrder), stale = false),
        initialHistory = AccountHistorySnapshot(orders = listOf(jupHistory)),
      )
    val hlAccounts =
      SetupAccounts(
        initialSnapshot =
          AccountSnapshot(account = "0xhl", openOrders = listOf(hlOrder), stale = false),
        initialHistory = AccountHistorySnapshot(trades = listOf(hlFill)),
      )
    val host = createHost(jupAccounts, hlAccounts)
    try {
      val vm = UnifiedOrdersViewModel(host)
      backgroundScope.launch { vm.uiState.collect() }

      val merged = vm.uiState.first { it.openOrders.size == 2 }
      // Sorted newest first: Hyperliquid (5000) before Jupiter (2000).
      assertEquals(listOf("hl-1", "jup-1"), merged.openOrders.map { it.order.orderId })
      assertEquals(1, merged.trades.size)
      assertEquals(1, merged.orderHistory.size)

      // Venue filtering narrows open orders, trades, and history cleanly.
      vm.selectVenueFilter("jupiter")
      val jupOnly = vm.uiState.first { it.selectedVenueFilter == "jupiter" }
      assertEquals(listOf("jup-1"), jupOnly.openOrders.map { it.order.orderId })
      assertTrue(jupOnly.trades.isEmpty())
      assertEquals(1, jupOnly.orderHistory.size)

      vm.selectVenueFilter(null)
      val allAgain = vm.uiState.first { it.selectedVenueFilter == null }
      assertEquals(2, allAgain.openOrders.size)
    } finally {
      host.close()
    }
  }

  @Test
  fun cancelsOrderRoutesToCorrectVenueAndSurfacesCancelFailures() = runTest {
    val jupOrder =
      OpenOrder(marketId = "SOL-PERP", orderId = "jup-1", isBuy = true, timeMs = 2_000L)
    var jupRefreshes = 0
    val jupAccounts =
      object :
        SetupAccounts(
          initialSnapshot =
            AccountSnapshot(account = "jup_acc", openOrders = listOf(jupOrder), stale = false),
        ) {
        override suspend fun refresh() {
          jupRefreshes++
        }
      }
    var nextCancelUpdate: CancelOrdersUpdate = CancelOrdersUpdate.Sent(setOf("jup-1"))
    val cancelledIds = mutableListOf<String>()
    val jupTrading =
      object : FakeTradingRepository() {
        override fun cancelOrders(
          account: String,
          orders: List<OpenOrder>,
          prompt: VaultPrompt,
          feePayment: FeePayment,
          resolveKind: (OpenOrder) -> MarketKind,
        ): Flow<CancelOrdersUpdate> {
          cancelledIds += orders.map { it.orderId }
          return flowOf(nextCancelUpdate)
        }
      }
    val host = createHost(jupAccounts, SetupAccounts(), jupTrading = jupTrading)
    try {
      val vm = UnifiedOrdersViewModel(host)
      backgroundScope.launch { vm.uiState.collect() }

      val state = vm.uiState.first { it.openOrders.size == 1 }
      val target = state.openOrders.single()

      vm.cancelOrder(target)
      assertEquals(listOf("jup-1"), cancelledIds)
      assertTrue(jupRefreshes >= 1)
      assertNull(vm.uiState.value.error)

      // Failed cancel surfaces venue error message and clears on dismissError().
      nextCancelUpdate =
        CancelOrdersUpdate.Failed(setOf("jup-1"), ActionState.Failed("Order already filled"))
      vm.cancelOrder(target)
      val errored = vm.uiState.first { it.error == "Order already filled" }
      assertTrue(errored.cancellingKeys.isEmpty())

      vm.dismissError()
      val dismissed = vm.uiState.first { it.error == null }
      assertNull(dismissed.error)
    } finally {
      host.close()
    }
  }

  @Test
  fun selectingHistorySectionRefreshesAccountHistories() = runTest {
    var historyRefreshes = 0
    val jupAccounts =
      object :
        SetupAccounts(initialSnapshot = AccountSnapshot(account = "jup_acc", stale = false)) {
        override suspend fun refreshHistory() {
          historyRefreshes++
        }
      }
    val host = createHost(jupAccounts, SetupAccounts())
    try {
      val vm = UnifiedOrdersViewModel(host)
      backgroundScope.launch { vm.uiState.collect() }
      vm.uiState.first { it.availableVenues.size == 2 }
      val baseline = historyRefreshes

      vm.selectSection(OrdersSection.TRADES)
      val switched = vm.uiState.first { it.selectedSection == OrdersSection.TRADES }
      assertEquals(OrdersSection.TRADES, switched.selectedSection)
      assertTrue(historyRefreshes > baseline)
    } finally {
      host.close()
    }
  }

  private suspend fun createHost(
    jupAccounts: SetupAccounts,
    hlAccounts: SetupAccounts,
    jupTrading: TradingRepository = FakeTradingRepository(),
    hlTrading: TradingRepository = FakeTradingRepository(),
  ): FlareAppHost {
    val jupPrefsStore = MemoryPreferences()
    val hlPrefsStore = MemoryPreferences()
    AppPreferences(jupPrefsStore)
      .registerProfile(
        AccountProfile(
          "jup1",
          ownerAddress = "jup_acc",
          ownerBackupConfirmed = true,
          onboardingComplete = true,
        ),
      )
    AppPreferences(hlPrefsStore)
      .registerProfile(
        AccountProfile(
          "hl1",
          ownerAddress = "0xhl",
          ownerBackupConfirmed = true,
          onboardingComplete = true,
        ),
      )
    val prefsMap = mapOf("jupiter" to jupPrefsStore, "hyperliquid" to hlPrefsStore)
    val venues =
      listOf(
        stubVenue(
          testVenue().copy(id = "jupiter", displayName = "Jupiter"),
          jupAccounts,
          jupTrading,
        ),
        stubVenue(
          testVenue().copy(id = "hyperliquid", displayName = "Hyperliquid"),
          hlAccounts,
          hlTrading,
        ),
      )
    return FlareAppHost(
      walletVault = MemoryWalletVault(),
      storageProvider =
        VenueStorageProvider { venue, namespace ->
          VenueStorage(
            databaseBuilder = null,
            preferences = prefsMap.getValue(venue.descriptor.id),
            namespace = namespace,
            databaseOverride = MemoryFlareDatabase(),
          )
        },
      venues = venues,
      appStatePreferences = AppStatePreferences(MemoryPreferences()),
      preferencesProvider = { venue, _ -> prefsMap.getValue(venue.descriptor.id) },
    )
  }

  private fun stubVenue(
    descriptor: VenueDescriptor,
    accounts: SetupAccounts,
    trading: TradingRepository,
  ): Venue =
    object : Venue {
      override val descriptor: VenueDescriptor = descriptor

      override fun module(): Module = module {
        single<AccountRepository> { accounts }
        single<VaultsRepository> { accounts }
        single<RewardsRepository> { accounts }
        single<WalletRepository> { SetupWallets() }
        single<MarketsRepository> { FakeMarketsRepository() }
        single<TradingRepository> { trading }
        single<CredentialParser> { SetupCredentials }
        single<StrategyMarketFeed> { StrategyMarketFeed { error("Unused") } }
      }
    }
}
