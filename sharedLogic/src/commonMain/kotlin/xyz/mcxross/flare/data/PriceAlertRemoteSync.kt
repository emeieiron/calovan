package xyz.mcxross.flare.data

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.PriceAlertEntity
import xyz.mcxross.flare.venue.VenueDescriptor

@Serializable
data class AlertPolicyLimits(
  val maxActiveAlerts: Int = FlareRuntimeConfig.DEFAULT_MAX_ACTIVE_ALERTS,
  val maxCreatesPerHour: Int = 20,
  val maxPushesPerHour: Int = 12,
  val duplicateToleranceBps: Int = FlareRuntimeConfig.DEFAULT_DUPLICATE_ALERT_TOLERANCE_BPS,
)

sealed interface RemoteAlertSyncResult {
  data class Accepted(val limits: AlertPolicyLimits? = null) : RemoteAlertSyncResult

  data class LimitReached(val maxActiveAlerts: Int, val message: String) : RemoteAlertSyncResult

  data class Duplicate(val message: String) : RemoteAlertSyncResult

  data class RateLimited(val message: String) : RemoteAlertSyncResult

  data object SkippedOrOffline : RemoteAlertSyncResult
}

interface PriceAlertRemoteSync {
  suspend fun syncAlert(alert: PriceAlertEntity): RemoteAlertSyncResult

  suspend fun deleteAlert(alertId: String)

  suspend fun syncAll(alerts: List<PriceAlertEntity>, fcmToken: String): AlertPolicyLimits? = null

  suspend fun fetchLimits(): AlertPolicyLimits? = null
}

@Serializable
private data class RemotePriceAlertItem(
  val alertId: String,
  val marketId: String,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
)

@Serializable
private data class RegisterPriceAlertRequest(
  val deviceId: String,
  val fcmToken: String,
  val platform: String,
  val venue: String,
  val alertId: String,
  val marketId: String,
  val symbol: String,
  val targetPrice: Double,
  val direction: String,
)

@Serializable
private data class SyncPriceAlertsRequest(
  val deviceId: String,
  val fcmToken: String,
  val platform: String,
  val venue: String,
  val alerts: List<RemotePriceAlertItem>,
)

@Serializable
private data class AlertConfigResponse(
  val maxActiveAlerts: Int? = null,
  val maxCreatesPerHour: Int? = null,
  val maxPushesPerHour: Int? = null,
  val duplicateToleranceBps: Int? = null,
  val limits: AlertPolicyLimits? = null,
  val code: String? = null,
  val message: String? = null,
)

