package carefull.feature.medication

import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MAX_RUNNING_SCHEDULES
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.MutationResult
import carefull.domain.care.SaveScheduleCommand
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * "내 복약 일정" (multi-schedule design §6): the draft of a new or edited schedule, the list the screen shows, the
 * five-running limit, ended schedules and the confirmed delete (AC-01, 02, 03, 04, 05, 06).
 */
@OptIn(ExperimentalTime::class)
class MedicationSchedulesViewModelTest {
    private class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    // 2026-10-07 05:00 KST
    private val clock = FixedAppClock(Instant.parse("2026-10-06T20:00:00Z"))
    private val today = LocalDate(2026, 10, 7)
    private val ids = Sequence()

    private fun TestScope.vm(store: InMemoryCareStore) =
        MedicationFlowViewModel(store, clock, ids, CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob()))

    /** "새 복약 일정 추가" → one dose at [time] (optionally [days] long) → 저장. */
    private fun TestScope.addSchedule(vm: MedicationFlowViewModel, time: String, days: String? = null) {
        assertTrue(vm.startNewSchedule(), "the add button must open the editor")
        vm.onTimeChanged(0, time)
        if (days != null) vm.onPeriodDaysChanged(days)
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.SaveSucceeded, vm.state.value.success, "error=${vm.state.value.error}")
    }

    // ---- AC-01 ------------------------------------------------------------------------------------------------------

    @Test
    fun withoutSchedulesTheListIsEmptyAndAddingIsOffered() = runTest {
        val vm = vm(InMemoryCareStore(today = { today }))
        advanceUntilIdle()
        assertTrue(vm.state.value.hydrated)
        assertEquals(emptyList(), vm.state.value.snapshot.schedules)
        assertEquals(0, vm.runningScheduleCount(vm.state.value.snapshot))
        assertNull(vm.state.value.editing, "the first draft is a new schedule")
        assertTrue(vm.startNewSchedule())
    }

    // ---- AC-02 ------------------------------------------------------------------------------------------------------

    @Test
    fun addingASecondScheduleLeavesTheFirstUntouched() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        addSchedule(vm, "08:00", days = "5")
        val first = vm.state.value.snapshot.schedules.single()
        assertEquals("일정 1 · 10월 7일부터 5일", scheduleTitle(first))
        assertEquals(listOf("08:00"), scheduleAlarmTimes(vm.state.value.snapshot, first))

        addSchedule(vm, "21:30")
        val schedules = vm.state.value.snapshot.schedules
        assertEquals(listOf(1, 2), schedules.map { it.no })
        assertEquals(first, schedules[0], "the existing schedule is not changed by adding another")
        assertEquals("일정 2 · 10월 7일부터 (종료일 없음)", scheduleTitle(schedules[1]))
        assertEquals(listOf("21:30"), scheduleAlarmTimes(vm.state.value.snapshot, schedules[1]))
        assertEquals(2, vm.runningScheduleCount(vm.state.value.snapshot))
    }

    @Test
    fun aNewScheduleDraftStartsFreshEvenAfterEditingAnother() = runTest {
        val vm = vm(InMemoryCareStore(today = { today }))
        advanceUntilIdle()
        addSchedule(vm, "08:00", days = "5")
        assertTrue(vm.startEditing(vm.state.value.snapshot.schedules.single().id))
        assertEquals("5", vm.state.value.periodDaysText)
        assertTrue(vm.startNewSchedule())
        val s = vm.state.value
        assertNull(s.editing)
        assertTrue(s.noEndDate)
        assertEquals("", s.periodDaysText)
        assertEquals(today, s.periodStart)
        assertEquals(listOf(""), vm.timesOf(s))
        assertEquals(1, vm.doseCountOf(s))
    }

    @Test
    fun anEmptyTimeInANewScheduleIsAnIncompleteTimeNotAMealProblem() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        assertTrue(vm.startNewSchedule())
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.TimesIncomplete, vm.state.value.error)
        assertTrue(store.pending(100).isEmpty())
    }

    @Test
    fun savingTheSameDraftAgainChangesThatScheduleInsteadOfAddingAnother() = runTest {
        val vm = vm(InMemoryCareStore(today = { today }))
        advanceUntilIdle()
        addSchedule(vm, "08:00")
        vm.onTimeChanged(0, "09:00")
        vm.save()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.snapshot.schedules.size)
        assertEquals(listOf("09:00"), scheduleAlarmTimes(vm.state.value.snapshot, vm.state.value.snapshot.schedules.single()))
    }

    // ---- AC-03 ------------------------------------------------------------------------------------------------------

    @Test
    fun editingOpensTheSchedulesOwnValuesAndSavesOnlyIt() = runTest {
        val vm = vm(InMemoryCareStore(today = { today }))
        advanceUntilIdle()
        addSchedule(vm, "08:00", days = "5")
        addSchedule(vm, "20:00")
        val (one, two) = vm.state.value.snapshot.schedules
        assertTrue(vm.startEditing(two.id))
        assertEquals(two.id, vm.state.value.editing)
        assertEquals(listOf("20:00"), vm.timesOf())
        assertTrue(vm.state.value.noEndDate)
        vm.onTimeChanged(0, "20:30")
        vm.save()
        advanceUntilIdle()
        val after = vm.state.value.snapshot.schedules
        assertEquals(one, after[0])
        assertEquals(listOf("20:30"), scheduleAlarmTimes(vm.state.value.snapshot, after[1]))
        assertEquals(2, after.size)
    }

    // ---- AC-04 ------------------------------------------------------------------------------------------------------

    @Test
    fun deletingAsksFirstAndKeepsTheAnsweredRecords() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        addSchedule(vm, "08:00")
        addSchedule(vm, "09:00")
        val (one, two) = vm.state.value.snapshot.schedules
        val doseOfOne = vm.state.value.snapshot.occurrences.first { it.scheduleId == one.id }
        vm.openOccurrence(doseOfOne.recordId)
        vm.selectResult(UserResult.Taken)
        advanceUntilIdle()

        val before = store.pending(1000).size
        vm.requestDeleteSchedule(one.id)
        assertEquals(one.id, vm.state.value.deletingSchedule)
        vm.cancelDeleteSchedule()
        advanceUntilIdle()
        assertNull(vm.state.value.deletingSchedule)
        assertEquals(before, store.pending(1000).size, "cancel writes nothing")
        assertEquals(2, vm.state.value.snapshot.schedules.size)

        vm.requestDeleteSchedule(one.id)
        vm.confirmDeleteSchedule()
        advanceUntilIdle()
        assertEquals(UiMessage.ScheduleDeleted, vm.state.value.success)
        assertNull(vm.state.value.deletingSchedule)
        assertEquals(listOf(two.id), vm.state.value.snapshot.schedules.map { it.id })
        val kept = vm.state.value.snapshot.occurrences.single { it.recordId == doseOfOne.recordId }
        assertEquals(SystemStatus.Responded, kept.systemStatus)
        assertEquals(UserResult.Taken, kept.userResult)
        assertEquals("지운 일정", occurrenceScheduleLabel(kept, vm.state.value.snapshot.schedules, listOf(kept)))
        assertEquals("일정 2", occurrenceScheduleLabel(vm.state.value.snapshot.occurrences.first { it.scheduleId == two.id }, vm.state.value.snapshot.schedules, listOf(kept)))
    }

    @Test
    fun deletingAScheduleThatIsAlreadyGoneIsNotReportedAsDone() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        addSchedule(vm, "08:00")
        val id = vm.state.value.snapshot.schedules.single().id
        // another path removed it between the screen and the confirmation
        store.deleteSchedule(carefull.domain.care.DeleteScheduleCommand("00000000-0000-4000-8000-0000000000f1", vm.state.value.snapshot.generation, clock.now(), id))
        advanceUntilIdle()
        vm.requestDeleteSchedule(id) // not in the list any more: nothing to confirm
        assertNull(vm.state.value.deletingSchedule)
    }

    // ---- AC-05 ------------------------------------------------------------------------------------------------------

    @Test
    fun theSixthRunningScheduleIsRefusedUntilOneIsDeleted() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        repeat(MAX_RUNNING_SCHEDULES) { addSchedule(vm, (it + 6).toString().padStart(2, '0') + ":00") }
        assertEquals(5, vm.runningScheduleCount(vm.state.value.snapshot))
        val pending = store.pending(1000).size

        assertTrue(!vm.startNewSchedule())
        assertEquals(UiMessage.ScheduleLimit, vm.state.value.error)
        assertEquals("일정은 5개까지 만들 수 있어요. 끝난 일정이나 안 쓰는 일정을 지워 주세요.", messageText(UiMessage.ScheduleLimit))
        assertEquals(pending, store.pending(1000).size)

        vm.requestDeleteSchedule(vm.state.value.snapshot.schedules.first().id)
        vm.confirmDeleteSchedule()
        advanceUntilIdle()
        assertEquals(4, vm.runningScheduleCount(vm.state.value.snapshot))
        addSchedule(vm, "22:00")
        assertEquals(5, vm.runningScheduleCount(vm.state.value.snapshot))
    }

    @Test
    fun theEngineAlsoRefusesASixthWhenAnotherPathAdded() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        assertTrue(vm.startNewSchedule()) // the draft was opened while only the first existed
        vm.onTimeChanged(0, "07:00")
        repeat(MAX_RUNNING_SCHEDULES) { n ->
            val r = store.saveSchedule(
                SaveScheduleCommand(
                    "00000000-0000-4000-8000-0000000001" + (10 + n), vm.state.value.snapshot.generation, clock.now(), today, TimeZone.of("Asia/Seoul"),
                    emptyMap(), listOf(AlarmSetting.Fixed(LocalTime(10 + n, 0))), MedicationPeriod(today, null),
                ),
            )
            assertTrue(r is MutationResult.Success)
            advanceUntilIdle()
        }
        vm.save()
        advanceUntilIdle()
        assertEquals(UiMessage.ScheduleLimit, vm.state.value.error)
        assertEquals(5, vm.state.value.snapshot.schedules.size)
    }

    // ---- AC-06 ------------------------------------------------------------------------------------------------------

    @Test
    fun anEndedScheduleIsListedApartAndDoesNotCountTowardsTheLimit() = runTest {
        val store = InMemoryCareStore(today = { today })
        val vm = vm(store)
        advanceUntilIdle()
        val ended = store.saveSchedule(
            SaveScheduleCommand(
                "00000000-0000-4000-8000-0000000001aa", 0, clock.now(), today, TimeZone.of("Asia/Seoul"), emptyMap(),
                listOf(AlarmSetting.Fixed(LocalTime(8, 0))), MedicationPeriod(LocalDate(2026, 10, 1), LocalDate(2026, 10, 5)),
            ),
        )
        assertTrue(ended is MutationResult.Success)
        advanceUntilIdle()
        val snap = vm.state.value.snapshot
        assertEquals(listOf(true), snap.schedules.map { it.ended })
        assertEquals(0, vm.runningScheduleCount(snap))
        assertEquals("일정 1 · 10월 1일부터 5일", scheduleTitle(snap.schedules.single()))
        repeat(MAX_RUNNING_SCHEDULES) { addSchedule(vm, "1${it}:00") }
        assertEquals(5, vm.runningScheduleCount(vm.state.value.snapshot))
        assertEquals(6, vm.state.value.snapshot.schedules.size)
        assertEquals(1, vm.state.value.snapshot.schedules.count { it.ended })
    }

    // ---- labels on the dose cards --------------------------------------------------------------------------------------

    @Test
    fun aSingleScheduleHasNoLabelOnItsDoseCardsButTwoDo() = runTest {
        val vm = vm(InMemoryCareStore(today = { today }))
        advanceUntilIdle()
        addSchedule(vm, "08:00")
        val s1 = vm.state.value.snapshot
        assertNull(occurrenceScheduleLabel(s1.occurrences.first(), s1.schedules, s1.occurrences))
        addSchedule(vm, "09:00")
        val s2 = vm.state.value.snapshot
        assertEquals(
            listOf("일정 1", "일정 2"),
            s2.occurrences.sortedBy { it.scheduledAt }.take(2).map { occurrenceScheduleLabel(it, s2.schedules, s2.occurrences) },
        )
    }
}
