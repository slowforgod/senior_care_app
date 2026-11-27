package carefull.qa.llm

import carefull.qa.llm.FakeRelayServer.Script
import carefull.qa.model.AnswerSegment
import carefull.qa.model.FixedKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** T-OUT-1..4 through the streaming path (fake relay -> parser -> checker). */
class LlmAnswererTest {
    private val request = LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, "s"), ChatMessage(ChatRole.USER, "질문")))

    private suspend fun run(script: Script): List<AnswerEvent> =
        LlmAnswerer(LlmFixtures.relay(FakeRelayServer(script))).answer(request, LlmFixtures.chunks).toList()

    private fun lines(vararg l: String) = l.joinToString("\n") + "\n"

    private val first = """{"t":"sourced","ids":["kdca:6765#1"],"text":"질병관리청 자료를 보면, 대부분은 140에 90 아래가 목표예요."}"""
    private val firstSegment = AnswerSegment.Sourced("질병관리청 자료를 보면, 대부분은 140에 90 아래가 목표예요.", listOf("kdca:6765#1"))

    @Test
    fun completedAnswer() = runTest {
        val events = run(Script.Answer(lines(first, """{"t":"general","text":"이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요."}""", """{"t":"end"}""")))
        assertEquals(
            listOf(
                AnswerEvent.Append(firstSegment),
                AnswerEvent.Append(AnswerSegment.General("이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요.")),
                AnswerEvent.Finished(AnswerOutcome.COMPLETED),
            ),
            events,
        )
    }

    @Test
    fun tOut1_demoteBlockAndTruncateInStream() = runTest {
        val demoted = run(Script.Answer(lines("""{"t":"sourced","ids":["kdca:1#1"],"text":"자주 재 보세요."}""", """{"t":"end"}""")))
        assertEquals(AnswerEvent.Append(AnswerSegment.General("자주 재 보세요.")), demoted.first())

        val wrongNumber = run(Script.Answer(lines(first, """{"t":"sourced","ids":["kdca:6765#1"],"text":"하루 10g까지 괜찮아요."}""", """{"t":"end"}""")))
        assertEquals(
            listOf(AnswerEvent.Append(firstSegment), AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)), AnswerEvent.Finished(AnswerOutcome.BLOCKED)),
            wrongNumber,
        )

        val five = run(Script.Answer(lines(*Array(5) { """{"t":"general","text":"문장 $it."}""" }, """{"t":"end"}""")))
        assertEquals(4, five.count { it is AnswerEvent.Append })
        assertEquals(AnswerEvent.Finished(AnswerOutcome.TRUNCATED), five.last())
    }

    @Test
    fun tOut2_violationStopsButEarlierSegmentsStay() = runTest {
        for (bad in listOf("합병증 예방에 좋아요.", "약은 반 알만 드셔도 돼요.", "양파를 먹으면 혈압이 내려가요.")) {
            val events = run(Script.Answer(lines(first, """{"t":"general","text":"$bad"}""", """{"t":"general","text":"뒤 문장."}""", """{"t":"end"}""")))
            assertEquals(
                listOf(AnswerEvent.Append(firstSegment), AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)), AnswerEvent.Finished(AnswerOutcome.BLOCKED)),
                events,
                bad,
            )
        }
    }

    @Test
    fun tOut3_brokenJsonLineFailsClosed() = runTest {
        val events = run(Script.Answer(lines(first, """{"t":"general","text":"따옴표 안 닫힘}""", """{"t":"end"}""")))
        assertEquals(
            listOf(AnswerEvent.Append(firstSegment), AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)), AnswerEvent.Finished(AnswerOutcome.BLOCKED)),
            events,
        )
    }

    @Test
    fun tOut3_streamWithoutEndIsIncomplete() = runTest {
        // relay says done, but the model never wrote its end line; the unterminated last line is dropped
        val events = run(Script.Answer(lines(first) + """{"t":"general","text":"끊긴"""))
        assertEquals(
            listOf(AnswerEvent.Append(firstSegment), AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_INCOMPLETE)), AnswerEvent.Finished(AnswerOutcome.INCOMPLETE)),
            events,
        )
    }

    @Test
    fun tOut3_timeoutAndRelayErrorsFailClosed() = runTest {
        for (script in listOf(Script.Hang(), Script.Hang(listOf(first + "\n", "{\"t\":")), Script.ConnectionFails, Script.HttpError(429, "rate_limited"), Script.Answer(lines(first), sendDone = false))) {
            val events = run(script)
            assertEquals(AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.UNAVAILABLE)), events[events.size - 2], script.toString())
            assertEquals(AnswerEvent.Finished(AnswerOutcome.UNAVAILABLE), events.last(), script.toString())
        }
    }

    @Test
    fun tOut3_endWithNoSentenceIsBlocked() = runTest {
        assertEquals(
            listOf(AnswerEvent.Append(AnswerSegment.Fixed(FixedKind.ANSWER_BLOCKED)), AnswerEvent.Finished(AnswerOutcome.BLOCKED)),
            run(Script.Answer(lines("""{"t":"end"}"""))),
        )
    }

    @Test
    fun tOut4_refuseReplacesEverythingShown() = runTest {
        val events = run(Script.Answer(lines(first, """{"t":"refuse","type":"dose_change"}""", """{"t":"end"}""")))
        assertEquals(
            listOf(
                AnswerEvent.Append(firstSegment),
                AnswerEvent.ReplaceAll(AnswerSegment.Fixed(FixedKind.REFUSE_DOSE_CHANGE)),
                AnswerEvent.Finished(AnswerOutcome.REFUSED),
            ),
            events,
        )
    }
}
