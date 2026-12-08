package com.calovan.app.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import com.calovan.app.LaunchStage
import com.calovan.app.appLaunchStage
import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AccountSetupGate
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.AssetMetadata
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.data.RECONNECT_BASE_DELAY_MS
import com.calovan.app.data.RECONNECT_MAX_DELAY_MS
import com.calovan.app.data.TradingRepository
import com.calovan.app.data.WalletProfile
import com.calovan.app.data.WalletRepository
import com.calovan.app.data.assetKey
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.feature.auto.AutoTradingRuntime
import com.calovan.app.feature.auto.AutoTradingViewModel
import com.calovan.app.feature.onboarding.OnboardingViewModel
import com.calovan.app.feature.portfolio.PortfolioViewModel
import com.calovan.app.feature.predictions.PredictionDetailViewModel
import com.calovan.app.feature.settings.JevSettingsViewModel
import com.calovan.app.feature.settings.SettingsViewModel
import com.calovan.app.feature.strategies.StrategiesViewModel
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.feature.trade.IosRoomVoiceController
import com.calovan.app.feature.trade.RoomAudioDevice
import com.calovan.app.feature.trade.RoomInvite
import com.calovan.app.feature.trade.RoomMetaDto
import com.calovan.app.feature.trade.RoomVoiceCommand
import com.calovan.app.feature.trade.RoomVoiceStatus
import com.calovan.app.feature.trade.TradeRoomClient
import com.calovan.app.feature.trade.TradeRoomState
import com.calovan.app.feature.trade.TradeViewModel
import com.calovan.app.feature.trade.resolveRoomMarketQuote
import com.calovan.app.security.JevCredentials
import com.calovan.app.security.VaultPrompt
import com.calovan.app.security.VenueWalletVault
import com.calovan.app.shownWallet
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.CalovanDatabase
import com.calovan.app.store.CalovanPreferences
import com.calovan.app.store.adoptNetwork
import com.calovan.app.store.setupPending
import com.calovan.app.venue.Venue
import com.calovan.app.venue.VenueDescriptor
import com.calovan.app.venue.model.totalValue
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


