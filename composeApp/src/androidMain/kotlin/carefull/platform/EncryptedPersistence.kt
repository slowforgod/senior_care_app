package carefull.platform

import android.content.Context
import carefull.data.sql.OpenedSqlStore
import carefull.data.sql.SqlCareStore
import carefull.data.sql.SqlStoreBootstrap
import carefull.data.sql.SqlStoreException
import carefull.data.sql.SqlStoreHooks
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

sealed interface PersistenceOpen {
    class Ready(val store: SqlCareStore, val cipherVersion: String) : PersistenceOpen {
        /** Serialized against an in-flight write; closes the one connection. */
        fun close() = runBlocking { store.close() }
    }

    class Failed(val failure: PersistenceFailure) : PersistenceOpen
}

/**
 * Opens the encrypted care database or reports exactly why it cannot. There is no plaintext fallback, no in-memory
 * fallback and no "create a fresh key because the old one is gone": every failure keeps existing data untouched.
 * An existing file (even zero bytes) is opened without CREATE and must be a complete v1 store; only a positively
 * absent database with no sidecar may be initialized. Backup exclusion on Android is declarative (manifest rules);
 * see the backup_rules and data_extraction_rules XML resources and the manifest dump checks.
 */
class EncryptedPersistence(
    private val dbFile: File,
    private val keyProvider: AndroidSecureKeyProvider,
    private val hooks: SqlStoreHooks = SqlStoreHooks.None,
) {
    constructor(dbFile: File, keyProvider: AndroidSecureKeyProvider, afterTableWrite: (String) -> Unit) :
        this(dbFile, keyProvider, SqlStoreHooks(afterTableWrite = afterTableWrite))

    fun open(): PersistenceOpen {
        try {
            System.loadLibrary("sqlcipher")
        } catch (e: UnsatisfiedLinkError) {
            return PersistenceOpen.Failed(PersistenceFailure.CipherUnavailable)
        }
        // Captured before anything is created: any database artifact makes this an existing (never re-initialized) store.
        val existing = SIDECAR_SUFFIXES.any { File(dbFile.path + it).exists() } || dbFile.exists()
        val parent = dbFile.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) return PersistenceOpen.Failed(PersistenceFailure.StoreLocationFailed)
        val secret = when (val k = keyProvider.loadOrCreate(existing)) {
            is KeyResult.Failed -> return PersistenceOpen.Failed(k.failure)
            is KeyResult.Secret -> k.bytes
        }
        if (existing && !dbFile.exists()) {
            secret.fill(0) // only a sidecar remains: unrecognized remnant, not a fresh location
            return PersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        }
        val flags = SQLiteDatabase.OPEN_READWRITE or (if (existing) 0 else SQLiteDatabase.CREATE_IF_NECESSARY)
        val db = try {
            SQLiteDatabase.openDatabase(dbFile.path, secret, null, flags, null)
        } catch (e: Exception) {
            return PersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        } finally {
            secret.fill(0)
        }
        return try {
            val opened: OpenedSqlStore = SqlStoreBootstrap.open(AndroidSqlSession(db), existing, hooks)
            PersistenceOpen.Ready(opened.store, opened.cipherVersion)
        } catch (e: SqlStoreException) {
            runCatching { db.close() }
            PersistenceOpen.Failed(e.failure)
        } catch (e: Exception) {
            runCatching { db.close() }
            PersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        }
    }

    companion object {
        /** SQLite sidecars of the default (rollback-journal) configuration, plus WAL names that must never appear. */
        val SIDECAR_SUFFIXES = listOf("-journal", "-wal", "-shm")

        /** `Context.getDatabasePath` rejects separators, so the dedicated `databases/carefull/` directory is resolved here. */
        fun databaseFile(context: Context, name: String): File =
            File(File(context.getDatabasePath("carefull-probe").parentFile, "carefull"), name)

        fun forContext(context: Context, hooks: SqlStoreHooks = SqlStoreHooks.None) = EncryptedPersistence(
            databaseFile(context, "carefull.db"),
            AndroidSecureKeyProvider(File(context.noBackupFilesDir, "carefull/key/db-key.envelope")),
            hooks,
        )
    }
}
