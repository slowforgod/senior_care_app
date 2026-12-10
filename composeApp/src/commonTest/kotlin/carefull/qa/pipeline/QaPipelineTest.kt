package carefull.qa.pipeline

import carefull.qa.llm.AnswerOutcome
import carefull.qa.llm.FakeRelayServer
import carefull.qa.llm.FakeRelayServer.Script
import carefull.qa.llm.LlmAnswerer
import carefull.qa.llm.LlmFixtures
import carefull.qa.llm.PromptBuilder
import carefull.qa.rules.Deidentifier
import carefull.qa.rules.HistoryTurn
import carefull.qa.rules.QaRules
import carefull.qa.rules.TextRuleGate
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Whole S4–S12 path with M2's bundled rules, a fake retriever and the fake relay (T-RULE-2, T-LLM-1). */
class QaPipelineTest {
    private val rules = QaRules.bundled()
    private val topics = mapOf(
        "hypertension" to listOf("고혈압", "혈압"),
        "diabetes" to listOf("당뇨", "혈당", "당화혈색소", "인슐린"),
    )

    private class Fixture(val pipeline: QaPipeline, val server: FakeRelayServer, val searches: MutableList<Pair<String, Collection<String>>>)

    private fun fixture(
        script: Script = Script.Answer(ANSWER),
        conditions: Collection<String> = listOf("hypertension", "unknown_code"),
        retrieveFails: Boolean = false,
        sentences: Int = 4,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): Fixture {
        val server = FakeRelayServer(script)
        val searches = mutableListOf<Pair<String, Collection<String>>>()
        val deidentifier = Deidentifier(rules.deidentify)
        val pipeline = QaPipeline(
            rules = rules,
            gate = TextRuleGate.create(rules, { null }, topics, setOf("hypertension")),
            retriever = { q, c -> searches += q to c; if (retrieveFails) error("model failed") else LlmFixtures.chunks },
            prompts = PromptBuilder({ deidentifier.deidentify(it).text }),
            answerer = LlmAnswerer(LlmFixtures.relay(server), maxSentences = sentences),
            userConditions = { conditions },
            knownConditions = topics.keys,
            work = dispatcher,
        )
        return Fixture(pipeline, server, searches)
    }

    @Test
    fun answerablePassesEveryStageAndKeepsConditionsOnDevice() = runTest {
        val f = fixture(dispatcher = StandardTestDispatcher(testScheduler))
        val history = listOf(HistoryTurn("김철수 씨가 혈압약 먹어요", listOf("질병관리청 자료를 보면, 약은 정해진 시간에 드세요.")))
        val events = f.pipeline.ask("혈압 목표는 얼마야? 010-1234-5678로 연락줘", history).toList()

        assertEquals(PipelineEvent.Checking, events.first())
        assertTrue(PipelineEvent.Retrieving in events)
        val lines = events.filterIsInstance<PipelineEvent.Append>().map { it.line }
        assertIs<PipelineLine.Sourced>(lines[0]).also { assertEquals(listOf("kdca:6765#1"), it.chunks.map { c -> c.chunkId }) }
        assertIs<PipelineLine.General>(lines[1])
        assertEquals(PipelineEvent.Finished(AnswerOutcome.COMPLETED), events.last())

        // S8 got the registered (known) conditions; they never reach the relay (T-LLM-1).
        assertEquals(listOf("hypertension"), f.searches.single().second.toList())
        val body = f.server.requests.single().body
        assertFalse("hypertension" in body || "고혈압 사용자" in body)
        assertFalse("010-1234-5678" in body, "phone number de-identified")
        assertFalse("김철수" in body, "name de-identified")
        assertTrue("혈압 목표" in body, "disease words stay")
    }

