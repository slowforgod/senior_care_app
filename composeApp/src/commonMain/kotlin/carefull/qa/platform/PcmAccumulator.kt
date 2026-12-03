package carefull.qa.platform

import kotlin.math.sqrt

/**
 * Platform-independent part of S1 (spec §10.5): collects 16 kHz mono samples into one preallocated in-memory array of
 * at most [PcmBuffer.MAX_SAMPLES], and detects the end of an utterance: once speech has been heard, [silenceMs] of
 * windows whose RMS stays below [rmsThreshold] stops the recording, unless [endOnSilence] is false (the app's mic: 현
 * 2026-12-03, recording runs until the second tap or the buffer is full, so a pause never cuts a question short).
 *
 * Not thread-safe; the platform capture serialises calls. [take] hands the array over to a [PcmBuffer] (no copy);
 * [discard] zeroes it. After either, the accumulator is closed.
 */
class PcmAccumulator(
    private val rmsThreshold: Float = DEFAULT_RMS_THRESHOLD,
    private val silenceMs: Int = DEFAULT_SILENCE_MS,
    private val windowMs: Int = WINDOW_MS,
    private val capacity: Int = PcmBuffer.MAX_SAMPLES,
    private val endOnSilence: Boolean = true,
) {
    enum class Status { CONTINUE, SILENCE_AFTER_SPEECH, FULL }

    private var samples: FloatArray? = FloatArray(capacity)
    private var size = 0
    private val windowSize = PcmBuffer.SAMPLE_RATE * windowMs / 1000
    private var windowFill = 0
    private var windowSquares = 0.0
    private var heardSpeech = false
    private var silentWindows = 0
    private val silentWindowsToStop = (silenceMs + windowMs - 1) / windowMs

    val sampleCount: Int get() = size
    val speechDetected: Boolean get() = heardSpeech

    /** Appends [count] samples of [chunk] (16 kHz mono, -1..1). Samples past the capacity are dropped. */
    fun append(chunk: FloatArray, count: Int = chunk.size): Status {
        val target = samples ?: throw IllegalStateException("accumulator closed")
        require(count in 0..chunk.size)
        val n = minOf(count, capacity - size)
        var stop = false
        for (i in 0 until n) {
            val v = chunk[i]
            target[size++] = v
            windowSquares += v.toDouble() * v
            if (++windowFill == windowSize) {
                if (closeWindow()) stop = true
            }
        }
        return when {
            size >= capacity -> Status.FULL
            stop -> Status.SILENCE_AFTER_SPEECH
            else -> Status.CONTINUE
        }
    }

    private fun closeWindow(): Boolean {
        val rms = sqrt(windowSquares / windowFill).toFloat()
        windowFill = 0
        windowSquares = 0.0
        if (rms >= rmsThreshold) {
            heardSpeech = true
            silentWindows = 0
        } else if (heardSpeech) {
            silentWindows++
        }
        return endOnSilence && heardSpeech && silentWindows >= silentWindowsToStop
    }

    fun take(): PcmBuffer {
        val data = samples ?: throw IllegalStateException("accumulator closed")
        samples = null
        return PcmBuffer(data, size).also { size = 0 }
    }

    fun discard() {
        samples?.fill(0f)
        samples = null
        size = 0
    }

    companion object {
        /** About -40 dBFS. Tuned on the device in M7; quiet rooms sit far below, speech well above. */
        const val DEFAULT_RMS_THRESHOLD = 0.01f
        const val DEFAULT_SILENCE_MS = 1_200
        const val WINDOW_MS = 100
    }
}
