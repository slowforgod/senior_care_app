package carefull.qa.speech

/**
 * The platform synthesizer as seen by [SpeechQueue]: it reads one sentence at a time and reports the end of
 * each (finished or cancelled) through [SpeechQueue.onUtteranceEnded] with the id it was started with.
 */
interface SpeechEngine {
    fun start(id: Long, text: String)

    /**
     * Asks the sentence being read to end. Returns true when an end report will follow, false when nothing
     * was being read (the queue then treats the sentence as ended at once).
     */
    fun cancelCurrent(): Boolean
}

/**
 * Own sentence queue in front of the synthesizer so that "skip" can move to the next sentence and "stop" can
 * drop the rest (spec §10.6). The engine only ever holds one sentence, and the next one starts only after the
 * previous one's end was reported, so a sentence queued right after [stop] is not swallowed by that stop.
 * Ends reported for an id that is not current are ignored. Not thread-safe: use from one thread.
 */
class SpeechQueue(private val engine: SpeechEngine) {
    private val pending = ArrayDeque<String>()
    private var currentId: Long? = null
    private var cancelling = false
    private var nextId = 1L

    /** True while a sentence is read (and not being cancelled) or waits in the queue. */
    val isSpeaking: Boolean get() = (currentId != null && !cancelling) || pending.isNotEmpty()

    fun add(text: String) {
        pending.addLast(text)
        if (currentId == null) startNext()
    }

    fun onUtteranceEnded(id: Long) {
        if (id != currentId) return
        currentId = null
        cancelling = false
        startNext()
    }

    fun skip() = cancelCurrent()

    fun stop() {
        pending.clear()
        cancelCurrent()
    }

    private fun cancelCurrent() {
        val id = currentId ?: return
        if (cancelling) return
        cancelling = true
        if (!engine.cancelCurrent()) onUtteranceEnded(id)
    }

    private fun startNext() {
        val text = pending.removeFirstOrNull() ?: return
        val id = nextId++
        currentId = id
        engine.start(id, text)
    }
}
