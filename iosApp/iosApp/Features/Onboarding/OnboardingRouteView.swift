import SharedLogic
import SwiftUI

struct OnboardingRouteView: View {
  let runtime: IosCalovanRuntime
  var initialMode: String? = nil
  var profileId: String? = nil
  var recoveryPhraseOnly: Bool = false
  var importTopAccessory: AnyView? = nil
  let onCompleted: () -> Void
  var onBack: (() -> Void)? = nil
  var onClose: (() -> Void)? = nil

  @StateObject private var holder: ScopedViewModelHolder<OnboardingViewModel>
  @State private var state = OnboardingUiState.companion.Empty
  @State private var introPending = true
  @Environment(\.scenePhase) private var scenePhase

  init(
    runtime: IosCalovanRuntime,
    initialMode: String? = nil,
    profileId: String? = nil,
    recoveryPhraseOnly: Bool = false,
    importTopAccessory: AnyView? = nil,
    onCompleted: @escaping () -> Void,
    onBack: (() -> Void)? = nil,
    onClose: (() -> Void)? = nil
  ) {
    self.runtime = runtime
    self.initialMode = initialMode
    self.profileId = profileId
    self.recoveryPhraseOnly = recoveryPhraseOnly
    self.importTopAccessory = importTopAccessory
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
    .animation(CalovanMotion.enter(0.22), value: state.showsWelcome(initialMode: initialMode))
  }

  private var setupFlowView: some View {
    VStack(spacing: 0) {
      ZStack {
        HStack {
          let canGoBack = !state.busy && !pastReturn
          Button(action: handleBack) {
            Image(systemName: "chevron.left")
              .font(.system(size: 18, weight: .medium))
              .foregroundStyle(canGoBack ? CalovanColors.textPrimary : CalovanColors.textDisabled)
              .frame(width: 44, height: 44)
          }
          .buttonStyle(.calovanPress)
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
                .foregroundStyle(CalovanColors.textSecondary)
                .frame(width: 32, height: 32)
                .background(CalovanColors.elevated, in: Circle())
            }
            .buttonStyle(.calovanPress)
            .padding(.trailing, 16)
            .accessibilityLabel("Close")
          }
        }
        // Making only the wallet has no later stages to count.
        if state.walletOnly {
          CalovanMarkView()
            .frame(width: 28, height: 28)
            .accessibilityHidden(true)
        } else {
          SetupProgressMarkView(stage: stage)
            .frame(width: 28, height: 28)
        }
      }
      .frame(height: 56)

      Group {
        switch state.step {
        case .welcome:
          VStack {
            Spacer()
            ProgressView().tint(CalovanColors.positive)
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
      .animation(CalovanMotion.move, value: state.step)
    }
    .background(CalovanColors.canvas)
  }
}

private struct SetupProgressMarkView: View {
  let stage: Int

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition = CalovanIgnitionController()
  @State private var shownStage: Int? = nil

  var body: some View {
    CalovanMarkView(
      barColor: { bar in
        bar <= stage ? CalovanColors.positive : CalovanColors.borderStrong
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
        CalovanHaptics.selection()
      }
      await withTaskGroup(of: Void.self) { group in
        for bar in 0...2 {
          group.addTask { @MainActor in
            let level = bar < stage ? CalovanMarkMetrics.ignitionRest : 0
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
