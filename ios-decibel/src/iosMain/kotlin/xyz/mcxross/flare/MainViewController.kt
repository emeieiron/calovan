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
import xyz.mcxross.flare.venue.decibel.DecibelRuntimeConfig
import xyz.mcxross.flare.venue.decibel.DecibelVenue

private var hostedConfig: DecibelRuntimeConfig? = null
private var hostedRoomsUrl: String? = null
private var hostedVenue: DecibelVenue? = null
private var hostedApp: FlareAppHost? = null

/**
 * The Decibel build's root view controller. [infoPlist] holds the app's `Flare*` Info.plist keys,
 * which each scheme's xcconfig fills in.
 */
fun MainViewController(infoPlist: Map<String, String>) = run {
  val workerUrl = infoPlist["FlareWorkerURL"] ?: MAINNET_WORKER_URL
  val builderAddress =
    infoPlist["FlareBuilderAddress"] ?: DecibelRuntimeConfig().defaultBuilderAddress
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL
  val config =
    DecibelRuntimeConfig(workerBaseUrl = workerUrl, defaultBuilderAddress = builderAddress)
  val host =
    if (hostedApp != null && hostedConfig == config && hostedRoomsUrl == roomsUrl) {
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
          hostedConfig = config
          hostedRoomsUrl = roomsUrl
          hostedVenue = DecibelVenue(config)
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

/** Decibel is mainnet-only, so a build with no configured Worker still reaches the real one. */
private const val MAINNET_WORKER_URL = "https://api.mcxross.xyz"
