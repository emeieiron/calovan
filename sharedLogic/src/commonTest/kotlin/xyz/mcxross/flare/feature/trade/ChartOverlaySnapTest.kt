package xyz.mcxross.flare.feature.trade

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe

class ChartOverlaySnapTest {
  private val metrics =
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
      minY = 90.0,
      maxY = 110.0,
      intervalMs = 60_000L,
    )

  @Test
  fun snapsToCandleWickAndHorizontalLevelWithinThreshold() {
    val candle =
      Candle(
        openTimeMs = 120_000L,
        closeTimeMs = 180_000L,
        open = 100.0,
        high = 106.0,
        low = 94.0,
        close = 102.0,
        volume = 10.0,
        timeframe = ChartTimeframe.ONE_MINUTE,
      )
    // 20 USD over 200 px => 10 px per USD. 105.5 is 5 px away from 106.0 high.
    val wickSnap =
      snapPriceToChartTarget(
        rawPrice = 105.5,
        metrics = metrics,
        candles = listOf(candle),
        levelPrices = emptyList(),
        thresholdPx = 10f,
        nearTimeMs = 120_000L,
      )
    assertTrue(wickSnap.snapped)
    assertEquals(106.0, wickSnap.price, 1e-6)
    assertEquals(120_000L, wickSnap.anchorTimeMs)

    val far =
      snapPriceToChartTarget(
        rawPrice = 108.5,
        metrics = metrics,
        candles = emptyList(),
        levelPrices = listOf(100.0),
        thresholdPx = 10f,
      )
    assertFalse(far.snapped)
    assertEquals(108.5, far.price, 1e-6)
  }
}
