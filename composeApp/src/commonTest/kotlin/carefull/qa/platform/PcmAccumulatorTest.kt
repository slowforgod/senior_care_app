package carefull.qa.platform

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PcmAccumulatorTest {
    private val rate = PcmBuffer.SAMPLE_RATE

    private fun tone(ms: Int, amplitude: Float = 0.3f) =
        FloatArray(rate * ms / 1000) { amplitude * sin(2 * PI * 440 * it / rate).toFloat() }

    private fun silence(ms: Int) = FloatArray(rate * ms / 1000)

    /** Feeds [audio] in 20 ms chunks (the size of a typical tap callback) until the accumulator says stop. */
    private fun feed(acc: PcmAccumulator, audio: FloatArray): PcmAccumulator.Status {
        var offset = 0
        while (offset < audio.size) {
            val n = minOf(320, audio.size - offset)
            val status = acc.append(audio.copyOfRange(offset, offset + n))
            offset += n
            if (status != PcmAccumulator.Status.CONTINUE) return status
        }
        return PcmAccumulator.Status.CONTINUE
    }

    @Test
    fun leadingSilenceNeverStops() {
        val acc = PcmAccumulator()
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, silence(5_000)))
        assertFalse(acc.speechDetected)
    }

    @Test
    fun stopsAfter1200msOfSilenceFollowingSpeech() {
        val acc = PcmAccumulator()
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, tone(1_000)))
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, silence(1_100)))
        assertEquals(PcmAccumulator.Status.SILENCE_AFTER_SPEECH, feed(acc, silence(200)))
        assertEquals(rate * 2_200 / 1000, acc.sampleCount)
    }

    @Test
    fun withoutEndOnSilenceOnlyAFullBufferStops() {
        val acc = PcmAccumulator(endOnSilence = false, capacity = rate * 6)
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, tone(1_000)))
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, silence(4_000)), "a long pause keeps recording")
        assertTrue(acc.speechDetected)
        assertEquals(PcmAccumulator.Status.FULL, feed(acc, tone(2_000)))
    }

    @Test
    fun shortPauseInsideSpeechDoesNotStop() {
        val acc = PcmAccumulator()
        feed(acc, tone(500))
        feed(acc, silence(800))
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, tone(500)))
        assertEquals(PcmAccumulator.Status.CONTINUE, feed(acc, silence(1_000)))
    }

    @Test
    fun capsAtThirtySeconds() {
        val acc = PcmAccumulator()
        assertEquals(PcmAccumulator.Status.FULL, feed(acc, tone(31_000)))
        assertEquals(PcmBuffer.MAX_SAMPLES, acc.sampleCount)
        val pcm = acc.take()
        assertEquals(30_000L, pcm.durationMs)
    }

    @Test
    fun takeHandsOverWithoutCopyAndWipeZeroesEverySample() {
        val acc = PcmAccumulator(capacity = 4_000)
        val audio = tone(200)
        acc.append(audio)
        val pcm = acc.take()
        var backing: FloatArray? = null
        pcm.withSamples { samples, size ->
            backing = samples
            assertEquals(audio.size, size)
            assertEquals(audio.toList(), samples.copyOf(size).toList())
        }
        pcm.wipe()
        assertTrue(pcm.isWiped)
        assertEquals(0, pcm.size)
        assertTrue(backing!!.all { it == 0f })
        assertFailsWith<IllegalStateException> { pcm.withSamples { _, _ -> } }
        assertFailsWith<IllegalStateException> { acc.append(audio) }
    }

    @Test
    fun discardZeroesTheBuffer() {
        val acc = PcmAccumulator(capacity = 4_000)
        acc.append(tone(200))
        acc.discard()
        assertFailsWith<IllegalStateException> { acc.take() }
    }

    private class FakeStt(val behaviour: suspend (PcmBuffer) -> Transcript) : SpeechToText {
        var sawSamples = false
        override suspend fun transcribe(pcm: PcmBuffer): Transcript {
            pcm.withSamples { s, n -> sawSamples = n > 0 && s.take(n).any { it != 0f } }
            return behaviour(pcm)
        }
        override fun close() {}
    }

    private fun recorded(): Pair<PcmBuffer, FloatArray> {
        val acc = PcmAccumulator(capacity = 8_000)
        acc.append(tone(300))
        val pcm = acc.take()
        lateinit var backing: FloatArray
        pcm.withSamples { s, _ -> backing = s }
        return pcm to backing
    }

    @Test
    fun transcribeAndWipeWipesOnSuccess() = runTest {
        val (pcm, backing) = recorded()
        val stt = FakeStt { Transcript("혈압약은 언제 먹나요", -0.2f, it.durationMs) }
        val t = stt.transcribeAndWipe(pcm)
        assertEquals("혈압약은 언제 먹나요", t.text)
        assertTrue(stt.sawSamples)
        assertTrue(pcm.isWiped && backing.all { it == 0f })
    }

    @Test
    fun transcribeAndWipeWipesOnFailureAndEmptyText() = runTest {
        val (pcm1, backing1) = recorded()
        assertFailsWith<SpeechToTextException> {
            FakeStt { error("model corrupt") }.transcribeAndWipe(pcm1)
        }
        assertTrue(backing1.all { it == 0f })

        val (pcm2, backing2) = recorded()
        assertFailsWith<SpeechToTextException> {
            FakeStt { Transcript("  ", 0f, 0) }.transcribeAndWipe(pcm2)
        }
        assertTrue(backing2.all { it == 0f })
    }

    @Test
    fun transcribeAndWipeWipesOnCancellation() = runTest {
        val (pcm, backing) = recorded()
        val job = launch {
            FakeStt { awaitCancellation() }.transcribeAndWipe(pcm)
        }
        yield()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(backing.all { it == 0f })
        assertTrue(pcm.isWiped)
    }
}
