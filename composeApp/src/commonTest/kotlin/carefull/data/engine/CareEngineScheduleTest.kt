package carefull.data.engine

import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.contract.WireTimestamp
import carefull.data.ApplySyncResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.ScheduleId
import carefull.domain.care.ScheduleView
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Multi-schedule engine rules (harness/02-architecture/multi-schedule-2026-12-11/design.md §3–§5.3): schedule identity
 * and numbers, edit and delete scoped to one schedule, the five-running limit, schedule_id kept on every update path,
 * the notification button over a time slot, restore/merge per schedule. Synthetic data, fixed dates.
 */
@OptIn(ExperimentalTime::class)
class CareEngineScheduleTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 11)
    private val tomorrow = LocalDate(2026, 12, 12)
    private var op = 0

    private fun id(): String = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    private fun at(date: LocalDate, h: Int, m: Int = 0): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)
    private fun fixed(h: Int, m: Int = 0) = AlarmSetting.Fixed(LocalTime(h, m))
    private fun local(i: Instant) = i.toLocalDateTime(zone)
    private fun store(state: CareState = CareState.Empty) = InMemoryCareStore(state, today = { today })

    private suspend fun InMemoryCareStore.snap(): CareSnapshot = observeSnapshot().first()

    private suspend fun InMemoryCareStore.save(
        times: List<AlarmSetting>,
        schedule: ScheduleId? = null,
        period: MedicationPeriod = MedicationPeriod(today, null),
        now: Instant = at(today, 6),
        opId: String = id(),
    ): MutationResult = saveSchedule(SaveScheduleCommand(opId, snap().generation, now, local(now).date, zone, emptyMap(), times, period, schedule))

    private fun MutationResult.ok() = assertIs<MutationResult.Success>(this).receipt

    private fun CareSnapshot.schedule(no: Int): ScheduleView = schedules.single { it.no == no }

    private fun CareSnapshot.occurrencesOf(s: ScheduleView) = occurrences.filter { it.scheduleId == s.id }

    private fun CareState.payloadsOf(recordId: String) = history.filter { it.recordId == recordId }.map { it.payload }

    private fun scheduleIdOfPayload(p: SyncPayload?) = p?.let(::scheduleIdOf)

    // ---- identity and numbers (§3.2) ------------------------------------------------------------------------------

    @Test
    fun aNewScheduleGetsItsOwnIdAndTheNextNumberAndLeavesTheOthersAlone() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val first = s.snap().schedule(1)
        assertIs<ScheduleId.Id>(first.id)
        val before = s.snap()
        s.save(listOf(fixed(8), fixed(20)), period = MedicationPeriod(today, LocalDate(2026, 12, 15))).ok()
        val after = s.snap()
        assertEquals(listOf(1, 2), after.schedules.map { it.no })
        assertEquals(before.schedule(1), after.schedule(1), "schedule 1 is unchanged by adding schedule 2")
        assertEquals(before.occurrencesOf(first), after.occurrencesOf(first))
        val second = after.schedule(2)
        assertNotEquals(first.id, second.id)
        assertEquals(MedicationPeriod(today, LocalDate(2026, 12, 15)), second.period)
        assertEquals(listOf(fixed(8), fixed(20)), second.alarms.map { it.setting })
        // the wire carries the schedule on every record of schedule 2, the number on its period only
        val wire = (second.id as ScheduleId.Id).uuid
        val events = s.pending(100).filter { scheduleIdOfPayload(it.payload) == wire }
        assertEquals(1 + 2 + 4, events.size, "period, two alarms, today's and tomorrow's 08:00 and 20:00")
        assertEquals(2, events.mapNotNull { it.payload as? SyncPayload.MedicationPeriod }.single().scheduleNo)
    }

    @Test
    fun retryingTheSameNewScheduleCommandGivesTheSameIdAndNumber() = runTest {
        val s = store()
        val opId = id()
        val cmd = SaveScheduleCommand(opId, 0, at(today, 6), today, zone, emptyMap(), listOf(fixed(8)), MedicationPeriod(today, null), null)
        val first = s.saveSchedule(cmd)
        val snap = s.snap()
        assertEquals(first, s.saveSchedule(cmd))
        assertEquals(snap, s.snap())
        assertEquals(ScheduleId.Id(derivedUuid(opId, "schedule")), snap.schedules.single().id)
    }

    @Test
    fun theOriginalScheduleIsScheduleOneAndANewOneIsNumberedAfterIt() = runTest {
        val s = store()
        s.save(listOf(fixed(8)), schedule = ScheduleId.Legacy).ok()
        val legacy = s.snap().schedules.single()
        assertEquals(ScheduleId.Legacy, legacy.id)
        assertEquals(1, legacy.no)
        assertTrue(s.pending(100).none { scheduleIdOfPayload(it.payload) != null }, "the original schedule's wire has no schedule fields")
        s.save(listOf(fixed(9))).ok()
        assertEquals(listOf(1, 2), s.snap().schedules.map { it.no })
        assertEquals(ScheduleId.Legacy, s.snap().schedule(1).id)
    }

    @Test
    fun aDeletedScheduleNumberCanBeUsedAgain() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(9))).ok()
        val two = s.snap().schedule(2)
        s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 6, 30), two.id)).ok()
        s.save(listOf(fixed(10))).ok()
        val again = s.snap().schedule(2)
        assertNotEquals(two.id, again.id, "a new schedule never reuses an id, only (Q1) a number")
    }

    // ---- edit (AC-03) ---------------------------------------------------------------------------------------------

    @Test
    fun editingAScheduleRecalculatesOnlyItsOwnFutureUnansweredDoses() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(8), fixed(20))).ok()
        val one = s.snap().schedule(1)
        val two = s.snap().schedule(2)
        val todays8 = s.snap().occurrencesOf(one).single { local(it.scheduledAt).date == today }
        s.recordResult(RecordResultCommand(id(), s.snap().generation, at(today, 8, 5), todays8.recordId, UserResult.Taken)).ok()
        val twoBefore = s.snap().occurrencesOf(two)
        val stateBefore = s.state()

        s.save(listOf(fixed(9)), schedule = one.id, now = at(today, 8, 30)).ok()
        val snap = s.snap()
        val oneAfter = snap.schedule(1)
        assertEquals(one.id, oneAfter.id)
        assertEquals(listOf(fixed(9)), oneAfter.alarms.map { it.setting })
        val times = snap.occurrencesOf(oneAfter).map { local(it.scheduledAt).let { t -> "${t.date.day} ${t.hour}:${t.minute}" } }
        assertEquals(listOf("11 8:0", "11 9:0", "12 9:0"), times, "the answered 08:00 stays; tomorrow's 08:00 is replaced by 09:00")
        assertEquals(UserResult.Taken, snap.occurrences.single { it.recordId == todays8.recordId }.userResult)
        assertEquals(twoBefore, snap.occurrencesOf(snap.schedule(2)), "schedule 2's doses are untouched")
        assertEquals(two, snap.schedule(2))
        for ((id, r) in stateBefore.records.filter { scheduleIdOfPayload(it.value.payload) == (two.id as ScheduleId.Id).uuid }) {
            assertEquals(r, s.state().records[id], "schedule 2's records keep their revisions")
        }
    }

    @Test
    fun editingAScheduleThatDoesNotExistIsRecordNotFound() = runTest {
        val s = store()
        val r = s.save(listOf(fixed(8)), schedule = ScheduleId.Id("5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10"))
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "schedule_not_found"), r)
        assertEquals(CareSnapshot.Empty, s.snap())
    }

    // ---- delete (AC-04, AC-14) ------------------------------------------------------------------------------------

    @Test
    fun deletingAScheduleTombstonesItsAlarmsAndFutureDosesAndKeepsItsAnsweredOnes() = runTest {
        val s = store()
        s.save(listOf(fixed(8), fixed(20))).ok()
        s.save(listOf(fixed(8))).ok()
        val one = s.snap().schedule(1)
        val two = s.snap().schedule(2)
        val answered = s.snap().occurrencesOf(one).first { local(it.scheduledAt).hour == 8 && local(it.scheduledAt).date == today }
        s.recordResult(RecordResultCommand(id(), s.snap().generation, at(today, 8, 5), answered.recordId, UserResult.Skipped)).ok()
        val before = s.state()
        val oneRecords = before.records.values.filter { scheduleIdOfPayload(it.payload) == (one.id as ScheduleId.Id).uuid }

        val receipt = s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 9), one.id)).ok()
        val snap = s.snap()
        assertEquals(listOf(two.id), snap.schedules.map { it.id }, "the schedule leaves the list")
        val kept = snap.occurrences.filter { it.scheduleId == one.id }
        assertEquals(listOf(answered.recordId), kept.map { it.recordId }, "only the answered dose of the deleted schedule stays")
        assertEquals(UserResult.Skipped, kept.single().userResult)
        val removed = oneRecords.map { it.recordId }.filter { it != answered.recordId }
        assertEquals(removed.sorted(), receipt.changedRecordIds.sorted())
        val state = s.state()
        for (r in removed) {
            assertTrue(r in state.fences, "fenced")
            assertTrue(s.pending(100).any { it.recordId == r && it.operation == Operation.DeleteTombstone })
        }
        assertEquals(two, snap.schedule(2), "the other schedule is untouched")
    }

    @Test
    fun aDelayedUpsertOrARestoreNeverBringsADeletedScheduleBack() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val one = s.snap().schedule(1)
        val periodRecord = s.state().records.values.single { it.payload is SyncPayload.MedicationPeriod }
        val sent = s.pending(100).single { it.recordId == periodRecord.recordId }
        s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 7), one.id)).ok()
        val fence = s.state().fences.getValue(periodRecord.recordId)
        // an older device's offline edit of the period arrives later
        val late = SyncEvent(
            "11111111-1111-4111-8111-000000000001", periodRecord.recordId, fence, Operation.Upsert,
            WireTimestamp.parse("t", "2026-12-11T07:30:00+09:00"), sent.payload,
        )
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(late))
        assertEquals(ApplySyncResult.RejectedByTombstone, s.applyRemote(late.copy(revision = fence + 1)))
        assertTrue(s.snap().schedules.isEmpty())
        // a fresh device restores the server state: the fence keeps the period away
        val fresh = store()
        assertEquals(0, fresh.restoreSnapshot(listOf(sent), mapOf(periodRecord.recordId to fence)))
        assertTrue(fresh.snap().schedules.isEmpty())
    }

    @Test
    fun deletingAScheduleThatIsGoneIsRecordNotFound() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val one = s.snap().schedule(1)
        s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 7), one.id)).ok()
        val again = s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 7), one.id))
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "schedule_not_found"), again)
    }

    @Test
    fun deleteAllRemovesEverySchedule() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(9))).ok()
        s.deleteAll(DeleteAllCommand(id(), s.snap().generation, at(today, 7))).ok()
        val snap = s.snap()
        assertTrue(snap.schedules.isEmpty() && snap.occurrences.isEmpty() && snap.meals.isEmpty())
    }

    // ---- five running schedules (D7) ------------------------------------------------------------------------------

    @Test
    fun aSixthRunningScheduleIsRefusedAndAnEndedOneDoesNotCount() = runTest {
        val s = store()
        repeat(5) { s.save(listOf(fixed(8 + it))).ok() }
        val five = s.snap()
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "schedule_limit"), s.save(listOf(fixed(14))))
        assertEquals(five, s.snap(), "nothing is written")
        // editing one of the five stays possible
        s.save(listOf(fixed(15)), schedule = five.schedule(3).id).ok()
        // one ends (end date before today): a new one fits again
        s.save(listOf(fixed(8)), schedule = five.schedule(1).id, period = MedicationPeriod(LocalDate(2026, 12, 1), LocalDate(2026, 12, 10))).ok()
        assertTrue(s.snap().schedule(1).ended)
        s.save(listOf(fixed(16))).ok()
        assertEquals(6, s.snap().schedules.size)
        // making the ended one run again would be a sixth running schedule
        val reopen = s.save(listOf(fixed(8)), schedule = five.schedule(1).id, period = MedicationPeriod(today, null))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "schedule_limit"), reopen)
    }

    @Test
    fun endedIsDecidedByTheAdaptersToday() = runTest {
        var day = today
        val s = InMemoryCareStore(today = { day })
        s.save(listOf(fixed(8)), period = MedicationPeriod(today, today)).ok()
        assertEquals(false, s.snap().schedules.single().ended)
        day = tomorrow
        // nothing is written on the next day's foreground, but the projection follows the date (audit F14)
        s.refreshOccurrences(RefreshOccurrencesCommand(id(), at(tomorrow, 7), zone, true))
        assertEquals(true, s.snap().schedules.single().ended)
    }

    // ---- schedule_id on every update path (audit F3) --------------------------------------------------------------

    @Test
    fun everyResultUpdateKeepsTheScheduleId() = runTest {
        val s = store()
        s.save(listOf(fixed(8), fixed(20))).ok()
        val sid = (s.snap().schedules.single().id as ScheduleId.Id).uuid
        val (eight, twenty) = s.snap().occurrences.filter { local(it.scheduledAt).date == today }
        // app answer, notification button, refresh status change (no_response), denied permission (notification_failed)
        s.recordResult(RecordResultCommand(id(), s.snap().generation, at(today, 8, 1), eight.recordId, UserResult.Taken)).ok()
        s.refreshOccurrences(RefreshOccurrencesCommand(id(), at(today, 19), zone, false)).ok()
        s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 20, 2), "alarm:fixed_time:20:00", at(today, 20), zone, UserResult.Unsure)).ok()
        s.refreshOccurrences(RefreshOccurrencesCommand(id(), at(tomorrow, 23, 30), zone, true)).ok()
        val state = s.state()
        for (r in listOf(eight.recordId, twenty.recordId)) {
            val payloads = state.payloadsOf(r)
            assertTrue(payloads.size >= 2, "updated at least once")
            assertTrue(payloads.all { scheduleIdOfPayload(it) == sid }, "every revision keeps schedule_id")
        }
        assertTrue(s.pending(1000).filter { it.payload is SyncPayload.MedicationResult }.all { scheduleIdOfPayload(it.payload) == sid })
    }

    @Test
    fun aRemoteEventThatMovesARecordToAnotherScheduleIsAContractError() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val alarm = s.state().records.values.single { it.payload is SyncPayload.AlarmFixed }
        val moved = SyncEvent(
            "11111111-1111-4111-8111-000000000002", alarm.recordId, alarm.revision + 1, Operation.Upsert,
            WireTimestamp.parse("t", "2026-12-11T07:00:00+09:00"), SyncPayload.AlarmFixed("08:00", "Asia/Seoul", null),
        )
        assertEquals(ApplySyncResult.ContractError("record_schedule_change"), s.applyRemote(moved))
    }

    // ---- notification button over a time slot (§5.3, AC-08, Q2, audit F8/F9) --------------------------------------

    @Test
    fun theSlotButtonRecordsEveryUnansweredDoseOfThatTimeAndNeverOverwritesAnAppAnswer() = runTest {
        val s = store()
        repeat(3) { s.save(listOf(fixed(8))).ok() }
        val (a, b, c) = s.snap().schedules
        val aToday = s.snap().occurrencesOf(a).single { local(it.scheduledAt).date == today }
        s.recordResult(RecordResultCommand(id(), s.snap().generation, at(today, 8, 1), aToday.recordId, UserResult.Skipped)).ok()
        val generation = s.snap().generation
        val pendingBefore = s.pending(1000).size

        val r = s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 8, 3), "alarm:fixed_time:08:00", at(today, 8), zone, UserResult.Taken)).ok()
        val snap = s.snap()
        assertEquals(generation + 1, snap.generation, "one transition")
        assertEquals(2, r.changedRecordIds.size)
        val written = s.pending(1000).drop(pendingBefore)
        assertEquals(2, written.size, "one event per schedule")
        assertEquals(2, written.map { it.eventId }.toSet().size, "event ids differ")
        assertEquals(UserResult.Skipped, snap.occurrences.single { it.recordId == aToday.recordId }.userResult, "the app answer stays")
        for (sch in listOf(b, c)) {
            val dose = snap.occurrencesOf(sch).single { local(it.scheduledAt).date == today }
            assertEquals(SystemStatus.Responded, dose.systemStatus)
            assertEquals(UserResult.Taken, dose.userResult)
        }
        // pressed again: everything is answered, nothing is written
        val again = s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 8, 4), "alarm:fixed_time:08:00", at(today, 8), zone, UserResult.Unsure)).ok()
        assertTrue(again.changedRecordIds.isEmpty())
        assertEquals(snap, s.snap())
    }

    @Test
    fun theSlotButtonCreatesTheDoseOfEachRunningScheduleWhenTheAppWasNotOpened() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(8), fixed(20))).ok()
        val day = LocalDate(2026, 12, 14)
        val r = s.recordAlarmResult(RecordAlarmResultCommand(id(), at(day, 8, 10), "alarm:fixed_time:08:00", at(day, 8), zone, UserResult.Taken)).ok()
        assertEquals(2, r.changedRecordIds.size)
        val created = s.snap().occurrences.filter { local(it.scheduledAt).date == day }
        assertEquals(s.snap().schedules.map { it.id }.toSet(), created.map { it.scheduleId }.toSet())
        assertTrue(created.all { it.userResult == UserResult.Taken && it.alarmRecordId != null })
        // the next refresh does not add a second 08:00 dose to either schedule
        s.refreshOccurrences(RefreshOccurrencesCommand(id(), at(day, 9), zone, true)).ok()
        assertEquals(2, s.snap().occurrences.count { local(it.scheduledAt).date == day && local(it.scheduledAt).hour == 8 })
    }

    @Test
    fun aButtonPressedAfterItsScheduleWasDeletedIsRecordedOnTheStoredDose() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val one = s.snap().schedules.single()
        val dose = s.snap().occurrences.single { local(it.scheduledAt).date == today }
        // the 08:00 notification is on the lock screen; the schedule is deleted at 08:05 (the past dose stays)
        s.deleteSchedule(DeleteScheduleCommand(id(), s.snap().generation, at(today, 8, 5), one.id)).ok()
        assertTrue(s.snap().schedules.isEmpty())
        val r = s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 8, 6), "alarm:fixed_time:08:00", at(today, 8), zone, UserResult.Taken)).ok()
        assertEquals(listOf(dose.recordId), r.changedRecordIds)
        val stored = s.snap().occurrences.single { it.recordId == dose.recordId }
        assertEquals(UserResult.Taken, stored.userResult)
        assertEquals(one.id, stored.scheduleId, "still the deleted schedule's dose (shown as 지운 일정)")
        assertTrue(s.snap().occurrences.none { local(it.scheduledAt).date == today && it.recordId != dose.recordId }, "no new dose is created")
    }

    @Test
    fun aScheduleAddedAfterTheNotificationFiredIsNotRecordedByItsButton() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        // the 08:00 notification fired for schedule 1 only; at 08:10 schedule 2 is added with an 08:00 alarm from today
        s.save(listOf(fixed(8)), now = at(today, 8, 10)).ok()
        val two = s.snap().schedule(2)
        val before = s.snap().occurrencesOf(two).filter { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 8 }
        s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 8, 20), "alarm:fixed_time:08:00", at(today, 8), zone, UserResult.Taken))
        val one = s.snap().schedule(1)
        assertEquals(UserResult.Taken, s.snap().occurrencesOf(one).single { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 8 }.userResult)
        val after = s.snap().occurrencesOf(two).filter { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 8 }
        assertEquals(before, after, "schedule 2 was never notified about this dose, so it gets no Responded dose")
        assertTrue(after.none { it.systemStatus == SystemStatus.Responded })
    }

    // The occurrences are stored for today and tomorrow only, so a notification three days on has no stored dose to match.
    private val fireDay = LocalDate(2026, 12, 14)

    private fun CareSnapshot.dosesOn(s: ScheduleView, date: LocalDate, hour: Int) =
        occurrencesOf(s).filter { local(it.scheduledAt).date == date && local(it.scheduledAt).hour == hour }

    @Test
    fun aScheduleEditedAfterTheNotificationFiredStillRecordsItsButtonAnswer() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(8)), period = MedicationPeriod(today, today.plus(10, DateTimeUnit.DAY))).ok()
        // the 08:00 notification fired on fireDay for both; at 08:10 schedule 2's end date is changed
        s.save(listOf(fixed(8)), schedule = s.snap().schedule(2).id, period = MedicationPeriod(today, today.plus(20, DateTimeUnit.DAY)), now = at(fireDay, 8, 10)).ok()
        assertTrue(s.snap().dosesOn(s.snap().schedule(2), fireDay, 8).isEmpty(), "no stored dose to match")
        s.recordAlarmResult(RecordAlarmResultCommand(id(), at(fireDay, 8, 20), "alarm:fixed_time:08:00", at(fireDay, 8), zone, UserResult.Taken)).ok()
        assertEquals(UserResult.Taken, s.snap().dosesOn(s.snap().schedule(2), fireDay, 8).single().userResult)
        assertEquals(UserResult.Taken, s.snap().dosesOn(s.snap().schedule(1), fireDay, 8).single().userResult)
    }

    @Test
    fun aScheduleCreatedAfterTheNotificationFiredIsNotRecordedEvenOnADayWithoutStoredDoses() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(8)), now = at(fireDay, 8, 10)).ok()
        s.recordAlarmResult(RecordAlarmResultCommand(id(), at(fireDay, 8, 20), "alarm:fixed_time:08:00", at(fireDay, 8), zone, UserResult.Taken)).ok()
        assertTrue(s.snap().dosesOn(s.snap().schedule(1), fireDay, 8).single().userResult == UserResult.Taken)
        assertTrue(s.snap().dosesOn(s.snap().schedule(2), fireDay, 8).isEmpty())
    }

    @Test
    fun anAlarmMovedIntoTheSlotAfterTheNotificationFiredIsNotRecorded() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        s.save(listOf(fixed(9))).ok()
        // at 08:10 schedule 2's alarm moves from 09:00 to 08:00; the 08:00 notification never covered it
        s.save(listOf(fixed(8)), schedule = s.snap().schedule(2).id, now = at(fireDay, 8, 10)).ok()
        s.recordAlarmResult(RecordAlarmResultCommand(id(), at(fireDay, 8, 20), "alarm:fixed_time:08:00", at(fireDay, 8), zone, UserResult.Taken)).ok()
        assertEquals(UserResult.Taken, s.snap().dosesOn(s.snap().schedule(1), fireDay, 8).single().userResult)
        assertTrue(s.snap().dosesOn(s.snap().schedule(2), fireDay, 8).isEmpty())
    }

    @Test
    fun aSlotWithoutAnyScheduleIsRejected() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val r = s.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 21), "alarm:fixed_time:21:00", at(today, 21), zone, UserResult.Taken))
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "alarm_not_found"), r)
    }

    // ---- restore and merge (AC-13, §4.5, Q3, audit F5/F10) ---------------------------------------------------------

    private suspend fun serverCopy(s: InMemoryCareStore): List<SyncEvent> =
        s.pending(1000).groupBy { it.recordId }.values.map { e -> e.maxBy { it.revision } }.filter { it.operation == Operation.Upsert }

    @Test
    fun twoSchedulesAtTheSameTimeRestoreWithTheirOwnResults() = runTest {
        val source = store()
        source.save(listOf(fixed(8))).ok()
        source.save(listOf(fixed(8), fixed(20)), period = MedicationPeriod(today, LocalDate(2026, 12, 20))).ok()
        val (one, two) = source.snap().schedules
        val oneDose = source.snap().occurrencesOf(one).single { local(it.scheduledAt).date == today }
        val twoDose = source.snap().occurrencesOf(two).single { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 8 }
        source.recordResult(RecordResultCommand(id(), source.snap().generation, at(today, 8, 1), oneDose.recordId, UserResult.Taken)).ok()
        source.recordResult(RecordResultCommand(id(), source.snap().generation, at(today, 8, 2), twoDose.recordId, UserResult.Skipped)).ok()
        val want = source.snap()

        val fresh = store()
        assertEquals(serverCopy(source).size, fresh.restoreSnapshot(serverCopy(source), emptyMap()))
        val got = fresh.snap()
        assertEquals(want.schedules, got.schedules, "same names, periods and alarms")
        assertEquals(want.occurrences.map { Triple(it.recordId, it.scheduleId, it.userResult) }, got.occurrences.map { Triple(it.recordId, it.scheduleId, it.userResult) })
        // the same-time results are linked to their own schedule's alarm, never the other's
        val alarmOf = got.schedules.associate { s -> s.id to s.alarms.map { it.recordId }.toSet() }
        for (o in got.occurrences) assertTrue(o.alarmRecordId in alarmOf.getValue(o.scheduleId), "linked within its schedule")
        // and a refresh does not create the restored doses again
        fresh.refreshOccurrences(RefreshOccurrencesCommand(id(), at(today, 9), zone, true)).ok()
        assertEquals(want.occurrences.size, fresh.snap().occurrences.size)
    }

    @Test
    fun mergeKeepsTheDevicesSchedulesAndShowsTheServersAnsweredDosesAsADeletedSchedule() = runTest {
        val server = store()
        server.save(listOf(fixed(8))).ok()
        val serverSchedule = server.snap().schedules.single()
        val dose = server.snap().occurrences.single { local(it.scheduledAt).date == today }
        server.recordResult(RecordResultCommand(id(), server.snap().generation, at(today, 8, 1), dose.recordId, UserResult.Taken)).ok()
        val records = serverCopy(server)

        val device = store()
        op = 500 // another device, other operation ids
        device.save(listOf(fixed(8))).ok()
        val own = device.snap().schedules.single()
        device.mergeSnapshot(records, emptyMap(), at(today, 9))
        val snap = device.snap()
        assertEquals(listOf(own.id), snap.schedules.map { it.id }, "the device's schedule wins (Q3); no 일정 1·일정 2 at the same time")
        val restored = snap.occurrences.single { it.recordId == dose.recordId }
        assertEquals(serverSchedule.id, restored.scheduleId)
        assertNull(restored.alarmRecordId, "not linked to the device's alarm at the same time")
        val tombstoned = device.pending(1000).filter { it.operation == Operation.DeleteTombstone }.map { it.recordId }.toSet()
        val serverScheduleRecords = records.filter { it.payload !is SyncPayload.MedicationResult }.map { it.recordId }.toSet()
        assertTrue(tombstoned.containsAll(serverScheduleRecords), "the server's schedule records are tombstoned")
    }

    @Test
    fun alarmsOfAScheduleWithoutAPeriodAreNotASchedule() = runTest {
        val sid = "5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10"
        val orphan = SyncEvent(
            "11111111-1111-4111-8111-000000000003", "22222222-2222-4222-8222-000000000003", 1, Operation.Upsert,
            WireTimestamp.parse("t", "2026-12-11T06:00:00+09:00"), SyncPayload.AlarmFixed("08:00", "Asia/Seoul", sid),
        )
        val s = store()
        assertEquals(1, s.restoreSnapshot(listOf(orphan), emptyMap()))
        assertTrue(s.snap().schedules.isEmpty(), "never listed, never planned")
        s.refreshOccurrences(RefreshOccurrencesCommand(id(), at(today, 6), zone, true)).ok()
        assertTrue(s.snap().occurrences.isEmpty(), "no dose is created for it")
    }

    @Test
    fun twoSchedulesWithTheSameNumberAreBothListedInIdOrder() = runTest {
        fun period(n: Int, sid: String, no: Int) = SyncEvent(
            "11111111-1111-4111-8111-00000000000$n", "22222222-2222-4222-8222-00000000000$n", 1, Operation.Upsert,
            WireTimestamp.parse("t", "2026-12-11T06:00:00+09:00"), SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", sid, no),
        )
        val a = "bbbbbbbb-7b3f-4c9a-8e21-0f6d4b8a9c10"
        val b = "aaaaaaaa-7b3f-4c9a-8e21-0f6d4b8a9c10"
        val s = store()
        s.restoreSnapshot(listOf(period(1, a, 2), period(2, b, 2)), emptyMap())
        assertEquals(listOf(ScheduleId.Id(b), ScheduleId.Id(a)), s.snap().schedules.map { it.id })
        assertEquals(listOf(2, 2), s.snap().schedules.map { it.no })
    }

    // ---- local store invariants (§4.2, audit F3) -------------------------------------------------------------------

    @Test
    fun theStoreRejectsAStateWhoseKeysOrHistoryDisagreeWithTheScheduleId() = runTest {
        val s = store()
        s.save(listOf(fixed(8))).ok()
        val good = s.state()
        carefull.data.sql.SqlStateCodec.validate(good)
        val alarm = good.records.values.single { it.payload is SyncPayload.AlarmFixed }
        val badKey = good.copy(records = good.records + (alarm.recordId to alarm.copy(logicalKey = "alarm:fixed_time:08:00")))
        assertFailsWith<carefull.data.sql.SqlStoreException> { carefull.data.sql.SqlStateCodec.validate(badKey) }
        val moved = alarm.copy(payload = SyncPayload.AlarmFixed("08:00", "Asia/Seoul", null))
        assertFailsWith<carefull.data.sql.SqlStoreException> {
            carefull.data.sql.SqlStateCodec.validate(good.copy(records = good.records + (alarm.recordId to moved.copy(logicalKey = "alarm:fixed_time:08:00"))))
        }
        val dose = good.records.values.first { it.payload is SyncPayload.MedicationResult }
        val otherLink = dose.copy(meta = dose.meta!!.copy(alarmKey = "alarm:fixed_time:08:00"))
        assertFailsWith<carefull.data.sql.SqlStoreException> { carefull.data.sql.SqlStateCodec.validate(good.copy(records = good.records + (dose.recordId to otherLink))) }
    }

    private suspend fun InMemoryCareStore.state(): CareState = committedState()
}
