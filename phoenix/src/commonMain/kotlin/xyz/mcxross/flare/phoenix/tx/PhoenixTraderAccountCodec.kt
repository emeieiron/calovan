package xyz.mcxross.flare.phoenix.tx

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import xyz.mcxross.flare.phoenix.PhoenixDiscriminants
import xyz.mcxross.flare.phoenix.model.PhoenixTraderHeader
import xyz.mcxross.flare.solana.BorshReader

/**
 * Decodes the fixed header of an on-chain Phoenix `Trader` PDA account (`account:trader`), matching
 * `Ellipsis-Labs/rise-public/ts/src/accounts/Trader/codec.ts`.
 *
 * Header layout (156 bytes):
 * - 0..8: discriminant (`sha256("account:trader")[0..8]`)
 * - 8..24: `sequenceNumber: SequenceNumber { u64, u64 }`
 * - 24..56: `key: Pubkey`
 * - 56..88: `authority: Pubkey`
 * - 88..104: `TraderState { quoteLotCollateral: i64, flags: u32, pad: u8, seq: u8, maker: i8,
 *   taker: i8 }`
 * - 104..112: `_padding0: [u8; 8]`
 * - 112..116: `maxPositions: u32`
 * - 116..120: `traderPreferenceBits: u32`
 * - 120..152: `positionAuthority: Pubkey`
 * - 152..154: `numMarketsWithSplines: u16`
 * - 154: `traderPdaIndex: u8`
 * - 155: `traderSubaccountIndex: u8`
 */
object PhoenixTraderAccountCodec {
  const val MIN_HEADER_BYTES: Int = 156

  @OptIn(ExperimentalEncodingApi::class)
  fun decodeHeaderBase64(dataBase64: String): PhoenixTraderHeader {
    val bytes = Base64.decode(dataBase64)
    return decodeHeader(bytes)
  }

  fun decodeHeader(bytes: ByteArray): PhoenixTraderHeader {
    require(bytes.size >= MIN_HEADER_BYTES) {
      "Phoenix Trader account too short (${bytes.size} bytes, expected >= $MIN_HEADER_BYTES)"
    }
    val reader = BorshReader(bytes)
    val disc = reader.fixedBytes(8)
    require(disc.contentEquals(PhoenixDiscriminants.ACCOUNT_TRADER)) {
      "Invalid Phoenix Trader account discriminant"
    }
    reader.u64() // sequenceNumber
    reader.u64() // lastUpdateSlot
    val key = reader.pubkey()
    val authority = reader.pubkey()
    val quoteLotCollateral = reader.i64()
    val flags = reader.u32().toInt()
    reader.skip(4) // _padding(1), globalPositionSequenceNumber(1), maker/taker overrides(2)
    reader.skip(8) // _padding0
    val maxPositions = reader.u32().toInt()
    reader.u32() // traderPreferenceBits
    val positionAuthority = reader.pubkey()
    reader.u16() // numMarketsWithSplines
    val traderPdaIndex = reader.u8()
    val subaccountIndex = reader.u8()

    return PhoenixTraderHeader(
      traderPda = key.base58,
      authority = authority.base58,
      positionAuthority = positionAuthority.base58,
      quoteLotCollateral = quoteLotCollateral,
      flags = flags,
      maxPositions = maxPositions,
      traderPdaIndex = traderPdaIndex,
      subaccountIndex = subaccountIndex,
    )
  }
}
