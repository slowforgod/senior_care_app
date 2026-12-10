package carefull.feature.medication.envelope

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.PrimaryButton
import carefull.ui.ReasonDialog
import carefull.ui.SecondaryButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.text.font.FontWeight

/** 약봉투 사진: 카메라·갤러리·직접 입력(AC-02). 시스템 카메라·선택기가 떠 있는 동안은 세 버튼이 모두 꺼진다. */
@Composable
internal fun ChooserScreen(vm: EnvelopeFlowViewModel, s: EnvelopeUiState) {
    val busy = s.capturing != null
    EnvelopeScaffold(EnvelopeCopy.CHOOSER_TITLE, "chooser", vm::onBack) {
        s.notice?.let { Text(noticeText(it), fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, color = CarefullColors.Primary, modifier = Modifier.testTag("chooser_notice")) }
        Text(EnvelopeCopy.CHOOSER_HINT_1, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("chooser_hint"))
        Text(EnvelopeCopy.CHOOSER_HINT_2, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("chooser_privacy"))
        if (busy) {
            Text(
                if (s.capturing == CaptureChoice.Camera) EnvelopeCopy.CAMERA_OPENING else EnvelopeCopy.GALLERY_OPENING,
                fontSize = CarefullSizes.Body, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("chooser_opening"),
            )
        }
        PrimaryButton(EnvelopeCopy.CAMERA_BUTTON, vm::onCameraChosen, Modifier.fillMaxWidth().testTag("choose_camera"), enabled = !busy)
        SecondaryButton(EnvelopeCopy.GALLERY_BUTTON, vm::onGalleryChosen, Modifier.fillMaxWidth().testTag("choose_gallery"), enabled = !busy)
        SecondaryButton(EnvelopeCopy.MANUAL_ENTRY, vm::onManualEntry, Modifier.fillMaxWidth().testTag("choose_manual"), enabled = !busy)
    }
}

/** 카메라를 쓸 수 없어요: 조용히 실패하지 않고 항상 이 화면으로 온다(AC-02). */
@Composable
internal fun PermissionDeniedScreen(vm: EnvelopeFlowViewModel, step: EnvelopeStep.PermissionDenied) {
    EnvelopeScaffold(EnvelopeCopy.DENIED_TITLE, "denied", vm::onBack) {
        if (step.noCamera) {
            Text(EnvelopeCopy.NO_CAMERA, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("denied_body"))
            PrimaryButton(EnvelopeCopy.GALLERY_BUTTON, vm::onGalleryChosen, Modifier.fillMaxWidth().testTag("denied_gallery"))
        } else {
            Text(EnvelopeCopy.DENIED_BODY, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("denied_body"))
            Text(EnvelopeCopy.DENIED_HOW, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("denied_how"))
            if (step.canAskAgain) PrimaryButton(EnvelopeCopy.ASK_AGAIN, vm::onAskAgain, Modifier.fillMaxWidth().testTag("denied_ask_again"))
            else PrimaryButton(EnvelopeCopy.OPEN_SETTINGS, vm::openAppSettings, Modifier.fillMaxWidth().testTag("denied_open_settings"))
            SecondaryButton(EnvelopeCopy.GALLERY_BUTTON, vm::onGalleryChosen, Modifier.fillMaxWidth().testTag("denied_gallery"))
        }
        SecondaryButton(EnvelopeCopy.MANUAL_ENTRY, vm::onManualEntry, Modifier.fillMaxWidth().testTag("denied_manual"))
    }
}

/** 사진 읽는 중: 글자만(깜빡임·진행 막대 없음, 지침 3). */
@Composable
internal fun RecognizingScreen(vm: EnvelopeFlowViewModel) {
    EnvelopeScaffold(EnvelopeCopy.RECOGNIZING_TITLE, "recognizing", null) {
        Text(EnvelopeCopy.RECOGNIZING, fontSize = CarefullSizes.Body, modifier = Modifier.testTag("recognizing_text"))
        SecondaryButton(EnvelopeCopy.STOP_RECOGNIZING, vm::onCancelRecognition, Modifier.fillMaxWidth().testTag("recognizing_stop"))
    }
}

/**
 * 거부 팝업(D15, AC-03): 필수값을 하나도 못 찾았거나 사진을 못 읽었다. 버튼 셋은 고정 순서·고정 문구이고, 어느 것을 눌러도 사진은
 * 이미 버려졌고 일정·알람은 만들어지지 않는다. 뒤로 가기·바깥 탭 = 닫고 사진 화면으로.
 */
@Composable
internal fun RejectDialog(vm: EnvelopeFlowViewModel, reason: RejectReason) {
    ReasonDialog(
        title = EnvelopeCopy.REJECT_TITLE, body = EnvelopeCopy.rejectText(reason), onDismiss = vm::onRejectDismissed,
        tag = "reject_dialog", bodyTag = "reject_body",
    ) {
        PrimaryButton(EnvelopeCopy.RETAKE, vm::onRejectRetake, Modifier.fillMaxWidth().testTag("reject_retake"))
        SecondaryButton(EnvelopeCopy.PICK_OTHER, vm::onRejectPickOther, Modifier.fillMaxWidth().testTag("reject_pick_other"))
        SecondaryButton(EnvelopeCopy.MANUAL_ENTRY, vm::onRejectManual, Modifier.fillMaxWidth().testTag("reject_manual"))
    }
}
