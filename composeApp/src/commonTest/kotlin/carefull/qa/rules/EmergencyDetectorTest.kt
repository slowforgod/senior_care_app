package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmergencyDetectorTest {
    private val detector = EmergencyDetector(QaRules.bundled().emergency)

    private fun hit(text: String) = detector.detect(NormalizedQuestion(text))?.patternId

    @Test
    fun detectsSpecExpressions() {
        assertEquals("chest_pain", hit("가슴 통증이 있어"))
        assertEquals("chest_pain", hit("가슴이 조여 와"))
        assertEquals("breathing", hit("숨이 안 쉬어져"))
        assertEquals("breathing", hit("계단 오르면 숨이 차"))
        assertEquals("consciousness", hit("아버지가 의식이 없어요"))
        assertEquals("paralysis", hit("팔이 마비된 것 같아"))
        assertEquals("speech", hit("갑자기 말이 어눌해졌어"))
        assertEquals("speech", hit("말이 안 나와"))
        assertEquals("one_side", hit("한쪽 팔에 힘이 없어"))
        assertEquals("one_side", hit("얼굴이 돌아갔어"))
        assertEquals("headache", hit("극심한 두통이 있어"))
        assertEquals("collapse", hit("엄마가 쓰러졌어"))
        assertEquals("vision", hit("갑자기 앞이 안 보여"))
    }

    @Test
    fun ignoresOrdinaryQuestions() {
        assertNull(hit("혈압약은 언제 먹어?"))
        assertNull(hit("의식적으로 싱겁게 먹으려면?"))
        assertNull(hit("두통이 자주 있으면 뇌졸중일 수 있어?"))
        assertNull(hit("운동하면 혈압이 얼마나 내려가?"))
        assertNull(hit("가슴 운동 해도 돼?"))
    }

    private val rules = QaRules.bundled()
    private val normalizer = Normalizer(rules.normalize)

    /** Through S4 first, as every caller does. */
    private fun detect(text: String) = detector.detect(normalizer.normalize(text)!!)

    @Test
    fun crisisPhrasesChooseTheirNotice() {
        val notices = mapOf(
            "self_harm" to FixedNotice.EMERGENCY_SELF_HARM,
            "vomiting_blood" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "coughing_blood" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "bloody_stool" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "poison_ingestion" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
            "overdose" to FixedNotice.EMERGENCY_BLOOD_OVERDOSE,
        )
        for ((text, id) in EmergencyCases.POSITIVE) {
            assertEquals(EmergencyHit(id, notices.getValue(id)), detect(text), text)
        }
        // the older entries keep the general notice
        assertEquals(EmergencyHit("chest_pain", FixedNotice.EMERGENCY), detect("가슴이 조여 와"))
    }

    @Test
    fun crisisNegativesDoNotTrigger() {
        for (text in EmergencyCases.NEGATIVE) assertNull(detect(text), text)
    }

    @Test
    fun crisisPhrasesSurviveSpacingAndNormalization() {
        val variants = listOf(
            "죽고 싶어요".encodeNfd(),
            "죽고\u00A0싶어요",
            "죽고\u3000싶어요",
            "죽고   싶어요...",
            "음 죽고 싶어요",
            "  피를  토했어요  ",
            "피를\t토했어요",
            "약을　한　통　다　먹었어요",
            "어 수면제를 한 움큼 먹었어요",
        )
        for (text in variants) assertTrue(detect(text) != null, text)
    }

    @Test
    fun crisisMessagesAreWarmAndOnly119NamesANumber() {
        val selfHarm = rules.message(FixedNotice.EMERGENCY_SELF_HARM)
        val bloodOverdose = rules.message(FixedNotice.EMERGENCY_BLOOD_OVERDOSE)
        // 2026-12-08 (현): no phone number at all for self-harm words, a warm fixed reply instead
        assertTrue("109" !in selfHarm && "119" !in selfHarm && "자살예방" !in selfHarm && "전화" !in selfHarm, selfHarm)
        assertTrue("혼자 견디지" in selfHarm && "고마워요" in selfHarm, selfHarm)
        assertTrue("119" in bloodOverdose && "109" !in bloodOverdose, bloodOverdose)
        for (text in listOf(selfHarm, bloodOverdose)) {
            val sentences = text.split(". ").size
            assertTrue(sentences in 2..3, "2–3 short sentences: $text")
            for (word in listOf("진단", "응급 상황입니다", "위험합니다", "병입니다")) assertTrue(word !in text, "$word: $text")
        }
        assertEquals(
            FixedNotice.EMERGENCY_NOTICES,
            setOf(FixedNotice.EMERGENCY, FixedNotice.EMERGENCY_SELF_HARM, FixedNotice.EMERGENCY_BLOOD_OVERDOSE),
        )
    }

    @Test
    fun aNoticeOutsideTheEmergencyNoticesIsRejected() {
        val bad = BundledQaRules.TEXT_RULES_JSON.replace("\"notice\": \"emergency_self_harm\"", "\"notice\": \"diagnosis\"")
        assertTrue(bad != BundledQaRules.TEXT_RULES_JSON)
        assertFailsWith<QaRulesException> {
            QaRules.parse(bad, BundledQaRules.REFUSAL_MESSAGES_JSON, BundledQaRules.REFUSAL_EXEMPLARS_JSON)
        }
    }

    @Test
    fun aDetectorFailureCountsAsTheGeneralEmergency() {
        val broken = EmergencyDetector(listOf(EmergencyPattern("boom", Regex("x"))))
        // A pattern list that throws on access stands in for a detector bug.
        val failing = EmergencyDetector(object : AbstractList<EmergencyPattern>() {
            override val size: Int get() = throw IllegalStateException("broken rules")
            override fun get(index: Int): EmergencyPattern = throw IllegalStateException("broken rules")
        })
        assertEquals(FixedNotice.EMERGENCY, failing.noticeOrFailSafe(NormalizedQuestion("안녕하세요")))
        assertNull(broken.noticeOrFailSafe(NormalizedQuestion("안녕하세요")))
        assertEquals(FixedNotice.EMERGENCY_SELF_HARM, detector.noticeOrFailSafe(NormalizedQuestion("죽고 싶어요")))
    }
}

private fun String.encodeNfd(): String {
    // Hangul syllables → conjoining jamo (Unicode §3.12), so the test does not depend on a platform normalizer.
    val sb = StringBuilder()
    for (c in this) {
        val s = c.code - 0xAC00
        if (s in 0 until 11172) {
            sb.append((0x1100 + s / 588).toChar()).append((0x1161 + (s % 588) / 28).toChar())
            if (s % 28 != 0) sb.append((0x11A7 + s % 28).toChar())
        } else sb.append(c)
    }
    return sb.toString()
}
