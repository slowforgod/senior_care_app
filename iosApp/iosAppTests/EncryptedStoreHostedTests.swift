import XCTest
import Security
import ComposeApp

/// App-hosted checks of the real encrypted store on the Simulator: the production opener (`IosStorage`), the real
/// Keychain and the real files in the app container. Every attribute is read back independently with Security/Foundation.
/// Each test uses its own namespace (separate directory + Keychain item); the real app data is never touched.
final class EncryptedStoreHostedTests: XCTestCase {
    private var namespace = ""
    private let account = "carefull.db.secret.v1"

    override func setUp() {
        super.setUp()
        namespace = "xct-" + UUID().uuidString.prefix(12).lowercased()
    }

    override func tearDown() {
        SecItemDelete(identity(extra: [kSecAttrSynchronizable as String: kSecAttrSynchronizableAny]) as CFDictionary)
        try? FileManager.default.removeItem(atPath: storeDirectory)
        super.tearDown()
    }

    private var service: String { IosStorage.shared.keychainService(namespace: namespace) }
    private var storeDirectory: String { IosBackupExclusion.shared.defaultStoreDirectory()! + "-" + namespace }
    private var databasePath: String { storeDirectory + "/carefull.db" }

    private func identity(extra: [String: Any] = [:]) -> [String: Any] {
        var q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
        extra.forEach { q[$0.key] = $0.value }
        return q
    }

    private func keychainItem() -> (status: OSStatus, attrs: [String: Any]?) {
        var out: CFTypeRef?
        let status = SecItemCopyMatching(identity(extra: [
            kSecAttrSynchronizable as String: kSecAttrSynchronizableAny,
            kSecReturnAttributes as String: true,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]) as CFDictionary, &out)
        return (status, out as? [String: Any])
    }

    private func excluded(_ path: String) throws -> Bool? {
        try URL(fileURLWithPath: path).resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
    }

    private func open() -> StorageOpenResult { IosStorage.shared.open(namespace: namespace, faults: nil) }

    private func ready(_ r: StorageOpenResult, _ message: String = "") throws -> StorageOpenResultReady {
        try XCTUnwrap(r as? StorageOpenResultReady, "expected Ready \(message) got \(describe(r))")
    }

    private func describe(_ r: StorageOpenResult) -> String {
        if let u = r as? StorageOpenResultUnavailable { return "Unavailable(\(u.failure.name))" }
        return "Ready"
    }

    private func failure(_ r: StorageOpenResult) throws -> String {
        try XCTUnwrap(r as? StorageOpenResultUnavailable, "expected Unavailable got \(describe(r))").failure.name
    }

    private func dbData() throws -> Data { try Data(contentsOf: URL(fileURLWithPath: databasePath)) }

    func testFreshOpenCreatesAnEncryptedDatabaseKeyedFromTheKeychainWithAllFilesExcluded() throws {
        let r = try ready(open())
        XCTAssertFalse(r.cipherVersion.isEmpty)
        print("HOSTED_STORE cipher_version=\(r.cipherVersion)")

        let (status, attrs) = keychainItem()
        XCTAssertEqual(status, errSecSuccess)
        let a = try XCTUnwrap(attrs)
        XCTAssertEqual(a[kSecAttrAccessible as String] as? String, kSecAttrAccessibleWhenUnlockedThisDeviceOnly as String)
        XCTAssertEqual((a[kSecAttrSynchronizable as String] as? NSNumber)?.boolValue, false)
        XCTAssertEqual((a[kSecValueData as String] as? Data)?.count, 32)

        let header = try dbData().prefix(15)
        XCTAssertNotEqual(String(data: header, encoding: .utf8), "SQLite format 3", "database must not be a plain SQLite file")
        let names = try FileManager.default.contentsOfDirectory(atPath: storeDirectory).sorted()
        XCTAssertTrue(names.contains("carefull.db"), "\(names)")
        XCTAssertFalse(names.contains { $0.hasSuffix("-wal") || $0.hasSuffix("-shm") }, "no WAL/SHM: \(names)")
        for path in [storeDirectory] + names.map({ storeDirectory + "/" + $0 }) {
            let v = try excluded(path)
            print("BACKUP_READBACK_STORE \(path.replacingOccurrences(of: NSHomeDirectory(), with: "~")) isExcludedFromBackup=\(v.map { "\($0)" } ?? "nil")")
            XCTAssertEqual(v, true, "\(path) not excluded from backup")
        }
        _ = r.close()
    }

    func testReopenWithTheSameKeychainSecretIsReady() throws {
        _ = try ready(open()).close()
        let before = try Data(contentsOf: URL(fileURLWithPath: databasePath))
        let again = try ready(open(), "(reopen)")
        _ = again.close()
        XCTAssertEqual(try dbData().count, before.count)
    }

    func testMissingKeyForAnExistingDatabaseIsUnavailableAndMintsNothing() throws {
        _ = try ready(open()).close()
        let before = try dbData()
        XCTAssertEqual(SecItemDelete(identity(extra: [kSecAttrSynchronizable as String: kSecAttrSynchronizableAny]) as CFDictionary), errSecSuccess)
        XCTAssertEqual(try failure(open()), "KeyMissing")
        XCTAssertEqual(keychainItem().status, errSecItemNotFound, "no replacement key may be created")
        XCTAssertEqual(try dbData(), before, "database must be untouched")
    }

