import Lottie
import SwiftUI
import UIKit

enum FlareOutcome {
  case success
  case failure

  var resourceName: String {
    switch self {
    case .success: "order_success"
    case .failure: "order_failure"
    }
  }

  var accentColor: Color {
    switch self {
    case .success: FlareColors.positive
    case .failure: FlareColors.negative
    }
  }

  var uiAccentColor: UIColor {
    switch self {
    case .success: UIColor(red: 0.769, green: 0.961, blue: 0.392, alpha: 1.0)
    case .failure: UIColor(red: 1.0, green: 0.463, blue: 0.420, alpha: 1.0)
    }
  }
}

struct FlareOutcomeIconView: View {
  let outcome: FlareOutcome
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    let lottieColor = LottieColor(
      r: Double(outcome.uiAccentColor.cgColor.components?[0] ?? 1),
      g: Double(outcome.uiAccentColor.cgColor.components?[1] ?? 1),
      b: Double(outcome.uiAccentColor.cgColor.components?[2] ?? 1),
      a: 1.0
    )
    let colorProvider = ColorValueProvider(lottieColor)

    Group {
      if let animation = loadLottieAnimation(named: outcome.resourceName) {
        LottieView(animation: animation)
          .playbackMode(
            reduceMotion
              ? .paused(at: .progress(1.0))
              : .playing(.fromProgress(0, toProgress: 1, loopMode: .playOnce))
          )
          .valueProvider(colorProvider, for: AnimationKeypath(keys: ["ring", "**", "Color"]))
          .valueProvider(colorProvider, for: AnimationKeypath(keys: ["mark", "**", "Color"]))
          .valueProvider(colorProvider, for: AnimationKeypath(keys: ["halo", "**", "Color"]))
          .valueProvider(colorProvider, for: AnimationKeypath(keys: ["dot", "**", "Color"]))
          .frame(width: 80, height: 80)
      } else {
        Image(systemName: outcome == .success ? "checkmark.circle" : "exclamationmark.circle")
          .font(.system(size: 44, weight: .regular))
          .foregroundStyle(outcome.accentColor)
      }
    }
    .padding(.top, 14)
    .frame(width: 52, height: 66)
    .task(id: outcome) {
      if !reduceMotion {
        try? await Task.sleep(for: .milliseconds(550))
      }
      guard !Task.isCancelled else { return }
      let generator = UINotificationFeedbackGenerator()
      generator.notificationOccurred(outcome == .success ? .success : .error)
    }
  }

  private func loadLottieAnimation(named name: String) -> LottieAnimation? {
    if let url = Bundle.main.url(forResource: name, withExtension: "json") {
      return LottieAnimation.filepath(url.path)
    }
    if let url = Bundle.main.url(
      forResource: name, withExtension: "json", subdirectory: "Resources")
    {
      return LottieAnimation.filepath(url.path)
    }
    return LottieAnimation.named(name)
  }
}

private struct OutcomeRevealModifier: ViewModifier {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var revealed = false

  func body(content: Content) -> some View {
    content
      .opacity(reduceMotion || revealed ? 1 : 0)
      .offset(y: reduceMotion || revealed ? 0 : 6)
      .task {
        guard !reduceMotion, !revealed else { return }
        try? await Task.sleep(for: .milliseconds(450))
        guard !Task.isCancelled else { return }
        withAnimation(.easeOut(duration: 0.32)) {
          revealed = true
        }
      }
  }
}

extension View {
  func flareOutcomeReveal() -> some View {
    modifier(OutcomeRevealModifier())
  }
}
