package xyz.mcxross.flare.core

import xyz.mcxross.flare.venue.Network

/** Settings every Flare build shares, whichever exchange it trades on. */
data class FlareRuntimeConfig(
  val network: Network = Network.MAINNET,
  val appOrigin: String = "flare://mobile",
  val roomBaseUrl: String = DEFAULT_ROOM_BASE_URL,
  val edgeWorkerUrl: String = DEFAULT_EDGE_WORKER_URL,
  val defaultMaxActiveAlerts: Int = DEFAULT_MAX_ACTIVE_ALERTS,
  val defaultDuplicateAlertToleranceBps: Int = DEFAULT_DUPLICATE_ALERT_TOLERANCE_BPS,
) {
  init {
    require(appOrigin == "flare://mobile") {
      "The application origin must match the configured authentication domain"
    }
    validateEdgeWorkerUrl(edgeWorkerUrl)
  }

  val normalizedEdgeWorkerUrl: String
    get() = edgeWorkerUrl.trim().trimEnd('/')

  companion object {
    const val DEFAULT_ROOM_BASE_URL = "https://live.mcxross.xyz"
    const val DEFAULT_EDGE_WORKER_URL = "https://markets.mcxross.xyz"
    const val DEFAULT_MAX_ACTIVE_ALERTS = 4
    const val DEFAULT_DUPLICATE_ALERT_TOLERANCE_BPS = 10

    internal fun validateEdgeWorkerUrl(url: String) {
      val normalized = url.trim().lowercase()
      require(normalized.isNotEmpty()) { "edgeWorkerUrl cannot be empty" }
      val isHttps = normalized.startsWith("https://")
      val isLocalCleartext =
        normalized.startsWith("http://127.0.0.1") ||
          normalized.startsWith("http://localhost") ||
          normalized.startsWith("http://10.0.2.2")
      require(isHttps || isLocalCleartext) {
        "edgeWorkerUrl must use HTTPS (cleartext HTTP is restricted to localhost / 127.0.0.1 / 10.0.2.2)"
      }
    }
  }
}
