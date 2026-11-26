package carefull.data

import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
import carefull.contract.AlarmType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

interface TestStore : CareRepository, SyncEventStore

/**
 * Behavior every adapter must satisfy (memory now; encrypted SQL binds the same suite).
 * [reopen] lets a persistent adapter prove state survives closing and reopening; memory returns the same store.
 */
@OptIn(ExperimentalTime::class)
abstract class CareStoreContract {
    abstract suspend fun create(): TestStore
    open suspend fun reopen(store: TestStore): TestStore = store

    protected fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val t0 = Instant.parse("2026-10-06T20:00:00Z") // 05:00 KST, before the 08:30 occurrence
    private val afterOccurrence = Instant.parse("2026-10-07T00:00:00Z") // 09:00 KST
    private val date = LocalDate(2026, 10, 7)
    private val seoul = TimeZone.of("Asia/Seoul")
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val afterBreakfast = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast)

    protected fun save(op: Int, generation: Long, alarms: List<AlarmSetting> = listOf(afterBreakfast), m: Map<MealSlot, LocalTime> = meals) =
        SaveScheduleCommand(uuid(op), generation, t0, date, seoul, m, alarms)

    private suspend fun TestStore.snap(): CareSnapshot = observeSnapshot().first()
    private fun MutationResult.ok() = (this as MutationResult.Success).receipt
    private fun ts(s: String) = WireTimestamp.parse("t", s)

    @Test
    fun saveScheduleStoresMealsAlarmAndTodayOccurrence() = runTest {
        val s = create()
        val receipt = s.saveSchedule(save(1, 0)).ok()
        val snap = s.snap()
        assertEquals(receipt.generationAfter, snap.generation)
        assertEquals(3, snap.meals.size)
        assertEquals(1, snap.alarms.size)
        val occ = snap.occurrences.single()
        assertEquals(Instant.parse("2026-10-06T23:30:00Z"), occ.scheduledAt)
        assertEquals(SystemStatus.Scheduled, occ.systemStatus)
        assertEquals(null, occ.userResult)
        assertEquals(1, occ.revision)
    }

    @Test
    fun missingMealForRelativeAlarmIsRejectedWithoutPartialWrite() = runTest {
        val s = create()
        val r = s.saveSchedule(save(1, 0, m = mapOf(MealSlot.Lunch to LocalTime(12, 0))))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "meal_time_missing"), r)
        assertEquals(CareSnapshot.Empty, s.snap())
        assertTrue(s.pending(100).isEmpty())
    }

    @Test
    fun sameCommandRetryReturnsSameReceiptWithoutDuplicatingEvents() = runTest {
        val s = create()
        val cmd = save(1, 0)
        val first = s.saveSchedule(cmd)
        val pendingAfterFirst = s.pending(100)
        val second = s.saveSchedule(cmd)
        assertEquals(first, second)
        assertEquals(pendingAfterFirst, s.pending(100))
    }

    @Test
    fun sameOperationWithDifferentBodyIsAConflict() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0))
        val r = s.saveSchedule(save(1, 0, alarms = listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 45))))
        assertEquals(MutationResult.Rejected(RejectionReason.CommandConflict, "command_conflict"), r)
    }

    @Test
    fun staleGenerationIsRejected() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0))
        val r = s.saveSchedule(save(2, 0))
        assertEquals(MutationResult.Rejected(RejectionReason.GenerationMismatch, "generation_mismatch"), r)
    }

    @Test
    fun resultSelectionRespondsAndKeepsHistoryOfRevisions() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0))
        val occ = s.snap().occurrences.single()
        val g = s.snap().generation
        s.recordResult(RecordResultCommand(uuid(2), g, t0, occ.recordId, UserResult.Taken)).ok()
        val answered = s.snap().occurrences.single()
        assertEquals(SystemStatus.Responded, answered.systemStatus)
        assertEquals(UserResult.Taken, answered.userResult)
        assertEquals(2, answered.revision)
        val revisions = s.pending(100).filter { it.recordId == occ.recordId }.map { it.revision }
        assertEquals(listOf(1L, 2L), revisions) // the earlier scheduled revision remains in the outbox history
        s.recordResult(RecordResultCommand(uuid(3), s.snap().generation, t0, occ.recordId, UserResult.Skipped)).ok()
        assertEquals(UserResult.Skipped, s.snap().occurrences.single().userResult)
        assertEquals(3, s.snap().occurrences.single().revision)
    }

    @Test
    fun resultForUnknownRecordIsRejected() = runTest {
        val s = create()
        val r = s.recordResult(RecordResultCommand(uuid(2), 0, t0, uuid(99), UserResult.Taken))
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "record_not_found"), r)
    }

    @Test
    fun resavingChangedScheduleRecalculatesOnlyFutureUnansweredOccurrences() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0))
        val occ = s.snap().occurrences.single()
        // change offset to 45 min while the occurrence is still in the future -> new revision, new time
        val later = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 45)
        s.saveSchedule(save(2, s.snap().generation, alarms = listOf(later))).ok()
        val moved = s.snap().occurrences.single()
        assertEquals(occ.recordId, moved.recordId)
        assertEquals(Instant.parse("2026-10-06T23:45:00Z"), moved.scheduledAt)
        assertEquals(2, moved.revision)
        // answer it; a further change keeps the answered occurrence untouched
        s.recordResult(RecordResultCommand(uuid(3), s.snap().generation, t0, occ.recordId, UserResult.Unsure)).ok()
        val again = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 60)
        s.saveSchedule(save(4, s.snap().generation, alarms = listOf(again))).ok()
        val kept = s.snap().occurrences.single()
        assertEquals(Instant.parse("2026-10-06T23:45:00Z"), kept.scheduledAt)
        assertEquals(UserResult.Unsure, kept.userResult)
    }

    @Test
    fun pastUnansweredOccurrenceIsNotRecalculated() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0)).ok()
        val original = s.snap().occurrences.single()
        val later = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 45)
        val cmd = SaveScheduleCommand(uuid(2), s.snap().generation, afterOccurrence, date, seoul, meals, listOf(later))
        s.saveSchedule(cmd).ok()
        assertEquals(original, s.snap().occurrences.single())
    }

    // ---- sync rules (AC-10) ---------------------------------------------------------------------------------

    private suspend fun seededMeal(s: TestStore): SyncEvent {
        s.saveSchedule(save(1, 0)).ok()
        return s.pending(100).first { it.payload is SyncPayload.MealTime && (it.payload as SyncPayload.MealTime).mealSlot == MealSlot.Breakfast }
    }

    private fun mealEvent(id: Int, base: SyncEvent, revision: Long, localTime: String = "09:00") = SyncEvent(
        uuid(id), base.recordId, revision, Operation.Upsert, ts("2026-10-07T09:00:00Z"),
        SyncPayload.MealTime(MealSlot.Breakfast, localTime, "Asia/Seoul"),
    )

    @Test
    fun remoteRevisionRulesGiveDistinctResults() = runTest {
        val s = create()
        val base = seededMeal(s) // revision 1
        val next = mealEvent(10, base, 2)
        assertEquals(ApplySyncResult.Applied, s.applyRemote(next))
        val afterApply = s.snap()
        assertEquals(ApplySyncResult.DuplicateEvent, s.applyRemote(next))
        assertEquals(afterApply, s.snap())
        assertEquals(ApplySyncResult.ConflictEventBody, s.applyRemote(mealEvent(10, base, 2, "09:30")))
        assertEquals(ApplySyncResult.RejectedRevisionGap, s.applyRemote(mealEvent(11, base, 4)))
        assertEquals(ApplySyncResult.RejectedStaleRevision, s.applyRemote(mealEvent(12, base, 2, "10:00")))
        assertEquals(ApplySyncResult.RejectedStaleRevision, s.applyRemote(mealEvent(13, base, 1, "10:00")))
        assertEquals(afterApply, s.snap())
        assertEquals(LocalTime(9, 0), s.snap().meals.first { it.slot == MealSlot.Breakfast }.localTime)
    }

    @Test
    fun remoteApplyDoesNotEchoIntoTheOutbox() = runTest {
        val s = create()
        val base = seededMeal(s)
        val before = s.pending(100).size
        s.applyRemote(mealEvent(10, base, 2))
        assertEquals(before, s.pending(100).size)
    }

    @Test
    fun remoteTypeChangeOnExistingRecordIsAContractError() = runTest {
        val s = create()
        val base = seededMeal(s)
        val wrongType = SyncEvent(
            uuid(20), base.recordId, 2, Operation.Upsert, ts("2026-10-07T09:00:00Z"),
            SyncPayload.AlarmFixed("09:00", "Asia/Seoul"),
        )
        assertIs<ApplySyncResult.ContractError>(s.applyRemote(wrongType))
    }

    @Test
    fun concurrentFirstWritesOfDifferentCommandsOnlyOneWins() = runTest {
        val s = create()
        val a = s.saveSchedule(save(1, 0))
        val b = s.saveSchedule(save(2, 0))
        assertIs<MutationResult.Success>(a)
        assertEquals(MutationResult.Rejected(RejectionReason.GenerationMismatch, "generation_mismatch"), b)
    }

    // ---- delete-all and tombstones (AC-11) ------------------------------------------------------------------

    @Test
    fun deleteAllEmptiesDataKeepsOnlyTombstonesAndRejectsDelayedUpserts() = runTest {
        var s = create()
        val base = seededMeal(s)
        val occ = s.snap().occurrences.single()
        s.recordResult(RecordResultCommand(uuid(2), s.snap().generation, t0, occ.recordId, UserResult.Taken)).ok()
        val del = DeleteAllCommand(uuid(3), s.snap().generation, t0)
        s.deleteAll(del).ok()
        s = reopen(s)
        val snap = s.snap()
        assertTrue(snap.meals.isEmpty() && snap.alarms.isEmpty() && snap.occurrences.isEmpty())
        val pending = s.pending(100)
        assertTrue(pending.isNotEmpty() && pending.all { it.operation == Operation.DeleteTombstone && it.payload == null })
        // delayed upserts of the same record are rejected at any revision, even the next revision
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(30, base, 2)))
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(31, base, 99)))
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(32, base, 1)))
        assertTrue(s.snap().meals.isEmpty())
    }

    @Test
    fun deleteRetryIsIdempotentAndEarlierCommandsAreFenced() = runTest {
        val s = create()
        s.saveSchedule(save(1, 0)).ok()
        val stale = save(2, s.snap().generation)
        val del = DeleteAllCommand(uuid(3), s.snap().generation, t0)
        val first = s.deleteAll(del)
        assertEquals(first, s.deleteAll(del))
        assertEquals(MutationResult.Rejected(RejectionReason.GenerationMismatch, "generation_mismatch"), s.saveSchedule(stale))
        assertTrue(s.snap().meals.isEmpty())
    }

    @Test
    fun saveAfterDeleteUsesNewRecordIds() = runTest {
        val s = create()
        val base = seededMeal(s)
        s.deleteAll(DeleteAllCommand(uuid(3), s.snap().generation, t0)).ok()
        s.saveSchedule(save(4, s.snap().generation)).ok()
        val ids = s.snap().meals.map { it.recordId }
        assertTrue(base.recordId !in ids)
        assertEquals(3, ids.size)
    }

    @Test
    fun redeleteWithNewIdFollowsFenceRevisionRules() = runTest {
        val s = create()
        val base = seededMeal(s) // revision 1; delete-all fence becomes 2
        s.deleteAll(DeleteAllCommand(uuid(3), s.snap().generation, t0)).ok()
        fun del(id: Int, rev: Long) = SyncEvent(uuid(id), base.recordId, rev, Operation.DeleteTombstone, ts("2026-10-07T10:00:00Z"), null)
        val before = s.pending(100)
        assertEquals(ApplySyncResult.RejectedStaleRevision, s.applyRemote(del(40, 2)))
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(del(41, 3)))
        assertEquals(ApplySyncResult.RejectedRevisionGap, s.applyRemote(del(42, 4)))
        assertEquals(before, s.pending(100))
    }

    @Test
    fun remoteTombstoneEndsAnExistingRecordAndPurgesItsPayload() = runTest {
        val s = create()
        val base = seededMeal(s)
        val tomb = SyncEvent(uuid(50), base.recordId, 2, Operation.DeleteTombstone, ts("2026-10-07T10:00:00Z"), null)
        assertEquals(ApplySyncResult.Applied, s.applyRemote(tomb))
        assertTrue(s.snap().meals.none { it.recordId == base.recordId })
        assertEquals(ApplySyncResult.DuplicateEvent, s.applyRemote(tomb))
        assertNotEquals(ApplySyncResult.Applied, s.applyRemote(mealEvent(51, base, 3)))
        assertTrue(s.pending(100).none { it.recordId == base.recordId })
    }

    // ---- reopen: every decision is the same after the store is closed and opened again (AC-06) -----------------

    @Test
    fun sameCommandRetryAfterReopenReturnsTheSameReceiptWithoutNewEvents() = runTest {
        var s = create()
        val cmd = save(1, 0)
        val first = s.saveSchedule(cmd)
        val pending = s.pending(100)
        s = reopen(s)
        assertEquals(first, s.saveSchedule(cmd))
        assertEquals(pending, s.pending(100))
        assertEquals(MutationResult.Rejected(RejectionReason.CommandConflict, "command_conflict"), s.saveSchedule(save(1, 0, alarms = listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 45)))))
    }

    @Test
    fun answeredOccurrenceHistoryAndOutboxOrderSurviveReopen() = runTest {
        var s = create()
        s.saveSchedule(save(1, 0)).ok()
        val occ = s.snap().occurrences.single()
        s.recordResult(RecordResultCommand(uuid(2), s.snap().generation, t0, occ.recordId, UserResult.Taken)).ok()
        s.recordResult(RecordResultCommand(uuid(3), s.snap().generation, t0, occ.recordId, UserResult.Skipped)).ok()
        val snapshot = s.snap()
        val pending = s.pending(1000)
        s = reopen(s)
        assertEquals(snapshot, s.snap())
        assertEquals(pending, s.pending(1000))
        assertEquals(listOf(1L, 2L, 3L), s.pending(1000).filter { it.recordId == occ.recordId }.map { it.revision })
        assertEquals(UserResult.Skipped, s.snap().occurrences.single().userResult)
    }

    @Test
    fun everyRemoteDecisionRepeatsIdenticallyAfterReopen() = runTest {
        var s = create()
        val base = seededMeal(s)
        assertEquals(ApplySyncResult.Applied, s.applyRemote(mealEvent(10, base, 2)))
        s = reopen(s)
        val state = s.snap()
        assertEquals(ApplySyncResult.DuplicateEvent, s.applyRemote(mealEvent(10, base, 2)))
        assertEquals(ApplySyncResult.ConflictEventBody, s.applyRemote(mealEvent(10, base, 2, "09:30")))
        assertEquals(ApplySyncResult.RejectedStaleRevision, s.applyRemote(mealEvent(12, base, 2, "10:00")))
        assertEquals(ApplySyncResult.RejectedRevisionGap, s.applyRemote(mealEvent(11, base, 4)))
        s = reopen(s)
        assertEquals(ApplySyncResult.DuplicateEvent, s.applyRemote(mealEvent(10, base, 2)))
        assertEquals(ApplySyncResult.ConflictEventBody, s.applyRemote(mealEvent(10, base, 2, "09:30")))
        assertEquals(state, s.snap())
        // fence: permanent across reopen, including the next-revision and duplicate-looking events
        s.deleteAll(DeleteAllCommand(uuid(20), s.snap().generation, t0)).ok()
        for (round in 0 until 2) {
            s = reopen(s)
            assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(30 + round, base, 3)))
            assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(10, base, 2))) // receipt-looking duplicate loses to the fence
            assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(mealEvent(40 + round, base, 1)))
            assertTrue(s.snap().meals.isEmpty())
        }
    }

    @Test
    fun deleteReceiptAndStaleCommandsStayFencedAfterReopen() = runTest {
        var s = create()
        s.saveSchedule(save(1, 0)).ok()
        val stale = save(2, s.snap().generation)
        val del = DeleteAllCommand(uuid(3), s.snap().generation, t0)
        val first = s.deleteAll(del)
        s = reopen(s)
        assertEquals(first, s.deleteAll(del))
        assertEquals(MutationResult.Rejected(RejectionReason.GenerationMismatch, "generation_mismatch"), s.saveSchedule(stale))
        assertTrue(s.snap().meals.isEmpty() && s.snap().occurrences.isEmpty())
    }
}
