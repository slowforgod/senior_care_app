package carefull.data.engine

import carefull.contract.AlarmType
import carefull.contract.LEGACY_SCHEDULE_ID
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SchemaVersion
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.effectiveScheduleId
import carefull.data.sql.LegacyStoreFixture
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.EnvelopeLabels
import carefull.domain.care.EnvelopeStatus
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveMealTimesCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Pill envelopes in the pure engine (T2 §2–§6, AC-10, AC-12, AC-14, AC-17, AC-19, AC-20, AC-24). */
@OptIn(ExperimentalTime::class)
class CareEngineEnvelopeTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 9)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val afterBreakfast = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30)
    private val afterDinner = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner, 30)
    private var op = 0
    private fun id() = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    private fun at(h: Int, m: Int = 0, date: LocalDate = today): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)

    private fun Transition<MutationResult>.ok(): CareState {
        assertIs<MutationResult.Success>(result, "$result")
        return state
    }

    private fun CareState.add(
        alarms: List<AlarmSetting>,
        period: MedicationPeriod = MedicationPeriod(today, null),
        now: Instant = at(5),
        m: Map<MealSlot, LocalTime> = meals,
        scheduleId: String? = null,
    ) = CareEngine.saveSchedule(this, SaveScheduleCommand(id(), generation, now, today, zone, m, alarms, period, scheduleId))

    private fun CareState.snap() = CareEngine.snapshot(this)
    private fun CareState.sid(number: Int) = snap().envelopes.single { it.labelNumber == number }.scheduleId
    private fun CareState.occ(number: Int, h: Int, m: Int = 0, date: LocalDate = today) =
        snap().occurrences.single { it.scheduleId == sid(number) && it.scheduledAt == at(h, m, date) }

    @Test
    fun newEnvelopesAreNumberedAndEveryEventIsV11() {
        val s = CareState.Empty.add(listOf(afterBreakfast)).ok().add(listOf(afterDinner)).ok()
        val snap = s.snap()
        assertEquals(listOf(1, 2), snap.envelopes.map { it.labelNumber })
        assertEquals(3, snap.nextLabelNumber)
        assertTrue(s.outbox.all { it.schemaVersion == SchemaVersion.V1_1 })
        val periods = s.outbox.mapNotNull { it.payload as? SyncPayload.MedicationPeriod }
        assertEquals(listOf(1, 2), periods.map { it.envelopeNo })
        assertEquals(snap.envelopes.map { it.scheduleId }, periods.map { it.scheduleId })
        assertEquals(listOf(1, 2), s.outbox.mapNotNull { (it.payload as? SyncPayload.EnvelopeCounter)?.lastNumber })
        assertEquals("env:${snap.envelopes[0].scheduleId}:alarm:after_meal:breakfast", snap.envelopes[0].alarms.single().key)
        // the period goes first, so an interrupted upload never leaves alarms of an envelope the server lacks
        assertIs<SyncPayload.MedicationPeriod>(s.outbox.first().payload)
        assertEquals(3, snap.meals.size, "meal times are the person's, saved once")
    }

    @Test
    fun anEnvelopeSavedAtNoonHasNoPastDoseToday() {
        val s = CareState.Empty.add(listOf(afterBreakfast, afterDinner), now = at(12)).ok()
        val times = s.snap().occurrences.map { it.scheduledAt }
        assertEquals(listOf(at(19), at(8, 30, LocalDate(2026, 12, 10)), at(19, 0, LocalDate(2026, 12, 10))), times)
    }

    @Test
    fun resavingOneEnvelopeLeavesTheOthersAlone() {
        val s = CareState.Empty.add(listOf(afterBreakfast)).ok().add(listOf(afterDinner)).ok()
        val second = s.snap().envelopes[1]
        val secondDoses = s.snap().occurrences.filter { it.scheduleId == second.scheduleId }
        val next = s.add(listOf(AlarmSetting.Fixed(LocalTime(9, 0))), scheduleId = s.sid(1)).ok()
        assertEquals(second, next.snap().envelopes[1])
        assertEquals(secondDoses, next.snap().occurrences.filter { it.scheduleId == second.scheduleId })
        assertEquals(listOf(AlarmSetting.Fixed(LocalTime(9, 0))), next.snap().envelopes[0].alarms.map { it.setting })
        assertEquals(3, next.snap().nextLabelNumber, "editing an envelope uses no number")

        val unknown = s.add(listOf(afterBreakfast), scheduleId = "00000000-0000-4000-8000-00000000abcd")
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "schedule_not_found"), unknown.result)
        assertSame(s, unknown.state)
    }

    /** AC-10: changing a shared meal time moves only future, unanswered doses, of every envelope on that slot. */
    @Test
    fun mealChangeRecalculatesOnlyFutureUnanswered() {
        var s = CareState.Empty.add(listOf(afterBreakfast)).ok().add(listOf(afterBreakfast, afterDinner)).ok()
        val answered = s.occ(1, 8, 30)
        s = CareEngine.recordResult(s, RecordResultCommand(id(), s.generation, at(6), answered.recordId, UserResult.Taken)).ok()
        val dinner = s.occ(2, 19)
        s = CareEngine.saveMealTimes(s, SaveMealTimesCommand(id(), s.generation, at(6, 30), zone, mapOf(MealSlot.Breakfast to LocalTime(7, 0)))).ok()
        val after = s.snap()
        val kept = after.occurrences.single { it.recordId == answered.recordId }
        assertEquals(answered.scheduledAt, kept.scheduledAt, "an answered dose is history")
        assertEquals(2, kept.revision)
        val moved = after.occurrences.single { it.recordId == s.occ(2, 7, 30).recordId }
        assertEquals(2, moved.revision)
        assertEquals(at(7, 30, LocalDate(2026, 12, 10)), s.occ(1, 7, 30, LocalDate(2026, 12, 10)).scheduledAt)
        assertEquals(dinner, s.occ(2, 19), "another slot is untouched")
        assertEquals(LocalTime(7, 0), after.meals.single { it.slot == MealSlot.Breakfast }.localTime)
    }

    @Test
    fun aDoseWhoseNewTimeHasAlreadyPassedIsRemoved() {
        var s = CareState.Empty.add(listOf(afterBreakfast)).ok()
        val today830 = s.occ(1, 8, 30)
        s = CareEngine.saveMealTimes(s, SaveMealTimesCommand(id(), s.generation, at(8, 10), zone, mapOf(MealSlot.Breakfast to LocalTime(7, 0)))).ok()
        assertTrue(s.snap().occurrences.none { it.recordId == today830.recordId }, "07:30 is past at 08:10: no dose that could never ring")
        assertEquals(today830.revision + 1, s.fences[today830.recordId])
    }

    @Test
    fun aNotificationAnswerRecordsOnlyItsOwnEnvelope() {
        var s = CareState.Empty.add(listOf(afterBreakfast)).ok().add(listOf(afterBreakfast)).ok()
        val other = s.occ(2, 8, 30)
        val key = s.snap().envelopes[0].alarms.single().key
        s = CareEngine.recordAlarmResult(s, RecordAlarmResultCommand(id(), at(8, 35), listOf(key), at(8, 30), zone, UserResult.Taken)).ok()
        assertEquals(UserResult.Taken, s.occ(1, 8, 30).userResult)
        assertEquals(other, s.occ(2, 8, 30), "the other envelope at the same minute is not touched (AC-14)")

        val unknown = CareEngine.recordAlarmResult(s, RecordAlarmResultCommand(id(), at(8, 36), listOf(key, "env:00000000-0000-4000-8000-00000000dead:alarm:after_meal:breakfast"), at(8, 30), zone, UserResult.Skipped))
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "alarm_not_found"), unknown.result)
        assertSame(s, unknown.state, "nothing is recorded when one of the keys is unknown")
        // an envelope-free key that two envelopes have is ambiguous
        assertNull(CareEngine.resolveAlarmKey(s, "alarm:after_meal:breakfast"))
    }

    /** AC-19, T1 §4.5: results, then alarms, then the period; fences; nothing of it left to upload. */
    @Test
    fun deleteScheduleOrderAndScope() {
        var s = CareState.Empty.add(listOf(afterBreakfast, afterDinner)).ok().add(listOf(afterBreakfast)).ok()
        s = CareEngine.recordResult(s, RecordResultCommand(id(), s.generation, at(6), s.occ(1, 8, 30).recordId, UserResult.Taken)).ok()
        val before = s
        val first = s.snap().envelopes[0]
        val second = s.snap().envelopes[1]
        val targets = s.records.values.filter { it.payload.effectiveScheduleId == first.scheduleId }
        val cmd = DeleteScheduleCommand(id(), s.generation, at(7), first.scheduleId)
        val t = CareEngine.deleteSchedule(s, cmd)
        s = t.ok()
        assertEquals(before.generation + 1, s.generation)
        val tombstones = s.outbox.filter { it.operation == Operation.DeleteTombstone }
        fun kind(e: SyncEvent) = before.records.getValue(e.recordId).payload::class.simpleName
        val kinds = tombstones.map(::kind)
        assertEquals(kinds.sortedBy { listOf("MedicationResult", "AlarmRelative", "AlarmFixed", "MedicationPeriod").indexOf(it) }, kinds, "results, alarms, then the period")
        assertEquals("MedicationPeriod", kinds.last())
        assertEquals(targets.map { it.recordId }.toSet(), tombstones.map { it.recordId }.toSet())
        assertTrue(tombstones.all { it.schemaVersion == SchemaVersion.V1_1 && it.payload == null })
        assertTrue(targets.all { s.fences[it.recordId] == it.revision + 1 })
        assertTrue(s.outbox.none { e -> e.operation == Operation.Upsert && targets.any { it.recordId == e.recordId } }, "deleted content is never sent")
        val snap = s.snap()
        assertEquals(listOf(second), snap.envelopes)
        assertEquals(3, snap.meals.size, "meal times stay")
        assertTrue(snap.occurrences.none { it.scheduleId == first.scheduleId })
        assertEquals(3, snap.nextLabelNumber)

        assertEquals(t.result, CareEngine.deleteSchedule(s, cmd).result, "a retry gets the same receipt")
        assertEquals(
            MutationResult.Rejected(RejectionReason.RecordNotFound, "schedule_not_found"),
            CareEngine.deleteSchedule(s, DeleteScheduleCommand(id(), s.generation, at(7), first.scheduleId)).result,
        )
        // a late upsert of the deleted envelope does not come back
        val period = before.records.getValue(first.periodRecordId)
        val late = SyncEvent(id(), period.recordId, period.revision + 1, Operation.Upsert, carefull.contract.WireTimestamp.parse("t", "2026-12-09T08:00:00+09:00"), period.payload, SchemaVersion.V1_1)
        assertEquals(carefull.data.ApplySyncResult.RejectedByTombstone, CareEngine.applyRemote(s, late).result)
    }

    @Test
    fun deleteScheduleAtMaximumRevisionDeletesNothing() {
        val s = CareState.Empty.add(listOf(afterBreakfast)).ok()
        val alarm = s.records.values.first { it.payload is SyncPayload.AlarmRelative }
        val exhausted = s.copy(records = s.records + (alarm.recordId to alarm.copy(revision = 9007199254740991L)))
        val t = CareEngine.deleteSchedule(exhausted, DeleteScheduleCommand(id(), s.generation, at(7), s.sid(1)))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "revision_exhausted"), t.result)
        assertSame(exhausted, t.state)
    }

    /** AC-17: a number is never used again, not even after the highest one was deleted; 전체 삭제 starts again at 1. */
    @Test
    fun labelsAreNeverReused() {
        var s = CareState.Empty
        repeat(3) { s = s.add(listOf(AlarmSetting.Fixed(LocalTime(9, it)))).ok() }
        s = CareEngine.deleteSchedule(s, DeleteScheduleCommand(id(), s.generation, at(6), s.sid(3))).ok()
        assertEquals(4, s.snap().nextLabelNumber)
        s = s.add(listOf(afterDinner)).ok()
        assertEquals(listOf(1, 2, 4), s.snap().envelopes.map { it.labelNumber })
        s = CareEngine.deleteAll(s, DeleteAllCommand(id(), s.generation, at(7))).ok()
        assertEquals(1, s.snap().nextLabelNumber)
        s = s.add(listOf(afterDinner)).ok()
        assertEquals(listOf(1), s.snap().envelopes.map { it.labelNumber })
    }

    @Test
    fun envelopeLabelsAndStatus() {
        val s = CareState.Empty.add(listOf(afterBreakfast), MedicationPeriod(today, LocalDate(2026, 12, 15))).ok()
            .add(listOf(afterDinner), MedicationPeriod(LocalDate(2026, 12, 11), null)).ok()
        val (one, two) = s.snap().envelopes
        assertEquals("약봉투 1 · 12월 9일부터 7일", EnvelopeLabels.full(one))
        assertEquals("약봉투 2 · 12월 11일부터 (종료일 없음)", EnvelopeLabels.full(two))
        assertEquals("약봉투 2", EnvelopeLabels.short(two))
        assertEquals(EnvelopeStatus.Active, one.status(today))
        assertEquals(EnvelopeStatus.Upcoming, two.status(today))
        assertEquals(EnvelopeStatus.Ended, one.status(LocalDate(2026, 12, 16)))
    }

    // ---- a store from before pill envelopes (AC-20, T1 §4.6) ----------------------------------------------------

    private fun legacy(): CareState =
        EnvelopeMigration.migrate(LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterBreakfast, afterDinner)).ok()))

    @Test
    fun theOldScheduleIsEnvelopeOneAndKeepsItsRecords() {
        val s = legacy()
        val envelope = s.snap().envelopes.single()
        assertEquals(LEGACY_SCHEDULE_ID, envelope.scheduleId)
        assertEquals(1, envelope.labelNumber)
        assertEquals(2, s.snap().nextLabelNumber)
        assertTrue(s.snap().occurrences.all { it.scheduleId == LEGACY_SCHEDULE_ID && it.alarmRecordId != null })
        assertEquals("env:$LEGACY_SCHEDULE_ID:alarm:after_meal:breakfast", CareEngine.resolveAlarmKey(s, "alarm:after_meal:breakfast"))

        // the next envelope is 2; editing the old one sends only what changed, as v1.1 of the legacy envelope
        val two = s.add(listOf(AlarmSetting.Fixed(LocalTime(21, 0)))).ok()
        assertEquals(listOf(1, 2), two.snap().envelopes.map { it.labelNumber })
        val edited = s.add(listOf(afterBreakfast), scheduleId = LEGACY_SCHEDULE_ID).ok()
        val sent = edited.outbox.drop(s.outbox.size)
        assertTrue(sent.none { it.payload is SyncPayload.MedicationPeriod || it.payload is SyncPayload.MealTime }, "unchanged content is not sent again: $sent")
        assertTrue(sent.isNotEmpty() && sent.all { it.schemaVersion == SchemaVersion.V1_1 })
        assertTrue(edited.snap().envelopes.single().alarms.single().setting == afterBreakfast)
    }

    @Test
    fun migrationIsIdempotentAndKeepsPayloadsHistoryAndOutbox() {
        val old = LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterBreakfast)).ok())
        val migrated = EnvelopeMigration.migrate(old)
        assertNotEquals(old, migrated)
        assertSame(migrated, EnvelopeMigration.migrate(migrated))
        assertEquals(old.records.mapValues { it.value.payload }, migrated.records.mapValues { it.value.payload }, "payloads stay v1.0")
        assertEquals(old.records.mapValues { it.value.revision }, migrated.records.mapValues { it.value.revision })
        assertEquals(old.history, migrated.history)
        assertEquals(old.outbox, migrated.outbox)
        assertEquals(old.eventReceipts, migrated.eventReceipts)

        val noPeriod = LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterBreakfast)).ok(), keepPeriods = false)
        assertTrue(EnvelopeMigration.migrate(noPeriod).let { CareEngine.snapshot(it).envelopes.isEmpty() }, "alarms without a period are no envelope (T2-Q9)")

        val period = old.records.values.first { it.payload is SyncPayload.MedicationPeriod }
        val two = old.copy(records = old.records + ("00000000-0000-4000-8000-00000000beef" to period.copy(recordId = "00000000-0000-4000-8000-00000000beef")))
        assertEquals("migration_multiple_periods", assertFailsWith<EnvelopeMigration.MigrationException> { EnvelopeMigration.migrate(two) }.code)
    }

    // ---- restore and merge (AC-24, AC-25 local) ------------------------------------------------------------

    private fun currentRecords(events: List<SyncEvent>) =
        events.groupBy { it.recordId }.values.map { e -> e.maxBy { it.revision } }.filter { it.operation == Operation.Upsert }

    @Test
    fun restoreLinksEachDoseToItsOwnEnvelopeAtTheSameMinute() {
        var s = CareState.Empty.add(listOf(afterBreakfast)).ok().add(listOf(afterBreakfast)).ok()
        s = CareEngine.recordResult(s, RecordResultCommand(id(), s.generation, at(9), s.occ(1, 8, 30).recordId, UserResult.Taken)).ok()
        s = CareEngine.recordResult(s, RecordResultCommand(id(), s.generation, at(9), s.occ(2, 8, 30).recordId, UserResult.Skipped)).ok()
        val restored = CareEngine.restoreSnapshot(CareState.Empty, currentRecords(s.outbox), emptyMap())
        val got = restored.state.snap()
        assertEquals(s.snap().envelopes, got.envelopes)
        assertEquals(s.snap().occurrences, got.occurrences, "each answer stays with its envelope")
        assertEquals(s.snap().nextLabelNumber, got.nextLabelNumber)
    }

    @Test
    fun restoredV10RecordsAreTheLegacyEnvelope() {
        val old = LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterBreakfast)).ok())
        val restored = CareEngine.restoreSnapshot(CareState.Empty, currentRecords(old.outbox), emptyMap()).state
        val envelope = restored.snap().envelopes.single()
        assertEquals(LEGACY_SCHEDULE_ID, envelope.scheduleId)
        assertEquals("env:$LEGACY_SCHEDULE_ID:alarm:after_meal:breakfast", envelope.alarms.single().key)
        assertTrue(restored.snap().occurrences.all { it.alarmRecordId == envelope.alarms.single().recordId })
    }

    @Test
    fun mergeOfTwoLegacySchedulesKeepsTheDevicesOne() {
        val server = currentRecords(LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterDinner)).ok()).outbox)
        val device = LegacyStoreFixture.downgrade(CareState.Empty.add(listOf(afterBreakfast)).ok())
        val merged = CareEngine.mergeSnapshot(device, server, emptyMap(), at(6)).state
        val envelope = merged.snap().envelopes.single()
        assertEquals(LEGACY_SCHEDULE_ID, envelope.scheduleId)
        assertEquals(listOf(afterBreakfast), envelope.alarms.map { it.setting }, "the same envelope on both: the device's is the latest intent")
        val serverSchedule = server.filter { it.payload is SyncPayload.MedicationPeriod || it.payload is SyncPayload.AlarmRelative || it.payload is SyncPayload.MealTime }
        assertTrue(serverSchedule.all { merged.fences[it.recordId] == it.revision + 1 })
    }
}
