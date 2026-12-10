package carefull.feature.medication

import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.care.CareSnapshot
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class MedicationFlowViewModelTest {
    private class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    // 2026-10-07 05:00 KST: before every occurrence of the day.
    private val clock = FixedAppClock(Instant.parse("2026-10-06T20:00:00Z"))

    // backgroundScope work is invisible to advanceUntilIdle, so the view model gets an eager foreground test scope.
    private fun TestScope.vm(store: InMemoryCareStore) =
        MedicationFlowViewModel(store, clock, Sequence(), CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()))

    private fun MedicationFlowViewModel.fillMeals() {
        onMealChanged(MealSlot.Breakfast, "08:00")
        onMealChanged(MealSlot.Lunch, "12:30")
        onMealChanged(MealSlot.Dinner, "18:30")
    }

    @Test
    fun mealsToAlarmToTodayToResultFlowReadsBackFromRepository() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
        assertNull(vm.state.value.error)
        // The default period has no end: today's three doses and tomorrow's three are planned.
        assertEquals(6, vm.state.value.snapshot.occurrences.size)
        val today = vm.state.value.snapshot.occurrences.take(3)
        assertEquals(listOf("08:30", "13:00", "19:00"), today.map { formatLocalTime(it) })

        vm.openOccurrence(today.first().recordId)
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        val answered = vm.state.value.snapshot.occurrences.first()
        assertEquals(SystemStatus.Responded, answered.systemStatus)
        assertEquals(UserResult.Taken, answered.userResult)
        assertEquals(UiMessage.ResultSucceeded, vm.state.value.success)
    }

    @Test
    fun samePressedResultIsNotRecordedAgainButADifferentOneIsACorrection() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.snapshot.occurrences.first().recordId
        vm.openOccurrence(id)
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        val afterFirst = store.pending(1000).size
        vm.openOccurrence(id)
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        assertEquals(afterFirst, store.pending(1000).size, "same result must not write again")
        assertEquals(UiMessage.AlreadyTaken, vm.state.value.error)
        assertEquals("이미 '약 먹음'으로 기록했어요.", messageText(UiMessage.AlreadyTaken))
        assertEquals(UserResult.Taken, vm.state.value.snapshot.occurrences.first().userResult)
        vm.openOccurrence(id)
        vm.selectResult(UserResult.Skipped)
        advanceUntilIdle()
        assertTrue(store.pending(1000).size > afterFirst, "a different result is recorded as a correction")
        assertEquals(UserResult.Skipped, vm.state.value.snapshot.occurrences.first().userResult)
        assertEquals(UiMessage.ResultSucceeded, vm.state.value.success)
    }

    @Test
    fun sameResultIsRecordedAfterTheFirstWriteFailed() = runTest {
        var failResult = false
        val store = InMemoryCareStore { _, _ -> if (failResult) throw IllegalStateException("write failed") }
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.snapshot.occurrences.first().recordId
        vm.openOccurrence(id)
        failResult = true
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        assertEquals(UiMessage.ResultFailed, vm.state.value.error)
        failResult = false
        vm.openOccurrence(id)
        vm.selectResult(UserResult.Taken) // nothing was stored, so this is not "already recorded"
        advanceUntilIdle()
        assertEquals(UiMessage.ResultSucceeded, vm.state.value.success)
        assertEquals(UserResult.Taken, vm.state.value.snapshot.occurrences.first().userResult)
    }

    @Test
    fun skippedAndUnsureSamePressesGetTheirOwnAlreadyMessages() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val ids = vm.state.value.snapshot.occurrences.take(2).map { it.recordId }
        listOf(
            Triple(ids[0], UserResult.Skipped, UiMessage.AlreadySkipped to "이미 '약 안 먹음'으로 기록했어요."),
            Triple(ids[1], UserResult.Unsure, UiMessage.AlreadyUnsure to "이미 '기억이 안남'으로 기록했어요."),
        ).forEach { (id, result, expected) ->
            vm.openOccurrence(id)
            vm.selectResult(result)
            advanceUntilIdle()
            val writes = store.pending(1000).size
            vm.openOccurrence(id)
            vm.selectResult(result)
            advanceUntilIdle()
            assertEquals(writes, store.pending(1000).size)
            assertEquals(expected.first, vm.state.value.error)
            assertEquals(expected.second, messageText(expected.first))
        }
    }

    @Test
    fun openingAnOccurrenceChangesNothingInTheRepository() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val before = vm.state.value.snapshot
        val pendingBefore = store.pending(100)
        vm.openOccurrence(before.occurrences.first().recordId)
        advanceUntilIdle()
        assertEquals(before, vm.state.value.snapshot)
        assertEquals(pendingBefore, store.pending(100))
        val o = vm.state.value.snapshot.occurrences.first()
        assertEquals(SystemStatus.Scheduled, o.systemStatus)
        assertNull(o.userResult)
        assertEquals(1, o.revision)
        assertNotNull(vm.state.value.selectedOccurrenceId)
    }

    @Test
    fun saveFailureShowsErrorNeverSuccessAndLeavesNoPartialData() = runTest {
        var fail = true
        val store = InMemoryCareStore { _, _ -> if (fail) throw IllegalStateException("disk full") }
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveFailed, vm.state.value.error)
        assertNull(vm.state.value.success)
        assertEquals(CareSnapshot.Empty, vm.state.value.snapshot)
        assertTrue(store.pending(100).isEmpty())
        // retry of the same action reuses the same command and now succeeds exactly once
        fail = false
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
        assertEquals(6, vm.state.value.snapshot.occurrences.size) // today + tomorrow
        val pending = store.pending(100)
        assertEquals(pending.size, pending.map { it.eventId }.toSet().size)
    }

    @Test
    fun relativeAlarmWithoutAnyMealTimeIsBlockedByValidation() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.MealTimeMissing, vm.state.value.error)
        assertNull(vm.state.value.success)
        assertTrue(store.pending(100).isEmpty())
    }

    @Test
    fun malformedInputsAreValidationMessages() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.onMealChanged(MealSlot.Breakfast, "8시")
        vm.save()
        assertEquals(UiMessage.MealTimeInvalid, vm.state.value.error)
        vm.onMealChanged(MealSlot.Breakfast, "08:00")
        vm.onOffsetChanged("abc")
        vm.save()
        assertEquals(UiMessage.OffsetInvalid, vm.state.value.error)
        vm.onAlarmModeChanged(AlarmMode.Before) // 식후 0분 is 식후 즉시 now (AC-11); before a meal it is still invalid
        vm.onOffsetChanged("0")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.OffsetInvalid, vm.state.value.error)
        vm.onAlarmModeChanged(AlarmMode.Fixed)
        vm.onFixedTimeChanged("25:00")
        vm.save()
        assertEquals(UiMessage.FixedTimeInvalid, vm.state.value.error)
        assertTrue(store.pending(100).isEmpty())
    }

    @Test
    fun fixedTimeAlarmCanBeSavedWithoutMealTimes() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.onAlarmModeChanged(AlarmMode.Fixed)
        vm.onFixedTimeChanged("21:00")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
        assertEquals(listOf("21:00", "21:00"), vm.state.value.snapshot.occurrences.map { formatLocalTime(it) }) // today + tomorrow
    }

    @Test
    fun resultFailureKeepsScheduledStateAndShowsError() = runTest {
        var failResult = false
        val store = InMemoryCareStore { _, _ -> if (failResult) throw IllegalStateException("write failed") }
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.snapshot.occurrences.first().recordId
        vm.openOccurrence(id)
        failResult = true
        vm.selectResult(UserResult.Skipped)
        advanceUntilIdle()
        assertEquals(UiMessage.ResultFailed, vm.state.value.error)
        assertEquals(SystemStatus.Scheduled, vm.state.value.snapshot.occurrences.first().systemStatus)
        assertNull(vm.state.value.success)
    }

    @Test
    fun deleteAllClearsDraftSelectionAndSnapshot() = runTest {
        val store = InMemoryCareStore()
        val vm = vm(store)
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        vm.openOccurrence(vm.state.value.snapshot.occurrences.first().recordId)
        vm.requestDeleteAll()
        assertTrue(vm.state.value.confirmingDelete)
        vm.confirmDeleteAll()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(UiMessage.DeleteSucceeded, s.success)
        assertTrue(s.snapshot.occurrences.isEmpty() && s.snapshot.meals.isEmpty())
        assertTrue(s.mealInputs.isEmpty())
        assertNull(s.selectedOccurrenceId)
    }
}
