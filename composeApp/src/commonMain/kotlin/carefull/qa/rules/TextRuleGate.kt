package carefull.qa.rules

/** Result of the on-device text rules before any network call (S4 → S5 → S6 → S7 → S9). */
sealed interface GateResult {
    /** Nothing left after S4; the pipeline ends quietly. */
    data object Empty : GateResult

    /** S5 hit (its entry's notice), or S5 itself failed ([hit] null): show the `emergency` safety notice. */
    data class Emergency(val hit: EmergencyHit?) : GateResult

    /**
     * S6 refusal, including `check_failed`. For a diagnosis refusal that states a blood pressure, [reading]
     * is set and the notice compares it with the KDCA criteria instead of the general diagnosis notice; one that only
     * describes a symptom gets [FixedNotice.DIAGNOSIS_SYMPTOM] (follow-up questions) as [readingNotice].
     */
    data class Refused(
        val decision: RefusalDecision.Refuse,
        val reading: BloodPressureReading? = null,
        val readingNotice: FixedNotice? = null,
    ) : GateResult

    /** S7: only topics that are not enabled were mentioned. */
    data class OutOfScope(val mentionedTopics: Set<String>) : GateResult

    /** S9 failed: nothing may be sent (spec §3). Shown as `check_failed`. */
    data object DeidentificationFailed : GateResult

    /**
     * Passed every rule. [question] feeds S8 RAG on the device; only [outboundQuestion] and [outboundHistory]
     * may be put into the LLM request. There is deliberately no field for the user's registered conditions.
     */
    data class Proceed(
        val question: NormalizedQuestion,
        val mentionedTopics: Set<String>,
        val outboundQuestion: DeidentifiedText,
        val outboundHistory: DeidentifiedHistory,
        /** The user is answering the [FixedNotice.DIAGNOSIS_SYMPTOM] follow-up questions (2026-11-30). */
        val symptomDetail: Boolean = false,
    ) : GateResult

    /** The fixed notice for every stop; null for [Proceed] and [Empty]. */
    val notice: FixedNotice?
        get() = when (this) {
            is Emergency -> hit?.notice ?: FixedNotice.EMERGENCY
            is Refused -> readingNotice ?: FixedNotice.forRefusal(decision.type)
            is OutOfScope -> FixedNotice.OUT_OF_SCOPE
            DeidentificationFailed -> FixedNotice.CHECK_FAILED
            is Proceed, Empty -> null
        }
}

/**
 * Runs the text rules in spec order and fails closed at every step: an S4 error refuses as `check_failed`,
 * an S5 error shows the emergency notice, S6 handles its own errors, an S9 error blocks sending.
 * The caller (QaPipeline) may call the relay client only with a [GateResult.Proceed].
 */
class TextRuleGate(
    private val normalizer: Normalizer,
    private val emergency: EmergencyDetector,
    private val refusal: RefusalChecker,
    private val scope: ScopeChecker,
    private val deidentifier: Deidentifier,
    private val bloodPressure: BloodPressureRules,
    private val symptom: Regex? = null,
) {
    /**
     * [symptomFollowUp]: the previous turn ended with the [FixedNotice.DIAGNOSIS_SYMPTOM] questions, so this text is
     * expected to describe symptoms, conditions and medicines. Emergency words still stop it, and dose, deficiency and
     * doctor-judgment refusals still apply; only a diagnosis refusal without a blood pressure and the topic scope are
     * set aside, and the answer is asked not to name a cause (system prompt rule 8).
     */
    fun evaluate(confirmedText: String, history: List<HistoryTurn>, symptomFollowUp: Boolean = false): GateResult {
        val question = try {
            normalizer.normalize(confirmedText) ?: return GateResult.Empty
        } catch (e: Exception) {
            return GateResult.Refused(RefusalDecision.Refuse(RefusalType.CHECK_FAILED, RefusalLayer.FAILURE))
        }
        val hit = try {
            emergency.detect(question)
        } catch (e: Exception) {
            return GateResult.Emergency(null)
        }
        if (hit != null) return GateResult.Emergency(hit)
        when (val decision = refusal.check(question)) {
            is RefusalDecision.Refuse -> {
                val result = refused(decision, question)
                val detail = symptomFollowUp && decision.type == RefusalType.DIAGNOSIS && result.reading == null
                if (!detail) return result
            }
            RefusalDecision.Allow -> Unit
        }
        val scopeDecision = try {
            scope.check(question)
        } catch (e: Exception) {
            return GateResult.Refused(RefusalDecision.Refuse(RefusalType.CHECK_FAILED, RefusalLayer.FAILURE))
        }
        if (!scopeDecision.inScope && !symptomFollowUp) return GateResult.OutOfScope(scopeDecision.mentionedTopics)
        return try {
            GateResult.Proceed(
                question,
                scopeDecision.mentionedTopics,
                deidentifier.deidentify(question.text),
                deidentifier.deidentify(history),
                symptomDetail = symptomFollowUp,
            )
        } catch (e: Exception) {
            GateResult.DeidentificationFailed
        }
    }

    /** A failure here only loses the blood-pressure or symptom detail; the refusal itself stands. */
    private fun refused(decision: RefusalDecision.Refuse, question: NormalizedQuestion): GateResult.Refused {
        if (decision.type != RefusalType.DIAGNOSIS) return GateResult.Refused(decision)
        return try {
            val reading = bloodPressure.find(question.text)
            when {
                reading != null -> GateResult.Refused(decision, reading, bloodPressure.notice(reading))
                symptom?.containsMatchIn(question.text) == true ->
                    GateResult.Refused(decision, readingNotice = FixedNotice.DIAGNOSIS_SYMPTOM)
                else -> GateResult.Refused(decision)
            }
        } catch (e: Exception) {
            GateResult.Refused(decision)
        }
    }

    companion object {
        fun create(
            rules: QaRules,
            classifier: RefusalClassifier,
            topicKeywords: Map<String, List<String>>,
            enabledTopics: Set<String>,
        ) = TextRuleGate(
            Normalizer(rules.normalize),
            EmergencyDetector(rules.emergency),
            RefusalChecker(rules.refusal, classifier),
            ScopeChecker(topicKeywords, enabledTopics),
            Deidentifier(rules.deidentify),
            rules.bloodPressure,
            rules.symptom,
        )
    }
}
