package xyz.mcxross.flare.feature.markets

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.design.EmptyState
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareFilterChips
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSearchField
import xyz.mcxross.flare.design.FlareSegmentedControl
import xyz.mcxross.flare.design.FlareTopBar
import xyz.mcxross.flare.design.MarketListRow
import xyz.mcxross.flare.design.MarketListSkeleton
import xyz.mcxross.flare.design.resolveMarketIdentity
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.JoinRoomSheet
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.parseRoomInvite
import xyz.mcxross.flare.feature.trade.resolveRoomMarketQuote
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PredictionCategory
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.formatCompactUsd
import xyz.mcxross.flare.venue.model.formatPredictionCents

@Composable
fun MarketsRoute(
  onMarketClick: (String) -> Unit,
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  onJoinRoom: (marketAddress: String?, roomId: String) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
  reselections: Flow<Unit> = emptyFlow(),
  viewModel: MarketsViewModel = koinViewModel(),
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
    onPredictionClick = onPredictionClick,
    onOpenJoinRoom = {
      joinRoomError = null
      showJoinRoomSheet = true
    },
    recentRoom = recentRoom,
    onRejoinRecentRoom = { banner ->
      val resolvedMarketId =
        resolveRoomMarketQuote(state.quotes, banner.marketId, banner.marketSymbol)?.market?.id
          ?: banner.marketId
      onJoinRoom(resolvedMarketId, banner.roomId)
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
        if (invite.marketId != null || roomClient == null) {
          showJoinRoomSheet = false
          joinRoomError = null
          onJoinRoom(invite.marketId, invite.roomId)
          return@JoinRoomSheet
        }
        joiningRoom = true
        joinRoomError = null
        scope.launch {
          runCatching { roomClient.peekRoom(invite.roomId) }
            .onSuccess { meta ->
              joiningRoom = false
              showJoinRoomSheet = false
              val resolvedMarketId =
                resolveRoomMarketQuote(state.quotes, meta.marketId, meta.marketSymbol)?.market?.id
                  ?: meta.marketId
              onJoinRoom(resolvedMarketId, meta.roomId)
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
)

@Composable
fun MarketsScreen(
  state: MarketsUiState,
  onIntent: (MarketsIntent) -> Unit,
  onMarketClick: (String) -> Unit,
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  onOpenJoinRoom: () -> Unit = {},
  recentRoom: RecentRoomBanner? = null,
  onRejoinRecentRoom: (RecentRoomBanner) -> Unit = {},
  onDismissRecentRoom: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val focus = LocalFocusManager.current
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
  val sequence = state.pageSequence
  val startPage = sequence.indexOf(state.currentKey(state.selectedInstrument)).coerceAtLeast(0)
  val pagerState = rememberPagerState(initialPage = startPage) { sequence.size }
  // Held above the pager so each page's position survives search replacing the pages.
  val listStates = remember(sequence) { LinkedHashMap<MarketPageKey, LazyListState>(sequence.size) }
  sequence.forEach { pageKey ->
    listStates[pageKey] = key(pageKey) { rememberLazyListState() }
  }
  val scope = rememberCoroutineScope()
  val intents by rememberUpdatedState(onIntent)
  // Read at tap time, so callbacks below keep their identity as prices tick.
  val latest by rememberUpdatedState(state)
  LaunchedEffect(pagerState, sequence) {
    snapshotFlow { pagerState.settledPage }
      .collect { intents(MarketsIntent.ShowPage(sequence[it])) }
  }
  val currentKey = sequence[pagerState.currentPage.coerceIn(sequence.indices)]
  Column(modifier = modifier.fillMaxSize()) {
    Column(Modifier.padding(horizontal = 24.dp)) {
      if (state.searching) {
        MarketSearchBar(state.query, { onIntent(MarketsIntent.Search(it)) }, closeSearch)
      } else {
        FlareTopBar(
          title = "Markets",
          action = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = onOpenJoinRoom,
                modifier = Modifier.size(48.dp).semantics { contentDescription = "Join live room" },
              ) {
                Icon(FlareIcons.Room, null, tint = FlareColors.TextPrimary)
              }
              IconButton(
                { onIntent(MarketsIntent.OpenSearch) },
                Modifier.size(48.dp).semantics { contentDescription = "Search markets" },
              ) {
                Icon(FlareIcons.Search, null, tint = FlareColors.TextPrimary)
              }
            }
          },
        )
      }
    }
    AnimatedVisibility(
      !state.searching,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Column {
        FlareSegmentedControl(
          options = instruments,
          selectedOption = currentKey.instrument,
          onOptionSelected = { instrument ->
            // Return to the chip last used for that product.
            val target = sequence.indexOf(latest.currentKey(instrument)).coerceAtLeast(0)
            scope.launch { pagerState.animateScrollToPage(target) }
          },
          label = {
            when (it) {
              MarketInstrumentFilter.PERPETUALS -> "Perpetuals"
              MarketInstrumentFilter.SPOT -> "Spot"
              MarketInstrumentFilter.PREDICTIONS -> "Predictions"
            }
          },
          modifier = Modifier.padding(horizontal = 24.dp),
          // The pill only moves when a swipe crosses from one product's chips into the other's.
          indicatorPosition = {
            val position = pagerState.currentPage + pagerState.currentPageOffsetFraction
            val from = position.toInt().coerceIn(sequence.indices)
            val to = (from + 1).coerceAtMost(sequence.lastIndex)
            val start = instruments.indexOf(sequence[from].instrument)
            val end = instruments.indexOf(sequence[to].instrument)
            start + (end - start) * (position - from)
          },
        )
        MarketFilterChips(
          sequence,
          currentKey,
          pagerPosition = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
        ) { key ->
          scope.launch { pagerState.animateScrollToPage(sequence.indexOf(key)) }
        }
      }
    }
    if (state.searching) {
      Column(Modifier.padding(horizontal = 24.dp)) {
        MarketSearchResults(state, onIntent, onMarketClick, onPredictionClick)
      }
    } else {
      if (recentRoom != null) {
        Row(
          modifier =
            Modifier.fillMaxWidth()
              .padding(horizontal = 24.dp, vertical = 6.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(FlareColors.Surface)
              .clickable { onRejoinRecentRoom(recentRoom) }
              .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Box(Modifier.size(8.dp).clip(CircleShape).background(FlareColors.Positive))
          Column(Modifier.weight(1f)) {
            Text(
              "Rejoin ${recentRoom.marketSymbol ?: "live"} room · ${recentRoom.roomId}",
              color = FlareColors.TextPrimary,
              style = MaterialTheme.typography.labelMedium,
              maxLines = 1,
            )
            Text(
              "Tap to resume session and voice sync",
              color = FlareColors.TextSecondary,
              style = MaterialTheme.typography.labelSmall,
              maxLines = 1,
            )
          }
          IconButton(
            onClick = onDismissRecentRoom,
            modifier =
              Modifier.size(32.dp).semantics { contentDescription = "Dismiss rejoin room" },
          ) {
            Icon(
              FlareIcons.Close,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = FlareColors.TextSecondary,
            )
          }
        }
      }
      HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        key = { sequence[it].toString() },
      ) { index ->
        val key = sequence[index]
        if (key.instrument == MarketInstrumentFilter.PREDICTIONS) {
          val category = PredictionCategory.fromTag(key.category)
          val events =
            if (key.category == null) state.predictions.events
            else state.predictions.events.filter { it.category == category }
          PredictionEventsPage(
            events = events,
            loading = state.predictions.loading,
            offline = state.predictions.error != null,
            title = if (key.category == null) "All predictions" else category.label,
            listState = listStates.getValue(key),
            onPredictionClick = onPredictionClick,
          )
        } else {
          MarketPageContent(
            quotes = state.pageQuotes[key].orEmpty(),
            loading = state.loading,
            offline = state.error != null,
            assets = state.assets,
            key = key,
            listState = listStates.getValue(key),
            onIntent = onIntent,
            onMarketClick = onMarketClick,
          )
        }
      }
    }
  }
}

