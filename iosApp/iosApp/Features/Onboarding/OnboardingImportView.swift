import SharedLogic
import SwiftUI
import UIKit

private enum HintTone {
  case neutral
  case recognized
  case alert
}

private struct CredentialHint {
  let message: String
  let tone: HintTone
}

struct OnboardingImportStepView: View {
  let state: OnboardingUiState
  let venue: VenueDescriptor
  let credentialParser: CredentialParser
  var recoveryPhraseOnly: Bool = false
  var topAccessory: AnyView? = nil
  let onIntent: (OnboardingIntent) -> Void

  @State private var secretVisible = false
  @FocusState private var secretFocused: Bool

  private var format: CredentialFormat {
    credentialParser.detect(input: state.input)
  }

  private var wordCount: Int {
    state.input.trimmingCharacters(in: .whitespacesAndNewlines)
      .split(whereSeparator: { $0.isWhitespace })
      .count
  }

  private var phraseAsTradingKey: Bool {
    state.apiImport && format == .recoveryPhrase
  }

  private var keyInPhraseOnlyMode: Bool {
    recoveryPhraseOnly && format == .privateKey
  }

  private var tradingAccountUsable: Bool {
    state.tradingAccountCheck == .unknown || state.tradingAccountCheck == .tradingAccount
  }

  private var ready: Bool {
    if recoveryPhraseOnly {
      return format == .recoveryPhrase
    }
    return format != .unknown && !phraseAsTradingKey
      && (!state.apiImport
        || !state.tradingAccountInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
      && (!state.apiImport || tradingAccountUsable)
  }

  private var credentialHint: CredentialHint? {
    if state.input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return nil }
    if keyInPhraseOnlyMode {
      return CredentialHint(
        message: "Switch to Venue key above to import a single-chain private key.",
        tone: .alert
      )
    }
    if phraseAsTradingKey {
      return CredentialHint(
        message: "A trading key is a private key, not a recovery phrase.", tone: .alert)
    }
    switch format {
    case .recoveryPhrase:
      let suffix = recoveryPhraseOnly ? " · All 3 venues" : ""
      return CredentialHint(
        message: "\(wordCount)-word recovery phrase\(suffix)", tone: .recognized)
    case .privateKey:
      return CredentialHint(message: "Private key", tone: .recognized)
    case .unknown:
      return CredentialHint(
        message: recoveryPhraseOnly
          ? "Enter your 12 or 24-word recovery phrase."
          : "Enter 12 or 24 words, or a private key.",
        tone: .neutral
      )
    }
  }

