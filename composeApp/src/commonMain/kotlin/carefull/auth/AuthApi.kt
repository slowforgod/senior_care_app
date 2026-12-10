package carefull.auth

import carefull.contract.SyncEvent
import carefull.contract.SyncEventCodec
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.llm.RelayConfig
import carefull.sync.CloudBackend
import carefull.sync.CloudRecords
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.io.readString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * [CONSENT_OUTDATED]: the relay no longer accepts this app's consent text version (409): the app must be updated.
 * [REJECTED]: the relay refused this request as it is (400 bad request, 413 too large); sending it again gives the same
 * answer, so callers do not retry it.
 */
enum class AuthFailure { UNAUTHORIZED, CONSENT_REQUIRED, CONSENT_OUTDATED, RATE_LIMITED, NETWORK, SERVER, PROTOCOL, NOT_FOUND, REJECTED }

class AuthException(val reason: AuthFailure, cause: Throwable? = null) : Exception(reason.name, cause)

/** [accountRef]: the relay's opaque account reference (GET /v1/me `account_ref`), to check whose records the device holds. */
data class LoginResponse(val session: StoredSession, val accountRef: String)

data class ConsentRecord(val item: String, val version: String, val agreedAtMs: Long)

data class Me(val nickname: String?, val consents: List<ConsentRecord>, val accountRef: String? = null)

private val ACCOUNT_REF = Regex("^[0-9a-f]{64}$")

/** The account routes the view model needs; [AuthApi] in production, a fake in tests. */
interface AuthBackend {
    suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>): LoginResponse
    suspend fun me(sessionToken: String): Me
    suspend fun logout(sessionToken: String)
    suspend fun withdraw(sessionToken: String): Boolean
}

/**
 * The relay's account routes (relay/src/auth.ts) on the approved relay HTTP client and host. Bodies are small JSON;
 * nothing here is logged. Errors are [AuthException].
 */
class AuthApi(
    config: RelayConfig,
    private val client: HttpClient,
    private val timeout: Duration = 15.seconds,
) : AuthBackend {
    /** Same host and HTTPS rule as the chat route ([RelayConfig] validates it). */
    private val base = config.baseUrl.trimEnd('/')

    override suspend fun login(kakaoAccessToken: String, consentVersion: String, items: Collection<ConsentItem>): LoginResponse {
        val body = StrictJson.write(
            JsonValue.JObject(
                linkedMapOf(
                    "kakao_access_token" to JsonValue.JString(kakaoAccessToken),
                    "consents" to JsonValue.JObject(
                        linkedMapOf(
                            "version" to JsonValue.JString(consentVersion),
                            "items" to JsonValue.JArray(items.map { JsonValue.JString(it.wire) }),
                        ),
                    ),
                ),
            ),
        )
        val obj = call(HttpMethod.Post, "/v1/auth/kakao", bearer = null, body = body)
        val token = (obj["session_token"] as? JsonValue.JString)?.value
        val expires = (obj["expires_at"] as? JsonValue.JNumber)?.lexeme?.toLongOrNull()
        val user = obj["user"] as? JsonValue.JObject
        val ref = (obj["account_ref"] as? JsonValue.JString)?.value
        if (token.isNullOrBlank() || expires == null || user == null || ref == null || !ACCOUNT_REF.matches(ref)) {
            throw AuthException(AuthFailure.PROTOCOL)
        }
        return LoginResponse(StoredSession(token, expires, (user.members["nickname"] as? JsonValue.JString)?.value), ref)
    }

    override suspend fun me(sessionToken: String): Me {
        val obj = call(HttpMethod.Get, "/v1/me", sessionToken, null)
        val consents = (obj["consents"] as? JsonValue.JArray)?.items?.map { c ->
            val m = (c as? JsonValue.JObject)?.members ?: throw AuthException(AuthFailure.PROTOCOL)
            ConsentRecord(
                (m["item"] as? JsonValue.JString)?.value ?: throw AuthException(AuthFailure.PROTOCOL),
                (m["version"] as? JsonValue.JString)?.value ?: throw AuthException(AuthFailure.PROTOCOL),
                (m["agreed_at"] as? JsonValue.JNumber)?.lexeme?.toLongOrNull() ?: throw AuthException(AuthFailure.PROTOCOL),
            )
        } ?: throw AuthException(AuthFailure.PROTOCOL)
        val ref = (obj["account_ref"] as? JsonValue.JString)?.value?.takeIf { ACCOUNT_REF.matches(it) }
        return Me((obj["nickname"] as? JsonValue.JString)?.value, consents, ref)
    }

    override suspend fun logout(sessionToken: String) {
        call(HttpMethod.Post, "/v1/auth/logout", sessionToken, null)
    }

    /** Withdrawal. Returns whether Kakao confirmed the unlink (the server data is deleted either way). */
    override suspend fun withdraw(sessionToken: String): Boolean {
        val obj = call(HttpMethod.Delete, "/v1/me", sessionToken, null)
        if (obj["deleted"] != JsonValue.JBool(true)) throw AuthException(AuthFailure.PROTOCOL)
        return obj["kakao_unlinked"] == JsonValue.JBool(true)
    }

    private suspend fun call(method: HttpMethod, path: String, bearer: String?, body: String?): Map<String, JsonValue> =
        relayJsonCall(client, base, timeout, method, path, bearer, body, maxBody = 16L * 1024, allowEmpty = false)!!
}

/**
 * One JSON call to the relay. Returns the response object, or null for an empty 2xx body when [allowEmpty] (204).
 * Error bodies are read only for their error code. Nothing is logged.
 */
