package com.calovan.app.jupiter.api

import com.calovan.app.jupiter.model.ChartCandlesResponse
import io.ktor.client.request.parameter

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
