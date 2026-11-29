package xyz.mcxross.flare.feature.trade

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.testing.AcceptingOrderRules
import xyz.mcxross.flare.venue.model.Market
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderBookLevel
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType

class OrderRiskSizingTest {
  @Test
  fun computesLongAndShortRiskBasedSize() {
    val longSize =
      computeRiskBasedSize(
        entryPrice = 100.0,
        stopPrice = 95.0,
        side = OrderSide.BUY,
        riskUsd = 50.0,
        sizeDecimals = 2,
      )
    assertEquals("10", longSize)

    val shortSize =
      computeRiskBasedSize(
        entryPrice = 100.0,
        stopPrice = 104.0,
        side = OrderSide.SELL,
        riskUsd = 25.0,
        sizeDecimals = 3,
      )
    assertEquals("6.25", shortSize)
  }

  @Test
  fun rejectsInvalidStopSideAndClampsMaxSize() {
    assertNull(
      computeRiskBasedSize(
        entryPrice = 100.0,
        stopPrice = 102.0,
        side = OrderSide.BUY,
        riskUsd = 50.0,
        sizeDecimals = 2,
      ),
    )
    assertNull(
      computeRiskBasedSize(
        entryPrice = 100.0,
        stopPrice = 98.0,
        side = OrderSide.SELL,
        riskUsd = 50.0,
        sizeDecimals = 2,
      ),
    )
    assertEquals(
      "3.5",
      computeRiskBasedSize(
        entryPrice = 100.0,
        stopPrice = 95.0,
        side = OrderSide.BUY,
        riskUsd = 1000.0,
        sizeDecimals = 2,
        maxSize = 3.5,
      ),
    )
  }

  @Test
  fun computesEstimatedLiquidationAndExitsForPerpsOnly() {
    val perp =
      Market(
        id = "SOL-PERP",
        symbol = "SOL",
        displayName = "SOL-USD",
        kind = MarketKind.PERP,
        category = "crypto",
        priceDecimals = 2,
        sizeDecimals = 2,
        maxLeverage = 20,
        isolatedOnly = false,
        rules = AcceptingOrderRules,
      )
    val state =
      TradeUiState(
        quote =
          MarketQuote(
            market = perp,
            markPrice = 100.0,
            changePercent24h = 0.0,
            volume24h = 0.0,
            openInterest = 0.0,
          ),
        marketDetails =
          MarketDetails(
            orderBook =
              OrderBook(
                marketId = "SOL-PERP",
                bids = listOf(OrderBookLevel("99.9", "10")),
                asks = listOf(OrderBookLevel("100.0", "10")),
              ),
          ),
        orderType = OrderType.MARKET,
        sizeInput = "2",
        leverage = 10,
        takeProfitInput = "120",
        stopLossInput = "95",
      )
    val est = state.orderEstimate(OrderSide.BUY)
    assertNotNull(est)
    assertEquals(40.0, est.profit!!, 1e-6)
    assertEquals(-10.0, est.loss!!, 1e-6)
    // entry * (1 - 1/10 + 0.005) = 90.5
    assertEquals(90.5, est.estLiquidationPrice!!, 1e-6)

    val spotState =
      state.copy(
        quote = state.quote!!.copy(market = perp.copy(kind = MarketKind.SPOT)),
      )
    assertNull(spotState.orderEstimate(OrderSide.BUY)?.estLiquidationPrice)
  }
}
