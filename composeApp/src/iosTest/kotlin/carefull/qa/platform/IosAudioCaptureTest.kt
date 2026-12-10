@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import kotlinx.coroutines.test.runTest
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTemporaryDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M4 (spec §10.5): the iOS conversion path (any tap format → 16 kHz mono Float32 → memory) on the real Simulator,
 * and the "원음 파일 미생성" check: recording → STT → wipe leaves no new file in the app container or tmp.
 * The live microphone (AVAudioEngine input) is not available to the automated Simulator test; it is checked on the
 * iPhone in M7 (§12.2) together with the packet capture.
 */
class IosAudioCaptureTest {
    private fun synthetic(format: AVAudioFormat, ms: Int, amplitude: Float): List<AVAudioPCMBuffer> {
        val rate = format.sampleRate
        val total = (rate * ms / 1000).toInt()
        val chunk = 4096
        var written = 0
        val buffers = mutableListOf<AVAudioPCMBuffer>()
        while (written < total) {
            val n = minOf(chunk, total - written)
            val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = n.toUInt())
            buffer.frameLength = n.toUInt()
            for (c in 0 until format.channelCount.toInt()) {
                val data = buffer.floatChannelData!![c]!!
                for (i in 0 until n) data[i] = amplitude * sin(2 * PI * 300 * (written + i) / rate).toFloat()
            }
            written += n
            buffers += buffer
        }
        return buffers
    }

    private fun run(format: AVAudioFormat, speechMs: Int, silenceMs: Int): Pair<PcmAccumulator.Status, Pcm16kConverter> {
        val converter = Pcm16kConverter(format, PcmAccumulator())
        var status = PcmAccumulator.Status.CONTINUE
        for (b in synthetic(format, speechMs, 0.3f) + synthetic(format, silenceMs, 0f)) {
            status = converter.push(b)
            if (status != PcmAccumulator.Status.CONTINUE) break
        }
        return status to converter
    }

    @Test
    fun converts48kMonoTo16kAndStopsOnSilence() {
        val format = AVAudioFormat(standardFormatWithSampleRate = 48_000.0, channels = 1u)
        val (status, converter) = run(format, speechMs = 1_000, silenceMs = 2_000)
        assertEquals(PcmAccumulator.Status.SILENCE_AFTER_SPEECH, status)
        val pcm = converter.take()
        assertEquals(16_000, pcm.sampleRate)
        // 1 s speech + 1.2 s silence, give or take one tap buffer and the resampler's delay
        assertTrue(pcm.durationMs in 2_100L..2_400L, "duration ${pcm.durationMs}")
        pcm.withSamples { s, n ->
            val peak = (0 until n).maxOf { abs(s[it]) }
            assertTrue(peak in 0.25f..0.35f, "peak $peak")
        }
        pcm.wipe()
    }

    @Test
    fun converts441kStereoTo16kMono() {
        val format = AVAudioFormat(standardFormatWithSampleRate = 44_100.0, channels = 2u)
        val (status, converter) = run(format, speechMs = 500, silenceMs = 0)
        assertEquals(PcmAccumulator.Status.CONTINUE, status)
        val pcm = converter.take()
        assertTrue(abs(pcm.durationMs - 500) <= 40, "duration ${pcm.durationMs}")
        pcm.wipe()
    }

    @Test
    fun pushAfterTakeIsIgnored() {
        val format = AVAudioFormat(standardFormatWithSampleRate = 48_000.0, channels = 1u)
        val converter = Pcm16kConverter(format, PcmAccumulator())
        val buffers = synthetic(format, 200, 0.3f)
        converter.push(buffers[0])
        val pcm = converter.take()
        val size = pcm.size
        assertEquals(PcmAccumulator.Status.FULL, converter.push(buffers[1]))
        assertEquals(size, pcm.size)
        pcm.wipe()
    }

    private fun snapshot(): Set<String> {
        val fm = NSFileManager.defaultManager
        val roots = listOf(NSHomeDirectory(), NSTemporaryDirectory()).map { it.trimEnd('/') }.distinct()
        val out = mutableSetOf<String>()
        for (root in roots) {
            val e = fm.enumeratorAtPath(root) ?: continue
            while (true) {
                val rel = e.nextObject() as? String ?: break
                out += "$root/$rel"
            }
        }
        return out
    }

    @Test
    fun recordingToSttCreatesNoFile() = runTest {
        val before = snapshot()
        val format = AVAudioFormat(standardFormatWithSampleRate = 48_000.0, channels = 1u)
        val (_, converter) = run(format, speechMs = 1_500, silenceMs = 1_500)
        val pcm = converter.take()
        lateinit var backing: FloatArray
        pcm.withSamples { s, _ -> backing = s }
        val stt = object : SpeechToText {
            override suspend fun transcribe(pcm: PcmBuffer) = Transcript("혈압약 언제 먹어요", -0.3f, pcm.durationMs)
            override fun close() {}
        }
        stt.transcribeAndWipe(pcm)
        val created = snapshot() - before
        assertTrue(before.isNotEmpty(), "snapshot saw no files; the check would be vacuous")
        assertTrue(created.isEmpty(), "files created during recording/STT: $created")
        assertTrue(backing.all { it == 0f }, "PCM not wiped")
    }
}
