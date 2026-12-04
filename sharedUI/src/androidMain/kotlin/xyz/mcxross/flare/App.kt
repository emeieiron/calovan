package xyz.mcxross.flare

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.setSingletonImageLoaderFactory
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.CanonicalMarket
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareSplashScreen
import xyz.mcxross.flare.design.FlareTheme
import xyz.mcxross.flare.design.LocalTransactionExplorer
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.SplashMarkSize
import xyz.mcxross.flare.design.TransactionExplorer
import xyz.mcxross.flare.design.createVerifiedImageLoader
import xyz.mcxross.flare.design.rememberFlareIgnition
import xyz.mcxross.flare.design.rememberReducedMotion
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.MultiVenueProfileStatus
import xyz.mcxross.flare.di.VenueContainer
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.onboarding.FlareMotionIntroOverlay
import xyz.mcxross.flare.feature.onboarding.LocalCredentialParser
import xyz.mcxross.flare.feature.onboarding.OnboardingRoute
import xyz.mcxross.flare.feature.onboarding.RESUME
import xyz.mcxross.flare.feature.settings.LocalWalletViewModels
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.RoomInvite
import xyz.mcxross.flare.feature.trade.RoomVoiceCommand
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.TradeRoute
import xyz.mcxross.flare.feature.trade.rememberRoomVoiceController
import xyz.mcxross.flare.feature.trade.resolveRoomMarketQuote
import xyz.mcxross.flare.security.JevCredentials
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.adoptNetwork
import xyz.mcxross.flare.store.setupPending
import xyz.mcxross.flare.venue.Venue

/** Reconnection is automatic and unobtrusive: quick at first, then patient. */
private const val RECONNECT_BASE_DELAY_MS = 2_000L
private const val RECONNECT_MAX_DELAY_MS = 30_000L

@Serializable data object PortfolioDestination

@Serializable data object MarketsDestination

@Serializable
data class TradeDestination(
  val marketAddress: String? = null,
  val roomId: String? = null,
  val canonicalId: String? = null,
  val venueId: String? = null,
)

@Serializable
data class PredictionDetailDestination(val eventId: String, val marketId: String? = null)

@Serializable data class PositionDestination(val market: String, val venueId: String? = null)

@Serializable data object OrdersDestination

@Serializable data object AccountDestination

@Serializable data object SettingsDestination

@Serializable
data class AccountSetupDestination(
  val mode: String = "CREATE",
  val profileId: String? = null,
  val venueId: String? = null,
)

internal val LocalExternallyHostedForeground = staticCompositionLocalOf { false }

