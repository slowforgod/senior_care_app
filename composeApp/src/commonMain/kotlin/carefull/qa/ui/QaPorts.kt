package carefull.qa.ui

import carefull.qa.history.QaInput
import carefull.qa.history.QaTurn
import kotlinx.coroutines.flow.Flow

/*
 * The screen's only view of the pipeline. Each port is a thin adapter over a module built elsewhere:
 *   QaVoiceInput   -> AudioCapture + SpeechToText.transcribeAndWipe (M4; relay STT since 2026-12-04)
 *   QaAnswerEngine -> TextRuleGate (M2) + Retriever (M1) + PromptBuilder/LlmAnswerer (M3) = QaPipeline (integration)
 *   QaReadoutFactory -> AnswerReadout over TextToSpeech (M5)
 * The adapters are wired by the integration step; nothing here talks to a platform API or the network directly.
 */

/** Opaque recorded audio (S1). Lives in memory only; [wipe] zeroes and releases it and is safe to call twice. */
interface RecordedAudio {
    fun wipe()
}

/** S1 + S2. Raw audio never goes to a file; it leaves the device only to our relay for recognition (MVP §6.9.1). */
interface QaVoiceInput {
    /** False when the microphone permission is denied; the screen then offers text input. */
    suspend fun requestPermission(): Boolean

    /** Suspends until [stopRecording] or 30 s (silence does not end it). Throws [QaVoiceException] on failure. */
    suspend fun record(): RecordedAudio

    /** Second tap on the microphone. No effect when nothing is recording. */
    fun stopRecording()

    /**
     * S2. Must wipe [audio] on every path (success, failure, cancellation). Returns non-blank text or throws
     * [QaVoiceException] ("다시 말씀해 주세요", or text input when [QaVoiceException.serviceUnavailable]).
     */
    suspend fun transcribe(audio: RecordedAudio): String
}

/** [serviceUnavailable]: speech recognition itself could not be reached (offline, timeout, relay error); offer text input. */
class QaVoiceException(message: String, cause: Throwable? = null, val serviceUnavailable: Boolean = false) : Exception(message, cause)

/** One shown sentence, already through S12. */
sealed interface AnswerLine {
    /** [sourceLabel]: `질병관리청 · <문서명> · <개정일>` (spec §9). */
    data class Sourced(val text: String, val chunkIds: List<String>, val sourceLabel: String) : AnswerLine
    /** [preface]: false for a symptom-detail answer, which restates the user's words rather than giving information. */
    data class General(val text: String, val preface: Boolean = true) : AnswerLine
    /** Fixed notice: qa-rules [code] and its current [text]. */
    data class Notice(val code: String, val text: String) : AnswerLine
}

/** Why the pipeline stopped before any external call (S4–S7, S9). */
enum class StopKind { EMPTY, EMERGENCY, REFUSED, OUT_OF_SCOPE }

/** S4–S12 progress for one confirmed question. Exactly one terminal event ([Stopped] or [Finished]) ends the flow. */
sealed interface QaEvent {
    /** S4–S7 running. */
    data object Checking : QaEvent

    /** Ended on the device without an external call. [notice] is null only for [StopKind.EMPTY]. */
    data class Stopped(val kind: StopKind, val notice: AnswerLine.Notice?) : QaEvent

    /** S8 running. */
    data object Retrieving : QaEvent

    /** S8 done; [topics] holds the topic (`field`, else document) of each retrieved chunk for `qa_profile`. Waiting for S11. */
    data class Retrieved(val topics: List<String>) : QaEvent

    data class Append(val line: AnswerLine) : QaEvent

    /** S12 rule 2: take everything shown for this answer away and show only [notice]. */
    data class ReplaceAll(val notice: AnswerLine.Notice) : QaEvent

    /** Outcome wire code: `completed`, `truncated`, `refused`, `blocked`, `incomplete`, `unavailable`. */
    data class Finished(val outcome: String) : QaEvent
}

interface QaAnswerEngine {
    /** Checked before recording starts (spec §11). */
    fun isOnline(): Boolean

    val rulesVersion: String
    val bundleSha256: String

    /** Fixed notice for a failure the screen itself detects (offline, engine error): qa-rules `unavailable`. */
    fun unavailableNotice(): AnswerLine.Notice

    /**
     * [recent] are this session's earlier turns, oldest first (the engine keeps the last two, spec §14-4). [turnId] is
     * the id the finished turn is saved under (sent to the relay, which keeps a signed-in user's turn for 7 days).
     */
    fun ask(question: String, recent: List<QaTurn>, turnId: String): Flow<QaEvent>
}

/** Current wording of a stored notice code (qa-rules); used to show old turns with revised wording. */
fun interface QaNoticeTexts {
    fun text(code: String): String
}

/** Display-and-read rules of one answer (spec §9): see M5 `AnswerReadout`. */
interface QaReadout {
    val readsAutomatically: Boolean
    val canRead: Boolean

    /** True while speech is still being read or queued. */
    val isSpeaking: Boolean

    /** Returns the text to show (with the source mention added when the model left it out). */
    fun accept(line: AnswerLine): String

    fun acceptFixed(text: String, replaceAll: Boolean): String

    fun readAll(): Boolean
    fun stop()
}

fun interface QaReadoutFactory {
    fun create(input: QaInput, readingEnabled: Boolean): QaReadout
}
