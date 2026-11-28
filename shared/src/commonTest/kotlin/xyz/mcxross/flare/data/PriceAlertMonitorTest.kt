package xyz.mcxross.flare.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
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
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PriceAlertDao
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.testing.AcceptingOrderRules
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.VenueExplorer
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
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) {
              notifications += Triple(id, title, body)
            }
          },
        onRoomAlertHit = { symbol, price, dir -> roomHits += Triple(symbol, price, dir) },
      )

    assertTrue(shouldTriggerPriceAlert("ABOVE", 105.0, 105.5))
    assertFalse(shouldTriggerPriceAlert("ABOVE", 105.0, 104.5))
    assertTrue(shouldTriggerPriceAlert("BELOW", 95.0, 94.9))

    val alert =
      (monitor.createAlert(
          marketId = "SOL-PERP",
          symbol = "SOL",
          targetPrice = 110.0,
          currentMarkPrice = 100.0,
          notifyRoom = true,
          roomId = "ABCDEF",
        ) as CreatePriceAlertResult.Created)
        .alert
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

  @Test
  fun skipsDuplicateNotificationWhenAlreadyDeliveredInBackground() = runTest {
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
    val markets =
      object : MarketsRepository {
        override val catalog: StateFlow<MarketCatalog> =
          MutableStateFlow(MarketCatalog(loading = false, quotes = emptyList())).asStateFlow()

        override suspend fun refresh() = Unit

        override suspend fun connectLive() = Unit

        override suspend fun toggleFavorite(marketAddress: String) = Unit
      }
    val notifications = mutableListOf<Triple<String, String, String>>()
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) {
              notifications += Triple(id, title, body)
            }

            override fun wasDelivered(id: String): Boolean = true
          },
        venueDisplayName = "Jupiter",
      )

    monitor.createAlert(
      marketId = "SOL-PERP",
      symbol = "SOL",
      targetPrice = 70.87,
      currentMarkPrice = 70.0,
      notifyRoom = false,
      roomId = null,
    )
    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 71.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )

    assertTrue(notifications.isEmpty())
    assertTrue(dao.activeAlerts().isEmpty())
    assertNotNull(monitor.latestBanner.value)
  }

  @Test
  fun syncsRemoteAlertsOnCreateDeleteAndTriggerAndSendsExpectedWorkerPayloads() = runTest {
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
    val markets =
      object : MarketsRepository {
        override val catalog: StateFlow<MarketCatalog> =
          MutableStateFlow(MarketCatalog(loading = false, quotes = emptyList())).asStateFlow()

        override suspend fun refresh() = Unit

        override suspend fun connectLive() = Unit

        override suspend fun toggleFavorite(marketAddress: String) = Unit
      }
    val synced = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    val fakeRemote =
      object : PriceAlertRemoteSync {
        override suspend fun syncAlert(alert: PriceAlertEntity): RemoteAlertSyncResult {
          synced += alert.id
          return RemoteAlertSyncResult.Accepted()
        }

        override suspend fun deleteAlert(alertId: String) {
          deleted += alertId
        }

        override suspend fun syncAll(
          alerts: List<PriceAlertEntity>,
          fcmToken: String,
        ): AlertPolicyLimits? = null
      }
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) = Unit
          },
        remoteSync = fakeRemote,
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    val created =
      (monitor.createAlert(
          marketId = "SOL-PERP",
          symbol = "SOL",
          targetPrice = 150.0,
          currentMarkPrice = 140.0,
          notifyRoom = false,
          roomId = null,
        ) as CreatePriceAlertResult.Created)
        .alert
    advanceUntilIdle()
    assertEquals(listOf(created.id), synced)

    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 151.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )
    advanceUntilIdle()
    assertEquals(listOf(created.id), deleted)

    val second =
      (monitor.createAlert(
          marketId = "SOL-PERP",
          symbol = "SOL",
          targetPrice = 130.0,
          currentMarkPrice = 140.0,
          notifyRoom = false,
          roomId = null,
        ) as CreatePriceAlertResult.Created)
        .alert
    advanceUntilIdle()
    monitor.deleteAlert(second.id)
    advanceUntilIdle()
    assertEquals(listOf(created.id, second.id), deleted)

    // Verify WorkerPriceAlertRemoteSync HTTP payloads and X-Flare-Device-Secret header.
    val captured = mutableListOf<Triple<HttpMethod, String, String?>>()
    val client =
      HttpClient(
        MockEngine { request ->
          val bodyText =
            (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString()
          captured += Triple(request.method, request.url.toString(), bodyText)
          assertTrue(
            (request.headers[WorkerPriceAlertRemoteSync.DEVICE_SECRET_HEADER]?.length ?: 0) >= 16,
          )
          respond(
            content = """{"ok":true}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        },
      ) {
        install(ContentNegotiation) {
          json(
            Json {
              ignoreUnknownKeys = true
              explicitNulls = false
            },
          )
        }
      }
    val tokenState = MutableStateFlow<String?>("fcm-token-1234567890")
    val tokenProvider =
      object : PushTokenProvider {
        override val token: StateFlow<String?> = tokenState.asStateFlow()

        override suspend fun refreshToken(): String? = tokenState.value
      }
    val remoteSync =
      WorkerPriceAlertRemoteSync(
        http = client,
        runtime = FlareRuntimeConfig(roomBaseUrl = "https://live.mcxross.xyz"),
        venue =
          VenueDescriptor(
            id = "jupiter",
            displayName = "Jupiter",
            network = Network.MAINNET,
            chain = VenueChain(name = "Solana", feeToken = "SOL", feeTokenDecimals = 9),
            capabilities =
              VenueCapabilities(
                spot = false,
                twap = false,
                subaccounts = false,
                inAppDeposit = false,
              ),
            explorer =
              VenueExplorer(
                name = "Solscan",
                transactionUrlTemplate = "https://example.com/{reference}",
              ),
          ),
        preferences = AppPreferences(InMemoryPreferences()),
        tokenProvider = tokenProvider,
      )

    remoteSync.syncAlert(created)
    remoteSync.deleteAlert(created.id)
    remoteSync.syncAll(listOf(created), "fcm-token-1234567890")

    assertEquals(3, captured.size)
    assertEquals(HttpMethod.Post, captured[0].first)
    assertTrue(captured[0].second.endsWith("/alerts/v1/register"))
    val registerJson = Json.parseToJsonElement(captured[0].third!!).jsonObject
    assertEquals("jupiter", registerJson["venue"]?.jsonPrimitive?.content)
    assertEquals("fcm-token-1234567890", registerJson["fcmToken"]?.jsonPrimitive?.content)
    assertEquals(created.id, registerJson["alertId"]?.jsonPrimitive?.content)

    assertEquals(HttpMethod.Delete, captured[1].first)
    assertTrue(captured[1].second.contains("/alerts/v1/${created.id}?deviceId="))

    assertEquals(HttpMethod.Post, captured[2].first)
    assertTrue(captured[2].second.endsWith("/alerts/v1/sync"))
    val syncJson = Json.parseToJsonElement(captured[2].third!!).jsonObject
    assertEquals(1, syncJson["alerts"]?.jsonArray?.size)
  }

  @Test
  fun enforcesConfigurableActiveAlertLimitNearDuplicateAndServerRollback() = runTest {
    val dao = FakePriceAlertDao()
    val markets =
      object : MarketsRepository {
        override val catalog: StateFlow<MarketCatalog> =
          MutableStateFlow(MarketCatalog(loading = false, quotes = emptyList())).asStateFlow()

        override suspend fun refresh() = Unit

        override suspend fun connectLive() = Unit

        override suspend fun toggleFavorite(marketAddress: String) = Unit
      }
    val prefs = AppPreferences(InMemoryPreferences())
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) = Unit
          },
        preferences = prefs,
        initialLimits = AlertPolicyLimits(maxActiveAlerts = 4, duplicateToleranceBps = 10),
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    // Create 4 alerts across markets.
    val first =
      (monitor.createAlert("SOL-PERP", "SOL", 100.0, 90.0, false, null)
          as CreatePriceAlertResult.Created)
        .alert
    assertTrue(
      monitor.createAlert("SOL-PERP", "SOL", 120.0, 90.0, false, null)
        is CreatePriceAlertResult.Created,
    )
    // Near duplicate within 10 bps of 100.0 (100.05) is rejected locally.
    assertTrue(
      monitor.createAlert("SOL-PERP", "SOL", 100.05, 90.0, false, null)
        is CreatePriceAlertResult.Duplicate,
    )
    assertTrue(
      monitor.createAlert("ETH-PERP", "ETH", 2000.0, 1800.0, false, null)
        is CreatePriceAlertResult.Created,
    )
    assertTrue(
      monitor.createAlert("BTC-PERP", "BTC", 70000.0, 65000.0, false, null)
        is CreatePriceAlertResult.Created,
    )

    // 5th alert is blocked cleanly across markets.
    val blocked = monitor.createAlert("ZEC-PERP", "ZEC", 800.0, 750.0, false, null)
    assertTrue(blocked is CreatePriceAlertResult.LimitReached)
    assertEquals(4, blocked.maxActiveAlerts)
    assertEquals(4, dao.activeAlerts().size)

    // Deleting one frees a slot.
    monitor.deleteAlert(first.id)
    assertTrue(
      monitor.createAlert("ZEC-PERP", "ZEC", 800.0, 750.0, false, null)
        is CreatePriceAlertResult.Created,
    )

    // Verify dynamic fetchLimits() & server 429 ALERT_LIMIT_REACHED rollback with MockEngine.
    val client =
      HttpClient(
        MockEngine { request ->
          when {
            request.url.encodedPath.endsWith("/config") ->
              respond(
                content =
                  """{"maxActiveAlerts":4,"maxCreatesPerHour":20,"maxPushesPerHour":12,"duplicateToleranceBps":10}""",
                status = HttpStatusCode.OK,
                headers =
                  headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
              )
            request.url.encodedPath.endsWith("/register") ->
              respond(
                content =
                  """{"code":"ALERT_LIMIT_REACHED","maxActiveAlerts":2,"message":"You can keep up to 2 active alerts at a time."}""",
                status = HttpStatusCode.TooManyRequests,
                headers =
                  headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
              )
            else ->
              respond(
                content = """{"ok":true}""",
                status = HttpStatusCode.OK,
                headers =
                  headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
              )
          }
        },
      ) {
        install(ContentNegotiation) {
          json(
            Json {
              ignoreUnknownKeys = true
              explicitNulls = false
            },
          )
        }
      }
    val remoteSync =
      WorkerPriceAlertRemoteSync(
        http = client,
        runtime = FlareRuntimeConfig(roomBaseUrl = "https://live.mcxross.xyz"),
        venue =
          VenueDescriptor(
            id = "jupiter",
            displayName = "Jupiter",
            network = Network.MAINNET,
            chain = VenueChain(name = "Solana", feeToken = "SOL", feeTokenDecimals = 9),
            capabilities =
              VenueCapabilities(
                spot = false,
                twap = false,
                subaccounts = false,
                inAppDeposit = false,
              ),
            explorer =
              VenueExplorer(
                name = "Solscan",
                transactionUrlTemplate = "https://example.com/{reference}",
              ),
          ),
        preferences = prefs,
        tokenProvider =
          object : PushTokenProvider {
            override val token: StateFlow<String?> =
              MutableStateFlow<String?>("fcm-token-1234567890").asStateFlow()

            override suspend fun refreshToken(): String? = "fcm-token-1234567890"
          },
      )
    val serverDao = FakePriceAlertDao()
    val serverMonitor =
      PriceAlertMonitor(
        alerts = serverDao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) = Unit
          },
        remoteSync = remoteSync,
        preferences = prefs,
        initialLimits = AlertPolicyLimits(maxActiveAlerts = 4),
        dispatcher = StandardTestDispatcher(testScheduler),
      )
    serverMonitor.refreshLimits()
    assertEquals(4, serverMonitor.limits.value.maxActiveAlerts)
    assertEquals(4, prefs.cachedMaxActiveAlerts())

    val serverRejected = serverMonitor.createAlert("SOL-PERP", "SOL", 99.0, 90.0, false, null)
    assertTrue(serverRejected is CreatePriceAlertResult.LimitReached)
    assertEquals(2, serverRejected.maxActiveAlerts)
    assertEquals(2, serverMonitor.limits.value.maxActiveAlerts)
    assertEquals(2, prefs.cachedMaxActiveAlerts())
    assertTrue(serverDao.activeAlerts().isEmpty())
  }

  @Test
  fun cachesAssetIconOnCreateAndForwardsMetadataOnTrigger() = runTest {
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
    val markets =
      object : MarketsRepository {
        override val catalog: StateFlow<MarketCatalog> =
          MutableStateFlow(MarketCatalog(loading = false, quotes = emptyList())).asStateFlow()

        override suspend fun refresh() = Unit

        override suspend fun connectLive() = Unit

        override suspend fun toggleFavorite(marketAddress: String) = Unit
      }
    val solMeta =
      AssetMetadata(
        symbol = "SOL",
        name = "Solana",
        kind = "crypto",
        iconUrl = "https://flare.mcxross.xyz/assets/sol.svg",
        sha256 = "d2705580344ee8561cd3be3d6cd484368e0f70a86455faeb4167976dc960ab04",
      )
    val assetCatalog =
      object : AssetCatalogRepository {
        override val assets: StateFlow<Map<String, AssetMetadata>> =
          MutableStateFlow(mapOf("SOL" to solMeta)).asStateFlow()

        override suspend fun refresh() = Unit
      }
    val cachedIcons = mutableMapOf<String, Pair<String, String?>>()
    var capturedSymbol: String? = null
    var capturedIconUrl: String? = null
    var capturedSha256: String? = null
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = markets,
        notifier =
          object : PlatformNotifier {
            override fun notifyPriceAlert(
              id: String,
              title: String,
              body: String,
              symbol: String?,
              iconUrl: String?,
              iconSha256: String?,
            ) {
              capturedSymbol = symbol
              capturedIconUrl = iconUrl
              capturedSha256 = iconSha256
            }

            override fun cacheAssetIcons(icons: Map<String, Pair<String, String?>>) {
              cachedIcons.putAll(icons)
            }
          },
        assetCatalog = assetCatalog,
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    monitor.createAlert(
      marketId = "SOL-PERP",
      symbol = "SOL",
      targetPrice = 150.0,
      currentMarkPrice = 140.0,
      notifyRoom = false,
      roomId = null,
    )
    assertEquals(solMeta.iconUrl, cachedIcons["SOL"]?.first)
    assertEquals(solMeta.sha256, cachedIcons["SOL"]?.second)

    monitor.evaluateQuotes(
      listOf(
        MarketQuote(
          market,
          markPrice = 151.0,
          changePercent24h = 0.0,
          volume24h = 0.0,
          openInterest = 0.0,
        ),
      ),
    )
    assertEquals("SOL", capturedSymbol)
    assertEquals(solMeta.iconUrl, capturedIconUrl)
    assertEquals(solMeta.sha256, capturedSha256)
  }

  private class InMemoryPreferences : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(
      transform: suspend (t: Preferences) -> Preferences,
    ): Preferences = state.updateAndGet { current -> transform(current) }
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
