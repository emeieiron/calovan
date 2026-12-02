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
import kotlinx.coroutines.flow.first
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
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AccountProfile
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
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
  fun venueSwitchKeepsVaultUnlockedEvictsApiKeysAndBackgroundLocks() = runTest {
    val nativeVault = MemorySecretVault()
    val prefsByNamespace = mutableMapOf<VenueStorageNamespace, MemoryPreferences>()
    val venueA = fakeVenue("decibel")
    val venueB = fakeVenue("hyperliquid")
    val appState = AppStatePreferences(MemoryPreferences())
    val host =
      FlareAppHost(
        walletVault = nativeVault,
        storageProvider =
          VenueStorageProvider { _, namespace ->
            VenueStorage(
              databaseBuilder = Room.inMemoryDatabaseBuilder<FlareDatabase>(),
              preferences = prefsByNamespace.getOrPut(namespace) { MemoryPreferences() },
              namespace = namespace,
            )
          },
        namespaceForVenue = { VenueStorageNamespace.Namespaced(it.descriptor.id) },
        venues = listOf(venueA, venueB),
        appStatePreferences = appState,
        preferencesProvider = { _, namespace ->
          prefsByNamespace.getOrPut(namespace) { MemoryPreferences() }
        },
      )
    try {
      val containerA1 = host.containerFor(venueA)
      val containerA2 = host.containerFor(venueA)
      assertSame(containerA1, containerA2)

      assertFalse(host.isNetworkAdopted(containerA1, Network.MAINNET))
      host.markNetworkAdopted(containerA1, Network.MAINNET)
      assertTrue(host.isNetworkAdopted(containerA2, Network.MAINNET))

      val vaultA = containerA1.koinApplication.koin.get<VenueWalletVault>()
      val prompt = VaultPrompt("Unlock", "Confirm")
      vaultA.store(
        WalletSecretSlot.API_PRIVATE_KEY,
        "profile-a",
        "api-key-a".encodeToByteArray(),
        prompt,
      )
      vaultA.unlock(listOf(WalletSecretSlot.API_PRIVATE_KEY to "profile-a"), prompt)
      assertTrue(host.walletVault.unlocked.value)
      val readsBeforeSwitch = nativeVault.readCalls

      // Switching venue keeps the foreground vault unlocked while deactivating venue A and
      // evicting venue A's cached API key from RAM.
      val accountsA =
        containerA1.koinApplication.koin.get<AccountRepository>() as TrackingAccountRepository
      accountsA.setForeground(true)
      val containerB = host.containerFor(venueB)
      assertNotSame(containerA1, containerB)
      assertTrue(host.walletVault.unlocked.value)
      assertEquals(listOf(true, false), accountsA.foregroundCalls)

      // Reading venue A's API key again must re-hit native vault because the cache was evicted.
      vaultA.read(WalletSecretSlot.API_PRIVATE_KEY, "profile-a", prompt)
      assertTrue(nativeVault.readCalls > readsBeforeSwitch)

      // True backgrounding MUST synchronously lock the vault and deactivate the active venue.
      val accountsB =
        containerB.koinApplication.koin.get<AccountRepository>() as TrackingAccountRepository
      accountsB.setForeground(true)
      host.onBackground()
      assertFalse(host.walletVault.unlocked.value)
      assertEquals(listOf(true, false), accountsB.foregroundCalls)
      assertTrue(nativeVault.lockCalls >= 1)
    } finally {
      host.close()
    }
  }

  @Test
  fun multiVenueSummariesProfileStatusAndReusablePhraseProviderWorkAcrossNamespaces() = runTest {
    val nativeVault = MemorySecretVault()
    val prefsByNamespace = mutableMapOf<VenueStorageNamespace, MemoryPreferences>()
    val venueA = fakeVenue("decibel")
    val venueB = fakeVenue("hyperliquid")
    val venueC = fakeVenue("jupiter")
    val host =
      FlareAppHost(
        walletVault = nativeVault,
        storageProvider =
          VenueStorageProvider { _, namespace ->
            VenueStorage(
              databaseBuilder = Room.inMemoryDatabaseBuilder<FlareDatabase>(),
              preferences = prefsByNamespace.getOrPut(namespace) { MemoryPreferences() },
              namespace = namespace,
            )
          },
        namespaceForVenue = { VenueStorageNamespace.Namespaced(it.descriptor.id) },
        venues = listOf(venueA, venueB, venueC),
        appStatePreferences = AppStatePreferences(MemoryPreferences()),
        preferencesProvider = { _, namespace ->
          prefsByNamespace.getOrPut(namespace) { MemoryPreferences() }
        },
      )
    try {
      // Initially no venue has a wallet.
      val initialStatus = host.observeMultiVenueProfileStatus().first()
      assertFalse(initialStatus.anyVenueHasProfiles)
      assertFalse(initialStatus.anyVenueOpensApp)

      // Save an owner recovery phrase on venue A (Decibel) and a deferred wallet on venue B.
      val nsA = VenueStorageNamespace.Namespaced("decibel")
      val nsB = VenueStorageNamespace.Namespaced("hyperliquid")
      val prefsA = AppPreferences(prefsByNamespace.getOrPut(nsA) { MemoryPreferences() })
      val prefsB = AppPreferences(prefsByNamespace.getOrPut(nsB) { MemoryPreferences() })
      prefsA.registerProfile(
        AccountProfile(
          id = "owner_0xdecibelowner",
          ownerAddress = "0xdecibelowner",
          ownerBackupConfirmed = true,
          ownerIsRecoveryPhrase = true,
          onboardingComplete = true,
        ),
      )
      val profileAId = prefsA.values.first().activeProfileId

      prefsB.registerProfile(
        AccountProfile(
          id = "owner_0xhyperowner",
          ownerAddress = "0xhyperowner",
          ownerBackupConfirmed = true,
          ownerIsRecoveryPhrase = false,
        ),
      )
      prefsB.deferSetup()

      val prompt = VaultPrompt("Save", "Confirm")
      val phrase =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
      VenueWalletVault(host.walletVault, nsA)
        .store(
          WalletSecretSlot.OWNER_MNEMONIC,
          profileAId,
          phrase.encodeToByteArray(),
          prompt,
        )

      val status = host.observeMultiVenueProfileStatus().first()
      assertTrue(status.anyVenueHasProfiles)
      assertTrue(status.anyVenueOpensApp)

      val summaries = host.observeVenueSummaries().first()
      assertEquals(3, summaries.size)
      assertEquals(VenueSetupStatus.READY, summaries.first { it.venueId == "decibel" }.setupStatus)
      assertEquals(
        VenueSetupStatus.AWAITING_FUNDS,
        summaries.first { it.venueId == "hyperliquid" }.setupStatus,
      )
      assertEquals(
        VenueSetupStatus.NOT_CONFIGURED,
        summaries.first { it.venueId == "jupiter" }.setupStatus,
      )

      // Venue C (Jupiter) can reuse venue A's BIP-39 phrase, but NOT venue B's single-chain key.
      val sourcesForC = host.reusablePhraseProvider.sourcesFor("jupiter")
      assertEquals(1, sourcesForC.size)
      assertEquals("decibel", sourcesForC.first().venueId)

      val readBack = host.reusablePhraseProvider.readPhrase(sourcesForC.first(), prompt)
      assertEquals(phrase, readBack)
      assertTrue(nativeVault.lastPrompt?.requireFreshAuthorization == true)
      assertTrue(nativeVault.returnedBuffers.all { buf -> buf.all { it == 0.toByte() } })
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

  private class MemorySecretVault : WalletVault {
    val entries = mutableMapOf<WalletSecretSlot, ByteArray>()
    val returnedBuffers = mutableListOf<ByteArray>()
    var lockCalls = 0
      private set

    var readCalls = 0
      private set

    var lastPrompt: VaultPrompt? = null
      private set

    override suspend fun authenticate(prompt: VaultPrompt) {
      lastPrompt = prompt
    }

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray {
      readCalls += 1
      lastPrompt = prompt
      val copy = entries[slot]?.copyOf() ?: ByteArray(0)
      returnedBuffers += copy
      return copy
    }

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
      lastPrompt = prompt
      entries.put(slot, secret.copyOf())?.fill(0)
    }

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
      lastPrompt = prompt
      entries.remove(slot)?.fill(0)
    }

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
