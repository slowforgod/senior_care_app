package carefull.qa.model

/** One answer sentence shown and read aloud (spec §6, §9). Only segments that passed S12 are ever created. */
sealed interface AnswerSegment {
    data class Sourced(val text: String, val chunkIds: List<String>) : AnswerSegment
    data class General(val text: String) : AnswerSegment
    /** Refusal, scope and error notices; the wording lives in qa-rules, not here. */
    data class Fixed(val kind: FixedKind) : AnswerSegment
}

enum class FixedKind {
    REFUSE_DIAGNOSIS,
    REFUSE_DOSE_CHANGE,
    REFUSE_PERSONAL_DEFICIENCY,
    REFUSE_DOCTOR_JUDGMENT,
    /** A check errored or timed out (fail-closed). */
    CHECK_FAILED,
    OUT_OF_SCOPE,
    /** S12 stopped the answer: "이 답은 안전 기준을 통과하지 못해 보여드리지 않아요". */
    ANSWER_BLOCKED,
    /** The stream ended without its end marker; earlier sentences stay, the rest is missing. */
    ANSWER_INCOMPLETE,
    /** No network, relay/upstream error or timeout: "지금은 답할 수 없어요". */
    UNAVAILABLE,
}
