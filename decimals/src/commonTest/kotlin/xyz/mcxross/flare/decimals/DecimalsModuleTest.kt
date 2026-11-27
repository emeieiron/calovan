package xyz.mcxross.flare.decimals

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DecimalsModuleTest {
  @Test
  fun decimalUnitsParsesExactUnsignedAmounts() {
    assertEquals(567_000uL, decimalUnits("5.67", "price", 5).getOrThrow())
    assertEquals(0uL, decimalUnits("0.00", "price", 2).getOrThrow())
    assertTrue(decimalUnits("-1", "price", 2).isFailure)
    assertTrue(decimalUnits("1.234", "price", 2).isFailure)
  }

  @Test
  fun decimalUnitsSupportsStrictAndTrailingZeroOverflowOptions() {
    assertEquals(
      1_500_000uL,
      decimalUnits(
          "1.50000000",
          "Quantity",
          6,
          allowTrailingZeroOverflow = true,
          strictFormat = true,
        )
        .getOrThrow(),
    )
    assertTrue(
      decimalUnits(
          "1.50000001",
          "Quantity",
          6,
          allowTrailingZeroOverflow = true,
          strictFormat = true,
        )
        .isFailure,
    )
    assertTrue(
      decimalUnits(" 1.5", "Quantity", 6, allowTrailingZeroOverflow = true, strictFormat = true)
        .isFailure,
    )
    assertTrue(
      decimalUnits(".5", "Quantity", 6, allowTrailingZeroOverflow = true, strictFormat = true)
        .isFailure,
    )
  }

  @Test
  fun formatsUnitsWithAndWithoutTrailingZeros() {
    assertEquals("5.67", 567_000uL.toDecimalString(5))
    assertEquals("5.67000", 567_000uL.toDecimalString(5, stripTrailingZeros = false))
    assertEquals("42", 42uL.toDecimalString(0))
  }

  @Test
  fun exactDecimalHandlesArithmeticAndFactorCancellation() {
    assertEquals(
      "800",
      (ExactDecimal.parse("0.010000000000000000") * ExactDecimal.parse("80000.000000000000000000"))
        .toString(),
    )
    assertEquals("1", (ExactDecimal.parse("125") * ExactDecimal.parse("0.008")).toString())
    assertEquals("0.3", (ExactDecimal.parse("0.1") + ExactDecimal.parse("0.2")).toString())
    assertEquals("-0.1", (ExactDecimal.parse("0.2") - ExactDecimal.parse("0.3")).toString())
    assertEquals(
      "0.001",
      ExactDecimal.parse("0.005").divideTruncating(ExactDecimal.parse("5")).toString(),
    )
  }

  @Test
  fun exactDecimalRoundsAndComparesWithoutOverflow() {
    assertEquals(
      "1.02",
      ExactDecimal.parse("1.015").roundToDecimals(2, DecimalRounding.HALF_EVEN).toString(),
    )
    assertEquals(
      "100000",
      ExactDecimal.parse("99999.5")
        .roundToSignificantFigures(5, DecimalRounding.HALF_UP)
        .toString(),
    )
    assertTrue(
      ExactDecimal.parse("999999999999999999") > ExactDecimal.parse("0.999999999999999999"),
    )
    assertNull(ExactDecimal.parseOrNull("1e5"))
    assertFailsWith<ArithmeticException> {
      ExactDecimal.of(Long.MAX_VALUE) + ExactDecimal.ONE
    }
  }
}
