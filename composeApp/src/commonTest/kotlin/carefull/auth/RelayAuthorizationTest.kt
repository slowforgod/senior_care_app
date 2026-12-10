package carefull.auth

import carefull.qa.llm.AskRequest
import carefull.qa.llm.ChatMessage
import carefull.qa.llm.ChatRole
import carefull.qa.llm.LlmException
import carefull.qa.llm.LlmRequest
import carefull.qa.llm.LlmFailureReason
import carefull.qa.llm.RelayAudioTransport
import carefull.qa.llm.RelayClient
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.RelayHttpRequest
import carefull.qa.llm.RelayHttpStatusException
import carefull.qa.llm.RelaySpeechClient
import carefull.qa.llm.RelaySpeechToText
import carefull.qa.llm.RelayTransport
import carefull.qa.llm.RelayUploadTransport
import carefull.qa.platform.PcmBuffer
import carefull.qa.platform.SpeechServiceUnavailableException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** AC-A04: session token when signed in, else the install token, else no request. */
class RelayAuthorizationTest {
    @Test
    fun sessionTokenWinsOverInstallTokenAndIsReadPerRequest() = runTest {
        val store = InMemorySessionStore()
        var now = 1_000L
        val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef") { store.liveToken(now) }
        val seen = mutableListOf<RelayHttpRequest>()
        val speech = RelaySpeechClient(config, RelayAudioTransport { seen += it; byteArrayOf(1) })

        speech.synthesize("안녕하세요.")
        store.save(StoredSession("session-abc", expiresAtMs = 2_000, nickname = null))
        speech.synthesize("안녕하세요.")
        now = 2_000 // expired
        speech.synthesize("안녕하세요.")

        assertEquals(
            listOf("Bearer install-token-0123456789abcdef", "Bearer session-abc", "Bearer install-token-0123456789abcdef"),
            seen.map { it.headers["Authorization"] },
        )
    }

    @Test
    fun noTokenAtAllMakesNoRequest() = runTest {
        val config = RelayConfig("https://relay.test")
        assertNull(config.authorization())
        var calls = 0
        val e = assertFailsWith<LlmException> { RelaySpeechClient(config, RelayAudioTransport { calls++; byteArrayOf(1) }).synthesize("문장") }
        assertEquals(LlmFailureReason.UNAUTHORIZED, e.reason)
        assertEquals(0, calls)
        assertTrue("session-abc" !in StoredSession("session-abc", 1, "n").toString())
    }

    @Test
    fun sessionTokenWorksWithoutAnyInstallToken() = runTest {
        val store = InMemorySessionStore(StoredSession("session-only", expiresAtMs = 9_000, nickname = null))
        val config = RelayConfig("https://relay.test", "") { store.liveToken(1_000) }
        val seen = mutableListOf<RelayHttpRequest>()
        RelaySpeechClient(config, RelayAudioTransport { seen += it; byteArrayOf(1) }).synthesize("문장")
        assertEquals(listOf("Bearer session-only"), seen.map { it.headers["Authorization"] })
    }

