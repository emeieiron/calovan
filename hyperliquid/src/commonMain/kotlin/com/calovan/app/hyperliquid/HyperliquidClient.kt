package com.calovan.app.hyperliquid

import com.calovan.app.hyperliquid.api.DefaultExchangeService
import com.calovan.app.hyperliquid.api.DefaultInfoService
import com.calovan.app.hyperliquid.api.DefaultStreamService
import com.calovan.app.hyperliquid.api.ExchangeService
import com.calovan.app.hyperliquid.api.HyperliquidApi
import com.calovan.app.hyperliquid.api.InfoService
import com.calovan.app.hyperliquid.api.StreamService
import com.calovan.app.hyperliquid.signing.ClockNonceSource
import com.calovan.app.hyperliquid.signing.NonceSource
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json

/**
 * Entry point to Hyperliquid's API. [wsHttpClient] needs the WebSockets plugin installed for
 * [stream]; reads need no credentials. [exchange] signs with the caller's keys and takes its nonces
 * from [nonces], which must be strictly increasing for each signer.
 */
class HyperliquidClient(
  httpClient: HttpClient,
  val config: HyperliquidConfig = HyperliquidConfig(),
  json: Json = DefaultJson,
  nonces: NonceSource = ClockNonceSource(),
  wsHttpClient: HttpClient = httpClient,
) {
  private val api = HyperliquidApi(httpClient, config, json)

  val info: InfoService = DefaultInfoService(api)
  val stream: StreamService = DefaultStreamService(wsHttpClient, config, json)
  val exchange: ExchangeService = DefaultExchangeService(api, config.deployment, nonces)

  fun close() = stream.close()

  companion object {
    val DefaultJson = Json {
      ignoreUnknownKeys = true
      explicitNulls = false
      isLenient = false
    }
  }
}
