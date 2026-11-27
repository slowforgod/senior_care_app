package carefull.qa.speech

import carefull.qa.platform.TextToSpeech

/** Records what would be read. [isAvailable] false stands in for "no Korean voice". */
class FakeTextToSpeech(override val isAvailable: Boolean = true) : TextToSpeech {
    val spoken = mutableListOf<String>()
    var stops = 0
    override val isSpeaking: Boolean get() = spoken.isNotEmpty()
    override var rate: Float = TextToSpeech.DEFAULT_RATE

    override fun speak(sentence: String): Boolean {
        if (!isAvailable || sentence.isBlank()) return false
        spoken += sentence
        return true
    }

    override fun skip() {}

    override fun stop() {
        stops++
        spoken.clear()
    }

    override fun close() {}
}
