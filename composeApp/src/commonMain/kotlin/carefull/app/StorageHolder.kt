package carefull.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Opens the device store at most once at a time and hands the same result to every owner (configuration change, view
 * controller re-creation, second scene), so two connections never write the same database. Owners take a [Lease]; the
 * store closes when the last active lease is released and a later lease opens a fresh store (fresh cache). Open, close
 * and lease accounting all run under one mutex, so an open can never overlap a close of the same database and the
 * order in which a late dispose and a new owner's open arrive does not matter.
 */
@OptIn(ExperimentalAtomicApi::class)
class StorageHolder(private val opener: suspend () -> StorageOpenResult) {
    private val mutex = Mutex()
    private var result: StorageOpenResult? = null
    private var active = 0

    private val activeCount = AtomicInt(0)
    private val openCount = AtomicInt(0)
    private val peakCount = AtomicInt(0)

    /** Read-only diagnostics for lifecycle tests: leases that have opened and not released / stores currently open / most ever open at once. */
    val activeLeases: Int get() = activeCount.load()
    val openStores: Int get() = openCount.load()
    val peakOpenStores: Int get() = peakCount.load()

    private suspend fun openLocked(): StorageOpenResult {
        result?.let { return it }
        val opened = opener()
        result = opened
        if (opened is StorageOpenResult.Ready) {
            val now = openCount.addAndFetch(1)
            while (true) {
                val peak = peakCount.load()
                if (now <= peak || peakCount.compareAndSet(peak, now)) break
            }
        }
        return opened
    }

    private fun closeLocked() {
        val current = result
        result = null
        if (current is StorageOpenResult.Ready) {
            try {
                current.close()
            } finally {
                openCount.addAndFetch(-1)
            }
        }
    }

    /** One owner's claim on the store. It counts only once it has opened, so releasing an unused lease is harmless. */
    fun lease(): Lease = Lease()

    inner class Lease internal constructor() {
        private var state = NEW // guarded by the holder's mutex

        suspend fun get(): StorageOpenResult = mutex.withLock {
            if (state == RELEASED) throw CancellationException("storage lease released")
            if (state == NEW) {
                state = ACTIVE
                active++
                activeCount.store(active)
            }
            openLocked()
        }

        /** Returns after the store is closed when this was the last owner. Safe to call more than once. */
        suspend fun release() = mutex.withLock {
            val was = state
            state = RELEASED
            if (was == ACTIVE) {
                active--
                activeCount.store(active)
                if (active == 0) closeLocked()
            }
        }
    }

    private companion object {
        const val NEW = 0
        const val ACTIVE = 1
        const val RELEASED = 2
    }
}
