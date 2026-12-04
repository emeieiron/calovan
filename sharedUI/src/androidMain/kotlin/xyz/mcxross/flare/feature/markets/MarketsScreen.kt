package xyz.mcxross.flare.feature.markets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.koin.compose.currentKoinScope
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import xyz.mcxross.flare.data.AssetMetadata
import xyz.mcxross.flare.data.MarketQuote
import xyz.mcxross.flare.data.assetKey
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.design.EmptyState
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSearchField
import xyz.mcxross.flare.design.MarketListRow
import xyz.mcxross.flare.design.MarketListSkeleton
import xyz.mcxross.flare.design.resolveMarketIdentity
import xyz.mcxross.flare.feature.predictions.PredictionBetTarget
import xyz.mcxross.flare.feature.predictions.PredictionFeedContent
import xyz.mcxross.flare.feature.trade.ActiveRoomController
import xyz.mcxross.flare.feature.trade.IntentTradeTarget
import xyz.mcxross.flare.feature.trade.JoinRoomSheet
import xyz.mcxross.flare.feature.trade.TradeRoomClient
import xyz.mcxross.flare.feature.trade.parseRoomInvite
import xyz.mcxross.flare.feature.trade.resolveRoomMarketQuote
import xyz.mcxross.flare.store.AppPreferences
import xyz.mcxross.flare.venue.model.MarketKind
import xyz.mcxross.flare.venue.model.PredictionEvent
import xyz.mcxross.flare.venue.model.formatCompactUsd
import xyz.mcxross.flare.venue.model.formatPredictionCents

@Composable
fun MarketsRoute(
  onMarketClick: (String) -> Unit,
  onMarketLongPress: (IntentTradeTarget) -> Unit = {},
  onPredictionClick: (eventId: String, marketId: String?) -> Unit = { _, _ -> },
  onPredictionBet: (PredictionBetTarget) -> Unit = {},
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

  Column(modifier = modifier.fillMaxSize().background(FlareColors.Canvas)) {
    if (state.searching) {
      Column(Modifier.padding(horizontal = 24.dp)) {
        MarketSearchBar(state.query, { onIntent(MarketsIntent.Search(it)) }, closeSearch)
      }
      Column(Modifier.padding(horizontal = 24.dp)) {
        MarketSearchResults(state, onIntent, onMarketClick, onPredictionClick)
      }
    } else {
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

      if (instruments.isNotEmpty()) {
        HorizontalPager(
          state = pagerState,
          modifier = Modifier.fillMaxSize(),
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
            )
          }
        }
      }
    }
  }
}

/**
 * Single typographic mode header (`Perps ▾ Spot Predictions`) with Room & Search actions.
 * Continuously interpolates title emphasis from the pager's live scroll offset, scales cleanly on
 * narrow screens so all modes stay on one line, and embeds the category dropdown directly into the
 * active mode title.
 */
