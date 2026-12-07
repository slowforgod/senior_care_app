package carefull.checkin

import carefull.core.time.AppClock
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.NotificationPermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime

enum class CheckinMessage { TimeOrder, SaveFailed, Busy }

data class CheckinUiState(
    val settings: CheckinSettings = CheckinSettings.defaults(false),
    val loaded: Boolean = false,
    val permission: NotificationPermission = NotificationPermission.NotDetermined,
    /** The slot whose question is open now (the popup); null: none. */
    val popup: DueCheckin? = null,
    val draft: String = "",
    val message: CheckinMessage? = null,
)

/**
 * Check-in settings and the in-app question (docs/checkin-plan.md §1-§2). Device only. [consented]: the account is on
 * the consent version that covers the check-in; the defaults (08:00, 21:00, both on) are written once that is true and
 * nothing was saved, and never before. [answer] starts the reply flow (the Q&A view model) and says whether it took it.
 */
@OptIn(ExperimentalTime::class)
class CheckinController(
    private val store: CheckinStore,
    private val clock: AppClock,
    private val scope: CoroutineScope,
    private val consented: () -> Boolean,
    private val alarms: MedicationAlarmCoordinator?,
    private val answer: (DueCheckin, prompt: String, reply: String) -> Boolean = { _, _, _ -> false },
    private val zone: TimeZone = CheckinWindow.SEOUL,
) {
    private val mutable = MutableStateFlow(CheckinUiState())
    val state: StateFlow<CheckinUiState> = mutable.asStateFlow()

    private val sentFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when a reply was handed over: the screen then shows the conversation. */
    val sent: SharedFlow<Unit> = sentFlow.asSharedFlow()

    /** Reads the settings (writing the defaults on the first consented start) and brings the notification requests in step. */
    fun load() {
        scope.launch { loadNow() }
    }

    suspend fun loadNow() {
        try {
            var settings = store.settings()
            if (settings == null && consented()) {
                settings = CheckinSettings.defaults(true)
                store.saveSettings(settings)
            }
            val permission = alarms?.sync() ?: mutable.value.permission
            mutable.update { it.copy(settings = CheckinSettings.fromStore(settings), loaded = true, permission = permission) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.update { it.copy(loaded = true) }
        }
    }

    /** The app came to the foreground (or started): the popup opens when a window is open and the slot has no answer. */
    fun onForeground() {
        scope.launch {
            loadNow()
            val due = dueNow() ?: return@launch
            mutable.update { if (it.popup == null) it.copy(popup = due, draft = "", message = null) else it }
        }
    }

    /**
     * A check-in notification was tapped. True: the question is open (popup). False: nothing to ask for that slot
     * (answered, skipped, or its window is over): the caller shows the conversation instead.
     */
    suspend fun openSlot(slot: CheckinSlot): Boolean {
        loadNow()
        val due = CheckinWindow.openFor(slot, clock.now(), mutable.value.settings, zone)?.takeIf { isOpen(it) } ?: return false
        mutable.update { it.copy(popup = due, draft = "", message = null) }
        return true
    }

    private suspend fun dueNow(): DueCheckin? =
        try {
            CheckinWindow.open(clock.now(), mutable.value.settings, zone)?.takeIf { isOpen(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private suspend fun isOpen(due: DueCheckin) = store.dayState(due.localDate, due.slot) == CheckinDayState.None

    fun onDraftChanged(text: String) {
        if (text.length <= MAX_REPLY_CHARS) mutable.update { it.copy(draft = text, message = null) }
    }

    /** 나중에: closed for now; the next foreground inside the window asks again. */
    fun later() {
        mutable.update { it.copy(popup = null, draft = "", message = null) }
    }

    /** 오늘은 건너뛰기: this slot is done for that day. */
    fun skip() {
        val due = mutable.value.popup ?: return
        mutable.update { it.copy(popup = null, draft = "", message = null) }
        scope.launch {
            try {
                store.markDay(due.localDate, due.slot, CheckinDayState.Skipped)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // not recorded: the question comes once more at the next foreground
            }
        }
    }

    /** 보내기: the reply goes to the Q&A view model; the popup closes only when it took the text (never lost). */
    fun send() {
        val s = mutable.value
        val due = s.popup ?: return
        val text = s.draft.trim()
        if (text.isEmpty()) return
        if (answer(due, due.slot.prompt, text)) {
            mutable.update { it.copy(popup = null, draft = "", message = null) }
            sentFlow.tryEmit(Unit)
        } else {
            mutable.update { it.copy(message = CheckinMessage.Busy) }
        }
    }

    // ---- settings ---------------------------------------------------------------------------------------------

    fun setEnabled(slot: CheckinSlot, enabled: Boolean) = change(slot, askPermission = enabled) { it.copy(enabled = enabled) }

    fun setTime(slot: CheckinSlot, time: LocalTime) = change(slot, askPermission = false) { it.copy(time = time) }

    /** 알림 허용하기: the system question, only when it was never asked. */
    fun askPermission() {
        scope.launch {
            try {
                val p = alarms?.afterCheckinChange() ?: return@launch
                mutable.update { it.copy(permission = p) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun openNotificationSettings() {
        alarms?.openSettings()
    }

    fun onMessageShown() {
        mutable.update { it.copy(message = null) }
    }

    private fun change(slot: CheckinSlot, askPermission: Boolean, edit: (CheckinSlotSetting) -> CheckinSlotSetting) {
        val next = mutable.value.settings.with(slot, edit(mutable.value.settings.slot(slot)))
        if (!next.valid()) {
            mutable.update { it.copy(message = CheckinMessage.TimeOrder) }
            return
        }
        scope.launch {
            try {
                store.saveSettings(next)
                mutable.update { it.copy(settings = next, message = null) }
                val p = if (askPermission) alarms?.afterCheckinChange() else alarms?.sync()
                if (p != null) mutable.update { it.copy(permission = p) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(message = CheckinMessage.SaveFailed) }
            }
        }
    }

    companion object {
        /** The relay accepts a reply of 1-1000 characters. */
        const val MAX_REPLY_CHARS = 1_000
    }
}
