package carefull.data

import carefull.contract.MealSlot
import carefull.data.engine.CareState
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.CareSnapshot
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.contract.AlarmType
import carefull.domain.care.DeleteAllCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

private class MemoryStore(private val inner: InMemoryCareStore) : TestStore, CareRepository by inner, SyncEventStore by inner

@OptIn(ExperimentalTime::class)
class InMemoryCareStoreContractTest : CareStoreContract() {
    override suspend fun create(): TestStore = MemoryStore(InMemoryCareStore())
}

/** Memory-only atomicity checks: the commit hook is the real failing write of this adapter. */
@OptIn(ExperimentalTime::class)
class InMemoryAtomicityTest {
    private fun cmd(op: Int, generation: Long) = SaveScheduleCommand(
        "00000000-0000-4000-8000-" + op.toString().padStart(12, '0'), generation, Instant.parse("2026-10-06T20:00:00Z"),
        LocalDate(2026, 10, 7), TimeZone.of("Asia/Seoul"),
        mapOf(MealSlot.Breakfast to LocalTime(8, 0)), listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)),
        MedicationPeriod(LocalDate(2026, 10, 7), LocalDate(2026, 10, 7)),
    )

    @Test
    fun failedCommitLeavesNoPartialStateAndRetryWithSameCommandSucceeds() = runTest {
        var failNext = true
        val store = InMemoryCareStore { _, _ -> if (failNext) { failNext = false; throw IllegalStateException("disk full") } }
        val command = cmd(1, 0)
        val error = assertFailsWith<PersistenceException> { store.saveSchedule(command) }
        assertEquals("commit", error.stage)
        assertEquals(CareSnapshot.Empty, store.observeSnapshot().first())
        assertTrue(store.pending(100).isEmpty())
        assertIs<MutationResult.Success>(store.saveSchedule(command))
        assertEquals(1, store.observeSnapshot().first().occurrences.size)
    }

    @Test
    fun cancellationBeforeCommitRollsBack() = runTest {
        val store = InMemoryCareStore { _, _ -> throw CancellationException("cancelled") }
        assertFailsWith<CancellationException> { store.saveSchedule(cmd(1, 0)) }
        assertEquals(CareState.Empty.generation, store.observeSnapshot().first().generation)
        assertTrue(store.pending(100).isEmpty())
    }

    @Test
    fun failedDeleteKeepsEverything() = runTest {
        var fail = false
        val store = InMemoryCareStore { _, _ -> if (fail) throw IllegalStateException("write failed") }
        store.saveSchedule(cmd(1, 0))
        val before = store.observeSnapshot().first()
        val pendingBefore = store.pending(100)
        fail = true
        assertFailsWith<PersistenceException> { store.deleteAll(DeleteAllCommand("00000000-0000-4000-8000-000000000002", before.generation, Instant.parse("2026-10-07T00:00:00Z"))) }
        assertEquals(before, store.observeSnapshot().first())
        assertEquals(pendingBefore, store.pending(100))
    }
}
