package carefull.feature.medication.envelope

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import carefull.feature.medication.AlarmSettingsScreen
import carefull.feature.medication.MedicationFlowViewModel
import carefull.feature.medication.TodayScreen

/**
 * 복약 탭의 화면 선택. [EnvelopeFlowViewModel.state]의 단계가 첫 화면(오늘 드실 약)·약봉투 흐름·직접 입력 편집기·관리 화면 중
 * 무엇을 보일지 정한다. 흐름이 열려 있는 동안([EnvelopeStep.Closed]가 아님) 호출한 쪽은 아래 탭 줄을 숨긴다.
 */
@Composable
fun MedicationHost(medication: MedicationFlowViewModel, envelope: EnvelopeFlowViewModel) {
    val m by medication.state.collectAsState()
    val s by envelope.state.collectAsState()
    when (val step = s.step) {
        EnvelopeStep.Closed -> TodayScreen(medication, m, envelope)
        EnvelopeStep.Chooser -> ChooserScreen(envelope, s)
        is EnvelopeStep.PermissionDenied -> PermissionDeniedScreen(envelope, step)
        EnvelopeStep.Recognizing -> RecognizingScreen(envelope)
        is EnvelopeStep.Rejected -> { ChooserScreen(envelope, s); RejectDialog(envelope, step.reason) }
        EnvelopeStep.Confirm -> ConfirmScreen(envelope, s)
        EnvelopeStep.EditDoses -> EditDosesScreen(envelope, s)
        EnvelopeStep.EditDays -> EditDaysScreen(envelope, s)
        EnvelopeStep.EditTimings -> EditTimingsScreen(envelope, s)
        EnvelopeStep.TimingChoice -> TimingChoiceScreen(envelope, s)
        EnvelopeStep.SlotPick -> SlotPickScreen(envelope, s)
        EnvelopeStep.MealTimes -> MealTimesScreen(envelope, s)
        EnvelopeStep.Review -> ReviewScreen(envelope, s)
        EnvelopeStep.StartDate -> StartDateScreen(envelope, s)
        EnvelopeStep.Saved -> SavedScreen(envelope, s)
        is EnvelopeStep.Manual -> AlarmSettingsScreen(medication, m, onClose = envelope::onManualDone, onBack = envelope::onBack)
        EnvelopeStep.List -> EnvelopeListScreen(envelope, s, medication)
        EnvelopeStep.Past -> PastListScreen(envelope)
        is EnvelopeStep.Detail -> EnvelopeDetailScreen(envelope, s, step.scheduleId, medication)
        EnvelopeStep.MealTimesOnly -> MealTimesOnlyScreen(envelope, s)
    }
}
