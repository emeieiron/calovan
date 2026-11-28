package xyz.mcxross.flare.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.testing.AcceptingOrderRules
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind

class PriceAlertMonitorTest {
  @Test
  fun triggersAboveAndBelowAlertsOnceAndNotifiesRoomWhenEnabled() = runTest {
    val dao = FakePriceAlertDao()
    val market =
      Market(
        id = "SOL-PERP",
        symbol = "SOL",
        displayName = "SOL-USD",
        kind = MarketKind.PERP,
        category = "crypto",
        priceDecimals = 2,
        sizeDecimals = 2,
        maxLeverage = 20,
        isolatedOnly = false,
        rules = AcceptingOrderRules,
      )
    val catalog = MutableStateFlow(MarketCatalog(loading = false, quotes = emptyList()))
    val markets =
      object : MarketsRepository {
        override val catalog: StateFlow<MarketCatalog> = catalog.asStateFlow()

        override suspend fun refresh() = Unit

        override suspend fun connectLive() = Unit

        override suspend fun toggleFavorite(marketAddress: String) = Unit
      }
    val notifications = mutableListOf<Triple<String, String, String>>()
    val roomHits = mutableListOf<Triple<String, Double, String>>()
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(id: String, title: String, body: String) {
              notifications += Triple(id, title, body)
            }
          },
        onRoomAlertHit = { symbol, price, dir -> roomHits += Triple(symbol, price, dir) },
      )

    assertTrue(shouldTriggerPriceAlert("ABOVE", 105.0, 105.5))
    assertFalse(shouldTriggerPriceAlert("ABOVE", 105.0, 104.5))
    assertTrue(shouldTriggerPriceAlert("BELOW", 95.0, 94.9))

    val alert =
      monitor.createAlert(
        marketId = "SOL-PERP",
        symbol = "SOL",
        targetPrice = 110.0,
        currentMarkPrice = 100.0,
        notifyRoom = true,
        roomId = "ABCDEF",
      )
    assertEquals("ABOVE", alert.direction)

    // Tick below target -> nothing fires.
    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 105.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )
    assertTrue(notifications.isEmpty())
    assertNull(monitor.latestBanner.value)

    // Tick crosses target -> fires once, marks disabled in DAO, notifies room.
    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 111.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )
    assertEquals(1, notifications.size)
    assertEquals(1, roomHits.size)
    assertEquals("above", roomHits.single().third)
    assertNotNull(monitor.latestBanner.value)
    assertTrue(dao.activeAlerts().isEmpty())

    // Duplicate tick does not re-fire.
    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 112.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )
    assertEquals(1, notifications.size)
  }

  private class FakePriceAlertDao : PriceAlertDao {
    private val rows = MutableStateFlow<List<PriceAlertEntity>>(emptyList())

    override fun observeAll(): Flow<List<PriceAlertEntity>> = rows

    override fun observeForMarket(marketId: String): Flow<List<PriceAlertEntity>> =
      rows.map { list ->
        list.filter { it.marketId == marketId }
      }

    override suspend fun activeAlerts(): List<PriceAlertEntity> = rows.value.filter { it.enabled }

    override suspend fun upsert(alert: PriceAlertEntity) {
      rows.value = rows.value.filterNot { it.id == alert.id } + alert
    }

    override suspend fun markTriggered(id: String, triggeredAtMs: Long) {
      rows.value =
        rows.value.map {
          if (it.id == id) it.copy(enabled = false, triggeredAtMs = triggeredAtMs) else it
        }
    }

    override suspend fun delete(id: String) {
      rows.value = rows.value.filterNot { it.id == id }
    }
  }
}
