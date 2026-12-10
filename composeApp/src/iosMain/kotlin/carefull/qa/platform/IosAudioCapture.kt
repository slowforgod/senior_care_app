@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package carefull.qa.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioConverter
import platform.AVFAudio.AVAudioConverterInputStatus_HaveData
import platform.AVFAudio.AVAudioConverterInputStatus_NoDataNow
import platform.AVFAudio.AVAudioConverterOutputStatus_Error
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatFloat32
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeDefault
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.setActive
import platform.Foundation.NSError
import platform.Foundation.NSLock
import kotlin.coroutines.resume
import kotlin.math.ceil

/**
 * S1 on iOS (spec §10.5): AVAudioEngine input tap → AVAudioConverter to 16 kHz mono Float32 → [PcmAccumulator] in
 * memory. Nothing is written to disk: no AVAudioFile, no recorder, no temporary file. The session is switched to
 * `.playAndRecord`/`.measurement` while recording and back to `.playback` afterwards for TTS.
 *
 * The microphone usage string (NSMicrophoneUsageDescription) is set by scripts/gen-ios-project.rb (INFOPLIST_KEY_NSMicrophoneUsageDescription).
 */
class IosAudioCapture : AudioCapture {
    private val lock = NSLock()
    private var stopSignal: CompletableDeferred<Unit>? = null

    override suspend fun requestPermission(): Boolean {
        val session = AVAudioSession.sharedInstance()
        return when (session.recordPermission) {
            AVAudioSessionRecordPermissionGranted -> true
            AVAudioSessionRecordPermissionDenied -> false
            else -> suspendCancellableCoroutine { cont -> session.requestRecordPermission { granted -> cont.resume(granted) } }
        }
    }

    override suspend fun record(): PcmBuffer {
        if (AVAudioSession.sharedInstance().recordPermission != AVAudioSessionRecordPermissionGranted) {
            throw MicrophonePermissionDeniedException()
        }
        val done = CompletableDeferred<Unit>()
        lock.lock()
        try {
            if (stopSignal != null) throw AudioCaptureException("already recording")
            stopSignal = done
        } finally {
            lock.unlock()
        }
        val engine = AVAudioEngine()
        var converter: Pcm16kConverter? = null
        var tapInstalled = false
        try {
            setSession(AVAudioSessionCategoryPlayAndRecord, AVAudioSessionModeMeasurement)
            val input = engine.inputNode
            val inFormat = input.outputFormatForBus(0u)
            if (inFormat.sampleRate <= 0.0 || inFormat.channelCount == 0u) throw AudioCaptureException("no audio input")
            val pipeline = Pcm16kConverter(inFormat, PcmAccumulator(endOnSilence = false))
            converter = pipeline
            input.installTapOnBus(0u, bufferSize = TAP_FRAMES, format = inFormat) { buffer, _ ->
                if (buffer != null && pipeline.push(buffer) != PcmAccumulator.Status.CONTINUE) done.complete(Unit)
            }
            tapInstalled = true
            engine.prepare()
            memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                if (!engine.startAndReturnError(error.ptr)) {
                    throw AudioCaptureException("audio engine start failed: ${error.value?.localizedDescription}")
                }
            }
            done.await()
            stopEngine(engine, tapInstalled)
            tapInstalled = false
            return pipeline.take()
        } catch (e: Throwable) {
            converter?.discard()
            throw if (e is AudioCaptureException || e is CancellationException) e else AudioCaptureException("recording failed", e)
        } finally {
            stopEngine(engine, tapInstalled)
            runCatching { setSession(AVAudioSessionCategoryPlayback, AVAudioSessionModeDefault) }
            lock.lock()
            stopSignal = null
            lock.unlock()
        }
    }

    override fun stop() {
        lock.lock()
        val signal = stopSignal
        lock.unlock()
        signal?.complete(Unit)
    }

    private fun stopEngine(engine: AVAudioEngine, tapInstalled: Boolean) {
        if (tapInstalled) engine.inputNode.removeTapOnBus(0u)
        if (engine.isRunning()) engine.stop()
    }

    private fun setSession(category: String?, mode: String?) = memScoped {
        val session = AVAudioSession.sharedInstance()
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (!session.setCategory(category, mode = mode, options = 0u, error = error.ptr) ||
            !session.setActive(true, error = error.ptr)
        ) {
            throw AudioCaptureException("audio session failed: ${error.value?.localizedDescription}")
        }
    }

    private companion object {
        const val TAP_FRAMES = 4096u
    }
}

/**
 * Converts tap buffers of any input format to 16 kHz mono Float32 and appends them to [accumulator]. Thread-safe:
 * the tap runs on the audio thread while [take]/[discard] come from the caller. Intermediate buffers are zeroed after
 * every push; after [take] or [discard] further pushes are ignored.
 */
internal class Pcm16kConverter(inputFormat: AVAudioFormat, private val accumulator: PcmAccumulator) {
    private val lock = NSLock()
    private var closed = false
    private val inputRate = inputFormat.sampleRate
    private val outputFormat = AVAudioFormat(
        commonFormat = AVAudioPCMFormatFloat32,
        sampleRate = PcmBuffer.SAMPLE_RATE.toDouble(),
        channels = 1u,
        interleaved = false,
    )
    private val converter = AVAudioConverter(fromFormat = inputFormat, toFormat = outputFormat)
    private var scratch = FloatArray(0)

    fun push(buffer: AVAudioPCMBuffer): PcmAccumulator.Status {
        lock.lock()
        try {
            if (closed) return PcmAccumulator.Status.FULL
            val capacity = ceil(buffer.frameLength.toDouble() * PcmBuffer.SAMPLE_RATE / inputRate).toUInt() + 64u
            val out = AVAudioPCMBuffer(pCMFormat = outputFormat, frameCapacity = capacity)
            var consumed = false
            val status = memScoped {
                val error = alloc<ObjCObjectVar<NSError?>>()
                converter.convertToBuffer(out, error.ptr) { _, inputStatus ->
                    if (consumed) {
                        inputStatus!![0] = AVAudioConverterInputStatus_NoDataNow
                        null
                    } else {
                        consumed = true
                        inputStatus!![0] = AVAudioConverterInputStatus_HaveData
                        buffer
                    }
                }
            }
            if (status == AVAudioConverterOutputStatus_Error) throw AudioCaptureException("sample rate conversion failed")
            val frames = out.frameLength.toInt()
            val channel = out.floatChannelData!![0]!!
            if (scratch.size < frames) scratch = FloatArray(frames)
            for (i in 0 until frames) {
                scratch[i] = channel[i]
                channel[i] = 0f
            }
            val result = accumulator.append(scratch, frames)
            scratch.fill(0f, 0, frames)
            return result
        } finally {
            lock.unlock()
        }
    }

    fun take(): PcmBuffer = closeWith { accumulator.take() }

    fun discard() = closeWith { accumulator.discard() }

    private fun <T> closeWith(block: () -> T): T {
        lock.lock()
        try {
            closed = true
            scratch.fill(0f)
            return block()
        } finally {
            lock.unlock()
        }
    }
}
