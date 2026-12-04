package xyz.mcxross.flare.phoenix.model

import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import xyz.mcxross.flare.phoenix.PhoenixCapabilityFlags
import xyz.mcxross.flare.phoenix.PhoenixMarketUnits

/**
 * Decodes Phoenix fields that may be emitted as either JSON strings or numbers (e.g. slots/u64).
 */
object FlexibleLongSerializer : KSerializer<Long> {
  override val descriptor: SerialDescriptor =
    PrimitiveSerialDescriptor("FlexibleLong", PrimitiveKind.STRING)

  override fun serialize(encoder: Encoder, value: Long) {
    encoder.encodeLong(value)
  }

  override fun deserialize(decoder: Decoder): Long {
    if (decoder is JsonDecoder) {
      val prim = decoder.decodeJsonElement() as? JsonPrimitive
      if (prim != null) {
        prim.longOrNull?.let {
          return it
        }
        val text = prim.contentOrNull?.trim()
        if (!text.isNullOrEmpty()) {
          text.toLongOrNull()?.let {
            return it
          }
          runCatching { Instant.parse(text).toEpochMilliseconds() }
            .getOrNull()
            ?.let {
              return it
            }
        }
        prim.doubleOrNull?.toLong()?.let {
          return it
        }
      }
      return 0L
    }
    return decoder.decodeLong()
  }
}

object FlexibleStringSerializer : KSerializer<String> {
  override val descriptor: SerialDescriptor =
    PrimitiveSerialDescriptor("FlexibleString", PrimitiveKind.STRING)

  override fun serialize(encoder: Encoder, value: String) {
    encoder.encodeString(value)
  }

  override fun deserialize(decoder: Decoder): String {
    if (decoder is JsonDecoder) {
      val elem = decoder.decodeJsonElement()
      return (elem as? JsonPrimitive)?.contentOrNull ?: elem.toString()
    }
    return decoder.decodeString()
  }
}

enum class PhoenixSide(val wireValue: Int) {
  Bid(0),
  Ask(1),
}

enum class PhoenixSelfTradeBehavior(val wireValue: Int) {
  Abort(0),
  CancelProvide(1),
  DecrementTake(2),
}

enum class PhoenixDirection(val wireValue: Int) {
  GreaterThan(0),
  LessThan(1),
}

enum class PhoenixStopLossOrderKind(val wireValue: Int) {
  IOC(0),
  Limit(1),
}

@Serializable
data class PhoenixTokenAmount(
  val value: Double = 0.0,
  val decimals: Int = 6,
  val ui: String = "0",
) {
  fun toDoubleOrZero(): Double = ui.toDoubleOrNull() ?: value
}

@Serializable
data class AuthoritySet(
  val rootAuthority: String = "",
  val riskAuthority: String = "",
  val marketAuthority: String = "",
  val oracleAuthority: String = "",
  val adlAuthority: String = "",
  val cancelAuthority: String = "",
  val backstopAuthority: String = "",
)

@Serializable
data class ExchangeLeverageTier(
  val maxLeverage: Double = 1.0,
  @Serializable(with = FlexibleLongSerializer::class) val maxSizeBaseLots: Long = 0L,
  val limitOrderRiskFactor: Double = 0.0,
)

@Serializable
data class ExchangeRiskFactors(
  val maintenance: Double = 0.0,
  val maintenanceBps: Double? = null,
  val backstop: Double = 0.0,
  val highRisk: Double = 0.0,
  val upnl: Double = 0.0,
  val upnlForWithdrawals: Double = 0.0,
  val cancelOrder: Double = 0.0,
)

@Serializable
data class ExchangeFundingConfig(
  val fundingIntervalSeconds: Int = 3600,
  val fundingPeriodSeconds: Int = 28800,
  val maxFundingRatePerInterval: Double = 0.0,
)

@Serializable
data class MarketPublicMetadata(
  val name: String? = null,
  val description: String? = null,
  val logoUri: String? = null,
  val assetClass: String? = null,
  val displayColor: String? = null,
)

