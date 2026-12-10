package carefull.qa.model

/** One RAG result (spec §6). Produced by S8 (qa/rag), consumed by the prompt and output checks. */
data class RetrievedChunk(
    val chunkId: String,
    val docId: String,
    val rank: Int,
    val score: Double,
    val text: String,
    val source: SourceMeta,
)

/** `noDerivatives` is true for KOGL type 4 (every current KDCA chunk). */
data class SourceMeta(
    val publisher: String,
    val title: String,
    val field: String?,
    val updated: String?,
    val retrieved: String,
    val license: String,
    val noDerivatives: Boolean,
)