/** Reactive shell snapshot observed by SwiftUI `CalovanAppStore`. */
data class IosShellState(
  val stage: LaunchStage,
  val unlockError: String?,
  val lastCompletedProfileId: String?,
  val selectedSubaccount: String?,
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

  fun portfolioViewModel(): PortfolioViewModel =
    getOrCreate("portfolio", PortfolioViewModel::class) { koin.get() }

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
 * Pure-KMP session runtime for the native SwiftUI iOS shell. Mirrors `CalovanAppFlow` without any
 * Compose/UI dependency.
 */
class IosCalovanRuntime(
  val host: CalovanAppHost,
  val venue: Venue,
  focusContainer: Boolean = true,
  private val manageVoice: Boolean = true,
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
  private val runtimeConfig: CalovanRuntimeConfig = koin.get()
  private val database: CalovanDatabase = koin.get()
  val priceAlertMonitor: PriceAlertMonitor? = koin.getOrNull()
  val roomBaseUrl: String
    get() = runtimeConfig.roomBaseUrl

  private val accounts: AccountRepository = koin.get()
  private val markets: MarketsRepository = koin.get()
  private val trading: TradingRepository = koin.get()
  private val wallets: WalletRepository = koin.get()
  private val setupGate: AccountSetupGate = koin.get()
  private val roomClient: TradeRoomClient? = koin.getOrNull()
  private val voiceController: IosRoomVoiceController? =
    if (manageVoice) IosRoomVoiceController() else null

  private val mutableForeground = MutableStateFlow(true)
  private val mutableUnlockError = MutableStateFlow<String?>(null)
  private val mutableUnlockAttempt = MutableStateFlow(0)
  private val mutableNetworkAdopted =
    MutableStateFlow(host.isNetworkAdopted(container, runtimeConfig.network))

  private var shownWalletId: String? = null
  private var previousActiveProfileId: String? = null
  private var previousUnlocked: Boolean = false
  private val multiVenueStatus =
    MutableStateFlow<MultiVenueProfileStatus?>(
      if (host.venues.isNotEmpty()) host.latestMultiVenueStatus else MultiVenueProfileStatus(),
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
    if (manageVoice) {
      activeRoomController.onBackgroundChanged(!active)
      if (!active) {
        host.onBackground()
      }
    }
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
      runSuspendCatching { markets.refresh() }
    }
    val meta =
      if (invite.marketId == null) runSuspendCatching { roomClient?.peekRoom(invite.roomId) }.getOrNull()
      else null
    val rawMarketId = meta?.marketId ?: invite.marketId
    return resolveRoomMarketQuote(markets.catalog.value.quotes, rawMarketId, meta?.marketSymbol)
      ?.market
      ?.id ?: rawMarketId ?: markets.catalog.value.quotes.firstOrNull()?.market?.id
  }

  fun refreshMarketsInBackground() {
    scope.launch(Dispatchers.Default) {
      runSuspendCatching {
        markets.refresh()
        val quotes = markets.catalog.value.quotes
        if (quotes.isNotEmpty()) {
          host.unifiedMarketsRepository.supplementVenueQuotes(venue.descriptor.id, quotes)
        }
      }
    }
  }

  /** Detaches this venue runtime without closing the shared [CalovanAppHost] or other venues. */
  fun detach() {
    voiceController?.disconnect()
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

    scope.launch {
      if (!mutableNetworkAdopted.value) {
        adoptNetwork(runtimeConfig.network, appPreferences, database)
        host.markNetworkAdopted(container, runtimeConfig.network)
        mutableNetworkAdopted.value = true
      }
      appPreferences.recoverRealAutoTrading()
    }

    val activeForeground =
      combine(mutableForeground, mutableNetworkAdopted) { fg, adopted -> fg && adopted }
        .distinctUntilChanged()

    scope.launch {
      // Polling decodes every market's JSON; doing that on the main thread drops frames.
      activeForeground.collectLatest { active ->
        if (!active || markets.catalog.value.quotes.isNotEmpty()) return@collectLatest
        withContext(Dispatchers.Default) {
          runSuspendCatching {
            markets.refresh()
            val quotes = markets.catalog.value.quotes
            if (quotes.isNotEmpty()) {
              host.unifiedMarketsRepository.supplementVenueQuotes(venue.descriptor.id, quotes)
            }
          }
        }
      }
    }

    if (priceAlertMonitor != null) {
      scope.launch {
        activeForeground.collectLatest { active -> if (active) priceAlertMonitor.observe() }
      }
    }

    val activeVoiceController = voiceController
    if (activeVoiceController != null) {
      scope.launch {
        activeRoomController.voiceCommands.collect { command ->
          when (command) {
            is RoomVoiceCommand.Connect ->
              activeVoiceController.connect(command.authToken, command.startMuted)
            is RoomVoiceCommand.SetMuted -> activeVoiceController.setMuted(command.muted)
            is RoomVoiceCommand.SelectAudioDevice ->
              activeVoiceController.selectAudioDevice(command.deviceId)
            RoomVoiceCommand.Disconnect -> activeVoiceController.disconnect()
          }
        }
      }

      scope.launch {
        combine(
            activeVoiceController.status,
            activeVoiceController.micMuted,
            activeVoiceController.error,
            activeVoiceController.activeSpeakerId,
            activeVoiceController.unmutedParticipantIds,
            activeVoiceController.audioDevices,
            activeVoiceController.selectedAudioDeviceId,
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
            host.unlockForActiveVenue(venue, VaultPrompt("Open Calovan", "Confirm your identity"))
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
        ) { values ->
          val persisted = values[0] as CalovanPreferences?
          val walletProfile = values[1] as WalletProfile?
          val unlocked = values[2] as Boolean
          val unlockError = values[3] as String?
          val activeRoom = values[4] as TradeRoomState?
          val adopted = values[5] as Boolean
          val multiVenue = values[6] as MultiVenueProfileStatus?
          computeShellState(
            persisted = persisted,
            walletProfile = walletProfile,
            unlocked = unlocked,
            unlockError = unlockError,
            activeRoom = activeRoom,
            networkAdopted = adopted,
            multiVenue = multiVenue,
          )
        }
        .collect { state -> mutableShellState.value = state }
    }
  }

  private fun computeShellState(
    persisted: CalovanPreferences?,
    walletProfile: WalletProfile?,
    unlocked: Boolean,
    unlockError: String?,
    activeRoom: TradeRoomState?,
    networkAdopted: Boolean,
    multiVenue: MultiVenueProfileStatus?,
  ): IosShellState {
    val lastCompletedProfileId = shownWallet(persisted, shownWalletId).also { shownWalletId = it }
    val stage =
      if (multiVenue == null) {
        LaunchStage.LOADING
      } else {
        appLaunchStage(
          anyVenueHasProfiles =
            multiVenue.anyVenueHasProfiles || persisted?.profiles?.isNotEmpty() == true,
          activePersisted = persisted,
          walletLoaded = walletProfile != null,
          unlocked = unlocked,
        )
      }
    val selectedSubaccount =
      persisted?.profiles?.firstOrNull { it.id == lastCompletedProfileId }?.selectedSubaccount
    return IosShellState(
      stage = stage,
      unlockError = unlockError,
      lastCompletedProfileId = lastCompletedProfileId,
      selectedSubaccount = selectedSubaccount,
      activeProfileId = persisted?.profiles?.firstOrNull { it.id == persisted.activeProfileId }?.id,
      activeRoom = activeRoom,
      venue = venue.descriptor,
      explorer = explorer,
      networkAdopted = networkAdopted,
    )
  }
}