    @Test
    fun a401ForTheSessionTokenClearsThatLocalSessionOnChatAndSpeech() = runTest {
        val store = InMemorySessionStore()
        val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef", onSessionRejected = { store.clearIfToken(it) }) {
            store.liveToken(1_000)
        }
        val unauthorized = RelayTransport { flow { throw RelayHttpStatusException(401, """{"error":{"code":"unauthorized"}}""") } }
        val chat = RelayClient(config, unauthorized, { "3f2b8a4e-6c1d-4e2f-9a7b-1c2d3e4f5a6b" })
        val request = LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, "s"), ChatMessage(ChatRole.USER, "질문")))

        store.save(StoredSession("dead-session", expiresAtMs = 9_000, nickname = null))
        val e = assertFailsWith<LlmException> { chat.stream(request).toList() }
        assertEquals(LlmFailureReason.UNAUTHORIZED, e.reason)
        assertNull(store.load(), "chat 401 clears the session it was sent with")

        store.save(StoredSession("dead-session-2", expiresAtMs = 9_000, nickname = null))
        val speech = RelaySpeechClient(config, RelayAudioTransport { throw RelayHttpStatusException(401, null) })
        assertFailsWith<LlmException> { speech.synthesize("문장") }
        assertNull(store.load(), "speech 401 clears the session it was sent with")

        // a 401 for the install token (no session) or a non-401 error clears nothing
        var rejected = 0
        val install = RelayConfig("https://relay.test", "install-token-0123456789abcdef", onSessionRejected = { rejected++ }) { null }
        assertFailsWith<LlmException> { RelayClient(install, unauthorized, { "id" }).stream(request).toList() }
        store.save(StoredSession("live", expiresAtMs = 9_000, nickname = null))
        val busy = RelaySpeechClient(config, RelayAudioTransport { throw RelayHttpStatusException(503, null) })
        assertFailsWith<LlmException> { busy.synthesize("문장") }
        assertEquals(0, rejected)
        assertEquals("live", store.load()?.token)
    }

    @Test
    fun aConsentVersionOutdated409OnAskReportsTheSessionAndKeepsItUntilTheAppEndsIt() = runTest {
        val reported = mutableListOf<String>()
        val store = InMemorySessionStore(StoredSession("live", expiresAtMs = 9_000, nickname = null))
        val config = RelayConfig("https://relay.test", "", onConsentOutdated = { reported += it }) { store.liveToken(1_000) }
        val outdated = RelayTransport { flow { throw RelayHttpStatusException(409, """{"error":{"code":"consent_version_outdated"}}""") } }
        val ask = AskRequest("혈압약은 언제 먹어요?", emptyList(), emptyList(), false)
        val e = assertFailsWith<LlmException> { RelayClient(config, outdated, { "id" }).ask(ask).toList() }
        assertEquals(LlmFailureReason.CONSENT_OUTDATED, e.reason)
        assertEquals(listOf("live"), reported)
        assertEquals("live", store.load()?.token, "the view model ends the session, not the client")
        // any other 409 body, and a 409 for the install token, report nothing
        val other = RelayTransport { flow { throw RelayHttpStatusException(409, null) } }
        assertFailsWith<LlmException> { RelayClient(config, other, { "id" }).ask(ask).toList() }
        val install = RelayConfig("https://relay.test", "install-token-0123456789abcdef", onConsentOutdated = { reported += it }) { null }
        assertFailsWith<LlmException> { RelayClient(install, outdated, { "id" }).ask(ask).toList() }
        assertEquals(listOf("live"), reported)
    }

    @Test
    fun clearIfTokenKeepsANewerSession() {
        val store = InMemorySessionStore(StoredSession("new", 9_000, null))
        assertFalse(store.clearIfToken("old"))
        assertEquals("new", store.load()?.token)
        assertTrue(store.clearIfToken("new"))
        assertNull(store.load())
    }

    @Test
    fun afterASessionIsRejectedNothingIsSentWithTheInstallTokenUntilSignInAgain() = runTest {
        val store = InMemorySessionStore(StoredSession("dead-session", expiresAtMs = 9_000, nickname = null))
        val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef", onSessionRejected = { store.clearIfToken(it) }) {
            store.liveToken(1_000)
        }
        val seen = mutableListOf<String?>()
        val speech = RelaySpeechClient(config, RelayAudioTransport {
            seen += it.headers["Authorization"]
            if (it.headers["Authorization"] == "Bearer dead-session") throw RelayHttpStatusException(401, null)
            byteArrayOf(1)
        })

        assertFailsWith<LlmException> { speech.synthesize("문장") }
        assertNull(store.load())
        assertNull(config.bearer(), "no silent fallback to the install token after the session was rejected")
        val e = assertFailsWith<LlmException> { speech.synthesize("문장") }
        assertEquals(LlmFailureReason.UNAUTHORIZED, e.reason)
        val chat = RelayClient(config, RelayTransport { flow { seen += "chat"; throw IllegalStateException() } }, { "id" })
        val request = LlmRequest(listOf(ChatMessage(ChatRole.SYSTEM, "s"), ChatMessage(ChatRole.USER, "질문")))
        assertEquals(LlmFailureReason.UNAUTHORIZED, assertFailsWith<LlmException> { chat.stream(request).toList() }.reason)
        assertEquals(listOf<String?>("Bearer dead-session"), seen, "nothing was sent after the rejection")

        // signing in again resumes requests with the new session
        store.save(StoredSession("new-session", expiresAtMs = 9_000, nickname = null))
        speech.synthesize("문장")
        assertEquals("Bearer new-session", seen.last())
    }

    @Test
    fun askAndTranscribeSendTheSessionAndA401ClearsIt() = runTest {
        val store = InMemorySessionStore(StoredSession("ask-session", expiresAtMs = 9_000, nickname = null))
        val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef", onSessionRejected = { store.clearIfToken(it) }) {
            store.liveToken(1_000)
        }
        val seen = mutableListOf<Pair<String, String?>>()
        val ask = RelayClient(config, RelayTransport { r ->
            flow { seen += r.url to r.headers["Authorization"]; throw RelayHttpStatusException(401, null) }
        }, { "3f2b8a4e-6c1d-4e2f-9a7b-1c2d3e4f5a6b" })
        val e = assertFailsWith<LlmException> { ask.ask(AskRequest("혈압약 먹어도 돼요?", emptyList(), emptyList(), false)).toList() }
        assertEquals(LlmFailureReason.UNAUTHORIZED, e.reason)
        assertEquals("https://relay.test/v1/ask" to "Bearer ask-session", seen.single())
        assertNull(store.load(), "an /v1/ask 401 clears the session it was sent with")

        store.save(StoredSession("stt-session", expiresAtMs = 9_000, nickname = null))
        val stt = RelaySpeechToText(config, RelayUploadTransport { r, _, _ ->
            seen += r.url to r.headers["Authorization"]
            throw RelayHttpStatusException(401, null)
        })
        assertFailsWith<SpeechServiceUnavailableException> { stt.transcribe(PcmBuffer(FloatArray(1_600), 1_600)) }
        assertEquals("https://relay.test/v1/transcribe" to "Bearer stt-session", seen.last())
        assertNull(store.load(), "a /v1/transcribe 401 clears the session it was sent with")

        // no silent fallback: after the rejection nothing is uploaded with the install token
        val notConfigured = assertFailsWith<SpeechServiceUnavailableException> { stt.transcribe(PcmBuffer(FloatArray(1_600), 1_600)) }
        assertEquals(SpeechServiceUnavailableException.Reason.NOT_CONFIGURED, notConfigured.reason)
        assertEquals(2, seen.size)
    }
}
