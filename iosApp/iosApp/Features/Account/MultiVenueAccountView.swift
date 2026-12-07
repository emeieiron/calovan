import SharedLogic
import SwiftUI

/// Multi-venue custody hub replacing the single-venue Account screen at the app root. Lists
/// Decibel, Hyperliquid, and Jupiter wallets side-by-side while honoring every venue's custody
/// requirements (Decibel smart trading account & Main→Trading top-up, Hyperliquid deposit gate,
/// Jupiter Solana SPL wallet, and 1-tap BIP-39 phrase reuse for unconfigured venues).
struct MultiVenueAccountView: View {
  let sessionHost: IosFlareSessionHost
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
              .font(FlareTypography.headlineMedium)
              .foregroundStyle(FlareColors.textPrimary)
            Text("Self-custody wallets & trading accounts across venues.")
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
          Spacer()
          Button(action: onOpenSettings) {
            Image(systemName: "gearshape.fill")
              .font(.system(size: 18, weight: .medium))
              .foregroundStyle(FlareColors.textPrimary)
              .frame(width: 40, height: 40)
              .background(FlareColors.surface, in: Circle())
          }
          .buttonStyle(.flarePress)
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
    .background(FlareColors.canvas.ignoresSafeArea())
  }

  private func venueCustodyCard(_ summary: VenueSummary) -> some View {
    let descriptor = summary.descriptor
    let dotColor: Color = {
      switch summary.setupStatus {
      case .ready: FlareColors.positive
      case .awaitingFunds, .needsSetup: FlareColors.warning
      case .notConfigured: FlareColors.textTertiary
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
              .font(FlareTypography.titleMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .lineLimit(1)
              .fixedSize()
            Text(descriptor.chainSubtitle)
              .font(FlareTypography.labelSmall)
              .foregroundStyle(FlareColors.textTertiary)
              .lineLimit(1)
          }

          if let owner = summary.ownerAddress {
            Text("Main wallet: \(AddressFormatKt.shortAddress(address: owner))")
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
          if descriptor.setup.openTradingAccount, let sub = summary.selectedSubaccount,
            sub != summary.ownerAddress
          {
            Text("Trading account: \(AddressFormatKt.shortAddress(address: sub))")
              .font(FlareTypography.bodySmall)
              .foregroundStyle(FlareColors.textSecondary)
          }
        }

        Spacer()

        Text(statusText)
          .font(FlareTypography.labelMedium)
          .monospacedDigit()
          .foregroundStyle(
            summary.setupStatus == .ready ? FlareColors.textPrimary : FlareColors.warning
          )
          .multilineTextAlignment(.trailing)
      }

      if summary.hasWallet {
        HStack(spacing: 8) {
          Button {
            onReceiveVenue(summary.venueId)
          } label: {
            Text("Receive")
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .padding(.horizontal, 12)
              .padding(.vertical, 7)
              .background(FlareColors.elevated, in: Capsule())
          }
          .buttonStyle(.flarePress)

          if summary.setupStatus == .needsSetup {
            Button {
              onSetupVenue(summary.venueId)
            } label: {
              Text("Finish setup")
                .font(FlareTypography.labelMedium)
                .foregroundStyle(FlareColors.positive)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(FlareColors.positive.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.flarePress)
          } else if descriptor.capabilities.inAppDeposit {
            Button {
              onTopUpTradingAccount(summary.venueId)
            } label: {
              Text("Top up trading account")
                .font(FlareTypography.labelMedium)
                .foregroundStyle(FlareColors.positive)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(FlareColors.positive.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.flarePress)
          }

          Spacer()

          if descriptor.withdrawal != nil {
            Button {
              onWithdrawVenue(summary.venueId)
            } label: {
              Text("Withdraw")
                .font(FlareTypography.labelMedium)
                .foregroundStyle(FlareColors.textSecondary)
            }
            .buttonStyle(.flarePress)
          }
        }
      } else {
        FlareButton(
          text: "Set up \(descriptor.displayName) wallet",
          action: { onSetupVenue(summary.venueId) },
          style: .secondary
        )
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
}
