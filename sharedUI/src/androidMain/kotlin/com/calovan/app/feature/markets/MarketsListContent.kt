package com.calovan.app.feature.markets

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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calovan.app.data.AssetMetadata
import com.calovan.app.data.MarketQuote
import com.calovan.app.data.assetKey
import com.calovan.app.data.formatPercent
import com.calovan.app.data.formatPrice
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.CalovanRadius
import com.calovan.app.design.CalovanSearchField
import com.calovan.app.design.EmptyState
import com.calovan.app.design.MarketListRow
import com.calovan.app.design.MarketListSkeleton
import com.calovan.app.design.resolveMarketIdentity
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.PredictionEvent
import com.calovan.app.venue.model.formatCompactUsd
import com.calovan.app.venue.model.formatPredictionCents

@Composable
internal fun RecentRoomRejoinCard(
  recentRoom: RecentRoomBanner,
  onRejoin: () -> Unit,
  onDismiss: () -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(CalovanRadius.Md))
        .background(CalovanColors.Surface)
        .clickable(onClick = onRejoin)
        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(CalovanColors.Positive))
    Column(Modifier.weight(1f)) {
      Text(
        "Rejoin ${recentRoom.marketSymbol ?: "live"} room · ${recentRoom.roomId}",
        color = CalovanColors.TextPrimary,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
      )
      Text(
        "Tap to resume session and voice sync",
        color = CalovanColors.TextSecondary,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
      )
    }
    IconButton(
      onClick = onDismiss,
      modifier = Modifier.size(32.dp).semantics { contentDescription = "Dismiss rejoin room" },
    ) {
      Icon(
        CalovanIcons.Close,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = CalovanColors.TextSecondary,
      )
    }
  }
}

/** The title row becomes the field; Cancel returns to exactly where browsing left off. */
@Composable
internal fun MarketSearchBar(query: String, onQuery: (String) -> Unit, onCancel: () -> Unit) {
  val focusRequester = remember { FocusRequester() }
  LaunchedEffect(Unit) { focusRequester.requestFocus() }
  Row(
    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    CalovanSearchField(
      value = query,
      onValueChange = onQuery,
      placeholder = "Search all markets",
      leadingIcon = CalovanIcons.Search,
      modifier = Modifier.weight(1f),
      focusRequester = focusRequester,
    )
    CalovanTextButton("Cancel", onCancel)
  }
}

/**
 * One mode's markets. Starred markets are pinned above a subtle hairline and slide smoothly into or
 * out of the pinned group with `Modifier.animateItem()` when toggled.
 */
@Composable
internal fun MarketPageContent(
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
  topInset: Dp = 0.dp,
) {
  if (loading && quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(top = topInset).padding(horizontal = 24.dp)) {
      MarketListSkeleton(Modifier.semantics { contentDescription = "Loading markets" })
    }
  } else if (quotes.isEmpty()) {
    Column(Modifier.fillMaxSize().padding(top = topInset).padding(horizontal = 24.dp)) {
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
      contentPadding =
        PaddingValues(start = 24.dp, end = 24.dp, top = topInset + 4.dp, bottom = 16.dp),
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
          modifier = Modifier.animateItem().background(CalovanColors.Canvas),
        )
      }
      if (pinned.isNotEmpty() && rest.isNotEmpty()) {
        item(key = "pinned-divider", contentType = "divider") {
          HorizontalDivider(
            modifier = Modifier.animateItem().padding(vertical = 6.dp),
            color = CalovanColors.BorderSubtle,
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
          modifier = Modifier.animateItem().background(CalovanColors.Canvas),
        )
      }
    }
  }
}

/** Perpetuals then spot, each ranked; an empty query shows the watchlist across both. */
@Composable
internal fun MarketSearchResults(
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
        HorizontalDivider(color = CalovanColors.BorderSubtle)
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
          Box(Modifier.size(6.dp).clip(CircleShape).background(CalovanColors.Positive))
        }
        Text(
          event.category.label,
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextSecondary,
        )
        if (event.volumeUsd > 0.0) {
          Text(
            "· Vol ${formatCompactUsd(event.volumeUsd)}",
            style = MaterialTheme.typography.labelSmall,
            color = CalovanColors.TextTertiary,
          )
        }
      }
      Text(
        event.title,
        style = MaterialTheme.typography.titleSmall,
        color = CalovanColors.TextPrimary,
        maxLines = 2,
      )
      primary?.let { option ->
        if (event.markets.size > 1) {
          Text(
            "${event.markets.size} outcomes · Lead: ${option.outcomeLabel ?: option.title}",
            style = MaterialTheme.typography.bodySmall,
            color = CalovanColors.TextSecondary,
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
          color = CalovanColors.Positive,
          modifier =
            Modifier.clip(RoundedCornerShape(CalovanRadius.Xs))
              .background(CalovanColors.Elevated)
              .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Text(
          "NO ${formatPredictionCents(option.noPriceUsd)}",
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.Negative,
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
      color = if (subdued) CalovanColors.TextSecondary else CalovanColors.TextPrimary,
    )
    if (showPriceLabel) {
      Text(
        "Price / 24h",
        style = MaterialTheme.typography.bodySmall,
        color = CalovanColors.TextSecondary,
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
