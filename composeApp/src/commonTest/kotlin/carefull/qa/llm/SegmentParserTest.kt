package carefull.qa.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SegmentParserTest {
    private val answer = """
        {"t":"sourced","ids":["kdca:6765#1"],"text":"질병관리청 자료를 보면, 140에 90 아래가 목표예요."}
        {"t":"general","text":"이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요."}
        {"t":"end"}
    """.trimIndent() + "\n"

    @Test
    fun linesSplitAcrossDeltasAreReassembled() {
        for (size in listOf(1, 2, 7, 1000)) {
            val p = SegmentParser()
            val out = answer.chunked(size).flatMap { p.push(it) } + p.finish()
            assertEquals(
                listOf(
                    RawSegment.Sourced(listOf("kdca:6765#1"), "질병관리청 자료를 보면, 140에 90 아래가 목표예요."),
                    RawSegment.General("이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요."),
                    RawSegment.End,
                ),
                out,
                "delta size $size",
            )
        }
    }

    @Test
    fun strictShapes() {
        val bad = listOf(
            "not json",
            "[1,2]",
            """{"text":"t 없음"}""",
            """{"t":"sourced","text":"근거 없음"}""",
            """{"t":"sourced","ids":[],"text":"빈 근거"}""",
            """{"t":"sourced","ids":[1],"text":"숫자 근거"}""",
            """{"t":"general","text":"  "}""",
            """{"t":"general","text":"x","extra":1}""",
            """{"t":"refuse"}""",
            """{"t":"end","x":1}""",
            """{"t":"poem","text":"x"}""",
            "```json",
        )
        for (line in bad) assertIs<RawSegment.Malformed>(SegmentParser.parseLine(line), line)
        assertEquals(RawSegment.Refuse("dose_change"), SegmentParser.parseLine("""{"t":"refuse","type":"dose_change"}"""))
    }

    @Test
    fun tOut3_unterminatedLastLineIsDropped() {
        val p = SegmentParser()
        val out = p.push("{\"t\":\"general\",\"text\":\"첫 문장.\"}\n{\"t\":\"general\",\"text\":\"끊긴 문") + p.finish()
        assertEquals(listOf<RawSegment>(RawSegment.General("첫 문장.")), out)
    }

    @Test
    fun endWithoutTrailingNewlineStillEnds() {
        val p = SegmentParser()
        assertEquals(listOf<RawSegment>(RawSegment.End), p.push("{\"t\":\"end\"}") + p.finish())
    }

    @Test
    fun nothingAfterEndOrMalformed() {
        val p = SegmentParser()
        val out = p.push("{\"t\":\"end\"}\n{\"t\":\"general\",\"text\":\"뒤\"}\n")
        assertEquals(listOf<RawSegment>(RawSegment.End), out)
        val q = SegmentParser()
        val out2 = q.push("oops\n{\"t\":\"general\",\"text\":\"뒤\"}\n")
        assertEquals(1, out2.size)
        assertIs<RawSegment.Malformed>(out2.single())
    }

    @Test
    fun overlongLineIsMalformed() {
        val p = SegmentParser(maxLineChars = 50)
        val out = p.push("{\"t\":\"general\",\"text\":\"" + "가".repeat(60))
        assertTrue(out.single() is RawSegment.Malformed)
    }

    /** First real gpt-5.6-luna answer (2026-11-27): `"id"` string instead of `"ids"` array must not pass. */
    @Test
    fun realCallShapeWithSingularIdIsMalformed() {
        val line = """{"t":"sourced","id":"kdca:6765#1","text":"질병관리청 자료를 보면, 고혈압 환자의 목표 혈압은 일반적으로 140에 90 미만입니다."}"""
        assertIs<RawSegment.Malformed>(SegmentParser.parseLine(line))
    }

    /** Real answer (2026-11-27, round 2): refuse line with no newline and no end line still refuses. */
    @Test
    fun trailingRefuseWithoutNewlineOrEndStillRefuses() {
        val p = SegmentParser()
        assertEquals(listOf<RawSegment>(RawSegment.Refuse("dose_change")), p.push("{\"t\":\"refuse\",\"type\":\"dose_change\"}") + p.finish())
    }
}
