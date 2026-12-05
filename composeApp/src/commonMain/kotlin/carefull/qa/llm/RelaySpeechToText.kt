package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.platform.PcmBuffer
import carefull.qa.platform.SpeechServiceUnavailableException
import carefull.qa.platform.SpeechServiceUnavailableException.Reason
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.Transcript
import carefull.qa.platform.WavEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One POST of a binary body (the recorded WAV) whose 2xx answer is a small JSON text. Non-2xx: [RelayHttpStatusException]. */
fun interface RelayUploadTransport {
    suspend fun postBytes(request: RelayHttpRequest, body: ByteArray, contentType: String): String
}

/**
 * S2 through the relay (MVP §6.9.1, spec §0a; 현 2026-12-04, replaces on-device Whisper). The recording is encoded as
 * an in-memory WAV, POSTed once to `/v1/transcribe` with the same bearer as the chat route ([RelayConfig.bearer]: the
 * signed-in session, else the install token), and zeroed right after. With no bearer nothing is sent
 * ([Reason.NOT_CONFIGURED]); a 401 for the session is reported with [RelayConfig.rejected] like chat and speech. Nothing else is sent: no question id, no condition, no device id. The relay forwards it to OpenAI and keeps
 * nothing. Offline, timeout or any relay HTTP failure throws [SpeechServiceUnavailableException] so the screen can
 * switch to text input.
 */
class RelaySpeechToText(
    private val config: RelayConfig,
    private val transport: RelayUploadTransport,
    private val timeout: Duration = 20.seconds,
) : SpeechToText {
    override suspend fun transcribe(pcm: PcmBuffer): Transcript {
        val durationMs = pcm.durationMs
        val bearer = config.bearer() ?: throw SpeechServiceUnavailableException(Reason.NOT_CONFIGURED)
        val wav = WavEncoder.encode(pcm)
        val request = RelayHttpRequest(
            url = config.transcribeUrl,
            headers = mapOf("Authorization" to bearer.header, "Accept" to "application/json"),
            body = "",
        )
        val raw = try {
            withTimeout(timeout) { transport.postBytes(request, wav, WAV_CONTENT_TYPE) }
        } catch (e: TimeoutCancellationException) {
            throw SpeechServiceUnavailableException(Reason.TIMEOUT, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayHttpStatusException) {
            if (e.status == 401) config.rejected(bearer)
            throw SpeechServiceUnavailableException(Reason.HTTP, e)
        } catch (e: Exception) {
            throw SpeechServiceUnavailableException(Reason.NETWORK, e)
        } finally {
            wav.fill(0)
        }
        val text = parseText(raw) ?: throw SpeechServiceUnavailableException(Reason.PROTOCOL)
        // The service reports no confidence; SpeechGate's text checks (no Hangul, known hallucinations) still apply.
        return Transcript(text = text, avgLogProb = 0f, durationMs = durationMs, noSpeechProb = 0f)
    }

    override fun close() = Unit

    companion object {
        const val WAV_CONTENT_TYPE = "audio/wav"

        fun parseText(raw: String): String? {
            val obj = runCatching { StrictJson.parse(raw) }.getOrNull() as? JsonValue.JObject ?: return null
            return (obj.members["text"] as? JsonValue.JString)?.value?.trim()
        }
    }
}

/** Used when no relay is configured: every recording falls back to text input, nothing is sent. */
object UnconfiguredSpeechToText : SpeechToText {
    override suspend fun transcribe(pcm: PcmBuffer): Transcript = throw SpeechServiceUnavailableException(Reason.NOT_CONFIGURED)
    override fun close() = Unit
}
