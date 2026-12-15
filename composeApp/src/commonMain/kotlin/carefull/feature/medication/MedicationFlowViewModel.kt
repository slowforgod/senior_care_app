package carefull.feature.medication

import carefull.contract.AlarmType
import carefull.contract.MealSlot
import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.core.time.AppClock
import carefull.data.CareRepository
import carefull.data.sql.StorageUnavailableException
import carefull.domain.alarm.AlarmSetting
import carefull.domain.alarm.DEFAULT_ALARM_OFFSET_MINUTES
import carefull.domain.alarm.DomainValidationException
import carefull.domain.care.CareSnapshot
import carefull.data.engine.derivedUuid
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.MAX_RUNNING_SCHEDULES
import carefull.domain.care.ScheduleId
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
import carefull.domain.care.ScheduleView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import carefull.domain.care.MedicationPeriod
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.NotificationPermission
import carefull.feature.medication.alarm.NotificationPlanner
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime

fun interface IdGenerator {
    fun newId(): String
}

enum class AlarmMode { Before, After, Fixed }

/** Technical message kinds; the screen maps them to Korean text. Never carries payload text or storage detail. */
enum class UiMessage {
    SaveSucceeded, SaveFailed, ResultSucceeded, ResultFailed, DeleteSucceeded, DeleteFailed,
    MealTimeInvalid, MealTimeMissing, OffsetInvalid, FixedTimeInvalid, Stale, Rejected,

    /** The device store cannot be used (or can no longer be written safely); controls stay disabled. */
    StorageUnavailable,

    /** Saved alarms cannot be shown as one editor draft; the user must choose the alarm mode explicitly. */
    AlarmReviewNeeded,

    /** The number of days is not 1..3650 (and "종료일 없음" is not chosen). */
    PeriodDaysInvalid,

    /** Fewer (or blank) "알림받을 시간" than the chosen number of doses a day. */
    TimesIncomplete,

    /** The same "알림받을 시간" twice. */
    TimesDuplicate,

    /** The pressed result is already the recorded one: nothing is written again (the message names it). */
    AlreadyTaken, AlreadySkipped, AlreadyUnsure,

    /** Five schedules are running already (D7): the engine refused a sixth. */
    ScheduleLimit,

    /** "이 일정 알람 지우기" done / not done (the records already kept stay). */
    ScheduleDeleted, ScheduleDeleteFailed,
}

/** Most doses a day the editor offers (현 2026-12-07: 먼저 하루 복용 횟수를 고른다). */
const val MAX_DOSES_PER_DAY = 6

/** Longest period that can be typed as a number of days (about ten years); longer ones use "종료일 없음". */
const val MAX_PERIOD_DAYS = 3650

data class MedicationUiState(
    /** Period start; null until the first snapshot (then the saved start, or today). */
    val periodStart: LocalDate? = null,
    /** "며칠 동안" as typed; used only when [noEndDate] is false. */
    val periodDaysText: String = "",
    /** "종료일 없음": the default, so saving never fails only because no end date was typed. */
    val noEndDate: Boolean = true,
    /** Today in the app's zone (for "오늘 드실 약"); refreshed with every snapshot. */
    val today: LocalDate? = null,
    /** The system said no to notifications: alarms will not ring, the screen offers the settings button. */
    val notificationsDenied: Boolean = false,
    val mealInputs: Map<MealSlot, String> = emptyMap(),
    val alarmMode: AlarmMode = AlarmMode.After,
    val offsetText: String = DEFAULT_ALARM_OFFSET_MINUTES.toString(),
    val fixedTimeText: String = "",
    /**
     * Doses a day, chosen first. Null until the user touches it: then the count of the saved alarm times (or 1) applies,
     * and a save without any change here keeps the older meal-based way of describing alarms.
     */
    val doseCount: Int? = null,
    /** "알림받을 시간" as typed, one entry per dose; null until touched (see [doseCount]). */
    val timeInputs: List<String>? = null,
    val snapshot: CareSnapshot = CareSnapshot.Empty,
    /** The schedule the editor draft changes; null = a new schedule (design §6). */
    val editing: ScheduleId? = null,
    /** The schedule whose "이 일정 알람 지우기" waits for its confirmation. */
    val deletingSchedule: ScheduleId? = null,
    val selectedOccurrenceId: String? = null,
    val isSaving: Boolean = false,
    val confirmingDelete: Boolean = false,
    val storageUnavailable: Boolean = false,
    /** True once the first persisted snapshot has been applied; the editor, results and delete stay disabled before. */
    val hydrated: Boolean = false,
    val alarmReviewNeeded: Boolean = false,
    val success: UiMessage? = null,
    val error: UiMessage? = null,
)

