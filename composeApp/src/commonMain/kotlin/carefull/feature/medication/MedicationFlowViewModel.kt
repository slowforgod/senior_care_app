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
import carefull.domain.care.DeleteScheduleCommand
import carefull.domain.care.EnvelopeEntry
import carefull.domain.care.EnvelopeStatus
import carefull.domain.care.SaveMealTimesCommand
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

    /** Saving would make the running envelopes ring at more than 24 different times of day (D-5). */
    TooManyAlarmTimes,

    /** The pressed result is already the recorded one: nothing is written again (the message names it). */
    AlreadyTaken, AlreadySkipped, AlreadyUnsure,
}

/** Most doses a day the editor offers (현 2026-12-07: 먼저 하루 복용 횟수를 고른다). */
const val MAX_DOSES_PER_DAY = 6

/** Longest period that can be typed as a number of days (about ten years); longer ones use "종료일 없음". */
const val MAX_PERIOD_DAYS = 3650

/** 약봉투를 새로 만드는 편집기를 채울 값(촬영 경로에서 5회 이상·시간 간격이 읽혔을 때). 빈 값은 채우지 않는다. */
data class DraftPrefill(val startDate: LocalDate? = null, val days: Int? = null, val doseCount: Int? = null)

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
    val selectedOccurrenceId: String? = null,
    val isSaving: Boolean = false,
    val confirmingDelete: Boolean = false,
    val storageUnavailable: Boolean = false,
    /** True once the first persisted snapshot has been applied; the editor, results and delete stay disabled before. */
    val hydrated: Boolean = false,
    val alarmReviewNeeded: Boolean = false,
    /** The editor was opened filled from a photo reading (shows "사진에서 읽은 값으로 채웠어요"). */
    val draftFromPhoto: Boolean = false,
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
    private var pendingCreate: SaveScheduleCommand? = null
    private var pendingDeleteEnvelope: DeleteScheduleCommand? = null
    private var pendingMeals: SaveMealTimesCommand? = null

    // The first committed snapshot fills the editor once (a relaunched app must show what was saved) and only then
    // enables the editor, results and delete; later snapshots only update the projection, never the user's draft.
    private var hydrated = false

    // True while the editor makes a NEW envelope (envelope screens, D-4): the draft starts blank and a save never changes
    // another envelope. False keeps the older single-envelope behaviour (the newest envelope), which the screens no longer reach.
    private var creatingNew = false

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
        (s.doseCount ?: savedTimes(s.snapshot).size).coerceIn(1, MAX_DOSES_PER_DAY)

    /** "알림받을 시간" as the screen shows them: typed ones, else the saved alarm times, else one empty entry. */
    fun timesOf(s: MedicationUiState = mutableState.value): List<String> =
        s.timeInputs ?: savedTimes(s.snapshot).ifEmpty { listOf("") }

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

    /** The saved alarms as sorted distinct `HH:mm` times (a meal-relative alarm is shown by the time it rings). */
    private fun savedTimes(snap: CareSnapshot): List<String> {
        val meals = snap.meals.associate { it.slot to it.localTime }
        return editing(snap)?.alarms.orEmpty().mapNotNull { a ->
            try { NotificationPlanner.timeOfDay(a.setting, meals) } catch (e: DomainValidationException) { null }
        }.map(::formatTime).distinct().sorted()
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
        val period = editing(snap)?.period
        val withPeriod = if (period == null) state.copy(periodStart = state.today) else state.copy(
            periodStart = period.startDate,
            noEndDate = period.endDate == null,
            periodDaysText = period.endDate?.let { (period.startDate.daysUntil(it) + 1).toString() } ?: "",
        )
        val withMeals = withPeriod.copy(mealInputs = snap.meals.associate { it.slot to formatTime(it.localTime) })
        val settings = editing(snap)?.alarms.orEmpty().map { it.setting }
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

    private fun usesTimes(s: MedicationUiState): Boolean {
        val saved = editing(s.snapshot)?.alarms.orEmpty()
        return s.doseCount != null || s.timeInputs != null || (saved.size > 1 && saved.all { it.setting is AlarmSetting.Fixed })
    }

    /**
     * The envelope the single-schedule editor shows and saves: the newest one (highest label), or a new one when there is
     * none. Minimal wiring until the envelope screens (T5) replace this editor.
     */
    private fun editing(snap: CareSnapshot): EnvelopeEntry? = if (creatingNew) null else snap.envelopes.maxByOrNull { it.labelNumber }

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
            onResult = { r -> handle(r, UiMessage.SaveSucceeded, UiMessage.SaveFailed) { pendingSave = null; creatingNew = false; syncAlarmsAfterSave() } },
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
                            periodStart = clock.now().toLocalDateTime(zone).date, periodDaysText = "", noEndDate = true,
                        )
                    }
                }
            },
            onFailure = UiMessage.DeleteFailed,
        ) { repository.deleteAll(command) }
    }

    // ---- pill envelopes (state API for the envelope screens, T5) ---------------------------------------------

    /**
     * Opens the editor for a NEW envelope: a blank draft (start today, no end date, one dose and its empty time), or one
     * filled from [prefill] (days, doses a day). Saving it adds `약봉투 N` and never edits another envelope (D-4).
     */
    fun beginEnvelopeDraft(prefill: DraftPrefill? = null) {
        if (!mutableState.value.isWritable()) return
        creatingNew = true
        pendingSave = null
        val today = clock.now().toLocalDateTime(zone).date
        val n = (prefill?.doseCount ?: 1).coerceIn(1, MAX_DOSES_PER_DAY)
        mutableState.update {
            it.copy(
                periodStart = prefill?.startDate ?: today,
                noEndDate = prefill?.days == null,
                periodDaysText = prefill?.days?.toString().orEmpty(),
                doseCount = n,
                timeInputs = List(n) { "" },
                alarmReviewNeeded = false,
                draftFromPhoto = prefill != null,
                selectedOccurrenceId = null,
                confirmingDelete = false,
                success = null,
                error = null,
            )
        }
    }

    /** The editor was closed: the next one starts from a blank draft again. */
    fun endEnvelopeDraft() {
        creatingNew = false
        mutableState.update { if (it.draftFromPhoto) it.copy(draftFromPhoto = false) else it }
    }

    /** Forgets the last result message, so a following command's outcome cannot be mistaken for an older one. */
    fun clearResult() = mutableState.update { it.copy(success = null, error = null) }

    /** Envelopes still running or not started yet, by label (`약봉투 1`, `약봉투 2`, …). */
    fun activeEnvelopes(s: MedicationUiState = mutableState.value): List<EnvelopeEntry> {
        val today = s.today ?: return emptyList()
        return s.snapshot.envelopes.filter { it.status(today) != EnvelopeStatus.Ended }
    }

    /** "지난 약봉투": past their end date; alarms stopped, records kept (AC-18). */
    fun pastEnvelopes(s: MedicationUiState = mutableState.value): List<EnvelopeEntry> {
        val today = s.today ?: return emptyList()
        return s.snapshot.envelopes.filter { it.status(today) == EnvelopeStatus.Ended }
    }

    /** "오늘 드실 약": today's doses grouped by the minute they ring at, one item per envelope. */
    fun todayDoses(s: MedicationUiState = mutableState.value): List<TodayGroup> =
        s.today?.let { TodayDoses.of(s.snapshot, it, zone) }.orEmpty()

    /**
     * A confirmed draft becomes a new envelope (`약봉투 N`, N = [carefull.domain.care.CareSnapshot.nextLabelNumber]).
     * [meals] are the times of the slots the draft uses (they are the person's, shared by every envelope). Nothing is
     * scheduled before this call succeeds (AC-13). A retry after a failure reuses the same command.
     */
    fun createEnvelope(period: MedicationPeriod, meals: Map<MealSlot, LocalTime>, alarms: List<AlarmSetting>) {
        val current = mutableState.value
        if (current.isSaving || !current.isWritable()) return
        val now = clock.now()
        val command = pendingCreate?.takeIf { it.period == period && it.meals == meals && it.alarms == alarms && it.expectedGeneration == current.snapshot.generation }
            ?: try {
                SaveScheduleCommand(ids.newId(), current.snapshot.generation, now, now.toLocalDateTime(zone).date, zone, meals, alarms, period, null)
            } catch (e: DomainValidationException) {
                return mutableState.update { it.copy(error = UiMessage.SaveFailed, success = null) }
            }
        pendingCreate = command
        run(
            onResult = { r -> handle(r, UiMessage.SaveSucceeded, UiMessage.SaveFailed) { pendingCreate = null; syncAlarmsAfterSave() } },
            onFailure = UiMessage.SaveFailed,
        ) { repository.saveSchedule(command) }
    }

    /** Changes only the meal/bedtime times; every envelope's future unanswered doses on them move (AC-10). */
    fun saveMealTimes(meals: Map<MealSlot, LocalTime>) {
        val current = mutableState.value
        if (current.isSaving || !current.isWritable() || meals.isEmpty()) return
        val command = pendingMeals?.takeIf { it.meals == meals && it.expectedGeneration == current.snapshot.generation }
            ?: SaveMealTimesCommand(ids.newId(), current.snapshot.generation, clock.now(), zone, meals)
        pendingMeals = command
        run(
            onResult = { r -> handle(r, UiMessage.SaveSucceeded, UiMessage.SaveFailed) { pendingMeals = null; syncAlarmsAfterResult() } },
            onFailure = UiMessage.SaveFailed,
        ) { repository.saveMealTimes(command) }
    }

    /** `이 약봉투 지우기`, after the user confirmed (AC-19): its records go, then its notifications. */
    fun deleteEnvelope(scheduleId: String) {
        val current = mutableState.value
        if (current.isSaving || !current.isWritable()) return
        val keys = current.snapshot.envelope(scheduleId)?.alarms.orEmpty().map { it.key }
        val command = pendingDeleteEnvelope?.takeIf { it.scheduleId == scheduleId && it.expectedGeneration == current.snapshot.generation }
            ?: DeleteScheduleCommand(ids.newId(), current.snapshot.generation, clock.now(), scheduleId)
        pendingDeleteEnvelope = command
        run(
            onResult = { r ->
                handle(r, UiMessage.DeleteSucceeded, UiMessage.DeleteFailed) {
                    pendingDeleteEnvelope = null
                    pendingSave = null
                    pendingResult = null
                    mutableState.update { it.copy(selectedOccurrenceId = null) }
                    val coordinator = alarms
                    if (coordinator != null) scope.launch {
                        try { coordinator.afterDelete(keys) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* rebuilt at the next start */ }
                    }
                }
            },
            onFailure = UiMessage.DeleteFailed,
        ) { repository.deleteSchedule(command) }
    }

    /** One envelope's dose answered in "오늘 드실 약" (other envelopes at the same time are not touched, AC-14). */
    fun recordDose(occurrenceRecordId: String, result: UserResult) {
        openOccurrence(occurrenceRecordId)
        selectResult(result)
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
                pendingCreate = null
                pendingDeleteEnvelope = null
                pendingMeals = null
                val message = when {
                    result.reason == RejectionReason.GenerationMismatch -> UiMessage.Stale
                    result.code == "too_many_alarm_times" -> UiMessage.TooManyAlarmTimes
                    else -> failed
                }
                mutableState.update { it.copy(success = null, error = message) }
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
                ids.newId(), s.snapshot.generation, now, today, zone, meals, alarms, MedicationPeriod(start, end), editing(s.snapshot)?.scheduleId,
            ),
        )
    }

    private fun parseTime(text: String): LocalTime? {
        val m = Regex("^([0-9]{1,2}):([0-9]{2})$").matchEntire(text.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime(h, min) else null
    }
}
