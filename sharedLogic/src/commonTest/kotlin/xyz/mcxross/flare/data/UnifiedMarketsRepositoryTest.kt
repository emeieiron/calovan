package xyz.mcxross.flare.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.testing.MemoryPreferences
import xyz.mcxross.flare.testing.testMarket
import xyz.mcxross.flare.testing.testQuote
import xyz.mcxross.flare.venue.model.MarketKind

class UnifiedMarketsRepositoryTest {
  private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
  }

  @Test
  fun refreshesEdgeSnapshotSupportsEtagAndPersistsCacheForColdStart() = runTest {
    val prefs = AppStatePreferences(MemoryPreferences())
    val etagsSent = mutableListOf<String?>()
    val snapshot = sampleSnapshot(btcPrice = 92_000.0)
    val encoded = json.encodeToString(UnifiedMarketsSnapshotDto.serializer(), snapshot)
    val http =
      HttpClient(
        MockEngine { request ->
          val sentEtag = request.headers[HttpHeaders.IfNoneMatch]
          etagsSent += sentEtag
          if (sentEtag == "\"v1\"") {
            respond("", HttpStatusCode.NotModified)
          } else {
            respond(
              content = encoded,
              status = HttpStatusCode.OK,
              headers =
                headersOf(
                  HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                  HttpHeaders.ETag to listOf("\"v1\""),
                ),
            )
          }
        },
      )
    val client = UnifiedMarketsClient(http, http, "https://markets.mcxross.xyz")
    val repo = UnifiedMarketsRepository(client, prefs)
    try {
      repo.refresh()
      val loaded = repo.catalog.first { !it.loading && !it.stale && it.markets.isNotEmpty() }
      assertFalse(loaded.stale)
      assertNull(loaded.error)
      assertEquals(1, loaded.markets.size)
      assertEquals(92_000.0, loaded.markets.single().markPrice)

      // Second refresh sends ETag and accepts 304 without dropping markets.
      repo.refresh()
      assertEquals(listOf(null, "\"v1\""), etagsSent)
      assertEquals(92_000.0, repo.catalog.value.markets.single().markPrice)

      // Cold-start hydration reads the cached snapshot even when the edge is offline.
      prefs.cachedMarketsSnapshotJson.first { !it.isNullOrBlank() }
      val offlineHttp = HttpClient(MockEngine { respondError(HttpStatusCode.ServiceUnavailable) })
      val coldRepo =
        UnifiedMarketsRepository(
          UnifiedMarketsClient(offlineHttp, offlineHttp, "https://markets.mcxross.xyz"),
          prefs,
        )
      try {
        val hydrated = coldRepo.catalog.first { it.markets.isNotEmpty() }
        assertEquals("perp:BTC", hydrated.markets.single().canonicalId)
        assertEquals(92_000.0, hydrated.markets.single().markPrice)
      } finally {
        coldRepo.close()
      }
    } finally {
      repo.close()
    }
  }

  @Test
  fun fallsBackToLocalVenueSnapshotsWhenEdgeFailsAndMergesSupplements() = runTest {
    val prefs = AppStatePreferences(MemoryPreferences())
    val failingHttp = HttpClient(MockEngine { respondError(HttpStatusCode.BadGateway) })
    val solMarket = testMarket(symbol = "SOL", id = "SOL-PERP", displayName = "SOL-PERP")
    val repo =
      UnifiedMarketsRepository(
        client = UnifiedMarketsClient(failingHttp, failingHttp, "https://markets.mcxross.xyz"),
        appStatePreferences = prefs,
        fallbackVenueSnapshots = {
          mapOf("jupiter" to listOf(testQuote(solMarket, markPrice = 185.5, volume24h = 10_000.0)))
        },
      )
    try {
      repo.refresh()
      val cat = repo.catalog.first { !it.stale && it.markets.isNotEmpty() }
      assertFalse(cat.stale)
      assertNull(cat.error)
      val sol = cat.marketForVenueListing("jupiter", "SOL-PERP")
      assertEquals("SOL", sol?.symbol)
      assertEquals(185.5, sol?.markPrice)

      // Live local supplementation merges a second venue listing onto the same canonical market.
      val hlSol = testMarket(symbol = "SOL", id = "SOL", displayName = "SOL/USD")
      repo.supplementVenueQuotes("hyperliquid", listOf(testQuote(hlSol, markPrice = 186.0)))
      val merged = repo.catalog.first { it.marketForVenueListing("hyperliquid", "SOL") != null }
      val canonical = merged.marketForVenueListing("jupiter", "SOL-PERP")!!
      assertTrue(canonical.hasMultipleVenues())
      assertEquals(setOf("jupiter", "hyperliquid"), canonical.venueIds().toSet())
    } finally {
      repo.close()
    }
  }

  @Test
  fun togglesCanonicalFavoritesAndRespectsEnabledVenues() = runTest {
    val prefs = AppStatePreferences(MemoryPreferences())
    val snapshot = sampleSnapshot(btcPrice = 90_000.0)
    val encoded = json.encodeToString(UnifiedMarketsSnapshotDto.serializer(), snapshot)
    val http =
      HttpClient(
        MockEngine {
          respond(
            encoded,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
          )
        },
      )
    val repo =
      UnifiedMarketsRepository(
        UnifiedMarketsClient(http, http, "https://markets.mcxross.xyz"),
        prefs,
      )
    try {
      repo.refresh()
      val initial = repo.catalog.first { it.markets.isNotEmpty() }
      val initialFav = initial.marketByCanonicalId("perp:BTC")!!.favorite
      repo.toggleFavorite("perp:BTC")
      val toggled =
        repo.catalog.first { it.marketByCanonicalId("perp:BTC")?.favorite != initialFav }
      assertEquals(!initialFav, toggled.marketByCanonicalId("perp:BTC")!!.favorite)

      // Disabling hyperliquid filters out its exclusive market cleanly.
      prefs.setVenueEnabled("hyperliquid", enabled = false)
      val filtered = repo.catalog.first { it.markets.isEmpty() }
      assertTrue(filtered.markets.isEmpty())
    } finally {
      repo.close()
    }
  }

  @Test
  fun supplementsEnabledVenueMissingFromEdgeSnapshotAndMigratesCatalogVersion() = runTest {
    val storage = MemoryPreferences()
    // Simulate legacy persisted enabled venues before Phoenix existed.
    storage.updateData { prefs ->
      prefs.toMutablePreferences().apply {
        this[androidx.datastore.preferences.core.stringPreferencesKey("enabled_venue_ids")] =
          "decibel,hyperliquid,jupiter"
      }
    }
    val prefs = AppStatePreferences(storage)
    assertTrue("phoenix" in prefs.values.first().enabledVenueIds)

    val snapshot = sampleSnapshot(btcPrice = 91_000.0)
    val encoded = json.encodeToString(UnifiedMarketsSnapshotDto.serializer(), snapshot)
    val http =
      HttpClient(
        MockEngine {
          respond(
            encoded,
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
          )
        },
      )
    val phoenixBtc = testMarket(symbol = "BTC", id = "BTC-PERP", displayName = "BTC/USD")
    val repo =
      UnifiedMarketsRepository(
        client = UnifiedMarketsClient(http, http, "https://markets.mcxross.xyz"),
        appStatePreferences = prefs,
        fallbackVenueSnapshots = {
          mapOf("phoenix" to listOf(testQuote(phoenixBtc, markPrice = 91_050.0, volume24h = 5e6)))
        },
      )
    try {
      repo.refresh()
      val merged = repo.catalog.first { it.marketForVenueListing("phoenix", "BTC-PERP") != null }
      val canonical = merged.marketByCanonicalId("perp:BTC")!!
      assertEquals(setOf("hyperliquid", "phoenix"), canonical.venueIds().toSet())

      // Respects user explicitly disabling Phoenix once migrated.
      prefs.setVenueEnabled("phoenix", enabled = false)
      assertFalse("phoenix" in prefs.values.first().enabledVenueIds)
      val withoutPhoenix =
        repo.catalog.first { it.marketForVenueListing("phoenix", "BTC-PERP") == null }
      assertNull(withoutPhoenix.marketForVenueListing("phoenix", "BTC-PERP"))
    } finally {
      repo.close()
    }
  }

  private fun sampleSnapshot(btcPrice: Double): UnifiedMarketsSnapshotDto =
    UnifiedMarketsSnapshotDto(
      generatedAtMs = 1_700_000_000_000L,
      venueHealth =
        mapOf(
          "hyperliquid" to VenueFeedHealth("hyperliquid", status = "healthy", marketCount = 1),
        ),
      markets =
        listOf(
          CanonicalMarket(
            canonicalId = "perp:BTC",
            symbol = "BTC",
            displayName = "BTC-USD",
            kind = MarketKind.PERP,
            referenceVenue = "hyperliquid",
            markPrice = btcPrice,
            changePercent24h = 2.5,
            totalVolume24h = 1_000_000.0,
            bestMaxLeverage = 50,
            listings =
              listOf(
                VenueListing(
                  venueId = "hyperliquid",
                  marketId = "BTC",
                  displayName = "BTC/USD",
                  symbol = "BTC",
                  kind = MarketKind.PERP,
                  markPrice = btcPrice,
                  maxLeverage = 50,
                ),
              ),
          ),
        ),
    )
}
