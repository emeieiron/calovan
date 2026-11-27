package xyz.mcxross.flare.core

expect fun sha256Hex(bytes: ByteArray): String

internal fun normalizeSha256(value: String?): String? {
  val trimmed = value?.trim() ?: return null
  if (trimmed.length != 64 || !trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
    return null
  }
  return trimmed.lowercase()
}

internal fun verifySha256(bytes: ByteArray, expectedSha256: String): Boolean {
  val expected = normalizeSha256(expectedSha256) ?: return false
  return sha256Hex(bytes) == expected
}

internal fun ByteArray.toLowerHex(): String =
  buildString(size * 2) {
    for (byte in this@toLowerHex) {
      val value = byte.toInt() and 0xff
      append(HEX[value ushr 4])
      append(HEX[value and 0x0f])
    }
  }

private const val HEX = "0123456789abcdef"
