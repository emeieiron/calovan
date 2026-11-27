package xyz.mcxross.flare.venue.hyperliquid

import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.CachedMarketCatalog
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.hyperliquid.HyperliquidClient
import xyz.mcxross.flare.hyperliquid.api.StreamData
import xyz.mcxross.flare.hyperliquid.api.StreamEvent
import xyz.mcxross.flare.hyperliquid.api.Subscription
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity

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
    var lastRecoveryAtMs = 0L
    client.stream.subscribe(setOf(Subscription.AllMids)).collect { event ->
      when (event) {
        is StreamEvent.Connected -> store.backfill(::fetchLiveMarkets)
        is StreamEvent.Message -> {
          val now = Clock.System.now().toEpochMilliseconds()
          when (val data = event.data) {
            is StreamData.Mids -> applyMids(data.mids, now)
            is StreamData.Malformed ->
              if (now - lastRecoveryAtMs >= MALFORMED_RECOVERY_INTERVAL_MS) {
                lastRecoveryAtMs = now
                refresh()
              }
            else -> Unit
          }
        }
        is StreamEvent.Rejected -> store.markStale(event.reason)
        is StreamEvent.Disconnected -> store.markDisconnected(event.reason)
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
    const val MALFORMED_RECOVERY_INTERVAL_MS = 30_000L
    val DEFAULT_WATCHLIST = setOf("BTC", "ETH", "HYPE", "SOL")
    val DEFAULT_SPOT_WATCHLIST = setOf("HYPE")
    val CacheJson = Json { ignoreUnknownKeys = true }
  }
}
