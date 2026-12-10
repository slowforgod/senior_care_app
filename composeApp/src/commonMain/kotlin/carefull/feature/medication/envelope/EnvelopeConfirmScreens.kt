package carefull.feature.medication.envelope

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import carefull.domain.pill.TimingKind
import carefull.feature.medication.Example
import carefull.feature.medication.LabeledField
import carefull.feature.medication.dismissKeyboard
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.CheckRow
import carefull.ui.FieldRow
import carefull.ui.PrimaryButton
import carefull.ui.ReasonDialog
import carefull.ui.SecondaryButton
import carefull.ui.ThumbnailBox

private fun sourceNote(s: ValueSource): String? = when (s) {
    ValueSource.Read -> EnvelopeCopy.SOURCE_READ
    ValueSource.Typed -> EnvelopeCopy.SOURCE_TYPED
    ValueSource.Default -> null
}

private fun timingValue(items: List<TimingItem>): String =
    items.joinToString(", ") { EnvelopeCopy.timingText(it.kind, it.minutes) }

/**
 * 사진에서 읽은 내용 확인(AC-05·06): 사진 미리보기, 읽은 값마다 출처, 못 읽은 값은 빈칸(기본값으로 채우지 않음), 고칠 수 있는 것은
 * 횟수·날 수·복약시기뿐이다(D-3). 약 이름·시럽 양·보관은 읽기 전용 참고 정보. 빈칸이 있으면 "맞아요"는 눌리지 않는다.
 */
@Composable
internal fun ConfirmScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val blanks = s.blankRequired.size
    EnvelopeScaffold(
        EnvelopeCopy.CONFIRM_TITLE, "confirm", vm::onBack,
        footer = {
            PrimaryButton(
                EnvelopeCopy.CONFIRM_OK, vm::onConfirm,
                Modifier.fillMaxWidth().testTag("confirm_ok").semantics { if (!s.canConfirm) contentDescription = EnvelopeCopy.blankReasonA11y(blanks) },
                enabled = s.canConfirm,
            )
            if (!s.canConfirm) Text(EnvelopeCopy.blankReason(blanks), fontSize = CarefullSizes.Small, color = CarefullColors.Danger, modifier = Modifier.testTag("confirm_blank_reason"))
            SecondaryButton(EnvelopeCopy.RETAKE_PHOTO, vm::onRetakeFromConfirm, Modifier.fillMaxWidth().testTag("confirm_retake"))
        },
    ) {
        ThumbnailBox(s.thumbnail, EnvelopeCopy.PHOTO_DESC, Modifier.testTag("confirm_thumbnail"))
        Text(EnvelopeCopy.CONFIRM_HINT, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("confirm_hint"))
        if (s.manualMode) Text(if (s.unsupportedTimings.isNotEmpty() && s.doses.value != null && s.doses.value <= 6) EnvelopeCopy.MANUAL_NOTE_UNSUPPORTED else EnvelopeCopy.MANUAL_NOTE, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("confirm_manual_note"))
        if (s.timingNeedsChoice) Text(EnvelopeCopy.MULTI_TIMING_NOTE, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("confirm_multi_note"))

        FieldRow(
            EnvelopeCopy.FIELD_DOSES, s.doses.value?.let(EnvelopeCopy::dosesText) ?: EnvelopeCopy.BLANK, Modifier.testTag("field_doses"),
            blank = s.doses.blank, note = if (s.doses.blank) null else sourceNote(s.doses.source),
            attention = if (s.doses.attention) EnvelopeCopy.ATTENTION else null,
            actionLabel = if (s.doses.blank) "채우기" else EnvelopeCopy.FIX, onClick = vm::onEditDoses,
        )
        FieldRow(
            EnvelopeCopy.FIELD_DAYS, s.days.value?.let(EnvelopeCopy::daysText) ?: EnvelopeCopy.BLANK, Modifier.testTag("field_days"),
            blank = s.days.blank, note = if (s.days.blank) null else sourceNote(s.days.source),
            attention = if (s.days.attention) EnvelopeCopy.ATTENTION else null,
            actionLabel = if (s.days.blank) "채우기" else EnvelopeCopy.FIX, onClick = vm::onEditDays,
        )
        val timings = s.effectiveTimings
        val timingBlank = s.timingBlank
        val timingNote = buildString {
            val one = timings.singleOrNull()
            when {
                one == null -> Unit
                one.minutes == null && one.candidates.isNotEmpty() -> append(EnvelopeCopy.conflictNote(one.candidates.map { "${it}분" }))
                one.minutesSource == ValueSource.Default -> append(EnvelopeCopy.minutesDefaultNote(one.minutes!!))
                else -> sourceNote(one.kindSource.takeIf { s.timingTyped != null } ?: ValueSource.Read)?.let(::append)
            }
        }.ifEmpty { null }
        FieldRow(
            EnvelopeCopy.FIELD_TIMING,
            when {
                s.manualMode -> EnvelopeCopy.MANUAL_TIMES
                timingBlank && timings.isEmpty() -> EnvelopeCopy.BLANK
                timingBlank -> timings.joinToString(", ") { EnvelopeCopy.kindLabel(it.kind) } + " · 몇 분인지 빈칸"
                else -> timingValue(timings)
            },
            Modifier.testTag("field_timing"),
            blank = !s.manualMode && timingBlank, note = if (s.manualMode) null else timingNote,
            attention = if (timings.any { it.attention }) EnvelopeCopy.ATTENTION else null,
            actionLabel = if (!s.manualMode && timingBlank) "채우기" else EnvelopeCopy.FIX, enabled = !s.manualMode, onClick = vm::onEditTimings,
        )
        if (!s.extras.isEmpty) {
            Text(EnvelopeCopy.EXTRAS_TITLE, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("extras_title"))
            if (s.extras.drugNames.isNotEmpty()) Text("${EnvelopeCopy.EXTRA_DRUG}: ${s.extras.drugNames.joinToString(", ")}", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("extra_drug"))
            s.extras.syrupMl?.let { Text("${EnvelopeCopy.EXTRA_SYRUP}: $it", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("extra_syrup")) }
            s.extras.storage?.let { Text("${EnvelopeCopy.EXTRA_STORAGE}: $it", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("extra_storage")) }
        }
    }
    if (s.confirmingRetake) {
        ReasonDialog(EnvelopeCopy.RETAKE_PHOTO, EnvelopeCopy.RETAKE_WARN, vm::onCancelRetake, "retake_dialog", "retake_warn") {
            PrimaryButton(EnvelopeCopy.RETAKE_CONFIRM, vm::onConfirmRetake, Modifier.fillMaxWidth().testTag("retake_confirm"))
            SecondaryButton(EnvelopeCopy.CANCEL, vm::onCancelRetake, Modifier.fillMaxWidth().testTag("retake_cancel"))
        }
    }
}

