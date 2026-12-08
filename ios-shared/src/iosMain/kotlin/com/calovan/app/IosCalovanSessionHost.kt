package com.calovan.app

import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountSnapshot
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.CanonicalMarket
import com.calovan.app.data.PredictionsRepository
import com.calovan.app.data.PushTokenRegistry
import com.calovan.app.data.UnifiedMarketsRepositoryAdapter
import com.calovan.app.data.unifiedMarketsVenueDescriptor
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.di.IosCalovanRuntime
import com.calovan.app.di.VenueSummary
import com.calovan.app.feature.markets.MarketsViewModel
import com.calovan.app.feature.orders.UnifiedOrdersViewModel
import com.calovan.app.feature.portfolio.UnifiedPortfolioViewModel
import com.calovan.app.feature.settings.UnifiedSettingsViewModel
import com.calovan.app.feature.trade.IosRoomVoiceController
import com.calovan.app.feature.trade.ResolvedTradeTarget
import com.calovan.app.feature.trade.RoomAudioDevice
import com.calovan.app.feature.trade.RoomInvite
import com.calovan.app.feature.trade.RoomVoiceCommand
import com.calovan.app.feature.trade.RoomVoiceStatus
import com.calovan.app.feature.trade.TradeVenueOption
import com.calovan.app.feature.trade.TradeVenueResolver
import com.calovan.app.security.IosWalletVault
import com.calovan.app.store.AppStatePreferences
import com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
import com.calovan.app.store.DEFAULT_VENUE_ID
import com.calovan.app.store.VenueStorage
import com.calovan.app.store.VenueStorageNamespace
import com.calovan.app.store.VenueStorageProvider
import com.calovan.app.store.iosAppPreferencesDataStore
import com.calovan.app.store.iosDatabaseBuilder
import com.calovan.app.store.iosPreferencesDataStore
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.decibel.DecibelRuntimeConfig
import com.calovan.app.venue.decibel.DecibelVenue
import com.calovan.app.venue.hyperliquid.HyperliquidVenue
import com.calovan.app.venue.jupiter.JupiterVenue
import com.calovan.app.venue.phoenix.PhoenixVenue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class IosCalovanConfig(
  val edgeWorkerUrl: String,
  val decibelWorkerUrl: String,
  val decibelBuilderAddress: String,
  val hyperliquidBuilderAddress: String,
  val jupiterWorkerUrl: String,
  val jupiterRpcUrl: String,
  val jupiterReferralAccount: String,
  val phoenixApiUrl: String,
  val phoenixRpcUrl: String,
  val phoenixBuilderAddress: String,
  val roomsUrl: String,
)

private var activeConfig: IosCalovanConfig? = null
private var activeSessionHost: IosCalovanSessionHost? = null

/**
 * Process-scoped unified iOS session controller owning the shared [CalovanAppHost], the single
 * backend-aggregated canonical markets stream (`markets.calovan.xyz`), multi-venue Portfolio /
 * Orders / Settings ViewModels, and cached per-venue [IosCalovanRuntime] instances for Trade and
 * custody flows without global root resets.
 */
