package carefull.feature.medication

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import carefull.domain.alarm.DEFAULT_ALARM_OFFSET_MINUTES
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.ChoiceRow
import carefull.ui.DangerButton
import carefull.ui.MoreBelowHint
import carefull.ui.PrimaryButton
import carefull.ui.ScreenHeader
import carefull.ui.SecondaryButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import carefull.feature.medication.envelope.EnvelopeCopy
import carefull.feature.medication.envelope.EnvelopeFlowViewModel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

/** Minimum touch target (지침 6: 56dp; the main button is 64dp, [carefull.ui.CarefullSizes]). */
val MinTouchTarget = 56.dp

/**
 * The fixed medication safety notice (MVP §6.7). Shown in 내 정보 > 앱 사용시 유의사항, no longer on this screen
 * (현 2026-12-07). Different from the Q&A notice ([carefull.qa.integration.QaFeature.DISCLAIMER]); its wording is fixed
 * by the project brief.
 */
/** First sentence of [MEDICATION_SAFETY_NOTICE]. */
const val MEDICATION_SAFETY_NOTICE_FIRST = "이 앱은 위험한 수치나 응급 상황을 감지하지 않습니다."
const val MEDICATION_SAFETY_NOTICE =
    "$MEDICATION_SAFETY_NOTICE_FIRST 몸이 이상하면 앱과 관계없이 의료기관 또는 119에 연락하세요."

