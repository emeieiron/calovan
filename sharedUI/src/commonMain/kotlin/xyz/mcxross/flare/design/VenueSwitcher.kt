package xyz.mcxross.flare.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.di.VenueSetupStatus
import xyz.mcxross.flare.di.VenueSummary
import xyz.mcxross.flare.venue.VenueDescriptor

@Immutable
data class VenueSwitcherState(
  val activeVenueId: String,
  val activeVenueName: String,
  val summaries: List<VenueSummary>,
  val onOpenSheet: () -> Unit,
)

val LocalVenueSwitcher = staticCompositionLocalOf<VenueSwitcherState?> { null }

/** Compact dark capsule showing the active venue and opening the venue switcher sheet. */
@Composable
fun VenueSwitcherPill(modifier: Modifier = Modifier) {
  val switcher = LocalVenueSwitcher.current ?: return
  if (switcher.summaries.size <= 1) return
  val activeSummary = switcher.summaries.firstOrNull { it.venueId == switcher.activeVenueId }
  val dotColor =
    when (activeSummary?.setupStatus) {
      VenueSetupStatus.READY -> FlareColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> FlareColors.Warning
      VenueSetupStatus.NOT_CONFIGURED,
      null -> FlareColors.TextTertiary
    }
  Row(
    modifier =
      modifier
        .heightIn(min = 34.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(FlareColors.Elevated)
        .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(999.dp))
        .clickable(
          role = Role.Button,
          onClickLabel = "Switch venue",
          onClick = switcher.onOpenSheet,
        )
        .semantics { contentDescription = "Venue ${switcher.activeVenueName}. Switch venue" }
        .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
    Text(
      text = switcher.activeVenueName,
      style = MaterialTheme.typography.labelLarge,
      color = FlareColors.TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Icon(
      imageVector = FlareIcons.ChevronDown,
      contentDescription = null,
      tint = FlareColors.TextSecondary,
      modifier = Modifier.size(14.dp),
    )
  }
}

/** Bottom sheet listing every linked venue, its wallet/account status, and cached equity. */
@Composable
fun VenueSwitcherSheet(
  activeVenueId: String,
  summaries: List<VenueSummary>,
  onSelectVenue: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  FlareSheet(title = "Switch venue", onDismiss = onDismiss) {
    Text(
      text = "Each venue keeps its own wallet and trading accounts.",
      style = MaterialTheme.typography.bodyMedium,
      color = FlareColors.TextSecondary,
      modifier = Modifier.padding(bottom = 16.dp),
    )
    Column(
      modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      summaries.forEach { summary ->
        val isSelected = summary.venueId == activeVenueId
        VenueSwitcherCard(
          summary = summary,
          selected = isSelected,
          onClick = {
            if (!isSelected) onSelectVenue(summary.venueId)
            onDismiss()
          },
        )
      }
      Text(
        text = "Switching pauses live rooms and updates your active wallet.",
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextTertiary,
        modifier = Modifier.padding(top = 8.dp),
      )
    }
  }
}

@Composable
private fun VenueSwitcherCard(
  summary: VenueSummary,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  val borderColor =
    if (selected) FlareColors.Positive.copy(alpha = 0.5f) else FlareColors.BorderSubtle
  val containerColor = if (selected) FlareColors.Elevated else FlareColors.Surface
  val statusText = venueStatusLabel(summary)
  val statusColor =
    when (summary.setupStatus) {
      VenueSetupStatus.READY -> FlareColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> FlareColors.Warning
      VenueSetupStatus.NOT_CONFIGURED -> FlareColors.TextTertiary
    }
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(containerColor)
        .border(BorderStroke(1.dp, borderColor), shape)
        .clickable(
          role = Role.RadioButton,
          onClickLabel = "Switch to ${summary.descriptor.displayName}",
          onClick = onClick,
        )
        .semantics { this.selected = selected }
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
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = summary.descriptor.displayName,
          style = MaterialTheme.typography.titleMedium,
          color = FlareColors.TextPrimary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val chainBadge =
          if (summary.descriptor.chain.name.equals(summary.descriptor.displayName, ignoreCase = true)) {
            "HYPERCORE"
          } else {
            summary.descriptor.chain.name.uppercase()
          }
        InstrumentBadge(chainBadge)
      }
      Text(
        text = venueCapabilitiesSummary(summary.descriptor),
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
        val addressHint =
          summary.ownerAddress?.let { " · ${shortAddress(it)}" }.orEmpty()
        Text(
          text = "$statusText$addressHint",
          style = MaterialTheme.typography.labelSmall,
          color = statusColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
      summary.accountValueUsd?.let { equity ->
        Text(
          text = formatBalance(equity),
          style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
          color = FlareColors.TextPrimary,
        )
      }
      if (selected) {
        Icon(
          imageVector = FlareIcons.Check,
          contentDescription = "Active venue",
          tint = FlareColors.Positive,
          modifier = Modifier.size(18.dp),
        )
      } else {
        Spacer(Modifier.width(18.dp))
      }
    }
  }
}

private fun venueCapabilitiesSummary(descriptor: VenueDescriptor): String {
  val parts = buildList {
    add("Perps")
    if (descriptor.capabilities.spot) add("Spot")
    if (descriptor.capabilities.predictions) add("Predictions")
    if (descriptor.setup.openTradingAccount) add("Smart account")
  }
  return parts.joinToString(" · ")
}

private fun venueStatusLabel(summary: VenueSummary): String =
  when (summary.setupStatus) {
    VenueSetupStatus.READY -> "Ready"
    VenueSetupStatus.AWAITING_FUNDS -> "Add funds to trade"
    VenueSetupStatus.NEEDS_SETUP ->
      if (summary.descriptor.setup.openTradingAccount) "Finish trading account" else "Finish setup"
    VenueSetupStatus.NOT_CONFIGURED -> "Browse or set up"
  }
