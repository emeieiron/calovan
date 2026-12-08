package com.calovan.app.feature.trade

import com.calovan.app.data.MarketQuote
import com.calovan.app.testing.AcceptingOrderRules
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.MarketKind
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradeRoomStateTest {
  private fun sampleMetrics(): ChartPlotMetrics =
    ChartPlotMetrics(
      left = 0f,
      top = 0f,
      right = 400f,
      bottom = 400f,
      minX = 0.0,
      maxX = 40.0,
      xStep = 1.0,
      xSpacing = 10f,
      startPadding = 0f,
      scrollOffset = 0f,
      minY = 100.0,
      maxY = 200.0,
      intervalMs = 60_000L,
    )

  @Test
  fun visibleAvatarsCapAtThreeAndCountOverflow() {
    val participants = (1..6).map { RoomParticipant("user-$it", avatarSeed = it * 17) }
    assertEquals(0, TradeRoomState("r1", participants = emptyList()).visibleAvatars.size)
    assertEquals(
      0,
      TradeRoomState("r1", participants = participants.take(3)).overflowParticipantCount,
    )

    val four = TradeRoomState("r1", participants = participants.take(4))
    assertEquals(3, four.visibleAvatars.size)
    assertEquals(1, four.overflowParticipantCount)

    val six = TradeRoomState("r1", participants = participants)
    assertEquals(3, six.visibleAvatars.size)
    assertEquals(3, six.overflowParticipantCount)
  }

  @Test
  fun upsertAndRemoveDrawingsUpdateSyncedCollectionInPlace() {
    val line =
      SyncedChartDrawing.TrendLine("d1", 600_000L, 120.0, 1_800_000L, 160.0, "peer-1", 100L)
    val level = SyncedChartDrawing.HorizontalLevel("d2", 145.0, "peer-2", 110L)
    val added = TradeRoomState("r1").upsertDrawing(line).upsertDrawing(level)
    assertEquals(2, added.drawings.size)

    val editedLine = line.copy(endTimeMs = 2_040_000L, endPrice = 170.0, updatedAtMs = 200L)
    val updated = added.upsertDrawing(editedLine)
    assertEquals(2, updated.drawings.size)
    assertEquals(editedLine, updated.drawings.first())

    val removed = updated.removeDrawing("d1")
    assertEquals(listOf<SyncedChartDrawing>(level), removed.drawings)
  }

  @Test
  fun syncPositionsReplacesPositionSnapshotAcrossRoomMembers() {
    val selfPos =
      SyncedRoomPosition("p1", "self", 10, isLong = true, 67_180.0, 10, null, isSelf = true)
    val peerPos =
      SyncedRoomPosition("p2", "alex", 20, isLong = false, 67_560.0, 5, "0.18", isSelf = false)
    val state = TradeRoomState("r1").syncPositions(listOf(selfPos, peerPos))
    assertEquals(2, state.positions.size)
    assertEquals(selfPos, state.positions.first())

    val updatedPeer = peerPos.copy(entryPrice = 67_610.0, leverage = 8)
    val resynced = state.syncPositions(listOf(updatedPeer))
    assertEquals(listOf(updatedPeer), resynced.positions)
  }

  @Test
  fun chartPlotMetricsRoundTripsTimesSlotsAndPricesWithScroll() {
    val metrics =
      ChartPlotMetrics(
        left = 0f,
        top = 20f,
        right = 400f,
        bottom = 420f,
        minX = 100.0,
        maxX = 280.0,
        xStep = 1.0,
        xSpacing = 12f,
        startPadding = 6f,
        scrollOffset = 144f,
        minY = 66_000.0,
        maxY = 68_000.0,
        intervalMs = 60_000L,
      )
    val slot = 152.5
    val price = 67_240.0
    val x = metrics.slotToX(slot)
    val y = metrics.priceToY(price)
    assertTrue(abs(metrics.xToSlot(x) - slot) < 1e-4)
    assertTrue(abs(metrics.yToPrice(y) - price) < 1e-4)

    val timeMs = 152L * 60_000L
    val tx = metrics.timeToX(timeMs)
    assertEquals(timeMs, metrics.xToTimeMs(tx))
  }

  @Test
  fun cutoutPillGeometryIsExternallyTangentAndWrapsCircle() {
    val g = computeCutoutPillGeometry(heightPx = 156f, gapPx = 15f, filletPx = 12f)
    assertTrue(g.rightOriginX < g.heightPx, "Right cutout horns should wrap into circle span")
    assertTrue(g.notchDepthPx > 0f)
    val distance =
      hypot(
        (g.filletCenterX - g.radiusPx).toDouble(),
        (g.radiusPx - g.filletRadiusPx).toDouble(),
      )
    val expectedDistance = (g.cutoutRadiusPx + g.filletRadiusPx).toDouble()
    assertTrue(abs(distance - expectedDistance) < 1e-3)
  }

  @Test
  fun domainPriceDrawingsProduceIdenticalPricesRegardlessOfScrollOrZoom() {
    val metrics1m = sampleMetrics()
    val metrics5m =
      sampleMetrics()
        .copy(
          minX = 0.0,
          maxX = 200.0,
          scrollOffset = 40f,
          minY = 95.0,
          maxY = 220.0,
          intervalMs = 300_000L,
        )
    val setup =
      SyncedChartDrawing.PositionSetup(
        id = "s-btc",
        startTimeMs = 600_000L,
        endTimeMs = 1_800_000L,
        entryPrice = 150.0,
        targetPrice = 165.0,
        stopPrice = 142.5,
        authorId = "alice",
      )
    assertTrue(setup.isLong)
    assertEquals(10.0, setup.targetPercent, 1e-6)
    assertEquals(-5.0, setup.stopPercent, 1e-6)
    assertEquals(2.0, assertNotNull(setup.riskRewardRatio), 1e-6)
    // Both charts map the exact domain price cleanly back to their own Y scales.
    assertEquals(setup.entryPrice, metrics1m.yToPrice(metrics1m.priceToY(setup.entryPrice)), 1e-6)
    assertEquals(setup.entryPrice, metrics5m.yToPrice(metrics5m.priceToY(setup.entryPrice)), 1e-6)
  }

  @Test
  fun positionSetupMathAndAllAnalysisDrawingTypesSyncCleanly() {
    val shortSetup =
      SyncedChartDrawing.PositionSetup(
        id = "s-short",
        startTimeMs = 600_000L,
        endTimeMs = 1_800_000L,
        entryPrice = 60_000.0,
        targetPrice = 57_000.0,
        stopPrice = 61_500.0,
        authorId = "peer-2",
      )
    assertFalse(shortSetup.isLong)
    assertEquals(-5.0, shortSetup.targetPercent, 1e-6)
    assertEquals(2.5, shortSetup.stopPercent, 1e-6)
    assertEquals(2.0, assertNotNull(shortSetup.riskRewardRatio), 1e-6)

    val rect = SyncedChartDrawing.Rectangle("rect-1", 60_000L, 120.0, 600_000L, 160.0, "self")
    val fib = SyncedChartDrawing.FibRetracement("fib-1", 120_000L, 115.0, 900_000L, 180.0, "self")
    val range = SyncedChartDrawing.PriceRange("rng-1", 180_000L, 125.0, 480_000L, 155.0, "self")

    val synced =
      TradeRoomState("r1")
        .upsertDrawing(shortSetup)
        .upsertDrawing(rect)
        .upsertDrawing(fib)
        .upsertDrawing(range)
    assertEquals(4, synced.drawings.size)
    assertEquals(listOf(shortSetup, rect, fib, range), synced.drawings)
  }

  @Test
  fun hitTestGrabsTrendLineMidpointAndTranslatesInDomainCoordinates() {
    val metrics = sampleMetrics()
    val line = SyncedChartDrawing.TrendLine("t1", 600_000L, 120.0, 1_800_000L, 160.0, "self", 1L)
    val midX = (metrics.timeToX(line.startTimeMs) + metrics.timeToX(line.endTimeMs)) / 2f
    val midY = (metrics.priceToY(line.startPrice) + metrics.priceToY(line.endPrice)) / 2f
    val hit =
      findDrawingTarget(
        drawings = listOf(line),
        metrics = metrics,
        pointer = ChartPoint(midX, midY),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 20f,
      )
    assertTrue(hit is DragTarget.MoveTrendLine)

    val moved =
      applyDragTarget(
        currentDrawings = listOf(line),
        target = hit,
        timeMs = 1_440_000L,
        price = 150.0,
      )
        as SyncedChartDrawing.TrendLine
    assertEquals(840_000L, moved.startTimeMs)
    assertEquals(2_040_000L, moved.endTimeMs)
    assertEquals(130.0, moved.startPrice, 1e-4)
    assertEquals(170.0, moved.endPrice, 1e-4)

    val miss =
      findDrawingTarget(
        drawings = listOf(line),
        metrics = metrics,
        pointer = ChartPoint(metrics.timeToX(120_000L), metrics.priceToY(195.0)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 20f,
      )
    assertNull(miss)
  }

  @Test
  fun hitTestGrabsPositionSetupInteriorAndTargetStopBars() {
    val metrics = sampleMetrics()
    val setup =
      SyncedChartDrawing.PositionSetup(
        id = "s1",
        startTimeMs = 600_000L,
        endTimeMs = 1_800_000L,
        entryPrice = 140.0,
        targetPrice = 180.0,
        stopPrice = 120.0,
        authorId = "self",
        updatedAtMs = 1L,
      )
    val interiorHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = ChartPoint(metrics.timeToX(1_320_000L), metrics.priceToY(155.0)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(interiorHit is DragTarget.MovePositionSetup)

    val moved =
      applyDragTarget(
        currentDrawings = listOf(setup),
        target = interiorHit,
        timeMs = 1_500_000L,
        price = 165.0,
      )
        as SyncedChartDrawing.PositionSetup
    assertEquals(780_000L, moved.startTimeMs)
    assertEquals(1_980_000L, moved.endTimeMs)
    assertEquals(150.0, moved.entryPrice, 1e-4)
    assertEquals(190.0, moved.targetPrice, 1e-4)
    assertEquals(130.0, moved.stopPrice, 1e-4)

    val targetBarHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = ChartPoint(metrics.timeToX(840_000L), metrics.priceToY(180.0)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(targetBarHit is DragTarget.SetupTarget)

    val stopBarHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = ChartPoint(metrics.timeToX(1_560_000L), metrics.priceToY(120.0)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(stopBarHit is DragTarget.SetupStop)
  }

  @Test
  fun offscreenDrawingSummaryCountsLeftAndRightOutOfViewDrawings() {
    val metrics = sampleMetrics().copy(minX = 20.0, maxX = 60.0)
    val leftSetup =
      SyncedChartDrawing.PositionSetup("s-left", 180_000L, 600_000L, 150.0, 170.0, 140.0, "a")
    val visibleSetup =
      SyncedChartDrawing.PositionSetup("s-vis", 1_500_000L, 2_100_000L, 150.0, 170.0, 140.0, "a")
    val rightSetup =
      SyncedChartDrawing.PositionSetup("s-right", 4_200_000L, 4_800_000L, 150.0, 170.0, 140.0, "a")

    val summary = computeOffscreenDrawings(listOf(leftSetup, visibleSetup, rightSetup), metrics)
    assertEquals(1, summary.leftCount)
    assertEquals(1, summary.rightCount)
    assertEquals(600_000L, summary.nearestLeftTimeMs)
    assertEquals(4_800_000L, summary.nearestRightTimeMs)
  }

  @Test
  fun flingDeleteRequiresEligibleTargetAndBothVelocityAndDistanceThresholds() {
    val line = SyncedChartDrawing.TrendLine("t1", 600_000L, 120.0, 1_800_000L, 160.0, "self", 1L)
    val level = SyncedChartDrawing.HorizontalLevel("l1", 140.0, "self", 1L)
    val setup =
      SyncedChartDrawing.PositionSetup("s1", 600_000L, 1_800_000L, 140.0, 180.0, 120.0, "self", 1L)

    assertTrue(DragTarget.MoveTrendLine(line, 900_000L, 140.0).isWholeDrawingMove)
    assertTrue(DragTarget.MovePositionSetup(setup, 900_000L, 140.0).isWholeDrawingMove)
    assertTrue(DragTarget.LevelLine(level).isWholeDrawingMove)
    assertFalse(DragTarget.TrendEnd(line).isWholeDrawingMove)
    assertFalse(DragTarget.SetupTarget(setup).isWholeDrawingMove)

    val minVel = 3600f
    val minDist = 144f

    assertTrue(shouldDeleteByFling(true, 4200f, 200f, minVel, minDist))
    assertFalse(shouldDeleteByFling(false, 4200f, 200f, minVel, minDist))
    assertFalse(shouldDeleteByFling(true, 1800f, 200f, minVel, minDist))
    assertFalse(shouldDeleteByFling(true, 4200f, 80f, minVel, minDist))
  }

  @Test
  fun isRectVisibleInPlotHidesOffscreenDrawingsWhenScrollingHistory() {
    val metrics = sampleMetrics().copy(top = 20f, bottom = 320f)
    assertTrue(isRectVisibleInPlot(100f, 300f, 80f, 220f, metrics))
    assertTrue(isRectVisibleInPlot(360f, 520f, 80f, 220f, metrics, minVisibleWidthPx = 24f))
    assertTrue(isRectVisibleInPlot(-50f, 60f, 80f, 220f, metrics, minVisibleWidthPx = 24f))

    assertFalse(isRectVisibleInPlot(405f, 550f, 80f, 220f, metrics))
    assertFalse(isRectVisibleInPlot(-200f, -5f, 80f, 220f, metrics))
    assertFalse(isRectVisibleInPlot(100f, 300f, -80f, 15f, metrics))
    assertFalse(isRectVisibleInPlot(100f, 300f, 325f, 420f, metrics))
    assertFalse(isRectVisibleInPlot(385f, 520f, 80f, 220f, metrics, minVisibleWidthPx = 24f))
  }

  @Test
  fun computeReleaseSpeedHandlesSparseFlingAndStationaryPause() {
    val sparseFling =
      listOf(
        PointerSample(0L, ChartPoint(1060f, 1025f)),
        PointerSample(35L, ChartPoint(820f, 1025f)),
        PointerSample(72L, ChartPoint(490f, 1025f)),
        PointerSample(103L, ChartPoint(120f, 1025f)),
      )
    val speed = computeReleaseSpeedPxPerSec(sparseFling, liftTimeMs = 179L)
    assertTrue(speed > 2700f, "Expected sparse fling speed > 2700 px/s, got $speed")
    assertEquals(0f, computeReleaseSpeedPxPerSec(sparseFling, liftTimeMs = 260L), 1e-4f)
  }

  @Test
  fun editablePriceFormattingUsesPlainDecimalsWithoutCurrencySymbols() {
    assertEquals("71.45", formatEditablePrice(71.4500, 2))
    assertEquals("71.456", formatEditablePrice(71.456, 3))
    assertEquals("67000", formatEditablePrice(67_000.0, 2))
  }

  @Test
  fun candleOpenSnappingAlignsMidCandleDragsToExactBarCenters() {
    val fiveMin = 300_000L
    assertEquals(900_000L, snapTimeMsToCandleOpen(980_000L, fiveMin))
    assertEquals(1_200_000L, snapTimeMsToCandleOpen(1_100_000L, fiveMin))
    // Weekly/monthly intervals preserve calendar boundaries untouched
    assertEquals(1_765_012_345_000L, snapTimeMsToCandleOpen(1_765_012_345_000L, 604_800_000L))

    val metrics5m = sampleMetrics().copy(intervalMs = fiveMin)
    val line =
      SyncedChartDrawing.TrendLine("t-snap", 900_000L, 120.0, 2_100_000L, 160.0, "self", 1L)
    val draggedEnd =
      applyDragTarget(
        currentDrawings = listOf(line),
        target = DragTarget.TrendEnd(line),
        timeMs = 2_480_000L, // mid-candle between 2_400_000 and 2_700_000
        price = 165.0,
        intervalMs = metrics5m.intervalMs,
      )
        as SyncedChartDrawing.TrendLine
    assertEquals(2_400_000L, draggedEnd.endTimeMs)

    // Whole-drawing moves keep endpoints snapped to exact bar opens even with mid-candle touch
    // anchor
    val moved =
      applyDragTarget(
        currentDrawings = listOf(line),
        target = DragTarget.MoveTrendLine(line, anchorTimeMs = 1_540_000L, anchorPrice = 140.0),
        timeMs = 1_890_000L,
        price = 145.0,
        intervalMs = metrics5m.intervalMs,
      )
        as SyncedChartDrawing.TrendLine
    assertEquals(1_200_000L, moved.startTimeMs)
    assertEquals(2_400_000L, moved.endTimeMs)
  }

  @Test
  fun matchesRoomMarketAndTargetWorkAcrossVenueSpecificIdsAndSymbols() {
    val decibelSolQuote =
      MarketQuote(
        Market("0xdecibel_sol", "SOL", "SOL-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules),
        150.0,
        1.0,
        1_000.0,
        500.0,
      )
    val phoenixSolQuote =
      MarketQuote(
        Market("SOL-PERP", "SOL", "SOL-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules),
        150.2,
        1.0,
        2_000.0,
        900.0,
      )
    val btcQuote =
      MarketQuote(
        Market("BTC-PERP", "BTC", "BTC-PERP", MarketKind.PERP, "crypto", 2, 3, 50, false, AcceptingOrderRules),
        90_000.0,
        0.5,
        10_000.0,
        5_000.0,
      )

    val room =
      TradeRoomState(
        roomId = "VL8F8H",
        marketId = "0xdecibel_sol",
        marketSymbol = "SOL",
        hostVenueId = "phoenix",
        activeVenueId = "decibel",
      )

    assertTrue(matchesRoomMarket(room, decibelSolQuote))
    assertTrue(matchesRoomMarket(room, phoenixSolQuote))
    assertTrue(matchesRoomMarket(room, null))
    assertFalse(matchesRoomMarket(room, btcQuote))

    assertTrue(matchesRoomTarget(room, "0xdecibel_sol"))
    assertTrue(matchesRoomTarget(room, "SOL-PERP"))
    assertTrue(matchesRoomTarget(room, "perp:SOL"))
    assertTrue(matchesRoomTarget(room, "SOL"))
    assertFalse(matchesRoomTarget(room, "0xother_address"))
    assertFalse(matchesRoomTarget(room, "BTC-PERP"))
  }
}
