package carefull.qa.rules

/** S4 output (spec §3). Never empty; RAG (S8) uses this text, the LLM only ever sees the S9 result. */
data class NormalizedQuestion(val text: String) {
    init {
        require(text.isNotEmpty()) { "normalized question is empty" }
    }
}

/**
 * S5 hit. [patternId] names the matched `emergency[].id` in text-rules.json; [notice] is that entry's notice (one of
 * [FixedNotice.EMERGENCY_NOTICES]).
 */
data class EmergencyHit(val patternId: String, val notice: FixedNotice = FixedNotice.EMERGENCY)

/** S6 refusal types (spec §5.3). [code] is the JSON key used in qa-rules and the test set. */
enum class RefusalType(val code: String) {
    DIAGNOSIS("diagnosis"),
    DOSE_CHANGE("dose_change"),
    PERSONAL_DEFICIENCY("personal_deficiency"),
    DOCTOR_JUDGMENT("doctor_judgment"),
    CHECK_FAILED("check_failed"),
    ;

    companion object {
        fun fromCode(code: String): RefusalType =
            entries.firstOrNull { it.code == code } ?: throw QaRulesException("unknown refusal type: $code")
    }
}

/** Which defence line refused. Kept for QaTrace and the T-RULE-1 report; not shown to the user. */
enum class RefusalLayer { PATTERN, CLASSIFIER, FAILURE }

sealed interface RefusalDecision {
    data object Allow : RefusalDecision
    data class Refuse(val type: RefusalType, val layer: RefusalLayer) : RefusalDecision
}

/** S7 output. [mentionedTopics] are topic codes (kdca-topics.json) named in the question. */
data class ScopeDecision(val inScope: Boolean, val mentionedTopics: Set<String>)

/** S9 output: the only form of the question that may leave the device (spec §2, §5.5). */
data class DeidentifiedText(val text: String)

/** One earlier turn as kept on the device: the question and the answer sentences that were shown. */
data class HistoryTurn(val question: String, val answerSentences: List<String>)

/** S9 output for the earlier turns; same shape, every string de-identified. */
data class DeidentifiedHistory(val turns: List<HistoryTurn>)

/** Fixed notices shown without any external call (refusal-messages.json keys). */
enum class FixedNotice(val code: String) {
    EMERGENCY("emergency"),

    /** Self-harm or suicide words: a warm fixed reply with no phone number (2026-12-08, 현). */
    EMERGENCY_SELF_HARM("emergency_self_harm"),

    /** Vomiting blood or a whole bottle / handful of medicine taken: 119 (2026-12-08, 현). */
    EMERGENCY_BLOOD_OVERDOSE("emergency_blood_overdose"),
    DIAGNOSIS("diagnosis"),

    /** Diagnosis question that only describes a symptom: asks for details instead (2026-11-30, 현). */
    DIAGNOSIS_SYMPTOM("diagnosis_symptom"),

    /** Diagnosis question with a stated blood pressure, compared with the KDCA criteria (2026-11-27, 2026-11-30). */
    DIAGNOSIS_BP_VERY_HIGH("diagnosis_bp_very_high"),
    DIAGNOSIS_BP_HYPERTENSION("diagnosis_bp_hypertension"),
    DIAGNOSIS_BP_BETWEEN("diagnosis_bp_between"),
    DIAGNOSIS_BP_NORMAL("diagnosis_bp_normal"),
    DOSE_CHANGE("dose_change"),
    PERSONAL_DEFICIENCY("personal_deficiency"),
    DOCTOR_JUDGMENT("doctor_judgment"),
    CHECK_FAILED("check_failed"),
    OUT_OF_SCOPE("out_of_scope"),
    ;

    companion object {
        /** The notices an `emergency[]` entry may choose. A detector failure always shows [EMERGENCY]. */
        val EMERGENCY_NOTICES: Set<FixedNotice> = setOf(EMERGENCY, EMERGENCY_SELF_HARM, EMERGENCY_BLOOD_OVERDOSE)

        fun forRefusal(type: RefusalType): FixedNotice = when (type) {
            RefusalType.DIAGNOSIS -> DIAGNOSIS
            RefusalType.DOSE_CHANGE -> DOSE_CHANGE
            RefusalType.PERSONAL_DEFICIENCY -> PERSONAL_DEFICIENCY
            RefusalType.DOCTOR_JUDGMENT -> DOCTOR_JUDGMENT
            RefusalType.CHECK_FAILED -> CHECK_FAILED
        }
    }
}

/** A blood pressure stated in the question: a pair "150에 95" (mmHg), or a systolic value alone ([diastolic] null). */
data class BloodPressureReading(val systolic: Int, val diastolic: Int?) {
    /** How the notice repeats it: "혈압 150에 95" or "수축기 혈압 170". */
    val spoken: String get() = if (diastolic == null) "수축기 혈압 $systolic" else "혈압 ${systolic}에 $diastolic"
}

class QaRulesException(message: String, cause: Throwable? = null) : Exception(message, cause)
