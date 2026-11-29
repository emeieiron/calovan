package xyz.mcxross.flare.feature.portfolio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.valentinilk.shimmer.shimmer
import kotlin.math.abs
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatCount
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.design.DetailRow
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.FlareSkeletonBox
import xyz.mcxross.flare.design.FlareTopBar
import xyz.mcxross.flare.design.LocalFinishSetup
import xyz.mcxross.flare.design.rememberFlareShimmer
import xyz.mcxross.flare.design.shortAddress
import xyz.mcxross.flare.venue.model.ActionKind

internal enum class PortfolioPage(val title: String) {
  OVERVIEW("Portfolio"),
  POSITIONS("Positions"),
  PREDICTIONS("Predictions"),
  HOLDINGS("Holdings"),
  VAULTS("Vaults"),
  VAULT_DETAIL("Vault details"),
  HISTORY("Performance"),
  REWARDS("Rewards");

  val depth: Int
    get() =
      when (this) {
        OVERVIEW -> 0
        VAULT_DETAIL -> 2
        else -> 1
      }
}

@Composable
internal fun PortfolioOverview(
  state: PortfolioUiState,
  expanded: Boolean,
  onExpand: () -> Unit,
  onIntent: (PortfolioIntent) -> Unit,
  onPage: (PortfolioPage) -> Unit,
) {
  val overview = state.account.overview
  FlareTopBar("Portfolio")
  Column(
    Modifier.fillMaxWidth()
      .clickable(
        role = Role.Button,
        onClickLabel = if (expanded) "Collapse balance breakdown" else "Expand balance breakdown",
        onClick = onExpand,
      ),
  ) {
    Row(
      Modifier.fillMaxWidth().padding(vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        "Account value",
        style = MaterialTheme.typography.bodyMedium,
        color = FlareColors.TextSecondary,
      )
      Icon(
        if (expanded) FlareIcons.ChevronUp else FlareIcons.ChevronDown,
        contentDescription = null,
        tint = FlareColors.TextSecondary,
      )
    }
    if (overview == null && state.account.error == null)
      PortfolioShimmer(Modifier.padding(vertical = 8.dp), balance = true)
    else
      Text(
        if (!state.balanceIncomplete && (overview != null || state.spotHoldings.isNotEmpty()))
          formatBalance(state.totalBalance)
        else "—",
        style = MaterialTheme.typography.displayMedium,
      )
  }
  if (overview == null && state.account.error != null) QuietPortfolioMessage("Account unavailable")
  else if (overview != null && (state.account.stale || state.balanceIncomplete)) {
    Text(
      "Last known data",
      Modifier.padding(top = 4.dp),
      style = MaterialTheme.typography.bodySmall,
      color = FlareColors.TextTertiary,
    )
  }
  AnimatedVisibility(expanded) {
    Column(Modifier.padding(top = 12.dp)) {
      DetailRow("Trading equity", overview?.equity?.let(::formatBalance) ?: "—")
      DetailRow("Trading collateral", overview?.balances?.collateral?.let(::formatBalance) ?: "—")
      if (state.capabilities.spot)
        DetailRow(
          "Spot assets",
          if (overview?.balances?.spot != null || state.spotHoldings.isNotEmpty())
            formatBalance(state.totalSpotValue)
          else "—",
        )
      if (state.vaultsAvailable)
        DetailRow("Free vault equity", overview?.vaultEquity?.let(::formatBalance) ?: "—")
      // Collateral the venue credits below full value states the credit, not a figure we derived.
      overview?.secondaryCollateral.orEmpty().forEach { collateral ->
        DetailRow(
          collateral.name,
          "${formatBalance(collateral.valueUsd)} · counts at ${formatQuantity(collateral.creditPercent, 2)}%",
        )
      }
      DetailRow(
        "Margin ratio",
        overview?.let { "${formatQuantity(it.marginRatio * 100, 2)}%" } ?: "—",
      )
      Text(
        "Trading collateral is included in trading equity.",
        Modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.bodySmall,
        color = FlareColors.TextSecondary,
      )
    }
  }
  Row(
    Modifier.fillMaxWidth().padding(top = 20.dp),
    horizontalArrangement = Arrangement.spacedBy(24.dp),
  ) {
    PortfolioMetric(
      "Available to trade",
      overview?.availableToTrade?.let(::formatBalance) ?: "—",
      Modifier.weight(1f),
    )
    PortfolioMetric(
      "Unrealized P&L",
      overview?.unrealizedPnl?.let(::formatSignedBalance) ?: "—",
      Modifier.weight(1f),
    )
  }
  Row(
    Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    val setupNeed = state.setupNeed
    val finishSetup = LocalFinishSetup.current
    if (setupNeed != null)
      FlareButton(setupNeed.actionLabel, { finishSetup(setupNeed) }, Modifier.weight(1f))
    else if (
      state.profile.ownerAddress != null &&
        state.capabilities.unavailableReason(ActionKind.FUNDS) == null
    )
      FlareButton(
        "Transfer",
        { onIntent(PortfolioIntent.OpenFunding(FundingMode.DEPOSIT)) },
        Modifier.weight(1f),
      )
    FlareButton(
      "Performance",
      { onPage(PortfolioPage.HISTORY) },
      Modifier.weight(1f),
      style = FlareButtonStyle.OUTLINE,
    )
  }
  val position =
    state.account.positions.maxByOrNull { abs(it.size.toDoubleOrNull() ?: 0.0) * it.entryPrice }
  PortfolioDestination(
    "Positions",
    state.account.positions.size.takeIf { overview != null }?.toString(),
    { onPage(PortfolioPage.POSITIONS) },
  ) {
    if (position != null) {
      val size = position.size.toDoubleOrNull()
      val pnl =
        state.markPrices[position.marketId]?.let { mark ->
          size?.let { (mark - position.entryPrice) * it }
        }
      PreviewValue(
        state.marketSymbols[position.marketId] ?: shortAddress(position.marketId),
        pnl?.let(::formatSignedBalance) ?: "—",
        if (position.marketId in state.closingPositions) "Closing…"
        else "${if (position.isLong) "Long" else "Short"} ${formatQuantity(abs(size ?: 0.0))}",
        valueColor =
          when {
            pnl == null || abs(pnl) < FLAT_PNL -> FlareColors.TextSecondary
            pnl > 0 -> FlareColors.Positive
            else -> FlareColors.Negative
          },
      )
    } else PositionsEmptyState(state)
  }
  if (state.predictionsAvailable) {
    val claimableCount = state.predictionPositions.count { it.claimable && !it.claimed }
    val predCountLabel =
      when {
        claimableCount > 0 -> "$claimableCount to claim"
        state.predictionPositions.isNotEmpty() -> "${state.predictionPositions.size} active"
        else -> null
      }
    val topPrediction =
      state.predictionPositions.firstOrNull { it.claimable && !it.claimed }
        ?: state.predictionPositions.maxByOrNull { it.valueUsd }
    PortfolioDestination("Predictions", predCountLabel, { onPage(PortfolioPage.PREDICTIONS) }) {
      if (topPrediction != null) {
        val valueText =
          if (topPrediction.claimable && !topPrediction.claimed) {
            "Claim ${formatBalance(topPrediction.payoutUsd)}"
          } else {
            formatSignedBalance(topPrediction.pnlUsd)
          }
        PreviewValue(
          topPrediction.eventTitle,
          valueText,
          "${topPrediction.side.label} · ${formatQuantity(topPrediction.contracts)} shares",
          valueColor =
            when {
              topPrediction.claimable && !topPrediction.claimed -> FlareColors.Positive
              topPrediction.pnlUsd > 0 -> FlareColors.Positive
              topPrediction.pnlUsd < 0 -> FlareColors.Negative
              else -> FlareColors.TextSecondary
            },
        )
      } else {
        QuietPortfolioMessage("No prediction positions")
      }
    }
  }
  val assets =
    state.spotHoldings.filter { it.quantity > 0 }.map { it.symbol.uppercase() }.distinct().size
  PortfolioDestination(
    "Holdings",
    if (overview != null) "$assets ${if (assets == 1) "asset" else "assets"}" else null,
    { onPage(PortfolioPage.HOLDINGS) },
  ) {
    when (val preview = state.holdingsPreview) {
      HoldingsPreview.Loading -> PortfolioShimmer(rows = 1)
      HoldingsPreview.NoneHeld -> QuietPortfolioMessage("No assets held")
      is HoldingsPreview.Holding ->
        PreviewValue(
          preview.symbol,
          preview.valueUsd?.let(::formatBalance) ?: "—",
          preview.subtitle,
        )
    }
  }
  if (state.vaultsAvailable)
    PortfolioDestination(
      "Vaults",
      state.accountVaults.size
        .takeIf { it > 0 }
        ?.let { "$it ${if (it == 1) "vault" else "vaults"}" },
      { onPage(PortfolioPage.VAULTS) },
    ) {
      if (!state.vaultsLoaded && state.vaultsError == null) PortfolioShimmer(rows = 1)
      else
        PreviewValue(
          "Invested",
          if (state.vaultsLoaded) formatBalance(state.accountVaults.sumOf { it.value }) else "—",
          if (state.vaultsLoaded && state.vaultsError != null) "Last updated earlier" else null,
        )
    }
  if (state.rewardsAvailable && state.rewardPointsName == null) {
    // Without reward points, the card is the account's fee tier.
    val feeTier = state.rewards?.feeTier
    PortfolioDestination("Fees & referrals", feeTier?.name, { onPage(PortfolioPage.REWARDS) }) {
      if (!state.rewardsLoaded && !state.rewardsError && feeTier == null) PortfolioShimmer(rows = 1)
      else
        PreviewValue(
          "Taker · maker",
          feeTier?.let { "${feeRate(it.perp.takerRate)} · ${feeRate(it.perp.makerRate)}" } ?: "—",
          null,
        )
    }
  } else if (state.rewardsAvailable)
    PortfolioDestination("Rewards", state.rewards?.tier?.name, { onPage(PortfolioPage.REWARDS) }) {
      val points = state.rewards?.points
      if (!state.rewardsLoaded && !state.rewardsError && points == null) PortfolioShimmer(rows = 1)
      else
        PreviewValue(
          state.rewardPointsName ?: "Points",
          points?.let { formatCount(it.total) } ?: "—",
          null,
        )
    }
}