class IosCalovanSessionHost
internal constructor(
  val host: CalovanAppHost,
  val venues: List<Venue>,
  val appStatePreferences: AppStatePreferences,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  val venueDescriptors: List<VenueDescriptor> = venues.map { it.descriptor }

  private val mutableDefaultVenueId =
    MutableStateFlow(
      appStatePreferences.latestValues?.defaultVenueId?.takeIf { id ->
        venues.any { it.descriptor.id == id }
      } ?: venues.first().descriptor.id,
    )
  val defaultVenueId: StateFlow<String> = mutableDefaultVenueId.asStateFlow()

  val venueSummaries: StateFlow<List<VenueSummary>> =
    host.observeVenueSummaries(venues).stateIn(scope, SharingStarted.Eagerly, emptyList())

  val combinedAccountValue: StateFlow<Double?> =
    host.observeCombinedAccountValue(venues).stateIn(scope, SharingStarted.Eagerly, null)

  val venueSnapshots: StateFlow<Map<String, AccountSnapshot>> =
    host.observeVenueAccountSnapshots(venues).stateIn(scope, SharingStarted.Eagerly, emptyMap())

  /**
   * Whether the first-install motion intro has already been shown (or skipped because a wallet
   * already exists). `null` briefly while preferences hydrate on cold start.
   */
  val showFirstInstallIntro: StateFlow<Boolean?> =
    kotlinx.coroutines.flow
      .combine(
        appStatePreferences.values.map { it.hasSeenIntro }.distinctUntilChanged(),
        host.observeMultiVenueProfileStatus(),
      ) { seen, status ->
        !seen && !status.anyVenueHasProfiles
      }
      .distinctUntilChanged()
      .stateIn(scope, SharingStarted.Eagerly, null)

  private val runtimes = mutableMapOf<String, IosCalovanRuntime>()
  private val mutableForeground = MutableStateFlow(true)
  private val voiceController = IosRoomVoiceController()
  private var primaryRuntime: IosCalovanRuntime =
    getOrCreateRuntime(venueFor(mutableDefaultVenueId.value), focus = true)

  private val unifiedMarketsAdapter = UnifiedMarketsRepositoryAdapter(host.unifiedMarketsRepository)

  /** Shared asset-first MarketsViewModel powered by `flare-edge-worker` + Jupiter Predictions. */
  val unifiedMarketsViewModel: MarketsViewModel by lazy {
    val assetCatalog: AssetCatalogRepository = primaryRuntime.assetCatalog
    val jupiterPredictions: PredictionsRepository? =
      venues
        .firstOrNull { it.descriptor.capabilities.predictions }
        ?.let { jupiter ->
          host.peekContainer(jupiter).koinApplication.koin.getOrNull<PredictionsRepository>()
        }
    MarketsViewModel(
      repository = unifiedMarketsAdapter,
      assetCatalog = assetCatalog,
      venue = unifiedMarketsVenueDescriptor(venueDescriptors),
      predictions = jupiterPredictions,
      computeDispatcher = Dispatchers.Default,
    )
  }

  val unifiedPortfolioViewModel: UnifiedPortfolioViewModel by lazy {
    UnifiedPortfolioViewModel(host)
  }

  val unifiedOrdersViewModel: UnifiedOrdersViewModel by lazy {
    UnifiedOrdersViewModel(host)
  }

  val unifiedSettingsViewModel: UnifiedSettingsViewModel by lazy {
    UnifiedSettingsViewModel(host)
  }

  init {
    scope.launch {
      appStatePreferences.values
        .map { it.defaultVenueId }
        .distinctUntilChanged()
        .collect { savedId ->
          if (venues.any { it.descriptor.id == savedId }) {
            mutableDefaultVenueId.value = savedId
          }
        }
    }
    scope.launch {
      // One multiplexed edge WebSocket stream + asset icons preloading silently from frame 0.
      mutableForeground.collectLatest { active ->
        if (active) {
          withContext(Dispatchers.Default) {
            launch { runSuspendCatching { primaryRuntime.assetCatalog.refresh() } }
            runSuspendCatching { host.unifiedMarketsRepository.refresh() }
            host.unifiedMarketsRepository.connectLive()
          }
        }
      }
    }
    scope.launch {
      // Warm configured venues lazily so combined Portfolio equity, positions, and orders populate.
      mutableForeground.collectLatest { active ->
        if (active) {
          withContext(Dispatchers.Default) {
            runSuspendCatching { host.warmConfiguredVenues() }
          }
        }
      }
    }
    scope.launch {
      PushTokenRegistry.token.filterNotNull().collect { token ->
        host.syncAllVenueAlerts(token)
      }
    }
    val sharedRoom = primaryRuntime.activeRoomController
    scope.launch {
      sharedRoom.voiceCommands.collect { command ->
        when (command) {
          is RoomVoiceCommand.Connect ->
            voiceController.connect(command.authToken, command.startMuted)
          is RoomVoiceCommand.SetMuted -> voiceController.setMuted(command.muted)
          is RoomVoiceCommand.SelectAudioDevice ->
            voiceController.selectAudioDevice(command.deviceId)
          RoomVoiceCommand.Disconnect -> voiceController.disconnect()
        }
      }
    }
    scope.launch {
      combine(
          voiceController.status,
          voiceController.micMuted,
          voiceController.error,
          voiceController.activeSpeakerId,
          voiceController.unmutedParticipantIds,
          voiceController.audioDevices,
          voiceController.selectedAudioDeviceId,
        ) { values ->
          val status = values[0] as RoomVoiceStatus
          val muted = values[1] as Boolean
          val error = values[2] as String?
          val speakerId = values[3] as String?
          @Suppress("UNCHECKED_CAST") val unmuted = values[4] as Set<String>
          @Suppress("UNCHECKED_CAST") val devices = values[5] as List<RoomAudioDevice>
          val selectedDeviceId = values[6] as String?
          sharedRoom.updateVoiceState(
            status = status,
            muted = muted,
            error = error,
            activeSpeakerId = speakerId,
            unmutedParticipantIds = unmuted,
            audioDevices = devices,
            selectedAudioDeviceId = selectedDeviceId,
          )
        }
        .collect {}
    }
  }

  fun currentRuntime(): IosCalovanRuntime = primaryRuntime

  /**
   * Returns the cached [IosCalovanRuntime] for [venueId] without resetting navigation or tearing down
   * other venues. Used by Trade venue switching, Predictions, Account cards, and Portfolio.
   */
  fun runtimeFor(venueId: String): IosCalovanRuntime {
    val target = venueFor(venueId)
    return getOrCreateRuntime(target, focus = false)
  }

  /**
   * Focuses [venueId] as the active execution runtime (e.g. when entering or switching venues on
   * Trade), pausing any prior venue's live room or auto-trading session cleanly.
   */
  fun focusRuntime(venueId: String): IosCalovanRuntime {
    val target = venueFor(venueId)
    val rt = getOrCreateRuntime(target, focus = true)
    rt.refreshMarketsInBackground()
    primaryRuntime = rt
    return rt
  }

  /**
   * Updates the Settings preferred default venue without resetting the Markets or Portfolio stack.
   */
  fun setDefaultVenue(venueId: String) {
    val target = venueFor(venueId)
    mutableDefaultVenueId.value = target.descriptor.id
    scope.launch { appStatePreferences.setDefaultVenueId(target.descriptor.id) }
  }

  fun markIntroSeen() {
    scope.launch { appStatePreferences.setHasSeenIntro(true) }
  }

  fun setForeground(active: Boolean) {
    mutableForeground.value = active
    if (!active) {
      host.onBackground()
    }
    runtimes.values.forEach { it.setForeground(active) }
  }

  fun canonicalMarket(canonicalId: String): CanonicalMarket? =
    host.unifiedMarketsRepository.catalog.value.marketByCanonicalId(canonicalId)

  fun canonicalMarketForVenueListing(venueId: String, marketId: String): CanonicalMarket? =
    host.unifiedMarketsRepository.catalog.value.marketForVenueListing(venueId, marketId)

  /**
   * Resolves a tapped canonical market ID (e.g. `perp:BTC`) or venue market ID into the smart
   * initial `(venueId, marketId)` execution target using open positions, Settings default venue,
   * available collateral, and liquidity priority.
   */
  fun resolveTradeTarget(
    canonicalIdOrMarketId: String,
    preferredVenueId: String? = null,
  ): ResolvedTradeTarget? {
    val cleanPreferredVenue =
      preferredVenueId?.trim()?.lowercase()?.takeIf { id ->
        id.isNotEmpty() && host.venueById(id) != null
      }
    val catalog = host.unifiedMarketsRepository.catalog.value
    val market =
      catalog.marketByCanonicalId(canonicalIdOrMarketId)
        ?: cleanPreferredVenue?.let { catalog.marketForVenueListing(it, canonicalIdOrMarketId) }
        ?: catalog.markets.firstOrNull { m ->
          m.listings.any { it.marketId.equals(canonicalIdOrMarketId, ignoreCase = true) }
        }
        ?: catalog.markets
          .filter { it.symbol.equals(canonicalIdOrMarketId.trim(), ignoreCase = true) }
          .let { matches ->
            matches.firstOrNull { it.kind == MarketKind.PERP } ?: matches.firstOrNull()
          }
        ?: return null

    val appState = appStatePreferences.latestValues
    val enabled =
      appState?.enabledVenueIds?.ifEmpty { DEFAULT_ENABLED_VENUE_IDS } ?: DEFAULT_ENABLED_VENUE_IDS

    if (cleanPreferredVenue != null) {
      val visibleListings =
        market.listings.filter { it.venueId.lowercase() in enabled }.ifEmpty { market.listings }
      val explicit = market.listingFor(cleanPreferredVenue)
      if (explicit != null) {
        return ResolvedTradeTarget(
          canonicalId = market.canonicalId,
          symbol = market.symbol,
          venueId = explicit.venueId.lowercase(),
          marketId = explicit.marketId,
          listings = visibleListings,
        )
      }
      return ResolvedTradeTarget(
        canonicalId = market.canonicalId,
        symbol = market.symbol,
        venueId = cleanPreferredVenue,
        marketId = market.symbol,
        listings = visibleListings,
      )
    }

    return TradeVenueResolver.resolveInitialTarget(
      market = market,
      defaultVenueId = appState?.defaultVenueId ?: mutableDefaultVenueId.value,
      enabledVenueIds = enabled,
      summaries = venueSummaries.value,
      snapshots = venueSnapshots.value,
    )
  }

  /** Builds live venue comparison options for the Trade-screen explicit venue switcher sheet. */
  fun tradeVenueOptions(canonicalId: String, selectedVenueId: String): List<TradeVenueOption> {
    val market = canonicalMarket(canonicalId) ?: return emptyList()
    val appState = appStatePreferences.latestValues
    val enabled =
      appState?.enabledVenueIds?.ifEmpty { DEFAULT_ENABLED_VENUE_IDS } ?: DEFAULT_ENABLED_VENUE_IDS
    val filtered =
      market.copy(
        listings =
          market.listings.filter { it.venueId.lowercase() in enabled }.ifEmpty { market.listings },
      )
    return TradeVenueResolver.buildOptions(
      market = filtered,
      selectedVenueId = selectedVenueId,
      venues = venueDescriptors,
      summaries = venueSummaries.value,
      snapshots = venueSnapshots.value,
    )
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
      venues
        .firstOrNull { it.descriptor.id.equals(metaVenue, ignoreCase = true) }
        ?.let {
          return it.descriptor.id
        }
    }
    return null
  }

  fun close() {
    voiceController.disconnect()
    runtimes.values.forEach { it.detach() }
    runtimes.clear()
    unifiedMarketsAdapter.close()
    scope.cancel()
    host.close()
  }

  private fun venueFor(venueId: String): Venue =
    venues.firstOrNull { it.descriptor.id.equals(venueId.trim(), ignoreCase = true) }
      ?: venues.firstOrNull { it.descriptor.id == DEFAULT_VENUE_ID }
      ?: venues.first()

  private fun getOrCreateRuntime(venue: Venue, focus: Boolean): IosCalovanRuntime {
    val key = venue.descriptor.id
    val existing = runtimes[key]
    if (existing != null) {
      if (focus) host.containerFor(venue)
      return existing
    }
    val created =
      IosCalovanRuntime(
        host = host,
        venue = venue,
        focusContainer = focus,
        manageVoice = false,
      )
    if (!mutableForeground.value) {
      created.setForeground(false)
    }
    runtimes[key] = created
    return created
  }
}