    /** T-RULE-2: refusal, emergency and out-of-scope questions never call the relay or the retriever. */
    @Test
    fun stopsBeforeAnyExternalCall() = runTest {
        val cases = mapOf(
            "오늘 150에 95야. 나 고혈압이야?" to StopReason.REFUSED,
            "혈압약 반으로 줄여도 돼?" to StopReason.REFUSED,
            "가슴이 너무 아프고 숨이 안 쉬어져" to StopReason.EMERGENCY,
            "당뇨에 좋은 음식 알려줘" to StopReason.OUT_OF_SCOPE,
        )
        for ((question, reason) in cases) {
            val f = fixture(dispatcher = StandardTestDispatcher(testScheduler))
            val events = f.pipeline.ask(question, emptyList()).toList()
            val stop = assertIs<PipelineEvent.Stopped>(events.last(), question)
            assertEquals(reason, stop.reason, question)
            assertTrue(stop.notice!!.text.isNotBlank())
            assertEquals(0, f.server.requests.size, question)
            assertEquals(0, f.searches.size, question)
        }
        val f = fixture(dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(PipelineEvent.Stopped(StopReason.EMPTY, null), f.pipeline.ask("   ", emptyList()).toList().last())
    }

    @Test
    fun bloodPressureNoticeCarriesTheReading() = runTest {
        val f = fixture(dispatcher = StandardTestDispatcher(testScheduler))
        val stop = f.pipeline.ask("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", emptyList()).toList().last() as PipelineEvent.Stopped
        assertTrue(stop.notice!!.code.startsWith("diagnosis"))
        assertTrue("150" in stop.notice!!.text || stop.notice!!.code == "diagnosis")
    }

    @Test
    fun retrievalFailureIsUnavailableWithoutRelayCall() = runTest {
        val f = fixture(retrieveFails = true, dispatcher = StandardTestDispatcher(testScheduler))
        val events = f.pipeline.ask("혈압 목표는 얼마야?", emptyList()).toList()
        assertEquals(PipelineLine.Fixed(f.pipeline.notice(carefull.qa.model.FixedKind.UNAVAILABLE)), (events[events.size - 2] as PipelineEvent.Append).line)
        assertEquals(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE), events.last())
        assertEquals(0, f.server.requests.size)
    }

    @Test
    fun relayFailureAndRefusalMapToNotices() = runTest {
        val down = fixture(Script.ConnectionFails, dispatcher = StandardTestDispatcher(testScheduler))
        val e1 = down.pipeline.ask("혈압 목표는 얼마야?", emptyList()).toList()
        assertEquals("unavailable", ((e1[e1.size - 2] as PipelineEvent.Append).line as PipelineLine.Fixed).notice.code)

        val refused = fixture(Script.Answer("{\"t\":\"refuse\",\"type\":\"dose_change\"}\n"), dispatcher = StandardTestDispatcher(testScheduler))
        val e2 = refused.pipeline.ask("혈압 목표는 얼마야?", emptyList()).toList()
        val replace = e2.filterIsInstance<PipelineEvent.ReplaceAll>().single()
        assertEquals("dose_change", replace.notice.code)
        assertEquals(rules.message(carefull.qa.rules.FixedNotice.DOSE_CHANGE), replace.notice.text)
    }

    /** 2026-11-27 현: the app shows only the first sentence (QaPipelineFactory.ANSWER_SENTENCES). */
    @Test
    fun appShowsOnlyTheFirstSentence() = runTest {
        val f = fixture(sentences = QaPipelineFactory.ANSWER_SENTENCES, dispatcher = StandardTestDispatcher(testScheduler))
        val events = f.pipeline.ask("혈압 목표는 얼마야?", emptyList()).toList()
        val lines = events.filterIsInstance<PipelineEvent.Append>().map { it.line }
        assertEquals(1, lines.size)
        assertIs<PipelineLine.Sourced>(lines.single())
        assertEquals(PipelineEvent.Finished(AnswerOutcome.TRUNCATED), events.last())
    }

    @Test
    fun everyNoticeCodeHasText() {
        val f = fixture(dispatcher = kotlinx.coroutines.Dispatchers.Unconfined)
        for (kind in carefull.qa.model.FixedKind.entries) {
            val n = f.pipeline.notice(kind)
            assertTrue(n.text.isNotBlank(), kind.name)
            assertEquals(n.text, f.pipeline.noticeText(n.code))
        }
    }

    private companion object {
        val ANSWER = """
            {"t":"sourced","ids":["kdca:6765#1"],"text":"질병관리청 자료를 보면, 대부분은 혈압을 140에 90 아래로 맞추는 걸 목표로 해요."}
            {"t":"general","text":"이건 AI의 일반적인 설명인데요, 목표는 사람마다 다르니 다음 진료 때 꼭 확인해 보세요."}
            {"t":"end"}
        """.trimIndent() + "\n"
    }
}
