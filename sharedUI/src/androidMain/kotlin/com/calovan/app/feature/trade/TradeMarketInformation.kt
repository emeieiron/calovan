package com.calovan.app.feature.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatCompact
import com.calovan.app.data.formatPrice
import com.calovan.app.data.formatQuantity
import com.calovan.app.design.CalovanTextButton
import com.calovan.app.design.DetailRow
import com.calovan.app.design.CalovanColors
import com.calovan.app.design.CalovanIcons
import com.calovan.app.design.SectionLabel
import com.calovan.app.venue.model.MarketKind
import com.calovan.app.venue.model.MarketTrade
import com.calovan.app.venue.model.OrderBookLevel

@Composable
internal fun CompactMicButton(
  muted: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .size(36.dp)
        .clip(CircleShape)
        .background(if (muted) CalovanColors.Elevated else CalovanColors.Positive)
        .then(
          if (muted) Modifier.border(1.dp, CalovanColors.BorderDefault, CircleShape) else Modifier,
        )
        .clickable(onClick = onClick)
        .semantics { contentDescription = if (muted) "Unmute microphone" else "Mute microphone" },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      if (muted) CalovanIcons.MicOff else CalovanIcons.Mic,
      contentDescription = null,
      modifier = Modifier.size(16.dp),
      tint = if (muted) CalovanColors.TextPrimary else Color.Black,
    )
  }
}

@Composable
internal fun MarketInformation(state: TradeUiState, showBook: Boolean, onToggleBook: () -> Unit) {
  val quote = state.quote ?: return
  val isSpot = quote.market.kind == MarketKind.SPOT
  SectionLabel("Market stats")
  if (isSpot) {
    DetailRow("24h volume", formatCompact(quote.volume24h))
    DetailRow("Base asset", quote.market.symbol)
    DetailRow("Quote asset", quote.market.displayName.substringAfter('/', "USDC").trim())
  } else {
    DetailRow("24h volume", formatCompact(quote.volume24h))
    DetailRow("Open interest", formatCompact(quote.openInterest))
    DetailRow(
      "Funding rate",
      quote.fundingRateBps?.let {
        "${formatQuantity(it / 100.0, 4)}%"
      } ?: "—",
    )
    DetailRow("Maximum leverage", "${quote.market.maxLeverage}×")
  }
  CalovanTextButton(
    if (showBook) "Hide order book" else "Order book & recent trades",
    onToggleBook,
    Modifier.fillMaxWidth().padding(top = 12.dp),
  )
  if (showBook) {
    Text(
      if (state.marketDetails.stale || state.marketDetails.orderBook == null) {
        "Order book unavailable"
      } else {
        "Live order book · best bid ${state.marketDetails.orderBook?.bestBid?.toDoubleOrNull()?.let(::formatPrice) ?: "—"} · best ask ${state.marketDetails.orderBook?.bestAsk?.toDoubleOrNull()?.let(::formatPrice) ?: "—"}"
      },
      color = CalovanColors.TextSecondary,
      style = MaterialTheme.typography.bodyMedium,
    )
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      OrderBookSide(
        label = "Bids",
        levels = state.marketDetails.orderBook?.bids.orEmpty().take(5),
        modifier = Modifier.weight(1f),
      )
      OrderBookSide(
        label = "Asks",
        levels = state.marketDetails.orderBook?.asks.orEmpty().take(5),
        modifier = Modifier.weight(1f),
      )
    }
    Text(
      "Recent trades",
      modifier = Modifier.padding(top = 20.dp),
      style = MaterialTheme.typography.labelMedium,
    )
    if (state.marketDetails.recentTrades.isEmpty()) {
      Text(
        "No recent trades",
        modifier = Modifier.padding(top = 8.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelSmall,
      )
    } else {
      state.marketDetails.recentTrades.take(8).forEach { trade ->
        RecentTradeRow(trade)
      }
    }
  }
}

@Composable
private fun RecentTradeRow(trade: MarketTrade) {
  val isBuy = trade.isBuy
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      if (isBuy) "B · Buy" else "S · Sell",
      modifier = Modifier.weight(1f),
      color = if (isBuy) CalovanColors.Positive else CalovanColors.Negative,
      style = MaterialTheme.typography.labelSmall,
    )
    Text(
      formatPrice(trade.price),
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.labelSmall,
    )
    Text(
      formatQuantity(trade.size),
      modifier = Modifier.weight(1f),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.labelSmall,
    )
  }
}

@Composable
private fun OrderBookSide(
  label: String,
  levels: List<OrderBookLevel>,
  modifier: Modifier = Modifier,
) {
  Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Row(
      Modifier.fillMaxWidth().padding(top = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("Price", style = MaterialTheme.typography.labelSmall, color = CalovanColors.TextSecondary)
      Text("Size", style = MaterialTheme.typography.labelSmall, color = CalovanColors.TextSecondary)
    }
    levels.forEach { level ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          level.price.toDoubleOrNull()?.let(::formatPrice) ?: "—",
          style = MaterialTheme.typography.labelSmall,
        )
        Text(
          level.size.toDoubleOrNull()?.let { formatQuantity(it) } ?: "—",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.labelSmall,
        )
      }
    }
    if (levels.isEmpty()) {
      Text(
        "—",
        modifier = Modifier.padding(top = 6.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
