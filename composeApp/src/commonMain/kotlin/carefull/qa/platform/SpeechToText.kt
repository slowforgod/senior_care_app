package carefull.qa.platform

import kotlinx.coroutines.CancellationException

/**
 * S2 speech recognition (spec §3, §0a; MVP §6.9.1). Korean only. Default since 2026-12-04: [carefull.qa.llm.RelaySpeechToText]
 * (our relay → OpenAI; audio goes only to the relay, in memory, never to a file). The on-device Whisper engine
 * (iosWhisper source set) stays available but is off the default path.
 *
 * Failure (decoding error, empty text) throws [SpeechToTextException]; the caller shows "다시 말씀해 주세요".
 * When the recognition service itself cannot be reached (offline, timeout, relay HTTP error) it throws
 * [SpeechServiceUnavailableException] and the caller switches to text input. Implementations do not wipe the buffer;
 * use [transcribeAndWipe].
 */
interface SpeechToText {
    suspend fun transcribe(pcm: PcmBuffer): Transcript

    fun close()
}

/**
 * [avgLogProb] is the mean log probability of the decoded text tokens (special tokens excluded). [noSpeechProb] is the
 * recognizer's own estimate that the audio held no speech (highest over segments; 0 when unknown).
 */
data class Transcript(val text: String, val avgLogProb: Float, val durationMs: Long, val noSpeechProb: Float = 0f)

open class SpeechToTextException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The recognition service could not be used for this recording; the screen offers text input instead. */
class SpeechServiceUnavailableException(val reason: Reason, cause: Throwable? = null) :
    SpeechToTextException("speech service unavailable: $reason", cause) {
    enum class Reason { NETWORK, TIMEOUT, HTTP, PROTOCOL, NOT_CONFIGURED }
}

/** Runs S2 and wipes [pcm] afterwards on every path: success, failure and cancellation (spec §3 S2). */
suspend fun SpeechToText.transcribeAndWipe(pcm: PcmBuffer): Transcript {
    try {
        val result = transcribe(pcm)
        if (result.text.isBlank()) throw SpeechToTextException("empty transcript")
        return result
    } catch (e: CancellationException) {
        throw e
    } catch (e: SpeechToTextException) {
        throw e
    } catch (e: Throwable) {
        throw SpeechToTextException("speech recognition failed", e)
    } finally {
        pcm.wipe()
    }
}

/** Fixed decoding settings shared by every platform (spec §10.4). */
object SpeechToTextSettings {
    const val LANGUAGE = "ko"
    const val INITIAL_PROMPT = "고혈압 혈압약 수축기 이완기 나트륨 칼륨 mmHg"
    const val MODEL_ASSET = "whisper/ggml-small-q5_1.bin"
}
