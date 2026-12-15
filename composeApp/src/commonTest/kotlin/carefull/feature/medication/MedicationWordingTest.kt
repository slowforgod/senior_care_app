package carefull.feature.medication

import carefull.contract.SystemStatus
import carefull.contract.UserResult
import carefull.domain.care.OccurrenceEntry
import carefull.qa.integration.QaFeature
import carefull.qa.ui.GENERAL_LABEL
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Wording fixed by docs/ux/시니어-UX-UI-지침.md (지침 4) and 현's decision of 2026-12-06. */
@OptIn(ExperimentalTime::class)
class MedicationWordingTest {
    private fun occurrence(status: SystemStatus, result: UserResult? = null) = OccurrenceEntry(
        recordId = "o1",
        scheduledAt = Instant.fromEpochSeconds(0),
        zone = TimeZone.of("Asia/Seoul"),
        systemStatus = status,
        userResult = result,
        revision = 1,
        alarmRecordId = null,
        mealDate = null,
    )

    @Test
    fun resultWordsAreTheConfirmedOnes() {
        assertEquals("약 먹음", resultLabel(UserResult.Taken))
        assertEquals("약 안 먹음", resultLabel(UserResult.Skipped))
        assertEquals("기억이 안남", resultLabel(UserResult.Unsure))
    }

    @Test
    fun storedValuesAreUnchanged() {
        assertEquals(listOf("taken", "skipped", "unsure"), UserResult.entries.map { it.wire })
    }

    @Test
    fun statusUsesPlainWords() {
        // 현 2026-12-12: 복용함 or 미복용, with the reason in words (not by colour alone) when there is one.
        assertEquals("미복용", doseStatusText(occurrence(SystemStatus.Scheduled)))
        assertEquals("미복용 · 시간이 지났어요", doseStatusText(occurrence(SystemStatus.NoResponse)))
        assertEquals("미복용 · 알림 실패", doseStatusText(occurrence(SystemStatus.NotificationFailed)))
        assertEquals("복용함", doseStatusText(occurrence(SystemStatus.Responded, UserResult.Taken)))
        assertEquals("미복용", doseStatusText(occurrence(SystemStatus.Responded, UserResult.Skipped)))
        assertEquals("미복용", doseStatusText(occurrence(SystemStatus.Responded, UserResult.Unsure)))
        UiMessage.entries.forEach { assertFalse(messageText(it).contains("응답함") || messageText(it).contains("미응답")) }
    }

    @Test
    fun messagesArePoliteInformal() {
        // 해요체 throughout (지침 4): no 합니다/습니다 endings in medication messages.
        UiMessage.entries.forEach { m ->
            val t = messageText(m)
            assertFalse(t.contains("습니다") || t.contains("합니다"), "$m: $t")
        }
        assertTrue(messageText(UiMessage.StorageUnavailable).contains("안전하게 저장할 수 없어"))
    }

    @Test
    fun generalKnowledgeLabelSaysThereIsNoSource() {
        assertEquals("출처 없음 · AI가 만든 설명", GENERAL_LABEL)
    }

    @Test
    fun medicationNoticeIsItsOwnTextAndNamesTheEmergencyNumber() {
        assertTrue(MEDICATION_SAFETY_NOTICE.contains("119"))
        assertTrue(MEDICATION_SAFETY_NOTICE.contains("감지하지 않습니다"))
        // The short pinned form is the notice's own first sentence, word for word.
        assertTrue(MEDICATION_SAFETY_NOTICE.startsWith(MEDICATION_SAFETY_NOTICE_FIRST))
        assertTrue(MEDICATION_SAFETY_NOTICE_FIRST.contains("감지하지 않습니다"))
        QaFeature.DISCLAIMER.forEach { assertNotEquals(it, MEDICATION_SAFETY_NOTICE) }
    }

    @Test
    fun appUsageNoticeTextsAreTheApprovedSentencesWordForWord() {
        assertEquals(
            "이 앱은 위험한 수치나 응급 상황을 감지하지 않습니다. 몸이 이상하면 앱과 관계없이 의료기관 또는 119에 연락하세요.",
            MEDICATION_SAFETY_NOTICE,
        )
        assertEquals(
            listOf(
                "AI는 진단하거나 처방을 바꾸지 않아요.",
                "'출처 없음' 표시가 있는 답은 AI가 일반 지식으로 만든 설명이라 틀릴 수 있어요. 약과 치료는 의료진과 상의하세요.",
            ),
            QaFeature.DISCLAIMER,
        )
    }
}
