package carefull.sync

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The device side of cloud sync that is not care records (cloud-history design §4, §6): Q&A deletes the server has
 * not confirmed, whether the registered conditions still need to be sent, and the account this store is bound to.
 * Kept in the encrypted store (SqlCareStore, schema v5 `cloud_state`); holds ids and markers, never content.
 */
@OptIn(ExperimentalTime::class)
interface CloudLocalState {
    /**
     * Server deletes not confirmed yet: a turn id, or a delete-all item (see [deleteAllCutoff]). Pass the item back to
     * [clearTurnDelete] as it was returned.
     */
    suspend fun pendingTurnDeletes(): List<String>
    suspend fun clearTurnDelete(item: String)

    /** The current "conditions changed" marker, or null when the server has the latest set. */
    suspend fun conditionsMarker(): String?

    /** Clears the marker only if it is still [marker] (a change during the push keeps it set). */
    suspend fun clearConditionsMarker(marker: String)

    suspend fun owner(): String?

    /** Binds the store to the account [ref] and marks the restore of that account's server records as pending. */
    suspend fun bindOwner(ref: String)

    /** True from [bindOwner] until [restoreDone]: the server's records are not merged in yet, so nothing is sent. */
    suspend fun restorePending(): Boolean
    suspend fun restoreDone()

    /** Restore: the server's set becomes the local one without marking it as changed. */
    suspend fun restoreConditions(codes: Set<String>, now: Instant)

    /**
     * Withdrawal or erase before another account: drop unsent events, the pending work and the account binding, in one
     * transaction. Keeps the erase marker ([eraseDone] clears it).
     */
    suspend fun forgetCloud()

    /**
     * The first step of every device erase (review F9): in one transaction drops the unsent events, the pending server
     * work and the account binding, and sets a durable erase marker. While the marker is set nothing of this store is
     * sent ([CloudSync]) and no account is bound to it: the next start or login finishes the erase first, whichever
     * account signs in, so a kill half-way can never let the erased account's tombstones or deletes reach its server
     * records. Throws when the marker could not be written (then nothing may be erased).
     */
    suspend fun beginErase()

    /** True from [beginErase] until [eraseDone]: an erase started and has not finished. */
    suspend fun erasePending(): Boolean

    /** Clears the erase marker; only after every erase step succeeded. */
    suspend fun eraseDone()

    companion object {
        const val ALL_TURNS = "*"

        /**
         * For a delete-all item: null when [item] is a single turn id; otherwise the device time up to which every turn
         * is deleted, or [Instant.DISTANT_FUTURE] for a bare `*` (every turn, from builds before round 2).
         */
        fun deleteAllCutoff(item: String): Instant? = when {
            item == ALL_TURNS -> Instant.DISTANT_FUTURE
            item.startsWith("$ALL_TURNS:") -> item.substringAfter(':').toLongOrNull()?.let(Instant::fromEpochMilliseconds)
                ?: Instant.DISTANT_FUTURE
            else -> null
        }
    }
}
