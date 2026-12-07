package com.calovan.app.feature.trade

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TradeRoomPresentationTest {
  @Test
  fun identiconBitsAlwaysProducesBalancedNonEmptyMask() {
    for (seed in listOf(0, 1, -1, 42, Int.MIN_VALUE, Int.MAX_VALUE)) {
      val bits = roomIdenticonBits(seed)
      assertTrue(bits in 1..0x7FFF)
      assertTrue(bits.countOneBits() >= 6)
      assertEquals(bits, roomIdenticonBits(seed))
    }
  }

  @Test
  fun avatarAccentIndexStaysInBoundsEvenForNegativeSeeds() {
    for (seed in listOf(Int.MIN_VALUE, -42, -1, 0, 7, Int.MAX_VALUE)) {
      val idx = roomAvatarAccentIndex(seed, paletteSize = 6)
      assertTrue(idx in 0 until 6)
    }
  }

  @Test
  fun participantDisplayLabelPrefersCustomNameThenShortensLongId() {
    val named =
      RoomParticipant(id = "0x1234567890abcdef:peer", avatarSeed = 1, displayName = "  Ada  ")
    assertEquals("Ada", roomParticipantDisplayLabel(named, "fallback"))

    val shortId = RoomParticipant(id = "trader_42:ios", avatarSeed = 2, displayName = " ")
    assertEquals("trader_42", roomParticipantDisplayLabel(shortId, "fallback"))

    val longId = RoomParticipant(id = "0x1234567890abcdef1234:android", avatarSeed = 3)
    assertEquals("0x1234…1234", roomParticipantDisplayLabel(longId, "fallback"))

    assertEquals("guest99", roomParticipantDisplayLabel(null, "guest99:web"))
  }

  @Test
  fun memberLabelNeverFallsBackToAGenericName() {
    val selfId = "3KYqGHHYEMabcdefFE2efW:install1"
    val room =
      TradeRoomState(
        roomId = "2XWXNU",
        participantId = selfId,
        participants = listOf(RoomParticipant(id = selfId, avatarSeed = 1)),
      )
    assertEquals("3KYqGH…2efW", roomMemberLabel(room, selfId, null))
    assertEquals("Ada", roomMemberLabel(room.copy(selfDisplayName = "Ada"), selfId, " "))
    assertEquals("Bo", roomMemberLabel(room, selfId, "Bo"))
    assertEquals("peer7", roomMemberLabel(room, "peer7:web", null))
  }

  @Test
  fun drawingBadgeAnchorUsesTopRightOrEndCoordinate() {
    val metrics =
      ChartPlotMetrics(
        left = 0f,
        top = 0f,
        right = 400f,
        bottom = 200f,
        minX = 0.0,
        maxX = 10.0,
        xStep = 1.0,
        xSpacing = 40f,
        startPadding = 0f,
        scrollOffset = 0f,
        minY = 100.0,
        maxY = 200.0,
      )
    val level =
      SyncedChartDrawing.HorizontalLevel(
        id = "lvl",
        authorId = "a",
        price = 150.0,
        updatedAtMs = 1L,
      )
    val anchor = assertNotNull(roomDrawingBadgeAnchor(level, metrics))
    assertEquals(336f, anchor.x)
    assertEquals(100f, anchor.y)

    assertEquals("+4.25%", formatRoomSignedPercent(4.25))
    assertEquals("−1.8%", formatRoomSignedPercent(-1.8))
  }
}
