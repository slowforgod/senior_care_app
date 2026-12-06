package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fake relay for POST /v1/ask (relay/src/ask.ts): checks each request against the relay's strict body rules, records
 * it, then sends one `{"delta":<line>}` event per NDJSON line (as the relay does), cut into small transport pieces.
 */
class FakeAskServer(private val script: Script) : RelayTransport {
    sealed interface Script {
        data class Lines(val lines: List<String>, val sendDone: Boolean = true) : Script
        data class Error(val afterLines: List<String>, val code: String) : Script
        data class HttpError(val status: Int, val code: String?) : Script
        data object ConnectionFails : Script
    }

    val requests = ArrayList<RelayHttpRequest>()

    override fun postEventStream(request: RelayHttpRequest): Flow<String> = flow {
        assertContract(request)
        requests += request
        val sse = when (script) {
            is Script.Lines -> script.lines.map(::delta) + if (script.sendDone) listOf(event("done" to JsonValue.JBool(true), "usage" to usage())) else emptyList()
            is Script.Error -> script.afterLines.map(::delta) + event("error" to JsonValue.JObject(mapOf("code" to JsonValue.JString(script.code))))
            is Script.HttpError -> throw RelayHttpStatusException(script.status, script.code?.let { """{"error":{"code":"$it"}}""" })
            Script.ConnectionFails -> throw IllegalStateException("connection refused")
        }
        sse.joinToString("").chunked(7).forEach { emit(it) }
    }

    private fun delta(line: String) = event("delta" to JsonValue.JString(line + "\n"))

    private fun usage() = JsonValue.JObject(mapOf("credits" to JsonValue.JNull))

    private fun event(vararg members: Pair<String, JsonValue>) =
        "data: " + StrictJson.write(JsonValue.JObject(linkedMapOf(*members))) + "\n\n"

    private fun assertContract(request: RelayHttpRequest) {
        assertTrue(request.url.startsWith("https://") && request.url.endsWith("/v1/ask"), "url")
        assertEquals(setOf("Authorization", "Content-Type", "Accept"), request.headers.keys)
        assertTrue(request.headers.getValue("Authorization").startsWith("Bearer "))
        val m = body(request).members
        // turn_id is optional (cloud-history: the relay stores the answered turn under it for a signed-in user)
        assertEquals(setOf("request_id", "question", "history", "conditions", "symptom_follow_up"), m.keys - "turn_id", "relay rejects any other key")
        (m["turn_id"] as? JsonValue.JString)?.let {
            assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches(it.value), "turn_id")
        }
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches((m["request_id"] as JsonValue.JString).value))
        val question = (m["question"] as JsonValue.JString).value
        assertTrue(question.isNotEmpty() && question.length <= 1_000)
        val history = (m["history"] as JsonValue.JArray).items
        assertTrue(history.size <= 4)
        for (t in history) assertEquals(setOf("question", "answer"), (t as JsonValue.JObject).members.keys)
        assertTrue((m["conditions"] as JsonValue.JArray).items.size <= 10)
        assertTrue(m["symptom_follow_up"] is JsonValue.JBool)
    }

    companion object {
        fun body(request: RelayHttpRequest) = StrictJson.parse(request.body) as JsonValue.JObject
    }
}
