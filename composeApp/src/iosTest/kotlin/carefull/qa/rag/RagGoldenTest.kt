@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.rag

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.readFileBytes
import carefull.qa.platform.CoreMlTextEmbedder
import carefull.qa.platform.TextEmbedder
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreML.MLModel
import platform.CoreML.compileModelAtURL
import platform.Foundation.NSError
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * T-RAG-1..5 against `build/app-assets/rag-golden.json` (138 questions, Python content_ingest/retrieve.py trace).
 * These read repository files, so they live in iosTest (the Simulator gets CAREFULL_REPO) instead of commonTest,
 * which also runs on the Android emulator where the repository is not reachable.
 */
class RagGoldenTest {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
        ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")
    private val ragDir = "$repo/build/app-assets/rag"
    private val golden by lazy { StrictJson.parse(readFileBytes("$repo/build/app-assets/rag-golden.json").decodeToString()).asObj() }
    private val items by lazy { golden.field("items").asArr().map { Item(it.asObj()) } }

    private fun readBundleFile(name: String): ByteArray? = readFileBytes("$ragDir/$name").takeIf { it.isNotEmpty() }

    private object NoEmbedder : TextEmbedder {
        override val dimension = 384
        override fun embed(tokenIds: IntArray): FloatArray = error("keyword-only test")
        override fun close() {}
    }

    @Test
    fun bundleMatchesGoldenHashes() {
        val manifest = StrictJson.parse(readBundleFile("manifest.json")!!.decodeToString()).asObj()
        assertEquals(StrictJson.write(manifest.field("sha256")), StrictJson.write(golden.field("bundle_sha256")))
        assertEquals(138, items.size)
    }

    /** T-RAG-1 */
    @Test
    fun tokenizerMatchesGoldenExactly() {
        val bundle = shared.bundle
        val cases = golden.field("tokenizer_cases").asArr().map { it.asObj() }
        assertEquals(8, cases.size)
        for (c in cases) {
            assertEquals(ints(c.field("token_ids")).toList(), bundle.tokenizer.encode(c.str("text")).toList(), c.str("text"))
        }
        val failures = items.filter { bundle.tokenizer.encode(bundle.queryPrefix + it.question).toList() != it.tokenIds.toList() }
        assertTrue(failures.isEmpty(), "token_ids differ: ${failures.map { it.key }}")
    }

    /**
     * Extra tokenizer cases from the reference HF tokenizer (scripts/make-tokenizer-extra-fixture.py): all 324 chunks
     * as passages plus NFKC / combining / emoji / control / truncation edge strings. Prints NOT_RUN without the fixture.
     */
    @Test
    fun tokenizerMatchesReferenceOnExtraCases() {
        val bytes = readFileBytes("$repo/build/test-fixtures/rag/tokenizer-extra.json")
        if (bytes.isEmpty()) { println("tokenizer extra cases: NOT_RUN (fixture missing)"); return }
        val tokenizer = shared.bundle.tokenizer
        val cases = StrictJson.parse(bytes.decodeToString()).asArr().map { it.asObj() }
        val failures = cases.filter { tokenizer.encode(it.str("text")).toList() != ints(it.field("token_ids")).toList() }
            .map { it.str("text").take(60) }
        println("tokenizer extra cases: ${cases.size - failures.size}/${cases.size}")
        assertTrue(failures.isEmpty(), "differ: $failures")
    }

