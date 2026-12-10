package carefull.qa.rag

import carefull.qa.rules.nfc
import kotlin.math.ln

/** content_ingest/bm25.py: hangul-bigram + latin-word tokens, BM25 (k1, b from the index). */
class Bm25Index internal constructor(
    val k1: Double,
    val b: Double,
    val avgdl: Double,
    /** Row = chunk index order. */
    private val docIds: List<String>,
    private val chunkIds: List<String>,
    private val lengths: IntArray,
    /** term → (chunk index, tf) pairs, flattened. */
    private val postings: Map<String, IntArray>,
) {
    val docCount get() = chunkIds.size

    /** `[(chunk_id, score rounded to 4)]` best first; IDF from the whole index, [allow] filters doc ids. */
    fun search(query: String, k: Int, allow: ((String) -> Boolean)?): List<Scored> {
        val counts = LinkedHashMap<String, Int>()
        for (t in tokenize(query)) counts[t] = (counts[t] ?: 0) + 1
        val scores = HashMap<Int, Double>()
        val avg = if (avgdl == 0.0) 1.0 else avgdl
        for ((term, qtf) in counts) {
            val posting = postings[term] ?: continue
            if (posting.isEmpty()) continue
            val df = posting.size / 2
            val idf = ln(1 + (docCount - df + 0.5) / (df + 0.5))
            for (p in 0 until df) {
                val number = posting[2 * p]
                val tf = posting[2 * p + 1].toDouble()
                if (allow != null && !allow(docIds[number])) continue
                val part = idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * lengths[number] / avg))
                scores[number] = (scores[number] ?: 0.0) + part * qtf
            }
        }
        return scores.entries.sortedWith(compareBy<Map.Entry<Int, Double>>({ -it.value }, { it.key }))
            .take(k).map { Scored(chunkIds[it.key], roundTo(it.value, 4)) }
    }

    companion object {
        private val RUN = Regex("[가-힣]+|[a-z0-9]+(?:\\.[0-9]+)?")

        fun tokenize(text: String): List<String> {
            val tokens = ArrayList<String>()
            for (m in RUN.findAll(nfc(text).lowercase())) {
                val run = m.value
                if (run[0] in '가'..'힣') {
                    if (run.length == 1) tokens += run else for (i in 0 until run.length - 1) tokens += run.substring(i, i + 2)
                } else tokens += run
            }
            return tokens
        }
    }
}

data class Scored(val chunkId: String, val score: Double)

/**
 * Python `round(x, n)` (half-to-even). Can differ from Python only when x·10ⁿ lands within one ulp of a .5 tie;
 * golden comparisons allow 1e-3 on scores, and the e5 order uses the 2e-4 near-tie rule (spec §4.4).
 */
internal fun roundTo(x: Double, digits: Int): Double {
    var scale = 1.0
    repeat(digits) { scale *= 10.0 }
    val scaled = x * scale
    val floor = kotlin.math.floor(scaled)
    val frac = scaled - floor
    val r = when {
        frac > 0.5 -> floor + 1
        frac < 0.5 -> floor
        else -> if (floor % 2.0 == 0.0) floor else floor + 1
    }
    return r / scale
}
