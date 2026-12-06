package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import com.calovan.app.testing.AcceptingOrderRules
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.MarketKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoomLiveUpdateSnapshotTest {
  private fun sampleQuote(
    id: String = "perp:BTC",
    symbol: String = "BTC",
    markPrice: Double = 48_568.0,
    changePercent24h: Double = -6.80,
  ): MarketQuote =
    MarketQuote(
      market =
        Market(
          id = id,
          symbol = symbol,
          displayName = symbol,
          kind = MarketKind.PERP,
          category = "crypto",
          priceDecimals = 2,
          sizeDecimals = 3,
          maxLeverage = 40,
          isolatedOnly = false,
          rules = AcceptingOrderRules,
        ),
      markPrice = markPrice,
      changePercent24h = changePercent24h,
      volume24h = 1_000_000.0,
      openInterest = 500_000.0,
    )

  private fun sampleRoom(
    roomId: String = "XK7P2M",
    marketId: String? = "perp:BTC",
    marketSymbol: String? = "BTC",
    connected: Boolean = true,
    micMuted: Boolean = true,
    activeSpeakerId: String? = null,
    positions: List<SyncedRoomPosition> = emptyList(),
    callout: RoomTradeCallout? = null,
    alert: RoomPriceAlertHit? = null,
  ): TradeRoomState =
    TradeRoomState(
      roomId = roomId,
      marketId = marketId,
      marketSymbol = marketSymbol,
      participantId = "self-1",
      connected = connected,
      micMuted = micMuted,
      voiceStatus = RoomVoiceStatus.CONNECTED,
      activeSpeakerId = activeSpeakerId,
      unmutedParticipantIds = if (micMuted) emptySet() else setOf("self-1"),
      participants =
        listOf(
          RoomParticipant(id = "self-1", avatarSeed = 11, displayName = "You", isHost = true),
          RoomParticipant(id = "peer-2", avatarSeed = 22, displayName = "Alex"),
        ),
      positions = positions,
      activeCalloutBanner = callout,
      activeAlertBanner = alert,
    )

  @Test
  fun shortCriticalTextStaysWithinAndroidChipBudgetAcrossAllPriceAndRoeTiers() {
    val prices =
      listOf(0.0042, 0.3563, 1.482, 60.695, 317.42, 1_516.55, 48_568.0, 105_420.0, 1_450_000.0)
    for (price in prices) {
      val snapshot =
        RoomLiveUpdateFormatter.fromRoom(
          room = sampleRoom(),
          venueId = "decibel",
          venueName = "Decibel",
          quote = sampleQuote(markPrice = price),
          startedAtEpochMs = 1_000L,
        )
      assertTrue(
        snapshot.shortCriticalText.length <= 7,
        "Expected shortCriticalText '${snapshot.shortCriticalText}' for price $price to be <= 7 chars",
      )
      assertTrue(snapshot.shortCriticalText.startsWith("$"))
    }

    val roes = listOf(-95.4, -6.8, 0.0, 14.2, 128.4, 1_420.0)
    for (roe in roes) {
      val pos =
        SyncedRoomPosition(
          id = "p1",
          participantId = "self-1",
          avatarSeed = 11,
          isLong = true,
          entryPrice = 100.0,
          leverage = 10,
          roePercent = roe,
          isSelf = true,
        )
      val snapshot =
        RoomLiveUpdateFormatter.fromRoom(
          room = sampleRoom(positions = listOf(pos)),
          venueId = "decibel",
          venueName = "Decibel",
          quote = null,
          startedAtEpochMs = 1_000L,
        )
      assertTrue(
        snapshot.shortCriticalText.length <= 7,
        "Expected shortCriticalText '${snapshot.shortCriticalText}' for ROE $roe to be <= 7 chars",
      )
      assertTrue(snapshot.shortCriticalText.endsWith("%"))
    }

    val reconnecting =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(connected = false),
        venueId = "decibel",
        venueName = "Decibel",
        quote = null,
        startedAtEpochMs = 1_000L,
      )
    assertEquals("Sync…", reconnecting.shortCriticalText)
  }

  @Test
  fun deepLinkUriRoundTripsThroughParseRoomInvite() {
    val snapshot =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(roomId = "QAG683", marketId = "spot:SOL/USDC", marketSymbol = "SOL"),
        venueId = "jupiter",
        venueName = "Jupiter",
        quote = sampleQuote(id = "spot:SOL/USDC", symbol = "SOL", markPrice = 148.92),
        startedAtEpochMs = 1_000L,
      )
    val uri = snapshot.deepLinkUri()
    assertTrue(uri.startsWith("calovan://room/QAG683?"))
    val parsed = assertNotNull(parseRoomInvite(uri))
    assertEquals("QAG683", parsed.roomId)
    assertEquals("jupiter", parsed.venueId)
    assertEquals("spot:SOL/USDC", parsed.marketId)
  }

  @Test
  fun mapsQuotePositionRoeSpeakerCalloutAndAlertPriorityCleanly() {
    val pos =
      SyncedRoomPosition(
        id = "pos-1",
        participantId = "self-1",
        avatarSeed = 11,
        isLong = true,
        entryPrice = 40_000.0,
        leverage = 10,
        isSelf = true,
      )
    val callout =
      RoomTradeCallout(
        id = "c1",
        participantId = "peer-2",
        avatarSeed = 22,
        displayName = "Alex",
        action = "open",
        isLong = true,
        price = 48_500.0,
        leverage = 10,
      )
    val snapshot =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(activeSpeakerId = "peer-2", positions = listOf(pos), callout = callout),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(markPrice = 48_000.0, changePercent24h = 2.45),
        startedAtEpochMs = 1_000L,
      )

    assertEquals("$48,000.00", snapshot.markPriceText)
    assertEquals("$48.0K", snapshot.compactPriceText)
    assertEquals("LONG 10×", snapshot.selfPositionLabel)
    assertEquals(200.0, snapshot.selfPositionRoePercent ?: 0.0, 0.01)
    assertEquals("+200%", snapshot.shortCriticalText)
    assertEquals("Alex", snapshot.activeSpeakerName)
    assertFalse(snapshot.activeSpeakerIsSelf)
    assertEquals("Alex · Long 10× @ $48.5K", snapshot.calloutHeadline)
    assertEquals("BTC · $48,000.00", RoomLiveUpdateFormatter.contentTitle(snapshot))
    assertEquals("XK7P2M", RoomLiveUpdateFormatter.subText(snapshot))
    assertTrue(RoomLiveUpdateFormatter.expandedBigText(snapshot).contains("Alex speaking"))

    // Price alert banner takes priority over trade callout banner.
    val withAlert =
      RoomLiveUpdateFormatter.fromRoom(
        room =
          sampleRoom(
            callout = callout,
            alert =
              RoomPriceAlertHit(
                id = "a1",
                participantId = "self-1",
                avatarSeed = 11,
                symbol = "BTC",
                targetPrice = 50_000.0,
                direction = "above",
              ),
          ),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(markPrice = 50_100.0),
        startedAtEpochMs = 1_000L,
      )
    assertEquals("BTC hit ↑ $50.0K", withAlert.calloutHeadline)
  }

  @Test
  fun structuralKeyIgnoresPurePriceTicksButDetectsMicAndParticipantChanges() {
    val base =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(micMuted = true),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(markPrice = 48_500.0, changePercent24h = -6.5),
        startedAtEpochMs = 1_000L,
      )
    val priceTick =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(micMuted = true),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(markPrice = 48_570.5, changePercent24h = -6.3),
        startedAtEpochMs = 1_000L,
      )
    val micUnmuted =
      RoomLiveUpdateFormatter.fromRoom(
        room = sampleRoom(micMuted = false),
        venueId = "decibel",
        venueName = "Decibel",
        quote = sampleQuote(markPrice = 48_570.5, changePercent24h = -6.3),
        startedAtEpochMs = 1_000L,
      )

    assertEquals(base.structuralKey(), priceTick.structuralKey())
    assertNotEquals(base.structuralKey(), micUnmuted.structuralKey())
  }
}
