package xyz.mcxross.flare.feature.trade

import xyz.mcxross.flare.venue.model.OpenOrder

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
