package carefull.qa.platform

/**
 * S1 recording (spec §3, §10.5). Audio stays in memory as a [PcmBuffer] (16 kHz mono Float32, at most
 * [PcmBuffer.MAX_SECONDS]); no implementation may write raw audio to a file or send it anywhere.
 *
 * One recording at a time. [record] suspends until [stop] is called (second tap) or the buffer is full; silence does
 * not end it (현 2026-12-03). Cancelling [record] wipes what was captured. Failures throw [AudioCaptureException]; a denied permission
 * throws [MicrophonePermissionDeniedException] so the caller can switch to text input.
 */
interface AudioCapture {
    suspend fun requestPermission(): Boolean

    suspend fun record(): PcmBuffer

    /** Ends the current recording (second tap). No effect when nothing is recording. */
    fun stop()
}

open class AudioCaptureException(message: String, cause: Throwable? = null) : Exception(message, cause)

class MicrophonePermissionDeniedException : AudioCaptureException("microphone permission denied")

/**
 * Raw audio held only in memory. The owner must call [wipe] as soon as STT is done, success or failure
 * (spec §3 S2); [transcribeAndWipe] does that. After [wipe] every sample is zero and reads fail.
 */
class PcmBuffer internal constructor(private var data: FloatArray?, size: Int) {
    var size: Int = size
        private set

    val sampleRate: Int get() = SAMPLE_RATE
    val durationMs: Long get() = size * 1000L / SAMPLE_RATE
    val isWiped: Boolean get() = data == null

    /** The backing array and the valid length. Callers must not keep the reference beyond the call. */
    internal fun <T> withSamples(block: (samples: FloatArray, size: Int) -> T): T {
        val samples = data ?: throw IllegalStateException("PCM buffer already wiped")
        return block(samples, size)
    }

    fun wipe() {
        data?.fill(0f)
        data = null
        size = 0
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val MAX_SECONDS = 30
        const val MAX_SAMPLES = SAMPLE_RATE * MAX_SECONDS
    }
}
