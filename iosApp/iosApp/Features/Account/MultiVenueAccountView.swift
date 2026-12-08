import SharedLogic
import SwiftUI

/// Multi-venue custody hub replacing the single-venue Account screen at the app root. Lists
/// Decibel, Hyperliquid, and Jupiter wallets side-by-side while honoring every venue's custody
/// requirements (Decibel smart trading account & Main→Trading top-up, Hyperliquid deposit gate,
/// Jupiter Solana SPL wallet, and 1-tap BIP-39 phrase reuse for unconfigured venues).
struct MultiVenueAccountView: View {
  let sessionHost: IosCalovanSessionHost
  let summaries: [VenueSummary]
  let onOpenSettings: () -> Void
  let onWithdrawVenue: (_ venueId: String) -> Void
  let onReceiveVenue: (_ venueId: String) -> Void
  let onTopUpTradingAccount: (_ venueId: String) -> Void
  let onSetupVenue: (_ venueId: String) -> Void

  var body: some View {
    ScrollView(showsIndicators: false) {
      VStack(alignment: .leading, spacing: 20) {
        HStack(alignment: .center) {
          VStack(alignment: .leading, spacing: 4) {
            Text("Accounts")
              .font(CalovanTypography.headlineMedium)
              .foregroundStyle(CalovanColors.textPrimary)
            Text("Self-custody wallets & trading accounts across venues.")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }
          Spacer()
          Button(action: onOpenSettings) {
            Image(systemName: "gearshape.fill")
              .font(.system(size: 18, weight: .medium))
              .foregroundStyle(CalovanColors.textPrimary)
              .frame(width: 40, height: 40)
              .background(CalovanColors.surface, in: Circle())
          }
          .buttonStyle(.calovanPress)
          .accessibilityLabel("Settings")
        }
        .padding(.top, 8)

        VStack(spacing: 12) {
          ForEach(summaries, id: \.venueId) { summary in
            venueCustodyCard(summary)
          }
        }

        ActionRow(
          title: "Settings",
          subtitle: "Default venue, enabled exchanges, slippage & Jev AI"
        ) {
          onOpenSettings()
        }
      }
      .padding(.horizontal, 24)
      .padding(.bottom, 32)
    }
    .background(CalovanColors.canvas.ignoresSafeArea())
  }

  private func venueCustodyCard(_ summary: VenueSummary) -> some View {
    let descriptor = summary.descriptor
    let dotColor: Color = {
      switch summary.setupStatus {
      case .ready: CalovanColors.positive
      case .awaitingFunds, .needsSetup: CalovanColors.warning
      case .notConfigured: CalovanColors.textTertiary
      }
    }()
    let statusText: String = {
      switch summary.setupStatus {
      case .ready:
        if let eq = summary.accountValueUsd?.doubleValue {
          return MarketsRepositoryKt.formatBalance(value: eq)
        }
        return "Ready"
      case .awaitingFunds:
        switch descriptor.id {
        case "hyperliquid": return "Deposit ≥ $5 USDC to activate"
        case "phoenix": return "Activate code or deposit USDC"
        default: return "Awaiting funds"
        }
      case .needsSetup:
        return descriptor.setup.openTradingAccount
          ? "Smart trading account setup pending" : "Setup pending"
      case .notConfigured:
        return "Not set up"
      }
    }()

    return VStack(alignment: .leading, spacing: 12) {
      HStack(alignment: .top) {
        VStack(alignment: .leading, spacing: 4) {
          HStack(spacing: 6) {
            Circle()
              .fill(dotColor)
              .frame(width: 7, height: 7)
            Text(descriptor.displayName)
              .font(CalovanTypography.titleMedium)
              .foregroundStyle(CalovanColors.textPrimary)
              .lineLimit(1)
              .fixedSize()
            Text(descriptor.chainSubtitle)
              .font(CalovanTypography.labelSmall)
              .foregroundStyle(CalovanColors.textTertiary)
              .lineLimit(1)
          }

          if let owner = summary.ownerAddress {
            Text("Main wallet: \(AddressFormatKt.shortAddress(address: owner))")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }
          if descriptor.setup.openTradingAccount, let sub = summary.selectedSubaccount,
            sub != summary.ownerAddress
          {
            Text("Trading account: \(AddressFormatKt.shortAddress(address: sub))")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
          }
        }

        Spacer()

        Text(statusText)
          .font(CalovanTypography.labelMedium)
          .monospacedDigit()
          .foregroundStyle(
            summary.setupStatus == .ready ? CalovanColors.textPrimary : CalovanColors.warning
          )
          .multilineTextAlignment(.trailing)
      }

      if summary.hasWallet {
        HStack(spacing: 8) {
          Button {
            onReceiveVenue(summary.venueId)
          } label: {
            Text("Receive")
              .font(CalovanTypography.labelMedium)
              .foregroundStyle(CalovanColors.textPrimary)
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(CalovanColors.elevated, in: Capsule())
          }
          .buttonStyle(.calovanPress)

          if summary.setupStatus == .needsSetup {
            Button {
              onSetupVenue(summary.venueId)
            } label: {
              Text("Finish setup")
                .font(CalovanTypography.labelMedium)
                .foregroundStyle(CalovanColors.positive)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(CalovanColors.positive.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.calovanPress)
          } else if descriptor.capabilities.inAppDeposit {
            Button {
              onTopUpTradingAccount(summary.venueId)
            } label: {
              Text("Top up trading account")
                .font(CalovanTypography.labelMedium)
                .foregroundStyle(CalovanColors.positive)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(CalovanColors.positive.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.calovanPress)
          }

          Spacer()

          if descriptor.withdrawal != nil {
            Button {
              onWithdrawVenue(summary.venueId)
            } label: {
              Text("Withdraw")
                .font(CalovanTypography.labelMedium)
                .foregroundStyle(CalovanColors.textSecondary)
            }
            .buttonStyle(.calovanPress)
          }
        }
      } else {
        CalovanButton(
          text: "Set up \(descriptor.displayName) wallet",
          action: { onSetupVenue(summary.venueId) },
          style: .secondary
        )
      }
    }
    .padding(16)
    .background(
      CalovanColors.surface, in: RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
    )
    .overlay(
      RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
        .stroke(CalovanColors.borderSubtle, lineWidth: 1)
    )
  }
}
