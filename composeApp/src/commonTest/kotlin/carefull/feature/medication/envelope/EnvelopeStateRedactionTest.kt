package carefull.feature.medication.envelope

import carefull.domain.pill.ManualReason
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 리뷰 F5·L-3(AC-21·22 심층 방어): 화면 상태를 문자열로 바꿔도 약 이름·시럽 양·보관·OCR 조각이 나오지 않는다. */
class EnvelopeStateRedactionTest {
    private val names = listOf("테스트정10밀리그램", "예시캡슐")
    private val extras = DisplayExtras(drugNames = names, syrupMl = "7.5ml", storage = "냉장")

    @Test
    fun displayExtrasDoesNotPrintItsValues() {
        val text = extras.toString()
        for (secret in names + listOf("7.5ml", "냉장")) assertFalse(secret in text, "leaked: $secret")
        assertTrue("2" in text, "only counts are shown: $text")
    }

    @Test
    fun theScreenStateDoesNotPrintDrugNamesOrOcrFragments() {
        val s = EnvelopeUiState(
            step = EnvelopeStep.Confirm, doses = IntValue(3), days = IntValue(7), extras = extras,
            unsupportedTimings = listOf("식간", "기상직후"), manualReasons = setOf(ManualReason.UnsupportedTiming),
        )
        val text = s.toString()
        for (secret in names + listOf("7.5ml", "냉장", "식간", "기상직후")) assertFalse(secret in text, "leaked: $secret")
        assertTrue("Confirm" in text, "still useful for debugging: $text")
        // equality is unaffected (data class semantics kept)
        assertTrue(s == s.copy())
    }
}
