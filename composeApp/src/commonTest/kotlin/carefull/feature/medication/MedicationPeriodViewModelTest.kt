package carefull.feature.medication

import carefull.domain.care.firstPeriod
import carefull.contract.MealSlot
import carefull.data.memory.InMemoryCareStore
import carefull.domain.care.MedicationPeriod
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Period → meals → alarm (2026-12-02): the draft, its validation, and hydration after a relaunch. */
@OptIn(ExperimentalTime::class)
class MedicationPeriodViewModelTest {
    private class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private val clock = FixedAppClock(Instant.parse("2026-12-02T01:00:00Z")) // 10:00 KST
    private val today = LocalDate(2026, 12, 2)

    private fun TestScope.vm(store: InMemoryCareStore) =
        MedicationFlowViewModel(store, clock, Sequence(), CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()))

    @Test
    fun startDefaultsToTodayWithNoEndAndSavesThePeriod() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        advanceUntilIdle()
        assertEquals(today, vm.state.value.periodStart)
        assertTrue(vm.state.value.noEndDate)
        vm.onMealChanged(MealSlot.Dinner, "18:30")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
        assertEquals(MedicationPeriod(today, null), vm.state.value.snapshot.firstPeriod)
    }

    @Test
    fun typedDaysBecomeAnInclusiveEndDateAndInvalidDaysAreRejected() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        advanceUntilIdle()
        vm.onPeriodStartShift(1)
        vm.onPeriodDaysChanged("7")
        assertEquals(LocalDate(2026, 12, 9), vm.draftEndDate())
        vm.onMealChanged(MealSlot.Lunch, "12:00")
        vm.save()
        advanceUntilIdle()
        assertEquals(MedicationPeriod(LocalDate(2026, 12, 3), LocalDate(2026, 12, 9)), vm.state.value.snapshot.firstPeriod)

        vm.onPeriodDaysChanged("0")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.PeriodDaysInvalid, vm.state.value.error)
        assertNull(vm.draftEndDate())
    }

    @Test
    fun relaunchShowsTheSavedPeriod() = runTest {
        val store = InMemoryCareStore()
        val first = vm(store)
        advanceUntilIdle()
        first.onPeriodDaysChanged("14")
        first.onMealChanged(MealSlot.Breakfast, "08:00")
        first.save()
        advanceUntilIdle()
        val second = vm(store)
        advanceUntilIdle()
        second.editFirstSchedule()
        assertEquals(today, second.state.value.periodStart)
        assertEquals("14", second.state.value.periodDaysText)
        assertEquals(false, second.state.value.noEndDate)
    }
}
