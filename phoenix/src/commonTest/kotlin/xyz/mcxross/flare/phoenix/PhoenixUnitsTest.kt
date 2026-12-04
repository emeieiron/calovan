package xyz.mcxross.flare.phoenix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import xyz.mcxross.flare.phoenix.model.PhoenixSide

class PhoenixUnitsTest {
  @Test
  fun convertsPricesToTicksAcrossAllRoundingModesMatchingOfficialVectors() {
    val cent = PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = 2)
    val bundled = PhoenixMarketUnits(tickSize = 1L, baseLotsDecimals = -4)

    // Exact test vectors from Ellipsis-Labs/rise-public/ts/tests/units.test.ts
    assertEquals(13587L, PhoenixUnits.priceUsdToTicks(135.87, cent, PhoenixRounding.FLOOR))
    assertEquals(13587L, PhoenixUnits.priceUsdToTicks(135.87, cent, PhoenixRounding.CEIL))
    assertEquals(13587L, PhoenixUnits.priceUsdToTicks(135.87, cent, PhoenixRounding.NEAREST))

    assertEquals(13587L, PhoenixUnits.priceUsdToTicks("135.874", cent, PhoenixRounding.FLOOR))
    assertEquals(13588L, PhoenixUnits.priceUsdToTicks("135.874", cent, PhoenixRounding.CEIL))
    assertEquals(13587L, PhoenixUnits.priceUsdToTicks("135.874", cent, PhoenixRounding.NEAREST))

    assertEquals(13587L, PhoenixUnits.priceUsdToTicks(135.875, cent, PhoenixRounding.FLOOR))
    assertEquals(13588L, PhoenixUnits.priceUsdToTicks(135.875, cent, PhoenixRounding.CEIL))
    assertEquals(13588L, PhoenixUnits.priceUsdToTicks(135.875, cent, PhoenixRounding.NEAREST))

    assertEquals(120_000L, PhoenixUnits.priceUsdToTicks("0.000012", bundled, PhoenixRounding.FLOOR))
    assertEquals(1L, PhoenixUnits.priceUsdToTicks("0.00000000015", bundled, PhoenixRounding.FLOOR))
    assertEquals(2L, PhoenixUnits.priceUsdToTicks("0.00000000015", bundled, PhoenixRounding.CEIL))
    assertEquals(
      2L,
      PhoenixUnits.priceUsdToTicks("0.00000000015", bundled, PhoenixRounding.NEAREST),
    )

    assertEquals(1L, PhoenixUnits.priceUsdToTicks(1.5e-10, bundled, PhoenixRounding.FLOOR))
    assertEquals(2L, PhoenixUnits.priceUsdToTicks(1.5e-10, bundled, PhoenixRounding.NEAREST))
    assertEquals(1L, PhoenixUnits.priceUsdToTicks(1.4e-10, bundled, PhoenixRounding.NEAREST))
    assertEquals(1000L, PhoenixUnits.priceUsdToTicks(1e-7, bundled, PhoenixRounding.FLOOR))

    val highUnits = PhoenixMarketUnits(tickSize = 1_000_000L, baseLotsDecimals = 6)
    assertEquals(1_000_000_000_000_000L, PhoenixUnits.priceUsdToTicks(1e21, highUnits))
    assertEquals(13587L, PhoenixUnits.priceUsdToTicks("135.879", cent))
  }

  @Test
  fun roundsOrderPricesBySideAndRejectsZeroTicks() {
    val cent = PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = 2)
    assertEquals(13587L, PhoenixUnits.orderPriceUsdToTicks("135.87", cent, PhoenixSide.Bid))
    assertEquals(13587L, PhoenixUnits.orderPriceUsdToTicks("135.87", cent, PhoenixSide.Ask))
    assertEquals(13587L, PhoenixUnits.orderPriceUsdToTicks("135.874", cent, PhoenixSide.Bid))
    assertEquals(13588L, PhoenixUnits.orderPriceUsdToTicks("135.874", cent, PhoenixSide.Ask))
    assertEquals(1L, PhoenixUnits.orderPriceUsdToTicks("0.004", cent, PhoenixSide.Ask))

    assertFailsWith<IllegalArgumentException> {
      PhoenixUnits.orderPriceUsdToTicks("0.004", cent, PhoenixSide.Bid)
    }
    assertFailsWith<IllegalArgumentException> {
      PhoenixUnits.orderPriceUsdToTicks("0", cent, PhoenixSide.Ask)
    }
  }

  @Test
  fun convertsBaseLotsQuoteLotsAndDisplayDecimalsAccurately() {
    assertEquals(1_000_001L, PhoenixUnits.usdToQuoteLots("1.0000019"))
    assertEquals(25_000_000L, PhoenixUnits.usdToQuoteLots("25.00"))
    assertEquals(25.0, PhoenixUnits.quoteLotsToUsd(25_000_000L))
    assertEquals(25L, PhoenixUnits.baseUnitsToBaseLots("0.25", baseLotsDecimals = 2))
    assertEquals(0.25, PhoenixUnits.baseLotsToBaseUnits(25L, baseLotsDecimals = 2))

    val cent = PhoenixMarketUnits(tickSize = 100L, baseLotsDecimals = 2)
    assertEquals(0.01, PhoenixUnits.displayTickSize(cent), 1e-12)
    assertEquals(2, PhoenixUnits.priceDecimals(cent))
    assertEquals(135.87, PhoenixUnits.ticksToUsd(13587L, cent), 1e-9)

    for (bad in listOf("-1", "1e5", "abc", "", "1.2.3")) {
      assertFailsWith<IllegalArgumentException> { PhoenixUnits.usdToQuoteLots(bad) }
    }
    for (badDouble in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
      assertFailsWith<IllegalArgumentException> { PhoenixUnits.usdToQuoteLots(badDouble) }
    }
  }
}
