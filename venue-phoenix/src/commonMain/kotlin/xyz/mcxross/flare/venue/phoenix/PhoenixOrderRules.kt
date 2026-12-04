package xyz.mcxross.flare.venue.phoenix

import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.phoenix.PhoenixMarketUnits
import xyz.mcxross.flare.phoenix.PhoenixUnits
import xyz.mcxross.flare.phoenix.model.PhoenixSide
import xyz.mcxross.flare.venue.model.OrderBook
import xyz.mcxross.flare.venue.model.OrderCheck
import xyz.mcxross.flare.venue.model.OrderRequest
import xyz.mcxross.flare.venue.model.OrderRules
import xyz.mcxross.flare.venue.model.OrderSide
import xyz.mcxross.flare.venue.model.OrderType

/**
 * Validates Phoenix Perps orders against the market's exact `tickSize` and `baseLotsDecimals` rules
 * and computes conservative slippage-bounded IOC prices for market orders.
 */
class PhoenixOrderRules(
  private val units: PhoenixMarketUnits,
) : OrderRules {
  private val minStep: Double = PhoenixUnits.baseLotStepSize(units.baseLotsDecimals)
  private val priceDecimals: Int = PhoenixUnits.priceDecimals(units)

  override val minimumSize: String =
    if (units.baseLotsDecimals <= 0) {
      PhoenixUnits.baseLotsToBaseUnits(1L, units.baseLotsDecimals).toLong().toString()
    } else {
      formatQuantity(minStep, units.baseLotsDecimals.coerceIn(0, 8))
    }

  override fun check(order: OrderRequest, orderBook: OrderBook?): OrderCheck {
    val errors = mutableListOf<String>()
    if (order.type == OrderType.TWAP) {
      errors += "TWAP orders are not yet enabled on Phoenix."
    }

    val lots = runCatching {
      PhoenixUnits.baseUnitsToBaseLots(order.size, units.baseLotsDecimals)
    }
      .getOrNull()
    if (lots == null || lots <= 0L) {
      errors += "Order size must be at least $minimumSize."
    }

    val side = if (order.side == OrderSide.BUY) PhoenixSide.Bid else PhoenixSide.Ask
    var resolvedPrice: String? = order.price?.trim()?.takeIf { it.isNotEmpty() }

    when (order.type) {
      OrderType.LIMIT -> {
        if (resolvedPrice == null) {
          errors += "Enter a limit price."
        } else {
          val ticks = runCatching { PhoenixUnits.orderPriceUsdToTicks(resolvedPrice, units, side) }
          if (ticks.isFailure) {
            errors += "Enter a valid limit price above zero."
          } else {
            resolvedPrice =
              formatQuantity(PhoenixUnits.ticksToUsd(ticks.getOrThrow(), units), priceDecimals)
          }
        }
      }
      OrderType.MARKET -> {
        val refLevel =
          if (order.side == OrderSide.BUY) orderBook?.bestAsk ?: orderBook?.bestBid
          else orderBook?.bestBid ?: orderBook?.bestAsk
        val refPrice = refLevel?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val limitFromSlippage =
          if (refPrice != null) {
            val factor = order.slippageBps.coerceIn(1, 5_000).toDouble() / 10_000.0
            val bound =
              if (order.side == OrderSide.BUY) refPrice * (1.0 + factor)
              else (refPrice * (1.0 - factor)).coerceAtLeast(PhoenixUnits.displayTickSize(units))
            val ticks = runCatching {
              PhoenixUnits.orderPriceUsdToTicks(bound, units, side)
            }
              .getOrNull()
            ticks?.let { formatQuantity(PhoenixUnits.ticksToUsd(it, units), priceDecimals) }
          } else {
            resolvedPrice
          }
        resolvedPrice = limitFromSlippage
      }
      OrderType.TWAP -> Unit
    }

    checkExitPrices(order.takeProfitTrigger, order.stopLossTrigger)?.let { errors += it }

    if (errors.isNotEmpty()) return OrderCheck.Invalid(errors)
    val snappedSize =
      formatQuantity(
        PhoenixUnits.baseLotsToBaseUnits(lots!!, units.baseLotsDecimals),
        PhoenixUnits.sizeDecimals(units.baseLotsDecimals),
      )
    return OrderCheck.Valid(order.copy(size = snappedSize, price = resolvedPrice))
  }

  override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? {
    val tp = takeProfit?.trim()?.takeIf { it.isNotEmpty() }
    val sl = stopLoss?.trim()?.takeIf { it.isNotEmpty() }
    if (tp != null) {
      val ok = runCatching { PhoenixUnits.priceUsdToTicks(tp, units) > 0L }.getOrDefault(false)
      if (!ok) return "Enter a valid take-profit price above zero."
    }
    if (sl != null) {
      val ok = runCatching { PhoenixUnits.priceUsdToTicks(sl, units) > 0L }.getOrDefault(false)
      if (!ok) return "Enter a valid stop-loss price above zero."
    }
    return null
  }
}
