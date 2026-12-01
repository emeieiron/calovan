package xyz.mcxross.flare

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.room3.RoomDatabase
import coil3.compose.setSingletonImageLoaderFactory
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.core.FlareRuntimeConfig
import xyz.mcxross.flare.data.AccountRepository
import xyz.mcxross.flare.data.AccountSetupGate
import xyz.mcxross.flare.data.CredentialParser
import xyz.mcxross.flare.data.MarketsRepository
import xyz.mcxross.flare.data.PriceAlertMonitor
import xyz.mcxross.flare.data.SetupNeed
import xyz.mcxross.flare.data.TradingRepository
import xyz.mcxross.flare.data.WalletProfile
import xyz.mcxross.flare.data.WalletRepository
import xyz.mcxross.flare.design.FlareBottomNavigation
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareNavigationItem
import xyz.mcxross.flare.design.FlareSplashScreen
import xyz.mcxross.flare.design.FlareTheme
import xyz.mcxross.flare.design.LocalFinishSetup
import xyz.mcxross.flare.design.LocalTransactionExplorer
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.LocalVenueSwitcher
import xyz.mcxross.flare.design.SplashMarkSize
import xyz.mcxross.flare.design.TransactionExplorer
import xyz.mcxross.flare.design.VenueSwitcherSheet
import xyz.mcxross.flare.design.VenueSwitcherState
import xyz.mcxross.flare.design.createVerifiedImageLoader
import xyz.mcxross.flare.design.pagePopEnter
import xyz.mcxross.flare.design.pagePopExit
import xyz.mcxross.flare.design.pagePredictivePopEnter
import xyz.mcxross.flare.design.pagePredictivePopExit
import xyz.mcxross.flare.design.pagePushEnter
import xyz.mcxross.flare.design.pagePushExit
import xyz.mcxross.flare.design.rememberFlareIgnition
import xyz.mcxross.flare.design.rememberReducedMotion
import xyz.mcxross.flare.di.FlareAppHost
import xyz.mcxross.flare.di.MultiVenueProfileStatus
import xyz.mcxross.flare.di.VenueContainer
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.feature.auto.AutoTradingRuntime
import xyz.mcxross.flare.feature.markets.MarketsRoute
import xyz.mcxross.flare.feature.onboarding.LocalCredentialParser
import xyz.mcxross.flare.feature.onboarding.OnboardingRoute
import xyz.mcxross.flare.feature.onboarding.RESUME
import xyz.mcxross.flare.feature.onboarding.SETUP
import xyz.mcxross.flare.feature.orders.OrdersRoute
import xyz.mcxross.flare.feature.portfolio.PortfolioRoute
import xyz.mcxross.flare.feature.portfolio.PositionRoute
import xyz.mcxross.flare.feature.predictions.PredictionDetailRoute
import xyz.mcxross.flare.feature.settings.AccountRoute
import xyz.mcxross.flare.feature.settings.LocalWalletViewModels
import xyz.mcxross.flare.feature.settings.SettingsRoute
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.FloatingActiveRoomPill
import xyz.mcxross.flare.feature.trade.RoomInvite
import xyz.mcxross.flare.feature.trade.RoomVoiceCommand
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.TradeRoute
import xyz.mcxross.flare.feature.trade.rememberRoomVoiceController
import xyz.mcxross.flare.feature.trade.resolveRoomMarketQuote
import xyz.mcxross.flare.security.JevCredentials
import xyz.mcxross.flare.security.VaultPrompt
import xyz.mcxross.flare.security.VenueWalletVault
import xyz.mcxross.flare.security.WalletSecretSlot
import xyz.mcxross.flare.security.WalletVault
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.store.FlareDatabase
import xyz.mcxross.flare.store.VenueStorage
import xyz.mcxross.flare.store.VenueStorageNamespace
import xyz.mcxross.flare.store.VenueStorageProvider
import xyz.mcxross.flare.store.adoptNetwork
import xyz.mcxross.flare.store.setupPending
import xyz.mcxross.flare.venue.Venue

