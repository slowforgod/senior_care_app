package carefull.qa.integration

import carefull.qa.llm.KtorRelayAudioTransport
import carefull.qa.llm.KtorRelayTransport
import carefull.qa.llm.KtorRelayUploadTransport
import carefull.qa.llm.RelaySpeechToText
import carefull.qa.llm.UnconfiguredSpeechToText
import carefull.qa.llm.CheckinReplyClient
import carefull.qa.llm.RelayClient
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.RelaySpeechClient
import carefull.qa.speech.CloudTextToSpeech
import carefull.qa.platform.DeviceSentenceSpeaker
import carefull.qa.platform.IosClipPlayer
import carefull.qa.platform.TextToSpeech
import carefull.qa.llm.relayHttpClient
import carefull.auth.KeychainSessionStore
import carefull.auth.SessionRejections
import carefull.auth.liveToken
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970
import carefull.qa.pipeline.QaPipelineFactory
import carefull.qa.pipeline.QuestionPipeline
import carefull.qa.pipeline.RelayQaPipeline
import carefull.qa.platform.CoreMlIntegrity
import carefull.qa.platform.CoreMlTextEmbedder
import carefull.qa.platform.IosAudioCapture
import carefull.qa.platform.IosNetworkMonitor
import carefull.qa.platform.IosTextToSpeech
import carefull.qa.platform.SpeechToText
import carefull.qa.rag.IosRagBundle
import carefull.qa.rag.RagBundleException
import carefull.qa.rules.QaRules
import carefull.qa.ui.RegisteredConditions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import platform.Foundation.NSBundle
import platform.Foundation.NSUUID
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import platform.Foundation.NSLog

/**
 * iOS voice Q&A pieces. Default (2026-12-04): [RelayQaPipeline] — the relay's POST /v1/ask runs the rules, retrieval
 * and output checks; the device keeps the empty/emergency check and its fixed safety notice. `onDeviceRag = true` restores the
 * on-device path from the app bundle (`<app>/rag/` RAG bundle, `e5-emb16.mlmodelc` Core ML); that code stays, but the
 * app build no longer bundles those files (2026-12-04), so it needs them added back. Speech recognition goes through the relay's
 * POST /v1/transcribe on both paths. [relay] null: answerable questions end in `unavailable`, voice input falls back
 * to text, and nothing is sent.
 */
object IosQaPlatform {
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var bundleSha = ""

    private val network by lazy { IosNetworkMonitor() }

    fun create(relay: RelayConfig?, onDeviceRag: Boolean = false): QaPlatform {
        val rules = QaRules.bundled()
        val net = network // start watching the network path now, before the first question
        val conditions = RegisteredConditions()
        val started = TimeSource.Monotonic.markNow()
        val client = relay?.let { RelayClient(it, KtorRelayTransport(relayHttpClient()), { NSUUID().UUIDString.lowercase() }) }
        val pipeline: Deferred<QuestionPipeline> = if (!onDeviceRag) {
            bundleSha = RelayQaPipeline.BUNDLE_ID
            CompletableDeferred(RelayQaPipeline(rules, client, userConditions = { conditions.codes }))
        } else background.async {
            val bundle = IosRagBundle.load()
            val modelUrl = NSBundle.mainBundle.URLForResource("e5-emb16", withExtension = "mlmodelc")
                ?: throw RagBundleException("e5-emb16.mlmodelc missing from the app")
            val digest = NSBundle.mainBundle.pathForResource("e5-emb16.mlmodelc", ofType = "sha256")
                ?: throw RagBundleException("e5-emb16.mlmodelc.sha256 missing from the app")
            CoreMlIntegrity.verify(modelUrl.path ?: throw RagBundleException("bad model path"), digest)
            val embedder = CoreMlTextEmbedder.load(modelUrl)
            QaPipelineFactory.create(bundle, embedder, client, userConditions = { conditions.codes }, rules = rules)
                .also { bundleSha = bundle.manifestSha256 }
        }
        // Status only (never question text, paths or keys), so a device run shows whether Q&A came up and how fast.
        pipeline.invokeOnCompletion { e ->
            val ms = started.elapsedNow().inWholeMilliseconds
            NSLog(if (e == null) "QA_PIPELINE ready ms=$ms relay=${relay != null} onDevice=$onDeviceRag" else "QA_PIPELINE failed ms=$ms ${e::class.simpleName}")
        }
        // Speech recognition goes through the relay (MVP §6.9.1, 현 2026-12-04). The on-device Whisper engine
        // (iosWhisper source set, WhisperSpeechToText) is still built but no longer on this path. Without a relay every
        // recording falls back to text input and nothing is sent.
        val stt: SpeechToText =
            if (relay == null) UnconfiguredSpeechToText else RelaySpeechToText(relay, KtorRelayUploadTransport(relayHttpClient()))
        return QaPlatform(
            rules = rules,
            pipeline = pipeline,
            bundleSha = { bundleSha },
            online = { net.isOnline() },
            capture = IosAudioCapture(),
            stt = { stt },
            tts = answerVoice(relay),
            conditions = conditions,
            checkinReply = client?.let(::CheckinReplyClient),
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

    /**
     * From the build (Info.plist ← Secrets.xcconfig) or, in Debug, launch arguments; null only when the relay URL is
     * missing (or not HTTPS). The install token is optional: a signed-in user's relay session (Keychain) is sent
     * instead when present (AC-A04), and with neither no request is made. A 401 for the session clears it, tells a
     * signed-in AuthViewModel (SessionRejections.shared) and stops requests until the user signs in again.
     */
    fun relayConfig(
        url: String?,
        token: String?,
        sessionToken: () -> String? = { KeychainSessionStore().liveToken(NSDate().timeIntervalSince1970.times(1000).toLong()) },
        onSessionRejected: (String) -> Unit = { if (KeychainSessionStore().clearIfToken(it)) SessionRejections.shared.publish() },
        onConsentOutdated: (String) -> Unit = { SessionRejections.shared.publishConsentOutdated(it) },
    ): RelayConfig? =
        if (url.isNullOrBlank()) null else runCatching {
            RelayConfig(url, token.orEmpty(), onSessionRejected = onSessionRejected, onConsentOutdated = onConsentOutdated, sessionToken = sessionToken)
        }.getOrNull()
}
