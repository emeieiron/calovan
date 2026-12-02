import SharedLogic
import SwiftUI

/// Multi-venue Portfolio root tab showing combined account value across all configured venues,
/// per-venue breakdown cards with venue-accurate setup/funding actions (Decibel smart trading
/// account top-up, Hyperliquid deposit gate, Jupiter Solana wallet), unified open positions, and
/// unified spot holdings.
struct UnifiedPortfolioView: View {
  let sessionHost: IosFlareSessionHost
  let onOpenVenuePortfolio: (_ venueId: String, _ openDeposit: Bool) -> Void
  let onOpenVenueAccount: (_ venueId: String, _ receive: Bool) -> Void
  let onOpenVenueSetup: (_ venueId: String) -> Void
  var onOpenWalletSetup: (() -> Void)? = nil
  let onOpenPosition: (_ venueId: String, _ marketId: String) -> Void
  let onOpenTrade: (_ canonicalId: String?, _ venueId: String, _ marketId: String) -> Void

  @State private var state = UnifiedPortfolioUiState(
    loading: true,
    anyConfiguredVenue: false,
    totalEquityUsd: nil,
    totalUnrealizedPnlUsd: 0,
    totalAvailableToTradeUsd: 0,
    venueCards: [],
    positions: [],
    spotBalances: []
  )

