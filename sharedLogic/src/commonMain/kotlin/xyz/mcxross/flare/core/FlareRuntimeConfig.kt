package xyz.mcxross.flare.core

import xyz.mcxross.flare.venue.Network

/** Settings every Flare build shares, whichever exchange it trades on. */
data class FlareRuntimeConfig(
  val network: Network = Network.MAINNET,
  val appOrigin: String = "flare://mobile",
  val roomBaseUrl: String = DEFAULT_ROOM_BASE_URL,
  val defaultMaxActiveAlerts: Int = DEFAULT_MAX_ACTIVE_ALERTS,
  val defaultDuplicateAlertToleranceBps: Int = DEFAULT_DUPLICATE_ALERT_TOLERANCE_BPS,
) {
  init {
    require(appOrigin == "flare://mobile") {
      "The application origin must match the configured authentication domain"
    }
  }

  companion object {
    const val DEFAULT_ROOM_BASE_URL = "https://live.mcxross.xyz"
    const val DEFAULT_MAX_ACTIVE_ALERTS = 4
    const val DEFAULT_DUPLICATE_ALERT_TOLERANCE_BPS = 10
  }
}
