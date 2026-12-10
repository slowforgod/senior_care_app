package carefull.qa.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechQueueTest {
    private class FakeEngine(var reportsCancel: Boolean = true) : SpeechEngine {
        val started = mutableListOf<Pair<Long, String>>()
        var cancels = 0
        override fun start(id: Long, text: String) { started += id to text }
        override fun cancelCurrent(): Boolean { cancels++; return reportsCancel }
        val lastId get() = started.last().first
        val texts get() = started.map { it.second }
    }

    @Test
    fun readsOneSentenceAtATimeInOrder() {
        val engine = FakeEngine()
        val queue = SpeechQueue(engine)
        queue.add("첫째")
        queue.add("둘째")
        assertEquals(listOf("첫째"), engine.texts)
        assertTrue(queue.isSpeaking)
        queue.onUtteranceEnded(engine.lastId)
        assertEquals(listOf("첫째", "둘째"), engine.texts)
        queue.onUtteranceEnded(engine.lastId)
        assertFalse(queue.isSpeaking)
    }

    @Test
    fun skipMovesToTheNextSentenceAfterTheCancelIsReported() {
        val engine = FakeEngine()
        val queue = SpeechQueue(engine)
        queue.add("첫째"); queue.add("둘째")
        queue.skip()
        queue.skip() // second tap while the cancel is pending does nothing
        assertEquals(1, engine.cancels)
        assertEquals(listOf("첫째"), engine.texts)
        queue.onUtteranceEnded(engine.lastId)
        assertEquals(listOf("첫째", "둘째"), engine.texts)
    }

    @Test
    fun stopDropsTheQueueAndASentenceAddedRightAfterWaitsForTheCancel() {
        val engine = FakeEngine()
        val queue = SpeechQueue(engine)
        queue.add("첫째"); queue.add("둘째")
        val first = engine.lastId
        queue.stop()
        assertFalse(queue.isSpeaking)
        queue.add("새 답")
        assertEquals(listOf("첫째"), engine.texts) // not started while the old one is being cancelled
        queue.onUtteranceEnded(first)
        assertEquals(listOf("첫째", "새 답"), engine.texts)
    }

    @Test
    fun cancelWithNothingPlayingEndsAtOnce() {
        val engine = FakeEngine(reportsCancel = false)
        val queue = SpeechQueue(engine)
        queue.add("첫째"); queue.add("둘째")
        queue.skip()
        assertEquals(listOf("첫째", "둘째"), engine.texts)
        queue.stop()
        assertFalse(queue.isSpeaking)
        queue.add("셋째")
        assertEquals(listOf("첫째", "둘째", "셋째"), engine.texts)
    }

    @Test
    fun lateOrUnknownEndReportsAreIgnored() {
        val engine = FakeEngine()
        val queue = SpeechQueue(engine)
        queue.add("첫째"); queue.add("둘째")
        queue.onUtteranceEnded(999)
        queue.onUtteranceEnded(engine.lastId - 1)
        assertEquals(listOf("첫째"), engine.texts)
    }
}
