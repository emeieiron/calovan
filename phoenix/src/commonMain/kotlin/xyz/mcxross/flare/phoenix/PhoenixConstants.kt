package xyz.mcxross.flare.phoenix

import xyz.mcxross.flare.solana.SolanaProgramIds

/** Canonical mainnet addresses and protocol constants for Phoenix Perpetuals (Ellipsis Labs). */
object PhoenixProgramIds {
  const val PHOENIX_PROGRAM: String = "EtrnLzgbS7nMMy5fbD42kXiUzGg8XQzJ972Xtk1cjWih"
  const val PHOENIX_LOG_AUTHORITY: String = "GdxfTLSsdSY37G6fZoYtdGDSfgFnbT2EmRpuePZxWShS"
  const val PHOENIX_GLOBAL_CONFIG: String = "2zskx2iyCvb6Stg7RBZkt1f6MrF4dpYtMG3yMvKwqtUZ"

  /** Ember program wraps/unwraps USDC <-> Phoenix canonical quote collateral token. */
  const val EMBER_PROGRAM: String = "EMBERpYNE6ehWmXymZZS2skiFmCa9V5dp14e1iduM5qy"

  /** Flight builder-fee proxy program (optional; only used when a builder authority is set). */
  const val FLIGHT_PROGRAM: String = "F1ightu9cujFYo34k9CabifLrJT8qzfDVM2Q7BqhJn2W"

  /** Flicker on-chain TWAP program. */
  const val FLICKER_PROGRAM: String = "FLickryJ5sBSyBRj7sSzMnsP93jvPxEqNKjvG49q9CEU"

  const val USDC_MINT: String = SolanaProgramIds.USDC_MINT

  /** Fail-closed program allowlist for Phoenix Perps transactions. */
  val ALLOWED_PROGRAMS: Set<String> =
    SolanaProgramIds.CORE_PROGRAMS +
      setOf(
        PHOENIX_PROGRAM,
        EMBER_PROGRAM,
        FLIGHT_PROGRAM,
        FLICKER_PROGRAM,
      )
}

/**
 * Exact 8-byte Anchor/Phoenix discriminants (`sha256("<namespace>:<name>")[0..8]`), verified
 * against `Ellipsis-Labs/rise-public`.
 */
