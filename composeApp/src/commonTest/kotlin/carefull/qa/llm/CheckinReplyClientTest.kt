package carefull.qa.llm

import carefull.qa.llm.FakeCheckinServer.Script
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CheckinReplyClientTest {
    private val turnId = "00000000-0000-4000-8000-0000000000aa"
    private val request = CheckinReplyRequest(turnId, "morning", "2026-12-08", "좋은 아침이에요. 오늘 몸은 어떠세요?", "잘 잤어요")
    private val emergencyLine = """{"t":"stop","reason":"emergency","notice":{"code":"emergency","text":"지금 바로 119에 전화하세요.","ids":[]}}"""

    private suspend fun run(script: Script): Pair<CheckinReplyResult, FakeCheckinServer> {
        val server = FakeCheckinServer(script)
        return CheckinReplyClient(LlmFixtures.relay(server)).reply(request) to server
    }

    @Test
    fun requestBodyHasExactlyTheContractKeysAndUrl() = runTest {
        val (_, server) = run(Script.Lines(listOf("""{"t":"general","text":"좋은 하루 보내세요."}""", """{"t":"end"}""")))
        val req = server.requests.single()
        assertEquals("https://relay.test/v1/checkin/reply", req.url)
        val m = FakeCheckinServer.body(req).members
        assertEquals(turnId, (m["turn_id"] as carefull.core.json.JsonValue.JString).value)
        assertEquals("morning", (m["slot"] as carefull.core.json.JsonValue.JString).value)
        assertEquals("2026-12-08", (m["local_date"] as carefull.core.json.JsonValue.JString).value)
        assertEquals("잘 잤어요", (m["reply"] as carefull.core.json.JsonValue.JString).value)
    }

    @Test
    fun everydayReplyIsTheGeneralLines() = runTest {
        val (r, _) = run(Script.Lines(listOf("""{"t":"general","text":"말씀해 주셔서 고마워요. 기록해 둘게요."}""", """{"t":"general","text":"궁금한 점은 건강 질문에서 물어보세요."}""", """{"t":"end"}""")))
        assertEquals(CheckinReplyResult.Everyday(listOf("말씀해 주셔서 고마워요. 기록해 둘게요.", "궁금한 점은 건강 질문에서 물어보세요.")), r)
    }

    @Test
    fun emergencyStopCarriesTheNotice() = runTest {
        val (r, _) = run(Script.Lines(listOf(emergencyLine)))
        val e = assertIs<CheckinReplyResult.Emergency>(r)
        assertEquals("emergency", e.notice.code)
        assertEquals("지금 바로 119에 전화하세요.", e.notice.text)
    }

    @Test
    fun emptyStop() = runTest {
        val (r, _) = run(Script.Lines(listOf("""{"t":"stop","reason":"empty","notice":null}""")))
        assertEquals(CheckinReplyResult.Empty, r)
    }

    @Test
    fun routeAskThenEndSendsTheTextToAsk() = runTest {
        val (r, _) = run(Script.Lines(listOf("""{"t":"route","to":"ask"}""", """{"t":"end"}""")))
        assertEquals(CheckinReplyResult.RouteToAsk, r)
    }

    @Test
    fun anythingElseIsAFailureNeverAMedicalText() = runTest {
        val bad = listOf(
            listOf("""{"t":"end"}"""),                                                                                  // nothing to show
            listOf("""{"t":"sourced","ids":["kdca:1#1"],"text":"고혈압은…"}""", """{"t":"end"}"""),                      // an ask-style answer line
            listOf("""{"t":"route","to":"chat"}""", """{"t":"end"}"""),
            listOf("""{"t":"general","text":"좋아요."}"""),                                                              // no end
            listOf("""{"t":"general","text":"하나"}""", """{"t":"route","to":"ask"}""", """{"t":"end"}"""),             // route after text
            listOf("""{"t":"stop","reason":"refused","notice":{"code":"x","text":"y","ids":[]}}"""),
            listOf("""{"t":"general","text":""}""", """{"t":"end"}"""),
            listOf("""{"t":"general","text":"${"가".repeat(301)}"}""", """{"t":"end"}"""),
            listOf("not json"),
        )
        for (lines in bad) {
            val (r, _) = run(Script.Lines(lines))
            assertEquals(LlmFailureReason.PROTOCOL, assertIs<CheckinReplyResult.Failed>(r).reason, lines.toString())
        }
    }

    @Test
    fun httpAndNetworkErrorsAreFailuresWithTheirReason() = runTest {
        val expected = listOf(
            Script.HttpError(401, "unauthorized") to LlmFailureReason.UNAUTHORIZED,
            Script.HttpError(409, "consent_version_outdated") to LlmFailureReason.CONSENT_OUTDATED,
            Script.HttpError(429, "rate_limited") to LlmFailureReason.RATE_LIMITED,
            Script.HttpError(400, "bad_request") to LlmFailureReason.BAD_REQUEST,
            Script.HttpError(503, "upstream_error") to LlmFailureReason.UPSTREAM,
            Script.ConnectionFails to LlmFailureReason.NETWORK,
        )
        for ((script, reason) in expected) {
            val (r, _) = run(script)
            assertEquals(reason, assertIs<CheckinReplyResult.Failed>(r).reason, script.toString())
        }
    }

    @Test
    fun consentOutdatedTellsTheAppAndAnOldSessionIsDropped() = runTest {
        val outdated = mutableListOf<String>()
        val rejected = mutableListOf<String>()
        val config = RelayConfig("https://relay.test", "", { rejected += it }, { outdated += it }) { "session-token-0123456789" }
        val ids = generateSequence(1) { it + 1 }.map { "00000000-0000-4000-8000-${it.toString().padStart(12, '0')}" }.iterator()
        fun client(s: Script) = CheckinReplyClient(RelayClient(config, FakeCheckinServer(s), { ids.next() }))
        assertIs<CheckinReplyResult.Failed>(client(Script.HttpError(409, "consent_version_outdated")).reply(request))
        assertEquals(listOf("session-token-0123456789"), outdated)
        assertIs<CheckinReplyResult.Failed>(client(Script.HttpError(401, "unauthorized")).reply(request))
        assertTrue(rejected.isNotEmpty())
    }

    @Test
    fun noSessionAndNoTokenSendsNothing() = runTest {
        val server = FakeCheckinServer(Script.Lines(listOf("""{"t":"end"}""")))
        val client = CheckinReplyClient(RelayClient(RelayConfig("https://relay.test", ""), server, { "00000000-0000-4000-8000-000000000001" }))
        val r = client.reply(request)
        assertEquals(LlmFailureReason.UNAUTHORIZED, assertIs<CheckinReplyResult.Failed>(r).reason)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun lineParserHandlesSplitDeltasAndStopsAtTheFirstTerminalLine() {
        val p = CheckinLineParser()
        assertEquals(emptyList(), p.push("""{"t":"gener"""))
        assertEquals(listOf(CheckinLine.General("안녕하세요.")), p.push("""al","text":"안녕하세요."}""" + "\n"))
        assertEquals(listOf(CheckinLine.End), p.push("""{"t":"end"}""" + "\n"))
        assertEquals(emptyList(), p.push("""{"t":"general","text":"뒤"}""" + "\n"))
    }
}