/** Reconnection is automatic and unobtrusive: quick at first, then patient. */
private const val RECONNECT_BASE_DELAY_MS = 2_000L
private const val RECONNECT_MAX_DELAY_MS = 30_000L

@Serializable data object PortfolioDestination

@Serializable data object MarketsDestination

@Serializable
data class TradeDestination(val marketAddress: String? = null, val roomId: String? = null)

@Serializable
data class PredictionDetailDestination(val eventId: String, val marketId: String? = null)

@Serializable data class PositionDestination(val market: String)

@Serializable data object OrdersDestination

@Serializable data object AccountDestination

@Serializable data object SettingsDestination

@Serializable
data class AccountSetupDestination(val mode: String = "CREATE", val profileId: String? = null)

internal val LocalExternallyHostedForeground = staticCompositionLocalOf { false }

/**
 * Flare on top of [venue], the exchange this build trades on. Each platform shell passes the venue
 * its build links: an Android flavor's `VenueEntry`, or an iOS umbrella's `MainViewController`.
 */
@Composable
fun App(
  venue: Venue,
  databaseBuilder: RoomDatabase.Builder<FlareDatabase>,
  preferences: DataStore<Preferences>,
  walletVault: WalletVault,
) {
  val storage =
    remember(databaseBuilder, preferences) {
      VenueStorage(databaseBuilder, preferences, VenueStorageNamespace.LegacySingleVenue)
    }
  App(
    venues = listOf(venue),
    activeVenueId = venue.descriptor.id,
    storageProvider = VenueStorageProvider { _, _ -> storage },
    walletVault = walletVault,
    namespaceForVenue = { VenueStorageNamespace.LegacySingleVenue },
  )
}

/**
 * Multi-venue Flare host: each [Venue] runs inside its own isolated Koin container and
 * [VenueStorageNamespace] while sharing process-wide HTTP clients and [walletVault].
 */
@Composable
fun App(
  venues: List<Venue>,
  activeVenueId: String,
  storageProvider: VenueStorageProvider,
  walletVault: WalletVault,
  namespaceForVenue: (Venue) -> VenueStorageNamespace = {
    VenueStorageNamespace.Namespaced(it.descriptor.id)
  },
) {
  val host =
    remember(walletVault, storageProvider, namespaceForVenue) {
      FlareAppHost(walletVault, storageProvider, namespaceForVenue)
    }
  DisposableEffect(host) { onDispose { host.close() } }
  App(host = host, venues = venues, activeVenueId = activeVenueId)
}

