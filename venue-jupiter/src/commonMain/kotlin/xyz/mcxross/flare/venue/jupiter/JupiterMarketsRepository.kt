package xyz.mcxross.flare.venue.jupiter

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.CachedMarketCatalog
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity

@Serializable
internal data class CachedJupiterMarket(
  val id: String,
  val markPrice: Double,
  val changePercent24h: Double,
  val volume24h: Double,
  val openInterest: Double,
  val updatedAtMs: Long,
  val fundingRateBps: Double? = null,
) {
  fun toQuote(favorite: Boolean): MarketQuote {
    val spec =
      JupiterMarketRegistry.findByIdOrMint(id)
        ?: return MarketQuote(
          market = JupiterMarketRegistry.PERPS.first().toMarket(),
          markPrice = markPrice,
          changePercent24h = changePercent24h,
          volume24h = volume24h,
          openInterest = openInterest,
          favorite = favorite,
          fundingRateBps = fundingRateBps,
        )
    return MarketQuote(
      market = spec.toMarket(),
      markPrice = markPrice,
      changePercent24h = changePercent24h,
      volume24h = volume24h,
      openInterest = openInterest,
      favorite = favorite,
      fundingRateBps = fundingRateBps,
    )
  }
}

/**
 * Jupiter JLP Perpetuals, GUM Orderbook Perpetuals, and Spot markets backed by [MarketCacheDao] for
 * instant launch and bounded live price polling.
 */
class JupiterMarketsRepository(
  private val client: JupiterClient,
  preferences: AppPreferences,
  cache: MarketCacheDao,
) : MarketsRepository {
  private val store =
    CachedMarketCatalog<CachedJupiterMarket>(
      preferences = preferences,
      cache = cache,
      defaultPerpWatchlist = DEFAULT_PERP_WATCHLIST,
      isDefaultSpotFavorite = { it.symbol in DEFAULT_SPOT_WATCHLIST },
      encodeRow = { item, updatedAtMs ->
        MarketEntity(
          item.id,
          CacheJson.encodeToString(CachedJupiterMarket.serializer(), item),
          updatedAtMs,
        )
      },
      decodeRow = { row ->
        runCatching {
          CacheJson.decodeFromString(CachedJupiterMarket.serializer(), row.payloadJson)
        }
          .getOrNull()
      },
      toQuote = { item -> item.toQuote(favorite = false) },
    )

  override val catalog: StateFlow<MarketCatalog> = store.catalog

  override suspend fun refresh() = store.refresh(::fetchLiveMarkets)

  override suspend fun connectLive() {
    while (currentCoroutineContext().isActive) {
      delay(POLL_INTERVAL_MS)
      runSuspendCatching { refresh() }
    }
  }

  override suspend fun toggleFavorite(marketAddress: String) = store.toggleFavorite(marketAddress)

  private suspend fun fetchLiveMarkets(): List<CachedJupiterMarket> = coroutineScope {
    val poolDeferred = async { runSuspendCatching { client.perps.poolInfo() }.getOrNull() }
    val jlpStatsDeferred =
      JupiterMarketRegistry.PERPS.map { spec ->
        spec to async { runSuspendCatching { client.perps.marketStats(spec.baseMint) }.getOrNull() }
      }
    val gumMarketsDeferred = async {
      runSuspendCatching { client.gum.markets().markets }.getOrDefault(emptyList())
    }
    val spotMints = JupiterMarketRegistry.SPOT.map { it.baseMint }.distinct()
    val pricesDeferred = async { runSuspendCatching { client.spot.prices(spotMints) }.getOrNull() }

    val pool = poolDeferred.await()
    val gumRaw = gumMarketsDeferred.await()
    if (gumRaw.isNotEmpty()) {
      JupiterMarketRegistry.updateGumMarkets(gumRaw)
    }
    val spotPrices = pricesDeferred.await().orEmpty()
    val totalPerpOi =
      (pool?.openInterestLong?.toDoubleOrNull() ?: 0.0) +
        (pool?.openInterestShort?.toDoubleOrNull() ?: 0.0)

    val jlpMarkets =
      jlpStatsDeferred
        .map { (spec, deferred) ->
          val stats = deferred.await()
          val spotFallback = spotPrices[spec.baseMint]
          val mark = stats?.price?.toDoubleOrNull() ?: spotFallback?.usdPrice ?: 0.0
          val change =
            stats?.priceChange24H?.toDoubleOrNull() ?: spotFallback?.priceChange24h ?: 0.0
          val volume = stats?.volume?.toDoubleOrNull() ?: 0.0
          CachedJupiterMarket(
            id = spec.id,
            markPrice = mark,
            changePercent24h = change,
            volume24h = volume,
            openInterest = if (totalPerpOi > 0.0) totalPerpOi / 3.0 else 0.0,
            updatedAtMs = 0L,
          )
        }
        .sortedByDescending { it.volume24h }

    val gumBySymbol = gumRaw.associateBy { it.symbol.uppercase() }
    val gumMarkets =
      JupiterMarketRegistry.gumPerps()
        .mapNotNull { spec ->
          val dto = gumBySymbol[spec.symbol.uppercase()] ?: return@mapNotNull null
          CachedJupiterMarket(
            id = spec.id,
            markPrice = dto.markPrice.toDoubleOrNull() ?: dto.midPrice.toDoubleOrNull() ?: 0.0,
            changePercent24h = dto.priceChangePercent24h.toDoubleOrNull() ?: 0.0,
            volume24h = dto.volume24hUsd.toDoubleOrNull() ?: 0.0,
            openInterest = dto.openInterestUsd.toDoubleOrNull() ?: 0.0,
            updatedAtMs = 0L,
            fundingRateBps = dto.fundingRateBps1h?.toDoubleOrNull(),
          )
        }
        .sortedByDescending { it.volume24h }

    val spotMarkets =
      JupiterMarketRegistry.SPOT.map { spec ->
        val entry = spotPrices[spec.baseMint]
        CachedJupiterMarket(
          id = spec.id,
          markPrice = entry?.usdPrice ?: 0.0,
          changePercent24h = entry?.priceChange24h ?: 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
          updatedAtMs = 0L,
        )
      }

    jlpMarkets + gumMarkets + spotMarkets
  }

  private companion object {
    const val POLL_INTERVAL_MS = 15_000L
    val DEFAULT_PERP_WATCHLIST = setOf("SOL", "ETH", "BTC", "ZEC")
    val DEFAULT_SPOT_WATCHLIST = setOf("SOL", "JUP")
    val CacheJson = Json { ignoreUnknownKeys = true }
  }
}
