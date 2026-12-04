package carefull.qa.llm

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentType
import io.ktor.http.ContentType
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.io.readByteArray
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.io.readString

/**
 * [RelayTransport] on the approved HTTP client (spec §10.7, §12.3). The only HTTP code in the app; the host is the
 * relay URL from [RelayConfig]. Streams the event-stream body line by line (each line re-terminated with "\n").
 */
class KtorRelayTransport(private val client: HttpClient) : RelayTransport {
    override fun postEventStream(request: RelayHttpRequest): Flow<String> = channelFlow {
        // execute{} runs the body on the engine's dispatcher, so a plain flow{} emit would break the flow invariant
        client.preparePost(request.url) {
            for ((name, value) in request.headers) {
                if (!name.equals("Content-Type", ignoreCase = true)) header(name, value)
            }
            // Content-Type travels with the body (the client rejects it as a plain header)
            setBody(TextContent(request.body, ContentType.Application.Json))
        }.execute { response ->
            val channel = response.bodyAsChannel()
            if (!response.status.isSuccess()) {
                // our relay's error body is a tiny JSON; never read more than that
                val body = runCatching { channel.readRemaining(MAX_ERROR_BODY).readString() }.getOrNull()
                throw RelayHttpStatusException(response.status.value, body)
            }
            while (true) {
                val line = channel.readUTF8Line(MAX_LINE) ?: break
                send(line + "\n")
            }
        }
    }

    private companion object {
        const val MAX_ERROR_BODY = 1024L
        const val MAX_LINE = 64 * 1024
    }
}

/**
 * [RelayAudioTransport] on the same approved client and relay host. Reads at most [MAX_AUDIO] bytes and only an
 * `audio/mpeg` body; anything else is a [RelayHttpStatusException] or [IllegalStateException].
 */
class KtorRelayAudioTransport(private val client: HttpClient) : RelayAudioTransport {
    override suspend fun postForAudio(request: RelayHttpRequest): ByteArray =
        client.preparePost(request.url) {
            for ((name, value) in request.headers) {
                if (!name.equals("Content-Type", ignoreCase = true)) header(name, value)
            }
            setBody(TextContent(request.body, ContentType.Application.Json))
        }.execute { response ->
            val channel = response.bodyAsChannel()
            if (!response.status.isSuccess()) {
                val body = runCatching { channel.readRemaining(1024L).readString() }.getOrNull()
                throw RelayHttpStatusException(response.status.value, body)
            }
            check(response.contentType()?.match(ContentType.Audio.MPEG) == true) { "not audio" }
            val bytes = channel.readRemaining(MAX_AUDIO + 1).readByteArray()
            check(bytes.isNotEmpty() && bytes.size <= MAX_AUDIO) { "bad audio size" }
            bytes
        }

    private companion object {
        /** A long answer sentence is well under 200 KB of MP3. */
        const val MAX_AUDIO = 2L * 1024 * 1024
    }
}

/**
 * [RelayUploadTransport] on the same approved client and relay host: the body goes from memory as one byte array (no
 * file). Reads at most [MAX_JSON] bytes of the JSON answer.
 */
class KtorRelayUploadTransport(private val client: HttpClient) : RelayUploadTransport {
    override suspend fun postBytes(request: RelayHttpRequest, body: ByteArray, contentType: String): String =
        client.preparePost(request.url) {
            for ((name, value) in request.headers) {
                if (!name.equals("Content-Type", ignoreCase = true)) header(name, value)
            }
            setBody(ByteArrayContent(body, ContentType.parse(contentType)))
        }.execute { response ->
            val channel = response.bodyAsChannel()
            if (!response.status.isSuccess()) {
                val error = runCatching { channel.readRemaining(1024L).readString() }.getOrNull()
                throw RelayHttpStatusException(response.status.value, error)
            }
            val bytes = channel.readRemaining(MAX_JSON + 1).readByteArray()
            check(bytes.size <= MAX_JSON) { "answer too large" }
            bytes.decodeToString()
        }

    private companion object {
        /** A 30 s question is a few hundred bytes of JSON. */
        const val MAX_JSON = 16L * 1024
    }
}

/** No redirects (the relay host is the only allowed host); non-2xx is handled by the transport. */
fun relayHttpClient(engine: HttpClientEngine = relayHttpEngine()): HttpClient = HttpClient(engine) {
    followRedirects = false
    expectSuccess = false
}

/** Darwin on iOS, OkHttp on Android. */
expect fun relayHttpEngine(): HttpClientEngine
