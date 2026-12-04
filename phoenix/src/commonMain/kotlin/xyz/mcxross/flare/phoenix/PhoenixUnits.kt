package xyz.mcxross.flare.phoenix

import kotlin.math.abs
import kotlin.math.pow
import xyz.mcxross.flare.phoenix.model.PhoenixSide

enum class PhoenixRounding {
  FLOOR,
  CEIL,
  NEAREST,
}

data class PhoenixMarketUnits(
  val tickSize: Long,
  val baseLotsDecimals: Int,
)

/**
 * Exact unit conversions between human-readable USD/base values and Phoenix on-chain ticks, base
 * lots, and quote lots. Mirrors `Ellipsis-Labs/rise-public/ts/src/units.ts`.
 *
 * Uses exact base-10 string parsing and arbitrary-precision non-negative integer arithmetic so
 * floating-point noise never shifts a tick or drops a lot.
 */
object PhoenixUnits {
  const val QUOTE_DECIMALS: Int = 6
  const val QUOTE_LOTS_PER_USD: Long = 1_000_000L
  const val BPS_DENOMINATOR: Long = 10_000L

  internal data class ParsedDecimal(val digits: UnsignedBigInt, val scale: Int)

  internal fun parseNonNegativeDecimal(raw: String, fieldName: String): ParsedDecimal {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "$fieldName must be a non-negative decimal" }
    require(!trimmed.startsWith("-")) { "$fieldName must be non-negative: '$raw'" }
    val unsigned = trimmed.removePrefix("+")
    require(unsigned.isNotEmpty()) { "$fieldName must be a non-negative decimal" }
    // Reject scientific notation in string inputs, matching rise-public/ts/src/units.ts.
    require(unsigned.none { it == 'e' || it == 'E' }) {
      "$fieldName does not accept scientific notation strings: '$raw'"
    }
    val parts = unsigned.split('.')
    require(parts.size <= 2) { "$fieldName is not a valid decimal: '$raw'" }
    val intPart = parts[0]
    val fracPart = parts.getOrElse(1) { "" }
    require(intPart.isNotEmpty() || fracPart.isNotEmpty()) { "$fieldName is not a valid decimal" }
    require(intPart.all { it in '0'..'9' } && fracPart.all { it in '0'..'9' }) {
      "$fieldName contains invalid characters: '$raw'"
    }
    val combined = (intPart + fracPart).trimStart('0').ifEmpty { "0" }
    val scale = if (combined == "0") 0 else fracPart.length
    return ParsedDecimal(UnsignedBigInt.parse(combined), scale)
  }

  internal fun parseNonNegativeDouble(value: Double, fieldName: String): ParsedDecimal {
    require(value.isFinite() && value >= 0.0) { "$fieldName must be finite and non-negative" }
    if (value == 0.0) return ParsedDecimal(UnsignedBigInt.ZERO, 0)
    // Expand scientific notation produced by Double.toString() (e.g. "1.5E-10" or "1.0E21").
    val s = value.toString()
    val eIdx = s.indexOfFirst { it == 'e' || it == 'E' }
    if (eIdx < 0) return parseNonNegativeDecimal(s, fieldName)
    val mantissa = s.substring(0, eIdx)
    val exp = s.substring(eIdx + 1).toInt()
    val dotIdx = mantissa.indexOf('.')
    val digitsStr =
      (if (dotIdx >= 0) mantissa.removeRange(dotIdx, dotIdx + 1) else mantissa)
        .trimStart('0')
        .ifEmpty { "0" }
    val fracDigits = if (dotIdx >= 0) mantissa.length - dotIdx - 1 else 0
    val netExp = exp - fracDigits
    return if (netExp >= 0) {
      ParsedDecimal(UnsignedBigInt.parse(digitsStr + "0".repeat(netExp)), 0)
    } else {
      ParsedDecimal(UnsignedBigInt.parse(digitsStr), -netExp)
    }
  }

  fun usdToQuoteLots(usd: String, rounding: PhoenixRounding = PhoenixRounding.FLOOR): Long =
    usdToQuoteLots(parseNonNegativeDecimal(usd, "usd"), rounding)

  fun usdToQuoteLots(usd: Double, rounding: PhoenixRounding = PhoenixRounding.FLOOR): Long =
    usdToQuoteLots(parseNonNegativeDouble(usd, "usd"), rounding)

  private fun usdToQuoteLots(parsed: ParsedDecimal, rounding: PhoenixRounding): Long {
    val shift = QUOTE_DECIMALS - parsed.scale
    return scaleAndRoundToLong(parsed.digits, shift, UnsignedBigInt.ONE, rounding)
  }

  fun quoteLotsToUsd(quoteLots: Long): Double = quoteLots.toDouble() / QUOTE_LOTS_PER_USD.toDouble()

  fun baseUnitsToBaseLots(
    baseUnits: String,
    baseLotsDecimals: Int,
    rounding: PhoenixRounding = PhoenixRounding.FLOOR,
  ): Long =
    baseUnitsToBaseLots(parseNonNegativeDecimal(baseUnits, "baseUnits"), baseLotsDecimals, rounding)

  fun baseUnitsToBaseLots(
    baseUnits: Double,
    baseLotsDecimals: Int,
    rounding: PhoenixRounding = PhoenixRounding.FLOOR,
  ): Long =
    baseUnitsToBaseLots(parseNonNegativeDouble(baseUnits, "baseUnits"), baseLotsDecimals, rounding)

  private fun baseUnitsToBaseLots(
    parsed: ParsedDecimal,
    baseLotsDecimals: Int,
    rounding: PhoenixRounding,
  ): Long {
    val shift = baseLotsDecimals - parsed.scale
    return scaleAndRoundToLong(parsed.digits, shift, UnsignedBigInt.ONE, rounding)
  }

  fun baseLotsToBaseUnits(baseLots: Long, baseLotsDecimals: Int): Double =
    baseLots.toDouble() / 10.0.pow(baseLotsDecimals)

  /**
   * Converts a USD price into Phoenix ticks: `ticks = priceUsd * 10^6 / (tickSize *
   * 10^baseLotsDecimals)`.
   */
  fun priceUsdToTicks(
    priceUsd: String,
    units: PhoenixMarketUnits,
    rounding: PhoenixRounding = PhoenixRounding.FLOOR,
  ): Long = priceUsdToTicks(parseNonNegativeDecimal(priceUsd, "priceUsd"), units, rounding)

  fun priceUsdToTicks(
    priceUsd: Double,
    units: PhoenixMarketUnits,
    rounding: PhoenixRounding = PhoenixRounding.FLOOR,
  ): Long = priceUsdToTicks(parseNonNegativeDouble(priceUsd, "priceUsd"), units, rounding)

  private fun priceUsdToTicks(
    parsed: ParsedDecimal,
    units: PhoenixMarketUnits,
    rounding: PhoenixRounding,
  ): Long {
    require(units.tickSize > 0L) { "tickSize must be positive" }
    // ticks = (digits * 10^-scale) * 10^(6 - baseLotsDecimals) / tickSize
    val shift = QUOTE_DECIMALS - units.baseLotsDecimals - parsed.scale
    return scaleAndRoundToLong(
      parsed.digits,
      shift,
      UnsignedBigInt.fromLong(units.tickSize),
      rounding,
    )
  }

  /**
   * Converts an order price in USD into Phoenix ticks using side-aware conservative rounding
   * (`FLOOR` for bids, `CEIL` for asks) and rejects 0 ticks.
   */
  fun orderPriceUsdToTicks(
    priceUsd: String,
    units: PhoenixMarketUnits,
    side: PhoenixSide,
  ): Long {
    val rounding = if (side == PhoenixSide.Bid) PhoenixRounding.FLOOR else PhoenixRounding.CEIL
    val ticks = priceUsdToTicks(priceUsd, units, rounding)
    require(ticks > 0L) { "order price must be at least one tick" }
    return ticks
  }

  fun orderPriceUsdToTicks(
    priceUsd: Double,
    units: PhoenixMarketUnits,
    side: PhoenixSide,
  ): Long {
    val rounding = if (side == PhoenixSide.Bid) PhoenixRounding.FLOOR else PhoenixRounding.CEIL
    val ticks = priceUsdToTicks(priceUsd, units, rounding)
    require(ticks > 0L) { "order price must be at least one tick" }
    return ticks
  }

  fun ticksToUsd(ticks: Long, units: PhoenixMarketUnits): Double =
    ticks.toDouble() * displayTickSize(units)

  /** USD step per single tick: `tickSize * 10^(baseLotsDecimals - 6)`. */
  fun displayTickSize(units: PhoenixMarketUnits): Double =
    units.tickSize.toDouble() * 10.0.pow(units.baseLotsDecimals - QUOTE_DECIMALS)

  /** Base-unit step per single lot: `10^(-baseLotsDecimals)`. */
  fun baseLotStepSize(baseLotsDecimals: Int): Double = 10.0.pow(-baseLotsDecimals)

  /** Human decimal places to display for market prices derived from tick size. */
  fun priceDecimals(units: PhoenixMarketUnits): Int {
    val step = displayTickSize(units)
    if (!step.isFinite() || step <= 0.0) return 2
    if (step >= 1.0) return 0
    // Count fractional decimal places needed to represent the exact tick size.
    var exp = QUOTE_DECIMALS - units.baseLotsDecimals
    var t = units.tickSize
    while (exp > 0 && t % 10L == 0L) {
      t /= 10L
      exp -= 1
    }
    return exp.coerceIn(0, 10)
  }

  fun sizeDecimals(baseLotsDecimals: Int): Int = baseLotsDecimals.coerceIn(0, 8)

  private fun scaleAndRoundToLong(
    numeratorBase: UnsignedBigInt,
    pow10Shift: Int,
    divisorBase: UnsignedBigInt,
    rounding: PhoenixRounding,
  ): Long {
    val (num, den) =
      if (pow10Shift >= 0) {
        numeratorBase.mulPow10(pow10Shift) to divisorBase
      } else {
        numeratorBase to divisorBase.mulPow10(abs(pow10Shift))
      }
    val (quotient, remainder) = num.divRem(den)
    val adjusted =
      when (rounding) {
        PhoenixRounding.FLOOR -> quotient
        PhoenixRounding.CEIL -> if (remainder.isZero) quotient else quotient.addOne()
        PhoenixRounding.NEAREST -> {
          if (remainder.isZero) quotient
          else {
            val twiceRem = remainder.mulSmall(2)
            if (twiceRem >= den) quotient.addOne() else quotient
          }
        }
      }
    return adjusted.toLongExact()
  }

  /**
   * Minimal base-10^9 unsigned big integer for exact tick/lot conversions without JVM `BigInteger`.
   */
  internal class UnsignedBigInt private constructor(private val limbs: IntArray) :
    Comparable<UnsignedBigInt> {
    val isZero: Boolean
      get() = limbs.isEmpty()

    fun mulSmall(factor: Int): UnsignedBigInt {
      require(factor >= 0)
      if (isZero || factor == 0) return ZERO
      if (factor == 1) return this
      val out = IntArray(limbs.size + 1)
      var carry = 0L
      val f = factor.toLong()
      for (i in limbs.indices) {
        val prod = limbs[i].toLong() * f + carry
        out[i] = (prod % BASE).toInt()
        carry = prod / BASE
      }
      if (carry > 0L) out[limbs.size] = carry.toInt()
      return normalize(out)
    }

    fun mulPow10(exp: Int): UnsignedBigInt {
      if (isZero || exp == 0) return this
      var cur = this
      var remaining = exp
      while (remaining >= 9) {
        val shifted = IntArray(cur.limbs.size + 1)
        cur.limbs.copyInto(shifted, destinationOffset = 1)
        cur = UnsignedBigInt(shifted)
        remaining -= 9
      }
      if (remaining > 0) {
        cur = cur.mulSmall(POW10[remaining])
      }
      return cur
    }

    fun addOne(): UnsignedBigInt {
      val out = IntArray(limbs.size + 1)
      var carry = 1L
      for (i in limbs.indices) {
        val sum = limbs[i].toLong() + carry
        if (sum >= BASE) {
          out[i] = (sum - BASE).toInt()
          carry = 1L
        } else {
          out[i] = sum.toInt()
          carry = 0L
        }
      }
      if (carry > 0L) out[limbs.size] = carry.toInt()
      return normalize(out)
    }

    fun divRem(divisor: UnsignedBigInt): Pair<UnsignedBigInt, UnsignedBigInt> {
      require(!divisor.isZero) { "Division by zero" }
      if (this < divisor) return ZERO to this
      if (divisor.limbs.size == 1) {
        val d = divisor.limbs[0].toLong()
        val q = IntArray(limbs.size)
        var rem = 0L
        for (i in limbs.lastIndex downTo 0) {
          val cur = rem * BASE + limbs[i].toLong()
          q[i] = (cur / d).toInt()
          rem = cur % d
        }
        return normalize(q) to fromLong(rem)
      }
      // Binary long division in base 10^9 limbs (simple, exact, small bit-counts for prices).
      var q = ZERO
      var r = ZERO
      val decimal = toDecimalString()
      val qDigits = StringBuilder(decimal.length)
      for (ch in decimal) {
        r = r.mulSmall(10).addSmall(ch - '0')
        var digit = 0
        while (r >= divisor) {
          r = r.subtract(divisor)
          digit += 1
        }
        qDigits.append(('0'.code + digit).toChar())
      }
      q = parse(qDigits.toString())
      return q to r
    }

    private fun addSmall(v: Int): UnsignedBigInt {
      if (v == 0) return this
      val out = IntArray(limbs.size + 1)
      var carry = v.toLong()
      for (i in limbs.indices) {
        val sum = limbs[i].toLong() + carry
        out[i] = (sum % BASE).toInt()
        carry = sum / BASE
      }
      if (carry > 0L) out[limbs.size] = carry.toInt()
      return normalize(out)
    }

    private fun subtract(other: UnsignedBigInt): UnsignedBigInt {
      val out = IntArray(limbs.size)
      var borrow = 0L
      for (i in limbs.indices) {
        val o = if (i < other.limbs.size) other.limbs[i].toLong() else 0L
        var diff = limbs[i].toLong() - o - borrow
        if (diff < 0L) {
          diff += BASE
          borrow = 1L
        } else {
          borrow = 0L
        }
        out[i] = diff.toInt()
      }
      return normalize(out)
    }

    override fun compareTo(other: UnsignedBigInt): Int {
      if (limbs.size != other.limbs.size) return limbs.size.compareTo(other.limbs.size)
      for (i in limbs.lastIndex downTo 0) {
        val c = limbs[i].compareTo(other.limbs[i])
        if (c != 0) return c
      }
      return 0
    }

    fun toLongExact(): Long {
      var acc = 0L
      for (i in limbs.lastIndex downTo 0) {
        if (acc > (Long.MAX_VALUE - limbs[i]) / BASE) {
          throw ArithmeticException("Value exceeds signed 64-bit integer range")
        }
        acc = acc * BASE + limbs[i].toLong()
      }
      return acc
    }

    fun toDecimalString(): String {
      if (isZero) return "0"
      val sb = StringBuilder(limbs.size * 9)
      sb.append(limbs.last())
      for (i in limbs.lastIndex - 1 downTo 0) {
        val s = limbs[i].toString()
        for (pad in 0 until (9 - s.length)) sb.append('0')
        sb.append(s)
      }
      return sb.toString()
    }

    companion object {
      private const val BASE: Long = 1_000_000_000L
      private val POW10 =
        intArrayOf(1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000)

      val ZERO: UnsignedBigInt = UnsignedBigInt(IntArray(0))
      val ONE: UnsignedBigInt = UnsignedBigInt(intArrayOf(1))

      fun fromLong(v: Long): UnsignedBigInt {
        require(v >= 0L)
        if (v == 0L) return ZERO
        val parts = mutableListOf<Int>()
        var rem = v
        while (rem > 0L) {
          parts += (rem % BASE).toInt()
          rem /= BASE
        }
        return UnsignedBigInt(parts.toIntArray())
      }

      fun parse(digits: String): UnsignedBigInt {
        val trimmed = digits.trimStart('0')
        if (trimmed.isEmpty()) return ZERO
        val limbCount = (trimmed.length + 8) / 9
        val limbs = IntArray(limbCount)
        var end = trimmed.length
        var idx = 0
        while (end > 0) {
          val start = (end - 9).coerceAtLeast(0)
          limbs[idx++] = trimmed.substring(start, end).toInt()
          end = start
        }
        return normalize(limbs)
      }

      private fun normalize(limbs: IntArray): UnsignedBigInt {
        var len = limbs.size
        while (len > 0 && limbs[len - 1] == 0) len -= 1
        return if (len == 0) ZERO else UnsignedBigInt(limbs.copyOf(len))
      }
    }
  }
}