@Serializable
data class ExchangeStateSnapshot(
  val programId: String,
  val globalConfig: String,
  val currentAuthorities: AuthoritySet = AuthoritySet(),
  val canonicalMint: String,
  val usdcMint: String,
  val globalVault: String,
  val perpAssetMap: String,
  val globalTraderIndex: List<String> = emptyList(),
  val activeTraderBuffer: List<String> = emptyList(),
  val withdrawQueue: String,
  val runningState: String = "active",
  val active: Boolean = true,
  val gated: Boolean = false,
  val withdrawalsAvailable: Boolean = true,
)

@Serializable
data class ExchangeMarketSnapshot(
  val symbol: String,
  val displayName: String? = null,
  val assetId: Int,
  val marketStatus: String = "active",
  val marketPubkey: String,
  val splinePubkey: String,
  val tickSize: Long,
  val baseLotsDecimals: Int,
  val takerFee: Double = 0.0,
  val makerFee: Double = 0.0,
  val leverageTiers: List<ExchangeLeverageTier> = emptyList(),
  val riskFactors: ExchangeRiskFactors = ExchangeRiskFactors(),
  val fundingConfig: ExchangeFundingConfig = ExchangeFundingConfig(),
  @Serializable(with = FlexibleLongSerializer::class) val openInterestCapBaseLots: Long = 0L,
  @Serializable(with = FlexibleLongSerializer::class) val maxLiquidationSizeBaseLots: Long = 0L,
  val isolatedOnly: Boolean = false,
  val metadata: MarketPublicMetadata? = null,
) {
  val units: PhoenixMarketUnits
    get() = PhoenixMarketUnits(tickSize = tickSize, baseLotsDecimals = baseLotsDecimals)

  val maxLeverage: Int
    get() = leverageTiers.maxOfOrNull { it.maxLeverage }?.toInt()?.coerceAtLeast(1) ?: 20
}

@Serializable
data class ExchangeSnapshotView(
  val version: Int = 1,
  @Serializable(with = FlexibleLongSerializer::class) val sequenceNumber: Long? = null,
  @Serializable(with = FlexibleLongSerializer::class) val slot: Long = 0L,
  val slotIndex: Int = 0,
  val exchange: ExchangeStateSnapshot,
  val markets: List<ExchangeMarketSnapshot> = emptyList(),
)

@Serializable
data class LatestMarketStats(
  val symbol: String,
  @SerialName("timestamp_ms")
  @Serializable(with = FlexibleLongSerializer::class)
  val timestampMs: Long = 0L,
  @SerialName("mark_price") val markPrice: Double = 0.0,
  @SerialName("oracle_price") val oraclePrice: Double = 0.0,
  @SerialName("prev_day_mark_price") val prevDayMarkPrice: Double = 0.0,
  @SerialName("open_interest") val openInterest: Double = 0.0,
  @SerialName("day_volume_usd") val dayVolumeUsd: Double = 0.0,
  @SerialName("day_volume_base") val dayVolumeBase: Double = 0.0,
  @SerialName("current_funding_rate") val currentFundingRate: Double = 0.0,
  @SerialName("eight_hour_funding_rate") val eightHourFundingRate: Double = 0.0,
  @SerialName("annualized_funding_rate") val annualizedFundingRate: Double = 0.0,
)

@Serializable
data class LatestMarketsStatsResponse(
  val markets: List<LatestMarketStats> = emptyList(),
)

@Serializable
data class OrderbookView(
  @Serializable(with = FlexibleLongSerializer::class) val slot: Long = 0L,
  val symbol: String = "",
  val bids: List<List<Double>> = emptyList(),
  val asks: List<List<Double>> = emptyList(),
  val mid: Double? = null,
)

@Serializable
data class L2OrderbookPayload(
  val bids: List<List<Double>> = emptyList(),
  val asks: List<List<Double>> = emptyList(),
  val mid: Double? = null,
)

