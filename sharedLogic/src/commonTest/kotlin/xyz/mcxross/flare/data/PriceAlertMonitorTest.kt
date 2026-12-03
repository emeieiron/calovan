package xyz.mcxross.flare.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import xyz.mcxross.flare.BareCapabilities
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.design.PlatformNotifier
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.testVenue
import xyz.mcxross.flare.testing.FakeAssetCatalogRepository
import xyz.mcxross.flare.testing.FakeMarketsRepository
import xyz.mcxross.flare.testing.MemoryPriceAlertDao
import xyz.mcxross.flare.testing.memoryAppPreferences
import xyz.mcxross.flare.testing.testMarket
import xyz.mcxross.flare.testing.testQuote
import xyz.mcxross.flare.venue.VenueChain
import xyz.mcxross.flare.venue.VenueExplorer

class PriceAlertMonitorTest {
  private val solMarket = testMarket(symbol = "SOL", id = "SOL-PERP", displayName = "SOL-USD")

  @Test
  fun triggersAboveAndBelowAlertsOnceAndNotifiesRoomWhenEnabled() = runTest {
    val dao = MemoryPriceAlertDao()
    val notifier = RecordingNotifier()
    val roomHits = mutableListOf<Triple<String, Double, String>>()
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = FakeMarketsRepository(),
        notifier = notifier,
        onRoomAlertHit = { symbol, price, dir -> roomHits += Triple(symbol, price, dir) },
      )

    assertTrue(shouldTriggerPriceAlert("ABOVE", 105.0, 105.5))
    assertFalse(shouldTriggerPriceAlert("ABOVE", 105.0, 104.5))
    assertTrue(shouldTriggerPriceAlert("BELOW", 95.0, 94.9))

