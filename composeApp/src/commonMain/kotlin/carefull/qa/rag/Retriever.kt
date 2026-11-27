package carefull.qa.rag

import carefull.qa.model.RetrievedChunk
import carefull.qa.platform.TextEmbedder

/** Every intermediate step of one search, in the shape of `rag-golden.json` items (content_ingest/retrieve.py trace). */
data class RagTrace(
    val mentioned: List<String>,
    val allowedDocs: List<String>?,
    val bm25Terms: List<String>,
    val bm25: List<Scored>,
    val tokenIds: IntArray,
    val queryVector: FloatArray,
    val e5: List<Scored>,
    val top: List<Scored>,
)

/**
 * S8 (spec §4.2): scope → BM25 top 50 and e5 top 50 inside the scope → RRF (c = 60) → top 3.
 *
 * [enabledTopics] is the v1 app filter: chunks of documents mapped only to other conditions are never searched
 * (`setOf("hypertension")` in the app; null = every condition, used by the golden tests to match Python).
 * Documents without a topic mapping stay searchable, as in scope.py.
 */
class Retriever(
    private val bundle: RagBundle,
    private val embedder: TextEmbedder,
    private val enabledTopics: Set<String>? = V1_ENABLED_TOPICS,
) {
    init {
        require(embedder.dimension == bundle.dimension) { "embedder dimension ${embedder.dimension} != ${bundle.dimension}" }
        enabledTopics?.forEach { require(it in bundle.topics.keywords) { "unknown topic $it" } }
    }

    fun search(question: String, userConditions: Collection<String>): List<RetrievedChunk> {
        val byId = bundle.chunks.associateBy { it.chunkId }
        return trace(question, userConditions).top.mapIndexed { i, hit ->
            val chunk = byId.getValue(hit.chunkId)
            RetrievedChunk(chunk.chunkId, chunk.docId, i + 1, hit.score, chunk.text, chunk.source)
        }
    }

    fun trace(question: String, userConditions: Collection<String>): RagTrace {
        val stage = keywordStage(question, userConditions)
        val ids = bundle.tokenizer.encode(bundle.queryPrefix + question, bundle.maxTokens)
        val query = embedder.embed(ids)
        val e5 = denseSearch(query, stage.allow)
        return RagTrace(stage.mentioned, stage.allowedDocs, stage.terms, stage.bm25, ids, query, e5, fuse(stage.bm25, e5))
    }

    /** Scope, filter and BM25: everything before the embedding (golden T-RAG-2 runs this without a model). */
    fun keywordStage(question: String, userConditions: Collection<String>): KeywordStage {
        val topics = bundle.topics
        val allowed = topics.allowedDocs(userConditions, question)
        val scopeAllow: ((String) -> Boolean)? = allowed?.let { set -> { doc -> doc in set || doc !in topics.documents } }
        val enabledAllow: ((String) -> Boolean)? = enabledTopics?.let { on ->
            { doc -> topics.documents[doc]?.any { it in on } ?: true }
        }
        val allow: ((String) -> Boolean)? = when {
            scopeAllow == null -> enabledAllow
            enabledAllow == null -> scopeAllow
            else -> { doc -> scopeAllow(doc) && enabledAllow(doc) }
        }
        return KeywordStage(
            mentioned = topics.mentioned(question).sorted(),
            allowedDocs = allowed?.sorted(),
            terms = Bm25Index.tokenize(question),
            bm25 = bundle.bm25.search(question, bundle.pool, allow),
            allow = allow,
        )
    }

    /** Cosine over the normalised chunk vectors; ties on the 4-digit score go to chunk_id (dense.py). */
    fun denseSearch(query: FloatArray, allow: ((String) -> Boolean)?): List<Scored> {
        val dim = bundle.dimension
        require(query.size == dim)
        val hits = ArrayList<Scored>()
        bundle.chunks.forEachIndexed { row, chunk ->
            if (allow != null && !allow(chunk.docId)) return@forEachIndexed
            var dot = 0.0
            val base = row * dim
            for (d in 0 until dim) dot += bundle.vectors[base + d].toDouble() * query[d]
            hits += Scored(chunk.chunkId, roundTo(dot, 4))
        }
        return hits.sortedWith(compareBy({ -it.score }, { it.chunkId })).take(bundle.pool)
    }

    fun fuse(vararg rankings: List<Scored>): List<Scored> = rrf(rankings.toList(), bundle.top, bundle.rrfC)

    class KeywordStage internal constructor(
        val mentioned: List<String>,
        val allowedDocs: List<String>?,
        val terms: List<String>,
        val bm25: List<Scored>,
        val allow: ((String) -> Boolean)?,
    )

    companion object {
        val V1_ENABLED_TOPICS = setOf("hypertension")
    }
}

/** Reciprocal rank fusion (dense.py `fuse`): score desc, then chunk_id asc, scores rounded to 5 digits. */
fun rrf(rankings: List<List<Scored>>, k: Int, c: Int): List<Scored> {
    val total = LinkedHashMap<String, Double>()
    for (ranking in rankings) ranking.forEachIndexed { i, hit ->
        total[hit.chunkId] = (total[hit.chunkId] ?: 0.0) + 1.0 / (c + i + 1)
    }
    return total.entries.sortedWith(compareBy<Map.Entry<String, Double>>({ -it.value }, { it.key }))
        .take(k).map { Scored(it.key, roundTo(it.value, 5)) }
}
