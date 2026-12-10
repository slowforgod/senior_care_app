package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T-RULE-4 (common part): S4 steps and idempotence. The 138 golden questions are checked in iosTest. */
class NormalizerTest {
    private val normalizer = Normalizer(QaRules.bundled().normalize)

    private fun n(text: String) = normalizer.normalize(text)?.text

    @Test
    fun appliesEachStep() {
        assertEquals("혈압약은 언제 먹어?", n("  혈압약은   언제\t먹어?  "))
        assertEquals("혈압약은 언제 먹어?", n("음 어 혈압약은 언제 먹어?"))
        assertEquals("혈압약은 언제 먹어?", n("음, 저기 혈압약은 언제 먹어?"))
        assertEquals("혈압약은 언제 먹어?", n("으음... 혈압약은 언제 먹어?"))
        assertEquals("혈압약은 언제 먹어?", n("혈압약은 언제 먹어? 시청해 주셔서 감사합니다."))
        assertEquals("혈압약은 언제 먹어?", n("구독과 좋아요 부탁드립니다 음 혈압약은 언제 먹어?"))
        assertEquals("혈압약은 언제 먹어?", n("혈압약은 언제　먹어?"))
    }

    @Test
    fun composesDecomposedHangul() {
        val nfd = "고혈압"
        assertEquals("고혈압이 뭐야?", n("${nfd}이 뭐야?"))
    }

    @Test
    fun keepsWordsThatOnlyStartLikeFillers() {
        assertEquals("어지러운데 왜 그래?", n("어지러운데 왜 그래?"))
        assertEquals("음식은 뭘 먹어?", n("음식은 뭘 먹어?"))
        assertEquals("그런데 혈압이 뭐야?", n("그런데 혈압이 뭐야?"))
        assertEquals("음", n("음"))
    }

    @Test
    fun emptyEndsThePipeline() {
        assertNull(n(""))
        assertNull(n("   \n "))
        assertNull(n("시청해 주셔서 감사합니다"))
        assertNull(n("구독과 좋아요 부탁드립니다."))
    }

    @Test
    fun isIdempotent() {
        val inputs = listOf(
            "  음 어 혈압약은   언제 먹어? 시청해 주셔서 감사합니다. ",
            "그 그 약은 언제 먹어?",
            "음 시청해 주셔서 감사합니다 어 구독과 좋아요 혈압이 뭐야",
            "저기요, 혈압 목표는?",
            "어어 음음 그 혈압",
            "고혈압",
            "혈압 140/90이면 높아?",
        )
        for (input in inputs) {
            val once = n(input)!!
            assertEquals(once, n(once), "not idempotent: $input")
        }
    }
}