    val alert =
      (monitor.createAlert("SOL-PERP", "SOL", 110.0, 100.0, notifyRoom = true, roomId = "ABCDEF")
          as CreatePriceAlertResult.Created)
        .alert
    assertEquals("ABOVE", alert.direction)

    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 105.0)))
    assertTrue(notifier.sent.isEmpty())
    assertNull(monitor.latestBanner.value)

    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 111.0)))
    assertEquals(1, notifier.sent.size)
    assertEquals(1, roomHits.size)
    assertEquals("above", roomHits.single().third)
    assertNotNull(monitor.latestBanner.value)
    assertTrue(dao.activeAlerts().isEmpty())

    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 112.0)))
    assertEquals(1, notifier.sent.size)
  }

  @Test
  fun skipsDuplicateNotificationWhenAlreadyDeliveredInBackground() = runTest {
    val dao = MemoryPriceAlertDao()
    val notifier = RecordingNotifier(delivered = true)
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = FakeMarketsRepository(),
        notifier = notifier,
        venueDisplayName = "Jupiter",
      )

    monitor.createAlert("SOL-PERP", "SOL", 70.87, 70.0, notifyRoom = false, roomId = null)
    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 71.0)))

    assertTrue(notifier.sent.isEmpty())
    assertTrue(dao.activeAlerts().isEmpty())
    assertNotNull(monitor.latestBanner.value)
  }

  @Test
  fun syncsRemoteAlertsOnCreateDeleteAndTriggerAndSendsExpectedWorkerPayloads() = runTest {
    val dao = MemoryPriceAlertDao()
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
        markets = FakeMarketsRepository(),
        notifier = RecordingNotifier(),
        remoteSync = fakeRemote,
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    val created =
      (monitor.createAlert("SOL-PERP", "SOL", 150.0, 140.0, false, null)
          as CreatePriceAlertResult.Created)
        .alert
    advanceUntilIdle()
    assertEquals(listOf(created.id), synced)

    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 151.0)))
    advanceUntilIdle()
    assertEquals(listOf(created.id), deleted)

    val second =
      (monitor.createAlert("SOL-PERP", "SOL", 130.0, 140.0, false, null)
          as CreatePriceAlertResult.Created)
        .alert
    advanceUntilIdle()
    monitor.deleteAlert(second.id)
    advanceUntilIdle()
    assertEquals(listOf(created.id, second.id), deleted)

    val captured = mutableListOf<Triple<HttpMethod, String, String?>>()
    val client = mockJsonClient { request ->
      val bodyText = (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString()
      captured += Triple(request.method, request.url.toString(), bodyText)
      assertTrue(
        (request.headers[WorkerPriceAlertRemoteSync.DEVICE_SECRET_HEADER]?.length ?: 0) >= 16,
      )
      jsonOk("""{"ok":true}""")
    }
    val remoteSync = workerRemoteSync(client, memoryAppPreferences())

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
    assertEquals(
      1,
      Json.parseToJsonElement(captured[2].third!!).jsonObject["alerts"]?.jsonArray?.size,
    )
  }

  @Test
  fun enforcesConfigurableActiveAlertLimitNearDuplicateAndServerRollback() = runTest {
    val dao = MemoryPriceAlertDao()
    val prefs = memoryAppPreferences()
    val monitor =
      PriceAlertMonitor(
        alerts = dao,
        markets = FakeMarketsRepository(),
        notifier = RecordingNotifier(),
        preferences = prefs,
        initialLimits = AlertPolicyLimits(maxActiveAlerts = 4, duplicateToleranceBps = 10),
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    val first =
      (monitor.createAlert("SOL-PERP", "SOL", 100.0, 90.0, false, null)
          as CreatePriceAlertResult.Created)
        .alert
    assertTrue(
      monitor.createAlert("SOL-PERP", "SOL", 120.0, 90.0, false, null)
        is CreatePriceAlertResult.Created,
    )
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

    val blocked = monitor.createAlert("ZEC-PERP", "ZEC", 800.0, 750.0, false, null)
    assertTrue(blocked is CreatePriceAlertResult.LimitReached)
    assertEquals(4, blocked.maxActiveAlerts)
    assertEquals(4, dao.activeAlerts().size)

    monitor.deleteAlert(first.id)
    assertTrue(
      monitor.createAlert("ZEC-PERP", "ZEC", 800.0, 750.0, false, null)
        is CreatePriceAlertResult.Created,
    )

    val client = mockJsonClient { request ->
      when {
        request.url.encodedPath.endsWith("/config") ->
          jsonOk(
            """{"maxActiveAlerts":4,"maxCreatesPerHour":20,"maxPushesPerHour":12,"duplicateToleranceBps":10}""",
          )
        request.url.encodedPath.endsWith("/register") ->
          respond(
            content =
              """{"code":"ALERT_LIMIT_REACHED","maxActiveAlerts":2,"message":"You can keep up to 2 active alerts at a time."}""",
            status = HttpStatusCode.TooManyRequests,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        else -> jsonOk("""{"ok":true}""")
      }
    }
    val serverDao = MemoryPriceAlertDao()
    val serverMonitor =
      PriceAlertMonitor(
        alerts = serverDao,
        markets = FakeMarketsRepository(),
        notifier = RecordingNotifier(),
        remoteSync = workerRemoteSync(client, prefs),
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
    val solMeta =
      AssetMetadata(
        symbol = "SOL",
        name = "Solana",
        kind = "crypto",
        iconUrl = "https://flare.mcxross.xyz/assets/sol.svg",
        sha256 = "d2705580344ee8561cd3be3d6cd484368e0f70a86455faeb4167976dc960ab04",
      )
    val notifier = RecordingNotifier()
    val monitor =
      PriceAlertMonitor(
        alerts = MemoryPriceAlertDao(),
        markets = FakeMarketsRepository(),
        notifier = notifier,
        assetCatalog = FakeAssetCatalogRepository(mapOf("SOL" to solMeta)),
        dispatcher = StandardTestDispatcher(testScheduler),
      )

    monitor.createAlert("SOL-PERP", "SOL", 150.0, 140.0, false, null)
    assertEquals(solMeta.iconUrl, notifier.cachedIcons["SOL"]?.first)
    assertEquals(solMeta.sha256, notifier.cachedIcons["SOL"]?.second)

    monitor.evaluateQuotes(listOf(testQuote(solMarket, markPrice = 151.0)))
    assertEquals("SOL", notifier.lastSymbol)
    assertEquals(solMeta.iconUrl, notifier.lastIconUrl)
    assertEquals(solMeta.sha256, notifier.lastSha256)
  }

  private fun mockJsonClient(
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
  ): HttpClient =
    HttpClient(MockEngine { handler(it) }) {
      install(ContentNegotiation) {
        json(
          Json {
            ignoreUnknownKeys = true
            explicitNulls = false
          },
        )
      }
    }

  private fun MockRequestHandleScope.jsonOk(body: String): HttpResponseData =
    respond(
      content = body,
      status = HttpStatusCode.OK,
      headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
    )

  private fun workerRemoteSync(
    client: HttpClient,
    preferences: AppPreferences,
  ): WorkerPriceAlertRemoteSync =
    WorkerPriceAlertRemoteSync(
      http = client,
      runtime = FlareRuntimeConfig(roomBaseUrl = "https://live.mcxross.xyz"),
      venue =
        testVenue(capabilities = BareCapabilities, builderFee = null)
          .copy(
            id = "jupiter",
            displayName = "Jupiter",
            chain = VenueChain(name = "Solana", feeToken = "SOL", feeTokenDecimals = 9),
            explorer = VenueExplorer("Solscan", "https://example.com/{reference}"),
          ),
      preferences = preferences,
      tokenProvider =
        object : PushTokenProvider {
          override val token: StateFlow<String?> =
            MutableStateFlow<String?>("fcm-token-1234567890").asStateFlow()

          override suspend fun refreshToken(): String = "fcm-token-1234567890"
        },
    )

  private class RecordingNotifier(private val delivered: Boolean = false) : PlatformNotifier {
    val sent = mutableListOf<Triple<String, String, String>>()
    val cachedIcons = mutableMapOf<String, Pair<String, String?>>()
    var lastSymbol: String? = null
    var lastIconUrl: String? = null
    var lastSha256: String? = null

    override fun notifyPriceAlert(
      id: String,
      title: String,
      body: String,
      symbol: String?,
      iconUrl: String?,
      iconSha256: String?,
    ) {
      sent += Triple(id, title, body)
      lastSymbol = symbol
      lastIconUrl = iconUrl
      lastSha256 = iconSha256
    }

    override fun wasDelivered(id: String): Boolean = delivered

    override fun cacheAssetIcons(icons: Map<String, Pair<String, String?>>) {
      cachedIcons.putAll(icons)
    }
  }
}
