package carefull.qa.platform

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.speech.tts.UtteranceProgressListener
import carefull.qa.speech.ClipPlayer
import carefull.qa.speech.SentenceSpeaker
import carefull.qa.speech.SpeechEngine
import carefull.qa.speech.SpeechQueue
import java.util.Locale
import android.speech.tts.TextToSpeech as AndroidTts

/** MP3 clips from the relay through MediaPlayer, from memory (a [MediaDataSource]), never written to disk. Main thread only. */
class AndroidClipPlayer : ClipPlayer {
    private var player: MediaPlayer? = null
    private var onEnd: (() -> Unit)? = null

    override fun play(audio: ByteArray, rate: Float, onEnd: () -> Unit): Boolean {
        stop()
        if (audio.isEmpty()) return false
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            p.setDataSource(MemorySource(audio))
            p.setOnPreparedListener {
                if (player !== it) return@setOnPreparedListener
                it.start()
                // The speed is set once playing (some releases start playback when it is set earlier).
                val speed = rate.coerceIn(0.5f, 2.0f)
                if (speed != 1.0f) runCatching { it.playbackParams = PlaybackParams().setSpeed(speed) }
            }
            p.setOnCompletionListener { finished(it) }
            p.setOnErrorListener { mp, _, _ -> finished(mp); true }
            player = p
            this.onEnd = onEnd
            p.prepareAsync()
            true
        } catch (e: Exception) {
            player = null
            this.onEnd = null
            p.release()
            false
        }
    }

    override fun stop() {
        onEnd = null
        val p = player
        player = null
        if (p != null) {
            p.setOnCompletionListener(null)
            p.setOnErrorListener(null)
            runCatching { p.stop() }
            p.release()
        }
    }

    private fun finished(p: MediaPlayer) {
        if (p !== player) return
        val end = onEnd
        player = null
        onEnd = null
        p.release()
        end?.invoke()
    }

    private class MemorySource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val n = minOf(size.toLong(), data.size - position).toInt()
            System.arraycopy(data, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = data.size.toLong()
        override fun close() = Unit
    }
}

/**
 * The device's own Korean voice (android.speech.tts), the cloud voice's fallback and the whole voice when the build has
 * no relay. The engine starts asynchronously: until it is ready (and has Korean) [isAvailable] is false and every call
 * is a no-op, so the answer stays on screen only. Main thread only.
 */
class AndroidTextToSpeech(context: Context) : TextToSpeech {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var closed = false
    private var currentId: Long? = null
    private var engine: AndroidTts? = null

    /** Called when a sentence finished or was cancelled (used by the cloud voice's fallback). */
    var onSentenceEnded: (() -> Unit)? = null

    private val queue = SpeechQueue(object : SpeechEngine {
        override fun start(id: Long, text: String) {
            currentId = id
            val e = engine
            if (e == null || e.speak(text, AndroidTts.QUEUE_FLUSH, null, id.toString()) != AndroidTts.SUCCESS) ended(id)
        }

        override fun cancelCurrent(): Boolean {
            if (currentId == null) return false
            engine?.stop()
            return true // onStop follows
        }
    })

    init {
        engine = AndroidTts(context.applicationContext) { status ->
            main.post {
                val e = engine
                if (closed || e == null) return@post
                // Only a Korean voice that works offline: answer text must never go to an engine's cloud (iOS parity).
                ready = status == AndroidTts.SUCCESS &&
                    e.setLanguage(Locale.KOREA).let { it != AndroidTts.LANG_MISSING_DATA && it != AndroidTts.LANG_NOT_SUPPORTED } &&
                    e.voices.orEmpty().filter { it.locale.language == "ko" && !it.isNetworkConnectionRequired }
                        .firstOrNull { runCatching { e.setVoice(it) }.getOrDefault(AndroidTts.ERROR) == AndroidTts.SUCCESS } != null
            }
        }.also { tts ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = post(utteranceId)
                @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) = post(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = post(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = post(utteranceId)

                private fun post(utteranceId: String?) {
                    val id = utteranceId?.toLongOrNull() ?: return
                    main.post { ended(id) }
                }
            })
        }
    }

    override val isAvailable: Boolean get() = ready && !closed

    override val isSpeaking: Boolean get() = isAvailable && queue.isSpeaking

    override var rate: Float = TextToSpeech.DEFAULT_RATE
        set(value) {
            field = TextToSpeech.clampRate(value)
            engine?.setSpeechRate(field)
        }

    override fun speak(sentence: String): Boolean {
        if (!isAvailable || sentence.isBlank()) return false
        engine?.setSpeechRate(rate)
        queue.add(sentence.trim())
        return true
    }

    override fun skip() {
        if (isAvailable) queue.skip()
    }

    override fun stop() {
        if (isAvailable) queue.stop()
    }

    override fun close() {
        if (closed) return
        if (ready) queue.stop()
        closed = true
        engine?.shutdown()
        engine = null
    }

    private fun ended(id: Long) {
        if (id != currentId) return
        currentId = null
        onSentenceEnded?.invoke()
        queue.onUtteranceEnded(id)
    }
}

/** The on-device voice as the cloud voice's fallback, one sentence at a time. */
class DeviceSentenceSpeaker(private val tts: AndroidTextToSpeech) : SentenceSpeaker {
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
