package carefull.feature.medication.envelope

import carefull.contract.MealSlot
import carefull.domain.pill.TimingKind
import carefull.envelope.capture.CameraAccess
import carefull.envelope.capture.CaptureFailure
import carefull.envelope.capture.CaptureOutcome
import carefull.envelope.capture.EnvelopeOcrText
import carefull.envelope.capture.OcrFailure
import carefull.envelope.capture.OcrOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 약봉투 흐름의 상태 기계(설계 T5 §3, 불변식 1~6과 T3 §5 I1~I9, AC-01/02/03/05~09/12/13/17~19/21). */
class EnvelopeFlowViewModelTest {
    // ---- AC-02: 촬영·갤러리·권한 ----------------------------------------------------------------------------

    @Test
    fun scanEntryOpensTheChooserAndManualEntryTheEditor() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        h.vm.onBack()
        assertEquals(EnvelopeStep.Closed, h.state.step)
        h.vm.onManualEntry()
        assertEquals(EnvelopeStep.Manual(fromPhoto = false), h.state.step)
        assertTrue(h.med.state.value.timeInputs == listOf(""), "a blank editor draft, not the newest envelope")
    }

    @Test
    fun cancelledCaptureReturnsToTheChooserQuietly() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        h.fake.fakeSource.captureResults += CaptureOutcome.Cancelled
        h.vm.onCameraChosen(); h.settle()
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        assertNull(h.state.capturing)
        assertNull(h.state.notice)
        assertEquals(0, h.fake.fakeShield.engageCount)
    }

    @Test
    fun deniedCameraShowsTheDeniedScreenAndAllowedInSettingsComesBack() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        h.fake.fakeSource.access = CameraAccess.Denied
        h.fake.fakeSource.captureResults += CaptureOutcome.CameraDenied
        h.vm.onCameraChosen(); h.settle()
        assertEquals(EnvelopeStep.PermissionDenied(canAskAgain = false, noCamera = false), h.state.step)
        h.vm.openAppSettings()
        assertEquals(1, h.fake.fakeSource.settingsOpened)
        h.vm.onAppStarted(); h.settle()
        assertIs<EnvelopeStep.PermissionDenied>(h.state.step, "still denied: stays")
        h.fake.fakeSource.access = CameraAccess.Granted
        h.vm.onAppStarted(); h.settle()
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        assertEquals(EnvelopeNotice.CameraEnabled, h.state.notice)
    }

    @Test
    fun firstDenialCanAskAgainAndNoCameraHidesSettings() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        h.fake.fakeSource.access = CameraAccess.NotDetermined
        h.fake.fakeSource.captureResults += CaptureOutcome.CameraDenied
        h.vm.onCameraChosen(); h.settle()
        assertEquals(EnvelopeStep.PermissionDenied(canAskAgain = true, noCamera = false), h.state.step)
        h.fake.fakeSource.captureResults += CaptureOutcome.CameraUnavailable
        h.vm.onAskAgain(); h.settle()
        assertEquals(EnvelopeStep.PermissionDenied(canAskAgain = false, noCamera = true), h.state.step)
    }

    @Test
    fun galleryPhotoTakesTheSamePathToTheConfirmScreen() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.ALL_FIELDS, gallery = true)
        assertEquals(EnvelopeStep.Confirm, h.state.step)
        assertEquals(1, h.fake.fakeSource.pickCalls)
        assertEquals(0, h.fake.fakeSource.captureCalls)
    }

    @Test
    fun openFailureShowsTheCannotOpenPopup() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        h.fake.fakeSource.pickResults += CaptureOutcome.Failed(CaptureFailure.DecodeFailed)
        h.vm.onGalleryChosen(); h.settle()
        assertEquals(EnvelopeStep.Rejected(RejectReason.CannotOpen), h.state.step)
    }

    @Test
    fun aSecondCaptureTapWhileTheSystemUiIsOpenIsIgnored() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        h.fake.fakeSource.captureGate = gate
        h.fake.fakeSource.captureResults += CaptureOutcome.Cancelled
        h.vm.onCameraChosen()
        assertEquals(CaptureChoice.Camera, h.state.capturing)
        h.vm.onGalleryChosen()
        assertEquals(0, h.fake.fakeSource.pickCalls)
        gate.complete(Unit); h.settle()
        assertNull(h.state.capturing)
    }

    // ---- AC-03: 거부 팝업 ---------------------------------------------------------------------------------------

    @Test
    fun theRejectTextIsTheD15Wording() {
        assertEquals(
            "이 사진에서 복약 정보를 찾지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요.",
            EnvelopeCopy.REJECT_NO_INFO,
        )
        assertEquals(listOf("다시 찍기", "다른 사진 고르기", "직접 입력하기"), listOf(EnvelopeCopy.RETAKE, EnvelopeCopy.PICK_OTHER, EnvelopeCopy.MANUAL_ENTRY))
    }

    @Test
    fun aPictureWithoutAnyRequiredValueIsRejectedAndThePhotoReleased() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan("카페 ○○", "아메리카노 1", "합계 ₩0", "포인트 3일 후 적립")
        assertEquals(EnvelopeStep.Rejected(RejectReason.NoMedicationInfo), h.state.step)
        assertTrue(photo.isReleased)
        assertFalse(h.state.hasPhoto)
        assertNull(h.state.thumbnail)
        assertFalse(h.fake.fakeShield.engaged)
        assertEquals(emptyList(), h.notifier.calls)
        assertEquals(emptyList(), h.med.activeEnvelopes())
    }

    @Test
    fun everyRejectButtonStartsItsNextActionAfterReleasingThePhotoAndCreatesNothing() = runTest {
        val noInfo = arrayOf("카페 ○○", "아메리카노 1", "합계 ₩0")
        // 다시 찍기: the camera opens at once
        run {
            val h = EnvelopeFlowHarness(this)
            val first = h.scan(*noInfo)
            val second = h.queuePhoto(*h.ALL_FIELDS)
            h.vm.onRejectRetake(); h.settle()
            assertTrue(first.isReleased)
            assertEquals(2, h.fake.fakeSource.captureCalls)
            assertEquals(EnvelopeStep.Confirm, h.state.step)
            assertFalse(second.isReleased)
            assertEquals(emptyList(), h.notifier.calls)
        }
        // 다른 사진 고르기: the gallery opens at once
        run {
            val h = EnvelopeFlowHarness(this)
            val first = h.scan(*noInfo)
            h.queuePhoto(*h.ALL_FIELDS, gallery = true)
            h.vm.onRejectPickOther(); h.settle()
            assertTrue(first.isReleased)
            assertEquals(1, h.fake.fakeSource.pickCalls)
            assertEquals(EnvelopeStep.Confirm, h.state.step)
        }
        // 직접 입력하기
        run {
            val h = EnvelopeFlowHarness(this)
            val first = h.scan(*noInfo)
            h.vm.onRejectManual()
            assertTrue(first.isReleased)
            assertEquals(EnvelopeStep.Manual(fromPhoto = false), h.state.step)
            assertEquals(emptyList(), h.notifier.calls)
        }
        // dismissed (back key / outside tap)
        run {
            val h = EnvelopeFlowHarness(this)
            val first = h.scan(*noInfo)
            h.vm.onRejectDismissed()
            assertTrue(first.isReleased)
            assertEquals(EnvelopeStep.Chooser, h.state.step)
        }
    }

    @Test
    fun ocrFailureAndTimeoutAreRejectedWithTheirOwnReason() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        val photo = carefull.envelope.capture.FakeEnvelopePhoto("x")
        h.fake.fakeSource.captureResults += CaptureOutcome.Photo(photo)
        h.fake.fakeRecognizer.results += OcrOutcome.Failed(OcrFailure.Timeout)
        h.vm.onCameraChosen(); h.settle()
        assertEquals(EnvelopeStep.Rejected(RejectReason.Timeout), h.state.step)
        assertTrue(photo.isReleased)
        h.vm.onRejectDismissed()
        val photo2 = carefull.envelope.capture.FakeEnvelopePhoto("y")
        h.fake.fakeSource.captureResults += CaptureOutcome.Photo(photo2)
        h.fake.fakeRecognizer.results += OcrOutcome.Failed(OcrFailure.EngineError)
        h.vm.onCameraChosen(); h.settle()
        assertEquals(EnvelopeStep.Rejected(RejectReason.Unreadable), h.state.step)
        assertEquals("사진을 읽지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요.", EnvelopeCopy.rejectText(RejectReason.Unreadable))
    }

    // ---- AC-05·06: 확인 화면 ------------------------------------------------------------------------------------

    @Test
    fun allReadValuesAreShownWithTheirSourceAndTheDisplayExtrasStaySeparate() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.ALL_FIELDS)
        val s = h.state
        assertEquals(EnvelopeStep.Confirm, s.step)
        assertEquals(IntValue(3, ValueSource.Read), s.doses)
        assertEquals(IntValue(7, ValueSource.Read), s.days)
        val timing = s.effectiveTimings.single()
        assertEquals(TimingKind.AfterMeal, timing.kind)
        assertEquals(30, timing.minutes)
        assertEquals(ValueSource.Read, timing.minutesSource)
        assertEquals(listOf("가상시럽"), s.extras.drugNames)
        assertEquals("5ml", s.extras.syrupMl)
        assertEquals("냉장", s.extras.storage)
        assertTrue(s.canConfirm)
        assertTrue(s.hasPhoto)
        assertEquals(emptyList(), s.blankRequired)
    }

    @Test
    fun aMinutesValueThePouchDoesNotGiveIsLabelledAsTheDefault() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 3회 식후 7일분")
        val timing = h.state.effectiveTimings.single()
        assertEquals(30, timing.minutes)
        assertEquals(ValueSource.Default, timing.minutesSource, "D5 default must not look read (T3 I2)")
    }

    @Test
    fun unreadRequiredValuesStayBlankAndBlockConfirmWithoutAnyDefault() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan("식후 30분")
        assertEquals(EnvelopeStep.Confirm, h.state.step)
        assertNull(h.state.doses.value)
        assertNull(h.state.days.value)
        assertEquals(listOf(RequiredField.Doses, RequiredField.Days), h.state.blankRequired)
        assertFalse(h.state.canConfirm)
        h.vm.onConfirm()
        assertEquals(EnvelopeStep.Confirm, h.state.step, "a blank required value: 맞아요 does nothing (invariant 4)")
        assertFalse(photo.isReleased)
        assertEquals(emptyList(), h.notifier.calls)
    }

    @Test
    fun fillingTheBlanksUnlocksConfirmAndMarksThemAsTyped() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("식후 30분")
        h.vm.onEditDoses(); h.vm.onDosesPicked(2); h.vm.onDosesDone()
        assertEquals(IntValue(2, ValueSource.Typed), h.state.doses)
        assertFalse(h.state.canConfirm)
        h.vm.onEditDays(); h.vm.onDaysChanged("0"); h.vm.onDaysDone()
        assertEquals(EnvelopeError.DaysInvalid, h.state.error)
        assertEquals(EnvelopeStep.EditDays, h.state.step)
        h.vm.onDaysChanged("5"); h.vm.onDaysDone()
        assertEquals(EnvelopeStep.Confirm, h.state.step)
        assertEquals(IntValue(5, ValueSource.Typed), h.state.days)
        assertTrue(h.state.canConfirm)
        assertTrue(h.state.typedEdits)
    }

    @Test
    fun aTimingTheUserPicksReplacesTheReadOneAndOnlyAMinutesValueInRangeIsAccepted() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 3회 7일분")
        assertEquals(listOf(RequiredField.Timing), h.state.blankRequired)
        h.vm.onEditTimings()
        h.vm.onTimingKindPicked(TimingKind.BeforeMeal)
        h.vm.onMinutesChanged("999"); h.vm.onTimingsDone()
        assertEquals(EnvelopeError.MinutesInvalid, h.state.error)
        h.vm.onMinutesChanged("20"); h.vm.onTimingsDone()
        val t = h.state.timingTyped!!
        assertEquals(TimingKind.BeforeMeal, t.kind)
        assertEquals(20, t.minutes)
        assertEquals(ValueSource.Typed, t.minutesSource)
        assertTrue(h.state.canConfirm)
    }

    @Test
    fun aConflictingMinutesValueIsBlankUntilTheUserChooses() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1. 테스트정10밀리그램", "식후 30분", "2. 예시캡슐", "식후 1시간", "1일 3회 3일분") // A13
        val t = h.state.effectiveTimings.single()
        assertNull(t.minutes)
        assertEquals(listOf(30, 60), t.candidates)
        assertEquals(listOf(RequiredField.Timing), h.state.blankRequired, "T3 I4: not silently 30")
        h.vm.onEditTimings(); h.vm.onTimingKindPicked(TimingKind.AfterMeal); h.vm.onMinutesChanged("60"); h.vm.onTimingsDone()
        assertTrue(h.state.canConfirm)
    }

    /** 리뷰 F1·T3 I4: 충돌한 분 값을 빈칸으로 두고 확인하면 기본값 30분으로 채우지 않는다. 후보 중에서 골라야 한다. */
    @Test
    fun aConflictingMinutesValueCannotBeSettledByTheDefault() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1. 테스트정10밀리그램", "식후 30분", "2. 예시캡슐", "식후 1시간", "1일 3회 3일분") // A13
        h.vm.onEditTimings()
        assertEquals(TimingKind.AfterMeal, h.state.editKind)
        assertEquals(listOf(30, 60), h.state.minuteCandidates, "the conflicting values are offered as choices")
        assertTrue(h.state.minutesRequired)
        assertEquals("", h.state.minutesInput, "no candidate is preselected")
        assertFalse(h.state.canFinishTimings, "확인 stays disabled while the minutes are blank")

        h.vm.onTimingsDone() // even if called, blank is refused
        assertEquals(EnvelopeStep.EditTimings, h.state.step)
        assertEquals(EnvelopeError.MinutesRequired, h.state.error)
        assertNull(h.state.timingTyped, "not silently 30")
        assertFalse(h.state.canConfirm)

        // another meal kind does not bypass the choice either
        h.vm.onTimingKindPicked(TimingKind.BeforeMeal); h.vm.onTimingsDone()
        assertEquals(EnvelopeStep.EditTimings, h.state.step)
        assertNull(h.state.timingTyped)

        h.vm.onTimingKindPicked(TimingKind.AfterMeal)
        h.vm.onMinuteCandidatePicked(60)
        assertEquals("60", h.state.minutesInput)
        assertTrue(h.state.canFinishTimings)
        h.vm.onTimingsDone()
        assertEquals(EnvelopeStep.Confirm, h.state.step)
        assertEquals(TimingItem(TimingKind.AfterMeal, 60, ValueSource.Typed, kindSource = ValueSource.Typed), h.state.timingTyped)
        assertTrue(h.state.canConfirm)
    }

    @Test
    fun withoutAConflictBlankMinutesStillMeanTheStatedDefault() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 3회 식후 7일분")
        h.vm.onEditTimings()
        assertEquals(emptyList(), h.state.minuteCandidates)
        assertFalse(h.state.minutesRequired)
        assertTrue(h.state.canFinishTimings)
        h.vm.onTimingsDone()
        assertEquals(ValueSource.Default, h.state.timingTyped?.minutesSource)
        assertEquals(30, h.state.timingTyped?.minutes)
    }

    // ---- AC-21: 사진 해제 5개 시점 ---------------------------------------------------------------------------

    @Test
    fun confirmReleasesThePhotoAndDropsTheDisplayExtras() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan(*h.ALL_FIELDS)
        assertTrue(h.fake.fakeShield.engaged)
        h.vm.onConfirm()
        assertTrue(photo.isReleased, "point 1: 맞아요")
        assertFalse(h.fake.fakeShield.engaged)
        assertFalse(h.state.hasPhoto)
        assertNull(h.state.thumbnail)
        assertTrue(h.state.extras.isEmpty)
        assertEquals(EnvelopeStep.SlotPick, h.state.step)
    }

    @Test
    fun backFromTheConfirmScreenAndFromRecognizingReleaseThePhoto() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan(*h.ALL_FIELDS)
        h.vm.onBack()
        assertTrue(photo.isReleased, "point 3: 돌아가기")
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        assertEquals(IntValue(null), h.state.doses, "the reading is gone with the photo")
        // while recognizing
        h.vm.onScanEntry()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        h.fake.fakeRecognizer.gate = gate
        val second = h.queuePhoto(*h.ALL_FIELDS)
        h.vm.onCameraChosen()
        assertEquals(EnvelopeStep.Recognizing, h.state.step)
        h.vm.onCancelRecognition()
        assertTrue(second.isReleased)
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        gate.complete(Unit); h.settle()
        assertEquals(EnvelopeStep.Chooser, h.state.step, "a late reading never reaches the screen")
    }

    @Test
    fun appStoppedReleasesThePhotoAndTheChooserSaysSoButACameraInFrontIsIgnored() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan(*h.ALL_FIELDS)
        h.vm.onEditDays()
        h.vm.onAppStopped()
        assertTrue(photo.isReleased, "point 4: background (also on an edit screen)")
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        assertEquals(EnvelopeNotice.ImageCleared, h.state.notice)
        assertEquals("화면을 벗어나서 사진을 지웠어요. 다시 찍거나 골라 주세요.", EnvelopeCopy.NOTICE_IMAGE_CLEARED)
        // the camera or picker is in front: the app is stopped but nothing is dropped
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        h.fake.fakeSource.captureGate = gate
        h.fake.fakeSource.captureResults += CaptureOutcome.Cancelled
        h.vm.onCameraChosen()
        h.vm.onAppStopped()
        assertEquals(CaptureChoice.Camera, h.state.capturing)
        assertNull(h.state.notice, "the stop during capture is not a discard")
        gate.complete(Unit); h.settle()
    }

    @Test
    fun closeReleasesThePhoto() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan(*h.ALL_FIELDS)
        h.vm.close()
        assertTrue(photo.isReleased, "point 5: ViewModel 해제")
        assertEquals(EnvelopeUiState(), h.state)
    }

    @Test
    fun theOcrTextIsClearedRightAfterParsing() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.vm.onScanEntry()
        val text = EnvelopeOcrText(h.rows(*h.ALL_FIELDS))
        h.fake.fakeSource.captureResults += CaptureOutcome.Photo(carefull.envelope.capture.FakeEnvelopePhoto("o"))
        h.fake.fakeRecognizer.results += OcrOutcome.Recognized(text)
        h.vm.onCameraChosen(); h.settle()
        assertTrue(text.isCleared)
    }

    // ---- 다시 찍기(T3 I6, D-11) ----------------------------------------------------------------------------------

    @Test
    fun retakeWithoutEditsGoesStraightBackAndAfterEditsAsksFirst() = runTest {
        val h = EnvelopeFlowHarness(this)
        val photo = h.scan("1일 3회 식후 30분")
        h.vm.onRetakeFromConfirm()
        assertTrue(photo.isReleased)
        assertEquals(EnvelopeStep.Chooser, h.state.step)

        val photo2 = h.scan("1일 3회 식후 30분")
        h.vm.onEditDays(); h.vm.onDaysChanged("4"); h.vm.onDaysDone()
        h.vm.onRetakeFromConfirm()
        assertTrue(h.state.confirmingRetake)
        assertEquals(EnvelopeStep.Confirm, h.state.step)
        assertFalse(photo2.isReleased)
        h.vm.onCancelRetake()
        assertFalse(h.state.confirmingRetake)
        h.vm.onRetakeFromConfirm(); h.vm.onConfirmRetake()
        assertTrue(photo2.isReleased)
        assertEquals(EnvelopeStep.Chooser, h.state.step)
        // the next reading starts empty: nothing typed before is merged in
        h.scan("1일 2회")
        assertNull(h.state.days.value)
        assertEquals(IntValue(2, ValueSource.Read), h.state.doses)
    }

    // ---- AC-07: 복약시기가 여러 개 -------------------------------------------------------------------------------

    @Test
    fun severalTimingsAreNotMergedAndNothingIsPreChosen() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.MULTI_TIMING)
        assertEquals(listOf(TimingKind.AfterMeal, TimingKind.Bedtime), h.state.timingsRead.map { it.kind })
        assertTrue(h.state.timingNeedsChoice)
        assertTrue(h.state.timingsChosen.isEmpty())
        h.vm.onConfirm()
        assertEquals(EnvelopeStep.TimingChoice, h.state.step)
        assertTrue(h.state.timingsChosen.isEmpty(), "invariant 5")
        h.vm.onTimingChoiceNext()
        assertEquals(EnvelopeError.TimingNone, h.state.error)
        assertEquals(EnvelopeStep.TimingChoice, h.state.step)
    }

    @Test
    fun mealBasedTimingsExcludeEachOtherAndBedtimeStandsAlone() {
        var chosen = emptySet<TimingKind>()
        chosen = EnvelopeLogic.toggleTiming(chosen, TimingKind.BeforeMeal)
        chosen = EnvelopeLogic.toggleTiming(chosen, TimingKind.Bedtime)
        assertEquals(setOf(TimingKind.BeforeMeal, TimingKind.Bedtime), chosen)
        chosen = EnvelopeLogic.toggleTiming(chosen, TimingKind.AfterMeal)
        assertEquals(setOf(TimingKind.AfterMeal, TimingKind.Bedtime), chosen)
        chosen = EnvelopeLogic.toggleTiming(chosen, TimingKind.AfterMeal)
        assertEquals(setOf(TimingKind.Bedtime), chosen)
    }

    // ---- AC-08: 슬롯 --------------------------------------------------------------------------------------------

    @Test
    fun defaultSlotsFollowD6AndAreFlaggedAsDefaultsUntilTheUserChangesThem() = runTest {
        val cases = mapOf(
            "1일 1회 식후 30분 3일분" to listOf(MealSlot.Breakfast),
            "1일 2회 식후 30분 3일분" to listOf(MealSlot.Breakfast, MealSlot.Dinner),
            "1일 3회 식후 30분 3일분" to listOf(MealSlot.Breakfast, MealSlot.Lunch, MealSlot.Dinner),
        )
        for ((line, expected) in cases) {
            val h = EnvelopeFlowHarness(this)
            h.scan(line); h.vm.onConfirm()
            assertEquals(EnvelopeStep.SlotPick, h.state.step)
            assertEquals(expected, h.state.slots.sortedBy { it.ordinal })
            assertTrue(h.state.slotsPreselected)
            h.vm.onSlotToggled(MealSlot.Lunch)
            assertFalse(h.state.slotsPreselected)
        }
    }

    @Test
    fun fourDosesWithMealAndBedtimeTimingsPreselectFourSlotsAfterTheUserChoseBothTimings() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 4회 (아침·점심·저녁 식후, 취침전)", "5일분")
        h.vm.onConfirm()
        assertEquals(EnvelopeStep.TimingChoice, h.state.step)
        h.vm.onTimingToggled(TimingKind.AfterMeal); h.vm.onTimingToggled(TimingKind.Bedtime); h.vm.onTimingChoiceNext()
        assertEquals(MealSlot.entries.toList(), h.state.slots.sortedBy { it.ordinal })
        assertEquals(MealSlot.entries.toList(), h.state.slotsOffered)
    }

    @Test
    fun noSlotChosenIsRefusedAndABedtimeOnlyTimingOffersOnlyBedtime() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 2회 식후 30분 3일분"); h.vm.onConfirm()
        h.vm.onSlotToggled(MealSlot.Breakfast); h.vm.onSlotToggled(MealSlot.Dinner)
        h.vm.onSlotsNext()
        assertEquals(EnvelopeError.SlotsNone, h.state.error)
        assertEquals(EnvelopeStep.SlotPick, h.state.step)

        val g = EnvelopeFlowHarness(this)
        g.scan("1일 1회 취침전", "30일분"); g.vm.onConfirm()
        assertEquals(listOf(MealSlot.Bedtime), g.state.slotsOffered)
        assertEquals(setOf(MealSlot.Bedtime), g.state.slots)
    }

    @Test
    fun fivePlusDosesAndIntervalsGoToTheManualEditorFilledFromThePhoto() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 5회 식후 30분", "3일분")
        assertTrue(h.state.manualMode)
        assertTrue(h.state.canConfirm)
        h.vm.onConfirm()
        assertEquals(EnvelopeStep.Manual(fromPhoto = true), h.state.step)
        val m = h.med.state.value
        assertEquals(5, m.doseCount)
        assertEquals(listOf("", "", "", "", ""), m.timeInputs, "times stay empty: the user types them")
        assertEquals("3", m.periodDaysText)
        assertFalse(m.noEndDate)
        assertTrue(m.draftFromPhoto)
        assertEquals(emptyList(), h.notifier.calls)

        val g = EnvelopeFlowHarness(this)
        g.scan("8시간마다", "3일분")
        assertTrue(g.state.manualMode, "an interval counts as a dose-count signal and goes to fixed times")
        g.vm.onConfirm()
        assertEquals(EnvelopeStep.Manual(fromPhoto = true), g.state.step)
        assertEquals(1, g.med.state.value.doseCount)
        assertEquals(listOf(""), g.med.state.value.timeInputs)
    }

    @Test
    fun correctingFiveDosesDownToThreeLeavesTheManualPath() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan("1일 5회 식후 30분", "3일분")
        assertTrue(h.state.manualMode)
        h.vm.onEditDoses(); h.vm.onDosesPicked(3); h.vm.onDosesDone()
        assertFalse(h.state.manualMode)
        h.vm.onConfirm()
        assertEquals(EnvelopeStep.SlotPick, h.state.step)
    }

    // ---- AC-09·12·13: 식사 시간, 시작일, 저장 ----------------------------------------------------------------

    @Test
    fun knownMealTimesAreOnlyAskedAboutAndMissingOnesBecomeInputs() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope(mapOf(MealSlot.Breakfast to kotlinx.datetime.LocalTime(8, 0), MealSlot.Dinner to kotlinx.datetime.LocalTime(18, 0)), slot = MealSlot.Breakfast)
        h.scan("1일 2회 식후 30분 3일분"); h.vm.onConfirm(); h.vm.onSlotsNext()
        assertEquals(EnvelopeStep.MealTimes, h.state.step)
        assertEquals(listOf(MealSlot.Breakfast, MealSlot.Dinner), h.vm.neededSlots())
        assertTrue(h.vm.mealsAllKnown(), "asked once: 이대로 할까요?")
        assertEquals("08:00", h.vm.existingMealText(MealSlot.Breakfast))
        assertEquals(1, h.vm.othersUsingMeals(), "C-93: one other envelope uses 아침")
        h.vm.onMealsEdit()
        assertFalse(h.vm.mealsAllKnown())
        h.vm.onMealChanged(MealSlot.Dinner, "7pm"); h.vm.onMealsNext()
        assertEquals(EnvelopeError.MealInvalid, h.state.error)
        h.vm.onMealChanged(MealSlot.Dinner, "19:00"); h.vm.onMealsNext()
        assertEquals(EnvelopeStep.Review, h.state.step)

        val g = EnvelopeFlowHarness(this)
        g.scan("1일 1회 식후 30분 3일분"); g.vm.onConfirm(); g.vm.onSlotsNext()
        assertFalse(g.vm.mealsAllKnown(), "no meal time yet: an input, required")
        g.vm.onMealsNext()
        assertEquals(EnvelopeError.MealInvalid, g.state.error)
        assertEquals(EnvelopeStep.MealTimes, g.state.step)
    }

    /** 리뷰 L-2: 이미 저장된 시각을 다른 약봉투가 쓰고 있고 여기서 고칠 수 있으면(일부만 미리 채워짐) 바로 알린다. */
    @Test
    fun theSharedMealTimeNoticeShowsWheneverAnExistingTimeCanBeEditedHere() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope(mapOf(MealSlot.Breakfast to kotlinx.datetime.LocalTime(8, 0)), slot = MealSlot.Breakfast)
        h.scan("1일 2회 식후 30분 3일분"); h.vm.onConfirm(); h.vm.onSlotsNext()
        assertEquals(listOf(MealSlot.Breakfast, MealSlot.Dinner), h.vm.neededSlots())
        assertFalse(h.vm.mealsAllKnown(), "dinner is missing: inputs, breakfast pre-filled and editable")
        assertFalse(h.state.mealsEditing)
        assertEquals("08:00", h.state.mealInputs[MealSlot.Breakfast])
        assertEquals(1, h.vm.mealsOthersNotice(), "약봉투 1 uses 아침: the notice shows without 시간 바꾸기")

        // nothing saved yet, nobody else: no notice
        val g = EnvelopeFlowHarness(this)
        g.scan("1일 2회 식후 30분 3일분"); g.vm.onConfirm(); g.vm.onSlotsNext()
        assertEquals(0, g.vm.mealsOthersNotice())

        // all known: the "이대로 할까요?" view has nothing to edit; after 시간 바꾸기 the notice shows
        val k = EnvelopeFlowHarness(this)
        k.existingEnvelope(slot = MealSlot.Breakfast)
        k.scan("1일 2회 식후 30분 3일분"); k.vm.onConfirm(); k.vm.onSlotsNext()
        assertTrue(k.vm.mealsAllKnown())
        assertEquals(0, k.vm.mealsOthersNotice())
        k.vm.onMealsEdit()
        assertEquals(1, k.vm.mealsOthersNotice())
    }

    @Test
    fun nothingIsScheduledBeforeSaveAndSaveCreatesTheEnvelopeWithItsAlarmsOnce() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.ALL_FIELDS); h.vm.onConfirm(); h.vm.onSlotsNext()
        for ((slot, text) in mapOf(MealSlot.Breakfast to "08:00", MealSlot.Lunch to "12:00", MealSlot.Dinner to "18:00")) h.vm.onMealChanged(slot, text)
        h.vm.onMealsNext()
        assertEquals(EnvelopeStep.Review, h.state.step)
        assertEquals(h.today, h.state.startDate, "default start: today")
        assertEquals(listOf("08:30 · 아침 식사 후 30분", "12:30 · 점심 식사 후 30분", "18:30 · 저녁 식사 후 30분"), h.vm.reviewLines().map { it.text.substringBefore(" (") })
        assertTrue(h.vm.reviewLines().all { "기본값" !in it.text }, "30분 was read, not a default")
        assertEquals(emptyList(), h.notifier.calls, "AC-13: no alarm before 알람 저장하기")
        assertEquals(emptyList(), h.med.activeEnvelopes())
        h.vm.onSave(); h.settle()
        assertEquals(EnvelopeStep.Saved, h.state.step)
        assertEquals(h.today, h.state.savedStart)
        val e = h.med.activeEnvelopes().single()
        assertEquals(1, e.labelNumber)
        assertEquals(h.today, e.period.startDate)
        assertEquals(h.today.plus(6, kotlinx.datetime.DateTimeUnit.DAY), e.period.endDate)
        assertEquals(3, e.alarms.size)
        assertTrue(h.notifier.calls.isNotEmpty())
        h.vm.onSavedDone()
        assertEquals(EnvelopeStep.Closed, h.state.step)
    }

    @Test
    fun aDefaultMinutesValueIsLabelledAsDefaultInTheAlarmList() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope()
        h.scan("1일 1회 식후 3일분"); h.vm.onConfirm(); h.vm.onSlotsNext(); h.vm.onMealsNext()
        assertEquals("08:30 · 아침 식사 후 30분 (기본값 30분)", h.vm.reviewLines().single().text)
    }

    @Test
    fun startDateShiftsAndTodaysAlreadyPassedTimesAreFlagged() = runTest {
        val h = EnvelopeFlowHarness(this) // 10:00 KST
        h.existingEnvelope()
        h.scan("1일 3회 식후 30분 3일분"); h.vm.onConfirm(); h.vm.onSlotsNext(); h.vm.onMealsNext()
        val lines = h.vm.reviewLines()
        assertEquals(listOf(true, false, false), lines.map { it.pastToday }, "08:30 is past at 10:00")
        h.vm.onOpenStartDate(); h.vm.onStartShift(1)
        assertEquals(h.today.plus(1, kotlinx.datetime.DateTimeUnit.DAY), h.state.startDate)
        assertTrue(h.vm.reviewLines().none { it.pastToday })
        h.vm.onStartToday(); h.vm.onStartDone()
        assertEquals(EnvelopeStep.Review, h.state.step)
        assertEquals(h.today, h.state.startDate)
    }

    @Test
    fun closingHalfWayWritesNothing() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.ALL_FIELDS); h.vm.onConfirm(); h.vm.onSlotsNext()
        h.vm.close()
        h.settle()
        assertEquals(emptyList(), h.notifier.calls)
        assertEquals(emptyList(), h.med.activeEnvelopes())
        assertEquals(0, h.med.state.value.snapshot.meals.size)
    }

    @Test
    fun backStepsFollowTheTable() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.scan(*h.MULTI_TIMING)
        h.vm.onConfirm()
        h.vm.onTimingToggled(TimingKind.AfterMeal); h.vm.onTimingChoiceNext()
        assertEquals(EnvelopeStep.SlotPick, h.state.step)
        h.vm.onBack(); assertEquals(EnvelopeStep.TimingChoice, h.state.step)
        h.vm.onTimingChoiceNext(); h.vm.onSlotsNext()
        assertEquals(EnvelopeStep.MealTimes, h.state.step)
        h.vm.onBack(); assertEquals(EnvelopeStep.SlotPick, h.state.step)
        h.vm.onBack(); h.vm.onBack()
        assertEquals(EnvelopeStep.Chooser, h.state.step, "from the timing choice the photo is gone: capture again (U5)")
        h.vm.onBack(); assertEquals(EnvelopeStep.Closed, h.state.step)
    }

    // ---- AC-17·18·19: 목록, 지난 약봉투, 삭제 ----------------------------------------------------------------

    @Test
    fun deletingOneEnvelopeNeedsConfirmationKeepsTheOthersAndNeverReusesTheNumber() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope()
        h.existingEnvelope()
        h.vm.onOpenList()
        assertEquals(listOf(1, 2), h.vm.activeRows().map { it.labelNumber })
        val second = h.vm.activeRows()[1]
        h.vm.onOpenEnvelope(second.scheduleId)
        h.vm.onRequestDeleteEnvelope(second.scheduleId)
        assertEquals(second.scheduleId, h.state.pendingDeleteId)
        assertEquals(2, h.med.activeEnvelopes().size, "asking deletes nothing")
        h.vm.onCancelDeleteEnvelope()
        assertEquals(2, h.med.activeEnvelopes().size)
        h.vm.onRequestDeleteEnvelope(second.scheduleId); h.vm.onConfirmDeleteEnvelope(); h.settle()
        assertEquals(EnvelopeStep.List, h.state.step)
        assertEquals(2, h.state.deletedLabel)
        assertEquals(listOf(1), h.vm.activeRows().map { it.labelNumber })
        assertEquals("약봉투 2를 지웠어요.", EnvelopeCopy.deleteDone(2))
        assertEquals("약봉투 1을 지웠어요.", EnvelopeCopy.deleteDone(1))
        assertEquals(3, h.med.state.value.snapshot.nextLabelNumber, "약봉투 2 is not used again")
    }

    @Test
    fun anEnvelopePastItsEndDateIsListedAmongThePastOnes() = runTest {
        val h = EnvelopeFlowHarness(this, startAt = "2026-12-10T01:00:00Z") // 12-10: a course that ended 12-08 is past
        h.existingEnvelope(period = carefull.domain.care.MedicationPeriod(h.today, kotlinx.datetime.LocalDate(2026, 12, 8)))
        h.existingEnvelope(period = carefull.domain.care.MedicationPeriod(kotlinx.datetime.LocalDate(2026, 12, 10), null))
        h.vm.onOpenList()
        assertEquals(listOf(2), h.vm.activeRows().map { it.labelNumber })
        assertEquals(listOf(1), h.vm.pastRows().map { it.labelNumber })
        h.vm.onOpenPast()
        assertEquals(EnvelopeStep.Past, h.state.step)
        h.vm.onOpenEnvelope(h.vm.pastRows().single().scheduleId)
        h.vm.onBack()
        assertEquals(EnvelopeStep.Past, h.state.step, "a past envelope's detail goes back to the past list")
    }

    /** 리뷰 M-1·D4·AC-17: 목록·지난 목록·상세가 자동 라벨 `약봉투 N · M월 D일부터 K일`(또는 `(종료일 없음)`)을 쓴다. */
    @Test
    fun listPastAndDetailShowTheD4Label() = runTest {
        val h = EnvelopeFlowHarness(this, startAt = "2026-12-10T01:00:00Z")
        h.existingEnvelope(period = carefull.domain.care.MedicationPeriod(kotlinx.datetime.LocalDate(2026, 12, 2), kotlinx.datetime.LocalDate(2026, 12, 8)))
        h.existingEnvelope(period = carefull.domain.care.MedicationPeriod(kotlinx.datetime.LocalDate(2026, 12, 10), null))
        h.existingEnvelope(period = carefull.domain.care.MedicationPeriod(kotlinx.datetime.LocalDate(2026, 12, 9), kotlinx.datetime.LocalDate(2026, 12, 15)))
        val (open, seven) = h.vm.activeRows()
        assertEquals("약봉투 2 · 12월 10일부터 (종료일 없음)", h.vm.rowLabel(open))
        assertEquals("약봉투 3 · 12월 9일부터 7일 · 12월 15일까지", h.vm.rowLabel(seven))
        assertEquals("약봉투 3 · 12월 9일부터 7일", h.vm.detailLabel(seven))
        val past = h.vm.pastRows().single()
        assertEquals("약봉투 1 · 12월 2일부터 7일 · 12월 8일에 끝났어요", h.vm.pastLabel(past))
        assertEquals("약봉투 1 · 12월 2일부터 7일", h.vm.detailLabel(past))
    }

    /** 리뷰 M-1: 알람 확인 화면이 새 약봉투가 받을 번호와 기간을 라벨로 보여 준다(시작일을 옮기면 같이 바뀐다). */
    @Test
    fun theReviewScreenShowsTheLabelTheNewEnvelopeWillGet() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope()
        h.scan("1일 1회 식후 30분 7일분"); h.vm.onConfirm(); h.vm.onSlotsNext(); h.vm.onMealsNext()
        assertEquals(EnvelopeStep.Review, h.state.step)
        assertEquals("약봉투 2 · 12월 2일부터 7일", h.vm.reviewLabel())
        h.vm.onOpenStartDate(); h.vm.onStartShift(1); h.vm.onStartDone()
        assertEquals("약봉투 2 · 12월 3일부터 7일", h.vm.reviewLabel())
        h.vm.onSave(); h.settle()
        assertEquals("약봉투 2 · 12월 3일부터 7일", h.vm.detailLabel(h.vm.activeRows().last()), "the saved envelope has the label the review promised")
    }

    @Test
    fun mealTimesCanBeChangedOnTheirOwnAndABlankFieldAloneIsRefused() = runTest {
        val h = EnvelopeFlowHarness(this)
        h.existingEnvelope()
        h.vm.onOpenMealTimes()
        assertEquals("08:00", h.state.mealInputs[MealSlot.Breakfast])
        h.vm.onMealChanged(MealSlot.Breakfast, "09:00"); h.vm.onMealsSave(); h.settle()
        assertEquals(EnvelopeStep.List, h.state.step)
        assertEquals(EnvelopeNotice.MealsSaved, h.state.notice)
        assertEquals(kotlinx.datetime.LocalTime(9, 0), h.med.state.value.snapshot.meals.first { it.slot == MealSlot.Breakfast }.localTime)

        h.vm.onOpenMealTimes()
        h.vm.onMealChanged(MealSlot.Lunch, "abc"); h.vm.onMealsSave(); h.settle()
        assertEquals(EnvelopeError.MealInvalid, h.state.error)
        assertEquals(EnvelopeStep.MealTimesOnly, h.state.step)
    }

    @Test
    fun withoutAPlatformOnlyDirectEntryListAndDeleteExist() = runTest {
        val h = EnvelopeFlowHarness(this)
        val bare = EnvelopeFlowViewModel(null, h.med, h.clock, h.scope)
        assertFalse(bare.scanAvailable)
        bare.onScanEntry()
        assertEquals(EnvelopeStep.Closed, bare.state.value.step)
        bare.onManualEntry()
        assertEquals(EnvelopeStep.Manual(false), bare.state.value.step)
    }
}
