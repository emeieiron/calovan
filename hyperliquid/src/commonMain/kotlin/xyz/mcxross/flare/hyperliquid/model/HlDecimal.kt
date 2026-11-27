package xyz.mcxross.flare.hyperliquid.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import xyz.mcxross.flare.decimals.DecimalRounding
import xyz.mcxross.flare.decimals.ExactDecimal

enum class HlRounding {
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

private fun HlRounding.toDecimalRounding(): DecimalRounding =
  when (this) {
    HlRounding.DOWN -> DecimalRounding.DOWN
    HlRounding.UP -> DecimalRounding.UP
    HlRounding.FLOOR -> DecimalRounding.FLOOR
    HlRounding.CEILING -> DecimalRounding.CEILING
    HlRounding.HALF_UP -> DecimalRounding.HALF_UP
    HlRounding.HALF_EVEN -> DecimalRounding.HALF_EVEN
  }

/**
 * An exact decimal, `unscaled × 10^-scale`, always normalized: no trailing fractional zeros and a
 * non-negative scale, so equal values are equal objects and [toString] is Hyperliquid's wire form.
 *
 * Hyperliquid sends and accepts every price and size as a decimal string. This keeps them exact
 * without `Double` and without a big-number dependency. Values are limited to 18 significant digits
 * and 18 decimal places, far beyond any Hyperliquid price, size or notional; arithmetic that would
 * exceed that throws [ArithmeticException] instead of losing precision.
 */
class HlDecimal private constructor(private val raw: ExactDecimal) : Comparable<HlDecimal> {

  val unscaled: Long
    get() = raw.unscaled

  val scale: Int
    get() = raw.scale

  val signum: Int
    get() = raw.signum

  val isZero: Boolean
    get() = raw.isZero

  val isInteger: Boolean
    get() = raw.isInteger

  /** Digits after the decimal point, ignoring trailing zeros. */
  val decimalPlaces: Int
    get() = raw.decimalPlaces

  /**
   * Significant figures: every digit from the first non-zero one, except an integer's trailing
   * zeros, which are taken as not significant (`123000` has 3).
   */
  val significantFigures: Int
    get() = raw.significantFigures

  operator fun unaryMinus(): HlDecimal = HlDecimal(-raw)

  fun abs(): HlDecimal = HlDecimal(raw.abs())

  operator fun plus(other: HlDecimal): HlDecimal = HlDecimal(raw + other.raw)

  operator fun minus(other: HlDecimal): HlDecimal = HlDecimal(raw - other.raw)

  operator fun times(other: HlDecimal): HlDecimal = HlDecimal(raw * other.raw)

  /**
   * Rounds to at most [decimals] places. A negative [decimals] rounds to tens, hundreds and so on,
   * which significant-figure rounding of large integers needs.
   */
  fun roundToDecimals(decimals: Int, rounding: HlRounding): HlDecimal =
    HlDecimal(raw.roundToDecimals(decimals, rounding.toDecimalRounding()))

  /** Rounds to at most [figures] significant figures. */
  fun roundToSignificantFigures(figures: Int, rounding: HlRounding): HlDecimal =
    HlDecimal(raw.roundToSignificantFigures(figures, rounding.toDecimalRounding()))

  /**
   * The decimal places (negative for tens, hundreds, …) that keep [figures] significant figures of
   * this non-zero value.
   */
  internal fun decimalsForSignificantFigures(figures: Int): Int =
    raw.decimalsForSignificantFigures(figures)

  override fun compareTo(other: HlDecimal): Int = raw.compareTo(other.raw)

  override fun equals(other: Any?): Boolean = other is HlDecimal && raw == other.raw

  override fun hashCode(): Int = raw.hashCode()

  /** Plain notation without trailing zeros, e.g. `0.0012`, `-83108`, `1.5`. */
  override fun toString(): String = raw.toString()

