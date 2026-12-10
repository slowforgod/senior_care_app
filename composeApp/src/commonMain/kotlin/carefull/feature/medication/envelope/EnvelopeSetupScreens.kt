package carefull.feature.medication.envelope

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import carefull.contract.MealSlot
import carefull.domain.pill.TimingKind
import carefull.feature.medication.Example
import carefull.feature.medication.LabeledField
import carefull.feature.medication.dismissKeyboard
import carefull.feature.medication.koreanDate
import carefull.feature.medication.messageText
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.CheckRow
import carefull.ui.PrimaryButton
import carefull.ui.SecondaryButton
import kotlinx.datetime.number
import androidx.compose.ui.unit.sp

/** 복약시기가 여러 개: 알람 받을 때 쓸 시기를 직접 고른다. 미리 고르지 않는다(AC-07). */
@Composable
internal fun TimingChoiceScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val kinds = (s.effectiveTimings.map { it.kind }).distinct()
    EnvelopeScaffold(
        EnvelopeCopy.TIMING_CHOICE_TITLE, "timing_choice", vm::onBack,
        footer = { PrimaryButton(EnvelopeCopy.NEXT, vm::onTimingChoiceNext, Modifier.fillMaxWidth().testTag("timing_next")) },
    ) {
        Text(EnvelopeCopy.TIMING_CHOICE_BODY, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("timing_choice_body"))
        if (s.unsupportedTimings.isNotEmpty()) Text(EnvelopeCopy.UNSUPPORTED_TIMING_NOTE, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("timing_unsupported"))
        kinds.forEach { k ->
            val item = s.effectiveTimings.first { it.kind == k }
            CheckRow(EnvelopeCopy.timingText(k, item.minutes), k in s.timingsChosen, { vm.onTimingToggled(k) }, Modifier.testTag("timing_${k.name}"))
        }
        Text(EnvelopeCopy.TIMING_EXCLUSIVE, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("timing_exclusive"))
        if (s.error == EnvelopeError.TimingNone) ResultText(EnvelopeCopy.TIMING_NONE, "timing_error")
    }
}

/** 알림받을 때(아침·점심·저녁·자기 전): D6 기본 제안은 "기본으로 골랐어요"로 밝히고 바꿀 수 있다(AC-08). */
@Composable
internal fun SlotPickScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val n = s.doses.value ?: s.slots.size
    EnvelopeScaffold(
        EnvelopeCopy.SLOT_TITLE, "slot_pick", vm::onBack,
        footer = { PrimaryButton(EnvelopeCopy.NEXT, vm::onSlotsNext, Modifier.fillMaxWidth().testTag("slots_next")) },
    ) {
        Text(EnvelopeCopy.slotBody(n), fontSize = CarefullSizes.Body, modifier = Modifier.testTag("slot_body"))
        if (s.slotsPreselected) Text(EnvelopeCopy.SLOT_DEFAULT, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("slot_default"))
        s.slotsOffered.forEach { slot ->
            CheckRow(EnvelopeCopy.slotLabel(slot), slot in s.slots, { vm.onSlotToggled(slot) }, Modifier.testTag("slot_${slot.name}"))
        }
        if (s.slots.isNotEmpty() && s.doses.value != null && s.slots.size != s.doses.value) {
            Text(EnvelopeCopy.slotMismatch(s.doses.value, s.slots.size), fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("slot_mismatch"))
        }
        if (s.error == EnvelopeError.SlotsNone) ResultText(EnvelopeCopy.SLOT_NONE, "slots_error")
    }
}

