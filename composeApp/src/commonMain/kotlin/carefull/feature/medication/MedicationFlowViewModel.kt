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
import carefull.domain.care.DeleteAllCommand
import carefull.domain.care.MutationResult
import carefull.domain.care.PersistenceException
import carefull.domain.care.RecordResultCommand
import carefull.domain.care.RejectionReason
import carefull.domain.care.SaveScheduleCommand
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

    /** The pressed result is already the recorded one: nothing is written again (the message names it). */
    AlreadyTaken, AlreadySkipped, AlreadyUnsure,
}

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
    val snapshot: CareSnapshot = CareSnapshot.Empty,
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

    fun onMealChanged(slot: MealSlot, text: String) = editDraft { it.copy(mealInputs = it.mealInputs + (slot to text)) }
    fun onAlarmModeChanged(mode: AlarmMode) = editDraft { it.copy(alarmMode = mode, alarmReviewNeeded = false) }
    fun onOffsetChanged(text: String) = editDraft { it.copy(offsetText = text, alarmReviewNeeded = false) }
    fun onFixedTimeChanged(text: String) = editDraft { it.copy(fixedTimeText = text, alarmReviewNeeded = false) }

    private fun editDraft(change: (MedicationUiState) -> MedicationUiState) {
        if (!mutableState.value.isWritable()) return
        pendingSave = null
        mutableState.update { change(it).copy(success = null, error = null) }
    }

    /** Saved meals as `HH:mm` and the saved alarms as the single mode/offset (or fixed time) the editor can express. */
    private fun hydrate(state: MedicationUiState, snap: CareSnapshot): MedicationUiState {
        val period = snap.period
        val withPeriod = if (period == null) state.copy(periodStart = state.today) else state.copy(
            periodStart = period.startDate,
            noEndDate = period.endDate == null,
            periodDaysText = period.endDate?.let { (period.startDate.daysUntil(it) + 1).toString() } ?: "",
        )
        val withMeals = withPeriod.copy(mealInputs = snap.meals.associate { it.slot to formatTime(it.localTime) })
        val settings = snap.alarms.map { it.setting }
        val relative = settings.filterIsInstance<AlarmSetting.Relative>()
        val fixed = settings.filterIsInstance<AlarmSetting.Fixed>()
        return when {
            settings.isEmpty() -> withMeals
            fixed.isEmpty() && relative.map { it.alarmType to it.offsetMinutes }.distinct().size == 1 -> withMeals.copy(
                alarmMode = if (relative.first().alarmType == AlarmType.BeforeMeal) AlarmMode.Before else AlarmMode.After,
                offsetText = relative.first().offsetMinutes.toString(),
            )
            relative.isEmpty() && fixed.size == 1 -> withMeals.copy(alarmMode = AlarmMode.Fixed, fixedTimeText = formatTime(fixed.single().localTime))
            // Independent saved alarms do not fit one draft: keep the projection visible and require an explicit choice.
            else -> withMeals.copy(alarmReviewNeeded = true)
        }
    }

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
        if (current.alarmReviewNeeded) return mutableState.update { it.copy(error = UiMessage.AlarmReviewNeeded, success = null) }
        val command = pendingSave ?: when (val built = buildSaveCommand(current)) {
            is Built.Invalid -> return mutableState.update { it.copy(error = built.message, success = null) }
            is Built.Ok -> built.command
        }
        pendingSave = command
        run(
            onResult = { r -> handle(r, UiMessage.SaveSucceeded, UiMessage.SaveFailed) { pendingSave = null; syncAlarmsAfterSave() } },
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
            onResult = { r -> handle(r, UiMessage.ResultSucceeded, UiMessage.ResultFailed) { pendingResult = null; closeOccurrence() } },
            onFailure = UiMessage.ResultFailed,
        ) { repository.recordResult(command) }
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
                            fixedTimeText = "", alarmReviewNeeded = false, selectedOccurrenceId = null, confirmingDelete = false,
                            periodStart = clock.now().toLocalDateTime(zone).date, periodDaysText = "", noEndDate = true,
                        )
                    }
                }
            },
            onFailure = UiMessage.DeleteFailed,
        ) { repository.deleteAll(command) }
    }

    // ---- internals --------------------------------------------------------------------------------------------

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
                mutableState.update { it.copy(storageUnavailable = true, success = null, error = UiMessage.StorageUnavailable, confirmingDelete = false) }
            } finally {
                mutableState.update { it.copy(isSaving = false) }
            }
        }
    }

    private fun handle(result: MutationResult, ok: UiMessage, failed: UiMessage, onSuccess: () -> Unit) {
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
                mutableState.update {
                    it.copy(success = null, error = if (result.reason == RejectionReason.GenerationMismatch) UiMessage.Stale else failed)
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
        for ((slot, text) in s.mealInputs) {
            if (text.isBlank()) continue
            meals[slot] = parseTime(text) ?: return Built.Invalid(UiMessage.MealTimeInvalid)
        }
        val alarms = try {
            when (s.alarmMode) {
                AlarmMode.Fixed -> listOf(AlarmSetting.Fixed(parseTime(s.fixedTimeText) ?: return Built.Invalid(UiMessage.FixedTimeInvalid)))
                AlarmMode.Before, AlarmMode.After -> {
                    if (meals.isEmpty()) return Built.Invalid(UiMessage.MealTimeMissing)
                    val offset = s.offsetText.trim().toIntOrNull() ?: return Built.Invalid(UiMessage.OffsetInvalid)
                    val type = if (s.alarmMode == AlarmMode.Before) AlarmType.BeforeMeal else AlarmType.AfterMeal
                    meals.keys.sortedBy { it.ordinal }.map { AlarmSetting.Relative(type, it, offset) }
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
            SaveScheduleCommand(ids.newId(), s.snapshot.generation, now, today, zone, meals, alarms, MedicationPeriod(start, end)),
        )
    }

    private fun parseTime(text: String): LocalTime? {
        val m = Regex("^([0-9]{1,2}):([0-9]{2})$").matchEntire(text.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime(h, min) else null
    }
}
