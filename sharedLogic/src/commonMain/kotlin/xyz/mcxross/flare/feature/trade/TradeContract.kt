package xyz.mcxross.flare.feature.trade

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.MarketDetails
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.OrderFeeReview
import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.store.SessionRecapEntity
import xyz.mcxross.flare.venue.VenueCapabilities
import xyz.mcxross.flare.venue.model.AccountOverview
import xyz.mcxross.flare.venue.model.ActionState
import xyz.mcxross.flare.venue.model.Candle
import xyz.mcxross.flare.venue.model.ChartTimeframe
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.NetworkFee
import xyz.mcxross.flare.venue.model.OpenOrder
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.Position
import xyz.mcxross.flare.venue.model.TradingFees

enum class ChartStyle {
  LINE,
  CANDLESTICK,
}

fun ChartStyle.flipped(): ChartStyle =
  if (this == ChartStyle.LINE) ChartStyle.CANDLESTICK else ChartStyle.LINE

data class TradeUiState(
  /** What the venue supports; the ticket hides the rest. */
  val capabilities: VenueCapabilities = VenueCapabilities.All,
  /** What the wallet still needs when its setup was left for later; its actions wait meanwhile. */
  val setupNeed: SetupNeed? = null,
  val quote: MarketQuote? = null,
  val timeframe: ChartTimeframe = ChartTimeframe.Default,
  val chartStyle: ChartStyle = ChartStyle.LINE,
  val showRsi: Boolean = false,
  val showMacd: Boolean = false,
  val candles: List<Candle> = emptyList(),
  val chartLoading: Boolean = false,
  val stale: Boolean = true,
  val quoteUpdatedAtMs: Long? = null,
  val error: String? = null,
  val tradingEnabled: Boolean = false,
  val marketDetails: MarketDetails = MarketDetails(),
  val orderType: OrderType = OrderType.MARKET,
  val sizeInput: String = "",
  val limitPriceInput: String = "",
  val takeProfitInput: String = "",
  val stopLossInput: String = "",
  val leverage: Int = 1,
  val positionLeverage: Int? = null,
  val positionIsolated: Boolean? = null,
  /** The open position's signed size in this market, negative for a short; null with none. */
  val positionSize: String? = null,
  val leverageTransaction: ActionState? = null,
  val slippageBps: Int = 50,
  val orderBusy: Boolean = false,
  val feeReview: OrderFeeReview? = null,
  val feeReviewPrepared: Boolean = false,
  val feeReviewLoading: Boolean = false,
  val feeReviewError: String? = null,
  val entryNetworkFee: NetworkFee? = null,
  val orderError: String? = null,
  val transaction: ActionState? = null,
  val tradingKeyAddress: String? = null,
  val tradingAccountAddress: String? = null,
  val lastSide: OrderSide? = null,
  val quoteBalance: Double? = null,
  val baseBalance: Double? = null,
  val fees: TradingFees? = null,
  val builderAddress: String? = null,
  val builderFeeBps: Int? = null,
  val builderApproved: Boolean = false,
  val spotBuilderFeeBps: Int? = null,
  val spotBuilderApproved: Boolean = false,
  val twapDurationMinutesInput: String = "60",
  val twapFrequencyMinutesInput: String = "1",
  val showsNetworkFees: Boolean = true,
  val feeToken: String = "",
  val room: TradeRoomState? = null,
  val activeRoomElsewhere: TradeRoomState? = null,
  val roomBusy: Boolean = false,
  val roomError: String? = null,
  val roomViewportSyncTarget: RoomViewportSyncTarget? = null,
  val appliedSetupBasisNote: String? = null,
  val activePosition: Position? = null,
  val marketOpenOrders: List<OpenOrder> = emptyList(),
  val marketAlerts: List<PriceAlertEntity> = emptyList(),
  val activeAlerts: List<PriceAlertEntity> = emptyList(),
  val maxActiveAlerts: Int = FlareRuntimeConfig.DEFAULT_MAX_ACTIVE_ALERTS,
  val alertBusy: Boolean = false,
  val alertError: String? = null,
  val alertCreatedSeq: Long = 0L,
  val chartPositionBusy: Boolean = false,
  val chartPositionNotice: String? = null,
  val lastCommittedRecap: SessionRecapEntity? = null,
) {
  /** The order is on its way or landed: its receipt shows while it settles. */
  val orderSent: Boolean
    get() = transaction is ActionState.Pending || transaction is ActionState.Committed

  val orderFeePaymentBlocked: Boolean
    get() = feeReview?.isPaymentBlocked == true

  val orderFeesNeedRetry: Boolean
    get() = orderFeePaymentBlocked || feeReviewError != null

  val orderFeePaymentError: String?
    get() = feeReview?.paymentError(feeToken)

  /** The fee estimate retained on a definite sponsorship rejection. */
  val selfPayEstimate: ULong?
    get() = if (showsNetworkFees) (transaction as? ActionState.Failed)?.selfPay?.estimate else null

  fun availableDisplay(side: OrderSide): String? {
    val isSpot = quote?.market?.kind == MarketKind.SPOT
    return if (isSpot) {
      if (side == OrderSide.BUY) {
        quoteBalance?.let { formatBalance(it) }
      } else {
        val symbol = quote?.market?.symbol.orEmpty()
        baseBalance?.let { "${formatTokenBalance(it)} $symbol".trim() }
      }
    } else {
      quoteBalance?.let { formatBalance(it) }
    }
  }
}

