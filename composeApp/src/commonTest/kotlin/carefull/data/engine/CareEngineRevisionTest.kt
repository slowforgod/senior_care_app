package carefull.data.engine

import carefull.contract.MealSlot
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.data.memory.InMemoryCareStore
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Wire maximum is 2^53-1 (Architecture §4): the engine must reject, never wrap or throw, past it. */
@OptIn(ExperimentalTime::class)
class CareEngineRevisionTest {
    private val max = 9007199254740991L
    private val at = Instant.parse("2026-10-07T00:00:00Z")
    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun meal(id: Int, revision: Long) = RecordCurrent(
        uuid(id), revision, SyncPayload.MealTime(MealSlot.Breakfast, "08:00", "Asia/Seoul"), "meal:breakfast", null, at,
    )

    private fun occurrence(id: Int, revision: Long) = RecordCurrent(
        uuid(id), revision,
        SyncPayload.MedicationResult(WireTimestamp.parse("scheduled_at", "2026-10-07T00:30:00Z"), SystemStatus.Scheduled, null),
        "occ:k:2026-10-07", OccurrenceMeta("k", kotlinx.datetime.LocalDate(2026, 10, 7), "Asia/Seoul"), at,
    )

    private fun stateOf(vararg records: RecordCurrent) = CareState(generation = 4, records = records.associateBy { it.recordId })

    @Test
    fun recordResultAtMaximumRevisionIsRejectedWithoutChange() {
        val state = stateOf(occurrence(1, max))
        val t = CareEngine.recordResult(state, RecordResultCommand(uuid(90), 4, at, uuid(1), UserResult.Taken))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "revision_exhausted"), t.result)
        assertSame(state, t.state)
    }

    @Test
    fun deleteAllWithAnyRecordAtMaximumRevisionIsRejectedWithoutPartialDelete() {
        val state = stateOf(meal(2, max), occurrence(3, 2))
        val t = CareEngine.deleteAll(state, DeleteAllCommand(uuid(91), 4, at))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "revision_exhausted"), t.result)
        assertSame(state, t.state)
        assertEquals(setOf(uuid(2), uuid(3)), t.state.records.keys)
    }

    @Test
    fun deleteAllAtOneBelowMaximumStillSucceedsWithMaximumFence() {
        val state = stateOf(meal(2, max - 1))
        val t = CareEngine.deleteAll(state, DeleteAllCommand(uuid(92), 4, at))
        assertEquals(max, t.state.fences[uuid(2)])
    }

    @Test
    fun adapterSurfacesTheTypedRejectionAndKeepsTheSnapshot() = runTest {
        val store = InMemoryCareStore(stateOf(occurrence(1, max)))
        val before = store.observeSnapshot().first()
        val r = store.recordResult(RecordResultCommand(uuid(90), before.generation, at, uuid(1), UserResult.Taken))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "revision_exhausted"), r)
        assertEquals(before, store.observeSnapshot().first())
        val d = store.deleteAll(DeleteAllCommand(uuid(91), before.generation, at))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "revision_exhausted"), d)
        assertEquals(before, store.observeSnapshot().first())
        assertEquals(emptyList(), store.pending(10))
    }
}
