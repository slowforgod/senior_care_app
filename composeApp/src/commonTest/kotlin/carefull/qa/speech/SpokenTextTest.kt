package carefull.qa.speech

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenTextTest {
    @Test
    fun readsBloodPressureUnitsAndRangesInKorean() {
        assertEquals("목표는 140에 90밀리미터 수은주 아래예요.", SpokenText.forSpeech("목표는 140/90 mmHg 아래예요."))
        assertEquals("소금은 하루 6그램 아래로 드세요.", SpokenText.forSpeech("소금은 하루 6g 아래로 드세요."))
        assertEquals("하루 30에서 40분 걸으세요.", SpokenText.forSpeech("하루 30~40분 걸으세요."))
        assertEquals("5퍼센트, 2킬로그램, 500밀리리터, 2000밀리그램, 300킬로칼로리",
            SpokenText.forSpeech("5%, 2 kg, 500mL, 2000mg, 300kcal"))
    }

    @Test
    fun leavesOtherTextAlone() {
        val plain = "질병관리청 자료를 보면, 대부분은 140에 90 아래를 목표로 해요."
        assertEquals(plain, SpokenText.forSpeech(plain))
        assertEquals("AI 설명, gram 단위, 2026/11/26", SpokenText.forSpeech("AI 설명, gram 단위, 2026/11/26"))
        assertEquals("1/2/3 그대로", SpokenText.forSpeech("1/2/3 그대로"))
    }

    @Test
    fun isIdempotent() {
        val once = SpokenText.forSpeech("140/90mmHg, 6g, 30~40분")
        assertEquals(once, SpokenText.forSpeech(once))
    }
}