/** The title row becomes the field; Cancel returns to exactly where browsing left off. */
@Composable
private fun MarketSearchBar(query: String, onQuery: (String) -> Unit, onCancel: () -> Unit) {
  val focusRequester = remember { FocusRequester() }
  LaunchedEffect(Unit) { focusRequester.requestFocus() }
  Row(
    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    FlareSearchField(
      value = query,
      onValueChange = onQuery,
      placeholder = "Search all markets",
      leadingIcon = FlareIcons.Search,
      modifier = Modifier.weight(1f),
      focusRequester = focusRequester,
    )
    TextButton(onCancel) { Text("Cancel", color = FlareColors.Positive) }
  }
}

/**
 * One stop in the sequence: a product filtered by one chip, with its own scroll position. It takes
 * only what it shows, so a price tick recomposes the rows whose values changed and nothing else.
 */
@Composable
private fun MarketPageContent(
  quotes: List<MarketQuote>,
  loading: Boolean,
  offline: Boolean,
  assets: Map<String, xyz.mcxross.flare.data.AssetMetadata>,
  key: MarketPageKey,
  listState: LazyListState,
  onIntent: (MarketsIntent) -> Unit,
  onMarketClick: (String) -> Unit,
) {
  val title = marketSectionTitle(key.favoritesOnly, key.category)
  if (loading && quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      MarketSectionHeader(title, showPriceLabel = true)
      MarketListSkeleton(Modifier.semantics { contentDescription = "Loading markets" })
    }
  } else if (quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      EmptyState(
        title =
          when {
            offline -> "Market data unavailable"
            key.favoritesOnly -> "Your watchlist starts here"
            else -> "No markets here yet"
          },
        message =
          if (offline) ""
          else if (key.favoritesOnly) "Tap the star beside a market to follow it here."
          else "Swipe to see other markets.",
      )
    }
  } else {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      state = listState,
      contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
      item(contentType = "market-header") { MarketSectionHeader(title, showPriceLabel = true) }
      items(quotes, key = { it.market.id }, contentType = { "market-quote" }) { quote ->
        MarketQuoteRow(quote, assets[assetKey(quote.market.symbol)], onIntent, onMarketClick)
      }
    }
  }
}

