package carefull.qa.pipeline

import carefull.core.json.JsonValue
import carefull.qa.llm.AnswerOutcome
import carefull.qa.llm.FakeAskServer
import carefull.qa.llm.FakeAskServer.Script
import carefull.qa.llm.LlmFixtures
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.HistoryTurn
import carefull.qa.rules.QaRules
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The default path (2026-12-04): device S4–S5, then POST /v1/ask; only the relay's checked lines are shown. */
class RelayQaPipelineTest {
    private val rules = QaRules.bundled()
    private val notices = PipelineNotices(rules)

    private class Fixture(val pipeline: RelayQaPipeline, val server: FakeAskServer)

    private fun TestScope.fixture(script: Script = Script.Lines(ANSWER), relay: Boolean = true, conditions: List<String> = listOf("hypertension")): Fixture {
        val server = FakeAskServer(script)
        val client = if (relay) LlmFixtures.relay(server) else null
        return Fixture(RelayQaPipeline(rules, client, { conditions }, StandardTestDispatcher(testScheduler)), server)
    }

    private suspend fun Fixture.run(question: String = "혈압 목표는 얼마야?", history: List<HistoryTurn> = emptyList(), followUp: Boolean = false) =
        pipeline.ask(question, history, followUp).toList()

    private fun lines(events: List<PipelineEvent>) = events.filterIsInstance<PipelineEvent.Append>().map { it.line }

    @Test
    fun answerShowsTheRelaysCheckedLinesWithTheirSources() = runTest {
        val f = fixture()
        val history = listOf(HistoryTurn("혈압약 언제 먹어요?", listOf("매일 같은 시간에 드세요.")))
        val events = f.run("혈압 목표는 얼마야?", history)

        assertEquals(PipelineEvent.Checking, events[0])
        assertEquals(PipelineEvent.Retrieving, events[1])
        val retrieved = assertIs<PipelineEvent.Retrieved>(events[2]).chunks
        assertEquals(listOf("kdca:6765#1", "kdca:6855#3", "kdca:5303#2"), retrieved.map { it.chunkId })
        assertEquals("kdca:6765", retrieved[0].docId)
        assertEquals(LlmFixtures.chunks[0].source.title, retrieved[0].source.title)
        assertTrue(retrieved[0].source.noDerivatives)

        val shown = lines(events)
        val sourced = assertIs<PipelineLine.Sourced>(shown[0])
        assertEquals(listOf("kdca:6765#1"), sourced.chunks.map { it.chunkId })
        assertEquals("질병관리청", sourced.chunks.single().source.publisher)
        assertEquals(PipelineLine.General("이건 AI의 일반적인 설명이에요.", preface = true), shown[1])
        assertEquals(PipelineEvent.Finished(AnswerOutcome.COMPLETED), events.last())

        // One request: the confirmed text as is, history, and conditions for retrieval scope only.
        val body = FakeAskServer.body(f.server.requests.single()).members
        assertEquals(JsonValue.JString("혈압 목표는 얼마야?"), body["question"])
        assertEquals(JsonValue.JArray(listOf(JsonValue.JString("hypertension"))), body["conditions"])
        assertEquals(JsonValue.JBool(false), body["symptom_follow_up"])
        val turn = ((body["history"] as JsonValue.JArray).items.single() as JsonValue.JObject).members
        assertEquals(JsonValue.JString("혈압약 언제 먹어요?"), turn["question"])
        assertEquals(JsonValue.JArray(listOf(JsonValue.JString("매일 같은 시간에 드세요."))), turn["answer"])
        assertEquals("https://relay.test/v1/ask", f.server.requests.single().url)
        assertEquals(null, body["turn_id"], "no turn id given: the key is left out (the relay stores nothing)")
    }

    @Test
    fun theTurnIdIsSentSoTheRelayStoresTheTurnUnderTheDevicesId() = runTest {
        val f = fixture()
        val id = "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d"
        f.pipeline.ask("혈압 목표는 얼마야?", emptyList(), false, id).toList()
        val body = FakeAskServer.body(f.server.requests.single()).members
        assertEquals(JsonValue.JString(id), body["turn_id"])
        assertEquals(listOf("request_id", "turn_id", "question", "history", "conditions", "symptom_follow_up"), body.keys.toList())
    }

    @Test
    fun emptyAndEmergencyQuestionsEndOnTheDeviceEvenWithoutARelay() = runTest {
        for (relay in listOf(true, false)) {
            val f = fixture(relay = relay)
            assertEquals(PipelineEvent.Stopped(StopReason.EMPTY, null), f.run("   ").last())
            val stop = assertIs<PipelineEvent.Stopped>(f.run("가슴이 너무 아프고 숨이 안 쉬어져").last())
            assertEquals(StopReason.EMERGENCY, stop.reason)
            assertEquals(notices.of(FixedNotice.EMERGENCY), stop.notice)
            assertEquals(0, f.server.requests.size)
        }
    }

