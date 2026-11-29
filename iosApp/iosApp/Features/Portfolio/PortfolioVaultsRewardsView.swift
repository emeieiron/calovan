import SharedLogic
import SwiftUI

struct VaultSummaryRowView: View {
  let title: String
  let value: String
  let subtitle: String
  let onClick: () -> Void

  var body: some View {
    VStack(spacing: 0) {
      Button(action: onClick) {
        HStack(spacing: 12) {
          VStack(alignment: .leading, spacing: 2) {
            Text(title)
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textPrimary)
            Text(subtitle)
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
          Spacer(minLength: 8)
          Text(value)
            .font(FlareTypography.labelLarge)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textPrimary)
          Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
        .padding(.vertical, 16)
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)

      Divider().overlay(FlareColors.borderSubtle)
    }
  }
}

struct ProtocolVaultCardView: View {
  let vault: VaultSummary
  let summary: String?
  let onClick: () -> Void

  var body: some View {
    let name =
      vault.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      ? "Protocol vault"
      : vault.name
    Button(action: onClick) {
      VStack(alignment: .leading, spacing: 0) {
        HStack(spacing: 12) {
          Text(name)
            .font(FlareTypography.titleMedium)
            .foregroundStyle(FlareColors.textPrimary)
          Spacer()
          Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
        if let summary {
          Text(summary)
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 6)
        }
        HStack(spacing: 24) {
          PortfolioMetricView(
            label: "Assets managed",
            value: MarketsRepositoryKt.formatBalance(value: vault.totalValue)
          )
          .frame(maxWidth: .infinity, alignment: .leading)

          PortfolioMetricView(
            label: "Fee",
            value: VaultFactFormattingKt.managerFeeRate(fee: vault.fee)
          )
          .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.top, 16)
      }
      .padding(16)
      .background(FlareColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: 12, style: .continuous)
          .stroke(FlareColors.borderSubtle, lineWidth: 1)
      )
    }
    .buttonStyle(.flarePress)
    .padding(.top, 20)
    .accessibilityLabel("View \(vault.name)")
  }
}

struct VaultDetailsView: View {
  let state: PortfolioUiState
  let vault: VaultSummary
  let venue: VenueDescriptor
  let onIntent: (PortfolioIntent) -> Void
  let onFinishSetup: (SetupNeed) -> Void

  var body: some View {
    let position = state.accountVaults.first(where: { $0.vault.address == vault.address })
    let stakeInUsdc = venue.vaults.stakeInUsdc
    let actionsUnavailable = state.capabilities.unavailableReason(kind: .funds)
    let lockedUntil = position?.activeLockedUntilMs()?.int64Value

    VStack(alignment: .leading, spacing: 0) {
      if !vault.description_.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        Text(vault.description_)
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.bottom, 20)
      }

      if let position {
        SectionLabelView(title: "Your stake")
        DetailRow(label: "Value", value: MarketsRepositoryKt.formatBalance(value: position.value))
        if !stakeInUsdc {
          DetailRow(
            label: "Shares", value: BalanceFormattingKt.formatTokenBalance(amount: position.shares))
        }
        DetailRow(
          label: "Return",
          value: VaultFactFormattingKt.signedPercent(percent: position.returnPercent),
          valueColor: amountColor(position.returnPercent)
        )
        if let deposited = position.deposited {
          DetailRow(
            label: "You put in",
            value: MarketsRepositoryKt.formatBalance(value: deposited.doubleValue))
        }
        if let withdrawn = position.withdrawn, withdrawn.doubleValue > 0 {
          DetailRow(
            label: "You took out",
            value: MarketsRepositoryKt.formatBalance(value: withdrawn.doubleValue))
        }
        if let earned = position.earned {
          DetailRow(
            label: "Earned",
            value: MarketsRepositoryKt.formatSignedBalance(value: earned.doubleValue),
            valueColor: amountColor(earned.doubleValue)
          )
        }
      }

      SectionLabelView(title: "The vault")
      if !stakeInUsdc {
        DetailRow(
          label: "Share price",
          value: MarketsRepositoryKt.formatPrice(value: position?.sharePrice ?? vault.sharePrice)
        )
      }
      DetailRow(
        label: "Assets managed", value: MarketsRepositoryKt.formatBalance(value: vault.totalValue))
      DetailRow(
        label: "Performance fee", value: VaultFactFormattingKt.managerFeeRate(fee: vault.fee))
      if let managerStake = vault.managerStakePercent {
        DetailRow(
          label: "Manager holds",
          value: VaultFactFormattingKt.managerStakeText(percent: managerStake.doubleValue))
      }
      if let depositors = vault.depositorCount {
        let count = depositors.intValue
        DetailRow(label: "Depositors", value: "\(count) \(count == 1 ? "account" : "accounts")")
      }

