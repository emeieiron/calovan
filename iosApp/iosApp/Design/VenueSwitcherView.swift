import SharedLogic
import SwiftUI

struct VenueSwitcherSheet: View {
  let activeVenueId: String
  let summaries: [VenueSummary]
  let onSelectVenue: (String) -> Void
  let onDismiss: () -> Void

  var body: some View {
    FlareSheetContainer(title: "Switch venue") {
      VStack(alignment: .leading, spacing: FlareSpacing.md) {
        Text("Each venue keeps its own wallet and trading accounts.")
          .font(FlareTypography.bodyMedium)
          .foregroundStyle(FlareColors.textSecondary)

        ScrollView(showsIndicators: false) {
          VStack(spacing: 10) {
            ForEach(summaries, id: \.venueId) { summary in
              let isSelected = summary.venueId == activeVenueId
              venueCard(summary: summary, selected: isSelected)
            }
          }
        }

        Text("Switching pauses live rooms and updates your active wallet.")
          .font(FlareTypography.bodySmall)
          .foregroundStyle(FlareColors.textTertiary)
          .padding(.top, 4)
      }
    }
  }

  private func venueCard(summary: VenueSummary, selected: Bool) -> some View {
    let statusColor = statusTint(summary.setupStatus)
    let statusText = statusLabel(summary)
    let addressHint = summary.ownerAddress.map {
      " · \(AddressFormatKt.shortAddress(address: $0))"
    } ?? ""

    return Button {
      FlareHaptics.selection()
      if !selected {
        onSelectVenue(summary.venueId)
      }
      onDismiss()
    } label: {
      HStack(alignment: .center, spacing: FlareSpacing.md) {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 8) {
            Text(summary.descriptor.displayName)
              .font(FlareTypography.titleMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .lineLimit(1)

            let chainBadge =
              summary.descriptor.chain.name.caseInsensitiveCompare(summary.descriptor.displayName)
                == .orderedSame
              ? "HYPERCORE"
              : summary.descriptor.chain.name.uppercased()
            Text(chainBadge)
              .font(.system(size: 10, weight: .semibold))
              .foregroundStyle(FlareColors.textSecondary)
              .padding(.horizontal, 6)
              .padding(.vertical, 2)
              .background(FlareColors.elevated, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
              .overlay(
                RoundedRectangle(cornerRadius: 4, style: .continuous)
                  .stroke(FlareColors.borderSubtle, lineWidth: 1)
              )
          }

          Text(capabilitiesSummary(summary.descriptor))
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)
            .lineLimit(1)

          HStack(spacing: 6) {
            Circle()
              .fill(statusColor)
              .frame(width: 6, height: 6)
            Text("\(statusText)\(addressHint)")
              .font(FlareTypography.labelSmall)
              .foregroundStyle(statusColor)
              .lineLimit(1)
          }
        }

        Spacer(minLength: 8)

        VStack(alignment: .trailing, spacing: 4) {
          if let equity = summary.accountValueUsd?.doubleValue {
            Text(MarketsRepositoryKt.formatBalance(value: equity))
              .font(FlareTypography.titleSmall)
              .monospacedDigit()
              .foregroundStyle(FlareColors.textPrimary)
          }

          if selected {
            Image(systemName: "checkmark")
              .font(.system(size: 14, weight: .bold))
              .foregroundStyle(FlareColors.positive)
          }
        }
      }
      .padding(.horizontal, 16)
      .padding(.vertical, 14)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(
        selected ? FlareColors.elevated : FlareColors.surface,
        in: RoundedRectangle(cornerRadius: 16, style: .continuous)
      )
      .overlay(
        RoundedRectangle(cornerRadius: 16, style: .continuous)
          .stroke(
            selected ? FlareColors.positive.opacity(0.5) : FlareColors.borderSubtle,
            lineWidth: 1
          )
      )
      .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
    .buttonStyle(.flarePress)
    .accessibilityAddTraits(selected ? .isSelected : [])
  }

  private func capabilitiesSummary(_ descriptor: VenueDescriptor) -> String {
    var parts = ["Perps"]
    if descriptor.capabilities.spot { parts.append("Spot") }
    if descriptor.capabilities.predictions { parts.append("Predictions") }
    if descriptor.setup.openTradingAccount { parts.append("Smart account") }
    return parts.joined(separator: " · ")
  }

  private func statusLabel(_ summary: VenueSummary) -> String {
    switch summary.setupStatus {
    case .ready: "Ready"
    case .awaitingFunds: "Add funds to trade"
    case .needsSetup:
      summary.descriptor.setup.openTradingAccount ? "Finish trading account" : "Finish setup"
    case .notConfigured: "Browse or set up"
    }
  }

  private func statusTint(_ status: VenueSetupStatus) -> Color {
    switch status {
    case .ready: FlareColors.positive
    case .awaitingFunds, .needsSetup: FlareColors.warning
    case .notConfigured: FlareColors.textTertiary
    }
  }
}
