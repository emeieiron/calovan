package xyz.mcxross.flare

import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.IosFlareRuntime
import xyz.mcxross.flare.security.IosWalletVault
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.iosDatabaseBuilder
import xyz.mcxross.flare.store.iosPreferencesDataStore
import xyz.mcxross.flare.venue.jupiter.JupiterVenue

private var sessionWorkerUrl: String? = null
private var sessionRpcUrl: String? = null
private var sessionReferral: String? = null
private var sessionRoomsUrl: String? = null
private var activeRuntime: IosFlareRuntime? = null

/** Creates or reuses the Jupiter pure-KMP iOS runtime for SwiftUI. */
fun createIosFlareRuntime(infoPlist: Map<String, String>): IosFlareRuntime {
  val workerUrl = infoPlist["FlareJupiterWorkerURL"].orEmpty()
  val rpcUrl = infoPlist["FlareJupiterRpcURL"].orEmpty()
  val referral = infoPlist["FlareJupiterReferralAccount"].orEmpty()
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL
  val current = activeRuntime
  if (
    current != null &&
      sessionWorkerUrl == workerUrl &&
      sessionRpcUrl == rpcUrl &&
      sessionReferral == referral &&
      sessionRoomsUrl == roomsUrl
  ) {
    return current
  }
  current?.close()
  val storage =
    VenueStorage(
      iosDatabaseBuilder(),
      iosPreferencesDataStore(),
      VenueStorageNamespace.LegacySingleVenue,
    )
  val host =
    FlareAppHost(
      walletVault = IosWalletVault(),
      storageProvider = VenueStorageProvider { _, _ -> storage },
      namespaceForVenue = { VenueStorageNamespace.LegacySingleVenue },
      roomBaseUrl = roomsUrl,
    )
  return IosFlareRuntime(host = host, venue = JupiterVenue(workerUrl, rpcUrl, referral)).also {
    sessionWorkerUrl = workerUrl
    sessionRpcUrl = rpcUrl
    sessionReferral = referral
    sessionRoomsUrl = roomsUrl
    activeRuntime = it
  }
}
