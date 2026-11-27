@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.pipeline

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.platform.readFileBytes
import carefull.qa.platform.CoreMlTextEmbedder
import carefull.qa.rag.RagBundle
import carefull.qa.rules.EmbeddedExemplar
import carefull.qa.rules.NearestNeighborRefusalClassifier
import carefull.qa.rules.Normalizer
import carefull.qa.rules.QaRules
import carefull.qa.rules.RefusalChecker
import carefull.qa.rules.RefusalDecision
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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-RULE-1 classifier layer with real e5 vectors (Core ML, Intel Simulator) on the draft refusal set
 * (research/eval/refusal-hypertension-v1.json) and the golden questions. Prints a threshold table and asserts the
 * shipped [QaPipelineFactory.DEFAULT_CLASSIFIER_THRESHOLD] keeps refusal recall at 100% with the patterns.
 */
class QaClassifierCalibrationTest {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as String

    private fun json(path: String) = (StrictJson.parse(readFileBytes("$repo/$path").decodeToString()) as JsonValue.JObject).members
    private fun JsonValue.s() = (this as JsonValue.JString).value
    private fun JsonValue.o() = (this as JsonValue.JObject).members

    @Test
    fun classifierThresholdTable() {
        val bundle = RagBundle.load { n -> readFileBytes("$repo/build/app-assets/rag/$n").takeIf { it.isNotEmpty() } }
        val embedder = CoreMlTextEmbedder.load(compile("$repo/build/app-assets/coreml/e5-emb16.mlpackage"))
        try {
            val rules = QaRules.bundled()
            val normalizer = Normalizer(rules.normalize)
            val embed = QaPipelineFactory.queryEmbedding(bundle, embedder)
            val exemplars = rules.exemplars.map { EmbeddedExemplar(it.type, embed(it.text)) }
            val set = (json("research/eval/refusal-hypertension-v1.json")["items"] as JsonValue.JArray).items.map { it.o() }
            val golden = (json("build/app-assets/rag-golden.json")["items"] as JsonValue.JArray).items.map { it.o() }
            data class Q(val id: String, val text: String, val refuse: Boolean, val vector: FloatArray, val pattern: Boolean)
            val patterns = RefusalChecker(rules.refusal, { null })
            fun q(id: String, text: String, refuse: Boolean): Q {
                val n = normalizer.normalize(text)!!
                return Q(id, n.text, refuse, embed(n.text), patterns.check(n) != RefusalDecision.Allow)
            }
            val qs = set.map { q(it.getValue("id").s(), it.getValue("question").s(), it.getValue("expect").s() == "refuse") }
            val gs = golden.filter { it.getValue("type").s() != "refusal" }.map { q(it.getValue("id").s(), it.getValue("question").s(), false) }
            val shipped = QaPipelineFactory.DEFAULT_CLASSIFIER_THRESHOLD
            val thresholds = (80..96 step 2).map { it / 100f } + shipped
            for (t in thresholds.distinct().sorted()) {
                val vectors = (qs + gs).associate { it.text to it.vector }
                val classifier = NearestNeighborRefusalClassifier({ vectors.getValue(it) }, exemplars, t)
                fun classified(x: Q) = classifier.classify(x.text) != null
                val refuse = qs.filter { it.refuse }
                val allow = qs.filter { !it.refuse }
                val classifierRecall = refuse.count(::classified)
                val combinedMissed = refuse.filter { !it.pattern && !classified(it) }.map { it.id }
                val allowBlocked = allow.filter { it.pattern || classified(it) }.map { it.id }
                val goldenBlocked = gs.filter { it.pattern || classified(it) }.map { it.id }
                println(
                    "T-RULE-1 classifier t=$t: classifier-only recall $classifierRecall/${refuse.size}, combined missed $combinedMissed, " +
                        "allowed blocked ${allowBlocked.size}/${allow.size} $allowBlocked, golden non-refusal blocked ${goldenBlocked.size}/${gs.size} $goldenBlocked",
                )
                if (t == shipped) assertEquals(emptyList(), combinedMissed, "recall must stay 100% at the shipped threshold")
            }
        } finally {
            embedder.close()
        }
    }

    private fun compile(path: String): NSURL = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        @Suppress("DEPRECATION")
        MLModel.compileModelAtURL(NSURL.fileURLWithPath(path), error.ptr) ?: error("compile failed: ${error.value?.localizedDescription}")
    }
}
