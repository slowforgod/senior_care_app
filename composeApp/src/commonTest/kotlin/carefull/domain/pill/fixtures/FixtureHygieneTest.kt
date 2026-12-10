package carefull.domain.pill.fixtures

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 설계 T3 §6.1: fixture는 전부 합성이다. 파서 없이 실행된다.
 * (a) 전화번호 형태는 000-0000-0000만, (b) 약국·병원·의원·치과 앞 1–6자는 ○만, (c) 기대 약품명은 허용 합성명만.
 */
class FixtureHygieneTest {
    /** qa/rules/Deidentifier.kt의 phone 정규식과 같은 패턴(그쪽은 private이라 복사). */
    private val phone = Regex("(?<!\\d)0\\d{1,2}[-.\\s]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)")
    private val institution = Regex("([가-힣A-Za-z0-9○]{1,6})(약국|병원|의원|치과)")

    private val allLines = ALL_FIXTURES.flatMap { f -> f.lines.map { f.id to it } } +
        Variant.NoiseLines.apply(emptyList()).map { "V8" to it }

    @Test
    fun phoneNumbersAreMaskedOnly() {
        for ((id, line) in allLines) {
            for (m in phone.findAll(line)) assertEquals("000-0000-0000", m.value, "$id: unmasked phone-like text")
        }
    }

    @Test
    fun institutionNamesAreMasked() {
        for ((id, line) in allLines) {
            for (m in institution.findAll(line)) {
                assertTrue(m.groupValues[1].all { it == '○' }, "$id: institution name must be masked with ○")
            }
        }
    }

    @Test
    fun expectedDrugNamesAreSyntheticOnly() {
        for (f in ALL_FIXTURES) for (n in f.expect.drugNames) assertTrue(n in ALLOWED_DRUG_NAMES, "${f.id}: $n")
    }

    @Test
    fun fixtureSetMeetsSpecCounts() {
        val ids = ALL_FIXTURES.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate fixture id")
        assertEquals((1..25).map { "F%02d".fmt(it) }, ENVELOPE_FIXTURES.map { it.id })
        assertEquals((1..12).map { "N%02d".fmt(it) }, NON_ENVELOPE_FIXTURES.map { it.id })
        assertEquals((1..21).map { "A%02d".fmt(it) }, AMBIGUOUS_FIXTURES.map { it.id })
        assertEquals(listOf("E01", "E02"), EDGE_FIXTURES.map { it.id })
        assertEquals((1..13).map { "T%02d".fmt(it) } + (14..168).map { "T%02d".fmt(it) }, (TABLE_FIXTURES + TABLE_PROBE_FIXTURES + TABLE_REREVIEW_FIXTURES + TABLE_REVIEW3_FIXTURES + TABLE_REVIEW4_FIXTURES + TABLE_REVIEW5_FIXTURES + TABLE_REVIEW6_FIXTURES + TABLE_REVIEW7_FIXTURES + TABLE_REVIEW8_FIXTURES).map { it.id })
        assertEquals((1..9).map { "TN%02d".fmt(it) }, TABLE_NEGATIVE_FIXTURES.map { it.id })
    }

    private fun String.fmt(n: Int) = replace("%02d", n.toString().padStart(2, '0'))
}
