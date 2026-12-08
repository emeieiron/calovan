package com.calovan.app.feature.trade

import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.MarketQuote
import com.calovan.app.store.AppPreferences
import com.calovan.app.testVenue
import com.calovan.app.testing.AcceptingOrderRules
import com.calovan.app.testing.FakeMarketsRepository
import com.calovan.app.testing.MemoryPreferences
import com.calovan.app.testing.SetupAccounts
import com.calovan.app.testing.SetupWallets
import com.calovan.app.venue.model.ChartTimeframe
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.Position
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

class ActiveRoomControllerTest {
  private fun createFixture(
    joinAuthorizations: MutableStateFlow<List<String?>>? = null,
  ): Triple<ActiveRoomController, MutableStateFlow<AccountSnapshot>, AppPreferences> {
    val engine = MockEngine { request ->
      when (request.url.encodedPath) {
        "/rooms/v1" ->
          respond(
            content = OWNER_JOIN_RESPONSE,
            status = HttpStatusCode.Created,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        "/rooms/v1/TST001/join" -> {
          joinAuthorizations?.update { it + request.headers[HttpHeaders.Authorization] }
          respond(
            content = OWNER_JOIN_RESPONSE,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
        "/rooms/v1/TST001/voice" ->
          respond(
            content = """{"token":"rtk-tok","expiresOn":"2099-01-01T00:00:00Z"}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        else -> respond("{}", HttpStatusCode.OK)
      }
    }
    val http =
      HttpClient(engine) {
        install(ContentNegotiation) {
          json(
            Json {
              ignoreUnknownKeys = true
              explicitNulls = false
            },
          )
        }
      }
    val client = TradeRoomClient(http = http, wsHttp = http, baseUrl = "https://live.mcxross.xyz")
    val market =
      Market(
        "SOL-PERP",
        "SOL",
        "SOL-PERP",
        MarketKind.PERP,
        "crypto",
        2,
        3,
        100,
        false,
        AcceptingOrderRules,
      )
    val markets = FakeMarketsRepository(listOf(MarketQuote(market, 71.5, 2.0, 1_000.0, 500.0)))
    val snapshot = MutableStateFlow(AccountSnapshot(account = "acc-1", stale = false))
    val accounts =
      object : SetupAccounts() {
        override val snapshot = snapshot
      }
    val preferences = AppPreferences(MemoryPreferences())
    val wallets = SetupWallets(preferences)
    val controller =
      ActiveRoomController(
        roomClient = client,
        markets = markets,
        accounts = accounts,
        wallets = wallets,
        preferences = preferences,
        venue = testVenue(),
      )
    return Triple(controller, snapshot, preferences)
  }

  @Test
  fun undoStackHandlesCreateModifyDeleteAndFlingUndoPill() {
    runBlocking {
      val (controller, _, _) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        val lvl1 = SyncedChartDrawing.HorizontalLevel("lvl-1", 71.2, "self:1111", 10L)
        val lvl1Moved = lvl1.copy(price = 72.4, updatedAtMs = 20L)

        controller.beginDrawingDrag("lvl-1", null)
        controller.upsertDrawing(lvl1)
        controller.endDrawingDrag("lvl-1", lvl1, deleted = false)
        assertEquals(listOf<SyncedChartDrawing>(lvl1), controller.room.value?.drawings)
        assertTrue(controller.room.value?.canUndo == true)

        controller.beginDrawingDrag("lvl-1", lvl1)
        controller.upsertDrawing(lvl1Moved)
        controller.endDrawingDrag("lvl-1", lvl1Moved, deleted = false)
        assertEquals(listOf<SyncedChartDrawing>(lvl1Moved), controller.room.value?.drawings)

        // Undo modify restores lvl1.
        controller.undoLastDrawingAction()
        assertEquals(listOf<SyncedChartDrawing>(lvl1), controller.room.value?.drawings)

        // Undo create removes lvl1.
        controller.undoLastDrawingAction()
        assertTrue(controller.room.value?.drawings.isNullOrEmpty())

        // Re-create then fling delete shows "Removed · Undo" pill and undoRecentDelete restores it.
        controller.upsertDrawing(lvl1, recordUndo = true)
        controller.removeDrawing("lvl-1", showUndoPill = true)
        assertEquals(lvl1, controller.room.value?.recentDeletedDrawing)
        assertTrue(controller.room.value?.drawings.isNullOrEmpty())

        controller.undoRecentDelete()
        assertNull(controller.room.value?.recentDeletedDrawing)
        assertEquals(listOf<SyncedChartDrawing>(lvl1), controller.room.value?.drawings)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun dragConflictSuppressionBlocksRemoteOverwritesWhileLocalDragIsActive() {
    runBlocking {
      val (controller, _, _) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.Snapshot(
            RoomSnapshotDto(
              roomId = "TST001",
              marketId = "SOL-PERP",
              marketSymbol = "SOL",
              ownerId = "self:1111",
              presenterId = "self:1111",
            ),
          ),
        )

        val original =
          SyncedChartDrawing.HorizontalLevel("lvl-shared", 71.0, "peer", 1L, revision = 1L)
        controller.handleRoomSocketEvent("TST001", RoomSocketEvent.DrawingUpserted(original))

        val localDraft = original.copy(price = 72.5, updatedAtMs = 50L)
        controller.beginDrawingDrag("lvl-shared", original)
        controller.upsertDrawing(localDraft)

        val competingRemote = original.copy(price = 69.0, revision = 5L)
        controller.handleRoomSocketEvent("TST001", RoomSocketEvent.DrawingUpserted(competingRemote))
        val current =
          controller.room.value?.drawings?.single() as SyncedChartDrawing.HorizontalLevel
        assertEquals(72.5, current.price)

        controller.endDrawingDrag("lvl-shared", localDraft, deleted = false)
        controller.handleRoomSocketEvent("TST001", RoomSocketEvent.DrawingUpserted(competingRemote))
        val afterRelease =
          controller.room.value?.drawings?.single() as SyncedChartDrawing.HorizontalLevel
        assertEquals(69.0, afterRelease.price)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun positionPrivacyHidesSizeByDefaultAndRespectsShareToggle() {
    runBlocking {
      val (controller, snapshot, _) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        snapshot.value =
          AccountSnapshot(
            account = "acc-1",
            stale = false,
            positions = listOf(Position("SOL-PERP", "12.5", 10, 71.40, isolated = false)),
          )

        val hiddenSizeRoom =
          withTimeout(3_000) { controller.room.first { it != null && it.positions.isNotEmpty() } }!!
        val hiddenPos = hiddenSizeRoom.positions.single()
        assertTrue(hiddenPos.isLong)
        assertEquals(10, hiddenPos.leverage)
        assertNull(hiddenPos.sizeLabel)

        controller.setHidePositionSize(false)
        val visibleSizeRoom =
          withTimeout(3_000) {
            controller.room.first { it?.positions?.singleOrNull()?.sizeLabel == "12.5" }
          }!!
        assertEquals("12.5", visibleSizeRoom.positions.single().sizeLabel)

        controller.setSharePosition(false)
        val unsharedRoom =
          withTimeout(3_000) { controller.room.first { it != null && it.positions.isEmpty() } }!!
        assertFalse(unsharedRoom.sharePosition)
        assertNotNull(unsharedRoom)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun unsupportedCrossVenueMarketSwitchKeepsLocalMarketAndShowsNotice() {
    runBlocking {
      val (controller, _, _) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.MarketChanged(
            marketId = "HYPE-PERP",
            marketSymbol = "HYPE",
            viewport = RoomViewportState(ChartTimeframe.FIVE_MINUTES),
          ),
        )

        val state = controller.room.value!!
        assertEquals("SOL-PERP", state.marketId)
        assertEquals("SOL", state.marketSymbol)
        assertFalse(state.followingPresenter)
        assertTrue(state.notice?.contains("HYPE isn’t listed on") == true)
        assertTrue(state.notice?.contains("staying on SOL") == true)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun recentRoomSavedOnStartAndClearedOnLeaveAndEventsUpdateRoomState() {
    runBlocking {
      val (controller, _, preferences) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        val savedPrefs = withTimeout(3_000) { preferences.values.first { it.recentRoomId != null } }
        assertEquals("TST001", savedPrefs.recentRoomId)
        assertEquals("tok-1", savedPrefs.recentRoomToken)

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.PointerUpdated(
            participantId = "peer",
            pointer = RoomLaserPointer("peer", 2, "Peer", 1_790_000_000_000L, 72.1, 10L),
          ),
        )
        assertEquals(72.1, controller.room.value?.laserPointers?.get("peer")?.price)

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.PointerUpdated(participantId = "peer", pointer = null),
        )
        assertTrue(controller.room.value?.laserPointers?.isEmpty() == true)

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.TradeCalloutReceived(
            RoomTradeCallout(
              "c1",
              "peer",
              2,
              "Peer",
              action = "open",
              isLong = true,
              price = 71.9,
              leverage = 5,
              createdAtMs = 1_790_000_050_000L,
            ),
          ),
        )
        assertEquals("c1", controller.room.value?.activeCalloutBanner?.id)
        assertEquals(1, controller.room.value?.tradeCallouts?.size)

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.ReactionAdded(
            RoomReaction("r1", "peer", 2, "Peer", RoomReactionKind.FIRE, createdAtMs = 100L),
          ),
        )
        assertEquals(RoomReactionKind.FIRE, controller.room.value?.reactions?.singleOrNull()?.kind)

        controller.leaveRoom()
        val clearedPrefs =
          withTimeout(3_000) { preferences.values.first { it.recentRoomId == null } }
        assertNull(clearedPrefs.recentRoomToken)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun priceAlertHitBannerUpdatesAndRoomLeaveRecordsRecap() {
    runBlocking {
      val (controller, _, _) = createFixture()
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }

        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.DrawingUpserted(
            SyncedChartDrawing.HorizontalLevel("lvl-1", 72.0, "self:1111", 10L, 1L),
          ),
        )
        controller.handleRoomSocketEvent(
          "TST001",
          RoomSocketEvent.PriceAlertHitReceived(
            RoomPriceAlertHit(
              id = "a1",
              participantId = "peer",
              avatarSeed = 2,
              displayName = "Peer",
              symbol = "SOL",
              targetPrice = 72.0,
              direction = "above",
              createdAtMs = 20L,
            ),
          ),
        )
        assertEquals("a1", controller.room.value?.activeAlertBanner?.id)

        controller.leaveRoom()
        val recap = withTimeout(3_000) { controller.lastRoomRecap.first { it != null } }!!
        assertEquals("ROOM", recap.kind)
        assertEquals("TST001", recap.roomCode)
        assertEquals(1, recap.drawingCount)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun hostWhoLeftRejoinsWithTheirOriginalToken() {
    runBlocking {
      val joinAuthorizations = MutableStateFlow<List<String?>>(emptyList())
      val (controller, _, preferences) = createFixture(joinAuthorizations)
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }
        withTimeout(3_000) { preferences.values.first { it.recentRoomId != null } }

        controller.leaveRoom()
        withTimeout(3_000) { preferences.values.first { it.recentRoomId == null } }

        controller.joinRoom("TST001")
        val rejoined = withTimeout(3_000) { controller.room.first { it != null } }!!
        assertEquals(listOf<String?>("Bearer tok-1"), joinAuthorizations.value)
        assertTrue(rejoined.isHost)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun endedRoomIsNotRejoinedWithItsOldToken() {
    runBlocking {
      val joinAuthorizations = MutableStateFlow<List<String?>>(emptyList())
      val (controller, _, preferences) = createFixture(joinAuthorizations)
      try {
        controller.startRoom("SOL-PERP", "SOL", ChartTimeframe.ONE_MINUTE)
        withTimeout(3_000) { controller.room.first { it != null } }
        withTimeout(3_000) { preferences.values.first { it.recentRoomId != null } }

        controller.handleRoomSocketEvent("TST001", RoomSocketEvent.RoomEnded)
        withTimeout(3_000) { preferences.values.first { it.recentRoomId == null } }

        controller.joinRoom("TST001")
        withTimeout(3_000) { controller.room.first { it != null } }
        assertEquals(listOf<String?>(null), joinAuthorizations.value)
      } finally {
        controller.close()
      }
    }
  }

  @Test
  fun rebindVenueContextKeepsRoomAliveResolvesNewVenueMarketAndResyncsSelfPosition() {
    runBlocking {
      val engine = MockEngine { request ->
        when (request.url.encodedPath) {
          "/rooms/v1/PHX001/join" ->
            respond(
              content = PHOENIX_HOSTED_JOIN_RESPONSE,
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          "/rooms/v1/PHX001/voice" ->
            respond(
              content = """{"token":"rtk-tok","expiresOn":"2099-01-01T00:00:00Z"}""",
              status = HttpStatusCode.OK,
              headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
          else -> respond("{}", HttpStatusCode.OK)
        }
      }
      val http =
        HttpClient(engine) {
          install(ContentNegotiation) {
            json(
              Json {
                ignoreUnknownKeys = true
                explicitNulls = false
              },
            )
          }
        }
      val client = TradeRoomClient(http = http, wsHttp = http, baseUrl = "https://live.mcxross.xyz")

      val decibelSol =
        Market("0xdecibel_sol", "SOL", "SOL-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules)
      val decibelMarkets = FakeMarketsRepository(listOf(MarketQuote(decibelSol, 150.0, 1.0, 1_000.0, 500.0)))
      val decibelSnap =
        MutableStateFlow(
          AccountSnapshot(
            account = "decibel-acc",
            stale = false,
            positions = listOf(Position("0xdecibel_sol", "10.0", 5, 148.0, isolated = false)),
          ),
        )
      val decibelAccounts = object : SetupAccounts() {
        override val snapshot = decibelSnap
      }
      val decibelPrefs = AppPreferences(MemoryPreferences())
      val decibelWallets = SetupWallets(decibelPrefs)

      val phoenixSol =
        Market("SOL-PERP", "SOL", "SOL-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules)
      val phoenixMarkets = FakeMarketsRepository(listOf(MarketQuote(phoenixSol, 151.0, 1.0, 2_000.0, 900.0)))
      val phoenixSnap =
        MutableStateFlow(
          AccountSnapshot(
            account = "phoenix-acc",
            stale = false,
            positions = listOf(Position("SOL-PERP", "-4.0", 8, 152.5, isolated = false)),
          ),
        )
      val phoenixAccounts = object : SetupAccounts() {
        override val snapshot = phoenixSnap
      }
      val phoenixPrefs = AppPreferences(MemoryPreferences())
      val phoenixWallets = SetupWallets(phoenixPrefs)

      val controller =
        ActiveRoomController(
          roomClient = client,
          markets = decibelMarkets,
          accounts = decibelAccounts,
          wallets = decibelWallets,
          preferences = decibelPrefs,
          venue = testVenue().copy(id = "decibel", displayName = "Decibel"),
        )
      try {
        controller.joinRoom("PHX001")
        val onDecibel =
          withTimeout(3_000) { controller.room.first { it != null && it.positions.isNotEmpty() } }!!
        assertEquals("0xdecibel_sol", onDecibel.marketId)
        assertEquals("SOL", onDecibel.marketSymbol)
        assertEquals("phoenix", onDecibel.hostVenueId)
        assertEquals("decibel", onDecibel.activeVenueId)
        assertTrue(onDecibel.positions.single { it.isSelf }.isLong)

        val sharedLine = SyncedChartDrawing.HorizontalLevel("lvl-1", 150.5, "host:9999", 10L, 1L)
        controller.handleRoomSocketEvent("PHX001", RoomSocketEvent.DrawingUpserted(sharedLine))

        // Switching execution venue to Phoenix keeps the room & drawings alive, re-resolves
        // marketId to SOL-PERP, and switches self-position sync to Phoenix's AccountRepository.
        controller.bindVenueContext(
          RoomVenueContext(
            venue = testVenue().copy(id = "phoenix", displayName = "Phoenix"),
            markets = phoenixMarkets,
            accounts = phoenixAccounts,
            wallets = phoenixWallets,
            preferences = phoenixPrefs,
          ),
        )
        val onPhoenix =
          withTimeout(3_000) {
            controller.room.first {
              it != null &&
                it.activeVenueId == "phoenix" &&
                it.marketId == "SOL-PERP" &&
                it.positions.any { pos -> pos.isSelf && !pos.isLong && pos.leverage == 8 }
            }
          }!!
        assertEquals("PHX001", onPhoenix.roomId)
        assertEquals("phoenix", onPhoenix.hostVenueId)
        assertEquals(listOf<SyncedChartDrawing>(sharedLine), onPhoenix.drawings)

        // Switching to a venue that does NOT list the room's symbol preserves last matched venue.
        val btcOnly =
          Market("0xbtc_only", "BTC", "BTC-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules)
        controller.bindVenueContext(
          RoomVenueContext(
            venue = testVenue().copy(id = "hyperliquid", displayName = "Hyperliquid"),
            markets = FakeMarketsRepository(listOf(MarketQuote(btcOnly, 90_000.0, 0.5, 5_000.0, 1_000.0))),
            accounts = object : SetupAccounts() {},
            wallets = SetupWallets(),
            preferences = AppPreferences(MemoryPreferences()),
          ),
        )
        assertEquals("SOL-PERP", controller.room.value?.marketId)
        assertEquals("phoenix", controller.room.value?.activeVenueId)

        controller.leaveRoom()
        withTimeout(3_000) { decibelPrefs.values.first { it.recentRoomId == null } }
        withTimeout(3_000) { phoenixPrefs.values.first { it.recentRoomId == null } }
      } finally {
        controller.close()
      }
    }
  }

  private companion object {
    const val OWNER_JOIN_RESPONSE =
      """{"roomId":"TST001","marketId":"SOL-PERP","marketSymbol":"SOL","participantId":"self:1111","participantToken":"tok-1","role":"owner","endsAt":9999999999999,"snapshot":{"roomId":"TST001","marketId":"SOL-PERP","marketSymbol":"SOL","ownerId":"self:1111","presenterId":"self:1111","settings":{"hostOnlyDraw":false,"locked":false},"viewport":{"timeframe":"ONE_MINUTE","updatedAtMs":1},"participants":[{"id":"self:1111","avatarSeed":1,"role":"owner"}],"drawings":[],"positions":[]}}"""
    const val PHOENIX_HOSTED_JOIN_RESPONSE =
      """{"roomId":"PHX001","marketId":"SOL","marketSymbol":"SOL","participantId":"self:2222","participantToken":"tok-2","role":"editor","endsAt":9999999999999,"snapshot":{"roomId":"PHX001","marketId":"SOL","marketSymbol":"SOL","ownerId":"host:9999","presenterId":"host:9999","settings":{"hostOnlyDraw":false,"locked":false},"viewport":{"timeframe":"FIVE_MINUTES","updatedAtMs":1},"participants":[{"id":"host:9999","avatarSeed":9,"venue":"phoenix","role":"owner"},{"id":"self:2222","avatarSeed":2,"venue":"decibel","role":"editor"}],"drawings":[],"positions":[]}}"""
  }
}
