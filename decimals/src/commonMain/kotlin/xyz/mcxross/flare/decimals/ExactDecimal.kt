package xyz.mcxross.flare.decimals

enum class DecimalRounding {
  /** Toward zero. */
  DOWN,
  /** Away from zero. */
  UP,
  /** Toward negative infinity. */
  FLOOR,
  /** Toward positive infinity. */
  CEILING,
  HALF_UP,
  HALF_EVEN,
}

/**
 * Exact signed base-10 decimal `unscaled × 10^-scale`, always normalized so trailing fractional
 * zeros are stripped and `0` always has scale `0`.
 */
class ExactDecimal private constructor(val unscaled: Long, val scale: Int) :
  Comparable<ExactDecimal> {

  val signum: Int
    get() = unscaled.compareTo(0L)

  val isZero: Boolean
    get() = unscaled == 0L

  val isInteger: Boolean
    get() = scale == 0

  /** Digits after the decimal point, ignoring trailing zeros. */
  val decimalPlaces: Int
    get() = scale

  /**
   * Significant figures: every digit from the first non-zero one, except an integer's trailing
   * zeros, which are taken as not significant (`123000` has 3).
   */
  val significantFigures: Int
    get() {
      if (unscaled == 0L) return 0
      var magnitude = absoluteUnscaled()
      if (scale == 0) {
        while (magnitude % 10uL == 0uL) magnitude /= 10uL
      }
      return digitCount(magnitude)
    }

  operator fun unaryMinus(): ExactDecimal = of(negateExact(unscaled), scale)

  fun abs(): ExactDecimal = if (unscaled < 0L) -this else this

  operator fun plus(other: ExactDecimal): ExactDecimal {
    val targetScale = maxOf(scale, other.scale)
    return of(addExact(rescaled(targetScale), other.rescaled(targetScale)), targetScale)
  }

  operator fun minus(other: ExactDecimal): ExactDecimal = this + (-other)

  operator fun times(other: ExactDecimal): ExactDecimal {
    var left = unscaled
    var right = other.unscaled
    var resultScale = scale + other.scale
    while (resultScale > 0 && left != 0L && right != 0L) {
      when {
        left % 2L == 0L && right % 5L == 0L -> {
          left /= 2L
          right /= 5L
          resultScale -= 1
        }
        left % 5L == 0L && right % 2L == 0L -> {
          left /= 5L
          right /= 2L
          resultScale -= 1
        }
        else -> break
      }
    }
    return of(multiplyExact(left, right), resultScale)
  }

  /** Divides, truncating toward zero to at most [maxScale] decimal places. */
  fun divideTruncating(other: ExactDecimal, maxScale: Int = MAX_SCALE): ExactDecimal {
    require(other.unscaled != 0L) { "Zero divisor" }
    require(maxScale in 0..MAX_SCALE) { "Decimal scale must be between 0 and $MAX_SCALE" }
    val commonScale = maxOf(scale, other.scale)
    val left = rescaled(commonScale)
    val right = other.rescaled(commonScale)
    if (left == Long.MIN_VALUE || right == Long.MIN_VALUE) {
      throw ArithmeticException("Decimal exceeds 18 digits")
    }
    val numerator = kotlin.math.abs(left)
    val denominator = kotlin.math.abs(right)
    var result = numerator / denominator
    var remainder = numerator % denominator
    var outputScale = 0
    while (remainder != 0L && outputScale < maxScale) {
      if (remainder > Long.MAX_VALUE / 10L) break
      val next = remainder * 10L
      val digit = next / denominator
      if (result > (Long.MAX_VALUE - digit) / 10L) break
      result = result * 10L + digit
      remainder = next % denominator
      outputScale += 1
    }
    require(result != 0L || numerator == 0L) { "Amount below supported precision" }
    return of(if (signum == other.signum) result else -result, outputScale)
  }

  /**
   * Rounds to at most [decimals] places. A negative [decimals] rounds to tens, hundreds and so on,
   * which significant-figure rounding of large integers needs.
   */
  fun roundToDecimals(decimals: Int, rounding: DecimalRounding): ExactDecimal {
    if (decimals >= scale) return this
    val drop = scale - decimals
    // Past 10^18 the divisor no longer fits a Long; every magnitude is then below it.
    val divisor = if (drop <= MAX_SCALE) POWERS_OF_TEN[drop] else null
    val quotient = if (divisor == null) 0L else unscaled / divisor
    val remainder = if (divisor == null) unscaled else unscaled % divisor
    val roundedQuotient =
      if (remainder == 0L) {
        quotient
      } else {
        val sign = if (unscaled < 0L) -1L else 1L
        val awayFromZero =
          when (rounding) {
            DecimalRounding.DOWN -> false
            DecimalRounding.UP -> true
            DecimalRounding.FLOOR -> sign < 0L
            DecimalRounding.CEILING -> sign > 0L
            DecimalRounding.HALF_UP,
            DecimalRounding.HALF_EVEN -> {
              val half = absolute(remainder).compareTo(halfOfPowerOfTen(drop))
              when {
                half > 0 -> true
                half < 0 -> false
                rounding == DecimalRounding.HALF_UP -> true
                else -> quotient % 2L != 0L
              }
            }
          }
        if (awayFromZero) addExact(quotient, sign) else quotient
      }
    return when {
      roundedQuotient == 0L -> ZERO
      decimals >= 0 -> of(roundedQuotient, decimals)
      else -> of(multiplyExact(roundedQuotient, powerOfTen(-decimals)), 0)
    }
  }

  /** Rounds to at most [figures] significant figures. */
  fun roundToSignificantFigures(figures: Int, rounding: DecimalRounding): ExactDecimal {
    if (unscaled == 0L) return this
    return roundToDecimals(decimalsForSignificantFigures(figures), rounding)
  }

  /**
   * The decimal places (negative for tens, hundreds, …) that keep [figures] significant figures of
   * this non-zero value.
   */
  fun decimalsForSignificantFigures(figures: Int): Int {
    require(figures > 0) { "At least one significant figure is required" }
    return figures - digitCount(absoluteUnscaled()) + scale
  }

  override fun compareTo(other: ExactDecimal): Int {
    // Whole parts first, then fractions at a shared scale: a fraction is below 10^scale, so
    // widening it to at most 18 places cannot overflow the way rescaling the whole value can.
    val wholeThis = unscaled / POWERS_OF_TEN[scale]
    val wholeOther = other.unscaled / POWERS_OF_TEN[other.scale]
    if (wholeThis != wholeOther) return wholeThis.compareTo(wholeOther)
    val targetScale = maxOf(scale, other.scale)
    val fractionThis = (unscaled % POWERS_OF_TEN[scale]) * POWERS_OF_TEN[targetScale - scale]
    val fractionOther =
      (other.unscaled % POWERS_OF_TEN[other.scale]) * POWERS_OF_TEN[targetScale - other.scale]
    return fractionThis.compareTo(fractionOther)
  }

  override fun equals(other: Any?): Boolean =
    other is ExactDecimal && unscaled == other.unscaled && scale == other.scale

  override fun hashCode(): Int = 31 * unscaled.hashCode() + scale

  /** Plain notation without trailing zeros, e.g. `0.0012`, `-83108`, `1.5`. */
  override fun toString(): String {
    if (scale == 0) return unscaled.toString()
    val digits = absoluteUnscaled().toString().padStart(scale + 1, '0')
    val split = digits.length - scale
    val sign = if (unscaled < 0L) "-" else ""
    return sign + digits.substring(0, split) + "." + digits.substring(split)
  }

  private fun absoluteUnscaled(): ULong = absolute(unscaled)

  private fun rescaled(targetScale: Int): Long =
    if (targetScale == scale) unscaled else multiplyExact(unscaled, powerOfTen(targetScale - scale))

  companion object {
    /** The most decimal places a value may carry. */
    const val MAX_SCALE: Int = 18

    val ZERO: ExactDecimal = ExactDecimal(0L, 0)
    val ONE: ExactDecimal = ExactDecimal(1L, 0)

    private val POWERS_OF_TEN: LongArray =
      LongArray(MAX_SCALE + 1).also {
        it[0] = 1L
        for (index in 1..MAX_SCALE) it[index] = it[index - 1] * 10L
      }

    /** `unscaled × 10^-scale`, normalized. */
    fun of(unscaled: Long, scale: Int): ExactDecimal {
      if (unscaled == 0L) return ZERO
      var value = unscaled
      var normalizedScale = scale
      while (normalizedScale > 0 && value % 10L == 0L) {
        value /= 10L
        normalizedScale -= 1
      }
      if (normalizedScale < 0) {
        value = multiplyExact(value, powerOfTen(-normalizedScale))
        normalizedScale = 0
      }
      if (normalizedScale > MAX_SCALE) {
        throw ArithmeticException("Decimal exceeds $MAX_SCALE places")
      }
      return ExactDecimal(value, normalizedScale)
    }

    fun of(value: Long): ExactDecimal = of(value, 0)

    fun of(value: Int): ExactDecimal = of(value.toLong(), 0)

    /**
     * Parses plain decimal notation: an optional `-`, digits, and an optional fraction. Exponents,
     * `+`, grouping separators and anything past [maxSignificantDigits] are rejected.
     */
    fun parseOrNull(text: String, maxSignificantDigits: Int = MAX_SCALE): ExactDecimal? {
      val trimmed = text.trim()
      val negative = trimmed.startsWith('-')
      val body = if (negative) trimmed.substring(1) else trimmed
      if (body.isEmpty() || body.count { it == '.' } > 1) return null
      if (!body.all { it.isAsciiDigit() || it == '.' }) return null
      val whole = body.substringBefore('.')
      val fraction = body.substringAfter('.', "").trimEnd('0')
      if (whole.isEmpty() && body.substringAfter('.', "").isEmpty()) return null
      if (fraction.length > MAX_SCALE) return null
      val digits = (whole + fraction).trimStart('0').ifEmpty { "0" }
      if (digits.length > maxSignificantDigits) return null
      val magnitude = digits.toLongOrNull() ?: return null
      return of(if (negative) -magnitude else magnitude, fraction.length)
    }

    fun parse(text: String, maxSignificantDigits: Int = MAX_SCALE): ExactDecimal =
      parseOrNull(text, maxSignificantDigits)
        ?: throw IllegalArgumentException("Invalid decimal: \"$text\"")

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    private fun powerOfTen(exponent: Int): Long {
      if (exponent > MAX_SCALE) throw ArithmeticException("Decimal exceeds 18 digits")
      return POWERS_OF_TEN[exponent]
    }
  }
}

