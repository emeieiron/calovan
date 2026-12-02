package xyz.mcxross.flare.feature.portfolio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.abs
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.InstrumentBadge
import xyz.mcxross.flare.design.SectionLabel
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.di.VenueSetupStatus

@Composable
fun UnifiedPortfolioScreen(
  viewModel: UnifiedPortfolioViewModel,
  onOpenVenuePortfolio: (venueId: String, openDeposit: Boolean) -> Unit,
  onOpenVenueAccount: (venueId: String, receive: Boolean) -> Unit,
  onOpenVenueSetup: (venueId: String) -> Unit,
  onOpenWalletSetup: () -> Unit,
  onOpenPosition: (venueId: String, marketId: String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()

  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(FlareColors.Canvas)
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 24.dp, vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = "Portfolio",
        style = MaterialTheme.typography.labelLarge,
        color = FlareColors.TextSecondary,
      )
      Text(
        text = state.totalEquityUsd?.let(::formatBalance) ?: "$0.00",
        style = MaterialTheme.typography.displaySmall,
        color = FlareColors.TextPrimary,
      )
      if (state.anyConfiguredVenue) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          if (abs(state.totalUnrealizedPnlUsd) >= 0.005) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                "Open P&L",
                style = MaterialTheme.typography.bodySmall,
                color = FlareColors.TextSecondary,
              )
              Text(
                formatSignedBalance(state.totalUnrealizedPnlUsd),
                style = MaterialTheme.typography.bodySmall,
                color =
                  if (state.totalUnrealizedPnlUsd >= 0.0) FlareColors.Positive
                  else FlareColors.Negative,
              )
            }
          }
          if (state.totalAvailableToTradeUsd > 0.0) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                "Available",
                style = MaterialTheme.typography.bodySmall,
                color = FlareColors.TextSecondary,
              )
              Text(
                formatBalance(state.totalAvailableToTradeUsd),
                style = MaterialTheme.typography.bodySmall,
                color = FlareColors.TextPrimary,
              )
            }
          }
        }
      }
    }

    if (!state.anyConfiguredVenue) {
      Column(
        modifier =
          Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(FlareColors.Surface)
            .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text("No wallet set up yet", style = MaterialTheme.typography.titleMedium)
        Text(
          "Create or import one Flare recovery phrase to trade across Decibel, Hyperliquid, and Jupiter.",
          style = MaterialTheme.typography.bodySmall,
          color = FlareColors.TextSecondary,
        )
        FlareButton(
          text = "Set up wallet",
          onClick = onOpenWalletSetup,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      SectionLabel("Venues")
      state.venueCards.forEach { card ->
        VenuePortfolioCardView(
          card = card,
          onOpenPortfolio = { openDeposit -> onOpenVenuePortfolio(card.venueId, openDeposit) },
          onOpenAccount = { receive -> onOpenVenueAccount(card.venueId, receive) },
          onSetup = { onOpenVenueSetup(card.venueId) },
        )
      }
    }

    if (state.positions.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Open positions")
        state.positions.forEach { item ->
          MultiVenuePositionCard(
            item = item,
            onClick = { onOpenPosition(item.venueId, item.position.marketId) },
          )
        }
      }
    }

    if (state.spotBalances.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Spot balances")
        state.spotBalances.forEach { item ->
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(FlareColors.Surface)
                .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  item.balance.symbol.ifBlank { item.balance.assetId },
                  style = MaterialTheme.typography.titleMedium,
                )
                InstrumentBadge(item.venueDisplayName)
              }
              Text(
                formatQuantity(item.balance.amount, 4),
                style = MaterialTheme.typography.bodySmall,
                color = FlareColors.TextSecondary,
              )
            }
            Text(
              formatBalance(item.balance.valueUsd),
              style = MaterialTheme.typography.titleMedium,
            )
          }
        }
      }
    }

    Spacer(Modifier.height(16.dp))
  }
}

