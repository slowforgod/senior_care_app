package carefull.auth

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.llm.RelayConfig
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

/** [CONSENT_OUTDATED]: the relay no longer accepts this app's consent text version (409): the app must be updated. */
enum class AuthFailure { UNAUTHORIZED, CONSENT_REQUIRED, CONSENT_OUTDATED, RATE_LIMITED, NETWORK, SERVER, PROTOCOL }

class AuthException(val reason: AuthFailure, cause: Throwable? = null) : Exception(reason.name, cause)

data class LoginResponse(val session: StoredSession)

data class ConsentRecord(val item: String, val version: String, val agreedAtMs: Long)

data class Me(val nickname: String?, val consents: List<ConsentRecord>)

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
        if (token.isNullOrBlank() || expires == null || user == null) throw AuthException(AuthFailure.PROTOCOL)
        return LoginResponse(StoredSession(token, expires, (user.members["nickname"] as? JsonValue.JString)?.value))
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
        return Me((obj["nickname"] as? JsonValue.JString)?.value, consents)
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

    private suspend fun call(method: HttpMethod, path: String, bearer: String?, body: String?): Map<String, JsonValue> {
        val (status, text) = try {
            withTimeout(timeout) {
                client.prepareRequest {
                    this.method = method
                    url(base + path)
                    if (bearer != null) header("Authorization", "Bearer $bearer")
                    header("Accept", "application/json")
                    if (body != null) setBody(TextContent(body, ContentType.Application.Json))
                }.execute { response ->
                    response.status.value to runCatching { response.bodyAsChannel().readRemaining(MAX_BODY).readString() }.getOrNull()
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
        if (status in 200..299) return obj ?: throw AuthException(AuthFailure.PROTOCOL)
        val code = ((obj?.get("error") as? JsonValue.JObject)?.members?.get("code") as? JsonValue.JString)?.value
        throw AuthException(
            when {
                code == "consent_version_outdated" || status == 409 -> AuthFailure.CONSENT_OUTDATED
                code == "consent_required" || status == 403 -> AuthFailure.CONSENT_REQUIRED
                code == "unauthorized" || status == 401 -> AuthFailure.UNAUTHORIZED
                code == "rate_limited" || status == 429 -> AuthFailure.RATE_LIMITED
                else -> AuthFailure.SERVER
            },
        )
    }

    private companion object {
        const val MAX_BODY = 16L * 1024
    }
}
