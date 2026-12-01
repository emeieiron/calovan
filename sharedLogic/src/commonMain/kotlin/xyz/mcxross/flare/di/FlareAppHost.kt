package xyz.mcxross.flare.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.core.runSuspendCatching
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.RoomMetaDto
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.security.ForegroundWalletVault
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.AppStatePreferences
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.opensApp
import xyz.mcxross.flare.store.setupPending
import xyz.mcxross.flare.venue.Network
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.model.totalValue

data class MultiVenueProfileStatus(
  val anyVenueHasProfiles: Boolean = false,
  val anyVenueOpensApp: Boolean = false,
)

/**
 * Process-scoped owner for Flare's network clients, foreground vault, and per-venue Koin
 * containers. Survives Android configuration changes and iOS UI rebuilds while keeping
 * foreground/background lock transitions explicit and venue switches lightweight.
 */
class FlareAppHost(
  walletVault: WalletVault,
  private val storageProvider: VenueStorageProvider,
  private val namespaceForVenue: (Venue) -> VenueStorageNamespace = {
    VenueStorageNamespace.Namespaced(it.descriptor.id)
  },
  private val roomBaseUrl: String = FlareRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  val venues: List<Venue> = emptyList(),
  val appStatePreferences: AppStatePreferences? = null,
  private val preferencesProvider: ((Venue, VenueStorageNamespace) -> DataStore<Preferences>)? = null,
) {
  val walletVault: ForegroundWalletVault = ForegroundWalletVault(walletVault)
  val root: FlareAppRoot = FlareAppRoot(this.walletVault, appStatePreferences)
  private val appPreferencesCache = mutableMapOf<VenueStorageNamespace, AppPreferences>()

  val reusablePhraseProvider: ReusablePhraseProvider =
    object : ReusablePhraseProvider {
      override suspend fun sourcesFor(targetVenueId: String): List<ReusablePhraseSource> =
        availableReusablePhraseSources(targetVenueId)

      override suspend fun readPhrase(source: ReusablePhraseSource, prompt: VaultPrompt): String =
        readReusablePhrase(source, prompt)
    }

  val registry: VenueContainerRegistry =
    VenueContainerRegistry(
      root = root,
      storageProvider = storageProvider,
      namespaceForVenue = namespaceForVenue,
      roomBaseUrl = roomBaseUrl,
      reusablePhraseProvider = reusablePhraseProvider,
    )

  private var activeContainer: VenueContainer? = null
  private val adoptedNetworks = mutableMapOf<VenueStorageNamespace, Network>()
  private val containerVersion = MutableStateFlow(0)
  var latestMultiVenueStatus: MultiVenueProfileStatus? = null
    private set

  fun venueById(venueId: String): Venue? =
    venues.firstOrNull { it.descriptor.id.equals(venueId.trim(), ignoreCase = true) }

  fun containerFor(venue: Venue): VenueContainer {
    val namespace = namespaceForVenue(venue)
    val wasCached = registry.cachedContainerOrNull(namespace) != null
    val container = registry.containerFor(venue)
    val previous = activeContainer
    if (previous != null && previous !== container) {
      // Switching venues pauses active rooms/auto-trading and clears the previous venue's cached
      // trading key, while keeping the foreground vault unlocked for this visit.
      deactivateContainer(previous, pauseReason = "Switched venue", lockVault = false)
    }
    activeContainer = container
    if (!wasCached) containerVersion.value += 1
    return container
  }

  fun isNetworkAdopted(container: VenueContainer, network: Network): Boolean =
    adoptedNetworks[container.namespace] == network

  fun markNetworkAdopted(container: VenueContainer, network: Network) {
    adoptedNetworks[container.namespace] = network
  }

  fun toggleActiveRoomMic() {
    activeContainer?.koinApplication?.koin?.getOrNull<ActiveRoomController>()?.toggleMic()
  }

  fun onBackground() {
    val active = activeContainer
    if (active != null) {
      deactivateContainer(active, pauseReason = "Paused in background", lockVault = true)
    } else {
      walletVault.lock()
    }
  }

  /**
   * Unlocks the foreground vault for the active venue: if the active venue has a delegated trading
   * key, loads that slot; otherwise authenticates the session so other configured venues remain
   * accessible inside the same foreground visit.
   */
  suspend fun unlockForActiveVenue(venue: Venue, prompt: VaultPrompt) {
    val namespace = namespaceForVenue(venue)
    val prefs = venuePreferences(venue).values.first()
    val activeProfile =
      prefs.profiles.firstOrNull { it.id == prefs.activeProfileId } ?: prefs.profiles.firstOrNull()
    val venueVault = VenueWalletVault(walletVault, namespace)
    val slots =
      listOfNotNull(
        activeProfile
          ?.takeIf { it.apiWalletAddress != null }
          ?.let { WalletSecretSlot.API_PRIVATE_KEY to it.id },
      )
    venueVault.unlock(slots, prompt)
  }

  /** Re-syncs active remote price alerts for every initialized venue when the FCM token changes. */
  suspend fun syncAllVenueAlerts(fcmToken: String) {
    for (container in registry.cachedContainers()) {
      val monitor = container.koinApplication.koin.getOrNull<PriceAlertMonitor>() ?: continue
      runSuspendCatching { monitor.syncRemoteAlerts(fcmToken) }
    }
  }

  /** Peeks room metadata using the process-wide HTTP client so deep links can pick the right venue. */
  suspend fun peekRoom(roomId: String): RoomMetaDto? {
    val client =
      TradeRoomClient(
        http = root.httpClient,
        wsHttp = root.wsHttpClient,
        runtime = FlareRuntimeConfig(network = Network.MAINNET, roomBaseUrl = roomBaseUrl),
      )
    return runSuspendCatching { client.peekRoom(roomId) }.getOrNull()
  }

  /** Observes whether ANY venue on this device has profiles or an app-opening wallet. */
  fun observeMultiVenueProfileStatus(targetVenues: List<Venue> = venues): Flow<MultiVenueProfileStatus> {
    if (targetVenues.isEmpty()) return flowOf(MultiVenueProfileStatus())
    val flows = targetVenues.map { venuePreferences(it).values }
    return combine(flows) { allPrefs ->
      val anyHasProfiles = allPrefs.any { it.profiles.isNotEmpty() }
      val anyOpensApp = allPrefs.any { prefs -> prefs.profiles.any { it.opensApp } }
      MultiVenueProfileStatus(
        anyVenueHasProfiles = anyHasProfiles,
        anyVenueOpensApp = anyOpensApp,
      ).also { latestMultiVenueStatus = it }
    }
  }

  /**
   * Observes lightweight per-venue summaries across [targetVenues] without eagerly instantiating
   * unvisited venue Koin containers or databases. Automatically attaches to each venue's live
   * [AccountRepository] equity once that venue is visited.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  fun observeVenueSummaries(targetVenues: List<Venue> = venues): Flow<List<VenueSummary>> {
    if (targetVenues.isEmpty()) return flowOf(emptyList())
    return containerVersion.flatMapLatest {
      val venueFlows =
        targetVenues.map { venue ->
          val namespace = namespaceForVenue(venue)
          val prefsFlow = venuePreferences(venue).values
          val cachedAccounts =
            registry.cachedContainerOrNull(namespace)?.koinApplication?.koin?.getOrNull<AccountRepository>()
          if (cachedAccounts != null) {
            combine(prefsFlow, cachedAccounts.snapshot) { prefs, snap ->
              buildVenueSummary(venue, prefs, snap.overview?.totalValue())
            }
          } else {
            prefsFlow.map { prefs -> buildVenueSummary(venue, prefs, null) }
          }
        }
      combine(venueFlows) { it.toList() }
    }
  }

  private fun buildVenueSummary(
    venue: Venue,
    prefs: xyz.mcxross.flare.store.FlarePreferences,
    accountValueUsd: Double?,
  ): VenueSummary {
    val active =
      prefs.profiles.firstOrNull { it.id == prefs.activeProfileId } ?: prefs.profiles.firstOrNull()
    val status =
      when {
        active == null -> VenueSetupStatus.NOT_CONFIGURED
        active.onboardingComplete -> VenueSetupStatus.READY
        active.setupPending -> VenueSetupStatus.AWAITING_FUNDS
        else -> VenueSetupStatus.NEEDS_SETUP
      }
    return VenueSummary(
      descriptor = venue.descriptor,
      setupStatus = status,
      hasWallet = active != null,
      hasOwnerWallet = active?.ownerAddress != null,
      accountValueUsd = accountValueUsd,
      ownerAddress = active?.ownerAddress,
      selectedSubaccount = active?.selectedSubaccount,
    )
  }

  private suspend fun availableReusablePhraseSources(
    targetVenueId: String,
  ): List<ReusablePhraseSource> {
    val result = mutableListOf<ReusablePhraseSource>()
    for (venue in venues) {
      if (venue.descriptor.id.equals(targetVenueId, ignoreCase = true)) continue
      val prefs = runSuspendCatching { venuePreferences(venue).values.first() }.getOrNull() ?: continue
      val candidates =
        prefs.profiles.filter { profile ->
          profile.ownerAddress != null && profile.ownerIsRecoveryPhrase != false
        }
      val preferred =
        candidates.firstOrNull { it.id == prefs.activeProfileId } ?: candidates.firstOrNull()
      if (preferred != null && preferred.ownerAddress != null) {
        result +=
          ReusablePhraseSource(
            venueId = venue.descriptor.id,
            venueDisplayName = venue.descriptor.displayName,
            profileId = preferred.id,
            ownerAddress = preferred.ownerAddress,
          )
      }
    }
    return result
  }

  private suspend fun readReusablePhrase(
    source: ReusablePhraseSource,
    prompt: VaultPrompt,
  ): String {
    val venue =
      venueById(source.venueId) ?: error("Source venue ${source.venueDisplayName} is unavailable")
    val namespace = namespaceForVenue(venue)
    val venueVault = VenueWalletVault(walletVault, namespace)
    val bytes =
      venueVault.read(
        base = WalletSecretSlot.OWNER_MNEMONIC,
        profileId = source.profileId,
        prompt = prompt.copy(requireFreshAuthorization = true),
      )
    return try {
      val text = bytes.decodeToString().trim()
      require(isLikelyRecoveryPhrase(text)) {
        "Your ${source.venueDisplayName} wallet uses a single-chain private key rather than a recovery phrase. Create or import a wallet for this venue instead."
      }
      text
    } finally {
      bytes.fill(0)
    }
  }

  private fun venuePreferences(venue: Venue): AppPreferences {
    val namespace = namespaceForVenue(venue)
    return appPreferencesCache.getOrPut(namespace) {
      val dataStore =
        preferencesProvider?.invoke(venue, namespace)
          ?: storageProvider.storageFor(venue, namespace).preferences
      AppPreferences(dataStore)
    }
  }

  fun close() {
    activeContainer = null
    adoptedNetworks.clear()
    appPreferencesCache.clear()
    registry.close()
  }

  private fun deactivateContainer(
    container: VenueContainer,
    pauseReason: String,
    lockVault: Boolean,
  ) {
    val koin = container.koinApplication.koin
    koin.getOrNull<ActiveRoomController>()?.onBackgroundChanged(true)
    koin.getOrNull<AutoTradingRuntime>()?.pause(pauseReason)
    koin.getOrNull<AccountRepository>()?.setForeground(false)
    if (lockVault) {
      walletVault.lock()
    } else {
      walletVault.evictApiKeys(keep = null)
    }
  }
}
