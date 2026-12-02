import SharedLogic
import SwiftUI

struct OnboardingRouteView: View {
  let runtime: IosFlareRuntime
  var initialMode: String? = nil
  var profileId: String? = nil
  var venueStatus: VenueSetupStatus = .notConfigured
  var hasMultipleVenues: Bool = false
  var recoveryPhraseOnly: Bool = false
  var importTopAccessory: AnyView? = nil
  var onOpenVenueSwitcher: (() -> Void)? = nil
  var onExplore: (() -> Void)? = nil
  let onCompleted: () -> Void
  var onBack: (() -> Void)? = nil
  var onClose: (() -> Void)? = nil

  @StateObject private var holder: ScopedViewModelHolder<OnboardingViewModel>
  @State private var state = OnboardingUiState(
    step: .welcome,
    profile: WalletProfile(ownerAddress: nil, apiWalletAddress: nil, ownerBackupConfirmed: false),
    profiles: [],
    activeProfileId: "legacy",
    input: "",
    apiImport: false,
    tradingAccountInput: "",
    tradingAccountCheck: .unknown,
    backupWords: [],
    backupRevealed: false,
    confirmationIndices: [],
    confirmationOptions: [:],
    confirmations: [:],
    subaccounts: [],
    subaccountsLoaded: false,
    accountLookupError: nil,
    selectedSubaccount: nil,
    accountOpened: false,
    referral: ReferralUiState(
      profileId: nil,
      owner: nil,
      suggestedCode: "",
      tradingAccount: nil,
      enabled: false,
      loading: false,
      input: "",
      eligibility: nil,
      appliedCode: nil,
      validating: false,
      valid: false,
      applying: false,
      error: nil
    ),
    setupTransaction: nil,
    setupOperation: nil,
    setupFee: nil,
    builderOptIn: true,
    builderNotice: nil,
    inApp: false,
    startedOver: false,
    reusablePhraseSources: [],
    failedSiblingVenues: [],
    busy: false,
    error: nil
  )
  @State private var introPending = true
  @Environment(\.scenePhase) private var scenePhase

  init(
    runtime: IosFlareRuntime,
    initialMode: String? = nil,
    profileId: String? = nil,
    venueStatus: VenueSetupStatus = .notConfigured,
    hasMultipleVenues: Bool = false,
    recoveryPhraseOnly: Bool = false,
    importTopAccessory: AnyView? = nil,
    onOpenVenueSwitcher: (() -> Void)? = nil,
    onExplore: (() -> Void)? = nil,
    onCompleted: @escaping () -> Void,
    onBack: (() -> Void)? = nil,
    onClose: (() -> Void)? = nil
  ) {
    self.runtime = runtime
    self.initialMode = initialMode
    self.profileId = profileId
    self.venueStatus = venueStatus
    self.hasMultipleVenues = hasMultipleVenues
    self.recoveryPhraseOnly = recoveryPhraseOnly
    self.importTopAccessory = importTopAccessory
    self.onOpenVenueSwitcher = onOpenVenueSwitcher
    self.onExplore = onExplore
    self.onCompleted = onCompleted
    self.onBack = onBack
    self.onClose = onClose
    _holder = StateObject(
      wrappedValue: ScopedViewModelHolder(runtime: runtime) { $0.onboardingViewModel() })
  }

  private var venue: VenueDescriptor {
    runtime.venue.descriptor
  }

  private var pastReturn: Bool {
    state.step == .openAccount && state.accountOpened
  }

  private var stage: Int {
    switch state.step {
    case .welcome, .import, .showBackup, .confirmBackup: 0
    case .subaccount: 1
    case .openAccount: state.accountOpened ? 2 : 1
    case .enableTrading: 2
    }
  }

  private func handleBack() {
    guard !state.busy, !pastReturn else { return }
    if state.step == .welcome, let onBack {
      onBack()
    } else {
      holder.viewModel.onIntent(intent: OnboardingIntentBack.shared)
    }
  }