fun messageText(m: UiMessage): String = when (m) {
    UiMessage.SaveSucceeded -> "저장했어요."
    UiMessage.SaveFailed -> "저장하지 못했어요. 다시 해 주세요."
    UiMessage.ResultSucceeded -> "기록했어요."
    UiMessage.ResultFailed -> "기록하지 못했어요. 다시 눌러 주세요."
    UiMessage.DeleteSucceeded -> "모든 기록을 지웠어요."
    UiMessage.DeleteFailed -> "지우지 못했어요. 다시 해 주세요."
    UiMessage.MealTimeInvalid -> "식사 시간을 08:00처럼 시와 분으로 적어 주세요."
    UiMessage.MealTimeMissing -> "식사 시간을 먼저 적어 주세요."
    UiMessage.OffsetInvalid -> "알람 간격은 1분부터 1440분 사이 숫자로 적어 주세요."
    UiMessage.FixedTimeInvalid -> "알람 시각을 21:00처럼 시와 분으로 적어 주세요."
    UiMessage.Stale -> "화면 정보가 바뀌었어요. 다시 확인하고 눌러 주세요."
    UiMessage.Rejected -> "요청을 처리하지 못했어요."
    UiMessage.StorageUnavailable -> "이 기기에서 기록을 안전하게 저장할 수 없어 사용을 멈췄어요. 앱을 완전히 끄고 다시 열어 주세요."
    UiMessage.AlarmReviewNeeded -> "저장된 알람 설정을 확인하고 알람 방식을 직접 골라 주세요."
    UiMessage.AlreadyTaken -> "이미 '${resultLabel(UserResult.Taken)}'으로 기록했어요."
    UiMessage.AlreadySkipped -> "이미 '${resultLabel(UserResult.Skipped)}'으로 기록했어요."
    UiMessage.AlreadyUnsure -> "이미 '${resultLabel(UserResult.Unsure)}'으로 기록했어요."
    UiMessage.TimesIncomplete -> "먹는 횟수만큼 알림받을 시간을 모두 적어 주세요. '시간 추가'를 누르면 칸이 늘어요."
    UiMessage.TimesDuplicate -> "같은 시간이 두 번 들어 있어요. 시간을 서로 다르게 적어 주세요."
    UiMessage.PeriodDaysInvalid -> "며칠 동안 드시는지 1부터 $MAX_PERIOD_DAYS 사이 숫자로 적거나 '끝나는 날 없이 계속 먹어요'를 골라 주세요."
    UiMessage.TooManyAlarmTimes -> "알람 시각이 너무 많아요. 하루 24개 시각까지 정할 수 있어요."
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

/** Words for a dose result on screen and on the notification buttons (현 2026-12-06). Stored values stay `taken/skipped/unsure`. */
fun resultLabel(r: UserResult) = when (r) {
    UserResult.Taken -> "약 먹음"
    UserResult.Skipped -> "약 안 먹음"
    UserResult.Unsure -> "기억이 안남"
}

fun mealLabel(s: MealSlot) = when (s) {
    MealSlot.Breakfast -> "아침"
    MealSlot.Lunch -> "점심"
    MealSlot.Dinner -> "저녁"
    MealSlot.Bedtime -> "취침"
}

@OptIn(ExperimentalTime::class)
fun statusLabel(o: OccurrenceEntry): String = when (o.systemStatus) {
    SystemStatus.Scheduled -> "예정"
    SystemStatus.Responded -> o.userResult?.let(::resultLabel) ?: "기록함"
    SystemStatus.NoResponse -> "아직 기록 안 함"
    SystemStatus.NotificationFailed -> "알림 실패"
}

/** Medication tab for hosts without the tab bar: the envelope flow and its screens open over the day list. */
@Composable
fun MedicationFlowScreen(viewModel: MedicationFlowViewModel, envelope: EnvelopeFlowViewModel) {
    carefull.feature.medication.envelope.MedicationHost(viewModel, envelope)
}

/**
 * Medication tab. "오늘 드실 약" is the first screen (지침 5: the daily task on top); the pill-envelope flow and the manual
 * editor open over it, driven by [envelope]'s step (see [carefull.feature.medication.envelope.MedicationHost]).
 * A card button calls [MedicationFlowViewModel.openOccurrence] then [MedicationFlowViewModel.selectResult].
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun TodayScreen(viewModel: MedicationFlowViewModel, state: MedicationUiState, envelope: EnvelopeFlowViewModel) {
    // Controls stay disabled until the persisted draft is shown, and for storage that cannot be used (or can no longer be
    // written safely); nothing claims success or emptiness before then.
    val editable = state.hydrated && !state.storageUnavailable
    var lastTapped by remember { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).testTag("medication_scroll"),
            verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
        ) {
            ScreenHeader("복약", titleTag = "medication_title")
            Text("오늘 드실 약", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("today_heading"))
            state.today?.let { Text(koreanDate(it), fontSize = CarefullSizes.Small, color = CarefullColors.Ink2) }
            if (!state.hydrated && !state.storageUnavailable) Text("저장된 설정을 불러오는 중이에요.", fontSize = CarefullSizes.Small, modifier = Modifier.testTag("loading"))
            if (state.error == UiMessage.StorageUnavailable) {
                Text(messageText(UiMessage.StorageUnavailable), color = CarefullColors.Danger, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("error"))
            }
            if (state.notificationsDenied) {
                Text(
                    "알림을 허용하지 않아서 약 드실 시간에 알람을 들을 수 없어요. 알람을 들으려면 설정에서 알림을 켜 주세요.",
                    color = CarefullColors.Danger, fontSize = CarefullSizes.Small, modifier = Modifier.testTag("notifications_denied"),
                )
                PrimaryButton("설정 열기", viewModel::openNotificationSettings, Modifier.fillMaxWidth().testTag("open_settings"))
            }

            val todays = todaysOccurrences(state.snapshot.occurrences, state.today)
            val labels = remember(state.snapshot, state.today) { viewModel.todayDoses(state).flatMap { it.items }.associate { it.occurrenceRecordId to it.label } }
            if (todays.isEmpty() && editable) {
                Text("오늘 예정된 알람이 없어요.", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("empty_today"))
            }
            // Every time of today as a compact card list (현 2026-12-07, like a medicine-list screen): time badge, status in
            // words, one card open at a time for its result buttons (the first not yet recorded is open at the start).
            var openId by remember { mutableStateOf<String?>(null) }
            val shownId = openId ?: todays.firstOrNull { it.systemStatus != SystemStatus.Responded }?.recordId
            todays.forEach { o ->
                val feedback = if (lastTapped == o.recordId) {
                    state.success?.takeIf { it == UiMessage.ResultSucceeded }
                        ?: state.error?.takeIf {
                            it == UiMessage.ResultFailed || it == UiMessage.Stale || it == UiMessage.Rejected ||
                                it == UiMessage.AlreadyTaken || it == UiMessage.AlreadySkipped || it == UiMessage.AlreadyUnsure
                        }
                } else null
                DoseCard(
                    o, expanded = shownId == o.recordId, enabled = editable && !state.isSaving, feedback = feedback,
                    envelopeLabel = if (state.snapshot.envelopes.size > 1) labels[o.recordId] else null,
                    onToggle = { openId = if (shownId == o.recordId) "" else o.recordId },
                ) { r ->
                    openId = o.recordId // stays open to show what was recorded
                    lastTapped = o.recordId
                    viewModel.openOccurrence(o.recordId)
                    viewModel.selectResult(r)
                }
            }
            // The envelope entries (AC-01): the daily task above, the occasional ones below. Scanning is the main action where the
            // platform can read a photo; without it, typing the times is.
            val scanAvailable = envelope.scanAvailable
            if (scanAvailable) {
                PrimaryButton(EnvelopeCopy.SCAN_ENTRY, envelope::onScanEntry, Modifier.fillMaxWidth().testTag("open_scan_entry"), enabled = editable)
                SecondaryButton(EnvelopeCopy.MANUAL_ENTRY, envelope::onManualEntry, Modifier.fillMaxWidth().testTag("open_manual_entry"), enabled = editable)
            } else {
                PrimaryButton(EnvelopeCopy.MANUAL_ENTRY, envelope::onManualEntry, Modifier.fillMaxWidth().testTag("open_manual_entry"), enabled = editable)
                Text(EnvelopeCopy.SCAN_UNAVAILABLE, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("scan_unavailable"))
            }
            if (state.snapshot.envelopes.isNotEmpty() || state.snapshot.meals.isNotEmpty() || state.storageUnavailable) {
                SecondaryButton(EnvelopeCopy.LIST_ENTRY, envelope::onOpenList, Modifier.fillMaxWidth().testTag("open_envelope_list"), enabled = state.hydrated)
            }
        }
        MoreBelowHint(scroll)
        }
    }
    }
}

/** Today's occurrences in time order: the day is the one in the occurrence's own zone. */
@OptIn(ExperimentalTime::class)
internal fun todaysOccurrences(all: List<OccurrenceEntry>, today: LocalDate?): List<OccurrenceEntry> =
    all.filter { it.scheduledAt.toLocalDateTime(it.zone).date == today }.sortedBy { it.scheduledAt }

/** "08:30 · 약 먹음": the line of one dose in the overview (the same words as the card and the notification buttons). */
@OptIn(ExperimentalTime::class)
internal fun overviewLine(o: OccurrenceEntry): String = "${formatLocalTime(o)} · ${statusLabel(o)}"

/** One dose of today: time badge, status in words and a coloured edge; pressing it opens the three result buttons. */
@OptIn(ExperimentalTime::class)
@Composable
private fun DoseCard(o: OccurrenceEntry, expanded: Boolean, enabled: Boolean, feedback: UiMessage?, envelopeLabel: String?, onToggle: () -> Unit, onResult: (UserResult) -> Unit) {
    val time = formatLocalTime(o)
    val status = statusLabel(o)
    val edge = when {
        o.systemStatus == SystemStatus.Responded && o.userResult == UserResult.Taken -> CarefullColors.Success
        o.systemStatus == SystemStatus.NoResponse || o.systemStatus == SystemStatus.NotificationFailed -> CarefullColors.Danger
        else -> CarefullColors.Primary
    }
    Row(
        // Border first, then clip inside it: the coloured edge follows the rounded corners instead of poking out of them.
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).border(2.dp, CarefullColors.Border, RoundedCornerShape(12.dp))
            .padding(2.dp).clip(RoundedCornerShape(10.dp)).testTag("occurrence_${o.recordId}"),
    ) {
        Box(Modifier.width(8.dp).fillMaxHeight().background(edge))
        Column(Modifier.weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = MinTouchTarget)
                    .clickable(role = Role.Button, onClick = onToggle)
                    .testTag("status_${o.recordId}")
                    .semantics(mergeDescendants = true) {
                        contentDescription = "$time $status, " + (envelopeLabel?.let { "$it, " } ?: "") + if (expanded) "기록 버튼 접기" else "눌러서 기록하기"
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(time, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = edge)
                Column(Modifier.weight(1f)) {
                    Text("$status", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    if (envelopeLabel != null) Text(envelopeLabel, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("envelope_of_${o.recordId}"))
                }
                Text(if (expanded) "⌃" else "›", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Ink2)
            }
            if (expanded) {
                UserResult.entries.forEach { r ->
                    val chosen = o.systemStatus == SystemStatus.Responded && o.userResult == r
                    val tag = Modifier.fillMaxWidth().testTag("result_${r.wire}_${o.recordId}")
                    if (chosen) {
                        // The recorded answer: filled, with a check and "선택됨" (지침 1); pressing it again records it again.
                        PrimaryButton("✓ ${resultLabel(r)} · 선택됨", { onResult(r) }, tag.semantics { contentDescription = "${resultLabel(r)}, 선택됨" }, enabled = enabled)
                    } else {
                        SecondaryButton(resultLabel(r), { onResult(r) }, tag, enabled = enabled, fontSize = CarefullSizes.Body)
                    }
                }
            }
            feedback?.let {
                val ok = it == UiMessage.ResultSucceeded
                val already = it == UiMessage.AlreadyTaken || it == UiMessage.AlreadySkipped || it == UiMessage.AlreadyUnsure
                Text(
                    messageText(it),
                    color = if (ok) CarefullColors.Success else if (already) CarefullColors.Ink else CarefullColors.Danger,
                    fontSize = CarefullSizes.Body,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag(if (ok) "success" else if (already) "already_recorded" else "error"),
                )
            }
        }
    }
}

