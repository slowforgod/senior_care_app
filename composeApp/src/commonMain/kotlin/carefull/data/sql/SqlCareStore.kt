package carefull.data.sql

import carefull.checkin.CheckinDayState
import carefull.checkin.CheckinSettings
import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinStore
import carefull.contract.SyncEvent
import carefull.data.ApplySyncResult
import carefull.data.CareMaintenance
import carefull.data.CareRepository
import carefull.data.SyncEventStore
import carefull.data.engine.CareEngine
import carefull.data.engine.CareState
import carefull.data.engine.Transition
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.platform.PersistenceFailure
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaProfile
import carefull.qa.history.QaRetention
import carefull.qa.history.QaTurn
import carefull.sync.CloudLocalState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Platform checkpoints inside the one write transaction. All default to no-ops; each may throw.
 * - [afterTableWrite]: after every table phase that really wrote (also the injection point for failure tests).
 * - [beforeCommit]: all tables written, rollback journal exists, COMMIT not yet issued (file-security checks).
 *   A failure here rolls the whole transaction back.
 * - [afterCommit]: COMMIT succeeded; a failure here means "committed but unavailable", never a rollback.
 */
class SqlStoreHooks(
    val afterTableWrite: (table: String) -> Unit = {},
    val beforeCommit: () -> Unit = {},
    val afterCommit: () -> Unit = {},
    /** Called with the command kind (`save_schedule`, `record_result`, `delete_all`, `apply_remote`) before BEGIN. */
    val onCommand: (kind: String) -> Unit = {},
) {
    companion object {
        val None = SqlStoreHooks()
    }
}

/**
 * The shared engine over an encrypted SQL session. One mutex, one committed [CareState]; every user command is one
 * transaction whose next snapshot and diff are computed *before* BEGIN. The synchronous critical section never
 * suspends between BEGIN and COMMIT, and the cached state is replaced/published only after COMMIT succeeded.
 *
 * The same handle and mutex also serve the device-only Q&A history ([QaHistoryStore], schema v2). Q&A rows are not
 * part of [CareState] and are read on demand; `delete_all` wipes them in the same transaction as the care data.
 */
