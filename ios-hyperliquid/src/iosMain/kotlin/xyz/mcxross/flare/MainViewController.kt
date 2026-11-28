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
import xyz.mcxross.flare.venue.hyperliquid.HyperliquidVenue

private var hostedBuilderAddress: String? = null
private var hostedRoomsUrl: String? = null
private var hostedVenue: HyperliquidVenue? = null
private var hostedApp: FlareAppHost? = null

/**
 * The Hyperliquid build's root view controller. [infoPlist] holds the app's `Flare*` Info.plist
 * keys, which each scheme's xcconfig fills in.
 */
fun MainViewController(infoPlist: Map<String, String>) = run {
  val builderAddress = infoPlist["FlareHyperliquidBuilderAddress"].orEmpty()
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL
  val host =
    if (hostedApp != null && hostedBuilderAddress == builderAddress && hostedRoomsUrl == roomsUrl) {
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
          hostedBuilderAddress = builderAddress
          hostedRoomsUrl = roomsUrl
          hostedVenue = HyperliquidVenue(builderAddress)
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
