package xyz.mcxross.flare

import androidx.compose.ui.window.ComposeUIViewController
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.feature.trade.IosRoomInviteBridge
import xyz.mcxross.flare.security.IosWalletVault
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.iosDatabaseBuilder
import xyz.mcxross.flare.store.iosPreferencesDataStore
import xyz.mcxross.flare.venue.jupiter.JupiterVenue

private var hostedWorkerUrl: String? = null
private var hostedRpcUrl: String? = null
private var hostedReferral: String? = null
private var hostedRoomsUrl: String? = null
private var hostedVenue: JupiterVenue? = null
private var hostedApp: FlareAppHost? = null

/**
 * The Jupiter build's root view controller. [infoPlist] holds `FlareJupiter*` keys filled by
 * `Jupiter.xcconfig`.
 */
fun MainViewController(infoPlist: Map<String, String>) = run {
  val workerUrl = infoPlist["FlareJupiterWorkerURL"].orEmpty()
  val rpcUrl = infoPlist["FlareJupiterRpcURL"].orEmpty()
  val referral = infoPlist["FlareJupiterReferralAccount"].orEmpty()
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL
  val host =
    if (
      hostedApp != null &&
        hostedWorkerUrl == workerUrl &&
        hostedRpcUrl == rpcUrl &&
        hostedReferral == referral &&
        hostedRoomsUrl == roomsUrl
    ) {
      checkNotNull(hostedApp)
    } else {
      hostedApp?.close()
      val storage =
        VenueStorage(
          iosDatabaseBuilder(),
          iosPreferencesDataStore(),
          VenueStorageNamespace.LegacySingleVenue,
        )
      FlareAppHost(
          walletVault = IosWalletVault(),
          storageProvider = VenueStorageProvider { _, _ -> storage },
          namespaceForVenue = { VenueStorageNamespace.LegacySingleVenue },
          roomBaseUrl = roomsUrl,
        )
        .also {
          hostedWorkerUrl = workerUrl
          hostedRpcUrl = rpcUrl
          hostedReferral = referral
          hostedRoomsUrl = roomsUrl
          hostedVenue = JupiterVenue(workerUrl, rpcUrl, referral)
          hostedApp = it
        }
    }
  val venue = checkNotNull(hostedVenue)
  ComposeUIViewController {
    App(
      host = host,
      venue = venue,
      pendingRoomInvite = IosRoomInviteBridge.pendingInvite,
      onConsumeRoomInvite = IosRoomInviteBridge::consumePendingInvite,
    )
  }
}
