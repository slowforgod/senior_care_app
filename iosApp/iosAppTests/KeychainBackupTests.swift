import XCTest
import Security
import ComposeApp

/// App-hosted native checks of the iOS key/backup adapters (AC-12/AC-13 iOS half, adapter level only).
/// The provider runs inside the app process (real Simulator Keychain); every attribute is read back independently
/// with the Security/Foundation APIs, not only through the provider's own read code.
/// Not covered here: SQLCipher on iOS (not linked), so no encrypted database is opened.
final class KeychainBackupTests: XCTestCase {
    private let service = "carefull.test." + UUID().uuidString
    private let account = "carefull.db.secret.v1"

    override func tearDown() {
        SecItemDelete(identity(extra: [kSecAttrSynchronizable as String: kSecAttrSynchronizableAny]) as CFDictionary)
        super.tearDown()
    }

    private func provider() -> IosSecureKeyProvider { IosSecureKeyProvider(service: service, account: account) }

    private func identity(extra: [String: Any] = [:]) -> [String: Any] {
        var q: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        extra.forEach { q[$0.key] = $0.value }
        return q
    }

    /// Independent read-back of the stored item (value + attributes) with the Security framework.
    private func readItem() -> (status: OSStatus, attrs: [String: Any]?) {
        var out: CFTypeRef?
        let status = SecItemCopyMatching(identity(extra: [
            kSecAttrSynchronizable as String: kSecAttrSynchronizableAny,
            kSecReturnAttributes as String: true,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]) as CFDictionary, &out)
        return (status, out as? [String: Any])
    }

    private func plant(_ data: Data, accessible: CFString) -> OSStatus {
        SecItemAdd(identity(extra: [
            kSecValueData as String: data,
            kSecAttrAccessible as String: accessible,
            kSecAttrSynchronizable as String: false,
        ]) as CFDictionary, nil)
    }

    private func bytes(_ a: KotlinByteArray) -> [Int8] { (0..<a.size).map { a.get(index: $0) } }

    private func describe(_ r: KeyResult) -> String {
        if let f = r as? KeyResultFailed { return "Failed(\(f.failure.name), osStatus=\(String(describing: f.osStatus)))" }
        return "Secret"
    }

    func testCreatesSecretWithThisDeviceOnlyAndNotSynchronizableReadBack() throws {
        let r = provider().loadOrCreate(dbExists: false)
        let secret = try XCTUnwrap(r as? KeyResultSecret, describe(r))
        XCTAssertEqual(secret.bytes.size, 32)
        XCTAssertFalse(bytes(secret.bytes).allSatisfy { $0 == 0 }, "secret must not be all zeros")

        let (status, attrs) = readItem()
        XCTAssertEqual(status, errSecSuccess)
        let a = try XCTUnwrap(attrs)
        let accessible = a[kSecAttrAccessible as String] as? String
        let sync = a[kSecAttrSynchronizable as String]
        print("KEYCHAIN_READBACK accessible=\(accessible ?? "nil") sync=\(sync.map { "\($0)" } ?? "nil") valueBytes=\((a[kSecValueData as String] as? Data)?.count ?? -1)")
        XCTAssertEqual(accessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly as String)
        XCTAssertNotNil(sync, "kSecAttrSynchronizable must be read back, not assumed")
        XCTAssertEqual((sync as? NSNumber)?.boolValue, false)
        XCTAssertEqual((a[kSecValueData as String] as? Data).map { [UInt8]($0).map { Int8(bitPattern: $0) } }, bytes(secret.bytes))

        // The provider's own read-back agrees with the independent one.
        let pa = try XCTUnwrap(provider().storedAttributes())
        XCTAssertTrue(pa.accessibleWhenUnlockedThisDeviceOnly)
        XCTAssertEqual(pa.synchronizable?.boolValue, false)
    }

    func testReusesTheSameSecret() throws {
        let first = try XCTUnwrap(provider().loadOrCreate(dbExists: false) as? KeyResultSecret)
        let second = try XCTUnwrap(provider().loadOrCreate(dbExists: true) as? KeyResultSecret)
        XCTAssertEqual(bytes(first.bytes), bytes(second.bytes))
    }

    func testExistingDatabaseWithoutKeyFailsClosedAndCreatesNothing() throws {
        let r = provider().loadOrCreate(dbExists: true)
        let f = try XCTUnwrap(r as? KeyResultFailed, describe(r))
        XCTAssertEqual(f.failure.name, "KeyMissing")
        XCTAssertEqual(readItem().status, errSecItemNotFound, "no key may be minted for an existing database")
    }

    func testItemWithWeakerAccessibilityIsRejectedAndLeftUntouched() throws {
        let planted = Data(repeating: 7, count: 32)
        XCTAssertEqual(plant(planted, accessible: kSecAttrAccessibleAfterFirstUnlock), errSecSuccess)
        let r = provider().loadOrCreate(dbExists: false)
        let f = try XCTUnwrap(r as? KeyResultFailed, describe(r))
        XCTAssertEqual(f.failure.name, "KeyAccessFailed")
        let a = try XCTUnwrap(readItem().attrs)
        XCTAssertEqual(a[kSecAttrAccessible as String] as? String, kSecAttrAccessibleAfterFirstUnlock as String, "item must not be replaced")
        XCTAssertEqual(a[kSecValueData as String] as? Data, planted, "item value must not be overwritten")
    }

    func testItemWithWrongLengthIsRejected() throws {
        XCTAssertEqual(plant(Data(repeating: 1, count: 16), accessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly), errSecSuccess)
        let r = provider().loadOrCreate(dbExists: true)
        let f = try XCTUnwrap(r as? KeyResultFailed, describe(r))
        XCTAssertEqual(f.failure.name, "KeyAccessFailed")
    }

    /// The real app-container store directory, the database and sidecars, read back with URLResourceValues.
    func testAppContainerStoreDirectoryAndFilesExcludedFromBackup() throws {
        let ex = IosBackupExclusion.shared
        let dir = try XCTUnwrap(ex.defaultStoreDirectory())
        defer { try? FileManager.default.removeItem(atPath: dir) }
        XCTAssertTrue(dir.hasSuffix("/Library/Application Support/CarefullStore"), dir)
        XCTAssertNil(ex.prepareDirectory(directory: dir))
        let db = dir + "/carefull.db"
        for p in [db, db + "-wal", db + "-shm"] {
            XCTAssertTrue(FileManager.default.createFile(atPath: p, contents: Data("synthetic-marker".utf8)))
        }
        XCTAssertEqual(try URL(fileURLWithPath: db + "-wal").resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup, false,
                       "negative control: a fresh file is not excluded by default")
        XCTAssertNil(ex.excludeDatabaseFiles(directory: dir, database: "carefull.db"))
        for p in [dir, db, db + "-wal", db + "-shm"] {
            let v = try URL(fileURLWithPath: p).resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup
            print("BACKUP_READBACK \(p.replacingOccurrences(of: NSHomeDirectory(), with: "~")) isExcludedFromBackup=\(v.map { "\($0)" } ?? "nil")")
            XCTAssertEqual(v, true, "\(p) not excluded")
        }
    }
}
