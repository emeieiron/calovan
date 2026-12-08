import SharedLogic
import SwiftUI
import UIKit

struct OnboardingStepLayout<Content: View, Actions: View>: View {
  let title: String
  let subtitle: String?
  @ViewBuilder let content: () -> Content
  @ViewBuilder let actions: () -> Actions

  var body: some View {
    VStack(spacing: 0) {
      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          Text(title)
            .font(CalovanTypography.headlineLarge)
            .foregroundStyle(CalovanColors.textPrimary)
            .padding(.top, 12)
          if let subtitle {
            Text(subtitle)
              .font(CalovanTypography.bodyLarge)
              .foregroundStyle(CalovanColors.textSecondary)
              .padding(.top, 12)
          }
          Spacer().frame(height: 28)
          content()
          Spacer().frame(height: 24)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
      }

      VStack(spacing: 12) {
        actions()
      }
      .padding(.horizontal, 24)
      .padding(.top, 8)
      .padding(.bottom, 16)
    }
  }
}

struct OnboardingSetupActionsView<Primary: View>: View {
  let state: OnboardingUiState
  let chain: VenueChain
  let onIntent: (OnboardingIntent) -> Void
  @ViewBuilder let primary: () -> Primary

  var body: some View {
    if let notice = state.builderNotice {
      ActionNoticeView(message: notice)
      CalovanButton(
        text: "Continue",
        action: { onIntent(OnboardingIntentFinishSetup.shared) },
        working: state.busy
      )
    } else if let fee = state.setupFee {
      switch onEnum(of: fee) {
      case .walletCanPay(let canPay):
        let feeText = chain.roundedFee(units: canPay.estimate)
        let balanceText = chain.roundedBalance(units: canPay.balance)
        ActionNoticeView(
          message:
            "Calovan couldn’t cover this step’s network fee. Your wallet can pay it: about \(feeText), from its \(balanceText)."
        )
        CalovanButton(
          text: "Pay \(feeText) and continue",
          action: { onIntent(OnboardingIntentConfirmSetupSelfPay.shared) },
          working: state.busy
        )
        CalovanButton(
          text: "Try again without paying",
          action: { onIntent(OnboardingIntentRetrySetup.shared) },
          style: .outline,
          enabled: !state.busy
        )
      case .walletNeedsFunds(let needs):
        let reserveText = chain.roundedFee(units: needs.reserve)
        let balanceText = chain.roundedBalance(units: needs.balance)
        ActionNoticeView(
          message:
            "Calovan couldn’t cover this step’s network fee, and your wallet can’t pay it yet: the network sets aside \(reserveText) before it runs, and your wallet has \(balanceText). Add \(chain.feeToken) to it, or try again later.",
          tone: .alert
        )
        FundingAddressView(address: needs.address)
        CalovanButton(
          text: "Try again",
          action: { onIntent(OnboardingIntentRetrySetup.shared) },
          working: state.busy
        )
      case .awaitingSponsor:
        ActionNoticeView(
          message:
            "Calovan couldn’t cover the network fee just now. A new wallet has no \(chain.feeToken), so nothing was charged, and everything that went through is saved. Try again in a moment."
        )
        CalovanButton(
          text: "Try again",
          action: { onIntent(OnboardingIntentRetrySetup.shared) },
          working: state.busy
        )
      case .unchecked:
        ActionNoticeView(
          message:
            "Calovan couldn’t cover this step’s network fee just now. Nothing was charged, and your progress is saved."
        )
        CalovanButton(
          text: "Try again",
          action: { onIntent(OnboardingIntentRetrySetup.shared) },
          working: state.busy
        )
      }
    } else {
      if let error = state.error {
        ActionNoticeView(message: error, tone: .alert)
      }
      primary()
    }
  }
}

struct FundingAddressView: View {
  let address: String

