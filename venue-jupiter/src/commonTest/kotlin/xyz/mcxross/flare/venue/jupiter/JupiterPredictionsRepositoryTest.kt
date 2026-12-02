package xyz.mcxross.flare.venue.jupiter

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import xyz.mcxross.flare.jupiter.JupiterClient
import xyz.mcxross.flare.jupiter.JupiterConfig
import xyz.mcxross.flare.jupiter.solana.SolanaProgramIds
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PredictionFeedDao
import xyz.mcxross.flare.store.PredictionFeedEntity
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionOrderRequest
import xyz.mcxross.flare.venue.model.PredictionOutcomeSide

class JupiterPredictionsRepositoryTest {
  @Test
  fun keepsTheLastFeedAndShowsItWhileTheNextOneLoads() = runTest {
    val saved = InMemoryFeedDao()
    var now = 1_000_000L
    var online = true
    val engine = MockEngine { request ->
      if (!online) {
        respond("{}", HttpStatusCode.BadGateway)
      } else {
        check(request.url.encodedPath == "/prediction/v1/events")
        respond(
          content =
            """{"data":[{"eventId":"evt-1","category":"crypto","metadata":{"title":"BTC above 65k?","imageUrl":"https://img.example/btc.png"},"markets":[{"marketId":"mkt-1","status":"open","pricing":{"buyYesPriceUsd":620000,"buyNoPriceUsd":380000}}]}]}""",
          status = HttpStatusCode.OK,
          headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
        )
      }
    }
    val prefs = AppPreferences(FakeDataStore())
    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val walletRepo =
      JupiterWalletRepository(VenueWalletVault(ForegroundWalletVault(NoopWalletVault())), prefs)
    fun repo() =
      JupiterPredictionsRepository(
        client,
        JupiterSolanaExecutor(client, walletRepo),
        prefs,
        saved,
        nowMs = { now },
      )

    repo().refreshEvents(PredictionCategory.ALL)
    assertNotNull(saved.rows["all"])

    // Next launch, offline: the saved feed still shows, marked stale.
    online = false
    val next = repo()
    next.refreshEvents(PredictionCategory.ALL)
    assertEquals("BTC above 65k?", next.catalog.value.events.single().title)
    assertEquals("https://img.example/btc.png", next.catalog.value.events.single().imageUrl)
    assertTrue(next.catalog.value.stale)

    // A day later the saved events have likely closed, so they're not shown.
    now += 25 * 60 * 60 * 1_000L
    val later = repo()
    later.refreshEvents(PredictionCategory.ALL)
    assertTrue(later.catalog.value.events.isEmpty())
  }

  @Test
  fun mapsEventsOrderbookPositionsAndEnforcesMinBuyStake() = runTest {
    val owner = SolanaProgramIds.SYSTEM_PROGRAM
    val engine = MockEngine { request ->
      val path = request.url.encodedPath
      val body =
        when {
          path == "/prediction/v1/events" ->
            """{"data":[{"eventId":"evt-btc-150k","isActive":true,"isLive":false,"category":"crypto","metadata":{"title":"BTC >= $150k in 2026?"},"markets":[{"marketId":"mkt-btc-150k","status":"open","pricing":{"buyYesPriceUsd":380000,"buyNoPriceUsd":620000,"volume":540000.0}}]}]}"""
          path == "/prediction/v1/orderbook/mkt-btc-150k" ->
            """{"yes":[[370000,150]],"no":[[610000,200]]}"""
          path == "/prediction/v1/positions" ->
            """{"data":[{"pubkey":"pos1","owner":"$owner","marketId":"mkt-btc-150k","eventId":"evt-btc-150k","isYes":true,"contracts":"25","costBasisUsd":"9500000","valueUsd":"10500000","avgPriceUsd":"380000","markPriceUsd":"420000","pnlUsd":"1000000","pnlUsdPercent":10.5,"claimable":false,"claimed":false,"payoutUsd":"0","eventMetadata":{"title":"BTC >= $150k in 2026?"}}]}"""
          else -> "{}"
        }
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }

    val prefs =
      AppPreferences(FakeDataStore()).apply { setOwnerWallet(owner, backupConfirmed = true) }
    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val walletRepo =
      JupiterWalletRepository(VenueWalletVault(ForegroundWalletVault(NoopWalletVault())), prefs)
    val repo =
      JupiterPredictionsRepository(client, JupiterSolanaExecutor(client, walletRepo), prefs)

    repo.refreshEvents(PredictionCategory.CRYPTO)
    val events = repo.catalog.value.events
    assertEquals(1, events.size)
    assertEquals(0.38, events.first().markets.first().yesPriceUsd, 1e-6)
    assertEquals(0.62, events.first().markets.first().noPriceUsd, 1e-6)

    val book = repo.loadOrderbook("mkt-btc-150k")
    assertEquals(0.37, book.yesLevels.first().priceUsd, 1e-6)
    assertEquals(150L, book.yesLevels.first().contracts)

    repo.refreshPositions()
    val pos = repo.account.value.positions.firstOrNull()
    assertNotNull(pos)
    assertEquals(25.0, pos.contracts, 1e-6)
    assertEquals(1.0, pos.pnlUsd, 1e-6)

    assertFailsWith<IllegalArgumentException> {
      repo.placeOrder(
        PredictionOrderRequest(
          marketId = "mkt-btc-150k",
          eventId = "evt-btc-150k",
          side = PredictionOutcomeSide.YES,
          isBuy = true,
          stakeUsd = 2.0,
        ),
        VaultPrompt("Test", "Confirm"),
      )
    }
  }

