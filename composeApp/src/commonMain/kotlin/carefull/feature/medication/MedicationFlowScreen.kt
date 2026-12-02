package carefull.feature.medication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.care.OccurrenceEntry
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

/** Minimum touch target: larger of Android 48dp and iOS 44pt. */
val MinTouchTarget = 56.dp

fun messageText(m: UiMessage): String = when (m) {
    UiMessage.SaveSucceeded -> "저장했습니다."
    UiMessage.SaveFailed -> "저장하지 못했습니다. 다시 시도해 주세요."
    UiMessage.ResultSucceeded -> "기록했습니다."
    UiMessage.ResultFailed -> "기록하지 못했습니다. 다시 시도해 주세요."
    UiMessage.DeleteSucceeded -> "모든 기록을 삭제했습니다."
    UiMessage.DeleteFailed -> "삭제하지 못했습니다. 다시 시도해 주세요."
    UiMessage.MealTimeInvalid -> "식사 시간을 시:분 형식(예: 08:00)으로 입력해 주세요."
    UiMessage.MealTimeMissing -> "식사 시간을 먼저 입력해 주세요."
    UiMessage.OffsetInvalid -> "알람 간격을 1분에서 1440분 사이 숫자로 입력해 주세요."
    UiMessage.FixedTimeInvalid -> "알람 시각을 시:분 형식(예: 21:00)으로 입력해 주세요."
    UiMessage.Stale -> "화면의 정보가 오래되었습니다. 다시 확인한 뒤 시도해 주세요."
    UiMessage.Rejected -> "요청을 처리하지 못했습니다."
    UiMessage.StorageUnavailable -> "이 기기에서 기록을 안전하게 저장할 수 없어 사용을 멈췄습니다. 앱을 완전히 종료한 뒤 다시 열어 주세요."
    UiMessage.AlarmReviewNeeded -> "저장된 알람 설정을 확인한 뒤 알람 방식을 직접 선택해 주세요."
    UiMessage.PeriodDaysInvalid -> "며칠 동안 드시는지 1에서 $MAX_PERIOD_DAYS 사이 숫자로 입력하거나 '종료일 없음'을 눌러 주세요."
}

/** "12월 2일 (수)" */
fun koreanDate(d: LocalDate): String {
    val dow = when (d.dayOfWeek) {
        DayOfWeek.MONDAY -> "월"
        DayOfWeek.TUESDAY -> "화"
        DayOfWeek.WEDNESDAY -> "수"
        DayOfWeek.THURSDAY -> "목"
        DayOfWeek.FRIDAY -> "금"
        DayOfWeek.SATURDAY -> "토"
        DayOfWeek.SUNDAY -> "일"
    }
    return "${d.month.number}월 ${d.day}일 ($dow)"
}

fun resultLabel(r: UserResult) = when (r) {
    UserResult.Taken -> "복용함"
    UserResult.Skipped -> "건너뜀"
    UserResult.Unsure -> "기억 안 남"
}

fun mealLabel(s: MealSlot) = when (s) {
    MealSlot.Breakfast -> "아침"
    MealSlot.Lunch -> "점심"
    MealSlot.Dinner -> "저녁"
}

@OptIn(ExperimentalTime::class)
fun statusLabel(o: OccurrenceEntry): String = when (o.systemStatus) {
    SystemStatus.Scheduled -> "예정"
    SystemStatus.Responded -> "응답함: " + (o.userResult?.let(::resultLabel) ?: "")
    SystemStatus.NoResponse -> "미응답"
    SystemStatus.NotificationFailed -> "알림 실패"
}

