import SharedLogic
import SwiftUI

struct TradingAccessSheetView: View {
  let state: SettingsUiState
  let onIntent: (SettingsIntent) -> Void
  let onDismiss: () -> Void

  var body: some View {
    CalovanSheetContainer(title: "Trading access") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          Text(
            "Keys authorized to place or cancel orders on behalf of your active trading account."
          )
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)

          if !state.delegationsLoaded {
            VStack(spacing: CalovanSpacing.sm) {
              ForEach(0..<2, id: \.self) { _ in
                RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
                  .fill(CalovanColors.elevated)
                  .frame(height: 64)
              }
            }
          } else if state.delegations.isEmpty {
            Text("No delegated trading keys found for this account.")
              .font(CalovanTypography.bodySmall)
              .foregroundStyle(CalovanColors.textSecondary)
              .padding(CalovanSpacing.md)
              .frame(maxWidth: .infinity, alignment: .leading)
              .background(CalovanColors.elevated)
              .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
          } else {
            ForEach(state.delegations, id: \.address) { key in
              HStack(alignment: .center, spacing: CalovanSpacing.sm) {
                VStack(alignment: .leading, spacing: 3) {
                  Text(AddressFormatKt.shortAddress(address: key.address))
                    .font(CalovanTypography.labelSmall)
                    .foregroundStyle(CalovanColors.textPrimary)
                  Text(tradingKeySummary(key))
                    .font(CalovanTypography.bodySmall)
                    .foregroundStyle(CalovanColors.textSecondary)
                }
                Spacer()
                Button {
                  onIntent(SettingsIntentRevokeDelegate(address: key.address))
                } label: {
                  Text("Revoke")
                    .font(CalovanTypography.labelLarge)
                    .foregroundStyle(CalovanColors.negative)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(CalovanColors.negativeMuted)
                    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.sm, style: .continuous))
                }
                .buttonStyle(.calovanPress)
                .disabled(state.busy)
              }
              .padding(CalovanSpacing.md)
              .background(CalovanColors.elevated)
              .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
            }
          }

          if let error = state.error {
            ActionNoticeView(message: error, tone: .alert)
          }

          CalovanButton(
            text: "Refresh",
            action: { onIntent(SettingsIntentLoadDelegations.shared) },
            style: .outline,
            enabled: !state.busy
          )

          CalovanButton(text: "Done", action: onDismiss)
        }
      }
    }
  }

  private func tradingKeySummary(_ key: TradingKey) -> String {
    let scopeText: String
    switch key.scope {
    case .allMarkets: scopeText = "Can trade all markets"
    case .perpMarkets: scopeText = "Can trade perp markets"
    case .spotMarkets: scopeText = "Can trade spot markets"
    case .oneMarket: scopeText = "Can trade \(key.marketId ?? "one market")"
    default: scopeText = "Can trade"
    }
    if let exp = key.expiresAtMs?.int64Value {
      return "\(scopeText) · expires \(TimeFormattingKt.formatCalendarDate(unixMs: exp))"
    }
    return scopeText
  }
}

struct SecurityRecoverySheetView: View {
  let state: SettingsUiState
  let venue: VenueDescriptor
  let onIntent: (SettingsIntent) -> Void
  let onDismiss: () -> Void

  @State private var confirmRemoval: RemovalTarget? = nil

  enum RemovalTarget: Identifiable {
    case api
    case owner

    var id: Self { self }
  }

