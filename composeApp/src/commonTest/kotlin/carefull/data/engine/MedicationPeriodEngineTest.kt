package carefull.data.engine

import carefull.domain.care.allAlarms
import carefull.domain.care.firstPeriod
import carefull.contract.AlarmType
import carefull.contract.ContractException
import carefull.contract.MealSlot
import carefull.contract.SyncPayload
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DomainValidationException
import carefull.domain.care.CareSnapshot
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordAlarmResultCommand
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RefreshOccurrencesCommand
import carefull.domain.care.SaveScheduleCommand
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Medication period (2026-12-02): daily alarms inside a period, today+tomorrow materialization, maintenance. */
@OptIn(ExperimentalTime::class)
class MedicationPeriodEngineTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 2)
    private val tomorrow = LocalDate(2026, 12, 3)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val after30 = MealSlot.entries.map { AlarmSetting.Relative(AlarmType.AfterMeal, it, 30) }
    private var op = 0

    private fun id(): String = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    private fun at(date: LocalDate, h: Int, m: Int = 0): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)
    private fun local(i: Instant) = i.toLocalDateTime(zone)
    private fun times(s: CareSnapshot) = s.occurrences.map { local(it.scheduledAt).let { t -> "${t.date.day}일 ${t.hour}:${t.minute.toString().padStart(2, '0')}" } }

    private suspend fun InMemoryCareStore.snap() = observeSnapshot().first()

    private suspend fun InMemoryCareStore.save(
        now: Instant,
        period: MedicationPeriod?,
        alarms: List<AlarmSetting> = after30,
        mealTimes: Map<MealSlot, LocalTime> = meals,
        // one schedule edited again and again (multi-schedule: a save without a schedule id would add another one)
    ): MutationResult = saveSchedule(
        SaveScheduleCommand(id(), snap().generation, now, local(now).date, zone, mealTimes, alarms, period, snap().schedules.firstOrNull()?.id),
    )

    private suspend fun InMemoryCareStore.refresh(now: Instant, allowed: Boolean? = true) =
        refreshOccurrences(RefreshOccurrencesCommand(id(), now, zone, allowed))

    @Test
    fun savingAPeriodPlansTheRestOfTodayAndTomorrowAndStoresThePeriod() = runTest {
        val store = InMemoryCareStore()
        assertIs<MutationResult.Success>(store.save(at(today, 10), MedicationPeriod(today, LocalDate(2026, 12, 15))))
        val s = store.snap()
        assertEquals(MedicationPeriod(today, LocalDate(2026, 12, 15)), s.firstPeriod)
        // 08:30 today is already past at 10:00: an alarm set now never creates a dose it could not have announced.
        assertEquals(listOf("2일 13:00", "2일 19:00", "3일 8:30", "3일 13:00", "3일 19:00"), times(s))
        assertTrue(s.occurrences.all { it.systemStatus == SystemStatus.Scheduled })
    }

    @Test
    fun nothingIsPlannedOutsideThePeriod() = runTest {
        val endsToday = InMemoryCareStore()
        endsToday.save(at(today, 10), MedicationPeriod(today, today))
        assertEquals(listOf("2일 13:00", "2일 19:00"), times(endsToday.snap()))

        val startsLater = InMemoryCareStore()
        startsLater.save(at(today, 10), MedicationPeriod(LocalDate(2026, 12, 5), null))
        assertEquals(emptyList(), startsLater.snap().occurrences)
        startsLater.refresh(at(LocalDate(2026, 12, 4), 9))
        assertEquals(listOf("5일 8:30", "5일 13:00", "5일 19:00"), times(startsLater.snap()))
    }

    @Test
    fun refreshOnALaterDayMaterializesItAndMarksOldUnansweredDosesNoResponse() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        val first = store.snap().occurrences.first() // today 13:00
        store.recordResult(RecordResultCommand(id(), store.snap().generation, at(today, 13, 5), first.recordId, UserResult.Taken))

        assertIs<MutationResult.Success>(store.refresh(at(LocalDate(2026, 12, 4), 7)))
        val s = store.snap()
        val byTime = s.occurrences.associate { local(it.scheduledAt).let { t -> "${t.date.day}-${t.hour}" } to it }
        assertEquals(SystemStatus.Responded, byTime.getValue("2-13").systemStatus, "an answered dose is history")
        assertEquals(UserResult.Taken, byTime.getValue("2-13").userResult)
        assertEquals(SystemStatus.NoResponse, byTime.getValue("2-19").systemStatus)
        assertEquals(SystemStatus.NoResponse, byTime.getValue("3-19").systemStatus)
        // the 4th and 5th are created (the app was not opened on the 3rd: missed days are not back-filled)
        assertEquals(SystemStatus.Scheduled, byTime.getValue("4-8").systemStatus)
        assertEquals(SystemStatus.Scheduled, byTime.getValue("5-19").systemStatus)
        assertEquals(11, s.occurrences.size)
    }

    @Test
    fun noResponseOnlyAfterThreeHours() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        store.refresh(at(today, 15, 59))
        assertEquals(SystemStatus.Scheduled, store.snap().occurrences.first().systemStatus)
        store.refresh(at(today, 16, 0))
        assertEquals(SystemStatus.NoResponse, store.snap().occurrences.first().systemStatus)
    }

    @Test
    fun refreshIsIdempotentAndAddsNothingTwice() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        store.refresh(at(today, 11))
        val g = store.snap().generation
        val r = store.refresh(at(today, 11, 5))
        assertIs<MutationResult.Success>(r)
        assertEquals(emptyList(), r.receipt.changedRecordIds)
        assertEquals(g, store.snap().generation)
    }

    @Test
    fun changingMealsRecalculatesOnlyFutureUnansweredDoses() = runTest {
        val store = InMemoryCareStore()
        val period = MedicationPeriod(today, null)
        store.save(at(today, 10), period)
        val lunch = store.snap().occurrences.first()
        store.recordResult(RecordResultCommand(id(), store.snap().generation, at(today, 13, 1), lunch.recordId, UserResult.Skipped))
        store.save(at(today, 14), period, mealTimes = meals + (MealSlot.Dinner to LocalTime(19, 30)) + (MealSlot.Breakfast to LocalTime(7, 0)))
        assertEquals(listOf("2일 13:00", "2일 20:00", "3일 7:30", "3일 13:00", "3일 20:00"), times(store.snap()))
        assertEquals(UserResult.Skipped, store.snap().occurrences.first().userResult)
    }

    @Test
    fun switchingAlarmModeRemovesOldAlarmsAndTheirFutureDosesButKeepsAnsweredOnes() = runTest {
        val store = InMemoryCareStore()
        val period = MedicationPeriod(today, null)
        store.save(at(today, 10), period)
        val lunch = store.snap().occurrences.first()
        store.recordResult(RecordResultCommand(id(), store.snap().generation, at(today, 13, 1), lunch.recordId, UserResult.Taken))
        store.save(at(today, 14), period, alarms = listOf(AlarmSetting.Fixed(LocalTime(21, 0))))
        val s = store.snap()
        assertEquals(listOf(AlarmSetting.Fixed(LocalTime(21, 0))), s.allAlarms.map { it.setting }, "old meal alarms are removed")
        assertEquals(listOf("2일 13:00", "2일 21:00", "3일 21:00"), times(s))
        assertEquals(SystemStatus.Responded, s.occurrences.first().systemStatus)
    }

    @Test
    fun shorteningThePeriodRemovesFutureDosesOutsideIt() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        store.save(at(today, 11), MedicationPeriod(today, today))
        assertEquals(listOf("2일 13:00", "2일 19:00"), times(store.snap()))
        store.refresh(at(tomorrow, 9))
        assertEquals(listOf("2일 13:00", "2일 19:00"), times(store.snap()), "nothing is created after the end date")
    }

    @Test
    fun deniedNotificationsMarkTodaysDosesFailedAndAllowingRestoresFutureOnes() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        store.refresh(at(today, 10, 1), allowed = false)
        val denied = store.snap().occurrences.groupBy { local(it.scheduledAt).date }
        assertTrue(denied.getValue(today).all { it.systemStatus == SystemStatus.NotificationFailed })
        assertTrue(denied.getValue(tomorrow).all { it.systemStatus == SystemStatus.Scheduled })
        store.refresh(at(today, 14), allowed = true)
        val s = store.snap().occurrences.associate { local(it.scheduledAt).let { t -> "${t.date.day}-${t.hour}" } to it.systemStatus }
        assertEquals(SystemStatus.NotificationFailed, s.getValue("2-13"), "a dose that already passed without an alarm stays failed")
        assertEquals(SystemStatus.Scheduled, s.getValue("2-19"))
        store.refresh(at(today, 14, 1), allowed = null)
        assertEquals(SystemStatus.Scheduled, store.snap().occurrences[1].systemStatus, "unknown permission changes nothing")
    }

    @Test
    fun notificationActionRecordsTheMatchingDose() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        val key = CareEngine.alarmKey(after30[2]) // dinner, 19:00
        val r = store.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 19, 2), key, at(today, 19, 0), zone, UserResult.Taken))
        assertIs<MutationResult.Success>(r)
        val dinner = store.snap().occurrences.single { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 19 }
        assertEquals(SystemStatus.Responded, dinner.systemStatus)
        assertEquals(UserResult.Taken, dinner.userResult)
        assertEquals(dinner.recordId, r.receipt.changedRecordIds.single())
    }

    @Test
    fun notificationActionOnAnAnsweredDoseIsNotRecordedAgainNorOverwritten() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        val key = CareEngine.alarmKey(after30[2]) // dinner, 19:00
        fun dinner(s: CareSnapshot) = s.occurrences.single { local(it.scheduledAt).date == today && local(it.scheduledAt).hour == 19 }
        assertIs<MutationResult.Success>(store.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 19, 2), key, at(today, 19, 0), zone, UserResult.Unsure)))
        val first = store.snap()

        val same = store.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 19, 5), key, at(today, 19, 0), zone, UserResult.Unsure))
        assertIs<MutationResult.Success>(same)
        assertTrue(same.receipt.changedRecordIds.isEmpty(), "the same answer pressed again writes nothing")
        assertEquals(first, store.snap(), "the same answer pressed again leaves the stored state unchanged")

        // multi-schedule Q2 (현 2026-12-11): the shared button records only doses not answered yet; a different answer
        // is not an overwrite (a correction is made in the app, per dose)
        val other = store.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 19, 7), key, at(today, 19, 0), zone, UserResult.Taken))
        assertIs<MutationResult.Success>(other)
        assertTrue(other.receipt.changedRecordIds.isEmpty())
        assertEquals(UserResult.Unsure, dinner(store.snap()).userResult)
    }

    @Test
    fun notificationActionCreatesTheDoseWhenTheAppWasNotOpenedThatDay() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        val day4 = LocalDate(2026, 12, 4)
        val key = CareEngine.alarmKey(after30[0]) // breakfast 08:30
        val r = store.recordAlarmResult(RecordAlarmResultCommand(id(), at(day4, 8, 40), key, at(day4, 8, 30), zone, UserResult.Skipped))
        assertIs<MutationResult.Success>(r)
        val created = store.snap().occurrences.single { local(it.scheduledAt).date == day4 }
        assertEquals(at(day4, 8, 30), created.scheduledAt)
        assertEquals(UserResult.Skipped, created.userResult)
        // a later refresh does not create a second dose for the same alarm and day
        store.refresh(at(day4, 9))
        assertEquals(1, store.snap().occurrences.count { local(it.scheduledAt).date == day4 && local(it.scheduledAt).hour == 8 })
    }

    @Test
    fun notificationActionForAnUnknownAlarmIsRejected() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        val r = store.recordAlarmResult(RecordAlarmResultCommand(id(), at(today, 21), "alarm:fixed_time:21:00", at(today, 21), zone, UserResult.Taken))
        assertIs<MutationResult.Rejected>(r)
    }

    @Test
    fun periodWithoutEndStillRejectsAnEndBeforeTheStart() {
        assertFailsWith<DomainValidationException> { MedicationPeriod(today, LocalDate(2026, 12, 1)) }
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-02", "2026-12-01", "Asia/Seoul") }
        assertTrue(today in MedicationPeriod(today, today))
        assertTrue(LocalDate(2030, 1, 1) in MedicationPeriod(today, null))
    }

    @Test
    fun deleteAllRemovesThePeriod() = runTest {
        val store = InMemoryCareStore()
        store.save(at(today, 10), MedicationPeriod(today, null))
        store.deleteAll(carefull.domain.care.DeleteAllCommand(id(), store.snap().generation, at(today, 11)))
        assertNull(store.snap().firstPeriod)
        assertEquals(emptyList(), store.snap().occurrences)
        store.refresh(at(tomorrow, 9))
        assertEquals(emptyList(), store.snap().occurrences)
    }
}
