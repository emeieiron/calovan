package com.calovan.app.venue.decibel

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.calovan.app.core.FlareRuntimeConfig
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.ChartRepository
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketDetailsRepository
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.SessionRepository
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.decibel.DecibelClient
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.security.UnavailableWalletVault
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.AssetCatalogDao
import com.calovan.app.store.FlareDatabase
import com.calovan.app.store.FlareDatabaseConstructor
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.store.PendingTransactionEntity
import com.calovan.app.store.TransactionJournalDao
import com.calovan.app.store.VenueStorageNamespace
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.venue.Network
import io.ktor.client.HttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.koin.core.Koin
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import xyz.mcxross.kaptos.Aptos

class DecibelVenueTest {
  private val http = HttpClient()

  @AfterTest fun closeClient() = http.close()

  @Test
  fun moduleResolvesEveryDecibelRepository() {
    val venue = DecibelVenue(DecibelRuntimeConfig(workerBaseUrl = "https://worker.example"))
    val koin = koinWith(venue)

    assertEquals("https://worker.example", koin.get<DecibelRuntimeConfig>().workerBaseUrl)
    koin.get<Aptos>()
    koin.get<DecibelClient>()
    listOf(
        WalletRepository::class,
        AptosSigningWallet::class,
        CredentialParser::class,
        SessionRepository::class,
        AptosSessionRepository::class,
        MarketsRepository::class,
        ChartRepository::class,
        MarketDetailsRepository::class,
        GasSponsorshipRepository::class,
        TradingRepository::class,
        com.calovan.app.data.SwapRepository::class,
        AccountRepository::class,
        com.calovan.app.feature.referrals.ReferralRepository::class,
      )
      .forEach { type -> assertTrue(type.isInstance(koin.get<Any>(type)), "$type") }
  }

  @Test
  fun walletAndSessionAreOneInstanceBehindBothInterfaces() {
    val koin = koinWith(DecibelVenue())

    assertSame(koin.get<WalletRepository>(), koin.get<AptosSigningWallet>())
    assertIs<DefaultWalletRepository>(koin.get<WalletRepository>())
    assertSame(koin.get<SessionRepository>(), koin.get<AptosSessionRepository>())
    assertIs<WorkerSessionRepository>(koin.get<SessionRepository>())
    assertSame(DecibelCredentialParser, koin.get<CredentialParser>())
  }

  @Test
  fun setupNeverWaitsForAFirstDepositOnDecibel() = runTest {
    // Decibel opens and delegates an unfunded account with sponsored fees, so setup never stops at
    // funding and never offers to leave setup for later.
    assertFalse(koinWith(DecibelVenue()).get<AccountRepository>().awaitsFirstDeposit())
  }

  @Test
  fun descriptorReflectsWhatTheAppDoesOnDecibel() {
    val descriptor = DecibelVenue().descriptor

    assertEquals("decibel", descriptor.id)
    assertEquals(Network.MAINNET, descriptor.network)
    assertTrue(descriptor.feePolicy.showsNetworkFees)
    with(descriptor.capabilities) {
      assertTrue(spot && twap && subaccounts && inAppDeposit)
    }
  }

  @Test
  fun explorerLinksOpenTheAptosExplorerOnMainnet() {
    val explorer = TransactionExplorer(DecibelVenue().descriptor.explorer)

    assertEquals("View on Aptos Explorer", explorer.label)
    assertEquals(
      "https://explorer.aptoslabs.com/txn/0xabc?network=mainnet",
      explorer.url("0xabc"),
    )
  }

  @Test
  fun workerMustUseHttpsOutsideLocalDevelopment() {
    assertFailsWith<IllegalArgumentException> {
      DecibelVenue(DecibelRuntimeConfig(workerBaseUrl = "http://worker.example"))
    }
  }

  /**
   * The venue's module next to stand-ins for the common bindings `flareModule` provides. Nothing is
   * opened or sent: resolving only constructs the repositories.
   */
  private fun koinWith(venue: DecibelVenue): Koin {
    val preferences = MemoryPreferences()
    val common = module {
      single { FlareRuntimeConfig(network = venue.descriptor.network) }
      single { http }
      single(named("ws")) { http }
      single<FlareDatabase> { UnopenedDatabase() }
      single { get<FlareDatabase>().marketCacheDao() }
      single { get<FlareDatabase>().transactionJournalDao() }
      single<com.calovan.app.store.SwapOperationStore> {
        com.calovan.app.store.PreferencesSwapOperationStore(preferences)
      }
      single<DataStore<Preferences>> { preferences }
      single { AppPreferences(preferences) }
      single { ForegroundWalletVault(UnavailableWalletVault()) }
      single<VenueStorageNamespace> { VenueStorageNamespace.Namespaced("decibel") }
      single { com.calovan.app.security.VenueWalletVault(get(), get()) }
    }
    return koinApplication { modules(common, venue.module()) }.koin
  }
}

/**
 * Room's generated database, never initialized, so it has no connection or invalidation tracker.
 * Its DAOs build queries lazily; the journal's observer would reach the tracker at once, so an
 * empty journal stands in for it.
 */
private class UnopenedDatabase : FlareDatabase() {
  private val generated = FlareDatabaseConstructor.initialize()

  override fun marketCacheDao(): MarketCacheDao = generated.marketCacheDao()

  override fun predictionFeedDao() = generated.predictionFeedDao()

  override fun transactionJournalDao(): TransactionJournalDao = EmptyJournal

  override fun assetCatalogDao(): AssetCatalogDao = generated.assetCatalogDao()

  override fun priceAlertDao() = generated.priceAlertDao()

  override suspend fun clearAllTables() = Unit
}

private object EmptyJournal : TransactionJournalDao {
  override suspend fun upsert(transaction: PendingTransactionEntity) = Unit

  override fun observePending(): Flow<List<PendingTransactionEntity>> = flowOf(emptyList())

  override fun observePending(
    network: String,
    profileId: String,
  ): Flow<List<PendingTransactionEntity>> = flowOf(emptyList())

  override suspend fun pending(): List<PendingTransactionEntity> = emptyList()

  override suspend fun pending(network: String, profileId: String): List<PendingTransactionEntity> =
    emptyList()

  override suspend fun find(hash: String): PendingTransactionEntity? = null

  override suspend fun updateState(hash: String, state: String, updatedAtMs: Long): Int = 0

  override suspend fun replaceHash(
    oldHash: String,
    newHash: String,
    state: String,
    updatedAtMs: Long,
  ): Int = 0

  override suspend fun remove(hash: String) = Unit

  override suspend fun deleteOtherNetworks(network: String) = Unit
}
