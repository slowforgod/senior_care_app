@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import platform.CoreML.MLComputeUnitsCPUOnly
import platform.CoreML.MLDictionaryFeatureProvider
import platform.CoreML.MLModel
import platform.CoreML.MLModelConfiguration
import platform.CoreML.MLMultiArray
import platform.CoreML.MLMultiArrayDataTypeFloat32
import platform.CoreML.MLMultiArrayDataTypeInt32
import platform.CoreML.create
import platform.Foundation.NSError
import platform.Foundation.NSLock
import platform.Foundation.NSNumber
import platform.Foundation.NSURL

/**
 * Core ML e5 (spec §10.3). [compiledModelUrl] points at the compiled `e5-emb16.mlmodelc` in the read-only
 * app bundle. CPU only: the model computes in fp32 and the verified numbers (T-RAG-3) come from the CPU path.
 * One instance owns one MLModel; [embed] and [close] are serialised by a lock.
 */
class CoreMlTextEmbedder private constructor(private var model: MLModel?) : TextEmbedder {
    private val lock = NSLock()
    override val dimension: Int = TextEmbedder.DIMENSION

    override fun embed(tokenIds: IntArray): FloatArray {
        checkEmbeddingInput(tokenIds)
        lock.lock()
        try {
            val loaded = model ?: throw EmbeddingException("embedder closed")
            return predict(loaded, tokenIds)
        } finally {
            lock.unlock()
        }
    }

    override fun close() {
        lock.lock()
        model = null
        lock.unlock()
    }

    private fun predict(loaded: MLModel, tokenIds: IntArray): FloatArray = memScoped {
        val n = tokenIds.size
        val shape = listOf(NSNumber(int = 1), NSNumber(int = n))
        val error = alloc<ObjCObjectVar<NSError?>>()
        fun intArray(fill: (Int) -> Int): MLMultiArray {
            val array = MLMultiArray.create(shape = shape, dataType = MLMultiArrayDataTypeInt32, error = error.ptr)
                ?: throw EmbeddingException("input allocation failed: ${error.value?.localizedDescription}")
            val data = array.dataPointer!!.reinterpret<IntVar>()
            for (i in 0 until n) data[i] = fill(i)
            return array
        }
        val inputs = mapOf<Any?, Any?>(
            "input_ids" to intArray { tokenIds[it] },
            "attention_mask" to intArray { 1 },
            "token_type_ids" to intArray { 0 },
        )
        val provider = MLDictionaryFeatureProvider(dictionary = inputs, error = error.ptr)
        error.value?.let { throw EmbeddingException("input provider failed: ${it.localizedDescription}") }
        val output = loaded.predictionFromFeatures(provider, error = error.ptr)
            ?: throw EmbeddingException("prediction failed: ${error.value?.localizedDescription}")
        val hidden = output.featureValueForName("last_hidden_state")?.multiArrayValue
            ?: throw EmbeddingException("missing last_hidden_state")
        val dims = hidden.shape.map { (it as NSNumber).intValue }
        if (dims != listOf(1, n, dimension) || hidden.dataType != MLMultiArrayDataTypeFloat32) {
            throw EmbeddingException("unexpected hidden state $dims")
        }
        val strides = hidden.strides.map { (it as NSNumber).intValue }
        val data = hidden.dataPointer!!.reinterpret<FloatVar>()
        poolAndNormalize(n, dimension) { t, d -> data[t * strides[1] + d * strides[2]] }
    }

    companion object {
        fun load(compiledModelUrl: NSURL): CoreMlTextEmbedder = memScoped {
            val config = MLModelConfiguration().apply { computeUnits = MLComputeUnitsCPUOnly }
            val error = alloc<ObjCObjectVar<NSError?>>()
            val model = MLModel.modelWithContentsOfURL(compiledModelUrl, configuration = config, error = error.ptr)
                ?: throw EmbeddingException("model load failed: ${error.value?.localizedDescription}")
            CoreMlTextEmbedder(model)
        }
    }
}
