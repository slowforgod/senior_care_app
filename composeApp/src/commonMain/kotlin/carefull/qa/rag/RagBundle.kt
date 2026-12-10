package carefull.qa.rag

import carefull.core.hash.Sha256
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.qa.model.SourceMeta

class RagBundleException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One KDCA chunk from `kdca_chunks.jsonl`. */
data class RagChunk(val chunkId: String, val docId: String, val field: String?, val text: String, val source: SourceMeta)

/**
 * The on-device RAG bundle (spec §4.1, format `carefull-rag/1`). [load] checks every file the app ships against
 * `manifest.json` (sha256 and bytes) before parsing; any mismatch, missing file or parse error throws
 * [RagBundleException] and the caller turns voice Q&A off (T-RAG-4). The ONNX model listed in the manifest is not
 * shipped on iOS (the Core ML conversion is), so it is not read here.
 */
class RagBundle internal constructor(
    val manifestSha256: String,
    val tokenizer: UnigramTokenizer,
    val chunks: List<RagChunk>,
    val bm25: Bm25Index,
    /** chunks.size × dimension, row-major, L2-normalised. */
    val vectors: FloatArray,
    val dimension: Int,
    val topics: RagTopics,
    val queryPrefix: String,
    val maxTokens: Int,
    val pool: Int,
    val top: Int,
    val rrfC: Int,
) {
    companion object {
        const val FORMAT = "carefull-rag/1"
        val SHIPPED_KEYS = listOf("tokenizer", "chunks", "bm25", "vectors", "topics")

        /** [read] returns a bundle file's bytes by file name, or null when it is missing. */
        fun load(read: (String) -> ByteArray?): RagBundle = try {
            parse(read)
        } catch (e: RagBundleException) {
            throw e
        } catch (e: Exception) {
            throw RagBundleException("RAG bundle unreadable: ${e.message}", e)
        }

        private fun parse(read: (String) -> ByteArray?): RagBundle {
            val manifestBytes = read("manifest.json") ?: throw RagBundleException("manifest.json missing")
            val manifest = StrictJson.parse(manifestBytes.decodeToString()).asObj()
            if (manifest.str("format") != FORMAT) throw RagBundleException("unsupported bundle format")
            val files = manifest.field("files").asObj()
            val hashes = manifest.field("sha256").asObj()
            val sizes = manifest.field("bytes").asObj()
            val data = SHIPPED_KEYS.associateWith { key ->
                val name = files.str(key)
                val bytes = read(name) ?: throw RagBundleException("$name missing")
                if (bytes.size.toDouble() != sizes.num(key)) throw RagBundleException("$name size mismatch")
                if (Sha256.hexDigest(bytes) != hashes.str(key)) throw RagBundleException("$name sha256 mismatch")
                bytes
            }
            val vectorsInfo = manifest.field("vectors").asObj()
            val dim = vectorsInfo.num("dim").toInt()
            val retrieval = manifest.field("retrieval").asObj()

            val chunks = data.getValue("chunks").decodeToString().lines().filter { it.isNotBlank() }
                .map { parseChunk(StrictJson.parse(it).asObj()) }
            if (chunks.size != manifest.num("chunks").toInt()) throw RagBundleException("chunk count mismatch")

            val vectors = floatsLittleEndian(data.getValue("vectors"))
            if (vectors.size != chunks.size * dim) throw RagBundleException("vector count mismatch")

            val bm25 = parseBm25(StrictJson.parse(data.getValue("bm25").decodeToString()).asObj(), chunks)
            val topics = RagTopics.parse(StrictJson.parse(data.getValue("topics").decodeToString()).asObj())
            val tokenizer = UnigramTokenizer.fromJson(data.getValue("tokenizer").decodeToString())
            return RagBundle(
                manifestSha256 = Sha256.hexDigest(manifestBytes),
                tokenizer = tokenizer, chunks = chunks, bm25 = bm25, vectors = vectors, dimension = dim,
                topics = topics, queryPrefix = vectorsInfo.str("query_prefix"),
                maxTokens = vectorsInfo.num("max_tokens").toInt(),
                pool = retrieval.num("pool").toInt(), top = retrieval.num("top").toInt(),
                rrfC = retrieval.num("rrf_c").toInt(),
            )
        }

        private fun parseChunk(o: Map<String, JsonValue>): RagChunk {
            val source = o.field("source").asObj()
            val license = source.str("license")
            return RagChunk(
                chunkId = o.str("chunk_id"), docId = o.str("doc_id"), field = o.strOrNull("field"), text = o.str("text"),
                source = SourceMeta(
                    publisher = source.str("publisher"), title = source.str("title"), field = o.strOrNull("field"),
                    updated = source.strOrNull("updated"), retrieved = source.str("retrieved"), license = license,
                    noDerivatives = "제4유형" in license,
                ),
            )
        }

        private fun parseBm25(o: Map<String, JsonValue>, chunks: List<RagChunk>): Bm25Index {
            if (o.str("format") != "carefull-bm25/1" || o.str("tokenizer") != "hangul-bigram+latin-word") {
                throw RagBundleException("unsupported bm25 index")
            }
            val docs = o.field("docs").asArr().map { it.asObj() }
            if (docs.size != chunks.size || o.num("doc_count").toInt() != chunks.size) throw RagBundleException("bm25 doc count mismatch")
            docs.forEachIndexed { i, d ->
                if (d.str("chunk_id") != chunks[i].chunkId || d.str("doc_id") != chunks[i].docId) {
                    throw RagBundleException("bm25 order differs from chunks at $i")
                }
            }
            val postings = HashMap<String, IntArray>()
            for ((term, list) in o.field("postings").asObj()) {
                val pairs = list.asArr()
                postings[term] = IntArray(pairs.size * 2).also { out ->
                    pairs.forEachIndexed { p, pair ->
                        val (n, tf) = pair.asArr()
                        out[2 * p] = (n as JsonValue.JNumber).lexeme.toInt()
                        out[2 * p + 1] = (tf as JsonValue.JNumber).lexeme.toInt()
                    }
                }
            }
            return Bm25Index(
                k1 = o.num("k1"), b = o.num("b"), avgdl = o.num("avgdl"),
                docIds = chunks.map { it.docId }, chunkIds = chunks.map { it.chunkId },
                lengths = IntArray(docs.size) { docs[it].num("length").toInt() }, postings = postings,
            )
        }
    }
}