/**
 * Stays in place above the pager and acts as its indicator: the chip in view follows the swipe, and
 * the row switches to the other product's chips as the swipe crosses into it.
 */
@Composable
private fun MarketFilterChips(
  sequence: List<MarketPageKey>,
  current: MarketPageKey,
  pagerPosition: () -> Float,
  onSelect: (MarketPageKey) -> Unit,
) {
  AnimatedContent(
    current.instrument,
    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
    label = "marketChips",
  ) { instrument ->
    // Remembered, so the chips see the same lists on every pass and only recompose for a new
    // selection.
    val chips = remember(sequence, instrument) { sequence.filter { it.instrument == instrument } }
    val first =
      remember(sequence, instrument) { sequence.indexOfFirst { it.instrument == instrument } }
    val labels =
      remember(chips) {
        chips.map { key ->
          when {
            key.favoritesOnly -> "Watchlist"
            key.category != null -> marketCategoryLabel(key.category)
            else -> "All"
          }
        }
      }
    FlareFilterChips(
      labels = labels,
      selectedIndex = chips.indexOf(current).coerceAtLeast(0),
      onSelect = { onSelect(chips[it]) },
      modifier = Modifier.padding(vertical = 4.dp),
      // The pill edge sits on the same 24dp gutter as the switch above it.
      contentPadding = PaddingValues(horizontal = 24.dp),
      // Pager position relative to this product's first chip; clamped at the crossing so the
      // pill waits on the last chip while the switch above carries the move.
      indicatorPosition = { pagerPosition() - first },
    )
  }
}

