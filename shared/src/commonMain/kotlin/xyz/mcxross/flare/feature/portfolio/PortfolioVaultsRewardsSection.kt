package xyz.mcxross.flare.feature.portfolio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import xyz.mcxross.flare.data.formatBalance
import xyz.mcxross.flare.data.formatCalendarDateTime
import xyz.mcxross.flare.data.formatCount
import xyz.mcxross.flare.data.formatPercent
import xyz.mcxross.flare.data.formatPrice
import xyz.mcxross.flare.data.formatQuantity
import xyz.mcxross.flare.data.formatSignedBalance
import xyz.mcxross.flare.data.formatTokenBalance
import xyz.mcxross.flare.design.ActionNotice
import xyz.mcxross.flare.design.DetailRow
import xyz.mcxross.flare.design.FlareButton
import xyz.mcxross.flare.design.FlareButtonStyle
import xyz.mcxross.flare.design.FlareColors
import xyz.mcxross.flare.design.FlareIcons
import xyz.mcxross.flare.design.LocalVenue
import xyz.mcxross.flare.design.UnavailableNotice
import xyz.mcxross.flare.venue.model.ActionKind
import xyz.mcxross.flare.venue.model.CampaignRewards
import xyz.mcxross.flare.venue.model.ClaimState
import xyz.mcxross.flare.venue.model.FeeTier
import xyz.mcxross.flare.venue.model.ReferralSummary
import xyz.mcxross.flare.venue.model.RewardPoints
import xyz.mcxross.flare.venue.model.SeriesPoint
import xyz.mcxross.flare.venue.model.TradingStreak
import xyz.mcxross.flare.venue.model.VaultKind
import xyz.mcxross.flare.venue.model.VaultSummary

