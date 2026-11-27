package xyz.mcxross.flare

import androidx.compose.ui.window.ComposeUIViewController
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.security.IosWalletVault
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.iosDatabaseBuilder
import xyz.mcxross.flare.store.iosPreferencesDataStore
import xyz.mcxross.flare.venue.hyperliquid.HyperliquidVenue

private var hostedBuilderAddress: String? = null
private var hostedVenue: HyperliquidVenue? = null
private var hostedApp: FlareAppHost? = null

/**
 * The Hyperliquid build's root view controller. [infoPlist] holds the app's `Flare*` Info.plist
 * keys, which each scheme's xcconfig fills in.
 */
fun MainViewController(infoPlist: Map<String, String>) = run {
  val builderAddress = infoPlist["FlareHyperliquidBuilderAddress"].orEmpty()
  val host =
    if (hostedApp != null && hostedBuilderAddress == builderAddress) {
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
        )
        .also {
          hostedBuilderAddress = builderAddress
          hostedVenue = HyperliquidVenue(builderAddress)
          hostedApp = it
        }
    }
  val venue = checkNotNull(hostedVenue)
  ComposeUIViewController { App(host = host, venue = venue) }
}
