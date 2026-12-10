package carefull.feature.medication.alarm

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.engine.CareEngine
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
import carefull.fixtures.FixedAppClock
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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.Duration.Companion.minutes

/** Notification planning with pill envelopes (T2 §7, AC-12..AC-19). */
@OptIn(ExperimentalTime::class)
class MedicationAlarmTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 2)
    private val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30), MealSlot.Dinner to LocalTime(18, 30))
    private val after30 = listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner).map { AlarmSetting.Relative(AlarmType.AfterMeal, it, 30) }
    private val afterBreakfast = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30)
    private fun isFollowUp(p: PlannedNotification) = Regex("\\.f[0-9]+$").containsMatchIn(p.id)
    private fun base(plan: List<PlannedNotification>) = plan.filterNot(::isFollowUp)
    private fun doses(plan: List<PlannedNotification>) = plan.filter { it.alarmKeys.isNotEmpty() }
    private fun date(p: PlannedNotification) = (p.trigger as NotificationTrigger.Once).at.date
    private var op = 0
    private fun id() = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    private fun at(date: LocalDate, h: Int, m: Int = 0): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)

    private suspend fun InMemoryCareStore.snap() = observeSnapshot().first()

    /** A new envelope (`약봉투 N`) in [this]. */
    private suspend fun InMemoryCareStore.add(period: MedicationPeriod, alarms: List<AlarmSetting> = after30, now: Instant = at(today, 10)): InMemoryCareStore {
        val r = saveSchedule(SaveScheduleCommand(id(), snap().generation, now, today, zone, meals, alarms, period))
        assertIs<MutationResult.Success>(r, "$r")
        return this
    }

    private suspend fun stored(period: MedicationPeriod, now: Instant = at(today, 10), alarms: List<AlarmSetting> = after30) =
        InMemoryCareStore().add(period, alarms, now)

    private fun CareSnapshot.key(number: Int, alarm: AlarmSetting) = CareEngine.alarmKey(envelopes.single { it.labelNumber == number }.scheduleId, alarm)

    // ---- one envelope (the behavior before pill envelopes, now per time of day) ------------------------------

    @Test
    fun openEndedPeriodGetsOneDailyRequestPerTimeWithOnlyTheLabel() = runTest {
        val snap = stored(MedicationPeriod(today, null)).snap()
        val plan = base(NotificationPlanner.plan(snap, at(today, 10), zone))
        assertEquals(listOf(LocalTime(8, 30), LocalTime(13, 0), LocalTime(19, 0)), plan.map { (it.trigger as NotificationTrigger.Daily).time }.sorted())
        assertEquals(setOf("carefull.dose.08:30", "carefull.dose.13:00", "carefull.dose.19:00"), plan.map { it.id }.toSet())
        assertTrue(plan.all { it.title == "복약 알림" && it.body == "약 드실 시간이에요 · 약봉투 1" && it.answerable })
        assertEquals(after30.map { snap.key(1, it) }.toSet(), plan.flatMap { it.alarmKeys }.toSet())
    }

    @Test
    fun shortPeriodUsesOneRequestPerDayAndNothingAfterTheEnd() = runTest {
        val end = LocalDate(2026, 12, 4)
        val plan = NotificationPlanner.plan(stored(MedicationPeriod(today, end)).snap(), at(today, 10), zone)
        val dated = base(doses(plan))
        // today 13:00, 19:00 + 3 on the 3rd + 3 on the 4th; 08:30 today already passed (AC-12)
        assertEquals(8, dated.size)
        assertTrue(dated.all { date(it) <= end })
        assertTrue("carefull.dose.13:00.2026-12-02" in dated.map { it.id })
        val ending = plan.single { it.id.startsWith(NotificationPlanner.PERIOD_ENDING_PREFIX) }
        assertEquals("carefull.period.ending.2026-12-03", ending.id)
        assertEquals(LocalDateTime(2026, 12, 3, 19, 0), (ending.trigger as NotificationTrigger.Once).at)
        assertEquals("약봉투 1 복약 기간이 내일 끝나요", ending.body)
        assertFalse(ending.answerable)
    }

    @Test
    fun longPeriodIsDailyOrDatedToTheEndWithinTheBudgetAndEndedHasNothing() = runTest {
        val end = LocalDate(2026, 12, 31)
        val snap = stored(MedicationPeriod(today, end)).snap()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        val main = base(doses(plan))
        // the earliest time is laid out to the end (29 days) while it fits 48; the others stay daily
        assertEquals(2, main.count { it.trigger is NotificationTrigger.Daily })
        assertTrue(main.filter { it.trigger is NotificationTrigger.Once }.all { date(it) <= end })
        assertTrue(main.size <= NotificationPlanner.ONCE_BUDGET)
        assertEquals(LocalDateTime(2026, 12, 30, 19, 0), (plan.single { it.alarmKeys.isEmpty() }.trigger as NotificationTrigger.Once).at)
        assertEquals(emptyList(), NotificationPlanner.plan(snap, at(LocalDate(2027, 1, 1), 9), zone), "past the end: every request is removed")
    }

    @Test
    fun futureStartGetsOneShotsForItsFirstDays() = runTest {
        val start = LocalDate(2026, 12, 10)
        val snap = stored(MedicationPeriod(start, null)).snap()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        assertTrue(plan.none { it.trigger is NotificationTrigger.Daily }, "a daily request would ring before the start")
        assertEquals(3 * NotificationPlanner.HORIZON_DAYS, plan.size)
        assertEquals(start, plan.minOf { date(it) })
    }

    @Test
    fun beforeMealAcrossMidnightWrapsTheTimeOfDay() {
        val t = NotificationPlanner.timeOfDay(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Breakfast, 30), mapOf(MealSlot.Breakfast to LocalTime(0, 10)))
        assertEquals(LocalTime(23, 40), t)
    }

    private class FakeNotifier(var permission: NotificationPermission) : MedicationNotifier {
        var asked = 0
        var plan: List<PlannedNotification> = emptyList()
        val calls = mutableListOf<String>()
        override suspend fun permission() = permission
        override suspend fun requestPermission(): NotificationPermission {
            asked++
            if (permission == NotificationPermission.NotDetermined) permission = NotificationPermission.Denied
            return permission
        }
        var removed: List<AnsweredDose> = emptyList()
        var removedKeys: Set<String> = emptySet()
        override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan; calls += "replaceAll" }
        override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) { removed = answered; calls += "removeDeliveredFor" }
        override suspend fun removeDeliveredForKeys(alarmKeys: Set<String>) { removedKeys = alarmKeys; calls += "removeDeliveredForKeys" }
        override fun openSettings() = Unit
    }

    @Test
    fun deniedPermissionAfterSaveMarksTodaysDosesFailedAndStillSchedules() = runTest {
        val store = stored(MedicationPeriod(today, null))
        val notifier = FakeNotifier(NotificationPermission.NotDetermined)
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(today, 10, 1)), { id() }, zone)
        assertEquals(NotificationPermission.Denied, coordinator.afterSave())
        assertEquals(1, notifier.asked)
        val s = store.snap()
        assertEquals(listOf(SystemStatus.NotificationFailed, SystemStatus.NotificationFailed), s.occurrences.take(2).map { it.systemStatus })
        assertEquals(3, base(notifier.plan).size)
        coordinator.sync()
        assertEquals(1, notifier.asked, "app start never shows the system prompt")
    }

    @Test
    fun notificationActionWithAnOldKeyRecordsAndReschedules() = runTest {
        val store = stored(MedicationPeriod(today, null))
        val notifier = FakeNotifier(NotificationPermission.Granted)
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(today, 13, 3)), { id() }, zone)
        // a notification scheduled before the update names the alarm without its envelope (T2 §3.3)
        assertIs<MutationResult.Success>(coordinator.onNotificationAction(listOf("alarm:after_meal:lunch"), at(today, 13, 0), UserResult.Taken))
        val snap = store.snap()
        val lunch = snap.occurrences.first()
        assertEquals(SystemStatus.Responded, lunch.systemStatus)
        assertEquals(UserResult.Taken, lunch.userResult)
        assertEquals(3, base(notifier.plan).size)
        val lunchKey = snap.key(1, after30[1])
        assertTrue(notifier.plan.none { isFollowUp(it) && lunchKey in it.alarmKeys && date(it) == today }, "the answered dose has no follow-ups left")
        assertTrue(notifier.plan.any { isFollowUp(it) && snap.key(1, after30[2]) in it.alarmKeys }, "the evening dose keeps its own")
        assertEquals(listOf(AnsweredDose(lunchKey, at(today, 13, 0))), notifier.removed)
    }

    @Test
    fun anUnansweredDoseIsRemindedEveryTenMinutesFiveTimes() = runTest {
        val snap = stored(MedicationPeriod(today, null)).snap()
        val plan = NotificationPlanner.plan(snap, at(today, 10), zone)
        val lunch = plan.filter { isFollowUp(it) && snap.key(1, after30[1]) in it.alarmKeys && date(it) == today }
            .map { (it.trigger as NotificationTrigger.Once).at }.sorted()
        assertEquals(listOf(10, 20, 30, 40, 50), lunch.map { it.minute })
        assertTrue(plan.size <= NotificationPlanner.PENDING_BUDGET, "iOS keeps 64 pending requests, plan has ${plan.size}")
        assertTrue(plan.filter(::isFollowUp).all { it.body == "${NotificationPlanner.FOLLOW_UP_BODY} · 약봉투 1" && it.answerable })
    }

    @Test
    fun followUpsNeverOutliveTheEndOfThePeriodOrPassedTimes() = runTest {
        val snap = stored(MedicationPeriod(today, today)).snap()
        val plan = NotificationPlanner.plan(snap, at(today, 13, 5), zone)
        assertTrue(plan.filter(::isFollowUp).all { date(it) <= today })
        assertTrue(plan.filter(::isFollowUp).all { (it.trigger as NotificationTrigger.Once).at.toInstant(zone) > at(today, 13, 5) })
    }

    @Test
    fun noFollowUpsForAPastDoseThatHasNoCardToAnswer() = runTest {
        // saved at 10:00: the 08:30 dose of today was never created (already past), so it cannot be answered in the app
        val snap = stored(MedicationPeriod(today, null)).snap()
        val plan = NotificationPlanner.plan(snap, at(today, 8, 40), zone)
        assertTrue(
            plan.none { isFollowUp(it) && snap.key(1, afterBreakfast) in it.alarmKeys && date(it) == today },
            "no reminder may ring for a dose the screen cannot show",
        )
    }

    @Test
    fun oldRequestIdsMapBackToTheirAlarm() {
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00.2026-12-02.f3"))
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00.2026-12-02"))
        assertEquals("alarm:fixed_time:21:00", NotificationPlanner.alarmKeyOf("carefull.alarm.alarm:fixed_time:21:00"))
        assertEquals(null, NotificationPlanner.alarmKeyOf("carefull.dose.08:30.2026-12-02"))
    }

    // ---- several envelopes (AC-14, AC-15, AC-18) ------------------------------------------------------------

    @Test
    fun sameMinuteOfTwoEnvelopesIsOneRequestWithoutButtons() = runTest {
        val store = stored(MedicationPeriod(today, null), alarms = listOf(afterBreakfast))
        store.add(MedicationPeriod(today, null), alarms = listOf(afterBreakfast, AlarmSetting.Fixed(LocalTime(21, 0))))
        val snap = store.snap()
        val plan = base(NotificationPlanner.plan(snap, at(today, 10), zone))
        val merged = plan.single { it.id == "carefull.dose.08:30" }
        assertEquals("약 드실 시간이에요 · 약봉투 1, 약봉투 2", merged.body)
        assertFalse(merged.answerable, "answers are given per envelope in the app (T2-Q1)")
        assertEquals(setOf(snap.key(1, afterBreakfast), snap.key(2, afterBreakfast)), merged.alarmKeys.toSet())
        val single = plan.single { it.id == "carefull.dose.21:00" }
        assertEquals("약 드실 시간이에요 · 약봉투 2", single.body)
        assertTrue(single.answerable)
    }

    @Test
    fun twoAlarmsOfOneEnvelopeAtTheSameMinuteKeepTheButtons() = runTest {
        val snap = stored(MedicationPeriod(today, null), alarms = listOf(afterBreakfast, AlarmSetting.Fixed(LocalTime(8, 30)))).snap()
        val request = base(NotificationPlanner.plan(snap, at(today, 10), zone)).single()
        assertEquals(2, request.alarmKeys.size)
        assertTrue(request.answerable)
        assertEquals("약 드실 시간이에요 · 약봉투 1", request.body)
    }

    @Test
    fun followUpsNameOnlyTheEnvelopesNotAnsweredYetAndStopWhenAllAre() = runTest {
        val one = AlarmSetting.Fixed(LocalTime(13, 0))
        val store = stored(MedicationPeriod(today, null), alarms = listOf(one))
        store.add(MedicationPeriod(today, null), alarms = listOf(one))
        fun todays(s: CareSnapshot, number: Int) = s.occurrences.single {
            it.scheduleId == s.envelopes.single { e -> e.labelNumber == number }.scheduleId && it.scheduledAt == at(today, 13)
        }
        var snap = store.snap()
        store.recordResult(RecordResultCommand(id(), snap.generation, at(today, 13, 1), todays(snap, 1).recordId, UserResult.Taken))
        snap = store.snap()
        val followUps = NotificationPlanner.plan(snap, at(today, 13, 2), zone).filter { isFollowUp(it) && date(it) == today }
        assertEquals(5, followUps.size)
        assertTrue(followUps.all { it.body == "${NotificationPlanner.FOLLOW_UP_BODY} · 약봉투 2" && it.answerable })
        assertTrue(followUps.all { it.alarmKeys == listOf(snap.key(2, one)) })

        store.recordResult(RecordResultCommand(id(), snap.generation, at(today, 13, 3), todays(snap, 2).recordId, UserResult.Skipped))
        assertTrue(NotificationPlanner.plan(store.snap(), at(today, 13, 4), zone).none { isFollowUp(it) && date(it) == today })
    }

    @Test
    fun manyLabelsAreShortened() {
        assertEquals("약봉투 1", NotificationPlanner.labels(listOf(1)))
        assertEquals("약봉투 1, 약봉투 2, 약봉투 3", NotificationPlanner.labels(listOf(3, 1, 2)))
        assertEquals("약봉투 1, 약봉투 2, 약봉투 4 외 2개", NotificationPlanner.labels(listOf(7, 4, 1, 2, 9)))
    }

    /** Every request: the fixed title, and nothing variable in the body but `약봉투 N` labels (AC-15, MVP §6.2). */
    @Test
    fun requestTextHasNoVariablePartButLabels() = runTest {
        val store = stored(MedicationPeriod(today, LocalDate(2026, 12, 4)))
        store.add(MedicationPeriod(today, null), alarms = listOf(afterBreakfast))
        val plan = NotificationPlanner.plan(store.snap(), at(today, 10), zone)
        assertTrue(plan.isNotEmpty())
        for (p in plan) {
            assertEquals(NotificationPlanner.TITLE, p.title)
            val rest = p.body.replace(Regex("약봉투 [0-9]+"), "").replace(Regex(" 외 [0-9]+개"), "")
            assertTrue(
                rest in setOf("약 드실 시간이에요 · ", "약 드실 시간이에요 · , ", "${NotificationPlanner.FOLLOW_UP_BODY} · ", "${NotificationPlanner.FOLLOW_UP_BODY} · , ", " 복약 기간이 내일 끝나요", ",  복약 기간이 내일 끝나요"),
                "unexpected body ${p.body}",
            )
        }
    }

    @Test
    fun eveNoticeOncePerDateForEveryEnvelopeEndingThatDay() = runTest {
        val end = LocalDate(2026, 12, 5)
        val store = stored(MedicationPeriod(today, end), alarms = listOf(afterBreakfast))
        store.add(MedicationPeriod(today, end), alarms = listOf(AlarmSetting.Fixed(LocalTime(21, 0))))
        store.add(MedicationPeriod(today, today), alarms = listOf(AlarmSetting.Fixed(LocalTime(22, 0)))) // a one-day envelope has no eve
        val notices = NotificationPlanner.plan(store.snap(), at(today, 10), zone).filter { it.alarmKeys.isEmpty() }
        val eve = notices.single()
        assertEquals("carefull.period.ending.2026-12-04", eve.id)
        assertEquals("약봉투 1, 약봉투 2 복약 기간이 내일 끝나요", eve.body)
    }

    @Test
    fun atMostThreeEveNoticesAreKeptPending() = runTest {
        val store = InMemoryCareStore()
        for (d in 3..7) store.add(MedicationPeriod(today, LocalDate(2026, 12, d)), alarms = listOf(AlarmSetting.Fixed(LocalTime(9, d))))
        val notices = NotificationPlanner.plan(store.snap(), at(today, 10), zone).filter { it.alarmKeys.isEmpty() }
        assertEquals(listOf("2026-12-02", "2026-12-03", "2026-12-04"), notices.map { it.id.removePrefix(NotificationPlanner.PERIOD_ENDING_PREFIX) })
    }

    @Test
    fun anEndedEnvelopeStopsRingingAndKeepsItsRecords() = runTest {
        val store = stored(MedicationPeriod(today, today), alarms = listOf(AlarmSetting.Fixed(LocalTime(13, 0))))
        store.add(MedicationPeriod(today, null), alarms = listOf(AlarmSetting.Fixed(LocalTime(21, 0))))
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        val snap = store.snap()
        val plan = NotificationPlanner.plan(snap, at(tomorrow, 9), zone)
        assertTrue(doses(plan).isNotEmpty())
        assertTrue(doses(plan).flatMap { it.alarmKeys }.all { it == snap.key(2, AlarmSetting.Fixed(LocalTime(21, 0))) }, "약봉투 1 ended yesterday")
        assertEquals(2, snap.envelopes.size, "its records stay (지난 약봉투)")
    }

    /**
     * The last night's dose rings after midnight (bedtime 00:00–03:59 belongs to the night before, D-6; an after-dinner
     * alarm can cross midnight): it is on end + 1 and must stay planned, with its follow-ups, whenever the plan is
     * rebuilt that night — but nothing for the night after (review 2026-12-10, safety F2).
     */
    private suspend fun lastNightIsPlanned(alarm: AlarmSetting, mealTimes: Map<MealSlot, LocalTime>, rings: LocalTime) {
        val end = LocalDate(2026, 12, 4)
        val after = end.plus(1, DateTimeUnit.DAY)
        val store = InMemoryCareStore()
        assertIs<MutationResult.Success>(store.saveSchedule(SaveScheduleCommand(id(), store.snap().generation, at(today, 10), today, zone, mealTimes, listOf(alarm), MedicationPeriod(today, end))))
        val snap = store.snap()
        val key = snap.key(1, alarm)
        val last = LocalDateTime(after, rings)
        fun onceAt(plan: List<PlannedNotification>) = base(doses(plan)).filter { it.trigger is NotificationTrigger.Once }.map { (it.trigger as NotificationTrigger.Once).at }
        for (now in listOf(at(end, 10), at(end, 23, 55), at(after, 0, 5))) {
            val plan = NotificationPlanner.plan(snap, now, zone)
            val laid = onceAt(plan)
            assertTrue(last in laid, "at $now: the last night's dose ($last) is planned, got $laid")
            assertTrue(laid.all { it <= last }, "at $now: nothing after the last night, got $laid")
            assertTrue(base(doses(plan)).none { it.trigger is NotificationTrigger.Daily }, "at $now: a daily request would ring after the end")
            val followUps = plan.filter { isFollowUp(it) && key in it.alarmKeys && (it.trigger as NotificationTrigger.Once).at.date == after }
            val expected = (1..5).map { (last.toInstant(zone) + (10 * it).minutes).toLocalDateTime(zone) }
            assertEquals(expected, followUps.map { (it.trigger as NotificationTrigger.Once).at }.sorted(), "at $now: its 10-minute reminders")
        }
        // once the last dose and its reminders are over, nothing is left; the night after never rings
        assertEquals(emptyList(), doses(NotificationPlanner.plan(snap, at(after, 23, 0), zone)))
        assertEquals(emptyList(), doses(NotificationPlanner.plan(snap, at(after.plus(1, DateTimeUnit.DAY), 0, 5), zone)))
    }

    @Test
    fun bedtimeAfterMidnightOnTheLastDayStillRingsThatNight() = runTest {
        lastNightIsPlanned(AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30), meals + (MealSlot.Bedtime to LocalTime(1, 0)), LocalTime(0, 30))
    }

    @Test
    fun afterDinnerAcrossMidnightOnTheLastDayStillRingsThatNight() = runTest {
        lastNightIsPlanned(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Dinner, 30), meals + (MealSlot.Dinner to LocalTime(23, 50)), LocalTime(0, 20))
    }

    /**
     * AC-16: whatever the mix, the plan stays within 60 (+2 check-ins = 62 of the iOS limit of 64), ids are unique.
     * CPU-bound (≈20 s on a debug iosX64 binary): `runTest`'s 60 s default failed it under parallel builds (review L-1),
     * so it has its own limit (same 40 rounds and checks; answers reuse the receipt's generation, a negligible saving).
     */
    @Test
    fun planStaysWithinTheIosBudgetForAnyMixOfEnvelopes() = runTest(timeout = 5.minutes) {
        val random = Random(20261209)
        val pool = (0 until 24).map { LocalTime(6 + it / 2, (it % 2) * 30 + it % 7) }
        repeat(40) { round ->
            val store = InMemoryCareStore()
            repeat(1 + random.nextInt(12)) {
                val start = today.plus(random.nextInt(-5, 10), DateTimeUnit.DAY)
                val end = when (random.nextInt(3)) {
                    0 -> null
                    1 -> start.plus(random.nextInt(0, 4), DateTimeUnit.DAY)
                    else -> start.plus(random.nextInt(5, 60), DateTimeUnit.DAY)
                }
                val alarms = pool.shuffled(random).take(1 + random.nextInt(6)).map { AlarmSetting.Fixed(it) }
                store.add(MedicationPeriod(start, end), alarms = alarms)
            }
            var generation = store.snap().generation
            for (o in store.snap().occurrences.filter { random.nextBoolean() }) {
                val r = store.recordResult(RecordResultCommand(id(), generation, at(today, 10), o.recordId, UserResult.Taken))
                generation = (r as? MutationResult.Success)?.receipt?.generationAfter ?: store.snap().generation // as before: a refusal is not this test's subject
            }
            val plan = NotificationPlanner.plan(store.snap(), at(today, 10, 1), zone)
            assertTrue(plan.size + 2 <= 62, "round $round: ${plan.size} requests")
            assertEquals(plan.size, plan.map { it.id }.toSet().size, "round $round: duplicate ids")
            assertTrue(base(doses(plan)).size <= NotificationPlanner.ONCE_BUDGET, "round $round")
            val ends = store.snap().envelopes.flatMap { e -> e.alarms.map { it.key to e.period.endDate } }.toMap()
            for (p in base(doses(plan)).filter { it.trigger is NotificationTrigger.Once }) {
                assertTrue(p.alarmKeys.all { k -> ends.getValue(k)?.let { date(p) <= it } ?: true }, "round $round: ${p.id} rings after an end date")
            }
        }
    }

    @Test
    fun tooManyTimesOfDayAreRefusedWhenSaving() = runTest {
        val store = InMemoryCareStore()
        val pool = (0 until 25).map { AlarmSetting.Fixed(LocalTime(6 + it / 2, (it % 2) * 30)) }
        store.add(MedicationPeriod(today, null), alarms = pool.take(20))
        store.add(MedicationPeriod(today, null), alarms = pool.subList(18, 24)) // 24 different times in all
        val r = store.saveSchedule(SaveScheduleCommand(id(), store.snap().generation, at(today, 10), today, zone, meals, listOf(pool[24]), MedicationPeriod(today, null)))
        assertEquals(MutationResult.Rejected(RejectionReason.ValidationFailed, "too_many_alarm_times"), r)
        // a time already in use is not another one
        store.add(MedicationPeriod(today, null), alarms = listOf(pool[0]))
    }

    @Test
    fun deliveredNotificationLeavesOnlyWhenAllItsAlarmsAreAnswered() {
        val t = at(today, 8, 30)
        val window = 3 * 60 * 60 * 1000L
        val keys = listOf("env:a:alarm:fixed_time:08:30", "env:b:alarm:fixed_time:08:30")
        val one = listOf(AnsweredDose(keys[0], t))
        assertFalse(NotificationPlanner.allAnswered(keys, t.toEpochMilliseconds(), one, window))
        assertTrue(NotificationPlanner.allAnswered(keys, t.toEpochMilliseconds(), one + AnsweredDose(keys[1], t), window))
        assertTrue(NotificationPlanner.allAnswered(listOf("alarm:fixed_time:08:30"), t.toEpochMilliseconds(), one, window), "an old key is its envelope alarm")
        assertFalse(NotificationPlanner.allAnswered(keys, t.toEpochMilliseconds() + window + 1, one + AnsweredDose(keys[1], t), window))
        assertTrue(NotificationPlanner.namesOnly(listOf("alarm:fixed_time:08:30"), setOf(keys[1])), "an old key is the alarm it became")
        assertFalse(NotificationPlanner.namesOnly(listOf(keys[0]), setOf(keys[1])))
        assertEquals(keys, NotificationPlanner.splitKeys(NotificationPlanner.joinKeys(keys)))
    }

    /** Deleting 약봉투 2 must not take a merged notification off the screen while 약봉투 1 is unanswered (safety F4). */
    @Test
    fun deleteRemovesOnlyNotificationsWhoseAlarmsAreAllDeleted() {
        val one = "env:a:alarm:after_meal:breakfast:30"
        val two = "env:b:alarm:after_meal:breakfast:30"
        assertFalse(NotificationPlanner.namesOnly(listOf(one, two), setOf(two)), "merged with an envelope that is still there: stays")
        assertTrue(NotificationPlanner.namesOnly(listOf(two), setOf(two)))
        assertTrue(NotificationPlanner.namesOnly(listOf(one, two), setOf(one, two)), "both envelopes deleted")
        assertFalse(NotificationPlanner.namesOnly(emptyList(), setOf(two)), "not a dose notification")
        assertFalse(NotificationPlanner.namesOnly(listOf("alarm:after_meal:breakfast:30", one), setOf(two)), "an old key next to a live one")
    }

    @Test
    fun afterDeleteReplacesThePlanThenRemovesTheEnvelopesDeliveredNotifications() = runTest {
        val store = stored(MedicationPeriod(today, null), alarms = listOf(afterBreakfast))
        store.add(MedicationPeriod(today, null), alarms = listOf(afterBreakfast))
        val snap = store.snap()
        val first = snap.envelopes.first { it.labelNumber == 1 }
        val notifier = FakeNotifier(NotificationPermission.Granted)
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, FixedAppClock(at(today, 10, 5)), { id() }, zone)
        assertIs<MutationResult.Success>(store.deleteSchedule(DeleteScheduleCommand(id(), snap.generation, at(today, 10, 5), first.scheduleId)))
        coordinator.afterDelete(first.alarms.map { it.key })
        assertEquals(listOf("replaceAll", "removeDeliveredFor", "removeDeliveredForKeys"), notifier.calls)
        assertEquals(first.alarms.map { it.key }.toSet(), notifier.removedKeys)
        assertTrue(notifier.plan.none { p -> p.alarmKeys.any { it in notifier.removedKeys } })
        assertEquals("약 드실 시간이에요 · 약봉투 2", base(notifier.plan).single().body)

        // a late button on the deleted envelope's notification records nothing (AC-19)
        val late = coordinator.onNotificationAction(first.alarms.map { it.key }, at(today.plus(1, DateTimeUnit.DAY), 8, 30), UserResult.Taken)
        assertEquals(MutationResult.Rejected(RejectionReason.RecordNotFound, "alarm_not_found"), late)
    }
}
