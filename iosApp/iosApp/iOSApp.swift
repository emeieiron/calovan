import SwiftUI
import UIKit

@main
struct iOSApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @State private var resignActiveOrBackground = false
    @State private var screenCaptured = UIScreen.main.isCaptured

    private var obscured: Bool {
        scenePhase != .active || resignActiveOrBackground || screenCaptured
    }

    var body: some Scene {
        WindowGroup {
            ZStack {
                ContentView()
                if obscured {
                    PrivacyShield()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.willResignActiveNotification)) { _ in
                setObscuredWithoutAnimation(true)
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didEnterBackgroundNotification)) { _ in
                setObscuredWithoutAnimation(true)
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                resignActiveOrBackground = false
            }
            .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
                setScreenCapturedWithoutAnimation(UIScreen.main.isCaptured)
            }
        }
    }

    private func setObscuredWithoutAnimation(_ value: Bool) {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            resignActiveOrBackground = value
        }
    }

    private func setScreenCapturedWithoutAnimation(_ value: Bool) {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            screenCaptured = value
        }
    }
}

private struct PrivacyShield: View {
    var body: some View {
        ZStack {
            Color("LaunchBackground")
            Image("LaunchMark")
                .resizable()
                .scaledToFit()
                .frame(width: 84, height: 84)
        }
        .ignoresSafeArea()
    }
}
