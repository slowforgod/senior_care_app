package carefull.feature.medication.envelope

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.contract.MealSlot
import carefull.feature.medication.Example
import carefull.feature.medication.LabeledField
import carefull.feature.medication.MedicationFlowViewModel
import carefull.feature.medication.dismissKeyboard
import carefull.feature.medication.koreanDate
import carefull.feature.medication.messageText
import carefull.feature.medication.overviewLine
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.DangerButton
import carefull.ui.PrimaryButton
import carefull.ui.SecondaryButton
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

/** 내 약봉투: 진행 중·시작 전 약봉투를 번호로(AC-17). 지난 약봉투와 식사·취침 시간, 모든 기록 지우기는 아래. */
@Composable
internal fun EnvelopeListScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState, med: MedicationFlowViewModel) {
    val m by med.state.collectAsState()
    val active = vm.activeRows()
    val past = vm.pastRows()
    EnvelopeScaffold(EnvelopeCopy.LIST_TITLE, "list", vm::onBack) {
        s.deletedLabel?.let { ResultText(EnvelopeCopy.deleteDone(it), "delete_done", ok = true) }
        s.notice?.let { ResultText(noticeText(it), "list_notice", ok = true) }
        if (active.isEmpty()) Text(EnvelopeCopy.LIST_EMPTY, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("list_empty"))
        active.forEach { e ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SecondaryButton(vm.rowLabel(e), { vm.onOpenEnvelope(e.scheduleId) }, Modifier.fillMaxWidth().testTag("envelope_${e.labelNumber}"))
            }
        }
        if (past.isNotEmpty()) SecondaryButton(EnvelopeCopy.PAST_ENTRY, vm::onOpenPast, Modifier.fillMaxWidth().testTag("open_past"))
        SecondaryButton(EnvelopeCopy.MEALS_ENTRY, vm::onOpenMealTimes, Modifier.fillMaxWidth().testTag("open_meal_times"))
        // 모든 기록 지우기는 드물어서 맨 아래, 한 번 더 묻는다(지침 5, 9).
        if (m.confirmingDelete) {
            Text("복약 일정, 식사 시간, 복용 기록이 모두 지워져요. 되돌릴 수 없어요.", fontSize = CarefullSizes.Body, color = CarefullColors.Danger, modifier = Modifier.testTag("delete_confirm_text"))
            DangerButton("모두 지우기", med::confirmDeleteAll, Modifier.fillMaxWidth().testTag("confirm_delete"), enabled = !m.isSaving, filled = true)
            SecondaryButton(EnvelopeCopy.CANCEL, med::cancelDeleteAll, Modifier.fillMaxWidth().testTag("cancel_delete"))
        } else {
            DangerButton(EnvelopeCopy.DELETE_ALL_ENTRY, med::requestDeleteAll, Modifier.fillMaxWidth().testTag("delete_all"), enabled = m.hydrated && !m.storageUnavailable)
        }
        (m.success?.takeIf { it == carefull.feature.medication.UiMessage.DeleteSucceeded } ?: m.error?.takeIf { it == carefull.feature.medication.UiMessage.DeleteFailed })?.let { msg ->
            ResultText(messageText(msg), "delete_message", ok = msg == carefull.feature.medication.UiMessage.DeleteSucceeded)
        }
    }
}

@Composable
internal fun PastListScreen(vm: EnvelopeFlowViewModel) {
    val past = vm.pastRows()
    EnvelopeScaffold(EnvelopeCopy.PAST_TITLE, "past", vm::onBack) {
        if (past.isEmpty()) Text(EnvelopeCopy.PAST_EMPTY, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("past_empty"))
        past.forEach { e ->
            SecondaryButton(vm.pastLabel(e), { vm.onOpenEnvelope(e.scheduleId) }, Modifier.fillMaxWidth().testTag("past_${e.labelNumber}"))
        }
    }
}