    @Test
    fun crisisWordsEndOnTheDeviceWithTheirOwnNotice() = runTest {
        val cases = mapOf(
            "죽고 싶어요" to FixedNotice.EMERGENCY_SELF_HARM,
            "살고 싶지 않아요" to FixedNotice.EMERGENCY_SELF_HARM,
            "피를 토했어요" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "약을 한 통 다 먹었어요" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
        )
        for (relay in listOf(true, false)) {
            val f = fixture(relay = relay)
            for ((text, notice) in cases) {
                val stop = assertIs<PipelineEvent.Stopped>(f.run(text).last(), text)
                assertEquals(StopReason.EMERGENCY, stop.reason, text)
                assertEquals(notices.of(notice), stop.notice, text)
            }
            assertEquals(0, f.server.requests.size)
        }
    }

    @Test
    fun noRelayIsUnavailableWithoutAnyCall() = runTest {
        val f = fixture(relay = false)
        val events = f.run()
        assertEquals(PipelineLine.Fixed(notices.of(carefull.qa.model.FixedKind.UNAVAILABLE)), lines(events).single())
        assertEquals(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE), events.last())
    }

    @Test
    fun relayGateStopsKeepTheRelaysNotice() = runTest {
        val cases = mapOf(
            """{"t":"stop","reason":"refused","notice":{"code":"dose_change","text":"용량은 의사와 상의하세요.","ids":["kdca:1#1"]}}""" to
                PipelineEvent.Stopped(StopReason.REFUSED, Notice("dose_change", "용량은 의사와 상의하세요.", listOf("kdca:1#1"))),
            """{"t":"stop","reason":"refused","notice":{"code":"diagnosis_symptom","text":"어떤 증상인지 알려 주세요.","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.REFUSED, Notice("diagnosis_symptom", "어떤 증상인지 알려 주세요.", emptyList())),
            """{"t":"stop","reason":"out_of_scope","notice":{"code":"out_of_scope","text":"고혈압만 답해요.","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.OUT_OF_SCOPE, Notice("out_of_scope", "고혈압만 답해요.", emptyList())),
            """{"t":"stop","reason":"emergency","notice":{"code":"emergency","text":"119에 전화하세요.","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.EMERGENCY, Notice("emergency", "119에 전화하세요.", emptyList())),
            // the crisis notices (2026-12-08) are qa-rules codes too, so the relay's text is kept
            """{"t":"stop","reason":"emergency","notice":{"code":"emergency_self_harm","text":"109에 전화해 주세요.","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.EMERGENCY, Notice("emergency_self_harm", "109에 전화해 주세요.", emptyList())),
            """{"t":"stop","reason":"emergency","notice":{"code":"emergency_blood_overdose","text":"119에 전화해 주세요.","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.EMERGENCY, Notice("emergency_blood_overdose", "119에 전화해 주세요.", emptyList())),
            """{"t":"stop","reason":"empty","notice":null}""" to PipelineEvent.Stopped(StopReason.EMPTY, null),
            // a code the app does not know is shown as check_failed
            """{"t":"stop","reason":"refused","notice":{"code":"made_up","text":"아무 말","ids":[]}}""" to
                PipelineEvent.Stopped(StopReason.REFUSED, notices.of(FixedNotice.CHECK_FAILED)),
        )
        for ((line, expected) in cases) {
            val events = fixture(Script.Lines(listOf(line))).run()
            assertEquals(expected, events.last(), line)
            assertTrue(events.none { it is PipelineEvent.Append || it is PipelineEvent.Finished || it is PipelineEvent.Retrieving }, line)
        }
        assertTrue(FixedNotice.entries.any { it.code == "diagnosis_symptom" }, "follow-up marker code")
    }

    @Test
    fun aRefusedStopAfterTheSourcesEndsLikeTheDevicePath() = runTest {
        // The relay's S9 check inside the prompt builder fails after retrieval (QaPipeline: Retrieved, then Stopped).
        val stop = """{"t":"stop","reason":"refused","notice":{"code":"check_failed","text":"확인하지 못했어요.","ids":[]}}"""
        val events = fixture(Script.Lines(listOf(SOURCES, stop))).run()
        assertIs<PipelineEvent.Retrieved>(events[2])
        assertEquals(PipelineEvent.Stopped(StopReason.REFUSED, Notice("check_failed", "확인하지 못했어요.", emptyList())), events.last())
        assertTrue(events.none { it is PipelineEvent.Append || it is PipelineEvent.Finished })
    }

    @Test
    fun symptomFollowUpIsSentAndItsGeneralLinesHaveNoPreface() = runTest {
        val f = fixture()
        val events = f.run("어지럽고 머리가 아파요", followUp = true)
        assertEquals(PipelineLine.General("이건 AI의 일반적인 설명이에요.", preface = false), lines(events)[1])
        assertEquals(JsonValue.JBool(true), FakeAskServer.body(f.server.requests.single()).members["symptom_follow_up"])
    }

    @Test
    fun refusalsNoticesAndMissingEnd() = runTest {
        val refused = fixture(Script.Lines(listOf(SOURCES, """{"t":"refuse","type":"dose_change"}""", END))).run()
        assertEquals(PipelineEvent.ReplaceAll(notices.of(carefull.qa.model.FixedKind.REFUSE_DOSE_CHANGE)), refused[refused.size - 2])
        assertEquals(PipelineEvent.Finished(AnswerOutcome.REFUSED), refused.last())

        val blocked = fixture(Script.Lines(listOf(SOURCES, SOURCED, """{"t":"notice","code":"answer_blocked"}""", END))).run()
        assertEquals(PipelineLine.Fixed(notices.of(carefull.qa.model.FixedKind.ANSWER_BLOCKED)), lines(blocked).last())
        assertIs<PipelineLine.Sourced>(lines(blocked).first(), "earlier sentences stay")
        assertEquals(PipelineEvent.Finished(AnswerOutcome.BLOCKED), blocked.last())

        val incomplete = fixture(Script.Lines(listOf(SOURCES, SOURCED, """{"t":"notice","code":"answer_incomplete"}""", END))).run()
        assertEquals(PipelineEvent.Finished(AnswerOutcome.INCOMPLETE), incomplete.last())

        val noEnd = fixture(Script.Lines(listOf(SOURCES, SOURCED))).run()
        assertEquals(PipelineLine.Fixed(notices.of(carefull.qa.model.FixedKind.ANSWER_INCOMPLETE)), lines(noEnd).last())
        assertEquals(PipelineEvent.Finished(AnswerOutcome.INCOMPLETE), noEnd.last())
    }

    @Test
    fun unexpectedLinesAreBlocked() = runTest {
        val cases = listOf(
            listOf(SOURCED, END), // an answer line before the sources
            listOf(SOURCES, """{"t":"sourced","ids":["kdca:9999#1"],"text":"출처에 없는 번호"}""", END),
            listOf(SOURCES, """{"t":"sourced","ids":["kdca:6765#1"],"text":"x","extra":1}""", END),
            listOf(SOURCES, SOURCES, END),
            listOf(SOURCES, """{"t":"stop","reason":"empty","notice":null}"""),
            listOf(SOURCES, END), // no sentence is not an answer
        )
        for (script in cases) {
            val events = fixture(Script.Lines(script)).run()
            assertEquals(PipelineLine.Fixed(notices.of(carefull.qa.model.FixedKind.ANSWER_BLOCKED)), lines(events).last(), script.toString())
            assertEquals(PipelineEvent.Finished(AnswerOutcome.BLOCKED), events.last(), script.toString())
            assertTrue(lines(events).none { it is PipelineLine.Sourced && it.text == "출처에 없는 번호" })
        }
    }

    @Test
    fun relayFailuresAreUnavailable() = runTest {
        val scripts = listOf(
            Script.HttpError(429, "rate_limited"),
            Script.HttpError(503, "upstream_error"),
            Script.ConnectionFails,
            Script.Error(listOf(SOURCES), "upstream_error"),
            Script.Lines(listOf(SOURCES, SOURCED), sendDone = false),
        )
        for (script in scripts) {
            val events = fixture(script).run()
            assertEquals(PipelineLine.Fixed(notices.of(carefull.qa.model.FixedKind.UNAVAILABLE)), lines(events).last(), script.toString())
            assertEquals(PipelineEvent.Finished(AnswerOutcome.UNAVAILABLE), events.last(), script.toString())
        }
    }

    private companion object {
        val SOURCES = """{"t":"sources","chunks":[""" + LlmFixtures.chunks.joinToString(",") { c ->
            val s = c.source
            fun q(v: String?) = if (v == null) "null" else "\"$v\""
            """{"id":"${c.chunkId}","publisher":"${s.publisher}","title":"${s.title}","section":${q(s.field)},"updated":${q(s.updated)},"url":null,"license":"${s.license}"}"""
        } + "]}"
        const val SOURCED = """{"t":"sourced","ids":["kdca:6765#1"],"text":"질병관리청 자료를 보면, 목표 혈압은 140에 90 아래예요."}"""
        const val END = """{"t":"end"}"""
        val ANSWER = listOf(SOURCES, SOURCED, """{"t":"general","text":"이건 AI의 일반적인 설명이에요."}""", END)
    }
}