/** Process-hosted multi-venue entry point used by platform shells. */
@Composable
fun App(
  host: FlareAppHost,
  venues: List<Venue>,
  activeVenueId: String,
  onSelectVenue: (String) -> Unit = {},
  venueSummaries: List<VenueSummary> = emptyList(),
  multiVenueStatus: MultiVenueProfileStatus? = null,
  browsingAllowed: Boolean = false,
  onAllowBrowsing: () -> Unit = {},
  showFirstInstallIntro: Boolean = false,
  onIntroFinished: () -> Unit = {},
  isForeground: StateFlow<Boolean>? = null,
  configureImageLoader: Boolean = true,
  pendingRoomInvite: StateFlow<RoomInvite?>? = null,
  onConsumeRoomInvite: () -> Unit = {},
) {
  require(venues.isNotEmpty()) { "At least one venue is required" }
  val activeVenue =
    venues.firstOrNull { it.descriptor.id.equals(activeVenueId, ignoreCase = true) }
      ?: venues.first()
  val container = remember(host, activeVenue.descriptor.id) { host.containerFor(activeVenue) }
  var initialLaunchSettled by rememberSaveable { mutableStateOf(false) }
  var introDismissed by rememberSaveable { mutableStateOf(false) }
  val showingIntro = showFirstInstallIntro && !introDismissed

  // Route cross-venue room invites to the room's venue before the venue shell consumes them.
  val incomingInvite by
    (pendingRoomInvite?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
  LaunchedEffect(incomingInvite, activeVenue.descriptor.id, venues) {
    val invite = incomingInvite ?: return@LaunchedEffect
    val explicitVenue =
      invite.venueId?.takeIf { id -> venues.any { it.descriptor.id.equals(id, ignoreCase = true) } }
    val targetVenueId =
      explicitVenue
        ?: if (venues.size > 1) {
          runCatching { host.peekRoom(invite.roomId)?.venue }.getOrNull()
        } else {
          null
        }
    if (
      targetVenueId != null &&
        !targetVenueId.equals(activeVenue.descriptor.id, ignoreCase = true) &&
        venues.any { it.descriptor.id.equals(targetVenueId, ignoreCase = true) }
    ) {
      onSelectVenue(targetVenueId.lowercase())
    }
  }

  val resolvedSummaries =
    remember(venueSummaries, venues) {
      venueSummaries.ifEmpty {
        venues.map {
          VenueSummary(
            descriptor = it.descriptor,
            setupStatus = VenueSetupStatus.NOT_CONFIGURED,
            hasWallet = false,
            hasOwnerWallet = false,
          )
        }
      }
    }

  FlareTheme {
    Box(Modifier.fillMaxSize()) {
      KoinIsolatedContext(context = container.koinApplication) {
        if (configureImageLoader) {
          val imageHttpClient: HttpClient = koinInject()
          setSingletonImageLoaderFactory { context ->
            createVerifiedImageLoader(context, imageHttpClient)
          }
        }
        CompositionLocalProvider(
          LocalTransactionExplorer provides
            remember(activeVenue) { TransactionExplorer(activeVenue.descriptor.explorer) },
          LocalVenue provides activeVenue.descriptor,
          LocalCredentialParser provides koinInject<CredentialParser>(),
          LocalExternallyHostedForeground provides (isForeground != null),
        ) {
          FlareAppFlow(
            host = host,
            container = container,
            activeVenue = activeVenue,
            venues = venues,
            venueSummaries = resolvedSummaries,
            multiVenueStatus = multiVenueStatus,
            browsingAllowed = browsingAllowed,
            onAllowBrowsing = onAllowBrowsing,
            skipInitialCurtain = initialLaunchSettled || showingIntro,
            onInitialLaunchSettled = { initialLaunchSettled = true },
            externalForeground = isForeground,
            pendingRoomInvite = pendingRoomInvite,
            onConsumeRoomInvite = onConsumeRoomInvite,
          )
        }
      }
      if (showingIntro) {
        FlareMotionIntroOverlay(
          onRevealComplete = {
            introDismissed = true
            onIntroFinished()
          },
        )
      }
    }
  }
}

@Composable
private fun FlareAppFlow(
  host: FlareAppHost,
  container: VenueContainer,
  activeVenue: Venue,
  venues: List<Venue>,
  venueSummaries: List<VenueSummary>,
  multiVenueStatus: MultiVenueProfileStatus?,
  browsingAllowed: Boolean,
  onAllowBrowsing: () -> Unit,
  skipInitialCurtain: Boolean,
  onInitialLaunchSettled: () -> Unit,
  externalForeground: StateFlow<Boolean>?,
  pendingRoomInvite: StateFlow<RoomInvite?>?,
  onConsumeRoomInvite: () -> Unit,
) {
  val venueId = activeVenue.descriptor.id
  val appPreferences: AppPreferences = koinInject()
  val vault: VenueWalletVault = koinInject()
  val jevCredentials: JevCredentials = koinInject()
  val autoTrading: AutoTradingRuntime = koinInject()
  val runtime: FlareRuntimeConfig = koinInject()
  val database: FlareDatabase = koinInject()
  val flowKoinScope = currentKoinScope()
  val priceAlertMonitor = remember(flowKoinScope) { flowKoinScope.getOrNull<PriceAlertMonitor>() }
  // Nothing may authenticate until state from another network is gone, or the venue rejects the
  // subaccount it is sent and setup never runs again.
  var networkAdopted by
    remember(container, runtime.network) {
      mutableStateOf(host.isNetworkAdopted(container, runtime.network))
    }
  LaunchedEffect(container, runtime.network) {
    if (!networkAdopted) {
      adoptNetwork(runtime.network, appPreferences, database)
      host.markNetworkAdopted(container, runtime.network)
      networkAdopted = true
    }
  }
  LaunchedEffect(appPreferences) { appPreferences.recoverRealAutoTrading() }
  val accounts: AccountRepository = koinInject()
  val markets: MarketsRepository = koinInject()
  val unlocked by vault.unlocked.collectAsStateWithLifecycle()
  val foreground =
    if (externalForeground != null) {
      externalForeground.collectAsStateWithLifecycle().value
    } else {
      var localForeground by remember { mutableStateOf(true) }
      DisposableEffect(venueId, autoTrading, accounts, vault) {
        onDispose {
          autoTrading.pause("Switched venue")
          accounts.setForeground(false)
          vault.lock()
        }
      }
      LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        localForeground = false
        accounts.setForeground(false)
        autoTrading.pause("Paused in background")
        vault.lock()
      }
      LifecycleEventEffect(Lifecycle.Event.ON_START) { localForeground = true }
      localForeground
    }
  var retry by remember { mutableStateOf(0) }
  var unlockError by remember { mutableStateOf<String?>(null) }
  val trading: TradingRepository = koinInject()
  val wallets: WalletRepository = koinInject()
  val activeRoom: ActiveRoomController = koinInject()
  val activeRoomState by activeRoom.room.collectAsStateWithLifecycle()
  val venueCatalog by markets.catalog.collectAsStateWithLifecycle()
  val unifiedCatalog by host.unifiedMarketsRepository.catalog.collectAsStateWithLifecycle()
  val activeRoomQuote =
    remember(
      activeRoomState?.marketId,
      activeRoomState?.marketSymbol,
      venueCatalog,
      unifiedCatalog,
    ) {
      val room = activeRoomState ?: return@remember null
      resolveRoomMarketQuote(venueCatalog.quotes, room.marketId, room.marketSymbol)
        ?: resolveRoomMarketQuote(
          unifiedCatalog.markets.map(CanonicalMarket::toDisplayQuote),
          room.marketId,
          room.marketSymbol,
        )
    }
  // Quotes serve Portfolio, Trade, and the active room's Live Update while backgrounded.
  LaunchedEffect(markets, foreground, activeRoomState != null, networkAdopted) {
    if ((foreground || activeRoomState != null) && networkAdopted) markets.connectLive()
  }
  LaunchedEffect(priceAlertMonitor, foreground, networkAdopted) {
    if (foreground && networkAdopted && priceAlertMonitor != null) {
      priceAlertMonitor.observe()
    }
  }
  val voiceController = rememberRoomVoiceController()
  xyz.mcxross.flare.feature.trade.RoomAudioBackgroundEffect(
    room = activeRoomState,
    venueId = venueId,
    venueName = activeVenue.descriptor.displayName,
    quote = activeRoomQuote,
  )
  LaunchedEffect(activeRoom, voiceController) {
    activeRoom.voiceCommands.collect { command ->
      when (command) {
        is RoomVoiceCommand.Connect ->
          voiceController.connect(command.authToken, command.startMuted)
        is RoomVoiceCommand.SetMuted -> voiceController.setMuted(command.muted)
        is RoomVoiceCommand.SelectAudioDevice -> voiceController.selectAudioDevice(command.deviceId)
        RoomVoiceCommand.Disconnect -> voiceController.disconnect()
      }
    }
  }
  LaunchedEffect(activeRoom, voiceController) {
    combine(
        voiceController.status,
        voiceController.micMuted,
        voiceController.error,
        voiceController.activeSpeakerId,
        voiceController.unmutedParticipantIds,
        voiceController.audioDevices,
        voiceController.selectedAudioDeviceId,
      ) { values ->
        val status = values[0] as xyz.mcxross.flare.feature.trade.RoomVoiceStatus
        val muted = values[1] as Boolean
        val error = values[2] as String?
        val speakerId = values[3] as String?
        @Suppress("UNCHECKED_CAST") val unmuted = values[4] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val devices = values[5] as List<xyz.mcxross.flare.feature.trade.RoomAudioDevice>
        val selectedDeviceId = values[6] as String?
        activeRoom.updateVoiceState(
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
  LaunchedEffect(activeRoom, foreground) { activeRoom.onBackgroundChanged(!foreground) }
  val persisted by
    appPreferences.values.collectAsStateWithLifecycle(initialValue = appPreferences.latestValues)
  val initialWalletProfile =
    remember(appPreferences) {
      appPreferences.latestValues?.let {
        WalletProfile(it.ownerAddress, it.apiWalletAddress, it.ownerBackupConfirmed)
      }
    }
  val walletProfile by
    wallets.profile.collectAsStateWithLifecycle(initialValue = initialWalletProfile)
  val hasCredentials = persisted?.profiles?.isNotEmpty() == true
  val anyHasCredentials = (multiVenueStatus?.anyVenueHasProfiles == true) || hasCredentials
  if (externalForeground != null) {
    LaunchedEffect(accounts, foreground, unlocked, anyHasCredentials, networkAdopted) {
      accounts.setForeground(foreground && networkAdopted && (unlocked || !anyHasCredentials))
    }
  } else {
    DisposableEffect(accounts, foreground, unlocked, anyHasCredentials, networkAdopted) {
      accounts.setForeground(foreground && networkAdopted && (unlocked || !anyHasCredentials))
      onDispose { accounts.setForeground(false) }
    }
  }
  LaunchedEffect(foreground, anyHasCredentials, retry) {
    if (foreground && anyHasCredentials && !vault.unlocked.value) {
      unlockError = null
      try {
        host.unlockForActiveVenue(activeVenue, VaultPrompt("Open Flare", "Confirm your identity"))
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        unlockError = "Authentication required"
      }
    }
  }
  LaunchedEffect(persisted?.activeProfileId) {
    vault.evictOtherApiKeys(persisted?.activeProfileId)
  }
  LaunchedEffect(unlocked) {
    if (unlocked) jevCredentials.preload()
  }
  // Staying current is the app's job: a failed restore retries on its own until the account is
  // live again, so nobody has to notice staleness or press refresh.
  LaunchedEffect(
    unlocked,
    networkAdopted,
    persisted?.activeProfileId,
    persisted?.selectedSubaccount,
  ) {
    if (!unlocked || !networkAdopted) return@LaunchedEffect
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
      if (restored) return@LaunchedEffect
      delay(backoffMs)
      backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
    }
  }

  // Submitted work settles without supervision: while anything is outstanding the app keeps
  // checking, and stops the moment the journal is clear.
  LaunchedEffect(unlocked) {
    trading.pendingTransactions
      .map { it.isNotEmpty() }
      .distinctUntilChanged()
      .collectLatest { hasPending ->
        if (!hasPending) return@collectLatest
        var backoffMs = RECONNECT_BASE_DELAY_MS
        while (true) {
          try {
            trading.reconcilePending()
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Throwable) {
            // Pending records stay durable; the next pass retries them.
          }
          delay(backoffMs)
          backoffMs = (backoffMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
        }
      }
  }
  val shownWallet = remember { arrayOf<String?>(null) }
  val lastCompletedProfileId =
    remember(persisted?.profiles, persisted?.activeProfileId) {
      shownWallet(persisted, shownWallet[0]).also { shownWallet[0] = it }
    }
  val savedScreens = rememberSaveableStateHolder()
  val stage =
    if (multiVenueStatus != null) {
      appLaunchStage(
        anyVenueHasProfiles = multiVenueStatus.anyVenueHasProfiles,
        anyVenueOpensApp = multiVenueStatus.anyVenueOpensApp,
        activePersisted = persisted,
        walletLoaded = walletProfile != null,
        unlocked = unlocked,
        browsingAllowed = browsingAllowed,
      )
    } else {
      launchStage(persisted, walletLoaded = walletProfile != null, unlocked = unlocked)
    }
  LaunchedEffect(stage) {
    if (stage == LaunchStage.READY || stage == LaunchStage.ONBOARDING) {
      onInitialLaunchSettled()
    }
  }
  // Whether this is the moment setup finished, worked out as the stage changes so the curtain
  // covers
  // the app in that same frame. A wallet that left setup for later isn't ready to trade yet.
  val lastStage = remember { arrayOf(stage) }
  val finishedSetup =
    remember(stage) {
      (lastStage[0] == LaunchStage.ONBOARDING &&
          stage == LaunchStage.READY &&
          persisted?.profiles?.any { it.id == lastCompletedProfileId && it.onboardingComplete } ==
            true)
        .also { lastStage[0] = stage }
    }
  // A wallet waiting on its first deposit is checked again each time the app comes back, and when
  // its account changes, never more often than the gate allows.
  val setupGate: AccountSetupGate = koinInject()
  val setupPending =
    persisted?.profiles?.any { it.id == persisted?.activeProfileId && it.setupPending } == true
  LaunchedEffect(unlocked, foreground, setupPending, persisted?.activeProfileId) {
    if (!unlocked || !foreground || !setupPending) return@LaunchedEffect
    setupGate.refresh()
    accounts.snapshot
      .map { it.account to it.overview }
      .distinctUntilChanged()
      .collectLatest { setupGate.refresh(whenDue = true) }
  }
  Box(Modifier.fillMaxSize()) {
    var guestRoomInvite by remember { mutableStateOf<RoomInvite?>(null) }
    val onboardingInvite by
      (pendingRoomInvite?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
    LaunchedEffect(stage, onboardingInvite, venueId) {
      val invite = onboardingInvite
      val belongsElsewhere =
        invite?.venueId != null &&
          !invite.venueId.equals(venueId, ignoreCase = true) &&
          venues.any { it.descriptor.id.equals(invite.venueId, ignoreCase = true) }
      if (stage == LaunchStage.ONBOARDING && invite != null && !belongsElsewhere) {
        guestRoomInvite = invite
        onConsumeRoomInvite()
      } else if (stage == LaunchStage.READY && guestRoomInvite != null) {
        guestRoomInvite = null
      }
    }
    when (stage) {
      LaunchStage.ONBOARDING -> {
        val activeGuestInvite = guestRoomInvite
        if (activeGuestInvite != null) {
          val koinScope = currentKoinScope()
          val roomClient = remember(koinScope) { koinScope.getOrNull<TradeRoomClient>() }
          var guestMarketAddress by
            remember(activeGuestInvite.roomId) { mutableStateOf(activeGuestInvite.marketId) }
          LaunchedEffect(activeGuestInvite.roomId, networkAdopted) {
            if (networkAdopted) {
              runCatching { markets.refresh() }
              val meta =
                if (activeGuestInvite.marketId == null) {
                  runCatching { roomClient?.peekRoom(activeGuestInvite.roomId) }.getOrNull()
                } else null
              val rawMarketId = meta?.marketId ?: activeGuestInvite.marketId
              val resolved =
                resolveRoomMarketQuote(
                    markets.catalog.value.quotes,
                    rawMarketId,
                    meta?.marketSymbol,
                  )
                  ?.market
                  ?.id ?: rawMarketId ?: markets.catalog.value.quotes.firstOrNull()?.market?.id
              if (resolved != null) guestMarketAddress = resolved
            }
          }
          LaunchedEffect(activeRoom) {
            activeRoom.marketNavigationEvents.collect { (marketId, _) ->
              guestMarketAddress = marketId
            }
          }
          Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
              TradeRoute(
                marketAddress = guestMarketAddress,
                roomId = activeGuestInvite.roomId,
                isGuestMode = true,
                onBack = {
                  activeRoom.leaveRoom()
                  guestRoomInvite = null
                },
                onOpenSetup = {
                  activeRoom.leaveRoom()
                  guestRoomInvite = null
                },
              )
            }
          }
        } else {
          // A setup that was interrupted picks up where it stopped instead of starting a second
          // account.
          val unfinished = remember { resumedSetup(persisted) }
          OnboardingRoute(
            onCompleted = {},
            initialMode = unfinished?.let { RESUME },
            profileId = unfinished,
            onExplore = if (multiVenueStatus != null) onAllowBrowsing else null,
          )
        }
      }
      LaunchStage.READY -> {
        // The shell starts over only when a finished wallet or its account changes. A wallet still
        // being set up from inside the shell becomes active along the way, and must not reset it.
        val selectedAccount =
          persisted?.profiles?.firstOrNull { it.id == lastCompletedProfileId }?.selectedSubaccount
        // It starts over on the tab the person is on. An account chosen or opened from the Account
        // tab waits until they leave it, so the screen they're using isn't replaced under them.
        var shownWalletId by rememberSaveable { mutableStateOf(lastCompletedProfileId) }
        var shownTabIndex by rememberSaveable { mutableStateOf(MARKETS_TAB) }
        val currentTab = if (shownWalletId == lastCompletedProfileId) shownTabIndex else MARKETS_TAB
        val heldAccount = remember(lastCompletedProfileId) { mutableStateOf(selectedAccount) }
        val shellAccount = if (currentTab == ACCOUNT_TAB) heldAccount.value else selectedAccount
        SideEffect { heldAccount.value = shellAccount }
        val walletViewModelsHost: WalletViewModelsHost =
          viewModel(key = "wallet_view_models:$venueId") { WalletViewModelsHost() }
        val walletViewModels =
          remember(walletViewModelsHost, lastCompletedProfileId) {
            walletViewModelsHost.forProfile(lastCompletedProfileId)
          }
        CompositionLocalProvider(LocalWalletViewModels provides walletViewModels) {
          key(lastCompletedProfileId, shellAccount) {
            savedScreens.SaveableStateProvider(
              "shell:$venueId:$lastCompletedProfileId:$shellAccount",
            ) {
              FlareShell(
                host = host,
                venueId = venueId,
                venues = venues,
                venueSummaries = venueSummaries,
                startTab = currentTab,
                accountChanged = shellAccount != selectedAccount,
                pendingRoomInvite = pendingRoomInvite,
                onConsumeRoomInvite = onConsumeRoomInvite,
                onTabShown = { tab ->
                  shownWalletId = lastCompletedProfileId
                  shownTabIndex = tab
                },
              )
            }
          }
        }
      }
      LaunchStage.LOADING,
      LaunchStage.LOCKED -> Unit
    }
    LaunchCurtain(
      stage = stage,
      finishedSetup = finishedSetup,
      locked = unlockError != null,
      onUnlock = { retry++ },
      skipInitialCurtain = skipInitialCurtain,
    )
  }
}

/**
 * View models that outlive a trading-account switch; cleared once the wallet changes or finishes.
 */
private class WalletViewModels : ViewModelStoreOwner {
  override val viewModelStore = ViewModelStore()
}

private class WalletViewModelsHost : ViewModel() {
  private var currentProfileId: String? = null
  private val storeOwner = WalletViewModels()

  fun forProfile(profileId: String?): ViewModelStoreOwner {
    if (currentProfileId != null && currentProfileId != profileId) {
      storeOwner.viewModelStore.clear()
    }
    currentProfileId = profileId
    return storeOwner
  }

  override fun onCleared() {
    storeOwner.viewModelStore.clear()
  }
}

/**
 * The splash, held over the app until it can be used. It looks exactly like the system's launch
 * splash, so the app takes over without a visible seam. When the account unlocks, the mark ignites
 * and the curtain lifts off the app already drawn beneath it. Onboarding takes the mark over at the
 * same spot, so there the curtain simply goes, and when setup finishes it returns: the mark lights
 * up in full, once, before the app is revealed. If the unlock is dismissed, the mark stays where it
 * is and the way back in appears beneath it.
 */
@Composable
private fun LaunchCurtain(
  stage: LaunchStage,
  finishedSetup: Boolean,
  locked: Boolean,
  onUnlock: () -> Unit,
  skipInitialCurtain: Boolean = false,
) {
  val reduceMotion = rememberReducedMotion()
  val haptics = LocalHapticFeedback.current
  val ignition = rememberFlareIgnition()
  var covering by rememberSaveable { mutableStateOf(!skipInitialCurtain) }
  var celebrated by rememberSaveable { mutableStateOf(false) }
  val opacity = remember { Animatable(if (covering) 1f else 0f) }
  val celebrating = finishedSetup && !celebrated
  LaunchedEffect(stage, celebrating, skipInitialCurtain) {
    when (stage) {
      LaunchStage.LOADING -> {
        if (!skipInitialCurtain) {
          ignition.snapTo(0f)
          opacity.snapTo(1f)
          covering = true
        }
      }
      LaunchStage.LOCKED -> {
        ignition.snapTo(0f)
        opacity.snapTo(1f)
        covering = true
      }
      LaunchStage.ONBOARDING -> {
        ignition.snapTo(0f)
        opacity.snapTo(1f)
        covering = false
      }
      LaunchStage.READY -> {
        if (celebrating) {
          coroutineScope {
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            launch { ignition.ignite(reduceMotion, rest = 1f) }
            delay(if (reduceMotion) 700 else 1_500)
            opacity.animateTo(0f, tween(if (reduceMotion) 120 else 320, easing = LinearEasing))
          }
          celebrated = true
          covering = false
          return@LaunchedEffect
        }
        if (!covering) return@LaunchedEffect
        coroutineScope {
          launch {
            ignition.ignite(reduceMotion, rest = 1f, staggerMs = 50, flareMs = 150, settleMs = 300)
          }
          // The curtain starts lifting as the last bar flares, so unlocking never waits on the
          // light.
          delay(if (reduceMotion) 0 else 200)
          opacity.animateTo(0f, tween(if (reduceMotion) 120 else 240, easing = LinearEasing))
        }
        covering = false
      }
    }
  }
  if (!covering && !celebrating) return
  Box(Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value }) {
    FlareSplashScreen(glow = ignition::level)
    AnimatedVisibility(
      visible = celebrating,
      modifier = Modifier.align(Alignment.Center).padding(top = SplashMarkSize + 88.dp),
      enter =
        fadeIn(tween(400, delayMillis = 350)) +
          slideInVertically(tween(500, 350, FastOutSlowInEasing)) { it / 2 },
      exit = fadeOut(tween(120)),
    ) {
      Text("You’re ready to trade.", style = MaterialTheme.typography.titleMedium)
    }
    AnimatedVisibility(
      visible = stage == LaunchStage.LOCKED && locked,
      modifier = Modifier.align(Alignment.BottomCenter),
      enter =
        fadeIn(tween(220)) + slideInVertically(tween(320, easing = FastOutSlowInEasing)) { it / 6 },
      exit = fadeOut(tween(120)),
    ) {
      Column(
        Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text("Flare is locked", style = MaterialTheme.typography.titleLarge)
        Text(
          "Confirm it’s you to open your account.",
          Modifier.padding(top = 8.dp),
          style = MaterialTheme.typography.bodyMedium,
          color = FlareColors.TextSecondary,
        )
        FlareButton("Unlock", onUnlock, Modifier.fillMaxWidth().padding(top = 28.dp))
      }
    }
  }
}