/** 약봉투 하나: 알람 시각과 복용 기록. 이 약봉투만 지울 수 있고 지우기 전에 한 번 더 묻는다(AC-19). */
@OptIn(ExperimentalTime::class)
@Composable
internal fun EnvelopeDetailScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState, id: String, med: MedicationFlowViewModel) {
    val m by med.state.collectAsState()
    val e = (vm.activeRows() + vm.pastRows()).firstOrNull { it.scheduleId == id }
    if (e == null) { EnvelopeScaffold(EnvelopeCopy.LIST_TITLE, "detail_gone", vm::onBack) { Text(EnvelopeCopy.LIST_EMPTY, fontSize = CarefullSizes.Body) }; return }
    val records = m.snapshot.occurrences.filter { it.scheduleId == id }.sortedBy { it.scheduledAt }
    EnvelopeScaffold(
        "약봉투 ${e.labelNumber}", "detail_$id", vm::onBack,
        footer = {
            if (s.pendingDeleteId == id) {
                Text(EnvelopeCopy.deleteConfirm(e.labelNumber), fontSize = CarefullSizes.Body, color = CarefullColors.Danger, modifier = Modifier.testTag("delete_envelope_confirm"))
                if (s.error == EnvelopeError.DeleteFailed) ResultText(EnvelopeCopy.DELETE_FAILED, "delete_envelope_error")
                DangerButton(EnvelopeCopy.deleteButton(e.labelNumber), vm::onConfirmDeleteEnvelope, Modifier.fillMaxWidth().testTag("confirm_delete_envelope"), enabled = !s.isSaving, filled = true)
                SecondaryButton(EnvelopeCopy.CANCEL, vm::onCancelDeleteEnvelope, Modifier.fillMaxWidth().testTag("cancel_delete_envelope"))
            } else {
                DangerButton(EnvelopeCopy.DELETE_ENTRY, { vm.onRequestDeleteEnvelope(id) }, Modifier.fillMaxWidth().testTag("delete_envelope"))
            }
        },
    ) {
        Text(vm.detailLabel(e), fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("detail_period"))
        e.period.endDate?.let { Text(EnvelopeCopy.rowPeriod(EnvelopeCopy.monthDay(it.month.number, it.day)), fontSize = CarefullSizes.Body, modifier = Modifier.testTag("detail_end")) }
        m.today?.let { if (e.status(it) == carefull.domain.care.EnvelopeStatus.Ended) Text(EnvelopeCopy.DETAIL_ENDED, fontSize = CarefullSizes.Body, color = CarefullColors.Ink2) }
        Text(EnvelopeCopy.DETAIL_ALARMS, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        vm.alarmLines(e).forEachIndexed { i, l -> Text(l.text, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("detail_alarm_$i")) }
        Text(EnvelopeCopy.DETAIL_RECORDS, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        if (records.isEmpty()) Text(EnvelopeCopy.DETAIL_NO_RECORDS, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("detail_no_records"))
        records.takeLast(30).forEach { o ->
            Text(koreanDate(o.scheduledAt.toLocalDateTime(o.zone).date) + " " + overviewLine(o), fontSize = CarefullSizes.Small, modifier = Modifier.testTag("detail_record_${o.recordId}"))
        }
    }
}

/** 식사·취침 시간만 바꾸기: 적은 칸만 저장하고, 쓰는 약봉투의 아직 안 울린 알람이 같이 바뀐다(AC-09). */
@Composable
internal fun MealTimesOnlyScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    EnvelopeScaffold(
        EnvelopeCopy.MEALS_TITLE, "meal_times_only", { dismissKeyboard(focus, keyboard); vm.onBack() },
        footer = {
            when (s.error) {
                EnvelopeError.MealsBlank -> ResultText(EnvelopeCopy.MEALS_ALL_BLANK, "meals_error")
                EnvelopeError.MealInvalid -> ResultText(EnvelopeCopy.MEALS_INVALID, "meals_error")
                EnvelopeError.SaveFailed -> ResultText(s.saveError?.let(::messageText) ?: messageText(carefull.feature.medication.UiMessage.SaveFailed), "meals_error")
                else -> Unit
            }
            PrimaryButton(EnvelopeCopy.MEALS_SAVE, { dismissKeyboard(focus, keyboard); vm.onMealsSave() }, Modifier.fillMaxWidth().testTag("meals_save"), enabled = !s.isSaving)
        },
    ) {
        MealSlot.entries.forEach { slot ->
            LabeledField(EnvelopeCopy.mealFieldLabel(slot), "meal_${slot.name}", s.mealInputs[slot].orEmpty(), { vm.onMealChanged(slot, it) }, focus, keyboard)
        }
        Example(EnvelopeCopy.MEALS_EXAMPLE, "meals_example")
        val others = vm.activeRows().size
        if (others > 0) Text(EnvelopeCopy.mealsOthers(others), fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("meals_others"))
    }
}