@Composable
private fun MarketsModeHeader(
  instruments: List<MarketInstrumentFilter>,
  pagerState: PagerState,
  categoryOptions: (MarketInstrumentFilter) -> List<String>,
  selectedCategories: Map<MarketInstrumentFilter, String>,
  onSelectMode: (Int) -> Unit,
  onSelectCategory: (String?, MarketInstrumentFilter) -> Unit,
  onOpenJoinRoom: () -> Unit,
  onOpenSearch: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 8.dp)
        .heightIn(min = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    BoxWithConstraints(modifier = Modifier.weight(1f)) {
      val density = LocalDensity.current
      val textMeasurer = rememberTextMeasurer()
      val baseStyle = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium)
      val activePage =
        if (instruments.isEmpty()) 0 else pagerState.currentPage.coerceIn(instruments.indices)
      val modeItems = instruments.mapIndexed { index, instrument ->
        val options = categoryOptions(instrument)
        val hasFilter = options.size >= 2
        val isActive = index == activePage
        val selectedCategory = selectedCategories[instrument]
        val label =
          if (isActive && selectedCategory != null) {
            marketCategoryLabel(selectedCategory)
          } else {
            instrumentModeTitle(instrument)
          }
        ModeHeaderItem(
          index = index,
          instrument = instrument,
          label = label,
          options = options,
          hasFilter = hasFilter,
          isActive = isActive,
          selectedCategory = selectedCategory,
        )
      }
      val maxWidthPx = with(density) { (maxWidth - 4.dp).toPx() }.coerceAtLeast(1f)
      val fontSizeSp =
        remember(modeItems.map { it.label to it.hasFilter }, maxWidthPx, baseStyle) {
          val candidates = listOf(28, 26, 24, 22, 20, 18)
          candidates.firstOrNull { sp ->
            val style = baseStyle.copy(fontSize = sp.sp, lineHeight = (sp + 6).sp)
            val gapPx = with(density) { (sp * 0.56f).dp.toPx() }
            val chevronExtraPx =
              with(density) { (4.dp + (sp * 0.50f).coerceAtLeast(13f).dp).toPx() }
            val totalWidth =
              modeItems.foldIndexed(0f) { i, acc, item ->
                val textW = textMeasurer.measure(text = item.label, style = style).size.width
                val extra = if (item.hasFilter) chevronExtraPx else 0f
                val gap = if (i == 0) 0f else gapPx
                acc + gap + textW + extra
              }
            totalWidth <= maxWidthPx
          } ?: 18
        }
      val labelStyle = baseStyle.copy(fontSize = fontSizeSp.sp, lineHeight = (fontSizeSp + 6).sp)
      val itemSpacing = (fontSizeSp * 0.56f).dp
      val chevronSize = (fontSizeSp * 0.50f).coerceAtLeast(13f).dp

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
      ) {
        modeItems.forEach { item ->
          var menuExpanded by remember(item.instrument) { mutableStateOf(false) }
          val interaction = remember { MutableInteractionSource() }
          Box {
            Row(
              modifier =
                Modifier.semantics {
                    selected = item.isActive
                    contentDescription =
                      if (item.isActive && item.hasFilter) {
                        "${item.label}, filter categories"
                      } else {
                        item.label
                      }
                  }
                  .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Tab,
                  ) {
                    if (item.isActive && item.hasFilter) {
                      menuExpanded = true
                    } else {
                      onSelectMode(item.index)
                    }
                  }
                  .graphicsLayer {
                    val position = pagerState.currentPage + pagerState.currentPageOffsetFraction
                    val emphasis = (1f - abs(position - item.index)).coerceIn(0f, 1f)
                    alpha = 0.35f + 0.65f * emphasis
                  },
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = item.label,
                style = labelStyle,
                color = FlareColors.TextPrimary,
                maxLines = 1,
                softWrap = false,
              )
              if (item.hasFilter) {
                Icon(
                  imageVector = FlareIcons.ChevronDown,
                  contentDescription = null,
                  tint =
                    if (item.isActive && item.selectedCategory != null) FlareColors.Positive
                    else FlareColors.TextSecondary,
                  modifier = Modifier.size(chevronSize).padding(top = 1.dp),
                )
              }
            }
            if (item.isActive && item.hasFilter) {
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = FlareColors.Surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, FlareColors.BorderSubtle),
              ) {
                val allSelected = item.selectedCategory == null
                DropdownMenuItem(
                  text = {
                    Text(
                      text = "All ${instrumentModeTitle(item.instrument)}",
                      style = MaterialTheme.typography.bodyMedium,
                      color =
                        if (allSelected) FlareColors.TextPrimary else FlareColors.TextSecondary,
                    )
                  },
                  trailingIcon =
                    if (allSelected) {
                      {
                        Icon(
                          imageVector = FlareIcons.Check,
                          contentDescription = null,
                          tint = FlareColors.Positive,
                          modifier = Modifier.size(16.dp),
                        )
                      }
                    } else {
                      null
                    },
                  onClick = {
                    menuExpanded = false
                    onSelectCategory(null, item.instrument)
                  },
                )
                item.options.forEach { option ->
                  val isSelected = item.selectedCategory == option
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = marketCategoryLabel(option),
                        style = MaterialTheme.typography.bodyMedium,
                        color =
                          if (isSelected) FlareColors.TextPrimary else FlareColors.TextSecondary,
                      )
                    },
                    trailingIcon =
                      if (isSelected) {
                        {
                          Icon(
                            imageVector = FlareIcons.Check,
                            contentDescription = null,
                            tint = FlareColors.Positive,
                            modifier = Modifier.size(16.dp),
                          )
                        }
                      } else {
                        null
                      },
                    onClick = {
                      menuExpanded = false
                      onSelectCategory(option, item.instrument)
                    },
                  )
                }
              }
            }
          }
        }
      }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(
        onClick = onOpenJoinRoom,
        modifier = Modifier.size(44.dp).semantics { contentDescription = "Join live room" },
      ) {
        Icon(FlareIcons.Room, null, tint = FlareColors.TextPrimary)
      }
      IconButton(
        onClick = onOpenSearch,
        modifier = Modifier.size(44.dp).semantics { contentDescription = "Search markets" },
      ) {
        Icon(FlareIcons.Search, null, tint = FlareColors.TextPrimary)
      }
    }
  }
}

