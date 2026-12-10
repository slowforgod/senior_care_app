package carefull.checkin

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.SaveScheduleCommand
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.NotificationPlanner
import carefull.feature.medication.alarm.NotificationTrigger
import carefull.feature.medication.alarm.PlannedNotification
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class CheckinPlannerTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 8)
    private fun at(h: Int, m: Int = 0): Instant = LocalDateTime(today.year, today.month, today.day, h, m).toInstant(zone)

    @Test
    fun defaultsAreEightAndNineAndBothOnlyWhenConsented() {
        val on = CheckinSettings.defaults(true)
        assertEquals(LocalTime(8, 0), on.morning.time)
        assertEquals(LocalTime(21, 0), on.night.time)
        assertTrue(on.morning.enabled && on.night.enabled)
        val off = CheckinSettings.defaults(false)
        assertFalse(off.morning.enabled || off.night.enabled)
        assertEquals(on.morning.time, off.morning.time)
        // nothing saved (or a damaged row) means nothing is scheduled: only the consented app writes the defaults
        assertEquals(CheckinSettings.defaults(false), CheckinSettings.fromStore(null))
        val broken = CheckinSettings(CheckinSlotSetting(true, LocalTime(22, 0)), CheckinSlotSetting(true, LocalTime(21, 0)))
        assertEquals(CheckinSettings.defaults(false), CheckinSettings.fromStore(broken))
    }

    @Test
    fun planHasOneDailyRepeatingRequestPerEnabledSlotWithGenericText() {
        val plan = CheckinPlanner.plan(CheckinSettings.defaults(true))
        assertEquals(listOf("carefull.checkin.morning", "carefull.checkin.night"), plan.map { it.id })
        assertEquals(listOf(LocalTime(8, 0), LocalTime(21, 0)), plan.map { (it.trigger as NotificationTrigger.Daily).time })
        assertEquals("좋은 아침이에요. 오늘 몸은 어떠세요?", plan[0].body)
        assertEquals("오늘 하루 몸은 어떠셨어요?", plan[1].body)
        assertTrue(plan.all { it.id.startsWith(NotificationPlanner.PREFIX) && it.alarmKeys.isEmpty() && it.category == CheckinPlanner.CATEGORY })
        assertTrue(plan.none { it.trigger is NotificationTrigger.Once }, "no re-reminder, no one-shots")
    }

    @Test
    fun aDisabledSlotHasNoRequestAndATimeChangeMovesIt() {
        val s = CheckinSettings.defaults(true)
            .with(CheckinSlot.NIGHT, CheckinSlotSetting(false, LocalTime(21, 0)))
            .with(CheckinSlot.MORNING, CheckinSlotSetting(true, LocalTime(7, 30)))
        val plan = CheckinPlanner.plan(s)
        assertEquals(listOf("carefull.checkin.morning"), plan.map { it.id })
        assertEquals(LocalTime(7, 30), (plan.single().trigger as NotificationTrigger.Daily).time)
        assertEquals(emptyList(), CheckinPlanner.plan(CheckinSettings.defaults(false)))
    }

    @Test
    fun morningMustBeBeforeNightAndNotBeforeFour() {
        fun s(m: LocalTime, n: LocalTime) = CheckinSettings(CheckinSlotSetting(true, m), CheckinSlotSetting(true, n))
        assertTrue(s(LocalTime(8, 0), LocalTime(21, 0)).valid())
        assertFalse(s(LocalTime(21, 0), LocalTime(21, 0)).valid())
        assertFalse(s(LocalTime(22, 0), LocalTime(21, 0)).valid())
        assertFalse(s(LocalTime(3, 55), LocalTime(21, 0)).valid(), "the night window ends at 04:00")
        assertTrue(s(LocalTime(4, 0), LocalTime(4, 1)).valid())
    }

    @Test
    fun notificationIdsMapBackToTheirSlot() {
        assertEquals(CheckinSlot.MORNING, CheckinSlot.fromNotificationId("carefull.checkin.morning"))
        assertEquals(CheckinSlot.NIGHT, CheckinSlot.fromNotificationId("carefull.checkin.night"))
        assertNull(CheckinSlot.fromNotificationId("carefull.alarm.alarm:after_meal:lunch"))
        assertNull(CheckinSlot.fromNotificationId("carefull.checkin.noon"))
        assertNull(NotificationPlanner.alarmKeyOf("carefull.checkin.morning"), "a check-in is never recorded as a dose")
    }

    // ---- merged with the dose plan ---------------------------------------------------------------------------------

    private class FakeNotifier : MedicationNotifier {
        var plan: List<PlannedNotification> = emptyList()
        var replaced = 0
        val removedDelivered = mutableListOf<String>()
        override suspend fun removeDeliveredWithPrefix(prefix: String) { removedDelivered += prefix }
        override suspend fun permission() = NotificationPermission.Granted
        override suspend fun requestPermission() = NotificationPermission.Granted
        override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan; replaced++ }
        override fun openSettings() = Unit
    }

    private var op = 0
    private fun id() = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')

    private suspend fun storeWithDoses(): InMemoryCareStore {
        val store = InMemoryCareStore()
        val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
        val alarms = MealSlot.entries.filter { it != MealSlot.Bedtime }.map { AlarmSetting.Relative(AlarmType.AfterMeal, it, 30) }
        store.saveSchedule(SaveScheduleCommand(id(), 0, at(10), today, zone, meals, alarms, MedicationPeriod(today, null)))
        return store
    }

    /** Number of dose requests (main alarms plus their follow-ups) the planner makes for [storeWithDoses] at [now]. */
    private suspend fun doseRequestCount(now: Instant): Int {
        val store = storeWithDoses()
        val plain = FakeNotifier()
        MedicationAlarmCoordinator(store, store, plain, FixedAppClock(now), { id() }, zone).sync()
        return plain.plan.size
    }

    @Test
    fun checkinsAndDosesGoIntoOnePlanSoNeitherErasesTheOther() = runTest {
        val store = storeWithDoses()
        val notifier = FakeNotifier()
        val settings = CheckinSettings.defaults(true)
        val c = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(10, 1)), { id() }, zone, checkin = { settings })
        c.sync()
        val doses = doseRequestCount(at(10, 1))
        assertTrue(doses >= 3, "the dose alarms (and their follow-ups) are planned")
        assertEquals(doses, notifier.plan.count { it.alarmKeys.isNotEmpty() }, "the dose requests are unchanged by the check-ins")
        assertEquals(setOf("carefull.checkin.morning", "carefull.checkin.night"), notifier.plan.filter { it.alarmKeys.isEmpty() }.map { it.id }.toSet())
        // a dose answer rebuilds the whole plan: the check-ins are still in it
        c.onNotificationAction(listOf("alarm:after_meal:lunch"), at(13, 0), UserResult.Taken)
        assertEquals(setOf("carefull.checkin.morning", "carefull.checkin.night"), notifier.plan.filter { it.alarmKeys.isEmpty() }.map { it.id }.toSet())
        assertEquals(notifier.plan.map { it.id }.toSet().size, notifier.plan.size, "ids are unique")
    }

    @Test
    fun removeCheckinsKeepsTheDoseRequestsAndClearsDeliveredCheckins() = runTest {
        val store = storeWithDoses()
        val notifier = FakeNotifier()
        val c = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(10, 1)), { id() }, zone, checkin = { CheckinSettings.defaults(true) })
        c.sync()
        val doses = doseRequestCount(at(10, 1))
        assertEquals(doses + 2, notifier.plan.size)
        c.removeCheckins()
        assertEquals(doses, notifier.plan.size)
        assertTrue(notifier.plan.all { it.alarmKeys.isNotEmpty() })
        assertEquals(listOf(CheckinPlanner.ID_PREFIX), notifier.removedDelivered)
    }

    @Test
    fun withoutDosesTheCheckinsAreStillScheduledAndWithoutCheckinsDosesAreUnchanged() = runTest {
        val empty = InMemoryCareStore()
        val notifier = FakeNotifier()
        MedicationAlarmCoordinator(empty, empty, notifier, FixedAppClock(at(10)), { id() }, zone, checkin = { CheckinSettings.defaults(true) }).sync()
        assertEquals(2, notifier.plan.size)

        val store = storeWithDoses()
        val plain = FakeNotifier()
        MedicationAlarmCoordinator(store, store, plain, FixedAppClock(at(10)), { id() }, zone).sync()
        assertEquals(doseRequestCount(at(10)), plain.plan.size)
        assertTrue(plain.plan.all { it.category == null }, "dose requests keep no explicit category")
    }

    @Test
    fun aFailingSettingsReadDoesNotBreakTheDosePlan() = runTest {
        val store = storeWithDoses()
        val notifier = FakeNotifier()
        MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(10)), { id() }, zone, checkin = { throw IllegalStateException("x") }).sync()
        assertEquals(doseRequestCount(at(10)), notifier.plan.size)
    }

    @Test
    fun enablingACheckinAsksForPermissionOnceAndSchedulesIt() = runTest {
        val store = InMemoryCareStore()
        val asked = intArrayOf(0)
        val notifier = object : MedicationNotifier {
            var plan: List<PlannedNotification> = emptyList()
            override suspend fun permission() = NotificationPermission.NotDetermined
            override suspend fun requestPermission(): NotificationPermission { asked[0]++; return NotificationPermission.Granted }
            override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan }
            override fun openSettings() = Unit
        }
        val c = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(10)), { id() }, zone, checkin = { CheckinSettings.defaults(true) })
        c.sync()
        assertEquals(0, asked[0], "app start never shows the system prompt")
        assertEquals(NotificationPermission.Granted, c.afterCheckinChange())
        assertEquals(1, asked[0])
        assertEquals(2, notifier.plan.size)
    }
}
