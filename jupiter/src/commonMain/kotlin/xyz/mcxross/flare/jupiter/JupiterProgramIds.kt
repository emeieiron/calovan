package xyz.mcxross.flare.jupiter

import xyz.mcxross.flare.solana.SolanaProgramIds

/** Jupiter-specific Solana program IDs and token mints layered on top of [SolanaProgramIds]. */
object JupiterProgramIds {
  const val JUPITER_SWAP_V6: String = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"
  const val JUPITER_PERPS: String = "PERPHjGBqRHArX4DySjwM6UJHiR3sWAatqfdBS2qQJu"
  const val JUPITER_TRIGGER_V2: String = "j1o2qRpjcyUwEvwtcfhEQefh773ZgjxcVRry7LDqg5X"
  const val JUP_USD_MINT: String = "JuprjznTrTSp2UFa3ZBUFgwdAmtZCq4MQCwysN55USD"

  val JUPITER_SPOT_PROGRAMS: Set<String> =
    SolanaProgramIds.CORE_PROGRAMS + setOf(JUPITER_SWAP_V6, JUPITER_TRIGGER_V2)

  val JUPITER_PERPS_PROGRAMS: Set<String> =
    SolanaProgramIds.CORE_PROGRAMS + setOf(JUPITER_PERPS, JUPITER_SWAP_V6)
}
