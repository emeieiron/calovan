package com.calovan.app.feature.trade

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.calovan.app.core.CalovanRuntimeConfig
import com.calovan.app.data.AssetCatalogRepository
import com.calovan.app.data.PriceAlertMonitor
import com.calovan.app.design.LocalVenue
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.feature.auto.AutoTradingRoute
import com.calovan.app.feature.strategies.StrategiesRoute
import kotlinx.coroutines.launch
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun TradeRoute(
  marketAddress: String?,
  modifier: Modifier = Modifier,
  roomId: String? = null,
  isGuestMode: Boolean = false,
  onBack: () -> Unit = {},
  onOpenSetup: () -> Unit = {},
  onOpenActivity: (() -> Unit)? = null,
  venueOptions: List<TradeVenueOption> = emptyList(),
  activeVenueStatus: VenueSetupStatus = VenueSetupStatus.NOT_CONFIGURED,
  onSwitchVenue: ((TradeVenueOption) -> Unit)? = null,
  onReturnToActiveRoom: ((TradeRoomState) -> Unit)? = null,
  onJoinRoomInvite: ((rawInvite: String, fallbackJoin: (String) -> Unit) -> Unit)? = null,
  viewModel: TradeViewModel = koinViewModel(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var showStrategies by rememberSaveable { mutableStateOf(false) }
  var showAuto by rememberSaveable { mutableStateOf(false) }
  val assetCatalog: AssetCatalogRepository = koinInject()
  val runtime: CalovanRuntimeConfig = koinInject()
  val koinScope = currentKoinScope()
  val alertMonitor = remember(koinScope) { koinScope.getOrNull<PriceAlertMonitor>() }
  val activeRoomController = remember(koinScope) { koinScope.getOrNull<ActiveRoomController>() }
  val venue = LocalVenue.current
  val assets by assetCatalog.assets.collectAsStateWithLifecycle()
  val alertBanner = alertMonitor?.latestBanner?.collectAsStateWithLifecycle()?.value
  val roomRecap = activeRoomController?.lastRoomRecap?.collectAsStateWithLifecycle()?.value
  LaunchedEffect(marketAddress) { viewModel.onIntent(TradeIntent.SelectMarket(marketAddress)) }
  LaunchedEffect(roomId) {
    if (roomId != null) viewModel.onIntent(TradeIntent.JoinRoom(roomId))
  }
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner, viewModel) {
    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      launch { viewModel.followLiveChart() }
      launch { viewModel.followMarketDetails() }
    }
  }
  TradeScreen(
    state,
    viewModel::onIntent,
    assets,
    modifier,
    onBack,
    onOpenSetup,
    onOpenActivity,
    onOpenStrategies = if (isGuestMode) null else ({ showStrategies = true }),
    roomBaseUrl = runtime.roomBaseUrl,
    currentVenueId = venue.id,
    isGuestMode = isGuestMode,
    activeAlertBanner = alertBanner,
    onDismissAlertBanner = { alertMonitor?.dismissBanner() },
    recentRoomRecap = roomRecap,
    onDismissRoomRecap = { activeRoomController?.dismissLastRoomRecap() },
    venueOptions = venueOptions,
    activeVenueStatus = activeVenueStatus,
    onSwitchVenue = onSwitchVenue,
    onReturnToActiveRoom = onReturnToActiveRoom,
    onJoinRoomInvite = onJoinRoomInvite,
  )
  val market = state.quote?.market
  if (showStrategies && market != null) {
    StrategiesRoute(
      market.id,
      market.symbol,
      state.timeframe.durationMs,
      state.tradingAccountAddress ?: state.tradingKeyAddress,
      onDismiss = { showStrategies = false },
      onOpenAuto = {
        showStrategies = false
        showAuto = true
      },
    )
  }
  if (showAuto && market != null)
    AutoTradingRoute(
      market,
      state.timeframe.durationMs,
      state.tradingAccountAddress ?: state.tradingKeyAddress,
      onDismiss = { showAuto = false },
      onOpenSetup = {
        showAuto = false
        onOpenSetup()
      },
    )
}
