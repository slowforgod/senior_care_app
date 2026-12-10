package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One POST to the relay. The only HTTP request shape the app ever makes (spec §7.4, §10.7). */
data class RelayHttpRequest(val url: String, val headers: Map<String, String>, val body: String)

/**
 * HTTP boundary. Production: [KtorRelayTransport]; tests use a fake relay server.
 *
 * Contract: for a 2xx response, emit the response body as decoded UTF-8 text in arbitrary pieces, completing when the
 * body ends. For any other status throw [RelayHttpStatusException] carrying at most the small JSON error body.
 * Connection failures throw any other exception.
 */
fun interface RelayTransport {
    fun postEventStream(request: RelayHttpRequest): Flow<String>
}

/** One question for POST /v1/ask: the confirmed text as spoken or typed; the relay normalizes and de-identifies it. */
data class AskRequest(
    val question: String,
    val history: List<HistoryTurn>,
    val conditions: List<String>,
    val symptomFollowUp: Boolean,
    /** The app's turn id (UUID); with a session the relay stores the answered turn under it (first write wins). */
    val turnId: String? = null,
)

/**
 * One answer to the morning/evening check-in for POST /v1/checkin/reply (relay README "Check-in reply"): the app's
 * turn id, the slot word (`morning` / `night`), the Asia/Seoul day the slot counts for, the question shown and the
 * user's reply.
 */
data class CheckinReplyRequest(val turnId: String, val slot: String, val localDate: String, val prompt: String, val reply: String)

class RelayHttpStatusException(val status: Int, val body: String?) : Exception("relay HTTP $status")

/** [CONSENT_OUTDATED]: the relay no longer accepts the consent text this account agreed to (409, review F12). */
enum class LlmFailureReason { NETWORK, TIMEOUT, UNAUTHORIZED, RATE_LIMITED, BAD_REQUEST, UPSTREAM, PROTOCOL, CONSENT_OUTDATED }

class LlmException(val reason: LlmFailureReason, cause: Throwable? = null) : Exception(reason.name, cause)

/**
 * [sessionToken] returns the signed-in user's relay session (Keychain), read at request time. When it returns a token,
 * that token is sent; otherwise the legacy shared [installToken] (until the app ships login, relay
 * ALLOW_INSTALL_TOKEN). With neither, no request is made (scope AC-A04).
 *
 * [onSessionRejected] is called with the session token when the relay answers 401 to a request that carried it
 * (session expired or deleted on the server), so the app can drop that local session instead of resending it. After
 * such a rejection this config sends nothing (no silent fallback to the install token) until a session token is
 * available again, i.e. the user signs in again.
 *
 * [onConsentOutdated] is called with the session token when `/v1/ask` answers 409 consent_version_outdated (review F12):
 * the app ends that session and shows the consent screen again. Nothing was sent upstream or stored for that question.
 */
class RelayConfig(
    val baseUrl: String,
    val installToken: String = "",
    val onSessionRejected: (sessionToken: String) -> Unit = {},
    val onConsentOutdated: (sessionToken: String) -> Unit = {},
    // last, so `RelayConfig(url, token) { session }` keeps binding the trailing lambda to the session token
    val sessionToken: () -> String? = { null },
) {
    init {
        require(baseUrl.startsWith("https://") || isLoopback(baseUrl)) { "relay must be HTTPS" }
    }

    /** The header to send and, when it is a session token, that token (for [onSessionRejected]). */
    class Bearer(val header: String, val sessionToken: String?)

    @Volatile
    private var sessionWasRejected = false

    /** `Bearer <session token>`, else (unless a session was rejected) `Bearer <install token>`, else null. */
    fun bearer(): Bearer? {
        sessionToken()?.takeIf { it.isNotBlank() }?.let {
            sessionWasRejected = false
            return Bearer("Bearer $it", it)
        }
        if (sessionWasRejected) return null
        return installToken.takeIf { it.isNotBlank() }?.let { Bearer("Bearer $it", null) }
    }

    fun authorization(): String? = bearer()?.header

    /** Call on an HTTP 401 for a request sent with [bearer]; only a session token is reported. */
    fun rejected(bearer: Bearer) {
        val token = bearer.sessionToken ?: return
        sessionWasRejected = true
        onSessionRejected(token)
    }

    /** Call on a 409 consent_version_outdated for a request sent with [bearer]; only a session token is reported. */
    fun consentOutdated(bearer: Bearer) {
        bearer.sessionToken?.let(onConsentOutdated)
    }

    val chatUrl: String get() = baseUrl.trimEnd('/') + "/v1/chat"

    /** Server-side checks and retrieval (relay README "Ask", 2026-12-04): question in, checked answer lines out. */
    val askUrl: String get() = baseUrl.trimEnd('/') + "/v1/ask"

    /** Check-in answer (docs/checkin-plan.md §3): everyday reply, emergency stop, or "send it to /v1/ask". */
    val checkinReplyUrl: String get() = baseUrl.trimEnd('/') + "/v1/checkin/reply"

    /** Answer read-aloud (spec §7.4a): one sentence in, MP3 out. */
    val speechUrl: String get() = baseUrl.trimEnd('/') + "/v1/speech"

    /** Speech recognition (MVP §6.9.1, 2026-12-04): WAV in, `{"text"}` out. */
    val transcribeUrl: String get() = baseUrl.trimEnd('/') + "/v1/transcribe"

    override fun toString() = "RelayConfig(baseUrl=$baseUrl, installToken=***)"

    private companion object {
        /**
         * Plain HTTP only to this device's loopback (a relay run locally with `wrangler dev` for debug testing; the
         * Simulator shares the Mac's loopback). Nothing on loopback leaves the device. Release builds get no relay URL
         * from launch arguments, so this never applies there.
         */
        fun isLoopback(url: String): Boolean {
            if (!url.startsWith("http://")) return false
            val host = url.removePrefix("http://").substringBefore('/').substringBeforeLast(':')
            return host == "127.0.0.1" || host == "localhost"
        }
    }
}

