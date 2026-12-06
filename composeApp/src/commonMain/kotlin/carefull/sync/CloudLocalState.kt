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
    /** Turn ids whose server copy must still be deleted; [ALL_TURNS] means every turn. */
    suspend fun pendingTurnDeletes(): List<String>
    suspend fun clearTurnDelete(item: String)

    /** The current "conditions changed" marker, or null when the server has the latest set. */
    suspend fun conditionsMarker(): String?

    /** Clears the marker only if it is still [marker] (a change during the push keeps it set). */
    suspend fun clearConditionsMarker(marker: String)

    suspend fun owner(): String?
    suspend fun bindOwner(ref: String)

    /** Restore: the server's set becomes the local one without marking it as changed. */
    suspend fun restoreConditions(codes: Set<String>, now: Instant)

    /** Withdrawal: drop unsent events, the pending work and the account binding. */
    suspend fun forgetCloud()

    companion object {
        const val ALL_TURNS = "*"
    }
}
