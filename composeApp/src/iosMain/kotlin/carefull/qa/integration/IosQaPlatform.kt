package carefull.qa.integration

import carefull.qa.llm.KtorRelayAudioTransport
import carefull.qa.llm.KtorRelayTransport
import carefull.qa.llm.RelayClient
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.RelaySpeechClient
import carefull.qa.speech.CloudTextToSpeech
import carefull.qa.platform.DeviceSentenceSpeaker
import carefull.qa.platform.IosClipPlayer
import carefull.qa.platform.TextToSpeech
import carefull.qa.llm.relayHttpClient
import carefull.qa.pipeline.QaPipelineFactory
import carefull.qa.platform.CoreMlIntegrity
import carefull.qa.platform.CoreMlTextEmbedder
import carefull.qa.platform.IosAudioCapture
import carefull.qa.platform.IosNetworkMonitor
import carefull.qa.platform.IosTextToSpeech
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.WhisperSpeechToText
import carefull.qa.rag.IosRagBundle
import carefull.qa.rag.RagBundleException
import carefull.qa.rules.QaRules
import carefull.qa.ui.RegisteredConditions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import platform.Foundation.NSBundle
import platform.Foundation.NSProcessInfo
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

    private val network by lazy { IosNetworkMonitor() }

    fun create(relay: RelayConfig?): QaPlatform {
        val rules = QaRules.bundled()
        val net = network // start watching the network path now, before the first question
        val conditions = RegisteredConditions()
        val started = TimeSource.Monotonic.markNow()
        val pipeline = background.async {
            val bundle = IosRagBundle.load()
            val modelUrl = NSBundle.mainBundle.URLForResource("e5-emb16", withExtension = "mlmodelc")
                ?: throw RagBundleException("e5-emb16.mlmodelc missing from the app")
            val digest = NSBundle.mainBundle.pathForResource("e5-emb16.mlmodelc", ofType = "sha256")
                ?: throw RagBundleException("e5-emb16.mlmodelc.sha256 missing from the app")
            CoreMlIntegrity.verify(modelUrl.path ?: throw RagBundleException("bad model path"), digest)
            val embedder = CoreMlTextEmbedder.load(modelUrl)
            val client = relay?.let { RelayClient(it, KtorRelayTransport(relayHttpClient()), { NSUUID().UUIDString.lowercase() }) }
            QaPipelineFactory.create(bundle, embedder, client, userConditions = { conditions.codes }, rules = rules)
                .also { bundleSha = bundle.manifestSha256 }
        }
        // Status only (never question text, paths or keys), so a device run shows whether Q&A came up and how fast.
        pipeline.invokeOnCompletion { e ->
            val ms = started.elapsedNow().inWholeMilliseconds
            NSLog(if (e == null) "QA_PIPELINE ready ms=$ms relay=${relay != null}" else "QA_PIPELINE failed ms=$ms ${e::class.simpleName}")
        }
        val stt = lazy<SpeechToText> {
            val path = (NSBundle.mainBundle.resourcePath ?: "") + "/whisper/ggml-small-q5_1.bin"
            // Metal on a real iPhone; the Simulator's Metal path crashes ggml (SIGILL on this Intel Mac, 2026-11-30).
            val simulator = NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
            WhisperSpeechToText.load(path, useGpu = !simulator)
        }
        return QaPlatform(
            rules = rules,
            pipeline = pipeline,
            bundleSha = { bundleSha },
            online = { net.isOnline() },
            capture = IosAudioCapture(),
            stt = { stt.value },
            tts = answerVoice(relay),
            conditions = conditions,
        )
    }

    /**
     * Answers are read with the relay's cloud voice when a relay is configured (현 2026-12-03: the device's Siri
     * voices are not available to apps, and enhanced voices need a per-device download). Any sentence the relay
     * cannot voice is read by the on-device Korean voice.
     */
    private fun answerVoice(relay: RelayConfig?): TextToSpeech {
        val device = IosTextToSpeech()
        if (relay == null) return device
        val speech = RelaySpeechClient(relay, KtorRelayAudioTransport(relayHttpClient()))
        return CloudTextToSpeech(speech::synthesize, IosClipPlayer(), DeviceSentenceSpeaker(device), Dispatchers.Main)
    }

    /** From the build (Info.plist ← Secrets.xcconfig) or, in Debug, launch arguments; null when either is missing. */
    fun relayConfig(url: String?, token: String?): RelayConfig? =
        if (url.isNullOrBlank() || token.isNullOrBlank()) null else runCatching { RelayConfig(url, token) }.getOrNull()
}
