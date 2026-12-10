package carefull.feature.medication.alarm

import carefull.checkin.CheckinPlanner
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class PlanScheduleTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private val utc = TimeZone.UTC

    private fun daily(h: Int, m: Int, category: String? = null) =
        PlannedNotification("carefull.dose.x", NotificationTrigger.Daily(LocalTime(h, m)), "t", "b", listOf("x"), true, category)

    private fun once(at: LocalDateTime) =
        PlannedNotification("carefull.dose.x.2026-12-08", NotificationTrigger.Once(at), "t", "b", listOf("x"), true)

    @Test
    fun dailyFiresTodayWhenStillAhead() {
        val now = LocalDateTime(2026, 12, 8, 7, 0).toInstant(seoul)
        assertEquals(LocalDateTime(2026, 12, 8, 8, 0).toInstant(seoul), PlanSchedule.nextFire(daily(8, 0), now, seoul))
    }

    @Test
    fun dailyMovesToTomorrowAtTheExactMomentAndAfter() {
        val at = LocalDateTime(2026, 12, 8, 8, 0).toInstant(seoul)
        assertEquals(LocalDateTime(2026, 12, 9, 8, 0).toInstant(seoul), PlanSchedule.nextFire(daily(8, 0), at, seoul))
        assertEquals(LocalDateTime(2026, 12, 9, 8, 0).toInstant(seoul), PlanSchedule.nextFire(daily(8, 0), LocalDateTime(2026, 12, 8, 23, 59).toInstant(seoul), seoul))
    }

    @Test
    fun oncePastNeverFiresAgain() {
        val now = LocalDateTime(2026, 12, 8, 9, 0).toInstant(seoul)
        assertNull(PlanSchedule.nextFire(once(LocalDateTime(2026, 12, 8, 8, 50)), now, seoul))
        assertNull(PlanSchedule.nextFire(once(LocalDateTime(2026, 12, 8, 9, 0)), now, seoul))
        assertNotNull(PlanSchedule.nextFire(once(LocalDateTime(2026, 12, 8, 9, 10)), now, seoul))
    }

    @Test
    fun doseUsesTheDeviceZoneButACheckinAlwaysSeoul() {
        val now = LocalDateTime(2026, 12, 8, 0, 0).toInstant(utc)
        assertEquals(LocalDateTime(2026, 12, 8, 8, 0).toInstant(utc), PlanSchedule.nextFire(daily(8, 0), now, utc))
        // 00:00 UTC is 09:00 in Seoul: today's 08:00 Seoul has passed, so the check-in is tomorrow 08:00 Seoul
        assertEquals(
            LocalDateTime(2026, 12, 9, 8, 0).toInstant(seoul),
            PlanSchedule.nextFire(daily(8, 0, CheckinPlanner.CATEGORY), now, utc),
        )
    }

    @Test
    fun planCodecRoundTripsAndRejectsGarbage() {
        val plan = listOf(
            daily(8, 5),
            once(LocalDateTime(2026, 12, 8, 9, 10)),
            PlannedNotification("carefull.checkin.morning", NotificationTrigger.Daily(LocalTime(7, 30)), "t", "b", category = CheckinPlanner.CATEGORY),
        )
        assertEquals(plan, PlanCodec.decode(PlanCodec.encode(plan)))
        assertEquals(emptyList(), PlanCodec.decode(PlanCodec.encode(emptyList())))
        assertNull(PlanCodec.decode("not json"))
        assertNull(PlanCodec.decode("""[{"id":"a","kind":"weekly","at":"08:00","title":"t","body":"b"}]"""))
    }

    /** The plan an Android phone saved before pill envelopes must still re-arm after the update (T2 §3.3, AC-20). */
    @Test
    fun planCodecReadsThePlanSavedBeforePillEnvelopes() {
        val v1 = """[{"id":"carefull.alarm.alarm:after_meal:breakfast","kind":"daily","at":"08:30","title":"복약 알림",""" +
            """"body":"약 드실 시간이에요","alarmKey":"alarm:after_meal:breakfast","category":null},""" +
            """{"id":"carefull.period.ending","kind":"once","at":"2026-12-08T19:00","title":"복약 알림","body":"복약 기간이 내일 끝나요",""" +
            """"alarmKey":null,"category":null}]"""
        val plan = assertNotNull(PlanCodec.decode(v1))
        assertEquals(listOf("alarm:after_meal:breakfast"), plan[0].alarmKeys)
        assertEquals(true, plan[0].answerable, "an old dose request keeps its buttons")
        assertEquals(NotificationTrigger.Daily(LocalTime(8, 30)), plan[0].trigger)
        assertEquals(emptyList(), plan[1].alarmKeys)
        assertEquals(false, plan[1].answerable)
        assertEquals("alarm:after_meal:breakfast", NotificationPlanner.alarmKeyOf(plan[0].id))
    }

    @Test
    fun planCodecKeepsMergedRequestsWithoutButtons() {
        val merged = PlannedNotification("carefull.dose.08:30", NotificationTrigger.Daily(LocalTime(8, 30)), "복약 알림", "b", listOf("env:a:x", "env:b:x"), false)
        assertEquals(listOf(merged), PlanCodec.decode(PlanCodec.encode(listOf(merged))))
    }
}
