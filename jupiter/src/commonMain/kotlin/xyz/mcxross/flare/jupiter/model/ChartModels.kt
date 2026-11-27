package xyz.mcxross.flare.jupiter.model

import kotlinx.serialization.Serializable

@Serializable
data class JupiterCandleDto(
  val timestampMs: Long,
  val open: String,
  val high: String,
  val low: String,
  val close: String,
  val volume: String = "0",
)

@Serializable
data class ChartCandlesResponse(
  val mint: String = "",
  val interval: String = "1h",
  val candles: List<JupiterCandleDto> = emptyList(),
)
