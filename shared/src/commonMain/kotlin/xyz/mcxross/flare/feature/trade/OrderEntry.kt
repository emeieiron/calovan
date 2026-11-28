package xyz.mcxross.flare.feature.trade

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong
import xyz.mcxross.flare.core.decimalUnits
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.decimals.ExactDecimal
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType
import xyz.mcxross.flare.venue.model.TwapSchedule

internal fun TradeUiState.entryPrice(side: OrderSide): String? =
  if (orderType == OrderType.LIMIT) limitPriceInput.takeIf(String::isNotBlank)
  else if (side == OrderSide.BUY) marketDetails.orderBook?.bestAsk
  else marketDetails.orderBook?.bestBid

/** Entry and attached exit prices remain decimal strings until the market's rules check them. */
internal fun TradeUiState.orderInput(side: OrderSide): OrderRequest {
  val market = quote?.market ?: error("Select a market first")
  val isSpot = market.kind == MarketKind.SPOT
  val takeProfit = if (isSpot) null else takeProfitInput.takeIf(String::isNotBlank)
  val stopLoss = if (isSpot) null else stopLossInput.takeIf(String::isNotBlank)
  val activeBuilderFeeBps = builderFeeFor(market.kind == MarketKind.SPOT)
  val activeBuilderAddress = if (activeBuilderFeeBps != null) builderAddress else null
  return OrderRequest(
    marketId = market.id,
    side = side,
    type = orderType,
    size = sizeInput,
    price = limitPriceInput.takeIf(String::isNotBlank),
    slippageBps = slippageBps,
    takeProfitTrigger = takeProfit,
    takeProfitLimit = takeProfit,
    stopLossTrigger = stopLoss,
    stopLossLimit = stopLoss,
    builderAddress = activeBuilderAddress,
    builderFeeBps = activeBuilderFeeBps,
    twap = if (orderType == OrderType.TWAP) twapScheduleOrNull() else null,
  )
}

/** Validates attached exits against the live entry before resolving venue order rules. */
internal fun TradeUiState.orderRequest(side: OrderSide): OrderRequest {
  val baseRequest = orderInput(side)
  val request =
    if (orderType == OrderType.TWAP) baseRequest.copy(twap = requireTwapSchedule()) else baseRequest
  val market = checkNotNull(quote).market
  val takeProfit = request.takeProfitTrigger
  val stopLoss = request.stopLossTrigger
  if (takeProfit != null || stopLoss != null) {
    val entry = entryPrice(side) ?: error("An entry price is needed to check your exits")
    val entryUnits = decimalUnits(entry, "Entry price", market.priceDecimals).getOrThrow()
    fun checkExit(input: String?, label: String, above: Boolean) {
      if (input == null) return
      val units = decimalUnits(input, label, market.priceDecimals).getOrThrow()
      require(units > 0uL) { "$label must be greater than zero" }
      require(if (above) units > entryUnits else units < entryUnits) {
        "$label must be ${if (above) "above" else "below"} the entry price"
      }
    }
    checkExit(takeProfit, "Take profit", side == OrderSide.BUY)
    checkExit(stopLoss, "Stop loss", side == OrderSide.SELL)
  }
  return request
}

private fun TradeUiState.parseTwapDurationMinutes(): ULong? =
  twapDurationMinutesInput.trim().toULongOrNull()?.takeIf { it in 2uL..1440uL }

private fun TradeUiState.parseTwapFrequencyMinutes(durationMinutes: ULong): ULong? =
  if (!capabilities.twapInterval) 1uL
  else twapFrequencyMinutesInput.trim().toULongOrNull()?.takeIf { it in 1uL..durationMinutes }

/** The TWAP schedule when both inputs parse cleanly, or null for non-fatal key reads. */
internal fun TradeUiState.twapScheduleOrNull(): TwapSchedule? {
  val durationMinutes = parseTwapDurationMinutes() ?: return null
  val frequencyMinutes = parseTwapFrequencyMinutes(durationMinutes) ?: return null
  return TwapSchedule(
    frequencySeconds = (frequencyMinutes * 60uL).toLong(),
    durationSeconds = (durationMinutes * 60uL).toLong(),
  )
}

/**
 * Validates TWAP inputs without silent fallbacks, rejecting fractional, zero, or out-of-range
 * values.
 */
