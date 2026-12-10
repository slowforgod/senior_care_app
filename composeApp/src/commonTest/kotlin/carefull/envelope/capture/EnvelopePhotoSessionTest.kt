package carefull.envelope.capture

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** AC-02(권한·취소 결과), AC-03·AC-21(사진·OCR 원문 해제와 화면 보호) — T4 §3.1 세션 수명 규칙. */
class EnvelopePhotoSessionTest {
    private val fake = FakeEnvelopePlatform()
    private val session = EnvelopePhotoSession(fake.platform)

    @Test
    fun nonPhotoCaptureOutcomesLeaveTheSessionEmptyAndUnshielded() = runTest {
        val outcomes = listOf(
            CaptureOutcome.CameraDenied,
            CaptureOutcome.CameraUnavailable,
            CaptureOutcome.Cancelled,
            CaptureOutcome.Failed(CaptureFailure.DecodeFailed),
            CaptureOutcome.Failed(CaptureFailure.TooLarge),
            CaptureOutcome.Failed(CaptureFailure.SourceUnavailable),
        )
        for (outcome in outcomes) {
            fake.fakeSource.captureResults += outcome
            fake.fakeSource.pickResults += outcome
            assertSame(outcome, session.capture())
            assertNull(session.photo)
            assertSame(outcome, session.pick())
            assertNull(session.photo)
            assertFalse(fake.fakeShield.engaged)
        }
        assertEquals(0, fake.fakeShield.engageCount)
    }

    @Test
    fun capturedPhotoIsHeldAndTheScreenIsShielded() = runTest {
        val photo = FakeEnvelopePhoto("a")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        val outcome = session.capture()
        assertIs<CaptureOutcome.Photo>(outcome)
        assertSame(photo, session.photo)
        assertTrue(fake.fakeShield.engaged)
        assertFalse(photo.isReleased)
    }

    @Test
    fun galleryPhotoFollowsTheSameLifecycle() = runTest {
        val photo = FakeEnvelopePhoto("gallery")
        fake.fakeSource.pickResults += CaptureOutcome.Photo(photo)
        session.pick()
        assertSame(photo, session.photo)
        assertTrue(fake.fakeShield.engaged)
        session.release()
        assertTrue(photo.isReleased)
        assertFalse(fake.fakeShield.engaged)
    }

    @Test
    fun aNewCaptureReleasesThePreviousPhotoBeforeTheCameraOpens() = runTest {
        val first = FakeEnvelopePhoto("first")
        val second = FakeEnvelopePhoto("second")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(first)
        fake.fakeSource.captureResults += CaptureOutcome.Photo(second)
        session.capture()
        fake.fakeRecognizer.results += OcrOutcome.Recognized(EnvelopeOcrText(sentinelRows()))
        val text = (session.recognize() as OcrOutcome.Recognized).text

        val gate = CompletableDeferred<Unit>()
        fake.fakeSource.captureGate = gate
        val pending = async { session.capture() }
        runCurrent()
        // 카메라가 떠 있는 동안: 이전 사진·원문은 이미 놓였고 화면 보호도 풀렸다
        assertTrue(first.isReleased)
        assertTrue(text.isCleared)
        assertNull(session.photo)
        assertNull(session.ocrText)
        assertFalse(fake.fakeShield.engaged)
        gate.complete(Unit)
        pending.await()
        assertSame(second, session.photo)
        assertFalse(second.isReleased)
        assertTrue(fake.fakeShield.engaged)
    }

    @Test
    fun recognizeReturnsReadingRowsFromTheHeldPhoto() = runTest {
        val photo = FakeEnvelopePhoto("a")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        session.capture()
        fake.fakeRecognizer.results += OcrOutcome.Recognized(EnvelopeOcrText(sentinelRows().reversed()))
        val outcome = session.recognize()
        assertIs<OcrOutcome.Recognized>(outcome)
        assertSame(photo, fake.fakeRecognizer.seen.single())
        assertEquals(listOf(SENTINEL_DRUG, "1일 3회 3일분", "식후 30분", "1회 5ml 냉장보관"), outcome.text.readingRows())
        assertSame(outcome.text, session.ocrText)
        assertTrue(fake.fakeShield.engaged)
    }

    @Test
    fun releaseDropsPhotoAndTextAndShieldAndIsIdempotent() = runTest {
        val photo = FakeEnvelopePhoto("a")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        session.capture()
        fake.fakeRecognizer.results += OcrOutcome.Recognized(EnvelopeOcrText(sentinelRows()))
        val text = (session.recognize() as OcrOutcome.Recognized).text

        session.release()
        assertTrue(photo.isReleased)
        assertTrue(text.isCleared)
        assertEquals(emptyList(), text.readingRows())
        assertNull(session.photo)
        assertNull(session.ocrText)
        assertFalse(fake.fakeShield.engaged)

        session.release() // 두 번째 해제는 무해
        assertEquals(1, photo.releaseCount)
        assertEquals(1, fake.fakeShield.disengageCount)
    }

