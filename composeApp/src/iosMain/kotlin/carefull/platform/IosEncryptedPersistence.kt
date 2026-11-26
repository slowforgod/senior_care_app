package carefull.platform

import carefull.data.sql.SqlCareStore
import carefull.data.sql.SqlStoreBootstrap
import carefull.data.sql.SqlStoreException
import carefull.data.sql.SqlStoreHooks
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager

sealed interface IosPersistenceOpen {
    class Ready(val store: SqlCareStore, val cipherVersion: String) : IosPersistenceOpen {
        /** Serialized against an in-flight write; closes the single connection. */
        fun close() = runBlocking { store.close() }
    }

    class Failed(val failure: PersistenceFailure) : IosPersistenceOpen
}

/**
 * Opens the encrypted care database in an excluded store directory or reports exactly why it cannot. No plaintext,
 * memory or recreate fallback; an existing file (even zero bytes) is opened without CREATE and must be a complete v1
 * store. Backup exclusion is verified inside every write transaction (after the journal exists) and after commit.
 */
@OptIn(ExperimentalForeignApi::class)
class IosEncryptedPersistence internal constructor(
    private val directory: String,
    private val keys: DatabaseKeySource,
    private val hooks: SqlStoreHooks,
    private val fileCheck: StoreFileCheck,
) {
    constructor(directory: String, keys: DatabaseKeySource, hooks: SqlStoreHooks = SqlStoreHooks.None) :
        this(directory, keys, hooks, StoreFileCheck.Backup)

    private val databasePath get() = "$directory/${IosBackupExclusion.DATABASE_FILE}"

    fun open(): IosPersistenceOpen {
        val files = NSFileManager.defaultManager
        // Captured before anything is created: any artifact (database, journal, stray file) makes this an existing store.
        val remnants = IosBackupExclusion.inventory(directory).orEmpty()
        val existing = remnants.isNotEmpty() || files.fileExistsAtPath(databasePath)
        if (existing && !files.fileExistsAtPath(databasePath)) return IosPersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        IosBackupExclusion.prepareDirectory(directory)?.let { return IosPersistenceOpen.Failed(it) }

        val secret = when (val k = keys.loadOrCreate(existing)) {
            is KeyResult.Failed -> return IosPersistenceOpen.Failed(k.failure)
            is KeyResult.Secret -> k.bytes
        }
        val session = try {
            IosSqlSession.open(databasePath, secret, create = !existing)
        } catch (e: Exception) {
            return IosPersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        } finally {
            secret.fill(0)
        }
        val security = { fileCheck.verify(directory) }
        val storeHooks = SqlStoreHooks(
            afterTableWrite = hooks.afterTableWrite,
            beforeCommit = { hooks.beforeCommit(); security() },
            afterCommit = { hooks.afterCommit(); security() },
            onCommand = hooks.onCommand,
        )
        return try {
            val opened = SqlStoreBootstrap.open(session, existing, storeHooks)
            // Ready only when the real files (database, journal remnants) read back as excluded.
            security()
            IosPersistenceOpen.Ready(opened.store, opened.cipherVersion)
        } catch (e: SqlStoreException) {
            session.close()
            IosPersistenceOpen.Failed(e.failure)
        } catch (e: Exception) {
            session.close()
            IosPersistenceOpen.Failed(PersistenceFailure.BackupExclusionFailed)
        }
    }
}

/** Checks of the store directory's real files, run inside every write transaction and after commit. Throws on failure. */
internal fun interface StoreFileCheck {
    fun verify(directory: String)

    companion object {
        /** Directory, database and every file that really exists read back as excluded from backup; nothing unexpected. */
        val Backup = StoreFileCheck { directory ->
            IosBackupExclusion.excludeDatabaseFiles(directory)?.let { throw IllegalStateException("backup exclusion not verified") }
            if (IosBackupExclusion.unexpectedFiles(directory).isNotEmpty()) throw IllegalStateException("unexpected generated file")
        }
    }
}
