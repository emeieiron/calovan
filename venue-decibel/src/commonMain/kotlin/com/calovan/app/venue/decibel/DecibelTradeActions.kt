package com.calovan.app.venue.decibel

import com.calovan.app.decibel.api.DecibelCommand
import com.calovan.app.decibel.model.MarginMode as DecibelMarginMode
import com.calovan.app.venue.model.MarginMode
import com.calovan.app.venue.model.Market
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.OrderType
import com.calovan.app.venue.model.TradeAction

/** The Decibel transaction for [this] action. */
internal fun TradeAction.toDecibelCommand(): DecibelCommand =
  when (this) {
    is TradeAction.PlaceOrder -> {
      val rules = market.decibelRules()
      if (market.kind == MarketKind.SPOT)
        DecibelCommand.PlaceSpotOrder(account, rules.validated(order))
      else if (order.type == OrderType.TWAP)
        DecibelCommand.PlaceTwapOrder(account, rules.validatedTwap(order))
      else DecibelCommand.PlaceOrder(account, rules.validated(order))
    }
    is TradeAction.CancelOrder ->
      if (kind == MarketKind.SPOT) DecibelCommand.CancelSpotOrder(account, marketId, orderId)
      else DecibelCommand.CancelOrder(account, marketId, orderId)
    is TradeAction.SetPositionTpSl -> {
      val rules = market.decibelRules()
      DecibelCommand.SetPositionTpSl(
        subaccount = account,
        market = market.id,
        takeProfitTrigger = takeProfitTrigger?.let { rules.priceUnits("TP/SL price", it) },
        takeProfitLimit = takeProfitLimit?.let { rules.priceUnits("TP/SL price", it) },
        takeProfitSize = takeProfitSize?.let { rules.sizeUnits("TP/SL size", it) },
        stopLossTrigger = stopLossTrigger?.let { rules.priceUnits("TP/SL price", it) },
        stopLossLimit = stopLossLimit?.let { rules.priceUnits("TP/SL price", it) },
        stopLossSize = stopLossSize?.let { rules.sizeUnits("TP/SL size", it) },
      )
    }
    is TradeAction.CancelPositionTpSl ->
      DecibelCommand.CancelPositionTpSl(account, marketId, orderId)
    is TradeAction.CancelOrders -> error("Decibel cancels one order at a time")
    is TradeAction.ConfigureMarket -> {
      require(leverage in 1..UByte.MAX_VALUE.toInt()) {
        "Choose leverage within this market’s limit"
      }
      DecibelCommand.ConfigureMarket(
        account,
        marketId,
        when (marginMode) {
          MarginMode.CROSS -> DecibelMarginMode.CROSS
          MarginMode.ISOLATED -> DecibelMarginMode.ISOLATED
        },
        leverage.toUByte(),
      )
    }
    is TradeAction.MovePerpSpot -> error("Decibel doesn’t keep perpetuals and spot margin apart")
  }

private fun Market.decibelRules(): DecibelOrderRules =
  rules as? DecibelOrderRules ?: error("Market details are unavailable. Try again.")
