package xyz.mcxross.flare.solana

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BorshTest {
  @Test
  fun roundTripsPrimitivesOptionsAndVectorsInLittleEndian() {
    val pubkey = SolanaAddress.parse(SolanaProgramIds.USDC_MINT)
    val encoded =
      BorshWriter()
        .u8(7)
        .bool(true)
        .u16(0x1234)
        .u32(0x1234_5678L)
        .u64(0x0102_0304_0506_0708uL)
        .i64(-42L)
        .pubkey(pubkey)
        .string("SOL-PERP")
        .option<Long>(null) { i64(it) }
        .option(999L) { i64(it) }
        .vec(listOf(10, 20, 30)) { u16(it) }
        .toByteArray()

    // Check explicit little-endian wire layout of u8 + bool + u16
    assertEquals(7.toByte(), encoded[0])
    assertEquals(1.toByte(), encoded[1])
    assertEquals(0x34.toByte(), encoded[2])
    assertEquals(0x12.toByte(), encoded[3])

    val reader = BorshReader(encoded)
    assertEquals(7, reader.u8())
    assertEquals(true, reader.bool())
    assertEquals(0x1234, reader.u16())
    assertEquals(0x1234_5678L, reader.u32())
    assertEquals(0x0102_0304_0506_0708uL, reader.u64())
    assertEquals(-42L, reader.i64())
    assertEquals(pubkey, reader.pubkey())
    assertEquals("SOL-PERP", reader.string())
    assertNull(reader.option { i64() })
    assertEquals(999L, reader.option { i64() })
    assertEquals(listOf(10, 20, 30), reader.vec { u16() })
    assertEquals(0, reader.remaining)
  }

  @Test
  fun fixedBytesAndBytesVecRoundTrip() {
    val raw = byteArrayOf(1, 2, 3, 4)
    val encoded = BorshWriter().fixedBytes(raw).bytesVec(raw).toByteArray()
    val reader = BorshReader(encoded)
    assertContentEquals(raw, reader.fixedBytes(4))
    assertContentEquals(raw, reader.bytesVec())
    assertEquals(0, reader.remaining)
  }
}
