package carefull.core.json

/** Minimal strict JSON tree. Numbers keep their lexeme so integer-ness stays observable. */
sealed interface JsonValue {
    data class JObject(val members: Map<String, JsonValue>) : JsonValue
    data class JArray(val items: List<JsonValue>) : JsonValue
    data class JString(val value: String) : JsonValue
    data class JNumber(val lexeme: String) : JsonValue
    data class JBool(val value: Boolean) : JsonValue
    data object JNull : JsonValue
}

class JsonSyntaxException(message: String) : Exception(message)

/** RFC 8259 parser that rejects duplicate keys, trailing content and non-JSON numbers. */
object StrictJson {
    private const val MAX_DEPTH = 32

    fun parse(text: String): JsonValue {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.readValue(0)
        parser.skipWhitespace()
        if (!parser.atEnd()) throw JsonSyntaxException("trailing content")
        return value
    }

    fun write(value: JsonValue, sb: StringBuilder = StringBuilder()): String {
        when (value) {
            is JsonValue.JNull -> sb.append("null")
            is JsonValue.JBool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.JNumber -> sb.append(value.lexeme)
            is JsonValue.JString -> writeString(value.value, sb)
            is JsonValue.JArray -> {
                sb.append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    write(item, sb)
                }
                sb.append(']')
            }
            is JsonValue.JObject -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.members) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    write(v, sb)
                }
                sb.append('}')
            }
        }
        return sb.toString()
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun atEnd() = i >= s.length

        fun skipWhitespace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun readValue(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) throw JsonSyntaxException("nesting too deep")
            if (atEnd()) throw JsonSyntaxException("unexpected end")
            return when (val c = s[i]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> JsonValue.JString(readString())
                't' -> literal("true", JsonValue.JBool(true))
                'f' -> literal("false", JsonValue.JBool(false))
                'n' -> literal("null", JsonValue.JNull)
                else -> if (c == '-' || c in '0'..'9') readNumber() else throw JsonSyntaxException("unexpected character at $i")
            }
        }

        private fun literal(word: String, value: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) throw JsonSyntaxException("bad literal at $i")
            i += word.length
            return value
        }

        private fun readObject(depth: Int): JsonValue {
            i++
            val members = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (peek() == '}') { i++; return JsonValue.JObject(members) }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw JsonSyntaxException("expected key at $i")
                val key = readString()
                if (members.containsKey(key)) throw JsonSyntaxException("duplicate key")
                skipWhitespace()
                if (peek() != ':') throw JsonSyntaxException("expected ':' at $i")
                i++
                skipWhitespace()
                members[key] = readValue(depth + 1)
                skipWhitespace()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return JsonValue.JObject(members) }
                    else -> throw JsonSyntaxException("expected ',' or '}' at $i")
                }
            }
        }

        private fun readArray(depth: Int): JsonValue {
            i++
            val items = ArrayList<JsonValue>()
            skipWhitespace()
            if (peek() == ']') { i++; return JsonValue.JArray(items) }
            while (true) {
                skipWhitespace()
                items += readValue(depth + 1)
                skipWhitespace()
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return JsonValue.JArray(items) }
                    else -> throw JsonSyntaxException("expected ',' or ']' at $i")
                }
            }
        }

        private fun peek(): Char = if (atEnd()) throw JsonSyntaxException("unexpected end") else s[i]

        private fun readString(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonSyntaxException("unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (atEnd()) throw JsonSyntaxException("unterminated escape")
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw JsonSyntaxException("bad unicode escape")
                                val hex = s.substring(i, i + 4)
                                val code = hex.toIntOrNull(16)
                                if (code == null || hex.any { !it.isLetterOrDigit() }) throw JsonSyntaxException("bad unicode escape")
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> throw JsonSyntaxException("bad escape")
                        }
                    }
                    c < ' ' -> throw JsonSyntaxException("control character in string")
                    else -> sb.append(c)
                }
            }
        }

        private fun readNumber(): JsonValue {
            val start = i
            if (s[i] == '-') i++
            if (atEnd()) throw JsonSyntaxException("bad number")
            if (s[i] == '0') i++
            else if (s[i] in '1'..'9') while (!atEnd() && s[i] in '0'..'9') i++
            else throw JsonSyntaxException("bad number")
            if (!atEnd() && s[i] == '.') {
                i++
                val digits = i
                while (!atEnd() && s[i] in '0'..'9') i++
                if (i == digits) throw JsonSyntaxException("bad number")
            }
            if (!atEnd() && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (!atEnd() && (s[i] == '+' || s[i] == '-')) i++
                val digits = i
                while (!atEnd() && s[i] in '0'..'9') i++
                if (i == digits) throw JsonSyntaxException("bad number")
            }
            return JsonValue.JNumber(s.substring(start, i))
        }
    }
}
