package carefull.platform

import android.content.Context
import java.io.File
import net.zetetic.database.sqlcipher.SQLiteDatabase

sealed interface PersistenceOpen {
    class Ready(val store: SqlCareStore, private val db: SQLiteDatabase) : PersistenceOpen {
        fun close() = db.close()
    }

    class Failed(val failure: PersistenceFailure) : PersistenceOpen
}

/**
 * Opens the encrypted care database or reports exactly why it cannot. There is no plaintext fallback, no in-memory
 * fallback and no "create a fresh key because the old one is gone": every failure keeps existing data untouched.
 * Backup exclusion on Android is declarative (manifest rules); see the backup_rules and data_extraction_rules XML resources and the manifest dump checks.
 */
class EncryptedPersistence(
    private val dbFile: File,
    private val keyProvider: AndroidSecureKeyProvider,
    private val afterTableWrite: (String) -> Unit = {},
) {
    fun open(): PersistenceOpen {
        try {
            System.loadLibrary("sqlcipher")
        } catch (e: UnsatisfiedLinkError) {
            return PersistenceOpen.Failed(PersistenceFailure.CipherUnavailable)
        }
        val dbExists = dbFile.exists()
        dbFile.parentFile?.mkdirs()
        val secret = when (val k = keyProvider.loadOrCreate(dbExists)) {
            is KeyResult.Failed -> return PersistenceOpen.Failed(k.failure)
            is KeyResult.Secret -> k.bytes
        }
        val db = try {
            SQLiteDatabase.openOrCreateDatabase(dbFile.path, secret, null, null, null)
        } catch (e: Exception) {
            return PersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        } finally {
            secret.fill(0)
        }
        try {
            val version = db.rawQuery("PRAGMA cipher_version", null).use { if (it.moveToFirst()) it.getString(0) else null }
            if (version.isNullOrBlank()) {
                db.close()
                return PersistenceOpen.Failed(PersistenceFailure.CipherUnavailable)
            }
            // A wrong key only shows up on a real read of the encrypted pages.
            db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            if (!SqlStateCodec.ensureSchema(db)) {
                db.close()
                return PersistenceOpen.Failed(PersistenceFailure.UnsupportedSchema)
            }
            return PersistenceOpen.Ready(SqlCareStore(db, afterTableWrite), db)
        } catch (e: Exception) {
            db.close()
            return PersistenceOpen.Failed(PersistenceFailure.DatabaseReadFailed)
        }
    }

    companion object {
        /** `Context.getDatabasePath` rejects separators, so the dedicated `databases/carefull/` directory is resolved here. */
        fun databaseFile(context: Context, name: String): File =
            File(File(context.getDatabasePath("carefull-probe").parentFile, "carefull"), name)

        fun forContext(context: Context, afterTableWrite: (String) -> Unit = {}) = EncryptedPersistence(
            databaseFile(context, "carefull.db"),
            AndroidSecureKeyProvider(File(context.noBackupFilesDir, "carefull/key/db-key.envelope")),
            afterTableWrite,
        )
    }
}
