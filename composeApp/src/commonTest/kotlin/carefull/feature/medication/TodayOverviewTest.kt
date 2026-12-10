package carefull.feature.medication

import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.care.OccurrenceEntry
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

    @Test
    fun overviewLineHasTimeAndStatusInWords() {
        assertEquals("08:30 · 예정", overviewLine(occ("a", at(8, 30))))
        assertEquals("13:00 · 약 먹음", overviewLine(occ("b", at(13, 0), SystemStatus.Responded, UserResult.Taken)))
        assertEquals("21:00 · 아직 기록 안 함", overviewLine(occ("c", at(21, 0), SystemStatus.NoResponse)))
    }
}
