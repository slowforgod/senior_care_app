package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
}
