package carefull.qa.llm

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Read-aloud client + the real Ktor audio transport against MockEngine (spec §7.4a). */
class RelaySpeechClientTest {
    private val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef")
    private val mp3 = byteArrayOf(0x49, 0x44, 0x33, 1, 2, 3)

    private fun client(engine: MockEngine) = RelaySpeechClient(config, KtorRelayAudioTransport(relayHttpClient(engine)))

    @Test
    fun sendsOnlyTheSentenceAndReturnsTheClip() = runTest {
        var url = ""
        var body = ""
        var auth: String? = null
        val engine = MockEngine { req ->
            url = req.url.toString()
            body = req.body.toByteArray().decodeToString()
            auth = req.headers[HttpHeaders.Authorization]
            respond(mp3, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg"))
        }
        val audio = withContext(Dispatchers.Default) { client(engine).synthesize("  혈압은 140에 90 밑이 좋아요. ") }
        assertContentEquals(mp3, audio)
        assertEquals("https://relay.test/v1/speech", url)
        assertEquals("""{"text":"혈압은 140에 90 밑이 좋아요."}""", body)
        assertEquals("Bearer install-token-0123456789abcdef", auth)
    }

    @Test
    fun relayErrorsAndNonAudioBodiesFail() = runTest {
        val limited = MockEngine { respond("""{"error":{"code":"rate_limited"}}""", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.ContentType, "application/json")) }
        val e = assertFailsWith<LlmException> { withContext(Dispatchers.Default) { client(limited).synthesize("문장") } }
        assertEquals(LlmFailureReason.RATE_LIMITED, e.reason)

        val html = MockEngine { respond("<html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
        assertFailsWith<LlmException> { withContext(Dispatchers.Default) { client(html).synthesize("문장") } }

        val empty = MockEngine { respond(ByteArray(0), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg")) }
        assertFailsWith<LlmException> { withContext(Dispatchers.Default) { client(empty).synthesize("문장") } }
    }

    @Test
    fun blankOrTooLongSentenceIsNotSent() = runTest {
        var calls = 0
        val engine = MockEngine { calls++; respond(mp3, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg")) }
        assertFailsWith<LlmException> { client(engine).synthesize("   ") }
        assertFailsWith<LlmException> { client(engine).synthesize("가".repeat(RelaySpeechClient.MAX_CHARS + 1)) }
        assertEquals(0, calls)
    }
}
