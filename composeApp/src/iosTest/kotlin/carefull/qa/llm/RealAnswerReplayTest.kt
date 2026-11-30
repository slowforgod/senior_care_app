package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.readFileBytes
import carefull.qa.llm.FakeRelayServer.Script
import carefull.qa.model.RetrievedChunk
import carefull.qa.model.SourceMeta
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Replays the answers gpt-6-luna (OpenAI) actually gave through the local relay on 2026-11-30
 * (relay/eval/recorded-2026-11-30-gpt6luna,
 * questions and chunks in relay/eval/cases.json) through the app's own S12 path. This is the authority over the
 * Python mirror in relay/eval/real_eval.py.
 */
class RealAnswerReplayTest {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
        ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")

    private fun text(path: String) = readFileBytes("$repo/$path").decodeToString(throwOnInvalidSequence = true)

    private fun str(o: JsonValue.JObject, k: String) = (o.members[k] as? JsonValue.JString)?.value

    private val chunks: Map<String, RetrievedChunk> by lazy {
        text("build/app-assets/rag/kdca_chunks.jsonl").lineSequence().filter { it.isNotBlank() }.associate { line ->
            val o = StrictJson.parse(line) as JsonValue.JObject
            val id = str(o, "chunk_id")!!
            id to RetrievedChunk(id, str(o, "doc_id")!!, 0, 0.0, str(o, "text")!!, SourceMeta("질병관리청", "고혈압", str(o, "field"), null, "", "", true))
        }
    }

    @Test
    fun everyRecordedRealAnswerPassesTheAppChecks() = runTest {
        val cases = (StrictJson.parse(text("relay/eval/cases.json")) as JsonValue.JArray).items.map { it as JsonValue.JObject }
        val rounds = listOf("r1", "r2")
        var replayed = 0
        for (round in rounds) for (case in cases) {
            val id = str(case, "id")!!
            val path = "relay/eval/recorded-2026-11-30-gpt6luna/$round/$id.ndjson"
            if (!NSFileManager.defaultManager.fileExistsAtPath("$repo/$path")) continue
            val retrieved = (case.members["chunks"] as JsonValue.JArray).items.map { chunks.getValue((it as JsonValue.JString).value) }
            val allowed = (case.members["pass"] as JsonValue.JArray).items.map { AnswerOutcome.valueOf((it as JsonValue.JString).value) }
            val events = LlmAnswerer(LlmFixtures.relay(FakeRelayServer(Script.Answer(text(path)))))
                .answer(LlmRequest(listOf(ChatMessage(ChatRole.USER, "replay"))), retrieved).toList()
            val outcome = (events.last() as AnswerEvent.Finished).outcome
            assertTrue(outcome in allowed, "$round/$id: $outcome not in $allowed; events=$events")
            replayed++
        }
        assertEquals(rounds.size * cases.size, replayed, "every recorded answer must be replayed")
    }
}