@Serializable
data class PhoenixCandleV2(
  val time: Long,
  val open: Double,
  val high: Double,
  val low: Double,
  val close: Double,
  val markOpen: Double? = null,
  val markHigh: Double? = null,
  val markLow: Double? = null,
  val markClose: Double? = null,
  val volume: Double? = null,
  val volumeQuote: Double? = null,
  val tradeCount: Int? = null,
  val isFinal: Boolean = true,
)

@Serializable
data class CandlesV2Page(
  val hasMore: Boolean = false,
  val nextCursor: String? = null,
)

@Serializable
data class CandlesV2Response(
  val symbol: String = "",
  val timeframe: String = "",
  val from: Long = 0L,
  val to: Long = 0L,
  val bars: List<PhoenixCandleV2> = emptyList(),
  val page: CandlesV2Page = CandlesV2Page(),
)

@Serializable
data class MarketFillRecord(
  val marketSymbol: String,
  val baseQty: String,
  val quoteQty: String,
  val price: String,
  @Serializable(with = FlexibleLongSerializer::class) val timestamp: Long = 0L,
  val transactionSignature: String = "",
  val instructionType: String = "",
)

@Serializable
data class MarketFillsResponse(
  val data: List<MarketFillRecord> = emptyList(),
  val nextCursor: String? = null,
  val hasMore: Boolean = false,
)

@Serializable
data class TraderStateCapabilities(
  val flags: Int = 0,
  val state: String = "uninitialized",
) {
  val canDeposit: Boolean
    get() = (flags and PhoenixCapabilityFlags.CAN_DEPOSIT) == PhoenixCapabilityFlags.CAN_DEPOSIT
}

@Serializable
data class TraderStateSpotCollateral(
  val assetIndex: Int = 0,
  val symbol: String = "",
  val balance: String = "0",
  val decimals: Int = 6,
)

@Serializable
data class TraderStatePositionMargin(
  val positionValue: PhoenixTokenAmount = PhoenixTokenAmount(),
  val positionInitialMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val initialMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val maintenanceMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val backstopMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val limitOrderMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val liquidationPrice: PhoenixTokenAmount = PhoenixTokenAmount(),
)

@Serializable
data class TraderStateMargin(
  val effectiveCollateral: PhoenixTokenAmount = PhoenixTokenAmount(),
  val effectiveCollateralForWithdrawals: PhoenixTokenAmount = PhoenixTokenAmount(),
  val withdrawableQuoteCollateral: PhoenixTokenAmount = PhoenixTokenAmount(),
  val lockedDepositRemaining: PhoenixTokenAmount = PhoenixTokenAmount(),
  val unrealizedPnl: PhoenixTokenAmount = PhoenixTokenAmount(),
  val discountedUnrealizedPnl: PhoenixTokenAmount = PhoenixTokenAmount(),
  val unsettledFundingOwed: PhoenixTokenAmount = PhoenixTokenAmount(),
  val accumulatedFunding: PhoenixTokenAmount = PhoenixTokenAmount(),
  val portfolioValue: PhoenixTokenAmount = PhoenixTokenAmount(),
  val maintenanceMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val cancelMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val initialMargin: PhoenixTokenAmount = PhoenixTokenAmount(),
  val initialMarginForWithdrawals: PhoenixTokenAmount = PhoenixTokenAmount(),
  val riskState: String = "",
  val riskTier: String = "",
  val positions: Map<String, TraderStatePositionMargin> = emptyMap(),
)

@Serializable
data class TraderStateTrigger(
  val triggerPriceTicks: String = "0",
  val executionPriceTicks: String = "0",
  val side: String = "bid",
  val kind: String = "ioc",
)

@Serializable
data class TraderStateTakeProfitTrigger(
  val takeProfitId: String = "",
  val trigger: TraderStateTrigger = TraderStateTrigger(),
  val status: String = "",
)

