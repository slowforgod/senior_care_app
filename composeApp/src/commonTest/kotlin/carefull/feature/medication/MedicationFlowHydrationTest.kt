package carefull.feature.medication

import carefull.contract.MealSlot
import carefull.contract.UserResult
import carefull.data.CareRepository
import carefull.data.memory.InMemoryCareStore
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * A relaunched app gets its first snapshot from the persisted store; the editor must show what was saved instead of
 * blank meal inputs and default alarm controls (otherwise one tap on Save would overwrite the real schedule).
 */
@OptIn(ExperimentalTime::class)
class MedicationFlowHydrationTest {
    private class Sequence(private var n: Int = 0) : IdGenerator {
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private val clock = FixedAppClock(Instant.parse("2026-10-06T20:00:00Z"))

    private fun TestScope.eager() = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
    private fun TestScope.vm(store: InMemoryCareStore, ids: IdGenerator = Sequence(100)) = MedicationFlowViewModel(store, clock, ids, eager())

    /** "First launch": the user fills the editor and saves; the returned store is what a restart would read back. */
    private suspend fun TestScope.firstLaunch(configure: MedicationFlowViewModel.() -> Unit): InMemoryCareStore {
        val store = InMemoryCareStore()
        val first = MedicationFlowViewModel(store, clock, Sequence(), eager())
        first.configure()
        first.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, first.state.value.success)
        return store
    }

    @Test
    fun afterRestartSavedMealTimesAndAfterMealAlarmAreShownInTheEditor() = runTest {
        val store = firstLaunch {
            onMealChanged(MealSlot.Breakfast, "08:00")
            onMealChanged(MealSlot.Lunch, "12:30")
            onMealChanged(MealSlot.Dinner, "18:30")
        }
        val relaunched = vm(store)
        relaunched.editFirstSchedule()
        val s = relaunched.state.value
        assertEquals(mapOf(MealSlot.Breakfast to "08:00", MealSlot.Lunch to "12:30", MealSlot.Dinner to "18:30"), s.mealInputs)
        assertEquals(AlarmMode.After, s.alarmMode)
        assertEquals("30", s.offsetText)
        assertEquals(6, s.snapshot.occurrences.size) // today + tomorrow of the default open-ended period
    }

    @Test
    fun beforeMealOffsetIsRestoredFromTheSavedAlarms() = runTest {
        val store = firstLaunch {
            onMealChanged(MealSlot.Breakfast, "07:05")
            onAlarmModeChanged(AlarmMode.Before)
            onOffsetChanged("45")
        }
        val s = vm(store).also { it.editFirstSchedule() }.state.value
        assertEquals(mapOf(MealSlot.Breakfast to "07:05"), s.mealInputs)
        assertEquals(AlarmMode.Before, s.alarmMode)
        assertEquals("45", s.offsetText)
    }

    @Test
    fun fixedTimeAlarmIsRestored() = runTest {
        val store = firstLaunch {
            onAlarmModeChanged(AlarmMode.Fixed)
            onFixedTimeChanged("21:00")
        }
        val s = vm(store).also { it.editFirstSchedule() }.state.value
        assertEquals(AlarmMode.Fixed, s.alarmMode)
        assertEquals("21:00", s.fixedTimeText)
        assertEquals(emptyMap(), s.mealInputs)
    }

    @Test
    fun hydrationHappensOnceAndNeverOverwritesLaterEdits() = runTest {
        val store = firstLaunch { onMealChanged(MealSlot.Breakfast, "08:00") }
        val relaunched = vm(store)
        relaunched.onMealChanged(MealSlot.Breakfast, "09:15")
        // another snapshot arrives (a second change of the stored schedule): the draft stays as the user left it
        val other = MedicationFlowViewModel(store, clock, Sequence(500), eager())
        other.onMealChanged(MealSlot.Breakfast, "08:00")
        other.onMealChanged(MealSlot.Lunch, "12:00")
        other.save()
        advanceUntilIdle()
        assertEquals("09:15", relaunched.state.value.mealInputs[MealSlot.Breakfast])
        assertEquals(null, relaunched.state.value.mealInputs[MealSlot.Lunch])
        assertEquals(2, relaunched.state.value.snapshot.meals.size)
    }

    /** Repository whose first snapshot is held back until [release], like a slow first read of the encrypted store. */
    private class Delayed(private val inner: InMemoryCareStore) : CareRepository {
        private val gate = CompletableDeferred<Unit>()
        var writes = 0
        fun release() = gate.complete(Unit)
        override fun observeSnapshot(): Flow<CareSnapshot> = flow { gate.await(); emitAll(inner.observeSnapshot()) }
        override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult { writes++; return inner.saveSchedule(command) }
        override suspend fun recordResult(command: RecordResultCommand): MutationResult { writes++; return inner.recordResult(command) }
        override suspend fun deleteSchedule(command: carefull.domain.care.DeleteScheduleCommand): MutationResult { writes++; return inner.deleteSchedule(command) }
        override suspend fun deleteAll(command: DeleteAllCommand): MutationResult { writes++; return inner.deleteAll(command) }
    }

    @Test
    fun noEditorResultOrDeleteActionReachesTheDraftOrRepositoryBeforeTheFirstSnapshot() = runTest {
        val store = firstLaunch {
            onMealChanged(MealSlot.Breakfast, "08:00")
            onMealChanged(MealSlot.Lunch, "12:30")
            onAlarmModeChanged(AlarmMode.Before)
            onOffsetChanged("45")
        }
        val repository = Delayed(store)
        val relaunched = MedicationFlowViewModel(repository, clock, Sequence(100), eager())
        assertFalse(relaunched.state.value.hydrated)
        val before = relaunched.state.value

        relaunched.onMealChanged(MealSlot.Breakfast, "10:00")
        relaunched.onAlarmModeChanged(AlarmMode.Fixed)
        relaunched.onOffsetChanged("5")
        relaunched.onFixedTimeChanged("21:00")
        relaunched.save()
        relaunched.openOccurrence("00000000-0000-4000-8000-000000000999")
        relaunched.selectResult(UserResult.Taken)
        relaunched.requestDeleteAll()
        relaunched.confirmDeleteAll()
        advanceUntilIdle()

        assertEquals(before, relaunched.state.value)
        assertEquals(0, repository.writes)

        repository.release()
        advanceUntilIdle()
        relaunched.editFirstSchedule() // opening the schedule shows what was saved
        val s = relaunched.state.value
        assertTrue(s.hydrated)
        assertEquals(mapOf(MealSlot.Breakfast to "08:00", MealSlot.Lunch to "12:30"), s.mealInputs) // persisted draft is shown first
        assertEquals(AlarmMode.Before, s.alarmMode)
        assertEquals("45", s.offsetText)
        assertEquals(0, repository.writes)

        relaunched.onMealChanged(MealSlot.Breakfast, "09:00") // editing is enabled only now
        assertEquals("09:00", relaunched.state.value.mealInputs[MealSlot.Breakfast])
        relaunched.save()
        advanceUntilIdle()
        assertEquals(1, repository.writes)
        assertEquals(UiMessage.SaveSucceeded, relaunched.state.value.success)
    }

    @Test
    fun anEmptyStoreIsHydratedToo() = runTest {
        val repository = Delayed(InMemoryCareStore())
        val vm = MedicationFlowViewModel(repository, clock, Sequence(), eager())
        assertFalse(vm.state.value.hydrated)
        repository.release()
        advanceUntilIdle()
        assertTrue(vm.state.value.hydrated)
    }
}
