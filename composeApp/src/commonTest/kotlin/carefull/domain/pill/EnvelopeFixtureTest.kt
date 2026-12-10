package carefull.domain.pill

import carefull.domain.pill.fixtures.ALL_FIXTURES
import carefull.domain.pill.fixtures.AMBIGUOUS_FIXTURES
import carefull.domain.pill.fixtures.EDGE_FIXTURES
import carefull.domain.pill.fixtures.ENVELOPE_FIXTURES
import carefull.domain.pill.fixtures.EnvelopeFixture
import carefull.domain.pill.fixtures.Exp
import carefull.domain.pill.fixtures.ExpSlots
import carefull.domain.pill.fixtures.NON_ENVELOPE_FIXTURES
import carefull.domain.pill.fixtures.TABLE_FIXTURES
import carefull.domain.pill.fixtures.TABLE_NEGATIVE_FIXTURES
import carefull.domain.pill.fixtures.TABLE_PROBE_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REREVIEW_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW3_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW4_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW5_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW6_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW7_FIXTURES
import carefull.domain.pill.fixtures.TABLE_REVIEW8_FIXTURES
import carefull.domain.pill.fixtures.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** 설계 T3 §6.6 gate G1–G5. 실패 메시지에는 fixture id·필드·상태만 쓰고 원문은 쓰지 않는다. */
class EnvelopeFixtureTest {

    private class Case(val fx: EnvelopeFixture, val variant: Variant?, val lines: List<String>) {
        val label get() = fx.id + (variant?.let { "/$it" } ?: "")
    }

    private class Tally {
        var cases = 0
        var wrongRead = 0
        val mismatches = mutableListOf<String>()
        val counts = mutableMapOf<String, IntArray>() // field -> [Read, NotRead, Conflict]

        fun count(field: String, r: Reading<*>) {
            val a = counts.getOrPut(field) { IntArray(3) }
            when (r) {
                is Reading.Read -> a[0]++
                Reading.NotRead -> a[1]++
                is Reading.Conflict -> a[2]++
            }
        }

        fun summary() = "cases=$cases wrongRead=$wrongRead mismatches=${mismatches.size} " +
            counts.entries.sortedBy { it.key }.joinToString(" ") { (k, v) -> "$k(R/N/C)=${v[0]}/${v[1]}/${v[2]}" }
    }

    private fun casesOf(fixtures: List<EnvelopeFixture>, withVariants: Boolean): List<Case> = fixtures.flatMap { fx ->
        val base = listOf(Case(fx, null, fx.lines))
        if (!withVariants) base else base + fx.variants.sortedBy { it.ordinal }.mapNotNull { v ->
            val varied = v.apply(fx.lines)
            if (varied == fx.lines) null else Case(fx, v, varied)
        }
    }

    /** 필드 하나 비교. Read(v)인데 기대와 다르면 wrong-Read(G1). */
    private fun <T> field(t: Tally, label: String, name: String, actual: Reading<T>, exp: Exp<T>) {
        t.count(name, actual)
        val ok = when (exp) {
            is Exp.Read -> actual is Reading.Read && actual.value == exp.value
            Exp.NotRead -> actual is Reading.NotRead
            is Exp.Conflict -> actual is Reading.Conflict && actual.candidates == exp.candidates
        }
        if (actual is Reading.Read && !(exp is Exp.Read && exp.value == actual.value)) t.wrongRead++
        if (!ok) t.mismatches += "$label $name expected=${expKind(exp)} actual=${kind(actual)}"
    }

    private fun expKind(e: Exp<*>) = when (e) {
        is Exp.Read -> "Read(${e.value})"; Exp.NotRead -> "NotRead"; is Exp.Conflict -> "Conflict${e.candidates}"
    }

    private fun kind(r: Reading<*>) = when (r) {
        is Reading.Read -> "Read(${r.value})"; Reading.NotRead -> "NotRead"; is Reading.Conflict -> "Conflict${r.candidates}"
    }

