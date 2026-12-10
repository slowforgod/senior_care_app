import SwiftUI
import UserNotifications
import ComposeApp

/// Dose notifications: the delegate must be set before launch finishes so a `약 먹음 / 약 안 먹음 / 기억이 안남` tap that launched the app
/// in the background is delivered. Recording happens in Kotlin (MedicationNotificationBridge) on the encrypted store.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        MedicationNotificationBridge.shared.install()
        KakaoLoginBridge.install()
        return true
    }

    // Show dose alarms while the app is open, too.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let request = response.notification.request
        MedicationNotificationBridge.shared.handleResponse(
            actionIdentifier: response.actionIdentifier,
            alarmKey: request.content.userInfo["alarmKey"] as? String,
            requestIdentifier: request.identifier,
            firedAtEpochSeconds: response.notification.date.timeIntervalSince1970,
            namespace: DebugLaunch.namespace,
            completion: completionHandler
        )
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase

    init() {
        DebugLaunch.applyClockOffset() // before any clock reader is created (no-op in Release)
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea(.keyboard)
                .onOpenURL { url in KakaoLoginBridge.handleOpenUrl(url) }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active { MedicationNotificationBridge.shared.appBecameActive() }
            if phase == .background { MedicationNotificationBridge.shared.appEnteredBackground() }
        }
    }
}
