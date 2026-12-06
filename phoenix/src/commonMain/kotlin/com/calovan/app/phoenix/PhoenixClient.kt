package com.calovan.app.phoenix

import com.calovan.app.phoenix.api.DefaultPhoenixStreamService
import com.calovan.app.phoenix.api.PhoenixHttpService
import com.calovan.app.phoenix.api.PhoenixStreamService
import com.calovan.app.solana.SolanaRpcClient
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * Standalone multiplatform client for Phoenix Perpetuals (Ellipsis Labs).
 *
 * Owns its Ktor [HttpClient] (unless an external [httpClient] is injected for tests) and exposes
 * REST ([api]), WebSocket ([stream]), and Solana JSON-RPC ([rpc]) services.
 */
class PhoenixClient(
  val config: PhoenixConfig = PhoenixConfig(),
  httpClient: HttpClient? = null,
  json: Json = PhoenixHttpService.DefaultPhoenixJson,
  streamService: PhoenixStreamService? = null,
) {
  private val ownsClient: Boolean = httpClient == null
  private val client: HttpClient = httpClient ?: createDefaultHttpClient(json)

  val api: PhoenixHttpService = PhoenixHttpService(client, config, json)
  val rpc: SolanaRpcClient = SolanaRpcClient(client, config.rpcEndpoints, json)
  val stream: PhoenixStreamService =
    streamService ?: DefaultPhoenixStreamService(client = client, config = config, json = json)

  fun setLiveDataEnabled(enabled: Boolean) {
    stream.setEnabled(enabled)
  }

  fun close() {
    stream.close()
    if (ownsClient) client.close()
  }

  companion object {
    fun createDefaultHttpClient(json: Json = PhoenixHttpService.DefaultPhoenixJson): HttpClient =
      HttpClient {
        configurePhoenixClient(json)
      }

    internal fun HttpClientConfig<*>.configurePhoenixClient(json: Json) {
      install(ContentNegotiation) { json(json) }
      install(WebSockets)
      install(HttpTimeout) {
        requestTimeoutMillis = 20_000L
        connectTimeoutMillis = 15_000L
        socketTimeoutMillis = 30_000L
      }
    }
  }
}