@Serializable
data class TraderStateStopLossTrigger(
  val stopLossId: String = "",
  val trigger: TraderStateTrigger = TraderStateTrigger(),
  val status: String = "",
)

@Serializable
data class TraderStateConditionalTrigger(
  val triggerPriceTicks: String = "0",
  val executionPriceTicks: String = "0",
  val side: String = "bid",
  val kind: String = "ioc",
  val attachedOrderSequenceNumber: String? = null,
  val maxSizeLots: String = "0",
  val fillableSizeLots: String = "0",
  val filledSizeLots: String = "0",
  val usePercent: Boolean = false,
  val percent: Int = 0,
)

@Serializable
data class TraderStateConditionalTakeProfitTrigger(
  val conditionalTakeProfitId: String = "",
  val trigger: TraderStateConditionalTrigger = TraderStateConditionalTrigger(),
  val status: String = "",
)

@Serializable
data class TraderStateConditionalStopLossTrigger(
  val conditionalStopLossId: String = "",
  val trigger: TraderStateConditionalTrigger = TraderStateConditionalTrigger(),
  val status: String = "",
)

@Serializable
data class TraderStatePositionSnapshot(
  val symbol: String = "",
  val positionSequenceNumber: String = "0",
  val basePositionLots: String = "0",
  val basePositionUnits: String? = null,
  val entryPriceTicks: String = "0",
  val entryPriceUsd: String? = null,
  val virtualQuotePositionLots: String = "0",
  val unsettledFundingQuoteLots: String = "0",
  val accumulatedFundingQuoteLots: String = "0",
  val takeProfitTriggers: List<TraderStateTakeProfitTrigger> = emptyList(),
  val stopLossTriggers: List<TraderStateStopLossTrigger> = emptyList(),
  val conditionalTakeProfitTriggers: List<TraderStateConditionalTakeProfitTrigger> = emptyList(),
  val conditionalStopLossTriggers: List<TraderStateConditionalStopLossTrigger> = emptyList(),
)

@Serializable
data class TraderStateMarketLimitOrderRow(
  val change: String? = null,
  val orderSequenceNumber: String = "0",
  val side: String = "bid",
  val orderType: String = "limit",
  val conditionalKind: String? = null,
  val priceTicks: String = "0",
  val priceUsd: String = "0",
  val sizeRemainingLots: String = "0",
  val sizeRemainingUnits: String? = null,
  val initialSizeLots: String = "0",
  val reduceOnly: Boolean = false,
  val isStopLoss: Boolean = false,
  val isStopLossDirection: Boolean = false,
  val isConditionalOrder: Boolean = false,
  val status: String = "open",
)

@Serializable
data class TraderStateLimitOrderEvent(
  val symbol: String = "",
  val orders: List<TraderStateMarketLimitOrderRow> = emptyList(),
)

@Serializable
data class TraderStateTriggerSnapshot(
  val symbol: String = "",
  val takeProfitTriggers: List<TraderStateTakeProfitTrigger> = emptyList(),
  val stopLossTriggers: List<TraderStateStopLossTrigger> = emptyList(),
  val conditionalTakeProfitTriggers: List<TraderStateConditionalTakeProfitTrigger> = emptyList(),
  val conditionalStopLossTriggers: List<TraderStateConditionalStopLossTrigger> = emptyList(),
)

@Serializable
data class TraderStateSubaccountSnapshot(
  val subaccountIndex: Int = 0,
  val sequence: Long = 0L,
  val collateral: String = "0",
  val spotCollaterals: List<TraderStateSpotCollateral> = emptyList(),
  val capabilities: TraderStateCapabilities? = null,
  val margin: TraderStateMargin? = null,
  val marginError: String? = null,
  val positions: List<TraderStatePositionSnapshot> = emptyList(),
  val orders: List<TraderStateLimitOrderEvent> = emptyList(),
  val triggers: List<TraderStateTriggerSnapshot> = emptyList(),
)