  var body: some View {
    HStack {
      VStack(alignment: .leading, spacing: 2) {
        Text("Your wallet")
          .font(CalovanTypography.labelSmall)
          .foregroundStyle(CalovanColors.textTertiary)
        Text(AddressFormatKt.shortAddress(address: address))
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.textPrimary)
      }
      Spacer()
      Button {
        UIPasteboard.general.string = address
        CalovanHaptics.impact(.light)
      } label: {
        Text("Copy")
          .font(CalovanTypography.labelMedium)
          .foregroundStyle(CalovanColors.positive)
          .padding(.horizontal, 10)
          .padding(.vertical, 5)
          .overlay(
            RoundedRectangle(cornerRadius: CalovanRadius.xs, style: .continuous)
              .stroke(CalovanColors.borderDefault, lineWidth: 1)
          )
      }
      .buttonStyle(.calovanPress)
      .accessibilityLabel("Copy wallet address")
    }
    .padding(.horizontal, 16)
    .padding(.vertical, 12)
    .background(CalovanColors.surface)
    .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
  }
}

struct OnboardingSubaccountStepView: View {
  let state: OnboardingUiState
  let venue: VenueDescriptor
  let onIntent: (OnboardingIntent) -> Void

  private var ownerMode: Bool {
    state.profile.ownerAddress != nil
  }

  var body: some View {
    if !ownerMode {
      OnboardingStepLayout(
        title: "Your trading account",
        subtitle: "Enter the trading account this key can trade for."
      ) {
        CalovanAddressField(
          value: Binding(
            get: { state.input },
            set: { onIntent(OnboardingIntentChangeInput(value: $0)) }
          ),
          label: "Trading account",
          placeholder: "Account address",
          enabled: !state.busy
        )
      } actions: {
        OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
          CalovanButton(
            text: "Continue",
            action: { onIntent(OnboardingIntentContinueSubaccount.shared) },
            enabled: !state.input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
            working: state.busy
          )
        }
      }
    } else if !state.subaccounts.isEmpty {
      OnboardingStepLayout(
        title: "Choose an account",
        subtitle: "Pick the trading account to use on this phone."
      ) {
        VStack(spacing: 10) {
          ForEach(Array(state.subaccounts.enumerated()), id: \.element.address) {
            index, subaccount in
            AccountOptionRow(
              subaccount: subaccount,
              position: index,
              selected: subaccount.address == state.selectedSubaccount,
              enabled: !state.busy
            ) {
              onIntent(OnboardingIntentSelectSubaccount(address: subaccount.address))
            }
          }
        }
      } actions: {
        OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
          CalovanButton(
            text: "Continue",
            action: { onIntent(OnboardingIntentContinueSubaccount.shared) },
            enabled: state.selectedSubaccount != nil,
            working: state.busy
          )
        }
      }
    } else if state.subaccountsLoaded {
      let referralActive =
        (state.referral.enabled || state.referral.pending)
        && state.referral.eligibility != .ineligible
      let primaryLabel: String = {
        if state.referral.pending {
          return state.referral.tradingAccount == nil ? "Retry referral" : "Continue"
        } else if state.error != nil {
          return "Try again"
        }
        return "Create account"
      }()

      OnboardingStepLayout(
        title: "Create your trading account",
        subtitle:
          "This wallet doesn’t have a \(venue.displayName) trading account yet. Calovan will open one and enable trading on this phone. You’ll confirm twice."
      ) {
        VStack(alignment: .leading, spacing: 24) {
          if referralActive {
            ReferralCodeFieldView(
              state: state.referral,
              optional: true,
              isBusy: state.busy,
              onCodeChange: { onIntent(OnboardingIntentChangeReferralCode(code: $0)) }
            )
          }
          NetworkFeeLineView(
            label: "Network fees",
            covered: state.setupFee == nil
          )
        }
      } actions: {
        OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
          CalovanButton(
            text: primaryLabel,
            action: { onIntent(OnboardingIntentCreateSubaccount.shared) },
            enabled: !referralActive || state.referral.canContinue,
            working: state.busy
          )
          CalovanButton(
            text: "Check again",
            action: { onIntent(OnboardingIntentDiscoverSubaccounts.shared) },
            style: .outline,
            enabled: !state.busy
          )
        }
      }
    } else if state.busy || state.accountLookupError == nil {
      OnboardingStepLayout(
        title: "Find your account",
        subtitle: nil
      ) {
        VStack(spacing: 10) {
          ForEach(0..<2, id: \.self) { _ in
            CalovanSkeletonBox(height: 72, cornerRadius: CalovanRadius.md)
          }
        }
      } actions: {
        EmptyView()
      }
    } else {
      OnboardingStepLayout(
        title: "Find your account",
        subtitle: state.accountLookupError
      ) {
        EmptyView()
      } actions: {
        OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
          EmptyView()
        }
      }
    }
  }
}

