@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.get
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSData
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * M4 (spec §10.4) on the Intel Simulator, CPU only. Needs CAREFULL_REPO, build/app-assets/whisper
 * (scripts/setup-whisper-ios.sh) and build/test-fixtures/whisper (scripts/make-whisper-fixture.sh).
 * One decode of ~3.6 s audio takes about 95 s on the Intel Simulator CPU; iPhone latency is measured in M7.
 */
class WhisperSpeechToTextTest {
    private val repo = NSProcessInfo.processInfo.environment["CAREFULL_REPO"] as? String
        ?: error("CAREFULL_REPO is not set; run through ./gradlew iosX64Test")
    private val model = "$repo/build/app-assets/${SpeechToTextSettings.MODEL_ASSET}"
    private val fixture = "$repo/build/test-fixtures/whisper/question"

    private fun recorded(): Pair<PcmBuffer, FloatArray> {
        val data = NSData.dataWithContentsOfFile("$fixture.f32") ?: error("fixture missing: run scripts/make-whisper-fixture.sh")
        val n = (data.length / 4u).toInt()
        val p = data.bytes!!.reinterpret<FloatVar>()
        val acc = PcmAccumulator()
        acc.append(FloatArray(n) { p[it] })
        val pcm = acc.take()
        lateinit var backing: FloatArray
        pcm.withSamples { s, _ -> backing = s }
        return pcm to backing
    }

    @Test
    fun missingOrCorruptModelFails() {
        assertFailsWith<SpeechToTextException> { WhisperSpeechToText.load("$repo/build/app-assets/whisper/none.bin", useGpu = false) }
        // The model manifest is a real file but not a ggml model.
        assertFailsWith<SpeechToTextException> { WhisperSpeechToText.load("$repo/build/app-assets/whisper/manifest.json", useGpu = false) }
    }

    @Test
    fun transcribesKoreanQuestionAndWipes() = runTest(timeout = 10.minutes) {
        val stt = WhisperSpeechToText.load(model, useGpu = false)
        try {
            val (pcm, backing) = recorded()
            val t = stt.transcribeAndWipe(pcm)
            val expected = (NSString.stringWithContentsOfFile("$fixture.txt", NSUTF8StringEncoding, null) as String).trim()
            val norm = { s: String -> s.filter { it.isLetterOrDigit() } }
            assertEquals(norm(expected), norm(t.text))
            assertTrue(t.avgLogProb < 0f && t.avgLogProb > -1f, "avgLogProb ${t.avgLogProb}")
            assertTrue(pcm.isWiped && backing.all { it == 0f })

            val short = PcmAccumulator().apply { append(FloatArray(1_000)) }.take()
            assertFailsWith<SpeechToTextException> { stt.transcribeAndWipe(short) }
            assertTrue(short.isWiped)
        } finally {
            stt.close()
        }
        val (pcm, _) = recorded()
        assertFailsWith<SpeechToTextException> { stt.transcribeAndWipe(pcm) }
    }
}
