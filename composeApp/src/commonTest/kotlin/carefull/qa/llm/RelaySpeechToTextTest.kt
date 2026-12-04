package carefull.qa.llm

import carefull.qa.platform.PcmBuffer
import carefull.qa.platform.SpeechServiceUnavailableException
import carefull.qa.platform.SpeechServiceUnavailableException.Reason
import carefull.qa.platform.WavEncoder
import carefull.qa.platform.transcribeAndWipe
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** Relay speech recognition (MVP §6.9.1, 2026-12-04) against a fake transport and the real Ktor upload transport. */
class RelaySpeechToTextTest {
    private val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef")

    private fun pcm(ms: Int = 500): PcmBuffer {
        val n = PcmBuffer.SAMPLE_RATE * ms / 1000
        return PcmBuffer(FloatArray(n) { i -> (0.3 * sin(2 * PI * 220 * i / PcmBuffer.SAMPLE_RATE)).toFloat() }, n)
    }

    private class FakeTransport(val answer: suspend (RelayHttpRequest, ByteArray, String) -> String) : RelayUploadTransport {
        val requests = mutableListOf<RelayHttpRequest>()
        val bodies = mutableListOf<ByteArray>()
        val sentCopies = mutableListOf<ByteArray>()
        var contentType = ""
        override suspend fun postBytes(request: RelayHttpRequest, body: ByteArray, contentType: String): String {
            requests += request; bodies += body; sentCopies += body.copyOf(); this.contentType = contentType
            return answer(request, body, contentType)
        }
    }

    @Test
    fun successSendsTheWavWithTheBearerTokenAndParsesText() = runTest {
        val t = FakeTransport { _, _, _ -> """{"text":"  혈압약은 언제 먹어요? "}""" }
        val buffer = pcm()
        val expectedWav = WavEncoder.encode(buffer)
        val result = RelaySpeechToText(config, t).transcribeAndWipe(buffer)
        assertEquals("혈압약은 언제 먹어요?", result.text)
        assertEquals(500L, result.durationMs)
        assertEquals("https://relay.test/v1/transcribe", t.requests.single().url)
        assertEquals("Bearer install-token-0123456789abcdef", t.requests.single().headers["Authorization"])
        assertEquals(setOf("Authorization", "Accept"), t.requests.single().headers.keys, "no other identifier")
        assertEquals("audio/wav", t.contentType)
        assertContentEquals(expectedWav, t.sentCopies.single())
        assertTrue(t.bodies.single().all { it == 0.toByte() }, "the WAV is zeroed after the upload")
        assertTrue(buffer.isWiped)
    }

    @Test
    fun httpErrorIsServiceUnavailable() = runTest {
        val t = FakeTransport { _, _, _ -> throw RelayHttpStatusException(429, """{"error":{"code":"rate_limited"}}""") }
        val buffer = pcm()
        val e = assertFailsWith<SpeechServiceUnavailableException> { RelaySpeechToText(config, t).transcribeAndWipe(buffer) }
        assertEquals(Reason.HTTP, e.reason)
        assertTrue(buffer.isWiped)
        assertTrue(t.bodies.single().all { it == 0.toByte() })
    }

    @Test
    fun offlineIsServiceUnavailable() = runTest {
        val t = FakeTransport { _, _, _ -> throw IllegalStateException("The Internet connection appears to be offline.") }
        val e = assertFailsWith<SpeechServiceUnavailableException> { RelaySpeechToText(config, t).transcribeAndWipe(pcm()) }
        assertEquals(Reason.NETWORK, e.reason)
    }

    @Test
    fun timeoutAndBadAnswerAreServiceUnavailable() = runTest {
        val slow = FakeTransport { _, _, _ -> awaitCancellation() }
        val timeout = assertFailsWith<SpeechServiceUnavailableException> {
            withContext(Dispatchers.Default) { RelaySpeechToText(config, slow, timeout = 50.milliseconds).transcribe(pcm()) }
        }
        assertEquals(Reason.TIMEOUT, timeout.reason)

        val html = FakeTransport { _, _, _ -> "<html>" }
        assertEquals(Reason.PROTOCOL, assertFailsWith<SpeechServiceUnavailableException> { RelaySpeechToText(config, html).transcribe(pcm()) }.reason)
    }

    @Test
    fun unconfiguredRelaySendsNothing() = runTest {
        val e = assertFailsWith<SpeechServiceUnavailableException> { UnconfiguredSpeechToText.transcribeAndWipe(pcm()) }
        assertEquals(Reason.NOT_CONFIGURED, e.reason)
    }

    @Test
    fun ktorUploadTransportPostsWavAndReadsJson() = runTest {
        var url = ""
        var contentType: String? = null
        var auth: String? = null
        var body = ByteArray(0)
        val engine = MockEngine { req ->
            url = req.url.toString()
            contentType = req.body.contentType?.toString()
            auth = req.headers[HttpHeaders.Authorization]
            body = req.body.toByteArray().copyOf() // ByteArrayContent hands back the array that is zeroed after the call
            respond("""{"text":"고혈압이 뭐야"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val buffer = pcm(100)
        val wav = WavEncoder.encode(buffer)
        val stt = RelaySpeechToText(config, KtorRelayUploadTransport(relayHttpClient(engine)))
        val text = withContext(Dispatchers.Default) { stt.transcribe(buffer) }.text
        assertEquals("고혈압이 뭐야", text)
        assertEquals("https://relay.test/v1/transcribe", url)
        assertEquals("audio/wav", contentType)
        assertEquals("Bearer install-token-0123456789abcdef", auth)
        assertContentEquals(wav, body)

        val failing = MockEngine { respond("""{"error":{"code":"bad_request"}}""", HttpStatusCode.PayloadTooLarge, headersOf(HttpHeaders.ContentType, "application/json")) }
        val e = assertFailsWith<SpeechServiceUnavailableException> {
            withContext(Dispatchers.Default) { RelaySpeechToText(config, KtorRelayUploadTransport(relayHttpClient(failing))).transcribe(pcm(100)) }
        }
        assertEquals(Reason.HTTP, e.reason)
    }

    @Test
    fun wavHeaderIs16kMonoPcm16() {
        val wav = WavEncoder.encode(PcmBuffer(floatArrayOf(0f, 1f, -1f, 2f), 4))
        fun ascii(at: Int) = wav.copyOfRange(at, at + 4).decodeToString()
        fun u32(at: Int) = (0 until 4).sumOf { (wav[at + it].toInt() and 0xff) shl (8 * it) }
        fun s16(at: Int) = ((wav[at].toInt() and 0xff) or (wav[at + 1].toInt() shl 8)).toShort().toInt()
        assertEquals(44 + 8, wav.size)
        assertEquals("RIFF", ascii(0)); assertEquals("WAVE", ascii(8)); assertEquals("fmt ", ascii(12)); assertEquals("data", ascii(36))
        assertEquals(36 + 8, u32(4))
        assertEquals(16_000, u32(24))
        assertEquals(8, u32(40))
        assertEquals(listOf(0, 32767, -32767, 32767), listOf(44, 46, 48, 50).map(::s16), "clamped to PCM16")
    }
}
