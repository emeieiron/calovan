package xyz.mcxross.flare.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.CandleEntity
import xyz.mcxross.flare.store.MarketCacheDao
import xyz.mcxross.flare.store.MarketEntity
import xyz.mcxross.flare.testing.AcceptingOrderRules
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind

class CachedMarketCatalogTest {
  @Test
  fun cachesLiveSnapshotFallsBackToStaleOnFailureAndTogglesFavorites() = runTest {
    val preferences = AppPreferences(MemoryPreferences())
    val dao = InMemoryMarketCacheDao()
    var clock = 1_000L
    val store = newStore(preferences, dao) { clock }

    val live =
      listOf(
        quote("sol", "SOL", MarketKind.PERP, 120.0),
        quote("btc", "BTC", MarketKind.PERP, 80_000.0),
        quote("hype-spot", "HYPE", MarketKind.SPOT, 30.0),
      )

    store.refresh { live }

    val loaded = store.catalog.value
    assertFalse(loaded.loading)
    assertFalse(loaded.stale)
    assertNull(loaded.error)
    assertEquals(1_000L, loaded.updatedAtMs)
    assertEquals(setOf("btc", "hype-spot"), preferences.favoriteMarkets.first())
    assertEquals(listOf("btc", "hype-spot", "sol"), loaded.quotes.map { it.market.id })

    store.toggleFavorite("sol")
    assertEquals(listOf("btc", "hype-spot", "sol"), store.catalog.value.quotes.map { it.market.id })
    store.toggleFavorite("btc")
    assertEquals(listOf("hype-spot", "sol", "btc"), store.catalog.value.quotes.map { it.market.id })

    val offline = newStore(preferences, dao) { clock }
    offline.refresh { error("Network unavailable") }
    val stale = offline.catalog.value
    assertTrue(stale.stale)
    assertNull(stale.error)
    assertEquals(3, stale.quotes.size)
  }

  @Test
  fun backfillSkipsFreshSnapshotsAndRefreshesStaleOnes() = runTest {
    val preferences = AppPreferences(MemoryPreferences())
    val dao = InMemoryMarketCacheDao()
    var clock = 10_000L
    var fetches = 0
    val store = newStore(preferences, dao) { clock }

    val items = listOf(quote("btc", "BTC", MarketKind.PERP, 80_000.0))
    store.refresh {
      fetches += 1
      items
    }
    assertEquals(1, fetches)

    clock = 24_999L
    store.backfill {
      fetches += 1
      items
    }
    assertEquals(1, fetches)

    clock = 25_000L
    store.backfill {
      fetches += 1
      items
    }
    assertEquals(2, fetches)
  }

  @Test
  fun updateQuotesPreservesUntouchedQuoteReferencesAndReplaceMarketsIsAtomic() = runTest {
    val preferences = AppPreferences(MemoryPreferences())
    val dao = InMemoryMarketCacheDao()
    val store = newStore(preferences, dao) { 1_000L }

    store.refresh {
      listOf(
        quote("btc", "BTC", MarketKind.PERP, 80_000.0),
        quote("sol", "SOL", MarketKind.PERP, 120.0),
      )
    }
    assertEquals(1, dao.replaceCalls)

    val beforeQuotes = store.catalog.value.quotes
    val solBefore = beforeQuotes.first { it.market.id == "sol" }

    // Changing only BTC keeps SOL's exact object identity for Compose strong skipping.
    store.updateQuotes(updatedAtMs = 2_000L) { q ->
      if (q.market.id == "btc") q.copy(markPrice = 81_000.0) else q
    }
    val afterBtcUpdate = store.catalog.value
    assertEquals(2_000L, afterBtcUpdate.updatedAtMs)
    assertSame(solBefore, afterBtcUpdate.quotes.first { it.market.id == "sol" })

    // No-op transform when not stale keeps existing catalog instance unchanged.
    store.updateQuotes(updatedAtMs = 3_000L) { it }
    assertSame(afterBtcUpdate, store.catalog.value)
  }

  private fun newStore(
    preferences: AppPreferences,
    dao: MarketCacheDao,
    nowMs: () -> Long,
  ): CachedMarketCatalog<MarketQuote> =
    CachedMarketCatalog(
      preferences = preferences,
      cache = dao,
      defaultPerpWatchlist = setOf("BTC"),
      isDefaultSpotFavorite = { it.symbol == "HYPE" && it.quoteAsset == null },
      encodeRow = { quote, updatedAtMs ->
        MarketEntity(
          quote.market.id,
          "${quote.market.id}|${quote.market.symbol}|${quote.market.kind}|${quote.markPrice}",
          updatedAtMs,
        )
      },
      decodeRow = { row ->
        val parts = row.payloadJson.split('|')
        quote(parts[0], parts[1], MarketKind.valueOf(parts[2]), parts[3].toDouble())
      },
      toQuote = { it },
      nowMs = nowMs,
    )

  private fun quote(id: String, symbol: String, kind: MarketKind, price: Double): MarketQuote =
    MarketQuote(
      market =
        Market(
          id = id,
          symbol = symbol,
          displayName = "$symbol/USD",
          kind = kind,
          category = "crypto",
          priceDecimals = 2,
          sizeDecimals = 4,
          maxLeverage = 20,
          isolatedOnly = false,
          rules = AcceptingOrderRules,
        ),
      markPrice = price,
      changePercent24h = 0.0,
      volume24h = 1_000.0,
      openInterest = 1_000.0,
    )

  private class InMemoryMarketCacheDao : MarketCacheDao {
    private val storedMarkets = MutableStateFlow<List<MarketEntity>>(emptyList())
    var replaceCalls = 0
      private set

    override suspend fun replaceMarkets(markets: List<MarketEntity>) {
      replaceCalls += 1
      super.replaceMarkets(markets)
    }

    override suspend fun markets(): List<MarketEntity> = storedMarkets.value

    override suspend fun upsertMarkets(markets: List<MarketEntity>) {
      val byId = storedMarkets.value.associateByTo(linkedMapOf()) { it.marketAddress }
      markets.forEach { byId[it.marketAddress] = it }
      storedMarkets.value = byId.values.sortedBy { it.marketAddress }
    }

    override suspend fun clearMarkets() {
      storedMarkets.value = emptyList()
    }

    override suspend fun candles(
      market: String,
      interval: String,
      startTimeMs: Long,
      endTimeMs: Long,
    ): List<CandleEntity> = emptyList()

    override suspend fun upsertCandles(candles: List<CandleEntity>) {}

    override suspend fun deleteCandlesBefore(cutoffMs: Long) {}

    override suspend fun clearCandles() {}
  }
}
