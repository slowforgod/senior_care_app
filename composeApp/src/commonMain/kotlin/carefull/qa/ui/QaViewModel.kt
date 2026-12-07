package carefull.qa.ui

import carefull.core.time.AppClock
import carefull.feature.medication.IdGenerator
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Spec §11 states. */
enum class QaPhase {
    Idle, Recording, Transcribing, Checking,
    Refused, Emergency, OutOfScope,
    Retrieving, Waiting, Answering,
    Done, Blocked, Error,
}

/** Message kinds; the screen maps them to Korean text. */
enum class QaMessage { Offline, MicDenied, SayAgain, VoiceUnavailable, HistorySaveFailed }

data class ShownLine(val text: String, val label: String?, val kind: Kind) {
    enum class Kind { Sourced, General, Notice }
}

data class QaUiState(
    val phase: QaPhase = QaPhase.Idle,
    /** The typed-question field. */
    val draft: String = "",
    /** The question being answered (a voice question is the STT text, asked without a confirm step). */
    val question: String? = null,
    val lines: List<ShownLine> = emptyList(),
    val canRead: Boolean = false,
    val readingEnabled: Boolean = true,
    /** Microphone denied: only text input is offered. */
    val textOnly: Boolean = false,
    val message: QaMessage? = null,
    /** The finished answer is still being read aloud: the screen keeps 취소 visible (현 2026-12-07). */
    val speaking: Boolean = false,
    /**
     * Earlier messages of the conversation, oldest first (device history incl. the 7-day server-restored turns).
     * The turn on screen ([question], [lines]) is the newest and is not in here until the next one starts.
     */
    val thread: List<ChatMessage> = emptyList(),
) {
    val busy: Boolean get() = phase in BUSY
    val finished: Boolean get() = phase in FINISHED

    companion object {
        private val BUSY = setOf(QaPhase.Recording, QaPhase.Transcribing, QaPhase.Checking, QaPhase.Retrieving, QaPhase.Waiting, QaPhase.Answering)
        private val FINISHED = setOf(QaPhase.Refused, QaPhase.Emergency, QaPhase.OutOfScope, QaPhase.Done, QaPhase.Blocked, QaPhase.Error)
    }
}

/**
 * The Q&A screen state machine (spec §11):
 * `Idle → Recording → Transcribing → Checking → (Refused | Emergency | OutOfScope | Retrieving) →
 * Waiting → Answering → Done | Blocked | Error`. Cancel works in every state: recording stops and the audio is wiped,
 * the request is cancelled, reading stops. Every finished question is saved once (S14); a save failure keeps the answer
 * on screen and only shows "기록 저장 실패".
 */
