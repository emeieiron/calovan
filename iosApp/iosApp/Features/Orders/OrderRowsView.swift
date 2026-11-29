import SharedLogic
import SwiftUI

struct OpenOrderRowView: View {
  let order: OpenOrder
  let symbol: String
  let isSpot: Bool
  let cancelling: Bool
  let actionsEnabled: Bool
  let onCancel: () -> Void

  var body: some View {
    let conditions = OrderPresentationKt.openOrderConditions(order: order)
    HStack(spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text(symbol)
            .font(FlareTypography.labelLarge)
            .foregroundStyle(FlareColors.textPrimary)
          if isSpot {
            InstrumentBadge(text: "SPOT")
          }
        }
        if !conditions.isEmpty {
          Text(conditions)
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
        Text(OrderPresentationKt.openOrderSummary(order: order))
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
      Spacer(minLength: 8)
      CompactActionButton(
        text: cancelling ? "Cancelling…" : "Cancel",
        fillColor: FlareColors.negative,
        contentColor: .black,
        enabled: actionsEnabled,
        action: onCancel
      )
    }
    .padding(.vertical, 16)
  }
}

struct ActiveTwapRowView: View {
  let twap: TwapOrder
  let symbol: String
  let cancelling: Bool
  let actionsEnabled: Bool
  let onCancel: () -> Void

  var body: some View {
    HStack(spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        Text(symbol)
          .font(FlareTypography.labelLarge)
          .foregroundStyle(FlareColors.textPrimary)
        Text(
          "\(twap.isBuy ? "Buy" : "Sell") · Interval: \(twap.frequencySeconds)s · Duration: \(twap.durationSeconds / 60)m"
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      }
      Spacer(minLength: 8)
      CompactActionButton(
        text: cancelling ? "Cancelling…" : "Cancel",
        fillColor: FlareColors.negative,
        contentColor: .black,
        enabled: actionsEnabled,
        action: onCancel
      )
    }
    .padding(.vertical, 12)
  }
}

struct PastTwapRowView: View {
  let twap: TwapOrder
  let symbol: String

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(symbol)
        .font(FlareTypography.labelLarge)
        .foregroundStyle(FlareColors.textPrimary)
      Text("\(twap.isBuy ? "Buy" : "Sell") · Status: \(twap.status)")
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .padding(.vertical, 12)
  }
}

struct HistoricalOrderRowView: View {
  let order: OpenOrder
  let status: String
  let symbol: String
  let isSpot: Bool

  var body: some View {
    let conditions = OrderPresentationKt.openOrderConditions(order: order)
    let title =
      order.direction.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      ? (order.isBuy ? "Buy" : "Sell")
      : order.direction
    HStack(alignment: .top, spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text(title)
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textPrimary)
          if isSpot {
            InstrumentBadge(text: "SPOT")
          }
        }
        Text("\(symbol) · \(status)")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        if !conditions.isEmpty {
          Text(conditions)
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
        }
        if order.coversPosition {
          Text("Entire position")
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
        } else if let originalSize = order.originalSize?.doubleValue {
          let remaining =
            order.remainingSize.map {
              MarketsRepositoryKt.formatQuantity(value: $0.doubleValue, decimals: 8)
            } ?? "—"
          Text(
            "\(MarketsRepositoryKt.formatQuantity(value: originalSize, decimals: 8)) ordered · \(remaining) remaining"
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        Text(order.price.map { MarketsRepositoryKt.formatPrice(value: $0.doubleValue) } ?? "Market")
          .font(FlareTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(FlareColors.textPrimary)
        Text(
          TimeFormattingKt.formatRelativeTime(
            unixMs: order.timeMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      }
    }
    .padding(.vertical, 14)
  }
}

struct TradeFillRowView: View {
  let trade: Fill
  let symbol: String
  let isSpot: Bool

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text(OrderPresentationKt.fillLabel(direction: trade.direction, action: trade.action))
            .font(FlareTypography.bodyMedium)
            .foregroundStyle(FlareColors.textPrimary)
          if isSpot {
            InstrumentBadge(text: "SPOT")
          }
        }
        Text(
          "\(symbol) · \(MarketsRepositoryKt.formatQuantity(value: trade.size, decimals: 8)) @ \(MarketsRepositoryKt.formatPrice(value: trade.price))"
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        if trade.realizedPnl != 0 {
          Text(signedBalanceAmount(trade.realizedPnl))
            .font(FlareTypography.labelMedium)
            .monospacedDigit()
            .foregroundStyle(trade.realizedPnl > 0 ? FlareColors.positive : FlareColors.negative)
        }
        Text(
          TimeFormattingKt.formatRelativeTime(
            unixMs: trade.timeMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      }
    }
    .padding(.vertical, 14)
  }
}

struct RecapRowView: View {
  let recap: SessionRecapEntity
  let onShare: () -> Void

