package carefull.domain.pill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrintedDosingTableTest {
    private val header = "1회 투약량   일투여횟수   총투약일수"

    private fun parse(vararg lines: String) = PillEnvelopeParser.parse(lines.map(::OcrLine))

    @Test
    fun readsCountAndDaysPositionally_notAmount() {
        val p = parse(header, "[0.1g/1정] 3 4 9")
        assertEquals(4, (p.dosesPerDay as Reading.Read).value)
        assertEquals(9, (p.days as Reading.Read).value)
        assertTrue(p.drugNames.isEmpty())
    }

    @Test
    fun evidenceNamesTheTableNotTheWholeLine() {
        val p = parse("환자명: 홍○○", header, "[0.1g/1정] 1 2 7")
        assertEquals("투약표 횟수2", (p.dosesPerDay as Reading.Read).evidence)
        assertEquals("투약표 일수7", (p.days as Reading.Read).evidence)
    }

    @Test
    fun rangesAreEnforced() {
        fun row(c: Int, d: Int) = parse(header, "1 $c $d")
        assertEquals(6, (row(6, 365).dosesPerDay as Reading.Read).value)
        assertEquals(365, (row(6, 365).days as Reading.Read).value)
        for ((c, d) in listOf(0 to 7, 7 to 7, 2 to 0, 2 to 366)) {
            val p = row(c, d)
            assertEquals(Reading.NotRead, p.dosesPerDay, "$c/$d")
            assertEquals(Reading.NotRead, p.days, "$c/$d")
        }
    }

    @Test
    fun alternateHeaderWords() {
        val p = parse("1회 투여량", "1일 투여회수", "총 투여일수", "1 3 5")
        assertEquals(3, (p.dosesPerDay as Reading.Read).value)
        assertEquals(5, (p.days as Reading.Read).value)
    }

    @Test
    fun tableAgreeingWithPhraseIsRead_disagreeingIsConflict() {
        val agree = parse(header, "1 2 7", "1일 2회 7일분")
        assertEquals(2, (agree.dosesPerDay as Reading.Read).value)
        val differ = parse(header, "1 2 7", "1일 3회 7일분")
        assertEquals(listOf(3, 2), (differ.dosesPerDay as Reading.Conflict).candidates)
    }

    @Test
    fun headerAloneOrWithoutRowsReadsNothing() {
        val p = parse(header)
        assertEquals(Reading.NotRead, p.dosesPerDay)
        assertEquals(ParseOutcome.Reject, p.outcome)
    }

    @Test
    fun rowAfterGapIsNotPartOfTable() {
        // 머리글 뒤 일반 줄이 4개 넘게 이어진 뒤의 숫자 셋은 표로 읽지 않고, 표도 믿지 않는다.
        val p = parse(header, "가", "나", "다", "라", "마", "1 2 7")
        assertEquals(Reading.NotRead, p.dosesPerDay)
    }
}
