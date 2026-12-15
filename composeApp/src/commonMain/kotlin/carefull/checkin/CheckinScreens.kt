package carefull.checkin

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import carefull.feature.medication.alarm.NotificationPermission
import carefull.ui.CarefullColors
import carefull.ui.CarefullSizes
import carefull.ui.ChoiceRow
import carefull.ui.PrimaryButton
import carefull.ui.ScreenHeader
import carefull.ui.SecondaryButton
import carefull.ui.TimeSelect

fun checkinMessageText(m: CheckinMessage): String = when (m) {
    CheckinMessage.TimeOrder -> "아침 시각은 저녁 시각보다 빨라야 해요. 아침은 오전 4시 이후로 정해 주세요."
    CheckinMessage.SaveFailed -> "저장하지 못했어요. 다시 해 주세요."
    CheckinMessage.Busy -> "지금은 보낼 수 없어요. 잠시 뒤에 다시 눌러 주세요."
    CheckinMessage.TooLong -> "1000자까지 쓸 수 있어요. 조금 줄여 주세요."
    CheckinMessage.VoiceFailed -> "말씀을 듣지 못했어요. 글로 적어 주세요."
}

private fun slotName(slot: CheckinSlot) = if (slot == CheckinSlot.MORNING) "아침" else "저녁"

/**
 * 내 정보 > 몸 상태 물어보기 (docs/checkin-plan.md §1). Two blocks, 아침 and 저녁: a 켜기/끄기 choice and, when on, the time as
 * 시 / 분 select fields (minutes by 5). Settings stay on this device.
 */
@Composable
fun CheckinSettingsScreen(vm: CheckinController, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    Column(
        modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader("몸 상태 물어보기", onBack = onBack, backTag = "checkin_back", titleTag = "checkin_title")
        Text(
            "정한 시간에 오늘 몸이 어떤지 물어봐요. 정한 시간은 이 기기에만 저장돼요.",
            fontSize = CarefullSizes.Body, modifier = Modifier.testTag("checkin_intro"),
        )
        CheckinSlot.entries.forEach { slot -> SlotBlock(slot, s.settings.slot(slot), vm) }
        val anyOn = s.settings.morning.enabled || s.settings.night.enabled
        if (anyOn && s.permission == NotificationPermission.Denied) {
            Column(
                Modifier.fillMaxWidth().background(CarefullColors.Quiet, RoundedCornerShape(12.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("알림이 꺼져 있어요. 알림이 없어도 앱을 열면 물어봐요.", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("checkin_permission_hint"))
                SecondaryButton("설정 열기", vm::openNotificationSettings, Modifier.fillMaxWidth().testTag("checkin_open_settings"))
            }
        } else if (anyOn && s.permission == NotificationPermission.NotDetermined) {
            Column(
                Modifier.fillMaxWidth().background(CarefullColors.Quiet, RoundedCornerShape(12.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("알림을 허용하면 정한 시간에 알려 드려요.", fontSize = CarefullSizes.Body, modifier = Modifier.testTag("checkin_permission_hint"))
                SecondaryButton("알림 허용하기", vm::askPermission, Modifier.fillMaxWidth().testTag("checkin_allow"))
            }
        }
        s.message?.let {
            Text(checkinMessageText(it), fontSize = CarefullSizes.Body, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin_message"))
        }
    }
}

@Composable
private fun SlotBlock(slot: CheckinSlot, setting: CheckinSlotSetting, vm: CheckinController) {
    val name = slotName(slot)
    val tag = slot.wire
    Column(
        Modifier.fillMaxWidth().background(CarefullColors.Quiet, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("$name 질문", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        // Stacked, not side by side: a half-width row wraps "켜기" letter by letter next to "선택됨".
        ChoiceRow("켜기", setting.enabled, { vm.setEnabled(slot, true) }, Modifier.testTag("checkin_${tag}_on"))
        ChoiceRow("끄기", !setting.enabled, { vm.setEnabled(slot, false) }, Modifier.testTag("checkin_${tag}_off"))
        if (setting.enabled) {
            TimeSelect("$name 물어볼 시각", setting.time, { vm.setTime(slot, it) }, tag = "checkin_${tag}_time")
        }
    }
}

/**
 * The in-app question (docs/checkin-plan.md §2): the prompt, a text field and three buttons: 보내기 (the one main
 * action), 나중에 (asks again at the next foreground inside the window) and 오늘은 건너뛰기 (this slot is done today).
 * A modal [Dialog] (its own window layer: screen readers cannot reach the screens behind it), with the prompt as the
 * pane title and the first thing a screen reader lands on. Back and a tap outside do nothing; the field scrolls above
 * the keyboard.
 */
@Composable
fun CheckinPopup(vm: CheckinController, modifier: Modifier = Modifier) {
    val s by vm.state.collectAsState()
    val due = s.popup ?: return
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val promptFocus = remember { FocusRequester() }
        LaunchedEffect(due) { runCatching { promptFocus.requestFocus() } }
        Box(
            modifier.fillMaxSize().imePadding().padding(16.dp)
                .semantics { paneTitle = due.slot.prompt; isTraversalGroup = true }
                .testTag("checkin_popup"),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth()
                    .background(CarefullColors.Paper, RoundedCornerShape(16.dp)).padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    due.slot.prompt, fontSize = CarefullSizes.Title, fontWeight = FontWeight.Bold,
                    modifier = Modifier.focusRequester(promptFocus).focusable().semantics { heading() }.testTag("checkin_prompt"),
                )
                OutlinedTextField(
                    value = s.draft,
                    onValueChange = vm::onDraftChanged,
                    placeholder = { Text("몸 상태를 적어 주세요", fontSize = CarefullSizes.Body) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = CarefullSizes.Body),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("checkin_input"),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                )
                s.message?.let {
                    Text(
                        checkinMessageText(it), fontSize = CarefullSizes.Body, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("checkin_popup_message"),
                    )
                }
                PrimaryButton("보내기", vm::send, Modifier.fillMaxWidth().testTag("checkin_send"), enabled = s.draft.isNotBlank())
                Row(horizontalArrangement = Arrangement.spacedBy(CarefullSizes.Gap)) {
                    SecondaryButton("나중에", vm::later, Modifier.weight(1f).testTag("checkin_later"))
                    SecondaryButton("오늘은 건너뛰기", vm::skip, Modifier.weight(1f).testTag("checkin_skip"))
                }
            }
        }
    }
}