/** Perpetuals then spot, each ranked; an empty query shows the watchlist across both. */
@Composable
private fun MarketSearchResults(
  state: MarketsUiState,
  onIntent: (MarketsIntent) -> Unit,
  onMarketClick: (String) -> Unit,
  onPredictionClick: (eventId: String, marketId: String?) -> Unit,
) {
  val results = state.searchResults
  val listState = rememberLazyListState()
  val keyboard = LocalSoftwareKeyboardController.current
  LaunchedEffect(listState.isScrollInProgress) {
    if (listState.isScrollInProgress) keyboard?.hide()
  }
  val query = state.query.trim()
  if (results.isEmpty) {
    if (state.error != null && state.quotes.isEmpty()) {
      EmptyState("Market data unavailable", "")
    } else if (state.loading && state.quotes.isEmpty()) {
      MarketListSkeleton(Modifier.semantics { contentDescription = "Loading markets" })
    } else {
      EmptyState(
        title = if (query.isEmpty()) "Search every market" else "No markets match “$query”",
        message =
          if (query.isEmpty()) "Type a ticker, name, or category. Starred markets appear here."
          else "Try a ticker, asset name, or category.",
      )
    }
    return
  }
  LazyColumn(modifier = Modifier.fillMaxSize(), state = listState) {
    val firstSection =
      when {
        results.perpetuals.isNotEmpty() -> "Perpetuals"
        results.spot.isNotEmpty() -> "Spot"
        else -> "Predictions"
      }
    if (query.isEmpty())
      item(key = "watchlist-header", contentType = "market-header") {
        MarketSectionHeader("Your watchlist", showPriceLabel = true)
      }
    listOf("Perpetuals" to results.perpetuals, "Spot" to results.spot).forEach { (title, quotes) ->
      if (quotes.isEmpty()) return@forEach
      item(key = "section-$title", contentType = "market-header") {
        MarketSectionHeader(
          title,
          showPriceLabel = query.isNotEmpty() && title == firstSection,
          subdued = query.isEmpty(),
        )
      }
      items(quotes, key = { "search-${it.market.id}" }, contentType = { "market-quote" }) { quote ->
        MarketQuoteRow(quote, state.assets[assetKey(quote.market.symbol)], onIntent, onMarketClick)
      }
    }
    if (results.predictions.isNotEmpty()) {
      item(key = "section-Predictions", contentType = "market-header") {
        MarketSectionHeader("Predictions", showPriceLabel = false, subdued = query.isEmpty())
      }
      items(
        results.predictions,
        key = { "search-pred-${it.eventId}" },
        contentType = { "prediction-event" },
      ) { event ->
        PredictionEventRow(event, onPredictionClick)
        HorizontalDivider(color = FlareColors.BorderSubtle)
      }
    }
  }
}

@Composable
private fun PredictionEventsPage(
  events: List<PredictionEvent>,
  loading: Boolean,
  offline: Boolean,
  title: String,
  listState: LazyListState,
  onPredictionClick: (eventId: String, marketId: String?) -> Unit,
) {
  if (loading && events.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      MarketSectionHeader(title, showPriceLabel = false)
      MarketListSkeleton(Modifier.semantics { contentDescription = "Loading predictions" })
    }
  } else if (events.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      EmptyState(
        title = if (offline) "Predictions unavailable" else "No active events yet",
        message = if (offline) "" else "Try another category or search.",
      )
    }
  } else {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      state = listState,
      contentPadding = PaddingValues(horizontal = 24.dp, vertical = 4.dp),
    ) {
      item(contentType = "market-header") { MarketSectionHeader(title, showPriceLabel = false) }
      items(events, key = { it.eventId }, contentType = { "prediction-event" }) { event ->
        PredictionEventRow(event, onPredictionClick)
        HorizontalDivider(color = FlareColors.BorderSubtle)
      }
    }
  }
}

