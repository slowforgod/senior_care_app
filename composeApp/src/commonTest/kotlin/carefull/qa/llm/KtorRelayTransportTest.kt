package carefull.qa.llm

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The real transport against Ktor's MockEngine, driven through RelayClient + LlmAnswerer. */
class KtorRelayTransportTest {
    private val request = LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, "s"), ChatMessage(ChatRole.USER, "혈압 목표?")))

    private val sse = listOf(
        """{"t":"general","text":"이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요."}""" + "\n",
        """{"t":"end"}""" + "\n",
    ).joinToString("") { "data: {\"delta\":" + jsonString(it) + "}\r\n\r\n" } + "data: {\"done\":true,\"usage\":{\"credits\":2}}\n\n"

    private fun jsonString(s: String) = carefull.core.json.StrictJson.write(carefull.core.json.JsonValue.JString(s))

    private fun client(engine: MockEngine) = relayHttpClient(engine)

    @Test
    fun streamsEventStreamAndSendsContractRequest() = runTest {
        var seen: Triple<HttpMethod, String, String>? = null
        var headers: Map<String, String?> = emptyMap()
        val engine = MockEngine { req ->
            seen = Triple(req.method, req.url.toString(), req.body.toByteArray().decodeToString())
            headers = mapOf(
                "auth" to req.headers[HttpHeaders.Authorization],
                "accept" to req.headers[HttpHeaders.Accept],
                "type" to req.body.contentType?.toString(),
            )
            respond(sse, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
        }
        val relay = RelayClient(
            RelayConfig("https://relay.test", "install-token-0123456789abcdef"),
            KtorRelayTransport(client(engine)),
            { "00000000-0000-4000-8000-000000000001" },
        )
        // MockEngine answers on a real dispatcher; keep RelayClient's timeouts on real time, not runTest's virtual clock
        val events = withContext(Dispatchers.Default) { LlmAnswerer(relay).answer(request, LlmFixtures.chunks).toList() }
        assertEquals(AnswerEvent.Finished(AnswerOutcome.COMPLETED), events.last())

        val (method, url, body) = seen!!
        assertEquals(HttpMethod.Post, method)
        assertEquals("https://relay.test/v1/chat", url)
        assertEquals(RelayClient.requestBody("00000000-0000-4000-8000-000000000001", request), body)
        assertEquals("Bearer install-token-0123456789abcdef", headers["auth"])
        assertEquals("text/event-stream", headers["accept"])
        assertEquals(true, headers["type"]?.startsWith("application/json"))
    }

    @Test
    fun nonSuccessStatusCarriesTheRelayErrorCode() = runTest {
        val engine = MockEngine {
            respond("""{"error":{"code":"rate_limited"}}""", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val e = assertFailsWith<RelayHttpStatusException> {
            KtorRelayTransport(client(engine)).postEventStream(RelayHttpRequest("https://relay.test/v1/chat", emptyMap(), "{}")).toList()
        }
        assertEquals(429, e.status)
        assertEquals("""{"error":{"code":"rate_limited"}}""", e.body)
    }

    @Test
    fun redirectIsNotFollowed() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://elsewhere.test/v1/chat"))
        }
        val e = assertFailsWith<RelayHttpStatusException> {
            KtorRelayTransport(client(engine)).postEventStream(RelayHttpRequest("https://relay.test/v1/chat", emptyMap(), "{}")).toList()
        }
        assertEquals(302, e.status)
        assertEquals(1, calls)
    }
}
