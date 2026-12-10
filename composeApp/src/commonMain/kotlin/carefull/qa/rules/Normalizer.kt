package carefull.qa.rules

/**
 * S4 (spec §5.1): NFC → Whisper hallucination phrases removed → whitespace collapsed and trimmed → leading
 * fillers ("음", "어", "저기", "그" + space) removed. Repeated to a fixed point, so it is idempotent.
 */
class Normalizer(rules: NormalizeRules) {
    private val hallucination: Regex? = rules.hallucinations
        .sortedByDescending { it.length }
        .takeIf { it.isNotEmpty() }
        ?.joinToString("|") { phrase -> phrase.trim().split(SPACE).joinToString(SPACE_PATTERN) { escape(it) } }
        ?.let { Regex("(?:$it)[.!~]*") }
    private val leadingFiller: Regex? = rules.leadingFillers.takeIf { it.isNotEmpty() }
        ?.let { Regex("^(?:${it.joinToString("|")})[\\s\\u00A0\\u3000,.~]+") }

    /** Null when nothing is left (the pipeline ends, spec §3). */
    fun normalize(text: String): NormalizedQuestion? {
        var current = text
        repeat(MAX_PASSES) {
            val next = pass(current)
            if (next == current) return current.takeIf { it.isNotEmpty() }?.let(::NormalizedQuestion)
            current = next
        }
        throw QaRulesException("normalization did not settle")
    }

    private fun pass(input: String): String {
        var s = nfc(input)
        if (hallucination != null) s = hallucination.replace(s, " ")
        s = SPACE.replace(s, " ").trim()
        if (leadingFiller != null) {
            while (true) {
                val m = leadingFiller.find(s) ?: break
                if (m.range.last + 1 >= s.length) break // a filler alone stays: it is the whole question
                s = s.substring(m.range.last + 1)
            }
        }
        return s
    }

    private companion object {
        const val MAX_PASSES = 8
        val SPACE = Regex("[\\s\\u00A0\\u3000]+")
        const val SPACE_PATTERN = "[\\s\\u00A0\\u3000]*"
        private const val META = "\\^$.|?*+()[]{}"

        fun escape(literal: String) = buildString { literal.forEach { if (it in META) append('\\'); append(it) } }
    }
}