@Composable
private fun VenuePortfolioCardView(
  card: VenuePortfolioCard,
  onOpenPortfolio: (openDeposit: Boolean) -> Unit,
  onOpenAccount: (receive: Boolean) -> Unit,
  onSetup: () -> Unit,
) {
  val dotColor =
    when (card.setupStatus) {
      VenueSetupStatus.READY -> FlareColors.Positive
      VenueSetupStatus.AWAITING_FUNDS,
      VenueSetupStatus.NEEDS_SETUP -> FlareColors.Warning
      VenueSetupStatus.NOT_CONFIGURED -> FlareColors.TextTertiary
    }
  val shape = RoundedCornerShape(16.dp)
  Column(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(FlareColors.Surface)
        .border(BorderStroke(1.dp, FlareColors.BorderSubtle), shape)
        .clickable {
          if (card.hasWallet && card.setupStatus != VenueSetupStatus.NEEDS_SETUP) {
            onOpenPortfolio(false)
          } else {
            onSetup()
          }
        }
        .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
          Text(card.displayName, style = MaterialTheme.typography.titleMedium)
          Text(
            card.descriptor.chainSubtitle,
            style = MaterialTheme.typography.labelSmall,
            color = FlareColors.TextTertiary,
          )
        }
        Text(
          card.ownerAddress?.let(::shortAddress) ?: "Not configured",
          style = MaterialTheme.typography.bodySmall,
          color = FlareColors.TextSecondary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = card.equityUsd?.let(::formatBalance) ?: if (card.hasWallet) "—" else "",
          style = MaterialTheme.typography.titleMedium,
        )
        if (card.openPositionCount > 0) {
          Text(
            "${card.openPositionCount} open",
            style = MaterialTheme.typography.labelSmall,
            color = FlareColors.Positive,
          )
        }
      }
      Icon(
        FlareIcons.ChevronRight,
        contentDescription = null,
        tint = FlareColors.TextTertiary,
        modifier = Modifier.size(16.dp),
      )
    }

    card.actionHint?.let { hint ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
          modifier =
            Modifier.clip(RoundedCornerShape(999.dp))
              .background(FlareColors.Positive.copy(alpha = 0.14f))
              .clickable {
                when {
                  !card.hasWallet || card.setupStatus == VenueSetupStatus.NEEDS_SETUP -> onSetup()
                  card.descriptor.capabilities.inAppDeposit &&
                    card.setupStatus == VenueSetupStatus.READY -> onOpenPortfolio(true)
                  card.setupStatus == VenueSetupStatus.AWAITING_FUNDS -> onOpenAccount(true)
                  else -> onOpenAccount(false)
                }
              }
              .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
          Text(hint, style = MaterialTheme.typography.labelMedium, color = FlareColors.Positive)
        }
        if (card.hasWallet) {
          Box(
            modifier =
              Modifier.clip(RoundedCornerShape(999.dp))
                .background(FlareColors.Elevated)
                .clickable { onOpenAccount(true) }
                .padding(horizontal = 12.dp, vertical = 7.dp),
          ) {
            Text(
              "Receive",
              style = MaterialTheme.typography.labelMedium,
              color = FlareColors.TextSecondary,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun MultiVenuePositionCard(
  item: MultiVenuePositionItem,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(16.dp)
  val sideColor = if (item.position.isLong) FlareColors.Positive else FlareColors.Negative
  val pnlColor = if (item.unrealizedPnlUsd >= 0.0) FlareColors.Positive else FlareColors.Negative
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .clip(shape)
        .background(FlareColors.Surface)
        .border(BorderStroke(1.dp, FlareColors.BorderSubtle), shape)
        .clickable(onClick = onClick)
        .padding(14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(item.symbol, style = MaterialTheme.typography.titleMedium)
        Text(
          text =
            if (item.position.isLong) "Long ${item.position.leverage}×"
            else "Short ${item.position.leverage}×",
          style = MaterialTheme.typography.labelSmall,
          color = sideColor,
        )
        InstrumentBadge(item.venueDisplayName)
      }
      Text(
        text =
          "Size ${item.position.absoluteSize} · Entry ${formatPrice(item.position.entryPrice)}",
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Column(horizontalAlignment = Alignment.End) {
      Text(
        formatSignedBalance(item.unrealizedPnlUsd),
        style = MaterialTheme.typography.titleMedium,
        color = pnlColor,
      )
      Text(
        formatPrice(item.markPrice),
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextSecondary,
      )
    }
  }
}
