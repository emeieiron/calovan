package com.calovan.app.feature.markets

import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.calovan.app.core.runSuspendCatching
import com.calovan.app.design.CalovanColors
import com.calovan.app.feature.predictions.PredictionBetTarget
import com.calovan.app.feature.predictions.PredictionFeedContent
import com.calovan.app.feature.trade.ActiveRoomController
import com.calovan.app.feature.trade.IntentTradeTarget
import com.calovan.app.feature.trade.JoinRoomSheet
import com.calovan.app.feature.trade.TradeRoomClient
import com.calovan.app.feature.trade.parseRoomInvite
import com.calovan.app.feature.trade.resolveRoomMarketQuote
import com.calovan.app.store.AppPreferences
import com.calovan.app.venue.model.MarketKind
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject

@Composable
fun MarketsRoute(
  viewModel: MarketsViewModel,
  onMarketClick: (String) -> Unit,
  onMarketLongPress: (IntentTradeTarget) -> Unit = {},
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  onPredictionBet: (PredictionBetTarget) -> Unit = {},
  onJoinRoom: (marketAddress: String?, roomId: String, venueId: String?) -> Unit = { _, _, _ -> },
  modifier: Modifier = Modifier,
  reselections: Flow<Unit> = emptyFlow(),
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val focus = LocalFocusManager.current
  val scope = rememberCoroutineScope()
  val koinScope = currentKoinScope()
  val roomClient = remember(koinScope) { koinScope.getOrNull<TradeRoomClient>() }
  val appPreferences: AppPreferences = koinInject()
  val activeRoom: ActiveRoomController = koinInject()
  val prefs by
    appPreferences.values.collectAsStateWithLifecycle(initialValue = appPreferences.latestValues)
  val activeRoomState by activeRoom.room.collectAsStateWithLifecycle()
  val recentRoom =
    remember(prefs, activeRoomState) {
      val roomId = prefs?.recentRoomId
      val endsAtMs = prefs?.recentRoomEndsAtMs
      if (
        activeRoomState == null &&
          !roomId.isNullOrBlank() &&
          (endsAtMs == null || endsAtMs > Clock.System.now().toEpochMilliseconds())
      ) {
        RecentRoomBanner(
          roomId = roomId,
          marketId = prefs?.recentRoomMarketId,
          marketSymbol = prefs?.recentRoomMarketSymbol,
          venueId = prefs?.recentRoomVenueId,
        )
      } else {
        null
      }
    }
  var showJoinRoomSheet by rememberSaveable { mutableStateOf(false) }
  var joiningRoom by remember { mutableStateOf(false) }
  var joinRoomError by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(reselections) {
    reselections.collect {
      focus.clearFocus()
      viewModel.onIntent(MarketsIntent.CloseSearch)
    }
  }
  MarketsScreen(
    state = state,
    onIntent = viewModel::onIntent,
    onMarketClick = onMarketClick,
    onMarketLongPress = onMarketLongPress,
    onPredictionClick = onPredictionClick,
    onPredictionBet = onPredictionBet,
    onOpenJoinRoom = {
      joinRoomError = null
      showJoinRoomSheet = true
    },
    recentRoom = recentRoom,
    onRejoinRecentRoom = { banner ->
      val resolvedMarketId =
        resolveRoomMarketQuote(state.quotes, banner.marketId, banner.marketSymbol)?.market?.id
          ?: banner.marketId
      onJoinRoom(resolvedMarketId, banner.roomId, banner.venueId)
    },
    onDismissRecentRoom = { scope.launch { appPreferences.clearRecentRoom() } },
    modifier = modifier,
  )
  if (showJoinRoomSheet) {
    JoinRoomSheet(
      joining = joiningRoom,
      error = joinRoomError,
      onJoin = { raw ->
        val invite = parseRoomInvite(raw)
        if (invite == null) {
          joinRoomError = "Enter a valid room code or invite link."
          return@JoinRoomSheet
        }
        if ((invite.marketId != null && invite.venueId != null) || roomClient == null) {
          showJoinRoomSheet = false
          joinRoomError = null
          onJoinRoom(invite.marketId, invite.roomId, invite.venueId)
          return@JoinRoomSheet
        }
        joiningRoom = true
        joinRoomError = null
        scope.launch {
          runSuspendCatching { roomClient.peekRoom(invite.roomId) }
            .onSuccess { meta ->
              joiningRoom = false
              showJoinRoomSheet = false
              val resolvedMarketId =
                resolveRoomMarketQuote(state.quotes, meta.marketId, meta.marketSymbol)?.market?.id
                  ?: meta.marketId
              onJoinRoom(resolvedMarketId, meta.roomId, invite.venueId ?: meta.venue)
            }
            .onFailure { error ->
              joiningRoom = false
              joinRoomError = error.message ?: "Room not found or has ended."
            }
        }
      },
      onClearError = { joinRoomError = null },
      onDismiss = {
        joiningRoom = false
        joinRoomError = null
        showJoinRoomSheet = false
      },
    )
  }
}

