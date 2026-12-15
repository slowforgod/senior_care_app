package carefull.feature.medication

import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.ScheduleId
import carefull.domain.care.ScheduleView
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** "오늘 복약" lists every time of today at once (현 2026-12-07), not one at a time. */
@OptIn(ExperimentalTime::class)
class TodayOverviewTest {
    private val seoul = TimeZone.of("Asia/Seoul")

    // 2026-12-07 00:00 KST = 2026-12-06T15:00:00Z
    private fun at(hour: Int, minute: Int, day: Int = 7): Instant =
        Instant.parse("2026-12-${(day - 1).toString().padStart(2, '0')}T15:00:00Z") + kotlin.time.Duration.parse("${hour}h") + kotlin.time.Duration.parse("${minute}m")

    private fun occ(id: String, scheduledAt: Instant, status: SystemStatus = SystemStatus.Scheduled, result: UserResult? = null) =
        OccurrenceEntry(id, scheduledAt, seoul, status, result, 1, null, null)

    private val today = LocalDate(2026, 12, 7)

    @Test
    fun allOfTodaysTimesAreListedInTimeOrder() {
        val all = listOf(
            occ("c", at(21, 0)),
            occ("a", at(8, 30)),
            occ("b", at(13, 0)),
            occ("tomorrow", at(8, 30, day = 8)),
            occ("yesterday", at(21, 0, day = 6)),
        )
        assertEquals(listOf("a", "b", "c"), todaysOccurrences(all, today).map { it.recordId })
    }

    @Test
    fun nothingIsListedBeforeTodayIsKnown() {
        assertTrue(todaysOccurrences(listOf(occ("a", at(8, 30))), null).isEmpty())
    }

    private fun occIn(id: String, scheduledAt: Instant, sid: ScheduleId, status: SystemStatus = SystemStatus.Scheduled, result: UserResult? = null) =
        OccurrenceEntry(id, scheduledAt, seoul, status, result, 1, null, null, sid)

    private fun schedule(uuid: String, no: Int) = ScheduleView(ScheduleId.Id(uuid), no, null, emptyList(), ended = false)

    /** 현 2026-12-12: one box per schedule holding all of its times, in schedule order; a deleted schedule has no box. */
    @Test
    fun todaysTimesAreGroupedOneBoxPerSchedule() {
        val one = ScheduleId.Id("11111111-1111-4111-8111-111111111111")
        val two = ScheduleId.Id("22222222-2222-4222-8222-222222222222")
        val gone = ScheduleId.Id("33333333-3333-4333-8333-333333333333")
        val todays = listOf(
            occIn("a", at(8, 30), one), occIn("x", at(9, 0), gone), occIn("b", at(12, 30), one),
            occIn("c", at(18, 30), one), occIn("d", at(21, 0), two),
        )
        val groups = todayGroups(todays, listOf(schedule("11111111-1111-4111-8111-111111111111", 1), schedule("22222222-2222-4222-8222-222222222222", 2)))
        assertEquals(listOf("일정 1", "일정 2"), groups.map { it.first })
        assertEquals(listOf(listOf("a", "b", "c"), listOf("d")), groups.map { g -> g.second.map { it.recordId } })
    }

    /** Review P2-1: two schedules sharing a number after a merge stay in two boxes (grouped by identity, not number). */
    @Test
    fun schedulesSharingANumberStayApart() {
        val a = ScheduleId.Id("11111111-1111-4111-8111-111111111111")
        val b = ScheduleId.Id("22222222-2222-4222-8222-222222222222")
        val groups = todayGroups(
            listOf(occIn("a1", at(8, 0), a), occIn("b1", at(9, 0), b), occIn("a2", at(20, 0), a)),
            listOf(schedule("11111111-1111-4111-8111-111111111111", 1), schedule("22222222-2222-4222-8222-222222222222", 1)),
        )
        assertEquals(listOf(listOf("a1", "a2"), listOf("b1")), groups.map { g -> g.second.map { it.recordId } })
    }

    @Test
    fun aSingleScheduleBoxHasNoTitle() {
        val one = ScheduleId.Id("11111111-1111-4111-8111-111111111111")
        val groups = todayGroups(listOf(occIn("a", at(8, 30), one), occIn("b", at(12, 30), one)), listOf(schedule("11111111-1111-4111-8111-111111111111", 1)))
        assertEquals(1, groups.size)
        assertNull(groups.single().first)
    }

    /** Only 약 먹음 checks 복용함; no answer, 약 안 먹음 and 기억이 안남 all read as 미복용. */
    @Test
    fun onlyTakenCountsAsChecked() {
        assertTrue(doseTaken(occ("t", at(8, 30), SystemStatus.Responded, UserResult.Taken)))
        assertFalse(doseTaken(occ("s", at(8, 30), SystemStatus.Responded, UserResult.Skipped)))
        assertFalse(doseTaken(occ("u", at(8, 30), SystemStatus.Responded, UserResult.Unsure)))
        assertFalse(doseTaken(occ("n", at(8, 30), SystemStatus.NoResponse)))
        assertFalse(doseTaken(occ("p", at(8, 30))))
    }

    /** 현 2026-12-12: a deleted schedule's doses leave today's list (its records stay stored). */
    @Test
    fun aDeletedSchedulesDosesAreNotListed() {
        val one = ScheduleId.Id("11111111-1111-4111-8111-111111111111")
        val gone = ScheduleId.Id("33333333-3333-4333-8333-333333333333")
        val all = listOf(
            occIn("a", at(8, 30), one),
            occIn("x", at(21, 0), gone, SystemStatus.Responded, UserResult.Taken),
            occIn("y", at(23, 0), gone),
        )
        assertEquals(listOf("a"), todaysOccurrences(all, today, listOf(schedule("11111111-1111-4111-8111-111111111111", 1))).map { it.recordId })
        assertEquals(emptyList(), todaysOccurrences(all, today, emptyList()).map { it.recordId })
    }
}
