package carefull.qa.history

import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The 7-day retention job, kept when the "지난 대화" screen was removed (현 2026-12-14). */
@OptIn(ExperimentalTime::class)
class QaHistoryRetentionTest {
    private val t0 = Instant.parse("2026-12-14T00:00:00Z")

    private fun turn(id: String, at: Instant) = QaTurn(id, at, "q", QaInput.TEXT, listOf(StoredSegment.General("a")), "completed", "r", "b")

    @Test
    fun purgesAtStartThenOnceADayAndSurvivesAFailedRun() = runTest {
        val clock = FixedAppClock(t0)
        val purges = mutableListOf<Instant>()
        var failNext = false
        val inner = InMemoryQaHistoryStore()
        val store = object : QaHistoryStore by inner {
            override suspend fun purgeExpired(now: Instant): Int {
                purges += now
                if (failNext) { failNext = false; throw IllegalStateException("disk") }
                return inner.purgeExpired(now)
            }
        }
        inner.saveTurn(turn("old", t0 - QaRetention.TURN_RETENTION - 1.hours), emptyList())
        inner.saveTurn(turn("new", t0), emptyList())

        val job = startQaHistoryRetention(store, clock, backgroundScope)
        runCurrent()
        assertEquals(listOf(t0), purges, "runs at start")
        assertEquals(listOf("new"), inner.turns(t0 - 30.days).map { it.id }, "the expired turn is deleted")

        failNext = true
        clock.instant = t0 + 1.days
        advanceTimeBy(1.days + 1.hours)
        assertEquals(2, purges.size, "a day later it runs again (and fails)")
        clock.instant = t0 + 2.days
        advanceTimeBy(1.days)
        assertEquals(3, purges.size, "a failed run does not stop the loop")
        job.cancel()
    }
}
