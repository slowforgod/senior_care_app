package carefull.platform

import android.content.Context
import carefull.app.StorageDiagnostics
import carefull.app.StorageHolder
import carefull.app.StorageOpenResult
import carefull.app.StorageOwners
import carefull.data.sql.SqlStoreHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import java.io.File

/**
 * Process-wide owner of the encrypted device store (one serialized store per process and namespace, shared by every
 * activity instance and closed after the last one releases it). The default namespace is the real data; a [namespace]
 * (debug/test launches only) isolates a separate database, envelope and Keystore alias.
 */
object AndroidStorage {
    private val namespaceShape = Regex("^[A-Za-z0-9-]{1,40}$")
    @Volatile private var appContext: Context? = null
    private val owners = StorageOwners(Dispatchers.IO) { namespace, faults -> openNow(checkNotNull(appContext), namespace, faults) }

    fun lease(context: Context, namespace: String?, faults: StorageFaultInjector?): StorageHolder.Lease {
        appContext = context.applicationContext
        return owners.lease(namespace, faults)
    }

    /** Activity disposal: the close (when this was the last owner) runs serialized with every open; join waits for it. */
    fun release(lease: StorageHolder.Lease): Job = owners.releaseInBackground(lease)

    fun diagnostics(namespace: String?): StorageDiagnostics = owners.diagnostics(namespace)

    private fun openNow(context: Context, namespace: String?, faults: StorageFaultInjector?): StorageOpenResult {
        require(namespace == null || namespaceShape.matches(namespace)) { "invalid storage namespace" }
        val suffix = namespace?.let { "-$it" } ?: ""
        val persistence = EncryptedPersistence(
            EncryptedPersistence.databaseFile(context, "carefull$suffix.db"),
            AndroidSecureKeyProvider(
                File(context.noBackupFilesDir, "carefull/key/db-key$suffix.envelope"),
                AndroidSecureKeyProvider.DEFAULT_ALIAS + suffix.replace('-', '_'),
            ),
            injectedHooks(SqlStoreHooks.None, faults),
        )
        return when (val r = persistence.open()) {
            is PersistenceOpen.Ready -> StorageOpenResult.Ready(r.store, r.cipherVersion) { r.close() }
            is PersistenceOpen.Failed -> StorageOpenResult.Unavailable(r.failure)
        }
    }
}
