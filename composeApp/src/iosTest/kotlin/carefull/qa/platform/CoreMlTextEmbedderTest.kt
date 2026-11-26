@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.platform

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.readFileBytes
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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * M0 Core ML bridge against the fp32 golden (spec §4.4, T-RAG-3 embedding part) on the real Intel Simulator.
 * Ranking order (e5 top 50 / top 3) is checked again in M1 once the Kotlin retriever exists.
 * Needs CAREFULL_REPO (set by the iosX64Test task) and build/app-assets/{rag,coreml} from the build scripts.
 */
class CoreMlTextEmbedderTest {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
        ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")
    private val embedder by lazy { CoreMlTextEmbedder.load(compile("$repo/build/app-assets/coreml/e5-emb16.mlpackage")) }

    @AfterTest
    fun tearDown() = embedder.close()

    @Test
    fun goldenQueriesMatchPythonReference() {
        val golden = StrictJson.parse(readFileBytes("$repo/build/app-assets/rag-golden.json").decodeToString()).obj()
        val chunkIds = readFileBytes("$repo/build/app-assets/rag/kdca_chunks.jsonl").decodeToString()
            .lines().filter { it.isNotBlank() }.map { (StrictJson.parse(it).obj()["chunk_id"] as JsonValue.JString).value }
        val matrix = floatsLittleEndian(readFileBytes("$repo/build/app-assets/rag/kdca_e5.f32"))
        assertEquals(chunkIds.size * 384, matrix.size)
        val row = chunkIds.withIndex().associate { it.value to it.index }
        val items = (golden["items"] as JsonValue.JArray).items.map { it.obj() }
        assertEquals(138, items.size)
        val failures = mutableListOf<String>()
        var minCosine = 1.0
        for (item in items) {
            val key = "${(item["set"] as JsonValue.JString).value}/${(item["id"] as JsonValue.JString).value}"
            val ids = (item["token_ids"] as JsonValue.JArray).items.map { (it as JsonValue.JNumber).lexeme.toInt() }.toIntArray()
            val expected = (item["query_vector"] as JsonValue.JArray).items.map { (it as JsonValue.JNumber).lexeme.toDouble() }
            val actual = embedder.embed(ids)
            assertEquals(384, actual.size)
            var dot = 0.0
            var norm = 0.0
            for (d in 0 until 384) { dot += actual[d] * expected[d]; norm += expected[d] * expected[d] }
            val cosine = dot / sqrt(norm)
            minCosine = minOf(minCosine, cosine)
            if (cosine < 0.999) failures += "$key cosine $cosine"
            for (hit in (item["e5"] as JsonValue.JArray).items) {
                val pair = (hit as JsonValue.JArray).items
                val id = (pair[0] as JsonValue.JString).value
                val score = (pair[1] as JsonValue.JNumber).lexeme.toDouble()
                val r = row.getValue(id)
                var s = 0.0
                for (d in 0 until 384) s += matrix[r * 384 + d] * actual[d]
                if (abs(s - score) > 1e-3) failures += "$key $id score $s vs $score"
            }
        }
        println("CoreMlTextEmbedderTest: 138 queries, min cosine $minCosine, failures ${failures.size}")
        assertTrue(failures.isEmpty(), failures.take(10).joinToString("\n"))
    }

    @Test
    fun boundaryInputs() {
        assertEquals(384, embedder.embed(IntArray(512) { if (it == 0) 0 else if (it == 511) 2 else 6 }).size)
        assertEquals(384, embedder.embed(intArrayOf(0)).size)
        assertFailsWith<EmbeddingException> { embedder.embed(IntArray(0)) }
        assertFailsWith<EmbeddingException> { embedder.embed(IntArray(513) { 6 }) }
        assertFailsWith<EmbeddingException> { embedder.embed(intArrayOf(0, -1, 2)) }
    }

    @Test
    fun closedEmbedderRefusesWork() {
        embedder.close()
        assertFailsWith<EmbeddingException> { embedder.embed(intArrayOf(0, 6, 2)) }
    }

    private fun compile(path: String): NSURL = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        @Suppress("DEPRECATION")
        MLModel.compileModelAtURL(NSURL.fileURLWithPath(path), error.ptr)
            ?: error("compile failed: ${error.value?.localizedDescription}")
    }

    private fun JsonValue.obj() = (this as JsonValue.JObject).members

    private fun floatsLittleEndian(bytes: ByteArray) = FloatArray(bytes.size / 4) { i ->
        val b = i * 4
        Float.fromBits((bytes[b].toInt() and 0xff) or ((bytes[b + 1].toInt() and 0xff) shl 8) or
            ((bytes[b + 2].toInt() and 0xff) shl 16) or ((bytes[b + 3].toInt() and 0xff) shl 24))
    }
}
