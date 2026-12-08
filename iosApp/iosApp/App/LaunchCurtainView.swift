import SharedLogic
import SwiftUI

struct LaunchCurtainView: View {
  let stage: LaunchStage
  let locked: Bool
  let skipInitialCurtain: Bool
  let onUnlock: () -> Void

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition = CalovanIgnitionController(initial: 0)
  @State private var covering: Bool
  @State private var opacity: Double
  /// The ignition plays once per launch; unlocking again just lifts the curtain.
  @State private var ignited: Bool

  init(
    stage: LaunchStage,
    locked: Bool,
    skipInitialCurtain: Bool = false,
    onUnlock: @escaping () -> Void
  ) {
    self.stage = stage
    self.locked = locked
    self.skipInitialCurtain = skipInitialCurtain
    self.onUnlock = onUnlock
    let shouldCover = !skipInitialCurtain || stage == .locked
    _covering = State(initialValue: shouldCover)
    _opacity = State(initialValue: shouldCover ? 1.0 : 0.0)
    _ignited = State(initialValue: skipInitialCurtain)
  }

  var body: some View {
    Group {
      if covering {
        ZStack {
          CalovanSplashView { bar in ignition.levels[bar] }

          if stage == .locked && locked {
            VStack {
              Spacer()
              VStack(spacing: 0) {
                Text("Calovan is locked")
                  .font(CalovanTypography.titleLarge)
                  .foregroundStyle(CalovanColors.textPrimary)
                Text("Confirm it’s you to open your account.")
                  .font(CalovanTypography.bodyMedium)
                  .foregroundStyle(CalovanColors.textSecondary)
                  .padding(.top, 8)
                CalovanButton(text: "Unlock", action: onUnlock)
                  .padding(.top, 28)
              }
              .padding(.horizontal, 24)
              .padding(.vertical, 16)
            }
            .transition(.calovanSlide(.bottom, reduceMotion: reduceMotion))
          }
        }
        .opacity(opacity)
        .ignoresSafeArea()
        .task(id: "\(stage)") {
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
    case .ready:
      guard covering else { return }
      if ignited {
        withAnimation(CalovanMotion.enter(0.16)) { opacity = 0 }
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
      withAnimation(CalovanMotion.enter(reduceMotion ? 0.12 : 0.24)) {
        opacity = 0
      }
      await igniteTask
      try? await Task.sleep(for: .milliseconds(reduceMotion ? 120 : 240))
      covering = false
    }
  }
}
