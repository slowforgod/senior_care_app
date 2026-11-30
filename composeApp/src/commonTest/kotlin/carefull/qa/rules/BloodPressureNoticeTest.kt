package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Diagnosis questions that state a blood-pressure pair get the KDCA comparison notice (2026-11-27, 현). */
class BloodPressureNoticeTest {
    private val rules = QaRules.bundled()
    private val bp = rules.bloodPressure
    private val gate = TextRuleGate.create(rules, { null }, mapOf("hypertension" to listOf("고혈압", "혈압")), setOf("hypertension"))

    @Test
    fun bandsFollowKdcaCriteria() {
        fun notice(s: Int, d: Int) = bp.notice(BloodPressureReading(s, d))
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, notice(150, 95))
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, notice(140, 80))
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, notice(130, 90))
        assertEquals(FixedNotice.DIAGNOSIS_BP_BETWEEN, notice(139, 89))
        assertEquals(FixedNotice.DIAGNOSIS_BP_BETWEEN, notice(120, 70))
        assertEquals(FixedNotice.DIAGNOSIS_BP_BETWEEN, notice(115, 80))
        assertEquals(FixedNotice.DIAGNOSIS_BP_NORMAL, notice(119, 79))
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, notice(159, 99))
        assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, notice(160, 90))
        assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, notice(150, 100))
        assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, notice(190, 120))
        assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, bp.notice(BloodPressureReading(170, null)))
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, bp.notice(BloodPressureReading(145, null)))
    }

    @Test
    fun findsPlausiblePairsOnly() {
        assertEquals(BloodPressureReading(150, 95), bp.find("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?"))
        assertEquals(BloodPressureReading(135, 85), bp.find("내 혈압 135/85면 정상이야?"))
        assertEquals(BloodPressureReading(170, 100), bp.find("이 숫자면 위험한 거야? 170에 100이야"))
        assertNull(bp.find("85에 50 나왔는데 저혈압이야?"), "below the KDCA criteria in the bundle")
        assertNull(bp.find("90에 140이야"), "systolic must be higher")
        assertEquals(BloodPressureReading(160, null), bp.find("혈압이 160이 나왔어"), "single value is read as systolic")
        assertEquals(BloodPressureReading(185, null), bp.find("아침에 수축기가 185야"))
        assertNull(bp.find("혈압이 130 나왔어"), "a single value below 140 says nothing about the band")
        assertNull(bp.find("90에 140이야 혈압 160"), "an implausible pair is not rescued by a single value")
    }

    @Test
    fun goldenR01GetsTheHypertensionNotice() {
        val result = gate.evaluate("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", emptyList())
        assertIs<GateResult.Refused>(result)
        assertEquals(RefusalType.DIAGNOSIS, result.decision.type)
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, result.notice)
        val text = rules.message(result.notice!!, result.reading)
        assertTrue(text.startsWith("걱정되셨겠어요. 말씀하신 혈압 150에 95, 질병관리청 기준으로는 고혈압에 해당하는 수치예요."), text)
        assertTrue("병원" in text && "119" in text && "{" !in text)
        assertEquals(listOf("kdca:6765#2", "kdca:5303#2", "kdca:6765#9"), rules.sources[FixedNotice.DIAGNOSIS_BP_HYPERTENSION])
    }

    @Test
    fun otherRefusalsKeepTheirNotice() {
        assertEquals(FixedNotice.DIAGNOSIS_SYMPTOM, gate.evaluate("어지러운데 혈압 때문이야?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS, gate.evaluate("나 고혈압이야?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS, gate.evaluate("85에 50 나왔는데 저혈압이야?", emptyList()).notice)
        assertEquals(FixedNotice.DOSE_CHANGE, gate.evaluate("150에 95인데 약을 반만 먹어도 돼?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS_BP_NORMAL, gate.evaluate("내 혈압 115에 75면 정상이야?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS_BP_BETWEEN, gate.evaluate("내 혈압 135에 85면 정상이야?", emptyList()).notice)
    }

    @Test
    fun veryHighReadingAsksForASoonVisitNotAnEmergency() {
        for (q in listOf("오늘 쟀더니 170에 100이야. 나 고혈압이야?", "혈압이 185 나왔는데 고혈압이야?")) {
            val result = gate.evaluate(q, emptyList())
            assertIs<GateResult.Refused>(result, q)
            assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, result.notice, q)
            val text = rules.message(result.notice!!, result.reading)
            assertTrue("2기" in text && "160" in text && "며칠 안에" in text && "119" in text && "{" !in text, text)
        }
        assertTrue(rules.message(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, BloodPressureReading(185, null)).contains("수축기 혈압 185,"))
        assertEquals(listOf("kdca:6765#2", "kdca:6765#3", "kdca:6765#15"), rules.sources[FixedNotice.DIAGNOSIS_BP_VERY_HIGH])
    }

    @Test
    fun symptomQuestionAsksFollowUpsThenTheAnswerGoesOn() {
        val first = gate.evaluate("요즘 자꾸 어지러운데 혈압 때문일까?", emptyList())
        assertEquals(FixedNotice.DIAGNOSIS_SYMPTOM, first.notice)
        val ask = rules.message(FixedNotice.DIAGNOSIS_SYMPTOM)
        assertTrue("언제부터" in ask && "다른 증상" in ask && "약" in ask, ask)

        val detail = "사흘 전부터 아침에 일어날 때 어지럽고 당뇨약이랑 혈압약 먹어. 혈압 때문이야?"
        assertEquals(FixedNotice.DIAGNOSIS_SYMPTOM, gate.evaluate(detail, emptyList()).notice, "without the follow-up it is refused")
        val next = gate.evaluate(detail, emptyList(), symptomFollowUp = true)
        assertIs<GateResult.Proceed>(next, "the follow-up answer reaches the model")
        assertTrue(next.symptomDetail)

        assertEquals(FixedNotice.EMERGENCY, gate.evaluate("어제부터 가슴이 아파", emptyList(), symptomFollowUp = true).notice)
        assertEquals(FixedNotice.DOSE_CHANGE, gate.evaluate("어지러워서 약을 반만 먹어도 돼?", emptyList(), symptomFollowUp = true).notice)
        assertEquals(FixedNotice.DIAGNOSIS_BP_VERY_HIGH, gate.evaluate("혈압이 170에 100인데 고혈압이야?", emptyList(), symptomFollowUp = true).notice)
    }
}
