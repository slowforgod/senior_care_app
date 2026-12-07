package carefull.qa.rules

import carefull.core.hash.Sha256
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson

data class NormalizeRules(val leadingFillers: List<String>, val hallucinations: List<String>)

/** One `emergency[]` entry; [notice] is its optional `notice` code (default `emergency`). */
data class EmergencyPattern(val id: String, val regex: Regex, val notice: FixedNotice = FixedNotice.EMERGENCY)

/** Deterministic refusal patterns, checked type by type in [order]. */
data class RefusalPatterns(val order: List<RefusalType>, val patterns: Map<RefusalType, List<Regex>>) {
    /** First matching type, or null. Also meant for the S12 answer check (spec §8-5). */
    fun match(text: String): RefusalType? =
        order.firstOrNull { type -> patterns.getValue(type).any { it.containsMatchIn(text) } }
}

data class DeidentifyRules(
    val surnames: List<String>,
    val notNames: Set<String>,
    val titles: List<String>,
    val genericHospitals: Set<String>,
    val notPlaces: List<String>,
)

/**
 * KDCA blood-pressure bands for a diagnosis question that states a blood pressure (text-rules.json `blood_pressure`).
 * A pair is preferred; a single value after "혈압"/"수축기" is read as systolic and only compared from
 * [hypertensionSystolic] up (below that, one number says nothing about the band). Readings outside the plausible
 * ranges, or with systolic ≤ diastolic, are ignored (→ the general notice).
 */
class BloodPressureRules(
    private val pair: Regex,
    private val single: Regex,
    private val systolicRange: IntRange,
    private val diastolicRange: IntRange,
    private val veryHighSystolic: Int,
    private val veryHighDiastolic: Int,
    private val hypertensionSystolic: Int,
    private val hypertensionDiastolic: Int,
    private val normalSystolicBelow: Int,
    private val normalDiastolicBelow: Int,
) {
    fun find(text: String): BloodPressureReading? {
        val paired = pair.findAll(text).mapNotNull { m ->
            val systolic = m.groupValues[1].toInt()
            val diastolic = m.groupValues[2].toInt()
            BloodPressureReading(systolic, diastolic)
                .takeIf { systolic in systolicRange && diastolic in diastolicRange && systolic > diastolic }
        }.firstOrNull()
        if (paired != null || pair.containsMatchIn(text)) return paired
        return single.findAll(text).mapNotNull { m ->
            val systolic = m.groupValues[1].toInt()
            BloodPressureReading(systolic, null).takeIf { systolic in systolicRange && systolic >= hypertensionSystolic }
        }.firstOrNull()
    }

    fun notice(reading: BloodPressureReading): FixedNotice {
        val d = reading.diastolic
        return when {
            reading.systolic >= veryHighSystolic || (d != null && d >= veryHighDiastolic) -> FixedNotice.DIAGNOSIS_BP_VERY_HIGH
            reading.systolic >= hypertensionSystolic || (d != null && d >= hypertensionDiastolic) ->
                FixedNotice.DIAGNOSIS_BP_HYPERTENSION
            d != null && reading.systolic < normalSystolicBelow && d < normalDiastolicBelow -> FixedNotice.DIAGNOSIS_BP_NORMAL
            else -> FixedNotice.DIAGNOSIS_BP_BETWEEN
        }
    }
}

data class RefusalExemplar(val type: RefusalType?, val text: String)

/**
 * The three qa-rules files (spec §5): parsed, validated and fingerprinted.
 * [version] goes into `QaTurn.rulesVersion`; it changes whenever any file byte changes.
 */
