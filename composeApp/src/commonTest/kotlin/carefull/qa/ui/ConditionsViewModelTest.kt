package carefull.qa.ui

import carefull.fixtures.FixedAppClock
import carefull.qa.history.InMemoryQaHistoryStore
import carefull.qa.history.QaHistoryStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class ConditionsViewModelTest {
    private val clock = FixedAppClock(Instant.parse("2026-11-30T05:00:00Z"))

    @Test
    fun toggleSavesAndFeedsRetrieval() = runTest {
        val store = InMemoryQaHistoryStore()
        val registered = RegisteredConditions()
        val vm = ConditionsViewModel(store, registered, clock, this)
        vm.load(); advanceUntilIdle()
        assertEquals(emptySet(), vm.state.value.selected)

        vm.toggle("hypertension"); advanceUntilIdle()
        assertEquals(setOf("hypertension"), store.conditions())
        assertEquals(setOf("hypertension"), registered.codes)
        assertEquals(ConditionsMessage.Saved, vm.state.value.message)

        vm.toggle("diabetes"); advanceUntilIdle()
        assertEquals(setOf("hypertension"), store.conditions(), "only v1 options can be registered")

        vm.toggle("hypertension"); advanceUntilIdle()
        assertEquals(emptySet(), registered.codes)
    }

    @Test
    fun loadIgnoresUnknownCodesAndSaveFailureKeepsTheOldChoice() = runTest {
        val base = InMemoryQaHistoryStore().also { it.setConditions(setOf("hypertension", "old_code"), clock.now()) }
        val failing = object : QaHistoryStore by base {
            override suspend fun setConditions(codes: Set<String>, now: Instant) = error("disk full")
        }
        val registered = RegisteredConditions()
        val vm = ConditionsViewModel(failing, registered, clock, this)
        vm.load(); advanceUntilIdle()
        assertEquals(setOf("hypertension"), registered.codes)
        vm.toggle("hypertension"); advanceUntilIdle()
        assertEquals(ConditionsMessage.SaveFailed, vm.state.value.message)
        assertEquals(setOf("hypertension"), vm.state.value.selected)
        assertEquals(setOf("hypertension"), registered.codes)
    }
}
