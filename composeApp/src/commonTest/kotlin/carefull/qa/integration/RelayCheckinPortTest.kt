package carefull.qa.integration

import carefull.qa.rules.EmergencyCases
import carefull.qa.rules.FixedNotice
import carefull.qa.rules.QaRules
import carefull.qa.ui.AnswerLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The check-in reply's on-device emergency words (plan §11): the same detector and notices as `/v1/ask`, offline too. */
class RelayCheckinPortTest {
    private val rules = QaRules.bundled()
    private val port = RelayCheckinPort(rules, client = null, store = null)

    private fun notice(n: FixedNotice) = AnswerLine.Notice(n.code, rules.message(n))

    @Test
    fun crisisRepliesGetTheirNoticeBeforeAnyRelayCall() {
        val expected = mapOf(
            "self_harm" to notice(FixedNotice.EMERGENCY_SELF_HARM),
            "vomiting_blood" to notice(FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
            "coughing_blood" to notice(FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
            "bloody_stool" to notice(FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
            "poison_ingestion" to notice(FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
            "overdose" to notice(FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
        )
        for ((text, id) in EmergencyCases.POSITIVE) assertEquals(expected.getValue(id), port.emergencyNotice(text), text)
        assertEquals(notice(FixedNotice.EMERGENCY), port.emergencyNotice("가슴이 쥐어짜요"))
    }

    @Test
    fun everydayRepliesAreNotEmergencies() {
        for (text in EmergencyCases.NEGATIVE) assertNull(port.emergencyNotice(text), text)
        assertNull(port.emergencyNotice("잘 잤어요"))
        assertNull(port.emergencyNotice("   "))
    }
}
