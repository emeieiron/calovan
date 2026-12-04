package xyz.mcxross.flare.solana

/**
 * Minimal little-endian Borsh serializer for Solana instruction data and on-chain account layouts.
 */
class BorshWriter(initialCapacity: Int = 128) {
  private var buffer = ByteArray(initialCapacity.coerceAtLeast(16))
  private var size = 0

  fun u8(value: Int): BorshWriter {
    require(value in 0..0xFF) { "u8 out of range: $value" }
    ensureCapacity(1)
    buffer[size++] = value.toByte()
    return this
  }

  fun u8(value: UByte): BorshWriter = u8(value.toInt())

  fun bool(value: Boolean): BorshWriter = u8(if (value) 1 else 0)

  fun i8(value: Byte): BorshWriter {
    ensureCapacity(1)
    buffer[size++] = value
    return this
  }

  fun u16(value: Int): BorshWriter {
    require(value in 0..0xFFFF) { "u16 out of range: $value" }
    ensureCapacity(2)
    buffer[size++] = (value and 0xFF).toByte()
    buffer[size++] = ((value ushr 8) and 0xFF).toByte()
    return this
  }

  fun u16(value: UShort): BorshWriter = u16(value.toInt())

  fun i16(value: Short): BorshWriter {
    val v = value.toInt()
    ensureCapacity(2)
    buffer[size++] = (v and 0xFF).toByte()
    buffer[size++] = ((v ushr 8) and 0xFF).toByte()
    return this
  }

  fun u32(value: Long): BorshWriter {
    require(value in 0L..0xFFFF_FFFFL) { "u32 out of range: $value" }
    ensureCapacity(4)
    buffer[size++] = (value and 0xFFL).toByte()
    buffer[size++] = ((value ushr 8) and 0xFFL).toByte()
    buffer[size++] = ((value ushr 16) and 0xFFL).toByte()
    buffer[size++] = ((value ushr 24) and 0xFFL).toByte()
    return this
  }

  fun u32(value: UInt): BorshWriter = u32(value.toLong())

  fun i32(value: Int): BorshWriter {
    ensureCapacity(4)
    buffer[size++] = (value and 0xFF).toByte()
    buffer[size++] = ((value ushr 8) and 0xFF).toByte()
    buffer[size++] = ((value ushr 16) and 0xFF).toByte()
    buffer[size++] = ((value ushr 24) and 0xFF).toByte()
    return this
  }

  fun u64(value: ULong): BorshWriter = i64(value.toLong())

  fun u64(value: Long): BorshWriter {
    require(value >= 0L) { "u64 out of range: $value" }
    return i64(value)
  }

  fun u128(lo: Long, hi: Long = 0L): BorshWriter {
    i64(lo)
    i64(hi)
    return this
  }

  fun i64(value: Long): BorshWriter {
    ensureCapacity(8)
    for (shift in 0 until 64 step 8) {
      buffer[size++] = ((value ushr shift) and 0xFFL).toByte()
    }
    return this
  }

  fun fixedBytes(bytes: ByteArray): BorshWriter {
    ensureCapacity(bytes.size)
    bytes.copyInto(buffer, destinationOffset = size)
    size += bytes.size
    return this
  }

  fun pubkey(address: SolanaAddress): BorshWriter = fixedBytes(address.toByteArray())

  fun bytesVec(bytes: ByteArray): BorshWriter {
    u32(bytes.size.toLong())
    return fixedBytes(bytes)
  }

  fun string(value: String): BorshWriter = bytesVec(value.encodeToByteArray())

  fun <T> option(value: T?, writeValue: BorshWriter.(T) -> Unit): BorshWriter {
    if (value == null) {
      u8(0)
    } else {
      u8(1)
      writeValue(value)
    }
    return this
  }

  fun <T> vec(items: List<T>, writeItem: BorshWriter.(T) -> Unit): BorshWriter {
    u32(items.size.toLong())
    items.forEach { writeItem(it) }
    return this
  }

  fun toByteArray(): ByteArray = buffer.copyOf(size)

  private fun ensureCapacity(extra: Int) {
    val needed = size + extra
    if (needed <= buffer.size) return
    var nextSize = buffer.size * 2
    while (nextSize < needed) nextSize *= 2
    buffer = buffer.copyOf(nextSize)
  }
}

/** Minimal little-endian Borsh deserializer for on-chain Solana account state and test vectors. */
class BorshReader(private val bytes: ByteArray, private var offset: Int = 0) {
  val remaining: Int
    get() = bytes.size - offset

  fun skip(count: Int) {
    requireAvailable(count)
    offset += count
  }

  fun u8(): Int {
    requireAvailable(1)
    return bytes[offset++].toInt() and 0xFF
  }

  fun bool(): Boolean =
    when (val b = u8()) {
      0 -> false
      1 -> true
      else -> throw IllegalArgumentException("Invalid Borsh bool byte: $b")
    }

  fun u16(): Int {
    requireAvailable(2)
    val v = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    offset += 2
    return v
  }

  fun i16(): Short = u16().toShort()

  fun u32(): Long {
    requireAvailable(4)
    val v =
      (bytes[offset].toLong() and 0xFFL) or
        ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
        ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
        ((bytes[offset + 3].toLong() and 0xFFL) shl 24)
    offset += 4
    return v
  }

  fun i32(): Int = u32().toInt()

  fun i64(): Long {
    requireAvailable(8)
    var v = 0L
    for (i in 0 until 8) {
      v = v or ((bytes[offset + i].toLong() and 0xFFL) shl (8 * i))
    }
    offset += 8
    return v
  }

  fun u64(): ULong = i64().toULong()

  fun fixedBytes(length: Int): ByteArray {
    requireAvailable(length)
    val slice = bytes.copyOfRange(offset, offset + length)
    offset += length
    return slice
  }

  fun pubkey(): SolanaAddress = SolanaAddress.fromBytes(fixedBytes(SolanaAddress.BYTE_LENGTH))

  fun bytesVec(): ByteArray {
    val len = u32().toInt()
    require(len >= 0) { "Negative Borsh vector length" }
    return fixedBytes(len)
  }

  fun string(): String = bytesVec().decodeToString()

  fun <T> option(readValue: BorshReader.() -> T): T? = if (bool()) readValue() else null

  fun <T> vec(readItem: BorshReader.() -> T): List<T> {
    val count = u32().toInt()
    require(count >= 0) { "Negative Borsh vector length" }
    return List(count) { readItem() }
  }

  private fun requireAvailable(count: Int) {
    require(count >= 0 && offset + count <= bytes.size) {
      "Borsh buffer underflow: need $count bytes at offset $offset (size=${bytes.size})"
    }
  }
}