internal fun TradeUiState.requireTwapSchedule(): TwapSchedule {
  val durationMinutes =
    parseTwapDurationMinutes()
      ?: throw IllegalArgumentException(
        "Duration must be a whole number of minutes between 2 minutes and 24 hours",
      )
  if (!capabilities.twapInterval) {
    return TwapSchedule(
      frequencySeconds = 60L,
      durationSeconds = (durationMinutes * 60uL).toLong(),
    )
  }
  val frequencyMinutes = twapFrequencyMinutesInput.trim().toULongOrNull()
  require(frequencyMinutes != null && frequencyMinutes >= 1uL) {
    "Frequency must be at least 1 minute"
  }
  require(frequencyMinutes <= durationMinutes) { "Frequency cannot exceed duration" }
  return TwapSchedule(
    frequencySeconds = (frequencyMinutes * 60uL).toLong(),
    durationSeconds = (durationMinutes * 60uL).toLong(),
  )
}

/** The order the market's rules accept for [side], or the reasons they don't, one per line. */
internal fun TradeUiState.checkedOrder(side: OrderSide): OrderRequest {
  val market = quote?.market ?: error("Select a market first")
  return when (val check = market.rules.check(orderRequest(side), marketDetails.orderBook)) {
    is OrderCheck.Valid -> check.order
    is OrderCheck.Invalid -> error(check.errors.joinToString("\n"))
  }
}

internal fun TradeUiState.orderInputError(side: OrderSide): String? = runCatching {
  require(sizeInput.isNotBlank()) { "Enter an order size" }
  val market = quote?.market ?: error("Select a market first")
  if (market.kind != MarketKind.SPOT) {
    require(leverage in 1..market.maxLeverage.coerceAtMost(100)) {
      "Choose leverage within this market’s limit"
    }
  }
  if (orderType == OrderType.TWAP) {
    requireTwapSchedule()
  }
  checkedOrder(side)
  balanceError(side)?.let { error(it) }
}
  .exceptionOrNull()
  ?.message

/**
 * Why the account can't pay for the order, judged from the balance the ticket shows: margin for
 * perpetuals, holdings for spot. Null when it can, or while that balance isn't known.
 */
internal fun TradeUiState.balanceError(side: OrderSide): String? {
  val market = quote?.market ?: return null
  val size = sizeInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
  if (market.kind == MarketKind.SPOT && side == OrderSide.SELL) {
    val held = baseBalance ?: return null
    return if (exceeds(size, held)) "You have ${formatTokenBalance(held)} ${market.symbol} to sell"
    else null
  }
  val available = quoteBalance ?: return null
  val estimate = orderEstimate(side) ?: return null
  val isSpot = market.kind == MarketKind.SPOT
  val feeRate = (if (isSpot) fees?.spot else fees?.perp)?.takerRate ?: 0.0
  val fee = estimate.value * feeRate + (estimate.builderFeeAmount ?: 0.0)
  if (isSpot) {
    val asset = market.quoteAsset ?: "USDC"
    return if (exceeds(estimate.value + fee, available)) {
      "Not enough $asset for this order. Available ${formatBalance(available)}"
    } else null
  }
  // Closing part of an opposite position releases margin instead of using it.
  val opening = openingSize(side, sizeInput, size, positionSize)
  if (opening == 0.0) return null
  val effLeverage = leverage.coerceAtLeast(1)
  val needed = (estimate.entryPrice * opening) / effLeverage + fee
  return if (exceeds(needed, available)) {
    "Not enough margin for this order. Available ${formatBalance(available)}"
  } else null
}

private fun openingSize(
  side: OrderSide,
  sizeInput: String,
  size: Double,
  positionSize: String?,
): Double {
  val position = positionSize?.toDoubleOrNull() ?: 0.0
  val opposite = if (side == OrderSide.BUY) position < 0 else position > 0
  if (!opposite) return size
  val exactOpening = runCatching {
    val exactSize = ExactDecimal.parseOrNull(sizeInput) ?: return@runCatching null
    val exactPosition =
      ExactDecimal.parseOrNull(positionSize ?: return@runCatching null) ?: return@runCatching null
    val diff = exactSize - exactPosition.abs()
    if (diff.signum <= 0) 0.0 else diff.toString().toDouble()
  }
    .getOrNull()
  return exactOpening ?: (size - abs(position)).coerceAtLeast(0.0)
}

