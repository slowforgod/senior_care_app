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
import carefull.contract.MealSlot
import carefull.contract.Operation
import carefull.contract.SyncEvent
import carefull.contract.SyncEventCodec
import carefull.contract.SyncPayload
import carefull.contract.WireTimestamp
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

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
        val r = api(HttpStatusCode.OK, """{"session_token":"s-tok","expires_at":1900000000000,"user":{"nickname":"순자"},"account_ref":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}""", seen)
            .login("kakao-tok", CONSENT_VERSION, ConsentItem.entries)
        assertEquals(StoredSession("s-tok", 1_900_000_000_000, "순자"), r.session)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", r.accountRef)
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
            HttpStatusCode.OK to """{"session_token":"s","expires_at":1,"user":{}}""" to AuthFailure.PROTOCOL,
            HttpStatusCode.OK to """{"session_token":"s","expires_at":1,"user":{},"account_ref":"kakao-1"}""" to AuthFailure.PROTOCOL,
            HttpStatusCode.BadRequest to """{"error":{"code":"bad_request"}}""" to AuthFailure.REJECTED,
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
        val withRef = api(HttpStatusCode.OK, """{"nickname":null,"consents":[],"account_ref":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}""", mutableListOf()).me("sess")
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", withRef.accountRef)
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

/** CloudApi against Ktor's MockEngine: request shapes match relay/src/data.ts; 204/404 handling; errors map to AuthFailure. */
@OptIn(ExperimentalTime::class)
class CloudApiTest {
    private val config = RelayConfig("https://relay.test", "install-token-0123456789abcdef")
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private fun realTime(block: suspend CoroutineScope.() -> Unit): TestResult = runTest { withContext(Dispatchers.Default, block) }

    private class Seen(val method: HttpMethod, val path: String, val auth: String?, val body: String)

    private fun api(status: HttpStatusCode, body: String, seen: MutableList<Seen> = mutableListOf()) = CloudApi(
        config,
        relayHttpClient(
            MockEngine { req ->
                seen += Seen(req.method, req.url.toString().removePrefix("https://relay.test"), req.headers[HttpHeaders.Authorization], req.body.toByteArray().decodeToString())
                if (status == HttpStatusCode.NoContent) respond("", status) else respond(body, status, json)
            },
        ),
    )

    private val meal = SyncEvent(
        "11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222", 1, Operation.Upsert,
        WireTimestamp.parse("t", "2026-12-06T08:00:00Z"), SyncPayload.MealTime(MealSlot.Breakfast, "08:00", "Asia/Seoul"),
    )

    @Test
    fun accountRefMustBeAHexDigest(): TestResult = realTime {
        val ref = "0a".repeat(32)
        assertEquals(ref, api(HttpStatusCode.OK, """{"nickname":"순자","consents":[],"account_ref":"$ref"}""").accountRef("sess"))
        for (bad in listOf(""""account_ref":"kakao-123"""", """"account_ref":null""", """"x":1""")) {
            val e = assertFailsWith<AuthException> { api(HttpStatusCode.OK, "{$bad}").accountRef("sess") }
            assertEquals(AuthFailure.PROTOCOL, e.reason)
        }
    }

    @Test
    fun eventsAreSentAsTheContractJsonAndStatusesComeBackInOrder(): TestResult = realTime {
        val seen = mutableListOf<Seen>()
        val statuses = api(
            HttpStatusCode.OK,
            """{"results":[{"event_id":"11111111-1111-4111-8111-111111111111","status":"applied"},{"event_id":null,"status":"invalid"}]}""",
            seen,
        ).sendEvents("sess", listOf(meal, meal))
        assertEquals(listOf("applied", "invalid"), statuses)
        val s = seen.single()
        assertEquals(HttpMethod.Post to "/v1/sync/events", s.method to s.path)
        assertEquals("Bearer sess", s.auth)
        val events = ((StrictJson.parse(s.body) as JsonValue.JObject).members["events"] as JsonValue.JArray).items
        assertEquals(listOf(meal, meal), events.map(SyncEventCodec::fromJson))
        val e = assertFailsWith<AuthException> { api(HttpStatusCode.OK, """{"results":[{"event_id":null}]}""").sendEvents("sess", listOf(meal)) }
        assertEquals(AuthFailure.PROTOCOL, e.reason)
    }