@OptIn(ExperimentalTime::class)
class QaViewModel(
    private val voice: QaVoiceInput,
    private val engine: QaAnswerEngine,
    private val readouts: QaReadoutFactory,
    private val history: QaHistoryStore,
    private val clock: AppClock,
    private val ids: IdGenerator,
    private val scope: CoroutineScope,
    readingEnabled: Boolean = true,
    private val notices: QaNoticeTexts = QaNoticeTexts { it },
) {
    private val mutable = MutableStateFlow(QaUiState(readingEnabled = readingEnabled))
    val state: StateFlow<QaUiState> = mutable.asStateFlow()

    private var job: Job? = null
    private var readout: QaReadout? = null
    private var speakingWatch: Job? = null
    private var pendingAudio: RecordedAudio? = null
    private val sessionTurns = mutableListOf<QaTurn>()
    private var currentTurnId: String? = null
    /** Turns whose save to the history store has finished. */
    private val savedTurnIds = mutableSetOf<String>()

    init {
        refresh()
    }

    /**
     * Loads the conversation shown above the newest turn from the history store (also after the user deleted turns on
     * the history screen). The turn on screen is left out; a load failure leaves the thread as it was.
     */
    fun refresh() {
        scope.launch {
            // Saves that had finished before the store was read: only those can be missing because of a deletion.
            val savedBefore = savedTurnIds.toSet()
            val turns = try {
                history.turns(clock.now())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            val stored = turns.map { it.id }.toSet()
            // Turns that were saved and are gone from the store now were deleted: drop them from the screen, from the
            // context sent with the next question and from the bookkeeping.
            val gone = savedBefore - stored
            sessionTurns.removeAll { it.id in gone }
            savedTurnIds.removeAll(gone)
            val id = currentTurnId
            val s0 = mutable.value
            val deleted = id != null && s0.question != null && s0.finished && id in gone
            if (deleted) {
                currentTurnId = null
                speakingWatch?.cancel()
                speakingWatch = null
                readout?.stop()
            }
            mutable.update { s ->
                val onScreen = if (deleted) null else id.takeIf { s.question != null }
                val loaded = turns.filter { it.id != onScreen }.sortedBy { it.createdAt }.flatMap { it.toChatMessages(notices) }
                // A turn moved up while its save is still running is not in the store yet: keep it.
                val loadedIds = loaded.map { it.id }.toSet()
                val pending = sessionTurns.map { it.id }.filter { it !in savedBefore && it !in stored }.toSet()
                val keep = s.thread.filter { m -> m.id !in loadedIds && pending.any { m.id == "q-$it" || m.id == "a-$it" } }
                val base = (loaded + keep).sortedBy { it.at ?: Instant.DISTANT_FUTURE }
                if (deleted) s.copy(thread = base, question = null, lines = emptyList(), phase = QaPhase.Idle, speaking = false, message = null)
                else s.copy(thread = base)
            }
        }
    }

    /** The finished turn on screen moves up into [QaUiState.thread] when the next one starts. */
    private fun fresh(old: QaUiState, phase: QaPhase, question: String? = null, canRead: Boolean = false): QaUiState {
        val id = currentTurnId
        val moved = if (old.question != null && old.finished && id != null) {
            listOf(ChatMessage.UserQuestion("q-$id", sessionTurns.lastOrNull { it.id == id }?.createdAt, old.question)) +
                ChatMessage.AssistantAnswer("a-$id", sessionTurns.lastOrNull { it.id == id }?.createdAt, old.lines)
        } else emptyList()
        return QaUiState(
            readingEnabled = old.readingEnabled, textOnly = old.textOnly, phase = phase, question = question, canRead = canRead,
            thread = old.thread + moved,
        )
    }

    // ---- voice ----------------------------------------------------------------------------------------------

    /** Microphone button: starts recording, or ends it on the second tap. */
    fun onMicTapped() {
        when (mutable.value.phase) {
            QaPhase.Recording -> voice.stopRecording()
            QaPhase.Idle, in FINISHED_PHASES -> startRecording()
            else -> Unit
        }
    }

    private fun startRecording() {
        if (!engine.isOnline()) {
            mutable.update { it.copy(message = QaMessage.Offline) }
            return
        }
        stopActive()
        mutable.update { fresh(it, QaPhase.Recording) }
        job = scope.launch {
            if (!voice.requestPermission()) {
                mutable.update { it.copy(phase = QaPhase.Idle, textOnly = true, message = QaMessage.MicDenied) }
                return@launch
            }
            var failure = QaMessage.SayAgain
            val text = try {
                val audio = voice.record().also { pendingAudio = it }
                mutable.update { it.copy(phase = QaPhase.Transcribing) }
                voice.transcribe(audio).trim().ifEmpty { null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is QaVoiceException && e.serviceUnavailable) failure = QaMessage.VoiceUnavailable
                null
            } finally {
                pendingAudio?.wipe()
                pendingAudio = null
            }
            if (text == null) {
                // Decode error, empty text, or a capture failure: say again or type. Recognition service unreachable
                // (offline, timeout, relay error): the screen opens text input (MVP §6.9.1).
                mutable.update { it.copy(phase = QaPhase.Idle, draft = "", message = failure) }
                return@launch
            }
            // No confirm step (2026-12-02 현): the transcript is asked straight away and shown as "질문: …".
            // This coroutine ends here; ask() starts its own job, so drop the handle first so it is not cancelled twice.
            job = null
            ask(text, QaInput.VOICE)
        }
    }

    // ---- text ---------------------------------------------------------------------------------------------

    fun onDraftChanged(text: String) {
        mutable.update { it.copy(draft = text) }
    }

    /** Send a typed question. */
    fun onSubmit() {
        val s = mutable.value
        if (s.busy) return
        val question = s.draft.trim()
        if (question.isEmpty()) return
        ask(question, QaInput.TEXT)
    }

    private fun ask(question: String, input: QaInput) {
        stopActive()
        val r = readouts.create(input, mutable.value.readingEnabled)
        readout = r
        // One id for the request and the saved turn, so the relay's copy and the device copy are the same turn.
        val turnId = ids.newId()
        mutable.update { fresh(it, QaPhase.Checking, question, r.canRead) }
        currentTurnId = turnId
        if (!engine.isOnline()) {
            finish(turnId, question, input, emptyList(), engine.unavailableNotice().let { listOf(it) }, QaPhase.Error, "unavailable", message = QaMessage.Offline)
            return
        }
        val recent = sessionTurns.takeLast(2)
        job = scope.launch {
            val shown = mutableListOf<AnswerLine>()
            var topics = emptyList<String>()
            try {
                engine.ask(question, recent, turnId).collect { event ->
                    when (event) {
                        QaEvent.Checking -> phase(QaPhase.Checking)
                        QaEvent.Retrieving -> phase(QaPhase.Retrieving)
                        is QaEvent.Retrieved -> { topics = event.topics; phase(QaPhase.Waiting) }
                        is QaEvent.Append -> {
                            val line = when (val l = event.line) {
                                is AnswerLine.Notice -> l.also { r.acceptFixed(it.text, replaceAll = false) }
                                is AnswerLine.Sourced -> l.copy(text = r.accept(l))
                                is AnswerLine.General -> l.copy(text = r.accept(l))
                            }
                            shown += line
                            mutable.update { it.copy(phase = QaPhase.Answering, lines = shown.map(::toShown)) }
                        }
                        is QaEvent.ReplaceAll -> {
                            r.acceptFixed(event.notice.text, replaceAll = true)
                            shown.clear()
                            shown += event.notice
                            mutable.update { it.copy(phase = QaPhase.Answering, lines = shown.map(::toShown)) }
                        }
                        is QaEvent.Stopped -> {
                            val notice = event.notice
                            if (event.kind == StopKind.EMPTY || notice == null) {
                                mutable.update { it.copy(phase = QaPhase.Idle, question = null) }
                                return@collect
                            }
                            r.acceptFixed(notice.text, replaceAll = true)
                            val (phase, outcome) = when (event.kind) {
                                StopKind.EMERGENCY -> QaPhase.Emergency to "emergency"
                                StopKind.REFUSED -> QaPhase.Refused to "refused"
                                else -> QaPhase.OutOfScope to "out_of_scope"
                            }
                            finish(turnId, question, input, emptyList(), listOf(notice), phase, outcome)
                        }
                        is QaEvent.Finished -> {
                            val phase = when (event.outcome) {
                                "completed", "truncated", "refused" -> QaPhase.Done
                                "blocked", "incomplete" -> QaPhase.Blocked
                                else -> QaPhase.Error
                            }
                            if (phase == QaPhase.Error && shown.isEmpty()) {
                                val n = engine.unavailableNotice()
                                r.acceptFixed(n.text, replaceAll = true)
                                shown += n
                            }
                            finish(turnId, question, input, topics, shown.toList(), phase, event.outcome)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // fail-closed: whatever went wrong, show the fixed "지금은 답할 수 없어요" and nothing unchecked
                val n = engine.unavailableNotice()
                r.acceptFixed(n.text, replaceAll = true)
                finish(turnId, question, input, emptyList(), listOf(n), QaPhase.Error, "unavailable")
            }
        }
    }

    private fun finish(
        turnId: String,
        question: String, input: QaInput, topics: List<String>, lines: List<AnswerLine>, phase: QaPhase, outcome: String,
        message: QaMessage? = null,
    ) {
        mutable.update { it.copy(phase = phase, lines = lines.map(::toShown), message = message) }
        watchSpeaking()
        val turn = QaTurn(
            id = turnId, createdAt = clock.now(), question = question, input = input, segments = lines.map(::toStored),
            outcome = outcome, rulesVersion = engine.rulesVersion, bundleSha256 = engine.bundleSha256,
        )
        sessionTurns += turn
        scope.launch {
            try {
                history.saveTurn(turn, topics)
                savedTurnIds += turn.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.update { it.copy(message = QaMessage.HistorySaveFailed) }
            }
        }
    }

    // ---- reading / cancel -----------------------------------------------------------------------------------

    /** Not offered on the screen any more (현 2026-12-07); kept with its test. */
    fun onReadingEnabledChanged(enabled: Boolean) {
        if (!enabled) readout?.stop()
        mutable.update { it.copy(readingEnabled = enabled) }
    }

    /** Cancel from any state: stop recording and wipe audio, cancel the request, stop reading, back to Idle. */
    fun onCancel() {
        stopActive()
        mutable.update { fresh(it, QaPhase.Idle) }
    }

    /**
     * 취소 while a finished answer is still being read: stops only the reading. The answer, its lines and the saved
     * history stay as they are (현 2026-12-07).
     */
    fun onStopReading() {
        speakingWatch?.cancel()
        speakingWatch = null
        readout?.stop()
        mutable.update { it.copy(speaking = false) }
    }

    /** After the answer is finished: `speaking` stays true until the queued speech ends by itself or is stopped. */
    private fun watchSpeaking() {
        speakingWatch?.cancel()
        speakingWatch = null
        val r = readout ?: return
        if (!r.isSpeaking) return
        mutable.update { it.copy(speaking = true) }
        speakingWatch = scope.launch {
            while (r.isSpeaking) delay(SPEAKING_POLL_MS)
            mutable.update { it.copy(speaking = false) }
        }
    }

    fun onMessageShown() {
        mutable.update { it.copy(message = null) }
    }

    private fun stopActive() {
        job?.cancel()
        job = null
        speakingWatch?.cancel()
        speakingWatch = null
        voice.stopRecording()
        pendingAudio?.wipe()
        pendingAudio = null
        readout?.stop()
    }

    private fun phase(p: QaPhase) = mutable.update { it.copy(phase = p) }

    private companion object {
        const val SPEAKING_POLL_MS = 250L
        val FINISHED_PHASES = setOf(QaPhase.Refused, QaPhase.Emergency, QaPhase.OutOfScope, QaPhase.Done, QaPhase.Blocked, QaPhase.Error)

        fun toShown(l: AnswerLine) = when (l) {
            is AnswerLine.Sourced -> ShownLine(l.text, l.sourceLabel, ShownLine.Kind.Sourced)
            is AnswerLine.General -> ShownLine(l.text, GENERAL_LABEL, ShownLine.Kind.General)
            is AnswerLine.Notice -> ShownLine(l.text, null, ShownLine.Kind.Notice)
        }

        fun toStored(l: AnswerLine): StoredSegment = when (l) {
            is AnswerLine.Sourced -> StoredSegment.Sourced(l.text, l.chunkIds, l.sourceLabel)
            is AnswerLine.General -> StoredSegment.General(l.text)
            is AnswerLine.Notice -> StoredSegment.Fixed(l.code)
        }
    }
}

const val GENERAL_LABEL = "출처 없음 · AI가 만든 설명"
