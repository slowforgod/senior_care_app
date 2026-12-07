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
        assertEquals("예정", statusLabel(occurrence(SystemStatus.Scheduled)))
        assertEquals("아직 기록 안 함", statusLabel(occurrence(SystemStatus.NoResponse)))
        assertEquals("약 먹음", statusLabel(occurrence(SystemStatus.Responded, UserResult.Taken)))
        assertEquals("기억이 안남", statusLabel(occurrence(SystemStatus.Responded, UserResult.Unsure)))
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
        // The pinned form at the largest text sizes: still says it cannot detect an emergency and points to 119 / a hospital.
        assertTrue(MEDICATION_SAFETY_NOTICE_SHORT.contains("감지"))
        assertTrue(MEDICATION_SAFETY_NOTICE_SHORT.contains("감지 못"))
        assertTrue(MEDICATION_SAFETY_NOTICE_SHORT.contains("119"))
        assertTrue(MEDICATION_SAFETY_NOTICE_SHORT.contains("병원"))
        QaFeature.DISCLAIMER.forEach { assertNotEquals(it, MEDICATION_SAFETY_NOTICE) }
    }
}
