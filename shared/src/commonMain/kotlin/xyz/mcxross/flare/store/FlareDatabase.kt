package xyz.mcxross.flare.store

import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "markets")
data class MarketEntity(
  @PrimaryKey val marketAddress: String,
  val payloadJson: String,
  val updatedAtMs: Long,
)

@Entity(
  tableName = "candles",
  primaryKeys = ["marketAddress", "interval", "openTimeMs"],
  indices = [Index(value = ["closeTimeMs"])],
)
data class CandleEntity(
  val marketAddress: String,
  val interval: String,
  val openTimeMs: Long,
  val closeTimeMs: Long,
  val open: Double,
  val high: Double,
  val low: Double,
  val close: Double,
  val volume: Double,
)

@Entity(
  tableName = "pending_transactions",
  indices = [Index(value = ["network", "profileId", "createdAtMs"])],
)
data class PendingTransactionEntity(
  @PrimaryKey val hash: String,
  val network: String,
  val profileId: String,
  val operation: String,
  val state: String,
  val createdAtMs: Long,
  val updatedAtMs: Long,
)

@Entity(tableName = "asset_metadata")
data class AssetMetadataEntity(
  @PrimaryKey val symbolKey: String,
  val symbol: String,
  val name: String,
  val kind: String,
  val iconUrl: String?,
  val sha256: String?,
  val revision: String,
  val updatedAtMs: Long,
)

@Entity(tableName = "asset_catalog_sync")
data class AssetCatalogSyncEntity(
  @PrimaryKey val id: Int = CURRENT_CATALOG_ID,
  val revision: String,
  val refreshedAtMs: Long,
) {
  companion object {
    const val CURRENT_CATALOG_ID = 1
  }
}

@Dao
interface MarketCacheDao {
  @Query("SELECT * FROM markets ORDER BY marketAddress") suspend fun markets(): List<MarketEntity>

  @Upsert suspend fun upsertMarkets(markets: List<MarketEntity>)

  @Query("DELETE FROM markets") suspend fun clearMarkets()

  @Transaction
  suspend fun replaceMarkets(markets: List<MarketEntity>) {
    clearMarkets()
    upsertMarkets(markets)
  }

  @Query(
    "SELECT * FROM candles WHERE marketAddress = :market AND interval = :interval " +
      "AND openTimeMs BETWEEN :startTimeMs AND :endTimeMs ORDER BY openTimeMs",
  )
  suspend fun candles(
    market: String,
    interval: String,
    startTimeMs: Long,
    endTimeMs: Long,
  ): List<CandleEntity>

  @Upsert suspend fun upsertCandles(candles: List<CandleEntity>)

  @Query("DELETE FROM candles WHERE closeTimeMs < :cutoffMs")
  suspend fun deleteCandlesBefore(cutoffMs: Long)

  @Transaction
  suspend fun upsertCandlesAndPrune(candles: List<CandleEntity>, cutoffMs: Long) {
    upsertCandles(candles)
    deleteCandlesBefore(cutoffMs)
  }

  @Query("DELETE FROM candles") suspend fun clearCandles()

  @Transaction
  suspend fun clearNetworkCache() {
    clearMarkets()
    clearCandles()
  }
}

@Dao
interface TransactionJournalDao {
  @Upsert suspend fun upsert(transaction: PendingTransactionEntity)

  @Query("SELECT * FROM pending_transactions ORDER BY createdAtMs")
  fun observePending(): Flow<List<PendingTransactionEntity>>

  @Query(
    "SELECT * FROM pending_transactions WHERE network = :network AND profileId = :profileId " +
      "ORDER BY createdAtMs",
  )
  fun observePending(network: String, profileId: String): Flow<List<PendingTransactionEntity>>

  @Query("SELECT * FROM pending_transactions ORDER BY createdAtMs")
  suspend fun pending(): List<PendingTransactionEntity>

  @Query(
    "SELECT * FROM pending_transactions WHERE network = :network AND profileId = :profileId " +
      "ORDER BY createdAtMs",
  )
  suspend fun pending(network: String, profileId: String): List<PendingTransactionEntity>

  @Query("SELECT * FROM pending_transactions WHERE hash = :hash LIMIT 1")
  suspend fun find(hash: String): PendingTransactionEntity?

  @Query(
    "UPDATE pending_transactions SET state = :state, updatedAtMs = :updatedAtMs WHERE hash = :hash",
  )
  suspend fun updateState(hash: String, state: String, updatedAtMs: Long): Int

  @Query(
    "UPDATE pending_transactions SET hash = :newHash, state = :state, " +
      "updatedAtMs = :updatedAtMs WHERE hash = :oldHash",
  )
  suspend fun replaceHash(
    oldHash: String,
    newHash: String,
    state: String,
    updatedAtMs: Long,
  ): Int

  @Query("DELETE FROM pending_transactions WHERE hash = :hash") suspend fun remove(hash: String)

  @Query("DELETE FROM pending_transactions WHERE network <> :network")
  suspend fun deleteOtherNetworks(network: String)
}

@Dao
interface AssetCatalogDao {
  @Query("SELECT * FROM asset_metadata ORDER BY symbolKey")
  fun observeAssets(): Flow<List<AssetMetadataEntity>>

  @Query("SELECT revision FROM asset_catalog_sync WHERE id = :id LIMIT 1")
  suspend fun revision(id: Int = AssetCatalogSyncEntity.CURRENT_CATALOG_ID): String?

  @Query("DELETE FROM asset_metadata") suspend fun clearAssets()

  @Upsert suspend fun upsertAssets(assets: List<AssetMetadataEntity>)

  @Upsert suspend fun upsertSync(sync: AssetCatalogSyncEntity)

  @Transaction
  suspend fun replaceCatalog(assets: List<AssetMetadataEntity>, sync: AssetCatalogSyncEntity) {
    clearAssets()
    upsertAssets(assets)
    upsertSync(sync)
  }
}

@Database(
  entities =
    [
      MarketEntity::class,
      CandleEntity::class,
      PendingTransactionEntity::class,
      AssetMetadataEntity::class,
      AssetCatalogSyncEntity::class,
    ],
  version = 1,
  exportSchema = true,
)
@ConstructedBy(FlareDatabaseConstructor::class)
abstract class FlareDatabase : RoomDatabase() {
  abstract fun marketCacheDao(): MarketCacheDao

  abstract fun transactionJournalDao(): TransactionJournalDao

  abstract fun assetCatalogDao(): AssetCatalogDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object FlareDatabaseConstructor : RoomDatabaseConstructor<FlareDatabase> {
  override fun initialize(): FlareDatabase
}

fun buildFlareDatabase(builder: RoomDatabase.Builder<FlareDatabase>): FlareDatabase =
  builder.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