private struct AccountOptionRow: View {
  let subaccount: TradingAccount
  let position: Int
  let selected: Bool
  let enabled: Bool
  let onSelect: () -> Void

  private var title: String {
    let label = (subaccount.label ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    if !label.isEmpty { return label }
    return subaccount.primary ? "Primary account" : "Account \(position + 1)"
  }

  var body: some View {
    Button(action: onSelect) {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text(title)
            .font(CalovanTypography.titleMedium)
            .foregroundStyle(CalovanColors.textPrimary)
          Text(AddressFormatKt.shortAddress(address: subaccount.address))
            .font(CalovanTypography.bodySmall)
            .foregroundStyle(CalovanColors.textSecondary)
        }
        Spacer()
        ZStack {
          Circle()
            .stroke(selected ? CalovanColors.positive : CalovanColors.borderStrong, lineWidth: 2)
            .frame(width: 22, height: 22)
          if selected {
            Circle()
              .fill(CalovanColors.positive)
              .frame(width: 10, height: 10)
          }
        }
      }
      .padding(16)
      .background(CalovanColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous))
      .overlay(
        RoundedRectangle(cornerRadius: CalovanRadius.md, style: .continuous)
          .stroke(selected ? CalovanColors.positive : CalovanColors.borderSubtle, lineWidth: 1)
      )
    }
    .buttonStyle(.calovanPress)
    .disabled(!enabled)
  }
}

struct OnboardingOpenAccountStepView: View {
  let state: OnboardingUiState
  let venue: VenueDescriptor
  let onIntent: (OnboardingIntent) -> Void

  private var stalled: Bool {
    !state.busy && (state.error != nil || state.setupFee != nil)
  }

  private var referralActive: Bool {
    !state.accountOpened && (state.referral.enabled || state.referral.pending)
      && state.referral.eligibility != .ineligible
  }

  private var primaryButtonText: String {
    if state.referral.pending && !state.accountOpened {
      return state.referral.tradingAccount == nil ? "Retry referral" : "Continue"
    }
    if stalled { return "Try again" }
    if state.accountOpened { return "Enable trading" }
    return "Open account"
  }

  var body: some View {
    OnboardingStepLayout(
      title: "Open your trading account",
      subtitle:
        "Calovan opens a \(venue.displayName) trading account for your new wallet and adds a trading key to this phone, so your orders sign instantly. The key can trade, but it can’t move funds out."
    ) {
      VStack(alignment: .leading, spacing: 12) {
        VStack(spacing: 0) {
          SetupTaskRow(
            title: "Trading account",
            status: state.accountOpened
              ? .done : (state.busy ? .working : (stalled ? .stalled : .waiting)),
            subtitle: state.accountOpened
              ? "Open"
              : (state.busy
                ? "Opening…"
                : (stalled
                  ? "Not opened yet" : "A \(venue.displayName) account for your new wallet"))
          )
          Divider().overlay(CalovanColors.borderSubtle)
          SetupTaskRow(
            title: "Trading on this phone",
            status: !state.accountOpened
              ? .waiting : (state.busy ? .working : (stalled ? .stalled : .waiting)),
            subtitle: !state.accountOpened
              ? "Once the account is open"
              : (state.busy ? "Enabling…" : (stalled ? "Not enabled yet" : "Ready to enable"))
          )
        }
        .padding(.horizontal, 16)
        .background(CalovanColors.surface)
        .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.lg, style: .continuous))

        BoxRowSurface {
          SwitchRow(
            title: "Support Calovan",
            subtitle:
              "Adds 0.05% to your trades to fund Calovan’s development. Change it anytime in Settings.",
            isOn: Binding(
              get: { state.builderOptIn },
              set: { if !state.busy { onIntent(OnboardingIntentSetBuilderOptIn(enabled: $0)) } }
            ),
            enabled: !state.busy
          )
        }

        if referralActive {
          ReferralCodeFieldView(
            state: state.referral,
            optional: true,
            isBusy: state.busy,
            onCodeChange: { onIntent(OnboardingIntentChangeReferralCode(code: $0)) }
          )
          .padding(.top, 12)
        }

        NetworkFeeLineView(
          label: "Network fees",
          covered: state.setupFee == nil
        )
        .padding(.top, 4)
      }
    } actions: {
      OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
        CalovanButton(
          text: primaryButtonText,
          action: { onIntent(OnboardingIntentOpenAccount.shared) },
          enabled: !referralActive || state.referral.canContinue,
          working: state.busy
        )
      }
    }
  }
}

