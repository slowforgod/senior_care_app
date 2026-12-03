package carefull.qa.platform

import kotlin.math.sqrt

/**
 * Fail-closed gate between S1/S2 and the pipeline (2026-12-02 현): only clearly spoken input becomes a question.
 * Whisper writes plausible Korean when it hears silence or noise (e.g. its own initial prompt, or "시청해 주셔서
 * 감사합니다"), so every check here rejects rather than guesses. A rejection shows "다시 말씀해 주세요".
 */
object SpeechGate {
    /** At least this much audio above the speech level ([PcmAccumulator.DEFAULT_RMS_THRESHOLD]) before STT runs. */
    const val MIN_VOICED_MS = 300

    /** Whisper's own "no speech" estimate above this rejects the transcript (also passed as `no_speech_thold`). */
    const val MAX_NO_SPEECH_PROB = 0.6f

    /** Mean token log probability below this means Whisper is guessing. */
    const val MIN_AVG_LOG_PROB = -1.0f

    private const val WINDOW_MS = PcmAccumulator.WINDOW_MS

    /** Typical Whisper output on silence or background noise (normalized: no spaces or punctuation). */
    private val HALLUCINATIONS = setOf(
        "시청해주셔서감사합니다", "시청해주셔서고맙습니다", "시청해주셔서감사드립니다", "감사합니다", "고맙습니다",
        "구독과좋아요부탁드립니다", "구독과좋아요", "좋아요와구독부탁드립니다", "다음영상에서만나요", "다음시간에만나요",
        "mbc뉴스", "kbs뉴스", "sbs뉴스", "ytn뉴스", "자막제공", "한글자막", "자막",
        "음", "어", "아", "네", "응", "예",
    )

    /** Words of the initial prompt; a transcript made only of these is the prompt echoed back, not a question. */
    private val PROMPT_WORDS = SpeechToTextSettings.INITIAL_PROMPT.lowercase().split(' ').filter { it.isNotBlank() }.toSet()

    /** Milliseconds of 100 ms windows whose RMS reaches the speech level. */
    fun voicedMs(pcm: PcmBuffer, threshold: Float = PcmAccumulator.DEFAULT_RMS_THRESHOLD): Int = pcm.withSamples { samples, size ->
        val window = PcmBuffer.SAMPLE_RATE * WINDOW_MS / 1000
        var voiced = 0
        var start = 0
        while (start + window <= size) {
            var sum = 0.0
            for (i in start until start + window) sum += samples[i].toDouble() * samples[i]
            if (sqrt(sum / window) >= threshold) voiced++
            start += window
        }
        voiced * WINDOW_MS
    }

    fun hasSpeech(pcm: PcmBuffer): Boolean = !pcm.isWiped && voicedMs(pcm) >= MIN_VOICED_MS

    /** Null when the transcript may become a question; otherwise a short technical reason (no transcript text). */
    fun rejectReason(t: Transcript): String? {
        val compact = normalize(t.text)
        return when {
            compact.none { it in '가'..'힣' } -> "no_hangul"
            t.noSpeechProb > MAX_NO_SPEECH_PROB -> "no_speech_prob"
            t.avgLogProb.isNaN() || t.avgLogProb < MIN_AVG_LOG_PROB -> "low_confidence"
            compact in HALLUCINATIONS -> "known_hallucination"
            isPromptEcho(t.text) -> "prompt_echo"
            else -> null
        }
    }

    private fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    private fun isPromptEcho(text: String): Boolean {
        val words = text.lowercase().split(Regex("[\\s,.?!·]+")).filter { it.isNotBlank() }
        return words.isNotEmpty() && words.all { it in PROMPT_WORDS }
    }
}
