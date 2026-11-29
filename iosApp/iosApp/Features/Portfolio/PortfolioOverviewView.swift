import SharedLogic
import SwiftUI

enum PortfolioPage: Hashable {
  case overview
  case positions
  case predictions
  case holdings
  case vaults
  case vaultDetail
  case history
  case rewards

  var title: String {
    switch self {
    case .overview: "Portfolio"
    case .positions: "Positions"
    case .predictions: "Predictions"
    case .holdings: "Holdings"
    case .vaults: "Vaults"
    case .vaultDetail: "Vault details"
    case .history: "Performance"
    case .rewards: "Rewards"
    }
  }
}

struct PortfolioOverviewView: View {
  let state: PortfolioUiState
  let expanded: Bool
  let onToggleExpanded: () -> Void
  let onIntent: (PortfolioIntent) -> Void
  let onSelectPage: (PortfolioPage) -> Void
  let onFinishSetup: (SetupNeed) -> Void

  var body: some View {
    let overview = state.account.overview

    VStack(alignment: .leading, spacing: 0) {
      Text("Portfolio")
        .font(FlareTypography.headlineMedium)
        .foregroundStyle(FlareColors.textPrimary)
        .padding(.top, FlareSpacing.lg)
        .padding(.bottom, FlareSpacing.md)

      Button(action: onToggleExpanded) {
        VStack(alignment: .leading, spacing: 0) {
          HStack {
            Text("Account value")
              .font(FlareTypography.bodyMedium)
              .foregroundStyle(FlareColors.textSecondary)
            Spacer()
            Image(systemName: expanded ? "chevron.up" : "chevron.down")
              .font(.system(size: 14, weight: .medium))
              .foregroundStyle(FlareColors.textSecondary)
          }
          .padding(.vertical, 12)

          if overview == nil && state.account.error == nil {
            PortfolioShimmerView(balance: true)
              .padding(.vertical, 8)
          } else {
            let showTotal =
              !state.balanceIncomplete && (overview != nil || !state.spotHoldings.isEmpty)
            Text(showTotal ? MarketsRepositoryKt.formatBalance(value: state.totalBalance) : "—")
              .font(FlareTypography.displayMedium)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
          }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel(expanded ? "Collapse balance breakdown" : "Expand balance breakdown")

      if overview == nil && state.account.error != nil {
        QuietPortfolioMessageView(message: "Account unavailable")
      } else if overview != nil && (state.account.stale || state.balanceIncomplete) {
        Text("Last known data")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textTertiary)
          .padding(.top, 4)
      }

      if expanded {
        VStack(alignment: .leading, spacing: 0) {
          DetailRow(
            label: "Trading equity",
            value: overview.map { MarketsRepositoryKt.formatBalance(value: $0.equity) } ?? "—"
          )
          DetailRow(
            label: "Trading collateral",
            value: overview?.balances.collateral.map {
              MarketsRepositoryKt.formatBalance(value: $0.doubleValue)
            } ?? "—"
          )
          if state.capabilities.spot {
            DetailRow(
              label: "Spot assets",
              value: (overview?.balances.spot != nil || !state.spotHoldings.isEmpty)
                ? MarketsRepositoryKt.formatBalance(value: state.totalSpotValue)
                : "—"
            )
          }
          if state.vaultsAvailable {
            DetailRow(
              label: "Free vault equity",
              value: overview?.vaultEquity.map {
                MarketsRepositoryKt.formatBalance(value: $0.doubleValue)
              } ?? "—"
            )
          }
          ForEach(overview?.secondaryCollateral ?? [], id: \.name) { collateral in
            DetailRow(
              label: collateral.name,
              value:
                "\(MarketsRepositoryKt.formatBalance(value: collateral.valueUsd)) · counts at \(MarketsRepositoryKt.formatQuantity(value: collateral.creditPercent, decimals: 2))%"
            )
          }
          DetailRow(
            label: "Margin ratio",
            value: overview.map {
              "\(MarketsRepositoryKt.formatQuantity(value: $0.marginRatio * 100, decimals: 2))%"
            } ?? "—"
          )
          Text("Trading collateral is included in trading equity.")
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 12)
        }
        .padding(.top, 12)
      }

      HStack(spacing: 24) {
        PortfolioMetricView(
          label: "Available to trade",
          value: overview.map { MarketsRepositoryKt.formatBalance(value: $0.availableToTrade) }
            ?? "—"
        )
        .frame(maxWidth: .infinity, alignment: .leading)

        PortfolioMetricView(
          label: "Unrealized P&L",
          value: overview.map { MarketsRepositoryKt.formatSignedBalance(value: $0.unrealizedPnl) }
            ?? "—"
        )
        .frame(maxWidth: .infinity, alignment: .leading)
      }
      .padding(.top, 20)

      HStack(spacing: 12) {
        if let need = state.setupNeed {
          FlareButton(text: need.actionLabel, action: { onFinishSetup(need) })
        } else if state.profile.ownerAddress != nil
          && state.capabilities.unavailableReason(kind: .funds) == nil
        {
          FlareButton(
            text: "Transfer",
            action: { onIntent(PortfolioIntentOpenFunding(mode: .deposit)) }
          )
        }
        FlareButton(
          text: "Performance",
          action: { onSelectPage(.history) },
          style: .outline
        )
      }
      .padding(.top, 24)
      .padding(.bottom, 12)

      positionsPreviewCard(overview: overview)

      if state.predictionsAvailable {
        predictionsPreviewCard
      }

      holdingsPreviewCard(overview: overview)

      if state.vaultsAvailable {
        vaultsPreviewCard
      }

      rewardsPreviewCard
    }
  }