/** `kdca-topics.json`: condition code → keywords, document → condition codes (content_ingest/scope.py). */
class RagTopics(val keywords: Map<String, List<String>>, val documents: Map<String, Set<String>>) {
    fun mentioned(question: String): Set<String> {
        val text = carefull.qa.rules.nfc(question)
        return keywords.filterValues { words -> words.any { it in text } }.keys
    }

    /** Doc ids to search, or null for no restriction. Unknown user codes are an error, like Python. */
    fun allowedDocs(userTopics: Collection<String>, question: String): Set<String>? {
        val unknown = userTopics.filter { it !in keywords }
        if (unknown.isNotEmpty()) throw IllegalArgumentException("unknown condition codes: ${unknown.sorted()}")
        val wanted = userTopics.toSet() + mentioned(question)
        if (wanted.isEmpty()) return null
        return documents.filterValues { topics -> topics.any { it in wanted } }.keys
    }

    companion object {
        fun parse(o: Map<String, JsonValue>) = RagTopics(
            keywords = o.field("topics").asObj().mapValues { (_, t) ->
                t.asObj().field("keywords").asArr().map { (it as JsonValue.JString).value }
            },
            documents = o.field("documents").asObj().mapValues { (_, v) -> v.asArr().map { (it as JsonValue.JString).value }.toSet() },
        )
    }
}

internal fun floatsLittleEndian(bytes: ByteArray): FloatArray {
    if (bytes.size % 4 != 0) throw RagBundleException("vector file is not float32")
    return FloatArray(bytes.size / 4) { i ->
        val at = i * 4
        Float.fromBits(
            (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                ((bytes[at + 2].toInt() and 0xFF) shl 16) or ((bytes[at + 3].toInt() and 0xFF) shl 24),
        )
    }
}
