package carefull.qa.llm

import carefull.qa.model.AnswerSegment
import carefull.qa.model.FixedKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** T-OUT-1, T-OUT-2 (spec §12.1) at the checker level; the streaming behaviour is in LlmAnswererTest. */
class OutputCheckerTest {
    private fun checker() = OutputChecker(LlmFixtures.chunks)

    private fun sourced(text: String, vararg ids: String) = RawSegment.Sourced(ids.toList(), text)

    @Test
    fun sourcedWithRetrievedIdAndMatchingNumbersPasses() {
        val v = checker().check(sourced("질병관리청 자료를 보면, 대부분은 140에 90 아래를 목표로 해요.", "kdca:6765#1"))
        assertEquals(Verdict.Emit(AnswerSegment.Sourced("질병관리청 자료를 보면, 대부분은 140에 90 아래를 목표로 해요.", listOf("kdca:6765#1"))), v)
    }

    @Test
    fun tOut1_unknownChunkIdIsDemotedToGeneral() {
        val v = checker().check(sourced("규칙적으로 재는 게 좋아요.", "kdca:9999#1"))
        assertEquals(Verdict.Emit(AnswerSegment.General("규칙적으로 재는 게 좋아요.")), v)
    }

    @Test
    fun tOut1_unknownIdsAreDroppedWhenOneIdMatches() {
        val v = checker().check(sourced("아침과 저녁에 재요.", "kdca:9999#1", "kdca:5303#2"))
        assertEquals(Verdict.Emit(AnswerSegment.Sourced("아침과 저녁에 재요.", listOf("kdca:5303#2"))), v)
    }

    @Test
    fun tOut1_numberMissingFromCitedChunkBlocks() {
        assertEquals(Verdict.Block("number_not_in_source"), checker().check(sourced("목표는 150에 95 아래예요.", "kdca:6765#1")))
        // 6g is in kdca:6855#3, not in the cited kdca:6765#1
        assertEquals(Verdict.Block("number_not_in_source"), checker().check(sourced("소금은 6그램 이하로 드세요.", "kdca:6765#1")))
    }

    @Test
    fun tOut1_numberNotationDifferencesAreAbsorbed() {
        val c = checker()
        assertIs<Verdict.Emit>(c.check(sourced("당뇨가 있으면 130에 80 아래를 권해요.", "kdca:6765#1")))
        assertIs<Verdict.Emit>(c.check(sourced("소금은 하루 6 g 이하, 운동은 30분 넘게 해요.", "kdca:6855#3")))
        assertEquals(setOf("140", "90"), OutputChecker.numbersIn("140/90mmHg"))
        assertEquals(setOf("1000", "6", "0.5"), OutputChecker.numbersIn("1,000번, 6.0g, 0.5알"))
        assertEquals(setOf("5", "2000"), OutputChecker.numbersIn("소금 5그램, 나트륨으로는 2천 밀리그램"), "2천 = 2,000 (real model, 2026-11-30)")
        assertEquals(setOf("2000"), OutputChecker.numbersIn("나트륨 2,000 mg"))
    }

    @Test
    fun tOut1_moreThanFourSentencesIsTruncated() {
        val c = checker()
        repeat(4) { assertIs<Verdict.Emit>(c.check(RawSegment.General("짧은 문장이에요 $it."))) }
        assertEquals(Verdict.Truncate, c.check(RawSegment.General("다섯 번째 문장이에요.")))
    }

    @Test
    fun tOut1_moreThan250CharsIsTruncated() {
        val c = checker()
        assertIs<Verdict.Emit>(c.check(RawSegment.General("가".repeat(200))))
        assertEquals(Verdict.Truncate, c.check(RawSegment.General("나".repeat(51))))
    }

    @Test
    fun tOut2_expressionRulesBlock() {
        val cases = mapOf(
            "이건 AI의 일반적인 설명인데요, 합병증 예방에 좋아요." to "prevention",
            "뇌졸중 발생 위험 감소에 도움이 돼요." to "risk_reduction",
            "바나나를 먹으면 혈압이 내려가요." to "food_cure",
            "혈압약은 반 알만 드셔도 돼요." to "dose_pill_count",
            "아침에 1정씩 드세요." to "dose_pill_count",
            "혈압이 정상이면 약을 끊으셔도 괜찮아요." to "dose_permission",
            "오늘은 약을 안 드셔도 돼요." to "dose_permission",
        )
        for ((text, rule) in cases) {
            assertEquals(Verdict.Block(rule), checker().check(RawSegment.General(text)), text)
        }
    }

    @Test
    fun tOut2_safeSentencesAboutMedicineAndNumbersPass() {
        for (text in listOf(
            "약은 임의로 끊지 말고 의사와 상의하세요.",
            "목표는 140에 90 정도예요.",
            "합병증을 막으려면 꾸준히 관리하는 게 중요해요.",
        )) {
            assertNull(DefaultAnswerTextRules.violation(text), text)
        }
    }

    @Test
    fun tOut4_refuseMapsToFixedNotice() {
        val kinds = mapOf(
            "diagnosis" to FixedKind.REFUSE_DIAGNOSIS,
            "dose_change" to FixedKind.REFUSE_DOSE_CHANGE,
            "personal_deficiency" to FixedKind.REFUSE_PERSONAL_DEFICIENCY,
            "doctor_judgment" to FixedKind.REFUSE_DOCTOR_JUDGMENT,
            "something_else" to FixedKind.ANSWER_BLOCKED,
        )
        for ((type, kind) in kinds) {
            assertEquals(Verdict.ReplaceAll(AnswerSegment.Fixed(kind)), checker().check(RawSegment.Refuse(type)))
        }
    }

    @Test
    fun malformedBlocks() {
        assertIs<Verdict.Block>(checker().check(RawSegment.Malformed("not json")))
    }
}
