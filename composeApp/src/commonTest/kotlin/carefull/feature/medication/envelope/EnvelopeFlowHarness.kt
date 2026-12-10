package carefull.feature.medication.envelope

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.data.memory.InMemoryCareStore
import carefull.domain.alarm.AlarmSetting
import carefull.domain.care.MedicationPeriod
import carefull.envelope.capture.CaptureOutcome
import carefull.envelope.capture.EnvelopeOcrText
import carefull.envelope.capture.FakeEnvelopePhoto
import carefull.envelope.capture.FakeEnvelopePlatform
import carefull.envelope.capture.OcrBox
import carefull.envelope.capture.OcrOutcome
import carefull.envelope.capture.RecognizedRow
import carefull.feature.medication.IdGenerator
import carefull.feature.medication.MedicationFlowViewModel
import carefull.feature.medication.alarm.AnsweredDose
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.MedicationNotifier
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.PlannedNotification
import carefull.fixtures.FixedAppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** 약봉투 흐름 시험의 공통 준비: 메모리 저장소, 가짜 알림, 고정 시계(2026-12-02 10:00 KST), T4 가짜 촬영·OCR. */
@OptIn(ExperimentalTime::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class EnvelopeFlowHarness(private val testScope: TestScope, startAt: String = "2026-12-02T01:00:00Z") {
    class Sequence : IdGenerator {
        private var n = 0
        override fun newId() = "00000000-0000-4000-8000-" + (++n).toString().padStart(12, '0')
    }

    class Recorder : MedicationNotifier {
        val calls = mutableListOf<String>()
        var plan: List<PlannedNotification> = emptyList()
        override suspend fun permission() = NotificationPermission.Granted
        override suspend fun requestPermission() = NotificationPermission.Granted
        override suspend fun replaceAll(plan: List<PlannedNotification>) { this.plan = plan; calls += "replaceAll" }
        override suspend fun removeDeliveredFor(answered: List<AnsweredDose>) { calls += "removeDeliveredFor" }
        override suspend fun removeDeliveredForKeys(alarmKeys: Set<String>) { calls += "removeDeliveredForKeys:${alarmKeys.size}" }
        override fun openSettings() = Unit
    }

    val today = LocalDate(2026, 12, 2)
    val store = InMemoryCareStore()
    val notifier = Recorder()
    val clock = FixedAppClock(Instant.parse(startAt))
    private val ids = Sequence()
    val scope = CoroutineScope(UnconfinedTestDispatcher(testScope.testScheduler) + SupervisorJob())
    val med = MedicationFlowViewModel(store, clock, ids, scope, alarms = MedicationAlarmCoordinator(store, store, notifier, clock, ids))
    val fake = FakeEnvelopePlatform()
    val vm = EnvelopeFlowViewModel(fake.platform, med, clock, scope)
    val state get() = vm.state.value
    val photos = mutableListOf<FakeEnvelopePhoto>()

    init { testScope.advanceUntilIdle() }

    fun rows(vararg lines: String) = lines.mapIndexed { i, t -> RecognizedRow(t, OcrBox(0.1f, 0.1f + 0.08f * i, 0.8f, 0.14f + 0.08f * i)) }

    /** Queues one photo whose OCR reads [lines]; returns the photo so a test can check it was released. */
    fun queuePhoto(vararg lines: String, gallery: Boolean = false): FakeEnvelopePhoto {
        val photo = FakeEnvelopePhoto("p${photos.size}")
        photos += photo
        (if (gallery) fake.fakeSource.pickResults else fake.fakeSource.captureResults).addLast(CaptureOutcome.Photo(photo))
        fake.fakeRecognizer.results.addLast(OcrOutcome.Recognized(EnvelopeOcrText(rows(*lines))))
        return photo
    }

    /** Scan entry → camera → recognized: the confirm screen (or the reject popup). */
    fun scan(vararg lines: String, gallery: Boolean = false): FakeEnvelopePhoto {
        val photo = queuePhoto(*lines, gallery = gallery)
        vm.onScanEntry()
        if (gallery) vm.onGalleryChosen() else vm.onCameraChosen()
        testScope.advanceUntilIdle()
        return photo
    }

    fun settle() = testScope.advanceUntilIdle()

    /** An existing envelope so meal times (12:30) and a 12-02..12-08 course exist. */
    fun existingEnvelope(
        meals: Map<MealSlot, LocalTime> = mapOf(MealSlot.Breakfast to LocalTime(8, 0), MealSlot.Lunch to LocalTime(12, 0), MealSlot.Dinner to LocalTime(18, 0), MealSlot.Bedtime to LocalTime(22, 30)),
        slot: MealSlot = MealSlot.Lunch,
        period: MedicationPeriod = MedicationPeriod(today, LocalDate(2026, 12, 8)),
    ) {
        med.createEnvelope(period, meals, listOf(AlarmSetting.Relative(AlarmType.AfterMeal, slot, 30)))
        settle()
        notifier.calls.clear()
    }

    val ALL_FIELDS = arrayOf("가상시럽", "1일 3회 식후 30분 7일분", "1회 5ml", "냉장보관")
    val MULTI_TIMING = arrayOf("1일 3회", "아침 저녁 식후 30분", "취침전", "7일분")
}