@OptIn(ExperimentalTime::class)
@Composable
fun MedicationFlowScreen(viewModel: MedicationFlowViewModel) {
    val state by viewModel.state.collectAsState()
    // Controls stay disabled until the persisted draft is shown, and for storage that cannot be used (or can no longer be
    // written safely); nothing claims success or emptiness before then.
    val editable = state.hydrated && !state.storageUnavailable
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("복약 알람", style = MaterialTheme.typography.headlineMedium, fontSize = 28.sp)
        if (!state.hydrated && !state.storageUnavailable) Text("저장된 설정을 불러오는 중입니다.", fontSize = 18.sp, modifier = Modifier.testTag("loading"))

        Text("1. 약 먹는 기간", style = MaterialTheme.typography.titleLarge, fontSize = 22.sp)
        val start = state.periodStart
        Text(
            "시작일: " + (start?.let { koreanDate(it) + if (it == state.today) " · 오늘" else "" } ?: "-"),
            fontSize = 20.sp, modifier = Modifier.testTag("period_start"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.onPeriodStartShift(-1) }, enabled = editable, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("period_start_minus")) {
                Text("하루 전", fontSize = 18.sp)
            }
            OutlinedButton(onClick = viewModel::onPeriodStartToday, enabled = editable, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("period_start_today")) {
                Text("오늘", fontSize = 18.sp)
            }
            OutlinedButton(onClick = { viewModel.onPeriodStartShift(1) }, enabled = editable, modifier = Modifier.heightIn(min = MinTouchTarget).testTag("period_start_plus")) {
                Text("하루 뒤", fontSize = 18.sp)
            }
        }
        LabeledField(
            label = "며칠 동안 드시나요? (예: 7)",
            tag = "period_days",
            value = if (state.noEndDate) "" else state.periodDaysText,
            onValueChange = viewModel::onPeriodDaysChanged,
            focusManager = focusManager,
            keyboard = keyboard,
            keyboardType = KeyboardType.Number,
            enabled = editable,
        )
        FilterChip(
            selected = state.noEndDate,
            onClick = { viewModel.onNoEndDateChanged(!state.noEndDate) },
            enabled = editable,
            label = { Text("종료일 없음 (계속 먹어요)", fontSize = 18.sp) },
            modifier = Modifier.heightIn(min = MinTouchTarget).testTag("period_no_end"),
        )
        val end = viewModel.draftEndDate(state)
        Text(
            when {
                state.noEndDate -> "끝나는 날 없이 매일 알람이 울려요."
                end != null -> "${koreanDate(end)}까지 매일 알람이 울려요."
                else -> "며칠 동안 드시는지 숫자로 입력해 주세요."
            },
            fontSize = 18.sp, modifier = Modifier.testTag("period_summary"),
        )

        Text("2. 식사 시간", style = MaterialTheme.typography.titleLarge, fontSize = 22.sp)
        Text("한 번만 입력하면 매일 같은 시간으로 알람을 맞춰요.", fontSize = 18.sp)
        MealSlot.entries.forEach { slot ->
            LabeledField(
                label = "${mealLabel(slot)} 식사 시간 (예: 08:00)",
                tag = "meal_${slot.wire}",
                value = state.mealInputs[slot] ?: "",
                onValueChange = { viewModel.onMealChanged(slot, it) },
                focusManager = focusManager,
                keyboard = keyboard,
                enabled = editable,
            )
        }
        Text("3. 알람 방식", style = MaterialTheme.typography.titleLarge, fontSize = 22.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AlarmMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.alarmMode == mode,
                    onClick = { viewModel.onAlarmModeChanged(mode) },
                    enabled = editable,
                    label = { Text(modeLabel(mode), fontSize = 18.sp) },
                    modifier = Modifier.heightIn(min = MinTouchTarget).testTag("mode_${mode.name}"),
                )
            }
        }
        if (state.alarmMode == AlarmMode.Fixed) {
            LabeledField(
                label = "알람 시각 (예: 21:00)",
                tag = "fixed_time",
                value = state.fixedTimeText,
                onValueChange = viewModel::onFixedTimeChanged,
                focusManager = focusManager,
                keyboard = keyboard,
                enabled = editable,
            )
        } else {
            LabeledField(
                label = "식사 몇 분 ${if (state.alarmMode == AlarmMode.Before) "전" else "후"} (기본 30분)",
                tag = "offset",
                value = state.offsetText,
                onValueChange = viewModel::onOffsetChanged,
                focusManager = focusManager,
                keyboard = keyboard,
                keyboardType = KeyboardType.Number,
                enabled = editable,
            )
        }
        Button(
            onClick = { dismissKeyboard(focusManager, keyboard); viewModel.save() },
            enabled = !state.isSaving && editable,
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("save"),
        ) { Text(if (state.isSaving) "저장 중…" else "저장", fontSize = 20.sp) }

        state.success?.let { Text(messageText(it), color = MaterialTheme.colorScheme.primary, fontSize = 18.sp, modifier = Modifier.testTag("success")) }
        state.error?.let { Text(messageText(it), color = MaterialTheme.colorScheme.error, fontSize = 18.sp, modifier = Modifier.testTag("error")) }
        if (state.notificationsDenied) {
            Text(
                "알림을 허용하지 않아서 약 드실 시간에 알람을 들을 수 없어요. 알람을 들으려면 설정에서 알림을 켜 주세요.",
                color = MaterialTheme.colorScheme.error, fontSize = 18.sp, modifier = Modifier.testTag("notifications_denied"),
            )
            Button(
                onClick = viewModel::openNotificationSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("open_settings"),
            ) { Text("설정 열기", fontSize = 20.sp) }
        }

        Text("오늘 드실 약", style = MaterialTheme.typography.titleLarge, fontSize = 22.sp)
        val todays = state.snapshot.occurrences.filter { it.scheduledAt.toLocalDateTime(it.zone).date == state.today }
        if (todays.isEmpty() && editable) {
            Text("오늘 예정된 알람이 없습니다.", fontSize = 18.sp, modifier = Modifier.testTag("empty_today"))
        }
        todays.forEach { o ->
            val time = formatLocalTime(o)
            Column(Modifier.fillMaxWidth().testTag("occurrence_${o.recordId}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$time · ${statusLabel(o)}", fontSize = 20.sp, modifier = Modifier.semantics { contentDescription = "$time ${statusLabel(o)}" })
                OutlinedButton(
                    onClick = { viewModel.openOccurrence(o.recordId) },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("open_${o.recordId}"),
                ) { Text("알람 열기", fontSize = 18.sp) }
            }
        }

        state.selectedOccurrenceId?.let {
            Text("복용 결과를 선택해 주세요", style = MaterialTheme.typography.titleLarge, fontSize = 22.sp)
            UserResult.entries.forEach { r ->
                Button(
                    onClick = { viewModel.selectResult(r) },
                    enabled = !state.isSaving && editable,
                    modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("result_${r.wire}"),
                ) { Text(resultLabel(r), fontSize = 20.sp) }
            }
        }

        if (state.confirmingDelete) {
            Text("모든 기록을 삭제할까요? 되돌릴 수 없습니다.", fontSize = 18.sp)
            Button(onClick = viewModel::confirmDeleteAll, enabled = !state.isSaving && editable, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("confirm_delete")) {
                Text("삭제", fontSize = 20.sp)
            }
            OutlinedButton(onClick = viewModel::cancelDeleteAll, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) { Text("취소", fontSize = 20.sp) }
        } else {
            OutlinedButton(onClick = viewModel::requestDeleteAll, enabled = editable, modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).testTag("delete_all")) {
                Text("모든 기록 삭제", fontSize = 18.sp)
            }
        }
    }
}

private fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus(force = true)
    keyboard?.hide()
}

/**
 * Label is a normal [Text] above the field, not the floating OutlinedTextField label: a floating label cannot wrap
 * and overlapped the control above it at the largest Dynamic Type size. Pressing Done (or 확인 next to a number
 * field) dismisses the keyboard.
 */
@Composable
private fun LabeledField(
    label: String,
    tag: String,
    value: String,
    onValueChange: (String) -> Unit,
    focusManager: FocusManager,
    keyboard: SoftwareKeyboardController?,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 18.sp, modifier = Modifier.testTag("${tag}_label"))
        val field: @Composable (Modifier) -> Unit = { m ->
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { dismissKeyboard(focusManager, keyboard) }),
                modifier = m.heightIn(min = MinTouchTarget).testTag(tag)
                    // The visible label above is a separate Text, so the field itself needs the accessible name
                    // (VoiceOver label / TalkBack content description); otherwise the input is announced as unnamed.
                    .semantics { contentDescription = label },
            )
        }
        if (keyboardType == KeyboardType.Number) {
            // The iOS number pad has no Done key: a visible 확인 button puts the keyboard away.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                field(Modifier.weight(1f))
                Button(
                    onClick = { dismissKeyboard(focusManager, keyboard) },
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = MinTouchTarget).testTag("${tag}_done"),
                ) { Text("확인", fontSize = 18.sp) }
            }
        } else {
            field(Modifier.fillMaxWidth())
        }
    }
}

private fun modeLabel(m: AlarmMode) = when (m) {
    AlarmMode.Before -> "식전"
    AlarmMode.After -> "식후"
    AlarmMode.Fixed -> "시각 지정"
}

@OptIn(ExperimentalTime::class)
internal fun formatLocalTime(o: OccurrenceEntry): String {
    val t = o.scheduledAt.toLocalDateTime(o.zone)
    return t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
}
