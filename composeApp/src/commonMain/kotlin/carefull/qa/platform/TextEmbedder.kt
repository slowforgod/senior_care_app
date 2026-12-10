package carefull.qa.platform

/**
 * e5 query/passage embedding (spec §4, §10.3). Input is the tokenizer's ids, already prefixed
 * ("query: ") and truncated; output is the attention-mask mean of the last hidden state, L2-normalised.
 *
 * Calls are serialised by the implementation. Any failure throws [EmbeddingException] and never returns a
 * partial vector; the caller turns that into "질의응답 끔" (Disabled).
 */
interface TextEmbedder {
    val dimension: Int

    fun embed(tokenIds: IntArray): FloatArray

    fun close()

    companion object {
        const val DIMENSION = 384
        const val MAX_TOKENS = 512
    }
}

class EmbeddingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Shared input checks so every platform rejects the same inputs. */
fun checkEmbeddingInput(tokenIds: IntArray) {
    if (tokenIds.isEmpty()) throw EmbeddingException("empty input")
    if (tokenIds.size > TextEmbedder.MAX_TOKENS) throw EmbeddingException("too many tokens: ${tokenIds.size}")
    if (tokenIds.any { it < 0 }) throw EmbeddingException("negative token id")
}

/** Mean over [tokens] rows of a row-major hidden state, then L2. Throws on non-finite values or a zero vector. */
fun poolAndNormalize(tokens: Int, dimension: Int, valueAt: (token: Int, dim: Int) -> Float): FloatArray {
    val sum = DoubleArray(dimension)
    for (t in 0 until tokens) for (d in 0 until dimension) sum[d] += valueAt(t, d).toDouble()
    val mean = FloatArray(dimension) { (sum[it] / tokens).toFloat() }
    var square = 0.0
    for (v in mean) square += v.toDouble() * v
    val norm = kotlin.math.sqrt(square)
    if (!norm.isFinite() || norm == 0.0) throw EmbeddingException("invalid hidden state")
    return FloatArray(dimension) { (mean[it] / norm).toFloat() }.also { out ->
        if (out.any { !it.isFinite() }) throw EmbeddingException("non-finite embedding")
    }
}