    @Test
    fun releaseOnAnEmptySessionDoesNothing() {
        session.release()
        assertNull(session.photo)
        assertEquals(0, fake.fakeShield.disengageCount)
    }

    @Test
    fun recognizeWithoutAPhotoIsAProgrammingError() = runTest {
        assertFailsWith<IllegalStateException> { session.recognize() }
        session.release()
        fake.fakeSource.captureResults += CaptureOutcome.Photo(FakeEnvelopePhoto("a"))
        session.capture()
        session.release()
        assertFailsWith<IllegalStateException> { session.recognize() }
    }

    @Test
    fun noTextAndRecognitionFailureReleaseThePhotoAtOnce() = runTest {
        // 거부 팝업에는 사진이 쓰이지 않으므로 판정 즉시 놓는다(T5의 팝업 버튼 release는 멱등이라 그대로 유효).
        val outcomes = listOf(
            OcrOutcome.NoText,
            OcrOutcome.Failed(OcrFailure.EngineError),
            OcrOutcome.Failed(OcrFailure.Unsupported),
        )
        for (expected in outcomes) {
            val photo = FakeEnvelopePhoto("p")
            fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
            session.capture()
            fake.fakeRecognizer.results += expected
            assertSame(expected, session.recognize())
            assertTrue(photo.isReleased)
            assertNull(session.photo)
            assertFalse(fake.fakeShield.engaged)
        }
    }

    @Test
    fun recognizedButEmptyTextIsReportedAsNoText() = runTest {
        val photo = FakeEnvelopePhoto("p")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        session.capture()
        fake.fakeRecognizer.results += OcrOutcome.Recognized(EnvelopeOcrText(listOf(RecognizedRow("  ", OcrBox(0f, 0f, 1f, 0.1f)))))
        assertSame(OcrOutcome.NoText, session.recognize())
        assertTrue(photo.isReleased)
    }

    @Test
    fun recognitionLongerThanTheLimitTimesOutAndReleases() = runTest {
        val photo = FakeEnvelopePhoto("slow")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        session.capture()
        fake.fakeRecognizer.gate = CompletableDeferred() // 끝나지 않는 엔진
        fake.fakeRecognizer.results += OcrOutcome.NoText
        val pending = async { session.recognize() }
        advanceTimeBy(EnvelopePhotoSession.RECOGNITION_TIMEOUT_MS - 1)
        runCurrent()
        assertFalse(pending.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        val outcome = pending.await()
        assertIs<OcrOutcome.Failed>(outcome)
        assertEquals(OcrFailure.Timeout, outcome.reason)
        assertTrue(photo.isReleased)
    }

    @Test
    fun aResultArrivingAfterReleaseIsDiscarded() = runTest {
        val photo = FakeEnvelopePhoto("p")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        session.capture()
        val gate = CompletableDeferred<Unit>()
        fake.fakeRecognizer.gate = gate
        val text = EnvelopeOcrText(sentinelRows())
        fake.fakeRecognizer.results += OcrOutcome.Recognized(text)
        val pending = async { session.recognize() }
        runCurrent()
        session.release() // 인식 중 화면을 떠남
        gate.complete(Unit)
        val outcome = pending.await()
        assertIs<OcrOutcome.Failed>(outcome)
        assertTrue(text.isCleared)
        assertNull(session.ocrText)
        assertTrue(photo.isReleased)
        assertFalse(fake.fakeShield.engaged)
    }

    @Test
    fun aPhotoArrivingAfterReleaseIsDroppedAndReportedAsCancelled() = runTest {
        val gate = CompletableDeferred<Unit>()
        fake.fakeSource.captureGate = gate
        val late = FakeEnvelopePhoto("late")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(late)
        val pending = async { session.capture() }
        runCurrent()
        session.release() // 카메라가 떠 있는 동안 로그아웃·화면 해제
        gate.complete(Unit)
        assertSame(CaptureOutcome.Cancelled, pending.await())
        assertTrue(late.isReleased)
        assertNull(session.photo)
        assertFalse(fake.fakeShield.engaged)
    }

    @Test
    fun aSecondTapWhileTheCameraIsOpenIsBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        fake.fakeSource.captureGate = gate
        val photo = FakeEnvelopePhoto("a")
        fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        val first = async { session.capture() }
        runCurrent()
        val second = session.capture()
        assertIs<CaptureOutcome.Failed>(second)
        assertEquals(CaptureFailure.Busy, second.reason)
        val third = session.pick()
        assertIs<CaptureOutcome.Failed>(third)
        assertEquals(CaptureFailure.Busy, third.reason)
        assertEquals(1, fake.fakeSource.captureCalls)
        assertEquals(0, fake.fakeSource.pickCalls)
        gate.complete(Unit)
        assertIs<CaptureOutcome.Photo>(first.await())
        assertSame(photo, session.photo)
    }

    @Test
    fun cameraAccessAndSettingsPassThrough() = runTest {
        fake.fakeSource.access = CameraAccess.Denied
        assertEquals(CameraAccess.Denied, session.cameraAccess())
        session.openAppSettings()
        assertEquals(1, fake.fakeSource.settingsOpened)
    }
}