  var body: some View {
    let isRoom = recap.kind == "ROOM"
    let badge: String = {
      if isRoom {
        return ("ROOM \(recap.roomCode ?? "")").trimmingCharacters(in: .whitespacesAndNewlines)
      }
      let side = recap.side ?? "TRADE"
      if let lev = recap.leverage?.intValue, lev > 1 {
        return "\(side) \(lev)×"
      }
      return side
    }()
    let subtitle: String = {
      if isRoom {
        let dur = recap.durationSeconds?.int64Value ?? 0
        let durText = dur >= 60 ? "\(dur / 60)m \(dur % 60)s" : "\(dur)s"
        return
          "\(recap.participantCount?.intValue ?? 1) members · \(recap.drawingCount?.intValue ?? 0) drawings · \(durText)"
      }
      var parts: [String] = []
      if let sizeLabel = recap.sizeLabel,
        !sizeLabel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      {
        parts.append(sizeLabel)
      }
      if let entry = recap.entryPrice?.doubleValue {
        parts.append("entry \(MarketsRepositoryKt.formatPrice(value: entry))")
      }
      if let exit = recap.exitPrice?.doubleValue {
        parts.append("exit \(MarketsRepositoryKt.formatPrice(value: exit))")
      }
      return parts.joined(separator: " · ")
    }()

    HStack(spacing: 10) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text(recap.symbol)
            .font(FlareTypography.labelLarge)
            .foregroundStyle(FlareColors.textPrimary)
          InstrumentBadge(text: badge)
        }
        if !subtitle.isEmpty {
          Text(subtitle)
            .font(FlareTypography.labelSmall)
            .foregroundStyle(FlareColors.textSecondary)
            .lineLimit(1)
        }
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        if let pnl = recap.pnlUsd?.doubleValue {
          Text(MarketsRepositoryKt.formatSignedBalance(value: pnl))
            .font(FlareTypography.labelLarge)
            .monospacedDigit()
            .foregroundStyle(pnl >= 0 ? FlareColors.positive : FlareColors.negative)
        }
        Text(
          TimeFormattingKt.formatRelativeTime(
            unixMs: recap.createdAtMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)
      }
      Button(action: onShare) {
        Image(systemName: "square.and.arrow.up")
          .font(.system(size: 15))
          .foregroundStyle(FlareColors.textSecondary)
          .frame(width: 36, height: 36)
      }
      .buttonStyle(.flareRowPress)
      .accessibilityLabel("Share recap card")
    }
    .padding(.vertical, 14)
  }
}

struct FundingPaymentRowView: View {
  let payment: FundingPayment
  let symbol: String

  var body: some View {
    HStack(alignment: .top, spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        Text(OrderPresentationKt.fundingLabel(payment: payment))
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Text("\(symbol) · \(MarketsRepositoryKt.formatQuantity(value: payment.size, decimals: 8))")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        Text(signedBalanceAmount(payment.amount))
          .font(FlareTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(payment.amount >= 0 ? FlareColors.positive : FlareColors.negative)
        Text(
          TimeFormattingKt.formatRelativeTime(
            unixMs: payment.timeMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textSecondary)
      }
    }
    .padding(.vertical, 14)
  }
}

struct FundMovementRowView: View {
  let transfer: FundMovement

  var body: some View {
    let incoming = transfer.kind.incoming
    let status = transfer.status.prefix(1).uppercased() + transfer.status.dropFirst()
    let refText = transfer.reference.map { " · \(AddressFormatKt.shortAddress(address: $0))" } ?? ""

    HStack(alignment: .top, spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        Text(OrderPresentationKt.fundMovementLabel(kind: transfer.kind))
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textPrimary)
        Text("\(transfer.assetSymbol) · \(status)\(refText)")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        Text((incoming ? "+" : "-") + MarketsRepositoryKt.formatBalance(value: transfer.amount))
          .font(FlareTypography.bodyMedium)
          .monospacedDigit()
          .foregroundStyle(incoming ? FlareColors.positive : FlareColors.negative)
        if transfer.timeMs > 0 {
          Text(
            TimeFormattingKt.formatRelativeTime(
              unixMs: transfer.timeMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
      }
    }
    .padding(.vertical, 14)
  }
}

struct PredictionActivityRowView: View {
  let item: PredictionActivityItem

  var body: some View {
    let pnl = item.realizedPnlUsd?.doubleValue
    let isClaimOrPayout = item.kind == .claim || item.kind == .payout
    let displayValue: String = {
      if isClaimOrPayout { return "+\(MarketsRepositoryKt.formatBalance(value: item.amountUsd))" }
      if let pnl { return (pnl >= 0 ? "+" : "") + MarketsRepositoryKt.formatBalance(value: pnl) }
      return MarketsRepositoryKt.formatBalance(value: item.amountUsd)
    }()
    let color: Color = {
      if isClaimOrPayout { return FlareColors.positive }
      if let pnl { return pnl >= 0 ? FlareColors.positive : FlareColors.negative }
      return FlareColors.textPrimary
    }()

    HStack(spacing: 12) {
      VStack(alignment: .leading, spacing: 2) {
        HStack(spacing: 6) {
          Text("\(item.kind.label) \(item.side.label)")
            .font(FlareTypography.labelLarge)
            .foregroundStyle(FlareColors.textPrimary)
          InstrumentBadge(text: "PREDICTION")
        }
        Text(item.eventTitle)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textSecondary)
          .lineLimit(1)
        Text(
          "\(MarketsRepositoryKt.formatQuantity(value: item.contracts, decimals: 8)) shares @ \(PredictionModelsKt.formatPredictionCents(priceUsd: item.priceUsd))"
        )
        .font(FlareTypography.labelSmall)
        .foregroundStyle(FlareColors.textTertiary)
      }
      Spacer(minLength: 8)
      VStack(alignment: .trailing, spacing: 2) {
        Text(displayValue)
          .font(FlareTypography.labelLarge)
          .monospacedDigit()
          .foregroundStyle(color)
        if item.timestampMs > 0 {
          Text(
            TimeFormattingKt.formatRelativeTime(
              unixMs: item.timestampMs, nowMs: PortfolioFormattingKt.currentEpochMillis())
          )
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textSecondary)
        }
      }
    }
    .padding(.vertical, 14)
  }
}

private func signedBalanceAmount(_ value: Double) -> String {
  (value > 0 ? "+" : "") + MarketsRepositoryKt.formatBalance(value: value)
}
