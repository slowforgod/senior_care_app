package carefull.qa.ui

import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinTexts
import carefull.core.time.AppClock
import carefull.feature.medication.IdGenerator
import carefull.qa.history.QaHistoryStore
import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import carefull.qa.history.StoredSegment
import carefull.qa.llm.CheckinReplyRequest
import carefull.qa.llm.CheckinReplyResult
import kotlinx.datetime.LocalDate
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
    /** The app is saying the check-in question aloud; recording starts when it has finished. */
    Asking,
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
    /** The check-in question the on-screen turn answers (shown as the app's bubble above [question]); null for an ordinary question. */
    val prompt: String? = null,
) {
    val busy: Boolean get() = phase in BUSY
    val finished: Boolean get() = phase in FINISHED

    companion object {
        private val BUSY = setOf(QaPhase.Asking, QaPhase.Recording, QaPhase.Transcribing, QaPhase.Checking, QaPhase.Retrieving, QaPhase.Waiting, QaPhase.Answering)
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
    /** Morning/evening check-in answers; null where the check-in is not wired. */
    private val checkin: QaCheckinPort? = null,
) {
    private val mutable = MutableStateFlow(QaUiState(readingEnabled = readingEnabled))
    val state: StateFlow<QaUiState> = mutable.asStateFlow()

    private var job: Job? = null
    private var readout: QaReadout? = null
    private var speakingWatch: Job? = null
    private var pendingAudio: RecordedAudio? = null
    private val sessionTurns = mutableListOf<QaTurn>()
    private var currentTurnId: String? = null
    /** Set while a check-in answer is on screen or being sent; the turn is saved with its origin and prompt. */
    private var currentCheckin: CheckinContext? = null

    /**
     * Told when a check-in reply that was still being sent is cancelled (slot, day, text): the text is neither put into
     * the ordinary question field (it would become a `/v1/ask` question) nor lost; the check-in keeps it as its draft.
     */
    var onCheckinCancelled: ((CheckinSlot, LocalDate, String) -> Unit)? = null

    /** The spoken check-in question got no answer (microphone refused, nothing heard, recognition unreachable). */
    var onCheckinVoiceFailed: ((CheckinSlot, LocalDate) -> Unit)? = null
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
                currentCheckin = null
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
                val keep = s.thread.filter { m -> m.id !in loadedIds && pending.any { m.id == "p-$it" || m.id == "q-$it" || m.id == "a-$it" } }
                val base = (loaded + keep).sortedBy { it.at ?: Instant.DISTANT_FUTURE }
                if (deleted) s.copy(thread = base, question = null, prompt = null, lines = emptyList(), phase = QaPhase.Idle, speaking = false, message = null)
                else s.copy(thread = base)
            }
        }
    }

    /** The finished turn on screen moves up into [QaUiState.thread] when the next one starts. */
    private fun fresh(old: QaUiState, phase: QaPhase, question: String? = null, canRead: Boolean = false, prompt: String? = null): QaUiState {
        val id = currentTurnId
        val moved = if (old.question != null && old.finished && id != null) {
            val at = sessionTurns.lastOrNull { it.id == id }?.createdAt
            listOfNotNull(
                old.prompt?.let { ChatMessage.SystemPrompt("p-$id", at, it) },
                ChatMessage.UserQuestion("q-$id", at, old.question),
                ChatMessage.AssistantAnswer("a-$id", at, old.lines),
            )
        } else emptyList()
        currentCheckin = null // the caller sets it again when the new turn is a check-in
        return QaUiState(
            readingEnabled = old.readingEnabled, textOnly = old.textOnly, phase = phase, question = question, canRead = canRead,
            thread = old.thread + moved, prompt = prompt,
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

    /**
     * [checkinContext] and [turnIdOverride]: a check-in reply the relay found to be a question is asked through this
     * same path, under the turn id it already used, with the check-in question shown above it.
     */
    private fun ask(question: String, input: QaInput, checkinContext: CheckinContext? = null, turnIdOverride: String? = null) {
        stopActive()
        val r = readouts.create(input, mutable.value.readingEnabled)
        readout = r
        // One id for the request and the saved turn, so the relay's copy and the device copy are the same turn.
        val turnId = turnIdOverride ?: ids.newId()
        mutable.update { fresh(it, QaPhase.Checking, question, r.canRead, checkinContext?.prompt) }
        currentTurnId = turnId
        currentCheckin = checkinContext
        if (!engine.isOnline()) {
            finish(turnId, question, input, emptyList(), engine.unavailableNotice().let { listOf(it) }, QaPhase.Error, "unavailable", message = QaMessage.Offline)
            return
        }
        // A check-in exchange that was not a question is never context for a question (no medical answer unprompted).
        val recent = contextTurns()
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

    /** The turns sent as context with the next question: this session's, without check-in exchanges that were not questions. */
    private fun contextTurns(): List<QaTurn> = sessionTurns.filterNot { it.checkinOnly }.takeLast(2)

    private fun finish(
        turnId: String,
        question: String, input: QaInput, topics: List<String>, lines: List<AnswerLine>, phase: QaPhase, outcome: String,
        message: QaMessage? = null,
        /** The check-in sentences are the relay's own (or the fixed local one): no source-less AI label. */
        plain: Boolean = false,
    ) {
        mutable.update { it.copy(phase = phase, lines = lines.map { l -> toShown(l, plain) }, message = message) }
        watchSpeaking()
        val ctx = currentCheckin
        val turn = QaTurn(
            id = turnId, createdAt = clock.now(), question = question, input = input, segments = lines.map(::toStored),
            outcome = outcome, rulesVersion = engine.rulesVersion, bundleSha256 = engine.bundleSha256,
            origin = ctx?.slot?.origin, prompt = ctx?.prompt,
        )
        sessionTurns += turn
        if (ctx != null) scope.launch {
            try {
                checkin?.markAnswered(ctx.slot, ctx.localDate)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // the answer is on screen and saved; at worst the question comes once more
            }
        }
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

    // ---- morning/evening check-in ------------------------------------------------------------------------------

    /**
     * The user's answer to the check-in question (docs/checkin-plan.md §3-§4). The question and the answer appear as chat
     * bubbles; emergency words end it with the fixed notice; the relay answers an everyday reply with its own checked
     * sentence; a reply with a question goes through [ask] under the same turn id; anything that fails (offline, 401,
     * 409, 429, 400, 503, timeout) is answered by the fixed local sentence and the text is kept, never dropped.
     * The app adds no medical text of its own. False when nothing was started (not wired, empty, or busy): the caller keeps the text.
     */
    fun submitCheckinReply(slot: CheckinSlot, localDate: LocalDate, prompt: String, reply: String): Boolean {
        val port = checkin ?: return false
        val text = reply.trim()
        if (text.isEmpty() || mutable.value.busy) return false
        sendCheckin(port, CheckinContext(slot, localDate, prompt), text, QaInput.TEXT)
        return true
    }

    /**
     * A tapped check-in notification (spoken question): the app shows the question as its chat bubble and says it
     * aloud (when there is a Korean voice and reading is on), then records until 말하기 끝, the relay turns the speech
     * into text, and the text goes on as the check-in answer ([submitCheckinReply]'s path, read aloud as a voice
     * question's answer is). The audio is wiped on every path. Microphone refused, nothing heard or recognition
     * unreachable: [onCheckinVoiceFailed] (the written question opens). False when nothing was started (not wired,
     * busy, or offline, where recognition cannot work): the caller opens the written question.
     */
    fun startVoiceCheckin(slot: CheckinSlot, localDate: LocalDate, prompt: String): Boolean {
        val port = checkin ?: return false
        if (mutable.value.busy || !engine.isOnline()) return false
        stopActive()
        val r = readouts.create(QaInput.VOICE, mutable.value.readingEnabled)
        readout = r
        val ctx = CheckinContext(slot, localDate, prompt)
        mutable.update { fresh(it, QaPhase.Asking, prompt = prompt) }
        currentCheckin = ctx
        job = scope.launch {
            if (!voice.requestPermission()) {
                voiceCheckinFailed(ctx, textOnly = true)
                return@launch
            }
            r.acceptFixed(prompt, replaceAll = true)
            // Listen only after the question has been said, so the recording does not pick up the app's own voice.
            while (r.isSpeaking) delay(SPEAKING_POLL_MS)
            phase(QaPhase.Recording)
            val text = try {
                val audio = voice.record().also { pendingAudio = it }
                phase(QaPhase.Transcribing)
                voice.transcribe(audio).trim().ifEmpty { null }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                pendingAudio?.wipe()
                pendingAudio = null
            }
            if (text == null) {
                voiceCheckinFailed(ctx, textOnly = false)
                return@launch
            }
            // This coroutine ends here; sendCheckin() starts its own job, so drop the handle first (as the voice path does).
            job = null
            sendCheckin(port, ctx, text, QaInput.VOICE)
        }
        return true
    }

    private fun voiceCheckinFailed(ctx: CheckinContext, textOnly: Boolean) {
        currentCheckin = null
        mutable.update { it.copy(phase = QaPhase.Idle, prompt = null, textOnly = it.textOnly || textOnly) }
        onCheckinVoiceFailed?.invoke(ctx.slot, ctx.localDate)
    }

    private fun sendCheckin(port: QaCheckinPort, ctx: CheckinContext, text: String, input: QaInput) {
        val (slot, localDate, prompt) = ctx
        stopActive()
        val r = readouts.create(input, mutable.value.readingEnabled)
        readout = r
        val turnId = ids.newId()
        mutable.update { fresh(it, QaPhase.Checking, text, r.canRead, prompt) }
        currentTurnId = turnId
        currentCheckin = ctx
        job = scope.launch {
            try {
                port.emergencyNotice(text)?.let { n ->
                    r.acceptFixed(n.text, replaceAll = true)
                    finish(turnId, text, input, emptyList(), listOf(n), QaPhase.Emergency, "emergency")
                    return@launch
                }
                if (!engine.isOnline()) {
                    finishLocalCheckin(turnId, text, input)
                    return@launch
                }
                when (val result = port.reply(CheckinReplyRequest(turnId, slot.wire, localDate.toString(), prompt, text))) {
                    is CheckinReplyResult.Emergency -> {
                        val n = AnswerLine.Notice(result.notice.code, result.notice.text)
                        r.acceptFixed(n.text, replaceAll = true)
                        finish(turnId, text, input, emptyList(), listOf(n), QaPhase.Emergency, "emergency")
                    }
                    CheckinReplyResult.Empty -> {
                        currentCheckin = null
                        onCheckinCancelled?.invoke(slot, localDate, text)
                        mutable.update { it.copy(phase = QaPhase.Idle, question = null, prompt = null) }
                    }
                    CheckinReplyResult.RouteToAsk -> {
                        // This coroutine ends here; ask() starts its own job, so drop the handle first (as the voice path does).
                        job = null
                        ask(text, input, ctx, turnIdOverride = turnId)
                    }
                    is CheckinReplyResult.Everyday -> {
                        // Read aloud after a spoken answer (a written one is read only with the read button).
                        result.lines.forEach { r.acceptFixed(it, replaceAll = false) }
                        finish(
                            turnId, text, input, emptyList(), result.lines.map { AnswerLine.General(it, preface = false) },
                            QaPhase.Done, QaTurn.CHECKIN_OUTCOME, plain = true,
                        )
                    }
                    is CheckinReplyResult.Failed -> finishLocalCheckin(turnId, text, input)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finishLocalCheckin(turnId, text, input)
            }
        }
    }

    /** Nothing could be sent: the fixed reply, the text stored on the device (no summary queue, plan §3). */
    private fun finishLocalCheckin(turnId: String, text: String, input: QaInput) {
        readout?.acceptFixed(CheckinTexts.LOCAL_REPLY, replaceAll = false)
        finish(
            turnId, text, input, emptyList(), listOf(AnswerLine.General(CheckinTexts.LOCAL_REPLY, preface = false)),
            QaPhase.Done, QaTurn.CHECKIN_OUTCOME, plain = true,
        )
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
        // A check-in reply that was still being sent is handed back to the check-in (never the ordinary question field).
        val ctx = currentCheckin
        // A spoken question cancelled before anything was heard has no text yet: the slot is still handed back (empty).
        val unsent = if (ctx != null && !mutable.value.finished) mutable.value.question.orEmpty() else null
        mutable.update { fresh(it, QaPhase.Idle) }
        if (ctx != null && unsent != null) onCheckinCancelled?.invoke(ctx.slot, ctx.localDate, unsent)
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

        fun toShown(l: AnswerLine, plain: Boolean = false) = when (l) {
            is AnswerLine.Sourced -> ShownLine(l.text, l.sourceLabel, ShownLine.Kind.Sourced)
            is AnswerLine.General -> ShownLine(l.text, if (plain) null else GENERAL_LABEL, ShownLine.Kind.General)
            is AnswerLine.Notice -> ShownLine(l.text, null, ShownLine.Kind.Notice)
        }

        fun toStored(l: AnswerLine): StoredSegment = when (l) {
            is AnswerLine.Sourced -> StoredSegment.Sourced(l.text, l.chunkIds, l.sourceLabel)
            is AnswerLine.General -> StoredSegment.General(l.text)
            is AnswerLine.Notice -> StoredSegment.Fixed(l.code)
        }
    }
}

/** The check-in question and slot/day an answer belongs to. */
private data class CheckinContext(val slot: CheckinSlot, val localDate: LocalDate, val prompt: String)

const val GENERAL_LABEL = "출처 없음 · AI가 만든 설명"
