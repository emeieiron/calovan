import SharedLogic
import SwiftUI

/// Compact venue switcher pill placed beside the ticker in the Trade header when an asset trades
/// on multiple venues. Single-venue assets show a subtle non-interactive venue tag instead.
struct TradeVenueHeaderPill: View {
  let venueName: String
  let status: VenueSetupStatus
  let canSwitch: Bool
  let action: () -> Void

  private var dotColor: Color {
    switch status {
    case .ready: CalovanColors.positive
    case .awaitingFunds, .needsSetup: CalovanColors.warning
    case .notConfigured: CalovanColors.textTertiary
    }
  }

  var body: some View {
    if canSwitch {
      Button {
        CalovanHaptics.impact(.light)
        action()
      } label: {
        HStack(spacing: 5) {
          Circle()
            .fill(dotColor)
            .frame(width: 6, height: 6)
          Text(venueName)
            .font(CalovanTypography.labelMedium)
            .foregroundStyle(CalovanColors.textPrimary)
            .lineLimit(1)
          Image(systemName: "chevron.down")
            .font(.system(size: 10, weight: .semibold))
            .foregroundStyle(CalovanColors.textSecondary)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(CalovanColors.surface, in: Capsule())
        .overlay(Capsule().stroke(CalovanColors.borderSubtle, lineWidth: 1))
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Venue \(venueName)")
      .accessibilityHint("Switch exchange chart, order book, and order execution")
    } else {
      HStack(spacing: 5) {
        Circle()
          .fill(dotColor)
          .frame(width: 5, height: 5)
        Text(venueName)
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(CalovanColors.textSecondary)
          .lineLimit(1)
      }
      .padding(.horizontal, 8)
      .padding(.vertical, 4)
      .background(CalovanColors.surface.opacity(0.6), in: Capsule())
    }
  }
}

/// Trade-scoped venue comparison sheet showing every exchange listing the current asset: live mark
/// price, funding rate, max leverage, open position badge, and your available balance on each.
struct TradeVenuePickerSheet: View {
  let symbol: String
  let options: [TradeVenueOption]
  let onSelect: (TradeVenueOption) -> Void
  let onDismiss: () -> Void

  var body: some View {
    VStack(alignment: .leading, spacing: 0) {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text("Trade \(symbol) on")
            .font(CalovanTypography.titleLarge)
            .foregroundStyle(CalovanColors.textPrimary)
          Text("Switches chart, order book, margin, and execution atomically.")
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        Spacer()
        Button(action: onDismiss) {
          Image(systemName: "xmark")
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(CalovanColors.textSecondary)
            .frame(width: 32, height: 32)
            .background(CalovanColors.elevated, in: Circle())
        }
        .buttonStyle(.calovanPress)
        .accessibilityLabel("Close")
      }
      .padding(.horizontal, 20)
      .padding(.top, 20)
      .padding(.bottom, 14)

      ScrollView(showsIndicators: false) {
        VStack(spacing: 10) {
          ForEach(options, id: \.venueId) { option in
            venueOptionCard(option)
          }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 24)
      }
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
  }

  private func venueOptionCard(_ option: TradeVenueOption) -> some View {
    let listing = option.listing
    let dotColor: Color = {
      switch option.setupStatus {
      case .ready: CalovanColors.positive
      case .awaitingFunds, .needsSetup: CalovanColors.warning
      case .notConfigured: CalovanColors.textTertiary
      }
    }()
    let statusLabel: String = {
      if option.hasOpenPosition { return "Open position" }
      switch option.setupStatus {
      case .ready:
        if let avail = option.availableToTradeUsd?.doubleValue {
          return "$\(String(format: "%.2f", avail)) available"
        }
        return "Ready"
      case .awaitingFunds:
        switch option.venueId {
        case "hyperliquid": return "Deposit USDC to trade"
        case "phoenix": return "Activate code or deposit USDC"
        default: return "Awaiting funds"
        }
      case .needsSetup:
        return "Finish setup"
      case .notConfigured:
        return "Not set up"
      }
    }()

    return Button {
      CalovanHaptics.selection()
      onSelect(option)
      onDismiss()
    } label: {
      VStack(alignment: .leading, spacing: 10) {
        HStack(alignment: .center, spacing: 10) {
          VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 6) {
              Text(option.venueDisplayName)
                .font(CalovanTypography.titleMedium)
                .foregroundStyle(CalovanColors.textPrimary)
              if option.isSelected {
                Text("Active")
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(CalovanColors.positive)
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(CalovanColors.positive.opacity(0.14), in: Capsule())
              }
              if option.hasOpenPosition {
                Text("Position")
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(CalovanColors.warning)
                  .padding(.horizontal, 6)
                  .padding(.vertical, 2)
                  .background(CalovanColors.warning.opacity(0.14), in: Capsule())
              }
            }
            HStack(spacing: 5) {
              Circle()
                .fill(dotColor)
                .frame(width: 6, height: 6)
              Text("\(option.chainName) · \(statusLabel)")
                .font(CalovanTypography.bodySmall)
                .foregroundStyle(CalovanColors.textSecondary)
                .lineLimit(1)
            }
          }

          Spacer()

          VStack(alignment: .trailing, spacing: 2) {
            Text(MarketsRepositoryKt.formatPrice(value: listing.markPrice))
              .font(CalovanTypography.titleMedium)
              .monospacedDigit()
              .foregroundStyle(CalovanColors.textPrimary)
            HStack(spacing: 6) {
              if listing.kind == .perp {
                Text("Up to \(listing.maxLeverage)×")
                  .font(CalovanTypography.labelSmall)
                  .foregroundStyle(CalovanColors.textSecondary)
              }
              if let fundingBps = listing.fundingRateBps?.doubleValue {
                let sign = fundingBps >= 0 ? "+" : ""
                Text("\(sign)\(String(format: "%.3f", fundingBps / 100.0))%")
                  .font(CalovanTypography.labelSmall)
                  .monospacedDigit()
                  .foregroundStyle(fundingBps >= 0 ? CalovanColors.positive : CalovanColors.negative)
              }
            }
          }
        }
      }
      .padding(14)
      .background(
        option.isSelected ? CalovanColors.elevated : CalovanColors.surface,
        in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
      )
      .overlay(
        RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          .stroke(
            option.isSelected ? CalovanColors.positive.opacity(0.6) : CalovanColors.borderSubtle,
            lineWidth: 1
          )
      )
    }
    .buttonStyle(.calovanPress)
  }
}
