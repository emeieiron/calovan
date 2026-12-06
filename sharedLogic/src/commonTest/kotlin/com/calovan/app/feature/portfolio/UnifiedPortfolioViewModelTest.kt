package com.calovan.app.feature.portfolio

import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.RewardsRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.VaultsRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.di.FlareAppHost
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.security.VaultPrompt
import com.calovan.app.store.AccountProfile
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.VenueStorage
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.strategies.StrategyMarketFeed
import com.calovan.app.testVenue
import com.calovan.app.testing.FakeMarketsRepository
import com.calovan.app.testing.MemoryFlareDatabase
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.MemoryWalletVault
import com.calovan.app.testing.SetupAccounts
import com.calovan.app.testing.SetupCredentials
import com.calovan.app.testing.SetupTrading
import com.calovan.app.testing.SetupWallets
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.VenueSetup
import com.calovan.app.venue.model.AccountOverview
import com.calovan.app.venue.model.Balances
import com.calovan.app.venue.model.Position
import com.calovan.app.venue.model.SpotBalance
import com.calovan.app.venue.model.SpotBalances
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.module.Module
import org.koin.dsl.module

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedPortfolioViewModelTest {
  private val dispatcher = UnconfinedTestDispatcher()

  @BeforeTest fun setUp() = Dispatchers.setMain(dispatcher)

  @AfterTest fun tearDown() = Dispatchers.resetMain()

  @Test
  fun tracksWalletStageFromNoWalletToBackupPendingToReadyAndDiscardResets() = runTest {
    val fixture = createMultiVenueHost()
    try {
      val vm = UnifiedPortfolioViewModel(fixture.host)
      backgroundScope.launch { vm.uiState.collect() }

      val initial = vm.uiState.first { it.venueCards.size == 2 }
      assertEquals(PortfolioWalletStage.NO_WALLET, initial.walletStage)
      assertFalse(initial.anyConfiguredVenue)
      assertNull(initial.totalEquityUsd)

      // Creating an unconfirmed wallet enters BACKUP_PENDING and hides unverified balances.
      val jupPrefs = AppPreferences(fixture.prefsFor("jupiter"))
      jupPrefs.registerProfile(
        AccountProfile(
          id = "owner_jup",
          ownerAddress = "So11111111111111111111111111111111111111112",
          createdInApp = true,
          ownerBackupConfirmed = false,
        ),
      )
      val pending = vm.uiState.first { it.walletStage == PortfolioWalletStage.BACKUP_PENDING }
      assertEquals("jupiter", pending.pendingBackupVenueId)
      assertEquals(
        "Finish wallet backup",
        pending.venueCards.first { it.venueId == "jupiter" }.statusSummary,
      )
      assertNull(pending.venueCards.first { it.venueId == "jupiter" }.ownerAddress)

      // Discarding pending backup cleanly returns to NO_WALLET.
      vm.discardPendingBackup()
      val reset = vm.uiState.first { it.walletStage == PortfolioWalletStage.NO_WALLET }
      assertNull(reset.pendingBackupVenueId)

      // Confirming wallet transitions to READY and flags missing sibling venue.
      jupPrefs.registerProfile(
        AccountProfile(
          id = "owner_jup2",
          ownerAddress = "So11111111111111111111111111111111111111112",
          createdInApp = true,
          ownerBackupConfirmed = true,
          ownerIsRecoveryPhrase = true,
          onboardingComplete = true,
        ),
      )
      val ready = vm.uiState.first { it.walletStage == PortfolioWalletStage.READY }
      assertTrue(ready.anyConfiguredVenue)
      assertTrue(ready.hasMissingSiblingVenues)
      assertEquals(1, ready.readyVenueCount)
    } finally {
      fixture.host.close()
    }
  }

  @Test
  fun aggregatesCrossVenueEquityPositionsSpotsAndDepositGateCues() = runTest {
    val jupAccounts =
      SetupAccounts(
        initialSnapshot =
          AccountSnapshot(
            account = "jup_owner",
            stale = false,
            overview =
              AccountOverview(
                equity = 250.0,
                unrealizedPnl = 25.0,
                marginRatio = 0.1,
                availableToTrade = 150.0,
                withdrawable = 150.0,
                balances =
                  Balances(
                    collateral = 250.0,
                    spot =
                      SpotBalances(
                        assets = listOf(SpotBalance("SOL", "SOL", 1.5, 225.0)),
                        totalUsd = 225.0,
                      ),
                  ),
              ),
            positions = listOf(Position("SOL-PERP", "2.0", 5, 100.0, isolated = false)),
          ),
      )
    val hlAccounts =
      SetupAccounts(
          initialSnapshot =
            AccountSnapshot(
              account = "0xhl",
              stale = false,
              overview =
                AccountOverview(
                  equity = 100.0,
                  unrealizedPnl = 0.0,
                  marginRatio = 0.0,
                  availableToTrade = 100.0,
                  withdrawable = 100.0,
                ),
            ),
        )
        .apply { awaitingDeposit = false }

    val fixture =
      createMultiVenueHost(
        accountsByVenue = mapOf("jupiter" to jupAccounts, "hyperliquid" to hlAccounts),
      )
    try {
      AppPreferences(fixture.prefsFor("jupiter"))
        .registerProfile(
          AccountProfile(
            id = "jup1",
            ownerAddress = "jup_owner",
            ownerBackupConfirmed = true,
            onboardingComplete = true,
          ),
        )
      AppPreferences(fixture.prefsFor("hyperliquid"))
        .registerProfile(
          AccountProfile(
            id = "hl1",
            ownerAddress = "0xhl",
            ownerBackupConfirmed = true,
            onboardingComplete = false,
            setupDeferred = true,
            selectedSubaccount = "0xhl",
          ),
        )

      val vm = UnifiedPortfolioViewModel(fixture.host)
      backgroundScope.launch { vm.uiState.collect() }

      val state = vm.uiState.first { it.positions.isNotEmpty() && it.totalEquityUsd != null }
      // Jupiter totalValue = equity (250) + spot (225) = 475; Hyperliquid equity = 100 -> 575.
      assertEquals(575.0, state.totalEquityUsd!!, 1e-6)
      assertEquals(250.0, state.totalAvailableToTradeUsd, 1e-6)
      assertEquals(1, state.positions.size)
      assertEquals("jupiter", state.positions.single().venueId)
      assertEquals(1, state.spotBalances.size)

      val hlCard = state.venueCards.first { it.venueId == "hyperliquid" }
      assertEquals(VenueSetupStatus.AWAITING_FUNDS, hlCard.setupStatus)
      assertTrue(hlCard.readyToEnableTrading)
      assertEquals("Enable trading", hlCard.actionHint)
    } finally {
      fixture.host.close()
    }
  }

  @Test
  fun retryMissingVenuesReportsFailuresAndClearsActionError() = runTest {
    val failingWallets =
      object : SetupWallets() {
        override suspend fun importOwner(phrase: String, prompt: VaultPrompt): String =
          error("Derivation rejected")
      }
    val fixture = createMultiVenueHost(walletsByVenue = mapOf("hyperliquid" to failingWallets))
    try {
      val jupPrefs = AppPreferences(fixture.prefsFor("jupiter"))
      jupPrefs.registerProfile(
        AccountProfile(
          id = "jup1",
          ownerAddress = "jup_owner",
          ownerBackupConfirmed = true,
          ownerIsRecoveryPhrase = true,
          onboardingComplete = true,
        ),
      )
      // Store a recovery phrase in Jupiter's vault slot so retryMissingSiblingWallets finds a
      // source.
      val jupContainer =
        fixture.host.peekContainer(fixture.venues.first { it.descriptor.id == "jupiter" })
      jupContainer.koinApplication.koin
        .get<com.calovan.app.security.VenueWalletVault>()
        .store(
          com.calovan.app.security.WalletSecretSlot.OWNER_MNEMONIC,
          "jup1",
          "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
            .encodeToByteArray(),
          VaultPrompt("Save", "Confirm"),
        )

      val vm = UnifiedPortfolioViewModel(fixture.host)
      backgroundScope.launch { vm.uiState.collect() }
      vm.uiState.first { it.hasMissingSiblingVenues }

      vm.retryMissingVenues()
      val failed = vm.uiState.first { it.actionError != null }
      assertTrue(failed.actionError!!.contains("Hyperliquid"))

      vm.clearActionError()
      val cleared = vm.uiState.first { it.actionError == null }
      assertNull(cleared.actionError)
    } finally {
      fixture.host.close()
    }
  }

  private data class MultiVenueFixture(
    val host: FlareAppHost,
    val venues: List<Venue>,
    val prefsByVenue: Map<String, MemoryPreferences>,
  ) {
    fun prefsFor(venueId: String): MemoryPreferences = prefsByVenue.getValue(venueId)
  }

  private fun createMultiVenueHost(
    accountsByVenue: Map<String, SetupAccounts> = emptyMap(),
    walletsByVenue: Map<String, WalletRepository> = emptyMap(),
  ): MultiVenueFixture {
    val prefsByVenue =
      mapOf(
        "jupiter" to MemoryPreferences(),
        "hyperliquid" to MemoryPreferences(),
      )
    val venues =
      listOf(
        stubVenue(
          descriptor =
            testVenue(setup = VenueSetup(openTradingAccount = false, enableTrading = false))
              .copy(id = "jupiter", displayName = "Jupiter"),
          accounts = accountsByVenue["jupiter"] ?: SetupAccounts(),
          wallets = walletsByVenue["jupiter"] ?: SetupWallets(),
        ),
        stubVenue(
          descriptor =
            testVenue(setup = VenueSetup(openTradingAccount = false, enableTrading = true))
              .copy(id = "hyperliquid", displayName = "Hyperliquid"),
          accounts = accountsByVenue["hyperliquid"] ?: SetupAccounts(),
          wallets = walletsByVenue["hyperliquid"] ?: SetupWallets(),
        ),
      )
    val host =
      FlareAppHost(
        walletVault = MemoryWalletVault(),
        storageProvider =
          VenueStorageProvider { venue, namespace ->
            VenueStorage(
              databaseBuilder = null,
              preferences = prefsByVenue.getValue(venue.descriptor.id),
              namespace = namespace,
              databaseOverride = MemoryFlareDatabase(),
            )
          },
        venues = venues,
        appStatePreferences = AppStatePreferences(MemoryPreferences()),
        preferencesProvider = { venue, _ -> prefsByVenue.getValue(venue.descriptor.id) },
      )
    return MultiVenueFixture(host, venues, prefsByVenue)
  }

  private fun stubVenue(
    descriptor: VenueDescriptor,
    accounts: SetupAccounts,
    wallets: WalletRepository,
  ): Venue =
    object : Venue {
      override val descriptor: VenueDescriptor = descriptor

      override fun module(): Module = module {
        single<AccountRepository> { accounts }
        single<VaultsRepository> { accounts }
        single<RewardsRepository> { accounts }
        single<WalletRepository> { wallets }
        single<MarketsRepository> { FakeMarketsRepository() }
        single<TradingRepository> { SetupTrading }
        single<CredentialParser> { SetupCredentials }
        single<StrategyMarketFeed> { StrategyMarketFeed { error("Unused") } }
      }
    }
}
