package carefull.app

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Process-wide table of [StorageHolder]s, one per storage namespace. A holder is never removed: a later owner gets the
 * same holder, whose mutex serializes its open after any pending close.
 */
@OptIn(ExperimentalAtomicApi::class)
class StorageRegistry {
    private val holders = AtomicReference<Map<String, StorageHolder>>(emptyMap())

    fun holder(key: String, create: () -> StorageHolder): StorageHolder {
        while (true) {
            val current = holders.load()
            current[key]?.let { return it }
            val created = create()
            if (holders.compareAndSet(current, current + (key to created))) return created
        }
    }
}
