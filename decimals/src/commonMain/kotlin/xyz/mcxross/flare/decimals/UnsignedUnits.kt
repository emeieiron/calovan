package xyz.mcxross.flare.decimals

private val STRICT_UNSIGNED_DECIMAL = Regex("[0-9]+(?:\\.[0-9]+)?")

/**
 * [value] as a whole number of 10^-[decimals] units, exactly. [field] names the input in errors, as
 * in "Take profit supports at most 2 decimal places".
 */
fun decimalUnits(
  value: String,
  field: String,
  decimals: Int,
  allowTrailingZeroOverflow: Boolean = false,
  strictFormat: Boolean = false,
): Result<ULong> = runCatching {
  require(decimals in 0..18) { "$field uses an unsupported precision" }
  val whole: String
  val fraction: String
  if (strictFormat) {
    require(value.matches(STRICT_UNSIGNED_DECIMAL)) { "Invalid decimal quantity" }
    val parts = value.split('.')
    whole = parts[0]
    fraction = parts.getOrElse(1) { "" }
  } else {
    val normalized = value.trim()
    require(normalized.isNotEmpty()) { "$field is required" }
    require(normalized.none { it == 'e' || it == 'E' }) {
      "$field must not use exponent notation"
    }
    require(normalized.count { it == '.' } <= 1) { "$field is not a decimal number" }
    require(normalized.all { it.isDigit() || it == '.' }) { "$field must be positive" }

    val parts = normalized.split('.', limit = 2)
    whole = parts[0].ifEmpty { "0" }
    fraction = parts.getOrElse(1) { "" }
  }

  val scaledFraction =
    if (allowTrailingZeroOverflow) {
      require(fraction.length <= decimals || fraction.drop(decimals).all { it == '0' }) {
        "$field supports at most $decimals decimal places"
      }
      fraction.take(decimals).padEnd(decimals, '0')
    } else {
      require(fraction.length <= decimals) { "$field supports at most $decimals decimal places" }
      fraction.padEnd(decimals, '0')
    }

  val digits =
    (whole.trimStart('0').ifEmpty { "0" } + scaledFraction).trimStart('0').ifEmpty { "0" }
  digits.toULongOrNull() ?: error("$field exceeds u64")
}

/** Whole units of 10^-[decimals] as decimal text: 1050 at 2 decimals reads "10.5". */
fun ULong.toDecimalString(decimals: Int, stripTrailingZeros: Boolean = true): String {
  require(decimals >= 0)
  if (decimals == 0) return toString()
  val digits = toString().padStart(decimals + 1, '0')
  val whole = digits.dropLast(decimals)
  val rawFraction = digits.takeLast(decimals)
  val fraction = if (stripTrailingZeros) rawFraction.trimEnd('0') else rawFraction
  return if (fraction.isEmpty()) whole else "$whole.$fraction"
}
