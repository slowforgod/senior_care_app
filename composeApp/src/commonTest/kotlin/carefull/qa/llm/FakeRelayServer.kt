package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.model.RetrievedChunk
import carefull.qa.model.SourceMeta
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * Fake relay (spec §7.4 contract) for commonTest: checks every request it receives against the contract the real
 * relay enforces (relay/src/contract.ts), records it, then replies with a scripted event stream cut into small pieces.
 */
class FakeRelayServer(private val script: Script) : RelayTransport {
    sealed interface Script {
        /** NDJSON answer text, sent as `{"delta":…}` events of [deltaSize] chars, then `done`. */
        data class Answer(val ndjson: String, val deltaSize: Int = 5, val sendDone: Boolean = true) : Script
        /** Raw SSE text, cut into [pieceSize]-char transport pieces. */
        data class RawSse(val sse: String, val pieceSize: Int = 3) : Script
        data class HttpError(val status: Int, val code: String?) : Script
        data class Hang(val afterDeltas: List<String> = emptyList(), val gap: Duration? = null) : Script
        data object ConnectionFails : Script
    }

    val requests = ArrayList<RelayHttpRequest>()

    override fun postEventStream(request: RelayHttpRequest): Flow<String> = flow {
        assertContract(request)
        requests += request
        when (script) {
            is Script.Answer -> {
                val events = script.ndjson.chunked(script.deltaSize).map { event("delta" to JsonValue.JString(it)) }
                val tail = if (script.sendDone) listOf(event("done" to JsonValue.JBool(true), "usage" to usage())) else emptyList()
                (events + tail).joinToString("").chunked(3).forEach { emit(it) }
            }
            is Script.RawSse -> script.sse.chunked(script.pieceSize).forEach { emit(it) }
            is Script.HttpError -> throw RelayHttpStatusException(
                script.status,
                script.code?.let { """{"error":{"code":"$it"}}""" },
            )
            is Script.Hang -> {
                for (d in script.afterDeltas) {
                    emit(event("delta" to JsonValue.JString(d)))
                    script.gap?.let { delay(it) }
                }
                awaitCancellation()
            }
            Script.ConnectionFails -> throw IllegalStateException("connection refused")
        }
    }

    private fun usage() = JsonValue.JObject(mapOf("credits" to JsonValue.JNumber("2")))

    private fun event(vararg members: Pair<String, JsonValue>) =
        "data: " + StrictJson.write(JsonValue.JObject(linkedMapOf(*members))) + "\n\n"

    private fun assertContract(request: RelayHttpRequest) {
        assertTrue(request.url.startsWith("https://") && request.url.endsWith("/v1/chat"), "url")
        assertEquals(setOf("Authorization", "Content-Type", "Accept"), request.headers.keys)
        assertTrue(request.headers.getValue("Authorization").startsWith("Bearer "))
        assertEquals("application/json", request.headers["Content-Type"])
        val body = StrictJson.parse(request.body) as JsonValue.JObject
        assertEquals(setOf("request_id", "messages", "stream"), body.members.keys, "relay rejects any other key")
        assertEquals(JsonValue.JBool(true), body.members["stream"])
        val messages = (body.members["messages"] as JsonValue.JArray).items.map { it as JsonValue.JObject }
        assertTrue(messages.isNotEmpty() && messages.size <= 12)
        for (m in messages) {
            assertEquals(setOf("role", "content"), m.members.keys)
            assertTrue((m.members["role"] as JsonValue.JString).value in setOf("system", "user", "assistant"))
        }
        assertEquals("user", (messages.last().members["role"] as JsonValue.JString).value)
    }

    companion object {
        fun body(request: RelayHttpRequest) = StrictJson.parse(request.body) as JsonValue.JObject

        fun messages(request: RelayHttpRequest): List<Pair<String, String>> =
            (body(request).members["messages"] as JsonValue.JArray).items.map {
                val m = (it as JsonValue.JObject).members
                (m["role"] as JsonValue.JString).value to (m["content"] as JsonValue.JString).value
            }
    }
}

object LlmFixtures {
    fun kdca(field: String?, updated: String? = "2024-03-01") = SourceMeta(
        publisher = "질병관리청",
        title = "고혈압",
        field = field,
        updated = updated,
        retrieved = "2026-11-24",
        license = "KOGL-4",
        noDerivatives = true,
    )

    val chunks = listOf(
        RetrievedChunk(
            "kdca:6765#1", "kdca:6765", 1, 0.91,
            "고혈압 환자의 목표 혈압은 일반적으로 140/90mmHg 미만이며, 당뇨병이 있으면 130/80mmHg 미만을 권고한다.",
            kdca("요약문"),
        ),
        RetrievedChunk(
            "kdca:6855#3", "kdca:6855", 2, 0.77,
            "소금 섭취는 하루 6g 이하로 줄이고, 운동은 하루 30분 이상 주 5일 이상 한다.",
            kdca("생활습관"),
        ),
        RetrievedChunk("kdca:5303#2", "kdca:5303", 3, 0.52, "혈압은 아침과 저녁에 측정한다.", kdca(null, null)),
    )

    /** Test stand-in for M2's S9: phone numbers and "<name> 씨/님". */
    val deidentifier = Deidentifier { text ->
        text.replace(Regex("01[016789]-?\\d{3,4}-?\\d{4}"), "[전화번호]")
            .replace(Regex("[가-힣]{2,4}\\s?(씨|님)"), "[이름]")
    }

    fun relay(server: FakeRelayServer, ids: Iterator<String> = generateSequence(1) { it + 1 }.map { "00000000-0000-4000-8000-${it.toString().padStart(12, '0')}" }.iterator()) =
        RelayClient(RelayConfig("https://relay.test", "install-token-0123456789abcdef"), server, { ids.next() })
}