@Composable
private fun PortfolioDestination(
  title: String,
  count: String?,
  onClick: () -> Unit,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    Modifier.fillMaxWidth()
      .clickable(role = Role.Button, onClickLabel = "View $title", onClick = onClick)
      .padding(vertical = 20.dp),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
      if (count != null)
        Text(count, style = MaterialTheme.typography.bodySmall, color = FlareColors.TextSecondary)
      Icon(
        FlareIcons.ChevronRight,
        null,
        tint = FlareColors.TextTertiary,
        modifier = Modifier.size(20.dp),
      )
    }
    Spacer(Modifier.height(12.dp))
    content()
  }
  HorizontalDivider(color = FlareColors.BorderSubtle)
}

@Composable
private fun PreviewValue(
  label: String,
  value: String,
  subtitle: String? = null,
  valueColor: Color = FlareColors.TextPrimary,
) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Column(Modifier.weight(1f)) {
      Text(label, style = MaterialTheme.typography.bodyMedium)
      if (subtitle != null)
        Text(
          subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = FlareColors.TextSecondary,
        )
    }
    Text(value, style = MaterialTheme.typography.labelLarge, color = valueColor)
  }
}

@Composable
internal fun SectionLabel(title: String) {
  Text(
    title,
    Modifier.padding(top = 24.dp, bottom = 8.dp),
    style = MaterialTheme.typography.titleMedium,
  )
}

