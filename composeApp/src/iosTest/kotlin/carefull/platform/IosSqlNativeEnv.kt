@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.platform

import carefull.data.sql.ProductionResult
import carefull.data.sql.SqlCareStoreContract
import carefull.data.sql.SqlNativeEnv
import carefull.data.sql.SqlNativeSuite
import carefull.data.sql.SqlSession
import carefull.data.sql.SqlStoreHooks
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy
import kotlin.random.Random

internal fun readFileBytes(path: String): ByteArray {
    val data = NSData.dataWithContentsOfFile(path) ?: return ByteArray(0)
    val out = ByteArray(data.length.toInt())
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return out
}

internal fun writeFileBytes(path: String, bytes: ByteArray) {
    if (bytes.isEmpty()) {
        check(NSFileManager.defaultManager.createFileAtPath(path, null, null))
        return
    }
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    check(data.writeToFile(path, atomically = false))
}

/**
 * Kotlin/Native test env: a temp store directory and an in-memory key source (the standalone test binary cannot use the
 * Keychain; the Keychain provider is covered by the app-hosted XCTest). The SQLCipher C driver, bootstrap, opener and
 * backup-exclusion code under test are the production classes.
 */
class IosSqlNativeEnv : SqlNativeEnv() {
    val directory = NSTemporaryDirectory() + "carefull-sql-" + NSUUID().UUIDString
    private var secret: ByteArray? = null
    internal var fileCheck: StoreFileCheck = StoreFileCheck.Backup

    internal val keys = DatabaseKeySource { dbExists ->
        val existing = secret
        when {
            existing != null -> KeyResult.Secret(existing.copyOf())
            dbExists -> KeyResult.Failed(PersistenceFailure.KeyMissing)
            else -> KeyResult.Secret(Random.nextBytes(32).also { secret = it.copyOf() })
        }
    }

    override val databaseName = IosBackupExclusion.DATABASE_FILE

    private fun ensureKey() {
        if (secret == null) (keys.loadOrCreate(false) as KeyResult.Secret).bytes.fill(0)
    }

    private fun prepare() {
        check(IosBackupExclusion.prepareDirectory(directory) == null)
    }

    override fun openKeyedSession(create: Boolean): SqlSession {
        prepare()
        val key = (keys.loadOrCreate(!create) as? KeyResult.Secret)?.bytes ?: error("key unavailable")
        try {
            return IosSqlSession.open("$directory/$databaseName", key, create)
        } finally {
            key.fill(0)
        }
    }

    override fun openProduction(hooks: SqlStoreHooks): ProductionResult = when (val r = IosEncryptedPersistence(directory, keys, hooks, fileCheck).open()) {
        is IosPersistenceOpen.Ready -> ProductionResult.Ready(r.store, r.cipherVersion) { r.close() }
        is IosPersistenceOpen.Failed -> ProductionResult.Failed(r.failure)
    }

    override fun artifacts(): Map<String, ByteArray> =
        (IosBackupExclusion.inventory(directory) ?: emptyList()).associateWith { readFileBytes("$directory/$it") }

    override fun keyArtifacts(): Map<String, ByteArray> = emptyMap()

    override fun writeDbFile(bytes: ByteArray) {
        ensureKey()
        prepare()
        writeFileBytes("$directory/$databaseName", bytes)
    }

    override fun writeSidecar(suffix: String, bytes: ByteArray) {
        ensureKey()
        prepare()
        writeFileBytes("$directory/$databaseName$suffix", bytes)
    }

    override fun removeKey() {
        secret?.fill(0)
        secret = null
    }

    override fun replaceKeyWithOtherSecret() {
        secret = Random.nextBytes(32)
    }

    override fun secretForScan(): ByteArray? = secret?.copyOf()

    override fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(directory, null)
        secret?.fill(0)
    }
}

class IosSqlCareStoreContractTest : SqlCareStoreContract() {
    override fun newEnv(): SqlNativeEnv = IosSqlNativeEnv()
}

class IosSqlNativeSuiteTest : SqlNativeSuite() {
    override fun newEnv(): SqlNativeEnv = IosSqlNativeEnv()
}

class IosStorageOwnerLifecycleTest : carefull.data.sql.StorageOwnerLifecycleSuite() {
    override fun newEnv(): SqlNativeEnv = IosSqlNativeEnv()
}

class IosSqlQaHistoryTest : carefull.data.sql.SqlQaHistorySuite() {
    override fun newEnv(): SqlNativeEnv = IosSqlNativeEnv()
}
