package xyz.mcxross.flare.phoenix.tx

import xyz.mcxross.flare.phoenix.PhoenixProgramIds
import xyz.mcxross.flare.solana.BorshWriter
import xyz.mcxross.flare.solana.SolanaAddress
import xyz.mcxross.flare.solana.SolanaTransactionCodec

/**
 * Canonical PDA derivations matching `Ellipsis-Labs/rise-public/ts/src/pdas.ts` and
 * `flight/pdas.ts`.
 */
object PhoenixPdas {
  private val DEFAULT_PHOENIX = SolanaAddress.parse(PhoenixProgramIds.PHOENIX_PROGRAM)
  private val DEFAULT_EMBER = SolanaAddress.parse(PhoenixProgramIds.EMBER_PROGRAM)
  private val DEFAULT_FLIGHT = SolanaAddress.parse(PhoenixProgramIds.FLIGHT_PROGRAM)

  suspend fun logAuthority(phoenixProgram: SolanaAddress = DEFAULT_PHOENIX): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("log".encodeToByteArray()),
      programId = phoenixProgram,
    )

  suspend fun globalConfiguration(phoenixProgram: SolanaAddress = DEFAULT_PHOENIX): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("global".encodeToByteArray()),
      programId = phoenixProgram,
    )

  suspend fun splineCollection(
    marketAddress: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("spline".encodeToByteArray(), marketAddress.toByteArray()),
      programId = phoenixProgram,
    )

  suspend fun traderSubaccount(
    authority: SolanaAddress,
    traderPdaIndex: Int = 0,
    subaccountIndex: Int = 0,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress {
    require(traderPdaIndex in 0..255) { "traderPdaIndex must be in 0..255" }
    require(subaccountIndex in 0..255) { "subaccountIndex must be in 0..255" }
    return SolanaTransactionCodec.findProgramAddress(
      seeds =
        listOf(
          "trader".encodeToByteArray(),
          authority.toByteArray(),
          byteArrayOf(traderPdaIndex.toByte()),
          byteArrayOf(subaccountIndex.toByte()),
        ),
      programId = phoenixProgram,
    )
  }

  suspend fun globalVault(
    mint: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("vault".encodeToByteArray(), mint.toByteArray()),
      programId = phoenixProgram,
    )

  suspend fun permission(
    permissionAuthority: SolanaAddress,
    delegatedKey: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds =
        listOf(
          "permission".encodeToByteArray(),
          permissionAuthority.toByteArray(),
          delegatedKey.toByteArray(),
        ),
      programId = phoenixProgram,
    )

  suspend fun conditionalOrders(
    traderAccount: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("conditional_orders".encodeToByteArray(), traderAccount.toByteArray()),
      programId = phoenixProgram,
    )

  suspend fun stopLoss(
    traderAccount: SolanaAddress,
    assetId: Long,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds =
        listOf(
          "stoploss".encodeToByteArray(),
          traderAccount.toByteArray(),
          BorshWriter(8).u64(assetId).toByteArray(),
        ),
      programId = phoenixProgram,
    )

  suspend fun traderWallet(
    traderAccount: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf("wallet".encodeToByteArray(), traderAccount.toByteArray()),
      programId = phoenixProgram,
    )

  suspend fun emberState(
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    emberProgram: SolanaAddress = DEFAULT_EMBER,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf(phoenixProgram.toByteArray(), "state".encodeToByteArray()),
      programId = emberProgram,
    )

  suspend fun emberVault(
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    emberProgram: SolanaAddress = DEFAULT_EMBER,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf(phoenixProgram.toByteArray(), "vault".encodeToByteArray()),
      programId = emberProgram,
    )

  suspend fun flightGlobalState(
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    flightProgram: SolanaAddress = DEFAULT_FLIGHT,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds = listOf(phoenixProgram.toByteArray(), "global_state".encodeToByteArray()),
      programId = flightProgram,
    )

  suspend fun flightBuilderState(
    builderAuthority: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    flightProgram: SolanaAddress = DEFAULT_FLIGHT,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds =
        listOf(
          phoenixProgram.toByteArray(),
          builderAuthority.toByteArray(),
          "builder_state".encodeToByteArray(),
        ),
      programId = flightProgram,
    )

  suspend fun flightCollateralTransferAuthority(
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    flightProgram: SolanaAddress = DEFAULT_FLIGHT,
  ): SolanaAddress =
    SolanaTransactionCodec.findProgramAddress(
      seeds =
        listOf(
          "collateral_transfer_authority".encodeToByteArray(),
          phoenixProgram.toByteArray(),
        ),
      programId = flightProgram,
    )

  suspend fun flightAuthorizedCollateralTransferPermission(
    rootAuthority: SolanaAddress,
    phoenixProgram: SolanaAddress = DEFAULT_PHOENIX,
    flightProgram: SolanaAddress = DEFAULT_FLIGHT,
  ): SolanaAddress {
    val collateralTransferAuthority =
      flightCollateralTransferAuthority(phoenixProgram, flightProgram)
    return permission(
      permissionAuthority = rootAuthority,
      delegatedKey = collateralTransferAuthority,
      phoenixProgram = phoenixProgram,
    )
  }

  suspend fun associatedTokenAccount(
    owner: SolanaAddress,
    mint: SolanaAddress,
  ): SolanaAddress = SolanaTransactionCodec.findAssociatedTokenAddress(owner, mint)
}
