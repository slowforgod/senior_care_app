package carefull.feature.medication

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalDensity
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
import carefull.domain.care.MAX_RUNNING_SCHEDULES
import carefull.domain.care.OccurrenceEntry
import carefull.domain.care.ScheduleView
import kotlinx.datetime.daysUntil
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
    UiMessage.ScheduleLimit -> "일정은 ${MAX_RUNNING_SCHEDULES}개까지 만들 수 있어요. 끝난 일정이나 안 쓰는 일정을 지워 주세요."
    UiMessage.ScheduleDeleted -> "일정을 지웠어요. 오늘 목록에서도 사라졌어요. 남긴 복용 기록은 앱 안에 저장돼 있어요."
    UiMessage.ScheduleDeleteFailed -> "일정을 지우지 못했어요. 목록을 확인하고 다시 해 주세요."
    UiMessage.PeriodDaysInvalid -> "며칠 동안 드시는지 1부터 $MAX_PERIOD_DAYS 사이 숫자로 적거나 '끝나는 날 없이 계속 먹어요'를 골라 주세요."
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
}

/**
 * The words under a dose's time (현 2026-12-12): "복용함" once 약 먹음 is recorded, otherwise "미복용", with the reason in
 * words when the time has passed without an answer or the alarm could not be shown (never by colour alone).
 */
@OptIn(ExperimentalTime::class)
fun doseStatusText(o: OccurrenceEntry): String = when {
    doseTaken(o) -> "복용함"
    o.systemStatus == SystemStatus.NoResponse -> "미복용 · 시간이 지났어요"
    o.systemStatus == SystemStatus.NotificationFailed -> "미복용 · 알림 실패"
    else -> "미복용"
}

/** Medication tab with its own settings sub-screen state (used where there are no tabs). */
@Composable
fun MedicationFlowScreen(viewModel: MedicationFlowViewModel) {
    var open by remember { mutableStateOf(false) }
    MedicationFlowScreen(viewModel, open) { open = it }
}

/**
 * First screen "오늘 드실 약": each dose is a card with its result buttons (지침 5: the daily task on top), then
 * "내 복약 일정" (one card per schedule with 고치기 and 이 일정 알람 지우기, 새 복약 일정 추가, 끝난 일정) and, at the
 * very bottom, 모든 기록 지우기. The schedule editor is a sub-screen in three steps (1/3 기간, 2/3 하루에 몇 번, 3/3
 * 알림받을 시간) that returns to the list after saving. A dose card button calls
 * [MedicationFlowViewModel.openOccurrence] then [MedicationFlowViewModel.selectResult].
 */
