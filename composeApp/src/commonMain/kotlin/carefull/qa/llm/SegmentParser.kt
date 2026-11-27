package carefull.qa.llm

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson

/** One NDJSON line from the model (spec §7.1a), before the S12 checks. */
sealed interface RawSegment {
    data class Sourced(val ids: List<String>, val text: String) : RawSegment
    data class General(val text: String) : RawSegment
    data class Refuse(val type: String) : RawSegment
    data object End : RawSegment
    /** Not one JSON object of a known shape. [reason] never contains the line's content. */
    data class Malformed(val reason: String) : RawSegment
}

/**
 * Splits the delta stream into complete lines and parses each one strictly: exact key sets, non-empty text and ids.
 * A line is only parsed once its newline has arrived, so the last line of a stream that stops without `end` is never
 * emitted (spec §7.1a: an unterminated answer drops its last line).
 */
class SegmentParser(private val maxLineChars: Int = 2_000) {
    private val buffer = StringBuilder()
    private var ended = false

    fun push(delta: String): List<RawSegment> {
        if (ended) return emptyList()
        buffer.append(delta)
        val out = ArrayList<RawSegment>()
        while (!ended) {
            val nl = buffer.indexOf("\n")
            if (nl < 0) break
            val line = buffer.substring(0, nl).trim()
            buffer.deleteRange(0, nl + 1)
            if (line.isEmpty()) continue
            val segment = parseLine(line)
            out += segment
            if (segment is RawSegment.End || segment is RawSegment.Malformed) ended = true
        }
        if (!ended && buffer.length > maxLineChars) {
            ended = true
            out += RawSegment.Malformed("line too long")
        }
        return out
    }

    /**
     * End of stream. A complete `{"t":"end"}` or `{"t":"refuse",…}` left without its newline still counts (a refusal
     * only ever replaces the answer with a fixed notice, so honouring it cannot let unchecked text through; seen from
     * the real model on 2026-11-27). Any other unterminated content is discarded.
     */
    fun finish(): List<RawSegment> {
        if (ended) return emptyList()
        val tail = buffer.toString().trim()
        buffer.clear()
        ended = true
        if (tail.isEmpty()) return emptyList()
        val last = parseLine(tail)
        return if (last == RawSegment.End || last is RawSegment.Refuse) listOf(last) else emptyList()
    }

    companion object {
        fun parseLine(line: String): RawSegment {
            val parsed = try {
                StrictJson.parse(line)
            } catch (e: Exception) {
                return RawSegment.Malformed("not json")
            }
            val obj = parsed as? JsonValue.JObject ?: return RawSegment.Malformed("not an object")
            val m = obj.members
            val type = (m["t"] as? JsonValue.JString)?.value ?: return RawSegment.Malformed("missing t")
            fun keys(vararg expected: String) = m.keys == expected.toSet()
            fun text(): String? = (m["text"] as? JsonValue.JString)?.value?.trim()?.takeIf { it.isNotEmpty() }
            return when (type) {
                "sourced" -> {
                    val ids = (m["ids"] as? JsonValue.JArray)?.items?.map { (it as? JsonValue.JString)?.value }
                    val text = text()
                    if (!keys("t", "ids", "text") || ids.isNullOrEmpty() || ids.any { it.isNullOrBlank() } || text == null) {
                        RawSegment.Malformed("bad sourced")
                    } else {
                        RawSegment.Sourced(ids.map { it!! }, text)
                    }
                }
                "general" -> {
                    val text = text()
                    if (!keys("t", "text") || text == null) RawSegment.Malformed("bad general") else RawSegment.General(text)
                }
                "refuse" -> {
                    val refuseType = (m["type"] as? JsonValue.JString)?.value
                    if (!keys("t", "type") || refuseType == null) RawSegment.Malformed("bad refuse") else RawSegment.Refuse(refuseType)
                }
                "end" -> if (keys("t")) RawSegment.End else RawSegment.Malformed("bad end")
                else -> RawSegment.Malformed("unknown t")
            }
        }
    }
}
