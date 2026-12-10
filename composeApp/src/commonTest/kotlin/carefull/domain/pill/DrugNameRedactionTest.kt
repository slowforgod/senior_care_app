package carefull.domain.pill

import kotlin.test.Test
import kotlin.test.assertFalse

/** AC-21·22 방어: 약품명·파서 결과의 toString에 자유 텍스트가 나오지 않는다. */
class DrugNameRedactionTest {
    @Test
    fun drugNameToStringIsRedacted() {
        assertFalse("예시캡슐" in DrugName("예시캡슐").toString())
    }

    @Test
    fun parseToStringHidesContent() {
        val p = PillEnvelopeParser.parse(listOf(OcrLine("예시캡슐"), OcrLine("1일 3회 식후 3일분")))
        val s = p.toString() + p.drugNames.toString()
        assertFalse("예시캡슐" in s)
        assertFalse("1일" in s)
    }
}