    /** T-RAG-2: scope, BM25 and RRF with the golden e5 list as input; dense search from the golden query vector. */
    @Test
    fun keywordScopeAndFusionMatchGolden() {
        val retriever = Retriever(shared.bundle, NoEmbedder, enabledTopics = null)
        val failures = mutableListOf<String>()
        for (item in items) {
            val stage = retriever.keywordStage(item.question, item.userConditions)
            if (stage.terms != item.bm25Terms) failures += "${item.key} terms"
            if (stage.mentioned != item.mentioned) failures += "${item.key} mentioned"
            if (stage.allowedDocs != item.allowedDocs) failures += "${item.key} allowed"
            if (!sameOrder(stage.bm25, item.bm25)) failures += "${item.key} bm25"
            if (!sameOrder(retriever.fuse(stage.bm25, item.e5), item.top)) failures += "${item.key} top"
            val dense = retriever.denseSearch(item.queryVector, stage.allow)
            nearTieProblem(dense, item.e5)?.let { failures += "${item.key} dense: $it" }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    /** T-RAG-3: the whole S8 with the shipped Core ML model (e5-emb16) on the Intel Simulator. */
    @Test
    fun coreMlRetrievalMatchesGolden() {
        val embedder = CoreMlTextEmbedder.load(compile("$repo/build/app-assets/coreml/e5-emb16.mlpackage"))
        try {
            val retriever = Retriever(shared.bundle, embedder, enabledTopics = null)
            val failures = mutableListOf<String>()
            var minCosine = 1.0
            var strictE5 = 0
            for (item in items) {
                val trace = retriever.trace(item.question, item.userConditions)
                val cos = cosine(trace.queryVector, item.queryVector)
                if (cos < minCosine) minCosine = cos
                if (cos < 0.999) failures += "${item.key} cosine $cos"
                nearTieProblem(trace.e5, item.e5)?.let { failures += "${item.key} e5: $it" }
                if (trace.e5.map { it.chunkId } == item.e5.map { it.chunkId }) strictE5++
                if (!sameOrder(trace.top, item.top)) failures += "${item.key} top ${trace.top} vs ${item.top}"
            }
            println("T-RAG-3: min cosine $minCosine, strict e5 order $strictE5/${items.size}, failures ${failures.size}")
            assertTrue(failures.isEmpty(), failures.joinToString("\n"))
        } finally {
            embedder.close()
        }
    }

    /** T-RAG-4 */
    @Test
    fun tamperedOrMissingFilesDisableTheBundle() {
        for (name in listOf("kdca_chunks.jsonl", "kdca_bm25.json", "kdca_e5.f32", "kdca-topics.json", "tokenizer.json")) {
            assertFailsWith<RagBundleException>(name) {
                RagBundle.load { n -> readBundleFile(n)?.let { if (n == name) it.copyOf().also { b -> b[b.size / 2] = (b[b.size / 2] + 1).toByte() } else it } }
            }
            assertFailsWith<RagBundleException>(name) { RagBundle.load { n -> if (n == name) null else readBundleFile(n) } }
        }
        assertFailsWith<RagBundleException> { RagBundle.load { n -> if (n == "manifest.json") null else readBundleFile(n) } }
    }

    /** T-RAG-5: with the v1 filter no chunk of another condition is ever returned, for every golden question. */
    @Test
    fun v1FilterKeepsOnlyHypertension() {
        val bundle = shared.bundle
        val retriever = Retriever(bundle, NoEmbedder)
        val topicsOf = bundle.chunks.associate { it.chunkId to bundle.topics.documents[it.docId] }
        for (item in items) {
            val stage = retriever.keywordStage(item.question, item.userConditions)
            val top = retriever.fuse(stage.bm25, retriever.denseSearch(item.queryVector, stage.allow))
            for (hit in stage.bm25 + top) {
                val topics = topicsOf.getValue(hit.chunkId)
                assertTrue(topics == null || "hypertension" in topics, "${item.key} returned ${hit.chunkId} $topics")
            }
        }
        val hypertension = items.filter { it.userConditions == listOf("hypertension") }
        assertTrue(hypertension.isNotEmpty())
        for (item in hypertension) {
            val stage = retriever.keywordStage(item.question, item.userConditions)
            assertEquals(3, retriever.fuse(stage.bm25, retriever.denseSearch(item.queryVector, stage.allow)).size, item.key)
        }
    }

    // --- helpers ---

    private class Item(o: Map<String, JsonValue>) {
        val key = "${o.str("set")}/${o.str("id")}"
        val question = o.str("question")
        val userConditions = o.field("user_conditions").asArr().map { (it as JsonValue.JString).value }
        val mentioned = o.field("mentioned").asArr().map { (it as JsonValue.JString).value }
        val allowedDocs = (o["allowed_docs"] as? JsonValue.JArray)?.items?.map { (it as JsonValue.JString).value }
        val bm25Terms = o.field("bm25_terms").asArr().map { (it as JsonValue.JString).value }
        val bm25 = scored(o.field("bm25"))
        val tokenIds = ints(o.field("token_ids"))
        val queryVector = o.field("query_vector").asArr().map { (it as JsonValue.JNumber).lexeme.toFloat() }.toFloatArray()
        val e5 = scored(o.field("e5"))
        val top = scored(o.field("top"))
    }

    private companion object {
        val shared by lazy { Shared() }

        class Shared {
            val bundle: RagBundle by lazy {
                val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as String
                RagBundle.load { n -> readFileBytes("$repo/build/app-assets/rag/$n").takeIf { it.isNotEmpty() } }
            }
        }

        fun ints(v: JsonValue) = v.asArr().map { (it as JsonValue.JNumber).lexeme.toInt() }.toIntArray()
        fun scored(v: JsonValue) = v.asArr().map {
            val (id, score) = it.asArr()
            Scored((id as JsonValue.JString).value, (score as JsonValue.JNumber).lexeme.toDouble())
        }

        /** Same chunk ids in the same order, each score within 1e-3 (spec §4.4). */
        fun sameOrder(actual: List<Scored>, expected: List<Scored>) =
            actual.size == expected.size && actual.zip(expected).all { (a, e) -> a.chunkId == e.chunkId && abs(a.score - e.score) <= 1e-3 }

        /** Executor comparison rule (§4.4): scores within 1e-3, order may differ only between chunks within 2e-4. */
        fun nearTieProblem(actual: List<Scored>, expected: List<Scored>): String? {
            if (actual.size != expected.size) return "size ${actual.size} vs ${expected.size}"
            val reference = expected.associate { it.chunkId to it.score }
            for ((i, a) in actual.withIndex()) {
                val ref = reference[a.chunkId]
                if (ref != null && abs(ref - a.score) > 1e-3) return "${a.chunkId} score ${a.score} vs $ref"
                val e = expected[i]
                if (a.chunkId != e.chunkId && abs((ref ?: a.score) - e.score) > 2e-4) return "rank ${i + 1} ${a.chunkId} vs ${e.chunkId}"
            }
            return null
        }

        fun cosine(a: FloatArray, b: FloatArray): Double {
            var dot = 0.0; var na = 0.0; var nb = 0.0
            for (i in a.indices) { dot += a[i].toDouble() * b[i]; na += a[i].toDouble() * a[i]; nb += b[i].toDouble() * b[i] }
            return dot / sqrt(na * nb)
        }

        fun compile(path: String): NSURL = memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            @Suppress("DEPRECATION")
            MLModel.compileModelAtURL(NSURL.fileURLWithPath(path), error.ptr)
                ?: error("compile failed: ${error.value?.localizedDescription}")
        }
    }
}