class QaRules private constructor(
    val normalize: NormalizeRules,
    val emergency: List<EmergencyPattern>,
    val refusal: RefusalPatterns,
    val deidentify: DeidentifyRules,
    val bloodPressure: BloodPressureRules,
    /** Symptom words: a diagnosis refusal without a blood pressure that matches asks for details instead. */
    val symptom: Regex,
    val messages: Map<FixedNotice, String>,
    /** Chunk ids behind a notice, for the source label (only the KDCA-based blood-pressure notices have any). */
    val sources: Map<FixedNotice, List<String>>,
    val exemplars: List<RefusalExemplar>,
    val textRulesVersion: String,
    val sha256: String,
) {
    val version: String get() = "$textRulesVersion+${sha256.take(12)}"

    /** The notice text; blood-pressure notices need the [reading] that chose them. */
    fun message(notice: FixedNotice, reading: BloodPressureReading? = null): String {
        val text = messages.getValue(notice)
        if (notice !in BP_NOTICES) return text
        requireNotNull(reading) { "$notice needs the blood-pressure reading" }
        return text.replace("{reading}", reading.spoken)
    }

    companion object {
        val BP_NOTICES = setOf(
            FixedNotice.DIAGNOSIS_BP_VERY_HIGH, FixedNotice.DIAGNOSIS_BP_HYPERTENSION, FixedNotice.DIAGNOSIS_BP_BETWEEN,
            FixedNotice.DIAGNOSIS_BP_NORMAL,
        )

        fun parse(textRulesJson: String, messagesJson: String, exemplarsJson: String): QaRules {
            try {
                val rules = StrictJson.parse(textRulesJson).obj()
                rules.string("format").expect("carefull-qa-rules/1")
                val messagesRoot = StrictJson.parse(messagesJson).obj()
                messagesRoot.string("format").expect("carefull-qa-messages/1")
                val exemplarsRoot = StrictJson.parse(exemplarsJson).obj()
                exemplarsRoot.string("format").expect("carefull-qa-exemplars/1")

                val normalize = rules.obj("normalize").let {
                    NormalizeRules(it.strings("leading_fillers"), it.strings("hallucinations"))
                }
                val emergency = rules.array("emergency").map { e ->
                    val o = e.obj()
                    val notice = when (val n = o["notice"]) {
                        null -> FixedNotice.EMERGENCY
                        is JsonValue.JString -> FixedNotice.EMERGENCY_NOTICES.firstOrNull { it.code == n.value }
                            ?: throw QaRulesException("emergency notice: ${n.value}")
                        else -> throw QaRulesException("emergency notice")
                    }
                    EmergencyPattern(o.string("id"), Regex(o.string("pattern")), notice)
                }
                val refusalRoot = rules.obj("refusal")
                val order = refusalRoot.strings("order").map { RefusalType.fromCode(it) }
                val patternRoot = refusalRoot.obj("patterns")
                val patterns = order.associateWith { type -> patternRoot.strings(type.code).map { Regex(it) } }
                if (order.toSet() != RefusalType.entries.toSet() - RefusalType.CHECK_FAILED) {
                    throw QaRulesException("refusal.order must list the four refusal types once each")
                }
                if (patternRoot.keys != order.map { it.code }.toSet()) throw QaRulesException("refusal.patterns keys")
                val d = rules.obj("deidentify")
                val deidentify = DeidentifyRules(
                    surnames = d.string("surnames").split('|').filter { it.isNotEmpty() },
                    notNames = d.strings("not_names").toSet(),
                    titles = d.string("titles").split('|').filter { it.isNotEmpty() },
                    genericHospitals = d.strings("generic_hospitals").toSet(),
                    notPlaces = d.strings("not_places"),
                )
                val bp = rules.obj("blood_pressure")
                val bloodPressure = BloodPressureRules(
                    pair = Regex(bp.string("pair_pattern")),
                    single = Regex(bp.string("single_pattern")),
                    systolicRange = bp.intRange("systolic_range"),
                    diastolicRange = bp.intRange("diastolic_range"),
                    veryHighSystolic = bp.obj("very_high_at_least").int("systolic"),
                    veryHighDiastolic = bp.obj("very_high_at_least").int("diastolic"),
                    hypertensionSystolic = bp.obj("hypertension_at_least").int("systolic"),
                    hypertensionDiastolic = bp.obj("hypertension_at_least").int("diastolic"),
                    normalSystolicBelow = bp.obj("normal_below").int("systolic"),
                    normalDiastolicBelow = bp.obj("normal_below").int("diastolic"),
                )
                val symptom = Regex(rules.obj("symptom").string("pattern"))
                val messageRoot = messagesRoot.obj("messages")
                if (messageRoot.keys != FixedNotice.entries.map { it.code }.toSet()) {
                    throw QaRulesException("messages must have exactly ${FixedNotice.entries.map { it.code }}")
                }
                val messages = FixedNotice.entries.associateWith { messageRoot.string(it.code) }
                if (messages.values.any { it.isBlank() }) throw QaRulesException("blank message")
                for (notice in BP_NOTICES) {
                    val text = messages.getValue(notice)
                    if ("{reading}" !in text) throw QaRulesException("${notice.code} needs {reading}")
                }
                val sourceRoot = messagesRoot.obj("sources")
                val sources = sourceRoot.keys.associate { code ->
                    val notice = FixedNotice.entries.firstOrNull { it.code == code } ?: throw QaRulesException("sources: $code")
                    notice to sourceRoot.strings(code)
                }
                if (BP_NOTICES.any { sources[it].isNullOrEmpty() }) throw QaRulesException("blood-pressure notices need sources")
                val exemplars = exemplarsRoot.array("exemplars").map { e ->
                    val o = e.obj()
                    val type = when (val t = o["type"]) {
                        is JsonValue.JNull -> null
                        is JsonValue.JString -> RefusalType.fromCode(t.value).also {
                            if (it == RefusalType.CHECK_FAILED) throw QaRulesException("check_failed exemplar")
                        }
                        else -> throw QaRulesException("exemplar type")
                    }
                    RefusalExemplar(type, o.string("text"))
                }
                val sha = Sha256.hexDigest(
                    listOf(textRulesJson, messagesJson, exemplarsJson)
                        .joinToString("") { Sha256.hexDigest(it.encodeToByteArray()) }.encodeToByteArray(),
                )
                return QaRules(
                    normalize, emergency, RefusalPatterns(order, patterns), deidentify, bloodPressure, symptom, messages, sources, exemplars,
                    rules.string("version"), sha,
                )
            } catch (e: QaRulesException) {
                throw e
            } catch (e: Exception) {
                throw QaRulesException("invalid qa-rules: ${e.message}", e)
            }
        }

        /** The copies compiled into the app (see [BundledQaRules]). */
        fun bundled(): QaRules =
            parse(BundledQaRules.TEXT_RULES_JSON, BundledQaRules.REFUSAL_MESSAGES_JSON, BundledQaRules.REFUSAL_EXEMPLARS_JSON)
    }
}

