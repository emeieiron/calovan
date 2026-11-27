package xyz.mcxross.flare.jupiter.api

import io.ktor.client.request.parameter
import xyz.mcxross.flare.jupiter.model.ChartCandlesResponse

/** Normalized OHLCV chart history endpoint served by the Flare Jupiter Worker. */
class JupiterChartsService internal constructor(private val api: JupiterApi) {
  suspend fun candles(
    mint: String,
    interval: String,
    fromSec: Long,
    toSec: Long,
  ): ChartCandlesResponse =
    api.get(listOf("charts", "v1", "candles")) {
      parameter("mint", mint)
      parameter("interval", interval)
      parameter("from", fromSec)
      parameter("to", toSec)
    }
}