      if !vault.performance.isEmpty {
        SectionLabelView(title: "Performance")
        ForEach(vault.performance, id: \.label) { fact in
          DetailRow(
            label: fact.label,
            value: VaultFactFormattingKt.vaultFactText(value: fact.value),
            valueColor: vaultFactColor(fact.value)
          )
        }
      }

      if let feeNote = VaultFactFormattingKt.managerFeeNote(fee: vault.fee) {
        Text(feeNote)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 16)
      }

      if vault.kind == .protocol, let protocolRisk = venue.vaults.protocolVault?.risk {
        ActionNoticeView(message: protocolRisk)
          .padding(.top, 16)
      }

      HStack(spacing: 12) {
        FlareButton(
          text: "Deposit",
          action: { onIntent(PortfolioIntentOpenVaultAction(vault: vault, mode: .deposit)) },
          enabled: !state.busy && actionsUnavailable == nil
        )
        if let position, position.shares > 0 {
          FlareButton(
            text: "Redeem",
            action: { onIntent(PortfolioIntentOpenVaultAction(vault: vault, mode: .redeem)) },
            style: .outline,
            enabled: !state.busy && actionsUnavailable == nil && lockedUntil == nil
          )
        }
      }
      .padding(.top, 24)

      if let collateral = state.collateralFor(vaultAddress: vault.address) {
        SectionLabelView(title: "As margin")
        DetailRow(
          label: "Pledged",
          value: "\(BalanceFormattingKt.formatTokenBalance(amount: collateral.pledged)) shares")
        DetailRow(
          label: "Free to pledge",
          value: "\(BalanceFormattingKt.formatTokenBalance(amount: collateral.pledgeable)) shares")
        if let credit = collateral.creditPercent {
          DetailRow(
            label: "Counts at",
            value: "\(MarketsRepositoryKt.formatQuantity(value: credit.doubleValue, decimals: 2))%")
        }

        HStack(spacing: 12) {
          if collateral.pledgeable > 0 {
            FlareButton(
              text: "Use as margin",
              action: { onIntent(PortfolioIntentOpenVaultAction(vault: vault, mode: .pledge)) },
              style: .outline,
              enabled: !state.busy && actionsUnavailable == nil
            )
          }
          if collateral.pledged > 0 {
            FlareButton(
              text: "Release",
              action: { onIntent(PortfolioIntentOpenVaultAction(vault: vault, mode: .theRelease)) },
              style: .outline,
              enabled: !state.busy && actionsUnavailable == nil
            )
          }
        }
        .padding(.top, 16)
      }

      if let lockedUntil {
        Text(
          "Your latest deposit is locked until \(TimeFormattingKt.formatCalendarDateTime(unixMs: lockedUntil))."
        )
        .font(FlareTypography.bodySmall)
        .foregroundStyle(FlareColors.textSecondary)
        .padding(.top, 12)
      }

      if let actionsUnavailable {
        UnavailableNoticeView(
          reason: actionsUnavailable, need: state.setupNeed, onFinishSetup: onFinishSetup
        )
        .padding(.top, 12)
      }
    }
  }

  private func vaultFactColor(_ value: VaultFactValue) -> Color {
    switch onEnum(of: value) {
    case .percent(let pct):
      return pct.signed ? amountColor(pct.percent) : FlareColors.textPrimary
    case .money, .ratio, .text:
      return FlareColors.textPrimary
    }
  }

  private func amountColor(_ amount: Double) -> Color {
    if amount > 0 { return FlareColors.positive }
    if amount < 0 { return FlareColors.negative }
    return FlareColors.textPrimary
  }
}

struct RewardsDetailsView: View {
  let state: PortfolioUiState
  let venue: VenueDescriptor

