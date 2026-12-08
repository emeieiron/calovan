import Foundation
import SwiftUI
import UIKit

enum CalovanHaptics {
  static func impact(_ style: UIImpactFeedbackGenerator.FeedbackStyle) {
    UIImpactFeedbackGenerator(style: style).impactOccurred()
  }

  static func notification(_ type: UINotificationFeedbackGenerator.FeedbackType) {
    UINotificationFeedbackGenerator().notificationOccurred(type)
  }

  static func selection() {
    UISelectionFeedbackGenerator().selectionChanged()
  }
}

enum SensitiveClipboard {
  /// Copies sensitive text locally only and clears it automatically after 60 seconds.
  static func copy(_ value: String, expiringAfterSeconds ttl: TimeInterval = 60) {
    let board = UIPasteboard.general
    board.setItems(
      [[UIPasteboard.typeAutomatic: value]],
      options: [
        .localOnly: true,
        .expirationDate: Date().addingTimeInterval(ttl),
      ]
    )
  }
}

enum CalovanAppInfo {
  static var versionString: String {
    let short =
      Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
    let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "1"
    return "\(short) (\(build))"
  }
}

struct SharePayload: Identifiable {
  let id = UUID()
  let items: [Any]
}

struct CalovanShareSheet: UIViewControllerRepresentable {
  let items: [Any]

  func makeUIViewController(context: Context) -> UIActivityViewController {
    UIActivityViewController(activityItems: items, applicationActivities: nil)
  }

  func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private struct SensitiveContentProtectionModifier: ViewModifier {
  @Environment(\.scenePhase) private var scenePhase
  @State private var screenCaptured = UIScreen.main.isCaptured

  private var obscured: Bool {
    scenePhase != .active || screenCaptured
  }

  func body(content: Content) -> some View {
    content
      .overlay {
        if obscured {
          CalovanColors.canvas
            .ignoresSafeArea()
            .overlay {
              VStack(spacing: CalovanSpacing.md) {
                Image(systemName: "eye.slash.fill")
                  .font(.system(size: 28))
                  .foregroundStyle(CalovanColors.textSecondary)
                Text("Hidden while screen is captured or inactive")
                  .font(CalovanTypography.bodyMedium)
                  .foregroundStyle(CalovanColors.textSecondary)
              }
              .padding(CalovanSpacing.xxl)
            }
            .allowsHitTesting(false)
        }
      }
      .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification))
    { _ in
      screenCaptured = UIScreen.main.isCaptured
    }
  }
}

extension View {
  func protectSensitiveContent() -> some View {
    modifier(SensitiveContentProtectionModifier())
  }
}
