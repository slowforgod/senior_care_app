package carefull.qa.speech

import carefull.qa.platform.TextToSpeech

enum class QuestionInput { VOICE, TEXT }

/** What a sentence says about its source (spec §7.1a): `sourced` from KDCA material, `general` AI knowledge. */
enum class SentenceSource { SOURCED, GENERAL }

/**
 * Display-and-read rules for one answer (spec §9, S13).
 * - Voice question: sentences are read as they arrive, unless reading is turned off or there is no Korean voice.
 * - Text question: screen only; [readAll] backs the read button.
 * - The first `Sourced` sentence must open with the KDCA mention and the first `General` with the AI mention;
 *   when the model leaves it out the app adds it, on screen and in voice alike.
 * Only sentences that passed the output check (S12) come here. Use from the main thread.
 */
class AnswerReadout(
    private val tts: TextToSpeech,
    input: QuestionInput,
    readingEnabled: Boolean,
) {
    /** Whether arriving sentences are read without a tap. */
    val readsAutomatically: Boolean = input == QuestionInput.VOICE && readingEnabled && tts.isAvailable

    /** Whether to show the read button (and the stop button while reading). False → screen only. */
    val canRead: Boolean get() = tts.isAvailable

    private val shown = mutableListOf<String>()
    private var generalSeen = false

    /** Display text of the sentences so far, in order. */
    val sentences: List<String> get() = shown.toList()

    /** Adds one checked sentence and returns the text to show. */
    /** [preface] false: a general sentence that restates the user (symptom detail) gets no "일반적인 정보로는,". */
    fun accept(source: SentenceSource, text: String, preface: Boolean = true): String {
        val display = if (source == SentenceSource.GENERAL && !preface) text.trim() else withSourceMention(source, text.trim())
        shown += display
        if (readsAutomatically) tts.speak(SpokenText.forSpeech(display))
        return display
    }

    /**
     * A fixed message (refusal, `answer_blocked`, "지금은 답할 수 없어요"). With [replaceAll] the sentences so far
     * are taken off the screen and out of the voice queue first (spec §8 rule 2).
     */
    fun acceptFixed(text: String, replaceAll: Boolean = false): String {
        if (replaceAll) {
            tts.stop()
            shown.clear()
        }
        shown += text
        if (readsAutomatically) tts.speak(SpokenText.forSpeech(text))
        return text
    }

    /** Read button: reads every sentence so far from the start. Returns false when there is no Korean voice. */
    fun readAll(): Boolean {
        if (!tts.isAvailable) return false
        tts.stop()
        shown.forEach { tts.speak(SpokenText.forSpeech(it)) }
        return true
    }

    /** True while a sentence is being read or waits in the queue (the screen keeps 취소 visible then). */
    val isSpeaking: Boolean get() = tts.isSpeaking

    /** "그만" / cancel. */
    fun stop() = tts.stop()

    private fun withSourceMention(source: SentenceSource, text: String): String = when (source) {
        // 2026-11-27 현: no "질병관리청 자료를 보면," preface; the source label under the sentence says it.
        SentenceSource.SOURCED -> text.removePrefix(SOURCED_PREAMBLE).trimStart().ifEmpty { text }
        SentenceSource.GENERAL -> {
            val first = !generalSeen
            generalSeen = true
            if (first && !text.take(GENERAL_MARK_WINDOW).contains(GENERAL_MARK)) "$GENERAL_PREAMBLE $text" else text
        }
    }

    companion object {
        /** Removed from sourced sentences when the model still writes it (2026-11-27). */
        const val SOURCED_PREAMBLE = "질병관리청 자료를 보면,"
        /** 2026-11-30 현: answers without a source open with this, so voice-only users can tell them apart. */
        const val GENERAL_PREAMBLE = "일반적인 정보로는,"
        private const val GENERAL_MARK = "일반적인"
        private const val GENERAL_MARK_WINDOW = 20
    }
}
