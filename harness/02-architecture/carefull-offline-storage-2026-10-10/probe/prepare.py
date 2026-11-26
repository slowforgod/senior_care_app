from pathlib import Path
import shutil
root=Path(__file__).resolve().parent;s=root/'scratch'
f=s/'SQLCipher.swift-4.10.0/Sources/SQLCipher/SQLCipher.xcframework/ios-arm64_x86_64-simulator'
g=s/'composeApp/build.gradle.kts'
g.write_text(g.read_text().replace('target.binaries.framework {','''target.compilations.getByName("main").cinterops.create("sqlcipher") {
            defFile(project.file("src/nativeInterop/cinterop/sqlcipher.def"))
            compilerOpts("-F'''+str(f)+'''", "-DSQLITE_HAS_CODEC=1")
        }
        target.binaries.all { linkerOpts("-F'''+str(f)+'''", "-framework", "SQLCipher", "-rpath", "'''+str(f)+'''") }
        target.binaries.framework {'''))
d=s/'composeApp/src/nativeInterop/cinterop/sqlcipher.def';d.parent.mkdir(parents=True,exist_ok=True);d.write_text('language = C\nheaders = SQLCipher/sqlite3.h\npackage = carefull.sqlcipher\nheaderFilter = **/sqlite3.h\n')
k=s/'composeApp/src/iosMain/kotlin/carefull/platform/CipherLinkProbe.kt'
k.write_text('''package carefull.platform
import carefull.sqlcipher.*
import kotlinx.cinterop.*
import platform.Foundation.*
@OptIn(ExperimentalForeignApi::class)
object CipherLinkProbe {
 fun run(): String = memScoped {
  val path = NSTemporaryDirectory() + "carefull-cipher-link.db"
  NSFileManager.defaultManager.removeItemAtPath(path, null)
  val handle = alloc<CPointerVar<sqlite3>>()
  check(sqlite3_open(path, handle.ptr) == SQLITE_OK)
  val db = handle.value!!
  val key = ByteArray(32) { 42 }
  key.usePinned { check(sqlite3_key(db, it.addressOf(0), 32) == SQLITE_OK) }
  fun text(sql: String): String {
   val st = alloc<CPointerVar<sqlite3_stmt>>()
   check(sqlite3_prepare_v2(db, sql, -1, st.ptr, null) == SQLITE_OK)
   try { check(sqlite3_step(st.value) == SQLITE_ROW); return sqlite3_column_text(st.value, 0)!!.reinterpret<ByteVar>().toKString() }
   finally { sqlite3_finalize(st.value) }
  }
  val version = text("PRAGMA cipher_version"); check(version.isNotBlank())
  check(sqlite3_exec(db, "CREATE TABLE probe(value TEXT); INSERT INTO probe VALUES('synthetic-encrypted-row');", null, null, null) == SQLITE_OK)
  check(text("SELECT value FROM probe") == "synthetic-encrypted-row"); sqlite3_close(db)
  check(sqlite3_open(path, handle.ptr) == SQLITE_OK)
  val reopened = handle.value!!
  key.usePinned { check(sqlite3_key(reopened, it.addressOf(0), 32) == SQLITE_OK) }
  val row = alloc<CPointerVar<sqlite3_stmt>>()
  check(sqlite3_prepare_v2(reopened, "SELECT value FROM probe", -1, row.ptr, null) == SQLITE_OK)
  check(sqlite3_step(row.value) == SQLITE_ROW)
  check(sqlite3_column_text(row.value, 0)!!.reinterpret<ByteVar>().toKString() == "synthetic-encrypted-row")
  sqlite3_finalize(row.value); sqlite3_close(reopened)
  check(sqlite3_open(path, handle.ptr) == SQLITE_OK)
  val wrong = ByteArray(32) { 17 }
  wrong.usePinned { check(sqlite3_key(handle.value, it.addressOf(0), 32) == SQLITE_OK) }
  val rejection = sqlite3_exec(handle.value, "SELECT value FROM probe", null, null, null)
  check(rejection != SQLITE_OK); sqlite3_close(handle.value)
  NSFileManager.defaultManager.removeItemAtPath(path, null)
  "CIPHER_LINK_PROBE cipher_version=$version encrypted_row_read=PASS reopen=PASS wrong_key_rejected=$rejection"
 }
}
''')
a=s/'iosApp/iosApp/iOSApp.swift';a.write_text(a.read_text().replace('struct iOSApp: App {','struct iOSApp: App {\n    init() { print(CipherLinkProbe.shared.run()) }'))
a=s/'iosApp/iosAppTests/KeychainBackupTests.swift';a.write_text(a.read_text().replace('final class KeychainBackupTests: XCTestCase {','''final class KeychainBackupTests: XCTestCase {
    func testCipherLinkProbeInHostedKmpApp() {
        let result = CipherLinkProbe.shared.run()
        print(result)
        XCTAssertTrue(result.contains("encrypted_row_read=PASS"))
        XCTAssertTrue(result.contains("wrong_key_rejected="))
    }
'''))
p=s/'iosApp/iosApp.xcodeproj/project.pbxproj';t=p.read_text()
t=t.replace('FRAMEWORK_SEARCH_PATHS = (','FRAMEWORK_SEARCH_PATHS = (\n                "'+str(f)+'",').replace('ComposeApp,','ComposeApp,\n                "-framework",\n                SQLCipher,')
t=t.replace('shellScript = "if ', 'shellScript = "mkdir -p \\\"$TARGET_BUILD_DIR/$FRAMEWORKS_FOLDER_PATH\\\"\\ncp -R \\\"'+str(f/'SQLCipher.framework')+'\\\" \\\"$TARGET_BUILD_DIR/$FRAMEWORKS_FOLDER_PATH/\\\"\\nif ')
p.write_text(t)
shutil.copy(s/'SQLCipher.swift-4.10.0/LICENSE.md',root/'evidence/SQLCipher-4.10.0-LICENSE.md')
print('Prepared isolated snapshot KMP app probe at',s)