/** Process-hosted single-venue entry point used by platform shells. */
@Composable
fun App(
  host: FlareAppHost,
  venue: Venue,
  isForeground: StateFlow<Boolean>? = null,
  configureImageLoader: Boolean = true,
  pendingRoomInvite: StateFlow<RoomInvite?>? = null,
  onConsumeRoomInvite: () -> Unit = {},
) {
  App(
    host = host,
    venues = listOf(venue),
    activeVenueId = venue.descriptor.id,
    isForeground = isForeground,
    configureImageLoader = configureImageLoader,
    pendingRoomInvite = pendingRoomInvite,
    onConsumeRoomInvite = onConsumeRoomInvite,
  )
}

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
  isForeground: StateFlow<Boolean>? = null,
  configureImageLoader: Boolean = true,
  pendingRoomInvite: StateFlow<RoomInvite?>? = null,
  onConsumeRoomInvite: () -> Unit = {},
) {
  require(venues.isNotEmpty()) { "At least one venue is required" }
  val activeVenue =
    venues.firstOrNull { it.descriptor.id.equals(activeVenueId, ignoreCase = true) } ?: venues.first()
  val container = remember(host, activeVenue.descriptor.id) { host.containerFor(activeVenue) }
  var showVenueSwitcher by rememberSaveable { mutableStateOf(false) }
  var initialLaunchSettled by rememberSaveable { mutableStateOf(false) }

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
  val venueSwitcherState =
    remember(activeVenue.descriptor.id, activeVenue.descriptor.displayName, resolvedSummaries) {
      VenueSwitcherState(
        activeVenueId = activeVenue.descriptor.id,
        activeVenueName = activeVenue.descriptor.displayName,
        summaries = resolvedSummaries,
        onOpenSheet = { showVenueSwitcher = true },
      )
    }

  FlareTheme {
    Box(Modifier.fillMaxSize()) {
      key(activeVenue.descriptor.id) {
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
            LocalVenueSwitcher provides venueSwitcherState,
            LocalCredentialParser provides koinInject<CredentialParser>(),
            LocalExternallyHostedForeground provides (isForeground != null),
          ) {
            FlareAppFlow(
              host = host,
              container = container,
              activeVenue = activeVenue,
              venues = venues,
              multiVenueStatus = multiVenueStatus,
              browsingAllowed = browsingAllowed,
              onAllowBrowsing = onAllowBrowsing,
              skipInitialCurtain = initialLaunchSettled,
              onInitialLaunchSettled = { initialLaunchSettled = true },
              externalForeground = isForeground,
              pendingRoomInvite = pendingRoomInvite,
              onConsumeRoomInvite = onConsumeRoomInvite,
            )
          }
        }
      }
      if (showVenueSwitcher && resolvedSummaries.size > 1) {
        VenueSwitcherSheet(
          activeVenueId = activeVenue.descriptor.id,
          summaries = resolvedSummaries,
          onSelectVenue = onSelectVenue,
          onDismiss = { showVenueSwitcher = false },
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
  // Quotes also serve Portfolio and Trade, so their feed belongs to the foreground visit.
  LaunchedEffect(markets, foreground, networkAdopted) {
    if (foreground && networkAdopted) markets.connectLive()
  }
  LaunchedEffect(priceAlertMonitor, foreground, networkAdopted) {
    if (foreground && networkAdopted && priceAlertMonitor != null) {
      priceAlertMonitor.observe()
    }
  }
  val trading: TradingRepository = koinInject()
  val wallets: WalletRepository = koinInject()
  val activeRoom: ActiveRoomController = koinInject()
  val activeRoomState by activeRoom.room.collectAsStateWithLifecycle()
  val voiceController = rememberRoomVoiceController()
  xyz.mcxross.flare.feature.trade.RoomAudioBackgroundEffect(activeRoomState)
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
                venueId = venueId,
                venues = venues,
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

private const val MARKETS_TAB = 0
private const val ACCOUNT_TAB = 3

private fun tabRoute(index: Int): Any =
  when (index) {
    MARKETS_TAB -> MarketsDestination
    1 -> PortfolioDestination
    2 -> OrdersDestination
    else -> AccountDestination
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
  LaunchedEffect(stage, celebrating) {
    when (stage) {
      LaunchStage.LOADING,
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

@Composable
private fun FlareShell(
  venueId: String,
  venues: List<Venue>,
  startTab: Int,
  accountChanged: Boolean,
  pendingRoomInvite: StateFlow<RoomInvite?>?,
  onConsumeRoomInvite: () -> Unit,
  onTabShown: (Int) -> Unit,
) {
  // Fixed for this shell: a changed start would replace the navigation graph under it.
  val firstTab = remember { startTab }
  val navController = rememberNavController()
  val koinScope = currentKoinScope()
  val roomClient = remember(koinScope) { koinScope.getOrNull<TradeRoomClient>() }
  val markets: MarketsRepository = koinInject()
  val activeRoomController: ActiveRoomController = koinInject()
  val currentRoom by activeRoomController.room.collectAsStateWithLifecycle()
  val incomingInvite by
    (pendingRoomInvite?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
  LaunchedEffect(incomingInvite, venueId) {
    val invite = incomingInvite ?: return@LaunchedEffect
    if (
      invite.venueId != null &&
        !invite.venueId.equals(venueId, ignoreCase = true) &&
        venues.any { it.descriptor.id.equals(invite.venueId, ignoreCase = true) }
    ) {
      return@LaunchedEffect
    }
    val meta =
      if (invite.marketId == null) runCatching { roomClient?.peekRoom(invite.roomId) }.getOrNull()
      else null
    val metaVenue = meta?.venue
    if (
      metaVenue != null &&
        !metaVenue.equals(venueId, ignoreCase = true) &&
        venues.any { it.descriptor.id.equals(metaVenue, ignoreCase = true) }
    ) {
      return@LaunchedEffect
    }
    val rawMarketId = meta?.marketId ?: invite.marketId
    val resolvedMarketId =
      resolveRoomMarketQuote(
          markets.catalog.value.quotes,
          rawMarketId,
          meta?.marketSymbol,
        )
        ?.market
        ?.id ?: rawMarketId
    navController.navigate(TradeDestination(resolvedMarketId, invite.roomId)) {
      launchSingleTop = true
    }
    onConsumeRoomInvite()
  }
  val backStack by navController.currentBackStackEntryAsState()
  val destination = backStack?.destination
  val currentTradeDest =
    if (destination?.hasRoute<TradeDestination>() == true) {
      runCatching { backStack?.toRoute<TradeDestination>() }.getOrNull()
    } else null
  LaunchedEffect(activeRoomController, navController) {
    activeRoomController.marketNavigationEvents.collect { (marketId, roomId) ->
      if (navController.currentDestination?.hasRoute<TradeDestination>() == true) {
        navController.navigate(TradeDestination(marketId, roomId)) { launchSingleTop = true }
      }
    }
  }
  val isDetailDestination = destination?.isDetailPage() == true
  val selectedIndex =
    when {
      destination == null -> firstTab
      destination.hasRoute<PortfolioDestination>() -> 1
      destination.hasRoute<OrdersDestination>() -> 2
      destination.hasRoute<AccountDestination>() ||
        destination.hasRoute<SettingsDestination>() ||
        destination.hasRoute<AccountSetupDestination>() -> ACCOUNT_TAB
      else -> MARKETS_TAB
    }
  val navigationItems = remember {
    listOf(
      FlareNavigationItem("Markets", FlareIcons.Markets, FlareIcons.MarketsFilled),
      FlareNavigationItem("Portfolio", FlareIcons.Portfolio, FlareIcons.PortfolioFilled),
      FlareNavigationItem("Activity", FlareIcons.Activity, FlareIcons.ActivityFilled),
      FlareNavigationItem("Account", FlareIcons.Account, FlareIcons.AccountFilled),
    )
  }

  /**
   * Every move to a tab goes through here, including links from inside a screen. A plain navigate
   * would stack the tab on top of Markets, and the next tap on Markets would save that stack as
   * Markets' own state and restore it straight back.
   */
  fun navigateTo(index: Int) {
    // The trading account changed on the Account tab: leaving it starts the shell over there.
    if (accountChanged && index != ACCOUNT_TAB) return onTabShown(index)
    navController.navigate(tabRoute(index)) {
      popUpTo(navController.graph.startDestinationId) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  LaunchedEffect(selectedIndex, destination != null) {
    if (destination != null) onTabShown(selectedIndex)
  }

  // A tap on the tab already shown takes it back to its first page.
  val tabReselections = remember { MutableSharedFlow<Int>(extraBufferCapacity = 1) }
  fun reselectionsOf(index: Int): Flow<Unit> = tabReselections.filter { it == index }.map {}

  fun onTabSelected(index: Int) {
    if (index != selectedIndex) return navigateTo(index)
    navController.popBackStack(tabRoute(index), inclusive = false)
    tabReselections.tryEmit(index)
  }

  val preferences: AppPreferences = koinInject()
  val activeProfileIdFlow =
    remember(preferences) {
      preferences.values
        .map { prefs -> prefs.profiles.firstOrNull { it.id == prefs.activeProfileId }?.id }
        .distinctUntilChanged()
    }
  val activeProfileId by
    activeProfileIdFlow.collectAsStateWithLifecycle(
      initialValue =
        preferences.latestValues?.let { prefs ->
          prefs.profiles.firstOrNull { it.id == prefs.activeProfileId }?.id
        },
    )
  val onOpenSetup = {
    if (activeProfileId == null) {
      navController.navigate(AccountSetupDestination(SETUP)) { launchSingleTop = true }
    } else {
      navigateTo(ACCOUNT_TAB)
    }
  }
  var receiveRequested by remember { mutableStateOf(false) }
  var depositToTradingRequested by remember { mutableStateOf(false) }
  val currentFinishSetup =
    rememberUpdatedState<(SetupNeed) -> Unit> { need ->
      when (need) {
        SetupNeed.FUNDS -> {
          receiveRequested = true
          navigateTo(3)
        }
        SetupNeed.TRADING ->
          activeProfileId?.let {
            navController.navigate(AccountSetupDestination("CONTINUE", it))
          }
      }
    }
  val finishSetup: (SetupNeed) -> Unit = remember { { need -> currentFinishSetup.value(need) } }

  CompositionLocalProvider(LocalFinishSetup provides finishSetup) {
    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      bottomBar = {
        if (!isDetailDestination)
          FlareBottomNavigation(
            items = navigationItems,
            selectedIndex = selectedIndex,
            onSelected = ::onTabSelected,
            modifier = Modifier.navigationBarsPadding(),
          )
      },
    ) { contentPadding ->
      // No background of its own: the scaffold paints the same black beneath, and each detail page
      // paints
      // its own as it slides over, so another full-screen layer here would only be overdraw.
      Box(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding)) {
        NavHost(
          navController = navController,
          startDestination = tabRoute(firstTab),
          modifier = Modifier.fillMaxSize().clipToBounds(),
          enterTransition = {
            if (targetState.destination.isDetailPage()) pagePushEnter() else EnterTransition.None
          },
          exitTransition = {
            if (targetState.destination.isDetailPage()) pagePushExit() else ExitTransition.None
          },
          popEnterTransition = {
            if (initialState.destination.isDetailPage()) pagePopEnter() else EnterTransition.None
          },
          popExitTransition = {
            if (initialState.destination.isDetailPage()) pagePopExit() else ExitTransition.None
          },
          predictivePopEnterTransition = { edge ->
            if (initialState.destination.isDetailPage()) pagePredictivePopEnter(edge)
            else EnterTransition.None
          },
          predictivePopExitTransition = { edge ->
            if (initialState.destination.isDetailPage()) pagePredictivePopExit(edge)
            else ExitTransition.None
          },
          sizeTransform = { null },
        ) {
          composable<PortfolioDestination> {
            PortfolioRoute(
              onOpenSetup = onOpenSetup,
              reselections = remember { reselectionsOf(1) },
              onMarketClick = { marketAddress ->
                navController.navigate(TradeDestination(marketAddress)) { launchSingleTop = true }
              },
              onPositionClick = { market ->
                navController.navigate(PositionDestination(market)) { launchSingleTop = true }
              },
              onPredictionClick = { eventId, marketId ->
                navController.navigate(PredictionDetailDestination(eventId, marketId)) {
                  launchSingleTop = true
                }
              },
              openDeposit = depositToTradingRequested,
              onDepositOpened = { depositToTradingRequested = false },
            )
          }
          composable<PositionDestination> { backStackEntry ->
            // Shares the portfolio's view model, so the list and the position never disagree.
            val portfolioEntry =
              remember(backStackEntry) { navController.getBackStackEntry<PortfolioDestination>() }
            PositionRoute(
              market = backStackEntry.toRoute<PositionDestination>().market,
              onBack = { navController.popBackStack() },
              viewModel = koinViewModel(viewModelStoreOwner = portfolioEntry),
            )
          }
          composable<MarketsDestination> {
            MarketsRoute(
              reselections = remember { reselectionsOf(0) },
              onMarketClick = { marketAddress ->
                navController.navigate(TradeDestination(marketAddress)) { launchSingleTop = true }
              },
              onPredictionClick = { eventId, marketId ->
                navController.navigate(PredictionDetailDestination(eventId, marketId)) {
                  launchSingleTop = true
                }
              },
              onJoinRoom = { marketAddress, roomId ->
                navController.navigate(TradeDestination(marketAddress, roomId)) {
                  launchSingleTop = true
                }
              },
            )
          }
          composable<PredictionDetailDestination> { backStackEntry ->
            val dest = backStackEntry.toRoute<PredictionDetailDestination>()
            PredictionDetailRoute(
              eventId = dest.eventId,
              marketId = dest.marketId,
              onBack = { navController.popBackStack() },
              onOpenSetup = onOpenSetup,
            )
          }
          composable<TradeDestination> { backStackEntry ->
            val dest = backStackEntry.toRoute<TradeDestination>()
            TradeRoute(
              onOpenActivity = {
                // The finished order isn't kept: returning to Markets shows the list, not the
                // receipt.
                navController.popBackStack()
                navigateTo(2)
              },
              marketAddress = dest.marketAddress,
              roomId = dest.roomId,
              onBack = { navController.popBackStack() },
              onOpenSetup = onOpenSetup,
            )
          }
          composable<OrdersDestination> { OrdersRoute(onOpenSetup) }
          composable<AccountDestination> {
            AccountRoute(
              onOpenSettings = { navController.navigate(SettingsDestination) },
              onCreateAccount = { navController.navigate(AccountSetupDestination("CREATE")) },
              onImportAccount = { navController.navigate(AccountSetupDestination("IMPORT")) },
              onContinueSetup = { id ->
                navController.navigate(AccountSetupDestination("CONTINUE", id))
              },
              onSetupWallet = {
                navController.navigate(AccountSetupDestination(SETUP)) { launchSingleTop = true }
              },
              onDepositToTradingAccount = {
                depositToTradingRequested = true
                navigateTo(1)
              },
              openReceive = receiveRequested,
              onReceiveOpened = { receiveRequested = false },
            )
          }
          composable<SettingsDestination> {
            SettingsRoute(
              onBack = { navController.popBackStack() },
            )
          }
          composable<AccountSetupDestination> { backStackEntry ->
            val setup = backStackEntry.toRoute<AccountSetupDestination>()
            OnboardingRoute(
              initialMode = setup.mode,
              profileId = setup.profileId,
              onCompleted = { navController.popBackStack() },
              onBack = { navController.popBackStack() },
            )
          }
        }
        val roomForPill = currentRoom
        val viewingActiveRoomMarket =
          currentTradeDest != null &&
            roomForPill != null &&
            (currentTradeDest.roomId == roomForPill.roomId ||
              currentTradeDest.marketAddress == null ||
              currentTradeDest.marketAddress == roomForPill.marketId)
        if (roomForPill != null && !viewingActiveRoomMarket) {
          FloatingActiveRoomPill(
            room = roomForPill,
            onToggleMic = { activeRoomController.toggleMic() },
            onClick = {
              navController.navigate(TradeDestination(roomForPill.marketId, roomForPill.roomId)) {
                launchSingleTop = true
              }
            },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
          )
        }
      }
    }
  }
}

private fun NavDestination.isDetailPage(): Boolean =
  hasRoute<TradeDestination>() ||
    hasRoute<PredictionDetailDestination>() ||
    hasRoute<PositionDestination>() ||
    hasRoute<SettingsDestination>() ||
    hasRoute<AccountSetupDestination>()
