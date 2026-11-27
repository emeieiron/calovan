package xyz.mcxross.flare.jupiter.model

import kotlinx.serialization.Serializable

@Serializable
data class PerpsMarketStats(
  val price: String = "0",
  val priceChange24H: String = "0",
  val volume: String = "0",
  val priceHigh24H: String? = null,
  val priceLow24H: String? = null,
)

@Serializable
data class PerpsCustodyInfo(
  val mint: String,
  val symbol: String? = null,
  val decimals: Int = 6,
  val isStable: Boolean = false,
  val availableLiquidityUsd: String? = null,
  val borrowRateHourlyPct: String? = null,
)

@Serializable
data class PerpsPoolInfo(
  val poolAddress: String = "",
  val longAvailableLiquidity: String = "0",
  val shortAvailableLiquidity: String = "0",
  val longBorrowRatePercent: String? = null,
  val shortBorrowRatePercent: String? = null,
  val longUtilizationPercent: String? = null,
  val shortUtilizationPercent: String? = null,
  val openFeePercent: String? = null,
  val maxRequestExecutionSec: String? = null,
  val maxPriceImpactFeePercent: String? = null,
  val openInterestLong: String = "0",
  val openInterestShort: String = "0",
  val maxLeverage: Int = 250,
  val custodies: List<PerpsCustodyInfo> = emptyList(),
)

@Serializable
data class PerpsTpslPositionRequestDto(
  val positionRequestPubkey: String,
  val requestType: String,
  val desiredMint: String = "",
  val desiredToken: String = "",
  val collateralUsdDelta: String = "0",
  val entirePosition: Boolean = false,
  val sizeUsd: String = "0",
  val sizePercentage: String = "0",
  val triggerPriceUsd: String? = null,
  val openTime: String? = null,
)

@Serializable
data class PerpsPositionDto(
  val positionPubkey: String,
  val asset: String = "",
  val assetMint: String = "",
  val marketMint: String? = null,
  val collateralToken: String = "",
  val collateralMint: String = "",
  val side: String,
  val leverage: String = "1",
  val sizeUsd: String = "0",
  val sizeTokenAmount: String? = null,
  val collateralUsd: String = "0",
  val valueUsd: String? = null,
  val entryPriceUsd: String = "0",
  val markPriceUsd: String = "0",
  val liquidationPriceUsd: String = "0",
  val openFeesUsd: String = "0",
  val closeFeesUsd: String = "0",
  val borrowFeesUsd: String = "0",
  val totalFeesUsd: String = "0",
  val pnlBeforeFeesUsd: String? = null,
  val pnlBeforeFeesPct: String? = null,
  val pnlAfterFeesUsd: String? = null,
  val pnlAfterFeesPct: String? = null,
  val createdTime: Long? = null,
  val updatedTime: Long? = null,
  val tpslRequests: List<PerpsTpslPositionRequestDto> = emptyList(),
) {
  val resolvedMarketMint: String
    get() = assetMint.ifBlank { marketMint.orEmpty() }
}

@Serializable
data class PerpsPositionsResponse(
  val dataList: List<PerpsPositionDto> = emptyList(),
  val count: Int = 0,
)

@Serializable
data class PerpsLimitOrderDto(
  val positionRequestPubkey: String,
  val positionPubkey: String = "",
  val marketMint: String,
  val collateralMint: String = "",
  val inputMint: String = "",
  val side: String,
  val sizeUsdDelta: String = "0",
  val collateralUsd: String = "0",
  val triggerPrice: String? = null,
  val liquidationPriceUsd: String? = null,
  val executed: Boolean = false,
  val openTime: String? = null,
)

@Serializable
data class PerpsLimitOrdersResponse(
  val dataList: List<PerpsLimitOrderDto> = emptyList(),
  val count: Int = 0,
)

