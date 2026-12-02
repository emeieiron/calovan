package xyz.mcxross.flare.data

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import xyz.mcxross.flare.core.FlareRuntimeConfig

sealed interface UnifiedStreamEvent {
  data class Snapshot(val snapshot: UnifiedMarketsSnapshotDto) : UnifiedStreamEvent

  data class Ticks(val generatedAtMs: Long, val ticks: List<MarketTickDeltaDto>) : UnifiedStreamEvent

  data class Health(val generatedAtMs: Long, val venueHealth: Map<String, VenueFeedHealth>) :
    UnifiedStreamEvent
}

data class UnifiedMarketsFetchResult(
  val snapshot: UnifiedMarketsSnapshotDto?,
  val etag: String?,
  val notModified: Boolean = false,
)

/**
 * Network client for `flare-edge-worker` (`https://markets.mcxross.xyz`), fetching canonical
 * market snapshots via HTTP with ETag support and streaming live tick deltas over `/v1/stream`.
 */
class UnifiedMarketsClient(
  private val httpClient: HttpClient,
  private val wsHttpClient: HttpClient,
  baseUrl: String = FlareRuntimeConfig.DEFAULT_EDGE_WORKER_URL,
) {
  private val normalizedBaseUrl: String =
    baseUrl.trim().trimEnd('/').also(FlareRuntimeConfig::validateEdgeWorkerUrl)

  private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
  }

  private val streamUrl: String
    get() =
      when {
        normalizedBaseUrl.startsWith("https://") ->
          "wss://${normalizedBaseUrl.removePrefix("https://")}/v1/stream"
        normalizedBaseUrl.startsWith("http://") ->
          "ws://${normalizedBaseUrl.removePrefix("http://")}/v1/stream"
        else -> "$normalizedBaseUrl/v1/stream"
      }

  suspend fun fetchMarkets(etag: String? = null): UnifiedMarketsFetchResult {
    val response =
      httpClient.get("$normalizedBaseUrl/v1/markets") {
        if (!etag.isNullOrBlank()) {
          header(HttpHeaders.IfNoneMatch, etag)
        }
      }
    if (response.status == HttpStatusCode.NotModified) {
      return UnifiedMarketsFetchResult(snapshot = null, etag = etag, notModified = true)
    }
    if (response.status.value !in 200..299) {
      throw IllegalStateException("Unified markets edge returned HTTP ${response.status.value}")
    }
    val nextEtag = response.headers[HttpHeaders.ETag]
    val body = response.bodyAsText()
    val decoded = json.decodeFromString(UnifiedMarketsSnapshotDto.serializer(), body)
    return UnifiedMarketsFetchResult(snapshot = decoded, etag = nextEtag, notModified = false)
  }

  fun stream(): Flow<UnifiedStreamEvent> = flow {
    val session = wsHttpClient.webSocketSession(streamUrl)
    try {
      for (frame in session.incoming) {
        if (frame !is Frame.Text) continue
        val text = frame.readText()
        val parsed = decodeStreamFrame(text) ?: continue
        emit(parsed)
      }
    } finally {
      try {
        session.close()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Throwable) {
        // Ignore close errors on already-terminated socket.
      }
    }
  }

  internal fun decodeStreamFrame(raw: String): UnifiedStreamEvent? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    val type = obj["type"]?.jsonPrimitive?.content ?: return null
    return when (type) {
      "snapshot" ->
        runCatching {
          val dto = json.decodeFromJsonElement(UnifiedMarketsSnapshotDto.serializer(), obj)
          UnifiedStreamEvent.Snapshot(dto)
        }.getOrNull()
      "ticks" ->
        runCatching {
          val generatedAtMs = obj["generatedAtMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
          val ticksEl = obj["ticks"] ?: return null
          val ticks =
            json.decodeFromJsonElement(
              ListSerializer(MarketTickDeltaDto.serializer()),
              ticksEl,
            )
          UnifiedStreamEvent.Ticks(generatedAtMs = generatedAtMs, ticks = ticks)
        }.getOrNull()
      "venue_health" ->
        runCatching {
          val generatedAtMs = obj["generatedAtMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
          val healthEl = obj["venueHealth"] ?: return null
          val health =
            json.decodeFromJsonElement(
              MapSerializer(String.serializer(), VenueFeedHealth.serializer()),
              healthEl,
            )
          UnifiedStreamEvent.Health(generatedAtMs = generatedAtMs, venueHealth = health)
        }.getOrNull()
      else -> null
    }
  }
}