sealed interface TradeIntent {
  data class SelectMarket(val marketAddress: String?) : TradeIntent

  data class SelectTimeframe(val timeframe: ChartTimeframe) : TradeIntent

  /** The chart has panned close to its oldest loaded candle. */
  data object LoadOlderCandles : TradeIntent

  data class SelectChartStyle(val style: ChartStyle) : TradeIntent

  data object ToggleRsi : TradeIntent

  data object ToggleMacd : TradeIntent

  data class SetOrderType(val type: OrderType) : TradeIntent

  data class SetSize(val value: String) : TradeIntent

  data class SetLimitPrice(val value: String) : TradeIntent

  data class SetTakeProfit(val value: String) : TradeIntent

  data class SetStopLoss(val value: String) : TradeIntent

  data class SetLeverage(val value: Int) : TradeIntent

  data class SetTwapDurationMinutes(val value: String) : TradeIntent

  data class SetTwapFrequencyMinutes(val value: String) : TradeIntent

  data class PrepareOrderFees(val side: OrderSide) : TradeIntent

  /** Reviews the fee quietly while the order is edited, so its review opens ready. */
  data class PrefetchOrderFees(val side: OrderSide) : TradeIntent

  data class Submit(val side: OrderSide) : TradeIntent

  data object DismissOrderReceipt : TradeIntent

  data object ToggleRoomDrawingEdit : TradeIntent

  data class SetRoomDrawingEdit(val editing: Boolean) : TradeIntent

  data class SelectRoomDrawTool(val tool: ChartDrawTool) : TradeIntent

  data class BeginRoomDrawingDrag(
    val drawingId: String,
    val initialSnapshot: SyncedChartDrawing?,
  ) : TradeIntent

  data class EndRoomDrawingDrag(
    val drawingId: String,
    val finalDrawing: SyncedChartDrawing?,
    val deleted: Boolean,
  ) : TradeIntent

  data class UpsertRoomDrawing(
    val drawing: SyncedChartDrawing,
    val recordUndo: Boolean = false,
  ) : TradeIntent

  data class RemoveRoomDrawing(
    val drawingId: String,
    val showUndoPill: Boolean = true,
  ) : TradeIntent

  data object UndoRoomDrawing : TradeIntent

  data object UndoRecentRoomDelete : TradeIntent

  data class LocalChartViewportChanged(
    val rightTimeMs: Long,
    val visibleCandles: Double,
    val isUserGesture: Boolean,
  ) : TradeIntent

  data object FollowRoomPresenter : TradeIntent

  data class JumpRoomChartToTime(val timeMs: Long) : TradeIntent

  data class SetRoomPresenter(val participantId: String) : TradeIntent

  data class SetRoomHostOnlyDraw(val hostOnly: Boolean) : TradeIntent

  data class SetRoomLocked(val locked: Boolean) : TradeIntent

  data object ClearRoomDrawings : TradeIntent

  data class MuteRoomParticipant(val participantId: String) : TradeIntent

  data class KickRoomParticipant(val participantId: String) : TradeIntent

