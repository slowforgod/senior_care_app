package carefull.qa.llm

import carefull.qa.llm.FakeRelayServer.Script
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class RelayClientTest {
    private val request = LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, "s"), ChatMessage(ChatRole.USER, "질문")))

    @Test
    fun deltasArriveInOrderAndCompleteOnDone() = runTest {
        val server = FakeRelayServer(Script.Answer("{\"t\":\"end\"}\n", deltaSize = 2))
        assertEquals("{\"t\":\"end\"}\n", LlmFixtures.relay(server).stream(request).toList().joinToString(""))
        val req = server.requests.single()
        assertEquals("https://relay.test/v1/chat", req.url)
        assertEquals("Bearer install-token-0123456789abcdef", req.headers["Authorization"])
    }

    @Test
    fun streamWithoutDoneIsProtocolError() = runTest {
        val server = FakeRelayServer(Script.Answer("{\"t\":\"end\"}\n", sendDone = false))
        val e = assertFailsWith<LlmException> { LlmFixtures.relay(server).stream(request).toList() }
        assertEquals(LlmFailureReason.PROTOCOL, e.reason)
    }

    @Test
    fun relayErrorEventsMapToReasons() = runTest {
        val expected = mapOf(
            "upstream_timeout" to LlmFailureReason.TIMEOUT,
            "rate_limited" to LlmFailureReason.RATE_LIMITED,
            "bad_request" to LlmFailureReason.BAD_REQUEST,
            "upstream_error" to LlmFailureReason.UPSTREAM,
            "new_code" to LlmFailureReason.UPSTREAM,
        )
        for ((code, reason) in expected) {
            val sse = "data: {\"delta\":\"부분\"}\n\ndata: {\"error\":{\"code\":\"$code\"}}\n\n"
            val e = assertFailsWith<LlmException> { LlmFixtures.relay(FakeRelayServer(Script.RawSse(sse))).stream(request).toList() }
            assertEquals(reason, e.reason, code)
        }
    }

    @Test
    fun httpErrorsMapToReasons() = runTest {
        val expected = listOf(
            Script.HttpError(401, "unauthorized") to LlmFailureReason.UNAUTHORIZED,
            Script.HttpError(429, "rate_limited") to LlmFailureReason.RATE_LIMITED,
            Script.HttpError(400, "bad_request") to LlmFailureReason.BAD_REQUEST,
            Script.HttpError(503, "upstream_error") to LlmFailureReason.UPSTREAM,
            Script.HttpError(403, null) to LlmFailureReason.UNAUTHORIZED,
            Script.HttpError(500, null) to LlmFailureReason.UPSTREAM,
        )
        for ((script, reason) in expected) {
            val e = assertFailsWith<LlmException> { LlmFixtures.relay(FakeRelayServer(script)).stream(request).toList() }
            assertEquals(reason, e.reason, script.toString())
        }
    }

    @Test
    fun connectionFailureIsNetwork() = runTest {
        val e = assertFailsWith<LlmException> { LlmFixtures.relay(FakeRelayServer(Script.ConnectionFails)).stream(request).toList() }
        assertEquals(LlmFailureReason.NETWORK, e.reason)
    }

    @Test
    fun garbageEventIsProtocolError() = runTest {
        val e = assertFailsWith<LlmException> {
            LlmFixtures.relay(FakeRelayServer(Script.RawSse("data: <html>\n\n"))).stream(request).toList()
        }
        assertEquals(LlmFailureReason.PROTOCOL, e.reason)
    }

    @Test
    fun firstDeltaTimeoutIsEightSeconds() = runTest {
        val start = testScheduler.currentTime
        val e = assertFailsWith<LlmException> { LlmFixtures.relay(FakeRelayServer(Script.Hang())).stream(request).toList() }
        assertEquals(LlmFailureReason.TIMEOUT, e.reason)
        assertEquals(8.seconds.inWholeMilliseconds, testScheduler.currentTime - start)
    }

    @Test
    fun totalTimeoutIsThirtySecondsEvenWhileDeltasKeepComing() = runTest {
        val start = testScheduler.currentTime
        val slow = Script.Hang(afterDeltas = List(100) { "가" }, gap = 1.seconds)
        val e = assertFailsWith<LlmException> { LlmFixtures.relay(FakeRelayServer(slow)).stream(request).toList() }
        assertEquals(LlmFailureReason.TIMEOUT, e.reason)
        assertEquals(30.seconds.inWholeMilliseconds, testScheduler.currentTime - start)
    }

    @Test
    fun requestBodyHasOnlyContractKeysAndFreshRequestIds() = runTest {
        val server = FakeRelayServer(Script.Answer("{\"t\":\"end\"}\n"))
        val client = LlmFixtures.relay(server)
        client.stream(request).toList()
        client.stream(request).toList()
        val ids = server.requests.map { (FakeRelayServer.body(it).members["request_id"] as carefull.core.json.JsonValue.JString).value }
        assertEquals(2, ids.toSet().size)
        assertEquals(listOf("system" to "s", "user" to "질문"), FakeRelayServer.messages(server.requests[0]))
    }

    @Test
    fun configRejectsPlainHttpAndHidesToken() {
        assertFailsWith<IllegalArgumentException> { RelayConfig("http://relay.test", "t") }
        assertTrue("install-token" !in RelayConfig("https://relay.test", "install-token-x").toString())
    }

    @Test
    fun sseParserHandlesCrLfCommentsAndMultilineData() {
        val p = SseParser()
        val out = p.push(": ping\r\ndata: a\r\ndata: b\r\n\r\nda") + p.push("ta: c\n\n")
        assertEquals(listOf("a\nb", "c"), out)
    }

    @Test
    fun plainHttpOnlyToLoopback() {
        RelayConfig("http://127.0.0.1:8787", "t")
        RelayConfig("http://localhost:8787/", "t")
        for (bad in listOf("http://relay.test", "http://127.0.0.1.evil.test:8787", "http://localhost.evil.test", "ftp://127.0.0.1")) {
            kotlin.test.assertFailsWith<IllegalArgumentException>(bad) { RelayConfig(bad, "t") }
        }
    }
}
