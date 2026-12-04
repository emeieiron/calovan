package xyz.mcxross.flare.venue.phoenix

import kotlin.time.Clock
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.CachedMarketCatalog
import xyz.mcxross.flare.data.MarketCatalog
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.base.MalformedRecoveryThrottle
import xyz.mcxross.flare.data.base.withThrottledFlush
import xyz.mcxross.flare.phoenix.PhoenixClient
import xyz.mcxross.flare.phoenix.PhoenixMarketUnits
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.api.PhoenixStreamData
import xyz.mcxross.flare.phoenix.api.PhoenixStreamEvent
import xyz.mcxross.flare.phoenix.api.PhoenixSubscription
import xyz.mcxross.flare.phoenix.api.WsMarketStatsV2Entry
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind

@Serializable
internal data class CachedPhoenixMarket(
  val id: String,
  val symbol: String,
  val displayName: String,
  val category: String,
  val tickSize: Long,
  val baseLotsDecimals: Int,
  val maxLeverage: Int,
  val isolatedOnly: Boolean,
  val markPrice: Double,
  val prevDayMarkPrice: Double,
  val changePercent24h: Double,
  val volume24h: Double,
  val openInterest: Double,
  val fundingRateBps: Double? = null,
) {
  fun toQuote(favorite: Boolean = false): MarketQuote {
    val units = PhoenixMarketUnits(tickSize = tickSize, baseLotsDecimals = baseLotsDecimals)
    return MarketQuote(
      market =
        Market(
          id = id,
          symbol = symbol,
          displayName = displayName,
          kind = MarketKind.PERP,
          category = category,
          priceDecimals = PhoenixUnits.priceDecimals(units),
          sizeDecimals = PhoenixUnits.sizeDecimals(baseLotsDecimals),
          maxLeverage = maxLeverage,
          isolatedOnly = isolatedOnly,
          rules = PhoenixOrderRules(units),
        ),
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
 * Phoenix Perpetuals [MarketsRepository] backed by [CachedMarketCatalog] (Room cache + instant
 * startup) and live `marketStatsV2` / `allMids` WebSocket updates with throttled UI flushes.
 */
internal class PhoenixMarketsRepository(
  private val client: PhoenixClient,
  private val exchangeStore: PhoenixExchangeStore,
  preferences: AppPreferences,
  cache: MarketCacheDao,
) : MarketsRepository {
  private val prevDayPriceBySymbol = mutableMapOf<String, Double>()

  private val store =
    CachedMarketCatalog<CachedPhoenixMarket>(
      preferences = preferences,
      cache = cache,
      defaultPerpWatchlist = DEFAULT_WATCHLIST,
      isDefaultSpotFavorite = { false },
      encodeRow = { item, updatedAtMs ->
        MarketEntity(
          item.id,
          CacheJson.encodeToString(CachedPhoenixMarket.serializer(), item),
          updatedAtMs,
        )
      },
      decodeRow = { row ->
        runCatching {
          CacheJson.decodeFromString(CachedPhoenixMarket.serializer(), row.payloadJson)
        }
          .getOrNull()
      },
      toQuote = { it.toQuote(favorite = false) },
      onSnapshot = { items ->
        items.forEach {
          if (it.prevDayMarkPrice > 0.0) prevDayPriceBySymbol[it.id] = it.prevDayMarkPrice
        }
      },
    )

  override val catalog: StateFlow<MarketCatalog> = store.catalog

  override suspend fun refresh() = store.refresh(::fetchLiveMarkets)

  override suspend fun connectLive() {
    val recovery = MalformedRecoveryThrottle(intervalMs = 15_000L)
    val pendingStats = LinkedHashMap<String, WsMarketStatsV2Entry>()
    val pendingMids = LinkedHashMap<String, Double>()

    withThrottledFlush(
      throttleMs = 250L,
      flush = {
        val statsBatch =
          if (pendingStats.isNotEmpty()) {
            LinkedHashMap(pendingStats).also { pendingStats.clear() }
          } else null
        val midsBatch =
          if (pendingMids.isNotEmpty()) {
            LinkedHashMap(pendingMids).also { pendingMids.clear() }
          } else null
        if (statsBatch != null || midsBatch != null) {
          val now = Clock.System.now().toEpochMilliseconds()
          store.updateQuotes(now) { quote ->
            val stat = statsBatch?.get(quote.market.id)
            if (stat != null) {
              val mark = stat.markPrice.takeIf { it.isFinite() && it > 0.0 } ?: quote.markPrice
              val prev =
                stat.prevDayMarkPrice.takeIf { it.isFinite() && it > 0.0 }
                  ?: prevDayPriceBySymbol[quote.market.id]
                  ?: 0.0
              if (prev > 0.0) prevDayPriceBySymbol[quote.market.id] = prev
              val changePct =
                if (mark > 0.0 && prev > 0.0) ((mark - prev) / prev) * 100.0
                else quote.changePercent24h
              val openInterestUsd =
                stat.openInterest
                  .takeIf { it.isFinite() && it >= 0.0 }
                  ?.let { oi -> if (mark > 0.0) oi * mark else quote.openInterest }
                  ?: quote.openInterest
              quote.copy(
                markPrice = mark,
                changePercent24h = changePct,
                volume24h =
                  stat.dayVolumeUsd.takeIf { it.isFinite() && it >= 0.0 } ?: quote.volume24h,
                openInterest = openInterestUsd,
                fundingRateBps =
                  stat.currentFundingRate.takeIf { it.isFinite() }?.let { it * 100.0 }
                    ?: quote.fundingRateBps,
              )
            } else {
              val mid = midsBatch?.get(quote.market.id)?.takeIf { it.isFinite() && it > 0.0 }
              if (mid != null) {
                val prev = prevDayPriceBySymbol[quote.market.id] ?: 0.0
                val changePct =
                  if (prev > 0.0) ((mid - prev) / prev) * 100.0 else quote.changePercent24h
                quote.copy(markPrice = mid, changePercent24h = changePct)
              } else {
                quote
              }
            }
          }
        }
      },
    ) { scheduleFlush ->
      client.stream
        .subscribe(setOf(PhoenixSubscription.MarketStatsV2(), PhoenixSubscription.AllMids))
        .collect { event ->
          when (event) {
            is PhoenixStreamEvent.Connected -> {
              recovery.markRecovered()
              store.backfill(::fetchLiveMarkets)
            }
            is PhoenixStreamEvent.Message ->
              when (val data = event.data) {
                is PhoenixStreamData.MarketStatsV2 -> {
                  data.stats.forEach { pendingStats[it.symbol] = it }
                  scheduleFlush()
                }
                is PhoenixStreamData.AllMids -> {
                  pendingMids.putAll(data.mids)
                  scheduleFlush()
                }
                is PhoenixStreamData.Malformed ->
                  recovery.recoverIfDue { store.refresh(::fetchLiveMarkets) }
                else -> Unit
              }
            is PhoenixStreamEvent.Rejected -> store.markStale(event.reason)
            is PhoenixStreamEvent.Disconnected -> store.markDisconnected(event.reason)
          }
        }
    }
  }

  override suspend fun toggleFavorite(marketAddress: String) = store.toggleFavorite(marketAddress)

  private suspend fun fetchLiveMarkets(): List<CachedPhoenixMarket> = coroutineScope {
    val snapDef = async { client.api.getExchangeSnapshot() }
    val statsDef = async {
      runSuspendCatching { client.api.getLatestMarketsStats().markets }.getOrDefault(emptyList())
    }
    val snap = snapDef.await()
    exchangeStore.updateFromSnapshot(snap)
    val statsBySymbol = statsDef.await().associateBy { it.symbol.uppercase() }

    snap.markets
      .filter { !it.marketStatus.equals("closed", ignoreCase = true) }
      .map { market ->
        val stats = statsBySymbol[market.symbol.uppercase()]
        val quote = PhoenixMappers.toQuote(market, stats)
        CachedPhoenixMarket(
          id = market.symbol,
          symbol = quote.market.symbol,
          displayName = quote.market.displayName,
          category = quote.market.category,
          tickSize = market.tickSize,
          baseLotsDecimals = market.baseLotsDecimals,
          maxLeverage = market.maxLeverage,
          isolatedOnly = market.isolatedOnly,
          markPrice = quote.markPrice,
          prevDayMarkPrice = stats?.prevDayMarkPrice ?: 0.0,
          changePercent24h = quote.changePercent24h,
          volume24h = quote.volume24h,
          openInterest = quote.openInterest,
          fundingRateBps = quote.fundingRateBps,
        )
      }
      .sortedByDescending { it.volume24h }
  }

  private companion object {
    val DEFAULT_WATCHLIST = setOf("SOL", "BTC", "ETH")
    val CacheJson = Json { ignoreUnknownKeys = true }
  }
}