private fun absolute(value: Long): ULong =
  if (value < 0L) (value.inv().toULong() + 1uL) else value.toULong()

/** `10^exponent / 2` for `exponent ≥ 1`; past `ULong` range, a value above every magnitude. */
private fun halfOfPowerOfTen(exponent: Int): ULong {
  var half = 5uL
  repeat(exponent - 1) {
    if (half > ULong.MAX_VALUE / 10uL) return ULong.MAX_VALUE
    half *= 10uL
  }
  return half
}

private fun digitCount(value: ULong): Int {
  var remaining = value
  var count = 1
  while (remaining >= 10uL) {
    remaining /= 10uL
    count += 1
  }
  return count
}

private fun addExact(left: Long, right: Long): Long {
  val result = left + right
  if (((left xor result) and (right xor result)) < 0L) {
    throw ArithmeticException("Decimal exceeds 18 digits")
  }
  return result
}

private fun negateExact(value: Long): Long {
  if (value == Long.MIN_VALUE) throw ArithmeticException("Decimal exceeds 18 digits")
  return -value
}

private fun multiplyExact(left: Long, right: Long): Long {
  if (left == 0L || right == 0L) return 0L
  val result = left * right
  if (
    result / right != left ||
      (left == -1L && right == Long.MIN_VALUE) ||
      (right == -1L && left == Long.MIN_VALUE)
  ) {
    throw ArithmeticException("Decimal exceeds 18 digits")
  }
  return result
}