/**
 * Draft + selection state on top of [CareRepository]. Nothing is shown as saved until the repository snapshot says so;
 * opening an occurrence only changes [MedicationUiState.selectedOccurrenceId].
 */
@OptIn(ExperimentalTime::class)
class MedicationFlowViewModel(
    private val repository: CareRepository,
    private val clock: AppClock,
    private val ids: IdGenerator,
    private val scope: CoroutineScope,
    private val zone: TimeZone = TimeZone.of("Asia/Seoul"),
    storageAvailable: Boolean = true,
    /** Notification requests and occurrence upkeep; null in tests and where the platform has none. */
    private val alarms: MedicationAlarmCoordinator? = null,
) {
    private val mutableState = MutableStateFlow(
        if (storageAvailable) MedicationUiState() else MedicationUiState(storageUnavailable = true, error = UiMessage.StorageUnavailable),
    )
    val state: StateFlow<MedicationUiState> = mutableState.asStateFlow()

    // A command is reused when the user retries the same action; any draft change drops it.
    private var pendingSave: SaveScheduleCommand? = null
    private var pendingResult: RecordResultCommand? = null
    private var pendingDelete: DeleteAllCommand? = null
    private var pendingScheduleDelete: DeleteScheduleCommand? = null

    // The first committed snapshot fills the editor once (a relaunched app must show what was saved) and only then
    // enables the editor, results and delete; later snapshots only update the projection, never the user's draft.
    private var hydrated = false

    init {
        scope.launch {
            repository.observeSnapshot().collect { snap ->
                val first = !hydrated
                hydrated = true
                mutableState.update { current ->
                    val withSnapshot = current.copy(snapshot = snap, hydrated = true, today = clock.now().toLocalDateTime(zone).date)
                    if (first) hydrate(withSnapshot, snap) else withSnapshot
                }
            }
        }
    }

    /** Moves the start date by [days] (the − / + buttons). */
    fun onPeriodStartShift(days: Int) = editDraft { s ->
        val start = s.periodStart ?: clock.now().toLocalDateTime(zone).date
        s.copy(periodStart = start.plus(days, DateTimeUnit.DAY))
    }

    fun onPeriodStartToday() = editDraft { it.copy(periodStart = clock.now().toLocalDateTime(zone).date) }

    /** Typing a number of days chooses an end date (and turns "종료일 없음" off). */
    fun onPeriodDaysChanged(text: String) = editDraft { it.copy(periodDaysText = text.filter(Char::isDigit).take(4), noEndDate = false) }

    fun onNoEndDateChanged(noEnd: Boolean) = editDraft { it.copy(noEndDate = noEnd) }

    fun openNotificationSettings() { alarms?.openSettings() }

    /** The end date the draft describes (null for "종료일 없음" or an invalid number). */
    fun draftEndDate(s: MedicationUiState = mutableState.value): LocalDate? {
        if (s.noEndDate) return null
        val days = s.periodDaysText.toIntOrNull()?.takeIf { it in 1..MAX_PERIOD_DAYS } ?: return null
        return (s.periodStart ?: return null).plus(days - 1, DateTimeUnit.DAY)
    }

    /** Doses a day as the screen shows it: the user's choice, else the saved alarm times, else 1. */
    fun doseCountOf(s: MedicationUiState = mutableState.value): Int =
        (s.doseCount ?: savedTimes(s).size).coerceIn(1, MAX_DOSES_PER_DAY)

    /** "알림받을 시간" as the screen shows them: typed ones, else the saved alarm times, else one empty entry. */
    fun timesOf(s: MedicationUiState = mutableState.value): List<String> =
        s.timeInputs ?: savedTimes(s).ifEmpty { listOf("") }

    /** Choosing the number of doses first; times beyond it are dropped. */
    fun onDoseCountChanged(count: Int) = editDraft { s ->
        val n = count.coerceIn(1, MAX_DOSES_PER_DAY)
        s.copy(doseCount = n, timeInputs = timesOf(s).take(n))
    }

    fun onTimeChanged(index: Int, text: String) = editDraft { s ->
        val times = timesOf(s)
        if (index !in times.indices) s else s.copy(doseCount = doseCountOf(s), timeInputs = times.toMutableList().also { it[index] = text })
    }

    /** "시간 추가": one more empty time, never more than the chosen number of doses. */
    fun onAddTime() = editDraft { s ->
        val times = timesOf(s)
        val count = doseCountOf(s)
        if (times.size >= count) s else s.copy(doseCount = count, timeInputs = times + "")
    }

    /** The edited schedule's alarms as sorted distinct `HH:mm` times (a meal-relative alarm is shown by the time it rings). */
    private fun savedTimes(s: MedicationUiState): List<String> = editedSchedule(s)?.let { scheduleAlarmTimes(s.snapshot, it) }.orEmpty()

    fun onMealChanged(slot: MealSlot, text: String) = editDraft { it.copy(mealInputs = it.mealInputs + (slot to text)) }
    fun onAlarmModeChanged(mode: AlarmMode) = editDraft { it.copy(alarmMode = mode, alarmReviewNeeded = false) }
    fun onOffsetChanged(text: String) = editDraft { it.copy(offsetText = text, alarmReviewNeeded = false) }
    fun onFixedTimeChanged(text: String) = editDraft { it.copy(fixedTimeText = text, alarmReviewNeeded = false) }

    private fun editDraft(change: (MedicationUiState) -> MedicationUiState) {
        if (!mutableState.value.isWritable()) return
        pendingSave = null
        mutableState.update { change(it).copy(success = null, error = null) }
    }

    /** First snapshot: today as the start and the saved meal times (the draft of a new schedule starts from [startNewSchedule]). */
    private fun hydrate(state: MedicationUiState, snap: CareSnapshot): MedicationUiState =
        state.copy(periodStart = state.today, mealInputs = snap.meals.associate { it.slot to formatTime(it.localTime) })

    /**
     * The draft of a new schedule (design §6 "새 복약 일정 추가"): today, no end, one dose with an empty time. False when five
     * schedules are running already (the screen shows no add button then; the message is for any other caller).
     */
    fun startNewSchedule(): Boolean {
        val current = mutableState.value
        if (!current.isWritable()) return false
        if (runningScheduleCount(current.snapshot) >= MAX_RUNNING_SCHEDULES) {
            mutableState.update { it.copy(success = null, error = UiMessage.ScheduleLimit) }
            return false
        }
        pendingSave = null
        mutableState.update {
            it.copy(
                editing = null, periodStart = it.today ?: clock.now().toLocalDateTime(zone).date, periodDaysText = "", noEndDate = true,
                mealInputs = emptyMap(), alarmMode = AlarmMode.After, offsetText = DEFAULT_ALARM_OFFSET_MINUTES.toString(), fixedTimeText = "",
                doseCount = 1, timeInputs = listOf(""), alarmReviewNeeded = false, success = null, error = null,
            )
        }
        return true
    }

    /** The draft of "고치기": what schedule [id] saved (period, alarm times); false when it is not in the list any more. */
    fun startEditing(id: ScheduleId): Boolean {
        val current = mutableState.value
        if (!current.isWritable()) return false
        val schedule = current.snapshot.schedules.firstOrNull { it.id == id } ?: return false
        pendingSave = null
        mutableState.update { draftOf(it.copy(editing = id, doseCount = null, timeInputs = null, alarmReviewNeeded = false, success = null, error = null), schedule) }
        return true
    }

    /** Saved meals as `HH:mm` and the schedule's alarms as the single mode/offset (or fixed time) the editor can express. */
    private fun draftOf(state: MedicationUiState, schedule: ScheduleView): MedicationUiState {
        val snap = state.snapshot
        val period = schedule.period
        val withPeriod = if (period == null) state.copy(periodStart = state.today) else state.copy(
            periodStart = period.startDate,
            noEndDate = period.endDate == null,
            periodDaysText = period.endDate?.let { (period.startDate.daysUntil(it) + 1).toString() } ?: "",
        )
        val withMeals = withPeriod.copy(mealInputs = snap.meals.associate { it.slot to formatTime(it.localTime) })
        val settings = schedule.alarms.map { it.setting }
        val relative = settings.filterIsInstance<AlarmSetting.Relative>()
        val fixed = settings.filterIsInstance<AlarmSetting.Fixed>()
        return when {
            settings.isEmpty() -> withMeals
            fixed.isEmpty() && relative.map { it.alarmType to it.offsetMinutes }.distinct().size == 1 -> withMeals.copy(
                alarmMode = if (relative.first().alarmType == AlarmType.BeforeMeal) AlarmMode.Before else AlarmMode.After,
                offsetText = relative.first().offsetMinutes.toString(),
            )
            relative.isEmpty() && fixed.size == 1 -> withMeals.copy(alarmMode = AlarmMode.Fixed, fixedTimeText = formatTime(fixed.single().localTime))
            // Several saved fixed times are what the "알림받을 시간" editor writes: no review step, saving rebuilds them from [timesOf].
            relative.isEmpty() -> withMeals
            // Independent saved alarms do not fit one draft: keep the projection visible and require an explicit choice.
            else -> withMeals.copy(alarmReviewNeeded = true)
        }
    }

    /** Schedules whose end date is not before today (D7 counts these). */
    fun runningScheduleCount(snap: CareSnapshot): Int = snap.schedules.count { !it.ended }

    private fun usesTimes(s: MedicationUiState): Boolean {
        val alarms = editedSchedule(s)?.alarms.orEmpty()
        return s.doseCount != null || s.timeInputs != null || (alarms.size > 1 && alarms.all { it.setting is AlarmSetting.Fixed })
    }

    /** The schedule the editor draft changes, or null for a new one. */
    private fun editedSchedule(s: MedicationUiState): ScheduleView? = s.editing?.let { id -> s.snapshot.schedules.firstOrNull { it.id == id } }

    private fun MedicationUiState.isWritable() = hydrated && !storageUnavailable

    private fun formatTime(t: LocalTime) = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

    /** Alarm opened: select it for the result choice. No repository call, no status change. */
    fun openOccurrence(recordId: String) {
        if (!mutableState.value.isWritable()) return
        mutableState.update { it.copy(selectedOccurrenceId = recordId, success = null, error = null) }
    }

    fun closeOccurrence() = mutableState.update { it.copy(selectedOccurrenceId = null) }

    fun save() {
        val current = mutableState.value
        if (current.isSaving || !current.isWritable()) return
        if (current.alarmReviewNeeded && !usesTimes(current)) return mutableState.update { it.copy(error = UiMessage.AlarmReviewNeeded, success = null) }
        val command = pendingSave ?: when (val built = buildSaveCommand(current)) {
            is Built.Invalid -> return mutableState.update { it.copy(error = built.message, success = null) }
            is Built.Ok -> built.command
        }
        pendingSave = command
        run(
            onResult = { r ->
                handle(r, UiMessage.SaveSucceeded, UiMessage.SaveFailed, rejectedMessage = { if (it.code == "schedule_limit") UiMessage.ScheduleLimit else null }) {
                    pendingSave = null
                    // a new schedule has its id now: a further save of the same draft changes it instead of adding another
                    val saved = command.scheduleId ?: ScheduleId.Id(derivedUuid(command.operationId, "schedule"))
                    mutableState.update { it.copy(editing = saved) }
                    syncAlarmsAfterSave()
                }
            },
            onFailure = UiMessage.SaveFailed,
        ) { repository.saveSchedule(command) }
    }

    fun selectResult(result: UserResult) {
        val current = mutableState.value
        val target = current.selectedOccurrenceId ?: return
        if (current.isSaving || !current.isWritable()) return
        // The same answer pressed again is not recorded again; a different one is a correction and is recorded.
        val recorded = current.snapshot.occurrences.firstOrNull { it.recordId == target }
        if (recorded != null && recorded.systemStatus == SystemStatus.Responded && recorded.userResult == result) {
            val msg = when (result) {
                UserResult.Taken -> UiMessage.AlreadyTaken
                UserResult.Skipped -> UiMessage.AlreadySkipped
                UserResult.Unsure -> UiMessage.AlreadyUnsure
            }
            pendingResult = null
            mutableState.update { it.copy(success = null, error = msg) }
            return
        }
        val command = pendingResult?.takeIf { it.occurrenceRecordId == target && it.result == result && it.expectedGeneration == current.snapshot.generation }
            ?: RecordResultCommand(ids.newId(), current.snapshot.generation, clock.now(), target, result)
        pendingResult = command
        run(
            onResult = { r -> handle(r, UiMessage.ResultSucceeded, UiMessage.ResultFailed) { pendingResult = null; closeOccurrence(); syncAlarmsAfterResult() /* an answered dose stops its follow-up reminders */ } },
            onFailure = UiMessage.ResultFailed,
        ) { repository.recordResult(command) }
    }

    /** "이 일정 알람 지우기": asks first (the dialog text is the screen's). Nothing is written yet. */
    fun requestDeleteSchedule(id: ScheduleId) {
        val current = mutableState.value
        if (!current.isWritable() || current.snapshot.schedules.none { it.id == id }) return
        mutableState.update { it.copy(deletingSchedule = id, success = null, error = null) }
    }

    fun cancelDeleteSchedule() = mutableState.update { it.copy(deletingSchedule = null) }

    /**
     * Deletes the schedule's alarms (its answered or past doses stay as records, D2). The requests are rebuilt and the
     * already delivered notifications of the slots only this schedule had are removed.
     */
    fun confirmDeleteSchedule() {
        val current = mutableState.value
        val id = current.deletingSchedule ?: return
        if (current.isSaving || !current.isWritable()) return
        val slots = NotificationPlanner.exclusiveSlotKeys(current.snapshot, id, clock.now(), zone)
        val command = pendingScheduleDelete?.takeIf { it.scheduleId == id && it.expectedGeneration == current.snapshot.generation }
            ?: DeleteScheduleCommand(ids.newId(), current.snapshot.generation, clock.now(), id)
        pendingScheduleDelete = command
        run(
            onResult = { r ->
                mutableState.update { it.copy(deletingSchedule = null) }
                handle(r, UiMessage.ScheduleDeleted, UiMessage.ScheduleDeleteFailed) {
                    pendingScheduleDelete = null
                    mutableState.update { if (it.editing == id) it.copy(editing = null) else it }
                    syncAlarmsAfterScheduleDelete(slots)
                }
            },
            onFailure = UiMessage.ScheduleDeleteFailed,
        ) { repository.deleteSchedule(command) }
    }

    fun requestDeleteAll() {
        if (!mutableState.value.isWritable()) return
        mutableState.update { it.copy(confirmingDelete = true) }
    }
    fun cancelDeleteAll() = mutableState.update { it.copy(confirmingDelete = false) }

    fun confirmDeleteAll() {
        val current = mutableState.value
        if (current.isSaving || !current.isWritable()) return
        val command = pendingDelete ?: DeleteAllCommand(ids.newId(), current.snapshot.generation, clock.now())
        pendingDelete = command
        run(
            onResult = { r ->
                handle(r, UiMessage.DeleteSucceeded, UiMessage.DeleteFailed) {
                    pendingDelete = null
                    syncAlarmsAfterSave() // no alarms left: every pending request is removed
                    pendingSave = null
                    pendingResult = null
                    mutableState.update {
                        it.copy(
                            mealInputs = emptyMap(), alarmMode = AlarmMode.After, offsetText = DEFAULT_ALARM_OFFSET_MINUTES.toString(),
                            fixedTimeText = "", doseCount = null, timeInputs = null, alarmReviewNeeded = false, selectedOccurrenceId = null, confirmingDelete = false,
                            editing = null, deletingSchedule = null,
                            periodStart = clock.now().toLocalDateTime(zone).date, periodDaysText = "", noEndDate = true,
                        )
                    }
                }
            },
            onFailure = UiMessage.DeleteFailed,
        ) { repository.deleteAll(command) }
    }

    // ---- internals --------------------------------------------------------------------------------------------

    private fun syncAlarmsAfterScheduleDelete(slotKeys: Set<String>) {
        val coordinator = alarms ?: return
        scope.launch {
            val permission = try {
                coordinator.afterScheduleDeleted(slotKeys)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
            mutableState.update { it.copy(notificationsDenied = permission == NotificationPermission.Denied) }
        }
    }

    private fun syncAlarmsAfterSave() {
        val coordinator = alarms ?: return
        scope.launch {
            val permission = try {
                coordinator.afterSave()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch // storage problems surface on the next write; requests are rebuilt at the next start
            }
            mutableState.update { it.copy(notificationsDenied = permission == NotificationPermission.Denied) }
        }
    }

    /** After a recorded result: rebuild the requests (follow-ups of the answered dose go) without ever asking for permission. */
    private fun syncAlarmsAfterResult() {
        val coordinator = alarms ?: return
        scope.launch {
            try { coordinator.sync() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* rebuilt at the next start */ }
        }
    }

    /** App start / foreground: the platform permission may have changed in Settings. */
    fun onPermissionKnown(permission: NotificationPermission) =
        mutableState.update { it.copy(notificationsDenied = permission == NotificationPermission.Denied) }

    private fun run(onResult: (MutationResult) -> Unit, onFailure: UiMessage, call: suspend () -> MutationResult) {
        mutableState.update { it.copy(isSaving = true, success = null, error = null) }
        scope.launch {
            try {
                onResult(call())
            } catch (e: CancellationException) {
                throw e
            } catch (e: PersistenceException) {
                mutableState.update { it.copy(error = onFailure) }
            } catch (e: StorageUnavailableException) {
                // Not a rollback: the commit may or may not have happened. Stop writing, claim nothing, offer no retry.
                pendingSave = null
                pendingResult = null
                pendingDelete = null
                pendingScheduleDelete = null
                mutableState.update { it.copy(storageUnavailable = true, success = null, error = UiMessage.StorageUnavailable, confirmingDelete = false, deletingSchedule = null) }
            } finally {
                mutableState.update { it.copy(isSaving = false) }
            }
        }
    }

    private fun handle(
        result: MutationResult,
        ok: UiMessage,
        failed: UiMessage,
        rejectedMessage: (MutationResult.Rejected) -> UiMessage? = { null },
        onSuccess: () -> Unit,
    ) {
        when (result) {
            is MutationResult.Success -> {
                onSuccess()
                mutableState.update { it.copy(success = ok, error = null) }
            }
            is MutationResult.Rejected -> {
                // A rule rejection is final for this command: the next attempt is rebuilt from the latest snapshot.
                pendingSave = null
                pendingResult = null
                pendingDelete = null
                pendingScheduleDelete = null
                mutableState.update {
                    it.copy(success = null, error = rejectedMessage(result) ?: if (result.reason == RejectionReason.GenerationMismatch) UiMessage.Stale else failed)
                }
            }
        }
    }

    private sealed interface Built {
        class Ok(val command: SaveScheduleCommand) : Built
        class Invalid(val message: UiMessage) : Built
    }

    private fun buildSaveCommand(s: MedicationUiState): Built {
        val meals = mutableMapOf<MealSlot, LocalTime>()
        val byTimes = usesTimes(s)
        if (!byTimes) for ((slot, text) in s.mealInputs) {
            if (text.isBlank()) continue
            meals[slot] = parseTime(text) ?: return Built.Invalid(UiMessage.MealTimeInvalid)
        }
        val alarms = try {
            when {
                byTimes -> {
                    // 하루 복용 횟수만큼 "알림받을 시간"이 모두 있어야 한다. Meal times are not part of this schedule.
                    val typed = timesOf(s)
                    if (typed.size != doseCountOf(s) || typed.any { it.isBlank() }) return Built.Invalid(UiMessage.TimesIncomplete)
                    val parsed = typed.map { parseTime(it) ?: return Built.Invalid(UiMessage.FixedTimeInvalid) }
                    if (parsed.distinct().size != parsed.size) return Built.Invalid(UiMessage.TimesDuplicate)
                    parsed.sortedBy { it.toSecondOfDay() }.map { AlarmSetting.Fixed(it) }
                }
                else -> when (s.alarmMode) {
                AlarmMode.Fixed -> listOf(AlarmSetting.Fixed(parseTime(s.fixedTimeText) ?: return Built.Invalid(UiMessage.FixedTimeInvalid)))
                AlarmMode.Before, AlarmMode.After -> {
                    if (meals.isEmpty()) return Built.Invalid(UiMessage.MealTimeMissing)
                    val offset = s.offsetText.trim().toIntOrNull() ?: return Built.Invalid(UiMessage.OffsetInvalid)
                    val type = if (s.alarmMode == AlarmMode.Before) AlarmType.BeforeMeal else AlarmType.AfterMeal
                    meals.keys.sortedBy { it.ordinal }.map { AlarmSetting.Relative(type, it, offset) }
                }
                }
            }
        } catch (e: DomainValidationException) {
            return Built.Invalid(UiMessage.OffsetInvalid)
        }
        val now = clock.now()
        val today = now.toLocalDateTime(zone).date
        val start = s.periodStart ?: today
        val end = if (s.noEndDate) null else {
            val days = s.periodDaysText.trim().toIntOrNull()?.takeIf { it in 1..MAX_PERIOD_DAYS } ?: return Built.Invalid(UiMessage.PeriodDaysInvalid)
            start.plus(days - 1, DateTimeUnit.DAY)
        }
        return Built.Ok(
            SaveScheduleCommand(
                ids.newId(), s.snapshot.generation, now, today, zone, meals, alarms, MedicationPeriod(start, end), s.editing,
            ),
        )
    }
}

/** `H:mm` / `HH:mm` (what the time fields hold) as a time; null when it is not one. */
internal fun parseTime(text: String): LocalTime? {
    val m = Regex("^([0-9]{1,2}):([0-9]{2})$").matchEntire(text.trim()) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].toInt()
    return if (h in 0..23 && min in 0..59) LocalTime(h, min) else null
}

/** The schedule's alarms as sorted distinct `HH:mm` times (a meal-relative alarm is shown by the time it rings). */
fun scheduleAlarmTimes(snap: CareSnapshot, schedule: ScheduleView): List<String> {
    val meals = snap.meals.associate { it.slot to it.localTime }
    return schedule.alarms.mapNotNull { a ->
        try { NotificationPlanner.timeOfDay(a.setting, meals) } catch (e: DomainValidationException) { null }
    }.map { it.hour.toString().padStart(2, '0') + ":" + it.minute.toString().padStart(2, '0') }.distinct().sorted()
}
