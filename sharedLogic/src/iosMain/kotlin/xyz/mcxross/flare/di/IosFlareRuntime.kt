package xyz.mcxross.flare.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf
import xyz.mcxross.flare.LaunchStage
import xyz.mcxross.flare.appLaunchStage
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.AssetCatalogRepository
import xyz.mcxross.flare.data.AssetMetadata
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.design.TransactionExplorer
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.auto.AutoTradingViewModel
import xyz.mcxross.flare.feature.markets.MarketsViewModel
import xyz.mcxross.flare.feature.onboarding.OnboardingViewModel
import xyz.mcxross.flare.feature.orders.OrdersViewModel
import xyz.mcxross.flare.feature.portfolio.PortfolioViewModel
import xyz.mcxross.flare.feature.predictions.PredictionDetailViewModel
import xyz.mcxross.flare.feature.settings.JevSettingsViewModel
import xyz.mcxross.flare.feature.settings.SettingsViewModel
import xyz.mcxross.flare.feature.strategies.StrategiesViewModel
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.IosRoomVoiceController
import xyz.mcxross.flare.feature.trade.RoomAudioDevice
import xyz.mcxross.flare.feature.trade.RoomInvite
import xyz.mcxross.flare.feature.trade.RoomMetaDto
import xyz.mcxross.flare.feature.trade.RoomVoiceCommand
import xyz.mcxross.flare.feature.trade.RoomVoiceStatus
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.TradeRoomState
import xyz.mcxross.flare.feature.trade.TradeViewModel
import xyz.mcxross.flare.feature.trade.resolveRoomMarketQuote
import xyz.mcxross.flare.launchStage
import xyz.mcxross.flare.resumedSetup
import xyz.mcxross.flare.security.JevCredentials
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.shownWallet
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.FlarePreferences
import xyz.mcxross.flare.store.adoptNetwork
import xyz.mcxross.flare.store.opensApp
import xyz.mcxross.flare.store.setupPending
import xyz.mcxross.flare.venue.Venue
import xyz.mcxross.flare.venue.VenueDescriptor
import xyz.mcxross.flare.venue.model.totalValue

private const val RECONNECT_BASE_DELAY_MS = 2_000L
private const val RECONNECT_MAX_DELAY_MS = 30_000L

/** Reactive shell snapshot observed by SwiftUI `FlareAppStore`. */
data class IosShellState(
  val stage: LaunchStage,
  val unlockError: String?,
  val finishedSetup: Boolean,
  val lastCompletedProfileId: String?,
  val selectedSubaccount: String?,
  val resumedSetupProfileId: String?,
  val activeProfileId: String?,
  val activeRoom: TradeRoomState?,
  val venue: VenueDescriptor,
  val explorer: TransactionExplorer,
  val networkAdopted: Boolean,
)

/**
 * Owns an isolated [ViewModelStore] backed by the active venue's Koin container so each SwiftUI tab
 * or pushed route cancels its ViewModels cleanly when torn down.
 */
class IosViewModelOwner internal constructor(private val koin: Koin) {
  private val store = ViewModelStore()

  private fun <T : ViewModel> getOrCreate(
    key: String,
    klass: KClass<T>,
    factoryBlock: () -> T,
  ): T {
    val provider =
      ViewModelProvider.create(
        store = store,
        factory =
          object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <VM : ViewModel> create(
              modelClass: KClass<VM>,
              extras: CreationExtras,
            ): VM = factoryBlock() as VM
          },
      )
    return provider[key, klass]
  }

  fun marketsViewModel(): MarketsViewModel =
    getOrCreate("markets", MarketsViewModel::class) { koin.get() }

  fun portfolioViewModel(): PortfolioViewModel =
    getOrCreate("portfolio", PortfolioViewModel::class) { koin.get() }

  fun ordersViewModel(): OrdersViewModel =
    getOrCreate("orders", OrdersViewModel::class) { koin.get() }

  fun tradeViewModel(): TradeViewModel = getOrCreate("trade", TradeViewModel::class) { koin.get() }

  fun onboardingViewModel(): OnboardingViewModel =
    getOrCreate("onboarding", OnboardingViewModel::class) { koin.get() }

  fun settingsViewModel(): SettingsViewModel =
    getOrCreate("settings", SettingsViewModel::class) { koin.get() }

  fun jevSettingsViewModel(): JevSettingsViewModel =
    getOrCreate("jev_settings", JevSettingsViewModel::class) { koin.get() }

  fun strategiesViewModel(): StrategiesViewModel =
    getOrCreate("strategies", StrategiesViewModel::class) { koin.get() }

  fun autoTradingViewModel(): AutoTradingViewModel =
    getOrCreate("auto_trading", AutoTradingViewModel::class) { koin.get() }

  fun predictionDetailViewModel(eventId: String, marketId: String?): PredictionDetailViewModel =
    getOrCreate("prediction:$eventId:${marketId.orEmpty()}", PredictionDetailViewModel::class) {
      koin.get { parametersOf(eventId, marketId) }
    }

  fun clear() {
    store.clear()
  }
}

