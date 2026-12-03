@file:OptIn(ExperimentalForeignApi::class)

package carefull.qa.platform

import carefull.whisper.whisper_sampling_strategy
import cnames.structs.whisper_context
import carefull.whisper.whisper_context_default_params
import carefull.whisper.whisper_free
import carefull.whisper.whisper_full
import carefull.whisper.whisper_full_default_params
import carefull.whisper.whisper_full_get_segment_no_speech_prob
import carefull.whisper.whisper_full_get_segment_text
import carefull.whisper.whisper_full_get_token_data
import carefull.whisper.whisper_full_n_segments
import carefull.whisper.whisper_full_n_tokens
import carefull.whisper.whisper_init_from_file_with_params
import carefull.whisper.whisper_log_set
import carefull.whisper.whisper_token_eot
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.copy
import kotlinx.cinterop.cstr
import kotlinx.cinterop.ptr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo

/**
 * S2 on iOS (spec §10.4): whisper.cpp v1.8.2 through cinterop (`carefull.whisper`), model ggml-small q5_1 from the
 * read-only app bundle. Korean, no translation, no timestamps, single segment, domain words as the initial prompt.
 * Requests run on a background dispatcher one at a time (a [Mutex]); the samples are passed to whisper.cpp in place
 * (pinned, no copy). Nothing is written to disk and nothing leaves the device.
 *
 * [useGpu]: Metal on the iPhone; the Intel Simulator test runs on the CPU.
 */
class WhisperSpeechToText private constructor(private var context: CPointer<whisper_context>?) : SpeechToText {
    private val mutex = Mutex()

    override suspend fun transcribe(pcm: PcmBuffer): Transcript = mutex.withLock {
        withContext(Dispatchers.IO) { decode(pcm) }
    }

    private fun decode(pcm: PcmBuffer): Transcript {
        val ctx = context ?: throw SpeechToTextException("speech recognizer closed")
        if (pcm.size < MIN_SAMPLES) throw SpeechToTextException("recording too short")
        val durationMs = pcm.durationMs
        return memScoped {
            val params = whisper_full_default_params(whisper_sampling_strategy.WHISPER_SAMPLING_GREEDY).copy {
                language = SpeechToTextSettings.LANGUAGE.cstr.ptr
                detect_language = false
                translate = false
                no_timestamps = true
                single_segment = true
                no_context = true
                initial_prompt = SpeechToTextSettings.INITIAL_PROMPT.cstr.ptr
                suppress_blank = true
                no_speech_thold = SpeechGate.MAX_NO_SPEECH_PROB
                n_threads = threads()
                print_special = false
                print_progress = false
                print_realtime = false
                print_timestamps = false
            }
            val rc = pcm.withSamples { samples, size ->
                samples.usePinned { whisper_full(ctx, params, it.addressOf(0), size) }
            }
            if (rc != 0) throw SpeechToTextException("whisper_full failed: $rc")
            val eot = whisper_token_eot(ctx)
            val text = StringBuilder()
            var logProbSum = 0.0
            var tokens = 0
            var noSpeech = 0f
            for (s in 0 until whisper_full_n_segments(ctx)) {
                noSpeech = maxOf(noSpeech, whisper_full_get_segment_no_speech_prob(ctx, s))
                text.append(whisper_full_get_segment_text(ctx, s)?.toKString().orEmpty())
                for (t in 0 until whisper_full_n_tokens(ctx, s)) {
                    whisper_full_get_token_data(ctx, s, t).useContents {
                        if (id < eot) {
                            logProbSum += plog
                            tokens++
                        }
                    }
                }
            }
            val trimmed = text.toString().trim()
            if (trimmed.isEmpty() || tokens == 0) throw SpeechToTextException("empty transcript")
            Transcript(trimmed, (logProbSum / tokens).toFloat(), durationMs, noSpeech)
        }
    }

    override fun close() = runBlocking {
        mutex.withLock {
            context?.let { whisper_free(it) }
            context = null
        }
    }

    companion object {
        /** 0.3 s; shorter input is a mis-tap, not a question. */
        const val MIN_SAMPLES = PcmBuffer.SAMPLE_RATE * 3 / 10

        /** Loads the model at [modelPath] (the bundled [SpeechToTextSettings.MODEL_ASSET]). Missing or corrupt → [SpeechToTextException]. */
        fun load(modelPath: String, useGpu: Boolean = true): WhisperSpeechToText {
            if (!NSFileManager.defaultManager.fileExistsAtPath(modelPath)) throw SpeechToTextException("whisper model missing")
            whisper_log_set(staticCFunction { _, _, _ -> }, null)
            val params = whisper_context_default_params().copy {
                use_gpu = useGpu
                flash_attn = false
            }
            val ctx = whisper_init_from_file_with_params(modelPath, params)
                ?: throw SpeechToTextException("whisper model could not be loaded")
            return WhisperSpeechToText(ctx)
        }

        private fun threads(): Int = NSProcessInfo.processInfo.activeProcessorCount.toInt().coerceIn(1, 4)
    }
}