@OptIn(ExperimentalTime::class)
@Composable
fun MedicationFlowScreen(viewModel: MedicationFlowViewModel, settingsOpen: Boolean, onSettingsOpenChange: (Boolean) -> Unit) {
    val state by viewModel.state.collectAsState()
    if (settingsOpen) AlarmSettingsScreen(viewModel, state) { onSettingsOpenChange(false) }
    else TodayScreen(viewModel, state) { onSettingsOpenChange(true) }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun TodayScreen(viewModel: MedicationFlowViewModel, state: MedicationUiState, openSettings: () -> Unit) {
    val listMessage = (state.success?.takeIf { it == UiMessage.SaveSucceeded || it == UiMessage.ScheduleDeleted })
        ?: state.error?.takeIf { it == UiMessage.ScheduleDeleteFailed || it == UiMessage.ScheduleLimit }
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
            listMessage?.let { m ->
                val ok = m == UiMessage.SaveSucceeded || m == UiMessage.ScheduleDeleted
                Text(
                    messageText(m), color = if (ok) CarefullColors.Success else CarefullColors.Danger,
                    fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag(if (ok) "success" else "error"),
                )
            }
            if (state.notificationsDenied) {
                Text(
                    "알림을 허용하지 않아서 약 드실 시간에 알람을 들을 수 없어요. 알람을 들으려면 설정에서 알림을 켜 주세요.",
                    color = CarefullColors.Danger, fontSize = CarefullSizes.Small, modifier = Modifier.testTag("notifications_denied"),
                )
                PrimaryButton("설정 열기", viewModel::openNotificationSettings, Modifier.fillMaxWidth().testTag("open_settings"))
            }

            val todays = todaysOccurrences(state.snapshot.occurrences, state.today, state.snapshot.schedules)
            if (todays.isEmpty() && editable) {
                Text("오늘 예정된 알람이 없어요.", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("empty_today"))
            }
            // One box per schedule with every time of today in it (현 2026-12-12). Each time has a single "복용함" check at
            // its right end: checked records 약 먹음 and turns the row green; unchecked means 미복용 (pressing again undoes it).
            // Unchecking asks once first (현 2026-12-12, 가): it records 약 안 먹음 and stops the 10-minute reminders.
            var confirmingUncheck by remember { mutableStateOf<String?>(null) }
            todayGroups(todays, state.snapshot.schedules).forEach { (title, doses) ->
                TodayScheduleBox(title) {
                    doses.forEach { o ->
                        val feedback = if (lastTapped == o.recordId) {
                            state.success?.takeIf { it == UiMessage.ResultSucceeded }
                                ?: state.error?.takeIf {
                                    it == UiMessage.ResultFailed || it == UiMessage.Stale || it == UiMessage.Rejected ||
                                        it == UiMessage.AlreadyTaken || it == UiMessage.AlreadySkipped
                                }
                        } else null
                        fun record(r: UserResult) {
                            confirmingUncheck = null
                            lastTapped = o.recordId
                            viewModel.openOccurrence(o.recordId)
                            viewModel.selectResult(r)
                        }
                        DoseRow(
                            o, enabled = editable && !state.isSaving, feedback = feedback,
                            confirmingUncheck = confirmingUncheck == o.recordId,
                            onCheck = { record(UserResult.Taken) },
                            onAskUncheck = { confirmingUncheck = o.recordId; lastTapped = null },
                            onConfirmUncheck = { record(UserResult.Skipped) },
                            onCancelUncheck = { confirmingUncheck = null },
                        )
                    }
                }
            }
            SchedulesSection(viewModel, state, editable, openSettings)
            DeleteAllSection(viewModel, state, editable)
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

/**
 * Today's list on screen: only doses of schedules that still exist (현 2026-12-12: a deleted schedule disappears from the
 * list with its alarms). Its records already kept stay stored (history, family sharing); they are just not listed.
 */
@OptIn(ExperimentalTime::class)
internal fun todaysOccurrences(all: List<OccurrenceEntry>, today: LocalDate?, schedules: List<ScheduleView>): List<OccurrenceEntry> =
    todaysOccurrences(all, today).filter { o -> schedules.any { it.id == o.scheduleId } }

/**
 * Today's doses, one group per schedule in [schedules] order (by number, then id), each in time order. Grouped by the
 * schedule's identity, never by its number: two schedules can share a number after a merge. A dose of a schedule not in
 * [schedules] (deleted) is left out. The title is "일정 N", or null when there is one schedule (nothing to tell apart).
 */
@OptIn(ExperimentalTime::class)
internal fun todayGroups(todays: List<OccurrenceEntry>, schedules: List<ScheduleView>): List<Pair<String?, List<OccurrenceEntry>>> =
    schedules.mapNotNull { s ->
        val doses = todays.filter { it.scheduleId == s.id }.sortedBy { it.scheduledAt }
        if (doses.isEmpty()) null else (if (schedules.size >= 2) "일정 ${s.no}" else null) to doses
    }

@Composable
private fun TodayScheduleBox(title: String?, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(2.dp, CarefullColors.Border, RoundedCornerShape(12.dp)).padding(10.dp)
            .testTag("today_box"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        title?.let { Text(it, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() }) }
        content()
    }
}

/** "복용함" once 약 먹음 is recorded; anything else (no answer yet, or an answer other than 약 먹음) is 미복용. */
internal fun doseTaken(o: OccurrenceEntry): Boolean = o.systemStatus == SystemStatus.Responded && o.userResult == UserResult.Taken

/**
 * One time inside a schedule box: time and 복용함/미복용 on the left, the 복용함 check at the right end (below the time at
 * the largest text sizes, so nothing is squeezed). Green once taken. Unchecking asks first, inside the row.
 */
@OptIn(ExperimentalTime::class)
@Composable
private fun DoseRow(
    o: OccurrenceEntry,
    enabled: Boolean,
    feedback: UiMessage?,
    confirmingUncheck: Boolean,
    onCheck: () -> Unit,
    onAskUncheck: () -> Unit,
    onConfirmUncheck: () -> Unit,
    onCancelUncheck: () -> Unit,
) {
    val time = formatLocalTime(o)
    val taken = doseTaken(o)
    val status = doseStatusText(o)
    val timeColor = when {
        taken -> CarefullColors.Success
        o.systemStatus == SystemStatus.NoResponse || o.systemStatus == SystemStatus.NotificationFailed -> CarefullColors.Danger
        else -> CarefullColors.Primary
    }
    val stacked = LocalDensity.current.fontScale >= 1.5f
    // The question only makes sense while the dose is 복용함: if it stops being so while open (sync, a restore), close it so
    // "체크 풀기" can never record 약 안 먹음 on a dose that was not taken (re-review P3-1).
    LaunchedEffect(taken) { if (!taken && confirmingUncheck) onCancelUncheck() }
    val asking = confirmingUncheck && taken
    Column(
        Modifier.fillMaxWidth()
            .background(if (taken) CarefullColors.SuccessContainer else CarefullColors.Paper, RoundedCornerShape(10.dp))
            .border(2.dp, if (taken) CarefullColors.Success else CarefullColors.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("occurrence_${o.recordId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val label = @Composable { m: Modifier ->
            Column(m.testTag("status_${o.recordId}").semantics(mergeDescendants = true) { contentDescription = "$time $status" }) {
                Text(time, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = timeColor)
                Text(status, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, color = if (taken) CarefullColors.Success else CarefullColors.Ink2)
            }
        }
        val check = @Composable { m: Modifier ->
            TakenCheck(taken, enabled && !asking, m.testTag("taken_check_${o.recordId}").semantics { contentDescription = "복용함 체크 ($time)" }) {
                if (taken) onAskUncheck() else onCheck()
            }
        }
        if (stacked) {
            label(Modifier.fillMaxWidth())
            check(Modifier.fillMaxWidth())
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                label(Modifier.weight(1f))
                check(Modifier)
            }
        }
        if (asking) {
            Text(
                "체크를 풀면 '${resultLabel(UserResult.Skipped)}'으로 기록되고, 이 시간의 다시 알림도 멈춰요. 체크를 풀까요?",
                fontSize = CarefullSizes.Body, color = CarefullColors.Danger,
                modifier = Modifier.testTag("uncheck_confirm_text").semantics { liveRegion = LiveRegionMode.Polite },
            )
            DangerButton("체크 풀기", onConfirmUncheck, Modifier.fillMaxWidth().testTag("confirm_uncheck"), enabled = enabled, filled = true)
            SecondaryButton("그대로 두기", onCancelUncheck, Modifier.fillMaxWidth().testTag("cancel_uncheck"))
        }
        feedback?.let {
            val ok = it == UiMessage.ResultSucceeded
            val already = it == UiMessage.AlreadyTaken || it == UiMessage.AlreadySkipped
            Text(
                messageText(it), color = if (ok) CarefullColors.Success else if (already) CarefullColors.Ink else CarefullColors.Danger,
                fontSize = CarefullSizes.Small, fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag(if (ok) "success" else if (already) "already_recorded" else "error"),
            )
        }
    }
}

/** The "복용함" check: an empty box when not taken, a filled green box with ✓ when taken. Reads as a checkbox. */
@Composable
private fun TakenCheck(checked: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier.heightIn(min = MinTouchTarget).clip(shape)
            .background(if (checked) CarefullColors.Success else CarefullColors.Paper)
            .border(2.dp, if (!enabled) CarefullColors.Ink2 else if (checked) CarefullColors.Success else CarefullColors.Primary, shape)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Box(
            Modifier.size(26.dp).background(CarefullColors.Paper, RoundedCornerShape(6.dp))
                .border(2.dp, if (checked) CarefullColors.Paper else CarefullColors.Primary, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) { if (checked) Text("✓", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Success) }
        Text("복용함", fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, color = if (checked) CarefullColors.Paper else CarefullColors.Primary)
    }
}

/** "일정 2 · 12월 11일부터 5일" or "일정 2 · 12월 11일부터 (종료일 없음)". */
internal fun scheduleTitle(s: ScheduleView): String {
    val p = s.period ?: return "일정 ${s.no}"
    val tail = p.endDate?.let { "${p.startDate.daysUntil(it) + 1}일" } ?: "(종료일 없음)"
    return "일정 ${s.no} · ${p.startDate.month.number}월 ${p.startDate.day}일부터 $tail"
}

/** "내 복약 일정": one card per running schedule, the add button (or the five-schedule note) and the folded 끝난 일정. */
@Composable
private fun SchedulesSection(viewModel: MedicationFlowViewModel, state: MedicationUiState, editable: Boolean, openEditor: () -> Unit) {
    val running = state.snapshot.schedules.filter { !it.ended }
    val ended = state.snapshot.schedules.filter { it.ended }
    var showEnded by remember { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    Text("내 복약 일정", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("schedules_heading"))
    if (editable && state.snapshot.schedules.isEmpty()) {
        Text("아직 복약 일정이 없어요", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("empty_schedules"))
    } else if (editable && running.isEmpty()) {
        Text("진행 중인 복약 일정이 없어요", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("no_running_schedules"))
    }
    running.forEach { s ->
        ScheduleCard(
            s, scheduleAlarmTimes(state.snapshot, s), confirming = state.deletingSchedule == s.id, enabled = editable && !state.isSaving, endedCard = false,
            onEdit = { if (viewModel.startEditing(s.id)) openEditor() },
            onAskDelete = { viewModel.requestDeleteSchedule(s.id) },
            onConfirmDelete = viewModel::confirmDeleteSchedule,
            onCancelDelete = viewModel::cancelDeleteSchedule,
        )
    }
    if (running.size >= MAX_RUNNING_SCHEDULES) {
        Text(messageText(UiMessage.ScheduleLimit), fontSize = CarefullSizes.Body, modifier = Modifier.testTag("schedule_limit"))
    } else {
        PrimaryButton("새 복약 일정 추가", { if (viewModel.startNewSchedule()) openEditor() }, Modifier.fillMaxWidth().testTag("add_schedule"), enabled = editable)
    }
    if (ended.isNotEmpty()) {
        SecondaryButton(
            if (showEnded) "끝난 일정 접기" else "끝난 일정 ${ended.size}개 보기", { showEnded = !showEnded },
            Modifier.fillMaxWidth().testTag("toggle_ended"),
        )
        if (showEnded) ended.forEach { s ->
            ScheduleCard(
                s, scheduleAlarmTimes(state.snapshot, s), confirming = state.deletingSchedule == s.id, enabled = editable && !state.isSaving, endedCard = true,
                onEdit = {},
                onAskDelete = { viewModel.requestDeleteSchedule(s.id) },
                onConfirmDelete = viewModel::confirmDeleteSchedule,
                onCancelDelete = viewModel::cancelDeleteSchedule,
            )
        }
    }
}

/**
 * One schedule: its name (number, start, length), the alarm times, and buttons stacked one under the other so nothing is
 * cut off at the largest text size. Deleting asks first, in the card.
 */
@Composable
private fun ScheduleCard(
    s: ScheduleView,
    times: List<String>,
    confirming: Boolean,
    enabled: Boolean,
    endedCard: Boolean,
    onEdit: () -> Unit,
    onAskDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().border(2.dp, CarefullColors.Border, RoundedCornerShape(12.dp)).padding(12.dp).testTag("schedule_card_${s.no}"),
        verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
    ) {
        Text(scheduleTitle(s), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("schedule_title_${s.no}"))
        Text(
            if (endedCard) "끝난 일정이에요. 알람은 울리지 않아요." else if (times.isEmpty()) "알림 시각이 없어요" else "알림 " + times.joinToString(" · "),
            fontSize = CarefullSizes.Body, modifier = Modifier.testTag("schedule_times_${s.no}"),
        )
        if (confirming) {
            Text("이 일정의 알람이 더 이상 울리지 않아요. 오늘 목록에서도 사라지고, 지금까지 남긴 복용 기록은 앱 안에 저장돼요.", fontSize = CarefullSizes.Body, color = CarefullColors.Danger, modifier = Modifier.testTag("delete_schedule_text"))
            DangerButton("지우기", onConfirmDelete, Modifier.fillMaxWidth().testTag("confirm_delete_schedule"), enabled = enabled, filled = true)
            SecondaryButton("취소", onCancelDelete, Modifier.fillMaxWidth().testTag("cancel_delete_schedule"))
        } else {
            if (!endedCard) {
                SecondaryButton("고치기", onEdit, Modifier.fillMaxWidth().testTag("edit_schedule_${s.no}").semantics { contentDescription = "일정 ${s.no} 고치기" }, enabled = enabled)
            }
            DangerButton(
                if (endedCard) "이 일정 지우기" else "이 일정 알람 지우기", onAskDelete,
                Modifier.fillMaxWidth().testTag("delete_schedule_${s.no}").semantics { contentDescription = "일정 ${s.no} " + if (endedCard) "지우기" else "알람 지우기" },
                enabled = enabled,
            )
        }
    }
}

/** Erasing everything is rare, so it sits at the very bottom of the screen (지침 5); it asks once more (지침 9). */
@Composable
private fun DeleteAllSection(viewModel: MedicationFlowViewModel, state: MedicationUiState, editable: Boolean) {
    Spacer(Modifier.height(24.dp))
    StepHeading("기록 지우기")
    if (state.confirmingDelete) {
        Text("복약 일정, 식사 시간, 복용 기록이 모두 지워져요. 되돌릴 수 없어요.", fontSize = CarefullSizes.Body, color = CarefullColors.Danger, modifier = Modifier.testTag("delete_confirm_text"))
        DangerButton("모두 지우기", viewModel::confirmDeleteAll, Modifier.fillMaxWidth().testTag("confirm_delete"), enabled = !state.isSaving && editable, filled = true)
        SecondaryButton("취소", viewModel::cancelDeleteAll, Modifier.fillMaxWidth().testTag("cancel_delete"))
    } else {
        DangerButton("모든 기록 지우기", viewModel::requestDeleteAll, Modifier.fillMaxWidth().testTag("delete_all"), enabled = editable)
    }
    (state.success?.takeIf { it == UiMessage.DeleteSucceeded } ?: state.error?.takeIf { it == UiMessage.DeleteFailed })?.let { m ->
        Text(
            messageText(m),
            color = if (m == UiMessage.DeleteSucceeded) CarefullColors.Success else CarefullColors.Danger,
            fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("delete_message"),
        )
    }
}

private fun stepTitle(step: Int) = when (step) {
    1 -> "약 먹는 기간"
    2 -> "하루에 몇 번"
    else -> "알림받을 시간"
}

/** Alarm settings in three steps (지침 5), one task per screen; saving on the last step, erasing at its bottom. */
@Composable
private fun AlarmSettingsScreen(viewModel: MedicationFlowViewModel, state: MedicationUiState, onClose: () -> Unit) {
    val editable = state.hydrated && !state.storageUnavailable
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var step by remember { mutableStateOf(1) }
    val scroll = rememberScrollState()
    LaunchedEffect(step) { scroll.scrollTo(0) }
    // Saved: back to the list, which shows "저장했어요." (design §6)
    LaunchedEffect(state.success) { if (state.success == UiMessage.SaveSucceeded) { dismissKeyboard(focusManager, keyboard); onClose() } }
    fun go(to: Int) { dismissKeyboard(focusManager, keyboard); step = to }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 12.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).testTag("settings_scroll"),
            verticalArrangement = Arrangement.spacedBy(CarefullSizes.Gap),
        ) {
            ScreenHeader(
                state.snapshot.schedules.firstOrNull { it.id == state.editing }?.let { "일정 ${it.no} 고치기" } ?: "새 복약 일정",
                onBack = { dismissKeyboard(focusManager, keyboard); onClose() }, backTag = "settings_back",
            )
            Text("$step/3 ${stepTitle(step)}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("settings_step"))
            if (state.error == UiMessage.StorageUnavailable) {
                Text(messageText(UiMessage.StorageUnavailable), color = CarefullColors.Danger, fontSize = CarefullSizes.Body)
            }
            when (step) {
                1 -> PeriodStep(viewModel, state, editable, focusManager, keyboard)
                2 -> DoseCountStep(viewModel, state, editable)
                else -> TimesStep(viewModel, state, editable, focusManager, keyboard)
            }
        }
        MoreBelowHint(scroll)
        }
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val shown = state.error?.takeIf {
                it != UiMessage.StorageUnavailable && it != UiMessage.DeleteFailed && it != UiMessage.ResultFailed && it != UiMessage.ScheduleDeleteFailed &&
                    it != UiMessage.AlreadyTaken && it != UiMessage.AlreadySkipped && it != UiMessage.AlreadyUnsure
            }
            shown?.let { m ->
                Text(
                    messageText(m),
                    color = CarefullColors.Danger,
                    fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("error"),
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
private fun StepHeading(text: String) = Text(text, fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold)

@Composable
private fun Example(text: String, tag: String) = Text(text, fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag(tag))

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
    // ▲ / ▼ around the number (현 2026-12-12) instead of two word buttons.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ArrowButton("▲", "한 번 늘리기", editable && count < MAX_DOSES_PER_DAY, Modifier.testTag("dose_count_plus")) { viewModel.onDoseCountChanged(count + 1) }
            ArrowButton("▼", "한 번 줄이기", editable && count > 1, Modifier.testTag("dose_count_minus")) { viewModel.onDoseCountChanged(count - 1) }
        }
        Text("$count 번", fontSize = 48.sp, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("dose_count_value").semantics { contentDescription = "하루 ${count}번" })
    }
    Example("하루 최대 ${MAX_DOSES_PER_DAY}번까지 고를 수 있어요. 다음 단계에서 알림받을 시간을 정해요.", "dose_count_example")
}

@Composable
private fun ArrowButton(arrow: String, description: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.size(width = 88.dp, height = 64.dp).clip(shape)
            .background(if (enabled) CarefullColors.Paper else CarefullColors.Quiet)
            .border(2.dp, if (enabled) CarefullColors.Primary else CarefullColors.Ink2, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(arrow, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = if (enabled) CarefullColors.Primary else CarefullColors.Ink2) }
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
    Text("알림에서 약 먹음·약 안 먹음·기억이 안남 중 하나를 누르거나 앱에서 복용함을 체크하기 전까지 10분마다 다시 알려 드려요.", fontSize = CarefullSizes.Small, color = CarefullColors.Ink2, modifier = Modifier.testTag("repeat_note"))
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
