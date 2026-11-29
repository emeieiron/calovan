@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package xyz.mcxross.flare.security

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import platform.CoreFoundation.CFRelease
import xyz.mcxross.flare.core.sha256Hex

class IosWalletVaultDataTest {
  @Test
  fun emptyByteArrayRoundTripsThroughCFDataWithoutCrashing() {
    val cfData = assertNotNull(ByteArray(0).toCFData())
    try {
      assertContentEquals(ByteArray(0), cfData.toByteArray())
    } finally {
      CFRelease(cfData)
    }
  }

  @Test
  fun nonEmptyByteArrayRoundTripsThroughCFData() {
    val input = byteArrayOf(1, 2, 3, 42, -1)
    val cfData = assertNotNull(input.toCFData())
    try {
      assertContentEquals(input, cfData.toByteArray())
    } finally {
      CFRelease(cfData)
    }
  }

  @Test
  fun sha256HexHandlesEmptyAndAsciiVectorsOnIos() {
    assertEquals(
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
      sha256Hex(ByteArray(0)),
    )
    assertEquals(
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
      sha256Hex("abc".encodeToByteArray()),
    )
  }
}
