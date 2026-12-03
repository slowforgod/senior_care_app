package carefull.qa.speech

import carefull.qa.platform.TextToSpeech
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Plays one audio clip. [play] returns false when the clip cannot be played; otherwise [onEnd] follows unless [stop]ped. */
interface ClipPlayer {
    fun play(audio: ByteArray, rate: Float, onEnd: () -> Unit): Boolean
    fun stop()
}

/** The on-device voice, one sentence at a time. [speakOne] returns false when nothing will be read. */
interface SentenceSpeaker {
    fun speakOne(text: String, onEnd: () -> Unit): Boolean
    fun stop()
    fun close()
}

/**
 * Answer read-aloud with a cloud voice (spec §10.6, 현 2026-12-03): each queued sentence is synthesized right away
 * (so the next one is ready while the current one plays) and played in order through [SpeechQueue]. A sentence
 * whose audio cannot be fetched or played is read by the on-device [fallback] voice instead, so offline or relay
 * trouble only changes the voice, never drops the reading. Use from [dispatcher]'s thread (main) only.
 */
class CloudTextToSpeech(
    private val synthesize: suspend (String) -> ByteArray,
    private val player: ClipPlayer,
    private val fallback: SentenceSpeaker,
    dispatcher: CoroutineDispatcher,
) : TextToSpeech {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val fetches = ArrayDeque<Deferred<ByteArray>>()
    private var currentId: Long? = null
    private var mode = Mode.NONE
    private var job: Job? = null
    private var currentFetch: Deferred<ByteArray>? = null
    private var closed = false

    private enum class Mode { NONE, FETCHING, CLIP, DEVICE }

    private val queue = SpeechQueue(object : SpeechEngine {
        override fun start(id: Long, text: String) = startSentence(id, text)
        override fun cancelCurrent(): Boolean = cancelSentence()
    })

    override val isAvailable: Boolean get() = !closed

    override val isSpeaking: Boolean get() = !closed && queue.isSpeaking

    override var rate: Float = TextToSpeech.DEFAULT_RATE
        set(value) {
            field = TextToSpeech.clampRate(value)
        }

    override fun speak(sentence: String): Boolean {
        if (closed || sentence.isBlank()) return false
        val text = sentence.trim()
        // Fetch now, in parallel with whatever is playing; SpeechQueue starts sentences in this same order.
        fetches.addLast(scope.async { synthesize(text) })
        queue.add(text)
        return true
    }

    override fun skip() {
        if (!closed) queue.skip()
    }

    override fun stop() {
        if (closed) return
        queue.stop()
        fetches.forEach { it.cancel() }
        fetches.clear()
    }

    override fun close() {
        if (closed) return
        stop()
        closed = true
        scope.cancel()
        player.stop()
        fallback.close()
    }

    private fun startSentence(id: Long, text: String) {
        val audio = fetches.removeFirstOrNull()
        currentFetch = audio
        currentId = id
        mode = Mode.FETCHING
        job = scope.launch {
            val bytes = try {
                audio?.await()
            } catch (e: CancellationException) {
                if (currentId != id) throw e
                null // the prefetch alone was cancelled
            } catch (e: Exception) {
                null
            }
            if (currentId != id) return@launch
            if (bytes != null) {
                mode = Mode.CLIP
                if (player.play(bytes, rate / TextToSpeech.DEFAULT_RATE) { ended(id) }) return@launch
            }
            mode = Mode.DEVICE
            if (!fallback.speakOne(text) { ended(id) }) ended(id)
        }
    }

    /** Always reports the sentence as ended at once (returns false); late end callbacks are ignored by id. */
    private fun cancelSentence(): Boolean {
        when (mode) {
            Mode.FETCHING -> { job?.cancel(); currentFetch?.cancel() }
            Mode.CLIP -> player.stop()
            Mode.DEVICE -> fallback.stop()
            Mode.NONE -> Unit
        }
        currentId = null
        mode = Mode.NONE
        job = null
        currentFetch = null
        return false
    }

    private fun ended(id: Long) {
        if (id != currentId) return
        currentId = null
        mode = Mode.NONE
        job = null
        currentFetch = null
        queue.onUtteranceEnded(id)
    }
}