    func testWrongSecretInTheKeychainFailsOnARealEncryptedRead() throws {
        _ = try ready(open()).close()
        let before = try dbData()
        XCTAssertEqual(SecItemDelete(identity(extra: [kSecAttrSynchronizable as String: kSecAttrSynchronizableAny]) as CFDictionary), errSecSuccess)
        let add = SecItemAdd(identity(extra: [
            kSecValueData as String: Data(repeating: 9, count: 32),
            kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly,
            kSecAttrSynchronizable as String: false,
        ]) as CFDictionary, nil)
        XCTAssertEqual(add, errSecSuccess)
        XCTAssertEqual(try failure(open()), "DatabaseReadFailed")
        XCTAssertEqual(try dbData(), before)
    }

    func testKeychainItemWithWeakerAccessibilityFailsClosed() throws {
        _ = try ready(open()).close()
        let before = try dbData()
        let secret = try XCTUnwrap(keychainItem().attrs?[kSecValueData as String] as? Data)
        SecItemDelete(identity(extra: [kSecAttrSynchronizable as String: kSecAttrSynchronizableAny]) as CFDictionary)
        XCTAssertEqual(SecItemAdd(identity(extra: [
            kSecValueData as String: secret,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock,
            kSecAttrSynchronizable as String: false,
        ]) as CFDictionary, nil), errSecSuccess)
        XCTAssertEqual(try failure(open()), "KeyAccessFailed")
        XCTAssertEqual(try dbData(), before)
        XCTAssertEqual(keychainItem().attrs?[kSecAttrAccessible as String] as? String, kSecAttrAccessibleAfterFirstUnlock as String, "item left as found")
    }

    func testCorruptedAndZeroByteDatabasesAreRejectedAndPreserved() throws {
        _ = try ready(open()).close()
        var bytes = try dbData()
        bytes[17] ^= 0x01
        try bytes.write(to: URL(fileURLWithPath: databasePath))
        XCTAssertEqual(try failure(open()), "DatabaseReadFailed")
        XCTAssertEqual(try dbData(), bytes, "corrupt database kept as found")

        try Data().write(to: URL(fileURLWithPath: databasePath))
        XCTAssertEqual(try failure(open()), "UnsupportedSchema")
        XCTAssertEqual(try dbData().count, 0, "a zero-byte database is rejected, never initialized")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: storeDirectory).sorted(), ["carefull.db"])
    }

    // ---- CR-02: the production controller is a lease on the process-wide store ----------------------------------

    private func spin(_ what: String, timeout: TimeInterval = 30, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() && Date() < deadline { RunLoop.current.run(until: Date().addingTimeInterval(0.05)) }
        XCTAssertTrue(condition(), "timed out waiting for: \(what) \(diag())")
    }

    private func diag() -> String {
        let d = IosStorage.shared.diagnostics(namespace: namespace)
        return "[active=\(d.activeLeases) open=\(d.openStores) peak=\(d.peakOpenStores)]"
    }

    private func counts() -> (active: Int32, open: Int32, peak: Int32) {
        let d = IosStorage.shared.diagnostics(namespace: namespace)
        return (d.activeLeases, d.openStores, d.peakOpenStores)
    }

    /// Hosts a real `MainViewController` (the same factory ContentView uses) in its own window of the app's scene.
    private func host(_ controller: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        return window
    }

    private func dispose(_ window: inout UIWindow?, _ controller: inout UIViewController?) {
        window?.isHidden = true
        window?.rootViewController = nil
        window = nil
        controller = nil
    }

    func testControllerCreateOverlapDisposeRecreateKeepsExactlyOneOpenStore() throws {
        var firstController: UIViewController? = MainViewControllerKt.MainViewController(namespace: namespace, faults: nil, relayUrl: nil, relayToken: nil, fakeSession: false, checkinInFakeSession: false, envelopeFixture: nil)
        var firstWindow: UIWindow? = try host(try XCTUnwrap(firstController))
        spin("first controller opens the store") { counts().open == 1 && counts().active == 1 }

        // a second scene/controller while the first is alive shares the same store
        var secondController: UIViewController? = MainViewControllerKt.MainViewController(namespace: namespace, faults: nil, relayUrl: nil, relayToken: nil, fakeSession: false, checkinInFakeSession: false, envelopeFixture: nil)
        var secondWindow: UIWindow? = try host(try XCTUnwrap(secondController))
        spin("second controller joins") { counts().active == 2 }
        XCTAssertEqual(counts().open, 1, "overlapping controllers must not open a second handle \(diag())")

        dispose(&firstWindow, &firstController)
        spin("first controller disposed") { counts().active == 1 }
        XCTAssertEqual(counts().open, 1, "the surviving controller still owns the open store \(diag())")

        dispose(&secondWindow, &secondController)
        spin("last controller disposed closes the store") { counts().active == 0 && counts().open == 0 }

        // recreate: a fresh store is opened only after the close completed
        var third: UIViewController? = MainViewControllerKt.MainViewController(namespace: namespace, faults: nil, relayUrl: nil, relayToken: nil, fakeSession: false, checkinInFakeSession: false, envelopeFixture: nil)
        var thirdWindow: UIWindow? = try host(try XCTUnwrap(third))
        spin("recreated controller reopens") { counts().open == 1 && counts().active == 1 }
        dispose(&thirdWindow, &third)
        spin("recreated controller disposed") { counts().open == 0 && counts().active == 0 }
        XCTAssertEqual(counts().peak, 1, "handles must never have overlapped \(diag())")
    }
}
