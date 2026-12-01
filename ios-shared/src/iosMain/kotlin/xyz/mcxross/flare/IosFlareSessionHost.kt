package xyz.mcxross.flare

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.PushTokenRegistry
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.IosFlareRuntime
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.feature.trade.RoomInvite
import xyz.mcxross.flare.security.IosWalletVault
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.store.DEFAULT_VENUE_ID
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.iosAppPreferencesDataStore
import xyz.mcxross.flare.store.iosDatabaseBuilder
import xyz.mcxross.flare.store.iosPreferencesDataStore
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.decibel.DecibelRuntimeConfig
import xyz.mcxross.flare.venue.decibel.DecibelVenue
import xyz.mcxross.flare.venue.hyperliquid.HyperliquidVenue
import xyz.mcxross.flare.venue.jupiter.JupiterVenue

private data class IosFlareConfig(
  val decibelWorkerUrl: String,
  val decibelBuilderAddress: String,
  val hyperliquidBuilderAddress: String,
  val jupiterWorkerUrl: String,
  val jupiterRpcUrl: String,
  val jupiterReferralAccount: String,
  val roomsUrl: String,
)

private var activeConfig: IosFlareConfig? = null
private var activeSessionHost: IosFlareSessionHost? = null

/**
 * Process-scoped unified iOS session controller owning the shared [FlareAppHost], all configured
 * exchanges, persistent active-venue selection, and live [VenueSummary] updates for SwiftUI.
 */
class IosFlareSessionHost internal constructor(
  val host: FlareAppHost,
  val venues: List<Venue>,
  val appStatePreferences: AppStatePreferences,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  val venueDescriptors: List<VenueDescriptor> = venues.map { it.descriptor }

  private val mutableActiveVenueId =
    MutableStateFlow(
      appStatePreferences.latestValues?.activeVenueId?.takeIf { id ->
        venues.any { it.descriptor.id == id }
      } ?: venues.first().descriptor.id,
    )
  val activeVenueId: StateFlow<String> = mutableActiveVenueId.asStateFlow()

  val venueSummaries: StateFlow<List<VenueSummary>> =
    host
      .observeVenueSummaries(venues)
      .stateIn(scope, SharingStarted.Eagerly, emptyList())

  private var currentRuntime: IosFlareRuntime = createRuntime(venueFor(mutableActiveVenueId.value))
  private var isForeground: Boolean = true

  init {
    scope.launch {
      val persisted = appStatePreferences.values.first()
      val savedId = persisted.activeVenueId
      if (venues.any { it.descriptor.id == savedId } && savedId != mutableActiveVenueId.value) {
        switchVenue(savedId)
      }
    }
    scope.launch {
      PushTokenRegistry.token.filterNotNull().collect { token ->
        host.syncAllVenueAlerts(token)
      }
    }
  }

  fun currentRuntime(): IosFlareRuntime = currentRuntime

  fun switchVenue(venueId: String): IosFlareRuntime {
    val target = venueFor(venueId)
    if (target.descriptor.id == currentRuntime.venue.descriptor.id) {
      mutableActiveVenueId.value = target.descriptor.id
      return currentRuntime
    }
    currentRuntime.detach()
    val next = createRuntime(target)
    if (!isForeground) {
      next.setForeground(false)
    }
    currentRuntime = next
    mutableActiveVenueId.value = target.descriptor.id
    scope.launch { appStatePreferences.setActiveVenueId(target.descriptor.id) }
    return next
  }

  fun allowBrowsing() {
    currentRuntime.allowBrowsing()
  }

  fun setForeground(active: Boolean) {
    isForeground = active
    currentRuntime.setForeground(active)
  }

  /**
   * Resolves the target venue id for an incoming room invite (from scheme, `?venue=`, or room
   * metadata on the rooms worker), or null if the invite has no explicit venue preference.
   */
  suspend fun resolveInviteVenueId(invite: RoomInvite): String? {
    invite.venueId?.let { explicit ->
      if (venues.any { it.descriptor.id.equals(explicit, ignoreCase = true) }) {
        return venues.first { it.descriptor.id.equals(explicit, ignoreCase = true) }.descriptor.id
      }
    }
    val metaVenue = host.peekRoom(invite.roomId)?.venue?.trim()?.lowercase()
    if (!metaVenue.isNullOrBlank()) {
      venues.firstOrNull { it.descriptor.id.equals(metaVenue, ignoreCase = true) }?.let {
        return it.descriptor.id
      }
    }
    return null
  }

  fun close() {
    currentRuntime.detach()
    scope.cancel()
    host.close()
  }

  private fun venueFor(venueId: String): Venue =
    venues.firstOrNull { it.descriptor.id.equals(venueId.trim(), ignoreCase = true) }
      ?: venues.firstOrNull { it.descriptor.id == DEFAULT_VENUE_ID }
      ?: venues.first()

  private fun createRuntime(venue: Venue): IosFlareRuntime = IosFlareRuntime(host = host, venue = venue)
}

