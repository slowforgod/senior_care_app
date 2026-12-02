@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.platform

import carefull.qa.speech.SpeechEngine
import carefull.qa.speech.SpeechQueue
import carefull.qa.speech.VoiceCandidate
import carefull.qa.speech.selectKoreanVoice
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMaximumSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMinimumSpeechRate
import platform.Foundation.NSLog
import platform.Foundation.NSThread
import kotlin.time.TimeSource
import platform.darwin.NSObject

/**
 * AVSpeechSynthesizer TTS (spec §10.6). The best installed `ko-KR` voice is chosen once at construction
 * (enhanced/premium before default). Without one, [isAvailable] is false, no synthesizer is created and every
 * call is a no-op, so the answer stays on screen only.
 *
 * Sentences go through [SpeechQueue]; the synthesizer holds one utterance at a time so [skip] can move on and
 * [stop] can drop the rest, both at a word boundary. Main thread only (AVSpeechSynthesizer delegate callbacks
 * arrive there). Audio session category is left to the recording/QA flow (spec §10.5).
 */
class IosTextToSpeech(
    voices: () -> List<AVSpeechSynthesisVoice> = ::installedVoices,
) : TextToSpeech {
    private val voice: AVSpeechSynthesisVoice? = run {
        val started = TimeSource.Monotonic.markNow()
        val all = voices()
        NSLog("QA_TTS voices ms=${started.elapsedNow().inWholeMilliseconds} main=${NSThread.isMainThread}")
        val chosen = selectKoreanVoice(all.map { VoiceCandidate(it.identifier, it.language, it.quality.toInt()) })
        chosen?.let { c -> all.first { it.identifier == c.identifier } }
    }

    private var synthesizer: AVSpeechSynthesizer? = null
    private var currentUtterance: AVSpeechUtterance? = null
    private var currentId = 0L
    private var closed = false

    private val delegate = object : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        @ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) =
            ended(didFinishSpeechUtterance)

        @ObjCSignatureOverride
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didCancelSpeechUtterance: AVSpeechUtterance) =
            ended(didCancelSpeechUtterance)
    }

    private val queue = SpeechQueue(object : SpeechEngine {
        override fun start(id: Long, text: String) {
            val synth = synthesizer ?: AVSpeechSynthesizer().also {
                it.delegate = delegate
                synthesizer = it
            }
            val utterance = AVSpeechUtterance(string = text).also {
                it.voice = voice
                it.rate = platformRate(rate)
            }
            currentUtterance = utterance
            currentId = id
            synth.speakUtterance(utterance)
        }

        override fun cancelCurrent(): Boolean =
            synthesizer?.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryWord) ?: false
    })

    /** Called when a sentence finished or was cancelled by the synthesizer (used by the cloud voice's fallback). */
    var onSentenceEnded: (() -> Unit)? = null

    /** The identifier of the chosen voice, or null when there is no Korean voice. */
    val voiceIdentifier: String? get() = voice?.identifier

    override val isAvailable: Boolean get() = voice != null && !closed

    override val isSpeaking: Boolean get() = isAvailable && queue.isSpeaking

    override var rate: Float = TextToSpeech.DEFAULT_RATE
        set(value) {
            field = TextToSpeech.clampRate(value)
        }

    override fun speak(sentence: String): Boolean {
        checkMainThread()
        if (!isAvailable || sentence.isBlank()) return false
        queue.add(sentence.trim())
        return true
    }

    override fun skip() {
        checkMainThread()
        if (isAvailable) queue.skip()
    }

    override fun stop() {
        checkMainThread()
        if (isAvailable) queue.stop()
    }

    override fun close() {
        checkMainThread()
        if (closed) return
        if (voice != null) queue.stop()
        closed = true
        synthesizer?.delegate = null
        synthesizer = null
        currentUtterance = null
    }

    private fun ended(utterance: AVSpeechUtterance) {
        if (utterance !== currentUtterance) return
        currentUtterance = null
        onSentenceEnded?.invoke()
        queue.onUtteranceEnded(currentId)
    }

    private fun checkMainThread() = check(NSThread.isMainThread) { "IosTextToSpeech is main-thread only" }

    companion object {
        /** [TextToSpeech.rate] (1.0 = platform default) to the AVSpeechUtterance scale. */
        fun platformRate(rate: Float): Float =
            (AVSpeechUtteranceDefaultSpeechRate * TextToSpeech.clampRate(rate))
                .coerceIn(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceMaximumSpeechRate)

        fun installedVoices(): List<AVSpeechSynthesisVoice> =
            AVSpeechSynthesisVoice.speechVoices().filterIsInstance<AVSpeechSynthesisVoice>()
    }
}
