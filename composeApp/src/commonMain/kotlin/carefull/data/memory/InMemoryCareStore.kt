package carefull.data.memory

import carefull.contract.SyncEvent
import carefull.data.ApplySyncResult
import carefull.data.CareMaintenance
import carefull.core.time.SystemAppClock
import carefull.data.APP_ZONE
import carefull.data.CareRepository
import carefull.data.todayIn
import carefull.data.SyncEventStore
import carefull.data.engine.CareEngine
import carefull.data.engine.CareState
import carefull.data.engine.Transition
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Copy-on-write adapter: each action computes the next state completely, runs [beforeCommit] (the write that may
 * fail), and only then swaps state and publishes a snapshot. A failure or cancellation before the swap leaves
 * state and snapshot untouched. [today] (the app zone's date) only decides which schedules the snapshot shows as ended.
 */
@OptIn(ExperimentalTime::class)
class InMemoryCareStore(
    initial: CareState = CareState.Empty,
    private val today: () -> LocalDate = todayIn(SystemAppClock(), APP_ZONE),
    private val beforeCommit: (previous: CareState, next: CareState) -> Unit = { _, _ -> },
) : CareRepository, SyncEventStore, CareMaintenance {
    private val mutex = Mutex()
    private var state = initial
    private val snapshot = MutableStateFlow(CareEngine.snapshot(initial, today()))

    override fun observeSnapshot(): Flow<CareSnapshot> = snapshot

    override suspend fun saveSchedule(command: SaveScheduleCommand) = transact { CareEngine.saveSchedule(it, command) }

    override suspend fun recordResult(command: RecordResultCommand) = transact { CareEngine.recordResult(it, command) }

    override suspend fun deleteSchedule(command: DeleteScheduleCommand) = transact { CareEngine.deleteSchedule(it, command) }

    override suspend fun deleteAll(command: DeleteAllCommand) = transact { CareEngine.deleteAll(it, command) }

    // App start / foreground: the date may have changed even when nothing is written (design §4.3, audit F14).
    override suspend fun refreshOccurrences(command: RefreshOccurrencesCommand) =
        transact { CareEngine.refreshOccurrences(it, command) }.also { mutex.withLock { snapshot.value = CareEngine.snapshot(state, today()) } }

    override suspend fun recordAlarmResult(command: RecordAlarmResultCommand) = transact { CareEngine.recordAlarmResult(it, command) }

    override suspend fun pending(limit: Int): List<SyncEvent> = mutex.withLock { state.outbox.take(limit) }

    override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = transact { CareEngine.applyRemote(it, event) }

    override suspend fun acknowledge(eventIds: Set<String>): Int = transact { CareEngine.acknowledge(it, eventIds) }

    override suspend fun restoreSnapshot(records: List<SyncEvent>, fences: Map<String, Long>): Int? =
        transact { CareEngine.restoreSnapshot(it, records, fences) }

    override suspend fun mergeSnapshot(records: List<SyncEvent>, fences: Map<String, Long>, now: Instant): Int =
        transact { CareEngine.mergeSnapshot(it, records, fences, now) }

    /** The committed state (test/diagnostic read). */
    internal suspend fun committedState(): CareState = mutex.withLock { state }

    private suspend fun <R> transact(block: (CareState) -> Transition<R>): R = mutex.withLock {
        val transition = block(state)
        if (transition.state !== state) {
            try {
                beforeCommit(state, transition.state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw PersistenceException("commit", e)
            }
            state = transition.state
            snapshot.value = CareEngine.snapshot(state, today())
        }
        transition.result
    }
}