private fun exceeds(needed: Double, available: Double): Boolean =
  needed > available + maxOf(abs(available), 1.0) * 1e-9

internal data class OrderEstimate(
  val entryPrice: Double,
  val value: Double,
  val profit: Double?,
  val loss: Double?,
  val margin: Double,
  val estLiquidationPrice: Double? = null,
  val builderFeeAmount: Double? = null,
  val builderFeeBps: Int? = null,
)

/** Computes token size for a target USD risk given entry and stop prices, clamped to [maxSize]. */
internal fun computeRiskBasedSize(
  entryPrice: Double,
  stopPrice: Double,
  side: OrderSide,
  riskUsd: Double,
  sizeDecimals: Int,
  maxSize: Double? = null,
): String? {
  if (
    !entryPrice.isFinite() ||
      entryPrice <= 0.0 ||
      !stopPrice.isFinite() ||
      stopPrice <= 0.0 ||
      !riskUsd.isFinite() ||
      riskUsd <= 0.0
  ) {
    return null
  }
  val validSide =
    when (side) {
      OrderSide.BUY -> stopPrice < entryPrice
      OrderSide.SELL -> stopPrice > entryPrice
    }
  if (!validSide) return null
  val distance = abs(entryPrice - stopPrice)
  if (distance <= 1e-12) return null
  var raw = riskUsd / distance
  if (maxSize != null && maxSize.isFinite() && maxSize > 0.0) {
    raw = minOf(raw, maxSize)
  }
  if (!raw.isFinite() || raw <= 0.0) return null
  val decimals = sizeDecimals.coerceIn(0, 8)
  val factor = 10.0.pow(decimals)
  val floored = floor(raw * factor + 1e-9).toLong()
  if (floored <= 0L) return null
  if (decimals == 0) return floored.toString()
  val factorLong = factor.roundToLong().coerceAtLeast(1L)
  val whole = floored / factorLong
  val frac = (floored % factorLong).toString().padStart(decimals, '0').trimEnd('0')
  return if (frac.isEmpty()) whole.toString() else "$whole.$frac"
}

/** Gross P&L for the entered base-asset size; leverage must not multiply this value again. */
internal fun TradeUiState.orderEstimate(side: OrderSide): OrderEstimate? {
  val entry = entryPrice(side)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
  val size = sizeInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return null
  val value = (entry * size).takeIf(Double::isFinite) ?: return null
  val isSpot = quote?.market?.kind == MarketKind.SPOT
  val effLeverage = if (isSpot) 1 else leverage
  if (effLeverage < 1) return null
  val direction = if (side == OrderSide.BUY) 1 else -1
  fun pnl(input: String): Double? =
    if (isSpot) null
    else
      input
        .toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0 }
        ?.let { (it - entry) * size * direction }
        ?.takeIf(Double::isFinite)
  val estLiq =
    if (isSpot) null
    else {
      val liq =
        if (side == OrderSide.BUY) entry * (1.0 - (1.0 / effLeverage.toDouble()) + 0.005)
        else entry * (1.0 + (1.0 / effLeverage.toDouble()) - 0.005)
      liq.takeIf { it.isFinite() && it > 0.0 }
    }
  val activeFeeBps = builderFeeFor(isSpot)
  val builderFeeAmount = activeFeeBps?.let { bps -> value * (bps.toDouble() / 10_000.0) }
  return OrderEstimate(
    entryPrice = entry,
    value = value,
    profit = pnl(takeProfitInput),
    loss = pnl(stopLossInput),
    margin = value / effLeverage,
    estLiquidationPrice = estLiq,
    builderFeeAmount = builderFeeAmount,
    builderFeeBps = activeFeeBps,
  )
}

/**
 * The builder fee an order carries, in bps. Spot and perpetuals keep separate on-chain approvals
 * and their own rates, and an order naming a builder its product hasn't approved is rejected
 * outright, so each product carries its fee only once approved.
 */
internal fun TradeUiState.builderFeeFor(isSpot: Boolean): Int? {
  val approved = if (isSpot) spotBuilderApproved else builderApproved
  val bps = if (isSpot) spotBuilderFeeBps else builderFeeBps
  return bps?.takeIf { approved && it > 0 }
}
