package carefull.platform

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import carefull.data.sql.ProductionResult
import carefull.data.sql.SqlNativeEnv
import carefull.data.sql.SqlNativeSuite
import carefull.data.sql.SqlCareStoreContract
import carefull.data.sql.SqlSession
import carefull.data.sql.SqlStoreHooks
import carefull.data.sql.StorageOwnerLifecycleSuite
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.util.UUID

/** Isolated database + key envelope + Keystore alias per instance, opened through the production Android classes. */
class AndroidSqlNativeEnv(val context: Context) : SqlNativeEnv() {
    private val id = UUID.randomUUID().toString().take(8)
    val dbFile: File = EncryptedPersistence.databaseFile(context, "test-$id.db")
    val envelope = File(context.noBackupFilesDir, "carefull/key/test-$id.envelope")
    val alias = "carefull_test_$id"
    val keyProvider = AndroidSecureKeyProvider(envelope, alias)

    override val databaseName: String = dbFile.name

    private fun ensureKey() {
        if (!envelope.exists()) (keyProvider.loadOrCreate(dbExists = false) as? KeyResult.Secret)?.bytes?.fill(0)
    }

    fun persistence(hooks: SqlStoreHooks = SqlStoreHooks.None) = EncryptedPersistence(dbFile, keyProvider, hooks)

    override fun openKeyedSession(create: Boolean): SqlSession {
        System.loadLibrary("sqlcipher")
        dbFile.parentFile?.mkdirs()
        val secret = (keyProvider.loadOrCreate(dbExists = !create) as? KeyResult.Secret)?.bytes ?: error("key unavailable")
        try {
            val flags = SQLiteDatabase.OPEN_READWRITE or (if (create) SQLiteDatabase.CREATE_IF_NECESSARY else 0)
            return AndroidSqlSession(SQLiteDatabase.openDatabase(dbFile.path, secret, null, flags, null))
        } finally {
            secret.fill(0)
        }
    }

    override fun openProduction(hooks: SqlStoreHooks): ProductionResult = when (val r = persistence(hooks).open()) {
        is PersistenceOpen.Ready -> ProductionResult.Ready(r.store, r.cipherVersion) { r.close() }
        is PersistenceOpen.Failed -> ProductionResult.Failed(r.failure)
    }

    override fun artifacts(): Map<String, ByteArray> =
        dbFile.parentFile?.listFiles { f -> f.name.startsWith(dbFile.name) }.orEmpty().associate { it.name to it.readBytes() }

    override fun keyArtifacts(): Map<String, ByteArray> =
        envelope.parentFile?.listFiles { f -> f.name.startsWith("test-$id") }.orEmpty().associate { it.name to it.readBytes() }

    override fun writeDbFile(bytes: ByteArray) {
        ensureKey()
        dbFile.parentFile?.mkdirs()
        dbFile.writeBytes(bytes)
    }

    override fun writeSidecar(suffix: String, bytes: ByteArray) {
        ensureKey()
        dbFile.parentFile?.mkdirs()
        File(dbFile.path + suffix).writeBytes(bytes)
    }

    override fun removeKey() {
        check(envelope.delete())
    }

    override fun replaceKeyWithOtherSecret() {
        val other = File(envelope.parentFile, "other-$id.envelope")
        // same Keystore alias, new random secret -> a valid envelope that does not open this database
        (AndroidSecureKeyProvider(other, alias).loadOrCreate(dbExists = false) as KeyResult.Secret).bytes.fill(0)
        envelope.writeBytes(other.readBytes())
        other.delete()
    }

    override fun secretForScan(): ByteArray? = (keyProvider.loadOrCreate(dbExists = true) as? KeyResult.Secret)?.bytes

    override fun cleanUp() {
        runCatching { keyProvider.deleteWrappingKeyForTest() }
        dbFile.parentFile?.listFiles { f -> f.name.startsWith("test-$id") }?.forEach { it.delete() }
        envelope.parentFile?.listFiles { f -> f.name.contains(id) }?.forEach { it.delete() }
    }
}

/** The shared adapter contract (incl. reopen cases), bound to the real SQLCipher + Keystore stack on the emulator. */
class SqlCareStoreContractTest : SqlCareStoreContract() {
    override fun newEnv(): SqlNativeEnv = AndroidSqlNativeEnv(InstrumentationRegistry.getInstrumentation().targetContext)
}

/** Real-SQL behavior suite (rollback matrix, commit truth, strict open, purge, ordering) on the emulator. */
class AndroidSqlNativeSuiteTest : SqlNativeSuite() {
    override fun newEnv(): SqlNativeEnv = AndroidSqlNativeEnv(InstrumentationRegistry.getInstrumentation().targetContext)
}

/** Real owner lifecycle (create / overlap / dispose / recreate / racing async dispose) over the real SQLCipher + Keystore stack. */
class AndroidStorageOwnerLifecycleTest : StorageOwnerLifecycleSuite() {
    override fun newEnv(): SqlNativeEnv = AndroidSqlNativeEnv(InstrumentationRegistry.getInstrumentation().targetContext)
}