/** Creates or reuses the unified multi-venue iOS session host for SwiftUI. */
fun createIosFlareSessionHost(infoPlist: Map<String, String>): IosFlareSessionHost {
  val decibelWorkerUrl =
    infoPlist["FlareWorkerURL"]?.takeIf { it.isNotBlank() } ?: "https://api.mcxross.xyz"
  val decibelBuilderAddress =
    infoPlist["FlareBuilderAddress"]?.takeIf { it.isNotBlank() }
      ?: DecibelRuntimeConfig().defaultBuilderAddress
  val hyperliquidBuilderAddress = infoPlist["FlareHyperliquidBuilderAddress"].orEmpty()
  val jupiterWorkerUrl =
    infoPlist["FlareJupiterWorkerURL"]?.takeIf { it.isNotBlank() } ?: "https://jupiter.mcxross.xyz"
  val jupiterRpcUrl = infoPlist["FlareJupiterRpcURL"].orEmpty()
  val jupiterReferral = infoPlist["FlareJupiterReferralAccount"].orEmpty()
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL

  val config =
    IosFlareConfig(
      decibelWorkerUrl = decibelWorkerUrl,
      decibelBuilderAddress = decibelBuilderAddress,
      hyperliquidBuilderAddress = hyperliquidBuilderAddress,
      jupiterWorkerUrl = jupiterWorkerUrl,
      jupiterRpcUrl = jupiterRpcUrl,
      jupiterReferralAccount = jupiterReferral,
      roomsUrl = roomsUrl,
    )
  val existing = activeSessionHost
  if (existing != null && activeConfig == config) {
    return existing
  }
  existing?.close()

  val venues =
    listOf<Venue>(
      DecibelVenue(
        DecibelRuntimeConfig(
          workerBaseUrl = decibelWorkerUrl,
          defaultBuilderAddress = decibelBuilderAddress,
        ),
      ),
      HyperliquidVenue(builderAddress = hyperliquidBuilderAddress),
      JupiterVenue(
        workerBaseUrl = jupiterWorkerUrl,
        rpcOverrideUrl = jupiterRpcUrl,
        referralAccount = jupiterReferral,
      ),
    )
  val appStatePreferences = AppStatePreferences(iosAppPreferencesDataStore())
  val host =
    FlareAppHost(
      walletVault = IosWalletVault(),
      storageProvider =
        VenueStorageProvider { _, namespace ->
          VenueStorage(
            databaseBuilder = iosDatabaseBuilder(namespace),
            preferences = iosPreferencesDataStore(namespace),
            namespace = namespace,
          )
        },
      namespaceForVenue = { VenueStorageNamespace.Namespaced(it.descriptor.id) },
      roomBaseUrl = roomsUrl,
      venues = venues,
      appStatePreferences = appStatePreferences,
      preferencesProvider = { _, namespace -> iosPreferencesDataStore(namespace) },
    )
  return IosFlareSessionHost(
      host = host,
      venues = venues,
      appStatePreferences = appStatePreferences,
    )
    .also {
      activeConfig = config
      activeSessionHost = it
    }
}