private data class ModeHeaderItem(
  val index: Int,
  val instrument: MarketInstrumentFilter,
  val label: String,
  val options: List<String>,
  val hasFilter: Boolean,
  val isActive: Boolean,
  val selectedCategory: String?,
)

private fun instrumentModeTitle(instrument: MarketInstrumentFilter): String =
  when (instrument) {
    MarketInstrumentFilter.PERPETUALS -> "Perps"
    MarketInstrumentFilter.SPOT -> "Spot"
    MarketInstrumentFilter.PREDICTIONS -> "Predictions"
  }

@Composable
private fun RecentRoomRejoinCard(
  recentRoom: RecentRoomBanner,
  onRejoin: () -> Unit,
  onDismiss: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(FlareColors.Surface)
        .clickable(onClick = onRejoin)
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
      onClick = onDismiss,
      modifier = Modifier.size(32.dp).semantics { contentDescription = "Dismiss rejoin room" },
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
 * One mode's markets. Starred markets are pinned above a subtle hairline and slide smoothly into or
 * out of the pinned group with `Modifier.animateItem()` when toggled.
 */
@Composable
private fun MarketPageContent(
  quotes: List<MarketQuote>,
  loading: Boolean,
  offline: Boolean,
  assets: Map<String, AssetMetadata>,
  showKind: Boolean,
  favoriteOverrides: Map<String, Boolean>,
  listState: LazyListState,
  onToggleFavorite: (MarketQuote) -> Unit,
  onMarketClick: (String) -> Unit,
  onMarketLongPress: (MarketQuote) -> Unit,
) {
  if (loading && quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      MarketListSkeleton(Modifier.semantics { contentDescription = "Loading markets" })
    }
  } else if (quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
      EmptyState(
        title = if (offline) "Market data unavailable" else "No markets here yet",
        message = if (offline) "" else "Swipe to see other markets.",
      )
    }
  } else {
    val pinned = quotes.filter { favoriteOverrides[it.market.id] ?: it.favorite }
    val rest = quotes.filterNot { favoriteOverrides[it.market.id] ?: it.favorite }
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      state = listState,
      contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 16.dp),
    ) {
      items(pinned, key = { it.market.id }, contentType = { "market-quote" }) { quote ->
        MarketQuoteRow(
          quote = quote,
          asset = assets[assetKey(quote.market.symbol)],
          favorite = true,
          showKind = showKind,
          onFavorite = { onToggleFavorite(quote) },
          onMarketClick = onMarketClick,
          onMarketLongPress = { onMarketLongPress(quote) },
          modifier = Modifier.animateItem().background(FlareColors.Canvas),
        )
      }
      if (pinned.isNotEmpty() && rest.isNotEmpty()) {
        item(key = "pinned-divider", contentType = "divider") {
          HorizontalDivider(
            modifier = Modifier.animateItem().padding(vertical = 6.dp),
            color = FlareColors.BorderSubtle,
          )
        }
      }
      items(rest, key = { it.market.id }, contentType = { "market-quote" }) { quote ->
        MarketQuoteRow(
          quote = quote,
          asset = assets[assetKey(quote.market.symbol)],
          favorite = false,
          showKind = showKind,
          onFavorite = { onToggleFavorite(quote) },
          onMarketClick = onMarketClick,
          onMarketLongPress = { onMarketLongPress(quote) },
          modifier = Modifier.animateItem().background(FlareColors.Canvas),
        )
      }
    }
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
        MarketQuoteRow(
          quote = quote,
          asset = state.assets[assetKey(quote.market.symbol)],
          favorite = quote.favorite,
          showKind = true,
          onFavorite = { onIntent(MarketsIntent.ToggleFavorite(quote.market.id)) },
          onMarketClick = onMarketClick,
          showSpotBadge = true,
        )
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
  asset: AssetMetadata?,
  favorite: Boolean,
  showKind: Boolean,
  onFavorite: () -> Unit,
  onMarketClick: (String) -> Unit,
  modifier: Modifier = Modifier,
  onMarketLongPress: (() -> Unit)? = null,
  showSpotBadge: Boolean = false,
) {
  val address = quote.market.id
  MarketListRow(
    asset = resolveMarketIdentity(quote.market, asset),
    price = formatPrice(quote.markPrice),
    delta = formatPercent(quote.changePercent24h),
    positive = quote.changePercent24h >= 0,
    favorite = favorite,
    onClick = { onMarketClick(address) },
    onFavorite = onFavorite,
    modifier = modifier,
    badgeText = if (showSpotBadge && quote.market.kind == MarketKind.SPOT) "SPOT" else null,
    showKind = showKind,
    onLongPress = onMarketLongPress,
  )
}
