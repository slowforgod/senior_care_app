package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One POST whose answer is an audio clip (the relay's `/v1/speech`). */
fun interface RelayAudioTransport {
    suspend fun postForAudio(request: RelayHttpRequest): ByteArray
}

/**
 * Answer read-aloud through the relay (spec §7.4a, §10.6; 현 2026-12-03). Sends only `{"text": sentence}`: the
 * sentence is an answer sentence already shown on screen (generic health information, no question text, no
 * condition, no install identifiers beyond the bearer token). Returns MP3 bytes or throws [LlmException].
 */
class RelaySpeechClient(
    private val config: RelayConfig,
    private val transport: RelayAudioTransport,
    private val timeout: Duration = 8.seconds,
) {
    suspend fun synthesize(sentence: String): ByteArray {
        val text = sentence.trim()
        if (text.isEmpty() || text.length > MAX_CHARS) throw LlmException(LlmFailureReason.BAD_REQUEST)
        val bearer = config.bearer() ?: throw LlmException(LlmFailureReason.UNAUTHORIZED)
        val request = RelayHttpRequest(
            url = config.speechUrl,
            headers = mapOf("Authorization" to bearer.header, "Content-Type" to "application/json"),
            body = requestBody(text),
        )
        return try {
            withTimeout(timeout) { transport.postForAudio(request) }
        } catch (e: TimeoutCancellationException) {
            throw LlmException(LlmFailureReason.TIMEOUT, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayHttpStatusException) {
            if (e.status == 401) config.rejected(bearer)
            throw LlmException(if (e.status == 429) LlmFailureReason.RATE_LIMITED else LlmFailureReason.UPSTREAM, e)
        } catch (e: Exception) {
            throw LlmException(LlmFailureReason.NETWORK, e)
        }
    }

    companion object {
        /** Same cap as the relay (relay/src/speech.ts SPEECH_LIMITS.maxTextChars). */
        const val MAX_CHARS = 600

        fun requestBody(text: String): String =
            StrictJson.write(JsonValue.JObject(linkedMapOf("text" to JsonValue.JString(text))))
    }
}
