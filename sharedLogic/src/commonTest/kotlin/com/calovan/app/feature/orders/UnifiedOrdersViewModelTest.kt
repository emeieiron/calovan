package com.calovan.app.feature.orders

import com.calovan.app.data.AccountHistorySnapshot
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.CancelOrdersUpdate
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.FeePayment
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.RewardsRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.VaultsRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.di.FlareAppHost
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.VenueStorage
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.strategies.StrategyMarketFeed
import com.calovan.app.testVenue
import com.calovan.app.testing.FakeMarketsRepository
import com.calovan.app.testing.FakeTradingRepository
import com.calovan.app.testing.MemoryFlareDatabase
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.MemoryWalletVault
import com.calovan.app.testing.SetupAccounts
import com.calovan.app.testing.SetupCredentials
import com.calovan.app.testing.SetupWallets
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.ActionState
import com.calovan.app.venue.model.Fill
import com.calovan.app.venue.model.FillDirection
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OpenOrder
import com.calovan.app.venue.model.OrderHistoryEntry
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
