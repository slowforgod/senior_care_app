package carefull.qa.rules

import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Second defence line (spec §5.3-2). Returns a refusal type or null (allow). May throw; the checker fails closed. */
fun interface RefusalClassifier {
    fun classify(text: String): RefusalType?
}

/**
 * S6 (spec §5.3): deterministic patterns, then the conservative classifier; either one refusing refuses.
 * Any exception, or a check that took longer than [budget] (300 ms), is `refuse(check_failed)`.
 * The budget is measured after the fact: a slow classifier is not interrupted, its answer is discarded.
 */
class RefusalChecker(
    private val patterns: RefusalPatterns,
    private val classifier: RefusalClassifier,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val budget: Duration = 300.milliseconds,
) {
    fun check(question: NormalizedQuestion): RefusalDecision {
        val started = timeSource.markNow()
        return try {
            patterns.match(question.text)?.let { return RefusalDecision.Refuse(it, RefusalLayer.PATTERN) }
            val classified = classifier.classify(question.text)
            when {
                started.elapsedNow() > budget -> failed()
                classified == RefusalType.CHECK_FAILED -> failed()
                classified != null -> RefusalDecision.Refuse(classified, RefusalLayer.CLASSIFIER)
                else -> RefusalDecision.Allow
            }
        } catch (e: Exception) {
            failed()
        }
    }

    private fun failed() = RefusalDecision.Refuse(RefusalType.CHECK_FAILED, RefusalLayer.FAILURE)
}

/** An exemplar with its e5 `query:` vector (L2-normalised), built at app build time. */
class EmbeddedExemplar(val type: RefusalType?, val vector: FloatArray)

/**
 * Nearest-neighbour classifier over [exemplars] (spec §5.3-2): among the [k] most similar exemplars, if any refusal
 * exemplar has cosine ≥ [threshold], refuse with the most similar such exemplar's type.
 * [embedQuery] must return the L2-normalised e5 vector of "query: " + text (M1 tokenizer + [TextEmbedder]).
 * The threshold is calibrated on the refusal test set (recall 100% first) once real vectors exist.
 */
class NearestNeighborRefusalClassifier(
    private val embedQuery: (String) -> FloatArray,
    private val exemplars: List<EmbeddedExemplar>,
    private val threshold: Float,
    private val k: Int = 5,
) : RefusalClassifier {
    init {
        require(exemplars.isNotEmpty()) { "no exemplars" }
        require(k > 0) { "k must be positive" }
        require(threshold.isFinite()) { "threshold must be finite" }
        val dimension = exemplars.first().vector.size
        require(exemplars.all { it.vector.size == dimension && it.vector.all(Float::isFinite) }) { "bad exemplar vector" }
        require(exemplars.none { it.type == RefusalType.CHECK_FAILED }) { "check_failed is not an exemplar type" }
    }

    override fun classify(text: String): RefusalType? {
        val query = embedQuery(text)
        val dimension = exemplars.first().vector.size
        if (query.size != dimension || query.any { !it.isFinite() }) throw QaRulesException("bad query vector")
        val norm = sqrt(query.fold(0.0) { acc, v -> acc + v.toDouble() * v })
        if (norm < 0.99 || norm > 1.01) throw QaRulesException("query vector is not normalised")
        return exemplars
            .map { it to dot(query, it.vector) }
            .sortedByDescending { it.second }
            .take(k)
            .firstOrNull { (exemplar, score) -> exemplar.type != null && score >= threshold }
            ?.first?.type
    }

    private fun dot(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        for (i in a.indices) sum += a[i].toDouble() * b[i]
        return sum
    }
}
