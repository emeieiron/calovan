package xyz.mcxross.flare.jupiter.solana

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Base58Test {
  @Test
  fun encodeDecodeRoundTripPreservesLeadingZeros() {
    val bytes = byteArrayOf(0, 0, 1, 2, 3, -1, -128, 42)
    val encoded = Base58.encode(bytes)
    assertTrue(encoded.startsWith("11"))
    assertContentEquals(bytes, Base58.decode(encoded))
  }

  @Test
  fun decodeRejectsInvalidCharacters() {
    assertFailsWith<IllegalArgumentException> { Base58.decode("0OIl") }
  }

  @Test
  fun solanaAddressValidatesCanonical32Bytes() {
    val system = SolanaAddress.parse(SolanaProgramIds.SYSTEM_PROGRAM)
    assertEquals(SolanaProgramIds.SYSTEM_PROGRAM, system.base58)
    assertTrue(SolanaAddress.isValid(SolanaProgramIds.USDC_MINT))
    assertFalse(SolanaAddress.isValid(""))
    assertFalse(SolanaAddress.isValid("too-short"))
    assertFalse(SolanaAddress.isValid("1111111111111111111111111111111")) // 31 bytes
  }
}
