package carefull.checkin

import carefull.core.time.AppClock
import carefull.feature.medication.alarm.MedicationAlarmCoordinator
import carefull.feature.medication.alarm.NotificationPermission
import carefull.qa.ui.QaVoiceException
import carefull.qa.ui.QaVoiceInput
import kotlinx.coroutines.Job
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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.ExperimentalTime

enum class CheckinMessage { TimeOrder, SaveFailed, Busy, TooLong, Offline, MicDenied, SayAgain, VoiceUnavailable }

/** 말로 답하기: Recording until the second tap (or 30 s), Transcribing while the relay turns it into text. */
enum class CheckinVoicePhase { Idle, Recording, Transcribing }

data class CheckinUiState(
    val settings: CheckinSettings = CheckinSettings.defaults(false),
    val loaded: Boolean = false,
    val permission: NotificationPermission = NotificationPermission.NotDetermined,
    /** The slot whose question is open now (the popup); null: none. */
    val popup: DueCheckin? = null,
    val draft: String = "",
    val message: CheckinMessage? = null,
    val voice: CheckinVoicePhase = CheckinVoicePhase.Idle,
    /** False when the microphone is denied or there is no voice input: only typing is offered. */
    val voiceAvailable: Boolean = false,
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
    /** Speaks the answer instead of typing it; null where voice is not wired (the field is then the only way). */
    private val voice: QaVoiceInput? = null,
    private val isOnline: () -> Boolean = { true },
) {
    private val mutable = MutableStateFlow(CheckinUiState(voiceAvailable = voice != null))
    private var voiceJob: Job? = null
    val state: StateFlow<CheckinUiState> = mutable.asStateFlow()

    /** Slots whose reply was handed over and is not finished: a return to the foreground must not ask again meanwhile. */
    private val inFlight = mutableSetOf<Pair<LocalDate, CheckinSlot>>()

    /** The text of a reply that was cancelled while sending: it is offered again when that slot's question opens next. */
    private var retained: Triple<LocalDate, CheckinSlot, String>? = null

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
            mutable.update { if (it.popup == null) it.copy(popup = due, draft = retainedFor(due), message = null) else it }
        }
    }

    /**
     * A check-in notification was tapped. True: the question is open (popup). False: nothing to ask for that slot
     * (answered, skipped, or its window is over): the caller shows the conversation instead.
     */
    suspend fun openSlot(slot: CheckinSlot): Boolean {
        loadNow()
        val due = CheckinWindow.openFor(slot, clock.now(), mutable.value.settings, zone)?.takeIf { isOpen(it) } ?: return false
        mutable.update { it.copy(popup = due, draft = retainedFor(due), message = null) }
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

    private fun retainedFor(due: DueCheckin): String {
        val r = retained ?: return ""
        return if (r.first == due.localDate && r.second == due.slot) r.third else ""
    }

    private suspend fun isOpen(due: DueCheckin) =
        (due.localDate to due.slot) !in inFlight && store.dayState(due.localDate, due.slot) == CheckinDayState.None

    /** Longer than the relay accepts: the text stays as it was and the user is told (nothing is dropped silently). */
    fun onDraftChanged(text: String) {
        if (text.length <= MAX_REPLY_CHARS) mutable.update { it.copy(draft = text, message = null) }
        else mutable.update { it.copy(message = CheckinMessage.TooLong) }
    }

    /**
     * The reply that was being sent was cancelled before it finished: it is not an ordinary question and is not lost
     * silently either; it comes back as the draft of that slot's question, which may open again at the next foreground.
     */
    fun onReplyCancelled(slot: CheckinSlot, localDate: LocalDate, text: String) {
        inFlight.remove(localDate to slot)
        retained = Triple(localDate, slot, text)
    }

    /**
     * Logout: the question closes, the replayed notification tap is forgotten (so it does not open a question after the
     * next login) and the check-in notifications are removed.
     */
    suspend fun onSignedOut() {
        cancelVoice()
        mutable.update { it.copy(popup = null, draft = "", message = null) }
        retained = null
        CheckinSignals.consumeOpenCheckin()
        try {
            alarms?.removeCheckins()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** 나중에: closed for now; the next foreground inside the window asks again. */
    fun later() {
        cancelVoice()
        mutable.update { it.copy(popup = null, draft = "", message = null) }
    }

    /** 오늘은 건너뛰기: this slot is done for that day. */
    fun skip() {
        val due = mutable.value.popup ?: return
        cancelVoice()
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
        if (text.isEmpty() || s.voice != CheckinVoicePhase.Idle) return
        val key = due.localDate to due.slot
        inFlight += key
        if (answer(due, due.slot.prompt, text)) {
            retained = null
            mutable.update { it.copy(popup = null, draft = "", message = null) }
            sentFlow.tryEmit(Unit)
        } else {
            inFlight -= key
            mutable.update { it.copy(message = CheckinMessage.Busy) }
        }
    }

    // ---- voice ------------------------------------------------------------------------------------------------

    /**
     * 말로 답하기 button: starts recording, or ends it on the second tap. The recognised text is put into the answer
     * field (after what is already there) and is NOT sent: the person reads it and presses 보내기, so a misheard word
     * can be fixed. Audio goes only to the relay for recognition and is wiped on every path (as in the Q&A).
     */
    fun onMicTapped() {
        val v = voice ?: return
        when (mutable.value.voice) {
            CheckinVoicePhase.Recording -> v.stopRecording()
            CheckinVoicePhase.Transcribing -> Unit
            CheckinVoicePhase.Idle -> startVoice(v)
        }
    }

    private fun startVoice(v: QaVoiceInput) {
        if (mutable.value.popup == null) return
        if (!isOnline()) {
            mutable.update { it.copy(message = CheckinMessage.Offline) }
            return
        }
        mutable.update { it.copy(voice = CheckinVoicePhase.Recording, message = null) }
        voiceJob = scope.launch {
            var audio: carefull.qa.ui.RecordedAudio? = null
            var failure: CheckinMessage? = null
            var text: String? = null
            try {
                if (!v.requestPermission()) {
                    mutable.update { it.copy(voiceAvailable = false, message = CheckinMessage.MicDenied) }
                    return@launch
                }
                audio = v.record()
                mutable.update { it.copy(voice = CheckinVoicePhase.Transcribing) }
                text = v.transcribe(audio).trim().ifEmpty { null }
                if (text == null) failure = CheckinMessage.SayAgain
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = if (e is QaVoiceException && e.serviceUnavailable) CheckinMessage.VoiceUnavailable else CheckinMessage.SayAgain
            } finally {
                audio?.wipe()
                mutable.update { it.copy(voice = CheckinVoicePhase.Idle) }
            }
            val spoken = text
            val problem = failure
            mutable.update { s ->
                if (s.popup == null) s
                else if (spoken != null) {
                    val joined = if (s.draft.isBlank()) spoken else s.draft.trimEnd() + " " + spoken
                    if (joined.length <= MAX_REPLY_CHARS) s.copy(draft = joined, message = null) else s.copy(message = CheckinMessage.TooLong)
                } else s.copy(message = problem)
            }
        }
    }

    private fun cancelVoice() {
        val job = voiceJob ?: return
        voiceJob = null
        voice?.stopRecording()
        job.cancel()
        mutable.update { it.copy(voice = CheckinVoicePhase.Idle) }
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
