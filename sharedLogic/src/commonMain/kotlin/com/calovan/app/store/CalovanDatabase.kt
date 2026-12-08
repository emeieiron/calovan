package com.calovan.app.store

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
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

/** Reads cached market payloads written by older builds, which may carry fields since dropped. */
val MarketCacheJson: Json = Json { ignoreUnknownKeys = true }

@Entity(tableName = "markets")
data class MarketEntity(
  @PrimaryKey val marketAddress: String,
  val payloadJson: String,
  val updatedAtMs: Long,
)

/** The last prediction feed, shown at launch while a fresh one loads. */
@Entity(tableName = "prediction_feed")
data class PredictionFeedEntity(
  @PrimaryKey val feedKey: String,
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

@Entity(
  tableName = "price_alerts",
  indices = [Index(value = ["marketId", "enabled"])],
)
data class PriceAlertEntity(
  @PrimaryKey val id: String,
  val marketId: String,
  val symbol: String,
  val targetPrice: Double,
  /** "ABOVE" or "BELOW". */
  val direction: String,
  val notifyRoom: Boolean,
  val roomId: String?,
  val enabled: Boolean,
  val triggeredAtMs: Long?,
  val createdAtMs: Long,
)

@Dao
interface PredictionFeedDao {
  @Query("SELECT * FROM prediction_feed WHERE feedKey = :feedKey")
  suspend fun feed(feedKey: String): PredictionFeedEntity?

  @Upsert suspend fun upsert(feed: PredictionFeedEntity)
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

@Dao
interface PriceAlertDao {
  @Query("SELECT * FROM price_alerts ORDER BY createdAtMs DESC")
  fun observeAll(): Flow<List<PriceAlertEntity>>

  @Query("SELECT * FROM price_alerts WHERE marketId = :marketId ORDER BY createdAtMs DESC")
  fun observeForMarket(marketId: String): Flow<List<PriceAlertEntity>>

  @Query("SELECT * FROM price_alerts WHERE enabled = 1")
  suspend fun activeAlerts(): List<PriceAlertEntity>

  @Upsert suspend fun upsert(alert: PriceAlertEntity)

  @Query("UPDATE price_alerts SET enabled = 0, triggeredAtMs = :triggeredAtMs WHERE id = :id")
  suspend fun markTriggered(id: String, triggeredAtMs: Long)

  @Query("DELETE FROM price_alerts WHERE id = :id") suspend fun delete(id: String)
}

@Database(
  entities =
    [
      MarketEntity::class,
      CandleEntity::class,
      PendingTransactionEntity::class,
      AssetMetadataEntity::class,
      AssetCatalogSyncEntity::class,
      PriceAlertEntity::class,
      PredictionFeedEntity::class,
    ],
  version = 4,
  exportSchema = true,
)
@ConstructedBy(CalovanDatabaseConstructor::class)
abstract class CalovanDatabase : RoomDatabase() {
  abstract fun marketCacheDao(): MarketCacheDao

  abstract fun transactionJournalDao(): TransactionJournalDao

  abstract fun assetCatalogDao(): AssetCatalogDao

  abstract fun priceAlertDao(): PriceAlertDao

  abstract fun predictionFeedDao(): PredictionFeedDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object CalovanDatabaseConstructor : RoomDatabaseConstructor<CalovanDatabase> {
  override fun initialize(): CalovanDatabase
}

val CalovanDatabaseMigration1To2 =
  object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `price_alerts` (" +
          "`id` TEXT NOT NULL, " +
          "`marketId` TEXT NOT NULL, " +
          "`symbol` TEXT NOT NULL, " +
          "`targetPrice` REAL NOT NULL, " +
          "`direction` TEXT NOT NULL, " +
          "`notifyRoom` INTEGER NOT NULL, " +
          "`roomId` TEXT, " +
          "`enabled` INTEGER NOT NULL, " +
          "`triggeredAtMs` INTEGER, " +
          "`createdAtMs` INTEGER NOT NULL, " +
          "PRIMARY KEY(`id`))",
      )
      connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_price_alerts_marketId_enabled` " +
          "ON `price_alerts` (`marketId`, `enabled`)",
      )
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `session_recaps` (" +
          "`id` TEXT NOT NULL, " +
          "`kind` TEXT NOT NULL, " +
          "`symbol` TEXT NOT NULL, " +
          "`marketId` TEXT NOT NULL, " +
          "`side` TEXT, " +
          "`leverage` INTEGER, " +
          "`entryPrice` REAL, " +
          "`exitPrice` REAL, " +
          "`sizeLabel` TEXT, " +
          "`pnlUsd` REAL, " +
          "`roePercent` REAL, " +
          "`rMultiple` REAL, " +
          "`roomCode` TEXT, " +
          "`participantCount` INTEGER, " +
          "`drawingCount` INTEGER, " +
          "`durationSeconds` INTEGER, " +
          "`createdAtMs` INTEGER NOT NULL, " +
          "PRIMARY KEY(`id`))",
      )
      connection.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_session_recaps_createdAtMs` " +
          "ON `session_recaps` (`createdAtMs`)",
      )
    }
  }

val CalovanDatabaseMigration2To3 =
  object : Migration(2, 3) {
    override suspend fun migrate(connection: SQLiteConnection) {
      connection.execSQL(
        "CREATE TABLE IF NOT EXISTS `prediction_feed` (" +
          "`feedKey` TEXT NOT NULL, " +
          "`payloadJson` TEXT NOT NULL, " +
          "`updatedAtMs` INTEGER NOT NULL, " +
          "PRIMARY KEY(`feedKey`))",
      )
    }
  }

val CalovanDatabaseMigration3To4 =
  object : Migration(3, 4) {
    override suspend fun migrate(connection: SQLiteConnection) {
      connection.execSQL("DROP TABLE IF EXISTS `session_recaps`")
    }
  }

fun buildCalovanDatabase(builder: RoomDatabase.Builder<CalovanDatabase>): CalovanDatabase =
  builder
    .addMigrations(
      CalovanDatabaseMigration1To2,
      CalovanDatabaseMigration2To3,
      CalovanDatabaseMigration3To4,
    )
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .build()