@Composable
private fun PredictionEventRow(
  event: PredictionEvent,
  onPredictionClick: (eventId: String, marketId: String?) -> Unit,
) {
  val primary = event.primaryMarket
  Row(
    Modifier.fillMaxWidth()
      .clickable { onPredictionClick(event.eventId, primary?.marketId) }
      .padding(vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (event.isLive) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(FlareColors.Positive))
        }
        Text(
          event.category.label,
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.TextSecondary,
        )
        if (event.volumeUsd > 0.0) {
          Text(
            "· Vol ${formatCompactUsd(event.volumeUsd)}",
            style = MaterialTheme.typography.labelSmall,
            color = FlareColors.TextTertiary,
          )
        }
      }
      Text(
        event.title,
        style = MaterialTheme.typography.titleSmall,
        color = FlareColors.TextPrimary,
        maxLines = 2,
      )
      primary?.let { option ->
        if (event.markets.size > 1) {
          Text(
            "${event.markets.size} outcomes · Lead: ${option.outcomeLabel ?: option.title}",
            style = MaterialTheme.typography.bodySmall,
            color = FlareColors.TextSecondary,
            maxLines = 1,
          )
        }
      }
    }
    primary?.let { option ->
      Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          "YES ${formatPredictionCents(option.yesPriceUsd)}",
          style = MaterialTheme.typography.labelLarge,
          color = FlareColors.Positive,
          modifier =
            Modifier.clip(RoundedCornerShape(8.dp))
              .background(FlareColors.Elevated)
              .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Text(
          "NO ${formatPredictionCents(option.noPriceUsd)}",
          style = MaterialTheme.typography.labelSmall,
          color = FlareColors.Negative,
        )
      }
    }
  }
}

@Composable
private fun MarketSectionHeader(title: String, showPriceLabel: Boolean, subdued: Boolean = false) {
  Row(
    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Bottom,
  ) {
    Text(
      title,
      style =
        if (subdued) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
      color = if (subdued) FlareColors.TextSecondary else FlareColors.TextPrimary,
    )
    if (showPriceLabel) {
      Text(
        "Price / 24h",
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextSecondary,
      )
    }
  }
}

/**
 * The row is handed only plain values, and its callbacks capture only the market's address, so it
 * skips entirely when a tick leaves what it shows unchanged.
 */
@Composable
private fun MarketQuoteRow(
  quote: MarketQuote,
  asset: xyz.mcxross.flare.data.AssetMetadata?,
  onIntent: (MarketsIntent) -> Unit,
  onMarketClick: (String) -> Unit,
) {
  val address = quote.market.id
  MarketListRow(
    asset = resolveMarketIdentity(quote.market, asset),
    price = formatPrice(quote.markPrice),
    delta = formatPercent(quote.changePercent24h),
    positive = quote.changePercent24h >= 0,
    favorite = quote.favorite,
    onClick = { onMarketClick(address) },
    onFavorite = { onIntent(MarketsIntent.ToggleFavorite(address)) },
    badgeText = if (quote.market.kind == MarketKind.SPOT) "SPOT" else null,
  )
}

internal fun marketCategoryLabel(category: String): String =
  when (category.trim().lowercase()) {
    "equity" -> "Equities"
    else -> category.trim().replaceFirstChar(Char::titlecase)
  }

internal fun marketSectionTitle(state: MarketsUiState): String =
  marketSectionTitle(state.favoritesOnly, state.selectedCategory)

internal fun marketSectionTitle(favoritesOnly: Boolean, category: String?): String =
  when {
    favoritesOnly -> "Your watchlist"
    category != null -> marketCategoryLabel(category)
    else -> "All markets"
  }