@Composable
internal fun VaultDetails(
  state: PortfolioUiState,
  vault: VaultSummary,
  onIntent: (PortfolioIntent) -> Unit,
) {
  val position = state.accountVaults.firstOrNull { it.vault.address == vault.address }
  if (vault.description.isNotBlank())
    Text(vault.description, Modifier.padding(bottom = 20.dp), color = FlareColors.TextSecondary)
  val stakeInUsdc = LocalVenue.current.vaultTerms.stakeInUsdc
  position?.let {
    SectionLabel("Your stake")
    DetailRow("Value", formatBalance(it.value))
    if (!stakeInUsdc) DetailRow("Shares", formatTokenBalance(it.shares))
    DetailRow("Return", signedPercent(it.returnPercent), valueColor = amountColor(it.returnPercent))
    it.deposited?.let { amount -> DetailRow("You put in", formatBalance(amount)) }
    it.withdrawn
      ?.takeIf { amount -> amount > 0.0 }
      ?.let { amount ->
        DetailRow("You took out", formatBalance(amount))
      }
    it.earned?.let { amount ->
      DetailRow("Earned", formatSignedBalance(amount), valueColor = amountColor(amount))
    }
  }
  SectionLabel("The vault")
  if (!stakeInUsdc) DetailRow("Share price", formatPrice(position?.sharePrice ?: vault.sharePrice))
  DetailRow("Assets managed", formatBalance(vault.totalValue))
  DetailRow("Performance fee", managerFeeRate(vault.fee))
  vault.managerStakePercent?.let { DetailRow("Manager holds", managerStakeText(it)) }
  vault.depositorCount?.let {
    DetailRow("Depositors", "$it ${if (it == 1) "account" else "accounts"}")
  }
  // Whatever else this venue measures, in its own order.
  if (vault.performance.isNotEmpty()) {
    SectionLabel("Performance")
    vault.performance.forEach { fact ->
      DetailRow(fact.label, vaultFactText(fact.value), valueColor = vaultFactColor(fact.value))
    }
  }
  managerFeeNote(vault.fee)?.let {
    Text(
      it,
      Modifier.padding(top = 16.dp),
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  }
  if (vault.kind == VaultKind.PROTOCOL) {
    LocalVenue.current.vaultTerms.protocolVault?.let {
      ActionNotice(it.risk, Modifier.padding(top = 16.dp))
    }
  }
  val actionsUnavailable = state.capabilities.unavailableReason(ActionKind.FUNDS)
  val lockedUntil = position?.lockedUntil()
  Row(
    Modifier.fillMaxWidth().padding(top = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    FlareButton(
      "Deposit",
      { onIntent(PortfolioIntent.OpenVaultAction(vault, VaultActionMode.DEPOSIT)) },
      Modifier.weight(1f),
      enabled = !state.busy && actionsUnavailable == null,
    )
    if (position != null && position.shares > 0)
      FlareButton(
        "Redeem",
        { onIntent(PortfolioIntent.OpenVaultAction(vault, VaultActionMode.REDEEM)) },
        Modifier.weight(1f),
        style = FlareButtonStyle.OUTLINE,
        enabled = !state.busy && actionsUnavailable == null && lockedUntil == null,
      )
  }
  state.collateralFor(vault.address)?.let { collateral ->
    SectionLabel("As margin")
    DetailRow("Pledged", "${formatTokenBalance(collateral.pledged)} shares")
    DetailRow("Free to pledge", "${formatTokenBalance(collateral.pledgeable)} shares")
    collateral.creditPercent?.let { DetailRow("Counts at", "${formatQuantity(it, 2)}%") }
    Row(
      Modifier.fillMaxWidth().padding(top = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (collateral.pledgeable > 0.0)
        FlareButton(
          "Use as margin",
          { onIntent(PortfolioIntent.OpenVaultAction(vault, VaultActionMode.PLEDGE)) },
          Modifier.weight(1f),
          style = FlareButtonStyle.OUTLINE,
          enabled = !state.busy && actionsUnavailable == null,
        )
      if (collateral.pledged > 0.0)
        FlareButton(
          "Release",
          { onIntent(PortfolioIntent.OpenVaultAction(vault, VaultActionMode.RELEASE)) },
          Modifier.weight(1f),
          style = FlareButtonStyle.OUTLINE,
          enabled = !state.busy && actionsUnavailable == null,
        )
    }
  }
  lockedUntil?.let {
    Text(
      "Your latest deposit is locked until ${formatCalendarDateTime(it)}.",
      Modifier.padding(top = 12.dp),
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  }
  actionsUnavailable?.let { UnavailableNotice(it, state.setupNeed, Modifier.padding(top = 12.dp)) }
}

/**
 * The sections the venue reports, in order. One with no data is left out, so a venue with both
 * points and a fee tier shows both, and adding a programme adds a section rather than a branch.
 */
@Composable
internal fun RewardsDetails(state: PortfolioUiState) {
  val rewards = state.rewards
  val pointsName = state.rewardPointsName
  val points = rewards?.points
  // The first section that has one carries the page's large number.
  var headline = true

  if (pointsName != null) {
    RewardsHeadline("Total $pointsName", points?.let { formatCount(it.total) } ?: "—")
    headline = false
    if (state.pointsHistory.size >= 2) PointsHistory(pointsName, state.pointsHistory)
    rewards?.tier?.let { DetailRow("Tier", it.name) }
    points?.let { PointsStandingRows(pointsName, it) }
  }
  rewards?.feeTier?.let { tier ->
    FeeTierDetails(tier, headline)
    headline = false
  }
  rewards?.campaigns?.takeIf { it.hasAnything }?.let { CampaignDetails(it) }
  rewards?.streak?.let { StreakDetails(it) }
  if (pointsName != null && points != null) PointsBreakdown(pointsName, points)
  rewards?.referral?.let { ReferralDetails(it, state.referralGate) }
}

/** What the account earned each day, and how that compares with its recent pace. */
@Composable
private fun PointsHistory(pointsName: String, history: List<SeriesPoint>) {
  FlareLineChart(
    points = history,
    lineColor = FlareColors.Positive,
    modifier = Modifier.padding(bottom = 8.dp),
    fullBleed = false,
    height = 140.dp,
  )
  val today = history.last().value
  val week = history.takeLast(7)
  val average = week.sumOf { it.value } / week.size
  DetailRow("$pointsName today", formatCount(today))
  DetailRow("${week.size}-day average", formatCount(average))
}

@Composable
private fun RewardsHeadline(label: String, value: String) {
  Text(label, color = FlareColors.TextSecondary)
  Text(
    value,
    Modifier.padding(top = 8.dp, bottom = 24.dp),
    style = MaterialTheme.typography.displayMedium,
  )
}

/** What the venue owes the account: what is claimable now, and when each allocation lapses. */
@Composable
private fun CampaignDetails(rewards: CampaignRewards) {
  SectionLabel("Rewards to claim")
  DetailRow("Ready to claim", "${rewards.readyToClaim} ${rewards.assetSymbol}")
  DetailRow("Earned all time", "${rewards.lifetimeEarned} ${rewards.assetSymbol}")
  rewards.campaigns.forEach { campaign ->
    DetailRow(
      campaign.title,
      claimStateText(campaign),
      valueColor = claimStateColor(campaign.state),
    )
  }
  if (rewards.campaigns.any { it.state == ClaimState.READY }) {
    Text(
      "Claim these in the ${LocalVenue.current.displayName} app; Flare can't claim them yet.",
      Modifier.padding(top = 12.dp),
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
private fun StreakDetails(streak: TradingStreak) {
  SectionLabel("Streak")
  if (streak.qualifyingDates.isNotEmpty() || streak.days > 0) StreakWeek(streak.qualifyingDates)
  DetailRow("Current streak", if (streak.days == 0) "No active streak" else "${streak.days} days")
  if (streak.longestDays > 0) DetailRow("Longest streak", "${streak.longestDays} days")
  DetailRow(
    "Grace days left",
    when (streak.graceDaysRemaining) {
      0 -> "None — a missed day ends it"
      1 -> "1 — one missed day is forgiven"
      else -> "${streak.graceDaysRemaining} — that many missed days are forgiven"
    },
  )
}

/** The last seven days, filled where the account traded. Today is the rightmost. */
@Composable
private fun StreakWeek(qualifying: Set<LocalDate>) {
  val today = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
  val days = (6 downTo 0).map { today.minus(DatePeriod(days = it)) }
  Row(
    Modifier.fillMaxWidth().padding(vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    days.forEach { day ->
      val traded = day in qualifying
      Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
          Modifier.fillMaxWidth()
            .height(36.dp)
            .background(
              if (traded) FlareColors.Positive else FlareColors.Surface,
              RoundedCornerShape(6.dp),
            ),
        )
        Text(
          day.dayOfWeek.name.take(1),
          Modifier.padding(top = 6.dp),
          color = if (traded) FlareColors.TextSecondary else FlareColors.TextTertiary,
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}

/** A rank on its own is a number; against the field it is a position. */
@Composable
private fun PointsStandingRows(pointsName: String, points: RewardPoints) {
  val standing = points.standing
  points.rank?.let { rank ->
    DetailRow(
      "Rank",
      if (standing == null) "#$rank"
      else "#${formatCount(rank.toDouble())} of ${formatCount(standing.holders.toDouble())}",
    )
    standing?.topPercent(rank)?.let { DetailRow("Standing", "Top ${formatQuantity(it, 2)}%") }
  }
  standing?.shareOf(points.total)?.let {
    DetailRow("Share of all $pointsName", "${formatQuantity(it, 3)}%")
  }
}

@Composable
private fun PointsBreakdown(pointsName: String, points: RewardPoints) {
  val breakdown = points.sources.filter { it.amount > 0 }
  if (breakdown.isEmpty()) return
  SectionLabel("$pointsName earned")
  breakdown.forEach { source -> DetailRow(source.label, formatQuantity(source.amount, 0)) }
}

@Composable
private fun FeeTierDetails(tier: FeeTier, headline: Boolean) {
  if (headline) RewardsHeadline("Fee tier", tier.name)
  else {
    SectionLabel("Fees")
    DetailRow("Tier", tier.name)
  }
  DetailRow("14-day volume", formatBalance(tier.volumeUsd))
  DetailRow("Perps taker", feeRate(tier.perp.takerRate))
  DetailRow("Perps maker", feeRate(tier.perp.makerRate))
  tier.spot?.let {
    DetailRow("Spot taker", feeRate(it.takerRate))
    DetailRow("Spot maker", feeRate(it.makerRate))
  }
  tier.stakingDiscount?.let { DetailRow("Staking discount", formatPercent(it * 100)) }
  tier.referralDiscount?.let { DetailRow("Referral discount", formatPercent(it * 100)) }
}

@Composable
private fun ReferralDetails(referral: ReferralSummary, gate: String?) {
  val code = referral.code
  val locked = code == null && referral.codeUnlocked == false && gate != null
  SectionLabel("Referrals")
  DetailRow("Your code", code ?: if (locked) "Locked" else "None yet")
  if (referral.affiliate) DetailRow("Status", "Affiliate")
  referral.referredCount?.let { DetailRow("Traders referred", formatCount(it.toDouble())) }
  referral.referredBy?.let { DetailRow("Referred with", it) }
  referral.earnedUsd?.let { DetailRow("Earned", formatBalance(it)) }
  if (locked && gate != null) {
    Text(
      gate,
      Modifier.padding(top = 12.dp),
      color = FlareColors.TextSecondary,
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

/** The venue's own vault, set apart from the managers' list because it is a different product. */
@Composable
internal fun ProtocolVaultCard(vault: VaultSummary, summary: String?, onClick: () -> Unit) {
  Column(
    Modifier.fillMaxWidth()
      .padding(top = 20.dp)
      .border(BorderStroke(1.dp, FlareColors.BorderSubtle), RoundedCornerShape(12.dp))
      .background(FlareColors.Surface, RoundedCornerShape(12.dp))
      .clickable(role = Role.Button, onClickLabel = "View ${vault.name}", onClick = onClick)
      .padding(16.dp),
  ) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text(
        vault.name.ifBlank { "Protocol vault" },
        Modifier.weight(1f),
        style = MaterialTheme.typography.titleMedium,
      )
      Icon(
        FlareIcons.ChevronRight,
        null,
        tint = FlareColors.TextTertiary,
        modifier = Modifier.size(18.dp),
      )
    }
    summary?.let {
      Text(
        it,
        Modifier.padding(top = 6.dp),
        color = FlareColors.TextSecondary,
        style = MaterialTheme.typography.bodySmall,
      )
    }
    Row(
      Modifier.fillMaxWidth().padding(top = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
      PortfolioMetric("Assets managed", formatBalance(vault.totalValue), Modifier.weight(1f))
      PortfolioMetric("Fee", managerFeeRate(vault.fee), Modifier.weight(1f))
    }
  }
}

@Composable
internal fun VaultSummaryRow(name: String, value: String, subtitle: String, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth()
      .clickable(role = Role.Button, onClick = onClick)
      .padding(vertical = 18.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(name.ifBlank { "Vault" }, style = MaterialTheme.typography.bodyLarge)
      Text(subtitle, color = FlareColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
    Text(value, style = MaterialTheme.typography.labelLarge)
    Icon(
      FlareIcons.ChevronRight,
      null,
      tint = FlareColors.TextTertiary,
      modifier = Modifier.size(18.dp),
    )
  }
  HorizontalDivider(color = FlareColors.BorderSubtle)
}