@Composable
internal fun QuietPortfolioMessage(message: String) {
  Text(
    message,
    Modifier.fillMaxWidth().padding(vertical = 12.dp),
    color = FlareColors.TextSecondary,
    style = MaterialTheme.typography.bodyMedium,
  )
}

@Composable
internal fun PortfolioShimmer(
  modifier: Modifier = Modifier,
  balance: Boolean = false,
  rows: Int = 2,
) {
  Column(
    modifier.fillMaxWidth().shimmer(rememberFlareShimmer()).semantics {
      contentDescription = "Loading portfolio data"
    },
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (balance) FlareSkeletonBox(Modifier.width(200.dp).height(56.dp))
    else
      repeat(rows) {
        Row(
          Modifier.fillMaxWidth().padding(vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          FlareSkeletonBox(Modifier.width(120.dp).height(20.dp))
          FlareSkeletonBox(Modifier.width(72.dp).height(20.dp))
        }
      }
  }
}

@Composable
internal fun PortfolioMetric(label: String, value: String, modifier: Modifier = Modifier) {
  Column(modifier) {
    Text(
      label,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.labelSmall,
    )
    Text(value, style = MaterialTheme.typography.labelMedium)
  }
}

/** A fee rate as a percentage of notional, with a rebate shown as negative. */
internal fun feeRate(rate: Double): String =
  (if (rate < 0) "−" else "") + formatQuantity(abs(rate) * 100, 4) + "%"

/** Below this, a position's profit and loss rounds to nothing and reads as flat. */
internal const val FLAT_PNL = 0.005
