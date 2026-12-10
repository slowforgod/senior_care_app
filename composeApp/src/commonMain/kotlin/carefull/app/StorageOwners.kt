package carefull.app

import carefull.platform.StorageFaultInjector
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Lifecycle counters of one namespace's holder; tests use them to prove that handles never overlap. */
data class StorageDiagnostics(val activeLeases: Int, val openStores: Int, val peakOpenStores: Int)

/**
 * The production owner of the device store on one platform: one [StorageHolder] per namespace for the whole process,
 * shared by every activity, view controller or scene. [openNow] is the platform's blocking encrypted-store opener; it
 * runs on [ioDispatcher] under the holder's lock. [faults] (debug launches only) are read when a store is actually
 * opened, so the most recent owner's request applies to the next open.
 */
@OptIn(ExperimentalAtomicApi::class)
class StorageOwners(
    private val ioDispatcher: CoroutineDispatcher,
    private val openNow: (namespace: String?, faults: StorageFaultInjector?) -> StorageOpenResult,
) {
    private val registry = StorageRegistry()
    private val latestFaults = AtomicReference<Map<String, StorageFaultInjector?>>(emptyMap())
    private val releaseScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private fun key(namespace: String?) = namespace ?: ""

    private fun holder(namespace: String?): StorageHolder = registry.holder(key(namespace)) {
        StorageHolder { withContext(ioDispatcher) { openNow(namespace, latestFaults.load()[key(namespace)]) } }
    }

    /** Claims the store for one owner; nothing is opened until [StorageHolder.Lease.get]. */
    fun lease(namespace: String?, faults: StorageFaultInjector?): StorageHolder.Lease {
        while (true) {
            val current = latestFaults.load()
            if (latestFaults.compareAndSet(current, current + (key(namespace) to faults))) break
        }
        return holder(namespace).lease()
    }

    /** Disposal path of an owner that cannot suspend. The close is serialized by the holder; [Job.join] waits for it. */
    fun releaseInBackground(lease: StorageHolder.Lease): Job = releaseScope.launch { lease.release() }

    fun diagnostics(namespace: String?): StorageDiagnostics =
        holder(namespace).let { StorageDiagnostics(it.activeLeases, it.openStores, it.peakOpenStores) }
}