@OptIn(ExperimentalTime::class)
class SqlCareStore internal constructor(
    private val session: SqlSession,
    initial: CareState,
    private val hooks: SqlStoreHooks = SqlStoreHooks.None,
    /** The app zone's date: only decides which schedules the snapshot shows as ended. */
    private val today: () -> LocalDate,
) : CareRepository, SyncEventStore, QaHistoryStore, CareMaintenance, CloudLocalState, CheckinStore {
    private val mutex = Mutex()
    private var state: CareState = initial
    private var blocked: StorageUnavailableException? = null
    private var closed = false
    private val snapshot = MutableStateFlow(CareEngine.snapshot(initial, today()))

    override fun observeSnapshot(): Flow<CareSnapshot> = snapshot
    override suspend fun saveSchedule(command: SaveScheduleCommand) = transact("save_schedule") { CareEngine.saveSchedule(it, command) }
    override suspend fun recordResult(command: RecordResultCommand) = transact("record_result") { CareEngine.recordResult(it, command) }
    override suspend fun deleteSchedule(command: DeleteScheduleCommand) = transact("delete_schedule") { CareEngine.deleteSchedule(it, command) }
    override suspend fun deleteAll(command: DeleteAllCommand) =
        transact("delete_all", extra = { s ->
            // "Delete all data" also removes every Q&A conversation and the profile, atomically (spec §10.8). The server
            // copies follow: every conversation up to now is deleted there and the (now empty) conditions are sent.
            SqlQaCodec.WIPE_ALL.forEach { sql -> s.execute(sql) }
            SqlCheckinCodec.WIPE.forEach { sql -> s.execute(sql) } // check-in settings and answered/skipped days (device only)
            SqlCloudCodec.queueDeleteAllTurns(s, command.occurredAt.toEpochMilliseconds())
            SqlCloudCodec.markConditionsDirty(s)
        }) { CareEngine.deleteAll(it, command) }
    // App start / foreground: the date may have changed even when nothing is written (design §4.3, audit F14).
    override suspend fun refreshOccurrences(command: RefreshOccurrencesCommand) =
        transact("refresh_occurrences") { CareEngine.refreshOccurrences(it, command) }
            .also { mutex.withLock { snapshot.value = CareEngine.snapshot(state, today()) } }
    override suspend fun recordAlarmResult(command: RecordAlarmResultCommand) =
        transact("record_alarm_result") { CareEngine.recordAlarmResult(it, command) }
    override suspend fun applyRemote(event: SyncEvent): ApplySyncResult = transact("apply_remote") { CareEngine.applyRemote(it, event) }

    override suspend fun pending(limit: Int): List<SyncEvent> = mutex.withLock {
        requireUsable(forWrite = false)
        state.outbox.take(limit)
    }

    override suspend fun acknowledge(eventIds: Set<String>): Int = transact("acknowledge") { CareEngine.acknowledge(it, eventIds) }

    override suspend fun restoreSnapshot(records: List<SyncEvent>, fences: Map<String, Long>): Int? =
        transact("restore_snapshot") { CareEngine.restoreSnapshot(it, records, fences) }

    override suspend fun mergeSnapshot(records: List<SyncEvent>, fences: Map<String, Long>, now: Instant): Int =
        transact("merge_snapshot") { CareEngine.mergeSnapshot(it, records, fences, now) }

    // ---- cloud state (schema v5, cloud-history) -----------------------------------------------------------------

    override suspend fun pendingTurnDeletes(): List<String> = qaRead { SqlCloudCodec.items(it, SqlCloudCodec.TURN_DELETE) }
    override suspend fun clearTurnDelete(item: String) = qaWrite("cloud_clear") { SqlCloudCodec.clear(it, SqlCloudCodec.TURN_DELETE, item) }
    override suspend fun conditionsMarker(): String? = qaRead { SqlCloudCodec.items(it, SqlCloudCodec.CONDITIONS).firstOrNull() }
    override suspend fun clearConditionsMarker(marker: String) = qaWrite("cloud_clear") { SqlCloudCodec.clear(it, SqlCloudCodec.CONDITIONS, marker) }
    override suspend fun owner(): String? = qaRead { SqlCloudCodec.items(it, SqlCloudCodec.OWNER).firstOrNull() }
    override suspend fun bindOwner(ref: String) = qaWrite("cloud_bind") { SqlCloudCodec.bindOwner(it, ref) }
    override suspend fun restorePending(): Boolean = qaRead { SqlCloudCodec.items(it, SqlCloudCodec.RESTORE).isNotEmpty() }
    override suspend fun restoreDone() = qaWrite("cloud_restore_done") { it.execute("DELETE FROM cloud_state WHERE kind = ?", listOf(SqlCloudCodec.RESTORE)); Unit }
    override suspend fun restoreConditions(codes: Set<String>, now: Instant) =
        qaWrite("cloud_restore_conditions") { SqlQaCodec.setConditions(it, codes, now.toEpochMilliseconds()) }

    override suspend fun forgetCloud() = dropOutboxWith("cloud_forget") { it.execute(SqlCloudCodec.FORGET) }
    override suspend fun beginErase() = dropOutboxWith("cloud_begin_erase") { SqlCloudCodec.beginErase(it) }
    override suspend fun erasePending(): Boolean = qaRead { SqlCloudCodec.items(it, SqlCloudCodec.ERASE).isNotEmpty() }
    override suspend fun eraseDone() = qaWrite("cloud_erase_done") { SqlCloudCodec.clear(it, SqlCloudCodec.ERASE, SqlCloudCodec.PENDING) }

    /** Every unsent event leaves the outbox and [extra] runs, in one transaction (also when the outbox is empty). */
    private suspend fun dropOutboxWith(kind: String, extra: (SqlSession) -> Unit) {
        transact(kind, extra, always = true) { s -> CareEngine.acknowledge(s, s.outbox.mapTo(mutableSetOf()) { it.eventId }) }
    }

    // ---- Q&A history (spec §10.8) -------------------------------------------------------------------------------

    override suspend fun turns(now: Instant): List<QaTurn> = qaRead { SqlQaCodec.turnsSince(it, QaRetention.cutoff(now)) }
    override suspend fun saveTurn(turn: QaTurn, retrievedTopics: List<String>) {
        try {
            SqlQaCodec.validate(turn)
        } catch (e: IllegalArgumentException) {
            throw PersistenceException("plan", e)
        }
        qaWrite("qa_save") { SqlQaCodec.insertTurn(it, turn, retrievedTopics) }
    }
    // A delete also queues the server delete in the same transaction (cloud-history AC-H04).
    override suspend fun deleteTurn(id: String) = qaWrite("qa_delete_turn") {
        SqlQaCodec.deleteTurn(it, id)
        SqlCloudCodec.queueTurnDelete(it, id)
    }
    override suspend fun deleteAllTurns(now: Instant) = qaWrite("qa_delete_turns") {
        SqlQaCodec.deleteAllTurns(it)
        SqlCloudCodec.queueDeleteAllTurns(it, now.toEpochMilliseconds())
    }
    override suspend fun purgeExpired(now: Instant): Int = qaWrite("qa_purge") { SqlQaCodec.purgeBefore(it, QaRetention.cutoff(now)) }
    override suspend fun profile(): QaProfile = qaRead { SqlQaCodec.profile(it) }
    override suspend fun deleteTopic(topic: String) = qaWrite("qa_delete_topic") { it.execute("DELETE FROM qa_topic WHERE topic = ?", listOf(topic)); Unit }
    override suspend fun deleteCitedChunk(chunkId: String) = qaWrite("qa_delete_chunk") { it.execute("DELETE FROM qa_chunk WHERE chunk_id = ?", listOf(chunkId)); Unit }
    override suspend fun conditions(): Set<String> = qaRead { SqlQaCodec.conditions(it) }
    override suspend fun setConditions(codes: Set<String>, now: Instant) =
        qaWrite("qa_set_conditions") {
            SqlQaCodec.setConditions(it, codes, now.toEpochMilliseconds())
            SqlCloudCodec.markConditionsDirty(it)
        }
    override suspend fun clearProfile() = qaWrite("qa_clear_profile") { s -> listOf("DELETE FROM qa_topic", "DELETE FROM qa_chunk").forEach { s.execute(it) } }

    // ---- check-in (schema v6, device only) ------------------------------------------------------------------------

    override suspend fun settings(): CheckinSettings? = qaRead { SqlCheckinCodec.settings(it) }
    override suspend fun saveSettings(settings: CheckinSettings) {
        if (!settings.valid()) throw PersistenceException("plan", IllegalArgumentException("checkin settings"))
        qaWrite("checkin_settings") { SqlCheckinCodec.saveSettings(it, settings) }
    }
    override suspend fun dayState(date: LocalDate, slot: CheckinSlot): CheckinDayState = qaRead { SqlCheckinCodec.dayState(it, date, slot) }
    override suspend fun markDay(date: LocalDate, slot: CheckinSlot, state: CheckinDayState): Boolean =
        qaWrite("checkin_day") { SqlCheckinCodec.markDay(it, date, slot, state) }

    private suspend fun <T> qaRead(block: (SqlSession) -> T): T {
        currentCoroutineContext().ensureActive()
        return mutex.withLock {
            requireUsable(forWrite = false)
            withContext(Dispatchers.IO) {
                try {
                    block(session)
                } catch (e: Exception) {
                    throw PersistenceException("qa_read", e)
                }
            }
        }
    }

    /** One Q&A transaction with the same BEGIN/COMMIT/rollback discipline as the care writes. */
    private suspend fun <T> qaWrite(kind: String, block: (SqlSession) -> T): T {
        currentCoroutineContext().ensureActive()
        return mutex.withLock {
            requireUsable(forWrite = true)
            withContext(Dispatchers.IO) {
                hooks.onCommand(kind)
                val out = mutableListOf<T>()
                commit(emptyList()) { out += block(it) }
                try {
                    hooks.afterCommit()
                } catch (e: Exception) {
                    throw markBlocked(StorageUnavailableException(PersistenceFailure.BackupExclusionFailed, CommitDisposition.Committed, e))
                }
                out.single()
            }
        }
    }

    /** The durable truth cached after the last COMMIT (test/diagnostic read). */
    internal suspend fun committedState(): CareState = mutex.withLock { state }

    suspend fun close() = mutex.withLock { closeLocked() }

    private fun closeLocked() {
        if (closed) return
        closed = true
        session.close()
    }

    private fun requireUsable(forWrite: Boolean) {
        if (closed) throw StorageUnavailableException(PersistenceFailure.DatabaseReadFailed, CommitDisposition.Unknown)
        val b = blocked ?: return
        if (forWrite || b.commit == CommitDisposition.Unknown) throw b
    }

    /** [always]: commit [extra] even when [block] changes nothing (by default an unchanged state writes nothing). */
    private suspend fun <R> transact(
        kind: String,
        extra: (SqlSession) -> Unit = {},
        always: Boolean = false,
        block: (CareState) -> Transition<R>,
    ): R {
        currentCoroutineContext().ensureActive() // cancelled before anything started: nothing to undo
        return mutex.withLock {
            requireUsable(forWrite = true)
            // Blocking disk I/O (fsync) stays off the caller's (UI) thread. The block itself never suspends, so the
            // BEGIN..COMMIT critical section cannot be interleaved or cancelled half-way; cancellation is only seen
            // after the committed state has been published.
            withContext(Dispatchers.IO) { writeLocked(kind, extra, always, block) }
        }
    }

    private fun <R> writeLocked(kind: String, extra: (SqlSession) -> Unit, always: Boolean, block: (CareState) -> Transition<R>): R {
        val before = state
        val transition = block(before)
        if (transition.state === before && !always) return transition.result
        // Everything that can throw for reasons of content happens before BEGIN.
        val plan = try {
            SqlStateCodec.validate(transition.state)
            SqlStateCodec.plan(before, transition.state)
        } catch (e: Exception) {
            throw PersistenceException("plan", e)
        }
        val nextSnapshot = CareEngine.snapshot(transition.state, today())
        hooks.onCommand(kind)
        commit(plan, extra)
        state = transition.state
        snapshot.value = nextSnapshot
        try {
            hooks.afterCommit()
        } catch (e: Exception) {
            throw markBlocked(StorageUnavailableException(PersistenceFailure.BackupExclusionFailed, CommitDisposition.Committed, e))
        }
        return transition.result
    }

    /** BEGIN .. COMMIT, synchronous. Returns only after COMMIT succeeded; every exit before that is rollback or unknown. */
    private fun commit(plan: List<SqlPhase>, extra: (SqlSession) -> Unit = {}) {
        try {
            session.begin()
        } catch (e: Exception) {
            throw PersistenceException("commit", e) // BEGIN never ran: nothing was written
        }
        try {
            SqlStateCodec.apply(session, plan, hooks.afterTableWrite)
            extra(session)
            hooks.beforeCommit()
        } catch (e: Throwable) {
            throw afterFailedWrite(e)
        }
        try {
            session.commit()
        } catch (e: Throwable) {
            // The COMMIT outcome is not known: never claim rollback. Block until the durable state is re-read.
            throw markBlocked(StorageUnavailableException(PersistenceFailure.DatabaseReadFailed, CommitDisposition.Unknown, e))
        }
    }

    /** Rolls back after a pre-commit failure. A confirmed rollback is an ordinary failure; otherwise the outcome is unknown. */
    private fun afterFailedWrite(cause: Throwable): Throwable {
        try {
            session.rollback()
        } catch (e: Throwable) {
            return markBlocked(StorageUnavailableException(PersistenceFailure.DatabaseReadFailed, CommitDisposition.Unknown, e))
        }
        return if (cause is CancellationException) cause else PersistenceException("commit", cause)
    }

    private fun markBlocked(e: StorageUnavailableException): StorageUnavailableException {
        blocked = e
        return e
    }
}
