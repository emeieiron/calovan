package xyz.mcxross.flare.jupiter.model

import kotlinx.serialization.Serializable

@Serializable
data class SwapRouteInfo(
  val label: String? = null,
  val ammKey: String? = null,
  val inputMint: String? = null,
  val outputMint: String? = null,
  val inAmount: String? = null,
  val outAmount: String? = null,
)

@Serializable
data class SwapRoutePlanStep(
  val swapInfo: SwapRouteInfo? = null,
  val percent: Int = 100,
)

@Serializable
data class SwapOrderResponse(
  val requestId: String = "",
  val transaction: String? = null,
  val inputMint: String = "",
  val outputMint: String = "",
  val inAmount: String = "0",
  val outAmount: String = "0",
  val otherAmountThreshold: String = "0",
  val swapMode: String = "ExactIn",
  val slippageBps: Int = 50,
  val priceImpactPct: String? = null,
  val feeBps: Int = 0,
  val feeMint: String? = null,
  val gasless: Boolean = false,
  val prioritizationFeeLamports: Long? = null,
  val routePlan: List<SwapRoutePlanStep> = emptyList(),
  val errorCode: Int? = null,
  val errorMessage: String? = null,
)

@Serializable
data class SwapExecuteRequest(
  val signedTransaction: String,
  val requestId: String,
)

@Serializable
data class SwapExecuteResponse(
  val status: String,
  val signature: String? = null,
  val slot: String? = null,
  val code: Int? = null,
  val error: String? = null,
  val inputAmountResult: String? = null,
  val outputAmountResult: String? = null,
)

@Serializable
data class TriggerOrderParams(
  val makingAmount: String,
  val takingAmount: String,
  val slippageBps: String? = null,
  val expiredAt: String? = null,
)

@Serializable
data class TriggerOrderCreateRequest(
  val inputMint: String,
  val outputMint: String,
  val maker: String,
  val payer: String = maker,
  val params: TriggerOrderParams,
  val computeUnitPrice: String? = "auto",
  val feeAccount: String? = null,
)

@Serializable
data class TriggerOrderCreateResponse(
  val order: String? = null,
  val transaction: String,
  val requestId: String,
)

@Serializable
data class TriggerOrderCancelRequest(
  val maker: String,
  val order: String,
  val computeUnitPrice: String? = "auto",
)

@Serializable
data class TriggerOrderCancelResponse(
  val transaction: String,
  val requestId: String,
)

@Serializable
data class TriggerOrderRecord(
  val userPubkey: String,
  val orderKey: String,
  val inputMint: String,
  val outputMint: String,
  val makingAmount: String,
  val takingAmount: String,
  val remainingMakingAmount: String? = null,
  val remainingTakingAmount: String? = null,
  val status: String,
  val createdAt: String? = null,
  val expiredAt: String? = null,
  val openTx: String? = null,
  val closeTx: String? = null,
)

@Serializable
data class TriggerOrdersResponse(
  val user: String? = null,
  val orderStatus: String? = null,
  val orders: List<TriggerOrderRecord> = emptyList(),
  val hasMoreData: Boolean = false,
  val page: Int = 1,
)

@Serializable
data class TokenStats24h(
  val priceChange: Double? = null,
  val volumeChange: Double? = null,
  val buyVolume: Double? = null,
  val sellVolume: Double? = null,
)

@Serializable
data class TokenInfoV2(
  val id: String,
  val name: String = "",
  val symbol: String = "",
  val icon: String? = null,
  val decimals: Int = 6,
  val usdPrice: Double? = null,
  val fdv: Double? = null,
  val mcap: Double? = null,
  val liquidity: Double? = null,
  val isVerified: Boolean = false,
  val tags: List<String> = emptyList(),
  val stats24h: TokenStats24h? = null,
)

@Serializable
data class PriceV3Entry(
  val usdPrice: Double? = null,
  val blockId: Long? = null,
  val decimals: Int? = null,
  val priceChange24h: Double? = null,
)

@Serializable
data class UltraTokenAccountHolding(
  val account: String,
  val amount: String,
  val uiAmount: Double = 0.0,
  val uiAmountString: String = "0",
  val isFrozen: Boolean = false,
  val decimals: Int = 6,
)

@Serializable
data class UltraHoldingsResponse(
  val amount: String = "0",
  val uiAmount: Double = 0.0,
  val uiAmountString: String = "0",
  val tokens: Map<String, List<UltraTokenAccountHolding>> = emptyMap(),
)