/**
 * S11 (spec §7.4). Sends one [LlmRequest] and yields the text deltas in order. Completes normally only after the
 * relay's `done` event; every other ending throws [LlmException] (fail-closed). Timeouts: first delta 8 s, whole
 * answer 30 s (spec §3).
 */
class RelayClient(
    private val config: RelayConfig,
    private val transport: RelayTransport,
    private val newRequestId: () -> String,
    private val firstDeltaTimeout: Duration = 8.seconds,
    private val totalTimeout: Duration = 30.seconds,
) {
    fun stream(request: LlmRequest): Flow<String> = post(config.chatUrl) { requestBody(newRequestId(), request) }

    /**
     * POST /v1/ask: the relay runs the text rules, retrieval and the output checks and sends one checked NDJSON line
     * per delta ([AskLineParser]). Same SSE framing, timeouts and failures as [stream].
     */
    fun ask(request: AskRequest): Flow<String> = post(config.askUrl) { askBody(newRequestId(), request) }

    /** POST /v1/checkin/reply: the same framing, timeouts and failures as [ask]; lines are read by [CheckinLineParser]. */
    fun checkinReply(request: CheckinReplyRequest): Flow<String> = post(config.checkinReplyUrl) { checkinBody(newRequestId(), request) }

    private fun post(url: String, body: () -> String): Flow<String> = channelFlow {
        val bearer = config.bearer() ?: throw LlmException(LlmFailureReason.UNAUTHORIZED)
        val http = RelayHttpRequest(
            url = url,
            headers = mapOf(
                "Authorization" to bearer.header,
                "Content-Type" to "application/json",
                "Accept" to "text/event-stream",
            ),
            body = body(),
        )
        val firstDelta = CompletableDeferred<Unit>()
        val watchdog = launch {
            delay(firstDeltaTimeout)
            if (!firstDelta.isCompleted) throw LlmException(LlmFailureReason.TIMEOUT)
        }
        try {
            withTimeout(totalTimeout) {
                val sse = SseParser()
                var done = false
                suspend fun handle(payloads: List<String>) {
                    for (payload in payloads) {
                        if (done) return
                        when (val event = parseRelayEvent(payload)) {
                            is RelayEvent.Delta -> {
                                firstDelta.complete(Unit)
                                send(event.text)
                            }
                            RelayEvent.Done -> done = true
                            is RelayEvent.Error -> throw LlmException(mapErrorCode(event.code))
                        }
                    }
                }
                transport.postEventStream(http).collect { piece -> handle(sse.push(piece)) }
                handle(sse.finish())
                if (!done) throw LlmException(LlmFailureReason.PROTOCOL)
            }
        } catch (e: TimeoutCancellationException) {
            throw LlmException(LlmFailureReason.TIMEOUT, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: RelayHttpStatusException) {
            if (e.status == 401) config.rejected(bearer)
            val reason = mapStatus(e.status, e.body)
            if (reason == LlmFailureReason.CONSENT_OUTDATED) config.consentOutdated(bearer)
            throw LlmException(reason, e)
        } catch (e: Exception) {
            throw LlmException(LlmFailureReason.NETWORK, e)
        } finally {
            watchdog.cancel()
        }
    }

    private sealed interface RelayEvent {
        data class Delta(val text: String) : RelayEvent
        data object Done : RelayEvent
        data class Error(val code: String) : RelayEvent
    }

    private fun parseRelayEvent(payload: String): RelayEvent {
        val parsed: JsonValue? = try {
            StrictJson.parse(payload)
        } catch (e: Exception) {
            null
        }
        val obj = parsed as? JsonValue.JObject ?: throw LlmException(LlmFailureReason.PROTOCOL)
        val m = obj.members
        (m["delta"] as? JsonValue.JString)?.let { return RelayEvent.Delta(it.value) }
        if (m["done"] == JsonValue.JBool(true)) return RelayEvent.Done
        val error = m["error"] as? JsonValue.JObject
        if (error != null) return RelayEvent.Error((error.members["code"] as? JsonValue.JString)?.value ?: "")
        throw LlmException(LlmFailureReason.PROTOCOL)
    }

    private fun mapErrorCode(code: String) = when (code) {
        "upstream_timeout" -> LlmFailureReason.TIMEOUT
        "rate_limited" -> LlmFailureReason.RATE_LIMITED
        "bad_request" -> LlmFailureReason.BAD_REQUEST
        "unauthorized" -> LlmFailureReason.UNAUTHORIZED
        "consent_version_outdated" -> LlmFailureReason.CONSENT_OUTDATED
        else -> LlmFailureReason.UPSTREAM
    }

    private fun mapStatus(status: Int, body: String?): LlmFailureReason {
        val code = body?.let {
            runCatching {
                ((StrictJson.parse(it) as JsonValue.JObject).members["error"] as JsonValue.JObject).members["code"] as JsonValue.JString
            }.getOrNull()?.value
        }
        if (code != null) return mapErrorCode(code)
        return when (status) {
            400 -> LlmFailureReason.BAD_REQUEST
            401, 403 -> LlmFailureReason.UNAUTHORIZED
            429 -> LlmFailureReason.RATE_LIMITED
            else -> LlmFailureReason.UPSTREAM
        }
    }

    companion object {
        /**
         * `{"request_id","turn_id"?,"question","history","conditions","symptom_follow_up"}` and nothing else (the relay
         * rejects extra keys). [AskRequest.conditions] is always empty from the app (2026-12-08): the relay no longer uses registered conditions.
         */
        fun askBody(requestId: String, request: AskRequest): String = StrictJson.write(
            JsonValue.JObject(
                linkedMapOf(
                    "request_id" to JsonValue.JString(requestId),
                    *(request.turnId?.let { arrayOf("turn_id" to JsonValue.JString(it)) } ?: emptyArray()),
                    "question" to JsonValue.JString(request.question),
                    "history" to JsonValue.JArray(
                        request.history.map {
                            JsonValue.JObject(
                                linkedMapOf(
                                    "question" to JsonValue.JString(it.question),
                                    "answer" to JsonValue.JArray(it.answerSentences.map(JsonValue::JString)),
                                ),
                            )
                        },
                    ),
                    "conditions" to JsonValue.JArray(request.conditions.map(JsonValue::JString)),
                    "symptom_follow_up" to JsonValue.JBool(request.symptomFollowUp),
                ),
            ),
        )

        /** `{"request_id","turn_id","slot","local_date","prompt","reply"}` and nothing else (the relay rejects extra keys). */
        fun checkinBody(requestId: String, request: CheckinReplyRequest): String = StrictJson.write(
            JsonValue.JObject(
                linkedMapOf(
                    "request_id" to JsonValue.JString(requestId),
                    "turn_id" to JsonValue.JString(request.turnId),
                    "slot" to JsonValue.JString(request.slot),
                    "local_date" to JsonValue.JString(request.localDate),
                    "prompt" to JsonValue.JString(request.prompt),
                    "reply" to JsonValue.JString(request.reply),
                ),
            ),
        )

        /** `{"request_id","messages","stream":true}` and nothing else (the relay rejects extra keys). */
        fun requestBody(requestId: String, request: LlmRequest): String = StrictJson.write(
            JsonValue.JObject(
                linkedMapOf(
                    "request_id" to JsonValue.JString(requestId),
                    "messages" to JsonValue.JArray(
                        request.messages.map {
                            JsonValue.JObject(
                                linkedMapOf(
                                    "role" to JsonValue.JString(it.role.wire),
                                    "content" to JsonValue.JString(it.content),
                                ),
                            )
                        },
                    ),
                    "stream" to JsonValue.JBool(true),
                ),
            ),
        )
    }
}

/** Incremental `text/event-stream` parser; returns each event's joined `data:` payload. */
class SseParser {
    private val buffer = StringBuilder()
    private val data = ArrayList<String>()

    fun push(text: String): List<String> {
        buffer.append(text)
        val out = ArrayList<String>()
        while (true) {
            val nl = buffer.indexOf("\n")
            if (nl < 0) break
            var line = buffer.substring(0, nl)
            buffer.deleteRange(0, nl + 1)
            if (line.endsWith("\r")) line = line.dropLast(1)
            when {
                line.isEmpty() -> {
                    if (data.isNotEmpty()) out += data.joinToString("\n")
                    data.clear()
                }
                line.startsWith("data:") -> data += line.removePrefix("data:").removePrefix(" ")
                else -> Unit // comments and other fields are ignored
            }
        }
        if (buffer.length > MAX_LINE) throw LlmException(LlmFailureReason.PROTOCOL)
        return out
    }

    fun finish(): List<String> {
        val out = push("\n").toMutableList()
        if (data.isNotEmpty()) out += data.joinToString("\n")
        data.clear()
        return out
    }

    private companion object {
        const val MAX_LINE = 64 * 1024
    }
}
