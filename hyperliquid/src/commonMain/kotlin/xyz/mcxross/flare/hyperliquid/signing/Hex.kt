package xyz.mcxross.flare.hyperliquid.signing

/** Lower-case hex with a `0x` prefix. */
internal fun ByteArray.toHex0x(): String = "0x" + toHexDigits()

/** Lower-case hex without a prefix. */
internal fun ByteArray.toHexDigits(): String {
  val out = StringBuilder(size * 2)
  for (byte in this) {
    val value = byte.toInt() and 0xff
    out.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0f])
  }
  return out.toString()
}

/** ASCII bytes of `0x` followed by lower-case hex digits, avoiding any [String] intermediate. */
internal fun ByteArray.toHex0xBytes(): ByteArray {
  val out = ByteArray(2 + size * 2)
  out[0] = '0'.code.toByte()
  out[1] = 'x'.code.toByte()
  for (index in indices) {
    val value = this[index].toInt() and 0xff
    out[2 + 2 * index] = HEX_DIGITS[value ushr 4].code.toByte()
    out[2 + 2 * index + 1] = HEX_DIGITS[value and 0x0f].code.toByte()
  }
  return out
}

/**
 * Decodes hex with or without a `0x` prefix. Throws [IllegalArgumentException] for an odd length or
 * a non-hex character, without echoing the input (it may be key material).
 */
internal fun decodeHex(value: String, what: String = "hex"): ByteArray {
  val trimmed = value.trim()
  val digits =
    if (trimmed.startsWith("0x") || trimmed.startsWith("0X")) trimmed.drop(2) else trimmed
  require(digits.length % 2 == 0) { "$what must have an even number of hex digits" }
  val out = ByteArray(digits.length / 2)
  try {
    for (index in out.indices) {
      val high = hexValue(digits[2 * index])
      val low = hexValue(digits[2 * index + 1])
      require(high >= 0 && low >= 0) { "$what must be hex" }
      out[index] = ((high shl 4) or low).toByte()
    }
    return out
  } catch (error: Throwable) {
    out.fill(0)
    throw error
  }
}

/**
 * Decodes ASCII hex bytes with optional surrounding whitespace and optional `0x` prefix directly
 * without allocating a [String]. Wipes any partial output on validation failure.
 */
fun decodeHexBytes(bytes: ByteArray, what: String = "hex"): ByteArray {
  var start = 0
  var end = bytes.size
  while (start < end && (bytes[start].toInt() and 0xff) <= 0x20) start++
  while (end > start && (bytes[end - 1].toInt() and 0xff) <= 0x20) end--
  if (
    end - start >= 2 &&
      bytes[start] == '0'.code.toByte() &&
      (bytes[start + 1] == 'x'.code.toByte() || bytes[start + 1] == 'X'.code.toByte())
  ) {
    start += 2
  }
  val digitCount = end - start
  require(digitCount % 2 == 0) { "$what must have an even number of hex digits" }
  val out = ByteArray(digitCount / 2)
  try {
    for (index in out.indices) {
      val high = hexValue((bytes[start + 2 * index].toInt() and 0xff).toChar())
      val low = hexValue((bytes[start + 2 * index + 1].toInt() and 0xff).toChar())
      require(high >= 0 && low >= 0) { "$what must be hex" }
      out[index] = ((high shl 4) or low).toByte()
    }
    return out
  } catch (error: Throwable) {
    out.fill(0)
    throw error
  }
}

private fun hexValue(char: Char): Int =
  when (char) {
    in '0'..'9' -> char - '0'
    in 'a'..'f' -> char - 'a' + 10
    in 'A'..'F' -> char - 'A' + 10
    else -> -1
  }

private const val HEX_DIGITS = "0123456789abcdef"