    @Test
    fun recordsAreParsedForRestore(): TestResult = realTime {
        val body = """{"records":[${StrictJson.write(SyncEventCodec.toJson(meal))}],"tombstones":[{"record_id":"33333333-3333-4333-8333-333333333333","last_revision":4}],"conditions":["hypertension"]}"""
        val seen = mutableListOf<Seen>()
        val r = api(HttpStatusCode.OK, body, seen).records("sess")
        assertEquals(listOf(meal), r.records)
        assertEquals(mapOf("33333333-3333-4333-8333-333333333333" to 4L), r.tombstones)
        assertEquals(setOf("hypertension"), r.conditions)
        assertEquals(HttpMethod.Get to "/v1/sync/records?schema=1.1", seen.single().method to seen.single().path)
        val e = assertFailsWith<AuthException> { api(HttpStatusCode.OK, """{"records":[{"bad":1}],"tombstones":[],"conditions":[]}""").records("sess") }
        assertEquals(AuthFailure.PROTOCOL, e.reason)
    }

    @Test
    fun conditionsAndConversationRoutes(): TestResult = realTime {
        val seen = mutableListOf<Seen>()
        api(HttpStatusCode.OK, """{"codes":["diabetes","hypertension"]}""", seen).putConditions("sess", setOf("hypertension", "diabetes"))
        assertEquals("""{"codes":["diabetes","hypertension"]}""", seen.last().body)
        val turns = api(HttpStatusCode.OK, """{"turns":[{"turn_id":"t","created_at":1,"outcome":"answered","question":"q","lines":[]}]}""", seen).conversations("sess")
        assertEquals(1, turns.size)
        api(HttpStatusCode.NoContent, "", seen).deleteConversation("sess", "44444444-4444-4444-8444-444444444444")
        api(HttpStatusCode.NotFound, """{"error":{"code":"not_found"}}""", seen).deleteConversation("sess", "44444444-4444-4444-8444-444444444444")
        api(HttpStatusCode.NoContent, "", seen).deleteAllConversations("sess", null, Instant.fromEpochMilliseconds(2_000))
        api(HttpStatusCode.NoContent, "", seen).deleteAllConversations("sess", Instant.fromEpochMilliseconds(1_500), Instant.fromEpochMilliseconds(2_000))
        assertEquals(
            listOf(
                HttpMethod.Put to "/v1/me/conditions", HttpMethod.Get to "/v1/conversations",
                HttpMethod.Delete to "/v1/conversations/44444444-4444-4444-8444-444444444444",
                HttpMethod.Delete to "/v1/conversations/44444444-4444-4444-8444-444444444444", HttpMethod.Delete to "/v1/conversations",
                HttpMethod.Delete to "/v1/conversations?before=1500&sent_at=2000",
            ),
            seen.map { it.method to it.path },
        )
        assertTrue(seen.all { it.auth == "Bearer sess" })
    }

    @Test
    fun failuresMapToAuthFailures(): TestResult = realTime {
        val cases = listOf(
            HttpStatusCode.Unauthorized to AuthFailure.UNAUTHORIZED,
            HttpStatusCode.TooManyRequests to AuthFailure.RATE_LIMITED,
            HttpStatusCode.ServiceUnavailable to AuthFailure.SERVER,
            HttpStatusCode.PayloadTooLarge to AuthFailure.REJECTED,
            HttpStatusCode.BadRequest to AuthFailure.REJECTED,
        )
        for ((status, failure) in cases) {
            val e = assertFailsWith<AuthException> { api(status, """{"error":{"code":"x"}}""").sendEvents("sess", listOf(meal)) }
            assertEquals(failure, e.reason, status.toString())
        }
        // 404 is "already gone" only for a single conversation delete
        val e = assertFailsWith<AuthException> { api(HttpStatusCode.NotFound, """{"error":{"code":"not_found"}}""").deleteAllConversations("sess", null, Instant.fromEpochMilliseconds(0)) }
        assertEquals(AuthFailure.NOT_FOUND, e.reason)
        // an empty 2xx body is accepted only where the relay answers 204
        val p = assertFailsWith<AuthException> { api(HttpStatusCode.NoContent, "").conversations("sess") }
        assertEquals(AuthFailure.PROTOCOL, p.reason)
    }
}