  @ViewBuilder
  private func positionsPreviewCard(overview: AccountOverview?) -> some View {
    let positions = state.account.positions
    let topPosition = positions.max { lhs, rhs in
      let lv = abs(Double(lhs.size) ?? 0) * lhs.entryPrice
      let rv = abs(Double(rhs.size) ?? 0) * rhs.entryPrice
      return lv < rv
    }
    PortfolioDestinationCard(
      title: "Positions",
      count: overview != nil ? "\(positions.count)" : nil,
      onClick: { onSelectPage(.positions) }
    ) {
      if let position = topPosition {
        let size = Double(position.size)
        let mark = state.markPrices[position.marketId]?.doubleValue
        let pnl = mark.flatMap { m in size.map { (m - position.entryPrice) * $0 } }
        let symbol =
          state.marketSymbols[position.marketId]
          ?? AddressFormatKt.shortAddress(address: position.marketId)
        let subtitle =
          state.closingPositions.contains(position.marketId)
          ? "Closing…"
          : "\(position.isLong ? "Long" : "Short") \(MarketsRepositoryKt.formatQuantity(value: abs(size ?? 0), decimals: 8))"
        PortfolioPreviewValueView(
          label: symbol,
          value: pnl.map { MarketsRepositoryKt.formatSignedBalance(value: $0) } ?? "—",
          subtitle: subtitle,
          valueColor: pnlColor(pnl)
        )
      } else {
        PositionsEmptyStateView(state: state)
      }
    }
  }

  private var predictionsPreviewCard: some View {
    let claimableCount = state.predictionPositions.filter { $0.claimable && !$0.claimed }.count
    let countLabel: String? = {
      if claimableCount > 0 { return "\(claimableCount) to claim" }
      if !state.predictionPositions.isEmpty { return "\(state.predictionPositions.count) active" }
      return nil
    }()
    let topPrediction =
      state.predictionPositions.first(where: { $0.claimable && !$0.claimed })
      ?? state.predictionPositions.max(by: { $0.valueUsd < $1.valueUsd })

    return PortfolioDestinationCard(
      title: "Predictions",
      count: countLabel,
      onClick: { onSelectPage(.predictions) }
    ) {
      if let prediction = topPrediction {
        let valueText =
          (prediction.claimable && !prediction.claimed)
          ? "Claim \(MarketsRepositoryKt.formatBalance(value: prediction.payoutUsd))"
          : MarketsRepositoryKt.formatSignedBalance(value: prediction.pnlUsd)
        let color: Color = {
          if prediction.claimable && !prediction.claimed { return FlareColors.positive }
          if prediction.pnlUsd > 0 { return FlareColors.positive }
          if prediction.pnlUsd < 0 { return FlareColors.negative }
          return FlareColors.textSecondary
        }()
        PortfolioPreviewValueView(
          label: prediction.eventTitle,
          value: valueText,
          subtitle:
            "\(prediction.side.label) · \(MarketsRepositoryKt.formatQuantity(value: prediction.contracts, decimals: 8)) shares",
          valueColor: color
        )
      } else {
        QuietPortfolioMessageView(message: "No prediction positions")
      }
    }
  }

  private func holdingsPreviewCard(overview: AccountOverview?) -> some View {
    let assetCount = Set(
      state.spotHoldings.filter { $0.quantity > 0 }.map { $0.symbol.uppercased() }
    ).count
    return PortfolioDestinationCard(
      title: "Holdings",
      count: overview != nil ? "\(assetCount) \(assetCount == 1 ? "asset" : "assets")" : nil,
      onClick: { onSelectPage(.holdings) }
    ) {
      switch onEnum(of: state.holdingsPreview) {
      case .loading:
        PortfolioShimmerView(rows: 1)
      case .noneHeld:
        QuietPortfolioMessageView(message: "No assets held")
      case .holding(let holding):
        PortfolioPreviewValueView(
          label: holding.symbol,
          value: holding.valueUsd.map { MarketsRepositoryKt.formatBalance(value: $0.doubleValue) }
            ?? "—",
          subtitle: holding.subtitle
        )
      }
    }
  }

