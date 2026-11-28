package xyz.mcxross.flare.core

import xyz.mcxross.flare.venue.Network

/** Settings every Flare build shares, whichever exchange it trades on. */
data class FlareRuntimeConfig(
  val network: Network = Network.MAINNET,
  val appOrigin: String = "flare://mobile",
  val roomBaseUrl: String = DEFAULT_ROOM_BASE_URL,
) {
  init {
    require(appOrigin == "flare://mobile") {
      "The application origin must match the configured authentication domain"
    }
  }

  companion object {
    const val DEFAULT_ROOM_BASE_URL = "https://live.mcxross.xyz"
  }
}
