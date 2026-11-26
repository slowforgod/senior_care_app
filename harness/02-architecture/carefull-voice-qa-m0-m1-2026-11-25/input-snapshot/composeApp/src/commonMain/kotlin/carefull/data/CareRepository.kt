package carefull.data

import carefull.contract.SyncEvent
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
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

sealed interface ApplySyncResult {
    data object Applied : ApplySyncResult
    data object DuplicateEvent : ApplySyncResult
    data object ConflictEventBody : ApplySyncResult
    data object RejectedStaleRevision : ApplySyncResult
    data object RejectedRevisionGap : ApplySyncResult
    data object RejectedByTombstone : ApplySyncResult
    data class ContractError(val code: String) : ApplySyncResult
}

/** Same adapter as [CareRepository]. No transport, no acknowledge: pending is read-only. */
interface SyncEventStore {
    suspend fun pending(limit: Int): List<SyncEvent>
    suspend fun applyRemote(event: SyncEvent): ApplySyncResult
}
