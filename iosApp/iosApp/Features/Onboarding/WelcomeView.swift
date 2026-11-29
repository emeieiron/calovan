import SharedLogic
import SwiftUI

struct WelcomeView: View {
  let venueDisplayName: String
  let intro: Bool
  let onIntroShown: () -> Void
  let busy: Bool
  let onCreate: () -> Void
  let onImport: () -> Void
  let onBack: (() -> Void)?

  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var ignition: FlareIgnitionController
  @State private var glideProgress: CGFloat
  @State private var afterglowStrength: Double
  @State private var revealProgress: Double

  private let heroMarkSize: CGFloat = 96

  init(
    venueDisplayName: String,
    intro: Bool,
    onIntroShown: @escaping () -> Void,
    busy: Bool,
    onCreate: @escaping () -> Void,
    onImport: @escaping () -> Void,
    onBack: (() -> Void)?
  ) {
    self.venueDisplayName = venueDisplayName
    self.intro = intro
    self.onIntroShown = onIntroShown
    self.busy = busy
    self.onCreate = onCreate
    self.onImport = onImport
    self.onBack = onBack
    let initial = intro ? 0.0 : 1.0
    _ignition = State(
      initialValue: FlareIgnitionController(initial: intro ? 0 : FlareMarkMetrics.ignitionRest))
    _glideProgress = State(initialValue: CGFloat(initial))
    _afterglowStrength = State(initialValue: initial)
    _revealProgress = State(initialValue: initial)
  }

  var body: some View {
    ZStack {
      FlareColors.canvas.ignoresSafeArea()

      ScrollView(showsIndicators: false) {
        VStack(alignment: .leading, spacing: 0) {
          HStack(spacing: 4) {
            if let onBack {
              Button(action: onBack) {
                Image(systemName: "chevron.left")
                  .font(.system(size: 18, weight: .medium))
                  .foregroundStyle(FlareColors.textPrimary)
                  .frame(width: 40, height: 40)
              }
              .buttonStyle(.flarePress)
              .accessibilityLabel("Back")
            }
            Text("flare")
              .font(FlareTypography.headlineSmall)
              .foregroundStyle(FlareColors.textPrimary)
            Spacer()
          }
          .frame(minHeight: 48)
          .revealed(progress: revealProgress, order: 0)

          ZStack {
            FlareAfterglowView(strength: afterglowStrength)
              .frame(width: heroMarkSize * 2.8, height: heroMarkSize * 2.8)
            let currentSize =
              FlareMarkMetrics.splashMarkSize + (heroMarkSize - FlareMarkMetrics.splashMarkSize)
              * glideProgress
            FlareMarkView(glow: { ignition.levels[$0] })
              .frame(width: currentSize, height: currentSize)
          }
          .frame(maxWidth: .infinity, minHeight: heroMarkSize * 2.4)

          Text("A clearer way\nto trade.")
            .font(FlareTypography.displaySmall)
            .foregroundStyle(FlareColors.textPrimary)
            .revealed(progress: revealProgress, order: 1)

          Text("Trade \(venueDisplayName) perps and spot\nfrom a wallet only you control.")
            .font(FlareTypography.bodyLarge)
            .foregroundStyle(FlareColors.textSecondary)
            .padding(.top, 16)
            .revealed(progress: revealProgress, order: 2)

          Spacer(minLength: 40)

          FlareButton(
            text: "Create account",
            action: onCreate,
            enabled: !busy
          )
          .revealed(progress: revealProgress, order: 3)

          FlareButton(
            text: "Import account",
            action: onImport,
            style: .outline,
            enabled: !busy
          )
          .padding(.top, 12)
          .revealed(progress: revealProgress, order: 4)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 16)
        .frame(minHeight: UIScreen.main.bounds.height * 0.85, alignment: .bottom)
      }
    }
    .task {
      onIntroShown()
      let play = intro && !reduceMotion
      guard play else {
        glideProgress = 1
        ignition.snapTo(FlareMarkMetrics.ignitionRest)
        afterglowStrength = 1
        revealProgress = 1
        return
      }
      await withTaskGroup(of: Void.self) { group in
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(120))
          withAnimation(.timingCurve(0.05, 0.7, 0.1, 1.0, duration: 0.64)) {
            glideProgress = 1
          }
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(320))
          await ignition.ignite(reduceMotion: false)
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(460))
          withAnimation(.easeOut(duration: 0.90)) {
            afterglowStrength = 1
          }
        }
        group.addTask { @MainActor in
          try? await Task.sleep(for: .milliseconds(560))
          withAnimation(.linear(duration: 0.76)) {
            revealProgress = 1
          }
        }
      }
    }
  }
}

private struct RevealedModifier: ViewModifier {
  let progress: Double
  let order: Int

  private var eased: Double {
    let start = Double(order) * 0.1
    let local = max(0, min(1, (progress - start) / 0.5))
    return 1 - pow(1 - local, 3)
  }

  func body(content: Content) -> some View {
    content
      .opacity(eased)
      .offset(y: (1 - eased) * 14)
  }
}

extension View {
  fileprivate func revealed(progress: Double, order: Int) -> some View {
    modifier(RevealedModifier(progress: progress, order: order))
  }
}