  var body: some View {
    let caps = state.capabilities
    let setup = venue.setup
    let prefs = state.preferences
    let activeProfile =
      prefs.profiles.first(where: { $0.id == prefs.activeProfileId }) ?? prefs.profiles.first
    let ownerAddress = activeProfile?.ownerAddress ?? state.profile.ownerAddress
    let tradingKeyAddress =
      activeProfile?.selectedSubaccount ?? prefs.selectedSubaccount
      ?? state.profile.apiWalletAddress

    CalovanSheetContainer(title: "Security & recovery") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          if let ownerAddress {
            DetailRow(
              label: "Wallet address", value: AddressFormatKt.shortAddress(address: ownerAddress))
          }
          if let tradingKeyAddress {
            DetailRow(
              label: "Active trading account",
              value: AddressFormatKt.shortAddress(address: tradingKeyAddress))
          }

          if state.profile.ownerAddress != nil {
            CalovanButton(
              text: "Reveal wallet recovery secret",
              action: { onIntent(SettingsIntentExportOwner.shared) },
              style: .outline,
              enabled: !state.busy
            )
          }

          if setup.enableTrading && state.profile.apiWalletAddress != nil {
            CalovanButton(
              text: "Reveal trading key",
              action: { onIntent(SettingsIntentExportApi.shared) },
              style: .outline,
              enabled: !state.busy
            )
          }

          if state.profile.apiWalletAddress != nil {
            CalovanButton(
              text: "Remove trading key from device",
              action: { confirmRemoval = .api },
              style: .sell,
              enabled: !state.busy
            )
          }

          if state.profile.ownerAddress != nil {
            CalovanButton(
              text: "Remove wallet from device",
              action: { confirmRemoval = .owner },
              style: .sell,
              enabled: !state.busy
            )
          }

          if let error = state.error {
            ActionNoticeView(message: error, tone: .alert)
          }

          CalovanButton(text: "Close", action: onDismiss, style: .outline)
        }
      }
    }
    .background {
      Color.clear.sheet(item: $confirmRemoval) { target in
        CalovanConfirmSheetView(
          title: target == .owner ? "Remove wallet?" : "Remove trading key?",
          message: target == .owner
            ? "Make sure you have backed up your recovery phrase or key before removing this wallet from the device."
            : "Auto-trading and instant execution will stop until trading access is enabled again.",
          confirmLabel: target == .owner ? "Remove wallet" : "Remove key",
          confirmStyle: .sell,
          working: state.busy,
          error: state.error,
          onConfirm: {
            onIntent(
              target == .owner ? SettingsIntentRemoveOwner.shared : SettingsIntentRemoveApi.shared)
            confirmRemoval = nil
          },
          onDismiss: { confirmRemoval = nil }
        )
        .presentationDetents([.medium])
        .presentationBackground(CalovanColors.surface)
      }
    }
    .background {
      Color.clear.sheet(
        isPresented: Binding(
          get: { state.revealedSecret != nil },
          set: { shown in
            if !shown { onIntent(SettingsIntentHideSecret.shared) }
          }
        )
      ) {
        if let secret = state.revealedSecret {
          RevealedSecretSheetView(
            title: state.revealedSecretLabel ?? "Recovery secret",
            secret: secret,
            onDismiss: { onIntent(SettingsIntentHideSecret.shared) }
          )
          .presentationDetents([.medium])
          .presentationBackground(CalovanColors.surface)
        }
      }
    }
  }
}

private struct RevealedSecretSheetView: View {
  let title: String
  let secret: String
  let onDismiss: () -> Void

  @State private var copied = false

  var body: some View {
    CalovanSheetContainer(title: title) {
      VStack(alignment: .leading, spacing: CalovanSpacing.md) {
        ActionNoticeView(
          message:
            "Anyone with this secret controls your funds. Never share it or paste it on untrusted sites.",
          tone: .info
        )

        Text(secret)
          .font(.system(size: 12, weight: .regular, design: .monospaced))
          .foregroundStyle(CalovanColors.textPrimary)
          .textSelection(.enabled)
          .padding(CalovanSpacing.md)
          .frame(maxWidth: .infinity, alignment: .leading)
          .background(CalovanColors.elevated)
          .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
              .stroke(CalovanColors.borderSubtle, lineWidth: 1)
          )

        CalovanButton(
          text: copied ? "Copied (auto-clears in 60s)" : "Copy secret",
          action: {
            SensitiveClipboard.copy(secret, expiringAfterSeconds: 60)
            copied = true
          }
        )

        CalovanButton(text: "Hide", action: onDismiss, style: .outline)
      }
      .protectSensitiveContent()
    }
  }
}

struct BuilderSupportSheetView: View {
  let state: SettingsUiState
  let venue: VenueDescriptor
  let onIntent: (SettingsIntent) -> Void
  let onDismiss: () -> Void

