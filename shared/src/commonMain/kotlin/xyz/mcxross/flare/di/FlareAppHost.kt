package xyz.mcxross.flare.di

import coil3.ImageLoader
import coil3.PlatformContext
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.design.createVerifiedImageLoader
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.Venue

/**
 * Process-scoped owner for Flare's network clients, foreground vault, and per-venue Koin
 * containers. Survives Android configuration changes and iOS UI rebuilds while keeping
 * foreground/background lock transitions explicit.
 */
class FlareAppHost(
  walletVault: WalletVault,
  storageProvider: VenueStorageProvider,
  namespaceForVenue: (Venue) -> VenueStorageNamespace = {
    VenueStorageNamespace.Namespaced(it.descriptor.id)
  },
  roomBaseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
) {
  val walletVault: ForegroundWalletVault = ForegroundWalletVault(walletVault)
  val root: FlareAppRoot = FlareAppRoot(this.walletVault)
  val registry: VenueContainerRegistry =
    VenueContainerRegistry(root, storageProvider, namespaceForVenue, roomBaseUrl)

  private var activeContainer: VenueContainer? = null
  private val adoptedNetworks = mutableMapOf<VenueStorageNamespace, Network>()

  fun containerFor(venue: Venue): VenueContainer {
    val container = registry.containerFor(venue)
    val previous = activeContainer
    if (previous != null && previous !== container) {
      teardownSession(previous, pauseReason = "Switched venue")
    }
    activeContainer = container
    return container
  }

  fun isNetworkAdopted(container: VenueContainer, network: Network): Boolean =
    adoptedNetworks[container.namespace] == network

  fun newImageLoader(context: PlatformContext): ImageLoader =
    createVerifiedImageLoader(context, root.httpClient)

  fun markNetworkAdopted(container: VenueContainer, network: Network) {
    adoptedNetworks[container.namespace] = network
  }

  fun toggleActiveRoomMic() {
    activeContainer?.koinApplication?.koin?.getOrNull<ActiveRoomController>()?.toggleMic()
  }

  fun onBackground() {
    val active = activeContainer
    if (active != null) {
      teardownSession(active, pauseReason = "Paused in background")
    } else {
      walletVault.lock()
    }
  }

  fun close() {
    activeContainer = null
    adoptedNetworks.clear()
    registry.close()
  }

  private fun teardownSession(container: VenueContainer, pauseReason: String) {
    val koin = container.koinApplication.koin
    koin.getOrNull<ActiveRoomController>()?.onBackgroundChanged(true)
    koin.getOrNull<AutoTradingRuntime>()?.pause(pauseReason)
    koin.getOrNull<AccountRepository>()?.setForeground(false)
    walletVault.lock()
  }
}
