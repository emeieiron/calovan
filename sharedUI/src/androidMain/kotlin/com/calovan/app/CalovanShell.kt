package com.calovan.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.data.AccountRepository
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.CredentialParser
import com.calovan.app.data.MarketsRepository
import com.calovan.app.data.PredictionsRepository
import com.calovan.app.data.SetupNeed
import com.calovan.app.data.UnifiedMarketsRepositoryAdapter
import com.calovan.app.data.unifiedMarketsVenueDescriptor
import com.calovan.app.design.CalovanBottomBarHeight
import com.calovan.app.design.CalovanBottomNavigation
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanNavigationItem
import com.calovan.app.design.LocalFinishSetup
import com.calovan.app.design.LocalTransactionExplorer
import com.calovan.app.design.LocalVenue
import com.calovan.app.design.TransactionExplorer
import com.calovan.app.design.compactPortfolioBalance
import com.calovan.app.di.CalovanAppHost
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.di.VenueSummary
import com.calovan.app.feature.markets.MarketsRoute
import com.calovan.app.feature.markets.MarketsViewModel
import com.calovan.app.feature.onboarding.CONTINUE
import com.calovan.app.feature.onboarding.LocalCredentialParser
import com.calovan.app.feature.onboarding.OnboardingRoute
import com.calovan.app.feature.onboarding.SETUP
import com.calovan.app.feature.orders.UnifiedOrdersScreen
import com.calovan.app.feature.orders.UnifiedOrdersViewModel
import com.calovan.app.feature.portfolio.PositionRoute
import com.calovan.app.feature.portfolio.UnifiedPortfolioScreen
import com.calovan.app.feature.portfolio.UnifiedPortfolioViewModel
import com.calovan.app.feature.predictions.PredictionBetTarget
import com.calovan.app.feature.predictions.PredictionDetailRoute
import com.calovan.app.feature.predictions.PredictionQuickBetSheet
import com.calovan.app.feature.settings.ActiveVenueCustodySheet
import com.calovan.app.feature.settings.MultiVenueAccountScreen
import com.calovan.app.feature.settings.SettingsRoute
import com.calovan.app.feature.settings.UnifiedSettingsViewModel
import com.calovan.app.feature.settings.VenueCustodySheetKind
import com.calovan.app.feature.settings.VenueFundingSheetHost
import com.calovan.app.feature.settings.VenueReceiveSheet
import com.calovan.app.feature.settings.VenueWithdrawSheetHost
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.feature.trade.FloatingActiveRoomPill
import com.calovan.app.feature.trade.IntentTradeSheetHost
import com.calovan.app.feature.trade.IntentTradeTarget
import com.calovan.app.feature.trade.RoomInvite
import com.calovan.app.feature.trade.TradeRoomClient
import com.calovan.app.feature.trade.TradeRoute
import com.calovan.app.feature.trade.TradeVenueResolver
import com.calovan.app.feature.trade.matchesRoomTarget
import com.calovan.app.feature.trade.parseRoomInvite
import com.calovan.app.feature.trade.resolveRoomMarketQuote
import com.calovan.app.store.AppPreferences
import com.calovan.app.store.DEFAULT_ENABLED_VENUE_IDS
import com.calovan.app.venue.Venue
import com.calovan.app.venue.model.MarketKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.compose.KoinIsolatedContext
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

internal const val MARKETS_TAB = 0
internal const val ACCOUNT_TAB = 3

internal fun tabRoute(index: Int): Any =
  when (index) {
    MARKETS_TAB -> MarketsDestination
    1 -> PortfolioDestination
    2 -> OrdersDestination
    else -> AccountDestination
  }

