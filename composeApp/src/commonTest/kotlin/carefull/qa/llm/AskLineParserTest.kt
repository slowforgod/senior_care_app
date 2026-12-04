package carefull.qa.llm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The relay's /v1/ask lines (relay/README.md "Ask", relay/src/ask.ts). */
class AskLineParserTest {
    private fun parse(line: String) = AskLineParser.parseLine(line)

    @Test
    fun parsesEveryLineTheRelaySends() {
        assertEquals(
            AskLine.Stop("refused", StopNotice("dose_change", "약 용량은 의사와 상의하세요.", listOf("kdca:5303#2"))),
            parse("""{"t":"stop","reason":"refused","notice":{"code":"dose_change","text":"약 용량은 의사와 상의하세요.","ids":["kdca:5303#2"]}}"""),
        )
        assertEquals(AskLine.Stop("empty", null), parse("""{"t":"stop","reason":"empty","notice":null}"""))
        assertEquals(
            AskLine.Sources(
                listOf(
                    SourceChunk("kdca:6765#1", "질병관리청", "고혈압", "요약문", "2024-03-01", "https://health.kdca.go.kr/x", "KOGL-4"),
                    SourceChunk("kdca:5303#2", "질병관리청", "혈압 측정", null, null, null, "KOGL-4"),
                ),
            ),
            parse(
                """{"t":"sources","chunks":[""" +
                    """{"id":"kdca:6765#1","publisher":"질병관리청","title":"고혈압","section":"요약문","updated":"2024-03-01","url":"https://health.kdca.go.kr/x","license":"KOGL-4"},""" +
                    """{"id":"kdca:5303#2","publisher":"질병관리청","title":"혈압 측정","section":null,"updated":null,"url":null,"license":"KOGL-4"}]}""",
            ),
        )
        assertEquals(AskLine.Sourced(listOf("kdca:6765#1"), "목표는 140에 90 아래예요."), parse("""{"t":"sourced","ids":["kdca:6765#1"],"text":"목표는 140에 90 아래예요."}"""))
        assertEquals(AskLine.General("일반적인 설명이에요."), parse("""{"t":"general","text":"일반적인 설명이에요."}"""))
        assertEquals(AskLine.Refuse("dose_change"), parse("""{"t":"refuse","type":"dose_change"}"""))
        assertEquals(AskLine.Notice("answer_blocked"), parse("""{"t":"notice","code":"answer_blocked"}"""))
        assertEquals(AskLine.Notice("answer_incomplete"), parse("""{"t":"notice","code":"answer_incomplete"}"""))
        assertEquals(AskLine.End, parse("""{"t":"end"}"""))
    }

    @Test
    fun rejectsAnyOtherShape() {
        val bad = listOf(
            """{"t":"stop","reason":"refused","notice":null}""", // only empty has no notice
            """{"t":"stop","reason":"empty","notice":{"code":"x","text":"y","ids":[]}}""",
            """{"t":"stop","reason":"maybe","notice":null}""",
            """{"t":"stop","reason":"refused","notice":{"code":"dose_change","text":"","ids":[]}}""",
            """{"t":"stop","reason":"refused","notice":{"code":"dose_change","text":"x","ids":[],"extra":1}}""",
            """{"t":"stop","reason":"empty","notice":null,"extra":1}""",
            """{"t":"sources"}""",
            """{"t":"sources","chunks":[{"id":"a","publisher":"p","title":"t","section":null,"updated":null,"url":null}]}""",
            """{"t":"sources","chunks":[{"id":"a","publisher":"p","title":"t","section":1,"updated":null,"url":null,"license":"l"}]}""",
            """{"t":"sources","chunks":[{"id":"a","publisher":"p","title":"t","section":null,"updated":null,"url":null,"license":"l"},{"id":"a","publisher":"p","title":"t","section":null,"updated":null,"url":null,"license":"l"}]}""",
            """{"t":"notice","code":"unavailable"}""",
            """{"t":"notice","code":"answer_blocked","text":"x"}""",
            """{"t":"sourced","ids":[],"text":"x"}""",
            """{"t":"general","text":"  "}""",
            """{"t":"what"}""",
            """[1]""",
            """not json""",
        )
        for (line in bad) assertIs<AskLine.Malformed>(parse(line), line)
    }

    @Test
    fun splitsDeltasAndStopsAfterTheFirstTerminalLine() {
        val p = AskLineParser()
        assertEquals(emptyList(), p.push("""{"t":"gen"""))
        assertEquals(listOf<AskLine>(AskLine.General("가")), p.push("""eral","text":"가"}""" + "\n" + """{"t":"en"""))
        assertEquals(listOf<AskLine>(AskLine.End), p.push("d\"}\n{\"t\":\"general\",\"text\":\"나\"}\n"))
        assertEquals(emptyList(), p.push("""{"t":"general","text":"다"}""" + "\n"))

        val stop = AskLineParser()
        val lines = stop.push("{\"t\":\"stop\",\"reason\":\"empty\",\"notice\":null}\n{\"t\":\"end\"}\n")
        assertEquals(listOf<AskLine>(AskLine.Stop("empty", null)), lines)
    }

    @Test
    fun unterminatedOrOverlongLinesNeverPass() {
        val p = AskLineParser()
        assertEquals(emptyList(), p.push("""{"t":"end"}"""))
        assertEquals(emptyList(), p.finish(), "the relay terminates every line")

        val long = AskLineParser(maxLineChars = 10)
        assertTrue(long.push("x".repeat(11)).single() is AskLine.Malformed)
    }
}
