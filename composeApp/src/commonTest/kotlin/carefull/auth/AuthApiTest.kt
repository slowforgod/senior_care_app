package carefull.auth

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.relayHttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** AuthApi against Ktor's MockEngine: request shapes match relay/src/auth.ts; errors map to AuthFailure. */
class AuthApiTest {
    private val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef")
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    /** Real time: the MockEngine runs off the test scheduler, so AuthApi's withTimeout must not use virtual time. */
    private fun realTime(block: suspend CoroutineScope.() -> Unit): TestResult = runTest { withContext(Dispatchers.Default, block) }

    private class Seen(val method: HttpMethod, val url: String, val auth: String?, val body: String)

    private fun api(status: HttpStatusCode, body: String, seen: MutableList<Seen>) = AuthApi(
        config,
        relayHttpClient(
            MockEngine { req ->
                seen += Seen(req.method, req.url.toString(), req.headers[HttpHeaders.Authorization], req.body.toByteArray().decodeToString())
                respond(body, status, json)
            },
        ),
    )

    @Test
    fun loginSendsKakaoTokenAndAllConsentsWithoutBearer(): TestResult = realTime {
        val seen = mutableListOf<Seen>()
        val r = api(HttpStatusCode.OK, """{"session_token":"s-tok","expires_at":1900000000000,"user":{"nickname":"순자"}}""", seen)
            .login("kakao-tok", CONSENT_VERSION, ConsentItem.entries)
        assertEquals(StoredSession("s-tok", 1_900_000_000_000, "순자"), r.session)
        val req = seen.single()
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("https://relay.test/v1/auth/kakao", req.url)
        assertNull(req.auth, "no install token or session on login")
        val body = (StrictJson.parse(req.body) as JsonValue.JObject).members
        assertEquals(setOf("kakao_access_token", "consents"), body.keys)
        assertEquals(JsonValue.JString("kakao-tok"), body["kakao_access_token"])
        val consents = (body["consents"] as JsonValue.JObject).members
        assertEquals(JsonValue.JString(CONSENT_VERSION), consents["version"])
        assertEquals(
            listOf("account", "health_data_server_storage", "external_ai_overseas_transfer"),
            (consents["items"] as JsonValue.JArray).items.map { (it as JsonValue.JString).value },
        )
    }

    @Test
    fun loginErrorsMapToReasons(): TestResult = realTime {
        val cases = listOf(
            HttpStatusCode.Forbidden to """{"error":{"code":"consent_required"}}""" to AuthFailure.CONSENT_REQUIRED,
            HttpStatusCode.Conflict to """{"error":{"code":"consent_version_outdated"}}""" to AuthFailure.CONSENT_OUTDATED,
            HttpStatusCode.Unauthorized to """{"error":{"code":"unauthorized"}}""" to AuthFailure.UNAUTHORIZED,
            HttpStatusCode.TooManyRequests to """{"error":{"code":"rate_limited"}}""" to AuthFailure.RATE_LIMITED,
            HttpStatusCode.BadGateway to """{"error":{"code":"upstream_error"}}""" to AuthFailure.SERVER,
            HttpStatusCode.OK to """{"session_token":"x"}""" to AuthFailure.PROTOCOL,
            HttpStatusCode.OK to "not json" to AuthFailure.PROTOCOL,
        )
        for ((response, expected) in cases) {
            val e = assertFailsWith<AuthException> {
                api(response.first, response.second, mutableListOf()).login("k", CONSENT_VERSION, ConsentItem.entries)
            }
            assertEquals(expected, e.reason, response.toString())
        }
        val down = AuthApi(config, relayHttpClient(MockEngine { throw IllegalStateException("offline") }))
        assertEquals(AuthFailure.NETWORK, assertFailsWith<AuthException> { down.me("t") }.reason)
    }

    @Test
    fun meLogoutAndWithdrawSendTheSessionToken(): TestResult = realTime {
        val seen = mutableListOf<Seen>()
        val me = api(
            HttpStatusCode.OK,
            """{"nickname":"순자","consents":[{"item":"account","version":"v1","agreed_at":5}]}""",
            seen,
        ).me("sess")
        assertEquals(Me("순자", listOf(ConsentRecord("account", "v1", 5))), me)
        api(HttpStatusCode.OK, """{"logged_out":true}""", seen).logout("sess")
        assertTrue(api(HttpStatusCode.OK, """{"deleted":true,"kakao_unlinked":true}""", seen).withdraw("sess"))
        assertFalse(api(HttpStatusCode.OK, """{"deleted":true,"kakao_unlinked":false}""", seen).withdraw("sess"))
        assertEquals(
            listOf(HttpMethod.Get to "/v1/me", HttpMethod.Post to "/v1/auth/logout", HttpMethod.Delete to "/v1/me", HttpMethod.Delete to "/v1/me"),
            seen.map { it.method to it.url.removePrefix("https://relay.test") },
        )
        assertTrue(seen.all { it.auth == "Bearer sess" })
    }
}