data class RecentRoomBanner(
  val roomId: String,
  val marketId: String?,
  val marketSymbol: String?,
  val venueId: String? = null,
)

@Composable
fun MarketsScreen(
  state: MarketsUiState,
  onIntent: (MarketsIntent) -> Unit,
  onMarketClick: (String) -> Unit,
  onMarketLongPress: (IntentTradeTarget) -> Unit = {},
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  onPredictionBet: (PredictionBetTarget) -> Unit = {},
  onOpenJoinRoom: () -> Unit = {},
  recentRoom: RecentRoomBanner? = null,
  onRejoinRecentRoom: (RecentRoomBanner) -> Unit = {},
  onDismissRecentRoom: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val focus = LocalFocusManager.current
  val haptics = LocalHapticFeedback.current
  val closeSearch = {
    focus.clearFocus()
    onIntent(MarketsIntent.CloseSearch)
  }
  NavigationBackHandler(
    state = rememberNavigationEventState(NavigationEventInfo.None),
    isBackEnabled = state.searching,
    onBackCompleted = closeSearch,
  )
  val instruments = state.availableInstruments
  val selectedCategories = remember { mutableStateMapOf<MarketInstrumentFilter, String>() }
  // Optimistic star overrides so rows slide immediately before DataStore persistence settles.
  val pendingFavorites = remember { mutableStateMapOf<String, Boolean>() }
  LaunchedEffect(state.quotes) {
    if (pendingFavorites.isNotEmpty()) {
      val saved = state.quotes.associate { it.market.id to it.favorite }
      pendingFavorites.entries.removeAll { (id, desired) -> saved[id] == desired }
    }
  }

  fun categoryOptions(instrument: MarketInstrumentFilter): List<String> =
    if (instrument == MarketInstrumentFilter.PREDICTIONS) {
      emptyList()
    } else {
      state.pageSequence.mapNotNull { key ->
        if (key.instrument == instrument && !key.favoritesOnly) key.category else null
      }
    }

  fun pageKey(instrument: MarketInstrumentFilter): MarketPageKey =
    MarketPageKey(
      instrument = instrument,
      favoritesOnly = false,
      category = selectedCategories[instrument],
    )

  val startPage = instruments.indexOf(state.selectedInstrument).coerceAtLeast(0)
  val pagerState = rememberPagerState(initialPage = startPage) { instruments.size.coerceAtLeast(1) }
  // Held above the pager so each mode's scroll position survives search replacing the pager.
  val listStates =
    remember(instruments) { LinkedHashMap<MarketInstrumentFilter, LazyListState>(instruments.size) }
  instruments.forEach { instrument ->
    listStates[instrument] = key(instrument) { rememberLazyListState() }
  }
  val scope = rememberCoroutineScope()
  val intents by rememberUpdatedState(onIntent)

  LaunchedEffect(pagerState, instruments) {
    if (instruments.isEmpty()) return@LaunchedEffect
    snapshotFlow { pagerState.settledPage }
      .collect { page ->
        val instrument = instruments[page.coerceIn(instruments.indices)]
        intents(MarketsIntent.ShowPage(pageKey(instrument)))
      }
  }

  Column(modifier = modifier.fillMaxSize().background(CalovanColors.Canvas)) {
    if (state.searching) {
      Column(Modifier.padding(horizontal = 24.dp)) {
        MarketSearchBar(state.query, { onIntent(MarketsIntent.Search(it)) }, closeSearch)
      }
      Column(Modifier.padding(horizontal = 24.dp)) {
        MarketSearchResults(state, onIntent, onMarketClick, onPredictionClick)
      }
    } else {
      // The lists run the full height and scroll under the header, which blurs what passes beneath
      // it and gains a hairline once something does.
      val hazeState = rememberHazeState()
      val headerBackdrop = remember { headerBackdropStyle() }
      val density = LocalDensity.current
      var headerHeight by remember { mutableStateOf(0.dp) }
      val scrolledUnder by remember(instruments) {
        derivedStateOf {
          val instrument = instruments.getOrNull(pagerState.currentPage)
          instrument != null && listStates[instrument]?.canScrollBackward == true
        }
      }
      val hairline by
        animateFloatAsState(if (scrolledUnder) 1f else 0f, tween(180), label = "hairline")
      Box(Modifier.fillMaxSize()) {
        if (instruments.isNotEmpty()) {
          HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().hazeSource(hazeState),
            key = { instruments[it].name },
          ) { index ->
            val instrument = instruments[index]
            if (instrument == MarketInstrumentFilter.PREDICTIONS) {
              PredictionFeedContent(
                events = state.predictions.events,
                loading = state.predictions.loading,
                offline = state.predictions.error != null,
                listState = listStates.getValue(instrument),
                onOpen = onPredictionClick,
                onBet = onPredictionBet,
                topInset = headerHeight,
              )
            } else {
              val key = pageKey(instrument)
              MarketPageContent(
                quotes = state.quotesFor(key),
                loading = state.loading,
                offline = state.error != null,
                assets = state.assets,
                showKind = key.category == null && categoryOptions(instrument).size >= 2,
                favoriteOverrides = pendingFavorites,
                listState = listStates.getValue(instrument),
                onToggleFavorite = { quote ->
                  val current = pendingFavorites[quote.market.id] ?: quote.favorite
                  pendingFavorites[quote.market.id] = !current
                  haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  onIntent(MarketsIntent.ToggleFavorite(quote.market.id))
                },
                onMarketClick = onMarketClick,
                onMarketLongPress = { quote ->
                  onMarketLongPress(
                    IntentTradeTarget(
                      canonicalId = quote.market.id,
                      spot = quote.market.kind == MarketKind.SPOT,
                    ),
                  )
                },
                topInset = headerHeight,
              )
            }
          }
        }
        Column(
          Modifier.fillMaxWidth()
            .hazeBlur(HazeInput.Sources(hazeState), headerBackdrop)
            .onSizeChanged { headerHeight = with(density) { it.height.toDp() } }
            // Taps on the scrim stay with the header rather than reaching rows beneath it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
        ) {
          MarketsModeHeader(
            instruments = instruments,
            pagerState = pagerState,
            categoryOptions = ::categoryOptions,
            selectedCategories = selectedCategories,
            onSelectMode = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
            onSelectCategory = { category, instrument ->
              haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
              if (category == null) {
                selectedCategories.remove(instrument)
              } else {
                selectedCategories[instrument] = category
              }
              onIntent(
                MarketsIntent.ShowPage(
                  MarketPageKey(instrument = instrument, favoritesOnly = false, category = category),
                ),
              )
            },
            onOpenJoinRoom = onOpenJoinRoom,
            onOpenSearch = { onIntent(MarketsIntent.OpenSearch) },
          )
          if (recentRoom != null) {
            RecentRoomRejoinCard(
              recentRoom = recentRoom,
              onRejoin = { onRejoinRecentRoom(recentRoom) },
              onDismiss = onDismissRecentRoom,
            )
          }
          HorizontalDivider(
            Modifier.graphicsLayer { alpha = hairline },
            color = CalovanColors.BorderSubtle,
          )
        }
      }
    }
  }
}

/**
 * A frosted canvas: rows passing beneath blur and dim so the header stays legible. Where blur isn't
 * available the tint is heavier instead.
 */
private fun headerBackdropStyle(): HazeBlurStyle = HazeBlurStyle {
  blurRadius(24.dp)
  noiseFactor(0f)
  backgroundColor(CalovanColors.Canvas)
  colorEffects(listOf(HazeColorEffect.tint(CalovanColors.Canvas.copy(alpha = 0.7f))))
  fallbackColorEffect(HazeColorEffect.tint(CalovanColors.Canvas.copy(alpha = 0.9f)))
}