  var body: some View {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 20) {
        headerSection

        if !state.anyConfiguredVenue {
          unconnectedBanner
        }

        venuesSection

        if !state.positions.isEmpty {
          positionsSection
        }

        if !state.spotBalances.isEmpty {
          spotBalancesSection
        }
      }
      .padding(.horizontal, 24)
      .padding(.top, 16)
      .padding(.bottom, 32)
    }
    .refreshable {
      sessionHost.unifiedPortfolioViewModel.refresh()
    }
    .background(FlareColors.canvas.ignoresSafeArea())
    .task {
      let vm = sessionHost.unifiedPortfolioViewModel
      state = vm.uiState.value
      vm.refresh()
      await collectStateFlow(vm.uiState) { next in
        state = next
      }
    }
  }

  private var headerSection: some View {
    VStack(alignment: .leading, spacing: 6) {
      Text("Portfolio")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      if let total = state.totalEquityUsd?.doubleValue {
        Text(MarketsRepositoryKt.formatBalance(value: total))
          .font(FlareTypography.displaySmall)
          .monospacedDigit()
          .contentTransition(.numericText())
          .foregroundStyle(FlareColors.textPrimary)
      } else if state.loading {
        RoundedRectangle(cornerRadius: 8)
          .fill(FlareColors.surface)
          .frame(width: 180, height: 38)
      } else {
        Text("$0.00")
          .font(FlareTypography.displaySmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)
      }

      if state.anyConfiguredVenue {
        HStack(spacing: 14) {
          let pnl = state.totalUnrealizedPnlUsd
          if abs(pnl) >= 0.005 {
            HStack(spacing: 4) {
              Text("Open P&L")
                .foregroundStyle(FlareColors.textSecondary)
              Text(MarketsRepositoryKt.formatSignedBalance(value: pnl))
                .monospacedDigit()
                .foregroundStyle(pnl >= 0 ? FlareColors.positive : FlareColors.negative)
            }
            .font(FlareTypography.bodySmall)
          }
          if state.totalAvailableToTradeUsd > 0 {
            HStack(spacing: 4) {
              Text("Available")
                .foregroundStyle(FlareColors.textSecondary)
              Text(MarketsRepositoryKt.formatBalance(value: state.totalAvailableToTradeUsd))
                .monospacedDigit()
                .foregroundStyle(FlareColors.textPrimary)
            }
            .font(FlareTypography.bodySmall)
          }
        }
      }
    }
  }

  private var unconnectedBanner: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("No wallet set up yet")
        .font(FlareTypography.titleMedium)
        .foregroundStyle(FlareColors.textPrimary)
      Text(
        "Create or import one Flare recovery phrase to trade across Decibel, Hyperliquid, and Jupiter."
      )
      .font(FlareTypography.bodySmall)
      .foregroundStyle(FlareColors.textSecondary)

      FlareButton(text: "Set up wallet") {
        if let onOpenWalletSetup {
          onOpenWalletSetup()
        } else {
          onOpenVenueSetup(sessionHost.defaultVenueId.value)
        }
      }
    }
    .padding(16)
    .background(
      FlareColors.surface, in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private var venuesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Venues")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      VStack(spacing: 10) {
        ForEach(state.venueCards, id: \.venueId) { card in
          venueCardView(card)
        }
      }
    }
  }

  private func venueCardView(_ card: VenuePortfolioCard) -> some View {
    let dotColor: Color = {
      switch card.setupStatus {
      case .ready: FlareColors.positive
      case .awaitingFunds, .needsSetup: FlareColors.warning
      case .notConfigured: FlareColors.textTertiary
      }
    }()

    return VStack(alignment: .leading, spacing: 12) {
      Button {
        if card.hasWallet {
          onOpenVenuePortfolio(card.venueId, false)
        } else {
          onOpenVenueSetup(card.venueId)
        }
      } label: {
        HStack(alignment: .center, spacing: 12) {
          VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
              Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
              Text(card.displayName)
                .font(FlareTypography.titleMedium)
                .foregroundStyle(FlareColors.textPrimary)
              Text(card.descriptor.chainSubtitle)
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.textTertiary)
            }
            if let address = card.ownerAddress {
              Text(AddressFormatKt.shortAddress(address: address))
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
            } else {
              Text("Not configured")
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
            }
          }

          Spacer()

          VStack(alignment: .trailing, spacing: 2) {
            if let eq = card.equityUsd?.doubleValue {
              Text(MarketsRepositoryKt.formatBalance(value: eq))
                .font(FlareTypography.titleMedium)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textPrimary)
            } else if card.hasWallet {
              Text("—")
                .font(FlareTypography.titleMedium)
                .foregroundStyle(FlareColors.textSecondary)
            }
            if card.openPositionCount > 0 {
              Text("\(card.openPositionCount) open")
                .font(FlareTypography.labelSmall)
                .foregroundStyle(FlareColors.positive)
            }
          }

          Image(systemName: "chevron.right")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
        .contentShape(Rectangle())
      }
      .buttonStyle(.flarePress)

      if let hint = card.actionHint {
        HStack(spacing: 8) {
          Button {
            if !card.hasWallet || card.setupStatus == .needsSetup {
              onOpenVenueSetup(card.venueId)
            } else if card.descriptor.capabilities.inAppDeposit && card.setupStatus == .ready {
              onOpenVenuePortfolio(card.venueId, true)
            } else if card.setupStatus == .awaitingFunds {
              onOpenVenueAccount(card.venueId, true)
            } else {
              onOpenVenueAccount(card.venueId, false)
            }
          } label: {
            Text(hint)
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(FlareColors.positive.opacity(0.12), in: Capsule())
          }
          .buttonStyle(.flarePress)

          if card.hasWallet {
            Button {
              onOpenVenueAccount(card.venueId, true)
            } label: {
              Text("Receive")
                .font(FlareTypography.labelMedium)
                .foregroundStyle(FlareColors.textSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(FlareColors.elevated, in: Capsule())
            }
            .buttonStyle(.flarePress)
          }
        }
      }
    }
    .padding(14)
    .background(
      FlareColors.surface, in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
        .stroke(FlareColors.borderSubtle, lineWidth: 1)
    )
  }

  private var positionsSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Open positions")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.positions, id: \.stableKey) { item in
          Button {
            onOpenPosition(item.venueId, item.position.marketId)
          } label: {
            HStack(spacing: 12) {
              VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                  Text(item.symbol)
                    .font(FlareTypography.titleMedium)
                    .foregroundStyle(FlareColors.textPrimary)
                  Text(
                    item.position.isLong
                      ? "Long \(item.position.leverage)×" : "Short \(item.position.leverage)×"
                  )
                  .font(FlareTypography.labelSmall)
                  .foregroundStyle(
                    item.position.isLong ? FlareColors.positive : FlareColors.negative
                  )
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(
                    (item.position.isLong ? FlareColors.positive : FlareColors.negative).opacity(
                      0.14),
                    in: Capsule()
                  )
                }
                Text(
                  "\(item.venueDisplayName) · Size \(item.position.absoluteSize) · Entry \(MarketsRepositoryKt.formatPrice(value: item.position.entryPrice))"
                )
                .font(FlareTypography.bodySmall)
                .foregroundStyle(FlareColors.textSecondary)
                .lineLimit(1)
              }

              Spacer()

              VStack(alignment: .trailing, spacing: 2) {
                Text(MarketsRepositoryKt.formatSignedBalance(value: item.unrealizedPnlUsd))
                  .font(FlareTypography.titleMedium)
                  .monospacedDigit()
                  .foregroundStyle(
                    item.unrealizedPnlUsd >= 0 ? FlareColors.positive : FlareColors.negative
                  )
                Text(MarketsRepositoryKt.formatPrice(value: item.markPrice))
                  .font(FlareTypography.bodySmall)
                  .monospacedDigit()
                  .foregroundStyle(FlareColors.textSecondary)
              }
            }
            .padding(14)
            .background(
              FlareColors.surface,
              in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
            )
            .overlay(
              RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
                .stroke(FlareColors.borderSubtle, lineWidth: 1)
            )
          }
          .buttonStyle(.flarePress)
        }
      }
    }
  }

  private var spotBalancesSection: some View {
    VStack(alignment: .leading, spacing: 10) {
      Text("Spot balances")
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textSecondary)

      VStack(spacing: 8) {
        ForEach(state.spotBalances, id: \.stableKey) { item in
          HStack {
            VStack(alignment: .leading, spacing: 2) {
              HStack(spacing: 6) {
                Text(item.balance.symbol.isEmpty ? item.balance.assetId : item.balance.symbol)
                  .font(FlareTypography.titleMedium)
                  .foregroundStyle(FlareColors.textPrimary)
                Text(item.venueDisplayName)
                  .font(FlareTypography.labelSmall)
                  .foregroundStyle(FlareColors.textSecondary)
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(FlareColors.elevated, in: Capsule())
              }
              Text(MarketsRepositoryKt.formatQuantity(value: item.balance.amount, decimals: 4))
                .font(FlareTypography.bodySmall)
                .monospacedDigit()
                .foregroundStyle(FlareColors.textSecondary)
            }
            Spacer()
            Text(MarketsRepositoryKt.formatBalance(value: item.balance.valueUsd))
              .font(FlareTypography.titleMedium)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
          }
          .padding(14)
          .background(
            FlareColors.surface,
            in: RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
          )
          .overlay(
            RoundedRectangle(cornerRadius: FlareRadius.md, style: .continuous)
              .stroke(FlareColors.borderSubtle, lineWidth: 1)
          )
        }
      }
    }
  }
}
