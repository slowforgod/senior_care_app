package carefull.qa.rules

import kotlin.test.Test
import kotlin.test.assertEquals

/** T-RULE-3: every row of the spec §5.5 table, plus words that must survive. */
class DeidentifierTest {
    private val deidentifier = Deidentifier(QaRules.bundled().deidentify)

    private fun d(text: String) = deidentifier.deidentify(text).text

    @Test
    fun replacesEachTableRow() {
        assertEquals("[전화번호]로 연락 줘", d("010-1234-5678로 연락 줘"))
        assertEquals("[전화번호]", d("01012345678"))
        assertEquals("병원 번호는 [전화번호]야", d("병원 번호는 02-123-4567야"))
        assertEquals("[주민번호]가 필요해?", d("900101-1234567가 필요해?"))
        assertEquals("[날짜]에 병원 가", d("11월 3일에 병원 가"))
        assertEquals("[날짜]에 쟀어", d("2026.11.03에 쟀어"))
        assertEquals("[날짜] 아침에 쟀어", d("2026-11-03 아침에 쟀어"))
        assertEquals("[날짜] 월요일 저녁", d("2026년 11월 3일 월요일 저녁"))
        assertEquals("[이름]가 그러는데", d("김철수 씨가 그러는데"))
        assertEquals("[이름]이 혈압약 먹어", d("홍길동님이 혈압약 먹어"))
        assertEquals("[이름] 선생님이 그랬어", d("박민수 선생님이 그랬어"))
        assertEquals("[이름] 선생님", d("김 선생님"))
        assertEquals("[이름]네 집", d("김씨네 집"))
        assertEquals("[장소]에 살아", d("역삼동에 살아"))
        assertEquals("[장소]에 살아", d("서울시 강남구에 살아"))
        assertEquals("[장소]에 살아", d("테헤란로 152에 살아"))
        assertEquals("[장소] 살아", d("101동 1203호 살아"))
        assertEquals("[장소]에 살아", d("래미안아파트에 살아"))
        assertEquals("[병원] 다녀", d("서울대병원 다녀"))
        assertEquals("[병원]에서 처방받았어", d("행복내과의원에서 처방받았어"))
        assertEquals("[병원]에서 샀어", d("온누리약국에서 샀어"))
        assertEquals("[이메일]로 보내 줘", d("me.test@example.com로 보내 줘"))
    }

    @Test
    fun keepsDiseasesNumbersAndCommonWords() {
        val untouched = listOf(
            "고혈압이랑 당뇨가 있는데 운동은 얼마나 해?",
            "뇌졸중 예방하려면 이상지질혈증도 관리해야 해?",
            "혈압이 140/90이면 높아?",
            "식후로 30분 지나서 먹어",
            "운동에 관심이 많아",
            "근력운동에서 조심할 건?",
            "심장 박동이 빨라",
            "의사 선생님이 약을 줬어",
            "부모님이 고혈압이야",
            "선배님이 알려 줬어",
            "대학병원 가야 돼?",
            "병원은 얼마나 자주 가야 돼?",
            "한의원 가도 돼?",
            "아침 저녁 하루 2번 재",
            "3월에 검사했어",
            "3일째 어지러워",
            "날씨가 추우면 혈압이 올라?",
            "마음씨가 좋아",
        )
        for (text in untouched) assertEquals(text, d(text))
    }

    @Test
    fun historyIsDeidentifiedToo() {
        val history = deidentifier.deidentify(
            listOf(HistoryTurn("김철수 씨가 고혈압인데", listOf("010-1234-5678로 전화하세요.", "고혈압은 관리가 필요해요."))),
        )
        assertEquals(
            DeidentifiedHistory(listOf(HistoryTurn("[이름]가 고혈압인데", listOf("[전화번호]로 전화하세요.", "고혈압은 관리가 필요해요.")))),
            history,
        )
    }
}
