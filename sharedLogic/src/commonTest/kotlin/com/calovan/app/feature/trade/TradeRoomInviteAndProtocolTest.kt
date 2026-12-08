package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import com.calovan.app.venue.model.ChartTimeframe
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderBook
import com.calovan.app.venue.model.OrderCheck
import com.calovan.app.venue.model.OrderRequest
import com.calovan.app.venue.model.OrderRules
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class TradeRoomInviteAndProtocolTest {
  @Test
  fun inviteParserHandlesCodesAndHttpsOrSchemeDeepLinksSafely() {
    assertEquals(RoomInvite("AB12CD", null), parseRoomInvite(" ab12cd "))
    assertEquals(RoomInvite("my-custom_room_12", null), parseRoomInvite("my-custom_room_12"))
    assertEquals(
      RoomInvite("Y7FFWB", "SOL-PERP"),
      parseRoomInvite("calovan://room/y7ffwb?market=SOL-PERP"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null, venueId = "jupiter"),
      parseRoomInvite("calovan-jupiter://room/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null, venueId = "hyperliquid"),
      parseRoomInvite("calovan-hyperliquid://room/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", "SOL-PERP"),
      parseRoomInvite("flare://room/y7ffwb?market=SOL-PERP"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null, venueId = "jupiter"),
      parseRoomInvite("flare-jupiter://room/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null, venueId = "hyperliquid"),
      parseRoomInvite("flare-hyperliquid://room/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", "BTC-PERP", venueId = "decibel"),
      parseRoomInvite("https://live.calovan.xyz/r/y7ffwb?venue=decibel&market=BTC-PERP"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null),
      parseRoomInvite("https://live.calovan.xyz/r/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", "BTC-PERP", venueId = "decibel"),
      parseRoomInvite("https://live.mcxross.xyz/r/y7ffwb?venue=decibel&market=BTC-PERP"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", null),
      parseRoomInvite("https://live.mcxross.xyz/r/y7ffwb"),
    )
    assertEquals(
      RoomInvite("Y7FFWB", "SOL/USDC"),
      parseRoomInvite("https://jupiter.calovan.xyz/room/y7ffwb?market=SOL%2FUSDC"),
    )
    assertEquals(
      "https://live.calovan.xyz/r/Y7FFWB",
      formatRoomInviteUrl("y7ffwb"),
    )
    assertEquals(
      "https://custom.example.com/r/Y7FFWB",
      formatRoomInviteUrl("y7ffwb", baseUrl = "https://custom.example.com/"),
    )

    assertNull(parseRoomInvite(""))
    assertNull(parseRoomInvite("ab"))
    assertNull(parseRoomInvite("../secret"))
    assertNull(parseRoomInvite("calovan://room/../secret"))
    assertNull(parseRoomInvite("calovan://otherhost/Y7FFWB"))
    assertNull(parseRoomInvite("flare://room/../secret"))
    assertNull(parseRoomInvite("flare://otherhost/Y7FFWB"))
    assertNull(parseRoomInvite("javascript://room/Y7FFWB"))
    assertNull(parseRoomInvite("https://live.calovan.xyz/other/Y7FFWB"))
  }

  @Test
  fun drawingDtosAndSocketEventsRoundTripAllTimePriceVariantsAndCommands() {
    val drawings =
      listOf(
        SyncedChartDrawing.HorizontalLevel(
          "d1",
          price = 71.42,
          authorId = "alice",
          updatedAtMs = 10L,
          revision = 1L,
        ),
        SyncedChartDrawing.TrendLine(
          "d2",
          startTimeMs = 1_790_000_000_000L,
          startPrice = 70.1,
          endTimeMs = 1_790_000_600_000L,
          endPrice = 72.7,
          authorId = "alice",
          updatedAtMs = 20L,
          revision = 2L,
        ),
        SyncedChartDrawing.PositionSetup(
          id = "d3",
          startTimeMs = 1_790_000_000_000L,
          endTimeMs = 1_790_000_900_000L,
          entryPrice = 71.5,
          targetPrice = 73.15,
          stopPrice = 70.75,
          authorId = "bob",
          updatedAtMs = 30L,
          revision = 3L,
        ),
        SyncedChartDrawing.Rectangle(
          "d4",
          startTimeMs = 1_790_000_000_000L,
          startPrice = 70.3,
          endTimeMs = 1_790_000_300_000L,
          endPrice = 71.65,
          authorId = "alice",
          updatedAtMs = 40L,
          revision = 4L,
        ),
        SyncedChartDrawing.FibRetracement(
          "d5",
          startTimeMs = 1_790_000_000_000L,
          startPrice = 68.8,
          endTimeMs = 1_790_000_800_000L,
          endPrice = 74.2,
          authorId = "bob",
          updatedAtMs = 50L,
          revision = 5L,
        ),
        SyncedChartDrawing.PriceRange(
          "d6",
          startTimeMs = 1_790_000_000_000L,
          startPrice = 71.4,
          endTimeMs = 1_790_000_400_000L,
          endPrice = 72.9,
          authorId = "alice",
          updatedAtMs = 60L,
          revision = 6L,
        ),
      )

    for (drawing in drawings) {
      val encoded = encodeRoomSocketCommand(RoomSocketCommand.UpsertDrawing(drawing))
      val dto =
        RoomJson.decodeFromString<RoomDrawingDto>(
          """{"type":${RoomJson.encodeToString(drawing.toDto().type)},"id":"${drawing.id}","authorId":"${drawing.authorId}","updatedAtMs":${drawing.updatedAtMs}}""",
        )
      assertNotNull(dto.id)
      assertTrue(encoded.contains(""""type":"upsert_drawing""""))
      assertEquals(drawing, drawing.toDto().toDomain())
    }

    assertTrue(
      encodeRoomSocketCommand(
          RoomSocketCommand.SyncViewport(
            RoomViewportState(ChartTimeframe.FIFTEEN_MINUTES, 1_790_000_900_000L, 48.0, 1L),
          ),
        )
        .contains(""""type":"sync_viewport""""),
    )
    assertTrue(
      encodeRoomSocketCommand(RoomSocketCommand.SetSettings(hostOnlyDraw = true, locked = false))
        .contains(""""hostOnlyDraw":true"""),
    )

    val snapshotJson =
      """
      {
        "type": "snapshot",
        "roomId": "Y7FFWB",
        "marketId": "SOL-PERP",
        "marketSymbol": "SOL",
        "ownerId": "alice",
        "presenterId": "alice",
        "settings": { "hostOnlyDraw": false, "locked": false },
        "viewport": { "timeframe": "ONE_MINUTE", "rightTimeMs": 1790000900000, "visibleCandles": 60, "updatedAtMs": 99 },
        "participants": [
          { "id": "alice", "avatarSeed": 11, "displayName": "Alice", "venue": "jupiter", "role": "owner" },
          { "id": "bob", "avatarSeed": 22, "venue": "hyperliquid", "role": "editor" }
        ],
        "drawings": [
          { "type": "horizontal_level", "id": "d1", "price": 71.42, "authorId": "alice", "updatedAtMs": 10, "revision": 1 }
        ],
        "positions": [
          { "id": "p1", "participantId": "bob", "avatarSeed": 22, "isLong": true, "entryPrice": 182.5, "leverage": 5 }
        ]
      }
      """
        .trimIndent()
    val event = decodeRoomSocketEvent(snapshotJson, selfId = "alice") as RoomSocketEvent.Snapshot
    assertEquals("Y7FFWB", event.snapshot.roomId)
    assertEquals("ONE_MINUTE", event.snapshot.viewport.timeframe)
    assertEquals(2, event.snapshot.participants.size)
    assertEquals("owner", event.snapshot.participants.first().role)
    assertEquals("jupiter", event.snapshot.participants.first().venue)
    assertEquals("hyperliquid", event.snapshot.participants.last().toDomain().venue)
    assertEquals(1, event.snapshot.drawings.size)
    val pos = event.snapshot.positions.single().toDomain("bob")
    assertTrue(pos.isSelf)
    assertNull(pos.sizeLabel)

    val muteEv =
      decodeRoomSocketEvent("""{"type":"force_mute","by":"alice"}""", selfId = "bob")
        as RoomSocketEvent.ForceMute
    assertEquals("alice", muteEv.by)
  }

  @Test
  fun resolveRoomMarketQuoteFallsBackAcrossVenuesBySymbol() {
    val rules =
      object : OrderRules {
        override val minimumSize = "0.01"

        override fun check(order: OrderRequest, orderBook: OrderBook?) = OrderCheck.Valid(order)

        override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? = null
      }
    val solSpot =
      MarketQuote(
        Market("0xsol-spot", "SOL", "SOL/USDC", MarketKind.SPOT, "crypto", 2, 2, 1, false, rules),
        markPrice = 71.5,
        changePercent24h = 1.0,
        volume24h = 1_000.0,
        openInterest = 0.0,
      )
    val solPerp =
      MarketQuote(
        Market(
          "0xsol-perp-addr",
          "SOL",
          "SOL/USD",
          MarketKind.PERP,
          "crypto",
          2,
          2,
          50,
          false,
          rules,
        ),
        markPrice = 71.5,
        changePercent24h = 1.0,
        volume24h = 1_000.0,
        openInterest = 500.0,
      )
    val resolved = resolveRoomMarketQuote(listOf(solSpot, solPerp), "SOL-PERP", "SOL")
    assertEquals("0xsol-perp-addr", resolved?.market?.id)
    val resolvedNormalized = resolveRoomMarketQuote(listOf(solSpot, solPerp), "SOL-USD", "SOL/USD")
    assertEquals("0xsol-perp-addr", resolvedNormalized?.market?.id)
    assertNull(resolveRoomMarketQuote(listOf(solSpot, solPerp), "DOGE-PERP", "DOGE"))
  }

  @Test
  fun roomClientCallsExpectedWorkerEndpointsAndAuthHeaders() = runTest {
    val paths = mutableListOf<String>()
    var voiceAuth: String? = null
    val engine = MockEngine { request ->
      paths.add("${request.method.value} ${request.url.encodedPath}")
      when (request.url.encodedPath) {
        "/rooms/v1" ->
          respond(
            content =
              """{"roomId":"Y7FFWB","marketId":"SOL-PERP","marketSymbol":"SOL","participantId":"alice","participantToken":"tok-1","role":"owner","endsAt":9999999999999,"snapshot":{"roomId":"Y7FFWB","marketId":"SOL-PERP","ownerId":"alice","presenterId":"alice","participants":[],"drawings":[],"positions":[]}}""",
            status = HttpStatusCode.Created,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        "/rooms/v1/Y7FFWB" ->
          respond(
            content =
              """{"roomId":"Y7FFWB","marketId":"SOL-PERP","marketSymbol":"SOL","participantCount":1,"endsAt":9999999999999}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        "/rooms/v1/Y7FFWB/voice" -> {
          voiceAuth = request.headers[HttpHeaders.Authorization]
          respond(
            content = """{"token":"rtk-jwt-123","expiresOn":"2026-11-28T00:00:00Z"}""",
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
          )
        }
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
    val client = TradeRoomClient(http = http, wsHttp = http, baseUrl = "https://live.calovan.xyz")

    val created =
      client.createRoom(CreateRoomRequestDto("SOL-PERP", "SOL", "alice", avatarSeed = 7))
    assertEquals("Y7FFWB", created.roomId)
    assertEquals("owner", created.role)

    val meta = client.peekRoom("y7ffwb")
    assertEquals("SOL-PERP", meta.marketId)

    val voice = client.requestVoiceToken("y7ffwb", "tok-1")
    assertEquals("rtk-jwt-123", voice.token)
    assertEquals("Bearer tok-1", voiceAuth)

    client.endRoom("y7ffwb", "tok-1")
    assertEquals(
      listOf(
        "POST /rooms/v1",
        "GET /rooms/v1/Y7FFWB",
        "POST /rooms/v1/Y7FFWB/voice",
        "POST /rooms/v1/Y7FFWB/end",
      ),
      paths,
    )
    http.close()
  }

  @Test
  fun draftTargetIdsIncludeAuthorHashToAvoidCollisions() {
    val metrics =
      ChartPlotMetrics(
        left = 0f,
        top = 0f,
        right = 1000f,
        bottom = 500f,
        minX = 0.0,
        maxX = 100.0,
        xStep = 1.0,
        xSpacing = 12f,
        startPadding = 6f,
        scrollOffset = 0f,
        minY = 100.0,
        maxY = 200.0,
        intervalMs = 60_000L,
      )
    val start = ChartPoint(300f, 200f)
    for (tool in ChartDrawTool.entries.filter { it != ChartDrawTool.POINTER }) {
      val a = createDraftTarget(tool, metrics, start, authorId = "alice-wallet")
      val b = createDraftTarget(tool, metrics, start, authorId = "bob-wallet")
      assertNotEquals(
        a.drawing.id.substringBeforeLast('-'),
        b.drawing.id.substringBeforeLast('-'),
      )
    }
  }

  @Test
  fun computePositionRoePercentAccountsForSideAndLeverage() {
    val longPos =
      SyncedRoomPosition(
        id = "p1",
        participantId = "alice",
        avatarSeed = 1,
        isLong = true,
        entryPrice = 100.0,
        leverage = 10,
      )
    assertEquals(100.0, computePositionRoePercent(longPos, markPrice = 110.0)!!, 1e-6)
    assertEquals(-50.0, computePositionRoePercent(longPos, markPrice = 95.0)!!, 1e-6)

    val shortPos = longPos.copy(isLong = false)
    assertEquals(100.0, computePositionRoePercent(shortPos, markPrice = 90.0)!!, 1e-6)
    assertEquals(-50.0, computePositionRoePercent(shortPos, markPrice = 105.0)!!, 1e-6)

    assertNull(computePositionRoePercent(longPos, markPrice = 0.0))
    assertNull(computePositionRoePercent(longPos.copy(entryPrice = 0.0), markPrice = 100.0))
  }

  @Test
  fun pointerCalloutReactionAndBearerReclaimProtocolRoundTrips() = runTest {
    assertTrue(
      encodeRoomSocketCommand(RoomSocketCommand.PointerMove(1_790_000_000_000L, 71.25))
        .contains(""""type":"pointer_move""""),
    )
    assertTrue(
      encodeRoomSocketCommand(RoomSocketCommand.PointerMove(null, null))
        .contains(""""type":"pointer_move""""),
    )
    assertTrue(
      encodeRoomSocketCommand(
          RoomSocketCommand.TradeCallout(
            action = "open",
            isLong = true,
            price = 71.4,
            leverage = 10,
            marketSymbol = "SOL",
          ),
        )
        .contains(""""type":"trade_callout""""),
    )
    assertTrue(
      encodeRoomSocketCommand(RoomSocketCommand.React("fire", drawingId = "d1"))
        .contains(""""type":"react""""),
    )

    val ptrEv =
      decodeRoomSocketEvent(
        """{"type":"pointer_updated","participantId":"bob","avatarSeed":22,"displayName":"Bob","timeMs":1790000000000,"price":71.25,"updatedAtMs":500}""",
        selfId = "alice",
      )
        as RoomSocketEvent.PointerUpdated
    assertEquals("bob", ptrEv.participantId)
    assertEquals(71.25, ptrEv.pointer?.price)

    val clearedPtr =
      decodeRoomSocketEvent(
        """{"type":"pointer_updated","participantId":"bob","price":null}""",
        selfId = "alice",
      )
        as RoomSocketEvent.PointerUpdated
    assertNull(clearedPtr.pointer)

    val calloutEv =
      decodeRoomSocketEvent(
        """{"type":"trade_callout","callout":{"id":"c1","participantId":"bob","avatarSeed":22,"displayName":"Bob","action":"open","isLong":false,"price":72.0,"leverage":5,"marketSymbol":"SOL","createdAtMs":1790000100000}}""",
        selfId = "alice",
      )
        as RoomSocketEvent.TradeCalloutReceived
    assertFalse(calloutEv.callout.isLong)
    assertEquals(5, calloutEv.callout.leverage)

    val reactEv =
      decodeRoomSocketEvent(
        """{"type":"reaction_added","reaction":{"id":"r1","participantId":"bob","avatarSeed":22,"displayName":"Bob","kind":"fire","drawingId":"d3","createdAtMs":900}}""",
        selfId = "alice",
      )
        as RoomSocketEvent.ReactionAdded
    assertEquals(RoomReactionKind.FIRE, reactEv.reaction.kind)
    assertEquals("d3", reactEv.reaction.drawingId)

    var seenJoinAuth: String? = null
    val engine = MockEngine { request ->
      seenJoinAuth = request.headers[HttpHeaders.Authorization]
      respond(
        content =
          """{"roomId":"Y7FFWB","marketId":"SOL-PERP","marketSymbol":"SOL","participantId":"alice","participantToken":"tok-1","role":"owner","endsAt":9999999999999,"snapshot":{"roomId":"Y7FFWB","marketId":"SOL-PERP","ownerId":"alice","presenterId":"alice","participants":[],"drawings":[],"positions":[]}}""",
        status = HttpStatusCode.OK,
        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
      )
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
    val client = TradeRoomClient(http = http, wsHttp = http, baseUrl = "https://live.calovan.xyz")
    client.joinRoom(
      "Y7FFWB",
      JoinRoomRequestDto(participantId = "alice", avatarSeed = 1),
      existingToken = "tok-reclaim",
    )
    assertEquals("Bearer tok-reclaim", seenJoinAuth)
    http.close()
  }
}
