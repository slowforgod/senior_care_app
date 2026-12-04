package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson

/**
 * One line of the relay's POST /v1/ask answer (relay README "Ask"). The relay has already run the text rules,
 * retrieval and the output checks, so every [Sourced] / [General] line is shown as is. The model's own four line
 * types keep [SegmentParser.parseLine]'s strict shapes; [Stop], [Sources] and [Notice] exist only on this endpoint
 * (the model's stream is still parsed by [SegmentParser], where they stay malformed).
 */
sealed interface AskLine {
    /** The gate stopped the question (S4–S7, S9). [notice] is null only for `empty`. */
    data class Stop(val reason: String, val notice: StopNotice?) : AskLine
    /** The 3 retrieved chunks, before any sentence (KOGL source label). */
    data class Sources(val chunks: List<SourceChunk>) : AskLine
    data class Sourced(val ids: List<String>, val text: String) : AskLine
    data class General(val text: String) : AskLine
    /** The model refused; [type] is a refusal type or `answer_blocked`. */
    data class Refuse(val type: String) : AskLine
    /** The output checks stopped the answer (`answer_blocked`) or the model's stream had no end (`answer_incomplete`). */
    data class Notice(val code: String) : AskLine
    data object End : AskLine
    /** [reason] never contains the line's content. */
    data class Malformed(val reason: String) : AskLine
}

data class StopNotice(val code: String, val text: String, val ids: List<String>)

data class SourceChunk(
    val id: String,
    val publisher: String,
    val title: String,
    val section: String?,
    val updated: String?,
    val url: String?,
    val license: String,
)

/** Splits the delta stream into lines (the relay sends one complete line per delta) and parses each strictly. */
class AskLineParser(private val maxLineChars: Int = 16_000) {
    private val buffer = StringBuilder()
    private var ended = false

    fun push(delta: String): List<AskLine> {
        if (ended) return emptyList()
        buffer.append(delta)
        val out = ArrayList<AskLine>()
        while (!ended) {
            val nl = buffer.indexOf("\n")
            if (nl < 0) break
            val line = buffer.substring(0, nl).trim()
            buffer.deleteRange(0, nl + 1)
            if (line.isEmpty()) continue
            val parsed = parseLine(line)
            out += parsed
            if (parsed is AskLine.End || parsed is AskLine.Stop || parsed is AskLine.Malformed) ended = true
        }
        if (!ended && buffer.length > maxLineChars) {
            ended = true
            out += AskLine.Malformed("line too long")
        }
        return out
    }

    /** End of stream: an unterminated last line is discarded (the relay always terminates its lines). */
    fun finish(): List<AskLine> {
        buffer.clear()
        ended = true
        return emptyList()
    }

    companion object {
        val STOP_REASONS = setOf("empty", "emergency", "refused", "out_of_scope")
        val NOTICE_CODES = setOf("answer_blocked", "answer_incomplete")

        fun parseLine(line: String): AskLine {
            val obj = try {
                StrictJson.parse(line) as? JsonValue.JObject
            } catch (e: Exception) {
                null
            } ?: return AskLine.Malformed("not an object")
            val m = obj.members
            return when ((m["t"] as? JsonValue.JString)?.value) {
                "stop" -> stop(m)
                "sources" -> sources(m)
                "notice" -> {
                    val code = (m["code"] as? JsonValue.JString)?.value
                    if (m.keys != setOf("t", "code") || code !in NOTICE_CODES) AskLine.Malformed("bad notice") else AskLine.Notice(code!!)
                }
                else -> when (val raw = SegmentParser.parseLine(line)) {
                    is RawSegment.Sourced -> AskLine.Sourced(raw.ids, raw.text)
                    is RawSegment.General -> AskLine.General(raw.text)
                    is RawSegment.Refuse -> AskLine.Refuse(raw.type)
                    RawSegment.End -> AskLine.End
                    is RawSegment.Malformed -> AskLine.Malformed(raw.reason)
                }
            }
        }

        private fun stop(m: Map<String, JsonValue>): AskLine {
            val reason = (m["reason"] as? JsonValue.JString)?.value
            if (m.keys != setOf("t", "reason", "notice") || reason !in STOP_REASONS) return AskLine.Malformed("bad stop")
            val notice = when (val n = m["notice"]) {
                JsonValue.JNull -> null
                is JsonValue.JObject -> {
                    val code = (n.members["code"] as? JsonValue.JString)?.value
                    val text = (n.members["text"] as? JsonValue.JString)?.value
                    val ids = (n.members["ids"] as? JsonValue.JArray)?.items?.map { (it as? JsonValue.JString)?.value }
                    if (n.members.keys != setOf("code", "text", "ids") || code.isNullOrBlank() || text.isNullOrBlank() ||
                        ids == null || ids.any { it.isNullOrBlank() }
                    ) {
                        return AskLine.Malformed("bad stop notice")
                    }
                    StopNotice(code, text, ids.map { it!! })
                }
                else -> return AskLine.Malformed("bad stop notice")
            }
            if ((notice == null) != (reason == "empty")) return AskLine.Malformed("bad stop notice")
            return AskLine.Stop(reason!!, notice)
        }

        private fun sources(m: Map<String, JsonValue>): AskLine {
            val items = (m["chunks"] as? JsonValue.JArray)?.items
            if (m.keys != setOf("t", "chunks") || items == null) return AskLine.Malformed("bad sources")
            val keys = setOf("id", "publisher", "title", "section", "updated", "url", "license")
            val chunks = items.map { item ->
                val c = (item as? JsonValue.JObject)?.members?.takeIf { it.keys == keys } ?: return AskLine.Malformed("bad sources")
                fun required(k: String) = (c[k] as? JsonValue.JString)?.value?.takeIf { it.isNotBlank() }
                fun optional(k: String): String? = when (val v = c[k]) {
                    JsonValue.JNull -> null
                    is JsonValue.JString -> v.value
                    else -> throw IllegalArgumentException()
                }
                try {
                    SourceChunk(
                        id = required("id") ?: return AskLine.Malformed("bad sources"),
                        publisher = required("publisher") ?: return AskLine.Malformed("bad sources"),
                        title = required("title") ?: return AskLine.Malformed("bad sources"),
                        section = optional("section"),
                        updated = optional("updated"),
                        url = optional("url"),
                        license = required("license") ?: return AskLine.Malformed("bad sources"),
                    )
                } catch (e: IllegalArgumentException) {
                    return AskLine.Malformed("bad sources")
                }
            }
            if (chunks.map { it.id }.toSet().size != chunks.size) return AskLine.Malformed("bad sources")
            return AskLine.Sources(chunks)
        }
    }
}