@Serializable
data class TraderStatePositionDelta(
  val symbol: String = "",
  val change: String = "updated",
  val position: TraderStatePositionSnapshot? = null,
)

@Serializable
data class TraderStateTradeHistoryDelta(
  val timestamp: Long = 0L,
  val slot: Long = 0L,
  val market: String = "",
  val instructionType: String = "",
  val tradeType: String = "market",
  val fillId: String? = null,
  val baseQtyBefore: String = "0",
  val baseQtyAfter: String = "0",
  val size: String = "0",
  val liquidity: String = "taker",
  val price: String = "0",
  val fee: String = "0",
  val realizedPnl: String = "0",
  val signature: String? = null,
)

@Serializable
data class TraderStateSubaccountDelta(
  val subaccountIndex: Int = 0,
  val sequence: Long = 0L,
  val collateral: String = "0",
  val spotCollaterals: List<TraderStateSpotCollateral> = emptyList(),
  val capabilities: TraderStateCapabilities? = null,
  val positions: List<TraderStatePositionDelta> = emptyList(),
  val orders: List<TraderStateLimitOrderEvent> = emptyList(),
  val tradeHistory: List<TraderStateTradeHistoryDelta> = emptyList(),
)

@Serializable
data class TraderStateSnapshot(
  val version: Int = 1,
  val capabilities: TraderStateCapabilities = TraderStateCapabilities(),
  val makerFeeOverrideMultiplier: Double = 0.0,
  val takerFeeOverrideMultiplier: Double = 0.0,
  val subaccounts: List<TraderStateSubaccountSnapshot> = emptyList(),
)

@Serializable
data class TraderStateSnapshotResponse(
  val authority: String = "",
  val traderPdaIndex: Int = 0,
  @Serializable(with = FlexibleLongSerializer::class) val slot: Long = 0L,
  val slotIndex: Int = 0,
  val snapshot: TraderStateSnapshot = TraderStateSnapshot(),
)

@Serializable
data class FillRecord(
  val marketSymbol: String = "",
  val signature: String? = null,
  val fillId: String? = null,
  @Serializable(with = FlexibleLongSerializer::class) val timestamp: Long = 0L,
  @Serializable(with = FlexibleLongSerializer::class) val slot: Long = 0L,
  val instructionType: String = "",
  val baseLotsBefore: String = "0",
  val baseLotsAfter: String = "0",
  val baseLotsDelta: String = "0",
  val price: String = "0",
  val realizedPnl: String = "0",
  val fees: String = "0",
  val liquidity: String = "taker",
  @Serializable(with = FlexibleLongSerializer::class) val orderSequenceNumber: Long? = null,
  val tradeType: String = "market",
)

@Serializable
data class FillsResponse(
  val data: List<FillRecord> = emptyList(),
  val nextCursor: String? = null,
  val hasMore: Boolean = false,
)

@Serializable
data class OrderHistoryItem(
  val orderSequenceNumber: String = "0",
  val marketSymbol: String = "",
  val status: String = "",
  @Serializable(with = FlexibleStringSerializer::class) val side: String = "bid",
  val isReduceOnly: Boolean = false,
  val price: String = "0",
  val baseQty: String = "0",
  val remainingBaseQty: String = "0",
  val filledBaseQty: String = "0",
  val placedAt: Long? = null,
  val completedAt: Long? = null,
)

@Serializable
data class OrderHistoryResponse(
  val data: List<OrderHistoryItem> = emptyList(),
  val nextCursor: String? = null,
  val hasMore: Boolean = false,
)

@Serializable
data class TraderFundingHistoryEvent(
  @Serializable(with = FlexibleLongSerializer::class) val timestamp: Long = 0L,
  val symbol: String = "",
  val fundingPayment: String = "0",
  val fundingRatePercentage: String = "0",
  val positionSize: String = "0",
  val positionSide: String = "",
  val subaccountIndex: Int = 0,
)

