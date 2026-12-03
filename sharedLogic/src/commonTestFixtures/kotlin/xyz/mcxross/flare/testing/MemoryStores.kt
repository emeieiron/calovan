package xyz.mcxross.flare.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.AssetCatalogDao
import xyz.mcxross.flare.store.AssetCatalogSyncEntity
import xyz.mcxross.flare.store.AssetMetadataEntity
import xyz.mcxross.flare.store.CandleEntity
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity
import xyz.mcxross.flare.store.PendingTransactionEntity
import xyz.mcxross.flare.store.PredictionFeedDao
import xyz.mcxross.flare.store.PredictionFeedEntity
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.SessionRecapDao
import xyz.mcxross.flare.store.SessionRecapEntity
import xyz.mcxross.flare.store.TransactionJournalDao

class MemoryPreferences(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
  override val data = MutableStateFlow(initial)
  var failWrites = false

  override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
    check(!failWrites) { "Storage unavailable" }
    return transform(data.value).also { data.value = it }
  }
}

fun memoryAppPreferences(initial: Preferences = emptyPreferences()): AppPreferences =
  AppPreferences(MemoryPreferences(initial))

open class MemoryWalletVault(
  initialEntries: Map<WalletSecretSlot, ByteArray> = emptyMap(),
) : WalletVault {
  val entries =
    mutableMapOf<WalletSecretSlot, ByteArray>().apply {
      initialEntries.forEach { (slot, value) -> put(slot, value.copyOf()) }
    }
  val authenticatePrompts = mutableListOf<VaultPrompt>()
  val storePrompts = mutableListOf<VaultPrompt>()
  val readPrompts = mutableListOf<VaultPrompt>()
  val removePrompts = mutableListOf<VaultPrompt>()
  var authenticateCalls = 0
  var storeCalls = 0
  var readCalls = 0
  var removeCalls = 0
  var lockCalls = 0
  var onAuthenticate: (suspend (VaultPrompt) -> Unit)? = null
  var onStore: (suspend (WalletSecretSlot, ByteArray, VaultPrompt) -> Unit)? = null
  var onRead: (suspend (WalletSecretSlot, VaultPrompt) -> ByteArray?)? = null
  var onRemove: (suspend (WalletSecretSlot, VaultPrompt) -> Unit)? = null

  override suspend fun authenticate(prompt: VaultPrompt) {
    authenticateCalls++
    authenticatePrompts += prompt
    onAuthenticate?.invoke(prompt)
  }

  override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) {
    storeCalls++
    storePrompts += prompt
    onStore?.invoke(slot, secret, prompt)
    entries.put(slot, secret.copyOf())?.fill(0)
  }

  override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray {
    readCalls++
    readPrompts += prompt
    onRead?.invoke(slot, prompt)?.let {
      return it
    }
    return entries[slot]?.copyOf() ?: error("No secret for ${slot.storageKey}")
  }

  override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) {
    removeCalls++
    removePrompts += prompt
    onRemove?.invoke(slot, prompt)
    entries.remove(slot)?.fill(0)
  }

  override fun lock() {
    lockCalls++
  }
}

open class MemoryMarketCacheDao : MarketCacheDao {
  val markets = mutableMapOf<String, MarketEntity>()
  val candles = mutableListOf<CandleEntity>()
  var replaceCalls = 0
    private set

  override suspend fun replaceMarkets(markets: List<MarketEntity>) {
    replaceCalls += 1
    super.replaceMarkets(markets)
  }

  override suspend fun markets(): List<MarketEntity> = markets.values.sortedBy { it.marketAddress }

  override suspend fun upsertMarkets(markets: List<MarketEntity>) {
    markets.forEach { this.markets[it.marketAddress] = it }
  }

  override suspend fun clearMarkets() = markets.clear()

  override suspend fun candles(
    market: String,
    interval: String,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<CandleEntity> =
    candles
      .filter {
        it.marketAddress == market &&
          it.interval == interval &&
          it.openTimeMs in startTimeMs..endTimeMs
      }
      .sortedBy { it.openTimeMs }

  override suspend fun upsertCandles(candles: List<CandleEntity>) {
    this.candles.removeAll { old ->
      candles.any {
        it.marketAddress == old.marketAddress &&
          it.interval == old.interval &&
          it.openTimeMs == old.openTimeMs
      }
    }
    this.candles += candles
  }

  override suspend fun deleteCandlesBefore(cutoffMs: Long) {
    candles.removeAll { it.closeTimeMs < cutoffMs }
  }

  override suspend fun clearCandles() = candles.clear()
}

open class MemoryTransactionJournalDao : TransactionJournalDao {
  val entries = MutableStateFlow<Map<String, PendingTransactionEntity>>(emptyMap())

