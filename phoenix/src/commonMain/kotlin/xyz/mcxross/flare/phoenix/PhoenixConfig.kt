package xyz.mcxross.flare.phoenix

/**
 * Configuration for [PhoenixClient].
 *
 * Defaults point to Phoenix Perpetuals mainnet (`https://perp-api.phoenix.trade`) and reuse Flare's
 * Solana RPC proxy (`https://jupiter.mcxross.xyz/rpc/v1`) with an optional override. Flight builder
 * fees are opt-in and disabled when [builderAuthority] is blank/null.
 */
data class PhoenixConfig(
  val apiBaseUrl: String = DEFAULT_API_BASE_URL,
  val wsUrl: String = toWebSocketUrl(apiBaseUrl),
  val rpcEndpoints: List<String> = DEFAULT_RPC_ENDPOINTS,
  val phoenixProgramId: String = PhoenixProgramIds.PHOENIX_PROGRAM,
  val builderAuthority: String? = null,
  val builderFeeBps: Long? = null,
  val builderPdaIndex: Int = 0,
  val builderSubaccountIndex: Int = 0,
) {
  val normalizedBuilderAuthority: String? = builderAuthority?.trim()?.takeIf { it.isNotEmpty() }

  companion object {
    const val DEFAULT_API_BASE_URL: String = "https://perp-api.phoenix.trade"
    const val DEFAULT_WS_PATH: String = "/v1/ws"
    const val DEFAULT_SOLANA_RPC_PROXY: String = "https://jupiter.mcxross.xyz/rpc/v1"
    const val FALLBACK_SOLANA_RPC: String = "https://api.mainnet-beta.solana.com"

    val DEFAULT_RPC_ENDPOINTS: List<String> = listOf(DEFAULT_SOLANA_RPC_PROXY, FALLBACK_SOLANA_RPC)

    fun toWebSocketUrl(apiUrl: String, path: String = DEFAULT_WS_PATH): String {
      val trimmed = apiUrl.trimEnd('/')
      val normalizedPath = if (path.startsWith("/")) path else "/$path"
      val base =
        when {
          trimmed.startsWith("https://") -> "wss://${trimmed.removePrefix("https://")}"
          trimmed.startsWith("http://") -> "ws://${trimmed.removePrefix("http://")}"
          trimmed.startsWith("wss://") || trimmed.startsWith("ws://") -> trimmed
          else -> throw IllegalArgumentException("Unsupported Phoenix API URL protocol: '$apiUrl'")
        }
      return "$base$normalizedPath"
    }
  }
}