    private fun check(t: Tally, c: Case) {
        t.cases++
        val e = c.fx.expect
        val p = PillEnvelopeParser.parse(c.lines.map(::OcrLine))
        val l = c.label
        if (p.outcome != e.outcome) t.mismatches += "$l outcome expected=${e.outcome} actual=${p.outcome}"
        if (p.hasAnyRequired != (e.outcome == ParseOutcome.Confirm)) t.mismatches += "$l hasAnyRequired"
        field(t, l, "dosesPerDay", p.dosesPerDay, e.dosesPerDay)
        field(t, l, "days", p.days, e.days)
        field(t, l, "syrupMlTenths", p.syrupMlTenths, e.syrupMlTenths)
        field(t, l, "storage", p.storage, e.storage)

        // 복약시기: kind 순서가 정확히 같아야 하고, 기대에 없는 kind가 나오면 wrong-Read.
        val actualKinds = p.timings.map { it.kind }
        val expKinds = e.timings.map { it.kind }
        if (actualKinds != expKinds) t.mismatches += "$l timings expected=$expKinds actual=$actualKinds"
        for (m in p.timings) {
            val exp = e.timings.firstOrNull { it.kind == m.kind }
            if (exp == null) { t.wrongRead++; continue }
            field(t, l, "offset", m.explicitOffsetMinutes, exp.offset)
        }
        if (p.unsupportedTimings != e.unsupportedTimings) t.mismatches += "$l unsupportedTimings"
        if (p.unsupportedTimings.any { it !in e.unsupportedTimings }) t.wrongRead++
        if (p.manualReasons != e.manualReasons) {
            t.mismatches += "$l manualReasons expected=${e.manualReasons} actual=${p.manualReasons}"
        }
        if (p.drugNames.map { it.text } != e.drugNames) t.mismatches += "$l drugNames count=${p.drugNames.size}"
        if (p.timingNeedsChoice != e.timingNeedsChoice) t.mismatches += "$l timingNeedsChoice"

        val attention = buildSet {
            if ((p.dosesPerDay as? Reading.Read)?.needsAttention == true) add("dosesPerDay")
            if ((p.days as? Reading.Read)?.needsAttention == true) add("days")
            if (p.timings.any { (it.explicitOffsetMinutes as? Reading.Read)?.needsAttention == true }) add("offset")
        }
        if (attention != e.attention) t.mismatches += "$l attention expected=${e.attention} actual=$attention"

        e.slots?.let { es ->
            val s = SlotSuggester.suggest(p)
            val ok = when (es) {
                is ExpSlots.Preselected -> s is SlotSuggestion.Preselected && s.slots == es.slots
                is ExpSlots.NoPreselection -> s is SlotSuggestion.NoPreselection && s.reason == es.reason
                is ExpSlots.Manual -> s is SlotSuggestion.ManualFixedTime && s.reasons == es.reasons
            }
            if (!ok) t.mismatches += "$l slots expected=$es actual=$s"
        }
    }

    private fun run(name: String, fixtures: List<EnvelopeFixture>, withVariants: Boolean): Tally {
        val t = Tally()
        casesOf(fixtures, withVariants).forEach { check(t, it) }
        println("[pill-fixtures] $name ${t.summary()}") // G5: 건수·상태만, 값·원문 없음
        return t
    }

    private fun assertClean(t: Tally) {
        assertEquals(0, t.wrongRead, "wrong-Read must be 0; mismatches:\n" + t.mismatches.joinToString("\n"))
        if (t.mismatches.isNotEmpty()) fail(t.mismatches.joinToString("\n"))
    }

    @Test
    fun safetyGates() { // G1: 전체 사례 wrong-Read = 0
        val t = run("all", ALL_FIXTURES, withVariants = true)
        assertEquals(0, t.wrongRead, "G1 wrong-Read:\n" + t.mismatches.joinToString("\n"))
    }

    @Test
    fun nonEnvelopeRejected() { // G2
        val t = run("nonEnvelope", NON_ENVELOPE_FIXTURES, withVariants = false)
        assertEquals(12, t.cases)
        assertClean(t)
    }

