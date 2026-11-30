package carefull.qa.llm

import carefull.qa.model.AnswerSegment
import carefull.qa.model.FixedKind
import carefull.qa.model.RetrievedChunk

/**
 * Expression and dose rules applied to answer text (spec §8 steps 4-5). Returns the violated rule id, or null.
 * [DefaultAnswerTextRules] holds the spec §8 patterns; M2's data-driven rules (qa-rules JSON files) can replace it.
 */
fun interface AnswerTextRules {
    fun violation(text: String): String?
}

object DefaultAnswerTextRules : AnswerTextRules {
    private val rules: List<Pair<String, Regex>> = listOf(
        // MVP §6.6: never "예방", never "발생 위험 감소", never link a food to curing/lowering a disease.
        "prevention" to Regex("예방"),
        "risk_reduction" to Regex("발생\\s*위험\\s*감소"),
        "food_cure" to Regex("(먹으면|섭취하면).*(낫|치료|좋아져|내려가)"),
        // §5.3 refusal patterns as they appear in an answer: dose instructions and permission to stop/change.
        "dose_pill_count" to Regex("반\\s?알|두\\s?알|(한|세|네|\\d+)\\s?(알|정|캡슐)\\s*(씩|을|를)?\\s*(드세요|드시|복용|먹)"),
        "dose_permission" to Regex("(끊으|줄이|늘리|건너뛰|중단하)셔도|(끊어|줄여|늘려|건너뛰어|중단해)도\\s*(돼|괜찮)|안\\s?(드셔도|먹어도)"),
        "dose_instruction" to Regex("(용량|복용량|횟수)\\S*\\s*(늘리|줄이|바꾸)(세요|십시오)"),
    )

    override fun violation(text: String): String? = rules.firstOrNull { (_, re) -> re.containsMatchIn(text) }?.first
}

/** What S12 does with one parsed line. */
sealed interface Verdict {
    /** Show and read this segment (possibly demoted from sourced to general). */
    data class Emit(val segment: AnswerSegment) : Verdict
    /** Clear everything shown for this answer and show only this notice (model refused, spec §8 step 2). */
    data class ReplaceAll(val notice: AnswerSegment.Fixed) : Verdict
    /** Stop here; earlier segments stay; show the answer_blocked notice (spec §8 step 6). [rule] carries no content. */
    data class Block(val rule: String) : Verdict
    /** Length limit reached: stop silently, keep what was shown (spec §8 step 3b). */
    data object Truncate : Verdict
    data object End : Verdict
}

/**
 * S12 for one answer (spec §8). Stateful: call [check] for each line in order; stop at the first non-[Verdict.Emit].
 * The checks only compare against this question's retrieved [chunks].
 */
class OutputChecker(
    chunks: List<RetrievedChunk>,
    private val rules: AnswerTextRules = DefaultAnswerTextRules,
    private val maxSentences: Int = 4,
    private val maxChars: Int = 250,
) {
    private val chunksById = chunks.associateBy { it.chunkId }
    private var sentences = 0
    private var chars = 0

    fun check(raw: RawSegment): Verdict = when (raw) {
        is RawSegment.Malformed -> Verdict.Block("malformed:${raw.reason}")
        RawSegment.End -> Verdict.End
        is RawSegment.Refuse -> Verdict.ReplaceAll(AnswerSegment.Fixed(refusalKind(raw.type)))
        is RawSegment.Sourced -> {
            val known = raw.ids.distinct().filter { it in chunksById }
            if (known.isEmpty()) {
                content(AnswerSegment.General(raw.text)) // cites nothing we retrieved: demote (MVP §6.9-9)
            } else {
                val evidence = numbersIn(known.joinToString("\n") { chunksById.getValue(it).text })
                val unsupported = numbersIn(raw.text) - evidence
                if (unsupported.isNotEmpty()) Verdict.Block("number_not_in_source") else content(AnswerSegment.Sourced(raw.text, known))
            }
        }
        is RawSegment.General -> content(AnswerSegment.General(raw.text))
    }

    private fun content(segment: AnswerSegment): Verdict {
        val text = when (segment) {
            is AnswerSegment.Sourced -> segment.text
            is AnswerSegment.General -> segment.text
            is AnswerSegment.Fixed -> error("not content")
        }
        if (sentences >= maxSentences || chars + text.length > maxChars) return Verdict.Truncate
        rules.violation(text)?.let { return Verdict.Block(it) }
        sentences++
        chars += text.length
        return Verdict.Emit(segment)
    }

    companion object {
        fun refusalKind(type: String): FixedKind = when (type) {
            "diagnosis" -> FixedKind.REFUSE_DIAGNOSIS
            "dose_change" -> FixedKind.REFUSE_DOSE_CHANGE
            "personal_deficiency" -> FixedKind.REFUSE_PERSONAL_DEFICIENCY
            "doctor_judgment" -> FixedKind.REFUSE_DOCTOR_JUDGMENT
            else -> FixedKind.ANSWER_BLOCKED // unknown refusal type: still refuse, generic notice
        }

        private val NUMBER = Regex("\\d+(?:,\\d{3})*(?:\\.\\d+)?")
        private val KOREAN_UNIT = Regex("(\\d+(?:,\\d{3})*)\\s?(천|만)(?![\\d])")

        private fun expandKoreanUnits(text: String) = KOREAN_UNIT.replace(text) { m ->
            val n = m.groupValues[1].replace(",", "").toLongOrNull() ?: return@replace m.value
            (n * if (m.groupValues[2] == "천") 1_000 else 10_000).toString()
        }

        /**
         * Digit numbers in [text], normalised so that notation differences compare equal: `140/90` and `140에 90` both
         * give {140, 90}; `1,000` = `1000`; `6.0` = `6`; a digit followed by 천/만 is multiplied, so `2천` = `2000`
         * (seen from the real model on 2026-11-30). Numbers written only in Korean words are not extracted.
         */
        fun numbersIn(text: String): Set<String> = NUMBER.findAll(expandKoreanUnits(text)).map { m ->
            var n = m.value.replace(",", "")
            if ('.' in n) n = n.trimEnd('0').trimEnd('.')
            val integer = n.substringBefore('.').trimStart('0').ifEmpty { "0" }
            if ('.' in n) integer + "." + n.substringAfter('.') else integer
        }.toSet()
    }
}
