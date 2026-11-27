package carefull.qa.integration

import carefull.qa.llm.KtorRelayTransport
import carefull.qa.llm.RelayClient
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.relayHttpClient
import carefull.qa.pipeline.QaPipelineFactory
import carefull.qa.platform.CoreMlTextEmbedder
import carefull.qa.platform.IosAudioCapture
import carefull.qa.platform.IosTextToSpeech
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.WhisperSpeechToText
import carefull.qa.rag.IosRagBundle
import carefull.qa.rag.RagBundleException
import carefull.qa.rules.QaRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import platform.Foundation.NSBundle
import platform.Foundation.NSUUID
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import platform.Foundation.NSLog

/**
 * iOS voice Q&A pieces from the app bundle: `<app>/rag/` (RAG bundle), `e5-emb16.mlmodelc` (Core ML), `whisper/`
 * (Whisper model). [relay] is null until a relay is deployed and configured; then answerable questions end in
 * `unavailable` after the on-device steps and nothing is sent.
 */
object IosQaPlatform {
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var bundleSha = ""

    fun create(relay: RelayConfig?): QaPlatform {
        val rules = QaRules.bundled()
        val started = TimeSource.Monotonic.markNow()
        val pipeline = background.async {
            val bundle = IosRagBundle.load()
            val modelUrl = NSBundle.mainBundle.URLForResource("e5-emb16", withExtension = "mlmodelc")
                ?: throw RagBundleException("e5-emb16.mlmodelc missing from the app")
            val embedder = CoreMlTextEmbedder.load(modelUrl)
            val client = relay?.let { RelayClient(it, KtorRelayTransport(relayHttpClient()), { NSUUID().UUIDString.lowercase() }) }
            QaPipelineFactory.create(bundle, embedder, client, userConditions = { emptyList() }, rules = rules)
                .also { bundleSha = bundle.manifestSha256 }
        }
        // Status only (never question text, paths or keys), so a device run shows whether Q&A came up and how fast.
        pipeline.invokeOnCompletion { e ->
            val ms = started.elapsedNow().inWholeMilliseconds
            NSLog(if (e == null) "QA_PIPELINE ready ms=$ms relay=${relay != null}" else "QA_PIPELINE failed ms=$ms ${e::class.simpleName}")
        }
        val stt = lazy<SpeechToText> {
            val path = (NSBundle.mainBundle.resourcePath ?: "") + "/whisper/ggml-small-q5_1.bin"
            WhisperSpeechToText.load(path)
        }
        return QaPlatform(
            rules = rules,
            pipeline = pipeline,
            bundleSha = { bundleSha },
            online = { true },
            capture = IosAudioCapture(),
            stt = { stt.value },
            tts = IosTextToSpeech(),
        )
    }

    /** Debug launch arguments only (Swift `#if DEBUG`); Release passes nulls. */
    fun relayConfig(url: String?, token: String?): RelayConfig? =
        if (url.isNullOrBlank() || token.isNullOrBlank()) null else runCatching { RelayConfig(url, token) }.getOrNull()
}
