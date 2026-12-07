package carefull.qa.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnswerReadoutTest {
    @Test
    fun isSpeakingFollowsTheSpeakerAndStopEndsIt() {
        val tts = FakeTextToSpeech()
        val readout = AnswerReadout(tts, QuestionInput.VOICE, readingEnabled = true)
        assertFalse(readout.isSpeaking)
        readout.accept(SentenceSource.SOURCED, "목표는 140/90 아래예요.")
        assertTrue(readout.isSpeaking)
        readout.stop()
        assertFalse(readout.isSpeaking)
    }

    @Test
    fun voiceQuestionReadsEachSentenceAsItArrives() {
        val tts = FakeTextToSpeech()
        val readout = AnswerReadout(tts, QuestionInput.VOICE, readingEnabled = true)
        assertTrue(readout.readsAutomatically)
        readout.accept(SentenceSource.SOURCED, "목표는 140/90 아래예요.")
        assertEquals(listOf("목표는 140에 90 아래예요."), tts.spoken)
        readout.accept(SentenceSource.SOURCED, "당뇨가 있으면 130에 80 아래를 권해요.")
        assertEquals(2, tts.spoken.size)
    }

    @Test
    fun noKoreanVoiceShowsTheAnswerOnScreenOnly() {
        val tts = FakeTextToSpeech(isAvailable = false)
        val readout = AnswerReadout(tts, QuestionInput.VOICE, readingEnabled = true)
        assertFalse(readout.readsAutomatically)
        assertFalse(readout.canRead)
        val shown = readout.accept(SentenceSource.GENERAL, "이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요.")
        assertEquals("이건 AI의 일반적인 설명인데요, 진료 때 확인해 보세요.", shown)
        readout.acceptFixed("이 답은 안전 기준을 통과하지 못해 보여드리지 않아요")
        assertEquals(2, readout.sentences.size)
        assertFalse(readout.readAll())
        assertEquals(emptyList(), tts.spoken)
    }

    @Test
    fun textQuestionOrReadingOffIsScreenOnlyUntilTheReadButton() {
        for ((input, enabled) in listOf(QuestionInput.TEXT to true, QuestionInput.VOICE to false)) {
            val tts = FakeTextToSpeech()
            val readout = AnswerReadout(tts, input, readingEnabled = enabled)
            assertFalse(readout.readsAutomatically)
            readout.accept(SentenceSource.SOURCED, "질병관리청 자료를 보면, 싱겁게 드세요.")
            readout.accept(SentenceSource.GENERAL, "이건 AI의 일반적인 설명인데요, 꾸준히 재 보세요.")
            assertEquals(emptyList(), tts.spoken)
            assertTrue(readout.canRead)
            assertTrue(readout.readAll())
            assertEquals(readout.sentences, tts.spoken)
        }
    }

    @Test
    fun sourcedHasNoSpokenPrefaceAndGeneralGetsTheMissingOne() {
        val tts = FakeTextToSpeech()
        val readout = AnswerReadout(tts, QuestionInput.VOICE, readingEnabled = true)
        assertEquals("목표는 140에 90 아래예요.", readout.accept(SentenceSource.SOURCED, "목표는 140에 90 아래예요."))
        assertEquals("당뇨가 있으면 더 낮춰요.", readout.accept(SentenceSource.SOURCED, "질병관리청 자료를 보면, 당뇨가 있으면 더 낮춰요."))
        assertEquals("일반적인 정보로는, 사람마다 달라요.", readout.accept(SentenceSource.GENERAL, "사람마다 달라요."))
        assertEquals("진료 때 확인하세요.", readout.accept(SentenceSource.GENERAL, "진료 때 확인하세요."))
        assertEquals("일반적인 정보로는 사람마다 달라요.", AnswerReadout(tts, QuestionInput.TEXT, true)
            .accept(SentenceSource.GENERAL, "일반적인 정보로는 사람마다 달라요."))
        assertEquals(readout.sentences, tts.spoken)
    }

    @Test
    fun refusalReplacesWhatWasShownAndRead() {
        val tts = FakeTextToSpeech()
        val readout = AnswerReadout(tts, QuestionInput.VOICE, readingEnabled = true)
        readout.accept(SentenceSource.SOURCED, "질병관리청 자료를 보면, 싱겁게 드세요.")
        readout.acceptFixed("약 용량은 진료한 의사나 약사에게 물어봐 주세요.", replaceAll = true)
        assertEquals(1, tts.stops)
        assertEquals(listOf("약 용량은 진료한 의사나 약사에게 물어봐 주세요."), readout.sentences)
        assertEquals(readout.sentences, tts.spoken)
    }
}
