package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.onCompletion

/**
 * One line of the relay's POST /v1/checkin/reply answer (relay README "Check-in reply"). The emergency stop line is
 * the `/v1/ask` one; `route` and `general` lines exist only here and on `/v1/ask` respectively.
 */
sealed interface CheckinLine {
    data class Stop(val reason: String, val notice: StopNotice?) : CheckinLine
    /** The reply contains a question: the app sends the same text to `/v1/ask`. */
    data object RouteAsk : CheckinLine
    data class General(val text: String) : CheckinLine
    data object End : CheckinLine
    data class Malformed(val reason: String) : CheckinLine
}

/** Splits the delta stream into lines and parses each one strictly. Same line discipline as [AskLineParser]. */
class CheckinLineParser(private val maxLineChars: Int = 16_000) {
    private val buffer = StringBuilder()
    private var ended = false

    fun push(delta: String): List<CheckinLine> {
        if (ended) return emptyList()
        buffer.append(delta)
        val out = ArrayList<CheckinLine>()
        while (!ended) {
            val nl = buffer.indexOf("\n")
            if (nl < 0) break
            val line = buffer.substring(0, nl).trim()
            buffer.deleteRange(0, nl + 1)
            if (line.isEmpty()) continue
            val parsed = parseLine(line)
            out += parsed
            if (parsed is CheckinLine.End || parsed is CheckinLine.Stop || parsed is CheckinLine.RouteAsk || parsed is CheckinLine.Malformed) ended = true
        }
        if (!ended && buffer.length > maxLineChars) {
            ended = true
            out += CheckinLine.Malformed("line too long")
        }
        return out
    }

    fun finish() {
        buffer.clear()
        ended = true
    }

    companion object {
        /** Only the stop reasons this route can send. */
        val STOP_REASONS = setOf("emergency", "empty")

        fun parseLine(line: String): CheckinLine {
            val obj = try {
                StrictJson.parse(line) as? JsonValue.JObject
            } catch (e: Exception) {
                null
            } ?: return CheckinLine.Malformed("not an object")
            val m = obj.members
            if ((m["t"] as? JsonValue.JString)?.value == "route") {
                val to = (m["to"] as? JsonValue.JString)?.value
                return if (m.keys == setOf("t", "to") && to == "ask") CheckinLine.RouteAsk else CheckinLine.Malformed("bad route")
            }
            return when (val parsed = AskLineParser.parseLine(line)) {
                is AskLine.Stop -> if (parsed.reason in STOP_REASONS) CheckinLine.Stop(parsed.reason, parsed.notice) else CheckinLine.Malformed("bad stop")
                is AskLine.General -> CheckinLine.General(parsed.text)
                AskLine.End -> CheckinLine.End
                else -> CheckinLine.Malformed("unexpected line")
            }
        }
    }
}

/** What the relay decided about a check-in reply. [Failed] never carries the reply text. */
sealed interface CheckinReplyResult {
    /** S5 emergency words: show the notice as the `/v1/ask` emergency stop does. */
    data class Emergency(val notice: StopNotice) : CheckinReplyResult
    /** Nothing was left of the reply after normalisation. */
    data object Empty : CheckinReplyResult
    /** The reply has a question: send the same text through the normal `/v1/ask` path (same turn id). */
    data object RouteToAsk : CheckinReplyResult
    /** The everyday reply, one to a few short lines. */
    data class Everyday(val lines: List<String>) : CheckinReplyResult
    /** Offline, timeout, 401/409/429/400/503, or an answer that was not understood: the app answers locally. */
    data class Failed(val reason: LlmFailureReason) : CheckinReplyResult
}

/** The app's side of POST /v1/checkin/reply. Fail-safe: any trouble is [CheckinReplyResult.Failed], never a medical text. */
class CheckinReplyClient(private val relay: RelayClient) {
    suspend fun reply(request: CheckinReplyRequest): CheckinReplyResult {
        val parser = CheckinLineParser()
        val lines = ArrayList<String>()
        var result: CheckinReplyResult? = null
        fun bad(): CheckinReplyResult = CheckinReplyResult.Failed(LlmFailureReason.PROTOCOL)

        fun apply(line: CheckinLine): Boolean {
            when (line) {
                is CheckinLine.Stop -> result = when {
                    lines.isNotEmpty() -> bad()
                    line.reason == "emergency" && line.notice != null -> CheckinReplyResult.Emergency(line.notice)
                    line.reason == "empty" && line.notice == null -> CheckinReplyResult.Empty
                    else -> bad()
                }
                CheckinLine.RouteAsk -> result = if (lines.isEmpty()) CheckinReplyResult.RouteToAsk else bad()
                is CheckinLine.General ->
                    if (line.text.isBlank() || line.text.length > MAX_LINE_CHARS || lines.size >= MAX_LINES) result = bad() else lines += line.text
                CheckinLine.End -> result = if (lines.isEmpty()) bad() else CheckinReplyResult.Everyday(lines.toList())
                is CheckinLine.Malformed -> result = bad()
            }
            return result == null
        }

        try {
            relay.checkinReply(request)
                .transformWhile<String, Unit> { delta ->
                    var go = true
                    for (line in parser.push(delta)) if (!apply(line)) { go = false; break }
                    go
                }
                .onCompletion { cause -> if (cause == null) parser.finish() }
                .collect {}
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            // a route / stop already decided is kept even if the stream breaks after it
            return result ?: CheckinReplyResult.Failed(e.reason)
        } catch (e: Exception) {
            return result ?: CheckinReplyResult.Failed(LlmFailureReason.NETWORK)
        }
        return result ?: bad()
    }

    private companion object {
        /** The relay's everyday reply is at most 2 sentences and 120 characters (+ the fixed pointer line). */
        const val MAX_LINES = 3
        const val MAX_LINE_CHARS = 300
    }
}