  @Test
  fun mapsLivePredictionShapeWithTopLevelMarketFieldsAndFractionalOrderbook() = runTest {
    val engine = MockEngine { request ->
      val body =
        when (request.url.encodedPath) {
          "/prediction/v1/events" ->
            """{"data":[{"eventId":"evt-live-1","isActive":true,"isLive":false,"category":"politics","volumeUsd":"64835753000000","metadata":{"title":"Live Event"},"markets":[{"marketId":"mkt-live-1","status":"open","resolveAt":"2026-04-05T06:14:32.577Z","title":"Will X happen?","rulesPrimary":"Resolves Yes if X.","pricing":{"buyYesPriceUsd":950000,"buyNoPriceUsd":50000}}]},{"eventId":"evt-live-2","isActive":true,"isLive":false,"category":"sports","volumeUsd":"500000000","metadata":{"title":"Small Event"},"markets":[]}]}"""
          "/prediction/v1/orderbook/mkt-live-1" ->
            """{"yes":[[0,604642.0],[1,1025756.07],[1,100.0],[2,22165.6]],"no":[[99,25710.33]]}"""
          else -> "{}"
        }
      respond(
        content = body,
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
    }
    val prefs = AppPreferences(FakeDataStore())
    val client = JupiterClient(JupiterConfig.withWorker(), HttpClient(engine))
    val walletRepo =
      JupiterWalletRepository(VenueWalletVault(ForegroundWalletVault(NoopWalletVault())), prefs)
    val repo =
      JupiterPredictionsRepository(client, JupiterSolanaExecutor(client, walletRepo), prefs)

    repo.refreshEvents(PredictionCategory.ALL)
    val events = repo.catalog.value.events
    assertEquals(2, events.size)
    assertEquals(64_835_753.0, events[0].volumeUsd, 1e-3)
    assertEquals("Will X happen?", events[0].markets.first().title)
    assertEquals("Resolves Yes if X.", events[0].markets.first().rulesPrimary)
    assertEquals(500.0, events[1].volumeUsd, 1e-6)

    val book = repo.loadOrderbook("mkt-live-1")
    assertEquals(2, book.yesLevels.size)
    assertEquals(0.02, book.yesLevels[0].priceUsd, 1e-6)
    assertEquals(22_166L, book.yesLevels[0].contracts)
    assertEquals(0.01, book.yesLevels[1].priceUsd, 1e-6)
    assertEquals(1_025_856L, book.yesLevels[1].contracts)
    assertEquals(0.99, book.noLevels.first().priceUsd, 1e-6)
    assertEquals(25_710L, book.noLevels.first().contracts)
  }

  private class FakeDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
      transform(state.value).also { state.value = it }
  }

  private class NoopWalletVault : WalletVault {
    override suspend fun authenticate(prompt: VaultPrompt) = Unit

    override suspend fun store(slot: WalletSecretSlot, secret: ByteArray, prompt: VaultPrompt) =
      Unit

    override suspend fun read(slot: WalletSecretSlot, prompt: VaultPrompt): ByteArray = ByteArray(0)

    override suspend fun remove(slot: WalletSecretSlot, prompt: VaultPrompt) = Unit

    override fun lock() = Unit
  }
}

private class InMemoryFeedDao : PredictionFeedDao {
  val rows = mutableMapOf<String, PredictionFeedEntity>()

  override suspend fun feed(feedKey: String): PredictionFeedEntity? = rows[feedKey]

  override suspend fun upsert(feed: PredictionFeedEntity) {
    rows[feed.feedKey] = feed
  }
}
