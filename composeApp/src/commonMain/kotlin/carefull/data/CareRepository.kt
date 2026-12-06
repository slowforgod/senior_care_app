package carefull.data

import carefull.contract.SyncEvent
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.flow.Flow

/**
 * The only surface the UI sees. Every call is one atomic action; snapshots are published after commit only.
 * Storage failures are thrown as [carefull.domain.care.PersistenceException]; rule rejections are returned.
 */
interface CareRepository {
    fun observeSnapshot(): Flow<CareSnapshot>
    suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult
    suspend fun recordResult(command: RecordResultCommand): MutationResult
    suspend fun deleteAll(command: DeleteAllCommand): MutationResult
}

/**
 * Period-schedule maintenance on the same store (app start/foreground, notification actions). Separate from
 * [CareRepository] so screens and test doubles of the repository are unaffected.
 */
interface CareMaintenance {
    suspend fun refreshOccurrences(command: RefreshOccurrencesCommand): MutationResult
    suspend fun recordAlarmResult(command: RecordAlarmResultCommand): MutationResult
}

sealed interface ApplySyncResult {
    data object Applied : ApplySyncResult
    data object DuplicateEvent : ApplySyncResult
    data object ConflictEventBody : ApplySyncResult
    data object RejectedStaleRevision : ApplySyncResult
    data object RejectedRevisionGap : ApplySyncResult
    data object RejectedByTombstone : ApplySyncResult
    data class ContractError(val code: String) : ApplySyncResult
}

/** Same adapter as [CareRepository]. The transport is carefull.sync.CloudSync (cloud-history). */
interface SyncEventStore {
    /** The oldest [limit] unsent events, in the order they were written. */
    suspend fun pending(limit: Int): List<SyncEvent>
    suspend fun applyRemote(event: SyncEvent): ApplySyncResult

    /** Removes these events from the outbox (server answered applied/duplicate, or refused them for good). */
    suspend fun acknowledge(eventIds: Set<String>): Int

    /** Server restore on an empty store (CareEngine.restoreSnapshot): null when the store was not empty. */
    suspend fun restoreSnapshot(records: List<SyncEvent>, fences: Map<String, Long>): Int?
}
