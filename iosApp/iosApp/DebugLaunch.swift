import Foundation
import ComposeApp
#if DEBUG
import Security
#endif

/// Launch-time options. The relay comes from the build (Info.plist) in every configuration; the other properties are
/// nil in a Release build, where none of the debug code below exists:
/// the test namespace, the one-shot storage fault and the key removal are all compiled only under `#if DEBUG`.
enum DebugLaunch {
    static var namespace: String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "CAREFULL_NAMESPACE")
        #else
        return nil
        #endif
    }

    /// Voice Q&A relay. Debug builds may override it with `-CAREFULL_RELAY_URL https://… -CAREFULL_RELAY_TOKEN …`;
    /// otherwise (and always in Release) it comes from Info.plist, filled from Secrets.xcconfig at build time.
    static var relayUrl: String? {
        #if DEBUG
        if let url = UserDefaults.standard.string(forKey: "CAREFULL_RELAY_URL") { return url }
        #endif
        return BuildRelay.host.map { "https://\($0)" }
    }

    static var relayToken: String? {
        #if DEBUG
        if let token = UserDefaults.standard.string(forKey: "CAREFULL_RELAY_TOKEN") { return token }
        #endif
        return BuildRelay.token
    }

    /// `-CAREFULL_TEST_SESSION 1` (UI tests of the signed-in screens): start signed in on a fake in-memory session whose
    /// account calls never leave the device. Always false in Release.
    static var fakeSession: Bool {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "CAREFULL_TEST_SESSION") == "1"
        #else
        return false
        #endif
    }

    /// `-CAREFULL_TEST_CHECKIN 1` (check-in UI tests, with `-CAREFULL_TEST_SESSION 1`): keeps the morning/evening check-in on in
    /// the fake session, which turns it off by default. Always false in Release.
    static var checkinInTestSession: Bool {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "CAREFULL_TEST_CHECKIN") == "1"
        #else
        return false
        #endif
    }

    /// `-CAREFULL_TEST_ENVELOPE <scenario>` (envelope UI tests): a synthetic camera and reader, no camera needed. Always nil in
    /// Release (and the Kotlin side ignores it in a non-debug binary).
    static var envelopeFixture: String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "CAREFULL_TEST_ENVELOPE")
        #else
        return nil
        #endif
    }

    /// `-CAREFULL_CLOCK_OFFSET_SEC <seconds>` (UI tests): shifts the app clock so tests do not depend on the wall clock.
    /// Compiled only under `#if DEBUG`; in Release the Kotlin offset stays 0.
    /// While it is set, notification delivery and notification actions are not valid: iOS fires
    /// the scheduled alarms at real time, while the app plans and records them on the shifted clock.
    static func applyClockOffset() {
        #if DEBUG
        // Read from the raw arguments: UserDefaults would treat a negative value ("-18000") as the next option name.
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-CAREFULL_CLOCK_OFFSET_SEC"), i + 1 < args.count, let sec = Int64(args[i + 1]) else { return }
        DebugClockOffset.shared.millis = sec * 1000
        NSLog("DEBUG_CLOCK_OFFSET sec=%lld", sec)
        #endif
    }

    static var faults: StorageFaultInjector? {
        #if DEBUG
        removeKeyIfRequested()
        guard let spec = UserDefaults.standard.string(forKey: "CAREFULL_FAIL_ONCE") else { return nil }
        return OneShotFault(spec: spec)
        #else
        return nil
        #endif
    }
}

/// Relay settings compiled into Info.plist (Config.xcconfig). Empty or unexpanded values count as missing.
private enum BuildRelay {
    static var host: String? { value("CarefullRelayHost").flatMap { $0.contains("/") || $0.contains(":") ? nil : $0 } }
    static var token: String? { value("CarefullRelayToken") }

    private static func value(_ key: String) -> String? {
        guard let raw = Bundle.main.object(forInfoDictionaryKey: key) as? String else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty || trimmed.hasPrefix("$(") ? nil : trimmed
    }
}

#if DEBUG
/// `-CAREFULL_REMOVE_KEY 1` deletes this namespace's Keychain item before the store is opened ("key lost" run).
private func removeKeyIfRequested() {
    guard UserDefaults.standard.string(forKey: "CAREFULL_REMOVE_KEY") == "1" else { return }
    let service = IosStorage.shared.keychainService(namespace: DebugLaunch.namespace)
    let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: service,
        kSecAttrAccount as String: "carefull.db.secret.v1",
        kSecAttrSynchronizable as String: kSecAttrSynchronizableAny,
    ]
    let status = SecItemDelete(query as CFDictionary)
    NSLog("DEBUG_KEY_REMOVAL status=%d", status)
}

/// `-CAREFULL_FAIL_ONCE <command>:<table|before_commit|after_commit>` fails exactly one matching checkpoint of this
/// process and then disarms itself; a relaunch without the argument behaves normally.
final class OneShotFault: NSObject, StorageFaultInjector {
    private let command: String
    private let checkpoint: String
    private var armed = true

    init(spec: String) {
        let parts = spec.split(separator: ":", maxSplits: 1).map(String.init)
        command = parts.first ?? ""
        checkpoint = parts.count > 1 ? parts[1] : ""
    }

    private func fire(_ forCommand: String, _ at: String) -> Bool {
        guard armed, forCommand == command, at == checkpoint else { return false }
        armed = false
        NSLog("DEBUG_FAULT_FIRED command=%@ checkpoint=%@", forCommand, at)
        return true
    }

    func failAfterTableWrite(command: String, table: String) -> Bool { fire(command, table) }
    func failBeforeCommit(command: String) -> Bool { fire(command, "before_commit") }
    func failAfterCommit(command: String) -> Bool { fire(command, "after_commit") }
}
#endif