/** 식사·취침 시간: 이미 있는 시각은 한 번만 묻고, 없는 것만 입력받는다(AC-09). */
@Composable
internal fun MealTimesScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val needed = vm.neededSlots(s)
    val known = vm.mealsAllKnown(s)
    EnvelopeScaffold(
        EnvelopeCopy.MEALS_TITLE, "meal_times", { dismissKeyboard(focus, keyboard); vm.onBack() },
        footer = {
            if (known) {
                PrimaryButton(EnvelopeCopy.MEALS_KEEP, vm::onMealsNext, Modifier.fillMaxWidth().testTag("meals_keep"))
                SecondaryButton(EnvelopeCopy.MEALS_CHANGE, vm::onMealsEdit, Modifier.fillMaxWidth().testTag("meals_change"))
            } else {
                PrimaryButton(EnvelopeCopy.NEXT, { dismissKeyboard(focus, keyboard); vm.onMealsNext() }, Modifier.fillMaxWidth().testTag("meals_next"))
            }
        },
    ) {
        if (known) {
            Text(EnvelopeCopy.MEALS_ASK, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("meals_ask"))
            needed.forEach { slot -> Text("${EnvelopeCopy.mealFieldLabel(slot)}: ${vm.existingMealText(slot)}", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("meal_known_${slot.name}")) }
        } else {
            needed.forEach { slot ->
                LabeledField(EnvelopeCopy.mealFieldLabel(slot), "meal_${slot.name}", s.mealInputs[slot].orEmpty(), { vm.onMealChanged(slot, it) }, focus, keyboard)
            }
            Example(EnvelopeCopy.MEALS_EXAMPLE, "meals_example")
            val others = vm.mealsOthersNotice(s)
            if (others > 0) Text(EnvelopeCopy.mealsOthers(others), fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("meals_others"))
            if (s.error == EnvelopeError.MealInvalid) ResultText(EnvelopeCopy.MEALS_INVALID, "meals_error")
        }
    }
}

/** 알람 확인: 저장 전에는 어떤 알람도 예약되지 않았다(AC-13). 기본값으로 정한 분은 "기본값"으로 밝힌다. */
@Composable
internal fun ReviewScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val lines = vm.reviewLines(s)
    val start = s.startDate
    val todayStart = lines.isNotEmpty() && lines.any { it.pastToday }
    EnvelopeScaffold(
        EnvelopeCopy.REVIEW_TITLE, "review", vm::onBack,
        footer = {
            s.error?.let { e ->
                if (e == EnvelopeError.SaveFailed) ResultText(s.saveError?.let(::messageText) ?: messageText(carefull.feature.medication.UiMessage.SaveFailed), "save_error")
            }
            PrimaryButton(if (s.isSaving) EnvelopeCopy.SAVING else EnvelopeCopy.SAVE, vm::onSave, Modifier.fillMaxWidth().testTag("review_save"), enabled = !s.isSaving && lines.isNotEmpty())
        },
    ) {
        vm.reviewLabel(s)?.let { Text(it, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("review_label")) }
        if (start != null) Text(EnvelopeCopy.startLine(koreanDate(start), start == vm.todayDate()), fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("review_start"))
        s.days.value?.let { Text("먹는 날 수: ${EnvelopeCopy.daysText(it)}", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("review_days")) }
        lines.forEachIndexed { i, line ->
            Text(line.text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("review_alarm_$i"))
            if (line.pastToday) Text(EnvelopeCopy.PAST_TODAY, fontSize = CarefullSizes.Small, color = CarefullColors.Danger, modifier = Modifier.testTag("review_past_$i"))
        }
        SecondaryButton(EnvelopeCopy.CHANGE_START, vm::onOpenStartDate, Modifier.fillMaxWidth().testTag("review_change_start"))
    }
}

@Composable
internal fun StartDateScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val start = s.startDate ?: vm.todayDate()
    EnvelopeScaffold(
        EnvelopeCopy.START_TITLE, "start_date", vm::onBack,
        footer = { PrimaryButton(EnvelopeCopy.CONFIRM_EDIT, vm::onStartDone, Modifier.fillMaxWidth().testTag("start_done")) },
    ) {
        Text(koreanDate(start) + if (start == vm.todayDate()) " · 오늘" else "", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("start_value"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
            SecondaryButton(EnvelopeCopy.START_MINUS, { vm.onStartShift(-1) }, Modifier.weight(1f).testTag("start_minus"), enabled = start > vm.todayDate())
            SecondaryButton(EnvelopeCopy.START_PLUS, { vm.onStartShift(1) }, Modifier.weight(1f).testTag("start_plus"))
        }
        SecondaryButton(EnvelopeCopy.START_TODAY, vm::onStartToday, Modifier.fillMaxWidth().testTag("start_today"))
    }
}

@Composable
internal fun SavedScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val start = s.savedStart
    EnvelopeScaffold(
        EnvelopeCopy.SAVED_TITLE, "saved", null,
        footer = { PrimaryButton(EnvelopeCopy.SAVED_BUTTON, vm::onSavedDone, Modifier.fillMaxWidth().testTag("saved_done")) },
    ) {
        if (start != null) ResultText(EnvelopeCopy.savedBody(start.month.number, start.day), "saved_body", ok = true)
    }
}
