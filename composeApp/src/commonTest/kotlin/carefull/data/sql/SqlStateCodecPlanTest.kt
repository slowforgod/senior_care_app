package carefull.data.sql

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.data.engine.CareEngine
import carefull.data.engine.CareState
import carefull.data.engine.HistoryEntry
import carefull.data.engine.RecordCurrent
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.MedicationPeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Pure rules of the shared codec (no SQLite needed): what the diff writes and which states are valid. */
@OptIn(ExperimentalTime::class)
class SqlStateCodecPlanTest {
    private fun uuid(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val t0 = Instant.parse("2026-10-06T20:00:00Z")
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))

    private fun save(op: Int, generation: Long, offset: Int = 30, scheduleId: String? = null) = SaveScheduleCommand(
        uuid(op), generation, t0, LocalDate(2026, 10, 7), TimeZone.of("Asia/Seoul"), meals,
        listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, offset)),
        MedicationPeriod(LocalDate(2026, 10, 7), LocalDate(2026, 10, 7)), scheduleId,
    )

    private fun CareState.after(result: carefull.data.engine.Transition<MutationResult>): CareState {
        assertTrue(result.result is MutationResult.Success, result.result.toString())
        return result.state
    }

    private fun seeded(): CareState = CareEngine.saveSchedule(CareState.Empty, save(1, 0)).state
    private fun CareState.occurrence() = records.values.first { it.payload is SyncPayload.MedicationResult }

    private fun List<SqlPhase>.written() = filter { it.statements.isNotEmpty() }.map { it.table }

    @Test
    fun firstSavePlansEveryTypedTableExceptTheFence() {
        val next = seeded()
        val plan = SqlStateCodec.plan(CareState.Empty, next)
        assertEquals(listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "store_meta"), plan.written())
        assertEquals(7, plan.first { it.table == "record_current" }.statements.size) // period + counter + 3 meals + alarm + occurrence
        assertEquals(1, plan.first { it.table == "store_meta" }.statements.size)
        assertTrue(plan.flatMap { it.statements }.all { it.expectedChanges == 1 })
    }

    @Test
    fun oneResultEditAfterLongHistoryWritesSixRowsAndNoDeletes() {
        var state = seeded()
        repeat(40) { i ->
            val cmd = RecordResultCommand(uuid(100 + i), state.generation, t0, state.occurrence().recordId, if (i % 2 == 0) UserResult.Taken else UserResult.Skipped)
            state = state.after(CareEngine.recordResult(state, cmd))
        }
        assertTrue(state.history.size > 40)
        val next = state.after(CareEngine.recordResult(state, RecordResultCommand(uuid(900), state.generation, t0, state.occurrence().recordId, UserResult.Unsure)))
        val statements = SqlStateCodec.plan(state, next).flatMap { it.statements }
        assertEquals(6, statements.size)
        assertTrue(statements.none { it.sql.startsWith("DELETE") })
        assertEquals(1, statements.count { it.sql.startsWith("INSERT INTO record_history") })
        assertEquals(1, statements.count { it.sql.startsWith("UPDATE record_current") })
    }

    @Test
    fun deleteAllPlansAllSevenPhasesWithGroupedHistoryPurge() {
        var state = seeded()
        state = state.after(CareEngine.recordResult(state, RecordResultCommand(uuid(2), state.generation, t0, state.occurrence().recordId, UserResult.Taken)))
        val next = state.after(CareEngine.deleteAll(state, DeleteAllCommand(uuid(3), state.generation, t0)))
        val plan = SqlStateCodec.plan(state, next)
        assertEquals(listOf("record_current", "record_history", "event_receipt", "command_receipt", "outbox", "tombstone", "store_meta"), plan.written())
        val history = plan.first { it.table == "record_history" }.statements
        assertEquals(state.records.size, history.size, "one grouped DELETE per record")
        assertTrue(history.all { it.sql == "DELETE FROM record_history WHERE record_id = ?" })
        assertEquals(state.history.size, history.sumOf { it.expectedChanges })
        assertEquals(state.records.size, plan.first { it.table == "tombstone" }.statements.size)
        assertTrue(plan.first { it.table == "outbox" }.statements.any { it.sql.startsWith("DELETE") })
    }

    @Test
    fun receiptOnlyRetryOfAnUnchangedScheduleWritesOnlyTheCommandReceipt() {
        val state = seeded()
        val sid = CareEngine.snapshot(state).envelopes.single().scheduleId
        val next = state.after(CareEngine.saveSchedule(state, save(2, state.generation, scheduleId = sid)))
        assertEquals(state.generation, next.generation)
        val plan = SqlStateCodec.plan(state, next)
        assertEquals(listOf("command_receipt"), plan.written())
    }

    @Test
    fun updatesBindEveryPayloadColumnSoObsoleteValuesAreClearedWithNull() {
        val state = seeded()
        val occ = state.occurrence()
        val answered = occ.copy(
            revision = occ.revision + 1,
            payload = (occ.payload as SyncPayload.MedicationResult).copy(systemStatus = SystemStatus.Responded, userResult = UserResult.Taken),
        )
        val withResult = state.copy(
            records = state.records + (occ.recordId to answered),
            history = state.history + HistoryEntry(occ.recordId, answered.revision, answered.payload, "developer_fixture", t0),
        )
        val update = SqlStateCodec.plan(state, withResult).first { it.table == "record_current" }.statements.single()
        assertTrue(update.sql.startsWith("UPDATE record_current SET revision = ?, kind = ?"))
        assertEquals(21, update.args.size) // v4: start_date, end_date; v7: schedule_id, envelope_no, last_number
        assertEquals(listOf(CareEngine.snapshot(state).envelopes.single().scheduleId, null, null), update.args.subList(17, 20), "a dose binds its envelope; envelope_no and last_number are explicit NULLs")
        assertEquals(listOf(null, null), update.args.subList(15, 17), "period dates are explicit NULLs for an occurrence")
        assertEquals("medication_result", update.args[1])
        assertEquals(listOf(null, null, null, null, null), update.args.subList(2, 7), "meal_slot..offset_minutes are explicit NULLs")
        assertEquals("taken", update.args[9])
        // the reverse direction (user_result back to NULL) is also bound explicitly
        val cleared = SqlStateCodec.plan(withResult, state.copy(history = withResult.history.take(state.history.size))).first { it.table == "record_current" }.statements.single()
        assertNull(cleared.args[9])
    }

    @Test
    fun historyAndOutboxMustBeOrderedAppends() {
        var state = seeded()
        state = state.after(CareEngine.recordResult(state, RecordResultCommand(uuid(2), state.generation, t0, state.occurrence().recordId, UserResult.Taken)))
        val reordered = state.copy(history = state.history.reversed())
        assertFailsWith<IllegalStateException> { SqlStateCodec.plan(state, reordered) }
        val reorderedOutbox = state.copy(outbox = state.outbox.reversed())
        assertFailsWith<IllegalStateException> { SqlStateCodec.plan(state, reorderedOutbox) }
    }

    // ---- cross-state validation of loaded/next states ------------------------------------------------------

    @Test
    fun engineStatesAreValidIncludingAtTheMaximumRevision() {
        var state = seeded()
        SqlStateCodec.validate(state)
        state = state.after(CareEngine.recordResult(state, RecordResultCommand(uuid(2), state.generation, t0, state.occurrence().recordId, UserResult.Skipped)))
        SqlStateCodec.validate(state)
        SqlStateCodec.validate(state.after(CareEngine.deleteAll(state, DeleteAllCommand(uuid(3), state.generation, t0))))
        val occ = state.occurrence()
        val max = 9007199254740991L
        val atMax = occ.copy(revision = max)
        SqlStateCodec.validate(state.copy(records = state.records + (occ.recordId to atMax), history = state.history.map { if (it.recordId == occ.recordId && it.revision == occ.revision) it.copy(revision = max) else it }))
    }

    @Test
    fun invalidCrossStateCombinationsAreRejected() {
        val state = seeded()
        val occ = state.occurrence()
        val bad = listOf(
            Triple("live fenced record", "live_fenced_record", state.copy(fences = mapOf(occ.recordId to 3L))),
            Triple("history orphan", "history_orphan", state.copy(history = state.history + HistoryEntry(uuid(77), 1, occ.payload, "developer_fixture", t0))),
            Triple("history duplicate identity", "history_revision", state.copy(history = state.history + state.history.first())),
            Triple("record without history", "history_current_mismatch", state.copy(history = state.history.filter { it.recordId != occ.recordId })),
            Triple("outbox without receipt", "outbox_without_receipt", state.copy(eventReceipts = state.eventReceipts - state.outbox.first().eventId)),
            Triple(
                "receipt fingerprint mismatch", "outbox_receipt_mismatch",
                state.copy(eventReceipts = state.eventReceipts + (state.outbox.first().eventId to state.eventReceipts.getValue(state.outbox.first().eventId).copy(fingerprint = "0".repeat(64)))),
            ),
            Triple(
                "command generation beyond store", "command_generation",
                state.copy(commandReceipts = state.commandReceipts.mapValues { it.value.copy(receipt = it.value.receipt.copy(generationAfter = state.generation + 1)) }),
            ),
            Triple("negative generation", "generation", state.copy(generation = -1)),
            Triple("revision zero", "record", state.copy(records = state.records + (occ.recordId to occ.copy(revision = 0)))),
            Triple("empty logical key", "logical_key", state.copy(records = state.records + (occ.recordId to occ.copy(logicalKey = "")))),
        )
        for ((label, code, s) in bad) {
            val e = assertFailsWith<SqlStoreException>(label) { SqlStateCodec.validate(s) }
            assertEquals(code, e.code, label)
        }
    }

    @Test
    fun scheduledOccurrenceWithoutUserResultRoundTripsThroughArgsAsNull() {
        val occ = seeded().occurrence()
        val insert = SqlStateCodec.plan(CareState.Empty, seeded()).first { it.table == "record_current" }.statements
            .first { it.args.contains(occ.recordId) && it.args[2] == "medication_result" }
        assertNull(insert.args[10], "user_result stays NULL for a scheduled occurrence")
        assertEquals(WireTimestamp.parse("s", (occ.payload as SyncPayload.MedicationResult).scheduledAt.raw).raw, insert.args[8])
    }

    @Test
    fun recordCurrentUpdateKeepsPrimaryKeyLast() {
        val state = seeded()
        val m: RecordCurrent = state.records.values.first { it.payload is SyncPayload.MealTime }
        val changed = m.copy(revision = 2, payload = (m.payload as SyncPayload.MealTime).copy(localTime = "09:00"))
        val s = SqlStateCodec.plan(state, state.copy(records = state.records + (m.recordId to changed))).first { it.table == "record_current" }.statements.single()
        assertEquals(m.recordId, s.args.last())
    }
}
