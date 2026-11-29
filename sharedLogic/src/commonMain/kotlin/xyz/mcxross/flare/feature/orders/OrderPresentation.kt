package xyz.mcxross.flare.feature.orders

import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.venue.model.FillDirection
import xyz.mcxross.flare.venue.model.FundMovementKind
import xyz.mcxross.flare.venue.model.FundingPayment
import xyz.mcxross.flare.venue.model.OpenOrder

/**
 * An open order's side, size and prices, as its row reads: `Sell 0.01 · at market · trigger
 * $35,000.00`.
 */
fun openOrderSummary(order: OpenOrder): String = buildList {
  add(
    "${if (order.isBuy) "Buy" else "Sell"} " +
      if (order.coversPosition) "entire position"
      else order.remainingSize?.let { formatQuantity(it) } ?: "—",
  )
  add(order.price?.let { "at ${formatPrice(it)}" } ?: "at market")
  order.triggerPrice?.let { add("trigger ${formatPrice(it)}") }
}
  .joinToString(" · ")

fun fillLabel(direction: FillDirection, action: String): String =
  when (direction) {
    FillDirection.OPEN_LONG -> "Opened long"
    FillDirection.CLOSE_LONG -> "Closed long"
    FillDirection.OPEN_SHORT -> "Opened short"
    FillDirection.CLOSE_SHORT -> "Closed short"
    FillDirection.OTHER -> action.ifBlank { "Fill" }
  }

fun fundingLabel(payment: FundingPayment): String =
  if (payment.direction == FillDirection.OTHER) payment.action.ifBlank { "Funding payment" }
  else fillLabel(payment.direction, payment.action)

/** An order's kind, attached exits and flags, as its row reads: `stop market · Reduce only`. */
fun openOrderConditions(order: OpenOrder): String = buildList {
  order.orderType.takeIf { it.isNotBlank() }?.let { add(it.lowercase().replace('_', ' ')) }
  order.takeProfit?.let { add("TP ${formatPrice(it.triggerPrice)}") }
  order.stopLoss?.let { add("SL ${formatPrice(it.triggerPrice)}") }
  if (order.reduceOnly) add("Reduce only")
}
  .joinToString(" · ")

fun fundMovementLabel(kind: FundMovementKind): String =
  when (kind) {
    FundMovementKind.DEPOSIT -> "Deposit"
    FundMovementKind.WITHDRAWAL -> "Withdrawal"
    FundMovementKind.TRANSFER_IN -> "Transfer in"
    FundMovementKind.TRANSFER_OUT -> "Transfer out"
    FundMovementKind.VAULT_DEPOSIT -> "Vault deposit"
    FundMovementKind.VAULT_WITHDRAWAL -> "Vault withdrawal"
    FundMovementKind.REWARD -> "Reward"
  }