@Serializable
data class PerpsTradeDto(
  val txHash: String,
  val action: String,
  val orderType: String? = null,
  val side: String,
  val mint: String = "",
  val positionName: String? = null,
  val positionPubkey: String? = null,
  val size: String = "0",
  val price: String = "0",
  val fee: String = "0",
  val pnl: String? = null,
  val pnlPercentage: String? = null,
  val createdTime: Long = 0L,
  val updatedTime: Long? = null,
)

@Serializable
data class PerpsTradesResponse(
  val dataList: List<PerpsTradeDto> = emptyList(),
  val count: Int = 0,
)

@Serializable
data class PerpsInlineTpslItem(
  val receiveToken: String,
  val triggerPrice: String,
  val requestType: String,
)

@Serializable
data class PerpsIncreasePositionRequest(
  val asset: String,
  val inputToken: String,
  val inputTokenAmount: String,
  val side: String,
  val maxSlippageBps: String,
  val sizeUsdDelta: String? = null,
  val leverage: String? = null,
  val walletAddress: String,
  val tpsl: List<PerpsInlineTpslItem>? = null,
  val priorityFeeMicroLamports: String? = null,
)

@Serializable
data class PerpsDecreasePositionRequest(
  val positionPubkey: String,
  val receiveToken: String,
  val entirePosition: Boolean = false,
  val sizeUsdDelta: String? = null,
  val collateralUsdDelta: String? = null,
  val maxSlippageBps: String = "200",
  val priorityFeeMicroLamports: String? = null,
)

@Serializable
data class PerpsCreateLimitOrderRequest(
  val asset: String,
  val inputToken: String,
  val inputTokenAmount: String,
  val side: String,
  val triggerPrice: String,
  val sizeUsdDelta: String? = null,
  val leverage: String? = null,
  val walletAddress: String,
  val includeSerializedTx: Boolean = true,
)

@Serializable
data class PerpsUpdateLimitOrderRequest(
  val positionRequestPubkey: String,
  val triggerPrice: String,
)

@Serializable
data class PerpsCancelPositionRequest(
  val positionRequestPubkey: String,
)

@Serializable
data class PerpsTpslItem(
  val receiveToken: String,
  val triggerPrice: String,
  val requestType: String,
  val entirePosition: Boolean = true,
  val sizeUsdDelta: String? = null,
)

@Serializable
data class PerpsCreateTpslRequest(
  val walletAddress: String,
  val positionPubkey: String,
  val tpsl: List<PerpsTpslItem>,
  val transactionType: String = "mixed",
)

@Serializable
data class PerpsUpdateTpslRequest(
  val positionRequestPubkey: String,
  val triggerPrice: String,
  val transactionType: String = "mixed",
)

@Serializable
data class PerpsExecuteTransactionRequest(
  val action: String,
  val serializedTxBase64: String,
)

@Serializable
data class PerpsExecuteTransactionResponse(
  val action: String = "",
  val txid: String,
)

@Serializable
data class PerpsTxMetadata(
  val blockhash: String? = null,
  val lastValidBlockHeight: String? = null,
  val transactionFeeLamports: String? = null,
  val accountRentLamports: String? = null,
)

@Serializable
data class PerpsQuotePreview(
  val averagePriceUsd: String? = null,
  val liquidationPriceUsd: String? = null,
  val openFeeUsd: String? = null,
  val priceImpactFeeUsd: String? = null,
  val closeFeeUsd: String? = null,
  val leverage: String? = null,
  val positionSizeUsd: String? = null,
  val positionCollateralUsd: String? = null,
  val sizeUsdDelta: String? = null,
  val collateralUsdDelta: String? = null,
)

@Serializable
data class PerpsTransactionResponse(
  val serializedTxBase64: String? = null,
  val txMetadata: PerpsTxMetadata? = null,
  val quote: PerpsQuotePreview? = null,
  val positionPubkey: String? = null,
  val positionRequestPubkey: String? = null,
  val requireKeeperSignature: Boolean? = null,
  val transactionType: String? = null,
)
