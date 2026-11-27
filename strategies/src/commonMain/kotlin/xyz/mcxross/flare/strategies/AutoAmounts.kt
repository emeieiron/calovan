package xyz.mcxross.flare.strategies

import xyz.mcxross.flare.decimals.ExactDecimal

object AutoAmounts {
  fun normalize(value: String): String = ExactAmount.parse(value).toString()

  fun add(left: String, right: String): String =
    (ExactAmount.parse(left) + ExactAmount.parse(right)).toString()

  fun subtract(left: String, right: String): String =
    (ExactAmount.parse(left) - ExactAmount.parse(right)).toString()

  fun multiply(left: String, right: String): String =
    (ExactAmount.parse(left) * ExactAmount.parse(right)).toString()

  fun compare(left: String, right: String): Int =
    ExactAmount.parse(left).compareTo(ExactAmount.parse(right))
}

internal class ExactAmount private constructor(private val raw: ExactDecimal) :
  Comparable<ExactAmount> {
  val coefficient: Long
    get() = raw.unscaled

  val scale: Int
    get() = raw.scale

  val sign: Int
    get() = raw.signum

  fun abs(): ExactAmount = if (coefficient < 0) -this else this

  operator fun unaryMinus(): ExactAmount = checked { wrap(-raw) }

  operator fun minus(other: ExactAmount): ExactAmount = checked { wrap(raw - other.raw) }

  operator fun plus(other: ExactAmount): ExactAmount = checked { wrap(raw + other.raw) }

  operator fun times(other: ExactAmount): ExactAmount = checked { wrap(raw * other.raw) }

  /** Basis allocation truncates toward zero to at most 18 decimals; residual basis stays open. */
  fun divide(other: ExactAmount): ExactAmount = checked { wrap(raw.divideTruncating(other.raw)) }

  override fun compareTo(other: ExactAmount): Int = raw.compareTo(other.raw)

  override fun equals(other: Any?): Boolean = other is ExactAmount && raw == other.raw

  override fun hashCode(): Int = raw.hashCode()

  override fun toString(): String = raw.toString()

  companion object {
    private val STRICT_DECIMAL = Regex("-?[0-9]+(?:\\.[0-9]+)?")

    val ZERO = ExactAmount(ExactDecimal.ZERO)

    fun parse(value: String): ExactAmount {
      require(value.length <= 80 && value.matches(STRICT_DECIMAL)) { "Invalid decimal amount" }
      val negative = value.startsWith('-')
      val parts = value.removePrefix("-").split('.')
      var scale = parts.getOrNull(1)?.length ?: 0
      require(scale <= ExactDecimal.MAX_SCALE) { "More than 18 decimal places" }
      var digits = (parts[0] + parts.getOrElse(1) { "" }).trimStart('0')
      while (scale > 0 && digits.endsWith('0')) {
        digits = digits.dropLast(1)
        scale--
      }
      val coefficient =
        if (digits.isEmpty()) 0L else digits.toLongOrNull() ?: error("Amount overflow")
      return checked { wrap(ExactDecimal.of(if (negative) -coefficient else coefficient, scale)) }
    }

    private fun wrap(decimal: ExactDecimal): ExactAmount {
      require(decimal.unscaled != Long.MIN_VALUE) { "Amount overflow" }
      return ExactAmount(decimal)
    }

    private inline fun <T> checked(block: () -> T): T =
      try {
        block()
      } catch (error: ArithmeticException) {
        throw IllegalArgumentException("Amount overflow", error)
      }
  }
}
