package carefull.qa.platform

/**
 * In-memory WAV for the relay's `/v1/transcribe` (16 kHz, mono, PCM16 little-endian). Never written to a file; the
 * caller zeroes the returned array once the upload is done.
 */
object WavEncoder {
    const val HEADER_BYTES = 44

    fun encode(pcm: PcmBuffer): ByteArray = pcm.withSamples { samples, size ->
        val dataBytes = size * 2
        val out = ByteArray(HEADER_BYTES + dataBytes)
        fun ascii(at: Int, s: String) { for (i in s.indices) out[at + i] = s[i].code.toByte() }
        fun u32(at: Int, v: Int) { for (i in 0 until 4) out[at + i] = (v ushr (8 * i)).toByte() }
        fun u16(at: Int, v: Int) { out[at] = v.toByte(); out[at + 1] = (v ushr 8).toByte() }
        val rate = PcmBuffer.SAMPLE_RATE
        ascii(0, "RIFF"); u32(4, 36 + dataBytes); ascii(8, "WAVE")
        ascii(12, "fmt "); u32(16, 16); u16(20, 1); u16(22, 1); u32(24, rate); u32(28, rate * 2); u16(32, 2); u16(34, 16)
        ascii(36, "data"); u32(40, dataBytes)
        var at = HEADER_BYTES
        for (i in 0 until size) {
            val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
            out[at] = v.toByte(); out[at + 1] = (v shr 8).toByte()
            at += 2
        }
        out
    }
}
