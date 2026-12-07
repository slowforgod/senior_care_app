package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fake relay for POST /v1/checkin/reply (relay/src/checkin.ts): checks each request against the relay's strict body
 * rules (every key required, no other key, UUIDs, slot word, real date, lengths), records it, then sends one
 * `{"delta":<line>}` event per NDJSON line cut into small pieces, then `done`.
 */
class FakeCheckinServer(private val script: Script) : RelayTransport {
    sealed interface Script {
        data class Lines(val lines: List<String>, val sendDone: Boolean = true) : Script
        data class HttpError(val status: Int, val code: String?) : Script
        data object ConnectionFails : Script
    }

    val requests = ArrayList<RelayHttpRequest>()

    override fun postEventStream(request: RelayHttpRequest): Flow<String> = flow {
        assertContract(request)
        requests += request
        val sse = when (script) {
            is Script.Lines -> script.lines.map(::delta) + if (script.sendDone) listOf(event("done" to JsonValue.JBool(true), "usage" to JsonValue.JObject(mapOf("credits" to JsonValue.JNull)))) else emptyList()
            is Script.HttpError -> throw RelayHttpStatusException(script.status, script.code?.let { """{"error":{"code":"$it"}}""" })
            Script.ConnectionFails -> throw IllegalStateException("connection refused")
        }
        sse.joinToString("").chunked(7).forEach { emit(it) }
    }

    private fun delta(line: String) = event("delta" to JsonValue.JString(line + "\n"))

    private fun event(vararg members: Pair<String, JsonValue>) =
        "data: " + StrictJson.write(JsonValue.JObject(linkedMapOf(*members))) + "\n\n"

    private fun assertContract(request: RelayHttpRequest) {
        assertTrue(request.url.startsWith("https://") && request.url.endsWith("/v1/checkin/reply"), "url")
        assertEquals(setOf("Authorization", "Content-Type", "Accept"), request.headers.keys)
        assertTrue(request.headers.getValue("Authorization").startsWith("Bearer "))
        val m = body(request).members
        assertEquals(setOf("request_id", "turn_id", "slot", "local_date", "prompt", "reply"), m.keys, "relay rejects any other key")
        val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        fun str(k: String) = (m.getValue(k) as JsonValue.JString).value
        assertTrue(uuid.matches(str("request_id")), "request_id")
        assertTrue(str("slot") in setOf("morning", "night"), "slot")
        assertTrue(Regex("^20\\d\\d-\\d\\d-\\d\\d$").matches(str("local_date")), "local_date")
        assertTrue(str("prompt").isNotBlank() && str("prompt").length <= 200, "prompt")
        assertTrue(str("reply").isNotBlank() && str("reply").length <= 1_000, "reply")
    }

    companion object {
        fun body(request: RelayHttpRequest) = StrictJson.parse(request.body) as JsonValue.JObject
    }
}