  /**
   * The form Hyperliquid's signed actions use: plain notation, trailing zeros stripped and at most
   * eight decimal places. Anything finer cannot be sent, so it is rejected rather than rounded.
   */
  fun toWire(): String {
    if (scale > WIRE_MAX_DECIMALS) {
      throw IllegalArgumentException(
        "$this has more than $WIRE_MAX_DECIMALS decimal places and cannot be sent",
      )
    }
    return toString()
  }

  companion object {
    /** The most decimal places a value may carry. */
    const val MAX_SCALE: Int = ExactDecimal.MAX_SCALE

    /** The most decimal places Hyperliquid's wire format carries. */
    const val WIRE_MAX_DECIMALS: Int = 8

    val ZERO: HlDecimal = HlDecimal(ExactDecimal.ZERO)
    val ONE: HlDecimal = HlDecimal(ExactDecimal.ONE)

    /** `unscaled × 10^-scale`, normalized. */
    fun of(unscaled: Long, scale: Int): HlDecimal = HlDecimal(ExactDecimal.of(unscaled, scale))

    fun of(value: Long): HlDecimal = HlDecimal(ExactDecimal.of(value))

    fun of(value: Int): HlDecimal = HlDecimal(ExactDecimal.of(value))

    /**
     * Parses plain decimal notation: an optional `-`, digits, and an optional fraction. Exponents,
     * `+`, grouping separators and anything past 18 significant digits are rejected.
     */
    fun parse(text: String): HlDecimal = HlDecimal(ExactDecimal.parse(text))

    fun parseOrNull(text: String): HlDecimal? = ExactDecimal.parseOrNull(text)?.let(::HlDecimal)
  }
}

fun String.toHlDecimal(): HlDecimal = HlDecimal.parse(this)

fun String.toHlDecimalOrNull(): HlDecimal? = HlDecimal.parseOrNull(this)

/**
 * Decodes a decimal sent as either a JSON string or a JSON number, keeping its exact value as text.
 * Vault details send some figures (`apr`, `leaderFraction`) as numbers, which may use exponent
 * notation (`6.645107064126772e-7`); those are rewritten in plain notation, digit for digit.
 */
object DecimalTextSerializer : KSerializer<String> {
  override val descriptor: SerialDescriptor =
    PrimitiveSerialDescriptor("HyperliquidDecimalText", PrimitiveKind.STRING)

  override fun deserialize(decoder: Decoder): String {
    if (decoder !is JsonDecoder) return decoder.decodeString()
    val element = decoder.decodeJsonElement()
    if (element !is JsonPrimitive || element is JsonNull) {
      throw SerializationException("Expected a decimal, found $element")
    }
    return if (element.isString) element.content else plainNumberText(element.content)
  }

  override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
}

/** Rewrites a JSON number such as `-1.25E-3` as `-0.00125`, without going through `Double`. */
internal fun plainNumberText(number: String): String {
  val exponentAt = number.indexOfFirst { it == 'e' || it == 'E' }
  if (exponentAt < 0) return number
  val exponent =
    number.substring(exponentAt + 1).removePrefix("+").toIntOrNull()
      ?: throw SerializationException("Invalid number $number")
  val mantissa = number.substring(0, exponentAt)
  val negative = mantissa.startsWith('-')
  val unsigned = mantissa.removePrefix("-")
  val whole = unsigned.substringBefore('.')
  val fraction = unsigned.substringAfter('.', "")
  val digits = whole + fraction
  if (digits.isEmpty() || !digits.all { it in '0'..'9' }) {
    throw SerializationException("Invalid number $number")
  }
  // The decimal point sits after `whole.length + exponent` digits.
  val point = whole.length + exponent
  val plain =
    when {
      point <= 0 -> "0." + "0".repeat(-point) + digits
      point >= digits.length -> digits + "0".repeat(point - digits.length)
      else -> digits.substring(0, point) + "." + digits.substring(point)
    }
  val trimmedWhole = plain.substringBefore('.').trimStart('0').ifEmpty { "0" }
  val trimmedFraction = plain.substringAfter('.', "")
  val text = if (trimmedFraction.isEmpty()) trimmedWhole else "$trimmedWhole.$trimmedFraction"
  return if (negative) "-$text" else text
}