private fun stepTitle(step: Int) = when (step) {
    1 -> "약 먹는 기간"
    2 -> "하루에 몇 번"
    else -> "알림받을 시간"
}

/** Alarm settings in three steps (지침 5), one task per screen; saving on the last step, erasing at its bottom. */
@Composable
internal fun AlarmSettingsScreen(viewModel: MedicationFlowViewModel, state: MedicationUiState, onClose: () -> Unit, onBack: () -> Unit = onClose) {
    val editable = state.hydrated && !state.storageUnavailable
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var step by remember { mutableStateOf(1) }
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }
    fun go(to: Int) { dismissKeyboard(focusManager, keyboard); step = to }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).testTag("settings_scroll"),
            verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
        ) {
            ScreenHeader("알람 설정", onBack = { dismissKeyboard(focusManager, keyboard); onBack() }, backTag = "settings_back")
            Text("$step/3 ${stepTitle(step)}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("settings_step"))
            if (state.error == UiMessage.StorageUnavailable) {
                Text(messageText(UiMessage.StorageUnavailable), color = CarefullColors.Danger, fontSize = CarefullSizes.Body)
            }
            if (state.draftFromPhoto && step == 1) Text(EnvelopeCopy.MANUAL_FROM_PHOTO, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("manual_from_photo"))
            when (step) {
                1 -> PeriodStep(viewModel, state, editable, focusManager, keyboard)
                2 -> DoseCountStep(viewModel, state, editable)
                else -> TimesStep(viewModel, state, editable, focusManager, keyboard)
            }
        }
        MoreBelowHint(scroll)
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shown = (state.success?.takeIf { it == UiMessage.SaveSucceeded }) ?: state.error?.takeIf {
                it != UiMessage.StorageUnavailable && it != UiMessage.DeleteFailed && it != UiMessage.ResultFailed &&
                    it != UiMessage.AlreadyTaken && it != UiMessage.AlreadySkipped && it != UiMessage.AlreadyUnsure
            }
            shown?.let { m ->
                val ok = m == UiMessage.SaveSucceeded
                Text(
                    messageText(m),
                    color = if (ok) CarefullColors.Success else CarefullColors.Danger,
                    fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag(if (ok) "success" else "error"),
                )
                // Point to the step that holds the field to fix.
                val fixStep = when (m) {
                    UiMessage.PeriodDaysInvalid -> 1
                    UiMessage.TimesIncomplete -> 3
                    UiMessage.FixedTimeInvalid, UiMessage.TimesDuplicate -> 3
                    else -> null
                }
                if (fixStep != null && fixStep != step) {
                    SecondaryButton("$fixStep/3 ${stepTitle(fixStep)} 고치기", { go(fixStep) }, Modifier.fillMaxWidth().testTag("settings_fix"))
                }
                if (ok) SecondaryButton("오늘 드실 약 보기", onClose, Modifier.fillMaxWidth().testTag("settings_done"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
                if (step > 1) SecondaryButton("이전 단계", { go(step - 1) }, Modifier.weight(1f).testTag("settings_prev"))
                if (step < 3) {
                    PrimaryButton("다음 단계", { go(step + 1) }, Modifier.weight(1f).testTag("settings_next"))
                } else {
                    PrimaryButton(
                        if (state.isSaving) "저장 중…" else "저장",
                        { dismissKeyboard(focusManager, keyboard); viewModel.save() },
                        Modifier.weight(1f).testTag("save"),
                        enabled = !state.isSaving && editable,
                    )
                }
            }
        }
    }
}

