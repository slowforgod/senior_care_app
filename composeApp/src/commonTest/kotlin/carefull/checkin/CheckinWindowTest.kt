package carefull.checkin

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class CheckinWindowTest {
    private val zone = TimeZone.of("Asia/Seoul")
    private val settings = CheckinSettings.defaults(true)
    private fun at(day: Int, h: Int, m: Int = 0): Instant = LocalDateTime(2026, 12, day, h, m).toInstant(zone)
    private fun due(day: Int, h: Int, m: Int = 0, s: CheckinSettings = settings) = CheckinWindow.open(at(day, h, m), s, zone)

    @Test
    fun morningWindowRunsFromMorningTimeUpToNightTime() {
        assertNull(due(8, 7, 59))
        assertEquals(DueCheckin(CheckinSlot.MORNING, LocalDate(2026, 12, 8)), due(8, 8))
        assertEquals(DueCheckin(CheckinSlot.MORNING, LocalDate(2026, 12, 8)), due(8, 20, 59))
    }

    @Test
    fun nightWindowRunsFromNightTimeAndAfterMidnightCountsAsYesterdayEvening() {
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 8)), due(8, 21))
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 8)), due(8, 23, 59))
        // 00:30 on the 9th is still the evening of the 8th
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 8)), due(9, 0, 30))
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 8)), due(9, 3, 59))
        assertNull(due(9, 4), "the night window ends at 04:00")
        assertNull(due(9, 7, 59))
    }

    @Test
    fun theLocalDateAcrossAMonthAndYearBoundary() {
        val s = CheckinSettings.defaults(true)
        val newYear = LocalDateTime(2027, 1, 1, 1, 0).toInstant(zone)
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 31)), CheckinWindow.open(newYear, s, zone))
    }

    @Test
    fun theDayIsCountedInSeoulNotInUtc() {
        // 2026-12-08 16:30 UTC is 2026-12-09 01:30 in Seoul: still the evening of the 8th
        val utc = Instant.parse("2026-12-08T16:30:00Z")
        assertEquals(DueCheckin(CheckinSlot.NIGHT, LocalDate(2026, 12, 8)), CheckinWindow.open(utc, settings))
        val morning = Instant.parse("2026-12-08T23:30:00Z") // 08:30 on the 9th in Seoul
        assertEquals(DueCheckin(CheckinSlot.MORNING, LocalDate(2026, 12, 9)), CheckinWindow.open(morning, settings))
    }

    @Test
    fun aDisabledSlotNeverOpens() {
        val noMorning = settings.with(CheckinSlot.MORNING, CheckinSlotSetting(false, LocalTime(8, 0)))
        assertNull(due(8, 9, 0, noMorning))
        assertEquals(CheckinSlot.NIGHT, due(8, 22, 0, noMorning)?.slot)
        val noNight = settings.with(CheckinSlot.NIGHT, CheckinSlotSetting(false, LocalTime(21, 0)))
        assertNull(due(8, 22, 0, noNight))
        assertNull(due(9, 1, 0, noNight))
        assertNull(CheckinWindow.open(at(8, 12), CheckinSettings.defaults(false), zone))
    }

    @Test
    fun customTimesMoveTheWindows() {
        val s = CheckinSettings(CheckinSlotSetting(true, LocalTime(6, 30)), CheckinSlotSetting(true, LocalTime(19, 0)))
        assertNull(due(8, 6, 29, s))
        assertEquals(CheckinSlot.MORNING, due(8, 6, 30, s)?.slot)
        assertEquals(CheckinSlot.MORNING, due(8, 18, 59, s)?.slot)
        assertEquals(CheckinSlot.NIGHT, due(8, 19, 0, s)?.slot)
    }

    @Test
    fun aTappedNotificationOpensOnlyItsOwnOpenWindow() {
        assertEquals(DueCheckin(CheckinSlot.MORNING, LocalDate(2026, 12, 8)), CheckinWindow.openFor(CheckinSlot.MORNING, at(8, 10), settings, zone))
        assertNull(CheckinWindow.openFor(CheckinSlot.NIGHT, at(8, 10), settings, zone))
        assertNull(CheckinWindow.openFor(CheckinSlot.MORNING, at(8, 22), settings, zone), "the morning window is over")
    }
}