/**
 * Pure-KMP session runtime for the native SwiftUI iOS shell. Mirrors `FlareAppFlow` without any
 * Compose/UI dependency.
 */
class IosFlareRuntime(
  val host: FlareAppHost,
  val venue: Venue,
  focusContainer: Boolean = true,
  private val connectVenueMarketStream: Boolean = true,
) {
  private val container: VenueContainer =
    if (focusContainer) host.containerFor(venue) else host.peekContainer(venue)
  private val koin: Koin = container.koinApplication.koin
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  val appPreferences: AppPreferences = koin.get()
  val assetCatalog: AssetCatalogRepository = koin.get()
  val walletViewModelOwner: IosViewModelOwner = IosViewModelOwner(koin)
  val activeRoomController: ActiveRoomController = koin.get()
  val credentialParser: CredentialParser = koin.get()
  val explorer: TransactionExplorer = TransactionExplorer(venue.descriptor.explorer)

  private val vault: VenueWalletVault = koin.get()
  private val jevCredentials: JevCredentials = koin.get()
  private val autoTrading: AutoTradingRuntime = koin.get()
  private val runtimeConfig: FlareRuntimeConfig = koin.get()
  private val database: FlareDatabase = koin.get()
  val priceAlertMonitor: PriceAlertMonitor? = koin.getOrNull()
  val roomBaseUrl: String
    get() = runtimeConfig.roomBaseUrl

  private val accounts: AccountRepository = koin.get()
  private val markets: MarketsRepository = koin.get()
  private val trading: TradingRepository = koin.get()
  private val wallets: WalletRepository = koin.get()
  private val setupGate: AccountSetupGate = koin.get()
  private val roomClient: TradeRoomClient? = koin.getOrNull()
  private val voiceController = IosRoomVoiceController()

  private val mutableForeground = MutableStateFlow(true)
  private val mutableUnlockError = MutableStateFlow<String?>(null)
  private val mutableUnlockAttempt = MutableStateFlow(0)
  private val mutableNetworkAdopted =
    MutableStateFlow(host.isNetworkAdopted(container, runtimeConfig.network))

  private var shownWalletId: String? = null
  private var lastLaunchStage: LaunchStage = LaunchStage.LOADING
  private var previousActiveProfileId: String? = null
  private var previousUnlocked: Boolean = false
  private val multiVenueStatus =
    MutableStateFlow<MultiVenueProfileStatus?>(
      if (host.venues.isNotEmpty()) host.latestMultiVenueStatus else MultiVenueProfileStatus(),
    )
  private val browsingAllowed =
    MutableStateFlow(
      host.venues.isNotEmpty() || host.appStatePreferences?.latestValues?.browsingAllowed == true,
    )

  private val mutableShellState =
    MutableStateFlow(
      computeShellState(
        persisted = appPreferences.latestValues,
        walletProfile =
          appPreferences.latestValues?.let {
            WalletProfile(it.ownerAddress, it.apiWalletAddress, it.ownerBackupConfirmed)
          },
        unlocked = vault.unlocked.value,
        unlockError = null,
        activeRoom = activeRoomController.room.value,
        networkAdopted = mutableNetworkAdopted.value,
        multiVenue = multiVenueStatus.value,
        browsing = browsingAllowed.value,
      ),
    )

  val shellState: StateFlow<IosShellState> = mutableShellState.asStateFlow()

  /** The account's total value, as Portfolio shows it; null until the account has loaded. */
  val accountValue: StateFlow<Double?> =
    accounts.snapshot
      .map { it.overview?.totalValue() }
      .distinctUntilChanged()
      .stateIn(scope, SharingStarted.Eagerly, null)

  init {
    startLifecycleLoops()
  }

  fun setForeground(active: Boolean) {
    if (mutableForeground.value == active) return
    mutableForeground.value = active
    activeRoomController.onBackgroundChanged(!active)
    if (!active) {
      host.onBackground()
    }
  }

  fun allowBrowsing() {
    browsingAllowed.value = true
    scope.launch { host.appStatePreferences?.setBrowsingAllowed(true) }
  }

  fun retryUnlock() {
    mutableUnlockAttempt.value += 1
  }

  fun toggleActiveRoomMic() {
    activeRoomController.toggleMic()
  }

  fun pauseAutoTrading(reason: String) {
    autoTrading.pause(reason)
  }

  val hasRoomClient: Boolean
    get() = roomClient != null

  fun createViewModelOwner(): IosViewModelOwner = IosViewModelOwner(koin)

  /** One asset's details, so Swift never converts the whole catalog map to find it. */
  fun assetMetadata(symbol: String): AssetMetadata? = assetCatalog.assets.value[assetKey(symbol)]

  /** Throws when the room can't be found, so Swift can catch it instead of the app aborting. */
  @Throws(Exception::class)
  suspend fun peekRoom(roomId: String): RoomMetaDto? = roomClient?.peekRoom(roomId)

  suspend fun clearRecentRoom() {
    appPreferences.clearRecentRoom()
  }

  suspend fun resolveRoomInviteMarketId(invite: RoomInvite): String? {
    if (mutableNetworkAdopted.value) {
      runCatching { markets.refresh() }
    }
    val meta =
      if (invite.marketId == null) runCatching { roomClient?.peekRoom(invite.roomId) }.getOrNull()
      else null
    val rawMarketId = meta?.marketId ?: invite.marketId
    return resolveRoomMarketQuote(markets.catalog.value.quotes, rawMarketId, meta?.marketSymbol)
      ?.market
      ?.id ?: rawMarketId ?: markets.catalog.value.quotes.firstOrNull()?.market?.id
  }

  fun refreshMarketsInBackground() {
    scope.launch(Dispatchers.Default) {
      runCatching {
        markets.refresh()
        val quotes = markets.catalog.value.quotes
        if (quotes.isNotEmpty()) {
          host.unifiedMarketsRepository.supplementVenueQuotes(venue.descriptor.id, quotes)
        }
      }
    }
  }

  /** Detaches this venue runtime without closing the shared [FlareAppHost] or other venues. */
  fun detach() {
    voiceController.disconnect()
    walletViewModelOwner.clear()
    scope.cancel()
  }

  fun close() {
    detach()
    host.close()
  }

  private fun startLifecycleLoops() {
    if (host.venues.isNotEmpty()) {
      scope.launch {
        host.observeMultiVenueProfileStatus().collect { status -> multiVenueStatus.value = status }
      }
    }
    host.appStatePreferences?.let { appState ->
      scope.launch {
        appState.values
          .map { it.browsingAllowed }
          .distinctUntilChanged()
          .collect { allowed ->
            browsingAllowed.value = host.venues.isNotEmpty() || allowed
          }
      }
    }

    scope.launch {
      if (!mutableNetworkAdopted.value) {
        adoptNetwork(runtimeConfig.network, appPreferences, database)
        host.markNetworkAdopted(container, runtimeConfig.network)
        mutableNetworkAdopted.value = true
      }
      appPreferences.recoverRealAutoTrading()
    }

    if (connectVenueMarketStream) {
      scope.launch {
        combine(mutableForeground, mutableNetworkAdopted) { fg, adopted -> fg && adopted }
          .distinctUntilChanged()
          // Polling decodes every market's JSON; doing that on the main thread drops frames.
          .collectLatest { active ->
            if (active) withContext(Dispatchers.Default) { markets.connectLive() }
          }
      }
    } else {
      scope.launch {
        combine(mutableForeground, mutableNetworkAdopted) { fg, adopted -> fg && adopted }
          .distinctUntilChanged()
          .collectLatest { active ->
            if (active && markets.catalog.value.quotes.isEmpty()) {
              withContext(Dispatchers.Default) {
                runCatching {
                  markets.refresh()
                  val quotes = markets.catalog.value.quotes
                  if (quotes.isNotEmpty()) {
                    host.unifiedMarketsRepository.supplementVenueQuotes(venue.descriptor.id, quotes)
                  }
                }
              }
            }
          }
      }
    }

    if (priceAlertMonitor != null) {
      scope.launch {
        combine(mutableForeground, mutableNetworkAdopted) { fg, adopted -> fg && adopted }
          .distinctUntilChanged()
          .collectLatest { active -> if (active) priceAlertMonitor.observe() }
      }
    }

    scope.launch {
      activeRoomController.voiceCommands.collect { command ->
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
          activeRoomController.updateVoiceState(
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

    scope.launch {
      combine(
          mutableForeground,
          mutableNetworkAdopted,
          vault.unlocked,
          appPreferences.values.map { it.profiles.isNotEmpty() }.distinctUntilChanged(),
          multiVenueStatus.map { it?.anyVenueHasProfiles == true }.distinctUntilChanged(),
        ) { fg, adopted, isUnlocked, localHasCredentials, anyHasCredentials ->
          fg && adopted && (isUnlocked || !(localHasCredentials || anyHasCredentials))
        }
        .distinctUntilChanged()
        .collect { allowForeground -> accounts.setForeground(allowForeground) }
    }

    scope.launch {
      combine(
          mutableForeground,
          appPreferences.values.map { it.profiles.isNotEmpty() }.distinctUntilChanged(),
          multiVenueStatus.map { it?.anyVenueHasProfiles == true }.distinctUntilChanged(),
          mutableUnlockAttempt,
        ) { fg, localHasCredentials, anyHasCredentials, attempt ->
          listOf(fg, localHasCredentials || anyHasCredentials, attempt)
        }
        .distinctUntilChanged()
        .collectLatest { values ->
          val fg = values[0] as Boolean
          val hasCredentials = values[1] as Boolean
          if (!fg || !hasCredentials || vault.unlocked.value) return@collectLatest
          mutableUnlockError.value = null
          try {
            host.unlockForActiveVenue(venue, VaultPrompt("Open Flare", "Confirm your identity"))
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            mutableUnlockError.value = "Authentication required"
          }
        }
    }

    scope.launch {
      appPreferences.values
        .map { it.activeProfileId }
        .distinctUntilChanged()
        .collect { profileId ->
          if (profileId != previousActiveProfileId) {
            previousActiveProfileId = profileId
            vault.evictOtherApiKeys(profileId)
          }
        }
    }

    scope.launch {
      vault.unlocked.collect { isUnlocked ->
        if (isUnlocked && !previousUnlocked) {
          jevCredentials.preload()
        }
        previousUnlocked = isUnlocked
      }
    }

    scope.launch {
      combine(
          vault.unlocked,
          mutableNetworkAdopted,
          appPreferences.values.map { it.activeProfileId }.distinctUntilChanged(),
          appPreferences.values.map { it.selectedSubaccount }.distinctUntilChanged(),
        ) { isUnlocked, adopted, profileId, subaccount ->
          listOf(isUnlocked, adopted, profileId, subaccount)
        }
        .collectLatest { values ->
          val isUnlocked = values[0] as Boolean
          val adopted = values[1] as Boolean
          if (!isUnlocked || !adopted) return@collectLatest
          var backoffMs = RECONNECT_BASE_DELAY_MS
          while (true) {
            val restored =
              try {
                accounts.restoreTrading()
                true
              } catch (cancelled: CancellationException) {
                throw cancelled
              } catch (_: Exception) {
                false
              }
            if (restored) return@collectLatest
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
          }
        }
    }

    scope.launch {
      combine(vault.unlocked, trading.pendingTransactions.map { it.isNotEmpty() }) {
          isUnlocked,
          hasPending ->
          isUnlocked && hasPending
        }
        .distinctUntilChanged()
        .collectLatest { active ->
          if (!active) return@collectLatest
          var backoffMs = RECONNECT_BASE_DELAY_MS
          while (true) {
            try {
              trading.reconcilePending()
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (_: Throwable) {
              // Pending records stay durable; next retry reconciles.
            }
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
          }
        }
    }

    scope.launch {
      combine(
          vault.unlocked,
          mutableForeground,
          appPreferences.values.map { prefs ->
            val pending = prefs.profiles.any { it.id == prefs.activeProfileId && it.setupPending }
            pending to prefs.activeProfileId
          },
        ) { isUnlocked, fg, (pending, profileId) ->
          Triple(isUnlocked && fg && pending, pending, profileId)
        }
        .distinctUntilChanged()
        .collectLatest { (shouldRefresh, _, _) ->
          if (!shouldRefresh) return@collectLatest
          setupGate.refresh()
          accounts.snapshot
            .map { it.account to it.overview }
            .distinctUntilChanged()
            .collectLatest { setupGate.refresh(whenDue = true) }
        }
    }

    scope.launch {
      combine(
          appPreferences.values,
          wallets.profile,
          vault.unlocked,
          mutableUnlockError,
          activeRoomController.room,
          mutableNetworkAdopted,
          multiVenueStatus,
          browsingAllowed,
        ) { values ->
          val persisted = values[0] as FlarePreferences?
          val walletProfile = values[1] as WalletProfile?
          val unlocked = values[2] as Boolean
          val unlockError = values[3] as String?
          val activeRoom = values[4] as TradeRoomState?
          val adopted = values[5] as Boolean
          val multiVenue = values[6] as MultiVenueProfileStatus?
          val browsing = values[7] as Boolean
          computeShellState(
            persisted = persisted,
            walletProfile = walletProfile,
            unlocked = unlocked,
            unlockError = unlockError,
            activeRoom = activeRoom,
            networkAdopted = adopted,
            multiVenue = multiVenue,
            browsing = browsing,
          )
        }
        .collect { state -> mutableShellState.value = state }
    }
  }

  private fun computeShellState(
    persisted: FlarePreferences?,
    walletProfile: WalletProfile?,
    unlocked: Boolean,
    unlockError: String?,
    activeRoom: TradeRoomState?,
    networkAdopted: Boolean,
    multiVenue: MultiVenueProfileStatus?,
    browsing: Boolean,
  ): IosShellState {
    val lastCompletedProfileId = shownWallet(persisted, shownWalletId).also { shownWalletId = it }
    val stage =
      if (host.venues.isNotEmpty()) {
        if (multiVenue == null) {
          LaunchStage.LOADING
        } else {
          appLaunchStage(
            anyVenueHasProfiles =
              multiVenue.anyVenueHasProfiles || persisted?.profiles?.isNotEmpty() == true,
            anyVenueOpensApp =
              multiVenue.anyVenueOpensApp || persisted?.profiles?.any { it.opensApp } == true,
            activePersisted = persisted,
            walletLoaded = walletProfile != null,
            unlocked = unlocked,
            browsingAllowed = browsing,
          )
        }
      } else {
        launchStage(persisted, walletLoaded = walletProfile != null, unlocked = unlocked)
      }
    val finishedSetup =
      lastLaunchStage == LaunchStage.ONBOARDING &&
        stage == LaunchStage.READY &&
        persisted?.profiles?.any { it.id == lastCompletedProfileId && it.onboardingComplete } ==
          true
    lastLaunchStage = stage
    val selectedSubaccount =
      persisted?.profiles?.firstOrNull { it.id == lastCompletedProfileId }?.selectedSubaccount
    val resumed = resumedSetup(persisted)
    return IosShellState(
      stage = stage,
      unlockError = unlockError,
      finishedSetup = finishedSetup,
      lastCompletedProfileId = lastCompletedProfileId,
      selectedSubaccount = selectedSubaccount,
      resumedSetupProfileId = resumed,
      activeProfileId = persisted?.profiles?.firstOrNull { it.id == persisted.activeProfileId }?.id,
      activeRoom = activeRoom,
      venue = venue.descriptor,
      explorer = explorer,
      networkAdopted = networkAdopted,
    )
  }
}
