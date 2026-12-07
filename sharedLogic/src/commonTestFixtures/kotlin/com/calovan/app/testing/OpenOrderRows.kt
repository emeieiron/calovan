package com.calovan.app.testing

import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatQuantity
import com.calovan.app.venue.model.OpenOrder

/** An open order's side, size and prices: `Sell 0.01 · at market · trigger $35,000.00`. */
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

/** An order's kind, attached exits and flags: `stop market · Reduce only`. */
fun openOrderConditions(order: OpenOrder): String = buildList {
  order.orderType.takeIf { it.isNotBlank() }?.let { add(it.lowercase().replace('_', ' ')) }
  order.takeProfit?.let { add("TP ${formatPrice(it.triggerPrice)}") }
  order.stopLoss?.let { add("SL ${formatPrice(it.triggerPrice)}") }
  if (order.reduceOnly) add("Reduce only")
}
  .joinToString(" · ")
