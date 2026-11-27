package carefull.qa.rag

import kotlin.test.Test
import kotlin.test.assertEquals

/** Pure parts of S8 that need no bundle (the golden comparisons are in iosTest RagGoldenTest). */
class RagLogicTest {
    @Test
    fun bm25TokensAreHangulBigramsAndLatinWords() {
        assertEquals(listOf("혈압", "압약", "약은", "bp", "6.5", "mg"), Bm25Index.tokenize("혈압약은 BP 6.5 mg"))
        assertEquals(listOf("밥"), Bm25Index.tokenize("밥!"))
        // Decomposed jamo are composed first (NFC), like Python.
        assertEquals(listOf("혈압"), Bm25Index.tokenize("혈압"))
    }

    @Test
    fun rrfBreaksTiesByChunkId() {
        val a = listOf(Scored("b", 1.0), Scored("a", 0.9))
        val b = listOf(Scored("a", 1.0), Scored("b", 0.9))
        assertEquals(listOf("a", "b"), rrf(listOf(a, b), 3, 60).map { it.chunkId })
        assertEquals(0.03252, rrf(listOf(a, b), 1, 60).single().score)
    }

    @Test
    fun roundingIsHalfEven() {
        assertEquals(0.1235, roundTo(0.12345678, 4))
        assertEquals(2.0, roundTo(2.5, 0))
        assertEquals(4.0, roundTo(3.5, 0))
    }

    @Test
    fun hangulJamoSequenceIsOneGrapheme() {
        assertEquals(listOf("각", "á", "\r\n", "🇰🇷", "👍🏽"), graphemes("각á\r\n🇰🇷👍🏽"))
    }
}
