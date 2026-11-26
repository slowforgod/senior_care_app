package carefull.platform

import carefull.app.StorageDiagnostics
import carefull.app.StorageHolder
import carefull.app.StorageOpenResult
import carefull.app.StorageOwners
import carefull.data.sql.SqlStoreHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job

/**
 * Default iOS composition: Keychain key + `Application Support/CarefullStore`. The process owner [owners] holds one
 * serialized store per namespace for every view controller and scene; [open] is only its opener (and the hosted
 * tests' direct entry), never called per controller.
 * [namespace] isolates a separate store directory and Keychain item (debug/test launches only; the Release app passes
 * null), so automated runs never touch the real data.
 */
object IosStorage {
    private val namespaceShape = Regex("^[A-Za-z0-9-]{1,40}$")
    private val owners = StorageOwners(Dispatchers.Default) { namespace, faults -> open(namespace, faults) }

    fun keychainService(namespace: String? = null): String = IosSecureKeyProvider.DEFAULT_SERVICE + suffix(namespace)

    private fun suffix(namespace: String?): String = namespace?.let {
        require(namespaceShape.matches(it)) { "invalid storage namespace" }
        ".$it"
    } ?: ""

    /** One claim on the process-wide store of [namespace] for a controller/scene; it opens on the first `get`. */
    fun lease(namespace: String?, faults: StorageFaultInjector?): StorageHolder.Lease = owners.lease(namespace, faults)

    /** Controller/scene disposal: the close (when this was the last owner) is awaited by the returned job. */
    fun release(lease: StorageHolder.Lease): Job = owners.releaseInBackground(lease)

    fun diagnostics(namespace: String?): StorageDiagnostics = owners.diagnostics(namespace)

    fun open(namespace: String? = null, faults: StorageFaultInjector? = null): StorageOpenResult {
        val base = IosBackupExclusion.defaultStoreDirectory() ?: return StorageOpenResult.Unavailable(PersistenceFailure.StoreLocationFailed)
        val directory = base + (namespace?.let { suffix(it).replace('.', '-') } ?: "")
        val keys = IosSecureKeyProvider(service = keychainService(namespace))
        return when (val r = IosEncryptedPersistence(directory, keys, injectedHooks(SqlStoreHooks.None, faults)).open()) {
            is IosPersistenceOpen.Ready -> StorageOpenResult.Ready(r.store, r.cipherVersion) { r.close() }
            is IosPersistenceOpen.Failed -> StorageOpenResult.Unavailable(r.failure)
        }
    }
}
