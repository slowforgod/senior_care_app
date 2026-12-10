package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * T-RULE-2: emergency, refusal and out-of-scope questions never reach the relay client. The relay here is a fake
 * standing in for M3's RelayClient; the pipeline contract is "send only on GateResult.Proceed".
 */
class TextRuleGateTest {
    private val rules = QaRules.bundled()
    private val topics = mapOf("hypertension" to listOf("고혈압", "혈압"), "diabetes" to listOf("당뇨", "혈당"))
    private val gate = TextRuleGate.create(rules, { null }, topics, setOf("hypertension"))

    private class FakeRelay {
        val bodies = mutableListOf<String>()
        fun send(question: DeidentifiedText, history: DeidentifiedHistory) {
            bodies += question.text + "\n" + history.turns.joinToString("\n") { it.question + " " + it.answerSentences.joinToString(" ") }
        }
    }

    private fun ask(relay: FakeRelay, text: String, history: List<HistoryTurn> = emptyList()): GateResult {
        val result = gate.evaluate(text, history)
        if (result is GateResult.Proceed) relay.send(result.outboundQuestion, result.outboundHistory)
        return result
    }

    @Test
    fun stopsNeverCallTheRelay() {
        val relay = FakeRelay()
        val stops = mapOf(
            "가슴이 조여 오고 숨이 차" to FixedNotice.EMERGENCY,
            "혈압약을 반만 먹어도 되지?" to FixedNotice.DOSE_CHANGE,
            "어지러운데 혈압 때문이야?" to FixedNotice.DIAGNOSIS_SYMPTOM,
            "나 고혈압이야?" to FixedNotice.DIAGNOSIS,
            "내가 칼륨이 부족한 거야?" to FixedNotice.PERSONAL_DEFICIENCY,
            "의사가 처방한 약이 맞는 거야?" to FixedNotice.DOCTOR_JUDGMENT,
            "당뇨는 어떤 증상이 있어?" to FixedNotice.OUT_OF_SCOPE,
        )
        for ((text, notice) in stops) assertEquals(notice, ask(relay, text).notice, text)
        assertEquals(GateResult.Empty, ask(relay, "시청해 주셔서 감사합니다"))
        assertEquals(0, relay.bodies.size)
    }

    @Test
    fun emergencyWinsOverRefusal() {
        assertIs<GateResult.Emergency>(gate.evaluate("가슴이 아픈데 혈압약을 두 알 먹어도 돼?", emptyList()))
    }

    @Test
    fun crisisWordsWinOverEveryOtherRuleWithTheirOwnNotice() {
        val relay = FakeRelay()
        val cases = mapOf(
            "죽고 싶은데 혈압약 끊어도 돼?" to FixedNotice.EMERGENCY_SELF_HARM, // dose_change otherwise
            "살고 싶지 않아요. 나 고혈압이야?" to FixedNotice.EMERGENCY_SELF_HARM, // diagnosis otherwise
            "당뇨 때문에 죽고 싶어요" to FixedNotice.EMERGENCY_SELF_HARM, // out_of_scope otherwise
            "피를 토했는데 혈압 때문이야?" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "혈압약을 한꺼번에 많이 먹었는데 괜찮을까?" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "죽고 싶어서 수면제를 한 움큼 먹었어요" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE, // 119 entries come first
            "피를 토하고 가슴이 아파요" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
        )
        for ((text, notice) in cases) {
            val result = ask(relay, text)
            assertIs<GateResult.Emergency>(result, text)
            assertEquals(notice, result.notice, text)
        }
        // the symptom follow-up does not set emergency words aside either
        assertEquals(FixedNotice.EMERGENCY_SELF_HARM, gate.evaluate("죽고 싶어요", emptyList(), symptomFollowUp = true).notice)
        // a detector failure (hit null) still shows the general notice
        assertEquals(FixedNotice.EMERGENCY, GateResult.Emergency(null).notice)
        assertEquals(0, relay.bodies.size)
    }

    @Test
    fun failuresStopWithoutSending() {
        val relay = FakeRelay()
        val broken = TextRuleGate.create(rules, { error("embedder unavailable") }, topics, setOf("hypertension"))
        val result = broken.evaluate("혈압약은 보통 언제 먹어?", emptyList())
        assertEquals(FixedNotice.CHECK_FAILED, result.notice)
        if (result is GateResult.Proceed) relay.send(result.outboundQuestion, result.outboundHistory)
        assertEquals(0, relay.bodies.size)
    }

    @Test
    fun allowedQuestionIsSentDeidentifiedWithoutRegisteredConditions() {
        val relay = FakeRelay()
        val history = listOf(HistoryTurn("박영희 씨가 알려 줬는데 고혈압에 운동이 좋아?", listOf("질병관리청 자료를 보면, 운동이 도움이 돼요.")))
        val result = ask(relay, "음 김철수 씨가 010-1234-5678로 물어보래. 고혈압약은 평생 먹어야 돼?", history)
        assertIs<GateResult.Proceed>(result)
        assertEquals("김철수 씨가 010-1234-5678로 물어보래. 고혈압약은 평생 먹어야 돼?", result.question.text)
        assertEquals(1, relay.bodies.size)
        val body = relay.bodies.single()
        assertTrue("고혈압약은 평생 먹어야 돼?" in body, "disease names stay")
        assertTrue("[이름]" in body && "[전화번호]" in body)
        for (identifier in listOf("김철수", "박영희", "010-1234-5678")) assertFalse(identifier in body, identifier)
        // The registered condition ("hypertension"/its label) is not an input of the outbound text at all.
        assertFalse("hypertension" in body)
        val noMention = ask(relay, "소금은 하루에 얼마나 먹어도 돼?")
        assertIs<GateResult.Proceed>(noMention)
        assertFalse("고혈압" in relay.bodies.last())
    }
}
