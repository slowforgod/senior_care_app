package carefull.feature.medication

import carefull.app.AppContainer
import carefull.domain.care.MedicationPeriod
import carefull.app.GraphMode
import carefull.app.StorageHolder
import carefull.app.StorageOpenResult
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.UserResult
import carefull.data.CareRepository
import carefull.data.memory.InMemoryCareStore
import carefull.data.sql.CommitDisposition
import carefull.data.sql.StorageUnavailableException
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.CareSnapshot
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.SaveScheduleCommand
import carefull.fixtures.FixedAppClock
import carefull.platform.PersistenceFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class MedicationFlowStorageStateTest {
    private class Sequence(private var n: Int = 0) : IdGenerator {
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private val clock = FixedAppClock(Instant.parse("2026-10-06T20:00:00Z"))
    private fun TestScope.eager() = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())

    /** Counts calls and can be told to fail like a broken store. */
    private class Probe(private val inner: InMemoryCareStore, var failWith: Throwable? = null) : CareRepository {
        var calls = 0
        override fun observeSnapshot(): Flow<CareSnapshot> = inner.observeSnapshot()
        override suspend fun saveSchedule(command: SaveScheduleCommand): MutationResult { calls++; failWith?.let { throw it }; return inner.saveSchedule(command) }
        override suspend fun recordResult(command: RecordResultCommand): MutationResult { calls++; failWith?.let { throw it }; return inner.recordResult(command) }
        override suspend fun deleteAll(command: DeleteAllCommand): MutationResult { calls++; failWith?.let { throw it }; return inner.deleteAll(command) }
        override suspend fun saveMealTimes(command: carefull.domain.care.SaveMealTimesCommand): MutationResult { calls++; failWith?.let { throw it }; return inner.saveMealTimes(command) }
        override suspend fun deleteSchedule(command: carefull.domain.care.DeleteScheduleCommand): MutationResult { calls++; failWith?.let { throw it }; return inner.deleteSchedule(command) }
    }

    private fun MedicationFlowViewModel.fillMeals() {
        onMealChanged(MealSlot.Breakfast, "08:00")
        onMealChanged(MealSlot.Lunch, "12:30")
    }

    @Test
    fun storageThatCouldNotBeOpenedDisablesEveryWriteAndClaimsNothing() = runTest {
        val container = AppContainer.unavailable(PersistenceFailure.KeyMissing, clock, Sequence(), eager())
        val vm = container.medicationFlow
        assertEquals(GraphMode.EncryptedDevice, container.mode)
        assertEquals(UiMessage.StorageUnavailable, vm.state.value.error)
        assertTrue(vm.state.value.storageUnavailable)
        vm.onMealChanged(MealSlot.Breakfast, "08:00") // ignored while unavailable
        vm.save()
        vm.requestDeleteAll()
        vm.confirmDeleteAll()
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        assertNull(vm.state.value.success)
        assertTrue(vm.state.value.mealInputs.isEmpty())
        assertEquals(CareSnapshot.Empty, vm.state.value.snapshot)
        assertFailsWith<StorageUnavailableException> { container.repository.saveSchedule(SaveScheduleCommand("00000000-0000-4000-8000-000000000001", 0, clock.now(), LocalDate(2026, 10, 7), TimeZone.UTC, emptyMap(), emptyList(), MedicationPeriod(LocalDate(2026, 10, 7), null))) }
    }

    @Test
    fun committedButUnavailableStopsWritingWithoutSuccessOrRetry() = runTest {
        val probe = Probe(InMemoryCareStore())
        val vm = MedicationFlowViewModel(probe, clock, Sequence(), eager())
        vm.fillMeals()
        vm.save()
        advanceUntilIdle()
        val occurrence = vm.state.value.snapshot.occurrences.first().recordId
        vm.openOccurrence(occurrence)
        probe.failWith = StorageUnavailableException(PersistenceFailure.BackupExclusionFailed, CommitDisposition.Committed)
        val callsBefore = probe.calls
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()
        assertEquals(callsBefore + 1, probe.calls)
        val s = vm.state.value
        assertEquals(UiMessage.StorageUnavailable, s.error)
        assertNull(s.success)
        assertTrue(s.storageUnavailable)
        // no ordinary retry: every later action is refused before reaching the repository
        vm.selectResult(UserResult.Taken)
        vm.save()
        vm.confirmDeleteAll()
        advanceUntilIdle()
        assertEquals(callsBefore + 1, probe.calls)
    }

    @Test
    fun confirmedRollbackStaysAnOrdinaryRetryableFailure() = runTest {
        val probe = Probe(InMemoryCareStore())
        val vm = MedicationFlowViewModel(probe, clock, Sequence(), eager())
        vm.fillMeals()
        probe.failWith = carefull.domain.care.PersistenceException("commit")
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveFailed, vm.state.value.error)
        assertTrue(!vm.state.value.storageUnavailable)
        probe.failWith = null
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
    }

    @Test
    fun independentSavedAlarmsRequireAnExplicitChoiceBeforeSaving() = runTest {
        val store = InMemoryCareStore()
        val meals = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 30))
        val mixed = SaveScheduleCommand(
            "00000000-0000-4000-8000-0000000000aa", 0, clock.now(), LocalDate(2026, 10, 7), TimeZone.of("Asia/Seoul"), meals,
            listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30), AlarmSetting.Relative(AlarmType.BeforeMeal, MealSlot.Lunch, 45)),
            MedicationPeriod(LocalDate(2026, 10, 7), null),
        )
        assertTrue(store.saveSchedule(mixed) is MutationResult.Success)
        val vm = MedicationFlowViewModel(store, clock, Sequence(100), eager())
        assertTrue(vm.state.value.alarmReviewNeeded)
        assertEquals(mapOf(MealSlot.Breakfast to "08:00", MealSlot.Lunch to "12:30"), vm.state.value.mealInputs)
        assertEquals(2, vm.state.value.snapshot.alarms.size)
        val pendingBefore = store.pending(100)
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.AlarmReviewNeeded, vm.state.value.error)
        assertEquals(pendingBefore, store.pending(100)) // nothing was overwritten with defaults
        vm.onAlarmModeChanged(AlarmMode.Before)
        assertTrue(!vm.state.value.alarmReviewNeeded)
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success)
    }

    @Test
    fun deleteAllResetsEveryDraftFieldIncludingTheAlarmControls() = runTest {
        val store = InMemoryCareStore()
        val vm = MedicationFlowViewModel(store, clock, Sequence(), eager())
        vm.fillMeals()
        vm.onAlarmModeChanged(AlarmMode.Before)
        vm.onOffsetChanged("45")
        vm.save()
        advanceUntilIdle()
        vm.requestDeleteAll()
        vm.confirmDeleteAll()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(AlarmMode.After, s.alarmMode)
        assertEquals("30", s.offsetText)
        assertEquals("", s.fixedTimeText)
        assertTrue(s.mealInputs.isEmpty() && !s.confirmingDelete && s.selectedOccurrenceId == null)
    }

    @Test
    fun cancellingTheDeleteConfirmationTouchesNoRepository() = runTest {
        val probe = Probe(InMemoryCareStore())
        val vm = MedicationFlowViewModel(probe, clock, Sequence(), eager())
        vm.requestDeleteAll()
        vm.cancelDeleteAll()
        advanceUntilIdle()
        assertEquals(0, probe.calls)
        assertTrue(!vm.state.value.confirmingDelete)
    }

    @Test
    fun inMemoryGraphIsOnlyBuiltByTheExplicitDemoFactory() = runTest {
        val demo = AppContainer.inMemoryDemo(clock, Sequence(), eager())
        assertEquals(GraphMode.InMemoryDemo, demo.mode)
        val supplied = InMemoryCareStore()
        val device = AppContainer(GraphMode.EncryptedDevice, supplied, clock, Sequence(), eager())
        assertSame(supplied, device.repository)
    }

    @Test
    fun storageHolderOpensOncePerLifetimeAndReopensAfterClose() = runTest {
        var opened = 0
        var closed = 0
        val holder = StorageHolder {
            opened++
            StorageOpenResult.Ready(InMemoryCareStore(), "test") { closed++ }
        }
        val lease = holder.lease()
        val first = lease.get()
        assertSame(first, lease.get())
        assertEquals(1, opened)
        lease.release()
        assertEquals(1, closed)
        holder.lease().get()
        assertEquals(2, opened)
    }
}
