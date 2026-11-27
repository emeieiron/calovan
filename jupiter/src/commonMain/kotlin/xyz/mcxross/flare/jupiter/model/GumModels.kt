package xyz.mcxross.flare.jupiter.model

import kotlinx.serialization.Serializable

@Serializable
data class GumRiskTierDto(
  val initialMarginRatioBps: Int = 0,
  val maintenanceMarginRatioBps: Int = 0,
  val maintenanceAmount: String = "0",
  val maxLeverage: Int = 20,
  val notionalCapUsd: String = "0",
)

@Serializable
data class GumPerpsMarketDto(
  val symbol: String,
  val pubkey: String = "",
  val markPrice: String = "0",
  val indexPrice: String = "0",
  val lastTradePrice: String = "0",
  val bestBid: String = "0",
  val bestAsk: String = "0",
  val midPrice: String = "0",
  val priceChangePercent24h: String = "0",
  val volume24hUsd: String = "0",
  val openInterestBase: String = "0",
  val openInterestUsd: String = "0",
  val fundingRateBps1h: String? = null,
  val hourlyFundingRate: String? = null,
  val annualizedFundingRate: String? = null,
  val predictedFundingRate: String? = null,
  val nextFundingAt: String? = null,
  val maxLeverage: Int? = null,
  val makerFeeBps: Double = 0.0,
  val takerFeeBps: Double = 0.0,
  val liquidationFeeBps: Double = 0.0,
  val stepSize: String = "0.01",
  val tickSize: String = "0.01",
  val maxAccountPositionNotionalUsd: String? = null,
  val riskTiers: List<GumRiskTierDto> = emptyList(),
)

@Serializable
data class GumPerpsMarketsResponse(
  val markets: List<GumPerpsMarketDto> = emptyList(),
)

@Serializable
data class GumOrderbookResponse(
  val symbol: String = "",
  val timestamp: String? = null,
  val bids: List<List<String>> = emptyList(),
  val asks: List<List<String>> = emptyList(),
)

@Serializable
data class GumFundingEntryDto(
  val annualizedRate: String = "0",
  val rateBps1h: String = "0",
  val timestamp: String = "",
)

@Serializable
data class GumFundingHistoryResponse(
  val symbol: String = "",
  val averageAnnualizedRate: String? = null,
  val entries: List<GumFundingEntryDto> = emptyList(),
)

@Serializable
data class GumLeverageSettingDto(
  val symbol: String,
  val leverage: Int,
  val marginMode: String = "cross",
)

@Serializable
data class GumPositionDto(
  val symbol: String,
  val side: String,
  val size: String = "0",
  val avgEntryPrice: String = "0",
  val markPrice: String = "0",
  val margin: String = "0",
  val isolated: Boolean = false,
  val liquidationPrice: String? = null,
  val selectedLeverage: Int? = null,
  val unrealizedPnl: String = "0",
  val unrealizedPnlPercent: String = "0",
  val fundingAccrued: String = "0",
)

@Serializable
data class GumOpenOrderDto(
  val orderId: String,
  val clientOrderId: String? = null,
  val symbol: String,
  val side: String,
  val price: String = "0",
  val initialSize: String = "0",
  val remainingSize: String = "0",
  val isolated: Boolean = false,
  val reduceOnly: Boolean = false,
  val status: String = "",
)

@Serializable
data class GumSubaccountDto(
  val subaccountId: Int = 0,
  val pubkey: String = "",
  val name: String? = null,
  val market: String? = null,
  val isolated: Boolean = false,
  val freeBalanceUsd: String = "0",
  val accountValueUsd: String? = null,
  val availableToTradeUsd: String? = null,
  val maintenanceMarginUsd: String? = null,
  val conditionalOrdersCount: Int = 0,
  val leverages: List<GumLeverageSettingDto> = emptyList(),
  val positions: List<GumPositionDto> = emptyList(),
  val openOrders: List<GumOpenOrderDto> = emptyList(),
)

