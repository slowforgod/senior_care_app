package carefull.feature.medication

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MedicationPeriod
import carefull.feature.medication.alarm.AnsweredDose
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.PlannedNotification
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The state API the envelope screens (T5) build on: create, list, answer per envelope, delete one (AC-13, AC-14, AC-17..19). */
@OptIn(ExperimentalTime::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EnvelopeViewModelTest {
    private class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    private class Recorder : MedicationNotifier {
        val calls = mutableListOf<String>()
        var plan: List<PlannedNotification> = emptyList()
        override suspend fun permission() = NotificationPermission.Granted
        override suspend fun requestPermission() = NotificationPermission.Granted
        override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan; calls += "replaceAll" }
        override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) { calls += "removeDeliveredFor" }
        override suspend fun removeDeliveredForKeys(alarmKeys: Set<String>) { calls += "removeDeliveredForKeys:${alarmKeys.size}" }
        override fun openSettings() = Unit
    }

    private val clock = FixedAppClock(Instant.parse("2026-12-02T01:00:00Z")) // 10:00 KST
    private val today = LocalDate(2026, 12, 2)
    private val meals = mapOf(MealSlot.Lunch to LocalTime(12, 30))
    private val afterLunch = AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Lunch, 30)

    private fun TestScope.setUp(store: InMemoryCareStore, notifier: Recorder): MedicationFlowViewModel {
        val ids = Sequence()
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val coordinator = MedicationAlarmCoordinator(store, store, notifier, clock, ids)
        return MedicationFlowViewModel(store, clock, ids, scope, alarms = coordinator)
    }

    @Test
    fun createAnswerAndDeleteEnvelopes() = runTest {
        val store = InMemoryCareStore()
        val notifier = Recorder()
        val vm = setUp(store, notifier)
        advanceUntilIdle()
        assertEquals(emptyList(), notifier.calls, "nothing is scheduled before an envelope is saved (AC-13)")

        vm.createEnvelope(MedicationPeriod(today, LocalDate(2026, 12, 8)), meals, listOf(afterLunch))
        advanceUntilIdle()
        vm.createEnvelope(MedicationPeriod(today, null), meals, listOf(afterLunch))
        advanceUntilIdle()
        assertEquals(listOf(1, 2), vm.activeEnvelopes().map { it.labelNumber })
        assertEquals(emptyList(), vm.pastEnvelopes())
        assertTrue(notifier.plan.any { it.body == "약 드실 시간이에요 · 약봉투 1, 약봉투 2" && !it.answerable })

        val group = vm.todayDoses().single()
        assertEquals(LocalTime(13, 0), group.time)
        assertEquals(listOf("약봉투 1", "약봉투 2"), group.items.map { it.label })
        vm.recordDose(group.items[1].occurrenceRecordId, UserResult.Skipped)
        advanceUntilIdle()
        val answered = vm.todayDoses().single().items
        assertEquals(listOf(SystemStatus.Scheduled, SystemStatus.Responded), answered.map { it.systemStatus }, "only 약봉투 2 is answered (AC-14)")

        val first = vm.activeEnvelopes().first()
        notifier.calls.clear()
        vm.deleteEnvelope(first.scheduleId)
        advanceUntilIdle()
        assertEquals(listOf(2), store.observeSnapshot().first().envelopes.map { it.labelNumber })
        assertEquals(listOf("replaceAll", "removeDeliveredFor", "removeDeliveredForKeys:1"), notifier.calls, "records first, then its notifications")
        assertEquals(3, store.observeSnapshot().first().nextLabelNumber, "약봉투 1 is not used again")
    }
}