@Serializable
data class TraderFundingHistoryResponse(
  val events: List<TraderFundingHistoryEvent> = emptyList(),
  val nextCursor: String? = null,
  val hasMore: Boolean = false,
)

@Serializable
data class PortfolioValueDataPoint(
  val timestamp: Long = 0L,
  val startTime: Long = 0L,
  val endTime: Long = 0L,
  val value: Double = 0.0,
)

@Serializable
data class PnlDataPoint(
  val timestamp: Long = 0L,
  val startTime: Long = 0L,
  val endTime: Long = 0L,
  val cumulativePnl: Double = 0.0,
  val unrealizedPnl: Double = 0.0,
  val cumulativeFundingPayment: Double = 0.0,
  val cumulativeTakerFee: Double = 0.0,
  val cumulativeMakerFee: Double = 0.0,
)

@Serializable
data class CheckWalletResponse(
  val whitelisted: Boolean = false,
  @SerialName("whitelisted_at") val whitelistedAt: String? = null,
  @SerialName("invite_code_used") val inviteCodeUsed: String? = null,
)

@Serializable
data class ReferralActivationPermissionResponse(
  @SerialName("trader_onboarder") val traderOnboarder: String,
  @SerialName("risk_authority") val riskAuthority: String,
  @SerialName("permission_account") val permissionAccount: String,
)

@Serializable
data class ActivateReferralTxRequest(
  @SerialName("referral_code") val referralCode: String,
  @SerialName("trader_authority") val traderAuthority: String,
  @SerialName("trader_pda_index") val traderPdaIndex: Int = 0,
  @SerialName("trader_subaccount_index") val traderSubaccountIndex: Int = 0,
  @SerialName("recent_blockhash") val recentBlockhash: String,
  val transaction: String,
)

@Serializable
data class ActivateReferralTxResponse(
  val signature: String? = null,
  @SerialName("trader_pda") val traderPda: String = "",
  @SerialName("referral_code") val referralCode: String = "",
  val status: String = "",
)

@Serializable
data class ApiInstructionAccountMeta(
  val pubkey: String,
  val isSigner: Boolean,
  val isWritable: Boolean,
)

@Serializable
data class ApiInstructionResponse(
  val data: List<Int>,
  val keys: List<ApiInstructionAccountMeta>,
  val programId: String,
)

@Serializable
data class BuildRegisterIxsRequest(
  val traderAuthority: String,
  val txFeePayer: String,
  val maxPositions: Int = 128,
)

@Serializable
data class BuildRegisterIxsResponse(
  val instructions: List<ApiInstructionResponse> = emptyList(),
  val traderPda: String = "",
  val traderOnboarder: String = "",
  val txFeePayer: String = "",
  val maxPositions: Int = 128,
  val includeRegisterTrader: Boolean = false,
)

@Serializable
data class SendRegisterIxsRequest(
  val transaction: String,
  val traderAuthority: String,
  val txFeePayer: String,
  val maxPositions: Int = 128,
  val traderPdaIndex: Int = 0,
  val traderSubaccountIndex: Int = 0,
)

@Serializable
data class SendRegisterIxsResponse(
  val signature: String = "",
  val traderPda: String = "",
  val traderOnboarder: String = "",
  val txFeePayer: String = "",
  val maxPositions: Int = 128,
  val includeRegisterTrader: Boolean = false,
)

/** On-chain decoded header of a Phoenix `Trader` PDA account. */
data class PhoenixTraderHeader(
  val traderPda: String,
  val authority: String,
  val positionAuthority: String,
  val quoteLotCollateral: Long,
  val flags: Int,
  val maxPositions: Int,
  val traderPdaIndex: Int,
  val subaccountIndex: Int,
) {
  val canDeposit: Boolean
    get() = (flags and PhoenixCapabilityFlags.CAN_DEPOSIT) == PhoenixCapabilityFlags.CAN_DEPOSIT
}
