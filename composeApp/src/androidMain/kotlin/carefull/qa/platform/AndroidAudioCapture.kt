package carefull.qa.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import carefull.platform.AndroidHost
import carefull.platform.AndroidPermissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * S1 on Android (spec §10.5): `AudioRecord` at 16 kHz mono (16-bit, the rate every Android device must support) →
 * Float32 → [PcmAccumulator] in memory. Nothing is written to disk: no MediaRecorder, no file, no temporary file.
 * Recording runs until [stop] (second tap) or the buffer is full; silence does not end it (현 2026-12-03).
 */
class AndroidAudioCapture(context: Context) : AudioCapture {
    private val context = context.applicationContext
    private val recording = AtomicBoolean(false)
    @Volatile private var stopRequested = false

    override suspend fun requestPermission(): Boolean {
        if (AndroidHost.isGranted(context, Manifest.permission.RECORD_AUDIO)) return true
        // After two denials the system shows no prompt; the screen then offers text input.
        AndroidPermissions.markAsked(context, AndroidPermissions.MICROPHONE)
        return AndroidHost.request(Manifest.permission.RECORD_AUDIO)
    }

    @SuppressLint("MissingPermission") // checked just below
    override suspend fun record(): PcmBuffer {
        if (!AndroidHost.isGranted(context, Manifest.permission.RECORD_AUDIO)) throw MicrophonePermissionDeniedException()
        if (!recording.compareAndSet(false, true)) throw AudioCaptureException("already recording")
        val accumulator = PcmAccumulator(endOnSilence = false)
        return try {
            withContext(Dispatchers.IO) {
                val minBytes = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (minBytes <= 0) throw AudioCaptureException("no audio input")
                val bufferBytes = maxOf(minBytes, RATE * 2 / 4)
                val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes)
                try {
                    if (recorder.state != AudioRecord.STATE_INITIALIZED) throw AudioCaptureException("audio input not available")
                    val shorts = ShortArray(RATE / 10)
                    val floats = FloatArray(shorts.size)
                    try {
                        recorder.startRecording()
                        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw AudioCaptureException("audio input busy")
                        while (coroutineContext.isActive && !stopRequested) {
                            val n = recorder.read(shorts, 0, shorts.size)
                            if (n < 0) throw AudioCaptureException("audio read failed")
                            for (i in 0 until n) floats[i] = shorts[i] / 32768f
                            if (accumulator.append(floats, n) != PcmAccumulator.Status.CONTINUE) break
                        }
                    } finally {
                        shorts.fill(0)
                        floats.fill(0f)
                        runCatching { recorder.stop() }
                    }
                } finally {
                    recorder.release()
                }
                if (!coroutineContext.isActive) throw CancellationException("recording cancelled")
                accumulator.take()
            }
        } catch (e: Throwable) {
            accumulator.discard()
            throw if (e is AudioCaptureException || e is CancellationException) e else AudioCaptureException("recording failed", e)
        } finally {
            stopRequested = false // a stop that arrived while nothing was recording is dropped with the recording
            recording.set(false)
        }
    }

    override fun stop() {
        stopRequested = true
    }

    private companion object {
        const val RATE = PcmBuffer.SAMPLE_RATE
    }
}