@Serializable
data class GumPerpsAccountResponse(
  val account: String = "",
  val address: String = "",
  val exists: Boolean = false,
  val subaccounts: List<GumSubaccountDto> = emptyList(),
)

@Serializable
data class GumBalancesResponse(
  val account: String = "",
  val address: String = "",
  val usd: String = "0",
  val perpsUsd: String? = null,
  val totalUsd: String = "0",
)

@Serializable
data class GumSignerDto(
  val address: String,
  val signWith: String,
)

@Serializable
data class GumOrderQuoteRequest(
  val address: String,
  val symbol: String,
  val side: String,
  val size: String,
  val sizeCurrency: String = "base",
  val orderType: String = "market",
  val price: String? = null,
  val reduceOnly: Boolean? = null,
  val slippageBps: Int? = null,
  val timeInForce: String? = null,
  val marginMode: String = "cross",
  val subaccountId: Int = 0,
  val clientOrderId: String? = null,
)

@Serializable
data class GumOrderQuoteResponse(
  val account: String = "",
  val symbol: String = "",
  val side: String = "",
  val orderType: String = "market",
  val price: String = "0",
  val quantity: String = "0",
  val usdValue: String = "0",
  val marginMode: String = "cross",
  val reduceOnly: Boolean = false,
  val timeInForce: String? = null,
  val subaccountId: Int = 0,
  val tradingAccount: String = "",
  val clientOrderId: String? = null,
  val expiresAt: String = "",
  val message: String,
  val transaction: String,
  val signer: GumSignerDto,
)

@Serializable
data class GumCancelQuoteRequest(
  val address: String,
  val symbol: String,
  val orderId: String? = null,
  val clientOrderId: String? = null,
  val cancelAll: Boolean? = null,
  val marginMode: String = "cross",
  val subaccountId: Int = 0,
)

@Serializable
data class GumCancelQuoteResponse(
  val account: String = "",
  val symbol: String = "",
  val orderId: String? = null,
  val clientOrderId: String? = null,
  val cancelAll: Boolean = false,
  val marginMode: String = "cross",
  val subaccountId: Int = 0,
  val tradingAccount: String = "",
  val expiresAt: String = "",
  val message: String,
  val transaction: String,
  val signer: GumSignerDto,
)

@Serializable
data class GumLeverageQuoteRequest(
  val address: String,
  val symbol: String,
  val leverage: Int,
  val marginMode: String = "cross",
  val subaccountId: Int = 0,
)

@Serializable
data class GumLeverageQuoteResponse(
  val account: String = "",
  val symbol: String = "",
  val leverage: Int = 1,
  val marginMode: String = "cross",
  val subaccountId: Int = 0,
  val expiresAt: String = "",
  val message: String,
  val transaction: String,
  val signer: GumSignerDto,
)

@Serializable
data class GumTransferQuoteAmount(
  val amount: String? = null,
  val symbol: String = "USD",
)

@Serializable
data class GumTransferQuoteRequest(
  val address: String,
  val amount: String,
  val subaccountId: Int = 0,
)

@Serializable
data class GumTransferQuoteResponse(
  val account: String = "",
  val direction: String = "",
  val amount: GumTransferQuoteAmount? = null,
  val subaccountId: Int = 0,
  val tradingAccount: String = "",
  val expiresAt: String = "",
  val message: String,
  val transaction: String,
  val signer: GumSignerDto,
)

@Serializable
data class GumSubmitSignedRequest(
  val transaction: String,
  val signature: String,
  val dryRun: Boolean? = null,
)

@Serializable
data class GumSubmissionResponse(
  val account: String = "",
  val type: String = "",
  val status: String = "",
  val final: Boolean = false,
  val symbol: String? = null,
  val transactionId: String? = null,
  val clientOrderId: String? = null,
  val explorerUrl: String? = null,
)
