@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.platform

import carefull.qa.speech.ClipPlayer
import carefull.qa.speech.SentenceSpeaker
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.dataWithBytes
import platform.darwin.NSObject

/** MP3 clips from the relay through AVAudioPlayer (memory only, never written to disk). Main thread only. */
class IosClipPlayer : ClipPlayer {
    private var player: AVAudioPlayer? = null
    private var onEnd: (() -> Unit)? = null

    private val delegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
        override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) = finished(player)
        override fun audioPlayerDecodeErrorDidOccur(player: AVAudioPlayer, error: NSError?) = finished(player)
    }

    override fun play(audio: ByteArray, rate: Float, onEnd: () -> Unit): Boolean {
        stop()
        if (audio.isEmpty()) return false
        val data = audio.usePinned { NSData.dataWithBytes(it.addressOf(0), audio.size.toULong()) }
        val p = AVAudioPlayer(data = data, error = null)
        p.delegate = delegate
        p.enableRate = true
        p.rate = rate.coerceIn(0.5f, 2.0f)
        if (!p.prepareToPlay() || !p.play()) return false
        player = p
        this.onEnd = onEnd
        return true
    }

    override fun stop() {
        onEnd = null
        player?.let {
            it.delegate = null
            it.stop()
        }
        player = null
    }

    private fun finished(p: AVAudioPlayer) {
        if (p !== player) return
        val end = onEnd
        player = null
        onEnd = null
        end?.invoke()
    }
}

/** The on-device voice as the cloud voice's fallback, one sentence at a time. */
class DeviceSentenceSpeaker(private val tts: IosTextToSpeech) : SentenceSpeaker {
    private var pending: (() -> Unit)? = null

    init {
        tts.onSentenceEnded = {
            val end = pending
            pending = null
            end?.invoke()
        }
    }

    override fun speakOne(text: String, onEnd: () -> Unit): Boolean {
        pending = null
        if (!tts.speak(text)) return false
        pending = onEnd
        return true
    }

    override fun stop() {
        pending = null
        tts.stop()
    }

    override fun close() {
        pending = null
        tts.close()
    }
}