  override suspend fun upsert(transaction: PendingTransactionEntity) = entries.update {
    it + (transaction.hash to transaction)
  }

  override fun observePending(): Flow<List<PendingTransactionEntity>> = entries.map { all ->
    all.values.sortedBy { it.createdAtMs }
  }

  override fun observePending(
    network: String,
    profileId: String,
  ): Flow<List<PendingTransactionEntity>> = entries.map { all ->
    all.values
      .filter { it.network == network && it.profileId == profileId }
      .sortedBy { it.createdAtMs }
  }

  override suspend fun pending(): List<PendingTransactionEntity> =
    entries.value.values.sortedBy { it.createdAtMs }

  override suspend fun pending(network: String, profileId: String): List<PendingTransactionEntity> =
    entries.value.values
      .filter { it.network == network && it.profileId == profileId }
      .sortedBy { it.createdAtMs }

  override suspend fun find(hash: String): PendingTransactionEntity? = entries.value[hash]

  override suspend fun updateState(hash: String, state: String, updatedAtMs: Long): Int {
    val existing = entries.value[hash] ?: return 0
    entries.update { it + (hash to existing.copy(state = state, updatedAtMs = updatedAtMs)) }
    return 1
  }

  override suspend fun replaceHash(
    oldHash: String,
    newHash: String,
    state: String,
    updatedAtMs: Long,
  ): Int {
    val old = entries.value[oldHash] ?: return 0
    entries.update {
      it - oldHash + (newHash to old.copy(hash = newHash, state = state, updatedAtMs = updatedAtMs))
    }
    return 1
  }

  override suspend fun remove(hash: String) = entries.update { it - hash }

  override suspend fun deleteOtherNetworks(network: String) = entries.update { all ->
    all.filterValues { it.network == network }
  }
}

open class MemoryAssetCatalogDao : AssetCatalogDao {
  val assetsFlow = MutableStateFlow<List<AssetMetadataEntity>>(emptyList())
  var currentRevision: String? = null
  var lastSync: AssetCatalogSyncEntity? = null

  override fun observeAssets(): Flow<List<AssetMetadataEntity>> = assetsFlow

  override suspend fun revision(id: Int): String? = currentRevision

  override suspend fun clearAssets() {
    assetsFlow.value = emptyList()
  }

  override suspend fun upsertAssets(assets: List<AssetMetadataEntity>) {
    val merged = assetsFlow.value.associateBy { it.symbolKey }.toMutableMap()
    assets.forEach { merged[it.symbolKey] = it }
    assetsFlow.value = merged.values.sortedBy { it.symbolKey }
  }

  override suspend fun upsertSync(sync: AssetCatalogSyncEntity) {
    currentRevision = sync.revision
    lastSync = sync
  }
}

open class MemorySessionRecapDao : SessionRecapDao {
  val rows = MutableStateFlow<List<SessionRecapEntity>>(emptyList())

  override fun observeRecent(limit: Int): Flow<List<SessionRecapEntity>> = rows.map {
    it.take(limit)
  }

  override suspend fun upsert(recap: SessionRecapEntity) {
    rows.value = listOf(recap) + rows.value.filterNot { it.id == recap.id }
  }

  override suspend fun delete(id: String) {
    rows.value = rows.value.filterNot { it.id == id }
  }
}

open class MemoryPredictionFeedDao : PredictionFeedDao {
  val rows = mutableMapOf<String, PredictionFeedEntity>()

  override suspend fun feed(feedKey: String): PredictionFeedEntity? = rows[feedKey]

  override suspend fun upsert(feed: PredictionFeedEntity) {
    rows[feed.feedKey] = feed
  }
}

open class MemoryFlareDatabase(
  val marketCache: MarketCacheDao = MemoryMarketCacheDao(),
  val transactionJournal: TransactionJournalDao = MemoryTransactionJournalDao(),
  val assetCatalog: AssetCatalogDao = MemoryAssetCatalogDao(),
  val priceAlerts: PriceAlertDao = MemoryPriceAlertDao(),
  val sessionRecaps: SessionRecapDao = MemorySessionRecapDao(),
  val predictionFeeds: PredictionFeedDao = MemoryPredictionFeedDao(),
) : FlareDatabase() {
  override fun marketCacheDao(): MarketCacheDao = marketCache

  override fun transactionJournalDao(): TransactionJournalDao = transactionJournal

  override fun assetCatalogDao(): AssetCatalogDao = assetCatalog

  override fun priceAlertDao(): PriceAlertDao = priceAlerts

  override fun sessionRecapDao(): SessionRecapDao = sessionRecaps

  override fun predictionFeedDao(): PredictionFeedDao = predictionFeeds

  override suspend fun clearAllTables() = Unit
}
