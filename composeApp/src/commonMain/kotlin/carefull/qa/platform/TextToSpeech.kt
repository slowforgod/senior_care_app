package carefull.qa.platform

/**
 * Sentence-by-sentence speech output (spec §10.6, S13). Each [speak] call is one sentence; sentences are read
 * in order so reading can start while the answer is still streaming.
 *
 * When no Korean voice exists [isAvailable] is false and every call is a no-op: the answer is shown on screen
 * only (spec §3 S13, MVP §8). Implementations are used from the main thread.
 */
interface TextToSpeech {
    /** True only when a Korean voice was found. */
    val isAvailable: Boolean

    /** True while a sentence is being read or waits in the queue. */
    val isSpeaking: Boolean

    /** Speed relative to the platform default, clamped to [MIN_RATE]..[MAX_RATE]. Applies to sentences queued after the change. */
    var rate: Float

    /** Queues one sentence. Returns false (and reads nothing) when [isAvailable] is false or [sentence] is blank. */
    fun speak(sentence: String): Boolean

    /** Ends the current sentence at the next word and goes on with the next queued one. */
    fun skip()

    /** Ends the current sentence at the next word and drops the queue ("그만", cancel). */
    fun stop()

    /** Stops and releases the engine; later calls are no-ops. */
    fun close()

    companion object {
        /** Slightly slower than the platform default (spec §10.6). */
        const val DEFAULT_RATE = 0.9f
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 1.5f

        fun clampRate(rate: Float): Float =
            if (rate.isNaN()) DEFAULT_RATE else rate.coerceIn(MIN_RATE, MAX_RATE)
    }
}
