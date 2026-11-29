import SharedLogic
import SwiftUI

struct PositionsEmptyStateView: View {
  let state: PortfolioUiState

  var body: some View {
    if state.account.error != nil {
      QuietPortfolioMessageView(message: "Positions unavailable")
    } else if state.account.stale || state.account.overview == nil {
      PortfolioShimmerView(rows: 1)
    } else {
      QuietPortfolioMessageView(message: "No open positions")
    }
  }
}

struct HoldingsEmptyStateView: View {
  let state: PortfolioUiState

  var body: some View {
    if state.holdingsError != nil || state.account.error != nil {
      QuietPortfolioMessageView(message: "Holdings unavailable")
    } else if state.account.stale || state.account.overview == nil {
      PortfolioShimmerView()
    } else {
      QuietPortfolioMessageView(message: "No assets held")
    }
  }
}

struct PositionRowView: View {
  let position: Position
  let symbol: String
  let markPrice: Double?
  let enabled: Bool
  let closing: Bool
  let onClick: () -> Void

  var body: some View {
    let size = Double(position.size)
    let pnl = markPrice.flatMap { mark in size.map { (mark - position.entryPrice) * $0 } }

    Button(action: onClick) {
      HStack(spacing: 12) {
        VStack(alignment: .leading, spacing: 2) {
          Text(symbol)
            .font(FlareTypography.labelLarge)
            .foregroundStyle(FlareColors.textPrimary)
          Text(
            closing
              ? "Closing…"
              : "\(position.isLong ? "Long" : "Short") \(MarketsRepositoryKt.formatQuantity(value: abs(size ?? 0), decimals: 8)) · \(position.leverage)× · entry \(MarketsRepositoryKt.formatPrice(value: position.entryPrice))"
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
        Spacer(minLength: 8)
        VStack(alignment: .trailing, spacing: 2) {
          Text(pnl.map { MarketsRepositoryKt.formatSignedBalance(value: $0) } ?? "—")
            .font(FlareTypography.labelLarge)
            .monospacedDigit()
            .foregroundStyle(pnlColor(pnl))
          Text(markPrice.map { "Mark \(MarketsRepositoryKt.formatPrice(value: $0))" } ?? "Mark —")
            .font(FlareTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textSecondary)
        }
        Image(systemName: "chevron.right")
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(FlareColors.textTertiary)
      }
      .padding(.vertical, 16)
      .contentShape(Rectangle())
    }
    .buttonStyle(.flareRowPress)
    .disabled(!enabled)
    .accessibilityLabel("Manage \(symbol) position")
  }
}

struct HoldingRowView: View {
  let holding: SpotHolding
  let enabled: Bool
  let onClick: () -> Void

  var body: some View {
    Button(action: onClick) {
      HStack(spacing: 12) {
        VStack(alignment: .leading, spacing: 2) {
          HStack(spacing: 6) {
            Text(holding.symbol)
              .font(FlareTypography.labelLarge)
              .foregroundStyle(FlareColors.textPrimary)
            if let badge = holding.badge {
              InstrumentBadge(text: badge)
            }
          }
          Text(
            holding.isCollateral
              ? "Trading collateral"
              : "\(holding.name) · \(MarketsRepositoryKt.formatPrice(value: holding.markPrice))"
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
        Spacer(minLength: 8)
        VStack(alignment: .trailing, spacing: 2) {
          Text(
            (holding.markPrice > 0 || holding.isCollateral)
              ? MarketsRepositoryKt.formatBalance(value: holding.valueUsd)
              : "—"
          )
          .font(FlareTypography.labelLarge)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)

          if holding.reservedQuantity > 0 {
            Text(
              "\(BalanceFormattingKt.formatTokenBalance(amount: holding.reservedQuantity)) reserved"
            )
            .font(FlareTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textSecondary)
          }
          Text(
            "\(BalanceFormattingKt.formatTokenBalance(amount: holding.quantity)) \(holding.symbol)"
          )
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textSecondary)
        }
        if holding.marketAddress != nil {
          Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(FlareColors.textTertiary)
        }
      }
      .padding(.vertical, 16)
      .contentShape(Rectangle())
    }
    .buttonStyle(.flareRowPress)
    .disabled(!enabled)
  }
}

struct PredictionPositionPortfolioRowView: View {
  let position: PredictionPosition
  let busy: Bool
  let onClick: () -> Void
  let onSell: () -> Void
  let onClaim: () -> Void

  var body: some View {
    HStack(spacing: 12) {
      Button(action: onClick) {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 6) {
            Text(position.side.label)
              .font(FlareTypography.labelLarge)
              .foregroundStyle(position.side == .yes ? FlareColors.positive : FlareColors.negative)
            InstrumentBadge(text: "PREDICTION")
          }
          Text(position.eventTitle)
            .font(FlareTypography.titleSmall)
            .foregroundStyle(FlareColors.textPrimary)
            .lineLimit(2)
            .multilineTextAlignment(.leading)
          Text(
            "\(MarketsRepositoryKt.formatQuantity(value: position.contracts, decimals: 8)) shares · Avg \(PredictionModelsKt.formatPredictionCents(priceUsd: position.avgPriceUsd)) -> \(PredictionModelsKt.formatPredictionCents(priceUsd: position.markPriceUsd))"
          )
          .font(FlareTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textSecondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
      }
      .buttonStyle(.flareRowPress)

      VStack(alignment: .trailing, spacing: 6) {
        if position.claimable && !position.claimed {
          CompactActionButton(
            text: "Claim \(MarketsRepositoryKt.formatBalance(value: position.payoutUsd))",
            fillColor: FlareColors.positive,
            contentColor: .black,
            enabled: !busy,
            action: onClaim
          )
        } else if position.claimed {
          Text("Claimed")
            .font(FlareTypography.labelMedium)
            .foregroundStyle(FlareColors.positive)
        } else {
          Text(MarketsRepositoryKt.formatBalance(value: position.valueUsd))
            .font(FlareTypography.labelLarge)
            .monospacedDigit()
            .foregroundStyle(FlareColors.textPrimary)
          Text(MarketsRepositoryKt.formatSignedBalance(value: position.pnlUsd))
            .font(FlareTypography.labelSmall)
            .monospacedDigit()
            .foregroundStyle(position.pnlUsd >= 0 ? FlareColors.positive : FlareColors.negative)
          if !position.isResolved && position.contracts > 0 {
            CompactActionButton(
              text: "Sell",
              fillColor: FlareColors.negative,
              contentColor: .black,
              enabled: !busy,
              action: onSell
            )
          }
        }
      }
    }
    .padding(.vertical, 14)
  }
}

struct ClosePositionSheetView: View {
  let state: PortfolioUiState
  let position: Position
  let chain: VenueChain
  let onIntent: (PortfolioIntent) -> Void
  let onDismiss: () -> Void
  let onClosed: () -> Void

  var body: some View {
    let symbol =
      state.marketSymbols[position.marketId]
      ?? AddressFormatKt.shortAddress(address: position.marketId)
    let closing = state.closingMarket == position.marketId
    let size = abs(Double(position.size) ?? 0)
    let mark = state.markPrices[position.marketId]?.doubleValue
    let pnl = mark.flatMap { m in (Double(position.size)).map { (m - position.entryPrice) * $0 } }
    let review = state.closeReview
    let errorMessage =
      (closing ? state.actionError : nil) ?? review?.paymentError(feeToken: chain.feeToken)
    let markText = mark.map { ", about \(MarketsRepositoryKt.formatPrice(value: $0)) each" } ?? ""

    FlareConfirmSheetView(
      title: "Close this position?",
      message:
        "Flare \(position.isLong ? "sells" : "buys back") \(MarketsRepositoryKt.formatQuantity(value: size, decimals: 8)) \(symbol) at the market price\(markText).",
      confirmLabel: "Close position",
      confirmStyle: .sell,
      working: state.busy && closing,
      error: errorMessage,
      onConfirm: { onIntent(PortfolioIntentClosePosition(market: position.marketId)) },
      onDismiss: {
        onIntent(PortfolioIntentCancelClose.shared)
        onDismiss()
      }
    ) {
      VStack(spacing: 0) {
        if let pnl {
          DetailRow(
            label: "Estimated P&L", value: MarketsRepositoryKt.formatSignedBalance(value: pnl))
        }
        if state.showsNetworkFees || review != nil {
          DetailRow(
            label: "Fees",
            value: review?.feeText(chain: chain) ?? "—",
            loading: review == nil && state.closeReviewLoading
          )
        }
      }
      .padding(.top, 8)
    }
    .task(id: position.marketId) {
      onIntent(PortfolioIntentPrepareClose(market: position.marketId))
    }
    .onChange(of: state.closedMarket) { _, closed in
      if closed == position.marketId {
        onIntent(PortfolioIntentCloseHandled.shared)
        onClosed()
      }
    }
  }
}
