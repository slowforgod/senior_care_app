package carefull.domain.pill

import kotlin.test.Test
import kotlin.test.assertEquals

class TextNormalizerTest {
    private fun n(s: String) = TextNormalizer.normalize(s)

    @Test
    fun fullWidthToHalfWidth() {
        assertEquals("1일3회식후30분7일분", n("１일 ３회 식후 ３０분 ７일분"))
        assertEquals("1일투여횟수:3", n("1일 투여횟수： 3"))
        assertEquals("ml", n("ｍｌ"))
        assertEquals("a b", TextNormalizer.basic("a　b"))
    }

    @Test
    fun unitSymbols() {
        assertEquals("1회5ml", n("1회 5㎖"))
        assertEquals("1회5ml", n("1회 5mL"))
        assertEquals("1회5ml", n("1회 5ML"))
        assertEquals("10mg", n("10㎎"))
    }

    @Test
    fun punctuationUnified() {
        assertEquals("1일2-3회", n("1일 2~3회"))
        assertEquals("1일2-3회", n("1일 2∼3회"))
        assertEquals("아침,점심,저녁", n("아침·점심ㆍ저녁"))
        assertEquals("(주의)", n("【주의】"))
        assertEquals("(주의)", n("［주의］"))
    }

    @Test
    fun spacesCompactedExceptBetweenDigits() {
        assertEquals("1일3회", n("1 일 3 회"))
        assertEquals("1일3회", n("1일\t\t3회"))
        assertEquals("1 2일분", n("1 2일분"))
        assertEquals("", n("   "))
    }

    @Test
    fun fixedPrefixCorrected() {
        assertEquals("1일3회", n("l일 3회"))
        assertEquals("1일3회", n("I일3회"))
        assertEquals("1일3회", n("ㅣ일 3회"))
        assertEquals("1일3회", n("|일 3회"))
        assertEquals("1일3회", n("1윌 3회"))
        assertEquals("1일3회", n("1읠 3회"))
        assertEquals("1회5ml1일3회", n("1회 5ml l일 3회"))
    }

    @Test
    fun unitTokensCorrectedOnlyAfterRealDigit() {
        assertEquals("1일3회", n("1일 3외"))
        assertEquals("1일3회", n("1일 3희"))
        assertEquals("1일3회", n("1일 3호l"))
        assertEquals("5일분", n("5일븐"))
        assertEquals("5일분", n("5일푼"))
        assertEquals("5일분", n("5잃분"))
        assertEquals("1회5ml", n("1회 5mI"))
        assertEquals("1회5ml", n("1회 5rnl"))
        assertEquals("외용약", n("외용약"))
        assertEquals("S외", n("S외"))
    }

    @Test
    fun valuePositionsAreNeverCorrected() {
        assertEquals("1일S회", n("1일 S회"))
        assertEquals("1일O회", n("1일 O회"))
        // l일분: 여기 '1'은 일수 값 자리라 교정하지 않는다.
        assertEquals("l일분", n("l일분"))
        assertEquals("1일1O회", n("1일 1O회"))
    }
}