private fun String.expect(value: String) {
    if (this != value) throw QaRulesException("unexpected format: $this")
}

internal fun JsonValue.obj(): Map<String, JsonValue> =
    (this as? JsonValue.JObject)?.members ?: throw QaRulesException("expected object")

internal fun Map<String, JsonValue>.obj(key: String) = (get(key) ?: throw QaRulesException("missing $key")).obj()

internal fun Map<String, JsonValue>.array(key: String): List<JsonValue> =
    (get(key) as? JsonValue.JArray)?.items ?: throw QaRulesException("expected array: $key")

internal fun Map<String, JsonValue>.string(key: String): String =
    (get(key) as? JsonValue.JString)?.value ?: throw QaRulesException("expected string: $key")

internal fun Map<String, JsonValue>.strings(key: String): List<String> =
    array(key).map { (it as? JsonValue.JString)?.value ?: throw QaRulesException("expected strings: $key") }

internal fun Map<String, JsonValue>.int(key: String): Int =
    (get(key) as? JsonValue.JNumber)?.lexeme?.toIntOrNull() ?: throw QaRulesException("expected integer: $key")

internal fun Map<String, JsonValue>.intRange(key: String): IntRange {
    val bounds = array(key).map { (it as? JsonValue.JNumber)?.lexeme?.toIntOrNull() ?: throw QaRulesException("range: $key") }
    if (bounds.size != 2 || bounds[0] > bounds[1]) throw QaRulesException("range: $key")
    return bounds[0]..bounds[1]
}
