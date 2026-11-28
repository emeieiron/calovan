import SwiftUI
import UIKit
import UserNotifications
import FirebaseCore
import FirebaseMessaging
import Shared

final class FlareAppDelegate:
    NSObject,
    UIApplicationDelegate,
    UNUserNotificationCenterDelegate,
    MessagingDelegate
{
    static func configureFirebaseIfNeeded() {
        guard FirebaseApp.app() == nil else { return }
        let venue = (Bundle.main.object(forInfoDictionaryKey: "FlareVenue") as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased() ?? "jupiter"
        let plistName = "GoogleService-Info-\(venue.isEmpty ? "jupiter" : venue)"
        if let path = Bundle.main.path(forResource: plistName, ofType: "plist"),
           let options = FirebaseOptions(contentsOfFile: path)
        {
            FirebaseApp.configure(options: options)
        } else {
            FirebaseApp.configure()
        }
    }

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        Self.configureFirebaseIfNeeded()
        UNUserNotificationCenter.current().delegate = self
        Messaging.messaging().delegate = self
        application.registerForRemoteNotifications()
        return true
    }

    func application(
        _ application: UIApplication,
        didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        Messaging.messaging().apnsToken = deviceToken
    }

    func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
        guard let token = fcmToken, !token.isEmpty else { return }
        IosPushBridge.shared.onFcmTokenReceived(token: token)
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .badge, .sound])
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(FlareAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var resignActiveOrBackground = false
    @State private var screenCaptured = UIScreen.main.isCaptured

    init() {
        FlareAppDelegate.configureFirebaseIfNeeded()
        RoomVoiceBridge.shared.install()
    }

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
            .onOpenURL { url in
                _ = IosRoomInviteBridge.shared.handleUrl(urlString: url.absoluteString)
            }
            .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                if let url = activity.webpageURL {
                    _ = IosRoomInviteBridge.shared.handleUrl(urlString: url.absoluteString)
                }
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
