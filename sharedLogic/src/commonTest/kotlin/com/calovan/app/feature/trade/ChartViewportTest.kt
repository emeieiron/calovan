package com.calovan.app.feature.trade

import com.calovan.app.venue.model.Candle
import com.calovan.app.venue.model.ChartTimeframe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChartViewportTest {
  private fun closes(vararg prices: Double): List<Candle> =
    prices.mapIndexed { index, price ->
      Candle(
        index * 60_000L,
        (index + 1) * 60_000L,
        price,
        price,
        price,
        price,
        1.0,
        ChartTimeframe.FIVE_MINUTES,
      )
    }

  private fun priceBounds(vararg prices: Double) =
    visiblePriceBounds(closes(*prices), prices.indices, includeWicks = false)

  @Test
  fun smallPriceMovesUseTheViewport() {
    val bounds = priceBounds(62_400.0, 62_500.0, 62_600.0)
    assertTrue(bounds.start > 62_000)
    assertTrue(bounds.start < 62_400 && bounds.endInclusive > 62_600)
    assertTrue(bounds.endInclusive - bounds.start < 300)
  }

  @Test
  fun flatAndSinglePricesHaveNonzeroHeight() {
    for (price in listOf(0.0, 0.000002, 100.0)) {
      val bounds = priceBounds(price, price)
      assertTrue(bounds.start < price && bounds.endInclusive > price)
    }
  }

  @Test
  fun invalidSamplesCannotBreakTheViewport() {
    assertEquals(0.0..1.0, priceBounds(Double.NaN, Double.POSITIVE_INFINITY))
    assertEquals(priceBounds(12.0), priceBounds(12.0, Double.NaN))
    assertEquals(0.0..1.0, visiblePriceBounds(closes(12.0), IntRange.EMPTY, includeWicks = false))
  }

  @Test
  fun panningIncludesPartialCandlesAndClampsAtHistoryEdges() {
    val slots = (1_000L until 1_240L).toList()
    assertEquals(139..200, visibleCandleIndices(slots, 1_139L..1_200L, 60))
    assertEquals(0..60, visibleCandleIndices(slots, 990L..1_060L, 60))
    assertEquals(179..239, visibleCandleIndices(slots, 1_179L..1_250L, 60))
    assertEquals(180..239, visibleCandleIndices(slots, null, 60))
    assertEquals(0..4, visibleCandleIndices(slots.take(5), null, 60))
    assertTrue(visibleCandleIndices(emptyList(), 0L..60L, 60).isEmpty())
  }

  @Test
  fun missingCandlesDoNotShiftTheWindow() {
    val slots = listOf(10L, 11L, 14L, 15L, 16L)
    assertEquals(2..3, visibleCandleIndices(slots, 12L..15L, 60))
    assertEquals(4..4, visibleCandleIndices(slots, 20L..30L, 60))
    assertEquals(0..0, visibleCandleIndices(slots, 0L..5L, 60))
  }

  @Test
  fun lineBoundsUseClosesAndCandleBoundsUseWicks() {
    val candles =
      listOf(
        Candle(0L, 60_000L, 100.0, 110.0, 95.0, 105.0, 1.0, ChartTimeframe.FIVE_MINUTES),
        Candle(60_000L, 120_000L, 105.0, 125.0, 102.0, 120.0, 2.0, ChartTimeframe.FIVE_MINUTES),
        Candle(120_000L, 180_000L, 120.0, 121.0, 118.0, 119.0, 1.5, ChartTimeframe.FIVE_MINUTES),
      )
    assertEquals(
      priceBounds(105.0, 120.0),
      visiblePriceBounds(candles, 0..1, includeWicks = false),
    )
    assertEquals(
      priceBounds(95.0, 110.0, 102.0, 125.0),
      visiblePriceBounds(candles, 0..1, includeWicks = true),
    )
  }

  @Test
  fun futureWhitespaceExpandsForProjectedDesktopRoomDrawingsAndStaysZeroSolo() {
    val intervalMs = 300_000L // 5m
    val lastSlot = 1_000L

    // Solo charts keep zero future padding
    assertEquals(
      0L,
      computeFutureWhitespaceSlots(
        lastCandleSlot = lastSlot,
        drawings = emptyList(),
        intervalMs = intervalMs,
        inRoom = false,
      ),
    )

    // In-room default reserves comfortable right margin for live collaboration
    assertEquals(
      DEFAULT_ROOM_FUTURE_SLOTS,
      computeFutureWhitespaceSlots(
        lastCandleSlot = lastSlot,
        drawings = emptyList(),
        intervalMs = intervalMs,
        inRoom = true,
      ),
    )

    // Desktop setup projected 40 bars into the future expands whitespace + 4-bar margin
    val projectedSetup =
      SyncedChartDrawing.PositionSetup(
        id = "tv-proj",
        startTimeMs = (lastSlot - 2L) * intervalMs,
        endTimeMs = (lastSlot + 40L) * intervalMs,
        entryPrice = 100.0,
        targetPrice = 110.0,
        stopPrice = 95.0,
        authorId = "desktop",
      )
    assertEquals(
      44L,
      computeFutureWhitespaceSlots(
        lastCandleSlot = lastSlot,
        drawings = listOf(projectedSetup),
        intervalMs = intervalMs,
        inRoom = true,
      ),
    )

    // Pathological far-future drawing is capped at MAX_FUTURE_WHITESPACE_SLOTS
    val farFuture = projectedSetup.copy(endTimeMs = (lastSlot + 500L) * intervalMs)
    assertEquals(
      MAX_FUTURE_WHITESPACE_SLOTS,
      computeFutureWhitespaceSlots(
        lastCandleSlot = lastSlot,
        drawings = listOf(farFuture),
        intervalMs = intervalMs,
        inRoom = true,
      ),
    )
  }

  @Test
  fun adaptVisibleCandlesForWidthPreventsDesktopZoomFromSquishingPhoneCharts() {
    // 360dp phone: 220 desktop bars clamps to 80 readable candles (4.5dp pitch)
    assertEquals(80.0, adaptVisibleCandlesForWidth(220.0, plotWidthDp = 360f), 1e-6)
    // Reasonable zoom (45 candles) passes through untouched on a 360dp phone
    assertEquals(45.0, adaptVisibleCandlesForWidth(45.0, plotWidthDp = 360f), 1e-6)
    // Wide tablet (900dp) expands tiny 18-bar view to >= 34 bars (26dp max pitch)
    assertEquals(34.0, adaptVisibleCandlesForWidth(18.0, plotWidthDp = 900f), 1e-6)
    // Unmeasured width (< 120dp) safely clamps within global bounds
    assertEquals(240.0, adaptVisibleCandlesForWidth(400.0, plotWidthDp = 0f), 1e-6)
  }

  @Test
  fun clampSyncedRightTimeMsAllowsScrollingIntoFutureWhitespace() {
    val intervalMs = 300_000L
    val firstOpen = 100L * intervalMs
    val lastOpen = 200L * intervalMs
    val futureTarget = 220L * intervalMs

    // With 30 future slots, future target is preserved verbatim
    assertEquals(
      futureTarget,
      clampSyncedRightTimeMs(futureTarget, firstOpen, lastOpen, intervalMs, futureSlots = 30L),
    )
    // Beyond active future buffer, clamps to max buffer edge
    assertEquals(
      230L * intervalMs,
      clampSyncedRightTimeMs(260L * intervalMs, firstOpen, lastOpen, intervalMs, futureSlots = 30L),
    )
    // Earlier than loaded history clamps to firstOpen
    assertEquals(
      firstOpen,
      clampSyncedRightTimeMs(50L * intervalMs, firstOpen, lastOpen, intervalMs, futureSlots = 30L),
    )
  }
}