  var body: some View {
    OnboardingStepLayout(
      title: recoveryPhraseOnly ? "Import recovery phrase" : "Import your account",
      subtitle: recoveryPhraseOnly
        ? "Enter a 12 or 24-word recovery phrase to unlock Jupiter, Phoenix, Decibel, and Hyperliquid."
        : "Enter the recovery phrase or private key of the \(venue.displayName) account you want to use."
    ) {
      VStack(alignment: .leading, spacing: 10) {
        if let topAccessory {
          topAccessory
            .padding(.bottom, 6)
        }
        secretField
        hintView(credentialHint)

        if !recoveryPhraseOnly && venue.setup.enableTrading
          && (format == .privateKey || state.apiImport)
        {
          VStack(alignment: .leading, spacing: 10) {
            FlareSegmentedControl(
              options: [false, true],
              selected: state.apiImport,
              label: { $0 ? "Trading key" : "Owner key" },
              onSelect: { enabled in
                if !state.busy {
                  onIntent(OnboardingIntentSetApiImport(enabled: enabled))
                }
              }
            )
            Text(
              state.apiImport
                ? "A trading key can only trade for one account. Deposits and withdrawals stay with its owner."
                : "The key that owns the account. It can trade, deposit and withdraw."
            )
            .font(FlareTypography.bodySmall)
            .foregroundStyle(FlareColors.textSecondary)

            if state.apiImport {
              FlareAddressField(
                value: Binding(
                  get: { state.tradingAccountInput },
                  set: { onIntent(OnboardingIntentChangeTradingAccount(value: $0)) }
                ),
                label: "Trading account",
                placeholder: "Account address",
                enabled: !state.busy,
                submitLabel: .done,
                onSubmit: {
                  if ready && !state.busy {
                    onIntent(OnboardingIntentImportCredential.shared)
                  }
                }
              )
              .padding(.top, 6)
              hintView(tradingAccountHint(state.tradingAccountCheck))
            }
          }
          .padding(.top, 16)
        }
      }
    } actions: {
      OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
        FlareButton(
          text: "Import",
          action: { onIntent(OnboardingIntentImportCredential.shared) },
          enabled: ready,
          working: state.busy
        )
      }
    }
    .protectSensitiveContent()
  }

  private var secretField: some View {
    let recognized =
      recoveryPhraseOnly
      ? format == .recoveryPhrase
      : (format != .unknown && !phraseAsTradingKey)
    let borderColor: Color =
      recognized
      ? FlareColors.positive.opacity(0.6)
      : (secretFocused ? FlareColors.borderStrong : FlareColors.borderSubtle)

    return VStack(alignment: .leading, spacing: 10) {
      HStack {
        Text(recoveryPhraseOnly ? "Recovery phrase" : "Recovery phrase or private key")
          .font(FlareTypography.labelSmall)
          .foregroundStyle(FlareColors.textTertiary)
        Spacer()
        if state.input.isEmpty {
          Button {
            if let pasted = UIPasteboard.general.string?.trimmingCharacters(
              in: .whitespacesAndNewlines),
              !pasted.isEmpty
            {
              onIntent(OnboardingIntentChangeInput(value: pasted))
              if credentialParser.detect(input: pasted) != .unknown {
                UIPasteboard.general.items = []
              }
            }
          } label: {
            Text("Paste")
              .font(FlareTypography.labelMedium)
              .foregroundStyle(FlareColors.positive)
              .padding(.horizontal, 10)
              .padding(.vertical, 5)
              .overlay(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                  .stroke(FlareColors.borderDefault, lineWidth: 1)
              )
          }
          .buttonStyle(.flarePress)
          .disabled(state.busy)
        } else {
          HStack(spacing: 6) {
            Button {
              secretVisible.toggle()
            } label: {
              Image(systemName: secretVisible ? "eye.slash" : "eye")
                .font(.system(size: 16))
                .foregroundStyle(FlareColors.textSecondary)
                .frame(width: 32, height: 32)
                .background(Circle().fill(Color.clear))
            }
            .buttonStyle(.flarePress)
            .disabled(state.busy)
            .accessibilityLabel(secretVisible ? "Hide" : "Show")

            Button {
              onIntent(OnboardingIntentChangeInput(value: ""))
            } label: {
              Image(systemName: "xmark")
                .font(.system(size: 15))
                .foregroundStyle(FlareColors.textSecondary)
                .frame(width: 32, height: 32)
            }
            .buttonStyle(.flarePress)
            .disabled(state.busy)
            .accessibilityLabel("Clear")
          }
        }
      }
      .frame(minHeight: 28)

      Group {
        if secretVisible {
          TextField(
            "",
            text: Binding(
              get: { state.input },
              set: { onIntent(OnboardingIntentChangeInput(value: $0)) }
            ),
            prompt: Text(
              recoveryPhraseOnly ? "12 or 24 words" : "12 or 24 words, or a private key"
            ).foregroundStyle(FlareColors.textDisabled),
            axis: .vertical
          )
          .lineLimit(4...8)
        } else {
          SecureField(
            "",
            text: Binding(
              get: { state.input },
              set: { onIntent(OnboardingIntentChangeInput(value: $0)) }
            ),
            prompt: Text(
              recoveryPhraseOnly ? "12 or 24 words" : "12 or 24 words, or a private key"
            ).foregroundStyle(FlareColors.textDisabled)
          )
        }
      }
      .font(FlareTypography.bodyLarge)
      .foregroundStyle(state.busy ? FlareColors.textDisabled : FlareColors.textPrimary)
      .tint(FlareColors.positive)
      .textInputAutocapitalization(.never)
      .autocorrectionDisabled()
      .focused($secretFocused)
      .disabled(state.busy)
      .frame(minHeight: 84, alignment: .topLeading)
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 14)
    .background(FlareColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: FlareRadius.lg, style: .continuous))
    .overlay(
      RoundedRectangle(cornerRadius: FlareRadius.lg, style: .continuous)
        .stroke(borderColor, lineWidth: 1)
    )
  }

  @ViewBuilder
  private func hintView(_ hint: CredentialHint?) -> some View {
    if let hint {
      let color: Color =
        switch hint.tone {
        case .recognized: FlareColors.positive
        case .alert: FlareColors.negative
        case .neutral: FlareColors.textTertiary
        }
      HStack(spacing: 6) {
        if hint.tone == .recognized {
          Image(systemName: "checkmark")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(color)
        }
        Text(hint.message)
          .font(FlareTypography.bodySmall)
          .foregroundStyle(color)
      }
      .frame(minHeight: 20, alignment: .leading)
    } else {
      Spacer().frame(height: 20)
    }
  }

  private func tradingAccountHint(_ check: TradingAccountCheck) -> CredentialHint? {
    switch check {
    case .unknown: nil
    case .tradingAccount: CredentialHint(message: "Active trading account", tone: .recognized)
    case .closed: CredentialHint(message: "This trading account is closed.", tone: .alert)
    case .keyAddress:
      CredentialHint(
        message: "That’s this key’s own address. Enter the account it trades for.", tone: .alert)
    case .wallet:
      CredentialHint(message: "That’s a wallet, not a trading account.", tone: .alert)
    }
  }
}
