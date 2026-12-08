package com.calovan.app.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calovan.app.data.formatBalance
import com.calovan.app.data.formatPrice
import com.calovan.app.di.VenueSetupStatus
import com.calovan.app.feature.trade.TradeVenueOption
import com.calovan.app.venue.model.MarketKind

/**
 * Compact venue pill placed in the Trade header. Tapping opens [TradeVenuePickerSheet] when the
 * asset trades on multiple venues; single-venue assets show a static venue indicator.
 */
@Composable
fun TradeVenueHeaderChip(
  venueName: String,
  status: VenueSetupStatus,
  canSwitch: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val dotColor =
    when (status) {
      VenueSetupStatus.READY -> CalovanColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> CalovanColors.Warning
      VenueSetupStatus.NOT_CONFIGURED -> CalovanColors.TextTertiary
    }
  val shape = RoundedCornerShape(999.dp)
  Row(
    modifier =
      modifier
        .heightIn(min = 32.dp)
        .clip(shape)
        .background(if (canSwitch) CalovanColors.Surface else CalovanColors.Surface.copy(alpha = 0.6f))
        .then(
          if (canSwitch) {
            Modifier.border(BorderStroke(1.dp, CalovanColors.BorderSubtle), shape)
              .clickable(
                role = Role.Button,
                onClickLabel = "Switch exchange",
                onClick = onClick,
              )
              .semantics { contentDescription = "Venue $venueName. Switch exchange" }
          } else {
            Modifier
          },
        )
        .padding(start = 10.dp, end = if (canSwitch) 8.dp else 10.dp, top = 5.dp, bottom = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
    Text(
      text = venueName,
      style = MaterialTheme.typography.labelMedium,
      color = if (canSwitch) CalovanColors.TextPrimary else CalovanColors.TextSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (canSwitch) {
      Icon(
        imageVector = CalovanIcons.ChevronDown,
        contentDescription = null,
        tint = CalovanColors.TextSecondary,
        modifier = Modifier.size(13.dp),
      )
    }
  }
}

/**
 * Trade-scoped venue picker comparing every exchange listing the current asset: live mark price,
 * funding rate, max leverage, open position badge, and your available balance on each venue.
 */
@Composable
fun TradeVenuePickerSheet(
  symbol: String,
  options: List<TradeVenueOption>,
  onSelect: (TradeVenueOption) -> Unit,
  onDismiss: () -> Unit,
) {
  CalovanSheet(title = "Trade $symbol on", onDismiss = onDismiss) {
    Text(
      text = "Switches chart, order book, margin, and execution atomically.",
      style = MaterialTheme.typography.bodySmall,
      color = CalovanColors.TextSecondary,
      modifier = Modifier.padding(bottom = 14.dp),
    )
    Column(
      modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      options.forEach { option ->
        TradeVenueOptionCard(
          option = option,
          onClick = {
            onSelect(option)
            onDismiss()
          },
        )
      }
    }
  }
}

@Composable
private fun TradeVenueOptionCard(
  option: TradeVenueOption,
  onClick: () -> Unit,
) {
  val listing = option.listing
  val shape = RoundedCornerShape(CalovanRadius.Md)
  val borderColor =
    if (option.isSelected) CalovanColors.Positive.copy(alpha = 0.55f) else CalovanColors.BorderSubtle
  val containerColor = if (option.isSelected) CalovanColors.Elevated else CalovanColors.Surface
  val dotColor =
    when (option.setupStatus) {
      VenueSetupStatus.READY -> CalovanColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> CalovanColors.Warning
      VenueSetupStatus.NOT_CONFIGURED -> CalovanColors.TextTertiary
    }
  val statusLabel =
    when {
      option.hasOpenPosition -> "Open position"
      option.setupStatus == VenueSetupStatus.READY ->
        option.availableToTradeUsd?.let { "${formatBalance(it)} available" } ?: "Ready"
      option.setupStatus == VenueSetupStatus.AWAITING_FUNDS ->
        when (option.venueId) {
          "hyperliquid" -> "Deposit USDC to trade"
          "phoenix" -> "Activate code or deposit USDC"
          else -> "Awaiting funds"
        }
      option.setupStatus == VenueSetupStatus.NEEDS_SETUP -> "Finish setup"
      else -> "Not set up"
    }

  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(containerColor)
        .border(BorderStroke(1.dp, borderColor), shape)
        .clickable(
          role = Role.RadioButton,
          onClickLabel = "Trade on ${option.venueDisplayName}",
          onClick = onClick,
        )
        .semantics { selected = option.isSelected }
        .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = option.venueDisplayName,
          style = MaterialTheme.typography.titleMedium,
          color = CalovanColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (option.isSelected) {
          InstrumentBadge("ACTIVE")
        }
        if (option.hasOpenPosition) {
          InstrumentBadge("POSITION")
        }
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Text(
          text = "${option.chainName} · $statusLabel",
          style = MaterialTheme.typography.bodySmall,
          color = CalovanColors.TextSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Column(
      horizontalAlignment = Alignment.End,
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = formatPrice(listing.markPrice),
        style = MaterialTheme.typography.titleMedium,
        color = CalovanColors.TextPrimary,
        maxLines = 1,
      )
      if (listing.kind == MarketKind.PERP) {
        Text(
          text = "Up to ${listing.maxLeverage}×",
          style = MaterialTheme.typography.labelSmall,
          color = CalovanColors.TextSecondary,
          maxLines = 1,
        )
      }
    }
  }
}