@Composable
internal fun StepHeading(text: String) = Text(text, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold)

@Composable
internal fun Example(text: String, tag: String) = Text(text, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag(tag))

@Composable
private fun PeriodStep(viewModel: MedicationFlowViewModel, state: MedicationUiState, editable: Boolean, focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    StepHeading("약을 먹기 시작하는 날")
    val start = state.periodStart
    Text(
        "시작일: " + (start?.let { koreanDate(it) + if (it == state.today) " · 오늘" else "" } ?: "-"),
        fontSize = CarefullSizes.Body, modifier = Modifier.testTag("period_start"),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
        SecondaryButton("하루 전", { viewModel.onPeriodStartShift(-1) }, Modifier.weight(1f).testTag("period_start_minus"), enabled = editable)
        SecondaryButton("오늘", viewModel::onPeriodStartToday, Modifier.weight(1f).testTag("period_start_today"), enabled = editable)
        SecondaryButton("하루 뒤", { viewModel.onPeriodStartShift(1) }, Modifier.weight(1f).testTag("period_start_plus"), enabled = editable)
    }
    StepHeading("언제까지 드세요")
    ChoiceRow("끝나는 날 없이 계속 먹어요 (기본값)", state.noEndDate, { viewModel.onNoEndDateChanged(true) }, Modifier.testTag("period_no_end"), enabled = editable)
    ChoiceRow("정한 날 수만큼 먹어요", !state.noEndDate, { viewModel.onNoEndDateChanged(false) }, Modifier.testTag("period_has_end"), enabled = editable)
    if (!state.noEndDate) {
        LabeledField(
            label = "먹는 날 수",
            tag = "period_days",
            value = state.periodDaysText,
            onValueChange = viewModel::onPeriodDaysChanged,
            focusManager = focusManager,
            keyboard = keyboard,
            keyboardType = KeyboardType.Number,
            enabled = editable,
        )
        Example("예시: 일주일 동안 먹으면 7", "period_days_example")
    }
    val end = viewModel.draftEndDate(state)
    Text(
        when {
            state.noEndDate -> "끝나는 날 없이 매일 알람이 울려요."
            end != null -> "${koreanDate(end)}까지 매일 알람이 울려요."
            else -> "며칠 동안 드시는지 숫자로 적어 주세요."
        },
        fontSize = CarefullSizes.Body, modifier = Modifier.testTag("period_summary"),
    )
}

