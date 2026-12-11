package carefull.app

import carefull.domain.care.allAlarms
import carefull.domain.care.firstPeriod
import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.data.CareRepository
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MedicationPeriod
import carefull.domain.care.SaveScheduleCommand
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.PlannedNotification
import carefull.fixtures.FixedAppClock
import carefull.qa.history.InMemoryQaHistoryStore
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaProfile
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.sync.CloudLocalState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class DeviceDataEraserTest {
    private val now = Instant.parse("2026-12-05T01:00:00Z")
    private val clock = FixedAppClock(now)
    private var op = 0
    private val ids = object : IdGenerator {
        override fun newId() = "00000000-0000-4000-8000-" + (++op).toString().padStart(12, '0')
    }

    private class RecordingNotifier : MedicationNotifier {
        var replaced: List<List<PlannedNotification>> = emptyList()
        var deliveredRemoved = 0
        var failDelivered = false
        override suspend fun removeDelivered() {
            deliveredRemoved++
            if (failDelivered) throw IllegalStateException("center")
        }
        override suspend fun permission() = NotificationPermission.Granted
        override suspend fun requestPermission() = NotificationPermission.Granted
        override suspend fun replaceAll(plan: List<PlannedNotification>) { replaced = replaced + listOf(plan) }
        override fun openSettings() = Unit
    }

    private suspend fun filled(): Pair<InMemoryCareStore, InMemoryQaHistoryStore> {
        val care = InMemoryCareStore()
        val zone = TimeZone.of("Asia/Seoul")
        val today = LocalDate(2026, 12, 5)
        care.saveSchedule(
            SaveScheduleCommand(
                ids.newId(), 0, now, today, zone, mapOf(MealSlot.Breakfast to LocalTime(8, 0)),
                listOf(AlarmSetting.Relative(AlarmType.AfterMeal, MealSlot.Breakfast, 30)), MedicationPeriod(today, null),
            ),
        )
        val qa = InMemoryQaHistoryStore()
        qa.saveTurn(QaTurn("t1", now, "혈압약 언제 먹어요?", QaInput.TEXT, listOf(StoredSegment.Fixed("dose_change")), "refused", "r", "s"), listOf("고혈압"))
        qa.setConditions(setOf("hypertension"), now)
        return care to qa
    }

    @Test
    fun erasesMedicationQaHistoryProfileConditionsAndNotifications() = runTest {
        val (care, qa) = filled()
        assertTrue(care.observeSnapshot().first().allAlarms.isNotEmpty())
        val notifier = RecordingNotifier()

        DeviceDataEraser(care, qa, notifier, clock, ids).erase()

        val snapshot = care.observeSnapshot().first()
        assertTrue(snapshot.meals.isEmpty() && snapshot.allAlarms.isEmpty() && snapshot.occurrences.isEmpty() && snapshot.firstPeriod == null)
        assertTrue(qa.turns(now).isEmpty())
        assertEquals(QaProfile.Empty, qa.profile())
        assertTrue(qa.conditions().isEmpty())
        assertEquals(listOf(emptyList()), notifier.replaced, "every pending dose notification removed")
        assertEquals(1, notifier.deliveredRemoved, "delivered dose notifications removed from Notification Center")
    }

    @Test
    fun aFailingStepStillRunsTheOthersAndReportsWhatIsLeft() = runTest {
        val (care, qa) = filled()
        val failingHistory = object : QaHistoryStore by qa {
            override suspend fun deleteAllTurns(now: Instant) = throw IllegalStateException("disk")
        }
        val notifier = RecordingNotifier()

        val e = assertFailsWith<DeviceEraseException> { DeviceDataEraser(care, failingHistory, notifier, clock, ids).erase() }

        assertEquals(listOf("qa_history"), e.steps)
        assertTrue(care.observeSnapshot().first().allAlarms.isEmpty())
        assertEquals(listOf(emptyList()), notifier.replaced)
        assertTrue(qa.conditions().isEmpty())
        assertEquals(QaProfile.Empty, qa.profile())
    }

    @Test
    fun aFailedDeliveredNotificationRemovalIsReportedAndTheRestStillRuns() = runTest {
        val (care, qa) = filled()
        val notifier = RecordingNotifier().apply { failDelivered = true }

        val e = assertFailsWith<DeviceEraseException> { DeviceDataEraser(care, qa, notifier, clock, ids).erase() }

        assertEquals(listOf("delivered_notifications"), e.steps)
        assertEquals(1, notifier.deliveredRemoved)
        assertTrue(qa.turns(now).isEmpty() && qa.conditions().isEmpty())
        assertTrue(care.observeSnapshot().first().allAlarms.isEmpty())
    }

    /** Records when the cloud state was forgotten relative to the other steps, and the erase marker (review F9). */
    private class RecordingCloud(
        private val qa: QaHistoryStore,
        var fail: Boolean = false,
        var failMark: Boolean = false,
        val calls: MutableList<String> = mutableListOf(),
    ) : CloudLocalState {
        var forgotAfterHistoryEmpty: Boolean? = null
        var erasing = false
        override suspend fun beginErase() {
            calls += "begin"
            if (failMark) throw IllegalStateException("disk")
            erasing = true
        }
        override suspend fun erasePending(): Boolean = erasing
        override suspend fun eraseDone() {
            calls += "done"
            erasing = false
        }
        override suspend fun pendingTurnDeletes(): List<String> = emptyList()
        override suspend fun clearTurnDelete(item: String) = Unit
        override suspend fun conditionsMarker(): String? = null
        override suspend fun clearConditionsMarker(marker: String) = Unit
        override suspend fun owner(): String? = null
        override suspend fun bindOwner(ref: String) = Unit
        override suspend fun restorePending(): Boolean = false
        override suspend fun restoreDone() = Unit
        override suspend fun restoreConditions(codes: Set<String>, now: Instant) = Unit
        override suspend fun forgetCloud() {
            calls += "forget"
            forgotAfterHistoryEmpty = qa.turns(Instant.parse("2026-12-05T01:00:00Z")).isEmpty() && qa.conditions().isEmpty()
            if (fail) throw IllegalStateException("disk")
        }
    }

    @Test
    fun theCloudStateIsForgottenLastAfterEverythingThatQueuesServerWork() = runTest {
        val (care, qa) = filled()
        val cloud = RecordingCloud(qa)
        DeviceDataEraser(care, qa, RecordingNotifier(), clock, ids, cloud).erase()
        assertEquals(true, cloud.forgotAfterHistoryEmpty)
    }

    @Test
    fun aFailedCloudForgetIsReported() = runTest {
        val (care, qa) = filled()
        val e = assertFailsWith<DeviceEraseException> {
            DeviceDataEraser(care, qa, RecordingNotifier(), clock, ids, RecordingCloud(qa, fail = true)).erase()
        }
        assertEquals(listOf("cloud"), e.steps)
        assertTrue(care.observeSnapshot().first().allAlarms.isEmpty())
    }

    @Test
    fun theEraseMarkerIsSetBeforeAnythingIsErasedAndClearedOnlyAfterEveryStep() = runTest {
        val (care, qa) = filled()
        val calls = mutableListOf<String>()
        val recordingCare = object : CareRepository by care {
            override suspend fun deleteAll(command: DeleteAllCommand) = care.deleteAll(command).also { calls += "medication" }
        }
        val cloud = RecordingCloud(qa, calls = calls)
        DeviceDataEraser(recordingCare, qa, RecordingNotifier(), clock, ids, cloud).erase()
        assertEquals(listOf("begin", "medication", "forget", "done"), calls)
        assertEquals(false, cloud.erasing)
    }

    @Test
    fun whenTheMarkerCannotBeWrittenNothingIsErased() = runTest {
        val (care, qa) = filled()
        val notifier = RecordingNotifier()
        val e = assertFailsWith<DeviceEraseException> {
            DeviceDataEraser(care, qa, notifier, clock, ids, RecordingCloud(qa, failMark = true)).erase()
        }
        assertEquals(listOf("cloud_mark"), e.steps)
        assertTrue(care.observeSnapshot().first().allAlarms.isNotEmpty(), "schedule kept")
        assertEquals(1, qa.turns(now).size, "Q&A kept")
        assertTrue(notifier.replaced.isEmpty() && notifier.deliveredRemoved == 0, "notifications untouched")
    }

    @Test
    fun aFailedStepKeepsTheEraseMarkerSoTheNextStartOrLoginErasesAgain() = runTest {
        val (care, qa) = filled()
        val failingHistory = object : QaHistoryStore by qa {
            override suspend fun deleteAllTurns(now: Instant) = throw IllegalStateException("disk")
        }
        val cloud = RecordingCloud(qa)
        assertFailsWith<DeviceEraseException> { DeviceDataEraser(care, failingHistory, RecordingNotifier(), clock, ids, cloud).erase() }
        assertEquals(listOf("begin", "forget"), cloud.calls, "queued work still dropped, marker kept")
        assertEquals(true, cloud.erasing)
    }
}
