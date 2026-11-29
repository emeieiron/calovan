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
import xyz.mcxross.flare.venue.decibel.DecibelRuntimeConfig
import xyz.mcxross.flare.venue.decibel.DecibelVenue

private var sessionConfig: DecibelRuntimeConfig? = null
private var sessionRoomsUrl: String? = null
private var activeRuntime: IosFlareRuntime? = null

/** Creates or reuses the Decibel pure-KMP iOS runtime for SwiftUI. */
fun createIosFlareRuntime(infoPlist: Map<String, String>): IosFlareRuntime {
  val workerUrl = infoPlist["FlareWorkerURL"] ?: "https://api.mcxross.xyz"
  val builderAddress =
    infoPlist["FlareBuilderAddress"] ?: DecibelRuntimeConfig().defaultBuilderAddress
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL
  val config =
    DecibelRuntimeConfig(workerBaseUrl = workerUrl, defaultBuilderAddress = builderAddress)
  val current = activeRuntime
  if (current != null && sessionConfig == config && sessionRoomsUrl == roomsUrl) {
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
  return IosFlareRuntime(host = host, venue = DecibelVenue(config)).also {
    sessionConfig = config
    sessionRoomsUrl = roomsUrl
    activeRuntime = it
  }
}
