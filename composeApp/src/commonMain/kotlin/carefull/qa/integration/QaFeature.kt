package carefull.qa.integration

import carefull.core.time.AppClock
import carefull.feature.medication.IdGenerator
import carefull.checkin.CheckinStore
import carefull.qa.history.QaHistoryStore
import carefull.qa.llm.CheckinReplyClient
import carefull.qa.pipeline.QuestionPipeline
import carefull.qa.platform.AudioCapture
import carefull.qa.platform.SpeechToText
import carefull.qa.platform.TextToSpeech
import carefull.qa.rules.QaRules
import carefull.qa.ui.ConditionsViewModel
import carefull.qa.ui.QaHistoryViewModel
import carefull.qa.ui.RegisteredConditions
import carefull.qa.ui.QaViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred

/**
 * Platform pieces for voice Q&A, built by the platform entry. [pipeline] is started in the background and fails when
 * it cannot be built (on-device path: RAG bundle hash check, Core ML model load, exemplar embeddings); [stt] is the
 * speech recognizer (the relay by default; an on-device engine may load its model on first use). [bundleSha] is the
 * loaded RAG manifest's sha256 ("" until loaded), or [carefull.qa.pipeline.RelayQaPipeline.BUNDLE_ID] on the default
 * relay path.
 */
class QaPlatform(
    val rules: QaRules,
    val pipeline: Deferred<QuestionPipeline>,
    val bundleSha: () -> String,
    val online: () -> Boolean,
    val capture: AudioCapture,
    val stt: () -> SpeechToText,
    val tts: TextToSpeech,
    /** Read only by the on-device retrieval path (the relay path sends no conditions); filled from the encrypted store by [QaFeature.conditions]. */
    val conditions: RegisteredConditions = RegisteredConditions(),
    /** The relay's check-in reply route (docs/checkin-plan.md §3); null: check-in answers are answered locally. */
    val checkinReply: CheckinReplyClient? = null,
) {
    /**
     * Withdrawal (review R6-2): this platform outlives the erased phase, so drop what the previous user left in it —
     * the registered condition codes sent with each question, a sentence still being read aloud, a recording in
     * progress. The rebuilt phase loads conditions from the (now empty) store; if that load fails they stay empty.
     * Call on the main thread (speech output is main-thread only).
     */
    fun forgetUser() {
        conditions.codes = emptySet()
        tts.stop()
        capture.stop()
    }
}

/** The Q&A screens' view models over the encrypted history store. Starts the 7-day retention loop. */
class QaFeature(
    platform: QaPlatform,
    history: QaHistoryStore,
    clock: AppClock,
    ids: IdGenerator,
    scope: CoroutineScope,
    /** Where the check-in's answered/skipped days are kept; null: the check-in answer is not offered. */
    checkinStore: CheckinStore? = null,
) {
    val notices = RulesNoticeTexts(platform.rules)

    /** The same recording + relay speech recognition the Q&A uses; the check-in question dictates through it too. */
    val voice = PipelineVoiceInput(platform.capture, platform.stt)

    /** Whether the relay can be reached (voice needs it). */
    val online: () -> Boolean = platform.online

    val qa = QaViewModel(
        voice = voice,
        engine = PipelineAnswerEngine(platform.rules, platform.pipeline, platform.bundleSha, platform.online),
        readouts = AnswerReadoutFactory(platform.tts),
        history = history,
        clock = clock,
        ids = ids,
        scope = scope,
        notices = notices,
        checkin = checkinStore?.let { RelayCheckinPort(platform.rules, platform.checkinReply, it) },
    )

    val history = QaHistoryViewModel(history, notices, clock, scope).also { it.startRetention() }

    val conditions = ConditionsViewModel(history, platform.conditions, clock, scope).also { it.load() }

    companion object {
        /** MVP §6.7: the two fixed notices of the Q&A screen. */
        val DISCLAIMER = listOf(
            "AI는 진단하거나 처방을 바꾸지 않아요.",
            "'출처 없음' 표시가 있는 답은 AI가 일반 지식으로 만든 설명이라 틀릴 수 있어요. 약과 치료는 의료진과 상의하세요.",
        )
    }
}
