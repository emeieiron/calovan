package com.calovan.app.venue.decibel

import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.CachedMarketCatalog
import com.calovan.app.data.MarketCatalog
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.base.MalformedRecoveryThrottle
import com.calovan.app.data.base.withThrottledFlush
import com.calovan.app.decibel.DecibelClient
import com.calovan.app.decibel.api.AllMarketPrices
import com.calovan.app.decibel.api.AllSpotMids
import com.calovan.app.decibel.api.DecibelStreamData
import com.calovan.app.decibel.api.StreamEvent
import com.calovan.app.decibel.model.AssetType
import com.calovan.app.decibel.model.Market as DecibelMarket
import com.calovan.app.decibel.model.MarketPrice
import com.calovan.app.decibel.model.SpotMidPrice
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.MarketCacheDao
import com.calovan.app.store.MarketEntity
import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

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
        val markPrice = context?.markPrice ?: price?.markPrice ?: 0.0
        CachedMarketQuote(
          market = market,
          markPrice = markPrice,
          changePercent24h = context?.priceChangePercent24h ?: 0.0,
          volume24h = context?.volume24h ?: 0.0,
          openInterest =
            openInterestUsd(context?.openInterest ?: price?.openInterest ?: 0.0, markPrice),
          fundingRateBps = price?.fundingRateBps,
        )
      }
    }
  }

  override suspend fun connectLive() {
    val recovery = MalformedRecoveryThrottle(MALFORMED_RECOVERY_INTERVAL_MS)
    val pendingMutex = Mutex()
    val pendingPerpPrices = LinkedHashMap<String, MarketPrice>()
    val pendingSpotMids = LinkedHashMap<String, SpotMidPrice>()
    var pendingAtMs = 0L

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
              openInterest = openInterestUsd(perp.openInterest, perp.markPrice),
              fundingRateBps = perp.fundingRateBps,
            )
          spotMid != null -> quote.copy(markPrice = spotMid)
          else -> quote
        }
      }
    }

    withThrottledFlush(throttleMs = LIVE_TICK_THROTTLE_MS, flush = ::flushPending) { scheduleFlush
      ->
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
              scheduleFlush()
            }
            if (event.data is DecibelStreamData.Malformed) {
              recovery.recoverIfDue(now) {
                flushPending()
                refresh()
              }
            }
          }
          is StreamEvent.SequenceGap -> {
            flushPending()
            recovery.markRecovered()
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

/** Decibel reports open interest in the base asset; quotes carry it in USD. */
internal fun openInterestUsd(baseUnits: Double, markPrice: Double): Double =
  if (baseUnits.isFinite() && markPrice.isFinite() && baseUnits > 0.0 && markPrice > 0.0) {
    baseUnits * markPrice
  } else {
    0.0
  }
