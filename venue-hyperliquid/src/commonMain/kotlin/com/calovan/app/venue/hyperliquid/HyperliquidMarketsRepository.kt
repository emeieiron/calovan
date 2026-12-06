package com.calovan.app.venue.hyperliquid

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.CachedMarketCatalog
import com.calovan.app.data.MarketCatalog
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.base.MalformedRecoveryThrottle
import com.calovan.app.data.base.withThrottledFlush
import com.calovan.app.hyperliquid.HyperliquidClient
import com.calovan.app.hyperliquid.api.StreamData
import com.calovan.app.hyperliquid.api.StreamEvent
import com.calovan.app.hyperliquid.api.Subscription
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.store.MarketEntity
import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * Hyperliquid's perp and spot markets from `metaAndAssetCtxs` and `spotMetaAndAssetCtxs`, kept live
 * by the `allMids` stream. The last snapshot is cached, so the list shows at once on launch.
 */
class HyperliquidMarketsRepository(
  private val client: HyperliquidClient,
  preferences: AppPreferences,
  cache: MarketCacheDao,
) : MarketsRepository {
  /** Yesterday's price of each market, which live mids measure the day's change against. */
  private var previousDayPrices: Map<String, Double> = emptyMap()

  private val store =
    CachedMarketCatalog<CachedMarket>(
      preferences = preferences,
      cache = cache,
      defaultPerpWatchlist = DEFAULT_WATCHLIST,
      isDefaultSpotFavorite = { it.symbol in DEFAULT_SPOT_WATCHLIST && it.quoteAsset == null },
      encodeRow = { market, updatedAtMs ->
        MarketEntity(
          market.coin,
          CacheJson.encodeToString(CachedMarket.serializer(), market),
          updatedAtMs,
        )
      },
      decodeRow = { row ->
        runCatching { CacheJson.decodeFromString(CachedMarket.serializer(), row.payloadJson) }
          .getOrNull()
      },
      toQuote = CachedMarket::toQuote,
      onSnapshot = { markets ->
        previousDayPrices = markets.associate { it.coin to it.previousDayPrice }
      },
    )

  override val catalog: StateFlow<MarketCatalog> = store.catalog

  /** Whether Hyperliquid lists [coin]. Streams close on a coin it doesn't, so they check first. */
  suspend fun isListed(coin: String): Boolean {
    if (catalog.value.quotes.isEmpty()) refresh()
    return catalog.value.quotes.any { it.market.id == coin }
  }

  override suspend fun refresh() = store.refresh(::fetchLiveMarkets)

  private suspend fun fetchLiveMarkets(): List<CachedMarket> = coroutineScope {
    val perps = async { client.info.perpMetaAndContexts() }
    val spots = async { runSuspendCatching { client.info.spotMetaAndContexts() }.getOrNull() }
    perps.await().toCachedMarkets() + spots.await()?.toCachedMarkets(MIN_SPOT_DAY_VOLUME).orEmpty()
  }

  override suspend fun connectLive() {
    val recovery = MalformedRecoveryThrottle(MALFORMED_RECOVERY_INTERVAL_MS)
    val pendingMutex = Mutex()
    val pendingMids = LinkedHashMap<String, String>()
    var pendingAtMs = 0L

    suspend fun flushPending() {
      val batch: Map<String, String>
      val updatedAtMs: Long
      pendingMutex.withLock {
        if (pendingMids.isEmpty()) return
        batch = pendingMids.toMap()
        updatedAtMs = pendingAtMs
        pendingMids.clear()
      }
      applyMids(batch, updatedAtMs)
    }

    withThrottledFlush(throttleMs = LIVE_TICK_THROTTLE_MS, flush = ::flushPending) { scheduleFlush
      ->
      client.stream.subscribe(setOf(Subscription.AllMids)).collect { event ->
        when (event) {
          is StreamEvent.Connected -> {
            flushPending()
            store.backfill(::fetchLiveMarkets)
          }
          is StreamEvent.Message -> {
            val now = Clock.System.now().toEpochMilliseconds()
            when (val data = event.data) {
              is StreamData.Mids -> {
                pendingMutex.withLock {
                  pendingMids.putAll(data.mids)
                  pendingAtMs = now
                }
                scheduleFlush()
              }
              is StreamData.Malformed ->
                recovery.recoverIfDue(now) {
                  flushPending()
                  refresh()
                }
              else -> Unit
            }
          }
          is StreamEvent.Rejected -> {
            flushPending()
            store.markStale(event.reason)
          }
          is StreamEvent.Disconnected -> {
            flushPending()
            store.markDisconnected(event.reason)
          }
        }
      }
    }
  }

  internal fun applyMids(mids: Map<String, String>, now: Long) {
    store.updateQuotes(now) { quote ->
      val mid = mids[quote.market.id]?.toDoubleOrNull()?.takeIf { it > 0.0 }
      if (mid == null) quote
      else
        quote.copy(
          markPrice = mid,
          changePercent24h = changePercent(previousDayPrices[quote.market.id] ?: 0.0, mid),
        )
    }
  }

  override suspend fun toggleFavorite(marketAddress: String) = store.toggleFavorite(marketAddress)

  private companion object {
    const val LIVE_TICK_THROTTLE_MS = 250L
    const val MALFORMED_RECOVERY_INTERVAL_MS = 30_000L
    val DEFAULT_WATCHLIST = setOf("BTC", "ETH", "HYPE", "SOL")
    val DEFAULT_SPOT_WATCHLIST = setOf("HYPE")
    val CacheJson = Json { ignoreUnknownKeys = true }
  }
}
