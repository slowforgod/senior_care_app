package carefull.qa.integration

import android.content.Context
import android.util.Log
import carefull.qa.llm.CheckinReplyClient
import carefull.qa.llm.KtorRelayAudioTransport
import carefull.qa.llm.KtorRelayTransport
import carefull.qa.llm.KtorRelayUploadTransport
import carefull.qa.llm.RelayClient
import carefull.qa.llm.RelayConfig
import carefull.qa.llm.RelaySpeechClient
import carefull.qa.llm.RelaySpeechToText
import carefull.qa.llm.UnconfiguredSpeechToText
import carefull.qa.llm.relayHttpClient
import carefull.qa.pipeline.RelayQaPipeline
import carefull.qa.platform.AndroidAudioCapture
import carefull.qa.platform.AndroidClipPlayer
import carefull.qa.platform.AndroidNetworkMonitor
import carefull.qa.platform.AndroidTextToSpeech
import carefull.qa.platform.DeviceSentenceSpeaker
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.TextToSpeech
import carefull.qa.rules.QaRules
import carefull.qa.speech.CloudTextToSpeech
import carefull.qa.ui.RegisteredConditions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import java.util.UUID

/**
 * Android voice Q&A pieces (the iOS `IosQaPlatform` counterpart, relay path only): the relay's POST /v1/ask runs the
 * rules, retrieval and output checks; the device keeps the empty/emergency check and its fixed safety notice. Speech
 * recognition and the cloud voice go through the relay; the device's Korean voice reads any sentence the relay cannot
 * voice. [relay] null: answerable questions end in `unavailable`, voice input falls back to text, nothing is sent.
 */
object AndroidQaPlatform {
    fun create(context: Context, relay: RelayConfig?): QaPlatform {
        val app = context.applicationContext
        val rules = QaRules.bundled()
        val network = networkMonitor(app) // watching starts now, before the first question
        val conditions = RegisteredConditions()
        val client = relay?.let { RelayClient(it, KtorRelayTransport(relayHttpClient()), { UUID.randomUUID().toString() }) }
        val pipeline = CompletableDeferred(RelayQaPipeline(rules, client))
        Log.i("CarefullQa", "QA_PIPELINE ready relay=${relay != null}")
        val stt: SpeechToText =
            if (relay == null) UnconfiguredSpeechToText else RelaySpeechToText(relay, KtorRelayUploadTransport(relayHttpClient()))
        return QaPlatform(
            rules = rules,
            pipeline = pipeline,
            bundleSha = { RelayQaPipeline.BUNDLE_ID },
            online = { network.isOnline() },
            capture = AndroidAudioCapture(app),
            stt = { stt },
            tts = answerVoice(app, relay),
            conditions = conditions,
            checkinReply = client?.let(::CheckinReplyClient),
        )
    }

    @Volatile private var monitor: AndroidNetworkMonitor? = null

    /** One monitor (and one network callback) for the process, however often the platform is built. */
    private fun networkMonitor(context: Context): AndroidNetworkMonitor =
        monitor ?: synchronized(this) { monitor ?: AndroidNetworkMonitor(context).also { monitor = it } }

    private fun answerVoice(context: Context, relay: RelayConfig?): TextToSpeech {
        val device = AndroidTextToSpeech(context)
        if (relay == null) return device
        val speech = RelaySpeechClient(relay, KtorRelayAudioTransport(relayHttpClient()))
        return CloudTextToSpeech(speech::synthesize, AndroidClipPlayer(), DeviceSentenceSpeaker(device), Dispatchers.Main)
    }

    /** From the build (`BuildConfig`); null only when the relay URL is missing (or not HTTPS). */
    fun relayConfig(
        url: String?,
        token: String?,
        sessionToken: () -> String?,
        onSessionRejected: (String) -> Unit,
        onConsentOutdated: (String) -> Unit,
    ): RelayConfig? =
        if (url.isNullOrBlank()) null else runCatching {
            RelayConfig(url, token.orEmpty(), onSessionRejected = onSessionRejected, onConsentOutdated = onConsentOutdated, sessionToken = sessionToken)
        }.getOrNull()
}
