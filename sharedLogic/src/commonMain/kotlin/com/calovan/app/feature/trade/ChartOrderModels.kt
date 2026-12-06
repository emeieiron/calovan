package com.calovan.app.feature.trade

import com.calovan.app.venue.model.OpenOrder

sealed interface ChartEditableLine {
  val currentPrice: Double

  data class PositionTp(override val currentPrice: Double) : ChartEditableLine

  data class PositionSl(override val currentPrice: Double) : ChartEditableLine

  data class LimitOrderLine(
    val order: OpenOrder,
    override val currentPrice: Double,
  ) : ChartEditableLine
}

data class PendingChartLineEdit(
  val line: ChartEditableLine,
  val newPrice: Double,
)

data class DraftOrderOverlay(
  val entryPrice: Double?,
  val takeProfitPrice: Double?,
  val stopLossPrice: Double?,
  val estLiquidationPrice: Double?,
  val isLong: Boolean,
)
