package xyz.mcxross.flare.feature.trade

import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradeRoomStateTest {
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
    val line = SyncedChartDrawing.TrendLine("d1", 0.25, 0.80, 0.75, 0.40, "peer-1", 100L)
    val level = SyncedChartDrawing.HorizontalLevel("d2", 0.55, "peer-2", 110L)
    val added = TradeRoomState("r1").upsertDrawing(line).upsertDrawing(level)
    assertEquals(2, added.drawings.size)

    val editedLine = line.copy(endX = 0.85, endY = 0.30, updatedAtMs = 200L)
    val updated = added.upsertDrawing(editedLine)
    assertEquals(2, updated.drawings.size)
    assertEquals(editedLine, updated.drawings.first())

    val removed = updated.removeDrawing("d1")
    assertEquals(listOf<SyncedChartDrawing>(level), removed.drawings)
  }

  @Test
  fun syncPositionsReplacesPositionSnapshotAcrossRoomMembers() {
    val selfPos = SyncedRoomPosition("p1", "self", 10, isLong = true, 67_180.0, 10, "0.25", true)
    val peerPos = SyncedRoomPosition("p2", "alex", 20, isLong = false, 67_560.0, 5, "0.18", false)
    val state = TradeRoomState("r1").syncPositions(listOf(selfPos, peerPos))
    assertEquals(2, state.positions.size)
    assertEquals(selfPos, state.positions.first())

    val updatedPeer = peerPos.copy(entryPrice = 67_610.0, leverage = 8)
    val resynced = state.syncPositions(listOf(updatedPeer))
    assertEquals(listOf(updatedPeer), resynced.positions)
  }

  @Test
  fun chartPlotMetricsRoundTripsSlotsAndPricesWithScroll() {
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
      )
    val slot = 152.5
    val price = 67_240.0
    val x = metrics.slotToX(slot)
    val y = metrics.priceToY(price)
    assertTrue(kotlin.math.abs(metrics.xToSlot(x) - slot) < 1e-4)
    assertTrue(kotlin.math.abs(metrics.yToPrice(y) - price) < 1e-4)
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
    assertTrue(kotlin.math.abs(distance - expectedDistance) < 1e-3)
  }

  @Test
  fun chartViewportCoordinatesStayFixedWhenHistoryScrollsWhileLivePricesUpdate() {
    val latest =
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
      )
    val scrolledHistory =
      latest.copy(
        scrollOffset = 12f,
        minY = 61_000.0,
        maxY = 63_000.0,
      )
    assertEquals(latest.viewportXToPx(0.65), scrolledHistory.viewportXToPx(0.65), 1e-4f)
    assertEquals(latest.viewportYToPx(0.48), scrolledHistory.viewportYToPx(0.48), 1e-4f)
    assertTrue(latest.viewportYToPrice(0.48) > scrolledHistory.viewportYToPrice(0.48))
  }

  @Test
  fun positionSetupMathAndAllAnalysisDrawingTypesSyncCleanly() {
    val longSetup =
      SyncedChartDrawing.PositionSetup(
        id = "s-long",
        startX = 0.60,
        endX = 0.90,
        entryY = 0.50,
        targetY = 0.20,
        stopY = 0.65,
        authorId = "peer-1",
      )
    assertTrue(longSetup.isLong)
    assertTrue(abs(longSetup.targetPercent(60_000.0, 63_000.0) - 5.0) < 1e-6)
    assertTrue(abs(longSetup.stopPercent(60_000.0, 58_500.0) - (-2.5)) < 1e-6)
    assertEquals(2.0, assertNotNull(longSetup.riskRewardRatio), 1e-6)

    val shortSetup =
      SyncedChartDrawing.PositionSetup(
        id = "s-short",
        startX = 0.60,
        endX = 0.90,
        entryY = 0.50,
        targetY = 0.80,
        stopY = 0.35,
        authorId = "peer-2",
      )
    assertFalse(shortSetup.isLong)
    assertTrue(abs(shortSetup.targetPercent(60_000.0, 57_000.0) - (-5.0)) < 1e-6)
    assertTrue(abs(shortSetup.stopPercent(60_000.0, 61_500.0) - 2.5) < 1e-6)
    assertEquals(2.0, assertNotNull(shortSetup.riskRewardRatio), 1e-6)

    val rect = SyncedChartDrawing.Rectangle("rect-1", 0.25, 0.70, 0.55, 0.40, "self")
    val fib = SyncedChartDrawing.FibRetracement("fib-1", 0.15, 0.85, 0.65, 0.25, "self")
    val range = SyncedChartDrawing.PriceRange("rng-1", 0.30, 0.75, 0.45, 0.45, "self")

    val synced =
      TradeRoomState("r1")
        .upsertDrawing(longSetup)
        .upsertDrawing(rect)
        .upsertDrawing(fib)
        .upsertDrawing(range)
    assertEquals(4, synced.drawings.size)
    assertEquals(listOf(longSetup, rect, fib, range), synced.drawings)
  }

  @Test
  fun hitTestGrabsTrendLineMidpointAndTranslatesWholeLine() {
    val metrics =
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
      )
    val line = SyncedChartDrawing.TrendLine("t1", 0.25, 0.80, 0.75, 0.40, "self", 1L)
    val midX = metrics.viewportXToPx(0.50)
    val midY = metrics.viewportYToPx(0.60)
    val hit =
      findDrawingTarget(
        drawings = listOf(line),
        metrics = metrics,
        pointer = Offset(midX, midY),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 20f,
      )
    assertTrue(hit is DragTarget.MoveTrendLine)

    val moved =
      applyDragTarget(
        currentDrawings = listOf(line),
        target = hit,
        x = 0.60,
        y = 0.50,
      )
        as SyncedChartDrawing.TrendLine
    assertEquals(0.35, moved.startX, 1e-4)
    assertEquals(0.85, moved.endX, 1e-4)
    assertEquals(0.70, moved.startY, 1e-4)
    assertEquals(0.30, moved.endY, 1e-4)

    // Empty chart space misses cleanly so chart pan passes through.
    val miss =
      findDrawingTarget(
        drawings = listOf(line),
        metrics = metrics,
        pointer = Offset(metrics.viewportXToPx(0.05), metrics.viewportYToPx(0.05)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 20f,
      )
    assertNull(miss)
  }

  @Test
  fun hitTestGrabsPositionSetupInteriorAndTargetStopBars() {
    val metrics =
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
      )
    val setup =
      SyncedChartDrawing.PositionSetup(
        id = "s1",
        startX = 0.25,
        endX = 0.75,
        entryY = 0.60,
        targetY = 0.20,
        stopY = 0.80,
        authorId = "self",
        updatedAtMs = 1L,
      )
    // Clicking interior green region away from Target/Stop lines grabs whole setup.
    val interiorHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = Offset(metrics.viewportXToPx(0.55), metrics.viewportYToPx(0.45)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(interiorHit is DragTarget.MovePositionSetup)

    val moved =
      applyDragTarget(
        currentDrawings = listOf(setup),
        target = interiorHit,
        x = 0.625,
        y = 0.35,
      )
        as SyncedChartDrawing.PositionSetup
    assertEquals(0.325, moved.startX, 1e-4)
    assertEquals(0.825, moved.endX, 1e-4)
    assertEquals(0.50, moved.entryY, 1e-4)
    assertEquals(0.10, moved.targetY, 1e-4)
    assertEquals(0.70, moved.stopY, 1e-4)

    // Clicking anywhere along dashed Target or Stop bar grabs the respective resize handle.
    val targetBarHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = Offset(metrics.viewportXToPx(0.35), metrics.viewportYToPx(0.20)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(targetBarHit is DragTarget.SetupTarget)

    val stopBarHit =
      findDrawingTarget(
        drawings = listOf(setup),
        metrics = metrics,
        pointer = Offset(metrics.viewportXToPx(0.65), metrics.viewportYToPx(0.80)),
        handleHitRadiusPx = 24f,
        bodyHitRadiusPx = 18f,
        minSetupWidthPx = 36f,
      )
    assertTrue(stopBarHit is DragTarget.SetupStop)
  }

  @Test
  fun flingDeleteRequiresEligibleTargetAndBothVelocityAndDistanceThresholds() {
    val line = SyncedChartDrawing.TrendLine("t1", 0.25, 0.80, 0.75, 0.40, "self", 1L)
    val level = SyncedChartDrawing.HorizontalLevel("l1", 0.60, "self", 1L)
    val setup =
      SyncedChartDrawing.PositionSetup(
        id = "s1",
        startX = 0.25,
        endX = 0.75,
        entryY = 0.60,
        targetY = 0.20,
        stopY = 0.80,
        authorId = "self",
        updatedAtMs = 1L,
      )

    assertTrue(DragTarget.MoveTrendLine(line, 20.0, 140.0).isWholeDrawingMove)
    assertTrue(DragTarget.MovePositionSetup(setup, 20.0, 140.0).isWholeDrawingMove)
    assertTrue(DragTarget.LevelLine(level).isWholeDrawingMove)
    assertFalse(DragTarget.TrendEnd(line).isWholeDrawingMove)
    assertFalse(DragTarget.SetupTarget(setup).isWholeDrawingMove)

    val minVel = 3600f
    val minDist = 144f

    assertTrue(
      shouldDeleteByFling(
        canFlingDelete = true,
        speedPxPerSec = 4200f,
        travelDistancePx = 200f,
        minVelocityPxPerSec = minVel,
        minDistancePx = minDist,
      ),
    )
    assertFalse(
      shouldDeleteByFling(
        canFlingDelete = false,
        speedPxPerSec = 4200f,
        travelDistancePx = 200f,
        minVelocityPxPerSec = minVel,
        minDistancePx = minDist,
      ),
    )
    assertFalse(
      shouldDeleteByFling(
        canFlingDelete = true,
        speedPxPerSec = 1800f,
        travelDistancePx = 200f,
        minVelocityPxPerSec = minVel,
        minDistancePx = minDist,
      ),
    )
    assertFalse(
      shouldDeleteByFling(
        canFlingDelete = true,
        speedPxPerSec = 4200f,
        travelDistancePx = 80f,
        minVelocityPxPerSec = minVel,
        minDistancePx = minDist,
      ),
    )
  }

  @Test
  fun isRectVisibleInPlotHidesOffscreenDrawingsWhenScrollingHistory() {
    val metrics =
      ChartPlotMetrics(
        left = 0f,
        top = 20f,
        right = 400f,
        bottom = 320f,
        minX = 0.0,
        maxX = 40.0,
        xStep = 1.0,
        xSpacing = 10f,
        startPadding = 0f,
        scrollOffset = 0f,
        minY = 100.0,
        maxY = 200.0,
      )

    // Fully inside and partially visible rects stay visible.
    assertTrue(isRectVisibleInPlot(100f, 300f, 80f, 220f, metrics))
    assertTrue(isRectVisibleInPlot(360f, 520f, 80f, 220f, metrics, minVisibleWidthPx = 24f))
    assertTrue(isRectVisibleInPlot(-50f, 60f, 80f, 220f, metrics, minVisibleWidthPx = 24f))

    // Scrolled past right, left, top, or bottom edge hides labels cleanly.
    assertFalse(isRectVisibleInPlot(405f, 550f, 80f, 220f, metrics))
    assertFalse(isRectVisibleInPlot(-200f, -5f, 80f, 220f, metrics))
    assertFalse(isRectVisibleInPlot(100f, 300f, -80f, 15f, metrics))
    assertFalse(isRectVisibleInPlot(100f, 300f, 325f, 420f, metrics))

    // Barely peeking sliver narrower than minVisibleWidthPx hides labels cleanly.
    assertFalse(isRectVisibleInPlot(385f, 520f, 80f, 220f, metrics, minVisibleWidthPx = 24f))
  }

  @Test
  fun computeReleaseSpeedHandlesSparseFlingAndStationaryPause() {
    val sparseFling =
      listOf(
        PointerSample(0L, Offset(1060f, 1025f)),
        PointerSample(35L, Offset(820f, 1025f)),
        PointerSample(72L, Offset(490f, 1025f)),
        PointerSample(103L, Offset(120f, 1025f)),
      )
    val speed = computeReleaseSpeedPxPerSec(sparseFling, liftTimeMs = 179L)
    assertTrue(speed > 2700f, "Expected sparse fling speed > 2700 px/s, got $speed")

    // Pausing >120ms before lifting resets release speed to 0 so careful placement never deletes.
    assertEquals(0f, computeReleaseSpeedPxPerSec(sparseFling, liftTimeMs = 260L), 1e-4f)

    val slowDrag =
      listOf(
        PointerSample(0L, Offset(1060f, 1025f)),
        PointerSample(120L, Offset(950f, 1025f)),
        PointerSample(240L, Offset(850f, 1025f)),
        PointerSample(350L, Offset(750f, 1025f)),
      )
    val slowSpeed = computeReleaseSpeedPxPerSec(slowDrag, liftTimeMs = 360L)
    assertTrue(slowSpeed < 1200f, "Expected slow drag < 1200 px/s, got $slowSpeed")
  }
}
