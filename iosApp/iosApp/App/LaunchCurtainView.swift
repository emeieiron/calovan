import SharedLogic
import SwiftUI

struct LaunchCurtainView: View {
  let stage: LaunchStage
  let finishedSetup: Bool
  let locked: Bool
  let skipInitialCurtain: Bool
  let onUnlock: () -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition = FlareIgnitionController(initial: 0)
  @State private var covering: Bool
  @State private var celebrated = false
  @State private var opacity: Double
  /// The ignition plays once per launch; unlocking again just lifts the curtain.
  @State private var ignited: Bool

  init(
    stage: LaunchStage,
    finishedSetup: Bool,
    locked: Bool,
    skipInitialCurtain: Bool = false,
    onUnlock: @escaping () -> Void
  ) {
    self.stage = stage
    self.finishedSetup = finishedSetup
    self.locked = locked
    self.skipInitialCurtain = skipInitialCurtain
    self.onUnlock = onUnlock
    let shouldCover = !skipInitialCurtain || stage == .locked
    _covering = State(initialValue: shouldCover)
    _opacity = State(initialValue: shouldCover ? 1.0 : 0.0)
    _ignited = State(initialValue: skipInitialCurtain)
  }

  private var celebrating: Bool {
    finishedSetup && !celebrated
  }

  var body: some View {
    Group {
      if covering || celebrating {
        ZStack {
          FlareSplashView { bar in ignition.levels[bar] }

          if celebrating {
            Text("You’re ready to trade.")
              .font(FlareTypography.titleMedium)
              .foregroundStyle(FlareColors.textPrimary)
              .padding(.top, FlareMarkMetrics.splashMarkSize + 88)
              .transition(.flareSlide(.bottom, reduceMotion: reduceMotion))
          }

          if stage == .locked && locked {
            VStack {
              Spacer()
              VStack(spacing: 0) {
                Text("Calovan is locked")
                  .font(FlareTypography.titleLarge)
                  .foregroundStyle(FlareColors.textPrimary)
                Text("Confirm it’s you to open your account.")
                  .font(FlareTypography.bodyMedium)
                  .foregroundStyle(FlareColors.textSecondary)
                  .padding(.top, 8)
                FlareButton(text: "Unlock", action: onUnlock)
                  .padding(.top, 28)
              }
              .padding(.horizontal, 24)
              .padding(.vertical, 16)
            }
            .transition(.flareSlide(.bottom, reduceMotion: reduceMotion))
          }
        }
        .opacity(opacity)
        .ignoresSafeArea()
        .task(id: "\(stage)-\(celebrating)") {
          await handleStageChange()
        }
      }
    }
    .onChange(of: stage) { _, next in
      if next == .locked || (next == .loading && !skipInitialCurtain) {
        ignition.snapTo(0)
        opacity = 1
        covering = true
      }
    }
  }

  private func handleStageChange() async {
    switch stage {
    case .loading, .locked:
      ignition.snapTo(0)
      opacity = 1
      covering = true
    case .onboarding:
      ignition.snapTo(0)
      opacity = 1
      covering = false
    case .ready:
      if celebrating {
        await withTaskGroup(of: Void.self) { group in
          group.addTask { @MainActor in
            FlareHaptics.notification(.success)
            await ignition.ignite(reduceMotion: reduceMotion, rest: 1.0)
          }
          group.addTask { @MainActor in
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 700 : 1_500))
            guard !Task.isCancelled else { return }
            withAnimation(FlareMotion.enter(reduceMotion ? 0.12 : 0.28)) {
              opacity = 0
            }
          }
        }
        celebrated = true
        covering = false
        return
      }
      guard covering else { return }
      if ignited {
        withAnimation(FlareMotion.enter(0.16)) { opacity = 0 }
        try? await Task.sleep(for: .milliseconds(160))
        covering = false
        return
      }
      ignited = true
      async let igniteTask: Void = ignition.ignite(
        reduceMotion: reduceMotion,
        rest: 1.0,
        staggerSeconds: 0.05,
        flareSeconds: 0.15,
        settleSeconds: 0.30
      )
      // The mark starts igniting and the curtain lifts almost at once: the app is ready, so the
      // brand moment plays over it rather than holding it back.
      if !reduceMotion {
        try? await Task.sleep(for: .milliseconds(60))
      }
      withAnimation(FlareMotion.enter(reduceMotion ? 0.12 : 0.24)) {
        opacity = 0
      }
      await igniteTask
      try? await Task.sleep(for: .milliseconds(reduceMotion ? 120 : 240))
      covering = false
    }
  }
}
