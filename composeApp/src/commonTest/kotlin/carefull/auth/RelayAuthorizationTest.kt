package carefull.auth

import carefull.qa.llm.LlmException
import carefull.qa.llm.LlmFailureReason
import carefull.qa.llm.RelayAudioTransport
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.RelayHttpRequest
import carefull.qa.llm.RelaySpeechClient
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
}
