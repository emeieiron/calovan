package xyz.mcxross.flare.di

import androidx.room3.Room
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.koin.core.module.Module
import org.koin.dsl.module
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.RewardsRepository
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.VaultsRepository
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.strategies.StrategyMarketFeed
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.SetupAccounts
import xyz.mcxross.flare.testing.SetupCredentials
import xyz.mcxross.flare.testing.SetupTrading
import xyz.mcxross.flare.testing.SetupWallets
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueDescriptor

class FlareAppHostTest {
  @Test
  fun reusesContainersCachesAdoptionAndLocksOnBackgroundAndVenueSwitch() = runTest {
    val nativeVault = CountingVault()
    val host =
      FlareAppHost(
        walletVault = nativeVault,
        storageProvider =
          VenueStorageProvider { _, namespace ->
            VenueStorage(
              databaseBuilder = Room.inMemoryDatabaseBuilder<FlareDatabase>(),
              preferences = MemoryPreferences(),
              namespace = namespace,
            )
          },
      )
    try {
      val venueA = fakeVenue("venue-a")
      val venueB = fakeVenue("venue-b")

      val containerA1 = host.containerFor(venueA)
      val containerA2 = host.containerFor(venueA)
      assertSame(containerA1, containerA2)

      assertFalse(host.isNetworkAdopted(containerA1, Network.MAINNET))
      host.markNetworkAdopted(containerA1, Network.MAINNET)
      assertTrue(host.isNetworkAdopted(containerA2, Network.MAINNET))

      host.walletVault.unlock(emptyList(), VaultPrompt("Unlock", "Confirm"))
      assertTrue(host.walletVault.unlocked.value)

      // Switching venue locks the vault and notifies the previous venue's account repository.
      val accountsA =
        containerA1.koinApplication.koin.get<AccountRepository>() as TrackingAccountRepository
      accountsA.setForeground(true)
      val containerB = host.containerFor(venueB)
      assertNotSame(containerA1, containerB)
      assertFalse(host.walletVault.unlocked.value)
      assertEquals(listOf(true, false), accountsA.foregroundCalls)

      // Re-unlock and verify onBackground() tears down the newly active venue.
      host.walletVault.unlock(emptyList(), VaultPrompt("Unlock", "Confirm"))
      val accountsB =
        containerB.koinApplication.koin.get<AccountRepository>() as TrackingAccountRepository
      accountsB.setForeground(true)
      host.onBackground()
      assertFalse(host.walletVault.unlocked.value)
      assertEquals(listOf(true, false), accountsB.foregroundCalls)
      assertTrue(nativeVault.lockCalls >= 2)
    } finally {
      host.close()
    }
  }

  private fun fakeVenue(id: String): Venue =
    object : Venue {
      override val descriptor: VenueDescriptor = testVenue().copy(id = id, displayName = id)

      override fun module(): Module = module {
        single { TrackingAccountRepository() }
        single<AccountRepository> { get<TrackingAccountRepository>() }
        single<VaultsRepository> { get<TrackingAccountRepository>() }
        single<RewardsRepository> { get<TrackingAccountRepository>() }
        single<WalletRepository> { SetupWallets() }
        single<MarketsRepository> {
          object : MarketsRepository {
            override val catalog: StateFlow<MarketCatalog> = MutableStateFlow(MarketCatalog())

            override suspend fun refresh() = Unit

            override suspend fun connectLive() = Unit

            override suspend fun toggleFavorite(marketAddress: String) = Unit
          }
        }
        single<TradingRepository> { SetupTrading }
        single<CredentialParser> { SetupCredentials }
        single<StrategyMarketFeed> { StrategyMarketFeed { error("Unused") } }
      }
    }

  private class CountingVault : WalletVault {
    var lockCalls = 0
      private set

    override suspend fun authenticate(prompt: VaultPrompt) = Unit

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray = ByteArray(0)

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) =
      Unit

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) = Unit

    override fun lock() {
      lockCalls += 1
    }
  }

  private class TrackingAccountRepository : SetupAccounts() {
    val foregroundCalls = mutableListOf<Boolean>()

    override fun setForeground(active: Boolean) {
      foregroundCalls += active
    }
  }
}