    @Test
    fun ambiguityFixed() { // G3
        val t = run("ambiguous+edge", AMBIGUOUS_FIXTURES + EDGE_FIXTURES, withVariants = false)
        assertEquals(23, t.cases)
        assertClean(t)
    }

    @Test
    fun envelopeFormats() { // G4: F01–F25 기본형 + V1–V8
        val t = run("envelope", ENVELOPE_FIXTURES, withVariants = true)
        assertTrue(t.cases >= 25 + 25 * 4, "variant coverage too small: ${t.cases}")
        assertClean(t)
    }

    @Test
    fun printedDosingTable() { // 인쇄된 투약표: 기본형 + 변형(ExtraSpaces 제외)
        val t = run("table", TABLE_FIXTURES + TABLE_PROBE_FIXTURES + TABLE_REREVIEW_FIXTURES + TABLE_REVIEW3_FIXTURES + TABLE_REVIEW4_FIXTURES + TABLE_REVIEW5_FIXTURES + TABLE_REVIEW6_FIXTURES + TABLE_REVIEW7_FIXTURES + TABLE_REVIEW8_FIXTURES, withVariants = true)
        assertTrue(t.cases >= (TABLE_FIXTURES.size + TABLE_PROBE_FIXTURES.size + TABLE_REREVIEW_FIXTURES.size + TABLE_REVIEW3_FIXTURES.size + TABLE_REVIEW4_FIXTURES.size + TABLE_REVIEW5_FIXTURES.size + TABLE_REVIEW6_FIXTURES.size + TABLE_REVIEW7_FIXTURES.size + TABLE_REVIEW8_FIXTURES.size) * 4, "variant coverage too small: ${t.cases}")
        assertClean(t)
    }

    @Test
    fun printedDosingTableNegatives() { // 다른 표·영수증 숫자는 투약표로 읽히지 않는다
        val t = run("tableNegative", TABLE_NEGATIVE_FIXTURES, withVariants = false)
        assertEquals(TABLE_NEGATIVE_FIXTURES.size, t.cases)
        assertClean(t)
        for (fx in TABLE_NEGATIVE_FIXTURES) {
            val p = PillEnvelopeParser.parse(fx.lines.map(::OcrLine))
            assertEquals(Reading.NotRead, p.dosesPerDay, fx.id)
            assertEquals(Reading.NotRead, p.days, fx.id)
        }
    }

    @Test
    fun everyVariantIsExercised() {
        val used = casesOf(ENVELOPE_FIXTURES, true).mapNotNull { it.variant }.groupingBy { it }.eachCount()
        // MlConfusion은 ml 표기가 있는 F12·F13·F14에만 해당한다.
        for (v in Variant.entries) assertTrue((used[v] ?: 0) >= 3, "$v applied to only ${used[v] ?: 0} fixtures")
        println("[pill-fixtures] variants " + Variant.entries.joinToString(" ") { "$it=${used[it] ?: 0}" })
    }

    @Test
    fun noDefaultsAreFilled() { // AC-05 (파서): 못 읽은 값은 NotRead로 남는다
        val p = PillEnvelopeParser.parse(listOf(OcrLine("식후")))
        assertEquals(Reading.NotRead, p.dosesPerDay)
        assertEquals(Reading.NotRead, p.days)
        assertEquals(Reading.NotRead, p.timings.single().explicitOffsetMinutes)
        assertEquals(ParseOutcome.Confirm, p.outcome)
    }

    @Test
    fun rejectRuleTruthTable() { // AC-03: 필수 신호 4종의 16가지 조합 — 하나도 없을 때만 Reject
        val signals = listOf("1일 3회", "3일분", "식후", "8시간마다")
        for (mask in 0 until 16) {
            val lines = listOf("예시캡슐", "냉장보관") + signals.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            val p = PillEnvelopeParser.parse(lines.map(::OcrLine))
            val expected = if (mask == 0) ParseOutcome.Reject else ParseOutcome.Confirm
            assertEquals(expected, p.outcome, "mask=$mask")
            assertEquals(mask != 0, p.hasAnyRequired, "mask=$mask")
        }
        // 지원 안 되는 시기·필요시·격일·5회 이상도 신호(D-2).
        for (s in listOf("식간", "필요시", "격일", "1일 7회")) {
            assertEquals(ParseOutcome.Confirm, PillEnvelopeParser.parse(listOf(OcrLine(s))).outcome, s)
        }
        // 범위 밖 값만 있는 경우(1일 0회, 0일분)는 신호가 아니다.
        assertEquals(ParseOutcome.Reject, PillEnvelopeParser.parse(listOf(OcrLine("1일 0회 0일분"))).outcome)
    }

