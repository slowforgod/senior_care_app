package carefull.feature.medication

import carefull.domain.care.allAlarms
import carefull.data.memory.InMemoryCareStore
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 현 2026-12-07: choose the doses a day first, then "알림받을 시간" (one to start, "시간 추가" for more). */
@OptIn(ExperimentalTime::class)
class MedicationTimesFlowTest {
    private class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private val clock = FixedAppClock(Instant.parse("2026-10-06T20:00:00Z")) // 05:00 KST

    // One id sequence for the whole test: a relaunched app never reuses an operation id.
    private val ids = Sequence()

    private fun TestScope.vm(store: InMemoryCareStore) =
        MedicationFlowViewModel(store, clock, ids, CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()))

    @Test
    fun startsWithOneDoseAndOneEmptyTime() = runTest {
        val vm = vm(InMemoryCareStore())
        advanceUntilIdle()
        assertEquals(1, vm.doseCountOf())
        assertEquals(listOf(""), vm.timesOf())
    }

    @Test
    fun timeCannotBeAddedBeyondTheChosenCountAndShrinkingDropsTimes() = runTest {
        val vm = vm(InMemoryCareStore())
        advanceUntilIdle()
        vm.onAddTime()
        assertEquals(listOf(""), vm.timesOf(), "one dose a day: no second time")
        vm.onDoseCountChanged(3)
        vm.onAddTime(); vm.onAddTime(); vm.onAddTime()
        assertEquals(3, vm.timesOf().size)
        vm.onTimeChanged(2, "21:00")
        vm.onDoseCountChanged(2)
        assertEquals(listOf("", ""), vm.timesOf())
        vm.onDoseCountChanged(99)
        assertEquals(MAX_DOSES_PER_DAY, vm.doseCountOf())
        vm.onDoseCountChanged(0)
        assertEquals(1, vm.doseCountOf())
    }

    @Test
    fun saveNeedsEveryTimeForTheChosenCountAndRejectsDuplicates() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        advanceUntilIdle()
        vm.onDoseCountChanged(2)
        vm.onTimeChanged(0, "08:00")
        vm.save()
        assertEquals(UiMessage.TimesIncomplete, vm.state.value.error)
        vm.onAddTime()
        vm.onTimeChanged(1, "08:00")
        vm.save()
        assertEquals(UiMessage.TimesDuplicate, vm.state.value.error)
        vm.onTimeChanged(1, "25:00")
        vm.save()
        assertEquals(UiMessage.FixedTimeInvalid, vm.state.value.error)
        assertTrue(store.pending(100).isEmpty(), "nothing written for invalid input")
    }

    @Test
    fun savedTimesBecomeFixedAlarmsAndReloadAsTheSameCountAndTimes() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        advanceUntilIdle()
        vm.onDoseCountChanged(2)
        vm.onTimeChanged(0, "21:00")
        vm.onAddTime()
        vm.onTimeChanged(1, "08:00")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
        // no meal times are stored for this schedule; two fixed alarms, today and tomorrow
        assertTrue(vm.state.value.snapshot.meals.isEmpty())
        assertEquals(listOf("08:00", "21:00"), vm.state.value.snapshot.occurrences.map { formatLocalTime(it) }.distinct())

        val relaunched = vm(store)
        advanceUntilIdle()
        relaunched.editFirstSchedule()
        assertEquals(2, relaunched.doseCountOf())
        assertEquals(listOf("08:00", "21:00"), relaunched.timesOf())
    }

    @Test
    fun savingAgainWithoutTouchingTheTimesKeepsThemAndNeedsNoReview() = runTest {
        val store = InMemoryCareStore()
        val first = vm(store)
        advanceUntilIdle()
        first.onDoseCountChanged(2)
        first.onTimeChanged(0, "08:00")
        first.onAddTime()
        first.onTimeChanged(1, "21:00")
        first.save()
        advanceUntilIdle()

        val again = vm(store)
        advanceUntilIdle()
        again.editFirstSchedule()
        assertTrue(!again.state.value.alarmReviewNeeded)
        again.onPeriodDaysChanged("7") // only the period changes
        again.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, again.state.value.success, "error=${again.state.value.error}")
        assertEquals(listOf("08:00", "21:00"), again.timesOf())
        assertEquals(2, again.state.value.snapshot.allAlarms.size)
    }
}