  var body: some View {
    let rewards = state.rewards
    let pointsName = state.rewardPointsName
    let points = rewards?.points

    VStack(alignment: .leading, spacing: 0) {
      if let pointsName {
        rewardsHeadline(
          label: "Total \(pointsName)",
          value: points.map { MarketsRepositoryKt.formatCount(value: $0.total) } ?? "—"
        )
        if state.pointsHistory.count >= 2 {
          pointsHistorySection(pointsName: pointsName, history: state.pointsHistory)
        }
        if let tier = rewards?.tier {
          DetailRow(label: "Tier", value: tier.name)
        }
        if let points {
          pointsStandingSection(pointsName: pointsName, points: points)
        }
      }

      if let tier = rewards?.feeTier {
        feeTierSection(tier: tier, isHeadline: pointsName == nil)
      }

      if let campaigns = rewards?.campaigns, campaigns.hasAnything {
        campaignsSection(campaigns)
      }

      if let streak = rewards?.streak {
        streakSection(streak)
      }

      if let pointsName, let points {
        pointsBreakdownSection(pointsName: pointsName, points: points)
      }

      if let referral = rewards?.referral {
        referralSection(referral, gate: state.referralGate)
      }
    }
  }

  private func rewardsHeadline(label: String, value: String) -> some View {
    VStack(alignment: .leading, spacing: 8) {
      Text(label)
        .font(FlareTypography.bodyMedium)
        .foregroundStyle(FlareColors.textSecondary)
      Text(value)
        .font(FlareTypography.displayMedium)
        .monospacedDigit()
        .foregroundStyle(FlareColors.textPrimary)
    }
    .padding(.bottom, 24)
  }

  private func pointsHistorySection(pointsName: String, history: [SeriesPoint]) -> some View {
    let today = history.last?.value ?? 0
    let week = Array(history.suffix(7))
    let average = week.isEmpty ? 0 : week.reduce(0.0) { $0 + $1.value } / Double(week.count)
    return VStack(spacing: 0) {
      FlareLineChartView(
        points: history,
        lineColor: FlareColors.positive,
        fullBleed: false,
        height: 140
      )
      .padding(.bottom, 8)
      DetailRow(label: "\(pointsName) today", value: MarketsRepositoryKt.formatCount(value: today))
      DetailRow(
        label: "\(week.count)-day average", value: MarketsRepositoryKt.formatCount(value: average))
    }
  }

  @ViewBuilder
  private func pointsStandingSection(pointsName: String, points: RewardPoints) -> some View {
    let standing = points.standing
    if let rank = points.rank {
      let rankValue =
        standing == nil
        ? "#\(rank.intValue)"
        : "#\(MarketsRepositoryKt.formatCount(value: rank.doubleValue)) of \(MarketsRepositoryKt.formatCount(value: Double(standing!.holders)))"
      DetailRow(label: "Rank", value: rankValue)
      if let topPct = standing?.topPercent(rank: rank) {
        DetailRow(
          label: "Standing",
          value:
            "Top \(MarketsRepositoryKt.formatQuantity(value: topPct.doubleValue, decimals: 2))%")
      }
    }
    if let share = standing?.shareOf(total: points.total) {
      DetailRow(
        label: "Share of all \(pointsName)",
        value: "\(MarketsRepositoryKt.formatQuantity(value: share.doubleValue, decimals: 3))%"
      )
    }
  }

  @ViewBuilder
  private func feeTierSection(tier: FeeTier, isHeadline: Bool) -> some View {
    if isHeadline {
      rewardsHeadline(label: "Fee tier", value: tier.name)
    } else {
      SectionLabelView(title: "Fees")
      DetailRow(label: "Tier", value: tier.name)
    }
    DetailRow(
      label: "14-day volume", value: MarketsRepositoryKt.formatBalance(value: tier.volumeUsd))
    DetailRow(
      label: "Perps taker",
      value: PortfolioFormattingKt.formatFeeRatePercent(rate: tier.perp.takerRate))
    DetailRow(
      label: "Perps maker",
      value: PortfolioFormattingKt.formatFeeRatePercent(rate: tier.perp.makerRate))
    if let spot = tier.spot {
      DetailRow(
        label: "Spot taker", value: PortfolioFormattingKt.formatFeeRatePercent(rate: spot.takerRate)
      )
      DetailRow(
        label: "Spot maker", value: PortfolioFormattingKt.formatFeeRatePercent(rate: spot.makerRate)
      )
    }
    if let staking = tier.stakingDiscount {
      DetailRow(
        label: "Staking discount",
        value: MarketsRepositoryKt.formatPercent(value: staking.doubleValue * 100))
    }
    if let referral = tier.referralDiscount {
      DetailRow(
        label: "Referral discount",
        value: MarketsRepositoryKt.formatPercent(value: referral.doubleValue * 100))
    }
  }