@Composable
internal fun CalovanShell(
  host: CalovanAppHost,
  venueId: String,
  venues: List<Venue>,
  venueSummaries: List<VenueSummary>,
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
  val assetCatalog: AssetCatalogRepository = koinInject()
  val activeRoomController: ActiveRoomController = koinInject()
  val currentRoom by activeRoomController.room.collectAsStateWithLifecycle()
  val shellScope = rememberCoroutineScope()
  var liveTradeTarget by remember { mutableStateOf<Pair<String, String?>?>(null) }
  val venueSnapshots by
    remember(host) { host.observeVenueAccountSnapshots(venues) }
      .collectAsStateWithLifecycle(initialValue = emptyMap())
  val unifiedMarketsAdapter =
    remember(host) { UnifiedMarketsRepositoryAdapter(host.unifiedMarketsRepository) }
  DisposableEffect(unifiedMarketsAdapter) { onDispose { unifiedMarketsAdapter.close() } }
  val unifiedMarketsViewModel: MarketsViewModel =
    viewModel(key = "unified_markets") {
      val jupiterPredictions =
        venues
          .firstOrNull { it.descriptor.capabilities.predictions }
          ?.let { host.peekContainer(it).koinApplication.koin.getOrNull<PredictionsRepository>() }
      MarketsViewModel(
        repository = unifiedMarketsAdapter,
        assetCatalog = assetCatalog,
        venue = unifiedMarketsVenueDescriptor(venues.map { it.descriptor }),
        predictions = jupiterPredictions,
      )
    }
  val unifiedPortfolioViewModel: UnifiedPortfolioViewModel =
    viewModel(key = "unified_portfolio") { UnifiedPortfolioViewModel(host) }
  val unifiedOrdersViewModel: UnifiedOrdersViewModel =
    viewModel(key = "unified_orders") { UnifiedOrdersViewModel(host) }
  val unifiedSettingsViewModel: UnifiedSettingsViewModel =
    viewModel(key = "unified_settings") { UnifiedSettingsViewModel(host) }
  val unifiedSettingsState by unifiedSettingsViewModel.uiState.collectAsStateWithLifecycle()

  fun navigateToCanonicalTrade(
    canonicalIdOrMarketId: String?,
    preferredVenueId: String? = null,
    roomId: String? = null,
  ) {
    navigateToTradeTarget(
      navController,
      host,
      venueId,
      venueSummaries,
      venueSnapshots,
      unifiedSettingsState,
      canonicalIdOrMarketId,
      preferredVenueId,
      roomId,
    )
  }
  val incomingInvite by
    (pendingRoomInvite?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) })
  LaunchedEffect(incomingInvite, venueId) {
    val invite = incomingInvite ?: return@LaunchedEffect
    // Returning via a Live Update deep link while already in this room avoids stacking a duplicate
    // Trade route or re-peeking the room over the network.
    val currentActiveRoom = activeRoomController.room.value
    if (
      currentActiveRoom != null && currentActiveRoom.roomId.equals(invite.roomId, ignoreCase = true)
    ) {
      val onActiveRoomTrade =
        navController.currentBackStackEntry?.let { entry ->
          if (entry.destination.hasRoute<TradeDestination>()) {
            val dest = runCatching { entry.toRoute<TradeDestination>() }.getOrNull()
            val shownMarket = liveTradeTarget?.second ?: dest?.marketAddress
            matchesRoomTarget(currentActiveRoom, shownMarket) ||
              (liveTradeTarget == null &&
                dest?.roomId?.equals(currentActiveRoom.roomId, ignoreCase = true) == true)
          } else {
            false
          }
        } == true
      if (!onActiveRoomTrade) {
        navigateToCanonicalTrade(
          canonicalIdOrMarketId = currentActiveRoom.marketId ?: currentActiveRoom.marketSymbol,
          preferredVenueId =
            currentActiveRoom.activeVenueId ?: currentActiveRoom.hostVenueId ?: venueId,
          roomId = currentActiveRoom.roomId,
        )
      }
      onConsumeRoomInvite()
      return@LaunchedEffect
    }
    val meta =
      if (invite.marketId == null || invite.venueId == null) {
        runSuspendCatching { roomClient?.peekRoom(invite.roomId) ?: host.peekRoom(invite.roomId) }
          .getOrNull()
      } else {
        null
      }
    val targetVenueId = invite.venueId ?: meta?.venue
    val rawMarketId = meta?.marketId ?: invite.marketId ?: meta?.marketSymbol
    val resolvedMarketId =
      if (targetVenueId == null || targetVenueId.equals(venueId, ignoreCase = true)) {
        resolveRoomMarketQuote(markets.catalog.value.quotes, rawMarketId, meta?.marketSymbol)
          ?.market
          ?.id ?: rawMarketId
      } else {
        rawMarketId
      }
    navigateToCanonicalTrade(
      canonicalIdOrMarketId = resolvedMarketId,
      preferredVenueId = targetVenueId,
      roomId = invite.roomId,
    )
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
        val targetVenueId =
          activeRoomController.room.value?.activeVenueId
            ?: liveTradeTarget?.first
            ?: currentTradeDest?.venueId
            ?: venueId
        navigateToCanonicalTrade(
          canonicalIdOrMarketId = marketId,
          preferredVenueId = targetVenueId,
          roomId = roomId,
        )
      }
    }
  }
  val combinedAccountValue by
    remember(host, venues) { host.observeCombinedAccountValue(venues) }
      .collectAsStateWithLifecycle(initialValue = null)
  var tradeFlash by remember { mutableStateOf<Pair<Int, Double>?>(null) }
  LaunchedEffect(tradeFlash) {
    if (tradeFlash != null) {
      delay(1_800L)
      tradeFlash = null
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
  val portfolioLabel = combinedAccountValue?.let(::compactPortfolioBalance) ?: "Portfolio"
  val navigationItems =
    remember(portfolioLabel, combinedAccountValue != null, tradeFlash) {
      listOf(
        CalovanNavigationItem("Markets", CalovanIcons.Markets, CalovanIcons.MarketsFilled),
        CalovanNavigationItem(
          label = portfolioLabel,
          icon = CalovanIcons.Briefcase,
          selectedIcon = CalovanIcons.BriefcaseFilled,
          highlightLabel = tradeFlash?.let { "+${compactPortfolioBalance(it.second)}" },
          contentDescription =
            if (combinedAccountValue != null) "Portfolio, $portfolioLabel" else "Portfolio",
        ),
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
  fun activeProfileIdForVenue(targetVenueId: String): String? {
    val target = host.venueById(targetVenueId) ?: return null
    val prefs = host.peekContainer(target).koinApplication.koin.getOrNull<AppPreferences>()
    val values = prefs?.latestValues ?: return null
    return values.profiles.firstOrNull { it.id == values.activeProfileId }?.id
      ?: values.profiles.firstOrNull()?.id
  }

  var activeVenueSheet by remember { mutableStateOf<ActiveVenueCustodySheet?>(null) }
  var predictionBetTarget by remember { mutableStateOf<PredictionBetTarget?>(null) }
  var intentTradeTarget by remember { mutableStateOf<IntentTradeTarget?>(null) }
  var portfolioInlineSetupActive by remember { mutableStateOf(false) }

  fun openReceiveSheet(targetVenueId: String) {
    activeVenueSheet = ActiveVenueCustodySheet(targetVenueId, VenueCustodySheetKind.RECEIVE)
  }

  fun openFundingSheet(targetVenueId: String) {
    activeVenueSheet = ActiveVenueCustodySheet(targetVenueId, VenueCustodySheetKind.FUNDING)
  }

  fun openWithdrawSheet(targetVenueId: String) {
    activeVenueSheet = ActiveVenueCustodySheet(targetVenueId, VenueCustodySheetKind.WITHDRAW)
  }

  fun openSetupForVenue(targetVenueId: String) {
    val hasConfirmedWallet = venueSummaries.any { it.hasWallet && !it.backupPending }
    val pendingBackup = venueSummaries.firstOrNull { it.backupPending }
    if (!hasConfirmedWallet && pendingBackup != null && pendingBackup.activeProfileId != null) {
      navController.navigate(
        AccountSetupDestination(
          CONTINUE,
          profileId = pendingBackup.activeProfileId,
          venueId = pendingBackup.venueId,
        ),
      ) {
        launchSingleTop = true
      }
      return
    }
    val summary = venueSummaries.firstOrNull { it.venueId.equals(targetVenueId, ignoreCase = true) }
    val status = summary?.setupStatus ?: VenueSetupStatus.NOT_CONFIGURED
    when (status) {
      VenueSetupStatus.READY -> {
        if (summary?.descriptor?.capabilities?.inAppDeposit == true) {
          openFundingSheet(targetVenueId)
        } else {
          openReceiveSheet(targetVenueId)
        }
      }
      VenueSetupStatus.AWAITING_FUNDS -> openReceiveSheet(targetVenueId)
      VenueSetupStatus.NEEDS_SETUP -> {
        val profileId = summary?.activeProfileId ?: activeProfileIdForVenue(targetVenueId)
        if (profileId != null) {
          navController.navigate(
            AccountSetupDestination(CONTINUE, profileId = profileId, venueId = targetVenueId),
          ) {
            launchSingleTop = true
          }
        } else {
          navController.navigate(AccountSetupDestination(SETUP, venueId = targetVenueId)) {
            launchSingleTop = true
          }
        }
      }
      VenueSetupStatus.NOT_CONFIGURED -> {
        navController.navigate(AccountSetupDestination(SETUP, venueId = targetVenueId)) {
          launchSingleTop = true
        }
      }
    }
  }

  fun finishSetupForVenue(targetVenueId: String): (SetupNeed) -> Unit = { need ->
    when (need) {
      SetupNeed.FUNDS -> openReceiveSheet(targetVenueId)
      SetupNeed.TRADING -> {
        val profileId = activeProfileIdForVenue(targetVenueId)
        if (profileId != null) {
          navController.navigate(
            AccountSetupDestination(CONTINUE, profileId = profileId, venueId = targetVenueId),
          ) {
            launchSingleTop = true
          }
        } else {
          openSetupForVenue(targetVenueId)
        }
      }
    }
  }

  val currentFinishSetup = rememberUpdatedState(finishSetupForVenue(venueId))
  val finishSetup: (SetupNeed) -> Unit = remember { { need -> currentFinishSetup.value(need) } }

  val showBottomBar = !isDetailDestination && !(selectedIndex == 1 && portfolioInlineSetupActive)
  val portfolioBottomPadding by
    animateDpAsState(
      targetValue = if (portfolioInlineSetupActive) 0.dp else CalovanBottomBarHeight,
      animationSpec = tween(220, easing = FastOutSlowInEasing),
      label = "portfolioBottomPadding",
    )
  val roomPillBottomPadding by
    animateDpAsState(
      targetValue = if (showBottomBar) CalovanBottomBarHeight + 14.dp else 14.dp,
      animationSpec = tween(220, easing = FastOutSlowInEasing),
      label = "roomPillBottom",
    )

  CompositionLocalProvider(LocalFinishSetup provides finishSetup) {
    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
    ) { contentPadding ->
      // No background of its own: the scaffold paints the same black beneath, and each page paints
      // its own as it slides over, so another full-screen layer here would only be overdraw.
      Box(Modifier.fillMaxSize().padding(contentPadding).consumeWindowInsets(contentPadding)) {
        NavHost(
          navController = navController,
          startDestination = tabRoute(firstTab),
          modifier = Modifier.fillMaxSize().clipToBounds(),
          enterTransition = { shellEnterTransition() },
          exitTransition = { shellExitTransition() },
          popEnterTransition = { shellPopEnterTransition() },
          popExitTransition = { shellPopExitTransition() },
          predictivePopEnterTransition = { edge -> shellPredictivePopEnterTransition(edge) },
          predictivePopExitTransition = { edge -> shellPredictivePopExitTransition(edge) },
          sizeTransform = { null },
        ) {
          composable<PortfolioDestination> {
            UnifiedPortfolioScreen(
              host = host,
              venues = venues,
              viewModel = unifiedPortfolioViewModel,
              onOpenVenueFunding = ::openFundingSheet,
              onOpenVenueReceive = ::openReceiveSheet,
              onOpenVenueSetup = ::openSetupForVenue,
              onOpenPosition = { targetVenue, marketId ->
                navController.navigate(PositionDestination(marketId, targetVenue)) {
                  launchSingleTop = true
                }
              },
              onOpenActivity = {
                navController.navigate(OrdersDestination) { launchSingleTop = true }
              },
              onOpenAccount = {
                navController.navigate(AccountDestination) { launchSingleTop = true }
              },
              onInlineSetupActiveChange = { active -> portfolioInlineSetupActive = active },
              modifier = Modifier.padding(bottom = portfolioBottomPadding),
            )
          }
          composable<PositionDestination> { backStackEntry ->
            val dest = backStackEntry.toRoute<PositionDestination>()
            val targetVenueId = dest.venueId ?: venueId
            val targetVenue = host.venueById(targetVenueId) ?: venues.first()
            val targetContainer = remember(host, targetVenueId) { host.peekContainer(targetVenue) }
            KoinIsolatedContext(context = targetContainer.koinApplication) {
              CompositionLocalProvider(
                LocalTransactionExplorer provides
                  remember(targetVenue) { TransactionExplorer(targetVenue.descriptor.explorer) },
                LocalVenue provides targetVenue.descriptor,
                LocalCredentialParser provides koinInject<CredentialParser>(),
                LocalFinishSetup provides finishSetupForVenue(targetVenueId),
              ) {
                PositionRoute(
                  market = dest.market,
                  onBack = { navController.popBackStack() },
                  viewModel = koinViewModel(),
                )
              }
            }
          }
          composable<MarketsDestination> {
            MarketsRoute(
              reselections = remember { reselectionsOf(0) },
              onMarketClick = { canonicalId -> navigateToCanonicalTrade(canonicalId) },
              onMarketLongPress = { target -> intentTradeTarget = target },
              onPredictionClick = { eventId, marketId ->
                navController.navigate(PredictionDetailDestination(eventId, marketId)) {
                  launchSingleTop = true
                }
              },
              onPredictionBet = { target -> predictionBetTarget = target },
              onJoinRoom = { marketAddress, roomId, roomVenueId ->
                navigateToCanonicalTrade(
                  canonicalIdOrMarketId = marketAddress,
                  preferredVenueId = roomVenueId,
                  roomId = roomId,
                )
              },
              modifier = Modifier.padding(bottom = CalovanBottomBarHeight),
              viewModel = unifiedMarketsViewModel,
            )
          }
          composable<PredictionDetailDestination> { backStackEntry ->
            val dest = backStackEntry.toRoute<PredictionDetailDestination>()
            val jupiterVenue =
              venues.firstOrNull { it.descriptor.capabilities.predictions } ?: venues.first()
            val jupiterContainer =
              remember(host, jupiterVenue.descriptor.id) { host.peekContainer(jupiterVenue) }
            KoinIsolatedContext(context = jupiterContainer.koinApplication) {
              CompositionLocalProvider(
                LocalTransactionExplorer provides
                  remember(jupiterVenue) { TransactionExplorer(jupiterVenue.descriptor.explorer) },
                LocalVenue provides jupiterVenue.descriptor,
                LocalCredentialParser provides koinInject<CredentialParser>(),
                LocalFinishSetup provides finishSetupForVenue(jupiterVenue.descriptor.id),
              ) {
                PredictionDetailRoute(
                  eventId = dest.eventId,
                  marketId = dest.marketId,
                  onBack = { navController.popBackStack() },
                  onOpenSetup = { openSetupForVenue(jupiterVenue.descriptor.id) },
                )
              }
            }
          }
          composable<TradeDestination> { backStackEntry ->
            val dest = backStackEntry.toRoute<TradeDestination>()
            var activeTradeVenueId by
              rememberSaveable(dest.venueId, dest.canonicalId, dest.marketAddress) {
                mutableStateOf(dest.venueId ?: unifiedSettingsState.defaultVenueId)
              }
            var activeTradeMarketId by
              rememberSaveable(dest.venueId, dest.canonicalId, dest.marketAddress) {
                mutableStateOf(dest.marketAddress)
              }
            var activeTradeRoomId by
              rememberSaveable(dest.venueId, dest.canonicalId, dest.marketAddress, dest.roomId) {
                mutableStateOf(dest.roomId)
              }
            LaunchedEffect(activeTradeVenueId, activeTradeMarketId) {
              liveTradeTarget = activeTradeVenueId to activeTradeMarketId
            }
            DisposableEffect(Unit) { onDispose { liveTradeTarget = null } }
            val targetVenue = host.venueById(activeTradeVenueId) ?: venues.first()
            val targetContainer =
              remember(host, targetVenue.descriptor.id) { host.containerFor(targetVenue) }
            val venueStores = remember { mutableMapOf<String, ViewModelStore>() }
            DisposableEffect(Unit) {
              onDispose {
                venueStores.values.forEach(ViewModelStore::clear)
                venueStores.clear()
              }
            }
            val tradeStoreOwner =
              remember(activeTradeVenueId) {
                val store =
                  venueStores.getOrPut(activeTradeVenueId.lowercase()) { ViewModelStore() }
                object : ViewModelStoreOwner {
                  override val viewModelStore: ViewModelStore = store
                }
              }
            val isNonRootTradeVenue = !targetVenue.descriptor.id.equals(venueId, ignoreCase = true)
            DisposableEffect(targetContainer, isNonRootTradeVenue) {
              val tradeAccounts =
                if (isNonRootTradeVenue) {
                  targetContainer.koinApplication.koin.getOrNull<AccountRepository>()
                } else null
              tradeAccounts?.setForeground(true)
              onDispose { tradeAccounts?.setForeground(false) }
            }
            // Ensure this venue's local market rules, metadata, and live ticks are active while
            // trading on it (especially when switching away from the root venue).
            LaunchedEffect(targetContainer, targetVenue.descriptor.id) {
              val repo = targetContainer.koinApplication.koin.getOrNull<MarketsRepository>()
              if (repo != null) {
                if (repo.catalog.value.quotes.isEmpty()) {
                  runSuspendCatching { repo.refresh() }
                }
                if (isNonRootTradeVenue) {
                  runSuspendCatching { repo.connectLive() }
                }
              }
            }
            // Only the looked-up market recomposes this destination, not every catalog tick.
            val unifiedCatalog =
              host.unifiedMarketsRepository.catalog.collectAsStateWithLifecycle()
            val canonical =
              remember(dest.canonicalId, activeTradeVenueId, activeTradeMarketId, unifiedCatalog) {
                  derivedStateOf {
                    val catalog = unifiedCatalog.value
                    dest.canonicalId?.let { catalog.marketByCanonicalId(it) }
                      ?: activeTradeMarketId?.let {
                        catalog.marketForVenueListing(activeTradeVenueId, it)
                          ?: catalog.markets
                            .filter { m -> m.symbol.equals(it.trim(), ignoreCase = true) }
                            .let { matches ->
                              matches.firstOrNull { m -> m.kind == MarketKind.PERP }
                                ?: matches.firstOrNull()
                            }
                      }
                  }
                }
                .value
            val venueOptions =
              remember(canonical, activeTradeVenueId, venueSummaries, venueSnapshots, venues) {
                if (canonical == null) emptyList()
                else {
                  val enabled =
                    unifiedSettingsState.enabledVenueIds.ifEmpty { DEFAULT_ENABLED_VENUE_IDS }
                  val filtered =
                    canonical.copy(
                      listings =
                        canonical.listings
                          .filter { it.venueId.lowercase() in enabled }
                          .ifEmpty { canonical.listings },
                    )
                  TradeVenueResolver.buildOptions(
                    market = filtered,
                    selectedVenueId = activeTradeVenueId,
                    venues = venues.map { it.descriptor },
                    summaries = venueSummaries,
                    snapshots = venueSnapshots,
                  )
                }
              }
            val tradeVenueStatus =
              venueSummaries
                .firstOrNull { it.venueId.equals(activeTradeVenueId, ignoreCase = true) }
                ?.setupStatus ?: VenueSetupStatus.NOT_CONFIGURED

            key(activeTradeVenueId, activeTradeMarketId) {
              KoinIsolatedContext(context = targetContainer.koinApplication) {
                CompositionLocalProvider(
                  LocalViewModelStoreOwner provides tradeStoreOwner,
                  LocalTransactionExplorer provides
                    remember(targetVenue) { TransactionExplorer(targetVenue.descriptor.explorer) },
                  LocalVenue provides targetVenue.descriptor,
                  LocalCredentialParser provides koinInject<CredentialParser>(),
                  LocalFinishSetup provides finishSetupForVenue(activeTradeVenueId),
                ) {
                  TradeRoute(
                    onOpenActivity = {
                      navController.popBackStack()
                      navController.navigate(OrdersDestination) { launchSingleTop = true }
                    },
                    marketAddress = activeTradeMarketId,
                    roomId = activeTradeRoomId,
                    onBack = { navController.popBackStack() },
                    onOpenSetup = { openSetupForVenue(activeTradeVenueId) },
                    venueOptions = venueOptions,
                    activeVenueStatus = tradeVenueStatus,
                    onSwitchVenue = { option ->
                      activeTradeVenueId = option.venueId
                      activeTradeMarketId = option.marketId
                    },
                    onReturnToActiveRoom = { otherRoom ->
                      val targetRoomVenue =
                        otherRoom.activeVenueId ?: otherRoom.hostVenueId ?: activeTradeVenueId
                      if (
                        !targetRoomVenue.equals(activeTradeVenueId, ignoreCase = true) &&
                          host.venueById(targetRoomVenue) != null
                      ) {
                        activeTradeVenueId = targetRoomVenue.lowercase()
                        activeTradeMarketId = otherRoom.marketId ?: otherRoom.marketSymbol
                        activeTradeRoomId = otherRoom.roomId
                      } else {
                        otherRoom.marketId?.let { activeTradeMarketId = it }
                      }
                    },
                    onJoinRoomInvite = { rawInvite, fallbackJoin ->
                      val invite = parseRoomInvite(rawInvite)
                      if (invite == null) {
                        fallbackJoin(rawInvite)
                      } else {
                        shellScope.launch {
                          val meta =
                            if (invite.venueId == null || invite.marketId == null) {
                              runSuspendCatching {
                                  roomClient?.peekRoom(invite.roomId) ?: host.peekRoom(invite.roomId)
                                }
                                .getOrNull()
                            } else {
                              null
                            }
                          val targetRoomVenue =
                            (invite.venueId ?: meta?.venue)
                              ?.trim()
                              ?.lowercase()
                              ?.takeIf { id -> id.isNotEmpty() && host.venueById(id) != null }
                          if (
                            targetRoomVenue != null &&
                              !targetRoomVenue.equals(activeTradeVenueId, ignoreCase = true)
                          ) {
                            activeTradeVenueId = targetRoomVenue
                            activeTradeMarketId =
                              meta?.marketId ?: meta?.marketSymbol ?: invite.marketId
                            activeTradeRoomId = invite.roomId
                          } else {
                            fallbackJoin(rawInvite)
                          }
                        }
                      }
                    },
                  )
                }
              }
            }
          }
          composable<OrdersDestination> {
            UnifiedOrdersScreen(
              viewModel = unifiedOrdersViewModel,
              onOpenTrade = { canonicalId, targetVenue, marketId ->
                navigateToCanonicalTrade(
                  canonicalIdOrMarketId = canonicalId ?: marketId,
                  preferredVenueId = targetVenue,
                )
              },
              onBack = { if (!navController.popBackStack()) navigateTo(1) },
            )
          }
          composable<AccountDestination> {
            MultiVenueAccountScreen(
              summaries = venueSummaries,
              onOpenSettings = { navController.navigate(SettingsDestination) },
              onWithdrawVenue = ::openWithdrawSheet,
              onReceiveVenue = ::openReceiveSheet,
              onTopUpTradingAccount = ::openFundingSheet,
              onSetupVenue = ::openSetupForVenue,
              onBack = {
                if (accountChanged) {
                  onTabShown(1)
                } else if (!navController.popBackStack()) {
                  navigateTo(1)
                }
              },
            )
          }
          composable<SettingsDestination> {
            SettingsRoute(
              onBack = { navController.popBackStack() },
              unifiedViewModel = unifiedSettingsViewModel,
            )
          }
          composable<AccountSetupDestination>(
            enterTransition = {
              slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200))
            },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = {
              slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(180))
            },
          ) { backStackEntry ->
            val setup = backStackEntry.toRoute<AccountSetupDestination>()
            val targetVenueId = setup.venueId ?: unifiedSettingsState.defaultVenueId
            val targetVenue = host.venueById(targetVenueId) ?: venues.first()
            val targetContainer = remember(host, targetVenueId) { host.peekContainer(targetVenue) }
            KoinIsolatedContext(context = targetContainer.koinApplication) {
              CompositionLocalProvider(
                LocalTransactionExplorer provides
                  remember(targetVenue) { TransactionExplorer(targetVenue.descriptor.explorer) },
                LocalVenue provides targetVenue.descriptor,
                LocalCredentialParser provides koinInject<CredentialParser>(),
                LocalFinishSetup provides finishSetupForVenue(targetVenueId),
              ) {
                OnboardingRoute(
                  initialMode = setup.mode,
                  profileId = setup.profileId,
                  onCompleted = { navController.popBackStack() },
                  onBack = { navController.popBackStack() },
                )
              }
            }
          }
        }
        val roomForPill = currentRoom
        val viewingActiveRoomMarket =
          currentTradeDest != null &&
            roomForPill != null &&
            (matchesRoomTarget(
              roomForPill,
              liveTradeTarget?.second ?: currentTradeDest.marketAddress,
            ) ||
              (liveTradeTarget == null &&
                currentTradeDest.roomId.equals(roomForPill.roomId, ignoreCase = true)))
        if (roomForPill != null && !viewingActiveRoomMarket) {
          FloatingActiveRoomPill(
            room = roomForPill,
            onToggleMic = { activeRoomController.toggleMic() },
            onClick = {
              navigateToCanonicalTrade(
                canonicalIdOrMarketId = roomForPill.marketId ?: roomForPill.marketSymbol,
                preferredVenueId = roomForPill.activeVenueId ?: roomForPill.hostVenueId ?: venueId,
                roomId = roomForPill.roomId,
              )
            },
            modifier =
              Modifier.align(Alignment.BottomCenter).padding(bottom = roomPillBottomPadding),
          )
        }
        AnimatedVisibility(
          visible = showBottomBar,
          enter =
            slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
          exit =
            slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it } +
              fadeOut(tween(140)),
          modifier = Modifier.align(Alignment.BottomCenter),
        ) {
          CalovanBottomNavigation(
            items = navigationItems,
            selectedIndex = if (selectedIndex == 1) 1 else 0,
            onSelected = ::onTabSelected,
          )
        }
        intentTradeTarget?.let { target ->
          IntentTradeSheetHost(
            target = target,
            host = host,
            rootVenueId = venueId,
            venues = venues,
            venueSummaries = venueSummaries,
            venueSnapshots = venueSnapshots,
            defaultVenueId = unifiedSettingsState.defaultVenueId,
            enabledVenueIds = unifiedSettingsState.enabledVenueIds,
            finishSetupForVenue = ::finishSetupForVenue,
            onOpenMarket = { canonicalId, chosenVenueId ->
              navigateToCanonicalTrade(canonicalId, preferredVenueId = chosenVenueId)
            },
            onOpenSetup = ::openSetupForVenue,
            onDismiss = { intentTradeTarget = null },
            onPlaced = { amountUsd ->
              if (amountUsd > 0.0) {
                tradeFlash = ((tradeFlash?.first ?: 0) + 1) to amountUsd
              }
            },
          )
        }
        predictionBetTarget?.let { target ->
          val jupiterVenue =
            venues.firstOrNull { it.descriptor.capabilities.predictions } ?: venues.first()
          val jupiterContainer =
            remember(host, jupiterVenue.descriptor.id) { host.peekContainer(jupiterVenue) }
          val finishJupiterSetup = finishSetupForVenue(jupiterVenue.descriptor.id)
          KoinIsolatedContext(context = jupiterContainer.koinApplication) {
            CompositionLocalProvider(
              LocalTransactionExplorer provides
                remember(jupiterVenue) { TransactionExplorer(jupiterVenue.descriptor.explorer) },
              LocalVenue provides jupiterVenue.descriptor,
              LocalCredentialParser provides koinInject<CredentialParser>(),
              LocalFinishSetup provides finishJupiterSetup,
            ) {
              PredictionQuickBetSheet(
                target = target,
                onOpenSetup = { openSetupForVenue(jupiterVenue.descriptor.id) },
                onFinishSetup = finishJupiterSetup,
                onDismiss = { predictionBetTarget = null },
                onPlaced = { amountUsd ->
                  if (amountUsd > 0.0) {
                    tradeFlash = ((tradeFlash?.first ?: 0) + 1) to amountUsd
                  }
                },
              )
            }
          }
        }
        activeVenueSheet?.let { sheet ->
          val targetVenue = host.venueById(sheet.venueId) ?: venues.first()
          val targetContainer = remember(host, sheet.venueId) { host.peekContainer(targetVenue) }
          val summary = venueSummaries.firstOrNull {
            it.venueId.equals(sheet.venueId, ignoreCase = true)
          }
          KoinIsolatedContext(context = targetContainer.koinApplication) {
            CompositionLocalProvider(
              LocalTransactionExplorer provides
                remember(targetVenue) { TransactionExplorer(targetVenue.descriptor.explorer) },
              LocalVenue provides targetVenue.descriptor,
              LocalCredentialParser provides koinInject<CredentialParser>(),
              LocalFinishSetup provides finishSetupForVenue(sheet.venueId),
            ) {
              when (sheet.kind) {
                VenueCustodySheetKind.RECEIVE -> {
                  val address = summary?.ownerAddress
                  if (address != null) {
                    VenueReceiveSheet(address = address, onDismiss = { activeVenueSheet = null })
                  } else {
                    activeVenueSheet = null
                  }
                }
                VenueCustodySheetKind.FUNDING ->
                  VenueFundingSheetHost(onDismiss = { activeVenueSheet = null })
                VenueCustodySheetKind.WITHDRAW ->
                  VenueWithdrawSheetHost(onDismiss = { activeVenueSheet = null })
              }
            }
          }
        }
      }
    }
  }
}
