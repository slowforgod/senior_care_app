package carefull.feature.medication.alarm

import carefull.checkin.CheckinPlanner
import carefull.checkin.CheckinSettings
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.AlarmEntry
import carefull.domain.care.CareSnapshot
import carefull.domain.care.MealEntry
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.ScheduleId
import carefull.domain.care.ScheduleView
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Per-time-slot notification plan over several schedules (multi-schedule design §5, audit F5–F10). Snapshots are built
 * by hand (synthetic data), so each case states exactly which schedules exist.
 */
@OptIn(ExperimentalTime::class)
class NotificationPlannerTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val today = LocalDate(2026, 12, 11)
    private fun day(n: Int) = today.plus(n, DateTimeUnit.DAY)
    private fun at(date: LocalDate, h: Int, m: Int = 0): Instant = LocalDateTime(date.year, date.month, date.day, h, m).toInstant(zone)
    private val now = at(today, 6)
    private fun time(h: Int, m: Int = 0) = AlarmSetting.Fixed(LocalTime(h % 24, m))
    private fun uuid(n: Int) = ScheduleId.Id("00000000-0000-4000-8000-" + n.toString().padStart(12, '0'))
    private var recordNo = 0
    private fun record() = "00000000-0000-4000-9000-" + (++recordNo).toString().padStart(12, '0')

    private fun schedule(no: Int, id: ScheduleId, period: MedicationPeriod?, vararg alarms: AlarmSetting) =
        ScheduleView(id, no, period, alarms.map { AlarmEntry(record(), it, zone, 1) }, ended = period?.endDate?.let { it < today } ?: false)

    private fun snapshot(schedules: List<ScheduleView>, occurrences: List<OccurrenceEntry> = emptyList(), meals: List<MealEntry> = emptyList()) =
        CareSnapshot(1, meals, occurrences, schedules)

    private fun dose(id: ScheduleId, date: LocalDate, h: Int, m: Int = 0, answered: Boolean = false) = OccurrenceEntry(
        record(), at(date, h, m), zone, if (answered) SystemStatus.Responded else SystemStatus.Scheduled,
        if (answered) UserResult.Taken else null, 1, null, date, id,
    )

    private fun plan(s: CareSnapshot, n: Instant = now) = NotificationPlanner.plan(s, n, zone)
    private fun isFollowUp(p: PlannedNotification) = Regex("\\.f[0-9]+$").containsMatchIn(p.id)
    private fun onceDate(p: PlannedNotification) = (p.trigger as NotificationTrigger.Once).at.date
    private fun open(from: LocalDate = today) = MedicationPeriod(from, null)

    // ---- AC-08: one notification per time, schedules named by number ------------------------------------------------

    @Test
    fun twoSchedulesAtTheSameTimeGetOneNotificationNamingBoth() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), open(), time(8), time(20))))
        val doses = plan(s).filter { !isFollowUp(it) }
        assertEquals(2, doses.size, "08:00 is one request for both, 20:00 another")
        val morning = doses.single { it.alarmKey == "alarm:fixed_time:08:00" }
        assertEquals("carefull.alarm.alarm:fixed_time:08:00", morning.id)
        assertEquals("약 드실 시간이에요 (일정 1·일정 2)", morning.body)
        assertEquals("약 드실 시간이에요 (일정 2)", doses.single { it.alarmKey == "alarm:fixed_time:20:00" }.body)
        assertTrue(plan(s).all { "약" !in it.title || it.title == NotificationPlanner.TITLE }, "titles stay generic")
    }

    @Test
    fun aSingleRunningScheduleKeepsTheTextWithoutANumber() {
        val s = snapshot(listOf(schedule(3, uuid(3), open(), time(8))))
        assertEquals("약 드실 시간이에요", plan(s).single { !isFollowUp(it) }.body)
    }

    @Test
    fun aMealRelativeAlarmAndAFixedTimeAtTheSameMinuteShareTheSlot() {
        val meals = listOf(MealEntry(record(), MealSlot.Breakfast, LocalTime(8, 0), zone, 1))
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, open(), AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30)),
                schedule(2, uuid(2), open(), time(8, 30)),
            ),
            meals = meals,
        )
        val doses = plan(s).filter { !isFollowUp(it) }
        assertEquals(1, doses.size)
        assertEquals("alarm:fixed_time:08:30", doses.single().alarmKey)
        assertEquals("약 드실 시간이에요 (일정 1·일정 2)", doses.single().body)
    }

    @Test
    fun noNotificationNamesAMedicineOrADisease() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), open(), time(8))))
        val allowed = Regex("^(약 드실 시간이에요|아직 약 먹음을 누르지 않으셨어요)( \\(일정 [0-9]+(·일정 [0-9]+)*\\))?$")
        val p = plan(s, at(today, 8, 1))
        assertTrue(p.all { it.title == NotificationPlanner.TITLE })
        assertTrue(p.all { allowed.matches(it.body) }, p.map { it.body }.distinct().toString())
    }

    @Test
    fun aScheduleWithoutAPeriodOrAnEndedOneNeverRings() {
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, null, time(8)), // single-day contract: nothing planned
                schedule(2, uuid(2), MedicationPeriod(day(-10), day(-1)), time(9)), // ended yesterday
            ),
        )
        assertEquals(emptyList(), plan(s))
    }

    // ---- F6: an ended or not yet started schedule is never in a body -------------------------------------------------

    @Test
    fun aScheduleThatEndsNeverAppearsInAnOpenEndedSlotsDailyBody() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), MedicationPeriod(today, day(1)), time(8))))
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }
        assertEquals(1, doses.size, "one daily request, never a daily next to one-shots")
        assertTrue(doses.single().trigger is NotificationTrigger.Daily)
        assertEquals(NotificationPlanner.BODY, doses.single().body, "the daily body cannot know when schedule 2 ends: no numbers")
    }

    @Test
    fun aScheduleThatStartsLaterIsNeverNamedInAnOpenEndedSlotsDailyBody() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), open(day(3)), time(8))))
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }
        assertEquals(1, doses.size)
        assertTrue(doses.single().trigger is NotificationTrigger.Daily)
        assertEquals(NotificationPlanner.BODY, doses.single().body)
    }

    @Test
    fun finiteSlotsKeepDatedOneShotsThatNameOnlyTheScheduleOfTheDay() {
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, MedicationPeriod(today, day(3)), time(8)),
                schedule(2, uuid(2), MedicationPeriod(today, day(1)), time(8)),
            ),
        )
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }
        val byDate = doses.associate { onceDate(it) to it.body }
        assertEquals("약 드실 시간이에요 (일정 1·일정 2)", byDate[day(1)])
        assertEquals("약 드실 시간이에요 (일정 1)", byDate[day(2)], "the day after its end date it is gone")
        assertTrue(doses.none { it.trigger is NotificationTrigger.Daily })
        assertTrue(doses.filter { onceDate(it) > day(1) }.none { "일정 2" in it.body })
    }

    @Test
    fun aFiniteSlotWithAFutureScheduleNamesItOnlyFromItsStart() {
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, MedicationPeriod(today, day(5)), time(8)),
                schedule(2, uuid(2), MedicationPeriod(day(3), day(5)), time(8)),
            ),
        )
        val byDate = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }.associate { onceDate(it) to it.body }
        assertEquals("약 드실 시간이에요 (일정 1)", byDate[day(2)])
        assertEquals("약 드실 시간이에요 (일정 1·일정 2)", byDate[day(3)])
    }

    // ---- R1: an open-ended running schedule always keeps its repeating request --------------------------------------

    @Test
    fun anOpenEndedScheduleSharingASlotWithAnEndingOneStillHasADailyRequest() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), MedicationPeriod(today, day(1)), time(8))))
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }
        assertTrue(doses.any { it.trigger is NotificationTrigger.Daily }, "otherwise the open-ended alarm stops after the last one-shot")
        assertTrue(doses.none { it.trigger is NotificationTrigger.Once }, "a daily next to one-shots would ring twice")
        assertTrue(doses.all { "일정" !in it.body }, doses.map { it.body }.toString())
    }

    @Test
    fun aRunningScheduleAndALaterOpenEndedOneSharingASlotKeepOneGenericDaily() {
        val s = snapshot(listOf(schedule(1, uuid(1), MedicationPeriod(today, day(30)), time(8)), schedule(2, uuid(2), MedicationPeriod(day(10), null), time(8))))
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey == "alarm:fixed_time:08:00" }
        assertEquals(1, doses.size, doses.toString())
        assertTrue(doses.single().trigger is NotificationTrigger.Daily, "otherwise the later open-ended alarm stops after the last one-shot")
        assertEquals(NotificationPlanner.BODY, doses.single().body)
    }

    @Test
    fun theSameWithFourSuchSlotsKeepsFourGenericDailies() {
        val times = (0 until 4).map { time(6 + it, 30) }.toTypedArray()
        val s = snapshot(listOf(schedule(1, uuid(1), MedicationPeriod(today, day(30)), *times), schedule(2, uuid(2), MedicationPeriod(day(10), null), *times)))
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey != null }
        assertEquals(4, doses.size)
        assertTrue(doses.all { it.trigger is NotificationTrigger.Daily })
        assertTrue(doses.all { it.body == NotificationPlanner.BODY })
    }

    @Test
    fun theSameHoldsWithSixSlotsAndEveryOpenEndedAlarmStaysDaily() {
        val times = (0 until 6).map { time(6 + it, 30) }.toTypedArray()
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, open(), *times),
                schedule(2, uuid(2), MedicationPeriod(today, day(1)), *times),
            ),
        )
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey != null }
        assertEquals(6, doses.size)
        assertTrue(doses.all { it.trigger is NotificationTrigger.Daily })
        assertTrue(doses.all { it.body == NotificationPlanner.BODY })
    }

    @Test
    fun aSlotWithoutBoundariesKeepsItsNumbersWhileAMixedSlotIsGeneric() {
        // slot 08:00 is open-ended only; slot 20:00 mixes. The first keeps its numbers, the second is generic.
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, open(), time(8), time(20)),
                schedule(2, uuid(2), MedicationPeriod(today, day(2)), time(20)),
            ),
        )
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey != null }
        assertTrue(doses.all { it.trigger is NotificationTrigger.Daily })
        assertEquals(NotificationPlanner.BODY, doses.single { it.alarmKey == "alarm:fixed_time:20:00" }.body)
        assertEquals("약 드실 시간이에요 (일정 1)", doses.single { it.alarmKey == "alarm:fixed_time:08:00" }.body)
    }

    @Test
    fun aNumberSharedByTwoSchedulesIsNotRepeatedInTheBody() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(1, uuid(2), open(), time(8))))
        assertEquals("약 드실 시간이에요 (일정 1)", plan(s).single { !isFollowUp(it) }.body)
    }

    @Test
    fun aSlotNobodyRunsInYetIsNeverADailyRequest() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(day(5)), time(8))))
        val doses = plan(s).filter { !isFollowUp(it) }
        assertTrue(doses.none { it.trigger is NotificationTrigger.Daily })
        assertEquals(day(5), doses.minOf(::onceDate))
    }

    @Test
    fun aChangeBeyondTheOneShotBudgetFallsBackToAGenericDailyRequestWithoutNumbers() {
        val times = (0 until 6).map { time(6 + it, 30) }.toTypedArray()
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, open(), *times),
                schedule(2, uuid(2), MedicationPeriod(today, day(40)), *times),
            ),
        )
        val doses = plan(s).filter { !isFollowUp(it) && it.alarmKey != null }
        assertEquals(6, doses.size)
        assertTrue(doses.all { it.trigger is NotificationTrigger.Daily })
        assertTrue(doses.all { it.body == NotificationPlanner.BODY }, "a wrong number is worse than none: ${doses.map { it.body }}")
    }

    @Test
    fun slotsThatNeverChangeKeepTheirNumbersInTheDailyRequest() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8)), schedule(2, uuid(2), open(), time(8))))
        val daily = plan(s).single { !isFollowUp(it) }
        assertTrue(daily.trigger is NotificationTrigger.Daily)
        assertEquals("약 드실 시간이에요 (일정 1·일정 2)", daily.body)
    }

    // ---- AC-09: follow-ups name only the unanswered schedules --------------------------------------------------------

    @Test
    fun followUpsListOnlyTheSchedulesThatAreNotAnswered() {
        val a = ScheduleId.Legacy
        val b = uuid(2)
        val s = snapshot(
            listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8))),
            listOf(dose(a, today, 8, answered = true), dose(b, today, 8)),
        )
        val follow = plan(s, at(today, 8, 1)).filter { it.alarmKey == "alarm:fixed_time:08:00" && isFollowUp(it) && onceDate(it) == today }
        assertEquals(5, follow.size)
        assertTrue(follow.all { it.body == "아직 약 먹음을 누르지 않으셨어요 (일정 2)" }, follow.map { it.body }.toString())
        assertEquals(listOf(10, 20, 30, 40, 50), follow.map { (it.trigger as NotificationTrigger.Once).at.minute }.sorted())
    }

    @Test
    fun bothUnansweredAreListedAndNoneUnansweredMeansNoFollowUps() {
        val a = ScheduleId.Legacy
        val b = uuid(2)
        val both = snapshot(listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8))), listOf(dose(a, today, 8), dose(b, today, 8)))
        val first = plan(both, at(today, 8, 1)).first { isFollowUp(it) && onceDate(it) == today }
        assertEquals("아직 약 먹음을 누르지 않으셨어요 (일정 1·일정 2)", first.body)
        val none = snapshot(
            listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8))),
            listOf(dose(a, today, 8, answered = true), dose(b, today, 8, answered = true)),
        )
        assertTrue(plan(none, at(today, 8, 1)).none { isFollowUp(it) && onceDate(it) == today })
    }

    @Test
    fun anAnswerOfOneScheduleDoesNotHideTheSameTimeOfAnother() {
        // same time of day, different days: the dose is per (schedule, scheduledAt)
        val a = ScheduleId.Legacy
        val b = uuid(2)
        val s = snapshot(
            listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8))),
            listOf(dose(a, today, 8, answered = true), dose(b, today, 8), dose(a, day(1), 8), dose(b, day(1), 8, answered = true)),
        )
        val p = plan(s, at(today, 8, 1))
        assertTrue(p.any { isFollowUp(it) && onceDate(it) == today && "(일정 2)" in it.body })
        assertTrue(p.any { isFollowUp(it) && onceDate(it) == day(1) && "(일정 1)" in it.body })
    }

    @Test
    fun noFollowUpForAPastDoseThatNeverGotACard() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, open(), time(8))))
        assertTrue(plan(s, at(today, 8, 5)).none { isFollowUp(it) && onceDate(it) == today })
    }

    // ---- delivered notifications leave the lock screen only when every schedule of the slot answered ------------------

    @Test
    fun aDeliveredSlotNotificationIsRemovedOnlyWhenAllItsOccurrencesAreAnswered() {
        val a = ScheduleId.Legacy
        val b = uuid(2)
        val schedules = listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8)))
        val half = snapshot(schedules, listOf(dose(a, today, 8, answered = true), dose(b, today, 8)))
        assertEquals(emptyList(), NotificationPlanner.answeredDoses(half, at(today, 8, 5), zone))
        val all = snapshot(schedules, listOf(dose(a, today, 8, answered = true), dose(b, today, 8, answered = true)))
        assertEquals(listOf(AnsweredDose("alarm:fixed_time:08:00", at(today, 8))), NotificationPlanner.answeredDoses(all, at(today, 8, 5), zone))
    }

    @Test
    fun aRunningScheduleWithoutAStoredDoseKeepsTheDeliveredNotification() {
        val a = ScheduleId.Legacy
        val b = uuid(2)
        val s = snapshot(
            listOf(schedule(1, a, open(), time(8)), schedule(2, b, open(), time(8))),
            listOf(dose(a, today, 8, answered = true)),
        )
        assertEquals(emptyList(), NotificationPlanner.answeredDoses(s, at(today, 8, 5), zone), "schedule 2 has not answered")
    }

    @Test
    fun anUnansweredDoseOfADeletedScheduleDoesNotKeepTheNotification() {
        val a = ScheduleId.Legacy
        val gone = uuid(9)
        val s = snapshot(listOf(schedule(1, a, open(), time(8))), listOf(dose(a, today, 8, answered = true), dose(gone, today, 8)))
        assertEquals(listOf(AnsweredDose("alarm:fixed_time:08:00", at(today, 8))), NotificationPlanner.answeredDoses(s, at(today, 8, 5), zone))
    }

    @Test
    fun deletingAScheduleNamesTheSlotsOnlyItHad() {
        val s = snapshot(
            listOf(schedule(1, ScheduleId.Legacy, open(), time(8), time(12)), schedule(2, uuid(2), open(), time(8), time(20))),
        )
        assertEquals(setOf("alarm:fixed_time:20:00"), NotificationPlanner.exclusiveSlotKeys(s, uuid(2), now, zone))
        assertEquals(setOf("alarm:fixed_time:12:00"), NotificationPlanner.exclusiveSlotKeys(s, ScheduleId.Legacy, now, zone))
    }

    // ---- AC-11, F5: ending notices ----------------------------------------------------------------------------------

    @Test
    fun everyScheduleWithAnEndDateGetsItsOwnEndingNotice() {
        val s = snapshot(
            listOf(
                schedule(1, ScheduleId.Legacy, MedicationPeriod(today, day(4)), time(8)),
                schedule(2, uuid(2), MedicationPeriod(today, day(6)), time(9)),
                schedule(3, uuid(3), open(), time(10)),
            ),
        )
        val endings = plan(s).filter { it.alarmKey == null }
        assertEquals(setOf("carefull.period.ending", "carefull.period.ending.${(uuid(2)).uuid}"), endings.map { it.id }.toSet())
        assertEquals("일정 1 복약 기간이 내일 끝나요", endings.single { it.id == "carefull.period.ending" }.body)
        assertEquals("일정 2 복약 기간이 내일 끝나요", endings.single { it.id.endsWith(uuid(2).uuid) }.body)
        assertEquals(LocalDateTime(day(3), LocalTime(19, 0)), (endings.single { it.id == "carefull.period.ending" }.trigger as NotificationTrigger.Once).at)
    }

    @Test
    fun endingNoticeIdsStayUniqueWhenTwoSchedulesShareADisplayNumber() {
        val s = snapshot(
            listOf(
                schedule(2, uuid(2), MedicationPeriod(today, day(4)), time(8)),
                schedule(2, uuid(3), MedicationPeriod(today, day(4)), time(9)),
            ),
        )
        val ids = plan(s).filter { it.alarmKey == null }.map { it.id }
        assertEquals(2, ids.size)
        assertEquals(2, ids.toSet().size)
    }

    @Test
    fun aSingleScheduleKeepsTheOldEndingTextAndId() {
        val s = snapshot(listOf(schedule(1, ScheduleId.Legacy, MedicationPeriod(today, day(4)), time(8))))
        val ending = plan(s).single { it.alarmKey == null }
        assertEquals(NotificationPlanner.PERIOD_ENDING_ID, ending.id)
        assertEquals(NotificationPlanner.ENDING_BODY, ending.body)
    }

    // ---- AC-10: the iOS pending-request budget ----------------------------------------------------------------------

    private val checkins = CheckinPlanner.plan(CheckinSettings.defaults(true))

    @Test
    fun fiveSchedulesOfSixDosesStayWithinTheBudgetWithCheckinsAndEveryEndingNotice() {
        val ids = listOf(ScheduleId.Legacy, uuid(2), uuid(3), uuid(4), uuid(5))
        // 30 different times, every schedule ends on a different day (all ending notices exist)
        val schedules = ids.mapIndexed { i, id ->
            schedule(
                i + 1, id, MedicationPeriod(today, day(10 + i)),
                *(0 until 6).map { k -> time(5 + i * 3 + k / 2 + (k % 2) * 2, k * 7 % 60) }.toTypedArray(),
            )
        }
        val p = plan(snapshot(schedules))
        assertEquals(5, p.count { it.alarmKey == null }, "every schedule keeps its ending notice")
        assertTrue(p.size <= NotificationPlanner.PENDING_BUDGET, "dose requests ${p.size}")
        assertTrue(p.size + checkins.size <= 62, "with check-ins ${p.size + checkins.size}")
        assertEquals(p.map { it.id }.size, p.map { it.id }.toSet().size, "request ids are unique")
    }

    @Test
    fun thirtyDailySlotsLeaveRoomForFollowUpsAndStayUnderTheLimit() {
        val ids = listOf(ScheduleId.Legacy, uuid(2), uuid(3), uuid(4), uuid(5))
        val schedules = ids.mapIndexed { i, id ->
            schedule(i + 1, id, open(), *(0 until 6).map { k -> time(6 + i + k * 3, i * 10 + k) }.toTypedArray())
        }
        val p = plan(snapshot(schedules), at(today, 5))
        assertEquals(30, p.count { it.trigger is NotificationTrigger.Daily })
        assertTrue(p.size + checkins.size <= 62)
        assertTrue(p.size + checkins.size < 64)
    }

    @Test
    fun theWorstCaseOfOneShotSlotsAndEndingNoticesStillFitsAndFallsBackToDaily() {
        // 5 schedules x 6 doses, three ending soon (one-shot slots), two far ahead
        val ids = listOf(ScheduleId.Legacy, uuid(2), uuid(3), uuid(4), uuid(5))
        val schedules = ids.mapIndexed { i, id ->
            val period = if (i < 3) MedicationPeriod(today, day(2 + i)) else MedicationPeriod(today, day(200 + i))
            schedule(i + 1, id, period, *(0 until 6).map { k -> time(6 + i + k * 3, i * 10 + k) }.toTypedArray())
        }
        val p = plan(snapshot(schedules), at(today, 5))
        assertTrue(p.size <= NotificationPlanner.PENDING_BUDGET, "dose requests ${p.size}")
        assertEquals(5, p.count { it.alarmKey == null })
        assertEquals(p.size, p.map { it.id }.toSet().size)
    }

    // ---- F10: nothing rings for alarms without a schedule ------------------------------------------------------------

    @Test
    fun alarmsOfAnUnknownScheduleNeverRing() {
        // an orphan alarm (period missing after a merge) is not a ScheduleView at all; a view without a period is skipped
        val s = snapshot(listOf(schedule(4, uuid(4), null, time(7, 15))))
        assertEquals(emptyList(), plan(s))
    }
}