  data object SwitchRoomToCurrentMarket : TradeIntent

  data class UpdateRoomDisplayName(val displayName: String) : TradeIntent

  data class SetRoomSharePosition(val share: Boolean) : TradeIntent

  data class SetRoomHidePositionSize(val hideSize: Boolean) : TradeIntent

  data class SelectRoomAudioDevice(val deviceId: String) : TradeIntent

  data object RoomDrawingLockedHint : TradeIntent

  data object ClearRoomNotice : TradeIntent

  data class ApplyPositionSetup(val setup: SyncedChartDrawing.PositionSetup) : TradeIntent

  data object MatchSetupToMark : TradeIntent

  data class MoveRoomLaserPointer(val timeMs: Long?, val price: Double?) : TradeIntent

  data class SendRoomReaction(val kind: RoomReactionKind, val drawingId: String? = null) :
    TradeIntent

  data object ToggleRoomMic : TradeIntent

  data object StartRoom : TradeIntent

  data class JoinRoom(val codeOrLink: String) : TradeIntent

  data object LeaveRoom : TradeIntent

  data object EndRoomForEveryone : TradeIntent

  data object ClearRoomError : TradeIntent

  data class ApplyRiskUsd(val side: OrderSide, val riskUsd: Double) : TradeIntent

  data class ApplyRiskPercent(val side: OrderSide, val percent: Double) : TradeIntent

  data class UpdatePositionTpSlFromChart(val takeProfit: Double?, val stopLoss: Double?) :
    TradeIntent

  data class ReplaceLimitOrderFromChart(val order: OpenOrder, val newPrice: Double) : TradeIntent

  data object ClearChartPositionNotice : TradeIntent

  data class CreatePriceAlert(val targetPrice: Double, val notifyRoom: Boolean) : TradeIntent

  data class DeletePriceAlert(val alertId: String) : TradeIntent

  data object ClearAlertError : TradeIntent
}

internal fun buildSetupBasisNote(
  setup: SyncedChartDrawing.PositionSetup,
  markPrice: Double,
  authorVenue: String?,
  localVenueId: String,
  localVenueName: String,
): String? {
  if (markPrice <= 0.0 || !markPrice.isFinite() || setup.entryPrice <= 0.0) return null
  val basisPct = ((setup.entryPrice - markPrice) / markPrice) * 100.0
  val basisSign = if (basisPct >= 0.0) "+" else "−"
  val absText = formatPercent(abs(basisPct))
  val formattedPct = "$basisSign$absText"
  val isCrossVenue =
    !authorVenue.isNullOrBlank() && !authorVenue.equals(localVenueId, ignoreCase = true)
  val crossesMark =
    (setup.isLong && setup.entryPrice > markPrice) ||
      (!setup.isLong && setup.entryPrice < markPrice)
  return when {
    isCrossVenue -> {
      val venueLabel = authorVenue.replaceFirstChar { it.uppercaseChar() }
      "$venueLabel setup · $formattedPct vs $localVenueName mark"
    }
    crossesMark -> "Entry crosses current mark ($formattedPct)"
    else -> null
  }
}

fun formatEditablePrice(price: Double, priceDecimals: Int): String {
  if (!price.isFinite() || price <= 0.0) return ""
  val decimals = priceDecimals.coerceIn(0, 8)
  val factor = 10.0.pow(decimals)
  val scaled = (price * factor).roundToLong()
  if (decimals == 0) return scaled.toString()
  val factorLong = factor.roundToLong().coerceAtLeast(1L)
  val whole = scaled / factorLong
  val frac = (scaled % factorLong).toString().padStart(decimals, '0').trimEnd('0')
  return if (frac.isEmpty()) whole.toString() else "$whole.$frac"
}

/**
 * The USDC a spot buy can spend: the venue's own figure where it gives one, such as Hyperliquid's
 * unified margin whose spot USDC already holds the perpetuals' value, else spot USDC plus what
 * perpetuals can withdraw.
 */
fun spotQuoteBalance(overview: AccountOverview?): Double? {
  val balances = overview?.balances ?: return null
  balances.spotBuyingPower?.let {
    return it
  }
  val cash = balances.spot?.assets?.filter { it.symbol.equals("USDC", true) }?.sumOf { it.amount }
  return cash?.plus(overview.withdrawable)
}
