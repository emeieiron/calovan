package xyz.mcxross.flare.jupiter

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.jupiter.api.JupiterApi
import xyz.mcxross.flare.jupiter.api.JupiterChartsService
import xyz.mcxross.flare.jupiter.api.JupiterGumService
import xyz.mcxross.flare.jupiter.api.JupiterPerpsService
import xyz.mcxross.flare.jupiter.api.JupiterPredictionService
import xyz.mcxross.flare.jupiter.api.JupiterSpotService
import xyz.mcxross.flare.jupiter.solana.SolanaRpcClient

/**
 * Headless entry point for Jupiter Perpetuals, Spot/Trigger, Prediction Markets, Charts, and Solana
 * JSON-RPC execution.
 */
class JupiterClient(
  val config: JupiterConfig,
  httpClient: HttpClient? = null,
  val json: Json = DefaultJson,
) : AutoCloseable {
  private val ownsHttpClient: Boolean = httpClient == null
  val httpClient: HttpClient = httpClient ?: defaultHttpClient(json)

  private val api = JupiterApi(this.httpClient, config, json)

  val perps: JupiterPerpsService = JupiterPerpsService(api)
  val gum: JupiterGumService = JupiterGumService(api)
  val spot: JupiterSpotService = JupiterSpotService(api)
  val prediction: JupiterPredictionService = JupiterPredictionService(api)
  val charts: JupiterChartsService = JupiterChartsService(api)
  val rpc: SolanaRpcClient = SolanaRpcClient(this.httpClient, config.normalizedRpcUrls, json)

  override fun close() {
    if (ownsHttpClient) {
      httpClient.close()
    }
  }

  companion object {
    val DefaultJson: Json = Json {
      ignoreUnknownKeys = true
      isLenient = true
      encodeDefaults = false
    }

    fun defaultHttpClient(json: Json = DefaultJson): HttpClient = HttpClient {
      install(ContentNegotiation) { json(json) }
      install(HttpTimeout) {
        requestTimeoutMillis = 20_000L
        connectTimeoutMillis = 10_000L
        socketTimeoutMillis = 20_000L
      }
    }
  }
}