  private func campaignsSection(_ rewards: CampaignRewards) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      SectionLabelView(title: "Rewards to claim")
      DetailRow(label: "Ready to claim", value: "\(rewards.readyToClaim) \(rewards.assetSymbol)")
      DetailRow(label: "Earned all time", value: "\(rewards.lifetimeEarned) \(rewards.assetSymbol)")
      ForEach(rewards.campaigns, id: \.id) { campaign in
        DetailRow(
          label: campaign.title,
          value: VaultFactFormattingKt.claimStateText(campaign: campaign),
          valueColor: claimColor(campaign.state)
        )
      }
      if rewards.campaigns.contains(where: { $0.state == .ready }) {
        Text("Claim these in the \(venue.displayName) app; Flare can't claim them yet.")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 12)
      }
    }
  }

  private func streakSection(_ streak: TradingStreak) -> some View {
    let week = PortfolioFormattingKt.streakLastSevenDays(qualifyingDates: streak.qualifyingDates)
    return VStack(alignment: .leading, spacing: 0) {
      SectionLabelView(title: "Streak")
      if !streak.qualifyingDates.isEmpty || streak.days > 0 {
        HStack(spacing: 8) {
          ForEach(Array(week.enumerated()), id: \.offset) { _, day in
            VStack(spacing: 6) {
              RoundedRectangle(cornerRadius: 6, style: .continuous)
                .fill(day.traded ? FlareColors.positive : FlareColors.surface)
                .frame(height: 36)
              Text(day.dayInitial)
                .font(FlareTypography.bodySmall)
                .foregroundStyle(day.traded ? FlareColors.textSecondary : FlareColors.textTertiary)
            }
            .frame(maxWidth: .infinity)
          }
        }
        .padding(.vertical, 12)
      }
      DetailRow(
        label: "Current streak",
        value: streak.days == 0 ? "No active streak" : "\(streak.days) days")
      if streak.longestDays > 0 {
        DetailRow(label: "Longest streak", value: "\(streak.longestDays) days")
      }
      let graceText: String = {
        switch streak.graceDaysRemaining {
        case 0: return "None — a missed day ends it"
        case 1: return "1 — one missed day is forgiven"
        default: return "\(streak.graceDaysRemaining) — that many missed days are forgiven"
        }
      }()
      DetailRow(label: "Grace days left", value: graceText)
    }
  }

  @ViewBuilder
  private func pointsBreakdownSection(pointsName: String, points: RewardPoints) -> some View {
    let breakdown = points.sources.filter { $0.amount > 0 }
    if !breakdown.isEmpty {
      SectionLabelView(title: "\(pointsName) earned")
      ForEach(breakdown, id: \.label) { source in
        DetailRow(
          label: source.label,
          value: MarketsRepositoryKt.formatQuantity(value: source.amount, decimals: 0))
      }
    }
  }

  private func referralSection(_ referral: ReferralSummary, gate: String?) -> some View {
    let code = referral.code
    let locked = code == nil && referral.codeUnlocked?.boolValue == false && gate != nil
    return VStack(alignment: .leading, spacing: 0) {
      SectionLabelView(title: "Referrals")
      DetailRow(label: "Your code", value: code ?? (locked ? "Locked" : "None yet"))
      if referral.affiliate {
        DetailRow(label: "Status", value: "Affiliate")
      }
      if let referredCount = referral.referredCount {
        DetailRow(
          label: "Traders referred",
          value: MarketsRepositoryKt.formatCount(value: referredCount.doubleValue))
      }
      if let referredBy = referral.referredBy {
        DetailRow(label: "Referred with", value: referredBy)
      }
      if let earnedUsd = referral.earnedUsd {
        DetailRow(
          label: "Earned", value: MarketsRepositoryKt.formatBalance(value: earnedUsd.doubleValue))
      }
      if locked, let gate {
        Text(gate)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .padding(.top, 12)
      }
    }
  }

  private func claimColor(_ state: ClaimState) -> Color {
    switch state {
    case .ready: FlareColors.positive
    case .claimed: FlareColors.textSecondary
    case .expired: FlareColors.textTertiary
    case .inProgress, .notEligible: FlareColors.textPrimary
    }
  }
}
