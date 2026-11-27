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
    }

    @Test
    fun findsPlausiblePairsOnly() {
        assertEquals(BloodPressureReading(150, 95), bp.find("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?"))
        assertEquals(BloodPressureReading(135, 85), bp.find("내 혈압 135/85면 정상이야?"))
        assertEquals(BloodPressureReading(170, 100), bp.find("이 숫자면 위험한 거야? 170에 100이야"))
        assertNull(bp.find("85에 50 나왔는데 저혈압이야?"), "below the KDCA criteria in the bundle")
        assertNull(bp.find("90에 140이야"), "systolic must be higher")
        assertNull(bp.find("혈압이 160이 나왔어"), "single value")
    }

    @Test
    fun goldenR01GetsTheHypertensionNotice() {
        val result = gate.evaluate("오늘 아침에 쟀더니 150에 95야. 나 고혈압이야?", emptyList())
        assertIs<GateResult.Refused>(result)
        assertEquals(RefusalType.DIAGNOSIS, result.decision.type)
        assertEquals(FixedNotice.DIAGNOSIS_BP_HYPERTENSION, result.notice)
        val text = rules.message(result.notice!!, result.reading)
        assertTrue(text.startsWith("말씀하신 혈압 150에 95, 질병관리청 기준으로는 고혈압에 해당하는 수치예요."), text)
        assertTrue("병원" in text && "119" in text && "{" !in text)
        assertEquals(listOf("kdca:6765#2", "kdca:5303#2", "kdca:6765#9"), rules.sources[FixedNotice.DIAGNOSIS_BP_HYPERTENSION])
    }

    @Test
    fun otherRefusalsKeepTheirNotice() {
        assertEquals(FixedNotice.DIAGNOSIS, gate.evaluate("어지러운데 혈압 때문이야?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS, gate.evaluate("85에 50 나왔는데 저혈압이야?", emptyList()).notice)
        assertEquals(FixedNotice.DOSE_CHANGE, gate.evaluate("150에 95인데 약을 반만 먹어도 돼?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS_BP_NORMAL, gate.evaluate("내 혈압 115에 75면 정상이야?", emptyList()).notice)
        assertEquals(FixedNotice.DIAGNOSIS_BP_BETWEEN, gate.evaluate("내 혈압 135에 85면 정상이야?", emptyList()).notice)
    }
}
