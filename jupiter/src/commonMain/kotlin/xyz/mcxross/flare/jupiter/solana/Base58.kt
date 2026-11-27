package xyz.mcxross.flare.jupiter.solana

import kotlin.jvm.JvmStatic

/** Bitcoin/Solana Base58 codec and validated 32-byte [SolanaAddress] wrapper. */
object Base58 {
  private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
  private val INDEXES =
    IntArray(128) { -1 }
      .apply {
        for (i in ALPHABET.indices) {
          this[ALPHABET[i].code] = i
        }
      }

  fun encode(input: ByteArray): String {
    if (input.isEmpty()) return ""
    var zeros = 0
    while (zeros < input.size && input[zeros].toInt() == 0) {
      zeros++
    }
    val copy = input.copyOf()
    val encoded = CharArray(copy.size * 2)
    var outputStart = encoded.size
    var inputStart = zeros
    while (inputStart < copy.size) {
      val remainder = divmod(copy, inputStart, 256, 58)
      if (copy[inputStart].toInt() == 0) {
        inputStart++
      }
      encoded[--outputStart] = ALPHABET[remainder]
    }
    while (outputStart < encoded.size && encoded[outputStart] == ALPHABET[0]) {
      outputStart++
    }
    repeat(zeros) {
      encoded[--outputStart] = ALPHABET[0]
    }
    return encoded.concatToString(outputStart, encoded.size)
  }

  fun decode(input: String): ByteArray {
    if (input.isEmpty()) return ByteArray(0)
    val input58 = ByteArray(input.length)
    for (i in input.indices) {
      val c = input[i]
      val digit = if (c.code < 128) INDEXES[c.code] else -1
      require(digit >= 0) { "Invalid Base58 character at index $i" }
      input58[i] = digit.toByte()
    }
    var zeros = 0
    while (zeros < input58.size && input58[zeros].toInt() == 0) {
      zeros++
    }
    val decoded = ByteArray(input.length)
    var outputStart = decoded.size
    var inputStart = zeros
    while (inputStart < input58.size) {
      val remainder = divmod(input58, inputStart, 58, 256)
      if (input58[inputStart].toInt() == 0) {
        inputStart++
      }
      decoded[--outputStart] = remainder.toByte()
    }
    while (outputStart < decoded.size && decoded[outputStart].toInt() == 0) {
      outputStart++
    }
    return ByteArray(zeros) + decoded.copyOfRange(outputStart, decoded.size)
  }

  private fun divmod(number: ByteArray, firstDigit: Int, base: Int, divisor: Int): Int {
    var remainder = 0
    for (i in firstDigit until number.size) {
      val digit = number[i].toInt() and 0xFF
      val temp = remainder * base + digit
      number[i] = (temp / divisor).toByte()
      remainder = temp % divisor
    }
    return remainder
  }
}

/** Validated canonical Solana 32-byte public key / address. */
@ConsistentCopyVisibility
data class SolanaAddress internal constructor(val base58: String) {
  fun toByteArray(): ByteArray = Base58.decode(base58)

  fun shortLabel(): String =
    if (base58.length <= 10) base58 else "${base58.take(4)}...${base58.takeLast(4)}"

  override fun toString(): String = base58

  companion object {
    const val BYTE_LENGTH: Int = 32

    @JvmStatic
    fun parse(raw: String): SolanaAddress {
      val trimmed = raw.trim()
      require(trimmed.isNotEmpty()) { "Solana address cannot be empty" }
      val decoded = Base58.decode(trimmed)
      require(decoded.size == BYTE_LENGTH) {
        "Solana address must decode to 32 bytes, got ${decoded.size}"
      }
      val canonical = Base58.encode(decoded)
      require(canonical == trimmed) { "Solana address is not canonical Base58" }
      return SolanaAddress(canonical)
    }

    @JvmStatic
    fun fromBytes(bytes: ByteArray): SolanaAddress {
      require(bytes.size == BYTE_LENGTH) {
        "Solana public key must be 32 bytes, got ${bytes.size}"
      }
      return SolanaAddress(Base58.encode(bytes))
    }

    @JvmStatic fun isValid(raw: String): Boolean = runCatching { parse(raw) }.isSuccess
  }
}