struct OnboardingEnableTradingStepView: View {
  let state: OnboardingUiState
  let venue: VenueDescriptor
  let onIntent: (OnboardingIntent) -> Void

  private var subtitleText: String {
    let account = state.selectedSubaccount.map { AddressFormatKt.shortAddress(address: $0) }
    return "Calovan adds a trading key to this phone so your orders sign instantly. It can trade"
      + (account.map { " for \($0)" } ?? "") + ", but it can’t move funds out."
  }

  var body: some View {
    OnboardingStepLayout(
      title: "Enable trading",
      subtitle: subtitleText
    ) {
      VStack(alignment: .leading, spacing: 16) {
        if let builderFee = venue.builderFee, builderFee.offeredInSetup {
          BoxRowSurface {
            SwitchRow(
              title: "Support Calovan",
              subtitle:
                "Adds \(OnboardingStepRulesKt.percentOfBps(bps: builderFee.defaultBps)) to your trades to fund Calovan’s development. Change it anytime in Settings.",
              isOn: Binding(
                get: { state.builderOptIn },
                set: { if !state.busy { onIntent(OnboardingIntentSetBuilderOptIn(enabled: $0)) } }
              ),
              enabled: !state.busy
            )
          }
        }
        if venue.feePolicy.showsNetworkFees {
          NetworkFeeLineView(
            label: "Network fee",
            covered: state.setupFee == nil
          )
        }
      }
    } actions: {
      OnboardingSetupActionsView(state: state, chain: venue.chain, onIntent: onIntent) {
        CalovanButton(
          text: state.error != nil ? "Try again" : "Enable trading",
          action: { onIntent(OnboardingIntentEnableTrading.shared) },
          working: state.busy
        )
      }
    }
  }
}

private enum SetupTaskStatus {
  case waiting
  case working
  case done
  case stalled
}

private struct SetupTaskRow: View {
  let title: String
  let status: SetupTaskStatus
  let subtitle: String

  var body: some View {
    HStack(spacing: 14) {
      ZStack {
        switch status {
        case .waiting:
          Circle()
            .stroke(CalovanColors.borderStrong, lineWidth: 1.5)
            .frame(width: 18, height: 18)
        case .working:
          ProgressView()
            .controlSize(.small)
            .tint(CalovanColors.positive)
        case .done:
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 20))
            .foregroundStyle(CalovanColors.positive)
        case .stalled:
          Circle()
            .stroke(CalovanColors.warning, lineWidth: 1.5)
            .frame(width: 18, height: 18)
        }
      }
      .frame(width: 22, height: 22)

      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(CalovanTypography.bodyLarge)
          .foregroundStyle(CalovanColors.textPrimary)
        Text(subtitle)
          .font(CalovanTypography.bodySmall)
          .foregroundStyle(
            status == .done
              ? CalovanColors.positive
              : (status == .stalled ? CalovanColors.warning : CalovanColors.textSecondary)
          )
      }
      Spacer()
    }
    .padding(.vertical, 14)
  }
}

private struct BoxRowSurface<Content: View>: View {
  @ViewBuilder let content: () -> Content

  var body: some View {
    content()
      .padding(.horizontal, 16)
      .background(CalovanColors.surface)
      .clipShape(RoundedRectangle(cornerRadius: CalovanRadius.lg, style: .continuous))
  }
}

private struct NetworkFeeLineView: View {
  let label: String
  let covered: Bool

  var body: some View {
    HStack {
      Text(label)
        .font(CalovanTypography.bodyMedium)
        .foregroundStyle(CalovanColors.textSecondary)
      Spacer()
      if covered {
        HStack(spacing: 6) {
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 14))
            .foregroundStyle(CalovanColors.positive)
          Text("Covered by Calovan")
            .font(CalovanTypography.bodyMedium)
            .foregroundStyle(CalovanColors.textPrimary)
        }
      } else {
        Text("Not covered right now")
          .font(CalovanTypography.bodyMedium)
          .foregroundStyle(CalovanColors.warning)
      }
    }
    .padding(.horizontal, 4)
  }
}