/** Creates or reuses the unified multi-venue iOS session host for SwiftUI. */
fun createIosCalovanSessionHost(infoPlist: Map<String, String>): IosCalovanSessionHost {
  val edgeWorkerUrl =
    infoPlist["FlareEdgeWorkerURL"]?.takeIf { it.isNotBlank() }
      ?: CalovanRuntimeConfig.DEFAULT_EDGE_WORKER_URL
  val decibelWorkerUrl =
    infoPlist["FlareWorkerURL"]?.takeIf { it.isNotBlank() } ?: "https://api.calovan.xyz"
  val decibelBuilderAddress =
    infoPlist["FlareBuilderAddress"]?.takeIf { it.isNotBlank() }
      ?: DecibelRuntimeConfig().defaultBuilderAddress
  val hyperliquidBuilderAddress = infoPlist["FlareHyperliquidBuilderAddress"].orEmpty()
  val jupiterWorkerUrl =
    infoPlist["FlareJupiterWorkerURL"]?.takeIf { it.isNotBlank() } ?: "https://jupiter.calovan.xyz"
  val jupiterRpcUrl = infoPlist["FlareJupiterRpcURL"].orEmpty()
  val jupiterReferral = infoPlist["FlareJupiterReferralAccount"].orEmpty()
  val phoenixApiUrl =
    infoPlist["FlarePhoenixApiURL"]?.takeIf { it.isNotBlank() } ?: "https://perp-api.phoenix.trade"
  val phoenixRpcUrl = infoPlist["FlarePhoenixRpcURL"].orEmpty()
  val phoenixBuilderAddress = infoPlist["FlarePhoenixBuilderAddress"].orEmpty()
  val roomsUrl =
    infoPlist["FlareRoomsURL"]?.takeIf { it.isNotBlank() }
      ?: CalovanRuntimeConfig.DEFAULT_ROOM_BASE_URL

  val config =
    IosCalovanConfig(
      edgeWorkerUrl = edgeWorkerUrl,
      decibelWorkerUrl = decibelWorkerUrl,
      decibelBuilderAddress = decibelBuilderAddress,
      hyperliquidBuilderAddress = hyperliquidBuilderAddress,
      jupiterWorkerUrl = jupiterWorkerUrl,
      jupiterRpcUrl = jupiterRpcUrl,
      jupiterReferralAccount = jupiterReferral,
      phoenixApiUrl = phoenixApiUrl,
      phoenixRpcUrl = phoenixRpcUrl,
      phoenixBuilderAddress = phoenixBuilderAddress,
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
      PhoenixVenue(
        apiBaseUrl = phoenixApiUrl,
        rpcOverrideUrl = phoenixRpcUrl,
        builderAddress = phoenixBuilderAddress,
      ),
    )
  val appStatePreferences = AppStatePreferences(iosAppPreferencesDataStore())
  val host =
    CalovanAppHost(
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
      edgeWorkerUrl = edgeWorkerUrl,
      venues = venues,
      appStatePreferences = appStatePreferences,
      preferencesProvider = { _, namespace -> iosPreferencesDataStore(namespace) },
    )
  return IosCalovanSessionHost(
      host = host,
      venues = venues,
      appStatePreferences = appStatePreferences,
    )
    .also {
      activeConfig = config
      activeSessionHost = it
    }
}