private suspend fun relayJsonCall(
    client: HttpClient,
    base: String,
    timeout: Duration,
    method: HttpMethod,
    path: String,
    bearer: String?,
    body: String?,
    maxBody: Long,
    allowEmpty: Boolean,
): Map<String, JsonValue>? {
    val (status, text) = try {
        withTimeout(timeout) {
            client.prepareRequest {
                this.method = method
                url(base + path)
                if (bearer != null) header("Authorization", "Bearer $bearer")
                header("Accept", "application/json")
                if (body != null) setBody(TextContent(body, ContentType.Application.Json))
            }.execute { response ->
                response.status.value to runCatching { response.bodyAsChannel().readRemaining(maxBody).readString() }.getOrNull()
            }
        }
    } catch (e: TimeoutCancellationException) {
        throw AuthException(AuthFailure.NETWORK, e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw AuthException(AuthFailure.NETWORK, e)
    }
    val obj = text?.let { runCatching { StrictJson.parse(it) as? JsonValue.JObject }.getOrNull() }?.members
    if (status in 200..299) {
        if (obj != null) return obj
        if (allowEmpty && text.isNullOrEmpty()) return null
        throw AuthException(AuthFailure.PROTOCOL)
    }
    val code = ((obj?.get("error") as? JsonValue.JObject)?.members?.get("code") as? JsonValue.JString)?.value
    throw AuthException(
        when {
            code == "consent_version_outdated" || status == 409 -> AuthFailure.CONSENT_OUTDATED
            code == "consent_required" || status == 403 -> AuthFailure.CONSENT_REQUIRED
            code == "unauthorized" || status == 401 -> AuthFailure.UNAUTHORIZED
            code == "rate_limited" || status == 429 -> AuthFailure.RATE_LIMITED
            status == 404 -> AuthFailure.NOT_FOUND
            status == 400 || status == 413 -> AuthFailure.REJECTED
            else -> AuthFailure.SERVER
        },
    )
}

/**
 * The relay's health-data routes (relay/src/data.ts, cloud-history) on the same approved client and host as
 * [AuthApi]. Kept in this file because it is the one account/data network file the network check allows.
 */
@OptIn(ExperimentalTime::class)
class CloudApi(
    config: RelayConfig,
    private val client: HttpClient,
    private val timeout: Duration = 20.seconds,
) : CloudBackend {
    private val base = config.baseUrl.trimEnd('/')

    private suspend fun call(method: HttpMethod, path: String, token: String, body: String? = null, maxBody: Long = 64L * 1024) =
        relayJsonCall(client, base, timeout, method, path, token, body, maxBody, allowEmpty = true)

    override suspend fun accountRef(token: String): String {
        val ref = (call(HttpMethod.Get, "/v1/me", token)?.get("account_ref") as? JsonValue.JString)?.value
        if (ref == null || !ACCOUNT_REF.matches(ref)) throw AuthException(AuthFailure.PROTOCOL)
        return ref
    }

    override suspend fun sendEvents(token: String, events: List<SyncEvent>): List<String> {
        val body = StrictJson.write(JsonValue.JObject(linkedMapOf("events" to JsonValue.JArray(events.map(SyncEventCodec::toJson)))))
        val results = (call(HttpMethod.Post, "/v1/sync/events", token, body)?.get("results") as? JsonValue.JArray)?.items
            ?: throw AuthException(AuthFailure.PROTOCOL)
        return results.map { r ->
            ((r as? JsonValue.JObject)?.members?.get("status") as? JsonValue.JString)?.value ?: throw AuthException(AuthFailure.PROTOCOL)
        }
    }

    override suspend fun records(token: String): CloudRecords {
        val obj = call(HttpMethod.Get, "/v1/sync/records?schema=1.1", token, maxBody = 4L * 1024 * 1024) ?: throw AuthException(AuthFailure.PROTOCOL)
        return try {
            CloudRecords(
                records = (obj["records"] as JsonValue.JArray).items.map(SyncEventCodec::fromJson),
                tombstones = (obj["tombstones"] as JsonValue.JArray).items.associate {
                    val m = (it as JsonValue.JObject).members
                    (m["record_id"] as JsonValue.JString).value to (m["last_revision"] as JsonValue.JNumber).lexeme.toLong()
                },
                conditions = (obj["conditions"] as JsonValue.JArray).items.map { (it as JsonValue.JString).value }.toSet(),
            )
        } catch (e: Exception) {
            throw AuthException(AuthFailure.PROTOCOL, e)
        }
    }

    override suspend fun putConditions(token: String, codes: Set<String>) {
        val body = StrictJson.write(JsonValue.JObject(linkedMapOf("codes" to JsonValue.JArray(codes.sorted().map(JsonValue::JString)))))
        call(HttpMethod.Put, "/v1/me/conditions", token, body)
    }

    override suspend fun conversations(token: String): List<JsonValue.JObject> {
        val turns = (call(HttpMethod.Get, "/v1/conversations", token, maxBody = 1024L * 1024)?.get("turns") as? JsonValue.JArray)?.items
            ?: throw AuthException(AuthFailure.PROTOCOL)
        return turns.map { it as? JsonValue.JObject ?: throw AuthException(AuthFailure.PROTOCOL) }
    }

    override suspend fun deleteConversation(token: String, turnId: String) {
        try {
            call(HttpMethod.Delete, "/v1/conversations/$turnId", token)
        } catch (e: AuthException) {
            if (e.reason != AuthFailure.NOT_FOUND) throw e // already gone (or never stored): nothing left to delete
        }
    }

    override suspend fun deleteAllConversations(token: String, before: Instant?, sentAt: Instant) {
        val query = if (before == null) "" else "?before=${before.toEpochMilliseconds()}&sent_at=${sentAt.toEpochMilliseconds()}"
        call(HttpMethod.Delete, "/v1/conversations$query", token)
    }
}
