package carefull.feature.medication.alarm

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.SaveScheduleCommand
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class MedicationAlarmTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 2)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val after30 = MealSlot.entries.map { AlarmSetting.Relative(AlarmType.AfterMeal, it, 30) }
    private fun isFollowUp(p: PlannedNotification) = Regex("\\.f[0-9]+$").containsMatchIn(p.id)
    private fun base(plan: List<PlannedNotification>) = plan.filterNot(::isFollowUp)
    private var op = 0
    private fun id() = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    private fun at(date: LocalDate, h: Int, m: Int = 0): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)

    private suspend fun stored(period: MedicationPeriod, now: Instant = at(today, 10), alarms: List<AlarmSetting> = after30): InMemoryCareStore {
        val store = InMemoryCareStore()
        store.saveSchedule(SaveScheduleCommand(id(), 0, now, today, zone, meals, alarms, period))
        return store
    }

    @Test
    fun openEndedPeriodGetsOneDailyRequestPerAlarmWithGenericText() = runTest {
        val plan = base(NotificationPlanner.plan(stored(MedicationPeriod(today, null)).observeSnapshot().first(), at(today, 10), zone))
        assertEquals(
            listOf(LocalTime(8, 30), LocalTime(13, 0), LocalTime(19, 0)),
            plan.map { (it.trigger as NotificationTrigger.Daily).time }.sorted(),
        )
        assertEquals(setOf("alarm:fixed_time:08:30", "alarm:fixed_time:13:00", "alarm:fixed_time:19:00").map { "carefull.alarm.$it" }.toSet(), plan.map { it.id }.toSet())
        assertTrue(plan.all { it.body == "약 드실 시간이에요" && it.alarmKey != null })
    }

    @Test
    fun shortPeriodUsesOneRequestPerDayAndNothingAfterTheEnd() = runTest {
        val end = LocalDate(2026, 12, 4)
        val plan = NotificationPlanner.plan(stored(MedicationPeriod(today, end)).observeSnapshot().first(), at(today, 10), zone)
        val doses = base(plan).filter { it.alarmKey != null }
        // today 13:00, 19:00 + 3 on the 3rd + 3 on the 4th; 08:30 today already passed
        assertEquals(8, doses.size)
        assertTrue(doses.all { (it.trigger as NotificationTrigger.Once).at.date <= end })
        val ending = plan.single { it.id.startsWith(NotificationPlanner.PERIOD_ENDING_ID) } // a schedule of its own: "<id>.<schedule_id>"
        assertEquals(LocalDateTime(2026, 12, 3, 19, 0), (ending.trigger as NotificationTrigger.Once).at)
        assertEquals("복약 기간이 내일 끝나요", ending.body)
        assertEquals("alarm:fixed_time:13:00", NotificationPlanner.alarmKeyOf(doses.first { it.id.contains("13:00") }.id))
    }

    @Test
    fun longPeriodIsDailyPlusTheEndingReminderAndEndedPeriodHasNothing() = runTest {
        val end = LocalDate(2026, 12, 31)
        val snap = stored(MedicationPeriod(today, end)).observeSnapshot().first()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        assertEquals(3, plan.count { it.trigger is NotificationTrigger.Daily })
        assertEquals(LocalDateTime(2026, 12, 30, 19, 0), (plan.single { it.alarmKey == null }.trigger as NotificationTrigger.Once).at)
        assertEquals(emptyList(), NotificationPlanner.plan(snap, at(LocalDate(2027, 1, 1), 9), zone), "past the end: every request is removed")
    }

    @Test
    fun futureStartGetsOneShotsForItsFirstDays() = runTest {
        val start = LocalDate(2026, 12, 10)
        val snap = stored(MedicationPeriod(start, null)).observeSnapshot().first()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        assertTrue(plan.none { it.trigger is NotificationTrigger.Daily }, "a daily request would ring before the start")
        assertEquals(NotificationPlanner.ONCE_BUDGET, plan.size)
        assertEquals(start, plan.minOf { (it.trigger as NotificationTrigger.Once).at.date })
    }

    @Test
    fun beforeMealAcrossMidnightWrapsTheTimeOfDay() {
        val t = NotificationPlanner.timeOfDay(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 30), mapOf(MealSlot.Breakfast to LocalTime(0, 10)))
        assertEquals(LocalTime(23, 40), t)
    }

    private class FakeNotifier(var permission: NotificationPermission) : MedicationNotifier {
        var asked = 0
        var plan: List<PlannedNotification> = emptyList()
        override suspend fun permission() = permission
        override suspend fun requestPermission(): NotificationPermission {
            asked++
            if (permission == NotificationPermission.NotDetermined) permission = NotificationPermission.Denied
            return permission
        }
        var removed: List<AnsweredDose> = emptyList()
        override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan }
        override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) { removed = answered }
        override fun openSettings() = Unit
    }

    @Test
    fun deniedPermissionAfterSaveMarksTodaysDosesFailedAndStillSchedules() = runTest {
        val store = stored(MedicationPeriod(today, null))
        val notifier = FakeNotifier(NotificationPermission.NotDetermined)
        val clock = FixedAppClock(at(today, 10, 1))
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, clock, { id() }, zone)
        assertEquals(NotificationPermission.Denied, coordinator.afterSave())
        assertEquals(1, notifier.asked)
        val s = store.observeSnapshot().first()
        assertEquals(listOf(SystemStatus.NotificationFailed, SystemStatus.NotificationFailed), s.occurrences.take(2).map { it.systemStatus })
        assertEquals(3, base(notifier.plan).size)
        coordinator.sync()
        assertEquals(1, notifier.asked, "app start never shows the system prompt")
    }

    @Test
    fun notificationActionRecordsAndReschedules() = runTest {
        val store = stored(MedicationPeriod(today, null))
        val notifier = FakeNotifier(NotificationPermission.Granted)
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(today, 13, 3)), { id() }, zone)
        coordinator.onNotificationAction("alarm:fixed_time:13:00", at(today, 13, 0), UserResult.Taken)
        val lunch = store.observeSnapshot().first().occurrences.first()
        assertEquals(SystemStatus.Responded, lunch.systemStatus)
        assertEquals(UserResult.Taken, lunch.userResult)
        assertEquals(3, base(notifier.plan).size)
        // the answered lunch dose has no follow-ups left; the evening dose keeps its own
        assertTrue(notifier.plan.none { isFollowUp(it) && it.alarmKey == "alarm:fixed_time:13:00" && (it.trigger as NotificationTrigger.Once).at.date == today })
        assertTrue(notifier.plan.any { isFollowUp(it) && it.alarmKey == "alarm:fixed_time:19:00" })
        assertEquals(listOf(AnsweredDose("alarm:fixed_time:13:00", at(today, 13, 0))), notifier.removed)
    }

    @Test
    fun anUnansweredDoseIsRemindedEveryTenMinutesFiveTimes() = runTest {
        val snap = stored(MedicationPeriod(today, null)).observeSnapshot().first()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        val lunch = plan.filter { isFollowUp(it) && it.alarmKey == "alarm:fixed_time:13:00" && (it.trigger as NotificationTrigger.Once).at.date == today }
            .map { (it.trigger as NotificationTrigger.Once).at }.sorted()
        assertEquals(5, lunch.size)
        assertEquals(listOf(10, 20, 30, 40, 50), lunch.map { it.minute })
        assertTrue(plan.size <= NotificationPlanner.PENDING_BUDGET + 1, "iOS keeps 64 pending requests, plan has ${plan.size}")
        assertTrue(plan.all { it.alarmKey == null || it.body == "약 드실 시간이에요" || it.body == NotificationPlanner.FOLLOW_UP_BODY })
    }

    @Test
    fun followUpsNeverOutliveTheEndOfThePeriodOrPassedTimes() = runTest {
        val end = today
        val snap = stored(MedicationPeriod(today, end)).observeSnapshot().first()
        val plan = NotificationPlanner.plan(snap, at(today, 13, 5), zone)
        assertTrue(plan.filter(::isFollowUp).all { (it.trigger as NotificationTrigger.Once).at.date <= end })
        assertTrue(plan.filter(::isFollowUp).all { (it.trigger as NotificationTrigger.Once).at.toInstant(zone) > at(today, 13, 5) })
    }

    @Test
    fun noFollowUpsForAPastDoseThatHasNoCardToAnswer() = runTest {
        // saved at 10:00: the 08:30 dose of today was never created (already past), so it cannot be answered in the app
        val snap = stored(MedicationPeriod(today, null)).observeSnapshot().first()
        val plan = NotificationPlanner.plan(snap, at(today, 8, 40), zone)
        assertTrue(
            plan.none { isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:30" && (it.trigger as NotificationTrigger.Once).at.date == today },
            "no reminder may ring for a dose the screen cannot show",
        )
    }

    @Test
    fun followUpRequestIdsMapBackToTheirAlarm() {
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00.2026-12-02.f3"))
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00.2026-12-02"))
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00"))
    }
}
