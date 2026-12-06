package com.calovan.app.testing

import com.calovan.app.venue.model.OrderBook
import com.calovan.app.venue.model.OrderCheck
import com.calovan.app.venue.model.OrderRequest
import com.calovan.app.venue.model.OrderRules
import com.calovan.app.venue.model.OrderSide
import com.calovan.app.venue.model.OrderType

/** Accepts every order, pricing a market order at the book's best level. */
object AcceptingOrderRules : OrderRules {
  override val minimumSize: String? = null

  override fun check(order: OrderRequest, orderBook: OrderBook?): OrderCheck =
    OrderCheck.Valid(
      if (order.type == OrderType.MARKET) {
        order.copy(
          price = if (order.side == OrderSide.BUY) orderBook?.bestAsk else orderBook?.bestBid,
        )
      } else order,
    )

  override fun checkExitPrices(takeProfit: String?, stopLoss: String?): String? = null
}
