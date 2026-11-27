package xyz.mcxross.flare.venue.decibel

import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.CachedMarketCatalog
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.decibel.DecibelClient
import xyz.mcxross.flare.decibel.api.AllMarketPrices
import xyz.mcxross.flare.decibel.api.AllSpotMids
import xyz.mcxross.flare.decibel.api.DecibelStreamData
import xyz.mcxross.flare.decibel.api.StreamEvent
import xyz.mcxross.flare.decibel.model.AssetType
import xyz.mcxross.flare.decibel.model.Market as DecibelMarket
import xyz.mcxross.flare.decibel.model.MarketPrice
import xyz.mcxross.flare.decibel.model.SpotMidPrice
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity

/**
 * A market quote as the market cache stores it: Decibel's market as Decibel sends it. Its JSON
 * matches what earlier versions cached, so a cache written before an update still loads.
 */
@Serializable
internal data class CachedMarketQuote(
  val market: DecibelMarket,
  val markPrice: Double,
  val changePercent24h: Double,
  val volume24h: Double,
  val openInterest: Double,
  val favorite: Boolean = false,
  val fundingRateBps: Double? = null,
) {
  fun toMarketQuote(): MarketQuote =
    MarketQuote(
      market = market.toMarket(),
      markPrice = markPrice,
      changePercent24h = changePercent24h,
      volume24h = volume24h,
      openInterest = openInterest,
      favorite = favorite,
      fundingRateBps = fundingRateBps,
    )
}

class DefaultMarketsRepository(
  private val client: DecibelClient,
  preferences: AppPreferences,
  cache: MarketCacheDao,
) : MarketsRepository {
  private val store =
    CachedMarketCatalog<CachedMarketQuote>(
      preferences = preferences,
      cache = cache,
      defaultPerpWatchlist = DEFAULT_WATCHLIST_SYMBOLS,
      isDefaultSpotFavorite = { it.symbol in DEFAULT_SPOT_WATCHLIST_SYMBOLS },
      encodeRow = { quote, updatedAtMs ->
        MarketEntity(
          marketAddress = quote.market.address,
          payloadJson = DecibelClient.DefaultJson.encodeToString(quote.copy(favorite = false)),
          updatedAtMs = updatedAtMs,
        )
      },
      decodeRow = { row ->
        runCatching {
          DecibelClient.DefaultJson.decodeFromString<CachedMarketQuote>(row.payloadJson)
        }
          .getOrNull()
      },
      toQuote = CachedMarketQuote::toMarketQuote,
    )

  override val catalog: StateFlow<MarketCatalog> = store.catalog

  override suspend fun refresh() = store.refresh(::fetchLiveQuotes)

  private suspend fun fetchLiveQuotes(): List<CachedMarketQuote> = coroutineScope {
    val markets = async { client.markets.markets() }
    val contexts = async { client.markets.assetContexts() }
    val prices = async { client.markets.prices() }
    val spotContexts = async {
      runSuspendCatching { client.markets.spotAssetContexts() }.getOrDefault(emptyList())
    }
    val contextsByMarket = contexts.await().associateBy { it.market }
    val pricesByMarket = prices.await().associateBy { it.market }
    val spotContextsByMarket = spotContexts.await().associateBy { it.marketAddress }
    markets.await().map { market ->
      if (market.assetType == AssetType.SPOT) {
        val spot = spotContextsByMarket[market.address] ?: spotContextsByMarket[market.name]
        CachedMarketQuote(
          market = market,
          markPrice = spot?.price ?: 0.0,
          changePercent24h = spot?.priceChangePercent24h ?: 0.0,
          volume24h = spot?.volume24hQuote ?: 0.0,
          openInterest = 0.0,
        )
      } else {
        val context = contextsByMarket[market.address] ?: contextsByMarket[market.name]
        val price = pricesByMarket[market.address] ?: pricesByMarket[market.name]
        CachedMarketQuote(
          market = market,
          markPrice = context?.markPrice ?: price?.markPrice ?: 0.0,
          changePercent24h = context?.priceChangePercent24h ?: 0.0,
          volume24h = context?.volume24h ?: 0.0,
          openInterest = context?.openInterest ?: price?.openInterest ?: 0.0,
          fundingRateBps = price?.fundingRateBps,
        )
      }
    }
  }

  override suspend fun connectLive() = coroutineScope {
    var lastRecoveryAtMs = 0L
    val pendingMutex = Mutex()
    val pendingPerpPrices = LinkedHashMap<String, MarketPrice>()
    val pendingSpotMids = LinkedHashMap<String, SpotMidPrice>()
    var pendingAtMs = 0L
    val flushSignals = Channel<Unit>(Channel.CONFLATED)

    suspend fun flushPending() {
      val perpBatch: Map<String, MarketPrice>
      val spotBatch: Map<String, SpotMidPrice>
      val updatedAtMs: Long
      pendingMutex.withLock {
        if (pendingPerpPrices.isEmpty() && pendingSpotMids.isEmpty()) return
        perpBatch = pendingPerpPrices.toMap()
        spotBatch = pendingSpotMids.toMap()
        updatedAtMs = pendingAtMs
        pendingPerpPrices.clear()
        pendingSpotMids.clear()
      }
      store.updateQuotes(updatedAtMs) { quote ->
        val perp = perpBatch[quote.market.id] ?: perpBatch[quote.market.displayName]
        val spotMid = spotBatch[quote.market.id]?.price
        when {
          perp != null ->
            quote.copy(
              markPrice = perp.markPrice,
              openInterest = perp.openInterest,
              fundingRateBps = perp.fundingRateBps,
            )
          spotMid != null -> quote.copy(markPrice = spotMid)
          else -> quote
        }
      }
    }

    val flusher = launch {
      for (signal in flushSignals) {
        flushPending()
        delay(LIVE_TICK_THROTTLE_MS)
      }
    }

    try {
      client.stream.subscribe(setOf(AllMarketPrices, AllSpotMids)).collect { event ->
        when (event) {
          is StreamEvent.Connected -> {
            flushPending()
            store.backfill(::fetchLiveQuotes)
          }
          is StreamEvent.Message -> {
            val now = Clock.System.now().toEpochMilliseconds()
            val prices = (event.data as? DecibelStreamData.MarketPrices)?.values
            val spotMids = (event.data as? DecibelStreamData.SpotMids)?.values
            if (prices != null || spotMids != null) {
              pendingMutex.withLock {
                prices?.forEach { pendingPerpPrices[it.market] = it }
                spotMids?.forEach { pendingSpotMids[it.marketAddress] = it }
                pendingAtMs = now
              }
              flushSignals.trySend(Unit)
            }
            if (
              event.data is DecibelStreamData.Malformed &&
                now - lastRecoveryAtMs >= MALFORMED_RECOVERY_INTERVAL_MS
            ) {
              flushPending()
              lastRecoveryAtMs = now
              refresh()
            }
          }
          is StreamEvent.SequenceGap -> {
            flushPending()
            lastRecoveryAtMs = Clock.System.now().toEpochMilliseconds()
            refresh()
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
    } finally {
      flushSignals.close()
      flusher.cancel()
    }
  }

  override suspend fun toggleFavorite(marketAddress: String) = store.toggleFavorite(marketAddress)

  private companion object {
    const val LIVE_TICK_THROTTLE_MS = 250L
    const val MALFORMED_RECOVERY_INTERVAL_MS = 30_000L
    val DEFAULT_WATCHLIST_SYMBOLS = setOf("APT", "BTC", "GOLD", "AAPL")
    val DEFAULT_SPOT_WATCHLIST_SYMBOLS = setOf("APT")
  }
}