  var body: some View {
    Group {
      if state.showsWelcome(initialMode: initialMode) {
        WelcomeView(
          venue: venue,
          venueStatus: venueStatus,
          hasMultipleVenues: hasMultipleVenues,
          isMultichainWalletSetup: initialMode == OnboardingContractKt.WALLET_ONLY,
          intro: introPending,
          onIntroShown: { introPending = false },
          busy: state.busy,
          reusablePhraseSources: state.reusablePhraseSources,
          error: state.error,
          onReusePhrase: { source in
            holder.viewModel.onIntent(intent: OnboardingIntentReuseExistingPhrase(source: source))
          },
          onCreate: { holder.viewModel.onIntent(intent: OnboardingIntentCreateOwner.shared) },
          onImport: { holder.viewModel.onIntent(intent: OnboardingIntentShowImport.shared) },
          onOpenVenueSwitcher: onOpenVenueSwitcher,
          onExplore: onExplore,
          onBack: onBack
        )
      } else {
        setupFlowView
      }
    }
    .task {
      if let initialMode {
        holder.viewModel.onIntent(
          intent: OnboardingIntentInitializeMode(mode: initialMode, profileId: profileId))
      }
      holder.viewModel.onIntent(intent: OnboardingIntentResumeReads.shared)
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          await collectStateFlow(holder.viewModel.uiState) { newState in
            state = newState
          }
        }
        group.addTask { @MainActor in
          for await effect in holder.viewModel.effects {
            guard !Task.isCancelled else { return }
            switch onEnum(of: effect) {
            case .completed:
              onCompleted()
            case .cancelled:
              if let onBack {
                onBack()
              } else {
                onCompleted()
              }
            }
          }
        }
      }
    }
    .onChange(of: scenePhase) { _, phase in
      // Face ID and passcode sheets only make the scene inactive; clearing then cancels the setup.
      if phase == .active {
        holder.viewModel.onIntent(intent: OnboardingIntentResumeReads.shared)
      } else if phase == .background {
        holder.viewModel.onIntent(intent: OnboardingIntentClearSensitiveState.shared)
      }
    }
    .onDisappear {
      holder.viewModel.onIntent(intent: OnboardingIntentClearSensitiveState.shared)
    }
    .interactiveDismissDisabled(state.busy || pastReturn)
    .animation(FlareMotion.enter(0.22), value: state.showsWelcome(initialMode: initialMode))
  }

  private var setupFlowView: some View {
    VStack(spacing: 0) {
      ZStack {
        HStack {
          let canGoBack = !state.busy && !pastReturn
          Button(action: handleBack) {
            Image(systemName: "chevron.left")
              .font(.system(size: 18, weight: .medium))
              .foregroundStyle(canGoBack ? FlareColors.textPrimary : FlareColors.textDisabled)
              .frame(width: 44, height: 44)
          }
          .buttonStyle(.flarePress)
          .disabled(!canGoBack)
          .padding(.leading, 4)
          .accessibilityLabel("Back")
          Spacer()
          if let closeAction = onClose ?? onBack, canGoBack {
            Button {
              holder.viewModel.onIntent(intent: OnboardingIntentClearSensitiveState.shared)
              closeAction()
            } label: {
              Image(systemName: "xmark")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(FlareColors.textSecondary)
                .frame(width: 32, height: 32)
                .background(FlareColors.elevated, in: Circle())
            }
            .buttonStyle(.flarePress)
            .padding(.trailing, 16)
            .accessibilityLabel("Close")
          }
        }
        SetupProgressMarkView(stage: stage)
          .frame(width: 28, height: 28)
      }
      .frame(height: 56)

      Group {
        switch state.step {
        case .welcome:
          VStack {
            Spacer()
            ProgressView().tint(FlareColors.positive)
            Spacer()
          }
          .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .import:
          OnboardingImportStepView(
            state: state,
            venue: venue,
            credentialParser: runtime.credentialParser,
            recoveryPhraseOnly: recoveryPhraseOnly,
            topAccessory: importTopAccessory,
            onIntent: holder.viewModel.onIntent
          )
        case .showBackup:
          OnboardingBackupStepView(
            state: state,
            chain: venue.chain,
            onIntent: holder.viewModel.onIntent
          )
        case .confirmBackup:
          OnboardingConfirmBackupStepView(
            state: state,
            chain: venue.chain,
            onIntent: holder.viewModel.onIntent
          )
        case .subaccount:
          OnboardingSubaccountStepView(
            state: state,
            venue: venue,
            onIntent: holder.viewModel.onIntent
          )
        case .openAccount:
          OnboardingOpenAccountStepView(
            state: state,
            venue: venue,
            onIntent: holder.viewModel.onIntent
          )
        case .enableTrading:
          OnboardingEnableTradingStepView(
            state: state,
            venue: venue,
            onIntent: holder.viewModel.onIntent
          )
        }
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
      .animation(FlareMotion.move, value: state.step)
    }
    .background(FlareColors.canvas)
  }
}

private struct SetupProgressMarkView: View {
  let stage: Int

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition = FlareIgnitionController()
  @State private var shownStage: Int? = nil

  var body: some View {
    FlareMarkView(
      barColor: { bar in
        bar <= stage ? FlareColors.positive : FlareColors.borderStrong
      },
      glow: { bar in
        ignition.levels[bar]
      }
    )
    .accessibilityLabel("Step \(stage + 1) of 3")
    .task(id: stage) {
      let previous = shownStage
      shownStage = stage
      if let previous, stage > previous {
        FlareHaptics.selection()
      }
      await withTaskGroup(of: Void.self) { group in
        for bar in 0...2 {
          group.addTask { @MainActor in
            let level = bar < stage ? FlareMarkMetrics.ignitionRest : 0
            await ignition.light(
              bar: bar,
              level: level,
              reduceMotion: reduceMotion || previous == nil || bar < (previous ?? 0)
            )
          }
        }
      }
    }
  }
}