class WorkerPriceAlertRemoteSync(
  private val http: HttpClient,
  private val runtime: FlareRuntimeConfig,
  private val venue: VenueDescriptor,
  private val preferences: AppPreferences,
  private val tokenProvider: PushTokenProvider,
) : PriceAlertRemoteSync {
  private val alertsBaseUrl = "${runtime.roomBaseUrl.trimEnd('/')}/alerts/v1"
  private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
  }

  override suspend fun fetchLimits(): AlertPolicyLimits? {
    val response = http.get("$alertsBaseUrl/config")
    if (!response.status.isSuccess()) return null
    val parsed = parseConfigPayload(response.bodyAsText()) ?: return null
    val resolved =
      parsed.limits
        ?: parsed.maxActiveAlerts?.let { maxActive ->
          AlertPolicyLimits(
            maxActiveAlerts = maxActive.coerceIn(1, 100),
            maxCreatesPerHour = (parsed.maxCreatesPerHour ?: 20).coerceIn(1, 500),
            maxPushesPerHour = (parsed.maxPushesPerHour ?: 12).coerceIn(1, 500),
            duplicateToleranceBps =
              (parsed.duplicateToleranceBps ?: runtime.defaultDuplicateAlertToleranceBps).coerceIn(
                0,
                500,
              ),
          )
        }
    if (resolved != null) {
      preferences.setCachedMaxActiveAlerts(resolved.maxActiveAlerts)
    }
    return resolved
  }

  override suspend fun syncAlert(alert: PriceAlertEntity): RemoteAlertSyncResult {
    if (!alert.enabled) return RemoteAlertSyncResult.SkippedOrOffline
    val fcmToken =
      tokenProvider.token.value
        ?: tokenProvider.refreshToken()
        ?: return RemoteAlertSyncResult.SkippedOrOffline
    val deviceId = preferences.installationId()
    val secret = preferences.pushDeviceSecret()
    val response =
      http.post("$alertsBaseUrl/register") {
        if (http.pluginOrNull(HttpTimeout) != null) {
          timeout {
            connectTimeoutMillis = 3_000L
            requestTimeoutMillis = 4_000L
          }
        }
        contentType(ContentType.Application.Json)
        header(DEVICE_SECRET_HEADER, secret)
        setBody(
          RegisterPriceAlertRequest(
            deviceId = deviceId,
            fcmToken = fcmToken,
            platform = pushPlatformKind(),
            venue = venue.id,
            alertId = alert.id,
            marketId = alert.marketId,
            symbol = alert.symbol,
            targetPrice = alert.targetPrice,
            direction = alert.direction,
          ),
        )
      }
    val payload = parseConfigPayload(response.bodyAsText())
    val updatedLimits =
      payload?.limits?.also { preferences.setCachedMaxActiveAlerts(it.maxActiveAlerts) }
    if (response.status.isSuccess()) {
      return RemoteAlertSyncResult.Accepted(updatedLimits)
    }
    val serverMessage = payload?.message?.takeIf { it.isNotBlank() }
    return when {
      payload?.code == "ALERT_LIMIT_REACHED" ||
        (response.status == HttpStatusCode.TooManyRequests && payload?.maxActiveAlerts != null) -> {
        val maxAlerts =
          (payload?.maxActiveAlerts
              ?: updatedLimits?.maxActiveAlerts
              ?: runtime.defaultMaxActiveAlerts)
            .coerceIn(1, 100)
        preferences.setCachedMaxActiveAlerts(maxAlerts)
        RemoteAlertSyncResult.LimitReached(
          maxActiveAlerts = maxAlerts,
          message =
            serverMessage
              ?: "You can keep up to $maxAlerts active alerts at a time. Remove one to add another.",
        )
      }
      response.status == HttpStatusCode.Conflict || payload?.code == "DUPLICATE_ALERT" ->
        RemoteAlertSyncResult.Duplicate(
          message = serverMessage ?: "You already have an active alert near that price.",
        )
      response.status == HttpStatusCode.TooManyRequests ||
        response.status == HttpStatusCode.ServiceUnavailable ->
        RemoteAlertSyncResult.RateLimited(
          message = serverMessage ?: "Too many alerts created recently. Try again later.",
        )
      else -> RemoteAlertSyncResult.SkippedOrOffline
    }
  }

  override suspend fun deleteAlert(alertId: String) {
    val deviceId = preferences.installationId()
    val secret = preferences.pushDeviceSecret()
    http.delete("$alertsBaseUrl/${alertId.encodeURLPathPart()}") {
      header(DEVICE_SECRET_HEADER, secret)
      parameter("deviceId", deviceId)
    }
  }

  override suspend fun syncAll(
    alerts: List<PriceAlertEntity>,
    fcmToken: String,
  ): AlertPolicyLimits? {
    val trimmedToken = fcmToken.trim()
    if (trimmedToken.isEmpty()) return null
    val activeAlerts = alerts.filter { it.enabled }
    val deviceId = preferences.installationId()
    val secret = preferences.pushDeviceSecret()
    val response =
      http.post("$alertsBaseUrl/sync") {
        contentType(ContentType.Application.Json)
        header(DEVICE_SECRET_HEADER, secret)
        setBody(
          SyncPriceAlertsRequest(
            deviceId = deviceId,
            fcmToken = trimmedToken,
            platform = pushPlatformKind(),
            venue = venue.id,
            alerts =
              activeAlerts.map { alert ->
                RemotePriceAlertItem(
                  alertId = alert.id,
                  marketId = alert.marketId,
                  symbol = alert.symbol,
                  targetPrice = alert.targetPrice,
                  direction = alert.direction,
                )
              },
          ),
        )
      }
    if (!response.status.isSuccess()) return null
    val parsed = parseConfigPayload(response.bodyAsText())
    return parsed?.limits?.also { preferences.setCachedMaxActiveAlerts(it.maxActiveAlerts) }
  }

  private fun parseConfigPayload(raw: String): AlertConfigResponse? {
    if (raw.isBlank()) return null
    return runCatching { json.decodeFromString(AlertConfigResponse.serializer(), raw) }.getOrNull()
  }

  companion object {
    const val DEVICE_SECRET_HEADER = "X-Flare-Device-Secret"
  }
}