  var body: some View {
    let separateSpot = venue.builderFee?.separateSpotApproval == true
    let feeToken = venue.chain.feeToken
    let rates: [Int32] = [0, 1, 2, 5, 10].filter { $0 <= state.maxBuilderFeeBps }

    CalovanSheetContainer(title: "Builder support") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.lg) {
          Text(
            "Optionally support Calovan development with a small builder fee on filled orders."
          )
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(CalovanColors.textSecondary)

          builderSection(
            title: separateSpot ? "Perp orders" : "Order builder rate",
            product: .perp,
            currentBps: state.preferences.builderFeeBps,
            approved: state.preferences.builderApproved,
            optedIn: state.preferences.builderOptedIn,
            rates: rates,
            pending: state.builderPending == .perp,
            busy: state.busy,
            onSelectBps: { bps in
              onIntent(SettingsIntentSetBuilderFeeBps(product: .perp, basisPoints: bps))
            },
            onRevoke: {
              onIntent(SettingsIntentRevokeBuilderFee(product: .perp))
            }
          )

          if separateSpot {
            builderSection(
              title: "Spot orders",
              product: .spot,
              currentBps: state.preferences.spotBuilderFeeBps,
              approved: state.preferences.spotBuilderApproved,
              optedIn: state.preferences.spotBuilderOptedIn,
              rates: rates,
              pending: state.builderPending == .spot,
              busy: state.busy,
              onSelectBps: { bps in
                onIntent(SettingsIntentSetBuilderFeeBps(product: .spot, basisPoints: bps))
              },
              onRevoke: {
                onIntent(SettingsIntentRevokeBuilderFee(product: .spot))
              }
            )
          }

          if let selfPay = state.builderSelfPay {
            VStack(alignment: .leading, spacing: CalovanSpacing.sm) {
              ActionNoticeView(
                message:
                  "Sponsored approval is unavailable right now. Continue using ~\(venue.chain.roundedFee(units: selfPay.estimate)) \(feeToken) for the network fee?",
                tone: .info
              )
              CalovanButton(
                text: "Pay fee and apply",
                action: { onIntent(SettingsIntentConfirmBuilderSelfPay.shared) },
                enabled: !state.busy,
                working: state.busy
              )
            }
          }

          if let error = state.error {
            ActionNoticeView(message: error, tone: .alert)
          }

          CalovanButton(text: "Done", action: onDismiss, style: .outline)
        }
      }
    }
  }

  private func builderSection(
    title: String,
    product: MarketKind,
    currentBps: Int32,
    approved: Bool,
    optedIn: Bool,
    rates: [Int32],
    pending: Bool,
    busy: Bool,
    onSelectBps: @escaping (Int32) -> Void,
    onRevoke: @escaping () -> Void
  ) -> some View {
    VStack(alignment: .leading, spacing: CalovanSpacing.sm) {
      HStack {
        Text(title)
          .font(CalovanTypography.titleMedium)
          .foregroundStyle(CalovanColors.textPrimary)
        Spacer()
        if pending {
          ProgressView().controlSize(.mini).tint(CalovanColors.positive)
        } else {
          Text(
            approved && optedIn && currentBps > 0
              ? "\(Double(currentBps) / 100.0, specifier: "%.2f")%" : "Off"
          )
          .font(CalovanTypography.labelSmall)
          .monospacedDigit()
          .foregroundStyle(
            approved && optedIn && currentBps > 0 ? CalovanColors.positive : CalovanColors.textSecondary
          )
        }
      }

      HStack(spacing: CalovanSpacing.xs) {
        ForEach(rates, id: \.self) { bps in
          let isSelected = (bps == 0 && !optedIn) || (optedIn && currentBps == bps)
          CalovanChip(
            text: bps == 0 ? "Off" : "\(bps) bps",
            selected: isSelected,
            enabled: !busy,
            action: {
              if bps == 0 {
                onRevoke()
              } else {
                onSelectBps(bps)
              }
            }
          )
        }
      }
    }
    .padding(CalovanSpacing.md)
    .background(CalovanColors.elevated)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }
}

struct ReferralSettingsSheetView: View {
  let state: SettingsUiState
  let onIntent: (SettingsIntent) -> Void
  let onDismiss: () -> Void

  var body: some View {
    let referral = state.referral

    CalovanSheetContainer(title: "Referrals") {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: CalovanSpacing.md) {
          if let summary = state.rewards?.referral {
            VStack(spacing: CalovanSpacing.xs) {
              if let code = summary.code {
                DetailRow(label: "Your referral code", value: code)
              }
              if let referredBy = summary.referredBy {
                DetailRow(label: "Referred by", value: referredBy)
              }
              if let count = summary.referredCount?.int32Value {
                DetailRow(label: "Referred users", value: "\(count)")
              }
              if let earned = summary.earnedUsd?.doubleValue {
                DetailRow(label: "Earned", value: MarketsRepositoryKt.formatBalance(value: earned))
              }
            }
          }

          if referral.enabled {
            ReferralCodeFieldView(
              state: referral,
              optional: false,
              explainIneligible: true,
              isBusy: referral.applying || state.busy,
              onCodeChange: { code in
                onIntent(SettingsIntentChangeReferralCode(code: code))
              }
            )

            if referral.editable || referral.pending {
              CalovanButton(
                text: referral.pending ? "Retry referral" : "Apply referral code",
                action: { onIntent(SettingsIntentRedeemReferralCode.shared) },
                enabled: referral.canApply && !referral.applying && !state.busy,
                working: referral.applying
              )
            }
          }

          CalovanButton(text: "Done", action: onDismiss, style: .outline)
        }
      }
    }
  }
}