@Composable
internal fun EditDosesScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    EnvelopeScaffold(
        EnvelopeCopy.EDIT_DOSES_TITLE, "edit_doses", vm::onBack,
        footer = { PrimaryButton(EnvelopeCopy.CONFIRM_EDIT, vm::onDosesDone, Modifier.fillMaxWidth().testTag("doses_done"), enabled = s.dosesPick != null) },
    ) {
        (1..EnvelopeFlowViewModel.MAX_DOSES).forEach { n ->
            CheckRow(EnvelopeCopy.dosesChoice(n), s.dosesPick == n, { vm.onDosesPicked(n) }, Modifier.testTag("doses_$n"))
        }
    }
}

@Composable
internal fun EditDaysScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    EnvelopeScaffold(
        EnvelopeCopy.EDIT_DAYS_TITLE, "edit_days", { dismissKeyboard(focus, keyboard); vm.onBack() },
        footer = { PrimaryButton(EnvelopeCopy.CONFIRM_EDIT, { dismissKeyboard(focus, keyboard); vm.onDaysDone() }, Modifier.fillMaxWidth().testTag("days_done")) },
    ) {
        LabeledField(EnvelopeCopy.FIELD_DAYS, "days_input", s.daysInput, vm::onDaysChanged, focus, keyboard, KeyboardType.Number)
        Example(EnvelopeCopy.DAYS_EXAMPLE, "days_example")
        if (s.error == EnvelopeError.DaysInvalid) ResultText(EnvelopeCopy.DAYS_INVALID, "days_error")
    }
}

@Composable
internal fun EditTimingsScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val kind = s.editKind
    EnvelopeScaffold(
        EnvelopeCopy.EDIT_TIMING_TITLE, "edit_timings", { dismissKeyboard(focus, keyboard); vm.onBack() },
        footer = { PrimaryButton(EnvelopeCopy.CONFIRM_EDIT, { dismissKeyboard(focus, keyboard); vm.onTimingsDone() }, Modifier.fillMaxWidth().testTag("timings_done"), enabled = s.canFinishTimings) },
    ) {
        listOf(TimingKind.BeforeMeal, TimingKind.AfterMeal, TimingKind.AfterMealImmediately, TimingKind.Bedtime).forEach { k ->
            CheckRow(EnvelopeCopy.kindLabel(k), kind == k, { vm.onTimingKindPicked(k) }, Modifier.testTag("timing_kind_${k.name}"))
        }
        if (kind != null && kind != TimingKind.AfterMealImmediately) {
            if (s.minutesRequired) {
                // 충돌한 분 값: 후보를 버튼으로만 보이고 미리 고르지 않는다. 비워 두면 확인이 눌리지 않는다(T3 I4).
                Text(EnvelopeCopy.MINUTES_CONFLICT_NOTE, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("minutes_conflict_note"))
                s.minuteCandidates.forEach { m ->
                    CheckRow(EnvelopeCopy.minuteCandidate(m), s.minutesInput == m.toString(), { dismissKeyboard(focus, keyboard); vm.onMinuteCandidatePicked(m) }, Modifier.testTag("minutes_candidate_$m"))
                }
            }
            LabeledField(EnvelopeCopy.MINUTES_LABEL, "minutes_input", s.minutesInput, vm::onMinutesChanged, focus, keyboard, KeyboardType.Number)
            if (!s.minutesRequired) Text(EnvelopeCopy.MINUTES_DEFAULT_NOTE, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("minutes_default_note"))
        }
        if (s.error == EnvelopeError.MinutesInvalid) ResultText(EnvelopeCopy.MINUTES_INVALID, "minutes_error")
        if (s.error == EnvelopeError.MinutesRequired) ResultText(EnvelopeCopy.MINUTES_REQUIRED, "minutes_error")
    }
}
