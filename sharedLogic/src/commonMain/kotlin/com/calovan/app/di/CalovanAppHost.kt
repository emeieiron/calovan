package com.calovan.app.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.data.UnifiedMarketsClient
import com.calovan.app.data.UnifiedMarketsRepository
import com.calovan.app.data.WalletRepository
import com.calovan.app.feature.auto.AutoTradingRuntime
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.feature.trade.RoomMetaDto
import com.calovan.app.feature.trade.RoomVenueContext
import com.calovan.app.feature.trade.TradeRoomClient
import com.calovan.app.security.ForegroundWalletVault
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.security.WalletSecretSlot
import com.calovan.app.security.WalletVault
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.VenueStorageNamespace
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.store.setupPending
import com.calovan.app.venue.Network
import com.calovan.app.venue.Venue
import com.calovan.app.venue.model.totalValue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

data class MultiVenueProfileStatus(val anyVenueHasProfiles: Boolean = false)

/**
 * Process-scoped owner for Flare's network clients, foreground vault, unified canonical markets
 * hub, and per-venue Koin containers. Survives Android configuration changes and iOS UI rebuilds
 * while keeping foreground/background lock transitions explicit and per-venue custody isolated.
 */
class CalovanAppHost(
  walletVault: WalletVault,
  private val storageProvider: VenueStorageProvider,
  private val namespaceForVenue: (Venue) -> VenueStorageNamespace = {
    VenueStorageNamespace.Namespaced(it.descriptor.id)
  },
  private val roomBaseUrl: String = CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL,
  private val edgeWorkerUrl: String = CalovanRuntimeConfig.DEFAULT_EDGE_WORKER_URL,
  val venues: List<Venue> = emptyList(),
  val appStatePreferences: AppStatePreferences? = null,
  private val preferencesProvider: ((Venue, VenueStorageNamespace) -> DataStore<Preferences>)? =
    null,
) {
  val walletVault: ForegroundWalletVault = ForegroundWalletVault(walletVault)
  val root: CalovanAppRoot = CalovanAppRoot(this.walletVault, appStatePreferences)
  private val appPreferencesCache = mutableMapOf<VenueStorageNamespace, AppPreferences>()

  val unifiedMarketsClient: UnifiedMarketsClient =
    UnifiedMarketsClient(
      httpClient = root.httpClient,
      wsHttpClient = root.wsHttpClient,
      baseUrl = edgeWorkerUrl,
    )

  val unifiedMarketsRepository: UnifiedMarketsRepository =
    UnifiedMarketsRepository(
      client = unifiedMarketsClient,
      appStatePreferences = appStatePreferences,
      fallbackVenueSnapshots = ::collectFallbackVenueSnapshots,
    )

  val reusablePhraseProvider: ReusablePhraseProvider =
    object : ReusablePhraseProvider {
      override suspend fun sourcesFor(targetVenueId: String): List<ReusablePhraseSource> =
        availableReusablePhraseSources(targetVenueId)

      override suspend fun readPhrase(source: ReusablePhraseSource, prompt: VaultPrompt): String =
        readReusablePhrase(source, prompt)

      override suspend fun provisionSiblingVenues(
        sourceVenueId: String,
        phrase: String,
        createdInApp: Boolean,
      ): List<String> = provisionMultichainSiblingWallets(sourceVenueId, phrase, createdInApp)
    }

  val registry: VenueContainerRegistry =
    VenueContainerRegistry(
      root = root,
      storageProvider = storageProvider,
      namespaceForVenue = namespaceForVenue,
      roomBaseUrl = roomBaseUrl,
      edgeWorkerUrl = edgeWorkerUrl,
      reusablePhraseProvider = reusablePhraseProvider,
    )

  private var activeContainer: VenueContainer? = null
  private val adoptedNetworks = mutableMapOf<VenueStorageNamespace, Network>()
  private val containerVersion = MutableStateFlow(0)
  var latestMultiVenueStatus: MultiVenueProfileStatus? = null
    private set

  fun venueById(venueId: String): Venue? = venues.firstOrNull {
    it.descriptor.id.equals(venueId.trim(), ignoreCase = true)
  }

  fun cachedContainerFor(venue: Venue): VenueContainer? =
    registry.cachedContainerOrNull(namespaceForVenue(venue))

  /**
   * Returns (and caches) a venue's isolated container WITHOUT tearing down or pausing sibling
   * containers. Used by multi-venue readers (Portfolio, Orders, Account, Predictions).
   */
  fun peekContainer(venue: Venue): VenueContainer {
    val namespace = namespaceForVenue(venue)
    val wasCached = registry.cachedContainerOrNull(namespace) != null
    val container = registry.containerFor(venue)
    if (!wasCached) containerVersion.value += 1
    return container
  }

  /**
   * Focuses [venue] as the active execution container (e.g. when entering Trade on that venue).
   * Pauses any auto-trading on the previous venue while re-binding the process-scoped
   * [ActiveRoomController] to [venue] so live rooms and voice survive venue switches uninterrupted,
   * and keeping the foreground vault unlocked for this foreground visit.
   */
  fun containerFor(venue: Venue): VenueContainer {
    val container = peekContainer(venue)
    val previous = activeContainer
    if (previous != null && previous !== container) {
      deactivateContainer(previous, pauseReason = "Switched venue", pauseRoom = false)
    }
    activeContainer = container
    bindActiveRoomTo(container)
    return container
  }

  fun activeRoomControllerOrNull(): ActiveRoomController? =
    registry.sharedActiveRoomOrNull()
      ?: activeContainer?.koinApplication?.koin?.getOrNull<ActiveRoomController>()

  fun isNetworkAdopted(container: VenueContainer, network: Network): Boolean =
    adoptedNetworks[container.namespace] == network

  fun markNetworkAdopted(container: VenueContainer, network: Network) {
    adoptedNetworks[container.namespace] = network
  }

  fun toggleActiveRoomMic() {
    activeRoomControllerOrNull()?.toggleMic()
  }

  fun leaveActiveRoom() {
    activeRoomControllerOrNull()?.leaveRoom()
  }

  /**
   * Synchronously pauses the active room and auto-trading across EVERY initialized venue container
   * and locks the foreground vault when the app enters the background.
   */
  fun onBackground() {
    activeRoomControllerOrNull()?.onBackgroundChanged(true)
    val cached = registry.cachedContainers()
    if (cached.isEmpty()) {
      walletVault.lock()
      return
    }
    for (container in cached) {
      deactivateContainer(container, pauseReason = "Paused in background", pauseRoom = false)
    }
    walletVault.lock()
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

  /**
   * Persists the global slippage setting in [AppStatePreferences] and propagates it to every
   * venue's [AppPreferences] so order tickets across Decibel, Hyperliquid, and Jupiter stay in
   * sync.
   */
  suspend fun setGlobalSlippageBps(slippageBps: Int) {
    appStatePreferences?.setGlobalSlippageBps(slippageBps)
    for (venue in venues) {
      runSuspendCatching { venuePreferences(venue).setSlippageBps(slippageBps) }
    }
  }

  /** Silently refreshes the shared full-color asset icon catalog on the primary venue container. */
  suspend fun warmAssetCatalog() {
    val primary = venues.firstOrNull() ?: return
    runSuspendCatching {
      peekContainer(primary).koinApplication.koin.getOrNull<AssetCatalogRepository>()?.refresh()
    }
  }

  /**
   * Lazily initializes containers ONLY for venues that already have a configured wallet profile,
   * refreshing their account snapshots in parallel so combined Portfolio equity and positions
   * appear immediately without waking unconfigured venues.
   */
  suspend fun warmConfiguredVenues() = coroutineScope {
    val globalSlippage = appStatePreferences?.values?.first()?.globalSlippageBps
    val configured = venues.filter { venue ->
      val prefs = runSuspendCatching { venuePreferences(venue).values.first() }.getOrNull()
      prefs != null &&
        prefs.profiles.any { profile ->
          profile.ownerAddress == null || profile.ownerBackupConfirmed
        }
    }
    configured
      .map { venue ->
        async {
          if (globalSlippage != null) {
            runSuspendCatching { venuePreferences(venue).setSlippageBps(globalSlippage) }
          }
          val container = peekContainer(venue)
          val accounts = container.koinApplication.koin.getOrNull<AccountRepository>()
          runSuspendCatching { accounts?.refresh() }
        }
      }
      .awaitAll()
    Unit
  }

  /** Re-syncs active remote price alerts for every initialized venue when the FCM token changes. */
  suspend fun syncAllVenueAlerts(fcmToken: String) {
    for (container in registry.cachedContainers()) {
      val monitor = container.koinApplication.koin.getOrNull<PriceAlertMonitor>() ?: continue
      runSuspendCatching { monitor.syncRemoteAlerts(fcmToken) }
    }
  }

  /**
   * Peeks room metadata using the process-wide HTTP client so deep links can pick the right venue.
   */
  suspend fun peekRoom(roomId: String): RoomMetaDto? {
    val client =
      TradeRoomClient(
        http = root.httpClient,
        wsHttp = root.wsHttpClient,
        runtime =
          CalovanRuntimeConfig(
            network = Network.MAINNET,
            roomBaseUrl = roomBaseUrl,
            edgeWorkerUrl = edgeWorkerUrl,
          ),
      )
    return runSuspendCatching { client.peekRoom(roomId) }.getOrNull()
  }

  /** Observes whether ANY venue on this device has profiles. */
  fun observeMultiVenueProfileStatus(
    targetVenues: List<Venue> = venues,
  ): Flow<MultiVenueProfileStatus> {
    if (targetVenues.isEmpty()) return flowOf(MultiVenueProfileStatus())
    val flows = targetVenues.map { venuePreferences(it).values }
    return combine(flows) { allPrefs ->
      MultiVenueProfileStatus(anyVenueHasProfiles = allPrefs.any { it.profiles.isNotEmpty() })
        .also { latestMultiVenueStatus = it }
    }
  }

  /**
   * Observes lightweight per-venue summaries across [targetVenues] without eagerly instantiating
   * unvisited venue Koin containers or databases. Automatically attaches to each venue's live
   * [AccountRepository] equity once that venue is initialized.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  fun observeVenueSummaries(targetVenues: List<Venue> = venues): Flow<List<VenueSummary>> {
    if (targetVenues.isEmpty()) return flowOf(emptyList())
    return containerVersion.flatMapLatest {
      val venueFlows = targetVenues.map { venue ->
        val namespace = namespaceForVenue(venue)
        val prefsFlow = venuePreferences(venue).values
        val cachedAccounts =
          registry
            .cachedContainerOrNull(namespace)
            ?.koinApplication
            ?.koin
            ?.getOrNull<AccountRepository>()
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

  /**
   * Observes combined USD equity across all configured & loaded venues. Returns null until at least
   * one venue's account overview has loaded.
   */
  fun observeCombinedAccountValue(targetVenues: List<Venue> = venues): Flow<Double?> =
    observeVenueSummaries(targetVenues).map { summaries ->
      val loaded = summaries.mapNotNull { it.accountValueUsd }
      if (loaded.isEmpty()) null else loaded.sum()
    }

  /**
   * Observes live [AccountSnapshot]s for every initialized venue keyed by `venueId`.
   * Unconfigured/uninitialized venues are omitted cleanly without forcing DB creation.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  fun observeVenueAccountSnapshots(
    targetVenues: List<Venue> = venues,
  ): Flow<Map<String, AccountSnapshot>> {
    if (targetVenues.isEmpty()) return flowOf(emptyMap())
    return containerVersion.flatMapLatest {
      val activePairs = targetVenues.mapNotNull { venue ->
        val namespace = namespaceForVenue(venue)
        val repo =
          registry
            .cachedContainerOrNull(namespace)
            ?.koinApplication
            ?.koin
            ?.getOrNull<AccountRepository>() ?: return@mapNotNull null
        venue.descriptor.id to repo.snapshot
      }
      if (activePairs.isEmpty()) {
        flowOf(emptyMap())
      } else {
        combine(activePairs.map { (id, flow) -> flow.map { id to it } }) { entries ->
          entries.toMap()
        }
      }
    }
  }

  /**
   * Collects local venue quotes from initialized (or configured) venues whenever
   * `flare-edge-worker` is unreachable or reports a venue degraded (e.g. Decibel before an edge API
   * key is provisioned).
   */
  private suspend fun collectFallbackVenueSnapshots(): Map<String, List<MarketQuote>> =
    coroutineScope {
      val result = mutableMapOf<String, List<MarketQuote>>()
      val enabledVenues =
        runSuspendCatching { appStatePreferences?.values?.first()?.enabledVenueIds }
          .getOrNull()
          ?.ifEmpty { com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS }
          ?: com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
      val edgeHealth = unifiedMarketsRepository.catalog.value.venueHealth
      val deferred = venues.map { venue ->
        async {
          val id = venue.descriptor.id.lowercase()
          val health = edgeHealth[id]
          if (health != null && health.isHealthy && health.marketCount > 0) {
            return@async null
          }
          val namespace = namespaceForVenue(venue)
          val cachedContainer = registry.cachedContainerOrNull(namespace)
          val container =
            cachedContainer
              ?: run {
                val prefs = runSuspendCatching {
                  venuePreferences(venue).values.first()
                }
                  .getOrNull()
                if ((prefs != null && prefs.profiles.isNotEmpty()) || id in enabledVenues) {
                  peekContainer(venue)
                } else {
                  null
                }
              }
          val repo =
            container?.koinApplication?.koin?.getOrNull<MarketsRepository>() ?: return@async null
          var quotes = repo.catalog.value.quotes
          if (quotes.isEmpty()) {
            runSuspendCatching { repo.refresh() }
            quotes = repo.catalog.value.quotes
          }
          if (quotes.isEmpty()) null else venue.descriptor.id to quotes
        }
      }
      deferred.awaitAll().filterNotNull().forEach { (id, quotes) -> result[id] = quotes }
      result
    }

  private fun buildVenueSummary(
    venue: Venue,
    prefs: com.calovan.app.store.CalovanPreferences,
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
      ownerBackupConfirmed = active?.ownerBackupConfirmed ?: true,
      tradingAccountOpened =
        active?.tradingAccountOpened == true || active?.selectedSubaccount != null,
      activeProfileId = active?.id,
      createdInApp = active?.createdInApp == true,
      ownerIsRecoveryPhrase = active?.ownerIsRecoveryPhrase,
    )
  }

  private suspend fun availableReusablePhraseSources(
    targetVenueId: String,
  ): List<ReusablePhraseSource> {
    val result = mutableListOf<ReusablePhraseSource>()
    for (venue in venues) {
      if (venue.descriptor.id.equals(targetVenueId, ignoreCase = true)) continue
      val prefs =
        runSuspendCatching { venuePreferences(venue).values.first() }.getOrNull() ?: continue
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

  /**
   * Discards a locally generated wallet whose recovery phrase was never verified, removing both its
   * encrypted vault secret (best-effort) and its stored profile so setup can start fresh cleanly.
   */
  suspend fun discardUnconfirmedWallet(venueId: String) {
    val venue = venueById(venueId) ?: return
    val prefs = venuePreferences(venue)
    val saved = prefs.values.first()
    val pending =
      saved.profiles.firstOrNull {
        it.id == saved.activeProfileId && it.ownerAddress != null && !it.ownerBackupConfirmed
      }
        ?: saved.profiles.firstOrNull { it.ownerAddress != null && !it.ownerBackupConfirmed }
        ?: return
    val namespace = namespaceForVenue(venue)
    val venueVault = VenueWalletVault(walletVault, namespace)
    runSuspendCatching {
      venueVault.remove(
        base = WalletSecretSlot.OWNER_MNEMONIC,
        profileId = pending.id,
        prompt =
          VaultPrompt(
            title = "Start over",
            subtitle = "Confirm your identity",
            requireFreshAuthorization = false,
          ),
      )
    }
    prefs.removeProfile(pending.id)
  }

  /**
   * Retries deriving any unconfigured sibling venues from an already-confirmed BIP-39 recovery
   * phrase on this device. Returns any sibling venue display names that still failed.
   */
  suspend fun retryMissingSiblingWallets(prompt: VaultPrompt): List<String> {
    var source: Pair<ReusablePhraseSource, Boolean>? = null
    for (venue in venues) {
      val prefs =
        runSuspendCatching { venuePreferences(venue).values.first() }.getOrNull() ?: continue
      val active =
        prefs.profiles.firstOrNull { it.id == prefs.activeProfileId }
          ?: prefs.profiles.firstOrNull()
      if (
        active != null &&
          active.ownerAddress != null &&
          active.ownerBackupConfirmed &&
          active.ownerIsRecoveryPhrase != false
      ) {
        source =
          ReusablePhraseSource(
            venueId = venue.descriptor.id,
            venueDisplayName = venue.descriptor.displayName,
            profileId = active.id,
            ownerAddress = active.ownerAddress,
          ) to active.createdInApp
        break
      }
    }
    val (phraseSource, createdInApp) = source ?: return emptyList()
    val phrase = readReusablePhrase(phraseSource, prompt)
    return provisionMultichainSiblingWallets(phraseSource.venueId, phrase, createdInApp)
  }

  private suspend fun provisionMultichainSiblingWallets(
    sourceVenueId: String,
    phrase: String,
    createdInApp: Boolean,
  ): List<String> {
    val cleanPhrase = phrase.trim()
    if (!isLikelyRecoveryPhrase(cleanPhrase)) return emptyList()

    val failed = mutableListOf<String>()
    for (sibling in venues) {
      if (sibling.descriptor.id.equals(sourceVenueId, ignoreCase = true)) continue
      val outcome = runSuspendCatching {
        val prefs = venuePreferences(sibling)
        val existing = prefs.values.first()
        if (existing.profiles.any { it.ownerAddress != null }) return@runSuspendCatching

        val container = peekContainer(sibling)
        val wallets = container.koinApplication.koin.get<WalletRepository>()
        val address =
          wallets.importOwner(
            phrase = cleanPhrase,
            prompt =
              VaultPrompt(
                title = "Set up ${sibling.descriptor.displayName}",
                subtitle = "Confirm your identity",
                requireFreshAuthorization = false,
              ),
          )
        if (createdInApp) {
          prefs.setCreatedInApp(true)
        }
        val setup = sibling.descriptor.setup
        when {
          !setup.openTradingAccount && !setup.enableTrading && !setup.tradingAccounts -> {
            // Direct-sign chains (e.g. Solana/Jupiter) are immediately ready once derived.
            prefs.setSelectedSubaccount(address)
            prefs.setOnboardingComplete(true)
          }
          setup.enableTrading && !setup.openTradingAccount && !setup.tradingAccounts -> {
            // Deposit-gated chains (e.g. Hyperliquid) await first deposit before ApproveAgent.
            prefs.setSelectedSubaccount(address)
            prefs.deferSetup()
          }
          else -> {
            // Smart trading-account chains (e.g. Decibel) stay NEEDS_SETUP until traded on.
          }
        }
      }
      if (outcome.isFailure) {
        failed += sibling.descriptor.displayName
      }
    }
    return failed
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

  internal fun venuePreferences(venue: Venue): AppPreferences {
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
    unifiedMarketsRepository.close()
    registry.close()
  }

  private fun bindActiveRoomTo(container: VenueContainer) {
    val koin = container.koinApplication.koin
    val controller =
      registry.sharedActiveRoomOrNull() ?: koin.getOrNull<ActiveRoomController>() ?: return
    val markets = koin.getOrNull<MarketsRepository>() ?: return
    val accounts = koin.getOrNull<AccountRepository>() ?: return
    val wallets = koin.getOrNull<WalletRepository>() ?: return
    val prefs = koin.getOrNull<AppPreferences>() ?: return
    controller.bindVenueContext(
      RoomVenueContext(
        venue = container.venue.descriptor,
        markets = markets,
        accounts = accounts,
        wallets = wallets,
        preferences = prefs,
      ),
    )
  }

  private fun deactivateContainer(
    container: VenueContainer,
    pauseReason: String,
    pauseRoom: Boolean = true,
  ) {
    val koin = container.koinApplication.koin
    if (pauseRoom) {
      koin.getOrNull<ActiveRoomController>()?.onBackgroundChanged(true)
    }
    koin.getOrNull<AutoTradingRuntime>()?.pause(pauseReason)
    koin.getOrNull<AccountRepository>()?.setForeground(false)
    walletVault.evictApiKeys(keep = null)
  }
}
