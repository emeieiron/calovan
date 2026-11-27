package xyz.mcxross.flare.jupiter.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class PredictionPagination(
  val start: Int = 0,
  val end: Int = 0,
  val total: Int = 0,
  val hasNext: Boolean = false,
)

@Serializable
data class PredictionEventMetadata(
  val title: String,
  val subtitle: String? = null,
  val imageUrl: String? = null,
  val isLive: Boolean = false,
)

@Serializable
data class PredictionMarketMetadata(
  val title: String,
  val subtitle: String? = null,
  val status: String? = null,
  val isTeamMarket: Boolean? = null,
  val rulesPrimary: String? = null,
  val rulesSecondary: String? = null,
  val openTime: Long? = null,
  val closeTime: Long? = null,
  val outcomeLabel: String? = null,
)

@Serializable
data class PredictionMarketPricing(
  val buyYesPriceUsd: Long? = null,
  val sellYesPriceUsd: Long? = null,
  val buyNoPriceUsd: Long? = null,
  val sellNoPriceUsd: Long? = null,
  val volume: Double? = null,
  val volume24h: Double? = null,
  val openInterest: Double? = null,
  val liquidityDollars: Double? = null,
)

@Serializable
data class PredictionMarketDto(
  val marketId: String,
  val status: String = "open",
  val result: String? = null,
  val openTime: Long? = null,
  val closeTime: Long? = null,
  val resolveAt: JsonPrimitive? = null,
  val title: String? = null,
  val rulesPrimary: String? = null,
  val rulesSecondary: String? = null,
  val imageUrl: String? = null,
  val metadata: PredictionMarketMetadata? = null,
  val pricing: PredictionMarketPricing? = null,
)

@Serializable
data class PredictionEventDto(
  val eventId: String,
  val isActive: Boolean = true,
  val isLive: Boolean = false,
  val category: String = "other",
  val subcategory: String? = null,
  val tags: List<String> = emptyList(),
  val series: String? = null,
  val volumeUsd: String? = null,
  val tvlDollars: String? = null,
  val closeCondition: String? = null,
  val beginAt: String? = null,
  val metadata: PredictionEventMetadata,
  val markets: List<PredictionMarketDto> = emptyList(),
)

@Serializable
data class PredictionEventsResponse(
  val data: List<PredictionEventDto> = emptyList(),
  val pagination: PredictionPagination? = null,
)

/** Each entry in `yes` / `no` is `[priceMicroUsdOrCents, contracts]`. */
@Serializable
data class PredictionOrderbookDto(
  val yes: List<List<Double>> = emptyList(),
  val no: List<List<Double>> = emptyList(),
)

@Serializable
data class PredictionCreateOrderRequest(
  val ownerPubkey: String,
  val depositAmount: String,
  val depositMint: String,
  val marketId: String,
  val isYes: Boolean,
  val isBuy: Boolean,
  val maxBuyPriceUsd: String? = null,
  val minSellPriceUsd: String? = null,
  val contracts: String? = null,
  val positionPubkey: String? = null,
)

@Serializable
data class PredictionTxMeta(
  val blockhash: String? = null,
  val lastValidBlockHeight: Long? = null,
)

@Serializable
data class PredictionOrderEstimate(
  val orderPubkey: String? = null,
  val marketId: String = "",
  val isYes: Boolean = true,
  val isBuy: Boolean = true,
  val contracts: String = "0",
  val orderCostUsd: String = "0",
  val estimatedTotalFeeUsd: String = "0",
  val newAvgPriceUsd: String? = null,
  val newSizeUsd: String? = null,
)

@Serializable
data class PredictionCreateOrderResponse(
  val transaction: String? = null,
  val txMeta: PredictionTxMeta? = null,
  val externalOrderId: String? = null,
  val order: PredictionOrderEstimate? = null,
)

@Serializable
data class PredictionOrderStatusDto(
  val orderPubkey: String,
  val status: String,
  val filledContracts: String = "0",
  val avgFillPriceUsd: String? = null,
  val txSignature: String? = null,
  val updatedAt: Long? = null,
)

@Serializable
data class PredictionPositionDto(
  val pubkey: String,
  val owner: String = "",
  val marketId: String,
  val eventId: String? = null,
  val isYes: Boolean = true,
  val contracts: String = "0",
  val costBasisUsd: String = "0",
  val valueUsd: String? = null,
  val avgPriceUsd: String = "0",
  val markPriceUsd: String? = null,
  val sellPriceUsd: String? = null,
  val pnlUsd: String? = null,
  val pnlUsdPercent: Double? = null,
  val feesPaidUsd: String = "0",
  val claimable: Boolean = false,
  val claimed: Boolean = false,
  val payoutUsd: String = "0",
  val marketMetadata: PredictionMarketMetadata? = null,
  val eventMetadata: PredictionEventMetadata? = null,
)

@Serializable
data class PredictionPositionsResponse(
  val data: List<PredictionPositionDto> = emptyList(),
  val pagination: PredictionPagination? = null,
)

@Serializable
data class PredictionClaimResponse(
  val transaction: String,
  val txMeta: PredictionTxMeta? = null,
  val positionPubkey: String? = null,
  val payoutUsd: String? = null,
)

@Serializable
data class PredictionClosePositionRequest(
  val ownerPubkey: String,
  val minSellPriceUsd: String? = null,
)

@Serializable
data class PredictionHistoryEventDto(
  val id: String,
  val eventType: String,
  val timestamp: Long = 0L,
  val marketId: String,
  val eventTitle: String? = null,
  val marketTitle: String? = null,
  val isYes: Boolean = true,
  val contracts: String = "0",
  val priceUsd: String = "0",
  val amountUsd: String = "0",
  val feeUsd: String = "0",
  val realizedPnlUsd: String? = null,
  val signature: String? = null,
)

@Serializable
data class PredictionHistoryResponse(
  val data: List<PredictionHistoryEventDto> = emptyList(),
  val pagination: PredictionPagination? = null,
)