    @Test
    fun deterministic() {
        for (fx in ALL_FIXTURES) {
            val a = PillEnvelopeParser.parse(fx.lines.map(::OcrLine))
            val b = PillEnvelopeParser.parse(fx.lines.map(::OcrLine))
            assertEquals(a.dosesPerDay, b.dosesPerDay, fx.id)
            assertEquals(a.days, b.days, fx.id)
            assertEquals(a.timings, b.timings, fx.id)
        }
    }

    @Test
    fun evidenceIsMatchSpanNotWholeLine() {
        val p = PillEnvelopeParser.parse(listOf(OcrLine("환자명: 홍○○ 1일 3회 식후 30분 3일분")))
        val dose = p.dosesPerDay as Reading.Read
        assertEquals("1일3회", dose.evidence)
        assertEquals("3일분", (p.days as Reading.Read).evidence)
        assertTrue(p.timings.single().evidence.startsWith("식후"))
        assertTrue(p.timings.none { "환자" in it.evidence })
    }

    @Test
    fun attentionRanges() {
        fun dose(s: String) = PillEnvelopeParser.parse(listOf(OcrLine(s))).dosesPerDay
        assertEquals(false, (dose("1일 4회") as Reading.Read).needsAttention)
        assertEquals(true, (dose("1일 6회") as Reading.Read).needsAttention)
        assertEquals(Reading.NotRead, dose("1일 7회"))
        fun days(s: String) = PillEnvelopeParser.parse(listOf(OcrLine(s))).days
        assertEquals(false, (days("90일분") as Reading.Read).needsAttention)
        assertEquals(true, (days("91일분") as Reading.Read).needsAttention)
        assertEquals(true, (days("365일분") as Reading.Read).needsAttention)
        assertEquals(Reading.NotRead, days("366일분"))
        fun offset(s: String) = PillEnvelopeParser.parse(listOf(OcrLine(s))).timings.single().explicitOffsetMinutes
        assertEquals(false, (offset("식후 120분") as Reading.Read).needsAttention)
        assertEquals(true, (offset("식후 2시간 1분") as Reading.Read).needsAttention)
        assertEquals(240, (offset("식후 4시간") as Reading.Read).value)
        assertEquals(Reading.NotRead, offset("식후 241분"))
        fun ml(s: String) = PillEnvelopeParser.parse(listOf(OcrLine(s))).syrupMlTenths
        assertEquals(5, (ml("1회 0.5ml") as Reading.Read).value)
        assertEquals(500, (ml("1회 50ml") as Reading.Read).value)
        assertEquals(Reading.NotRead, ml("1회 0.4ml"))
        assertEquals(Reading.NotRead, ml("1회 50.5ml"))
        assertEquals(Reading.NotRead, ml("1회 2.55ml"))
    }

    @Test
    fun outOfRangeCandidateDoesNotLetOtherValueThrough() {
        // 하나라도 범위 밖이면 그 필드는 NotRead — 나머지 값을 Read로 채택하지 않는다.
        val p = PillEnvelopeParser.parse(listOf(OcrLine("1일 3회 3일분"), OcrLine("1일 9회 400일분")))
        assertEquals(Reading.NotRead, p.dosesPerDay)
        assertEquals(Reading.NotRead, p.days)
        assertTrue(ManualReason.FivePlusPerDay in p.manualReasons)
    }

    @Test
    fun drugNamesCappedAtTen() {
        val lines = (1..12).map { OcrLine("$it. 예시${"가나다라마바사아자차카타"[it - 1]}캡슐") }
        assertEquals(10, PillEnvelopeParser.parse(lines).drugNames.size)
    }
}