@Composable
private fun DoseCountStep(viewModel: MedicationFlowViewModel, state: MedicationUiState, editable: Boolean) {
    val count = viewModel.doseCountOf(state)
    StepHeading("하루에 약을 몇 번 드세요")
    Text("$count 번", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("dose_count_value").semantics { contentDescription = "하루 ${count}번" })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
        SecondaryButton("한 번 줄이기", { viewModel.onDoseCountChanged(count - 1) }, Modifier.weight(1f).testTag("dose_count_minus"), enabled = editable && count > 1)
        SecondaryButton("한 번 늘리기", { viewModel.onDoseCountChanged(count + 1) }, Modifier.weight(1f).testTag("dose_count_plus"), enabled = editable && count < MAX_DOSES_PER_DAY)
    }
    Example("하루 최대 ${MAX_DOSES_PER_DAY}번까지 고를 수 있어요. 다음 단계에서 알림받을 시간을 정해요.", "dose_count_example")
}

@Composable
private fun TimesStep(viewModel: MedicationFlowViewModel, state: MedicationUiState, editable: Boolean, focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    val count = viewModel.doseCountOf(state)
    val times = viewModel.timesOf(state)
    Text("하루 ${count}번 드시니 알림받을 시간을 ${count}개 정해 주세요.", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("times_summary"))
    Example("예시: 아침 8시는 08:00, 밤 9시는 21:00", "times_example")
    times.forEachIndexed { i, value ->
        LabeledField(
            label = "알림받을 시간 ${i + 1}",
            tag = "time_$i",
            value = value,
            onValueChange = { viewModel.onTimeChanged(i, it) },
            focusManager = focusManager,
            keyboard = keyboard,
            enabled = editable,
        )
    }
    if (times.size < count) {
        SecondaryButton("＋ 시간 추가", { viewModel.onAddTime() }, Modifier.fillMaxWidth().testTag("add_time"), enabled = editable)
    }
    Text("약 먹음·약 안 먹음·기억이 안남 중 하나를 누르기 전까지 10분마다 다시 알려 드려요.", fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("repeat_note"))

}

internal fun dismissKeyboard(focusManager: FocusManager, keyboard: SoftwareKeyboardController?) {
    focusManager.clearFocus(force = true)
    keyboard?.hide()
}

/**
 * Label is a normal [Text] above the field, not the floating OutlinedTextField label: a floating label cannot wrap
 * and overlapped the control above it at the largest Dynamic Type size. Pressing Done (or 확인 next to a number
 * field) dismisses the keyboard.
 */
@Composable
internal fun LabeledField(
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
        Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("${tag}_label"))
        val field: @Composable (Modifier) -> Unit = { m ->
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = CarefullSizes.Body),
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
                SecondaryButton("확인", { dismissKeyboard(focusManager, keyboard) }, Modifier.testTag("${tag}_done"), enabled = enabled)
            }
        } else {
            field(Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalTime::class)
internal fun formatLocalTime(o: OccurrenceEntry): String {
    val t = o.scheduledAt.toLocalDateTime(o.zone)
    return t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
}