  private var vaultsPreviewCard: some View {
    let countLabel =
      state.accountVaults.isEmpty
      ? nil
      : "\(state.accountVaults.count) \(state.accountVaults.count == 1 ? "vault" : "vaults")"
    return PortfolioDestinationCard(
      title: "Vaults",
      count: countLabel,
      onClick: { onSelectPage(.vaults) }
    ) {
      if !state.vaultsLoaded && state.vaultsError == nil {
        PortfolioShimmerView(rows: 1)
      } else {
        let totalVaultValue = state.accountVaults.reduce(0.0) { $0 + $1.value }
        PortfolioPreviewValueView(
          label: "Invested",
          value: state.vaultsLoaded
            ? MarketsRepositoryKt.formatBalance(value: totalVaultValue) : "—",
          subtitle: (state.vaultsLoaded && state.vaultsError != nil) ? "Last updated earlier" : nil
        )
      }
    }
  }

  @ViewBuilder
  private var rewardsPreviewCard: some View {
    if state.rewardsAvailable && state.rewardPointsName == nil {
      let feeTier = state.rewards?.feeTier
      PortfolioDestinationCard(
        title: "Fees & referrals",
        count: feeTier?.name,
        onClick: { onSelectPage(.rewards) }
      ) {
        if !state.rewardsLoaded && !state.rewardsError && feeTier == nil {
          PortfolioShimmerView(rows: 1)
        } else {
          let rateSummary =
            feeTier.map {
              "\(PortfolioFormattingKt.formatFeeRatePercent(rate: $0.perp.takerRate)) · \(PortfolioFormattingKt.formatFeeRatePercent(rate: $0.perp.makerRate))"
            } ?? "—"
          PortfolioPreviewValueView(
            label: "Taker · maker",
            value: rateSummary,
            subtitle: nil
          )
        }
      }
    } else if state.rewardsAvailable {
      PortfolioDestinationCard(
        title: "Rewards",
        count: state.rewards?.tier?.name,
        onClick: { onSelectPage(.rewards) }
      ) {
        let points = state.rewards?.points
        if !state.rewardsLoaded && !state.rewardsError && points == nil {
          PortfolioShimmerView(rows: 1)
        } else {
          PortfolioPreviewValueView(
            label: state.rewardPointsName ?? "Points",
            value: points.map { MarketsRepositoryKt.formatCount(value: $0.total) } ?? "—",
            subtitle: nil
          )
        }
      }
    }
  }
}

struct PortfolioDestinationCard<Content: View>: View {
  let title: String
  let count: String?
  let onClick: () -> Void
  @ViewBuilder let content: () -> Content

  var body: some View {
    VStack(spacing: 0) {
      Button(action: onClick) {
        VStack(alignment: .leading, spacing: 12) {
          HStack(spacing: 8) {
            Text(title)
              .font(FlareTypography.titleMedium)
              .foregroundStyle(FlareColors.textPrimary)
            Spacer()
            if let count {
              Text(count)
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
            }
            Image(systemName: "chevron.right")
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(FlareColors.textTertiary)
          }
          content()
        }
        .padding(.vertical, 20)
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)
      .accessibilityLabel("View \(title)")

      Divider().overlay(FlareColors.borderSubtle)
    }
  }
}

struct PortfolioPreviewValueView: View {
  let label: String
  let value: String
  var subtitle: String? = nil
  var valueColor: Color = FlareColors.textPrimary

  var body: some View {
    HStack(alignment: .top) {
      VStack(alignment: .leading, spacing: 2) {
        Text(label)
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textPrimary)
        if let subtitle {
          Text(subtitle)
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
      }
      Spacer(minLength: 8)
      Text(value)
        .font(FlareTypography.labelLarge)
        .monospacedDigit()
        .foregroundStyle(valueColor)
    }
  }
}

struct PortfolioMetricView: View {
  let label: String
  let value: String

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(label)
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      Text(value)
        .font(FlareTypography.labelMedium)
        .monospacedDigit()
        .foregroundStyle(FlareColors.textPrimary)
    }
  }
}

struct SectionLabelView: View {
  let title: String

  var body: some View {
    Text(title)
      .font(FlareTypography.titleMedium)
      .foregroundStyle(FlareColors.textPrimary)
      .padding(.top, 24)
      .padding(.bottom, 8)
  }
}

struct QuietPortfolioMessageView: View {
  let message: String

  var body: some View {
    Text(message)
      .font(FlareTypography.bodyMedium)
      .foregroundStyle(FlareColors.textSecondary)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.vertical, 12)
  }
}

struct PortfolioShimmerView: View {
  var balance: Bool = false
  var rows: Int = 2

  var body: some View {
    VStack(alignment: .leading, spacing: 12) {
      if balance {
        FlareSkeletonBox(width: 200, height: 56)
      } else {
        ForEach(0..<rows, id: \.self) { _ in
          HStack {
            FlareSkeletonBox(width: 120, height: 20)
            Spacer()
            FlareSkeletonBox(width: 72, height: 20)
          }
          .padding(.vertical, 10)
        }
      }
    }
    .accessibilityLabel("Loading portfolio data")
  }
}

func pnlColor(_ pnl: Double?) -> Color {
  guard let pnl, abs(pnl) >= 0.005 else { return FlareColors.textSecondary }
  return pnl > 0 ? FlareColors.positive : FlareColors.negative
}