object PhoenixDiscriminants {
  val PLACE_MARKET_ORDER: ByteArray =
    byteArrayOf(0x5a, 0x76, 0xc0.toByte(), 0xfc.toByte(), 0xc0.toByte(), 0x63, 0x27, 0x91.toByte())
  val PLACE_MARKET_ORDER_DELEGATED: ByteArray =
    byteArrayOf(
      0xa0.toByte(),
      0x23,
      0x15,
      0xeb.toByte(),
      0x6e,
      0xb6.toByte(),
      0xf5.toByte(),
      0x41,
    )
  val PLACE_LIMIT_ORDER: ByteArray =
    byteArrayOf(
      0x6c,
      0xb0.toByte(),
      0x21,
      0xba.toByte(),
      0x92.toByte(),
      0xe5.toByte(),
      0x01,
      0xc5.toByte(),
    )
  val CANCEL_ORDERS_BY_ID: ByteArray =
    byteArrayOf(
      0xea.toByte(),
      0xcc.toByte(),
      0x7e,
      0x5e,
      0xde.toByte(),
      0x16,
      0x8d.toByte(),
      0x18,
    )
  val CANCEL_ALL: ByteArray =
    byteArrayOf(0x62, 0xbf.toByte(), 0x4b, 0xdc.toByte(), 0x73, 0x28, 0x47, 0xed.toByte())
  val CANCEL_UP_TO: ByteArray =
    byteArrayOf(
      0x1a,
      0xd1.toByte(),
      0xf4.toByte(),
      0xfd.toByte(),
      0x3b,
      0xaf.toByte(),
      0xe3.toByte(),
      0x36,
    )
  val DEPOSIT_FUNDS: ByteArray =
    byteArrayOf(0xca.toByte(), 0x27, 0x34, 0xd3.toByte(), 0x35, 0x14, 0xfa.toByte(), 0x58)
  val WITHDRAW_FUNDS: ByteArray =
    byteArrayOf(0xf1.toByte(), 0x24, 0x1d, 0x6f, 0xd0.toByte(), 0x1f, 0x68, 0xd9.toByte())
  val REGISTER_TRADER: ByteArray =
    byteArrayOf(0x4b, 0xf3.toByte(), 0xe0.toByte(), 0xa7.toByte(), 0x01, 0x05, 0x33, 0x20)
  val DELEGATE_TRADER: ByteArray =
    byteArrayOf(0x03, 0xa4.toByte(), 0xc0.toByte(), 0x6a, 0x77, 0x5b, 0x7a, 0xe0.toByte())
  val SET_TRADER_CAPABILITIES_DELEGATED: ByteArray =
    byteArrayOf(0xcf.toByte(), 0xaa.toByte(), 0x11, 0x15, 0x35, 0x23, 0x58, 0x97.toByte())
  val CREATE_CONDITIONAL_ORDERS_ACCOUNT: ByteArray =
    byteArrayOf(0xc9.toByte(), 0x06, 0x70, 0x3d, 0xe7.toByte(), 0x0f, 0x39, 0xf8.toByte())
  val PLACE_POSITION_CONDITIONAL_ORDER: ByteArray =
    byteArrayOf(0x41, 0x6c, 0x53, 0x81.toByte(), 0x4c, 0xc1.toByte(), 0x5c, 0x8f.toByte())
  val CANCEL_CONDITIONAL_ORDER: ByteArray =
    byteArrayOf(0x52, 0x68, 0x19, 0x33, 0xf8.toByte(), 0x36, 0x42, 0xb8.toByte())
  val EMBER_DEPOSIT: ByteArray =
    byteArrayOf(
      0xf2.toByte(),
      0x23,
      0xc6.toByte(),
      0x89.toByte(),
      0x52,
      0xe1.toByte(),
      0xf2.toByte(),
      0xb6.toByte(),
    )
  val EMBER_WITHDRAW: ByteArray =
    byteArrayOf(0xb7.toByte(), 0x12, 0x46, 0x9c.toByte(), 0x94.toByte(), 0x6d, 0xa1.toByte(), 0x22)
  val FLIGHT_PROXY_INSTRUCTION: ByteArray =
    byteArrayOf(0x18, 0x9a.toByte(), 0x38, 0x68, 0x6a, 0x08, 0x23, 0x07)
  val FLIGHT_PROXY_INSTRUCTION_WITH_FEE_OVERRIDE: ByteArray =
    byteArrayOf(0xe1.toByte(), 0xed.toByte(), 0x65, 0x7f, 0x86.toByte(), 0x11, 0xa7.toByte(), 0x44)
  val ACCOUNT_TRADER: ByteArray =
    byteArrayOf(0x29, 0x61, 0x49, 0x69, 0x6e, 0xd6.toByte(), 0x70, 0x09)
}

object PhoenixCapabilityFlags {
  const val CAN_PLACE_LIMIT_ORDER: Int = 1 shl 0
  const val CAN_PLACE_MARKET_ORDER: Int = 1 shl 1
  const val CAN_RISK_INCREASING_TRADE: Int = 1 shl 2
  const val CAN_RISK_REDUCING_TRADE: Int = 1 shl 3
  const val CAN_DEPOSIT: Int = 1 shl 4
  const val CAN_WITHDRAW: Int = 1 shl 5
}

object PhoenixOrderFlags {
  const val NONE: Int = 0
  const val IS_STOP_LOSS_DIRECTION: Int = 1 shl 4
  const val IS_CONDITIONAL_ORDER: Int = 1 shl 5
  const val IS_STOP_LOSS: Int = 1 shl 6
  const val REDUCE_ONLY: Int = 1 shl 7
}
